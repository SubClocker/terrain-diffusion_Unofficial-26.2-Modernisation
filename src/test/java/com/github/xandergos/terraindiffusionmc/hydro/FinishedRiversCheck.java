package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCachesCheck;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Self-checking test of the record of a finished cell's rivers for the maps ({@link FinishedRivers}); run its main, a second. */
public final class FinishedRiversCheck {
    private static final int CELLS = HydroNetwork.CELL, CI = -3, CJ = 41;
    private static int wrong;

    private FinishedRiversCheck() {
    }

    private static void check(boolean good, String what, Object... a) {
        System.out.println((good ? "ok   " : "WRONG ") + String.format(Locale.ROOT, what, a));
        if (!good) wrong++;
    }

    /** A straight river between two places of the cell (native pixels from its corner), a point every pixel. */
    private static RiverRouter.Reach river(float i0, float j0, float i1, float j1, float q, float width, int kind, boolean mouth) {
        int n = Math.max(2, (int) Math.hypot(i1 - i0, j1 - j0) + 1);
        float[][] v = new float[11][n];
        for (int k = 0; k < n; k++) {
            float t = k / (n - 1f);
            v[0][k] = CI * CELLS + i0 + t * (i1 - i0);
            v[1][k] = CJ * CELLS + j0 + t * (j1 - j0);
            v[2][k] = 50f - 40f * t;
            v[3][k] = width / 2f;
            v[4][k] = 2f;
            v[7][k] = k * 30f;
            v[10][k] = 1f;
        }
        RiverRouter.Reach r = new RiverRouter.Reach(v[0], v[1], v[2], v[3], v[4], v[5], v[6], mouth, v[7], v[8], v[9], v[10]);
        r.kind = kind;
        r.discharge = new float[n];
        Arrays.fill(r.discharge, q);
        return r;
    }

    private static boolean same(FinishedRivers a, FinishedRivers b) {
        if (a.ci() != b.ci() || a.cj() != b.cj() || a.courses().size() != b.courses().size()) return false;
        for (int k = 0; k < a.courses().size(); k++) {
            FinishedRivers.Course x = a.courses().get(k), y = b.courses().get(k);
            if (x.fromCi() != y.fromCi() || x.fromCj() != y.fromCj() || x.start() != y.start() || x.startWith() != y.startWith() || x.end() != y.end()
                    || x.endWith() != y.endWith() || !Arrays.equals(x.row(), y.row()) || !Arrays.equals(x.col(), y.col())) return false;
        }
        return true;
    }

    /** The line as the maps draw it, curves through the middles between the points: row and column in native pixels from the cell's corner. */
    private static List<double[]> drawn(FinishedRivers.Course c) {
        List<double[]> l = new ArrayList<>();
        int n = c.row().length;
        double y = c.row()[0], x = c.col()[0];
        for (int k = 0; k < n; k++) {
            double qy = c.row()[k], qx = c.col()[k], ey = k + 1 < n ? (qy + c.row()[k + 1]) / 2 : qy, ex = k + 1 < n ? (qx + c.col()[k + 1]) / 2 : qx;
            for (int s = 0; s <= 8; s++) {
                double t = s / 8.0, u = 1 - t;
                l.add(new double[]{(u * u * y + 2 * u * t * qy + t * t * ey) / FinishedRivers.PARTS, (u * u * x + 2 * u * t * qx + t * t * ex) / FinishedRivers.PARTS});
            }
            y = ey;
            x = ex;
        }
        return l;
    }

    /** How far a place lies from a river's middle (native pixels). */
    private static double beside(RiverRouter.Reach r, double row, double col) {
        double best = Double.MAX_VALUE, i = row + CI * CELLS, j = col + CJ * CELLS;
        for (int k = 0; k + 1 < r.n; k++) {
            double di = r.i[k + 1] - r.i[k], dj = r.j[k + 1] - r.j[k], l = di * di + dj * dj, t = l > 0 ? Math.max(0, Math.min(1, ((i - r.i[k]) * di + (j - r.j[k]) * dj) / l)) : 0;
            best = Math.min(best, Math.hypot(r.i[k] + t * di - i, r.j[k] + t * dj - j));
        }
        return best;
    }

    public static void main(String[] args) throws Exception {
        WorldCachesCheck.game();
        int size = CELLS;
        List<RiverRouter.Reach> l = List.of(
                river(100, size, 100, 0, 500, 300, 1, false),        // from the east side to the west side
                river(20, 60, 99, 90, 5, 20, 4, false),              // a spring, joins the first
                river(101, 120, 230, 128, 60, 90, 1, true),          // leaves the first, and ends in the sea
                river(200, 20, 210, 60, 1, 4, 3, false),             // a stream: not in the record
                river(200, 200, 220, 210, 3, 12, 2, false));         // begins and ends in the open
        FinishedRivers f = FinishedRivers.of(new RiverRouter.CellRivers(CI, CJ, l, List.of(), 0f, null), null);
        check(f.form() == FinishedRivers.FORM && f.ci() == CI && f.cj() == CJ && f.courses().size() == 4, "%d courses, the stream is not among them", f.courses().size());
        FinishedRivers.Course a = f.courses().get(0), b = f.courses().get(1), c = f.courses().get(2), d = f.courses().get(3);
        check(a.start() == FinishedRivers.EAST && a.end() == FinishedRivers.WEST && a.fromCi() == CI && a.fromCj() == CJ + 1, "a river through the cell comes from the cell east of it and leaves to the west");
        check(b.start() == FinishedRivers.NOTHING && b.fromCj() == CJ && b.end() == FinishedRivers.COURSE && b.endWith() == 0, "a spring's river joins the first");
        check(c.start() == FinishedRivers.COURSE && c.startWith() == 0 && c.end() == FinishedRivers.SEA && c.endWith() == -1, "an arm leaves the first and ends in the sea");
        check(d.start() == FinishedRivers.NOTHING && d.end() == FinishedRivers.NOTHING, "a river that begins and ends in the open says so");
        int last = a.row().length - 1, far = 0;
        for (int k = 1; k <= last; k++) far = Math.max(far, a.col()[k - 1] - a.col()[k]);
        check(a.row()[0] == 100 * FinishedRivers.PARTS && a.col()[0] == size * FinishedRivers.PARTS && a.col()[last] == 0 && far <= 16 * FinishedRivers.PARTS && far > 6 * FinishedRivers.PARTS,
                "places count from the cell's corner; a straight river has %d points, at most %d parts apart", last + 1, far);
        check(a.width()[0] == 300f && a.discharge()[last] == 500f, "width and discharge as laid");

        // a metre world counts places from the corner of a square of cells: the same rivers there have the same record
        ExactPlaces.set(true);
        RiverRouter.CellRivers framed = new RiverRouter.CellRivers(CI, CJ, l, List.of(), 0f, null);
        List<RiverRouter.Reach> moved = new ArrayList<>();
        for (RiverRouter.Reach o : l) moved.add(o.moved(-framed.oi, -framed.oj));
        FinishedRivers m = FinishedRivers.of(new RiverRouter.CellRivers(CI, CJ, moved, List.of(), 0f, null), null);
        ExactPlaces.set(false);
        check((framed.oi != 0 || framed.oj != 0) && same(f, m), "a metre world, counted from row %d, column %d, has the same record", framed.oi, framed.oj);

        // a narrow river in bends: the line that the maps draw through its points stays on its water
        for (float width : new float[]{12, 25, 300}) {
            RiverRouter.Reach w = river(0, 20, size, 20, 30, width, 1, false);
            double bend = Math.max(6, width / 30 * 11), aside = bend / 4;   // (native pixels: a bend is eleven widths long)
            RiverRouter.Reach winding = river(0, 20, size, 20, 30, width, 1, false);
            for (int k = 0; k < w.n; k++) winding.j[k] += (float) (aside * Math.sin(2 * Math.PI * (w.i[k] - w.i[0]) / bend));
            FinishedRivers.Course x = FinishedRivers.of(new RiverRouter.CellRivers(CI, CJ, List.of(winding), List.of(), 0f, null), null).courses().get(0);
            double most = 0;
            for (double[] p : drawn(x)) most = Math.max(most, beside(winding, p[0], p[1]));
            check(most * 30 <= width / 2 && most <= 0.75, "a river %.0f m wide with bends: its line lies at most %.1f m from its middle, %d of %d points", width, most * 30, x.row().length, w.n);
        }

        // a sharp corner between two long straight pieces: the drawn curve does not cut across it
        for (float width : new float[]{5, 12, 25, 300}) for (double turn : new double[]{45, 90, 135}) {
            RiverRouter.Reach corner = river(0, 90, 200, 90, 30, width, 1, false);
            int at = corner.n / 2;
            for (int k = at; k < corner.n; k++) {
                corner.i[k] = corner.i[at] + (float) ((k - at) * Math.cos(Math.toRadians(turn)));
                corner.j[k] = corner.j[at] + (float) ((k - at) * Math.sin(Math.toRadians(turn)));
            }
            FinishedRivers.Course x = FinishedRivers.of(new RiverRouter.CellRivers(CI, CJ, List.of(corner), List.of(), 0f, null), null).courses().get(0);
            double most = 0;
            for (double[] p : drawn(x)) most = Math.max(most, beside(corner, p[0], p[1]));
            check(most <= Math.min(0.5, width / 120 + 0.05) + 0.1, "a corner of %.0f degrees in a river %.0f m wide: its line lies at most %.1f m from its middle, %d points", turn, width, most * 30, x.row().length);
        }

        FinishedRivers none = FinishedRivers.of(new RiverRouter.CellRivers(CI, CJ, List.of(), List.of(), 0f, null), null);
        check(none.courses().isEmpty(), "a cell without rivers has a record without courses");
        RiverRouter r = new RiverRouter(null, null, 5);
        check(r.finished(CI, CJ) == null, "a cell not worked out has none");
        List<FinishedRivers> told = new ArrayList<>();
        FinishedRivers.listen(told::add);
        f.tell();
        none.tell();
        check(told.equals(List.of(f, none)), "the listener is told of each");
        FinishedRivers.listen(x -> {
            throw new IllegalStateException("made up");
        });
        f.tell();
        f.tell();
        FinishedRivers.listen(null);
        check(true, "a listener that fails stops nothing");
        System.out.println(wrong == 0 ? "ALL GOOD" : wrong + " WRONG");
        if (wrong > 0) System.exit(1);
    }
}
