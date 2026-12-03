package com.zhongbai233.net_music_can_play_bili.blockentity;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/** 投影仪的绑定由服务端维护。区块未加载或方块实体尚未创建时保留绑定。 */
public interface ProjectorSourceBinding {
    @Nullable BlockPos getLinkedTurntablePos();
    boolean acceptsSource(BlockState state);
    void unlink();

    /** 只为已绑定的投影仪安排检查。区块卸载时原版会随区块保存计划刻。 */
    default void scheduleSourceCheck(BlockEntity projector) {
        if (getLinkedTurntablePos() != null && projector.getLevel() instanceof ServerLevel level) {
            level.scheduleTick(projector.getBlockPos(), projector.getBlockState().getBlock(), 40);
        }
    }

    /** 音源区块已加载且该格已换成其他方块时才通知客户端解绑。 */
    static void checkSource(ServerLevel level, BlockPos pos) {
        var entity = level.getBlockEntity(pos);
        if (!(entity instanceof ProjectorSourceBinding projector)) return;
        BlockPos target = projector.getLinkedTurntablePos();
        if (target == null) return;
        if (level.hasChunkAt(target) && !projector.acceptsSource(level.getBlockState(target))) {
            projector.unlink();
        } else {
            projector.scheduleSourceCheck(entity);
        }
    }
}
