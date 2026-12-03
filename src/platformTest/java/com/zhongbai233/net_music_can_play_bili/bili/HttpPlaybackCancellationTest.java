package com.zhongbai233.net_music_can_play_bili.bili;

import com.github.tartaricacid.netmusic.client.api.implement.NetEaseHttpHandler;
import com.zhongbai233.net_music_can_play_bili.client.audio.ClientAudioOutputRegistry;
import com.zhongbai233.net_music_can_play_bili.media.stream.BlockingAudioPipe;
import com.zhongbai233.net_music_can_play_bili.media.stream.PlaybackStreamCancelledException;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackRequest;
import com.zhongbai233.net_music_can_play_bili.util.concurrent.NetMusicThreadFactory;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URL;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HttpPlaybackCancellationTest {
    private static HttpAudioStreamHandler.RegisteredRequest register(String session) {
        return HttpAudioStreamHandler.registerRequest(PlaybackRequest.now("https://media.invalid/track",
                BlockPos.ZERO, session, 0L, 0L, null, null));
    }

    @AfterEach void closeStreams() {
        HttpAudioStreamHandler.closeModernStreams();
    }

    @Test void cancellingBetweenBufferAllocationAndWorkerStartClosesThePipe() throws Exception {
        var request = register("cancel-before-start");
        var worker = new Thread();
        try (var pipes = mockConstruction(BlockingAudioPipe.class,
                (pipe, context) -> HttpAudioStreamHandler.cancelRequest(request.requestToken().orElseThrow()))) {
            try (var threads = mockStatic(NetMusicThreadFactory.class)) {
                threads.when(() -> NetMusicThreadFactory.daemonThread(eq("AudioStreamWorker"), any(Runnable.class)))
                        .thenReturn(worker);
                var url = URI.create(request.url()).toURL();
                assertThrows(PlaybackStreamCancelledException.class, () -> new HttpAudioStreamHandler().handle(url));
            }
            assertEquals(Thread.State.NEW, worker.getState());
            var pipe = pipes.constructed().getFirst();
            verify(pipe).closeWriter();
            verify(pipe).close();
            HttpAudioStreamHandler.closeModernStreams();
            verifyNoMoreInteractions(pipe);
        }
    }

    @Test void closingAnAttachedFallbackReleasesItsInputAndOutputExactlyOnce() throws Exception {
        var format = new AudioFormat(16000f, 16, 1, true, false);
        var input = spy(new AudioInputStream(new ByteArrayInputStream(new byte[640000]), format, 320000));
        try (var source = mockConstruction(NetEaseHttpHandler.class, (handler, context) -> {
                 when(handler.canHandle(any(URL.class))).thenReturn(true);
                 when(handler.handle(any(URL.class))).thenReturn(input);
             });
             var outputs = mockConstruction(StereoOpenALHandler.class);
             var registry = mockStatic(ClientAudioOutputRegistry.class)) {
            var request = HttpAudioStreamHandler.registerRequest(PlaybackRequest.now(
                    "https://music.163.com/fixture", BlockPos.ZERO, "fallback-close", 0, 0, null, null));
            try (var stream = new HttpAudioStreamHandler().handle(URI.create(request.url()).toURL())) {
                assertEquals(16000f, stream.getFormat().getSampleRate());
            }
            HttpAudioStreamHandler.cancelRequest(request.requestToken().orElseThrow());
            HttpAudioStreamHandler.closeModernStreams();
            verify(input).close();
            var output = outputs.constructed().getFirst();
            verify(output).cleanup();
            registry.verify(() -> ClientAudioOutputRegistry.unregisterStereo(output));
        }
    }

    @Test void replacingTheSameSourceDuringPreparationWakesTheWaiterAndStopsTheOldWorker() throws Exception {
        var request = register("old-session");
        var running = new CountDownLatch(1);
        var finished = new CountDownLatch(1);
        var worker = new Thread(() -> {
            running.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException expected) {
                Thread.currentThread().interrupt();
            } finally {
                finished.countDown();
            }
        });
        worker.setDaemon(true);
        var url = URI.create(request.url()).toURL();
        var waiter = CompletableFuture.runAsync(() -> {
            try (var threads = mockStatic(NetMusicThreadFactory.class)) {
                threads.when(() -> NetMusicThreadFactory.daemonThread(eq("AudioStreamWorker"), any(Runnable.class)))
                        .thenReturn(worker);
                assertThrows(PlaybackStreamCancelledException.class, () -> new HttpAudioStreamHandler().handle(url));
            }
        });
        try {
            assertTrue(running.await(5, TimeUnit.SECONDS));
            var next = register("new-session");
            waiter.get(5, TimeUnit.SECONDS);
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            assertNotNull(HttpAudioStreamHandler.consumeRegisteredRequest(next.url()));
        } finally {
            HttpAudioStreamHandler.cancelRequest(request.requestToken().orElseThrow());
            worker.interrupt();
        }
    }
}
