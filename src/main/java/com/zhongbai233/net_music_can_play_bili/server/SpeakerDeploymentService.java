package com.zhongbai233.net_music_can_play_bili.server;

import com.zhongbai233.net_music_can_play_bili.NetMusicCanPlayBili;
import com.zhongbai233.net_music_can_play_bili.blockentity.LiveStreamerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.ModernTurntableBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.VideoProjectorBlockEntity;
import com.zhongbai233.net_music_can_play_bili.link.AudioLinkIndex;
import com.zhongbai233.net_music_can_play_bili.link.AudioPlaybackIndexSavedData;
import com.zhongbai233.net_music_can_play_bili.link.SpeakerPreset;
import com.zhongbai233.net_music_can_play_bili.network.SpeakerDeploymentStatus;
import com.zhongbai233.net_music_can_play_bili.media.sync.PlaybackSourceId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** 服务端部署引导。接收音源配置页的选择，在放置事务提交后配置真实音响，并向玩家推送清单的变化。 */
public final class SpeakerDeploymentService {
    /** 玩家持久数据中本模组的引导键。 */
    private static final String SAVE_KEY = NetMusicCanPlayBili.MODID + ":speaker_deployment";
    /** 只追踪已开启引导的在线玩家；完成时继续观察拆除，主动结束或退出时释放。 */
    private static final Map<ServerPlayer, SpeakerDeployment> ACTIVE = new WeakHashMap<>();
    /** 原版放置与其他模组的撤销处理结束后，按放置顺序复核方块实体。 */
    private static final List<Runnable> PLACEMENTS = new ArrayList<>();

    private SpeakerDeploymentService() {}

    /** 从音源面板选择预设。校验的是设备使用权限，音响的世界摆位由玩家决定。 */
    public static void select(ServerPlayer player, BlockPos pos, String id, int requestId) {
        var level = player.level();
        var dimension = level.dimension().identifier();
        var existing = ACTIVE.get(player);
        if (id.isEmpty() && existing != null && existing.dimension.equals(dimension) && existing.source.equals(pos)) {
            stop(player, existing, requestId);
            return;
        }
        var preset = SpeakerPreset.byId(id);
        if (preset == null || !player.isAlive() || !player.mayBuild()
                || player.position().distanceToSqr(Vec3.atCenterOf(pos)) > 64 || !level.hasChunkAt(pos)
                || !player.mayInteract(level, pos)
                || !(level.getBlockEntity(pos) instanceof ModernTurntableBlockEntity
                        || level.getBlockEntity(pos) instanceof LiveStreamerBlockEntity)) {
            PacketDistributor.sendToPlayer(player, new SpeakerDeploymentStatus(dimension, pos, id, 0, true, requestId, false));
            return;
        }
        var sourceId = AudioLinkIndex.ensurePlaybackSourceAt(level, pos);
        if (existing == null || !existing.dimension.equals(dimension) || !existing.source.equals(pos)
                || !existing.sourceId.equals(sourceId) || existing.preset != preset) {
            existing = new SpeakerDeployment(dimension, pos, sourceId, preset);
            ACTIVE.put(player, existing);
            persist(player, existing);
        }
        sync(player, existing, requestId);
    }

    /** 完成页允许从最后一只音箱所在地进入座位校准。 */
    static boolean hasCompleted(ServerPlayer player, BlockPos source,
            PlaybackSourceId id, SpeakerPreset preset) {
        var plan = ACTIVE.get(player);
        return plan != null && plan.source.equals(source) && plan.sourceId.equals(id) && plan.preset == preset
                && refresh(player, plan, 0) && plan.mask() == preset.fullMask();
    }

    /** 只接受本人的当前完成页。核对期间若有人拆了音响，答复改为最新的缺位清单。 */
    public static void choose(ServerPlayer player, BlockPos pos, String preset, boolean keep, int requestId) {
        var dimension = player.level().dimension().identifier();
        var plan = ACTIVE.get(player);
        if (plan == null || !plan.dimension.equals(dimension) || !plan.source.equals(pos)) {
            PacketDistributor.sendToPlayer(player, new SpeakerDeploymentStatus(dimension, pos, "", 0, false, requestId, false));
            return;
        }
        if (!refresh(player, plan, requestId)) {
            return;
        }
        if (plan.preset.id.equals(preset) && plan.mask() == plan.preset.fullMask() && !plan.guidanceKept) {
            if (!keep) {
                stop(player, plan, requestId);
                return;
            }
            plan.guidanceKept = true;
            persist(player, plan);
        }
        sendStatus(player, plan, requestId);
    }

    /** 来自正常放置入口。延迟到本刻末尾，受保护区域的回滚、同刻拆除或切换引导都不会占用步骤。 */
    public static void placed(ServerPlayer player, SpeakerBlockEntity speaker) {
        var plan = ACTIVE.get(player);
        if (plan == null || !plan.dimension.equals(player.level().dimension().identifier()))
            return;
        PLACEMENTS.add(() -> {
            var level = player.level();
            var pos = speaker.getBlockPos();
            if (ACTIVE.get(player) != plan || !plan.dimension.equals(level.dimension().identifier())
                    || !player.isAlive() || !player.mayBuild() || !player.mayInteract(level, plan.source)
                    || !level.hasChunkAt(pos) || level.getBlockEntity(pos) != speaker || speaker.isRemoved()
                    || (speaker.isLinked() && !plan.source.equals(speaker.getLinkedTurntablePos()))
                    || speaker.getChannelIndex() != SpeakerBlockEntity.CH_NONE || !sync(player, plan, 0))
                return;
            int slot = plan.preset.next(plan.mask());
            if (slot < plan.preset.size())
                speaker.configureForDeployment(plan.source, plan.preset.channel(slot));
        });
    }

    /** 影院的第一台视频投影仪随部署绑定，已指定其他音源的设备沿用原绑定。 */
    public static void placed(ServerPlayer player, VideoProjectorBlockEntity projector) {
        var plan = ACTIVE.get(player);
        if (plan == null || !plan.preset.hasScreen || !plan.dimension.equals(player.level().dimension().identifier()))
            return;
        PLACEMENTS.add(() -> {
            var level = player.level();
            var pos = projector.getBlockPos();
            if (ACTIVE.get(player) == plan && plan.dimension.equals(level.dimension().identifier())
                    && player.isAlive() && player.mayBuild() && player.mayInteract(level, plan.source) && player.mayInteract(level, pos)
                    && level.hasChunkAt(pos) && level.getBlockEntity(pos) == projector && !projector.isRemoved()
                    && !projector.isLinked() && refresh(player, plan, 0) && !plan.screenReady)
                projector.linkTo(plan.source);
        });
    }

    /** 端点索引在真正拆除、解绑或改声道时改变，区块卸载不会清空声位。 */
    private static boolean sync(ServerPlayer player, SpeakerDeployment plan, int requestId) {
        if (!refresh(player, plan, requestId)) {
            return false;
        }
        sendStatus(player, plan, requestId);
        return true;
    }

    /** 读取本刻的真实绑定，避免为已经拆掉的设备提交完成选择。 */
    private static boolean refresh(ServerPlayer player, SpeakerDeployment plan, int requestId) {
        var level = player.level();
        if (!plan.dimension.equals(level.dimension().identifier()))
            return false;
        var index = AudioPlaybackIndexSavedData.get(level);
        if (plan.checkedRevision != index.layoutRevision()) {
            if (index.sourceAt(plan.source).filter(s -> plan.sourceId.toString().equals(s.sourceId())).isEmpty()) {
                stop(player, plan, requestId);
                return false;
            }
            if (plan.reconcile(index.endpointsFor(plan.sourceId)))
                persist(player, plan);
            plan.screenReady = plan.preset.hasScreen && index.hasVideoProjectorFor(plan.source);
            plan.checkedRevision = index.layoutRevision();
        }
        return true;
    }

    /** 进度有变或需要应答时推送。保留选择随玩家存档，重连沿用。 */
    private static void sendStatus(ServerPlayer player, SpeakerDeployment plan, int requestId) {
        int mask = plan.mask();
        if (mask != plan.sentMask || requestId != 0) {
            boolean awaitingChoice = mask == plan.preset.fullMask() && !plan.guidanceKept;
            PacketDistributor.sendToPlayer(player,
                    new SpeakerDeploymentStatus(plan.dimension, plan.source, plan.preset.id, mask, false, requestId, awaitingChoice));
            plan.sentMask = mask;
        }
    }

    /** 保存到死亡重生时也会被原版加载器复制的玩家数据。 */
    private static void persist(ServerPlayer player, SpeakerDeployment plan) {
        var data = player.getPersistentData();
        var kept = data.getCompoundOrEmpty(Player.PERSISTED_NBT_TAG);
        kept.put(SAVE_KEY, plan.save());
        data.put(Player.PERSISTED_NBT_TAG, kept);
    }

    /** 结束对该音源的观察，玩家已经摆好的音响继续使用各自的设置。 */
    private static void stop(ServerPlayer player, SpeakerDeployment plan, int requestId) {
        ACTIVE.remove(player);
        player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).ifPresent(tag -> tag.remove(SAVE_KEY));
        PacketDistributor.sendToPlayer(
                player, new SpeakerDeploymentStatus(plan.dimension, plan.source, "", 0, false, requestId, false));
    }

    /** 重新连接或更换玩家实体后恢复端点身份，首次推送前核对当前世界。 */
    private static void restore(Player player) {
        if (!(player instanceof ServerPlayer serverPlayer))
            return;
        var saved = player.getPersistentData().getCompoundOrEmpty(Player.PERSISTED_NBT_TAG).getCompound(SAVE_KEY);
        var plan = saved.map(SpeakerDeployment::load).orElse(null);
        if (plan != null) {
            ACTIVE.put(serverPlayer, plan);
            sync(serverPlayer, plan, 0);
        }
    }

    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        restore(event.getEntity());
    }
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        SpeakerCalibrationService.clear(event.getEntity());
        restore(event.getEntity());
    }
    public static void changeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        SpeakerCalibrationService.clear(event.getEntity());
        restore(event.getEntity());
    }
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        SpeakerCalibrationService.clear(event.getEntity());
        ACTIVE.remove(event.getEntity());
    }

    /** 同一刻多位玩家布置同一音源时，每次分配都会看到上一次已提交的端点。 */
    public static void tick(ServerTickEvent.Post event) {
        if (!PLACEMENTS.isEmpty()) {
            var pending = List.copyOf(PLACEMENTS);
            PLACEMENTS.clear();
            pending.forEach(Runnable::run);
        }
        if (!ACTIVE.isEmpty()) {
            for (var player : event.getServer().getPlayerList().getPlayers()) {
                var plan = ACTIVE.get(player);
                if (plan != null)
                    sync(player, plan, 0);
            }
        }
    }

    public static void shutdown(ServerStoppingEvent event) {
        PLACEMENTS.clear();
        SpeakerCalibrationService.shutdown();
        ACTIVE.clear();
    }
}
