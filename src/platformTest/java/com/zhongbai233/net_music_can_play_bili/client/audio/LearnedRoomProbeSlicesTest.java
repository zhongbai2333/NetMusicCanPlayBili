package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** 校验移动切片保留训练输入，并比较单次客户端刻的几何开销。 */
class LearnedRoomProbeSlicesTest {
    @Test
    void preservesModelFeaturesWithBoundedTickWork() throws Exception {
        PlatformBootstrap.init();
        String fixture = System.getenv("NCPB_REVERB_LEARNING_OUTPUT");
        ByteBuffer frozen = fixture == null ? null
                : ByteBuffer.wrap(Files.readAllBytes(Path.of(fixture, "crosscheck.f32"))).order(ByteOrder.LITTLE_ENDIAN);
        var source = new BlockPos(-1, 66, -5);
        var ear = new Vec3(1.5, 66.6, -.4);
        for (boolean open : new boolean[]{true, false}) {
            var scene = RoomListeningFixtureTest.fixedScene(open);
            float[] input = RoomProbeFeatures.encode(new RoomLearningObservation(scene.world, source, ear,
                    RoomProbeSampling.RESERVE_REVERSE));
            if (frozen != null) {
                var expected = new float[input.length];
                for (int i = 0; i < expected.length; i++) expected[i] = frozen.getFloat();
                frozen.position(frozen.position() + 40 * Float.BYTES);
                assertArrayEquals(expected, input, 2e-5f);
            }
            var whole = new long[120];
            var peak = new long[whole.length];
            long wholeReads = 0, peakReads = 0;
            for (int run = -80; run < whole.length; run++) {
                long reads = scene.blockReads;
                long start = System.nanoTime();
                var expected = new RoomLearningObservation(scene.world, source, ear, RoomProbeSampling.RESERVE_REVERSE);
                long wholeNanos = System.nanoTime() - start;
                wholeReads = scene.blockReads - reads;

                reads = scene.blockReads;
                start = System.nanoTime();
                float[] geometry = RoomLearningObservation.describeGeometry(scene.world, source, ear);
                var rays = new RoomProbeSampling.Reserved(source, ear, geometry[28] == 0);
                long maxNanos = System.nanoTime() - start;
                peakReads = scene.blockReads - reads;
                for (int slice = 0; slice < 4; slice++) {
                    reads = scene.blockReads;
                    start = System.nanoTime();
                    boolean done = rays.advance(scene.world, RoomProbeSampling.RESERVE);
                    maxNanos = Math.max(maxNanos, System.nanoTime() - start);
                    peakReads = Math.max(peakReads, scene.blockReads - reads);
                    assertEquals(slice == 3, done);
                }
                assertArrayEquals(RoomProbeFeatures.encode(expected), RoomProbeFeatures.encode(geometry, rays.bands()));
                assertTrue(peakReads < wholeReads);
                if (run >= 0) {
                    whole[run] = wholeNanos;
                    peak[run] = maxNanos;
                }
            }
            Arrays.sort(whole);
            Arrays.sort(peak);
            System.out.printf(Locale.ROOT, "ROOM_SLICE open=%s unsliced_p95_ms=%.3f sliced_peak_p95_ms=%.3f voxel_reads=%d→%d%n",
                    open, whole[113] / 1e6, peak[113] / 1e6, wholeReads, peakReads);
        }
    }

    @Test
    void suppressesSmallTailChangesAndKeepsAudibleChanges() {
        assertTrue(LearnedRoomReverb.similarTail(new float[]{0, .2f, 0, 0}, new float[]{0, .18f, 0, 0}));
        assertFalse(LearnedRoomReverb.similarTail(new float[]{0, .2f, 0, 0}, new float[]{0, .1f, 0, 0}));
        assertFalse(LearnedRoomReverb.similarTail(new float[]{0, .2f, 0, 0}, new float[]{0, 0, 0, .2f}));
    }
}
