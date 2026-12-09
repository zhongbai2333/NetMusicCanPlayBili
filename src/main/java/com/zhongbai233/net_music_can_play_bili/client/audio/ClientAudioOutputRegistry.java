package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.media.audio.OpenALSpatialAudio;
import com.zhongbai233.net_music_can_play_bili.media.audio.ReflectionPerformanceMonitor;
import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.mojang.logging.LogUtils;
import com.zhongbai233.net_music_can_play_bili.media.audio.AudioUtils;
import com.zhongbai233.net_music_can_play_bili.media.audio.AudioPlaybackRange;
import com.zhongbai233.net_music_can_play_bili.media.audio.SeatCalibration;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackSourceId;
import com.zhongbai233.net_music_can_play_bili.bili.DolbyAudioHandler;
import com.zhongbai233.net_music_can_play_bili.bili.BiliConfig;
import com.zhongbai233.net_music_can_play_bili.bili.SpeakerAudioRelay;
import com.zhongbai233.net_music_can_play_bili.bili.StereoOpenALHandler;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackSessionId;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackApproachPredictor;
import com.zhongbai233.net_music_can_play_bili.util.concurrent.NetMusicThreadFactory;
import net.minecraft.core.BlockPos;
import com.zhongbai233.net_music_can_play_bili.media.audio.SpeakerReverbBus;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.UUID;

public class ClientAudioOutputRegistry {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_ACTIVE_TURNTABLES = 16;
    private static final int CLEANUP_WORKERS = 2;
    private static final ExecutorService CLEANUP_EXECUTOR = Executors.newFixedThreadPool(
            CLEANUP_WORKERS, NetMusicThreadFactory.daemon("AudioOutputCleanup"));
    private static final AtomicInteger ANONYMOUS_COUNTER = new AtomicInteger();
    private static final BoundedConcurrentStore<BlockPos, AudioEntry> OUTPUTS = new BoundedConcurrentStore<>(
            MAX_ACTIVE_TURNTABLES);
    private static final ConcurrentMap<UUID, BlockPos> MINECART_KEYS = new ConcurrentHashMap<>();

    /** 音响 relay 注册表：speakerPos → relay */
    private static final ConcurrentMap<BlockPos, SpeakerAudioRelay> RELAYS = new ConcurrentHashMap<>();
    private static final ListenerRoomAcoustics ROOM = new ListenerRoomAcoustics();
    private static final SpeakerReverbBus ROOM_BUS = new SpeakerReverbBus();
    private static final LearnedRoomReverb LEARNED_ROOM = new LearnedRoomReverb();
    private static final DoorwayRoomAcoustics DOORWAY = new DoorwayRoomAcoustics();
    private static final SpeakerReverbBus DOORWAY_BUS = new SpeakerReverbBus(1);
    private static ClientLevel monitoredLevel;
    private static final SpeakerReflectionScheduler REFLECTIONS = new SpeakerReflectionScheduler();
    private static Iterator<SpeakerAudioRelay> diffractionCursor = Collections.emptyIterator();
    private static volatile Iterator<SpeakerAudioRelay> acousticCursor = Collections.emptyIterator();
    /** relay → turntable 反向映射 */
    private static final ConcurrentMap<BlockPos, BlockPos> RELAY_TURNTABLE = new ConcurrentHashMap<>();
    /** 中控台的逻辑绑定所有权，独立于进入 hardRange 后才创建的短命 relay。 */
    private static final PersistentRouteOwners<BlockPos> CONSOLE_ROUTE_OWNERS = new PersistentRouteOwners<>();

    private static volatile float[] listenerPos;
    private static volatile boolean paused;

    public static void register(DolbyAudioHandler handler) {
        register(handler, null);
    }

    public static void register(DolbyAudioHandler handler, BlockPos pos) {
        register(handler, pos, 0f);
    }

    public static void register(DolbyAudioHandler handler, BlockPos pos, float startOffsetSeconds) {
        register(handler, pos, startOffsetSeconds, "");
    }

    public static void register(DolbyAudioHandler handler, BlockPos pos, float startOffsetSeconds, String sessionId) {
        register(handler, pos, startOffsetSeconds, sessionId, null);
    }

    public static void register(DolbyAudioHandler handler, BlockPos pos, float startOffsetSeconds, String sessionId,
            UUID ownerId) {
        registerOutput(handler, OutputKind.DOLBY, pos, startOffsetSeconds, sessionId, ownerId);
    }

    public static void unregister(DolbyAudioHandler handler) {
        if (handler == null) {
            return;
        }
        unregisterOutput(handler);
    }

    public static void registerStereo(StereoOpenALHandler handler) {
        registerStereo(handler, null);
    }

    public static void registerStereo(StereoOpenALHandler handler, BlockPos pos) {
        registerStereo(handler, pos, 0f);
    }

    public static void registerStereo(StereoOpenALHandler handler, BlockPos pos, float startOffsetSeconds) {
        registerStereo(handler, pos, startOffsetSeconds, "");
    }

    public static void registerStereo(StereoOpenALHandler handler, BlockPos pos, float startOffsetSeconds,
            String sessionId) {
        registerStereo(handler, pos, startOffsetSeconds, sessionId, null);
    }

    public static void registerStereo(StereoOpenALHandler handler, BlockPos pos, float startOffsetSeconds,
            String sessionId, UUID ownerId) {
        registerOutput(handler, OutputKind.STEREO, pos, startOffsetSeconds, sessionId, ownerId);
    }

    private static void registerOutput(AudioOutputHandle handler, OutputKind kind, BlockPos pos,
            float startOffsetSeconds, String sessionId, UUID ownerId) {
        if (handler == null) {
            return;
        }
        Optional<PlaybackSessionId> playbackSessionId = PlaybackSessionId.parse(sessionId);
        BlockPos key = keyFor(pos, ownerId, playbackSessionId);
        String normalizedSessionId = playbackSessionId.map(session -> session.value()).orElse("");
        if (!ClientAudioOutputPolicy.isCurrentSession(pos, normalizedSessionId)) {
            handler.hardStopOutput();
            handler.cleanup();
            return;
        }
        AudioEntry entry = new AudioEntry(key, centerFor(pos), handler, kind, System.currentTimeMillis(),
                startOffsetTicks(startOffsetSeconds), playbackSessionId, ownerId);
        handler.setConsoleRouteSuppressed(isMainRouteSuppressed(pos));
        handler.setPaused(paused);
        handler.setUserVolume(ownerId != null ? ClientAudioOwnerVolumes.getOrDefault(ownerId, 1.0F)
                : ClientAudioOutputPolicy.volume(pos));
        cleanupAfterPut(OUTPUTS.put(key, entry, entry.createdAtMillis()));
        // 自动连接已注册的音响 relay
        connectPendingRelays(key, handler);
    }

    /** handler 创建时自动连接已注册的音响 relay */
    private static void connectPendingRelays(BlockPos handlerKey, AudioOutputHandle handler) {
        for (var entry : RELAYS.entrySet()) {
            BlockPos speakerPos = entry.getKey();
            BlockPos linkedTurntable = RELAY_TURNTABLE.get(speakerPos);
            if (linkedTurntable != null && linkedTurntable.equals(handlerKey)) {
                handler.addRelay(entry.getValue());
            }
        }
        handler.setConsoleRouteSuppressed(isMainRouteSuppressed(handlerKey));
    }

    public static void unregisterStereo(StereoOpenALHandler handler) {
        if (handler == null) {
            return;
        }
        unregisterOutput(handler);
    }

    private static void unregisterOutput(AudioOutputHandle handler) {
        for (AudioEntry removed : OUTPUTS.removeIf(entry -> entry.output() == handler)) {
            releaseMinecartKeyIfUnused(removed.pos());
        }
    }

    /** 客户端已提交方块或区块变更，撤销附近音箱的镜面几何缓存。 */
    public static void invalidateReflectionGeometry(ClientLevel level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (RELAYS.isEmpty()) return;
        var client = Minecraft.getInstance();
        Runnable invalidate = () -> {
            REFLECTIONS.invalidate(level, minX, minY, minZ, maxX, maxY, maxZ);
            DOORWAY.invalidate(level, minX, minY, minZ, maxX, maxY, maxZ);
            if (level == monitoredLevel) LEARNED_ROOM.invalidate(minX, minY, minZ, maxX, maxY, maxZ);
        };
        if (client.isSameThread()) invalidate.run();
        else client.execute(invalidate);
    }

    public static void updateListenerPosition(float[] listenerPos) {
        if (listenerPos != null) {
            ClientAudioOutputRegistry.listenerPos = AudioUtils.copyPos3(listenerPos);
        }
    }

    /** 每个客户端 tick 轮询至多四只可听音箱，查询的射线与媒体对象数量无关。 */
    public static void tickSpeakerAcoustics(ClientLevel level, Vec3 listener, long now) {
        float[] currentListener = listenerPos;
        if (level == null || currentListener == null || !BiliConfig.speakerOcclusionEnabled || RELAYS.isEmpty()) {
            if (monitoredLevel != null) {
                ReflectionPerformanceMonitor.CLIENT.interrupt();
                monitoredLevel = null;
            }
            REFLECTIONS.clear();
            clearRooms();
            return;
        }
        if (monitoredLevel != level) {
            clearRooms();
            ReflectionPerformanceMonitor.CLIENT.reset();
            monitoredLevel = level;
        }
        long workStart = System.nanoTime();
        boolean reverb = BiliConfig.speakerReverbEnabled && RELAYS.values().stream().anyMatch(r -> r.isStarted() && r.canProbeAcoustics(currentListener));
        if (reverb) {
            ROOM_BUS.update(ROOM.tick(level, listener, now));
        } else {
            clearRooms();
        }
        if (BiliConfig.speakerReflectionsEnabled) REFLECTIONS.tick(level, listener, currentListener, now, RELAYS);
        else REFLECTIONS.clear();
        Iterator<SpeakerAudioRelay> cursor = acousticCursor;
        if (!cursor.hasNext()) {
            cursor = RELAYS.values().iterator();
            acousticCursor = cursor;
        }
        int sampled = 0;
        for (int seen = 0; seen < 64 && sampled < 4 && cursor.hasNext(); seen++) {
            if (cursor.next().probeAcoustics(level, listener, currentListener, now)) sampled++;
        }
        if (BiliConfig.speakerDiffractionEnabled) {
            if (!diffractionCursor.hasNext()) diffractionCursor = RELAYS.values().iterator();
            int advanced = 0;
            for (int seen = 0; seen < 64 && advanced < 3 && diffractionCursor.hasNext(); seen++) {
                if (diffractionCursor.next().advanceDiffraction(level, listener, currentListener, now)) advanced++;
            }
        }
        if (reverb) {
            DOORWAY.begin(level);
            for (var relay : RELAYS.values()) {
                var path = relay.diffractionPath();
                if (path != null && relay.canProbeAcoustics(currentListener))
                    DOORWAY.offer(path, relay.reflectionPriority(currentListener), listener, now);
            }
            DOORWAY_BUS.update(DOORWAY.tick(listener, now));
            for (var relay : RELAYS.values()) relay.updateDoorwaySend(DOORWAY.sendFor(relay.diffractionPath()));
            if (BiliConfig.speakerLearnedReverbEnabled)
                LEARNED_ROOM.tick(level, listener, currentListener, now, RELAYS, DOORWAY.validatedOpening());
            else LEARNED_ROOM.clear();
        }
        int demand = REFLECTIONS.demand, audible = REFLECTIONS.playing;
        if (!BiliConfig.speakerReflectionsEnabled && BiliConfig.speakerDiffractionEnabled) {
            for (var relay : RELAYS.values()) {
                if (relay.hasDiffractionPath() && relay.canProbeAcoustics(currentListener)) demand++;
                audible += relay.playingPathCount();
            }
        }
        if (ReflectionPerformanceMonitor.CLIENT.tick(now, System.nanoTime() - workStart, demand, audible,
                BiliConfig.speakerReflectionBudget)) OpenALSpatialAudio.applyReflectionBudget();
    }

    private static void clearRooms() {
        ROOM.clear();
        DOORWAY.clear();
        LEARNED_ROOM.clear();
        ROOM_BUS.update(SpeakerRoomResponse.OPEN);
        DOORWAY_BUS.update(SpeakerRoomResponse.OPEN);
    }

    /** 试听时查看当前设备上已绑定的音箱和卷积槽数。 */
    public static int learnedRoomSpeakers() { return LEARNED_ROOM.activeSpeakers(); }

    public static int learnedRoomGroups() { return LEARNED_ROOM.activeGroups(); }

    /** 调试面板使用当次客户端刻冻结的快照。 */
    public static LearnedRoomHudSnapshot learnedRoomHud() { return LEARNED_ROOM.hud(); }

    public static void setLearnedRoomHudEnabled(boolean enabled) { LEARNED_ROOM.setHudEnabled(enabled); }

    public static boolean learnedRoomHudEnabled() { return LEARNED_ROOM.hudEnabled(); }

    static Vec3 listenerPan(Vec3 direction, Vec3 right, Vec3 up, Vec3 forward) {
        return new Vec3(direction.dot(right), direction.dot(up), direction.dot(forward)).scale(.92);
    }

    /** 每帧将门洞的世界来向投到摄像机的听者坐标。 */
    public static void orientDoorway(Camera camera) {
        Vec3 direction = DOORWAY.direction();
        if (direction.lengthSqr() < .0001) return;
        Vec3 front = new Vec3(camera.forwardVector()), up = new Vec3(camera.upVector());
        DOORWAY_BUS.setPan(listenerPan(direction, front.cross(up), up, front));
    }

    /** 仅在当前世界监测实体音箱，并忽略暂停及后台限帧。 */
    public static void recordAcousticFrame(Minecraft client, long now) {
        if (monitoredLevel != null) ReflectionPerformanceMonitor.CLIENT.frame(now, !paused && client.isWindowActive()
                ? client.getFramerateLimitTracker().getFramerateLimit() : 0);
    }

    /** 保留摄像机耳位的双精度坐标，远离世界原点时仍能按采样对齐。 */
    public static void updateFromEar(Vec3 ear) {
        updatePositions(new float[]{(float) ear.x, (float) ear.y, (float) ear.z}, ear);
    }

    public static void updatePositions(float[] listenerPos) {
        updatePositions(listenerPos, null);
    }

    private static void updatePositions(float[] listenerPos, Vec3 ear) {
        if (listenerPos == null) {
            return;
        }

        float[] currentListenerPos = AudioUtils.copyPos3(listenerPos);
        ClientAudioOutputRegistry.listenerPos = currentListenerPos;
        long nowNanos = System.nanoTime();
        RELAYS.forEach((outputKey, relay) -> {
            relay.setListenerEar(ear);
            relay.setAreaGain(ClientAreaAudioZoneRegistry.gain(outputKey, nowNanos));
        });
        for (AudioEntry entry : OUTPUTS.values()) {
            if (discardIfStaleOutput(entry)) {
                continue;
            }
            if (entry.ownerId() == null) {
                entry.output().setUserVolume(ClientAudioOutputPolicy.volume(entry.pos())
                        * areaGainForMainOutput(entry.pos(), nowNanos));
            }
            if (isRealWorldKey(entry.pos())
                    && com.zhongbai233.net_music_can_play_bili.client.HeadphoneClientState
                            .linkedTurntableOutOfRange(entry.pos())) {
                if (OUTPUTS.remove(entry.pos(), entry)) {
                    hardStopAndCleanup(entry);
                }
                continue;
            }
            if (isRealWorldKey(entry.pos())
                    && com.zhongbai233.net_music_can_play_bili.client.HeadphoneClientState
                            .suppressesTurntable(entry.pos())) {
                // Long.MIN_VALUE previously only stopped the Dolby tick; audio already queued
                // in
                // OpenAL could still be heard. Mute the main output explicitly while continuing
                // to consume the queue so playback does not burst when the headphone route
                // ends.
                entry.output().setUserVolume(0.0F);
                entry.output().tick(entry.machinePos(), currentListenerPos, Long.MAX_VALUE, false, true);
                continue;
            }
            float[] pos = resolveMachinePos(entry);
            if (isRealWorldKey(entry.pos())
                    && com.zhongbai233.net_music_can_play_bili.client.HeadphoneClientState
                            .handlesTurntable(entry.pos())) {
                pos = currentListenerPos;
            }
                boolean followLocalPlayerFront = followsLocalPlayerFront(entry);
                entry.output().tick(pos, currentListenerPos, targetRelativeTicks(entry), followLocalPlayerFront,
                    AudioRelayRoutingPolicy.muteWorldRelays(
                        isRealWorldKey(entry.pos()) && com.zhongbai233.net_music_can_play_bili.client
                            .HeadphoneClientState.handlesTurntable(entry.pos()),
                        false,
                        followLocalPlayerFront));
        }
        ReflectionPerformanceMonitor.CLIENT.finishAudioUpdate();
    }

    /** Applies Minecraft's pause transition to OpenAL sources not owned by SoundEngine. */
    public static void setPaused(boolean paused) {
        if (paused) ReflectionPerformanceMonitor.CLIENT.interrupt();
        ClientAudioOutputRegistry.paused = paused;
        for (AudioEntry entry : OUTPUTS.values()) {
            entry.output().setPaused(paused);
        }
        for (SpeakerAudioRelay relay : RELAYS.values()) {
            relay.setPaused(paused);
        }
    }

    private static boolean followsLocalPlayerFront(AudioEntry entry) {
        if (entry != null && isRealWorldKey(entry.pos())
                && com.zhongbai233.net_music_can_play_bili.client.HeadphoneClientState.handlesTurntable(entry.pos())) {
            return true;
        }
        if (entry == null || entry.ownerId() == null) {
            return false;
        }
        if (com.zhongbai233.net_music_can_play_bili.client.sync.ClientMediaPlayback
                .sourcePosition(entry.ownerId()) != null) {
            return com.zhongbai233.net_music_can_play_bili.client.sync.ClientMediaPlayback
                    .followsLocalPlayerFront(entry.ownerId());
        }
        var mc = net.minecraft.client.Minecraft.getInstance();
        return mc != null && mc.player != null && entry.ownerId().equals(mc.player.getUUID());
    }

    private static long targetRelativeTicks(AudioEntry entry) {
        return entry != null
                ? ClientAudioOutputPolicy.targetRelativeTicks(entry.pos(), entry.sessionId(), entry.startOffsetTicks())
                : Long.MAX_VALUE;
    }

    /**
     * 新 session 的网络播放已开始但新音频流尚未完成解码时，旧 handler 仍可能存在几百毫秒。
     * 不应把新唱片机时间轴传给旧 PCM 队列，否则会触发数百万 sample 的错误追赶并输出白噪音。
     */
    private static boolean discardIfStaleOutput(AudioEntry entry) {
        if (entry == null || !isRealWorldKey(entry.pos()) || entry.sessionId().isBlank()) {
            return false;
        }
        if (ClientAudioOutputPolicy.isCurrentSession(entry.pos(), entry.sessionId())) {
            return false;
        }
        if (OUTPUTS.remove(entry.pos(), entry)) {
            LOGGER.debug("丢弃等待新音频流期间的旧输出: pos={} oldSession={}", entry.pos(), entry.sessionId());
            hardStopAndCleanup(entry);
        }
        return true;
    }

    private static long startOffsetTicks(float startOffsetSeconds) {
        return Math.max(0L, Math.round(Math.max(0f, startOffsetSeconds) * 20.0D));
    }

    private static float[] resolveMachinePos(BlockPos handlerKey, float[] originalPos, UUID ownerId) {
        if (ownerId != null) {
            var mp4Pos = com.zhongbai233.net_music_can_play_bili.client.sync.ClientMediaPlayback
                    .sourcePosition(ownerId);
            if (mp4Pos != null) {
                return new float[] { (float) mp4Pos.x, (float) mp4Pos.y, (float) mp4Pos.z };
            }
            var mc = net.minecraft.client.Minecraft.getInstance();
            if (mc != null && mc.level != null) {
                var owner = mc.level.getPlayerByUUID(ownerId);
                if (owner != null) {
                    return new float[] { (float) owner.getX(), (float) (owner.getY() + 1.2D), (float) owner.getZ() };
                }
            }
        }
        return originalPos;
    }

    private static float[] resolveMachinePos(AudioEntry entry) {
        var movingPos = ClientMinecartAudioAnchors.position(entry.sessionId());
        if (movingPos != null) {
            return new float[] { (float) movingPos.x, (float) movingPos.y, (float) movingPos.z };
        }
        return resolveMachinePos(entry.pos(), entry.machinePos(), entry.ownerId());
    }

    /** 清除指向此音响的所有音频位置重定向 */
    public static void clearMachineOverrideForSpeaker(BlockPos speakerPos) {
        if (speakerPos == null)
            return;
        BlockPos turntablePos = RELAY_TURNTABLE.remove(speakerPos);
        SpeakerAudioRelay relay = RELAYS.remove(speakerPos);
        if (relay != null) {
            for (AudioEntry entry : OUTPUTS.values()) {
                entry.output().removeRelay(relay);
            }
            relay.cleanup();
        }
        refreshMainRouteSuppression(turntablePos);
    }

    /** 中控台虚拟音源复用主 PCM，位置由元素局部坐标驱动。 */
    public static void registerConsoleRelay(BlockPos consoleElementKey, BlockPos turntablePos, float[] worldPos,
            int channelIndex, float volume, boolean autoMixJoc, float maxDistance) {
        if (consoleElementKey == null || turntablePos == null || worldPos == null) {
            return;
        }
        BlockPos previousSource = RELAY_TURNTABLE.get(consoleElementKey);
        if (previousSource != null && !previousSource.equals(turntablePos)) {
            clearMachineOverrideForSpeaker(consoleElementKey);
        }
        AudioEntry output = OUTPUTS.get(keyFor(turntablePos));
        if (output != null) {
            output.output().setConsoleRouteSuppressed(true);
        }
        SpeakerAudioRelay relay = RELAYS.get(consoleElementKey);
        if (relay == null) {
            relay = new SpeakerAudioRelay();
            relay.setChannelIndex(channelIndex);
            relay.setAutoMixJoc(autoMixJoc);
            relay.setUserVolume(volume);
            relay.setMaxDistance(maxDistance);
            relay.setSpeakerPos(worldPos);
            attachRelay(consoleElementKey, turntablePos, relay);
        } else {
            relay.setChannelIndex(channelIndex);
            relay.setAutoMixJoc(autoMixJoc);
            relay.setUserVolume(volume);
            relay.setMaxDistance(maxDistance);
            relay.setSpeakerPos(worldPos);
        }
    }

    public static void unregisterConsoleRelay(BlockPos consoleElementKey) {
        BlockPos turntablePos = RELAY_TURNTABLE.get(consoleElementKey);
        clearMachineOverrideForSpeaker(consoleElementKey);
        refreshMainRouteSuppression(turntablePos);
    }

    /**
     * 记录中控台对唱片机的持久逻辑接管。离开中控台 hardRange 只销毁 relay，
     * 不能解除这个接管，否则唱片机主输出会在边界外突然恢复。
     */
    public static void bindConsoleRoute(BlockPos consolePos, BlockPos turntablePos) {
        if (consolePos == null || turntablePos == null) {
            return;
        }
        PersistentRouteOwners.Change<BlockPos> change = CONSOLE_ROUTE_OWNERS.bind(
                consolePos.immutable(), turntablePos.immutable());
        if (change.previousSource() != null && !change.previousSource().equals(change.currentSource())) {
            refreshMainRouteSuppression(change.previousSource());
        }
        refreshMainRouteSuppression(change.currentSource());
    }

    /** 只有明确解绑或实际拆除中控台时才调用。 */
    public static void unbindConsoleRoute(BlockPos consolePos) {
        if (consolePos == null) {
            return;
        }
        refreshMainRouteSuppression(CONSOLE_ROUTE_OWNERS.unbind(consolePos.immutable()));
    }

    /** 注册音响 relay 并关联到对应的唱片机 handler */
    public static void registerRelay(BlockPos speakerPos, BlockPos turntablePos, SpeakerAudioRelay relay) {
        if (speakerPos == null || turntablePos == null || relay == null)
            return;
        relay.setPhysicalSpeaker(speakerPos);
        relay.setRoomBus(ROOM_BUS);
        relay.setDoorwayBus(DOORWAY_BUS);
        attachRelay(speakerPos, turntablePos, relay);
    }

    /** 在已设置好位置的输出和唱片机之间建立路由。 */
    private static void attachRelay(BlockPos speakerPos, BlockPos turntablePos, SpeakerAudioRelay relay) {
        relay.setPaused(paused);
        SpeakerAudioRelay old = RELAYS.put(speakerPos, relay);
        RELAY_TURNTABLE.put(speakerPos, turntablePos);
        if (old != null) {
            for (AudioEntry entry : OUTPUTS.values()) {
                entry.output().removeRelay(old);
            }
            old.cleanup();
        }
        BlockPos key = keyFor(turntablePos);
        AudioEntry output = OUTPUTS.get(key);
        if (output != null) {
            output.output().addRelay(relay);
        }
        refreshMainRouteSuppression(turntablePos);
    }

    private static BlockPos previewSource;
    private static Map<BlockPos, SeatCalibration.Output> previewOutputs = Map.of();
    private static boolean previewAdjusted, previewTiming;

    /** A/B 仅接管本客户端指定影厅的输出，离开试听页恢复各端点最新收到的设置。 */
    public static void previewSeatCalibration(BlockPos source, Map<BlockPos, SeatCalibration.Output> outputs, boolean adjusted, boolean alignTime) {
        clearSeatPreview();
        previewSource = source;
        previewAdjusted = adjusted;
        previewTiming = alignTime;
        previewOutputs = Map.copyOf(outputs);
        previewOutputs.forEach((pos, output) -> {
            var relay = RELAYS.get(pos);
            if (relay != null && source.equals(RELAY_TURNTABLE.get(pos))) applyPreview(relay, output);
        });
    }

    private static void applyPreview(SpeakerAudioRelay relay, @javax.annotation.Nullable SeatCalibration.Output output) {
        if (output == null) relay.previewCalibration(null);
        else relay.previewCalibration(previewAdjusted ? output.proposedDb() : 0f,
                previewAdjusted ? output.proposedDirection() : 0,
                !previewAdjusted ? 0 : previewTiming ? output.proposedDelayMicros() : output.savedDelayMicros());
    }

    public static void clearSeatPreview() {
        previewOutputs.keySet().forEach(pos -> {
            var relay = RELAYS.get(pos);
            if (relay != null) relay.previewCalibration(null);
        });
        previewSource = null;
        previewOutputs = Map.of();
    }

    /** 方块同步和远程端点快照共用同一输出，调节音量时保留正在播放的队列。 */
    public static void configurePhysicalSpeaker(BlockPos pos, BlockPos source, int channel, float volume,
            boolean joc, float distance, float db, int seatDelayMicros, int emissionDirection, UUID endpointId, long revision) {
        if (!source.equals(RELAY_TURNTABLE.get(pos)) || !RELAYS.containsKey(pos)) {
            clearMachineOverrideForSpeaker(pos);
            registerRelay(pos, source, new SpeakerAudioRelay());
        }
        var relay = RELAYS.get(pos);
        if (relay != null && relay.acceptEmissionDirection(endpointId, revision, emissionDirection)) {
            updateRelayConfig(pos, channel, volume, joc, distance);
            relay.setSeatDelay(seatDelayMicros);
            relay.setCalibrationDb(db);
            applyPreview(relay, source.equals(previewSource) ? previewOutputs.get(pos) : null);
        }
    }

    /** 更新音响 relay 的声道和音量 */
    public static void updateRelayConfig(BlockPos speakerPos, int channelIndex, float volume, boolean autoMixJoc) {
        updateRelayConfig(speakerPos, channelIndex, volume, autoMixJoc, AudioUtils.MAX_AUDIBLE_DISTANCE);
    }

    /** 统计本客户端已知的同音源实体音响。当前正在编辑的音响由界面计数。 */
    public static int[] speakerChannelCounts(BlockPos source, BlockPos editing) {
        int[] counts = new int[SpeakerBlockEntity.CH_COUNT];
        if (source != null) {
            RELAY_TURNTABLE.forEach((pos, linked) -> {
                if (!pos.equals(editing) && isRealWorldKey(pos) && source.equals(linked)) {
                    SpeakerAudioRelay relay = RELAYS.get(pos);
                    int channel = relay == null ? -1 : relay.getChannelIndex();
                    if (channel >= 0 && channel < counts.length) counts[channel]++;
                }
            });
        }
        return counts;
    }

    public static boolean hasRelayAt(BlockPos speakerPos) {
        return speakerPos != null && RELAYS.containsKey(speakerPos);
    }

    public static void updateRelayConfig(BlockPos speakerPos, int channelIndex, float volume, boolean autoMixJoc,
            float maxDistance) {
        if (speakerPos == null)
            return;
        SpeakerAudioRelay relay = RELAYS.get(speakerPos);
        if (relay != null) {
            relay.setChannelIndex(channelIndex);
            relay.setAutoMixJoc(autoMixJoc);
            relay.setUserVolume(volume);
            relay.setMaxDistance(maxDistance);
            refreshMainRouteSuppression(RELAY_TURNTABLE.get(speakerPos));
        }
    }

    private static boolean isMainRouteSuppressed(BlockPos turntablePos) {
        if (turntablePos == null) {
            return false;
        }
        BlockPos source = turntablePos.immutable();
        if (CONSOLE_ROUTE_OWNERS.hasOwners(source)) {
            return true;
        }
        for (var entry : RELAY_TURNTABLE.entrySet()) {
            if (!source.equals(entry.getValue())) {
                continue;
            }
            SpeakerAudioRelay relay = RELAYS.get(entry.getKey());
            if (relay != null && relay.takesOverMainOutput()) {
                return true;
            }
        }
        return false;
    }

    private static void refreshMainRouteSuppression(BlockPos turntablePos) {
        if (turntablePos == null) {
            return;
        }
        AudioEntry output = OUTPUTS.get(keyFor(turntablePos));
        if (output != null) {
            output.output().setConsoleRouteSuppressed(isMainRouteSuppressed(turntablePos));
        }
    }

    public static void updateRelayRangeGain(BlockPos speakerPos, float rangeGain) {
        if (speakerPos == null) {
            return;
        }
        SpeakerAudioRelay relay = RELAYS.get(speakerPos);
        if (relay != null) {
            relay.setRangeGain(rangeGain);
        }
    }
    /** Enables decode preparation for a muted relay without making it audible. */
    public static void updateRelayPreparationDemand(BlockPos speakerPos, boolean preparationDemand) {
        if (speakerPos == null) {
            return;
        }
        SpeakerAudioRelay relay = RELAYS.get(speakerPos);
        if (relay != null) {
            relay.setPreparationDemand(preparationDemand);
        }
    }

    /**
     * Gain used by Minecraft SoundEngine carrier sounds. It follows the loudest real public
     * output so a source spanning multiple AreaControl rooms stays audible in each local room.
     */
    public static float areaGainForSource(BlockPos sourcePos, long nowNanos) {
        if (sourcePos == null || com.zhongbai233.net_music_can_play_bili.client.HeadphoneClientState
                .handlesTurntable(sourcePos)) {
            return 1.0F;
        }
        float best = isMainRouteSuppressed(sourcePos) ? 0.0F
                : ClientAreaAudioZoneRegistry.gain(sourcePos, nowNanos);
        for (var entry : RELAY_TURNTABLE.entrySet()) {
            if (sourcePos.equals(entry.getValue())) {
                best = Math.max(best, ClientAreaAudioZoneRegistry.gain(entry.getKey(), nowNanos));
            }
        }
        return best;
    }

    private static float areaGainForMainOutput(BlockPos sourcePos, long nowNanos) {
        if (sourcePos != null && com.zhongbai233.net_music_can_play_bili.client.HeadphoneClientState
                .handlesTurntable(sourcePos)) {
            return 1.0F;
        }
        return sourcePos != null && isRealWorldKey(sourcePos)
                ? ClientAreaAudioZoneRegistry.gain(sourcePos, nowNanos) : 1.0F;
    }


    /** 将音响配置（声道掩码/音量/JOC 静态化）应用到对应唱片机的 handler */
    public static void applySpeakerConfig(BlockPos turntablePos, int channelMask, float volume, boolean autoMixJoc) {
        if (turntablePos == null)
            return;
        BlockPos key = keyFor(turntablePos);
        AudioEntry entry = OUTPUTS.get(key);
        if (entry != null) {
            entry.output().setUserVolume(volume);
            if (entry.output() instanceof DolbyAudioHandler dolby) {
                dolby.setChannelMask(channelMask);
                dolby.setForceStaticJoc(autoMixJoc);
            }
        }
    }

    public static float[] getListenerPos() {
        return AudioUtils.copyPos3(listenerPos);
    }

    /** Actual audible demand; metadata delivery and decode prewarming are deliberately excluded. */
    public static boolean hasAudioDemand(BlockPos sourcePos, PlaybackSourceId sourceId, String sessionId) {
        return audioDemandDebug(sourcePos, sourceId, sessionId).demand();
    }

    /** Actual range/route demand without AreaControl, used only to keep entry fades continuous. */
    public static boolean hasGeometricAudioDemand(BlockPos sourcePos, PlaybackSourceId sourceId, String sessionId) {
        AudioDemandDebug actual = audioDemandDebug(sourcePos, sourceId, sessionId);
        if (!actual.audioEnabled() || !actual.listenerPresent() || sourcePos == null) {
            return false;
        }
        if (actual.headphone()
                || sourceId != null && !ClientAudioEndpointIndex.geometricDemands(sourceId).isEmpty()) {
            return true;
        }
        float[] listener = currentListenerPosition();
        if (listener == null) {
            return false;
        }
        if (!actual.mainSuppressed() && actual.sourceVolume() > 0.0F) {
            float[] sourcePosition = AudioUtils.centerFor(sourcePos);
            var movingPosition = ClientMinecartAudioAnchors.position(sessionId);
            if (movingPosition != null) {
                sourcePosition = new float[] { (float) movingPosition.x, (float) movingPosition.y,
                        (float) movingPosition.z };
            }
            if (AudioPlaybackRange.evaluateSphere(AudioUtils.distance(listener, sourcePosition),
                    AudioPlaybackRange.DEFAULT_DISTANCE, actual.sourceVolume(), false).audible()) {
                return true;
            }
        }
        for (var entry : RELAY_TURNTABLE.entrySet()) {
            if (sourcePos.equals(entry.getValue())) {
                SpeakerAudioRelay relay = RELAYS.get(entry.getKey());
                if (relay != null && relay.hasGeometricDemand(listener)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Decode preparation may lead audibility by a bounded movement projection. It never changes
     * output gain; the spatial outputs remain silent until the real range test succeeds.
     */
    public static boolean hasPreparationDemand(BlockPos sourcePos, PlaybackSourceId sourceId, String sessionId) {
        AudioDemandDebug actual = audioDemandDebug(sourcePos, sourceId, sessionId);
        if (actual.demand() || sourcePos == null || !actual.audioEnabled() || !actual.listenerPresent()) {
            return actual.demand();
        }
        var minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft.player == null) {
            return false;
        }
        var movement = minecraft.player.getDeltaMovement();
        float[] velocity = { (float) movement.x, (float) movement.y, (float) movement.z };
        float[] listener = currentListenerPosition();
        if (listener == null) {
            return false;
        }
        if (sourceId != null && !ClientAudioEndpointIndex.geometricDemands(sourceId).isEmpty()) {
            return true;
        }
        if (!actual.mainSuppressed() && actual.sourceVolume() > 0.0F) {
            float[] sourcePosition = AudioUtils.centerFor(sourcePos);
            var movingPosition = ClientMinecartAudioAnchors.position(sessionId);
            if (movingPosition != null) {
                sourcePosition = new float[] { (float) movingPosition.x, (float) movingPosition.y,
                        (float) movingPosition.z };
            }
            if (AudioPlaybackRange.evaluateSphere(AudioUtils.distance(listener, sourcePosition),
                    AudioPlaybackRange.DEFAULT_DISTANCE, actual.sourceVolume(), false).audible()) {
                return true;
            }
        }
        for (var entry : RELAY_TURNTABLE.entrySet()) {
            if (sourcePos.equals(entry.getValue())) {
                SpeakerAudioRelay relay = RELAYS.get(entry.getKey());
                if (relay != null && relay.hasGeometricDemand(listener)) {
                    return true;
                }
            }
        }
        if (sourceId != null && !ClientAudioEndpointIndex.anticipatedDemands(sourceId).isEmpty()) {
            return true;
        }
        if (!actual.mainSuppressed() && actual.sourceVolume() > 0.0F) {
            float[] sourcePosition = AudioUtils.centerFor(sourcePos);
            var movingPosition = ClientMinecartAudioAnchors.position(sessionId);
            if (movingPosition != null) {
                sourcePosition = new float[] { (float) movingPosition.x, (float) movingPosition.y,
                        (float) movingPosition.z };
            }
            AudioPlaybackRange.Profile profile = AudioPlaybackRange.profile(AudioPlaybackRange.DEFAULT_DISTANCE,
                    actual.sourceVolume(), actual.sourceVolume());
            if (PlaybackApproachPredictor.willEnterSphere(listener[0], listener[1], listener[2],
                    velocity[0], velocity[1], velocity[2], sourcePosition[0], sourcePosition[1], sourcePosition[2],
                    profile.fadeEndDistance())) {
                return true;
            }
        }
        for (var entry : RELAY_TURNTABLE.entrySet()) {
            if (!sourcePos.equals(entry.getValue())) {
                continue;
            }
            SpeakerAudioRelay relay = RELAYS.get(entry.getKey());
            if (relay != null && relay.hasAnticipatedDemand(listener, velocity)) {
                return true;
            }
        }
        return false;
    }

    public static AudioDemandDebug audioDemandDebug(BlockPos sourcePos, PlaybackSourceId sourceId, String sessionId) {
        boolean audioEnabled = gameAudioEnabled();
        float[] listener = currentListenerPosition();
        float sourceVolume = sourcePos != null ? ClientAudioOutputPolicy.volume(sourcePos) : 0.0F;
        boolean headphone = sourcePos != null && sourceVolume > 0.0F
                && com.zhongbai233.net_music_can_play_bili.client.HeadphoneClientState
                        .handlesTurntable(sourcePos);
        int indexedDemands = sourceId != null ? ClientAudioEndpointIndex.audibleDemands(sourceId).size() : 0;
        boolean consoleRoute = sourcePos != null && CONSOLE_ROUTE_OWNERS.hasOwners(sourcePos);
        boolean mainSuppressed = sourcePos != null && isMainRouteSuppressed(sourcePos);
        float mainDistance = Float.POSITIVE_INFINITY;
        boolean mainAudible = false;
        if (sourcePos != null && listener != null && !mainSuppressed) {
            float[] sourcePosition = AudioUtils.centerFor(sourcePos);
            var movingPosition = ClientMinecartAudioAnchors.position(sessionId);
            if (movingPosition != null) {
                sourcePosition = new float[] { (float) movingPosition.x, (float) movingPosition.y,
                        (float) movingPosition.z };
            }
            mainDistance = AudioUtils.distance(listener, sourcePosition);
            mainAudible = ClientAreaAudioZoneRegistry.audible(sourcePos, System.nanoTime())
                    && AudioPlaybackRange.evaluateSphere(mainDistance,
                    AudioPlaybackRange.DEFAULT_DISTANCE, sourceVolume, false).audible();
        }
        int matchingRelays = 0;
        boolean relayAudible = false;
        if (sourcePos != null) {
            for (var entry : RELAY_TURNTABLE.entrySet()) {
                if (!sourcePos.equals(entry.getValue())) {
                    continue;
                }
                SpeakerAudioRelay relay = RELAYS.get(entry.getKey());
                if (relay != null) {
                    matchingRelays++;
                    relayAudible |= listener != null && relay.isAudibleAt(listener);
                }
            }
        }
        boolean demand = sourcePos != null && audioEnabled && listener != null
                && (headphone || indexedDemands > 0 || mainAudible || relayAudible);
        return new AudioDemandDebug(demand, audioEnabled, listener != null, sourceVolume, headphone,
                indexedDemands, mainSuppressed, consoleRoute, mainDistance, mainAudible,
                matchingRelays, relayAudible);
    }

    public record AudioDemandDebug(boolean demand, boolean audioEnabled, boolean listenerPresent,
            float sourceVolume, boolean headphone, int indexedDemands, boolean mainSuppressed,
            boolean consoleRoute, float mainDistance, boolean mainAudible,
            int matchingRelays, boolean relayAudible) {
    }

    /** 玩家位于唱片机本体或任一已连接音响的实际可听范围内时才显示播放提示。 */
    public static boolean hasAudibleOutput(BlockPos turntablePos) {
        var minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null || !gameAudioEnabled()) {
            return false;
        }
        float[] listener = { (float) minecraft.player.getX(), (float) minecraft.player.getEyeY(),
                (float) minecraft.player.getZ() };
        AudioEntry mainOutput = turntablePos != null ? OUTPUTS.get(keyFor(turntablePos)) : null;
        if (mainOutput != null && !isMainRouteSuppressed(turntablePos)
                && ClientAreaAudioZoneRegistry.audible(turntablePos, System.nanoTime())
                && mainOutput.output().getPositionMillis() >= 0L
                && AudioPlaybackRange.evaluateSphere(
                        AudioUtils.distance(listener, AudioUtils.centerFor(turntablePos)),
                        AudioPlaybackRange.DEFAULT_DISTANCE, ClientAudioOutputPolicy.volume(turntablePos),
                        false).audible()) {
            return true;
        }
        for (var entry : RELAY_TURNTABLE.entrySet()) {
            if (turntablePos != null && turntablePos.equals(entry.getValue())) {
                SpeakerAudioRelay relay = RELAYS.get(entry.getKey());
                if (relay != null && relay.isStarted() && relay.isAudibleAt(listener)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean gameAudioEnabled() {
        var minecraft = net.minecraft.client.Minecraft.getInstance();
        return minecraft != null && minecraft.options != null
                && minecraft.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MASTER) > 0.0F
                && minecraft.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.RECORDS) > 0.0F;
    }

    private static float[] currentListenerPosition() {
        float[] current = listenerPos;
        if (current != null) {
            return AudioUtils.copyPos3(current);
        }
        var minecraft = net.minecraft.client.Minecraft.getInstance();
        return minecraft != null && minecraft.player != null
                ? new float[] { (float) minecraft.player.getX(), (float) minecraft.player.getEyeY(),
                        (float) minecraft.player.getZ() }
                : null;
    }

    public static boolean isActive() {
        return !OUTPUTS.isEmpty();
    }

    public static void setOwnerVolume(UUID ownerId, float volume) {
        if (ownerId == null) {
            return;
        }
        float clamped = AudioUtils.clampGain(volume);
        ClientAudioOwnerVolumes.put(ownerId, clamped);
        for (AudioEntry entry : OUTPUTS.values()) {
            if (ownerId.equals(entry.ownerId())) {
                entry.output().setUserVolume(clamped);
            }
        }
    }

    public static float audioLevel(BlockPos pos) {
        if (pos == null) {
            return 0.0f;
        }
        BlockPos key = keyFor(pos);
        AudioEntry entry = OUTPUTS.get(key);
        return entry != null ? entry.output().audioLevel() : 0.0F;
    }

    /** 获取指定位置立体声 OpenAL 管线的歌词播放位置（tick），未开始播放返回 -1 */
    public static long getStereoPositionTicks(BlockPos pos) {
        if (pos == null) {
            return -1L;
        }
        AudioEntry entry = OUTPUTS.get(keyFor(pos));
        if (entry == null || entry.kind() != OutputKind.STEREO) {
            return -1L;
        }
        return entry.output().getPositionTicks();
    }

    public static long getAnyPositionTicks(BlockPos pos) {
        if (pos == null) {
            return -1L;
        }
        BlockPos key = keyFor(pos);
        AudioEntry entry = OUTPUTS.get(key);
        return entry != null ? entry.output().getPositionTicks() : -1L;
    }

    public static long getAnyMediaMillis(BlockPos pos) {
        if (pos == null) {
            return -1L;
        }
        BlockPos key = keyFor(pos);
        long relayMillis = getRelayMediaMillis(key);
        AudioEntry entry = OUTPUTS.get(key);
        if (entry != null) {
            long positionMillis = entry.output().getPositionMillis();
            if (positionMillis >= 0L) {
                long mainMillis = adjustedAudibleMillis(entry.startOffsetTicks(), positionMillis,
                        entry.output().getOutputDelayMillis());
                return relayMillis >= 0L ? Math.max(mainMillis, relayMillis) : mainMillis;
            }
        }
        return relayMillis;
    }

    /** 字幕和投影共享主输出的时钟；仅在主时钟尚未就绪时采样各音箱。 */
    public static long getAudibleMillis(BlockPos pos) {
        if (pos == null) return -1L;
        AudioEntry entry = OUTPUTS.get(pos);
        long main = mainAudibleMillis(entry);
        return main >= 0L ? main : getRelayMediaMillis(pos);
    }

    private static long mainAudibleMillis(AudioEntry entry) {
        if (entry == null) return -1L;
        long position = entry.output().getPositionMillis();
        return position < 0L ? -1L : adjustedAudibleMillis(entry.startOffsetTicks(), position,
                entry.output().getOutputDelayMillis());
    }

    public static AudioTimeline getAudioTimeline(BlockPos pos) {
        if (pos == null) {
            return AudioTimeline.EMPTY;
        }
        BlockPos key = keyFor(pos);
        RelayTimeline relayTimeline = getRelayTimeline(key);
        long mainMillis = -1L;
        long mainFedMillis = -1L;
        Optional<PlaybackSessionId> mainSessionId = Optional.empty();
        AudioEntry entry = OUTPUTS.get(key);
        if (entry != null) {
            mainSessionId = entry.playbackSessionId();
            mainMillis = mainAudibleMillis(entry);
            long fedMillis = entry.output().getFedPositionMillis();
            if (fedMillis >= 0L) {
                mainFedMillis = Math.max(0L, startOffsetMillis(entry.startOffsetTicks()) + fedMillis);
            }
        }
        long combinedMillis = mainMillis >= 0L ? mainMillis : relayTimeline.mediaMillis();
        return new AudioTimeline(mainMillis, mainFedMillis, relayTimeline.mediaMillis(), combinedMillis,
                relayTimeline.startedCount(), relayTimeline.registeredCount(), mainSessionId);
    }

    public static AudioTimeline getOwnerAudioTimeline(UUID ownerId) {
        if (ownerId == null) {
            return AudioTimeline.EMPTY;
        }
        AudioEntry entry = OUTPUTS.values().stream()
                .filter(candidate -> ownerId.equals(candidate.ownerId()))
                .max(Comparator.comparingLong(candidate -> candidate.createdAtMillis()))
                .orElse(null);
        if (entry != null) {
            long positionMillis = entry.output().getPositionMillis();
            long audibleMillis = positionMillis >= 0L
                    ? adjustedAudibleMillis(entry.startOffsetTicks(), positionMillis,
                            entry.output().getOutputDelayMillis())
                    : -1L;
            long fedMillis = entry.output().getFedPositionMillis();
            long mainFedMillis = fedMillis >= 0L
                    ? Math.max(0L, startOffsetMillis(entry.startOffsetTicks()) + fedMillis)
                    : -1L;
            return new AudioTimeline(audibleMillis, mainFedMillis, -1L, audibleMillis, 0, 0, entry.sessionId());
        }
        return AudioTimeline.EMPTY;
    }

    public static Optional<StereoOpenALHandler.DiagnosticSnapshot> getOwnerStereoSnapshot(UUID ownerId) {
        if (ownerId == null) {
            return Optional.empty();
        }
        return OUTPUTS.values().stream()
                .filter(candidate -> ownerId.equals(candidate.ownerId()))
                .filter(candidate -> candidate.kind() == OutputKind.STEREO)
                .max(Comparator.comparingLong(candidate -> candidate.createdAtMillis()))
                .map(entry -> Objects.requireNonNull(entry, "audio entry").output())
                .filter(StereoOpenALHandler.class::isInstance)
                .map(output -> (StereoOpenALHandler) output)
                .map(handler -> handler.snapshot());
    }

    /** Read-only diagnostics for the Stereo output owned by one exact playback session. */
    public static Optional<StereoOpenALHandler.DiagnosticSnapshot> getSessionStereoSnapshot(
            PlaybackSessionId sessionId) {
        if (sessionId == null) {
            return Optional.empty();
        }
        return OUTPUTS.values().stream()
                .filter(candidate -> candidate.playbackSessionId().filter(sessionId::equals).isPresent())
                .filter(candidate -> candidate.kind() == OutputKind.STEREO)
                .max(Comparator.comparingLong(candidate -> candidate.createdAtMillis()))
                .map(entry -> Objects.requireNonNull(entry, "audio entry").output())
                .filter(StereoOpenALHandler.class::isInstance)
                .map(output -> (StereoOpenALHandler) output)
                .map(handler -> handler.snapshot());
    }

    /** Read-only diagnostics for the current world-position-owned Stereo output. */
    public static Optional<StereoOpenALHandler.DiagnosticSnapshot> getStereoSnapshot(BlockPos turntablePos) {
        if (turntablePos == null) {
            return Optional.empty();
        }
        AudioEntry entry = OUTPUTS.get(keyFor(turntablePos));
        if (entry == null || entry.kind() != OutputKind.STEREO
                || !(entry.output() instanceof StereoOpenALHandler stereo)) {
            return Optional.empty();
        }
        return Optional.of(stereo.snapshot());
    }

    private static long getRelayMediaMillis(BlockPos turntableKey) {
        long best = -1L;
        for (var entry : RELAY_TURNTABLE.entrySet()) {
            if (!turntableKey.equals(keyFor(entry.getValue()))) {
                continue;
            }
            SpeakerAudioRelay relay = RELAYS.get(entry.getKey());
            if (relay == null) {
                continue;
            }
            long positionMillis = relay.getPositionMillis();
            if (positionMillis >= 0L) {
                long startOffsetTicks = startOffsetTicksFor(turntableKey);
                best = Math.max(best,
                        adjustedAudibleMillis(startOffsetTicks, positionMillis, relay.getOutputDelayMillis()));
            }
        }
        return best;
    }

    private static RelayTimeline getRelayTimeline(BlockPos turntableKey) {
        long best = -1L;
        int registered = 0;
        int started = 0;
        for (var entry : RELAY_TURNTABLE.entrySet()) {
            if (!turntableKey.equals(keyFor(entry.getValue()))) {
                continue;
            }
            registered++;
            SpeakerAudioRelay relay = RELAYS.get(entry.getKey());
            if (relay == null) {
                continue;
            }
            if (relay.isStarted()) {
                started++;
            }
            long positionMillis = relay.getPositionMillis();
            if (positionMillis >= 0L) {
                long startOffsetTicks = startOffsetTicksFor(turntableKey);
                best = Math.max(best,
                        adjustedAudibleMillis(startOffsetTicks, positionMillis, relay.getOutputDelayMillis()));
            }
        }
        return new RelayTimeline(best, started, registered);
    }

    private static long adjustedAudibleMillis(long startOffsetTicks, long relativeMillis, long outputDelayMillis) {
        long mediaMillis = Math.max(0L, startOffsetMillis(startOffsetTicks) + Math.max(0L, relativeMillis));
        return Math.max(0L, mediaMillis - Math.max(0L, outputDelayMillis));
    }

    private static long startOffsetMillis(long startOffsetTicks) {
        return Math.max(0L, startOffsetTicks) * 50L;
    }

    private record RelayTimeline(long mediaMillis, int startedCount, int registeredCount) {
    }

    public record AudioTimeline(long mainMillis, long mainFedMillis, long relayMillis, long combinedMillis,
            int relayStartedCount, int relayRegisteredCount, Optional<PlaybackSessionId> playbackSessionId) {
        private static final AudioTimeline EMPTY = new AudioTimeline(-1L, -1L, -1L, -1L, 0, 0, Optional.empty());

        public AudioTimeline {
            playbackSessionId = playbackSessionId != null ? playbackSessionId : Optional.empty();
        }

        public AudioTimeline(long mainMillis, long mainFedMillis, long relayMillis, long combinedMillis,
                int relayStartedCount, int relayRegisteredCount, String sessionId) {
            this(mainMillis, mainFedMillis, relayMillis, combinedMillis, relayStartedCount, relayRegisteredCount,
                    PlaybackSessionId.parse(sessionId));
        }

        public long audibleMillis() {
            return mainMillis >= 0L ? mainMillis : relayMillis;
        }

        /** 显式语义 accessor，避免调用方把输出 session 与播放命令 session 混淆。 */
        public String audioSessionId() {
            return playbackSessionId.map(session -> session.value()).orElse("");
        }

        /** 保留原 record component 的字符串 accessor 兼容。 */
        public String sessionId() {
            return audioSessionId();
        }

        /** 已送入主输出队列的媒体位置。 */
        public long fedMillis() {
            return mainFedMillis;
        }
    }

    private static long startOffsetTicksFor(BlockPos key) {
        AudioEntry entry = OUTPUTS.get(key);
        return entry != null ? entry.startOffsetTicks() : 0L;
    }

    public static List<String> describeActiveSources() {
        float[] listener = listenerPos;
        if (!isActive()) {
            return List.of("No active Dolby/OpenAL audio");
        }

        List<String> lines = new ArrayList<>();
        long dolbyCount = OUTPUTS.values().stream().filter(entry -> entry.kind() == OutputKind.DOLBY).count();
        long stereoCount = OUTPUTS.size() - dolbyCount;
        lines.add(String.format("Active OpenAL turntables: dolby=%d stereo=%d", dolbyCount, stereoCount));

        OUTPUTS.values().stream()
                .sorted(Comparator.comparingLong(entry -> entry.createdAtMillis()))
                .forEach(entry -> {
                    lines.add(String.format("%s @ %s", entry.kind().displayName(),
                            AudioUtils.fmtPos(entry.machinePos())));
                    if (entry.output() instanceof DolbyAudioHandler dolby) {
                        for (String line : dolby.describeSources(entry.machinePos(), listener)) {
                            lines.add("  " + line);
                        }
                    } else if (entry.output() instanceof StereoOpenALHandler stereo) {
                        for (String line : stereo.describeState()) {
                            lines.add("  " + line);
                        }
                    }
                });
        return lines;
    }

    public static void cleanup() {
        Queue<Runnable> cleanupTasks = new ConcurrentLinkedQueue<>();
        for (AudioEntry entry : OUTPUTS.values()) {
            cleanupTasks.add(entry::cleanup);
        }
        for (SpeakerAudioRelay relay : RELAYS.values()) {
            relay.retire();
            cleanupTasks.add(relay::cleanup);
        }
        OUTPUTS.clear();
        RELAYS.clear();
        monitoredLevel = null;
        ReflectionPerformanceMonitor.CLIENT.reset();
        clearRooms();
        diffractionCursor = Collections.emptyIterator();
        acousticCursor = Collections.emptyIterator();
        REFLECTIONS.clear();
        clearSeatPreview();
        RELAY_TURNTABLE.clear();
        CONSOLE_ROUTE_OWNERS.clear();
        listenerPos = null;
        ClientMinecartAudioAnchors.clear();
        ClientAudioOwnerVolumes.clear();
        MINECART_KEYS.clear();
        ClientAreaAudioZoneRegistry.clear();
        try {
            submitCleanup(cleanupTasks).get(2, TimeUnit.SECONDS);
        } catch (TimeoutException timeout) {
            LOGGER.debug("音频设备仍在后台释放");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException failure) {
            LOGGER.warn("音频设备清理线程异常退出", failure.getCause());
        }
    }

    /** 各个世界共享两个工作线程。等待方超时后，这一批仍只处理退出时取得的设备。 */
    private static CompletableFuture<Void> submitCleanup(Queue<Runnable> tasks) {
        int workers = Math.min(tasks.size(), CLEANUP_WORKERS);
        CompletableFuture<?>[] done = new CompletableFuture<?>[workers];
        for (int i = 0; i < workers; i++) {
            done[i] = CompletableFuture.runAsync(() -> {
                for (Runnable task; (task = tasks.poll()) != null;) {
                    try {
                        task.run();
                    } catch (RuntimeException | Error failure) {
                        LOGGER.warn("释放音频设备失败", failure);
                    }
                }
            }, CLEANUP_EXECUTOR);
        }
        return CompletableFuture.allOf(done);
    }

    private static void hardStopAndCleanup(AudioEntry entry) {
        if (entry == null) {
            return;
        }
        try {
            entry.output().hardStopOutput();
        } catch (Throwable t) {
            LOGGER.debug("OpenAL hard-stop failed before cleanup: {}", t.toString());
        }
        entry.output().cleanup();
        releaseMinecartKeyIfUnused(entry.pos());
    }

    private static void cleanupAfterPut(BoundedConcurrentStore.PutResult<AudioEntry> result) {
        if (result.replaced() != null) {
            hardStopAndCleanup(result.replaced());
        }
        for (AudioEntry evicted : result.evicted()) {
            hardStopAndCleanup(evicted);
        }
    }

    private static BlockPos keyFor(BlockPos pos) {
        if (pos != null) {
            return AudioUtils.copyPos(pos);
        }
        int id = ANONYMOUS_COUNTER.getAndIncrement();
        return new BlockPos(Integer.MIN_VALUE, 0, id);
    }

    private static BlockPos keyFor(BlockPos pos, UUID ownerId) {
        if (pos != null) {
            return AudioUtils.copyPos(pos);
        }
        if (ownerId != null) {
            return new BlockPos(Integer.MIN_VALUE + 1, ownerId.hashCode(), (int) ownerId.getLeastSignificantBits());
        }
        return keyFor((BlockPos) null);
    }

    private static BlockPos keyFor(BlockPos pos, UUID ownerId, Optional<PlaybackSessionId> playbackSessionId) {
        UUID minecartUuid = playbackSessionId
                .map(sessionId -> ClientMinecartAudioAnchors.entityUuid(sessionId.value()))
                .orElse(null);
        if (minecartUuid != null) {
            return MINECART_KEYS.computeIfAbsent(minecartUuid,
                    ignored -> new BlockPos(Integer.MIN_VALUE + 2, 0, ANONYMOUS_COUNTER.getAndIncrement()));
        }
        return keyFor(pos, ownerId);
    }

    private static void releaseMinecartKeyIfUnused(BlockPos key) {
        if (key == null || key.getX() != Integer.MIN_VALUE + 2 || OUTPUTS.get(key) != null) {
            return;
        }
        MINECART_KEYS.entrySet().removeIf(entry -> key.equals(entry.getValue()));
    }

    private static boolean isRealWorldKey(BlockPos pos) {
        return pos != null && pos.getX() > Integer.MIN_VALUE + 2;
    }

    private static float[] centerFor(BlockPos pos) {
        return AudioUtils.centerFor(pos);
    }

    private record AudioEntry(BlockPos pos, float[] machinePos, AudioOutputHandle output, OutputKind kind,
            long createdAtMillis, long startOffsetTicks, Optional<PlaybackSessionId> playbackSessionId,
            UUID ownerId) {
        private AudioEntry {
            playbackSessionId = playbackSessionId != null ? playbackSessionId : Optional.empty();
        }

        private String sessionId() {
            return playbackSessionId.map(session -> session.value()).orElse("");
        }

        private void cleanup() {
            output.cleanup();
        }
    }

    private enum OutputKind {
        DOLBY("Dolby"),
        STEREO("Stereo");

        private final String displayName;

        OutputKind(String displayName) {
            this.displayName = displayName;
        }

        private String displayName() {
            return displayName;
        }
    }

}
