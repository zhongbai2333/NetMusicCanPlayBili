package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.blockentity.LyricProjectorBlockEntity;
import com.zhongbai233.net_music_can_play_bili.blockentity.ModernTurntableBlockEntity;
import com.zhongbai233.net_music_can_play_bili.network.LyricProjectorConfigPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.List;

public class LyricProjectorScreen extends ProjectorPlacementScreen {

    public LyricProjectorScreen(BlockPos pos) {
        super(Component.translatable("block.net_music_can_play_bili.lyric_projector"), pos);
    }

    @Override
    protected void buildWidgets() {
        LyricProjectorBlockEntity be = getProjectorBE();
        if (be == null) {
            return;
        }
        addPlacementControls(be, 1.2F);
        if (fineTune) {
            return;
        }
        int sliderX = boxX() + PAD + 54, rowY = boxY() + 108;
        List<String> modes = List.of("static", "scroll_main", "scroll_sub");
        int mode = Math.clamp(be.getProjectionMode(), 0, modes.size() - 1);
        addRenderableWidget(new BlackGoldButton(sliderX, rowY, SLIDER_W, SLIDER_H,
                frameLabel(modes.get(mode)), button -> {
                    int next = (Math.clamp(be.getProjectionMode(), 0, modes.size() - 1) + 1) % modes.size();
                    be.setProjectionMode(next);
                    dirty = true;
                    button.setMessage(frameLabel(modes.get(next)));
                }, GOLD));
        addRenderableWidget(new BlackGoldButton(sliderX, rowY + 30, SLIDER_W, SLIDER_H,
                frameLabel(be.getAllowAi() ? "on" : "off"), button -> {
                    be.setAllowAi(!be.getAllowAi());
                    dirty = true;
                    button.setMessage(frameLabel(be.getAllowAi() ? "on" : "off"));
                }, GOLD));
    }

    @Override
    protected void onSave() {
        LyricProjectorBlockEntity be = getProjectorBE();
        if (dirty && be != null && minecraft.getConnection() != null) {
            minecraft.getConnection().send(new LyricProjectorConfigPacket(
                    blockPos,
                    be.getProjectionYaw(), be.getProjectionPitch(), be.getProjectionScale(),
                    be.getProjectionHeight(), be.getProjectionDistanceX(), be.getProjectionDistanceZ(),
                    be.getProjectionMode(),
                    be.getAllowAi()));
            dirty = false;
        }
    }

    @Override
    protected void drawContent(GuiGraphicsExtractor g, int bx, int by, int mx, int my) {
        if (fineTune) {
            drawAdjustmentLabels(g);
            return;
        }
        drawLinkInfo(g, bx, by);
        g.centeredText(font, Component.translatable("gui.net_music_can_play_bili.frame.mode"), bx + PAD + 25, by + 114, TEXT_SECONDARY);
        g.centeredText(font, Component.translatable("gui.net_music_can_play_bili.frame.ai"), bx + PAD + 25, by + 144, TEXT_SECONDARY);
        drawFrameSize(g, getProjectorBE());
    }

    private LyricProjectorBlockEntity getProjectorBE() {
        if (minecraft == null || minecraft.level == null)
            return null;
        BlockEntity be = minecraft.level.getBlockEntity(blockPos);
        return be instanceof LyricProjectorBlockEntity p ? p : null;
    }

    private void drawLinkInfo(GuiGraphicsExtractor g, int bx, int by) {
        int cx = bx + BOX_W / 2, iy = by + HEADER_H + 10;
        var level = Minecraft.getInstance().level;
        if (level == null)
            return;
        BlockEntity be = level.getBlockEntity(blockPos);
        if (!(be instanceof LyricProjectorBlockEntity p))
            return;
        BlockPos linked = p.getLinkedTurntablePos();
        if (linked == null) {
            g.centeredText(font, Component.literal("\u672a\u8fde\u63a5"), cx, iy, TEXT_DIM);
            return;
        }
        String info = String.format("\u5df2\u8fde\u63a5 (%d,%d,%d)",
                linked.getX(), linked.getY(), linked.getZ());
        if (level.getBlockEntity(linked) instanceof ModernTurntableBlockEntity t
                && !t.getSongName().isBlank()) {
            String s = t.getSongName();
            info = s.length() > 26 ? s.substring(0, 24) + ".." : s;
        }
        g.centeredText(font, Component.literal(info), cx, iy, GOLD);
    }

    private static Component frameLabel(String key) {
        return Component.translatable("gui.net_music_can_play_bili.frame." + key);
    }
}
