package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.blockentity.ModernTurntableBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.LiveStreamerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.VideoProjectorBlockEntity;
import com.zhongbai233.net_music_can_play_bili.client.ModernTurntableVideoClient;
import com.zhongbai233.net_music_can_play_bili.client.renderer.video.VideoBillboardPreview;
import com.zhongbai233.net_music_can_play_bili.client.renderer.video.VideoFallbackReason;
import com.zhongbai233.net_music_can_play_bili.network.VideoProjectorConfigPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;

public class VideoProjectorScreen extends ProjectorPlacementScreen {
    private static final int[] QUALITY_VALUES = { 127, 120, 116, 112, 80, 64, 32, 16 };
    private static final List<String> QUALITY_LABELS = List.of(
            "8K", "4K", "1080p60", "1080p+", "1080p", "720p", "480p", "360p");

    public VideoProjectorScreen(BlockPos pos) {
        super(Component.translatable("block.net_music_can_play_bili.video_projector"), pos);
    }

    @Override
    protected void buildWidgets() {
        VideoProjectorBlockEntity be = getProjectorBE();
        if (be == null) {
            return;
        }
        addPlacementControls(be, 1.8F);
        if (fineTune) {
            return;
        }
        int sliderX = boxX() + PAD + 54, rowY = boxY() + 108;
        int resetX = sliderX + SLIDER_W + 4 + VAL_W + 3;
        ConfigSlider brightnessS = addConfigSlider(sliderX, rowY, 0.0F, 100.0F,
                be.getProjectionBrightness() * 100.0F, v -> {
                    if (Float.isFinite(v)) {
                        be.setProjectionBrightness(v / 100.0F);
                        dirty = true;
                    }
                });
        addResetButton(resetX, rowY, 100.0F, brightnessS);
        addRenderableWidget(new BlackGoldButton(sliderX, rowY + 30, SLIDER_W, SLIDER_H,
                Component.literal(QUALITY_LABELS.get(qualityIndex(be.getPreferredQuality()))), button -> {
                    int next = (qualityIndex(be.getPreferredQuality()) + 1) % QUALITY_VALUES.length;
                    be.setPreferredQuality(QUALITY_VALUES[next]);
                    button.setMessage(Component.literal(QUALITY_LABELS.get(next)));
                    dirty = true;
                    onSave();
                    ModernTurntableVideoClient.refreshProjector(blockPos);
                }, GOLD));
    }

    @Override
    protected void onSave() {
        VideoProjectorBlockEntity be = getProjectorBE();
        if (dirty && be != null && minecraft.getConnection() != null) {
            sendConfigToServer(be);
            dirty = false;
        }
    }

    private void sendConfigToServer(VideoProjectorBlockEntity be) {
        if (minecraft != null && minecraft.getConnection() != null) {
            minecraft.getConnection().send(new VideoProjectorConfigPacket(
                    blockPos,
                    be.getProjectionYaw(), be.getProjectionPitch(), be.getProjectionScale(),
                    be.getProjectionHeight(), be.getProjectionDistanceX(), be.getProjectionDistanceZ(),
                    be.getProjectionBrightness(), be.getPreferredQuality()));
        }
    }

    @Override
    protected void drawContent(GuiGraphicsExtractor g, int bx, int by, int mx, int my) {
        if (fineTune) {
            drawAdjustmentLabels(g);
            return;
        }
        drawLinkInfo(g, bx, by);
        g.centeredText(font, Component.translatable("gui.net_music_can_play_bili.frame.brightness"), bx + PAD + 25, by + 114, TEXT_SECONDARY);
        g.centeredText(font, Component.translatable("gui.net_music_can_play_bili.frame.quality"), bx + PAD + 25, by + 144, TEXT_SECONDARY);
        drawFrameSize(g, getProjectorBE());
    }

    private VideoProjectorBlockEntity getProjectorBE() {
        if (minecraft == null || minecraft.level == null)
            return null;
        BlockEntity be = minecraft.level.getBlockEntity(blockPos);
        return be instanceof VideoProjectorBlockEntity p ? p : null;
    }

    private void drawLinkInfo(GuiGraphicsExtractor g, int bx, int by) {
        int cx = bx + BOX_W / 2, iy = by + HEADER_H + 10;
        var level = Minecraft.getInstance().level;
        if (level == null)
            return;
        BlockEntity be = level.getBlockEntity(blockPos);
        if (!(be instanceof VideoProjectorBlockEntity p))
            return;
        BlockPos linked = p.getLinkedTurntablePos();
        if (linked == null) {
            g.centeredText(font, Component.literal("未连接"), cx, iy, TEXT_DIM);
            return;
        }
        String info = String.format("已连接 (%d,%d,%d)",
                linked.getX(), linked.getY(), linked.getZ());
        if (level.getBlockEntity(linked) instanceof ModernTurntableBlockEntity t
                && !t.getSongName().isBlank()) {
            String s = t.getSongName();
            info = s.length() > 26 ? s.substring(0, 24) + ".." : s;
        } else if (level.getBlockEntity(
                linked) instanceof LiveStreamerBlockEntity live
                && !live.getRoomId().isEmpty()) {
            info = "B站直播 " + live.getRoomId();
        }
        g.centeredText(font, Component.literal(info), cx, iy, GOLD);

        VideoBillboardPreview.VideoStatus status = VideoBillboardPreview.getStatusForProjector(blockPos);
        String playbackInfo;
        if (status.active()) {
            playbackInfo = String.format("当前播放：%dx%d @ %dfps%s",
                    status.width(), status.height(), status.fps(), status.synced() ? " · 同步中" : "");
        } else {
            playbackInfo = "当前播放：无";
        }
        g.centeredText(font, Component.literal(playbackInfo), cx, iy + 12, TEXT_DIM);
        if (status.active() && status.actualQuality() > 0) {
            String backend = status.backend().length() > 18
                    ? status.backend().substring(0, 18) + "…" : status.backend();
            String fallback = status.fallbackReason().isBlank() ? ""
                    : " · " + fallbackLabel(status.fallbackReason());
            String actualInfo = "请求Q" + status.requestedQuality() + " → 实际Q" + status.actualQuality()
                    + " · " + status.codecLabel() + " · " + backend + fallback;
            g.centeredText(font, Component.literal(actualInfo), cx, iy + 24, TEXT_DIM);
        }
    }

    private static String fallbackLabel(String reason) {
        return VideoFallbackReason.userLabel(reason);
    }

    private static int qualityIndex(int quality) {
        for (int i = 0; i < QUALITY_VALUES.length; i++) {
            if (QUALITY_VALUES[i] == quality) {
                return i;
            }
        }
        return 0;
    }
}
