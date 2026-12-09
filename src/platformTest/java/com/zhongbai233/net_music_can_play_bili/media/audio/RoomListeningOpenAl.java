package com.zhongbai233.net_music_can_play_bili.media.audio;

import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerReflection;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerRoomResponse;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerTransmission;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.SOFTLoopback;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** 在无界面的回环设备中用 NCPB 实际的 OpenAL 输出合成定点脉冲响应。 */
public final class RoomListeningOpenAl {
    private RoomListeningOpenAl() {}

    /**
     * 捕获双声道交错浮点音频，包含为声源启动保留的前置采样。
     * @param source 以世界坐标表示的音箱中心
     * @param ear 对应的固定耳位
     * @param paths 需要加入脉冲响应的生产反射路径，空列表只保留直达声和可选尾音
     * @param room 需要应用的本地混响，OPEN 分支为干声
     * @param frames 输出采样帧数，正数且为 256 的倍数
     * @param rate PCM 和回环设备采样率
     * @param impulse 送入单位脉冲的媒体采样位置
     * @return 双声道浮点脉冲响应
     */
    public static float[] capture(Vec3 source, Vec3 ear, List<SpeakerReflection> paths, SpeakerRoomResponse room,
            int frames, int rate, int impulse) {
        return capture(source, ear, paths, room, frames, rate, impulse, null, false);
    }

    /** 用生产混音入口捕获卷积发送与缺少脉冲时的回退。 */
    public static float[] captureLearned(Vec3 source, Vec3 ear, SpeakerRoomResponse fallback,
            int frames, int impulse, float[] learnedImpulse, boolean expectConvolution) {
        return capture(source, ear, List.of(), fallback, frames, 48_000, impulse,
                learnedImpulse == null ? new float[0] : learnedImpulse, expectConvolution);
    }

    /** 用真实音频队列触发每路发送，检查共享卷积、电平和关闭后的 EAX 回退。 */
    public static void verifySharedSends(List<LearnedRoomSend> sends, Runnable afterBind) {
        long previous = ALC10.alcGetCurrentContext();
        long device = SOFTLoopback.alcLoopbackOpenDeviceSOFT((CharSequence) null);
        assertNotEquals(0, device);
        long context = ALC10.alcCreateContext(device, new int[]{ALC10.ALC_FREQUENCY, 48_000,
                SOFTLoopback.ALC_FORMAT_CHANNELS_SOFT, SOFTLoopback.ALC_STEREO_SOFT,
                SOFTLoopback.ALC_FORMAT_TYPE_SOFT, SOFTLoopback.ALC_FLOAT_SOFT, 0});
        var outputs = new ArrayList<OpenALSpatialAudio>();
        var fallback = new SpeakerReverbBus();
        var direct = new SpeakerTransmission(.7f, 1);
        try {
            assertNotEquals(0, context);
            assertTrue(ALC10.alcMakeContextCurrent(context));
            AL.createCapabilities(ALC.createCapabilities(device));
            assumeTrue(SpeakerReverbBus.supportsConvolution());
            fallback.update(new SpeakerRoomResponse(.45f, .65f, .55f, .06f, .25f));
            for (var send : sends) {
                var output = new OpenALSpatialAudio();
                outputs.add(output);
                assertTrue(output.init(1, 0, 48_000));
                output.setSpeakerMix(.5f, direct, fallback, .5f);
                output.setSpeakerMix(.5f, direct, fallback, .5f, null, 0, send.bus(), send.gain());
            }
            assertEquals(0, fallback.sendCount());
            afterBind.run();

            var sum = new float[16_384 * 2];
            var mixed = new float[512];
            int queued = 0;
            for (int frame = 0; frame < sum.length / 2; frame += 256) {
                while (queued < frame + 2048) {
                    for (int i = 0; i < outputs.size(); i++) {
                        var samples = new float[256];
                        int offset = 2048 + i * 256 - queued;
                        if (offset >= 0 && offset < samples.length) samples[offset] = .5f;
                        assertTrue(outputs.get(i).updateBedBlock(new float[][]{samples}));
                    }
                    queued += 256;
                }
                for (var output : outputs) output.pumpQueuedAudio();
                SOFTLoopback.alcRenderSamplesSOFT(device, mixed, 256);
                System.arraycopy(mixed, 0, sum, 2 * frame, mixed.length);
            }
            // 尾音峰在所有干声之后。逐路入声时间相隔 256 帧。
            float reference = wetPeak(sum, 2048 + 7200);
            assertTrue(reference > .001f);
            for (int i = 1; i < outputs.size(); i++) {
                float peak = wetPeak(sum, 2048 + 7200 + i * 256);
                assertEquals(sends.get(i).gain() / sends.getFirst().gain(), peak / reference, .035f);
            }

            for (var output : outputs) output.setSpeakerMix(.5f, direct, fallback, .5f);
            assertEquals(sends.size(), fallback.sendCount());
            for (var send : sends) assertEquals(0, send.bus().sendCount());
        } finally {
            if (context != 0 && ALC10.alcGetCurrentContext() == context) {
                for (var output : outputs) output.cleanup();
                fallback.clear();
                OpenALNativeDeleteQueue.drainNow();
            }
            ALC10.alcMakeContextCurrent(previous);
            if (context != 0) ALC10.alcDestroyContext(context);
            ALC10.alcCloseDevice(device);
            if (previous != 0) AL.createCapabilities(ALC.createCapabilities(ALC10.alcGetContextsDevice(previous)));
        }
    }

    private static float wetPeak(float[] stereo, int at) {
        float peak = 0;
        for (int i = 2 * (at - 32); i < 2 * (at + 160); i++) peak = Math.max(peak, Math.abs(stereo[i]));
        return peak;
    }

    private static float[] capture(Vec3 source, Vec3 ear, List<SpeakerReflection> paths, SpeakerRoomResponse room,
            int frames, int rate, int impulse, float[] learnedImpulse, boolean expectConvolution) {
        assertTrue(ALC10.alcIsExtensionPresent(0, "ALC_SOFT_loopback"));
        long previous = ALC10.alcGetCurrentContext();
        long device = SOFTLoopback.alcLoopbackOpenDeviceSOFT((CharSequence) null);
        assertNotEquals(0, device);
        int[] attrs = {ALC10.ALC_FREQUENCY, rate, SOFTLoopback.ALC_FORMAT_CHANNELS_SOFT, SOFTLoopback.ALC_STEREO_SOFT,
                SOFTLoopback.ALC_FORMAT_TYPE_SOFT, SOFTLoopback.ALC_FLOAT_SOFT, 0};
        long context = ALC10.alcCreateContext(device, attrs);
        var output = new OpenALSpatialAudio();
        var reverb = new SpeakerReverbBus();
        var learned = learnedImpulse == null ? null : SpeakerReverbBus.convolution();
        try {
            assertNotEquals(0, context);
            assertTrue(ALC10.alcMakeContextCurrent(context));
            AL.createCapabilities(ALC.createCapabilities(device));
            assertTrue(AL.getCapabilities().ALC_EXT_EFX);
            assertTrue(output.init(1, 0, rate));
            AL10.alListener3f(AL10.AL_POSITION, (float) ear.x, (float) ear.y, (float) ear.z);
            output.setSpeakerArrivalDirection(source, new float[]{(float) ear.x, (float) ear.y, (float) ear.z});
            float distance = (float) source.distanceTo(ear);
            float gain = AudioPlaybackRange.evaluateSphere(distance, AudioPlaybackRange.DEFAULT_DISTANCE, 1, true).gain();
            reverb.update(room);
            output.setSpeakerMix(gain, SpeakerTransmission.CLEAR, reverb, AudioPlaybackRange.roomSendRatio(distance));
            if (learned != null) {
                if (expectConvolution) assumeTrue(SpeakerReverbBus.supportsConvolution());
                if (learnedImpulse.length != 0) learned.updateImpulse(learnedImpulse);
                output.setSpeakerMix(gain, SpeakerTransmission.CLEAR, reverb, AudioPlaybackRange.roomSendRatio(distance),
                        null, 0, learned);
                assertEquals(expectConvolution, learned.hasSend());
                assertEquals(!expectConvolution && room.gain() > 0, reverb.hasSend());
            }
            output.setSpeakerReflections(!paths.isEmpty(), paths, gain);
            var outputPcm = new float[2 * frames];
            var block = new float[512];
            int next = 0;
            for (int start = 0; start < frames; start += 256) {
                while (next < start + 2048) {
                    var pcm = new float[256];
                    if (next <= impulse && impulse < next + pcm.length) pcm[impulse - next] = .5f;
                    assertTrue(output.updateBedBlock(new float[][]{pcm}));
                    next += pcm.length;
                }
                output.pumpQueuedAudio();
                SOFTLoopback.alcRenderSamplesSOFT(device, block, 256);
                System.arraycopy(block, 0, outputPcm, 2 * start, block.length);
            }
            return outputPcm;
        } finally {
            if (context != 0 && ALC10.alcGetCurrentContext() == context) {
                output.cleanup();
                reverb.clear();
                if (learned != null) learned.clear();
                OpenALNativeDeleteQueue.drainNow();
            }
            ALC10.alcMakeContextCurrent(previous);
            if (context != 0) ALC10.alcDestroyContext(context);
            ALC10.alcCloseDevice(device);
            if (previous != 0) AL.createCapabilities(ALC.createCapabilities(ALC10.alcGetContextsDevice(previous)));
        }
    }
}
