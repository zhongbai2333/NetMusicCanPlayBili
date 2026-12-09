package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.media.audio.RoomListeningOpenAl;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 导出同一场景的生产脉冲响应及两个独立离线采样批次，供固定直达声的盲听使用。 */
@EnabledIfEnvironmentVariable(named = "NCPB_REVERB_LISTENING_OUTPUT", matches = ".+")
class RoomListeningFixtureTest {
    @Test
    void exportCoupledRoomAndSealedRoomReferences() throws IOException {
        PlatformBootstrap.init();
        var destination = Path.of(System.getenv("NCPB_REVERB_LISTENING_OUTPUT"));
        Files.createDirectories(destination);

        var scene = fixedScene(true);
        var speaker = new BlockPos(-1, 66, -5);
        var source = Vec3.atCenterOf(speaker);
        var ear = new Vec3(1.5, 66.6, -.4);
        var search = new SpeakerReflectionSearch(scene.world, speaker, ear, true);
        int slices = 0;
        while (!search.advance(128, 4)) assertTrue(++slices < 200);
        var reflections = search.result();
        assertTrue(reflections.size() >= 3);

        int rate = 48000;
        int samples = 256 * 460;
        int impulse = 256 * 12;
        var dry = RoomListeningOpenAl.capture(source, ear, List.of(), SpeakerRoomResponse.OPEN, samples, rate, impulse);
        var common = RoomListeningOpenAl.capture(source, ear, reflections, SpeakerRoomResponse.OPEN, samples, rate, impulse);
        int arrival = peak(dry);
        assertTrue(Math.abs(arrival - impulse) < 256);
        assertTrue(differenceEnergy(dry, common, (arrival + 48) * 2) > 1e-6);
        writePcm(destination.resolve("common.f32"), common, arrival);
        try (var metadata = Files.newBufferedWriter(destination.resolve("scene.csv"))) {
            metadata.write("condition,rt60_low_s,rt60_mid_s,rt60_high_s,predelay_s,gain,portal_midband_early_share,portal_midband_late_share\n");
            for (String condition : List.of("open", "sealed")) {
                boolean open = condition.equals("open");
                aperture(scene, open);
                var response = response(scene, ear);
                var wet = RoomListeningOpenAl.capture(source, ear, List.of(), response, samples, rate, impulse);
                assertEquals(arrival, peak(wet));
                for (int i = 0; i < wet.length; i++) wet[i] -= dry[i];
                assertTrue(differenceEnergy(wet, new float[wet.length], (arrival + 2400) * 2) > 1e-10);
                writePcm(destination.resolve(condition + "-efx.f32"), wet, arrival);

                var a = new RoomListeningReference(source, ear, 4, 2.35);
                var b = new RoomListeningReference(source, ear, 4, 2.35);
                a.trace(scene.world, speaker, 65_536, 475703L);
                b.trace(scene.world, speaker, 65_536, 912431L);
                writeHistogram(destination.resolve(condition + "-reference.csv"), a, b);
                double earlyShare = portalShare(a, b, 8, 20);
                double lateShare = portalShare(a, b, 35, 65);
                if (open) {
                    assertTrue(lateShare > earlyShare);
                    assertTrue(lateShare > .25);
                } else {
                    assertEquals(0, earlyShare);
                    assertEquals(0, lateShare);
                }
                metadata.write(String.format(Locale.ROOT, "%s,%.7f,%.7f,%.7f,%.7f,%.7f,%.7f,%.7f%n", condition,
                        response.lowSeconds(), response.midSeconds(), response.highSeconds(), response.predelay(),
                        response.gain(), earlyShare, lateShare));
            }
        }
    }

    /** 上一轮盲听场景，供检测留出样本复用。 */
    static AcousticMlScene fixedScene(boolean open) {
        var scene = new AcousticMlScene();
        shell(scene, -3, 3, 64, 69, -10, 9, Blocks.WHITE_WOOL, Blocks.OAK_PLANKS);
        shell(scene, 3, 30, 64, 77, -14, 14, Blocks.COBBLESTONE, Blocks.STONE);
        aperture(scene, open);
        return scene;
    }

    /** 房间由完整的六面方块壳体构成，装修材质固定。 */
    static void shell(AcousticMlScene scene, int minX, int maxX, int minY, int maxY,
            int minZ, int maxZ, Block wall, Block floor) {
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                scene.put(x, minY, z, floor);
                scene.put(x, maxY, z, wall);
                if (x == minX || x == maxX || z == minZ || z == maxZ) {
                    for (int y = minY + 1; y < maxY; y++) scene.put(x, y, z, wall);
                }
            }
        }
    }

    private static void aperture(AcousticMlScene scene, boolean open) {
        for (int z = -2; z <= 2; z++) {
            for (int y = 65; y <= 67; y++) scene.put(3, y, z, open ? Blocks.AIR : Blocks.WHITE_WOOL);
        }
    }

    /** 在固定耳位运行生产 32 方向估算器，直至参数稳定。 */
    private static SpeakerRoomResponse response(AcousticMlScene scene, Vec3 ear) {
        var room = new ListenerRoomAcoustics();
        var result = SpeakerRoomResponse.OPEN;
        for (int tick = 0; tick < 160; tick++) result = room.tick(scene.world, ear, tick * 50_000_000L);
        return result;
    }

    private static int peak(float[] pcm) {
        int peak = 0;
        for (int i = 1; i < pcm.length; i++) {
            if (Math.abs(pcm[i]) > Math.abs(pcm[peak])) peak = i;
        }
        return peak / 2;
    }

    private static double differenceEnergy(float[] a, float[] b, int start) {
        double energy = 0;
        for (int i = start; i < a.length; i++) {
            double delta = a[i] - b[i];
            energy += delta * delta;
        }
        return energy;
    }

    /** 截去回环启动的静音，把第零样本和离线参考的直达时间对齐。 */
    private static void writePcm(Path file, float[] pcm, int firstFrame) throws IOException {
        var output = ByteBuffer.allocate((pcm.length - firstFrame * 2) * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = firstFrame * 2; i < pcm.length; i++) output.putFloat(pcm[i]);
        Files.write(file, output.array());
    }

    private static double portalShare(RoomListeningReference a, RoomListeningReference b, int start, int end) {
        double portal = 0;
        double total = 0;
        for (int bin = start; bin < end; bin++) {
            portal += a.viaHall()[1][bin] + a.viaHall()[4][bin] + b.viaHall()[1][bin] + b.viaHall()[4][bin];
            total += a.bands()[1][bin] + a.bands()[4][bin] + b.bands()[1][bin] + b.bands()[4][bin];
        }
        return total == 0 ? 0 : portal / total;
    }

    /** 输出两个独立批次，保留足够数据检验高采样参考的稳定性。 */
    private static void writeHistogram(Path path, RoomListeningReference a, RoomListeningReference b) throws IOException {
        try (BufferedWriter output = Files.newBufferedWriter(path)) {
            output.write("seconds,a_left_low,a_left_mid,a_left_high,a_right_low,a_right_mid,a_right_high,"
                    + "b_left_low,b_left_mid,b_left_high,b_right_low,b_right_mid,b_right_high\n");
            for (int bin = 0; bin < a.bands()[0].length; bin++) {
                output.write(String.format(Locale.ROOT, "%.4f", (bin + .5) * RoomListeningReference.BIN_SECONDS));
                for (double[][] batch : List.of(a.bands(), b.bands())) {
                    for (double[] band : batch) {
                        output.write(",");
                        output.write(Double.toString(band[bin]));
                    }
                }
                output.newLine();
            }
        }
    }
}
