package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.world.WorldRock;

import java.util.Arrays;

/**
 * What kind of country a place is by its rock, for all that lies on the rock or is worn out of it: soils, landforms, the banks of
 * rivers, the stone of houses. In worlds whose rock has a history it is the rock that lies there; in all others the province of
 * {@link BiomeClassifier#province}. (The biomes keep to the provinces in every world.)
 *
 * <p>Volcanic ground stays where the volcanoes put it, in new worlds too.
 */
public final class RockCountry {
    private RockCountry() {
    }

    /** Cells (m) for which {@link #around} gives one answer, and how many of them a thread remembers. */
    private static final double CELL = 120;
    private static final int KEPT = 1024;

    private static final class Desk {
        final Rock rock = new Rock();
        final int[] sum = new int[Province.values().length];
        final long[] key = new long[KEPT];
        final Province[] country = new Province[KEPT];
        /** The world the answers are of ({@link WorldCaches#number}). */
        int world;
    }

    private static final ThreadLocal<Desk> DESK = ThreadLocal.withInitial(Desk::new);

    /** The country within some 100 m of a place (m), whose ground stands at the mean height of the land there. */
    public static Province around(double x, double z) {
        if (!WorldRock.history()) return BiomeClassifier.province(x, z);
        Desk d = DESK.get();
        int world = WorldCaches.number();
        if (d.world != world) {   // (never 0: also for a new desk)
            Arrays.fill(d.country, null);
            d.world = world;
        }
        long i = (long) Math.floor(x / CELL), j = (long) Math.floor(z / CELL), key = i << 32 ^ j & 0xffffffffL;
        int slot = (int) (RockDice.mix(key) & KEPT - 1);
        if (d.country[slot] == null || d.key[slot] != key) {
            double mx = (i + 0.5) * CELL, mz = (j + 0.5) * CELL;
            d.country[slot] = most(d, mx, Rocks.history().source.height(mx, mz), mz, 40);
            d.key[slot] = key;
        }
        return d.country[slot];
    }

    /** The country of a place (m) whose ground stands at height {@code y} (m above the sea): the rock right under it. */
    public static Province at(double x, double y, double z) {
        if (!WorldRock.history()) return BiomeClassifier.province(x, z);
        Desk d = DESK.get();
        if (BiomeClassifier.province(x, z) == Province.VOLCANIC) return Province.VOLCANIC;
        Rocks.history().at(x, y - 3, z, RockField.KIND, d.rock);
        return of(d.rock.kind);
    }

    /**
     * The country made by the rock right under a place (m) whose ground stands at height {@code y} (m above the sea), also where the land is one of
     * volcanoes: for what follows from the rock alone, as the rows and hollows of a cliff.
     */
    public static Province under(double x, double y, double z) {
        if (!WorldRock.history()) return BiomeClassifier.province(x, z);
        Desk d = DESK.get();
        Rocks.history().at(x, y - 3, z, RockField.KIND, d.rock);
        return of(d.rock.kind);
    }

    /** The same by most of the rock from {@code half} metres below that height to as much above it. */
    public static Province at(double x, double y, double z, double half) {
        if (!WorldRock.history()) return BiomeClassifier.province(x, z);
        return most(DESK.get(), x, y, z, half);
    }

    private static Province most(Desk d, double x, double y, double z, double half) {
        if (BiomeClassifier.province(x, z) == Province.VOLCANIC) return Province.VOLCANIC;
        Arrays.fill(d.sum, 0);
        RockHistory rock = Rocks.history();
        Province best = null;
        // (from the middle outwards: of two that are as frequent the one nearer to the ground counts)
        for (int k = 0; k < 5; k++) {
            rock.at(x, y + (k + 1 >> 1) * ((k & 1) == 0 ? 0.5 : -0.5) * half, z, RockField.KIND, d.rock);
            Province p = of(d.rock.kind);
            if (++d.sum[p.ordinal()] >= 3) return p;
            if (best == null) best = p;
        }
        for (Province p : Province.values()) if (d.sum[p.ordinal()] > d.sum[best.ordinal()]) best = p;
        return best;
    }

    /** The country a kind of rock makes. */
    public static Province of(RockKind k) {
        return switch (k) {
            case BASALT, ANDESITE, RHYOLITE, TUFF, VOLCANIC_BRECCIA -> Province.VOLCANIC;
            case SANDSTONE, ARKOSE, CONGLOMERATE, RED_BEDS -> Province.SANDSTONE;
            case LIMESTONE, DOLOMITE, CHALK, MARBLE -> Province.LIMESTONE;
            case MARL, GYPSUM, SALT, SILTSTONE, SHALE, COAL_MEASURES, MUDSTONE, CLAY, FAULT_ROCK -> Province.SOFT_SEDIMENT;
            case GRANITE, GRANODIORITE, DIORITE, GABBRO, DOLERITE, KIMBERLITE, GNEISS, QUARTZITE, HORNFELS -> Province.GRANITE;
            case SLATE, SCHIST -> Province.ORDINARY;
        };
    }
}
