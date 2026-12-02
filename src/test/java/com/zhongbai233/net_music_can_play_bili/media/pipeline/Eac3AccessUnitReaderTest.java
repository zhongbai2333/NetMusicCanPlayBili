package com.zhongbai233.net_music_can_play_bili.media.pipeline;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Eac3AccessUnitReaderTest {
    private final List<byte[]> units = new ArrayList<>();
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final Eac3AccessUnitReader reader = new Eac3AccessUnitReader(cancelled::get, units::add);

    @Test
    void readsLegacyCoreAndDependentFramesAsOneUnitAcrossSingleByteReads() throws IOException {
        // 与 7.1 回归样片相同的 48 kHz AC-3 独立帧及 E-AC-3 依赖子流。
        byte[] core = ac3(2304, 0x22);
        byte[] dependent = ec3(2304, 1, 0);
        byte[] first = join(core, dependent, ec3(16, 1, 1));
        byte[] second = join(ec3(32, 0, 0), dependent);
        byte[] stream = join(dependent, first, second);
        ByteArrayInputStream input = new ByteArrayInputStream(stream) {
            @Override
            public synchronized int read(byte[] data, int offset, int length) {
                return super.read(data, offset, Math.min(length, 1));
            }
        };
        assertEquals(stream.length, reader.read(input, -1));
        reader.finish();
        assertEquals(2, units.size());
        assertArrayEquals(first, units.get(0));
        assertArrayEquals(second, units.get(1));
    }

    @Test
    void indexedSamplesFlushImmediatelyAndSurviveSplitMediaBoxes() throws IOException {
        byte[] core = ac3(2304, 0x22);
        byte[] dependent = ec3(2304, 1, 0);
        byte[] single = ec3(80, 0, 0);
        reader.beginFragment(new int[] {core.length + dependent.length, single.length});
        reader.read(new ByteArrayInputStream(core), core.length);
        assertTrue(units.isEmpty());
        byte[] continuation = join(dependent, single);
        reader.read(new ByteArrayInputStream(continuation), continuation.length);
        assertEquals(2, units.size());
        assertArrayEquals(join(core, dependent), units.get(0));
        assertArrayEquals(single, units.get(1));
        reader.finish();
        assertEquals(2, units.size());
    }

    @Test
    void unindexedFragmentsPreservePartialHeadersAndFlushOnceAtEnd() throws IOException {
        byte[] core = ec3(48, 0, 0);
        byte[] dependent = ec3(20, 1, 0);
        byte[] data = join(core, dependent);
        for (byte value : data) {
            reader.read(new ByteArrayInputStream(new byte[] {value}), 1);
        }
        assertTrue(units.isEmpty());
        reader.finish();
        reader.finish();
        assertEquals(1, units.size());
        assertArrayEquals(data, units.getFirst());
    }

    @Test
    void derivesLegacyFrameSizesAtAllThreeSampleRates() throws IOException {
        byte[] even44100 = ac3(138, 0x40);
        byte[] odd44100 = ac3(140, 0x41);
        byte[] at32000 = ac3(192, 0x80);
        byte[] at48000 = ac3(128, 0);
        byte[] data = join(even44100, odd44100, at32000, at48000);
        reader.read(new ByteArrayInputStream(data), -1);
        assertEquals(4, units.size());
        assertArrayEquals(even44100, units.get(0));
        assertArrayEquals(odd44100, units.get(1));
        assertArrayEquals(at32000, units.get(2));
        assertArrayEquals(at48000, units.get(3));
    }

    @Test
    void discardsATruncatedDependentFrameAndKeepsPrecedingUnits() throws IOException {
        byte[] first = ec3(32, 0, 0);
        byte[] incomplete = join(ec3(40, 0, 0), Arrays.copyOf(ec3(32, 1, 0), 9));
        reader.read(new ByteArrayInputStream(join(first, incomplete)), -1);
        assertEquals(1, units.size());
        assertArrayEquals(first, units.getFirst());
    }

    @Test
    void truncatedIndexedSampleAndCancellationDoNotReleasePartialAudio() throws IOException {
        byte[] core = ec3(32, 0, 0);
        reader.beginFragment(new int[] {64});
        assertThrows(EOFException.class, () -> reader.read(new ByteArrayInputStream(core), 64));
        reader.finish();
        assertTrue(units.isEmpty());
        reader.beginFragment(null);
        reader.read(new ByteArrayInputStream(core), core.length);
        cancelled.set(true);
        reader.finish();
        assertTrue(units.isEmpty());
    }

    @Test
    void newFragmentDropsAnUnfinishedIndexedSampleBeforeReadingTheNextOne() throws IOException {
        byte[] core = ec3(32, 0, 0);
        byte[] dependent = ec3(48, 1, 0);
        reader.beginFragment(new int[] {core.length + dependent.length});
        byte[] truncated = join(core, Arrays.copyOf(dependent, 11));
        reader.read(new ByteArrayInputStream(truncated), truncated.length);
        byte[] next = ec3(64, 0, 0);
        reader.beginFragment(new int[] {next.length});
        reader.read(new ByteArrayInputStream(next), next.length);
        assertEquals(1, units.size());
        assertArrayEquals(next, units.getFirst());
    }

    /** 生成带有 CRC 字段的传统同步头；帧内部的同步字必须作为音频字节保留。 */
    private byte[] ac3(int size, int rateAndSizeCode) {
        byte[] frame = new byte[size];
        frame[0] = 0x0B;
        frame[1] = 0x77;
        frame[2] = (byte) 0xFD;
        frame[3] = 0x0D;
        frame[4] = (byte) rateAndSizeCode;
        frame[5] = 0x30;
        frame[12] = 0x0B;
        frame[13] = 0x77;
        return frame;
    }

    /** 生成字长和子流标识可控的 E-AC-3 同步头。 */
    private byte[] ec3(int size, int type, int id) {
        byte[] frame = new byte[size];
        int wordsMinusOne = size / 2 - 1;
        frame[0] = 0x0B;
        frame[1] = 0x77;
        frame[2] = (byte) ((type << 6) | (id << 3) | (wordsMinusOne >>> 8));
        frame[3] = (byte) wordsMinusOne;
        frame[4] = 0x30;
        frame[5] = (byte) 0x80;
        return frame;
    }

    /** 按给定顺序拼接输入流或预期访问单元。 */
    private byte[] join(byte[]... parts) {
        byte[] result = new byte[Arrays.stream(parts).mapToInt(part -> part.length).sum()];
        int offset = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, result, offset, part.length);
            offset += part.length;
        }
        return result;
    }
}
