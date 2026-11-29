package com.example.minetorio;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.annotations.SerializedName;
import com.mojang.logging.LogUtils;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Настройки генерации жил: файл config/minetorio-ores.json (создаётся сам при первом запуске).
 * Для каждой руды можно задать режим (onsurface / flatgeneration), расстояние между жилами, диаметр, глубину
 * и несколько диапазонов высоты. Незаданные поля берутся из записи "default".
 */
public final class OreConfig {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** Готовая жила для генератора: один диапазон высоты = одна независимая "популяция" жил. */
    public record VeinSpec(boolean onSurface, boolean flat, int spacing, int diameter, int depth, int minY, int maxY, int index) {
        public long salt() { return (index + 1) * 0xD6E8FEB86659FD93L; }
    }

    public static final class Range {
        public Integer min, max, spacing, diameter, depth;
        public Range() {}
        Range(int min, int max) { this.min = min; this.max = max; }
    }

    public static final class Entry {
        public Boolean onsurface, flatgeneration;
        public Integer spacing, diameter, depth;
        public List<Range> ranges;
        Entry() {}
        Entry(Boolean onsurface, Boolean flat, Integer spacing, Integer diameter, Integer depth, Range... ranges) {
            this.onsurface = onsurface; this.flatgeneration = flat;
            this.spacing = spacing; this.diameter = diameter; this.depth = depth;
            this.ranges = ranges.length == 0 ? null : new ArrayList<>(List.of(ranges));
        }
    }

    public static final class Root {
        public List<String> _comment;
        @SerializedName("default")
        public Entry defaults;
        public Map<String, Entry> ores;
    }

    private static Root root;

    public static synchronized void clear() { root = null; }

    private static synchronized Root root() {
        if (root == null) root = load();
        return root;
    }

    private static Root load() {
        Path file = FMLPaths.CONFIGDIR.get().resolve("minetorio-ores.json");
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file)) {
                Root loaded = GSON.fromJson(r, Root.class);
                if (loaded != null && loaded.defaults != null) return loaded;
                LOGGER.warn("minetorio-ores.json: нет записи \"default\", используются значения по умолчанию");
            } catch (Exception e) {
                LOGGER.error("Не удалось прочитать minetorio-ores.json, используются значения по умолчанию", e);
            }
            return defaults();
        }
        Root d = defaults();
        try {
            Files.writeString(file, GSON.toJson(d));
        } catch (Exception e) {
            LOGGER.error("Не удалось создать minetorio-ores.json", e);
        }
        return d;
    }

    /** Значения по умолчанию: высоты ориентированы на ванильную генерацию руд (1.21). */
    private static Root defaults() {
        Root r = new Root();
        r._comment = List.of(
            "Настройка жил Minetorio. Правки применяются при следующем входе в мир (или перезапуске сервера) и только к НОВЫМ чанкам.",
            "onsurface: true - жила появляется на поверхности как упавший метеорит (воронка глубиной до 3 блоков, руда на дне, немного камня вокруг). false - жила лежит под землёй на высотах из ranges.",
            "flatgeneration: true - плоская жила (тонкая плита толщиной depth; при onsurface: true - вровень с землёй, без воронки). false - объёмная жила: как подводная часть айсберга, широкая сверху и сужающаяся вниз, без верхушки.",
            "spacing - расстояние между жилами одного вида, в блоках. diameter - диаметр жилы. depth - вертикальный размер жилы (на поверхности не больше 3).",
            "ranges - список диапазонов высоты min/max. Для КАЖДОГО диапазона появляются свои отдельные жилы (как у железа в ваниле: и низко, и высоко). В диапазоне можно переопределить spacing, diameter и depth. При onsurface: true диапазон ограничивает высоту рельефа, на которой жила может появиться.",
            "default - значения для всех руд, которых нет в ores (в том числе модовых). В записи руды любое поле можно не указывать - оно берётся из default. Ключ руды - идентификатор блока, например minecraft:iron_ore."
        );
        r.defaults = new Entry(false, false, 700, 18, 10, new Range(-64, 128));
        r.ores = new LinkedHashMap<>();
        r.ores.put("minecraft:coal_ore", new Entry(null, null, 440, 20, 12, new Range(0, 192), new Range(136, 320)));
        r.ores.put("minecraft:iron_ore", new Entry(null, null, 480, 20, 12, new Range(-24, 56), new Range(80, 320)));
        r.ores.put("minecraft:copper_ore", new Entry(null, null, 520, 20, 10, new Range(-16, 112)));
        r.ores.put("minecraft:gold_ore", new Entry(null, null, 960, 16, 10, new Range(-64, 32)));
        r.ores.put("minecraft:redstone_ore", new Entry(null, null, 1000, 16, 10, new Range(-64, 15)));
        r.ores.put("minecraft:lapis_ore", new Entry(null, null, 1100, 14, 10, new Range(-64, 64)));
        r.ores.put("minecraft:emerald_ore", new Entry(null, null, 1400, 12, 8, new Range(-16, 320)));
        r.ores.put("minecraft:diamond_ore", new Entry(null, null, 1800, 12, 8, new Range(-64, 16)));
        r.ores.put("minecraft:nether_gold_ore", new Entry(null, null, 520, 18, 10, new Range(10, 117)));
        r.ores.put("minecraft:nether_quartz_ore", new Entry(null, null, 480, 20, 10, new Range(10, 117)));
        r.ores.put("minecraft:ancient_debris", new Entry(null, null, 1400, 10, 6, new Range(8, 24)));
        return r;
    }

    @SafeVarargs
    private static <T> T pick(T... values) {
        for (T v : values) if (v != null) return v;
        return null;
    }

    /** Собирает итоговые жилы руды: запись руды поверх default, затем поля диапазона поверх них. */
    public static List<VeinSpec> resolve(String blockId) {
        Root r = root();
        Entry d = r.defaults;
        Entry e = r.ores != null && r.ores.get(blockId) != null ? r.ores.get(blockId) : new Entry();

        boolean onSurface = pick(e.onsurface, d.onsurface, false);
        boolean flat = pick(e.flatgeneration, d.flatgeneration, false);
        List<Range> ranges = e.ranges != null && !e.ranges.isEmpty() ? e.ranges
                : d.ranges != null && !d.ranges.isEmpty() ? d.ranges : List.of(new Range(-64, 128));

        List<VeinSpec> out = new ArrayList<>();
        for (int i = 0; i < ranges.size(); i++) {
            Range g = ranges.get(i);
            int diameter = clamp(pick(g.diameter, e.diameter, d.diameter, 18), 3, 120);
            int depth = clamp(pick(g.depth, e.depth, d.depth, 10), 1, 64);
            if (onSurface) depth = Math.min(depth, 3);
            // ячейка должна вмещать жилу целиком, иначе её обрежет граница ячейки
            int spacing = Math.max(clamp(pick(g.spacing, e.spacing, d.spacing, 700), 64, 20000), diameter * 3);
            int min = clamp(pick(g.min, -64), -2048, 2048);
            int max = clamp(pick(g.max, 128), -2048, 2048);
            if (min > max) { int t = min; min = max; max = t; }
            out.add(new VeinSpec(onSurface, flat, spacing, diameter, depth, min, max, i));
        }
        return out;
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    private OreConfig() {}
}
