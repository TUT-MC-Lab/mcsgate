package com.mcsgate.client;

import com.mcsgate.McsgateMod;
import com.mcsgate.auth.PasswordHash;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;
import java.util.prefs.Preferences;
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
    private static LoginRequestPayload request;
    private static String cacheId;
    private static byte[] pendingKey;

    private ClientLoginBridge() {}

    public static void handleRequest(LoginRequestPayload payload, IPayloadContext context) {
        clear();
        loginContext = context;
        request = payload;
        var server = Minecraft.getInstance().getCurrentServer();
        String address = server == null ? context.connection().getRemoteAddress().toString() : server.ip;
        String scope = address + "\n" + payload.username().toLowerCase(Locale.ROOT) + "\n" + payload.salt();
        cacheId = UUID.nameUUIDFromBytes(scope.getBytes(StandardCharsets.UTF_8)).toString();
        try {
            byte[] key = cache().getByteArray(cacheId, null);
            if (key != null && key.length == PasswordHash.KEY_LEN) {
                byte[] nonce = Base64.getDecoder().decode(payload.nonce());
                send(null, PasswordHash.resume(key, nonce, payload.username()));
                return;
            }
        } catch (RuntimeException e) {
            McsgateMod.LOGGER.warn("无法读取重连凭据，使用密码登录");
        }
        showPassword();
    }

    private static Preferences cache() {
        return Preferences.userRoot().node("com/mcsgate/reconnect");
    }

    private static void showPassword() {
        McsgateLoginScreen screen = new McsgateLoginScreen(request);
        loginScreen = screen;
        Minecraft.getInstance().setScreen(screen);
    }

    public static void handleResult(LoginResultPayload payload, IPayloadContext context) {
        if (loginContext == null || loginContext.connection() != context.connection() || pendingKey == null) return;
        try {
            if (payload.success()) cache().putByteArray(cacheId, pendingKey);
            else if (loginScreen == null) cache().remove(cacheId);
        } catch (RuntimeException e) {
            McsgateMod.LOGGER.warn("无法更新重连凭据");
        }
        pendingKey = null;
        if (!payload.success() && loginScreen == null) {
            showPassword();
            return;
        }
        McsgateLoginScreen screen = loginScreen;
        if (screen != null && Minecraft.getInstance().screen == screen) {
            screen.onResult(payload);
        }
    }

    static void send(McsgateLoginScreen source, PasswordHash.LoginProof proof) {
        IPayloadContext context = loginContext;
        if (context == null || source != loginScreen) return;
        pendingKey = proof.nextKey();
        try {
            context.reply(new LoginResponsePayload(false, proof.response()));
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
        clear();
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
        request = null;
        cacheId = null;
        pendingKey = null;
    }
}
