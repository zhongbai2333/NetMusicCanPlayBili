package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** 音箱和有序镜面确定路径身份，移动交点和材质增益可以单独更新。 */
public record SpeakerReflectionKey(Vec3 source, Direction normal, double plane, @Nullable Direction first, double firstPlane) {
    public static SpeakerReflectionKey of(SpeakerReflection path) {
        var first = path.firstBounce();
        return new SpeakerReflectionKey(path.source(), path.normal(), path.point().get(path.normal().getAxis()),
                first == null ? null : first.normal(), first == null ? 0 : first.point().get(first.normal().getAxis()));
    }
}
