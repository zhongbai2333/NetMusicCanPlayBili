package com.zhongbai233.net_music_can_play_bili;

import com.google.gson.*;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.serialization.JsonOps;
import com.zhongbai233.net_music_can_play_bili.block.ModernTurntableBlock;
import net.minecraft.client.resources.model.cuboid.CuboidModel;
import net.minecraft.client.resources.model.cuboid.CuboidModelElement;
import net.minecraft.client.resources.model.cuboid.CuboidRotation;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import org.joml.Vector3f;
import com.zhongbai233.net_music_can_play_bili.init.ModItems;
import com.zhongbai233.net_music_can_play_bili.testsupport.PlatformBootstrap;
import com.zhongbai233.net_music_can_play_bili.testsupport.DeviceAdapterBootstrap;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.item.Item;
import java.io.InputStreamReader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Resource checks with vanilla recipe decoding and crafting against registered items. */
class ModResourcesTest {
    private static final Path RES=Path.of("src/main/resources");
    private Map<TagKey<Item>,List<Holder<Item>>> previousTags;
    @BeforeAll static void bootstrap(){DeviceAdapterBootstrap.initialize();}
    @BeforeEach void attachGenuineVanillaIngredientTagFiles()throws Exception{
        previousTags=new LinkedHashMap<>();BuiltInRegistries.ITEM.getTags().filter(t->t.isBound()).forEach(t->previousTags.put(t.key(),t.stream().toList()));
        var tags=new LinkedHashMap<>(previousTags);
        for(String name:List.of("planks","wool")){
            String path="data/minecraft/tags/item/"+name+".json";
            try(var stream=ModResourcesTest.class.getClassLoader().getResourceAsStream(path)){
                assertNotNull(stream,"real vanilla tag resource "+path);
                JsonArray values=JsonParser.parseReader(new InputStreamReader(stream,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonArray("values");
                List<Holder<Item>> holders=new ArrayList<>();for(JsonElement value:values)holders.add(BuiltInRegistries.ITEM.get(Identifier.parse(value.getAsString())).orElseThrow());
                tags.put(TagKey.create(Registries.ITEM,Identifier.parse("minecraft:"+name)),holders);
            }
        }
        BuiltInRegistries.ITEM.prepareTagReload(new TagLoader.LoadResult<>(Registries.ITEM,tags)).apply();
    }
    @AfterEach void restoreOriginalTags(){if(previousTags!=null)BuiltInRegistries.ITEM.prepareTagReload(new TagLoader.LoadResult<>(Registries.ITEM,previousTags)).apply();}
    private JsonObject resource(String name)throws Exception{return JsonParser.parseString(Files.readString(RES.resolve(name))).getAsJsonObject();}

    @Test
    void turntableLidClearsTheWallAndMatchesItsOpenOutline() throws Exception {
        var elements = resource("assets/net_music_can_play_bili/models/block/modern_turntable.json").getAsJsonArray("elements");
        var state = PlatformBootstrap.turntable(BlockPos.ZERO).getBlockState().setValue(ModernTurntableBlock.FACING, Direction.NORTH);
        var outline = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).bounds();
        var lid = CuboidModel.GSON.fromJson(elements, CuboidModelElement[].class);
        float top = 0, back = 0;
        for (var part : lid) {
            var rotation = part.rotation();
            if (rotation == null) continue;
            var turn = assertInstanceOf(CuboidRotation.SingleAxisRotation.class, rotation.value());
            assertEquals(Direction.Axis.X, turn.axis());
            // 以方块为单位沿铰链扫过整个行程，同时取出完全打开时的真实模型边界。
            for (float y : new float[]{part.from().y(), part.to().y()}) {
                for (float z : new float[]{part.from().z(), part.to().z()}) {
                    for (int step = 0; step <= 100; step++) {
                        var vertex = new Vector3f(0, y / 16, z / 16).sub(rotation.origin())
                                .rotateX((float) Math.toRadians(turn.angle() * step / 100)).add(rotation.origin());
                        assertTrue(vertex.z() >= 0 && vertex.z() < 1 && vertex.y() >= 5f / 16 && vertex.y() < 1,
                                vertex::toString);
                        if (step == 100) {
                            top = Math.max(top, vertex.y());
                            back = Math.max(back, vertex.z());
                        }
                    }
                }
            }
        }
        assertEquals(top, outline.maxY, 0.00001);
        assertEquals(back, outline.maxZ, 0.00001);
    }
    @ParameterizedTest
    @CsvSource({
            "modern_turntable,1,2,0", "live_streamer,1,2,0", "control_console,1,2,0",
            "video_projector,1,2,0", "lyric_projector,1,2,0", "speaker,2,2,0",
            "mp4,1,4,0", "pad,1,2,0", "media_management_tool,1,1,0",
            "invisible_headphones,1,0,2", "cat_headphones,1,0,0", "holographic_glasses,1,0,2"
    })
    void recipesDecodeAndCraftTheirDeclaredOutputs(String name, int expectedCount,
                                                    int copperIngots, int copperNuggets) throws Exception {
        JsonObject json=resource("data/net_music_can_play_bili/recipe/"+name+".json");
        var ops=RegistryOps.create(JsonOps.INSTANCE,PlatformBootstrap.registries());
        ShapedRecipe recipe=ShapedRecipe.MAP_CODEC.codec().parse(ops,json).getOrThrow();
        List<ItemStack> stacks=new ArrayList<>();
        for(var ingredient:recipe.getIngredients())stacks.add(ingredient.map(i->new ItemStack(i.items().findFirst().orElseThrow())).orElse(ItemStack.EMPTY));
        CraftingInput input=CraftingInput.of(recipe.getWidth(),recipe.getHeight(),stacks);
        assertEquals(copperIngots, stacks.stream().filter(stack -> stack.is(Items.COPPER_INGOT)).count(), "copper ingots");
        assertEquals(copperNuggets, stacks.stream().filter(stack -> stack.is(Items.COPPER_NUGGET)).count(), "copper nuggets");
        List<Character> pattern=new ArrayList<>();for(JsonElement row:json.getAsJsonArray("pattern"))for(char c:row.getAsString().toCharArray())pattern.add(c);
        for(int slot=0;slot<pattern.size();slot++){
            char symbol=pattern.get(slot);if(symbol==' '||!json.getAsJsonObject("key").get(String.valueOf(symbol)).getAsString().startsWith("#"))continue;
            for(var member:recipe.getIngredients().get(slot).orElseThrow().items().toList()){
                List<ItemStack> alternate=new ArrayList<>(stacks);alternate.set(slot,new ItemStack(member));
                assertTrue(recipe.matches(CraftingInput.of(recipe.getWidth(),recipe.getHeight(),alternate),null),"tag member "+member+" in slot "+slot);
            }
        }
        assertTrue(recipe.matches(input,null));
        ItemStack result=recipe.assemble(input);
        assertEquals("net_music_can_play_bili:"+name,BuiltInRegistries.ITEM.getKey(result.getItem()).toString());assertEquals(expectedCount,result.getCount());
    }
    @Test void everyRecipeResultNamesADeclaredItemAndEveryPatternSymbolHasOneIngredient()throws Exception{
        Set<String> declared=ModItems.ITEMS.getEntries().stream().map(e->e.getId().toString()).collect(java.util.stream.Collectors.toSet());
        try(var paths=Files.list(RES.resolve("data/net_music_can_play_bili/recipe"))){
            List<Path> files=paths.filter(p->p.toString().endsWith(".json")).toList();assertFalse(files.isEmpty());
            for(Path file:files){JsonObject r=JsonParser.parseString(Files.readString(file)).getAsJsonObject();assertEquals("minecraft:crafting_shaped",r.get("type").getAsString(),file.toString());
                assertTrue(declared.contains(r.getAsJsonObject("result").get("id").getAsString()),file.toString());
                Set<String> used=new HashSet<>();for(JsonElement row:r.getAsJsonArray("pattern")){for(char c:row.getAsString().toCharArray())if(c!=' ')used.add(String.valueOf(c));}
                assertEquals(used,r.getAsJsonObject("key").keySet(),file.toString());
            }
        }
    }
    @Test
    void holographicGlassesUseAnEmptyModelOnlyWhenWorn() throws Exception {
        JsonObject model = resource("assets/net_music_can_play_bili/items/holographic_glasses.json").getAsJsonObject("model");
        assertEquals("minecraft:select", model.get("type").getAsString());
        assertEquals("minecraft:display_context", model.get("property").getAsString());
        JsonArray cases = model.getAsJsonArray("cases");
        assertEquals(1, cases.size());
        JsonObject worn = cases.get(0).getAsJsonObject();
        assertEquals("head", worn.get("when").getAsString());
        assertEquals("minecraft:empty", worn.getAsJsonObject("model").get("type").getAsString());
        assertEquals("net_music_can_play_bili:item/holographic_glasses",
                model.getAsJsonObject("fallback").get("model").getAsString());
    }

    @ParameterizedTest
    @ValueSource(strings={"firstperson_righthand", "firstperson_lefthand"})
    void glassesBrowFacesUpInEitherHand(String context) throws Exception {
        JsonObject model = resource("assets/net_music_can_play_bili/models/item/holographic_glasses.json");
        Gson gson = new GsonBuilder().registerTypeAdapter(ItemTransform.class, new ItemTransform.Deserializer()).create();
        ItemTransform transform = gson.fromJson(model.getAsJsonObject("display").get(context), ItemTransform.class);
        PoseStack pose = new PoseStack();
        transform.apply(context.equals("firstperson_lefthand"), pose.last());
        assertTrue(new Vector3f(0, 1, 0).mulDirection(pose.last().pose()).y() > 0);
    }

    @ParameterizedTest @ValueSource(strings={"headphones","holographic_glasses"})
    void enchantmentHeadSlotSupportedTagAttributeAndTranslationResolveWithinResources(String name)throws Exception{
        JsonObject e=resource("data/net_music_can_play_bili/enchantment/"+name+".json");
        assertEquals(1,e.get("max_level").getAsInt());assertEquals("head",e.getAsJsonArray("slots").get(0).getAsString());
        assertEquals("#net_music_can_play_bili:enchantable/"+name,e.get("supported_items").getAsString());
        JsonObject tag=resource("data/net_music_can_play_bili/tags/item/enchantable/"+name+".json");
        assertEquals("#minecraft:enchantable/head_armor",tag.getAsJsonArray("values").get(0).getAsString());
        JsonObject attribute=e.getAsJsonObject("effects").getAsJsonArray("minecraft:attributes").get(0).getAsJsonObject();
        assertEquals("net_music_can_play_bili:"+name,attribute.get("attribute").getAsString());assertEquals("add_value",attribute.get("operation").getAsString());
        String translation=e.getAsJsonObject("description").get("translate").getAsString();
        assertTrue(resource("assets/net_music_can_play_bili/lang/zh_cn.json").has(translation));
        assertTrue(resource("assets/net_music_can_play_bili/lang/en_us.json").has(translation));
        for(String path:List.of("in_enchanting_table","non_treasure")){
            var values=resource("data/minecraft/tags/enchantment/"+path+".json").getAsJsonArray("values");
            assertTrue(values.asList().stream().anyMatch(v->v.getAsString().equals("net_music_can_play_bili:"+name)));
        }
    }
}
