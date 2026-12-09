package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.bili.SpeakerAudioRelay;
import com.zhongbai233.net_music_can_play_bili.media.audio.LearnedRoomSend;
import com.zhongbai233.net_music_can_play_bili.media.audio.RoomListeningOpenAl;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 检查 24 路分组、预算外绕行，以及世界变更时淘汰旧的后台结果。 */
class LearnedRoomRoutingTest {
    private static final Vec3 EAR = new Vec3(.5, 66.5, .5);

    @Test
    void routesTwentyFourSpeakersThroughFourSharedTails() {
        PlatformBootstrap.init();
        var scene = RoomListeningFixtureTest.fixedScene(true);
        var relays = new HashMap<BlockPos, SpeakerAudioRelay>();
        var sends = new HashMap<SpeakerAudioRelay, LearnedRoomSend>();
        var speakers = new ArrayList<SpeakerAudioRelay>();
        var prepared = new AtomicInteger();
        var reverb = new LearnedRoomReverb(() -> true, features -> {
            prepared.incrementAndGet();
            var impulse = new float[16_384];
            impulse[14_400] = impulse[14_401] = .35f;
            return CompletableFuture.completedFuture(impulse);
        });
        for (int i = 0; i < 24; i++) {
            var pos = new BlockPos(i % 8 - 4, 66, i / 8 - 4);
            var direct = i < 8 ? new SpeakerTransmission(i == 0 ? 1 : .75f, 1) : new SpeakerTransmission(.10f, .30f);
            double opening = i < 16 ? -4 : i < 20 ? 4 : 8;
            var path = i < 12 ? null : new SpeakerDiffraction(List.of(pos.getCenter(),
                    EAR.add(opening, 0, -.5), EAR), .02, .20f, .10f);
            var speaker = relay(direct, path, 1 - i * .01f, sends);
            speakers.add(speaker);
            relays.put(pos, speaker);
        }
        var listener = new float[]{(float) EAR.x, (float) EAR.y, (float) EAR.z};
        for (int tick = 0; tick < 25; tick++) reverb.tick(scene.world, EAR, listener, tick * 50_000_000L, relays, null);

        assertEquals(24, sends.size());
        assertEquals(4, prepared.get());
        assertEquals(4, sends.values().stream().map(LearnedRoomSend::bus).distinct().count());
        assertSame(sends.get(speakers.get(0)).bus(), sends.get(speakers.get(7)).bus());
        assertEquals(.75f, sends.get(speakers.get(1)).gain(), 1e-6);
        assertNotSame(sends.get(speakers.get(0)).bus(), sends.get(speakers.get(8)).bus());
        assertNotSame(sends.get(speakers.get(12)).bus(), sends.get(speakers.get(16)).bus());
        assertSame(sends.get(speakers.get(16)).bus(), sends.get(speakers.get(20)).bus());
        assertEquals(.32f, sends.get(speakers.get(20)).gain(), 1e-6);

        RoomListeningOpenAl.verifySharedSends(speakers.stream().map(sends::get).toList(), () -> {
            assertEquals(24, reverb.activeSpeakers());
            assertEquals(4, reverb.activeGroups());
        });
        reverb.clear();
        assertTrue(sends.isEmpty());
        assertEquals(0, reverb.activeSpeakers());
    }

    @Test
    void clearLineThroughValidatedDoorwayKeepsItsOwnTail() {
        PlatformBootstrap.init();
        var scene = RoomListeningFixtureTest.fixedScene(true);
        var sends = new HashMap<SpeakerAudioRelay, LearnedRoomSend>();
        var reverb = new LearnedRoomReverb(() -> true, features -> CompletableFuture.completedFuture(new float[2]));
        var near = relay(SpeakerTransmission.CLEAR, null, 1, sends);
        var across = relay(SpeakerTransmission.CLEAR, null, 1, sends);
        var detoured = relay(new SpeakerTransmission(.1f, .3f), null, .8f, sends);
        var nearPos = new BlockPos(1, 66, 0);
        var acrossPos = new BlockPos(6, 66, 0);
        var detourPos = new BlockPos(6, 66, 3);
        var opening = new SpeakerDiffraction(List.of(detourPos.getCenter(), EAR.add(3, 0, 0), EAR), .02, .2f, .1f);
        when(detoured.diffractionPath()).thenReturn(opening);
        var sources = Map.of(nearPos, near, acrossPos, across, detourPos, detoured);
        for (int tick = 0; tick < 12; tick++) reverb.tick(scene.world, EAR, new float[]{0, 66, 0},
                tick * 50_000_000L, sources, opening);
        assertEquals(3, sends.size());
        assertNotSame(sends.get(near).bus(), sends.get(across).bus());
        assertSame(sends.get(detoured).bus(), sends.get(across).bus());
        assertEquals(.2f, sends.get(detoured).gain(), 1e-6);
        reverb.clear();
    }

    @Test
    void rejectsAnInFlightImpulseAfterGeometryChanges() {
        PlatformBootstrap.init();
        var scene = RoomListeningFixtureTest.fixedScene(true);
        var sends = new HashMap<SpeakerAudioRelay, LearnedRoomSend>();
        var requests = new ArrayList<CompletableFuture<float[]>>();
        var reverb = new LearnedRoomReverb(() -> true, features -> {
            var next = new CompletableFuture<float[]>();
            requests.add(next);
            return next;
        });
        var speaker = relay(SpeakerTransmission.CLEAR, null, 1, sends);
        var relays = Map.of(new BlockPos(1, 66, 1), speaker);
        var listener = new float[]{0, 66, 0};
        for (int tick = 0; tick <= 4; tick++) reverb.tick(scene.world, EAR, listener, tick * 50_000_000L, relays, null);
        reverb.invalidate(0, 65, 0, 2, 67, 2);
        requests.getFirst().complete(new float[2]);
        reverb.tick(scene.world, EAR, listener, 250_000_000L, relays, null);
        assertTrue(sends.isEmpty());
        for (int tick = 10; tick <= 14; tick++) reverb.tick(scene.world, EAR, listener, tick * 50_000_000L, relays, null);
        assertEquals(2, requests.size());
        requests.getLast().complete(new float[2]);
        reverb.tick(scene.world, EAR, listener, 750_000_000L, relays, null);
        assertEquals(1, sends.size());
        reverb.clear();
        assertTrue(sends.isEmpty());
    }

    @Test
    void retriesWhenRepresentativeReturnsAfterItsSampleWasDiscarded() {
        PlatformBootstrap.init();
        var scene = RoomListeningFixtureTest.fixedScene(true);
        var sends = new HashMap<SpeakerAudioRelay, LearnedRoomSend>();
        var first = new CompletableFuture<float[]>();
        var count = new AtomicInteger();
        var reverb = new LearnedRoomReverb(() -> true, features -> count.incrementAndGet() == 1
                ? first : CompletableFuture.completedFuture(new float[2]));
        var a = relay(SpeakerTransmission.CLEAR, null, 1, sends);
        var b = relay(SpeakerTransmission.CLEAR, null, .2f, sends);
        var sources = Map.of(new BlockPos(1, 66, 1), a, new BlockPos(2, 66, 1), b);
        var listener = new float[]{0, 66, 0};
        for (int tick = 0; tick <= 4; tick++) reverb.tick(scene.world, EAR, listener, tick * 50_000_000L, sources, null);
        when(b.reflectionPriority(any(float[].class))).thenReturn(2f);
        first.complete(new float[2]);
        reverb.tick(scene.world, EAR, listener, 250_000_000L, sources, null);
        assertTrue(sends.isEmpty());
        when(b.reflectionPriority(any(float[].class))).thenReturn(.2f);
        for (int tick = 10; tick <= 15; tick++) reverb.tick(scene.world, EAR, listener, tick * 50_000_000L, sources, null);
        assertEquals(2, count.get());
        assertEquals(2, sends.size());
        reverb.clear();
    }

    @Test
    void hudCanSampleAStationaryGroupWithoutDroppingTheLiveSend() {
        PlatformBootstrap.init();
        var scene = RoomListeningFixtureTest.fixedScene(true);
        var sends = new HashMap<SpeakerAudioRelay, LearnedRoomSend>();
        var reverb = new LearnedRoomReverb(() -> true, features -> CompletableFuture.completedFuture(new float[]{.1f, .1f}));
        var speaker = relay(SpeakerTransmission.CLEAR, null, 1, sends);
        var sources = Map.of(new BlockPos(1, 66, 1), speaker);
        var listener = new float[]{0, 66, 0};
        for (int tick = 0; tick <= 6; tick++) reverb.tick(scene.world, EAR, listener, tick * 50_000_000L, sources, null);
        var live = sends.get(speaker);
        assertNotNull(live);
        assertSame(LearnedRoomHudSnapshot.EMPTY, reverb.hud());
        reverb.setHudEnabled(true);
        reverb.tick(scene.world, EAR, listener, 500_000_000L, sources, null);
        assertEquals(LearnedRoomHudSnapshot.Phase.SAMPLING, reverb.hud().phase());
        reverb.tick(scene.world, EAR, listener, 550_000_000L, sources, null);
        assertEquals(24, reverb.hud().rays());
        assertEquals(live, sends.get(speaker));
        reverb.setHudEnabled(false);
        assertSame(LearnedRoomHudSnapshot.EMPTY, reverb.hud());
        reverb.clear();
    }

    @Test
    void keepsOldTailDuringFastTravelAndRouteRediscovery() {
        PlatformBootstrap.init();
        var scene = RoomListeningFixtureTest.fixedScene(true);
        var sends = new HashMap<SpeakerAudioRelay, LearnedRoomSend>();
        var requests = new ArrayList<CompletableFuture<float[]>>();
        var reverb = new LearnedRoomReverb(() -> true, features -> {
            var request = new CompletableFuture<float[]>();
            requests.add(request);
            return request;
        });
        var speaker = relay(SpeakerTransmission.CLEAR, null, 1, sends);
        var relays = Map.of(new BlockPos(1, 66, 1), speaker);
        var listener = new float[]{0, 66, 0};
        for (int tick = 0; tick <= 4; tick++) reverb.tick(scene.world, EAR, listener, tick * 50_000_000L, relays, null);
        requests.getFirst().complete(new float[]{.1f, .1f});
        reverb.tick(scene.world, EAR, listener, 250_000_000L, relays, null);
        var old = sends.get(speaker).bus();
        when(speaker.sampledRoomTransmission(any(Vec3.class))).thenReturn(null);
        for (int tick = 6; tick <= 15; tick++) {
            reverb.tick(scene.world, EAR.add((tick - 5) * 1.25, 0, 0), listener, tick * 50_000_000L, relays, null);
            assertSame(old, sends.get(speaker).bus());
        }
        // 新探测期间耳位已经移动超过四格，后台结果仍然能接替旧脉冲。
        assertEquals(2, requests.size());
        requests.getLast().complete(new float[]{.04f, .04f});
        reverb.tick(scene.world, EAR.add(14, 0, 0), listener, 800_000_000L, relays, null);
        var moving = sends.get(speaker).bus();
        assertNotSame(old, moving);

        when(speaker.sampledRoomTransmission(any(Vec3.class))).thenReturn(new SpeakerTransmission(.1f, .3f));
        reverb.invalidate(1, 65, 0, 3, 67, 2);
        for (int tick = 17; tick <= 21; tick++) {
            reverb.tick(scene.world, EAR.add(16, 0, 0), listener, tick * 50_000_000L, relays, null);
            assertSame(moving, sends.get(speaker).bus());
        }
        assertEquals(3, requests.size());
        requests.getLast().complete(new float[]{.02f, .02f});
        reverb.tick(scene.world, EAR.add(16, 0, 0), listener, 1_100_000_000L, relays, null);
        assertNotSame(moving, sends.get(speaker).bus());
        reverb.clear();
        assertTrue(sends.isEmpty());
    }

    private static SpeakerAudioRelay relay(SpeakerTransmission direct, SpeakerDiffraction path, float priority,
            Map<SpeakerAudioRelay, LearnedRoomSend> sends) {
        var relay = mock(SpeakerAudioRelay.class);
        when(relay.canProbeLearnedRoom(any(float[].class))).thenReturn(true);
        when(relay.sampledRoomTransmission(any(Vec3.class))).thenReturn(direct);
        when(relay.diffractionPath()).thenReturn(path);
        when(relay.reflectionPriority(any(float[].class))).thenReturn(priority);
        doAnswer(call -> {
            LearnedRoomSend send = call.getArgument(0);
            if (send == null) sends.remove(relay);
            else sends.put(relay, send);
            return null;
        }).when(relay).setLearnedRoomSend(nullable(LearnedRoomSend.class));
        return relay;
    }
}
