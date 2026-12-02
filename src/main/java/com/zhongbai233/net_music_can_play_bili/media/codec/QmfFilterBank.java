package com.zhongbai233.net_music_can_play_bili.media.codec;

import java.util.Arrays;

/**
 * 64 子带正交镜像滤波器组，用于 JOC
 *
 *
 * 用于在时域 PCM 和 QMF 子带域之间进行变换，JOC 混合矩阵在子带域中运算
 *
 * 每次变换处理 256 个时域样本 → 64 个子带 × 4 个复数时隙
 * 每个时隙包含 64 个实部 + 64 个虚部
 */
public class QmfFilterBank {

    /** 子带数量 */
    public static final int SUBBANDS = 64;

    /** 每次变换的输入样本数 */
    public static final int INPUT_SIZE = 256;

    /** 每次变换的输出时隙数 */
    public static final int TIMESLOTS = 4;
    private static final float INV_SQRT_SUBBANDS = 1.0f / (float) Math.sqrt(SUBBANDS);

    // 分析按子带、合成按样本连续读取；使用 double 保留原变换的乘法和舍入顺序。
    private static final double[][] ANALYSIS_COS = new double[SUBBANDS][SUBBANDS];
    private static final double[][] ANALYSIS_SIN = new double[SUBBANDS][SUBBANDS];
    private static final double[][] SYNTHESIS_COS = new double[SUBBANDS][SUBBANDS];
    private static final double[][] SYNTHESIS_SIN = new double[SUBBANDS][SUBBANDS];

    static {
        for (int band = 0; band < SUBBANDS; band++) {
            for (int n = 0; n < SUBBANDS; n++) {
                double angle = Math.PI / (2.0 * SUBBANDS) * (2 * band + 1) * (2 * n - (SUBBANDS - 1));
                ANALYSIS_COS[band][n] = SYNTHESIS_COS[n][band] = Math.cos(angle);
                ANALYSIS_SIN[band][n] = SYNTHESIS_SIN[n][band] = Math.sin(angle);
            }
        }
    }

    private static void analyzeSlot(float[] input, int offset, float[] bands) {
        int count = Math.min(SUBBANDS, input.length - offset);
        for (int band = 0; band < SUBBANDS; band++) {
            double[] cos = ANALYSIS_COS[band], sin = ANALYSIS_SIN[band];
            float real = 0, imag = 0;
            for (int n = 0; n < count; n++) {
                float x = input[offset + n];
                real += (float) (x * cos[n]);
                imag += (float) (x * sin[n]);
            }
            bands[2 * band] = real * INV_SQRT_SUBBANDS;
            bands[2 * band + 1] = imag * INV_SQRT_SUBBANDS;
        }
    }

    private static void synthesizeSlot(float[] bands, float[] output, int offset) {
        int count = Math.min(SUBBANDS, output.length - offset);
        for (int n = 0; n < count; n++) {
            double[] cos = SYNTHESIS_COS[n], sin = SYNTHESIS_SIN[n];
            float sample = 0;
            for (int band = 0; band < SUBBANDS; band++) {
                sample += (float) (bands[2 * band] * cos[band] + bands[2 * band + 1] * sin[band]);
            }
            output[offset + n] = sample * INV_SQRT_SUBBANDS;
        }
    }

    /** 每个解码线程独占的时隙工作区。写完一个对象即复用频谱，只有最终 PCM 进入播放队列。 */
    public static final class ObjectReconstruction {
        private float[][] beds = new float[0][];
        private final float[] mixed = new float[2 * SUBBANDS];

        public void reconstruct(float[][] pcm, int[] channelMap, float[][][][] matrices, float[][] output) {
            if (output.length == 0) return;
            if (beds.length != channelMap.length) beds = new float[channelMap.length][2 * SUBBANDS];
            for (int offset = 0; offset < output[0].length; offset += SUBBANDS) {
                int slot = (offset / SUBBANDS) % TIMESLOTS;
                for (int ch = 0; ch < beds.length; ch++) {
                    analyzeSlot(pcm[channelMap[ch]], offset, beds[ch]);
                }
                for (int obj = 0; obj < output.length; obj++) {
                    Arrays.fill(mixed, 0f);
                    float[][] weights = matrices[obj][slot];
                    for (int ch = 0; ch < Math.min(beds.length, weights.length); ch++) {
                        float[] bed = beds[ch], gains = weights[ch];
                        for (int band = 0; band < SUBBANDS; band++) {
                            mixed[2 * band] += bed[2 * band] * gains[band];
                            mixed[2 * band + 1] += bed[2 * band + 1] * gains[band];
                        }
                    }
                    synthesizeSlot(mixed, output[obj], offset);
                }
            }
        }
    }

    /** 将一块 PCM 变换为 [时隙][子带][实部、虚部]。 */
    public static float[][][] forward(float[] input) {
        float[][][] result = new float[TIMESLOTS][SUBBANDS][2];
        float[] bands = new float[2 * SUBBANDS];
        for (int ts = 0; ts < TIMESLOTS; ts++) {
            analyzeSlot(input, ts * SUBBANDS, bands);
            for (int band = 0; band < SUBBANDS; band++) {
                result[ts][band][0] = bands[2 * band];
                result[ts][band][1] = bands[2 * band + 1];
            }
        }
        return result;
    }

    /** 将一块复数子带还原为 PCM。 */
    public static float[] inverse(float[][][] input) {
        float[] output = new float[INPUT_SIZE];
        float[] bands = new float[2 * SUBBANDS];
        for (int ts = 0; ts < Math.min(input.length, TIMESLOTS); ts++) {
            for (int band = 0; band < SUBBANDS; band++) {
                bands[2 * band] = input[ts][band][0];
                bands[2 * band + 1] = input[ts][band][1];
            }
            synthesizeSlot(bands, output, ts * SUBBANDS);
        }
        return output;
    }

    /**
     * 应用 JOC 混合矩阵，从下混声道恢复对象音频
     *
     * @param downmixQmf  [声道][时隙][子带][2] QMF 域下混复数数据
     * @param mixMatrix   [对象][时隙][声道][子带] 混合系数（实数）
     * @param numChannels 下混声道数
     * @param numObjects  输出对象数
     * @return [对象][时隙][子带][2] 对象 QMF 系数
     */
    public static float[][][][] applyMixingMatrix(
            float[][][][] downmixQmf,
            float[][][][] mixMatrix,
            int numChannels, int numObjects) {

        float[][][][] result = new float[numObjects][TIMESLOTS][SUBBANDS][2];

        for (int ts = 0; ts < TIMESLOTS; ts++) {
            for (int sb = 0; sb < SUBBANDS; sb++) {
                for (int obj = 0; obj < numObjects; obj++) {
                    float realSum = 0, imagSum = 0;
                    int channels = Math.min(numChannels, Math.min(downmixQmf.length, mixMatrix[obj][ts].length));
                    for (int ch = 0; ch < channels; ch++) {
                        float coeff = mixMatrix[obj][ts][ch][sb];
                        realSum += downmixQmf[ch][ts][sb][0] * coeff;
                        imagSum += downmixQmf[ch][ts][sb][1] * coeff;
                    }
                    result[obj][ts][sb][0] = realSum;
                    result[obj][ts][sb][1] = imagSum;
                }
            }
        }
        return result;
    }

    /**
     * 便捷方法：对多声道执行前向 QMF
     *
     * @param pcm [声道][256] PCM 样本
     * @return [声道][时隙][子带][2]
     */
    public static float[][][][] forwardMulti(float[][] pcm) {
        int nch = pcm.length;
        float[][][][] result = new float[nch][][][];
        for (int ch = 0; ch < nch; ch++) {
            result[ch] = forward(pcm[ch]);
        }
        return result;
    }

    /**
     * 便捷方法：对多个对象执行逆向 QMF
     *
     * @param objectQmf [对象][时隙][子带][2]
     * @return [对象][256] PCM 样本
     */
    public static float[][] inverseMulti(float[][][][] objectQmf) {
        int nobj = objectQmf.length;
        float[][] result = new float[nobj][];
        for (int obj = 0; obj < nobj; obj++) {
            result[obj] = inverse(objectQmf[obj]);
        }
        return result;
    }
}
