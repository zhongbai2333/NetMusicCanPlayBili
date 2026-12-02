package com.zhongbai233.net_music_can_play_bili.server;

import com.zhongbai233.net_music_can_play_bili.blockentity.LiveStreamerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.ModernTurntableBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.block.SpeakerPose;
import com.zhongbai233.net_music_can_play_bili.client.audio.SpeakerSoundRay;
import com.zhongbai233.net_music_can_play_bili.compat.areacontrol.AreaControlAudioCompat;
import com.zhongbai233.net_music_can_play_bili.link.AudioPlaybackIndexSavedData;
import com.zhongbai233.net_music_can_play_bili.link.AudioPlaybackIndexSavedData.EndpointEntry;
import com.zhongbai233.net_music_can_play_bili.link.SpeakerPreset;
import com.zhongbai233.net_music_can_play_bili.media.audio.AreaAudioZone;
import com.zhongbai233.net_music_can_play_bili.media.audio.AudioPlaybackRange;
import com.zhongbai233.net_music_can_play_bili.media.audio.SeatCalibration;
import com.zhongbai233.net_music_can_play_bili.media.audio.SpeakerDirectivity;
import com.zhongbai233.net_music_can_play_bili.media.audio.SeatCalibration.Condition;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackSourceId;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerCalibrationRequest;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerCalibrationStatus;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerCalibrationStatus.Stage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.entity.player.Player;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** 每人一次临时测量。整个服务器每刻最多处理四只音箱，应用前在同一刻复核全部端点。 */
public final class SpeakerCalibrationService {
    private static final Map<ServerPlayer, Session> SESSIONS = new HashMap<>();
    private static final ArrayDeque<Session> QUEUE = new ArrayDeque<>();
    private static final int TTL = 20 * 60 * 10;

    private SpeakerCalibrationService() {}

    private static final class Session {
        final ServerPlayer player;
        final SpeakerCalibrationRequest request;
        final PlaybackSourceId sourceId;
        final List<EndpointEntry> endpoints;
        final List<SeatCalibration.Reading> readings = new ArrayList<>();
        long expires;
        Vec3 seat;
        AreaAudioZone zone;
        SeatCalibration.Result result;
        int cursor;
        boolean verifying, alignTime;

        Session(ServerPlayer player, SpeakerCalibrationRequest request, PlaybackSourceId id, List<EndpointEntry> endpoints) {
            this.player = player;
            this.request = request;
            this.sourceId = id;
            this.endpoints = endpoints;
            expires = player.level().getGameTime() + TTL;
        }
    }

    public static void handle(ServerPlayer player, SpeakerCalibrationRequest request) {
        var session = SESSIONS.get(player);
        if (request.action() == SpeakerCalibrationRequest.Action.BEGIN) {
            clear(player);
            begin(player, request);
            return;
        }
        if (session == null || !request.token().equals(session.request.token())
                || !request.dimension().equals(session.request.dimension()) || !request.source().equals(session.request.source())
                || !request.preset().equals(session.request.preset())) {
            reply(player, request, Stage.EXPIRED);
            return;
        }
        if (request.action() == SpeakerCalibrationRequest.Action.CANCEL) {
            clear(player);
            return;
        }
        if (!valid(player, session)) {
            finish(session, Stage.CHANGED);
            return;
        }
        switch (request.action()) {
            case MEASURE -> {
                if (session.seat != null) return;
                session.seat = player.getEyePosition();
                session.zone = AreaControlAudioCompat.zoneAt(player.level(), player.blockPosition());
                session.expires = player.level().getGameTime() + TTL;
                QUEUE.addLast(session);
            }
            case APPLY, APPLY_TIME -> {
                if (session.result == null || !session.result.canApply() || session.verifying) return;
                session.cursor = 0;
                session.verifying = true;
                session.alignTime = request.action() == SpeakerCalibrationRequest.Action.APPLY_TIME;
                QUEUE.addLast(session);
            }
            case RESET -> {
                if (session.result != null && !session.verifying) commit(session, true);
            }
            default -> {}
        }
    }

    /** 所有方块与权限均核实后才写入第一只音箱，避免某只被拆走时留下半套新值。 */
    private static void commit(Session s, boolean reset) {
        var player = s.player;
        var speakers = new ArrayList<SpeakerBlockEntity>();
        for (var e : s.endpoints) {
            BlockPos pos = BlockPos.of(e.endpointPos());
            if (!player.level().hasChunkAt(pos) || !player.mayInteract(player.level(), pos)
                    || !(player.level().getBlockEntity(pos) instanceof SpeakerBlockEntity speaker)
                    || !e.endpointId().equals(speaker.getEndpointId()) || !s.request.source().equals(speaker.getLinkedTurntablePos())
                    || e.channelIndex() != speaker.getChannelIndex() || e.volume() != speaker.getVolume()
                    || e.calibrationDb() != speaker.getCalibrationDb() || e.seatDelayMicros() != speaker.getSeatDelayMicros()) {
                finish(s, Stage.CHANGED);
                return;
            }
            speakers.add(speaker);
        }
        for (int i = 0; i < speakers.size(); i++) {
            var speaker = speakers.get(i);
            var output = s.result.outputs().get(i);
            var localSeat = s.seat.subtract(Vec3.atLowerCornerOf(speaker.getBlockPos()));
            speaker.applySeatCalibration(reset ? 0 : output.proposedDb(),
                    !reset && output.proposedDirection() != 0 ? speaker.aimFor(localSeat) : null,
                    reset ? 0 : s.alignTime ? output.proposedDelayMicros() : output.savedDelayMicros());
        }
        finish(s, reset ? Stage.RESET : Stage.SAVED);
    }

    private static void begin(ServerPlayer player, SpeakerCalibrationRequest request) {
        ServerLevel level = player.level();
        var preset = SpeakerPreset.byId(request.preset());
        if (preset == null || !preset.supportsSeatCalibration() || !canUseSource(player, request)) {
            reply(player, request, Stage.UNAVAILABLE);
            return;
        }
        var id = AudioPlaybackIndexSavedData.get(level).sourceAt(request.source()).map(AudioPlaybackIndexSavedData.SourceEntry::playbackSourceId).orElse(null);
        if (id == null || (player.position().distanceToSqr(request.source().getCenter()) > 64
                && !SpeakerDeploymentService.hasCompleted(player, request.source(), id, preset))) {
            reply(player, request, Stage.UNAVAILABLE);
            return;
        }
        var endpoints = members(level, id);
        // 不能把大影厅误认成十二只音箱的小厅，也不触及同一音源的公共广播。
        int[] counts = new int[SeatCalibration.CHANNELS];
        for (var e : endpoints) counts[e.channelIndex()]++;
        for (int slot = 0; slot < preset.size(); slot++) counts[preset.channel(slot)]--;
        if (Arrays.stream(counts).anyMatch(n -> n != 0) || !AudioPlaybackIndexSavedData.get(level).hasVideoProjectorFor(request.source())) {
            reply(player, request, Stage.INCOMPLETE);
            return;
        }
        SESSIONS.put(player, new Session(player, request, id, endpoints));
        reply(player, request, Stage.WALK);
    }

    private static List<EndpointEntry> members(ServerLevel level, PlaybackSourceId id) {
        return AudioPlaybackIndexSavedData.get(level).endpointsFor(id).stream()
                .filter(e -> e.channelIndex() >= 0 && e.channelIndex() < SeatCalibration.CHANNELS)
                .sorted(Comparator.comparingInt(EndpointEntry::channelIndex).thenComparingLong(EndpointEntry::endpointPos))
                .toList();
    }

    private static boolean canUseSource(ServerPlayer p, SpeakerCalibrationRequest r) {
        var level = p.level();
        return level.dimension().identifier().equals(r.dimension()) && p.isAlive() && p.mayBuild()
                && level.hasChunkAt(r.source()) && p.mayInteract(level, r.source())
                && (level.getBlockEntity(r.source()) instanceof ModernTurntableBlockEntity
                        || level.getBlockEntity(r.source()) instanceof LiveStreamerBlockEntity);
    }

    private static boolean valid(ServerPlayer p, Session s) {
        if (!canUseSource(p, s.request) || p.level().getGameTime() >= s.expires) return false;
        var index = AudioPlaybackIndexSavedData.get(p.level());
        return index.sourceAt(s.request.source()).filter(e -> e.playbackSourceId().equals(s.sourceId)).isPresent()
                && index.hasVideoProjectorFor(s.request.source()) && members(p.level(), s.sourceId).equals(s.endpoints);
    }

    public static void tick(ServerTickEvent.Post event) {
        if (SESSIONS.isEmpty()) return;
        if (event.getServer().getTickCount() % 20 == 0) {
            for (var s : List.copyOf(SESSIONS.values())) {
                if (!s.player.isAlive() || !s.player.level().dimension().identifier().equals(s.request.dimension())
                        || s.player.level().getGameTime() >= s.expires) finish(s, Stage.EXPIRED);
            }
        }
        for (int budget = 0; budget < 4 && !QUEUE.isEmpty(); budget++) {
            var s = QUEUE.removeFirst();
            var reading = measure(s, s.endpoints.get(s.cursor));
            if (s.verifying && !s.readings.get(s.cursor).equals(reading)) {
                finish(s, Stage.CHANGED);
                continue;
            }
            if (!s.verifying) s.readings.add(reading);
            if (++s.cursor < s.endpoints.size()) {
                QUEUE.addLast(s);
            } else if (!valid(s.player, s)) {
                finish(s, Stage.CHANGED);
            } else if (s.verifying) {
                commit(s, false);
            } else {
                s.result = SeatCalibration.solve(s.readings);
                PacketDistributor.sendToPlayer(s.player, new SpeakerCalibrationStatus(s.request.token(), Stage.REVIEW,
                        s.seat, s.result.canApply(), s.result.outputs()));
            }
        }
    }

    private static SeatCalibration.Reading measure(Session s, EndpointEntry e) {
        var level = s.player.level();
        var pos = BlockPos.of(e.endpointPos());
        double distance = s.seat.distanceTo(pos.getCenter());
        float range = AudioPlaybackRange.evaluateSphere((float) distance, e.maxDistance(), e.volume(), false).gain();
        Condition flag;
        if (e.volume() <= 0) flag = Condition.MUTED;
        else if (range <= 0) flag = Condition.OUT_OF_RANGE;
        else if (!level.hasChunkAt(pos)) flag = Condition.UNAVAILABLE;
        else if (!AreaControlAudioCompat.zoneAt(level, pos).allows(s.zone)) flag = Condition.OTHER_ZONE;
        else {
            var direct = SpeakerSoundRay.measureSeat(level, s.seat, pos);
            if (direct != null && level.getBlockEntity(pos) instanceof SpeakerBlockEntity speaker) {
                var state = speaker.getBlockState();
                int current = SpeakerPose.of(state, speaker.getAim()).emissionDirection();
                var angles = speaker.aimFor(s.seat.subtract(Vec3.atLowerCornerOf(pos)));
                int aimed = SpeakerPose.of(state, angles).emissionDirection();
                return SeatCalibration.read(e.endpointPos(), e.channelIndex(), e.calibrationDb(), range,
                        direct.gain(), direct.highGain(), SpeakerDirectivity.unpack(current).highGain(pos.getCenter(), s.seat),
                        SpeakerDirectivity.unpack(aimed).highGain(pos.getCenter(), s.seat), current == aimed ? 0 : aimed)
                        .atDistance(distance, e.seatDelayMicros());
            }
            flag = Condition.UNAVAILABLE;
        }
        return new SeatCalibration.Reading(e.endpointPos(), e.channelIndex(), 0, 0, e.calibrationDb(), flag)
                .atDistance(distance, e.seatDelayMicros());
    }

    private static void reply(ServerPlayer player, SpeakerCalibrationRequest request, Stage stage) {
        PacketDistributor.sendToPlayer(player, new SpeakerCalibrationStatus(request.token(), stage));
    }

    private static void finish(Session s, Stage stage) {
        clear(s.player);
        reply(s.player, s.request, stage);
    }

    static void clear(Player player) {
        var session = SESSIONS.remove(player);
        if (session != null) QUEUE.remove(session);
    }

    static void shutdown() {
        QUEUE.clear();
        SESSIONS.clear();
    }
}
