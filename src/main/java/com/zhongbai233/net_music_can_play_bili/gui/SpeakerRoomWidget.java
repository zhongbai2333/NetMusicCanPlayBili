package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import java.util.Arrays;
import java.util.Comparator;
import java.util.function.IntConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

/** 以面向银幕的观众为参照投影声位，绘制、鼠标命中和键盘浏览共用当前页面的声道范围。 */
final class SpeakerRoomWidget extends AbstractWidget {
    private final SpeakerRoomLayout layout;
    private final SpeakerRoomWireframe diagram = new SpeakerRoomWireframe();
    private final IntConsumer select;
    private final int[] counts;
    private final Integer[] order;
    private final Vec3[] projected = new Vec3[SpeakerBlockEntity.CH_COUNT];
    private double downX, downY;
    private boolean dragging, pressed, topOnly;
    private int selected, keyboardSeat;

    SpeakerRoomWidget(int x, int y, int width, int height, SpeakerRoomLayout layout, boolean surround,
            int selected, int[] counts, IntConsumer select) {
        super(x, y, width, height, Component.translatable("gui.net_music_can_play_bili.speaker." + (surround ? "room" : "stereo")));
        this.layout = layout;
        order = new Integer[surround ? SpeakerBlockEntity.CH_COUNT : SpeakerBlockEntity.CH_R + 1];
        this.selected = selected;
        keyboardSeat = selected >= 0 && selected < order.length ? selected : SpeakerBlockEntity.CH_L;
        this.counts = counts;
        this.select = select;
        Arrays.setAll(order, index -> index);
    }

    void resetView() {
        diagram.resetView();
    }

    void overheadView() {
        diagram.overheadView();
    }

    boolean toggleCeiling() {
        if (order.length <= SpeakerBlockEntity.CH_LTF) return false;
        topOnly = !topOnly;
        if (topOnly && keyboardSeat < SpeakerBlockEntity.CH_LTF) {
            keyboardSeat = SpeakerBlockEntity.CH_LTF;
        }
        return topOnly;
    }

    void setSelected(int channel) {
        selected = channel;
        if (channel >= 0 && channel < order.length && (!topOnly || channel >= SpeakerBlockEntity.CH_LTF)) {
            keyboardSeat = channel;
        }
    }

    static Component label(int channel) {
        if (channel < 0 || channel >= SpeakerBlockEntity.CH_COUNT) {
            return Component.translatable("gui.net_music_can_play_bili.speaker." +
                    (channel == SpeakerBlockEntity.CH_FULL_MIX ? "mono" : "unassigned"));
        }
        String code = SpeakerBlockEntity.CH_NAMES[channel];
        return Component.translatable("gui.net_music_can_play_bili.speaker.ch." + code)
                .append("  " + code);
    }

    private void projectSeats() {
        diagram.frame(getX() + width / 2.0, getY() + height / 2.0, Math.min((width - 20) / 3.05, (height - 15) / 2.85));
        for (int i = 0; i < order.length; i++) {
            Vec3 p = layout.seat(i);
            projected[i] = diagram.project(p.x, p.y, p.z);
        }
        Arrays.sort(order, Comparator.comparingDouble(i -> projected[i].z));
    }

    private int pick(double x, double y) {
        int result = -1;
        double best = 72;
        for (int i : order) {
            if (topOnly && i < SpeakerBlockEntity.CH_LTF) continue;
            Vec3 p = projected[i];
            double dx = x - p.x, dy = y - p.y;
            double distance = dx * dx + dy * dy;
            if (distance <= best) {
                best = distance;
                result = i;
            }
        }
        return result;
    }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float partialTick) {
        projectSeats();
        g.fill(getX(), getY(), getRight(), getBottom(), 0xFF15191B);
        g.outline(getX(), getY(), width, height, isFocused() ? 0xFFAF975B : 0xFF47433B);
        g.enableScissor(getX() + 1, getY() + 1, getRight() - 1, getBottom() - 1);
        diagram.drawRoom(g, true);
        int hover = !dragging && isMouseOver(mx, my) ? pick(mx, my) : -1;
        for (int i : order) {
            boolean ceiling = i >= SpeakerBlockEntity.CH_LTF;
            if (topOnly && !ceiling) continue;
            Vec3 p = projected[i];
            int x = (int) Math.round(p.x), y = (int) Math.round(p.y);
            if (ceiling) {
                diagram.drawHeight(g, layout.seat(i), p);
            }
            int color = ceiling ? 0xFF83C8CD : 0xFFD5BB88;
            if (selected == i) g.outline(x - 7, y - 7, 15, 15, 0xFFFFD36D);
            if (i == hover || isFocused() && i == keyboardSeat) g.outline(x - 6, y - 6, 13, 13, 0xFFEAEAEA);
            SpeakerRoomWireframe.marker(g, x, y, 4, ceiling, counts[i] > 0 || selected == i, color);
            if (order.length == 2) {
                g.centeredText(Minecraft.getInstance().font, SpeakerBlockEntity.CH_NAMES[i], x, y + 8, color);
            }
        }
        g.disableScissor();
        int named = hover >= 0 ? hover : isFocused() ? keyboardSeat : selected;
        if (named >= 0 && named < order.length && !(topOnly && named < SpeakerBlockEntity.CH_LTF)) {
            var caption = label(named).copy();
            int assigned = counts[named] + (selected == named ? 1 : 0);
            if (assigned > 0) caption.append(Component.translatable("gui.net_music_can_play_bili.speaker.count", assigned));
            g.centeredText(Minecraft.getInstance().font, caption, getX() + width / 2, getY() + 4, 0xFFFFFFFF);
        } else {
            g.centeredText(Minecraft.getInstance().font, getMessage(), getX() + width / 2, getY() + 4, 0xFFC0D3D2);
        }
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        downX = event.x();
        downY = event.y();
        dragging = false;
        pressed = true;
    }

    @Override
    protected void onDrag(MouseButtonEvent event, double dx, double dy) {
        if (pressed && (dragging || Math.hypot(event.x() - downX, event.y() - downY) >= 3)) {
            dragging = true;
            diagram.drag(dx, dy);
        }
    }

    @Override
    public void onRelease(MouseButtonEvent event) {
        if (pressed && !dragging && isMouseOver(event.x(), event.y())
                && Math.hypot(event.x() - downX, event.y() - downY) < 3) {
            projectSeats();
            int i = pick(event.x(), event.y());
            if (i >= 0) select.accept(i);
        }
        pressed = false;
        dragging = false;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        int first = topOnly ? SpeakerBlockEntity.CH_LTF : 0;
        if (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_RIGHT || key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN) {
            int step = key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_UP ? -1 : 1;
            keyboardSeat = first + Math.floorMod(keyboardSeat - first + step, order.length - first);
            return true;
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_SPACE) {
            select.accept(keyboardSeat);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, getMessage().copy().append(" ").append(label(keyboardSeat)));
        output.add(NarratedElementType.USAGE, Component.translatable("gui.net_music_can_play_bili.speaker.hint"));
    }
}
