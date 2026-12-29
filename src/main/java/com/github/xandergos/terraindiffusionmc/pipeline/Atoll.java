package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.ArrayList;
import java.util.List;

/**
 * One atoll: ground at any place round it, in metres over the sea, from a drowned volcano of the sea floor. A pure function of the
 * place and the seed, for any size of a block.
 *
 * <p>What comes from where. <b>The volcano</b> gives the middle, the size of the ring (where its shore stood when the reef began) and how deep
 * its flank lies there. <b>Growth</b> ({@link AtollSection}) gives the reef across: outer wall, flat, the slope and the terrace behind it and the
 * lagoon's floor, for the side the waves come from and for the lee. <b>The outer slope</b> below the edge is as steep and as uneven as measured at Bikini ({@link AtollSlope}). <b>The tide</b> gives the number of deep passes, from the cross-section
 * it keeps open (O'Brien's relation). <b>Eight real atolls</b> give the spread of what is drawn by the seed: how long and crooked the ring is, how long
 * the islets on it and the gaps between them are ({@link #LAND}, {@link #GAPS}). <b>Set by hand</b>: the islets' height and
 * distance from the edge, the strip where the waves break, spurs and grooves on the outer wall, the size of a pass and the heads of coral in the lagoon;
 * all of them lie within what was measured on real reefs (Emery, Tracey and Ladd 1954 for Bikini, Enewetak, Rongelap and Rongerik; Bruyere and others 2023).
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
    /** Width (m) of the strip where the waves break, in the lee; twice as wide to windward. Twenty-one traverses over the reefs of Bikini and Enewetak: 5 to 110 m, the middle one 21. */
    static final double CREST = 14;
    /** Width (m) of the quiet strip behind an islet, to the lagoon (chosen): mangroves may stand there. */
    private static final double QUIET = 25;
    /** How far outside the ring (m) the reef still counts, by then deeper than any sea floor, see {@link AtollSlope}; and the depth (m) under which no coral is laid. */
    static final double REACH = 50_000, DARK = 45;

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
    private final double[] px, pz, exposed, reach, seaward;
    private final double length, radius;
    private final AtollSection open, lee;
    private final AtollSlope slope;
    private final double deepest;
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
        double full = waveHeight(0, strong), least = waveHeight(Math.PI, strong);
        for (int i = 0; i < n; i++) {
            double tx = px[(i + 1) % n] - px[(i + n - 1) % n], tz = pz[(i + 1) % n] - pz[(i + n - 1) % n];
            exposed[i] = (waveHeight(Math.atan2(-tx, tz) - waves, strong) - least) / (full - least);
        }
        this.open = new AtollSection(v.ring, full, v.coldest, v.sinking, v.flank(), v.sunk, AtollSection.START, 1);
        this.lee = new AtollSection(v.ring, least, v.coldest, v.sinking, v.flank(), v.sunk, AtollSection.START, 1);
        this.deepest = (open.deepest() + lee.deepest()) / 2;
        double far0 = 0;
        for (int i = 0; i < n; i++) far0 = Math.max(far0, Math.hypot(px[i], pz[i]));
        this.radius = far0;
        // ---- how far inwards, and outwards, a place on the ring stays the nearest one: islets and grooves end before that, or a bend would cut them off with a wall
        this.reach = new double[n];
        this.seaward = new double[n];
        double[] clear = new double[n];
        for (int i = 0; i < n; i++) {
            double tx = px[(i + 1) % n] - px[(i + n - 1) % n], tz = pz[(i + 1) % n] - pz[(i + n - 1) % n], l = Math.hypot(tx, tz), far = 100;
            while (far < 1500 && nearest(px[i] - tz / l * (far + 25), pz[i] + tx / l * (far + 25))[0] > far + 24) far += 25;
            reach[i] = 0.7 * (far - 25);   // close to the bend's middle the shore would be steep, too
            double off = 0;
            while (off < 120 && nearest(px[i] + tz / l * (off + 20), pz[i] - tx / l * (off + 20))[0] < -off - 19) off += 20;
            seaward[i] = off;
            double no = 2560;
            for (off = 0; no - off > 20; ) {
                double mid = (off + no) / 2;
                if (nearest(px[i] + tz / l * mid, pz[i] - tx / l * mid)[0] < -mid + 1) off = mid;
                else no = mid;
            }
            // in a bend inwards the lines outwards draw together: not farther than where they have lost two fifths of their distance
            for (int w = 1; w <= 8; w *= 2) {
                double bent = inwards(px, pz, (i + n - w) % n, (i + w) % n);
                if (bent > 0) off = Math.min(off, 0.4 * 2 * w * STEP / bent);
            }
            clear[i] = off;
        }
        for (double[] far : new double[][]{reach, seaward, clear})
            for (int round = 0; round < 2; round++) {
                for (int i = 0; i < n; i++) far[(i + 1) % n] = Math.min(far[(i + 1) % n], far[i] + STEP / 2);
                for (int i = n - 1; i >= 0; i--) far[i] = Math.min(far[i], far[(i + 1) % n] + STEP / 2);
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
        this.slope = new AtollSlope(px, pz, exposed, clear, len, radius, v.ring, v.floor, passes, seed);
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

    /** By how much (radians) the ring turns inwards, against the way a circle turns, from one of its points to another. */
    private static double inwards(double[] px, double[] pz, int from, int to) {
        int n = px.length, a = (from + n - 1) % n, b = (from + 1) % n, c = (to + n - 1) % n, d = (to + 1) % n;
        double ax = px[b] - px[a], az = pz[b] - pz[a], cx = px[d] - px[c], cz = pz[d] - pz[c];
        return Math.atan2(cx * az - cz * ax, ax * cx + az * cz);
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

    /** The parts of an atoll from the open sea inwards. */
    enum Part { WALL, FRONT, GROOVE, CREST, FLAT, LEE, PASS, BACK, HEAD, FLOOR, ISLET }

    /**
     * What there is at a place: {@code in} metres inwards of the reef's outer edge (negative: outside), how {@code open} it is to the waves
     * (0 lee, 1 windward), the {@code height} (m over the sea) of all that the reef has built, how many metres an islet's shore is away, and
     * how many metres {@code along} the ring it lies.
     */
    record Place(double in, double open, double height, Part part, double ashore, double along) {
    }

    /** Ground (m over the sea) at a place in metres of the world, on the planet's own cone. */
    public double height(double x, double z) {
        double bed = v.at(Math.hypot(x - v.x, z - v.z));
        Place p = place(x, z);
        return p == null ? bed : Math.max(p.height, bed);
    }

    /** The reef at a place in metres of the world without the ground under it, or null where it is too far below to matter. */
    Place place(double x, double z) {
        x -= v.x;
        z -= v.z;
        double[] near = nearest(x, z);
        double e = near[0], s = near[1];
        if (e < -REACH) return null;
        double w = near[2] * Math.min(1, Math.max(0, 1 + e / 300));   // deep down both sides are one slope: no step where two of them meet
        double inside = Math.max(0, e), h = lee.at(inside) + w * (open.at(inside) - lee.at(inside)), rim = lee.rim() + w * (open.rim() - lee.rim()), ashore = 0;
        if (e < 0) h = slope.height(x, z, -e, s, h);
        Part part = e < 0 ? h < -DARK ? Part.WALL : Part.FRONT : e < CREST * (1 + w) ? Part.CREST : e < rim ? Part.FLAT : h > -12 ? Part.BACK : Part.FLOOR;
        if (part == Part.FRONT && e > -80) {
            // spurs and grooves: the grooves lie every 40 m or so and run out from the edge, down to the terrace where there is one
            double g = Math.min(1, (groove(s) - 0.2) / 0.6) * Math.min(1, Math.min((along(seaward, s) + e) / 40, (h + DARK) / 15));
            if (g > 0) {
                double cut = 4 * (0.3 + 0.7 * near[2]) * g * Math.min(1, Math.min(-e / 12, (e + 80) / 30)), some = slope.terrace(x, z);
                cut = (1 - some) * cut + some * Math.min(cut, Math.max(0, h + AtollSlope.TERRACE - AtollSlope.FALLS + 1));
                h -= cut;
                if (g > 0.5 && cut > 0.5) part = Part.GROOVE;
            }
        }
        if (e > -100 && e < rim + 400) {
            double[] land = islet(e, s, Math.min(rim + 40, along(reach, s)));
            if (land != null && land[0] > h) {
                h = land[0];
                ashore = land[1];
                if (h >= 0) part = Part.ISLET;
            }
            if (land != null && part == Part.FLAT && land[2] > -8) part = Part.LEE;
        }
        for (double p : passes) {
            double d = apart(s, p) - PASS / PASS_DEPTH / 2, to = Math.min(0, d) - PASS_DEPTH + 2 * Math.max(0, d);
            if (d < PASS_DEPTH && to < h) {
                h = to;
                part = Part.PASS;
            }
        }
        if (e > rim) {
            double top = head(x, z, h) - Math.max(0, rim + 250 - e) * 0.8;
            if (top > h) {
                h = top;
                part = Part.HEAD;
            }
        }
        return new Place(e, near[2], h, part, ashore, s);
    }

    /** No place farther than this (m) from the middle lies inside the ring. */
    double radius() {
        return radius;
    }

    /** The highest (m over the sea) the reef can stand {@code out} metres outside the ring; the farther, the lower. */
    double most(double out) {
        return out <= 0 ? 10 : slope.most(out);
    }

    /** From 1 in the middle of a groove to -1 in the middle of a spur, by the metres along the ring. */
    double groove(double s) {
        return Math.cos(round(s, 40 / (2 * Math.PI)) + 0.94 * Math.sin(round(s, 90)));
    }

    /** {@code s / metres}, a little more or less, so that a wave of it closes where the ring does. */
    private double round(double s, double metres) {
        double whole = 2 * Math.PI * Math.max(1, Math.rint(length / (2 * Math.PI * metres)));
        return s / length * whole;
    }

    /** Sand and rubble the waves have thrown up on the flat, a ridge to the sea and lower ground behind it: {height, metres from its shore, metres out from its shore to the lagoon}; null where there is none and more than {@link #QUIET} m behind it. */
    private double[] islet(double e, double s, double most) {
        for (double[] i : islets) {
            if (s < i[0] || s > i[1]) continue;
            double front = front(i, s), wide = wide(i, s, most - front);
            double p = e - front;
            if (p <= 0 || p >= wide + QUIET || wide <= 0) return null;
            double tip = Math.min(s - i[0], i[1] - s), behind = tip < 60 ? -1e9 : p - wide;   // (its ends lie open)
            if (p >= wide) return new double[]{-1e9, 0, behind};
            return new double[]{-0.5 + Math.min(Math.min(Math.min(p / 8, (wide - p) / 12), tip / 30), 2 + 1.5 * Math.exp(-(p - 45) * (p - 45) / 1600)),
                    Math.min(Math.min(p - 4, wide - p - 6), tip - 15), behind};
        }
        return null;
    }

    /** How far the shore of an islet lies from the reef's edge (m), and how wide the islet is there. */
    private static double front(double[] i, double s) {
        return i[3] + 30 * Math.sin(s / 170 + i[3]) + 60 * (1 - end(i, s));
    }

    private static double wide(double[] i, double s, double room) {
        double end = end(i, s);
        return Math.min(i[2] * Math.sqrt(end) + 40 * Math.sin(s / 260 + i[2]) * end, room);
    }

    private static double end(double[] i, double s) {
        double half = (i[1] - i[0]) / 2;
        return Math.min(1, Math.min(s - i[0], i[1] - s) / Math.min(250, half));
    }

    /** The share of living coral in the belt of {@link #coral}, on average, and how much more or less it is at most. */
    static final double BELT = 0.575, BELT_MORE = 0.175;

    /**
     * How much of the flat is living coral at a place on it (0 to 1). From the edge inwards, as on the traverses over the reefs of Bikini (Emery, Tracey and Ladd 1954): behind the
     * strip where the waves break a dense belt 6 to 64 m wide; lines that go on inwards from it behind the grooves; small round colonies, 10 %; the wide main flat, almost bare
     * before an islet and with a little more where the water runs through; a last strip of small ones before the beach. In the lee large heads stand all over the flat; that
     * they cover 15 % is chosen, as are the lengths of the lines and the shares of the flat each zone takes.
     *
     * @param block side of a block (m): the belt is never narrower than one and a half, or it would break into pieces; the lines are left out where they would have to be more than 12 m wide
     */
    double coral(Place at, double block) {
        double s = at.along, in = at.in - CREST * (1 + at.open), from = 6.2831853 * draw(61), and = 6.2831853 * draw(62);
        double belt = Math.max(1.5 * block, 6 * Math.exp(Math.log(64 / 6.0) * (0.5 + 0.3 * Math.sin(round(s, 140) + from) + 0.2 * Math.sin(round(s, 53) + and))));
        if (in < belt) return BELT + BELT_MORE * Math.sin(round(s, 87) + and);
        double line = Math.max(8, 1.5 * block);
        if (line <= 12 && in < belt + 70 + 30 * Math.sin(round(s, 61) + from) && groove(s) > Math.cos(Math.PI * line / 40)) return 0.5;
        double rim = lee.rim() + at.open * (open.rim() - lee.rim()), far = rim, back = 1e9;
        for (double[] i : islets) {
            if (s < i[0] || s > i[1]) continue;
            double front = front(i, s), wide = wide(i, s, Math.min(rim + 40, along(reach, s)) - front);
            if (wide > 0) {
                far = front;
                back = front + wide;
            }
        }
        boolean shore = back < 1e9;
        double all = far - CREST * (1 + at.open), q = (in - belt) / Math.max(1, all - belt), much, most = 0.3;
        if (shore && at.in > far) much = 0.03;
        else if (shore && all - in < Math.max(15, 0.06 * all)) return 0.08;
        else if (q < 0.3) much = 0.10;
        else {
            much = shore ? 0.02 : 0.05;
            most = 0.10;
        }
        // the colonies stand in groups some 50 m across with bare floor between them (chosen); each zone keeps its share on average
        double group = Math.max(0.1, 1 + 2.6 * slope.noise(s / 50, 0.5, in / 50, 4)), quiet = Math.max(0, Math.min(1, (0.5 - at.open) / 0.3));
        return Math.max(0.01, Math.min((1 - quiet) * most + quiet * 0.34, (much + quiet * Math.max(0, 0.15 - much)) * group));
    }

    private double along(double[] of, double s) {
        double at = s / length * of.length;
        int i = (int) at % of.length;
        return of[i] + (at - Math.floor(at)) * (of[(i + 1) % of.length] - of[i]);
    }

    /** Heads of coral on the lagoon's floor, their tops at any depth from 1 m under the sea to just over the floor: at most one in each square of {@link #HEADS} m. */
    private double head(double x, double z, double floor) {
        if (floor > -8) return -1e9;
        long ci = (long) Math.floor(x / HEADS), cj = (long) Math.floor(z / HEADS);
        double best = -1e9;
        for (long i = ci - 1; i <= ci + 1; i++)
            for (long j = cj - 1; j <= cj + 1; j++) {
                long k = 0x9E3779B97F4A7C15L * i + 0xC2B2AE3D27D4EB4FL * j;
                if (draw(k + 7) > 0.4) continue;
                double d = Math.hypot(x - (i + draw(k + 1)) * HEADS, z - (j + draw(k + 2)) * HEADS), top = -1 - Math.max(5, deepest - 4) * draw(k + 3), flat = 4 + 40 * draw(k + 4) * draw(k + 5);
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

    /** The heads that stand out of the lagoon's floor: x and z (m from the volcano's middle) and the top (m over the sea). */
    List<double[]> heads() {
        List<double[]> all = new ArrayList<>();
        long far = (long) Math.ceil(radius / HEADS);
        for (long i = -far - 1; i <= far; i++)
            for (long j = -far - 1; j <= far; j++) {
                long k = 0x9E3779B97F4A7C15L * i + 0xC2B2AE3D27D4EB4FL * j;
                if (draw(k + 7) > 0.4) continue;
                double x = (i + draw(k + 1)) * HEADS, z = (j + draw(k + 2)) * HEADS;
                Place p = place(x + v.x, z + v.z);
                if (p != null && p.part == Part.HEAD) all.add(new double[]{x, z, p.height});
            }
        return all;
    }

    /** Scars of slides on the outer slope: metres along the ring, half the width, how far back. */
    double[][] scars() {
        return slope.scars;
    }

    double length() {
        return length;
    }

    AtollSection section(boolean windward) {
        return windward ? open : lee;
    }
}
