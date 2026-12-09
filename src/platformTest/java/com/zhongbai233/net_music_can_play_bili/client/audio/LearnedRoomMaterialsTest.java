package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.media.audio.LearnedRoomEnvelope;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 同尺寸、同耳位的全羊毛与硬表面大厅对照。 */
class LearnedRoomMaterialsTest {
    @Test
    void compareLargeWoolAndStoneRooms() throws Exception {
        PlatformBootstrap.init();
        var model = new LearnedRoomEnvelope();
        var source = new BlockPos(-11, 66, -13);
        for (var ear : new Vec3[]{new Vec3(1.5, 66.6, 1.5), new Vec3(12.5, 66.6, 10.5)}) {
            var wool = measure(model, source, ear, Blocks.WHITE_WOOL);
            var stone = measure(model, source, ear, Blocks.STONE);
            System.out.printf(Locale.ROOT,
                    "WOOL_HALL ear=%s model_wool=%.8g model_stone=%.8g teacher_wool=%.8g teacher_stone=%.8g model_after_250ms_wool=%.8g model_after_250ms_stone=%.8g teacher_after_250ms_wool=%.8g teacher_after_250ms_stone=%.8g%n",
                    ear, wool.model(), stone.model(), wool.teacher(), stone.teacher(),
                    wool.modelLate(), stone.modelLate(), wool.teacherLate(), stone.teacherLate());
            assertTrue(stone.teacher() > wool.teacher());
            assertTrue(wool.model() < .5 * stone.model(), "羊毛房和石房的预测湿声必须保留可听的电平差");
            assertTrue(wool.modelLate() < .5 * stone.modelLate(), "羊毛房的后半段尾音应当更弱");
        }
    }

    private record Energy(double model, double teacher, double modelLate, double teacherLate) {}

    private static Energy measure(LearnedRoomEnvelope model, BlockPos source, Vec3 ear, Block material) {
        var scene = new AcousticMlScene();
        RoomListeningFixtureTest.shell(scene, -15, 15, 64, 79, -20, 20, material, material);
        var observation = new RoomLearningObservation(scene.world, source, ear, RoomProbeSampling.RESERVE_REVERSE);
        float[] impulse = model.impulse(RoomProbeFeatures.encode(observation));
        var teacher = RoomReferenceConsensus.trace(scene.world, source, ear, RoomLearningObservation.SECONDS, 16_384, 228236);
        double modelPower = 0, modelLate = 0, teacherPower = 0, teacherLate = 0;
        for (int i = 0; i < impulse.length; i++) {
            double power = impulse[i] * (double) impulse[i];
            modelPower += power;
            if (i >= 24_000) modelLate += power;
        }
        for (var band : teacher) {
            for (int i = 6; i < band.length; i++) {
                double power = 480 * band[i] * (i == 6 ? .25 : 1);
                teacherPower += power;
                if (i >= 25) teacherLate += power;
            }
        }
        return new Energy(modelPower, teacherPower, modelLate, teacherLate);
    }
}
