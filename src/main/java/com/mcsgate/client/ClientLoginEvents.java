package com.mcsgate.client;

import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/** 登录成功进入世界后，清掉配置阶段残留的登录界面与连接上下文。 */
@EventBusSubscriber(modid = "mcsgate", value = net.neoforged.api.distmarker.Dist.CLIENT)
public final class ClientLoginEvents {
    private ClientLoginEvents() {}

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen instanceof McsgateLoginScreen) {
            minecraft.setScreen(null);
        }
        ClientLoginBridge.clear();
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientLoginBridge.clear();
    }
}
