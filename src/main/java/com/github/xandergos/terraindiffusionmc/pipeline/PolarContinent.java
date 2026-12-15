package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/**
 * A polar continent of a planet world (an "Antarctica"; on the Supercontinent the polar end of Gondwana), built in
 * a frame centred on its pole so that its large shapes are true on the globe. A planet has none, one (at either pole)
 * or two of them ({@link PlanetMap.PolarConfig}); each is its own instance, on its own side of the equator.
 *
 * <p><b>Frame.</b> Lambert's azimuthal equal-area projection centred on the land pole, in km: a canonical coarse
 * position on the land-pole side with {@code delta} cells from the pole line lies at {@code rho = R sqrt(2 delta /
 * ZP)} from the pole, at the azimuth of its (raw, pre-seam-shift) column. The game map (Lambert's cylindrical
 * equal-area) and this frame are both equal-area, so areas agree cell for cell. The pole line is one point here
 * (rho 0), so everything sampled from this frame is identical all along it, and crossing the pole (to the column
 * half way round) is continuous by construction; the azimuth comes from the column modulo the period, so the
 * east-west wrap is exact too.
 *
 * <p><b>Template</b> (Earth sense, land pole south): a large East lobe holding the pole and a smaller West lobe,
 * Ross- and Weddell-type embayments whose inner parts are ice shelf, narrow Amery-type bays, an Amundsen-type bay,
 * minor bays, a tapering S-bent peninsula aimed at the South America analogue, and islands (large ones here, small
 * ones as block-space lobes so they are true in game). Two scales of warp and a bounded coast displacement in this
 * frame, then exact signed distances (Felzenszwalb's transform). The grounded area is brought to Antarctica's.
 *
 * <p><b>Ice and relief</b>: a Vialov ice-sheet profile from the distance to the margin (East lobe to about 3,700 m
 * with domes to about 4,100 m, West lobe about 2,000 m, ice caps on the peninsula and the islands), ice-stream
 * troughs from the flow accumulation, Transantarctic- and Ellsworth-type ranges, a peninsula spine, volcanoes and
 * nunatak fields as a bed that shows where it rises above the ice, outlet glaciers through the ranges, and a few
 * ice-free oases and a dry-valley complex.
 */
final class PolarContinent {
    /** Raster size (cells) and cell size (km): +-4,096 km round the pole (to about 52 degrees). */
    static final int N = 1024;
    static final double CELL = 8.0;
    static final double HALF = N * CELL / 2;
    /** Nothing sharp (coast, shelf front, range) within this distance of the pole (km; 6 degrees). */
    static final double KEEP_OUT = 666;

    final double R;
    final int nc, zp;
    final boolean pangaea;
    /** Rows of the land-pole side are positive (south) or negative (north). */
    final int side;

    /** Signed distance to the grounded margin (0.25 km; positive on grounded land). */
    private final short[] sdQ;
    /** Ice surface (m; 0 off the ice). */
    private final short[] hsQ;
    /** Bed of the ranges (m; 0 where there is none). */
    private final short[] crQ;
    /** Distance into the ice sheet (0.25 km; 0 off it). */
    private final short[] diQ;
    /** Ice shelf (0..250) and ice-free ground (0..250). */
    private final byte[] shQ, frQ;

    /** Named places of the template (polar-frame km), for probes. */
    final java.util.Map<String, double[]> landmarks = new java.util.LinkedHashMap<>();

    /** Islands to be drawn in block space: {raw col, canonical row, a, b, angle} in cells, and their area (km^2). */
    final List<double[]> islands = new ArrayList<>();

    // statistics (for the probes)
    double groundedKm2, shelfKm2, iceFreeShare, poleHeight, maxIce, maxPeak, scaleK;
    double buildSeconds;

    private final FastNoiseLite wA, wB, dA, dB, rough, fringeN, undul, frontN;

    // ---- template parameters (Earth sense) -------------------------------------------------------------
    private double s, phiP, thE, oE, aE, bE, pE, thW, oW, aW, bW;
    private double[][] pen;      // peninsula nodes {x, y, half width}
    private final List<Wedge> wedges = new ArrayList<>();
    private final List<double[]> bays = new ArrayList<>();   // {x, y, a, b, angle}
    private final List<double[]> bigIslands = new ArrayList<>();   // {x, y, a, b, angle}
    private final List<double[]> shelfPatches = new ArrayList<>();   // {x, y, a, b, angle}: sea there is shelf
    private final List<Range> ranges = new ArrayList<>();
    private Range ellsworth;
    private final List<double[]> cones = new ArrayList<>();   // {x, y, r, h}
    private final List<double[]> nunatakFields = new ArrayList<>();   // {x, y, a, b, angle}
    private final List<double[]> freeSpots = new ArrayList<>();   // {x, y, a, b, angle}
    private double iceLat0, iceLatAmp;   // Pangaea: latitude of the land ice margin

    /** An embayment: a wedge along azimuth phi from the head (rounded) to the mouth and beyond; shelf inside rFront. */
    private static final class Wedge {
        final double phi, rHead, rMouth, hw0, hwM, rFront, frontAmp, c, sn;

        Wedge(double phi, double rHead, double rMouth, double hw0, double hwM, double rFront, double frontAmp) {
            this.phi = phi;
            this.rHead = rHead;
            this.rMouth = rMouth;
            this.hw0 = hw0;
            this.hwM = hwM;
            this.rFront = rFront;
            this.frontAmp = frontAmp;
            this.c = Math.cos(phi);
            this.sn = Math.sin(phi);
        }

        /** Lateral half width at radial distance r (beyond the mouth it keeps opening). */
        double hw(double r) {
            double x = (r - rHead) / (rMouth - rHead);
            if (x <= 1) return hw0 + (hwM - hw0) * Math.pow(Math.max(0, x), 0.6);
            return hwM + (x - 1) * (hwM - hw0) * 0.9;
        }

        boolean inside(double x, double y) {
            double r = x * c + y * sn;
            if (r < rHead - hw0) return false;
            double t = -x * sn + y * c;
            if (r < rHead) {
                double cap = 0.55 * hw0, u = (rHead - r) / cap, v = t / hw0;
                return u * u + v * v <= 1;
            }
            return Math.abs(t) <= hw(r);
        }

        /** Local (r, t) of a point. */
        double[] local(double x, double y) {
            return new double[]{x * c + y * sn, -x * sn + y * c};
        }

        double[] point(double r, double t) {
            return new double[]{r * c - t * sn, r * sn + t * c};
        }
    }

    /**
     * A mountain range: a crest polyline {x, y, height, half width} per node; the crest is {@code base + gain *
     * rough^2} of its height (rough 0..1 from a ridged noise), so a low base gives nunataks, a high one a massif.
     */
    private record Range(double[][] nodes, double base, double gain) {
        Range(double[][] nodes) {
            this(nodes, 0.3, 0.8);
        }
    }

    /**
     * @param anchorDeg longitude (degrees, raw columns) the peninsula aims at (Earth: the South America analogue;
     *                  Supercontinent: Gondwana's longitude, which the polar lobe leans towards)
     * @param ausDeg    longitude of the Australia analogue (a Macquarie-type island south of it), or NaN
     * @param sense     +1 or -1: the template's east-west sense
     */
    PolarContinent(long seed, int nc, int zp, double kmPerCell, boolean pangaea, boolean landNorth, double anchorDeg,
                   double ausDeg, double sense) {
        this(seed, nc, zp, kmPerCell, pangaea, landNorth, anchorDeg, ausDeg, sense, 1.0);
    }

    /**
     * @param landNorth  whether this continent lies at the north pole (a planet may have one at each pole: each is
     *                   its own instance, from its own seed)
     * @param sizeFactor the grounded area as a share of Antarctica's (Earth template only; 1 = Antarctica)
     */
    PolarContinent(long seed, int nc, int zp, double kmPerCell, boolean pangaea, boolean landNorth, double anchorDeg,
                   double ausDeg, double sense, double sizeFactor) {
        long t0 = System.nanoTime();
        this.nc = nc;
        this.zp = zp;
        this.R = nc * kmPerCell / (2 * Math.PI);
        this.pangaea = pangaea;
        this.side = landNorth ? -1 : 1;
        SplittableRandom r = new SplittableRandom(seed ^ 0xA27A7C71CAL);
        int ns = (int) (seed ^ (seed >>> 29)) ^ 0x5A17;
        wA = noise(ns + 1, 1 / 1800f, 2);
        wB = noise(ns + 2, 1 / 500f, 2);
        dA = noise(ns + 3, 1 / 250f, 2);
        dB = noise(ns + 4, 1 / 80f, 2);
        rough = noise(ns + 5, 1 / 70f, 3);
        rough.SetFractalType(FastNoiseLite.FractalType.Ridged);
        fringeN = noise(ns + 6, 1 / 400f, 2);
        undul = noise(ns + 7, 1 / 300f, 2);
        frontN = noise(ns + 8, 1 / 90f, 2);

        // ---- per-cell warp and coast displacement (globe-true), faded to nothing round the pole
        final int NN = N * N;
        FastNoiseLite wA2 = noise(ns + 11, 1 / 1800f, 2), wB2 = noise(ns + 12, 1 / 500f, 2);
        // (the noise on every other cell, interpolated: the shortest wavelength is 80 km, ten cells)
        float[] wxA = coarseField((x, y) -> 230 * wA.GetNoise(x, y) + 80 * wB.GetNoise(x, y));
        float[] wyA = coarseField((x, y) -> 230 * wA2.GetNoise(x, y) + 80 * wB2.GetNoise(x, y));
        float[] disp = coarseField((x, y) -> 55 * dA.GetNoise(x, y) + 18 * dB.GetNoise(x, y));
        for (int iy = 0; iy < N; iy++)
            for (int ix = 0; ix < N; ix++) {
                double fade = smooth(KEEP_OUT * 0.9, KEEP_OUT * 1.6, Math.hypot(cx(ix), cx(iy)));
                int q = iy * N + ix;
                wxA[q] *= (float) fade;
                wyA[q] *= (float) fade;
                disp[q] *= (float) fade;
            }

        template(r, anchorDeg, sense);

        // ---- the outline, its grounded area brought to Antarctica's (Earth) by the size of the two lobes
        double k = 1;
        if (!pangaea) {
            // (searched on the template itself, every other cell: the coast displacement averages out)
            double target = 12.25e6 * sizeFactor;
            // (a smaller continent may shrink its lobes further)
            final double kMin = sizeFactor < 1 ? 0.8 * Math.sqrt(sizeFactor) : 0.8;
            double k1 = 1, a1 = quickArea(k1, wxA, wyA), k2 = k1 * Math.sqrt(target / a1);
            for (int it = 0; it < 4; it++) {
                k2 = Math.max(kMin, Math.min(1.25, k2));
                double a2 = quickArea(k2, wxA, wyA);
                if (Math.abs(a2 - target) < 0.03e6) break;
                double kn = Math.abs(a2 - a1) > 1 ? k2 + (target - a2) * (k2 - k1) / (a2 - a1) : k2 * Math.sqrt(target / a2);
                k1 = k2;
                a1 = a2;
                k2 = kn;
            }
            k = k2;
        }
        boolean[] landK = outline(k, wxA, wyA, disp);
        this.scaleK = k;
        coastIslands(r, landK);
        for (double[] e : bigIslands) paintEllipse(landK, e, true);
        final boolean[] land = landK;

        // ---- distances
        float[] dIn = edt(land, false);    // land: distance to the sea (cells)
        float[] dOut = edt(land, true);    // sea: distance to land (cells)

        // ---- ice shelves: the inner parts of the embayments, sounds, and fringing shelves on concave cold coasts
        float[] shelf = new float[NN];
        float[] landF = new float[NN];
        for (int q = 0; q < NN; q++) landF[q] = land[q] ? 1 : 0;
        float[] conc = boxBlur(landF, 8);
        IntStream.range(0, N).parallel().forEach(iy -> {
            for (int ix = 0; ix < N; ix++) {
                int q = iy * N + ix;
                if (land[q]) continue;
                double x = cx(ix), y = cx(iy), rho = Math.hypot(x, y);
                if (rho > 3600 || dOut[q] * CELL > 400) continue;
                double xw = x + wxA[q], yw = y + wyA[q];
                boolean sh = false;
                for (Wedge w : wedges) {
                    if (w.rFront <= 0 || !w.inside(xw, yw)) continue;
                    double[] lt = w.local(xw, yw);
                    if (lt[0] < w.rFront + w.frontAmp * frontN.GetNoise((float) x, (float) y)) sh = true;
                }
                for (double[] e : shelfPatches) if (inEllipse(x, y, e)) sh = true;
                if (!sh && rho < 2750 && dOut[q] * CELL <= 66 && conc[q] > 0.3) {
                    double dk = dOut[q] * CELL;
                    double wF = 20 + 45 * (0.5 + 0.5 * fringeN.GetNoise((float) (x + 9000), (float) y));
                    double nf = fringeN.GetNoise((float) x, (float) y);
                    if (dk <= wF && nf > -0.3 && conc[q] > 0.3) sh = true;
                }
                if (sh) shelf[q] = 1;
            }
        });
        // remove specks: a shelf needs shelf round it
        float[] shB = boxBlur(shelf, 1);
        for (int q = 0; q < NN; q++) if (shelf[q] > 0 && shB[q] < 0.34) shelf[q] = 0;

        // ---- the ice sheet's domain (Pangaea: it ends on land at 58-65 degrees)
        boolean[] ice = land.clone();
        if (pangaea) {
            for (int iy = 0; iy < N; iy++)
                for (int ix = 0; ix < N; ix++) {
                    double x = cx(ix), y = cx(iy), rho = Math.hypot(x, y);
                    double lat = iceLat0 + iceLatAmp * fringeN.GetNoise((float) (x * 0.5 + 3000), (float) (y * 0.5));
                    if (rho > rhoOfLat(lat)) ice[iy * N + ix] = false;
                }
        }
        float[] dIce = pangaea ? edt(ice, false) : dIn;

        // ---- ice surface
        float[] eaF = new float[NN], penF = new float[NN];
        final double[] penBox = penBox();
        IntStream.range(0, N).parallel().forEach(iy -> {
            for (int ix = 0; ix < N; ix++) {
                int q = iy * N + ix;
                double xw = cx(ix) + wxA[q], yw = cx(iy) + wyA[q];
                eaF[q] = inEA(xw, yw, scaleK) || Math.hypot(cx(ix), cx(iy)) < 800 ? 1 : 0;
                penF[q] = pen != null && Math.abs(xw - penBox[0]) < penBox[2] && Math.abs(yw - penBox[1]) < penBox[2]
                        && penValue(xw, yw) > 0 ? 1 : 0;
            }
        });
        float[] wEA = boxBlur(boxBlur(eaF, 19), 19);
        float[] wPen = boxBlur(penF, 5);
        float[] hs = new float[NN];
        double lE = pangaea ? 1100 : 1080 + 70 * r.nextDouble(), hE = pangaea ? 3400 : 3620;
        IntStream.range(0, N).parallel().forEach(iy -> {
            for (int ix = 0; ix < N; ix++) {
                int q = iy * N + ix;
                if (!ice[q]) continue;
                double we = wEA[q], wp = Math.min(1, 1.6 * wPen[q]) * (1 - we);
                double L = (lE * we + 450 * (1 - we)) * (1 - wp) + 130 * wp;
                double H = (hE * we + 2000 * (1 - we)) * (1 - wp) + 1500 * wp;
                double d = Math.max(0.5, dIce[q] * CELL - 0.5 * CELL + 4);
                double x = Math.min(d, L) / L;
                double v = H * Math.pow(1 - Math.pow(1 - x, 4.0 / 3), 3.0 / 8);
                double xx = cx(ix), yy = cx(iy);
                v += 35 * undul.GetNoise((float) xx, (float) yy) * smooth(0, 200, d);
                hs[q] = (float) v;
            }
        });
        // domes, inland and off the pole
        int nd = pangaea ? 3 : 2 + r.nextInt(2);
        for (int dn = 0, tries = 0; dn < nd && tries < 4000; tries++) {
            int q = r.nextInt(NN);
            if (!ice[q] || dIce[q] * CELL < 650 || wEA[q] < 0.8) continue;
            double x = cx(q % N), y = cx(q / N);
            if (Math.hypot(x, y) < 450) continue;
            double amp = dn == 0 ? 300 + 70 * r.nextDouble() : 200 + 140 * r.nextDouble();
            double sg = 400 + 200 * r.nextDouble();
            addGauss(hs, ice, dIce, x, y, sg, amp);
            if (dn == 0) landmarks.put("dome", new double[]{x, y});
            dn++;
        }
        // ice streams: flow accumulation on the surface, troughs towards the margin
        float[] acc = accumulate(hs, ice);
        float[] trough = new float[NN];
        for (int q = 0; q < NN; q++) {
            if (!ice[q] || acc[q] < 300) continue;
            double d = dIce[q] * CELL;
            trough[q] = (float) (Math.min(330, 95 * Math.log(1 + acc[q] / 900.0)) * (1 - smooth(260, 420, d)));
        }
        trough = boxBlur(maxFilter(trough, 1), 2);
        for (int q = 0; q < NN; q++) if (ice[q]) hs[q] = Math.max(15f, hs[q] - trough[q]);
        // the pole: the plateau there at 2,750-2,950 m (Earth 2,835)
        double poleTarget = pangaea ? 2600 + 200 * r.nextDouble() : 2780 + 140 * r.nextDouble();
        double atPole = hs[(N / 2) * N + N / 2] + hs[(N / 2 - 1) * N + N / 2 - 1] + hs[(N / 2) * N + N / 2 - 1]
                + hs[(N / 2 - 1) * N + N / 2];
        double bump = poleTarget - atPole / 4;
        for (int iy = 0; iy < N; iy++)
            for (int ix = 0; ix < N; ix++) {
                int q = iy * N + ix;
                if (!ice[q]) continue;
                double rr = Math.hypot(cx(ix), cx(iy));
                if (rr < 2000) hs[q] += (float) (bump * Math.exp(-rr * rr / (2 * 520.0 * 520.0)));
            }

        // ---- ranges: the bed, showing where it rises above the ice
        float[] crest = new float[NN];
        if (ellsworth != null) {
            // the massif well inland (the coast displacement may have moved the coast onto it)
            double[] to = polar(oW, thW);
            double[] mid = ellsworth.nodes[1];
            for (int st = 0; st < 40 && dIn[idx(mid[0], mid[1])] * CELL < 70; st++) {
                double dx = to[0] - mid[0], dy = to[1] - mid[1], l = Math.hypot(dx, dy);
                if (l < 25) break;
                for (double[] node : ellsworth.nodes) {
                    node[0] += 20 * dx / l;
                    node[1] += 20 * dy / l;
                }
            }
            landmarks.put("ellsworth", mid.clone());
        }
        for (Range rg : ranges) paintRange(crest, rg);
        for (double[] c : cones) paintCone(crest, c);
        // nunatak fields: peaks just reaching through the ice
        for (double[] e : nunatakFields) {
            int[] bb = bbox(e[0], e[1], Math.max(e[2], e[3]));
            for (int iy = bb[2]; iy <= bb[3]; iy++)
                for (int ix = bb[0]; ix <= bb[1]; ix++) {
                    int q = iy * N + ix;
                    double x = cx(ix), y = cx(iy), u = ellipseR(x, y, e);
                    if (u >= 1 || !ice[q]) continue;
                    double rr = 0.5 + 0.5 * rough.GetNoise((float) x, (float) y);
                    double v = hs[q] + (-420 + 900 * rr * rr) * (1 - u * u);
                    if (v > crest[q]) crest[q] = (float) v;
                }
        }
        // outlet glaciers: where an ice stream meets a range, the range is cut down to a valley under the ice
        for (int q = 0; q < NN; q++) {
            if (crest[q] <= 0) continue;
            double w = smooth(25, 90, trough[q]);
            if (w > 0) crest[q] = (float) ((1 - w) * crest[q] + w * Math.min(crest[q], hs[q] - 60));
            if (!land[q]) crest[q] = 0;
        }

        // ---- ice-free ground: dry valleys and coastal oases
        float[] free = new float[NN];
        for (double[] e : freeSpots) {
            int[] bb = bbox(e[0], e[1], Math.max(e[2], e[3]) + CELL);
            for (int iy = bb[2]; iy <= bb[3]; iy++)
                for (int ix = bb[0]; ix <= bb[1]; ix++) {
                    int q = iy * N + ix;
                    if (!land[q]) continue;
                    double u = ellipseR(cx(ix), cx(iy), e);
                    free[q] = (float) Math.max(free[q], 1 - smooth(0.75, 1.25, u));
                }
        }

        // ---- quantise and keep
        sdQ = new short[NN];
        hsQ = new short[NN];
        crQ = new short[NN];
        diQ = new short[NN];
        shQ = new byte[NN];
        frQ = new byte[NN];
        double gr = 0, shA = 0, freeN = 0, top = 0, peak = 0;
        for (int q = 0; q < NN; q++) {
            double sd = land[q] ? (dIn[q] - 0.5) * CELL : -(dOut[q] - 0.5) * CELL;
            sdQ[q] = (short) Math.max(-32000, Math.min(32000, Math.round(sd * 4)));
            hsQ[q] = (short) (ice[q] ? Math.round(hs[q]) : 0);
            crQ[q] = (short) Math.round(Math.max(0, crest[q]));
            diQ[q] = (short) (ice[q] ? Math.min(32000, Math.round(dIce[q] * CELL * 4)) : 0);
            shQ[q] = (byte) Math.round(250 * shelf[q]);
            frQ[q] = (byte) Math.round(250 * free[q]);
            if (land[q]) {
                gr++;
                if (free[q] > 0.5 || crest[q] > hs[q]) freeN++;
                top = Math.max(top, hs[q]);
                peak = Math.max(peak, Math.max(hs[q], crest[q]));
            }
            if (shelf[q] > 0.5) shA++;
        }
        groundedKm2 = gr * CELL * CELL;
        shelfKm2 = shA * CELL * CELL;
        iceFreeShare = gr > 0 ? freeN / gr : 0;
        maxIce = top;
        maxPeak = peak;
        poleHeight = iceSurface(0, 0);

        blockIslands(r, land, ausDeg);
        buildSeconds = (System.nanoTime() - t0) / 1e9;
    }

    // =========================================================================
    // Template
    // =========================================================================

    private void template(SplittableRandom r, double anchorDeg, double sense) {
        s = sense;
        phiP = Math.toRadians(anchorDeg);
        if (pangaea) {
            templatePangaea(r);
            return;
        }
        thE = phiP + s * Math.toRadians(jit(r, 150, 10));
        oE = 300 + 250 * r.nextDouble();
        aE = 2000 * (1 + jit(r, 0, 0.06));
        bE = 1780 * (1 + jit(r, 0, 0.06));
        pE = 2.2 + 0 * r.nextDouble();
        thW = phiP - s * Math.toRadians(jit(r, 38, 8));
        oW = 1250 + 300 * r.nextDouble();
        aW = 1050 * (1 + jit(r, 0, 0.08));
        bW = 600 * (1 + jit(r, 0, 0.08));

        // the peninsula: from the West lobe's outer end towards the South America analogue, S-bent, tapering
        double tipLat = 62.5 + 2 * r.nextDouble();
        double[] base = polar(oW + 0.55 * bW, phiP - s * Math.toRadians(jit(r, 11, 3)));
        double[] tip = polar(rhoOfLat(tipLat), phiP + s * Math.toRadians(jit(r, 1, 3)));
        double dx = tip[0] - base[0], dy = tip[1] - base[1], len = Math.hypot(dx, dy);
        double nx = -dy / len * s, ny = dx / len * s;
        double amp = 100 + 100 * r.nextDouble(), hook = 60 + 80 * r.nextDouble();
        int nn = 7;
        pen = new double[nn][];
        for (int i = 0; i < nn; i++) {
            double t = i / (double) (nn - 1);
            double off = amp * Math.sin(2 * Math.PI * t) * (1 - 0.3 * t) + hook * t * t * t;
            pen[i] = new double[]{base[0] + dx * t + nx * off, base[1] + dy * t + ny * off, 125 - 95 * t};
        }

        // Ross: on the East/West junction, the side away from the peninsula
        double phiR = phiP - s * Math.toRadians(jit(r, 122, 8));
        double rhR = rhoOfLat(jit(r, 82.7, 0.5)), rmR = rhoOfLat(jit(r, 72, 1));
        double hwR = 0.5 * (900 + 300 * r.nextDouble());
        wedges.add(new Wedge(phiR, rhR, rmR, 260 + 60 * r.nextDouble(), hwR, rhoOfLat(jit(r, 78.2, 0.7)), 45));
        // Weddell: on the peninsula's inner side
        double phiWd = phiP + s * Math.toRadians(jit(r, 21, 5));
        double rhW = rhoOfLat(jit(r, 81.2, 1.1)), rmW = rhoOfLat(jit(r, 69.5, 1.5));
        wedges.add(new Wedge(phiWd, rhW, rmW, 260 + 60 * r.nextDouble(), 0.5 * (1800 + 400 * r.nextDouble()),
                rhoOfLat(jit(r, 77.3, 0.6)), 50));
        Wedge ross = wedges.get(0), wed = wedges.get(1);
        // Amery: one or two narrow bays in the East lobe, mostly shelf
        int na = 1 + r.nextInt(2);
        for (int i = 0; i < na; i++) {
            double ph = phiP + s * Math.toRadians(i == 0 ? jit(r, 132, 18) : jit(r, 82, 12));
            double rc = coastRho(ph, 1.0);
            double rh = Math.max(rhoOfLat(jit(r, 73, 1)), KEEP_OUT + 700);
            if (rh > rc - 150) rh = rc - 250;
            wedges.add(new Wedge(ph, rh, rc, 55 + 25 * r.nextDouble(), 95 + 30 * r.nextDouble(), rc - 30 - 60 * r.nextDouble(), 25));
        }
        // Amundsen: an open bay on the West lobe's outer coast, no shelf of its own (the fringe rule gives one)
        double phA = phiP - s * Math.toRadians(jit(r, 58, 6));
        double rcA = coastRho(phA, 1.0);
        wedges.add(new Wedge(phA, rcA - 230 - 80 * r.nextDouble(), rcA + 50, 110, 175 + 25 * r.nextDouble(), 0, 0));
        // minor bays: 4-7 along the East lobe's coast, 2-3 on the West lobe's
        int nE = 4 + r.nextInt(4), nW = 2 + r.nextInt(2);
        for (int i = 0; i < nE + nW; i++) {
            double ph = i < nE ? thE + Math.toRadians(jit(r, 0, 105)) : thW + Math.toRadians(jit(r, 0, 55));
            double rc = coastRho(ph, 1.0);
            if (rc < KEEP_OUT + 500) continue;
            double m = 40 + 110 * r.nextDouble(), asp = 0.6 + 1.2 * r.nextDouble();
            double[] c = polar(rc - 0.35 * m, ph);
            bays.add(ell(c[0], c[1], m * Math.sqrt(asp), m / Math.sqrt(asp), r.nextDouble() * Math.PI));
        }

        // islands in the shelves (ice rises): a Berkner splitting the Weddell shelf, Korff/Henry beside it,
        // a Roosevelt near the Ross front and a few smaller rises
        {
            double rB = wed.rHead + 0.5 * (wed.rFront - wed.rHead) + 30;
            double hw = wed.hw(rB);
            double aB = 0.36 * (wed.rFront - wed.rHead) + 30, bB = Math.min(0.3 * hw, 40000 / (Math.PI * aB) * 1.05);
            double tB = jit(r, 0, 0.12) * hw;
            double[] p = wed.point(rB, tB);
            bigIslands.add(ell(p[0], p[1], aB, bB, wed.phi));
            for (int k = -1; k <= 1; k += 2) {
                double t = tB + k * (bB + 0.45 * (hw - bB));
                double[] q = wed.point(rB + jit(r, 0, 40), t);
                double m = Math.sqrt((1200 + 1600 * r.nextDouble()) / Math.PI);
                bigIslands.add(ell(q[0], q[1], m * 1.6, m / 1.6, wed.phi));
            }
        }
        {
            double rr = ross.rFront - 85, hw = ross.hw(rr);
            double[] p = ross.point(rr, jit(r, 0, 0.35) * hw);
            double m = Math.sqrt((5000 + 3000 * r.nextDouble()) / Math.PI);
            bigIslands.add(ell(p[0], p[1], m * 1.9, m / 1.9, ross.phi));
            int nr = 2 + r.nextInt(2);
            for (int i = 0; i < nr; i++) {
                double r2 = ross.rHead + (ross.rFront - ross.rHead) * (0.25 + 0.6 * r.nextDouble());
                double[] q = ross.point(r2, jit(r, 0, 0.7) * ross.hw(r2));
                double m2 = Math.sqrt((350 + 1600 * r.nextDouble()) / Math.PI);
                bigIslands.add(ell(q[0], q[1], m2 * 1.5, m2 / 1.5, r.nextDouble() * Math.PI));
            }
        }
        // Alexander: off the peninsula's outer side near its base, cut off by a shelf-filled sound
        {
            double t = 0.22 + 0.08 * r.nextDouble();
            double[] at = penAt(t), dir = penDir(t);
            double out = outerSign(at, dir, wed);
            double ox = -dir[1] * out, oy = dir[0] * out;
            double area = 35000 + 15000 * r.nextDouble(), a = 200, b = area / (Math.PI * a);
            double gap = 30 + 30 * r.nextDouble();
            double off = penHalfWidth(t) + gap + b;
            double ang = Math.atan2(dir[1], dir[0]);
            bigIslands.add(ell(at[0] + ox * off, at[1] + oy * off, a, b, ang));
            shelfPatches.add(ell(at[0] + ox * (off - b * 0.6), at[1] + oy * (off - b * 0.6), a * 1.08, b + gap, ang));
        }

        // ---- ranges
        // Transantarctic: from the Ross mouth's East flank along the Ross side, past its head, to the Weddell head
        double sigE = sideToward(ross, polar(oE, thE));
        List<double[]> tam = new ArrayList<>();
        double hT = 3300 + 900 * r.nextDouble();
        double[] p0 = ross.point(ross.rMouth - 60, sigE * (ross.hw(ross.rMouth - 60) + 70));
        double[] p1 = ross.point(0.5 * (ross.rMouth + ross.rFront), sigE * (ross.hw(0.5 * (ross.rMouth + ross.rFront)) + 85));
        double[] p2 = ross.point(ross.rFront - 60, sigE * (ross.hw(ross.rFront - 60) + 90));
        double[] p3 = ross.point(ross.rHead - 30, sigE * (ross.hw0 + 110));
        double midAz = midAngle(ross.phi, wed.phi, polar(oW, thW));
        double[] p4 = polar(Math.max(rhoOfLat(81.6), 930), midAz);
        double sigW = sideToward(wed, polar(oE, thE));
        double[] p5 = wed.point(wed.rHead + 40, sigW * (wed.hw0 + 120));
        double[] p6 = wed.point(wed.rHead + 260, sigW * (wed.hw(wed.rHead + 260) + 110));
        tam.add(new double[]{p0[0], p0[1], hT * 0.85, 70});
        tam.add(new double[]{p1[0], p1[1], hT, 110});
        tam.add(new double[]{p2[0], p2[1], hT * 0.95, 105});
        tam.add(new double[]{p3[0], p3[1], hT * 0.85, 95});
        tam.add(new double[]{p4[0], p4[1], 2950, 80});
        tam.add(new double[]{p5[0], p5[1], 2500, 70});
        tam.add(new double[]{p6[0], p6[1], 2100, 60});
        ranges.add(new Range(keepOut(tam.toArray(new double[0][]))));
        landmarks.put("tam", p1);
        landmarks.put("penTip", penAt(1.0));
        landmarks.put("penMid", penAt(0.55));
        landmarks.put("rossAxis", new double[]{ross.c, ross.sn, ross.rHead, ross.rMouth});
        landmarks.put("eaAxis", new double[]{Math.cos(thE), Math.sin(thE)});
        // Ellsworth: at the peninsula's base beside the Weddell shelf, the highest point
        {
            double rr = wed.rHead + 0.55 * (wed.rFront - wed.rHead) + 80;
            double sg = -sigW;
            double[] c = wed.point(rr, sg * (wed.hw(rr) + 90));
            double ang = wed.phi;
            double hx = 175 * Math.cos(ang), hy = 175 * Math.sin(ang);
            double hE2 = 4500 + 400 * r.nextDouble();
            ellsworth = new Range(new double[][]{{c[0] - hx, c[1] - hy, hE2 * 0.8, 40}, {c[0], c[1], hE2, 45},
                    {c[0] + hx, c[1] + hy, hE2 * 0.75, 38}}, 0.85, 0.2);
            ranges.add(ellsworth);
        }
        // the peninsula's spine
        {
            double[][] sp = new double[pen.length][];
            for (int i = 0; i < pen.length; i++) {
                double t = i / (double) (pen.length - 1);
                sp[i] = new double[]{pen[i][0], pen[i][1], (1700 + 700 * r.nextDouble()) * (1 - 0.25 * t), pen[i][2] * 0.6};
            }
            ranges.add(new Range(sp));
        }
        // Marie Byrd volcanoes on the West lobe's outer coast
        int nv = 5 + r.nextInt(4);
        for (int i = 0; i < nv; i++) {
            double ph = phiP - s * Math.toRadians(jit(r, 85, 22));
            double rc = coastRho(ph, scaleKGuess());
            double[] c = polar(rc - 40 - 90 * r.nextDouble(), ph);
            cones.add(new double[]{c[0], c[1], 20 + 20 * r.nextDouble(), 2500 + 1500 * r.nextDouble()});
        }
        // East escarpment nunatak fields (Queen Maud, Prince Charles)
        int nf = 2 + r.nextInt(2);
        for (int i = 0; i < nf; i++) {
            double ph = i == 0 && na > 0 ? wedges.get(2).phi + Math.toRadians(jit(r, 0, 4) + 6 * s)
                    : thE + Math.toRadians(jit(r, 0, 90));
            double rc = coastRho(ph, 1.0);
            double[] c = polar(rc - 150 - 100 * r.nextDouble(), ph);
            fields(c, ph, 150, 40);
        }
        // ice-free: a dry-valley complex on the Transantarctic's Ross-side front, coastal oases
        {
            double rr = ross.rMouth - 220 - 80 * r.nextDouble();
            double t = sigE * (ross.hw(rr) + 22);
            double ang = ross.phi + Math.PI / 2;
            int nvv = 3 + r.nextInt(2);
            for (int i = 0; i < nvv; i++) {
                double[] c = ross.point(rr + (i - nvv / 2.0) * 45, t + sigE * jit(r, 10, 6));
                freeSpots.add(ell(c[0], c[1], 28 + 12 * r.nextDouble(), 6 + 3 * r.nextDouble(), ang + jit(r, 0, 0.25)));
                if (i == 0) landmarks.put("dryValley", c);
            }
        }
        int no = 3 + r.nextInt(4);
        for (int i = 0; i < no; i++) {
            double ph = thE + Math.toRadians(jit(r, 0, 100));
            double rc = coastRho(ph, 1.0);
            double[] c = polar(rc - 15 - 25 * r.nextDouble(), ph);
            double m = Math.sqrt((100 + 700 * r.nextDouble()) / Math.PI);
            freeSpots.add(ell(c[0], c[1], m * 1.4, m / 1.4, r.nextDouble() * Math.PI));
        }
    }

    private double scaleKGuess() {
        return 1.0;
    }

    private void fields(double[] c, double ph, double a, double b) {
        nunatakFields.add(ell(c[0], c[1], a, b, ph + Math.PI / 2));
    }

    /** Supercontinent: the polar end of Gondwana, an island-arc margin on the Panthalassa side, embayments. */
    private void templatePangaea(SplittableRandom r) {
        thE = phiP;
        oE = 650 + 350 * r.nextDouble();
        aE = 2750 * (1 + jit(r, 0, 0.06));
        bE = 2550 * (1 + jit(r, 0, 0.06));
        pE = 2.5 + 0 * r.nextDouble();
        thW = phiP + Math.PI + s * Math.toRadians(jit(r, 40, 10));
        oW = 1300 + 200 * r.nextDouble();
        aW = 900;
        bW = 550;
        pen = null;
        double away = phiP + Math.PI;
        // 1-2 large embayments with shelves on the Panthalassa side
        int nb = 1 + r.nextInt(2);
        for (int i = 0; i < nb; i++) {
            double ph = away + s * Math.toRadians(i == 0 ? jit(r, -30, 12) : jit(r, 55, 12));
            double rc = coastRho(ph, 1.0);
            double rh = Math.max(rhoOfLat(jit(r, 81.5, 1)), KEEP_OUT + 120);
            wedges.add(new Wedge(ph, rh, rc, 230 + 50 * r.nextDouble(), 380 + 120 * r.nextDouble(),
                    rh + 0.5 * (rc - rh), 45));
        }
        // 3-5 minor ones
        int nm = 3 + r.nextInt(3);
        for (int i = 0; i < nm; i++) {
            double ph = away + Math.toRadians(jit(r, 0, 120));
            double rc = coastRho(ph, 1.0);
            double m = 60 + 140 * r.nextDouble(), asp = 0.6 + 1.2 * r.nextDouble();
            double[] c = polar(rc - 0.35 * m, ph);
            bays.add(ell(c[0], c[1], m * Math.sqrt(asp), m / Math.sqrt(asp), r.nextDouble() * Math.PI));
        }
        // the Panthalassa margin: micro-continents and an island arc 150-400 km offshore
        double arcLen = Math.toRadians(jit(r, 70, 12));
        double arc0 = away + s * Math.toRadians(jit(r, 15, 10)) - arcLen / 2;
        int ni = 5 + r.nextInt(3);
        for (int i = 0; i < ni; i++) {
            double ph = arc0 + arcLen * (i + 0.5 * r.nextDouble()) / ni;
            double rc = coastRho(ph, 1.0);
            double[] c = polar(rc + 180 + 200 * r.nextDouble(), ph);
            double area = 6000 + 30000 * r.nextDouble() * r.nextDouble(), a = Math.sqrt(area / Math.PI) * 2.2;
            bigIslands.add(ell(c[0], c[1], a, area / (Math.PI * a), ph + Math.PI / 2 + jit(r, 0, 0.3)));
        }
        // a Gondwanide range along the Panthalassa coast, and nunatak fields
        double ph0 = away - Math.toRadians(45), ph1 = away + Math.toRadians(45);
        double[][] nodes = new double[6][];
        for (int i = 0; i < 6; i++) {
            double ph = ph0 + (ph1 - ph0) * i / 5.0;
            double rc = coastRho(ph, 1.0);
            double[] c = polar(Math.max(rc - 260, KEEP_OUT + 300), ph);
            nodes[i] = new double[]{c[0], c[1], 3000 + 1000 * r.nextDouble(), 90};
        }
        ranges.add(new Range(nodes));
        for (int i = 0; i < 3; i++) {
            double ph = thE + Math.toRadians(jit(r, 0, 120));
            double rc = Math.min(coastRho(ph, 1.0), rhoOfLat(66));
            fields(polar(rc - 220, ph), ph, 160, 45);
        }
        int no = 5 + r.nextInt(4);
        for (int i = 0; i < no; i++) {
            double ph = away + Math.toRadians(jit(r, 0, 100));
            double rc = coastRho(ph, 1.0);
            double[] c = polar(rc - 20 - 20 * r.nextDouble(), ph);
            double m = Math.sqrt((150 + 600 * r.nextDouble()) / Math.PI);
            freeSpots.add(ell(c[0], c[1], m * 1.4, m / 1.4, r.nextDouble() * Math.PI));
        }
        landmarks.put("eaAxis", new double[]{Math.cos(away), Math.sin(away)});
        iceLat0 = 61.5 + jit(r, 0, 1.0);
        iceLatAmp = 3.5;
    }

    /** Islands needing the final West coast: Thurston, Siple, Carney (partly in fringing shelves). */
    private void coastIslands(SplittableRandom r, boolean[] land) {
        if (pangaea) return;
        double[] az = {28, 74, 66};
        double[] ar = {9000 + 7000 * r.nextDouble(), 5000 + 2000 * r.nextDouble(), 6000 + 3000 * r.nextDouble()};
        for (int i = 0; i < 3; i++) {
            double ph = phiP - s * Math.toRadians(jit(r, az[i], 4));
            double rc = coastRhoMask(land, ph);
            double a = Math.sqrt(ar[i] / Math.PI) * 2.2, b = ar[i] / (Math.PI * a);
            double[] c = polar(rc + b + 12 + 25 * r.nextDouble(), ph);
            bigIslands.add(ell(c[0], c[1], a, b, ph + Math.PI / 2));
        }
    }

    // =========================================================================
    // Outline
    // =========================================================================

    private boolean inEA(double x, double y, double k) {
        double ce = Math.cos(thE), se = Math.sin(thE);
        double dx = x - ce * oE * k, dy = y - se * oE * k;
        // long axis tangential: u along (-sin, cos), v radial
        double u = Math.abs((-dx * se + dy * ce) / (aE * k));
        double v = Math.abs((dx * ce + dy * se) / (bE * k));
        if (u > 1 || v > 1) return false;
        return Math.pow(u, pE) + Math.pow(v, pE) <= 1;
    }

    private boolean inWA(double x, double y, double k) {
        if (pangaea) return false;
        double cw = Math.cos(thW), sw = Math.sin(thW);
        double dx = x - cw * oW, dy = y - sw * oW;
        double u = (-dx * sw + dy * cw) / (aW * k);
        double v = (dx * cw + dy * sw) / (bW * k);
        return u * u + v * v <= 1;
    }

    /** Peninsula: half width minus the distance to its axis (km; positive on it). */
    private double penValue(double x, double y) {
        if (pen == null) return -1e9;
        double best = -1e9;
        for (int i = 0; i + 1 < pen.length; i++) {
            double ax = pen[i][0], ay = pen[i][1], bx = pen[i + 1][0], by = pen[i + 1][1];
            double vx = bx - ax, vy = by - ay, l2 = vx * vx + vy * vy;
            double t = Math.max(0, Math.min(1, ((x - ax) * vx + (y - ay) * vy) / l2));
            double d = Math.hypot(x - ax - t * vx, y - ay - t * vy);
            double hw = pen[i][2] * (1 - t) + pen[i + 1][2] * t;
            best = Math.max(best, hw - d);
        }
        return best;
    }

    /** Centre and half size of a square round the peninsula. */
    private double[] penBox() {
        if (pen == null) return new double[]{0, 0, 0};
        double x0 = 1e9, x1 = -1e9, y0 = 1e9, y1 = -1e9;
        for (double[] p : pen) {
            x0 = Math.min(x0, p[0]);
            x1 = Math.max(x1, p[0]);
            y0 = Math.min(y0, p[1]);
            y1 = Math.max(y1, p[1]);
        }
        return new double[]{(x0 + x1) / 2, (y0 + y1) / 2, Math.max(x1 - x0, y1 - y0) / 2 + 300};
    }

    private double[] penAt(double t) {
        double x = t * (pen.length - 1);
        int i = Math.min(pen.length - 2, (int) x);
        double f = x - i;
        return new double[]{pen[i][0] * (1 - f) + pen[i + 1][0] * f, pen[i][1] * (1 - f) + pen[i + 1][1] * f};
    }

    private double penHalfWidth(double t) {
        double x = t * (pen.length - 1);
        int i = Math.min(pen.length - 2, (int) x);
        double f = x - i;
        return pen[i][2] * (1 - f) + pen[i + 1][2] * f;
    }

    private double[] penDir(double t) {
        double[] a = penAt(Math.max(0, t - 0.05)), b = penAt(Math.min(1, t + 0.05));
        double dx = b[0] - a[0], dy = b[1] - a[1], l = Math.hypot(dx, dy);
        return new double[]{dx / l, dy / l};
    }

    /** +1 or -1: which normal of the peninsula points away from the Weddell analogue (its outer side). */
    private static double outerSign(double[] at, double[] dir, Wedge wed) {
        double[] wc = wed.point(0.5 * (wed.rHead + wed.rMouth), 0);
        double nx = -dir[1], ny = dir[0];
        return (wc[0] - at[0]) * nx + (wc[1] - at[1]) * ny > 0 ? -1 : 1;
    }

    /** +1 or -1: the side of a wedge's axis a point lies on. */
    private static double sideToward(Wedge w, double[] p) {
        return w.local(p[0], p[1])[1] >= 0 ? 1 : -1;
    }

    /** The azimuth between two azimuths, on the side where p lies. */
    private static double midAngle(double a, double b, double[] p) {
        double m1 = Math.atan2(Math.sin(a) + Math.sin(b), Math.cos(a) + Math.cos(b));
        double m2 = m1 + Math.PI;
        double ap = Math.atan2(p[1], p[0]);
        return Math.cos(ap - m1) > Math.cos(ap - m2) ? m1 : m2;
    }

    /** The land of the template (before the warp of the coast). */
    private double[] penBoxC;

    private boolean templateLand(double x, double y, double k) {
        if (Math.hypot(x, y) < KEEP_OUT + 40) return true;
        if (penBoxC == null) penBoxC = penBox();
        if (pen != null && Math.abs(x - penBoxC[0]) < penBoxC[2] && Math.abs(y - penBoxC[1]) < penBoxC[2] && penValue(x, y) > 0) return true;
        if (!inEA(x, y, k) && !inWA(x, y, k)) return false;
        for (Wedge w : wedges) if (w.inside(x, y)) return false;
        for (double[] b : bays) if (inEllipse(x, y, b)) return false;
        return true;
    }

    /** Distance from the pole to the coast of the two lobes along an azimuth (before carves; km). */
    private double coastRho(double ph, double k) {
        double c = Math.cos(ph), sn = Math.sin(ph), rho = 300;
        while (rho < HALF && (inEA(rho * c, rho * sn, k) || inWA(rho * c, rho * sn, k) || rho < KEEP_OUT)) rho += 10;
        return rho;
    }

    private double coastRhoMask(boolean[] land, double ph) {
        double c = Math.cos(ph), sn = Math.sin(ph), rho = 300;
        while (rho < HALF - CELL && land[idx(rho * c, rho * sn)]) rho += CELL / 2;
        return rho;
    }

    private boolean[] outline(double k, float[] wx, float[] wy, float[] disp) {
        final int NN = N * N;
        boolean[] l0 = new boolean[NN];
        IntStream.range(0, N).parallel().forEach(iy -> {
            for (int ix = 0; ix < N; ix++) {
                int q = iy * N + ix;
                l0[q] = templateLand(cx(ix) + wx[q], cx(iy) + wy[q], k);
            }
        });
        // the coast displaced (80-300 km scales): signed distance plus the displacement
        float[] din = edt(l0, false), dout = edt(l0, true);
        boolean[] l1 = new boolean[NN];
        if (penBoxC == null) penBoxC = penBox();
        IntStream.range(0, N).parallel().forEach(iy -> {
            for (int ix = 0; ix < N; ix++) {
                int q = iy * N + ix;
                double sd = l0[q] ? (din[q] - 0.5) * CELL : -(dout[q] - 0.5) * CELL;
                double x = cx(ix), y = cx(iy), d = disp[q];
                boolean core = false;
                // the peninsula: a gentler displacement, and its core always land (it must not break)
                if (pen != null && Math.abs(x + wx[q] - penBoxC[0]) < penBoxC[2] && Math.abs(y + wy[q] - penBoxC[1]) < penBoxC[2]) {
                    double pv = penValue(x + wx[q], y + wy[q]);
                    if (pv > -120) d *= 0.35;
                    core = pv > 22;
                }
                l1[q] = sd + d > 0 || core || Math.hypot(x, y) < KEEP_OUT + 40;
            }
        });
        // no lakes in the ice and no specks of land: fill sea not reaching the raster's edge, drop tiny land
        fillEnclosedSea(l1);
        return l1;
    }

    private double quickArea(double k, float[] wx, float[] wy) {
        return IntStream.range(0, N / 2).parallel().mapToLong(j -> {
            int iy = 2 * j, n = 0;
            for (int ix = 0; ix < N; ix += 2) {
                int q = iy * N + ix;
                if (templateLand(cx(ix) + wx[q], cx(iy) + wy[q], k)) n++;
            }
            return n;
        }).sum() * 4 * CELL * CELL;
    }

    private static double area(boolean[] land) {
        int n = 0;
        for (boolean b : land) if (b) n++;
        return n * CELL * CELL;
    }

    private static void fillEnclosedSea(boolean[] land) {
        int NN = N * N;
        boolean[] reach = new boolean[NN];
        int[] stack = new int[NN];
        int sp = 0;
        for (int i = 0; i < N; i++) {
            for (int q : new int[]{i, (N - 1) * N + i, i * N, i * N + N - 1})
                if (!land[q] && !reach[q]) { reach[q] = true; stack[sp++] = q; }
        }
        while (sp > 0) {
            int q = stack[--sp];
            int x = q % N, y = q / N;
            if (x > 0) sp = push(land, reach, stack, sp, q - 1);
            if (x < N - 1) sp = push(land, reach, stack, sp, q + 1);
            if (y > 0) sp = push(land, reach, stack, sp, q - N);
            if (y < N - 1) sp = push(land, reach, stack, sp, q + N);
        }
        for (int q = 0; q < NN; q++) if (!land[q] && !reach[q]) land[q] = true;
    }

    private static int push(boolean[] land, boolean[] reach, int[] stack, int sp, int q) {
        if (!land[q] && !reach[q]) { reach[q] = true; stack[sp++] = q; }
        return sp;
    }

    private void paintEllipse(boolean[] grid, double[] e, boolean v) {
        int[] bb = bbox(e[0], e[1], Math.max(e[2], e[3]));
        for (int iy = bb[2]; iy <= bb[3]; iy++)
            for (int ix = bb[0]; ix <= bb[1]; ix++) {
                double x = cx(ix), y = cx(iy);
                double w = 18 * frontN.GetNoise((float) x * 2, (float) y * 2);
                if (ellipseR(x + w, y - w, e) <= 1) grid[iy * N + ix] = v;
            }
    }

    // =========================================================================
    // Relief
    // =========================================================================

    private void paintRange(float[] crest, Range rg) {
        double[][] nd = rg.nodes;
        double minx = 1e9, maxx = -1e9, miny = 1e9, maxy = -1e9, mw = 0;
        for (double[] n : nd) {
            minx = Math.min(minx, n[0]);
            maxx = Math.max(maxx, n[0]);
            miny = Math.min(miny, n[1]);
            maxy = Math.max(maxy, n[1]);
            mw = Math.max(mw, n[3]);
        }
        int x0 = Math.max(0, ix(minx - mw)), x1 = Math.min(N - 1, ix(maxx + mw));
        int y0 = Math.max(0, ix(miny - mw)), y1 = Math.min(N - 1, ix(maxy + mw));
        for (int iy = y0; iy <= y1; iy++)
            for (int ix = x0; ix <= x1; ix++) {
                double x = cx(ix), y = cx(iy);
                double best = 0;
                for (int i = 0; i + 1 < nd.length; i++) {
                    double ax = nd[i][0], ay = nd[i][1], vx = nd[i + 1][0] - ax, vy = nd[i + 1][1] - ay;
                    double l2 = vx * vx + vy * vy;
                    double t = Math.max(0, Math.min(1, ((x - ax) * vx + (y - ay) * vy) / l2));
                    double d = Math.hypot(x - ax - t * vx, y - ay - t * vy);
                    double hw = nd[i][3] * (1 - t) + nd[i + 1][3] * t;
                    if (d >= hw) continue;
                    double h = nd[i][2] * (1 - t) + nd[i + 1][2] * t;
                    double u = d / hw;
                    double rr = 0.5 + 0.5 * rough.GetNoise((float) x, (float) y);
                    double v = Math.min(4950, h * Math.pow(1 - u * u, 0.8) * (rg.base + rg.gain * rr * rr));
                    best = Math.max(best, v);
                }
                int q = iy * N + ix;
                if (best > crest[q]) crest[q] = (float) best;
            }
    }

    private void paintCone(float[] crest, double[] c) {
        int[] bb = bbox(c[0], c[1], c[2]);
        for (int iy = bb[2]; iy <= bb[3]; iy++)
            for (int ix = bb[0]; ix <= bb[1]; ix++) {
                double d = Math.hypot(cx(ix) - c[0], cx(iy) - c[1]);
                if (d >= c[2]) continue;
                double v = c[3] * Math.pow(1 - d / c[2], 1.3);
                int q = iy * N + ix;
                if (v > crest[q]) crest[q] = (float) v;
            }
    }

    private void addGauss(float[] hs, boolean[] ice, float[] dIce, double x0, double y0, double sg, double amp) {
        int[] bb = bbox(x0, y0, 3 * sg);
        for (int iy = bb[2]; iy <= bb[3]; iy++)
            for (int ix = bb[0]; ix <= bb[1]; ix++) {
                int q = iy * N + ix;
                if (!ice[q]) continue;
                double d2 = sq(cx(ix) - x0) + sq(cx(iy) - y0);
                hs[q] += (float) (amp * Math.exp(-d2 / (2 * sg * sg)) * smooth(250, 600, dIce[q] * CELL));
            }
    }

    /** D8 flow accumulation (cells) over the ice. */
    private static float[] accumulate(float[] h, boolean[] ice) {
        int NN = N * N, n = 0;
        for (boolean b : ice) if (b) n++;
        long[] key = new long[n];
        int k = 0;
        for (int q = 0; q < NN; q++)
            if (ice[q]) key[k++] = ((long) Float.floatToIntBits(Math.max(0f, h[q])) << 20) | q;
        Arrays.parallelSort(key);
        float[] acc = new float[NN];
        for (int q = 0; q < NN; q++) if (ice[q]) acc[q] = 1;
        for (int i = n - 1; i >= 0; i--) {
            int q = (int) (key[i] & 0xFFFFF);
            int x = q % N, y = q / N;
            double best = 0;
            int to = -1;
            for (int dy = -1; dy <= 1; dy++)
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dy == 0) continue;
                    int xx = x + dx, yy = y + dy;
                    if (xx < 0 || yy < 0 || xx >= N || yy >= N) continue;
                    int p = yy * N + xx;
                    if (!ice[p]) continue;
                    double drop = (h[q] - h[p]) / (dx != 0 && dy != 0 ? 1.4142 : 1);
                    if (drop > best) { best = drop; to = p; }
                }
            if (to >= 0) acc[to] += acc[q];
        }
        return acc;
    }

    // =========================================================================
    // Islands drawn in block space (true in game)
    // =========================================================================

    private void blockIslands(SplittableRandom r, boolean[] land, double ausDeg) {
        if (pangaea) {
            int n = 15 + r.nextInt(11);
            for (int i = 0; i < n; i++) {
                double ph = phiP + Math.PI + Math.toRadians(jit(r, 0, 150));
                double lat = 50 + 13 * r.nextDouble();
                double rc = coastRhoMask(land, ph);
                double rho = Math.max(rhoOfLat(lat), rc + 60);
                if (rho > rhoOfLat(46)) continue;
                double[] c = polar(rho, ph);
                addIsland(c[0], c[1], paretoArea(r, 80, 4000), 0.5 + 2.5 * r.nextDouble(), r.nextDouble() * Math.PI);
            }
            return;
        }
        Wedge wed = wedges.get(1);
        // South Shetland-type chain off the peninsula's outer coast, parallel to it
        double[] tipD = penDir(1.0);
        int ns = 12 + r.nextInt(5);
        for (int i = 0; i < ns; i++) {
            double t = 0.68 + 0.36 * i / (ns - 1.0);
            double[] at = t <= 1 ? penAt(t) : new double[]{penAt(1)[0] + tipD[0] * (t - 1) * 900, penAt(1)[1] + tipD[1] * (t - 1) * 900};
            double[] dir = penDir(Math.min(1, t));
            double out = outerSign(at, dir, wed);
            double off = penHalfWidth(Math.min(1, t)) + 100 + 50 * r.nextDouble();
            double x = at[0] - dir[1] * out * off, y = at[1] + dir[0] * out * off;
            addIsland(x, y, paretoArea(r, 150, 1500), 1.5 + 1.5 * r.nextDouble(), Math.atan2(dir[1], dir[0]) - Math.atan2(y, x));
        }
        // a fringe of small islands all along the outer coast (Biscoe, Palmer archipelago analogues)
        int nf = 10 + r.nextInt(6);
        for (int i = 0; i < nf; i++) {
            double t = 0.15 + 0.8 * (i + r.nextDouble()) / nf;
            double[] at = penAt(t), dir = penDir(t);
            double out = (r.nextDouble() < 0.8 ? 1 : -1) * outerSign(at, dir, wed);
            double area = paretoArea(r, 40, 600);
            double off = penHalfWidth(t) + 8 + 35 * r.nextDouble() + Math.sqrt(area / Math.PI);
            double x = at[0] - dir[1] * out * off, y = at[1] + dir[0] * out * off;
            addIsland(x, y, area, 1.2 + r.nextDouble(), r.nextDouble() * Math.PI);
        }
        // Anvers / Adelaide: just off the outer coast
        int na = 2 + r.nextInt(3);
        for (int i = 0; i < na; i++) {
            double t = 0.4 + 0.4 * r.nextDouble();
            double[] at = penAt(t), dir = penDir(t);
            double out = outerSign(at, dir, wed);
            double area = 500 + 4000 * r.nextDouble();
            double off = penHalfWidth(t) + 10 + 50 * r.nextDouble() + Math.sqrt(area / Math.PI);
            double x = at[0] - dir[1] * out * off, y = at[1] + dir[0] * out * off;
            addIsland(x, y, area, 1.3 + r.nextDouble(), Math.atan2(dir[1], dir[0]) - Math.atan2(y, x));
        }
        // James Ross: on the inner side near the tip
        {
            double t = 0.85 + 0.08 * r.nextDouble();
            double[] at = penAt(t), dir = penDir(t);
            double out = outerSign(at, dir, wed);
            double area = 1000 + 1500 * r.nextDouble();
            double off = penHalfWidth(t) + 15 + Math.sqrt(area / Math.PI);
            addIsland(at[0] + dir[1] * out * off, at[1] - dir[0] * out * off, area, 1.4, r.nextDouble() * Math.PI);
        }
        // the Scotia arc: South Orkney, South Sandwich, South Georgia (bulging away from the peninsula's outer side)
        double arcSide = s;
        int no = 5 + r.nextInt(4);
        double dOrk = Math.toRadians(jit(r, 15, 3)), latOrk = jit(r, 60.6, 0.4);
        for (int i = 0; i < no; i++) {
            double[] c = polar(rhoOfLat(latOrk + jit(r, 0, 0.3)), phiP + arcSide * (dOrk + Math.toRadians(jit(r, 0, 2.5))));
            addIsland(c[0], c[1], 90 + 180 * r.nextDouble(), 1 + 2 * r.nextDouble(), r.nextDouble() * Math.PI);
        }
        int nsw = 7 + r.nextInt(4);
        double dSw = Math.toRadians(jit(r, 33, 3));
        for (int i = 0; i < nsw; i++) {
            double lat = 56.2 + 3.3 * i / (nsw - 1.0);
            double ph = phiP + arcSide * (dSw + Math.toRadians(jit(r, 0, 0.6)) - Math.toRadians(2.5 * (lat - 57.8) / 1.7) * 0.4);
            double[] c = polar(rhoOfLat(lat), ph);
            addIsland(c[0], c[1], paretoArea(r, 60, 150), 1 + r.nextDouble(), r.nextDouble() * Math.PI);
        }
        {
            double lat = jit(r, 54.3, 0.6);
            double[] c = polar(rhoOfLat(lat), phiP + arcSide * Math.toRadians(jit(r, 23, 3)));
            addIsland(c[0], c[1], 3000 + 1000 * r.nextDouble(), 4.0, Math.toRadians(jit(r, -15, 10)) * arcSide);
        }
        // Peter I
        {
            double[] c = polar(rhoOfLat(jit(r, 68.7, 0.3)), phiP - s * Math.toRadians(jit(r, 45, 5)));
            addIsland(c[0], c[1], 150 + 100 * r.nextDouble(), 1.3, r.nextDouble() * Math.PI);
        }
        // Balleny: off the Ross mouth's East flank
        {
            Wedge ross = wedges.get(0);
            double sigE = sideToward(ross, polar(oE, thE));
            double ph = ross.phi + sigE * Math.toRadians(jit(r, 17, 3));
            double rc = coastRhoMask(land, ph);
            double rho = Math.max(rhoOfLat(66.5), rc + 280);
            int nb = 3 + r.nextInt(3);
            for (int i = 0; i < nb; i++) {
                double[] c = polar(rho + i * 25, ph + Math.toRadians(1.2 * i));
                addIsland(c[0], c[1], 70 + 110 * r.nextDouble(), 1.5 + r.nextDouble(), r.nextDouble() * Math.PI);
            }
        }
        // coastal islets of the East lobe
        int ni = 15 + r.nextInt(16);
        for (int i = 0; i < ni; i++) {
            double ph = thE + Math.toRadians(jit(r, 0, 110));
            double rc = coastRhoMask(land, ph);
            double area = paretoArea(r, 60, 300);
            double[] c = polar(rc + 10 + 30 * r.nextDouble() + Math.sqrt(area / Math.PI), ph);
            addIsland(c[0], c[1], area, 1 + 1.5 * r.nextDouble(), r.nextDouble() * Math.PI);
            if (!landmarks.containsKey("islet")) landmarks.put("islet", c);
        }
        // sub-polar islands in other sectors (Kerguelen + Heard, Crozet, Prince Edward, Bouvet; Macquarie)
        {
            double[] c = polar(rhoOfLat(jit(r, 49.3, 0.8)), phiP + s * Math.toRadians(jit(r, 130, 6)));
            addIsland(c[0], c[1], 6000 + 1200 * r.nextDouble(), 1.8, r.nextDouble() * Math.PI);
            double[] h = polar(rhoOfLat(jit(r, 53.1, 0.4)), phiP + s * Math.toRadians(jit(r, 133, 3)));
            addIsland(h[0], h[1], 370, 1.4, r.nextDouble() * Math.PI);
            double[] cr = polar(rhoOfLat(jit(r, 46.3, 0.4)), phiP + s * Math.toRadians(jit(r, 111, 4)));
            addIsland(cr[0], cr[1], 350, 1.5, r.nextDouble() * Math.PI);
            double[] pe = polar(rhoOfLat(jit(r, 46.9, 0.4)), phiP + s * Math.toRadians(jit(r, 98, 4)));
            addIsland(pe[0], pe[1], 330, 1.3, r.nextDouble() * Math.PI);
            double[] bo = polar(rhoOfLat(jit(r, 54.4, 0.4)), phiP + s * Math.toRadians(jit(r, 63, 5)));
            addIsland(bo[0], bo[1], 70, 1.1, r.nextDouble() * Math.PI);
            if (!Double.isNaN(ausDeg)) {
                double[] mq = polar(rhoOfLat(jit(r, 54.6, 0.5)), Math.toRadians(ausDeg + jit(r, 0, 6)));
                addIsland(mq[0], mq[1], 130, 3.0, Math.PI / 2);
            }
        }
    }

    private interface Noise2 {
        float at(float x, float y);
    }

    /** A noise on the raster, evaluated on every other cell's corner and interpolated bilinearly. */
    private static float[] coarseField(Noise2 n) {
        int M = N / 2 + 1;
        float[] c = new float[M * M];
        IntStream.range(0, M).parallel().forEach(j -> {
            for (int i = 0; i < M; i++) c[j * M + i] = n.at((float) (i * 2 * CELL - HALF), (float) (j * 2 * CELL - HALF));
        });
        float[] o = new float[N * N];
        IntStream.range(0, N).parallel().forEach(iy -> {
            double gy = (iy + 0.5) / 2;
            int j = Math.min(M - 2, (int) gy);
            double fy = gy - j;
            for (int ix = 0; ix < N; ix++) {
                double gx = (ix + 0.5) / 2;
                int i = Math.min(M - 2, (int) gx);
                double fx = gx - i;
                int q = j * M + i;
                o[iy * N + ix] = (float) ((c[q] * (1 - fx) + c[q + 1] * fx) * (1 - fy) + (c[q + M] * (1 - fx) + c[q + M + 1] * fx) * fy);
            }
        });
        return o;
    }

    private static double paretoArea(SplittableRandom r, double min, double max) {
        return Math.min(max, min / Math.pow(1 - r.nextDouble() * 0.999, 1 / 0.9));
    }

    /**
     * An island of the given area (km^2) and aspect, its long axis at angle beta from the tangential direction on
     * the globe, at (x, y) in the polar frame; turned into an ellipse in game cells (the cylindrical map stretches
     * tangential lengths by 1/cos(lat) and squeezes radial ones by cos(lat)).
     */
    private void addIsland(double x, double y, double areaKm2, double asp, double beta) {
        double rho = Math.hypot(x, y);
        if (rho < KEEP_OUT * 2) return;
        double th = Math.atan2(y, x);
        double col = th / (2 * Math.PI) * nc;
        double delta = zp * rho * rho / (2 * R * R);
        if (delta >= zp) return;
        double row = side * (zp - delta);
        double cosLat = Math.sqrt(Math.max(1e-6, 1 - sq((zp - delta) / zp)));
        double km = 2 * Math.PI * R / nc;
        double a = Math.sqrt(areaKm2 * asp / Math.PI), b = Math.sqrt(areaKm2 / (asp * Math.PI));
        // quadratic form of the ellipse on the globe (tangential, radial), mapped to game (col, row) units
        double cb = Math.cos(beta), sb = Math.sin(beta);
        double q11 = cb * cb / (a * a) + sb * sb / (b * b), q22 = sb * sb / (a * a) + cb * cb / (b * b);
        double q12 = cb * sb * (1 / (a * a) - 1 / (b * b));
        // game: tangential km = col * km * cosLat, radial km = row * km / cosLat
        double mt = km * cosLat, mr = km / cosLat;
        double g11 = q11 * mt * mt, g22 = q22 * mr * mr, g12 = -q12 * mt * mr * side;
        double tr = g11 + g22, det = g11 * g22 - g12 * g12, disc = Math.sqrt(Math.max(0, tr * tr / 4 - det));
        double l1 = tr / 2 - disc, l2 = tr / 2 + disc;   // l1 smallest: long axis
        double ang = Math.abs(g12) < 1e-12 ? (g11 <= g22 ? 0 : Math.PI / 2) : Math.atan2(l1 - g11, g12);
        double ga = 1 / Math.sqrt(l1), gb = 1 / Math.sqrt(l2);
        islands.add(new double[]{col, row, ga, gb, ang, areaKm2});
    }

    // =========================================================================
    // Sampling (polar-frame km)
    // =========================================================================

    /** Signed distance to the grounded margin (km), extended past the raster's edge. */
    double signedDistance(double x, double y) {
        double cxm = Math.max(-HALF + CELL, Math.min(HALF - CELL, x)), cym = Math.max(-HALF + CELL, Math.min(HALF - CELL, y));
        double v = bilinear(sdQ, cxm, cym) * 0.25;
        if (cxm != x || cym != y) v -= Math.hypot(x - cxm, y - cym);
        return v;
    }

    /** The ice surface (m), 0 off the ice. */
    double iceSurface(double x, double y) {
        return inside(x, y) ? bilinear(hsQ, x, y) : 0;
    }

    /** The bed of the ranges (m), 0 where there is none. */
    double rangeBed(double x, double y) {
        return inside(x, y) ? bilinear(crQ, x, y) : 0;
    }

    /** Distance into the ice sheet (km), 0 off it. */
    double iceDistance(double x, double y) {
        return inside(x, y) ? bilinear(diQ, x, y) * 0.25 : 0;
    }

    /** Ice-shelf weight 0..1. */
    double shelf(double x, double y) {
        return inside(x, y) ? bilinearB(shQ, x, y) / 250.0 : 0;
    }

    /** Ice-free (oasis, dry valley) weight 0..1. */
    double iceFree(double x, double y) {
        return inside(x, y) ? bilinearB(frQ, x, y) / 250.0 : 0;
    }

    /** Depth (m) of the sea under a shelf. */
    double shelfDepth(double x, double y) {
        return 300 + 350 * (0.5 + 0.5 * undul.GetNoise((float) (x * 0.5 + 7000), (float) (y * 0.5)));
    }

    /** The surface the climate sees and the hint is made from: the ice, or the ranges where they rise above it. */
    double surface(double x, double y) {
        return Math.max(iceSurface(x, y), rangeBed(x, y));
    }

    static boolean inside(double x, double y) {
        return Math.abs(x) < HALF - CELL && Math.abs(y) < HALF - CELL;
    }

    private static double bilinear(short[] a, double x, double y) {
        double gx = (x + HALF) / CELL - 0.5, gy = (y + HALF) / CELL - 0.5;
        int x0 = Math.max(0, Math.min(N - 2, (int) Math.floor(gx))), y0 = Math.max(0, Math.min(N - 2, (int) Math.floor(gy)));
        double fx = gx - x0, fy = gy - y0;
        int q = y0 * N + x0;
        return (a[q] * (1 - fx) + a[q + 1] * fx) * (1 - fy) + (a[q + N] * (1 - fx) + a[q + N + 1] * fx) * fy;
    }

    private static double bilinearB(byte[] a, double x, double y) {
        double gx = (x + HALF) / CELL - 0.5, gy = (y + HALF) / CELL - 0.5;
        int x0 = Math.max(0, Math.min(N - 2, (int) Math.floor(gx))), y0 = Math.max(0, Math.min(N - 2, (int) Math.floor(gy)));
        double fx = gx - x0, fy = gy - y0;
        int q = y0 * N + x0;
        return ((a[q] & 0xff) * (1 - fx) + (a[q + 1] & 0xff) * fx) * (1 - fy)
                + ((a[q + N] & 0xff) * (1 - fx) + (a[q + N + 1] & 0xff) * fx) * fy;
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    /** Distance (km) from the pole of a latitude (degrees, either sign). */
    double rhoOfLat(double latDeg) {
        double c = Math.toRadians(90 - Math.abs(latDeg));
        return 2 * R * Math.sin(c / 2);
    }

    /** Keeps a polyline's nodes out of the polar keep-out (8 degrees for ranges). */
    private double[][] keepOut(double[][] nodes) {
        double min = rhoOfLat(82);
        for (double[] n : nodes) {
            double rr = Math.hypot(n[0], n[1]);
            if (rr < min) {
                n[0] *= min / rr;
                n[1] *= min / rr;
            }
        }
        return nodes;
    }

    private static double[] polar(double rho, double ph) {
        return new double[]{rho * Math.cos(ph), rho * Math.sin(ph)};
    }

    private static double cx(int i) {
        return (i + 0.5) * CELL - HALF;
    }

    private static int ix(double x) {
        return (int) Math.floor((x + HALF) / CELL);
    }

    private static int idx(double x, double y) {
        int i = Math.max(0, Math.min(N - 1, ix(x))), j = Math.max(0, Math.min(N - 1, ix(y)));
        return j * N + i;
    }

    private static int[] bbox(double x, double y, double rad) {
        return new int[]{Math.max(0, ix(x - rad)), Math.min(N - 1, ix(x + rad)), Math.max(0, ix(y - rad)),
                Math.min(N - 1, ix(y + rad))};
    }

    /** An ellipse {x, y, a, b, angle, cos, sin}. */
    private static double[] ell(double x, double y, double a, double b, double ang) {
        return new double[]{x, y, a, b, ang, Math.cos(ang), Math.sin(ang)};
    }

    private static boolean inEllipse(double x, double y, double[] e) {
        return ellipseR(x, y, e) <= 1;
    }

    private static double ellipseR(double x, double y, double[] e) {
        double dx = x - e[0], dy = y - e[1], c = e[5], sn = e[6];
        double u = (dx * c + dy * sn) / e[2], v = (-dx * sn + dy * c) / e[3];
        return Math.sqrt(u * u + v * v);
    }

    private static double smooth(double e0, double e1, double x) {
        double t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    private static double sq(double v) {
        return v * v;
    }

    private static double jit(SplittableRandom r, double v, double amp) {
        return v + (r.nextDouble() * 2 - 1) * amp;
    }

    private static FastNoiseLite noise(int seed, float freq, int oct) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(freq);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(oct);
        n.SetFractalLacunarity(2.0f);
        n.SetFractalGain(0.5f);
        return n;
    }

    /** Euclidean distance (cells) to the nearest cell where grid == target... of the other kind. */
    private static float[] edt(boolean[] land, boolean toLand) {
        final int NN = N * N;
        final double INF = 1e18;
        double[] f = new double[NN];
        for (int q = 0; q < NN; q++) f[q] = land[q] == toLand ? 0 : INF;
        // columns
        IntStream.range(0, N).parallel().forEach(x -> {
            double[] in = new double[N], out = new double[N], z = new double[N + 1];
            int[] v = new int[N];
            for (int y = 0; y < N; y++) in[y] = f[y * N + x];
            dt1d(in, out, v, z);
            for (int y = 0; y < N; y++) f[y * N + x] = out[y];
        });
        float[] res = new float[NN];
        IntStream.range(0, N).parallel().forEach(y -> {
            double[] in = new double[N], out = new double[N], z = new double[N + 1];
            int[] v = new int[N];
            System.arraycopy(f, y * N, in, 0, N);
            dt1d(in, out, v, z);
            for (int x = 0; x < N; x++) res[y * N + x] = (float) Math.sqrt(Math.min(out[x], 4.0 * N * N));
        });
        return res;
    }

    private static void dt1d(double[] f, double[] d, int[] v, double[] z) {
        int n = f.length, k = 0;
        v[0] = 0;
        z[0] = Double.NEGATIVE_INFINITY;
        z[1] = Double.POSITIVE_INFINITY;
        for (int q = 1; q < n; q++) {
            double s = ((f[q] + q * (double) q) - (f[v[k]] + v[k] * (double) v[k])) / (2.0 * q - 2.0 * v[k]);
            while (s <= z[k]) {
                k--;
                s = ((f[q] + q * (double) q) - (f[v[k]] + v[k] * (double) v[k])) / (2.0 * q - 2.0 * v[k]);
            }
            k++;
            v[k] = q;
            z[k] = s;
            z[k + 1] = Double.POSITIVE_INFINITY;
        }
        k = 0;
        for (int q = 0; q < n; q++) {
            while (z[k + 1] < q) k++;
            d[q] = (q - v[k]) * (double) (q - v[k]) + f[v[k]];
        }
    }

    private static float[] boxBlur(float[] a, int rad) {
        float[] t = new float[a.length], o = new float[a.length];
        IntStream.range(0, N).parallel().forEach(y -> {
            double s = 0;
            int base = y * N;
            for (int x = -rad; x <= rad; x++) s += a[base + Math.max(0, Math.min(N - 1, x))];
            for (int x = 0; x < N; x++) {
                t[base + x] = (float) (s / (2 * rad + 1));
                s += a[base + Math.min(N - 1, x + rad + 1)] - a[base + Math.max(0, x - rad)];
            }
        });
        IntStream.range(0, N).parallel().forEach(x -> {
            double s = 0;
            for (int y = -rad; y <= rad; y++) s += t[Math.max(0, Math.min(N - 1, y)) * N + x];
            for (int y = 0; y < N; y++) {
                o[y * N + x] = (float) (s / (2 * rad + 1));
                s += t[Math.min(N - 1, y + rad + 1) * N + x] - t[Math.max(0, y - rad) * N + x];
            }
        });
        return o;
    }

    private static float[] maxFilter(float[] a, int rad) {
        float[] o = new float[a.length];
        IntStream.range(0, N).parallel().forEach(y -> {
            for (int x = 0; x < N; x++) {
                float m = 0;
                for (int dy = -rad; dy <= rad; dy++)
                    for (int dx = -rad; dx <= rad; dx++) {
                        int xx = x + dx, yy = y + dy;
                        if (xx < 0 || yy < 0 || xx >= N || yy >= N) continue;
                        m = Math.max(m, a[yy * N + xx]);
                    }
                o[y * N + x] = m;
            }
        });
        return o;
    }

    // =========================================================================
    // Game <-> polar frame
    // =========================================================================

    /**
     * The polar-frame position (km) of canonical (raw col, row), or null when the row is not on the land-pole side.
     * The azimuth is taken from the column modulo the period (exact east-west wrap).
     */
    double[] plane(double rawCol, double row) {
        if (row * side <= 0) return null;
        double rho = rhoOfRow(row), th = thetaOf(rawCol);
        return new double[]{rho * Math.cos(th), rho * Math.sin(th)};
    }

    /** Distance from the pole (km) of a canonical row on the land-pole side: exactly 0 on the pole line. */
    double rhoOfRow(double row) {
        double delta = Math.max(0, zp - Math.abs(row));
        return R * Math.sqrt(2 * delta / zp);
    }

    /** Azimuth of a raw column, from the column modulo the period (so col and col + period give the same). */
    double thetaOf(double rawCol) {
        double m = rawCol % nc;
        if (m < 0) m += nc;
        return 2 * Math.PI * m / nc;
    }
}
