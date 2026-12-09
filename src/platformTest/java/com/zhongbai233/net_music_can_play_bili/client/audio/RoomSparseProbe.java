package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.Vec3;

import java.util.SplittableRandom;

/** 在相同射线和反射次数预算下比较初始方向与双向探测。 */
enum RoomSparseProbe implements RoomProbeSampling {
    UNIFORM("uniform"),
    STRATIFIED("stratified"),
    RECIPROCAL("reciprocal"),
    DEPTH_BALANCED("depth-balanced"),
    RESERVE_REVERSE("reserve-reverse"),
    RESERVE_REVERSE_64("reserve-reverse-64"),
    RESERVE_DEPTH("reserve-depth"),
    RESERVE_TOPOLOGY("reserve-topology");

    private static final int RAYS = 96;
    private static final double MIN_WET = 1e-7;
    private static final long SEED = 11879231L;
    private static final Vec3[] FULL = fibonacci(RAYS, .43);
    private static final Vec3[] HALF = fibonacci(RAYS / 2, .43);
    private static final Vec3[] RETURN = fibonacci(RAYS / 2, 1.81);
    private static final Vec3[] SHORT_RETURN_64 = fibonacci(16, 1.81);
    private static final Vec3[] SHALLOW = interleave(FULL, 0);
    private static final Vec3[] DEEP = interleave(FULL, 1);
    final String key;

    RoomSparseProbe(String key) { this.key = key; }

    @Override
    public double[][] observe(LevelReader world, BlockPos speaker, Vec3 ear, boolean blocked) {
        Vec3 source = speaker.getCenter();
        var forward = new RoomListeningReference(source, ear, Double.POSITIVE_INFINITY, RoomLearningObservation.SECONDS);
        if (this == RESERVE_REVERSE) return RoomProbeSampling.RESERVE_REVERSE.observe(world, speaker, ear, blocked);
        if (this == UNIFORM) return RoomProbeSampling.uniform(world, speaker, ear, blocked);
        if (isReserve() && !blocked) {
            forward.trace(world, speaker, rayCount(), SEED, 13);
            return forward.bands();
        }
        if (this == STRATIFIED) {
            forward.traceDirections(world, speaker, FULL, SEED, false);
            return forward.bands();
        }
        if (isReserve()) {
            return reserve(world, speaker, ear, forward);
        }
        RoomListeningReference second;
        if (this == RECIPROCAL) {
            forward.traceDirections(world, speaker, HALF, SEED, false);
            second = new RoomListeningReference(ear, source, Double.POSITIVE_INFINITY, RoomLearningObservation.SECONDS);
            second.traceDirections(world, speaker, RETURN, SEED ^ 0x849ab652L, true);
        } else {
            // 48×8 + 48×18 与 96×13 的反射段预算一致。
            forward.traceDepthGroup(world, speaker, SHALLOW, SEED, 8, 8);
            second = new RoomListeningReference(source, ear, Double.POSITIVE_INFINITY, RoomLearningObservation.SECONDS);
            second.traceDepthGroup(world, speaker, DEEP, SEED ^ 0x74c1e3a5L, 18, 8);
        }
        return mix(forward.bands(), second.bands(), .5);
    }

    private boolean isReserve() {
        return this == RESERVE_REVERSE_64 || this == RESERVE_DEPTH || this == RESERVE_TOPOLOGY;
    }

    private int rayCount() {
        return this == RESERVE_REVERSE_64 ? 64 : RAYS;
    }

    /** 前四分之三沿用原采样，只有遮挡且缺少回波时才改用剩下的射线。 */
    private double[][] reserve(LevelReader world, BlockPos speaker, Vec3 ear, RoomListeningReference first) {
        int total = rayCount();
        int reserve = total / 4;
        var random = new SplittableRandom(SEED);
        first.traceSparseBatch(world, speaker, total - reserve, random, 13);
        Vec3 source = speaker.getCenter();
        RoomListeningReference last;
        if (hasReturn(first.bands())) {
            last = new RoomListeningReference(source, ear, Double.POSITIVE_INFINITY, RoomLearningObservation.SECONDS);
            last.traceSparseBatch(world, speaker, reserve, random, 13);
        } else if (this == RESERVE_REVERSE_64) {
            last = new RoomListeningReference(ear, source, Double.POSITIVE_INFINITY, RoomLearningObservation.SECONDS);
            last.traceDirections(world, speaker, SHORT_RETURN_64, SEED ^ 0x849ab652L, true);
        } else {
            last = new RoomListeningReference(source, ear, Double.POSITIVE_INFINITY, RoomLearningObservation.SECONDS);
            last.traceDeepReserve(world, speaker, reserve, random, total);
        }
        return mix(first.bands(), last.bands(), (total - reserve) / (double) total);
    }

    /** 缺少直接和间接观测时，复用已有特征位置提供局部连通和粗略绕行距离。 */
    @Override
    public void describeTopology(LevelReader world, BlockPos source, BlockPos ear, float[] features, double[][] sparse) {
        if (this != RESERVE_TOPOLOGY || features[28] > 0 || features[29] > 0 || hasReturn(sparse)) return;
        var min = new BlockPos(Math.min(source.getX(), ear.getX()) - 12, Math.min(source.getY(), ear.getY()) - 6,
                Math.min(source.getZ(), ear.getZ()) - 12);
        var max = new BlockPos(Math.max(source.getX(), ear.getX()) + 12, Math.max(source.getY(), ear.getY()) + 6,
                Math.max(source.getZ(), ear.getZ()) + 12);
        var search = new RoomAirConnectivity(world, min, max, 3200);
        switch (search.between(source, ear)) {
            case CONNECTED -> {
                features[29] = -1;
                features[30] = Math.clamp((float) ((search.pathSteps() - Math.sqrt(source.distSqr(ear))) / 56), 0, 1);
            }
            case SEALED -> features[29] = -2;
            case UNKNOWN -> { }
        }
    }

    private static boolean hasReturn(double[][] powers) {
        double sum = 0;
        for (var band : powers) {
            for (int bin = 6; bin < band.length; bin++) sum += band[bin] * (bin == 6 ? .25 : 1);
        }
        return sum >= MIN_WET;
    }

    private static double[][] mix(double[][] values, double[][] other, double ratio) {
        for (int band = 0; band < values.length; band++) {
            for (int bin = 0; bin < values[band].length; bin++) {
                values[band][bin] = ratio * values[band][bin] + (1 - ratio) * other[band][bin];
            }
        }
        return values;
    }

    private static Vec3[] interleave(Vec3[] directions, int offset) {
        var half = new Vec3[directions.length / 2];
        for (int i = 0; i < half.length; i++) half[i] = directions[2 * i + offset];
        return half;
    }

    private static Vec3[] fibonacci(int count, double phase) {
        var directions = new Vec3[count];
        for (int i = 0; i < count; i++) {
            double y = 1 - 2 * (i + .5) / count;
            double angle = i * 2.399963229728653 + phase;
            double radius = Math.sqrt(1 - y * y);
            directions[i] = new Vec3(radius * Math.cos(angle), y, radius * Math.sin(angle));
        }
        return directions;
    }
}
