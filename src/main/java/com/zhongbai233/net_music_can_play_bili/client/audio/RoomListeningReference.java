package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.Vec3;

import java.util.SplittableRandom;

/** 在真实方块碰撞面上累计三频带的镜面和漫反射到耳能量。 */
final class RoomListeningReference {
    /** 混响能量的时间格宽度，单位秒。 */
    static final double BIN_SECONDS = .01;
    /** 两声道每声道低、中、高频的每格能量，统一以直达飞行时间为起点。 */
    private final double[][] bands;
    /** 对应格中经过相邻大厅的部分，用于核实两空间确实发生能量交换。 */
    private final double[][] viaHall;
    /** 耳位的入射方向只编码左右能量，和固定试听朝向一致。 */
    private final Vec3 listener;
    /** 本次追踪的发射位置，反向探测从实际耳位发射。 */
    private final Vec3 source;
    /** 从声源到耳位的直线长度，格。 */
    private final double direct;
    /** 大厅首个内部平面的横坐标，格。 */
    private final double hallX;

    /** 分配覆盖试听所需晚期长度的时间格。 */
    RoomListeningReference(Vec3 source, Vec3 listener, double hallX, double seconds) {
        this.source = source;
        this.listener = listener;
        this.hallX = hallX;
        direct = source.distanceTo(listener);
        int bins = (int) Math.ceil(seconds / BIN_SECONDS);
        bands = new double[6][bins];
        viaHall = Double.isFinite(hallX) ? new double[6][bins] : null;
    }

    /**
     * 均匀发射单独的随机种子批次。漫反射用接收端连接估计，镜面段用耳位附近的有限接收圆盘估计。
     * 同一路径的三个频带共用几何，按分支抽样概率重加权。
     */
    void trace(LevelReader world, BlockPos speaker, int rays, long seed) {
        trace(world, speaker, rays, seed, 96);
    }

    /** 低成本探测可提前停止传播，离线参考仍用完整预算。 */
    void trace(LevelReader world, BlockPos speaker, int rays, long seed, int bounceLimit) {
        trace(world, speaker, rays, seed, bounceLimit, true);
    }

    /** 复查镜面接收和表面偏移处的碰撞几何。 */
    void trace(LevelReader world, BlockPos speaker, int rays, long seed, int bounceLimit, boolean checkCollision) {
        trace(world, speaker, rays, new SplittableRandom(seed), bounceLimit, checkCollision);
    }

    /** 延续同一随机序列，将总预算内的射线分到互不重叠的采样批次。 */
    void traceBatch(LevelReader world, BlockPos speaker, int rays, SplittableRandom random) {
        trace(world, speaker, rays, random, 96, true);
    }

    /** 保持原随机序列，只用指定预算继续低成本探测。 */
    void traceSparseBatch(LevelReader world, BlockPos speaker, int rays, SplittableRandom random, int limit) {
        trace(world, speaker, rays, random, limit, true);
    }

    /** 从均匀布置的方向出发，反向命中的左右方向由耳位的出射角确定。 */
    void traceDirections(LevelReader world, BlockPos speaker, Vec3[] directions, long seed, boolean reverse) {
        trace(world, speaker, directions.length, new SplittableRandom(seed), 13, true, directions, reverse, 13, 1);
    }

    /** 只有一半射线继续深探时，深层命中按实际参与的射线数归一。 */
    void traceDepthGroup(LevelReader world, BlockPos speaker, Vec3[] directions, long seed, int limit, int sharedLimit) {
        trace(world, speaker, directions.length, new SplittableRandom(seed), limit, true, directions, false, sharedLimit, 2);
    }

    /** 加权补充只有少量射线继续追踪的高阶反射。 */
    void traceDeepReserve(LevelReader world, BlockPos speaker, int rays, SplittableRandom random, int total) {
        trace(world, speaker, rays, random, 21, true, null, false, 13, (double) total / rays);
    }

    private void trace(LevelReader world, BlockPos speaker, int rays, SplittableRandom random, int bounceLimit,
            boolean checkCollision) {
        trace(world, speaker, rays, random, bounceLimit, checkCollision, null, false, bounceLimit, 1);
    }

    private void trace(LevelReader world, BlockPos speaker, int rays, SplittableRandom random, int bounceLimit,
            boolean checkCollision, Vec3[] directions, boolean reverse, int sharedLimit, double deeperWeight) {
        trace(world, speaker, rays, random, bounceLimit, checkCollision, directions, reverse, sharedLimit, deeperWeight, 0, rays);
    }

    /** 切片持续使用同一个随机序列和整批射线数，保持训练输入的能量归一。 */
    void traceSparseSlice(LevelReader world, BlockPos speaker, int rays, SplittableRandom random,
            Vec3[] directions, boolean reverse, int from, int to) {
        trace(world, speaker, rays, random, 13, true, directions, reverse, 13, 1, from, to);
    }

    private void trace(LevelReader world, BlockPos speaker, int rays, SplittableRandom random, int bounceLimit,
            boolean checkCollision, Vec3[] directions, boolean reverse, int sharedLimit, double deeperWeight,
            int from, int to) {
        var geometry = new AcousticGeometry(world);
        double receiverRadius = .44;
        double receiverArea = Math.PI * receiverRadius * receiverRadius;
        double limit = bands[0].length * BIN_SECONDS * SpeakerReflection.SOUND_SPEED + direct;
        double rayEnergy = 1.0 / rays;
        for (int ray = from; ray < to; ray++) {
            Vec3 position = source;
            Vec3 launch = directions == null ? sphere(random) : directions[ray];
            Vec3 direction = launch;
            double length = 0;
            double low = rayEnergy, mid = rayEnergy, high = rayEnergy;
            boolean specular = false;
            boolean visitedHall = false;
            for (int bounce = 0; bounce < bounceLimit && length < limit; bounce++) {
                var hit = geometry.cast(position, position.add(direction.scale(70)), speaker);
                if (hit == null || hit.material() == null) break;
                Vec3 contact = hit.point();
                double segment = position.distanceTo(contact);
                if (segment < 1e-6) break;
                double sampleWeight = bounce < sharedLimit ? 1 : deeperWeight;
                if (specular && bounce >= 3) {
                    Vec3 toEar = listener.subtract(position);
                    double projection = toEar.dot(direction);
                    if (projection > 0 && projection < segment
                            && toEar.lengthSqr() - projection * projection < receiverRadius * receiverRadius
                            && (!checkCollision || geometry.cast(position.add(direction.scale(projection)), listener, speaker) == null)) {
                        add(length + projection, reverse ? launch.x : -direction.x, low / receiverArea * sampleWeight,
                                mid / receiverArea * sampleWeight, high / receiverArea * sampleWeight, visitedHall);
                    }
                }
                length += segment;
                if (length >= limit) break;
                visitedHall |= contact.x > hallX;
                var material = hit.material();
                low *= material.roomLow;
                mid *= material.roomMid;
                high *= material.roomHigh;
                double remaining = low + mid + high;
                if (remaining < 1e-7 * rayEnergy) break;
                var normal = new Vec3(hit.normal().getStepX(), hit.normal().getStepY(), hit.normal().getStepZ());
                position = contact.add(normal.scale(.006));
                if (checkCollision && insideCollision(world, speaker, position)) break;
                double diffuseLow = low * material.scatterLow;
                double diffuseMid = mid * material.scatterMid;
                double diffuseHigh = high * material.scatterHigh;
                if (bounce >= 2) {
                    Vec3 toEar = listener.subtract(contact);
                    double distance = toEar.length();
                    double cosine = distance > .1 ? normal.dot(toEar) / distance : 0;
                    if (cosine > 0 && length + distance < limit
                            && geometry.cast(position, listener, speaker) == null) {
                        double scale = cosine / (Math.PI * distance * distance) * sampleWeight;
                        add(length + distance, reverse ? launch.x : -toEar.x / distance, diffuseLow * scale, diffuseMid * scale,
                                diffuseHigh * scale, visitedHall);
                    }
                }
                double probability = (diffuseLow + diffuseMid + diffuseHigh) / remaining;
                specular = random.nextDouble() >= probability;
                if (specular) {
                    double specularProbability = 1 - probability;
                    low = (low - diffuseLow) / specularProbability;
                    mid = (mid - diffuseMid) / specularProbability;
                    high = (high - diffuseHigh) / specularProbability;
                    direction = direction.subtract(normal.scale(2 * direction.dot(normal))).normalize();
                } else {
                    low = diffuseLow / probability;
                    mid = diffuseMid / probability;
                    high = diffuseHigh / probability;
                    direction = sphere(random).add(normal).normalize();
                }
            }
        }
    }

    /** 几何角落不能把避开自相交的偏移点推进另一块实体。 */
    private static boolean insideCollision(LevelReader world, BlockPos speaker, Vec3 point) {
        var cell = BlockPos.containing(point);
        return covers(world, speaker, cell, point, false) || covers(world, speaker, cell.below(), point, true);
    }

    private static boolean covers(LevelReader world, BlockPos speaker, BlockPos cell, Vec3 point, boolean below) {
        if (cell.equals(speaker)) return false;
        var state = world.getBlockState(cell);
        if (state.isAir() || below && !state.hasLargeCollisionShape()) return false;
        if (!below && state.isCollisionShapeFullBlock(world, cell)) return true;
        var shape = state.getCollisionShape(world, cell);
        for (var part : shape.toAabbs()) {
            if (part.contains(point.x - cell.getX(), point.y - cell.getY(), point.z - cell.getZ())) return true;
        }
        return false;
    }

    private void add(double length, double pan, double low, double mid, double high, boolean visitedHall) {
        int bin = (int) Math.floor((length - direct) / SpeakerReflection.SOUND_SPEED / BIN_SECONDS);
        if (bin < 0 || bin >= bands[0].length) return;
        double right = .5 + .38 * pan;
        addTo(bands, bin, right, low, mid, high);
        if (visitedHall && viaHall != null) addTo(viaHall, bin, right, low, mid, high);
    }

    private static void addTo(double[][] values, int bin, double right, double low, double mid, double high) {
        double left = 1 - right;
        values[0][bin] += left * low;
        values[1][bin] += left * mid;
        values[2][bin] += left * high;
        values[3][bin] += right * low;
        values[4][bin] += right * mid;
        values[5][bin] += right * high;
    }

    private static Vec3 sphere(SplittableRandom random) {
        double y = random.nextDouble(-1, 1);
        double phi = random.nextDouble(2 * Math.PI);
        double radius = Math.sqrt(1 - y * y);
        return new Vec3(radius * Math.cos(phi), y, radius * Math.sin(phi));
    }

    double[][] bands() { return bands; }

    double[][] viaHall() { return viaHall == null ? new double[6][bands[0].length] : viaHall; }
}
