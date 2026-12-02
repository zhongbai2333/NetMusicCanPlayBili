package com.zhongbai233.net_music_can_play_bili.media.codec;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class Eac3AtmosParserTest {
    /** 此 EMDF 包含一个字节的 OAMD、两个字节的 JOC 和八位主保护字段。 */
    private byte[] metadata() {
        return HexFormat.of().parseHex("5838000b02c20253704094ab404000");
    }

    @Test
    void readsBothPayloadsAtEveryBitAlignment() {
        byte[] block = metadata();
        for (int shift = 0; shift < 8; shift++) {
            byte[] frame = new byte[block.length + (shift == 0 ? 0 : 1)];
            for (int bit = 0; bit < block.length * 8; bit++) {
                int value = (block[bit / 8] >>> (7 - bit % 8)) & 1;
                int destination = bit + shift;
                frame[destination / 8] |= (byte) (value << (7 - destination % 8));
            }
            var blocks = Eac3AtmosParser.findEmdfBlocks(frame);
            assertEquals(1, blocks.size(), "偏移 " + shift);
            assertArrayEquals(block, blocks.getFirst());
            assertArrayEquals(new byte[] {0x53}, Eac3AtmosParser.extractOamdPayload(blocks.getFirst()));
            assertArrayEquals(new byte[] {(byte) 0xA5, 0x5A}, Eac3AtmosParser.extractJocPayload(blocks.getFirst()));
        }
    }

    @Test
    void falseSyncWithPlausibleLengthCannotHideAnotherContainer() {
        byte[] block = metadata();
        byte[] frame = new byte[5 + block.length];
        frame[0] = 0x58;
        frame[1] = 0x38;
        frame[3] = (byte) (frame.length - 4);
        System.arraycopy(block, 0, frame, 5, block.length);
        var blocks = Eac3AtmosParser.findEmdfBlocks(frame);
        assertNull(Eac3AtmosParser.extractJocPayload(blocks.getFirst()));
        assertArrayEquals(block, blocks.getLast());
        assertArrayEquals(new byte[] {0x53}, Eac3AtmosParser.extractOamdPayload(blocks.getLast()));
    }

    @Test
    void truncatedContainersAndOversizedPayloadsAreIgnored() {
        byte[] truncated = Arrays.copyOf(metadata(), metadata().length - 1);
        assertEquals(0, Eac3AtmosParser.findEmdfBlocks(truncated).size());
        assertNull(Eac3AtmosParser.extractOamdPayload(truncated));
        byte[] oversized = metadata();
        Arrays.fill(oversized, 6, oversized.length, (byte) 0xFF);
        assertNull(Eac3AtmosParser.extractJocPayload(oversized));
        byte[] badPadding = metadata();
        badPadding[badPadding.length - 1] |= 1;
        assertNull(Eac3AtmosParser.extractJocPayload(badPadding));
    }
}
