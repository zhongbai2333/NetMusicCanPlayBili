package com.zhongbai233.net_music_can_play_bili.client.renderer.item;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/**
 * 手持设备正面屏幕的 UV 区域在模型坐标中的宽、高和深度。MP4 的竖屏和 PAD 的横屏
 * 分别与对应的交互画面中心对齐。手持装备的其他视角使用物品模型自己的显示变换。
 */
enum HandheldDeviceModel {
    MP4(7, 12, 8, 12),
    // Pad 的屏幕开口占 13×8 个贴图像素。厚度沿用原手持比例，独立于上下边框的尺寸。
    PAD(13, 8, 7, 6F * 13 / 11);

    private final ItemStackRenderState model = new ItemStackRenderState();
    private final float glassWidth;
    private final float glassHeight;
    private final float frontZ;
    private final float depthReferenceHeight;

    HandheldDeviceModel(float glassWidth, float glassHeight, float frontZ, float depthReferenceHeight) {
        this.glassWidth = glassWidth;
        this.glassHeight = glassHeight;
        this.frontZ = frontZ;
        this.depthReferenceHeight = depthReferenceHeight;
    }

    void submit(AbstractClientPlayer player, ItemStack stack, PoseStack pose, SubmitNodeCollector collector,
            int light, float screenWidth, float screenHeight, float screenFaceZ) {
        Minecraft.getInstance().getItemModelResolver().updateForLiving(model, stack, ItemDisplayContext.NONE, player);
        pose.pushPose();
        alignWithScreen(pose, screenWidth, screenHeight, screenFaceZ);
        model.submit(pose, collector, light, OverlayTexture.NO_OVERLAY, 0);
        pose.popPose();
    }

    /** 将机身正面的开口中心对齐到指定深度，只改变机身所在的局部坐标系。 */
    void alignWithScreen(PoseStack pose, float screenWidth, float screenHeight, float screenFaceZ) {
        pose.translate(0.0F, 0.0F, screenFaceZ);
        pose.mulPose(Axis.YP.rotationDegrees(180.0F));
        pose.scale(16.0F * screenWidth / glassWidth, 16.0F * screenHeight / glassHeight,
                16.0F * screenHeight / depthReferenceHeight);
        pose.translate(0.0F, 0.0F, (8.0F - frontZ) / 16.0F);
    }
}
