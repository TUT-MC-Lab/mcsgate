package com.mcsgate.api;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mcsgate.auth.AuthService;
import com.mcsgate.auth.PasswordHash;
import com.mcsgate.config.Config;
import com.mcsgate.events.GameEventCollector;
import com.mcsgate.storage.User;
import com.mcsgate.storage.UserStore;
import com.sun.net.httpserver.HttpServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * TCP JSON-lines API。
 * 角色模型：unauth / admin（session token）/ bridge（静态 bridgeToken，订阅事件流）。
 * 每连接一个虚拟线程；游戏内操作统一 server.execute() 切回主线程。
 */
public class ApiServer {
    public static final Gson GSON = new GsonBuilder().serializeNulls().create();

    // 错误码
    public static final int E_BAD_JSON = 1;
    public static final int E_UNAUTHORIZED = 2;
    public static final int E_BAD_CREDENTIALS = 3;
    public static final int E_USER_EXISTS = 4;
    public static final int E_USER_NOT_FOUND = 5;
    public static final int E_SESSION_EXPIRED = 6;
    public static final int E_UNKNOWN_CMD = 7;
    public static final int E_BAD_ARGS = 8;
    public static final int E_FORBIDDEN = 9;
    public static final int E_RATE_LIMITED = 10;
    public static final int E_NOT_FOUND = 11;
    public static final int E_INTERNAL = 99;

    /** admin session token -> 过期时间戳(秒) */
    private final Map<String, Long> sessions = new ConcurrentHashMap<>();
    /** 当前 bridge 连接（可多个，一般一个） */
    private final List<ApiSession> bridgeSessions = new CopyOnWriteArrayList<>();

    private volatile Config cfg;
    private final UserStore users;
    private final AuthService auth;
    private final GameEventCollector events;
    private final MinecraftServer server;

    private ServerSocket serverSocket;
    private volatile boolean running;
    private final AtomicLong connCounter = new AtomicLong();
    /** ip -> (分钟槽 -> 计数) 简单限速 */
    private final Map<String, WindowCounter> connRate = new ConcurrentHashMap<>();

    public ApiServer(Config cfg, UserStore users, AuthService auth, GameEventCollector events, MinecraftServer server) {
        this.cfg = cfg;
        this.users = users;
        this.auth = auth;
        this.events = events;
        this.server = server;
        events.addSink(this::broadcastEvent);
    }

    // ---------- 生命周期 ----------

    public void start() throws IOException {
        running = true;
        serverSocket = new ServerSocket();
        serverSocket.bind(new InetSocketAddress(cfg.bindHost, cfg.port));
        Thread acceptThread = Thread.ofVirtual().name("mcsgate-accept").start(this::acceptLoop);
    }

    public void stop() {
        running = false;
        events.removeSink(this::broadcastEvent);
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {
        }
        synchronized (bridgeSessions) {
            for (ApiSession s : bridgeSessions) s.close();
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = serverSocket.accept();
                String ip = socket.getInetAddress() != null ? socket.getInetAddress().getHostAddress() : "?";
                if (!checkConnRate(ip)) {
                    socket.close();
                    continue;
                }
                socket.setSoTimeout(0);
                socket.setTcpNoDelay(true);
                ApiSession session = new ApiSession(this, socket, ip);
                Thread.ofVirtual().name("mcsgate-conn-" + connCounter.incrementAndGet()).start(session::run);
            } catch (IOException e) {
                if (running) {
                    com.mcsgate.McsgateMod.LOGGER.warn("API accept 异常", e);
                }
            }
        }
    }

    private boolean checkConnRate(String ip) {
        long minute = System.currentTimeMillis() / 60_000;
        WindowCounter c = connRate.computeIfAbsent(ip, k -> new WindowCounter());
        synchronized (c) {
            if (c.minute != minute) {
                c.minute = minute;
                c.count = 0;
            }
            c.count++;
            return c.count <= cfg.maxConnectionsPerMinute;
        }
    }

    private static class WindowCounter {
        long minute;
        int count;
    }

    // ---------- 事件广播 ----------

    void broadcastEvent(Map<String, Object> eventData) {
        synchronized (bridgeSessions) {
            for (ApiSession s : bridgeSessions) {
                Map<String, Object> msg = new java.util.LinkedHashMap<>();
                msg.put("type", "event");
                msg.putAll(eventData);
                s.send(msg);
            }
        }
    }

    void registerBridge(ApiSession s) {
        synchronized (bridgeSessions) {
            bridgeSessions.add(s);
        }
    }

    void unregisterBridge(ApiSession s) {
        synchronized (bridgeSessions) {
            bridgeSessions.remove(s);
        }
    }

    boolean validBridgeToken(String token) {
        return token != null && !token.isEmpty() && java.security.MessageDigest.isEqual(
                token.getBytes(StandardCharsets.UTF_8), cfg.bridgeToken.getBytes(StandardCharsets.UTF_8));
    }

    String createAdminSession(String name) {
        String token = UUID.randomUUID().toString().replace("-", "") + Long.toHexString(System.currentTimeMillis());
        sessions.put(token, System.currentTimeMillis() / 1000 + 12 * 3600);
        sessionOwner.put(token, name);
        return token;
    }

    /** token -> admin 用户名；过期/不存在返回 null */
    String validateAdminSession(String token) {
        if (token == null) return null;
        Long exp = sessions.get(token);
        if (exp == null) return null;
        if (exp < System.currentTimeMillis() / 1000) {
            sessions.remove(token);
            return null;
        }
        return sessionOwner.get(token);
    }

    private final Map<String, String> sessionOwner = new ConcurrentHashMap<>();

    void dropSession(String token) {
        sessions.remove(token);
        sessionOwner.remove(token);
    }

    MinecraftServer server() {
        return server;
    }

    Config cfg() {
        return cfg;
    }

    /** reload 配置后同步更新（限速等运行时读取的值才生效） */
    void setConfig(Config cfg) {
        this.cfg = cfg;
    }

    UserStore users() {
        return users;
    }

    AuthService auth() {
        return auth;
    }

    GameEventCollector events() {
        return events;
    }

    // ---------- 命令分发（供 ApiSession 调用） ----------

    void dispatch(ApiSession session, String id, String name, Map<String, Object> args) {
        ApiCommands.handle(session, id, name, args);
    }

    void sendResp(ApiSession session, String id, boolean ok, Object dataOrErr, int errCode) {
        Map<String, Object> resp = new java.util.LinkedHashMap<>();
        resp.put("type", "resp");
        resp.put("id", id);
        resp.put("ok", ok);
        if (ok) {
            resp.put("data", dataOrErr == null ? Map.of() : dataOrErr);
        } else {
            Map<String, Object> err = new java.util.LinkedHashMap<>();
            err.put("code", errCode);
            err.put("msg", String.valueOf(dataOrErr));
            resp.put("err", err);
        }
        session.send(resp);
    }
}
