package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.Vec3;

/** 忽略地图标签，从固定方向的表面特征和有限的声路探测估计房间尾音。 */
final class RoomLearningObservation {
    /** 从直达时刻开始覆盖 235 个 10 毫秒能量格。 */
    static final double SECONDS = 2.35;
    /** 前 28 项保留几何摘要，末四项记录声源和耳位之间的几何连通证据。 */
    private final float[] features;
    /** 源到耳的低预算能量曲线。 */
    private final double[][] sparse;

    /** 使用真实方块碰撞读取，不输入房间类型、开口状态或离线标签。 */
    RoomLearningObservation(LevelReader world, BlockPos speaker, Vec3 ear) {
        this(world, speaker, ear, RoomProbeSampling::uniform);
    }

    /** 只替换尾音探测方向，保持 32 项几何摘要相同。 */
    RoomLearningObservation(LevelReader world, BlockPos speaker, Vec3 ear, RoomProbeSampling sampling) {
        features = describeGeometry(world, speaker, ear);
        sparse = sampling.observe(world, speaker, ear, features[28] == 0);
        sampling.describeTopology(world, speaker, BlockPos.containing(ear), features, sparse);
    }

    /** 描述耳位周围表面与直达路径，独立于随后分批推进的多跳探测。 */
    static float[] describeGeometry(LevelReader world, BlockPos speaker, Vec3 ear) {
        var features = new float[32];
        Vec3 source = Vec3.atCenterOf(speaker);
        var geometry = new AcousticGeometry(world);
        Vec3 offset = source.subtract(ear);
        features[0] = (float) (offset.x / 24);
        features[1] = (float) (offset.y / 24);
        features[2] = (float) (offset.z / 24);
        features[3] = (float) (offset.length() / 24);
        var blocker = geometry.cast(source, ear, speaker);
        features[28] = blocker == null ? 1 : 0;
        features[31] = blocker == null ? 1
                : (float) Math.clamp(source.distanceTo(blocker.point()) / Math.max(.01, offset.length()), 0, 1);
        double extraDistance = 56;
        var probes = new int[6];
        for (int i = 0; i < 48; i++) {
            double y = 1 - 2 * (i + .5) / 48;
            double phi = i * 2.399963229728653;
            double radius = Math.sqrt(1 - y * y);
            var direction = new Vec3(radius * Math.cos(phi), y, radius * Math.sin(phi));
            int sector = sector(direction);
            probes[sector]++;
            var hit = geometry.cast(ear, ear.add(direction.scale(56)), speaker);
            int index = 4 + 4 * sector;
            features[index] += hit == null || hit.material() == null ? 1 : (float) (ear.distanceTo(hit.point()) / 56);
            if (hit == null || hit.material() == null) continue;
            features[index + 1] += 1;
            features[index + 2] += hit.material().roomLow;
            features[index + 3] += hit.material().roomHigh;
            if (i % 4 == 0) {
                var point = hit.point().relative(hit.normal(), .006);
                var normal = new Vec3(hit.normal().getStepX(), hit.normal().getStepY(), hit.normal().getStepZ());
                if (source.subtract(point).dot(normal) > 0 && geometry.cast(source, point, speaker) == null) {
                    features[29] += 1f / 12;
                    extraDistance = Math.min(extraDistance, point.distanceTo(ear) + point.distanceTo(source) - offset.length());
                }
            }
        }
        for (int sector = 0; sector < probes.length; sector++) {
            for (int value = 0; value < 4; value++) features[4 + 4 * sector + value] /= probes[sector];
        }
        features[30] = (float) Math.clamp(extraDistance / 56, 0, 1);

        return features;
    }

    private static int sector(Vec3 dir) {
        double x = Math.abs(dir.x), y = Math.abs(dir.y), z = Math.abs(dir.z);
        if (x >= y && x >= z) return dir.x > 0 ? 0 : 1;
        if (y >= z) return dir.y > 0 ? 2 : 3;
        return dir.z > 0 ? 4 : 5;
    }

    float[] features() { return features; }

    double[][] sparse() { return sparse; }
}
