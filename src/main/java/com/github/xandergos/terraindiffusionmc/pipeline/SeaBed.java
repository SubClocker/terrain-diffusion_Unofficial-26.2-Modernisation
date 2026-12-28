package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;

/**
 * The sea's bed near the shore of a metre world. The terrain model has the sea far too shallow there: 0.05 m deep 15 m from the shore, 0.2 m at
 * 45, 1 m at 135, in the middle of fourteen coasts. With larger blocks nobody sees that; at a metre a block one would wade for hundreds of metres.
 *
 * <p>{@link #depth} deepens what is shallower than 5.7 m and leaves the rest as it is. Ground that lies deeper than other ground still
 * does afterwards, and as the new depth hangs on the old one alone, pieces of ground meet as before. The curve lays the middle one of those coasts on
 * the profile that waves give a sandy shore, 0.1 x^(2/3) metres at x metres from the shore (Dean; general knowledge, no source opened). Flat coasts stay
 * flatter than that, rocky ones steeper.
 */
final class SeaBed {
    private SeaBed() {
    }

    /** New depth (m) of a bed that lies {@code d} metres under the sea in the model. */
    static float depth(float d) {
        return d <= 0f ? d : Math.max(d, 2.6f * (float) Math.pow(d, 0.45));
    }

    /**
     * Deepens a tile and its ring of one block, (H + 2) x (W + 2) metres over the sea. The beds of rivers keep the depth the rivers have dug, and dips in
     * the land, lagoons, water sheltered by deltas and what a delta has laid down keep theirs.
     *
     * @param water    surface of rivers and lakes on the same grid, or null
     * @param dips     native pixels (window nH x nW from row ni0, column nj0) under the sea's level without a way to the sea, or null
     * @param lagoon   native pixels of quiet water behind bars and in deltas, or null
     * @param delta    how much of the ground a river has laid down, 0 to 1, H x W, or null
     */
    static void apply(float[] elev, short[] water, boolean[] dips, byte[] lagoon, float[] delta, int nH, int nW, int ni0, int nj0, int H, int W, int i1, int j1, int scale) {
        for (int r = 0; r < H + 2; r++) {
            for (int c = 0; c < W + 2; c++) {
                int k = r * (W + 2) + c;
                float g = elev[k];
                if (g >= 0f || water != null && water[k] != RiverCarver.NO_WATER) continue;
                float more = depth(-g) + g;
                if (more <= 0f) continue;
                if (dips != null || lagoon != null) more *= 1f - quiet(dips, lagoon, nH, nW, ExactPlaces.pixel(i1 - 1 + r, scale, ni0), ExactPlaces.pixel(j1 - 1 + c, scale, nj0));
                if (delta != null) more *= 1f - Math.max(0f, Math.min(1f, delta[Math.max(0, Math.min(H - 1, r - 1)) * W + Math.max(0, Math.min(W - 1, c - 1))]));
                elev[k] = g - more;
            }
        }
    }

    /** 1 in quiet water and up to half a pixel beside it, 0 from one and a half pixels on. */
    private static float quiet(boolean[] dips, byte[] lagoon, int nH, int nW, float u, float v) {
        int i = (int) Math.floor(u), j = (int) Math.floor(v);
        float fu = u - i, fv = v - j;
        return (1 - fu) * ((1 - fv) * near(dips, lagoon, nH, nW, i, j) + fv * near(dips, lagoon, nH, nW, i, j + 1))
                + fu * ((1 - fv) * near(dips, lagoon, nH, nW, i + 1, j) + fv * near(dips, lagoon, nH, nW, i + 1, j + 1));
    }

    private static float near(boolean[] dips, byte[] lagoon, int nH, int nW, int i, int j) {
        for (int a = Math.max(0, i - 1); a <= Math.min(nH - 1, i + 1); a++)
            for (int b = Math.max(0, j - 1); b <= Math.min(nW - 1, j + 1); b++)
                if (dips != null && dips[a * nW + b] || lagoon != null && lagoon[a * nW + b] != 0) return 1f;
        return 0f;
    }
}
