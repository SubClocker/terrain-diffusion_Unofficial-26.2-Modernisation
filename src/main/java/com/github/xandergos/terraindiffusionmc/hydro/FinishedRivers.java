package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * The rivers of one cell as they lie on its finished ground, for whoever draws a map: where they run, and which rivers of
 * the drainage network the cell does not have, or lets go by another side than the network says. Made once when
 * {@link RiverRouter#cell} has worked a cell out, never changed after that, and read from any thread
 * ({@link RiverRouter#finished}). Streams are not in it.
 *
 * <p>Places are whole numbers: {@value #PARTS} parts of a native pixel (30 m), counted from the cell's first row and
 * column. So they are the same at every scale and as sharp at the world's edge as in its middle.
 *
 * @param form    how the record is made; another number, another meaning
 * @param ci      row of the cell
 * @param cj      column of the cell, on a planet in its one copy that counts
 * @param courses the rivers; none: the cell is finished and has no river
 * @param missing rivers of the network that are not there, or go elsewhere
 */
public record FinishedRivers(int form, int ci, int cj, List<Course> courses, List<Missing> missing) {
    /** The present {@link #form}. To be raised as well when rivers are laid in another way: kept records of the old way are then left out. */
    public static final int FORM = 3;
    /** Parts of a native pixel places are counted in. */
    public static final int PARTS = 16;
    /** Where a course begins or ends: at a side of the cell (north, south, west, east: rows and columns count to the south and east). */
    public static final int NORTH = 0, SOUTH = 1, WEST = 2, EAST = 3;
    /** In the sea; in a lake; at another course of the cell (joins it, or leaves it as the arm of a delta); at none of these (a spring, or it simply ends). */
    public static final int SEA = 4, LAKE = 5, COURSE = 6, NOTHING = 7;
    /** {@link Missing#instead}: the cell the river belongs to knows, not this one. */
    public static final int NOT_KNOWN = 8;

    private static final Logger LOG = LoggerFactory.getLogger(FinishedRivers.class);
    private static final int[] SIDE_DI = {-1, 1, 0, 0}, SIDE_DJ = {0, 0, -1, 1}, OPPOSITE = {1, 0, 3, 2};
    /** Way (native pixels) from one point of a course to the next, at most: about 480 m, so that its width and water are known all along. */
    private static final float STEP = 16f;
    /** How far (native pixels) a course may lie beside the line through its points, at most: half a pixel, 15 m, and a quarter of a narrow river's width. */
    private static final float ASIDE = 0.5f;
    /** How near (native pixels) to a side of the cell an end lies on it: 1.5 m. */
    private static final float ON_SIDE = 0.05f;

    /**
     * One river, or a part of it.
     *
     * @param fromCi     the cell of the drainage network it comes from: the one beyond the side it begins at, else this cell
     * @param fromCj     its column
     * @param start      where it begins
     * @param startWith  index of the course it leaves where {@code start} is {@link #COURSE}, else -1
     * @param end        where it ends
     * @param endWith    index of the course it joins where {@code end} is {@link #COURSE}, else -1
     * @param row        its points, down the river
     * @param col        their columns
     * @param discharge  m3/s at each point
     * @param width      width (m) at each point, as laid
     */
    public record Course(int fromCi, int fromCj, int start, int startWith, int end, int endWith, int[] row, int[] col,
                         float[] discharge, float[] width) {
    }

    /**
     * A river of the drainage network with no course where the network has one.
     *
     * @param ci        the cell of the network it leaves
     * @param cj        its column
     * @param side      the side of that cell the network sends it over
     * @param instead   where the river goes instead: another side of that cell, {@link #SEA}, {@link #LAKE}, {@link #NOTHING}
     *                  (it is not laid, or ends in the open), or {@link #NOT_KNOWN}
     * @param discharge m3/s in the network
     */
    public record Missing(int ci, int cj, int side, int instead, float discharge) {
    }

    private static volatile Consumer<FinishedRivers> listener;
    private static volatile boolean failed;

    /**
     * Whom to tell of every cell that is finished, one at most (null: nobody). It is called on the terrain's own thread and
     * must return at once. A cell worked out again is told again: the newer record counts.
     */
    public static void listen(Consumer<FinishedRivers> who) {
        listener = who;
    }

    /** Tells the listener. Nothing it does wrong may stop the terrain. */
    void tell() {
        Consumer<FinishedRivers> who = listener;
        if (who == null) return;
        try {
            who.accept(this);
        } catch (RuntimeException e) {
            if (!failed) LOG.warn("The rivers of a finished cell did not reach the map", e);   // (once is enough)
            failed = true;
        }
    }

    /** The record of a cell. {@code net}: the network it was laid from; the cells beside it are known there already. */
    static FinishedRivers of(RiverRouter.CellRivers c, HydroNetwork net) {
        int cells = HydroNetwork.CELL, r0 = c.ci * cells - c.oi, c0 = c.cj * cells - c.oj;   // (the cell's corner, counted from where its positions are)
        List<RiverRouter.Reach> rivers = new ArrayList<>();   // (not the still water, the streams and the old bends)
        for (RiverRouter.Reach r : c.reaches) if (r.n > 1 && r.kind != 0 && r.kind != 3 && r.kind != RiverRouter.OXBOW) rivers.add(r);
        List<Course> courses = new ArrayList<>(rivers.size());
        boolean[] in = new boolean[4], out = new boolean[4];
        for (RiverRouter.Reach r : rivers) {
            int last = r.n - 1;
            int start = side(r.i[0] - r0, r.j[0] - c0, cells), end = side(r.i[last] - r0, r.j[last] - c0, cells), startWith = -1, endWith = -1;
            if (start < 0 && lake(c, r.i[0], r.j[0])) start = LAKE;
            if (start < 0) start = (startWith = other(rivers, r, r.i[0], r.j[0])) >= 0 ? COURSE : NOTHING;
            if (end < 0 && r.mouth) end = SEA;
            if (end < 0 && lake(c, r.i[last], r.j[last])) end = LAKE;
            if (end < 0) end = (endWith = other(rivers, r, r.i[last], r.j[last])) >= 0 ? COURSE : NOTHING;
            int di = 0, dj = 0;
            if (start < 4) {
                in[start] = true;
                di = SIDE_DI[start];
                dj = SIDE_DJ[start];
            }
            if (end < 4) out[end] = true;
            int[] at = points(r);
            int n = at.length;
            int[] row = new int[n], col = new int[n];
            float[] q = new float[n], width = new float[n];
            for (int k = 0; k < n; k++) {
                int v = at[k];
                row[k] = Math.round((r.i[v] - r0) * PARTS);
                col[k] = Math.round((r.j[v] - c0) * PARTS);
                q[k] = r.discharge == null ? 0f : Math.max(0f, r.discharge[v]);
                width[k] = 2f * r.halfWidth[v];
            }
            courses.add(new Course(c.ci + di, column(c.cj + dj), start, startWith, end, endWith, row, col, q, width));
        }
        return new FinishedRivers(FORM, c.ci, column(c.cj), List.copyOf(courses), missing(c, net, courses, in, out));
    }

    /** The points of a course that are kept: all others lie near the line through these ({@link #ASIDE}). */
    private static int[] points(RiverRouter.Reach r) {
        boolean[] keep = new boolean[r.n];
        keep[0] = keep[r.n - 1] = true;
        ArrayDeque<int[]> open = new ArrayDeque<>();
        open.push(new int[]{0, r.n - 1});
        while (!open.isEmpty()) {
            int[] o = open.pop();
            int a = o[0], b = o[1], worst = -1;
            if (b - a < 2) continue;
            float di = r.i[b] - r.i[a], dj = r.j[b] - r.j[a], l = di * di + dj * dj, most = 1f, way = 0f;
            for (int k = a + 1; k < b; k++) {
                float t = l > 0f ? Math.max(0f, Math.min(1f, ((r.i[k] - r.i[a]) * di + (r.j[k] - r.j[a]) * dj) / l)) : 0f;
                float off = (float) Math.hypot(r.i[a] + t * di - r.i[k], r.j[a] + t * dj - r.j[k]) / aside(r, k);
                way += (float) Math.hypot(r.i[k] - r.i[k - 1], r.j[k] - r.j[k - 1]);
                if (off <= most) continue;
                most = off;
                worst = k;
            }
            if (worst < 0 && way > STEP) worst = (a + b) >>> 1;
            if (worst < 0) continue;
            keep[worst] = true;
            open.push(new int[]{a, worst});
            open.push(new int[]{worst, b});
        }
        corners(r, keep);
        int n = 0;
        int[] at = new int[r.n];
        for (int k = 0; k < r.n; k++) if (keep[k]) at[n++] = k;
        return Arrays.copyOf(at, n);
    }

    private static float aside(RiverRouter.Reach r, int k) {
        return Math.min(ASIDE, r.halfWidth[k] / 60f + 0.05f);
    }

    /**
     * The maps draw a curve through the middles between the points, and it cuts corners: a lot between two long straight pieces.
     * There a point close before and one close after the corner are kept as well, so near that the curve stays as close to the
     * river as the points do.
     */
    private static void corners(RiverRouter.Reach r, boolean[] keep) {
        boolean[] is = keep.clone();
        for (int a = 0, k = 1; k < r.n - 1; k++) {
            if (!is[k]) continue;
            int b = k + 1;
            while (!is[b]) b++;
            float ai = r.i[a] - r.i[k], aj = r.j[a] - r.j[k], bi = r.i[b] - r.i[k], bj = r.j[b] - r.j[k];
            double la = Math.hypot(ai, aj), lb = Math.hypot(bi, bj);
            if (la > 0 && lb > 0) {
                // the curve at its nearest to the corner: nothing on a straight way, most at a hairpin
                double turn = Math.hypot(ai / la + bi / lb, aj / la + bj / lb), root = Math.sqrt(la) + Math.sqrt(lb);
                if (la * lb / (root * root) * turn / 2 > aside(r, k)) {
                    double near = 8 * aside(r, k) / turn;
                    int before = k - 1, after = k + 1;
                    while (before - 1 > a && Math.hypot(r.i[before - 1] - r.i[k], r.j[before - 1] - r.j[k]) <= near) before--;
                    while (after + 1 < b && Math.hypot(r.i[after + 1] - r.i[k], r.j[after + 1] - r.j[k]) <= near) after++;
                    keep[before] = keep[after] = true;
                }
            }
            a = k;
        }
    }

    /** What the network has and the cell has not: its own river's way out, and the rivers the cells beside send in. */
    private static List<Missing> missing(RiverRouter.CellRivers c, HydroNetwork net, List<Course> courses, boolean[] in, boolean[] out) {
        if (net == null) return List.of();
        List<Missing> l = new ArrayList<>();
        HydroNetwork.Cell me = net.cell(c.ci, c.cj);
        int side = leaves(me);
        if (side >= 0 && !out[side]) {
            // where the largest of its rivers goes that does not end in another
            int instead = NOTHING;
            float most = -1f;
            for (Course o : courses) {
                float q = o.discharge[o.discharge.length - 1];
                if (o.end == COURSE || q <= most) continue;
                most = q;
                instead = o.end;
            }
            l.add(new Missing(c.ci, column(c.cj), side, instead, me.discharge()));
        }
        for (int k = 0; k < 4; k++) {
            HydroNetwork.Cell o = net.cell(c.ci + SIDE_DI[k], c.cj + SIDE_DJ[k]);
            if (leaves(o) == OPPOSITE[k] && !in[k])
                l.add(new Missing(c.ci + SIDE_DI[k], column(c.cj + SIDE_DJ[k]), OPPOSITE[k], NOT_KNOWN, o.discharge()));
        }
        return List.copyOf(l);
    }

    /** The side the network's river leaves a cell by, -1 where there is none. */
    private static int leaves(HydroNetwork.Cell x) {
        if (x == null || !x.isRiver() || x.is(HydroNetwork.SEA) || x.dir() < 0) return -1;
        for (int k = 0; k < 4; k++) if (HydroNetwork.DI[x.dir()] == SIDE_DI[k] && HydroNetwork.DJ[x.dir()] == SIDE_DJ[k]) return k;
        return -1;
    }

    private static int column(int cj) {
        return WorldPlanet.active() ? WorldPlanet.wrap(cj, WorldPlanet.PERIOD_CELLS) : cj;
    }

    private static int side(float i, float j, int cells) {
        return i < ON_SIDE ? NORTH : i > cells - ON_SIDE ? SOUTH : j < ON_SIDE ? WEST : j > cells - ON_SIDE ? EAST : -1;
    }

    private static boolean lake(RiverRouter.CellRivers c, float i, float j) {
        for (RiverRouter.Lake l : c.lakes)
            for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) if (l.covers(i + a, j + b)) return true;
        return false;
    }

    /** The river whose water lies at a place, the nearest to its middle; -1: none but {@code r} itself. */
    private static int other(List<RiverRouter.Reach> rivers, RiverRouter.Reach r, float i, float j) {
        int at = -1;
        double best = Double.MAX_VALUE;
        for (int x = 0; x < rivers.size(); x++) {
            RiverRouter.Reach o = rivers.get(x);
            if (o == r) continue;
            for (int k = 0; k + 1 < o.n; k++) {
                float di = o.i[k + 1] - o.i[k], dj = o.j[k + 1] - o.j[k], l = di * di + dj * dj;
                float t = l > 0f ? Math.max(0f, Math.min(1f, ((i - o.i[k]) * di + (j - o.j[k]) * dj) / l)) : 0f;
                double d = Math.hypot(o.i[k] + t * di - i, o.j[k] + t * dj - j);
                if (d < best && d <= Math.max(o.halfWidth[k], o.halfWidth[k + 1]) / 30.0 + 1.0) {
                    best = d;
                    at = x;
                }
            }
        }
        return at;
    }
}
