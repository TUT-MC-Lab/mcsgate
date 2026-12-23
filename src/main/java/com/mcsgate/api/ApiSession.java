package com.mcsgate.api;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 单个 TCP 连接的会话：读循环（虚拟线程）+ 写队列。
 * 状态：unauth -> (hello token 认证) bridge | admin。
 */
public class ApiSession implements Runnable {
    public enum Role { UNAUTH, BRIDGE, ADMIN }

    private final ApiServer srv;
    private final Socket socket;
    private final String ip;
    private final ArrayBlockingQueue<Map<String, Object>> outQueue = new ArrayBlockingQueue<>(256);
    private volatile Role role = Role.UNAUTH;
    private volatile boolean closed;
    /** admin 会话 token（本连接用 token 登录时记录，logout 用） */
    private volatile String sessionToken;

    private static final int MAX_LINE = 64 * 1024;

    public ApiSession(ApiServer srv, Socket socket, String ip) {
        this.srv = srv;
        this.socket = socket;
        this.ip = ip;
    }

    public Role role() {
        return role;
    }

    public void setRole(Role r) {
        this.role = r;
    }

    public String ip() {
        return ip;
    }

    public String sessionToken() {
        return sessionToken;
    }

    public void setSessionToken(String t) {
        this.sessionToken = t;
    }

    public ApiServer server() {
        return srv;
    }

    public synchronized void send(Map<String, Object> msg) {
        if (closed) return;
        if (!outQueue.offer(msg)) {
            close(); // 写积压：断开慢消费者
        }
    }

    public void close() {
        if (closed) return;
        closed = true;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
        if (role == Role.BRIDGE) {
            srv.unregisterBridge(this);
        }
    }

    @Override
    public void run() {
        // 写线程
        Thread writer = Thread.ofVirtual().start(() -> {
            try {
                var w = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
                while (!closed) {
                    Map<String, Object> msg = outQueue.poll(1, TimeUnit.SECONDS);
                    if (msg == null) continue;
                    w.write(ApiServer.GSON.toJson(msg));
                    w.write('\n');
                    w.flush();
                }
            } catch (Exception ignored) {
            } finally {
                close();
            }
        });

        try {
            var r = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while (!closed && (line = r.readLine()) != null) {
                if (line.length() > MAX_LINE) {
                    close();
                    break;
                }
                if (line.isBlank()) continue;
                handleMessage(line);
            }
        } catch (IOException ignored) {
        } finally {
            close();
        }
    }

    private void handleMessage(String line) {
        Map<String, Object> msg;
        try {
            msg = ApiServer.GSON.fromJson(line, Map.class);
        } catch (Exception e) {
            sendError("-", ApiServer.E_BAD_JSON, "JSON 解析失败");
            return;
        }
        if (msg == null) return;
        String type = str(msg.get("type"));
        String id = str(msg.get("id"));
        switch (type) {
            case "hello" -> ApiCommands.hello(this, msg);
            case "ping" -> {
                Map<String, Object> pong = new LinkedHashMap<>();
                pong.put("type", "pong");
                if (!id.isEmpty()) pong.put("id", id);
                send(pong);
            }
            case "cmd" -> {
                String name = str(msg.get("name"));
                @SuppressWarnings("unchecked")
                Map<String, Object> args = msg.get("args") instanceof Map m ? (Map<String, Object>) m : new LinkedHashMap<>();
                srv.dispatch(this, id.isEmpty() ? "-" : id, name, args);
            }
            case "bye" -> close();
            default -> sendError(id.isEmpty() ? "-" : id, ApiServer.E_UNKNOWN_CMD, "未知消息类型: " + type);
        }
    }

    private void sendError(String id, int code, String message) {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("type", "resp");
        resp.put("id", id);
        resp.put("ok", false);
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("code", code);
        err.put("msg", message);
        resp.put("err", err);
        send(resp);
    }

    static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }
}
