package com.zhongbai233.net_music_can_play_bili.media.audio;

import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerTransmission;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import org.junit.jupiter.api.Test;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.EXTEfx;
import org.lwjgl.openal.SOFTLoopback;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** 连续脉冲经过原生卷积，验证更新期间晚期声能不断流。 */
class LearnedRoomTransitionTest {
    @Test
    void overlapsOldAndNewTailAndDrainsOldHistory() {
        verifyContinuousTail(2);
    }

    @Test
    void oneSendDeviceRetainsItsTail() {
        verifyContinuousTail(1);
    }

    private static void verifyContinuousTail(int maxSends) {
        PlatformBootstrap.init();
        long previous = ALC10.alcGetCurrentContext();
        long device = SOFTLoopback.alcLoopbackOpenDeviceSOFT((CharSequence) null);
        assertNotEquals(0, device);
        int rate = 48_000;
        long context = ALC10.alcCreateContext(device, new int[]{
                ALC10.ALC_FREQUENCY, rate,
                SOFTLoopback.ALC_FORMAT_CHANNELS_SOFT, SOFTLoopback.ALC_STEREO_SOFT,
                SOFTLoopback.ALC_FORMAT_TYPE_SOFT, SOFTLoopback.ALC_FLOAT_SOFT,
                EXTEfx.ALC_MAX_AUXILIARY_SENDS, maxSends, 0});
        var old = SpeakerReverbBus.convolution();
        var next = SpeakerReverbBus.convolution();
        var output = new OpenALSpatialAudio();
        int delay = 4800;
        int impulseFrames = 12_000;
        var first = new float[2 * impulseFrames];
        var second = new float[first.length];
        first[2 * delay] = first[2 * delay + 1] = .3f;
        second[2 * delay] = second[2 * delay + 1] = .18f;
        old.updateImpulse(first);
        next.updateImpulse(second);
        try {
            assertNotEquals(0, context);
            assertTrue(ALC10.alcMakeContextCurrent(context));
            AL.createCapabilities(ALC.createCapabilities(device));
            assumeTrue(SpeakerReverbBus.supportsConvolution());
            assertEquals(maxSends, ALC10.alcGetInteger(device, EXTEfx.ALC_MAX_AUXILIARY_SENDS));
            assertTrue(output.init(1, 0, rate));
            var noDry = new SpeakerTransmission(0, 1);
            int changeAt = 24_576;
            int returnAt = 65_536;
            int frames = 106_496;
            int step = 1024;
            var signal = new float[2 * frames];
            var mixed = new float[512];
            int queued = 0;
            for (int frame = 0; frame < frames; frame += 256) {
                var desired = frame >= changeAt && frame < returnAt ? next : old;
                output.setSpeakerMix(.5f, noDry, null, 0, null, 0, desired, 1,
                        frame * 1_000_000_000L / rate);
                if (frame == changeAt + 1024 || frame == changeAt + 19_456) {
                    assertEquals(1, old.sendCount());
                    assertEquals(maxSends - 1, next.sendCount());
                }
                if (frame == returnAt - 1024) {
                    assertEquals(2 - maxSends, old.sendCount());
                    assertEquals(maxSends - 1, next.sendCount());
                }
                while (queued < frame + 2048) {
                    var pcm = new float[256];
                    if (queued % step == 0 && queued >= 2048) pcm[0] = .5f;
                    assertTrue(output.updateBedBlock(new float[][]{pcm}));
                    queued += 256;
                }
                output.pumpQueuedAudio();
                SOFTLoopback.alcRenderSamplesSOFT(device, mixed, 256);
                System.arraycopy(mixed, 0, signal, 2 * frame, mixed.length);
            }
            float reference = peak(signal, 8192 + delay);
            assertTrue(reference > .005f);
            for (int pulse = 8192; pulse + delay + 512 < frames; pulse += step) {
                float relative = peak(signal, pulse + delay) / reference;
                assertTrue(relative > .53f && relative < 1.7f, "过渡期间脉冲 " + pulse + " 的相对峰值 " + relative);
            }
            assertEquals(maxSends == 2 ? .6f : 1, peak(signal, returnAt - 4096 + delay) / reference, .03f);
            assertEquals(1, peak(signal, 98_304 + delay) / reference, .03f);
            assertTrue(old.hasSend());
            assertFalse(next.hasSend());
        } finally {
            if (context != 0 && ALC10.alcGetCurrentContext() == context) {
                output.cleanup();
                old.clear();
                next.clear();
                OpenALNativeDeleteQueue.drainNow();
            }
            ALC10.alcMakeContextCurrent(previous);
            if (context != 0) ALC10.alcDestroyContext(context);
            ALC10.alcCloseDevice(device);
            if (previous != 0) AL.createCapabilities(ALC.createCapabilities(ALC10.alcGetContextsDevice(previous)));
        }
    }

    private static float peak(float[] stereo, int frame) {
        float max = 0;
        for (int i = 2 * (frame - 64); i < 2 * (frame + 256); i++) max = Math.max(max, Math.abs(stereo[i]));
        return max;
    }
}
