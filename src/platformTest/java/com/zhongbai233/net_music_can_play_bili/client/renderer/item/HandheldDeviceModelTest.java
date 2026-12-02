package com.zhongbai233.net_music_can_play_bili.client.renderer.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import net.neoforged.neoforge.client.model.UnbakedModelParser;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 用手持渲染实际采用的变换和模型检查边框、按钮和交互画面的对齐。 */
class HandheldDeviceModelTest {
    @Test
    void padGlassCornersMatchTheInteractiveQuadHeadOnAndAtAnAngle() {
        float width = PadGuiTexture.WIDTH / (float) PadGuiTexture.HEIGHT;
        for (float tilt : new float[]{0, -24, 24}) {
            var pose = new PoseStack();
            pose.translate(0.5F, -0.2F, -1);
            pose.mulPose(Axis.YP.rotationDegrees(tilt));
            pose.mulPose(Axis.XP.rotationDegrees(tilt / 2));
            var screen = new Matrix4f(pose.last().pose());
            HandheldDeviceModel.PAD.alignWithScreen(pose, width, 1, 0.024F);
            var model = pose.last().pose();
            var size = model.getScale(new Vector3f()).div(16);
            assertEquals(width / 13, size.x, 1e-6F);
            assertEquals(1F / 8, size.y, 1e-6F);
            assertEquals(11F / 78, size.z, 1e-6F);
            for (int x : new int[]{-1, 1}) {
                for (int y : new int[]{-1, 1}) {
                    var expected = screen.transformPosition(new Vector3f(x * width / 2, y * 0.5F, 0.024F));
                    var corner = model.transformPosition(new Vector3f(-x * 6.5F / 16, y * 4F / 16, -1F / 16));
                    assertTrue(expected.equals(corner, 1e-6F));
                }
            }
        }
    }

    @Test
    void padHeldFrameHasThreeQuarterPixelEdgesAndFlushNonOverlappingTopFaces() throws IOException {
        var selector = resource("items/pad").getAsJsonObject("model");
        var held = selector.getAsJsonArray("cases").get(0).getAsJsonObject();
        assertEquals("none", held.get("when").getAsString());
        assertEquals("net_music_can_play_bili:item/pad_held", held.getAsJsonObject("model").get("model").getAsString());
        assertEquals("net_music_can_play_bili:item/pad", selector.getAsJsonObject("fallback").get("model").getAsString());
        var model = resource("models/item/pad_held");
        assertNotNull(UnbakedModelParser.parse(new StringReader(model.toString())).geometry());
        var parts = model.getAsJsonArray("elements").asList().stream().map(JsonElement::getAsJsonObject).toList();
        var rim = parts.stream().filter(e -> e.getAsJsonObject("faces").has("north") && coord(e, "from", 2) == 7).toList();
        assertEquals(4, rim.size());
        double area = 0;
        for (var edge : rim) {
            float x0 = coord(edge, "from", 0), x1 = coord(edge, "to", 0);
            float y0 = coord(edge, "from", 1), y1 = coord(edge, "to", 1);
            assertTrue(x1 <= 1.5F || x0 >= 14.5F || y1 <= 4 || y0 >= 12);
            assertTrue(x0 >= 0.75F && x1 <= 15.25F && y0 >= 3.25F && y1 <= 12.75F);
            assertFrontTexelDensity(edge);
            area += (x1 - x0) * (y1 - y0);
        }
        assertEquals(14.5F * 9.5F - 13 * 8, area);
        var top = parts.stream().filter(e -> e.getAsJsonObject("faces").has("up"))
                .sorted(Comparator.comparingDouble(e -> coord(e, "from", 0))).toList();
        assertEquals(3, top.size());
        float nextX = 0.75F;
        for (var surface : top) {
            assertEquals(nextX, coord(surface, "from", 0));
            assertEquals(12.75F, coord(surface, "to", 1));
            nextX = coord(surface, "to", 0);
        }
        assertEquals(15.25F, nextX);
        assertEquals(12, coord(top.get(1), "from", 1));

        var sideKey = parts.stream().filter(e -> coord(e, "from", 2) == 6.75F && coord(e, "to", 2) == 6.75F)
                .findFirst().orElseThrow();
        assertEquals(0.25F, 0.75F - coord(sideKey, "from", 0));
        assertTrue(coord(sideKey, "to", 0) < 1.5F);
        var oldTrim = resource("models/item/pad").getAsJsonArray("elements").get(1).getAsJsonObject();
        float oldBottom = coord(oldTrim, "from", 1);
        float oldTop = oldBottom + (coord(oldTrim, "to", 1) - oldBottom) * 2 / 6;
        assertEquals((oldBottom - 8) * 11 / 78, (coord(sideKey, "from", 1) - 8) / 8, 1e-6F);
        assertEquals((oldTop - 8) * 11 / 78, (coord(sideKey, "to", 1) - 8) / 8, 1e-6F);
    }

    @Test
    void mp4HeldRimIsThreeQuartersOfAPixelAndItsControlsFollowTheCaseThroughRotation() throws IOException {
        JsonObject selector = resource("items/mp4").getAsJsonObject("model");
        assertEquals("minecraft:display_context", selector.get("property").getAsString());
        var variant = selector.getAsJsonArray("cases").get(0).getAsJsonObject();
        assertEquals("none", variant.get("when").getAsString());
        assertEquals("net_music_can_play_bili:item/mp4_held", variant.getAsJsonObject("model").get("model").getAsString());
        assertEquals("net_music_can_play_bili:item/mp4", selector.getAsJsonObject("fallback").get("model").getAsString());

        var original = resource("models/item/mp4").getAsJsonArray("elements");
        var model = resource("models/item/mp4_held");
        assertNotNull(UnbakedModelParser.parse(new StringReader(model.toString())).geometry());
        var held = model.getAsJsonArray("elements");
        var base = original.get(0).getAsJsonObject();
        var oldKeys = original.get(1).getAsJsonObject();
        var keys = held.get(3).getAsJsonObject();
        assertEquals(oldKeys.get("faces"), keys.get("faces"));
        assertEquals(coord(oldKeys, "from", 0) + 0.25F, coord(keys, "from", 0));
        assertEquals(coord(oldKeys, "to", 0) - 0.25F, coord(keys, "to", 0));
        for (int axis : new int[]{1, 2}) {
            assertEquals(coord(oldKeys, "from", axis), coord(keys, "from", axis));
            assertEquals(coord(oldKeys, "to", axis), coord(keys, "to", axis));
        }
        float[] rows = {1.25F, 2, 14, 14.75F};
        for (int i = 0; i < 3; i++) {
            var slice = held.get(i).getAsJsonObject();
            assertEquals(4.5F - 0.75F, coord(slice, "from", 0));
            assertEquals(11.5F + 0.75F, coord(slice, "to", 0));
            assertEquals(rows[i], coord(slice, "from", 1));
            assertEquals(rows[i + 1], coord(slice, "to", 1));
            assertEquals(coord(base, "from", 2), coord(slice, "from", 2));
            assertEquals(coord(base, "to", 2), coord(slice, "to", 2));
            assertFrontTexelDensity(slice);
        }
        float width = 256F / 448;
        for (int angle : new int[]{0, 45, 90}) {
            var screen = new PoseStack();
            screen.mulPose(Axis.ZP.rotationDegrees(angle));
            var expected = screen.last().pose().transformPosition(new Vector3f(width / 2, 0.5F, 0.016F));
            HandheldDeviceModel.MP4.alignWithScreen(screen, width, 1, 0.02F - 0.004F);
            var corner = screen.last().pose().transformPosition(new Vector3f(-3.5F / 16, 6F / 16, 0));
            assertTrue(expected.equals(corner, 1e-6F));
        }
    }

    /** 两张 32 像素贴图使用 0 到 16 的 UV，裁短的边缘仍按原像素密度采样。 */
    private static void assertFrontTexelDensity(JsonObject element) {
        var uv = element.getAsJsonObject("faces").getAsJsonObject("north").getAsJsonArray("uv");
        for (int axis : new int[]{0, 1}) {
            float texels = (uv.get(axis + 2).getAsFloat() - uv.get(axis).getAsFloat()) * 2;
            assertEquals(coord(element, "to", axis) - coord(element, "from", axis), texels, 1e-6F);
        }
    }

    private static float coord(JsonObject element, String end, int axis) {
        return element.getAsJsonArray(end).get(axis).getAsFloat();
    }

    private static JsonObject resource(String path) throws IOException {
        var file = Path.of("src/main/resources/assets/net_music_can_play_bili", path + ".json");
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }
}
