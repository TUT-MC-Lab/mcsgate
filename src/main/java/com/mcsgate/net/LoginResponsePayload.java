package com.mcsgate.net;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端 → 服务端（配置阶段）：登录证明，或取消登录。 */
public record LoginResponsePayload(boolean cancel, String proof) implements CustomPacketPayload {
    public static final Type<LoginResponsePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("mcsgate", "login_response"));

    public static final StreamCodec<FriendlyByteBuf, LoginResponsePayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.BOOL, LoginResponsePayload::cancel,
                    ByteBufCodecs.stringUtf8(256), LoginResponsePayload::proof,
                    LoginResponsePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
