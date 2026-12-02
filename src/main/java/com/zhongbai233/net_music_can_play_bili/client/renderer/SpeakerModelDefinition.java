package com.zhongbai233.net_music_can_play_bili.client.renderer;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.zhongbai233.net_music_can_play_bili.NetMusicCanPlayBili;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.Variant;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.client.event.RegisterBlockStateModels;
import net.neoforged.neoforge.client.model.block.CustomUnbakedBlockStateModel;

/** 从资源包加载安装座、叉架和对应指示灯状态的箱体。 */
public record SpeakerModelDefinition(Identifier mount, Identifier wallArm, Identifier yoke, Identifier head) implements CustomUnbakedBlockStateModel {
    private static final MapCodec<SpeakerModelDefinition> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Identifier.CODEC.fieldOf("mount").forGetter(SpeakerModelDefinition::mount),
            Identifier.CODEC.fieldOf("wall_arm").forGetter(SpeakerModelDefinition::wallArm),
            Identifier.CODEC.fieldOf("yoke").forGetter(SpeakerModelDefinition::yoke),
            Identifier.CODEC.fieldOf("head").forGetter(SpeakerModelDefinition::head)
    ).apply(instance, SpeakerModelDefinition::new));

    public static void register(RegisterBlockStateModels event) {
        event.registerModel(Identifier.fromNamespaceAndPath(NetMusicCanPlayBili.MODID, "speaker_mount"), CODEC);
    }

    @Override
    public MapCodec<SpeakerModelDefinition> codec() {
        return CODEC;
    }

    @Override
    public void resolveDependencies(Resolver resolver) {
        resolver.markDependency(mount);
        resolver.markDependency(wallArm);
        resolver.markDependency(yoke);
        resolver.markDependency(head);
    }

    @Override
    public BlockStateModel bake(ModelBaker baker) {
        return new SpeakerModel(new Variant(mount).bake(baker), new Variant(wallArm).bake(baker),
                new Variant(yoke).bake(baker), new Variant(head).bake(baker));
    }
}
