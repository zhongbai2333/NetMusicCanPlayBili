package com.zhongbai233.net_music_can_play_bili.media.audio;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReflectionPerformanceMonitorTest {
    private final ReflectionPerformanceMonitor monitor = new ReflectionPerformanceMonitor();
    private long now = 1;

    private void second(int demand, int playing, int audioMs, int worldMs, int fps, int frameMs, int manual) {
        for (int tick = 0; tick < 20; tick++) {
            now += 50_000_000L;
            monitor.frame(now - 50_000_000L + frameMs * 1_000_000L, fps);
            monitor.audio(audioMs * 1_000_000L);
            monitor.finishAudioUpdate();
            monitor.tick(now, worldMs * 1_000_000L, demand, playing, manual);
        }
    }

    @Test void validatesOnlySustainedRealPlaybackAndHonorsAnIntentionalFrameCap() {
        assertEquals(96, monitor.limit());
        for (int i = 0; i < 5; i++) second(17, 15, 2, 2, 20, 50, 0);
        assertEquals("light", monitor.snapshot().state());
        for (int i = 0; i < 4; i++) second(115, 89, 2, 2, 20, 50, 0);
        assertEquals("probing", monitor.snapshot().state());
        for (int i = 0; i < 4; i++) second(115, 96, 2, 2, 20, 50, 0);
        assertEquals("sustained", monitor.snapshot().state());
        assertEquals(96, monitor.snapshot().playing());
        second(115, 96, 10, 10, 60, 50, 0);
        second(115, 96, 1, 1, 60, 50, 0);
        assertEquals(96, monitor.limit());
    }

    @Test void downshiftsOnSustainedLoadProbesBackSlowlyAndNeverTouchesManualMode() {
        for (int i = 0; i < 5; i++) second(110, monitor.limit(), 9, 1, 20, 50, 0);
        assertEquals(48, monitor.limit());
        assertEquals("audio", monitor.snapshot().cause());
        for (int i = 0; i < 5; i++) second(110, 48, 1, 1, 20, 50, 0);
        assertEquals(48, monitor.limit());
        for (int i = 0; i < 20; i++) second(110, monitor.limit(), 1, 1, 20, 50, 0);
        assertEquals(96, monitor.limit());
        assertEquals("sustained", monitor.snapshot().state());
        for (int i = 0; i < 12; i++) second(110, 72, 12, 12, 60, 50, 72);
        assertEquals("manual", monitor.snapshot().state());
        assertEquals(72, monitor.snapshot().limit());
        assertEquals("world", monitor.snapshot().cause());
        assertEquals(96, monitor.limit());
    }

    @Test void triesOneTierForSlowFramesAloneAndHoldsIfFramePacingDoesNotImprove() {
        for (int i = 0; i < 12; i++) second(120, monitor.limit(), 1, 1, 60, 50, 0);
        assertEquals(72, monitor.limit());
        assertEquals("frame_hold", monitor.snapshot().state());
        for (int i = 0; i < 12; i++) second(120, monitor.limit(), 10, 3, 60, 50, 0);
        assertEquals(8, monitor.limit());
        assertEquals("audio", monitor.snapshot().cause());
        monitor.reset();
        second(120, 96, 1, 1, 20, 50, 0);
        for (int i = 0; i < 5; i++) second(120, monitor.limit(), 1, 12, 20, 50, 0);
        assertTrue(monitor.limit() < 96);
        assertEquals("world", monitor.snapshot().cause());
    }

    @Test void persistentDeviceFailureAndSlowFramesCountButAnIdleWorldDoesNotThrottle() {
        for (int i = 0; i < 4; i++) {
            monitor.devicePressure();
            second(110, 0, 2, 1, 20, 50, 0);
        }
        assertTrue(monitor.limit() < 96);
        assertEquals("device", monitor.snapshot().cause());
        monitor.reset();
        for (int i = 0; i < 4; i++) second(110, monitor.limit(), 2, 1, 60, 50, 0);
        assertEquals("frames", monitor.snapshot().cause());
        assertTrue(monitor.limit() < 96);
        var safe = monitor.limit();
        monitor.interrupt();
        assertEquals("idle", monitor.snapshot().state());
        for (int i = 0; i < 10; i++) second(0, 0, 14, 10, 60, 50, 0);
        assertEquals(safe, monitor.limit());
    }
}
