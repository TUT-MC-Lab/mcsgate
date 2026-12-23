package com.mcsgate.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mcsgate.config.Config;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * users.json 持久化。以 nameLower 为唯一键；原子写（tmp + ATOMIC_MOVE），保留 .bak。
 */
public class UserStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static class Root {
        public int version = 1;
        public List<User> users = new ArrayList<>();
    }

    private final Map<String, User> byName = new ConcurrentHashMap<>();
    private Path filePath;
    private boolean dirty;

    public synchronized void init(MinecraftServer server, Config cfg) {
        filePath = Path.of("").toAbsolutePath().resolve("mcsgate").resolve("users.json");
        try {
            Files.createDirectories(filePath.getParent());
            if (Files.exists(filePath)) {
                Root root = GSON.fromJson(Files.readString(filePath, StandardCharsets.UTF_8), Root.class);
                if (root != null) {
                    for (User u : root.users) {
                        byName.put(u.nameLower, u);
                    }
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("users.json 读取失败: " + filePath, e);
        }
    }

    public synchronized User get(String name) {
        return byName.get(name.toLowerCase());
    }

    public synchronized List<User> all() {
        return new ArrayList<>(byName.values());
    }

    public synchronized int count() {
        return byName.size();
    }

    public synchronized boolean exists(String name) {
        return byName.containsKey(name.toLowerCase());
    }

    public synchronized void put(User user) {
        byName.put(user.nameLower, user);
        dirty = true;
        save();
    }

    /** 改名：user 的 name/nameLower 已更新为 newName，按旧键移除后按新键重挂并落盘。 */
    public synchronized void rename(String oldName, User user) {
        byName.remove(oldName.toLowerCase());
        byName.put(user.nameLower, user);
        dirty = true;
        save();
    }

    public synchronized User remove(String name) {
        User u = byName.remove(name.toLowerCase());
        if (u != null) {
            dirty = true;
            save();
        }
        return u;
    }

    /** 按注册顺序（name 排序）列出全部 */
    public synchronized List<User> listSorted() {
        List<User> list = new ArrayList<>(byName.values());
        list.sort((a, b) -> a.nameLower.compareToIgnoreCase(b.nameLower));
        return list;
    }

    public synchronized void save() {
        if (filePath == null) return;
        Root root = new Root();
        root.users.addAll(byName.values());
        try {
            Path tmp = filePath.resolveSibling(filePath.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
            if (Files.exists(filePath)) {
                Files.move(filePath, filePath.resolveSibling(filePath.getFileName() + ".bak"), StandardCopyOption.REPLACE_EXISTING);
            }
            Files.move(tmp, filePath, StandardCopyOption.ATOMIC_MOVE);
            dirty = false;
        } catch (IOException e) {
            throw new RuntimeException("users.json 写入失败", e);
        }
    }

    public synchronized boolean isEmpty() {
        return byName.isEmpty();
    }
}
