package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** 声线在外露碰撞面上的反射点，记录方块名称和该次碰撞保留的三频段振幅。 */
public record SpeakerReflectionContact(Vec3 point, Direction normal, String materialKey,
        float reflectedLow, float reflectedMid, float reflectedHigh) {
    public SpeakerReflectionContact(Vec3 point, Direction normal, String materialKey, float low, float high) {
        this(point, normal, materialKey, low, low, high);
    }

    static SpeakerReflectionContact at(LevelReader level, BlockPos pos, BlockState state, Vec3 point, Direction normal) {
        var material = SpeakerSurfaceMaterial.of(level, pos, state);
        return new SpeakerReflectionContact(point, normal, state.getBlock().getDescriptionId(),
                material.reflectedLow, material.reflectedMid, material.reflectedHigh);
    }
}
