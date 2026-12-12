package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldRelief;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Step one of 2.5D terrain ({@link WorldRelief#CLIFFS} worlds): cliffs eroded layer by layer.
 *
 * <p>The terrain is a heightmap, so every column is solid up to one height and nothing overhangs.
 * Here, near steep ground, each block row of the terrain is moved sideways a few metres, along
 * the slope: out of the face where the rock is hard (sandstone, limestone, basalt, granite), into
 * it where the rock is soft (shale, mudstone, tuff, the terracotta beds). A row is moved by
 * reading the heightmap a little uphill (out) or downhill (in) of the block, so it works on walls
 * of any steepness, vertical canyon walls included, and a hard row that stands out over a soft
 * one is an overhang. The hardness is read from the same rock {@link Geology} draws on cliff
 * faces, so ledges, cornices and roofs follow the hard bands and recesses, rock shelters and
 * alcoves the soft ones; thin bedding (sedimentary rock) or flow layering (volcanic rock) adds
 * smaller ledges between them, and a little 3D noise keeps the faces irregular.
 *
 * <p>The displacement is set in metres and converted with the world scale, so it only shows where
 * blocks are small (scales 4 and up). The heightmap itself, and everything read from it (biomes,
 * rivers, the surface rules' slope), is unchanged.
 */
public final class CliffRelief {
    private CliffRelief() {
    }

    /** Largest horizontal displacement, metres (hard ledge out, or soft recess in). */
    private static final float AMP_M = 13f;
    /** The face moves from this slope (rise over run) up, fully from SLOPE_FULL. */
    private static final float SLOPE_MIN = 0.6f, SLOPE_FULL = 1.6f;
    /** Most rows of hardness kept per column. */
    private static final int MAX_ROWS = 640;

    private static final FastNoiseLite ROUGH = noise(73_331, 2);
    private static final FastNoiseLite CONTRAST = noise(73_557, 2);
    private static final FastNoiseLite BED_SHIFT = noise(73_771, 1);

    private static FastNoiseLite noise(int seed, int octaves) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(1f);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(octaves);
        return n;
    }

    /** Per-column state: slope direction, how far rows may move, and the rock's hardness profile. */
    private static final class ColumnState {
        int x, z;
        long stamp = Long.MIN_VALUE;
        int surface;
        /** Uphill unit vector. */
        float ux, uz;
        /** Displacement amplitude in blocks (slope weight and regional contrast included); 0: left alone. */
        float amp;
        /** Rows that any displacement can reach: outside them nothing changes. */
        int lo, hi;
        /** Bedding period (blocks) and strength, by rock province. */
        float bedPeriod, bedAmp;
        /** Centred, smoothed hardness by row from {@code lo}; null until needed. */
        float[] hard;
    }

    private static final int CACHE = 1024;
    private static final ThreadLocal<ColumnState[]> COLUMNS = ThreadLocal.withInitial(() -> {
        ColumnState[] a = new ColumnState[CACHE];
        for (int i = 0; i < CACHE; i++) a[i] = new ColumnState();
        return a;
    });

    /**
     * Density to add at (x, y, z) to the column density {@code surface - y}: zero away from steep
     * ground, outside the rows a displacement can reach, or in worlds without cliff relief.
     */
    public static double offset(int x, int y, int z, int surface) {
        if (!WorldRelief.cliffs()) return 0.0;
        ColumnState c = column(x, z, surface);
        if (c.amp <= 0f || y < c.lo || y > c.hi) return 0.0;
        float d = c.amp * Math.max(-1.3f, Math.min(1.3f,
                hardness(c, y) + 0.3f * ROUGH.GetNoise(x / 12f, y / 6f, z / 12f)));
        float shifted = heightBilinear(x + d * c.ux, z + d * c.uz);
        return shifted - surface;
    }

    private static ColumnState column(int x, int z, int surface) {
        long stamp = LocalTerrainProvider.cacheStamp();
        int slot = ((x & 31) << 5) | (z & 31);
        ColumnState c = COLUMNS.get()[slot];
        if (c.x == x && c.z == z && c.stamp == stamp && c.surface == surface) return c;
        c.x = x;
        c.z = z;
        c.stamp = stamp;
        c.surface = surface;
        c.hard = null;
        c.amp = 0f;

        float res = WorldPipelineModelConfig.nativeResolution() / WorldScaleManager.getCurrentScale();
        float ampBlocks = AMP_M / res;
        if (ampBlocks < 0.75f) return c;   // blocks too big for any of this to show

        // slope from the heights two blocks either side, across tile borders
        float gx = (heightAt(x + 2, z) - heightAt(x - 2, z)) / 4f;
        float gz = (heightAt(x, z + 2) - heightAt(x, z - 2)) / 4f;
        float g = (float) Math.sqrt(gx * gx + gz * gz);
        float w = smoothstep(SLOPE_MIN, SLOPE_FULL, g);
        if (w <= 0f) return c;
        c.ux = gx / g;
        c.uz = gz / g;
        // the contrast between the layers comes and goes along the cliffs (~1 km)
        float contrast = 0.6f + 0.4f * CONTRAST.GetNoise(x * res / 1100f, z * res / 1100f);
        c.amp = ampBlocks * contrast * w;
        float reach = 1.3f * c.amp + 0.5f;
        float a = heightBilinear(x - reach * c.ux, z - reach * c.uz);
        float b = heightBilinear(x + reach * c.ux, z + reach * c.uz);
        c.lo = (int) Math.floor(Math.min(a, Math.min(b, surface))) - 1;
        c.hi = (int) Math.ceil(Math.max(a, Math.max(b, surface))) + 1;
        if (c.hi - c.lo + 1 > MAX_ROWS) c.lo = c.hi + 1 - MAX_ROWS;

        BiomeClassifier.Province prov = BiomeClassifier.province(x * (double) res, z * (double) res);
        switch (prov) {
            case SANDSTONE, LIMESTONE, SOFT_SEDIMENT, ORDINARY -> { c.bedPeriod = 16f / res; c.bedAmp = 0.55f; }
            case VOLCANIC -> { c.bedPeriod = 34f / res; c.bedAmp = 0.45f; }
            default -> { c.bedPeriod = 0f; c.bedAmp = 0f; }
        }
        if (c.bedPeriod > 0f && c.bedPeriod < 2.5f) c.bedPeriod = 2.5f;
        return c;
    }

    private static int heightAt(int x, int z) {
        LocalTerrainProvider provider = LocalTerrainProvider.getInstance();
        int tile = TerrainDiffusionConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(tile);
        int bx = (x >> shift) << shift, bz = (z >> shift) << shift;
        LocalTerrainProvider.HeightmapData d = provider.fetchHeightmap(bz, bx, bz + tile, bx + tile);
        if (d == null || d.heightmap == null) return 0;
        int lx = Math.max(0, Math.min(d.width - 1, x - bx));
        int lz = Math.max(0, Math.min(d.height - 1, z - bz));
        return HeightConverter.convertToMinecraftHeight(d.heightmap[lz][lx]);
    }

    private static float heightBilinear(float fx, float fz) {
        int x0 = (int) Math.floor(fx), z0 = (int) Math.floor(fz);
        float tx = fx - x0, tz = fz - z0;
        float h00 = heightAt(x0, z0), h10 = heightAt(x0 + 1, z0);
        float h01 = heightAt(x0, z0 + 1), h11 = heightAt(x0 + 1, z0 + 1);
        return (h00 * (1 - tx) + h10 * tx) * (1 - tz) + (h01 * (1 - tx) + h11 * tx) * tz;
    }

    /**
     * Hardness at row y, about -1 (soft, cut back) .. 1 (hard, standing out): the rock's own
     * hardness smoothed over five rows, less its mean over 25 rows (so a cliff of one rock does not
     * move as a whole), plus the bedding.
     */
    private static float hardness(ColumnState c, int y) {
        if (c.hard == null) fill(c);
        int i = y - c.lo;
        return i >= 0 && i < c.hard.length ? c.hard[i] : 0f;
    }

    private static void fill(ColumnState c) {
        Geology.Column geo = new Geology.Column(c.x, c.z);
        int n = c.hi - c.lo + 1, pad = 14;
        float[] raw = new float[n + 2 * pad];
        int y0 = c.lo - pad;
        for (int k = 0; k < raw.length; k++) {
            raw[k] = rockHardness(geo.blockAt(y0 + k, Geology.Column.ROLE_CLIFF));
        }
        float[] pre = new float[raw.length + 1];
        for (int k = 0; k < raw.length; k++) pre[k + 1] = pre[k] + raw[k];
        // bedding: beds of random resistance every bedPeriod rows, their planes undulating a little
        float res = WorldPipelineModelConfig.nativeResolution() / WorldScaleManager.getCurrentScale();
        float shift = c.bedPeriod > 0f
                ? 1.5f * c.bedPeriod * BED_SHIFT.GetNoise(c.x * res / 600f, c.z * res / 600f) : 0f;
        float[] hard = new float[n];
        for (int i = 0; i < n; i++) {
            int k = i + pad;
            float near = (raw[k - 2] + 2f * raw[k - 1] + 3f * raw[k] + 2f * raw[k + 1] + raw[k + 2]) / 9f;
            float mean = (pre[k + 13] - pre[k - 12]) / 25f;
            float h = 1.4f * (near - mean);
            if (c.bedAmp > 0f) h += c.bedAmp * bedding((c.lo + i + shift) / c.bedPeriod);
            hard[i] = Math.max(-1f, Math.min(1f, h));
        }
        c.hard = hard;
    }

    /** Resistance of the bed at position t (in bed periods): a random value per bed, its edges eased over a fifth of a bed. */
    private static float bedding(float t) {
        int k = (int) Math.floor(t);
        float f = t - k;
        float a = bedValue(k), b = bedValue(k + 1);
        float e = smoothstep(0.8f, 1f, f);
        return a + (b - a) * e;
    }

    private static float bedValue(int k) {
        long h = k * 0x9E3779B97F4A7C15L + 0x632BE59BD9B4E019L;
        h ^= h >>> 31;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 29;
        return ((h >>> 40) & 0xFFFF) / 32767.5f - 1f;
    }

    private static final ConcurrentHashMap<Block, Float> HARDNESS = new ConcurrentHashMap<>();

    /** How well a rock resists weathering, -1..1. */
    static float rockHardness(BlockState s) {
        if (s == null) return 0f;
        return HARDNESS.computeIfAbsent(s.getBlock(), CliffRelief::classify);
    }

    private static float classify(Block b) {
        if (b == Blocks.SANDSTONE || b == Blocks.SMOOTH_SANDSTONE || b == Blocks.RED_SANDSTONE
                || b == Blocks.SMOOTH_RED_SANDSTONE) return 0.9f;
        if (b == Blocks.BASALT || b == Blocks.SMOOTH_BASALT || b == Blocks.GRANITE) return 1f;
        if (b == Blocks.DIORITE || b == Blocks.POLISHED_DIORITE || b == Blocks.DEEPSLATE) return 0.8f;
        if (b == Blocks.ANDESITE || b == Blocks.STONE || b == Blocks.BLACKSTONE) return 0.6f;
        if (b == Blocks.CALCITE) return 0.2f;
        if (b == Blocks.TUFF) return -0.6f;
        if (b == Blocks.PACKED_MUD || b == Blocks.CLAY || b == Blocks.MUD) return -1f;
        String path = BuiltInRegistries.BLOCK.getKey(b).getPath();
        if (path.contains("terracotta")) return -0.8f;
        if (path.contains("_ore")) return 0.3f;
        return 0f;
    }

    private static float smoothstep(float a, float b, float x) {
        float u = Math.max(0f, Math.min(1f, (x - a) / (b - a)));
        return u * u * (3f - 2f * u);
    }
}
