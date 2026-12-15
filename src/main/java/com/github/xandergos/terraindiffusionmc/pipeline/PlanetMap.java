package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/**
 * The hint map of a planet world ({@link WorldPlanet}): land and climate laid out on the whole planet, periodic in
 * x (one period = {@link WorldPlanet#PERIOD_CELLS} coarse cells) and with true latitude along z, in place of
 * {@link SyntheticMapFactory}'s endless noise.
 *
 * <p><b>Geometry.</b> The map's rows are equally spaced in latitude ({@link WorldPlanet}: true north-south
 * distance), so a cell's ground is {@code cos(latitude)} of an equatorial cell's east-west. Everything here is
 * authored ON THE SPHERE and only read out on the flat map: noise is sampled at the point's place on a sphere of
 * radius {@link #RC} cells ({@link #sph}), continents and islands are ellipses in true distances round their centres
 * (great-circle distance and bearing, {@link Lobe#e}), the polar continent is a cap round the pole, and every
 * share of the planet (land share, land per latitude band, the elevation ranks) is AREA-WEIGHTED
 * ({@link #areaSample}). So the shapes are right on a globe and merely stretched east-west on the flat world
 * towards the poles, where a pole (a point) is a whole row.
 *
 * <p><b>Land.</b> A field of continents built in true distances. Earth: six
 * continents of Earth's sizes and latitude spans (a Eurasia, an Africa, two Americas, an Australia, a Greenland) and a
 * polar continent at one pole (per seed, the north or the south one), with lobes, bays, multi-scale domain warp for
 * peninsulas and coasts, and islands; Supercontinent: one Pangaea (Laurasia and Gondwana joined at the equator, a
 * Tethys gulf, an inland sea, bays) reaching the polar land, with micro-continents and island arcs. The field is
 * rank-mapped onto Earth's elevation distribution over the whole planet, so land covers {@link #LAND_SHARE} of the
 * planet's true area (of the flat world's blocks it is more: high latitudes are stretched). The seam (longitude
 * 180) is put in the widest ocean.
 *
 * <p><b>Climate.</b> Annual sea-level temperature from latitude (Earth's zonal means) bent by the general
 * circulation: the ITCZ follows the land, ocean currents warm or cool coasts by their place in the gyres (cold
 * eastern-boundary currents in the subtropics, a warm North-Atlantic-drift analogue on subpolar west coasts) and are
 * carried inland by the prevailing wind (trades, westerlies, polar easterlies), continental interiors are colder and
 * far more seasonal, and slow stationary waves bend the bands. Precipitation follows the ITCZ, the subtropical
 * highs and the westerlies. The model does not get the cold as it is (it turns cold hints into mountains): the
 * temperature hint is compressed towards 20 degC ({@link #K_T}) and the true climate is put back after the model
 * ({@link #correction}).
 */
public final class PlanetMap implements HintMap {
    static final int NC = WorldPlanet.PERIOD_CELLS;
    static final int ZP = WorldPlanet.POLE_CELLS;
    static final double KM_PER_CELL = 7.68;
    /** The planet's radius in cells (of true distance). */
    static final double RC = NC / (2 * Math.PI);
    /** Grid stride (cells) of the precomputed fields. */
    static final int G = 4;
    static final int GW = NC / G;
    static final int GR0 = -ZP - 3;
    static final int GH = (2 * ZP + 6) / G + 2;

    /** Share of the planet that is land (Earth 28.7 %). */
    static final float LAND_SHARE = 0.287f;
    /** Land share of the hint, so that the model's land comes out at {@link #LAND_SHARE}. */
    static float hintLandShare = 0.287f;
    /** Temperature hint compression below 20 degC (0 = all 20, 1 = the true temperature). */
    static float K_T = 0.2f;
    /** Temperature-SD hint compression (towards the SD the compressed temperature implies). */
    static float K_S = 0.35f;
    /**
     * The model's mean sea-level temperature for a hint t0 (median over sea and lowland cells of three real-model
     * planet strips, 2026-12-15): it follows its hint where the hint is uncompressed (t0 >= 18) and runs up to 2 K
     * colder than the hint for strongly compressed (cold) hints.
     */
    static final double[] RESP_T0 = {9.5, 10.5, 11.5, 12.5, 13.5, 14.5, 15.5, 16.5, 17.5, 18.5, 19.5, 20.5, 30.0};
    static final double[] RESP_T = {7.1, 8.4, 10.3, 11.1, 12.3, 13.5, 14.6, 15.8, 16.95, 18.4, 19.85, 20.9, 30.3};

    /** The model's sea-level temperature for hint t0 (linear past the fitted ends). */
    static double response(double t0) {
        if (t0 < RESP_T0[0]) return RESP_T[0] - 1.3 * (RESP_T0[0] - t0);
        int n = RESP_T0.length;
        if (t0 > RESP_T0[n - 1]) return RESP_T[n - 1] + (t0 - RESP_T0[n - 1]);
        return table(RESP_T0, RESP_T, t0);
    }

    private final long seed;
    private final boolean supercontinent;
    /** Whether the land pole is the north pole (else the south one, as on Earth). */
    final boolean landNorth;
    private final List<Lobe> lobes = new ArrayList<>();
    private final float poleDepth;
    /** Column shift that puts the seam in the widest ocean. */
    final int shift;

    private final FastNoiseLite warp1x, warp1y, warp2x, warp2y, warp3x, warp3y, warp4x, warp4y, detail, ridge,
            coastN, poleEdge, wave, meanderN, anomT, anomP, anomS;
    /**
     * Land bias per coarse row (index {@code row + ZP + 3}): a gentle, smooth-in-latitude correction so the land per
     * latitude band comes close to Earth's (see {@link #calibrateBands}); zero before calibration.
     */
    private final float[] rowBias = new float[2 * ZP + 7];

    /** Land field on the grid; its quantiles; the elevation table. */
    final float[] gridF;
    private final float[] fieldQuantiles;
    private final float[] elevTable;
    /** The field value where the hint crosses sea level. */
    final float seaF;
    /** Climate targets on the grid: sea-level temperature (degC), temperature SD (BIO4 x100), precipitation (mm), BIO15 (%). */
    final float[] gT, gS, gP, gV;
    /** Land (1) / sea (0) of the grid. */
    final byte[] gLand;
    private final float[] lapseConst;

    /**
     * An ellipse of land (or a carved gulf) on the sphere: centre at (col {@code cx}, row {@code cy}), half-axes
     * {@code a} and {@code b} in cells of true distance, the a-axis turned {@code angle} from east towards south.
     */
    private static final class Lobe {
        final double cx, cy, a, b, angle, weight;
        final boolean carve;
        /** Unit vectors: the centre, and the two axes in its tangent plane. */
        private final double[] c, ax1, ax2;
        private final double cosReach;

        Lobe(double cx, double cy, double a, double b, double angle, double weight, boolean carve) {
            this.cx = cx;
            this.cy = cy;
            this.a = a;
            this.b = b;
            this.angle = angle;
            this.weight = weight;
            this.carve = carve;
            double lam = 2 * Math.PI * cx / NC, phi = Math.toRadians(WorldPlanet.latitudeOfRow(cy));
            double cl = Math.cos(lam), sl = Math.sin(lam), cp = Math.cos(phi), sp = Math.sin(phi);
            c = new double[]{cp * cl, cp * sl, sp};
            double[] east = {-sl, cl, 0}, south = {sp * cl, sp * sl, -cp};
            double ca = Math.cos(angle), sa = Math.sin(angle);
            ax1 = new double[3];
            ax2 = new double[3];
            for (int k = 0; k < 3; k++) {
                ax1[k] = east[k] * ca + south[k] * sa;
                ax2[k] = -east[k] * sa + south[k] * ca;
            }
            cosReach = Math.cos(Math.min(Math.PI, Math.max(a, b) * 1.6 / RC));
        }

        /**
         * 1 at the centre, 0 on the ellipse, negative outside, at unit vector (ux, uy, uz): the point's great-circle
         * distance and bearing from the centre, laid out flat (azimuthal equidistant), in the ellipse's axes.
         * NaN beyond 1.6 of the larger half-axis when {@code cut}.
         */
        double e(double ux, double uy, double uz, boolean cut) {
            double cosd = ux * c[0] + uy * c[1] + uz * c[2];
            if (cut && cosd < cosReach) return Double.NaN;
            double x = ux * ax1[0] + uy * ax1[1] + uz * ax1[2], y = ux * ax2[0] + uy * ax2[1] + uz * ax2[2];
            double sind = Math.sqrt(x * x + y * y);
            double d = Math.atan2(sind, cosd);
            double k = sind > 1e-9 ? d / sind * RC : RC;
            double u = x * k / a, v = y * k / b;
            return 1 - Math.sqrt(u * u + v * v);
        }
    }

    /** Unit vector of the point (col, row) on the sphere. */
    private static double[] unit(double col, double row) {
        double lam = 2 * Math.PI * col / NC, phi = Math.toRadians(WorldPlanet.latitudeOfRow(row));
        double cp = Math.cos(phi);
        return new double[]{cp * Math.cos(lam), cp * Math.sin(lam), Math.sin(phi)};
    }

    /** Noise at a unit vector's place on the sphere (cells of true distance; no seam, no pole artefact). */
    private static float sph(FastNoiseLite n, double[] u) {
        return n.GetNoise((float) (RC * u[0]), (float) (RC * u[1]), (float) (RC * u[2]));
    }

    /** {@link #sph} of another, independent part of the same noise ({@code off} cells away in 3-D). */
    private static float sph(FastNoiseLite n, double[] u, double off) {
        return n.GetNoise((float) (RC * u[0] + off), (float) (RC * u[1] - 0.7 * off), (float) (RC * u[2] + 0.4 * off));
    }

    /** The column {@code dxTrue} cells of true distance east of column {@code cx}, on row {@code row}. */
    private static double colAt(double cx, double row, double dxTrue) {
        return cx + dxTrue / Math.max(0.15, WorldPlanet.areaWeight(WorldPlanet.latitudeOfRow(row)));
    }

    /** Area weight (cos latitude) of grid row g. */
    private static double gridWeight(int g) {
        int row = GR0 + g * G;
        return Math.abs(row) > ZP ? 0 : WorldPlanet.areaWeight(WorldPlanet.latitudeOfRow(row));
    }

    /**
     * An equal-area sample of a grid field: of each row, a share cos(latitude) of its cells, evenly spaced, so
     * that plain statistics of the sample (quantiles, shares) are those of the planet's true area.
     */
    static float[] areaSample(float[] grid) {
        int[] n = new int[GH];
        int total = 0;
        for (int g = 0; g < GH; g++) total += n[g] = (int) Math.round(GW * gridWeight(g));
        float[] out = new float[total];
        int k = 0;
        for (int g = 0; g < GH; g++)
            for (int i = 0; i < n[g]; i++) out[k++] = grid[g * GW + (int) ((long) i * GW / n[g])];
        return out;
    }

    public PlanetMap(long worldSeed, ContinentSize size) {
        this.seed = worldSeed;
        this.supercontinent = size == ContinentSize.SUPERCONTINENT;
        SplittableRandom rnd = new SplittableRandom(worldSeed ^ 0x51A7E7L);
        this.landNorth = rnd.nextBoolean();
        int s = (int) (worldSeed ^ (worldSeed >>> 32));
        warp1x = fbm(s ^ 0x1001, 1f / 520f, 3);
        warp1y = fbm(s ^ 0x1002, 1f / 520f, 3);
        warp2x = fbm(s ^ 0x1003, 1f / 130f, 3);
        warp2y = fbm(s ^ 0x1004, 1f / 130f, 3);
        warp3x = fbm(s ^ 0x1005, 1f / 32f, 3);
        warp3y = fbm(s ^ 0x1006, 1f / 32f, 3);
        warp4x = fbm(s ^ 0x100E, 1f / 9f, 3);
        warp4y = fbm(s ^ 0x100F, 1f / 9f, 3);
        coastN = fbm(s ^ 0x1010, 1f / 14f, 4);
        detail = fbm(s ^ 0x1007, 1f / 230f, 6);
        ridge = fbm(s ^ 0x1008, 1f / 90f, 4);
        ridge.SetFractalType(FastNoiseLite.FractalType.Ridged);
        poleEdge = fbm(s ^ 0x1009, 1f / 60f, 4);
        wave = fbm(s ^ 0x100A, 1f / 390f, 2);
        meanderN = fbm(s ^ 0x1011, 1f / 300f, 2);
        anomT = fbm(s ^ 0x100B, 1f / 57f, 3);
        anomP = fbm(s ^ 0x100C, 1f / 57f, 3);
        anomS = fbm(s ^ 0x100D, 1f / 57f, 3);
        poleDepth = buildContinents(rnd);

        // seam: the column with the least land within +-60 degrees (Earth); Pangaea is centred at longitude 0
        float[] raw = gridField(0);
        int sh = 0;
        if (!supercontinent) {
            double[] colLand = new double[GW];
            float thr = quantile(areaSample(raw), 1 - LAND_SHARE);
            for (int g = 0; g < GH; g++) {
                double lat = WorldPlanet.latitudeOfRow(GR0 + g * G);
                if (Math.abs(lat) > 60) continue;
                double w = gridWeight(g);
                for (int c = 0; c < GW; c++) if (raw[g * GW + c] > thr) colLand[c] += w;
            }
            int win = (int) Math.round(5.0 / 360 * GW);
            double best = Double.MAX_VALUE;
            for (int c = 0; c < GW; c++) {
                double sum = 0;
                for (int k = -win; k <= win; k++) sum += colLand[Math.floorMod(c + k, GW)];
                if (sum < best) { best = sum; sh = c; }
            }
            // the seam column is NC/2 (longitude 180): field(col) = raw(col + shift)
            sh = sh * G - NC / 2;
        }
        this.shift = Math.floorMod(sh, NC);
        this.gridF = shift == 0 ? raw : gridField(shift);
        // land per latitude band towards Earth's: firmly for Earth, as a loose guide for the supercontinent
        calibrateBands(supercontinent ? 0.5 : 0.85);

        float[] dq = SyntheticMapFactory.dataTables()[0];
        // percentile of sea level in the elevation table, then move it so the hint's land share is the target
        float p0 = seaPercentile(dq);
        float shiftQ = Math.max(0f, Math.min(0.95f, (1f - p0) - hintLandShare));
        this.elevTable = SyntheticMapFactory.shiftElevationQuantiles(SyntheticMapFactory.dataTables(), shiftQ)[0];
        float[] sample = areaSample(gridF);
        this.seaF = quantile(sample, 1 - hintLandShare);
        this.fieldQuantiles = SyntheticMapFactory.quantilesOfSorted(sample, 64, 1e-4f);
        this.gLand = new byte[GW * GH];
        for (int k = 0; k < gLand.length; k++) gLand[k] = (byte) (gridF[k] > seaF ? 1 : 0);
        this.lapseConst = SyntheticMapFactory.tempStdConstants();

        gT = new float[GW * GH];
        gS = new float[GW * GH];
        gP = new float[GW * GH];
        gV = new float[GW * GH];
        buildClimate();
    }

    /** Earth's land share per 10-degree band, 90S..90N (ETOPO, 20'). */
    private static final double[] EARTH_BANDS = {.95, .68, .10, .01, .03, .11, .23, .22, .23, .23, .26, .37, .42, .51,
            .57, .72, .30, .06};

    /** Earth's land share at a latitude (Earth sense: the land pole south), interpolated between band centres. */
    private static double earthLand(double latEarth) {
        double x = (latEarth + 85) / 10;
        int i = (int) Math.floor(x);
        if (i < 0) return EARTH_BANDS[0];
        if (i >= EARTH_BANDS.length - 1) return EARTH_BANDS[EARTH_BANDS.length - 1];
        double t = x - i;
        return EARTH_BANDS[i] * (1 - t) + EARTH_BANDS[i + 1] * t;
    }

    /**
     * Moves the land of each latitude band {@code strength} of the way towards Earth's share there (shares of true
     * area: the sea level is the area-weighted quantile; within a 2.5-degree band the rows weigh alike), by a per-row bias
     * of the land field that is smooth in latitude (a gentle correction on top of where the continents are placed, so
     * coasts keep following the continents' shapes). Two passes; the bias is applied to the grid in place.
     */
    private void calibrateBands(double strength) {
        final int nb = 72;   // 2.5-degree bands
        double[] lat = new double[GH];
        for (int g = 0; g < GH; g++) lat[g] = WorldPlanet.latitudeOfRow(Math.max(-ZP, Math.min(ZP, GR0 + g * G)));
        for (int pass = 0; pass < 2; pass++) {
            float sea = quantile(areaSample(gridF), 1 - hintLandShare);
            double[] bias = new double[nb];
            for (int b = 0; b < nb; b++) {
                double lo = -90 + b * 2.5, hi = lo + 2.5;
                int n = 0;
                for (int g = 0; g < GH; g++) if (lat[g] >= lo && lat[g] < hi) n += GW;
                if (n == 0) continue;
                float[] v = new float[n];
                int k = 0, landN = 0;
                for (int g = 0; g < GH; g++) {
                    if (lat[g] < lo || lat[g] >= hi) continue;
                    for (int c = 0; c < GW; c++) {
                        float f = gridF[g * GW + c];
                        v[k++] = f;
                        if (f > sea) landN++;
                    }
                }
                double frac = landN / (double) n;
                double mid = (lo + hi) / 2;
                double target = earthLand(landNorth ? -mid : mid);
                // round the land pole the ice cap is whole
                if ((landNorth ? mid : -mid) > 82) target = 1.0;
                // Pangaea: only a light pull at high latitude (a firm one would cut its polar coast along a parallel)
                double st = supercontinent && Math.abs(mid) > 58 && target < 1.0 ? strength * 0.4 : strength;
                double want = Math.max(0.005, Math.min(0.995, frac + st * (target - frac)));
                if (Math.abs(want - frac) < 0.01) continue;
                double shiftB = sea - quantile(v, 1 - want);
                // only ever towards the target (a band already all land or all sea is left alone)
                shiftB = want > frac ? Math.max(0, shiftB) : Math.min(0, shiftB);
                bias[b] = Math.max(-0.3, Math.min(0.3, shiftB));
            }
            // smooth over about 5 degrees
            double[] sm = new double[nb];
            for (int b = 0; b < nb; b++) {
                double sum = 0, wsum = 0;
                for (int k = -4; k <= 4; k++) {
                    int j = b + k;
                    if (j < 0 || j >= nb) continue;
                    double w = Math.exp(-0.5 * k * k / 4.0);
                    sum += w * bias[j];
                    wsum += w;
                }
                sm[b] = sum / wsum;
            }
            for (int i = 0; i < rowBias.length; i++) {
                double row = Math.max(-ZP, Math.min(ZP, i - ZP - 3));
                double x = (WorldPlanet.latitudeOfRow(row) + 90) / 2.5 - 0.5;
                int b0 = (int) Math.floor(x);
                double t = x - b0;
                double v = sm[Math.max(0, Math.min(nb - 1, b0))] * (1 - t) + sm[Math.max(0, Math.min(nb - 1, b0 + 1))] * t;
                rowBias[i] += (float) v;
            }
            for (int g = 0; g < GH; g++) {
                double row = Math.max(-ZP, Math.min(ZP, GR0 + g * G));
                float d = biasDelta(row, sm, nb);
                for (int c = 0; c < GW; c++) gridF[g * GW + c] += d;
            }
        }
    }

    private static float biasDelta(double row, double[] sm, int nb) {
        double x = (WorldPlanet.latitudeOfRow(row) + 90) / 2.5 - 0.5;
        int b0 = (int) Math.floor(x);
        double t = x - b0;
        return (float) (sm[Math.max(0, Math.min(nb - 1, b0))] * (1 - t) + sm[Math.max(0, Math.min(nb - 1, b0 + 1))] * t);
    }

    private float rowBiasAt(double row) {
        double x = Math.max(-ZP, Math.min(ZP, row)) + ZP + 3;
        int i = (int) Math.floor(x);
        double t = x - i;
        i = Math.max(0, Math.min(rowBias.length - 2, i));
        return (float) (rowBias[i] * (1 - t) + rowBias[i + 1] * t);
    }

    private static FastNoiseLite fbm(int seed, float frequency, int octaves) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(frequency);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(octaves);
        n.SetFractalLacunarity(2.0f);
        n.SetFractalGain(0.5f);
        return n;
    }

    /**
     * Noise round the planet by longitude only (col, period NC), on the circle of radius {@code radius} x RC,
     * {@code ring} cells along the axis.
     */
    private static float ringNoise(FastNoiseLite n, double col, double radius, double ring) {
        double th = 2 * Math.PI * col / NC;
        return n.GetNoise((float) (radius * RC * Math.cos(th)), (float) (radius * RC * Math.sin(th)), (float) ring);
    }

    static double rowOf(double latDeg) {
        return WorldPlanet.rowOfLatitude(latDeg);
    }

    /**
     * Cells of true distance from a pole as the area of the cap inside that circle, in cells of an equal-area
     * (Lambert) map from the pole line: {@code RC (1 - cos(colatitude))}. The polar continent's extent is kept in
     * this measure, so that its edge varies by equal steps of area.
     */
    static double capDepth(double cosColat) {
        return RC * (1 - cosColat);
    }

    // =========================================================================
    // Continents
    // =========================================================================

    private double lat(double latEarth) {
        // templates are written for a southern land pole (as on Earth)
        return landNorth ? -latEarth : latEarth;
    }

    /** Adds a continent spanning latitudes s..n (Earth sense), of area (M km^2), centred at longitude lon. */
    private void continent(SplittableRandom r, double latS, double latN, double areaM, double lon, int nLobes,
                           int bays, double tilt) {
        double y1 = rowOf(lat(latN)), y2 = rowOf(lat(latS));
        double cy = (y1 + y2) / 2, ry = Math.abs(y2 - y1) / 2 * 0.82;
        double cells = areaM * 1e6 / (KM_PER_CELL * KM_PER_CELL);
        double rx = cells / (Math.PI * ry) * 0.92;
        double cx = lon / 360.0 * NC;
        // a core smaller than the whole, and lobes reaching out of it (peninsulas, subcontinents): no plain ellipse
        // (rx, ry and every offset are cells of true distance: columns are found with colAt)
        lobes.add(new Lobe(cx, cy, rx * 0.74, ry * 0.8, tilt, 1, false));
        for (int k = 1; k < nLobes; k++) {
            double ox = (r.nextDouble() * 2 - 1) * 0.85 * rx, oy = (r.nextDouble() * 2 - 1) * 0.8 * ry;
            double f = 0.26 + 0.3 * r.nextDouble();
            double asp = 0.5 + r.nextDouble() * 1.6;
            double m = Math.sqrt(rx * ry) * f;
            lobes.add(new Lobe(colAt(cx, cy + oy, ox), cy + oy, m * Math.sqrt(asp), m / Math.sqrt(asp),
                    (r.nextDouble() - 0.5) * Math.PI, 1, false));
        }
        for (int k = 0; k < bays; k++) {
            double ang = r.nextDouble() * 2 * Math.PI;
            double rad = 0.75 + 0.35 * r.nextDouble();
            double m = Math.sqrt(rx * ry) * (0.10 + 0.12 * r.nextDouble());
            double asp = 0.5 + r.nextDouble() * 1.5;
            double by = cy + Math.sin(ang) * rad * ry;
            lobes.add(new Lobe(colAt(cx, by, Math.cos(ang) * rad * rx), by, m * Math.sqrt(asp),
                    m / Math.sqrt(asp), r.nextDouble() * Math.PI, 1, true));
        }
    }

    /**
     * Gulfs cut into a continent's outer coasts: four on the side away from the Tethys and three on the polar side ({@code poleSide}
     * -1 north, +1 south, in rows), so no coast runs straight for long.
     */
    private void outerBays(SplittableRandom r, Lobe core, double mirror, int poleSide) {
        double rx = core.a / 0.74, ry = core.b / 0.8;
        List<Lobe> bays = new ArrayList<>();
        for (int k = 0; k < 7; k++) {
            double ang = k < 4 ? (mirror > 0 ? Math.PI : 0) + (k - 1.5) * 0.5 + (r.nextDouble() - 0.5) * 0.3
                    : poleSide * Math.PI / 2 + (k - 5) * 0.55 + (r.nextDouble() - 0.5) * 0.3;
            double m = Math.sqrt(rx * ry) * (0.16 + 0.14 * r.nextDouble());
            double asp = 0.5 + r.nextDouble() * 1.5, rot = r.nextDouble() * Math.PI, depth = 0.25 + 0.3 * r.nextDouble();
            // walk out from the core's centre to where the (unwarped) land ends, and set the gulf on that coast
            double ux = Math.cos(ang) * rx, uy = Math.sin(ang) * ry, s = 0.3;
            while (s < 3 && lobeLand(colAt(core.cx, core.cy + uy * s, ux * s), core.cy + uy * s) > 0) s += 0.01;
            double back = depth * m / Math.hypot(ux, uy);   // the gulf's middle a little inland
            double by = core.cy + uy * (s - back);
            bays.add(new Lobe(colAt(core.cx, by, ux * (s - back)), by, m * Math.sqrt(asp), m / Math.sqrt(asp),
                    rot, 1, true));
        }
        lobes.addAll(bays);
    }

    /** The lobes' land value at (col, row) in lobe space, without warps or detail (positive: land). */
    private double lobeLand(double x, double y) {
        double c = Double.NEGATIVE_INFINITY, carve = Double.NEGATIVE_INFINITY;
        double[] p = unit(x, y);
        for (Lobe l : lobes) {
            double e = l.e(p[0], p[1], p[2], false);
            if (l.carve) carve = Math.max(carve, e);
            else c = Math.max(c, e);
        }
        return carve > 0 ? Math.min(c, -carve) : c;
    }

    /** An island area (M km^2) from a power law (Earth's islands: exponent about 0.9), at least min, at most max. */
    private static double pareto(SplittableRandom r, double min, double alpha, double max) {
        return Math.min(max, min / Math.pow(1 - r.nextDouble() * 0.9999, 1 / alpha));
    }

    /**
     * {@code n} islands of power-law sizes: a share {@code nearShare} of them just off the margin of a continent placed
     * so far (in arcs and clusters), the rest in open water within +-{@code spread} degrees of longitude
     * {@code lon0}.
     */
    private void islands(SplittableRandom r, int n, double lon0, double spread, double nearShare) {
        List<Lobe> mains = new ArrayList<>();
        for (Lobe l : lobes) if (!l.carve && Math.max(l.a, l.b) > 60) mains.add(l);
        for (int k = 0; k < n; k++) {
            double area = pareto(r, 0.003, 0.9, 1.5);
            double col, row;
            if (!mains.isEmpty() && r.nextDouble() < nearShare) {
                Lobe l = mains.get(r.nextInt(mains.size()));
                double ang = r.nextDouble() * 2 * Math.PI, rad = 1.02 + 0.25 * r.nextDouble();
                double u = Math.cos(ang) * rad * l.a, v = Math.sin(ang) * rad * l.b;
                double ca = Math.cos(l.angle), sa = Math.sin(l.angle);
                row = l.cy + u * sa + v * ca;
                col = colAt(l.cx, row, u * ca - v * sa);
                // a short arc of smaller islands along the same margin
                int arc = r.nextDouble() < 0.35 ? 2 + r.nextInt(4) : 0;
                for (int q = 1; q <= arc; q++) {
                    double a2 = ang + q * (0.03 + 0.03 * r.nextDouble());
                    double u2 = Math.cos(a2) * rad * l.a, v2 = Math.sin(a2) * rad * l.b;
                    double row2 = l.cy + u2 * sa + v2 * ca;
                    island(r, colAt(l.cx, row2, u2 * ca - v2 * sa), row2, area * (0.2 + 0.5 * r.nextDouble()));
                }
            } else {
                col = (lon0 + jit(r, 0, spread)) / 360 * NC;
                row = rowOf(lat(jit(r, 0, 62)));
            }
            if (Math.abs(WorldPlanet.latitudeOfRow(row)) > 77.5) continue;
            island(r, col, row, area);
        }
    }

    private void island(SplittableRandom r, double col, double row, double areaM) {
        double cells = areaM * 1e6 / (KM_PER_CELL * KM_PER_CELL);
        double m = Math.sqrt(cells / Math.PI);
        double asp = 0.4 + r.nextDouble() * 2.6;
        lobes.add(new Lobe(col, row, m * Math.sqrt(asp), m / Math.sqrt(asp), r.nextDouble() * Math.PI, 1, false));
    }

    private static double jit(SplittableRandom r, double v, double amp) {
        return v + (r.nextDouble() * 2 - 1) * amp;
    }

    /** @return the polar continent's mean extent as {@link #capDepth} (30 = to 74.5 degrees, 44 = to 71.2) */
    private float buildContinents(SplittableRandom r) {
        double l0 = r.nextDouble() * 360;
        double mirror = r.nextBoolean() ? 1 : -1;   // the arrangement east-west mirrored
        if (supercontinent) {
            // Pangaea at longitude 0: Laurasia and Gondwana joined at the equator
            // (Laurasia north-east, Gondwana south-west, so the whole leans like a C opening east round the Tethys)
            int i0 = lobes.size();
            continent(r, jit(r, 6, 3), jit(r, 69, 4), jit(r, 58, 6), jit(r, 22, 5) * mirror, 10, 7, jit(r, 0.25, 0.15) * mirror);
            int i1 = lobes.size();
            continent(r, jit(r, -78, 2), jit(r, 10, 3), jit(r, 55, 6), jit(r, -20, 5) * mirror, 10, 7, jit(r, 0.25, 0.15) * mirror);
            // more embayments on the long outer coasts (east, and the polar side), from their own random stream
            SplittableRandom rb = r.split();
            outerBays(rb, lobes.get(i0), mirror, -1);
            outerBays(rb, lobes.get(i1), mirror, +1);
            // Tethys: a wide gulf cut into the east side at the equator, and an inland sea in Laurasia
            double tethysLat = lat(jit(r, 12, 4));
            lobes.add(new Lobe(jit(r, 40, 6) * mirror / 360 * NC, rowOf(tethysLat), 0.075 * NC, 0.11 * RC,
                    jit(r, 0, 0.25), 1, true));
            double seaLat = lat(jit(r, 45, 6));
            double seaR = Math.sqrt(1.6e6 / (KM_PER_CELL * KM_PER_CELL) / Math.PI);
            lobes.add(new Lobe(jit(r, 5, 8) / 360 * NC, rowOf(seaLat), seaR * 1.4, seaR / 1.4, r.nextDouble() * Math.PI,
                    1, true));
            // micro-continents and island arcs round the margins (Panthalassa)
            islands(r, 45, 0, 100, 0.6);
            return 30f;
        }
        // Earth: six continents with Earth's sizes and latitude spans
        double eur = l0, afr = eur - mirror * jit(r, 62, 10), nam = eur + mirror * jit(r, 180, 25);
        double sam = nam + mirror * jit(r, 38, 8), aus = eur + mirror * jit(r, 58, 12), grn = nam + mirror * jit(r, 50, 8);
        boolean splitEurasia = r.nextDouble() < 0.3;
        if (splitEurasia) {
            continent(r, jit(r, 8, 4), jit(r, 74, 3), jit(r, 40, 5), eur + mirror * 18, 5, 2, jit(r, 0, 0.2));
            continent(r, jit(r, 36, 4), jit(r, 70, 3), jit(r, 11, 2), eur - mirror * 48, 3, 2, jit(r, 0, 0.3));
        } else {
            continent(r, jit(r, 8, 4), jit(r, 76, 3), jit(r, 52, 6), eur, 6, 3, jit(r, 0, 0.2));
        }
        continent(r, jit(r, -35, 3), jit(r, 36, 3), jit(r, 30, 4), afr, 4, 2, jit(r, 0, 0.25));
        continent(r, jit(r, 9, 4), jit(r, 73, 3), jit(r, 23, 4), nam, 5, 3, jit(r, 0, 0.3));
        continent(r, jit(r, -55, 3), jit(r, 11, 3), jit(r, 17.5, 3), sam, 3, 1, jit(r, 0, 0.3));
        continent(r, jit(r, -39, 3), jit(r, -11, 3), jit(r, 8, 1.5), aus, 2, 1, jit(r, 0, 0.4));
        continent(r, jit(r, 60, 2), jit(r, 82, 2), jit(r, 2.2, 0.5), grn, 1, 0, jit(r, 0, 0.4));
        // islands and archipelagos: a tropical archipelago between Eurasia and Australia, most of the rest near the
        // continents' margins
        int before = lobes.size();
        for (int k = 0; k < 22; k++) {
            double area = pareto(r, 0.004, 0.9, 0.8);
            island(r, ((eur + aus) / 2 + jit(r, 0, 25)) / 360 * NC, rowOf(lat(jit(r, 0, 12))), area);
        }
        islands(r, 70, 0, 180, 0.75);
        arctic(nam, grn, eur);
        return 44f;
    }

    /**
     * Earth: the Arctic's land beyond the continents' polar coasts (Earth sense north, the ocean pole's side): an
     * archipelago between the northern continents and Greenland, larger islands off Eurasia's polar coast, a few
     * scattered ones. From its own random stream, so nothing else moves.
     */
    private void arctic(double nam, double grn, double eur) {
        SplittableRandom ra = new SplittableRandom(seed ^ 0xA2C71CL);
        double arch = (nam + grn) / 2;
        for (int k = 0; k < 16; k++) island(ra, (arch + jit(ra, 0, 30)) / 360 * NC, rowOf(lat(jit(ra, 72.5, 4))),
                pareto(ra, 0.03, 0.9, 0.5));
        for (int k = 0; k < 9; k++) island(ra, (eur + jit(ra, 0, 70)) / 360 * NC, rowOf(lat(jit(ra, 74, 3.5))),
                pareto(ra, 0.03, 0.9, 0.35));
        for (int k = 0; k < 6; k++) island(ra, ra.nextDouble() * NC, rowOf(lat(jit(ra, 72, 4))),
                pareto(ra, 0.02, 0.9, 0.15));
    }

    /** Adds amp x the 3-D vector noise (a, b, a elsewhere) at u to q. */
    private static void push(double[] q, FastNoiseLite a, FastNoiseLite b, double[] u, double amp) {
        q[0] += amp * sph(a, u);
        q[1] += amp * sph(b, u);
        q[2] += amp * sph(a, u, 3571);
    }

    private static void normalize(double[] q) {
        double n = Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2]);
        q[0] /= n;
        q[1] /= n;
        q[2] /= n;
    }

    /** The land field at canonical (col, row): about 1 deep inland, 0 on the coast, negative at sea. */
    float field(double col, double row) {
        col += shift;
        double[] p = unit(col, row);
        // domain warp on the sphere: the point is moved by a 3-D vector noise at four scales (cells of true
        // distance) and put back on the sphere, so coasts are bent alike in every direction and at every latitude
        double[] q = {RC * p[0], RC * p[1], RC * p[2]};
        double[] qs = q.clone();
        push(q, warp1x, warp1y, p, 150);
        push(q, warp2x, warp2y, p, 34);
        push(q, warp3x, warp3y, p, 11);
        push(q, warp4x, warp4y, p, 4);
        normalize(q);
        double c = Double.NEGATIVE_INFINITY, carve = Double.NEGATIVE_INFINITY;
        for (Lobe l : lobes) {
            double e = l.e(q[0], q[1], q[2], true);
            if (e != e) continue;
            e *= Math.sqrt(Math.min(l.a, l.b) / 200.0);
            if (l.carve) carve = Math.max(carve, e);
            else c = Math.max(c, e);
        }
        // the polar continent: a cap round the land pole with a ragged edge
        // (from the point moved by the small warps only: the big ones would move the polar coast off the pole);
        // its extent is measured as cap area (capDepth), its edge varies with longitude
        push(qs, warp3x, warp3y, p, 20);
        push(qs, warp4x, warp4y, p, 8);
        normalize(qs);
        double depthFromPole = capDepth(landNorth ? qs[2] : -qs[2]);
        double edge = poleDepth * (1 + 0.42 * poleEdgeNoise(col));
        double pol = (edge - depthFromPole) / 22.0;
        if (carve > Double.NEGATIVE_INFINITY) c = Math.min(c, -carve);
        double shaped = c == Double.NEGATIVE_INFINITY ? -1.0
                : c > 0 ? 0.35 * Math.tanh(c / 0.35) : Math.tanh(c);
        double d = 0.26 * sph(detail, p) + 0.10 * (sph(ridge, p) - 0.3);
        // the polar continent: one ice-covered mass round the pole (the detail only roughens its coast)
        double polShaped = pol > 0 ? 0.35 * Math.tanh(pol / 0.35) : Math.tanh(pol);
        double f = Math.max(shaped + d, polShaped + 0.35 * d);
        // coast detail (bays, capes, skerries) where the field is near sea level
        double near = Math.exp(-Math.abs(f) / 0.15);
        f += 0.16 * near * sph(coastN, p);
        f += rowBiasAt(row);
        // the ocean pole's flat polar sea (WorldPipeline.polarCap, 21 coarse cells of true distance: 160 km) must
        // not cut land along a parallel: land fades into the sea before the cap begins
        // (at a ragged distance, so the last coast does not follow a parallel either)
        double fromOceanPole = landNorth ? ZP - row : ZP + row;
        if (fromOceanPole < (supercontinent ? OCEAN_POLE_SEA + 40 : ARCTIC_SEA + 65)) {
            // (Earth: an Arctic ocean round the pole, its last land between about 81 and 85 degrees, as Earth's 83.6;
            // the supercontinent may reach nearly to the cap)
            double d0 = supercontinent ? Math.max(OCEAN_POLE_SEA + 4, OCEAN_POLE_SEA + 13 + 14 * sph(poleEdge, p, 977))
                    : Math.max(OCEAN_POLE_SEA + 2, ARCTIC_SEA + 30 * sph(poleEdge, p, 977));
            double t = supercontinent ? smooth(d0 + 6, d0 - 3, fromOceanPole) : smooth(d0 + 30, d0 - 10, fromOceanPole);
            t = Math.max(t, smooth(OCEAN_POLE_SEA + 3, OCEAN_POLE_SEA, fromOceanPole));
            f = (1 - t) * f + t * -0.6;
        }
        return (float) f;
    }

    /**
     * The raggedness of the polar continent's coast at a longitude: noise along the circle of its mean coast on the
     * sphere (true distances along the coast, so the coast's capes and bays are as wide as they are deep).
     */
    private float poleEdgeNoise(double col) {
        double cosT = 1 - poleDepth / RC, sinT = Math.sqrt(1 - cosT * cosT);
        return ringNoise(poleEdge, col, sinT, landNorth ? -RC * cosT : RC * cosT);
    }

    /** Coarse cells (true distance, 177 km) from the ocean pole with no land (the cap is 21). */
    static final double OCEAN_POLE_SEA = 23;
    /** Earth preset: mean reach (cells of true distance: 6.6 degrees, 730 km) of the open polar ocean round the ocean pole. */
    static final double ARCTIC_SEA = 95;

    /** The field at any (col, row), folding positions past a pole to the far side of it. */
    float fieldAny(double col, double row) {
        double[] cr = canon(col, row);
        return field(cr[0], cr[1]);
    }

    /** Canonical (col, row): rows past a pole fold back, half way round the planet. */
    static double[] canon(double col, double row) {
        double m = Math.floorMod((long) Math.floor(row + ZP), 4L * ZP) + (row + ZP - Math.floor(row + ZP));
        boolean mirrored = m > 2 * ZP;
        double r = mirrored ? 4 * ZP - m - ZP : m - ZP;
        double c = mirrored ? col + NC / 2.0 : col;
        return new double[]{c, r};
    }

    private float[] gridField(int sh) {
        float[] out = new float[GW * GH];
        int old = 0;
        IntStream.range(0, GH).parallel().forEach(g -> {
            double row = Math.max(-ZP, Math.min(ZP, GR0 + g * G));
            for (int c = 0; c < GW; c++) out[g * GW + c] = fieldRaw(c * G + sh, row);
        });
        return out;
    }

    /** {@link #field} before the seam shift is known (shift taken as the given value). */
    private float fieldRaw(double col, double row) {
        return field(col - shift, row);
    }

    private static float quantile(float[] v, double p) {
        float[] s = v.clone();
        Arrays.sort(s);
        int k = (int) Math.max(0, Math.min(s.length - 1, Math.round(p * (s.length - 1))));
        return s[k];
    }

    private static float seaPercentile(float[] dq) {
        int n = dq.length;
        for (int i = 1; i < n; i++) {
            if (dq[i - 1] <= 0 && dq[i] > 0) {
                float t = -dq[i - 1] / (dq[i] - dq[i - 1]);
                return (1e-4f + (i - 1 + t) * (1f - 2e-4f) / (n - 1));
            }
        }
        return 0.6f;
    }

    // =========================================================================
    // Climate
    // =========================================================================

    private static final double[] ZLAT = {0, 10, 20, 30, 40, 50, 60, 70, 80, 90};
    private static final double[] ZT = {26.5, 26.5, 25, 20.5, 14, 6, -1, -10, -18, -22};
    private static final double[] ZT_LANDPOLE = {26.5, 26.5, 25, 20.5, 14, 6, -1, -13, -24, -30};
    private static final double[] PLAT = {0, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60, 70, 80, 90};
    private static final double[] PZ = {2300, 2050, 1450, 880, 520, 380, 480, 700, 880, 1000, 1050, 960, 760, 420, 230, 160};

    private static double table(double[] xs, double[] ys, double x) {
        if (x <= xs[0]) return ys[0];
        for (int i = 1; i < xs.length; i++) {
            if (x <= xs[i]) {
                double t = (x - xs[i - 1]) / (xs[i] - xs[i - 1]);
                return ys[i - 1] + t * (ys[i] - ys[i - 1]);
            }
        }
        return ys[ys.length - 1];
    }

    private static double smooth(double e0, double e1, double x) {
        double t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    /** Signed latitude of the land-pole hemisphere sense: positive towards the land pole. */
    private double towardLand(double lat) {
        return landNorth ? lat : -lat;
    }

    /** Westerly weight of the prevailing wind at a latitude (1 westerlies, 0 easterlies). */
    private static double westerly(double absLat) {
        return smooth(25, 35, absLat) * (1 - smooth(57, 67, absLat));
    }

    private void buildClimate() {
        double km = G * KM_PER_CELL;
        double[] lat = new double[GH];
        for (int g = 0; g < GH; g++) lat[g] = WorldPlanet.latitudeOfRow(Math.max(-ZP, Math.min(ZP, GR0 + g * G)));
        // true km east-west per grid step of each row (not below 5 %: a pole's row is a point)
        double[] kmE = new double[GH];
        for (int g = 0; g < GH; g++) kmE[g] = km * Math.max(0.05, WorldPlanet.areaWeight(lat[g]));
        // ITCZ (annual mean) per column: north of the equator where the land is, as on Earth (5 N)
        double[] itcz = new double[GW];
        double[] landN = new double[GW], landS = new double[GW];
        for (int g = 0; g < GH; g++) {
            if (Math.abs(lat[g]) > 30) continue;
            for (int c = 0; c < GW; c++) {
                if (gLand[g * GW + c] == 0) continue;
                if (lat[g] > 0) landN[c]++;
                else landS[c]++;
            }
        }
        int win = GW / 24;
        for (int c = 0; c < GW; c++) {
            double n = 0, s = 0;
            for (int k = -win; k <= win; k++) {
                n += landN[Math.floorMod(c + k, GW)];
                s += landS[Math.floorMod(c + k, GW)];
            }
            double tot = n + s;
            double bias = tot > 0 ? (n - s) / (tot + 40.0 * (2 * win + 1) / 10.0) : 0;
            itcz[c] = Math.max(-6, Math.min(14, 4.0 * (landNorth ? 0.6 : 1.0) + 9 * bias));
        }

        // ocean basins: distance to land east and west along each row
        float[] dE = new float[GW * GH], dW = new float[GW * GH];
        for (int g = 0; g < GH; g++) {
            int base = g * GW;
            float d = 1e9f;
            for (int it = 0; it < 2; it++)
                for (int c = GW - 1; c >= 0; c--) {
                    d = gLand[base + c] == 1 ? 0 : d + 1;
                    dE[base + c] = d;
                }
            d = 1e9f;
            for (int it = 0; it < 2; it++)
                for (int c = 0; c < GW; c++) {
                    d = gLand[base + c] == 1 ? 0 : d + 1;
                    dW[base + c] = d;
                }
        }
        // land: distance to the sea eastwards (east coasts get the summer monsoon in the subtropics)
        float[] seaE = new float[GW * GH];
        for (int g = 0; g < GH; g++) {
            int base = g * GW;
            float d = 1e9f;
            for (int it = 0; it < 2; it++)
                for (int c = GW - 1; c >= 0; c--) {
                    d = gLand[base + c] == 0 ? 0 : d + 1;
                    seaE[base + c] = d;
                }
        }
        // ocean current anomaly at sea, by place in the gyre
        float[] oceanA = new float[GW * GH];
        for (int g = 0; g < GH; g++) {
            double a = Math.abs(lat[g]);
            double sub = smooth(10, 18, a) * (1 - smooth(36, 44, a));
            double subpol = smooth(42, 52, a) * (1 - smooth(70, 78, a));
            for (int c = 0; c < GW; c++) {
                int k = g * GW + c;
                if (gLand[k] == 1) continue;
                double de = dE[k] * kmE[g], dw = dW[k] * kmE[g];
                // near a continent's west coast (land close eastwards): the eastern side of the basin; blended
                // smoothly by the two distances so no basin splits into straight-edged halves
                double we = de > 5e8 && dw > 5e8 ? 0.5 : dw / (de + dw + 1e-6);
                we = smooth(0.25, 0.75, we);
                double prox = Math.exp(-Math.min(de, dw) / 1500.0);
                double v = we * (-6.5 * sub + 10.0 * subpol) + (1 - we) * (4.0 * sub - 4.0 * subpol);
                oceanA[k] = (float) (v * prox);
            }
        }
        // the distances run along rows: smooth across them so the currents have no row-by-row blocks
        blur(oceanA, 2, 4);
        for (int k = 0; k < oceanA.length; k++) if (gLand[k] == 1) oceanA[k] = 0;
        // first temperature without continentality, to find the sea ice
        float[] t0 = new float[GW * GH];
        for (int g = 0; g < GH; g++) {
            double z = table(ZLAT, towardLand(lat[g]) > 0 ? ZT_LANDPOLE : ZT, Math.abs(lat[g]));
            for (int c = 0; c < GW; c++) t0[g * GW + c] = (float) (z + oceanA[g * GW + c]);
        }
        // continentality: land (and sea ice) upwind, fetch-weighted; and ocean anomalies carried inland
        float[] cont = new float[GW * GH], adv = new float[GW * GH];
        for (int g = 0; g < GH; g++) {
            double a = Math.abs(lat[g]);
            double wW = westerly(a);
            double lam = a < 30 ? 800 : a < 60 ? 1500 : 700;
            double decay = Math.exp(-kmE[g] / lam), advDecay = Math.exp(-kmE[g] / 1100.0);
            int base = g * GW;
            float[] fromW = new float[GW], fromE = new float[GW], aW = new float[GW], aE = new float[GW];
            double cv = 0, av = 0;
            for (int it = 0; it < 3; it++)
                for (int c = 0; c < GW; c++) {   // air moving east (westerly)
                    double m = gLand[base + c] == 1 ? 1 : t0[base + c] < -2 ? 0.7 : 0;
                    cv = decay * cv + (1 - decay) * m;
                    av = gLand[base + c] == 1 ? av * advDecay : oceanA[base + c];
                    fromW[c] = (float) cv;
                    aW[c] = (float) av;
                }
            cv = 0;
            av = 0;
            for (int it = 0; it < 3; it++)
                for (int c = GW - 1; c >= 0; c--) {   // air moving west (easterly)
                    double m = gLand[base + c] == 1 ? 1 : t0[base + c] < -2 ? 0.7 : 0;
                    cv = decay * cv + (1 - decay) * m;
                    av = gLand[base + c] == 1 ? av * advDecay : oceanA[base + c];
                    fromE[c] = (float) cv;
                    aE[c] = (float) av;
                }
            for (int c = 0; c < GW; c++) {
                cont[base + c] = (float) (wW * fromW[c] + (1 - wW) * fromE[c]);
                adv[base + c] = (float) (wW * aW[c] + (1 - wW) * aE[c]);
            }
        }
        // humid subtropical east coasts: how near the sea is eastwards (the summer monsoon blows onshore there)
        float[] eastNear = new float[GW * GH];
        for (int k = 0; k < eastNear.length; k++) eastNear[k] = (float) Math.exp(-seaE[k] * kmE[k / GW] / 1600.0);
        // the fetch runs along rows: smooth across them (and a little along), so no row-by-row streaks
        blur(cont, 2, 5);
        blur(adv, 2, 5);
        blur(eastNear, 2, 5);
        // the fields
        IntStream.range(0, GH).parallel().forEach(g -> {
            double row = Math.max(-ZP, Math.min(ZP, GR0 + g * G));
            boolean landSide = towardLand(lat[g]) > 0;
            for (int c = 0; c < GW; c++) {
                int k = g * GW + c;
                double[] pu = unit(c * G, row);
                boolean land = gLand[k] == 1;
                // the belts meander with the long (stationary) waves of the circulation, more over a supercontinent
                // (its monsoon and the bends of its jet); none at the poles, whose caps stay whole
                double a0 = Math.abs(lat[g]);
                double mAmp = (supercontinent ? 6.0 : 3.0) * (1 - smooth(68, 82, a0));
                double la = lat[g] + mAmp * sph(meanderN, pu);
                double a = Math.abs(la);
                double sinA = Math.sin(Math.toRadians(a));
                double zt = table(ZLAT, landSide ? ZT_LANDPOLE : ZT, a);
                double C = cont[k];
                double anomaly = land ? adv[k] : oceanA[k];
                double contT = land ? -6.0 * C * sinA * sinA + 2.0 * C * smooth(12, 22, a) * (1 - smooth(32, 40, a)) : 0;
                double w = 2.5 * sph(wave, pu);
                double t = zt + anomaly + contT + w;
                gT[k] = (float) t;
                // temperature seasonality (BIO4): latitude x continentality (sea ice counts as land)
                double ceff = Math.max(C, land ? 0 : (t < -2 ? 0.55 : 0));
                double amp = 24.5 * Math.pow(sinA, 1.5) * (0.14 + 0.86 * Math.pow(Math.max(0, ceff), 1.75));
                if (landSide && a > 70 && land) amp *= 1 - 0.45 * smooth(70, 80, a);
                gS[k] = (float) (100 * (0.5 + amp));
                // precipitation: ITCZ, subtropical highs, westerlies; dry interiors, current-driven coasts
                double ip = itcz[c] * Math.max(0, 1 - a / 45.0);
                double rel = Math.abs(la - ip);
                double p = table(PLAT, PZ, rel);
                if (landSide && a > 70) p *= 0.5;
                if (land) {
                    double trop = rel < 12 ? 0.4 : 1.0;
                    p *= 1 - 0.6 * C * trop;
                    double sub = smooth(12, 18, a) * (1 - smooth(38, 44, a));
                    double subDry = smooth(12, 18, a) * (1 - smooth(30, 36, a));
                    if (anomaly < -1) p *= Math.max(0.2, 1 + 0.16 * anomaly * subDry);
                    if (anomaly > 1) p = Math.max(p, 1350 * Math.min(1.0, anomaly / 3.0) * sub);
                    // humid subtropical east coasts (summer monsoon onshore), fading inland over ~1,600 km (south-east
                    // China and the south-east of North America are humid 1,500 km and more from the coast)
                    double eastWet = eastNear[k] * smooth(20, 25, a) * (1 - smooth(38, 44, a));
                    p = Math.max(p, 1200 * eastWet);
                    double mid = smooth(38, 44, a) * (1 - smooth(62, 68, a));
                    p *= 1 + 0.6 * (1 - C) * mid;
                }
                p *= 1 + 0.12 * sph(wave, pu, 1000);
                gP[k] = (float) Math.max(15, p);
                // precipitation seasonality (BIO15)
                double v = 25;
                v += 75 * smooth(4, 8, rel) * (1 - smooth(18, 26, rel)) * smooth(0, 6, a + 6);
                double med = smooth(28, 33, a) * (1 - smooth(41, 46, a));
                if (anomaly < -0.5 && land) v += 45 * med;
                if (land) v += 20 * C * smooth(35, 45, a);
                if (a > 65) v += 12;
                gV[k] = (float) Math.max(10, Math.min(140, v));
            }
        });
    }

    /** Box blur of a grid field, +-rx columns (periodic) and +-ry rows (clamped), twice (about a tent). */
    private static void blur(float[] f, int rx, int ry) {
        for (int pass = 0; pass < 2; pass++) {
            float[] t = new float[f.length];
            for (int g = 0; g < GH; g++)
                for (int c = 0; c < GW; c++) {
                    double sum = 0;
                    for (int k = -rx; k <= rx; k++) sum += f[g * GW + Math.floorMod(c + k, GW)];
                    t[g * GW + c] = (float) (sum / (2 * rx + 1));
                }
            for (int g = 0; g < GH; g++)
                for (int c = 0; c < GW; c++) {
                    double sum = 0;
                    for (int k = -ry; k <= ry; k++) sum += t[Math.max(0, Math.min(GH - 1, g + k)) * GW + c];
                    f[g * GW + c] = (float) (sum / (2 * ry + 1));
                }
        }
    }

    // =========================================================================
    // Sampling
    // =========================================================================

    private static float bilinear(float[] f, double col, double row) {
        double gx = col / G, gy = (Math.max(-ZP, Math.min(ZP, row)) - GR0) / G;
        int x0 = (int) Math.floor(gx), y0 = (int) Math.floor(gy);
        double fx = gx - x0, fy = gy - y0;
        y0 = Math.max(0, Math.min(GH - 2, y0));
        int xa = Math.floorMod(x0, GW), xb = Math.floorMod(x0 + 1, GW);
        float a = f[y0 * GW + xa], b = f[y0 * GW + xb], c = f[(y0 + 1) * GW + xa], d = f[(y0 + 1) * GW + xb];
        return (float) ((a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy);
    }

    /** The climate targets at any (col, row): {sea-level T, BIO4 x100, P mm, BIO15 %}, with the small-scale noise. */
    public float[] targets(double col, double row) {
        double[] cr = canon(col, row);
        double c = cr[0], r = cr[1];
        double[] pu = unit(c + shift, r);
        float t = bilinear(gT, c, r) + 2.0f * sph(anomT, pu);
        float s = bilinear(gS, c, r) * (1 + 0.15f * sph(anomS, pu));
        float p = bilinear(gP, c, r) * (1 + 0.25f * sph(anomP, pu));
        float v = bilinear(gV, c, r);
        return new float[]{t, s, p, v};
    }

    /** The temperature hint (before the lapse) for a true sea-level temperature. */
    static float compressT(float t) {
        return t >= 20f ? t : 20f + K_T * (t - 20f);
    }

    private float sdBaseline(float temp) {
        return lapseConst[0] * temp + lapseConst[1];
    }

    /** The temperature-SD hint for a true SD at a true temperature and a hint temperature (all after the lapse). */
    float compressS(float sd, float tTrue, float tHint) {
        return Math.max(20f, sdBaseline(tHint) + K_S * (sd - sdBaseline(tTrue)));
    }

    /**
     * What must be added to the model's temperature (degC) and temperature SD (x100) of coarse cell (row, col) so
     * that they become the planet's: the hint was compressed towards 20 degC.
     */
    public float[] correction(double row, double col) {
        float[] tg = targets(col, row);
        float t0 = compressT(tg[0]);
        float dT = (float) (tg[0] - response(t0));
        // the SD: the model follows its hint (r 0.96); its hint was the compressed SD at sea level
        float dS = tg[1] - compressS(tg[1], tg[0], t0);
        return new float[]{dT, dS};
    }

    /** Hint elevation (m) at a field value. */
    float elevation(float f) {
        return SyntheticMapFactory.interp(f, fieldQuantiles, elevTable);
    }

    /**
     * Hint elevation (m) at (col, row) for true sea-level temperature tSea: cold land on the ocean pole's side
     * (continental interiors of the boreal and tundra belts) lowered by up to a quarter, because the model lifts cold
     * hints (real-model strips 2026-12-15: cold hints at 0-500 m, median 270 m, came out at 393 m). The land pole's
     * ice is left as it is.
     */
    private float hintElevation(double col, double row, float tSea) {
        double[] cr = canon(col, row);
        float e = elevation(field(cr[0], cr[1]));
        boolean oceanPoleSide = landNorth ? cr[1] > 0 : cr[1] < 0;   // rows grow southwards
        if (e <= 0f || !oceanPoleSide) return e;
        return (float) (e * (1 - 0.25 * smooth(3, -6, tSea)));
    }

    @Override
    public float[][][] sample(int x1, int y1, int x2, int y2) {
        int H = y2 - y1, W = x2 - x1;
        float[][][] out = new float[5][H][W];
        for (int r = 0; r < H; r++)
            for (int c = 0; c < W; c++) {
                double col = x1 + c, row = y1 + r;
                float[] tg = targets(col, row);
                float elev = hintElevation(col, row, tg[0]);
                float precip = tg[2];
                float lapse = Math.max(-9.8f, Math.min(-4.0f, -6.5f + 0.0015f * precip)) / 1000f;
                float tTrue = tg[0] + lapse * Math.max(0f, elev);
                float temp = compressT(tg[0]) + lapse * Math.max(0f, elev);
                temp = Math.max(-10f, Math.min(40f, temp));
                float sd = compressS(tg[1], tTrue, temp);
                float pStd = tg[3] * Math.max(0f, (185f - 0.04111f * precip) / 185f);
                out[0][r][c] = (float) (Math.signum(elev) * Math.sqrt(Math.abs(elev)));
                out[1][r][c] = temp;
                out[2][r][c] = sd;
                out[3][r][c] = precip;
                out[4][r][c] = pStd;
            }
        return out;
    }

    /**
     * The planet's own climate (not the hint) for coarse rows ci0..ci1 and columns cj0..cj1, as
     * {@link WorldPipeline#conditioningClimate}: {@code [elevation m, sea-level-free temperature degC, BIO4 x100,
     * precipitation mm, BIO15 %]}, each row-major.
     */
    public float[][] trueClimate(int ci0, int cj0, int ci1, int cj1) {
        int h = ci1 - ci0, w = cj1 - cj0;
        float[][] out = new float[5][h * w];
        for (int r = 0; r < h; r++)
            for (int c = 0; c < w; c++) {
                int k = r * w + c;
                double col = cj0 + c, row = ci0 + r;
                float[] tg = targets(col, row);
                float elev = hintElevation(col, row, tg[0]);
                float lapse = Math.max(-9.8f, Math.min(-4.0f, -6.5f + 0.0015f * tg[2])) / 1000f;
                out[0][k] = elev;
                out[1][k] = tg[0] + lapse * Math.max(0f, elev);
                out[2][k] = tg[1];
                out[3][k] = tg[2];
                out[4][k] = tg[3];
            }
        return out;
    }

    /** Whether coarse cell (row, col) is land in the hint. */
    public boolean hintLand(double col, double row) {
        return fieldAny(col, row) > seaF;
    }

    /**
     * A coarse cell {row, col} of temperate land (latitude 40-50, the hemisphere away from the land pole first) as
     * near longitude 0 as can be, well inside the coast; null if there is none.
     */
    public int[] temperateLandCell() {
        for (int pass = 0; pass < 2; pass++) {
            boolean north = (pass == 0) != landNorth;
            for (int dc = 0; dc <= NC / 2; dc += 2) {
                for (int sgn = -1; sgn <= 1; sgn += 2) {
                    int col = sgn * dc;
                    for (double lat = 45; lat <= 50.01; lat += 0.5) {
                        for (int k = -1; k <= 1; k += 2) {
                            double l = 45 + k * (lat - 45);
                            int row = (int) Math.round(rowOf(north ? l : -l));
                            if (inland(col, row)) return new int[]{row, col};
                        }
                    }
                    if (dc == 0) break;
                }
            }
        }
        return null;
    }

    private boolean inland(int col, int row) {
        for (int dr = -3; dr <= 3; dr += 3)
            for (int dc = -3; dc <= 3; dc += 3)
                if (fieldAny(col + dc, row + dr) <= seaF + 0.03f) return false;
        return true;
    }

    /** Mean reach of the polar continent from the pole (cells of true distance). */
    public float poleDepthCells() {
        return (float) (Math.acos(1 - poleDepth / RC) / (Math.PI / 2) * ZP);
    }
}
