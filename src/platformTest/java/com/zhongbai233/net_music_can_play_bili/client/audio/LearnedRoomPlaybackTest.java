package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.media.audio.LearnedRoomEnvelope;
import com.zhongbai233.net_music_can_play_bili.media.audio.RoomListeningOpenAl;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 使用正式权重、真实方块碰撞和游戏同版的 OpenAL 执行端到端回环。 */
class LearnedRoomPlaybackTest {
    @Test
    void inspectionRecordsTheSameInferenceAndReconstructsEveryOutput() throws Exception {
        PlatformBootstrap.init();
        var model = new LearnedRoomEnvelope();
        var pose = RoomRouteFixture.create(53, true);
        var observation = new RoomLearningObservation(pose.scene().world, pose.source(), pose.ear(),
                RoomProbeSampling.RESERVE_REVERSE);
        var features = RoomProbeFeatures.encode(observation);
        var inspected = model.inspect(features);
        var trace = inspected.trace();
        assertFalse(trace.hallModel());
        assertArrayEquals(model.impulse(features), inspected.impulse());
        assertEquals(72, trace.inputCount());
        assertEquals(48, trace.hiddenCount());
        assertEquals(40, trace.outputCount());
        float firstActivation = trace.activation(0);
        float firstInput = trace.input(0);
        var other = features.clone();
        other[0] += 2;
        model.inspect(other);
        assertEquals(firstActivation, trace.activation(0));
        assertEquals(firstInput, trace.input(0));
        for (int output = 0; output < trace.outputCount(); output++) {
            float expected = trace.bias(output);
            for (int neuron = 0; neuron < trace.hiddenCount(); neuron++) {
                assertTrue(trace.activation(neuron) >= 0);
                expected += trace.contribution(neuron, output);
            }
            assertEquals(trace.output(output), expected, 1e-6f);
        }
    }

    @Test
    void largeEnclosedHallUsesSpecialistOnlyWithClearDirectPath() throws Exception {
        PlatformBootstrap.init();
        var hall = new AcousticMlScene();
        RoomListeningFixtureTest.shell(hall, -20, 20, 64, 84, -24, 24, Blocks.WHITE_WOOL, Blocks.WHITE_WOOL);
        var observation = new RoomLearningObservation(hall.world, new BlockPos(-14, 66, -16),
                new Vec3(5.5, 67.2, 8.3), RoomProbeSampling.RESERVE_REVERSE);
        var features = RoomProbeFeatures.encode(observation);
        var model = new LearnedRoomEnvelope();
        var specialist = model.inspect(features);
        assertTrue(specialist.trace().hallModel());
        assertArrayEquals(model.impulse(features), specialist.impulse());

        var blocked = features.clone();
        blocked[68] = 0;
        assertFalse(model.inspect(blocked).trace().hallModel());

        var small = features.clone();
        var open = features.clone();
        for (int offset = 4; offset < 28; offset += 4) {
            small[offset] = .08f;
            small[offset + 1] = 1;
            open[offset] = .7f;
            open[offset + 1] = .5f;
        }
        assertFalse(model.inspect(small).trace().hallModel());
        assertFalse(model.inspect(open).trace().hallModel());
    }

    @Test
    void renderedEnvelopeReachesTheNativeSpeakerSend() throws Exception {
        PlatformBootstrap.init();
        var model = new LearnedRoomEnvelope();
        var open = RoomRouteFixture.create(53, true);
        var sealed = RoomRouteFixture.create(53, false);
        float[] wetOpen = impulse(model, open);
        float[] wetSealed = impulse(model, sealed);
        assertTrue(energy(wetOpen, 0) > energy(wetSealed, 0) * 10);

        int frames = 131_072;
        int trigger = 2_048;
        var dry = RoomListeningOpenAl.capture(open.source().getCenter(), open.ear(), List.of(),
                SpeakerRoomResponse.OPEN, frames, 48_000, trigger);
        var connected = RoomListeningOpenAl.captureLearned(open.source().getCenter(), open.ear(),
                new SpeakerRoomResponse(.45f, .65f, .55f, .06f, .25f), frames, trigger, wetOpen, true);
        var disconnected = RoomListeningOpenAl.captureLearned(sealed.source().getCenter(), sealed.ear(),
                SpeakerRoomResponse.OPEN, frames, trigger, wetSealed, true);
        assertTrue(energy(connected, trigger + 4_800) > 1e-10);
        assertTrue(energy(connected, trigger + 4_800) > 10 * energy(disconnected, trigger + 4_800));
        for (int i = 0; i < 2 * (trigger + 2_640); i++) {
            assertTrue(Math.abs(dry[i] - connected[i]) < .001, "卷积延迟前的直达声发生变化");
        }
    }

    @Test
    void unavailableImpulseRetainsExistingLocalReverb() {
        PlatformBootstrap.init();
        var pose = RoomRouteFixture.create(53, true);
        var room = new SpeakerRoomResponse(.45f, .65f, .55f, .06f, .25f);
        var baseline = RoomListeningOpenAl.capture(pose.source().getCenter(), pose.ear(), List.of(), room, 16_384, 48_000, 2_048);
        var fallback = RoomListeningOpenAl.captureLearned(pose.source().getCenter(), pose.ear(), room, 16_384, 2_048,
                null, false);
        assertTrue(energy(baseline, 2_048 + 4_800) > 1e-10);
        assertArrayEquals(baseline, fallback, 1e-6f);
    }

    private static float[] impulse(LearnedRoomEnvelope model, RoomRouteFixture pose) {
        var observation = new RoomLearningObservation(pose.scene().world, pose.source(), pose.ear(),
                RoomProbeSampling.RESERVE_REVERSE);
        return model.impulse(RoomProbeFeatures.encode(observation));
    }

    private static double energy(float[] stereo, int fromFrame) {
        double total = 0;
        for (int i = 2 * fromFrame; i < stereo.length; i++) total += stereo[i] * (double) stereo[i];
        return total;
    }
}
