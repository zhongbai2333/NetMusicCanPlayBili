package com.zhongbai233.net_music_can_play_bili.media.audio;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SpeakerPropagationDelayTest {
    @Test void movingAwayWhileTheLastImpulseTravelsExtendsItsTailAcrossTheRingBoundary() {
        var delay = new SpeakerPropagationDelay(48000, 256);
        delay.setMicros(20000, 0);
        float[] input = new float[256];
        delay.render(input);
        input[255] = 1;
        delay.render(input);
        delay.render(null);
        delay.setMicros(25000, 0);
        int cursor = 768, impulse = -1;
        while (delay.hasTail()) {
            float[] out = delay.render(null);
            for (int i = 0; i < out.length; i++) {
                if (out[i] > .5f) {
                    assertEquals(-1, impulse);
                    impulse = cursor + i;
                }
            }
            cursor += out.length;
            assertTrue(cursor < 2048);
        }
        assertEquals(511 + 1200, impulse);
    }

    @Test void savedMicrosecondsMapToTheSameArrivalAtDifferentSampleRates() {
        for (int rate : new int[]{44100, 48000, 96000}) {
            var delay = new SpeakerPropagationDelay(rate, 256);
            int near = SeatCalibration.flightMicrosFor(8), far = SeatCalibration.flightMicrosFor(20);
            delay.setMicros(near, far - near);
            float[] input = new float[256];
            input[0] = 1;
            delay.render(input);
            int onset = -1, at = input.length;
            while (delay.hasTail()) {
                float[] samples = delay.render(null);
                for (int i = 0; i < samples.length; i++) if (samples[i] == 1) onset = at + i;
                at += samples.length;
            }
            assertEquals(Math.round(20 * rate / 343.0), onset);
        }
    }
}
