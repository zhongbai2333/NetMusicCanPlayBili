package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.media.audio.LearnedRoomEnvelope;
import net.minecraft.core.BlockPos;
import org.jspecify.annotations.Nullable;

import java.util.List;

/** 客户端刻发布的只读声学诊断数据，HUD 渲染不访问世界和音频设备。 */
public record LearnedRoomHudSnapshot(Phase phase, @Nullable BlockPos source, int rays, int maxRays, int eligible,
        int speakers, int slots, int retiring, List<Group> groups, @Nullable Sample sample) {
    public static final LearnedRoomHudSnapshot EMPTY = new LearnedRoomHudSnapshot(Phase.IDLE, null, 0, 0, 0, 0, 0, 0,
            List.of(), null);

    public enum Phase { IDLE, SAMPLING, RENDERING, WAITING_SLOT, FAILED }

    public enum Route { DIRECT, BLOCKED, PORTAL }

    public enum Outcome { QUEUED, RETAINED }

    public static int timeEdgeMillis(int edge) { return RoomProbeFeatures.timeEdgeMillis(edge); }

    /** 分组的代表音箱、计划成员和已绑定到目标槽的实际发送数。 */
    public record Group(BlockPos anchor, Route route, int members, int bound, int impulseFrames,
            boolean stale) {}

    /** 最新一次有效推理，脉冲帧数在保留旧尾音的判断之前记录。 */
    public record Sample(BlockPos source, LearnedRoomEnvelope.Trace trace, int impulseFrames, long geometryNanos,
            long maxSliceNanos, Outcome outcome) {}
}
