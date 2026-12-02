package com.zhongbai233.net_music_can_play_bili.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.zhongbai233.net_music_can_play_bili.NetMusicCanPlayBili;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.BlockModelRenderState;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.standalone.SimpleUnbakedStandaloneModel;
import net.neoforged.neoforge.client.model.standalone.StandaloneModelKey;

/**
 * 客户端投影镜组。VIDEO 使用蓝色取景框，LYRIC 使用紫色字幕条。两者共用底座的转轴位置，
 * 各自保留待机和激活的烘焙模型，重新加载资源时由模型管理器更新。镜头使用投影中心的相对
 * 坐标跟踪目标，玩家视角和画面自身的旋转不会影响镜头。
 */
public enum ProjectorLens {
    VIDEO("video_projector"),
    LYRIC("lyric_projector");

    /** 镜片中心距方块底面的高度，与两个模型的光轴原点一致。 */
    private static final float PIVOT_HEIGHT = 7.0F / 16.0F;
    private final Identifier yokeModel;
    private final Identifier parkedModel;
    private final Identifier activeModel;
    private final StandaloneModelKey<BlockStateModelPart> parkedKey;
    private final StandaloneModelKey<BlockStateModelPart> activeKey;
    private final StandaloneModelKey<BlockStateModelPart> yokeKey;

    ProjectorLens(String projector) {
        yokeModel = Identifier.fromNamespaceAndPath(NetMusicCanPlayBili.MODID, "block/" + projector + "_yoke");
        parkedModel = Identifier.fromNamespaceAndPath(NetMusicCanPlayBili.MODID, "block/" + projector + "_head");
        activeModel = Identifier.fromNamespaceAndPath(NetMusicCanPlayBili.MODID, "block/" + projector + "_activated");
        parkedKey = new StandaloneModelKey<>(parkedModel::toString);
        activeKey = new StandaloneModelKey<>(activeModel::toString);
        yokeKey = new StandaloneModelKey<>(yokeModel::toString);
    }

    /** 将两种状态的镜组和动画贴图一起烘焙到方块图集。 */
    public static void registerModels(ModelEvent.RegisterStandalone event) {
        for (ProjectorLens lens : values()) {
            event.register(lens.yokeKey, SimpleUnbakedStandaloneModel.simpleModelWrapper(lens.yokeModel));
            event.register(lens.parkedKey, SimpleUnbakedStandaloneModel.simpleModelWrapper(lens.parkedModel));
            event.register(lens.activeKey, SimpleUnbakedStandaloneModel.simpleModelWrapper(lens.activeModel));
        }
    }

    /** 使用世界光照绘制镜组，浮在镜片上方的图案由模型单独指定亮度。 */
    void submit(boolean active, double offsetX, double height, double offsetZ, int light,
            PoseStack pose, SubmitNodeCollector collector) {
        var models = Minecraft.getInstance().getModelManager();
        Aim aim = aim(active, offsetX, height, offsetZ);
        pose.pushPose();
        aim.swivel(pose);
        collector.submitBlockModel(pose, Sheets.cutoutBlockSheet(), List.of(models.getStandaloneModel(yokeKey)),
                BlockModelRenderState.EMPTY_TINTS, light, OverlayTexture.NO_OVERLAY, 0);
        aim.tiltLens(pose);
        collector.submitBlockModel(pose, Sheets.cutoutBlockSheet(), List.of(models.getStandaloneModel(active ? activeKey : parkedKey)),
                BlockModelRenderState.EMPTY_TINTS, light, OverlayTexture.NO_OVERLAY, 0);
        pose.popPose();
    }

    /** 将模型局部的 +Y 光轴指向实际投影锚点。目标与镜心重合时沿用停放角度。 */
    static Aim aim(boolean active, double offsetX, double height, double offsetZ) {
        double dy = height - PIVOT_HEIGHT;
        double horizontal = Math.hypot(offsetX, offsetZ);
        if (active && Double.isFinite(horizontal) && Double.isFinite(dy) && (horizontal > 0 || dy != 0)) {
            return new Aim(horizontal > 0 ? (float) Math.atan2(-offsetX, -offsetZ) : 0,
                    (float) -Math.atan2(horizontal, dy));
        }
        return new Aim(0, (float) Math.toRadians(-22.5));
    }

    /** 叉架绕立轴转向，镜组绕叉架两侧的轴销俯仰，两个角度均为弧度。 */
    record Aim(float yaw, float tilt) {
        void swivel(PoseStack pose) {
            pose.rotateAround(Axis.YP.rotation(yaw), 0.5F, PIVOT_HEIGHT, 0.5F);
        }

        void tiltLens(PoseStack pose) {
            pose.rotateAround(Axis.XP.rotation(tilt), 0.5F, PIVOT_HEIGHT, 0.5F);
        }
    }
}
