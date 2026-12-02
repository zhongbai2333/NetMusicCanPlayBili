package com.zhongbai233.net_music_can_play_bili.media.audio;

import org.junit.jupiter.api.Test;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.SOFTLoopback;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** 在本机 OpenAL Soft 回环设备上检查实际输出频谱，不占用扬声器。 */
class SpeakerDirectFilterTest {
    @Test
    void filtersAlreadyQueuedAudioOnOneSpeakerAndRestoresItOnOpening() {
        assumeTrue(ALC10.alcIsExtensionPresent(0, "ALC_SOFT_loopback"));
        long previous = ALC10.alcGetCurrentContext();
        long device = SOFTLoopback.alcLoopbackOpenDeviceSOFT((CharSequence) null);
        assertNotEquals(0, device);
        long context = 0;
        try {
            context = ALC10.alcCreateContext(device, new int[] {
                    ALC10.ALC_FREQUENCY, 48000, SOFTLoopback.ALC_FORMAT_CHANNELS_SOFT, SOFTLoopback.ALC_STEREO_SOFT,
                    SOFTLoopback.ALC_FORMAT_TYPE_SOFT, SOFTLoopback.ALC_FLOAT_SOFT, 0});
            assertNotEquals(0, context);
            assertTrue(ALC10.alcMakeContextCurrent(context));
            assumeTrue(AL.createCapabilities(ALC.createCapabilities(device)).ALC_EXT_EFX);
            OpenALSpatialAudio left = new OpenALSpatialAudio();
            OpenALSpatialAudio right = new OpenALSpatialAudio();
            try {
                queueTones(left, 375, 6000);
                queueTones(right, 750, 9000);
                double[] open = renderBands(device);
                left.setBedGain(0, 0.75F);
                left.setSpeakerHighFrequencyGain(0.35F);
                double[] closed = renderBands(device);
                left.setBedGain(0, 1);
                left.setSpeakerHighFrequencyGain(1);
                double[] reopened = renderBands(device);
                for (int i = 0; i < open.length; i++) {
                    assertTrue(open[i] > 0.01);
                    assertEquals(1, reopened[i] / open[i], 0.035);
                }
                assertTrue(closed[0] / open[0] > 0.65 && closed[0] / open[0] < 0.85);
                assertTrue(closed[1] / open[1] < 0.48);
                assertEquals(1, closed[2] / open[2], 0.035);
                assertEquals(1, closed[3] / open[3], 0.035);
                System.out.printf("375/6000/750/9000 Hz closed/open = %.3f %.3f %.3f %.3f%n",
                        closed[0] / open[0], closed[1] / open[1], closed[2] / open[2], closed[3] / open[3]);
            } finally {
                left.cleanup();
                right.cleanup();
                OpenALNativeDeleteQueue.drainNow();
            }
        } finally {
            ALC10.alcMakeContextCurrent(previous);
            if (context != 0) ALC10.alcDestroyContext(context);
            ALC10.alcCloseDevice(device);
            if (previous != 0) AL.createCapabilities(ALC.createCapabilities(ALC10.alcGetContextsDevice(previous)));
        }
    }

    /** 每块正好容纳整数个周期，在一次性排队后改变滤波，验证播放时间线持续。 */
    private void queueTones(OpenALSpatialAudio output, int low, int high) {
        assertTrue(output.init(1, 0, 48000));
        float[][] tones = new float[1][256];
        for (int i = 0; i < tones[0].length; i++) {
            double angle = 2 * Math.PI * i / 48000;
            tones[0][i] = (float) (0.1 * (Math.sin(angle * low) + Math.sin(angle * high)));
        }
        for (int i = 0; i < 48; i++) assertTrue(output.updateBedBlock(tones));
        output.pumpQueuedAudio();
    }

    /** 丢弃切换时的设备平滑过渡，以相干频谱测量两只音箱各自的低、高频。 */
    private double[] renderBands(long device) {
        float[] stereo = new float[4096 * 2];
        SOFTLoopback.alcRenderSamplesSOFT(device, stereo, 4096);
        int[] frequencies = {375, 6000, 750, 9000};
        double[] bands = new double[frequencies.length];
        for (int k = 0; k < frequencies.length; k++) {
            double real = 0, imaginary = 0;
            for (int i = 1024; i < 4096; i++) {
                double sample = stereo[i * 2] + stereo[i * 2 + 1];
                double angle = 2 * Math.PI * frequencies[k] * i / 48000;
                real += sample * Math.cos(angle);
                imaginary += sample * Math.sin(angle);
            }
            bands[k] = Math.hypot(real, imaginary) / 3072;
        }
        return bands;
    }
}
