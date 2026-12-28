package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.worldgen.Geology.Ore;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockKind;

/**
 * The ores of a rock with a history, each in the rock where nature has it (general knowledge, no source):
 * <ul>
 *   <li>coal in seams along the beds of coal measures, ironstone in seams in coal measures and mudstone;</li>
 *   <li>iron besides in limestone and red beds, in gabbro, and in banded iron formations between the quartzites of the oldest rock;</li>
 *   <li>copper in red sandstone and red beds, in shale, in andesite and in the granodiorite and diorite below volcanoes;</li>
 *   <li>gold in slate, schist and gneiss, along faults, in granite and in rhyolite;</li>
 *   <li>redstone, which stands for cinnabar, in tuff, breccia and rhyolite, and along faults;</li>
 *   <li>lapis in marble and in what melt has baked;</li>
 *   <li>emerald high up in the mountains, in schist, gneiss and granite.</li>
 * </ul>
 * How much there is was fitted, ore by ore, so that all land together holds as much as it did when each region had a stack of beds of its own.
 */
final class RockOres {
    private RockOres() {
    }

    private static final Ore[] ORES = Ore.values();
    private static final int KINDS = RockKind.values().length, COAL = Ore.COAL.ordinal(), IRON = Ore.IRON.ordinal(), COPPER = Ore.COPPER.ordinal(), GOLD = Ore.GOLD.ordinal(),
            REDSTONE = Ore.REDSTONE.ordinal(), LAPIS = Ore.LAPIS.ordinal(), EMERALD = Ore.EMERALD.ordinal();

    /** Fitted: by how much the shares below are multiplied, per ore. */
    static final float[] MUCH = {1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f};

    /** Share of the blocks of a rock that are in pockets of an ore (percent), by ore and kind. */
    private static final float[][] IN = new float[ORES.length][KINDS];
    /** The greatest of each ore, and whether it only comes in seams. */
    private static final float[] MOST = new float[ORES.length];

    private static void in(int ore, double percent, RockKind... kinds) {
        for (RockKind k : kinds) IN[ore][k.ordinal()] = (float) percent;
    }

    static {
        in(IRON, 0.35, RockKind.LIMESTONE, RockKind.DOLOMITE);
        in(IRON, 0.3, RockKind.RED_BEDS, RockKind.HORNFELS, RockKind.GNEISS, RockKind.SCHIST);
        in(IRON, 0.5, RockKind.GABBRO);
        in(IRON, 0.15, RockKind.BASALT, RockKind.DOLERITE, RockKind.GRANITE, RockKind.GRANODIORITE, RockKind.DIORITE, RockKind.SHALE, RockKind.SILTSTONE);
        in(COPPER, 0.25, RockKind.RED_BEDS);
        in(COPPER, 0.12, RockKind.SANDSTONE, RockKind.SHALE, RockKind.GNEISS, RockKind.SCHIST, RockKind.BASALT);
        in(COPPER, 0.6, RockKind.ANDESITE);
        in(COPPER, 0.3, RockKind.GRANODIORITE, RockKind.DIORITE);
        in(GOLD, 0.05, RockKind.GNEISS, RockKind.QUARTZITE, RockKind.ANDESITE);
        in(GOLD, 0.08, RockKind.SCHIST, RockKind.SLATE, RockKind.GRANITE, RockKind.RHYOLITE);
        in(GOLD, 0.5, RockKind.FAULT_ROCK);
        in(REDSTONE, 0.6, RockKind.TUFF, RockKind.FAULT_ROCK);
        in(REDSTONE, 0.3, RockKind.VOLCANIC_BRECCIA, RockKind.RHYOLITE);
        in(REDSTONE, 0.05, RockKind.GNEISS, RockKind.SCHIST, RockKind.ANDESITE);
        in(LAPIS, 0.5, RockKind.MARBLE);
        in(LAPIS, 0.06, RockKind.HORNFELS);
        in(LAPIS, 0.02, RockKind.SCHIST);
        in(EMERALD, 0.06, RockKind.SCHIST, RockKind.GNEISS, RockKind.GRANITE, RockKind.QUARTZITE);
        for (int o = 0; o < ORES.length; o++) for (float v : IN[o]) MOST[o] = Math.max(MOST[o], v);
    }

    /** Height (m) from which emeralds are found. */
    private static final double EMERALDS = 1500;
    /** Cells that hold at most one pocket each, in blocks, and the mean size of a pocket ({@link Geology#pocket}). */
    private static final int WIDE = 6, HIGH = 4;
    private static final float POCKET = 20f;

    /** What a pocket needs to know of the block it wants to take. */
    interface Host {
        /** {@link RockKind#ordinal()} of the rock at a place of the box, or less than 0 where nothing may be put. */
        int kind(int x, int y, int z);

        void put(int x, int y, int z, Ore ore);
    }

    private static float chance(int ore, float percent) {
        return MUCH[ore] * percent / 100f * (WIDE * HIGH * WIDE) / POCKET;
    }

    /**
     * The pockets of all ores in a box of blocks. Where two meet, the later ore of the list has the block.
     *
     * @param x0,y0,z0 lowest block
     * @param n        blocks along each side
     * @param sea      block height of the sea
     * @param metres   metres per block
     */
    static void pockets(long seed, int x0, int y0, int z0, int n, int sea, double metres, Host host) {
        for (int cy = Math.floorDiv(y0, HIGH); cy <= Math.floorDiv(y0 + n - 1, HIGH); cy++) {
            boolean high = (cy * HIGH - sea) * metres > EMERALDS;
            for (int cz = Math.floorDiv(z0, WIDE); cz <= Math.floorDiv(z0 + n - 1, WIDE); cz++) {
                for (int cx = Math.floorDiv(x0, WIDE); cx <= Math.floorDiv(x0 + n - 1, WIDE); cx++) {
                    for (int o = 0; o < ORES.length; o++) {
                        if (MOST[o] == 0 || o == EMERALD && !high) continue;
                        int salt = 900 + 17 * o;
                        long h = Geology.hash(seed, cx, cy, cz, salt);
                        float u = Geology.u01(h);
                        if (u < chance(o, MOST[o])) pocket(seed, cx, cy, cz, salt, h, u, o, x0, y0, z0, n, host);
                    }
                }
            }
        }
    }

    /** The one pocket of a cell: a ragged ball, as {@link Geology#pocket} has them. */
    private static void pocket(long seed, int cx, int cy, int cz, int salt, long h, float u, int ore, int x0, int y0, int z0, int n, Host host) {
        long g = Geology.mix(h + 1);
        double px = 1.5 + Geology.u01(g) * (WIDE - 3), pz = 1.5 + Geology.u01(Geology.mix(g + 2)) * (WIDE - 3), py = 1 + Geology.u01(Geology.mix(g + 3)) * (HIGH - 2);
        double r = 1 + 1.6 * Geology.u01(Geology.mix(g + 4));
        int bx = cx * WIDE, by = cy * HIGH, bz = cz * WIDE;
        for (int j = Math.max(0, y0 - by); j < Math.min(HIGH, y0 + n - by); j++) {
            for (int k = Math.max(0, z0 - bz); k < Math.min(WIDE, z0 + n - bz); k++) {
                for (int i = Math.max(0, x0 - bx); i < Math.min(WIDE, x0 + n - bx); i++) {
                    double dx = i + 0.5 - px, dy = (j + 0.5 - py) * 1.4, dz = k + 0.5 - pz;
                    if (dx * dx + dy * dy + dz * dz > r * r) continue;
                    int x = bx + i, y = by + j, z = bz + k, kind = host.kind(x, y, z);
                    if (kind < 0 || u >= chance(ore, IN[ore][kind]) || Geology.u01(Geology.hash(seed, x, y, z, salt + 7)) >= 0.78f) continue;
                    host.put(x, y, z, ORES[ore]);
                }
            }
        }
    }

    /** Seams: every so many metres, so thick (m), over that part of their extent, and how much of them is ore. */
    private record Seam(Ore ore, float every, float thick, float over, float mix) {
    }

    private static final Seam COAL_SEAM = new Seam(Ore.COAL, 38, 2.2f, 0.65f, 0.75f), IRONSTONE = new Seam(Ore.IRON, 70, 1.5f, 0.45f, 0.35f);

    /**
     * The ore of a seam at a place in a bed, or null. Thin seams are drawn one block thick and so much further apart that they keep their share.
     *
     * @param above  metres above the base of the bed
     * @param x,z    world metres of the middle of the block
     * @param bx,by,bz the block, for the grain of the ore
     */
    static Ore seam(long seed, RockKind kind, int layer, float above, double x, double z, double metres, int bx, int by, int bz) {
        if (kind != RockKind.COAL_MEASURES && kind != RockKind.MUDSTONE || Float.isNaN(above)) return null;
        Ore o = kind == RockKind.COAL_MEASURES ? seam(seed, COAL_SEAM, layer, above, x, z, metres, bx, by, bz) : null;
        return o != null ? o : seam(seed, IRONSTONE, layer, above, x, z, metres, bx, by, bz);
    }

    private static Ore seam(long seed, Seam s, int layer, float above, double x, double z, double metres, int bx, int by, int bz) {
        double thick = Math.max(s.thick, metres), every = Math.max(s.every * (thick / s.thick) / MUCH[s.ore.ordinal()], 3 * metres);
        int salt = 940 + s.ore.ordinal();
        double at = above + every * Geology.u01(Geology.hash(seed, layer, 0, 0, salt));
        int k = (int) Math.floor(at / every);
        if (at - k * every >= thick) return null;
        double there = 0.5 + 0.5 * RockBlocks.noise(x / 1400, k, z / 1400, layer * 31L + salt);
        if (there > s.over || Geology.u01(Geology.hash(seed, bx, by, bz, salt)) >= s.mix) return null;
        return s.ore;
    }

    /** One band in so many of the oldest quartzites is a banded iron formation. */
    private static final int BANDED = 5;

    /** Whether a band of the oldest rock is one: red and dark layers with iron ore. */
    static boolean banded(RockKind kind, int layer) {
        return kind == RockKind.QUARTZITE && layer >= 0x40000000 && Math.floorMod(Geology.mix(layer * 0x9E3779B97F4A7C15L), BANDED) == 0;
    }

    /** Share of ore in it. */
    static final float BANDED_ORE = 0.22f;
}
