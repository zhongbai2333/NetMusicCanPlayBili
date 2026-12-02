package com.zhongbai233.net_music_can_play_bili.block;

import com.zhongbai233.net_music_can_play_bili.media.audio.SpeakerDirectivity;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/** 音箱在方块内的安装面、原有放置朝向，以及相对安装座的水平角和仰角（度）。 */
public record SpeakerPose(AttachFace mount, Direction facing, float yaw, float pitch) {
    /** 将存档中的局部角度转换到当前结构的朝向。旧音箱默认正立，网罩朝向保存朝向的反面。 */
    public static SpeakerPose of(BlockState state, @Nullable Vec2 angles) {
        AttachFace mount = state.getValue(SpeakerBlock.MOUNT);
        float yaw = angles == null ? 0 : angles.x;
        float pitch = angles == null ? (mount == AttachFace.CEILING ? 90 : 0) : angles.y;
        return new SpeakerPose(mount, state.getValue(SpeakerBlock.FACING),
                state.getValue(SpeakerBlock.MIRRORED) ? -yaw : yaw, pitch);
    }

    /** 从方块局部坐标中的目标点反算两根轴的角度；正上、正下沿用原来的水平角。 */
    public Vec2 aimAt(Vec3 point, boolean mirrored) {
        Vector3f target = bearingTransform().invertAffine().transformPosition(point.toVector3f())
                .sub(0.5f, 9 / 16f, 0.5f);
        float horizontal = (float) Math.hypot(target.x, target.z);
        float azimuth = horizontal < 0.00001f ? yaw : (float) Math.toDegrees(Math.atan2(-target.x, -target.z));
        float elevation = target.lengthSquared() < 1e-10f ? pitch : (float) Math.toDegrees(Math.atan2(target.y, horizontal));
        return new Vec2(Mth.wrapDegrees(mirrored ? -azimuth : azimuth), elevation);
    }

    /** 确定转架的竖轴。墙面托臂将轴承托平，吊装底座则位于叉架上方。 */
    public Matrix4f bearingTransform() {
        Matrix4f frame = new Matrix4f().translation(0.5f, 0.5f, 0.5f)
                .rotateY((float) Math.toRadians(-facing.toYRot()));
        if (mount == AttachFace.CEILING) frame.rotateZ((float) Math.PI);
        return frame.translate(-0.5f, -0.5f, -0.5f);
    }

    /** 网罩正面和两枚轴销的连线都随箱体转动，供本地播放与远程端点共用。 */
    public int emissionDirection() {
        Matrix4f frame = headTransform();
        return SpeakerDirectivity.pack(frame.transformDirection(new Vector3f(0, 0, -1)),
                frame.transformDirection(new Vector3f(1, 0, 0)));
    }

    /** 壁装底板竖贴在墙上，由下方的托臂连接到水平轴承。 */
    public Matrix4f mountTransform() {
        Matrix4f frame = bearingTransform();
        if (mount == AttachFace.WALL) {
            frame.translate(0.5f, 3 / 16f, 0.5f).rotateX((float) (-Math.PI / 2)).translate(-0.5f, -0.5f, -0.5f);
        }
        return frame;
    }

    /** 叉架沿底盘中心的竖轴转动。 */
    public Matrix4f yokeTransform() {
        return bearingTransform().translate(0.5f, 0, 0.5f)
                .rotateY((float) Math.toRadians(yaw)).translate(-0.5f, 0, -0.5f);
    }

    /** 箱体在叉架的两枚轴销之间转动，支臂留在叉架上。 */
    public Matrix4f headTransform() {
        Matrix4f frame = yokeTransform().translate(0.5f, 9 / 16f, 0.5f).rotateX((float) Math.toRadians(pitch));
        if (mount == AttachFace.CEILING) frame.rotateZ((float) Math.PI);
        return frame.translate(-0.5f, -9 / 16f, -0.5f);
    }
}
