package com.zhongbai233.net_music_can_play_bili.media.direct;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.BitSet;

import static com.zhongbai233.net_music_can_play_bili.media.direct.Mp4Boxes.*;

/** 单条轨的解码顺序、独立样本和呈现时间。普通 MP4 的交错数据按 chunk 表定位。 */
final class Mp4SampleIndex {
    private static final int MAX_SAMPLES = 2_000_000;
    private long[] offsets;
    private long[] pts;
    private int[] sizes;
    private final BitSet keys = new BitSet();
    private int count;
    private long endTime;
    private long dataEnd;

    Mp4SampleIndex(int capacity) {
        offsets = new long[capacity];
        pts = new long[capacity];
        sizes = new int[capacity];
    }

    int count() {
        return count;
    }
    long endTime() {
        return endTime;
    }
    long dataEnd() {
        return dataEnd;
    }
    long pts(int i) {
        return pts[i];
    }

    byte[] sample(DirectMediaInput input, int i) throws IOException {
        return input.bytes(offsets[i], sizes[i]);
    }

    void add(long offset, int size, long compositionTime, long decodeEnd, boolean key) throws IOException {
        if (offset < 0 || size <= 0 || size > 32 * 1024 * 1024 || count >= MAX_SAMPLES)
            throw new IOException("MP4 样本长度或数量无效");
        if (count == sizes.length) {
            int next = Math.min(MAX_SAMPLES, Math.max(32, count + count / 2));
            offsets = Arrays.copyOf(offsets, next);
            pts = Arrays.copyOf(pts, next);
            sizes = Arrays.copyOf(sizes, next);
        }
        dataEnd = Math.max(dataEnd, Math.addExact(offset, size));
        offsets[count] = offset;
        sizes[count] = size;
        pts[count] = compositionTime;
        if (key)
            keys.set(count);
        count++;
        endTime = Math.max(endTime, decodeEnd);
    }

    int startAt(long ticks, boolean video) {
        if (ticks <= 0)
            return 0;
        if (video) {
            for (int i = keys.previousSetBit(count - 1); i >= 0; i = keys.previousSetBit(i - 1))
                if (pts[i] <= ticks)
                    return i;
            return 0;
        }
        int low = 0, high = count;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (pts[mid] <= ticks)
                low = mid + 1;
            else
                high = mid;
        }
        return Math.max(0, low - 1);
    }

    static Mp4SampleIndex parse(Box table) throws IOException {
        Box sizeBox = table.child("stsz");
        Box compact = table.child("stz2");
        if (sizeBox == null && compact == null)
            return new Mp4SampleIndex(0);
        int[] lengths = sizes(sizeBox, compact);
        var index = new Mp4SampleIndex(lengths.length);
        if (lengths.length == 0)
            return index;
        Box chunkBox = table.child("co64");
        boolean wide = chunkBox != null;
        ByteBuffer chunks = (wide ? chunkBox : required(table, "stco")).data().position(4);
        int chunkCount = Mp4Boxes.count(chunks, wide ? 8 : 4, lengths.length);
        ByteBuffer map = required(table, "stsc").data().position(4);
        int runs = Mp4Boxes.count(map, 12, chunkCount);
        if (runs == 0 || map.getInt() != 1)
            throw new IOException("MP4 chunk 索引无效");
        int perChunk = 0, nextRun = 1;
        var durations = new TimeRuns(required(table, "stts"), lengths.length, false);
        Box ctts = table.child("ctts");
        var composition = ctts == null ? null : new TimeRuns(ctts, lengths.length, ctts.data().get(0) == 1);
        BitSet sync = new BitSet();
        Box stss = table.child("stss");
        if (stss != null) {
            ByteBuffer st = stss.data().position(4);
            int n = Mp4Boxes.count(st, 4, lengths.length);
            for (int i = 0; i < n; i++) {
                int sample = st.getInt();
                if (sample <= 0 || sample > lengths.length)
                    throw new IOException("MP4 关键帧索引无效");
                sync.set(sample - 1);
            }
        }
        long dts = 0;
        int sample = 0;
        for (int chunk = 1; chunk <= chunkCount; chunk++) {
            if (chunk == nextRun) {
                perChunk = map.getInt();
                if (map.getInt() != 1 || perChunk <= 0)
                    throw new IOException("暂不支持切换 MP4 样本描述");
                nextRun = --runs > 0 ? map.getInt() : Integer.MAX_VALUE;
                if (nextRun <= chunk)
                    throw new IOException("MP4 chunk 顺序无效");
            }
            long address = wide ? chunks.getLong() : unsigned(chunks.getInt());
            if (perChunk > lengths.length - sample)
                throw new IOException("MP4 chunk 与样本数不一致");
            for (int j = 0; j < perChunk; j++, sample++) {
                long pts = Math.addExact(dts, composition == null ? 0 : composition.next());
                dts = Math.addExact(dts, durations.next());
                index.add(address, lengths[sample], pts, dts, stss == null || sync.get(sample));
                address = Math.addExact(address, lengths[sample]);
            }
        }
        if (sample != lengths.length || runs != 0 || !durations.finished()
                || composition != null && !composition.finished())
            throw new IOException("MP4 样本表长度不一致");
        return index;
    }

    private static int[] sizes(Box regular, Box compact) throws IOException {
        ByteBuffer b = (regular != null ? regular : compact).data().position(4);
        int descriptor = b.getInt();
        int n = Mp4Boxes.count(b, regular != null && descriptor == 0 ? 4 : 0, MAX_SAMPLES);
        int[] out = new int[n];
        if (regular != null) {
            if (descriptor == 0)
                for (int i = 0; i < n; i++)
                    out[i] = b.getInt();
            else
                Arrays.fill(out, descriptor);
        } else {
            int bits = descriptor & 255;
            if ((bits != 4 && bits != 8 && bits != 16) || ((long) n * bits + 7) / 8 > b.remaining())
                throw new IOException("MP4 紧凑样本长度表无效");
            for (int i = 0, packed = 0; i < n; i++) {
                if (bits == 4 && i % 2 == 0)
                    packed = b.get() & 255;
                out[i] = bits == 16  ? b.getShort() & 65535
                        : bits == 8  ? b.get() & 255
                        : i % 2 == 0 ? packed >>> 4
                                     : packed & 15;
            }
        }
        return out;
    }

    private static final class TimeRuns {
        private final ByteBuffer data;
        private final boolean signed;
        private int runs, left;
        private long value;

        TimeRuns(Box box, int samples, boolean signed) throws IOException {
            this.data = box.data().position(4);
            this.signed = signed;
            runs = Mp4Boxes.count(data, 8, samples);
        }

        long next() throws IOException {
            if (left == 0) {
                if (runs-- <= 0 || (left = data.getInt()) <= 0)
                    throw new IOException("MP4 时间表提前结束");
                value = signed ? data.getInt() : unsigned(data.getInt());
            }
            left--;
            return value;
        }

        boolean finished() {
            return runs == 0 && left == 0;
        }
    }
}
