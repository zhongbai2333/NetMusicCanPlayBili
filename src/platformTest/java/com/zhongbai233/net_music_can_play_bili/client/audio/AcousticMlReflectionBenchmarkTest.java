package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 比较早期反射直接判定、候选排序和部分验证后的残差修正。 */
class AcousticMlReflectionBenchmarkTest {
    /** 读取生产搜索已生成的候选，仅用于实验侧复用，不计入训练标签。 */
    private final VarHandle candidates = field(SpeakerReflectionSearch.class, "candidates", ArrayDeque.class);
    /** 复用生产搜索在零射线预算时已经取出的首个候选。 */
    private final VarHandle probe = field(SpeakerReflectionSearch.class, "probe", SpeakerReflectionProbe.class);
    /** 提取该候选的几何路径。 */
    private final VarHandle path = field(SpeakerReflectionProbe.class, "path", SpeakerReflection.class);

    @Test
    void compareRouteReplacementRankingAndPostProcessing() {
        PlatformBootstrap.init();
        var trainFeatures = new ArrayList<float[]>();
        var trainTargets = new ArrayList<float[]>();
        var postFeatures = new ArrayList<float[]>();
        var postTargets = new ArrayList<float[]>();
        for (int map = 0; map < 66; map++) {
            var scene = new AcousticMlScene(map % 6, 32051L + map * 73L);
            for (int seat = 0; seat < 6; seat++) {
                BlockPos source = scene.speaker(seat);
                for (var candidate : collect(scene, source, scene.listener(seat))) {
                    float[] truth = bands(exact(scene, source, candidate, new Long2ObjectOpenHashMap<>()));
                    addExample(features(scene, source, candidate, false), truth, trainFeatures, trainTargets);
                    addExample(features(scene, source, candidate, true), truth, postFeatures, postTargets);
                }
            }
        }
        assertTrue(trainFeatures.size() > 500);
        var replacement = new AcousticTinyMlp(trainFeatures.getFirst().length, 24, 3, 125);
        var post = new AcousticTinyMlp(postFeatures.getFirst().length, 24, 3, 125);
        replacement.fit(trainFeatures, trainTargets, 748);
        post.fit(postFeatures, postTargets, 748);
        System.out.printf(Locale.ROOT, "EARLY train_maps=66 train_candidates=%d hidden=24%n", trainFeatures.size());

        var scenes = new ArrayList<AcousticMlScene>();
        for (int map = 0; map < 36; map++) {
            int family = map < 24 ? map % 6 : 6;
            scenes.add(new AcousticMlScene(family, 901601L + map * 131L));
        }
        evaluate("heldout", scenes.subList(0, 24), replacement, post, false);
        evaluate("unseen_cave", scenes.subList(24, scenes.size()), replacement, post, false);

        var doors = new ArrayList<AcousticMlScene>();
        for (int map = 0; map < 12; map++) doors.add(new AcousticMlScene(2, 983101L + map * 83L));
        evaluate("doors_open_then_closed", doors, replacement, post, true);
        timing(scenes, replacement, post);
    }

    private static VarHandle field(Class<?> owner, String name, Class<?> type) {
        try {
            return MethodHandles.privateLookupIn(owner, MethodHandles.lookup()).findVarHandle(owner, name, type);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }

    /** 复用生产候选枚举和镜像计算，零射线预算确保每条候选仍待验证。 */
    private List<SpeakerReflection> collect(AcousticMlScene scene, BlockPos source, Vec3 listener) {
        var job = new SpeakerReflectionSearch(scene.world, source, listener, true);
        while (candidates.get(job) == null && !job.advance(128, 0)) {
            // 继续枚举下一片候选格。
        }
        var result = new ArrayList<SpeakerReflection>();
        if (probe.get(job) instanceof SpeakerReflectionProbe first) result.add((SpeakerReflection) path.get(first));
        if (candidates.get(job) instanceof ArrayDeque<?> remaining) {
            for (var candidate : remaining) result.add((SpeakerReflection) candidate);
        }
        return result;
    }

    private static SpeakerReflection exact(AcousticMlScene scene, BlockPos source, SpeakerReflection candidate,
            Long2ObjectOpenHashMap<BlockState> stateCache) {
        var probe = new SpeakerReflectionProbe(candidate, .00001);
        while (!probe.advance(scene.world, source, stateCache)) {
            // 沿反射折线检查下一段。
        }
        return probe.result();
    }

    private static float[] bands(SpeakerReflection reflection) {
        return reflection == null ? new float[3]
                : new float[]{reflection.lowGain(), reflection.midGain(), reflection.highGain()};
    }

    /** 每段只查三个固定点。后处理分支精算第一段，余下路径采用相同的稀疏读取。 */
    private static float[] features(AcousticMlScene scene, BlockPos source, SpeakerReflection candidate, boolean prefix) {
        double clearance = .00001;
        var last = candidate.point().relative(candidate.normal(), clearance);
        var first = candidate.firstBounce();
        Vec3[] stops = first == null ? new Vec3[]{candidate.source(), last, candidate.listener()}
                : new Vec3[]{candidate.source(), first.point().relative(first.normal(), clearance), last, candidate.listener()};
        float[] values = new float[18];
        float low = 1;
        float high = 1;
        for (int leg = 0; leg < stops.length - 1; leg++) {
            Vec3 a = stops[leg];
            Vec3 b = stops[leg + 1];
            float legLow = 1;
            float legHigh = 1;
            if (prefix && leg == 0) {
                var checked = SpeakerSoundRay.between(scene.world, source, a, b, new Long2ObjectOpenHashMap<>());
                legLow = checked == null ? 0 : checked.gain();
                legHigh = checked == null ? 0 : checked.gain() * checked.highGain();
            } else {
                double lowDb = 0;
                double highDb = 0;
                for (int sample = 1; sample <= 3; sample++) {
                    BlockPos cell = BlockPos.containing(a.lerp(b, sample * .25));
                    if (cell.equals(source)) continue;
                    var chunk = scene.world.getChunk(cell.getX() >> 4, cell.getZ() >> 4, ChunkStatus.FULL, false);
                    if (chunk == null) {
                        lowDb += 100;
                        highDb += 100;
                        break;
                    }
                    var state = chunk.getBlockState(cell);
                    if (state.isAir() || state.getCollisionShape(scene.world, cell).isEmpty()) continue;
                    var material = SpeakerSurfaceMaterial.of(scene.world, cell, state);
                    lowDb += material.lowLoss;
                    highDb += material.lowLoss + material.extraHighLoss;
                }
                legLow = (float) Math.pow(10, -lowDb / 20);
                legHigh = (float) Math.pow(10, -highDb / 20);
            }
            values[9 + leg * 3] = (float) (a.distanceTo(b) / SpeakerReflection.MAX_DISTANCE);
            values[10 + leg * 3] = legLow;
            values[11 + leg * 3] = legHigh;
            low *= legLow;
            high *= legHigh;
        }
        values[0] = low;
        values[1] = (float) Math.sqrt(low * high);
        values[2] = high;
        values[3] = candidate.lowGain();
        values[4] = candidate.midGain();
        values[5] = candidate.highGain();
        values[6] = (float) (candidate.delaySeconds() * 10);
        values[7] = candidate.normal().getAxis().isHorizontal() ? 1 : 0;
        values[8] = first == null ? 0 : 1;
        return values;
    }

    /** 训练目标是三频带透射率相对同输入物理估计的修正量。 */
    private static void addExample(float[] features, float[] truth, List<float[]> input, List<float[]> targets) {
        var residual = new float[3];
        for (int band = 0; band < residual.length; band++) {
            residual[band] = truth[band] / Math.max(1e-8f, features[band + 3]) - features[band];
        }
        input.add(features);
        targets.add(residual);
    }

    private static float[] predicted(float[] features, AcousticTinyMlp model, boolean prefix) {
        float[] residual = model == null ? new float[3] : model.predict(features);
        for (int band = 0; band < residual.length; band++) {
            float upper = !prefix ? 1 : switch (band) {
                case 0 -> features[10];
                case 1 -> (float) Math.sqrt(features[10] * features[11]);
                default -> features[11];
            };
            residual[band] = Math.clamp(features[band] + residual[band], 0, upper) * features[band + 3];
        }
        if (residual[0] < .005f) Arrays.fill(residual, 0);
        return residual;
    }

    /** 对已留出的候选比较低频可闻判定、三频增益、候选排序与开门后的一致性。 */
    private void evaluate(String split, List<AcousticMlScene> scenes, AcousticTinyMlp model, AcousticTinyMlp post, boolean doors) {
        int[] seen = new int[2];
        int[] strongest = new int[5];
        var errors = new double[4][3];
        var presence = new int[4][4];
        long tested = 0;
        int positives = 0;
        int strongestChanged = 0;
        for (var scene : scenes) {
            for (int seat = 0; seat < 6; seat++) {
                BlockPos source = scene.speaker(seat);
                Vec3 listener = scene.listener(seat);
                var previous = List.<SpeakerReflection>of();
                for (int state = 0; state < (doors ? 2 : 1); state++) {
                    if (doors) scene.doorway(0, -2, state == 0);
                    var options = collect(scene, source, listener);
                    var exact = new ArrayList<SpeakerReflection>();
                    var scores = new float[options.size()][2];
                    int best = -1;
                    float bestGain = 0;
                    for (int i = 0; i < options.size(); i++) {
                        var candidate = options.get(i);
                        var reference = exact(scene, source, candidate, new Long2ObjectOpenHashMap<>());
                        if (reference != null) exact.add(reference);
                        float[] truth = bands(reference);
                        if (truth[0] > 0) positives++;
                        if (truth[0] > bestGain) {
                            best = i;
                            bestGain = truth[0];
                        }
                        var sparse = features(scene, source, candidate, false);
                        var partial = features(scene, source, candidate, true);
                        float[][] predictions = {predicted(sparse, null, false), predicted(sparse, model, false),
                                predicted(partial, null, true), predicted(partial, post, true)};
                        for (int method = 0; method < predictions.length; method++) {
                            var output = predictions[method];
                            if (truth[0] == 0 && output[0] > 0) presence[method][0]++;
                            if (truth[0] > 0 && output[0] == 0) presence[method][1]++;
                            if (truth[0] == 0 && output[0] >= .05f) presence[method][2]++;
                            if (truth[0] >= .05f && output[0] == 0) presence[method][3]++;
                            for (int band = 0; band < truth.length; band++) errors[method][band] += Math.abs(truth[band] - output[band]);
                        }
                        scores[i][0] = predictions[0][0];
                        scores[i][1] = predictions[1][0];
                        tested++;
                    }
                    seen[1]++;
                    if (best >= 0) {
                        seen[0]++;
                        if (reached(options, null, best)) strongest[0]++;
                        if (reached(options, scores(scores, 0), best)) strongest[1]++;
                        if (reached(options, scores(scores, 1), best)) strongest[2]++;
                        if (best == maxScore(scores, 0)) strongest[3]++;
                        if (best == maxScore(scores, 1)) strongest[4]++;
                    }
                    if (doors && state == 1 && !strongest(exact).equals(strongest(previous))) strongestChanged++;
                    previous = exact;
                }
            }
        }
        assertTrue(tested > 0 && positives > 0 && tested > positives);
        System.out.printf(Locale.ROOT, "EARLY %s queries=%d candidates=%d audible=%d strongest_budget=%d/%d,%d/%d,%d/%d "
                        + "top1_sparse=%d/%d top1_mlp=%d/%d door_strongest_changed=%d%n", split, seen[1], tested, positives,
                strongest[0], seen[0], strongest[1], seen[0], strongest[2], seen[0], strongest[3], seen[0], strongest[4], seen[0],
                strongestChanged);
        for (int method = 0; method < errors.length; method++) {
            String name = List.of("sparse", "replace_mlp", "partial", "post_mlp").get(method);
            double[] e = errors[method];
            System.out.printf(Locale.ROOT,
                    "EARLY %s %s gain_mae=%.5f,%.5f,%.5f false_audible=%d missed_audible=%d strong_false=%d strong_miss=%d%n",
                    split, name, e[0] / tested, e[1] / tested, e[2] / tested,
                    presence[method][0], presence[method][1], presence[method][2], presence[method][3]);
        }
    }

    private static List<SpeakerReflection> strongest(List<SpeakerReflection> paths) {
        return paths.stream().max(Comparator.comparingDouble(SpeakerReflection::lowGain)).stream().toList();
    }

    private static float[] scores(float[][] scores, int column) {
        float[] result = new float[scores.length];
        for (int i = 0; i < scores.length; i++) result[i] = scores[i][column];
        return result;
    }

    private static int maxScore(float[][] scores, int column) {
        int best = -1;
        float value = 0;
        for (int i = 0; i < scores.length; i++) {
            if (scores[i][column] > value) {
                best = i;
                value = scores[i][column];
            }
        }
        return best;
    }

    /** 用预算最多六段的相同验证预算比较不同排序。 */
    private static boolean reached(List<SpeakerReflection> options, float[] scores, int best) {
        return shortlist(options, scores).contains(best);
    }

    private static List<Integer> shortlist(List<SpeakerReflection> options, float[] scores) {
        var indices = new ArrayList<Integer>();
        for (int i = 0; i < options.size(); i++) indices.add(i);
        if (scores != null) indices.sort(Comparator.comparingDouble((Integer i) -> scores[i]).reversed());
        int remaining = 6;
        var chosen = new ArrayList<Integer>();
        for (int i : indices) {
            int legs = options.get(i).firstBounce() == null ? 2 : 3;
            if (legs > remaining) continue;
            chosen.add(i);
            remaining -= legs;
            if (remaining < 2) break;
        }
        return chosen;
    }

    /** 在相同场景交替计时，包含候选枚举、真实方块读取、推理和可选复核。 */
    private void timing(List<AcousticMlScene> scenes, AcousticTinyMlp replacement, AcousticTinyMlp post) {
        var names = List.of("production", "sparse", "replace_mlp", "partial", "post_mlp", "rank_mlp_6legs",
                "rank_current_6legs");
        int size = scenes.size() * 4;
        long[][] nanos = new long[names.size()][size * 3];
        long[][] reads = new long[names.size()][size * 3];
        double checksum = 0;
        for (int pass = -2; pass < 3; pass++) {
            for (int query = 0; query < size; query++) {
                var scene = scenes.get(query / 4);
                BlockPos source = scene.speaker(query % 4);
                Vec3 ear = scene.listener(query % 4);
                for (int offset = 0; offset < names.size(); offset++) {
                    int method = Math.floorMod(offset + query + pass, names.size());
                    scene.blockReads = 0;
                    long start = System.nanoTime();
                    checksum += timedQuery(scene, source, ear, method, replacement, post);
                    long elapsed = System.nanoTime() - start;
                    if (pass < 0) continue;
                    int row = pass * size + query;
                    nanos[method][row] = elapsed;
                    reads[method][row] = scene.blockReads;
                }
            }
        }
        assertTrue(checksum > 0);
        for (int i = 0; i < names.size(); i++) {
            Arrays.sort(nanos[i]);
            Arrays.sort(reads[i]);
            int count = nanos[i].length;
            System.out.printf(Locale.ROOT, "EARLY timing %s n=%d p50_us=%.1f p95_us=%.1f p50_block_reads=%d p95_block_reads=%d%n",
                    names.get(i), count, nanos[i][count / 2] / 1000.0, nanos[i][count * 95 / 100] / 1000.0,
                    reads[i][count / 2], reads[i][count * 95 / 100]);
        }
    }

    private double timedQuery(AcousticMlScene scene, BlockPos source, Vec3 listener, int method,
            AcousticTinyMlp model, AcousticTinyMlp post) {
        if (method == 0) {
            var job = new SpeakerReflectionSearch(scene.world, source, listener, true);
            while (!job.advance(128, 4)) {
                // 跑完生产全搜使用的切片预算。
            }
            return job.result().stream().mapToDouble(SpeakerReflection::lowGain).sum();
        }
        var options = collect(scene, source, listener);
        if (method == 6) return verifyShortlist(scene, source, options, null);
        boolean prefix = method == 3 || method == 4;
        AcousticTinyMlp estimator = switch (method) {
            case 2, 5 -> model;
            case 4 -> post;
            default -> null;
        };
        float[] scores = new float[options.size()];
        double sum = 0;
        for (int i = 0; i < options.size(); i++) {
            scores[i] = predicted(features(scene, source, options.get(i), prefix), estimator, prefix)[0];
            sum += scores[i];
        }
        return method == 5 ? verifyShortlist(scene, source, options, scores) : sum;
    }

    private static double verifyShortlist(AcousticMlScene scene, BlockPos source, List<SpeakerReflection> options, float[] scores) {
        double sum = 0;
        var cache = new Long2ObjectOpenHashMap<BlockState>();
        for (int index : shortlist(options, scores)) {
            var valid = exact(scene, source, options.get(index), cache);
            if (valid != null) sum += valid.lowGain();
        }
        return sum;
    }
}
