package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.hydro.RiverHydraulics;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.hydro.SteepWater;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldBrooks;
import com.github.xandergos.terraindiffusionmc.world.WorldTerrain;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;

import java.util.Arrays;

/**
 * Cuts the river courses of {@link RiverRouter} into a window of block elevations and gives the
 * water level of every channel pixel.
 *
 * <p>Across a channel the bed lies below the water level, and every channel column holds at
 * least one block of water whatever the block heights round to, so no column of ground is left
 * standing across a river where its level steps down a block. Beside it the banks rise from
 * just above the water, cutting whatever stands higher and building a bank wherever the ground
 * lies below the water, and blend back into the untouched terrain further out. Channels are at
 * least two blocks wide (one block since relief version 7, whose streams start that narrow).
 *
 * <p>In worlds since terrain version 3 ({@link WorldTerrain#naturalRivers()}) the bed is shaped:
 * its deepest line swings towards the outer bank of a bend, where the bank is cut steep, while a
 * point bar slopes gently up to the inner bank and in tight bends stands out of the water; pools
 * deepen the bends and riffles shallow the stretches between; braided reaches spread wide and
 * shallow around bars; and the bed has a little texture of its own. Banks vary along the river,
 * from low beaches to steep cuts and, here and there, terraces. Where the ground lies below the
 * water the river builds a natural levee that slopes gently away instead of a wall, which out in
 * the sea becomes the lobe of land a delta's channel runs through.
 *
 * <p>Since relief version 7 the bed follows the models of {@link Riverbed} instead (bend pools
 * and point bars after pyRiverBed, riffles and pools, step-pools), and every channel column
 * carries its grain size and unit for the riverbed feature. Only the bed under the water
 * changes: which columns hold water, its level and the banks are as before.
 *
 * <p>A lake fills its basin: wherever the ground lies below its level, near the samples below that
 * level, water stands at the level over the untouched ground, and channel banks are not built.
 *
 * <p>A pixel is carved only by the rivers of its own coarse cell (see {@link RiverRouter}), so
 * the result is a function of the pixel alone, whichever tile computes it. The window passed in
 * should be one pixel wider than the tile on every side: the ground next to water is raised where
 * needed so the water cannot spill, which looks at neighbouring pixels.
 */
final class RiverCarver {
    static final short NO_WATER = Short.MIN_VALUE;
    /**
     * The current of a column without water that lies in a river's channel: a bar standing out
     * of the water, or the worn-down point where two rivers meet (terrain version 4).
     */
    static final short BAR = 1;
    /** Cut (m) of a river under which its channel over the sea bed runs out into it. */
    private static final float SEA_FADE_M = 8f;
    /** Floats per confluence record (terrain version 4): native i, j, half width (m), cell i, cell j, reach. */
    private static final int JREC = 6;
    private static final float RES = WorldPipelineModelConfig.nativeResolution();
    private static final float BANK_SLOPE = 0.35f;
    /** Bed texture (about six blocks across), bank character (about 40), terraces (about 150), braid bars. */
    private static final FastNoiseLite BED = noise(0x5EB, 1f / 6f), BANK = noise(0xBA2C, 1f / 40f),
            TERRACE = noise(0x7E2A, 1f / 150f), BARS = noise(0xB2A1D, 1f);

    private RiverCarver() {
    }

    /**
     * Water surface (m) per pixel ({@link #NO_WATER} where none) and the current: angle in the high byte, strength in the low;
     * the bed ({@link Riverbed}) and the speed of the water ({@link RiverHydraulics#code}) per pixel, or null. */
    record Result(short[] water, short[] flow, byte[] bed, byte[] speed) {
    }

    /**
     * The water of a window of native pixels as it is in the game. A pixel is a block of 30 m to {@link #carve} there, also
     * upwards: a lake shallower than that, and all water less than that over the sea, is lost or lies at the sea's level.
     * Rivers have the level they were routed at: {@link Rapids} made for blocks of 30 m would move it by tens of metres, those of
     * the game move it by a block or three. Written beside the carving, which it does not change.
     */
    static final class Exact {
        /** The game's blocks, by which water has a surface of its own or is the sea's. */
        final int scale;
        /** Height of the water's surface (whole m), {@link #NO_WATER} where none; 0 where it is the sea's in the game. */
        final short[] surface;
        /** Half the width (m) of the channel here, one of the game's blocks across at the least; more than a pixel in a lake. */
        final float[] half;
        /** 0 dry, 1 flowing, 2 still water (a lake, an old loop of a river). */
        final byte[] kind;

        Exact(int size, int scale) {
            this.scale = scale;
            surface = new short[size];
            Arrays.fill(surface, NO_WATER);
            half = new float[size];
            kind = new byte[size];
        }

        private void lake(int p, short level, short ground) {
            int y = yOf(level, scale);
            if (y <= yOf((short) 0, scale) || yOf(ground, scale) >= y) return;
            surface[p] = level;
            half[p] = RES;
            kind[p] = 2;
        }

        private void channel(int p, short level, boolean still) {
            surface[p] = yOf(level, scale) > yOf((short) 0, scale) ? level : 0;
            kind[p] = (byte) (still ? 2 : 1);
        }
    }

    /** What the nearest channel says about each pixel. */
    private static final class Near {
        final float[] best, d, n, level, hw, depth, reach, di, dj, slope, along, curv, braid, detail;
        /** Valley floor (m) the nearest channel keeps flat beyond its banks' foot (0 for most rivers). */
        final float[] floor;
        final int[] salt;
        /** The reach that gave the nearest channel, and the nearest channel of any other reach. */
        final int[] rid;
        final float[] best2, d2, hw2;
        /**
         * Whether the nearest point of the nearest channel, and of the nearest other channel, is
         * the end of a tributary where it meets its river (past its last vertex): the bank
         * across the river from a tributary's mouth is not the point between the two.
         */
        final boolean[] cap, cap2;
        /**
         * Terrain version 4 (null before): from the pixel to the nearest point of the nearest
         * channel's centre line, and of the nearest other channel's (native pixels); that other
         * channel's direction of flow there; and the reach it belongs to. They tell the point of
         * land between two rivers that meet from the banks beside them.
         */
        final float[] toI, toJ, toI2, toJ2, di2, dj2;
        final int[] rid2;
        /**
         * Terrain version 4 (null before): the frame braid bars and pools are laid out in. {@code
         * an} is the distance down the reach counted in local half widths (summed segment by
         * segment, so a river that widens quickly does not squeeze the pattern into stripes across
         * it, as the distance from the source divided by the local half width did); {@code nl} is
         * the signed distance (m) from the line of the nearest segment, carried straight on past
         * its ends so bars do not fan out into rings and wedges around its vertices. Both run on
         * past a segment's ends.
         */
        final float[] an, nl;
        /** Relief version 7 (null before): the water level and reach of the nearest other channel. */
        final float[] level2, reach2;
        /**
         * Relief version 7 (null before), for the bed ({@link Riverbed}): the phase-lagged
         * curvature, the bend envelope, the water-surface slope, the D50 (m) and the mean depth
         * (m) of the nearest channel.
         */
        final float[] cLag, bendEnv, bedSlope, d50, meanDepth;
        /** Relief version 7: the free riffle-pool wavelength (half widths) of the nearest channel; negative in still water. */
        final float[] freeWave;
        /**
         * Relief version 7: the flood plain (m) kept beyond the nearest channel's bank and the rise
         * of its valley's sides beyond that ({@code ValleyShape}); a plain under 0 where unknown.
         */
        final float[] plain, side;
        /** Relief version 7: how far (m) the nearest channel fills low ground; and the nearest other one, with its flood plain. */
        final float[] fill, fill2, plain2;
        /** Relief version 7: that other channel's valley side, slope and bend (1 outside a tight one, -1 inside). */
        final float[] side2, slope2, outer2;
        /** Relief version 7: deepest (m) the ground beside the nearest channel, and beside that other one, may be cut. */
        final float[] cut, cut2;
        /** Relief version 7: the mean speed (m/s) of the nearest channel ({@link RiverHydraulics}). */
        final float[] speed;

        Near(int size, boolean v4, boolean v7) {
            level2 = v7 ? new float[size] : null;
            reach2 = v7 ? new float[size] : null;
            cLag = v7 ? new float[size] : null;
            bendEnv = v7 ? new float[size] : null;
            bedSlope = v7 ? new float[size] : null;
            d50 = v7 ? new float[size] : null;
            meanDepth = v7 ? new float[size] : null;
            freeWave = v7 ? new float[size] : null;
            plain = v7 ? new float[size] : null;
            side = v7 ? new float[size] : null;
            fill = v7 ? new float[size] : null;
            fill2 = v7 ? new float[size] : null;
            plain2 = v7 ? new float[size] : null;
            side2 = v7 ? new float[size] : null;
            cut = v7 ? new float[size] : null;
            cut2 = v7 ? new float[size] : null;
            slope2 = v7 ? new float[size] : null;
            outer2 = v7 ? new float[size] : null;
            speed = v7 ? new float[size] : null;
            best = new float[size];
            Arrays.fill(best, Float.MAX_VALUE);
            d = new float[size];
            n = new float[size];
            level = new float[size];
            hw = new float[size];
            depth = new float[size];
            reach = new float[size];
            di = new float[size];
            dj = new float[size];
            slope = new float[size];
            along = new float[size];
            curv = new float[size];
            braid = new float[size];
            detail = new float[size];
            floor = new float[size];
            salt = new int[size];
            rid = new int[size];
            Arrays.fill(rid, -1);
            best2 = new float[size];
            Arrays.fill(best2, Float.MAX_VALUE);
            d2 = new float[size];
            hw2 = new float[size];
            cap = new boolean[size];
            cap2 = new boolean[size];
            toI = v4 ? new float[size] : null;
            toJ = v4 ? new float[size] : null;
            toI2 = v4 ? new float[size] : null;
            toJ2 = v4 ? new float[size] : null;
            di2 = v4 ? new float[size] : null;
            dj2 = v4 ? new float[size] : null;
            rid2 = v4 ? new int[size] : null;
            if (v4) Arrays.fill(rid2, -1);
            an = v4 ? new float[size] : null;
            nl = v4 ? new float[size] : null;
        }

        boolean has(int p) {
            return best[p] != Float.MAX_VALUE;
        }

        /** The nearest channel of a pixel becomes its nearest other one. */
        void demote(int p, boolean v4, boolean v7) {
            best2[p] = best[p];
            d2[p] = d[p];
            hw2[p] = hw[p];
            cap2[p] = cap[p];
            if (v7) {
                level2[p] = level[p];
                reach2[p] = reach[p];
                fill2[p] = fill[p];
                plain2[p] = plain[p];
                side2[p] = side[p];
                cut2[p] = cut[p];
                slope2[p] = slope[p];
                outer2[p] = outer(curv[p], hw[p], detail[p], n[p]);
            }
            if (v4) {
                toI2[p] = toI[p];
                toJ2[p] = toJ[p];
                di2[p] = di[p];
                dj2[p] = dj[p];
                rid2[p] = rid[p];
            }
        }
    }

    /** Relief version 7: the most (m) a bank is built up over the ground to keep water in. */
    private static final float LIP_M = 2f;
    /** Highest bank (blocks) that holds a pool of steep water over lower ground beside it: three, and what the whole metres take. */
    private static final float POOL_BANK = 3.3f;
    /** Relief version 7: slope of the natural levee a river's filled flood plain ends in ({@link #valleyBank}). */
    static final float LEVEE_SLOPE = 0.08f;

    /** Sine of the turn a reach's course takes at vertex k (1 at its ends and where it turns square or sharper). */
    private static float turn(RiverRouter.Reach r, int k) {
        if (k <= 0 || k >= r.n - 1) return 1f;
        float ai = r.i[k] - r.i[k - 1], aj = r.j[k] - r.j[k - 1], bi = r.i[k + 1] - r.i[k], bj = r.j[k + 1] - r.j[k];
        float l = (float) Math.sqrt((ai * ai + aj * aj) * (bi * bi + bj * bj));
        if (!(l > 0f) || ai * bi + aj * bj <= 0f) return 1f;
        return Math.min(1f, Math.abs(ai * bj - aj * bi) / l);
    }

    /**
     * The stretch of a row of blocks, {@code di} native rows from a segment's start, that lies from {@code lo} to
     * {@code hi} along the segment (direction ui, uj) and no more than {@code lim} from its line: columns
     * from the start into {@code out} (first over last where there is none).
     */
    static void strip(float di, float ui, float uj, float lo, float hi, float lim, float[] out) {
        float a = -Float.MAX_VALUE, b = Float.MAX_VALUE, al = di * ui, ac = di * uj;
        if (Math.abs(uj) > 1e-4f) {
            float p = (lo - al) / uj, q = (hi - al) / uj;
            a = Math.min(p, q);
            b = Math.max(p, q);
        } else if (al < lo - 0.1f || al > hi + 0.1f) {
            b = -Float.MAX_VALUE;
            a = 0f;
        }
        if (Math.abs(ui) > 1e-4f) {
            float p = (ac - lim) / ui, q = (ac + lim) / ui;
            a = Math.max(a, Math.min(p, q));
            b = Math.min(b, Math.max(p, q));
        } else if (Math.abs(ac) > lim + 0.1f) {
            b = -Float.MAX_VALUE;
            a = 0f;
        }
        out[0] = a;
        out[1] = b;
    }

    /**
     * Relief version 7: the surface (m) of the flood plain a river fills low ground up to, {@code out}
     * metres beyond its channel: level with its banks' {@code rim}, then falling away in a natural levee.
     */
    private static float filled(float rim, float ground, float plain, float zone, float out, float wide, float bm) {
        float flat = Math.min(0.6f * plain * (0.55f + 0.9f * wide), 0.5f * zone);
        float sl = Math.max(LEVEE_SLOPE, (rim - ground) / Math.max(bm, 0.85f * zone - flat));
        return rim - Math.max(0f, out - flat) * sl;
    }

    /**
     * The ground (m) under a lake, with the bed of a channel through it. Where channels lead through ponds
     * ({@link com.github.xandergos.terraindiffusionmc.world.WorldBrooks#throughPonds}) a line along the edge between two blocks takes one
     * of them, as on dry land ({@link #carve}), and so does another channel there that is not the nearest. Far from the world's
     * middle a place is only known to half a block, and many lines lay just so: one block in a few hundred was left out, and kept
     * the brook from running on.
     */
    private static float lakeBed(Near near, int p, float ground, float level, float bm) {
        float d = near.d[p], hw = near.hw[p];
        boolean through = com.github.xandergos.terraindiffusionmc.world.WorldBrooks.throughPonds();
        if (through ? Math.abs(near.n[p] - 0.01f * bm) < hw : d < hw) {
            float u = d / hw;
            return Math.min(ground, Math.min(level, near.level[p]) - Math.max(1.05f * bm, near.depth[p] * (1f - u * u)));
        }
        if (through && near.best2[p] != Float.MAX_VALUE && near.d2[p] <= near.hw2[p]) return Math.min(ground, Math.min(level, near.level2[p]) - 1.05f * bm);
        return ground;
    }

    /**
     * Whether a river at a level (m) raises the low ground beside it for the one nearer by. At the sea's level its banks only cut,
     * and on a delta's flat land what it raised there all the same ended in a step on the cell's edge, beyond which it runs alone
     * (worlds made before keep the ground they have).
     */
    private static boolean builds(float level, int scale, int sea) {
        return !com.github.xandergos.terraindiffusionmc.world.WorldDeltas.bends() || yOf(toShort(level), scale) > sea;
    }

    /** Relief version 7: height (m) of a bank's rim over its water: a half to a whole block, all but none by a trickle. */
    private static float rimM(float hw, float k, float bm) {
        float flush = 1f - RiverRouter.smoothstepPublic(clamp01((hw - 0.5f * bm) / (2.5f * bm)));
        return bm * (0.55f + 0.5f * k) * (1f - 0.9f * flush);
    }

    /** Where the middle of a block row (or column) lies on the native pixels, counted from where its cell's rivers are. */
    private static float place(int block, int scale) {
        return (block - RiverRouter.origin(Math.floorDiv(Math.floorDiv(block, scale), HydroNetwork.CELL)) * scale + 0.5f) / scale;
    }

    /**
     * Carves the rivers into {@code elev} (metres; H x W block pixels starting at block row i0 and
     * column j0) in place.
     *
     * @param router the world's river courses, or null for a world without rivers
     * @return water and current per pixel, or null when no river water lies in the window
     */
    static Result carve(float[] elev, int H, int W, int i0, int j0, int scale, RiverRouter router) {
        return router == null ? null : carve(elev, H, W, i0, j0, scale, router::cell);
    }

    /** The rivers of a coarse cell; null for none. */
    interface Cells {
        RiverRouter.CellRivers cell(int ci, int cj);
    }

    static Result carve(float[] elev, int H, int W, int i0, int j0, int scale, Cells rivers) {
        return carve(elev, H, W, i0, j0, scale, rivers, RES / scale, null);
    }

    /** @param exact filled with the water as it is, for native pixels ({@code scale} 1); null for none */
    static Result carve(float[] elev, int H, int W, int i0, int j0, int scale, Cells rivers, Exact exact) {
        return carve(elev, H, W, i0, j0, scale, rivers, RES / scale, exact);
    }

    /** @param stepM size of a block (m) the rapids are made for: another than the pixels' own where the cut is to fit a tile's river */
    static Result carve(float[] elev, int H, int W, int i0, int j0, int scale, Cells rivers, float stepM) {
        return carve(elev, H, W, i0, j0, scale, rivers, stepM, null);
    }

    private static Result carve(float[] elev, int H, int W, int i0, int j0, int scale, Cells rivers, float stepM, Exact exact) {
        boolean natural = WorldTerrain.naturalRivers();
        float bm = RES / scale;    // metres per block
        // half width a channel is carved at the least: a block (two blocks wide); where relief
        // version 7 lays the rivers (not in worlds with the experimental rivers v5) half a block,
        // so the streams of the denser network start one block wide
        boolean v7 = RiverRouter.fineDrainage();
        float minHw = v7 ? 0.5f * bm : bm;
        int ci0 = Math.floorDiv(Math.floorDiv(i0, scale), HydroNetwork.CELL);
        int ci1 = Math.floorDiv(Math.floorDiv(i0 + H - 1, scale), HydroNetwork.CELL);
        int cj0 = Math.floorDiv(Math.floorDiv(j0, scale), HydroNetwork.CELL);
        int cj1 = Math.floorDiv(Math.floorDiv(j0 + W - 1, scale), HydroNetwork.CELL);

        float[] jtmp = new float[2];
        Near near = null;
        float[] lake = null;   // lake level over each pixel, NaN where none
        BedBlend blend = null;   // (relief version 7) the beds of the channels, from every stretch near a pixel
        boolean v4 = WorldTerrain.riverHierarchy();
        int reachId = 0;
        // (relief version 7) how the wide rivers here step down, by reach
        Rapids[] rapids = null;
        SteepWater.Sides[] sides = null;   // (by reach) of the rivers that drop from pool to pool
        // confluences (terrain version 4): native i, j, the joining river's half width (m), the
        // coarse cell (i, j) whose rivers meet there and the joining reach (its id below, -1 where
        // it lies outside the window); a pixel sees only its own cell's
        float[] junctions = new float[0];
        int nJunctions = 0;
        for (int ci = ci0; ci <= ci1; ci++) {
            for (int cj = cj0; cj <= cj1; cj++) {
                RiverRouter.CellRivers cr = rivers.cell(ci, cj);
                if (cr == null) continue;
                cr = com.github.xandergos.terraindiffusionmc.hydro.Waterfalls.shape(cr);   // waterfalls (identity when off)
                if (cr.isEmpty()) continue;
                // block pixels of this window inside this cell
                int cr0 = Math.max(0, ci * HydroNetwork.CELL * scale - i0);
                int cr1 = Math.min(H, (ci + 1) * HydroNetwork.CELL * scale - i0);
                int cc0 = Math.max(0, cj * HydroNetwork.CELL * scale - j0);
                int cc1 = Math.min(W, (cj + 1) * HydroNetwork.CELL * scale - j0);
                if (cr0 >= cr1 || cc0 >= cc1) continue;
                // the window as the cell's rivers count it (block pixels from their origin)
                int oz = i0 - cr.oi * scale, ox = j0 - cr.oj * scale;
                for (RiverRouter.Lake lk : cr.lakes) {
                    int lr0 = Math.max(cr0, (int) Math.floor(lk.minI * scale) - oz);
                    int lr1 = Math.min(cr1, (int) Math.ceil(lk.maxI * scale) - oz + 1);
                    int lc0 = Math.max(cc0, (int) Math.floor(lk.minJ * scale) - ox);
                    int lc1 = Math.min(cc1, (int) Math.ceil(lk.maxJ * scale) - ox + 1);
                    for (int y = lr0; y < lr1; y++) {
                        float pi = (oz + y + 0.5f) / scale;
                        for (int x = lc0; x < lc1; x++) {
                            if (!lk.covers(pi, (ox + x + 0.5f) / scale)) continue;
                            int p = y * W + x;
                            if (elev[p] >= lk.level) continue;
                            if (lake == null) {
                                lake = new float[H * W];
                                Arrays.fill(lake, Float.NaN);
                            }
                            // where two basins touch, the lower lake (its rim holds the higher)
                            if (Float.isNaN(lake[p]) || lk.level < lake[p]) lake[p] = lk.level;
                        }
                    }
                }
                for (RiverRouter.Reach r : cr.reaches) {
                    boolean inWindow = !(r.maxI * scale < oz + cr0 || r.minI * scale > oz + cr1 || r.maxJ * scale < ox + cc0
                            || r.minJ * scale > ox + cc1);
                    int id = inWindow ? reachId++ : -1;
                    if (v4 && r.junction && r.n > 1) {
                        if (nJunctions * JREC == junctions.length) junctions = Arrays.copyOf(junctions, Math.max(4 * JREC, junctions.length * 2));
                        junctions[nJunctions * JREC] = r.i[r.n - 1];
                        junctions[nJunctions * JREC + 1] = r.j[r.n - 1];
                        junctions[nJunctions * JREC + 2] = r.halfWidth[r.n - 1];
                        junctions[nJunctions * JREC + 3] = ci;
                        junctions[nJunctions * JREC + 4] = cj;
                        junctions[nJunctions * JREC + 5] = id;
                        nJunctions++;
                    }
                    if (!inWindow) continue;
                    int salt = Math.floorMod(Math.round(r.i[0] * 31f + r.j[0] * 17f), 9973);
                    // (relief version 7) the bed along the reach: lagged curvature, slope, D50
                    Riverbed.Profile bedProf = v7 && natural && r.n > 1 ? Riverbed.profile(r, salt) : null;
                    if (WorldBrooks.steepWater()) sides = sides(sides, id, r);
                    float hwRun = 0f;   // distance down the reach in (effective) half widths
                    for (int k = 0; k + 1 < r.n; k++) {
                        float ai = r.i[k], aj = r.j[k], bi = r.i[k + 1], bj = r.j[k + 1];
                        // half widths are counted no narrower than 7.5 blocks: the bar and thread
                        // scales bottom out there (24 and 60 blocks)
                        float runA = hwRun;
                        hwRun += Math.max(0f, r.along[k + 1] - r.along[k])
                                / Math.max(0.5f * (r.halfWidth[k] + r.halfWidth[k + 1]), 7.5f * bm);
                        float runB = hwRun;
                        // (native px) as far as any pixel of the segment can be carved: its half
                        // width and bank, no farther than its limit (which alone reaches to the
                        // cell's edge, and made every segment scan the whole window)
                        float lim = Math.min(Math.max(r.reachLimit[k], r.reachLimit[k + 1]),
                                Math.max(Math.max(r.halfWidth[k], r.halfWidth[k + 1]), Math.max(minHw, 0.5f * bm * 1.4143f))
                                        + Math.max(Math.max(r.bank[k], r.bank[k + 1]), 2.5f * bm)) / RES + 1f / scale;
                        int rr0 = Math.max(cr0, (int) Math.floor((Math.min(ai, bi) - lim) * scale) - oz);
                        int rr1 = Math.min(cr1, (int) Math.ceil((Math.max(ai, bi) + lim) * scale) - oz + 1);
                        int rc0 = Math.max(cc0, (int) Math.floor((Math.min(aj, bj) - lim) * scale) - ox);
                        int rc1 = Math.min(cc1, (int) Math.ceil((Math.max(aj, bj) + lim) * scale) - ox + 1);
                        if (rr0 >= rr1 || rc0 >= rc1) continue;
                        if (near == null) near = new Near(H * W, v4, v7);
                        float di = bi - ai, dj = bj - aj;
                        float l2 = di * di + dj * dj;
                        float segLen = (float) Math.sqrt(l2);
                        float ui = segLen > 0f ? di / segLen : 0f, uj = segLen > 0f ? dj / segLen : 0f;
                        float slope = segLen > 0f ? Math.max(0f, r.level[k] - r.level[k + 1]) / (segLen * RES) : 0f;
                        // (at a drop from pool to pool a block lies above or below it, not in the few centimetres between)
                        float from = sides != null && sides[id] != null && SteepWater.drop(r, k) ? r.level[k + 1] : r.level[k];
                        // (an oxbow lake is still water: marked by a negative slope)
                        if (r.kind == RiverRouter.OXBOW) slope = -1f;
                        // (relief version 7) the narrowest channel is as wide across as a line of
                        // blocks drawn edge to edge along it: one block where it runs along the
                        // blocks, a staircase whose steps share a side (not only a corner) where it
                        // runs across them, so a stream a block wide is one body of water
                        float segMinHw = v7 ? Math.max(minHw, 0.5f * bm * (Math.abs(ui) + Math.abs(uj))) : minHw;
                        // (relief version 7) only the blocks beside the segment itself: those beside
                        // the rest of the course are nearer to other segments. At a vertex, out as
                        // far as the course turns there; at the reach's ends, all round
                        float before = v7 ? lim * turn(r, k) + 1f / scale : 0f, after = v7 ? segLen + lim * turn(r, k + 1) + 1f / scale : 0f;
                        for (int y = rr0; y < rr1; y++) {
                            float pi = (oz + y + 0.5f) / scale;
                            int xa = rc0, xb = rc1;
                            if (v7 && segLen > 0f) {
                                strip(pi - ai, ui, uj, -before, after, lim, jtmp);
                                if (!(jtmp[0] <= jtmp[1])) continue;
                                xa = Math.max(xa, (int) Math.floor((aj + jtmp[0]) * scale) - 1 - ox);
                                xb = Math.min(xb, (int) Math.ceil((aj + jtmp[1]) * scale) + 1 - ox);
                            }
                            for (int x = xa; x < xb; x++) {
                                float pj = (ox + x + 0.5f) / scale;
                                float t = l2 > 0f ? ((pi - ai) * di + (pj - aj) * dj) / l2 : 0f;
                                float tLine = t;
                                boolean capHere = r.junction && k == r.n - 2 && t >= 1f;
                                t = Math.max(0f, Math.min(1f, t));
                                float qi = ai + t * di - pi, qj = aj + t * dj - pj;
                                float d = (float) Math.sqrt(qi * qi + qj * qj) * RES;
                                float hw = Math.max(lerp(r.halfWidth[k], r.halfWidth[k + 1], t), segMinHw);
                                float bank = Math.max(lerp(r.bank[k], r.bank[k + 1], t), 2.5f * bm);
                                float reach = Math.min(hw + bank, lerp(r.reachLimit[k], r.reachLimit[k + 1], t));
                                if (d >= reach) continue;
                                int p = y * W + x;
                                float key = d - hw;
                                if (near.rid[p] != id) {
                                    // keep the nearest channel of another reach (where rivers meet)
                                    float kOld = near.best[p];
                                    if (key < kOld) {
                                        if (near.rid[p] >= 0 && kOld < near.best2[p]) {
                                            near.demote(p, v4, v7);
                                            if (sides != null) beside(sides, near, p);
                                        }
                                    } else {
                                        if (key < near.best2[p]) {
                                            near.best2[p] = key;
                                            near.d2[p] = d;
                                            near.hw2[p] = Math.min(hw, reach);
                                            near.cap2[p] = capHere;
                                            if (v7) {
                                                near.level2[p] = lerp(from, r.level[k + 1], t);
                                                near.reach2[p] = reach;
                                                near.fill2[p] = r.fill == null ? 0f : lerp(r.fill[k], r.fill[k + 1], t);
                                                near.plain2[p] = r.plain == null ? -1f : lerp(r.plain[k], r.plain[k + 1], t);
                                                near.side2[p] = r.side == null ? 0f : lerp(r.side[k], r.side[k + 1], t);
                                                near.cut2[p] = r.cut == null ? 1e6f : lerp(r.cut[k], r.cut[k + 1], t);
                                                if (sides != null) beside(sides[id], near, p, lerp(r.along[k], r.along[k + 1], t), d - hw);
                                                near.slope2[p] = slope;
                                                near.outer2[p] = outer(lerp(r.curvature[k], r.curvature[k + 1], t), near.hw2[p],
                                                        lerp(r.detail[k], r.detail[k + 1], t), (pi - ai) * dj - (pj - aj) * di);
                                            }
                                            if (v4) {
                                                near.toI2[p] = qi;
                                                near.toJ2[p] = qj;
                                                near.di2[p] = ui;
                                                near.dj2[p] = uj;
                                                near.rid2[p] = id;
                                            }
                                        }
                                        continue;
                                    }
                                } else if (key >= near.best[p]) {
                                    continue;
                                }
                                near.rid[p] = id;
                                near.best[p] = key;
                                near.cap[p] = capHere;
                                near.d[p] = d;
                                // signed: the side where (p - a) x (b - a) is positive
                                near.n[p] = ((pi - ai) * dj - (pj - aj) * di) >= 0f ? d : -d;
                                near.level[p] = lerp(from, r.level[k + 1], t);
                                near.hw[p] = Math.min(hw, reach);
                                if (exact != null) exact.half[p] = Math.max(lerp(r.halfWidth[k], r.halfWidth[k + 1], t), 0.5f * RES / exact.scale);
                                near.depth[p] = Math.max(lerp(r.depth[k], r.depth[k + 1], t), 1.05f * bm);
                                near.reach[p] = reach;
                                near.di[p] = ui;
                                near.dj[p] = uj;
                                near.slope[p] = slope;
                                near.along[p] = lerp(r.along[k], r.along[k + 1], t);
                                near.curv[p] = lerp(r.curvature[k], r.curvature[k + 1], t);
                                near.braid[p] = lerp(r.braid[k], r.braid[k + 1], t);
                                near.detail[p] = lerp(r.detail[k], r.detail[k + 1], t);
                                near.floor[p] = r.floor == null ? 0f : lerp(r.floor[k], r.floor[k + 1], t);
                                near.salt[p] = salt;
                                if (v7) {
                                    near.plain[p] = r.plain == null ? -1f : lerp(r.plain[k], r.plain[k + 1], t);
                                    near.side[p] = r.side == null ? 0f : lerp(r.side[k], r.side[k + 1], t);
                                    near.cut[p] = r.cut == null ? 1e6f : lerp(r.cut[k], r.cut[k + 1], t);
                                    near.fill[p] = r.fill == null ? 0f : lerp(r.fill[k], r.fill[k + 1], t);
                                }
                                if (bedProf != null) {
                                    near.cLag[p] = lerp(bedProf.cLag[k], bedProf.cLag[k + 1], t);
                                    near.bendEnv[p] = lerp(bedProf.bendEnv[k], bedProf.bendEnv[k + 1], t);
                                    near.bedSlope[p] = lerp(bedProf.slope[k], bedProf.slope[k + 1], t);
                                    // (grain sizes vary geometrically)
                                    near.d50[p] = (float) Math.exp(lerp((float) Math.log(bedProf.d50[k]), (float) Math.log(bedProf.d50[k + 1]), t));
                                    near.meanDepth[p] = lerp(bedProf.h[k], bedProf.h[k + 1], t);
                                    near.freeWave[p] = bedProf.still ? -1f : bedProf.freeWave;
                                    near.speed[p] = lerp(bedProf.speed[k], bedProf.speed[k + 1], t);
                                } else if (v7) {
                                    near.d50[p] = near.speed[p] = 0f;
                                }
                                if (v4) {
                                    near.toI[p] = qi;
                                    near.toJ[p] = qj;
                                    near.an[p] = runA + tLine * (runB - runA);
                                    near.nl[p] = segLen > 0f ? ((pi - ai) * dj - (pj - aj) * di) / segLen * RES : near.n[p];
                                }
                            }
                        }
                    }
                    if (bedProf != null && near != null) {
                        Rapids steps = Rapids.of(r, cr.reaches, stepM);
                        if (steps != null) {
                            if (rapids == null || rapids.length <= id) rapids = rapids == null ? new Rapids[id + 4] : Arrays.copyOf(rapids, id + 4);
                            rapids[id] = steps;
                            if (steps.lips() != null) byLips(near, steps.lips(), id, cr0, cr1, cc0, cc1, oz, ox, W, scale);
                        }
                        if (blend == null) blend = new BedBlend(H * W);
                        blend.add(r, bedProf, cr0, cr1, cc0, cc1, oz, ox, W, scale);
                    }
                }
            }
        }
        if (near == null && lake == null) return null;

        short[] water = new short[H * W];
        short[] flow = new short[H * W];
        // (relief version 7) the bed of every channel column: grain size and unit (see Riverbed)
        byte[] bed = v7 && natural ? new byte[H * W] : null;
        byte[] speed = new byte[H * W];   // of the water (RiverHydraulics.code)
        float[] bedOut = new float[2], stepOut = new float[4];
        // (relief version 7) how far over the ground each pixel's water may stand between its banks
        float[] lipM = v7 && natural && near != null ? new float[H * W] : null;
        Arrays.fill(water, NO_WATER);
        int sea = yOf((short) 0, scale);
        boolean anyWater = false;
        // terrain version 4: the ground before carving (the sea floor stays under the sea), and
        // the top of a sea floor block (the highest that still lies under the sea's water)
        float[] ground0 = v4 ? elev.clone() : null;
        float seaFloorTop = highestAtOrBelow(sea - 1, scale);
        for (int p = 0; p < H * W; p++) {
            boolean river = near != null && near.has(p);
            if (lake != null && !Float.isNaN(lake[p])) {
                // in a lake: its water over the ground (and the bed of a channel through it), no banks
                float h = river ? lakeBed(near, p, elev[p], lake[p], bm) : elev[p];
                short ws = toShort(lake[p]);
                if (exact != null) exact.lake(p, ws, toShort(h));
                int yw = yOf(ws, scale);
                if (yw > sea && yOf(toShort(h), scale) < yw) {
                    water[p] = ws;
                    flow[p] = 0;   // still water
                    anyWater = true;
                }
                elev[p] = h;
                continue;
            }
            if (!river) continue;
            int y = p / W, x = p % W;
            double bx = ExactPlaces.of(j0 + x), bz = ExactPlaces.of(i0 + y);   // block position
            // (relief version 7) a wide river's steps: bent, ragged and unevenly spaced
            Rapids steps = rapids != null && near.rid[p] < rapids.length ? rapids[near.rid[p]] : null;
            stepOut[0] = near.slope[p];
            stepOut[3] = Float.MAX_VALUE;   // (how deep a rock beside it lets the water be)
            float routed = near.level[p];
            if (steps != null) step(near, steps, p, bm, scale, stepOut);
            float ground = elev[p], d = near.d[p], L = near.level[p], hw = near.hw[p];
            int yw = yOf(toShort(L), scale);
            float h;
            float jd = Float.MAX_VALUE, junctionHalfWidth = 0f;
            if (v4 && nJunctions > 0) {
                nearestJunction(junctions, nJunctions, place(i0 + y, scale), place(j0 + x, scale), jtmp,
                        Math.floorDiv(Math.floorDiv(i0 + y, scale), HydroNetwork.CELL),
                        Math.floorDiv(Math.floorDiv(j0 + x, scale), HydroNetwork.CELL));
                jd = jtmp[0];
                junctionHalfWidth = jtmp[1];
            }
            // (relief version 7: a half-open band, by a hundredth of a block to one side, so a line
            // through the middles of blocks takes the blocks on one side of it, not both or neither)
            boolean inChannel = v7 ? Math.abs(near.n[p] - 0.01f * bm) < hw : d < hw;
            float fill = v7 && natural ? near.fill[p] : 0f;
            if (v7 && natural && near.fill2[p] > 0f && near.best2[p] != Float.MAX_VALUE && builds(near.level2[p], scale, sea)) {
                // on the flood plain another river has filled: that is the ground here
                float rim2 = near.level2[p] + rimM(near.hw2[p], 0.5f + 0.5f * BANK.at(bx, bz), bm);
                if (ground < rim2) {
                    float zone2 = Math.max(1e-3f, near.reach2[p] - near.hw2[p]);
                    float to = Math.min(ground + near.fill2[p], filled(rim2, ground, Math.max(0f, near.plain2[p]), zone2,
                            Math.max(0f, near.d2[p] - near.hw2[p]), 0.5f + 0.5f * TERRACE.at(ExactPlaces.of(0.8f * bx) - 517.3f, ExactPlaces.of(0.8f * bz) + 211.9f), bm));
                    if (to > ground) {
                        fill += to - ground;
                        ground = to;
                    }
                }
            }
            if (lipM != null) lipM[p] = fill;
            if (inChannel) {
                float depth;
                if (bed != null && near.d50[p] > 0f) {
                    depth = bedV7(near, blend, p, bm, bx, bz, bedOut);
                    if (depth > 0f) bed[p] = Riverbed.code(bedOut[0], (int) bedOut[1]);
                } else {
                    depth = natural ? shapedDepth(near, p, bm, bx, bz) : bedDepth(near, p, bm);
                }
                float u = d / hw;
                if (v4 && jd < Float.MAX_VALUE) {
                    // a scour pool where two rivers meet: their currents dig the bed deeper (none
                    // on a crossing's corridor, which the cell beside carves without it)
                    float rj = 2.5f * Math.max(hw, junctionHalfWidth) + 2f * bm;
                    float t = 1f - Math.min(1f, jd / rj);
                    if (t > 0f && depth > 0f) depth *= 1f + 0.6f * t * t * near.detail[p];
                }
                int rib = steps != null && bed != null && depth > 0f && yw > sea ? rock(near, steps, p, bm, scale, depth, stepOut, bedOut, bed) : NO_ROCK;
                if (rib != NO_ROCK) {
                    // rock parting the water
                    h = Math.max(lowestAt(rib, scale), Math.min(ground, L));
                    flow[p] = BAR;
                    bed[p] = Riverbed.code(Riverbed.D_MAX, Riverbed.ROCK);
                } else if (depth > 0f) {
                    // (over ground lower than its bed a river has laid down its own)
                    h = Math.min(ground + fill, L - Math.min(depth, stepOut[3]));
                    // at least one block of water, however the heights round to blocks
                    h = Math.min(h, highestAtOrBelow(yw - 1, scale));
                    // (relief version 7) a stream up to three blocks wide is a block deep, its
                    // bed the block under its water
                    if (v7 && hw < 1.5f * bm) h = Math.min(ground, highestAtOrBelow(yw - 1, scale));
                    if (v7 && natural && yw <= sea && ground0[p] < 0.5f && near.cut[p] < SEA_FADE_M) {
                        // where the channel runs out over the sea bed (what it cuts fading to nothing)
                        // it ends in the sea bed, in broken patches, not at a rounded wall a block high
                        float left = near.cut[p] * (1f + 0.5f * BANK.at(3f * bx, 3f * bz) + 0.35f * BED.at(bx, bz));
                        // (flats level with the sea among it are worn down to it, not left as islands)
                        h = Math.max(h, Math.min(ground, -0.05f) - left);
                        if (bed != null && left < 0.6f * bm) bed[p] = 0;
                    }
                    if (exact != null && !(v4 && ground0[p] < 0f)) exact.channel(p, toShort(routed), near.slope[p] < 0f);
                    if (yw > sea && !(v4 && ground0[p] < 0f)) {
                        water[p] = toShort(L);
                        // current: along the channel, faster on steeper reaches and mid-stream
                        int angle = Math.floorMod(Math.round((float) Math.atan2(near.di[p], near.dj[p]) / (2f * (float) Math.PI) * 256f), 256);
                        float strength = Math.max(0.3f, Math.min(1f, 0.35f + stepOut[0] * 120f)) * (1f - 0.4f * u * u);
                        flow[p] = near.slope[p] < 0f ? 0 : (short) ((angle << 8) | Math.max(1, Math.min(255, Math.round(strength * 255f))));
                        if (near.slope[p] < 0f) {
                            speed[p] = 0;
                        } else if (bed != null && near.speed[p] > 0f) {
                            speed[p] = RiverHydraulics.code(speedAt(near, p, bed[p], depth, u, bm));
                        } else {
                            speed[p] = RiverHydraulics.code(2f * strength);   // (older worlds: no bed model)
                        }
                        anyWater = true;
                    } else if (v4 && yw == sea && ground0[p] >= 0f && yOf(toShort(h), scale) < sea) {
                        // a channel at sea level cut into land by the coast: its water stands at sea
                        // level, so no dry trench lies below the sea inland, and runs on to the coast
                        water[p] = toShort(0f);
                        flow[p] = 0;
                        speed[p] = 0;
                        if (bed != null) currentAtSeaLevel(near, p, depth, u, bm, bed, flow, speed);
                        anyWater = true;
                    }
                } else {
                    // a bar standing out of the water: flush with it, or a block above
                    h = lowestAt(barTop(yw, L, depth, bm, scale, bed != null), scale);
                    if (v4) flow[p] = BAR;
                    // (relief version 7) a bar is the river's finer load: sand or fine gravel
                    if (bed != null && near.d50[p] > 0f) bed[p] = Riverbed.code(0.25f * near.d50[p], Riverbed.BAR);
                }
            } else {
                h = v7 && natural && near.plain[p] >= 0f ? valleyBank(near, p, sides == null ? L : beside(sides, near, steps, p, L), ground, bm, bx, bz)
                        : natural ? shapedBank(near, p, ground, bm, bx, bz, v7) : classicBank(near, p, ground, bm);
                // (relief version 7) a bank is built up no more than a lip over the ground
                if (v7) {
                    if (sides != null && lipM != null) lipM[p] = fill += holds(sides, near, p, bm);
                    h = Math.min(h, ground + LIP_M + fill);
                }
                if (v4) {
                    // a river at the sea's level holds no water above it: its banks only cut
                    if (yw <= sea) h = Math.min(h, ground);
                    // the point of land between two rivers where they meet, worn down to a low bar
                    // (none by a cell's edge); never below the sea, which would flood it. The bar
                    // is where it is worn down most, tapering back from the tip of the point
                    float wgt = jd < Float.MAX_VALUE
                            ? pointOfLand(near, p, junctions, nJunctions, place(i0 + y, scale), place(j0 + x, scale), bm)
                            * near.detail[p] : 0f;
                    if (wgt > 0f) {
                        float bar = lowestAt(Math.max(yw, sea), scale);
                        float target = h + (bar - h) * wgt;
                        if (target < h) {
                            h = target;
                            // (relief version 7: plants hold its landward side in patches, not along a line)
                            float bare = v7 ? 0.6f + 0.3f * BED.at(bx, bz) + 0.25f * BANK.at(2.5f * bx, 2.5f * bz) : 0.5f;
                            if (wgt >= bare && yOf(toShort(h), scale) <= yw + 1) flow[p] = BAR;
                        }
                    }
                }
            }
            if (v7 && near.best2[p] != Float.MAX_VALUE) {
                // relief version 7: where another channel's carving lies lower here (a gorge's
                // wall beside a stream, a stream beside a river's banks) the lower one is kept,
                // so no slab of untouched ground stands where the nearer channel's banks end and
                // no stream is cut off by the banks of a river beside it. Only cuts, never builds
                float d2 = near.d2[p], hw2 = near.hw2[p], L2 = near.level2[p];
                boolean in2 = d2 < hw2, inNear = d < hw;
                float h2, was = Math.max(ground, h);   // (what it cuts into: the ground, or that river's flood plain)
                if (in2) {
                    h2 = Math.min(ground, Math.min(L2 - 1.05f * bm, highestAtOrBelow(yOf(toShort(L2), scale) - 1, scale)));
                } else if (natural && near.plain2[p] >= 0f) {
                    // (its valley as it is carved where that channel is the nearest)
                    h2 = Math.min(was, valleyBank(L2, hw2, d2, near.reach2[p], near.plain2[p], near.side2[p], near.cut2[p], near.slope2[p],
                            near.outer2[p], was, bm, bx, bz));
                    if (!inNear) h = Math.min(h, h2);
                } else {
                    float rim2 = L2 + 0.8f * bm;
                    if (was <= rim2) {
                        h2 = was;
                    } else {
                        float out2 = d2 - hw2, zone2 = Math.max(1e-3f, near.reach2[p] - hw2);
                        // (its valley's side, plainly: a flood plain as wide as half the channel, then up)
                        float hb = Math.min(was, rim2 + Math.max(0f, out2 - 0.5f * hw2) * 0.45f);
                        float w2 = RiverRouter.smoothstepPublic(Math.max(0f, Math.min(1f, (out2 / zone2 - 0.7f) / 0.3f)));
                        h2 = hb + (was - hb) * w2;
                    }
                }
                if (h2 < h - 0.5f * bm && (!inNear || hw2 >= hw)) {
                    h = h2;
                    if (bed != null) bed[p] = 0;   // (another channel's bed: the plain materials)
                    int yw2 = yOf(toShort(L2), scale);
                    if (in2 && yw2 > sea && !(v4 && ground0[p] < 0f)) {
                        water[p] = toShort(L2);
                        int angle = v4 ? Math.floorMod(Math.round((float) Math.atan2(near.di2[p], near.dj2[p]) / (2f * (float) Math.PI) * 256f), 256) : 0;
                        flow[p] = (short) ((angle << 8) | 90);
                        // (the other channel's discharge from its width, down the slope here)
                        float q2 = hw2 * hw2 / 16f;
                        speed[p] = RiverHydraulics.code(RiverHydraulics.meanSpeed(q2, 2f * hw2, Math.max(0.002f, near.slope[p]), 0.05f, -1.0, 1.0));
                        anyWater = true;
                    } else if (water[p] != NO_WATER && yOf(toShort(h), scale) < yOf(water[p], scale) - 1) {
                        // (the nearer channel's water would hang over the lower carving: it falls
                        // there. Relief version 7: it comes down with the ground, a block deep on
                        // it, so a stream reaching the rim of a river's gorge runs on down its wall
                        // to the river; before, its water stopped at the rim, cut off over a dry wall)
                        int yl = yOf(toShort(h), scale) + 1;
                        if (yl > sea && !(v4 && ground0[p] < 0f)) {
                            water[p] = toShort(lowestAt(yl, scale));
                        } else {
                            water[p] = NO_WATER;
                            flow[p] = 0;
                        }
                    }
                }
            }
            // the sea floor stays under the sea: a river may deepen it, never raise it into land
            if (v4 && ground0[p] < 0f) {
                h = Math.min(h, Math.max(ground0[p], seaFloorTop));
                if (flow[p] == BAR) flow[p] = 0;
            }
            elev[p] = h;
        }
        if (!anyWater && !v4) return null;
        if (!anyWater) {
            boolean anyBar = false;
            for (short f : flow) anyBar |= f == BAR;
            if (!anyBar) return null;
        }

        if (v7 && anyWater) {
            // relief version 7: where two blocks of water touch only at a corner (as where a
            // course bends, two courses meet, or a pond's shore runs across the blocks) the block beside them both that lies
            // lower holds water too, at the lower of their levels, with its bed a block under it:
            // the water is one body, not two touching at a corner. Judged on the water as carved
            // above, so the blocks filled are the same whichever window they are carved in
            short[] wa = water.clone();
            for (int y = 0; y + 1 < H; y++) {
                for (int x = 0; x + 1 < W; x++) {
                    int p00 = y * W + x, p01 = p00 + 1, p10 = p00 + W, p11 = p10 + 1;
                    boolean a = wa[p00] != NO_WATER, b = wa[p01] != NO_WATER, c = wa[p10] != NO_WATER, d = wa[p11] != NO_WATER;
                    int u, v, e, f;
                    if (a && d && wa[p01] == NO_WATER && wa[p10] == NO_WATER) {
                        u = p00;
                        v = p11;
                        e = p01;
                        f = p10;
                    } else if (b && c && wa[p00] == NO_WATER && wa[p11] == NO_WATER) {
                        u = p01;
                        v = p10;
                        e = p00;
                        f = p11;
                    } else {
                        continue;
                    }
                    int fill = elev[e] < elev[f] || (elev[e] == elev[f] && ((x + y) & 1) == 0) ? e : f;
                    short lv = (short) Math.min(wa[u], wa[v]);
                    int yw = yOf(lv, scale);
                    if (yw <= sea || (v4 && ground0[fill] < 0f)) continue;
                    if (water[fill] == NO_WATER || water[fill] > lv) {
                        water[fill] = lv;
                        flow[fill] = flow[wa[u] <= wa[v] ? u : v];
                        speed[fill] = speed[wa[u] <= wa[v] ? u : v];
                        if (bed != null) bed[fill] = bed[wa[u] <= wa[v] ? u : v];
                    }
                    elev[fill] = Math.min(elev[fill], highestAtOrBelow(yw - 1, scale));
                }
            }
            // relief version 7: water a bank beside it could only keep in standing more than a lip
            // over the ground there comes down to what such a lip keeps in (the bed below it
            // with it): water never stands over the ground beside it on a built-up bank. Each
            // block is judged by its four neighbours as carved above (beyond the window's edge
            // none), so the water lowered is the same whichever window a block is carved in;
            // at the window's ring a neighbour may be judged higher, which only keeps a bank
            // within the window as high as the water there (never lower). The ground beside is
            // the lower of the natural ground and the ground as carved: where another channel's
            // banks cut it down (a stream coming over the rim of a river's gorge, the side of a
            // valley a river cut beside a stream), the water judged against the natural ground
            // stood on, held in by banks built back up to it, a fin of water and stone standing
            // out of the gorge's wall; the stream comes down with the ground instead
            short[] w0 = water.clone();
            for (int p = 0; p < H * W; p++) {
                if (w0[p] == NO_WATER || (flow[p] & 0xff) == 0 || w0[p] <= 0) continue;   // (a lake's still water: its basin holds it; at sea level the sea does)
                int y = p / W, x = p % W;
                float cap = Float.MAX_VALUE;
                for (int k = 0; k < 4; k++) {
                    int yy = y + (k == 0 ? -1 : k == 1 ? 1 : 0), xx = x + (k == 2 ? -1 : k == 3 ? 1 : 0);
                    if (yy < 0 || xx < 0 || yy >= H || xx >= W) continue;
                    int q = yy * W + xx;
                    if (w0[q] != NO_WATER) continue;
                    int yw = yOf(w0[p], scale);
                    if (yOf(toShort(elev[q]), scale) >= yw) continue;   // holds it already
                    float nat = ground0 != null ? Math.min(ground0[q], elev[q]) : elev[q];
                    cap = Math.min(cap, nat + LIP_M + (lipM == null ? 0f : lipM[p]));
                }
                if (cap == Float.MAX_VALUE || cap >= w0[p]) continue;
                short ws = toShort(cap);
                int yw = yOf(ws, scale);
                if (yw <= sea) {
                    water[p] = NO_WATER;
                    flow[p] = 0;
                } else {
                    water[p] = ws;
                    elev[p] = Math.min(elev[p], highestAtOrBelow(yw - 1, scale));
                }
            }
        }

        keepIn(elev, water, flow, near, v4 ? ground0 : null, H, W, scale, sea, v7);
        if (ExactPlaces.on() && near != null) leaveBrooks(elev, water, near, lake);
        return new Result(water, flow, bed, speed);
    }

    /** The speed of the water (m/s) in a column: the reach's mean speed, spread over the section by its depth (a brook one or two blocks wide has no section to speak of: the mean). */
    private static float speedAt(Near near, int p, byte bed, float depth, float u, float bm) {
        int unit = Riverbed.unit(bed & 0xff);
        float pool = unit == Riverbed.POOL ? 1f : unit == Riverbed.RIFFLE || unit == Riverbed.STEP || unit == Riverbed.CASCADE ? -1f : 0f;
        boolean narrow = near.hw[p] < 1.5f * bm;
        return RiverHydraulics.local(near.speed[p], narrow ? 1f : depth / Math.max(0.05f, near.meanDepth[p]), narrow ? 0f : u, pool);
    }

    /**
     * The current of a river at sea level, where the fall of its water says nothing any more: by the water it carries and its
     * section there ({@link RiverHydraulics#meanSpeed}). None in an oxbow, whose speed is 0.
     */
    private static void currentAtSeaLevel(Near near, int p, float depth, float u, float bm, byte[] bed, short[] flow, byte[] speed) {
        if (!(near.speed[p] > 0f)) return;
        float v = speedAt(near, p, bed[p], depth, u, bm);
        int angle = Math.floorMod(Math.round((float) Math.atan2(near.di[p], near.dj[p]) / (2f * (float) Math.PI) * 256f), 256);
        // (never 1, which is a bar)
        flow[p] = (short) ((angle << 8) | Math.max(2, Math.round(255f * Math.min(0.35f, v))));
        speed[p] = RiverHydraulics.code(v);
    }

    /**
     * The heights are stored so that the deep sea fits into the world: under sea level the first block is 7 m, the next 9 m.
     * The bed of a river there would lie one block under the water whatever the river's depth. It gets the depth it has in
     * blocks above the sea, but a single one right beside the bank, so that who swims there can wade out. The last step on a
     * tile's heights, so nothing that reads slopes takes a bed for a cliff.
     *
     * @param elev heights (m) of H x W blocks
     * @param r    the rivers of these blocks and one more all round
     * @param own  only where this is over 0.5 (the ground of a delta); null: everywhere
     */
    static void deepen(float[] elev, int H, int W, Result r, int scale, float[] own) {
        if (r.bed() == null) return;
        int sea = yOf((short) 0, scale), last = Integer.MAX_VALUE;
        float bm = RES / scale, to = 0f, wade = lowestAt(sea - 1, scale);
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) {
                int p = y * W + x, q = (y + 1) * (W + 2) + x + 1;
                short[] w = r.water();
                if (!(elev[p] < 0f) || w[q] == NO_WATER || r.bed()[q] == 0 || own != null && !(own[p] > 0.5f)) continue;
                if (w[q - 1] == NO_WATER || w[q + 1] == NO_WATER || w[q - W - 2] == NO_WATER || w[q + W + 2] == NO_WATER) {
                    // (a deep channel's bed may lie two blocks down here already)
                    if (w[q] == 0) elev[p] = Math.max(elev[p], wade);
                    continue;
                }
                int bed = sea + (int) Math.floor(elev[p] / bm);
                if (yOf(toShort(elev[p]), scale) <= bed) continue;
                if (bed != last) {
                    last = bed;
                    to = highestAtOrBelow(bed, scale);
                }
                elev[p] = to;
            }
    }

    /**
     * Metre worlds: leaves the channels of small streams to the last pass, which draws them a metre to the column
     * ({@link com.github.xandergos.terraindiffusionmc.hydro.BrookBeds}). Their valley stays as carved and their pixels keep
     * their water, which marks them for what grows and lives there; but the ground in them reaches just over it. Channels
     * between its two widths keep part of their bed.
     */
    private static void leaveBrooks(float[] elev, short[] water, Near near, float[] lake) {
        for (int p = 0; p < elev.length; p++) {
            if (water[p] == NO_WATER || !near.has(p) || lake != null && !Float.isNaN(lake[p])) continue;
            boolean second = near.d[p] >= near.hw[p] && near.best2[p] != Float.MAX_VALUE && near.d2[p] < near.hw2[p];
            float share = com.github.xandergos.terraindiffusionmc.hydro.BrookBeds.share(2f * (second ? near.hw2[p] : near.hw[p]));
            if (share <= 0f) continue;
            float top = Math.min(second ? near.level2[p] : near.level[p], water[p] + 0.5f) + 0.15f;
            if (top > elev[p]) elev[p] = lerp(elev[p], top, share);
        }
    }

    /** Keeps the water in: ground beside a channel reaches at least the water's surface. */
    private static void keepIn(float[] elev, short[] water, short[] flow, Near near, float[] ground0, int H, int W, int scale,
                               int sea, boolean v7) {
        for (int p = 0; p < H * W; p++) {
            if (water[p] != NO_WATER) continue;
            // the sea is not walled off from a river flowing out into it (a lake is still held in), nor from the
            // still water at its own level that a river's mouth is: that wall was a sill a
            // block wide across the mouth, all along the coast the channel was cut through
            boolean atSea = ground0 != null && ground0[p] < 0f;
            short most = NO_WATER;
            for (int k = 0; k < 4; k++) {
                int dy = k == 0 ? -1 : k == 1 ? 1 : 0, dx = k == 2 ? -1 : k == 3 ? 1 : 0, y = p / W + dy, x = p % W + dx, q = y * W + x;
                if (y < 0 || x < 0 || y >= H || x >= W || water[q] == NO_WATER) continue;
                if (atSea && (flow[q] & 0xff) != 0 && !passes(near, q, -dy, -dx)) continue;
                if (water[q] > most) most = water[q];
            }
            if (most == NO_WATER) continue;
            int need = yOf(most, scale);
            if (atSea && need <= sea) continue;
            if (v7) {
                // (relief version 7: to the water's surface, in metres as in blocks)
                elev[p] = Math.max(elev[p], most);
            } else if (yOf(toShort(elev[p]), scale) < need) {
                elev[p] = Math.max(elev[p], lowestAt(need, scale));
            }
        }
    }

    /** Whether the river flows past the block (dy, dx) beside its pixel q, not out over it: beside the sea a bank keeps it in there. */
    private static boolean passes(Near near, int q, int dy, int dx) {
        if (near == null || !near.has(q)) return false;
        float di = near.di[q], dj = near.dj[q];
        // (by its edge the steps of a slanting shore face it too)
        return near.d[q] > 0.7f * near.hw[q] || di * dy + dj * dx < 0.7f * (float) Math.sqrt(di * di + dj * dj);
    }

    /**
     * The distance (m) from block pixel (bi, bj) to the nearest confluence of coarse cell
     * (ci, cj) in {@code js} (records of {@link #JREC}: native i, j, half width, cell i, cell j,
     * reach) into {@code out[0]}, and the joining river's half width (m) into {@code out[1]}.
     */
    private static void nearestJunction(float[] js, int count, float pi, float pj, float[] out, int ci, int cj) {
        float best = Float.MAX_VALUE, hw = 0f;
        for (int k = 0; k < count; k++) {
            if (js[JREC * k + 3] != ci || js[JREC * k + 4] != cj) continue;
            float di = js[JREC * k] - pi, dj = js[JREC * k + 1] - pj;
            float d = (float) Math.sqrt(di * di + dj * dj) * RES;
            if (d < best) {
                best = d;
                hw = js[JREC * k + 2];
            }
        }
        out[0] = best;
        out[1] = hw;
    }

    /**
     * Terrain version 4: how far (0 to 1) the ground at pixel p, outside its nearest channel,
     * is the point of land between a tributary and the river it joins, which their currents
     * wear down to a low bar. Only the point is:
     * <ul>
     *   <li>of the pixel's nearest channel and the nearest other channel, one is a tributary
     *       ending at a confluence in {@code js} (the nearer confluence, if both are);</li>
     *   <li>their nearest points lie on opposite sides of the pixel (in directions at least
     *       90 degrees apart, fully from 110 degrees), as between two arms converging at an acute
     *       angle, and not the same way, as on the bank across the river from the mouth;</li>
     *   <li>both flow towards the confluence there, so the banks of the river below it are left
     *       alone;</li>
     *   <li>the pixel lies close to both channels and within a few channel widths of the
     *       confluence (three widths of the smaller of them and six blocks): a bar that runs
     *       back from the tip of the point, flat by the water and rising into the banks.</li>
     * </ul>
     *
     * @param pi the pixel's native row
     * @param pj the pixel's native column
     */
    private static float pointOfLand(Near near, int p, float[] js, int count, float pi, float pj, float bm) {
        if (near.best2[p] == Float.MAX_VALUE || near.cap[p] || near.cap2[p]) return 0f;
        float hw = near.hw[p], hw2 = near.hw2[p];
        float out = near.d[p] - hw, out2 = near.d2[p] - hw2;
        if (out < 0f || out2 < 0f) return 0f;
        int rid = near.rid[p], rid2 = near.rid2[p];
        float ji = 0f, jj = 0f, jd = Float.MAX_VALUE;
        for (int k = 0; k < count; k++) {
            int id = (int) js[JREC * k + 5];
            if (id < 0 || (id != rid && id != rid2)) continue;
            float di = js[JREC * k] - pi, dj = js[JREC * k + 1] - pj;
            float d = (float) Math.sqrt(di * di + dj * dj) * RES;
            if (d < jd) {
                jd = d;
                ji = js[JREC * k];
                jj = js[JREC * k + 1];
            }
        }
        // (as large as the smaller of the two makes it: a stream leaves no bar of a river's size)
        float both = 2f * Math.min(hw, hw2), reachJ = 3f * both + 6f * bm;
        if (jd >= reachJ) return 0f;
        // both flow towards the confluence (a block's slack where the nearest point lies at it)
        float ti = near.toI[p], tj = near.toJ[p], ti2 = near.toI2[p], tj2 = near.toJ2[p];
        float slack = bm / RES;
        if (near.di[p] * (ji - pi - ti) + near.dj[p] * (jj - pj - tj) < -slack) return 0f;
        if (near.di2[p] * (ji - pi - ti2) + near.dj2[p] * (jj - pj - tj2) < -slack) return 0f;
        // on opposite sides of the pixel
        float l1 = (float) Math.sqrt(ti * ti + tj * tj), l2 = (float) Math.sqrt(ti2 * ti2 + tj2 * tj2);
        if (l1 < 1e-6f || l2 < 1e-6f) return 0f;
        float cos = (ti * ti2 + tj * tj2) / (l1 * l2);
        float apart = 1f - RiverRouter.smoothstepPublic(clamp01((cos + 0.34f) / 0.34f));
        // close to both: flat by the water, rising towards the edge of the point and away from
        // the confluence
        float span = Math.max(4f * bm, 1.2f * both);
        float a = 1f - RiverRouter.smoothstepPublic(clamp01(((out + out2) / span - 0.4f) / 0.6f));
        float b = 1f - RiverRouter.smoothstepPublic(clamp01((jd / reachJ - 0.5f) / 0.5f));
        return apart * a * b;
    }

    // ------------------------------------------------------------------
    // Terrain versions 1 and 2
    // ------------------------------------------------------------------

    /** A parabola below the water, at least one block deep. */
    private static float bedDepth(Near near, int p, float bm) {
        float u = near.d[p] / near.hw[p];
        return Math.max(1.05f * bm, near.depth[p] * (1f - u * u));
    }

    /** Banks rising at a fixed slope from a block above the water, at least that high close in. */
    private static float classicBank(Near near, int p, float ground, float bm) {
        float L = near.level[p], hw = near.hw[p], out = near.d[p] - hw;
        float u = out / Math.max(1e-3f, near.reach[p] - hw);
        float hb = Math.min(ground, L + 1.05f * bm + out * BANK_SLOPE);
        if (out < 2.5f * bm) hb = Math.max(hb, L + 1.05f * bm);
        float w = RiverRouter.smoothstepPublic(Math.max(0f, Math.min(1f, (u - 0.4f) / 0.6f)));
        return hb + (ground - hb) * w;
    }

    // ------------------------------------------------------------------
    // Terrain version 3
    // ------------------------------------------------------------------

    /**
     * Depth of the water (m) at a channel pixel; negative where a bar stands out of it.
     *
     * <ul>
     *   <li>Across the channel the deepest line moves towards the outer bank of a bend, by up to
     *       0.4 of the half width in the tightest; the outer side is a parabola, steep at the
     *       bank, and the inner side flattens into a long point bar.</li>
     *   <li>Along it, pools in bends and riffles between: about 0.65 to 1.6 times the depth,
     *       repeating every six channel widths.</li>
     *   <li>In tight bends of channels wider than five blocks the point bar rises out of the
     *       water near the inner bank.</li>
     *   <li>Braided reaches carry bars elongated down the river, with deeper threads between.</li>
     *   <li>The bed has a texture of about a third of a block.</li>
     * </ul>
     *
     * <p>Since terrain version 4 the bed texture never lifts the bed above the water (the water
     * stays at least half a block deep where the channel holds any), and braid bars ({@link
     * #braidBar}) are bars many blocks long and several wide, kept off a winding main thread that
     * always stays open, and only in channels more than eight blocks wide: a river is never
     * strewn with single blocks standing out of its water.
     */
    private static float shapedDepth(Near near, int p, float bm, double bx, double bz) {
        float hw = near.hw[p], detail = near.detail[p];
        float u = near.n[p] / hw;
        float b = Math.max(-1f, Math.min(1f, near.curv[p] * 4f * hw));   // bend tightness, signed to the outer bank
        float n0 = 0.4f * b;
        float x = u - n0;
        boolean outer = x * b >= 0f;
        float v = Math.min(1f, Math.abs(x) / (outer ? 1f - Math.abs(n0) : 1f + Math.abs(n0)));
        float prof = outer ? 1f - v * v : lerp(1f - v * v, 1f - v, Math.abs(b));
        float poolPhase = near.an != null ? near.an[p] / 12f : near.along[p] / (12f * hw);
        float pool = 1f + detail * (0.22f * (float) Math.sin(2f * Math.PI * poolPhase)
                + 0.35f * (Math.abs(b) - 0.25f));
        pool = Math.max(0.65f, Math.min(1.6f, pool));
        float depth = near.depth[p] * pool * prof;
        boolean v4 = WorldTerrain.riverHierarchy();
        if (v4) {
            // (terrain version 4) the texture roughens the bed but never lifts it out of the
            // water: only the bars below do that, as whole shapes, so no lone blocks stand in the
            // channel and its edge is water to the bank
            depth = Math.max(depth + 0.35f * bm * BED.at(bx, bz), Math.max(Math.min(depth, 0.5f * bm), 0.05f * bm));
        } else {
            depth += 0.35f * bm * BED.at(bx, bz);
        }
        float braid = near.braid[p];
        // (relief version 4) a bar near a bank is joined to it, as a lateral bar: no sliver of
        // water left between them
        boolean steady = RiverRouter.fineDrainage();
        boolean attach = v4 && com.github.xandergos.terraindiffusionmc.world.WorldRelief.channels() && !steady;
        if (braid > 0.02f && (Math.abs(u) < 0.85f || attach)) {
            if (v4) {
                float bar = braidBar(near, p, u, hw, bm, braid, attach);
                // (relief version 7) bars are islands within the channel: none within a third of
                // the half width of either bank (a sixth in a fully braided reach, whose bars
                // spread across its belt), so the bank line runs on unbroken beside them
                if (steady) {
                    float keep = 0.5f + 0.2f * clamp01(braid);
                    bar *= 1f - RiverRouter.smoothstepPublic(clamp01((Math.abs(u) - keep) / 0.15f));
                    if (bar < 0.08f - 0.04f * clamp01(braid)) bar = 0f;
                }
                if (bar > 0f) return -0.1f * bm - bar * 1.6f * bm;
                depth *= 1f + 0.25f * braid;
            } else {
                float nb = 0.5f + 0.5f * BARS.GetNoise(near.along[p] / (2.2f * hw) + near.salt[p], near.n[p] / (0.35f * hw));
                float thr = 0.66f - 0.3f * braid;
                if (nb > thr) return -0.1f * bm - (nb - thr) / (1f - thr) * 1.6f * bm;
                depth *= 1f + 0.5f * braid * (thr - nb);
            }
        }
        if (!outer && Math.abs(b) > 0.3f && hw > 2.5f * bm) {
            float start = 1f - 0.5f * Math.abs(b);
            float e = RiverRouter.smoothstepPublic(Math.max(0f, Math.min(1f, (v - start) / (1f - start))));
            float shoal = e * (depth + 0.5f * bm) * Math.min(1f, (hw / bm - 2.5f) / 3f) * detail;
            // (relief version 7) the point bar shoals the inner side of the bend under shallow
            // water, but stands out of it nowhere: the water's edge stays at the bank
            depth = steady ? Math.max(depth - shoal, Math.min(depth, 0.3f * bm)) : depth - shoal;
        }
        return depth;
    }

    /**
     * Relief version 7: depth of the water (m) at a channel pixel, negative where a braid bar
     * stands out of it, by the bed model of {@link Riverbed}. {@code out} (two or more) gets
     * the column's D50 (m) and its morphological unit.
     *
     * <ul>
     *   <li>Across: pyRiverBed's bed (Beck 1988) for the lagged curvature, its mean depth the
     *       channel's carved depth, tapering to the banks over their last tenth or so.</li>
     *   <li>Along: in pool-riffle reaches pools {@code 1 + RP_AMP} times as deep at the bends
     *       and riffles {@code 1 - RP_AMP} at the crossings, or free pools every five to seven
     *       widths on straight gravel stretches; in step-pool reaches a plunge pool below each
     *       step, shoaling to the next step's crest.</li>
     *   <li>Braid bars as {@link #shapedDepth} lays them, so no bar or water column moves.</li>
     * </ul>
     */
    private static float bedV7(Near near, BedBlend blend, int p, float bm, double bx, double bz, float[] out) {
        float hw = near.hw[p], detail = near.detail[p], h = near.depth[p];
        float u = near.n[p] / hw, B = 2f * hw;
        float s = near.bedSlope[p], d50 = near.d50[p];
        boolean still = near.freeWave[p] < 0f;
        // across: the transverse slope S_T = A H C_lag xi, held where the linear closure
        // over-predicts it so that the centre line keeps its water (h_c > 0 needs |S_T| b < 4 H)
        float st = Riverbed.scourFactor(hw, h) * h * near.cLag[p] * Riverbed.XI;
        st = Math.max(-3f * h / hw, Math.min(3f * h / hw, st));
        float z = Riverbed.beckDepth(near.n[p], hw, h, st, out);
        float onBar = out[1];
        // (a channel a few blocks wide or more: from every stretch of river near, not the nearest alone)
        boolean mixed = blend != null && blend.w[p] > 1e-4f;
        float bw = mixed ? 1f / blend.w[p] : 0f;
        float au = Math.min(1f, Math.abs(u));
        float au2 = au * au;
        // along: riffles and pools
        float wPR = still ? 0f : Riverbed.poolRiffle(s);
        boolean gravel = d50 >= Riverbed.GRAVEL_MIN;
        float psiBend = Math.max(-1f, Math.min(1f, Math.abs(near.cLag[p]) * B / 0.125f - 1f));
        float wb = RiverRouter.smoothstepPublic(clamp01(near.bendEnv[p] / 0.15f));
        float psiFree = gravel && !still ? (float) Math.cos(2.0 * Math.PI * near.an[p] / near.freeWave[p]) : 0f;
        float psi = wb * psiBend + (1f - wb) * psiFree;
        float m = 1f + Riverbed.RP_AMP * wPR * detail * psi;
        if (mixed) {
            z = blend.depth[p] * bw;   // (riffles and pools and all)
            m = 1f;
        }
        z *= 1f - au2 * au2 * au2;   // the banks
        // along: steps and pools
        // (step-pools are a small stream's: a river wider than about 30 m runs down such a slope
        // in rapids, a cascade of boulders, rather than in regular steps)
        float narrow = 1f - RiverRouter.smoothstepPublic(clamp01((B - 20f) / 20f));
        float wS = still ? 0f : Riverbed.stepPool(s) * detail * narrow;
        float stepL = Riverbed.stepLength(s, B, 2.5f * bm);
        float a = near.along[p] / stepL;
        float phi = a - (float) Math.floor(a);   // 0 just below a step, 1 at the next one's crest
        if (wS > 0f) {
            float hs = Math.max(0.5f * s * stepL, Math.min(2f * s * stepL, 2f * d50));   // about the D84
            float g = (1f - phi) * (1f - phi) - 1f / 3f;
            m += wS * (hs / h) * g;
        }
        m = Math.max(0.3f, m);
        if (mixed && wS <= 0.5f && !still) {
            sortBed(blend, p, bw, h, z, bx, bz, Math.max(Riverbed.cascade(s), Riverbed.stepPool(s) * (1f - narrow)) * detail, out);
            return bedDepthV7(near, p, u, hw, bm, bx, bz, z * m, wS);
        }
        // what lies on the bed
        int unit = Riverbed.RUN;
        float grain = d50;
        if (!still) {
            if (Math.max(Riverbed.cascade(s), Riverbed.stepPool(s) * (1f - narrow)) * detail > 0.5f) {
                unit = Riverbed.CASCADE;
            } else if (wS > 0.5f) {
                if (phi > 1f - bm / stepL) {
                    unit = Riverbed.STEP;
                    grain *= 2f;
                } else if (phi < 0.35f) {
                    unit = Riverbed.POOL;
                    grain *= 0.5f;
                }
            } else if (wPR * detail > 0.5f && psi > 0.4f) {
                unit = Riverbed.POOL;
                grain *= 0.5f;
            } else if (wPR * detail > 0.5f && psi < -0.4f) {
                unit = Riverbed.RIFFLE;
                grain *= 2f;
            }
            if (onBar > 0.5f && Math.abs(st) * hw > 0.3f * h && unit != Riverbed.STEP) {
                unit = Riverbed.BAR;   // the point bar on the inner bank
                grain = 0.25f * d50;
            }
        }
        out[0] = grain;
        out[1] = unit;
        return bedDepthV7(near, p, u, hw, bm, bx, bz, z * m, wS);
    }

    /**
     * What lies on the bed of a channel a few blocks wide or more. The flow sorts its load by the
     * shear it puts on the bed, which goes with the depth of water over it (tau = rho g h S), so the
     * grain it leaves goes with the depth too: finer up the point bars and towards the banks, coarser in
     * the thread; and by the riffles and pools (riffles twice as coarse as the reach, pools half). Every
     * part of that changes gradually, and the patches a bed lies in (a few to a few dozen blocks
     * across, sizes within a factor of two or so) break the borders between one material and the next.
     */
    private static void sortBed(BedBlend blend, int p, float bw, float h, float z, double bx, double bz, float cascade, float[] out) {
        float pool = blend.pool[p] * bw, bar = blend.bar[p] * bw;
        float patch = BED.at(ExactPlaces.of(0.33f * bx) + 311.7f, ExactPlaces.of(0.33f * bz) - 97.1f), speck = BED.at(ExactPlaces.of(1.3f * bx) - 41.9f, ExactPlaces.of(1.3f * bz) + 17.3f);
        float shear = Math.max(-2f, Math.min(1f, (float) (Math.log(Math.max(0.05f, z / h)) / Math.log(2))));
        float lg = blend.grain[p] * bw + 0.8f * shear - 1.2f * Math.max(0f, pool) - Math.min(0f, pool) - 0.6f * bar + 0.9f * patch + 0.5f * speck;
        out[0] = Math.min(Riverbed.D_MAX, (float) Math.pow(2.0, lg));
        float edge = 0.18f * patch + 0.08f * speck;
        out[1] = cascade + edge > 0.5f ? Riverbed.CASCADE : bar + edge > 0.5f ? Riverbed.BAR
                : pool + edge > 0.4f ? Riverbed.POOL : pool + edge < -0.4f ? Riverbed.RIFFLE : Riverbed.RUN;
    }

    /** No rock stands in a rapid at a column ({@link #rock}). */
    private static final int NO_ROCK = Integer.MIN_VALUE;

    /**
     * A wide river's water at a pixel ({@link Rapids}): its level there, and in {@code out} how steeply it falls, and the
     * blocks it stands at a little above and below.
     */
    private static void step(Near near, Rapids steps, int p, float bm, int scale, float[] out) {
        float s = near.along[p], u = Math.max(-1f, Math.min(1f, near.nl[p] / near.hw[p]));
        near.level[p] = steps.level(s, u);
        out[1] = out[2] = 0f;
        if (near.d[p] >= near.hw[p]) return;
        float r = fromLip(near, p, bm);
        float above = steps.level(s - r, u), below = steps.level(s + r, u);
        out[0] = Math.max(0f, above - below) / (2f * r);
        out[1] = yOf(toShort(above), scale);
        out[2] = yOf(toShort(below), scale);
    }

    /** How far (m) from a lip, along the river, rock may stand. */
    private static float fromLip(Near near, int p, float bm) {
        return Math.max(2.5f * bm, Math.min(6f * bm, near.hw[p] / 12f));
    }

    /**
     * How deep (m) a rock's foot lets the water be, {@code blocks} further than rock may stand from the lip or {@code over}
     * ({@link Rapids#rock}) beside it: it widens downwards under two blocks of water, about a block out for every two down.
     */
    private static float foot(float over, int blocks, float bm) {
        return 1f + bm * Math.max(2.05f, 1.05f + 2f * Math.max(blocks, -over / Rapids.RIM));
    }

    /** {@link #foot} of a rock that stands up to three blocks nearer to a lip than this column, where the water is deep enough for it. */
    private static float footBeyond(Near near, Rapids steps, int p, float bm, int scale, float depth) {
        int most = Math.min(3, (int) (0.5f * ((depth - 1f) / bm - 1.05f)));
        float s = near.along[p], u = Math.max(-1f, Math.min(1f, near.nl[p] / near.hw[p])), r = fromLip(near, p, bm);
        // (water never rises downstream: where it stands level over the whole way there is no lip)
        if (most < 1 || steps.share(s) <= 0.5f || fall(steps, s, u, r + most * bm, scale) == 0) return Float.MAX_VALUE;
        for (int k = 1; ; k++) {
            int fall = fall(steps, s, u, r + k * bm, scale);
            if (fall > 0 || k == most) return foot(steps.rock(s, near.nl[p], 2f * near.hw[p], bm, fall), k, bm);
        }
    }

    /** How many blocks the water falls from r above to r below a place in a wide river. */
    private static int fall(Rapids steps, float s, float u, float r, int scale) {
        return yOf(toShort(steps.level(s - r, u)), scale) - yOf(toShort(steps.level(s + r, u)), scale);
    }

    /**
     * The bed of a wide river where it steps down: coarser where it falls faster than the reach's mean, finer where it lies
     * quiet; and the rock that stands in its way, as the block it reaches, or {@link #NO_ROCK}.
     */
    private static int rock(Near near, Rapids steps, int p, float bm, int scale, float depth, float[] step, float[] bedOut, byte[] bed) {
        float hw = near.hw[p], s = near.along[p];
        if (bedOut[0] >= Riverbed.GRAVEL_MIN && near.bedSlope[p] > 1e-4f) {
            float times = Math.max(0.5f, Math.min(2f, step[0] / near.bedSlope[p]));
            bed[p] = Riverbed.code(Math.min(Riverbed.D_MAX, bedOut[0] * (1f + (times - 1f) * steps.share(s))), (int) bedOut[1]);
        }
        int fall = (int) (step[1] - step[2]);
        if (near.d[p] <= 0.97f * hw) {
            if (fall >= 1) {
                float over = steps.rock(s, near.nl[p], 2f * hw, bm, fall);
                if (over >= 0f) return (int) step[1] + (over > Rapids.HIGH ? 1 : 0);
                step[3] = foot(over, 0, bm);
            } else {
                step[3] = footBeyond(near, steps, p, bm, scale, depth);
            }
        }
        // boulders the flow leaves lying where it runs fastest
        float u = near.n[p] / hw, outer = near.freeWave[p] < 0f ? 0f : clamp01(8f * near.cLag[p] * 2f * hw * u - 0.6f);
        if (bedOut[0] >= Riverbed.GRAVEL_MIN && steps.pile(s, u, 2f * hw, bm, near.speed[p], outer)) {
            bed[p] = Riverbed.code(Math.max(0.3f, bedOut[0]), Riverbed.BOULDERS);
        }
        return NO_ROCK;
    }

    /** {@link #bedV7}: the depth with the bed's texture and the braid bars laid on it. */
    private static float bedDepthV7(Near near, int p, float u, float hw, float bm, double bx, double bz, float depth, float wS) {
        // a little texture (less where steps order the bed), never lifting the bed out of the water
        depth = Math.max(depth + 0.2f * bm * (1f - 0.7f * wS) * BED.at(bx, bz), Math.max(Math.min(depth, 0.5f * bm), 0.05f * bm));
        float braid = near.braid[p];
        if (braid > 0.02f && Math.abs(u) < 0.85f) {
            float bar = braidBar(near, p, u, hw, bm, braid, false);
            float keep = 0.5f + 0.2f * clamp01(braid);
            bar *= 1f - RiverRouter.smoothstepPublic(clamp01((Math.abs(u) - keep) / 0.15f));
            if (bar < 0.08f - 0.04f * clamp01(braid)) bar = 0f;
            // (a bar is built up to the level of the floods, a fifth or so of the drawn depth over the mean water: highest in
            // its middle, level with the water at its edges)
            if (bar > 0f) {
                float up = clamp01(1.4f * bar + 0.25f * BED.at(0.7f * bx, 0.7f * bz));
                return -Math.min(1.6f * bm, 0.2f * near.depth[p]) * up - 0.01f * bm;
            }
            depth *= 1f + 0.25f * braid;
        }
        return depth;
    }

    /** The block a bar's ground reaches where it stands {@code -depth} (m) over the water: the water's own or the one above. */
    private static int barTop(int yw, float L, float depth, float bm, int scale, boolean v7) {
        if (v7) return depth < -0.5f * bm ? yw + 1 : yw;
        return Math.min(Math.max(yw, yOf(toShort(L - depth), scale)), yw + 1);
    }

    /**
     * Terrain version 4: how far a braid bar stands out of the water at a channel pixel, 0 where
     * none (then up to 1). Bars are whole shapes, a few across a wide channel and several widths
     * long, never narrower than about four blocks or shorter than about fifteen; a channel needs
     * a half width of four blocks to hold any. None stands on the main thread, which winds from
     * bank to bank down the reach, so the river always has an open way through its bars.
     */
    private static float braidBar(Near near, int p, float u, float hw, float bm, float braid, boolean attach) {
        // (relief version 4) bars need a wider channel, so a narrow one is not speckled with them
        float room = RiverRouter.smoothstepPublic(clamp01((hw / bm - (attach ? 5f : 4f)) / 4f));
        if (room <= 0f) return 0f;
        float nl = near.nl[p];
        if (attach && Math.abs(u) > 0.7f) {
            // between 0.7 of the half width and the bank: as at 0.7, so a bar reaching that far
            // runs on into the bank and none ends a block short of it
            float k = 0.7f / Math.abs(u);
            u *= k;
            nl *= k;
        }
        // the frame in half widths (see Near.an): thread every 7, bars every 3.5, long down the river
        float an = near.an[p], salt = near.salt[p];
        float thread = 0.45f * BARS.GetNoise(an / 7f + 0.37f * salt, 101.3f + 0.013f * salt);
        float keep = RiverRouter.smoothstepPublic(clamp01((Math.abs(u - thread) - 0.14f) / 0.12f));
        float nb = 0.5f + 0.5f * BARS.GetNoise(an / 3.5f + salt, nl / Math.max(0.9f * hw, 6f * bm));
        float thr = 0.72f - 0.2f * braid;
        float e = (nb - thr) / (1f - thr) * keep * room;
        // (relief version 4) only the fuller part of a bar stands out: no thin slivers at its edges
        return e > (attach ? 0.12f : 0.04f) ? e : 0f;
    }

    private static float clamp01(float x) {
        return Math.max(0f, Math.min(1f, x));
    }

    /**
     * Ground (m) at a pixel beside a channel. Where the ground stands above the water the bank
     * rises from just above it (half a block to a block, varying along the river) at a slope
     * that varies too: steep where a bend cuts into it, gentle on the inner side; on some
     * stretches in flights of terraces. Where the ground lies below the water a natural levee
     * slopes away from the bank until it meets the ground. A river cut down into its valley
     * (one graded to the sea) has a flat valley floor beside it first, where its bends have planed
     * the ground away, and its banks rise beyond that.
     */
    private static float shapedBank(Near near, int p, float ground, float bm, double bx, double bz, boolean v7) {
        float vf = near.floor[p];
        float L = near.level[p], hw = near.hw[p], out = Math.max(0f, near.d[p] - hw - vf);
        float zone = Math.max(1e-3f, near.reach[p] - hw - vf);
        float k = 0.5f + 0.5f * BANK.at(bx, bz);
        float b = Math.max(-1f, Math.min(1f, near.curv[p] * 4f * hw)) * near.detail[p];
        boolean outer = near.n[p] * b > 0f;
        // relief version 7: the smallest streams (a block or two wide) run flush with the ground
        // beside them, whose banks rise gently from the water, not in a ditch a block deep
        float flush = v7 ? 1f - RiverRouter.smoothstepPublic(Math.max(0f, Math.min(1f, (hw - 0.5f * bm) / (2.5f * bm)))) : 0f;
        float rim = L + bm * (0.55f + 0.5f * k) * (1f - 0.9f * flush);
        if (ground >= rim) {
            float slope = lerp(0.3f, 1.4f, k) * (outer ? 1f + 1.3f * Math.abs(b) : 1f - 0.6f * Math.abs(b)) * (1f - 0.6f * flush);
            float hb = Math.min(ground, rim + out * slope);
            float tz = TERRACE.at(bx, bz);
            float step = 2.2f * bm;
            if (tz > 0.25f && hb - L > step) {
                // terraces: flat treads at steps of about two blocks, with short risers
                float s = (hb - L) / step;
                float fl = (float) Math.floor(s);
                float riser = RiverRouter.smoothstepPublic(Math.max(0f, Math.min(1f, (s - fl - 0.7f) / 0.3f)));
                float terraced = L + (fl + riser) * step;
                hb = Math.min(ground, lerp(hb, terraced, Math.min(1f, (tz - 0.25f) / 0.25f)));
            }
            float u = out / zone;
            float w = RiverRouter.smoothstepPublic(Math.max(0f, Math.min(1f, (u - 0.5f) / 0.5f)));
            if (v7 && !outer && hw > 3f * bm && RiverRouter.meanders()) {
                // (relief version 7 with meanders) scroll bars: on the inner side of a bend of a
                // gentle, meandering river, the point bars the channel left as it migrated
                // outwards stand as low ridges with wet swales between, parallel to the bank, a
                // little more than half a channel width apart, fading away from the river
                float tight = RiverRouter.smoothstepPublic(clamp01((Math.abs(b) - 0.15f) / 0.3f));
                float gentle = near.slope[p] < 0f ? 0f : 1f - RiverRouter.smoothstepPublic(clamp01((near.slope[p] - 0.0015f) / 0.002f));
                float low = 1f - RiverRouter.smoothstepPublic(clamp01((ground - rim) / (2f * bm)));
                float a = tight * gentle * low * (1f - RiverRouter.smoothstepPublic(clamp01((u - 0.4f) / 0.6f)));
                if (a > 0f) {
                    float c = (float) Math.cos(2.0 * Math.PI * out / (1.2f * hw));
                    hb = Math.max(rim - 0.3f * bm, hb - 0.55f * bm * a * (0.5f + 0.5f * c));
                    ground = Math.min(ground, Math.max(hb, ground - 0.55f * bm * a * (0.5f + 0.5f * c)));
                }
            }
            return hb + (ground - hb) * w;
        }
        float sl = Math.max(0.08f, (rim - ground) / Math.max(bm, 0.85f * zone));
        return Math.max(ground, rim - out * sl);
    }

    /** A flood plain raises ground g metres over the sea to this times (1 + g) metres at most, so it comes down to the shore. */
    private static final float SHORE_FILL = 2f;

    /**
     * Relief version 7: ground (m) beside a channel that lies in a valley of its own making
     * ({@code ValleyShape}). From the water's edge a low bank rises to a flood plain, wide on the
     * inside of a bend and narrow where the river runs against its valley's side outside it;
     * beyond, the valley's side climbs at the angle its material holds, starting gently at its foot,
     * in places over the treads of old terraces, and rounds off into the ground above. Where the
     * ground lies low by the water there is only the bank, and where it lies below it a natural
     * levee slopes away.
     */
    private static float valleyBank(Near near, int p, float level, float ground, float bm, double bx, double bz) {
        return valleyBank(level, near.hw[p], near.d[p], near.reach[p], near.plain[p], near.side[p], near.cut[p], near.slope[p],
                outer(near.curv[p], near.hw[p], near.detail[p], near.n[p]), ground, bm, bx, bz);
    }

    /** {@code sides} with those of reach {@code id} added; null while no reach has any. */
    private static SteepWater.Sides[] sides(SteepWater.Sides[] sides, int id, RiverRouter.Reach r) {
        SteepWater.Sides q = SteepWater.Sides.of(r);
        if (q == null && sides == null) return null;
        if (sides == null) sides = new SteepWater.Sides[id + 4];
        else if (sides.length <= id) sides = Arrays.copyOf(sides, id + 4);
        sides[id] = q;
        return sides;
    }

    /**
     * The level (m) the land at a pixel goes by, beside a river whose water stands at {@code level} there ({@link SteepWater.Sides}); as far as
     * the land goes by a deeper one than the river's even course, it may be cut that much deeper.
     */
    private static float beside(SteepWater.Sides[] sides, Near near, Rapids steps, int p, float level) {
        int id = near.rid[p];
        if (id >= sides.length || sides[id] == null) return level;
        float s = near.along[p];
        if (steps != null) s = steps.shifted(s, Math.max(-1f, Math.min(1f, near.nl[p] / near.hw[p])));
        float under = sides[id].under(s, near.d[p] - near.hw[p]);
        near.cut[p] += under;
        return sides[id].pool(s, level) + (sides[id].deep(s) - under);
    }

    /**
     * How much more (m) than a lip the bank stands over the ground to hold a pool that lies in front of a drop: up to {@link #POOL_BANK} blocks, a
     * block less with every block from the water. Over lower ground it pours down its bank, as any river does there.
     */
    private static float holds(SteepWater.Sides[] sides, Near near, int p, float bm) {
        int id = near.rid[p];
        if (id >= sides.length || sides[id] == null || !sides[id].pools(near.along[p])) return 0f;
        return Math.max(0f, Math.min(POOL_BANK, POOL_BANK + 1f - (near.d[p] - near.hw[p]) / bm) * bm - LIP_M);
    }

    /** Puts a river's columns near its drops from pool to pool where they stand by the lines of those ({@link SteepWater.Lips#along}). */
    private static void byLips(Near near, SteepWater.Lips lips, int id, int r0, int r1, int c0, int c1, int oz, int ox, int w, int scale) {
        float[] across = new float[1];
        for (int y = r0; y < r1; y++) {
            for (int x = c0, p = y * w + c0; x < c1; x++, p++) {
                if (near.rid[p] != id) continue;
                across[0] = near.nl[p];
                near.along[p] = lips.along((oz + y + 0.5f) / scale, (ox + x + 0.5f) / scale, near.along[p], across);
                near.nl[p] = across[0];
            }
        }
    }

    /** The same for the river that is the second nearest from now on. */
    private static void beside(SteepWater.Sides[] sides, Near near, int p) {
        int id = near.rid[p];
        if (id < sides.length) beside(sides[id], near, p, near.along[p], near.d[p] - near.hw[p]);
    }

    private static void beside(SteepWater.Sides q, Near near, int p, float s, float out) {
        if (q == null || !(out > 0f)) return;
        float under = q.under(s, out);
        near.level2[p] = q.pool(s, near.level2[p]) + (q.deep(s) - under);
        near.cut2[p] += under;
    }

    /** How far outside (up to 1) or inside (down to -1) a tight bend a place lies, n metres to the side of the channel's middle. */
    private static float outer(float curv, float hw, float detail, float n) {
        float b = Math.max(-1f, Math.min(1f, curv * 4f * hw)) * detail;
        return n >= 0f ? b : -b;
    }

    private static float valleyBank(float L, float hw, float d, float reach, float plainM, float side, float cut, float fall, float outer,
                                    float ground, float bm, double bx, double bz) {
        float out = Math.max(0f, d - hw), zone = Math.max(1e-3f, reach - hw);
        float k = 0.5f + 0.5f * BANK.at(bx, bz);
        float rim = L + rimM(hw, k, bm);
        float wide = 0.5f + 0.5f * TERRACE.at(ExactPlaces.of(0.8f * bx) - 517.3f, ExactPlaces.of(0.8f * bz) + 211.9f);
        float plain = plainM * (0.55f + 0.9f * wide) * (1f - 0.75f * Math.max(0f, outer) - 0.4f * Math.min(0f, outer));
        if (ground < rim) {
            // low ground, filled to a flood plain that falls away in a natural levee; beside the sea, which it does not
            // fill, it comes down to the shore with the ground, and only the bank itself holds the water
            float to = filled(rim, ground, plainM, zone, out, wide, bm);
            return Math.max(ground, Math.min(to, Math.max(rim - side * out, SHORE_FILL * (1f + Math.max(0f, ground)))));
        }
        float slope = side * (0.8f + 0.5f * k) * (1f + 0.8f * Math.max(0f, outer));
        // the flood plain, all but level (a little ridge and swale of its own), then the side
        float hb = rim + 0.012f * Math.min(out, plain) + 0.25f * bm * (k - 0.5f) * clamp01(out / (6f * bm));
        float x = out - plain;
        if (x > 0f) {
            float foot = 3f * bm;
            float up = slope * (x - foot * (1f - (float) Math.exp(-x / foot)));
            float tz = TERRACE.at(bx, bz);
            float step = 2.2f * bm;
            if (tz > 0.15f && up > 0.3f * step) {
                // terraces: old flood plains left above, treads with a short riser between
                up = lerp(up, stepped(up, step), 0.85f * Math.min(1f, (tz - 0.15f) / 0.25f));
            }
            hb += up;
        }
        float u = out / zone;
        if (hw > 3f * bm && outer < 0f && fall >= 0f && RiverRouter.meanders()) {
            // scroll bars inside the bends of a gentle river ({@link #shapedBank})
            float a = RiverRouter.smoothstepPublic(clamp01((-outer - 0.15f) / 0.3f))
                    * (1f - RiverRouter.smoothstepPublic(clamp01((fall - 0.0015f) / 0.002f)))
                    * (1f - RiverRouter.smoothstepPublic(clamp01((Math.min(ground, hb) - rim) / (2f * bm))))
                    * (1f - RiverRouter.smoothstepPublic(clamp01((out / Math.max(1f, 3f * hw) - 0.4f) / 0.6f)));
            if (a > 0f) {
                float dip = 0.55f * bm * a * (0.5f + 0.5f * (float) Math.cos(2.0 * Math.PI * out / (1.2f * hw)));
                hb = Math.max(rim - 0.3f * bm, hb - dip);
                ground = Math.min(ground, Math.max(hb, ground - dip));
            }
        }
        // the shoulder, rounded off
        float round = 2f * bm, gap = Math.abs(ground - hb);
        float h = Math.min(ground, hb);
        if (gap < round) h = Math.max(h - (round - gap) * (round - gap) / (4f * round), Math.min(h, rim));
        // (never deeper into a mountain side than the river's own size allows: that comes down as it
        // stands, but by the water no steeper than its material holds, where it stood as a wall)
        float edge = rim + RiverRouter.laidBack(slope, out, hw);
        h = Math.max(h, Math.min(ground - cut, edge));
        float w = RiverRouter.smoothstepPublic(clamp01((u - 0.7f) / 0.3f));
        h += (ground - h) * w;
        // nor does it end in a wall where the strip does: it climbs to the ground there at that slope,
        // and where the strip is too narrow for it, evenly over its width in ledges
        float last = ground - RiverRouter.STEEP * slope * (zone - out);
        if (last <= h) return h;
        float even = (ground - rim) * u;
        return last <= edge ? last : Math.max(h, Math.min(last, rim + lerp(even, stepped(even, 2.2f * bm), 0.85f)));
    }

    /** A slope's height {@code up} in ledges: treads {@code step} high above each other with a short riser between. */
    private static float stepped(float up, float step) {
        float s = up / step, fl = (float) Math.floor(s);
        return (fl + RiverRouter.smoothstepPublic(clamp01((s - fl - 0.6f) / 0.4f))) * step;
    }

    // ------------------------------------------------------------------
    // Heights in blocks
    // ------------------------------------------------------------------

    private static int yOf(short metres, int scale) {
        return HeightConverter.convertToMinecraftHeight(metres, scale);
    }

    /** The highest whole-metre height whose block lies at or below {@code y}. */
    private static float highestAtOrBelow(int y, int scale) {
        int lo = -32000, hi = 32000;   // yOf(lo) <= y assumed; find the largest m with yOf(m) <= y
        if (yOf((short) lo, scale) > y) return lo;
        while (lo < hi) {
            int mid = (lo + hi + 1) >> 1;
            if (yOf((short) mid, scale) <= y) lo = mid;
            else hi = mid - 1;
        }
        return lo;
    }

    /** The lowest whole-metre height whose block lies at or above {@code y}. */
    private static float lowestAt(int y, int scale) {
        int lo = -32000, hi = 32000;
        if (yOf((short) hi, scale) < y) return hi;
        while (lo < hi) {
            int mid = (lo + hi) >> 1;
            if (yOf((short) mid, scale) >= y) hi = mid;
            else lo = mid + 1;
        }
        return lo;
    }

    /** The stored (integer metre) height of an elevation, as the heightmap keeps it. */
    private static short toShort(float m) {
        return (short) Math.max(-32768, Math.min(32767, (int) Math.floor(m)));
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static FastNoiseLite noise(int seed, float frequency) {
        FastNoiseLite f = new FastNoiseLite(seed);
        f.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        f.SetFrequency(frequency);
        return f;
    }
}
