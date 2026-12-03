package com.zhongbai233.net_music_can_play_bili.bili;

import com.zhongbai233.net_music_can_play_bili.media.audio.AudioStartAlignment;
import com.zhongbai233.net_music_can_play_bili.media.audio.ReflectionPerformanceMonitor;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerRayDebug;
import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.media.audio.AudioUtils;

import com.zhongbai233.net_music_can_play_bili.client.PlaybackLatencyBench;
import com.zhongbai233.net_music_can_play_bili.media.audio.OpenALSpatialAudio;
import com.zhongbai233.net_music_can_play_bili.media.codec.*;
import com.zhongbai233.net_music_can_play_bili.media.sync.AudioSyncPolicy;
import com.zhongbai233.net_music_can_play_bili.media.stream.AudioStreamProperties;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackPresentationEnvelope;
import com.zhongbai233.net_music_can_play_bili.util.concurrent.LifecycleClose;
import com.zhongbai233.net_music_can_play_bili.util.concurrent.NetMusicThreadFactory;

import com.mojang.logging.LogUtils;
import com.zhongbai233.net_music_can_play_bili.media.audio.AudioDrainPolicy;
import com.zhongbai233.net_music_can_play_bili.media.audio.AudioDrainStatus;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class DolbyAudioHandler implements com.zhongbai233.net_music_can_play_bili.client.audio.AudioOutputHandle {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final float SPATIAL_RADIUS = 1.5f;
    private static final float SILENCE_GATE_PEAK = 1.0e-4f;
    private static final float SILENCE_GATE_RMS = 2.0e-5f;
    private static final float PCM_OUTPUT_GAIN = 1.0f;
    private static final float JOC_OBJECT_OUTPUT_GAIN = 0.20f;
    private static final boolean ENABLE_JOC_OBJECTS = true;
    /** 48 kHz 下保留约 128 ms 的真实 PCM，覆盖游戏短暂的渲染停顿。 */
    private static final int OUTPUT_LEAD_SAMPLES = 6144;
    private static final int MAX_UPLOAD_SAMPLES_PER_TICK = 12_288;
    private static final AudioStreamProperties.Dolby PROPERTIES = AudioStreamProperties.dolby();
    private static final int PREBUFFER_FRAMES = PROPERTIES.prebufferFrames();
    private static final boolean MUTE_MAIN_WHEN_RELAYS_CONNECTED = AudioRelayProperties.muteMainWhenConnected();
    private static final AudioSyncPolicy SYNC_POLICY = AudioSyncPolicy.fromSystemProperties();
    private static final int RAW_QUEUE_CAPACITY = PROPERTIES.rawQueueCapacity();
    private static final int PROCESSED_QUEUE_CAPACITY = PROPERTIES.processedQueueCapacity();

    private final BlockingQueue<byte[]> rawQueue = new LinkedBlockingQueue<>(RAW_QUEUE_CAPACITY);
    private final BlockingQueue<ProcessedFrame> processedQueue = new LinkedBlockingQueue<>(PROCESSED_QUEUE_CAPACITY);
    private final Eac3JocDecoder jocDecoder = new Eac3JocDecoder();
    private final QmfFilterBank.ObjectReconstruction reconstruction = new QmfFilterBank.ObjectReconstruction();
    private final float[] forwardToMachine = new float[3];
    private final SpatialFrontSmoother frontSmoother = new SpatialFrontSmoother();
    private final Thread worker;
    private final PlaybackPresentationEnvelope presentationEnvelope = new PlaybackPresentationEnvelope();
    private volatile boolean closed;
    private volatile boolean inputEnded;
    private volatile boolean outputCancelled;
    private volatile AudioDrainStatus cachedDrainStatus = AudioDrainStatus.RUNNING;
    private final AtomicBoolean cleanupStarted = new AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicLong acceptedFrames = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong completedFrames = new java.util.concurrent.atomic.AtomicLong();
    private volatile boolean decodeFailed;
    private boolean playbackStarted;
    private volatile boolean paused;
    /** 等待解码队列到达的真实节目位置，单位为采样，负数表示正常播放。 */
    private volatile long catchUpSample = -1;
    /** 解码线程为完整访问单元累加的采样编号。 */
    private long decodedSamples;
    private final long firstAudibleSample;
    private long silenceQueuedSamples;

    private volatile OpenALSpatialAudio spatialAudio;
    private volatile boolean initialized;
    private int numBedChannels;
    private int numObjects;
    private float[][] bedPositions;
    private float[][] relayPositions;
    private float[][] objectPositions;
    private volatile int lastJocSequence = -1;
    private volatile int lastJocAudioObjects;
    private volatile float[] lastJocObjectRms = new float[0];
    private volatile float[] lastJocObjectPeak = new float[0];
    private volatile float userVolume = 1.0f;
    private volatile int channelMask; // 0 = 全混音，否则为已启用声道的位掩码
    private volatile boolean forceStaticJoc;
    private volatile float lastAudioLevel;
    private volatile long lastAudioLevelNanos;
    private volatile boolean consoleRouteSuppressed;

    /** 音响转发目标列表（线程安全） */
    private final java.util.concurrent.CopyOnWriteArrayList<SpeakerAudioRelay> relays = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final SpeakerBedBalance bedBalance = new SpeakerBedBalance();

    private int frameCount;
    private int nullPcmCount;
    private volatile int rawQueueHighWater;
    private volatile int processedQueueHighWater;
    /** 最近向主输出提交的媒体采样末尾，用于诊断和物理队列上界。 */
    private volatile long submittedSamples;
    private boolean didFirstDiag;
    private boolean didFirstDiagSpatial;
    private boolean didFirstPositionDiag;
    private boolean didJocDecodeFailDiag;
    private boolean didJocAudioFailDiag;

    public DolbyAudioHandler() {
        this(AudioStartAlignment.NONE);
    }

    public DolbyAudioHandler(AudioStartAlignment start) {
        // 床声道、对象及实体音响共用 48 kHz / 256 采样的 OpenAL 输出块。
        firstAudibleSample = Math.round(start.silenceSeconds() * 48000 / 256) * 256;
        decodedSamples = firstAudibleSample - Math.round(start.trimSeconds() * 48000 / 256) * 256;
        // 预加载 FFmpeg native 库（~1s），在 mdat 数据到达前完成，
        // 避免 worker 线程被初始化阻塞导致 rawQueue 溢出丢帧
        Eac3NativeDecoder.preload();
        worker = NetMusicThreadFactory.daemonThread("DolbyDecodeWorker", this::workerLoop);
        worker.start();
    }

    public boolean enqueueFrame(byte[] ec3Frame) {
        if (ec3Frame == null || ec3Frame.length == 0 || closed)
            return false;
        try {
            while (!closed) {
                if (rawQueue.offer(ec3Frame, 250, TimeUnit.MILLISECONDS)) {
                    acceptedFrames.incrementAndGet();
                    rawQueueHighWater = Math.max(rawQueueHighWater, rawQueue.size());
                    PlaybackLatencyBench.markAudioQueued(this, "dolby", rawQueue.size(),
                            submittedSamples, 48000);
                    return true;
                }
            }
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public void tick(float[] machinePos, float[] listenerPos) {
        tick(machinePos, listenerPos, Long.MAX_VALUE, false);
    }

    public void tick(float[] machinePos, float[] listenerPos, long targetRelativeTicks) {
        tick(machinePos, listenerPos, targetRelativeTicks, false);
    }

    public void tick(float[] machinePos, float[] listenerPos, long targetRelativeTicks,
            boolean followLocalPlayerFront) {
        tick(machinePos, listenerPos, targetRelativeTicks, followLocalPlayerFront, followLocalPlayerFront);
    }

    @Override
    public void tick(float[] machinePos, float[] listenerPos, long targetRelativeTicks,
            boolean followLocalPlayerFront, boolean muteWorldRelays) {
        if (closed)
            return;
        if (paused)
            return;
        if (targetRelativeTicks == Long.MIN_VALUE) {
            return;
        }
        if (!playbackStarted) {
            if (!AudioDrainPolicy.mayStart(processedQueue.size(), PREBUFFER_FRAMES, inputEnded)) {
                updateDrainStatus();
                return;
            }
            playbackStarted = true;
            PlaybackLatencyBench.markAudioStarted(this, "dolby", processedQueue.size(),
                    submittedSamples, 48000);
            for (SpeakerAudioRelay relay : relays) {
                relay.setHandlerStarted(true);
            }
            LOGGER.debug("Dolby OpenAL 预缓冲完成: {} 帧", processedQueue.size());
        }
        long played = spatialAudio == null ? submittedSamples : spatialAudio.getConsumedSamples();
        long target = targetRelativeTicks == Long.MAX_VALUE ? played : Math.max(0L, targetRelativeTicks) * 2400;
        long lagLimit = SYNC_POLICY.outputLagFlushTicks() * 2400;
        if (catchUpSample < 0 && lagLimit > 0 && target - played > lagLimit) {
            catchUpSample = target;
            if (spatialAudio != null) {
                spatialAudio.flushQueuedAudio();
                for (var relay : relays) relay.flushQueuedAudio(played);
            }
            presentationEnvelope.reset();
        }
        int balancedChannels = 0;
        // 只预存即将播放的真实采样，已听位置仍由原生设备报告。解码线程在追赶时继续处理有依赖的帧。
        long bufferEnd = Math.min(played, target) + OUTPUT_LEAD_SAMPLES;
        if (catchUpSample >= 0) {
            // 过期的 PCM 已解码，在一次更新中丢弃即可，无需占用原生音频的上传名额。
            for (int skipped = 0; skipped < PROCESSED_QUEUE_CAPACITY; skipped++) {
                var head = processedQueue.peek();
                if (head == null || head.startSample + head.pcmCh[0].length > catchUpSample) break;
                processedQueue.poll();
            }
        }
        int uploadedSamples = 0;
        while (uploadedSamples < MAX_UPLOAD_SAMPLES_PER_TICK) {
            var frame = processedQueue.peek();
            if (frame == null) break;
            if (catchUpSample >= 0) {
                if (frame.startSample + frame.pcmCh[0].length <= catchUpSample) {
                    processedQueue.poll();
                    continue;
                }
                if (spatialAudio != null) spatialAudio.flushQueuedAudio(frame.startSample);
                for (var relay : relays) relay.flushQueuedAudio(frame.startSample);
                submittedSamples = frame.startSample;
                bufferEnd = Math.min(submittedSamples, target) + OUTPUT_LEAD_SAMPLES;
                catchUpSample = -1;
            }
            if (submittedSamples >= bufferEnd) break;
            if (!relays.isEmpty() && balancedChannels != frame.pcmCh.length) {
                balancedChannels = frame.pcmCh.length;
                bedBalance.update(relays, balancedChannels, listenerPos);
            }
            if (feedOpenAL(frame) == FeedResult.RETRY) break;
            processedQueue.poll();
            uploadedSamples += frame.pcmCh[0].length;
        }

        if (initialized && spatialAudio != null) {
            if (spatialAudio.isDeviceLost()) {
                LOGGER.warn("Dolby OpenAL device lost, reinitializing...");
                spatialAudio.cleanup();
                spatialAudio = null;
                initialized = false;
                numBedChannels = 0;
                numObjects = 0;
                return;
            }
            spatialAudio.pumpQueuedAudio();
            updateDrainStatus();
            updateSpatialState(machinePos, listenerPos, followLocalPlayerFront);
        }
        boolean inputComplete = inputEnded && acceptedFrames.get() == completedFrames.get() && processedQueue.isEmpty();
        long speakerStart = relays.isEmpty() ? 0 : System.nanoTime();
        // 驱动所有音响 relay（relay 使用自身存储的音响位置，不传 machinePos）
        for (SpeakerAudioRelay relay : relays) {
            relay.tick(listenerPos, muteWorldRelays, spatialAudio, inputComplete);
        }
        if (spatialAudio != null) {
            for (var relay : relays) relay.stageReflections(spatialAudio);
            spatialAudio.finishSpeakerReflections();
            if (SpeakerRayDebug.isRecording()) {
                SpeakerRayDebug.publishDirections(spatialAudio, spatialAudio.playingReflectionDirections());
                for (var relay : relays) relay.publishReflectionDebug();
            }
        }
        if (speakerStart != 0) ReflectionPerformanceMonitor.CLIENT.audio(System.nanoTime() - speakerStart);
    }

    public void finishInput() { inputEnded = true; }

    @Override
    public AudioDrainStatus drainStatus() {
        return closed || outputCancelled ? AudioDrainStatus.CANCELLED : cachedDrainStatus;
    }

    private void updateDrainStatus() {
        OpenALSpatialAudio output = spatialAudio;
        long outstanding = Math.max(0L, acceptedFrames.get() - completedFrames.get());
        boolean emptyDecode = inputEnded && outstanding == 0L && processedQueue.isEmpty()
                && submittedSamples == 0L && acceptedFrames.get() > 0L;
        cachedDrainStatus = AudioDrainPolicy.status(closed || outputCancelled, decodeFailed || emptyDecode
                || spatialAudio != null && spatialAudio.isDeviceLost(),
                inputEnded, paused, initialized && output != null && !output.isDeviceLost(), outstanding,
                0, rawQueue.size() + processedQueue.size(), inputEnded && output != null && output.isMediaDrained()
                        && relays.stream().noneMatch(SpeakerAudioRelay::hasReflectionTail));
    }

    public int queuedFrames() {
        return rawQueue.size();
    }

    public List<String> describeSources(float[] machinePos, float[] listenerPos) {
        List<String> lines = new ArrayList<>();
        int pendingBlocks = spatialAudio != null ? spatialAudio.pendingMediaBlocks() : 0;
        lines.add(String.format(
                "Dolby: initialized=%s beds=%d objects=%d JOC音频=%s rawQ=%d/%d peak=%d procQ=%d/%d peak=%d openalPending=%d frames=%d",
                initialized, numBedChannels, numObjects, BiliConfig.dolbyJocEnabled ? "on" : "off",
                rawQueue.size(), RAW_QUEUE_CAPACITY, rawQueueHighWater,
                processedQueue.size(), PROCESSED_QUEUE_CAPACITY, processedQueueHighWater, pendingBlocks, frameCount));
        if (machinePos != null && listenerPos != null) {
            float yaw = (float) Math.atan2(machinePos[0] - listenerPos[0], machinePos[2] - listenerPos[2]);
            float distance = distance(listenerPos, machinePos);
            float gain = spatialGainForDistance(distance, userVolume);
            lines.add(String.format("音乐机=%s 玩家耳位=%s 距离=%.2f gain=%.3f yaw=%.1f°",
                    fmtPos(machinePos), fmtPos(listenerPos), distance, gain, Math.toDegrees(yaw)));
        } else {
            lines.add("音乐机/玩家位置尚未同步");
        }
        if (bedPositions != null) {
            String[] names = DolbySpatialLayout.bedChannelNames(numBedChannels);
            for (int i = 0; i < Math.min(bedPositions.length, 8); i++) {
                String name = names != null && i < names.length ? names[i] : "bed" + i;
                lines.add(String.format("床声道 %s local=%s", name, fmtPos(bedPositions[i])));
            }
        } else {
            lines.add("床声道位置尚未初始化");
        }
        if (objectPositions != null && objectPositions.length > 0) {
            lines.add(String.format("最近JOC音频: seq=%d objs=%d active=%d peakMax=%.5f",
                    lastJocSequence, lastJocAudioObjects,
                    DolbySpatialLayout.countActiveObjects(lastJocObjectRms),
                    DolbySpatialLayout.max(lastJocObjectPeak)));
            int limit = Math.min(objectPositions.length, 8);
            for (int i = 0; i < limit; i++) {
                float rms = i < lastJocObjectRms.length ? lastJocObjectRms[i] : 0f;
                float peak = i < lastJocObjectPeak.length ? lastJocObjectPeak[i] : 0f;
                lines.add(String.format("JOC对象 #%02d local=%s rms=%.5f peak=%.5f", i, fmtPos(objectPositions[i]), rms,
                        peak));
            }
            if (objectPositions.length > limit) {
                lines.add("其余 JOC 对象省略：" + (objectPositions.length - limit));
            }
        } else {
            lines.add("JOC对象声源未初始化");
        }
        return lines;
    }

    public void setUserVolume(float volume) {
        userVolume = clampGain(volume);
    }

    public float userVolume() {
        return userVolume;
    }

    /** 设置声道掩码（7.1.4 位掩码），0=全声道混音，其他值按位启用对应声道 */
    public void setChannelMask(int mask) {
        this.channelMask = mask;
    }

    /** 设置是否强制 JOC 对象声源固定在 machinePos（音响模式） */
    public void setForceStaticJoc(boolean v) {
        this.forceStaticJoc = v;
    }

    /** 添加音响转发目标 */
    public void addRelay(SpeakerAudioRelay relay) {
        if (relay != null && !relays.contains(relay)) {
            if (playbackStarted) {
                relay.joinRunningOutput();
            }
            relay.setSampleRate(48000);
            relay.setPaused(paused);
            relays.add(relay);
        }
    }

    /** 移除音响转发目标 */
    public void removeRelay(SpeakerAudioRelay relay) {
        if (relay != null) {
            relays.remove(relay);
        }
    }

    @Override
    public void setConsoleRouteSuppressed(boolean suppressed) {
        consoleRouteSuppressed = suppressed;
    }

    public float audioLevel() {
        long ageNanos = System.nanoTime() - lastAudioLevelNanos;
        if (ageNanos <= 0L) {
            return lastAudioLevel;
        }
        float ageSeconds = ageNanos / 1_000_000_000.0f;
        float decay = Math.max(0.0f, 1.0f - ageSeconds * 2.5f);
        return clampGain(lastAudioLevel * decay);
    }

    public long getPositionTicks() {
        long millis = getPositionMillis();
        return millis >= 0L ? millis * 20L / 1000L : -1L;
    }

    public long getPositionMillis() {
        if (!playbackStarted) {
            return -1L;
        }
        OpenALSpatialAudio sa = spatialAudio;
        long consumed = sa == null ? 0L : sa.getConsumedSamples();
        PlaybackLatencyBench.markAudioConsumed(this, "dolby", consumed, 48000);
        return Math.round(consumed * 1000.0D / 48000.0D);
    }

    /** 已排入 OpenAL 的媒体时间线，用于喂入节流判断，避免把输出端固定延迟误判成音频落后。 */
    public long getFedPositionTicks() {
        long millis = getFedPositionMillis();
        return millis >= 0L ? millis * 20L / 1000L : -1L;
    }

    public long getFedPositionMillis() {
        if (!playbackStarted) {
            return -1L;
        }
        return Math.round(submittedSamples * 1000.0D / 48000.0D);
    }

    public long getOutputDelayMillis() {
        if (!playbackStarted) {
            return 0L;
        }
        OpenALSpatialAudio sa = spatialAudio;
        long delaySamples = sa != null ? sa.getOutputDelaySamples() : 0L;
        return delaySamples > 0L ? Math.round(delaySamples * 1000.0D / 48000.0D) : 0L;
    }

    public void cleanup() {
        if (!cleanupStarted.compareAndSet(false, true)) {
            return;
        }
        hardStopOutput();
        closed = true;
        rawQueue.clear();
        processedQueue.clear();
        playbackStarted = false;
        catchUpSample = -1;
        LifecycleClose.interruptAndJoin(worker);
        if (spatialAudio != null) {
            spatialAudio.cleanup();
            spatialAudio = null;
        }
        relays.clear();
        initialized = false;
        LOGGER.debug("DolbyAudioHandler closed ({} frames)", frameCount);
    }

    @Override
    public void setPaused(boolean paused) {
        this.paused = paused;
        OpenALSpatialAudio sa = spatialAudio;
        if (sa != null) {
            sa.setPaused(paused);
        }
        for (SpeakerAudioRelay relay : relays) {
            relay.setPaused(paused);
        }
    }

    public void hardStopOutput() {
        outputCancelled = true;
        cachedDrainStatus = AudioDrainStatus.CANCELLED;
        playbackStarted = false;
        presentationEnvelope.reset();
        catchUpSample = -1;
        submittedSamples = 0;
        rawQueue.clear();
        processedQueue.clear();
        OpenALSpatialAudio sa = spatialAudio;
        if (sa != null) {
            sa.hardStopOutput();
        }
        for (SpeakerAudioRelay relay : relays) {
            relay.hardStopOutput();
        }
    }

    private void workerLoop() {
        Eac3NativeDecoder decoder = new Eac3NativeDecoder();
        LOGGER.debug("DolbyDecodeWorker 启动");
        while (!closed) {
            try {
                byte[] raw = rawQueue.poll(500, TimeUnit.MILLISECONDS);
                if (raw == null)
                    continue;

                try {
                    ProcessedFrame pf = decodeOneFrame(decoder, raw);
                    if (pf != null) {
                        queueAlignedFrame(pf);
                    }
                } catch (Exception e) {
                    decodeFailed = true;
                    if (e instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    LOGGER.warn("DolbyDecodeWorker 解码异常", e);
                } finally {
                    completedFrames.incrementAndGet();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable t) {
                LOGGER.error("DolbyDecodeWorker 未预期的异常 (线程继续运行)", t);
            }
        }
        decoder.close();
        LOGGER.debug("DolbyDecodeWorker 退出 (解码 {} 帧, nullPcm={})", frameCount, nullPcmCount);
    }

    private void queueAlignedFrame(ProcessedFrame frame) throws InterruptedException {
        // 跳过追赶时钟已经播放的整块静音，长留白也无需逐块补算。
        if (catchUpSample > silenceQueuedSamples && silenceQueuedSamples < firstAudibleSample) {
            silenceQueuedSamples = Math.min(firstAudibleSample, catchUpSample / 256 * 256);
        }
        while (silenceQueuedSamples < firstAudibleSample && !closed && !outputCancelled) {
            int count = (int) Math.min(1536, firstAudibleSample - silenceQueuedSamples);
            if (silenceQueuedSamples + count > catchUpSample) {
                enqueueProcessed(new ProcessedFrame(new float[frame.channels][count], null, null,
                        frame.channels, frame.objCount, silenceQueuedSamples));
            }
            silenceQueuedSamples += count;
        }
        if (closed || outputCancelled) return;
        long trim = firstAudibleSample - frame.startSample;
        if (trim >= frame.pcmCh[0].length) return;
        if (trim > 0) {
            frame = new ProcessedFrame(trimChannels(frame.pcmCh, (int) trim),
                    trimChannels(frame.objPcmCh, (int) trim), frame.oamd, frame.channels, frame.objCount,
                    firstAudibleSample);
        }
        enqueueProcessed(frame);
    }

    private void enqueueProcessed(ProcessedFrame frame) throws InterruptedException {
        processedQueue.put(frame);
        processedQueueHighWater = Math.max(processedQueueHighWater, processedQueue.size());
    }

    private static float[][] trimChannels(float[][] channels, int skip) {
        if (channels == null) return null;
        float[][] result = new float[channels.length][];
        for (int i = 0; i < result.length; i++) {
            if (channels[i] != null) result[i] = java.util.Arrays.copyOfRange(channels[i], skip, channels[i].length);
        }
        return result;
    }

    private ProcessedFrame decodeOneFrame(Eac3NativeDecoder decoder, byte[] raw) {
        frameCount++;
        float[][] pcmCh = decoder.decodePlanarFrame(raw);
        if (pcmCh == null || pcmCh.length == 0 || pcmCh[0].length == 0) {
            nullPcmCount++;
            if (!didFirstDiag) {
                didFirstDiag = true;
                LOGGER.warn("Dolby decode fail ({}bytes)", raw.length);
            }
            return null;
        }
        PcmStats stats = conditionPcm(pcmCh);
        lastAudioLevel = clampGain(Math.max(stats.peak() * 0.7f, stats.rms() * 2.2f));
        lastAudioLevelNanos = System.nanoTime();
        int channels = pcmCh.length, samples = pcmCh[0].length;
        long startSample = decodedSamples;
        decodedSamples += samples;
        if (!didFirstDiag) {
            didFirstDiag = true;
            LOGGER.debug("Dolby PCM: {}s×{}ch range=[{},{}] rms={} gated={}", samples, channels, stats.min, stats.max,
                    stats.rms, stats.gated);
        }
        List<byte[]> emdfBlocks = Eac3AtmosParser.findEmdfBlocks(raw);
        Eac3AtmosParser.OamdConfig oamd = null;
        Eac3JocDecoder.JocResult jocResult = null;
        for (byte[] emdf : emdfBlocks) {
            if (oamd == null) {
                byte[] op = Eac3AtmosParser.extractOamdPayload(emdf);
                if (op != null)
                    oamd = Eac3AtmosParser.parseOamd(op);
            }
            if (BiliConfig.dolbyJocEnabled && ENABLE_JOC_OBJECTS && jocResult == null) {
                byte[] jp = Eac3AtmosParser.extractJocPayload(emdf);
                if (jp != null) {
                    try {
                        jocResult = jocDecoder.decode(jp, QmfFilterBank.TIMESLOTS);
                    } catch (Exception jocDecodeFailure) {
                        if (!didJocDecodeFailDiag) {
                            didJocDecodeFailDiag = true;
                            LOGGER.warn("Dolby JOC 元数据解码失败，本帧降级为 bed 音频", jocDecodeFailure);
                        }
                    }
                }
            }
        }
        // FFmpeg 与 JOC 元数据仍按顺序解码，跳过的输出无需再重建各个对象的 PCM。
        if (catchUpSample >= 0 && startSample + samples <= catchUpSample) return null;
        int rawObjCount = 0;
        if (ENABLE_JOC_OBJECTS && jocResult != null) {
            int audioObjects = Math.max(0, jocResult.config.objectCount);
            int metadataObjects = (oamd != null && oamd.objectElement != null) ? oamd.objectElement.dynamicObjects
                    : audioObjects;
            rawObjCount = Math.min(Math.max(0, metadataObjects), audioObjects);
        }
        int objCount = BiliConfig.dolbyJocEnabled
                ? Math.max(0, Math.min(rawObjCount, BiliConfig.dolbyMaxObjectSources()))
                : 0;
        float[][] objPcmCh = null;
        if (BiliConfig.dolbyJocEnabled && ENABLE_JOC_OBJECTS && jocResult != null && objCount > 0) {
            try {
                objPcmCh = new float[objCount][samples];
                float gain = jocResult.config.gain;
                int[] channelMap = DolbySpatialLayout.channelMapForJoc(channels, jocResult.config.channelCount);
                reconstruction.reconstruct(pcmCh, channelMap, jocResult.interpolatedMatrices, objPcmCh);
                for (float[] object : objPcmCh) {
                    for (int i = 0; i < object.length; i++) {
                        object[i] = softClip(object[i] * gain * JOC_OBJECT_OUTPUT_GAIN);
                    }
                }
                lastJocSequence = jocResult.config.sequence;
                lastJocAudioObjects = objCount;
                lastJocObjectRms = DolbySpatialLayout.rmsByObject(objPcmCh, objCount);
                lastJocObjectPeak = DolbySpatialLayout.peakByObject(objPcmCh, objCount);
            } catch (RuntimeException e) {
                objCount = 0;
                objPcmCh = null;
                if (!didJocAudioFailDiag) {
                    didJocAudioFailDiag = true;
                    LOGGER.warn("Dolby JOC 对象音频重建失败，本帧降级为 5.1 bed", e);
                }
            }
        }
        if (!didFirstDiagSpatial) {
            didFirstDiagSpatial = true;
            Eac3AtmosParser.OamdConfig oamdDiag = oamd;
            Eac3JocDecoder.JocResult jocDiag = jocResult;
            boolean ho = oamdDiag != null && oamdDiag.objectElement != null;
            boolean hj = jocDiag != null;
            if (ho || hj) {
                StringBuilder sb = new StringBuilder("Dolby spatial: ");
                if (oamdDiag != null && oamdDiag.objectElement != null) {
                    sb.append(String.format("OAMD objs=%d updates=%d",
                            oamdDiag.objectElement.dynamicObjects,
                            oamdDiag.objectElement.validPositionUpdates));
                }
                if (jocDiag != null) {
                    if (ho)
                        sb.append(", ");
                    sb.append(String.format("JOC objs=%d/%d ch=%d gain=%.2f audio=%s",
                            Math.min(jocDiag.config.objectCount, BiliConfig.dolbyMaxObjectSources()),
                            jocDiag.config.objectCount,
                            jocDiag.config.channelCount,
                            jocDiag.config.gain,
                            BiliConfig.dolbyJocEnabled ? "on" : "off"));
                }
                LOGGER.debug(sb.toString());
            } else
                LOGGER.debug("Dolby spatial: none (5.1 bed only)");
        }
        return new ProcessedFrame(pcmCh, objPcmCh, oamd, channels, objCount, startSample);
    }

    private FeedResult feedOpenAL(ProcessedFrame pf) {
        if (closed)
            return FeedResult.DROP;
        int chs = pf.channels, objs = Math.max(0, Math.min(pf.objCount, BiliConfig.dolbyMaxObjectSources()));
        int targetObjects = BiliConfig.dolbyJocEnabled ? objs : 0;
        if (!initialized || numBedChannels != chs || targetObjects > numObjects) {
            float[][] oldObjectPositions = objectPositions;
            int newObjectCapacity = initialized && numBedChannels == chs
                    ? Math.max(numObjects, targetObjects)
                    : targetObjects;
            OpenALSpatialAudio oldSA = spatialAudio;
            if (oldSA != null) {
                if (!oldSA.isDeviceLost() && !oldSA.isMediaDrained()) return FeedResult.RETRY;
                oldSA.cleanup();
            }
            OpenALSpatialAudio next = new OpenALSpatialAudio();
            if (!next.init(chs, newObjectCapacity)) {
                next.cleanup();
                spatialAudio = null;
                initialized = false;
                return FeedResult.DROP;
            }
            if (pf.startSample > 0) next.flushQueuedAudio(pf.startSample);
            next.setPaused(paused);
            spatialAudio = next;
            PlaybackLatencyBench.markAudioOpenAlInitialized(this, "dolby", 48000);
            numBedChannels = chs;
            numObjects = newObjectCapacity;
            bedPositions = DolbySpatialLayout.computeBedPositions(chs, SPATIAL_RADIUS);
            relayPositions = DolbySpatialLayout.computeRelayPositions(bedPositions, SPATIAL_RADIUS);
            objectPositions = new float[newObjectCapacity][3];
            if (oldObjectPositions != null) {
                for (int i = 0; i < Math.min(oldObjectPositions.length, objectPositions.length); i++) {
                    System.arraycopy(oldObjectPositions[i], 0, objectPositions[i], 0, 3);
                }
            }
            initialized = true;
            LOGGER.debug("Dolby OpenAL 配置: beds={}, objectCapacity={} (frameObjects={})",
                    chs, newObjectCapacity, objs);
        }
        OpenALSpatialAudio sa = spatialAudio;
        if (sa == null)
            return FeedResult.DROP;
        if (pf.oamd != null)
            updateObjectOffsets(pf.oamd);
        float[][] pc = pf.pcmCh;
        if (!sa.updateFrame(pc, pf.objPcmCh, pc[0].length / 256)) {
            return FeedResult.RETRY;
        }
        submittedSamples = pf.startSample + pc[0].length;
        PlaybackLatencyBench.markAudioFed(this, "dolby", 1, submittedSamples,
                processedQueue.size(), 48000);
        feedRelays(pf, sa);
        return FeedResult.FED;
    }

    private enum FeedResult {
        FED,
        RETRY,
        DROP
    }

    /**
     * 拆分声道转发；开启“融合未分配声道”的音响会额外接收未被其它音响领取的
     * bed 声道和 JOC 对象音频，避免 Atmos/JOC 对象在单独音响模式下丢失。
     */
    private void feedRelays(ProcessedFrame pf, OpenALSpatialAudio output) {
        if (relays.isEmpty() || pf == null || pf.pcmCh == null || pf.pcmCh.length == 0) {
            return;
        }
        var outputs = List.copyOf(relays);
        var targets = autoMixTargets(pf.pcmCh.length, outputs);
        float[][] mixes = new float[outputs.size()][];
        float[][] targetPcm = new float[targets.size()][];
        int target = 0;
        for (int i = 0; i < outputs.size(); i++) {
            var relay = outputs.get(i);
            mixes[i] = relay.mixBed(pf.pcmCh, bedBalance.gainFor(relay));
            if (target < targets.size() && targets.get(target) == relay) targetPcm[target++] = mixes[i];
        }
        if (!targets.isEmpty())
            routeUnassigned(pf.pcmCh, pf.objPcmCh, bedPositions, objectPositions, relayPositions, outputs, targets, targetPcm);
        for (int i = 0; i < outputs.size(); i++) {
            if (mixes[i] == null) continue;
            var relay = outputs.get(i);
            relay.alignFirstBlock(output, pf.pcmCh[0].length);
        }
        bedBalance.feed(outputs, mixes, pf.pcmCh.length, pf.pcmCh[0].length);
    }

    static List<SpeakerAudioRelay> autoMixTargets(int channelCount, List<SpeakerAudioRelay> outputs) {
        List<SpeakerAudioRelay> targets = new ArrayList<>();
        for (var relay : outputs) {
            int ch = relay.getChannelIndex();
            if (relay.isAutoMixJoc() && ch != SpeakerBlockEntity.CH_LFE
                    && SpeakerChannelMixer.primarySourceChannel(ch, channelCount) >= 0) targets.add(relay);
        }
        return targets;
    }

    /** 一帧只为每个未领取的声床或移动对象寻址一次，按原顺序叠加到获选音箱的独立 PCM。 */
    static void routeUnassigned(float[][] beds, float[][] objects, float[][] bedPositions, float[][] objectPositions,
                                float[][] relayPositions, List<SpeakerAudioRelay> outputs, List<SpeakerAudioRelay> targets,
                                float[][] targetPcm) {
        for (int ch = 0; ch < beds.length; ch++) {
            if (SpeakerChannelMixer.isSourceClaimed(ch, beds.length, outputs)) continue;
            int target = DolbySpatialLayout.nearestRelayIndex(bedPositions[ch], relayPositions, targets);
            if (target >= 0) SpeakerChannelMixer.mixInto(targetPcm[target], beds[ch],
                    bedMixGain(ch, targets.size()));
        }
        if (objects == null || targets.isEmpty()) return;
        for (int i = 0; i < objects.length; i++) {
            float[] pos = objectPositions != null && i < objectPositions.length ? objectPositions[i] : null;
            int target = pos == null ? i % targets.size() : DolbySpatialLayout.nearestRelayIndex(pos, relayPositions, targets);
            if (target >= 0) SpeakerChannelMixer.mixInto(targetPcm[target], objects[i], .85f);
        }
    }

    private static float bedMixGain(int sourceChannel, int targetCount) {
        if (sourceChannel == SpeakerBlockEntity.CH_LFE) {
            return 0.45f / Math.max(1, targetCount); // LFE 低频无方向性，降低融合量防止轰头
        }
        return 0.65f;
    }

    private static PcmStats conditionPcm(float[][] pcm) {
        float min = 0, max = 0, peak = 0;
        double sq = 0;
        int n = 0;
        for (float[] sf : pcm)
            for (float s : sf) {
                if (s > max)
                    max = s;
                if (s < min)
                    min = s;
                peak = Math.max(peak, Math.abs(s));
                sq += s * s;
                n++;
            }
        float rms = n > 0 ? (float) Math.sqrt(sq / n) : 0;
        boolean g = peak < SILENCE_GATE_PEAK && rms < SILENCE_GATE_RMS;
        for (float[] sf : pcm)
            for (int ch = 0; ch < sf.length; ch++) {
                float s = g ? 0f : sf[ch] * PCM_OUTPUT_GAIN;
                sf[ch] = Math.max(-1f, Math.min(1f, s));
            }
        return new PcmStats(min, max, peak, rms, g);
    }

    private void updateSpatialState(float[] mp, float[] lp, boolean followLocalPlayerFront) {
        if (closed || !initialized)
            return;
        OpenALSpatialAudio sa = spatialAudio;
        if (sa == null || bedPositions == null)
            return;
        float yaw = (float) Math.atan2(mp[0] - lp[0], mp[2] - lp[2]);
        float[] forward = frontSmoother.update(forwardToMachine(mp, lp), followLocalPlayerFront);
        if (!didFirstPositionDiag) {
            didFirstPositionDiag = true;
            int ci = DolbySpatialLayout.centerChannelIndex(numBedChannels);
            float[] cp = ci < bedPositions.length ? bedPositions[ci] : new float[] { 0, 0, 0 };
            LOGGER.debug(
                    "Dolby spatial map active: world-follow front->machine yaw={}deg centerLocal=({}, {}, {}) listener=({}, {}, {}) objects={}",
                    String.format("%.1f", Math.toDegrees(yaw)), String.format("%.2f", cp[0]),
                    String.format("%.2f", cp[1]), String.format("%.2f", cp[2]), String.format("%.2f", lp[0]),
                    String.format("%.2f", lp[1]), String.format("%.2f", lp[2]), numObjects);
        }
        sa.updatePositions(bedPositions, objectPositions, lp, forward);
        float d = distance(lp, mp), g = spatialGainForDistance(d, userVolume);
        boolean routeMuted = SpeakerRelayMutePolicy.shouldMuteMain(MUTE_MAIN_WHEN_RELAYS_CONNECTED, relays,
                followLocalPlayerFront, consoleRouteSuppressed);
        float entryGain = presentationEnvelope.gain(!routeMuted && g > 0.0F, System.nanoTime());
        float gv = routeMuted ? 0.0F : g * entryGain * gameVolume();
        for (int ch = 0; ch < numBedChannels; ch++)
            sa.setBedGain(ch, channelGain(ch, gv));
        for (int o = 0; o < numObjects; o++)
            sa.setObjectGain(o, channelGain(o + numBedChannels, gv));
    }

    /** 根据声道掩码计算单个声道增益：全声道 = gv，被静音 = 0 */
    private float channelGain(int channelIndex, float baseGain) {
        if (channelMask == 0)
            return baseGain; // 未知声道，直接透传
        // 7.1.4 声道索引 → 位映射
        int bit = channelBitForIndex(channelIndex);
        if (bit < 0)
            return baseGain; // 未知声道，直接透传
        return (channelMask & bit) != 0 ? baseGain : 0f;
    }

    /** 将声道索引映射到 7.1.4 位掩码位，-1 表示无映射 */
    private static int channelBitForIndex(int index) {
        // 7.1.4 声道顺序: L, R, C, LFE, Ls, Rs, Lrs, Rrs, Ltf, Rtf, Ltr, Rtr
        return switch (index) {
            case 0 -> 0x001; // L
            case 1 -> 0x002; // R
            case 2 -> 0x004; // C
            case 3 -> 0x008; // LFE
            case 4 -> 0x010; // Ls
            case 5 -> 0x020; // Rs
            case 6 -> 0x040; // Lrs
            case 7 -> 0x080; // Rrs
            case 8 -> 0x100; // Ltf
            case 9 -> 0x200; // Rtf
            case 10 -> 0x400; // Ltr
            case 11 -> 0x800; // Rtr
            default -> -1; // JOC 对象或未知声道
        };
    }

    private static float gameVolume() {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc == null || mc.options == null)
            return 1.0f;
        return mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MASTER)
                * mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.RECORDS);
    }

    private void updateObjectOffsets(Eac3AtmosParser.OamdConfig oamd) {
        if (objectPositions == null || numObjects == 0)
            return;
        // 音响强制静态模式：所有 JOC 对象固定在原点（machinePos）
        if (forceStaticJoc) {
            for (int o = 0; o < numObjects; o++) {
                objectPositions[o][0] = 0;
                objectPositions[o][1] = 0;
                objectPositions[o][2] = 0;
            }
            return;
        }
        if (oamd == null || oamd.objectElement == null || oamd.objectElement.firstPositions == null) {
            for (int o = 0; o < numObjects; o++) {
                objectPositions[o][0] = 0;
                objectPositions[o][1] = 0;
                objectPositions[o][2] = 0;
            }
            return;
        }
        for (Eac3AtmosParser.ObjectPosition op : oamd.objectElement.firstPositions)
            if (op.objectIndex >= 0 && op.objectIndex < numObjects) {
                objectPositions[op.objectIndex][0] = op.x * SPATIAL_RADIUS;
                objectPositions[op.objectIndex][1] = op.z * SPATIAL_RADIUS;
                objectPositions[op.objectIndex][2] = op.y * SPATIAL_RADIUS;
            }
    }

    private static float spatialGainForDistance(float d, float volume) {
        return AudioUtils.spatialGainForDistance(d, volume);
    }

    private static float clampGain(float g) {
        return AudioUtils.clampGain(g);
    }

    private static float distance(float[] a, float[] b) {
        return AudioUtils.distance(a, b);
    }

    private float[] forwardToMachine(float[] mp, float[] lp) {
        forwardToMachine[0] = mp[0] - lp[0];
        forwardToMachine[1] = 0f;
        forwardToMachine[2] = mp[2] - lp[2];
        return forwardToMachine;
    }

    private static String fmtPos(float[] p) {
        return AudioUtils.fmtPos(p);
    }

    private static float softClip(float s) {
        return s / (1f + Math.abs(s));
    }

    private record PcmStats(float min, float max, float peak, float rms, boolean gated) {
    }

    private static class ProcessedFrame {
        final float[][] pcmCh, objPcmCh;
        final Eac3AtmosParser.OamdConfig oamd;
        final int channels, objCount;
        final long startSample;

        ProcessedFrame(float[][] pc, float[][] oc, Eac3AtmosParser.OamdConfig oa, int ch, int ob, long startSample) {
            pcmCh = pc;
            objPcmCh = oc;
            oamd = oa;
            channels = ch;
            objCount = ob;
            this.startSample = startSample;
        }
    }

}
