package com.zhongbai233.net_music_can_play_bili.media.audio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 检查训练导出的一致性，并测量试听同等长度的实时卷积。 */
class RoomEnvelopeAudioTest {
    @Test
    void matchesSampleBySampleConvolutionAcrossPartitionsAndStereoChannels() {
        int block = 32;
        var random = new Random(786662);
        var source = new float[block * 14];
        var wet = new float[2 * 199];
        for (int i = 0; i < block * 7; i++) source[i] = random.nextFloat() * 2 - 1;
        for (int i = 0; i < wet.length; i++) wet[i] = random.nextFloat() * .09f - .045f;
        var renderer = new RoomTailConvolver(block, wet);
        var segment = new float[block * 2];
        for (int start = 0; start < source.length; start += block) {
            renderer.process(Arrays.copyOfRange(source, start, start + block), segment);
            for (int i = 0; i < block; i++) {
                int frame = start + i;
                for (int side = 0; side < 2; side++) {
                    double expected = 0;
                    for (int lag = 0; lag <= frame && 2 * lag < wet.length; lag++) {
                        expected += source[frame - lag] * wet[2 * lag + side];
                    }
                    assertEquals(expected, segment[2 * i + side], 1.2e-6);
                }
            }
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "NCPB_REVERB_LEARNING_OUTPUT", matches = ".+")
    void verifyLearnedWeightsAndMeasureConvolutionOnFullLengthAudio() throws IOException {
        Path path = Path.of(System.getenv("NCPB_REVERB_LEARNING_OUTPUT"));
        var weights = new RoomEnvelopeWeights(bytes(path.resolve("model.bin")));
        var samples = bytes(path.resolve("crosscheck.f32"));
        var inputs = new float[weights.inputs];
        var outputs = new float[weights.outputs];
        float maxError = 0;
        while (samples.hasRemaining()) {
            for (int i = 0; i < inputs.length; i++) inputs[i] = samples.getFloat();
            weights.estimate(inputs, outputs);
            for (float result : outputs) maxError = Math.max(maxError, Math.abs(samples.getFloat() - result));
        }
        assertTrue(maxError < 1e-4f);
        var times = new long[4000];
        float checksum = 0;
        for (int pass = -2000; pass < times.length; pass++) {
            inputs[Math.floorMod(pass, inputs.length)] += .00001f;
            long start = System.nanoTime();
            weights.estimate(inputs, outputs);
            long elapsed = System.nanoTime() - start;
            checksum += outputs[0];
            if (pass >= 0) times[pass] = elapsed;
        }
        assertTrue(Float.isFinite(checksum));
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "ROOM_ENVELOPE_MLP bytes=%d error=%.7f n=%d p50_us=%.3f p95_us=%.3f%n",
                Files.size(path.resolve("model.bin")), maxError, times.length, times[2000] / 1000.0, times[3800] / 1000.0);

        float[] learned = pcm(path.resolve("open-learned.f32"));
        float[] oracle = pcm(path.resolve("open-oracle_controls.f32"));
        float[] noise = pcm(path.resolve("noise.f32"));
        float[] irInput = pcm(path.resolve("ir-input.f32"));
        float[] controls = Arrays.copyOf(irInput, irInput.length - 1);
        double nativeEnergy = irInput[controls.length];
        float[] resynthesized = synthesize(controls, noise, nativeEnergy);
        double squared = 0, signal = 0;
        for (int i = 0; i < learned.length; i++) {
            squared += Math.pow(learned[i] - resynthesized[i], 2);
            signal += learned[i] * learned[i];
        }
        double relativeError = Math.sqrt(squared / signal);
        assertTrue(relativeError < 1e-4, () -> "训练工具与 Java 的尾音合成须一致，实测相对误差 " + relativeError);
        int block = 512;
        var prepare = new long[26];
        var warmupImpulse = new float[2 * block];
        for (int i = 0; i < 150; i++) new RoomTailConvolver(block, warmupImpulse);
        for (int i = 0; i < 8; i++) {
            new RoomTailConvolver(block, synthesize(controls, noise, nativeEnergy));
        }
        for (int i = 0; i < prepare.length; i++) {
            long start = System.nanoTime();
            var renderer = new RoomTailConvolver(block, synthesize(controls, noise, nativeEnergy));
            prepare[i] = System.nanoTime() - start;
            renderer.process(new float[block], new float[2 * block]);
        }
        Arrays.sort(prepare);
        System.out.printf(Locale.ROOT, "ROOM_ENVELOPE_KERNEL frames=%d relative_error=%.8f p50_ms=%.3f p95_ms=%.3f%n",
                learned.length / 2, relativeError, prepare[prepare.length / 2] / 1e6, prepare[24] / 1e6);
        timeRenderer(resynthesized, oracle, block);
    }

    private static float[] synthesize(float[] controls, float[] noise, double nativeEnergy) {
        if (controls.length == 41) return RoomEnvelopeIr.synthesizeWithPredictedGain(controls, noise);
        return RoomEnvelopeIr.synthesize(controls, noise, nativeEnergy);
    }

    private static ByteBuffer bytes(Path path) throws IOException {
        return ByteBuffer.wrap(Files.readAllBytes(path)).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static float[] pcm(Path path) throws IOException {
        var data = bytes(path);
        var output = new float[data.remaining() / Float.BYTES];
        data.asFloatBuffer().get(output);
        return output;
    }

    /** 单尾音和切换期间两个尾音同时运行的回调占用，使用相同块长和相同实际脉冲长度。 */
    private static void timeRenderer(float[] learned, float[] oracle, int block) {
        var mono = new float[block];
        var stereo = new float[2 * block];
        var second = new float[2 * block];
        var random = new Random(92519);
        for (int i = 0; i < mono.length; i++) mono[i] = random.nextFloat() - .5f;
        var stable = new RoomTailConvolver(block, learned);
        var changing = new RoomTailConvolver(block, learned);
        var next = new RoomTailConvolver(block, oracle);
        double checksum = 0;
        var times = new long[][]{new long[800], new long[800]};
        for (int pass = -500; pass < times[0].length; pass++) {
            for (int offset = 0; offset < times.length; offset++) {
                int stage = (pass + offset) & 1;
                long start = System.nanoTime();
                if (stage == 0) stable.process(mono, stereo);
                else {
                    changing.process(mono, stereo);
                    next.process(mono, second);
                    for (int i = 0; i < stereo.length; i++) stereo[i] = .5f * (stereo[i] + second[i]);
                }
                long elapsed = System.nanoTime() - start;
                checksum += stereo[Math.floorMod(pass, stereo.length)];
                if (pass >= 0) times[stage][pass] = elapsed;
            }
        }
        assertTrue(Double.isFinite(checksum));
        for (int stage = 0; stage < times.length; stage++) {
            long[] stageTimes = times[stage];
            Arrays.sort(stageTimes);
            System.out.printf(Locale.ROOT, "ROOM_ENVELOPE_DSP tails=%d block=%d n=%d p50_us=%.1f p95_us=%.1f%n",
                    stage + 1, block, stageTimes.length, stageTimes[400] / 1000.0, stageTimes[760] / 1000.0);
        }
    }
}
