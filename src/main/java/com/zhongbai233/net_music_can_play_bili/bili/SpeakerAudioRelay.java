package com.zhongbai233.net_music_can_play_bili.bili;

import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.media.audio.AudioUtils;
import com.zhongbai233.net_music_can_play_bili.media.audio.SeatCalibration;
import com.zhongbai233.net_music_can_play_bili.media.audio.SpeakerReverbBus;
import com.zhongbai233.net_music_can_play_bili.media.audio.AudioPlaybackRange;
import com.zhongbai233.net_music_can_play_bili.media.audio.LearnedRoomSend;

import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackApproachPredictor;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackPresentationEnvelope;
import com.zhongbai233.net_music_can_play_bili.client.PlaybackLatencyBench;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerTransmission;
import com.zhongbai233.net_music_can_play_bili.client.audio.WorldSpeakerAcoustics;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerDiffraction;
import com.zhongbai233.net_music_can_play_bili.media.audio.OpenALSpatialAudio;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import java.util.List;
import java.util.UUID;
import com.zhongbai233.net_music_can_play_bili.media.audio.SpeakerDirectivity;
import java.util.concurrent.atomic.AtomicBoolean;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerRayDebug;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerReflection;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerReflectionSend;

/**
 * 音响独立音频输出 — 单声道，只接收已拆分好的目标声道 PCM
 * Native media is queued only after the owning handler starts, without synthetic pre-roll.
 * A newly attached relay inherits the owner's media baseline.
 */
public class SpeakerAudioRelay {
    private static final int SAMPLES_PER_BLOCK = 256;
    private static final float[] MONO_POS = { 0, 0, 1.0f };

    private volatile OpenALSpatialAudio spatialAudio;
    private volatile boolean initialized;
    private volatile boolean started;
    private volatile int channelIndex = -1;
    private volatile boolean autoMixJoc;
    private volatile boolean takeOverMainOutput = true;
    private volatile float userVolume = 1.0f;
    private volatile float calibrationGain = 1;
    private float savedCalibrationGain = 1;
    private boolean previewingCalibration;
    private int savedDelayMicros, calibrationDelayMicros;
    private volatile float rangeGain = 1.0f;
    private volatile float areaGain = 1.0f;
    private volatile float maxDistance = AudioUtils.MAX_AUDIBLE_DISTANCE;
    private volatile boolean preparationDemand;
    private volatile float[] speakerPos;
    private WorldSpeakerAcoustics acoustics;
    private SpeakerReverbBus roomBus, doorwayBus;
    private volatile LearnedRoomSend learnedRoomSend;
    private float doorwaySend;
    private BlockPos physicalSpeaker;
    private Vec3 sourceCenter;
    private Vec3 listenerEar;
    private volatile SpeakerDirectivity emissionPattern;
    /** 仅本地座位 A/B 试听使用，退出时恢复端点同步的朝向。 */
    private volatile SpeakerDirectivity previewPattern;
    private UUID endpointId;
    private long directionRevision;
    private int packedDirection;
    private volatile List<SpeakerReflection> reflections = List.of();
    private List<SpeakerReflectionSend> reflectionSends = List.of();
    private OpenALSpatialAudio reflectionClock;
    private boolean sharedReflectionFrame;
    private final SpeakerSignalLevel signalLevel = new SpeakerSignalLevel();
    private volatile boolean handlerStarted;
    private boolean waitingForSharedClock;
    private boolean worldOutputMuted;
    private final PlaybackPresentationEnvelope presentationEnvelope = new PlaybackPresentationEnvelope();
    private volatile boolean paused;
    private int pendingFed = 0;
    private long totalSamplesFed = 0L;
    private long timelineBaselineSamples;
    private int sampleRate = 48000;
    private final SpeakerBassFilter bassFilter = new SpeakerBassFilter();
    private SpeakerCrossover crossover;
    private float subBlend, previousBassShare = 1;
    private float previousBedGain = Float.NaN;

    public void setChannelIndex(int idx) {
        if (channelIndex != idx) {
            resetBass();
            previousBedGain = Float.NaN;
            signalLevel.reset();
        }
        this.channelIndex = idx;
    }

    public int getChannelIndex() {
        return channelIndex;
    }

    public void setAutoMixJoc(boolean v) {
        this.autoMixJoc = v;
    }

    public boolean isAutoMixJoc() {
        return autoMixJoc;
    }

    /** 是否会实际领取至少一个输入声道并尝试输出。 */
    public boolean hasOutputIntent() {
        return (channelIndex == SpeakerBlockEntity.CH_FULL_MIX || channelIndex >= 0 && channelIndex < SpeakerBlockEntity.CH_COUNT)
                && userVolume > 0.0F;
    }

    public void setTakeOverMainOutput(boolean takeOverMainOutput) {
        this.takeOverMainOutput = takeOverMainOutput;
    }

    public boolean takesOverMainOutput() {
        return takeOverMainOutput;
    }

    public void setUserVolume(float v) {
        this.userVolume = AudioPlaybackRange.clampVolume(v);
    }

    /** 固定的座位微调只在输出级生效，不改变音量滑块对应的播放范围。 */
    public void setCalibrationDb(float db) {
        savedCalibrationGain = SeatCalibration.linear(db);
        if (!previewingCalibration) calibrationGain = savedCalibrationGain;
    }

    public void previewCalibration(@Nullable Float db) {
        previewCalibration(db, 0, 0);
    }

    public void previewCalibration(@Nullable Float db, int direction) {
        previewCalibration(db, direction, savedDelayMicros);
    }

    /** 试听微调和建议的网罩方向。方向为零时沿用实体端点的朝向。 */
    public void previewCalibration(@Nullable Float db, int direction, int delayMicros) {
        calibrationDelayMicros = db == null ? savedDelayMicros : SeatCalibration.clampDelay(delayMicros);
        previewingCalibration = db != null;
        previewPattern = db == null || direction == 0 ? null : SpeakerDirectivity.unpack(direction);
        calibrationGain = db == null ? savedCalibrationGain
                : SeatCalibration.linear(db);
    }

    /** 保存端点的微秒补偿，试听期间延后应用。 */
    public void setSeatDelay(int micros) {
        savedDelayMicros = SeatCalibration.clampDelay(micros);
        if (!previewingCalibration) calibrationDelayMicros = savedDelayMicros;
    }

    public void setRangeGain(float gain) {
        this.rangeGain = AudioUtils.clampGain(gain);
    }

    public void setAreaGain(float gain) {
        this.areaGain = AudioUtils.clampGain(gain);
    }
    public void setPreparationDemand(boolean preparationDemand) {
        this.preparationDemand = preparationDemand;
    }


    public void setMaxDistance(float distance) {
        this.maxDistance = AudioPlaybackRange.normalizeConfiguredDistance(distance);
    }

    public float getMaxDistance() {
        return maxDistance;
    }

    public void setSpeakerPos(float[] pos) {
        this.speakerPos = AudioUtils.copyPos3(pos);
    }

    public void setListenerEar(@Nullable Vec3 ear) { listenerEar = ear; }

    /** 物理距离使用世界坐标的双精度差，浮点坐标仅用于原生设备和虚拟音源。 */
    double listenerDistance(float[] location) {
        return sourceCenter != null && listenerEar != null
                ? sourceCenter.distanceTo(listenerEar) : distance(speakerPos, location);
    }

    /** 实体音箱使用方块中心作为声源及射线终点，注册时初始化一次。 */
    public void setPhysicalSpeaker(BlockPos pos) {
        setSpeakerPos(AudioUtils.centerFor(pos));
        physicalSpeaker = pos.immutable();
        sourceCenter = physicalSpeaker.getCenter();
        acoustics = new WorldSpeakerAcoustics(pos);
    }

    /** 方块同步和远程订阅可能交错到达，旧快照不能把正在播的箱体转回去。 */
    public void setEmissionDirection(UUID id, long revision, int direction) {
        acceptEmissionDirection(id, revision, direction);
    }

    /** 同时验证端点身份、版本和朝向编码，供整份电平与延时快照共用。 */
    public boolean acceptEmissionDirection(UUID id, long revision, int direction) {
        if (id.equals(endpointId)) {
            if (revision < directionRevision) return false;
            if (revision == directionRevision && (direction == 0 && packedDirection != 0
                    || direction >>> 24 == 0 && packedDirection >>> 24 != 0)) return false;
        }
        endpointId = id;
        directionRevision = revision;
        if (packedDirection != direction) {
            packedDirection = direction;
            emissionPattern = SpeakerDirectivity.unpack(direction);
        }
        return true;
    }

    /** 低音炮在所有安装角度都使用全向辐射。 */
    public SpeakerDirectivity emissionPattern() {
        SpeakerDirectivity pattern = previewPattern;
        if (pattern == null) pattern = emissionPattern;
        return channelIndex == SpeakerBlockEntity.CH_LFE || pattern == null ? SpeakerDirectivity.OMNI : pattern;
    }

    /** 网罩正面，供只需一个世界方向的调用者使用。 */
    public Vec3 emissionAxis() {
        return emissionPattern().front();
    }

    /** 仅在客户端主线程为正在输出且在听音范围内的实体音箱查询世界。 */
    public boolean probeAcoustics(LevelReader level, Vec3 listener, float[] listenerPos, long now) {
        return canProbeAcoustics(listenerPos) && acoustics.probe(level, listener, now);
    }

    /** 排队验证本音箱的空气绕行路径。 */
    public boolean advanceDiffraction(LevelReader level, Vec3 listener, float[] position, long now) {
        return canProbeAcoustics(position) && acoustics.advanceDiffraction(level, listener, now);
    }

    public void setRoomBus(SpeakerReverbBus bus) {
        roomBus = bus;
    }

    /** 客户端刻一次发布共享槽和这个音箱的发送电平。 */
    public void setLearnedRoomSend(@Nullable LearnedRoomSend send) { learnedRoomSend = send; }

    /** 复用直达声探测供实验混响分组。 */
    public @Nullable SpeakerTransmission sampledRoomTransmission(Vec3 ear) {
        return acoustics == null ? null : acoustics.sampledTransmission(ear);
    }

    /** 低音炮保留独立的反射和绕射设置。 */
    public boolean canProbeLearnedRoom(float[] listenerPos) {
        return channelIndex != SpeakerBlockEntity.CH_LFE && isStarted() && canProbeAcoustics(listenerPos);
    }

    /** 注册本地共用的相邻影厅效果槽。 */
    public void setDoorwayBus(SpeakerReverbBus bus) { doorwayBus = bus; }

    /** 本箱最近一次验证成功的绕射路径。 */
    public @Nullable SpeakerDiffraction diffractionPath() {
        return acoustics == null ? null : acoustics.diffraction();
    }

    /** 在游戏刻之间过渡，开关门时逐步改变传入走廊的节目电平。 */
    public void updateDoorwaySend(float target) {
        doorwaySend += .35f * (target - doorwaySend);
        if (target == 0 && doorwaySend < .001f) doorwaySend = 0;
    }

    public boolean canProbeAcoustics(float[] listenerPos) {
        return acoustics != null && !closed && !paused && !worldOutputMuted && handlerStarted && isAudibleAt(listenerPos);
    }

    public float reflectionPriority(float[] listener) {
        return rangeAt(listener).gain() * rangeGain * areaGain * calibrationGain;
    }

    boolean isPhysicalSpeaker() {
        return physicalSpeaker != null;
    }

    /** 复用当前传播估计，使其它房间中听不到的音箱不占本地声床的音量。 */
    float bedAudibility(float[] listener, long now) {
        if (closed || paused) return 0;
        float weight = reflectionPriority(listener);
        if (weight <= 0 || acoustics == null || !BiliConfig.speakerOcclusionEnabled) return weight;
        var detour = acoustics.diffraction();
        return weight * Math.max(acoustics.current(now).gain(), detour == null ? 0 : detour.lowGain());
    }

    public List<SpeakerReflection> speakerReflections() {
        return reflections;
    }

    /** 只合并时间线与采样率一致的实体音箱。 */
    public OpenALSpatialAudio reflectionClock() {
        return reflectionClock;
    }

    public float reflectionSignal(SpeakerReflection path) {
        return signalLevel.weight(path.lowGain(), path.midGain(), path.highGain());
    }

    /** 返回上一轮确实出声的反射与绕射条数，供负载探测使用。 */
    public int playingPathCount() {
        var output = spatialAudio;
        return physicalSpeaker != null && !worldOutputMuted && !paused && output != null ? output.playingPathCount() : 0;
    }

    public boolean hasDiffractionPath() {
        return BiliConfig.speakerDiffractionEnabled && acoustics != null && acoustics.diffraction() != null;
    }

    public void setReflectionSends(List<SpeakerReflectionSend> sends) {
        reflectionSends = sends;
        reflections = sends.stream().map(SpeakerReflectionSend::path).toList();
    }

    public void setSpeakerReflections(List<SpeakerReflection> paths) {
        reflectionSends = List.of();
        reflections = paths;
    }

    public void setSampleRate(int sr) {
        if (!initialized && sr > 0 && sr != sampleRate) {
            resetBass();
            this.sampleRate = sr;
        }
    }

    public void setHandlerStarted(boolean v) {
        this.handlerStarted = v;
    }

    /** 中途绑定时结束旧输出，首块在实际送达时取得媒体编号。 */
    void joinRunningOutput() {
        if (initialized) hardStopOutput();
        handlerStarted = true;
        started = false;
    }

    /** 绑定与分帧可能分属不同线程，以真正收到的首块为准。设备重建后也从新的首块重新对齐。 */
    void alignFirstBlock(OpenALSpatialAudio output, int submittedSamples) {
        if (!initialized) {
            timelineBaselineSamples = Math.max(0, output.submittedMediaEnd() - submittedSamples);
            waitingForSharedClock = timelineBaselineSamples > 0;
        }
    }

    public void feedChannel(float[] monoPcm) {
        feedMono(monoPcm);
    }

    /** 在叠加对象之前分配声床。增减音箱时用约 5 ms 过渡，使相邻样本平滑衔接。 */
    float[] mixBed(float[][] channels, float gain) {
        float[] samples = SpeakerChannelMixer.baseMix(channels, channelIndex);
        if (samples == null || samples.length == 0) return samples;
        float start = Float.isNaN(previousBedGain) ? gain : previousBedGain;
        previousBedGain = gain;
        int ramp = start == gain ? 0 : Math.min(samples.length, Math.max(1, sampleRate / 200));
        for (int i = 0; i < ramp; i++) {
            samples[i] *= start + (gain - start) * ((i + 1f) / ramp);
        }
        if (gain != 1) {
            for (int i = ramp; i < samples.length; i++) samples[i] *= gain;
        }
        return samples;
    }

    private void resetBass() {
        bassFilter.reset();
        crossover = null;
        subBlend = 0;
        previousBassShare = 1;
    }

    void splitMain(float[] samples, float[] bass, boolean enabled, float share) {
        if (crossover == null) {
            if (!enabled) return;
            crossover = new SpeakerCrossover(sampleRate);
        }
        if (enabled) previousBassShare = share;
        crossover.split(samples, bass, enabled, previousBassShare);
        if (!crossover.active()) crossover = null;
    }

    /** 处理已叠加完毕的物理声道。独立的电影 LFE 和全频音箱均直接输出。 */
    void feedMixed(float[] samples, int logicalChannel, int sourceChannels) {
        feedMixed(samples, logicalChannel, sourceChannels, null, 0);
    }

    void feedMixed(float[] samples, int logicalChannel, int sourceChannels, float[] redirected, float subGain) {
        if (SpeakerChannelMixer.synthesizesBass(logicalChannel, sourceChannels)) {
            bassFilter.apply(samples, sampleRate);
            if (redirected != null || subBlend > 0) {
                float step = 1f / Math.max(1, sampleRate / 100);
                for (int i = 0; i < samples.length; i++) {
                    subBlend = redirected != null ? Math.min(1, subBlend + step) : Math.max(0, subBlend - step);
                    samples[i] *= 1 - subBlend;
                }
            }
        } else if (logicalChannel == SpeakerBlockEntity.CH_LFE) {
            bassFilter.reset();
        }
        if (redirected != null) SpeakerChannelMixer.mixInto(samples, redirected, subGain);
        SpeakerChannelMixer.limitOutput(samples);
        feedChannel(samples);
    }

    public void feedMono(float[] monoPcm) {
        if (closed || monoPcm == null || monoPcm.length == 0)
            return;

        if (!initialized) {
            OpenALSpatialAudio old = spatialAudio;
            if (old != null)
                old.cleanup();
            OpenALSpatialAudio next = new OpenALSpatialAudio();
            if (!next.init(1, 0, sampleRate)) { // 必须用正确采样率，否则播速偏差
                next.cleanup();
                spatialAudio = null;
                initialized = false;
                return;
            }
            spatialAudio = next;
            next.setPaused(paused);
            pendingFed = 0;
            totalSamplesFed = timelineBaselineSamples;
            started = false;
            initialized = true;
            if (timelineBaselineSamples > 0L) {
                next.flushQueuedAudio(timelineBaselineSamples);
            }
            PlaybackLatencyBench.markAudioOpenAlInitialized(this, kind(), sampleRate);
        }

        OpenALSpatialAudio sa = spatialAudio;
        if (sa == null)
            return;
        if (physicalSpeaker != null && BiliConfig.speakerOcclusionEnabled && BiliConfig.speakerReflectionsEnabled)
            signalLevel.observe(monoPcm, sampleRate);
        int numBlocks = monoPcm.length / SAMPLES_PER_BLOCK;
        if (numBlocks == 0)
            numBlocks = 1;
        float[][] w = new float[1][];
        for (int blk = 0; blk < numBlocks; blk++) {
            w[0] = monoPcm;
            sa.updateBedFrameBlock(w, blk * SAMPLES_PER_BLOCK);
        }
        pendingFed += numBlocks;
        totalSamplesFed += (long) monoPcm.length;
        PlaybackLatencyBench.markAudioFed(this, kind(), numBlocks, totalSamplesFed, pendingFed, sampleRate);
    }

    public void tick(float[] listenerPos) {
        tick(listenerPos, false);
    }

    public void tick(float[] listenerPos, boolean muted) {
        tick(listenerPos, muted, null, false);
    }

    void tick(float[] listenerPos, boolean muted, OpenALSpatialAudio sharedClock, boolean inputComplete) {
        worldOutputMuted = muted;
        sharedReflectionFrame = false;
        float[] position = speakerPos;
        if (closed || position == null || listenerPos == null)
            return;
        if (!initialized)
            return;
        OpenALSpatialAudio sa = spatialAudio;
        if (sa == null)
            return;
        reflectionClock = sharedClock != null && sharedClock.canMixSpeakerReflections(sampleRate) ? sharedClock : null;
        boolean share = false;
        double flightMeters = listenerDistance(listenerPos);
        float meters = (float) flightMeters;
        float geometricGain = muted ? 0.0F : rangeAt(meters).gain() * rangeGain;
        long now = System.nanoTime();
        float entryGain = presentationEnvelope.gain(geometricGain > 0.0F, now);
        float g = geometricGain * areaGain * entryGain * gameVol() * calibrationGain;
        if (acoustics != null && physicalSpeaker != null) {
            sa.setSpeakerFlight(geometricGain > 0 && areaGain > 0, SeatCalibration.flightMicrosFor(flightMeters),
                    calibrationDelayMicros, inputComplete);
            if (!BiliConfig.speakerOcclusionEnabled || geometricGain <= 0 || areaGain <= 0) acoustics.reset();
            boolean nearWallRange = BiliConfig.speakerOcclusionEnabled && g > 0
                    && meters < SpeakerReflection.MAX_DISTANCE;
            var pattern = emissionPattern();
            var detour = acoustics.diffraction();
            if (detour != null) detour = detour.emittedAlong(pattern);
            boolean reflect = nearWallRange && BiliConfig.speakerReflectionsEnabled;
            boolean fadingDetour = detour == null && BiliConfig.speakerOcclusionEnabled && BiliConfig.speakerDiffractionEnabled
                    && g > 0 && sa.hasPlayingDiffraction();
            share = reflect && reflectionClock != null && !reflectionSends.isEmpty();
            sa.setSpeakerPropagation(reflect || fadingDetour, reflect && !share ? reflections : List.of(), detour, g);
            SpeakerTransmission transmission = acoustics.current(now);
            float high = pattern.highGain(listenerPos[0] - sourceCenter.x, listenerPos[1] - sourceCenter.y,
                    listenerPos[2] - sourceCenter.z);
            if (high != 1) transmission = new SpeakerTransmission(transmission.gain(), transmission.highGain() * high);
            Vec3 arrival = sourceCenter;
            if (detour != null && !sa.hasPlayingDiffraction()) {
                // 辅助声源已满时，主声源仍能表达绕行后的响度、音色和主要来向。
                if (detour.lowGain() > transmission.gain()) arrival = detour.point();
                transmission = detour.combinedWith(transmission);
            }
            float roomCoupling = Math.max(transmission.gain(), detour == null ? 0 : detour.lowGain());
            sa.setSpeakerArrivalDirection(arrival, listenerPos);
            // 低音炮通过上面的几何反射和绕射保留房间感。再送入全频晚期混响会让孤立的低频延续数秒。
            boolean reverb = channelIndex != SpeakerBlockEntity.CH_LFE
                    && BiliConfig.speakerOcclusionEnabled && BiliConfig.speakerReverbEnabled;
            float distanceSend = AudioPlaybackRange.roomSendRatio(meters);
            var learned = reverb && BiliConfig.speakerLearnedReverbEnabled ? learnedRoomSend : null;
            sa.setSpeakerMix(g, transmission, reverb ? roomBus : null, roomCoupling * distanceSend,
                    reverb && BiliConfig.speakerDiffractionEnabled ? doorwayBus : null, doorwaySend * distanceSend,
                    learned == null ? null : learned.bus(), learned == null ? 0 : learned.gain());
            if (SpeakerRayDebug.isRecording()) SpeakerRayDebug.publishDiffraction(physicalSpeaker, detour);
        } else {
            sa.updatePositions(new float[][] { MONO_POS }, new float[0][0], listenerPos, forward(speakerPos, listenerPos));
            sa.setBedGain(0, g);
        }
        if (sa.isDeviceLost()) {
            sa.cleanup();
            spatialAudio = null;
            initialized = false;
            started = false;
            pendingFed = 0;
        } else if (handlerStarted) {
            if (waitingForSharedClock && sharedClock != null) {
                if (!sa.startSpeakerAt(sharedClock.speakerPlaybackSample())) return;
            } else {
                sa.pumpQueuedAudio();
            }
            waitingForSharedClock = false;
            if (!started) {
                started = true;
                PlaybackLatencyBench.markAudioStarted(this, kind(), pendingFed, totalSamplesFed, sampleRate);
            }
            sharedReflectionFrame = share && !paused;
            if (physicalSpeaker != null && reflectionClock == null && SpeakerRayDebug.isRecording()) {
                SpeakerRayDebug.publishReflections(physicalSpeaker, sa.playingReflections());
            }
        }
        if (PlaybackLatencyBench.enabled()) {
            PlaybackLatencyBench.markAudioConsumed(this, kind(), sa.getConsumedSamples(), sampleRate);
        }
    }

    /** 等同一节目的所有实体音箱就绪，再按它们各自的干声时钟汇合。 */
    void stageReflections(OpenALSpatialAudio clock) {
        var output = spatialAudio;
        if (sharedReflectionFrame && reflectionClock == clock && output != null)
            clock.stageSpeakerReflections(output, reflectionSends);
    }

    /** 等共享方向完成本帧混合后发布所有实际播放的传播路径。 */
    void publishReflectionDebug() {
        var output = spatialAudio;
        if (physicalSpeaker != null && output != null) {
            SpeakerRayDebug.publishReflections(physicalSpeaker, output.playingReflections());
            if (reflectionClock == null) SpeakerRayDebug.publishDirections(output, output.playingReflectionDirections());
        }
    }

    public void setPaused(boolean paused) {
        this.paused = paused;
        if (paused) signalLevel.reset();
        OpenALSpatialAudio sa = spatialAudio;
        if (sa != null) {
            sa.setPaused(paused);
        }
    }

    /** Whether the owner has enabled real-media output for this relay. */
    public boolean isStarted() {
        return started;
    }

    /** Whether this relay currently contributes a non-zero acoustic gain. */
    public boolean isAudibleAt(float[] listenerPos) {
        return rangeGain > 0.0F && areaGain > 0.001F && hasOutputIntent() && rangeAt(listenerPos).audible();
    }

    /** Preparation stays alive behind an acoustic wall while the listener remains in physical range. */
    public boolean hasGeometricDemand(float[] listenerPos) {
        return rangeGain > 0.0F && hasOutputIntent() && rangeAt(listenerPos).audible();
    }

    public boolean hasAnticipatedDemand(float[] listenerPos, float[] velocity) {
        float[] currentSpeakerPos = speakerPos;
        if (listenerPos == null || velocity == null || currentSpeakerPos == null || !hasOutputIntent()) {
            return false;
        }
        if (preparationDemand) {
            return true;
        }
        if (rangeGain <= 0.0F) {
            return false;
        }
        AudioPlaybackRange.Profile profile = AudioPlaybackRange.profile(maxDistance, userVolume, userVolume);
        return PlaybackApproachPredictor.willEnterSphere(listenerPos[0], listenerPos[1], listenerPos[2],
                velocity[0], velocity[1], velocity[2], currentSpeakerPos[0], currentSpeakerPos[1],
                currentSpeakerPos[2], profile.fadeEndDistance());
    }

    public long getPositionTicks() {
        long millis = getPositionMillis();
        return millis >= 0L ? millis * 20L / 1000L : -1L;
    }

    public long getPositionMillis() {
        if (!started) {
            return -1L;
        }
        OpenALSpatialAudio sa = spatialAudio;
        if (sa == null) {
            return -1L;
        }
        long consumed = sa.getConsumedSamples();
        PlaybackLatencyBench.markAudioConsumed(this, kind(), consumed, sampleRate);
        return Math.round(consumed * 1000.0D / Math.max(1, sampleRate));
    }

    /** 自然播完时可让墙面末拍响完，辅助音源不参与媒体进度计算。 */
    public boolean hasReflectionTail() {
        var output = spatialAudio;
        return !closed && output != null && output.hasPlayingReflection();
    }

    public long getOutputDelayMillis() {
        if (!started) {
            return 0L;
        }
        OpenALSpatialAudio sa = spatialAudio;
        long delaySamples = sa != null ? sa.getOutputDelaySamples() : 0L;
        return delaySamples > 0L ? Math.round(delaySamples * 1000.0D / Math.max(1, sampleRate)) : 0L;
    }

    public void flushQueuedAudio() {
        OpenALSpatialAudio sa = spatialAudio;
        long baseline = sa != null ? sa.getConsumedSamples() : totalSamplesFed;
        flushQueuedAudio(baseline);
    }

    /** Flushes stale buffers while preserving the shared handler media timeline. */
    public void catchUpStartedMedia(long targetMediaSamples) {
        OpenALSpatialAudio output = spatialAudio;
        if (handlerStarted && output != null) output.catchUpStartedMedia(targetMediaSamples);
    }

    public void flushQueuedAudio(long mediaPositionSamples) {
        signalLevel.reset();
        resetBass();
        previousBedGain = Float.NaN;
        waitingForSharedClock = false;
        long baseline = Math.max(0L, mediaPositionSamples);
        timelineBaselineSamples = Math.max(timelineBaselineSamples, baseline);
        OpenALSpatialAudio sa = spatialAudio;
        totalSamplesFed = sa != null
                ? Math.max(baseline, sa.flushQueuedAudio(baseline))
                : Math.max(totalSamplesFed, baseline);
        pendingFed = 0;
    }

    long timelineBaselineSamples() {
        return timelineBaselineSamples;
    }

    public void hardStopOutput() {
        reflectionClock = null;
        doorwaySend = 0;
        reflectionSends = List.of();
        signalLevel.reset();
        resetBass();
        previousBedGain = Float.NaN;
        waitingForSharedClock = false;
        reflections = List.of();
        if (acoustics != null) acoustics.reset();
        if (!closed) clearRayDebug();
        started = false;
        handlerStarted = false;
        pendingFed = 0;
        totalSamplesFed = 0L;
        presentationEnvelope.reset();
        timelineBaselineSamples = 0L;
        OpenALSpatialAudio sa = spatialAudio;
        if (sa != null) {
            sa.hardStopOutput();
            sa.cleanup();
            spatialAudio = null;
        }
        initialized = false;
    }

    private String kind() {
        return "speaker-relay-ch" + channelIndex;
    }

    private static float[] forward(float[] sp, float[] lp) {
        float dx = sp[0] - lp[0], dz = sp[2] - lp[2];
        float len = (float) Math.sqrt(dx * dx + dz * dz);
        return len < 0.001f ? new float[] { 0, 0, 1 } : new float[] { dx / len, 0, dz / len };
    }

    private static float distance(float[] a, float[] b) {
        float dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private AudioPlaybackRange.SphereResult rangeAt(float[] listenerPos) {
        float[] currentSpeakerPos = speakerPos;
        return rangeAt(listenerPos == null || currentSpeakerPos == null ? Float.POSITIVE_INFINITY
                : distance(listenerPos, currentSpeakerPos));
    }

    private AudioPlaybackRange.SphereResult rangeAt(float meters) {
        return AudioPlaybackRange.evaluateSphere(meters, maxDistance, userVolume, userVolume, false);
    }

    private static float gameVol() {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc == null || mc.options == null)
            return 1.0f;
        return mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MASTER)
                * mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.RECORDS);
    }

    private volatile boolean closed;
    private final AtomicBoolean cleanupStarted = new AtomicBoolean();

    /** 先停止接收音频并清除当前世界的射线，原生资源可以稍后释放。 */
    public synchronized void retire() {
        if (closed) return;
        closed = true;
        clearRayDebug();
    }

    private void clearRayDebug() {
        if (physicalSpeaker != null) {
            SpeakerRayDebug.publishDiffraction(physicalSpeaker, null);
            SpeakerRayDebug.publishReflections(physicalSpeaker, List.of());
        }
    }

    public void cleanup() {
        if (!cleanupStarted.compareAndSet(false, true)) {
            return;
        }
        retire();
        hardStopOutput();
        started = false;
        handlerStarted = false;
        pendingFed = 0;
        totalSamplesFed = 0L;
        initialized = false;
    }
}
