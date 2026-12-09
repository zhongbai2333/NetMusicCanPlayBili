package com.zhongbai233.net_music_can_play_bili.media.audio;

import java.util.Arrays;

/** 原型使用的定长分块重叠相加卷积，输入单声道，输出独立的左右尾音。 */
final class RoomTailConvolver {
    /** 音频块长度及其两倍的变换长度，单位采样。 */
    private final int block, length;
    /** 变换在构造时预计算，并由处理和准备脉冲共用。 */
    private final RoomTailFft fft;
    /** 各声道的脉冲分区只保存正频率部分。 */
    private final float[][][] kernelReal, kernelImaginary;
    /** 输入历史环保存复用空间，变换完后只读取正频率。 */
    private final float[][] historyReal, historyImaginary;
    /** 输出的复数工作区与左右声道的延后半块。 */
    private final float[] resultReal, resultImaginary;
    /** 上一轮变换的后一半在下一次回放时叠加。 */
    private final float[][] overlap;
    /** 当前写入的输入历史帧。 */
    private int head;

    /** 准备可复用的分区并清空历史，输入脉冲是交错双声道。 */
    RoomTailConvolver(int block, float[] stereoImpulse) {
        if (stereoImpulse.length == 0 || stereoImpulse.length % 2 != 0) throw new IllegalArgumentException("尾音脉冲长度无效");
        this.block = block;
        length = 2 * block;
        fft = new RoomTailFft(length);
        int partitions = Math.ceilDiv(stereoImpulse.length / 2, block);
        kernelReal = new float[2][partitions][block + 1];
        kernelImaginary = new float[2][partitions][block + 1];
        historyReal = new float[partitions][length];
        historyImaginary = new float[partitions][length];
        resultReal = new float[length];
        resultImaginary = new float[length];
        overlap = new float[2][block];
        for (int side = 0; side < 2; side++) {
            for (int partition = 0; partition < partitions; partition++) {
                Arrays.fill(resultReal, 0);
                Arrays.fill(resultImaginary, 0);
                int impulseOffset = partition * block;
                int count = Math.min(block, stereoImpulse.length / 2 - impulseOffset);
                for (int i = 0; i < count; i++) resultReal[i] = stereoImpulse[2 * (impulseOffset + i) + side];
                fft.transform(resultReal, resultImaginary, false);
                System.arraycopy(resultReal, 0, kernelReal[side][partition], 0, block + 1);
                System.arraycopy(resultImaginary, 0, kernelImaginary[side][partition], 0, block + 1);
            }
        }
    }

    /** 连续处理固定长度的一块音频，不在回调中分配数组。 */
    void process(float[] mono, float[] stereo) {
        float[] inputReal = historyReal[head];
        float[] inputImag = historyImaginary[head];
        System.arraycopy(mono, 0, inputReal, 0, block);
        Arrays.fill(inputReal, block, length, 0);
        Arrays.fill(inputImag, 0);
        fft.transform(inputReal, inputImag, false);
        for (int side = 0; side < 2; side++) {
            Arrays.fill(resultReal, 0);
            Arrays.fill(resultImaginary, 0);
            int previous = head;
            for (int partition = 0; partition < historyReal.length; partition++) {
                float[] real = historyReal[previous];
                float[] imaginary = historyImaginary[previous];
                float[] filter = kernelReal[side][partition];
                float[] phase = kernelImaginary[side][partition];
                for (int i = 0; i <= block; i++) {
                    resultReal[i] += filter[i] * real[i] - phase[i] * imaginary[i];
                    resultImaginary[i] += filter[i] * imaginary[i] + phase[i] * real[i];
                }
                if (--previous < 0) previous = historyReal.length - 1;
            }
            resultImaginary[0] = resultImaginary[block] = 0;
            for (int i = 1; i < block; i++) {
                resultReal[length - i] = resultReal[i];
                resultImaginary[length - i] = -resultImaginary[i];
            }
            fft.transform(resultReal, resultImaginary, true);
            float[] tail = overlap[side];
            for (int i = 0; i < block; i++) {
                stereo[2 * i + side] = resultReal[i] + tail[i];
                tail[i] = resultReal[i + block];
            }
        }
        if (++head == historyReal.length) head = 0;
    }
}
