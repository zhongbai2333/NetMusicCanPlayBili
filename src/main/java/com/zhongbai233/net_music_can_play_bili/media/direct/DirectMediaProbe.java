package com.zhongbai233.net_music_can_play_bili.media.direct;

import com.zhongbai233.net_music_can_play_bili.bili.Mp3FrameSync;
import com.zhongbai233.net_music_can_play_bili.util.concurrent.CancellableTaskFuture;
import com.zhongbai233.net_music_can_play_bili.util.concurrent.MediaIoExecutor;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ServiceLoader;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import javax.sound.sampled.spi.AudioFileReader;

/** 刻录前验证实际媒体字节，扩展名、Content-Type 和链接参数不决定轨道类型。 */
public record DirectMediaProbe(DirectMediaLink kind, String title, int seconds) {
    public static DirectMediaProbe inspect(URI location) throws IOException {
        try (var input = new DirectMediaInput(location)) {
            return inspect(location, input, 0);
        }
    }

    public static CancellableTaskFuture<DirectMediaProbe> inspectAsync(URI location) {
        return inspectAsync(location, 0);
    }

    /** 手填时长仍校验媒体格式和轨道，只省去推算分片时长所需的读取。 */
    public static CancellableTaskFuture<DirectMediaProbe> inspectAsync(URI location, int suppliedSeconds) {
        var input = new DirectMediaInput(location);
        var task = MediaIoExecutor.cancellable(() -> {
            try (input) {
                return inspect(location, input, suppliedSeconds);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }, input::cancel);
        task.orTimeout(45, TimeUnit.SECONDS).whenComplete((result, error) -> {
            if (error != null)
                task.cancelWorker();
        });
        return task;
    }

    private static DirectMediaProbe inspect(URI location, DirectMediaInput input, int suppliedSeconds) throws IOException {
        byte[] head = input.prefix(0, 32);
        String path = location.getPath();
        String name = path == null ? "" : path.substring(path.lastIndexOf('/') + 1).strip();
        if (name.isBlank())
            name = location.getHost();
        name = name.substring(0, Math.min(name.length(), 128)).replaceAll("\\p{Cntrl}", "");
        if (head.length >= 8 && switch (new String(head, 4, 4, StandardCharsets.ISO_8859_1)) {
                case "ftyp", "moov", "mdat", "wide", "free", "skip" -> true;
                default -> false;
            }) {
            var mp4 = DirectMp4.open(input);
            var kind = mp4.video() == null ? DirectMediaLink.MP4_AUDIO
                    : mp4.audio() == null  ? DirectMediaLink.SILENT_VIDEO
                                           : DirectMediaLink.VIDEO;
            if (mp4.audio() != null) {
                var audio = mp4.audio().audioConfig();
                if (audio.asc == null && audio.flacDfLa == null && !"ec-3".equals(audio.audioCodec))
                    throw new IOException("不支持的 MP4 音轨");
            }
            if (suppliedSeconds <= 0 && mp4.durationSeconds() <= 0)
                mp4.indexFragments(input);
            return new DirectMediaProbe(kind, name, suppliedSeconds > 0 ? suppliedSeconds : mp4.durationSeconds());
        }
        int detectedSeconds = audioSeconds(input, head);
        return new DirectMediaProbe(DirectMediaLink.AUDIO, name, suppliedSeconds > 0 ? suppliedSeconds : detectedSeconds);
    }

    private static int audioSeconds(DirectMediaInput input, byte[] head) throws IOException {
        long start = 0;
        if (head.length >= 10 && head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
            for (int i = 6; i < 10; i++) {
                if (head[i] < 0)
                    throw new IOException("无效的 ID3 长度");
                start = start * 128 + head[i];
            }
            start += 10 + (head[3] == 4 && (head[5] & 16) != 0 ? 10 : 0);
        }
        byte[] probe = input.prefix(start, 65536);
        if (probe.length >= 42 && new String(probe, 0, 4, StandardCharsets.US_ASCII).equals("fLaC")) {
            long info = ByteBuffer.wrap(probe).getLong(18);
            long rate = info >>> 44;
            if (rate > 0)
                return (int) Math.ceil((info & 0xfffffffffL) / (double) rate);
        }
        int offset = Mp3FrameSync.findFrameSync(probe, probe.length);
        if (offset >= 0 && offset < 4) {
            var frame = Mp3FrameSync.parseFrame(probe, offset, probe.length);
            int samples = frame.layer() == 3 ? 384 : frame.layer() == 1 && frame.version() != 3 ? 576 : 1152;
            for (int i = offset + 4; i + 12 <= Math.min(probe.length, offset + frame.frameLength()); i++) {
                int marker = ByteBuffer.wrap(probe).getInt(i);
                if ((marker == 0x58696e67 || marker == 0x496e666f) && (probe[i + 7] & 1) != 0) {
                    long frames = Integer.toUnsignedLong(ByteBuffer.wrap(probe).getInt(i + 8));
                    return (int) Math.ceil(frames * (double) samples / frame.sampleRate());
                }
            }
            return input.length() > start ? (int) Math.ceil((input.length() - start) / (double) frame.frameLength()
                                                    * samples / frame.sampleRate())
                                          : 0;
        }
        try (var file = openAudio(new ByteArrayInputStream(probe))) {
            if (file.getFrameLength() > 0 && file.getFormat().getFrameRate() > 0)
                return (int) Math.ceil(file.getFrameLength() / (double) file.getFormat().getFrameRate());
            return 0;
        } catch (UnsupportedAudioFileException | RuntimeException e) {
            throw new IOException("链接没有返回支持的音频或 MP4 文件", e);
        }
    }

    /** 传入可回退的文件流。NetMusic 的 AAC 提供程序遇到 WAV 头会提前抛异常。 */
    public static AudioInputStream openAudio(InputStream input) throws UnsupportedAudioFileException, IOException {
        input.mark(12);
        byte[] header = input.readNBytes(12);
        input.reset();
        String format = new String(header, StandardCharsets.ISO_8859_1);
        if (!(format.startsWith("RIFF") && format.endsWith("WAVE") || format.startsWith("FORM")
                    || format.startsWith(".snd"))) {
            return AudioSystem.getAudioInputStream(input);
        }
        for (var provider : ServiceLoader.load(AudioFileReader.class).stream().toList()) {
            if (provider.type().getModule() != AudioSystem.class.getModule())
                continue;
            try {
                return provider.get().getAudioInputStream(input);
            } catch (UnsupportedAudioFileException ignored) {
                // Java Sound 的读取器在拒绝格式时会将流恢复到文件头。
            }
        }
        throw new UnsupportedAudioFileException("不支持的音频文件编码");
    }
}
