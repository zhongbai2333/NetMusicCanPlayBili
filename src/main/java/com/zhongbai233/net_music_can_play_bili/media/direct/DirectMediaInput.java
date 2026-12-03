package com.zhongbai233.net_music_can_play_bili.media.direct;

import com.zhongbai233.net_music_can_play_bili.media.stream.HttpRangeHeaders;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;

/** 单个读者拥有的可定位 HTTP 流。相邻的样本复用连接，不支持 Range 时顺序读过间隔。 */
public final class DirectMediaInput extends InputStream {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final URI original;
    private final byte[] buffer = new byte[65536];
    private volatile InputStream body;
    private volatile boolean closed;
    private boolean ranges;
    private String validator;
    private long position;
    private long networkPosition;
    private long responseEnd = -1;
    private long length = -1;
    private long bufferStart;
    private int buffered;

    public DirectMediaInput(URI original) {
        this.original = original == null ? null : DirectMediaLink.location(original.toString());
        if (this.original == null)
            throw new IllegalArgumentException("无效的 HTTP(S) 媒体地址");
    }

    public long length() {
        return length;
    }

    /** 定位读取，不改变流式消费者的逻辑游标。 */
    public byte[] bytes(long offset, int count) throws IOException {
        byte[] result = prefix(offset, count);
        if (result.length != count)
            throw new EOFException("媒体文件提前结束");
        return result;
    }

    /** 文件不足指定长度时只返回已有数据。 */
    public byte[] prefix(long offset, int count) throws IOException {
        if (offset < 0 || count < 0 || count > 32 * 1024 * 1024 || offset > Long.MAX_VALUE - count)
            throw new IOException("媒体数据范围无效");
        byte[] result = new byte[count];
        int done = 0;
        while (done < count) {
            int n = readAt(offset + done, result, done, count - done);
            if (n < 0)
                break;
            done += n;
        }
        return done == count ? result : Arrays.copyOf(result, done);
    }

    @Override
    public int read(byte[] dest, int off, int len) throws IOException {
        java.util.Objects.checkFromIndexSize(off, len, dest.length);
        if (len == 0)
            return 0;
        int n = readAt(position, dest, off, len);
        if (n > 0)
            position += n;
        return n;
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
    }

    private int readAt(long offset, byte[] dest, int off, int remaining) throws IOException {
        checkOpen();
        if (length >= 0 && offset >= length)
            return -1;
        if (offset < bufferStart || offset - bufferStart >= buffered) {
            if (body == null || offset < networkPosition || ranges && offset - networkPosition > buffer.length
                    || responseEnd >= 0 && offset >= responseEnd) {
                open(offset);
            }
            if (body == null)
                return -1;
            InputStream current = body;
            if (offset > networkPosition)
                current.skipNBytes(offset - networkPosition);
            bufferStart = offset;
            buffered = current.readNBytes(buffer, 0, buffer.length);
            networkPosition = offset + buffered;
            if (buffered == 0) {
                if (length >= 0 && offset < length)
                    throw new EOFException("媒体响应被截断");
                return -1;
            }
        }
        int start = (int) (offset - bufferStart);
        int n = Math.min(remaining, buffered - start);
        System.arraycopy(buffer, start, dest, off, n);
        return n;
    }

    private void open(long offset) throws IOException {
        InputStream previous = body;
        if (previous != null)
            previous.close();
        body = null;
        URI target = original;
        for (int hops = 0; hops <= 5; hops++) {
            checkOpen();
            HttpRequest request = HttpRequest.newBuilder(target)
                                          .timeout(Duration.ofSeconds(15))
                                          .header("Range", "bytes=" + offset + "-")
                                          .header("Accept-Encoding", "identity")
                                          .GET()
                                          .build();
            HttpResponse<InputStream> response;
            try {
                response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("已取消媒体请求", e);
            }
            int status = response.statusCode();
            InputStream stream = response.body();
            try {
                if (HttpRangeHeaders.isRedirectStatus(status)) {
                    String next = response.headers()
                                          .firstValue("Location")
                                          .orElseThrow(() -> new IOException("媒体重定向缺少地址"));
                    try {
                        target = DirectMediaLink.location(target.resolve(next).toString());
                    } catch (IllegalArgumentException error) {
                        throw new IOException("无效的媒体重定向");
                    }
                    if (target == null)
                        throw new IOException("无效的媒体重定向");
                    continue;
                }
                if (status == 416 && offset > 0 && (length < 0 || offset >= length))
                    return;
                if (status != 200 && status != 206)
                    throw new IOException("媒体服务器返回 HTTP " + status);
                String stamp = response.headers().firstValue("ETag")
                        .or(() -> response.headers().firstValue("Last-Modified")).orElse(null);
                if (validator != null && stamp != null && !validator.equals(stamp))
                    throw new IOException("读取期间远端文件已更新");
                if (stamp != null) validator = stamp;
                long previousLength = length;
                ranges = status == 206;
                if (ranges) {
                    var range = HttpRangeHeaders.parseContentRange(
                            response.headers().firstValue("Content-Range").orElse(""));
                    if (!range.isKnown() || range.start() != offset || range.endInclusive() == Long.MAX_VALUE)
                        throw new IOException("媒体服务器返回了错误的字节范围");
                    length = range.totalLength();
                    responseEnd = range.endInclusive() + 1;
                    if (length >= 0 && responseEnd > length)
                        throw new IOException("媒体范围超过文件长度");
                    networkPosition = offset;
                } else {
                    length = response.headers().firstValueAsLong("Content-Length").orElse(-1);
                    responseEnd = length;
                    networkPosition = 0;
                }
                if (previousLength >= 0 && length >= 0 && previousLength != length)
                    throw new IOException("读取期间远端文件长度已变更");
                if (length < 0) length = previousLength;
                synchronized (this) {
                    checkOpen();
                    body = stream;
                }
                return;
            } finally {
                if (body != stream)
                    stream.close();
            }
        }
        throw new IOException("媒体重定向过多");
    }

    private void checkOpen() throws IOException {
        if (closed || Thread.currentThread().isInterrupted())
            throw new IOException("已取消媒体读取");
    }

    public void cancel() {
        try {
            close();
        } catch (IOException ignored) {
            // 请求已取消，无需再次关闭出错的响应体。
        }
    }

    @Override
    public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        if (body != null)
            body.close();
    }
}
