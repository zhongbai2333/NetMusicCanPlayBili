package com.zhongbai233.net_music_can_play_bili.media.audio;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/** 从请求的电影时间到可听 PCM 的留白，以及解码器须先消耗的预滚。两者可同时存在。 */
public record AudioStartAlignment(double silenceSeconds, double trimSeconds) {
    public static final AudioStartAlignment NONE = new AudioStartAlignment(0, 0);

    public AudioStartAlignment {
        silenceSeconds = Math.max(0, silenceSeconds);
        trimSeconds = Math.max(0, trimSeconds);
    }

    public long silenceFrames(double sampleRate) {
        return Math.round(silenceSeconds * sampleRate);
    }

    public long trimFrames(double sampleRate) {
        return Math.round(trimSeconds * sampleRate);
    }

    /** FLAC 以拉取方式解码。按读取量产生静音，之后从真实 PCM 跳过预滚。 */
    public AudioInputStream alignDecoded(AudioInputStream source) {
        if (silenceSeconds == 0 && trimSeconds == 0) return source;
        var format = source.getFormat();
        int frameSize = format.getFrameSize();
        var input = new InputStream() {
            long silenceBytes = Math.min(silenceFrames(format.getSampleRate()), Long.MAX_VALUE / frameSize) * frameSize;
            boolean trimmed;
            volatile boolean closed;

            @Override
            public int read(byte[] data, int offset, int length) throws IOException {
                if (length == 0) return 0;
                if (closed) return -1;
                if (silenceBytes > 0) {
                    int bytes = (int) Math.min(silenceBytes, length);
                    Arrays.fill(data, offset, offset + bytes, (byte) 0);
                    silenceBytes -= bytes;
                    return bytes;
                }
                if (!trimmed) {
                    if (trimSeconds > 0) PcmStartupSeekPolicy.skipFixedOffset(source, format, (float) trimSeconds);
                    trimmed = true;
                }
                return source.read(data, offset, length);
            }

            @Override
            public int read() throws IOException {
                byte[] one = new byte[1];
                return read(one, 0, 1) > 0 ? one[0] & 255 : -1;
            }

            @Override
            public int available() throws IOException {
                if (closed) return 0;
                if (silenceBytes > 0) return (int) Math.min(silenceBytes, Integer.MAX_VALUE);
                return trimmed || trimSeconds == 0 ? source.available() : 0;
            }

            @Override
            public void close() throws IOException {
                closed = true;
                source.close();
            }
        };
        return new AudioInputStream(input, format, AudioSystem.NOT_SPECIFIED);
    }
}
