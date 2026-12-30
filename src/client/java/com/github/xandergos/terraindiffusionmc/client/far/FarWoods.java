package com.github.xandergos.terraindiffusionmc.client.far;

import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

/**
 * The trees of the distant land in blocks: what stands on the ground of each biome, and the shape of a wood from above. No tree of
 * it is one that will stand there: they are as many, as high and of the same colours as those around the player
 * ({@link FarColours}); biomes nobody has come near have what their name says.
 * <p>
 * A wood is a grid of places {@link #APART} blocks apart, each with a tree somewhere in it or none, and a tree is a dome of leaves.
 * The crowns that lie over one another there leave as much ground free as the biome does.
 */
final class FarWoods {
    /** Blocks from one tree to the next, and the mean width of a crown from its middle. */
    private static final int APART = 7;
    private static final double CROWN = 0.75 * APART;
    /** With a share p of the places taken 1 - (1 - {@code ONE} p) ^ {@code OVER} of the ground is under crowns (counted: right within 0.03). */
    private static final double ONE = 0.65, OVER = Math.PI * 0.75 * 0.75 / ONE;
    /** Under a wider block than this lie several crowns: it is ever nearer to the mean of the wood. */
    private static final double WIDE = 5;

    /** What is known of the trees of each biome: the share of ground under crowns, how high they are (blocks), colours of crowns in the light and of the ground between them (-1: the biome's own). */
    record Trees(float[] cover, float[] high, int[] crown, int[] floor) {
    }

    private FarWoods() {
    }

    /** What a corner of a ring tells of its trees: the biome, the part of the ground where none can stand (steep, wet), the part under snow; 0 without a biome. */
    static int pack(int biome, double without, double snow) {
        return biome <= 0 ? 0 : biome << 16 | (int) Math.round(255 * Math.min(1, without)) << 8 | (int) Math.round(255 * Math.min(1, snow));
    }

    static int biome(int wood) {
        return wood >>> 16;
    }

    static double cover(Trees trees, int wood) {
        int b = wood >>> 16;
        return b == 0 || b >= trees.cover.length ? 0 : trees.cover[b] * (1 - (wood >> 8 & 255) / 255.0);
    }

    static double snow(int wood) {
        return (wood & 255) / 255.0;
    }

    /** What a biome has as long as none of its trees were seen: share of the ground, height. */
    static float[] guess(TDBiome b) {
        String n = b == null ? "" : b.key.identifier().getPath();
        if (n.contains("stone_forest") || n.contains("fossil")) return new float[]{0, 0};
        if (n.contains("burned") || n.contains("krummholz")) return new float[]{0.25f, 5};
        if (n.contains("redwood") || n.contains("sequoia")) return new float[]{0.8f, 40};
        if (n.contains("rainforest") || n.contains("kauri")) return new float[]{0.9f, 28};
        if (n.contains("elfin") || n.contains("mangrove") || n.contains("bamboo") || n.contains("kerangas")) return new float[]{0.85f, 9};
        if (n.contains("tundra") || n.contains("steppe") || n.contains("mosaic") || n.contains("parkland") || n.contains("dehesa")) return new float[]{0.2f, 8};
        if (n.contains("woodland") || n.contains("wooded") || n.contains("barrens") || n.contains("flatwoods") || n.contains("mallee")) return new float[]{0.4f, 9};
        if (n.contains("savanna") || n.contains("palm_grove")) return new float[]{0.12f, 7};
        if (n.contains("forest") || n.contains("taiga") || n.contains("carr") || n.contains("swamp") && !n.contains("marsh") || n.contains("grove")) return new float[]{0.8f, 16};
        return new float[]{0, 0};
    }

    private static long mix(long h) {
        h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 27) * 0x94D049BB133111EBL;
        return h ^ h >>> 31;
    }

    private static double part(long h, int from) {
        return (h >>> from & 0xffff) / 65536.0;
    }

    /** The height of a wood at a place, as a share of its trees'. */
    static double uneven(double x, double z) {
        return 0.7 + 0.35 * part(mix(Math.round(z) * 0x9E3779B97F4A7C15L ^ Math.round(x) * 0xC2B2AE3D27D4EB4FL), 0);
    }

    /**
     * What a block of the distant land has over the ground.
     *
     * @param x     the middle of the block in the world, {@code wide}: its width
     * @param cover the share of the ground under crowns there, {@code high}: the trees' height
     * @param out   the height over the ground in the first; the share that is crown (0: ground is seen); how much light it has (1: the top of a crown in the open)
     */
    static void at(double x, double z, double wide, double cover, double high, double[] out) {
        out[0] = out[1] = 0;
        out[2] = 1;
        if (cover < 0.01 || high < 1) return;
        double there = (1 - Math.pow(1 - Math.min(cover, 0.97), 1 / OVER)) / ONE, wider = Math.sqrt(Math.max(1, there));
        long i = (long) Math.floor(z / APART), j = (long) Math.floor(x / APART);
        double best = 0, light = 1;
        for (long a = i - 1; a <= i + 1; a++) {
            for (long b = j - 1; b <= j + 1; b++) {
                long h = mix(a * 0x9E3779B97F4A7C15L ^ b * 0xC2B2AE3D27D4EB4FL);
                if (part(h, 0) >= there) continue;
                double grown = part(h, 48), r = CROWN * wider * (0.75 + 0.5 * grown);
                double dx = (b + part(h, 16)) * APART - x, dz = (a + part(h, 32)) * APART - z, d2 = (dx * dx + dz * dz) / (r * r);
                if (d2 >= 1) continue;
                // (a crown is about as high as it is wide; the taller trees have the wider ones)
                double top = high * (0.8 + 0.4 * grown) - Math.min(0.6 * high, r) * (1 - Math.sqrt(1 - d2));
                if (top <= best) continue;
                best = top;
                light = (1 - 0.35 * d2) * (0.86 + 0.28 * part(mix(h), 0));
            }
        }
        double own = Math.min(1, WIDE / wide), is = best > 0 ? 1 : 0;
        // (where no single crowns can be seen the wood is still not a plain: stands of older and younger trees)
        long h = mix(Double.doubleToLongBits(x) * 0x9E3779B97F4A7C15L ^ Double.doubleToLongBits(z));
        double stand = 0.75 + 0.5 * part(h, 0);
        // (the mean height of a dome is a little under its top)
        out[0] = own * best + (1 - own) * cover * high * 0.88 * stand;
        out[1] = own * is + (1 - own) * cover;
        out[2] = own * (best > 0 ? light : 0.7) + (1 - own) * 0.82 * (0.8 + 0.4 * part(h, 16));
    }
}
