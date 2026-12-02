package com.zhongbai233.net_music_can_play_bili.mixin;

import com.zhongbai233.net_music_can_play_bili.client.audio.ClientAudioOutputRegistry;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 监听客户端世界已经生效的状态变更，包括本地预测、门和活塞。 */
@Mixin(ClientLevel.class)
abstract class ClientLevelAcousticsMixin {
    @Inject(method = "setBlocksDirty", at = @At("TAIL"))
    private void invalidateSpeakerSurfaces(BlockPos pos, BlockState previous, BlockState current, CallbackInfo ci) {
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        ClientAudioOutputRegistry.invalidateReflectionGeometry((ClientLevel) (Object) this, x, y, z, x, y, z);
    }
}
