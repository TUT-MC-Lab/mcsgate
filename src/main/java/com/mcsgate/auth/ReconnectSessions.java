package com.mcsgate.auth;

import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/** One rotating key per account. Only a logout from the authenticated connection starts the window. */
public final class ReconnectSessions<C> {
    private static final long WINDOW = Duration.ofHours(1).toNanos();
    private final LongSupplier clock;
    private final Map<String, Session<C>> sessions = new HashMap<>();

    private record Session<C>(String hash, byte[] key, WeakReference<C> connection, long leftAt) {
        boolean eligible(long now) {
            return connection == null && now - leftAt <= WINDOW;
        }
    }

    ReconnectSessions(LongSupplier clock) {
        this.clock = clock;
    }

    public synchronized boolean authenticate(String name, String hash, byte[] nonce, String response, C connection) {
        String id = name.toLowerCase(Locale.ROOT);
        byte[] next;
        if (response.startsWith("resume:")) {
            Session<C> previous = sessions.get(id);
            if (previous == null || !previous.eligible(clock.getAsLong()) || !previous.hash.equals(hash)) return false;
            var expected = PasswordHash.resume(previous.key, nonce, name);
            if (!MessageDigest.isEqual(expected.response().getBytes(StandardCharsets.UTF_8),
                    response.getBytes(StandardCharsets.UTF_8))) return false;
            next = expected.nextKey();
        } else {
            if (!PasswordHash.verifyProof(hash, nonce, name, response)) return false;
            next = PasswordHash.firstKey(hash, nonce, name);
        }
        // A configuration disconnect without a player logout must never grant a new window.
        sessions.put(id, new Session<>(hash, next, new WeakReference<>(connection), 0));
        return true;
    }

    public synchronized void leave(String name, C connection) {
        String id = name.toLowerCase(Locale.ROOT);
        Session<C> active = sessions.get(id);
        if (active != null && active.connection != null && active.connection.get() == connection) {
            sessions.put(id, new Session<>(active.hash, active.key, null, clock.getAsLong()));
        }
    }

    public synchronized void prune() {
        long now = clock.getAsLong();
        sessions.values().removeIf(s -> s.connection == null ? !s.eligible(now) : s.connection.get() == null);
    }

    public synchronized void revoke(String name) {
        sessions.remove(name.toLowerCase(Locale.ROOT));
    }

    public synchronized void clear() {
        sessions.clear();
    }
}
