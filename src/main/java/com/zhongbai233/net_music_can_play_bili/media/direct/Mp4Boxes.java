package com.zhongbai233.net_music_can_play_bili.media.direct;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 读取经过边界检查的 ISO BMFF 盒；子盒视图共享原始元数据缓冲。 */
final class Mp4Boxes {
    record Header(String type, long size, int headerSize) {}
    record Box(String type, ByteBuffer payload) {
        ByteBuffer data() {
            return payload.duplicate();
        }
        Box child(String name) throws IOException {
            return Mp4Boxes.child(data(), name);
        }
        byte[] wrap() {
            return ByteBuffer.allocate(8 + payload.remaining())
                    .putInt(8 + payload.remaining())
                    .put(type.getBytes(StandardCharsets.ISO_8859_1))
                    .put(data())
                    .array();
        }
    }

    private Mp4Boxes() {}

    static Header header(ByteBuffer data, long available) throws IOException {
        if (data.remaining() < 8)
            throw new IOException("MP4 盒头不完整");
        long size = unsigned(data.getInt());
        String type = fourcc(data);
        int width = 8;
        if (size == 1) {
            if (data.remaining() < 8)
                throw new IOException("MP4 扩展盒头不完整");
            size = data.getLong();
            width = 16;
        } else if (size == 0) {
            size = available >= 0 ? available : Long.MAX_VALUE;
        }
        if (size < width || available >= 0 && size > available)
            throw new IOException("MP4 盒长度无效");
        return new Header(type, size, width);
    }

    static Header at(DirectMediaInput input, long offset) throws IOException {
        byte[] head = input.prefix(offset, 16);
        if (head.length == 0)
            return null;
        return header(ByteBuffer.wrap(head), input.length() < 0 ? -1 : input.length() - offset);
    }

    static List<Box> children(ByteBuffer payload) throws IOException {
        ByteBuffer data = payload.duplicate();
        var result = new ArrayList<Box>();
        while (data.hasRemaining()) {
            if (result.size() >= 16384)
                throw new IOException("MP4 子盒过多");
            int start = data.position();
            var head = header(data, data.remaining());
            int end = start + (int) head.size();
            result.add(new Box(head.type(), data.slice(data.position(), end - data.position())));
            data.position(end);
        }
        return result;
    }

    static Box child(ByteBuffer data, String name) throws IOException {
        for (Box box : children(data))
            if (name.equals(box.type()))
                return box;
        return null;
    }

    static Box required(Box parent, String name) throws IOException {
        Box child = parent == null ? null : parent.child(name);
        if (child == null)
            throw new IOException("MP4 缺少 " + name);
        return child;
    }

    static String fourcc(ByteBuffer in) {
        byte[] type = new byte[4];
        in.get(type);
        return new String(type, StandardCharsets.ISO_8859_1);
    }

    static long unsigned(int value) {
        return Integer.toUnsignedLong(value);
    }

    static int count(ByteBuffer data, int bytesPerEntry, int maximum) throws IOException {
        int n = data.getInt();
        if (n < 0 || n > maximum || (long) n * bytesPerEntry > data.remaining())
            throw new IOException("MP4 表项数量超出范围");
        return n;
    }
}
