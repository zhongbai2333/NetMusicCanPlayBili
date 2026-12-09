package com.zhongbai233.net_music_can_play_bili.client.audio;

import com.mojang.serialization.Lifecycle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;

import java.util.List;

/** 用实际原版区块调色板读方块，热循环不经过 Mockito。 */
final class AcousticMlChunk extends ProtoChunk {
    /** 整组测试共用的只读调色板策略，由原版平原生物群系初始化。 */
    private static final PalettedContainerFactory PALETTES = createPalettes();
    /** 当前场景拥有读取计数，空区块也计入。 */
    private final AcousticMlScene scene;

    /** 在原版区块中分配测试范围内的调色板。 */
    AcousticMlChunk(ChunkPos pos, AcousticMlScene scene) {
        super(pos, UpgradeData.EMPTY, LevelHeightAccessor.create(0, 128), PALETTES, null);
        this.scene = scene;
    }

    private static PalettedContainerFactory createPalettes() {
        var biome = VanillaRegistries.createLookup().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS).value();
        var registry = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        Registry.register(registry, Biomes.PLAINS, biome);
        return PalettedContainerFactory.create(new RegistryAccess.ImmutableRegistryAccess(List.of(registry.freeze())));
    }

    /** 保留基准的读取次数，同时执行原版的实际调色板读取。 */
    @Override
    public BlockState getBlockState(BlockPos pos) {
        scene.blockReads++;
        return super.getBlockState(pos);
    }

    /** 写入已分配的模型场景范围，无需触发世界更新。 */
    void put(int x, int y, int z, BlockState state) {
        getSection(getSectionIndex(y)).setBlockState(x & 15, y & 15, z & 15, state);
    }
}
