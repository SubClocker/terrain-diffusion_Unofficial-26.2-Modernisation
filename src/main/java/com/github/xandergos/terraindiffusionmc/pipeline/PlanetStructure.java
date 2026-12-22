package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.lem.ContinentalErosion;

import java.util.stream.IntStream;

/**
 * The structure inside a planet's mountain belts that the plates' 30 km grid ({@link PlanetTectonics}) is too coarse to
 * carry, for the erosion run ({@link ContinentalErosion.Structure}):
 * <ul>
 *   <li><b>Thrust sheets.</b> A belt shortens on a stack of thrusts, not evenly: a critical wedge grows by adding
 *   slices at its front (Davis, Suppe and Dahlen 1983), whose spacing is a few times the thickness of the sheet
 *   they cut; thick-skinned sheets stand some tens of kilometres apart. The uplift goes in bands parallel to the
 *   front ({@link #SHEET_KM} apart on average), wandering, en echelon and ending along strike, strong in some
 *   belts (Zagros) and faint in others (the belt of the Alps is cut across by its rivers instead).</li>
 *   <li><b>Massifs and saddles</b> along strike: uplift varies by a quarter over 100-200 km (culminations and
 *   depressions of the belt's axis).</li>
 *   <li><b>Rocks.</b> Erodibility varies from province to province and from rock to rock (Stock and Montgomery 1999
 *   found orders of magnitude between rock types; here a factor of about 1.5 either way). In an old orogen the
 *   folded beds stand on edge in bands parallel to the suture, hard against soft by a factor of about 3 either
 *   way: once uplift ends the hard ones are what stays high (the Appalachians' and the Urals' parallel ridges).</li>
 *   <li><b>Edges.</b> The place where the thickening is read wanders by some 30 km, so no belt ends on the straight
 *   edge of a plate or of the grid.</li>
 * </ul>
 * A function of the position on the sphere (noises in the continents' frame), so it repeats east-west exactly.
 */
final class PlanetStructure implements ContinentalErosion.Structure {
    /** Spacing (km) of the thrust sheets of collision belts, and of the rock bands of old orogens. */
    static final double SHEET_KM = 38, BAND_KM = 30;
    /** Share of the uplift the sheets move about; the massifs. */
    static final double SHEET_AMP = 0.45, MASSIF_AMP = 0.25;

    private static final int GW = PlanetMap.GW, GH = PlanetMap.GH, G = PlanetMap.G, N = GW * GH, ZP = PlanetMap.ZP;
    /** FastNoiseLite's fBm to about unit variance. */
    private static final float SD = 3.2f;

    private final FastNoiseLite nStrike, nRock, nRough;
    private final double[] cosLon, sinLon;
    /** On the plates' grid: collision, active margin and old orogen weights; phases; sheet strength; massifs; rock; wander (m). */
    private final float[] wc, wa, old, dc, ds, dp, phase, fold, massif, rock, we, wn;

    private static FastNoiseLite noise(int seed, double km, int octaves) {
        return PlanetTectonics.noise(seed, (float) (PlanetMap.KM_PER_CELL / km), octaves);
    }

    private static double smooth(double e0, double e1, double x) {
        double t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    PlanetStructure(PlanetTectonics t, long seed, int shift) {
        int s = (int) (seed ^ (seed >>> 32));
        nStrike = noise(s ^ 0x6101, 120, 2);
        nRock = noise(s ^ 0x6102, 45, 2);
        nRough = noise(s ^ 0x6103, 60, 3);
        FastNoiseLite nPhase = noise(s ^ 0x6104, 420, 2), nFold = noise(s ^ 0x6105, 900, 2), nMassif = noise(s ^ 0x6106, 170, 3),
                nLitho = noise(s ^ 0x6107, 260, 3), nE = noise(s ^ 0x6108, 260, 3), nN = noise(s ^ 0x6109, 260, 3);
        cosLon = new double[PlanetMap.NC];
        sinLon = new double[PlanetMap.NC];
        for (int c = 0; c < PlanetMap.NC; c++) {
            cosLon[c] = Math.cos(2 * Math.PI * (c + shift) / PlanetMap.NC);
            sinLon[c] = Math.sin(2 * Math.PI * (c + shift) / PlanetMap.NC);
        }
        wc = t.col;
        wa = t.act;
        old = new float[N];
        dc = new float[N];
        ds = new float[N];
        dp = new float[N];
        phase = new float[N];
        fold = new float[N];
        massif = new float[N];
        rock = new float[N];
        we = new float[N];
        wn = new float[N];
        IntStream.range(0, GH).parallel().forEach(g -> {
            for (int k = g * GW; k < (g + 1) * GW; k++) {
                if (t.e0ref[k] <= -1500) continue;
                double o = t.ageOld[k] > 0 ? Math.min(1, t.thickOld[k] / 400) * Math.exp(-t.ageOld[k] / 600) : 0;
                double d = t.paleoD != null ? t.paleoD[k] : 1e9;
                old[k] = (float) Math.max(o, 0.8 * smooth(420, 300, d));
                dc[k] = clamp(t.colS[k]);
                ds[k] = clamp(t.dSub[k]);
                dp[k] = clamp(d);
                phase[k] = (float) (0.45 * SD * t.noiseAt(nPhase, k, 0));
                fold[k] = (float) smooth(-0.9, 1.2, SD * t.noiseAt(nFold, k, 0));
                massif[k] = (float) (SD * t.noiseAt(nMassif, k, 0));
                rock[k] = (float) (0.4 * SD * t.noiseAt(nLitho, k, 0));
                we[k] = (float) (28_000 * SD * t.noiseAt(nE, k, 0));
                wn[k] = (float) (28_000 * SD * t.noiseAt(nN, k, 0));
            }
        });
    }

    private static float clamp(double d) {
        return (float) Math.max(-3000, Math.min(3000, d));
    }

    @Override
    public void at(int row, int col, float[] out) {
        double r = row - ZP, lat = Math.PI / 2 * -r / ZP, cl = Math.cos(lat);
        float x = (float) (PlanetMap.RC * cl * cosLon[col]), y = (float) (PlanetMap.RC * cl * sinLon[col]), z = (float) (PlanetMap.RC * Math.sin(lat));
        double c = Math.max(0, Math.min(1, PlanetMap.bilinear(wc, col, r))), a = Math.max(0, Math.min(1, PlanetMap.bilinear(wa, col, r))) * (1 - c);
        double o = PlanetMap.bilinear(old, col, r), young = Math.min(1, c + a), ph = PlanetMap.bilinear(phase, col, r);
        double f = PlanetMap.bilinear(fold, col, r), sheets = 0, band = 0;
        if (young > 0.01 || o > 0.01) {
            float strike = SD * nStrike.GetNoise(x, y, z), off = 14 * strike;
            // the sheets and bands swell and die out along strike
            double seg = 0.35 + 0.65 * smooth(-0.8, 0.9, SD * nStrike.GetNoise(x + 911, y, z - 377));
            if (c > 0.01) sheets += c * Math.sin(2 * Math.PI * ((PlanetMap.bilinear(dc, col, r) + off) / SHEET_KM + ph));
            if (a > 0.01) sheets += a * Math.sin(2 * Math.PI * ((PlanetMap.bilinear(ds, col, r) + off) / (1.15 * SHEET_KM) + ph));
            if (o > 0.01) band = o * (1 - young) * Math.sin(2 * Math.PI * ((PlanetMap.bilinear(dp, col, r) + off) / BAND_KM + ph));
            sheets *= f * seg;
            band *= seg;
        }
        double m = PlanetMap.bilinear(massif, col, r) * Math.max(0.3, Math.min(1, young + o));
        out[0] = (float) Math.max(0.1, Math.min(2.2, 1 + SHEET_AMP * sheets + MASSIF_AMP * m));
        double k = PlanetMap.bilinear(rock, col, r) + 0.35 * SD * nRock.GetNoise(x, y, z);
        k = k * (1 - 0.5 * o * (1 - young)) + 1.1 * band - 0.35 * sheets;
        out[1] = (float) Math.exp(Math.max(-2, Math.min(2, k)));
        out[2] = PlanetMap.bilinear(we, col, r);
        out[3] = PlanetMap.bilinear(wn, col, r);
        out[4] = 20 * Math.abs(SD * nRough.GetNoise(x, y, z));
    }
}
