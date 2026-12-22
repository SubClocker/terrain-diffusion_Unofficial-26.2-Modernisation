package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;

/**
 * What founders of towns can know about a stretch of land before anybody has walked it: the relief and the rivers of
 * {@value #N} x {@value #N} coarse cells (7.68 km each) from the coarse step of the terrain model and the drainage
 * network on it ({@link HydroNetwork#survey}). The finished ground is not looked at here; it only decides later where
 * exactly in its cell a town stands ({@link SiteSearch}).
 *
 * <p>Every feature has a worth of 0 to 1 ({@link #site}). Several of them in one cell add up like independent reasons
 * to settle: {@code 1 - (1 - a)(1 - b)}. The worths are assumptions of the mod.
 */
final class SiteSurvey {
    /** Where the drainage comes from, replaceable for tools. */
    interface Source {
        /** The drainage ({@link HydroNetwork#survey}) of the n x n cells from row {@code ci0} and column {@code cj0}. */
        float[][] survey(int ci0, int cj0, int n) throws Exception;
    }

    static volatile Source source = LocalTerrainProvider::getHydroSurvey;

    /** Coarse cells of a region of the list each way, and of the rim read round what is asked about. */
    static final int N = 16;
    private static final int RIM = 3;

    /** What makes a coarse cell worth a town: the strongest reason, how much all of them weigh, and the river (m3/s). */
    record Site(SiteKind kind, float worth, float flow) {
    }

    private static final Site NOTHING = new Site(SiteKind.LAND, 0f, 0f);
    private final int ci0, cj0, W;
    private final float[][] d;

    private SiteSurvey(int ci0, int cj0, int w, float[][] d) {
        this.ci0 = ci0;
        this.cj0 = cj0;
        this.W = w;
        this.d = d;
    }

    /**
     * The survey of the N x N cells from row {@code ci0} and column {@code cj0} and of {@code more} cells round them.
     * Waits for the coarse step.
     */
    static SiteSurvey of(int ci0, int cj0, int more) throws Exception {
        int r = more + RIM, w = N + 2 * r;
        return new SiteSurvey(ci0 - r, cj0 - r, w, source.survey(ci0 - r, cj0 - r, w));
    }

    private int at(int ci, int cj) {
        return (ci - ci0) * W + cj - cj0;
    }

    private boolean is(int k, int flag) {
        return ((int) d[5][k] & flag) != 0;
    }

    /** Mean elevation (m) of a coarse cell of the region or its rim. */
    float elevation(int ci, int cj) {
        return d[0][at(ci, cj)];
    }

    /** Mean elevation (m) at a point given in coarse cells from the corner of cell (0, 0), bilinear between cell centres. */
    float elevation(double row, double col) {
        double fz = row - 0.5, fx = col - 0.5;
        int ci = (int) Math.floor(fz), cj = (int) Math.floor(fx), k = at(ci, cj);
        float tz = (float) (fz - ci), tx = (float) (fx - cj);
        float[] e = d[0];
        return (e[k] * (1 - tx) + e[k + 1] * tx) * (1 - tz) + (e[k + W] * (1 - tx) + e[k + W + 1] * tx) * tz;
    }

    /** Share of the sea in the 5 x 5 cells round a cell. */
    float sea(int ci, int cj) {
        int n = 0;
        for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++) if (d[0][at(ci + i, cj + j)] <= 0f) n++;
        return n / 25f;
    }

    /** 0..1 on a scale of tenfolds. */
    private static float log(float q, float from, float to) {
        return SiteClimate.smooth((float) Math.log10(Math.max(1e-3f, q)), (float) Math.log10(from), (float) Math.log10(to));
    }

    /** Fall (m per km) of the river from a cell to the one it drains to; large where it ends. */
    private float fall(int k, int ci, int cj) {
        int dir = (int) d[4][k];
        if (dir < 0) return 99f;
        int o = at(ci + HydroNetwork.DI[dir], cj + HydroNetwork.DJ[dir]);
        double km = 7.68 * (HydroNetwork.DI[dir] != 0 && HydroNetwork.DJ[dir] != 0 ? Math.sqrt(2) : 1);
        return (float) (Math.max(0, d[2][k] - Math.max(0f, d[2][o])) / km);
    }

    /** What a coarse cell of the region offers to a town. */
    Site site(int ci, int cj) {
        int k = at(ci, cj);
        if (is(k, HydroNetwork.SEA) || d[0][k] <= 0f) return NOTHING;
        float worth = 0f, best = 0f;
        SiteKind kind = SiteKind.LAND;
        float q = is(k, HydroNetwork.RIVER) ? d[3][k] : 0f;
        int dir = (int) d[4][k];
        boolean coast = false;
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) coast |= d[0][at(ci + i, cj + j)] <= 0f;
        float[] v = new float[SiteKind.values().length];
        if (q > 0f) {
            float second = 0f, first = 0f;
            boolean lake = false;
            int main = -1;
            for (int n = 0; n < 8; n++) {
                int ni = ci + HydroNetwork.DI[n], nj = cj + HydroNetwork.DJ[n], o = at(ni, nj), nd = (int) d[4][o];
                if (nd < 0 || ni + HydroNetwork.DI[nd] != ci || nj + HydroNetwork.DJ[nd] != cj) continue;
                lake |= is(o, HydroNetwork.LAKE) && !is(k, HydroNetwork.LAKE);
                if (!is(o, HydroNetwork.RIVER)) continue;
                if (d[3][o] > first) {
                    second = first;
                    first = d[3][o];
                    main = n;
                } else second = Math.max(second, d[3][o]);
            }
            float big = log(q, 3f, 1000f);
            v[SiteKind.RIVER_BANK.ordinal()] = 0.12f + 0.38f * big;
            if (second > 0f) v[SiteKind.CONFLUENCE.ordinal()] = 0.35f + 0.5f * log(second, 2f, 150f);
            if (lake) v[SiteKind.LAKE_OUTLET.ordinal()] = 0.35f + 0.25f * big;
            // boats need 15 m3/s and a fall below half a metre a km
            if (q >= 15f && fall(k, ci, cj) < 0.5f && main >= 0) {
                int mi = ci + HydroNetwork.DI[main], mj = cj + HydroNetwork.DJ[main], o = at(mi, mj);
                if (d[3][o] < 15f || fall(o, mi, mj) >= 0.5f) v[SiteKind.HEAD_OF_NAVIGATION.ordinal()] = 0.4f + 0.3f * big;
            }
            if (dir >= 0) {
                int o = at(ci + HydroNetwork.DI[dir], cj + HydroNetwork.DJ[dir]);
                if (is(o, HydroNetwork.SEA) || d[0][o] <= 0f) v[SiteKind.RIVER_MOUTH.ordinal()] = 0.45f + 0.5f * log(q, 3f, 500f);
            }
        }
        if (coast) {   // the more land lies round a shore, the deeper it lies in a bay
            v[SiteKind.HARBOUR.ordinal()] = 0.25f + 0.45f * (1f - SiteClimate.smooth(sea(ci, cj), 0.15f, 0.6f));
        }
        // the plain lies on one side, mountains rise on the other
        float rise = 0f;
        int plain = 0;
        for (int n = 0; n < 8; n++) {
            float up = d[0][at(ci + HydroNetwork.DI[n], cj + HydroNetwork.DJ[n])] - d[0][k];
            rise = Math.max(rise, up);
            if (up < 120f && up > -400f) plain++;
        }
        if (plain >= 3 && d[0][k] - d[1][k] < 200f)
            v[SiteKind.MOUNTAIN_FOOT.ordinal()] = 0.35f * SiteClimate.smooth(rise, 350f, 1200f);
        for (int n = 0; n < v.length; n++) {
            worth = 1f - (1f - worth) * (1f - v[n]);
            if (v[n] > best) {
                best = v[n];
                kind = SiteKind.values()[n];
            }
        }
        // no room for a town in a gorge or among peaks
        worth *= 1f - 0.7f * SiteClimate.smooth(d[0][k] - d[1][k], 200f, 700f);
        return worth <= 0f ? NOTHING : new Site(kind, worth, q);
    }
}
