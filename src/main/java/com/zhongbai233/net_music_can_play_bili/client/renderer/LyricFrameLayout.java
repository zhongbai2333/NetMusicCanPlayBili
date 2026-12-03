package com.zhongbai233.net_music_can_play_bili.client.renderer;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** 两点选区内的排版。坐标原点在幕布中心，长度和字号均以方块为单位。 */
public final class LyricFrameLayout {
    public record Row(FormattedCharSequence text, float top, float scale, int color) {}
    private record Paragraph(List<FormattedCharSequence> lines, float scale) {
        float height(Font font) {
            return lines.size() * font.lineHeight * scale;
        }
    }

    private LyricFrameLayout() {}

    public static List<Row> subtitles(Font font, float width, float height, Component original, int originalColor,
                                      Component translation, int translationColor) {
        boolean hasOriginal = original != null && !original.getString().isBlank();
        boolean hasTranslation = translation != null && !translation.getString().isBlank();
        if ((!hasOriginal && !hasTranslation) || !(width > 0 && height > 0)) return List.of();
        float preferred = height / (2 * font.lineHeight + 3);
        float gap = hasOriginal && hasTranslation ? 3 * preferred : 0;
        float slot = gap == 0 ? height : (height - gap) / 2;
        var first = hasOriginal ? fit(font, original, width, slot, preferred) : null;
        var second = hasTranslation ? fit(font, translation, width, slot, preferred) : null;
        float firstHeight = first == null ? 0 : first.height(font);
        float secondHeight = second == null ? 0 : second.height(font);
        float top = -(firstHeight + gap + secondHeight) / 2;
        var rows = new ArrayList<Row>();
        if (first != null) addRows(rows, font, first, top, 1, originalColor, height);
        if (second != null) addRows(rows, font, second, top + firstHeight + gap, 1, translationColor, height);
        return rows;
    }

    public static List<Row> scrolling(Font font, float width, float height, List<Component> lyrics, int current,
                               float progress, int color) {
        if (lyrics.isEmpty() || !(width > 0 && height > 0)) return List.of();
        // 小幕优先保住当前行的原有字号，大幕可同时显示前后各两行。
        float preferred = Math.max(height / (font.lineHeight + 4 * LyricProjectorRenderer.LINE_STEP),
                Math.min(LyricProjectorRenderer.TEXT_SCALE, height / (font.lineHeight + 2 * LyricProjectorRenderer.LINE_STEP)));
        float gap = (LyricProjectorRenderer.LINE_STEP - font.lineHeight) * preferred;
        var paragraphs = new ArrayList<Paragraph>(lyrics.size());
        float[] centers = new float[lyrics.size()];
        float[] emphasis = new float[lyrics.size()];
        float[] heights = new float[lyrics.size()];
        int[] colors = new int[lyrics.size()];
        float position = current == 0 ? 0 : current - 1 + Math.clamp(progress, 0, 1);
        for (int i = 0; i < lyrics.size(); i++) {
            var paragraph = fit(font, lyrics.get(i), width, Math.min(height, 2 * font.lineHeight * preferred), preferred);
            paragraphs.add(paragraph);
            float t = Math.min(1, Math.abs(i - position) / 2);
            float eased = t * t * (3 - 2 * t);
            emphasis[i] = 1 - .44f * eased;
            colors[i] = LyricProjectorRenderer.lerpColor(color, 0x40FFFFFF, eased);
            heights[i] = paragraph.height(font) * emphasis[i];
            if (i > 0) centers[i] = centers[i - 1] + (heights[i - 1] + heights[i]) / 2 + gap;
        }
        int before = (int) position;
        float anchor = centers[before] + (position - before) * (centers[current] - centers[before]);
        var rows = new ArrayList<Row>();
        for (int i = 0; i < paragraphs.size(); i++) {
            addRows(rows, font, paragraphs.get(i), centers[i] - anchor - heights[i] / 2,
                    emphasis[i], colors[i], height);
        }
        return rows;
    }

    /** 先按目标字号折行。只有文字高度放不下时才缩字，同一段的各行始终等大。 */
    private static Paragraph fit(Font font, Component text, float width, float height, float preferred) {
        int pixels = Math.max(1, font.width(text));
        var singleLine = List.of(text.getVisualOrderText());
        if (pixels * preferred <= width && !text.getString().contains("\n")) return new Paragraph(singleLine, preferred);
        var wrapped = wrap(font, text, width, preferred);
        if (wrapped.height(font) <= height) return wrapped;
        float low = Math.min(preferred, Math.min(width / pixels, height / font.lineHeight));
        Paragraph best = wrap(font, text, width, low);
        if (best.height(font) > height) {
            low *= height / best.height(font);
            best = wrap(font, text, width, low);
        }
        float high = preferred;
        for (int i = 0; i < 8; i++) {
            float mid = (low + high) / 2;
            var candidate = wrap(font, text, width, mid);
            if (candidate.height(font) <= height) {
                best = candidate;
                low = mid;
            } else {
                high = mid;
            }
        }
        return best;
    }

    private static Paragraph wrap(Font font, Component text, float width, float scale) {
        var lines = font.split(text, Math.max(1, (int) (width / scale)));
        // Font.split always retains an oversized single glyph, even on a one-block-wide, tall frame.
        int widest = lines.stream().mapToInt(font::width).max().orElse(1);
        return new Paragraph(lines, Math.min(scale, width / Math.max(1, widest)));
    }

    private static void addRows(List<Row> output, Font font, Paragraph paragraph, float top,
                                float emphasis, int color, float height) {
        float scale = paragraph.scale * emphasis;
        float step = font.lineHeight * scale;
        for (var line : paragraph.lines) {
            if (top >= -height / 2 - .00001f && top + step <= height / 2 + .00001f) {
                output.add(new Row(line, top, scale, color));
            }
            top += step;
        }
    }
}
