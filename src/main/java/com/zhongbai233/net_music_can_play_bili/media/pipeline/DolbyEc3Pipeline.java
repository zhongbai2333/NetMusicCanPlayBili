package com.zhongbai233.net_music_can_play_bili.media.pipeline;

import com.zhongbai233.net_music_can_play_bili.bili.DolbyAudioHandler;
import com.zhongbai233.net_music_can_play_bili.client.audio.ClientAudioOutputRegistry;
import com.zhongbai233.net_music_can_play_bili.media.audio.AudioStartAlignment;
import net.minecraft.core.BlockPos;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.UUID;

public final class DolbyEc3Pipeline extends AbstractAudioPipeline {
    private final AudioFormat format = new AudioFormat(48000, 16, 2, true, false);
    private final Eac3AccessUnitReader accessUnits;
    private final AtomicBoolean cleaned = new AtomicBoolean(false);
    private final DolbyAudioHandler dolby;
    private long skipFramesRemaining;

    private long mdatBoxes;
    private long mdatBytes;
    private long ec3Frames;

    public DolbyEc3Pipeline(String container, AtomicBoolean ownerClosed) {
        this(container, ownerClosed, null);
    }

    public DolbyEc3Pipeline(String container, AtomicBoolean ownerClosed, BlockPos sourcePos) {
        this(container, ownerClosed, sourcePos, 0f);
    }

    public DolbyEc3Pipeline(String container, AtomicBoolean ownerClosed, BlockPos sourcePos, float startOffsetSeconds) {
        this(container, ownerClosed, sourcePos, startOffsetSeconds, startOffsetSeconds);
    }

    public DolbyEc3Pipeline(String container, AtomicBoolean ownerClosed, BlockPos sourcePos, float startOffsetSeconds,
            float timelineStartOffsetSeconds) {
        this(container, ownerClosed, sourcePos, startOffsetSeconds, timelineStartOffsetSeconds, "");
    }

    public DolbyEc3Pipeline(String container, AtomicBoolean ownerClosed, BlockPos sourcePos, float startOffsetSeconds,
            float timelineStartOffsetSeconds, String sessionId) {
        this(container, ownerClosed, sourcePos, startOffsetSeconds, timelineStartOffsetSeconds, sessionId, null);
    }

    public DolbyEc3Pipeline(String container, AtomicBoolean ownerClosed, BlockPos sourcePos, float startOffsetSeconds,
            float timelineStartOffsetSeconds, String sessionId, UUID ownerId) {
        this(container, ownerClosed, sourcePos, startOffsetSeconds, timelineStartOffsetSeconds, sessionId, ownerId,
                AudioStartAlignment.NONE);
    }

    DolbyEc3Pipeline(String container, AtomicBoolean ownerClosed, BlockPos sourcePos, float compressedSeekSeconds,
            float timelineStartOffsetSeconds, String sessionId, UUID ownerId, AudioStartAlignment start) {
        super(container, "ec-3", "Dolby Atmos", true);
        this.dolby = new DolbyAudioHandler(start);
        this.accessUnits = new Eac3AccessUnitReader(ownerClosed::get, this::enqueueAccessUnit);
        this.skipFramesRemaining = skipFrames(compressedSeekSeconds);
        ClientAudioOutputRegistry.register(dolby, sourcePos, timelineStartOffsetSeconds, sessionId, ownerId);
    }

    @Override
    public AudioFormat format() {
        return format;
    }

    @Override
    public void onMoof(int[] sampleSizes) {
        accessUnits.beginFragment(sampleSizes);
    }

    @Override
    public long onMdat(InputStream input, long length) throws IOException {
        long before = ec3Frames;
        mdatBytes += accessUnits.read(input, length);
        mdatBoxes++;
        return ec3Frames - before;
    }

    @Override
    public long decodedFrames() {
        return ec3Frames;
    }

    @Override
    public String statsSummary() {
        return "DolbyMdat=" + mdatBoxes
                + ", DolbyBytes=" + mdatBytes
                + ", DolbyFrames=" + ec3Frames
                + ", DolbyQueue=" + dolby.queuedFrames();
    }

    @Override
    public com.zhongbai233.net_music_can_play_bili.media.audio.AudioDrainStatus drainStatus() {
        return dolby.drainStatus();
    }

    @Override
    public void finish() {
        accessUnits.finish();
        dolby.finishInput();
    }

    @Override
    public void close() {
        if (cleaned.compareAndSet(false, true)) {
            ClientAudioOutputRegistry.unregister(dolby);
            dolby.cleanup();
        }
    }

    /** 跳播和计数按一个时间点的完整访问单元计算，依赖子流不另占一帧。 */
    private void enqueueAccessUnit(byte[] unit) {
        if (skipFramesRemaining > 0) {
            skipFramesRemaining--;
        } else if (dolby.enqueueFrame(unit)) {
            ec3Frames++;
        }
    }

    private static long skipFrames(float seconds) {
        if (seconds <= 0f) {
            return 0L;
        }
        return Math.max(0L, Math.round(seconds * 48000.0 / 1536.0));
    }
}
