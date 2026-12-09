package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 用密集的同算法采样比较小模型与稀疏采样的晚期混响估算。 */
class AcousticMlRoomBenchmarkTest {
    /** 生产采样器内已有的路径统计，不从额外的几何读取获取特征。 */
    private final VarHandle flights = field("flights", int.class);
    /** 折返次数用于区分泄漏向室外的方向。 */
    private final VarHandle returns = field("returns", int.class);
    /** 所有已命中传播段长的总和。 */
    private final VarHandle distance = field("distance", double.class);
    /** 各频带材质保留率统计。 */
    private final List<VarHandle> retention =
            List.of(field("retainedLow", double.class), field("retainedMid", double.class), field("retainedHigh", double.class));
    /** 生产拟合使用的三频带时间能量格。 */
    private final VarHandle energy = field("energy", double[][].class);
    /** 真实命中过至少三次的射线留给尾音的能量。 */
    private final VarHandle lateEnergy = field("lateEnergy", double.class);
    /** 各时间格纳入统计的方向数。 */
    private final VarHandle observed = field("observed", int[].class);

    @Test
    void compareSparseAndCurrentSamplingWithLearnedLateReverb() {
        PlatformBootstrap.init();
        var budgets = List.of(12, 24, 32);
        var inputs = List.of(new ArrayList<float[]>(), new ArrayList<float[]>(), new ArrayList<float[]>());
        var targets = List.of(new ArrayList<float[]>(), new ArrayList<float[]>(), new ArrayList<float[]>());
        for (int map = 0; map < 72; map++) {
            var scene = new AcousticMlScene(map % 6, 13237L + map * 133L);
            for (int seat = 0; seat < 4; seat++) {
                Vec3 ear = scene.listener(seat);
                var reference = sample(scene, ear, 512);
                for (int budget = 0; budget < budgets.size(); budget++) {
                    addExample(sample(scene, ear, budgets.get(budget)), reference, inputs.get(budget), targets.get(budget));
                }
            }
        }
        var models = new ArrayList<AcousticTinyMlp>();
        for (int i = 0; i < budgets.size(); i++) models.add(train(inputs.get(i), targets.get(i)));
        System.out.printf(Locale.ROOT, "ROOM train_maps=72 train_ears=%d hidden=16 reference_rays=512%n", inputs.getFirst().size());
        var scenes = new ArrayList<AcousticMlScene>();
        for (int map = 0; map < 36; map++) {
            int family = map < 24 ? map % 6 : 6;
            scenes.add(new AcousticMlScene(family, 563141L + map * 193L));
        }
        compare("heldout", scenes.subList(0, 24), budgets, models);
        compare("unseen_cave", scenes.subList(24, scenes.size()), budgets, models);
        compareDoors(budgets, models);
        timing(scenes, budgets, models);
    }

    private static VarHandle field(String name, Class<?> type) {
        try {
            return MethodHandles.privateLookupIn(ListenerRoomAcoustics.class, MethodHandles.lookup())
                    .findVarHandle(ListenerRoomAcoustics.class, name, type);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }

    /** 一次采样是完整的方向扫掠，仍按生产每片 16 段传播更新。 */
    private float[] sample(AcousticMlScene scene, Vec3 listener, int rays) {
        var estimator = rays == 32 ? new ListenerRoomAcoustics() : new ListenerRoomAcoustics(rays);
        var response = sweep(scene, listener, rays, estimator);
        var result = new float[22];
        result[0] = response.lowSeconds() / 4;
        result[1] = response.midSeconds() / 4;
        result[2] = response.highSeconds() / 4;
        result[3] = response.predelay() / .09f;
        result[4] = response.gain() / .42f;
        if (rays > 32) return result;
        int hits = (int) returns.get(estimator);
        int segments = (int) flights.get(estimator);
        result[5] = segments / (rays * 6f);
        result[6] = hits / (float) segments;
        result[7] = (float) ((double) distance.get(estimator) / (Math.max(1, hits) * 56));
        for (int band = 0; band < 3; band++) result[8 + band] = (float) ((double) retention.get(band).get(estimator) / segments);
        var energyBins = (double[][]) energy.get(estimator);
        var counts = (int[]) observed.get(estimator);
        int offset = 11;
        for (int bin : new int[]{2, 5, 10}) {
            for (int band = 0; band < 3; band++) result[offset++] = (float) (energyBins[band][bin] / rays);
        }
        result[offset++] = counts[10] / (float) rays;
        result[offset] = (double) lateEnergy.get(estimator) > 0 ? 1 : 0;
        return result;
    }

    private static void addExample(float[] input, float[] reference, List<float[]> features, List<float[]> targets) {
        float[] residual = new float[5];
        for (int i = 0; i < residual.length; i++) residual[i] = reference[i] - input[i];
        features.add(input);
        targets.add(residual);
    }

    private static AcousticTinyMlp train(List<float[]> features, List<float[]> targets) {
        var model = new AcousticTinyMlp(features.getFirst().length, 16, 5, 152);
        model.fit(features, targets, 152);
        return model;
    }

    /** 有物理门槛的分支仅在实际探测到晚期返回后启用残差。 */
    private static float[] correct(float[] input, AcousticTinyMlp model, boolean requireLateReturn) {
        if (requireLateReturn && input[input.length - 1] == 0) return Arrays.copyOf(input, 5);
        var output = model.predict(input);
        for (int i = 0; i < output.length; i++) output[i] = Math.clamp(input[i] + output[i], 0, 1);
        for (int band = 0; band < 3; band++) output[band] = Math.max(.025f, output[band]);
        if (output[4] < .012f / .42f) {
            Arrays.fill(output, 0, 3, .025f);
            output[3] = output[4] = 0;
        }
        return output;
    }

    private static List<String> methodNames(List<Integer> budgets) {
        var names = new ArrayList<String>();
        for (int rays : budgets) {
            names.add(Integer.toString(rays));
            names.add(rays + "_mlp");
            names.add(rays + "_mlp_gated");
        }
        return names;
    }

    private float[][] predictAll(AcousticMlScene scene, Vec3 ear, List<Integer> budgets, List<AcousticTinyMlp> models) {
        var outputs = new float[budgets.size() * 3][];
        for (int i = 0; i < budgets.size(); i++) {
            float[] input = sample(scene, ear, budgets.get(i));
            outputs[i * 3] = input;
            outputs[i * 3 + 1] = correct(input, models.get(i), false);
            outputs[i * 3 + 2] = correct(input, models.get(i), true);
        }
        return outputs;
    }

    /** 报告参考有尾音时的衰减误差，并单独检查露天误出尾音。 */
    private void compare(String split, List<AcousticMlScene> maps, List<Integer> budgets, List<AcousticTinyMlp> models) {
        var names = methodNames(budgets);
        var error = new double[names.size()][5];
        var wetError = new int[names.size()][2];
        int queries = 0;
        int wetReference = 0;
        double convergenceMs = 0;
        int convergenceCount = 0;
        for (var scene : maps) {
            for (int seat = 0; seat < 6; seat++) {
                Vec3 ear = scene.listener(seat);
                float[] truth = sample(scene, ear, 512);
                boolean wet = truth[4] > 0;
                if (wet) wetReference++;
                if (seat == 0) {
                    float[] denser = sample(scene, ear, 1024);
                    if (wet && denser[4] > 0) {
                        for (int band = 0; band < 3; band++) convergenceMs += Math.abs(denser[band] - truth[band]) * 4000;
                        convergenceCount++;
                    }
                }
                float[][] outputs = predictAll(scene, ear, budgets, models);
                for (int method = 0; method < outputs.length; method++) {
                    var actual = outputs[method];
                    if (wet && actual[4] == 0) wetError[method][0]++;
                    if (!wet && actual[4] > 0) wetError[method][1]++;
                    if (wet) {
                        for (int j = 0; j < 4; j++) error[method][j] += Math.abs(truth[j] - actual[j]);
                    }
                    error[method][4] += Math.abs(truth[4] - actual[4]);
                }
                queries++;
            }
        }
        assertTrue(wetReference > 0);
        if (split.equals("heldout")) assertTrue(queries - wetReference >= 6);
        assertTrue(convergenceCount > 0);
        System.out.printf(Locale.ROOT, "ROOM %s queries=%d wet=%d teacher_512_1024_rt60_mae_ms=%.1f teacher_pairs=%d%n",
                split, queries, wetReference, convergenceMs / (3 * convergenceCount), convergenceCount);
        for (int method = 0; method < names.size(); method++) {
            double[] e = error[method];
            System.out.printf(Locale.ROOT, "ROOM %s %s rt60_mae_ms=%.1f,%.1f,%.1f predelay_mae_ms=%.1f wet_gain_mae=%.5f false_dry=%d false_wet=%d%n",
                    split, names.get(method), e[0] * 4000 / wetReference, e[1] * 4000 / wetReference,
                    e[2] * 4000 / wetReference, e[3] * 90 / wetReference, e[4] * .42 / queries,
                    wetError[method][0], wetError[method][1]);
        }
    }

    /** 在同一场景切换门板，比较尾音目标的变化量。 */
    private void compareDoors(List<Integer> budgets, List<AcousticTinyMlp> models) {
        var names = methodNames(budgets);
        var errors = new double[names.size()][2];
        int changes = 0;
        int comparisons = 0;
        for (int map = 0; map < 12; map++) {
            var scene = new AcousticMlScene(2, 762371L + map * 113L);
            scene.doorway(-2, -2, false);
            for (int seat = 0; seat < 4; seat++) {
                Vec3 ear = new Vec3(.3 + seat * .2, 65.55, seat < 2 ? -2.35 : -.65);
                float[][][] values = new float[2][][];
                float[][] reference = new float[2][];
                for (int state = 0; state < values.length; state++) {
                    scene.doorway(0, -2, state == 0);
                    values[state] = predictAll(scene, ear, budgets, models);
                    reference[state] = sample(scene, ear, 512);
                }
                float refDecay = reference[1][1] - reference[0][1];
                float refWet = reference[1][4] - reference[0][4];
                if (Math.abs(refDecay) > .025 || Math.abs(refWet) * .42 > .01) changes++;
                for (int method = 0; method < names.size(); method++) {
                    errors[method][0] += Math.abs(values[1][method][1] - values[0][method][1] - refDecay);
                    errors[method][1] += Math.abs(values[1][method][4] - values[0][method][4] - refWet);
                }
                comparisons++;
            }
        }
        assertEquals(48, comparisons);
        for (int method = 0; method < names.size(); method++) {
            System.out.printf(Locale.ROOT, "ROOM doors %s pairs=%d substantial_reference_changes=%d delta_mid_rt60_mae_ms=%.1f delta_gain_mae=%.5f%n",
                    names.get(method), comparisons, changes, errors[method][0] * 4000 / comparisons, errors[method][1] * .42 / comparisons);
        }
    }

    /** 测一轮完成估计的耗时，纯算法分支省去为模型提取特征的步骤。 */
    private void timing(List<AcousticMlScene> scenes, List<Integer> budgets, List<AcousticTinyMlp> models) {
        var names = methodNames(budgets);
        int runs = scenes.size() * 4;
        var nanos = new long[names.size()][runs * 3];
        var reads = new long[names.size()][runs * 3];
        double checksum = 0;
        for (int pass = -2; pass < 3; pass++) {
            for (int query = 0; query < runs; query++) {
                var scene = scenes.get(query / 4);
                Vec3 ear = scene.listener(query % 4);
                for (int offset = 0; offset < names.size(); offset++) {
                    int method = Math.floorMod(offset + query + pass, names.size());
                    int rays = budgets.get(method / 3);
                    scene.blockReads = 0;
                    long start = System.nanoTime();
                    checksum += method % 3 == 0 ? production(scene, ear, rays).gain() / .42f
                            : correct(sample(scene, ear, rays), models.get(method / 3), method % 3 == 2)[4];
                    long elapsed = System.nanoTime() - start;
                    if (pass < 0) continue;
                    int index = pass * runs + query;
                    nanos[method][index] = elapsed;
                    reads[method][index] = scene.blockReads;
                }
            }
        }
        assertTrue(checksum > 0);
        for (int method = 0; method < names.size(); method++) {
            Arrays.sort(nanos[method]);
            Arrays.sort(reads[method]);
            int size = nanos[method].length;
            System.out.printf(Locale.ROOT, "ROOM timing %s n=%d p50_us=%.1f p95_us=%.1f p50_block_reads=%d p95_block_reads=%d%n",
                    names.get(method), size, nanos[method][size / 2] / 1000.0, nanos[method][size * 95 / 100] / 1000.0,
                    reads[method][size / 2], reads[method][size * 95 / 100]);
        }
    }

    private SpeakerRoomResponse production(AcousticMlScene scene, Vec3 listener, int rays) {
        var estimator = rays == 32 ? new ListenerRoomAcoustics() : new ListenerRoomAcoustics(rays);
        return sweep(scene, listener, rays, estimator);
    }

    /** 两条计时路径使用相同的分片循环和结束条件。 */
    private SpeakerRoomResponse sweep(AcousticMlScene scene, Vec3 listener, int rays, ListenerRoomAcoustics estimator) {
        var response = SpeakerRoomResponse.OPEN;
        for (int segments = 0; segments < rays * 6; segments += 16) {
            int checked = (int) flights.get(estimator);
            response = estimator.tick(scene.world, listener, 0);
            if ((int) flights.get(estimator) == checked) break;
        }
        return response;
    }
}
