package com.zhongbai233.net_music_can_play_bili.client.audio;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** 逐段核实透射，预算用尽时保留下一段的起点，以便下个 tick 继续。 */
final class SpeakerReflectionProbe {
    private final SpeakerReflection path;
    private final Vec3[] stops;
    private int leg;
    private float low = 1, high = 1;

    SpeakerReflectionProbe(SpeakerReflection path, double clearance) {
        this.path = path;
        Vec3 last = path.point().relative(path.normal(), clearance);
        var first = path.firstBounce();
        stops = first == null ? new Vec3[]{path.source(), last, path.listener()}
                : new Vec3[]{path.source(), first.point().relative(first.normal(), clearance), last, path.listener()};
    }

    /**
     * 每次最多遍历一条传播段。未知区块或微弱到达声会提前结束整条路径。
     * @param sliceStates 本切片已读取的状态，键为方块位置打包后的长整型坐标
     */
    boolean advance(LevelReader world, BlockPos speaker, Long2ObjectMap<BlockState> sliceStates) {
        var transmission = SpeakerSoundRay.between(world, speaker, stops[leg], stops[leg + 1], sliceStates);
        if (transmission == null) {
            low = 0;
            return true;
        }
        low *= transmission.gain();
        high *= transmission.gain() * transmission.highGain();
        leg++;
        return leg == stops.length - 1 || path.lowGain() * low < .005f;
    }

    @Nullable SpeakerReflection result() {
        return leg == stops.length - 1 && path.lowGain() * low >= .005f ? path.scaled(low, high) : null;
    }
}
