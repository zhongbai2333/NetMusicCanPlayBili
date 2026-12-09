package com.zhongbai233.net_music_can_play_bili.media.audio;

import com.mojang.logging.LogUtils;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerReflection;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerReflectionSend;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerReflectionKey;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerDiffraction;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerTransmission;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

import org.lwjgl.BufferUtils;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.EXTFloat32;
import org.lwjgl.openal.EXTEfx;
import org.lwjgl.openal.SOFTHRTF;
import org.lwjgl.openal.SOFTSourceSpatialize;
import org.lwjgl.system.MemoryUtil;
import com.zhongbai233.net_music_can_play_bili.util.diagnostics.MemoryResourceTracker;
import com.zhongbai233.net_music_can_play_bili.util.diagnostics.MemoryResourceTracker.Category;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

/** Dolby Atmos 5.1+对象 的 OpenAL 空间渲染器。支持动态声道数和可变对象数 */
public class OpenALSpatialAudio {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** Bounded buffer allocation per source; only actual pending PCM is queued. */
    private static final int NUM_BUFFERS = 48;
    private static final int MAX_PENDING_BLOCKS = 2048;
    /** 每 buffer 256 samples = 1 个 E-AC-3 block */
    private static final int SAMPLES_PER_BUFFER = 256;
    private static final int SAMPLE_RATE = 48000;
    private static final float[] ZERO_LOCAL_POSITION = new float[] { 0f, 0f, 0f };
    private int actualSampleRate = SAMPLE_RATE;
    private static final OpenAlHrtfProperties.Settings HRTF_PROPERTIES = OpenAlHrtfProperties.settings();

    /** 是否支持 AL_EXT_FLOAT32（浮点 PCM，无量化损失） */
    private static volatile boolean hrtfAttempted;
    private int[] bedSources; // 床声道 OpenAL 声源 ID
    private int[] objectSources; // 动态对象 OpenAL 声源 ID
    private int[][] bedBuffers; // [channel][bufferIdx] = AL buffer ID
    private int[][] objBuffers; // [object][bufferIdx] = AL buffer ID
    private ArrayDeque<float[]>[] bedPending;
    private ArrayDeque<float[]>[] objPending;
    private float[] bedGains;
    private float[] objectGains;
    /** 上次写入各原生声源的世界坐标，转头时 OpenAL 自行更新听者朝向。 */
    private float[] sourcePositions;
    private float speakerHighGain = 1, speakerDirectGain = 1;
    private SpeakerReverbBus roomBus, doorwayBus;
    private long roomTailUntil;
    /** 新卷积先收到节目音频，随后淡出旧输入并等待旧槽自然衰减。 */
    private static final long LEARNED_PREROLL_NANOS = 120_000_000L;
    private static final long LEARNED_FADE_NANOS = 240_000_000L;
    private boolean learnedMix;
    private int learnedIndex;
    private long learnedMixAt, learnedTransitionAt, learnedDrainAt;
    private float learnedCurrentRatio, learnedIncomingRatio;
    private boolean speakerFilterUnavailable;
    private int speakerFilter;
    private long speakerFilterContext;
    private SpeakerPcmShelf speakerPcmShelf;
    private SpeakerPropagationDelay propagationDelay;
    private boolean speakerInputComplete;
    private int queuedPropagationTail;
    private ByteBuffer uploadScratch;
    private final float[] lastFrontToMachine = new float[] { 0f, 0f, 1f };
    private boolean useFloat32;
    private int monoFormat = AL10.AL_FORMAT_MONO16;
    private int bytesPerSample = 2;
    private int numBeds;
    private int numObjects;
    private boolean initialized;
    /** 设备重置后所有 source/buffer 失效，标记为需重建 */
    private volatile boolean deviceLost;
    /** Primary source 已消费的真实媒体 buffer 数；补静音/启动静音不计入媒体时间线。 */
    private long mediaConsumedBuffers;
    /** Primary source 当前 OpenAL 队列中每个 buffer 是否承载真实媒体 PCM。 */
    private ArrayDeque<Boolean> primaryQueuedMediaFlags;
    private final java.util.Map<Integer, ArrayDeque<Boolean>> queuedMediaFlags = new java.util.HashMap<>();
    private final java.util.Map<Integer, ArrayDeque<Integer>> availableBuffers = new java.util.HashMap<>();
    private final java.util.Map<Integer, Long> sourceMediaBaseSamples = new java.util.HashMap<>();
    /** Desired Minecraft pause state for the native sources owned by this renderer. */
    private boolean paused;
    private volatile SpeakerSampleHistory speakerHistory;
    private List<SpeakerReflection> reflectionPaths = List.of();
    private SpeakerDiffraction diffractionPath;
    private SpeakerReflectionVoice<SpeakerDiffraction> diffractionVoice;
    private final List<SpeakerReflectionVoice<SpeakerReflection>> reflectionVoices = new ArrayList<>(SpeakerReflection.MAX_PER_SPEAKER);
    private float reflectionGain;
    private final Map<SpeakerReflectionKey, SpeakerReflectionGroup> reflectionGroups = new HashMap<>();
    private final List<SpeakerReflection> sharedPlaying = new ArrayList<>();
    private long sharedOffset;

    public OpenALSpatialAudio() {
    }

    /**
     * 初始化 OpenAL source 和 buffer
     * 
     * @param numBedChannels    床声道数 (2/6/8)
     * @param numDynamicObjects 动态对象数
     */
    public boolean init(int numBedChannels, int numDynamicObjects) {
        return init(numBedChannels, numDynamicObjects, SAMPLE_RATE);
    }

    public synchronized boolean init(int numBedChannels, int numDynamicObjects, int sampleRate) {
        if (!MinecraftOpenAlContext.ensure("init")) {
            return false;
        }
        OpenALNativeDeleteQueue.drainNow();
        cleanup();
        try {
            detectAudioFormat();
            ensureHrtfEnabled();
            this.actualSampleRate = sampleRate;
            this.numBeds = Math.max(0, numBedChannels);
            this.numObjects = Math.max(0, numDynamicObjects);
            sourcePositions = new float[3 * (numBeds + numObjects)];
            Arrays.fill(sourcePositions, Float.NaN);
            this.deviceLost = false;
            this.mediaConsumedBuffers = 0L;
            this.primaryQueuedMediaFlags = new ArrayDeque<>(NUM_BUFFERS * 2);
            this.uploadScratch = MemoryUtil.memAlloc(SAMPLES_PER_BUFFER * bytesPerSample)
                    .order(ByteOrder.LITTLE_ENDIAN);
            MemoryResourceTracker.allocated(Category.AUDIO_STAGING, this.uploadScratch.capacity());

            // 分配床声道声源
            bedSources = new int[numBeds];
            bedBuffers = new int[numBeds][NUM_BUFFERS];
            bedPending = newPendingQueues(numBeds);
            bedGains = filledGains(numBeds);
            if (!initSourceGroup("bed", numBeds, bedSources, bedBuffers))
                return false;

            // 分配对象声源
            objectSources = new int[numObjects];
            objBuffers = new int[numObjects][NUM_BUFFERS];
            objPending = newPendingQueues(numObjects);
            objectGains = filledGains(numObjects);
            if (!initSourceGroup("object", numObjects, objectSources, objBuffers))
                return false;

            if (primaryQueuedMediaFlags == null) {
                LOGGER.warn("OpenAL 空间声初始化期间媒体队列标记被清理，放弃本次初始化: beds={} objects={}", numBeds,
                        numObjects);
                cleanup();
                return false;
            }
            initialized = true;
            setPaused(paused);
            LOGGER.debug(
                    "OpenAL 空间声初始化摘要: beds={} objects={} format={} sampleRate={}Hz sourceMode=world-follow spatialize=force hrtf={} allocatedBuffers={} syntheticPreload={}ms",
                    numBeds, numObjects, useFloat32 ? "float32" : "int16", actualSampleRate,
                    HRTF_PROPERTIES.forceHrtf() ? "force" : "vanilla", NUM_BUFFERS,
                    0);
            return true;
        } catch (Throwable error) {
            LOGGER.warn("OpenAL 空间声初始化失败，已跳过本次输出管线: beds={} objects={} sampleRate={} reason={}",
                    numBedChannels, numDynamicObjects, sampleRate, error.toString());
            cleanup();
            return false;
        }
    }

    /** 送入一帧内单个 256-sample block 的床声道 PCM。每帧调用 6 次（6 个 block） */
    public synchronized boolean updateBedBlock(float[][] pcmBlock) {
        if (!initialized || pcmBlock == null)
            return false;
        int channels = Math.min(numBeds, pcmBlock.length);
        if (channels <= 0 || !hasPendingCapacity(bedPending, channels)) {
            return false;
        }
        for (int ch = 0; ch < channels; ch++) {
            enqueuePending(bedPending[ch], pcmBlock[ch]);
        }
        return true;
    }

    /** 从完整帧 [channel][1536] PCM 中取 offset 处的 256-sample block */
    public synchronized void updateBedFrameBlock(float[][] pcmByChannel, int offset) {
        if (!initialized)
            return;
        for (int ch = 0; ch < Math.min(numBeds, pcmByChannel.length); ch++) {
            enqueuePending(bedPending[ch], pcmByChannel[ch], offset);
        }
    }

    /** 送入一个 256-sample block 的对象 PCM */
    public synchronized void updateObjectBlock(float[][] objBlock) {
        if (!initialized)
            return;
        for (int obj = 0; obj < numObjects; obj++) {
            float[] pcm = (objBlock != null && obj < objBlock.length) ? objBlock[obj] : null;
            enqueuePending(objPending[obj], pcm);
        }
    }

    /** 从完整帧 [object][1536] PCM 中取 offset 处的 256-sample block */
    public synchronized void updateObjectFrameBlock(float[][] objByChannel, int offset) {
        if (!initialized)
            return;
        for (int obj = 0; obj < numObjects; obj++) {
            float[] pcm = (objByChannel != null && obj < objByChannel.length) ? objByChannel[obj] : null;
            enqueuePending(objPending[obj], pcm, offset);
        }
    }

    /**
     * 原子排入一整帧的床声道和对象 PCM；容量不足时不修改任何 pending 队列。
     */
    public synchronized boolean updateFrame(float[][] pcmByChannel, float[][] objByChannel, int blockCount) {
        if (!initialized || pcmByChannel == null || blockCount <= 0) {
            return false;
        }
        int bedChannels = Math.min(numBeds, pcmByChannel.length);
        if (bedChannels <= 0 || !hasPendingCapacity(bedPending, bedChannels, blockCount)
                || (numObjects > 0 && !hasPendingCapacity(objPending, numObjects, blockCount))) {
            return false;
        }
        for (int block = 0; block < blockCount; block++) {
            int offset = block * SAMPLES_PER_BUFFER;
            for (int ch = 0; ch < bedChannels; ch++) {
                enqueuePending(bedPending[ch], pcmByChannel[ch], offset);
            }
            for (int obj = 0; obj < numObjects; obj++) {
                float[] pcm = objByChannel != null && obj < objByChannel.length ? objByChannel[obj] : null;
                enqueuePending(objPending[obj], pcm, offset);
            }
        }
        return true;
    }

    /**
     * 将排队的 PCM block 推入 OpenAL buffer
     * 在整帧 6 个 block 都 enqueue 后调用
     */
    public synchronized void pumpQueuedAudio() {
        if (!initialized || deviceLost)
            return;
        if (!MinecraftOpenAlContext.ensure("pumpQueuedAudio"))
            return;
        for (int ch = 0; ch < numBeds; ch++) {
            pumpSource(bedSources[ch], bedPending[ch], 1.0f, 0);
        }
        for (int obj = 0; obj < numObjects; obj++) {
            pumpSource(objectSources[obj], objPending[obj], 1.0f, 0);
        }
        if (!deviceLost && !paused && (roomBus != null || doorwayBus != null) && AL10.alGetSourcei(primarySource(), AL10.AL_SOURCE_STATE) == AL10.AL_PLAYING)
            roomTailUntil = System.nanoTime() + Math.max(roomBus == null ? 0 : roomBus.tailNanos(),
                    doorwayBus == null ? 0 : doorwayBus.tailNanos());
        if (!deviceLost && !paused && speakerHistory != null && speakerHistory.end() >= 0) pumpReflections();
    }

    /** 在本次上传之前确定听音距离。虚拟音源和直接佩戴的耳机使用原来的输出时间线。 */
    public synchronized void setSpeakerFlight(boolean audible, int flightMicros, int compensationMicros, boolean inputComplete) {
        speakerInputComplete = inputComplete;
        if (!audible) {
            propagationDelay = null;
            return;
        }
        if (propagationDelay == null) propagationDelay = new SpeakerPropagationDelay(actualSampleRate, SAMPLES_PER_BUFFER);
        propagationDelay.setMicros(flightMicros, compensationMicros);
    }

    /** 仅由实体音箱登记。在干声进入原生队列后才记录它对应的媒体时间。 */
    public synchronized void setSpeakerReflections(boolean enabled, List<SpeakerReflection> paths, float baseGain) {
        setSpeakerPropagation(enabled, paths, null, baseGain);
    }

    /** 复用主媒体样本时钟处理墙面反射与远距离地形绕射。 */
    public synchronized void setSpeakerPropagation(boolean enabled, List<SpeakerReflection> paths, SpeakerDiffraction detour, float baseGain) {
        sharedPlaying.clear();
        if (!initialized || deviceLost || numBeds != 1 || numObjects != 0 || (!enabled && detour == null)) {
            if (speakerHistory != null) resetReflections();
            return;
        }
        if (speakerHistory == null) speakerHistory = new SpeakerSampleHistory(NUM_BUFFERS * SAMPLES_PER_BUFFER, actualSampleRate);
        reflectionPaths = paths;
        diffractionPath = detour;
        reflectionGain = baseGain;
    }

    /** 浮点设备可保留多路湿声相加后的峰值；整数设备沿用分立声源。 */
    public boolean canMixSpeakerReflections(int rate) {
        return initialized && !deviceLost && useFloat32 && rate == actualSampleRate;
    }

    /** 每箱只取一次媒体编号；同一节目原生声源跨后台处理量子取样时以共同媒体时间为准。 */
    public synchronized void stageSpeakerReflections(OpenALSpatialAudio speaker, List<SpeakerReflectionSend> sends) {
        synchronized (speaker) {
            SpeakerSampleHistory history = speaker.speakerHistory;
            if (!canMixSpeakerReflections(speaker.actualSampleRate) || paused
                    || !speaker.usesReflectionHistory(history) || history.end() < 0) return;
            // 节目结束后，主时钟会停在片尾，音箱仍要把正在空中传播的尾音送到原来的媒体位置。
            if (!speaker.speakerInputComplete || !isMediaDrained()) {
                long offset = speaker.nativePlaybackSample() - nativePlaybackSample();
                speaker.sharedOffset = Math.abs(offset) <= SAMPLES_PER_BUFFER ? 0 : offset;
            }
            for (var send : sends) {
                var group = reflectionGroups.computeIfAbsent(send.direction(), ignored -> new SpeakerReflectionGroup(actualSampleRate));
                group.stage(speaker, history, send, Math.clamp(speaker.reflectionGain, 0, 1), speaker.sharedOffset);
            }
        }
    }

    /** 所有音箱的干声上传后再统一混合，先遍历的箱体也能读到本帧其他箱体的样本。 */
    public synchronized void finishSpeakerReflections() {
        if (reflectionGroups.isEmpty()) return;
        if (!initialized || deviceLost || paused || !MinecraftOpenAlContext.ensure("speaker direction mix")) {
            clearReflectionGroups();
            return;
        }
        long sample = nativePlaybackSample();
        boolean playing = AL10.alGetSourcei(primarySource(), AL10.AL_SOURCE_STATE) == AL10.AL_PLAYING;
        reflectionGroups.values().removeIf(group -> {
            if (group.pump(this, sample, playing)) return false;
            group.close();
            return true;
        });
    }

    /** 命令调低名额时同步回收已有的原生方向声源。 */
    public static void applyReflectionBudget() {
        SpeakerReflectionVoice.enforceBudget();
    }

    /** 已经取得原生声源、正在输出的反射方向数。 */
    public synchronized int playingReflectionDirections() {
        int count = 0;
        for (var group : reflectionGroups.values()) if (group.audible()) count++;
        for (var voice : reflectionVoices) if (voice.audible()) count++;
        return count;
    }

    private void clearReflectionGroups() {
        reflectionGroups.values().forEach(SpeakerReflectionGroup::close);
        reflectionGroups.clear();
    }

    synchronized boolean usesReflectionHistory(SpeakerSampleHistory history) {
        return history != null && history == speakerHistory && initialized && !paused && !deviceLost && reflectionGain > 0;
    }

    long reflectionSampleOffset() {
        return sharedOffset;
    }

    synchronized void markSharedReflection(SpeakerReflection path) {
        sharedPlaying.add(path);
    }

    /** 返回已获原生声源并已开始播放的路径，供游戏内射线调试绘制。 */
    public synchronized List<SpeakerReflection> playingReflections() {
        var paths = new ArrayList<>(sharedPlaying);
        for (var voice : reflectionVoices) if (voice.audible()) paths.add(voice.path());
        return paths;
    }

    /** 包含共用方向的各个输入，不为性能监控复制调试用的路径列表。 */
    public synchronized int playingPathCount() {
        int count = sharedPlaying.size() + (hasPlayingDiffraction() ? 1 : 0);
        for (var voice : reflectionVoices) if (voice.audible()) count++;
        return count;
    }

    public synchronized boolean hasPlayingDiffraction() {
        return diffractionVoice != null && diffractionVoice.audible();
    }

    public synchronized boolean hasPlayingReflection() {
        if (queuedPropagationTail > 0 || propagationDelay != null && (propagationDelay.hasTail()
                || speakerInputComplete && !isMediaDrained())) return true;
        if (!sharedPlaying.isEmpty() || hasPlayingDiffraction() || (roomBus != null || doorwayBus != null) && System.nanoTime() < roomTailUntil) return true;
        for (var voice : reflectionVoices) if (voice.audible()) return true;
        return false;
    }

    private void pumpReflections() {
        if (reflectionPaths.isEmpty() && reflectionVoices.isEmpty() && diffractionPath == null && diffractionVoice == null) return;
        boolean dryPlaying = AL10.alGetSourcei(primarySource(), AL10.AL_SOURCE_STATE) == AL10.AL_PLAYING;
        if (diffractionVoice != null && diffractionVoice.closed()) diffractionVoice = null;
        if (diffractionPath != null) {
            if (diffractionVoice != null) diffractionVoice.move(diffractionPath);
            else if (dryPlaying) diffractionVoice = SpeakerReflectionVoice.acquire(this, diffractionPath, actualSampleRate);
        }
        if (diffractionVoice != null && !diffractionVoice.pump(speakerHistory, reflectionGain, diffractionPath != null, dryPlaying)) {
            SpeakerReflectionVoice.release(diffractionVoice);
            diffractionVoice = null;
        }
        reflectionVoices.removeIf(SpeakerReflectionVoice::closed);
        for (var path : reflectionPaths) {
            var existing = reflectionVoices.stream().filter(voice -> voice.path().sameRoute(path)).findFirst();
            if (existing.isPresent()) existing.get().move(path);
            else if (dryPlaying && reflectionVoices.size() < SpeakerReflection.MAX_PER_SPEAKER) {
                var voice = SpeakerReflectionVoice.acquire(this, path, actualSampleRate);
                if (voice != null) reflectionVoices.add(voice);
            }
        }
        reflectionVoices.removeIf(voice -> {
            boolean wanted = reflectionPaths.stream().anyMatch(voice.path()::sameRoute);
            if (voice.pump(speakerHistory, reflectionGain, wanted, dryPlaying)) return false;
            SpeakerReflectionVoice.release(voice);
            return true;
        });
    }

    /** 设备可在两次更新间播放多块。播放时钟和反射音源共同读取此原生采样位置。 */
    long nativePlaybackSample() {
        int source = primarySource();
        long base = sourceMediaBaseSamples.getOrDefault(source, 0L);
        if (AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE) == AL10.AL_STOPPED)
            return base + (long) AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED) * SAMPLES_PER_BUFFER;
        return base + AL10.alGetSourcei(source, AL11.AL_SAMPLE_OFFSET);
    }

    /** 返回下一块输入的媒体采样编号，包含已提交给原生设备和仍在等待上传的真实音频。 */
    public synchronized long submittedMediaEnd() {
        if (!initialized || bedPending.length == 0) return mediaConsumedBuffers * SAMPLES_PER_BUFFER;
        long queued = (long) primaryQueuedMediaFlags.size() - queuedPropagationTail + bedPending[0].size();
        return (mediaConsumedBuffers + queued) * SAMPLES_PER_BUFFER;
    }

    /** 查询主输出已经播放到的采样编号，供中途接入的音箱确定首块的播放时机。 */
    public synchronized long speakerPlaybackSample() {
        if (!initialized || deviceLost || primarySource() == 0 || !MinecraftOpenAlContext.ensure("speakerPlaybackSample")) return -1;
        return nativePlaybackSample();
    }

    /** 仅用于尚未起播的单声道音箱。等共享时钟到达首块，再从对应采样起播，过期整块直接跳过。 */
    public synchronized boolean startSpeakerAt(long mediaSample) {
        if (!initialized || numBeds != 1 || numObjects != 0 || deviceLost || paused
                || !MinecraftOpenAlContext.ensure("startSpeakerAt")) return false;
        var pending = bedPending[0];
        int source = bedSources[0];
        long delta = mediaSample - sourceMediaBaseSamples.get(source);
        if (delta < 0 || pending.isEmpty()) return false;
        int skipped = (int) Math.min(delta / SAMPLES_PER_BUFFER, pending.size());
        for (int i = 0; i < skipped; i++) pending.removeFirst();
        mediaConsumedBuffers += skipped;
        sourceMediaBaseSamples.put(source, mediaConsumedBuffers * SAMPLES_PER_BUFFER);
        if (pending.isEmpty()) return false;
        pumpSource(source, pending, 1f, (int) (delta % SAMPLES_PER_BUFFER));
        // 从块的最后一帧启动时，设备可能已把它播完。交给原生队列后由普通播放循环接手。
        return !deviceLost && !primaryQueuedMediaFlags.isEmpty();
    }

    private void releaseReflectionVoices() {
        if (diffractionVoice != null) {
            SpeakerReflectionVoice.release(diffractionVoice);
            diffractionVoice = null;
        }
        reflectionVoices.forEach(SpeakerReflectionVoice::release);
        reflectionVoices.clear();
    }

    private void resetSpeakerFlight() {
        propagationDelay = null;
        speakerInputComplete = false;
        queuedPropagationTail = 0;
    }

    private void resetReflections() {
        clearReflectionGroups();
        sharedPlaying.clear();
        releaseReflectionVoices();
        speakerHistory = null;
        diffractionPath = null;
        reflectionPaths = List.of();
    }

    /** Pause/unpause every native source without discarding queued media or timeline state. */
    public synchronized void setPaused(boolean paused) {
        this.paused = paused;
        if (paused) {
            clearReflectionGroups();
            sharedPlaying.clear();
            releaseReflectionVoices();
            detachRoom();
        }
        if (!initialized || deviceLost || !MinecraftOpenAlContext.ensure(paused ? "pause" : "resume")) {
            return;
        }
        applyPausedState(bedSources, paused);
        applyPausedState(objectSources, paused);
    }

    public synchronized boolean isPaused() {
        return paused;
    }

    /** 更新所有声源的 3D 位置及 listener */
    public synchronized void updatePositions(float[][] bedPositions, float[][] objectPositions,
            float[] listenerPos, float[] listenerForward) {
        if (!initialized || listenerPos == null || listenerPos.length < 3)
            return;
        if (!MinecraftOpenAlContext.ensure("updatePositions"))
            return;

        float[] front = frontToMachine(listenerForward);
        for (int ch = 0; ch < numBeds; ch++) {
            float[] pos = (bedPositions != null && ch < bedPositions.length)
                    ? bedPositions[ch]
                    : ZERO_LOCAL_POSITION;
            updateWorldSourcePosition(bedSources[ch], ch, listenerPos, front, pos);
        }

        for (int obj = 0; obj < numObjects; obj++) {
            float[] pos = (objectPositions != null && obj < objectPositions.length)
                    ? objectPositions[obj]
                    : ZERO_LOCAL_POSITION;
            updateWorldSourcePosition(objectSources[obj], numBeds + obj, listenerPos, front, pos);
        }
    }

    /** 保留真实音箱或绕射棱相对听者的方位和俯仰，音量沿用游戏内的距离计算。 */
    public synchronized void setSpeakerArrivalDirection(Vec3 edge, float[] listener) {
        if (!initialized || deviceLost || numBeds != 1 || !MinecraftOpenAlContext.ensure("speaker arrival")) return;
        var ear = new Vec3(listener[0], listener[1], listener[2]);
        var position = ear.add(edge.subtract(ear).normalize());
        setSourcePosition(bedSources[0], 0, (float) position.x, (float) position.y, (float) position.z);
    }

    /** 设置指定 bed 声道的增益 */
    public synchronized void setBedGain(int channel, float gain) {
        if (initialized && !deviceLost && channel >= 0 && bedSources != null && channel < bedSources.length) {
            float clamped = clampGain(gain);
            if (bedGains[channel] == clamped || !MinecraftOpenAlContext.ensure("setBedGain")) return;
            AL10.alSourcef(bedSources[channel], AL10.AL_GAIN, clamped);
            bedGains[channel] = clamped;
        }
    }

    /**
     * 给直达和晚期混响分别分配振幅。原生声源承载两路中的较大值，两条滤波路径各取所需的比例。
     * @param baseGain 含距离、区域、座位校准和玩家音量的振幅
     * @param direct 直达路径的透射振幅与高频响应
     * @param bus 听者所在房间的共享效果槽，关闭混响时传空
     * @param roomRatio 已计入遮挡和距离补偿的混响发送比例，可大于一
     */
    public synchronized void setSpeakerMix(float baseGain, SpeakerTransmission direct, SpeakerReverbBus bus, float roomRatio) {
        setSpeakerMix(baseGain, direct, bus, roomRatio, null, 0);
    }

    /** 一台单声道音源分别向本地与相邻房间发送，并在效果槽不可用时维持直达电平。 */
    public synchronized void setSpeakerMix(float baseGain, SpeakerTransmission direct, SpeakerReverbBus local,
            float roomRatio, SpeakerReverbBus doorway, float doorwayRatio) {
        setSpeakerMix(baseGain, direct, local, roomRatio, doorway, doorwayRatio, null);
    }

    /** 实验尾音已经包含声源到耳位的连通与能量，按原有节目电平独立发送。 */
    public synchronized void setSpeakerMix(float baseGain, SpeakerTransmission direct, SpeakerReverbBus local,
            float roomRatio, SpeakerReverbBus doorway, float doorwayRatio, SpeakerReverbBus learned) {
        setSpeakerMix(baseGain, direct, local, roomRatio, doorway, doorwayRatio, learned, 1);
    }

    /** 共享尾音沿用代表音箱的脉冲，各音箱保留独立的发送电平。 */
    public synchronized void setSpeakerMix(float baseGain, SpeakerTransmission direct, SpeakerReverbBus local,
            float roomRatio, SpeakerReverbBus doorway, float doorwayRatio, SpeakerReverbBus learned, float learnedRatio) {
        setSpeakerMix(baseGain, direct, local, roomRatio, doorway, doorwayRatio, learned, learnedRatio, System.nanoTime());
    }

    synchronized void setSpeakerMix(float baseGain, SpeakerTransmission direct, SpeakerReverbBus local,
            float roomRatio, SpeakerReverbBus doorway, float doorwayRatio, SpeakerReverbBus learned, float learnedRatio, long now) {
        if (!initialized || deviceLost || numBeds != 1 || numObjects != 0) return;
        float dry = clampGain(baseGain * direct.gain());
        if (learned != null && !paused && !speakerFilterUnavailable
                && mixLearnedRoom(baseGain, dry, direct.highGain(), learned, learnedRatio, now)) return;
        if (learnedMix) detachRoom();
        float wet = local == null ? 0 : clampGain(baseGain * roomRatio);
        float door = doorway == null ? 0 : clampGain(baseGain * doorwayRatio);
        float carrier = Math.max(dry, Math.max(wet, door));
        roomBus = bindRoom(roomBus, local, wet, carrier);
        doorwayBus = bindRoom(doorwayBus, doorway, door, carrier);
        finishSpeakerMix(dry, carrier, direct.highGain());
    }

    private boolean mixLearnedRoom(float base, float dry, float high, SpeakerReverbBus target, float ratio, long now) {
        int source = bedSources[0];
        if (!learnedMix) {
            float wet = clampGain(base * ratio);
            float carrier = Math.max(dry, wet);
            if (wet <= 0 || !bindLearnedRoom(target, wet / carrier)) return false;
            roomBus = target;
            doorwayBus = bindRoom(doorwayBus, null, 0, carrier);
            learnedMix = true;
            learnedIndex = 0;
            learnedCurrentRatio = ratio;
            learnedMixAt = now;
            finishSpeakerMix(dry, carrier, high);
            return true;
        }
        float blend = (float) -Math.expm1(-Math.max(0, now - learnedMixAt) / 150_000_000.0);
        learnedMixAt = now;
        if (target == roomBus) learnedCurrentRatio += blend * (ratio - learnedCurrentRatio);
        if (target == doorwayBus) learnedIncomingRatio += blend * (ratio - learnedIncomingRatio);
        if (doorwayBus == null && target != roomBus && target.bind(this, source, 0, 1 - learnedIndex)) {
            doorwayBus = target;
            learnedIncomingRatio = ratio;
            learnedTransitionAt = now;
            learnedDrainAt = Long.MIN_VALUE;
        } else if (doorwayBus == null && target != roomBus) {
            // 只有一路原生发送的设备保持旧脉冲，仍能逐渐改变湿声电平。
            learnedCurrentRatio += blend * (ratio - learnedCurrentRatio);
        }

        float oldWet = clampGain(base * learnedCurrentRatio);
        if (doorwayBus != null) {
            long elapsed = now - learnedTransitionAt;
            float newWet = clampGain(base * learnedIncomingRatio) * learnedFade(elapsed);
            float fadingWet = oldWet * (1 - learnedFade(elapsed - LEARNED_PREROLL_NANOS));
            float carrier = Math.max(dry, Math.max(fadingWet, newWet));
            if (doorwayBus.bind(this, source, sendRatio(newWet, carrier), 1 - learnedIndex)) {
                boolean oldStillBound = roomBus.bind(this, source, sendRatio(fadingWet, carrier), learnedIndex);
                if (oldStillBound && elapsed >= LEARNED_PREROLL_NANOS + LEARNED_FADE_NANOS
                        && learnedDrainAt == Long.MIN_VALUE) learnedDrainAt = now;
                if (!oldStillBound || learnedDrainAt != Long.MIN_VALUE && now - learnedDrainAt >= roomBus.tailNanos()) {
                    roomBus.detach(this);
                    roomBus = doorwayBus;
                    doorwayBus = null;
                    learnedIndex = 1 - learnedIndex;
                    learnedCurrentRatio = learnedIncomingRatio;
                }
                finishSpeakerMix(dry, carrier, high);
                return true;
            }
            doorwayBus.detach(this);
            doorwayBus = null;
        }
        float carrier = Math.max(dry, oldWet);
        if (!roomBus.bind(this, source, sendRatio(oldWet, carrier), learnedIndex)) return false;
        finishSpeakerMix(dry, carrier, high);
        return true;
    }

    private static float learnedFade(long elapsed) {
        float t = Math.clamp(elapsed / (float) LEARNED_FADE_NANOS, 0, 1);
        return t * t * (3 - 2 * t);
    }

    private static float sendRatio(float wet, float carrier) { return carrier > 0 ? wet / carrier : 0; }

    private void finishSpeakerMix(float dry, float carrier, float highGain) {
        boolean hasSend = roomBus != null || doorwayBus != null;
        setSpeakerFilter(hasSend ? dry / carrier : 1, highGain);
        if (speakerFilterUnavailable || !hasSend) detachRoom();
        setBedGain(0, roomBus == null && doorwayBus == null ? dry : carrier);
    }

    private boolean bindLearnedRoom(SpeakerReverbBus learned, float gain) {
        if (roomBus == null || roomBus == learned) return learned.bind(this, bedSources[0], gain);
        return SpeakerReverbBus.replace(roomBus, learned, this, bedSources[0], gain);
    }

    private SpeakerReverbBus bindRoom(SpeakerReverbBus previous, SpeakerReverbBus desired, float gain, float carrier) {
        if (previous != null && previous != desired) previous.detach(this);
        if (desired != null && !speakerFilterUnavailable && gain > 0 && !paused
                && desired.bind(this, bedSources[0], gain / carrier)) return desired;
        if (previous != null && previous == desired) previous.detach(this);
        return null;
    }

    private void detachRoom() {
        if (roomBus != null) roomBus.detach(this);
        if (doorwayBus != null) doorwayBus.detach(this);
        roomBus = doorwayBus = null;
        learnedMix = false;
        roomTailUntil = 0;
    }

    /** 在实体音箱的单声道输出上修改直达声高频，立即作用于已经排队的 PCM。 */
    public synchronized void setSpeakerHighFrequencyGain(float highGain) {
        setSpeakerFilter(1, highGain);
    }

    private void setSpeakerFilter(float gain, float highGain) {
        float requestedGain = Math.round(Math.clamp(gain, 0F, 1F) * 512) / 512F;
        float requested = Math.round(Math.clamp(highGain, 0F, 1F) * 128) / 128F;
        if (!initialized || deviceLost || numBeds != 1 || numObjects != 0) return;
        if (speakerFilterUnavailable) {
            speakerHighGain = requested;
            return;
        }
        if ((speakerHighGain == requested && speakerDirectGain == requestedGain)
                || !MinecraftOpenAlContext.ensure("speaker filter")) return;
        if (!AL.getCapabilities().ALC_EXT_EFX) {
            speakerFilterUnavailable = true;
            speakerHighGain = requested;
            return;
        }
        clearAlErrors();
        int binding = EXTEfx.AL_FILTER_NULL;
        if (requested < 1 || requestedGain < 1) {
            if (speakerFilter == EXTEfx.AL_FILTER_NULL) {
                speakerFilter = EXTEfx.alGenFilters();
                if (speakerFilter != EXTEfx.AL_FILTER_NULL) {
                    speakerFilterContext = ALC10.alcGetCurrentContext();
                    EXTEfx.alFilteri(speakerFilter, EXTEfx.AL_FILTER_TYPE, EXTEfx.AL_FILTER_LOWPASS);
                }
            }
            binding = speakerFilter;
            if (binding != EXTEfx.AL_FILTER_NULL) {
                EXTEfx.alFilterf(binding, EXTEfx.AL_LOWPASS_GAIN, requestedGain);
                EXTEfx.alFilterf(binding, EXTEfx.AL_LOWPASS_GAINHF, requested);
            }
        }
        // EFX 在绑定时复制参数；听者移动时复用本音箱的滤波器。
        AL10.alSourcei(bedSources[0], EXTEfx.AL_DIRECT_FILTER, binding);
        if (AL10.alGetError() != AL10.AL_NO_ERROR || (requested < 1 || requestedGain < 1) && binding == EXTEfx.AL_FILTER_NULL) {
            AL10.alSourcei(bedSources[0], EXTEfx.AL_DIRECT_FILTER, EXTEfx.AL_FILTER_NULL);
            speakerFilterUnavailable = true;
        }
        speakerHighGain = requested;
        speakerDirectGain = requestedGain;
    }

    /** 设置指定对象的增益 */
    public synchronized void setObjectGain(int obj, float gain) {
        if (initialized && !deviceLost && obj >= 0 && objectSources != null && obj < objectSources.length) {
            float clamped = clampGain(gain);
            if (objectGains[obj] == clamped || !MinecraftOpenAlContext.ensure("setObjectGain")) return;
            AL10.alSourcef(objectSources[obj], AL10.AL_GAIN, clamped);
            objectGains[obj] = clamped;
        }
    }

    public int getNumBeds() {
        return numBeds;
    }

    public int getNumObjects() {
        return numObjects;
    }

    /** 所有声道中最大的 Java pending block 深度。 */
    /** Called after pumpQueuedAudio on the existing output update thread; no reader-thread native calls. */
    public synchronized boolean isMediaDrained() {
        return initialized && !deviceLost && !paused && pendingMediaBlocks() == 0
                && primaryQueuedMediaFlags != null && !primaryQueuedMediaFlags.contains(Boolean.TRUE)
                && queuedMediaFlags.values().stream().noneMatch(flags -> flags.contains(Boolean.TRUE));
    }

    public synchronized int pendingMediaBlocks() {
        return Math.max(maxPendingSize(bedPending), maxPendingSize(objPending));
    }

    private static int maxPendingSize(ArrayDeque<float[]>[] queues) {
        int max = 0;
        if (queues != null) {
            for (ArrayDeque<float[]> queue : queues) {
                if (queue != null) {
                    max = Math.max(max, queue.size());
                }
            }
        }
        return max;
    }

    /** Advance only real native PCM that is already stale against the captured request.
     * One startup phase correction; no padding, guessed lead or reported-clock reanchor.
     * A zero native offset has not established actual playback yet, so callers retry later.
     */
    public synchronized boolean catchUpStartedMedia(long targetMediaSamples) {
        if (!initialized || deviceLost || paused || targetMediaSamples < 0L
                || !MinecraftOpenAlContext.ensure("catchUpStartedMedia")) return false;
        int primary = primarySource();
        if (primary == 0 || primaryQueuedMediaFlags == null || primaryQueuedMediaFlags.isEmpty()
                || primaryQueuedMediaFlags.stream().anyMatch(flag -> !Boolean.TRUE.equals(flag))) return false;
        int offset = AL10.alGetSourcei(primary, AL11.AL_SAMPLE_OFFSET);
        if (checkDeviceLost("catchUpStartedMedia:offset") || offset <= 0
                || AL10.alGetSourcei(primary, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING) return false;
        if (targetMediaSamples > sourceMediaBaseSamples.getOrDefault(primary, 0L) + offset) {
            detachRoom();
            resetReflections();
        }
        catchUpSourceGroup(bedSources, targetMediaSamples);
        catchUpSourceGroup(objectSources, targetMediaSamples);
        return !deviceLost;
    }

    private void catchUpSourceGroup(int[] sources, long targetMediaSamples) {
        if (sources == null) return;
        for (int source : sources) {
            int queued = AL10.alGetSourcei(source, AL10.AL_BUFFERS_QUEUED);
            int offset = AL10.alGetSourcei(source, AL11.AL_SAMPLE_OFFSET);
            if (checkDeviceLost("catchUpSourceGroup:read")) return;
            long end = queued * (long) SAMPLES_PER_BUFFER;
            long target = Math.min(Math.max(0L, end - 1L),
                    Math.max(0L, targetMediaSamples - sourceMediaBaseSamples.getOrDefault(source, 0L)));
            if (queued > 0 && target > offset) {
                AL10.alSourcei(source, AL11.AL_SAMPLE_OFFSET, (int) Math.min(Integer.MAX_VALUE, target));
                if (checkDeviceLost("catchUpSourceGroup:seek")) return;
            }
        }
    }

    public synchronized long getConsumedSamples() {
        long baseSamples = mediaConsumedBuffers * (long) SAMPLES_PER_BUFFER;
        if (!initialized || deviceLost || !MinecraftOpenAlContext.ensure("getConsumedSamples")) {
            return baseSamples;
        }
        int source = primarySource();
        if (source == 0) {
            return baseSamples;
        }
        if (primaryQueuedMediaFlags == null || !Boolean.TRUE.equals(primaryQueuedMediaFlags.peekFirst())) {
            return baseSamples;
        }
        // 设备可在两次游戏更新之间读完多块；停止状态也要计入已经播完、尚待回收的块。
        long sample = nativePlaybackSample();
        if (queuedPropagationTail > 0) sample = Math.min(sample, baseSamples
                + (long) (primaryQueuedMediaFlags.size() - queuedPropagationTail) * SAMPLES_PER_BUFFER);
        return checkDeviceLost("getConsumedSamples") ? baseSamples : Math.max(baseSamples, sample);
    }

    /**
     * 当前 primary source 中尚未播完的非媒体预滚/启动静音样本数。
     *
     * <p>
     * OpenAL source 初始化时会先排入 {@link #NUM_BUFFERS} 个静音 buffer 来让 source 立即播放，
     * 真正的媒体 PCM 只能在这些 buffer 被处理后逐步替换进去。媒体消费计数故意不把这些静音算进媒体时间，
     * 但对视频/歌词同步来说，它们仍然是实际可听声音前面的输出延迟。seek 后这段延迟通常约 256ms，
     * 需要从对外暴露的“可听媒体时间”里扣除，避免视频先跑。
     * </p>
     */
    public synchronized long getOutputDelaySamples() {
        if (!initialized || deviceLost || !MinecraftOpenAlContext.ensure("getOutputDelaySamples")) {
            return 0L;
        }
        int source = primarySource();
        if (source == 0 || primaryQueuedMediaFlags == null || primaryQueuedMediaFlags.isEmpty()
                || Boolean.TRUE.equals(primaryQueuedMediaFlags.peekFirst())) {
            return 0L;
        }
        int byteOffset;
        try {
            byteOffset = AL10.alGetSourcei(source, AL11.AL_BYTE_OFFSET);
        } catch (Throwable ignored) {
            return 0L;
        }
        if (checkDeviceLost("getOutputDelaySamples:alGetSourcei")) {
            return 0L;
        }
        long sampleOffset = Math.max(0L, byteOffset / Math.max(1, bytesPerSample));
        long delayBuffers = 0L;
        for (Boolean media : primaryQueuedMediaFlags) {
            if (Boolean.TRUE.equals(media)) {
                break;
            }
            delayBuffers++;
        }
        if (delayBuffers <= 0L) {
            return 0L;
        }
        long delaySamples = delayBuffers * (long) SAMPLES_PER_BUFFER;
        return Math.max(0L, delaySamples - Math.min(SAMPLES_PER_BUFFER - 1L, sampleOffset));
    }

    /**
     * 清空所有已排入 OpenAL 但尚未真正播放的媒体 buffer，并重新排入静音预滚
     * 
     * @return flush 后 primary source 已真实消费的媒体 sample 数
     */
    public synchronized long flushQueuedAudio() {
        speakerPcmShelf = null;
        detachRoom();
        resetReflections();
        long consumedSamples = getConsumedSamples();
        resetSpeakerFlight();
        if (!initialized || deviceLost || !MinecraftOpenAlContext.ensure("flushQueuedAudio")) {
            return consumedSamples;
        }
        clearPendingQueues(bedPending);
        clearPendingQueues(objPending);
        flushSourceGroup(bedSources, bedBuffers);
        flushSourceGroup(objectSources, objBuffers);
        mediaConsumedBuffers = consumedSamples / SAMPLES_PER_BUFFER;
        sourceMediaBaseSamples.replaceAll((source, ignored) -> mediaConsumedBuffers * (long) SAMPLES_PER_BUFFER);
        if (primaryQueuedMediaFlags != null) {
            primaryQueuedMediaFlags.clear();
            queuedMediaFlags.clear();
        }
        return consumedSamples;
    }

    /**
     * 清空待播放输出队列，并把媒体播放头推进到指定位置。
     *
     * <p>
     * 用于音频输出端已经堆积了明显过期的 buffer 时，丢弃旧声音并让后续同步诊断以新的媒体位置为基准。
     * </p>
     */
    public synchronized long flushQueuedAudio(long mediaPositionSamples) {
        long consumedSamples = flushQueuedAudio();
        long baselineSamples = Math.max(consumedSamples, Math.max(0L, mediaPositionSamples));
        mediaConsumedBuffers = baselineSamples / SAMPLES_PER_BUFFER;
        sourceMediaBaseSamples.replaceAll((source, ignored) -> mediaConsumedBuffers * (long) SAMPLES_PER_BUFFER);
        return mediaConsumedBuffers * (long) SAMPLES_PER_BUFFER;
    }

    /**
     * 立即停止所有 OpenAL source 并丢弃待播放队列，用于同一唱片机切换到新播放 session 时
     * 先把旧音频从实际输出端硬切掉，再异步释放 native 资源。
     */
    public synchronized void hardStopOutput() {
        resetSpeakerFlight();
        speakerPcmShelf = null;
        detachRoom();
        resetReflections();
        if (!initialized || deviceLost || !MinecraftOpenAlContext.ensure("hardStopOutput")) {
            return;
        }
        clearPendingQueues(bedPending);
        clearPendingQueues(objPending);
        stopAndClearSourceGroup(bedSources);
        stopAndClearSourceGroup(objectSources);
        Arrays.fill(bedGains, Float.NaN);
        Arrays.fill(objectGains, Float.NaN);
        if (primaryQueuedMediaFlags != null) {
            primaryQueuedMediaFlags.clear();
                queuedMediaFlags.clear();
        }
        mediaConsumedBuffers = 0L;
    }

    public synchronized void cleanup() {
        resetSpeakerFlight();
        detachRoom();
        resetReflections();
        initialized = false;
        int[] bedSourcesToDelete = bedSources;
        int[] objectSourcesToDelete = objectSources;
        int[][] bedBuffersToDelete = bedBuffers;
        int[][] objBuffersToDelete = objBuffers;
        int filterToDelete = speakerFilter;
        long filterContext = speakerFilterContext;
        ByteBuffer uploadScratchToFree = uploadScratch;
        clearLocalReferences();
        if (uploadScratchToFree != null) {
            MemoryResourceTracker.freed(Category.AUDIO_STAGING, uploadScratchToFree.capacity());
            MemoryUtil.memFree(uploadScratchToFree);
        }
        OpenALNativeDeleteQueue.enqueue(bedSourcesToDelete, objectSourcesToDelete,
                bedBuffersToDelete, objBuffersToDelete, filterToDelete, filterContext);
    }

    public static int pendingNativeDeleteBatches() {
        return OpenALNativeDeleteQueue.pendingBatches();
    }

    public static void tickNativeDeletes(long nowNanos) {
        OpenALNativeDeleteQueue.tick(nowNanos);
    }

    private void detectAudioFormat() {
        boolean hasFloat = AL10.alIsExtensionPresent("AL_EXT_FLOAT32");
        useFloat32 = hasFloat;
        monoFormat = hasFloat ? EXTFloat32.AL_FORMAT_MONO_FLOAT32 : AL10.AL_FORMAT_MONO16;
        bytesPerSample = hasFloat ? 4 : 2;
    }

    private void clearLocalReferences() {
        numBeds = 0;
        numObjects = 0;
        bedSources = null;
        objectSources = null;
        bedBuffers = null;
        objBuffers = null;
        bedPending = null;
        objPending = null;
        bedGains = null;
        objectGains = null;
        sourcePositions = null;
        speakerHighGain = speakerDirectGain = 1;
        speakerFilterUnavailable = false;
        speakerFilter = 0;
        speakerFilterContext = 0;
        speakerPcmShelf = null;
        uploadScratch = null;
        deviceLost = false;
        primaryQueuedMediaFlags = null;
            queuedMediaFlags.clear();
        availableBuffers.clear();
        sourceMediaBaseSamples.clear();
        mediaConsumedBuffers = 0L;
    }

    private int primarySource() {
        if (bedSources != null && bedSources.length > 0) {
            return bedSources[0];
        }
        if (objectSources != null && objectSources.length > 0) {
            return objectSources[0];
        }
        return 0;
    }

    @SuppressWarnings("unchecked")
    private static ArrayDeque<float[]>[] newPendingQueues(int count) {
        ArrayDeque<float[]>[] queues = new ArrayDeque[count];
        for (int i = 0; i < count; i++) {
            queues[i] = new ArrayDeque<>();
        }
        return queues;
    }

    private static float[] filledGains(int count) {
        float[] gains = new float[count];
        for (int i = 0; i < count; i++)
            gains[i] = 1.0f;
        return gains;
    }

    /** 初始化一组 source（bed 或 object），失败时调用 cleanup() 并返回 false */
    private boolean initSourceGroup(String label, int count, int[] sources, int[][] buffers) {
        for (int i = 0; i < count; i++) {
            sources[i] = genSource(label, i);
            if (sources[i] == 0) {
                cleanup();
                return false;
            }
            ArrayDeque<Integer> available = new ArrayDeque<>(NUM_BUFFERS);
            availableBuffers.put(sources[i], available);
            sourceMediaBaseSamples.put(sources[i], 0L);
            // 首次排队前 pumpSource 会写入 PCM。一次分配全部空名额即可。
            clearAlErrors();
            AL10.alGenBuffers(buffers[i]);
            int error = AL10.alGetError();
            if (error != AL10.AL_NO_ERROR) {
                LOGGER.error("OpenAL {}[{}] 缓冲分配失败: 0x{}", label, i, Integer.toHexString(error));
                cleanup();
                return false;
            }
            for (int buffer : buffers[i]) available.addLast(buffer);
            AL10.alSourcei(sources[i], AL10.AL_SOURCE_RELATIVE, AL10.AL_FALSE);
            forceSourceSpatialize(sources[i]);
            AL10.alSourcef(sources[i], AL10.AL_REFERENCE_DISTANCE, 3.0f);
            AL10.alSourcef(sources[i], AL10.AL_MAX_DISTANCE, 48.0f);
            AL10.alSourcef(sources[i], AL10.AL_ROLLOFF_FACTOR, 0.0f);
        }
        return true;
    }

    private void enqueuePending(ArrayDeque<float[]> queue, float[] pcm) {
        if (queue == null)
            return;
        if (queue.size() >= MAX_PENDING_BLOCKS)
            return;
        float[] copy = new float[SAMPLES_PER_BUFFER];
        if (pcm != null) {
            System.arraycopy(pcm, 0, copy, 0, Math.min(SAMPLES_PER_BUFFER, pcm.length));
        }
        queue.offerLast(copy);
    }

    private static boolean hasPendingCapacity(ArrayDeque<float[]>[] queues, int count) {
        return hasPendingCapacity(queues, count, 1);
    }

    private static boolean hasPendingCapacity(ArrayDeque<float[]>[] queues, int count, int requiredBlocks) {
        if (queues == null || count <= 0 || count > queues.length) {
            return false;
        }
        for (int i = 0; i < count; i++) {
            if (queues[i] == null || queues[i].size() > MAX_PENDING_BLOCKS - requiredBlocks) {
                return false;
            }
        }
        return true;
    }

    private void enqueuePending(ArrayDeque<float[]> queue, float[] pcm, int offset) {
        if (queue == null)
            return;
        // 满了不丢旧块（丢旧块会导致音频跳跃+空洞），直接跳过
        if (queue.size() >= MAX_PENDING_BLOCKS)
            return;
        float[] copy = new float[SAMPLES_PER_BUFFER];
        if (pcm != null && offset < pcm.length) {
            System.arraycopy(pcm, offset, copy, 0, Math.min(SAMPLES_PER_BUFFER, pcm.length - offset));
        }
        queue.offerLast(copy);
    }

    private static void clearPendingQueues(ArrayDeque<float[]>[] queues) {
        if (queues == null) {
            return;
        }
        for (ArrayDeque<float[]> queue : queues) {
            if (queue != null) {
                queue.clear();
            }
        }
    }

    private void flushSourceGroup(int[] sources, int[][] buffers) {
        if (sources == null || buffers == null) {
            return;
        }
        for (int i = 0; i < Math.min(sources.length, buffers.length); i++) {
            int source = sources[i];
            if (source == 0) {
                continue;
            }
            try {
                AL10.alSourceStop(source);
                int queued = AL10.alGetSourcei(source, AL10.AL_BUFFERS_QUEUED);
                while (queued-- > 0) {
                    AL10.alSourceUnqueueBuffers(source);
                    if (checkDeviceLost("flushQueuedAudio:alSourceUnqueueBuffers")) {
                        return;
                    }
                }
                // Every allocated buffer is unqueued now. Keep an empty reusable pool,
                // rather than putting a new silence interval ahead of the next media.
                ArrayDeque<Integer> available = availableBuffers.computeIfAbsent(source,
                        ignored -> new ArrayDeque<>(NUM_BUFFERS));
                available.clear();
                for (int buffer : buffers[i]) {
                    available.offerLast(buffer);
                }
            } catch (Throwable error) {
                if (checkDeviceLost("flushQueuedAudio")) {
                    return;
                }
                LOGGER.debug("OpenAL source flush failed: {}", error.toString());
            }
        }
    }

    private void stopAndClearSourceGroup(int[] sources) {
        if (sources == null) {
            return;
        }
        for (int source : sources) {
            if (source == 0) {
                continue;
            }
            try {
                AL10.alSourcef(source, AL10.AL_GAIN, 0.0f);
                AL10.alSourceStop(source);
                int queued = AL10.alGetSourcei(source, AL10.AL_BUFFERS_QUEUED);
                while (queued-- > 0) {
                    int buffer = AL10.alSourceUnqueueBuffers(source);
                    availableBuffers.computeIfAbsent(source, ignored -> new ArrayDeque<>(NUM_BUFFERS))
                            .offerLast(buffer);
                    if (checkDeviceLost("hardStopOutput:alSourceUnqueueBuffers")) {
                        return;
                    }
                }
            } catch (Throwable error) {
                if (checkDeviceLost("hardStopOutput")) {
                    return;
                }
                LOGGER.debug("OpenAL source hard-stop failed: {}", error.toString());
            }
        }
    }

    private void pumpSource(int sourceId, ArrayDeque<float[]> pending, float gain, int startOffset) {
        ArrayDeque<Integer> available = availableBuffers.get(sourceId);
        if (available == null) {
            return;
        }
        ArrayDeque<Boolean> mediaFlags = queuedMediaFlags.computeIfAbsent(sourceId,
                ignored -> new ArrayDeque<>(NUM_BUFFERS));
        boolean hadMedia = !mediaFlags.isEmpty();
        int processed = AL10.alGetSourcei(sourceId, AL10.AL_BUFFERS_PROCESSED);
        if (checkDeviceLost("pumpSource:alGetSourcei")) {
            return;
        }
        while (processed-- > 0) {
            int buffer = AL10.alSourceUnqueueBuffers(sourceId);
            if (buffer == 0 && checkDeviceLost("pumpSource:alSourceUnqueueBuffers")) {
                return;
            }
            Boolean media = mediaFlags.pollFirst();
            boolean tail = Boolean.FALSE.equals(media) && sourceId == primarySource() && queuedPropagationTail > 0;
            if (tail) queuedPropagationTail--;
            if (Boolean.TRUE.equals(media) || tail) {
                sourceMediaBaseSamples.merge(sourceId, (long) SAMPLES_PER_BUFFER, Long::sum);
            }
            if (sourceId == primarySource()) {
                boolean consumedMedia = primaryQueuedMediaFlags != null
                        && Boolean.TRUE.equals(primaryQueuedMediaFlags.pollFirst());
                if (consumedMedia) {
                    mediaConsumedBuffers++;
                }
            }
            available.offerLast(buffer);
        }
        boolean ranDry = hadMedia && mediaFlags.isEmpty() && pending != null && !pending.isEmpty();
        boolean physical = propagationDelay != null && sourceId == primarySource();
        while (!available.isEmpty() && pending != null) {
            boolean media = !pending.isEmpty();
            if (!media && !(physical && speakerInputComplete && propagationDelay.hasTail())) break;
            int buffer = available.removeFirst();
            float[] pcm = media ? pending.removeFirst() : null;
            if (physical) pcm = propagationDelay.render(pcm);
            float[] dry = pcm;
            if (sourceId == primarySource() && speakerFilterUnavailable) {
                if (speakerPcmShelf == null) speakerPcmShelf = new SpeakerPcmShelf(actualSampleRate, SAMPLES_PER_BUFFER);
                dry = speakerPcmShelf.apply(pcm, speakerHighGain);
            }
            fillBuffer(buffer, dry, gain);
            AL10.alSourceQueueBuffers(sourceId, buffer);
            if (checkDeviceLost("pumpSource:alSourceQueueBuffers")) {
                return;
            }
            mediaFlags.offerLast(media);
            if (!media) queuedPropagationTail++;
            if (sourceId == primarySource() && primaryQueuedMediaFlags != null) {
                if (speakerHistory != null) {
                    long start = sourceMediaBaseSamples.getOrDefault(sourceId, 0L)
                            + (long) primaryQueuedMediaFlags.size() * SAMPLES_PER_BUFFER;
                    speakerHistory.append(start, pcm);
                }
                primaryQueuedMediaFlags.offerLast(media);
            }
        }
        if (!paused && AL10.alGetSourcei(sourceId, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING
                && AL10.alGetSourcei(sourceId, AL10.AL_BUFFERS_QUEUED) > 0) {
            if (ranDry && speakerHistory != null) ReflectionPerformanceMonitor.CLIENT.devicePressure();
            if (startOffset > 0) AL10.alSourcei(sourceId, AL11.AL_SAMPLE_OFFSET, startOffset);
            AL10.alSourcePlay(sourceId);
        }
    }

    private void applyPausedState(int[] sources, boolean pause) {
        if (sources == null) {
            return;
        }
        for (int source : sources) {
            if (source == 0) {
                continue;
            }
            try {
                int state = AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE);
                int queuedBuffers = !pause && state == AL10.AL_STOPPED
                        ? AL10.alGetSourcei(source, AL10.AL_BUFFERS_QUEUED)
                                - AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED) : 0;
                OpenAlPauseStatePolicy.Action action = OpenAlPauseStatePolicy.action(
                        pause, pauseSourceState(state), queuedBuffers);
                if (action == OpenAlPauseStatePolicy.Action.PAUSE) {
                    AL10.alSourcePause(source);
                } else if (action == OpenAlPauseStatePolicy.Action.PLAY) {
                    AL10.alSourcePlay(source);
                }
                if (checkDeviceLost(pause ? "pauseSources" : "resumeSources")) {
                    return;
                }
            } catch (Throwable error) {
                if (checkDeviceLost(pause ? "pauseSources" : "resumeSources")) {
                    return;
                }
                LOGGER.debug("OpenAL source {} failed: {}", pause ? "pause" : "resume", error.toString());
            }
        }
    }

    private static OpenAlPauseStatePolicy.SourceState pauseSourceState(int state) {
        if (state == AL10.AL_PLAYING) {
            return OpenAlPauseStatePolicy.SourceState.PLAYING;
        }
        if (state == AL10.AL_PAUSED) {
            return OpenAlPauseStatePolicy.SourceState.PAUSED;
        }
        if (state == AL10.AL_STOPPED) {
            return OpenAlPauseStatePolicy.SourceState.STOPPED;
        }
        return OpenAlPauseStatePolicy.SourceState.OTHER;
    }

    /**
     * 检测 OpenAL 设备是否已被重置（其他模组调用 alcResetDeviceSOFT 等）
     * 设备重置后所有已分配的 source/buffer 句柄失效，继续使用会持续报 AL_INVALID_NAME
     * 一旦检测到，标记 deviceLost，上层应重建整个 OpenAL 管线
     */
    private boolean checkDeviceLost(String context) {
        int err = AL10.alGetError();
        if (err == AL10.AL_NO_ERROR) {
            return false;
        }
        if (err == AL10.AL_INVALID_NAME) {
            if (!deviceLost) {
                deviceLost = true;
                MinecraftOpenAlContext.invalidate(); // 设备失效后缓存作废，下次调用时重建
                LOGGER.warn("OpenAL device lost detected ({}): source/buffer handles invalidated. "
                        + "This can happen when another mod resets the OpenAL device (e.g. Sound Physics). "
                        + "Spatial audio will be reinitialized on next tick.",
                        context);
            }
            return true;
        }
        // 其他错误码（如 AL_INVALID_OPERATION）记录但不停止
        LOGGER.debug("OpenAL error in {}: 0x{}", context, Integer.toHexString(err).toUpperCase());
        return false;
    }

    /** 查询设备是否已丢失，供上层（DolbyAudioHandler/StereoOpenALHandler）重建 */
    public boolean isDeviceLost() {
        return deviceLost;
    }

    /** 浮点方向总线允许多路相关信号相加超过 1，留给最终的设备混音器处理峰值。 */
    void fillReflectionMix(int bufferId, float[] pcm) {
        uploadScratch.clear();
        for (float sample : pcm) uploadScratch.putFloat(sample);
        uploadScratch.flip();
        AL10.alBufferData(bufferId, monoFormat, uploadScratch, actualSampleRate);
    }

    void fillBuffer(int bufferId, float[] pcm, float gain) {
        int len = SAMPLES_PER_BUFFER;
        ByteBuffer buf = uploadScratch;
        if (buf == null || buf.capacity() < len * bytesPerSample) {
            if (buf != null) {
                MemoryResourceTracker.freed(Category.AUDIO_STAGING, buf.capacity());
                MemoryUtil.memFree(buf);
            }
            buf = MemoryUtil.memAlloc(len * bytesPerSample).order(ByteOrder.LITTLE_ENDIAN);
            MemoryResourceTracker.allocated(Category.AUDIO_STAGING, buf.capacity());
            uploadScratch = buf;
        }
        buf.clear();
        if (useFloat32) {
            for (int i = 0; i < len; i++) {
                float sample = (pcm != null && i < pcm.length) ? pcm[i] * gain : 0f;
                buf.putFloat(Math.max(-1.0f, Math.min(1.0f, sample)));
            }
        } else {
            for (int i = 0; i < len; i++) {
                float sample = (pcm != null && i < pcm.length) ? pcm[i] * gain : 0f;
                int intSample = Math.round(sample * 32767.0f);
                intSample = Math.max(-32768, Math.min(32767, intSample));
                buf.putShort((short) intSample);
            }
        }
        buf.flip();
        AL10.alBufferData(bufferId, monoFormat, buf, actualSampleRate);
    }

    private float[] frontToMachine(float[] listenerForward) {
        if (listenerForward != null && listenerForward.length >= 3) {
            float fx = listenerForward[0];
            float fz = listenerForward[2];
            float len = (float) Math.sqrt(fx * fx + fz * fz);
            if (len > 0.15f) {
                lastFrontToMachine[0] = fx / len;
                lastFrontToMachine[1] = 0f;
                lastFrontToMachine[2] = fz / len;
            }
        }
        return lastFrontToMachine;
    }

    private static float clampGain(float gain) {
        return Math.max(0.0f, Math.min(1.0f, gain));
    }

    private void updateWorldSourcePosition(int sourceId, int index, float[] listenerPos, float[] front, float[] local) {
        float lx = local != null && local.length > 0 ? local[0] : 0f;
        float ly = local != null && local.length > 1 ? local[1] : 0f;
        float lz = local != null && local.length > 2 ? local[2] : 0f;

        float rightX = -front[2];
        float rightZ = front[0];
        float worldX = listenerPos[0] + rightX * lx + front[0] * lz;
        float worldY = listenerPos[1] + ly;
        float worldZ = listenerPos[2] + rightZ * lx + front[2] * lz;
        setSourcePosition(sourceId, index, worldX, worldY, worldZ);
    }

    private void setSourcePosition(int sourceId, int index, float x, float y, float z) {
        int i = index * 3;
        if (sourcePositions[i] == x && sourcePositions[i + 1] == y && sourcePositions[i + 2] == z) return;
        AL10.alSource3f(sourceId, AL10.AL_POSITION, x, y, z);
        sourcePositions[i] = x;
        sourcePositions[i + 1] = y;
        sourcePositions[i + 2] = z;
    }

    static void forceSourceSpatialize(int sourceId) {
        if (AL10.alIsExtensionPresent("AL_SOFT_source_spatialize")) {
            AL10.alSourcei(sourceId, SOFTSourceSpatialize.AL_SOURCE_SPATIALIZE_SOFT, AL10.AL_TRUE);
        }
    }

    private static synchronized void ensureHrtfEnabled() {
        if (hrtfAttempted || !HRTF_PROPERTIES.forceHrtf())
            return;
        if (isChannelLoaded() && !HRTF_PROPERTIES.forceHrtfWithChannel()) {
            LOGGER.warn(
                    "OpenAL HRTF: Channel mod detected; skip alcResetDeviceSOFT to avoid disrupting voice EFX sources. Set -Dncpb.dolby.force_hrtf_with_channel=true to override.");
            hrtfAttempted = true;
            return;
        }
        hrtfAttempted = true;
        long context = ALC10.alcGetCurrentContext();
        if (context == 0L) {
            LOGGER.warn("OpenAL HRTF: 当前没有 OpenAL context，跳过强制启用");
            return;
        }
        long device = ALC10.alcGetContextsDevice(context);
        if (device == 0L) {
            LOGGER.warn("OpenAL HRTF: 无法获取 OpenAL device，跳过强制启用");
            return;
        }
        if (!ALC10.alcIsExtensionPresent(device, "ALC_SOFT_HRTF")) {
            LOGGER.warn("OpenAL HRTF: 当前设备不支持 ALC_SOFT_HRTF");
            return;
        }
        IntBuffer attrs = BufferUtils.createIntBuffer(3);
        attrs.put(SOFTHRTF.ALC_HRTF_SOFT).put(AL10.AL_TRUE).put(0).flip();
        boolean ok;
        try {
            ok = SOFTHRTF.alcResetDeviceSOFT(device, attrs);
        } catch (Throwable t) {
            LOGGER.warn("OpenAL HRTF: alcResetDeviceSOFT 调用失败", t);
            return;
        }
        int status = ALC10.alcGetInteger(device, SOFTHRTF.ALC_HRTF_STATUS_SOFT);
        LOGGER.debug("OpenAL HRTF: reset={}, status={}", ok, hrtfStatusName(status));
    }

    private static String hrtfStatusName(int status) {
        return switch (status) {
            case SOFTHRTF.ALC_HRTF_DISABLED_SOFT -> "disabled";
            case SOFTHRTF.ALC_HRTF_ENABLED_SOFT -> "enabled";
            case SOFTHRTF.ALC_HRTF_DENIED_SOFT -> "denied";
            case SOFTHRTF.ALC_HRTF_REQUIRED_SOFT -> "required";
            case SOFTHRTF.ALC_HRTF_HEADPHONES_DETECTED_SOFT -> "headphones-detected";
            case SOFTHRTF.ALC_HRTF_UNSUPPORTED_FORMAT_SOFT -> "unsupported-format";
            default -> "unknown(" + status + ")";
        };
    }

    private static boolean isChannelLoaded() {
        try {
            return ModList.get().isLoaded("channel");
        } catch (Throwable ignored) {
            return false;
        }
    }

    static void stopAndDelete(int sourceId) {
        AL10.alSourceStop(sourceId);
        // 取消所有缓冲区的排队
        int queued = AL10.alGetSourcei(sourceId, AL10.AL_BUFFERS_QUEUED);
        for (int i = 0; i < queued; i++) {
            AL10.alSourceUnqueueBuffers(sourceId);
        }
        AL10.alDeleteSources(sourceId);
    }

    // ── Source / Buffer 分配（含失败检测） ──

    /**
     * 生成一个 OpenAL source。失败时返回 0，上层应立即 {@link #cleanup()}
     */
    private static int genSource(String type, int index) {
        clearAlErrors();
        int source = AL10.alGenSources();
        int err = AL10.alGetError();
        if ((err == AL10.AL_OUT_OF_MEMORY || source == 0) && SpeakerReflectionVoice.yieldToPrimary()) {
            if (source != 0) AL10.alDeleteSources(source);
            clearAlErrors();
            source = AL10.alGenSources();
            err = AL10.alGetError();
        }
        if (err != AL10.AL_NO_ERROR) {
            if (source != 0) {
                AL10.alDeleteSources(source);
            }
            LOGGER.error("OpenAL genSource({}[{}]) 失败: AL error 0x{}", type, index,
                    Integer.toHexString(err).toUpperCase());
            return 0;
        }
        if (source == 0) {
            LOGGER.error("OpenAL genSource({}[{}]) 返回 0: 设备 source 已耗尽或未初始化", type, index);
            return 0;
        }
        return source;
    }

    static void clearAlErrors() {
        for (int i = 0; i < 8 && AL10.alGetError() != AL10.AL_NO_ERROR; i++) {
            // Clear stale context errors before attributing an error to a new allocation.
        }
    }
}
