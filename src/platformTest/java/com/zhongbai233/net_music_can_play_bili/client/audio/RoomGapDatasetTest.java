package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 扩充开放混响的训练数据，并用独立采样批次重算原来的留出地图。 */
@EnabledIfEnvironmentVariable(named = "NCPB_REVERB_GAP_OUTPUT", matches = ".+")
class RoomGapDatasetTest {
    @Test
    void exportNewLayoutsAndIndependentReferences() throws Exception {
        PlatformBootstrap.init();
        Path output = Path.of(System.getenv("NCPB_REVERB_GAP_OUTPUT"));
        Files.createDirectories(output);
        var maps = new ArrayList<Callable<List<String>>>();
        for (int index = 60; index < 132; index++) {
            int map = index;
            String split = map < 104 ? "gap-train" : map < 116 ? "gap-validation" : "gap-test";
            maps.add(() -> RoomConnectivityStudyTest.synthetic(output, map, split, split.equals("gap-train") ? 16_384 : 32_768));
        }
        if (!RoomLearningDatasetTest.probeStudy()) {
            for (int index = 44; index < 60; index++) {
                int map = index;
                maps.add(() -> {
                    rereference(output, map);
                    return List.of();
                });
            }
        }
        var routes = new ArrayList<String>();
        routes.add("id,split,kind,condition,reference_rays,map,step,route,proof_active,proof_reads,proof_nanos,extra_nanos");
        try (var workers = Executors.newFixedThreadPool(5)) {
            for (var result : workers.invokeAll(maps)) routes.addAll(result.get());
        }
        assertEquals(145, routes.size());
        Files.write(output.resolve("routes.csv"), routes);
        var manifest = routes.stream().map(row -> String.join(",", List.of(row.split(",")).subList(0, 7))).toList();
        Files.write(output.resolve("manifest.csv"), manifest);
    }

    /** 先从两个独立种子估计参考的不确定度，强反射示例再增加一批。 */
    private static void rereference(Path output, int map) throws IOException {
        var fixture = RoomRouteFixture.create(map, true);
        for (int batch = 0; batch < (map == 53 ? 3 : 2); batch++) {
            var reference = RoomReferenceConsensus.trace(fixture.scene().world, fixture.source(), fixture.ear(),
                    RoomLearningObservation.SECONDS, 65_536, 16_804_831L + map * 913_787L + batch * 4_103_231L);
            RoomLearningDatasetTest.write(output.resolve("acoustic-route-" + map + "-resample-" + batch + ".f32"),
                    new float[0], reference);
        }
    }
}
