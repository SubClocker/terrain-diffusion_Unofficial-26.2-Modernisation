package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.ArrayList;
import java.util.List;

/**
 * One atoll: ground at any place round it, in metres over the sea, from a drowned volcano of the sea floor. A pure function of the
 * place and the seed, for any size of a block.
 *
 * <p>What comes from where. <b>The volcano</b> gives the middle, the size of the ring (where its shore stood when the reef began) and how deep
 * its flank lies there. <b>Growth</b> ({@link AtollSection}) gives the reef across: outer wall, flat, the slope and the terrace behind it and the
 * lagoon's floor, for the side the waves come from and for the lee. <b>The tide</b> gives the number of deep passes, from the cross-section
 * it keeps open (O'Brien's relation). <b>Eight real atolls</b> give the spread of what is drawn by the seed: how long and crooked the ring is, how long
 * the islets on it and the gaps between them are ({@link #LAND}, {@link #GAPS}). <b>Set by hand</b>, without a source: the islets' height and
 * distance from the edge, spurs and grooves on the outer wall, and the heads of coral in the lagoon.
 */
public final class Atoll {
    /** From the shorelines of eight real atolls: long side less short side over their sum, sorted; and for the harmonics 3 to 12 of the logarithm of the radius what an ellipse leaves of them, sorted for each. */
    private static final double[] LONG = {.12, .12, .16, .21, .50, .52, .57, .66};
    private static final double[][] CROOKED = {
            {.009, .017, .033, .047, .049, .089, .171, .186},
            {.007, .025, .032, .041, .041, .055, .083, .194},
            {.008, .010, .024, .038, .057, .064, .070, .085},
            {.017, .018, .022, .027, .030, .036, .066, .071},
            {.007, .014, .018, .019, .037, .037, .052, .063},
            {.007, .011, .014, .017, .023, .046, .049, .079},
            {.006, .006, .015, .036, .037, .037, .040, .057},
            {.003, .009, .010, .011, .018, .018, .026, .061},
            {.001, .005, .006, .018, .019, .029, .034, .043},
            {.003, .005, .007, .009, .010, .017, .028, .045}};
    /** Lengths (m) of the runs of land and of the gaps between them on the same eight: the 0, 10, 25, 50, 75, 90, 97 and 100 % points. */
    private static final double[] AT = {0, .10, .25, .50, .75, .90, .97, 1};
    private static final double[] LAND = {200, 300, 400, 600, 1300, 2800, 5142, 40600}, GAPS = {100, 100, 300, 500, 1100, 2400, 6914, 22300};
    /** Width (m) of the islets: the middle of sixteen, and the spread of its logarithm. */
    private static final double WIDE = 285, WIDE_SPREAD = 0.45;
    /** Cross-section (m2) kept open by a tidal prism of 1 m3, and that of one pass, with its depth (m). */
    private static final double KEPT_OPEN = 6.6e-5, PASS = 6000, PASS_DEPTH = 20;
    private static final double STEP = 20, HEADS = 400;

    /** What the sea floor knows of the volcano: metres, and metres a year. */
    public record Volcano(double x, double z, double ring, double sunk, double sinking, double coldest, double floor, double height, double foot) {
        /** Height of the drowned volcano itself, by the shape the planet's sea floor gives it. */
        double at(double r) {
            return r >= foot ? floor : floor + height * Math.pow(1 - Math.pow(r / foot, 1.5), 1.8);
        }

        double flank() {
            return (at(ring - 200) - at(ring + 200)) / 400;
        }
    }

    private final Volcano v;
    private final long seed;
    private final double[] px, pz, exposed, reach;
    private final double length;
    private final AtollSection open, lee;
    private final List<double[]> islets = new ArrayList<>();
    private final double[] passes;

    /** @param waves direction (radians from +X towards +Z) the waves come from, as {@link CoastEvolution#waveClimate}, @param strong their height factor there, @param tide its range (m) */
    public Atoll(Volcano v, long seed, double waves, double strong, double tide) {
        this.v = v;
        this.seed = seed;
        // ---- the ring
        double stretch = between(LONG, draw(1)), turn = Math.PI * draw(2);
        double[] a = new double[13], b = new double[13];
        for (int m = 3; m <= 12; m++) {
            double s = between(CROOKED[m - 3], draw(10 + m)), p = 2 * Math.PI * draw(30 + m);
            a[m] = s * Math.cos(p);
            b[m] = s * Math.sin(p);
        }
        int fine = 7200;
        double[] fx = new double[fine + 1], fz = new double[fine + 1];
        double area = 0;
        for (int i = 0; i <= fine; i++) {
            double t = 2 * Math.PI * i / fine, c = Math.cos(2 * (t - turn));
            double l = -0.5 * Math.log(1 - 2 * stretch * c + stretch * stretch);
            for (int m = 3; m <= 12; m++) l += a[m] * Math.cos(m * t) + b[m] * Math.sin(m * t);
            double r = Math.exp(l);
            fx[i] = r * Math.cos(t);
            fz[i] = r * Math.sin(t);
            if (i > 0) area += (fx[i - 1] * fz[i] - fx[i] * fz[i - 1]) / 2;
        }
        double k = v.ring * Math.sqrt(Math.PI / area), len = 0;
        for (int i = 0; i <= fine; i++) {
            fx[i] *= k;
            fz[i] *= k;
            if (i > 0) len += Math.hypot(fx[i] - fx[i - 1], fz[i] - fz[i - 1]);
        }
        int n = (int) Math.max(64, Math.round(len / STEP));
        this.length = len;
        px = new double[n];
        pz = new double[n];
        exposed = new double[n];
        double s = 0;
        for (int i = 0, j = 0; i < n; i++) {
            double want = len * i / n;
            while (true) {
                double d = Math.hypot(fx[j + 1] - fx[j], fz[j + 1] - fz[j]);
                if (s + d >= want) {
                    double f = d == 0 ? 0 : (want - s) / d;
                    px[i] = fx[j] + f * (fx[j + 1] - fx[j]);
                    pz[i] = fz[j] + f * (fz[j + 1] - fz[j]);
                    break;
                }
                s += d;
                j++;
            }
        }
        // ---- the waves that reach each part of it, and the reef they make
        double most = waveHeight(0, strong), least = waveHeight(Math.PI, strong);
        for (int i = 0; i < n; i++) {
            double tx = px[(i + 1) % n] - px[(i + n - 1) % n], tz = pz[(i + 1) % n] - pz[(i + n - 1) % n];
            exposed[i] = (waveHeight(Math.atan2(-tx, tz) - waves, strong) - least) / (most - least);
        }
        this.open = new AtollSection(v.ring, most, v.coldest, v.sinking, v.flank(), v.sunk, AtollSection.START, 1);
        this.lee = new AtollSection(v.ring, least, v.coldest, v.sinking, v.flank(), v.sunk, AtollSection.START, 1);
        // ---- how far inwards a place on the ring stays the nearest one: islets end before that, or a bend would cut them off with a wall
        this.reach = new double[n];
        for (int i = 0; i < n; i++) {
            double tx = px[(i + 1) % n] - px[(i + n - 1) % n], tz = pz[(i + 1) % n] - pz[(i + n - 1) % n], l = Math.hypot(tx, tz), far = 100;
            while (far < 1500 && nearest(px[i] - tz / l * (far + 25), pz[i] + tx / l * (far + 25))[0] > far + 24) far += 25;
            reach[i] = 0.7 * (far - 25);   // close to the bend's middle the shore would be steep, too
        }
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < n; i++) reach[(i + 1) % n] = Math.min(reach[(i + 1) % n], reach[i] + STEP / 2);
            for (int i = n - 1; i >= 0; i--) reach[i] = Math.min(reach[i], reach[(i + 1) % n] + STEP / 2);
        }
        // ---- passes: as many as the tide keeps open, each at the least exposed place far enough from the others
        this.passes = new double[(int) (KEPT_OPEN * Math.PI * v.ring * v.ring * tide / PASS)];
        for (int p = 0; p < passes.length; p++) {
            double best = 1e9;
            for (int i = 0; i < n; i++) {
                double at = len * i / n, near = len;
                for (int q = 0; q < p; q++) near = Math.min(near, apart(at, passes[q]));
                double worth = exposed[i] + 0.3 * draw(1000 + (long) (at / 500)) + 4 * Math.max(0, 1 - near * 2 * passes.length / len);
                if (worth < best) {
                    best = worth;
                    passes[p] = at;
                }
            }
        }
        // ---- islets and gaps in turn, until the ring is closed
        double at = 0;
        for (int i = 0, misses = 0; misses < 20; i++) {
            double land = between(LAND, draw(5000 + 4 * i)), gap = between(GAPS, draw(5001 + 4 * i));
            if (at + land > len - 100) {   // too long for what is left of this ring: draw another
                misses++;
                continue;
            }
            islets.add(new double[]{at, at + land, WIDE * Math.exp(WIDE_SPREAD * bell(5002 + 4 * i)), 100 + 160 * draw(5003 + 4 * i)});
            at += land + gap;
        }
    }

    /** Height (m) of the waves on a coast that looks {@code off} radians away from where the wind's waves come from: the energy of all directions before it. */
    static double waveHeight(double off, double strong) {
        double e = 0;
        int n = 360;
        for (int k = 0; k < n; k++) {
            double d = 2 * Math.PI * k / n, lobe = Math.max(0, Math.cos(d));
            if (Math.cos(d - off) > 0) e += (CoastEvolution.ISO + (1 - CoastEvolution.ISO) * lobe * lobe * 4) / n;
        }
        return 2 * strong / 0.75 * Math.pow(e / (1 - CoastEvolution.ISO / 2), 1 / 2.4);
    }

    /** Ground (m over the sea) at a place in metres of the world. */
    public double height(double x, double z) {
        x -= v.x;
        z -= v.z;
        double r = Math.hypot(x, z), bed = v.at(r);
        double[] near = nearest(x, z);
        double e = near[0], s = near[1];
        if (e < -8000) return bed;
        double w = near[2] * Math.min(1, Math.max(0, 1 + e / 300));   // deep down both sides are one slope: no step where two of them meet
        // spurs and grooves: teeth of the outer wall to windward, 40 m apart, down to about 25 m
        double wall = e + (e < 5 && e > -40 ? 4 * w * Math.cos(2 * Math.PI * s / 40) * Math.min(1, Math.min((5 - e) / 10, (e + 40) / 15)) : 0);
        double h = lee.at(wall) + w * (open.at(wall) - lee.at(wall)), rim = lee.rim() + w * (open.rim() - lee.rim());
        if (e < 100 - AtollSection.OUTSIDE) h += e + AtollSection.OUTSIDE - 100;
        if (e > -100 && e < rim + 400) h = Math.max(h, islet(e, s, Math.min(rim + 40, inner(s))));
        for (double p : passes) {
            double d = apart(s, p) - PASS / PASS_DEPTH / 2;
            if (d < PASS_DEPTH) h = Math.min(h, Math.min(0, d) - PASS_DEPTH + 2 * Math.max(0, d));
        }
        if (e > rim) h = Math.max(h, head(x, z, h) - Math.max(0, rim + 250 - e) * 0.8);
        return Math.max(h, bed);
    }

    /** Sand and rubble the waves have thrown up on the flat: a ridge to the sea, lower ground behind it. Under water far below where there is none. */
    private double islet(double e, double s, double most) {
        for (double[] i : islets) {
            if (s < i[0] || s > i[1]) continue;
            double half = (i[1] - i[0]) / 2, end = Math.min(1, Math.min(s - i[0], i[1] - s) / Math.min(250, half));
            double front = i[3] + 30 * Math.sin(s / 170 + i[3]) + 60 * (1 - end), wide = Math.min(i[2] * Math.sqrt(end) + 40 * Math.sin(s / 260 + i[2]) * end, most - front);
            double p = e - front;
            if (p <= 0 || p >= wide) return -1e9;
            return -0.5 + Math.min(Math.min(Math.min(p / 8, (wide - p) / 12), Math.min(s - i[0], i[1] - s) / 30), 2 + 1.5 * Math.exp(-(p - 45) * (p - 45) / 1600));
        }
        return -1e9;
    }

    private double inner(double s) {
        double at = s / length * reach.length;
        int i = (int) at % reach.length;
        return reach[i] + (at - Math.floor(at)) * (reach[(i + 1) % reach.length] - reach[i]);
    }

    /** Heads of coral on the lagoon's floor, up to a few metres under the sea: at most one in each square of {@link #HEADS} m. */
    private double head(double x, double z, double floor) {
        if (floor > -8) return -1e9;
        long ci = (long) Math.floor(x / HEADS), cj = (long) Math.floor(z / HEADS);
        double best = -1e9;
        for (long i = ci - 1; i <= ci + 1; i++)
            for (long j = cj - 1; j <= cj + 1; j++) {
                long k = 0x9E3779B97F4A7C15L * i + 0xC2B2AE3D27D4EB4FL * j;
                if (draw(k + 7) > 0.35) continue;
                double d = Math.hypot(x - (i + draw(k + 1)) * HEADS, z - (j + draw(k + 2)) * HEADS), top = -1 - 5 * draw(k + 3), flat = 4 + 40 * draw(k + 4) * draw(k + 5);
                best = Math.max(best, top - Math.max(0, d - flat) * 1.2);
            }
        return best;
    }

    /** Metres inwards of the ring's line (negative: outside), metres along it, and how exposed the reef is there. */
    private double[] nearest(double x, double z) {
        int n = px.length, stride = 16, best = 0;
        double d2 = 1e300;
        for (int i = 0; i < n; i += stride) d2 = Math.min(d2, sq(px[i] - x) + sq(pz[i] - z));
        double reach = sq(Math.sqrt(d2) + stride * STEP), found = 1e300, along = 0, cross = 0;
        for (int i = 0; i < n; i += stride) {
            if (sq(px[i] - x) + sq(pz[i] - z) > reach) continue;
            for (int j = i - stride / 2 - 1; j <= i + stride / 2; j++) {
                int a = Math.floorMod(j, n), b = Math.floorMod(j + 1, n);
                double ux = px[b] - px[a], uz = pz[b] - pz[a], l = ux * ux + uz * uz;
                double t = Math.max(0, Math.min(1, ((x - px[a]) * ux + (z - pz[a]) * uz) / l));
                double q = sq(px[a] + t * ux - x) + sq(pz[a] + t * uz - z);
                if (q < found) {
                    found = q;
                    best = a;
                    along = t;
                    cross = ux * (z - pz[a]) - uz * (x - px[a]);
                }
            }
        }
        double d = Math.sqrt(found);
        return new double[]{cross >= 0 ? d : -d, (best + along) * length / n, exposed[best] + along * (exposed[(best + 1) % n] - exposed[best])};
    }

    private double apart(double a, double b) {
        double d = Math.abs(a - b);
        return Math.min(d, length - d);
    }

    private static double sq(double a) {
        return a * a;
    }

    private static double between(double[] table, double q) {
        if (table != LAND && table != GAPS) {
            double p = q * (table.length - 1);
            int i = Math.min(table.length - 2, (int) p);
            return table[i] + (p - i) * (table[i + 1] - table[i]);
        }
        int i = 0;
        while (i < AT.length - 2 && q > AT[i + 1]) i++;
        double f = (q - AT[i]) / (AT[i + 1] - AT[i]);
        return Math.exp(Math.log(table[i]) + f * (Math.log(table[i + 1]) - Math.log(table[i])));
    }

    private double draw(long what) {
        long h = seed * 0x9E3779B97F4A7C15L + what * 0xBF58476D1CE4E5B9L + 0x94D049BB133111EBL;
        h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 27) * 0x94D049BB133111EBL;
        return ((h ^ h >>> 31) >>> 11) * 0x1.0p-53;
    }

    private double bell(long what) {
        return Math.sqrt(-2 * Math.log(1 - draw(3 * what + 100_000))) * Math.cos(2 * Math.PI * draw(3 * what + 100_001));
    }

    // ---- for checks and pictures

    double[][] ring() {
        return new double[][]{px, pz, exposed};
    }

    List<double[]> islets() {
        return islets;
    }

    double[] passes() {
        return passes;
    }

    double length() {
        return length;
    }

    AtollSection section(boolean windward) {
        return windward ? open : lee;
    }
}
