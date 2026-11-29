package com.example.minetorio;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.Tags;

import java.util.*;

/**
 * Список всех руд (в том числе модовых): берётся из тега c:ores в момент генерации.
 * Параметры жил каждой руды (форма, размеры, высоты) читаются из конфига - см. OreConfig.
 */
public final class OreCatalog {
    public record OreType(Block block, List<OreConfig.VeinSpec> veins, long salt) {}

    private static volatile List<OreType> overworld;
    private static volatile List<OreType> nether;

    public static void clear() { overworld = null; nether = null; OreConfig.clear(); }

    public static List<OreType> get(boolean inNether) {
        if (overworld == null) build();
        return inNether ? nether : overworld;
    }

    private static synchronized void build() {
        if (overworld != null) return;
        List<Block> blocks = new ArrayList<>();
        for (Holder<Block> h : BuiltInRegistries.BLOCK.getTagOrEmpty(Tags.Blocks.ORES)) blocks.add(h.value());
        blocks.sort(Comparator.comparing(b -> BuiltInRegistries.BLOCK.getKey(b).toString()));

        List<OreType> ow = new ArrayList<>(), ne = new ArrayList<>();
        for (Block b : blocks) {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(b);
            String path = id.getPath();
            BlockState s = b.defaultBlockState();
            if (path.contains("deepslate") || s.is(Tags.Blocks.ORES_IN_GROUND_DEEPSLATE)) continue; // вариант не нужен
            boolean isNether = s.is(Tags.Blocks.ORES_IN_GROUND_NETHERRACK)
                    || path.contains("nether") || path.equals("ancient_debris");
            OreType t = new OreType(b, OreConfig.resolve(id.toString()), id.toString().hashCode() * 0x9E3779B97F4A7C15L);
            (isNether ? ne : ow).add(t);
        }
        nether = ne;
        overworld = ow; // последним: по нему проверяется готовность
    }

    private OreCatalog() {}
}
