package com.zhongbai233.net_music_can_play_bili.media.direct;

import com.github.tartaricacid.netmusic.item.ItemMusicCD;
import com.github.tartaricacid.netmusic.network.NetworkHandler;
import com.github.tartaricacid.netmusic.network.message.SetMusicIDMessage;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.zhongbai233.net_music_can_play_bili.bili.BiliApiClient;
import com.zhongbai233.net_music_can_play_bili.bili.BiliVideoStreamResolver;
import com.zhongbai233.net_music_can_play_bili.bili.HttpAudioStreamHandler;
import com.zhongbai233.net_music_can_play_bili.client.audio.ClientMediaPreparer;
import com.zhongbai233.net_music_can_play_bili.gui.DirectDiscBurn;
import com.zhongbai233.net_music_can_play_bili.media.codec.Fmp4NativeVideoDecoder;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackSync;
import com.zhongbai233.net_music_can_play_bili.server.BiliWhitelistManager;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import com.zhongbai233.net_music_can_play_bili.bili.DolbyAudioHandler;
import com.zhongbai233.net_music_can_play_bili.bili.StereoOpenALHandler;
import com.zhongbai233.net_music_can_play_bili.client.audio.ClientAudioOutputRegistry;
import com.zhongbai233.net_music_can_play_bili.media.audio.AudioDrainStatus;
import com.zhongbai233.net_music_can_play_bili.media.audio.OpenALSpatialAudio;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackRequest;
import java.util.ArrayList;
import java.util.List;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sound.sampled.AudioInputStream;
import com.zhongbai233.net_music_can_play_bili.media.pipeline.*;
import com.zhongbai233.net_music_can_play_bili.media.stream.BlockingAudioPipe;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(20)
class DirectPlaybackTest {
    @org.junit.jupiter.api.io.TempDir static java.nio.file.Path gameDir;

    private static final String QUERY = "token=a%26b%2Fc&name=BV1xx411c7mD";
    private HttpServer server;
    private final ConcurrentLinkedQueue<Integer> rangeStarts = new ConcurrentLinkedQueue<>();
    private final AtomicInteger transferred = new AtomicInteger();
    private final Map<String, byte[]> files = new HashMap<>();
    private final ConcurrentLinkedQueue<String> unexpectedRequests = new ConcurrentLinkedQueue<>();

    @org.junit.jupiter.api.BeforeAll
    static void prepareNativeDirectory() {
        if (net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get() == null)
            net.neoforged.fml.loading.FMLPaths.loadAbsolutePaths(gameDir);
    }

    @BeforeEach
    void serveFixtures() throws IOException {
        for (String name : new String[] {"interleaved.mp4", "fragmented.mp4", "silent.mp4", "audio.m4a", "tone.mp3",
                     "lossless.flac", "wave.wav", "picture-av1.mp4", "delayed-aac.mp4", "delayed-flac.mp4", "delayed-ec3.mp4"}) {
            try (var input = getClass().getResourceAsStream("/media/direct/" + name)) {
                files.put(name.split("\\.")[0], input.readAllBytes());
            }
        }
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::serve);
        server.start();
    }

    private URI url(String name) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/" + name + "?" + QUERY);
    }

    private void serve(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath().substring(1);
            if (!QUERY.equals(exchange.getRequestURI().getRawQuery())
                    || exchange.getRequestHeaders().containsKey("Cookie")
                    || exchange.getRequestHeaders().containsKey("Authorization")
                    || exchange.getRequestHeaders().containsKey("Referer")) {
                unexpectedRequests.add(path);
                exchange.sendResponseHeaders(400, -1);
                return;
            }
            if (path.equals("redirect")) {
                exchange.getResponseHeaders().set("Location", "/interleaved?" + QUERY);
                exchange.sendResponseHeaders(302, -1);
                return;
            }
            byte[] data = files.get(path);
            if (data == null) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            // 路径和 MIME 类型刻意不提供格式提示。
            exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
            String range = exchange.getRequestHeaders().getFirst("Range");
            boolean partial = range != null && !path.equals("sequential");
            int from = partial ? Integer.parseInt(range.substring(6, range.length() - 1)) : 0;
            rangeStarts.add(from);
            if (from >= data.length) {
                exchange.sendResponseHeaders(416, -1);
                return;
            }
            // 限制单次响应长度，让小样本也能覆盖续读。
            int end = partial ? Math.min(data.length, from + 3072) : data.length;
            if (partial)
                exchange.getResponseHeaders().set(
                        "Content-Range", "bytes " + from + "-" + (end - 1) + "/" + data.length);
            transferred.addAndGet(end - from);
            exchange.sendResponseHeaders(partial ? 206 : 200, end - from);
            exchange.getResponseBody().write(data, from, end - from);
        }
    }

    @AfterEach
    void closeServer() {
        server.stop(0);
        assertTrue(unexpectedRequests.isEmpty(), "Signed query changed or credentials were sent");
    }

    @ParameterizedTest
    @CsvSource({"interleaved,VIDEO", "redirect,VIDEO", "fragmented,VIDEO", "silent,SILENT_VIDEO", "audio,MP4_AUDIO",
            "tone,AUDIO", "lossless,AUDIO", "wave,AUDIO", "sequential,VIDEO", "picture-av1,SILENT_VIDEO"})
    void detectsActualTracksAndPreservesTheStoredLink(String name, DirectMediaLink kind) throws Exception {
        files.put("sequential", files.get("interleaved"));
        URI url = url(name);
        DirectMediaProbe media = DirectMediaProbe.inspect(url);
        assertEquals(kind, media.kind());
        assertTrue(media.seconds() >= 1 && media.seconds() <= 2);
        String marked = kind.store(url);
        String synced = PlaybackSync.withSync(marked, "direct-session", 500, 2000);
        assertEquals(marked, PlaybackSync.strip(synced));
        assertEquals(500, PlaybackSync.parse(synced).elapsedMillis());
        assertEquals(url, DirectMediaLink.location(synced));
        assertEquals(kind.hasVideo(), BiliVideoStreamResolver.hasVideo(synced));
        assertNull(BiliApiClient.extractVideoSelectionLenient(marked));
        assertEquals(BiliWhitelistManager.canonicalId(url.toString()), BiliWhitelistManager.canonicalId(synced));
        assertNotEquals(BiliWhitelistManager.canonicalId(url.toString().replace("%26", "&")),
                BiliWhitelistManager.canonicalId(synced));
        var prepared = ClientMediaPreparer.prepareAudioOnly(marked, synced, "fixture", false);
        assertEquals(synced, prepared.playUrl());
        assertEquals(kind == DirectMediaLink.SILENT_VIDEO ? ClientMediaPreparer.AudioPresence.ABSENT
                                                          : ClientMediaPreparer.AudioPresence.PRESENT,
                prepared.audioPresence());
    }

    @ParameterizedTest
    @ValueSource(strings = {"interleaved", "fragmented", "audio", "tone", "wave", "lossless"})
    void audioHandlerActuallyDecodesNonSilentPcm(String name) throws Exception {
        URI uri = url(name);
        var tagged = URI.create(DirectMediaProbe.inspect(uri).kind().store(uri)).toURL();
        var handler = new HttpAudioStreamHandler();
        assertTrue(handler.canHandle(tagged));
        try (var stream = handler.handle(tagged);
                var pcm = AudioSystem.getAudioInputStream(new AudioFormat(stream.getFormat().getSampleRate(), 16,
                                                                  stream.getFormat().getChannels(), true, false),
                        stream)) {
            assertEquals(24000f, pcm.getFormat().getSampleRate());
            byte[] samples = pcm.readAllBytes();
            assertTrue(samples.length >= 24000 * pcm.getFormat().getFrameSize() / 2);
            assertTrue(java.util.stream.IntStream.range(0, samples.length).anyMatch(i -> Math.abs(samples[i]) > 8));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"interleaved", "fragmented", "silent", "delayed-aac", "delayed-flac", "delayed-ec3"})
    void nativeVideoDecoderSeeksAndReturnsRealColorFrames(String name) throws Exception {
        String marked = DirectMediaProbe.inspect(url(name)).kind().store(url(name));
        var stream = BiliVideoStreamResolver.resolve(marked, 80);
        assertEquals(64, stream.sourceWidth());
        assertEquals(48, stream.sourceHeight());
        assertEquals(7, stream.codecId());
        try (var decoder = new Fmp4NativeVideoDecoder(
                     stream.url(), stream.codecId(), 64, 48, 4, true, false, "none", 650, 2000, stream.fps())) {
            try (var frame = decoder.getNextDecodedFrame()) {
                assertNotNull(frame);
                // 输出时间相对于跳播点。12 fps 视频在 650 ms 后的第一帧位于 666.666667 ms。
                assertEquals(16_666_667L, frame.ptsNanos(), 1000L);
                assertEquals(64 * 48 * 4, frame.byteLength());
                byte[] pixels = frame.data();
                assertTrue(java.util.stream.IntStream.range(0, pixels.length / 4)
                                .anyMatch(i -> pixels[4 * i] != pixels[4 * i + 1]));
            }
        }
    }

    @Test
    void av1UsesOnlyTheHardwareCandidate() throws Exception {
        var location = url("picture-av1");
        var marked = DirectMediaProbe.inspect(location).kind().store(location);
        var stream = BiliVideoStreamResolver.resolve(marked, 80);
        assertEquals(13, stream.codecId());
        assertEquals(1, stream.candidates().size());
        assertEquals(BiliVideoStreamResolver.DecodeMode.HARDWARE_REQUIRED, stream.candidates().getFirst().decodeMode());
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "NCPB_TEST_AV1_HW", matches = ".+")
    void decodesDirectAv1OnTheRequestedHardware() throws Exception {
        String marked = DirectMediaLink.SILENT_VIDEO.store(url("picture-av1"));
        try (var decoder = new Fmp4NativeVideoDecoder(
                     marked, 13, 128, 72, 2, true, false, System.getenv("NCPB_TEST_AV1_HW"), 0, 1000, 12);
                var frame = decoder.getNextDecodedFrame()) {
            assertTrue(decoder.isHardwareAccelerated());
            assertNotNull(frame);
            assertEquals(128 * 72 * 4, frame.byteLength());
        }
    }

    @Test
    void tailMetadataCanBeProbedWithoutDownloadingTheWholeFile() throws Exception {
        byte[] movie = files.get("interleaved");
        int moov = new String(movie, StandardCharsets.ISO_8859_1).indexOf("moov") - 4;
        int padding = 2 * 1024 * 1024;
        ByteBuffer padded = ByteBuffer.allocate(movie.length + padding);
        padded.put(movie, 0, moov).putInt(padding).putInt(0x66726565);
        padded.position(moov + padding).put(movie, moov, movie.length - moov);
        files.put("tail", padded.array());
        assertEquals(DirectMediaLink.VIDEO, DirectMediaProbe.inspect(url("tail")).kind());
        assertTrue(transferred.get() < padding / 10);
        files.put("sequential", padded.array());
        try (var input = new DirectMediaInput(url("sequential"))) {
            var track = DirectMp4.open(input).video();
            var packets = new AtomicInteger();
            track.read(input, 650, () -> packets.get() >= 2, (frame, pts) -> packets.incrementAndGet());
            assertEquals(2, packets.get());
        }
    }

    /** Leave several HTTP ranges between the initialization metadata and the first fragment. */
    private int addDistantFragments() {
        byte[] source = files.get("fragmented");
        int moof = new String(source, StandardCharsets.ISO_8859_1).indexOf("moof") - 4;
        int padding = 512 * 1024;
        ByteBuffer padded = ByteBuffer.allocate(source.length + padding);
        padded.put(source, 0, moof).putInt(padding).putInt(0x66726565);
        padded.position(moof + padding).put(source, moof, source.length - moof);
        files.put("distant", padded.array());
        return moof + padding;
    }

    @Test
    void automaticDurationIndexesDistantFragments() throws Exception {
        int firstFragment = addDistantFragments();
        var report = DirectMediaProbe.inspectAsync(url("distant")).get(5, TimeUnit.SECONDS);
        assertEquals(2, report.seconds());
        assertTrue(rangeStarts.stream().anyMatch(start -> start >= firstFragment));
    }

    @ParameterizedTest
    @ValueSource(strings = {"delayed-aac", "delayed-flac"})
    void decodedPcmFollowsMovieTimeBeforeAndAfterFirstSound(String name) throws Exception {
        byte[] full;
        int frameSize;
        var location = url(name);
        try (var stream = new HttpAudioStreamHandler().handle(URI.create(DirectMediaLink.VIDEO.store(location)).toURL())) {
            assertEquals(24000, stream.getFormat().getSampleRate());
            frameSize = stream.getFormat().getFrameSize();
            full = stream.readAllBytes();
        }
        int firstSound = 600 * 24 * frameSize;
        assertArrayEquals(new byte[firstSound], Arrays.copyOf(full, firstSound));
        assertTrue(energy(full, firstSound, 4800) > 100, "real tone at the end of the edit");
        for (long seekMillis : new long[]{250, 600, 853}) {
            byte[] seek = decodeAt(location, seekMillis);
            int offset = Math.toIntExact(seekMillis * 24 * frameSize);
            assertEquals(full.length - offset, seek.length, "remaining samples at " + seekMillis);
            // AAC's overlap is warmed with one compressed frame. Compare the waveform after the restart.
            int from = Math.max(firstSound - offset, 0);
            double error = 0;
            for (int i = from; i < from + 4800; i += 2)
                error += Math.abs(sample(seek, i) - sample(full, offset + i));
            assertTrue(error / 2400 < 12, "waveform differs at " + seekMillis + " ms: " + error / 2400);
            if (from > 0) assertArrayEquals(new byte[from], Arrays.copyOf(seek, from));
        }
    }

    @Test
    void positiveFragmentDecodeTimeAlsoLeavesSilence() throws Exception {
        byte[] data = files.get("fragmented").clone();
        // This fixture stores audio track 2 in version-1 tfdt boxes, without an edit list.
        for (var box : Mp4Boxes.children(ByteBuffer.wrap(data))) {
            if (!box.type().equals("moof")) continue;
            for (var traf : Mp4Boxes.children(box.data())) {
                if (traf.type().equals("traf") && traf.child("tfhd").data().getInt(4) == 2) {
                    var time = traf.child("tfdt").data();
                    time.putLong(4, time.getLong(4) + 14400);
                }
            }
        }
        files.put("late-fragments", data);
        byte[] original = decodeAt(url("fragmented"), 0);
        byte[] delayed = decodeAt(url("late-fragments"), 250);
        int gapBytes = (600 - 250) * 24 * 4;
        assertEquals(original.length + gapBytes, delayed.length);
        assertArrayEquals(new byte[gapBytes], Arrays.copyOf(delayed, gapBytes));
        long error = 0;
        for (int i = 0; i < original.length; i += 2)
            error += Math.abs(sample(original, i) - sample(delayed, gapBytes + i));
        assertTrue(2.0 * error / original.length < 12, "decoded AAC waveform after the gap");
    }

    @ParameterizedTest
    @CsvSource({"delayed-aac,0", "delayed-aac,250", "delayed-aac,853",
            "delayed-flac,0", "delayed-flac,250", "delayed-flac,853",
            "delayed-ec3,0", "delayed-ec3,250", "delayed-ec3,853"})
    void modernOutputFeedsSilenceThenDecodedSignal(String name, int seekMillis) throws Exception {
        var location = url(name);
        var request = PlaybackRequest.now(DirectMediaLink.VIDEO.store(location), null, "sync", seekMillis, 2100,
                null, null);
        List<float[]> output = new ArrayList<>();
        var consumed = new AtomicInteger();
        try (var registry = Mockito.mockStatic(ClientAudioOutputRegistry.class);
             var stereo = Mockito.mockConstruction(StereoOpenALHandler.class, (sink, context) -> {
                 Mockito.when(sink.observeFirstPcm(Mockito.any())).thenReturn(new StereoOpenALHandler.PcmQuality(0,0,0,0));
                 Mockito.when(sink.enqueuePcm(Mockito.any())).thenAnswer(call -> {
                     output.add(call.<float[][]>getArgument(0)[0]); return true;
                 });
             });
             var spatial = Mockito.mockConstruction(OpenALSpatialAudio.class, (sink, context) -> {
                 Mockito.when(sink.init(Mockito.anyInt(), Mockito.anyInt())).thenReturn(true);
                 Mockito.when(sink.getConsumedSamples()).thenAnswer(call -> (long) consumed.get());
                 Mockito.when(sink.isMediaDrained()).thenReturn(true);
                 Mockito.when(sink.updateFrame(Mockito.any(), Mockito.any(), Mockito.anyInt())).thenAnswer(call -> {
                     float[] bed = call.<float[][]>getArgument(0)[0];
                     assertEquals(bed.length, call.<Integer>getArgument(2) * 256);
                     output.add(bed);
                     consumed.addAndGet(bed.length);
                     return true;
                 });
             });
             var input = new DirectMediaInput(location);
             var pipe = new BlockingAudioPipe(512 * 1024)) {
            var track = DirectMp4.open(input).audio();
            track.prepare(input, seekMillis);
            var selection = AudioPipelineFactory.selectFmp4(track.audioConfig(), track.codec(), pipe,
                    new AtomicBoolean(), request, track.audioStart(seekMillis));
            try (var pipeline = assertInstanceOf(AudioPipelineFactory.Supported.class, selection).pipeline()) {
                track.read(input, seekMillis, () -> false, (frame, pts) -> pipeline.onAudioFrame(frame));
                pipeline.finish();
                if (pipeline instanceof DolbyEc3Pipeline) {
                    var capture = ArgumentCaptor.forClass(DolbyAudioHandler.class);
                    registry.verify(() -> ClientAudioOutputRegistry.register(capture.capture(), Mockito.isNull(),
                            Mockito.eq(request.startOffsetSeconds()), Mockito.eq(request.sessionId()), Mockito.isNull()));
                    var handler = capture.getValue();
                    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
                    while (pipeline.drainStatus() != AudioDrainStatus.DRAINED && System.nanoTime() < until) {
                        handler.tick(new float[]{1,0,0}, new float[3]);
                        Thread.sleep(1);
                    }
                    assertEquals(AudioDrainStatus.DRAINED, pipeline.drainStatus());
                } else {
                    registry.verify(() -> ClientAudioOutputRegistry.registerStereo(Mockito.any(), Mockito.isNull(),
                            Mockito.eq(request.startOffsetSeconds()), Mockito.eq(request.sessionId()), Mockito.isNull()));
                    if (pipeline instanceof FlacOpenALPipeline flac) {
                        try (var stream = flac.openTappedStream()) {
                            // Stop after the onset, before the synthetic output-drain tail.
                            int frames = Math.max(0, 600 - seekMillis) * 24 + 2400;
                            assertEquals(frames * stream.getFormat().getFrameSize(),
                                    stream.readNBytes(frames * stream.getFormat().getFrameSize()).length);
                        }
                    }
                }
                long onset = 0;
                boolean found = false;
                for (float[] block : output) {
                    for (float value : block) {
                        if (Math.abs(value) > 0.003) { found = true; break; }
                        onset++;
                    }
                    if (found) break;
                }
                int rate = (int) pipeline.format().getSampleRate();
                int expected = Math.max(0, 600 - seekMillis) * (rate / 1000);
                assertTrue(found, "no decoded tone reached the output");
                // EC-3 renders 256-sample blocks and the native decoder warms its overlap at a seek.
                int tolerance = pipeline instanceof DolbyEc3Pipeline ? 512 : 48;
                assertEquals(expected, onset, tolerance, "first audible sample");
            }
        }
    }

    private static byte[] decodeAt(URI location, long seekMillis) throws Exception {
        try (var input = new DirectMediaInput(location); var pipe = new BlockingAudioPipe(512 * 1024)) {
            var track = DirectMp4.open(input).audio();
            track.prepare(input, seekMillis);
            var selection = AudioPipelineFactory.selectFmp4(track.audioConfig(), track.codec(), pipe,
                    new AtomicBoolean(), null, track.audioStart(seekMillis));
            try (var pipeline = assertInstanceOf(AudioPipelineFactory.Supported.class, selection).pipeline()) {
                track.read(input, seekMillis, () -> false, (frame, pts) -> pipeline.onAudioFrame(frame));
                pipeline.finish();
                pipe.closeWriter();
                try (var pcm = pipeline instanceof FlacPcmPipeline flac ? flac.openDecodedStream()
                        : new AudioInputStream(pipe, pipeline.format(), AudioSystem.NOT_SPECIFIED)) {
                    return pcm.readAllBytes();
                }
            }
        }
    }

    private static int sample(byte[] pcm, int offset) {
        return (short) ((pcm[offset] & 255) | pcm[offset + 1] << 8);
    }

    private static double energy(byte[] pcm, int offset, int length) {
        long sum = 0;
        for (int i = offset; i < offset + length; i += 2) sum += Math.abs(sample(pcm, i));
        return 2.0 * sum / length;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void recordingUsesTheSameDiscAndRetainsCustomFields(boolean keepDisc) throws Exception {
        int firstFragment = addDistantFragments();
        var slot = PlatformBootstrap.disc("old", 2);
        var client = Mockito.mock(Minecraft.class);
        var callbacks = new LinkedBlockingQueue<Runnable>();
        Mockito.doAnswer(call -> callbacks.offer(call.getArgument(0))).when(client).execute(Mockito.any());
        try (var game = Mockito.mockStatic(Minecraft.class); var network = Mockito.mockStatic(NetworkHandler.class)) {
            game.when(Minecraft::getInstance).thenReturn(client);
            var burner = new DirectDiscBurn();
            burner.start(url("distant"), "自定义标题", 19, true, () -> slot, () -> true, tip -> {});
            Runnable completion = callbacks.poll(5, TimeUnit.SECONDS);
            assertNotNull(completion);
            assertFalse(rangeStarts.isEmpty());
            assertTrue(rangeStarts.stream().allMatch(start -> start < firstFragment));
            if (!keepDisc)
                slot.shrink(1);
            completion.run();
            if (!keepDisc) {
                network.verifyNoInteractions();
                return;
            }
            var capture = ArgumentCaptor.forClass(SetMusicIDMessage.class);
            network.verify(() -> NetworkHandler.sendToServer(capture.capture()));
            ItemMusicCD.SongInfo song = capture.getValue().song();
            assertEquals(DirectMediaLink.VIDEO.store(url("distant")), song.songUrl);
            assertEquals("自定义标题", song.songName);
            assertEquals(19, song.songTime);
            assertTrue(song.readOnly);
            assertEquals(song.songUrl, BiliWhitelistManager.resolveSong(song).get(2, TimeUnit.SECONDS).songUrl);
        }
    }

    @Test
    void rejectsWebPagesPlaylistsAndUnsupportedVideoBeforeBurning() {
        files.put("page", "<html><body>Movie</body></html>".getBytes(StandardCharsets.UTF_8));
        files.put("playlist", "#EXTM3U\n#EXTINF:8\nvideo.ts".getBytes(StandardCharsets.UTF_8));
        byte[] invalid = files.get("interleaved").clone();
        int entry = new String(invalid, StandardCharsets.ISO_8859_1).lastIndexOf("avc1");
        assertTrue(entry > 0);
        System.arraycopy("hvc1".getBytes(StandardCharsets.US_ASCII), 0, invalid, entry, 4);
        files.put("hevc", invalid);
        byte[] unsupportedAudio = files.get("interleaved").clone();
        int audioEntry = new String(unsupportedAudio, StandardCharsets.ISO_8859_1).lastIndexOf("mp4a");
        assertTrue(audioEntry > 0);
        System.arraycopy("alac".getBytes(StandardCharsets.US_ASCII), 0, unsupportedAudio, audioEntry, 4);
        files.put("unsupported-audio", unsupportedAudio);
        files.put("truncated", Arrays.copyOf(invalid, 100));
        for (String name : new String[] {"page", "playlist", "hevc", "unsupported-audio", "truncated"}) {
            assertThrows(IOException.class, () -> DirectMediaProbe.inspect(url(name)), name);
            var failure = assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> DirectMediaProbe.inspectAsync(url(name), 19).get(5, TimeUnit.SECONDS), name);
            assertInstanceOf(java.io.UncheckedIOException.class, failure.getCause());
        }
    }
}
