package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import com.zhongbai233.net_music_can_play_bili.bili.BiliConfig;
import com.zhongbai233.net_music_can_play_bili.bili.SpeakerAudioRelay;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gizmos.Gizmo;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.LineGizmo;
import net.minecraft.gizmos.PointGizmo;
import net.minecraft.gizmos.SimpleGizmoCollector;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 使用原版门、玻璃、半砖和越界碰撞形状复现真实的左右音箱摆位。 */
class WorldSpeakerAcousticsTest {
    private final BlockPos left = new BlockPos(0, 1, 6);
    private final BlockPos right = new BlockPos(6, 1, 6);
    private final BlockPos door = new BlockPos(0, 1, 3);
    private final Vec3 ear = new Vec3(0.5, 1.5, 0.5);
    private final Map<BlockPos, BlockState> blocks = new HashMap<>();
    private final LevelReader room = mock(LevelReader.class);
    private final LevelChunk chunk = mock(LevelChunk.class);

    @BeforeAll
    static void bootstrap() {
        PlatformBootstrap.init();
    }

    @BeforeEach
    void loadRoom() {
        when(room.getChunk(anyInt(), anyInt(), eq(ChunkStatus.FULL), eq(false))).thenReturn(chunk);
        when(chunk.getBlockState(any(BlockPos.class))).thenAnswer(call ->
                blocks.getOrDefault((BlockPos) call.getArgument(0), Blocks.AIR.defaultBlockState()));
    }

    @Test
    void seatCalibrationUsesThePlaybackShapeAndSkipsMissingChunksWithoutLoadingThem() {
        blocks.put(door, Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.NORTH));
        assertEquals(SpeakerSoundRay.sample(room, ear, left), SpeakerSoundRay.measureSeat(room, ear, left));
        when(room.getChunk(1, 0, ChunkStatus.FULL, false)).thenReturn(null);
        assertNull(SpeakerSoundRay.measureSeat(room, new Vec3(.5, 3, .5), new BlockPos(33, 3, 0)));
        verify(room, never()).getChunk(anyInt(), anyInt(), eq(ChunkStatus.FULL), eq(true));
    }

    @Test
    void partiallyTransmittingObstacleStillHasAnAirPathForSpeech() {
        blocks.put(door, Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.NORTH));
        var direct = SpeakerSoundRay.sample(room, ear, left);
        assertTrue(direct.gain() > .60f && direct.gain() * direct.highGain() < .40f);
        var acoustics = new WorldSpeakerAcoustics(left);
        acoustics.probe(room, ear, 0);
        for (int i = 0; i < 32 && acoustics.diffraction() == null; i++) {
            assertTrue(acoustics.advanceDiffraction(room, ear, i));
        }
        assertNotNull(acoustics.diffraction());
        blocks.clear();
        acoustics.probe(room, ear, 200_000_000L);
        assertNull(acoustics.diffraction());
        assertFalse(acoustics.advanceDiffraction(room, ear, 200_000_001L));
    }

    @Test
    void closingOnlyLeftDoorMufflesOnlyLeftAndOpeningRestoresBothBands() {
        blocks.put(left, Blocks.IRON_BLOCK.defaultBlockState());
        assertEquals(SpeakerTransmission.CLEAR, SpeakerSoundRay.sample(room, ear, left));
        BlockState wood = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.NORTH);
        blocks.put(door, wood);
        SpeakerTransmission closed = SpeakerSoundRay.sample(room, ear, left);
        assertTrue(closed.gain() > 0.5F && closed.gain() < 0.9F);
        assertTrue(closed.highGain() < 0.5F);
        assertEquals(SpeakerTransmission.CLEAR, SpeakerSoundRay.sample(room, ear, right));
        blocks.put(door, wood.setValue(DoorBlock.OPEN, true));
        assertEquals(SpeakerTransmission.CLEAR, SpeakerSoundRay.sample(room, ear, left));
    }

    @Test
    void differentMaterialsAndAnExtraBlockChangeTransmission() {
        blocks.put(door, Blocks.GLASS.defaultBlockState());
        SpeakerTransmission glass = SpeakerSoundRay.sample(room, ear, left);
        blocks.put(door, Blocks.STONE.defaultBlockState());
        SpeakerTransmission stone = SpeakerSoundRay.sample(room, ear, left);
        assertTrue(glass.gain() < 1 && glass.gain() > stone.gain());
        blocks.put(door.south(), Blocks.STONE.defaultBlockState());
        SpeakerTransmission doubleStone = SpeakerSoundRay.sample(room, ear, left);
        assertTrue(doubleStone.gain() > 0 && doubleStone.gain() < stone.gain());
        assertTrue(doubleStone.highGain() < stone.highGain());
    }

    @Test
    void raysUseTheFilledHalfOfSlabsAndTheExtraHeightOfFences() {
        Vec3 above = ear.add(0, 0.45, 0);
        BlockState slab = Blocks.STONE_SLAB.defaultBlockState();
        blocks.put(door, slab.setValue(SlabBlock.TYPE, SlabType.BOTTOM));
        assertEquals(SpeakerTransmission.CLEAR, SpeakerSoundRay.sample(room, above, left));
        blocks.put(door, slab.setValue(SlabBlock.TYPE, SlabType.TOP));
        assertTrue(SpeakerSoundRay.sample(room, above, left).gain() < 0.5F);
        blocks.clear();
        blocks.put(door.below(), Blocks.OAK_FENCE.defaultBlockState());
        assertTrue(SpeakerSoundRay.sample(room, ear.add(0, -0.25, 0), left).gain() < 1);
    }

    @Test
    void stationaryListenerHearsDoorChangesSmoothlyAndResetRemovesStaleState() {
        WorldSpeakerAcoustics acoustics = new WorldSpeakerAcoustics(left);
        blocks.put(door, Blocks.STONE.defaultBlockState());
        assertTrue(acoustics.probe(room, ear, 0));
        assertEquals(SpeakerTransmission.CLEAR, acoustics.current(0));
        float halfway = acoustics.current(80_000_000L).gain();
        float closed = acoustics.current(160_000_000L).gain();
        assertTrue(closed < halfway && halfway < 1);
        blocks.clear();
        assertFalse(acoustics.probe(room, ear, 190_000_000L));
        assertTrue(acoustics.probe(room, ear, 200_000_000L));
        assertEquals(closed, acoustics.current(200_000_000L).gain());
        assertEquals(SpeakerTransmission.CLEAR, acoustics.current(360_000_000L));
        acoustics.reset();
        assertTrue(acoustics.probe(room, ear, 360_000_001L));
    }

    @Test
    void distantBroadcastSamplesBothLoadedEndsWithoutReadingTheGap() {
        ClientLevel level = mock(ClientLevel.class);
        when(level.getChunk(anyInt(), anyInt(), eq(ChunkStatus.FULL), eq(false))).thenAnswer(call -> {
            int z = call.getArgument(1);
            return z == 0 || z == 64 ? chunk : null;
        });
        when(chunk.getBlockState(any(BlockPos.class))).thenAnswer(call -> {
            BlockPos pos = call.getArgument(0);
            assertTrue(pos.getZ() >> 4 == 0 || pos.getZ() >> 4 == 64, "访问了未加载区块");
            return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        });
        BlockPos far = new BlockPos(0, 1, 1032);
        blocks.put(far.north(), Blocks.STONE.defaultBlockState());
        assertTrue(SpeakerSoundRay.sample(level, ear, far).gain() < 0.5F);
    }

    @Test
    void onlyAudiblePhysicalRelaysProbeTheWorld() {
        float[] listener = {0.5F, 1.5F, 0.5F};
        SpeakerAudioRelay relay = new SpeakerAudioRelay();
        relay.setChannelIndex(0);
        relay.setHandlerStarted(true);
        relay.setSpeakerPos(new float[] {0.5F, 1.5F, 6.5F});
        assertFalse(relay.probeAcoustics(room, ear, listener, 0));
        relay.setPhysicalSpeaker(left);
        assertTrue(relay.probeAcoustics(room, ear, listener, 0));
        relay.tick(listener, true);
        assertFalse(relay.probeAcoustics(room, ear, listener, 200_000_000L));
        relay.tick(listener, false);
        relay.setAreaGain(0);
        assertFalse(relay.probeAcoustics(room, ear, listener, 200_000_000L));
    }

    @Test
    void fourProbesPerTickReachAllTwelveSpeakersWithoutStarvation() {
        boolean previous = BiliConfig.speakerOcclusionEnabled;
        List<BlockPos> positions = new ArrayList<>();
        List<BlockPos> sampled = new ArrayList<>();
        ClientLevel level = mock(ClientLevel.class);
        try {
            BiliConfig.speakerOcclusionEnabled = true;
            ClientAudioOutputRegistry.updateListenerPosition(new float[] {0.5F, 1.5F, 0.5F});
            for (int i = 0; i < 12; i++) {
                BlockPos pos = left.east(i);
                positions.add(pos);
                SpeakerAudioRelay relay = mock(SpeakerAudioRelay.class);
                when(relay.probeAcoustics(any(), any(), any(), anyLong())).thenAnswer(call -> sampled.add(pos));
                ClientAudioOutputRegistry.registerRelay(pos, door, relay);
            }
            for (int tick = 1; tick <= 3; tick++) {
                ClientAudioOutputRegistry.tickSpeakerAcoustics(level, ear, tick * 50_000_000L);
                assertEquals(tick * 4, sampled.size());
            }
            assertEquals(new HashSet<>(positions), new HashSet<>(sampled));
        } finally {
            positions.forEach(ClientAudioOutputRegistry::clearMachineOverrideForSpeaker);
            BiliConfig.speakerOcclusionEnabled = previous;
        }
    }

    @Test
    void debugUsesTheSameTraversalAndMarksOnlyTheSolidPartOfTheDoor() {
        BlockState wood = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.NORTH);
        blocks.put(door, wood);
        SpeakerTransmission expected = SpeakerSoundRay.sample(room, ear, left);
        int reads = mockingDetails(chunk).getInvocations().size();
        clearInvocations(chunk);
        SpeakerRayCapture capture = new SpeakerRayCapture();
        assertEquals(expected, SpeakerSoundRay.sample(room, ear, left, capture));
        assertEquals(reads, mockingDetails(chunk).getInvocations().size());
        assertEquals(9, capture.segments().size());
        var center = capture.segments().stream().filter(line -> line.start().x == ear.x).toList();
        assertEquals(3, center.size());
        assertEquals(ear, center.getFirst().start());
        assertEquals(left.getCenter(), center.getLast().end());
        var panel = wood.getCollisionShape(room, door).bounds().move(door);
        assertEquals(panel.minZ, center.get(1).start().z, 1e-8);
        assertEquals(panel.maxZ, center.get(1).end().z, 1e-8);
        assertEquals(List.of(false, true, false), center.stream().map(SpeakerRaySegment::insideMaterial).toList());

        blocks.put(door, wood.setValue(DoorBlock.OPEN, true));
        capture = new SpeakerRayCapture();
        assertEquals(SpeakerTransmission.CLEAR, SpeakerSoundRay.sample(room, ear, left, capture));
        assertEquals(3, capture.segments().size());
        assertTrue(capture.segments().stream().noneMatch(SpeakerRaySegment::insideMaterial));
        blocks.put(door, Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM));
        capture = new SpeakerRayCapture();
        SpeakerSoundRay.sample(room, ear, left, capture);
        assertEquals(1, capture.segments().stream().filter(SpeakerRaySegment::insideMaterial).count());
    }

    @Test
    void debugLeavesSkippedUnloadedAndSaturatedDistancesBlankInBothDirections() {
        BlockPos distant = new BlockPos(0, 1, 1032);
        SpeakerRayCapture capture = new SpeakerRayCapture();
        SpeakerSoundRay.sample(room, ear, distant, capture);
        var center = capture.segments().stream().filter(s -> s.start().x == ear.x).toList();
        assertEquals(2, center.size());
        assertEquals(ear.z + 48, center.getFirst().end().z, 1e-8);
        assertEquals(distant.getCenter().z - 48, center.getLast().start().z, 1e-8);

        when(room.getChunk(anyInt(), anyInt(), eq(ChunkStatus.FULL), eq(false))).thenAnswer(call ->
                (int) call.getArgument(1) == 0 || (int) call.getArgument(1) == 64 ? chunk : null);
        capture = new SpeakerRayCapture();
        SpeakerSoundRay.sample(room, ear, distant, capture);
        center = capture.segments().stream().filter(s -> s.start().x == ear.x).toList();
        assertEquals(2, center.size());
        assertEquals(16, center.getFirst().end().z, 1e-8);
        assertEquals(1024, center.getLast().start().z, 1e-8);

        for (int i = 1; i <= 6; i++) blocks.put(distant.north(i), Blocks.STONE.defaultBlockState());
        capture = new SpeakerRayCapture();
        SpeakerSoundRay.sample(room, ear, distant, capture);
        var reverseHit = capture.segments().stream().filter(s -> s.start().x == ear.x && s.insideMaterial()).findFirst().orElseThrow();
        assertEquals(distant.getZ() - 3, reverseHit.start().z, 1e-8);
        assertEquals(distant.getZ(), reverseHit.end().z, 1e-8);

        blocks.clear();
        for (int i = 1; i <= 5; i++) blocks.put(new BlockPos(0, 1, i), Blocks.STONE.defaultBlockState());
        capture = new SpeakerRayCapture();
        SpeakerSoundRay.sample(room, ear, left, capture);
        assertTrue(capture.segments().stream().allMatch(s -> s.end().z <= 4.000001));
        var last = capture.segments().stream().filter(s -> s.start().x == ear.x).toList().getLast();
        assertTrue(last.insideMaterial());
        assertEquals(4, last.end().z, 1e-8);
    }

    @Test
    void freezePreservesWorldGeometryWhileAudioUpdatesAndUnloadingExitsDebug() {
        boolean acousticsEnabled = BiliConfig.speakerOcclusionEnabled;
        try {
            BiliConfig.speakerOcclusionEnabled = true;
            SpeakerRayDebug.setEnabled(false);
            WorldSpeakerAcoustics acoustics = new WorldSpeakerAcoustics(left);
            blocks.put(door, Blocks.STONE.defaultBlockState());
            acoustics.probe(room, ear, 0);
            assertTrue(drawnRays().isEmpty());
            SpeakerRayDebug.setEnabled(true);
            assertFalse(SpeakerRayDebug.freeze());
            acoustics.probe(room, ear, 200_000_000L);
            var closed = drawnRays();
            assertEquals(9, closed.stream().filter(LineGizmo.class::isInstance).count());
            assertEquals(6, closed.stream().filter(PointGizmo.class::isInstance).count());
            assertTrue(SpeakerRayDebug.freeze());
            blocks.clear();
            acoustics.probe(room, ear.add(0, 0.15, 0), 400_000_000L);
            assertEquals(SpeakerTransmission.CLEAR, acoustics.current(600_000_000L));
            assertEquals(closed, drawnRays());
            var sideView = drawnRays(ear.add(0, 0, 4));
            assertTrue(sideView.stream().anyMatch(gizmo -> gizmo instanceof PointGizmo point
                    && point.pos().equals(ear) && point.color() == 0xFFFFFFFF));
            assertEquals(1, sideView.stream().filter(TextGizmo.class::isInstance).count());
            SpeakerRayDebug.setEnabled(true);
            assertTrue(drawnRays().isEmpty());
            acoustics.probe(room, ear, 600_000_000L);
            assertEquals(3, drawnRays().size());
            SpeakerRayDebug.onLevelUnload(new LevelEvent.Unload(mock(ClientLevel.class)));
            assertFalse(SpeakerRayDebug.isEnabled());
            assertTrue(drawnRays().isEmpty());
        } finally {
            SpeakerRayDebug.setEnabled(false);
            BiliConfig.speakerOcclusionEnabled = acousticsEnabled;
        }
    }

    @Test
    void verticalReflectionMarkersLieFlatAndFrozenLabelsFaceIntoTheRoom() {
        boolean acoustics = BiliConfig.speakerOcclusionEnabled, enabled = BiliConfig.speakerReflectionsEnabled;
        try {
            BiliConfig.speakerOcclusionEnabled = BiliConfig.speakerReflectionsEnabled = true;
            for (Direction normal : List.of(Direction.UP, Direction.DOWN)) {
                SpeakerRayDebug.setEnabled(false);
                SpeakerRayDebug.setEnabled(true);
                double y = normal == Direction.UP ? 0 : 3;
                Vec3 p = new Vec3(.5, y, 3.5);
                SpeakerRayDebug.publishReflections(left, List.of(new SpeakerReflection(Vec3.atCenterOf(left), p,
                        ear, normal, "block.minecraft.stone", .001, .25f, .2f)));
                var outline = drawnRays().stream().filter(LineGizmo.class::isInstance).map(LineGizmo.class::cast)
                        .filter(line -> line.start().y == y && line.end().y == y).toList();
                assertEquals(4, outline.size());
                var corners = outline.stream().map(LineGizmo::start).distinct().toList();
                assertEquals(4, corners.size());
                assertTrue(corners.stream().anyMatch(pos -> pos.x > p.x));
                assertTrue(corners.stream().anyMatch(pos -> pos.z > p.z));
                assertTrue(SpeakerRayDebug.freeze());
                var label = drawnRays(ear).stream().filter(TextGizmo.class::isInstance)
                        .map(TextGizmo.class::cast).findFirst().orElseThrow();
                assertTrue((label.pos().y - y) * normal.getStepY() > 0);
            }
        } finally {
            SpeakerRayDebug.setEnabled(false);
            BiliConfig.speakerOcclusionEnabled = acoustics;
            BiliConfig.speakerReflectionsEnabled = enabled;
        }
    }

    @Test
    void aFrozenCornerShowsThreeSegmentsTwoMarkersAndASeparateLabelOnTheSharedWall() {
        boolean acoustics = BiliConfig.speakerOcclusionEnabled, enabled = BiliConfig.speakerReflectionsEnabled;
        try {
            BiliConfig.speakerOcclusionEnabled = BiliConfig.speakerReflectionsEnabled = true;
            SpeakerRayDebug.setEnabled(true);
            Vec3 source = Vec3.atCenterOf(left), a = new Vec3(-3, 1.5, 2), b = new Vec3(-1.5, 1.5, -2);
            var first = new SpeakerReflectionContact(a, Direction.EAST, "stone", .6f, .48f);
            var single = new SpeakerReflection(source, b, ear, Direction.SOUTH, "stone", .01, .2f, .16f);
            var corner = new SpeakerReflection(source, b, ear, Direction.SOUTH, "stone", .02, .1f, .06f, first);
            SpeakerRayDebug.publishReflections(left, List.of(single, corner));
            var pink = drawnRays().stream().filter(LineGizmo.class::isInstance).map(LineGizmo.class::cast)
                    .filter(line -> line.color() == 0xFFFF73AD).toList();
            assertEquals(11, pink.size());
            for (var segment : List.of(List.of(source, a), List.of(a, b), List.of(b, ear))) {
                assertTrue(pink.stream().anyMatch(line -> line.start().equals(segment.getFirst())
                        && line.end().equals(segment.getLast())));
            }
            assertTrue(SpeakerRayDebug.freeze());
            var labels = drawnRays().stream().filter(TextGizmo.class::isInstance).map(TextGizmo.class::cast).toList();
            assertEquals(2, labels.size());
            var secondLabel = labels.stream().filter(label -> label.style().color() == 0xFFFF73AD).findFirst().orElseThrow();
            assertTrue(labels.stream().anyMatch(label -> label.pos().y < secondLabel.pos().y - .5));
        } finally {
            SpeakerRayDebug.setEnabled(false);
            BiliConfig.speakerOcclusionEnabled = acoustics;
            BiliConfig.speakerReflectionsEnabled = enabled;
        }
    }

    /** 通过原版逐帧收集器读取事件实际提交的线和端点。 */
    private List<Gizmo> drawnRays() {
        return drawnRays(ear);
    }

    private static List<Gizmo> drawnRays(Vec3 eye) {
        SimpleGizmoCollector collector = new SimpleGizmoCollector();
        Camera camera = mock(Camera.class);
        when(camera.position()).thenReturn(eye);
        var event = mock(ExtractLevelRenderStateEvent.class);
        when(event.getCamera()).thenReturn(camera);
        try (var scope = Gizmos.withCollector(collector)) {
            SpeakerRayDebug.onExtract(event);
        }
        var submitted = collector.drainGizmos();
        assertTrue(submitted.stream().allMatch(SimpleGizmoCollector.GizmoInstance::isAlwaysOnTop));
        return submitted.stream().map(SimpleGizmoCollector.GizmoInstance::gizmo).toList();
    }
}
