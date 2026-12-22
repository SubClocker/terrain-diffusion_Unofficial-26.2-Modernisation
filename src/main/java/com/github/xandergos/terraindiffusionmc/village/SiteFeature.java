package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.hydro.RiverRouter;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.WorldRivers;
import java.util.ArrayList;
import java.util.List;

/**
 * A point of the finished land a town is founded by: a confluence, a river's mouth, the outlet of a lake, a good crossing,
 * or simply the bank. {@link SiteSurvey} knows only that there is one in a cell of 7.68 km; the river courses say where.
 *
 * @param x     block x, on the middle of the water
 * @param z     block z
 * @param half  half the width (blocks) of the water there
 * @param level water level (m)
 * @param flood how high (m) above it the water rises in a flood
 * @param worth how much it draws the town, 0..1; an assumption of the mod
 */
record SiteFeature(SiteKind kind, double x, double z, double half, float level, float flood, float worth) {
    /** Where the river courses come from, replaceable for tools. */
    interface Source {
        /** The rivers of the coarse cells from row ci0 and column cj0 up to ci1 and cj1 (without them). */
        RiverRouter.CellRivers[] cells(int ci0, int cj0, int ci1, int cj1) throws Exception;
    }

    static volatile Source source = (ci0, cj0, ci1, cj1) -> WorldRivers.enabled() ? LocalTerrainProvider.getRiverCells(ci0, cj0, ci1, cj1)
            : new RiverRouter.CellRivers[0];

    private static final float RES = WorldPipelineModelConfig.nativeResolution();
    /** Vertices between two points of an ordinary bank, and looked at each way to tell a narrow place. */
    private static final int BANK = 6, ROUND = 12;

    /**
     * The features within {@code reach} blocks each way of (x, z). Waits for the ground of the area.
     *
     * @throws SiteSearch.NoGround when it cannot be read
     */
    static List<SiteFeature> near(int x, int z, int reach) {
        final int s = SettlementIndex.scale(), cb = SettlementIndex.coarseBlocks();
        RiverRouter.CellRivers[] cells;
        try {
            cells = source.cells(Math.floorDiv(z - reach, cb), Math.floorDiv(x - reach, cb), Math.floorDiv(z + reach, cb) + 1, Math.floorDiv(x + reach, cb) + 1);
        } catch (Exception e) {
            throw new SiteSearch.NoGround(e);
        }
        final double m = s / (double) RES;   // blocks in a metre
        List<SiteFeature> all = new ArrayList<>();
        for (RiverRouter.CellRivers c : cells) {
            if (c == null) continue;
            for (RiverRouter.Reach r : c.reaches) {
                if (r.kind == RiverRouter.OXBOW || r.n < 2) continue;
                int last = r.n - 1;
                if (r.mouth) add(all, SiteKind.RIVER_MOUTH, r, last, s, m, 0.4f + 0.6f * big(r.halfWidth[last]));
                RiverRouter.Reach main = r.mouth ? null : joined(c, r);
                if (main != null) add(all, SiteKind.CONFLUENCE, r, last, s, m, 0.25f + 0.75f * big(r.halfWidth[last]));
                if (inLake(c, r.i[0], r.j[0])) add(all, SiteKind.LAKE_OUTLET, r, 0, s, m, 0.35f + 0.55f * big(r.halfWidth[0]));
                if (r.kind == 3) continue;   // (a brook draws nobody by its bank)
                for (int k = ROUND; k + ROUND < r.n; k += BANK) {
                    // people cross where the river is narrow and runs straight
                    double mean = 0;
                    for (int q = k - ROUND; q <= k + ROUND; q++) mean += r.halfWidth[q] / (2 * ROUND + 1);
                    float narrow = SiteClimate.smooth((float) (1 - r.halfWidth[k] / Math.max(0.5, mean)), 0f, 0.35f);
                    float straight = 1f - SiteClimate.smooth(Math.abs(r.curvature[k]) * r.halfWidth[k] * 2, 0.05f, 0.3f);
                    add(all, SiteKind.RIVER_BANK, r, k, s, m, 0.35f + 0.2f * narrow + 0.1f * straight);
                }
            }
        }
        all.removeIf(f -> Math.abs(f.x - x) > reach || Math.abs(f.z - z) > reach);
        return all;
    }

    private static void add(List<SiteFeature> all, SiteKind kind, RiverRouter.Reach r, int k, int s, double m, float worth) {
        all.add(new SiteFeature(kind, r.j[k] * s, r.i[k] * s, Math.max(0.5, r.halfWidth[k] * m), r.level[k], 0.5f + 2.5f * big(r.halfWidth[k]), worth));
    }

    /** 0 for a brook of 3 m, 1 for a river of 60 m and more. */
    private static float big(float halfWidth) {
        return SiteClimate.smooth((float) Math.log10(Math.max(0.1f, 2 * halfWidth)), 0.5f, 1.8f);
    }

    /** The river a reach ends in, or null. */
    private static RiverRouter.Reach joined(RiverRouter.CellRivers c, RiverRouter.Reach r) {
        float y = r.i[r.n - 1], x = r.j[r.n - 1];
        for (RiverRouter.Reach o : c.reaches) {
            if (o == r || o.kind == RiverRouter.OXBOW || y < o.minI || x < o.minJ || y > o.maxI || x > o.maxJ) continue;
            for (int k = 1; k < o.n - 1; k++) {
                float d = (float) Math.hypot(o.i[k] - y, o.j[k] - x);
                if (d <= 1.5f + o.halfWidth[k] / RES && o.halfWidth[k] >= 0.8f * r.halfWidth[r.n - 1]) return o;
            }
        }
        return null;
    }

    private static boolean inLake(RiverRouter.CellRivers c, float i, float j) {
        for (RiverRouter.Lake l : c.lakes)
            for (int a = -2; a <= 2; a += 2) for (int b = -2; b <= 2; b += 2) if (l.covers(i + a, j + b)) return true;
        return false;
    }
}
