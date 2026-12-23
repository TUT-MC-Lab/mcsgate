package com.mcsgate.client;

import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

@EventBusSubscriber(modid = "mcsgate", value = Dist.CLIENT)
public final class LauncherLogin {
    @SubscribeEvent
    public static void onLogin(ClientPlayerNetworkEvent.LoggingIn event) {
        String token = System.clearProperty("tut.autologin.token");
        if (token == null || token.isBlank()) return;
        var server = net.minecraft.client.Minecraft.getInstance().getCurrentServer();
        if (server == null || !(server.ip.equals("82.157.141.245:25565")
                || server.ip.equals("82.157.141.245"))) return;
        // NeoForge's local dispatcher is not ready during LoggingIn and can
        // log the entire command on failure. This command is server-only.
        event.getPlayer().connection.send(new ServerboundChatCommandPacket("autologin " + token));
    }
}
