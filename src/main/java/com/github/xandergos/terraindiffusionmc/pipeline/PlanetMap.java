package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldTectonics;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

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
 * (great-circle distance and bearing, {@link Lobe#e}), a polar continent is built in a frame centred on its pole
 * ({@link PolarContinent}), and every share of the planet (land share, land per latitude band, the elevation ranks)
 * is AREA-WEIGHTED ({@link #areaSample}). So the shapes are right on a globe and merely stretched east-west on the
 * flat world towards the poles, where a pole (a point) is a whole row.
 *
 * <p><b>Land.</b> A field of continents built in true distances. Earth: six
 * continents of Earth's sizes and latitude spans (a Eurasia, an Africa, two Americas, an Australia, a Greenland) and,
 * per seed, no polar continent, one (at the north or the south pole) or one at each pole ({@link PolarConfig}), with
 * lobes, bays, multi-scale domain warp for
 * peninsulas and coasts, and islands; Supercontinent: one Pangaea (Laurasia and Gondwana joined at the equator, a
 * Tethys gulf, an inland sea, bays) reaching the polar land, with micro-continents and island arcs. The field is
 * rank-mapped onto Earth's elevation distribution over the whole planet, so land covers {@link #LAND_SHARE} of the
 * planet's true area (of the flat world's blocks it is more: high latitudes are stretched). The seam (longitude
 * 180) is put in the widest ocean.
 *
 * <p><b>Relief.</b> The rank-mapped field alone stops near 700 m and has no ranges; {@link PlanetOrogeny} puts the
 * planet's relief on it (cordilleras along active margins, collision ranges, plateaus, old ranges, rifts, uplands,
 * hills, cliffed coasts) and its regional landforms ({@link PlanetLandforms}: basin and range, volcanoes, mesas,
 * piedmonts, domes), calibrated per world to Earth's hypsometry. The sea, the coastline and the
 * land share are untouched (only land is raised).
 *
 * <p><b>Climate.</b> Annual sea-level temperature from latitude (Earth's zonal means) bent by the general
 * circulation: the ITCZ follows the land, ocean currents warm or cool coasts by their place in the gyres (cold
 * eastern-boundary currents in the subtropics, a warm North-Atlantic-drift analogue on subpolar west coasts) and are
 * carried inland by the prevailing wind (trades, westerlies, polar easterlies), continental interiors are colder and
 * far more seasonal, and slow stationary waves bend the bands. Precipitation follows the ITCZ, the subtropical
 * highs and the westerlies. The model does not get the cold as it is (it turns cold hints into mountains): the
 * temperature hint is compressed towards 20 degC ({@link #K_T}) and the true climate is put back after the model
 * ({@link #correction}). Where the relief is meant to be rugged the hint is a little cooler and more seasonal
 * ({@link PlanetOrogeny#RUG_T}, {@link PlanetOrogeny#RUG_S}): that, not latitude, is what tells the model to draw
 * relief inside a coarse cell; the correction takes it out again.
 */
public final class PlanetMap implements HintMap, java.io.Serializable {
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

    /** The poles of a planet that hold a polar continent. */
    public enum PolarConfig {
        /** Both poles are open sea (most of Earth's history): at most scattered islands. */
        NONE,
        /** One polar continent, at the north pole; the south pole is open sea. */
        NORTH,
        /** One polar continent, at the south pole (as on Earth now); the north pole is open sea. */
        SOUTH,
        /** A polar continent at each pole, of different shapes and sizes. */
        BOTH;

        /** Whether the given pole holds a polar continent. */
        public boolean at(boolean north) {
            return this == BOTH || this == (north ? NORTH : SOUTH);
        }

        /** The number of polar continents. */
        public int count() {
            return this == NONE ? 0 : this == BOTH ? 2 : 1;
        }
    }

    /** Odds of a world having no, one and two polar continents (one: at the north or the south pole, evenly). */
    static final double[] POLAR_ODDS = {0.25, 0.50, 0.25};

    /**
     * The polar configuration of a world seed (the same for every preset): how many polar continents from
     * {@link #POLAR_ODDS}; a single one lies at the pole the continents' arrangement leaves free (north or south,
     * evenly per seed).
     */
    public static PolarConfig polarConfigOf(long worldSeed) {
        double u = new SplittableRandom(worldSeed ^ 0x9017C0F16L).nextDouble();
        if (u < POLAR_ODDS[0]) return PolarConfig.NONE;
        boolean north = new SplittableRandom(worldSeed ^ 0x51A7E7L).nextBoolean();
        if (u < POLAR_ODDS[0] + POLAR_ODDS[1]) return north ? PolarConfig.NORTH : PolarConfig.SOUTH;
        return PolarConfig.BOTH;
    }

    private final long seed;

    /** The world seed (Volcanism draws its centres from it). */
    long seed() {
        return seed;
    }
    private final boolean supercontinent;
    /**
     * The sense of the continents' arrangement: whether Earth's southern hemisphere (the emptier one, whose pole a
     * single polar continent takes) is the planet's northern one. Which poles do hold a polar continent is
     * {@link #polarConfig}.
     */
    final boolean landNorth;
    /** Which poles hold a polar continent (per seed). */
    private final PolarConfig polarConfig;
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
    private float[] gridF;
    private final float[] fieldQuantiles;
    private final float[] elevTable;
    /** The field value where the hint crosses sea level. */
    final float seaF;
    /** Climate targets on the grid: sea-level temperature (degC), temperature SD (BIO4 x100), precipitation (mm), BIO15 (%). */
    final float[] gT, gS, gP, gV;
    /**
     * The planet's own year: sea-level mean (degC) and BIO4 x100 as everything that lives on the ground reads them
     * ({@link #seasons}). {@link #gT} and {@link #gS} stay what the terrain model is told and what carves the ground
     * (glaciers, rivers, coasts): the relief does not move with them.
     */
    final float[] yT, yS;
    /** Land (1) / sea (0) of the grid. */
    final byte[] gLand;
    private final float[] lapseConst;

    /**
     * An ellipse of land (or a carved gulf) on the sphere: centre at (col {@code cx}, row {@code cy}), half-axes
     * {@code a} and {@code b} in cells of true distance, the a-axis turned {@code angle} from east towards south.
     */
    private static final class Lobe implements java.io.Serializable {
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
    static double[] unitOf(double col, double row) {
        return unit(col, row);
    }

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

    /**
     * The polar continents (each built in a frame centred on its pole), or null where a pole has none: {@code polar}
     * at the pole of Earth's southern hemisphere in the arrangement's sense ({@link #landNorth}), {@code polar2} at
     * the other pole (only when the planet has two; from its own seed, smaller).
     */
    final PolarContinent polar, polar2;
    /** The same by pole, and their small islands (ellipses of true distances on the sphere). */
    private final PolarContinent polarN, polarS;
    private final Lobe[] polarIslandsN, polarIslandsS;
    /** Per island: cosine of the angle from its centre beyond which its shoal has surely ended. */
    private final double[] polarIslandCosN, polarIslandCosS;
    /** The field value the polar continent's coast is put at (the hint's sea level, by a fixed point). */
    private double polarSea;
    private final FastNoiseLite polDet;
    /** Placements the polar template reads: the longitude it aims at, the Australia analogue's, the sense. */
    private double polarAnchorLon, polarAusLon = Double.NaN, polarSense = 1;

    /** Peninsulas, subcontinents, capes and isthmuses of the non-polar continents; null until built (or none). */
    PlanetPeninsulas peninsulas;
    /** The planet's relief (ranges, plateaus, uplands, cliffed coasts), or null when switched off. */
    PlanetOrogeny orogeny;
    /** The atolls ({@link Reefs#prepare}), worked out when the map is taken up. */
    transient java.util.List<Reefs.Site> atolls = java.util.List.of();

    /** Middle of every atoll in native pixels and what a map says about it: {row, column, radius of the ring (m) if it were round, depth (m) the volcano has sunk since its reef began}. */
    public java.util.List<double[]> atollPlaces() {
        return atolls.stream().map(s -> new double[]{s.row(), s.col(), s.shape().ring(), s.shape().sunk()}).toList();
    }

    /**
     * The plates of a planet whose relief comes from them ({@link PlanetTectonics}), read-only, for maps: on the
     * orogeny grid ({@code gw} x {@code gh} cells of {@code G} coarse cells, periodic in longitude). {@code plate}
     * is each cell's plate, {@code continental} per plate, {@code age} the oceanic crust's age (Myr, -1 on continental
     * crust), {@code boundary} 0 none or {@link PlanetTectonics#CONVERGENT}, {@code DIVERGENT}, {@code TRANSFORM} on
     * cells along a plate boundary, {@code rate} the boundary's convergence (mm/yr, negative: spreading).
     */
    public record Tectonics(int gw, int gh, short[] plate, boolean[] continental, float[] age, byte[] boundary,
                            float[] rate, int plates) implements java.io.Serializable {
        public static final int CONVERGENT = PlanetTectonics.CONVERGENT, DIVERGENT = PlanetTectonics.DIVERGENT,
                TRANSFORM = PlanetTectonics.TRANSFORM;

        static Tectonics of(PlanetTectonics t) {
            int n = t.plate.length;
            short[] plate = new short[n];
            for (int k = 0; k < n; k++) plate[k] = (short) t.plate[k];
            boolean[] cont = new boolean[t.plates.size()];
            for (PlanetTectonics.Plate p : t.plates) if (p.id >= 0 && p.id < cont.length) cont[p.id] = p.continental;
            byte[] b = new byte[n];
            float[] rate = new float[n];
            for (int e = 0; e < t.nEdge; e++) {
                byte ty = t.eType[e];
                for (int k : new int[]{t.eA[e], t.eB[e]}) {
                    if (k < 0 || k >= n) continue;
                    // a cell on two boundaries shows the more telling one: convergent, then divergent, then transform
                    int rank = ty == PlanetTectonics.CONVERGENT ? 3 : ty == PlanetTectonics.DIVERGENT ? 2 : 1;
                    int old = b[k] == PlanetTectonics.CONVERGENT ? 3 : b[k] == PlanetTectonics.DIVERGENT ? 2 : b[k] == 0 ? 0 : 1;
                    if (rank >= old) { b[k] = ty; rate[k] = t.eConv[e]; }
                }
            }
            return new Tectonics(GW, GH, plate, cont, t.age, b, rate, cont.length);
        }

        /** Cell index at any coarse (col, row) of the world (folded over the poles, wrapped round the planet). */
        public int index(double col, double row) {
            double[] cr = canon(col, row);
            int c = Math.floorMod((int) Math.round(cr[0] / G), gw);
            int g = (int) Math.round((Math.max(-ZP, Math.min(ZP, cr[1])) - GR0) / G);
            g = Math.max(0, Math.min(gh - 1, g));
            return g * gw + c;
        }
    }

    /** The planet's plates, or null when its relief is placed, not from plates ({@code worldgen.planet_tectonics}). */
    public Tectonics tectonics() {
        PlanetOrogeny o = orogeny;
        return o == null ? null : o.tectonics;
    }

    public PlanetMap(long worldSeed, ContinentSize size) {
        this(worldSeed, size, false);
    }

    /** A planet; its relief from the plates ({@link PlanetTectonics}) of today when {@code plates}, else placed. */
    public PlanetMap(long worldSeed, ContinentSize size, boolean plates) {
        this(worldSeed, size, plates ? WorldTectonics.CURRENT : WorldTectonics.PLACED);
    }

    /** A planet; its relief placed, or from the plates, as the version {@code plates} of {@link WorldTectonics} says. */
    public PlanetMap(long worldSeed, ContinentSize size, int plates) {
        this.seed = worldSeed;
        this.supercontinent = size == ContinentSize.SUPERCONTINENT;
        SplittableRandom rnd = new SplittableRandom(worldSeed ^ 0x51A7E7L);
        this.landNorth = rnd.nextBoolean();
        this.polarConfig = polarConfigOf(worldSeed);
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
        polDet = fbm(s ^ 0x1012, 1f / 8f, 3);
        polar = polarConfig.at(landNorth) ? new PolarContinent(worldSeed, NC, ZP, KM_PER_CELL, supercontinent, landNorth,
                polarAnchorLon, polarAusLon, polarSense) : null;
        if (polarConfig.at(!landNorth)) {
            // the second one: an island continent of its own seed (so no mirror image), smaller, among the polar
            // coasts of the northern continents (Earth sense), which it may join
            long seed2 = worldSeed ^ 0x2D0B1E5EEDL;
            SplittableRandom r2 = new SplittableRandom(seed2 ^ 0x7E57L);
            double anchor2 = r2.nextDouble() * 360, sense2 = r2.nextBoolean() ? 1 : -1;
            double size2 = 0.55 + 0.4 * r2.nextDouble();
            polar2 = new PolarContinent(seed2, NC, ZP, KM_PER_CELL, false, !landNorth, anchor2, Double.NaN, sense2, size2);
        } else {
            polar2 = null;
        }
        polarN = landNorth ? polar : polar2;
        polarS = landNorth ? polar2 : polar;
        polarIslandsN = islandLobes(polarN);
        polarIslandsS = islandLobes(polarS);
        polarIslandCosN = haloCos(polarIslandsN);
        polarIslandCosS = haloCos(polarIslandsS);
        if (polar == null) openPoleIslands();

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
        // the field depends on the column only through column + shift: the shifted grid is the same grid, rolled
        if (shift == 0) this.gridF = raw;
        else {
            this.gridF = new float[GW * GH];
            int roll = shift / G;
            for (int g = 0; g < GH; g++)
                for (int c = 0; c < GW; c++) gridF[g * GW + c] = raw[g * GW + (c + roll) % GW];
        }
        // land per latitude band towards Earth's: firmly for Earth, as a loose guide for the supercontinent
        calibrateBands(supercontinent ? 0.5 : 0.85);
        // the polar continent's coast exactly on its template coast: its field crosses the hint's sea level there
        for (int it = 0; it < 4; it++) {
            float sea = quantile(areaSample(gridF), 1 - hintLandShare);
            if (Math.abs(sea - polarSea) < 1e-4) break;
            polarSea = sea;
            refreshPolarRows();
        }
        // peninsulas on the coasts the continents now have. The sea level and the field-to-elevation table stay those
        // of the continents alone, so no other coast moves; the grid is redone only where the peninsulas reach
        final float sea0 = quantile(areaSample(gridF), 1 - hintLandShare);
        float[] baseGrid = gridF;
        PlanetPeninsulas pen = PlanetPeninsulas.build(worldSeed, supercontinent, polarN != null, polarS != null, gridF, sea0);
        if (pen != null) {
            this.peninsulas = pen;
            baseGrid = gridF.clone();
            byte[] nearPen = pen.nearMask();
            IntStream.range(0, GH).parallel().forEach(g -> {
                double row = Math.max(-ZP, Math.min(ZP, GR0 + g * G));
                for (int c = 0; c < GW; c++) if (nearPen[g * GW + c] != 0) gridF[g * GW + c] = field(c * G, row);
            });
        }

        float[] dq = SyntheticMapFactory.dataTables()[0];
        // percentile of sea level in the elevation table, then move it so the hint's land share is the target
        float p0 = seaPercentile(dq);
        float shiftQ = Math.max(0f, Math.min(0.95f, (1f - p0) - hintLandShare));
        this.elevTable = SyntheticMapFactory.shiftElevationQuantiles(SyntheticMapFactory.dataTables(), shiftQ)[0];
        float[] sample = areaSample(baseGrid);
        this.seaF = sea0;
        this.fieldQuantiles = SyntheticMapFactory.quantilesOfSorted(sample, 64, 1e-4f);
        this.gLand = new byte[GW * GH];
        for (int k = 0; k < gLand.length; k++) gLand[k] = (byte) (gridF[k] > seaF ? 1 : 0);
        this.lapseConst = SyntheticMapFactory.tempStdConstants();
        gT = new float[GW * GH];
        gS = new float[GW * GH];
        gP = new float[GW * GH];
        gV = new float[GW * GH];
        yT = new float[GW * GH];
        yS = new float[GW * GH];
        buildClimate();
        // (after the climate, which does not depend on it: the landforms are placed by it)
        if (PlanetOrogeny.enabled) {
            float[] e0 = new float[GW * GH];
            for (int k = 0; k < e0.length; k++) e0[k] = elevation(gridF[k]);
            this.orogeny = new PlanetOrogeny(worldSeed, supercontinent, polarN != null, polarS != null, gridF, seaF, e0, shift, pen, gT, gP, plates, plates >= WorldTectonics.MARGINS ? fineLand() : null);
            // the ranges change the rain: wet windward flanks, dry lee sides
            if (orogeny.rain != null)
                for (int k = 0; k < gP.length; k++) gP[k] = Math.max(15f, gP[k] * orogeny.rain[k]);
            orogeny.rain = null;
        }
        gridF = null;   // (only the building above needs it)
    }

    private static Lobe[] islandLobes(PolarContinent pc) {
        if (pc == null) return new Lobe[0];
        Lobe[] out = new Lobe[pc.islands.size()];
        for (int k = 0; k < out.length; k++) {
            double[] q = pc.islands.get(k);
            out[k] = new Lobe(q[0], q[1], q[2], q[3], q[4], q[5], false);
        }
        return out;
    }

    private static double[] haloCos(Lobe[] ls) {
        double[] out = new double[ls.length];
        // (+4 cells: the point is moved by the small warp before it is measured)
        for (int k = 0; k < ls.length; k++)
            out[k] = Math.cos(Math.min(Math.PI, (islandHalo(ls[k]) * Math.max(ls[k].a, ls[k].b) + 4) / RC));
        return out;
    }

    /** The polar continent on a canonical row's side of the equator, or null if that pole has none. */
    PolarContinent polarOf(double row) {
        return row < 0 ? polarN : row > 0 ? polarS : null;
    }

    /** The polar continent at the north or the south pole, or null if that pole is open sea. */
    PolarContinent polarAt(boolean north) {
        return north ? polarN : polarS;
    }

    /** Which poles of this planet hold a polar continent (none, the north one, the south one or both; per seed). */
    public PolarConfig polarConfig() {
        return polarConfig;
    }

    /** Whether the given pole holds a polar continent (else it is open sea). */
    public boolean hasPolarContinent(boolean north) {
        return polarAt(north) != null;
    }

    /** Whether the pole of the hemisphere of a latitude (degrees, north positive) holds a polar continent. */
    private boolean polarSide(double lat) {
        return lat > 0 ? polarN != null : lat < 0 && polarS != null;
    }

    /** One line for the log: the polar configuration and the continents' sizes. */
    public String polarSummary() {
        StringBuilder sb = new StringBuilder("polar continents: ").append(polarConfig);
        for (int k = 0; k < 2; k++) {
            PolarContinent pc = k == 0 ? polarN : polarS;
            if (pc != null) sb.append(String.format(java.util.Locale.ROOT, ", %s %.1f M km2 grounded + %.1f M km2 ice shelf",
                    k == 0 ? "north" : "south", pc.groundedKm2 / 1e6, pc.shelfKm2 / 1e6));
        }
        return sb.toString();
    }

    /**
     * No polar continent at the pole of Earth's southern hemisphere (in the arrangement's sense): its open sea gets a
     * few scattered islands and one small archipelago at 52-76 degrees. From its own random stream, so nothing else
     * moves.
     */
    private void openPoleIslands() {
        SplittableRandom ra = new SplittableRandom(seed ^ 0x0BE2501EL);
        int n = 3 + ra.nextInt(7);
        for (int k = 0; k < n; k++) island(ra, ra.nextDouble() * NC, rowOf(lat(-jit(ra, 64, 12))),
                pareto(ra, 0.003, 0.9, 0.12));
        double lon = ra.nextDouble() * 360, la = jit(ra, 66, 7);
        int m = 4 + ra.nextInt(6);
        for (int k = 0; k < m; k++) island(ra, (lon + jit(ra, 0, 14)) / 360 * NC, rowOf(lat(-(la + jit(ra, 0, 3.5)))),
                pareto(ra, 0.004, 0.9, 0.2));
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
        // the polar continent takes no part: its cells are left out of the bands (their target is the other land)
        boolean[] polarCell = new boolean[gridF.length];
        IntStream.range(0, GH).parallel().forEach(g -> {
            double row = Math.max(-ZP, Math.min(ZP, GR0 + g * G));
            if (polarOf(row) == null || Math.abs(lat[g]) < POLAR_LAT0) return;
            for (int c = 0; c < GW; c++) {
                double fp = polarField(c * G + shift, row, unit(c * G + shift, row));
                // (only the continent and its near sea: the open ocean is the bands' own)
                polarCell[g * GW + c] = fp >= gridF[g * GW + c] - 1e-6 && fp > polarSea - 0.05;
            }
        });
        for (int pass = 0; pass < 3; pass++) {
            float sea = quantile(areaSample(gridF), 1 - hintLandShare);
            double[] bias = new double[nb];
            for (int b = 0; b < nb; b++) {
                double lo = -90 + b * 2.5, hi = lo + 2.5;
                int n = 0;
                for (int g = 0; g < GH; g++)
                    if (lat[g] >= lo && lat[g] < hi) for (int c = 0; c < GW; c++) if (!polarCell[g * GW + c]) n++;
                if (n == 0) continue;
                float[] v = new float[n];
                int k = 0, landN = 0;
                for (int g = 0; g < GH; g++) {
                    if (lat[g] < lo || lat[g] >= hi) continue;
                    for (int c = 0; c < GW; c++) {
                        if (polarCell[g * GW + c]) continue;
                        float f = gridF[g * GW + c];
                        v[k++] = f;
                        if (f > sea) landN++;
                    }
                }
                double frac = landN / (double) n;
                double mid = (lo + hi) / 2;
                // (a third pass only for the land-pole side's subpolar bands, where the tips of the southern
                // continents need more than two passes' pull to reach Earth's 50-60 degrees)
                if (pass == 2 && (towardLand(mid) < 45 || towardLand(mid) > 62)) continue;
                double target = earthLand(landNorth ? -mid : mid);
                // towards the land pole: Earth's land other than Antarctica (South America's tip, islands) to 60
                // degrees, none beyond (the polar continent is left out of the bands)
                if (towardLand(mid) > 60) {
                    // (an open polar sea there: its scattered islands stay, only more land than that is pulled down)
                    if (polar == null && frac <= 0.04) continue;
                    target = polar == null ? 0.03 : 0.0;
                }
                // a second polar continent (among the northern continents' polar coasts): no pull beyond 60 degrees
                else if (Math.abs(mid) > 60 && polarSide(mid)) continue;
                // Pangaea: its polar end is Gondwana's own (no pull there at all)
                if (supercontinent && towardLand(mid) > 58) continue;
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
                rowBias[i] += (float) (v * polarTaper(row));
            }
            for (int g = 0; g < GH; g++) {
                double row = Math.max(-ZP, Math.min(ZP, GR0 + g * G));
                float d = (float) (biasDelta(row, sm, nb) * polarTaper(row));
                for (int c = 0; c < GW; c++) gridF[g * GW + c] += d;
            }
        }
    }

    /**
     * The band calibration fades out from 60 to 66 degrees towards a pole that holds a polar continent. The polar continent takes no part
     * in it (its template is the authority: a per-row shift would put its coast back on a parallel), and the other
     * land there (the tips of the southern continents and islands) must not be grown to make up Earth's share of the
     * polar bands; up to 60 degrees it still calibrates them (South America's tip to about 55 degrees).
     */
    private double polarTaper(double row) {
        if (polarOf(row) == null) return 1;
        return 1 - smooth(60, 66, Math.abs(WorldPlanet.latitudeOfRow(row)));
    }

    /** Recomputes the grid rows the polar continent reaches (after its sea level changed). */
    private void refreshPolarRows() {
        IntStream.range(0, GH).parallel().forEach(g -> {
            double row = Math.max(-ZP, Math.min(ZP, GR0 + g * G));
            if (polarOf(row) == null || Math.abs(WorldPlanet.latitudeOfRow(row)) < POLAR_LAT0) return;
            for (int c = 0; c < GW; c++) gridF[g * GW + c] = field(c * G, row);
        });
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

    static double rowOf(double latDeg) {
        return WorldPlanet.rowOfLatitude(latDeg);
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

    /** @return a polar continent's nominal mean extent as cap area, RC (1 - cos colatitude) (30 = to 74.5 degrees, 44 = to 71.2) */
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
            // the polar end of Gondwana leans towards Gondwana's longitude
            polarAnchorLon = lobes.get(i1).cx / NC * 360;
            polarSense = mirror;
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
        // (the Arctic-type islands of an open polar sea: not when that pole holds a polar continent)
        if (!polarConfig.at(!landNorth)) arctic(nam, grn, eur);
        // the polar continent's peninsula aims at the South America analogue
        polarAnchorLon = sam;
        polarAusLon = aus;
        polarSense = mirror;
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
        final double canonCol = col;
        col += shift;
        double[] p = unit(col, row);
        // domain warp on the sphere: the point is moved by a 3-D vector noise at four scales (cells of true
        // distance) and put back on the sphere, so coasts are bent alike in every direction and at every latitude
        double[] q = {RC * p[0], RC * p[1], RC * p[2]};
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
        if (carve > Double.NEGATIVE_INFINITY) c = Math.min(c, -carve);
        double shaped = c == Double.NEGATIVE_INFINITY ? -1.0
                : c > 0 ? 0.35 * Math.tanh(c / 0.35) : Math.tanh(c);
        double d = 0.26 * sph(detail, p) + 0.10 * (sph(ridge, p) - 0.3);
        double f = shaped + d;
        // peninsulas of the other continents (before the coast detail; the polar continents join after it, below,
        // so nothing here can cut into them)
        PlanetPeninsulas pen = peninsulas;
        if (pen != null) f = pen.apply(f, d, canonCol, row, rowBiasAt(row));
        // coast detail (bays, capes, skerries) where the field is near sea level
        double near = Math.exp(-Math.abs(f) / 0.15);
        f += 0.16 * near * sph(coastN, p);
        f += rowBiasAt(row);
        // the polar continent (its own coast detail, no band calibration), joined to the rest
        final PolarContinent pc = polarOf(row);
        if (pc != null) f = Math.max(f, polarField(col, row, p));
        // an ocean pole's flat polar sea (WorldPipeline.polarCap, 21 coarse cells of true distance: 160 km) must
        // not cut land along a parallel: land fades into the sea before the cap begins
        // (at a ragged distance, so the last coast does not follow a parallel either)
        double fromOceanPole = ZP - Math.abs(row);
        if (pc == null && fromOceanPole < (supercontinent ? OCEAN_POLE_SEA + 40 : ARCTIC_SEA + 65)) {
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

    /** Latitude (towards its pole) from which a polar continent and its islands are evaluated. */
    static final double POLAR_LAT0 = 44;
    /** Field gradient of the polar continent's coast (as the other continents': about 0.0035 per cell). */
    private static final double K_C = 0.14;

    /** Field of a signed distance P (km) from the polar continent's coast. */
    private double polarF(double p) {
        if (p >= 0) return polarSea + K_C * Math.tanh(p / 300);
        // the slope down to the abyss, then (past about 400 km out) a slow fall that hands the open ocean back
        return polarSea + 0.6 * Math.tanh(p * K_C / (0.6 * 300)) + 0.8 * Math.max(-2, Math.min(0, (p + 400) / 800));
    }

    /**
     * The polar continent's field at raw (col, row), {@code u} its unit vector: the template's signed distance
     * (polar frame) displaced by a bounded detail (about 12 km, noise on the sphere), and its islands (ellipses of
     * true distances on the sphere, bent by the smallest warp only).
     */
    private double polarField(double col, double row, double[] u) {
        final PolarContinent polar = polarOf(row);
        final double absLat = Math.abs(WorldPlanet.latitudeOfRow(row));
        if (polar == null || absLat < POLAR_LAT0) return Double.NEGATIVE_INFINITY;
        double[] xy = polar.plane(col, row);
        if (xy == null) return Double.NEGATIVE_INFINITY;
        final boolean northSide = row < 0;
        final Lobe[] polarIslands = northSide ? polarIslandsN : polarIslandsS;
        double rho = Math.hypot(xy[0], xy[1]);
        double p = polar.signedDistance(xy[0], xy[1]);
        p += 12 * sph(polDet, u) * smooth(PolarContinent.KEEP_OUT, PolarContinent.KEEP_OUT * 1.5, rho);
        // fade the polar sea in from 44 degrees, so it joins the open ocean without a step (islands keep their own)
        double f = polarF(p) - 0.8 * (1 - smooth(POLAR_LAT0, POLAR_LAT0 + 8, absLat));
        if (polarIslands.length > 0) {
            final double[] cosHalo = northSide ? polarIslandCosN : polarIslandCosS;
            double[] w = {RC * u[0], RC * u[1], RC * u[2]};
            push(w, warp4x, warp4y, u, 2.0);
            normalize(w);
            final double sea = f;
            for (int k = 0; k < polarIslands.length; k++) {
                Lobe l = polarIslands[k];
                if (w[0] * l.c[0] + w[1] * l.c[1] + w[2] * l.c[2] < cosHalo[k]) continue;
                double rr = 1 - l.e(w[0], w[1], w[2], false);
                // the island's shoal fades radially into the surrounding sea (no box around it)
                double halo = islandHalo(l);
                if (rr >= halo) continue;
                double e = 1 - rr;
                // about km on the globe: the island's half width times its share inside
                double pk = e * Math.max(1.0, Math.min(l.a, l.b)) * KM_PER_CELL * 2.5;
                double fi = polarF(pk);
                if (pk < 0) fi = sea + (fi - sea) * smooth(halo, 1, rr);
                f = Math.max(f, fi);
            }
        }
        return f;
    }

    /** How far (in half-axes) a polar island's shoal reaches before it has faded into the sea. */
    private static double islandHalo(Lobe l) {
        return 1 + 3.0 / Math.max(1.0, Math.min(l.a, l.b)) + 0.6;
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
            double z = table(ZLAT, polarSide(lat[g]) ? ZT_LANDPOLE : ZT, Math.abs(lat[g]));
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
        float[] bent = new float[GW * GH], waves = new float[GW * GH];   // latitude along the bent belts, their waves (K)
        IntStream.range(0, GH).parallel().forEach(g -> {
            double row = Math.max(-ZP, Math.min(ZP, GR0 + g * G));
            boolean landSide = polarSide(lat[g]);   // the hemisphere of a polar continent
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
                bent[k] = (float) a;
                waves[k] = (float) w;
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
        seasons(lat, kmE, bent, waves);
    }

    /** Reach (km) of the land to the west and to the east that makes a place's yearly mean mild or cold. */
    private static final double MEAN_REACH = 2000;
    /** Sea-level mean (degC) at latitude 30, 40, ... 90 before the land's part and the streams of the sea. */
    private static final double[] MEAN_LAT = {30, 40, 50, 60, 70, 80, 90},
            MEAN_T = {22.689, 14.768, 5.977, 1.664, -9.463, -14.841, -14.841};
    /**
     * What the sea on a polar continent's side has less (K), at the same latitudes: a ring of cold water round the
     * continent (Earth south of 38 S). Gone where two thirds of the ground within {@link #NEAR_KM} is land.
     */
    private static final double[] MEAN_POLAR = {-1.33, -1.33, -2.21, -2.07, 0, 0, 0};
    /**
     * The land's part (K) in the yearly mean, all fitted on Earth's coastlines (ERA5 1990-2019): land westward W, land
     * eastward E, land close by N x sin2, W x E, open sea west with land east, land west with open sea east, N x (1 - W).
     */
    private static final double[] MEAN_LAND = {-2.700, 3.251, -2.079, 0.151, 3.839, -3.485, -0.259};
    /** The same between 28 and 53 degrees, on top: W, E, open sea west with land east, land west with open sea east, N. */
    private static final double[] MEAN_LAND_MID = {-1.004, 2.476, 1.505, -1.975, 0.790};
    /** The cold stream along the west side of the continents ({@link SeaStreams#coldShare}), K; from seven west coasts at 28-54 degrees. */
    private static final double MEAN_COLD_STREAM = -5.00;
    /** Amplitude (K of SD), power of sin(latitude), share left over open sea, power of the continentality, share of the land upwind. */
    private static final double[] SWING = {17.549, 1.303, 0.121, 1.154, 0.559};
    /** Half-range of the monthly means over a sine-shaped year for each K of their SD. */
    private static final double SD_TO_HALF_RANGE = 1.414;
    /** How much less (share of the stream's yearly warmth) a place's half-range is: the stream warms the winter more than the summer. */
    private static final double DRIFT_WINTER = 0.4;
    /** How much a sea that freezes counts as land for the swing: 0.7 while it is frozen, nothing while it melts. */
    private static final double ICE_LAND = 0.35;
    /** Land within about this distance (km) in every direction counts for a place's continentality. */
    private static final double NEAR_KM = 250;

    /**
     * The planet's own year ({@link #yT}, {@link #yS}), fitted on Earth's coastlines. The climate the terrain model is
     * told ({@link #gT}, {@link #gS}) takes the cold of high-latitude land off twice (once in the table by latitude,
     * once by the continentality) and gives a shore the swing of the land upwind of it: on Earth's own coastlines
     * 24 K where shores at 62-70 degrees have 16.
     * <ul>
     *   <li>Mean, eased in from 28 to 36 degrees: mild where open sea lies west and land east, cold the other way
     *   round, over whole continents rather than the nearest shore.</li>
     *   <li>Swing, eased in from 30 to 42 degrees: half from the land upwind, half from the land close by in every
     *   direction; a sea that freezes counts for a third.</li>
     *   <li>The warm stream along the east side of an ocean ({@link SeaStreams}) on top of both, by 40 % more in
     *   winter than in summer, and the cold one along the west side of the continents nearer the equator.</li>
     * </ul>
     * The side of a polar continent has a colder sea, and keeps its own cold poleward of 66-74 degrees.
     */
    private void seasons(double[] lat, double[] kmE, float[] bent, float[] waves) {
        int n = GW * GH;
        float[] land = new float[n];
        for (int k = 0; k < n; k++) land[k] = gLand[k];
        float[] west = fetch(land, kmE, false, a -> MEAN_REACH), east = fetch(land, kmE, true, a -> MEAN_REACH), near = near(land, kmE);
        blur(west, 2, 5);
        blur(east, 2, 5);
        float[] cool = SeaStreams.coldShare(gLand, lat, GW);
        for (int g = 0; g < GH; g++) {
            boolean landSide = polarSide(lat[g]);
            for (int c = 0; c < GW; c++) {
                int k = g * GW + c;
                double a = bent[k], s = Math.sin(Math.toRadians(a)), f = smooth(28, 36, a) * (landSide ? 1 - smooth(66, 74, a) : 1);
                yT[k] = gT[k];
                if (f <= 0) continue;
                double W = west[k], E = east[k], N = near[k];
                double belt = smooth(42, 52, a) * (1 - smooth(72, 85, a));
                double shore = a < 55 ? Math.max(0, (a - 40) / 15) : a <= 65 ? 1 : Math.max(0, (80 - a) / 15);
                double mid = a < 43 ? Math.max(0, Math.min(1, (a - 28) / 9)) : Math.max(0, (53 - a) / 10);
                double[] m = MEAN_LAND, q = MEAN_LAND_MID;
                double t = table(MEAN_LAT, MEAN_T, a) + belt * (m[0] * W + m[1] * E + m[3] * W * E + m[6] * N * (1 - W))
                        + m[2] * N * s * s + shore * (m[4] * (1 - W) * E + m[5] * W * (1 - E))
                        + mid * (q[0] * W + q[1] * E + q[2] * (1 - W) * E + q[3] * W * (1 - E) + q[4] * N)
                        + MEAN_COLD_STREAM * cool[k] + waves[k];
                if (landSide) t += table(MEAN_LAT, MEAN_POLAR, a) * Math.max(0, 1 - 1.5 * N);
                yT[k] = (float) (gT[k] + f * (t - gT[k]));
            }
        }
        float[] calm = new float[n];   // without the waves of the air: the water does not follow each of them
        for (int k = 0; k < n; k++) calm[k] = yT[k] - waves[k];
        float[] drift = SeaStreams.warmth(gLand, calm, lat, GW);
        for (int k = 0; k < n; k++) yT[k] += drift[k];
        // the swing: land, and the seas that freeze with the mean just found
        float[] cold = new float[n];
        for (int k = 0; k < n; k++) cold[k] = gLand[k] == 1 ? 1 : yT[k] < -2 ? (float) ICE_LAND : 0;
        java.util.function.DoubleUnaryOperator reach = a -> a < 25 ? 800 : a < 35 ? 800 + 70 * (a - 25) : 1500;
        float[] fromW = fetch(cold, kmE, false, reach), fromE = fetch(cold, kmE, true, reach), up = new float[n], by = near(cold, kmE);
        for (int k = 0; k < n; k++) {
            double a = Math.abs(lat[k / GW]), w = smooth(25, 35, a) * (1 - smooth(68, 78, a));
            up[k] = (float) (w * fromW[k] + (1 - w) * fromE[k]);
        }
        blur(up, 2, 5);
        for (int k = 0; k < n; k++) {
            double a = bent[k], f = smooth(30, 42, a) * (polarSide(lat[k / GW]) ? 1 - smooth(66, 74, a) : 1);
            double c = Math.max(0, Math.min(1, SWING[4] * up[k] + (1 - SWING[4]) * by[k]));
            double sd = 0.5 + SWING[0] * Math.pow(Math.sin(Math.toRadians(a)), SWING[1]) * (SWING[2] + (1 - SWING[2]) * Math.pow(c, SWING[3]));
            yS[k] = (float) Math.max(30, gS[k] + f * (100 * sd - gS[k]) - 100 * DRIFT_WINTER / SD_TO_HALF_RANGE * drift[k]);
        }
    }

    /** Share of {@code m} along each row to the west ({@code east} false) or east of a point, fading over reach(|latitude|) km. */
    private static float[] fetch(float[] m, double[] kmE, boolean east, java.util.function.DoubleUnaryOperator reach) {
        float[] out = new float[m.length];
        for (int g = 0; g < GH; g++) {
            double decay = Math.exp(-kmE[g] / reach.applyAsDouble(Math.abs(WorldPlanet.latitudeOfRow(Math.max(-ZP, Math.min(ZP, GR0 + g * G))))));
            double v = 0;
            for (int it = 0; it < 3 * GW; it++) {
                int k = g * GW + (east ? GW - 1 - it % GW : it % GW);
                v = decay * v + (1 - decay) * m[k];
                out[k] = (float) v;
            }
        }
        return out;
    }

    /** Share of {@code m} around each point, by a bell of {@link #NEAR_KM} (its standard deviation) in true distance. */
    private static float[] near(float[] m, double[] kmE) {
        float[] v = new float[m.length], out = new float[m.length];
        double sy = NEAR_KM / (G * KM_PER_CELL);
        int ry = (int) Math.ceil(3 * sy);
        IntStream.range(0, GH).parallel().forEach(g -> {
            for (int c = 0; c < GW; c++) {
                double sum = 0, ws = 0;
                for (int d = -ry; d <= ry; d++) {
                    double w = Math.exp(-0.5 * d * d / (sy * sy));
                    sum += w * m[Math.max(0, Math.min(GH - 1, g + d)) * GW + c];
                    ws += w;
                }
                v[g * GW + c] = (float) (sum / ws);
            }
        });
        IntStream.range(0, GH).parallel().forEach(g -> {
            double sx = Math.min(NEAR_KM / kmE[g], GW / 4.0);
            int rx = (int) Math.min(GW / 2 - 1, Math.ceil(3 * sx));
            double[] w = new double[rx + 1];
            double ws = 0;
            for (int d = 0; d <= rx; d++) {
                w[d] = Math.exp(-0.5 * d * d / (sx * sx));
                ws += d == 0 ? w[d] : 2 * w[d];
            }
            for (int c = 0; c < GW; c++) {
                double sum = w[0] * v[g * GW + c];
                for (int d = 1; d <= rx; d++) sum += w[d] * (v[g * GW + Math.floorMod(c - d, GW)] + v[g * GW + (c + d) % GW]);
                out[g * GW + c] = (float) (sum / ws);
            }
        });
        return out;
    }

    /**
     * Whether each coarse cell (rows -ZP..ZP x {@link #NC}) is land. The field is only evaluated within a cell of the
     * grid's coasts; elsewhere the grid says it.
     */
    private boolean[] fineLand() {
        boolean[] out = new boolean[(2 * ZP + 1) * NC];
        IntStream.rangeClosed(-ZP, ZP).parallel().forEach(row -> {
            int g0 = Math.floorDiv(row - GR0, G);
            for (int c = 0; c < GW; c++) {
                int n = 0, of = 0;
                for (int g = Math.max(0, g0 - 1); g <= Math.min(GH - 1, g0 + 2); g++)
                    for (int d = -1; d <= 2; d++) {
                        of++;
                        n += gLand[g * GW + Math.floorMod(c + d, GW)];
                    }
                for (int i = 0; i < G; i++) {
                    boolean l = n == of || n > 0 && elevation(field(c * G + i, row)) > 0;
                    if (l) out[(row + ZP) * NC + c * G + i] = true;
                }
            }
        });
        return out;
    }

    /** Box blur of a grid field, +-rx columns (periodic) and +-ry rows (clamped), twice (about a tent). */
    static void blur(float[] f, int rx, int ry) {
        blur(f, GW, GH, rx, ry);
    }

    static void blur(float[] f, int w, int h, int rx, int ry) {
        for (int pass = 0; pass < 2; pass++) {
            float[] t = new float[f.length];
            for (int g = 0; g < h; g++)
                for (int c = 0; c < w; c++) {
                    double sum = 0;
                    for (int k = -rx; k <= rx; k++) sum += f[g * w + Math.floorMod(c + k, w)];
                    t[g * w + c] = (float) (sum / (2 * rx + 1));
                }
            for (int g = 0; g < h; g++)
                for (int c = 0; c < w; c++) {
                    double sum = 0;
                    for (int k = -ry; k <= ry; k++) sum += t[Math.max(0, Math.min(h - 1, g + k)) * w + c];
                    f[g * w + c] = (float) (sum / (2 * ry + 1));
                }
        }
    }

    // =========================================================================
    // Sampling
    // =========================================================================

    static float bilinear(float[] f, double col, double row) {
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

    /**
     * What the planet's own year ({@link #seasons}) has over the climate the terrain model is told, at any (col, row):
     * {K of the sea-level mean, BIO4 x100}. Added to {@link #targets} it is the climate of the world.
     */
    public float[] yearShift(double col, double row) {
        double[] cr = canon(col, row);
        double c = cr[0], r = cr[1];
        float s = bilinear(yS, c, r) - bilinear(gS, c, r);
        if (s != 0f) s *= 1 + 0.15f * sph(anomS, unit(c + shift, r));
        return new float[]{bilinear(yT, c, r) - bilinear(gT, c, r), s};
    }

    /** Whether {@link #yearShift} can be other than zero between two latitudes (degrees): the belts bend by up to 6 degrees. */
    static boolean yearShifts(double latA, double latB) {
        return Math.max(Math.abs(latA), Math.abs(latB)) > 23.5;
    }

    /** Lowland elevation e0 (m) at canonical (c, r) with the planet's relief on it. */
    private float raised(float e0, double c, double r) {
        PlanetOrogeny o = orogeny;
        if (o == null) return e0;
        return e0 <= 0f ? o.seaFloor(e0, c, r) : o.raise(e0, c, r, unit(c + shift, r));
    }

    /** How rugged the ground is meant to be at any (col, row), 0-1: lowers the temperature hint and raises its SD. */
    private float rugged(double col, double row) {
        PlanetOrogeny o = orogeny;
        if (o == null) return 0f;
        double[] cr = canon(col, row);
        return o.rugged(cr[0], cr[1], unit(cr[0] + shift, cr[1]));
    }

    /**
     * How cliffed the coast is meant to be at any (col, row), 0-1 ({@link PlanetOrogeny}: active, collision,
     * escarpment, fjord and rocky coasts): a smooth field that repeats exactly round the planet and folds over the
     * poles as the ground does. 0 without the planet's relief.
     */
    public float cliffedCoast(double col, double row) {
        PlanetOrogeny o = orogeny;
        if (o == null) return 0f;
        double[] cr = canon(col, row);
        return (float) o.cliff(cr[0], cr[1]);
    }

    /** The plates' fold belts and volcanic fields ({@link TectonicRelief}), or null without the plates. */
    public TectonicRelief.Grids tectonicGrids() {
        PlanetOrogeny o = orogeny;
        return o == null ? null : o.tectGrids;
    }

    /** How much of the planet's relief any (col, row) keeps, 0-1 (none in the polar regions, none when switched off). */
    public float reliefWeight(double col, double row) {
        PlanetOrogeny o = orogeny;
        return o == null ? 0f : (float) o.latWeight(canon(col, row)[1]);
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
        float[] c = reliefCorrection(row, col), y = yearShift(col, row);
        return new float[]{c[0] + y[0], c[1] + y[1]};
    }

    /** {@link #correction} for what carves the ground (glaciers, rivers, coasts): the climate the relief was made with. */
    float[] reliefCorrection(double row, double col) {
        float[] tg = targets(col, row);
        float rug = rugged(col, row);
        float t0 = compressT(tg[0]) - PlanetOrogeny.RUG_T * rug;
        float dT = (float) (tg[0] - response(t0));
        // the SD: the model follows its hint (r 0.96); its hint was the compressed SD at sea level
        float dS = tg[1] - (compressS(tg[1], tg[0], t0) + PlanetOrogeny.RUG_S * rug);
        return new float[]{dT, dS};
    }

    /**
     * Hint elevation (m) at any (col, row): the rank-mapped field, and on the polar continent its ice surface (and
     * ranges) compressed for the model to 400-1,700 m (the model turns high cold hints into mountains; the true
     * surface is put back after it, see {@link WorldPipeline}), with the sea under the ice shelves 300-650 m deep.
     */
    float hintElevation(double col, double row) {
        return polarElevation(col, row, true);
    }

    /** The planet's own elevation (m) at any (col, row), for the climate: the polar plateau at its true 3-4 km. */
    float trueElevation(double col, double row) {
        return polarElevation(col, row, false);
    }

    private float polarElevation(double col, double row, boolean compress) {
        double[] cr = canon(col, row);
        float f = field(cr[0], cr[1]);
        float e = raised(elevation(f), cr[0], cr[1]);
        final PolarContinent polar = polarOf(cr[1]);
        if (polar == null || Math.abs(WorldPlanet.latitudeOfRow(cr[1])) < 50) return e;
        double[] xy = polar.plane(cr[0] + shift, cr[1]);
        if (xy == null || !PolarContinent.inside(xy[0], xy[1])) return e;
        if (f > seaF) {
            double t = polar.surface(xy[0], xy[1]);
            if (compress && t > 400) t = 400 + 0.35 * (t - 400);
            return (float) Math.max(e, t);
        }
        double sh = polar.shelf(xy[0], xy[1]);
        if (sh <= 0) return e;
        double dep = -polar.shelfDepth(xy[0], xy[1]);
        return (float) (e * (1 - sh) + Math.min(e, dep) * sh);
    }

    /** Whether a row is on the side of the equator of a pole without a polar continent (rows past a pole fold back). */
    private boolean isOceanPoleSide(double row) {
        return polarOf(canon(0, row)[1]) == null;
    }

    /** Hint elevation (m) at a field value. */
    float elevation(float f) {
        return SyntheticMapFactory.interp(f, fieldQuantiles, elevTable);
    }

    /**
     * Hint elevation (m) at (col, row) for true sea-level temperature tSea: cold land on the ocean pole's side
     * (continental interiors of the boreal and tundra belts) lowered by up to a quarter, because the model lifts cold
     * hints (real-model strips 2026-12-15, without this: cold hints at 0-500 m, median 270 m, came out at 393 m).
     * With it cold ground is lifted no more than other ground (204 real coarse windows of one seed, 2026-12-23: below
     * -6 C 175 m asked for came out at 221 m and 373 m at 397 m; at 3 to 12 C 139 m at 186 m and 437 m at 463 m), so
     * steep cold coasts are the planet's own, not the model's. The land pole's ice is left as it is.
     */
    private float hintElevation(double col, double row, float tSea) {
        double[] cr = canon(col, row);
        boolean oceanPoleSide = polarOf(cr[1]) == null;
        if (!oceanPoleSide) return hintElevation(col, row);
        float e = elevation(field(cr[0], cr[1]));
        if (e <= 0f) return raised(e, cr[0], cr[1]);
        return raised((float) (e * (1 - 0.25 * smooth(3, -6, tSea))), cr[0], cr[1]);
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
                float rug = elev > 0f ? rugged(col, row) : 0f;
                float tTrue = tg[0] + lapse * Math.max(0f, elev);
                float temp = compressT(tg[0]) - PlanetOrogeny.RUG_T * rug + lapse * Math.max(0f, elev);
                temp = Math.max(-10f, Math.min(40f, temp));
                float sd = compressS(tg[1], tTrue, temp) + PlanetOrogeny.RUG_S * rug;
                float pStd = tg[3] * Math.max(0f, (185f - 0.04111f * precip) / 185f);
                out[0][r][c] = (float) (Math.signum(elev) * Math.sqrt(Math.abs(elev)));
                out[1][r][c] = temp;
                out[2][r][c] = sd;
                out[3][r][c] = precip;
                out[4][r][c] = pStd;
            }
        return out;
    }

    /** Whether the plates' ranges are the large relief of worlds made now ({@link WorldTectonics#MARGINS}). */
    boolean largeRelief() {
        return orogeny != null && orogeny.large();
    }

    /**
     * The elevation (m) of coarse cells that the plates worked out, for the terrain model to take as it is: the eroded
     * land, and the sea around it (left to itself, the model makes land of a third of the shallow sea beside mountains);
     * rows y1.. x columns x1.., row-major; NaN where there is none (polar regions, no plates).
     */
    float[] knownGround(int x1, int y1, int W, int H) {
        float[] out = new float[H * W];
        for (int r = 0; r < H; r++)
            for (int c = 0; c < W; c++) {
                double[] cr = canon(x1 + c, y1 + r);
                float e = Float.NaN;
                if (orogeny != null && orogeny.plain(cr[1])) {
                    e = hintElevation(x1 + c, y1 + r);
                    if (e > 0f && !orogeny.worked(cr[0], cr[1])) e = Float.NaN;
                }
                out[r * W + c] = e;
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
                float[] tg = targets(col, row), y = yearShift(col, row);
                float elev = isOceanPoleSide(row) ? hintElevation(col, row, tg[0]) : trueElevation(col, row);
                float lapse = Math.max(-9.8f, Math.min(-4.0f, -6.5f + 0.0015f * tg[2])) / 1000f;
                out[0][k] = elev;
                out[1][k] = tg[0] + y[0] + lapse * Math.max(0f, elev);
                out[2][k] = tg[1] + y[1];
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
        // not in the mountains
        if (orogeny != null && hintElevation(col, row) > 700f) return false;
        for (int dr = -3; dr <= 3; dr += 3)
            for (int dc = -3; dc <= 3; dc += 3)
                if (fieldAny(col + dc, row + dr) <= seaF + 0.03f) return false;
        return true;
    }

    /**
     * The polar biomes of a planet: no ice shelf on a polar sea without a polar continent (pack ice instead), and a
     * polar continent's ice biomes on a window of blocks (z rows from i1, x columns from j1; {@code scale} blocks
     * per native pixel), after the classifier: ice shelf only where the continent has a shelf (pack ice instead of
     * shelf elsewhere), ice sheet on the ice (blue ice kept), nunataks where the ground rises out of it, dry valleys
     * in the ice-free oases; the coastal fringe of the ice is ice sheet too. Ground off the ice (beyond the supercontinent's
     * ice margin, block islands, land the model adds past the coast) keeps the classifier's biome.
     */
    public void polarBiomes(short[] ids, float[] elev, int i1, int j1, int H, int W, int scale) {
        long cellB = (long) WorldPlanet.CELL_PX * scale, poleB = (long) WorldPlanet.POLE_PX * scale;
        long periodB = (long) WorldPlanet.PERIOD_PX * scale;
        double minRow = Math.abs(rowOf(50));
        short shelfId = TDBiome.ICE_SHELF.id(), meltId = TDBiome.MELT_POND_ICE_SHELF.id(), pack = TDBiome.PACK_ICE.id();
        // open seas (WorldSeaIce): the classifier's shelves are already only those an ice sheet feeds (SeaIceField),
        // so none is turned into pack ice; the continent's own shelves are added to them
        boolean openSeas = com.github.xandergos.terraindiffusionmc.world.WorldSeaIce.openSeas();
        short sheet = TDBiome.ICE_SHEET.id(), blue = TDBiome.BLUE_ICE_AREA.id(), nun = TDBiome.NUNATAKS.id();
        short dry = TDBiome.DRY_VALLEY.id();
        for (int r = 0; r < H; r++) {
            long i = i1 + r, ii = i;
            boolean mirrored = false;
            if (i > poleB) { ii = 2 * poleB - i; mirrored = true; }
            else if (i < -poleB) { ii = -2 * poleB - i; mirrored = true; }
            double row = ii / (double) cellB;
            if (Math.abs(row) < minRow) continue;
            final PolarContinent polar = polarOf(row);
            if (polar == null) {
                if (openSeas) continue;
                // an open polar sea has sea ice but no ice shelf (a shelf is the floating edge of an ice sheet)
                for (int k = r * W, k1 = k + W; k < k1; k++) if (ids[k] == shelfId || ids[k] == meltId) ids[k] = pack;
                continue;
            }
            double rho = polar.rhoOfRow(row);
            for (int c = 0; c < W; c++) {
                long jj = mirrored ? (long) j1 + c + periodB / 2 : (long) j1 + c;
                double th = polar.thetaOf(Math.floorMod(jj, periodB) / (double) cellB + shift);
                double x = rho * Math.cos(th), y = rho * Math.sin(th);
                if (!PolarContinent.inside(x, y)) continue;
                int k = r * W + c;
                short id = ids[k];
                if (elev[k] < 0) {
                    if (polar.shelf(x, y) >= 0.5) {
                        if (id != shelfId && id != meltId) ids[k] = shelfId;
                    } else if (!openSeas && (id == shelfId || id == meltId)) {
                        ids[k] = pack;
                    }
                    continue;
                }
                double free = polar.iceFree(x, y);
                if (free > 0.5) {
                    ids[k] = dry;
                    continue;
                }
                double wi = smooth(15, 50, polar.iceDistance(x, y)) * (1 - free);
                if (wi <= 0.5) {
                    // the coastal fringe keeps the model's ground, but it is still under the ice sheet's edge
                    if (polar.iceDistance(x, y) > 0.3 && id != nun) ids[k] = sheet;
                    continue;
                }
                if (elev[k] > polar.iceSurface(x, y) + 40) {
                    if (id != dry) ids[k] = nun;
                } else if (id != blue || polar.rangeBed(x, y) < polar.iceSurface(x, y) - 400) {
                    // blue ice only where the wind scours it beside the ranges
                    ids[k] = sheet;
                }
            }
        }
    }

    /** Nominal mean reach of a polar continent from its pole (cells of true distance). */
    public float poleDepthCells() {
        return (float) (Math.acos(1 - poleDepth / RC) / (Math.PI / 2) * ZP);
    }
}
