package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** 评估晚期混响的连通观测和参考路径在地形边界上的行为。 */
class RoomConnectivityStudyTest {
    @BeforeAll
    static void bootstrap() { PlatformBootstrap.init(); }

    @Test
    void certifiesOnlyClosedComponentsAndAllowsOpenOrPartialCorners() {
        var scene = new AcousticMlScene();
        RoomListeningFixtureTest.shell(scene, -5, 5, 64, 69, -5, 5, Blocks.STONE, Blocks.STONE);
        for (int y = 65; y < 69; y++) {
            for (int z = -4; z < 5; z++) scene.put(0, y, z, Blocks.STONE);
        }
        var a = new BlockPos(-2, 66, -2);
        var b = new BlockPos(2, 66, -2);
        var min = new BlockPos(-7, 62, -7);
        var max = new BlockPos(7, 71, 7);
        assertEquals(RoomAirRoute.SEALED, new RoomAirConnectivity(scene.world, min, max, 3200).between(a, b));
        assertEquals(RoomAirRoute.UNKNOWN, new RoomAirConnectivity(scene.world, min, max, 100).between(a, b));
        assertEquals(RoomAirRoute.UNKNOWN, new RoomAirConnectivity(scene.world, min, max, 3200).between(a, new BlockPos(8, 66, -2)));
        assertEquals(RoomAirRoute.UNKNOWN, new RoomAirConnectivity(mock(LevelReader.class), min, max, 3200).between(a, b));
        scene.put(0, 66, 3, Blocks.STONE_SLAB);
        assertEquals(RoomAirRoute.CONNECTED, new RoomAirConnectivity(scene.world, min, max, 3200).between(a, b));
        scene.put(0, 66, 3, Blocks.AIR);
        var passage = new RoomAirConnectivity(scene.world, min, max, 3200);
        assertEquals(RoomAirRoute.CONNECTED, passage.between(a, b));
        assertEquals(14, passage.pathSteps());
        scene.put(0, 66, 3, Blocks.STONE);
        assertEquals(RoomAirRoute.SEALED, new RoomAirConnectivity(scene.world, min, max, 3200).between(a, b));
    }

    @Test
    void referenceStopsAtAnOffsetThatEntersTheAdjacentWall() {
        var sealed = RoomRouteFixture.create(53, false);
        var speaker = sealed.source();
        var ear = sealed.ear();
        long seed = 537131L + 53 * 923L;
        var before = new RoomListeningReference(speaker.getCenter(), ear, Double.POSITIVE_INFINITY, 2.35);
        before.trace(sealed.scene().world, speaker, 24_576, seed, 96, false);
        assertTrue(hasReturn(before.bands()));
        var blocked = new RoomListeningReference(speaker.getCenter(), ear, Double.POSITIVE_INFINITY, 2.35);
        blocked.trace(sealed.scene().world, speaker, 24_576, seed);
        assertFalse(hasReturn(blocked.bands()));
        var passage = RoomRouteFixture.create(53, true);
        var open = new RoomListeningReference(speaker.getCenter(), ear, Double.POSITIVE_INFINITY, 2.35);
        open.trace(passage.scene().world, speaker, 24_576, seed);
        assertTrue(hasReturn(open.bands()));
    }

    @Test
    void reserveProbesKeepTheObservedReturnAcrossTheRecordedDoubleBend() {
        var passage = RoomRouteFixture.create(53, true);
        var world = passage.scene().world;
        var baseline = RoomSparseProbe.UNIFORM.observe(world, passage.source(), passage.ear(), true);
        assertTrue(hasReturn(baseline));
        for (var probe : List.of(RoomSparseProbe.RESERVE_REVERSE, RoomSparseProbe.RESERVE_DEPTH, RoomSparseProbe.RESERVE_TOPOLOGY)) {
            var measured = probe.observe(world, passage.source(), passage.ear(), true);
            for (int band = 0; band < baseline.length; band++) {
                assertArrayEquals(baseline[band], measured[band], 1e-12);
            }
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "NCPB_REVERB_CONNECTIVITY_OUTPUT", matches = ".+")
    void traceHeldOutCaveRoutesAndPairedBentApertures() throws Exception {
        Path output = Path.of(System.getenv("NCPB_REVERB_CONNECTIVITY_OUTPUT"));
        Files.createDirectories(output);
        var work = new ArrayList<Callable<List<String>>>();
        for (int map = 0; map < 60; map++) {
            int index = map;
            work.add(() -> synthetic(output, index));
        }
        String file = System.getenv("NCPB_REVERB_REGION");
        if (file != null && !file.isBlank()) {
            Path region = Path.of(file);
            work.add(() -> natural(output, region, "worldtest", "world"));
            Path fresh = region.resolveSibling("r.-1.-2.mca");
            Path validation = region.resolveSibling("r.-2.0.mca");
            if (Files.isRegularFile(fresh)) work.add(() -> natural(output, fresh, "worldfresh", "terrain-fresh"));
            if (Files.isRegularFile(validation)) work.add(() -> natural(output, validation, "validation", "terrain-validation"));
        }
        var table = new ArrayList<String>();
        table.add("id,split,kind,condition,reference_rays,map,step,route,proof_active,proof_reads,proof_nanos,extra_nanos");
        try (var executor = Executors.newFixedThreadPool(4)) {
            for (var future : executor.invokeAll(work)) table.addAll(future.get());
        }
        Files.write(output.resolve("routes.csv"), table);
        var manifest = new ArrayList<String>();
        manifest.add("id,split,kind,condition,reference_rays,map,step");
        table.stream().skip(1).filter(row -> row.startsWith("acoustic-route-")).forEach(row -> {
            var values = row.split(",");
            manifest.add(String.join(",", List.of(values).subList(0, 7)));
        });
        Files.write(output.resolve("manifest.csv"), manifest);
        assertEquals(121, manifest.size());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "NCPB_REVERB_ROUTE_BUDGET_AUDIT", matches = ".+")
    void measureLargerBudgetOnUnresolvedNaturalRoutes() throws IOException {
        Path output = Path.of(System.getenv("NCPB_REVERB_ROUTE_BUDGET_AUDIT"));
        Path region = Path.of(System.getenv("NCPB_REVERB_REGION"));
        var candidates = Files.readAllLines(output.resolve("routes.csv")).stream().skip(1)
                .map(row -> row.split(","))
                .filter(row -> row[2].startsWith("world-") && row[7].equals("UNKNOWN") && row[8].equals("true"))
                .map(row -> row[0]).toList();
        var results = new ArrayList<String>();
        results.add("id,budget,route,reads,nanos");
        var poses = new ArrayList<>(RoomNaturalRegion.poses(region, "worldtest", "world", 4));
        for (var sibling : List.of("r.-1.-2.mca", "r.-2.0.mca")) {
            Path file = region.resolveSibling(sibling);
            if (!Files.isRegularFile(file)) continue;
            boolean fresh = sibling.equals("r.-1.-2.mca");
            poses.addAll(RoomNaturalRegion.poses(file, fresh ? "worldfresh" : "validation",
                    fresh ? "terrain-fresh" : "terrain-validation", 4));
        }
        for (RoomRegionPose pose : poses) {
            if (!candidates.contains(pose.id())) continue;
            for (int budget : new int[]{8192, 16_384}) {
                long start = System.nanoTime();
                var search = new RoomAirConnectivity(pose.scene().world, pose.min(), pose.max(), budget);
                RoomAirRoute route = search.between(pose.speaker(), BlockPos.containing(pose.ear()));
                results.add(String.join(",", pose.id(), Integer.toString(budget), route.name(),
                        Integer.toString(budget - search.remainingReads()), Long.toString(System.nanoTime() - start)));
                if (route != RoomAirRoute.UNKNOWN) break;
            }
        }
        Files.write(output.resolve("budget-audit.csv"), results);
    }

    private static List<String> natural(Path output, Path region, String split, String label) throws IOException {
        var rows = new ArrayList<String>();
        for (RoomRegionPose pose : RoomNaturalRegion.poses(region, split, label, 4)) {
            String meta = RoomGeneralizationDatasetTest.row(pose.id(), split, pose.cave() ? "world-cave" : "world-surface",
                    "static", pose.rays(), pose.map(), pose.step());
            rows.add(audit(output, pose.id(), meta, pose.scene(), pose.speaker(), pose.ear(), pose.min(), pose.max()));
            if (pose.id().equals("world-cave-7-seat-1") || pose.id().equals("terrain-fresh-cave-7-seat-1")) {
                for (int batch = 0; batch < 2; batch++) {
                    for (boolean checked : new boolean[]{false, true}) {
                        long seed = pose.seed() + batch * 147_189L;
                        var reference = new RoomListeningReference(pose.speaker().getCenter(), pose.ear(),
                                Double.POSITIVE_INFINITY, RoomLearningObservation.SECONDS);
                        reference.trace(pose.scene().world, pose.speaker(), 65_536, seed, 96, checked);
                        RoomLearningDatasetTest.write(output.resolve(pose.id() + "-receiver-" + batch + "-" + checked + ".f32"),
                                new float[0], reference.bands());
                    }
                }
            }
        }
        return rows;
    }

    /** 两个不相通的空间，以及只能从一条偏侧长路相通的同场景版本。 */
    private static List<String> synthetic(Path output, int i) throws IOException {
        String split = i < 34 ? "route-train" : i < 44 ? "route-validation" : "route-test";
        return synthetic(output, i, split, split.equals("route-train") ? 8192 : 24_576);
    }

    /** 保留已公布场景的几何，同时生成新的独立训练地图。 */
    static List<String> synthetic(Path output, int i, String split, int rays) throws IOException {
        String map = "acoustic-route-" + i;
        var rows = new ArrayList<String>();
        for (boolean open : new boolean[]{false, true}) {
            var fixture = RoomRouteFixture.create(i, open);
            var scene = fixture.scene();
            var source = fixture.source();
            var ear = fixture.ear();
            String condition = open ? "open" : "sealed";
            String id = map + "-" + condition;
            RoomLearningDatasetTest.export(output, id, scene, source, ear, rays, 537131L + i * 923L);
            rows.add(audit(output, id, RoomGeneralizationDatasetTest.row(id, split, fixture.kind(), condition, rays, map, open ? 1 : 0),
                    scene, source, ear, fixture.min(), fixture.max()));
            if (i == 53 && !open && !RoomLearningDatasetTest.probeStudy()) {
                var reference = new RoomListeningReference(source.getCenter(), ear, Double.POSITIVE_INFINITY,
                        RoomLearningObservation.SECONDS);
                reference.trace(scene.world, source, 65_536, 76243L, 96, true);
                RoomLearningDatasetTest.write(output.resolve(id + "-receiver-0-true.f32"), new float[0], reference.bands());
            }
        }
        return rows;
    }

    /** 额外追踪只在低预算和几何都缺少连通证据时试一次。 */
    private static String audit(Path output, String id, String meta, AcousticMlScene scene, BlockPos source, Vec3 ear,
            BlockPos min, BlockPos max) throws IOException {
        var observation = new RoomLearningObservation(scene.world, source, ear);
        boolean proofActive = observation.features()[28] == 0 && observation.features()[29] == 0 && !hasReturn(observation.sparse());
        int budget = 3200;
        long start = System.nanoTime();
        var connectivity = new RoomAirConnectivity(scene.world, min, max, budget);
        RoomAirRoute route = connectivity.between(source, BlockPos.containing(ear));
        long proofNanos = System.nanoTime() - start;
        int reads = budget - connectivity.remainingReads();
        long extraNanos = 0;
        if (proofActive && route != RoomAirRoute.SEALED) {
            var extra = new RoomListeningReference(source.getCenter(), ear, Double.POSITIVE_INFINITY,
                    RoomLearningObservation.SECONDS);
            long began = System.nanoTime();
            extra.trace(scene.world, source, 384, 7577921L, 24);
            extraNanos = System.nanoTime() - began;
            RoomLearningDatasetTest.write(output.resolve(id + "-deeper.f32"), new float[0], extra.bands());
        }
        return String.join(",", meta, route.name(), Boolean.toString(proofActive), Integer.toString(reads),
                Long.toString(proofNanos), Long.toString(extraNanos));
    }

    private static boolean hasReturn(double[][] bands) {
        for (double[] band : bands) {
            for (int i = 6; i < band.length; i++) if (band[i] > 0) return true;
        }
        return false;
    }
}
