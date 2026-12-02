package com.zhongbai233.net_music_can_play_bili.media.pipeline;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** 将独立 AC-3/E-AC-3 帧与同一时刻的依赖子流组装成可以一次送入解码器的访问单元。 */
final class Eac3AccessUnitReader {
    /** ETSI TS 102 366 表 4.13 的 AC-3 码率，单位为 kbit/s。 */
    private static final int[] AC3_BITRATES = {
            32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384, 448, 512, 576, 640
    };

    private final BooleanSupplier cancelled;
    private final Consumer<byte[]> output;
    private final byte[] buffer = new byte[32 * 1024];
    private final ByteArrayOutputStream accessUnit = new ByteArrayOutputStream();
    private int buffered;
    private int nextDependentId;
    private int[] sampleSizes;
    private int sampleIndex;
    private int sampleRemaining;

    /** 同步读取线程通过回调交付完整的访问单元。 */
    Eac3AccessUnitReader(BooleanSupplier cancelled, Consumer<byte[]> output) {
        this.cancelled = cancelled;
        this.output = output;
    }

    /** 记录 fMP4 声明的样本边界；裸流根据下一个独立帧判断边界。 */
    void beginFragment(int[] sizes) {
        if (sampleRemaining > 0) {
            // 新 moof 已开始，上一段索引中缺失的字节不能从这一段补齐。
            finish();
        }
        sampleSizes = sizes;
        sampleIndex = 0;
        advanceSample();
    }

    /** 跳过空样本。索引耗尽后继续按同步头读取。 */
    private void advanceSample() {
        while (sampleSizes != null && sampleIndex < sampleSizes.length) {
            sampleRemaining = sampleSizes[sampleIndex++];
            if (sampleRemaining > 0) {
                return;
            }
        }
        sampleSizes = null;
        sampleRemaining = 0;
    }

    /** 读取一个 mdat 的负载或长度未知的裸流，保留跨读取和跨 mdat 的帧尾。 */
    long read(InputStream input, long length) throws IOException {
        long consumed = 0;
        while (!cancelled.getAsBoolean() && (length < 0 || consumed < length)) {
            int requested = buffer.length - buffered;
            if (length >= 0) {
                requested = (int) Math.min(requested, length - consumed);
            }
            if (sampleRemaining > 0) {
                requested = Math.min(requested, sampleRemaining);
            }
            int count = input.read(buffer, buffered, requested);
            if (count < 0) {
                if (length >= 0) {
                    throw new EOFException("EC-3 容器负载提前结束");
                }
                finish();
                break;
            }
            consumed += count;
            scan(buffered + count);
            if (sampleRemaining > 0) {
                sampleRemaining -= count;
                if (sampleRemaining == 0) {
                    finish();
                    advanceSample();
                }
            }
        }
        return consumed;
    }

    /** 仅在确认完整的同步帧边界后前进，保留末尾可能属于下次读取的同步头。 */
    private void scan(int end) {
        int offset = 0;
        while (offset < end) {
            int available = end - offset;
            if (buffer[offset] == 0x0B && (available == 1 || buffer[offset + 1] == 0x77)) {
                if (available < 6) {
                    break;
                }
                int size = frameSize(offset);
                if (size > available) {
                    break;
                }
                if (size != 0) {
                    if (!isDependent(offset)) {
                        emit();
                        accessUnit.write(buffer, offset, size);
                    } else if (accessUnit.size() > 0 && ((buffer[offset + 2] >>> 3) & 7) == nextDependentId) {
                        // 每个独立子流最多有八个按编号排列的依赖子流。
                        accessUnit.write(buffer, offset, size);
                        nextDependentId++;
                    }
                    offset += size;
                    continue;
                }
            }
            // 同步丢失后，不能把后续孤立的依赖帧接到旧的独立帧上。
            emit();
            offset++;
        }
        buffered = end - offset;
        if (buffered > 0 && offset > 0) {
            System.arraycopy(buffer, offset, buffer, 0, buffered);
        }
    }

    /** 两种同步帧共享同步字和 bsid 位置，但传统 AC-3 的同步字后是 CRC 而非帧长。 */
    private int frameSize(int offset) {
        int bsid = (buffer[offset + 5] & 0xFF) >>> 3;
        int rateCode = (buffer[offset + 4] & 0xFF) >>> 6;
        if (bsid <= 10) {
            int sizeCode = buffer[offset + 4] & 63;
            if (sizeCode / 2 >= AC3_BITRATES.length) {
                return 0;
            }
            int bitrate = AC3_BITRATES[sizeCode / 2];
            return switch (rateCode) {
                case 0 -> bitrate * 4;
                case 1 -> 2 * (bitrate * 320 / 147 + (sizeCode & 1));
                case 2 -> bitrate * 6;
                default -> 0;
            };
        }
        if (bsid > 16 || (buffer[offset + 2] & 0xC0) == 0xC0
                || (rateCode == 3 && (buffer[offset + 4] & 0x30) == 0x30)) {
            return 0;
        }
        int wordsMinusOne = ((buffer[offset + 2] & 7) << 8) | (buffer[offset + 3] & 0xFF);
        int size = 2 * (wordsMinusOne + 1);
        return size >= 7 ? size : 0;
    }

    /** 只有增强格式中 strmtyp 为 1 的帧属于依赖子流。 */
    private boolean isDependent(int offset) {
        return ((buffer[offset + 5] & 0xFF) >>> 3) > 10 && (buffer[offset + 2] & 0xC0) == 0x40;
    }

    /** 样本或输入自然结束时投递最后一组；已明确截断的依赖帧不能组成完整声场。 */
    void finish() {
        if (sampleRemaining > 0 || (buffered >= 6 && isDependent(0))) {
            accessUnit.reset();
        }
        buffered = 0;
        emit();
    }

    /** 每个访问单元只交付一次，后续写入不会改动已移交的字节。 */
    private void emit() {
        if (accessUnit.size() > 0 && !cancelled.getAsBoolean()) {
            output.accept(accessUnit.toByteArray());
        }
        accessUnit.reset();
        nextDependentId = 0;
    }
}
