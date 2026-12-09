package com.zhongbai233.net_music_can_play_bili.media.audio;

import java.util.Random;

/** 在首次使用时生成和离线渲染同频段、同均方能量的稳定尾音纹理。 */
final class RoomEnvelopeNoise {
    private RoomEnvelopeNoise() {}

    static float[] create() {
        // 48 kHz 四阶巴特沃斯滤波，依次是 300 Hz 以下、300–1500 Hz、1500 Hz 以上。
        double[][][] bands = {
                {
                        {1.412726536246812e-7, 2.825453072493624e-7, 1.412726536246812e-7, -1.9285084850826342, .9299964423952546},
                        {1, 2, 1, -1.968877497385758, .9703966017571153}
                },
                {
                        {3.1238976917082644e-5, 6.247795383416529e-5, 3.1238976917082644e-5, -1.790889363843181, .8094026503567527},
                        {1, 2, 1, -1.8713292822672012, .905901977254544},
                        {1, -2, 1, -1.9206590285099534, .923455552781234},
                        {1, -2, 1, -1.9775539328319536, .9791710603623647}
                },
                {
                        {.7733467891606218, -1.5466935783212437, .7733467891606218, -1.662009959637885, .6945706597009516},
                        {1, -2, 1, -1.8252977819120153, .8610574795347461}
                }
        };
        int frames = 112_800;
        int warmup = 2_400;
        var noise = new float[frames * 6];
        var random = new Random(538177);
        var input = new double[frames + warmup];
        for (int side = 0; side < 2; side++) {
            for (int i = 0; i < input.length; i++) input[i] = random.nextGaussian();
            for (int band = 0; band < bands.length; band++) {
                var signal = input.clone();
                for (var coefficients : bands[band]) filter(signal, coefficients);
                double energy = 0;
                for (int i = warmup; i < signal.length; i++) energy += signal[i] * signal[i];
                double gain = Math.sqrt(frames / energy);
                int offset = side * bands.length + band;
                for (int i = 0; i < frames; i++) noise[6 * i + offset] = (float) (signal[i + warmup] * gain);
            }
        }
        return noise;
    }

    private static void filter(double[] signal, double[] coefficients) {
        double first = 0;
        double second = 0;
        for (int i = 0; i < signal.length; i++) {
            double sample = signal[i];
            double output = coefficients[0] * sample + first;
            first = coefficients[1] * sample - coefficients[3] * output + second;
            second = coefficients[2] * sample - coefficients[4] * output;
            signal[i] = output;
        }
    }
}
