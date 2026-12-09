package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.Vec3;
import java.util.Arrays;

/** 从耳位分批采集自由程、表面能量损失和向室外逃逸的比例，所有实体音箱共享同一次采样。 */
final class ListenerRoomAcoustics {
    /** 一轮采样覆盖的耳位方向数。 */
    private final int directions;
    private LevelReader world;
    private Vec3 ear, point, direction;
    private int ray, bounce, returns, flights;
    private double distance, retainedLow, retainedMid, retainedHigh, lateEnergy;
    private final double[][] energy = new double[3][64];
    private final int[] observed = new int[64];
    private double low, mid, high, traveled, earlyDiffuse;
    private long nextSweep;
    private boolean sampled;
    private SpeakerRoomResponse response = SpeakerRoomResponse.OPEN;

    /** 使用客户端生产环境的方向预算。 */
    ListenerRoomAcoustics() {
        this(32);
    }

    /** 在对照实验中使用另一方向预算，沿用相同的几何、能量衰减与混响参数计算。 */
    ListenerRoomAcoustics(int directions) {
        this.directions = directions;
    }

    SpeakerRoomResponse tick(LevelReader level, Vec3 listener, long now) {
        return tick(level, listener, now, 16);
    }

    SpeakerRoomResponse tick(LevelReader level, Vec3 listener, long now, int rayBudget) {
        if (level != world || ear == null || listener.distanceToSqr(ear) > 36) {
            clear();
            world = level;
            start(listener);
        }
        if (ray >= directions) {
            if (now < nextSweep) return response;
            start(listener);
        }
        var geometry = new AcousticGeometry(level);
        for (int i = 0; i < rayBudget && ray < directions; i++) {
            if (bounce == 0) {
                point = ear;
                direction = sphere(ray, directions);
                low = mid = high = 1;
                traveled = earlyDiffuse = 0;
            }
            var hit = geometry.cast(point, point.add(direction.scale(56)), null);
            flights++;
            if (hit == null || hit.material() == null) {
                // 已逃出已知房间的射线对后面的时间格贡献零；达到反弹预算的射线则到此截断。
                for (int bin = binAt(traveled); bin < observed.length; bin++) observed[bin]++;
                nextRay();
                continue;
            }
            var material = hit.material();
            double segment = point.distanceTo(hit.point());
            int firstBin = binAt(traveled);
            traveled += segment;
            for (int bin = firstBin; bin < binAt(traveled); bin++) {
                observed[bin]++;
                energy[0][bin] += low;
                energy[1][bin] += mid;
                energy[2][bin] += high;
            }
            distance += segment;
            returns++;
            retainedLow += material.roomLow;
            retainedMid += material.roomMid;
            retainedHigh += material.roomHigh;
            // 只有射线实际在房内返回三次，才将前两次未进入镜面路径的散射能量送入尾音。
            if (bounce < 2) earlyDiffuse += (low * material.diffuseLow + mid * material.diffuseMid
                    + high * material.diffuseHigh) / 3;
            else if (bounce == 2) lateEnergy += earlyDiffuse;
            low *= material.roomLow;
            mid *= material.roomMid;
            high *= material.roomHigh;
            if (bounce >= 2) lateEnergy += (low + mid + high) / 3;
            if (++bounce >= 6) {
                nextRay();
                continue;
            }
            var n = new Vec3(hit.normal().getStepX(), hit.normal().getStepY(), hit.normal().getStepZ());
            var reflected = direction.subtract(n.scale(2 * direction.dot(n)));
            // 共用一条几何射线，按三频带剩余能量选择镜面或漫反射，再用抽样概率校正各带权重。
            double probability = (low * material.scatterLow + mid * material.scatterMid + high * material.scatterHigh)
                    / (low + mid + high);
            double choice = (ray * .61803398875 + bounce * .41421356237) % 1;
            boolean diffuse = choice < probability;
            low *= branchWeight(material.scatterLow, probability, diffuse);
            mid *= branchWeight(material.scatterMid, probability, diffuse);
            high *= branchWeight(material.scatterHigh, probability, diffuse);
            if (diffuse) {
                var scatter = sphere((ray * 37 + bounce * 19) % 127, 127);
                // 单位球面均匀样本与法线相加，得到朝外的余弦加权半球方向。
                direction = scatter.add(n).normalize();
            } else {
                direction = reflected;
            }
            point = hit.point().relative(hit.normal(), .006);
        }
        if (ray == directions) {
            double meanFlight = returns == 0 ? 0 : distance / returns;
            float wet = (float) (.42 * Math.sqrt(lateEnergy / (directions * 4)));
            var observed = wet < .012 ? SpeakerRoomResponse.OPEN : new SpeakerRoomResponse(
                    decay(0, meanFlight, retainedLow), decay(1, meanFlight, retainedMid), decay(2, meanFlight, retainedHigh),
                    (float) Math.clamp(2 * meanFlight / SpeakerReflection.SOUND_SPEED, .008, .09), wet);
            response = sampled ? response.toward(observed, .55f) : observed;
            if (response.gain() < .006f && observed.gain() == 0) response = SpeakerRoomResponse.OPEN;
            sampled = true;
            nextSweep = now + 150_000_000L;
        }
        return response;
    }

    static double branchWeight(double fraction, double sampledFraction, boolean diffuse) {
        return diffuse ? fraction / sampledFraction : (1 - fraction) / (1 - sampledFraction);
    }

    /** 以 10 毫秒为单位统计传播能量，避免在音频采样率上遍历世界。 */
    private int binAt(double meters) {
        return Math.min(observed.length, (int) Math.ceil(meters / (SpeakerReflection.SOUND_SPEED * .01)));
    }

    /** 对可靠采样的分频能量衰减段拟合斜率；短轨迹的衰减不足时用平均自由程外推。 */
    private float decay(int band, double meanFlight, double retained) {
        double sumX = 0, sumY = 0, sumXX = 0, sumXY = 0, first = 0, last = 0;
        int count = 0;
        for (int i = 1; i < observed.length; i++) {
            if (observed[i] < directions * .8 || energy[band][i] <= 0) break;
            double db = 10 * Math.log10(energy[band][i] / observed[i]);
            if (db > -2) continue;
            if (db < -25) break;
            double seconds = i * .01;
            if (count++ == 0) first = db;
            last = db;
            sumX += seconds;
            sumY += db;
            sumXX += seconds * seconds;
            sumXY += seconds * db;
        }
        if (count >= 4 && first - last >= 3) {
            double slope = (count * sumXY - sumX * sumY) / (count * sumXX - sumX * sumX);
            if (slope < 0) return (float) Math.clamp(-60 / slope, .1, 4);
        }
        double survival = Math.clamp(retained / flights, .001, .98);
        return (float) Math.clamp(-6 * Math.log(10) * meanFlight / (SpeakerReflection.SOUND_SPEED * Math.log(survival)), .1, 4);
    }

    private static Vec3 sphere(int i, int count) {
        double y = 1 - 2 * (i + .5) / count, r = Math.sqrt(1 - y * y), angle = i * 2.399963229728653;
        return new Vec3(r * Math.cos(angle), y, r * Math.sin(angle));
    }

    private void nextRay() {
        ray++;
        bounce = 0;
    }

    private void start(Vec3 listener) {
        ear = listener;
        ray = bounce = returns = flights = 0;
        distance = retainedLow = retainedMid = retainedHigh = lateEnergy = 0;
        Arrays.fill(observed, 0);
        for (var band : energy) Arrays.fill(band, 0);
    }

    /** 世界变化时尽快安排下一轮采样，允许本轮完成以免连续方块更新饿死房间估计。 */
    void resampleSoon() { nextSweep = 0; }

    void clear() {
        world = null;
        ear = null;
        sampled = false;
        nextSweep = 0;
        response = SpeakerRoomResponse.OPEN;
    }
}
