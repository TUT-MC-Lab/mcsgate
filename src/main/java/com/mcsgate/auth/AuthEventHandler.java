package com.mcsgate.auth;

import com.mcsgate.McsgateMod;
import com.mcsgate.events.GameEventCollector;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * 认证事件组：进服挂起（冻结）、聊天 /login /register 拦截、防伤害、防交互、超时踢出。
 * 21.11 实测 API：
 * - PlayerTickEvent.Pre/Post 在 net.neoforged.neoforge.event.tick
 * - 玩家名: player.getGameProfile().getName()（record 访问器）
 */
public class AuthEventHandler {
    private static final java.util.Set<String> AUTH_COMMANDS = java.util.Set.of("/autologin", "/login", "/l", "/register", "/reg", "/changepwd");

    private final AuthService auth;

    public AuthEventHandler(AuthService auth) {
        this.auth = auth;
    }

    // ---------- Brigadier 命令注册（客户端本地命令树必须有 /login /register，否则输入被客户端拦截根本发不到服务器） ----------

    public void registerCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();
        d.register(Commands.literal("autologin")
                .executes(ctx -> autoLogin(ctx.getSource().getPlayerOrException(), ""))
                .then(Commands.argument("token", StringArgumentType.word())
                    .executes(ctx -> autoLogin(ctx.getSource().getPlayerOrException(),
                            StringArgumentType.getString(ctx, "token")))));
        d.register(Commands.literal("login")
                .then(Commands.argument("password", StringArgumentType.word())
                        .executes(ctx -> {
                            if (ctx.getSource().getEntity() instanceof ServerPlayer sp) {
                                LoginState st = LoginState.PENDING.get(sp.getUUID());
                                if (st == null) {
                                    sp.sendSystemMessage(Component.literal("§a[MCSGate]§r 你已登录"));
                                } else {
                                    handleLogin(sp, st, StringArgumentType.getString(ctx, "password"));
                                }
                            }
                            return 1;
                        })));
        d.register(Commands.literal("l")
                .then(Commands.argument("password", StringArgumentType.word())
                        .executes(ctx -> {
                            if (ctx.getSource().getEntity() instanceof ServerPlayer sp) {
                                LoginState st = LoginState.PENDING.get(sp.getUUID());
                                if (st == null) {
                                    sp.sendSystemMessage(Component.literal("§a[MCSGate]§r 你已登录"));
                                } else {
                                    handleLogin(sp, st, StringArgumentType.getString(ctx, "password"));
                                }
                            }
                            return 1;
                        })));
        d.register(Commands.literal("register")
                .then(Commands.argument("password", StringArgumentType.word())
                        .executes(ctx -> {
                            if (ctx.getSource().getEntity() instanceof ServerPlayer sp) {
                                LoginState st = LoginState.PENDING.get(sp.getUUID());
                                if (st == null) {
                                    sp.sendSystemMessage(Component.literal("§a[MCSGate]§r 你已登录"));
                                } else if (st.status != LoginState.Status.WAITING_REGISTER) {
                                    sp.sendSystemMessage(Component.literal("§e[MCSGate]§r 你已注册，请用 /login <密码> 登录"));
                                } else {
                                    handleRegister(sp, st, StringArgumentType.getString(ctx, "password"));
                                }
                            }
                            return 1;
                        })));
        d.register(Commands.literal("reg")
                .then(Commands.argument("password", StringArgumentType.word())
                        .executes(ctx -> {
                            if (ctx.getSource().getEntity() instanceof ServerPlayer sp) {
                                LoginState st = LoginState.PENDING.get(sp.getUUID());
                                if (st == null) {
                                    sp.sendSystemMessage(Component.literal("§a[MCSGate]§r 你已登录"));
                                } else if (st.status != LoginState.Status.WAITING_REGISTER) {
                                    sp.sendSystemMessage(Component.literal("§e[MCSGate]§r 你已注册，请用 /login <密码> 登录"));
                                } else {
                                    handleRegister(sp, st, StringArgumentType.getString(ctx, "password"));
                                }
                            }
                            return 1;
                        })));
        d.register(Commands.literal("changepwd")
                .then(Commands.argument("old", StringArgumentType.word())
                        .then(Commands.argument("new", StringArgumentType.word())
                                .executes(ctx -> {
                                    if (ctx.getSource().getEntity() instanceof ServerPlayer sp) {
                                        handleChangePwd(sp,
                                                StringArgumentType.getString(ctx, "old"),
                                                StringArgumentType.getString(ctx, "new"));
                                    }
                                    return 1;
                                }))));
        McsgateMod.LOGGER.info("游戏内命令已注册: /login /l /register /reg /changepwd");
    }

    private int autoLogin(ServerPlayer sp, String token) {
        LoginState st = LoginState.PENDING.get(sp.getUUID());
        if (st == null) return 0;
        if (LaunchTokens.consume(token, st.name)) {
            auth.completeAuth(sp);
            McsgateMod.LOGGER.info("玩家 {} 自动登录成功", st.name);
            return 1;
        }
        sp.sendSystemMessage(Component.literal("自动登录令牌无效或已过期，请输入 /login <密码>"));
        return 0;
    }

    private static String nameOf(ServerPlayer p) {
        return p.getGameProfile().getName();
    }

    // ---------- 进服/退服 ----------

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onPlayerJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            auth.onPlayerJoin(sp);
            GameEventCollector.get().pushJoin(nameOf(sp));
        }
    }

    @SubscribeEvent
    public void onPlayerLeave(PlayerEvent.PlayerLoggedOutEvent event) {
        LoginState.PENDING.remove(event.getEntity().getUUID());
        if (event.getEntity() instanceof ServerPlayer sp) {
            GameEventCollector.get().pushLeave(nameOf(sp));
        }
    }

    // ---------- 冻结：清速度（不再每秒 teleport 回锚点） ----------

    @SubscribeEvent
    public void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) return;
        LoginState st = LoginState.PENDING.get(sp.getUUID());
        if (st == null) return;
        // 只清速度，让冻结的玩家不会自己飘走。
        // 原先这里每 20 tick 把玩家 teleport 回进服锚点，但如果玩家是在半空中进的服
        // （空中掉线重连、站在下落方块 / Create 装置上），服务端会一直把人拽回空中，
        // 客户端永远上报不了 onGround，原版 ServerGamePacketListenerImpl 会在 80 tick 后
        // 以 "was kicked for floating too long!" / "Flying is not enabled" 踢人。
        // 所以去掉了回锚点传送：不传送，玩家自己落到地面，落地判定交回原版处理。
        sp.setDeltaMovement(0, 0, 0);
    }

    // ---------- 冻结：防伤害 ----------

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onIncomingDamage(LivingIncomingDamageEvent event) {
        var entity = event.getEntity();
        var source = event.getSource().getEntity();
        if (LoginState.isFrozen(entity.getUUID())
                || source instanceof ServerPlayer sp && LoginState.isFrozen(sp.getUUID())) {
            event.setCanceled(true);
        }
    }

    // ---------- 冻结：防交互 ----------

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (LoginState.isFrozen(event.getEntity().getUUID())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (LoginState.isFrozen(event.getEntity().getUUID())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (LoginState.isFrozen(event.getEntity().getUUID())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onEntityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        if (LoginState.isFrozen(event.getEntity().getUUID())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (LoginState.isFrozen(event.getEntity().getUUID())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onAttackEntity(AttackEntityEvent event) {
        if (LoginState.isFrozen(event.getEntity().getUUID())) event.setCanceled(true);
    }

    // ---------- 聊天：拦截 /login /register，其余未登录消息一律吞掉 ----------

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onChat(ServerChatEvent event) {
        ServerPlayer sp = event.getPlayer();
        String raw = event.getRawText().trim();
        if (raw.equalsIgnoreCase("/autologin") || raw.regionMatches(true, 0, "/autologin ", 0, 11)) {
            event.setCanceled(true);
            autoLogin(sp, raw.substring(10).trim());
            return;
        }
        LoginState st = LoginState.PENDING.get(sp.getUUID());
        if (st == null) {
            GameEventCollector.get().pushChat(nameOf(sp), event.getRawText());
            return; // 已登录，正常放行
        }
        // 未登录：拦截所有聊天
        event.setCanceled(true);
        String text = event.getRawText().trim();
        String lower = text.toLowerCase();
        if (lower.startsWith("/login ") || lower.startsWith("/l ")) {
            String pwd = text.substring(text.indexOf(' ') + 1).trim();
            handleLogin(sp, st, pwd);
        } else if (lower.equals("/login") || lower.equals("/l")) {
            sp.sendSystemMessage(Component.literal("§c[MCSGate]§r 用法: /login <密码>"));
        } else if (lower.startsWith("/register ") || lower.startsWith("/reg ")) {
            if (st.status != LoginState.Status.WAITING_REGISTER) {
                sp.sendSystemMessage(Component.literal("§c[MCSGate]§r 你已注册，请用 /login <密码> 登录"));
                return;
            }
            String pwd = text.substring(text.indexOf(' ') + 1).trim();
            handleRegister(sp, st, pwd);
        } else if (lower.equals("/register") || lower.equals("/reg")) {
            sp.sendSystemMessage(Component.literal("§c[MCSGate]§r 用法: /register <密码>"));
        } else if (lower.startsWith("/changepwd")) {
            sp.sendSystemMessage(Component.literal("§c[MCSGate]§r 请先登录后再修改密码"));
        } else {
            sp.sendSystemMessage(Component.literal("§e[MCSGate]§r 请先登录: /login <密码>"));
        }
    }

    // ---------- 命令：未登录时只放行认证命令 ----------

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onCommand(CommandEvent event) {
        if (!(event.getParseResults().getContext().getSource().getEntity() instanceof ServerPlayer sp)) return;
        LoginState st = LoginState.PENDING.get(sp.getUUID());
        if (st == null) return;
        String raw = event.getParseResults().getReader().getString().trim().toLowerCase();
        // Brigadier 的 reader 字符串不带前导 "/"，统一补上再对白名单匹配
        final String line = raw.startsWith("/") ? raw : "/" + raw;
        boolean allowed = AUTH_COMMANDS.stream().anyMatch(c -> line.equals(c) || line.startsWith(c + " "));
        // /login /register 在聊天层已被 ServerChatEvent cancel 并处理，不会真正走到命令；
        // 这里防的是其它命令（含 //wand 等）绕过。
        if (!allowed) {
            event.setCanceled(true);
        }
    }

    // ---------- 服务器 tick：超时检查（每秒） ----------

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() % 20 == 0) {
            auth.checkTimeouts(event.getServer());
        }
    }

    // ---------- 业务 ----------

    private void handleLogin(ServerPlayer sp, LoginState st, String pwd) {
        var result = auth.checkPassword(st.name, pwd);
        switch (result) {
            case OK -> {
                auth.completeAuth(sp);
                McsgateMod.LOGGER.info("玩家 {} 登录成功", st.name);
            }
            case BAD_CREDENTIALS -> auth.failAttempt(sp, st);
            case BANNED -> auth.kick(sp, "你已被封禁");
        }
    }

    private void handleRegister(ServerPlayer sp, LoginState st, String pwd) {
        var result = auth.register(nameOf(sp), pwd, "player", sp.getIpAddress());
        switch (result) {
            case OK -> {
                auth.completeAuth(sp);
                sp.sendSystemMessage(Component.literal("§a[MCSGate]§r 注册并登录成功！"));
            }
            case USER_EXISTS -> {
                // 已注册（比如 CLI 注册过）：转为等待登录
                st.status = LoginState.Status.WAITING_LOGIN;
                sp.sendSystemMessage(Component.literal("§e[MCSGate]§r 用户名已存在，请用 /login <密码> 登录"));
            }
            case BAD_NAME -> sp.sendSystemMessage(Component.literal(
                    "§c[MCSGate]§r 密码不合法（4-64 字符，用户名 3-16 位字母数字下划线）"));
        }
    }

    private void handleChangePwd(ServerPlayer sp, String oldPwd, String newPwd) {
        var result = auth.checkPassword(nameOf(sp), oldPwd);
        if (result != AuthService.LoginResult.OK) {
            sp.sendSystemMessage(Component.literal("§c[MCSGate]§r 原密码错误"));
            return;
        }
        if (newPwd.length() < 4 || newPwd.length() > 64) {
            sp.sendSystemMessage(Component.literal("§c[MCSGate]§r 新密码需 4-64 字符"));
            return;
        }
        auth.changePassword(nameOf(sp), newPwd);
        sp.sendSystemMessage(Component.literal("§a[MCSGate]§r 密码修改成功"));
    }
}
