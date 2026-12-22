package com.github.xandergos.terraindiffusionmc.trees.core;

import java.util.Arrays;

/**
 * Grows one tree, cell by cell, from a sapling to the height asked for.
 *
 * <p>The tree is a set of rooted nodes on the block grid. Each {@link #advance step} makes the tree a little taller:
 * <ol>
 *   <li>the crown's outline is set by allometry (height, crown base and crown radius, each side of the crown by the
 *   room it has there);</li>
 *   <li>the leader and the branches grow into the light: space colonisation (Runions, Lane and Prusinkiewicz 2007)
 *   towards points of the crown that are free, lit and inside the living shell of the crown, with the old direction
 *   and gravity pulling along (tropisms); trees with a leader set tiers of side branches instead;</li>
 *   <li>branches left without leaves by the shade of the tree itself or its neighbours are shed;</li>
 *   <li>the wood thickens by the pipe model (Shinozaki et al. 1964; exponent after da Vinci and Eloy 2011), fitted
 *   to the trunk diameter that allometry gives for the height (Jucker et al. 2017).</li>
 * </ol>
 * A living tree in a world is read back into nodes, advanced by one step and written again, so it goes round
 * obstacles, bends to the light and grows again after pruning, with the same rules as the forests made with the land.
 *
 * <p>Coordinates are relative to the foot: (0, 0, 0) is the first cell above the ground. All arithmetic is exact or
 * strict, so the same seed gives the same tree on every machine. Reusable, not thread safe.
 */
public final class TreeGrowth {
    /** The surroundings of a tree. */
    public interface Site {
        /** Whether the tree may fill a cell (air, plants, leaves). */
        boolean free(int x, int y, int z);

        /** Light (0..1) that reaches a cell past everything but this tree. */
        float light(int x, int y, int z);

        /** Height of the lowest free cell of a column, relative to the foot. */
        int ground(int x, int z);
    }

    /** Open flat ground. */
    public static final Site OPEN = new Site() {
        @Override
        public boolean free(int x, int y, int z) {
            return y >= 0;
        }

        @Override
        public float light(int x, int y, int z) {
            return 1f;
        }

        @Override
        public int ground(int x, int z) {
            return 0;
        }
    };

    public static final int RX = 20, Y0 = -8, Y1 = 76;
    private static final int W = 2 * RX + 1, HT = Y1 - Y0 + 1;
    private static final int MAX = 6000;
    /** Sectors of the compass in which the crown's room is measured. */
    public static final int SECTORS = 8;

    private final short[] grid = new short[W * W * HT];
    private final byte[] leaf = new byte[W * W * HT];
    private final int[] leafCells = new int[24000];
    private int leafCount;

    // nodes
    private int n;
    private final byte[] nx = new byte[MAX], ny = new byte[MAX], nz = new byte[MAX];
    private final float[] fx = new float[MAX], fy = new float[MAX], fz = new float[MAX];
    private final short[] parent = new short[MAX];
    private final byte[] role = new byte[MAX];
    private final float[] pipe = new float[MAX], rad = new float[MAX];
    /** Thickness the wood had before this step (living trees read back from a world); wood never gets thinner. */
    private final float[] had = new float[MAX];
    private final byte[] kids = new byte[MAX];
    private final boolean[] dead = new boolean[MAX];
    private final short[] tips = new short[MAX];
    private static final byte TRUNK = 0, LIMB = 1, ROOT = 2;

    // light points
    private static final int MAXA = 1500;
    private final float[] ax = new float[MAXA], ay = new float[MAXA], az = new float[MAXA], ad = new float[MAXA];
    private final short[] an = new short[MAXA];
    private final float[] px = new float[MAX], py = new float[MAX], pz = new float[MAX];
    private final short[] pulled = new short[MAX];
    private final int[] mark = new int[MAX], akey = new int[MAXA];
    private final short[] cand = new short[MAX];
    private int turn, life;
    /** Light points a branch has reached, by lattice place (stamped with the tree). */
    private final int[] served = new int[1 << 18];

    private TreeForm form;
    private long seed;
    private Site site;
    private float height, base, trunkRadius;
    private final float[] reach = new float[SECTORS];
    private float leanX, leanZ, sizeR, minLight;
    private int stems;
    private boolean straight;
    private int limit;

    // ------------------------------------------------------------------ result

    public int woodCount, leavesCount;
    public final byte[] wx = new byte[MAX * 2], wy = new byte[MAX * 2], wz = new byte[MAX * 2];
    /** Wood per cell ({@link Wood}, species bits 0). */
    public final int[] w = new int[MAX * 2];
    public final byte[] lx = new byte[24000], ly = new byte[24000], lz = new byte[24000];
    /** Per leaf: steps to the nearest wood (1..6) and 8 for the second kind of leaves. */
    public final byte[] l = new byte[24000];
    /** Crowns of big leaves (palms, dragon trees): cell and size 0..3. */
    public int crownCount;
    public final byte[] kx = new byte[64], ky = new byte[64], kz = new byte[64], ks = new byte[64];

    // ------------------------------------------------------------------ hashing

    static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private float rnd(int a, int b, int c) {
        return (mix(seed ^ mix(a * 0x9E3779B97F4A7C15L + b * 0xC2B2AE3D27D4EB4FL + c * 0x165667B19E3779F9L)) >>> 40) / (float) (1L << 24);
    }

    /** Smooth noise -1..1 along one axis. */
    private float wave(float t, int salt) {
        int i = (int) Math.floor(t);
        float f = t - i, s = f * f * (3 - 2 * f);
        float a = rnd(i, salt, 77), b = rnd(i + 1, salt, 77);
        return 2f * (a + (b - a) * s) - 1f;
    }

    private static int cell(int x, int y, int z) {
        return ((y - Y0) * W + z + RX) * W + x + RX;
    }

    private static boolean inside(int x, int y, int z) {
        return x >= -RX && x <= RX && z >= -RX && z <= RX && y >= Y0 && y <= Y1;
    }

    // ------------------------------------------------------------------ growing

    /**
     * Prepares a new tree. {@code room} is the closeness of neighbours in each sector (0 open, 1 closed forest), or
     * null for a tree in the open; (leanX, leanZ) an extra lean (blocks per block of height) from wind or a slope.
     */
    public void begin(TreeForm form, long seed, Site site, float[] room, float leanX, float leanZ) {
        for (int i = 0; i < n; i++) grid[cell(nx[i], ny[i], nz[i])] = 0;
        for (int i = 0; i < leafCount; i++) leaf[leafCells[i]] = 0;
        n = 0;
        leafCount = 0;
        life++;
        top = -1;
        this.form = form;
        this.seed = mix(seed);
        this.site = site;
        double a = 2 * Math.PI * rnd(1, 0, 0);
        float ln = form.lean * 0.1f * rnd(2, 0, 0);
        this.leanX = leanX + ln * (float) StrictMath.cos(a);
        this.leanZ = leanZ + ln * (float) StrictMath.sin(a);
        crowd = 0;
        for (int i = 0; i < SECTORS; i++) {
            this.room[i] = room == null ? 0f : room[i];
            crowd += this.room[i] / SECTORS;
        }
        sizeR = 0.88f + 0.24f * rnd(3, 0, 0);
        minLight = 0.35f;
        stems = form.stemsLo + (int) (rnd(4, 0, 0) * (form.stemsHi - form.stemsLo + 1) * 0.9999f);
        limit = 99;
        height = 0;
    }

    private final float[] room = new float[SECTORS];
    private float crowd;

    /** Grows the tree to the height {@code h} in steps. */
    public void growTo(float h) {
        straight = trunkRadius(h) > Wood.MAX_LEANING;
        float step = Math.max(1.5f, h / 7f);
        for (float g = Math.min(h, 2f); ; g = Math.min(h, g + step)) {
            advance(g);
            if (g >= h) break;
        }
    }

    /** One step of growth: the crown reaches the height {@code h}. */
    public void advance(float h) {
        height = h;
        float full = Math.max(1f, form.heightMid());
        // young crowns reach further down and are narrower
        float age = Math.min(1f, h / (0.7f * full));
        base = h * lerp(form.baseOpen, form.baseForest, crowd) * (0.35f + 0.65f * age);
        for (int i = 0; i < SECTORS; i++) {
            reach[i] = Math.max(0.6f, h * lerp(form.radiusOpen, form.radiusForest, room[i]) * sizeR);
        }
        trunkRadius = trunkRadius(h);
        switch (form.arch) {
            case LEADER -> {
                trunk(h - 1f);
                tiers();
            }
            case PALM -> {
                // nothing to find: a palm has no branches, its stem is worked out in one go
            }
            case MULTI -> {
                multi();
                colonise();
            }
            default -> {
                trunk(base + form.leader * (h - base));
                colonise();
            }
        }
    }

    /** Trunk radius from the height: D ~ H^1.35 along the life of a tree (Jucker et al. 2017), a little more in the open. */
    private float trunkRadius(float h) {
        float rel = h / Math.max(1f, form.heightMid());
        return Math.max(1f, form.trunk * rel * (float) Math.sqrt(Math.sqrt(rel)) * (float) Math.sqrt(Math.sqrt(Math.sqrt(rel)))
                * (1.12f - 0.24f * crowd) * sizeR);
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private int add(float x, float y, float z, int p, byte r) {
        int cx = Math.round(x), cy = Math.round(y), cz = Math.round(z);
        if (n >= MAX || !inside(cx, cy, cz)) return -1;
        int c = cell(cx, cy, cz);
        if (grid[c] != 0 || !site.free(cx, cy, cz)) return -1;
        if (p >= 0 && Dirs.of(nx[p] - cx, ny[p] - cy, nz[p] - cz) < 0) return -1;
        int i = n++;
        nx[i] = (byte) cx;
        ny[i] = (byte) cy;
        nz[i] = (byte) cz;
        fx[i] = x;
        fy[i] = y;
        fz[i] = z;
        parent[i] = (short) p;
        role[i] = r;
        kids[i] = 0;
        dead[i] = false;
        had[i] = 0;
        if (p >= 0) kids[p]++;
        grid[c] = (short) (i + 1);
        return i;
    }

    // ------------------------------------------------------------------ a tree that stands already

    /**
     * Takes in a cell of a standing tree, after {@link #begin}, parents first. Returns its number, for its children;
     * -1 if it lies too far out.
     */
    public int restore(int x, int y, int z, int parentNode, boolean root, float radius) {
        if (n >= MAX || !inside(x, y, z) || grid[cell(x, y, z)] != 0) return -1;
        int i = n++;
        nx[i] = (byte) x;
        ny[i] = (byte) y;
        nz[i] = (byte) z;
        fx[i] = x;
        fy[i] = y;
        fz[i] = z;
        parent[i] = (short) parentNode;
        role[i] = root ? ROOT : LIMB;
        kids[i] = 0;
        dead[i] = false;
        had[i] = rad[i] = radius;
        if (parentNode >= 0) kids[parentNode]++;
        grid[cell(x, y, z)] = (short) (i + 1);
        return i;
    }

    /**
     * One step of growth of a tree whose cells have been restored: up to the height {@code h}, no branch longer by
     * more than {@code cells}; {@code full} is the height it will reach one day.
     */
    public void step(float h, int cells, float full) {
        straight = trunkRadius(Math.max(h, full)) > Wood.MAX_LEANING;
        // the stem: from each foot up along the thickest child
        for (int f = 0; f < n; f++) {
            if (parent[f] >= 0 || role[f] == ROOT) continue;
            int t = f;
            while (t >= 0) {
                role[t] = TRUNK;
                int next = -1;
                for (int j = 0; j < n; j++) {
                    if (parent[j] != t || role[j] == ROOT || ny[j] != ny[t] + 1) continue;
                    if (next < 0 || had[j] > had[next]) next = j;
                }
                if (next < 0 || ny[next] > h * 0.96f) break;
                t = next;
                if (form.arch != TreeForm.Arch.LEADER && ny[t] > h * lerp(form.baseOpen, form.baseForest, crowd) + form.leader * h) break;
            }
        }
        limit = cells;
        advance(h);
        finish();
    }

    boolean isRoot(int i) {
        return role[i] == ROOT;
    }

    /** Whether the cell holds a node of the tree as it stands now. */
    public boolean has(int x, int y, int z) {
        return inside(x, y, z) && grid[cell(x, y, z)] != 0;
    }

    // ------------------------------------------------------------------ the trunk

    private float stemX(float y) {
        if (straight) return 0;
        float k = form.crooked * (0.4f + 0.16f * y) * Math.min(1f, y / 3f);
        return leanX * y + k * wave(y / 5.5f + 0.37f, 11);
    }

    private float stemZ(float y) {
        if (straight) return 0;
        float k = form.crooked * (0.4f + 0.16f * y) * Math.min(1f, y / 3f);
        return leanZ * y + k * wave(y / 5.5f + 0.37f, 12);
    }

    private int top = -1;

    private void trunk(float to) {
        if (n == 0) {
            top = add(0, 0, 0, -1, TRUNK);
            if (top < 0) return;
        }
        int t = 0;
        // the highest trunk node
        for (int i = 0; i < n; i++) if (role[i] == TRUNK && ny[i] >= ny[t]) t = i;
        top = t;
        int left = limit;
        while (ny[top] + 1 <= to && left-- > 0) {
            int y = ny[top] + 1;
            float x = stemX(y), z = stemZ(y);
            x = Math.max(nx[top] - 1, Math.min(nx[top] + 1, x));
            z = Math.max(nz[top] - 1, Math.min(nz[top] + 1, z));
            int i = add(x, y, z, top, TRUNK);
            // round an obstacle: the free cell nearest to the way, else the leader is stopped
            for (int d = 0; i < 0 && d < 9; d++) {
                int ddx = d % 3 - 1, ddz = d / 3 - 1;
                i = add(nx[top] + ddx, y, nz[top] + ddz, top, TRUNK);
            }
            if (i < 0) break;
            top = i;
        }
    }

    /** Several stems from one stool, leaning away from each other. */
    private void multi() {
        if (n == 0) {
            int first = add(0, 0, 0, -1, TRUNK);
            if (first < 0) return;
            double a0 = 2 * Math.PI * rnd(5, 0, 0);
            if (form.heightMid() > 3.5f) {
                for (int s = 1; s < stems; s++) {
                    double a = a0 + s * 2.399963;
                    float r = 0.7f + 0.35f * (float) Math.sqrt(s) * Math.min(1.6f, form.splay * 2f);
                    int x = Math.round(r * (float) StrictMath.cos(a)), z = Math.round(r * (float) StrictMath.sin(a));
                    int y = site.ground(x, z);
                    if (Math.abs(y) <= 1) add(x, y, z, -1, TRUNK);
                }
            }
        }
        float to = Math.max(0, base + form.leader * (height - base));
        int roots = 0;
        for (int i = 0; i < n; i++) {
            if (parent[i] >= 0 || role[i] != TRUNK) continue;
            int s = roots++;
            int t = i;
            boolean moved = true;
            while (moved) {
                moved = false;
                for (int j = 0; j < n; j++) {
                    if (parent[j] == t && role[j] == TRUNK) {
                        t = j;
                        moved = true;
                        break;
                    }
                }
            }
            double a = s == 0 ? 2 * Math.PI * rnd(6, 0, 0) : StrictMath.atan2(nz[i], nx[i]);
            float out = form.splay * (s == 0 ? 0.35f : 1f) * (0.7f + 0.6f * rnd(7, s, 0));
            float cx = (float) StrictMath.cos(a) * out, cz = (float) StrictMath.sin(a) * out;
            int left = limit;
            while (ny[t] + 1 <= to && left-- > 0) {
                float y = ny[t] + 1;
                float k = form.crooked * 0.8f;
                float x = fx[t] + cx + k * wave(y / 3f, 20 + s), z = fz[t] + cz + k * wave(y / 3f, 60 + s);
                int q = add(Math.max(nx[t] - 1, Math.min(nx[t] + 1, x)), y, Math.max(nz[t] - 1, Math.min(nz[t] + 1, z)), t, TRUNK);
                if (q < 0) q = add(nx[t], y, nz[t], t, TRUNK);
                if (q < 0) break;
                t = q;
            }
        }
    }

    // ------------------------------------------------------------------ the crown's outline

    private float centreX, centreZ;

    /** Per column of the grid (stamped with the step it was worked out in): distance from the axis over the crown's radius. */
    private final float[] colRho = new float[W * W], colTop = new float[W * W];
    private final int[] colStamp = new int[W * W];
    private int stamp;
    /** The outline at every quarter block of height. */
    private final float[] slice = new float[(Y1 + 2) * 4];

    private void centre() {
        float y = form.arch == TreeForm.Arch.MULTI ? 0 : base + 0.5f * (height - base);
        centreX = stemX(y);
        centreZ = stemZ(y);
        stamp++;
        float span = Math.max(1f, height - 0.5f - base);
        for (int i = 0; i < slice.length; i++) slice[i] = form.outline.at((i * 0.25f - base) / span);
    }

    private int column(int x, int z) {
        int c = (z + RX) * W + x + RX;
        if (colStamp[c] != stamp) {
            colStamp[c] = stamp;
            float dx = x - centreX, dz = z - centreZ;
            colRho[c] = (float) Math.sqrt(dx * dx + dz * dz) / Math.max(0.5f, radius(dx, dz));
            float t = -1;
            for (int i = Math.min(slice.length - 1, (int) (height * 4)); i >= 0; i--) {
                if (colRho[c] <= slice[i]) {
                    t = i * 0.25f;
                    break;
                }
            }
            colTop[c] = t;
        }
        return c;
    }

    /** Distance from the crown's axis over the crown's radius there (1 = on the outline). */
    private float rho(float x, float y, float z) {
        int cx = Math.round(x), cz = Math.round(z), i = Math.round(y * 4);
        if (cx < -RX || cx > RX || cz < -RX || cz > RX || i < 0 || i >= slice.length || slice[i] <= 0) return 9f;
        return colRho[column(cx, cz)] / slice[i];
    }

    /** Crown radius in a direction: the room of the sectors, and a ragged edge. */
    private float radius(float dx, float dz) {
        float t = octant(dx, dz);
        int i = (int) t;
        float r = lerp(reach[i % SECTORS], reach[(i + 1) % SECTORS], t - i);
        return r * (1f + form.ragged * wave(t * 0.75f, 31) * Math.min(1f, Math.min(t, 8 - t)));
    }

    /** Angle in eighths of a turn, 0..8, by exact operations. */
    private static float octant(float x, float z) {
        float a = Math.abs(x), b = Math.abs(z);
        if (a + b < 1e-6f) return 0;
        float t = a >= b ? b / a : a / b;
        // the angle of a slope 0..1 in eighths, good to half a degree
        t = t * (1.273f - 0.273f * t);
        if (a < b) t = 2f - t;
        if (x < 0) t = 4f - t;
        if (z < 0) t = 8f - t;
        return t >= 8f ? 0f : t;
    }

    /** Blocks of crown over a point (how deep in the crown it lies). */
    private float depthAt(float x, float y, float z) {
        return Math.max(0f, colTop[column(Math.round(x), Math.round(z))] - y);
    }

    /** Whether leaves can live at a point of the crown. */
    private boolean alive(float x, float y, float z, float slack) {
        float r = rho(x, y, z);
        if (r > 1f + slack * 0.35f) return false;
        float dep = depthAt(x, y, z);
        // light also comes from the side: the shell reaches further down near the outline
        if (dep > (form.depth + slack) * (0.75f + 0.6f * r * r)) return false;
        int cx = Math.round(x), cy = Math.round(y), cz = Math.round(z);
        return site.free(cx, cy, cz) && site.light(cx, cy, cz) >= minLight;
    }

    // ------------------------------------------------------------------ space colonisation

    private void colonise() {
        centre();
        float s = form.spacing;
        float rMax = 0;
        for (float r : reach) rMax = Math.max(rMax, r);
        rMax *= 1f + form.ragged;
        int i0 = (int) Math.floor((centreX - rMax) / s), i1 = (int) Math.ceil((centreX + rMax) / s);
        int k0 = (int) Math.floor((centreZ - rMax) / s), k1 = (int) Math.ceil((centreZ + rMax) / s);
        int j0 = (int) Math.floor(base / s), j1 = (int) Math.ceil(height / s);
        float kill = s * 0.62f, kill2 = kill * kill;
        int m = 0;
        for (int j = j0; j <= j1; j++) {
            for (int k = k0; k <= k1; k++) {
                for (int i = i0; i <= i1 && m < MAXA; i++) {
                    int key = ((j & 63) << 12 | (k + 32 & 63) << 6 | i + 32 & 63);
                    if (served[key] == life) continue;
                    float x = (i + 0.9f * rnd(i, j, k * 4 + 101)) * s, y = (j + 0.9f * rnd(i, j, k * 4 + 102)) * s,
                            z = (k + 0.9f * rnd(i, j, k * 4 + 103)) * s;
                    if (y < base || y > height - 0.8f || !alive(x, y, z, 0)) continue;
                    ax[m] = x;
                    ay[m] = y;
                    az[m] = z;
                    ad[m] = Float.MAX_VALUE;
                    an[m] = -1;
                    akey[m] = key;
                    m++;
                }
            }
        }
        int seen = 0;
        float lowest = Math.max(0, base - 1.5f);
        for (int iter = 0; iter < Math.min(limit, 30); iter++) {
            // each light point looks for the nearest node among the new ones
            int cn = 0;
            for (int i = seen; i < n; i++) {
                if (role[i] == ROOT || (role[i] == TRUNK && fy[i] < lowest && kids[i] > 0) || kids[i] >= 4) continue;
                cand[cn++] = (short) i;
            }
            for (int a = 0; a < m; a++) {
                if (an[a] == -2) continue;
                float best = ad[a];
                for (int e = 0; e < cn; e++) {
                    int i = cand[e];
                    float dx = ax[a] - fx[i], dy = ay[a] - fy[i], dz = az[a] - fz[i];
                    float d = dx * dx + dy * dy + dz * dz;
                    if (d <= kill2) {
                        an[a] = -2;
                        served[akey[a]] = life;
                        break;
                    }
                    // growth goes up and out: points under a node are reached from lower ones
                    if (dy < 0 && form.up >= 0) d += 3f * dy * dy;
                    if (d < best) {
                        best = d;
                        an[a] = (short) i;
                    }
                }
                ad[a] = best;
            }
            seen = n;
            int np = 0;
            turn++;
            for (int a = 0; a < m; a++) {
                int i = an[a];
                if (i < 0) continue;
                float dx = ax[a] - fx[i], dy = ay[a] - fy[i], dz = az[a] - fz[i];
                float d = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (mark[i] != turn) {
                    mark[i] = turn;
                    pulled[np++] = (short) i;
                    px[i] = py[i] = pz[i] = 0;
                }
                px[i] += dx / d;
                py[i] += dy / d;
                pz[i] += dz / d;
            }
            if (np == 0) break;
            for (int q = 0; q < np; q++) {
                int i = pulled[q];
                if (!shoot(i)) {
                    // this node cannot serve its points (a wall, or its own wood in the way): they are given up
                    for (int a = 0; a < m; a++) if (an[a] == i) an[a] = -2;
                }
            }
        }
    }

    /** Lets node i grow one cell towards its pull. */
    private boolean shoot(int i) {
        float l = (float) Math.sqrt(px[i] * px[i] + py[i] * py[i] + pz[i] * pz[i]);
        if (l < 1e-4f) return false;
        float dx = px[i] / l, dy = py[i] / l, dz = pz[i] / l;
        int p = parent[i];
        if (p >= 0) {
            // the old direction, over the last three pieces
            int g = p;
            for (int k = 0; k < 2 && parent[g] >= 0; k++) g = parent[g];
            float ox = fx[i] - fx[g], oy = fy[i] - fy[g], oz = fz[i] - fz[g];
            float ol = (float) Math.sqrt(ox * ox + oy * oy + oz * oz);
            float in = role[i] == TRUNK && kids[i] > 0 ? 0f : form.inertia;
            dx = dx * (1 - in) + in * ox / ol;
            dy = dy * (1 - in) + in * oy / ol;
            dz = dz * (1 - in) + in * oz / ol;
        }
        dy += form.up * 0.5f;
        float c = form.crooked;
        int here = nx[i] + 64 * nz[i];   // by place, so that a tree looked at again makes the same shoots
        dx += c * (rnd(here, ny[i], 201) - 0.5f) * 1.6f;
        dy += c * (rnd(here, ny[i], 202) - 0.5f);
        dz += c * (rnd(here, ny[i], 203) - 0.5f) * 1.6f;
        float m = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
        if (m < 1e-4f) return false;
        dx /= m;
        dy /= m;
        dz /= m;
        if (add(fx[i] + dx, fy[i] + dy, fz[i] + dz, i, LIMB) >= 0) return true;
        // the way is taken: straight towards the light instead
        m = Math.max(Math.abs(px[i]), Math.max(Math.abs(py[i]), Math.abs(pz[i])));
        return add(fx[i] + px[i] / m, fy[i] + py[i] / m, fz[i] + pz[i] / m, i, LIMB) >= 0;
    }

    // ------------------------------------------------------------------ tiers of a leader

    private void tiers() {
        centre();
        float gap = form.tier;
        int count = (int) (height / gap) + 1;
        for (int k = 0; k < count; k++) {
            float at = (k + 0.6f + 0.35f * rnd(k, 0, 301)) * gap;
            int y = Math.round(at);
            if (y < base || y > height - 1.6f) continue;
            int t = trunkAt(y);
            if (t < 0) continue;
            int per = form.perTier + (rnd(k, 1, 302) < 0.35f ? 1 : 0) - (rnd(k, 2, 303) < 0.25f ? 1 : 0);
            double turn = k * 2.399963 + 0.7 * rnd(k, 3, 304);
            float h = (y - base) / Math.max(1f, height - base);
            for (int b = 0; b < per; b++) {
                double a = turn + 2 * Math.PI * (b + 0.35 * (rnd(k, b, 305) - 0.5)) / per;
                float cx = (float) StrictMath.cos(a), cz = (float) StrictMath.sin(a);
                float len = radius(cx, cz) * form.outline.at(h) * (0.85f + 0.3f * rnd(k, b, 306));
                side(t, k * 16 + b, cx, cz, len, h);
            }
        }
    }

    private int trunkAt(int y) {
        for (int i = 0; i < n; i++) if (role[i] == TRUNK && ny[i] == y) return i;
        return -1;
    }

    /** One side branch of a tier: an arching line with twigs to both sides, as far as there is light and room. */
    private void side(int t, int id, float cx, float cz, float len, float h) {
        double ang = Math.toRadians(lerp(form.tierAt0, form.tierAt1, h) + 12 * (rnd(id, 0, 311) - 0.5));
        float rise = (float) StrictMath.tan(ang);
        int from = t;
        float x0 = nx[t], y0 = ny[t], z0 = nz[t];
        int steps = Math.round(len);
        int left = limit;
        for (int s = 1; s <= steps; s++) {
            float y = y0 + rise * s - form.droop * 0.1f * s * s / Math.max(1f, len) * 2f;
            float x = x0 + cx * s, z = z0 + cz * s;
            int c = Math.round(y);
            c = Math.max(ny[from] - 1, Math.min(ny[from] + 1, c));
            int gx = Math.max(nx[from] - 1, Math.min(nx[from] + 1, Math.round(x))), gz = Math.max(nz[from] - 1, Math.min(nz[from] + 1, Math.round(z)));
            if (!inside(gx, c, gz)) return;
            int there = grid[cell(gx, c, gz)];
            if (there != 0) {
                if (there - 1 == from) continue;
                if (parent[there - 1] != from) return;
                from = there - 1;
            } else {
                if (left-- <= 0 || site.light(gx, c, gz) < minLight) return;
                int q = add(gx, c, gz, from, LIMB);
                if (q < 0) return;
                fx[q] = x;
                fz[q] = z;
                from = q;
            }
            // twigs in the plane of the branch, shorter towards the tip
            if (len >= 3f && s >= 2 && s < steps) {
                int sign = (s & 1) == 0 ? 1 : -1;
                float tl = 0.45f * (len - s) + 0.4f;
                twig(from, cx * 0.55f - cz * sign * 0.85f, cz * 0.55f + cx * sign * 0.85f, tl);
                if (len > 5f) twig(from, cx * 0.55f + cz * sign * 0.85f, cz * 0.55f - cx * sign * 0.85f, tl);
            }
        }
    }

    private void twig(int from, float cx, float cz, float len) {
        float x = nx[from], z = nz[from];
        for (int s = 1; s <= Math.round(len); s++) {
            int gx = Math.round(x + cx * s), gz = Math.round(z + cz * s), y = ny[from];
            if (gx == nx[from] && gz == nz[from]) continue;
            if (!inside(gx, y, gz) || Math.abs(gx - nx[from]) > 1 || Math.abs(gz - nz[from]) > 1) return;
            int there = grid[cell(gx, y, gz)];
            if (there != 0) {
                if (parent[there - 1] != from) return;
                from = there - 1;
                continue;
            }
            if (site.light(gx, y, gz) < minLight) return;
            int q = add(gx, y, gz, from, LIMB);
            if (q < 0) return;
            from = q;
        }
    }

    // ------------------------------------------------------------------ leaves, shedding, thickness

    /** Works out leaves, shed branches, thickness and roots, and fills the result arrays. */
    public void finish() {
        finish(true);
    }

    /** {@code leafy} false: a tree without leaves (dead). */
    public void finish(boolean leafy) {
        crownCount = 0;
        if (form.arch == TreeForm.Arch.PALM) {
            palm(leafy);
            return;
        }
        centre();
        for (int i = 0; i < leafCount; i++) leaf[leafCells[i]] = 0;
        leafCount = 0;
        boolean needles = form.arch == TreeForm.Arch.LEADER;
        for (int i = n - 1; i >= 0; i--) tips[i] = 0;
        for (int i = n - 1; i >= 0; i--) {
            if (role[i] == ROOT) continue;
            if (tips[i] == 0) tips[i] = 1;
            if (parent[i] >= 0) tips[parent[i]] += tips[i];
        }
        // which nodes live: thin wood in the lit shell carries leaves; whatever feeds no leaves is shed
        for (int i = 0; i < n; i++) dead[i] = true;
        for (int i = n - 1; i >= 0; i--) {
            if (role[i] == ROOT) continue;
            boolean live;
            if (role[i] == LIMB) {
                live = tips[i] <= (needles ? 5 : 3) && (needles ? site.light(nx[i], ny[i], nz[i]) >= minLight && ny[i] >= base - 1
                        : alive(nx[i], ny[i], nz[i], 1.2f));
            } else {
                live = needles ? ny[i] >= height - 2.5f : ny[i] >= height - 1.6f || height < 3f;
            }
            if (live) {
                if (dead[i]) bear(i, needles);
                for (int q = i; q >= 0 && dead[q]; q = parent[q]) dead[q] = false;
            }
        }
        if (n > 0) dead[0] = false;
        if (leafy && height < 5.5f && !needles && top >= 0 && role[top] == TRUNK) sapling();
        // a crown that got no light at all keeps its leading shoot
        if (leafCount == 0 && top >= 0 && role[top] == TRUNK) {
            for (int q = top; q >= 0 && dead[q]; q = parent[q]) dead[q] = false;
            bear(top, needles);
        }
        if (!leafy) {
            // a dead tree keeps its bigger limbs
            for (int i = 0; i < leafCount; i++) leaf[leafCells[i]] = 0;
            leafCount = 0;
            for (int i = 0; i < n; i++) if (!dead[i] && role[i] == LIMB && tips[i] < 2) dead[i] = true;
        }
        thicken();
        roots();
        if (leafy) twigs();
        write();
    }

    /** A young stem carries its leaves close by, over the upper half. */
    private void sapling() {
        for (int q = top; q >= 0; q = parent[q]) {
            dead[q] = false;
            int x = nx[q], y = ny[q], z = nz[q];
            if (q == top) leaf(x, y + 1, z);
            if (y < 1 || y < height * 0.45f - 0.5f) continue;
            for (int s = 0; s < 4; s++) {
                if (rnd(s, y, 411) < 0.62f) leaf(x + (s == 0 ? 1 : s == 1 ? -1 : 0), y, z + (s == 2 ? 1 : s == 3 ? -1 : 0));
            }
        }
    }

    /** Twigs too thin to show are drawn as leaves, so that every cluster hangs on the wood it grew from. */
    private void twigs() {
        for (int i = 0; i < n; i++) {
            if (dead[i] || role[i] != LIMB) continue;
            if (Math.round(rad[i]) >= form.minWood) {
                // limbs just under the surface of the crown are covered from above
                if (depthAt(nx[i], ny[i], nz[i]) < 2.5f && ny[i] > base) {
                    leaf(nx[i], ny[i] + 1, nz[i]);
                    leaf(nx[i] + 1, ny[i], nz[i]);
                    leaf(nx[i] - 1, ny[i], nz[i]);
                    leaf(nx[i], ny[i], nz[i] + 1);
                    leaf(nx[i], ny[i], nz[i] - 1);
                }
                continue;
            }
            int x = nx[i], y = ny[i], z = nz[i], p = parent[i];
            leaf(x, y, z);
            // cells that touch by an edge or a corner only are joined face to face
            if (x != nx[p] && (y != ny[p] || z != nz[p])) leaf(x = nx[p], y, z);
            if (z != nz[p] && y != ny[p]) leaf(x, y, nz[p]);
        }
    }

    /** Puts leaves round a node. */
    private void bear(int i, boolean needles) {
        float rh = form.leafR, rv = form.leafV;
        if (needles && role[i] == TRUNK) {
            // the leading shoot
            rh = ny[i] >= height - 1.6f ? 0.6f : Math.min(rh, 1.1f);
            rv = 1.1f;
        }
        int a = (int) Math.ceil(rh), b = (int) Math.ceil(rv);
        float up = needles ? 0f : 0.35f * rv;
        float hang = form.flag("weep");
        for (int dy = -b; dy <= b + 1; dy++) {
            for (int dz = -a; dz <= a; dz++) {
                for (int dx = -a; dx <= a; dx++) {
                    float ex = (nx[i] + dx - (needles ? nx[i] : fx[i])) / (rh + 0.25f), ey = (dy - up) / (rv + 0.25f), ez = (nz[i] + dz - (needles ? nz[i] : fz[i])) / (rh + 0.25f);
                    float e = ex * ex + ey * ey + ez * ez;
                    if (e > 1f) continue;
                    int x = nx[i] + dx, y = ny[i] + dy, z = nz[i] + dz;
                    // the edge of a cluster is loose
                    if (e > 0.3f && rnd(x + 64 * y, z, 401) > form.fill + 0.3f * (1 - e)) continue;
                    if (rho(x, y, z) > 1.12f && e > 0.15f) continue;
                    leaf(x, y, z);
                }
            }
        }
        if (hang > 0 && role[i] == LIMB) {
            int len = Math.round(hang * (0.4f + 0.9f * rnd(nx[i], ny[i], 402 + nz[i])));
            for (int d = 1; d <= len; d++) leaf(nx[i], ny[i] - b - d + 1, nz[i]);
        }
    }

    private void leaf(int x, int y, int z) {
        if (!inside(x, y, z) || leafCount >= leafCells.length) return;
        int c = cell(x, y, z);
        if (leaf[c] != 0 || y > height + 0.5f || y < site.ground(x, z) || !site.free(x, y, z) || site.light(x, y, z) < minLight * 0.8f) return;
        leaf[c] = 1;
        leafCells[leafCount++] = c;
    }

    private void thicken() {
        // pipes: one per living tip, one tenth more per cell for the sapwood of the stem itself
        for (int i = 0; i < n; i++) pipe[i] = 0;
        float most = 0;
        for (int i = n - 1; i >= 0; i--) {
            if (dead[i] || role[i] == ROOT) continue;
            if (pipe[i] == 0) pipe[i] = 1;
            pipe[i] += 0.06f;
            if (parent[i] >= 0) pipe[parent[i]] += pipe[i];
            else most = Math.max(most, pipe[i]);
        }
        float tip = Math.min(1.25f, 0.6f * trunkRadius + 0.4f);
        double exp = Math.log(Math.max(1.5, most)) / Math.max(0.35, Math.log(Math.max(1.05, trunkRadius * 0.92f / tip)));
        exp = 1 / Math.max(1.5, Math.min(3.4, exp));
        for (int i = 0; i < n; i++) {
            if (role[i] == ROOT) continue;
            rad[i] = tip * (float) StrictMath.pow(Math.max(1f, pipe[i]), exp);
        }
        // the clear bole tapers slowly to the foot, which carries the trunk diameter that allometry gives
        for (int i = 0; i < n; i++) {
            if (role[i] != TRUNK || dead[i]) continue;
            float f = Math.min(1f, ny[i] / Math.max(1f, base + 0.35f * (height - base)));
            float bole = trunkRadius / (form.arch == TreeForm.Arch.MULTI ? (float) Math.sqrt(stems) * 0.8f : 1f) * (1f - 0.28f * f);
            if (f < 1f) rad[i] = Math.max(rad[i], bole);
            if (ny[i] == 0) rad[i] *= 1.06f;
        }
        for (int i = 0; i < n; i++) if (role[i] != ROOT) rad[i] = Math.max(rad[i], had[i]);
        // where a trunk steps aside it must be thin enough to lean
        for (int i = 0; i < n; i++) {
            int p = parent[i];
            if (p < 0 || role[i] != TRUNK || (nx[p] == nx[i] && nz[p] == nz[i])) continue;
            rad[i] = Math.min(rad[i], Wood.MAX_LEANING);
            rad[p] = Math.min(rad[p], Wood.MAX_LEANING);
        }
        // a trunk that breaks up into limbs tapers into the fork instead of ending in a stump
        for (int i = 0; i < n; i++) {
            if (role[i] != TRUNK || dead[i] || parent[i] < 0 || kids[i] == 0) continue;
            boolean goesOn = false, bears = false;
            for (int j = i + 1; j < n; j++) {
                if (parent[j] != i || dead[j]) continue;
                bears = true;
                goesOn |= role[j] == TRUNK;
            }
            if (goesOn || !bears) continue;
            float most1 = Math.max(had[i], Wood.MAX_BRANCH);
            for (int q = i; q >= 0 && role[q] == TRUNK; q = parent[q], most1 += 6f) {
                if (rad[q] <= most1) break;
                if (parent[q] >= 0) rad[q] = Math.max(had[q], most1);
            }
        }
        for (int i = 0; i < n; i++) {
            // never thicker than what carries it
            if (parent[i] >= 0 && role[i] != ROOT) rad[i] = Math.min(rad[i], rad[parent[i]]);
        }
    }

    /** Roots that run out over the ground from the foot, following it. */
    private void roots() {
        int count = Math.round(form.roots * Math.min(1f, trunkRadius / 6f));
        if (trunkRadius < 4f || n == 0) return;
        double turn = 2 * Math.PI * rnd(8, 0, 0);
        for (int r = 0; r < count; r++) {
            double a = turn + 2 * Math.PI * (r + 0.5 * (rnd(9, r, 0) - 0.5)) / count;
            float cx = (float) StrictMath.cos(a), cz = (float) StrictMath.sin(a);
            float len = form.rootLength * (0.6f + 0.8f * rnd(10, r, 0)) * Math.min(1.6f, trunkRadius / 9f) + trunkRadius / 16f;
            int from = 0;
            float x = 0, z = 0;
            float m = Math.max(Math.abs(cx), Math.abs(cz));
            float start = Math.min(7f, trunkRadius * 0.55f);
            for (int s = 1; s <= Math.round(len); s++) {
                x += cx / m;
                z += cz / m;
                int gx = Math.round(x + 0.7f * form.crooked * wave(s * 0.7f, 500 + r) * s * 0.6f), gz = Math.round(z + 0.7f * form.crooked * wave(s * 0.7f, 540 + r) * s * 0.6f);
                gx = Math.max(nx[from] - 1, Math.min(nx[from] + 1, gx));
                gz = Math.max(nz[from] - 1, Math.min(nz[from] + 1, gz));
                int y = site.ground(gx, gz);
                if (Math.abs(y - ny[from]) > 1) break;
                int q = add(gx, y, gz, from, ROOT);
                if (q < 0) {
                    int c = inside(gx, y, gz) ? grid[cell(gx, y, gz)] : 0;
                    if (c == 0 || role[c - 1] != ROOT) break;
                    from = c - 1;
                    dead[from] = false;
                    rad[from] = Math.max(had[from], Math.max(1.6f, start * (1f - 0.85f * s / (len + 0.5f))));
                    continue;
                }
                dead[q] = false;
                rad[q] = Math.max(1.6f, start * (1f - 0.85f * s / (len + 0.5f)));
                from = q;
            }
        }
    }

    // ------------------------------------------------------------------ palms

    /**
     * Stems without branches (Corner's model), or forking ones (Hyphaene, Schoute's model). The stem of a palm does not
     * thicken once it has grown; it leans over from the foot and turns upright towards the light, so its line is
     * the same at every age and only its end moves up.
     */
    private void palm(boolean leafy) {
        woodCount = leavesCount = 0;
        blocked = false;
        CrownKind kind = CrownKind.of(form.crown);
        float full = form.heightMid();
        float over = kind == null ? 1f : Math.min(0.35f * full, Math.min(2.4f, kind.length * 0.55f));
        int m = Math.max(1, stems);
        double a0 = 2 * Math.PI * rnd(5, 0, 0);
        for (int s = 0; s < m; s++) {
            float share = s == 0 ? 1f : 0.45f + 0.5f * rnd(s, 1, 601);
            float hs = height * share;
            if (s > 0 && hs < 1f) continue;
            double a = a0 + s * 2.399963;
            float d = s == 0 ? 0 : 0.9f + 0.45f * (float) Math.sqrt(s) * (0.7f + 0.6f * rnd(s, 2, 601));
            float x = d * (float) StrictMath.cos(a), z = d * (float) StrictMath.sin(a);
            int y = s == 0 ? 0 : site.ground(Math.round(x), Math.round(z));
            if (Math.abs(y) > 2) continue;
            float out = s == 0 && m == 1 ? 0 : form.splay * (s == 0 ? 0.25f : 1f);
            // how far the end of the full-grown stem stands off its foot
            float lx = leanX * full + out * full * 0.35f * (float) StrictMath.cos(a), lz = leanZ * full + out * full * 0.35f * (float) StrictMath.sin(a);
            float r = form.trunk * (0.92f + 0.16f * rnd(s, 3, 601)) * (s == 0 ? 1f : 0.85f);
            int size = height < 0.16f * full ? 0 : height < 0.3f * full ? 1 : height < 0.5f * full ? 2 : 3;
            stem(x, y, z, lx, lz, Math.max(2f, full * share - over), hs - over, r, form.flag("fork") > 0 ? (int) form.flag("fork") : 0, s * 8, size, leafy);
        }
    }

    private boolean blocked;

    /** One stem or arm from (x0, y0, z0): {@code h} blocks high now, {@code full} one day, leaning over by (lx, lz) in all. */
    private void stem(float x0, int y0, float z0, float lx, float lz, float full, float h, float r, int forks, int id, int size, boolean leafy) {
        int cells = form.hHi < 2f ? 0 : Math.round(h);
        int part = forks > 0 ? Math.max(2, Math.round(full * (0.42f + 0.12f * rnd(id, 4, 601)))) : 999;
        int px = Math.round(x0), pz = Math.round(z0), top = -1;
        float x = x0, z = z0;
        for (int i = 0; i < Math.min(cells, part); i++) {
            float t = Math.min(1f, (i + 0.5f) / full);
            float bend = t * (2f - t);
            float k = form.crooked * Math.min(1f, i / 3f);
            float nx1 = x0 + lx * bend + k * wave(i / 6f, 610 + id), nz1 = z0 + lz * bend + k * wave(i / 6f, 650 + id);
            x = Math.max(px - 1.49f, Math.min(px + 1.49f, nx1));
            z = Math.max(pz - 1.49f, Math.min(pz + 1.49f, nz1));
            int cx = Math.round(x), cz = Math.round(z), y = y0 + i;
            if (!inside(cx, y + 1, cz) || !site.free(cx, y, cz)) {
                blocked = true;
                break;
            }
            int dir = i == 0 && y0 <= 2 && forks == (int) form.flag("fork") ? Dirs.DOWN : Dirs.of(px - cx, -1, pz - cz);
            float swell = form.flag("bole") > 0 ? 1f + form.flag("bole") * (float) Math.exp(-i / 1.6f) : 1f;
            float belly = 1f + form.flag("belly") * (float) Math.exp(-sq((t - 0.45f) / 0.22f));
            int rad = Math.max(2, Math.min(6, Math.round(r * swell * belly * (1f - 0.18f * t))));
            put(cx, y, cz, Wood.palm(dir, rad, Wood.offStep(x - cx), Wood.offStep(z - cz), 0));
            px = cx;
            pz = cz;
            top = y;
        }
        if (cells > part && top == y0 + part - 1) {
            double a = 2 * Math.PI * rnd(id, 5, 601);
            float rest = full - part;
            for (int k = 0; k < 2; k++, a += Math.PI) {
                float o = rest * (0.55f + 0.2f * rnd(id, 6 + k, 601));
                stem(x, top + 1, z, o * (float) StrictMath.cos(a), o * (float) StrictMath.sin(a), rest, h - part, r * 0.86f, forks - 1, id * 2 + 101 + k, size, leafy);
            }
            return;
        }
        if (leafy && crownCount < kx.length && inside(px, Math.max(y0, top + 1), pz) && site.free(px, Math.max(y0, top + 1), pz)) {
            kx[crownCount] = (byte) px;
            ky[crownCount] = (byte) Math.max(y0, top + 1);
            kz[crownCount] = (byte) pz;
            ks[crownCount++] = (byte) size;
        }
    }

    private static float sq(float f) {
        return f * f;
    }

    private void write() {
        woodCount = 0;
        leavesCount = 0;
        for (int i = 0; i < n; i++) {
            if (dead[i]) continue;
            int x = nx[i], y = ny[i], z = nz[i], c = cell(x, y, z);
            int p = parent[i];
            boolean up = p < 0 || (role[i] == TRUNK && ny[p] == y - 1);
            if (up && rad[i] > Wood.MAX_BRANCH + 0.8f) {
                int r = Wood.coreRadius(rad[i]);
                leaf[c] = 2;
                put(x, y, z, Wood.core(r, 0));
                for (int dz = -2; dz <= 2; dz++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        if ((dx | dz) == 0 || !Wood.inDisc(r, dx, dz) || !inside(x + dx, y, z + dz)) continue;
                        if (!site.free(x + dx, y, z + dz)) continue;
                        int cc = cell(x + dx, y, z + dz);
                        if (grid[cc] != 0 && role[grid[cc] - 1] == TRUNK && !dead[grid[cc] - 1]) continue;
                        if (leaf[cc] == 2) continue;
                        leaf[cc] = 2;
                        put(x + dx, y, z + dz, Wood.shell(-dx, -dz, 0));
                    }
                }
            }
        }
        for (int i = 0; i < n; i++) {
            if (dead[i]) continue;
            int x = nx[i], y = ny[i], z = nz[i], c = cell(x, y, z);
            if (leaf[c] == 2) continue;   // inside the trunk
            int r = Math.max(1, Math.min(Wood.MAX_BRANCH, Math.round(rad[i])));
            if (r < form.minWood && role[i] == LIMB) continue;
            leaf[c] = 2;
            int p = parent[i];
            int dir = p < 0 ? Dirs.DOWN : Dirs.of(nx[p] - x, ny[p] - y, nz[p] - z);
            put(x, y, z, Wood.branch(dir, r, 0));
        }
        distances();
        for (int i = 0; i < leafCount; i++) {
            int c = leafCells[i];
            int d = leaf[c] - 2;
            if (d < 1 || d > 6) {
                if (leaf[c] == 2) continue;
                leaf[c] = 0;
                continue;
            }
            int x = c % W - RX, z = c / W % W - RX, y = c / (W * W) + Y0;
            boolean second = form.mix > 0 && rnd(x + 50 * y, z, 601) < form.mix;
            lx[leavesCount] = (byte) x;
            ly[leavesCount] = (byte) y;
            lz[leavesCount] = (byte) z;
            l[leavesCount++] = (byte) (second ? d | 8 : d);
        }
        for (int i = 0; i < woodCount; i++) leaf[cell(wx[i], wy[i], wz[i])] = 0;
        // wood marks are cleared above, leaf marks at the next start
    }

    private final int[] queue = new int[24000];

    /** Steps from the wood through the leaves, as the game counts them for leaf decay; stored as 2 + steps. */
    private void distances() {
        int head = 0, tail = 0;
        int[] step = {1, -1, W, -W, W * W, -W * W};
        for (int i = 0; i < woodCount; i++) {
            int c = cell(wx[i], wy[i], wz[i]);
            for (int s : step) {
                int q = c + s;
                if (q >= 0 && q < leaf.length && leaf[q] == 1) {
                    leaf[q] = 3;
                    queue[tail++] = q;
                }
            }
        }
        while (head < tail) {
            int c = queue[head++];
            int d = leaf[c];
            if (d >= 8) continue;
            for (int s : step) {
                int q = c + s;
                if (q >= 0 && q < leaf.length && leaf[q] == 1) {
                    leaf[q] = (byte) (d + 1);
                    queue[tail++] = q;
                }
            }
        }
    }

    private void put(int x, int y, int z, int wood) {
        if (woodCount >= w.length) return;
        wx[woodCount] = (byte) x;
        wy[woodCount] = (byte) y;
        wz[woodCount] = (byte) z;
        w[woodCount++] = wood;
    }

    /** Height of the highest living piece of wood (blocks over the foot). */
    public int topmost() {
        if (form.arch == TreeForm.Arch.PALM) return blocked ? woodCount == 0 ? 0 : wy[woodCount - 1] : (int) height;
        int m = 0;
        for (int i = 0; i < n; i++) if (!dead[i] && role[i] != ROOT) m = Math.max(m, ny[i]);
        return m;
    }

    // figures for tests and reports
    public float trunkRadius() {
        return trunkRadius;
    }

    public float height() {
        return height;
    }

    public int nodes() {
        return n;
    }
}
