package com.mcsgate.auth;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/** Run with java -ea, no game process or real-time waiting required. */
public final class ReconnectCheck {
    public static void main(String[] args) {
        var now = new AtomicLong();
        var sessions = new ReconnectSessions<Object>(now::get);
        var first = new Object();
        var second = new Object();
        long hour = Duration.ofHours(1).toNanos();
        String hash = PasswordHash.hash("fixture");
        var params = PasswordHash.parameters(hash);
        byte[] a = new byte[32], b = new byte[32], c = new byte[32];
        b[0] = 1;
        c[0] = 2;
        var login = PasswordHash.proof("fixture", params.iterations(), params.salt(), a, "Alex");
        var resume = PasswordHash.resume(login.nextKey(), b, "Alex");
        assert !sessions.authenticate("Alex", hash, b, resume.response(), second);
        assert sessions.authenticate("Alex", hash, a, login.response(), first);
        now.addAndGet(5 * hour);
        sessions.leave("Alex", second);
        assert !sessions.authenticate("Alex", hash, b, resume.response(), second);
        sessions.leave("Alex", first);
        now.addAndGet(hour);
        sessions.prune();
        assert !sessions.authenticate("Alex", hash, c, resume.response(), second);
        assert !sessions.authenticate("Alex", hash, b, PasswordHash.resume(new byte[32], b, "Alex").response(), second);
        assert !sessions.authenticate("Alex", PasswordHash.hash("changed"), b, resume.response(), second);
        assert sessions.authenticate("alex", hash, b, resume.response(), second);
        assert !sessions.authenticate("Alex", hash, b, resume.response(), second);
        sessions.leave("Alex", second);
        now.addAndGet(hour - 1);
        var rotated = PasswordHash.resume(resume.nextKey(), c, "Alex");
        assert !sessions.authenticate("Alex", hash, c, PasswordHash.resume(login.nextKey(), c, "Alex").response(), first);
        assert sessions.authenticate("Alex", hash, c, rotated.response(), first);
        sessions.leave("Alex", first);
        now.addAndGet(hour + 1);
        sessions.leave("Alex", first);
        assert !sessions.authenticate("Alex", hash, a, PasswordHash.resume(rotated.nextKey(), a, "Alex").response(), second);
        assert sessions.authenticate("Alex", hash, a, login.response(), first);
        sessions.revoke("ALEX");
        sessions.leave("Alex", first);
        assert !sessions.authenticate("Alex", hash, b, resume.response(), second);
        System.out.println("Reconnect checks passed");
    }
}
