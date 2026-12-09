package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.media.audio.RoomEnvelopeBudgetAudio;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 在同一 JVM、同一场景及相同卷积准备条件下测量参考与小模型。 */
@EnabledIfEnvironmentVariable(named = "NCPB_REVERB_BUDGET_OUTPUT", matches = ".+")
class RoomReverbBudgetBenchmarkTest {
    @Test
    void measureEndToEndControlAndPreparationCosts() throws Exception {
        PlatformBootstrap.init();
        Path output = Path.of(System.getenv("NCPB_REVERB_BUDGET_OUTPUT"));
        Files.createDirectories(output);
        Path model = Path.of(System.getenv("NCPB_REVERB_BUDGET_MODEL"));
        var audio = new RoomEnvelopeBudgetAudio(model);
        Path shorterModel = Path.of(System.getenv("NCPB_REVERB_BUDGET_MODEL_64"));
        var shorter = new RoomEnvelopeBudgetAudio(shorterModel);
        boolean tailOnly = Boolean.parseBoolean(System.getenv("NCPB_REVERB_BUDGET_TAIL_ONLY"));
        verifyFixtureFeatures(model, audio, RoomSparseProbe.RESERVE_REVERSE);
        verifyFixtureFeatures(shorterModel, shorter, RoomSparseProbe.RESERVE_REVERSE_64);

        var cases = new ArrayList<RoomRegionPose>();
        for (int index : new int[]{44, 45, 47, 49, 53, 56, 57, 59}) {
            var room = RoomRouteFixture.create(index, true);
            cases.add(new RoomRegionPose("acoustic-route-" + index, "acoustic-route-" + index, room.scene(), room.source(),
                    room.ear(), false, 24_576, 537131L + index * 923L, 0, room.min(), room.max()));
        }
        String region = System.getenv("NCPB_REVERB_BUDGET_REGION");
        if (region != null) {
            cases.addAll(RoomNaturalRegion.poses(Path.of(region), "benchmark", "world", 2));
        }

        for (int i = 0; i < 180; i++) model(audio, cases.get(i % cases.size()), RoomSparseProbe.RESERVE_REVERSE);
        for (int i = 0; i < 24; i++) model(shorter, cases.get(i % cases.size()), RoomSparseProbe.RESERVE_REVERSE_64);
        if (!tailOnly) {
            for (int i = 0; i < 3; i++) reference(audio, cases.get(i), 65_536);
        }

        var rows = new ArrayList<String>();
        rows.add("case,group,method,rays,geometry_ns,inference_ns,prepare_ns,block_reads,sealed");
        var limits = new ArrayList<String>();
        limits.add("case,method,fraction,frames,prepare_ns,block_ns,relative_difference");
        for (var sample : cases) {
            if (!tailOnly) {
                rows.add(reference(audio, sample, 24_576));
                rows.add(reference(audio, sample, 65_536));
            }
            for (int run = 0; run < 10; run++) {
                if ((run & 1) == 0) rows.add(model(shorter, sample, RoomSparseProbe.RESERVE_REVERSE_64));
                rows.add(model(audio, sample, RoomSparseProbe.RESERVE_REVERSE));
                if ((run & 1) != 0) rows.add(model(shorter, sample, RoomSparseProbe.RESERVE_REVERSE_64));
            }
            for (var probe : new RoomSparseProbe[]{RoomSparseProbe.RESERVE_REVERSE, RoomSparseProbe.RESERVE_REVERSE_64}) {
                var observation = new RoomLearningObservation(sample.scene().world, sample.speaker(), sample.ear(), probe);
                var work = probe == RoomSparseProbe.RESERVE_REVERSE ? audio : shorter;
                float[] controls = work.estimate(RoomProbeFeatures.encode(observation));
                for (double fraction : new double[]{0, 1e-5, 1e-4}) {
                    long start = System.nanoTime();
                    int frames = work.prepare(controls, fraction);
                    long elapsed = System.nanoTime() - start;
                    long blockNanos = work.renderBlockMedian();
                    double difference = fraction == 0 ? 0 : work.relativeTailDifference(controls, fraction);
                    assertTrue(Double.isFinite(difference) && difference < .002);
                    limits.add(String.format(Locale.ROOT, "%s,%s,%.8g,%d,%d,%d,%.8g",
                            sample.id(), probe.key, fraction, frames, elapsed, blockNanos, difference));
                }
            }
        }
        Files.write(output.resolve("timings.csv"), rows);
        Files.write(output.resolve("tail-budget.csv"), limits);
    }

    /** 从实际方块生成输入，再用 Python 冻结夹具核对 72 项特征以及模型输出。 */
    private static void verifyFixtureFeatures(Path model, RoomEnvelopeBudgetAudio audio, RoomSparseProbe probe) throws Exception {
        var expected = ByteBuffer.wrap(Files.readAllBytes(model.resolve("crosscheck.f32"))).order(ByteOrder.LITTLE_ENDIAN);
        for (boolean open : new boolean[]{true, false}) {
            var scene = RoomListeningFixtureTest.fixedScene(open);
            var observation = new RoomLearningObservation(scene.world, new BlockPos(-1, 66, -5),
                    new Vec3(1.5, 66.6, -.4), probe);
            float[] actual = RoomProbeFeatures.encode(observation);
            var inputs = new float[actual.length];
            var outputs = new float[40];
            for (int i = 0; i < inputs.length; i++) inputs[i] = expected.getFloat();
            for (int i = 0; i < outputs.length; i++) outputs[i] = expected.getFloat();
            assertArrayEquals(inputs, actual, 2e-5f);
            assertArrayEquals(outputs, audio.estimate(actual), 2e-4f);
        }
    }

    private static String model(RoomEnvelopeBudgetAudio audio, RoomRegionPose pose, RoomSparseProbe probe) {
        long reads = pose.scene().blockReads;
        long start = System.nanoTime();
        var observation = new RoomLearningObservation(pose.scene().world, pose.speaker(), pose.ear(), probe);
        boolean sealed = observation.features()[28] == 0 && observation.features()[29] == 0
                && !hasLateReturn(observation.sparse())
                && new RoomAirConnectivity(pose.scene().world, pose.min(), pose.max(), 3200)
                        .between(pose.speaker(), BlockPos.containing(pose.ear())) == RoomAirRoute.SEALED;
        float[] input = RoomProbeFeatures.encode(observation);
        long measured = System.nanoTime();
        float[] controls = audio.estimate(input);
        long inferred = System.nanoTime();
        audio.prepare(controls, 0);
        long prepared = System.nanoTime();
        assertTrue(Float.isFinite(controls[0]));
        return row(pose, probe.key, probe == RoomSparseProbe.RESERVE_REVERSE_64 ? 64 : 96,
                measured - start, inferred - measured, prepared - inferred, pose.scene().blockReads - reads, sealed);
    }

    private static String reference(RoomEnvelopeBudgetAudio audio, RoomRegionPose pose, int rays) {
        long reads = pose.scene().blockReads;
        long start = System.nanoTime();
        var profile = RoomReferenceConsensus.trace(pose.scene().world, pose.speaker(), pose.ear(),
                RoomLearningObservation.SECONDS, rays, pose.seed());
        float[] controls = RoomProbeFeatures.controls(profile);
        long measured = System.nanoTime();
        audio.prepare(controls, 0);
        long prepared = System.nanoTime();
        return row(pose, "reference", rays, measured - start, 0, prepared - measured, pose.scene().blockReads - reads, false);
    }

    private static boolean hasLateReturn(double[][] bands) {
        for (var band : bands) {
            for (int i = 6; i < band.length; i++) if (band[i] > 0) return true;
        }
        return false;
    }

    private static String row(RoomRegionPose pose, String method, int rays, long geometry, long inference, long prep,
            long reads, boolean sealed) {
        String group = pose.id().startsWith("world-") ? (pose.cave() ? "cave" : "surface") : "rooms";
        return String.format(Locale.ROOT, "%s,%s,%s,%d,%d,%d,%d,%d,%s",
                pose.id(), group, method, rays, geometry, inference, prep, reads, sealed);
    }
}
