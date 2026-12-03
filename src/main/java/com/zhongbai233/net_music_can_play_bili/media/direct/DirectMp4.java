package com.zhongbai233.net_music_can_play_bili.media.direct;

import com.zhongbai233.net_music_can_play_bili.media.Fmp4ToMp4Converter;
import com.zhongbai233.net_music_can_play_bili.media.audio.AudioStartAlignment;

import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

import static com.zhongbai233.net_music_can_play_bili.media.direct.Mp4Boxes.*;

/** 直接 MP4 的音视频轨。每次播放独立定位文件偏移，多轨交错时只向对应解码器投递该轨的样本。 */
public final class DirectMp4 {
    private final Map<Integer, Defaults> defaults = new HashMap<>();
    private Track video;
    private Track audio;
    private double duration;
    private long nextBox;
    private int boxesRead;
    private boolean fragmented;

    private DirectMp4() {}

    public Track video() {
        return video;
    }
    public Track audio() {
        return audio;
    }
    public int durationSeconds() {
        return (int) Math.ceil(duration);
    }

    /** 只在媒体工作线程打开；尾部 moov 也可通过服务器的 Range 定位。 */
    public static DirectMp4 open(DirectMediaInput input) throws IOException {
        try {
            long address = 0;
            for (int i = 0; i < 65536; i++) {
                var box = at(input, address);
                if (box == null)
                    break;
                if ("moov".equals(box.type())) {
                    var movie = new DirectMp4();
                    movie.parseMovie(payload(input, address, box));
                    movie.checkSampleOffsets(input.length());
                    movie.nextBox = Math.addExact(address, box.size());
                    return movie;
                }
                address = Math.addExact(address, box.size());
            }
            throw new IOException("MP4 缺少 moov 元数据");
        } catch (BufferUnderflowException | IllegalArgumentException | IndexOutOfBoundsException
                | ArithmeticException e) {
            throw new IOException("无效的 MP4 元数据", e);
        }
    }

    private void checkSampleOffsets(long fileSize) throws IOException {
        if (fileSize >= 0
                && (audio != null && audio.samples.dataEnd() > fileSize
                        || video != null && video.samples.dataEnd() > fileSize)) {
            throw new IOException("MP4 样本超出文件范围");
        }
    }

    private static ByteBuffer payload(DirectMediaInput input, long address, Header head) throws IOException {
        long size = head.size() - head.headerSize();
        if (size > 32 * 1024 * 1024)
            throw new IOException("MP4 元数据过大");
        return ByteBuffer.wrap(input.bytes(Math.addExact(address, head.headerSize()), (int) size));
    }

    private void parseMovie(ByteBuffer bytes) throws IOException {
        var moov = new Box("moov", bytes);
        ByteBuffer mvhd = required(moov, "mvhd").data();
        long movieScale = timescale(mvhd);
        duration = durationTicks(mvhd) / (double) movieScale;
        String rejectedVideo = "", rejectedAudio = "";
        for (Box box : children(bytes)) {
            if (!"trak".equals(box.type()))
                continue;
            Box mdia = required(box, "mdia");
            String handler = fourcc(required(mdia, "hdlr").data().position(8));
            if (!"vide".equals(handler) && !"soun".equals(handler))
                continue;
            Box table = required(required(mdia, "minf"), "stbl");
            Box description = required(table, "stsd");
            ByteBuffer desc = description.data().position(4);
            if (desc.getInt() != 1)
                continue;
            var entries = children(desc);
            if (entries.size() != 1)
                throw new IOException("无效的 MP4 样本描述");
            Box entry = entries.getFirst();
            String codec = entry.type();
            boolean picture = "vide".equals(handler);
            if (picture && !(codec.equals("avc1") || codec.equals("avc3") || codec.equals("av01"))) {
                if (!codec.equals("jpeg") && !codec.equals("png "))
                    rejectedVideo = codec;
                continue;
            }
            if (!picture && !(codec.equals("mp4a") || codec.equals("ec-3") || codec.equals("fLaC"))) {
                rejectedAudio = codec;
                continue;
            }
            if (picture ? video != null : audio != null)
                continue;
            ByteBuffer mdhd = required(mdia, "mdhd").data();
            long scale = timescale(mdhd);
            ByteBuffer tkhd = required(box, "tkhd").data();
            int trackId = tkhd.getInt(tkhd.get(0) == 1 ? 20 : 12);
            int width = picture ? Short.toUnsignedInt(entry.data().getShort(24)) : 0;
            int height = picture ? Short.toUnsignedInt(entry.data().getShort(26)) : 0;
            if (picture && (width == 0 || height == 0 || (long) width * height > 8192L * 8192))
                throw new IOException("不支持的 MP4 画面尺寸");
            if (description.data().remaining() > 1024 * 1024) throw new IOException("MP4 样本描述过大");
            byte[] config;
            if (picture) {
                // VisualSampleEntry 的 78 字节固定头之后才是 avcC 或 av1C。
                Box visual = new Box(codec, entry.data().position(78).slice());
                config = required(visual, codec.equals("av01") ? "av1C" : "avcC").wrap();
            } else {
                ByteBuffer data = description.data();
                config = new byte[data.remaining()];
                data.get(config);
            }
            var track = new Track(trackId, codec, width, height, scale, readEdit(box, movieScale, scale), config,
                    Mp4SampleIndex.parse(table));
            if (picture)
                video = track;
            else
                audio = track;
            if (track.samples.count() > 0)
                duration = Math.max(duration, track.endSeconds());
        }
        if (video == null && !rejectedVideo.isEmpty())
            throw new IOException("不支持的视频编码 " + rejectedVideo + "（可用 H.264 或 AV1）");
        if (audio == null && !rejectedAudio.isEmpty())
            throw new IOException("不支持的 MP4 音频编码 " + rejectedAudio);
        if (video == null && audio == null)
            throw new IOException("MP4 中没有可播放的音轨或视频轨");
        Box mvex = moov.child("mvex");
        if (mvex != null) {
            fragmented = true;
            for (Box box : children(mvex.data())) {
                if ("trex".equals(box.type())) {
                    ByteBuffer b = box.data().position(4);
                    int id = b.getInt(), description = b.getInt();
                    defaults.put(id, new Defaults(description, unsigned(b.getInt()), b.getInt(), b.getInt()));
                }
                if ("mehd".equals(box.type())) {
                    ByteBuffer b = box.data();
                    long ticks = b.get(0) == 1 ? b.getLong(4) : unsigned(b.getInt(4));
                    duration = Math.max(duration, ticks / (double) movieScale);
                }
            }
        }
    }

    private static long timescale(ByteBuffer header) throws IOException {
        long scale = unsigned(header.getInt(header.get(0) == 1 ? 20 : 12));
        if (scale == 0)
            throw new IOException("MP4 时间基准无效");
        return scale;
    }

    private static long durationTicks(ByteBuffer header) {
        long ticks = header.get(0) == 1 ? header.getLong(24) : unsigned(header.getInt(16));
        return ticks < 0 || ticks == 0xffffffffL ? 0 : ticks;
    }

    private record Edit(long delay, long mediaStart) {
        long shift() {
            return delay - mediaStart;
        }
    }

    private static Edit readEdit(Box track, long movieScale, long scale) throws IOException {
        Box edts = track.child("edts");
        Box elst = edts == null ? null : edts.child("elst");
        if (elst == null)
            return new Edit(0, 0);
        ByteBuffer b = elst.data();
        boolean wide = b.get(0) == 1;
        b.position(4);
        int n = Mp4Boxes.count(b, wide ? 20 : 12, 1024);
        long delay = 0;
        for (int i = 0; i < n; i++) {
            long length = wide ? b.getLong() : unsigned(b.getInt());
            long start = wide ? b.getLong() : b.getInt();
            if (b.getInt() != 65536)
                throw new IOException("不支持 MP4 变速剪辑");
            if (start >= 0) {
                if (i + 1 != n)
                    throw new IOException("不支持多段 MP4 剪辑");
                return new Edit(Math.round(delay * (double) scale / movieScale), start);
            }
            if (start != -1 || length < 0)
                throw new IOException("MP4 剪辑时间无效");
            delay = Math.addExact(delay, length);
        }
        return new Edit(0, 0);
    }

    /** 无显式时长的分片文件在刻录时读取各段的时间表。 */
    public void indexFragments(DirectMediaInput input) throws IOException {
        while (readNextFragment(input)) {
            // 只读取各个分片的样本表。实际媒体数据由选中的轨道读取。
        }
    }

    private boolean readNextFragment(DirectMediaInput input) throws IOException {
        try {
            while (fragmented) {
                if (++boxesRead > 250_000)
                    throw new IOException("MP4 分片过多");
                long address = nextBox;
                Header head = at(input, address);
                if (head == null) {
                    fragmented = false;
                    return false;
                }
                nextBox = Math.addExact(address, head.size());
                if (head.type().equals("moof")) {
                    parseFragment(payload(input, address, head), address);
                    checkSampleOffsets(input.length());
                    for (Track track : new Track[] {audio, video}) {
                        if (track != null && track.samples.count() > 0)
                            duration = Math.max(duration, track.endSeconds());
                    }
                    return true;
                }
            }
            return false;
        } catch (BufferUnderflowException | IllegalArgumentException | IndexOutOfBoundsException
                | ArithmeticException e) {
            throw new IOException("无效的 MP4 分片", e);
        }
    }

    private void parseFragment(ByteBuffer moof, long address) throws IOException {
        long previousEnd = address;
        for (Box box : children(moof)) {
            if (!"traf".equals(box.type()))
                continue;
            ByteBuffer h = required(box, "tfhd").data();
            int flags = h.getInt() & 0xffffff;
            int id = h.getInt();
            Track track = video != null && id == video.id ? video : audio != null && id == audio.id ? audio : null;
            Defaults trex = defaults.getOrDefault(id, new Defaults(1, 0, 0, 0));
            long base = (flags & 1) != 0 ? h.getLong() : (flags & 0x20000) != 0 ? address : previousEnd;
            int desc = (flags & 2) != 0 ? h.getInt() : trex.description();
            if (track != null && desc != 1)
                throw new IOException("不支持切换分片编码");
            long duration = (flags & 8) != 0 ? unsigned(h.getInt()) : trex.duration();
            int size = (flags & 16) != 0 ? h.getInt() : trex.size();
            int sampleFlags = (flags & 32) != 0 ? h.getInt() : trex.flags();
            long time = track != null ? track.samples.endTime() : 0;
            Box tfdt = box.child("tfdt");
            if (tfdt != null) {
                ByteBuffer t = tfdt.data();
                time = t.get(0) == 1 ? t.getLong(4) : unsigned(t.getInt(4));
            }
            long cursor = base;
            for (Box run : children(box.data())) {
                if (!"trun".equals(run.type()))
                    continue;
                ByteBuffer b = run.data();
                int versionFlags = b.getInt();
                int n = Mp4Boxes.count(b, 4 * Integer.bitCount(versionFlags & 0xf00), 2_000_000);
                if ((versionFlags & 1) != 0)
                    cursor = Math.addExact(base, b.getInt());
                int firstFlags = (versionFlags & 4) != 0 ? b.getInt() : sampleFlags;
                for (int i = 0; i < n; i++) {
                    long delta = (versionFlags & 0x100) == 0 ? duration : unsigned(b.getInt());
                    int bytes = (versionFlags & 0x200) == 0 ? size : b.getInt();
                    int sf = (versionFlags & 0x400) != 0 ? b.getInt() : i == 0 ? firstFlags : sampleFlags;
                    long composition = 0;
                    if ((versionFlags & 0x800) != 0)
                        composition = (versionFlags >>> 24) == 1 ? b.getInt() : unsigned(b.getInt());
                    if (bytes < 0 || delta < 0)
                        throw new IOException("无效的 MP4 分片样本");
                    long end = Math.addExact(time, delta);
                    if (track != null)
                        track.samples.add(cursor, bytes, Math.addExact(time, composition), end, (sf & 0x10000) == 0);
                    cursor = Math.addExact(cursor, bytes);
                    time = end;
                }
            }
            previousEnd = cursor;
        }
    }

    private record Defaults(int description, long duration, int size, int flags) {}

    /** 单轨配置和样本读取，时间戳以实际呈现顺序传给原有的解码器。 */
    public final class Track {
        private final int id, width, height;
        private final String codec;
        private final long scale;
        private final Edit edit;
        private final byte[] config;
        private final Mp4SampleIndex samples;

        private Track(int id, String codec, int width, int height, long scale, Edit edit, byte[] config,
                Mp4SampleIndex samples) {
            this.id = id;
            this.codec = codec;
            this.width = width;
            this.height = height;
            this.scale = scale;
            this.edit = edit;
            this.config = config;
            this.samples = samples;
        }

        public int width() {
            return width;
        }
        public int height() {
            return height;
        }
        public int codecId() {
            return "av01".equals(codec) ? 13 : 7;
        }
        public String codec() {
            return codec;
        }
        public byte[] configuration() {
            return config.clone();
        }
        public Fmp4ToMp4Converter.ParseResult audioConfig() {
            return Fmp4ToMp4Converter.parseAudioDescription(config);
        }
        public int fps() {
            return samples.endTime() > 0
                    ? (int) Math.clamp(Math.round(samples.count() * (double) scale / samples.endTime()), 1L, 240L)
                    : 30;
        }

        private int firstSample(long offsetMillis) {
            long movieTicks = Math.round(offsetMillis * (double) scale / 1000);
            long ticks = (width == 0 ? Math.max(movieTicks, edit.delay()) : movieTicks) - edit.shift();
            int first = samples.startAt(ticks, width > 0);
            // AAC 和 EC-3 的重叠窗需要前一帧，音频管线会丢弃这段预滚 PCM。
            return ("mp4a".equals(codec) || "ec-3".equals(codec)) ? Math.max(0, first - 1) : first;
        }

        /** 空剪辑在电影时间线上留白，媒体起点之前的解码预滚则要从 PCM 中裁掉。 */
        public AudioStartAlignment audioStart(long offsetMillis) {
            if (samples.count() == 0) return AudioStartAlignment.NONE;
            double requested = offsetMillis / 1000.0;
            double first = (samples.pts(firstSample(offsetMillis)) + (double) edit.shift()) / scale;
            double audible = Math.max(Math.max(requested, first), edit.delay() / (double) scale);
            return new AudioStartAlignment(audible - requested, audible - first);
        }

        private double endSeconds() {
            return (samples.endTime() + (double) edit.shift()) / scale;
        }

        public void prepare(DirectMediaInput input, long offsetMillis) throws IOException {
            double target = width == 0 ? Math.max(offsetMillis / 1000.0, edit.delay() / (double) scale)
                                       : offsetMillis / 1000.0;
            while (fragmented && (samples.count() == 0 || endSeconds() <= target)) {
                if (!readNextFragment(input))
                    break;
            }
        }

        public void read(DirectMediaInput input, long offsetMillis, BooleanSupplier stopped, SampleConsumer consumer)
                throws IOException {
            prepare(input, offsetMillis);
            int index = firstSample(offsetMillis);
            do {
                while (index < samples.count() && !stopped.getAsBoolean()) {
                    long nanos = Math.round((samples.pts(index) + (double) edit.shift()) * (1_000_000_000D / scale));
                    consumer.accept(samples.sample(input, index), nanos);
                    index++;
                }
            } while (!stopped.getAsBoolean() && readNextFragment(input));
        }
    }

    /** 消费一份已完整解复用的压缩样本及其媒体时间。 */
    @FunctionalInterface
    public interface SampleConsumer {
        void accept(byte[] data, long ptsNanos) throws IOException;
    }
}
