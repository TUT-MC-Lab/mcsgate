package com.mcsgate.events;

import com.mcsgate.api.ApiServer;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.AdvancementEvent;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * 游戏事件采集：join/leave/death/advancement/chat/server_start/stop。
 * 收集后推给所有 bridge 连接（EventSink 由 ApiServer 注册）。
 */
public class GameEventCollector {
    private static final GameEventCollector INSTANCE = new GameEventCollector();

    public static GameEventCollector get() {
        return INSTANCE;
    }

    private final CopyOnWriteArrayList<Consumer<Map<String, Object>>> sinks = new CopyOnWriteArrayList<>();

    public void addSink(Consumer<Map<String, Object>> sink) {
        sinks.add(sink);
    }

    public void removeSink(Consumer<Map<String, Object>> sink) {
        sinks.remove(sink);
    }

    private void emit(String type, Map<String, Object> data) {
        data.put("event", type);
        data.put("ts", System.currentTimeMillis() / 1000);
        for (var sink : sinks) {
            try {
                sink.accept(data);
            } catch (Exception e) {
                com.mcsgate.McsgateMod.LOGGER.warn("事件推送失败", e);
            }
        }
    }

    private Map<String, Object> newData() {
        return new LinkedHashMap<>();
    }

    public void pushJoin(String player) {
        var d = newData();
        d.put("player", player);
        emit("join", d);
    }

    public void pushLeave(String player) {
        var d = newData();
        d.put("player", player);
        emit("leave", d);
    }

    public void pushChat(String player, String text) {
        var d = newData();
        d.put("player", player);
        d.put("text", text);
        emit("chat", d);
    }

    public void markServerStarted() {
        emit("server_start", newData());
    }

    public void markServerStopping() {
        emit("server_stop", newData());
    }

    // ---------- 游戏事件 ----------

    @SubscribeEvent
    public void onDeath(LivingDeathEvent event) {
        var victim = event.getEntity();
        var source = event.getSource();
        Map<String, Object> d = newData();
        String victimName = victim.getName().getString();
        d.put("victim", victimName);
        var killer = source.getEntity();
        if (killer != null) {
            d.put("killer", killer.getName().getString());
            d.put("killerType", killer instanceof net.minecraft.server.level.ServerPlayer ? "player" : "mob");
        } else {
            d.put("killer", null);
            d.put("killerType", "env");
        }
        // 完整本地化死亡消息（含武器/间接凶手）：CombatTracker#getDeathMessage
        try {
            d.put("message", victim.getCombatTracker().getDeathMessage().getString());
        } catch (Exception e) {
            d.put("message", victimName + " 死了");
        }
        // 武器 best-effort
        try {
            var weapon = source.getWeaponItem();
            if (weapon != null && !weapon.isEmpty()) {
                d.put("weapon", weapon.getHoverName().getString());
            }
        } catch (Throwable ignored) {
            // 拿不到就置空，消息不受影响
        }
        // 只推玩家相关的死亡（victim 是玩家，或凶手是玩家）
        boolean victimIsPlayer = victim instanceof net.minecraft.server.level.ServerPlayer;
        boolean killerIsPlayer = killer instanceof net.minecraft.server.level.ServerPlayer;
        if (victimIsPlayer || killerIsPlayer) {
            emit("death", d);
        }
    }

    @SubscribeEvent
    public void onAdvancement(AdvancementEvent.AdvancementEarnEvent event) {
        // 21.1 没有 ProgressType 枚举（那是 21.4+ 的 API）：
        // AdvancementEarnEvent 只在成就真正完成时触发，天然满足"整成就推一次"
        if (!(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp)) return;
        var adv = event.getAdvancement();
        var display = adv.value().display();
        if (display.isEmpty()) return;
        Map<String, Object> d = newData();
        d.put("player", sp.getGameProfile().getName());
        d.put("title", display.get().getTitle().getString());
        emit("advancement", d);
    }
}
