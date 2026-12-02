package com.zhongbai233.net_music_can_play_bili.media.codec;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class QmfFilterBankTest {
    @Test
    void reusesScratchAcrossChannelLayoutsAndPartialBlocksWithoutChangingObjectPcm() {
        var decoder = new QmfFilterBank.ObjectReconstruction();
        var random = new Random(714);
        for (int[] mapping : new int[][] { { 0, 2, 1, 4, 5 }, { 0, 2, 1, 6, 7, 4, 5 }, { 1 } }) {
            int samples = 2 * QmfFilterBank.INPUT_SIZE + 19;
            float[][] inputs = new float[8][samples];
            float[][][][] weights = new float[3][QmfFilterBank.TIMESLOTS][mapping.length][QmfFilterBank.SUBBANDS];
            for (var channel : inputs) for (int i = 0; i < samples; i++) channel[i] = random.nextFloat() - .5f;
            for (var object : weights) for (var slot : object) for (var channel : slot) {
                for (int i = 0; i < channel.length; i++) channel[i] = random.nextFloat() - .5f;
            }

            float[][] output = new float[weights.length][samples];
            decoder.reconstruct(inputs, mapping, weights, output);
            for (int offset = 0; offset < samples; offset += QmfFilterBank.INPUT_SIZE) {
                float[][] block = new float[mapping.length][];
                for (int ch = 0; ch < mapping.length; ch++) {
                    block[ch] = Arrays.copyOfRange(inputs[mapping[ch]], offset, offset + QmfFilterBank.INPUT_SIZE);
                }
                var beds = QmfFilterBank.forwardMulti(block);
                var objects = QmfFilterBank.applyMixingMatrix(beds, weights, mapping.length, weights.length);
                var reference = QmfFilterBank.inverseMulti(objects);
                int count = Math.min(QmfFilterBank.INPUT_SIZE, samples - offset);
                for (int obj = 0; obj < output.length; obj++) {
                    assertArrayEquals(Arrays.copyOf(reference[obj], count),
                            Arrays.copyOfRange(output[obj], offset, offset + count));
                }
            }
        }
    }
}
