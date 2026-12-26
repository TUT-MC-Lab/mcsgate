package com.mcsgate;

import com.mcsgate.api.ApiServer;
import com.mcsgate.auth.AuthService;
import com.mcsgate.auth.AuthEventHandler;
import com.mcsgate.config.Config;
import com.mcsgate.events.GameEventCollector;
import com.mcsgate.net.McsgateNetwork;
import com.mcsgate.storage.UserStore;
import net.minecraft.server.MinecraftServer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;
import com.mojang.logging.LogUtils;

/**
 * MCSGate: 离线服认证 + TCP 管理 API + 事件推送。
 * 与 mcsgate-bridge（QQ bot）、mcsctl（CLI）配合使用。
 */
@Mod(McsgateMod.MODID)
public class McsgateMod {
    public static final String MODID = "mcsgate";
    public static final Logger LOGGER = LogUtils.getLogger();

    private static McsgateMod instance;

    private final UserStore userStore;
    private final AuthService authService;
    private final GameEventCollector eventCollector;
    private ApiServer apiServer;

    public McsgateMod(IEventBus modEventBus, ModContainer modContainer) {
        instance = this;

        this.userStore = new UserStore();
        this.authService = new AuthService(userStore);
        this.eventCollector = GameEventCollector.get(); // 全局单例：AuthEventHandler 等也经 get() 取，避免多实例分裂

        modEventBus.addListener(this::commonSetup);
        // 客户端仍需响应独立服发来的登录请求，但内置服（含开放到局域网）不发起认证。
        modEventBus.addListener(McsgateNetwork::registerPayloads);
        if (FMLEnvironment.dist == Dist.DEDICATED_SERVER) {
            registerDedicatedServerHandlers(modEventBus);
        }

        LOGGER.info("MCSGate loaded");
    }

    private void registerDedicatedServerHandlers(IEventBus modEventBus) {
        modEventBus.addListener(McsgateNetwork::registerConfigurationTasks);

        // 游戏侧事件（进退服/聊天、事件采集、生命周期）注册到 NeoForge 总线
        AuthEventHandler authHandler = new AuthEventHandler(authService);
        NeoForge.EVENT_BUS.register(authHandler);
        NeoForge.EVENT_BUS.addListener(authHandler::registerCommands);
        NeoForge.EVENT_BUS.register(eventCollector);
        NeoForge.EVENT_BUS.addListener(this::onServerStarted);
        NeoForge.EVENT_BUS.addListener(this::onServerStopping);
        NeoForge.EVENT_BUS.addListener(McsgateNetwork::onServerTick);
    }

    private void commonSetup(FMLCommonSetupEvent event) {
        LOGGER.info("MCSGate common setup");
    }

    private void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        Config cfg = Config.load(server);
        userStore.init(server, cfg);
        authService.bootstrapAdmin(cfg);
        eventCollector.markServerStarted();

        apiServer = new ApiServer(cfg, userStore, authService, eventCollector, server);
        try {
            apiServer.start();
        } catch (java.io.IOException e) {
            LOGGER.error("MCSGate API 启动失败（端口 {} 被占用？）", cfg.port, e);
            return;
        }

        LOGGER.info("MCSGate API listening on {}:{}, users={}", cfg.bindHost, cfg.port, userStore.count());
    }

    private void onServerStopping(ServerStoppingEvent event) {
        if (apiServer != null) {
            apiServer.stop();
            apiServer = null;
        }
        authService.reconnects.clear();
        userStore.save();
        LOGGER.info("MCSGate stopped");
    }

    public static McsgateMod get() {
        return instance;
    }

    public AuthService authService() {
        return authService;
    }

    public UserStore userStore() {
        return userStore;
    }
}
