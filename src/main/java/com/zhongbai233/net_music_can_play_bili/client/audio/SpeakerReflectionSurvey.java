package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 每台音箱最近一次验证的耳位、时间与可播放路径。另存上次全搜的路径作为平面线索，
 * 这样交点短暂滑入门洞后，仍能在同一面墙另一侧重新找到它。
 */
record SpeakerReflectionSurvey(Vec3 listener, long sampledAt, List<SpeakerReflection> paths,
        List<SpeakerReflection> fullPaths, long nextSurvey) {
    /** 移动四分之一格后就能重算。多台同时到期时优先处理等待最久的一台。 */
    long due(Vec3 ear) {
        return listener.distanceToSqr(ear) >= .0625 ? sampledAt : nextSurvey;
    }

    /** 较大的位移、没有可用平面或定时复查到期时，重新寻找各方向的新表面。 */
    boolean needsFullSearch(Vec3 ear, long now) {
        return now >= nextSurvey || fullPaths.isEmpty() || fullPaths.getFirst().listener().distanceToSqr(ear) >= 16;
    }
}
