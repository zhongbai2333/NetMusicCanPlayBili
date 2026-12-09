package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 导出同一几何下只改变吸音表面的高采样标签，按大厅分组留出。 */
class RoomMaterialEnvelopeDatasetTest {
    @Test
    @EnabledIfEnvironmentVariable(named = "NCPB_REVERB_MATERIAL_OUTPUT", matches = ".+")
    void exportPairedHalls() throws Exception {
        PlatformBootstrap.init();
        Path output = Path.of(System.getenv("NCPB_REVERB_MATERIAL_OUTPUT"));
        exportHalls(output, 0, 24);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "NCPB_REVERB_HALL_CONFIRM_OUTPUT", matches = ".+")
    void exportUnseenHallConfirmation() throws Exception {
        PlatformBootstrap.init();
        exportHalls(Path.of(System.getenv("NCPB_REVERB_HALL_CONFIRM_OUTPUT")), 24, 32);
    }

    private static void exportHalls(Path output, int first, int stop) throws Exception {
        Files.createDirectories(output);
        var tasks = new ArrayList<Callable<List<String>>>();
        for (int map = first; map < stop; map++) {
            int id = map;
            tasks.add(() -> hall(output, id));
        }
        var manifest = new ArrayList<String>();
        manifest.add("id,split,kind,condition,reference_rays,map,step");
        try (var workers = Executors.newFixedThreadPool(4)) {
            for (var result : workers.invokeAll(tasks)) manifest.addAll(result.get());
        }
        assertEquals(1 + 3 * (stop - first), manifest.size());
        Files.write(output.resolve("manifest.csv"), manifest);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "NCPB_REVERB_STRUCTURE_OUTPUT", matches = ".+")
    void exportFreshStructures() throws Exception {
        PlatformBootstrap.init();
        Path output = Path.of(System.getenv("NCPB_REVERB_STRUCTURE_OUTPUT"));
        Files.createDirectories(output);
        var templates = List.of(
                "village/plains/houses/plains_medium_house_2", "village/taiga/houses/taiga_small_house_2",
                "woodland_mansion/2x2_a2", "trial_chambers/corridor/straight_2",
                "village/plains/houses/plains_small_house_2", "village/taiga/houses/taiga_medium_house_1",
                "village/desert/houses/desert_small_house_2", "village/desert/houses/desert_medium_house_1",
                "woodland_mansion/2x2_a3", "woodland_mansion/2x2_b1",
                "woodland_mansion/2x2_b4", "trial_chambers/corridor/entrance_2");
        var tasks = new ArrayList<Callable<List<String>>>();
        for (int i = 0; i < templates.size(); i++) {
            int index = i;
            tasks.add(() -> structure(output, templates.get(index), index));
        }
        var manifest = new ArrayList<String>();
        manifest.add("id,split,kind,condition,reference_rays,map,step");
        try (var workers = Executors.newFixedThreadPool(4)) {
            for (var result : workers.invokeAll(tasks)) manifest.addAll(result.get());
        }
        assertEquals(25, manifest.size());
        Files.write(output.resolve("manifest.csv"), manifest);
    }

    private static List<String> structure(Path output, String resource, int index) throws IOException {
        String map = "vanilla-" + resource.replace('/', '-');
        var layout = new RoomVanillaLayout(resource, 4183711L + index * 137L);
        var rows = new ArrayList<String>();
        for (int pose = 0; pose < 2; pose++) {
            BlockPos speaker = layout.positions.get(pose % layout.positions.size());
            Vec3 ear = layout.positions.get((pose + 1) % layout.positions.size()).getCenter().add(.15, .12, -.14);
            String key = map + "-independent-" + pose;
            int rays = 24_576;
            var observation = new RoomLearningObservation(layout.scene.world, speaker, ear, RoomProbeSampling.RESERVE_REVERSE);
            var target = RoomReferenceConsensus.trace(layout.scene.world, speaker, ear, RoomLearningObservation.SECONDS,
                    rays, 581393L + index * 167L + pose * 101L);
            RoomLearningDatasetTest.write(output.resolve(key + "-input.f32"), observation.features(), observation.sparse());
            RoomLearningDatasetTest.write(output.resolve(key + "-target.f32"), new float[0], target);
            rows.add(String.join(",", key, index < 4 ? "validation" : "test", "vanilla-fresh", "static",
                    Integer.toString(rays), map, Integer.toString(pose)));
        }
        return rows;
    }

    private static List<String> hall(Path output, int id) throws IOException {
        var random = new Random(821079L + 8071L * id);
        int halfWidth = 10 + random.nextInt(14);
        int halfLength = 15 + random.nextInt(17);
        int ceiling = 73 + random.nextInt(12);
        int floor = 64;
        String map = String.format(Locale.ROOT, "paired-hall-%02d", id);
        String split = id < 12 ? "train" : id < 18 ? "validation" : "test";
        int rayCount = id < 12 ? 12_288 : 24_576;
        var source = new BlockPos(-halfWidth + 2 + random.nextInt(5), 66 + id % 3, -halfLength + 2);
        var ear = new Vec3(halfWidth * (.18 + .52 * random.nextDouble()), 66.6 + .6 * random.nextDouble(),
                halfLength * (-.2 + .95 * random.nextDouble()));
        var result = new ArrayList<String>();
        result.add(export(output, map, split, "wool", rayCount, id, source, ear, halfWidth, halfLength, floor, ceiling,
                Blocks.WHITE_WOOL, Blocks.WHITE_WOOL));
        result.add(export(output, map, split, "stone", rayCount, id, source, ear, halfWidth, halfLength, floor, ceiling,
                Blocks.STONE, Blocks.STONE));
        result.add(export(output, map, split, "treated", rayCount, id, source, ear, halfWidth, halfLength, floor, ceiling,
                Blocks.WHITE_WOOL, Blocks.OAK_PLANKS));
        return result;
    }

    private static String export(Path output, String map, String split, String material, int rays, int id,
            BlockPos source, Vec3 ear, int halfWidth, int halfLength, int floor, int ceiling, Block wall, Block walkingSurface)
            throws IOException {
        var scene = new AcousticMlScene();
        RoomListeningFixtureTest.shell(scene, -halfWidth, halfWidth, floor, ceiling, -halfLength, halfLength, wall, walkingSurface);
        var observation = new RoomLearningObservation(scene.world, source, ear, RoomProbeSampling.RESERVE_REVERSE);
        var target = RoomReferenceConsensus.trace(scene.world, source, ear, RoomLearningObservation.SECONDS, rays, 531161L + id * 623L);
        String key = map + "-" + material;
        RoomLearningDatasetTest.write(output.resolve(key + "-input.f32"), observation.features(), observation.sparse());
        RoomLearningDatasetTest.write(output.resolve(key + "-target.f32"), new float[0], target);
        return String.join(",", key, split, "large-hall", material, Integer.toString(rays), map, "0");
    }
}
