package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 生成仅晚期混响的训练与留出数据，开口与封闭配对按地图隔离。 */
@EnabledIfEnvironmentVariable(named = "NCPB_REVERB_DATASET_OUTPUT", matches = ".+")
class RoomLearningDatasetTest {
    @Test
    void generateAndTimeLateReverbProbes() throws Exception {
        PlatformBootstrap.init();
        Path directory = Path.of(System.getenv("NCPB_REVERB_DATASET_OUTPUT"));
        Files.createDirectories(directory);
        List<Callable<String>> jobs = new ArrayList<>();
        int maps = 0;
        for (String split : List.of("train", "validation", "test")) {
            int count = switch (split) {
                case "train" -> 48;
                case "validation" -> 10;
                default -> 14;
            };
            for (int map = 0; map < count; map++) {
                int id = maps++;
                int family = map % 2 == 0 ? 7 : (map / 2) % 6;
                if (split.equals("test") && map % 5 == 3) family = 6;
                int layout = family;
                jobs.add(() -> generateMap(directory, split, id, layout));
            }
        }
        for (int outside = 0; outside < 4; outside++) {
            int id = outside;
            jobs.add(() -> outside(directory, id));
        }
        jobs.add(() -> fixture(directory, true));
        jobs.add(() -> fixture(directory, false));
        try (var executor = Executors.newFixedThreadPool(4)) {
            var results = executor.invokeAll(jobs);
            var manifest = new ArrayList<String>();
            manifest.add("id,split,kind,condition,reference_rays");
            for (var result : results) manifest.add(result.get());
            Files.write(directory.resolve("manifest.csv"), manifest);
        }
        assertEquals(72, maps);
        timeObservation();
    }

    private static String generateMap(Path directory, String split, int id, int family) throws IOException {
        String key = String.format(Locale.ROOT, "map-%03d", id);
        int rays = split.equals("train") ? 8192 : 16_384;
        if (family != 7) {
            var scene = new AcousticMlScene(family, 8819303L + id * 139);
            int seat = id % 6;
            export(directory, key, scene, scene.speaker(seat), scene.listener(seat), rays, id * 521L + 11);
            return String.join(",", key, split, "family-" + family, "static", Integer.toString(rays));
        }
        long seed = 2827181L + id * 163;
        var pose = new Random(seed * 139);
        BlockPos speaker = new BlockPos(-1, 66, -3 - pose.nextInt(4));
        Vec3 ear = new Vec3(.5 + .78 * pose.nextDouble(), 65.9 + .6 * pose.nextDouble(), pose.nextDouble() * 3 - 1.5);
        for (boolean open : new boolean[]{true, false}) {
            String name = key + (open ? "-open" : "-sealed");
            export(directory, name, coupled(seed, open), speaker, ear, rays, id * 521L + 11);
        }
        return key + "-open," + split + ",coupled,open," + rays + "\n"
                + key + "-sealed," + split + ",coupled,sealed," + rays;
    }

    private static String fixture(Path directory, boolean open) throws IOException {
        String state = open ? "open" : "sealed";
        export(directory, "listening-" + state, RoomListeningFixtureTest.fixedScene(open),
                new BlockPos(-1, 66, -5), new Vec3(1.5, 66.6, -.4), 0, 0);
        return "listening-" + state + ",listening,coupled," + state + ",0";
    }

    /** 仅有地板的固定留出场景检验模型会不会在露天生成尾音。 */
    private static String outside(Path directory, int id) throws IOException {
        var scene = new AcousticMlScene();
        Block floor = id % 2 == 0 ? Blocks.STONE : Blocks.OAK_PLANKS;
        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) scene.put(x, 64, z, floor);
        }
        String key = "outdoors-" + id;
        export(directory, key, scene, new BlockPos(0, 66, -3 - id), new Vec3(.6, 66.3, 1.4), 16_384, 687818 + id);
        return key + ",test,outdoors,static,16384";
    }

    /** 生成可复现的厅与走廊。开口几何只存在于方块中。 */
    private static AcousticMlScene coupled(long seed, boolean open) {
        var random = new Random(seed);
        var scene = new AcousticMlScene();
        int corridorWall = -2 - random.nextInt(4);
        int partition = 3 + random.nextInt(3);
        int corridorRoof = 69 + random.nextInt(3);
        int corridorBack = -9 - random.nextInt(4);
        int hallEnd = partition + 19 + random.nextInt(19);
        int hallRoof = 74 + random.nextInt(10);
        int hallDepth = 11 + random.nextInt(10);
        Block[] localWalls = {Blocks.WHITE_WOOL, Blocks.WHITE_WOOL, Blocks.OAK_PLANKS, Blocks.STONE};
        Block[] hallWalls = {Blocks.STONE, Blocks.COBBLESTONE, Blocks.COBBLESTONE, Blocks.OAK_PLANKS};
        Block roomWall = localWalls[random.nextInt(localWalls.length)];
        RoomListeningFixtureTest.shell(scene, corridorWall, partition, 64, corridorRoof, corridorBack, 9,
                roomWall, Blocks.OAK_PLANKS);
        RoomListeningFixtureTest.shell(scene, partition, hallEnd, 64, hallRoof, -hallDepth, hallDepth,
                hallWalls[random.nextInt(hallWalls.length)], Blocks.STONE);
        int halfWidth = 1 + random.nextInt(3);
        int openingHeight = 2 + random.nextInt(3);
        int center = random.nextInt(-3, 4);
        for (int z = center - halfWidth; z <= center + halfWidth; z++) {
            for (int y = 65; y < 65 + openingHeight; y++) scene.put(partition, y, z, open ? Blocks.AIR : roomWall);
        }
        return scene;
    }

    /** 行格式为 32 项几何及连通特征，随后是逐时间格的六路能量。 */
    static void export(Path directory, String name, AcousticMlScene scene, BlockPos speaker, Vec3 ear,
            int rays, long traceSeed) throws IOException {
        if (probeStudy()) {
            exportProbes(directory, name, scene, speaker, ear);
            return;
        }
        var observation = new RoomLearningObservation(scene.world, speaker, ear);
        write(directory.resolve(name + "-input.f32"), observation.features(), observation.sparse());
        if (rays == 0) return;
        var bands = RoomReferenceConsensus.trace(scene.world, speaker, ear, RoomLearningObservation.SECONDS, rays, traceSeed);
        write(directory.resolve(name + "-target.f32"), new float[0], bands);
    }

    static boolean probeStudy() {
        return Boolean.parseBoolean(System.getenv("NCPB_REVERB_PROBE_STUDY"));
    }

    /** 按相同耳位重放观测。训练标签沿用已冻结的高采样数据。 */
    private static void exportProbes(Path directory, String name, AcousticMlScene scene, BlockPos speaker, Vec3 ear)
            throws IOException {
        var costs = new ArrayList<String>();
        costs.add("probe,reads,nanos");
        for (RoomSparseProbe probe : RoomSparseProbe.values()) {
            long before = scene.blockReads;
            long start = System.nanoTime();
            var observation = new RoomLearningObservation(scene.world, speaker, ear, probe);
            costs.add(probe.key + "," + (scene.blockReads - before) + "," + (System.nanoTime() - start));
            Path folder = directory.resolve(probe.key);
            Files.createDirectories(folder);
            write(folder.resolve(name + "-input.f32"), observation.features(), observation.sparse());
        }
        Files.write(directory.resolve(name + "-cost.csv"), costs);
    }

    static void write(Path path, float[] extra, double[][] bands) throws IOException {
        int bins = bands[0].length;
        var bytes = ByteBuffer.allocate(Float.BYTES * (extra.length + bands.length * bins)).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : extra) bytes.putFloat(value);
        for (int bin = 0; bin < bins; bin++) {
            for (double[] band : bands) bytes.putFloat((float) band[bin]);
        }
        Files.write(path, bytes.array());
    }

    /** 计时包含原版世界读取及全部低预算声路，使用与评估无关的场景。 */
    private static void timeObservation() {
        var scenes = new ArrayList<AcousticMlScene>();
        for (int i = 0; i < 24; i++) scenes.add(i % 2 == 0 ? coupled(82591 + i, i % 4 == 0)
                : new AcousticMlScene(i % 6, 82591 + i));
        var times = new long[72];
        var reads = new long[times.length];
        var currentTimes = new long[times.length];
        double checksum = 0;
        for (int run = -48; run < times.length; run++) {
            var scene = scenes.get(Math.floorMod(run, scenes.size()));
            int seat = Math.floorMod(run, 6);
            BlockPos source = scene.speaker(seat);
            Vec3 ear = scene.listener(seat);
            scene.blockReads = 0;
            long start = System.nanoTime();
            var probe = new RoomLearningObservation(scene.world, source, ear);
            long elapsed = System.nanoTime() - start;
            long blockReads = scene.blockReads;
            var current = new ListenerRoomAcoustics();
            var estimate = SpeakerRoomResponse.OPEN;
            long currentStart = System.nanoTime();
            for (int tick = 0; tick < 12; tick++) estimate = current.tick(scene.world, ear, 0);
            long currentElapsed = System.nanoTime() - currentStart;
            checksum += probe.features()[4] + probe.sparse()[0][15];
            checksum += estimate.gain();
            if (run < 0) continue;
            times[run] = elapsed;
            reads[run] = blockReads;
            currentTimes[run] = currentElapsed;
        }
        assertTrue(checksum > 0);
        Arrays.sort(times);
        Arrays.sort(reads);
        Arrays.sort(currentTimes);
        System.out.printf(Locale.ROOT, "ROOM_LEARNING_PROBE n=%d p50_us=%.1f p95_us=%.1f p95_reads=%d%n",
                times.length, times[36] / 1000.0, times[68] / 1000.0, reads[68]);
        System.out.printf(Locale.ROOT, "ROOM_LEARNING_CURRENT n=%d p50_us=%.1f p95_us=%.1f%n",
                currentTimes.length, currentTimes[36] / 1000.0, currentTimes[68] / 1000.0);
    }
}
