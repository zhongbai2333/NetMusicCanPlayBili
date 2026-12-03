package com.zhongbai233.net_music_can_play_bili.media.audio;

import com.zhongbai233.net_music_can_play_bili.bili.SpeakerAudioRelay;
import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerReflection;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerReflectionSend;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerReflectionKey;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerRoomResponse;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerTransmission;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackPresentationEnvelope;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.EXTEfx;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.SOFTLoopback;

import java.util.List;
import java.util.function.LongConsumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** 回环的是完整的原生空间化输出，比较左右声道中的直达脉冲与反射脉冲。 */
class SpeakerReflectionOutputTest {
    private static final int RATE = 48000;
    private static final int IMPULSE = 3840;

    @Test
    void recordsSampleAccurateSidedReflectionsAndClearsQueuedWetSoundWhenSeeking() {
        withLoopback(this::checkReflections);
    }

    @Test
    void isolatedLfeBurstEndsWhileTheListenerSitsStillAndStaysSilentAfterMoving() {
        withLoopback(2, device -> {
            float[] output = renderBassBurst(device, SpeakerBlockEntity.CH_LFE);
            double burst = energy(output, RATE / 3, RATE / 2);
            assertTrue(burst > 0.001, "the subwoofer must play the cue");
            assertTrue(energy(output, RATE / 2, RATE / 2 + RATE / 20) > burst * .001,
                    "the final low frequency arrival must reach the listener");
            assertTrue(energy(output, RATE, RATE * 2) < burst * 1e-8, "standing still");
            assertTrue(energy(output, 2 * RATE, 3 * RATE) < burst * 1e-8, "after moving");
            if (AL.getCapabilities().ALC_EXT_EFX) {
                float[] front = renderBassBurst(device, SpeakerBlockEntity.CH_L);
                assertTrue(energy(front, RATE, 2 * RATE) > energy(front, RATE / 3, RATE / 2) * 1e-6,
                        "the front speaker still excites the room with the same cue");
            }
        });
    }

    private float[] renderBassBurst(long device, int channel) {
        var relay = new SpeakerAudioRelay();
        var room = new SpeakerReverbBus();
        var doorway = new SpeakerReverbBus(1);
        try {
            BlockPos source = new BlockPos(4, 0, -8);
            relay.setPhysicalSpeaker(source);
            relay.setChannelIndex(channel);
            relay.setUserVolume(1);
            relay.setHandlerStarted(true);
            // Loopback renders seconds of media in milliseconds. Start at an already occupied seat.
            var fade = SpeakerAudioRelay.class.getDeclaredField("presentationEnvelope");
            fade.setAccessible(true);
            ((PlaybackPresentationEnvelope) fade.get(relay)).gain(true,
                    System.nanoTime() - PlaybackPresentationEnvelope.DURATION_NANOS);
            relay.setRoomBus(room);
            relay.setDoorwayBus(doorway);
            relay.updateDoorwaySend(1);
            var response = new SpeakerRoomResponse(3.9f, 2.5f, 1.2f, .039f, .38f);
            room.update(response);
            doorway.update(response);
            relay.setSpeakerReflections(List.of(new SpeakerReflection(source.getCenter(), new Vec3(5, 0, -8),
                    Vec3.ZERO, Direction.WEST, "stone", .036, .66f, .54f)));
            float[] result = new float[3 * RATE * 2];
            float[] ears = new float[3];
            int submitted = 0;
            for (int start = 0; start < 3 * RATE; start += 256) {
                while (submitted < start + 2048) {
                    float[] block = new float[256];
                    for (int i = 0; i < block.length; i++) {
                        int sample = submitted + i;
                        if (sample >= RATE / 4 && sample < RATE / 2)
                            block[i] = (float) (.65 * Math.sin(2 * Math.PI * 55 * sample / RATE));
                    }
                    relay.feedChannel(block);
                    submitted += block.length;
                }
                ears[0] = start < 2 * RATE ? 0 : 1;
                AL10.alListener3f(AL10.AL_POSITION, ears[0], 0, 0);
                relay.setListenerEar(new Vec3(ears[0], 0, 0));
                relay.tick(ears);
                float[] rendered = new float[512];
                SOFTLoopback.alcRenderSamplesSOFT(device, rendered, 256);
                System.arraycopy(rendered, 0, result, 2 * start, Math.min(rendered.length, result.length - 2 * start));
            }
            return result;
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        } finally {
            AL10.alListener3f(AL10.AL_POSITION, 0, 0, 0);
            relay.cleanup();
            room.clear();
            doorway.clear();
            OpenALNativeDeleteQueue.drainNow();
            SOFTLoopback.alcRenderSamplesSOFT(device, new float[1024], 512);
        }
    }

    @Test
    void aBlockOfStationaryReflectionMatchesFractionalSamplesAcrossTheRingAndItsEdges() {
        var history = new SpeakerSampleHistory(256, RATE);
        float[] raw = new float[13_000], filtered = new float[raw.length];
        float cutoff = (float) -Math.expm1(-2 * Math.PI * 1500 / RATE);
        float[] block = new float[256], low = new float[block.length];
        for (long start = 0; start < 12_288; start += 256) {
            float[] pcm = new float[256];
            for (int i = 0; i < pcm.length; i++) raw[(int) start + i] = pcm[i] = (float) Math.sin((start + i) * .02);
            history.append(start, pcm);
            if (start == 2048) history.readBands(start, 0, block, low);
        }
        float state = 0;
        for (int i = 0; i < raw.length; i++) filtered[i] = state += cutoff * (raw[i] - state);
        for (long start : new long[] {4096, 8200, 12240, 12320}) {
            for (double delay : new double[] {0, 23.75, 190.375}) {
                history.readBands(start, delay, block, low);
                for (int i = 0; i < block.length; i++) {
                    double at = start + i - delay;
                    assertEquals(interpolate(raw, at, 4096), block[i], 1e-7);
                    assertEquals(interpolate(filtered, at, 4096), low[i], 1e-6);
                }
            }
            history.crossfadeBands(start, 190.375, 23.75, .25F, .002F, block, low);
            for (int i = 0; i < block.length; i++) {
                float t = .25F + i * .002F;
                float a = interpolate(raw, start + i - 190.375, 4096);
                float b = interpolate(filtered, start + i - 190.375, 4096);
                assertEquals(a + t * (interpolate(raw, start + i - 23.75, 4096) - a), block[i], 1e-7);
                assertEquals(b + t * (interpolate(filtered, start + i - 23.75, 4096) - b), low[i], 1e-6);
            }
        }
        history.append(31_000, new float[256]);
        history.readBands(31_000, 32.5, block, low);
        assertArrayEquals(new float[256], block);
        assertArrayEquals(new float[256], low);
    }

    @Test
    void middleBandUsesTheSameMediaSamplesAcrossMovingDelayRingWrapAndSeek() {
        var history = new SpeakerSampleHistory(256, RATE);
        float[] pcm = new float[13000], low = new float[13000], upper = new float[13000];
        float a = (float) -Math.expm1(-2 * Math.PI * 300 / RATE);
        float b = (float) -Math.expm1(-2 * Math.PI * 1500 / RATE);
        float l = 0, u = 0;
        for (int start = 0; start < 12288; start += 256) {
            float[] block = new float[256];
            for (int i = 0; i < 256; i++) {
                int n = start + i;
                block[i] = pcm[n] = (float) (.25 * Math.sin(n * .10) + .22 * Math.sin(n * .014));
                low[n] = l += a * (pcm[n] - l);
                upper[n] = u += b * (pcm[n] - u);
            }
            history.append(start, block);
            if (start == 2048) history.readBass(start, 0, 0, 1, 0, new float[256]);
        }
        var oldPath = new SpeakerReflection(Vec3.ZERO, Vec3.ZERO, Vec3.ZERO, Direction.UP, "wood", 23.75 / RATE, 0, 1, 0, null);
        var newPath = new SpeakerReflection(Vec3.ZERO, Vec3.ZERO, Vec3.ZERO, Direction.UP, "wood", 190.375 / RATE, 0, 1, 0, null);
        var tap = new SpeakerReflectionTap(oldPath, RATE);
        tap.move(oldPath, 1, 0, 4096);
        tap.move(newPath, 1, 0, 8100);
        float[] out = new float[256];
        for (int start : new int[]{8110, 9050, 11100}) {
            tap.render(history, start, out);
            for (int i = 0; i < out.length; i++) {
                int n = start + i;
                double oldRead = n - 23.75, newRead = n - 190.375;
                float x = interpolate(upper, oldRead, 4096) - interpolate(low, oldRead, 4096);
                float y = interpolate(upper, newRead, 4096) - interpolate(low, newRead, 4096);
                float t = Math.clamp((n - 8100) / 2400f, 0, 1);
                assertEquals(x + t * (y - x), out[i], .000002);
            }
        }
        history.append(40000, new float[256]);
        tap.render(history, 40000, out);
        assertArrayEquals(new float[256], out);
    }

    private static float interpolate(float[] values, double at, int first) {
        int n = (int) Math.floor(at);
        float a = n < first ? 0 : values[n], b = n + 1 < first ? 0 : values[n + 1];
        return a + (float) (at - n) * (b - a);
    }

    @Test
    void movingTapCrossfadesBothDelayedBandsWithoutRestartingTheSourceFilter() {
        var history = new SpeakerSampleHistory(256, RATE);
        float[] pcm = new float[5000], low = new float[pcm.length];
        float cutoff = (float) -Math.expm1(-2 * Math.PI * 1500 / RATE);
        float state = 0;
        for (int i = 0; i < pcm.length; i++) {
            pcm[i] = (float) (.4 * Math.sin(i * .05) + .3 * Math.sin(i * .7));
            low[i] = state += cutoff * (pcm[i] - state);
        }
        history.append(0, pcm);
        var a = new SpeakerReflection(Vec3.ZERO, Vec3.ZERO, Vec3.ZERO, Direction.UP, "stone", 8.5 / RATE, .8F, .2F);
        var b = new SpeakerReflection(Vec3.ZERO, Vec3.ZERO, Vec3.ZERO, Direction.UP, "wood", 61.75 / RATE, .3F, .1F);
        var tap = new SpeakerReflectionTap(a, RATE);
        tap.move(a, 1, 0, 0);
        tap.align(0);
        tap.move(b, 1, 0, 1024);
        float[] output = new float[256];
        for (int start : new int[]{1024, 2048, 3584}) {
            tap.render(history, start, output);
            for (int i = 0; i < output.length; i++) {
                int n = start + i;
                float t = Math.clamp((n - 1024) / 2400F, 0, 1);
                float oldDry = interpolate(pcm, n - 8.5, 0), oldLow = interpolate(low, n - 8.5, 0);
                float dry = oldDry + t * (interpolate(pcm, n - 61.75, 0) - oldDry);
                float bass = oldLow + t * (interpolate(low, n - 61.75, 0) - oldLow);
                float highGain = .2F - .1F * t, lowGain = .8F - .5F * t;
                assertEquals(highGain * dry + (lowGain - highGain) * bass, output[i], 2e-6);
            }
        }
    }

    @Test
    void seatPropagationDelaysTheFinalImpulseAndReflectsItWithoutExtendingTheMediaClock() {
        withLoopback(device -> {
            int near = SeatCalibration.flightMicrosFor(8), far = SeatCalibration.flightMicrosFor(20);
            float[] a = captureFlight(device, near, 0, false, false);
            float[] b = captureFlight(device, far, 0, false, false);
            float[] aligned = captureFlight(device, near, far - near, false, false);
            float[] wet = captureFlight(device, near, far - near, true, false);
            int early = peak(a, 2800, 4000, 1), late = peak(b, 4400, 5300, 1);
            assertTrue(Math.abs(a[2 * early + 1]) > .05 && Math.abs(b[2 * late + 1]) > .05);
            assertEquals(1679, late - early, 1);
            assertEquals(late, peak(aligned, 4400, 5300, 1), 1);
            int echo = peak(wet, late + 800, late + 1120, 1);
            assertEquals(960, echo - late, 2);
            assertTrue(Math.abs(wet[2 * echo + 1]) > .04);
            assertTrue(energy(aligned, echo - 4, echo + 5) < 1e-8);

            float[] broadcast = captureFlight(device, SeatCalibration.flightMicrosFor(150), 0, false, false);
            int distant = peak(broadcast, 22500, 23900, 1);
            assertEquals(Math.round((150 - 20) * RATE / 343.0), distant - late, 1);
            assertTrue(Math.abs(broadcast[2 * distant + 1]) > .05);
            float[] seek = captureFlight(device, far, 0, true, true);
            assertTrue(energy(seek, 2000, 8000) < 1e-8);
        });
    }

    @Test
    void sharedWallPlaysTheLastImpulseAfterTheMainProgramClockStops() {
        withLoopback(device -> {
            var clock = new OpenALSpatialAudio();
            var speaker = new OpenALSpatialAudio();
            try {
                assertTrue(clock.init(2, 0, RATE));
                assertTrue(speaker.init(1, 0, RATE));
                assertTrue(clock.canMixSpeakerReflections(RATE));
                var wall = new Vec3(2, 0, -3);
                var path = new SpeakerReflection(new Vec3(0, 0, -8), wall, Vec3.ZERO,
                        Direction.WEST, "stone", .02, .75f, .75f);
                var sends = List.of(new SpeakerReflectionSend(path, path, SpeakerReflectionKey.of(path)));
                speaker.setBedGain(0, 0);
                speaker.setSpeakerFlight(true, SeatCalibration.flightMicrosFor(20), 0, true);
                for (int n = 0; n < 8; n++) {
                    var block = new float[256];
                    if (n == 7) block[250] = .8f;
                    assertTrue(clock.updateBedBlock(new float[2][256]));
                    assertTrue(speaker.updateBedBlock(new float[][]{block}));
                }
                var sound = new float[2 * 10240];
                var part = new float[2 * 128];
                for (int i = 0; i < 10240; i += 128) {
                    speaker.setSpeakerReflections(true, List.of(), 1);
                    clock.pumpQueuedAudio();
                    speaker.pumpQueuedAudio();
                    clock.stageSpeakerReflections(speaker, sends);
                    clock.finishSpeakerReflections();
                    SOFTLoopback.alcRenderSamplesSOFT(device, part, 128);
                    System.arraycopy(part, 0, sound, 2 * i, part.length);
                }
                assertEquals(2048, clock.getConsumedSamples());
                int arrival = peak(sound, 5300, 6350, 1);
                assertEquals(2042 + 2799 + 960, arrival, 8);
                assertTrue(Math.abs(sound[2 * arrival + 1]) > .1);
                assertTrue(energy(sound, 1600, 4500) < 1e-8);
            } finally {
                speaker.cleanup();
                clock.cleanup();
                OpenALNativeDeleteQueue.drainNow();
            }
        });
    }

    private float[] captureFlight(long device, int flight, int compensation, boolean reflect, boolean seek) {
        var output = new OpenALSpatialAudio();
        try {
            assertTrue(output.init(1, 0, RATE));
            output.updatePositions(new float[][]{{0, 0, 1}}, null, new float[3], new float[]{0, 0, -1});
            output.setBedGain(0, .6f);
            output.setSpeakerFlight(true, flight, compensation, true);
            var path = new SpeakerReflection(new Vec3(0, 0, -8), new Vec3(1, 0, -3), Vec3.ZERO,
                    Direction.WEST, "stone", .02, .5f, .5f);
            output.setSpeakerReflections(reflect, reflect ? List.of(path) : List.of(), 1);
            for (int b = 0; b < 8; b++) {
                var pcm = new float[256];
                if (b == 7) pcm[250] = .8f;
                assertTrue(output.updateBedBlock(new float[][]{pcm}));
            }
            float[] sound = new float[2 * 25600], block = new float[2 * 128];
            for (int i = 0; i < 25600; i += 128) {
                output.pumpQueuedAudio();
                if (i == 2048) {
                    assertEquals(2048, output.getConsumedSamples());
                    assertEquals(2048, output.submittedMediaEnd());
                    assertTrue(output.hasPlayingReflection());
                    if (seek) {
                        output.setPaused(true);
                        output.flushQueuedAudio(48000);
                        output.setPaused(false);
                    }
                }
                SOFTLoopback.alcRenderSamplesSOFT(device, block, 128);
                System.arraycopy(block, 0, sound, 2 * i, block.length);
            }
            output.pumpQueuedAudio();
            assertFalse(output.hasPlayingReflection());
            assertEquals(seek ? 48000 / 256 * 256 : 2048, output.getConsumedSamples());
            return sound;
        } finally {
            output.cleanup();
            OpenALNativeDeleteQueue.drainNow();
            SOFTLoopback.alcRenderSamplesSOFT(device, new float[1024], 512);
        }
    }

    @Test
    void mediaClockCountsUnreclaimedBlocksAndResumeDoesNotReplayAnExhaustedQueue() {
        withLoopback(device -> {
            var output = new OpenALSpatialAudio();
            try {
                assertTrue(output.init(1, 0, RATE));
                for (int i = 0; i < 12; i++) assertTrue(output.updateBedBlock(new float[1][256]));
                output.pumpQueuedAudio();
                SOFTLoopback.alcRenderSamplesSOFT(device, new float[2000], 1000);
                assertEquals(1000, output.getConsumedSamples());
                output.setPaused(true);
                SOFTLoopback.alcRenderSamplesSOFT(device, new float[1000], 500);
                assertEquals(1000, output.getConsumedSamples());
                output.setPaused(false);
                SOFTLoopback.alcRenderSamplesSOFT(device, new float[6000], 3000);
                assertEquals(3072, output.getConsumedSamples());
                output.setPaused(true);
                output.setPaused(false);
                SOFTLoopback.alcRenderSamplesSOFT(device, new float[1000], 500);
                assertEquals(3072, output.getConsumedSamples());
                assertEquals(3072, output.flushQueuedAudio());
                assertEquals(3072, output.getConsumedSamples());
            } finally {
                output.cleanup();
                OpenALNativeDeleteQueue.drainNow();
            }
        });
    }

    @Test
    void joinsAtTheFirstAvailableMediaSampleAndKeepsTheMainOutputInPhase() {
        withLoopback(device -> {
            var main = new OpenALSpatialAudio();
            var relay = new OpenALSpatialAudio();
            try {
                assertTrue(main.init(2, 0, RATE));
                assertTrue(relay.init(1, 0, RATE));
                float[][] stereo = new float[2][256];
                float[][] mono = new float[1][256];
                for (int i = 0; i < 12; i++) assertTrue(main.updateBedBlock(stereo));
                main.pumpQueuedAudio();
                SOFTLoopback.alcRenderSamplesSOFT(device, new float[1000 * 2], 1000);

                for (int i = 0; i < 3; i++) assertTrue(main.updateBedBlock(stereo));
                long first = main.submittedMediaEnd();
                assertEquals(15 * 256, first);
                relay.flushQueuedAudio(first);
                for (int i = 0; i < 16; i++) {
                    assertTrue(main.updateBedBlock(stereo));
                    assertTrue(relay.updateBedBlock(mono));
                }
                main.pumpQueuedAudio();
                assertFalse(relay.startSpeakerAt(main.speakerPlaybackSample()));
                assertEquals(16, relay.pendingMediaBlocks());

                int advance = (int) (first + 333 - main.speakerPlaybackSample());
                SOFTLoopback.alcRenderSamplesSOFT(device, new float[advance * 2], advance);
                assertTrue(relay.startSpeakerAt(main.speakerPlaybackSample()));
                assertEquals(main.speakerPlaybackSample(), relay.speakerPlaybackSample());
                SOFTLoopback.alcRenderSamplesSOFT(device, new float[513 * 2], 513);
                relay.pumpQueuedAudio();
                assertEquals(main.speakerPlaybackSample(), relay.speakerPlaybackSample());

                long next = relay.flushQueuedAudio(main.submittedMediaEnd());
                assertTrue(relay.updateBedBlock(mono));
                assertFalse(relay.startSpeakerAt(next + 320));
                assertEquals(0, relay.pendingMediaBlocks());
                assertTrue(relay.updateBedBlock(mono));
                relay.setPaused(true);
                assertFalse(relay.startSpeakerAt(next + 320));
                relay.setPaused(false);
                assertTrue(relay.startSpeakerAt(next + 320));
                assertEquals(next + 320, relay.speakerPlaybackSample());
            } finally {
                relay.cleanup();
                main.cleanup();
                OpenALNativeDeleteQueue.drainNow();
            }
        });
    }

    @Test
    void roomTailIsAudibleAfterTheImpulseAndClearedWhenLastSourceSeeks() {
        withLoopback(device -> {
            assumeTrue(AL.getCapabilities().ALC_EXT_EFX);
            float[] dry = captureRoom(device, false, false);
            float[] wet = captureRoom(device, true, false);
            float[] seek = captureRoom(device, true, true);
            int arrival = peak(dry, IMPULSE - 8, IMPULSE + 160, 1);
            assertEquals(arrival, peak(wet, IMPULSE - 8, IMPULSE + 160, 1));
            int start = IMPULSE + 4800, end = IMPULSE + 7600;
            double tail = energy(wet, start, end);
            assertTrue(tail > 1e-7 && tail > 100 * energy(dry, start, end));
            assertTrue(energy(seek, start, end) < tail * .001);
        });
    }

    @Test
    void movingToTheBackOfTheSameRoomLowersTheDirectSoundMoreThanTheTail() {
        withLoopback(device -> {
            assumeTrue(AL.getCapabilities().ALC_EXT_EFX);
            double referenceTail = 0;
            double referenceDirect = 0;
            for (float distance : new float[] {2, 8, 16}) {
                float gain = AudioPlaybackRange.evaluateSphere(distance, 64, 1, true).gain();
                float send = AudioPlaybackRange.roomSendRatio(distance);
                var dry = captureRoom(device, false, false, gain, send);
                var wet = captureRoom(device, true, false, gain, send);
                double direct = energy(dry, IMPULSE - 8, IMPULSE + 160);
                assertTrue(direct > .001);
                assertEquals(direct, energy(wet, IMPULSE - 8, IMPULSE + 160), direct * .015);
                double tail = energy(wet, IMPULSE + 4800, IMPULSE + 7600);
                assertTrue(tail > 1e-7);
                if (distance == 2) {
                    referenceTail = tail;
                    referenceDirect = direct;
                } else {
                    assertEquals(referenceTail, tail, referenceTail * .06);
                    double expectedDirect = referenceDirect * Math.pow(10 / (8 + distance), 2);
                    assertEquals(expectedDirect, direct, expectedDirect * .015);
                }
                assertTrue(energy(dry, IMPULSE + 4800, IMPULSE + 7600) < tail * .001);
            }
        });
    }

    private static void withLoopback(LongConsumer test) {
        withLoopback(-1, test);
    }

    private static void withLoopback(int sends, LongConsumer test) {
        assumeTrue(ALC10.alcIsExtensionPresent(0, "ALC_SOFT_loopback"));
        long previous = ALC10.alcGetCurrentContext();
        long device = SOFTLoopback.alcLoopbackOpenDeviceSOFT((CharSequence) null);
        assertNotEquals(0, device);
        int[] attributes = { ALC10.ALC_FREQUENCY, RATE,
                SOFTLoopback.ALC_FORMAT_CHANNELS_SOFT, SOFTLoopback.ALC_STEREO_SOFT,
                SOFTLoopback.ALC_FORMAT_TYPE_SOFT, SOFTLoopback.ALC_FLOAT_SOFT, 0, 0, 0 };
        if (sends >= 0 && ALC10.alcIsExtensionPresent(device, "ALC_EXT_EFX")) {
            attributes[6] = EXTEfx.ALC_MAX_AUXILIARY_SENDS;
            attributes[7] = sends;
        }
        long context = ALC10.alcCreateContext(device, attributes);
        try {
            assertTrue(ALC10.alcMakeContextCurrent(context));
            AL.createCapabilities(ALC.createCapabilities(device));
            test.accept(device);
        } finally {
            ALC10.alcMakeContextCurrent(previous);
            if (context != 0) ALC10.alcDestroyContext(context);
            ALC10.alcCloseDevice(device);
            if (previous != 0) AL.createCapabilities(ALC.createCapabilities(ALC10.alcGetContextsDevice(previous)));
        }
    }

    @Test
    void twoSpeakerSignalsShareOneDirectionWithoutLosingTheirOwnDelaySpectrumOrSeekBoundary() {
        withLoopback(device -> {
            var separate = capturePair(device, false, false);
            var shared = capturePair(device, true, false);
            var removed = capturePair(device, true, true);
            for (int start : new int[]{IMPULSE + 400, IMPULSE + 1400}) {
                assertTrue(energy(separate, start, start + 200) > .00015);
                double error = 0;
                for (int i = 2 * start; i < 2 * (start + 200); i++) error += Math.pow(shared[i] - separate[i], 2);
                assertTrue(error < energy(separate, start, start + 200) * .0005, "湿声路径 " + start);
            }
            assertEquals(energy(shared, IMPULSE + 400, IMPULSE + 600), energy(removed, IMPULSE + 400, IMPULSE + 600), .00001);
            assertTrue(energy(removed, IMPULSE + 1400, IMPULSE + 1600) < .0000001);
        });
    }

    private float[] capturePair(long device, boolean combine, boolean removeSecond) {
        var main = new OpenALSpatialAudio();
        var left = new OpenALSpatialAudio();
        var right = new OpenALSpatialAudio();
        try {
            assertTrue(main.init(2, 0, RATE));
            assumeTrue(main.canMixSpeakerReflections(RATE));
            assertTrue(left.init(1, 0, RATE));
            assertTrue(right.init(1, 0, RATE));
            var wall = new Vec3(4, 0, -2);
            var a = new SpeakerReflection(new Vec3(0, 0, -2), wall, Vec3.ZERO, Direction.WEST, "stone", 440.5 / RATE, .5f, .4f);
            var b = new SpeakerReflection(new Vec3(1, 0, -2), wall, Vec3.ZERO, Direction.WEST, "wood", 920.75 / RATE, .45f, .07f);
            var sendsA = List.of(new SpeakerReflectionSend(a, a, SpeakerReflectionKey.of(a)));
            var sendsB = List.of(new SpeakerReflectionSend(b, combine ? a : b, SpeakerReflectionKey.of(combine ? a : b)));
            for (var output : List.of(left, right)) {
                output.setSpeakerArrivalDirection(new Vec3(0, 0, -3), new float[3]);
                output.setBedGain(0, 0);
                output.setSpeakerReflections(true, List.of(), output == left ? .75f : .55f);
            }
            for (int n = 0; n < 40; n++) {
                float[] l = new float[256], r = new float[256];
                if (n * 256 == IMPULSE) l[0] = .8f;
                if (n * 256 == IMPULSE + 512) r[0] = .9f;
                assertTrue(main.updateBedBlock(new float[2][256]));
                assertTrue(left.updateBedBlock(new float[][]{l}));
                assertTrue(right.updateBedBlock(new float[][]{r}));
            }
            float[] sound = new float[8192 * 2];
            for (int i = 0; i < 8192; i += 256) {
                // 第二只箱子的反射已经排入共享原生缓冲，跳播时同方向的第一只仍应正常。
                if (removeSecond && i == IMPULSE + 768) right.flushQueuedAudio(RATE);
                main.pumpQueuedAudio();
                left.pumpQueuedAudio();
                right.pumpQueuedAudio();
                main.stageSpeakerReflections(left, sendsA);
                // 音频已缓冲；第二只音箱在约 48 ms 后才起音，此时才为其分配反射。
                if (i >= 2048) main.stageSpeakerReflections(right, sendsB);
                main.finishSpeakerReflections();
                if (i == 2048) assertEquals(combine ? 1 : 2, main.playingReflectionDirections());
                float[] block = new float[512];
                SOFTLoopback.alcRenderSamplesSOFT(device, block, 256);
                System.arraycopy(block, 0, sound, 2 * i, block.length);
            }
            main.setPaused(true);
            assertEquals(0, main.playingReflectionDirections());
            return sound;
        } finally {
            main.cleanup();
            left.cleanup();
            right.cleanup();
            OpenALNativeDeleteQueue.drainNow();
            SOFTLoopback.alcRenderSamplesSOFT(device, new float[1024], 512);
        }
    }

    private void checkReflections(long device) {
        float[] dry = capture(device, 0, false);
        int arrival = peak(dry, IMPULSE - 8, IMPULSE + 160, 1);
        assertTrue(dry[2 * arrival + 1] > .05);
        for (double x : new double[] {3.5, -3.5, 7.5}) {
            float[] sound = capture(device, x, false);
            int side = x > 0 ? 1 : 0;
            int delay = (int) Math.round(RATE * (Math.hypot(2 * x, 6) - 6) / 343);
            int bounce = peak(sound, arrival + delay - 64, arrival + delay + 64, side);
            assertEquals(delay, bounce - arrival, 2);
            assertEquals(arrival, peak(sound, IMPULSE - 8, IMPULSE + 160, 1));
            assertTrue(sound[2 * bounce + side] > .035);
            assertTrue(sound[2 * bounce + side] > Math.abs(sound[2 * bounce + 1 - side]) * 1.4);
            System.out.printf("wall %.1f, echo %d samples, left %.4f, right %.4f%n", x, bounce - arrival,
                    sound[2 * bounce], sound[2 * bounce + 1]);
        }
        checkFinalImpulse(device);
        for (float sample : capture(device, 3.5, true)) assertEquals(0, sample, .00001);
    }

    @Test
    void hallTailChangesSidesThroughTheSecondSendAndOneSendDevicesKeepTheLocalRoom() {
        withLoopback(2, device -> {
            assumeTrue(AL.getCapabilities().ALC_EXT_EFX);
            var local = captureRooms(device, true, false, .7f, .45f, 0);
            for (double x : new double[]{-.92, .92}) {
                var out = captureRooms(device, true, false, .7f, .45f, x);
                double left = 0, right = 0;
                for (int i = IMPULSE + 3000; i < 12000; i++) {
                    left += out[2*i] * out[2*i];
                    right += out[2*i+1] * out[2*i+1];
                }
                double lr = 10 * Math.log10(right / left);
                System.out.printf(java.util.Locale.ROOT, "door pan=%.2f late right/left=%.2f dB%n", x, lr);
                assertTrue(x * lr > 2);
                for (int i = 0; i < 2 * (IMPULSE + 512); i++) assertEquals(local[i], out[i], 2e-5);
            }
        });
        withLoopback(1, device -> {
            var local = captureRooms(device, true, false, .7f, 1, 0);
            var both = captureRooms(device, true, false, .7f, 1, .92);
            assertArrayEquals(local, both, .00003f);
            assertTrue(energy(both, IMPULSE + 2500, 11000) > 1e-7);
        });
        withLoopback(0, device -> {
            var dry = captureRooms(device, false, false, .7f, 0, 0);
            var requested = captureRooms(device, true, false, .7f, 1, .92);
            assertArrayEquals(dry, requested, .00003f);
        });
    }

    private float[] captureRoom(long device, boolean reverb, boolean seek) {
        return captureRoom(device, reverb, seek, .7f, 1);
    }

    private float[] captureRoom(long device, boolean reverb, boolean seek, float gain, float send) {
        return captureRooms(device, reverb, seek, gain, send, 0);
    }

    private float[] captureRooms(long device, boolean reverb, boolean seek, float gain, float send, double doorX) {
        var door = new SpeakerReverbBus(1);
        OpenALSpatialAudio main = new OpenALSpatialAudio();
        var bus = new SpeakerReverbBus();
        try {
            assertTrue(main.init(1, 0, RATE));
            main.setSpeakerArrivalDirection(new Vec3(0, 0, -4), new float[3]);
            if (reverb) bus.update(new SpeakerRoomResponse(.9f, .7f, .45f, .023f, .3f));
            if (doorX != 0) {
                door.update(new SpeakerRoomResponse(1.2f, 1, .8f, .037f, .4f));
                door.setPan(new Vec3(doorX, 0, 0));
            }
            main.setSpeakerMix(gain, SpeakerTransmission.CLEAR, bus, send, door, doorX == 0 ? 0 : 1);
            for (int n = 0; n < 48; n++) {
                float[] pcm = new float[256];
                if (n * 256 == IMPULSE) pcm[0] = .8f;
                assertTrue(main.updateBedBlock(new float[][] {pcm}));
            }
            float[] sound = new float[12288 * 2];
            for (int i = 0; i < 12288; i += 256) {
                if (seek && i == IMPULSE + 3072) main.flushQueuedAudio(RATE);
                main.pumpQueuedAudio();
                float[] block = new float[512];
                SOFTLoopback.alcRenderSamplesSOFT(device, block, 256);
                System.arraycopy(block, 0, sound, 2 * i, block.length);
            }
            return sound;
        } finally {
            main.cleanup();
            bus.clear();
            door.clear();
            OpenALNativeDeleteQueue.drainNow();
            SOFTLoopback.alcRenderSamplesSOFT(device, new float[1024], 512);
        }
    }

    private static double energy(float[] sound, int start, int end) {
        double total = 0;
        for (int i = 2 * start; i < 2 * end; i++) total += sound[i] * sound[i];
        return total;
    }

    private void checkFinalImpulse(long device) {
        OpenALSpatialAudio main = new OpenALSpatialAudio();
        try {
            assertTrue(main.init(1, 0, RATE));
            main.updatePositions(new float[][] {{0, 0, 1}}, null, new float[3], new float[]{0, 0, -1});
            main.setBedGain(0, .4f);
            var path = new SpeakerReflection(new Vec3(0, 0, -6), new Vec3(3.5, 0, -3), Vec3.ZERO,
                    Direction.WEST, "block.minecraft.stone", (Math.hypot(7, 6) - 6) / 343, .39f, .31f);
            main.setSpeakerReflections(true, List.of(path), 1);
            for (int n = 0; n < 32; n++) {
                float[] pcm = new float[256];
                if (n == 31) pcm[248] = .8f;
                assertTrue(main.updateBedBlock(new float[][] {pcm}));
            }
            float[] sound = new float[9216 * 2];
            for (int start = 0; start < 9216; start += 256) {
                main.pumpQueuedAudio();
                if (start == 8192) {
                    assertTrue(main.isMediaDrained());
                    assertTrue(main.hasPlayingReflection());
                }
                float[] stereo = new float[512];
                SOFTLoopback.alcRenderSamplesSOFT(device, stereo, 256);
                System.arraycopy(stereo, 0, sound, start * 2, stereo.length);
            }
            main.pumpQueuedAudio();
            int direct = peak(sound, 8180, 8320, 1);
            int echo = peak(sound, direct + 400, direct + 500, 1);
            assertTrue(sound[2 * echo + 1] > .035);
            assertEquals(451, echo - direct, 2);
            assertFalse(main.hasPlayingReflection());
            assertEquals(8192, main.getConsumedSamples());
        } finally {
            main.cleanup();
            OpenALNativeDeleteQueue.drainNow();
            SOFTLoopback.alcRenderSamplesSOFT(device, new float[1024], 512);
        }
    }

    private float[] capture(long device, double x, boolean seek) {
        OpenALSpatialAudio main = new OpenALSpatialAudio();
        try {
            assertTrue(main.init(1, 0, RATE));
            main.updatePositions(new float[][] {{0, 0, 1}}, null, new float[3], new float[]{0, 0, -1});
            main.setBedGain(0, .4f);
            double distance = Math.hypot(2 * x, 6);
            var path = new SpeakerReflection(new Vec3(0, 0, -6), new Vec3(x, 0, -3), Vec3.ZERO,
                    x < 0 ? Direction.EAST : Direction.WEST, "block.minecraft.stone",
                    (distance - 6) / 343, (float) (.60 * 6 / distance), (float) (.48 * 6 / distance));
            main.setSpeakerReflections(x != 0, seek ? List.of(path) : List.of(), 1);
            for (int n = 0; n < 48; n++) {
                float[] pcm = new float[256];
                if (n == IMPULSE / 256) pcm[0] = .8f;
                assertTrue(main.updateBedBlock(new float[][]{pcm}));
            }
            main.pumpQueuedAudio();
            if (seek) {
                assertEquals(1, main.playingReflections().size());
                main.setPaused(true);
                assertTrue(main.playingReflections().isEmpty());
                main.flushQueuedAudio(48000);
                main.setPaused(false);
            }
            float[] sound = new float[8192 * 2];
            for (int start = 0; start < 8192; start += 513) {
                // 在干声已经排队、播放游标处于块中途时接入辅助音源。
                if (!seek && x != 0 && start == 513) main.setSpeakerReflections(true, List.of(path), 1);
                main.pumpQueuedAudio();
                int length = Math.min(513, 8192 - start);
                float[] block = new float[length * 2];
                SOFTLoopback.alcRenderSamplesSOFT(device, block, length);
                System.arraycopy(block, 0, sound, start * 2, block.length);
            }
            return sound;
        } finally {
            main.hardStopOutput();
            main.cleanup();
            OpenALNativeDeleteQueue.drainNow();
            SOFTLoopback.alcRenderSamplesSOFT(device, new float[1024], 512);
        }
    }

    private static int peak(float[] sound, int start, int end, int side) {
        int peak = start;
        for (int i = start + 1; i < end; i++)
            if (Math.abs(sound[2 * i + side]) > Math.abs(sound[2 * peak + side])) peak = i;
        return peak;
    }
}
