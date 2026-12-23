package com.mcsgate.auth;

import java.security.SecureRandom;
import java.util.*;

public final class LaunchTokens {
    private record Ticket(String user, long expiry) {}
    private static final Map<String, Ticket> tickets = new LinkedHashMap<>();
    private static final SecureRandom random = new SecureRandom();

    public static synchronized Map<String,Object> issue(String user, int seconds) {
        long now = System.currentTimeMillis();
        tickets.values().removeIf(t -> now >= t.expiry());
        var previous = tickets.entrySet().stream()
                .filter(e -> e.getValue().user().equalsIgnoreCase(user))
                .map(Map.Entry::getKey).toList();
        if (previous.size() >= 5) tickets.remove(previous.getFirst());
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String key = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        long expiry = now + seconds * 1000L;
        tickets.put(key, new Ticket(user, expiry));
        return Map.of("token",key,"expiresAt",expiry / 1000);
    }

    public static synchronized boolean consume(String key, String user) {
        Ticket ticket = tickets.get(key);
        if (ticket == null || !ticket.user().equalsIgnoreCase(user)) return false;
        tickets.remove(key);
        return System.currentTimeMillis() < ticket.expiry();
    }
}
