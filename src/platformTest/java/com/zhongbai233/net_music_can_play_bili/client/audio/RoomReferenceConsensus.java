package com.zhongbai233.net_music_can_play_bili.client.audio;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.Vec3;

import java.util.SplittableRandom;

/** 合并互不重叠的射线批次，为训练数据抑制缺少重复采样支持的孤立晚期峰。 */
final class RoomReferenceConsensus {
    private static final int BATCHES = 3;
    /** 相邻两格内的到达能量也可支持同一局部反射。 */
    private static final int WINDOW_RADIUS = 2;
    private static final int WINDOW_BINS = 2 * WINDOW_RADIUS + 1;
    private static final double FADE_START = .55;
    private static final double FADE_END = .65;
    private static final double DOMINANT_RATIO = 4;

    private RoomReferenceConsensus() {}

    /** 把原有总射线预算分给三个批次，沿用原来的随机序列。 */
    static double[][] trace(LevelReader world, BlockPos speaker, Vec3 ear, double seconds, int rays, long seed) {
        if (rays < BATCHES) throw new IllegalArgumentException("参考射线不足以分成三个批次");
        var random = new SplittableRandom(seed);
        var samples = new double[BATCHES][][];
        var counts = new int[BATCHES];
        for (int batch = 0; batch < BATCHES; batch++) {
            counts[batch] = rays / BATCHES + (batch < rays % BATCHES ? 1 : 0);
            var reference = new RoomListeningReference(speaker.getCenter(), ear, Double.POSITIVE_INFINITY, seconds);
            reference.traceBatch(world, speaker, counts[batch], random);
            samples[batch] = reference.bands();
        }
        return combine(samples, counts);
    }

    /** 保留分批加权的早期能量，晚期只压低缺少第二个批次确认的独占能量。 */
    static double[][] combine(double[][][] samples, int[] counts) {
        int channels = samples[0].length;
        int bands = channels / 2;
        int bins = samples[0][0].length;
        int rays = counts[0] + counts[1] + counts[2];
        var result = new double[channels][bins];
        var support = new double[BATCHES];
        for (int bin = 0; bin < bins; bin++) {
            double delay = (bin + .5) * RoomListeningReference.BIN_SECONDS;
            double fade = Math.clamp((delay - FADE_START) / (FADE_END - FADE_START), 0, 1);
            int left = Math.max(0, bin - WINDOW_RADIUS);
            int right = Math.min(bins - 1, bin + WINDOW_RADIUS);
            for (int band = 0; band < bands; band++) {
                int dominant = -1;
                double scale = 1;
                if (fade > 0) {
                    for (int batch = 0; batch < BATCHES; batch++) {
                        support[batch] = stereoEnergy(samples[batch], band, bands, left, right);
                    }
                    int peak = largest(support);
                    double runnerUp = Math.max(support[(peak + 1) % BATCHES], support[(peak + 2) % BATCHES]);
                    double before = stereoEnergy(samples[peak], band, bands, Math.max(0, left - WINDOW_BINS), left - 1);
                    double after = stereoEnergy(samples[peak], band, bands, right + 1, Math.min(bins - 1, right + WINDOW_BINS));
                    // 持续的尾音即便在某一批更强，也有相邻时间窗的能量支持。
                    double supported = Math.max(runnerUp, Math.max(before, after));
                    if (support[peak] > DOMINANT_RATIO * supported) {
                        dominant = peak;
                        scale = (1 - fade) + fade * DOMINANT_RATIO * supported / support[peak];
                    }
                }
                for (int batch = 0; batch < BATCHES; batch++) {
                    double weight = (double) counts[batch] / rays;
                    if (batch == dominant) weight *= scale;
                    result[band][bin] += samples[batch][band][bin] * weight;
                    result[bands + band][bin] += samples[batch][bands + band][bin] * weight;
                }
            }
        }
        return result;
    }

    private static double stereoEnergy(double[][] batch, int band, int bands, int left, int right) {
        double sum = 0;
        for (int bin = left; bin <= right; bin++) sum += batch[band][bin] + batch[bands + band][bin];
        return sum;
    }

    private static int largest(double[] candidates) {
        int index = 0;
        for (int i = 1; i < candidates.length; i++) {
            if (candidates[i] > candidates[index]) index = i;
        }
        return index;
    }
}
