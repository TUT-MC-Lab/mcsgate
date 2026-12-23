package com.mcsgate.net;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 服务端 → 客户端（配置阶段）：请客户端显示 MCSGate 登录界面。
 *
 * <p>username 是服务端在玩家握手时看到的游戏名，客户端只读展示；salt / iterations
 * 来自该账号的密码哈希，nonce 是本次连接的一次性挑战。密码本身不会出现在这个包里。</p>
 */
public record LoginRequestPayload(String username, int iterations, String salt, String nonce)
        implements CustomPacketPayload {
    public static final Type<LoginRequestPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("mcsgate", "login_request"));

    public static final StreamCodec<FriendlyByteBuf, LoginRequestPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.stringUtf8(16), LoginRequestPayload::username,
                    ByteBufCodecs.VAR_INT, LoginRequestPayload::iterations,
                    ByteBufCodecs.stringUtf8(128), LoginRequestPayload::salt,
                    ByteBufCodecs.stringUtf8(128), LoginRequestPayload::nonce,
                    LoginRequestPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
