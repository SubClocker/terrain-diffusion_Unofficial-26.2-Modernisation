package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import java.util.ArrayList;
import java.util.List;

/**
 * What the caves of one cell of the river network share: its regions, the level of the water in each, where it comes out, and
 * the gates between regions. Everything follows from the cell's own ground, rivers and rock, so a region is the same whatever
 * was made before it, and both sides of a gate read the same gate. No passage crosses the edge of a cell.
 *
 * <p>A region with a spring has its water at the level of the lowest river, lake or shore that soluble rock reaches. A region
 * without one drains through a gate to a neighbour that is nearer to a spring; its water stands just under the sill of that
 * gate. So water goes to ever nearer springs and never round, over any number of regions of the cell.
 *
 * <p>In flat land no soluble rock stands high enough over the river. There the passages lie deeper, all under water that stands
 * as high as the river, closed off from it by {@link #ROOF} blocks of rock; regions behind join in through gates under water.
 *
 * <p>Where none of this is to be had the water comes out on a hillside, at the lowest place where one cuts a bed of soluble rock
 * that goes on below. A region with none of the four has no water level; water that runs on top of a bed ({@link CaveContacts})
 * needs none.
 */
public final class CavePlan {
    /** Blocks along a cell of the grid the passages are sought on, and rock kept over them. */
    static final int GRID = 16, ROOF = 12;
    /** Largest region (blocks). */
    private static final int REGION = 1024;
    /** Rock that dissolves less carries no passage. */
    static final float SOLUBLE = 0.25f;
    /** How far (blocks) the highest cells lie under the water of flat land, and how deep a river's bed is taken to lie under its surface. */
    private static final int SUNK = 18, BED = 4;
    /** How much higher (blocks) than the water on both sides a gate lies. */
    private static final int SILL = 6;
    /** Cells of the slab of rock under each level, one above the other, and their height (blocks). */
    static final int DEEP = 6, STEP = 4;
    /** Gates and springs are joined to passages at most this many cells away. */
    private static final int NEAR = 4;
    /**
     * How much of a network is made: {@link #MANY} for worlds that are fun to explore, {@link #NATURE} for about as much passage
     * under a square kilometre as well-known real systems have.
     */
    public static final double MANY = 1, NATURE = 0.1;

    /** A passage from one region to the next: straight across their edge at (x, y, z), counted from the cell's corner; {@code sunk}: under the water of both. */
    record Gate(int from, int to, boolean alongX, double x, double y, double z, boolean drain, boolean sunk) {
        /** Half its length (blocks): so far it is the same from both sides. */
        static final int REACH = 24;

        /** Its end in one of its two regions: x and z. */
        double[] end(int region) {
            int s = region == Math.min(from, to) ? -REACH : REACH;
            return new double[]{x + (alongX ? s : 0), z + (alongX ? 0 : s)};
        }
    }

    final CaveGround ground;
    final CaveRock rock;
    final long seed;
    /** Regions along a side, blocks along a region, grid cells along a region. */
    final int n, blocks, grid;
    final double mpb, amount;
    /** Per region: level of the water (NaN: none), regions to go to the next spring (-1: no way out), and the spring {x, y, z, water x, water z} or null. */
    final double[] water;
    /** Middle of the highest cells that belong to that water: its level, or some way under it in flat land. */
    final double[] top;
    final boolean[] sunk;
    final int[] hops;
    final double[][] spring;
    /** Whether that spring lies on a hillside, not at a river, a lake or the sea. */
    final boolean[] onHill;
    /** Per region the grid column its water leaves by, and the columns that hang together with it below the water: z * grid + x. */
    final int[] root;
    private final boolean[][] joined;
    /** Per grid column of the cell the bed of the lowest river, lake or sea in it or beside it. */
    private final short[] bed;
    private final short[][] roofs;
    private final java.lang.ref.SoftReference<CaveContacts>[] contacts;
    final List<Gate> gates = new ArrayList<>();
    private final CaveRock.Point p = new CaveRock.Point();

    /** A seed for a region. */
    long seed(int region) {
        return mix(seed + 0x632BE59BD9B4E019L * (region + 1));
    }

    /** Regions along a side of a cell: as few as keep them at most {@link #REGION} blocks wide and let each hold whole chunks. */
    static int along(int size) {
        int n = Math.max(1, (size + REGION - 1) / REGION);
        while (n < size / 16 && size / 16 % n != 0) n++;
        return n;
    }

    /**
     * @param seed   of the world and the cell together
     * @param amount how much of the network is made, {@link #NATURE} .. {@link #MANY}
     */
    @SuppressWarnings("unchecked")
    public CavePlan(CaveGround ground, CaveRock rock, long seed, double amount) {
        this.ground = ground;
        this.rock = rock;
        this.seed = seed;
        this.amount = amount;
        this.mpb = ground.metresPerBlock();
        this.n = along(ground.size());
        this.blocks = ground.size() / n;
        this.grid = blocks / GRID;
        int all = n * n;
        water = new double[all];
        top = new double[all];
        sunk = new boolean[all];
        hops = new int[all];
        spring = new double[all][];
        onHill = new boolean[all];
        root = new int[all];
        joined = new boolean[all][];
        roofs = new short[all][];
        contacts = new java.lang.ref.SoftReference[all];
        java.util.Arrays.fill(water, Double.NaN);
        java.util.Arrays.fill(hops, -1);
        bed = new short[n * grid * n * grid];
        java.util.Arrays.fill(bed, Short.MAX_VALUE);
        for (double[] w : ground.water()) {
            int cx = (int) (w[0] / GRID), cz = (int) (w[1] / GRID);
            for (int gz = Math.max(0, cz - 1); gz <= Math.min(n * grid - 1, cz + 1); gz++)
                for (int gx = Math.max(0, cx - 1); gx <= Math.min(n * grid - 1, cx + 1); gx++)
                    bed[gz * n * grid + gx] = (short) Math.min(bed[gz * n * grid + gx], Math.floor(w[2]) - BED);
        }
        for (int r = 0; r < all; r++) {
            double[] s = spring(r, 0);
            if (s != null) leaves(r, 0, s[1], s[1], s);
        }
        drains();
        for (int r = 0; r < all; r++) {
            double[] s = hops[r] < 0 ? spring(r, SUNK) : null;
            if (s == null) continue;
            sunk[r] = true;
            leaves(r, 0, s[1], s[1] - SUNK, s);
        }
        drains();
        for (int r = 0; r < all; r++) {
            double[] s = hops[r] < 0 ? hillside(r) : null;
            if (s == null) continue;
            onHill[r] = true;
            leaves(r, 0, s[1], s[1], s);
        }
        drains();
        links();
    }

    /** A region's water stands at {@code level}, its passages reach up to {@code top}, and it leaves at a place {@code at} (x, any, z). */
    private void leaves(int r, int far, double level, double top, double[] at) {
        water[r] = level;
        this.top[r] = top;
        hops[r] = far;
        if (far == 0) spring[r] = at;
        double low = bottom(top);
        root[r] = near(r, at[0], at[2], low, null);
        short[] roof = roofs(r);
        boolean[] in = new boolean[grid * grid];
        int[] stack = new int[grid * grid];
        int k = 0;
        stack[k++] = root[r];
        in[root[r]] = true;
        while (k > 0) {
            int c = stack[--k], cx = c % grid, cz = c / grid;
            for (int d = 0; d < 4; d++) {
                int px = cx + (d == 0 ? 1 : d == 2 ? -1 : 0), pz = cz + (d == 1 ? 1 : d == 3 ? -1 : 0), o = pz * grid + px;
                if (px < 1 || pz < 1 || px >= grid - 1 || pz >= grid - 1 || in[o] || roof[o] < low) continue;
                in[o] = true;
                stack[k++] = o;
            }
        }
        joined[r] = in;
    }

    /** Middle of the lowest cells under a level. */
    private static double bottom(double level) {
        return level - (DEEP - 1) * STEP;
    }

    /** The column nearest to a place that has rock over height {@code low} and, if given, is one of {@code of}; -1 none within {@link #NEAR}. */
    private int near(int r, double x, double z, double low, boolean[] of) {
        int cx = (int) Math.floor(x / GRID) - r % n * grid, cz = (int) Math.floor(z / GRID) - r / n * grid, best = -1, d2 = Integer.MAX_VALUE;
        short[] roof = roofs(r);
        for (int dz = -NEAR; dz <= NEAR; dz++)
            for (int dx = -NEAR; dx <= NEAR; dx++) {
                int px = cx + dx, pz = cz + dz, d = dx * dx + dz * dz;
                if (px < 1 || pz < 1 || px >= grid - 1 || pz >= grid - 1 || d >= d2 || roof[pz * grid + px] < low || of != null && !of[pz * grid + px]) continue;
                d2 = d;
                best = pz * grid + px;
            }
        return best;
    }

    /** The column of a region with a way to its spring that is nearest to a place, -1 none. */
    int joined(int r, double x, double z) {
        return near(r, x, z, bottom(top[r]), joined[r]);
    }

    /** Per grid column of a region: highest place (blocks over the sea, rounded down) for the middle of a passage. */
    short[] roofs(int r) {
        if (roofs[r] != null) return roofs[r];
        short[] out = new short[grid * grid];
        for (int cz = 0; cz < grid; cz++)
            for (int cx = 0; cx < grid; cx++) out[cz * grid + cx] = (short) Math.floor(roof(r % n * grid + cx, r / n * grid + cz));
        return roofs[r] = out;
    }

    /** Regions of the cell. */
    public int regions() {
        return n * n;
    }

    public double water(int region) {
        return water[region];
    }

    float dissolves(double x, double y, double z) {
        rock.at(ground.originX() + x * mpb, y * mpb, ground.originZ() + z * mpb, p);
        return p.dissolves;
    }

    /** Distance (m) to the nearest fault from where {@link #dissolves} was asked last. */
    float fault() {
        return p.faultDistance;
    }

    private boolean inside(int region, double x, double z) {
        return Math.floor(x / blocks) == region % n && Math.floor(z / blocks) == region / n;
    }

    /** Whether a river, a lake or the sea lies in the grid column of a place or in one beside it. */
    boolean damp(double x, double z) {
        int gx = (int) Math.floor(x / GRID), gz = (int) Math.floor(z / GRID);
        return bed[gz * n * grid + gx] != Short.MAX_VALUE;
    }

    /** Top of the ground (blocks over the sea), under rivers and lakes their bed. */
    double cover(double x, double z) {
        int gx = Math.max(0, Math.min(n * grid - 1, (int) Math.floor(x / GRID))), gz = Math.max(0, Math.min(n * grid - 1, (int) Math.floor(z / GRID)));
        return Math.min(ground.top(x, z), bed[gz * n * grid + gx]);
    }

    /**
     * The lowest water of a region that soluble rock reaches, or, with {@code deep} above 0, that has such rock so many blocks
     * under its level: {x, level, z of the rock, x and z of the water}, or null.
     */
    private double[] spring(int region, int deep) {
        List<double[]> all = new ArrayList<>();
        java.util.HashSet<Integer> seen = new java.util.HashSet<>();
        for (double[] w : ground.water()) {
            if (!inside(region, w[0], w[1])) continue;
            if (seen.add((int) (w[1] / GRID) * 4096 + (int) (w[0] / GRID))) all.add(w);
        }
        all.sort((a, b) -> a[2] != b[2] ? Double.compare(a[2], b[2]) : a[0] != b[0] ? Double.compare(a[0], b[0]) : Double.compare(a[1], b[1]));
        int x0 = region % n * grid, z0 = region / n * grid;
        for (double[] w : all) {
            int cx = (int) (w[0] / GRID), cz = (int) (w[1] / GRID);
            double[] best = null;
            double near = Double.POSITIVE_INFINITY;
            for (int dz = -5; dz <= 5; dz++)
                for (int dx = -5; dx <= 5; dx++) {
                    int gx = cx + dx, gz = cz + dz;
                    if (gx < x0 + 1 || gz < z0 + 1 || gx >= x0 + grid - 1 || gz >= z0 + grid - 1) continue;
                    double x = (gx + 0.5) * GRID, z = (gz + 0.5) * GRID, d = dx * dx + dz * dz;
                    if (d >= near) continue;
                    double y = w[2] - deep, roof = roofs(region)[(gz - z0) * grid + gx - x0];
                    if (deep > 0) for (int k = 0; k < DEEP && y > roof; k++) y -= STEP;
                    if (roof < y || dissolves(x, y, z) < SOLUBLE) continue;
                    near = d;
                    best = new double[]{x, w[2], z, w[0], w[1]};
                }
            if (best != null) return best;
        }
        return null;
    }

    /** How far (blocks) an old spring lies under the passage that leads to it. */
    static final double FALL = 0.4;
    private static final double[][] COMPASS = new double[16][];

    static {
        for (int d = 0; d < 16; d++) COMPASS[d] = new double[]{StrictMath.cos(d * Math.PI / 8), StrictMath.sin(d * Math.PI / 8)};
    }

    static final int[][] ROUND = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}, {2, 0}, {0, 2}, {-2, 0}, {0, -2}};

    /** Lowest ground two cells round a column, as far as the roofs tell. */
    static double valley(short[] roof, int grid, int cx, int cz) {
        int low = Integer.MAX_VALUE;
        for (int[] d : ROUND) low = Math.min(low, roof[(cz + d[1]) * grid + cx + d[0]]);
        return low + ROOF + 4;
    }

    /** The lowest place of a region where a hillside cuts soluble rock with some more of it below: {x, level of the water, z, x, z}, or null. */
    private double[] hillside(int r) {
        short[] roof = roofs(r);
        double[] best = null;
        double low = Double.POSITIVE_INFINITY;
        for (int cz = 2; cz < grid - 2; cz++)
            for (int cx = 2; cx < grid - 2; cx++) {
                double x = (r % n * grid + cx + 0.5) * GRID, z = (r / n * grid + cz + 0.5) * GRID, y = valley(roof, grid, cx, cz) + 3;
                for (; y <= roof[cz * grid + cx] && y < low; y += STEP) {
                    if (dissolves(x, y, z) < SOLUBLE || dissolves(x, y - 13, z) < SOLUBLE) continue;
                    low = y;
                    best = new double[]{x, y - 3, z, x, z};
                }
            }
        return best;
    }

    /** Where a level way out from (x, y, z) through soluble rock first meets the open air, at most {@code far} blocks away: {x, z}, or null. */
    double[] hillside(int region, double x, double y, double z, double far) {
        int x0 = region % n * blocks, z0 = region / n * blocks;
        double[] best = null;
        double low = water[region] > 0 ? water[region] + 1 : 1;
        for (double[] d : COMPASS)
            for (double s = 2; s < far; s++) {
                double px = x + s * d[0], pz = z + s * d[1];
                if (px < x0 + 12 || pz < z0 + 12 || px > x0 + blocks - 12 || pz > z0 + blocks - 12) break;
                double top = ground.top(px, pz);
                if (damp(px, pz)) break;
                if (top <= y - 1) {
                    if (top >= low) {
                        far = s;
                        best = new double[]{px, pz};
                    }
                    break;
                }
                if (dissolves(px, y, pz) < SOLUBLE || dissolves(px, y - FALL, pz) < SOLUBLE) break;
            }
        return best;
    }

    /** Highest place (blocks over the sea) for the middle of a passage in a grid column: under {@link #ROOF} blocks of rock and its own height. */
    double roof(int gx, int gz) {
        double t = Double.POSITIVE_INFINITY;
        for (int k = 0; k < 5; k++)
            t = Math.min(t, ground.top((gx + (k == 4 ? 0.5 : (k & 1))) * GRID, (gz + (k == 4 ? 0.5 : k >> 1)) * GRID));
        t = Math.min(t, bed[gz * n * grid + gx]);
        return t - ROOF - 4;
    }

    /** Leads every region without a spring to one that is nearer to a spring, over the lowest sill of soluble rock. */
    private void drains() {
        for (int far = 1; far <= 2 * n; far++) {
            Gate[] found = new Gate[n * n];
            for (int r = 0; r < n * n; r++) {
                if (hops[r] >= 0) continue;
                for (int d = 0; d < 4; d++) {
                    int o = beside(r, d);
                    if (o < 0 || hops[o] != far - 1) continue;
                    Gate g = gate(r, o, water[o] + SILL, 0, true);
                    if (g == null && sunk[o]) g = sunkGate(r, o, 0, true);
                    if (g != null && (found[r] == null || g.y < found[r].y)) found[r] = g;
                }
            }
            for (int r = 0; r < n * n; r++) {
                if (found[r] == null) continue;
                double[] e = found[r].end(r);
                double[] at = {e[0], 0, e[1]};
                sunk[r] = found[r].sunk;
                if (sunk[r]) leaves(r, far, water[found[r].to], top[found[r].to], at);
                else leaves(r, far, Math.floor(found[r].y) - 2, Math.floor(found[r].y) - 2, at);
                gates.add(found[r]);
            }
        }
    }

    /** Ways between regions that drain each for itself: over the water of both, or under it where it stands at one level. */
    private void links() {
        for (int r = 0; r < n * n; r++)
            for (int d = 0; d < 2; d++) {
                int o = beside(r, d);
                if (o < 0 || hops[r] < 0 || hops[o] < 0) continue;
                boolean drain = false;
                for (Gate g : gates) drain |= g.from == r && g.to == o || g.from == o && g.to == r;
                long h = mix(seed ^ 0x51AB1E5L * (r * 64L + d));
                if (!drain && unit(h) > 0.8) continue;
                Gate g = gate(r, o, Math.max(water[r], water[o]) + SILL + 24 * unit(mix(h + 1)), 1 + d, false);
                if (g == null && sunk[r] && sunk[o] && water[r] == water[o]) g = sunkGate(r, o, 1 + d, false);
                if (g != null) gates.add(g);
            }
    }

    /** The highest way from region a to region b through the soluble rock under the water of b, or null. */
    private Gate sunkGate(int a, int b, int salt, boolean drain) {
        boolean alongX = a / n == b / n;
        int ex = Math.max(a % n, b % n) * blocks, ez = Math.max(a / n, b / n) * blocks;
        Gate best = null;
        double most = Double.NEGATIVE_INFINITY;
        for (int t = 1; t < grid / 2 - 1; t++) {
            double at = (2 * t + 1) * GRID, x = alongX ? ex : ex + at, z = alongX ? ez + at : ez, high = top[b];
            for (int s = -Gate.REACH; s <= Gate.REACH; s += 6) high = Math.min(high, cover(alongX ? x + s : x, alongX ? z : z + s) - ROOF - 4);
            Gate g = new Gate(a, b, alongX, x, 0, z, drain, true);
            double[] ea = g.end(a), eb = g.end(b);
            if (joined(b, eb[0], eb[1]) < 0 || (drain ? near(a, ea[0], ea[1], bottom(top[b]), null) : joined(a, ea[0], ea[1])) < 0) continue;
            double luck = 14 * unit(mix(seed ^ (a * 31L + b) * 0x9E3779B97F4A7C15L ^ (t * 7919L + salt)));
            for (double y = Math.floor(high); y >= top[b] - (DEEP - 1) * STEP && y + luck > most; y -= 4) {
                boolean open = true;
                for (int s = -Gate.REACH; s <= Gate.REACH && open; s += 6) open = dissolves(alongX ? x + s : x, y, alongX ? z : z + s) >= SOLUBLE;
                if (!open) continue;
                most = y + luck;
                best = new Gate(a, b, alongX, x, y, z, drain, true);
                break;
            }
        }
        return best;
    }

    /** Neighbour of a region: 0 east, 1 south, 2 west, 3 north; -1 past the cell's edge. */
    private int beside(int r, int d) {
        int x = r % n + (d == 0 ? 1 : d == 2 ? -1 : 0), z = r / n + (d == 1 ? 1 : d == 3 ? -1 : 0);
        return x < 0 || z < 0 || x >= n || z >= n ? -1 : z * n + x;
    }

    /**
     * The lowest way through soluble rock from region a to region b at {@code least} blocks over the sea or more, or null. Only
     * where passages can lead on from it on both sides.
     */
    private Gate gate(int a, int b, double least, int salt, boolean drain) {
        boolean alongX = a / n == b / n;
        int ex = Math.max(a % n, b % n) * blocks, ez = Math.max(a / n, b / n) * blocks;
        Gate best = null;
        double worst = Double.POSITIVE_INFINITY;
        for (int t = 1; t < grid / 2 - 1; t++) {
            double at = (2 * t + 1) * GRID, x = alongX ? ex : ex + at, z = alongX ? ez + at : ez;
            double top = Double.POSITIVE_INFINITY;
            for (int s = -Gate.REACH; s <= Gate.REACH; s += 12) top = Math.min(top, cover(alongX ? x + s : x, alongX ? z : z + s));
            top -= ROOF + 4;
            Gate g = new Gate(a, b, alongX, x, 0, z, drain, false);
            double[] ea = g.end(a), eb = g.end(b);
            if (joined(b, eb[0], eb[1]) < 0 || !drain && joined(a, ea[0], ea[1]) < 0) continue;
            // (a little chance in the choice, or all gates would sit at the lowest corner of the edge)
            double luck = 14 * unit(mix(seed ^ (a * 31L + b) * 0x9E3779B97F4A7C15L ^ (t * 7919L + salt)));
            for (double y = Math.ceil(least); y <= Math.min(top, least + 160) && y + luck < worst; y += 4) {
                boolean open = true;
                for (int s = -Gate.REACH; s <= Gate.REACH && open; s += 6) open = dissolves(alongX ? x + s : x, y, alongX ? z : z + s) >= SOLUBLE;
                if (!open || drain && near(a, ea[0], ea[1], bottom(Math.floor(y) - 2), null) < 0) continue;
                worst = y + luck;
                best = new Gate(a, b, alongX, x, y, z, drain, false);
                break;
            }
        }
        return best;
    }

    /** Water on top of a bed that goes on into the next region: its way across the edge, and the contact it comes from and gets to. */
    record Stream(Gate gate, int out, int in) {
    }

    /** The undersides of a region's soluble beds; made again when memory was short. */
    CaveContacts contacts(int r) {
        CaveContacts c = contacts[r] == null ? null : contacts[r].get();
        if (c == null) contacts[r] = new java.lang.ref.SoftReference<>(c = new CaveContacts(this, r));
        return c;
    }

    /**
     * The streams between a region and the one east (d = 0) or south (d = 1) of it. Only from where water has no spring of its own
     * to where it has one, so none goes round and none goes further than one region.
     */
    List<Stream> streams(int r, int d) {
        List<Stream> out = new ArrayList<>();
        int o = beside(r, d);
        if (o < 0) return out;
        CaveContacts a = contacts(r), b = contacts(o);
        int last = -9, most = 1 + (int) Math.round(3 * amount);
        for (int t = 2; t < grid - 2 && out.size() < most; t++) {
            if (t - last < 8) continue;
            int ca = d == 0 ? t * grid + grid - 2 : (grid - 2) * grid + t, cb = d == 0 ? t * grid + 1 : grid + t;
            for (int i = a.first[ca]; i < a.first[ca + 1] && last != t; i++)
                for (int j = b.first[cb]; j < b.first[cb + 1] && last != t; j++) {
                    if (a.layer[i] != b.layer[j] || a.own[i] == b.own[j]) continue;
                    boolean there = b.own[j];
                    if (there ? b.dip[j] : a.dip[i]) continue;   // (its water would stand back over the edge)
                    double ya = a.height[i] + CaveContacts.OVER, yb = b.height[j] + CaveContacts.OVER, fall = there ? ya - yb : yb - ya;
                    if (fall < 0 || fall > 24) continue;
                    double x = d == 0 ? (r % n + 1) * blocks : a.x(ca), z = d == 0 ? a.z(ca) : (r / n + 1) * blocks;
                    boolean open = true;
                    for (int s = -Gate.REACH; s <= Gate.REACH && open; s += 6) {
                        double px = x + (d == 0 ? s : 0), pz = z + (d == 0 ? 0 : s), y = ya + (yb - ya) * (s + Gate.REACH) / (2.0 * Gate.REACH);
                        open = cover(px, pz) - ROOF - 4 > y && dissolves(px, y, pz) >= SOLUBLE;
                    }
                    if (!open) continue;
                    out.add(new Stream(new Gate(there ? r : o, there ? o : r, d == 0, x, (ya + yb) / 2, z, true, false), there ? i : j, there ? j : i));
                    last = t;
                }
        }
        return out;
    }

    /** All caves of a region: what water made, and the clefts in hard rock. */
    public CaveNet solve(int region) {
        return CaveClefts.with(this, region, passages(region));
    }

    /** The passages of a region: those of its water, if that has a way out, and those that water made on its way down to it. */
    CaveNet passages(int region) {
        return new CaveSolver(this, region).solve();
    }

    static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    /** A number 0..1 from a mixed one. */
    static double unit(long h) {
        return (mix(h) >>> 11) * 0x1.0p-53;
    }
}
