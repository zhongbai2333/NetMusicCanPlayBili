package com.zhongbai233.net_music_can_play_bili.blockentity;

import com.zhongbai233.net_music_can_play_bili.block.SpeakerBlock;
import com.zhongbai233.net_music_can_play_bili.block.SpeakerPose;
import com.zhongbai233.net_music_can_play_bili.client.audio.ClientAudioOutputRegistry;
import com.zhongbai233.net_music_can_play_bili.media.audio.SeatCalibration;
import com.zhongbai233.net_music_can_play_bili.init.ModBlockEntities;
import com.zhongbai233.net_music_can_play_bili.init.ModBlocks;
import com.zhongbai233.net_music_can_play_bili.link.AudioLinkIndex;
import com.zhongbai233.net_music_can_play_bili.link.LinkHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.model.data.ModelData;
import net.neoforged.neoforge.model.data.ModelProperty;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * 音响方块实体 — 将唱片机音频重定向到本方块位置输出，支持 7.1.4 声道选择
 */
public class SpeakerBlockEntity extends SyncedBlockEntity {
    private static final String LINK_KEY = "LinkedTarget";
    private static final String CHANNEL_INDEX = "ChannelIndex";
    private static final String VOLUME = "Volume";
    private static final String AUTO_MIX_JOC = "AutoMixJoc";
    private static final String ENDPOINT_ID = "AudioEndpointId";
    private static final String ENDPOINT_REVISION = "AudioEndpointRevision";
    public static final ModelProperty<Vec2> AIM = new ModelProperty<>();

    /**
     * 声道索引：-1=无(静音), 0=L, 1=R, 2=C, 3=LFE, 4=Ls, 5=Rs, 6=Lrs, 7=Rrs, 8=Ltf, 9=Rtf,
     * 10=Ltr, 11=Rtr
     */
    /** 完整节目降混，不占用家庭影院中的任何指定声位。 */
    public static final int CH_FULL_MIX = -2;
    public static final int CH_NONE = -1;
    public static final int CH_L = 0, CH_R = 1, CH_C = 2, CH_LFE = 3;
    public static final int CH_LS = 4, CH_RS = 5, CH_LRS = 6, CH_RRS = 7;
    public static final int CH_LTF = 8, CH_RTF = 9, CH_LTR = 10, CH_RTR = 11;
    public static final int CH_COUNT = 12;
    public static final String[] CH_NAMES = { "L", "R", "C", "LFE", "Ls", "Rs", "Lrs", "Rrs", "Ltf", "Rtf", "Ltr",
            "Rtr" };

    /** 声道索引 → 位（用于 relay 内部） */
    public static int channelBit(int index) {
        return index >= 0 && index < CH_COUNT ? (1 << index) : 0;
    }

    @Nullable
    private BlockPos linkedTurntablePos;

    /** 选中的声道索引，-1=静音 */
    private int channelIndex = CH_NONE;
    /** 音量 0.0~2.0，默认 1.0 */
    private float volume = 1.0f;
    private float calibrationDb;
    private int seatDelayMicros;
    /** 是否自动融合 JOC 移动对象到音响位置 */
    private boolean autoMixJoc;
    private UUID endpointId = UUID.randomUUID();
    private long endpointRevision;
    @Nullable private volatile Vec2 aim;

    public SpeakerBlockEntity(BlockPos pos, BlockState blockState) {
        super(ModBlockEntities.SPEAKER.get(), pos, blockState);
    }

    /** 叉架水平角和箱体仰角，单位为度；旧存档使用方块本身的默认姿态。 */
    @Nullable
    public Vec2 getAim() {
        return aim;
    }

    /** 在放置或玩家手动调整时，将网罩朝向相对本格左下角的目标位置。 */
    public void aimAt(Vec3 localPoint) {
        applySeatCalibration(calibrationDb, aimFor(localPoint));
    }

    /** 根据安装面和当前叉架角度预计算局部目标的朝向，试听期间可独立调用。 */
    public Vec2 aimFor(Vec3 localPoint) {
        BlockState state = getBlockState();
        return SpeakerPose.of(state, aim).aimAt(localPoint, state.getValue(SpeakerBlock.MIRRORED));
    }

    /** 结构旋转或镜像可以只更新方块状态；播放指示灯切换无需重算网罩方向。 */
    @Override
    @SuppressWarnings("deprecation")
    public void setBlockState(BlockState state) {
        var previous = getBlockState();
        super.setBlockState(state);
        if (level == null || linkedTurntablePos == null || previous == state
                || previous.getValue(SpeakerBlock.FACING) == state.getValue(SpeakerBlock.FACING)
                && previous.getValue(SpeakerBlock.MOUNT) == state.getValue(SpeakerBlock.MOUNT)
                && previous.getValue(SpeakerBlock.MIRRORED) == state.getValue(SpeakerBlock.MIRRORED)) return;
        if (level.isClientSide()) {
            syncAudioOverride();
        } else {
            endpointRevision++;
            syncServerEndpoint();
            setChanged();
        }
    }

    private int emissionDirection() {
        return SpeakerPose.of(getBlockState(), aim).emissionDirection();
    }

    @Override
    public ModelData getModelData() {
        Vec2 current = aim;
        return current == null ? ModelData.EMPTY : ModelData.of(AIM, current);
    }

    public void linkTo(BlockPos turntablePos) {
        if (!turntablePos.equals(linkedTurntablePos)) clearSeatSettings();
        this.linkedTurntablePos = turntablePos.immutable();
        endpointRevision++;
        syncServerEndpoint();
        markDirtyAndSync();
    }

    /** 预设一次提交声道和音源，客户端只收到最终配置。 */
    public void configureForDeployment(BlockPos source, int channel) {
        if (channelIndex != normalizeChannel(channel)) clearSeatSettings();
        this.channelIndex = normalizeChannel(channel);
        linkTo(source);
    }

    /** 清理真正被替换的音响，包括未请求邻居更新的方块操作。区块正常卸载不调用此方法。 */
    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (level instanceof ServerLevel server && isLinked()) AudioLinkIndex.removeSpeakerEndpoint(server, endpointId, pos);
        super.preRemoveSideEffects(pos, state);
    }

    public void unlink() {
        if (level instanceof ServerLevel serverLevel) {
            AudioLinkIndex.removeSpeakerEndpoint(serverLevel, endpointId, worldPosition);
        }
        this.linkedTurntablePos = null;
        clearSeatSettings();
        endpointRevision++;
        markDirtyAndSync();
    }

    @Nullable
    public BlockPos getLinkedTurntablePos() {
        return linkedTurntablePos;
    }

    public boolean isLinked() {
        return linkedTurntablePos != null;
    }

    public int getChannelIndex() {
        return channelIndex;
    }

    private static int normalizeChannel(int index) {
        return index >= CH_FULL_MIX && index < CH_COUNT ? index : CH_NONE;
    }

    public void setChannelIndex(int v) {
        if (channelIndex != normalizeChannel(v)) clearSeatSettings();
        this.channelIndex = normalizeChannel(v);
        endpointRevision++;
        syncServerEndpoint();
        setChanged();
    }

    private void clearSeatSettings() {
        calibrationDb = 0;
        seatDelayMicros = 0;
    }

    public int getSeatDelayMicros() { return seatDelayMicros; }

    public float getCalibrationDb() {
        return calibrationDb;
    }

    public void setCalibrationDb(float value) {
        applySeatCalibration(value, null);
    }

    /** 将微调和可选的箱体角度作为一次端点更新同步给模型和听众。空角度表示保留当前摆位。 */
    public void applySeatCalibration(float value, @Nullable Vec2 nextAim) {
        applySeatCalibration(value, nextAim, seatDelayMicros);
    }

    /** 一次发布电平、朝向与本箱的参考座延时。 */
    public void applySeatCalibration(float value, @Nullable Vec2 nextAim, int delayMicros) {
        float db = SeatCalibration.clampDb(value);
        int delay = SeatCalibration.clampDelay(delayMicros);
        if (seatDelayMicros == delay && calibrationDb == db && (nextAim == null || aim != null && aim.equals(nextAim))) return;
        if (nextAim != null) aim = nextAim;
        calibrationDb = db;
        seatDelayMicros = delay;
        endpointRevision++;
        syncServerEndpoint();
        markDirtyAndSync();
    }

    public float getVolume() {
        return volume;
    }

    public void setVolume(float v) {
        this.volume = Math.clamp(v, 0.0f, 2.0f);
        endpointRevision++;
        syncServerEndpoint();
        setChanged();
    }

    public boolean isAutoMixJoc() {
        return autoMixJoc;
    }

    public void setAutoMixJoc(boolean v) {
        this.autoMixJoc = v;
        endpointRevision++;
        syncServerEndpoint();
        setChanged();
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        LinkHelper.saveLinkToBE(output, linkedTurntablePos,
                LINK_KEY + "_has", LINK_KEY + "_x", LINK_KEY + "_y", LINK_KEY + "_z");
        output.putInt(CHANNEL_INDEX, channelIndex);
        output.putFloat(VOLUME, volume);
        output.putFloat("SeatTrimDb", calibrationDb);
        output.putInt("SeatDelayMicros", seatDelayMicros);
        output.putBoolean(AUTO_MIX_JOC, autoMixJoc);
        output.putString(ENDPOINT_ID, endpointId.toString());
        output.putLong(ENDPOINT_REVISION, endpointRevision);
        if (aim != null) {
            output.putFloat("SwivelYaw", aim.x);
            output.putFloat("SwivelPitch", aim.y);
        }
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        this.linkedTurntablePos = LinkHelper.loadLinkFromBE(input,
                LINK_KEY + "_has", LINK_KEY + "_x", LINK_KEY + "_y", LINK_KEY + "_z");
        this.channelIndex = normalizeChannel(input.getIntOr(CHANNEL_INDEX, CH_NONE));
        this.volume = input.getFloatOr(VOLUME, 1.0f);
        calibrationDb = SeatCalibration.clampDb(input.getFloatOr("SeatTrimDb", 0));
        seatDelayMicros = SeatCalibration.clampDelay(input.getIntOr("SeatDelayMicros", 0));
        this.autoMixJoc = input.getBooleanOr(AUTO_MIX_JOC, false);
        UUID savedEndpointId = parseUuid(input.getStringOr(ENDPOINT_ID, ""));
        this.endpointId = savedEndpointId != null ? savedEndpointId : UUID.randomUUID();
        this.endpointRevision = Math.max(0L, input.getLongOr(ENDPOINT_REVISION, 0L));
        Vec2 previous = aim;
        float yaw = input.getFloatOr("SwivelYaw", Float.NaN);
        float pitch = input.getFloatOr("SwivelPitch", Float.NaN);
        aim = Float.isFinite(yaw) && Float.isFinite(pitch)
                ? new Vec2(Mth.wrapDegrees(yaw), Mth.clamp(pitch, -90, 90)) : null;

        if (level != null && level.isClientSide()) {
            if (previous == null ? aim != null : aim == null || !previous.equals(aim)) {
                requestModelDataUpdate();
                level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
            }
            syncAudioOverride();
        } else if (level instanceof ServerLevel && linkedTurntablePos != null) {
            syncServerEndpoint();
        }
    }

    @Override
    protected void collectImplicitComponents(DataComponentMap.Builder components) {
        super.collectImplicitComponents(components);
        if (linkedTurntablePos != null) {
            components.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        }
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel) {
            syncServerEndpoint();
        } else if (level != null && level.isClientSide()) {
            syncAudioOverride();
        }
    }

    @Override
    public void setRemoved() {
        if (level != null && level.isClientSide()) {
            boolean bindingDestroyed = !level.getBlockState(worldPosition).is(ModBlocks.SPEAKER.get());
            if (bindingDestroyed) {
                ClientAudioOutputRegistry.clearMachineOverrideForSpeaker(worldPosition);
            }
        }
        super.setRemoved();
    }

    /**
     * 客户端：根据链接状态注册/清除音频 relay，每个音响有独立的 OpenAL 管线
     */
    private void syncAudioOverride() {
        if (linkedTurntablePos == null) {
            ClientAudioOutputRegistry.clearMachineOverrideForSpeaker(worldPosition);
        } else {
            ClientAudioOutputRegistry.configurePhysicalSpeaker(worldPosition, linkedTurntablePos, channelIndex,
                    volume, autoMixJoc, 64, calibrationDb, seatDelayMicros, emissionDirection(), endpointId, endpointRevision);
        }
    }

    public UUID getEndpointId() {
        return endpointId;
    }

    private void syncServerEndpoint() {
        if (level instanceof ServerLevel serverLevel && linkedTurntablePos != null) {
            AudioLinkIndex.upsertSpeakerEndpoint(serverLevel, endpointId, worldPosition, linkedTurntablePos,
                    channelIndex, volume, autoMixJoc, 64.0F, endpointRevision, calibrationDb, emissionDirection(), seatDelayMicros);
        }
    }

    @Nullable
    private static UUID parseUuid(String value) {
        try {
            return value == null || value.isBlank() ? null : UUID.fromString(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

}
