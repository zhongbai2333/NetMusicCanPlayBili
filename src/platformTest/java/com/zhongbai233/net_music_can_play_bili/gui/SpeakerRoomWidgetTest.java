package com.zhongbai233.net_music_can_play_bili.gui;

import com.zhongbai233.net_music_can_play_bili.blockentity.SpeakerBlockEntity;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;
import static org.junit.jupiter.api.Assertions.*;

/** 使用真实控件鼠标与键盘入口验证声位命中，不启动游戏窗口。 */
class SpeakerRoomWidgetTest {
    @BeforeAll
    static void bootstrap() {
        PlatformBootstrap.initialize();
    }

    @Test
    void allTwelveSeatsAreReachableAndADragDoesNotAssign() {
        Set<Integer> selected = new HashSet<>();
        var room = new SpeakerRoomWidget(10, 16, 205, 134, new SpeakerRoomLayout(), true, -1, new int[12], selected::add);
        scan(room);
        assertEquals(12, selected.size());
        selected.clear();
        room.onClick(mouse(80, 60), false);
        room.onDrag(mouse(115, 80), 35, 20);
        room.onRelease(mouse(115, 80));
        assertTrue(selected.isEmpty());
        room.overheadView();
        assertTrue(room.toggleCeiling());
        scan(room);
        assertEquals(Set.of(8, 9, 10, 11), selected);
        selected.clear();
        room.keyPressed(new KeyEvent(GLFW.GLFW_KEY_RIGHT, 0, 0));
        room.keyPressed(new KeyEvent(GLFW.GLFW_KEY_ENTER, 0, 0));
        assertEquals(Set.of(9), selected);
    }

    @Test
    void stereoPageOnlyOffersLeftAndRightEvenWithASavedHeightChannel() {
        Set<Integer> selected = new HashSet<>();
        var room = new SpeakerRoomWidget(10, 16, 205, 134, new SpeakerRoomLayout(), false,
                SpeakerBlockEntity.CH_RTR, new int[12], selected::add);
        assertFalse(room.toggleCeiling());
        scan(room);
        assertEquals(Set.of(0, 1), selected);
        selected.clear();
        for (int i = 0; i < 12; i++) {
            room.keyPressed(new KeyEvent(GLFW.GLFW_KEY_ENTER, 0, 0));
            room.keyPressed(new KeyEvent(GLFW.GLFW_KEY_RIGHT, 0, 0));
        }
        assertEquals(Set.of(0, 1), selected);
    }

    @Test
    void draggingLeftMovesTheNearEdgeOfTheRoomLeft() {
        Set<Integer> selected = new HashSet<>();
        var room = new SpeakerRoomWidget(10, 16, 205, 134, new SpeakerRoomLayout(), true, -1, new int[12], selected::add);
        room.overheadView();
        room.onClick(mouse(144, 121), false);
        room.onRelease(mouse(144, 121));
        assertEquals(Set.of(SpeakerBlockEntity.CH_RRS), selected);
        selected.clear();
        room.onClick(mouse(90, 75), false);
        room.onDrag(mouse(65, 75), -25, 0);
        room.onRelease(mouse(65, 75));
        assertTrue(selected.isEmpty());
        room.onClick(mouse(128, 130), false);
        room.onRelease(mouse(128, 130));
        assertEquals(Set.of(SpeakerBlockEntity.CH_RRS), selected);
    }

    @Test
    void auditionsUseTheSelectedDirectionInListenerSpace() {
        var layout = new SpeakerRoomLayout();
        for (int channel = 0; channel < SpeakerBlockEntity.CH_COUNT; channel++) {
            var sound = layout.testSound(channel, 1);
            assertNotNull(sound);
            assertTrue(sound.isRelative());
            assertFalse(sound.isLooping());
            var seat = layout.seat(channel);
            assertEquals(Math.signum(seat.x), Math.signum(sound.getX()));
            assertEquals(Math.signum(seat.z), Math.signum(sound.getZ()));
            assertEquals(channel >= SpeakerBlockEntity.CH_LTF, sound.getY() > 0.5);
            assertEquals(channel == SpeakerBlockEntity.CH_LFE ? "speaker_test_bass" : "speaker_test_noise",
                    sound.getIdentifier().getPath());
        }
        var mono = layout.testSound(SpeakerBlockEntity.CH_FULL_MIX, 1);
        assertNotNull(mono);
        assertEquals(0, mono.getX());
        assertEquals(0, mono.getY());
        assertEquals(0, mono.getZ());
        assertNull(layout.testSound(SpeakerBlockEntity.CH_NONE, 1));
        assertNull(layout.testSound(SpeakerBlockEntity.CH_L, 0));
    }

    private static void scan(SpeakerRoomWidget room) {
        for (int x = room.getX(); x < room.getRight(); x += 3) {
            for (int y = room.getY(); y < room.getBottom(); y += 3) {
                var click = mouse(x, y);
                room.onClick(click, false);
                room.onRelease(click);
            }
        }
    }

    private static MouseButtonEvent mouse(int x, int y) {
        return new MouseButtonEvent(x, y, new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0));
    }
}
