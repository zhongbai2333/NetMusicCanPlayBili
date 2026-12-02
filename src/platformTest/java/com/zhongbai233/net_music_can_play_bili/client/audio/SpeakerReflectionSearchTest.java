package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import com.zhongbai233.net_music_can_play_bili.bili.SpeakerAudioRelay;
import com.zhongbai233.net_music_can_play_bili.media.audio.SpeakerDirectivity;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SpeakerReflectionSearchTest {
    private final BlockPos speaker = new BlockPos(0, 65, -6);
    private final Vec3 ear = new Vec3(.5, 65.5, .5);
    private final BlockPos contact = new BlockPos(4, 65, -3);
    private final Map<BlockPos, BlockState> blocks = new HashMap<>();
    private final LevelReader room = mock(LevelReader.class);
    private final LevelChunk chunk = mock(LevelChunk.class);

    @BeforeAll
    static void bootstrap() {
        PlatformBootstrap.init();
    }

    @BeforeEach
    void loadChunk() {
        when(room.getChunk(anyInt(), anyInt(), eq(ChunkStatus.FULL), eq(false))).thenReturn(chunk);
        when(chunk.getBlockState(any(BlockPos.class))).thenAnswer(call ->
                blocks.getOrDefault(call.getArgument(0), Blocks.AIR.defaultBlockState()));
    }

    List<SpeakerReflection> paths(Vec3 listener) {
        return paths(listener, true);
    }

    private List<SpeakerReflection> paths(Vec3 listener, boolean corners) {
        return finish(new SpeakerReflectionSearch(room, speaker, listener, corners));
    }

    private List<SpeakerReflection> finish(SpeakerReflectionSearch job) {
        int slices = 0;
        while (!job.advance(19, 1)) assertTrue(++slices < 100);
        return job.result();
    }

    @Test
    void twoPerpendicularWallsReflectInOrderUsingBothActualContactBlocksAndAllThreeLegs() {
        Vec3 rearSeat = ear.add(0, 0, 1);
        for (int z = -7; z <= 4; z++) blocks.put(new BlockPos(-4, 65, z), Blocks.STONE.defaultBlockState());
        for (int x = -4; x <= 1; x++) blocks.put(new BlockPos(x, 65, 4), Blocks.STONE.defaultBlockState());
        var reflections = paths(rearSeat);
        assertEquals(3, reflections.size());
        var offsetSeat = rearSeat.add(.35, 0, .4);
        assertEquals(Set.copyOf(paths(offsetSeat)), Set.copyOf(finish(
                new SpeakerReflectionSearch(room, speaker, offsetSeat, true, reflections))));
        var corner = reflections.stream().filter(p -> p.firstBounce() != null).findFirst().orElseThrow();
        var first = corner.firstBounce();
        assertEquals(Direction.EAST, first.normal());
        assertEquals(-3, first.point().x);
        assertEquals(.5, first.point().z, 1e-10);
        assertEquals(Direction.NORTH, corner.normal());
        assertEquals(4, corner.point().z);
        assertEquals(.5 - 7 * 2.5 / 12, corner.point().x, 1e-10);
        assertEquals((Math.hypot(7, 12) - 7) / 343, corner.delaySeconds(), 1e-10);
        assertEquals(7 / Math.hypot(7, 12) * .6 * .6 * (1 - .08), corner.lowGain(), 1e-6);
        assertEquals(2, paths(rearSeat, false).size());
        var single = reflections.stream().filter(p -> p.firstBounce() == null && p.normal() == Direction.NORTH)
                .findFirst().orElseThrow();
        assertTrue(single.sameWall(corner));
        assertFalse(single.sameRoute(corner));

        BlockPos a = new BlockPos(-4, 65, 0), b = new BlockPos(-1, 65, 4);
        blocks.put(a, Blocks.WHITE_WOOL.defaultBlockState());
        var wool = paths(rearSeat).stream().filter(corner::sameRoute).findFirst().orElseThrow();
        assertEquals("block.minecraft.white_wool", wool.firstBounce().materialKey());
        assertEquals(.06 * Math.sqrt(1 - .58) / (.48 * Math.sqrt(1 - .18)), wool.highGain() / corner.highGain(), 1e-5);
        blocks.put(a, Blocks.STONE.defaultBlockState());
        blocks.put(new BlockPos(-2, 65, 2), Blocks.GLASS.defaultBlockState());
        var obstructed = paths(rearSeat).stream().filter(corner::sameRoute).findFirst().orElseThrow();
        assertTrue(obstructed.lowGain() < corner.lowGain());
        assertTrue(obstructed.highGain() / corner.highGain() < obstructed.lowGain() / corner.lowGain());
        assertEquals(obstructed, finish(new SpeakerReflectionSearch(room, speaker, rearSeat, true, reflections))
                .stream().filter(corner::sameRoute).findFirst().orElseThrow());
        blocks.remove(new BlockPos(-2, 65, 2));
        for (var hit : List.of(a, b)) {
            blocks.remove(hit);
            assertEquals(paths(rearSeat, false), paths(rearSeat));
            assertEquals(2, paths(rearSeat).size());
            assertEquals(Set.copyOf(paths(rearSeat)), Set.copyOf(finish(
                    new SpeakerReflectionSearch(room, speaker, rearSeat, true, reflections))));
            blocks.put(hit, Blocks.STONE.defaultBlockState());
        }
        assertTrue(paths(Vec3.atCenterOf(speaker)).stream().noneMatch(p -> p.firstBounce() != null));
    }

    @Test
    void reprojectedContactCrossesMaterialSeamsAndRejectsHolesBackfacesAndUnloadedChunks() {
        blocks.put(contact, Blocks.STONE.defaultBlockState());
        BlockPos next = contact.south();
        blocks.put(next, Blocks.WHITE_WOOL.defaultBlockState());
        var prior = paths(ear);
        var moved = ear.add(0, 0, 1.5);
        var fresh = paths(moved);
        assertEquals(1, fresh.size());
        assertEquals("block.minecraft.white_wool", fresh.getFirst().materialKey());
        assertEquals(fresh, finish(new SpeakerReflectionSearch(room, speaker, moved, true, prior)));
        blocks.remove(next);
        assertTrue(finish(new SpeakerReflectionSearch(room, speaker, moved, true, prior)).isEmpty());
        blocks.put(next, Blocks.WHITE_WOOL.defaultBlockState());
        assertTrue(finish(new SpeakerReflectionSearch(room, speaker, ear.add(5, 0, 0), true, prior)).isEmpty());
        var job = new SpeakerReflectionSearch(room, speaker, moved, true, prior);
        assertFalse(job.advance(128, 1));
        when(room.getChunk(0, -1, ChunkStatus.FULL, false)).thenReturn(null);
        assertTrue(job.advance(128, 11));
        assertTrue(job.result().isEmpty());
        verify(room, never()).getChunk(anyInt(), anyInt(), any(), eq(true));
    }

    @Test
    void aShortWalkFindsANewWallEvenWhenTheOriginalSurfaceRemainsValid() {
        blocks.put(contact, Blocks.STONE.defaultBlockState());
        var relay = spy(new SpeakerAudioRelay());
        doReturn(true).when(relay).isStarted();
        doReturn(true).when(relay).canProbeAcoustics(any());
        doReturn(1F).when(relay).reflectionPriority(any());
        doReturn(SpeakerDirectivity.OMNI).when(relay).emissionPattern();
        var scheduler = new SpeakerReflectionScheduler();
        var relays = Map.of(speaker, relay);
        float[] pos = {(float) ear.x, (float) ear.y, (float) ear.z};
        for (int i = 0; i < 20; i++) scheduler.tick(room, ear, pos, 50_000_000L * i, relays);
        assertEquals(1, relay.speakerReflections().size());
        blocks.put(contact.west(7), Blocks.STONE.defaultBlockState());
        Vec3 moved = ear.add(0, 0, .3);
        pos[2] = (float) moved.z;
        for (int i = 20; i < 140; i++) scheduler.tick(room, moved, pos, 50_000_000L * i, relays);
        assertEquals(Set.of(Direction.WEST, Direction.EAST),
                relay.speakerReflections().stream().map(SpeakerReflection::normal).collect(Collectors.toSet()));
    }

    @Test
    void comparesRealMaterialDistanceDirectionAndHoleAtTheSpecularPoint() {
        for (int z = -3; z <= 3; z++) blocks.put(contact.offset(0, 0, z), Blocks.STONE.defaultBlockState());
        var stone = paths(ear).getFirst();
        assertEquals(new Vec3(4, 65.5, -2.5), stone.point());
        assertEquals(Direction.WEST, stone.normal());
        assertEquals(9.386, stone.delaySeconds() * 1000, .003);
        blocks.put(contact, Blocks.WHITE_WOOL.defaultBlockState());
        var wool = paths(ear).getFirst();
        assertEquals(stone.delaySeconds(), wool.delaySeconds());
        assertEquals(.22 * Math.sqrt(1 - .20) / (.60 * Math.sqrt(1 - .08)), wool.lowGain() / stone.lowGain(), .001);
        assertEquals(.06 * Math.sqrt(1 - .58) / (.48 * Math.sqrt(1 - .18)), wool.highGain() / stone.highGain(), .001);
        assertEquals(.13 * Math.sqrt(1 - .38) / (.55 * Math.sqrt(1 - .13)), wool.midGain() / stone.midGain(), .001);
        blocks.put(contact, Blocks.COBBLESTONE.defaultBlockState());
        var rough = paths(ear).getFirst();
        assertEquals(stone.delaySeconds(), rough.delaySeconds());
        assertTrue(rough.highGain() < stone.highGain() && rough.midGain() < stone.midGain());
        blocks.remove(contact);
        assertTrue(paths(ear).isEmpty());
        blocks.put(contact.east(4), Blocks.STONE.defaultBlockState());
        assertEquals(29.609, paths(ear).getFirst().delaySeconds() * 1000, .004);
        blocks.put(contact.west(8), Blocks.STONE.defaultBlockState());
        assertEquals(Direction.EAST, paths(ear).getFirst().normal());
        assertEquals(2, paths(ear).size());
    }

    @Test
    void usesExteriorCollisionFacesAndKeepsOnlyTheAppropriateSlabHalf() {
        blocks.put(contact, Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM));
        assertTrue(paths(ear).isEmpty());
        assertEquals(1, paths(ear.add(0, -.2, 0)).size());
        blocks.put(contact, Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP));
        blocks.put(contact.east(), Blocks.STONE.defaultBlockState());
        var paths = paths(ear);
        assertEquals(1, paths.size());
        assertEquals(4, paths.getFirst().point().x);
        blocks.put(contact, Blocks.GLASS_PANE.defaultBlockState());
        blocks.remove(contact.east());
        var glass = paths(ear).getFirst();
        assertEquals(4.4375, glass.point().x);
        assertEquals("block.minecraft.glass_pane", glass.materialKey());
        blocks.put(contact, Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST));
        var closed = paths(ear).getFirst();
        blocks.put(contact, blocks.get(contact).setValue(DoorBlock.OPEN, true));
        assertTrue(paths(ear).isEmpty());
        assertTrue(closed.point().x >= 4 && closed.point().x < 5);
    }

    @Test
    void groundAndCeilingUseIndependentSpecularPointsAndLeaveRoomForBothSides() {
        Vec3 standing = ear.add(0, 1.12, 0);
        for (int z = -7; z <= 1; z++) {
            blocks.put(new BlockPos(0, 64, z), Blocks.STONE.defaultBlockState());
            blocks.put(new BlockPos(0, 68, z), Blocks.STONE.defaultBlockState());
        }
        blocks.put(contact.above(), Blocks.STONE.defaultBlockState());
        blocks.put(contact.above().west(8), Blocks.STONE.defaultBlockState());
        var roomPaths = paths(standing);
        assertEquals(4, roomPaths.size());
        assertTrue(roomPaths.stream().anyMatch(path -> path.normal() == Direction.WEST));
        assertTrue(roomPaths.stream().anyMatch(path -> path.normal() == Direction.EAST));
        var floor = roomPaths.stream().filter(path -> path.normal() == Direction.UP).findFirst().orElseThrow();
        var roof = roomPaths.stream().filter(path -> path.normal() == Direction.DOWN).findFirst().orElseThrow();
        assertEquals(65, floor.point().y);
        assertEquals(.5 - 6 * 1.62 / 2.12, floor.point().z, 1e-8);
        assertEquals(.75768, floor.delaySeconds() * 1000, .0001);
        assertEquals(68, roof.point().y);
        assertEquals(.5 - 6 * 1.38 / 3.88, roof.point().z, 1e-8);
        blocks.put(BlockPos.containing(roof.point()), Blocks.WHITE_WOOL.defaultBlockState());
        var wool = paths(standing).stream().filter(roof::sameWall).findFirst().orElseThrow();
        assertEquals(roof.delaySeconds(), wool.delaySeconds());
        assertEquals(.06 * Math.sqrt(1 - .58) / (.48 * Math.sqrt(1 - .18)), wool.highGain() / roof.highGain(), .0001);
        blocks.remove(BlockPos.containing(floor.point()).below());
        var hole = paths(standing);
        assertFalse(hole.stream().anyMatch(path -> path.normal() == Direction.UP));
        assertTrue(hole.contains(wool));
    }

    @Test
    void onlyExposedCarpetSlabAndOverhangingFenceFacesReflect() {
        BlockPos below = new BlockPos(0, 64, -3);
        blocks.put(below, Blocks.STONE.defaultBlockState());
        blocks.put(below.above(), Blocks.WHITE_CARPET.defaultBlockState());
        var carpet = paths(ear);
        assertEquals(1, carpet.size());
        assertEquals(65.0625, carpet.getFirst().point().y);
        assertEquals("block.minecraft.white_carpet", carpet.getFirst().materialKey());
        blocks.clear();
        blocks.put(below, Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM));
        blocks.put(below.above(3), Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP));
        var slabs = paths(ear);
        assertEquals(2, slabs.size());
        assertTrue(slabs.stream().anyMatch(path -> path.normal() == Direction.UP && path.point().y == 64.5));
        assertTrue(slabs.stream().anyMatch(path -> path.normal() == Direction.DOWN && path.point().y == 67.5));
        blocks.clear();
        blocks.put(below.below(), Blocks.OAK_FENCE.defaultBlockState());
        assertEquals(64.5, paths(ear).getFirst().point().y);
    }

    @Test
    void onlyTransmissionOnTheBrokenPathChangesItsGainAndUnknownSegmentsAreRejected() {
        blocks.put(contact, Blocks.STONE.defaultBlockState());
        var clear = paths(ear).getFirst();
        blocks.put(new BlockPos(0, 65, -3), Blocks.STONE.defaultBlockState());
        assertEquals(clear, paths(ear).getFirst());
        blocks.put(new BlockPos(2, 65, -1), Blocks.GLASS.defaultBlockState());
        var throughGlass = paths(ear).stream().filter(clear::sameWall).findFirst().orElseThrow();
        assertTrue(throughGlass.lowGain() < clear.lowGain());
        assertTrue(throughGlass.highGain() / clear.highGain() < throughGlass.lowGain() / clear.lowGain());
        when(room.getChunk(0, -1, ChunkStatus.FULL, false)).thenReturn(null);
        assertTrue(paths(ear).isEmpty());
        assertNull(SpeakerSoundRay.between(room, speaker, ear, Vec3.atCenterOf(speaker), new Long2ObjectOpenHashMap<>()));
        verify(room, never()).getChunk(anyInt(), anyInt(), any(), eq(true));
    }

    @Test
    void wallChunkCanUnloadBetweenFindingTheSurfaceAndFinishingTheRays() {
        var source = new BlockPos(12, 65, -6);
        var listener = new Vec3(12.5, 65.5, .5);
        blocks.put(new BlockPos(16, 65, -3), Blocks.STONE.defaultBlockState());
        var job = new SpeakerReflectionSearch(room, source, listener, true);
        assertFalse(job.advance(10_000, 0));
        // 两段射线都位于 x < 16，只有承载反射面的方块在邻区块。
        when(room.getChunk(1, -1, ChunkStatus.FULL, false)).thenReturn(null);
        assertTrue(job.advance(10_000, 8));
        assertTrue(job.result().isEmpty());
        verify(room, never()).getChunk(anyInt(), anyInt(), any(), eq(true));
    }

    @Test
    void eightConcurrentVoicesRetainCompetitiveSidesAndPreferFirstOrderPaths() {
        var ranked = new ArrayList<SpeakerReflectionCandidate>();
        for (int i = 0; i < 8; i++) ranked.add(candidate(i, Direction.UP, 1f));
        ranked.add(candidate(8, Direction.DOWN, .8f));
        ranked.add(candidate(9, Direction.EAST, .7f));
        ranked.add(candidate(10, Direction.WEST, .5f));
        ranked.add(candidate(11, Direction.SOUTH, .49f));
        var second = new SpeakerReflection(ear, Vec3.ZERO, ear, Direction.NORTH, "stone", .02, .6f, .4f,
                new SpeakerReflectionContact(ear, Direction.EAST, "stone", .6f, .48f));
        var corner = new SpeakerReflectionCandidate(speaker, second, .9f);
        ranked.add(corner);
        var chosen = SpeakerReflectionScheduler.chooseVoices(ranked, 8);
        assertEquals(8, chosen.size());
        assertEquals(Set.of(Direction.UP, Direction.DOWN, Direction.EAST, Direction.WEST),
                chosen.stream().map(c -> c.path().normal()).collect(Collectors.toSet()));
        assertTrue(chosen.stream().allMatch(c -> c.path().firstBounce() == null));
        assertEquals(List.of(ranked.getFirst(), corner),
                SpeakerReflectionScheduler.chooseVoices(List.of(ranked.getFirst(), corner), 8));
    }

    @Test
    void cachedGeometrySurvivesTurningAndDistantEditsButRespondsToLocalChanges() {
        var relay = spy(new SpeakerAudioRelay());
        doReturn(true).when(relay).isStarted();
        doReturn(true).when(relay).canProbeAcoustics(any());
        doReturn(1f).when(relay).reflectionPriority(any());
        doReturn(SpeakerDirectivity.OMNI).when(relay).emissionPattern();
        Map<BlockPos, SpeakerAudioRelay> relays = Map.of(speaker, relay);
        var scheduler = new SpeakerReflectionScheduler();
        float[] pos = {(float) ear.x, (float) ear.y, (float) ear.z};
        for (int i = 0; i < 10; i++) scheduler.tick(room, ear, pos, 50_000_000L * i, relays);
        assertTrue(relay.speakerReflections().isEmpty());
        clearInvocations(chunk);
        scheduler.invalidate(room, 500, 65, 400, 515, 80, 415);
        for (int i = 10; i < 40; i++) scheduler.tick(room, ear, pos, 50_000_000L * i, relays);
        verifyNoInteractions(chunk);
        blocks.put(contact, Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.WEST));
        scheduler.invalidate(room, 4, 65, -3, 4, 65, -3);
        for (int i = 40; i < 48; i++) scheduler.tick(room, ear, pos, 50_000_000L * i, relays);
        var closed = List.copyOf(relay.speakerReflections());
        assertFalse(closed.isEmpty());
        blocks.put(contact, blocks.get(contact).setValue(DoorBlock.OPEN, true));
        scheduler.invalidate(room, 4, 65, -3, 4, 65, -3);
        for (int i = 48; i < 56; i++) scheduler.tick(room, ear, pos, 50_000_000L * i, relays);
        assertNotEquals(closed, relay.speakerReflections());
        blocks.remove(contact);
        scheduler.invalidate(room, 0, -64, -16, 15, 319, -1);
        for (int i = 56; i < 64; i++) scheduler.tick(room, ear, pos, 50_000_000L * i, relays);
        assertTrue(relay.speakerReflections().isEmpty());
        blocks.put(contact, Blocks.STONE.defaultBlockState());
        var moved = ear.add(0, 0, .35);
        pos[2] = (float) moved.z;
        for (int i = 64; i < 74; i++) scheduler.tick(room, moved, pos, 50_000_000L * i, relays);
        assertTrue(relay.speakerReflections().stream().anyMatch(path -> path.listener().equals(moved)));
    }

    @Test
    void aDirectionGroupUsesItsOriginalAxisAcrossSpeakers() {
        var anchor = candidate(0, Direction.WEST, 1).path();
        anchor = new SpeakerReflection(ear, ear.add(0, 0, 10), ear, anchor.normal(), "stone", .012, .25f, .2f);
        var group = new SpeakerReflectionSend(anchor, anchor, SpeakerReflectionKey.of(anchor));
        for (int angle : new int[]{0, 14, 16, 28, 180}) {
            double a = Math.toRadians(angle);
            var point = ear.add(10 * Math.sin(a), 0, 10 * Math.cos(a));
            var path = new SpeakerReflection(ear.add(1, 0, 0), point, ear, Direction.SOUTH, "stone", .03, .3f, .1f);
            assertEquals(angle <= 14, SpeakerReflectionScheduler.nearestDirection(path.point().subtract(ear).normalize(), List.of(group)) == group);
        }
    }

    private SpeakerReflectionCandidate candidate(int index, Direction normal, float priority) {
        var p = new SpeakerReflection(ear, Vec3.ZERO, ear, normal, "stone", .01, .6f, .48f);
        return new SpeakerReflectionCandidate(speaker.east(index), p, priority);
    }

    @Test
    void aCinemaSharesComparableReflectionsAcrossSpeakers() {
        var ranked = new ArrayList<SpeakerReflectionCandidate>();
        for (int i = 0; i < 24; i++) {
            ranked.add(candidate(i, Direction.UP, 1 - i * .01f));
            ranked.add(candidate(i, Direction.SOUTH, 1 - i * .01f));
        }
        var chosen = SpeakerReflectionScheduler.chooseVoices(ranked, 24);
        assertEquals(24, chosen.size());
        assertEquals(24, chosen.stream().map(SpeakerReflectionCandidate::speaker).distinct().count());
        assertTrue(chosen.stream().anyMatch(c -> c.path().normal() == Direction.SOUTH));
    }
}
