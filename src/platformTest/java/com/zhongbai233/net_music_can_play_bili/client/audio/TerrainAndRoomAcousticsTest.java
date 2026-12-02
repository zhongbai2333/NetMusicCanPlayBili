package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 使用真实碰撞形状对照山坡空气路径、封闭洞穴和不同材质房间的能量衰减。 */
class TerrainAndRoomAcousticsTest {
    private final Map<BlockPos, BlockState> blocks = new HashMap<>();
    private final LevelReader world = mock(LevelReader.class);
    private final LevelChunk chunk = mock(LevelChunk.class);

    @BeforeAll
    static void bootstrap() { PlatformBootstrap.init(); }

    @BeforeEach
    void load() {
        when(world.getChunk(anyInt(), anyInt(), eq(ChunkStatus.FULL), eq(false))).thenReturn(chunk);
        when(chunk.getBlockState(any(BlockPos.class))).thenAnswer(c -> blocks.getOrDefault(c.getArgument(0), Blocks.AIR.defaultBlockState()));
    }

    private SpeakerDiffraction solve(BlockPos source, Vec3 ear) {
        var job = new SpeakerDiffractionSearch(source, ear);
        int slices = 0;
        while (!job.advance(world, 3)) assertTrue(++slices < 180);
        return job.result();
    }

    @Test
    void mountainShoulderPassesMoreBassThroughAirAndAnEnclosedListenerGetsNoShortcut() {
        var source = new BlockPos(0, 73, -24);
        var ear = new Vec3(.5, 66.62, .5);
        for (int x = -12; x <= 12; x++) for (int z = -25; z <= 2; z++) {
            int top = z <= -18 ? 73 : Math.max(65, 73 - (z + 18) / 2);
            for (int y = 62; y < top; y++) blocks.put(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
        }
        var direct = SpeakerSoundRay.sample(world, ear, source);
        var path = solve(source, ear);
        assertNotNull(path);
        assertTrue(path.lowGain() > 2 * direct.gain());
        assertTrue(path.highGain() < path.lowGain());
        assertTrue(path.delaySeconds() > 0 && path.delaySeconds() < .02);
        assertTrue(path.points().subList(1, path.points().size() - 1).stream().anyMatch(p -> p.y >= 73));
        var geometry = new AcousticGeometry(world);
        for (int i = 1; i < path.points().size(); i++) {
            assertNull(geometry.cast(path.points().get(i - 1), path.points().get(i), source));
        }
        for (var face : Direction.values()) blocks.put(BlockPos.containing(ear).relative(face), Blocks.STONE.defaultBlockState());
        assertNull(solve(source, ear));
        blocks.clear();
        assertNull(solve(source, ear));
    }

    @Test
    void midDistanceObstacleIsSampledAndClosingTheRouteDuringSearchRejectsTheOldPath() {
        var source = new BlockPos(0, 67, 0);
        var ear = new Vec3(.5, 67.5, 140.5);
        for (int x = -3; x <= 3; x++) for (int z = 68; z <= 71; z++)
            blocks.put(new BlockPos(x, 67, z), Blocks.STONE.defaultBlockState());
        assertTrue(SpeakerSoundRay.sample(world, ear, source).gain() < .6);
        var search = new SpeakerDiffractionSearch(source, ear);
        int slices = 0;
        while (search.result() == null) {
            assertFalse(search.advance(world, 1));
            assertTrue(++slices < 80);
        }
        for (var face : Direction.values()) blocks.put(BlockPos.containing(ear).relative(face), Blocks.STONE.defaultBlockState());
        while (!search.advance(world, 1)) assertTrue(++slices < 200);
        assertNull(search.result());
    }

    @Test
    void findsLateralAirAroundATallBarrierAndRejectsAnUnloadedLeg() {
        var source = new BlockPos(2, 66, -19);
        var ear = new Vec3(2.5, 66.5, 21.5);
        for (int y = 52; y < 100; y++) for (int x = 0; x <= 2; x++)
            blocks.put(new BlockPos(x, y, -3), Blocks.STONE.defaultBlockState());
        var side = solve(source, ear);
        assertNotNull(side);
        assertTrue(side.points().stream().anyMatch(p -> p.x > 3 && p.y == ear.y));
        when(world.getChunk(0, 0, ChunkStatus.FULL, false)).thenReturn(null);
        assertNull(solve(source, ear));
        verify(world, never()).getChunk(anyInt(), anyInt(), any(), eq(true));
    }

    private SpeakerRoomResponse response() {
        var model = new ListenerRoomAcoustics();
        SpeakerRoomResponse result = SpeakerRoomResponse.OPEN;
        for (int i = 0; i < 16; i++) result = model.tick(world, new Vec3(.5, 65.6, .5), i * 50_000_000L);
        return result;
    }

    private void room(Block material, boolean closed) {
        blocks.clear();
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) for (int y = 63; y <= 70; y++) {
            if (y == 63 || closed && (y == 70 || Math.abs(x) == 6 || Math.abs(z) == 6))
                blocks.put(new BlockPos(x,y,z), material.defaultBlockState());
        }
    }

    @Test
    void openGroundHasNoLateTailAndWoolShortensTheHighBandInTheSameRoom() {
        room(Blocks.STONE, false);
        assertEquals(SpeakerRoomResponse.OPEN, response());
        room(Blocks.STONE, true);
        var stone = response();
        room(Blocks.WHITE_WOOL, true);
        var wool = response();
        assertTrue(stone.gain() > wool.gain() && wool.gain() > 0);
        assertTrue(stone.highSeconds() > 2 * wool.highSeconds());
        assertTrue(wool.lowSeconds() > wool.highSeconds());
        assertEquals(stone.predelay(), wool.predelay(), .001);
        System.out.println("stone " + stone + " wool " + wool);
    }

    @Test
    void sideDoorsShareOneHallProbeAndASealedOrUnloadedPassageFadesOut() {
        Vec3 ear = new Vec3(.5, 65.5, .5);
        BlockPos source = new BlockPos(0, 65, -9);
        for (int x = -7; x <= 7; x++) for (int z = -12; z <= 4; z++) for (int y = 64; y <= 70; y++) {
            if (Math.abs(x) == 7 || z == -12 || z == 4 || z == -4 || y == 64 || y == 70)
                blocks.put(new BlockPos(x, y, z), (z > -4 ? Blocks.WHITE_WOOL : Blocks.STONE).defaultBlockState());
        }
        var doorway = new DoorwayRoomAcoustics();
        long now = 1;
        var response = SpeakerRoomResponse.OPEN;
        for (int x : new int[]{-3, 3}) {
            blocks.remove(new BlockPos(x, 65, -4));
            var path = solve(source, ear);
            assertNotNull(path);
            var local = new ListenerRoomAcoustics();
            SpeakerRoomResponse corridor = SpeakerRoomResponse.OPEN;
            for (int i = 0; i < 64; i++) {
                now += 50_000_000;
                doorway.begin(world);
                for (int speaker = 0; speaker < 24; speaker++) doorway.offer(path, 1, ear, now);
                response = doorway.tick(ear, now);
                corridor = local.tick(world, ear, now);
            }
            assertTrue(response.gain() > corridor.gain() && corridor.gain() > 0);
            assertTrue(response.highSeconds() > corridor.highSeconds());
            assertTrue(doorway.direction().x * x > .8);
            assertTrue(doorway.sendFor(path) > 0);
            var north = new Vec3(0, 0, -1);
            var right = north.cross(new Vec3(0, 1, 0));
            assertTrue(ClientAudioOutputRegistry.listenerPan(doorway.direction(), right, new Vec3(0, 1, 0), north).x * x > 0);
            assertTrue(ClientAudioOutputRegistry.listenerPan(doorway.direction(), right.scale(-1), new Vec3(0, 1, 0), north.scale(-1)).x * x < 0);
            System.out.printf(java.util.Locale.ROOT, "door x=%d hallGain=%.4f corridorGain=%.4f hallHF=%.3f corridorHF=%.3f panX=%.3f%n",
                    x, response.gain(), corridor.gain(), response.highSeconds(), corridor.highSeconds(), doorway.direction().x);
            if (x > 0) when(world.getChunk(0, -1, ChunkStatus.FULL, false)).thenReturn(null);
            else blocks.put(new BlockPos(x, 65, -4), Blocks.STONE.defaultBlockState());
            doorway.invalidate(world, x, 65, -4, x, 66, -4);
            for (int i = 0; i < 24; i++) {
                now += 50_000_000;
                doorway.begin(world);
                doorway.offer(path, 1, ear, now); // 故意提交关门或卸载前的旧结果。
                response = doorway.tick(ear, now);
                assertEquals(0, doorway.sendFor(path));
            }
            assertEquals(SpeakerRoomResponse.OPEN, response);
        }
        verify(world, never()).getChunk(anyInt(), anyInt(), any(), eq(true));
    }

    @Test
    void anIsolatedCrateOrColumnInOneRoomCanDiffractWithoutCreatingASecondRoom() {
        var source = new BlockPos(0, 65, -4);
        var ear = new Vec3(.5, 65.5, 3.5);
        for (int top : new int[]{65, 69}) {
            room(Blocks.STONE, true);
            for (int y = 64; y <= top; y++) blocks.put(new BlockPos(0, y, 0), Blocks.STONE.defaultBlockState());
            var path = solve(source, ear);
            assertNotNull(path);
            var model = new DoorwayRoomAcoustics();
            for (int tick = 1; tick <= 45; tick++) {
                long now = tick * 50_000_000L;
                model.begin(world);
                model.offer(path, 1, ear, now);
                assertEquals(SpeakerRoomResponse.OPEN, model.tick(ear, now));
                assertEquals(0, model.sendFor(path));
            }
        }
    }

    @Test
    void specularAndDiffuseEnergyShareTheSameRetainedBandAndSamplingIsUnbiased() {
        for (var material : SpeakerSurfaceMaterial.values()) {
            double[] mirror = {material.reflectedLow, material.reflectedMid, material.reflectedHigh};
            double[] diffuse = {material.diffuseLow, material.diffuseMid, material.diffuseHigh};
            double[] fraction = {material.scatterLow, material.scatterMid, material.scatterHigh};
            for (int band = 0; band < 3; band++) {
                double total = mirror[band] * mirror[band] + diffuse[band];
                assertTrue(total < 1 && total > 0);
                assertEquals(fraction[band], diffuse[band] / total, 1e-7);
                double p = .23, specular = ListenerRoomAcoustics.branchWeight(fraction[band], p, false);
                double scattered = ListenerRoomAcoustics.branchWeight(fraction[band], p, true);
                assertEquals(1, (1 - p) * specular + p * scattered, 1e-10);
            }
        }
    }
}
