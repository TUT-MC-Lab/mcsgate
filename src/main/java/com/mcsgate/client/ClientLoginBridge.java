package com.mcsgate.client;

import com.mcsgate.McsgateMod;
import com.mcsgate.net.LoginRequestPayload;
import com.mcsgate.net.LoginResponsePayload;
import com.mcsgate.net.LoginResultPayload;
import net.minecraft.client.Minecraft;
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

    public static void clear() {
        loginContext = null;
        loginScreen = null;
    }
}
