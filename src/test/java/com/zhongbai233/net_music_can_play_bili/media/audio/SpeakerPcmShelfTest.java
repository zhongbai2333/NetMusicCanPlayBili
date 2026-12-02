package com.zhongbai233.net_music_can_play_bili.media.audio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpeakerPcmShelfTest {
    @Test void softwareOutputKeepsBassAndMatchesTheReferenceGainWithoutChangingPathHistory() {
        for (int rate : new int[] {32000, 44100, 48000, 96000}) {
            assertEquals(1, response(rate, 125), .002);
            assertEquals(.27, response(rate, 5000), .002);
            assertTrue(response(rate, 10000) < .12);
        }
    }

    private double response(int rate, int hz) {
        var filter = new SpeakerPcmShelf(rate, 256);
        float[] pcm = new float[256];
        double dry = 0, wet = 0;
        for (int start = 0; start < rate; start += pcm.length) {
            for (int i = 0; i < pcm.length; i++) pcm[i] = (float) Math.sin(2 * Math.PI * hz * (start + i) / rate);
            var original = pcm.clone();
            var output = filter.apply(pcm, .27f);
            assertArrayEquals(original, pcm);
            if (start < 1024) continue;
            for (int i = 0; i < pcm.length; i++) {
                dry += pcm[i] * pcm[i];
                wet += output[i] * output[i];
            }
        }
        filter.apply(pcm, 1);
        assertSame(pcm, filter.apply(pcm, 1));
        return Math.sqrt(wet / dry);
    }
}
