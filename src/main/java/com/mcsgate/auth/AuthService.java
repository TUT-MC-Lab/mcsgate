package com.mcsgate.auth;

import com.mcsgate.config.Config;
import com.mcsgate.storage.User;
import com.mcsgate.storage.UserStore;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

/**
 * 认证业务：注册、登录校验、游戏内会话（冻结/踢出）。
 * 所有涉及 MinecraftServer/ServerPlayer 的方法必须在主线程调用（API 层用 server.execute 包裹）。
 */
public class AuthService {
    public final ReconnectSessions<net.minecraft.network.Connection> reconnects =
            new ReconnectSessions<>(System::nanoTime);
    private final UserStore users;
    private Config cfg;

    public AuthService(UserStore users) {
        this.users = users;
    }

    public void setConfig(Config cfg) {
        this.cfg = cfg;
    }

    public Config config() {
        return cfg;
    }

    public UserStore store() {
        return users;
    }

    /** bootstrap 管理员不存在时创建（导入过老玩家的库也能兜底） */
    public void bootstrapAdmin(Config cfg) {
        setConfig(cfg);
        if (users.exists(cfg.bootstrapAdminName)) return;
        User admin = new User();
        admin.name = cfg.bootstrapAdminName;
        admin.nameLower = admin.name.toLowerCase();
        admin.role = "admin";
        admin.passwordHash = PasswordHash.hash(cfg.bootstrapAdminPassword);
        admin.registeredAt = System.currentTimeMillis() / 1000;
        users.put(admin);
        com.mcsgate.McsgateMod.LOGGER.info("已创建 bootstrap 管理员: {}（请尽快修改密码）", admin.name);
    }

    // ---------- 纯数据操作（API 线程可调用） ----------

    public enum RegResult { OK, USER_EXISTS, BAD_NAME }

    public RegResult register(String name, String password, String role, String ip) {
        if (name == null || !name.matches("[A-Za-z0-9_]{3,16}")) return RegResult.BAD_NAME;
        if (password == null || password.length() < 4 || password.length() > 64) return RegResult.BAD_NAME;
        if (users.exists(name)) return RegResult.USER_EXISTS;
        User u = new User();
        u.name = name;
        u.nameLower = name.toLowerCase();
        u.uuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes()).toString();
        u.role = (role != null && role.equals("admin")) ? "admin" : "player";
        u.passwordHash = PasswordHash.hash(password);
        u.registeredAt = System.currentTimeMillis() / 1000;
        u.lastLoginIp = ip == null ? "" : ip;
        users.put(u);
        return RegResult.OK;
    }

    public enum LoginResult { OK, BAD_CREDENTIALS, BANNED }

    public LoginResult checkPassword(String name, String password) {
        User u = users.get(name);
        if (u == null || password == null) return LoginResult.BAD_CREDENTIALS;
        if (u.banned) return LoginResult.BANNED;
        return PasswordHash.verify(password, u.passwordHash) ? LoginResult.OK : LoginResult.BAD_CREDENTIALS;
    }

    public void changePassword(String name, String newPassword) {
        User u = users.get(name);
        if (u == null) throw new IllegalArgumentException("user not found");
        u.passwordHash = PasswordHash.hash(newPassword);
        reconnects.revoke(u.name);
        users.put(u);
    }

    /** 进服前认证用：按游戏名查找账号 */
    public User findUser(String name) {
        return users.get(name);
    }

    /** 进服前认证成功：更新登录记录（此阶段还没有 ServerPlayer） */
    public void recordLogin(String name, String ip) {
        User u = users.get(name);
        if (u == null) return;
        u.lastLoginAt = System.currentTimeMillis() / 1000;
        if (ip != null) u.lastLoginIp = ip;
        users.put(u);
    }

    public void kick(ServerPlayer player, String reason) {
        player.connection.disconnect(Component.literal("§e[MCSGate]§r " + reason));
    }

    /** API 层踢人（按用户名查找在线玩家）；返回是否找到并踢出。主线程调用 */
    public boolean kickByName(MinecraftServer server, String name, String reason) {
        ServerPlayer p = server.getPlayerList().getPlayerByName(name);
        if (p == null) return false;
        kick(p, reason == null || reason.isEmpty() ? "已被管理员踢出" : reason);
        return true;
    }

    /** 广播消息到所有在线玩家（主线程） */
    public void broadcast(MinecraftServer server, String message) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            p.sendSystemMessage(Component.literal("§6[广播]§r " + message));
        }
    }
}
