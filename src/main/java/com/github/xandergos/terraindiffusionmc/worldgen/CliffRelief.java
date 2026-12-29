package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldRelief;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.world.WorldShapes;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;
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
 * <p>Step two adds the work of water at the foot of the cliffs and big rock shelters:
 * <ul>
 *   <li>a <b>notch</b> along the foot: wave-cut just above the sea on sea cliffs, cut by the
 *   current just above the water on river banks, and elsewhere a shallow sapping undercut (deepest
 *   in sandstone and soft rock, where seeping water and wind loosen the base);</li>
 *   <li><b>alcoves</b>: big arched, dome-roofed recesses in sandstone walls (as in the canyons of
 *   the American Southwest), fewer in soft sediment and limestone.</li>
 * </ul>
 * Nothing is cut below a river's water line, so the water never stands beside a dry hollow.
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
    /**
     * Share of that displacement in worlds whose walls have measured shapes ({@link WorldShapes}): their ground brings its own ledges and
     * faces, and rows moved the full way broke them up again (wiki: Hills and Cliffs, "Walls in blocks").
     */
    private static final float MEASURED_ROWS = 0.5f;
    /** The face moves from this slope (rise over run) up, fully from SLOPE_FULL. */
    private static final float SLOPE_MIN = 0.6f, SLOPE_FULL = 1.6f;
    /** Deepest foot notch (wave-cut, river-cut, elsewhere) and alcove, metres. */
    private static final float NOTCH_SEA_M = 15f, NOTCH_RIVER_M = 11f, NOTCH_DRY_M = 7f, ALCOVE_M = 24f;
    /** Alcove cells, metres: at most one alcove per cell. */
    private static final double ALCOVE_CELL_M = 75.0;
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
        /** What of {@link #amp} the rows really move by the hardness of their rock (notches and alcoves are apart from this). */
        float rowAmp;
        /** Rows that any displacement can reach: outside them nothing changes. */
        int lo, hi;
        /** Bedding period (blocks) and strength, by rock province. */
        float bedPeriod, bedAmp;
        /** Foot notch: centre row, half height (rows), depth (blocks); depth 0 for none. */
        float notchY, notchHalf, notchDepth;
        /** Lowest ground within ten blocks downhill (block y). */
        float foot;
        /** Rows at or below this are under river water at the foot: never cut there. */
        int dryAbove;
        /** Alcoves at this column: offset along the wall from the centre, unused, centre row, half width, half height, depth (blocks), 6 per alcove. */
        float[] alcoves;
        int alcoveCount;
        /** Height each row lo..hi is cut to, filled as asked (NaN: not yet); null until asked. */
        float[] rows;
        boolean rowsSet;
    }

    /** Columns cached per thread: 64 x 64, so the checks' walks around a chunk do not evict its own columns. */
    private static final int CACHE = 4096;
    private static final ThreadLocal<ColumnState[]> COLUMNS = ThreadLocal.withInitial(() -> {
        ColumnState[] a = new ColumnState[CACHE];
        for (int i = 0; i < CACHE; i++) a[i] = new ColumnState();
        return a;
    });

    /**
     * Density to add at (x, y, z) to the column density {@code surface - y}: zero away from steep
     * ground, outside the rows a displacement can reach, or in worlds without cliff relief.
     *
     * <p>Each row of a column is moved on its own, so the rock a row would gain or lose is checked
     * against the columns along the slope before it is kept, the way a real face weathers:
     * <ul>
     *   <li>a recess is only cut where the air reaches it from the open face, so nothing is
     *   hollowed out behind a skin of rock (no sealed pockets, no shells that break open into
     *   pits);</li>
     *   <li>rock standing out over air must be joined to the face on its own row, and may reach
     *   out at most as far as it is thick: a thinner overhang has fallen.</li>
     * </ul>
     */
    public static double offset(int x, int y, int z, int surface) {
        if (!WorldRelief.cliffs()) return 0.0;
        ColumnState c = column(x, z, surface);
        if (c.amp <= 0f || y < c.lo || y > c.hi) return 0.0;
        float s = rowHeight(c, y);
        boolean base = y < surface, raw = y < s;
        if (raw) {
            // the slab this rock belongs to: if it stands over air it must hold
            int bottom = y, thick = 1;
            while (y - bottom < WALK && solidRaw(c, bottom - 1)) bottom--;
            if (y - bottom < WALK) {
                while (thick < WALK && solidRaw(c, bottom + thick)) thick++;
                if (thick < MIN_SLAB || !holds(c, bottom, thick)) return base ? y - surface - 0.5 : 0.0;
            }
            // a sliver: rock with nothing beside it on this row in x or in z, where the ground itself is wider
            if (sliver(c, y, base)) return base ? y - surface - 0.5 : 0.0;
            // rock standing out of the ground needs rock behind and beside it: no needles on summits and spurs
            if (!base && beside(c, y) < 5) return 0.0;
            // rock added on top of a sliver falls with it
            if (!base) for (int q = y - 1; q >= surface - 1 && q > y - WALK; q--) if (sliver(c, q, q < surface)) return 0.0;
        } else if (base && !open(c, y)) {
            return 0.0;
        }
        return s - surface;
    }

    /** Thinnest overhang left standing, in blocks: a one-block shelf breaks off. */
    private static final int MIN_SLAB = 2;

    /**
     * Rock of row y one block thick in x or in z (a fin or a lone column). Moving the rows makes them where neighbouring
     * columns move by different amounts or in different directions, on crests, spurs and the corners of buttresses;
     * joints do not leave plates of rock a few metres thick standing by themselves. Fins of the ground itself
     * ({@code base} rock whose neighbours on the heightmap are no higher) are left alone.
     */
    private static boolean sliver(ColumnState c, int y, boolean base) {
        ColumnState w = near(c, -1, 0), e = near(c, 1, 0);
        if (!solidRaw(w, y) && !solidRaw(e, y) && (!base || y < w.surface || y < e.surface)) return true;
        ColumnState n = near(c, 0, -1), s = near(c, 0, 1);
        return !solidRaw(n, y) && !solidRaw(s, y) && (!base || y < n.surface || y < s.surface);
    }

    /** How many of the eight columns around stand at row y. */
    private static int beside(ColumnState c, int y) {
        int n = 0;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) if ((dx | dz) != 0 && solidRaw(near(c, dx, dz), y)) n++;
        return n;
    }

    private static ColumnState near(ColumnState c, int dx, int dz) {
        return column(c.x + dx, c.z + dz, heightAt(c.x + dx, c.z + dz));
    }

    /** Raw state of row y of a column: solid after its own displacement, before the checks. */
    private static boolean solidRaw(ColumnState c, int y) {
        if (c.amp <= 0f || y < c.lo || y > c.hi) return y < c.surface;
        return y < rowHeight(c, y);
    }

    /** Most columns walked along the slope by the checks. */
    private static final int WALK = 12;

    private static ColumnState step(ColumnState c, int k, int sign) {
        int px = (int) Math.round(ExactPlaces.of(c.x, sign * k * c.ux)), pz = (int) Math.round(ExactPlaces.of(c.z, sign * k * c.uz));
        return column(px, pz, heightAt(px, pz));
    }

    /** A cut at row y reaches the open air, from above or downhill through cut rock of the same row. */
    private static boolean open(ColumnState c, int y) {
        if (y + 1 >= c.surface && !solidRaw(c, y + 1)) return true;
        for (int k = 1; k <= WALK; k++) {
            ColumnState n = step(c, k, -1);
            if (n == c) continue;
            if (solidRaw(n, y)) return false;
            if (y >= n.surface) return true;
        }
        return false;
    }

    /**
     * A slab of rock (rows bottom .. bottom + thick - 1 of a column) with air under it holds if,
     * walking uphill along its bottom row, it joins rock standing on the row below, no further
     * away than the slab is thick: an overhang deeper than its thickness breaks off and falls.
     */
    private static boolean holds(ColumnState c, int bottom, int thick) {
        for (int k = 1; k <= Math.min(WALK, thick + 1); k++) {
            ColumnState n = step(c, k, 1);
            if (n == c) continue;
            if (!solidRaw(n, bottom)) return false;      // not joined to the face on its row
            if (solidRaw(n, bottom - 1)) return k <= thick;
        }
        return false;
    }

    /**
     * Rows of the column at (x, z) that cliff relief can change, {lo, hi}, or null when it leaves
     * the column alone (gentle ground, small scales, older worlds).
     */
    public static int[] band(int x, int z) {
        return band(x, z, heightAt(x, z));
    }

    /** {@link #band(int, int)} of a column whose ground is at {@code surface}. */
    public static int[] band(int x, int z, int surface) {
        if (!WorldRelief.cliffs()) return null;
        ColumnState c = column(x, z, surface);
        return c.amp > 0f ? new int[]{c.lo, c.hi} : null;
    }

    /** Height the row y of a column is cut to (the heightmap read along the slope), cached per column. */
    private static float rowHeight(ColumnState c, int y) {
        if (!c.rowsSet) {
            int n = c.hi - c.lo + 1;
            if (c.rows == null || c.rows.length < n) c.rows = new float[Math.max(n, 64)];
            java.util.Arrays.fill(c.rows, 0, n, Float.NaN);
            c.rowsSet = true;
        }
        int i = y - c.lo;
        float v = c.rows[i];
        if (Float.isNaN(v)) {
            v = shifted(c.x, y, c.z, c);
            c.rows[i] = v;
        }
        return v;
    }

    private static float shifted(int x, int y, int z, ColumnState c) {
        float d = c.rowAmp == 0f ? 0f : c.rowAmp * Math.max(-1.3f, Math.min(1.3f,
                hardness(x, z, y, c) + 0.3f * ROUGH.at(x / 20.0, y / 8f, z / 20.0)));
        if (c.notchDepth > 0f) {
            float t = (y - c.notchY) / c.notchHalf;
            if (t > -1.6f && t < 2.5f) {
                // rounded roof, flatter floor: the notch is cut from the bottom up
                float prof = t < 0f ? 1f - t * t / 2.56f : (float) Math.exp(-0.5 * t * t);
                d -= c.notchDepth * prof * (0.8f + 0.25f * ROUGH.at(ExactPlaces.of(x / 16.0) + 31f, ExactPlaces.of(z / 16.0) - 17f));
            }
        }
        for (int k = 0; k < c.alcoveCount; k++) {
            int o = 6 * k;
            float ax = c.alcoves[o] / c.alcoves[o + 3];
            float ay = (y - c.alcoves[o + 2]) / c.alcoves[o + 4];
            // flat floor, dome roof
            if (ay < 0f) ay *= 1.8f;
            float r2 = ax * ax + ay * ay;
            if (r2 < 1f) d -= c.alcoves[o + 5] * (float) Math.sqrt(1f - r2);
        }
        // nothing is cut below a river's water line, nor into the top rows (the rim stays a solid
        // cap, so no loose blocks are left on it)
        if (d < 0f && (y <= c.dryAbove || y >= c.hi - 3)) d = 0f;
        if (d == 0f) return c.surface;
        // a row moved in (out) is as low (high) as the lowest (highest) ground along the way, so a
        // cut never stops at the far wall of a narrow canyon
        float shifted = heightBilinear(ExactPlaces.of(x, d * c.ux), ExactPlaces.of(z, d * c.uz));
        for (int k = 1; k <= 2; k++) {
            float t = k / 3f;
            float h = heightBilinear(ExactPlaces.of(x, t * d * c.ux), ExactPlaces.of(z, t * d * c.uz));
            shifted = d < 0f ? Math.min(shifted, h) : Math.max(shifted, h);
        }
        return shifted;
    }

    /**
     * What to add to a place for its slot in a cache. In the last 512 blocks before the seam of a planet and near its poles two places are asked
     * in turn for every single row, one a whole or half a circumference west of the other. Those lengths are multiples of every cache's width,
     * so both had the same slot and threw each other out each time. There, and nowhere else, the western one gets a slot of its own.
     */
    static int twin(int x, int z, int away) {
        if (x >= 0 || !WorldPlanet.active()) return 0;
        return x < 16 - WorldPlanet.periodBlocks() / 2 || WorldPlanet.poleBlocks() - Math.abs(z) < LocalTerrainProvider.POLE_BAND + 16 ? away : 0;
    }

    private static ColumnState column(int x, int z, int surface) {
        long stamp = LocalTerrainProvider.cacheStamp();
        int t = twin(x, z, 32), slot = ((x + t & 63) << 6) | (z + t & 63);
        ColumnState c = COLUMNS.get()[slot];
        if (c.x == x && c.z == z && c.stamp == stamp && c.surface == surface) return c;
        c.x = x;
        c.z = z;
        c.stamp = stamp;
        c.surface = surface;
        c.amp = 0f;
        c.rowsSet = false;

        float res = WorldPipelineModelConfig.nativeResolution() / WorldScaleManager.getCurrentScale();
        float ampBlocks = AMP_M / res;
        if (ampBlocks < 0.75f) return c;   // blocks too big for any of this to show

        // slope from the heights two blocks either side, across tile borders
        float gx = (heightAt(x + 2, z) - heightAt(x - 2, z)) / 4f;
        float gz = (heightAt(x, z + 2) - heightAt(x, z - 2)) / 4f;
        float g = (float) Math.sqrt(gx * gx + gz * gz);
        float w = smoothstep(SLOPE_MIN, SLOPE_FULL, g);
        if (w <= 0f) return c;
        // the direction the rows move in, from a wider stencil: neighbouring columns move the
        // same way, so the rows they cut and build join up along the face
        float sx = 0f, sz = 0f;
        for (int o = -2; o <= 2; o += 2) {
            sx += heightAt(x + 3, z + o) - heightAt(x - 3, z + o);
            sz += heightAt(x + o, z + 3) - heightAt(x + o, z - 3);
        }
        float sg = (float) Math.sqrt(sx * sx + sz * sz);
        if (sg > 1e-3f) {
            c.ux = sx / sg;
            c.uz = sz / sg;
        } else {
            c.ux = gx / g;
            c.uz = gz / g;
        }
        // the contrast between the layers comes and goes along the cliffs (~1 km)
        float contrast = 0.6f + 0.4f * CONTRAST.GetNoise(x * res / 1100f, z * res / 1100f);
        c.amp = ampBlocks * contrast * w;
        c.rowAmp = WorldShapes.measured() ? MEASURED_ROWS * c.amp : c.amp;
        BiomeClassifier.Province prov = RockCountry.at(x * (double) res, (surface - HeightConverter.seaLevel()) * (double) res, z * (double) res);
        footAndAlcoves(c, prov, res, w);
        float extra = c.notchDepth;
        for (int k = 0; k < c.alcoveCount; k++) extra = Math.max(extra, c.alcoves[6 * k + 5]);
        float reach = 1.3f * c.amp + extra + 0.5f;
        float a = heightBilinear(ExactPlaces.of(x, -reach * c.ux), ExactPlaces.of(z, -reach * c.uz));
        float b = heightBilinear(ExactPlaces.of(x, reach * c.ux), ExactPlaces.of(z, reach * c.uz));
        c.lo = (int) Math.floor(Math.min(a, Math.min(b, surface))) - 1;
        c.hi = (int) Math.ceil(Math.max(a, Math.max(b, surface))) + 1;
        c.lo = Math.min(c.lo, (int) Math.floor(c.foot) - 2);
        if (c.hi - c.lo + 1 > MAX_ROWS) c.lo = c.hi + 1 - MAX_ROWS;

        c.bedPeriod = bedPeriod(prov, res);
        c.bedAmp = bedAmp(prov);
        return c;
    }

    private static float bedPeriod(BiomeClassifier.Province prov, float res) {
        float p = switch (prov) {
            case SANDSTONE, LIMESTONE, SOFT_SEDIMENT, ORDINARY -> 16f / res;
            case VOLCANIC -> 34f / res;
            default -> 0f;
        };
        return p > 0f && p < 2.5f ? 2.5f : p;
    }

    private static float bedAmp(BiomeClassifier.Province prov) {
        return switch (prov) {
            case SANDSTONE, LIMESTONE, SOFT_SEDIMENT, ORDINARY -> 0.55f;
            case VOLCANIC -> 0.45f;
            default -> 0f;
        };
    }

    /**
     * The foot of the face below this column (the lowest ground within ten blocks downhill), the
     * notch cut along it, and the alcoves whose cells are near.
     */
    private static void footAndAlcoves(ColumnState c, BiomeClassifier.Province prov, float res, float w) {
        int x = c.x, z = c.z;
        c.notchDepth = 0f;
        c.dryAbove = Integer.MIN_VALUE;
        c.alcoveCount = 0;
        float foot = c.surface;
        int fx = x, fz = z;
        for (int k = 3; k <= 10; k += 2) {
            int sx = (int) Math.round(ExactPlaces.of(x, -k * c.ux)), sz = (int) Math.round(ExactPlaces.of(z, -k * c.uz));
            int h = heightAt(sx, sz);
            if (h < foot) { foot = h; fx = sx; fz = sz; }
        }
        c.foot = foot;
        int water = waterAt(fx, fz);
        int sea = HeightConverter.seaLevel();
        float faceHeight = heightBilinear(ExactPlaces.of(x, 6 * c.ux), ExactPlaces.of(z, 6 * c.uz)) - foot;
        if (faceHeight >= 5f) {
            if (water != Integer.MIN_VALUE) {
                c.dryAbove = water;
                c.notchY = water + 1.5f;
                c.notchHalf = Math.max(1.2f, 3.5f / res);
                c.notchDepth = w * NOTCH_RIVER_M / res;
            } else if (foot <= sea + 2) {
                c.notchY = sea + 1.5f;
                c.notchHalf = Math.max(1.4f, 5f / res);
                c.notchDepth = w * NOTCH_SEA_M / res;
            } else {
                float soft = prov == BiomeClassifier.Province.SANDSTONE
                        || prov == BiomeClassifier.Province.SOFT_SEDIMENT ? 1f : 0.45f;
                c.notchY = foot + 1.5f;
                c.notchHalf = Math.max(1.2f, 4f / res);
                c.notchDepth = w * soft * NOTCH_DRY_M / res;
            }
            if (c.notchDepth < 0.6f) c.notchDepth = 0f;
        }

        float chance = switch (prov) {
            case SANDSTONE -> 0.55f;
            case SOFT_SEDIMENT -> 0.25f;
            case LIMESTONE -> 0.18f;
            default -> 0f;
        };
        if (chance <= 0f || w < 0.5f || faceHeight < 5f) return;
        double mx = x * (double) res, mz = z * (double) res;
        int ci = (int) Math.floor(mx / ALCOVE_CELL_M), cj = (int) Math.floor(mz / ALCOVE_CELL_M);
        for (int a = -1; a <= 1; a++) {
            for (int b = -1; b <= 1; b++) {
                long h = hash(ci + a, cj + b);
                if (unit(h) >= chance) continue;
                // the cell's point fixes where along the wall the alcove is; its height comes from
                // this column's own face, so it sits on whatever cliff passes near the point
                double pxm = (ci + a + 0.2 + 0.6 * unit(h >>> 13)) * ALCOVE_CELL_M;
                double pzm = (cj + b + 0.2 + 0.6 * unit(h >>> 26)) * ALCOVE_CELL_M;
                double px = ExactPlaces.of(pxm / res), pz = ExactPlaces.of(pzm / res);
                float halfW = (14f + 18f * (float) unit(h >>> 45)) / res;
                float halfH = (6f + 8f * (float) unit(h >>> 39)) / res;
                // along the wall (perpendicular to the slope) within the half width; across it within a cell
                float fromX = (float) (x - px), fromZ = (float) (z - pz);
                float along = fromX * -c.uz + fromZ * c.ux;
                float across = fromX * c.ux + fromZ * c.uz;
                if (Math.abs(along) >= halfW || Math.abs(across) > ALCOVE_CELL_M / res) continue;
                // its height on the wall is fixed by the face around the cell's point, the same for
                // every column, so an alcove is one recess and not a stack of holes up the slope
                float lowP = heightAt((int) Math.round(px), (int) Math.round(pz)), topP = lowP;
                for (int r = 6; r <= 18; r += 6) {
                    for (int q = 0; q < 8; q++) {
                        double ang = q * Math.PI / 4;
                        int hq = heightAt((int) Math.round(px + r * Math.cos(ang)), (int) Math.round(pz + r * Math.sin(ang)));
                        lowP = Math.min(lowP, hq);
                        topP = Math.max(topP, hq);
                    }
                }
                if (topP - lowP < 3f * halfH) continue;   // face too low for it
                float frac = 0.25f + 0.45f * (float) unit(h >>> 51);
                float cy = lowP + halfH + frac * (topP - lowP - 2f * halfH);
                if (c.surface < cy + halfH || foot > cy) continue;   // this column's face does not span it
                float depth = (0.5f + 0.5f * (float) unit(h >>> 20)) * ALCOVE_M / res;
                if (c.alcoves == null) c.alcoves = new float[6 * 9];
                int o = 6 * c.alcoveCount++;
                c.alcoves[o] = along;
                c.alcoves[o + 1] = 0f;
                c.alcoves[o + 2] = cy;
                c.alcoves[o + 3] = halfW;
                c.alcoves[o + 4] = halfH;
                c.alcoves[o + 5] = depth;
            }
        }
    }

    /** River or lake water surface (block y) at a column, or MIN_VALUE. */
    static int waterAt(int x, int z) {
        LocalTerrainProvider provider = LocalTerrainProvider.getInstance();
        int tile = TerrainDiffusionConfig.tileSize();
        int shift = Integer.numberOfTrailingZeros(tile);
        int bx = (x >> shift) << shift, bz = (z >> shift) << shift;
        LocalTerrainProvider.HeightmapData d = provider.fetchHeightmap(bz, bx, bz + tile, bx + tile);
        if (d == null || d.water == null) return Integer.MIN_VALUE;
        short w = d.water[Math.max(0, Math.min(d.height - 1, z - bz))][Math.max(0, Math.min(d.width - 1, x - bx))];
        return w == LocalTerrainProvider.HeightmapData.NO_WATER ? Integer.MIN_VALUE
                : HeightConverter.convertToMinecraftHeight(w);
    }

    private static long hash(int a, int b) {
        long h = a * 0x9E3779B97F4A7C15L ^ b * 0xC2B2AE3D27D4EB4FL ^ 0x2F0B3C5D7E91A3B5L;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }

    private static double unit(long h) {
        return (h & 0x1FFF) / 8192.0;
    }

    static int heightAt(int x, int z) {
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

    static float heightBilinear(double fx, double fz) {
        int x0 = (int) Math.floor(fx), z0 = (int) Math.floor(fz);
        float tx = (float) (fx - x0), tz = (float) (fz - z0);
        float h00 = heightAt(x0, z0), h10 = heightAt(x0 + 1, z0);
        float h01 = heightAt(x0, z0 + 1), h11 = heightAt(x0 + 1, z0 + 1);
        return (h00 * (1 - tx) + h10 * tx) * (1 - tz) + (h01 * (1 - tx) + h11 * tx) * tz;
    }

    /** Columns read around a grid column (blocks): the rock is averaged over them. */
    private static final int[][] SPREAD = {{0, 0}, {4, 0}, {-4, 0}, {0, 4}, {0, -4}};

    /** Spacing (blocks) of the columns whose rock is read; hardness is blended between them. */
    private static final int GRID = 8;

    /** Rock hardness profile of one grid column, rows lo..lo+hard.length-1. */
    private static final class Node {
        int x, z;
        long stamp = Long.MIN_VALUE;
        int lo;
        float[] hard;
    }

    private static final int NODE_CACHE = 256;
    private static final ThreadLocal<Node[]> NODES = ThreadLocal.withInitial(() -> {
        Node[] a = new Node[NODE_CACHE];
        for (int i = 0; i < NODE_CACHE; i++) a[i] = new Node();
        return a;
    });

    /**
     * Hardness at (x, y, z), about -1 (soft, cut back) .. 1 (hard, standing out), blended smoothly
     * between the grid columns around, so neighbouring columns move together and a bed stands out
     * or is cut back as one ledge along the face, not block by block.
     */
    private static float hardness(int x, int z, int y, ColumnState c) {
        int gx = Math.floorDiv(x, GRID), gz = Math.floorDiv(z, GRID);
        float tx = smoothstep(0f, 1f, (x - gx * GRID) / (float) GRID);
        float tz = smoothstep(0f, 1f, (z - gz * GRID) / (float) GRID);
        float h00 = node(gx, gz, c, y), h10 = node(gx + 1, gz, c, y);
        float h01 = node(gx, gz + 1, c, y), h11 = node(gx + 1, gz + 1, c, y);
        return (h00 * (1 - tx) + h10 * tx) * (1 - tz) + (h01 * (1 - tx) + h11 * tx) * tz;
    }

    private static float node(int gx, int gz, ColumnState c, int y) {
        long stamp = LocalTerrainProvider.cacheStamp();
        int t = twin(gx * GRID, gz * GRID, 8);
        Node n = NODES.get()[((gx + t & 15) << 4) | (gz + t & 15)];
        if (n.x != gx || n.z != gz || n.stamp != stamp || n.hard == null
                || y < n.lo || y >= n.lo + n.hard.length) {
            int lo = c.lo, hi = c.hi;
            if (n.x == gx && n.z == gz && n.stamp == stamp && n.hard != null) {
                lo = Math.min(lo, n.lo);
                hi = Math.max(hi, n.lo + n.hard.length - 1);
            }
            lo = Math.min(lo, y);
            hi = Math.max(hi, y);
            if (ExactPlaces.on()) {   // (seldom made anew: the rows are the same whatever the window is)
                lo &= ~63;
                hi |= 63;
            }
            if (hi - lo + 1 > MAX_ROWS) {   // keep the rows around y
                lo = Math.max(lo, y - MAX_ROWS / 2);
                hi = lo + MAX_ROWS - 1;
            }
            n.x = gx;
            n.z = gz;
            n.stamp = stamp;
            n.lo = lo;
            n.hard = profile(gx * GRID, gz * GRID, lo, hi, c.bedPeriod, c.bedAmp);
        }
        return n.hard[y - n.lo];
    }

    /**
     * Hardness by row of the rock around (x, z): its hardness smoothed over five rows, less its
     * mean over 25 rows (so a cliff of one rock does not move as a whole), plus the bedding.
     *
     * <p>The rock is read in five columns a few metres apart and averaged. A bed runs on along the
     * face and keeps its hardness in all five; the patches of a mottled rock (the granite and
     * diorite of a pluton, lobes of a lava pile) and ore specks do not, and average out. Real faces
     * weather back along beds, not around every patch of a different mineral, so massive rock
     * stands as a plain wall instead of being pitted where its colour changes.
     *
     * <p>In worlds of 1 block = 1 metre each row depends on its place alone. At the other scales it also depends, very rarely
     * and by very little, on the window of rows, and so on the column that asked first: ore at its lower end, the rounding of
     * the sums, and the bedding of that column's province where two provinces meet. Those worlds stay as they are.
     */
    private static float[] profile(int x, int z, int lo, int hi, float bedPeriod, float bedAmp) {
        int n = hi - lo + 1, pad = 14;
        float[] raw = new float[n + 2 * pad];
        int y0 = lo - pad;
        boolean own = ExactPlaces.on();
        for (int[] o : SPREAD) {
            Geology.Column geo = new Geology.Column(x + o[0], z + o[1]);
            float prev = 0f;
            for (int k = 1; own && k <= 32; k++) {   // the first rock under the window that is no ore
                float r = rowHardness(geo, y0 - k);
                if (Float.isNaN(r)) continue;
                prev = r;
                break;
            }
            for (int k = 0; k < raw.length; k++) {
                float r = rowHardness(geo, y0 + k);
                // ore pockets weather with their host rock: they are specks in a bed, not beds
                if (Float.isNaN(r)) r = prev;
                raw[k] += r / SPREAD.length;
                prev = r;
            }
        }
        float[] pre = new float[raw.length + 1];
        for (int k = 0; k < raw.length; k++) pre[k + 1] = pre[k] + raw[k];
        // bedding: beds of random resistance every bedPeriod rows, their planes undulating a little
        float res = WorldPipelineModelConfig.nativeResolution() / WorldScaleManager.getCurrentScale();
        if (own) {
            BiomeClassifier.Province prov = BiomeClassifier.province(x * (double) res, z * (double) res);
            bedPeriod = bedPeriod(prov, res);
            bedAmp = bedAmp(prov);
        }
        float shift = bedPeriod > 0f ? 1.5f * bedPeriod * BED_SHIFT.GetNoise(x * res / 600f, z * res / 600f) : 0f;
        float[] hard = new float[n];
        for (int i = 0; i < n; i++) {
            int k = i + pad;
            float near = (raw[k - 2] + 2f * raw[k - 1] + 3f * raw[k] + 2f * raw[k + 1] + raw[k + 2]) / 9f;
            float mean = (pre[k + 13] - pre[k - 12]) / 25f;
            if (own) {
                float sum = 0f;
                for (int q = k - 12; q < k + 13; q++) sum += raw[q];
                mean = sum / 25f;
            }
            float h = 1.4f * (near - mean);
            if (bedAmp > 0f) h += bedAmp * bedding((lo + i + shift) / bedPeriod);
            hard[i] = Math.max(-1f, Math.min(1f, h));
        }
        return hard;
    }

    /** Hardness of a row of a column of rock; NaN: ore. */
    private static float rowHardness(Geology.Column geo, int y) {
        float r = WorldRelief.hills() ? geo.resistance(y) : Float.NaN;
        return Float.isNaN(r) ? rockHardness(geo.blockAt(y, Geology.Column.ROLE_CLIFF)) : r;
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

    /** How well a rock resists weathering, -1..1; NaN for ore, which weathers with its host rock. */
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
        if (path.contains("_ore")) return Float.NaN;   // ore pockets: as hard as their host
        return 0f;
    }

    private static float smoothstep(float a, float b, float x) {
        float u = Math.max(0f, Math.min(1f, (x - a) / (b - a)));
        return u * u * (3f - 2f * u);
    }
}
