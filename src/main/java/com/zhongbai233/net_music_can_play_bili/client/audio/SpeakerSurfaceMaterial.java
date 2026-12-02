package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** 穿透损耗以分贝计，墙面反射系数则是各频段的线性振幅。 */
enum SpeakerSurfaceMaterial {
    HARD(8, 19, .60, .55, .48, .08, .13, .18, .93, .88, .82),
    ROUGH_STONE(8, 19, .60, .55, .48, .20, .42, .62, .93, .88, .82),
    GLASS(3.5, 12, .55, .52, .42, .025, .035, .06, .83, .91, .90),
    WOOD(5, 17, .44, .35, .25, .08, .18, .30, .84, .74, .60),
    WOOL(4, 21, .22, .13, .06, .20, .38, .58, .71, .40, .18);

    final double lowLoss, extraHighLoss;
    final float reflectedLow, reflectedMid, reflectedHigh;
    final double diffuseLow, diffuseMid, diffuseHigh;
    final double scatterLow, scatterMid, scatterHigh;
    final float roomLow, roomMid, roomHigh;

    SpeakerSurfaceMaterial(double lowLoss, double extraHighLoss, double low, double mid, double high,
            double scatterLow, double scatterMid, double scatterHigh, double roomLow, double roomMid, double roomHigh) {
        this.lowLoss = lowLoss;
        this.extraHighLoss = extraHighLoss;
        this.scatterLow = scatterLow;
        this.scatterMid = scatterMid;
        this.scatterHigh = scatterHigh;
        // 散射系数分配的是能量，镜面音频路径使用其平方根转换成振幅。
        reflectedLow = (float) (low * Math.sqrt(1 - scatterLow));
        reflectedMid = (float) (mid * Math.sqrt(1 - scatterMid));
        reflectedHigh = (float) (high * Math.sqrt(1 - scatterHigh));
        diffuseLow = low * low * scatterLow;
        diffuseMid = mid * mid * scatterMid;
        diffuseHigh = high * high * scatterHigh;
        this.roomLow = (float) roomLow;
        this.roomMid = (float) roomMid;
        this.roomHigh = (float) roomHigh;
    }

    static SpeakerSurfaceMaterial of(LevelReader world, BlockPos pos, BlockState state) {
        SoundType sound = state.getSoundType(world, pos, null);
        if (sound == SoundType.GLASS) return GLASS;
        if (sound == SoundType.WOOL || state.is(BlockTags.WOOL) || state.is(BlockTags.WOOL_CARPETS)) return WOOL;
        if (sound == SoundType.WOOD || sound == SoundType.NETHER_WOOD || sound == SoundType.CHERRY_WOOD
                || sound == SoundType.BAMBOO_WOOD || state.is(BlockTags.WOODEN_DOORS)
                || state.is(BlockTags.PLANKS) || state.is(BlockTags.LOGS)) return WOOD;
        if (state.is(Blocks.COBBLESTONE) || state.is(Blocks.MOSSY_COBBLESTONE) || state.is(Blocks.COBBLED_DEEPSLATE))
            return ROUGH_STONE;
        return HARD;
    }
}
