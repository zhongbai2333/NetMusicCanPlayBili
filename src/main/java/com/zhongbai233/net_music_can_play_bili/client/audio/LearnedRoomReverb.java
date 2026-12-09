package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.mojang.logging.LogUtils;
import com.zhongbai233.net_music_can_play_bili.bili.SpeakerAudioRelay;
import com.zhongbai233.net_music_can_play_bili.client.audio.LearnedRoomHudSnapshot.Route;
import com.zhongbai233.net_music_can_play_bili.client.audio.LearnedRoomHudSnapshot.Sample;
import com.zhongbai233.net_music_can_play_bili.media.audio.LearnedRoomEnvelope;
import com.zhongbai233.net_music_can_play_bili.media.audio.LearnedRoomEnvelope.Trace;
import com.zhongbai233.net_music_can_play_bili.media.audio.LearnedRoomSend;
import com.zhongbai233.net_music_can_play_bili.media.audio.OpenALSpatialAudio;
import com.zhongbai233.net_music_can_play_bili.media.audio.SpeakerReverbBus;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** 听者共享最多四条模型尾音。每刻只为一组读方块，后台最多生成一条脉冲。 */
final class LearnedRoomReverb {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_GROUPS = 4;
    /** 每组最多保留两代卷积槽；达到预算时保留已有声音并等待旧槽退休。 */
    private static final int MAX_PUBLISHED_TAILS = MAX_GROUPS * 2;
    /** 直达与遮挡分组优先保底，同类音箱按可听程度和坐标确定代表。 */
    private static final Comparator<Source> SOURCE_ORDER = Comparator.comparing(Source::route)
            .thenComparing(Comparator.comparingDouble(Source::priority).reversed()).thenComparing(Source::pos);

    // 先保留直通和无已知绕行的组，再按可听程度把剩余预算分给不同开口。
    private record Source(BlockPos pos, SpeakerAudioRelay relay, Route route, @Nullable SpeakerDiffraction path,
            float coupling, float priority) {
        boolean matches(Source other) {
            if (route != other.route) return false;
            if (path == null) return true;
            return other.path != null && path.point().distanceToSqr(other.path.point()) <= 2.25
                    && path.points().get(1).distanceToSqr(other.path.points().get(1)) <= 4;
        }

        double portalDistance(Source other) {
            return path == null || other.path == null ? Double.POSITIVE_INFINITY
                    : path.point().distanceToSqr(other.path.point())
                    + path.points().get(1).distanceToSqr(other.path.points().get(1));
        }
    }

    private static final class Group {
        @Nullable SpeakerReverbBus bus;
        final List<Source> members = new ArrayList<>();
        Source representative;
        @Nullable Source appliedSource;
        @Nullable float[] appliedImpulse;
        @Nullable BlockPos sampledSource;
        @Nullable Vec3 sampledEar;
        long nextSample = Long.MIN_VALUE;
        long revision;

        Group(Source representative) { this.representative = representative; }

        void invalidatePrediction() {
            revision++;
            sampledEar = null;
            sampledSource = null;
        }
    }

    private record Prepared(float[] impulse, @Nullable Trace trace, int frames) {}
    private record Request(Group group, Source source, long revision, @Nullable GeometryTiming timing,
            CompletableFuture<Prepared> result) {}
    private record GeometryRequest(Group group, Source source, long revision, float[] features,
            RoomProbeSampling.Reserved rays, @Nullable GeometryTiming timing) {}

    private static final class GeometryTiming {
        long total, max;
        void add(long nanos) {
            total += nanos;
            max = Math.max(max, nanos);
        }
    }

    private final List<Group> groups = new ArrayList<>(MAX_GROUPS);
    private final Map<SpeakerAudioRelay, LearnedRoomSend> assigned = new HashMap<>();
    private final Map<SpeakerAudioRelay, Source> lastSources = new HashMap<>();
    private final Map<SpeakerReverbBus, Long> published = new HashMap<>();
    private final BooleanSupplier convolutionSupported;
    private final BiFunction<float[], Boolean, CompletableFuture<Prepared>> prepare;
    private @Nullable Request pending;
    private @Nullable GeometryRequest collecting;
    private long retryDeviceAt = Long.MIN_VALUE;
    /** 只有当前唯一的后台准备任务访问模型。 */
    private LearnedRoomEnvelope model;
    private boolean failed;
    private volatile boolean hudEnabled;
    private volatile LearnedRoomHudSnapshot hud = LearnedRoomHudSnapshot.EMPTY;
    private @Nullable Sample lastTrace;
    private int eligibleCount;

    LearnedRoomReverb() {
        convolutionSupported = SpeakerReverbBus::supportsConvolution;
        prepare = (features, inspect) -> CompletableFuture.supplyAsync(() -> render(features, inspect));
    }

    LearnedRoomReverb(BooleanSupplier convolutionSupported, Function<float[], CompletableFuture<float[]>> prepare) {
        this.convolutionSupported = convolutionSupported;
        this.prepare = (features, ignored) -> prepare.apply(features)
                .thenApply(impulse -> new Prepared(impulse, null, impulse.length / 2));
    }

    void tick(LevelReader level, Vec3 ear, float[] listener, long now, Map<BlockPos, SpeakerAudioRelay> relays,
            @Nullable SpeakerDiffraction opening) {
        if (failed) {
            refreshHud();
            return;
        }
        Set<SpeakerAudioRelay> representatives = new HashSet<>();
        for (var group : groups) representatives.add(group.representative.relay());
        var eligible = new HashSet<SpeakerAudioRelay>();
        var sources = new ArrayList<Source>();
        for (var entry : relays.entrySet()) {
            var relay = entry.getValue();
            if (!relay.canProbeLearnedRoom(listener)) continue;
            eligible.add(relay);
            float priority = relay.reflectionPriority(listener) * (representatives.contains(relay) ? 1.25f : 1);
            if (priority <= 0) continue;
            var direct = relay.sampledRoomTransmission(ear);
            if (direct == null) {
                // 快速移动时直达采样可能晚几刻，暂用同一音箱的最近分组。
                var old = lastSources.get(relay);
                if (old != null && old.pos().equals(entry.getKey())) {
                    sources.add(new Source(old.pos(), relay, old.route(), old.path(), old.coupling(), priority));
                }
                continue;
            }
            var path = relay.diffractionPath();
            boolean clear = WorldSpeakerAcoustics.mostlyClear(direct);
            if (clear
                    || path != null && path.points().getLast().distanceToSqr(ear) > 4) path = null;
            float coupling = path == null ? direct.gain() : Math.max(direct.gain(), path.lowGain());
            // 沿直线穿过已确认的门洞也算跨房间，仍然保留本音箱的直达耦合。
            if (clear && opening != null && crossesOpening(entry.getKey().getCenter(), ear, opening)) path = opening;
            Route route = path != null ? Route.PORTAL : clear ? Route.DIRECT : Route.BLOCKED;
            var sample = new Source(entry.getKey(), relay, route, path, coupling, priority);
            lastSources.put(relay, sample);
            sources.add(sample);
        }
        sources.sort(SOURCE_ORDER);
        lastSources.keySet().retainAll(eligible);
        eligibleCount = eligible.size();
        updateGroups(sources);
        retireUnused(now);
        finishPending(now);
        if (!failed) {
            assign(eligible);
            prepareNext(level, ear, now);
        }
        refreshHud();
    }

    private static boolean crossesOpening(Vec3 source, Vec3 ear, SpeakerDiffraction opening) {
        Vec3 edge = opening.point();
        Vec3 inward = opening.points().getFirst().subtract(edge);
        if (source.subtract(edge).dot(inward) <= 0) return false;
        Vec3 line = source.subtract(ear);
        double lengthSquared = line.lengthSqr();
        double projection = edge.subtract(ear).dot(line);
        return projection > 0 && projection < lengthSquared
                && ear.add(line.scale(projection / lengthSquared)).distanceToSqr(edge) <= 2.25;
    }

    private void updateGroups(List<Source> sources) {
        var unmatched = new ArrayList<>(groups);
        groups.clear();
        for (var source : sources) {
            Group group = matching(groups, source);
            if (group == null && groups.size() < MAX_GROUPS) {
                group = matching(unmatched, source);
                if (group == null) group = new Group(source);
                else unmatched.remove(group);
                group.members.clear();
                group.representative = source;
                groups.add(group);
            }
            if (group == null) {
                // 同类声路已有分组，预算外的开口借最近的一条尾音并降低发送。
                group = groups.stream().filter(g -> g.representative.route() == source.route())
                        .min(Comparator.comparingDouble(g -> g.representative.portalDistance(source))).orElseThrow();
            }
            group.members.add(source);
        }
        for (var group : unmatched) group.invalidatePrediction();
    }

    private static @Nullable Group matching(List<Group> groups, Source source) {
        for (var group : groups) {
            if (group.representative.matches(source)) return group;
        }
        return null;
    }

    private void assign(Set<SpeakerAudioRelay> eligible) {
        var cursor = assigned.keySet().iterator();
        while (cursor.hasNext()) {
            var relay = cursor.next();
            if (!eligible.contains(relay)) {
                relay.setLearnedRoomSend(null);
                cursor.remove();
            }
        }
        for (var group : groups) {
            var reference = group.appliedSource;
            var bus = group.bus;
            if (reference == null || bus == null) continue;
            for (var source : group.members) {
                // 同一箱的槽位和电平稳定时，保留已经发布的发送对象。
                var relay = source.relay();
                float gain = Math.clamp(source.coupling() / Math.max(.025f, reference.coupling()), 0, 1.5f);
                if (!reference.matches(source)) gain *= .32f;
                var previous = assigned.get(relay);
                if (previous != null && previous.bus() == bus && Float.compare(previous.gain(), gain) == 0) continue;
                var send = new LearnedRoomSend(bus, gain);
                assigned.put(relay, send);
                relay.setLearnedRoomSend(send);
            }
        }
    }

    private void retireUnused(long now) {
        var referenced = new HashSet<SpeakerReverbBus>();
        for (var group : groups) if (group.bus != null) referenced.add(group.bus);
        for (var send : assigned.values()) referenced.add(send.bus());
        var cursor = published.entrySet().iterator();
        while (cursor.hasNext()) {
            var entry = cursor.next();
            var bus = entry.getKey();
            if (referenced.contains(bus) || bus.hasSend()) {
                entry.setValue(now);
            } else if (now - entry.getValue() >= 400_000_000L) {
                bus.clear();
                cursor.remove();
            }
        }
    }

    private void prepareNext(LevelReader level, Vec3 ear, long now) {
        if (pending != null || now < retryDeviceAt) return;
        if (collecting != null) {
            advanceGeometry(level);
            return;
        }
        Group next = null;
        boolean needsTrace = hudEnabled && lastTrace == null;
        for (var group : groups) {
            if (now < group.nextSample) continue;
            if (!needsTrace && group.sampledEar != null && group.sampledEar.distanceToSqr(ear) < 1
                    && group.representative.pos().equals(group.sampledSource)) continue;
            if (next == null || group.nextSample < next.nextSample) next = group;
        }
        if (next == null) return;
        if (!convolutionSupported.getAsBoolean()) {
            retryDeviceAt = now + 500_000_000L;
            return;
        }
        var source = next.representative;
        var timing = hudEnabled ? new GeometryTiming() : null;
        long start = timing == null ? 0 : System.nanoTime();
        float[] features = RoomLearningObservation.describeGeometry(level, source.pos(), ear);
        if (timing != null) timing.add(System.nanoTime() - start);
        next.sampledSource = source.pos();
        next.sampledEar = ear;
        next.nextSample = now + 500_000_000L;
        collecting = new GeometryRequest(next, source, next.revision, features,
                new RoomProbeSampling.Reserved(source.pos(), ear, features[28] == 0), timing);
    }

    private void advanceGeometry(LevelReader level) {
        var job = collecting;
        if (!stillCurrent(job.group(), job.source(), job.revision())) {
            collecting = null;
            return;
        }
        // 每刻最多四分之一批多跳射线，世界读取始终留在客户端线程。
        var timing = job.timing();
        long start = timing == null ? 0 : System.nanoTime();
        boolean complete = job.rays().advance(level, RoomProbeSampling.RESERVE);
        if (timing != null) timing.add(System.nanoTime() - start);
        if (!complete) return;
        collecting = null;
        var features = RoomProbeFeatures.encode(job.features(), job.rays().bands());
        var group = job.group();
        var previous = group.appliedSource != null && group.appliedSource.pos().equals(job.source().pos())
                ? group.appliedImpulse : null;
        var result = prepare.apply(features, hudEnabled).thenApply(prepared ->
                previous != null && similarTail(previous, prepared.impulse())
                        ? new Prepared(previous, prepared.trace(), prepared.frames()) : prepared);
        pending = new Request(group, job.source(), job.revision(), timing, result);
    }

    private Prepared render(float[] features, boolean inspect) {
        try {
            if (model == null) model = new LearnedRoomEnvelope();
            if (inspect) {
                var result = model.inspect(features);
                return new Prepared(result.impulse(), result.trace(), result.impulse().length / 2);
            }
            var impulse = model.impulse(features);
            return new Prepared(impulse, null, impulse.length / 2);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private void finishPending(long now) {
        var request = pending;
        if (request == null || !request.result().isDone()) return;
        var group = request.group();
        if (!stillCurrent(group, request.source(), request.revision())) {
            pending = null;
            return;
        }
        try {
            var result = request.result().join();
            float[] impulse = result.impulse();
            if (impulse == group.appliedImpulse) {
                rememberTrace(request, result, LearnedRoomHudSnapshot.Outcome.RETAINED);
                pending = null;
                return;
            }
            if (published.size() >= MAX_PUBLISHED_TAILS) return;
            pending = null;
            var bus = SpeakerReverbBus.convolution();
            bus.updateImpulse(impulse);
            published.put(bus, now);
            group.bus = bus;
            group.appliedImpulse = impulse;
            group.appliedSource = request.source();
            rememberTrace(request, result, LearnedRoomHudSnapshot.Outcome.QUEUED);
        } catch (CompletionException failure) {
            pending = null;
            LOGGER.warn("实验混响模型加载或渲染失败，继续使用原有混响", failure.getCause());
            clear();
            failed = true;
        }
    }

    private void rememberTrace(Request request, Prepared result, LearnedRoomHudSnapshot.Outcome outcome) {
        if (!hudEnabled || result.trace() == null) return;
        var timing = request.timing();
        lastTrace = new LearnedRoomHudSnapshot.Sample(request.source().pos(), result.trace(), result.frames(),
                timing == null ? -1 : timing.total, timing == null ? -1 : timing.max, outcome);
    }

    private static boolean stillCurrent(Group group, Source source, long revision) {
        if (group.revision != revision) return false;
        if (!group.representative.pos().equals(source.pos())) {
            group.sampledEar = null;
            group.sampledSource = null;
            return false;
        }
        return true;
    }

    /** 固定纹理允许比较前后脉冲。轻微变化时保持现有的原生卷积状态。 */
    static boolean similarTail(float[] old, float[] next) {
        double difference = 0;
        double energy = 0;
        for (int i = 0, length = Math.max(old.length, next.length); i < length; i++) {
            float a = i < old.length ? old[i] : 0;
            float b = i < next.length ? next[i] : 0;
            double delta = a - b;
            difference += delta * delta;
            energy += Math.max(a * a, b * b);
        }
        return difference <= .04 * energy;
    }

    /** 方块和区块变更后重采样，等新脉冲就绪前保留正在播放的尾音。 */
    void invalidate(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        for (var group : groups) {
            Vec3 ear = group.sampledEar;
            BlockPos source = group.sampledSource;
            if (ear != null && source != null && intersects(source.getX(), ear.x, minX, maxX)
                    && intersects(source.getY(), ear.y, minY, maxY)
                    && intersects(source.getZ(), ear.z, minZ, maxZ)) group.invalidatePrediction();
        }
    }

    private static boolean intersects(double a, double b, int min, int max) {
        return min <= Math.max(a, b) + 70 && max >= Math.min(a, b) - 70;
    }

    void clear() {
        for (var relay : assigned.keySet()) relay.setLearnedRoomSend(null);
        assigned.clear();
        lastSources.clear();
        for (var bus : published.keySet()) bus.clear();
        published.clear();
        for (var group : groups) group.invalidatePrediction();
        groups.clear();
        collecting = null;
        lastTrace = null;
        eligibleCount = 0;
        hud = LearnedRoomHudSnapshot.EMPTY;
        if (pending != null && pending.result().isDone()) pending = null;
    }

    int activeSpeakers() {
        var speakers = new HashSet<OpenALSpatialAudio>();
        for (var bus : published.keySet()) bus.collectSpeakers(speakers);
        return speakers.size();
    }

    int activeGroups() {
        return (int) published.keySet().stream().filter(SpeakerReverbBus::hasSend).count();
    }

    void setHudEnabled(boolean enabled) {
        if (hudEnabled == enabled) return;
        hudEnabled = enabled;
        lastTrace = null;
        hud = LearnedRoomHudSnapshot.EMPTY;
    }

    boolean hudEnabled() { return hudEnabled; }

    LearnedRoomHudSnapshot hud() { return hud; }

    private void refreshHud() {
        if (!hudEnabled) return;
        var phase = failed ? LearnedRoomHudSnapshot.Phase.FAILED : LearnedRoomHudSnapshot.Phase.IDLE;
        BlockPos source = null;
        int rays = 0;
        if (collecting != null) {
            phase = LearnedRoomHudSnapshot.Phase.SAMPLING;
            source = collecting.source().pos();
            rays = collecting.rays().completedRays();
        } else if (pending != null) {
            phase = pending.result().isDone() && published.size() >= MAX_PUBLISHED_TAILS
                    ? LearnedRoomHudSnapshot.Phase.WAITING_SLOT
                    : LearnedRoomHudSnapshot.Phase.RENDERING;
            source = pending.source().pos();
            rays = RoomProbeSampling.RAYS;
        }
        var entries = new ArrayList<LearnedRoomHudSnapshot.Group>(groups.size());
        int activeTargets = 0;
        for (var group : groups) {
            int bound = group.bus == null ? 0 : group.bus.sendCount();
            if (bound > 0) activeTargets++;
            var anchor = group.representative;
            boolean updating = group.sampledEar == null || collecting != null && collecting.group() == group
                    || pending != null && pending.group() == group;
            entries.add(new LearnedRoomHudSnapshot.Group(anchor.pos(), anchor.route(), group.members.size(), bound,
                    group.appliedImpulse == null ? 0 : group.appliedImpulse.length / 2, updating));
        }
        int slots = activeGroups();
        hud = new LearnedRoomHudSnapshot(phase, source, rays, RoomProbeSampling.RAYS, eligibleCount, activeSpeakers(),
                slots, Math.max(0, slots - activeTargets), List.copyOf(entries), lastTrace);
    }
}
