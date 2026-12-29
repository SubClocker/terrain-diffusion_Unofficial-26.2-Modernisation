package com.github.xandergos.terraindiffusionmc.village;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The free ground of one square: where people and carts cross it between its mouths, and so where a well, a tree or a stall
 * can stand. What stands on a square stands beside these ways, seldom in its middle.
 */
final class PlazaGround {
    /** A place where people come onto the square: a column, whether carts use it, and the open row of the edge it belongs to with its length. */
    record Mouth(int x, int z, boolean main, int wide, int row) {
    }

    final Plaza q;
    final Layout l;
    final List<Mouth> mouths = new ArrayList<>();
    /** Columns that stay free: the ways between the mouths. */
    final boolean[] way;
    /** Columns from the middle line of the nearest way, 99 for none within a dozen. */
    final byte[] near;
    private int[] body, ring, clear;

    PlazaGround(Layout l, Plaza q, List<Way> ways) {
        this.q = q;
        this.l = l;
        way = new boolean[q.w * q.h];
        near = new byte[q.w * q.h];
        Arrays.fill(near, (byte) 99);
        mouths(ways);
        int n = mouths.size();
        for (int a = 0; a < n; a++)
            for (int b = a + 1; b < n; b++) {
                Mouth m = mouths.get(a), o = mouths.get(b);
                boolean main = m.main && o.main;
                // a street along a side joins the places on it by itself, and one crosses from it straight over
                if (m.row == o.row || !first(m, o) && !first(o, m)) continue;
                // on a small square with many mouths a lane leads to the main way and to the lane farthest off
                if (!main && n > 4 && !pair(m, o) && !pair(o, m)) continue;
                boolean large = !main && q.area > 420;   // where there is room all round, lanes fall in with the main way
                path(m, o, main ? 2.2 : 1.3, large);
            }
        entering(ways);
        count();
    }

    /** The first blocks of each street on the square are kept free along its own line. */
    private void entering(List<Way> ways) {
        for (Way w : ways)
            for (int k = 0; k < w.r.n; k++) {
                int cx = (int) Math.floor(w.r.x[k]), cz = (int) Math.floor(w.r.z[k]);
                if (!q.in(cx, cz) || q.rim(cx, cz) > 6) continue;
                for (int z = cz - 2; z <= cz + 2; z++)
                    for (int x = cx - 2; x <= cx + 2; x++) if (q.in(x, z) && Math.hypot(x + 0.5 - w.r.x[k], z + 0.5 - w.r.z[k]) < 1.6) way[i(x, z)] = true;
            }
    }

    int i(int x, int z) {
        return (z - q.z0) * q.w + x - q.x0;
    }

    /** Whether {@code o} is of its row the nearest to {@code m}. */
    private boolean first(Mouth m, Mouth o) {
        double d = Math.hypot(o.x - m.x, o.z - m.z);
        for (Mouth e : mouths) if (e != o && e.row == o.row && Math.hypot(e.x - m.x, e.z - m.z) < d) return false;
        return true;
    }

    private boolean pair(Mouth m, Mouth o) {
        Mouth near = null, far = null;
        for (Mouth e : mouths) {
            if (e == m) continue;
            double d = Math.hypot(e.x - m.x, e.z - m.z);
            if (e.main && (near == null || d < Math.hypot(near.x - m.x, near.z - m.z))) near = e;
            if (far == null || d > Math.hypot(far.x - m.x, far.z - m.z)) far = e;
        }
        return o == near || o == far && (near == null || q.area <= 420);
    }

    private void mouths(List<Way> ways) {
        boolean[] rim = new boolean[q.w * q.h], seen = new boolean[q.w * q.h];
        byte[] rank = new byte[q.w * q.h];
        for (int z = q.z0; z < q.z0 + q.h; z++)
            for (int x = q.x0; x < q.x0 + q.w; x++) {
                if (l.at(x, z) != Layout.SQUARE || !q.in(x, z)) continue;
                for (int d = 0; d < 4; d++) {
                    int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = z + (d == 2 ? 1 : d == 3 ? -1 : 0);
                    byte k = l.at(nx, nz);
                    if (q.in(nx, nz) && k == Layout.SQUARE || k != Layout.STREET && k != Layout.QUAY && k != Layout.BRIDGE) continue;
                    int o = l.owner[l.t.i(nx, nz)], r = k == Layout.QUAY ? 0 : o >= 1 && o <= ways.size() ? ways.get(o - 1).rank : 1;
                    if (!rim[i(x, z)] || r < rank[i(x, z)]) rank[i(x, z)] = (byte) r;
                    rim[i(x, z)] = true;
                }
            }
        for (int s = 0; s < rim.length; s++) {
            if (!rim[s] || seen[s]) continue;
            List<Integer> part = new ArrayList<>(List.of(s));
            seen[s] = true;
            int best = 9;
            for (int e = 0; e < part.size(); e++) {
                int c = part.get(e), cx = c % q.w, cz = c / q.w;
                best = Math.min(best, rank[c]);
                for (int dz = -1; dz <= 1; dz++)
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = cx + dx, nz = cz + dz, j = nz * q.w + nx;
                        if (nx < 0 || nz < 0 || nx >= q.w || nz >= q.h || !rim[j] || seen[j]) continue;
                        seen[j] = true;
                        part.add(j);
                    }
            }
            // the ends of the row, and what lies between them
            double mx = 0, mz = 0;
            for (int c : part) {
                mx += c % q.w;
                mz += c / q.w;
            }
            mx /= part.size();
            mz /= part.size();
            int a = far(part, mx, mz), b = far(part, a % q.w, a / q.w), len = part.size();
            double[] at = len <= 11 ? new double[]{0.5} : len <= 22 ? new double[]{0.22, 0.78} : new double[]{0.14, 0.86};
            for (double f : at) {
                double tx = a % q.w + (b % q.w - a % q.w) * f, tz = a / q.w + (b / q.w - a / q.w) * f, bd = 1e9;
                int to = s;
                for (int c : part) {
                    double d = Math.hypot(c % q.w - tx, c / q.w - tz);
                    if (d < bd) {
                        bd = d;
                        to = c;
                    }
                }
                mouths.add(new Mouth(q.x0 + to % q.w, q.z0 + to / q.w, best == 0, len, s));
            }
        }
    }

    private int far(List<Integer> part, double x, double z) {
        int to = part.get(0);
        double best = -1;
        for (int c : part) {
            double d = Math.hypot(c % q.w - x, c / q.w - z);
            if (d > best) {
                best = d;
                to = c;
            }
        }
        return to;
    }

    /**
     * The middle row of a long market street, where stalls, trees and fountains stand with a way on both sides, open every
     * twenty blocks to cross over.
     */
    boolean isle(int x, int z) {
        if (q.kind != Plaza.Kind.LONG || q.rim(x, z) < 5) return false;
        double dx = x + 0.5 - q.cx, dz = z + 0.5 - q.cz, c = Math.cos(q.along), s = Math.sin(q.along);
        return Math.abs(dz * c - dx * s) < 2.6 && Math.floorMod((int) Math.floor(dx * c + dz * s) + 8, 20) < 16;
    }

    private boolean pass(int x, int z) {
        return !isle(x, z) && q.in(x, z) && l.at(x, z) == Layout.SQUARE && !l.taken(x, z);
    }

    /** Whether one can walk straight, with a block to spare on either side. */
    private boolean sees(double ax, double az, double bx, double bz, double r) {
        double len = Math.hypot(bx - ax, bz - az), ux = (bx - ax) / Math.max(1e-9, len), uz = (bz - az) / Math.max(1e-9, len);
        for (double s = 0; s <= len; s += 0.5)
            for (double o = -r; o <= r; o += r) {
                int x = (int) Math.floor(ax + ux * s - uz * o), z = (int) Math.floor(az + uz * s + ux * o);
                if (o != 0 && (s < 3 || s > len - 3)) continue;
                if (!pass(x, z) || o == 0 && r > 1.4 && s >= 3 && s <= len - 3 && !broad(x, z)) return false;
                if (o == 0 && l.stair[l.t.i(x, z)] != 0 && Math.abs(ux * q.ux + uz * q.uz) < 0.9) return false;
            }
        return true;
    }

    /** Whether a cart three wide can stand with its middle there. */
    private boolean broad(int x, int z) {
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) if ((dx | dz) != 0 && !pass(x + dx, z + dz)) return false;
        return true;
    }

    private void path(Mouth a, Mouth b, double r, boolean join) {
        List<double[]> pts = new ArrayList<>();
        if (!join && sees(a.x + 0.5, a.z + 0.5, b.x + 0.5, b.z + 0.5, r - 0.4)) {
            pts.add(new double[]{a.x + 0.5, a.z + 0.5});
            pts.add(new double[]{b.x + 0.5, b.z + 0.5});
        } else {
            int[] back = search(a, b, r > 1.5, join ? 0.7f : 0.12f);
            if (back == null) return;
            List<double[]> raw = new ArrayList<>();
            for (int c = i(b.x, b.z); c >= 0; c = back[c]) raw.add(new double[]{q.x0 + c % q.w + 0.5, q.z0 + c / q.w + 0.5});
            for (int e = 0; e < raw.size(); ) {
                pts.add(raw.get(e));
                int to = e + 1;
                for (int f = raw.size() - 1; f > e + 1; f--) if (sees(raw.get(e)[0], raw.get(e)[1], raw.get(f)[0], raw.get(f)[1], r - 0.4)) {
                    to = f;
                    break;
                }
                if (e == raw.size() - 1) break;
                e = Math.min(raw.size() - 1, to);
            }
        }
        for (int e = 1; e < pts.size(); e++) {
            double[] u = pts.get(e - 1), v = pts.get(e);
            double len = Math.hypot(v[0] - u[0], v[1] - u[1]);
            for (int z = (int) Math.min(u[1], v[1]) - 4; z <= Math.max(u[1], v[1]) + 4; z++)
                for (int x = (int) Math.min(u[0], v[0]) - 4; x <= Math.max(u[0], v[0]) + 4; x++) {
                    if (!q.in(x, z)) continue;
                    double f = len < 1e-6 ? 0 : Math.max(0, Math.min(1, ((x + 0.5 - u[0]) * (v[0] - u[0]) + (z + 0.5 - u[1]) * (v[1] - u[1])) / (len * len)));
                    double d = Math.hypot(x + 0.5 - u[0] - f * (v[0] - u[0]), z + 0.5 - u[1] - f * (v[1] - u[1]));
                    int c = i(x, z);
                    if (d <= r) way[c] = true;
                    near[c] = (byte) Math.min(near[c], (int) (d + 0.5));
                }
        }
    }

    private int[] search(Mouth a, Mouth b, boolean carts, float fresh) {
        float[] cost = new float[q.w * q.h];
        int[] back = new int[cost.length];
        Arrays.fill(cost, 1e9f);
        Arrays.fill(back, -1);
        java.util.PriorityQueue<long[]> open = new java.util.PriorityQueue<>((p, o) -> p[0] != o[0] ? Long.compare(p[0], o[0]) : Long.compare(p[1], o[1]));
        int from = i(a.x, a.z), to = i(b.x, b.z);
        cost[from] = 0;
        open.add(new long[]{0, from});
        while (!open.isEmpty()) {
            int c = (int) open.poll()[1], cx = q.x0 + c % q.w, cz = q.z0 + c / q.w;
            if (c == to) return back;
            for (int dz = -1; dz <= 1; dz++)
                for (int dx = -1; dx <= 1; dx++) {
                    int nx = cx + dx, nz = cz + dz;
                    if (dx == 0 && dz == 0 || !pass(nx, nz) || dx != 0 && dz != 0 && (!pass(nx, cz) || !pass(cx, nz))) continue;
                    int j = i(nx, nz);
                    boolean stair = l.stair[l.t.i(nx, nz)] != 0;
                    if (stair && dx * q.uz + dz * q.ux != 0) continue;
                    int tight = 0;
                    for (int d = 0; d < 4; d++) if (!pass(nx + (d == 0 ? 1 : d == 1 ? -1 : 0), nz + (d == 2 ? 1 : d == 3 ? -1 : 0))) tight++;
                    float to2 = cost[c] + (dx != 0 && dz != 0 ? 1.414f : 1) * (1 + 1.4f * tight + (stair ? carts ? 60 : 1.5f : 0) + (carts && !broad(nx, nz) ? 5 : 0)) + (near[j] > 1 ? fresh : 0);
                    if (to2 >= cost[j]) continue;
                    cost[j] = to2;
                    back[j] = c;
                    open.add(new long[]{(long) (to2 * 1000), j});
                }
        }
        return null;
    }

    // ================================================================================================ where things can stand

    /** To be called again after something was put down. */
    void count() {
        int W = q.w + 1;
        body = new int[W * (q.h + 1)];
        ring = new int[W * (q.h + 1)];
        clear = new int[q.w * q.h];
        for (int z = 0; z < q.h; z++)
            for (int x = 0; x < q.w; x++) {
                int wx = q.x0 + x, wz = q.z0 + z, i = z * q.w + x;
                boolean walk = l.walkable(wx, wz) && !l.taken(wx, wz), can = walk && free(wx, wz);
                body[(z + 1) * W + x + 1] = body[z * W + x + 1] + body[(z + 1) * W + x] - body[z * W + x] + (can ? 0 : 1);
                ring[(z + 1) * W + x + 1] = ring[z * W + x + 1] + ring[(z + 1) * W + x] - ring[z * W + x] + (walk ? 0 : 1);
                clear[i] = can ? 99 : 0;
            }
        for (int z = 0; z < q.h; z++) for (int x = 0; x < q.w; x++) near(x, z, -1);
        for (int z = q.h - 1; z >= 0; z--) for (int x = q.w - 1; x >= 0; x--) near(x, z, 1);
    }

    private void near(int x, int z, int d) {
        int i = z * q.w + x;
        for (int e = 0; e < 4; e++) {
            int nx = x + (e == 0 || e == 2 ? d : e == 3 ? -d : 0), nz = z + (e == 0 ? 0 : d);
            clear[i] = Math.min(clear[i], nx < 0 || nz < 0 || nx >= q.w || nz >= q.h ? 1 : clear[nz * q.w + nx] + 1);
        }
    }

    /** Whether something may stand on a column: on the square, level, off the ways. */
    boolean free(int x, int z) {
        if (!q.in(x, z)) return false;
        int i = l.t.i(x, z);
        return l.kind[i] == Layout.SQUARE && !l.taken[i] && !way[i(x, z)] && l.stair[i] == 0 && (l.lv[i] & 1) == 0;
    }

    private static int sum(int[] s, int W, int x0, int z0, int x1, int z1) {
        return s[z1 * W + x1] - s[z0 * W + x1] - s[z1 * W + x0] + s[z0 * W + x0];
    }

    /** Whether a rectangle is free and level, with {@code gap} columns round it to walk on. */
    boolean fits(int x, int z, int w, int h, int gap) {
        int ax = x - q.x0, az = z - q.z0, W = q.w + 1;
        if (ax < gap || az < gap || ax + w + gap > q.w || az + h + gap > q.h) return false;
        if (sum(body, W, ax, az, ax + w, az + h) > 0 || sum(ring, W, ax - gap, az - gap, ax + w + gap, az + h + gap) > 0) return false;
        int v = l.lv[l.t.i(x, z)];
        return l.lv[l.t.i(x + w - 1, z)] == v && l.lv[l.t.i(x, z + h - 1)] == v && l.lv[l.t.i(x + w - 1, z + h - 1)] == v && l.lv[l.t.i(x + w / 2, z + h / 2)] == v;
    }

    /**
     * The best place for something {@code w} by {@code h}: far from the ways and the houses, and near ({@code pull} > 0) or
     * away from the middle. Null if there is none. Its corner with the lowest x and z.
     */
    int[] spot(int w, int h, int gap, double pull, long seed) {
        double best = -1e9;
        int[] at = null;
        double size = Math.sqrt(q.area);
        for (int z = q.z0; z < q.z0 + q.h - h; z++)
            for (int x = q.x0; x < q.x0 + q.w - w; x++) {
                if (!fits(x, z, w, h, gap)) continue;
                double mx = x + w / 2.0, mz = z + h / 2.0;
                double v = 0.35 * Math.min(6, clear[i(x + w / 2, z + h / 2)]) - pull * 4 * Math.hypot(mx - q.cx, mz - q.cz) / size + 0.9 * SettlementIndex.unit(SettlementIndex.mix(seed, x, z)) + (isle(x + w / 2, z + h / 2) ? 2.5 : 0);
                if (v <= best) continue;
                best = v;
                at = new int[]{x, z};
            }
        return at;
    }
}
