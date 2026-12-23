package com.mcsgate.net;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 服务端 → 客户端（配置阶段）：登录是否成功以及界面要显示的文字。 */
public record LoginResultPayload(boolean success, String message) implements CustomPacketPayload {
    public static final Type<LoginResultPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("mcsgate", "login_result"));

    public static final StreamCodec<FriendlyByteBuf, LoginResultPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.BOOL, LoginResultPayload::success,
                    ByteBufCodecs.stringUtf8(512), LoginResultPayload::message,
                    LoginResultPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
