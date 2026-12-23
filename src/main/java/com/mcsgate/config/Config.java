package com.mcsgate.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * mod 配置：&lt;server根&gt;/config/mcsgate.json。
 * 首次启动不存在时自动生成（bridgeToken 随机）。
 */
public class Config {
    public int launchTokenTtlSeconds = 300;
    public String neoforgeVersion = "21.1.266";
    /** API 监听地址；生产建议 0.0.0.0（容器内）由端口映射控制暴露面 */
    public String bindHost = "0.0.0.0";
    /** TCP API 端口 */
    public int port = 25585;
    /** bridge 长连接令牌（hello auth.kind=token） */
    public String bridgeToken = "";
    /** bootstrap 管理员：users.json 为空时自动创建 */
    public String bootstrapAdminName = "admin";
    public String bootstrapAdminPassword = "";
    /** 登录超时秒数 */
    public int loginTimeoutSeconds = 60;
    /** 密码错误最大次数 */
    public int maxLoginAttempts = 3;
    /** 是否允许游戏内 /register */
    public boolean allowInGameRegister = true;
    /** 是否推送聊天事件到 bridge */
    public boolean pushChatEvents = false;
    /** 每 IP 每分钟最大连接数 */
    public int maxConnectionsPerMinute = 10;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static Config load(MinecraftServer server) {
        Path dir = server.getServerDirectory();
        // 服务端工作目录即 server 根（itzg 容器内为 /data）
        Path cfgPath = resolveConfigPath(server);
        Config cfg = new Config();
        if (Files.exists(cfgPath)) {
            try {
                String json = Files.readString(cfgPath, StandardCharsets.UTF_8);
                cfg = GSON.fromJson(json, Config.class);
                if (cfg == null) cfg = new Config();
            } catch (Exception e) {
                throw new IllegalStateException("mcsgate.json 解析失败: " + cfgPath, e);
            }
        }
        boolean changed = false;
        if (cfg.bridgeToken == null || cfg.bridgeToken.isBlank()) {
            cfg.bridgeToken = randomToken();
            changed = true;
        }
        if (cfg.bootstrapAdminPassword == null || cfg.bootstrapAdminPassword.isBlank()) {
            cfg.bootstrapAdminPassword = randomToken();
            changed = true;
            Config.LOGGER_at_warn("已生成随机 bootstrap 管理员密码: " + cfg.bootstrapAdminName + " / " + cfg.bootstrapAdminPassword);
        }
        if (changed || !Files.exists(cfgPath)) {
            try {
                Files.createDirectories(cfgPath.getParent());
                Files.writeString(cfgPath, GSON.toJson(cfg), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new IllegalStateException("无法写入 mcsgate.json: " + cfgPath, e);
            }
        }
        return cfg;
    }

    private static Path resolveConfigPath(MinecraftServer server) {
        // 1.21.x: getServerDirectory() 不存在了，用世界目录的上级。这里通过 server.storageSource 不可靠，
        // 直接约定: mod 数据放 <world目录>/../mcsgate —— 不行，改用系统属性兜底。
        // 实际上 NeoForge 服务端进程 user.dir 即 server 根（itzg 容器内 /data），因此:
        return Path.of("").toAbsolutePath().resolve("config").resolve("mcsgate.json");
    }

    private static final SecureRandom RNG = new SecureRandom();

    public static String randomToken() {
        byte[] b = new byte[24];
        RNG.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static void LOGGER_at_warn(String msg) {
        com.mcsgate.McsgateMod.LOGGER.warn(msg);
    }
}
