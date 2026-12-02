package com.zhongbai233.net_music_can_play_bili.bili;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Logical speaker layout and stereo or multichannel mixing assignments. */
class SpeakerChannelLayoutTest {
    @Test
    void mapsFivePointOneBedIntoJocOrderWithoutLfe() {
        assertArrayEquals(new int[] { 0, 2, 1, 4, 5 }, DolbySpatialLayout.channelMapForJoc(6, 5));
        assertArrayEquals(new int[] { 0, 2, 1, 6, 7, 4, 5 }, DolbySpatialLayout.channelMapForJoc(8, 7));
    }

    @Test
    void preservesKnownBedLayoutAndObjectStatistics() {
        float[][] positions = DolbySpatialLayout.computeBedPositions(6, 1.5f);
        assertArrayEquals(new float[] { 0.0f, 0.0f, 0.0f }, positions[3], 0.00001f);
        assertEquals(1.5f, positions[2][2], 0.00001f);
        assertArrayEquals(new String[] { "FL", "FR", "FC", "LFE", "SL", "SR" },
                DolbySpatialLayout.bedChannelNames(6));
        assertEquals(2, DolbySpatialLayout.centerChannelIndex(6));

        float[][] objects = { { 1.0f, -1.0f }, { 0.0f, 0.0f }, { 0.25f, 0.25f } };
        float[] rms = DolbySpatialLayout.rmsByObject(objects, 3);
        float[] peaks = DolbySpatialLayout.peakByObject(objects, 3);
        assertArrayEquals(new float[] { 1.0f, 0.0f, 0.25f }, rms, 0.00001f);
        assertArrayEquals(new float[] { 1.0f, 0.0f, 0.25f }, peaks, 0.00001f);
        assertEquals(2, DolbySpatialLayout.countActiveObjects(rms));
        assertEquals(1.0f, DolbySpatialLayout.max(peaks));
    }

    @Test
    void mapsEveryLogicalSpeakerPositionToStereo() {
        float[][] stereo = { { 0.25f, 0.50f }, { -0.25f, -0.50f } };

        assertArrayEquals(stereo[0], SpeakerChannelMixer.baseMix(stereo, 0));
        assertArrayEquals(stereo[1], SpeakerChannelMixer.baseMix(stereo, 1));
        assertArrayEquals(stereo[0], SpeakerChannelMixer.baseMix(stereo, 8));
        assertArrayEquals(stereo[1], SpeakerChannelMixer.baseMix(stereo, 11));
        assertArrayEquals(new float[] { 0.0f, 0.0f }, SpeakerChannelMixer.baseMix(stereo, 2), 0.00001f);
    }

    @Test
    void mapsLogicalSideAndRearChannelsToFfmpegSevenOneLayout() {
        assertArrayEquals(new int[] { 6 }, SpeakerChannelMixer.sourceChannels(4, 8));
        assertArrayEquals(new int[] { 7 }, SpeakerChannelMixer.sourceChannels(5, 8));
        assertArrayEquals(new int[] { 4 }, SpeakerChannelMixer.sourceChannels(6, 8));
        assertArrayEquals(new int[] { 5 }, SpeakerChannelMixer.sourceChannels(7, 8));
    }

    @Test
    void routesSideRearAndHeightObjectsBySpeakerPosition() {
        var targets = List.of(relay(10, true), relay(5, true), relay(6, true), relay(4, true), relay(7, true));
        float[][] beds = DolbySpatialLayout.computeBedPositions(8, 1.5f);
        float[][] positions = DolbySpatialLayout.computeRelayPositions(beds, 1.5f);
        int[] expectedChannels = {6, 7, 4, 5};
        for (int i = 0; i < expectedChannels.length; i++) {
            float[] source = beds[4 + i];
            int chosen = DolbySpatialLayout.nearestRelayIndex(source, positions, targets);
            assertEquals(expectedChannels[i], targets.get(chosen).getChannelIndex());
        }
        int above = DolbySpatialLayout.nearestRelayIndex(new float[]{-.75f, 1.1f, -.75f}, positions, targets);
        assertEquals(10, targets.get(above).getChannelIndex());
        float[][] fiveOne = DolbySpatialLayout.computeBedPositions(6, 1.5f);
        assertArrayEquals(fiveOne[4], DolbySpatialLayout.computeRelayPositions(fiveOne, 1.5f)[4]);
    }

    @Test
    void onlyLimitsAfterAllContributionsHaveHadAChanceToCancel() {
        float[] first = {.8f, -.8f, .9f};
        float[] second = first.clone();
        float[] add = {.5f, -.5f, .9f};
        float[] subtract = {-.5f, .5f, 0f};
        SpeakerChannelMixer.mixInto(first, add, 1);
        SpeakerChannelMixer.mixInto(first, subtract, 1);
        SpeakerChannelMixer.mixInto(second, subtract, 1);
        SpeakerChannelMixer.mixInto(second, add, 1);
        SpeakerChannelMixer.limitOutput(first);
        SpeakerChannelMixer.limitOutput(second);
        assertArrayEquals(new float[]{.8f, -.8f, 1f}, first, .000001f);
        assertArrayEquals(first, second, .000001f);
    }

    @Test
    void synthesizedSubDoesNotClaimTheFullBandOrFilterTheDiscreteLfe() {
        var sub = silentTestRelay();
        sub.setChannelIndex(3);
        var outputs = List.of(relay(0, true), sub);
        assertFalse(SpeakerChannelMixer.isSourceClaimed(1, 2, outputs));
        assertTrue(SpeakerChannelMixer.isSourceClaimed(3, 6, outputs));
        for (int channels : new int[]{6, 8}) {
            float[] discrete = {.7f, -.8f, .1f};
            sub.feedMixed(discrete, 3, channels);
            assertArrayEquals(new float[]{.7f, -.8f, .1f}, discrete);
        }
    }

    @Test
    void synthesizedSubUsesTheSourceSampleRateAndPreservesHistoryBetweenBlocks() {
        for (int rate : new int[]{44100, 48000, 96000}) {
            for (int hz : new int[]{40, 80, 1000}) {
                var sub = silentTestRelay();
                sub.setChannelIndex(3);
                sub.setSampleRate(rate);
                double inputPower = 0, outputPower = 0;
                for (int start = 0; start < rate; start += 256) {
                    float[] block = new float[Math.min(256, rate - start)];
                    for (int i = 0; i < block.length; i++) {
                        block[i] = (float) (.5 * Math.sin(2 * Math.PI * hz * (start + i) / rate));
                        if (start + i >= rate / 2) inputPower += block[i] * block[i];
                    }
                    sub.feedMixed(block, 3, 2);
                    for (int i = 0; i < block.length; i++) {
                        if (start + i >= rate / 2) outputPower += block[i] * block[i];
                    }
                }
                double expected = -10 * Math.log10(1 + Math.pow(hz / 80.0, 4));
                assertEquals(expected, 10 * Math.log10(outputPower / inputPower), .1, rate + " Hz / " + hz);
            }
        }
    }

    @Test
    void clearsBassHistoryAtSeekStopChannelAndLayoutChanges() {
        var sub = silentTestRelay();
        sub.setChannelIndex(3);
        for (int change = 0; change < 4; change++) {
            float[] previous = new float[1024];
            Arrays.fill(previous, .5f);
            sub.feedMixed(previous, 3, 1);
            assertEquals(.5f, previous[1023], .002f);
            switch (change) {
                case 0 -> sub.flushQueuedAudio(2048);
                case 1 -> sub.hardStopOutput();
                case 2 -> {
                    sub.setChannelIndex(0);
                    sub.setChannelIndex(3);
                }
                default -> sub.feedMixed(new float[1], 3, 6);
            }
            float[] silence = new float[256];
            sub.feedMixed(silence, 3, 2);
            assertArrayEquals(new float[256], silence);
        }
    }

    private static SpeakerAudioRelay silentTestRelay() {
        return new SpeakerAudioRelay() {
            @Override
            public void feedChannel(float[] samples) {
                // 在原生音频设备之前检查送往直达、反射和绕射声源的同一块 PCM。
            }
        };
    }

    @Test
    void oneAutoMixSpeakerDoesNotTakeChannelsClaimedByOtherSpeakers() {
        SpeakerAudioRelay leftMix = relay(0, true);
        SpeakerAudioRelay right = relay(1, false);
        List<SpeakerAudioRelay> relays = List.of(leftMix, right);

        assertTrue(SpeakerChannelMixer.isSourceClaimed(0, 2, relays));
        assertTrue(SpeakerChannelMixer.isSourceClaimed(1, 2, relays));
        assertArrayEquals(new float[] { 0.4f },
                SpeakerChannelMixer.baseMix(new float[][] { { 0.4f }, { 0.7f } }, leftMix.getChannelIndex()));
        assertArrayEquals(new float[] { 0.7f },
                SpeakerChannelMixer.baseMix(new float[][] { { 0.4f }, { 0.7f } }, right.getChannelIndex()));
    }

    @Test
    void topSpeakerParticipatesInClaimPlanningInsteadOfBeingDropped() {
        SpeakerAudioRelay topLeftMix = relay(8, true);
        List<SpeakerAudioRelay> relays = List.of(topLeftMix);

        assertTrue(SpeakerChannelMixer.isSourceClaimed(0, 2, relays));
        assertFalse(SpeakerChannelMixer.isSourceClaimed(1, 2, relays));
        assertArrayEquals(new float[] { 0.6f },
                SpeakerChannelMixer.baseMix(new float[][] { { 0.6f }, { 0.2f } }, 8));
    }

    @Test
    void multipleAutoMixSpeakersKeepIndependentBaseAudio() {
        float[][] stereo = { { 0.35f }, { 0.75f } };
        SpeakerAudioRelay topLeftMix = relay(8, true);
        SpeakerAudioRelay topRightMix = relay(9, true);
        List<SpeakerAudioRelay> relays = List.of(topLeftMix, topRightMix);

        assertTrue(SpeakerChannelMixer.isSourceClaimed(0, 2, relays));
        assertTrue(SpeakerChannelMixer.isSourceClaimed(1, 2, relays));
        assertArrayEquals(new float[] { 0.35f },
                SpeakerChannelMixer.baseMix(stereo, topLeftMix.getChannelIndex()));
        assertArrayEquals(new float[] { 0.75f },
                SpeakerChannelMixer.baseMix(stereo, topRightMix.getChannelIndex()));
    }

    @Test
    void fullMonoIncludesEveryInputWithoutClaimingTheaterChannels() {
        var broadcast = relay(-2, true);
        assertTrue(broadcast.hasOutputIntent());
        var left = relay(0, true);
        var outputs = List.of(broadcast, left);
        assertTrue(SpeakerChannelMixer.isSourceClaimed(0, 2, outputs));
        assertFalse(SpeakerChannelMixer.isSourceClaimed(1, 2, outputs));
        assertEquals(-1, SpeakerChannelMixer.primarySourceChannel(-2, 6));
        assertArrayEquals(new float[] {0.5f, -0.25f},
                SpeakerChannelMixer.baseMix(new float[][] {{1, 0}, {0, -0.5f}}, -2));
        assertArrayEquals(new float[] {0.5f}, SpeakerChannelMixer.baseMix(
                new float[][] {{0}, {1}, {0.5f}, {0.5f}, {0.5f}, {0.5f}}, -2));
        broadcast.setUserVolume(0);
        assertFalse(broadcast.hasOutputIntent());
    }

    private static SpeakerAudioRelay relay(int channelIndex, boolean autoMix) {
        SpeakerAudioRelay relay = new SpeakerAudioRelay();
        relay.setChannelIndex(channelIndex);
        relay.setAutoMixJoc(autoMix);
        return relay;
    }
}
