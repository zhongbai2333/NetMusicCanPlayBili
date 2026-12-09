package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 确认独立批次支持的晚期反射保留，并回归试听中发现的四个重复音。 */
class RoomReferenceConsensusTest {
    @Test
    void limitsAnIsolatedLateBurstWithoutMovingCorroboratedArrivals() {
        var input = new double[3][6][235];
        input[0][0][20] = 12;
        input[0][0][120] = 90;
        input[0][3][120] = 30;
        input[1][0][119] = 2;
        input[2][0][121] = 1;
        input[0][1][180] = 6;
        input[1][1][181] = 5;
        input[2][4][179] = 4;
        for (int bin = 195; bin < 220; bin++) input[0][2][bin] = 3;

        var combined = RoomReferenceConsensus.combine(input, new int[]{4, 4, 4});

        assertEquals(4, combined[0][20], 1e-12);
        assertEquals(8.0 / 3, combined[0][120] + combined[3][120], 1e-12);
        assertEquals(3, combined[0][120] / combined[3][120], 1e-12);
        assertEquals(2.0 / 3, combined[0][119], 1e-12);
        assertEquals(1.0 / 3, combined[0][121], 1e-12);
        assertEquals(5, combined[1][180] + combined[1][181] + combined[4][179], 1e-12);
        assertEquals(1, combined[2][205], 1e-12);
    }

    @Test
    void removesTheDominantUnconfirmedPeakInTheRecordedDoubleBend() throws Exception {
        PlatformBootstrap.init();
        int rays = 24_576;
        long seed = 537131L + 53 * 923L;
        var fixture = RoomRouteFixture.create(53, true);
        var baseline = new RoomListeningReference(fixture.source().getCenter(), fixture.ear(), Double.POSITIVE_INFINITY,
                RoomLearningObservation.SECONDS);
        baseline.trace(fixture.scene().world, fixture.source(), rays, seed);
        var fixed = RoomReferenceConsensus.trace(fixture.scene().world, fixture.source(), fixture.ear(),
                RoomLearningObservation.SECONDS, rays, seed);
        double rawPeak = energy(baseline.bands(), 151, 157);
        double fixedPeak = energy(fixed, 151, 157);
        double earlyRatio = energy(fixed, 6, 55) / energy(baseline.bands(), 6, 55);
        assertTrue(rawPeak > 8e-7);
        assertTrue(fixedPeak < rawPeak * .20, () -> "峰值应下降，原值 " + rawPeak + "，处理后 " + fixedPeak);
        assertEquals(1, earlyRatio, 1e-7);
        System.out.printf(Locale.ROOT, "ROOM_REFERENCE_CONSENSUS rays=%d peak_before=%.8g peak_after=%.8g early_ratio=%.4f%n",
                rays, rawPeak, fixedPeak, earlyRatio);

        String folder = System.getenv("NCPB_REFERENCE_CONSENSUS_OUTPUT");
        if (folder != null && !folder.isBlank()) {
            Path output = Path.of(folder);
            Files.createDirectories(output);
            RoomLearningDatasetTest.write(output.resolve("old-reference.f32"), new float[0], baseline.bands());
            RoomLearningDatasetTest.write(output.resolve("fixed-reference.f32"), new float[0], fixed);
        }
    }

    /** 以左闭右开时间格计算两耳三频带的能量总和。 */
    private static double energy(double[][] bands, int first, int last) {
        double sum = 0;
        for (var band : bands) {
            for (int bin = first; bin < last; bin++) sum += band[bin];
        }
        return sum;
    }
}
