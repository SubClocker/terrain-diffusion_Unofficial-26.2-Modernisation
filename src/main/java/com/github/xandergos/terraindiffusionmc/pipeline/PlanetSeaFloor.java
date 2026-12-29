package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/**
 * The sea floor of a planet world's plates ({@link PlanetTectonics}), evaluated at any position, so that nothing in it
 * shows the 30 km grid it is built on:
 * <ul>
 *   <li><b>Age and depth.</b> The age of the crust along the plates' flow lines from segmented ridges
 *   ({@link OceanRidges}), and its depth from GDH1 (Stein and Stein 1992). Fracture zones, with their age steps,
 *   follow the flow lines (small circles about the relative Euler pole).</li>
 *   <li><b>Ridge axes</b> by spreading rate (Macdonald 1982; Small 1994): an axial high at fast ridges, a rift valley
 *   with rift mountains at slow ones, deepening towards the transforms (nodal deeps); transform valleys and fracture
 *   zone troughs.</li>
 *   <li><b>Plate boundaries</b> as smooth curves: each boundary's grid edges are smoothed along it, and the signed
 *   distance to it is a moving-least-squares fit of their tangent lines. Which plate (and so which age) a position
 *   belongs to near a boundary, and how far a position is from a trench, come from these distances.</li>
 *   <li><b>Trenches</b>: the bending of the subducting plate as a broken elastic plate (Caldwell, Haxby, Karig and
 *   Turcotte 1976; Turcotte and Schubert 2002), its flexural parameter from the elastic thickness of the plate at the
 *   trench (Watts 2001: the depth of the 450 degC isotherm).</li>
 *   <li><b>Hotspot chains</b>: discrete volcanoes along the two-stage track of the plate over the plume, spaced by the
 *   flexural wavelength of the plate at loading (ten Brink 1991; Hieronymus and Bercovici 1999), in two alternating
 *   lines on strong plumes (Loa and Kea trends), with volumes from the plume's volume flux; each volcano loads the
 *   plate (moat and arch: an elastic plate under a point load, Hertz 1884, Watts 2001), subsides with the plate
 *   (GDH1) and the decay of the swell (Sleep 1990), is worn down while above the sea and planed at sea level; a planed
 *   volcano in warm water keeps a reef at sea level (an atoll) until its plate carries it past the Darwin point
 *   (Darwin 1842; Dana; Grigg 1982), when it drowns and sinks (a guyot).</li>
 *   <li><b>Island arcs</b>: a ridge on the upper plate above the slab with volcanoes on it, irregularly spaced
 *   (clusters, pairs and gaps).</li>
 *   <li><b>Abyssal hills</b>: ridge-parallel fabric with von Karman statistics (Goff and Jordan 1988; Goff 1991),
 *   rms height and widths by spreading rate, drawn at the native scale ({@link #hills}).</li>
 * </ul>
 * Everything is a pure function of the seed and the position.
 */
final class PlanetSeaFloor implements java.io.Serializable {
    static final int G = PlanetMap.G, GW = PlanetMap.GW, GH = PlanetMap.GH, GR0 = PlanetMap.GR0, ZP = PlanetMap.ZP;
    static final int N = GW * GH;
    static final double R_KM = PlanetTectonics.R_KM, CELL_KM = PlanetTectonics.CELL_KM;

    // ---- physical constants (Watts 2001; Turcotte and Schubert 2002)
    static final double E_YOUNG = 1e11, POISSON = 0.25, GRAV = 9.81, RHO_M = 3330, RHO_W = 1030, RHO_V = 2800;
    /** Density of what fills a seamount's moat (volcanic material, sediment and water): for the axisymmetric moat. */
    static final double RHO_FILL = 2600;

    /** Depth (m, positive down) of oceanic crust of an age (Myr): GDH1, Stein and Stein (1992). */
    static double depthOfAge(double t) {
        t = Math.max(0, t);
        return t < 20 ? 2600 + 365 * Math.sqrt(t) : 5651 - 2473 * Math.exp(-0.0278 * t);
    }

    /**
     * Elastic thickness (km) of oceanic lithosphere of an age at loading (Myr): the depth of the 450 degC isotherm of a
     * cooling half-space (Watts 2001), z = 2 erfinv(450 / 1365) sqrt(kappa t), kappa = 1e-6 m2/s.
     */
    static double elasticThickness(double ageMyr) {
        return Math.max(2, Math.min(40, 3.386 * Math.sqrt(Math.max(0.5, ageMyr))));
    }

    static double rigidity(double teKm) {
        double te = teKm * 1000;
        return E_YOUNG * te * te * te / (12 * (1 - POISSON * POISSON));
    }

    /** Axisymmetric flexural parameter (km) of a plate of elastic thickness te (km) under a seamount. */
    static double flexAxi(double teKm) {
        return Math.pow(rigidity(teKm) / ((RHO_M - RHO_FILL) * GRAV), 0.25) / 1000;
    }

    /** Flexural parameter (km) of a broken plate bending into a trench, water above it. */
    static double flexTrench(double teKm) {
        return Math.pow(4 * rigidity(teKm) / ((RHO_M - RHO_W) * GRAV), 0.25) / 1000;
    }

    // ---- kei(x) / kei(0): deflection of an elastic plate under a point load (Hertz 1884; Brotchie and Silvester 1969)
    private static final double KEI_DX = 0.01;
    private static final float[] KEI = new float[801];

    static {
        for (int i = 0; i < KEI.length; i++) KEI[i] = (float) (kei(i * KEI_DX) / (-Math.PI / 4));
    }

    /** Thomson's function kei(x), from its series (Abramowitz and Stegun 9.9.12). */
    static double kei(double x) {
        if (x < 1e-9) return -Math.PI / 4;
        double y = x * x / 4, ber = 0, bei = 0, s = 0;
        double termEven = 1;                       // (x^2/4)^(2k) / ((2k)!)^2
        double psi = -0.5772156649015329;          // psi(1)
        double harm = 0;
        for (int k = 0; k < 40; k++) {
            double termOdd = termEven * y / ((2 * k + 1) * (2.0 * k + 1));   // (x^2/4)^(2k+1) / ((2k+1)!)^2
            double sg = (k & 1) == 0 ? 1 : -1;
            ber += sg * termEven;
            bei += sg * termOdd;
            // psi(2k+2) = -gamma + H(2k+1)
            double h = harm + 1.0 / (2 * k + 1);
            s += sg * (psi + h) * termOdd;
            harm = h + 1.0 / (2 * k + 2);
            termEven = termOdd * y / ((2 * k + 2) * (2.0 * k + 2));
            if (termEven < 1e-18 && k > 3) break;
        }
        return -Math.log(x / 2) * bei - Math.PI / 4 * ber + s;
    }

    /** kei(x) / kei(0): 1 under the load, 0 at x = 3.91, slightly negative (the arch) beyond, 0 past 8. */
    static double keiN(double x) {
        double f = x / KEI_DX;
        if (f >= KEI.length - 1) return 0;
        int i = (int) f;
        double a = f - i;
        return KEI[i] * (1 - a) + KEI[i + 1] * a;
    }

    // ---- volcano shape: z = h (1 - x^1.5)^1.8, x = d / r; its volume is SHAPE_V pi r^2 h
    private static final double SHAPE_A = 1.5, SHAPE_B = 1.8;
    static final double SHAPE_V;

    static {
        double s = 0;
        int n = 2000;
        for (int i = 0; i < n; i++) {
            double x = (i + 0.5) / n;
            s += 2 * x * Math.pow(1 - Math.pow(x, SHAPE_A), SHAPE_B) / n;
        }
        SHAPE_V = s;
    }

    static double shape(double x) {
        return x >= 1 ? 0 : Math.pow(1 - Math.pow(x, SHAPE_A), SHAPE_B);
    }

    // =========================================================================
    // State kept for sampling
    // =========================================================================

    final OceanRidges ridges;
    private final byte[] plateG;
    private final boolean[] contG;
    private final float[] ageG;
    private final int[] pairLo, pairHi;
    /** Cells near a plate boundary: the boundary's pair, and the signed distance (km, + on the pair's hi side). */
    private final short[] bandPair;
    private final float[] bandSd;
    /** Distance (km) from the nearest trench (+ on the subducting plate), its depth (m), flexural parameter (km),
     *  arc distance (km) and whether the upper plate there is oceanic (an island arc), 0-1. NaN where none. */
    private final float[] trD, trDt, trAl, trArc, trOce;
    /** The smooth parts of the floor (m): continental rise, swells, the volcanoes' flexure; continental crust: the floor. */
    final float[] base;

    /** Volcanoes: centre, radius (km), height now (m, above the local floor), cap (m, NaN none), kind. */
    private double[] vx = new double[0], vy = vx, vz = vx, vr = vx, vh = vx, vcap = vx, vtop = vx;
    private byte[] vkind = new byte[0];
    private final int[][] bucket = new int[N][];
    static final byte V_SEAMOUNT = 0, V_ISLAND = 1, V_ATOLL = 2, V_GUYOT = 3, V_ARC = 4;
    static final String[] V_NAMES = {"seamount", "island", "atoll", "guyot", "arc"};
    /** Volcanoes for probes: {kind, lat, lon, radius km, height m, cap m, chain, time Myr, volume km3, spacing km}. */
    final List<double[]> volcanoes = new ArrayList<>();
    /** Chains for probes: {hotspot lat, lon, buoyancy flux Mg/s, plate speed mm/yr, bend Myr, volcanoes}. */
    final List<double[]> chains = new ArrayList<>();

    // =========================================================================
    // Build
    // =========================================================================

    // (build only: released when built, so the plates' grids are not kept)
    private transient PlanetTectonics t;
    private double[] ep, en;
    private int[] ceStart, ceList;
    private int[] ePair;

    PlanetSeaFloor(PlanetTectonics t, float[] e0, float[] gT, long seed) {
        this.t = t;
        this.ridges = t.ridges;
        plateG = new byte[N];
        contG = new boolean[N];
        ageG = t.age;   // (final by now)
        for (int k = 0; k < N; k++) {
            plateG[k] = (byte) t.plate[k];
            contG[k] = t.block[k] != 0;
        }
        // ---- plate pairs, the edges round each cell, and the boundary smoothed along itself
        Map<Long, Integer> pairIdx = new HashMap<>();
        List<int[]> pairs = new ArrayList<>();
        ePair = new int[t.nEdge];
        for (int i = 0; i < t.nEdge; i++) {
            int a = t.plate[t.eA[i]], b = t.plate[t.eB[i]];
            int lo = Math.min(a, b), hi = Math.max(a, b);
            long key = ((long) lo << 32) | hi;
            Integer id = pairIdx.get(key);
            if (id == null) {
                id = pairs.size();
                pairIdx.put(key, id);
                pairs.add(new int[]{lo, hi});
            }
            ePair[i] = id;
        }
        pairLo = new int[pairs.size()];
        pairHi = new int[pairs.size()];
        for (int i = 0; i < pairs.size(); i++) {
            pairLo[i] = pairs.get(i)[0];
            pairHi[i] = pairs.get(i)[1];
        }
        int[] cnt = new int[N + 1];
        for (int i = 0; i < t.nEdge; i++) {
            cnt[t.eA[i] + 1]++;
            cnt[t.eB[i] + 1]++;
        }
        for (int k = 0; k < N; k++) cnt[k + 1] += cnt[k];
        ceStart = cnt.clone();
        ceList = new int[2 * t.nEdge];
        int[] fill = Arrays.copyOf(cnt, N);
        for (int i = 0; i < t.nEdge; i++) {
            ceList[fill[t.eA[i]]++] = i;
            ceList[fill[t.eB[i]]++] = i;
        }
        double[][] mids = new double[t.nEdge][];
        for (int i = 0; i < t.nEdge; i++) mids[i] = t.mid(i);
        ep = new double[3 * t.nEdge];
        en = new double[3 * t.nEdge];
        final double sig = 32;
        IntStream.range(0, t.nEdge).parallel().forEach(i -> {
            double sx = 0, sy = 0, sz = 0, ws = 0;
            int pi = ePair[i];
            for (int j : edgesNear(t.eA[i], 2)) {
                if (ePair[j] != pi) continue;
                double d = R_KM * chord(mids[i], mids[j]);
                if (d > 3 * sig) continue;
                double w = Math.exp(-(d / sig) * (d / sig));
                sx += w * mids[j][0];
                sy += w * mids[j][1];
                sz += w * mids[j][2];
                ws += w;
            }
            double l = Math.sqrt(sx * sx + sy * sy + sz * sz);
            ep[3 * i] = sx / l;
            ep[3 * i + 1] = sy / l;
            ep[3 * i + 2] = sz / l;
            double sg = t.plate[t.eA[i]] == pairLo[pi] ? 1 : -1;
            for (int q = 0; q < 3; q++) en[3 * i + q] = sg * t.eN[3 * i + q];
        });

        // ---- the band along every boundary: which pair, and the signed distance from it
        bandPair = new short[N];
        bandSd = new float[N];
        Arrays.fill(bandPair, (short) -1);
        IntStream.range(0, N).parallel().forEach(k -> {
            int[] near = edgesNear(k, 2);
            if (near.length == 0) return;
            double[] x = t.vec(k);
            int best = -1;
            double bd = Double.MAX_VALUE;
            for (int j : near) {
                double d = chordTo(x, ep, j);
                if (d < bd) {
                    bd = d;
                    best = j;
                }
            }
            if (bd * R_KM > 95) return;
            int pi = ePair[best];
            double sd = mls(x, edgesNear(k, 3), pi, false);
            if (Double.isNaN(sd)) return;
            bandPair[k] = (short) pi;
            bandSd[k] = (float) sd;
        });

        // ---- trenches: distance, depth, flexural parameter, arc
        trD = new float[N];
        trDt = new float[N];
        trAl = new float[N];
        trArc = new float[N];
        trOce = new float[N];
        trenches();

        // ---- hotspot chains, island arcs
        SplittableRandom rnd = new SplittableRandom(seed ^ 0x5EAF100DL);
        float[] flex = new float[N], swell = new float[N];
        List<double[]> vol = new ArrayList<>();
        hotspotChains(rnd, gT, flex, swell, vol);
        islandArcs(rnd, vol);

        // ---- the smooth floor
        base = new float[N];
        float[] dBlock = t.distanceFrom(k -> t.block[k] != 0);
        for (int k = 0; k < N; k++) {
            if (contG[k]) {
                base[k] = Math.min(e0[k], -200f);
                continue;
            }
            // the continental rise: sediment off the margins
            base[k] = (float) (1100 * Math.exp(-dBlock[k] / 280) + swell[k] - flex[k]);
        }
        setVolcanoes(vol);
        this.t = null;
        ep = en = null;
        ceStart = ceList = ePair = null;
    }

    private static double chord(double[] a, double[] b) {
        double dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double chordTo(double[] x, double[] p, int j) {
        double dx = x[0] - p[3 * j], dy = x[1] - p[3 * j + 1], dz = x[2] - p[3 * j + 2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** Edges incident to the cells within +-r cells of cell k (east-west r widened towards the poles). */
    private int[] edgesNear(int k, int r) {
        int g = k / GW, c = k % GW;
        int rc = (int) Math.min(GW / 4, Math.ceil(r / Math.max(0.05, t.cosLat[g])));
        int n = 0;
        for (int gg = Math.max(0, g - r); gg <= Math.min(GH - 1, g + r); gg++)
            for (int cc = c - rc; cc <= c + rc; cc++) {
                int q = gg * GW + Math.floorMod(cc, GW);
                n += ceStart[q + 1] - ceStart[q];
            }
        if (n == 0) return new int[0];
        int[] out = new int[n];
        int m = 0;
        for (int gg = Math.max(0, g - r); gg <= Math.min(GH - 1, g + r); gg++)
            for (int cc = c - rc; cc <= c + rc; cc++) {
                int q = gg * GW + Math.floorMod(cc, GW);
                for (int s = ceStart[q]; s < ceStart[q + 1]; s++) out[m++] = ceList[s];
            }
        return out;
    }

    /**
     * Signed distance (km, + on the pair's hi side) from the boundary of pair {@code pi} near x: the tangent lines of
     * the boundary's smoothed edges, weighted by how far along the boundary each is from x (moving least squares).
     */
    private double mls(double[] x, int[] cand, int pi, boolean subductionOnly) {
        double sw = 0, sd = 0;
        final double sig = 38;
        for (int j : cand) {
            if (ePair[j] != pi || subductionOnly && !t.subduction(j)) continue;
            double dx = (x[0] - ep[3 * j]) * R_KM, dy = (x[1] - ep[3 * j + 1]) * R_KM, dz = (x[2] - ep[3 * j + 2]) * R_KM;
            double nd = dx * en[3 * j] + dy * en[3 * j + 1] + dz * en[3 * j + 2];
            double tx = dx - nd * en[3 * j], ty = dy - nd * en[3 * j + 1], tz = dz - nd * en[3 * j + 2];
            double tan2 = tx * tx + ty * ty + tz * tz;
            double w = Math.exp(-tan2 / (sig * sig)) + 1e-12 * Math.exp(-tan2 / (1e6));
            sw += w;
            sd += w * nd;
        }
        return sw > 0 ? sd / sw : Double.NaN;
    }

    // =========================================================================
    // Trenches
    // =========================================================================

    private void trenches() {
        int ne = t.nEdge;
        float[] eDt = new float[ne], eAl = new float[ne], along = new float[ne];
        // (worlds made before the large relief have their trenches and arcs at full size up to their ends)
        if (t.margins) along = alongTrench();
        else Arrays.fill(along, 1f);
        final float[] grown = along;
        for (int i = 0; i < ne; i++) {
            if (!t.subduction(i) || t.eUpper[i] < 0) continue;
            int low = t.eUpper[i] == t.eA[i] ? t.eB[i] : t.eA[i];
            double ageLow = t.block[low] != 0 ? 80 : Math.max(5, t.age[low]);
            double g = Math.min(1.4, Math.max(0.4, t.eConv[i] / 60));
            // deeper on older, faster slabs
            eDt[i] = (float) (2600 * g * (0.75 + 0.25 * Math.min(1, ageLow / 100)) * grown[i]);
            eAl[i] = (float) flexTrench(elasticThickness(ageLow));
        }
        Arrays.fill(trD, Float.NaN);
        float[][] carry = new float[4][N];
        float[] w = new float[N];
        IntStream.range(0, N).parallel().forEach(k -> {
            double bestAbs = Double.MAX_VALUE, bestD = Double.NaN;
            int bestE = -1;
            double bestUp = 0;
            double[] x = t.vec(k);
            for (int side = 0; side < 2; side++) {
                int e = side == 0 ? t.sLow[k] : t.sSub[k];
                float dd = side == 0 ? t.dLow[k] : t.dSub[k];
                if (e < 0 || dd > 720 || !t.subduction(e) || t.eUpper[e] < 0) continue;
                // (a plate that carries a continent far behind the trench has an island arc too: the Marianas)
                double upperOce = !t.plates.get(t.plate[t.eUpper[e]]).continental ? 1 : t.margins ? PlanetTectonics.smooth(700, 1000, t.eLand[e]) : 0;
                if (side == 1 && dd > 140 && upperOce <= 0) continue;
                int pi = ePair[e];
                double sd = mls(x, edgesNear(t.eA[e], 5), pi, true);
                if (Double.isNaN(sd)) continue;
                int low = t.eUpper[e] == t.eA[e] ? t.eB[e] : t.eA[e];
                double td = t.plate[low] == pairHi[pi] ? sd : -sd;
                if (Math.abs(td) < bestAbs) {
                    bestAbs = Math.abs(td);
                    bestD = td;
                    bestE = e;
                    bestUp = upperOce;
                }
            }
            if (bestE < 0) return;
            trD[k] = (float) bestD;
            w[k] = 1;
            carry[0][k] = eDt[bestE];
            carry[1][k] = eAl[bestE];
            carry[2][k] = t.eArc[bestE];
            carry[3][k] = (float) (bestUp * grown[bestE]);
        });
        // the trench's numbers smoothed along it (they come from the edge each cell happened to reach)
        float[] ws = w.clone();
        PlanetMap.blur(ws, 3, 3);
        for (float[] f : carry) PlanetMap.blur(f, 3, 3);
        for (int k = 0; k < N; k++) {
            if (Float.isNaN(trD[k]) || ws[k] < 1e-4f) {
                trD[k] = trDt[k] = trAl[k] = trArc[k] = trOce[k] = Float.NaN;
                continue;
            }
            float inv = 1f / ws[k];
            trDt[k] = carry[0][k] * inv;
            trAl[k] = Math.max(20f, carry[1][k] * inv);
            trArc[k] = carry[2][k] * inv;
            trOce[k] = carry[3][k] * inv;
        }
    }

    /** Reach (km) over which a trench and its island arc die out along the plate boundary. */
    private static final double TRENCH_END_KM = 400;

    /**
     * How fully a trench and its arc are grown at each subduction edge (0-1): they die out towards the ends of the
     * subduction zone, and one of less than some 500 km has hardly an arc. Measured by the mean place and the spread of
     * the subduction edges within {@link #TRENCH_END_KM} (weights 1 - (s/R)^2): along a long trench the mean place is
     * the edge itself and the spread 0.447 R, at an end the mean lies 0.375 R off.
     */
    private float[] alongTrench() {
        int ne = t.nEdge, n = 0;
        int[] sub = new int[ne];
        double[][] m = new double[ne][];
        for (int i = 0; i < ne; i++) if (t.subduction(i) && t.eUpper[i] >= 0) {
            m[n] = t.mid(i);
            sub[n++] = i;
        }
        final int cnt = n;
        float[] out = new float[ne];
        double r2 = TRENCH_END_KM / PlanetTectonics.R_KM * (TRENCH_END_KM / PlanetTectonics.R_KM);
        IntStream.range(0, cnt).parallel().forEach(a -> {
            double[] p = m[a];
            double ws = 0, x = 0, y = 0, z = 0, q = 0;
            for (int b = 0; b < cnt; b++) {
                double dx = m[b][0] - p[0], dy = m[b][1] - p[1], dz = m[b][2] - p[2], d2 = dx * dx + dy * dy + dz * dz;
                if (d2 >= r2) continue;
                double w = 1 - d2 / r2;
                ws += w;
                x += w * dx;
                y += w * dy;
                z += w * dz;
                q += w * d2;
            }
            double off2 = (x * x + y * y + z * z) / (ws * ws), var = Math.max(0, q / ws - off2);
            out[sub[a]] = (float) (PlanetTectonics.smooth(0.34, 0.1, Math.sqrt(off2 / r2))
                    * PlanetTectonics.smooth(0.3, 0.8, Math.sqrt(var / r2) / 0.447));
        });
        return out;
    }

    /** Relief (m) of a trench at distance x (km, + on the subducting plate): the broken plate's flexure, the inner wall. */
    static double trench(double x, double depth, double alpha) {
        if (x >= 0) {
            double s = x / alpha;
            return s > 9 ? 0 : -depth * Math.exp(-s) * Math.cos(s);
        }
        return -depth * Math.exp(-(x / 45) * (x / 45));
    }

    // =========================================================================
    // Hotspot chains
    // =========================================================================

    private void hotspotChains(SplittableRandom rnd, float[] gT, float[] flex, float[] swell, List<double[]> vol) {
        List<double[]> made = new ArrayList<>();   // per volcano: {x,y,z, r, h, V, t, ageLoad, l, chain, kind, cap, spacing}
        List<double[][]> tracks = new ArrayList<>();
        List<double[]> chainInfo = new ArrayList<>();
        int ci = -1;
        for (int hi = 0; hi < t.hot.size(); hi++) {
            double[] h = t.hot.get(hi);
            SplittableRandom r = new SplittableRandom(rnd.nextLong());
            // buoyancy flux (Mg/s): Sleep (1990)'s oceanic hotspots, mostly 1-3, Hawaii 8.7
            double bFlux = Math.max(0.3, Math.min(9, Math.exp(Math.log(1.5) + 0.7 * gauss(r)) * h[4]));
            if (h[3] != 0) continue;
            int k0 = PlanetTectonics.cellOf(h);
            int p = t.plate[k0];
            if (t.block[k0] != 0) continue;
            ci++;
            double[] vel = t.velocity(p, h);
            double v0 = Math.max(8, Math.sqrt(PlanetTectonics.dot(vel, vel)));   // km/Myr
            // the volume flux (km3/Myr) of the plume, varying over 10-30 Myr (Van Ark and Lin 2004 found it varied
            // two- to threefold along the Hawaiian-Emperor chain)
            double q0 = 1500 * bFlux;
            double[] per = {8 + 6 * r.nextDouble(), 15 + 8 * r.nextDouble(), 26 + 10 * r.nextDouble()}, pha = {r.nextDouble(), r.nextDouble(), r.nextDouble()};
            boolean dual = bFlux >= 2.5;
            int lineSide = r.nextBoolean() ? 1 : -1;
            // the track, every half Myr, from 8 Myr ahead of the plume to the end of the chain
            List<double[]> trk = new ArrayList<>();
            for (double tt = -8; tt <= 120; tt += 0.5) {
                double[] q = t.track(p, h, tt);
                int kq = PlanetTectonics.cellOf(q);
                if (tt > 0 && (t.plate[kq] != p || t.block[kq] != 0 || tt > t.age[kq] + 3)) break;
                trk.add(new double[]{q[0], q[1], q[2], tt});
            }
            tracks.add(trk.toArray(new double[0][]));
            double tm = 0, sPrev = 0;
            int nv = 0;
            double lastSpacing = 0;
            while (tm < 120) {
                double[] c = t.track(p, h, tm);
                int kc = PlanetTectonics.cellOf(c);
                if (t.plate[kc] != p || t.block[kc] != 0 || tm > t.age[kc] + 3) break;
                double ageLoad = Math.max(1, t.age[kc] - tm);
                double te = elasticThickness(ageLoad), l = flexAxi(te);
                // spacing: a fraction of the flexural parameter at loading (ten Brink 1991; Hieronymus and Bercovici
                // 1999), irregular
                double mu = 0.6 * l;
                double spacing = mu * gammaSample(r, 1 / (0.4 * 0.4));
                // the speed of the plate here at that time (the track's own rate)
                double[] c2 = t.track(p, h, tm + 0.2);
                double vk = Math.max(5, R_KM * Math.acos(Math.max(-1, Math.min(1, PlanetTectonics.dot(c, c2)))) / 0.2);
                double dt = spacing / vk;
                double nt = 0;
                for (int j = 0; j < 3; j++) nt += Math.sin(2 * Math.PI * (tm / per[j] + pha[j]));
                double qf = q0 * Math.exp(0.45 * nt * Math.sqrt(2.0 / 3) - 0.1);
                double vVol = qf * Math.max(0.15, dt) * Math.exp(0.6 * gauss(r));
                // lateral place: two alternating lines on a strong plume (Loa and Kea), one wandering line otherwise
                double lat;
                if (dual) {
                    if (r.nextDouble() < 0.8) lineSide = -lineSide;
                    lat = lineSide * 0.3 * mu + 0.08 * mu * gauss(r);
                } else lat = 0.2 * mu * gauss(r);
                double[] dir = {c2[0] - c[0], c2[1] - c[1], c2[2] - c[2]};
                double[] nrm = PlanetTectonics.cross(c, dir);
                double nl = Math.sqrt(PlanetTectonics.dot(nrm, nrm));
                double[] pos = c;
                if (nl > 1e-12) {
                    double a = lat / R_KM;
                    pos = new double[]{c[0] * Math.cos(a) + nrm[0] / nl * Math.sin(a), c[1] * Math.cos(a) + nrm[1] / nl * Math.sin(a),
                            c[2] * Math.cos(a) + nrm[2] / nl * Math.sin(a)};
                }
                double kap = 0.2 - 0.04 * PlanetTectonics.smooth(500, 20000, vVol);
                double rad = Math.cbrt(vVol / (Math.PI * SHAPE_V * kap));
                made.add(new double[]{pos[0], pos[1], pos[2], rad, kap * rad * 1000, vVol, tm, ageLoad, l, ci, 0, 0, lastSpacing, hi, p});
                lastSpacing = spacing;
                nv++;
                tm += dt;
            }
            chainInfo.add(new double[]{Math.toDegrees(Math.asin(h[2])), Math.toDegrees(Math.atan2(h[1], h[0])), bFlux, v0,
                    t.bendT[p], nv, hi, p});
            // the swell (Sleep 1990): cross-section B / (drho v), as wide as the plume is strong, decaying with the
            // time since the plate passed over the plume
            double vMs = v0 * 1e-3 / 3.156e7;
            double area = bFlux * 1000 / ((RHO_M - RHO_W) * vMs);
            double sigN = Math.max(150, Math.min(450, 200 * Math.sqrt(bFlux / 1.5)));
            double e0 = Math.min(1500, area / (sigN * 1000 * Math.sqrt(Math.PI)));
            swellE0.add(e0);
            double[][] tr = tracks.get(tracks.size() - 1);
            if (tr.length == 0) continue;
            float[] sw = new float[N];
            for (double[] q : tr) {
                t.near(q, 2.6 * sigN, (k, d) -> {
                    if (t.block[k] != 0) return;
                    // (the nearest track point wins: its time and its distance)
                    double f = q[3] < 0 ? Math.exp(-(q[3] * v0 / 250) * (q[3] * v0 / 250)) : Math.exp(-q[3] / 18);
                    double val = e0 * f * Math.exp(-(d / sigN) * (d / sigN));
                    if (val > sw[k]) sw[k] = (float) val;
                });
            }
            for (int k = 0; k < N; k++) swell[k] = Math.max(swell[k], sw[k]);
        }
        // ---- flexure: each volcano loads the plate (axisymmetric, from its flexural parameter at loading)
        for (double[] m : made) {
            double vVol = m[5], l = m[8];
            double te = elasticThickness(m[7]);
            double pLoad = (RHO_V - RHO_W) * GRAV * vVol * 1e9;
            double w0 = pLoad * (l * 1000) * (l * 1000) / (8 * rigidity(te));
            double rs = 0.5 * m[3];
            double cen = keiN(rs / l);
            m[11] = w0 * cen;     // its own deflection under its centre
            double[] c = {m[0], m[1], m[2]};
            t.near(c, 6 * l, (k, d) -> {
                if (t.block[k] != 0) return;
                flex[k] += (float) (w0 * keiN(Math.sqrt(d * d + rs * rs) / l));
            });
        }
        // ---- subsidence, erosion, reefs: each volcano's summit through time
        for (double[] m : made) {
            double[] c = {m[0], m[1], m[2]};
            int kc = PlanetTectonics.cellOf(c);
            int p = (int) m[14];
            double[] h = t.hot.get((int) m[13]);
            double tm = m[6], ageLoad = m[7], hgt = m[4];
            double e0s = swellE0.get((int) m[9]);
            double flexNow = flex[kc];
            double others = Math.max(0, flexNow - m[11]);
            double fForm = -depthOfAge(ageLoad) + e0s - m[11];
            double level = fForm + hgt;
            byte kind = level > 0 ? V_ISLAND : V_SEAMOUNT;
            double sub0 = 0;
            double step = 0.25;
            for (double tau = step; tau <= tm + 1e-9; tau += step) {
                double sub = depthOfAge(ageLoad + tau) - depthOfAge(ageLoad) + e0s * (1 - Math.exp(-tau / 18))
                        + others * (1 - Math.exp(-tau / 1.5));
                double dd = sub - sub0;
                sub0 = sub;
                // where it is then: the hotspot's track at the volcano's age, taken back by the time since
                double[] then = t.trackBack(p, c, tm - tau);
                double sst = gT[PlanetTectonics.cellOf(then)];
                boolean warm = sst >= REEF_T;
                if (kind == V_ISLAND) {
                    level -= dd;
                    if (level > 0) level -= level * (1 - Math.exp(-step / 6));   // worn down above the sea
                    if (level <= 40) {
                        kind = warm ? V_ATOLL : V_GUYOT;   // planed at sea level
                        level = 0;
                    }
                } else if (kind == V_ATOLL) {
                    if (!warm) kind = V_GUYOT;           // past the Darwin point: the reef drowns
                    else level = 0;
                    if (kind == V_GUYOT) level -= dd;
                } else level -= dd;
            }
            // the floor it stands on now, and what stands above it
            double fNow = -depthOfAge(t.age[kc]) + swellAt(swell, c) - flexNow;
            double cap = Double.NaN, hNow = hgt, top = Double.NaN;
            if (kind == V_ISLAND || kind == V_SEAMOUNT) hNow = Math.max(0.3 * hgt, Math.min(hgt, level - fNow));
            else {
                cap = Math.max(fNow + 0.3 * hgt, level);
                if (kind == V_ATOLL) cap = 0;
                double xr = Math.max(0, (fNow + hgt - cap) / hgt);   // shape(x) = 1 - xr at the planed edge
                top = m[3] * Math.pow(Math.max(0, 1 - Math.pow(Math.max(0, 1 - xr), 1 / SHAPE_B)), 1 / SHAPE_A);
            }
            vol.add(new double[]{c[0], c[1], c[2], m[3], hNow, cap, kind, top});
            volcanoes.add(new double[]{kind, Math.toDegrees(Math.asin(c[2])), Math.toDegrees(Math.atan2(c[1], c[0])), m[3],
                    kind == V_GUYOT || kind == V_ATOLL ? cap : fNow + hNow, cap, m[9], tm, m[5], m[12], hgt});
        }
        chains.addAll(chainInfo);
    }

    /** Reefs keep up with subsidence where the sea's annual mean temperature is at least this (degC): the Darwin point. */
    static final double REEF_T = 20.5;
    private final List<Double> swellE0 = new ArrayList<>();

    /** One hotspot volcano as the reef rule needs it: millions of years, metres, km; {@code pressed}: how far its neighbours' weight has pressed it down. */
    record Life(int chain, double lat, double lon, double age, double plateAtBirth, double radius, double height, double swell, double pressed, double birth) {
    }

    /** The lives of {@link #volcanoes}, null for an arc's: what they were made with, worked out again from what is kept. */
    Life[] lives() {
        Life[] out = new Life[volcanoes.size()];
        double[][] at = new double[out.length][];
        double[] w0 = new double[out.length], l = new double[out.length];
        for (int i = 0; i < out.length; i++) {
            double[] v = volcanoes.get(i);
            if ((int) v[0] == V_ARC) continue;
            double la = Math.toRadians(v[1]), lo = Math.toRadians(v[2]);
            at[i] = new double[]{Math.cos(la) * Math.cos(lo), Math.cos(la) * Math.sin(lo), Math.sin(la)};
            double te = elasticThickness(Math.max(1, ageG[PlanetTectonics.cellOf(at[i])] - v[7]));
            l[i] = flexAxi(te);
            w0[i] = (RHO_V - RHO_W) * GRAV * v[8] * 1e9 * (l[i] * 1000) * (l[i] * 1000) / (8 * rigidity(te));
        }
        for (int i = 0; i < out.length; i++) {
            if (at[i] == null) continue;
            double[] v = volcanoes.get(i);
            int cell = PlanetTectonics.cellOf(at[i]);
            double[] c = PlanetMap.unitOf(cell % GW * G, GR0 + cell / GW * G);
            double sum = 0;
            for (int k = 0; k < out.length; k++) {
                if (at[k] == null) continue;
                double d = R_KM * Math.acos(Math.max(-1, Math.min(1, at[k][0] * c[0] + at[k][1] * c[1] + at[k][2] * c[2])));
                double r = volcanoes.get(k)[3];
                if (d <= 6 * l[k]) sum += w0[k] * keiN(Math.sqrt(d * d + .25 * r * r) / l[k]);
            }
            double plate = Math.max(1, ageG[cell] - v[7]), swell = swellE0.get((int) v[6]), own = w0[i] * keiN(.5 * v[3] / l[i]);
            out[i] = new Life((int) v[6], v[1], v[2], v[7], plate, v[3], v[10], swell, Math.max(0, sum - own), swell - depthOfAge(plate) - own + v[10]);
        }
        return out;
    }

    /** In worlds with {@link Reefs}: how far (m) under the sea the summit lies that carries a ring, NaN for every other volcano; else null. */
    transient volatile float[] ringed;

    private static double swellAt(float[] s, double[] c) {
        return s[PlanetTectonics.cellOf(c)];
    }

    // =========================================================================
    // Island arcs
    // =========================================================================

    private void islandArcs(SplittableRandom rnd, List<double[]> vol) {
        // candidates: the arc line on oceanic upper plates, where the slab is about 100 km deep
        List<Integer> cand = new ArrayList<>();
        for (int k = 0; k < N; k++) {
            if (Float.isNaN(trD[k]) || trOce[k] < 0.5 || contG[k] || trD[k] > 0) continue;
            if (Math.abs(-trD[k] - trArc[k]) < 22) cand.add(k);
        }
        List<double[]> pts = arcCluster(cand, rnd, k -> t.vec(k), k -> {
            // along the arc: across the gradient of the distance from the trench
            int g = k / GW, c = k % GW;
            float e = trD[g * GW + (c + 1) % GW], w = trD[g * GW + (c + GW - 1) % GW];
            float s = g < GH - 1 ? trD[k + GW] : Float.NaN, n = g > 0 ? trD[k - GW] : Float.NaN;
            double gx = Float.isNaN(e) || Float.isNaN(w) ? 0 : (e - w) / t.dxRow[g];
            double gy = Float.isNaN(s) || Float.isNaN(n) ? 0 : (n - s) / CELL_KM;
            return new double[]{gx, gy};
        }, 60, 25);
        for (double[] q : pts) {
            double v = Math.exp(Math.log(350) + 0.8 * gauss(rnd));   // km3
            double kap = 0.22;
            double rad = Math.max(6, Math.cbrt(v / (Math.PI * SHAPE_V * kap)));
            vol.add(new double[]{q[0], q[1], q[2], rad, kap * rad * 1000, Double.NaN, V_ARC, Double.NaN});
            volcanoes.add(new double[]{V_ARC, Math.toDegrees(Math.asin(q[2])), Math.toDegrees(Math.atan2(q[1], q[0])), rad,
                    kap * rad * 1000, Double.NaN, -1, 0, v, 0, kap * rad * 1000});
        }
    }

    interface CellVec {
        double[] at(int k);
    }

    interface CellGrad {
        double[] at(int k);
    }

    /**
     * Volcanoes of a volcanic arc on the candidate cells (a band along the arc): irregular, as real arcs are (de
     * Bremaeker, Huchon and Le Pichon 1984; Andes and Cascades: means of 50-70 km between neighbours with a wide
     * spread): clusters of one to four volcanoes, their centres a hard-core process along the band, the members of a
     * cluster 12-40 km apart along the arc. {@code mean} is the mean spacing aimed at (km), {@code jit} the scatter
     * across the arc (km).
     */
    static List<double[]> arcCluster(List<Integer> cand, SplittableRandom rnd, CellVec vec, CellGrad grad, double mean, double jit) {
        List<double[]> pts = new ArrayList<>();
        List<double[]> centres = new ArrayList<>();
        // shuffle
        Integer[] order = cand.toArray(new Integer[0]);
        for (int i = order.length - 1; i > 0; i--) {
            int j = rnd.nextInt(i + 1);
            Integer x = order[i];
            order[i] = order[j];
            order[j] = x;
        }
        // cluster sizes 1-4 (mean 2), centres at least 1.2-2.6 x the mean spacing apart x the mean size
        for (int k : order) {
            double[] c = vec.at(k);
            int size = 1 + (rnd.nextDouble() < 0.55 ? 1 : 0) + (rnd.nextDouble() < 0.3 ? 1 : 0) + (rnd.nextDouble() < 0.12 ? 1 : 0);
            double hard = mean * (0.9 + 0.35 * size) * (0.8 + 0.8 * rnd.nextDouble());
            boolean ok = true;
            for (double[] q : centres)
                if (R_KM * Math.acos(Math.max(-1, Math.min(1, q[0] * c[0] + q[1] * c[1] + q[2] * c[2]))) < 0.5 * (hard + q[3])) {
                    ok = false;
                    break;
                }
            if (!ok) continue;
            centres.add(new double[]{c[0], c[1], c[2], hard});
            double[] gr = grad.at(k);
            double[] north = PlanetOrogeny.northAt(c);
            // along-arc direction: across the gradient (east = north x up)
            double[] east = PlanetTectonics.cross(north, c);
            double gx = gr[0], gy = gr[1], gl = Math.hypot(gx, gy);
            double ax, ay;
            if (gl < 1e-9) {
                double a = 2 * Math.PI * rnd.nextDouble();
                ax = Math.cos(a);
                ay = Math.sin(a);
            } else {
                ax = -gy / gl;
                ay = gx / gl;
            }
            double[] along = {ax * east[0] + ay * north[0], ax * east[1] + ay * north[1], ax * east[2] + ay * north[2]};
            double[] across = {gx / Math.max(1e-9, gl) * east[0] + gy / Math.max(1e-9, gl) * north[0],
                    gx / Math.max(1e-9, gl) * east[1] + gy / Math.max(1e-9, gl) * north[1],
                    gx / Math.max(1e-9, gl) * east[2] + gy / Math.max(1e-9, gl) * north[2]};
            double s = -0.5 * (size - 1) * 26;
            for (int m = 0; m < size; m++) {
                double sa = s + (rnd.nextDouble() - 0.5) * 10, sc = jit * gauss(rnd) * 0.6;
                double[] q = move(c, along, sa);
                q = move(q, across, sc);
                pts.add(q);
                s += 12 + 28 * rnd.nextDouble();
            }
        }
        return pts;
    }

    private static double[] move(double[] p, double[] dir, double km) {
        double a = km / R_KM;
        double[] q = {p[0] * Math.cos(a) + dir[0] * Math.sin(a), p[1] * Math.cos(a) + dir[1] * Math.sin(a), p[2] * Math.cos(a) + dir[2] * Math.sin(a)};
        double l = Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2]);
        return new double[]{q[0] / l, q[1] / l, q[2] / l};
    }

    private static double gauss(SplittableRandom r) {
        return Math.sqrt(-2 * Math.log(1 - r.nextDouble())) * Math.cos(2 * Math.PI * r.nextDouble());
    }

    /** Gamma(shape k, scale 1/k): mean 1 (Marsaglia and Tsang 2000). */
    static double gammaSample(SplittableRandom r, double k) {
        double d = k - 1.0 / 3, c = 1 / Math.sqrt(9 * d);
        while (true) {
            double x = gauss(r), v = 1 + c * x;
            if (v <= 0) continue;
            v = v * v * v;
            double u = r.nextDouble();
            if (Math.log(u) < 0.5 * x * x + d - d * v + d * Math.log(v)) return d * v / k;
        }
    }

    private void setVolcanoes(List<double[]> vol) {
        int n = vol.size();
        vx = new double[n];
        vy = new double[n];
        vz = new double[n];
        vr = new double[n];
        vh = new double[n];
        vcap = new double[n];
        vtop = new double[n];
        vkind = new byte[n];
        List<List<Integer>> b = new ArrayList<>(N);
        for (int k = 0; k < N; k++) b.add(null);
        for (int i = 0; i < n; i++) {
            double[] q = vol.get(i);
            vx[i] = q[0];
            vy[i] = q[1];
            vz[i] = q[2];
            vr[i] = q[3];
            vh[i] = q[4];
            vcap[i] = q[5];
            vkind[i] = (byte) q[6];
            vtop[i] = q[7];
            final int ii = i;
            t.near(new double[]{q[0], q[1], q[2]}, q[3] + 0.75 * CELL_KM, (k, d) -> {
                if (b.get(k) == null) b.set(k, new ArrayList<>(2));
                b.get(k).add(ii);
            });
        }
        for (int k = 0; k < N; k++) {
            List<Integer> l = b.get(k);
            if (l == null) continue;
            bucket[k] = l.stream().mapToInt(Integer::intValue).toArray();
        }
    }

    // =========================================================================
    // Sampling
    // =========================================================================

    /** The sea floor (m) at canonical (col, row). */
    float at(double col, double row) {
        return (float) at(col, row, null);
    }

    /** As {@link #at(double, double)}, and the ridge it found (null: not wanted). */
    double at(double col, double row, OceanRidges.Info info) {
        double rr = Math.max(-ZP, Math.min(ZP, row));
        double[] x = PlanetMap.unitOf(col, rr);
        double gx = col / G, gy = (rr - GR0) / G;
        int x0 = (int) Math.floor(gx), y0 = (int) Math.floor(gy);
        double fx = gx - x0, fy = gy - y0;
        y0 = Math.max(0, Math.min(GH - 2, y0));
        int xa = Math.floorMod(x0, GW), xb = Math.floorMod(x0 + 1, GW);
        int[] ck = {y0 * GW + xa, y0 * GW + xb, (y0 + 1) * GW + xa, (y0 + 1) * GW + xb};
        double[] cw = {(1 - fx) * (1 - fy), fx * (1 - fy), (1 - fx) * fy, fx * fy};
        int plate = plateAt(ck, cw);
        // ---- oceanic share of the corners; continental corners keep their own floor
        double wo = 0, cont = 0;
        for (int i = 0; i < 4; i++) {
            if (contG[ck[i]]) cont += cw[i] * base[ck[i]];
            else wo += cw[i];
        }
        if (wo <= 1e-6) {
            if (info != null) info.ridge = -1;
            return cont + volcanoesAt(x, cont, ck, cw);
        }
        // ---- age: spread from the plate's ridge, offset by the ridge segments
        OceanRidges.Info in = info != null ? info : new OceanRidges.Info();
        double age = ageAt(x, ck, cw, plate, in);
        age = Math.min(200, age);
        double z = -depthOfAge(age);
        double bs = 0;
        for (int i = 0; i < 4; i++) if (!contG[ck[i]]) bs += cw[i] * base[ck[i]];
        z += bs / wo;
        // ---- trench, island arc
        double tw = 0, td = 0, tdt = 0, tal = 0, tarc = 0, toc = 0;
        for (int i = 0; i < 4; i++) {
            int k = ck[i];
            if (Float.isNaN(trD[k])) continue;
            tw += cw[i];
            td += cw[i] * trD[k];
            tdt += cw[i] * trDt[k];
            tal += cw[i] * trAl[k];
            tarc += cw[i] * trArc[k];
            toc += cw[i] * trOce[k];
        }
        if (tw > 0.05) {
            td /= tw;
            double fade = Math.min(1, tw / 0.5);
            z += fade * trench(td, tdt / tw, tal / tw);
            double oc = toc / tw;
            if (oc > 0 && td < 0) {
                double da = tarc / tw, d = -td;
                double ridge = Math.exp(-((d - da) / 70) * ((d - da) / 70));
                z = Math.max(z, z + fade * oc * (-3600 + 2400 * ridge - z) * Math.min(1, ridge * 3));
            }
        }
        // ---- ridge axis, transforms and fracture zones
        if (in.ridge >= 0) z += axis(in) + fractureZone(in);
        double zo = z;
        double out = (wo * zo + cont);
        return out + volcanoesAt(x, out, ck, cw);
    }


    /** The plate at a position from its four grid corners: the boundary's signed distance near one, else the nearest cell's. */
    private int plateAt(int[] ck, double[] cw) {
        int bp = -1;
        double bw = 0;
        for (int i = 0; i < 4; i++) {
            int p = bandPair[ck[i]];
            if (p < 0) continue;
            double w = 0;
            for (int j = 0; j < 4; j++) if (bandPair[ck[j]] == p) w += cw[j];
            if (w > bw) {
                bw = w;
                bp = p;
            }
        }
        if (bp >= 0 && bw > 0.2) {
            double sd = 0;
            for (int j = 0; j < 4; j++) if (bandPair[ck[j]] == bp) sd += cw[j] * bandSd[ck[j]];
            return sd / bw > 0 ? pairHi[bp] : pairLo[bp];
        } else {
            int best = 0;
            for (int i = 1; i < 4; i++) if (cw[i] > cw[best]) best = i;
            return plateG[ck[best]];
        }
    }

    /**
     * The ridge a position's crust came from (null if none: {@code in.ridge} -1), as {@link #at} finds it, without the
     * rest of the floor: for the abyssal hills at the native scale.
     */
    void ridgeAt(double col, double row, OceanRidges.Info in) {
        in.ridge = -1;
        if (ridges == null) return;
        double rr = Math.max(-ZP, Math.min(ZP, row));
        double gx = col / G, gy = (rr - GR0) / G;
        int x0 = (int) Math.floor(gx), y0 = (int) Math.floor(gy);
        double fx = gx - x0, fy = gy - y0;
        y0 = Math.max(0, Math.min(GH - 2, y0));
        int xa = Math.floorMod(x0, GW), xb = Math.floorMod(x0 + 1, GW);
        int[] ck = {y0 * GW + xa, y0 * GW + xb, (y0 + 1) * GW + xa, (y0 + 1) * GW + xb};
        double[] cw = {(1 - fx) * (1 - fy), fx * (1 - fy), (1 - fx) * fy, fx * fy};
        boolean anyOcean = false;
        for (int k : ck) anyOcean |= !contG[k];
        if (!anyOcean) return;
        ageAt(PlanetMap.unitOf(col, rr), ck, cw, plateAt(ck, cw), in);
    }

    /** The age (Myr) of plate {@code plate}'s crust at x from the grid corners, offset by its ridge segment (in). */
    private double ageAt(double[] x, int[] ck, double[] cw, int plate, OceanRidges.Info in) {
        double s = 0, ws = 0, s2 = 0, ws2 = 0;
        for (int i = 0; i < 4; i++) {
            if (contG[ck[i]]) continue;
            s2 += cw[i] * ageG[ck[i]];
            ws2 += cw[i];
            if (plateG[ck[i]] != plate) continue;
            s += cw[i] * ageG[ck[i]];
            ws += cw[i];
        }
        double a = ws > 0 ? s / ws : ws2 > 0 ? s2 / ws2 : 170;
        in.ridge = -1;
        if (ridges == null) return a;
        // the nearest boundary and the signed distance from it (as plateAt finds them)
        int bp = -1;
        double bw = 0;
        for (int i = 0; i < 4; i++) {
            int p = bandPair[ck[i]];
            if (p < 0) continue;
            double w = 0;
            for (int j = 0; j < 4; j++) if (bandPair[ck[j]] == p) w += cw[j];
            if (w > bw) {
                bw = w;
                bp = p;
            }
        }
        double sd = Double.NaN;
        if (bp >= 0 && bw > 0.2) {
            sd = 0;
            for (int j = 0; j < 4; j++) if (bandPair[ck[j]] == bp) sd += cw[j] * bandSd[ck[j]];
            sd /= bw;
        }
        return ridges.age(plate, x, a, bp >= 0 ? pairLo[bp] : -1, bp >= 0 ? pairHi[bp] : -1, sd, in);
    }

    /**
     * Ridge axis relief (m) by spreading rate (Macdonald 1982; Small 1994): an axial high at fast ridges (above about
     * 90 mm/yr full rate), a rift valley with rift mountains at slow ones (below about 60 mm/yr), deepest near the
     * transforms (nodal deeps).
     */
    static double axis(OceanRidges.Info in) {
        double u = in.rate, d = Math.abs(in.dAxis);
        if (d > 60) return 0;
        double fast = PlanetTectonics.smooth(65, 95, u), slow = PlanetTectonics.smooth(70, 30, u);
        double high = 330 * fast * Math.exp(-(d / 7) * (d / 7));
        double e = Math.abs(2 * in.segPos - 1);
        double v = 1300 * slow * (1 + 0.6 * e * e * e * e);
        double valley = -v * (1 - PlanetTectonics.smooth(5, 15, d)) + 0.3 * v * Math.exp(-((d - 21) / 7) * ((d - 21) / 7));
        return high + valley;
    }

    /** Transform valleys (active part) and fracture zone troughs (m). */
    static double fractureZone(OceanRidges.Info in) {
        double d = in.dFz;
        if (d > 40) return 0;
        double slow = PlanetTectonics.smooth(90, 30, in.rate);
        if (in.active) return -(700 + 1300 * slow) * Math.exp(-(d / 8) * (d / 8));
        return -(250 + 450 * Math.exp(-in.age / 20)) * Math.exp(-(d / 10) * (d / 10));
    }

    /** Volcanoes at x on a floor of {@code z} (m): the height they add. */
    private double volcanoesAt(double[] x, double z, int[] ck, double[] cw) {
        int best = 0;
        for (int i = 1; i < 4; i++) if (cw[i] > cw[best]) best = i;
        int[] list = bucket[ck[best]];
        if (list == null) return 0;
        float[] deep = ringed;
        double add = 0;
        for (int i : list) {
            double dot = x[0] * vx[i] + x[1] * vy[i] + x[2] * vz[i];
            double dk = R_KM * Math.acos(Math.min(1, dot));
            if (dk >= vr[i]) continue;
            double xr = dk / vr[i];
            double zz = z + vh[i] * shape(xr);
            if (deep != null && !Float.isNaN(deep[i])) zz = Math.min(zz, -deep[i]);
            else if (vkind[i] == V_GUYOT) zz = Math.min(zz, vcap[i]);
            else if (vkind[i] == V_ATOLL && dk < vtop[i]) zz = dk > 0.75 * vtop[i] || vtop[i] < 2.5 ? 2 : -35;   // reef rim, lagoon
            add = Math.max(add, zz - z);
        }
        return add;
    }

    // =========================================================================
    // Abyssal hills (native scale)
    // =========================================================================

    private static final FastNoiseLite HILL = hillNoise();

    private static FastNoiseLite hillNoise() {
        FastNoiseLite n = new FastNoiseLite(0x4B755);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(1f);
        n.SetFractalType(FastNoiseLite.FractalType.None);
        return n;
    }

    /** Hurst number of the abyssal hills' von Karman spectrum (Goff and Jordan 1988: fractal dimension about 2.2). */
    static final double HILL_NU = 0.8;
    /** rms of {@link #hillField} for unit amplitude (measured on the field itself, so the rms comes out as asked). */
    static final double HILL_RMS1;

    static {
        double s2 = 0;
        int n = 0;
        for (int i = 0; i < 300; i++)
            for (int j = 0; j < 300; j++) {
                double v = hillField(i * 0.731, j * 0.419, 12345);
                s2 += v * v;
                n++;
            }
        HILL_RMS1 = Math.sqrt(s2 / n);
    }

    /**
     * Abyssal hill height (m) at the position the ridge info describes: a band-limited fractal field in the frame of
     * the ridge segment (across strike = along the flow line, along strike = along the axis), its rms height and
     * characteristic widths from the half spreading rate h (Goff 1991; Goff and Jordan 1988): rms 40 + 330 exp(-h/20) m
     * (about 220 m at slow, 60 m at fast ridges), width across 1.5 + 3.5 exp(-h/20) km, 2.5-5 times longer along.
     * Older crust is buried under sediment.
     */
    static double hills(OceanRidges.Info in, int seed) {
        if (in.ridge < 0) return 0;
        double h = in.rate / 2;
        double rms = 40 + 330 * Math.exp(-h / 20);
        double wn = 1.5 + 3.5 * Math.exp(-h / 20), ws = wn * (2.5 + 2.5 * PlanetTectonics.smooth(10, 50, h));
        // sediment drapes the hills: pelagic sedimentation buries them as the crust ages
        double bury = 0.3 + 0.7 * Math.exp(-in.age / 60);
        return rms * bury * hillField(in.across / wn, in.along / ws, seed + 977 * in.ridge + 31 * in.bin) / HILL_RMS1;
    }

    /** A band-limited fractal field (unit amplitude): four octaves from the characteristic width down, gain 2^-nu. */
    static double hillField(double a, double b, int seed) {
        double s = 0, amp = 1, f = 0.5;
        for (int o = 0; o < 4; o++) {
            s += amp * HILL.GetNoise((float) (a * f + 17.3 * o + (seed & 1023) * 0.37), (float) (b * f - 9.1 * o + ((seed >> 10) & 1023) * 0.29));
            amp *= Math.pow(2, -HILL_NU);
            f *= 2;
        }
        return s;
    }
}
