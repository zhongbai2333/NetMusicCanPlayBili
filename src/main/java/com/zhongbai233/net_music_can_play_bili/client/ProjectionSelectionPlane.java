package com.zhongbai233.net_music_can_play_bili.client;

import com.zhongbai233.net_music_can_play_bili.blockentity.ProjectionFrame;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** 第一角锁定的竖直平面。后续准星与同一平面求交，避免跨墙时幕布翻转。 */
public record ProjectionSelectionPlane(Vec3 origin, Vec3 normal) {
    /** 贴墙时沿水平、竖直方向吸附格点，并将面向外移以避免与墙面深度冲突。 */
    public static ProjectionSelectionPlane wall(Vec3 hit, Direction face) {
        Vec3 normal = Vec3.atLowerCornerOf(face.getUnitVec3i());
        Vec3 corner = new Vec3(normal.x == 0 ? Math.round(hit.x) : hit.x,
                Math.round(hit.y), normal.z == 0 ? Math.round(hit.z) : hit.z);
        return new ProjectionSelectionPlane(corner.add(normal.scale(1.0 / 64)), normal);
    }

    /** 空中幕朝向玩家，垂直瞄准时沿用玩家的水平朝向。 */
    public static ProjectionSelectionPlane air(Vec3 point, float playerYaw) {
        Vec3 forward = Vec3.directionFromRotation(0, playerYaw);
        return new ProjectionSelectionPlane(new Vec3(point.x, Math.round(point.y), point.z), forward.reverse());
    }

    /** 幕布从观众左侧指向右侧的水平单位向量。 */
    public Vec3 right() {
        return new Vec3(normal.z, 0, -normal.x);
    }

    /** 仅接受准星前方且在框选距离内的交点，沿幕面吸附到一格网格。 */
    public @Nullable Vec3 corner(Vec3 eye, Vec3 look) {
        double denominator = look.dot(normal);
        if (Math.abs(denominator) < 0.00001) {
            return null;
        }
        double distance = origin.subtract(eye).dot(normal) / denominator;
        if (distance <= 0 || distance > ProjectionFrame.MAX_DISTANCE) {
            return null;
        }
        Vec3 delta = eye.add(look.scale(distance)).subtract(origin);
        Vec3 right = right();
        return origin.add(right.scale(Math.round(delta.dot(right)))).add(0, Math.round(delta.y), 0);
    }

    /** 由任意对角顺序得到相同中心、尺寸和面朝方向。 */
    public ProjectionFrame frame(BlockPos projector, Vec3 opposite) {
        Vec3 center = origin.lerp(opposite, 0.5);
        Vec3 delta = opposite.subtract(origin);
        float yaw = (float) ((Math.toDegrees(Math.atan2(normal.x, normal.z)) + 360) % 360);
        return new ProjectionFrame((float) (center.x - projector.getX() - 0.5),
                (float) (center.y - projector.getY()), (float) (center.z - projector.getZ() - 0.5), yaw,
                (float) Math.abs(delta.dot(right())), (float) Math.abs(delta.y));
    }
}
