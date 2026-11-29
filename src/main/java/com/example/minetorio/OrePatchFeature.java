package com.example.minetorio;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

/**
 * Генерация жил руды. Для каждой руды и каждого диапазона высоты из конфига мир поделён на ячейки;
 * в каждой ячейке ровно одна жила со случайным центром (и высотой). Жила лежит целиком в своей ячейке,
 * поэтому чанку достаточно проверить одну ячейку. Всё считается из семени мира - порядок генерации чанков не важен.
 *
 * Режимы (см. OreConfig):
 *  - под землёй, объёмная: как подводная часть айсберга - широкая сверху, сужается вниз, верхушки нет;
 *  - под землёй, плоская: тонкая плита;
 *  - на поверхности, объёмная: "метеорит" - воронка до 3 блоков, руда на дне, немного камня по краю;
 *  - на поверхности, плоская: пласт вровень с землёй и камни по краю.
 * Каждому блоку руды записывается прочность (в центре жилы больше, к краю меньше) - см. OreHealth.
 */
public class OrePatchFeature extends Feature<NoneFeatureConfiguration> {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState[] RIM_OVERWORLD = {
            Blocks.STONE.defaultBlockState(), Blocks.COBBLESTONE.defaultBlockState(), Blocks.ANDESITE.defaultBlockState()};
    private static final BlockState[] RIM_NETHER = {
            Blocks.BLACKSTONE.defaultBlockState(), Blocks.BASALT.defaultBlockState(), Blocks.SMOOTH_BASALT.defaultBlockState()};

    /** Всё, что нужно жилам при генерации одного чанка. */
    private static final class Job {
        WorldGenLevel level;
        ChunkGenerator gen;
        RandomState rs;
        ChunkAccess chunk;
        int baseX, baseZ, chunkX, chunkZ;
        long seed;
        boolean ceiling;
        Long2IntOpenHashMap marks;
        boolean placedAny;

        void mark(BlockPos pos, int hp) {
            if (marks == null) marks = chunk.getData(ModRegistries.ORE_HEALTH.get());
            marks.put(pos.asLong(), hp);
            placedAny = true;
        }
    }

    public OrePatchFeature() { super(NoneFeatureConfiguration.CODEC); }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> ctx) {
        WorldGenLevel level = ctx.level();
        if (level.getLevel().dimension() == Level.END) return false;

        Job j = new Job();
        j.level = level;
        j.gen = ctx.chunkGenerator();
        j.rs = level.getLevel().getChunkSource().randomState();
        j.baseX = ctx.origin().getX() & ~15;
        j.baseZ = ctx.origin().getZ() & ~15;
        j.chunkX = j.baseX >> 4;
        j.chunkZ = j.baseZ >> 4;
        j.seed = level.getSeed();
        // измерение с потолком (Нижний мир и подобные) получает жилы на полу пещер, остальные - по высоте/на поверхности
        j.ceiling = level.dimensionType().hasCeiling();
        j.chunk = level.getChunk(j.chunkX, j.chunkZ);

        for (OreCatalog.OreType ore : OreCatalog.get(j.ceiling)) {
            for (OreConfig.VeinSpec v : ore.veins()) generate(j, ore, v);
        }
        if (j.placedAny) j.chunk.setUnsaved(true);
        return j.placedAny;
    }

    private static void generate(Job j, OreCatalog.OreType ore, OreConfig.VeinSpec v) {
        int cellChunks = Math.max(8, Math.round(v.spacing() / 16f));
        int span = cellChunks * 16;
        int radius = Math.max(2, v.diameter() / 2);
        int reach = (int) (radius * 1.5) + 2;        // шум и каменный край раздувают жилу максимум до ~1.4 радиуса
        int margin = reach + 2;
        int free = Math.max(1, span - 2 * margin);
        int cellX = Math.floorDiv(j.chunkX, cellChunks), cellZ = Math.floorDiv(j.chunkZ, cellChunks);

        long h = PatchMath.mix(j.seed ^ ore.salt() ^ v.salt()
                ^ (cellX * 0x632BE59BD9B4E019L) ^ (cellZ * 0x9E3779B97F4A7C15L));
        int cx = cellX * span + margin + (int) Math.floorMod(h, (long) free);
        int cz = cellZ * span + margin + (int) Math.floorMod(PatchMath.mix(h), (long) free);
        if (cx + reach < j.baseX || cx - reach > j.baseX + 15 || cz + reach < j.baseZ || cz - reach > j.baseZ + 15) return;
        long nseed = PatchMath.mix(h ^ 0x5DEECE66DL);

        if (v.onSurface()) surface(j, ore, v, cx, cz, radius, reach, nseed);
        else underground(j, ore, v, cx, cz, radius, reach, nseed, h);
    }

    // ---------- под землёй ----------

    private static void underground(Job j, OreCatalog.OreType ore, OreConfig.VeinSpec v,
                                    int cx, int cz, int radius, int reach, long nseed, long h) {
        int minBuild = j.level.getMinBuildHeight();
        int d = v.depth();
        long yh = PatchMath.mix(h ^ 0xC0FFEEL);
        int cy = v.minY() + (int) Math.floorMod(yh, (long) (v.maxY() - v.minY() + 1));   // верх жилы: случайно в диапазоне
        int topY;
        if (j.ceiling) {
            topY = Math.min(cy, minBuild + j.level.dimensionType().logicalHeight() - 6);
        } else {
            // без верхушки: жила всегда глубже поверхности в точке центра (рельеф считается генератором, а не чанком)
            int surf = j.gen.getBaseHeight(cx, cz, Heightmap.Types.OCEAN_FLOOR_WG, j.level, j.rs) - 1;
            topY = Math.min(cy, surf - 3);
            if (Math.max(topY, minBuild + d + 1) > surf - 2) return;   // под такой поверхностью жила не помещается
        }
        topY = Math.max(topY, minBuild + d + 1);

        BlockState oreState = ore.block().defaultBlockState();
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int x = j.baseX + lx, z = j.baseZ + lz;
                double dx = x - cx, dz = z - cz;
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist > reach) continue;
                for (int y = topY; y > topY - d; y--) {
                    double f;
                    if (v.flat()) {
                        f = 1.0 - dist / radius + noise(nseed, x, z, y >> 2);
                    } else {
                        // профиль айсберга: на верхней грани полный радиус, вниз сужается
                        double t = (topY - y) / (double) d;
                        double rr = radius * Math.pow(1.0 - t, 0.6);
                        if (rr < 0.8) continue;
                        f = 1.0 - dist / rr + noise(nseed, x, z, y >> 1);
                    }
                    if (f <= 0) continue;
                    placeOre(j, new BlockPos(x, y, z), oreState, health(f));
                }
            }
        }
    }

    // ---------- на поверхности ----------

    private static void surface(Job j, OreCatalog.OreType ore, OreConfig.VeinSpec v,
                                int cx, int cz, int radius, int reach, long nseed) {
        if (!j.ceiling) {
            // диапазон высоты ограничивает рельеф, на котором жила может появиться
            int surf = j.gen.getBaseHeight(cx, cz, Heightmap.Types.OCEAN_FLOOR_WG, j.level, j.rs) - 1;
            if (surf < v.minY() || surf > v.maxY()) return;
        }
        int d = Math.max(1, Math.min(3, v.depth()));
        BlockState oreState = ore.block().defaultBlockState();
        int minBuild = j.level.getMinBuildHeight();

        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int x = j.baseX + lx, z = j.baseZ + lz;
                double dx = x - cx, dz = z - cz;
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist > reach) continue;

                int top = j.ceiling ? ceilingFloor(j.level, x, z)
                                    : j.level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) - 1;
                if (top < minBuild + 1) continue;

                double f = 1.0 - dist / radius + noise(nseed, x, z, 0);
                if (f > 0) {
                    double c = Math.min(1.0, f);
                    int bowl = v.flat() ? 0 : (int) Math.round((d - 1) * c);          // воронка: 0..2 блока, глубже к центру
                    int layers = Math.max(1, Math.min(1 + (int) (c * 2.5), d - bowl)); // руда на дне: 1..3 слоя, всего не глубже d
                    if (bowl > 0) carve(j, x, top, z, bowl);
                    int floorY = top - bowl;
                    for (int k = 0; k < layers; k++) placeOre(j, new BlockPos(x, floorY - k, z), oreState, health(f));
                } else if (dist <= radius * 1.35 + 1) {
                    rim(j, x, top, z, nseed);   // обломки камня вокруг
                }
            }
        }
    }

    /** Выкапывает воронку: убирает верхние bowl блоков (под водой - заполняет водой, чтобы не было пустот). */
    private static void carve(Job j, int x, int top, int z, int bowl) {
        BlockState above = j.level.getBlockState(new BlockPos(x, top + 1, z));
        BlockState fill = above.getFluidState().isEmpty() ? AIR : above.getFluidState().createLegacyBlock();
        for (int k = 0; k < bowl; k++) {
            BlockPos pos = new BlockPos(x, top - k, z);
            BlockState old = j.level.getBlockState(pos);
            if (old.isAir() || old.getDestroySpeed(j.level, pos) < 0) break;
            j.level.setBlock(pos, fill, 2);
        }
    }

    /** Немного камня вокруг: часть поверхностных блоков заменяется камнем, кое-где сверху лежит ещё блок. */
    private static void rim(Job j, int x, int top, int z, long nseed) {
        long r = PatchMath.mix(nseed ^ (x * 73856093L) ^ (z * 19349663L));
        int roll = (int) Math.floorMod(r, 100L);
        if (roll >= 45) return;
        BlockState[] set = j.ceiling ? RIM_NETHER : RIM_OVERWORLD;
        BlockState stone = set[(int) Math.floorMod(r >> 8, (long) set.length)];
        BlockPos pos = new BlockPos(x, top, z);
        BlockState old = j.level.getBlockState(pos);
        if (old.isAir() || !old.getFluidState().isEmpty() || old.getDestroySpeed(j.level, pos) < 0) return;
        j.level.setBlock(pos, stone, 2);
        if (roll < 18) {
            BlockPos up = pos.above();
            if (j.level.getBlockState(up).isAir()) j.level.setBlock(up, stone, 2);
        }
    }

    // ---------- общее ----------

    private static boolean placeOre(Job j, BlockPos pos, BlockState oreState, int hp) {
        if (j.level.isOutsideBuildHeight(pos)) return false;
        BlockState old = j.level.getBlockState(pos);
        if (old.isAir() || !old.getFluidState().isEmpty() || old.getDestroySpeed(j.level, pos) < 0) return false;
        j.level.setBlock(pos, oreState, 2);
        j.mark(pos, hp);
        return true;
    }

    /** Прочность блока: ~2000 в центре жилы, к краю убывает до ~100. */
    private static int health(double f) {
        return OreHealth.MIN_HEALTH + (int) Math.round((OreHealth.MAX_HEALTH - OreHealth.MIN_HEALTH) * Math.min(1.0, f));
    }

    /** Рваный край: крупный и мелкий шум. layer позволяет немного менять край от слоя к слою. */
    private static double noise(long nseed, int x, int z, int layer) {
        return 0.50 * (PatchMath.noise(nseed + layer, x / 9.0, z / 9.0) - 0.5)
             + 0.25 * (PatchMath.noise(nseed + 1 + layer, x / 4.0, z / 4.0) - 0.5);
    }

    /** Измерение с потолком: пол первой пещеры под потолочной массой, не лавовое море. Очень низко, если подходящего нет. */
    private static int ceilingFloor(WorldGenLevel level, int x, int z) {
        int min = level.getMinBuildHeight();
        int top = min + level.dimensionType().logicalHeight() - 18;   // 110 для Нижнего мира
        int bottom = min + 33;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(x, top, z);
        int y = top;
        while (y > bottom && level.getBlockState(p.setY(y)).blocksMotion()) y--;   // выйти из потолка
        while (y > bottom && !level.getBlockState(p.setY(y)).blocksMotion()) y--;  // найти пол
        if (y <= bottom) return min;
        if (!level.getBlockState(p.setY(y + 1)).getFluidState().isEmpty()) return min;
        return y;
    }
}
