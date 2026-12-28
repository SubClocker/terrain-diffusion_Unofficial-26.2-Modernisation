package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * The mid-ocean ridges of a planet's plates as segmented spreading axes, and the age of the sea floor along the
 * plates' flow lines.
 *
 * <p>Two plates P and Q that spread apart turn about their relative Euler pole E = w_P - w_Q. Sea floor moves away
 * from the ridge along small circles about E (the flow lines, which the transform faults and fracture zones follow),
 * and a ridge segment that spreads orthogonally lies on a great circle through E. In the pole's frame (colatitude
 * theta, longitude phi) a segmented ridge is therefore a staircase: segments at constant phi, offset by transform
 * faults at constant theta. The transforms are bins in theta; each bin also keeps the median phi of the divergent
 * boundary in it, to tell which ridge a point's crust came from.
 *
 * <p>Segment lengths follow Macdonald, Scheirer and Carbotte (1991, Science 253): first-order segments (bounded by
 * transform faults) 400 +- 200 km at slow and 600 +- 300 km at fast ridges; second-order segments (non-transform
 * offsets of 2-30 km) 50 +- 30 km at slow and 140 +- 90 km at fast ridges.
 *
 * <p>Age: the plates' own spread age (distance from the divergent boundary over the half rate) keeps the axis on the
 * boundary; each first-order segment is displaced along the flow lines by its own offset (transform offsets of tens
 * to a couple of hundred km), which shifts the isochrons on its flanks. Across a fracture zone the age therefore steps
 * by the offset difference over the half rate, as observed, and the step follows the small circle about the pole.
 */
final class OceanRidges implements java.io.Serializable {
    static final double R_KM = PlanetTectonics.R_KM;
    /** How far crust may lie on the other plate's side of its segment and still take its age from it (km). */
    static final double WRONG_SIDE_KM = 260;

    static final class Ridge implements java.io.Serializable {
        int p, q;
        /** Frame: e1, e2 and the relative pole e3 (unit vectors). */
        final double[] e1 = new double[3], e2 = new double[3], e3 = new double[3];
        /** Full relative angular rate (rad/Myr). */
        double omega;
        /** Bin edges in colatitude (rad, ascending), n + 1 of them. */
        double[] th;
        /** Per bin, two slots: segment longitude (rad) or NaN. */
        double[] phi;
        /** Per bin and slot: +1 if plate p lies on the side of growing phi. */
        byte[] side;
        /** Per bin edge: whether it is a first-order discontinuity (a transform fault and its fracture zone). */
        boolean[] first;
        /** Per bin: the axis offset along the flow line (km, toward plate p's side). */
        double[] delta;
    }

    final List<Ridge> ridges = new ArrayList<>();
    /** Ridges of each plate. */
    final int[][] ofPlate;

    /** What {@link #age} found: age (Myr), signed distance from the axis along the flow line (km, + on the plate's
     *  side), full spreading rate (mm/yr), along-axis position in the first-order segment 0-1, distance (km) to the
     *  nearest first-order bin edge, whether the point lies on the active transform there, ridge index, bin index,
     *  along-strike coordinate (km), across-strike coordinate (km, continuous on a segment). */
    static final class Info {
        double age, dAxis, rate, segPos, dFz, along, across;
        boolean active;
        int ridge = -1, bin;
    }

    OceanRidges(PlanetTectonics t, long seed) {
        int P = t.plates.size();
        Map<Long, List<Integer>> byPair = new HashMap<>();
        for (int i = 0; i < t.nEdge; i++) {
            if (t.eType[i] != PlanetTectonics.DIVERGENT || t.block[t.eA[i]] != 0 || t.block[t.eB[i]] != 0) continue;
            int pa = t.plate[t.eA[i]], pb = t.plate[t.eB[i]];
            long key = pa < pb ? ((long) pa << 32) | pb : ((long) pb << 32) | pa;
            byPair.computeIfAbsent(key, z -> new ArrayList<>()).add(i);
        }
        List<Long> keys = new ArrayList<>(byPair.keySet());
        keys.sort(Long::compare);
        for (long key : keys) {
            List<Integer> edges = byPair.get(key);
            if (edges.size() < 3) continue;
            int p = (int) (key >>> 32), q = (int) key;
            Ridge r = build(t, p, q, edges, new SplittableRandom(seed ^ 0x51D6E5L ^ (key * 0x9E3779B97F4A7C15L)));
            if (r != null) ridges.add(r);
        }
        List<List<Integer>> of = new ArrayList<>();
        for (int i = 0; i < P; i++) of.add(new ArrayList<>());
        for (int i = 0; i < ridges.size(); i++) {
            of.get(ridges.get(i).p).add(i);
            of.get(ridges.get(i).q).add(i);
        }
        ofPlate = new int[P][];
        for (int i = 0; i < P; i++) ofPlate[i] = of.get(i).stream().mapToInt(Integer::intValue).toArray();
    }

    private static Ridge build(PlanetTectonics t, int p, int q, List<Integer> edges, SplittableRandom rnd) {
        double[] wp = t.plates.get(p).omega, wq = t.plates.get(q).omega;
        double[] w = {wp[0] - wq[0], wp[1] - wq[1], wp[2] - wq[2]};
        double wl = Math.sqrt(PlanetTectonics.dot(w, w));
        if (wl < 1e-6) return null;
        Ridge r = new Ridge();
        r.p = p;
        r.q = q;
        for (int k = 0; k < 3; k++) r.e3[k] = w[k] / wl;
        // (no spreading slower than 10 mm/yr at the pole's equator: the ages would run away)
        r.omega = Math.max(10, wl) / R_KM;
        double[] a = Math.abs(r.e3[0]) < 0.8 ? new double[]{1, 0, 0} : new double[]{0, 1, 0};
        double[] e1 = PlanetTectonics.cross(r.e3, a);
        double l1 = Math.sqrt(PlanetTectonics.dot(e1, e1));
        for (int k = 0; k < 3; k++) r.e1[k] = e1[k] / l1;
        double[] e2 = PlanetTectonics.cross(r.e3, r.e1);
        System.arraycopy(e2, 0, r.e2, 0, 3);
        int n = edges.size();
        double[] th = new double[n], ph = new double[n];
        int[] sd = new int[n];
        double thMin = 9, thMax = -9, sinSum = 0;
        double[] v = new double[3];
        for (int j = 0; j < n; j++) {
            int i = edges.get(j);
            double[] m = t.mid(i);
            th[j] = Math.acos(Math.max(-1, Math.min(1, PlanetTectonics.dot(m, r.e3))));
            ph[j] = Math.atan2(PlanetTectonics.dot(m, r.e2), PlanetTectonics.dot(m, r.e1));
            int cp = t.plate[t.eA[i]] == p ? t.eA[i] : t.eB[i];
            t.vec(cp, v);
            double pc = Math.atan2(PlanetTectonics.dot(v, r.e2), PlanetTectonics.dot(v, r.e1));
            sd[j] = wrap(pc - ph[j]) >= 0 ? 1 : -1;
            thMin = Math.min(thMin, th[j]);
            thMax = Math.max(thMax, th[j]);
            sinSum += Math.sin(th[j]);
        }
        // the full spreading rate along the ridge (mm/yr), which sets its segmentation
        double u = r.omega * R_KM * sinSum / n;
        double fast = PlanetTectonics.smooth(40, 110, u);
        double mu1 = 400 + 200 * fast, mu2 = 50 + 90 * fast;
        double margin = 0.5 * PlanetTectonics.CELL_KM / R_KM;
        double t0 = thMin - margin, t1 = thMax + margin;
        // first-order segments, each cut into second-order ones
        List<Double> edgesTh = new ArrayList<>();
        List<Boolean> firstL = new ArrayList<>();
        List<Integer> parent = new ArrayList<>();
        double x = t0 - rnd.nextDouble() * mu1 * 0.5 / R_KM;
        int seg = 0;
        while (x < t1) {
            double len1 = Math.max(150, mu1 * (1 + 0.5 * gauss(rnd))) / R_KM;
            double end = x + len1, y = x;
            boolean firstEdge = true;
            while (y < end - 1e-9) {
                double len2 = Math.max(20, mu2 * (1 + 0.6 * gauss(rnd))) / R_KM;
                if (end - (y + len2) < 15 / R_KM) len2 = end - y;
                edgesTh.add(y);
                firstL.add(firstEdge);
                parent.add(seg);
                firstEdge = false;
                y = Math.min(end, y + len2);
            }
            x = end;
            seg++;
        }
        edgesTh.add(x);
        firstL.add(true);
        int nb = edgesTh.size() - 1;
        r.th = new double[nb + 1];
        r.first = new boolean[nb + 1];
        for (int i = 0; i <= nb; i++) {
            r.th[i] = edgesTh.get(i);
            r.first[i] = firstL.get(i);
        }
        // the segments of each first-order segment: the median phi of its boundary edges (two if the boundary
        // passes it twice, far apart)
        int nSeg = seg;
        double[][] segPhi = new double[nSeg][2];
        byte[][] segSide = new byte[nSeg][2];
        List<List<double[]>> inSeg = new ArrayList<>();
        for (int s = 0; s < nSeg; s++) inSeg.add(new ArrayList<>());
        for (int j = 0; j < n; j++) {
            int b = bin(r.th, th[j]);
            if (b < 0) continue;
            inSeg.get(parent.get(b)).add(new double[]{ph[j], sd[j]});
        }
        for (int s = 0; s < nSeg; s++) {
            segPhi[s][0] = segPhi[s][1] = Double.NaN;
            List<double[]> l = inSeg.get(s);
            if (l.isEmpty()) continue;
            // unwrap round the first value, sort, split at the largest gap if it is wide
            double ref = l.get(0)[0];
            l.sort((c, d) -> Double.compare(wrap(c[0] - ref), wrap(d[0] - ref)));
            double sinT = Math.max(0.05, Math.sin(0.5 * (r.th[0] + r.th[nb])));
            int split = -1;
            double gap = 0;
            for (int j = 1; j < l.size(); j++) {
                double g = wrap(l.get(j)[0] - ref) - wrap(l.get(j - 1)[0] - ref);
                if (g > gap) {
                    gap = g;
                    split = j;
                }
            }
            boolean two = gap * R_KM * sinT > 350 && split >= 2 && l.size() - split >= 2;
            int[][] parts = two ? new int[][]{{0, split}, {split, l.size()}} : new int[][]{{0, l.size()}};
            for (int c = 0; c < parts.length; c++) {
                int lo = parts[c][0], hi = parts[c][1];
                double med = ref + wrap(l.get((lo + hi) / 2)[0] - ref);
                int votes = 0;
                for (int j = lo; j < hi; j++) votes += (int) l.get(j)[1];
                segPhi[s][c] = wrap(med);
                segSide[s][c] = (byte) (votes >= 0 ? 1 : -1);
            }
        }
        // a first-order segment with no boundary in it takes its neighbour's (a short gap in the ridge)
        for (int pass = 0; pass < 2; pass++)
            for (int s = 0; s < nSeg; s++) {
                if (!Double.isNaN(segPhi[s][0])) continue;
                int nbS = s > 0 && !Double.isNaN(segPhi[s - 1][0]) ? s - 1 : s < nSeg - 1 && !Double.isNaN(segPhi[s + 1][0]) ? s + 1 : -1;
                if (nbS < 0 || pass == 1) continue;
                segPhi[s] = segPhi[nbS].clone();
                segSide[s] = segSide[nbS].clone();
            }
        r.phi = new double[2 * nb];
        r.side = new byte[2 * nb];
        r.delta = new double[nb];
        // first-order offsets: transform offsets of tens to a couple of hundred km (sd 45 km per segment, so
        // neighbours differ by about 50 km on average); second-order: 2-30 km, no transform fault
        double[] segDelta = new double[nSeg];
        for (int s = 0; s < nSeg; s++) segDelta[s] = Math.max(-120, Math.min(120, 45 * gauss(rnd)));
        for (int b = 0; b < nb; b++) {
            int s = parent.get(b);
            double off = r.first[b] ? 0 : (rnd.nextDouble() < 0.5 ? -1 : 1) * (1 + 14 * rnd.nextDouble());
            r.delta[b] = segDelta[s] + off;
            for (int c = 0; c < 2; c++) {
                r.phi[2 * b + c] = segPhi[s][c];
                r.side[2 * b + c] = segSide[s][c];
            }
        }
        return r;
    }

    static double wrap(double a) {
        a = a % (2 * Math.PI);
        if (a > Math.PI) a -= 2 * Math.PI;
        if (a < -Math.PI) a += 2 * Math.PI;
        return a;
    }

    /** Bin of colatitude th, or -1 outside. */
    static int bin(double[] edges, double th) {
        int n = edges.length - 1;
        if (th < edges[0] || th >= edges[n]) return -1;
        int lo = 0, hi = n;
        while (hi - lo > 1) {
            int m = (lo + hi) >>> 1;
            if (edges[m] <= th) lo = m;
            else hi = m;
        }
        return lo;
    }

    private static double gauss(SplittableRandom r) {
        return Math.sqrt(-2 * Math.log(1 - r.nextDouble())) * Math.cos(2 * Math.PI * r.nextDouble());
    }

    /**
     * Plate p's sea floor at unit vector x, whose spread age (from the plate's divergent boundary, see
     * {@link PlanetTectonics}) is {@code a} Myr: the ridge segment it came from, and its age with the segment's offset.
     * {@code lo}, {@code hi} and {@code sdKm}: the plate pair of the nearest boundary and the signed distance from it
     * (NaN if none near). Returns the age (Myr); {@code out.ridge} is -1 where no ridge of the plate reaches.
     *
     * <p>The axis stays on the plates' boundary; each first-order segment is displaced along the flow line by its own
     * offset delta (km), which moves the isochrons on its flanks: crust of plate p is younger by delta / h (h the half
     * rate), of plate q older. Near the axis the shift fades in (the age a - c S(a / 2|c|), S the smoothstep, stays
     * monotonic), so the age steps across a fracture zone by the segments' offset difference over the half rate, as
     * observed, while the ridge axis itself stays continuous.
     */
    double age(int p, double[] x, double a, int lo, int hi, double sdKm, Info out) {
        out.ridge = -1;
        if (p < 0 || p >= ofPlate.length) return a;
        Ridge best = null;
        int bestI = -1, bestB = -1, bestC = -1;
        double bestD = Double.MAX_VALUE, bestTh = 0, bestPh = 0, bestSin = 0;
        for (int pass = 0; pass < 2 && best == null; pass++)
            for (int ri : ofPlate[p]) {
                Ridge r = ridges.get(ri);
                double cz = x[0] * r.e3[0] + x[1] * r.e3[1] + x[2] * r.e3[2];
                double th = Math.acos(Math.max(-1, Math.min(1, cz)));
                int b = bin(r.th, th);
                if (b < 0) continue;
                double sinT = Math.max(1e-6, Math.sqrt(Math.max(0, 1 - cz * cz)));
                double ph = Math.atan2(x[0] * r.e2[0] + x[1] * r.e2[1] + x[2] * r.e2[2], x[0] * r.e1[0] + x[1] * r.e1[1] + x[2] * r.e1[2]);
                for (int c = 0; c < 2; c++) {
                    double ps = r.phi[2 * b + c];
                    if (Double.isNaN(ps)) continue;
                    double d = wrap(ph - ps);
                    int sp = r.side[2 * b + c] * (p == r.p ? 1 : -1);
                    double alongKm = sp * d * R_KM * sinT;
                    if (pass == 0 && alongKm < -WRONG_SIDE_KM) continue;
                    double dk = Math.abs(d) * R_KM * sinT;
                    if (dk >= bestD) continue;
                    bestD = dk;
                    best = r;
                    bestI = ri;
                    bestB = b;
                    bestC = c;
                    bestTh = th;
                    bestPh = d;
                    bestSin = sinT;
                }
            }
        if (best == null) return a;
        Ridge r = best;
        int b = bestB;
        double th = bestTh;
        double vh = 0.5 * r.omega * R_KM * bestSin;
        // distance from the axis: the boundary's own where it is this ridge's, else from the age
        boolean own = !Double.isNaN(sdKm) && ((lo == r.p && hi == r.q) || (lo == r.q && hi == r.p));
        double dAxis = own ? Math.abs(sdKm) : a * vh;
        if (own && dAxis < 60) a += (dAxis / vh - a) * (1 - PlanetTectonics.smooth(30, 60, dAxis));
        // the segment's offset, blended across its ends (sharp at transforms, gently at second-order offsets)
        int nb = r.th.length - 1;
        double dLo = (th - r.th[b]) * R_KM, dHi = (r.th[b + 1] - th) * R_KM;
        int e = dLo < dHi ? b : b + 1, other = dLo < dHi ? b - 1 : b + 1;
        double de = Math.min(dLo, dHi), w = r.first[e] ? 4 : 12;
        double dOther = other >= 0 && other < nb ? r.delta[other] : 0;
        double wN = 0.5 * (1 - PlanetTectonics.smooth(0, w, de));
        double delta = (1 - wN) * r.delta[b] + wN * dOther;
        double c = (p == r.p ? 1 : -1) * delta / Math.max(1, vh);
        if (Math.abs(c) > 1e-6) {
            double s = Math.min(1, a / (2 * Math.abs(c)));
            a = Math.max(0, a - c * s * s * (3 - 2 * s));
        }
        // the first-order segment round this bin, and the transform at its nearer end
        int sLo = b, sHi = b + 1;
        while (sLo > 0 && !r.first[sLo]) sLo--;
        while (sHi < nb && !r.first[sHi]) sHi++;
        double fLo = (th - r.th[sLo]) * R_KM, fHi = (r.th[sHi] - th) * R_KM;
        int fe = fLo < fHi ? sLo : sHi;
        double dIn = r.delta[fLo < fHi ? sLo : sHi - 1];
        double dOut = fLo < fHi ? (sLo > 0 ? r.delta[sLo - 1] : 0) : (sHi < nb ? r.delta[sHi] : 0);
        out.ridge = bestI;
        out.bin = b;
        out.age = a;
        out.dAxis = (p == r.p ? 1 : -1) * dAxis;
        out.rate = 2 * vh;
        out.segPos = (th - r.th[sLo]) / Math.max(1e-9, r.th[sHi] - r.th[sLo]);
        out.dFz = Math.min(fLo, fHi);
        // on the active transform: between the two offset axes
        out.active = fe > 0 && fe < nb && dAxis < Math.abs(dIn - dOut);
        out.along = th * R_KM;
        out.across = bestPh * R_KM * bestSin;
        return a;
    }
}
