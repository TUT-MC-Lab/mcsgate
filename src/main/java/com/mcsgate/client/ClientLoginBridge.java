package com.mcsgate.client;

import com.mcsgate.McsgateMod;
import com.mcsgate.net.LoginRequestPayload;
import com.mcsgate.net.LoginResponsePayload;
import com.mcsgate.net.LoginResultPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** 客户端连接期登录界面的网络黏合：保存本次配置连接的上下文并把界面输入发回服务端。 */
public final class ClientLoginBridge {
    private static IPayloadContext loginContext;
    private static McsgateLoginScreen loginScreen;

    private ClientLoginBridge() {}

    public static void handleRequest(LoginRequestPayload payload, IPayloadContext context) {
        loginContext = context;
        McsgateLoginScreen screen = new McsgateLoginScreen(payload);
        loginScreen = screen;
        Minecraft.getInstance().setScreen(screen);
    }

    public static void handleResult(LoginResultPayload payload) {
        McsgateLoginScreen screen = loginScreen;
        if (screen != null && Minecraft.getInstance().screen == screen) {
            screen.onResult(payload);
        }
    }

    static void send(LoginResponsePayload payload) {
        IPayloadContext context = loginContext;
        if (context == null) return;
        try {
            context.reply(payload);
        } catch (RuntimeException e) {
            McsgateMod.LOGGER.warn("发送 MCSGate 登录响应失败", e);
        }
    }

    /**
     * 取消登录：先尽力通知服务端取消，再立即关闭客户端本地连接。
     *
     * <p>不等待服务端回包，也不依赖配置任务的结束顺序；即使服务端响应慢或连接卡住，
     * 客户端也会马上退出这次连接，不会停在“正在取消登录”。</p>
     */
    static void cancel() {
        IPayloadContext context = loginContext;
        loginContext = null;
        loginScreen = null;
        if (context == null) return;
        try {
            context.reply(new LoginResponsePayload(true, ""));
        } catch (RuntimeException e) {
            McsgateMod.LOGGER.warn("发送 MCSGate 取消登录消息失败", e);
        }
        try {
            if (context.connection().isConnected()) {
                context.connection().disconnect(Component.literal("§e[MCSGate]§r 已取消登录。"));
            }
        } catch (RuntimeException e) {
            McsgateMod.LOGGER.warn("关闭 MCSGate 登录连接失败", e);
        }
    }

    public static void clear() {
        loginContext = null;
        loginScreen = null;
    }
}
