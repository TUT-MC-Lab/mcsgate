package com.mcsgate.api;

import com.mcsgate.auth.AuthService;
import com.mcsgate.storage.User;
import com.mcsgate.storage.UserStore;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * API 命令表。游戏内操作（踢人/广播/在线列表等）统一 server.execute 切主线程并等待结果。
 */
public final class ApiCommands {
    private ApiCommands() {}

    /** bridge 允许的命令子集（QQ 群管理员经由 bridge 调用） */
    private static final Set<String> BRIDGE_COMMANDS = Set.of("issue_launch_token", "server", "players", "kick", "say", "list_users", "rename_user", "set_password");

    /** unauth 允许的命令（changepwd 自带旧密码校验，允许改密前调用） */
    private static final Set<String> UNAUTH_COMMANDS = Set.of("manifest", "ping", "register", "login", "changepwd", "server", "players");

    // ---------- hello ----------

    public static void hello(ApiSession s, Map<String, Object> msg) {
        Object authObj = msg.get("auth");
        @SuppressWarnings("unchecked")
        Map<String, Object> auth = authObj instanceof Map m ? (Map<String, Object>) m : Map.of();
        String kind = ApiSession.str(auth.get("kind"));
        Map<String, Object> welcome = new LinkedHashMap<>();
        welcome.put("type", "welcome");
        welcome.put("v", 1);
        welcome.put("server", "mcsgate");

        if ("token".equals(kind)) {
            String token = ApiSession.str(auth.get("token"));
            if (s.server().validBridgeToken(token)) {
                s.setRole(ApiSession.Role.BRIDGE);
                s.server().registerBridge(s);
                welcome.put("role", "bridge");
                welcome.put("events", true);
                s.send(welcome);
                return;
            }
            String owner = s.server().validateAdminSession(token);
            if (owner != null) {
                s.setRole(ApiSession.Role.ADMIN);
                s.setSessionToken(token);
                welcome.put("role", "admin");
                welcome.put("user", owner);
                s.send(welcome);
                return;
            }
            welcome.put("role", "unauth");
            welcome.put("session_expired", true);
            s.send(welcome);
            return;
        }
        welcome.put("role", "unauth");
        s.send(welcome);
    }

    // ---------- 分发 ----------

    public static void handle(ApiSession s, String id, String name, Map<String, Object> args) {
        try {
            // 角色检查
            if (s.role() == ApiSession.Role.UNAUTH && !UNAUTH_COMMANDS.contains(name)) {
                error(s, id, ApiServer.E_UNAUTHORIZED, "未认证，请先 hello/login");
                return;
            }
            if (s.role() == ApiSession.Role.BRIDGE && !BRIDGE_COMMANDS.contains(name) && !UNAUTH_COMMANDS.contains(name)) {
                error(s, id, ApiServer.E_UNAUTHORIZED, "bridge 角色无权执行: " + name);
                return;
            }
            switch (name) {
                case "manifest" -> ok(s, id, LauncherManifest.scan(s));
                case "issue_launch_token" -> {
                    User user = s.server().users().get(require(args, "user"));
                    if (user == null) error(s, id, ApiServer.E_USER_NOT_FOUND, "用户不存在");
                    else if (user.banned) error(s, id, ApiServer.E_FORBIDDEN, "账号已被封禁");
                    else ok(s, id, com.mcsgate.auth.LaunchTokens.issue(user.name, s.server().cfg().launchTokenTtlSeconds));
                }
                case "ping" -> ok(s, id, Map.of("pong", true, "ts", System.currentTimeMillis() / 1000));
                case "register" -> cmdRegister(s, id, args);
                case "login" -> cmdLogin(s, id, args);
                case "logout" -> cmdLogout(s, id);
                case "changepwd" -> cmdChangePwd(s, id, args);
                case "server" -> cmdServer(s, id);
                case "players" -> cmdPlayers(s, id, args);
                case "list_users" -> cmdListUsers(s, id);
                case "user_info" -> cmdUserInfo(s, id, args);
                case "register_admin" -> cmdRegisterAdmin(s, id, args);
                case "set_role" -> cmdSetRole(s, id, args);
                case "set_password" -> cmdSetPassword(s, id, args);
                case "delete_user" -> cmdDeleteUser(s, id, args);
                case "kick" -> cmdKick(s, id, args);
                case "ban" -> cmdBan(s, id, args, true);
                case "unban" -> cmdBan(s, id, args, false);
                case "say" -> cmdSay(s, id, args);
                case "rename_user" -> cmdRenameUser(s, id, args);
                case "reload" -> cmdReload(s, id);
                default -> error(s, id, ApiServer.E_UNKNOWN_CMD, "未知命令: " + name);
            }
        } catch (ApiException e) {
            error(s, id, e.code, e.getMessage());
        } catch (Exception e) {
            com.mcsgate.McsgateMod.LOGGER.warn("命令执行失败: " + name, e);
            error(s, id, ApiServer.E_INTERNAL, "内部错误: " + e.getMessage());
        }
    }

    static class ApiException extends RuntimeException {
        final int code;

        ApiException(int code, String msg) {
            super(msg);
            this.code = code;
        }
    }

    static void ok(ApiSession s, String id, Object data) {
        s.server().sendResp(s, id, true, data, 0);
    }

    static void error(ApiSession s, String id, int code, String msg) {
        s.server().sendResp(s, id, false, msg, code);
    }

    // ---------- 参数工具 ----------

    private static String arg(Map<String, Object> args, String key) {
        Object v = args.get(key);
        return v == null ? null : String.valueOf(v);
    }

    private static String require(Map<String, Object> args, String key) {
        String v = arg(args, key);
        if (v == null || v.isBlank()) throw new ApiException(ApiServer.E_BAD_ARGS, "缺少参数: " + key);
        return v;
    }

    private static void requireAdmin(ApiSession s) {
        if (s.role() != ApiSession.Role.ADMIN) throw new ApiException(ApiServer.E_UNAUTHORIZED, "需要管理员会话");
    }

    /** 主线程执行并等待（带超时防死锁） */
    private static <T> T onMainThread(ApiSession s, java.util.function.Supplier<T> task) {
        MinecraftServer server = s.server().server();
        CompletableFuture<T> f = new CompletableFuture<>();
        server.execute(() -> {
            try {
                f.complete(task.get());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        try {
            return f.get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new ApiException(ApiServer.E_INTERNAL, "主线程执行超时或失败: " + e.getMessage());
        }
    }

    // ---------- 命令实现 ----------

    private static void cmdRegister(ApiSession s, String id, Map<String, Object> args) {
        String user = require(args, "user");
        String pwd = require(args, "password");
        var result = s.server().auth().register(user, pwd, "player", s.ip());
        switch (result) {
            case OK -> ok(s, id, Map.of("user", user, "role", "player"));
            case USER_EXISTS -> error(s, id, ApiServer.E_USER_EXISTS, "用户名已存在");
            case BAD_NAME -> error(s, id, ApiServer.E_BAD_ARGS, "用户名或密码不合法（用户名 3-16 位字母数字下划线，密码 4-64 字符）");
        }
    }

    private static void cmdLogin(ApiSession s, String id, Map<String, Object> args) {
        String user = require(args, "user");
        String pwd = require(args, "password");
        var result = s.server().auth().checkPassword(user, pwd);
        if (result != AuthService.LoginResult.OK) {
            error(s, id, ApiServer.E_BAD_CREDENTIALS, "用户名或密码错误");
            return;
        }
        User u = s.server().users().get(user);
        if (u != null && u.isAdmin()) {
            String token = s.server().createAdminSession(u.name);
            s.setRole(ApiSession.Role.ADMIN);
            s.setSessionToken(token);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("token", token);
            data.put("expiresAt", System.currentTimeMillis() / 1000 + 12 * 3600);
            data.put("role", "admin");
            ok(s, id, data);
        } else {
            ok(s, id, Map.of("role", "player", "user", user));
        }
    }

    private static void cmdLogout(ApiSession s, String id) {
        requireAdmin(s);
        if (s.sessionToken() != null) s.server().dropSession(s.sessionToken());
        s.setRole(ApiSession.Role.UNAUTH);
        s.setSessionToken(null);
        ok(s, id, Map.of("logged_out", true));
    }

    private static void cmdChangePwd(ApiSession s, String id, Map<String, Object> args) {
        String user = require(args, "user");
        String oldPwd = require(args, "old");
        String newPwd = require(args, "new");
        var result = s.server().auth().checkPassword(user, oldPwd);
        if (result != AuthService.LoginResult.OK) {
            error(s, id, ApiServer.E_BAD_CREDENTIALS, "原密码错误");
            return;
        }
        if (newPwd.length() < 4 || newPwd.length() > 64) {
            throw new ApiException(ApiServer.E_BAD_ARGS, "新密码需 4-64 字符");
        }
        s.server().auth().changePassword(user, newPwd);
        ok(s, id, Map.of("changed", true));
    }

    private record ServerInfo(int online, int max, double tps, long maxMem, long usedMem, String version, List<String> playerNames) {}

    private static void cmdServer(ApiSession s, String id) {
        ServerInfo info = onMainThread(s, () -> {
            MinecraftServer server = s.server().server();
            double tps;
            try {
                long[] tickTimes = server.getTickTimesNanos(); // 近 100 tick 平均
                double avg = java.util.Arrays.stream(tickTimes).average().orElse(0);
                tps = avg <= 0 ? 20.0 : Math.min(20.0, 1000.0 / (avg / 1_000_000.0));
            } catch (Exception e) {
                tps = 20.0;
            }
            Runtime rt = Runtime.getRuntime();
            List<String> names = server.getPlayerList().getPlayers().stream()
                    .map(p -> p.getGameProfile().getName()).toList();
            return new ServerInfo(server.getPlayerCount(), server.getPlayerList().getMaxPlayers(), tps,
                    rt.maxMemory(), rt.maxMemory() - rt.freeMemory(),
                    server.getServerVersion(), names);
        });
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("online", info.online());
        data.put("maxPlayers", info.max());
        data.put("tps", Math.round(info.tps() * 100.0) / 100.0);
        data.put("memUsedMb", info.usedMem() / 1024 / 1024);
        data.put("memMaxMb", info.maxMem() / 1024 / 1024);
        data.put("version", info.version());
        data.put("players", info.playerNames());
        ok(s, id, data);
    }

    private record PlayerRow(String name, String uuid, double x, double y, double z, String dim, int ping, int level, String gamemode) {}

    private static void cmdPlayers(ApiSession s, String id, Map<String, Object> args) {
        boolean full = Boolean.parseBoolean(String.valueOf(args.get("full")));
        if (full && s.role() != ApiSession.Role.ADMIN) {
            throw new ApiException(ApiServer.E_UNAUTHORIZED, "full 需要管理员会话");
        }
        List<PlayerRow> rows = onMainThread(s, () -> {
            List<PlayerRow> out = new ArrayList<>();
            for (ServerPlayer p : s.server().server().getPlayerList().getPlayers()) {
                out.add(new PlayerRow(
                        p.getGameProfile().getName(), p.getUUID().toString(),
                        Math.round(p.getX() * 10) / 10.0, Math.round(p.getY() * 10) / 10.0, Math.round(p.getZ() * 10) / 10.0,
                        p.level().dimension().location().toString(),
                        p.connection.latency(),
                        p.experienceLevel,
                        p.gameMode.getGameModeForPlayer().getName()));
            }
            return out;
        });
        List<Map<String, Object>> list = new ArrayList<>();
        for (PlayerRow r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", r.name());
            if (s.role() == ApiSession.Role.ADMIN && Boolean.parseBoolean(String.valueOf(args.get("full")))) {
                m.put("uuid", r.uuid());
                m.put("pos", List.of(r.x(), r.y(), r.z()));
                m.put("dim", r.dim());
                m.put("ping", r.ping());
                m.put("level", r.level());
                m.put("gamemode", r.gamemode());
            }
            list.add(m);
        }
        ok(s, id, Map.of("count", rows.size(), "players", list));
    }

    private static Map<String, Object> userToMap(User u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", u.name);
        m.put("role", u.role);
        m.put("banned", u.banned);
        m.put("banReason", u.banReason);
        m.put("registeredAt", u.registeredAt);
        m.put("lastLoginAt", u.lastLoginAt);
        m.put("lastLoginIp", u.lastLoginIp);
        return m;
    }

    private static void cmdListUsers(ApiSession s, String id) {
        // bridge 在 BRIDGE_COMMANDS 白名单内（QQ 侧已有群管理员鉴权），admin 会话自然放行
        if (s.role() != ApiSession.Role.BRIDGE) requireAdmin(s);
        List<Map<String, Object>> list = new ArrayList<>();
        for (User u : s.server().users().listSorted()) {
            list.add(userToMap(u));
        }
        ok(s, id, Map.of("count", list.size(), "users", list));
    }

    private static void cmdUserInfo(ApiSession s, String id, Map<String, Object> args) {
        requireAdmin(s);
        String user = require(args, "user");
        User u = s.server().users().get(user);
        if (u == null) {
            error(s, id, ApiServer.E_USER_NOT_FOUND, "用户不存在");
            return;
        }
        ok(s, id, userToMap(u));
    }

    private static void cmdRegisterAdmin(ApiSession s, String id, Map<String, Object> args) {
        requireAdmin(s);
        String user = require(args, "user");
        String pwd = require(args, "password");
        String role = arg(args, "role");
        var result = s.server().auth().register(user, pwd, role == null ? "player" : role, null);
        switch (result) {
            case OK -> ok(s, id, Map.of("user", user, "role", role == null ? "player" : role));
            case USER_EXISTS -> error(s, id, ApiServer.E_USER_EXISTS, "用户名已存在");
            case BAD_NAME -> error(s, id, ApiServer.E_BAD_ARGS, "用户名或密码不合法");
        }
    }

    private static void cmdSetRole(ApiSession s, String id, Map<String, Object> args) {
        requireAdmin(s);
        String user = require(args, "user");
        String role = require(args, "role");
        if (!role.equals("admin") && !role.equals("player")) {
            throw new ApiException(ApiServer.E_BAD_ARGS, "role 必须是 admin 或 player");
        }
        User u = s.server().users().get(user);
        if (u == null) {
            error(s, id, ApiServer.E_USER_NOT_FOUND, "用户不存在");
            return;
        }
        u.role = role;
        s.server().users().put(u);
        ok(s, id, Map.of("user", u.name, "role", role));
    }

    private static void cmdSetPassword(ApiSession s, String id, Map<String, Object> args) {
        String user = require(args, "user");
        String pwd = require(args, "password");
        boolean self = user.equals("me") || (s.sessionToken() == null && s.role() == ApiSession.Role.UNAUTH);
        // bridge 角色（QQ 侧已完成鉴权：自助重置仅限本人映射账号，管理员可重置任意账号）允许代设密码
        if (!self && s.role() != ApiSession.Role.BRIDGE) requireAdmin(s);
        if (self && s.role() == ApiSession.Role.UNAUTH) {
            throw new ApiException(ApiServer.E_UNAUTHORIZED, "请先登录");
        }
        User u = s.server().users().get(user.equals("me") ? s.server().validateAdminSession(s.sessionToken()) : user);
        if (u == null) {
            error(s, id, ApiServer.E_USER_NOT_FOUND, "用户不存在");
            return;
        }
        if (pwd.length() < 4 || pwd.length() > 64) {
            throw new ApiException(ApiServer.E_BAD_ARGS, "密码需 4-64 字符");
        }
        s.server().auth().changePassword(u.name, pwd);
        ok(s, id, Map.of("user", u.name, "changed", true));
    }

    private static void cmdDeleteUser(ApiSession s, String id, Map<String, Object> args) {
        requireAdmin(s);
        String user = require(args, "user");
        User removed = s.server().users().remove(user);
        if (removed == null) {
            error(s, id, ApiServer.E_USER_NOT_FOUND, "用户不存在");
            return;
        }
        // 在线则踢出
        s.server().auth().reconnects.revoke(removed.name);
        onMainThread(s, () -> s.server().auth().kickByName(s.server().server(), removed.name, "账号已被删除"));
        ok(s, id, Map.of("deleted", removed.name));
    }

    private static void cmdKick(ApiSession s, String id, Map<String, Object> args) {
        String user = require(args, "user");
        String reason = arg(args, "reason");
        Boolean kicked = onMainThread(s, () -> s.server().auth().kickByName(s.server().server(), user, reason));
        if (!kicked) {
            error(s, id, ApiServer.E_NOT_FOUND, "玩家不在线: " + user);
            return;
        }
        ok(s, id, Map.of("kicked", user));
    }

    private static void cmdBan(ApiSession s, String id, Map<String, Object> args, boolean ban) {
        requireAdmin(s);
        String user = require(args, "user");
        String reason = arg(args, "reason");
        User u = s.server().users().get(user);
        if (u == null) {
            error(s, id, ApiServer.E_USER_NOT_FOUND, "用户不存在");
            return;
        }
        u.banned = ban;
        u.banReason = ban ? (reason == null || reason.isEmpty() ? "已被封禁" : reason) : "";
        s.server().users().put(u);
        if (ban) {
            s.server().auth().reconnects.revoke(u.name);
            onMainThread(s, () -> s.server().auth().kickByName(s.server().server(), u.name, u.banReason));
        }
        ok(s, id, Map.of("user", u.name, "banned", ban));
    }

    private static void cmdSay(ApiSession s, String id, Map<String, Object> args) {
        String message = require(args, "message");
        onMainThread(s, () -> {
            s.server().auth().broadcast(s.server().server(), message);
            return true;
        });
        ok(s, id, Map.of("sent", true));
    }

    private static void cmdReload(ApiSession s, String id) {
        requireAdmin(s);
        var cfg = com.mcsgate.config.Config.load(s.server().server());
        s.server().auth().setConfig(cfg);
        s.server().setConfig(cfg);
        ok(s, id, Map.of("reloaded", true));
    }

    /**
     * 改账号名（nameLower 为键，改名 = 换键）。bridge 的 /rename 用：把 oldName 账号改成 newName。
     * 名字规则与注册一致； newName 未被占用；在线玩家踢出（用旧名登录态失效，需用新名重登）。
     */
    private static void cmdRenameUser(ApiSession s, String id, Map<String, Object> args) {
        String oldName = require(args, "old");
        String newName = require(args, "new");
        if (!newName.matches("[A-Za-z0-9_]{3,16}")) {
            throw new ApiException(ApiServer.E_BAD_ARGS, "新名字需 3-16 位字母数字下划线");
        }
        if (newName.matches("[0-9]+")) {
            throw new ApiException(ApiServer.E_BAD_ARGS, "名字不能是纯数字（避免与 QQ 号用户名混淆）");
        }
        User u = s.server().users().get(oldName);
        if (u == null) {
            error(s, id, ApiServer.E_USER_NOT_FOUND, "用户不存在: " + oldName);
            return;
        }
        if (s.server().users().exists(newName)) {
            error(s, id, ApiServer.E_USER_EXISTS, "新名字已被占用: " + newName);
            return;
        }
        String oldDisplay = u.name;
        u.name = newName;
        u.nameLower = newName.toLowerCase();
        s.server().users().rename(oldName, u);
        // 在线则踢出（离线认证按名字匹配，改名后必须用新名重登）
        s.server().auth().reconnects.revoke(oldDisplay);
        onMainThread(s, () -> s.server().auth().kickByName(s.server().server(), oldDisplay, "账号已改名为 " + newName + "，请用新名字重新登录"));
        ok(s, id, Map.of("old", oldDisplay, "new", newName));
    }
}
