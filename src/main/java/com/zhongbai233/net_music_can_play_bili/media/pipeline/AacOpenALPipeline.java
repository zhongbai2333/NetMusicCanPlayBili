package com.zhongbai233.net_music_can_play_bili.media.pipeline;

import com.zhongbai233.net_music_can_play_bili.media.audio.AudioStartAlignment;
import com.zhongbai233.net_music_can_play_bili.client.audio.ClientAudioOutputRegistry;
import com.zhongbai233.net_music_can_play_bili.bili.StereoOpenALHandler;
import com.zhongbai233.net_music_can_play_bili.media.audio.PcmPlanarConverter;
import net.minecraft.core.BlockPos;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.UUID;

public final class AacOpenALPipeline extends AbstractAudioPipeline {
    private final AacFrameDecoder decoder;
    private final AtomicBoolean cleaned = new AtomicBoolean(false);
    private final StereoOpenALHandler stereo;

    public AacOpenALPipeline(byte[] asc, AtomicBoolean ownerClosed) {
        this(asc, ownerClosed, null);
    }

    public AacOpenALPipeline(byte[] asc, AtomicBoolean ownerClosed, BlockPos sourcePos) {
        this(asc, ownerClosed, sourcePos, 0f);
    }

    public AacOpenALPipeline(byte[] asc, AtomicBoolean ownerClosed, BlockPos sourcePos, float startOffsetSeconds) {
        this(asc, ownerClosed, sourcePos, startOffsetSeconds, startOffsetSeconds);
    }

    public AacOpenALPipeline(byte[] asc, AtomicBoolean ownerClosed, BlockPos sourcePos, float startOffsetSeconds,
            float timelineStartOffsetSeconds) {
        this(asc, ownerClosed, sourcePos, startOffsetSeconds, timelineStartOffsetSeconds, "");
    }

    public AacOpenALPipeline(byte[] asc, AtomicBoolean ownerClosed, BlockPos sourcePos, float startOffsetSeconds,
            float timelineStartOffsetSeconds, String sessionId) {
        this(asc, ownerClosed, sourcePos, startOffsetSeconds, timelineStartOffsetSeconds, sessionId, null);
    }

    public AacOpenALPipeline(byte[] asc, AtomicBoolean ownerClosed, BlockPos sourcePos, float startOffsetSeconds,
            float timelineStartOffsetSeconds, String sessionId, UUID ownerId) {
        this(asc, ownerClosed, sourcePos, new AudioStartAlignment(0, startOffsetSeconds),
                timelineStartOffsetSeconds, sessionId, ownerId);
    }

    AacOpenALPipeline(byte[] asc, AtomicBoolean ownerClosed, BlockPos sourcePos, AudioStartAlignment start,
            float timelineStartOffsetSeconds, String sessionId, UUID ownerId) {
        super("fMP4", "aac", null, true);
        this.decoder = new AacFrameDecoder(asc, ownerClosed::get, start);
        this.stereo = new StereoOpenALHandler();
        this.stereo.setSampleRate((int) decoder.format().getSampleRate());
        ClientAudioOutputRegistry.registerStereo(stereo, sourcePos, timelineStartOffsetSeconds, sessionId, ownerId);
    }

    @Override
    public AudioFormat format() {
        return decoder.format();
    }

    @Override
    public String detail() {
        return decoder.format().isBigEndian() ? "big-endian PCM" : "little-endian PCM";
    }

    @Override
    public void onMoof(int[] sampleSizes) {
        decoder.onMoof(sampleSizes);
    }

    @Override
    public long onMdat(InputStream input, long length) throws IOException {
        return decoder.onMdat(input, length, this::enqueuePcm);
    }

    @Override
    public long decodedFrames() {
        return decoder.decodedFrames();
    }

    @Override
    public void finish() {
        stereo.finishInput();
    }

    @Override
    public com.zhongbai233.net_music_can_play_bili.media.audio.AudioDrainStatus drainStatus() {
        return stereo.drainStatus();
    }

    @Override
    public void close() {
        if (cleaned.compareAndSet(false, true)) {
            ClientAudioOutputRegistry.unregisterStereo(stereo);
            stereo.cleanup();
        }
    }

    private void enqueuePcm(byte[] pcm, int offset, int length) {
        float[][] planar = PcmPlanarConverter.from16Bit(pcm, offset, length, decoder.format().getChannels());
        stereo.observeFirstPcm(planar);
        stereo.enqueuePcm(planar);
    }
}
