package com.mcsgate.auth;

import javax.crypto.SecretKeyFactory;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.crypto.spec.PBEKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

/** PBKDF2WithHmacSHA256，纯 JDK 实现。格式: pbkdf2_sha256$iterations$saltB64$hashB64 */
public final class PasswordHash {
    public static final int ITERATIONS = 210_000;
    public static final int SALT_LEN = 16;
    public static final int KEY_LEN = 32;
    private static final SecureRandom RNG = new SecureRandom();

    private PasswordHash() {}

    /** 密码哈希里公开的参数（不泄露最终密钥）。 */
    public record Parameters(int iterations, byte[] salt) {}

    private record Parsed(int iterations, byte[] salt, byte[] key) {}

    public static String hash(String password) {
        byte[] salt = new byte[SALT_LEN];
        RNG.nextBytes(salt);
        byte[] dk = pbkdf2(password.toCharArray(), salt, ITERATIONS);
        return "pbkdf2_sha256$" + ITERATIONS + "$"
                + Base64.getEncoder().encodeToString(salt) + "$"
                + Base64.getEncoder().encodeToString(dk);
    }

    public static boolean verify(String password, String stored) {
        try {
            Parsed parsed = parse(stored);
            byte[] actual = pbkdf2(password.toCharArray(), parsed.salt(), parsed.iterations());
            return constantTimeEquals(parsed.key(), actual);
        } catch (Exception e) {
            return false;
        }
    }

    /** 解析存储的哈希参数，供进服前 challenge-response 认证下发盐和迭代次数。 */
    public static Parameters parameters(String stored) {
        Parsed parsed = parse(stored);
        return new Parameters(parsed.iterations(), parsed.salt());
    }

    /**
     * 客户端计算登录证明：用密码和服务器下发的盐做 PBKDF2，得到与存储哈希一致的密钥，
     * 再对 nonce + 用户名做 HMAC-SHA256。密码本身不经过网络。
     */
    public record LoginProof(String response, byte[] nextKey) {}

    public static LoginProof proof(String password, int iterations, byte[] salt, byte[] nonce, String username) {
        byte[] key = pbkdf2(password.toCharArray(), salt, iterations);
        return new LoginProof(Base64.getEncoder().encodeToString(proofBytes(key, nonce, username)),
                nextKey(key, nonce, username));
    }

    public static LoginProof resume(byte[] key, byte[] nonce, String username) {
        return new LoginProof("resume:" + Base64.getEncoder().encodeToString(proofBytes(key, nonce, username)),
                nextKey(key, nonce, username));
    }

    static byte[] firstKey(String stored, byte[] nonce, String username) {
        return nextKey(parse(stored).key(), nonce, username);
    }

    private static byte[] nextKey(byte[] key, byte[] nonce, String username) {
        return mac(key, nonce, username, "mcsgate-reconnect-key-v1");
    }

    /** 服务端用存储的密码哈希校验客户端证明。 */
    public static boolean verifyProof(String stored, byte[] nonce, String username, String proofBase64) {
        try {
            Parsed parsed = parse(stored);
            byte[] expect = proofBytes(parsed.key(), nonce, username);
            byte[] actual = Base64.getDecoder().decode(proofBase64);
            return constantTimeEquals(expect, actual);
        } catch (Exception e) {
            return false;
        }
    }

    private static Parsed parse(String stored) {
        String[] parts = stored.split("\\$");
        if (parts.length != 4 || !parts[0].equals("pbkdf2_sha256")) {
            throw new IllegalArgumentException("不支持的密码哈希格式");
        }
        int iterations = Integer.parseInt(parts[1]);
        if (iterations <= 0) throw new IllegalArgumentException("密码哈希迭代次数不合法");
        byte[] salt = Base64.getDecoder().decode(parts[2]);
        byte[] key = Base64.getDecoder().decode(parts[3]);
        return new Parsed(iterations, salt, key);
    }

    private static byte[] proofBytes(byte[] key, byte[] nonce, String username) {
        return mac(key, nonce, username, "mcsgate-login-v1");
    }

    private static byte[] mac(byte[] key, byte[] nonce, String username, String purpose) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update(nonce);
            mac.update((byte) 0);
            mac.update(purpose.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) 0);
            mac.update(username.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return mac.doFinal();
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 不可用", e);
        }
    }

    private static byte[] pbkdf2(char[] password, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, KEY_LEN * 8);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException("PBKDF2 不可用", e);
        }
    }

    private static boolean constantTimeEquals(byte[] a, byte[] b) {
        if (a.length != b.length) return false;
        int r = 0;
        for (int i = 0; i < a.length; i++) r |= a[i] ^ b[i];
        return r == 0;
    }
}
