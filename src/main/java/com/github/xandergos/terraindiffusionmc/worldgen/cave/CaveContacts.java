package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import java.util.Arrays;
import java.util.PriorityQueue;

/**
 * Where water runs on top of beds that do not dissolve, in one region: the undersides of the soluble beds over the water, column
 * by column, and from each place on them the way on. Water keeps to its bed and falls with it until a hillside cuts it; where
 * the bed below is thin, or a fault or a wide joint breaks it, it goes through to the next soluble bed under it.
 */
final class CaveContacts {
    /** Blocks between two heights the rock is asked at, least thickness of a soluble bed that counts. */
    private static final int STEP = 4, THICK = 5;
    /** Greatest thickness (blocks) of a bed that water breaks through anywhere, and where a fault or a wide joint helps. */
    private static final int THIN = 10, BROKEN = 48;
    /** Steepest fall (blocks) between two columns, and how high (m) water is dammed up behind a rise of the bed at most. */
    private static final double FALL = 10, DAM = 30;
    /** How much longer a way counts for each block of water it leads under: water that stands dissolves little, and one can walk round it. */
    private static final double DEEP = 1.5;
    /** Longest way (blocks) from under 12 blocks of rock out to a hillside: on a gentle slope the last stretch lies shallow. */
    private static final int OUT = 112;
    /** Height (blocks) of the middle line of a passage over the bed it runs on. */
    static final double OVER = 1.2;

    private final CavePlan plan;
    private final int g, x0, z0;
    private final long seed;
    private final CaveRock.Point p = new CaveRock.Point();

    int count;
    /** Per contact: grid column, height of the bed's upper face (blocks over the sea), the soluble layer on it, the next contact below it (-1 none). */
    int[] column = new int[4096], layer = new int[4096], below = new int[4096];
    double[] height = new double[4096];
    /** Upper face of the next soluble rock below the bed, NaN if none was found near enough. */
    double[] under = new double[4096];
    private float[] speed = new float[4096];
    private boolean[] broken = new boolean[4096];
    /** First contact of a column, the lowest one; those of column c are {@code first[c] .. first[c + 1] - 1}. */
    final int[] first;
    /** Whether the ground of a column is rock that dissolves. */
    final boolean[] bare;

    /** Where a hillside cuts a contact and its water comes out, {x, z}, else null; and which contacts lead to such places in this region. */
    double[][] mouth;
    boolean[] own;

    /** Cost of the way out from each contact, the contact it goes to (-1: it is a way out itself), and how high the water stands on it. */
    double[] cost;
    int[] on;
    double[] stands;
    /** Whether water stands over a contact on its way to a spring of this region. */
    boolean[] dip;

    CaveContacts(CavePlan plan, int region) {
        this.plan = plan;
        this.g = plan.grid;
        this.x0 = region % plan.n * g;
        this.z0 = region / plan.n * g;
        this.seed = plan.seed(region);
        first = new int[g * g + 1];
        bare = new boolean[g * g];
        short[] roof = plan.roofs(region);
        double[] joints = plan.rock.joints(plan.ground.originX() + (x0 + g / 2) * CavePlan.GRID * plan.mpb, plan.ground.originZ() + (z0 + g / 2) * CavePlan.GRID * plan.mpb);
        double least = Double.POSITIVE_INFINITY;
        for (double r : roof) least = Math.min(least, r);
        double low = Math.max(2, Math.max(least + CavePlan.ROOF + 5, plan.hops[region] < 0 ? 2 : plan.water[region] + 6));
        for (int c = 0; c < g * g; c++) {
            first[c] = count;
            int cx = c % g, cz = c / g;
            if (cx < 1 || cz < 1 || cx >= g - 1 || cz >= g - 1) continue;
            scan(c, low, roof[c], joints);
        }
        first[g * g] = count;
        cost = new double[count];
        on = new int[count];
        stands = new double[count];
        springs(region, roof);
    }

    /** Springs at the low places of each bed's foot on the hillsides. */
    private void springs(int region, short[] roof) {
        java.util.List<double[]> places = new java.util.ArrayList<>();
        for (int i = 0; i < count; i++) {
            int c = column[i], cx = c % g, cz = c / g;
            if (cx < 2 || cz < 2 || cx >= g - 2 || cz >= g - 2) continue;
            boolean slope = false;   // (whether the ground is as low as that anywhere near)
            for (int d = 0; d < 8 && !slope; d++)
                for (int s = 1; s <= OUT / CavePlan.GRID && !slope; s++) {
                    int px = cx + s * (d < 3 ? 1 : d < 6 ? -1 : 0), pz = cz + s * (d % 3 == 0 ? 0 : d % 3 == 1 ? 1 : -1);
                    if (d >= 6) pz = d == 6 ? cz + s : cz - s;
                    if (px < 0 || pz < 0 || px >= g || pz >= g) break;
                    slope = roof[pz * g + px] + CavePlan.ROOF + 4 <= height[i];
                }
            if (!slope) continue;
            places.add(new double[]{height[i] + 12 * CavePlan.unit(seed + c * 53L + layer[i]), i});
        }
        places.sort((p, q) -> p[0] != q[0] ? Double.compare(p[0], q[0]) : Double.compare(p[1], q[1]));
        mouth = new double[count][];
        double[] out = new double[count];
        Arrays.fill(out, Double.POSITIVE_INFINITY);
        java.util.Map<Integer, Integer> tries = new java.util.HashMap<>();
        java.util.List<Integer> have = new java.util.ArrayList<>();
        int most = 2 + (int) Math.round(6 * plan.amount);
        for (double[] p : places) {
            int i = (int) p[1], same = 0;
            boolean apart = true;
            for (int h : have) {
                if (layer[h] != layer[i]) continue;
                same++;
                apart &= Math.hypot(x(column[h]) - x(column[i]), z(column[h]) - z(column[i])) > 140;
            }
            if (!apart || same >= most) continue;
            double[] in = over(i);
            if (tries.merge(layer[i], 1, Integer::sum) > 60) continue;
            mouth[i] = plan.hillside(region, in[0], in[1], in[2], OUT);
            if (mouth[i] == null) continue;
            out[i] = 0;
            have.add(i);
        }
        ways(out, new boolean[count], 1);
        own = new boolean[count];
        dip = new boolean[count];
        for (int i = 0; i < count; i++) {
            own[i] = cost[i] < Double.POSITIVE_INFINITY;
            dip[i] = own[i] && stands[i] > height[i];
        }
    }

    /** Where the passage over a contact runs: {x, y, z}. */
    double[] over(int i) {
        int cx = column[i] % g, cz = column[i] / g;
        long h = CavePlan.mix(seed + column[i] * 0x9E3779B9L + layer[i] * 0x7F4A7C15L);
        double x = x(column[i]), z = z(column[i]), y = height[i] + OVER;
        double px = x + 10 * (CavePlan.unit(h) - 0.5), pz = z + 10 * (CavePlan.unit(h + 1) - 0.5);
        boolean edge = cx < 2 || cz < 2 || cx >= g - 2 || cz >= g - 2;   // (streams cross the edge of a region from the middle of a column)
        return !edge && plan.dissolves(px, y, pz) >= CavePlan.SOLUBLE && plan.dissolves(px, y - 2 * OVER, pz) < CavePlan.SOLUBLE ? new double[]{px, y, pz} : new double[]{x, y, z};
    }

    double x(int c) {
        return (x0 + c % g + 0.5) * CavePlan.GRID;
    }

    double z(int c) {
        return (z0 + c / g + 0.5) * CavePlan.GRID;
    }

    private void scan(int c, double low, double high, double[] joints) {
        double x = x(c), z = z(c), top = plan.ground.top(x, z);
        bare[c] = plan.dissolves(x, top - 2, z) >= CavePlan.SOLUBLE;
        // (a bed that begins under the lowest height is followed down to its end)
        boolean was = plan.dissolves(x, low, z) >= CavePlan.SOLUBLE;
        double face = Double.NaN;
        if (!was) for (double y = low - STEP; y > low - BROKEN && Double.isNaN(face); y -= STEP) if (plan.dissolves(x, y, z) >= CavePlan.SOLUBLE) face = face(x, z, y, y + STEP, true);
        int last = -1;
        for (double y = low + STEP; y < high - OVER; y += STEP) {
            boolean is = plan.dissolves(x, y, z) >= CavePlan.SOLUBLE;
            if (is == was) continue;
            double f = face(x, z, y - STEP, y, was);
            was = is;
            if (!is) {
                face = f;
                continue;
            }
            if (f + THICK > high + CavePlan.ROOF || plan.dissolves(x, f + THICK, z) < CavePlan.SOLUBLE || f + 2 * OVER > high) continue;
            if (count == column.length) grow();
            plan.rock.at(plan.ground.originX() + x * plan.mpb, (f + OVER) * plan.mpb, plan.ground.originZ() + z * plan.mpb, p);
            boolean fault = p.faultDistance < 14 * plan.mpb;
            double v = Math.exp(1.1 * (CavePlan.unit(seed + c * 17L + p.layer * 1_000_003L) - 0.5)) * (fault ? 3 : 1);
            boolean wide = false;
            for (int s = 0; s + 2 < joints.length; s += 3) {
                double apart = 44 + 20 * s / 3.0, u = (x * joints[s] + z * joints[s + 1]) / apart;
                if (Math.abs(u - Math.rint(u)) * apart >= 9 || CavePlan.unit(seed + 131 * (long) Math.rint(u) + s) >= 0.6) continue;
                v *= 2;
                wide |= CavePlan.unit(seed + c * 41L + p.layer) < 0.08;
            }
            column[count] = c;
            height[count] = f;
            layer[count] = p.layer;
            below[count] = last;
            under[count] = face;
            speed[count] = (float) v;
            double through = f - face;
            broken[count] = through <= THIN || (fault || wide) && through <= BROKEN;
            last = count++;
        }
    }

    /** Where between two heights the rock changes, to a quarter of a block. */
    private double face(double x, double z, double lo, double hi, boolean lowerDissolves) {
        while (hi - lo > 0.25) {
            double m = 0.5 * (lo + hi);
            if (plan.dissolves(x, m, z) >= CavePlan.SOLUBLE == lowerDissolves) lo = m;
            else hi = m;
        }
        return hi;
    }

    private void grow() {
        int n = 2 * count;
        column = Arrays.copyOf(column, n);
        layer = Arrays.copyOf(layer, n);
        below = Arrays.copyOf(below, n);
        height = Arrays.copyOf(height, n);
        under = Arrays.copyOf(under, n);
        speed = Arrays.copyOf(speed, n);
        broken = Arrays.copyOf(broken, n);
    }

    /** Whether water breaks through the bed under a contact. */
    boolean broken(int i) {
        return broken[i];
    }

    /**
     * Works out the way on from every contact: the quickest one to any way out.
     *
     * @param out    per contact what the way out there costs, infinite where there is none
     * @param passed contacts that have a passage already: ways along them are preferred
     */
    void ways(double[] out, boolean[] passed, double prefer) {
        Arrays.fill(cost, Double.POSITIVE_INFINITY);
        Arrays.fill(on, -1);
        double dam = Math.max(3, DAM / plan.mpb);
        PriorityQueue<double[]> queue = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Double.compare(a[0], b[0]) : Double.compare(a[1], b[1]));
        for (int i = 0; i < count; i++) {
            if (out[i] == Double.POSITIVE_INFINITY) continue;
            cost[i] = out[i];
            stands[i] = height[i];
            queue.add(new double[]{out[i], i});
        }
        // breaks lead up from a contact to those over it: each contact has at most one below, but may be below several
        while (!queue.isEmpty()) {
            double[] q = queue.poll();
            int i = (int) q[1], c = column[i];
            if (q[0] > cost[i]) continue;
            for (int dz = -1; dz <= 1; dz++)
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dz == 0) continue;
                    int o = c + dz * g + dx;
                    for (int j = first[o]; j < first[o + 1]; j++) {
                        double rise = height[j] - height[i];
                        if (rise > FALL || layer[j] != layer[i] || stands[i] - height[j] > dam) continue;
                        double t = cost[i] + Math.sqrt(dx * dx + dz * dz) * 0.5 * (1 / speed(i, passed, prefer) + 1 / speed(j, passed, prefer)) * (1 + DEEP * Math.max(0, stands[i] - height[j]));
                        if (t >= cost[j]) continue;
                        cost[j] = t;
                        on[j] = i;
                        stands[j] = Math.max(height[j], stands[i]);
                        queue.add(new double[]{t, j});
                    }
                }
            int j = i + 1;   // (the next contact over it in this column)
            if (j < first[c + 1] && below[j] == i && broken[j]) {
                double t = cost[i] + 25 + 0.5 * (height[j] - under[j]);
                if (t < cost[j]) {
                    cost[j] = t;
                    on[j] = i;
                    stands[j] = height[j];
                    queue.add(new double[]{t, j});
                }
            }
        }
    }

    private double speed(int i, boolean[] passed, double prefer) {
        return passed[i] ? speed[i] * prefer : speed[i];
    }
}
