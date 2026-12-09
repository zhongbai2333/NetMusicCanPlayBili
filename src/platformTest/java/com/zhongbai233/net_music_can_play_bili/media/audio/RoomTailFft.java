package com.zhongbai233.net_music_can_play_bili.media.audio;

/** 为固定音频块预计算置换和旋转因子，处理时复用调用者的浮点数组。 */
final class RoomTailFft {
    /** 位反转后的索引，长度等于变换长度。 */
    private final int[] reversed;
    /** 单位圆前半周的余弦和正号正弦。 */
    private final float[] cosine, sine;

    /** 长度必须为二的幂，供卷积器复用。 */
    RoomTailFft(int length) {
        if (length < 2 || Integer.bitCount(length) != 1) throw new IllegalArgumentException("FFT 长度无效");
        reversed = new int[length];
        cosine = new float[length / 2];
        sine = new float[length / 2];
        int shift = Integer.numberOfLeadingZeros(length) + 1;
        for (int i = 0; i < length; i++) reversed[i] = Integer.reverse(i) >>> shift;
        for (int i = 0; i < length / 2; i++) {
            double angle = 2 * Math.PI * i / length;
            cosine[i] = (float) Math.cos(angle);
            sine[i] = (float) Math.sin(angle);
        }
    }

    /** 就地更新复数数组，逆变换包含长度归一化。 */
    void transform(float[] real, float[] imaginary, boolean inverse) {
        int length = reversed.length;
        for (int i = 0; i < length; i++) {
            int target = reversed[i];
            if (target <= i) continue;
            float r = real[i], j = imaginary[i];
            real[i] = real[target];
            imaginary[i] = imaginary[target];
            real[target] = r;
            imaginary[target] = j;
        }
        for (int width = 2; width <= length; width *= 2) {
            int half = width / 2, step = length / width;
            for (int start = 0; start < length; start += width) {
                for (int offset = 0; offset < half; offset++) {
                    int left = start + offset, right = left + half;
                    float c = cosine[offset * step], s = sine[offset * step] * (inverse ? 1 : -1);
                    float r = c * real[right] - s * imaginary[right];
                    float j = s * real[right] + c * imaginary[right];
                    real[right] = real[left] - r;
                    imaginary[right] = imaginary[left] - j;
                    real[left] += r;
                    imaginary[left] += j;
                }
            }
        }
        if (inverse) {
            for (int i = 0; i < length; i++) {
                real[i] /= length;
                imaginary[i] /= length;
            }
        }
    }
}
