package com.zhongbai233.net_music_can_play_bili.bili;

import com.zhongbai233.net_music_can_play_bili.media.audio.SpeakerDirectivity;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpeakerBedBalanceTest {
    @Test
    void seatFlightUsesSubBlockPrecisionEvenAtTheWorldBorder() {
        var relay = new SpeakerAudioRelay();
        var speaker = new BlockPos(29_000_000, 72, 28_000_000);
        var ear = speaker.getCenter().add(6.25, 0, 3.125);
        relay.setPhysicalSpeaker(speaker);
        relay.setListenerEar(ear);
        float[] nativePosition = {(float) ear.x, (float) ear.y, (float) ear.z};
        assertEquals(Math.hypot(6.25, 3.125), relay.listenerDistance(nativePosition), 1e-10);
    }

    @Test
    void movingObjectsAndUnclaimedBedsReachOneTargetEvenForDuplicateSpeakerChannels() {
        var left = physical(0, 0);
        var duplicate = physical(0, 2);
        var right = physical(1, 4);
        var bass = physical(3, 6);
        var mono = physical(-2, 8);
        var speakers = List.of(left, duplicate, right, bass, mono);
        speakers.forEach(r -> r.setAutoMixJoc(true));
        assertEquals(List.of(left, duplicate, right), DolbyAudioHandler.autoMixTargets(2, speakers));
        assertEquals(List.of(left, duplicate, right), DolbyAudioHandler.autoMixTargets(8, speakers));
        var targets = DolbyAudioHandler.autoMixTargets(6, speakers);
        assertEquals(List.of(left, duplicate, right), targets);
        var bedPos = DolbySpatialLayout.computeBedPositions(6, 4);
        var relayPos = DolbySpatialLayout.computeRelayPositions(bedPos, 4);
        float[][] beds = {{0}, {0}, {0}, {1}, {.2f}, {0}};
        var objects = new float[][]{{.1f}, {.2f}, {.3f}};
        float[][] mixed = {{0}, {0}, {0}};
        DolbyAudioHandler.routeUnassigned(beds, objects, bedPos, new float[][]{relayPos[0], null, relayPos[1]},
                relayPos, speakers, targets, mixed);
        assertEquals(.2f * .65f + .1f * .85f, mixed[0][0], .00001);
        assertEquals(.2f * .85f, mixed[1][0], .00001);
        assertEquals(.3f * .85f, mixed[2][0], .00001);
        float[][] next = {{0}, {0}, {0}};
        DolbyAudioHandler.routeUnassigned(beds, objects, bedPos, new float[][]{relayPos[1], null, relayPos[0]},
                relayPos, speakers, targets, next);
        assertEquals(.2f * .65f + .3f * .85f, next[0][0], .00001);
        assertEquals(.1f * .85f, next[2][0], .00001);
    }

    @Test
    void bufferedSpeechAndPercussionReceiveImmediateBandSpecificPriorityWithAShortRelease() {
        var speech = new SpeakerSignalLevel();
        var transientSignal = new SpeakerSignalLevel();
        float[] vowel = new float[1536];
        for (int i = 0; i < vowel.length; i++) vowel[i] = .5f * (float) Math.sin(2 * Math.PI * 180 * i / 48000);
        speech.observe(vowel, 48000);
        assertTrue(speech.weight(1, 0) > 5 * speech.weight(0, 1));
        float[] drum = new float[256];
        drum[0] = 1;
        transientSignal.observe(drum, 48000);
        float attack = transientSignal.weight(0, 1);
        assertTrue(attack > .1f && attack > transientSignal.weight(1, 0));
        transientSignal.observe(new float[2400], 48000);
        assertTrue(transientSignal.weight(0, 1) > attack * .7f);
        for (int i = 0; i < 15; i++) transientSignal.observe(new float[2400], 48000);
        assertTrue(transientSignal.weight(0, 1) < attack * .03f);
        transientSignal.reset();
        assertEquals(.0001f, transientSignal.weight(0, 1));
    }

    @Test
    void cinemaArraysShareEachDecodedBedIncludingRearAndHeightFallbacks() {
        int[] channels = {0, 1, 2, 3, 4, 4, 4, 4, 5, 5, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11};
        var speakers = new ArrayList<SpeakerAudioRelay>();
        for (int ch : channels) speakers.add(physical(ch, 0));
        var balance = new SpeakerBedBalance();
        float[] ears = {.5f, .5f, .5f};
        balance.update(speakers, 6, ears);
        for (var speaker : speakers) {
            float expected = speaker.getChannelIndex() < 4 ? 1 : .1f;
            assertEquals(expected, balance.gainFor(speaker), .00001f);
        }
        balance.update(speakers, 8, ears);
        assertEquals(1, balance.gainFor(speakers.get(2)));
        assertEquals(1f / 6, balance.gainFor(speakers.get(4)), .00001f); // SL and front heights
        assertEquals(1f / 4, balance.gainFor(speakers.get(12)), .00001f); // BL and rear heights
    }

    @Test
    void onlyOverlappingPhysicalOutputsShareGainAndKeepTheirRelativeVolume() {
        var nearby = physical(4, 0);
        var duplicate = physical(8, 0);
        var distant = physical(10, 200);
        distant.setMaxDistance(8);
        var broadcast = physical(-2, 0);
        var console = new SpeakerAudioRelay();
        console.setChannelIndex(4);
        console.setSpeakerPos(new float[]{.5f, .5f, .5f});
        var speakers = List.of(nearby, duplicate, distant, broadcast, console);
        var balance = new SpeakerBedBalance();
        float[] ears = {.5f, .5f, .5f};
        duplicate.setUserVolume(.5f);
        balance.update(speakers, 6, ears);
        assertEquals(2f / 3, balance.gainFor(nearby), .00001f);
        assertEquals(balance.gainFor(nearby), balance.gainFor(duplicate));
        assertEquals(1, balance.gainFor(broadcast));
        assertEquals(1, balance.gainFor(console));
        duplicate.setAreaGain(0);
        balance.update(speakers, 6, ears);
        assertEquals(1, balance.gainFor(nearby));
        nearby.setRangeGain(0);
        balance.update(speakers, 6, new float[]{200.5f, .5f, .5f});
        assertEquals(1, balance.gainFor(distant));
    }

    @Test
    void synthesizedCenterAndLowpassUseIndependentBusesAndBedChangesRampBeforeObjectMix() {
        var front = physical(0, 0);
        var height = physical(8, 0);
        var center = physical(2, 0);
        var sub = physical(3, 0);
        var balance = new SpeakerBedBalance();
        balance.update(List.of(front, height, center, sub), 2, new float[]{.5f, .5f, .5f});
        assertEquals(.5f, balance.gainFor(front));
        assertEquals(1, balance.gainFor(center));
        assertEquals(1, balance.gainFor(sub));
        float[][] pcm = {new float[256], new float[256]};
        Arrays.fill(pcm[0], .5f);
        float[] bed = front.mixBed(pcm, .5f);
        assertEquals(.25f, bed[0]);
        SpeakerChannelMixer.mixInto(bed, new float[]{.6f}, 1);
        assertEquals(.85f, bed[0], .00001f);
        bed = front.mixBed(pcm, 1);
        assertTrue(bed[0] > .25f && bed[0] < .26f);
        assertEquals(.5f, bed[255]);
        assertEquals(.5f, pcm[0][0]);
    }

    @Test
    void localPreviewKeepsTheSavedTrimAndDoesNotExtendTheDiscoveryRange() {
        var speaker = physical(0, 0);
        var ears = new float[]{.5f, .5f, .5f};
        var outside = new float[]{90, .5f, .5f};
        float original = speaker.bedAudibility(ears, 0);
        speaker.setCalibrationDb(6);
        assertEquals(original * (float)Math.pow(10, 6 / 20d), speaker.bedAudibility(ears, 0), .00001f);
        assertFalse(speaker.hasGeometricDemand(outside));
        speaker.previewCalibration(0f);
        speaker.setCalibrationDb(-3);
        assertEquals(original, speaker.bedAudibility(ears, 0));
        speaker.previewCalibration(null);
        assertEquals(original * (float)Math.pow(10, -3 / 20d), speaker.bedAudibility(ears, 0), .00001f);
    }

    @Test
    void cinemaCrossoverKeepsTheSumFlatWhileFallbackAndDiscreteLfeKeepTheirOwnPrograms() {
        boolean previous = BiliConfig.speakerBassManagementEnabled;
        BiliConfig.speakerBassManagementEnabled = true;
        try {
            for (int channels : new int[]{2, 6, 8}) {
                var main = captureSpeaker(0);
                var sub = captureSpeaker(3);
                var speakers = List.of(main, sub);
                var mix = new SpeakerBedBalance();
                mix.update(speakers, channels, new float[]{.5f, .5f, .5f});
                assertTrue(mix.manages(main) && mix.manages(sub));
                for (int hz = 40; hz <= 120; hz += 5) {
                    int frames = 48_000;
                    var program = new float[channels][frames];
                    for (int n = 0; n < frames; n++) program[0][n] = (float) (.1 * Math.sin(2 * Math.PI * hz * n / frames));
                    var out = new float[][] {main.mixBed(program, 1), sub.mixBed(program, 1)};
                    mix.feed(speakers, out, channels, frames);
                    double mainPower = 0, subPower = 0, sumPower = 0;
                    for (int n = frames / 2; n < frames; n++) {
                        double hi = out[0][n], lo = out[1][n];
                        mainPower += hi * hi;
                        subPower += lo * lo;
                        sumPower += (hi + lo) * (hi + lo);
                    }
                    double reference = frames / 2 * .1 * .1 / 2;
                    assertEquals(0, 10 * Math.log10(sumPower / reference), .02, channels + " ch / " + hz + " Hz");
                    if (hz == 80) {
                        assertEquals(-6.0206, 10 * Math.log10(mainPower / reference), .01);
                        assertEquals(-6.0206, 10 * Math.log10(subPower / reference), .01);
                    }
                }
                main.flushQueuedAudio(0);
                sub.flushQueuedAudio(0);
                if (channels > 2) {
                    var lfe = new float[channels][1024];
                    Arrays.fill(lfe[3], .17f);
                    var out = new float[][] {main.mixBed(lfe, 1), sub.mixBed(lfe, 1)};
                    mix.feed(speakers, out, channels, 1024);
                    assertArrayEquals(new float[1024], out[0]);
                    assertArrayEquals(lfe[3], out[1]);
                }
                sub.setAreaGain(0);
                mix.update(speakers, channels, new float[]{.5f,.5f,.5f});
                assertFalse(mix.manages(main));
                float[][] full = {new float[2048], new float[2048]};
                Arrays.fill(full[0], .15f);
                mix.feed(speakers, full, channels, 2048);
                assertEquals(.15f, full[0][2047]);
            }
        } finally {
            BiliConfig.speakerBassManagementEnabled = previous;
        }
    }

    @Test
    void twoUnequalMainCopiesRedirectOneBassSignalAndTwoSubsShareIt() {
        boolean previous = BiliConfig.speakerBassManagementEnabled;
        BiliConfig.speakerBassManagementEnabled = true;
        try {
            var a = captureSpeaker(0);
            var b = captureSpeaker(0);
            b.setUserVolume(.5f);
            var c = captureSpeaker(3);
            var d = captureSpeaker(3);
            var outputs = List.of(a, b, c, d);
            var mix = new SpeakerBedBalance();
            mix.update(outputs, 6, new float[]{.5f, .5f, .5f});
            var program = new float[6][8192];
            Arrays.fill(program[0], .3f);
            Arrays.fill(program[3], .1f);
            var out = outputs.stream().map(r -> r.mixBed(program, mix.gainFor(r))).toArray(float[][]::new);
            mix.feed(outputs, out, 6, 8192);
            assertEquals(0, out[0][8191], .00001);
            assertEquals(0, out[1][8191], .00001);
            assertEquals(.20, out[2][8191], .00001);
            assertEquals(.20, out[3][8191], .00001);
            mix.update(List.of(a, b), 6, new float[]{.5f, .5f, .5f});
            var mains = new float[][]{program[0].clone(), program[0].clone()};
            mix.feed(List.of(a, b), mains, 6, 8192);
            assertEquals(.3f, mains[0][8191]);
        } finally {
            BiliConfig.speakerBassManagementEnabled = previous;
        }
    }

    private static SpeakerAudioRelay captureSpeaker(int channel) {
        var relay = new SpeakerAudioRelay() {
            @Override public void feedChannel(float[] pcm) {}
        };
        relay.setPhysicalSpeaker(BlockPos.ZERO);
        relay.setChannelIndex(channel);
        return relay;
    }

    private static SpeakerAudioRelay physical(int channel, int x) {
        var output = new SpeakerAudioRelay();
        output.setChannelIndex(channel);
        output.setPhysicalSpeaker(new BlockPos(x, 0, 0));
        return output;
    }

    @Test
    void endingSeatPreviewRestoresTheLatestSynchronizedAim() {
        var relay = physical(0, 0);
        var endpoint = java.util.UUID.randomUUID();
        int original = SpeakerDirectivity.pack(new Vector3f(0, 0, -1));
        int proposed = SpeakerDirectivity.pack(new Vector3f(1, 0, 0));
        int changed = SpeakerDirectivity.pack(new Vector3f(0, 1, 0));
        relay.setEmissionDirection(endpoint, 1, original);
        relay.previewCalibration(.5f, proposed);
        assertEquals(SpeakerDirectivity.axis(proposed), relay.emissionAxis());
        relay.setEmissionDirection(endpoint, 2, changed);
        assertEquals(SpeakerDirectivity.axis(proposed), relay.emissionAxis());
        relay.previewCalibration(null);
        assertEquals(SpeakerDirectivity.axis(changed), relay.emissionAxis());
        relay.setChannelIndex(3);
        relay.previewCalibration(1f, proposed);
        assertEquals(SpeakerDirectivity.OMNI, relay.emissionPattern());
    }
}
