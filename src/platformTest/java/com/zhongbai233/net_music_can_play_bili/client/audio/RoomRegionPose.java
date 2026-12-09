package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** 一处只读存档切片及其测量坐标、射线种子和已复制的几何边界。 */
record RoomRegionPose(String id, String map, AcousticMlScene scene, BlockPos speaker, Vec3 ear, boolean cave,
        int rays, long seed, int step, BlockPos min, BlockPos max) {}
