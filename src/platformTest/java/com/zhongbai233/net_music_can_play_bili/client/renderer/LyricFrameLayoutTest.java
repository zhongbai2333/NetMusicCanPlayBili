package com.zhongbai233.net_music_can_play_bili.client.renderer;

import com.mojang.blaze3d.font.GlyphInfo;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import java.util.List;
import java.util.stream.Collectors;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GlyphSource;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LyricFrameLayoutTest {
    private static Font font;

    @BeforeAll
    static void setup() {
        PlatformBootstrap.initialize();
        var provider = mock(Font.Provider.class);
        var glyphs = mock(GlyphSource.class);
        var latin = glyph(6);
        var chinese = glyph(9);
        when(provider.glyphs(any())).thenReturn(glyphs);
        when(glyphs.getGlyph(anyInt())).thenAnswer(call -> (int) call.getArgument(0) < 128 ? latin : chinese);
        font = new Font(provider);
    }

    private static BakedGlyph glyph(float width) {
        var glyph = mock(BakedGlyph.class);
        var info = mock(GlyphInfo.class);
        when(glyph.info()).thenReturn(info);
        when(info.getAdvance(anyBoolean())).thenReturn(width);
        return glyph;
    }

    @Test
    void shallowScrollingFrameKeepsTheOldCenterFontSizeAndClipsContextAtTheEdges() {
        List<Component> lines = List.of(Component.literal("第一句"), Component.literal("第二句"),
                Component.literal("当前行"), Component.literal("下一句"), Component.literal("再下一句"));
        for (float progress : new float[]{0, .25f, .5f, .75f, 1}) {
            var rows = LyricFrameLayout.scrolling(font, 3, 1, lines, 2, progress, -1);
            assertFits(rows, 3, 1);
            assertTrue(rows.size() >= 2);
            if (progress == 1) {
                var current = rows.stream().filter(r -> text(r.text()).equals("当前行")).findFirst().orElseThrow();
                assertEquals(.225f, current.scale() * font.lineHeight, .0001f);
                assertEquals(0, current.top() + .1125f, .0001f);
            }
        }
    }

    @Test
    void oneBlockSubtitleWrapsBeforeReducingItsTypeAndPreservesEveryGlyph() {
        String lyric = "银幕上的这句歌词有点长依然能从远处读清楚";
        var rows = LyricFrameLayout.subtitles(font, 3, 1, Component.literal(lyric), -1, null, 0);
        assertFits(rows, 3, 1);
        assertTrue(rows.size() > 1);
        assertTrue(rows.getFirst().scale() > 1.5f * 3 / font.width(lyric));
        assertEquals(lyric, rows.stream().map(r -> text(r.text())).collect(Collectors.joining()));
        assertEquals(1, rows.stream().map(LyricFrameLayout.Row::scale).distinct().count());
    }

    @Test
    void translationAndOriginalFitTogetherIncludingExplicitLineBreaksAndNarrowFrames() {
        var original = Component.literal("First line\nSecond line");
        var translation = Component.literal("第一行和第二行的译文");
        for (float[] size : new float[][]{{4, 1}, {1, 3}, {12, 4}}) {
            var rows = LyricFrameLayout.subtitles(font, size[0], size[1], original, -1, translation, 123);
            assertFits(rows, size[0], size[1]);
            assertEquals("FirstlineSecondline", rows.stream().filter(r -> r.color() == -1)
                    .map(r -> text(r.text())).collect(Collectors.joining()).replace(" ", ""));
            assertEquals(translation.getString(), rows.stream().filter(r -> r.color() == 123)
                    .map(r -> text(r.text())).collect(Collectors.joining()));
        }
    }

    private static void assertFits(List<LyricFrameLayout.Row> rows, float width, float height) {
        float bottom = -height / 2;
        for (var row : rows) {
            assertTrue(row.scale() > 0 && row.scale() * font.width(row.text()) <= width + .00001f);
            assertTrue(row.top() >= bottom - .00001f);
            bottom = row.top() + row.scale() * font.lineHeight;
            assertTrue(bottom <= height / 2 + .00001f);
        }
    }

    private static String text(FormattedCharSequence glyphs) {
        var out = new StringBuilder();
        glyphs.accept((index, style, codepoint) -> { out.appendCodePoint(codepoint); return true; });
        return out.toString();
    }
}
