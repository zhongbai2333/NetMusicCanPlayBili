package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;

/** 对不同音箱的可听路径按预计到耳增益排序。 */
record SpeakerReflectionCandidate(BlockPos speaker, SpeakerReflection path, float priority) {}
