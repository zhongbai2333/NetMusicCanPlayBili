package com.zhongbai233.net_music_can_play_bili.client.renderer;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import net.minecraft.client.resources.model.cuboid.CuboidModel;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.standalone.StandaloneModelKey;
import net.neoforged.neoforge.client.model.standalone.UnbakedStandaloneModel;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

/** 从实际提交的姿态矩阵检查镜心、光轴和叉架，另验证资源重载登记的独立模型。 */
class ProjectorLensTest {
    @ParameterizedTest
    @CsvSource({"0,2,0", "0,-2,0", "1,0.4375,0", "-1,0.4375,0", "0,0.4375,1",
            "0,0.4375,-1", "-2,3,4", "3,-1,-6", "0.00001,5,-0.00002"})
    void opticalAxisIntersectsProjectionCenter(float x, float height, float z) {
        var aim = ProjectorLens.aim(true, x, height, z);
        var pose = new PoseStack();
        aim.swivel(pose);
        assertTrue(new Vector3f(0, 1, 0).mulDirection(pose.last().pose()).equals(new Vector3f(0, 1, 0), 1e-6F));
        aim.tiltLens(pose);
        Vector3f pivot = new Vector3f(0.5F, 7F/16, 0.5F);
        assertTrue(pose.last().pose().transformPosition(new Vector3f(pivot)).equals(pivot, 1e-6F));
        Vector3f target = new Vector3f(0.5F + x, height, 0.5F + z);
        Vector3f expected = target.sub(pivot).normalize();
        assertTrue(pose.last().pose().transformDirection(new Vector3f(0, 1, 0)).equals(expected, 1e-5F));
    }

    @Test
    void parksWhenInactiveOrDirectionIsUndefined() {
        var rest = ProjectorLens.aim(false, 4, 3, -2);
        assertEquals(0F, rest.yaw());
        assertEquals((float) Math.toRadians(-22.5), rest.tilt());
        assertEquals(rest, ProjectorLens.aim(true, 0, 7.0/16, 0));
        assertEquals(rest, ProjectorLens.aim(true, Double.NaN, 1, 2));
        assertEquals(rest, ProjectorLens.aim(true, 1, Double.POSITIVE_INFINITY, 2));
    }

    @Test
    void bothTypesRegisterLoadableYokesAndBothLensStates() throws Exception {
        var registrations = new HashMap<StandaloneModelKey<?>, UnbakedStandaloneModel<?>>();
        ProjectorLens.registerModels(new ModelEvent.RegisterStandalone(registrations));
        var dependencies = new HashSet<Identifier>();
        registrations.values().forEach(model -> model.resolveDependencies(dependencies::add));
        assertEquals(6, registrations.size());
        assertEquals(Set.of("block/video_projector_yoke", "block/video_projector_head", "block/video_projector_activated",
                        "block/lyric_projector_yoke", "block/lyric_projector_head", "block/lyric_projector_activated"),
                dependencies.stream().map(Identifier::getPath).collect(Collectors.toSet()));
        for (var id : dependencies) {
            Path file = Path.of("src/main/resources/assets", id.getNamespace(), "models", id.getPath() + ".json");
            try (var input = Files.newBufferedReader(file)) {
                assertNotNull(CuboidModel.fromStream(input).geometry(), id.toString());
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"video_projector,rs_viewfinder_breath,6,40,6", "lyric_projector,rs_lyric_roll,20,60,22"})
    void floatingPatternUsesOriginalAnimationOnlyOnActiveLens(String device, String sprite,
            int frameCount, int cycleTicks, int firstHoldTicks) throws Exception {
        Path assets = Path.of("src/main/resources/assets/net_music_can_play_bili");
        Path models = assets.resolve("models/block");
        JsonObject active = JsonParser.parseString(Files.readString(models.resolve(device + "_activated.json"))).getAsJsonObject();
        assertEquals("net_music_can_play_bili:block/redstone_media/" + sprite,
                active.getAsJsonObject("textures").get("pattern").getAsString());
        JsonObject overlay = active.getAsJsonArray("elements").asList().stream()
                .map(element -> element.getAsJsonObject())
                .filter(element -> element.getAsJsonObject("faces").asMap().values().stream()
                        .anyMatch(face -> face.getAsJsonObject().get("texture").getAsString().equals("#pattern")))
                .findFirst().orElseThrow();
        assertEquals(Set.of("up", "down"), overlay.getAsJsonObject("faces").keySet());
        assertTrue(overlay.getAsJsonArray("to").get(1).getAsDouble() > overlay.getAsJsonArray("from").get(1).getAsDouble());
        for (String suffix : new String[]{"", "_head", "_base", "_yoke"}) {
            JsonObject model = JsonParser.parseString(Files.readString(models.resolve(device + suffix + ".json"))).getAsJsonObject();
            assertFalse(model.getAsJsonObject("textures").has("pattern"));
        }

        Path strip = assets.resolve("textures/block/redstone_media/" + sprite + ".png");
        var pixels = ImageIO.read(strip.toFile());
        assertEquals(frameCount * pixels.getWidth(), pixels.getHeight());
        JsonObject metadata = JsonParser.parseString(Files.readString(strip.resolveSibling(sprite + ".png.mcmeta")))
                .getAsJsonObject().getAsJsonObject("animation");
        var frames = metadata.getAsJsonArray("frames").asList().stream().map(frame -> frame.getAsInt()).toList();
        assertEquals(1, metadata.get("frametime").getAsInt());
        assertEquals(cycleTicks, frames.size());
        assertEquals(frameCount, Set.copyOf(frames).size());
        assertEquals(firstHoldTicks, frames.stream().takeWhile(frame -> frame == 0).count());
    }
}
