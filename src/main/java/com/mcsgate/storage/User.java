package com.mcsgate.storage;

/** 用户记录。role: "admin" | "player" */
public class User {
    public String name;
    public String nameLower;
    /** 离线模式 UUID（信息性，键用 nameLower） */
    public String uuid = "";
    public String role = "player";
    /** 格式: pbkdf2_sha256$&lt;iterations&gt;$&lt;saltB64&gt;$&lt;hashB64&gt; */
    public String passwordHash = "";
    public long registeredAt;
    public long lastLoginAt;
    public String lastLoginIp = "";
    public boolean banned;
    public String banReason = "";

    public boolean isAdmin() {
        return "admin".equals(role);
    }
}
