package com.github.xandergos.terraindiffusionmc.village;

import java.util.ArrayList;
import java.util.List;

/**
 * One square of a settlement: its kind, its outline, the level of its ground and the places where streets come in.
 *
 * <p><b>Outline.</b> A polygon whose sides need be neither straight nor square to each other: a street that widens, the
 * wedge where two roads part, a funnel, an L, two squares joined by a neck. It is drawn in a frame of its own (u along its
 * greater length, v across) and then turned, mirrored and set down, so no two of a kind come out alike.
 *
 * <p><b>Mouths.</b> Streets come in at the corners and go on along one side, each corner the same way round, as the vanes of
 * a mill: nobody looks straight across the square and out again, and its corners seem closed.
 *
 * <p><b>Development.</b> {@link #stage} and {@link #upkeep} are values of their own beside the outline: everything that lies
 * and stands on the square follows from them, from {@link #seed} and from the tradition. A square can so be drawn at another
 * stage without a new plan.
 */
final class Plaza {
    enum Kind {
        /** A street that widens between its houses, and narrows again. */
        LENS,
        /** The wedge where a road forks. */
        FORK,
        /** Wide at one end, a street's width at the other. */
        FUNNEL,
        /** An old market place: four to eight unequal sides, closed corners, a house standing forward here and there. */
        OLD,
        /** An L, or two squares joined by a neck. */
        LINKED,
        /** A market street, long, with a row of stalls or houses down its middle. */
        LONG,
        /** A green with a pond. */
        GREEN,
        /** Two levels on a slope, a wall and stairs between them. */
        TERRACE,
        /** Open to the water. */
        QUAY,
        /** The open ground before a church. */
        CHURCH,
        /** Before the town hall: straighter than the others, laid out at one time. */
        HALL,
        /** A small court of the neighbours, with a well and one tree. */
        COURT,
        /** Where beasts and wagons are traded, at the edge of the place. */
        ANIMALS,
        /** A court behind the houses, reached through a passage. */
        PASSAGE;

        /** Whether its ground has to be level. */
        boolean flat() {
            return this == GREEN || this == HALL || this == PASSAGE || this == LINKED;
        }
    }

    /** What the ground says about an outline laid on it: its mean level, its fall, and how far it departs from a plane. */
    record Fit(double mean, double gx, double gz, double rough, int lo, int hi) {
        double fall() {
            return Math.hypot(gx, gz);
        }
    }

    final Kind kind;
    final long seed;
    /** Corners, clockwise seen from above (north up): the outside is to the left of each side. */
    final double[] xs, zs;
    /** By side: no house faces it (water, a street that passes). */
    final boolean[] open;
    int x0, z0, w, h;
    /** Middle of the outline, and the direction of its greater length. */
    double cx, cz, along;
    int area;
    /** Level of the ground at the middle, and its rise per block. */
    double level, gx, gz;
    /** TERRACE: the unit vector uphill, where the wall runs along it, and by how many blocks the upper part lies higher. */
    int ux, uz, rise;
    double cut;
    /** Where streets come in: x, z, heading into the square, streets so far. */
    final List<double[]> mouths = new ArrayList<>();
    /** The entry of the history it was laid with, 0 from the beginning. */
    int born;
    /**
     * How far it has come: 0 trodden earth and grass, 1 gravel round a well, 2 field stones where people walk, 3 cobbles with
     * gutter and a flagged edge, 4 patterns in two stones and a fountain or column, 5 all that a rich town spends.
     */
    int stage;
    /** 0 fallen into neglect to 1 well kept. */
    double upkeep = 0.7;
    /** What was chosen for it, for tools: paving, monument, edge, trees, use. */
    final String[] look = {"-", "-", "-", "-", "-"};
    private byte[] rim;

    Plaza(Kind kind, long seed, double[] xs, double[] zs, boolean[] open) {
        this.kind = kind;
        this.seed = seed;
        this.xs = xs;
        this.zs = zs;
        this.open = open;
        measure();
    }

    /** The same square with its first corner's frame moved so that it lies round (x, z): only before it is laid. */
    void move(int x, int z) {
        double dx = x + 0.5 - homeX, dz = z + 0.5 - homeZ;
        int ix = (int) Math.round(dx), iz = (int) Math.round(dz);
        for (int i = 0; i < xs.length; i++) {
            xs[i] += ix;
            zs[i] += iz;
        }
        for (double[] m : mouths) {
            m[0] += ix;
            m[1] += iz;
        }
        cx += ix;
        cz += iz;
        x0 += ix;
        z0 += iz;
        homeX += ix;
        homeZ += iz;
    }

    private double homeX, homeZ;

    Plaza copy() {
        Plaza q = new Plaza(this);
        for (double[] m : mouths) q.mouths.add(m.clone());
        return q;
    }

    private Plaza(Plaza o) {
        kind = o.kind;
        seed = o.seed;
        xs = o.xs.clone();
        zs = o.zs.clone();
        open = o.open;
        x0 = o.x0;
        z0 = o.z0;
        w = o.w;
        h = o.h;
        cx = o.cx;
        cz = o.cz;
        along = o.along;
        area = o.area;
        rim = o.rim;
        homeX = o.homeX;
        homeZ = o.homeZ;
    }

    private void measure() {
        double lx = 1e18, lz = 1e18, hx = -1e18, hz = -1e18, a2 = 0, sx = 0, sz = 0;
        int n = xs.length;
        for (int i = 0; i < n; i++) {
            lx = Math.min(lx, xs[i]);
            hx = Math.max(hx, xs[i]);
            lz = Math.min(lz, zs[i]);
            hz = Math.max(hz, zs[i]);
            int j = (i + 1) % n;
            // relative to the first corner, so that nothing is lost far from the origin
            double ax = xs[i] - xs[0], az = zs[i] - zs[0], bx = xs[j] - xs[0], bz = zs[j] - zs[0], c = ax * bz - bx * az;
            a2 += c;
            sx += (ax + bx) * c;
            sz += (az + bz) * c;
        }
        cx = xs[0] + sx / (3 * a2);
        cz = zs[0] + sz / (3 * a2);
        x0 = (int) Math.floor(lx) - 1;
        z0 = (int) Math.floor(lz) - 1;
        w = (int) Math.ceil(hx) + 1 - x0;
        h = (int) Math.ceil(hz) + 1 - z0;
        rim = new byte[w * h];
        area = 0;
        for (int z = 0; z < h; z++)
            for (int x = 0; x < w; x++) {
                double px = x0 + x + 0.5, pz = z0 + z + 0.5, d = 1e9;
                boolean in = false;
                for (int i = 0, j = n - 1; i < n; j = i++)
                    if ((zs[i] > pz) != (zs[j] > pz) && px < (xs[j] - xs[i]) * (pz - zs[i]) / (zs[j] - zs[i]) + xs[i]) in = !in;
                if (!in) continue;
                for (int i = 0, j = n - 1; i < n; j = i++) {
                    double vx = xs[j] - xs[i], vz = zs[j] - zs[i], u = Math.max(0, Math.min(1, ((px - xs[i]) * vx + (pz - zs[i]) * vz) / Math.max(1e-9, vx * vx + vz * vz)));
                    d = Distance.least(d, px - xs[i] - u * vx, pz - zs[i] - u * vz);
                }
                rim[z * w + x] = (byte) Math.min(120, 1 + (int) d);
                area++;
            }
    }

    /** Columns to the nearest side: 0 on the rim, -1 outside. */
    int rim(int x, int z) {
        x -= x0;
        z -= z0;
        return x < 0 || z < 0 || x >= w || z >= h ? -1 : rim[z * w + x] - 1;
    }

    boolean in(int x, int z) {
        return rim(x, z) >= 0;
    }

    int corners() {
        return xs.length;
    }

    /** TERRACE: columns uphill of the wall's line; negative below it. */
    double over(double x, double z) {
        return (x - cx) * ux + (z - cz) * uz - cut;
    }

    /** Walking level of a column in half blocks. */
    int lv(int x, int z) {
        if (rise > 0) return (int) Math.round(2 * level) + (over(x + 0.5, z + 0.5) > 0 ? 2 * rise : 0);
        return (int) Math.round(2 * (level + gx * (x + 0.5 - cx) + gz * (z + 0.5 - cz)));
    }

    // ================================================================================================ outlines

    /** A row of random numbers of its own. */
    static final class Row {
        private final long seed;
        private int n;

        Row(long seed) {
            this.seed = seed;
        }

        double next() {
            return SettlementIndex.unit(SettlementIndex.mix(seed, ++n, 0x51));
        }

        /** A seed for something that draws its own numbers. */
        long own() {
            return SettlementIndex.mix(seed, ++n, 0x52);
        }

        double in(double a, double b) {
            return a + (b - a) * next();
        }

        /** Of either sign, at least {@code a} and at most {@code b}. */
        double off(double a, double b) {
            double v = in(a, b);
            return next() < 0.5 ? -v : v;
        }
    }

    /** An outline in its own frame: corners clockwise (u to the right, v down) and mouths {u, v, heading}. */
    static final class Shape {
        final List<double[]> at = new ArrayList<>();
        final List<double[]> mouths = new ArrayList<>();
        /** First side that nobody builds on; -1 none. */
        int open = -1;

        Shape add(double... uv) {
            for (int i = 0; i < uv.length; i += 2) at.add(new double[]{uv[i], uv[i + 1]});
            return this;
        }

        /** A street at corner {@code i}: it comes along the line of the side that begins there. */
        Shape corner(int i) {
            double[] a = at.get(i), b = at.get((i + 1) % at.size());
            double l = Math.max(1e-6, Math.hypot(b[0] - a[0], b[1] - a[1])), dx = (b[0] - a[0]) / l, dz = (b[1] - a[1]) / l;
            mouths.add(new double[]{a[0] + dx - 2.4 * dz, a[1] + dz + 2.4 * dx, Math.atan2(dz, dx)});
            return this;
        }

        Shape mouth(double u, double v, double heading) {
            mouths.add(new double[]{u, v, heading});
            return this;
        }
    }

    /** The most a square measures on its short side: beyond it a larger one grows longer, so that the houses round it still hold it together. */
    private static final double WIDE = 30;

    /**
     * The outline of a kind with about {@code area} square blocks.
     *
     * @param straight 0 to 1: how straight its sides are
     */
    static Shape shape(Kind kind, double area, double straight, Row r) {
        Shape s = new Shape();
        double S = Math.sqrt(area), j = (1 - straight) * Math.min(3, 0.6 + S / 14);   // how far corners stray
        switch (kind) {
            case LENS -> {
                double L = Math.max(S * r.in(1.75, 2.35), area / (0.7 * WIDE)), B = area / (0.7 * L), e = 2.4, a = r.in(-0.2, -0.05) * L, b = r.in(0.08, 0.24) * L;
                double up = B * r.in(0.25, 0.7), lo = B - up;   // one side bulges more than the other
                s.add(-L / 2, -e, a, -up, b, -up * r.in(0.7, 1), L / 2, -e, L / 2, e, b + r.off(0, 3), lo * r.in(0.75, 1), a + r.off(0, 3), lo, -L / 2, e);
                s.mouth(-L / 2, 0, 0).mouth(L / 2, 0, Math.PI).corner(3 - 1);
            }
            case FORK -> {
                double L = S * r.in(1.35, 1.65), B = 2 * area / L - 2, e = 2.4, k = r.in(-0.2, 0.2) * B;
                s.add(-L / 2, -e, L * 0.05, -B * 0.27 + k * 0.4, L / 2, -B / 2 + k, L / 2 + r.in(0.5, 1 + j), r.off(0, B * 0.15), L / 2 - r.in(0, j), B / 2 + k, -L * 0.05, B * 0.29 + k * 0.4, -L / 2, e);
                s.mouth(-L / 2, 0, 0).corner(2);
                s.mouth(L / 2 - 2.5, B / 2 + k - 1, -Math.PI / 2);
            }
            case FUNNEL -> {
                double L = S * r.in(1.2, 1.55), e = Math.max(5, Math.min(14, S * r.in(0.3, 0.45)));
                L = Math.max(L, 2 * area / (WIDE + 4 + e));
                double B = 2 * area / L - e;
                double t = r.next() < 0.6 ? 0 : (B - e) * r.in(0.2, 0.5);   // a straight side, or both lean
                s.add(-L / 2, -B / 2 + t, L * 0.1, -B / 2 + t * r.in(0.25, 0.5), L / 2, -B / 2 + r.in(0, j), L / 2 + r.in(0, j), B / 2, -L * 0.1, -B / 2 + t + e + (B - e - t) * r.in(0.45, 0.65), -L / 2, -B / 2 + t + e);
                s.mouth(-L / 2, -B / 2 + t + e / 2, 0).corner(2).corner(3);
            }
            case OLD -> {
                double q = Math.max(r.in(1.05, 1.6), area / (WIDE * WIDE)), L = S * Math.sqrt(q), B = S / Math.sqrt(q);
                double[] c = {-L / 2 + r.in(0, j), -B / 2 + r.in(-j, j), L / 2 + r.in(-j, j), -B / 2 + r.in(-j / 2, j), L / 2 - r.in(-j, j), B / 2 + r.in(-j, j), -L / 2 - r.in(-j, j), B / 2 - r.in(-j / 2, j)};
                int bite = area > 220 && r.next() < 0.45 * (1 - 0.6 * straight) ? (int) (4 * r.next()) : -1;
                int[] first = new int[4];
                for (int i = 0; i < 4; i++) {
                    double ax = c[2 * i], az = c[2 * i + 1], bx = c[(2 * i + 2) % 8], bz = c[(2 * i + 3) % 8], l = Math.hypot(bx - ax, bz - az), ox = (bx - ax) / l, oz = (bz - az) / l;
                    if (i == bite) {   // a house stands forward here
                        double p = Math.min(l * 0.42, r.in(6, 10)), d = r.in(2.5, 2.5 + S / 8);
                        double[] y = c;
                        int k = (i + 3) % 4;
                        double hx = y[2 * k] - ax, hz = y[2 * k + 1] - az, hl = Math.hypot(hx, hz);
                        hx /= hl;
                        hz /= hl;
                        s.add(ax + hx * d, az + hz * d);
                        s.add(ax + hx * d + ox * p, az + hz * d + oz * p);
                        first[i] = s.at.size();
                        s.add(ax + ox * p, az + oz * p);
                    } else {
                        first[i] = s.at.size();
                        s.add(ax, az);
                    }
                    if (l > 17 && r.next() < 0.8 * (1 - straight)) {   // the side bends
                        double p = l * r.in(0.35, 0.65), o = r.in(-0.6, 1) * Math.min(3, l / 12);
                        s.add(ax + ox * p + oz * o, az + oz * p - ox * o);
                    }
                }
                for (int i = 0; i < 4; i++) s.corner(first[i]);
            }
            case HALL -> {
                double q = Math.max(r.in(1.2, 1.7), area / (WIDE * WIDE)), L = S * Math.sqrt(q), B = S / Math.sqrt(q), d = r.in(-j, j);
                s.add(-L / 2, -B / 2, L / 2, -B / 2 + d, L / 2 - r.in(-j, j), B / 2, -L / 2, B / 2);
                for (int i = 0; i < 4; i++) s.corner(i);
            }
            case LINKED -> {
                double p = r.in(0.55, 0.68), A = area * p, C = area * (1 - p), q = Math.max(r.in(1.1, 1.5), A / (WIDE * WIDE)), L = Math.sqrt(A * q), B = Math.sqrt(A / q);
                if (r.next() < 0.5) {   // an L: the second square opens at one corner of the first
                    double m = Math.sqrt(C * r.in(0.7, 1.1)), k = C / m;
                    s.add(-L / 2, -B / 2 + r.in(0, j), L / 2 + r.in(-j, j), -B / 2, L / 2, B / 2 - r.in(0, 1), L / 2 - r.in(0, j), B / 2 + k, L / 2 - m, B / 2 + k + r.in(-j, 0), L / 2 - m, B / 2, -L / 2 + r.in(0, j), B / 2 + r.in(-j, 0));
                    s.corner(0).corner(1).corner(3).corner(4).corner(6);
                } else {                // two, a street's width of neck between them
                    double m = Math.sqrt(C * 1.1), k = C / m, n = r.in(3, 5), e = 2.6, o = r.in(-0.25, 0.25) * B;
                    s.add(-L / 2, -B / 2, L / 2, -B / 2 + r.in(0, j), L / 2, o - e, L / 2 + n, o - e, L / 2 + n, o - k * 0.5, L / 2 + n + m, o - k * 0.5 + r.in(-j, j), L / 2 + n + m, o + k * 0.5, L / 2 + n, o + k * 0.5, L / 2 + n, o + e, L / 2, o + e, L / 2 - r.in(0, j), B / 2, -L / 2, B / 2 - r.in(0, j));
                    s.corner(0).corner(5).corner(6).corner(10).corner(11);
                }
            }
            case LONG -> {
                double B = Math.max(17, Math.min(25, S * r.in(0.5, 0.62))), L = area / (0.93 * B), e = r.in(0.55, 0.8), a = r.in(-0.25, 0.25) * L, d = r.off(0.5, 1 + j);
                s.add(-L / 2, -B * e / 2, a, -B / 2 - d, L / 2, -B * r.in(0.7, 1) / 2, L / 2 + r.in(-j, j), B * r.in(0.6, 0.9) / 2, a + r.off(0, 4), B / 2 - d, -L / 2 - r.in(0, j), B * e / 2);
                s.corner(0).corner(2).corner(3).corner(5);
                s.mouth(-L / 2, B * e / 2 - 2.6, 0).mouth(L / 2, -B * 0.3, Math.PI);
            }
            case GREEN -> {
                int n = 7 + (int) (3 * r.next());
                double q = r.in(1.15, 1.7), a0 = r.next() * 6, R = Math.sqrt(area / Math.PI / 0.9);
                for (int i = 0; i < n; i++) {
                    double g = -Math.PI + (i + r.in(-0.25, 0.25)) * 2 * Math.PI / n, f = R * r.in(0.86, 1.12);
                    s.add(Math.cos(g) * f * Math.sqrt(q), Math.sin(g) * f / Math.sqrt(q));
                }
                for (int i = 0; i < n; i += 2) s.corner(i);
            }
            case TERRACE -> {
                double q = r.in(0.8, 1.3), L = S * Math.sqrt(q), B = S / Math.sqrt(q);
                s.add(-L / 2 + r.in(0, j), -B / 2, L / 2 - r.in(0, j), -B / 2 + r.in(-1, 1), L / 2 + r.in(0, j), B / 2 + r.in(-1, 1), -L / 2 - r.in(-j, j), B / 2);
                for (int i = 0; i < 4; i++) s.corner(i);
            }
            default -> attached(s, kind, area, r, j);
        }
        return s;
    }

    /** Squares that lie on one side of a street or a quay: v runs away from it, the first side lies on it. */
    private static void attached(Shape s, Kind kind, double area, Row r, double j) {
        double S = Math.sqrt(area);
        double q = switch (kind) {
            case QUAY -> r.in(1.1, 1.9);
            case CHURCH -> r.in(1.35, 1.75);
            case ANIMALS -> r.in(1.1, 1.7);
            case PASSAGE -> r.in(0.8, 1.2);
            default -> r.in(0.75, 1.35);
        };
        if (kind == Kind.QUAY) q = Math.max(q, area / (WIDE * WIDE));
        double L = S * Math.sqrt(q), B = S / Math.sqrt(q);
        s.open = 0;
        double form = r.next();
        if (kind == Kind.COURT && form < 0.3) {          // deeper on one side
            double b = B * r.in(0.55, 0.75);
            s.add(-L / 2, -1.4, L / 2, -1.4, L / 2, b, L * r.in(-0.1, 0.1), b, L * r.in(-0.1, 0.1), B * 1.2, -L / 2, B * 1.2);
        } else if (kind == Kind.COURT && form < 0.5) {   // narrow mouth, wide within
            double e = Math.min(L / 2 - 1, r.in(2.4, 3.4)), n = r.in(2, 4), o = r.in(-0.3, 0.3) * L;
            o = Math.max(-L / 2 + e, Math.min(L / 2 - e, o));
            s.add(o - e, -1.4, o + e, -1.4, o + e, n, L / 2, n, L / 2 - r.in(0, 1), n + B, -L / 2 + r.in(0, 1), n + B, -L / 2, n, o - e, n);
        } else if (kind == Kind.ANIMALS || kind == Kind.QUAY && form < 0.5 || kind == Kind.CHURCH && form < 0.35) {   // a bent back
            s.add(-L / 2, -1.4, L / 2, -1.4, L / 2 + r.in(-j, 1), B - r.in(0, 1 + j), L * r.in(-0.2, 0.2), B + r.in(0, 1 + j), -L / 2 - r.in(-j, 1), B - r.in(0, 1 + j));
        } else {
            double lean = r.in(-1, 1) * j;
            s.add(-L / 2, -1.4, L / 2, -1.4, L / 2 - r.in(-j, j) * 0.7, B + lean, -L / 2 + r.in(-j, j) * 0.7, B - lean);
        }
        int n = s.at.size();
        if (kind != Kind.PASSAGE) for (int i = 2; i < n; i++) if (Math.abs(s.at.get(i)[1]) > 5) s.corner(i);
    }

    /**
     * Sets an outline down.
     *
     * @param turn   angle of its u axis
     * @param mirror whether it is mirrored first
     */
    static Plaza place(Kind kind, Shape s, double x, double z, double turn, boolean mirror, long seed) {
        int n = s.at.size();
        double[] xs = new double[n], zs = new double[n];
        boolean[] open = new boolean[n];
        double c = Math.cos(turn), d = Math.sin(turn), m = mirror ? -1 : 1;
        for (int i = 0; i < n; i++) {
            double[] p = s.at.get(mirror ? n - 1 - i : i);
            xs[i] = x + p[0] * c - p[1] * m * d;
            zs[i] = z + p[0] * d + p[1] * m * c;
            // side i runs from corner i to the next one: mirrored it is another one's
            open[i] = s.open >= 0 && (mirror ? n - 2 - i : i) == s.open;
        }
        Plaza q = new Plaza(kind, seed, xs, zs, open);
        q.along = turn;
        q.homeX = x;
        q.homeZ = z;
        for (double[] p : s.mouths) q.mouths.add(new double[]{x + p[0] * c - p[1] * m * d, z + p[0] * d + p[1] * m * c, turn + m * p[2], 0});
        return q;
    }

    // ================================================================================================ ground

    /**
     * What the ground is like under it; null where a column is not {@code free}.
     */
    Fit fit(Terrain t, Free free) {
        int step = area > 700 ? 2 : 1, n = 0, lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        double s = 0, sx = 0, sz = 0, xx = 0, xz = 0, zz = 0, xg = 0, zg = 0;
        for (int z = 0; z < h; z++)
            for (int x = 0; x < w; x++) {
                if (rim[z * w + x] == 0) continue;
                if (!free.at(x0 + x, z0 + z)) return null;
                if (step == 2 && ((x + z) & 1) != 0) continue;
                double g = t.ground(x0 + x, z0 + z), u = x0 + x + 0.5 - cx, v = z0 + z + 0.5 - cz;
                lo = Math.min(lo, (int) g);
                hi = Math.max(hi, (int) g);
                n++;
                s += g;
                sx += u;
                sz += v;
                xx += u * u;
                xz += u * v;
                zz += v * v;
                xg += u * g;
                zg += v * g;
            }
        if (n < 12) return null;
        double m = s / n, mu = sx / n, mv = sz / n, a = xx - n * mu * mu, b = xz - n * mu * mv, c = zz - n * mv * mv, p = xg - n * mu * m, q = zg - n * mv * m, det = a * c - b * b;
        double gx = (p * c - q * b) / det, gz = (q * a - p * b) / det, r = 0;
        for (int z = 0; z < h; z++)
            for (int x = 0; x < w; x++) {
                if (rim[z * w + x] == 0 || step == 2 && ((x + z) & 1) != 0) continue;
                double e = t.ground(x0 + x, z0 + z) - m - gx * (x0 + x + 0.5 - cx - mu) - gz * (z0 + z + 0.5 - cz - mv);
                r += e * e;
            }
        return new Fit(m - gx * mu - gz * mv, gx, gz, Math.sqrt(r / n), lo, hi);
    }

    interface Free {
        boolean at(int x, int z);
    }

    /** Sets the level from the ground: a plane where it falls gently, two levels where it falls more, else flat. */
    void settle(Fit f) {
        level = Math.round(f.mean);
        double g = f.fall();
        if (kind == Kind.TERRACE) {
            boolean ax = Math.abs(f.gx) >= Math.abs(f.gz);
            ux = ax ? f.gx > 0 ? 1 : -1 : 0;
            uz = ax ? 0 : f.gz > 0 ? 1 : -1;
            double len = ax ? w - 2 : h - 2;
            rise = (int) Math.max(2, Math.min(4, Math.round(Math.max(Math.abs(f.gx), Math.abs(f.gz)) * len / 2)));
            cut = Math.round(new Row(seed).in(-0.12, 0.08) * len) + 0.25;
            level = Math.round(f.mean - rise / 2.0);
            return;
        }
        if (kind.flat() || g < 0.045) return;
        double most = kind == Kind.LENS || kind == Kind.FORK ? 0.17 : 0.13, k = Math.min(1, most / g) * Math.min(1, (g - 0.02) / 0.05);
        gx = f.gx * k;
        gz = f.gz * k;
        // it falls along the blocks if it can, so that its steps are straight lines
        double less = Math.min(Math.abs(gx), Math.abs(gz)), span = Math.abs(gx) < Math.abs(gz) ? w : h;
        if (less * span < 1.7) {
            if (Math.abs(gx) < Math.abs(gz)) gx = 0;
            else gz = 0;
        }
    }
}
