package com.mcsgate.net;

import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterConfigurationTasksEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * MCSGate 双端网络：配置阶段登录请求/响应，以及进入世界前的登录配置任务。
 */
public final class McsgateNetwork {
    public static final String PROTOCOL_VERSION = "1";

    private McsgateNetwork() {}

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar(PROTOCOL_VERSION);
        registrar.configurationToServer(
                LoginResponsePayload.TYPE, LoginResponsePayload.STREAM_CODEC, McsgateNetwork::handleLoginResponse);
        registrar.configurationToClient(
                LoginRequestPayload.TYPE, LoginRequestPayload.STREAM_CODEC, McsgateNetwork::handleLoginRequest);
        registrar.configurationToClient(
                LoginResultPayload.TYPE, LoginResultPayload.STREAM_CODEC, McsgateNetwork::handleLoginResult);
    }

    public static void registerConfigurationTasks(RegisterConfigurationTasksEvent event) {
        if (event.getListener() instanceof ServerConfigurationPacketListenerImpl listener) {
            event.register(new LoginConfigurationTask(listener));
        }
    }

    public static void onServerTick(ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() % 20 == 0) {
            LoginConfigurationTask.tick();
        }
    }

    private static void handleLoginResponse(LoginResponsePayload payload, IPayloadContext context) {
        if (context.listener() instanceof ServerConfigurationPacketListenerImpl listener) {
            LoginConfigurationTask.onResponse(listener, payload, context);
        }
    }

    private static void handleLoginRequest(LoginRequestPayload payload, IPayloadContext context) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.mcsgate.client.ClientLoginBridge.handleRequest(payload, context);
        }
    }

    private static void handleLoginResult(LoginResultPayload payload, IPayloadContext context) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            com.mcsgate.client.ClientLoginBridge.handleResult(payload, context);
        }
    }
}
