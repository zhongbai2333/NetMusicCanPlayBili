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
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 补充原版结构和多拓扑训练数据，完整保留未见房型及连续耳位用于比较。 */
@EnabledIfEnvironmentVariable(named = "NCPB_REVERB_GENERALIZATION_OUTPUT", matches = ".+")
class RoomGeneralizationDatasetTest {
    @Test
    void exportDisjointLayoutsTemplatesAndMovementSequences() throws Exception {
        PlatformBootstrap.init();
        Path output = Path.of(System.getenv("NCPB_REVERB_GENERALIZATION_OUTPUT"));
        Files.createDirectories(output);
        List<Callable<List<String>>> jobs = new ArrayList<>();
        var layouts = List.of("elbow", "courtyard", "pavilion", "pillared", "stacked", "cavern", "divided", "arcade");
        for (String kind : layouts) {
            for (int i = 0; i < 13; i++) {
                int variation = i;
                String split = i < 8 ? "train" : i < 10 ? "validation" : "newtest";
                jobs.add(() -> layout(output, kind, variation, split));
            }
        }
        for (String kind : List.of("dogleg", "arena", "shaft", "terraced-cavern")) {
            for (int i = 0; i < 5; i++) {
                int variation = i;
                jobs.add(() -> layout(output, kind, variation, "oodeval"));
            }
        }
        for (String kind : List.of("separated", "sparse-outside")) {
            for (int i = 0; i < 14; i++) {
                int variation = i;
                String split = i < 10 ? "train" : i < 12 ? "validation" : "newtest";
                jobs.add(() -> layout(output, kind, variation, split));
            }
        }
        var templates = List.of(
                "village/plains/houses/plains_small_house_1", "village/plains/houses/plains_small_house_3",
                "village/plains/houses/plains_medium_house_1", "village/plains/houses/plains_library_1",
                "village/taiga/houses/taiga_small_house_1", "village/taiga/houses/taiga_medium_house_2",
                "village/taiga/houses/taiga_temple_1", "village/taiga/houses/taiga_library_1",
                "village/desert/houses/desert_small_house_1", "village/desert/houses/desert_medium_house_2",
                "village/desert/houses/desert_library_1", "village/desert/houses/desert_temple_1",
                "igloo/top", "igloo/bottom", "shipwreck/with_mast", "shipwreck/rightsideup_full",
                "ancient_city/structures/barracks", "ancient_city/structures/chamber_1",
                "ancient_city/structures/chamber_2", "end_city/base_floor", "end_city/second_floor_1",
                "end_city/third_floor_1", "village/plains/houses/plains_library_2",
                "village/taiga/houses/taiga_small_house_3", "village/desert/houses/desert_temple_2",
                "ancient_city/structures/chamber_3", "trial_chambers/chamber/chamber_1",
                "trial_chambers/chamber/chamber_2", "trial_chambers/chamber/chamber_4",
                "trial_chambers/corridor/atrium_1", "woodland_mansion/2x2_a1",
                "woodland_mansion/2x2_a4", "woodland_mansion/2x2_b5", "woodland_mansion/1x2_d_stairs");
        for (int i = 0; i < templates.size(); i++) {
            int index = i;
            String split = i < 22 ? "train" : i < 26 ? "validation" : "oodeval";
            jobs.add(() -> template(output, templates.get(index), index, split));
        }
        for (int i = 0; i < 18; i++) {
            int id = i;
            String split = i < 10 ? "train" : i < 12 ? "validation" : "dynamic";
            jobs.add(() -> trajectory(output, id, split));
        }
        String regionPath = System.getenv("NCPB_REVERB_REGION");
        if (regionPath != null && !regionPath.isBlank()) {
            assertTrue(Files.isRegularFile(Path.of(regionPath)));
            Path original = Path.of(regionPath);
            jobs.add(() -> RoomNaturalRegion.export(output, original));
            for (String key : List.of("-1.0", "-2.-1", "0.-1", "-2.-2")) {
                Path sibling = original.resolveSibling("r." + key + ".mca");
                if (Files.isRegularFile(sibling) && !Files.isSameFile(sibling, original)) {
                    jobs.add(() -> RoomNaturalRegion.export(output, sibling, "train", "terrain-" + key, 4));
                }
            }
            Path validation = original.resolveSibling("r.-2.0.mca");
            if (Files.isRegularFile(validation) && !Files.isSameFile(validation, original)) {
                jobs.add(() -> RoomNaturalRegion.export(output, validation, "validation", "terrain-validation", 4));
            }
            Path fresh = original.resolveSibling("r.-1.-2.mca");
            if (Files.isRegularFile(fresh) && !Files.isSameFile(fresh, original)) {
                jobs.add(() -> RoomNaturalRegion.export(output, fresh, "worldfresh", "terrain-fresh", 4));
            }
        }
        var manifest = new ArrayList<String>();
        manifest.add("id,split,kind,condition,reference_rays,map,step");
        try (var executor = Executors.newFixedThreadPool(5)) {
            for (var result : executor.invokeAll(jobs)) manifest.addAll(result.get());
        }
        Files.write(output.resolve("manifest.csv"), manifest);
        assertTrue(manifest.size() > 450);
    }

    private static List<String> layout(Path output, String kind, int variation, String split) throws IOException {
        String map = kind + "-" + variation;
        var random = new Random(1698721L + 1937L * kind.hashCode() + 17219L * variation);
        var layout = new RoomAcousticLayout(kind, random.nextLong());
        int rays = split.equals("train") ? 8192 : 16_384;
        var rows = new ArrayList<String>();
        int source = random.nextInt(layout.positions.size());
        for (int seat = 0; seat < 2; seat++) {
            int listener = (source + 1 + seat * 2) % layout.positions.size();
            String id = map + "-seat-" + seat;
            RoomLearningDatasetTest.export(output, id, layout.scene, layout.positions.get(source), layout.ear(listener), rays, random.nextLong());
            rows.add(row(id, split, kind, "static", rays, map, seat));
        }
        return rows;
    }

    private static List<String> template(Path output, String resource, int index, String split) throws IOException {
        String map = "vanilla-" + resource.replace('/', '-');
        var layout = new RoomVanillaLayout(resource, 530731L + 311L * index);
        String parent = resource.substring(0, resource.indexOf('/'));
        int rays = split.equals("train") ? 8192 : 16_384;
        var result = new ArrayList<String>();
        for (int i = 0; i < 2; i++) {
            String id = map + "-seat-" + i;
            BlockPos speaker = layout.positions.get(i % layout.positions.size());
            Vec3 listener = layout.positions.get((i + 1) % layout.positions.size()).getCenter().add(.12, .15, -.18);
            RoomLearningDatasetTest.export(output, id, layout.scene, speaker, listener, rays, 418813L + index * 937L + i * 19);
            result.add(row(id, split, "vanilla-" + parent, "static", rays, map, i));
        }
        return result;
    }

    /** 同一地图取成对的开门关门姿态以及向门口走动的连续耳位。 */
    private static List<String> trajectory(Path output, int index, String split) throws IOException {
        String map = "portal-walk-" + index;
        var random = new Random(89131L + index * 413L);
        var scene = new AcousticMlScene();
        int side = index % 2 == 0 ? -1 : 1;
        int corridorEdge = -5 - random.nextInt(4);
        int x = 2;
        int hallEnd = x + 13 + random.nextInt(20);
        int depth = 9 + random.nextInt(7);
        int roof = 70 + random.nextInt(4);
        int aperture = 1 + random.nextInt(3);
        Block wall = index % 3 == 0 ? Blocks.OAK_PLANKS : Blocks.WHITE_WOOL;
        shell(scene, side, corridorEdge, x, 64, roof, -depth, depth, wall);
        shell(scene, side, x, hallEnd, 64, roof + 7, -depth - 4, depth + 4, Blocks.COBBLESTONE);
        var speaker = new BlockPos(side * -3, 66, -5);
        int rays = split.equals("train") ? 8192 : 16_384;
        var rows = new ArrayList<String>();
        for (int step = 0; step < 8; step++) {
            boolean open = step < 4 || step == 7;
            for (int z = -aperture; z <= aperture; z++) {
                for (int y = 65; y <= 67; y++) scene.put(side * x, y, z, open ? Blocks.AIR : wall);
            }
            double phase = Math.min(step, 3);
            if (step == 5 || step == 6) phase = 6 - step;
            var ear = new Vec3(side * (-3.6 + phase * 1.41) + (side == -1 ? 1 : 0), 66.47, -1.23 + phase * .75);
            String id = map + "-step-" + step;
            RoomLearningDatasetTest.export(output, id, scene, speaker, ear, rays, 790753L + index * 863L);
            rows.add(row(id, split, "portal-walk", open ? "open" : "sealed", rays, map, step));
        }
        return rows;
    }

    private static void shell(AcousticMlScene scene, int side, int startX, int endX,
            int startY, int endY, int startZ, int endZ, Block wall) {
        int a = side * startX, b = side * endX;
        RoomListeningFixtureTest.shell(scene, Math.min(a, b), Math.max(a, b), startY, endY, startZ, endZ,
                wall, Blocks.STONE);
    }

    static String row(String id, String split, String kind, String condition, int rays, String map, int step) {
        return String.join(",", id, split, kind, condition, Integer.toString(rays), map, Integer.toString(step));
    }
}
