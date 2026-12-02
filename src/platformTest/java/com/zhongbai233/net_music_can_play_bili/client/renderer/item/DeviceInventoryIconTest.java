package com.zhongbai233.net_music_can_play_bili.client.renderer.item;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.serialization.JsonOps;
import com.zhongbai233.net_music_can_play_bili.NetMusicCanPlayBili;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.renderer.FaceInfo;
import net.minecraft.client.resources.model.ModelDiscovery;
import net.minecraft.client.resources.model.ResolvedModel;
import net.minecraft.client.resources.model.UnbakedModel;
import net.minecraft.client.resources.model.cuboid.MissingCuboidModel;
import net.minecraft.client.resources.model.cuboid.UnbakedCuboidGeometry;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.client.model.UnbakedModelParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/** 从物品栏入口读取模型继承和旋转后的每个面，检查十六像素图标四边的留白。 */
class DeviceInventoryIconTest {
    @BeforeAll
    static void bootstrap() {
        PlatformBootstrap.initialize();
    }

    @ParameterizedTest
    @ValueSource(strings = {"modern_turntable", "live_streamer", "control_console", "lyric_projector", "video_projector",
            "speaker", "mp4", "pad", "media_management_tool", "holographic_glasses", "invisible_headphones", "cat_headphones"})
    void guiGeometryLeavesOnePixelOnEveryEdge(String item) throws IOException {
        var model = resolve(inventoryModel(item));
        var geometry = assertInstanceOf(UnbakedCuboidGeometry.class, model.getTopGeometry());
        var pose = new PoseStack.Pose();
        model.getTopTransforms().getTransform(ItemDisplayContext.GUI).apply(false, pose);
        var bounds = new AABB.Builder();
        for (var element : geometry.elements()) {
            var rotation = element.rotation();
            for (var direction : element.faces().keySet()) {
                var face = FaceInfo.fromFacing(direction);
                for (int i = 0; i < 4; i++) {
                    var vertex = face.getVertexInfo(i).select(element.from(), element.to()).div(16);
                    if (rotation != null) {
                        vertex.sub(rotation.origin()).mulPosition(rotation.transform()).add(rotation.origin());
                    }
                    bounds.include(vertex.mulPosition(pose.pose()).mul(16));
                }
            }
        }
        assertTrue(bounds.isDefined(), item);
        var box = bounds.build();
        assertTrue(box.minX >= -7 && box.maxX <= 7 && box.minY >= -7 && box.maxY <= 7, () -> item + " " + box);
    }

    /** 使用实际物品定义中的 GUI 分支或回退分支，兼容方块模型直连和手持模型分流。 */
    private static Identifier inventoryModel(String item) throws IOException {
        try (var reader = asset(NetMusicCanPlayBili.MODID, "items/" + item)) {
            var model = JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("model");
            if (model.has("cases")) {
                assertEquals("minecraft:display_context", model.get("property").getAsString());
                var selected = model.getAsJsonObject("fallback");
                for (var element : model.getAsJsonArray("cases")) {
                    var branch = element.getAsJsonObject();
                    var contexts = ExtraCodecs.compactListCodec(ItemDisplayContext.CODEC)
                            .parse(JsonOps.INSTANCE, branch.get("when")).getOrThrow();
                    if (contexts.contains(ItemDisplayContext.GUI)) {
                        selected = branch.getAsJsonObject("model");
                        break;
                    }
                }
                model = selected;
            }
            assertEquals("minecraft:model", model.get("type").getAsString());
            return Identifier.parse(model.get("model").getAsString());
        }
    }

    /** 原版决定模型从哪一层继承几何和显示变换。 */
    private static ResolvedModel resolve(Identifier root) throws IOException {
        Map<Identifier, UnbakedModel> chain = new HashMap<>();
        for (var id = root; id != null && !chain.containsKey(id); ) {
            try (var reader = asset(id.getNamespace(), "models/" + id.getPath())) {
                var model = UnbakedModelParser.parse(reader);
                chain.put(id, model);
                id = model.parent();
            }
        }
        var discovery = new ModelDiscovery(chain, MissingCuboidModel.missingModel());
        discovery.addRoot(resolver -> resolver.markDependency(root));
        return discovery.resolve().get(root);
    }

    private static Reader asset(String namespace, String path) {
        var name = "/assets/" + namespace + "/" + path + ".json";
        var stream = DeviceInventoryIconTest.class.getResourceAsStream(name);
        assertNotNull(stream, name);
        return new InputStreamReader(stream, StandardCharsets.UTF_8);
    }
}
