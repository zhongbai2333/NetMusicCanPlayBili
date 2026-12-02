package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.zhongbai233.net_music_can_play_bili.bili.SpeakerAudioRelay;
import com.zhongbai233.net_music_can_play_bili.bili.BiliConfig;
import com.zhongbai233.net_music_can_play_bili.media.audio.OpenALSpatialAudio;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.List;
import java.util.Map;

/** 将镜面反射搜索分摊到客户端 tick，按反射次数和预计到耳振幅分配实际音源。 */
final class SpeakerReflectionScheduler {
    private final Map<BlockPos, SpeakerReflectionSurvey> surveys = new HashMap<>();
    private final Map<BlockPos, SpeakerAudioRelay> assigned = new HashMap<>();
    private Iterator<BlockPos> cursor = Collections.emptyIterator();
    private boolean preferAssigned = true;
    private boolean firstSweep;
    int demand, playing;
    private Set<SpeakerReflectionKey> anchors = Set.of();
    private Vec3 lastEar;
    private LevelReader world;
    private SpeakerReflectionSearch job;
    private boolean reprojecting;
    private BlockPos key;
    private SpeakerAudioRelay owner;

    void tick(LevelReader level, Vec3 ear, float[] listener, long now, Map<BlockPos, SpeakerAudioRelay> relays) {
        if (world != level) {
            clear();
            world = level;
            cursor = relays.keySet().iterator();
            firstSweep = cursor.hasNext();
        }
        lastEar = ear;
        surveys.keySet().retainAll(relays.keySet());
        for (int slice = 0; slice < 2; slice++) {
            if (job != null && (relays.get(key) != owner || !owner.isStarted() || !owner.canProbeAcoustics(listener)
                    || job.listener.distanceToSqr(ear) > 4)) job = null;
            if (job == null) {
                key = nextSpeaker(ear, listener, now, relays);
                if (key == null) break;
                owner = relays.get(key);
                if (owner == null) continue;
                var survey = surveys.get(key);
                reprojecting = survey != null && !survey.needsFullSearch(ear, now);
                job = new SpeakerReflectionSearch(level, key, ear, true, reprojecting ? survey.fullPaths() : null);
            }
            // 复用平面省下枚举方块的工作量，每片可核实一台音箱最多五条路径的十一段传播。
            if (job.advance(128, reprojecting ? 11 : 4)) {
                var paths = job.result();
                var previous = surveys.get(key);
                long stagger = Math.floorMod(key.hashCode(), 2000) * 1_000_000L;
                long nextSurvey = now + 8_000_000_000L + stagger;
                if (reprojecting) {
                    // 走动后优先发现新表面，连续复用不能把全搜期限不断向后推。
                    nextSurvey = Math.min(previous.nextSurvey(), now + 2_000_000_000L + stagger);
                }
                surveys.put(key, new SpeakerReflectionSurvey(job.listener, now, paths,
                        reprojecting ? previous.fullPaths() : paths, nextSurvey));
                job = null;
            }
        }
        allocate(ear, listener, relays);
    }

    /** 交替复查正在出声的墙和轮询全场，让玩家走动时的定位及时更新。 */
    private @Nullable BlockPos nextSpeaker(Vec3 ear, float[] listener, long now, Map<BlockPos, SpeakerAudioRelay> relays) {
        if (!cursor.hasNext()) {
            cursor = relays.keySet().iterator();
            firstSweep = false;
        }
        if (!firstSweep && preferAssigned) {
            BlockPos oldest = null;
            long earliest = Long.MAX_VALUE;
            for (var pos : assigned.keySet()) {
                long due = due(pos, ear);
                if (due < earliest && due <= now && eligible(pos, relays.get(pos), ear, listener)) {
                    oldest = pos;
                    earliest = due;
                }
            }
            if (oldest != null) {
                preferAssigned = false;
                return oldest;
            }
        }
        for (int n = 0; n < 64 && cursor.hasNext(); n++) {
            var pos = cursor.next();
            if (now >= due(pos, ear) && eligible(pos, relays.get(pos), ear, listener)) {
                preferAssigned = true;
                return pos;
            }
        }
        preferAssigned = true;
        return null;
    }

    private long due(BlockPos pos, Vec3 ear) {
        var previous = surveys.get(pos);
        return previous == null ? Long.MIN_VALUE : previous.due(ear);
    }

    /** 反射折线上的点离两端中点至多半个最大路径长，再预留形状伸出方块的余量。 */
    void invalidate(LevelReader level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (world != level || lastEar == null) return;
        double reach = SpeakerReflection.MAX_DISTANCE + 2;
        if (lastEar.x < minX - reach || lastEar.x > maxX + reach || lastEar.z < minZ - reach
                || lastEar.z > maxZ + reach || lastEar.y < minY - reach || lastEar.y > maxY + reach) return;
        if (job != null && overlaps(key, job.listener, minX, minY, minZ, maxX, maxY, maxZ)) job = null;
        surveys.entrySet().removeIf(e -> overlaps(e.getKey(), e.getValue().listener(), minX, minY, minZ, maxX, maxY, maxZ));
    }

    private static boolean overlaps(BlockPos pos, Vec3 ear, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        double extent = SpeakerReflection.MAX_DISTANCE * .5 + 2;
        double x = (pos.getX() + .5 + ear.x) * .5, y = (pos.getY() + .5 + ear.y) * .5, z = (pos.getZ() + .5 + ear.z) * .5;
        return x >= minX - extent && x <= maxX + extent && y >= minY - extent && y <= maxY + extent
                && z >= minZ - extent && z <= maxZ + extent;
    }

    private static boolean eligible(BlockPos pos, @Nullable SpeakerAudioRelay relay, Vec3 ear, float[] listener) {
        return relay != null && relay.isStarted() && nearby(pos, ear) && relay.canProbeAcoustics(listener);
    }

    private static boolean nearby(BlockPos pos, Vec3 ear) {
        return Vec3.atCenterOf(pos).distanceToSqr(ear) < SpeakerReflection.MAX_DISTANCE * SpeakerReflection.MAX_DISTANCE;
    }

    private void allocate(Vec3 ear, float[] listener, Map<BlockPos, SpeakerAudioRelay> relays) {
        var ranked = new ArrayList<SpeakerReflectionCandidate>();
        for (var entry : surveys.entrySet()) {
            var pos = entry.getKey();
            var paths = entry.getValue().paths();
            SpeakerAudioRelay relay = relays.get(pos);
            if (paths.isEmpty() || !eligible(pos, relay, ear, listener)
                    || paths.getFirst().listener().distanceToSqr(ear) > 4) continue;
            float gain = relay.reflectionPriority(listener);
            var pattern = relay.emissionPattern();
            for (var geometry : paths) {
                var path = geometry.emittedAlong(pattern);
                boolean retained = relay.speakerReflections().stream().anyMatch(path::sameRoute);
                float strength = relay.reflectionSignal(path);
                ranked.add(new SpeakerReflectionCandidate(pos, path, gain * strength * (retained ? 1.08f : 1)));
            }
        }
        int detours = 0;
        playing = 0;
        for (var e : relays.entrySet()) {
            playing += e.getValue().playingPathCount();
            if (e.getValue().hasDiffractionPath() && e.getValue().canProbeAcoustics(listener)) detours++;
        }
        demand = ranked.size() + detours;
        int budget = BiliConfig.acousticPathLimit();
        ranked.sort(Comparator.comparingDouble(SpeakerReflectionCandidate::priority).reversed()
                .thenComparing(c -> c.path().firstBounce() != null).thenComparing(SpeakerReflectionCandidate::speaker));
        var chosen = new ArrayList<>(chooseVoices(ranked, Math.max(0, budget - detours)));
        chosen.sort(Comparator.comparingDouble(SpeakerReflectionCandidate::priority).reversed()
                .thenComparing(SpeakerReflectionCandidate::speaker));
        var sums = new HashMap<BlockPos, Float>();
        for (var c : chosen) sums.merge(c.speaker(), c.path().lowGain(), Float::sum);
        // 首八条保留独立定位。其余优先沿用上一轮仍在锥内的方向，减少空间声源重建。
        int strong = Math.min(8, chosen.size());
        chosen.subList(strong, chosen.size()).sort(Comparator.comparing(c -> !anchors.contains(SpeakerReflectionKey.of(c.path()))));
        var representatives = new HashMap<OpenALSpatialAudio, List<SpeakerReflectionSend>>();
        var nextAnchors = new HashSet<SpeakerReflectionKey>();
        Map<BlockPos, List<SpeakerReflectionSend>> selected = new HashMap<>();
        int routed = 0;
        for (int i = 0; i < chosen.size(); i++) {
            var c = chosen.get(i);
            var relay = relays.get(c.speaker());
            if (relay == null) continue;
            routed++;
            float scale = Math.min(1, .5f / sums.get(c.speaker()));
            var path = c.path().scaled(scale, scale);
            var clock = relay.reflectionClock();
            SpeakerReflectionSend nearest = null;
            List<SpeakerReflectionSend> directions = null;
            Vec3 axis = path.point().subtract(ear).normalize();
            if (i >= strong && clock != null) {
                directions = representatives.computeIfAbsent(clock, ignored -> new ArrayList<>());
                nearest = nearestDirection(axis, directions);
            }
            var send = nearest == null ? new SpeakerReflectionSend(path, path, SpeakerReflectionKey.of(path), axis)
                    : new SpeakerReflectionSend(path, nearest.anchor(), nearest.direction(), nearest.axis());
            if (directions != null && nearest == null) {
                directions.add(send);
                nextAnchors.add(send.direction());
            }
            selected.computeIfAbsent(c.speaker(), ignored -> new ArrayList<>(SpeakerReflection.MAX_PER_SPEAKER)).add(send);
        }
        anchors = nextAnchors;
        SpeakerRayDebug.recordAllocation(ranked.size(), routed, budget);
        assigned.entrySet().removeIf(entry -> {
            if (selected.containsKey(entry.getKey()) && relays.get(entry.getKey()) == entry.getValue()) return false;
            entry.getValue().setReflectionSends(List.of());
            return true;
        });
        selected.forEach((pos, sends) -> {
            SpeakerAudioRelay relay = relays.get(pos);
            if (relay != null) {
                relay.setReflectionSends(sends);
                assigned.put(pos, relay);
            }
        });
    }

    /** 以代表方向作锥轴，避免一串相邻方向首尾相差超过十五度。 */
    static @Nullable SpeakerReflectionSend nearestDirection(Vec3 incoming, List<SpeakerReflectionSend> directions) {
        double best = Math.cos(Math.toRadians(15));
        SpeakerReflectionSend result = null;
        for (var dir : directions) {
            double dot = incoming.dot(dir.axis());
            if (dot > best) {
                best = dot;
                result = dir;
            }
        }
        return result;
    }

    /** 同等可听的候选中先保留不同表面和音箱，其余名额按到耳振幅分配。 */
    static List<SpeakerReflectionCandidate> chooseVoices(List<SpeakerReflectionCandidate> ranked, int budget) {
        if (budget <= 0) return List.of();
        if (ranked.size() <= budget) return ranked;
        var chosen = new ArrayList<SpeakerReflectionCandidate>(budget);
        var directions = EnumSet.noneOf(Direction.class);
        var speakers = new HashSet<BlockPos>();
        float minimum = Math.max(ranked.get(budget - 1).priority() * .5f, ranked.getFirst().priority() * .1f);
        for (var candidate : ranked) {
            if (chosen.size() == budget || candidate.priority() < minimum) break;
            if (candidate.path().firstBounce() != null) continue;
            if (!speakers.contains(candidate.speaker()) && directions.add(candidate.path().normal())) {
                chosen.add(candidate);
                speakers.add(candidate.speaker());
            }
        }
        for (var candidate : ranked) {
            if (chosen.size() == budget || candidate.priority() < minimum) break;
            if (candidate.path().firstBounce() != null) continue;
            if (directions.add(candidate.path().normal())) {
                chosen.add(candidate);
                speakers.add(candidate.speaker());
            }
        }
        for (var candidate : ranked) {
            if (chosen.size() == budget || candidate.priority() < minimum) break;
            if (speakers.add(candidate.speaker())) chosen.add(candidate);
        }
        for (var candidate : ranked) {
            if (chosen.size() == budget) break;
            if (!chosen.contains(candidate)) chosen.add(candidate);
        }
        return chosen;
    }

    void clear() {
        assigned.values().forEach(relay -> relay.setSpeakerReflections(List.of()));
        assigned.clear();
        demand = playing = 0;
        surveys.clear();
        SpeakerRayDebug.recordAllocation(0, 0, 0);
        cursor = Collections.emptyIterator();
        preferAssigned = true;
        anchors = Set.of();
        lastEar = null;
        world = null;
        job = null;
        owner = null;
    }
}
