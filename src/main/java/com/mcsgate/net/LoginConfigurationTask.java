package com.mcsgate.net;

import com.mcsgate.McsgateMod;
import com.mcsgate.auth.AuthService;
import com.mcsgate.auth.PasswordHash;
import com.mcsgate.storage.User;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.neoforged.neoforge.network.configuration.ICustomConfigurationTask;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.net.InetSocketAddress;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 连接配置阶段的强制登录任务。
 *
 * <p>玩家完成 vanilla / NeoForge 登录握手后、收到 JoinWorld 之前，服务端发送一次性挑战，
 * 客户端弹出只输入密码的界面并回复密码证明。校验通过后才放行玩家进入世界；未注册、
 * 封禁、超时或取消都会在进入世界前断开。密码错误不限制次数，只提示重试。</p>
 */
public final class LoginConfigurationTask implements ICustomConfigurationTask {
    public static final ConfigurationTask.Type TYPE = new ConfigurationTask.Type("mcsgate:login");
    private static final SecureRandom RNG = new SecureRandom();
    /** 仅主线程访问：配置任务、默认主线程 payload handler、ServerTickEvent 都在主线程。 */
    private static final Map<ServerConfigurationPacketListenerImpl, LoginConfigurationTask> PENDING = new HashMap<>();

    private final ServerConfigurationPacketListenerImpl listener;
    private final String username;
    private final byte[] nonce = new byte[32];
    private long deadlineNanos;
    private boolean finished;

    public LoginConfigurationTask(ServerConfigurationPacketListenerImpl listener) {
        this.listener = listener;
        this.username = listener.getOwner().getName();
        RNG.nextBytes(nonce);
    }

    @Override
    public void run(Consumer<CustomPacketPayload> sender) {
        AuthService auth = McsgateMod.get().authService();
        if (auth.config() == null) {
            disconnect("服务器正在启动，请稍后重试。");
            return;
        }
        User user = auth.findUser(username);
        if (user == null) {
            disconnect("该账号未注册，请先使用 mcsctl 注册后再进服。");
            return;
        }
        if (user.banned) {
            disconnect("你已被封禁" + (user.banReason == null || user.banReason.isEmpty() ? "" : "：" + user.banReason));
            return;
        }

        PasswordHash.Parameters params;
        try {
            params = PasswordHash.parameters(user.passwordHash);
        } catch (RuntimeException e) {
            McsgateMod.LOGGER.error("账号 {} 的密码哈希格式异常", username, e);
            disconnect("账号配置异常，请联系管理员。");
            return;
        }

        long timeoutSeconds = Math.max(1, auth.config().loginTimeoutSeconds);
        deadlineNanos = System.nanoTime() + timeoutSeconds * 1_000_000_000L;
        PENDING.put(listener, this);
        sender.accept(new LoginRequestPayload(
                username,
                params.iterations(),
                Base64.getEncoder().encodeToString(params.salt()),
                Base64.getEncoder().encodeToString(nonce)));
    }

    @Override
    public ConfigurationTask.Type type() {
        return TYPE;
    }

    static void onResponse(ServerConfigurationPacketListenerImpl listener, LoginResponsePayload payload, IPayloadContext context) {
        LoginConfigurationTask task = PENDING.get(listener);
        if (task != null) task.handle(payload, context);
    }

    private void handle(LoginResponsePayload payload, IPayloadContext context) {
        if (finished) return;
        if (System.nanoTime() - deadlineNanos >= 0) {
            disconnect("登录超时。");
            return;
        }
        if (payload.cancel()) {
            disconnect("已取消登录。");
            return;
        }

        AuthService auth = McsgateMod.get().authService();
        User user = auth.findUser(username);
        if (user == null) {
            disconnect("该账号未注册，请先使用 mcsctl 注册后再进服。");
            return;
        }
        if (user.banned) {
            disconnect("你已被封禁" + (user.banReason == null || user.banReason.isEmpty() ? "" : "：" + user.banReason));
            return;
        }

        boolean ok = auth.reconnects.authenticate(username, user.passwordHash, nonce, payload.proof(), context.connection());
        if (ok) {
            finished = true;
            PENDING.remove(listener);
            auth.recordLogin(username, remoteIp(context.connection()));
            context.reply(new LoginResultPayload(true, "登录成功，正在进入服务器……"));
            context.finishCurrentTask(TYPE);
            McsgateMod.LOGGER.info("玩家 {} 进服前认证成功", username);
            return;
        }

        context.reply(new LoginResultPayload(false, "密码错误，请重试。"));
    }

    private void disconnect(String reason) {
        finished = true;
        PENDING.remove(listener);
        if (listener.getConnection().isConnected()) {
            listener.disconnect(Component.literal("§e[MCSGate]§r " + reason));
        }
    }

    private static String remoteIp(Connection connection) {
        if (connection.getRemoteAddress() instanceof InetSocketAddress inet
                && inet.getAddress() != null) {
            return inet.getAddress().getHostAddress();
        }
        return "";
    }

    /** 每个服务端 tick 由 McsgateNetwork 调用；逐秒检查连接期登录超时。 */
    static void tick() {
        McsgateMod.get().authService().reconnects.prune();
        if (PENDING.isEmpty()) return;
        long now = System.nanoTime();
        for (LoginConfigurationTask task : List.copyOf(PENDING.values())) {
            if (task.finished) continue;
            if (!task.listener.getConnection().isConnected()) {
                // 客户端已经断开（例如在验证中取消后本地断开），立即释放任务，避免等到超时。
                task.finished = true;
                PENDING.remove(task.listener);
            } else if (now >= task.deadlineNanos) {
                task.disconnect("登录超时。");
            }
        }
    }
}
