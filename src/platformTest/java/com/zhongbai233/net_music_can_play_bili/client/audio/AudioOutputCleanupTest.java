package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.bili.SpeakerAudioRelay;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AudioOutputCleanupTest {
    @BeforeAll static void bootstrap() { PlatformBootstrap.initialize(); }

    @Test void aRetiredSpeakerCannotClearTheNextWorldsRayDebugAtTheSamePosition() {
        var speaker = new SpeakerAudioRelay();
        var pos = new BlockPos(0, 64, 0);
        speaker.setPhysicalSpeaker(pos);
        try (var rays = mockStatic(SpeakerRayDebug.class)) {
            speaker.retire();
            rays.verify(() -> SpeakerRayDebug.publishDiffraction(pos, null));
            rays.verify(() -> SpeakerRayDebug.publishReflections(pos, List.of()));
            rays.clearInvocations();
            speaker.cleanup();
            rays.verifyNoInteractions();
        }
    }

    @Test void timeoutKeepsOldDevicesDrainingWithTwoWorkersAndLeavesNewWorldDevicesAlone() throws Exception {
        Set<Integer> completed = ConcurrentHashMap.newKeySet();
        Set<Thread> threads = ConcurrentHashMap.newKeySet();
        var active = new AtomicInteger();
        var peak = new AtomicInteger();
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var done = new CountDownLatch(24);
        var newWorld = mock(SpeakerAudioRelay.class);
        try {
            for (int index = 0; index < 24; index++) {
                int id = index;
                var relay = mock(SpeakerAudioRelay.class);
                doAnswer(call -> {
                    peak.accumulateAndGet(active.incrementAndGet(), Math::max);
                    threads.add(Thread.currentThread());
                    entered.countDown();
                    try {
                        if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("清理等待超时");
                        if (id == 0) throw new IllegalStateException("模拟单只音箱释放失败");
                        return null;
                    } finally {
                        completed.add(id);
                        active.decrementAndGet();
                        done.countDown();
                    }
                }).when(relay).cleanup();
                ClientAudioOutputRegistry.registerRelay(new BlockPos(index, 0, 0), BlockPos.ZERO, relay);
            }
            ClientAudioOutputRegistry.cleanup();
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertEquals(2, active.get());
            ClientAudioOutputRegistry.registerRelay(BlockPos.ZERO, BlockPos.ZERO, newWorld);
            release.countDown();
            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertEquals(24, completed.size());
            assertEquals(2, threads.size());
            assertEquals(2, peak.get());
            verify(newWorld, never()).cleanup();
            ClientAudioOutputRegistry.cleanup();
            verify(newWorld).cleanup();
        } finally {
            release.countDown();
            ClientAudioOutputRegistry.cleanup();
        }
    }
}
