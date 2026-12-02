package com.zhongbai233.net_music_can_play_bili.blockentity;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.phys.Vec3;

/** 玩家框选的竖直幕布。中心相对投影仪底面中心，宽、高以方块为单位。 */
public record ProjectionFrame(float offsetX, float height, float offsetZ, float yaw, float width, float screenHeight) {
    public static final float BASE_HEIGHT = 1.35F;
    public static final int MAX_DISTANCE = 64;
    public static final StreamCodec<RegistryFriendlyByteBuf, ProjectionFrame> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.FLOAT, ProjectionFrame::offsetX, ByteBufCodecs.FLOAT, ProjectionFrame::height,
            ByteBufCodecs.FLOAT, ProjectionFrame::offsetZ, ByteBufCodecs.FLOAT, ProjectionFrame::yaw,
            ByteBufCodecs.FLOAT, ProjectionFrame::width, ByteBufCodecs.FLOAT, ProjectionFrame::screenHeight,
            ProjectionFrame::new);

    /** 服务端与预览使用相同的尺寸和距离限制，非有限值也会被拒绝。 */
    public boolean isValid() {
        return width >= 1 && width <= MAX_DISTANCE && screenHeight >= 1 && screenHeight <= MAX_DISTANCE
                && offsetX * offsetX + height * height + offsetZ * offsetZ <= MAX_DISTANCE * MAX_DISTANCE
                && Float.isFinite(yaw) && Math.abs(yaw) <= 360;
    }

    /** 玩家移动到幕布另一侧后仍可提交，但至少一个角必须能从当下眼位瞄准。 */
    public boolean cornerWithinReach(BlockPos projector, Vec3 eye) {
        Vec3 delta = eye.subtract(projector.getX() + 0.5 + offsetX, projector.getY() + height,
                projector.getZ() + 0.5 + offsetZ);
        double angle = Math.toRadians(yaw);
        double normal = delta.x * Math.sin(angle) + delta.z * Math.cos(angle);
        double side = Math.abs(delta.x * Math.cos(angle) - delta.z * Math.sin(angle)) - width / 2;
        double vertical = Math.abs(delta.y) - screenHeight / 2;
        // 一格误差容纳服务端玩家移动与客户端准星取样之间的一次同步。
        return normal * normal + side * side + vertical * vertical <= (MAX_DISTANCE + 1) * (MAX_DISTANCE + 1);
    }

    /** 等比放入幕布。旧投影仪的幕布比例为零，继续用片源决定宽度。 */
    public static float fittedScale(float scale, float frameAspect, double contentAspect) {
        return Math.abs(scale) * (frameAspect > 0 && contentAspect > frameAspect
                ? (float) (frameAspect / contentAspect) : 1);
    }
}
