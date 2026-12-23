package com.github.xandergos.terraindiffusionmc.village;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Small gaps between ways: a street that ends a few blocks from the next one, a garden path that stops short of the
 * lane, a lane above the quay. People step across such a gap sooner or later, so where the ground between is nobody's,
 * dry and even, a path belongs there, first where it saves the longest way round. The plan of a settlement closes them
 * once everything stands ({@link #close}); {@link #near} finds the one most worth closing round any place, on any
 * {@link Ground}, so that a living settlement can look again after a house was built or torn down.
 */
public final class PathGaps {
    /** The ground as the search sees it: a plan, or the world itself. */
    public interface Ground {
        /** People walk here: a street, a square, a path, a quay. */
        boolean walk(int x, int z);

        /** Dry ground that is nobody's, with nothing on it: a path may be laid. */
        boolean free(int x, int z);

        /** Level people walk at, in half blocks (of the natural ground where nothing is laid). */
        int level(int x, int z);
    }

    /** Free columns between two walked ones: from (x, z), itself walked, {@code length} steps of (dx, dz); how much shorter the way becomes. */
    public record Gap(int x, int z, int dx, int dz, int length, int saves) {
        double worth() {
            return saves - 2.5 * length;
        }
    }

    /** Widest gap, how far round the shortest way is followed, and the detour that makes a path worth its while. */
    public static final int WIDEST = 6, ROUND = 64, WORTH = 24;

    private PathGaps() {
    }

    /** The gap most worth closing within reach of (x, z), or null. */
    public static Gap near(Ground g, int x, int z, int reach) {
        List<Gap> all = new ArrayList<>();
        Walk w = new Walk(g);
        for (int a = -reach; a <= reach; a++) for (int b = -reach; b <= reach; b++) w.from(x + b, z + a, all);
        all.sort(ORDER);
        return all.isEmpty() ? null : all.getFirst();
    }

    private static final Comparator<Gap> ORDER = Comparator.<Gap>comparingDouble(q -> -q.worth()).thenComparingInt(Gap::z).thenComparingInt(Gap::x).thenComparingInt(Gap::dx);

    /** The level at a step of the path across: even from one end to the other. */
    public static int level(Ground g, Gap q, int step) {
        int a = g.level(q.x, q.z), b = g.level(q.x + q.dx * (q.length + 1), q.z + q.dz * (q.length + 1));
        return a + Math.round((b - a) * step / (q.length + 1f));
    }

    /** Closes the gaps of a plan, two columns wide where there is room, with the surface of the humbler end. */
    static List<Gap> close(Layout l) {
        Ground g = new Ground() {
            @Override
            public boolean walk(int x, int z) {
                return l.walkable(x, z);
            }

            @Override
            public boolean free(int x, int z) {
                return l.free(x, z) && !l.taken(x, z);
            }

            @Override
            public int level(int x, int z) {
                return l.at(x, z) == Layout.NONE ? 2 * l.t.ground(x, z) : l.lv[l.t.near(x, z)];
            }
        };
        Walk w = new Walk(g);
        List<Gap> all = new ArrayList<>(), done = new ArrayList<>();
        for (int z = l.t.z0 + 1; z < l.t.z0 + l.t.h - 1; z++) for (int x = l.t.x0 + 1; x < l.t.x0 + l.t.w - 1; x++) w.from(x, z, all);
        all.sort(ORDER);
        for (Gap q : all) {
            // an earlier one may have shortened the way here already
            Gap now = w.across(q.x, q.z, q.dx, q.dz);
            if (now == null || now.worth() < q.worth() - 4) continue;
            int a = l.t.i(q.x, q.z), b = l.t.i(q.x + q.dx * (q.length + 1), q.z + q.dz * (q.length + 1));
            int like = l.top[b] == null || l.top[a] != null && l.age[a] >= l.age[b] && l.kind[a] == Layout.STREET ? a : b;
            int[] level = new int[q.length + 1];
            for (int i = 1; i <= q.length; i++) level[i] = level(g, q, i);
            for (int side = 0; side < 3; side++) {
                int o = side == 0 ? 0 : side == 1 ? 1 : -1;
                boolean ok = true;
                for (int i = 0; i <= q.length + 1 && ok; i++) {
                    int x = q.x + q.dx * i - q.dz * o, z = q.z + q.dz * i + q.dx * o;
                    ok = o == 0 || (i == 0 || i > q.length ? g.walk(x, z) : g.free(x, z) && Math.abs(2 * l.t.ground(x, z) - level[i]) <= 4);
                }
                if (!ok) continue;
                for (int i = 1; i <= q.length; i++) {
                    int x = q.x + q.dx * i - q.dz * o, z = q.z + q.dz * i + q.dx * o;
                    l.claim(x, z, Layout.STREET, level[i], l.owner[like]);
                    l.surface(x, z, l.top[like], l.half[like], l.fill[like]);
                }
                if (side == 1) break;
            }
            done.add(q);
        }
        return done;
    }

    /** Follows the ways round from one place, no farther than needed. */
    private static final class Walk {
        private static final int N = 2 * ROUND + 1;
        private final Ground g;
        private final short[] far = new short[N * N];
        private final int[] queue = new int[N * N];

        Walk(Ground g) {
            this.g = g;
        }

        /** All gaps that begin at a place, each pair of ends once. */
        void from(int x, int z, List<Gap> to) {
            if (!g.walk(x, z)) return;
            for (int d = 0; d < 2; d++) {
                if (!g.free(x + (1 - d), z + d)) continue;
                Gap q = across(x, z, 1 - d, d);
                if (q != null) to.add(q);
            }
        }

        Gap across(int x, int z, int dx, int dz) {
            int n = 0, at = g.level(x, z);
            while (n <= WIDEST && g.free(x + dx * (n + 1), z + dz * (n + 1))) n++;
            int tx = x + dx * (n + 1), tz = z + dz * (n + 1);
            if (n == 0 || n > WIDEST || !g.walk(tx, tz)) return null;
            int to = g.level(tx, tz);
            if (Math.abs(to - at) > n + 1) return null;      // a wall, not a gap: that takes stairs
            for (int i = 1; i <= n; i++) if (Math.abs(g.level(x + dx * i, z + dz * i) - at - (to - at) * i / (n + 1f)) > 3) return null;
            int round = round(x, z, tx, tz);
            return round - n - 1 < WORTH + 2 * n ? null : new Gap(x, z, dx, dz, n, round - n - 1);
        }

        /** Length of the way from one place to the other, {@link #ROUND} where it is longer than that. */
        private int round(int x, int z, int tx, int tz) {
            walk(x, z);
            int f = far[(tz - z + ROUND) * N + tx - x + ROUND];
            return f == 0 ? ROUND : f - 1;
        }

        private void walk(int x, int z) {
            Arrays.fill(far, (short) 0);
            int head = 0, tail = 0, mid = ROUND * N + ROUND;
            far[mid] = 1;
            queue[tail++] = mid;
            while (head < tail) {
                int i = queue[head++], a = i % N, b = i / N;
                if (far[i] > ROUND) break;
                for (int d = 0; d < 4; d++) {
                    int c = a + (d == 0 ? 1 : d == 1 ? -1 : 0), e = b + (d == 2 ? 1 : d == 3 ? -1 : 0);
                    if (c < 0 || e < 0 || c >= N || e >= N) continue;
                    int j = e * N + c;
                    if (far[j] != 0 || !g.walk(x + c - ROUND, z + e - ROUND)) continue;
                    far[j] = (short) (far[i] + 1);
                    queue[tail++] = j;
                }
            }
        }
    }
}
