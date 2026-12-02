package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.world.phys.Vec3;

/** 每条反射保留自己的延迟及频带增益，方向键指向所属节目的空间输出。 */
public record SpeakerReflectionSend(SpeakerReflection path, SpeakerReflection anchor, SpeakerReflectionKey direction, Vec3 axis) {
    public SpeakerReflectionSend(SpeakerReflection path, SpeakerReflection anchor, SpeakerReflectionKey direction) {
        this(path, anchor, direction, anchor.point().subtract(anchor.listener()).normalize());
    }
}
