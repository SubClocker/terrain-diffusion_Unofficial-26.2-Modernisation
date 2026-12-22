package com.github.xandergos.terraindiffusionmc.hydro;

import java.util.Arrays;
import java.util.List;

/**
 * Gives the bends of a cell's rivers the size their channel can turn on, once their widths are
 * known.
 *
 * <p>A river's course is laid down the pixels of the finished ground, opened out where its valley
 * floor lets it ({@code Poly.planform}) or grown as a meander belt ({@link MeanderModel}). Where
 * neither had room (a crossing's corridor, a spur, a valley that turns on itself) the course kept
 * bends tighter than the channel is wide: the two limbs of the bend overlapped, the inner bank ran
 * into a cusp, the outer side bulged into a round pool and the bed was put together from two
 * profiles that met along a line. Natural channels do not do that: the radius of curvature of
 * a bend is mostly two to three channel widths (Leopold and Wolman 1960; Williams 1986), and a bend
 * that tightens to about two and a half widths stops migrating outwards and is cut off or opens
 * again (Hickin and Nanson 1975).
 *
 * <p>So wherever the centre line turns on a radius under {@link #RC} widths (measured over a width
 * of channel), it is relaxed by curve shortening held to those stretches: each point is drawn
 * towards the middle of the points half a width up- and downstream until no stretch is
 * tighter, and led out of the corridors in their own direction. Loops whose limbs come within {@link #NECK_W} widths of each other are cut off at the
 * neck (as {@link MeanderModel} and meanderpy do). The corridors at the cell's edges, both ends of a
 * reach and every course that is wide enough in its bends stay where they are. Water level, width,
 * depth, discharge and the rest follow each point's place along the old course, so levels still only fall
 * downstream; tributaries move with the point of the river they end on.
 */
final class BendShaper {
    /** Tightest bend radius of the centre line, in channel widths. */
    static final float RC = 2.3f;
    /** Limbs closer than this (channel widths between centre lines) are cut off at the neck. */
    static final float NECK_W = 1.6f;
    /** Channel width (m) from which bends are held to {@link #RC}; easing in from half of it. */
    static final float MIN_W = 24f;
    private static final int ROUNDS = 1200;
    private static final float RES = RiverRouter.RES;
    /** How near (native pixels) an end must lie to another course to be joined to it. */
    private static final float JOIN_PX = 1.5f;

    private BendShaper() {
    }

    /** A course as reshaped: points with their place along the old course. */
    private static final class Line {
        float[] x, y, u;
        int n;
    }

    /** Opens the bends of every river in {@code reaches} (native pixels), in place of the old reaches. */
    static int open(List<RiverRouter.Reach> reaches, int ci, int cj) {
        int m = reaches.size(), made = 0;
        RiverRouter.Reach[] old = reaches.toArray(new RiverRouter.Reach[0]);
        Line[] lines = new Line[m];
        for (int k = 0; k < m; k++) {
            if (old[k].kind == RiverRouter.OXBOW || old[k].n < 4) continue;
            lines[k] = relax(old[k], ci, cj);
            if (lines[k] != null) made++;
        }
        if (made == 0) return 0;
        // ends lying on a river whose course moved go with it
        float[][] shift = new float[m][];
        for (int k = 0; k < m; k++) {
            RiverRouter.Reach r = old[k];
            if (r.kind == RiverRouter.OXBOW || r.n < 2) continue;
            for (int e = 0; e < 2; e++) {
                int v = e == 0 ? 0 : r.n - 1;
                float px = r.i[v] * RES, py = r.j[v] * RES, best = JOIN_PX * JOIN_PX * RES * RES, at = 0f;
                int owner = -1;
                for (int o = 0; o < m; o++) {
                    if (o == k || lines[o] == null) continue;
                    RiverRouter.Reach q = old[o];
                    if (r.i[v] < q.minI - 2f || r.i[v] > q.maxI + 2f || r.j[v] < q.minJ - 2f || r.j[v] > q.maxJ + 2f) continue;
                    for (int s = 0; s + 1 < q.n; s++) {
                        float ax = q.i[s] * RES, ay = q.j[s] * RES, dx = q.i[s + 1] * RES - ax, dy = q.j[s + 1] * RES - ay;
                        float l2 = dx * dx + dy * dy;
                        float t = l2 > 0f ? Math.max(0f, Math.min(1f, ((px - ax) * dx + (py - ay) * dy) / l2)) : 0f;
                        float ex = ax + t * dx - px, ey = ay + t * dy - py, d = ex * ex + ey * ey;
                        if (d < best) {
                            best = d;
                            owner = o;
                            at = q.along[s] + t * (q.along[s + 1] - q.along[s]);
                        }
                    }
                }
                if (owner < 0) continue;
                float[] to = at(lines[owner], at);
                if (Math.hypot(to[0] - px, to[1] - py) < 0.5f) continue;
                if (shift[k] == null) shift[k] = new float[4];
                shift[k][2 * e] = to[0] - px;
                shift[k][2 * e + 1] = to[1] - py;
            }
        }
        for (int k = 0; k < m; k++) {
            if (lines[k] == null && shift[k] == null) continue;
            Line l = lines[k];
            if (l == null) {
                RiverRouter.Reach r = old[k];
                l = new Line();
                l.n = r.n;
                l.x = new float[r.n];
                l.y = new float[r.n];
                l.u = r.along.clone();
                for (int v = 0; v < r.n; v++) {
                    l.x[v] = r.i[v] * RES;
                    l.y[v] = r.j[v] * RES;
                }
            }
            if (shift[k] != null) move(l, shift[k], old[k]);
            reaches.set(k, rebuild(old[k], l, ci, cj));
        }
        return made;
    }

    /** Where a line now lies at a place u along its old course (of a loop cut off: the nearer side of the neck). */
    private static float[] at(Line l, float u) {
        int k = 0;
        while (k + 2 < l.n && l.u[k + 1] < u) k++;
        float t = l.u[k + 1] > l.u[k] ? Math.max(0f, Math.min(1f, (u - l.u[k]) / (l.u[k + 1] - l.u[k]))) : 0f;
        return new float[]{l.x[k] + t * (l.x[k + 1] - l.x[k]), l.y[k] + t * (l.y[k + 1] - l.y[k])};
    }

    /** Moves a line's ends by {@code sh} (start x, y, end x, y), eased along it. */
    private static void move(Line l, float[] sh, RiverRouter.Reach r) {
        float[] s = arc(l.x, l.y, l.n);
        float total = s[l.n - 1];
        for (int e = 0; e < 2; e++) {
            float dx = sh[2 * e], dy = sh[2 * e + 1], d = (float) Math.hypot(dx, dy);
            if (d == 0f) continue;
            float w = 2f * r.halfWidth[e == 0 ? 0 : r.n - 1];
            float len = Math.min(total, Math.max(4f * d, 3f * w));
            for (int k = 0; k < l.n; k++) {
                float a = e == 0 ? s[k] : total - s[k];
                if (a >= len || fixed(r, l.u[k])) continue;
                float f = 1f - RiverRouter.smoothstep(a / len);
                l.x[k] += f * dx;
                l.y[k] += f * dy;
            }
        }
    }

    /** Whether the old course's place u lies on a crossing's corridor, which both cells carve alike. */
    private static boolean fixed(RiverRouter.Reach r, float u) {
        int k = seg(r.along, r.n, u);
        return r.detail[k] <= 0f && r.detail[k + 1] <= 0f;
    }

    private static int seg(float[] s, int n, float u) {
        int lo = 0, hi = n - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (s[mid] <= u) lo = mid;
            else hi = mid;
        }
        return lo;
    }

    private static float[] arc(float[] x, float[] y, int n) {
        float[] s = new float[n];
        for (int k = 1; k < n; k++) s[k] = s[k - 1] + (float) Math.hypot(x[k] - x[k - 1], y[k] - y[k - 1]);
        return s;
    }

    /** The width (m) a vertex's bends are sized by: its channel's, not the spread of a braided belt. */
    static float bendWidth(RiverRouter.Reach r, int k) {
        return 2f * r.halfWidth[k] / (1f + r.braid[k]);
    }

    private static float widthAt(RiverRouter.Reach r, float u) {
        int k = seg(r.along, r.n, u);
        float t = r.along[k + 1] > r.along[k] ? (u - r.along[k]) / (r.along[k + 1] - r.along[k]) : 0f;
        return bendWidth(r, k) + t * (bendWidth(r, k + 1) - bendWidth(r, k));
    }

    /** The course with its tight bends opened out, or null where it has none. */
    private static Line relax(RiverRouter.Reach r, int ci, int cj) {
        int n0 = r.n;
        float wmax = 0f, wsum = 0f, total = r.along[n0 - 1];
        for (int k = 0; k < n0; k++) {
            wmax = Math.max(wmax, bendWidth(r, k));
            wsum += bendWidth(r, k);
        }
        if (wmax < 0.5f * MIN_W || !(total > 2f * wsum / n0)) return null;
        // evenly spaced points, a few to a width
        float ds = Math.max(3f, Math.min(20f, 0.2f * wsum / n0));
        int n = Math.min(6000, Math.max(4, Math.round(total / ds) + 1));
        ds = total / (n - 1);
        float[] x = new float[n], y = new float[n], u = new float[n], w = new float[n];
        boolean[] fix = new boolean[n];
        for (int k = 0, v = 0; k < n; k++) {
            float s = k == n - 1 ? total : k * ds;
            while (v + 2 < n0 && r.along[v + 1] < s) v++;
            float t = r.along[v + 1] > r.along[v] ? Math.max(0f, Math.min(1f, (s - r.along[v]) / (r.along[v + 1] - r.along[v]))) : 0f;
            x[k] = (r.i[v] + t * (r.i[v + 1] - r.i[v])) * RES;
            y[k] = (r.j[v] + t * (r.j[v + 1] - r.j[v])) * RES;
            u[k] = s;
            w[k] = bendWidth(r, v) + t * (bendWidth(r, v + 1) - bendWidth(r, v));
            fix[k] = k == 0 || k == n - 1 || r.detail[v] <= 0f && r.detail[v + 1] <= 0f;
        }
        float[] g = new float[n];
        if (tight(x, y, w, fix, n, ds, g, 1.02f) == 0) return null;
        float[] nx = new float[n], ny = new float[n];
        leave(x, y, w, fix, n, ds, ci, cj);
        for (int round = 0; round < ROUNDS; round++) {
            if (round % 40 == 39) {
                // cut off at the neck, and the spacing made even again
                int c = cutNecks(x, y, u, w, fix, n);
                float[] s = arc(x, y, c);
                float d1 = s[c - 1] / (n - 1);
                if (c < n || worst(s, c) > 1.6f * d1 || round % 200 == 199) {
                    int m = Math.max(4, Math.round(s[c - 1] / ds) + 1);
                    float st = s[c - 1] / (m - 1);
                    float[] ax = new float[m], ay = new float[m], au = new float[m], aw = new float[m];
                    boolean[] af = new boolean[m];
                    for (int k = 0, v = 0; k < m; k++) {
                        float q = k == m - 1 ? s[c - 1] : k * st;
                        while (v + 2 < c && s[v + 1] < q) v++;
                        float t = s[v + 1] > s[v] ? Math.max(0f, Math.min(1f, (q - s[v]) / (s[v + 1] - s[v]))) : 0f;
                        ax[k] = x[v] + t * (x[v + 1] - x[v]);
                        ay[k] = y[v] + t * (y[v + 1] - y[v]);
                        au[k] = u[v] + t * (u[v + 1] - u[v]);
                        aw[k] = w[v] + t * (w[v + 1] - w[v]);
                        af[k] = k == 0 || k == m - 1 || fix[v] && fix[v + 1];
                    }
                    x = ax;
                    y = ay;
                    u = au;
                    w = aw;
                    fix = af;
                    n = m;
                    ds = st;
                    g = new float[n];
                    nx = new float[n];
                    ny = new float[n];
                }
            }
            if (tight(x, y, w, fix, n, ds, g, 1f) == 0) break;
            for (int k = 1; k < n - 1; k++) {
                nx[k] = x[k];
                ny[k] = y[k];
                if (fix[k] || g[k] <= 0f) continue;
                int sp = Math.max(1, Math.min(Math.min(k, n - 1 - k), Math.round(0.5f * w[k] / ds)));
                float f = 0.4f * g[k], f1 = 0.25f * g[k];
                float dx = 0.5f * (x[k - sp] + x[k + sp]) - x[k], dy = 0.5f * (y[k - sp] + y[k + sp]) - y[k];
                float ex = 0.5f * (x[k - 1] + x[k + 1]) - x[k], ey = 0.5f * (y[k - 1] + y[k + 1]) - y[k];
                nx[k] += f * dx + f1 * ex;
                ny[k] += f * dy + f1 * ey;
            }
            for (int k = 1; k < n - 1; k++) {
                x[k] = nx[k];
                y[k] = ny[k];
            }
            leave(x, y, w, fix, n, ds, ci, cj);
        }
        Line l = new Line();
        l.x = x;
        l.y = y;
        l.u = u;
        l.n = n;
        return l;
    }

    /**
     * Holds the course to its corridors' direction where it leaves them. A line that turns on a radius of at least R
     * never enters either circle of radius R that touches its straight start there, so points that
     * lie in one are moved out along its rim. (Drawing points together alone cannot straighten a corner
     * at a point that is held: the shortest way out of the corridor turns on the spot. With the circles
     * in its way it is the arc and the straight line of Dubins 1957.)
     */
    private static void leave(float[] x, float[] y, float[] w, boolean[] fix, int n, float ds, int ci, int cj) {
        for (int k = 1; k < n - 1; k++) {
            if (!fix[k]) continue;
            if (!fix[k + 1] && fix[k - 1]) leave(x, y, w, fix, n, ds, ci, cj, k, 1);
            if (!fix[k - 1] && fix[k + 1]) leave(x, y, w, fix, n, ds, ci, cj, k, -1);
        }
    }

    private static void leave(float[] x, float[] y, float[] w, boolean[] fix, int n, float ds, int ci, int cj, int k, int way) {
        float ease = Math.max(0f, Math.min(1f, (w[k] - 0.5f * MIN_W) / (0.5f * MIN_W))), rad = 1.04f * RC * w[k] * ease;
        if (rad <= 2f * ds) return;
        float dx = x[k] - x[k - way], dy = y[k] - y[k - way], l = (float) Math.hypot(dx, dy);
        if (l < 1e-3f) return;
        dx /= l;
        dy /= l;
        for (int side = -1; side <= 1; side += 2) {
            // from the circle's centre to the corridor's end
            float ox = side * rad * dy, oy = -side * rad * dx, cx = x[k] - ox, cy = y[k] - oy;
            int last = 0;
            float len = 0f, in = rad * 0.999f;
            for (int o = 1; ; o++) {
                int a = k + way * o;
                if (a <= 0 || a >= n - 1 || fix[a] || len > 2f * (float) Math.PI * rad) break;
                len += (float) Math.hypot(x[a] - x[a - way], y[a] - y[a - way]);
                float ex = x[a] - cx, ey = y[a] - cy;
                if (ex * ex + ey * ey < in * in) last = o;
            }
            if (last == 0) continue;
            int out = k + way * (last + 1);
            if (out <= 0 || out >= n - 1 || fix[out]) continue;
            float ex = x[out] - cx, ey = y[out] - cy;
            float turn = side * (float) Math.atan2(ox * ey - oy * ex, ox * ex + oy * ey);
            if (turn < 0f) turn += 2f * (float) Math.PI;
            if (turn > 1.2f * (float) Math.PI) continue;
            // (not over the cell's edge)
            float cell = HydroNetwork.CELL * RES, m = 0.6f * w[k];
            boolean room = true;
            for (int o = 1; o <= 8 && room; o++) {
                float t = side * turn * o / 8f, c = (float) Math.cos(t), s = (float) Math.sin(t);
                float px = cx + ox * c - oy * s - ci * cell, py = cy + ox * s + oy * c - cj * cell;
                room = px > m && py > m && px < cell - m && py < cell - m;
            }
            if (!room) continue;
            for (int o = 1; o <= last; o++) {
                float t = side * turn * o / (last + 1), c = (float) Math.cos(t), s = (float) Math.sin(t);
                int a = k + way * o;
                x[a] = cx + ox * c - oy * s;
                y[a] = cy + ox * s + oy * c;
            }
        }
    }

    private static float worst(float[] s, int n) {
        float m = 0f;
        for (int k = 1; k < n; k++) m = Math.max(m, s[k] - s[k - 1]);
        return m;
    }

    /**
     * How hard each point is drawn in ({@code g}): 1 where the course turns tighter than it may,
     * eased to nothing a width and a half away. Returns how many points are too tight.
     */
    private static int tight(float[] x, float[] y, float[] w, boolean[] fix, int n, float ds, float[] g, float slack) {
        Arrays.fill(g, 0, n, 0f);
        int bad = 0;
        for (int k = 1; k < n - 1; k++) {
            float ease = Math.max(0f, Math.min(1f, (w[k] - 0.5f * MIN_W) / (0.5f * MIN_W)));
            if (ease <= 0f) continue;
            int sp = Math.max(1, Math.min(Math.min(k, n - 1 - k), Math.round(0.5f * w[k] / ds)));
            float c = curvature(x[k - sp], y[k - sp], x[k], y[k], x[k + sp], y[k + sp]);
            float over = Math.abs(c) * RC * w[k] * ease;
            if (over <= slack) continue;
            bad++;
            float v = Math.min(1f, 0.25f + 2f * (over - 1f));
            int reach = Math.max(1, Math.round(1.5f * w[k] / ds));
            for (int o = Math.max(1, k - reach); o <= Math.min(n - 2, k + reach); o++) {
                float d = Math.abs(o - k) / (float) (reach + 1);
                g[o] = Math.max(g[o], v * (1f - d * d));
            }
        }
        return bad;
    }

    /** Signed curvature of the circle through three points (positive as {@code Reach.curvature}). */
    private static float curvature(float ax, float ay, float bx, float by, float cx, float cy) {
        float a = (float) Math.hypot(bx - ax, by - ay), b = (float) Math.hypot(cx - bx, cy - by), c = (float) Math.hypot(cx - ax, cy - ay);
        if (a < 1e-3f || b < 1e-3f) return 0f;
        if (c < 1e-3f) return 2f / Math.max(1e-3f, Math.min(a, b));
        float cr = (bx - ax) * (cy - by) - (by - ay) * (cx - bx);
        float k = 2f * cr / (a * b * c);
        // (turned back on itself the circle grows again: judged by the turn instead)
        float dot = (bx - ax) * (cx - bx) + (by - ay) * (cy - by);
        if (dot < 0f) {
            float turn = (float) Math.atan2(cr, dot) / (0.5f * (a + b));
            if (Math.abs(turn) > Math.abs(k)) k = turn;
        }
        return k;
    }

    /** Takes out every loop whose limbs come nearer than {@link #NECK_W} widths; returns the points left. */
    private static int cutNecks(float[] x, float[] y, float[] u, float[] w, boolean[] fix, int n) {
        for (int i = 0; i < n; i++) {
            if (w[i] < 0.5f * MIN_W) continue;
            float arc = 0f, lim = NECK_W * w[i], lim2 = lim * lim, start = (float) Math.PI * RC * w[i];
            int best = -1;
            for (int j = i + 1; j < n && arc < 60f * w[i]; j++) {
                arc += (float) Math.hypot(x[j] - x[j - 1], y[j] - y[j - 1]);
                if (arc < start) continue;
                float dx = x[j] - x[i], dy = y[j] - y[i];
                if (dx * dx + dy * dy < lim2) best = j;
            }
            if (best < 0) continue;
            boolean held = false;
            for (int j = i; j <= best && !held; j++) held = fix[j];
            if (held) continue;
            int cut = best - i - 1;
            for (int j = best; j < n; j++) {
                x[j - cut] = x[j];
                y[j - cut] = y[j];
                u[j - cut] = u[j];
                w[j - cut] = w[j];
                fix[j - cut] = fix[j];
            }
            n -= cut;
        }
        return n;
    }

    /** The reach along its new line, about a pixel between vertices (less for a narrow river), everything it carries read at its old place. */
    private static RiverRouter.Reach rebuild(RiverRouter.Reach r, Line l, int ci, int cj) {
        float[] s = arc(l.x, l.y, l.n);
        float total = s[l.n - 1];
        // (the vertices of the corridors stay exactly where they were)
        int head = 0, tail = 0;
        while (head < r.n && r.detail[head] <= 0f) head++;
        while (tail < r.n - head && r.detail[r.n - 1 - tail] <= 0f) tail++;
        float sa = 0f, sb = total;
        for (int k = 0; k < l.n; k++) if (head > 0 && l.u[k] <= r.along[head - 1] + 1e-3f) sa = s[k];
        for (int k = l.n - 1; k >= 0; k--) if (tail > 0 && l.u[k] >= r.along[r.n - tail] - 1e-3f) sb = s[k];
        if (sb < sa) sb = sa;
        float wsum = 0f;
        for (int k = 0; k < r.n; k++) wsum += bendWidth(r, k);
        float step = Math.max(6f, Math.min(RES, 0.4f * wsum / r.n));
        int inner = Math.max(1, Math.round((sb - sa) / step));
        int n = head + tail + Math.max(0, inner - 1) + (head == 0 ? 1 : 0) + (tail == 0 ? 1 : 0);
        float[] i = new float[n], j = new float[n], lv = new float[n], hw = new float[n], dp = new float[n], bk = new float[n],
                lim = new float[n], al = new float[n], cv = new float[n], br = new float[n], dt = new float[n],
                q = r.discharge == null ? null : new float[n], fl = r.floor == null ? null : new float[n];
        int c = 0;
        for (int k = 0; k < head; k++) copy(r, k, c++, i, j, lv, hw, dp, bk, lim, br, dt, q, fl);
        int from = head == 0 ? 0 : 1, to = tail == 0 ? inner : inner - 1;
        for (int k = from; k <= to; k++) {
            float at = sa + (sb - sa) * k / inner;
            int v = seg(s, l.n, at);
            float t = s[v + 1] > s[v] ? Math.max(0f, Math.min(1f, (at - s[v]) / (s[v + 1] - s[v]))) : 0f;
            i[c] = (l.x[v] + t * (l.x[v + 1] - l.x[v])) / RES;
            j[c] = (l.y[v] + t * (l.y[v + 1] - l.y[v])) / RES;
            float u = l.u[v] + t * (l.u[v + 1] - l.u[v]);
            int o = seg(r.along, r.n, u);
            float f = r.along[o + 1] > r.along[o] ? Math.max(0f, Math.min(1f, (u - r.along[o]) / (r.along[o + 1] - r.along[o]))) : 0f;
            lv[c] = r.level[o] + f * (r.level[o + 1] - r.level[o]);
            hw[c] = r.halfWidth[o] + f * (r.halfWidth[o + 1] - r.halfWidth[o]);
            dp[c] = r.depth[o] + f * (r.depth[o + 1] - r.depth[o]);
            bk[c] = r.bank[o] + f * (r.bank[o + 1] - r.bank[o]);
            br[c] = r.braid[o] + f * (r.braid[o + 1] - r.braid[o]);
            dt[c] = Math.max(1e-4f, r.detail[o] + f * (r.detail[o + 1] - r.detail[o]));
            if (q != null) q[c] = r.discharge[o] + f * (r.discharge[o + 1] - r.discharge[o]);
            if (fl != null) fl[c] = r.floor[o] + f * (r.floor[o + 1] - r.floor[o]);
            float cell = HydroNetwork.CELL;
            float edge = Math.min(Math.min(i[c] - ci * cell, (ci + 1) * cell - i[c]), Math.min(j[c] - cj * cell, (cj + 1) * cell - j[c])) * RES;
            lim[c] = Math.max(0f, edge - 10f);
            c++;
        }
        for (int k = r.n - tail; k < r.n; k++) copy(r, k, c++, i, j, lv, hw, dp, bk, lim, br, dt, q, fl);
        for (int k = 1; k < n; k++) al[k] = al[k - 1] + (float) Math.hypot(i[k] - i[k - 1], j[k] - j[k - 1]) * RES;
        for (int k = 1; k < n; k++) lv[k] = Math.min(lv[k], lv[k - 1]);
        RiverRouter.Reach o = new RiverRouter.Reach(i, j, lv, hw, dp, bk, lim, r.mouth, al, curvatures(i, j, al, hw, dt, n), br, dt);
        o.junction = r.junction;
        o.discharge = q;
        o.floor = fl;
        o.kind = r.kind;
        o.meandered = r.meandered;
        o.oxbowAge = r.oxbowAge;
        return o;
    }

    private static void copy(RiverRouter.Reach r, int k, int c, float[] i, float[] j, float[] lv, float[] hw, float[] dp, float[] bk,
                             float[] lim, float[] br, float[] dt, float[] q, float[] fl) {
        i[c] = r.i[k];
        j[c] = r.j[k];
        lv[c] = r.level[k];
        hw[c] = r.halfWidth[k];
        dp[c] = r.depth[k];
        bk[c] = r.bank[k];
        lim[c] = r.reachLimit[k];
        br[c] = r.braid[k];
        dt[c] = r.detail[k];
        if (q != null) q[c] = r.discharge[k];
        if (fl != null) fl[c] = r.floor[k];
    }

    /**
     * Curvature (1/m) per vertex: the turning of the course averaged along it with a Gaussian of
     * half a channel width (at least a vertex or so), so it changes smoothly from bend to bend
     * whatever the spacing of the vertices.
     */
    static float[] curvatures(float[] i, float[] j, float[] al, float[] hw, float[] detail, int n) {
        float[] turn = new float[n], out = new float[n];
        for (int k = 1; k + 1 < n; k++) {
            float ax = i[k] - i[k - 1], ay = j[k] - j[k - 1], bx = i[k + 1] - i[k], by = j[k + 1] - j[k];
            turn[k] = (float) Math.atan2(ax * by - ay * bx, ax * bx + ay * by);
        }
        for (int k = 0; k < n; k++) {
            float sig = Math.max(25f, hw[k]), sum = 0f, len = 0f;
            for (int o = k; o >= 0 && al[k] - al[o] <= 2.5f * sig; o--) {
                float d = (al[k] - al[o]) / sig, e = (float) Math.exp(-0.5f * d * d);
                sum += e * turn[o];
                len += e * 0.5f * (al[Math.min(n - 1, o + 1)] - al[Math.max(0, o - 1)]);
            }
            for (int o = k + 1; o < n && al[o] - al[k] <= 2.5f * sig; o++) {
                float d = (al[o] - al[k]) / sig, e = (float) Math.exp(-0.5f * d * d);
                sum += e * turn[o];
                len += e * 0.5f * (al[Math.min(n - 1, o + 1)] - al[Math.max(0, o - 1)]);
            }
            out[k] = len > 0f ? sum / len * detail[k] : 0f;
        }
        return out;
    }
}
