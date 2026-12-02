package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.world.phys.Vec3;

import java.util.List;

/** 一只音箱的完整调试采样。听音点与线段均取自采样瞬间的世界坐标。 */
record SpeakerRaySample(Vec3 listener, List<SpeakerRaySegment> segments) {
}
