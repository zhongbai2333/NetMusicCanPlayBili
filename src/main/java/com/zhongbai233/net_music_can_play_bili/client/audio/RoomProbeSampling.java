package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.Vec3;

import java.util.SplittableRandom;

/** 游戏和训练数据生成共用的尾音探测。 */
interface RoomProbeSampling {
    int RAYS = 96;
    int RESERVE = 24;
    long SEED = 11879231L;
    Vec3[] RETURN_DIRECTIONS = reverseDirections();
    RoomProbeSampling RESERVE_REVERSE = RoomProbeSampling::reserveReverse;

    double[][] observe(LevelReader world, BlockPos speaker, Vec3 ear, boolean blocked);

    /** 离线采样策略可使用已有的几何特征槽记录额外观测。 */
    default void describeTopology(LevelReader world, BlockPos source, BlockPos ear, float[] features, double[][] sparse) {}

    static double[][] uniform(LevelReader world, BlockPos speaker, Vec3 ear, boolean blocked) {
        var trace = new RoomListeningReference(speaker.getCenter(), ear, Double.POSITIVE_INFINITY, RoomLearningObservation.SECONDS);
        trace.trace(world, speaker, RAYS, SEED, 13);
        return trace.bands();
    }

    /** 前 72 条探测后，根据遮挡与尾音证据决定其余 24 条的发射端。 */
    private static double[][] reserveReverse(LevelReader world, BlockPos speaker, Vec3 ear, boolean blocked) {
        var probe = new Reserved(speaker, ear, blocked);
        while (!probe.advance(world, RAYS)) {
            // 离线数据一次完成整组探测，与客户端的切片共享同一追踪顺序。
        }
        return probe.bands();
    }

    /** 保存已走完的射线和随机状态，各切片只读取当前客户端世界。 */
    final class Reserved {
        private final BlockPos speaker;
        private final Vec3 ear;
        private final RoomListeningReference first;
        private final int firstCount;
        private SplittableRandom random = new SplittableRandom(SEED);
        private RoomListeningReference last;
        private boolean reverse;
        private int completed;

        Reserved(BlockPos speaker, Vec3 ear, boolean blocked) {
            this.speaker = speaker;
            this.ear = ear;
            first = new RoomListeningReference(speaker.getCenter(), ear, Double.POSITIVE_INFINITY, RoomLearningObservation.SECONDS);
            firstCount = blocked ? RAYS - RESERVE : RAYS;
        }

        /** 最多追踪指定数量的完整射线。保留原来的 72/24 分配与反向探测条件。 */
        boolean advance(LevelReader world, int budget) {
            if (completed < firstCount) {
                int stop = Math.min(firstCount, completed + budget);
                first.traceSparseSlice(world, speaker, firstCount, random, null, false, completed, stop);
                completed = stop;
                return completed == RAYS;
            }
            if (last == null && completed < RAYS) startReserve();
            if (completed < RAYS) {
                int stop = Math.min(RAYS, completed + budget);
                last.traceSparseSlice(world, speaker, RESERVE, random, reverse ? RETURN_DIRECTIONS : null,
                        reverse, completed - firstCount, stop - firstCount);
                completed = stop;
                if (completed == RAYS) {
                    var bands = first.bands();
                    var extra = last.bands();
                    for (int band = 0; band < bands.length; band++) {
                        for (int bin = 0; bin < bands[band].length; bin++) {
                            bands[band][bin] = .75 * bands[band][bin] + .25 * extra[band][bin];
                        }
                    }
                }
            }
            return completed == RAYS;
        }

        private void startReserve() {
            double energy = 0;
            for (var band : first.bands()) {
                for (int bin = 6; bin < band.length; bin++) energy += band[bin] * (bin == 6 ? .25 : 1);
            }
            reverse = energy < 1e-7;
            if (reverse) random = new SplittableRandom(SEED ^ 0x849ab652L);
            Vec3 source = speaker.getCenter();
            last = new RoomListeningReference(reverse ? ear : source, reverse ? source : ear,
                    Double.POSITIVE_INFINITY, RoomLearningObservation.SECONDS);
        }

        double[][] bands() { return first.bands(); }
        int completedRays() { return completed; }
    }

    private static Vec3[] reverseDirections() {
        var directions = new Vec3[RESERVE];
        for (int i = 0; i < directions.length; i++) {
            double y = 1 - 2 * (i + .5) / directions.length;
            double angle = i * 2.399963229728653 + 1.81;
            double radius = Math.sqrt(1 - y * y);
            directions[i] = new Vec3(radius * Math.cos(angle), y, radius * Math.sin(angle));
        }
        return directions;
    }
}
