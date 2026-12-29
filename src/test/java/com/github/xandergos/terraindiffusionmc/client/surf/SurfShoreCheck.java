package com.github.xandergos.terraindiffusionmc.client.surf;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Self-checking test (run its main with the client's resources on the class path): the surf's sheet on made-up shores
 * (inlets of 12 to 100 blocks, straight and bent, open at one end and at both; bays, tips, islands, a wild coast), at the
 * world's origin and far from it, under waves from many directions.
 * <ul>
 *   <li>No two paths beside each other cross or turn over: no folded faces.</li>
 *   <li>No water lies under the sheets of two shores, or twice under one (but for places smaller than a block).</li>
 *   <li>Level water looks up, and a low sheet therefore looks like the sea beside it. (Its normals once followed the order of
 *       the paths, which waves along a shore mix up: the sheet then shone as a wave's steep face does.)</li>
 *   <li>None of the game's own water lies open where the sheet should cover it: in the corners of the shore's blocks, which
 *       stand out over the smooth shore line, and between two parts of the sheet; and its border does not end at once.</li>
 *   <li>On a straight shore the waves lie at the breaking point as Snell's law says, from 0 to 80 degrees off the shore's
 *       normal at sea.</li>
 *   <li>On a step at the shore line no water stands before the wave's front has run over it (it would be seen from the land as
 *       a wall, for the front itself is cut off where it ends).</li>
 * </ul>
 * Its argument is a pattern for the shores' names, or "short": every shore under one sea only (Gradle's check).
 */
public class SurfShoreCheck {
    private static final int N = SurfField.N;
    private static int bad;

    /** About the distance to the shore, positive in the water. */
    private interface Shape {
        double water(double x, double z);
    }

    public static void main(String[] args) {
        double[][] places = {{0, 0}, {1715534, 1956319}, {4286217, 1723985}};
        boolean brief = args.length > 0 && args[0].equals("short");
        double[] dirs = {0, 60, 120, 200, 290};
        int n = 0;
        for (Map.Entry<String, Shape> e : shores().entrySet()) {
            if (args.length > 0 && !brief && !e.getKey().matches(args[0])) continue;
            Count c = new Count();
            if (brief) {
                double[] p = places[n % 3];
                c.add(field(e.getValue(), p, n % 2 == 0 ? 1.4 : 3.4, n % 2 == 0 ? 5.3 : 9.6, dirs[n % 5]), p);
                n++;
            } else {
                for (double[] p : places) {
                    for (double dir : dirs) {
                        c.add(field(e.getValue(), p, 1.4, 5.3, dir), p);
                        c.add(field(e.getValue(), p, 3.4, 9.6, dir), p);
                    }
                }
            }
            double seas = Math.max(1, c.seas);
            boolean ok = c.folds == 0 && c.two + c.once <= 6 && c.down < 0.02 * c.level && c.open[0] + c.open[1] < 0.02 * seas && c.open[2] < RIM * seas;
            if (!ok) bad++;
            System.out.printf("%s %-36s %3d sheets, folded %d, under two sheets %d, twice under one %d of %d, looking down %.2f %%; open squares a sea: corners %.3f, between %.3f, at the border %.2f%n",
                    ok ? "PASS" : "FAIL", e.getKey(), c.sheets, c.folds, c.two, c.once, c.points, 100 * c.down / Math.max(1, c.level), c.open[0] / seas, c.open[1] / seas, c.open[2] / seas);
        }
        planted(places[0]);
        grass(places[0]);
        step(places[0]);
        lip(places[0]);
        if (args.length == 0) for (double[] p : places) turn(p);
        System.out.println(bad == 0 ? "PASS" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    private static Map<String, Shape> shores() {
        Map<String, Shape> all = new LinkedHashMap<>();
        for (int w : new int[]{12, 25, 50, 100}) {
            for (int bend : new int[]{0, 22}) {
                for (boolean both : new boolean[]{false, true}) {
                    all.put("inlet " + w + (bend == 0 ? " straight" : " bent") + (both ? ", open at both ends" : ", open at one end"), wild(inlet(w, bend, both)));
                }
            }
        }
        all.put("round bay 30, mouth 24", wild((x, z) -> Math.max(Math.max(30 - Math.hypot(x, z), Math.min(12 - Math.abs(x), -z)), -z - 45)));
        all.put("round bay 60, mouth 50", wild((x, z) -> Math.max(Math.max(60 - Math.hypot(x, z), Math.min(25 - Math.abs(x), -z)), -z - 75)));
        all.put("tip of land, 14 wide", wild((x, z) -> z < 0 ? Math.hypot(x, z) - 7 : Math.abs(x) - 7));
        all.put("wedge of land", wild((x, z) -> 0.93 * (Math.abs(x) - 0.4 * z)));
        all.put("island of 10", (x, z) -> Math.hypot(x, z) - 5);
        all.put("island of 40", wild((x, z) -> Math.hypot(x, z) - 20));
        all.put("island of 40 and rocks", wild((x, z) -> Math.min(Math.hypot(x, z) - 20, Math.min(Math.hypot(x - 32, z) - 2, Math.hypot(x + 3, z + 40) - 3))));
        all.put("two islands", wild((x, z) -> Math.min(Math.hypot(x + 35, z) - 20, Math.hypot(x - 30, z + 10) - 14)));
        all.put("coast with an island before it", wild((x, z) -> Math.min(40 - x, Math.hypot(x + 10, z) - 9)));
        all.put("coast with bays", wild((x, z) -> 30 - x + 25 * Math.sin(z / 18)));
        all.put("straight coast", (x, z) -> 30 - x);
        all.put("wild coast", wild((x, z) -> 20 - x + 45 * SurfField.noise(x / 40 + 7, z / 40, 9) + 14 * SurfField.noise(x / 13, z / 13, 8)));
        return all;
    }

    private static Shape inlet(double wide, double bend, boolean both) {
        return (x, z) -> {
            double u = x * Math.cos(0.25) + z * Math.sin(0.25), v = -x * Math.sin(0.25) + z * Math.cos(0.25), in = 0.5 * wide - Math.abs(u - bend * Math.sin(v / 34));
            return both ? Math.max(in, Math.abs(v) - 70) : Math.max(Math.min(in, 90 - v), -v - 70);
        };
    }

    /** The same with an uneven shore line. */
    private static Shape wild(Shape s) {
        return (x, z) -> s.water(x, z) + 3 * SurfField.noise((x + 500) / 11, (z + 300) / 11, 3) + 1.2 * SurfField.noise((x + 500) / 4, (z + 300) / 4, 5);
    }

    private static SurfField field(Shape s, double[] p, double hs, double tp, double dir) {
        int ox = (int) p[0] - N / 2, oz = (int) p[1] - N / 2;
        float[] ground = new float[N * N];
        for (int j = 0; j < N; j++) {
            for (int i = 0; i < N; i++) {
                double d = s.water(i + 0.5 - N / 2, j + 0.5 - N / 2);
                ground[j * N + i] = (float) (Math.floor(d > 0 ? Math.max(-14, -0.12 * d) - 0.1 : 1 - 0.3 * d) + 0.111);
            }
        }
        return new SurfField(ox, oz, ground, new SurfField.Sea(hs, tp, Math.toRadians(dir), 6, 9.81, 3.75), null, 0.8, p[0], p[1], 100);
    }

    private static SurfMesh mesh(SurfField f, double[] p) {
        SurfMesh m = new SurfMesh();
        m.setField(f);
        SurfTrain t = new SurfTrain(5);
        double[] span = f.span();
        t.crests(f.sea.tp(), f.sea.g(), f.sea.spread());
        t.advance(20 - span[1], 63 - span[0], f.sea.hs(), f.sea.tp(), 0);
        for (double s = 58.5; s <= 60; s += 0.1) m.build(t, s, p[0], 20, p[1], 0f, 96, true);
        return m;
    }

    /** Water on the edge of a one-block step at the line while the front still waits there. */
    private static void step(double[] p) {
        SurfField f = field(shores().get("straight coast"), p, 1.4, 5.3, 0);
        SurfMesh m = new SurfMesh();
        m.setField(f);
        SurfTrain t = new SurfTrain(5);
        double[] span = f.span();
        t.crests(f.sea.tp(), f.sea.g(), f.sea.spread());
        t.advance(20 - span[1], 75 - span[0], f.sea.hs(), f.sea.tp(), 0);
        double high = 0;
        int waits = 0, over = 0;
        for (double s = 58; s <= 72; s += 0.1) {
            m.build(t, s, p[0] + 25, 3, p[1], 0f, 40, true);
            // (only what is drawn: the paths' own points of the water on the sand stay behind in the list)
            for (int i = 0; i < m.indexCount; i++) {
                int v = m.indices[i] * SurfMesh.STRIDE;
                double x = m.vertices[v + SurfMesh.X] + m.originX - p[0], y = m.vertices[v + SurfMesh.Y] + m.originY - SurfMesh.LIFT - 1.111;
                if (m.vertices[v + SurfMesh.KIND] != SurfMesh.SAND || Math.abs(x - 30) > 0.05 || y < -0.1) continue;
                float front = m.vertices[v + SurfMesh.DX];
                if (front > 0.6) over++;
                if (front < 0.02 || front > 0.25) continue;
                waits++;
                high = Math.max(high, y);
            }
        }
        boolean ok = high < 0.05 && waits > 20 && over > 20;
        if (!ok) bad++;
        System.out.printf("%s water on a step at the line before the front runs over it: %.2f blocks high at %d points (over it at %d)%n", ok ? "PASS" : "FAIL", high, waits, over);
    }

    /** The mesh marks the thrown lip, so that no crest that fades out at the sheet's border is taken for one by its number. */
    private static void lip(double[] p) {
        SurfField f = field(shores().get("straight coast"), p, 3.4, 9.6, 0);
        SurfMesh m = new SurfMesh();
        m.setField(f);
        SurfTrain t = new SurfTrain(5);
        double[] span = f.span();
        t.crests(f.sea.tp(), f.sea.g(), f.sea.spread());
        t.advance(20 - span[1], 80 - span[0], f.sea.hs(), f.sea.tp(), 0);
        int lips = 0, bare = 0, fading = 0;
        for (double s = 58; s <= 76; s += 0.25) {
            m.build(t, s, p[0] + 25, 3, p[1], 0f, 72, true);
            for (int i = 0; i < m.indexCount; i++) {
                int v = m.indices[i] * SurfMesh.STRIDE;
                float kind = m.vertices[v + SurfMesh.KIND];
                double y = m.vertices[v + SurfMesh.Y] + m.originY - SurfMesh.LIFT, off = Math.hypot(m.vertices[v + SurfMesh.X] + m.originX - p[0] - 25, m.vertices[v + SurfMesh.Z] + m.originZ - p[1]);
                boolean marked = m.vertices[v + SurfMesh.THICK] < 0;
                if (kind < 0.22f || kind > 0.345f || y < 0.25) continue;
                if (off < 72 - 24) {
                    lips++;
                    if (!marked) bare++;
                } else if (!marked) fading++;
            }
        }
        boolean ok = lips > 1000 && bare == 0 && fading > 100;
        if (!ok) bad++;
        System.out.printf("%s the thrown lip is marked: %d of its points without the mark of %d; at the border %d points of other waves have its number, without the mark%n", ok ? "PASS" : "FAIL", bare, lips, fading);
    }

    /** Grass and plants shorten the run-up, the more the rougher they are; bare sand leaves it as it is, and more water always comes further. */
    private static void grass(double[] p) {
        SurfField f = field(shores().get("straight coast"), p, 1.4, 5.3, 0);
        double[][] far = new double[3][31];
        for (int kind = 0; kind < 3; kind++) {
            SurfField g = kind == 0 ? f : field(shores().get("straight coast"), p, 1.4, 5.3, 0);
            g.rough = new byte[SurfField.N * SurfField.N];
            java.util.Arrays.fill(g.rough, kind == 0 ? 0 : kind == 1 ? SurfField.GRASS : SurfField.PLANTS);
            SurfField.Ray r = g.chains.get(0).get(g.chains.get(0).size() / 2);
            for (int k = 0; k < 31; k++) far[kind][k] = g.through(r, 0.8 * k, 0.2);
        }
        boolean ok = true;
        for (int k = 1; k < 31; k++) {
            ok &= Math.abs(far[0][k] - 0.8 * k) < 1e-6 && far[1][k] < far[0][k] && far[2][k] < far[1][k];
            for (int kind = 0; kind < 3; kind++) ok &= far[kind][k] > far[kind][k - 1];
        }
        if (!ok) bad++;
        System.out.printf("%s run-up of 24 blocks: %.1f over sand, %.1f over grass, %.1f through plants%n", ok ? "PASS" : "FAIL", far[0][30], far[1][30], far[2][30]);
    }

    /** The count must see it when faces are missing. */
    private static void planted(double[] p) {
        SurfField f = field((x, z) -> 30 - x, p, 1.4, 5.3, 0);
        SurfMesh m = mesh(f, p);
        double[] whole = open(m, f);
        // (a hole of two blocks in a face of the middle of the sheet, and one of the blocks along the shore line)
        double sea = hole(m, f, p[0] + 15, p[1] + 3), shore = hole(mesh(f, p), f, p[0] + 29.5, p[1] + 3.5);
        boolean ok = whole[0] + whole[1] == 0 && sea > 0.5 && shore > 0.2;
        if (!ok) bad++;
        System.out.printf("%s a sheet with a hole: %.2f squares open in the sea, %.2f at the shore%n", ok ? "PASS" : "FAIL", sea, shore);
    }

    private static double hole(SurfMesh m, SurfField f, double x, double z) {
        for (int i = 0; i < m.indexCount; i += 3) {
            double mx = 0, mz = 0;
            for (int q = 0; q < 3; q++) {
                mx += m.vertices[m.indices[i + q] * SurfMesh.STRIDE] / 3;
                mz += m.vertices[m.indices[i + q] * SurfMesh.STRIDE + 2] / 3;
            }
            if (Math.abs(mx + m.originX - x) < 1 && Math.abs(mz + m.originZ - z) < 1) m.indices[i + 1] = m.indices[i + 2] = m.indices[i];
        }
        double[] open = open(m, f);
        return open[0] + open[1];
    }

    /** So many squares along the sheet's border may lie open beside water that is drawn by more than 0.3 (a sea's mean). */
    private static final double RIM = 4;

    /** Places to a block, either way, at which {@link #open} looks. */
    private static final int F = 8;

    /**
     * Squares of the game's own water that no face covers though the sheet beside them is drawn (by more than 0.3; where it
     * runs out into the still sea it may end): {in blocks that touch land, on its side of the shore line; further out between
     * two parts of the sheet; along its border, where it ends too soon}.
     */
    static double[] open(SurfMesh m, SurfField f) {
        int w = N * F;
        byte[] on = new byte[w * w];   // 1: covered, 2: by water of the sheet that is drawn
        float[] v = m.vertices;
        for (int i = 0; i < m.indexCount; i += 3) {
            int a = m.indices[i] * SurfMesh.STRIDE, b = m.indices[i + 1] * SurfMesh.STRIDE, c = m.indices[i + 2] * SurfMesh.STRIDE;
            float kind = Math.max(v[a + SurfMesh.KIND], Math.max(v[b + SurfMesh.KIND], v[c + SurfMesh.KIND]));
            if (kind >= 1) continue;
            double ox = (m.originX - f.ox) * F - 0.5, oz = (m.originZ - f.oz) * F - 0.5;
            double x0 = v[a] * F + ox, z0 = v[a + 2] * F + oz, x1 = v[b] * F + ox - x0, z1 = v[b + 2] * F + oz - z0, x2 = v[c] * F + ox - x0, z2 = v[c + 2] * F + oz - z0, det = x1 * z2 - z1 * x2;
            if (Math.abs(det) < 1e-9) continue;
            for (int z = (int) Math.max(0, Math.ceil(z0 + Math.min(0, Math.min(z1, z2)))), za = (int) Math.min(w - 1, Math.floor(z0 + Math.max(0, Math.max(z1, z2)))); z <= za; z++) {
                for (int x = (int) Math.max(0, Math.ceil(x0 + Math.min(0, Math.min(x1, x2)))), xa = (int) Math.min(w - 1, Math.floor(x0 + Math.max(0, Math.max(x1, x2)))); x <= xa; x++) {
                    double p = ((x - x0) * z2 - (z - z0) * x2) / det, q = (x1 * (z - z0) - z1 * (x - x0)) / det;
                    if (p < -1e-6 || q < -1e-6 || p + q > 1 + 1e-6) continue;
                    float k = v[a + SurfMesh.KIND], here = (float) (k + p * (v[b + SurfMesh.KIND] - k) + q * (v[c + SurfMesh.KIND] - k));
                    on[z * w + x] = (byte) Math.max(on[z * w + x], here > 0.35f * 0.3f ? 2 : 1);
                }
            }
        }
        // from the sheet's edge into the open water, a block and a half at most
        int[] list = new int[w * w];
        byte[] steps = new byte[w * w];
        int n = 0;
        for (int i = w; i < w * w - w; i++) {
            if (on[i] != 0 || !water(f, i, w)) continue;
            if (on[i - 1] == 2 || on[i + 1] == 2 || on[i - w] == 2 || on[i + w] == 2) {
                steps[i] = 1;
                list[n++] = i;
            }
        }
        double[] sum = new double[3];
        for (int k = 0; k < n; k++) {
            int i = list[k], x = i % w / F, z = i / w / F;
            boolean land = false;
            for (int q = 0; q < 9; q++) land |= f.ground[Math.clamp(z + q / 3 - 1, 0, N - 1) * N + Math.clamp(x + q % 3 - 1, 0, N - 1)] >= 0;
            int kind = land ? 0 : beside(on, i, 1) && beside(on, i, -1) || beside(on, i, w) && beside(on, i, -w) ? 1 : 2;
            sum[kind] += 1.0 / F / F;
            if (steps[i] >= 12) continue;
            for (int to : new int[]{i - 1, i + 1, i - w, i + w}) {
                if (to < w || to >= w * w - w || on[to] != 0 || steps[to] != 0 || !water(f, to, w)) continue;
                steps[to] = (byte) (steps[i] + 1);
                list[n++] = to;
            }
        }
        return sum;
    }

    /** Whether the drawn sheet lies within a block of a place on that side. */
    private static boolean beside(byte[] on, int i, int step) {
        for (int k = 1; k <= F; k++) if (i + k * step >= 0 && i + k * step < on.length && on[i + k * step] == 2) return true;
        return false;
    }

    private static boolean water(SurfField f, int i, int w) {
        return f.ground[i / w / F * N + i % w / F] < 0;
    }

    private static final class Count {
        long folds, two, once, points, sheets;
        double level, down;
        int seas;
        final double[] open = new double[3];

        void add(SurfField f, double[] p) {
            sheets += f.chains.size();
            seas++;
            int[] whose = new int[2 * N * N];
            int sheet = 0;
            for (List<SurfField.Ray> chain : f.chains) {
                sheet++;
                double turn = 0;
                for (int j = 0; j + 1 < chain.size(); j++) {
                    double[][] q = quad(chain.get(j), chain.get(j + 1), 1);
                    turn += area(q, 0, 1, 3) + area(q, 2, 3, 1);
                }
                for (int j = 0; j + 1 < chain.size(); j++) {
                    SurfField.Ray a = chain.get(j), b = chain.get(j + 1);
                    for (int k = 1; k <= Math.min(a.shore, b.shore); k++) {
                        if (a.way[a.shore - k] == b.way[b.shore - k] && a.way[a.shore - k + 1] == b.way[b.shore - k + 1]) continue;
                        double[][] q = quad(a, b, k);
                        if (Math.min(area(q, 0, 1, 3) * Math.signum(turn), area(q, 2, 3, 1) * Math.signum(turn)) < -1e-3) folds++;
                        cover(q, 0, 1, 3, f, whose, sheet);
                        cover(q, 2, 3, 1, f, whose, sheet);
                    }
                }
            }
            if (f.chains.isEmpty()) return;
            SurfMesh m = mesh(f, p);
            double[] o = open(m, f);
            for (int i = 0; i < 3; i++) open[i] += o[i];
            for (int i = 0; i < m.indexCount; i += 3) {
                int a = m.indices[i] * SurfMesh.STRIDE, b = m.indices[i + 1] * SurfMesh.STRIDE, c = m.indices[i + 2] * SurfMesh.STRIDE;
                float[] v = m.vertices;
                if (v[a + SurfMesh.KIND] >= 1 || v[b + SurfMesh.KIND] >= 1 || v[c + SurfMesh.KIND] >= 1) continue;
                double ax = v[b] - v[a], ay = v[b + 1] - v[a + 1], az = v[b + 2] - v[a + 2], bx = v[c] - v[a], by = v[c + 1] - v[a + 1], bz = v[c + 2] - v[a + 2];
                double nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx, l = Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (l < 1e-3 || Math.abs(ny) < 0.98 * l) continue;
                level += l;
                if ((v[a + SurfMesh.NY] + v[b + SurfMesh.NY] + v[c + SurfMesh.NY]) / 3 < 0.8) down += l;
            }
        }

        /** Counts the places of a triangle (two to a block) that have a sheet already. */
        private void cover(double[][] q, int a, int b, int c, SurfField f, int[] whose, int sheet) {
            double[] x = q[0], z = q[1];
            for (int h = 0; h < 2; h++) {
                double px = h == 0 ? 0.231 : 0.777, pz = h == 0 ? 0.317 : 0.653;
                int x1 = (int) Math.floor(Math.max(x[a], Math.max(x[b], x[c]))), z1 = (int) Math.floor(Math.max(z[a], Math.max(z[b], z[c])));
                for (int j = (int) Math.floor(Math.min(z[a], Math.min(z[b], z[c]))); j <= z1; j++) {
                    for (int i = (int) Math.floor(Math.min(x[a], Math.min(x[b], x[c]))); i <= x1; i++) {
                        double r = edge(q, a, b, i + px, j + pz), s = edge(q, b, c, i + px, j + pz), t = edge(q, c, a, i + px, j + pz);
                        if (!(r > 0 && s > 0 && t > 0 || r < 0 && s < 0 && t < 0) || i < f.ox || j < f.oz || i >= f.ox + N || j >= f.oz + N) continue;
                        int at = (h * N + j - f.oz) * N + i - f.ox;
                        points++;
                        if (whose[at] == sheet) once++;
                        else if (whose[at] != 0) two++;
                        whose[at] = sheet;
                    }
                }
            }
        }
    }

    private static double[][] quad(SurfField.Ray a, SurfField.Ray b, int k) {
        int p = a.shore - k, q = b.shore - k;
        return new double[][]{{a.x[p + 1], a.x[p], b.x[q], b.x[q + 1]}, {a.z[p + 1], a.z[p], b.z[q], b.z[q + 1]}};
    }

    private static double area(double[][] q, int o, int a, int b) {
        return (q[0][a] - q[0][o]) * (q[1][b] - q[1][o]) - (q[1][a] - q[1][o]) * (q[0][b] - q[0][o]);
    }

    private static double edge(double[][] q, int a, int b, double x, double z) {
        return (q[0][b] - q[0][a]) * (z - q[1][a]) - (q[1][b] - q[1][a]) * (x - q[0][a]);
    }

    /** The waves' lie to a straight shore where they break, against Snell's law. */
    private static void turn(double[] p) {
        double worst = 0;
        StringBuilder all = new StringBuilder();
        for (double[] sea : new double[][]{{0.5, 3}, {1.4, 5.3}, {2.7, 8.2}, {3.5, 9.6}}) {
            for (double off : new double[]{0, 20, 50, 70, 80}) {
                SurfField f = field((x, z) -> 0.7 * (30 - x), p, sea[0], sea[1], -off);
                double sz = 0, st = 0, szz = 0, szt = 0, c = 0;
                int n = 0;
                for (List<SurfField.Ray> chain : f.chains) {
                    for (SurfField.Ray r : chain) {
                        if (Math.abs(r.z[r.shore] - p[1]) > 45) continue;
                        int k = r.shore;
                        while (k > 0 && r.depth[k] < 1.3 * sea[0] * Math.min(1, r.gain[k])) k--;
                        double z = r.z[k] - p[1];
                        sz += z;
                        st += r.time[k];
                        szz += z * z;
                        szt += z * r.time[k];
                        c += 1 / f.slowness(r.depth[k]);
                        n++;
                    }
                }
                if (n < 20) {
                    all.append(String.format(" %.1f m %.0f deg: no surf;", sea[0], off));
                    worst = 99;
                    continue;
                }
                c /= n;
                double is = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, -(szt - sz * st / n) / (szz - sz * sz / n) * c))));
                double law = Math.toDegrees(Math.asin(Math.min(1, Math.sin(Math.toRadians(off)) * c * 2 * Math.PI / (9.81 * sea[1]))));
                worst = Math.max(worst, Math.abs(is - law));
                all.append(String.format(" %.0f/%.0f", is, law));
            }
            all.append(";");
        }
        boolean ok = worst < 12;
        if (!ok) bad++;
        System.out.printf("%s waves at %.0f, %.0f lie to the shore (degrees, is/Snell):%s worst %.1f%n", ok ? "PASS" : "FAIL", p[0], p[1], all, worst);
    }
}
