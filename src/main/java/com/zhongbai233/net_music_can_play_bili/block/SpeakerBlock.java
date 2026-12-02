package com.zhongbai233.net_music_can_play_bili.block;

import com.mojang.serialization.MapCodec;
import com.zhongbai233.net_music_can_play_bili.blockentity.PlaybackAudioSource;
import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.client.SpeakerClient;
import com.zhongbai233.net_music_can_play_bili.init.ModBlockEntities;
import com.zhongbai233.net_music_can_play_bili.link.LinkHelper;
import com.zhongbai233.net_music_can_play_bili.server.SpeakerDeploymentService;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import com.zhongbai233.net_music_can_play_bili.link.AudioLinkIndex;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.Vec3;

/**
 * 音响方块 — 接收唱片机音频并在本方块位置播放
 */
public class SpeakerBlock extends Block implements EntityBlock {
    public static final BooleanProperty ACTIVATED = BooleanProperty.create("activated");
    public static final EnumProperty<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final EnumProperty<AttachFace> MOUNT = BlockStateProperties.ATTACH_FACE;
    public static final BooleanProperty MIRRORED = BooleanProperty.create("mirrored");
    private static final MapCodec<SpeakerBlock> CODEC = simpleCodec(SpeakerBlock::new);

    public SpeakerBlock(Identifier id) {
        this(BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .sound(SoundType.WOOD)
                .strength(2.0F)
                .lightLevel(state -> state.getValue(ACTIVATED) ? 10 : 0)
                .noOcclusion());
    }

    public SpeakerBlock(Properties properties) {
        super(properties.dynamicShape());
        registerDefaultState(stateDefinition.any()
                .setValue(ACTIVATED, false)
                .setValue(FACING, Direction.NORTH)
                .setValue(MOUNT, AttachFace.FLOOR).setValue(MIRRORED, false));
    }

    @Override
    protected MapCodec<SpeakerBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(ACTIVATED, FACING, MOUNT, MIRRORED);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        Direction side = ctx.getClickedFace();
        AttachFace mount = switch (side) {
            case UP -> AttachFace.FLOOR;
            case DOWN -> AttachFace.CEILING;
            default -> AttachFace.WALL;
        };
        return defaultBlockState().setValue(MOUNT, mount)
                .setValue(FACING, mount == AttachFace.WALL ? side.getOpposite() : ctx.getHorizontalDirection());
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        if (mirror == Mirror.NONE) return state;
        return state.setValue(FACING, mirror.mirror(state.getValue(FACING))).cycle(MIRRORED);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new SpeakerBlockEntity(pos, state);
    }

    /** 音箱模型由区块网格绘制；在客户端分四个 tick 更新指示灯，转头无需重建方块状态。 */
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (!level.isClientSide() || type != ModBlockEntities.SPEAKER.get()) return null;
        return (world, pos, current, entity) -> {
            if (((world.getGameTime() + pos.getX() + pos.getY() + pos.getZ()) & 3) != 0) return;
            BlockPos linked = ((SpeakerBlockEntity) entity).getLinkedTurntablePos();
            boolean active = linked != null && world.getBlockEntity(linked) instanceof PlaybackAudioSource source
                    && source.isPlaying();
            if (current.getValue(ACTIVATED) != active) {
                world.setBlock(pos, current.setValue(ACTIVATED, active), Block.UPDATE_CLIENTS);
            }
        };
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        var aim = level.getBlockEntity(pos) instanceof SpeakerBlockEntity speaker ? speaker.getAim() : null;
        return SpeakerShape.forPose(SpeakerPose.of(state, aim));
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide()) {
            if (placer != null && !stack.has(DataComponents.BLOCK_ENTITY_DATA)
                    && level.getBlockEntity(pos) instanceof SpeakerBlockEntity speaker) {
                Vec3 target = placer.getEyePosition().subtract(Vec3.atLowerCornerOf(pos));
                if (state.getValue(MOUNT) == AttachFace.FLOOR) target = new Vec3(target.x, 9 / 16.0, target.z);
                speaker.aimAt(target);
            }
            applyLinkedPosition(level, pos, stack, placer);
            if (placer instanceof ServerPlayer player && level.getBlockEntity(pos) instanceof SpeakerBlockEntity speaker)
                SpeakerDeploymentService.placed(player, speaker);
        }
    }

    private static void applyLinkedPosition(Level level, BlockPos pos, ItemStack stack, LivingEntity placer) {
        BlockPos linkedPos = LinkHelper.readLinkFromItem(stack);
        if (linkedPos == null)
            return;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof SpeakerBlockEntity speaker) {
            speaker.linkTo(linkedPos);
            if (!(placer instanceof Player player) || !player.isCreative()) {
                LinkHelper.clearLinkFromItem(stack);
            }
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
            BlockHitResult hitResult) {
        if (!player.mayBuild()) {
            return InteractionResult.PASS;
        }
        if (player.isSecondaryUseActive() && player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty()) {
            if (!level.isClientSide() && level.getBlockEntity(pos) instanceof SpeakerBlockEntity speaker) {
                speaker.aimAt(player.getEyePosition().subtract(Vec3.atLowerCornerOf(pos)));
            }
        } else if (level.isClientSide()) {
            SpeakerClient.openScreen(pos);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos,
            boolean movedByPiston) {
        AudioLinkIndex.removeSpeakerEndpoint(level, null, pos);
        super.affectNeighborsAfterRemoval(state, level, pos, movedByPiston);
    }
}
