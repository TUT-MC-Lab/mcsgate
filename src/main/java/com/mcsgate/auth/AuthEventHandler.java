package com.mcsgate.auth;

import com.mcsgate.McsgateMod;
import com.mcsgate.events.GameEventCollector;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * 进入世界后的账号辅助事件：进退服推送、聊天记录和 /changepwd。
 *
 * <p>玩家登录认证已前移到连接配置阶段（见 {@code com.mcsgate.net}）：玩家进入世界前
 * 必须通过 MCSGate 的连接期认证界面。因此这里不再创建登录冻结状态，也不处理
 * /login /register /autologin；Numen 等服务端假玩家因此不会误入玩家认证流程。</p>
 */
public class AuthEventHandler {
    private final AuthService auth;

    public AuthEventHandler(AuthService auth) {
        this.auth = auth;
    }

    public void registerCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("changepwd")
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
        McsgateMod.LOGGER.info("游戏内命令已注册: /changepwd");
    }

    // ---------- 进服/退服与聊天事件 ----------

    @SubscribeEvent
    public void onPlayerJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            GameEventCollector.get().pushJoin(nameOf(sp));
        }
    }

    @SubscribeEvent
    public void onPlayerLeave(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) {
            if (sp.connection != null) auth.reconnects.leave(nameOf(sp), sp.connection.getConnection());
            GameEventCollector.get().pushLeave(nameOf(sp));
        }
    }

    @SubscribeEvent
    public void onChat(ServerChatEvent event) {
        GameEventCollector.get().pushChat(nameOf(event.getPlayer()), event.getRawText());
    }

    private static String nameOf(ServerPlayer p) {
        return p.getGameProfile().getName();
    }

    private void handleChangePwd(ServerPlayer sp, String oldPwd, String newPwd) {
        if (auth.checkPassword(nameOf(sp), oldPwd) != AuthService.LoginResult.OK) {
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
