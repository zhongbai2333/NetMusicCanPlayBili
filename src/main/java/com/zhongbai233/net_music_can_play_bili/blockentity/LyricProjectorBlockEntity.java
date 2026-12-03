package com.zhongbai233.net_music_can_play_bili.blockentity;

import com.zhongbai233.net_music_can_play_bili.block.ModernTurntableBlock;
import com.zhongbai233.net_music_can_play_bili.client.sync.ClientAiSubtitleRegistry;
import com.github.tartaricacid.netmusic.api.lyric.LyricRecord;
import com.zhongbai233.net_music_can_play_bili.init.ModBlockEntities;
import com.zhongbai233.net_music_can_play_bili.link.LinkHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import javax.annotation.Nullable;

public class LyricProjectorBlockEntity extends SyncedBlockEntity implements ProjectorPlacement, ProjectorSourceBinding {
    private static final String LINK_KEY = "LinkedTarget";
    private static final String PROJ_YAW = "ProjYaw";
    private static final String PROJ_PITCH = "ProjPitch";
    private static final String PROJ_SCALE = "ProjScale";
    private static final String FRAME_ASPECT = "ProjectionFrameAspect";
    private static final String PROJ_HEIGHT = "ProjHeight";
    private static final String PROJ_DISTANCE_X = "ProjDistanceX";
    private static final String PROJ_DISTANCE_Z = "ProjDistanceZ";
    private static final String PROJ_MODE = "ProjMode";
    private static final String ALLOW_AI = "AllowAi";

    @Nullable
    private BlockPos linkedTurntablePos;

    /** 水平朝向 0-360，默认朝南=180 */
    private float projectionYaw = 180.0F;
    /** 俯仰角 -90~90，默认水平=0 */
    private float projectionPitch = 0.0F;
    /** 文字缩放 0.25-3.0 */
    private float projectionScale = 1.0F;
    private float frameAspect;
    /** 投影高度（方块上方偏移）-5.0~5.0 */
    private float projectionHeight = 1.2F;
    /** 投影 X 轴偏移 -5.0~5.0 */
    private float projectionDistanceX = 0.0F;
    /** 投影 Z 轴偏移 -5.0~5.0 */
    private float projectionDistanceZ = 0.0F;
    /** 字幕显示模式：0=静态, 1=轮换(主字幕), 2=轮换(副字幕) */
    private int projectionMode;
    /** 是否允许显示 AI 字幕 */
    private boolean allowAi;

    private transient LyricRecord cachedLyricRecord;
    private transient LyricRecord cachedAiLyricRecord;
    private transient String cachedAiRawUrl;
    private transient long cachedAiBaseTick = -1;

    public LyricProjectorBlockEntity(BlockPos pos, BlockState blockState) {
        super(ModBlockEntities.LYRIC_PROJECTOR.get(), pos, blockState);
    }

    public void linkTo(BlockPos turntablePos) {
        this.linkedTurntablePos = turntablePos.immutable();
        scheduleSourceCheck(this);
        syncClientLink();
        markDirtyAndSync();
    }

    @Override
    public boolean acceptsSource(BlockState state) {
        return state.getBlock() instanceof ModernTurntableBlock;
    }

    @Override
    public void unlink() {
        this.linkedTurntablePos = null;
        this.cachedLyricRecord = null;
        syncClientLink();
        markDirtyAndSync();
    }

    @Nullable
    public BlockPos getLinkedTurntablePos() {
        return linkedTurntablePos;
    }

    public boolean isLinked() {
        return linkedTurntablePos != null;
    }

    public void cacheLyricRecord(LyricRecord record) {
        this.cachedLyricRecord = record;
    }

    @Nullable
    public LyricRecord getCachedLyricRecord() {
        return cachedLyricRecord;
    }

    @Nullable
    public LyricRecord getCachedAiLyricRecord() {
        return cachedAiLyricRecord;
    }

    public void setCachedAiLyricRecord(@Nullable LyricRecord record, String rawUrl) {
        this.cachedAiLyricRecord = record;
        this.cachedAiRawUrl = rawUrl;
        this.cachedAiBaseTick = -1;
    }

    public String getCachedAiRawUrl() {
        return cachedAiRawUrl;
    }

    public long getCachedAiBaseTick() {
        return cachedAiBaseTick;
    }

    public void setCachedAiBaseTick(long tick) {
        this.cachedAiBaseTick = tick;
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

    public int getProjectionMode() {
        return projectionMode;
    }

    public void setProjectionMode(int v) {
        this.projectionMode = v;
        setChanged();
    }

    public boolean getAllowAi() {
        return allowAi;
    }

    public void setAllowAi(boolean v) {
        this.allowAi = v;
        setChanged();
    }

    @Override
    public void onLoad() {
        super.onLoad();
        scheduleSourceCheck(this);
        syncClientLink();
    }

    @Override
    public void setRemoved() {
        if (level != null && level.isClientSide()) {
            ClientAiSubtitleRegistry.release(worldPosition);
            com.zhongbai233.net_music_can_play_bili.link.ClientLinkRegistry.unlink(worldPosition);
        }
        super.setRemoved();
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
        output.putInt(PROJ_MODE, projectionMode);
        output.putBoolean(ALLOW_AI, allowAi);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        this.linkedTurntablePos = LinkHelper.loadLinkFromBE(input,
                LINK_KEY + "_has", LINK_KEY + "_x", LINK_KEY + "_y", LINK_KEY + "_z");
        this.projectionYaw = input.getFloatOr(PROJ_YAW, 180.0F);
        this.projectionPitch = input.getFloatOr(PROJ_PITCH, 0.0F);
        float savedAspect = input.getFloatOr(FRAME_ASPECT, 0.0F);
        frameAspect = Float.isFinite(savedAspect) && savedAspect > 0 ? savedAspect : 0;
        this.projectionScale = input.getFloatOr(PROJ_SCALE, 1.0F);
        this.projectionHeight = input.getFloatOr(PROJ_HEIGHT, 1.2F);
        this.projectionDistanceX = input.getFloatOr(PROJ_DISTANCE_X, 0.0F);
        this.projectionDistanceZ = input.getFloatOr(PROJ_DISTANCE_Z, 0.0F);
        this.projectionMode = input.getIntOr(PROJ_MODE, 0);
        this.allowAi = input.getBooleanOr(ALLOW_AI, false);
        scheduleSourceCheck(this);
        syncClientLink();
    }

    private void syncClientLink() {
        if (level == null || !level.isClientSide()) {
            return;
        }
        com.zhongbai233.net_music_can_play_bili.link.ClientLinkRegistry.unlink(worldPosition);
        if (linkedTurntablePos != null) {
            com.zhongbai233.net_music_can_play_bili.link.ClientLinkRegistry.linkSubtitleProjector(
                    worldPosition, linkedTurntablePos);
        }
    }

    @Override
    protected void collectImplicitComponents(DataComponentMap.Builder components) {
        super.collectImplicitComponents(components);
        if (linkedTurntablePos != null) {
            components.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
    }

}
