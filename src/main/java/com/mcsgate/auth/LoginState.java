package com.mcsgate.auth;

import net.minecraft.core.BlockPos;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 玩家登录会话状态（仅在线未登录玩家持有条目；登录成功后移除） */
public class LoginState {
    public enum Status { WAITING_LOGIN, WAITING_REGISTER }

    public final UUID playerId;
    public final String name;
    public volatile Status status;
    /** 冻结锚点：进服时的位置与视角 */
    public final double x, y, z;
    public final float yaw, pitch;
    /** 进服时的游戏 tick 计数，用于超时判定 */
    public final long joinedAtTick;
    public volatile int failedAttempts;

    public LoginState(UUID playerId, String name, Status status, BlockPos pos, float yaw, float pitch, long tick) {
        this.playerId = playerId;
        this.name = name;
        this.status = status;
        this.x = pos.getX() + 0.5;
        this.y = pos.getY();
        this.z = pos.getZ() + 0.5;
        this.yaw = yaw;
        this.pitch = pitch;
        this.joinedAtTick = tick;
    }

    /** 全服在线玩家的登录状态表 */
    public static final ConcurrentHashMap<UUID, LoginState> PENDING = new ConcurrentHashMap<>();

    public static boolean isFrozen(UUID id) {
        return PENDING.containsKey(id);
    }

    public static BlockPos anchorBlockPos(LoginState s) {
        return BlockPos.containing(s.x, s.y, s.z);
    }
}
