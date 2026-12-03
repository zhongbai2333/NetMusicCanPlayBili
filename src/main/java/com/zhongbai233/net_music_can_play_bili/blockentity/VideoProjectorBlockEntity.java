package com.zhongbai233.net_music_can_play_bili.blockentity;

import com.zhongbai233.net_music_can_play_bili.block.ModernTurntableBlock;
import com.zhongbai233.net_music_can_play_bili.block.LiveStreamerBlock;
import com.zhongbai233.net_music_can_play_bili.init.ModBlockEntities;
import com.zhongbai233.net_music_can_play_bili.link.AudioLinkIndex;
import com.zhongbai233.net_music_can_play_bili.link.AudioPlaybackIndexSavedData;
import net.minecraft.server.TickTask;
import com.zhongbai233.net_music_can_play_bili.link.LinkHelper;
import com.zhongbai233.net_music_can_play_bili.media.VideoSurfaceBrightness;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import javax.annotation.Nullable;

/**
 * 视频投影仪方块实体
 */
public class VideoProjectorBlockEntity extends SyncedBlockEntity implements ProjectorPlacement, ProjectorSourceBinding {
    private static final String LINK_KEY = "LinkedTarget";
    private static final String PROJ_YAW = "ProjYaw";
    private static final String PROJ_PITCH = "ProjPitch";
    private static final String PROJ_SCALE = "ProjScale";
    private static final String FRAME_ASPECT = "ProjectionFrameAspect";
    private static final String PROJ_HEIGHT = "ProjHeight";
    private static final String PROJ_DISTANCE_X = "ProjDistanceX";
    private static final String PROJ_DISTANCE_Z = "ProjDistanceZ";
    private static final String PROJ_BRIGHTNESS = "ProjBrightness";
    private static final String PREFERRED_QUALITY = "PreferredQuality";
    public static final int DEFAULT_PREFERRED_QUALITY = 116;

    @Nullable
    private BlockPos linkedTurntablePos;
    private float projectionYaw = 180.0F;
    private float projectionPitch = 0.0F;
    private float projectionScale = 1.0F;
    private float frameAspect;
    private float projectionHeight = 1.8F;
    private float projectionDistanceX = 0.0F;
    private float projectionDistanceZ = 0.0F;
    private float projectionBrightness = VideoSurfaceBrightness.DEFAULT;
    /** B站 qn：默认尝试 1080P60；实际会受登录/VIP/接口返回限制自动降级 */
    private int preferredQuality = DEFAULT_PREFERRED_QUALITY;

    public VideoProjectorBlockEntity(BlockPos pos, BlockState blockState) {
        super(ModBlockEntities.VIDEO_PROJECTOR.get(), pos, blockState);
    }

    public void linkTo(BlockPos turntablePos) {
        this.linkedTurntablePos = turntablePos.immutable();
        scheduleSourceCheck(this);
        syncServerLink();
        refreshClientLinkRegistration();
        markDirtyAndSync();
    }

    @Override
    public boolean acceptsSource(BlockState state) {
        return state.getBlock() instanceof ModernTurntableBlock || state.getBlock() instanceof LiveStreamerBlock;
    }

    @Override
    public void unlink() {
        if (level != null && level.isClientSide()) {
            com.zhongbai233.net_music_can_play_bili.link.ClientLinkRegistry.unlink(worldPosition);
        }
        this.linkedTurntablePos = null;
        syncServerLink();
        markDirtyAndSync();
    }

    private void syncServerLink() {
        if (level instanceof ServerLevel server) {
            if (linkedTurntablePos == null) AudioLinkIndex.unregisterVideoProjector(server, worldPosition);
            else AudioLinkIndex.registerVideoProjector(server, worldPosition, linkedTurntablePos);
            recordScreen(server, linkedTurntablePos);
        }
    }

    /** 领地等模组可以回滚原版放置。在快照事务结束后，按该格最终留下的设备更新银幕索引。 */
    private void recordScreen(ServerLevel level, @Nullable BlockPos source) {
        if (level.captureBlockSnapshots || level.restoringBlockSnapshots) {
            var server = level.getServer();
            server.schedule(new TickTask(server.getTickCount(), () -> {
                if (level.hasChunkAt(worldPosition)) {
                    var sourceAfterPlacement = level.getBlockEntity(worldPosition) instanceof VideoProjectorBlockEntity survivor
                            ? survivor.getLinkedTurntablePos() : null;
                    AudioPlaybackIndexSavedData.get(level).setVideoProjectorSource(worldPosition, sourceAfterPlacement);
                }
            }));
        } else {
            AudioPlaybackIndexSavedData.get(level).setVideoProjectorSource(worldPosition, source);
        }
    }

    @Override
    public void onLoad() {
        super.onLoad();
        scheduleSourceCheck(this);
        refreshClientLinkRegistration();
        syncServerLink();
    }

    /** 拆除时取消银幕资格。普通区块卸载只释放实时播放索引。 */
    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (level instanceof ServerLevel server)
            recordScreen(server, null);
        super.preRemoveSideEffects(pos, state);
    }

    @Nullable
    public BlockPos getLinkedTurntablePos() {
        return linkedTurntablePos;
    }

    public boolean isLinked() {
        return linkedTurntablePos != null;
    }

    public float getProjectionYaw() {
        return projectionYaw;
    }

    public void setProjectionYaw(float v) {
        this.projectionYaw = v;
        setChanged();
    }

    public float getProjectionPitch() {
        return projectionPitch;
    }

    public void setProjectionPitch(float v) {
        this.projectionPitch = v;
        setChanged();
    }

    /** 框选幕布的宽高比，零表示旧版自由投影。 */
    public float getFrameAspect() {
        return frameAspect;
    }

    /** 一次替换幕布几何，保留绑定和播放选项。 */
    public void applyFrame(ProjectionFrame frame) {
        projectionDistanceX = frame.offsetX();
        projectionHeight = frame.height();
        projectionDistanceZ = frame.offsetZ();
        projectionYaw = frame.yaw();
        projectionPitch = 0;
        projectionScale = frame.screenHeight() / ProjectionFrame.BASE_HEIGHT;
        frameAspect = frame.width() / frame.screenHeight();
        markDirtyAndSync();
    }

    /** 世界四边形的手写旋转使用与姿态矩阵相反的角度约定。 */
    public float billboardYaw() {
        return frameAspect > 0 ? -projectionYaw : projectionYaw;
    }

    /** 框选后手动微调的俯仰也要与方块实体渲染姿态一致。 */
    public float billboardPitch() {
        return frameAspect > 0 ? -projectionPitch : projectionPitch;
    }

    public float getProjectionScale() {
        return projectionScale;
    }

    public void setProjectionScale(float v) {
        this.projectionScale = v;
        setChanged();
    }

    public float getProjectionHeight() {
        return projectionHeight;
    }

    public void setProjectionHeight(float v) {
        this.projectionHeight = v;
        setChanged();
    }

    public float getProjectionDistance() {
        return projectionDistanceX;
    }

    public void setProjectionDistance(float v) {
        setProjectionDistanceX(v);
    }

    public float getProjectionDistanceX() {
        return projectionDistanceX;
    }

    public void setProjectionDistanceX(float v) {
        this.projectionDistanceX = v;
        setChanged();
    }

    public float getProjectionDistanceZ() {
        return projectionDistanceZ;
    }

    public void setProjectionDistanceZ(float v) {
        this.projectionDistanceZ = v;
        setChanged();
    }

    public float getProjectionBrightness() {
        return projectionBrightness;
    }

    public void setProjectionBrightness(float value) {
        this.projectionBrightness = VideoSurfaceBrightness.normalize(value);
        setChanged();
    }

    public int getPreferredQuality() {
        return preferredQuality;
    }

    public void setPreferredQuality(int v) {
        this.preferredQuality = v;
        setChanged();
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (level != null && level.isClientSide()) {
            com.zhongbai233.net_music_can_play_bili.link.ClientLinkRegistry.unlink(worldPosition);
            com.zhongbai233.net_music_can_play_bili.client.renderer.video.VideoBillboardPreview
                    .stopIfProjector(worldPosition);
        }
        if (level instanceof ServerLevel serverLevel) {
            AudioLinkIndex.unregisterVideoProjector(serverLevel, worldPosition);
        }
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        LinkHelper.saveLinkToBE(output, linkedTurntablePos,
                LINK_KEY + "_has", LINK_KEY + "_x", LINK_KEY + "_y", LINK_KEY + "_z");
        output.putFloat(PROJ_YAW, projectionYaw);
        output.putFloat(PROJ_PITCH, projectionPitch);
        output.putFloat(FRAME_ASPECT, frameAspect);
        output.putFloat(PROJ_SCALE, projectionScale);
        output.putFloat(PROJ_HEIGHT, projectionHeight);
        output.putFloat(PROJ_DISTANCE_X, projectionDistanceX);
        output.putFloat(PROJ_DISTANCE_Z, projectionDistanceZ);
        output.putFloat(PROJ_BRIGHTNESS, projectionBrightness);
        output.putInt(PREFERRED_QUALITY, preferredQuality);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        BlockPos oldLinkedTurntablePos = this.linkedTurntablePos;
        int oldPreferredQuality = this.preferredQuality;
        this.linkedTurntablePos = LinkHelper.loadLinkFromBE(input,
                LINK_KEY + "_has", LINK_KEY + "_x", LINK_KEY + "_y", LINK_KEY + "_z");
        this.projectionYaw = input.getFloatOr(PROJ_YAW, 180.0F);
        this.projectionPitch = input.getFloatOr(PROJ_PITCH, 0.0F);
        float savedAspect = input.getFloatOr(FRAME_ASPECT, 0.0F);
        frameAspect = Float.isFinite(savedAspect) && savedAspect > 0 ? savedAspect : 0;
        this.projectionScale = input.getFloatOr(PROJ_SCALE, 1.0F);
        this.projectionHeight = input.getFloatOr(PROJ_HEIGHT, 1.8F);
        this.projectionDistanceX = input.getFloatOr(PROJ_DISTANCE_X, 0.0F);
        this.projectionDistanceZ = input.getFloatOr(PROJ_DISTANCE_Z, 0.0F);
        this.projectionBrightness = VideoSurfaceBrightness.normalize(
                input.getFloatOr(PROJ_BRIGHTNESS, VideoSurfaceBrightness.DEFAULT));
        this.preferredQuality = input.getIntOr(PREFERRED_QUALITY, DEFAULT_PREFERRED_QUALITY);
        scheduleSourceCheck(this);
        refreshClientLinkRegistration();
        syncServerLink();
        if (level != null && level.isClientSide()
                && VideoProjectorClientRefreshPolicy.shouldRefresh(oldLinkedTurntablePos, linkedTurntablePos,
                    oldPreferredQuality, preferredQuality)) {
            // 播放开始时投影仪可能尚未放置/完成同步。客户端收到新的链接目标后必须主动唤醒
            // 视频管线，不能依赖 BER 恰好进入视锥后再做恢复；否则初次同步会以
            // “没有实时视频消费者”结束，之后整段会话都保持 video=n/a。
            com.zhongbai233.net_music_can_play_bili.client.ModernTurntableVideoClient.refreshProjector(worldPosition);
        }
    }

    @Override
    protected void collectImplicitComponents(DataComponentMap.Builder components) {
        super.collectImplicitComponents(components);
        if (linkedTurntablePos != null) {
            components.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
    }

    private void refreshClientLinkRegistration() {
        if (level != null && level.isClientSide()) {
            com.zhongbai233.net_music_can_play_bili.link.ClientLinkRegistry.unlink(worldPosition);
            if (linkedTurntablePos != null) {
                com.zhongbai233.net_music_can_play_bili.link.ClientLinkRegistry.link(worldPosition, linkedTurntablePos);
                com.mojang.logging.LogUtils.getLogger().debug("视频投影仪客户端链接注册: projector={} target={}",
                        worldPosition, linkedTurntablePos);
            }
        }
    }

}
