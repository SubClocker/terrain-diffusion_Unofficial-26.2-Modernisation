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

        /** Whether roots may show in a column: not where the ground is paved. */
        default boolean soil(int x, int z) {
            return true;
        }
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
    /** Crown base on each side, and the lowest of them. */
    private final float[] lows = new float[SECTORS];
    private float low;
    /** How much of its roots a tree shows for the ground it stands on (0 deep soil, 1 rock or a washed-out bank). */
    public float bared;
    /** How long a dead tree has stood: 0 just died, with all its twigs, to 1, a bare stub of a stem. */
    public float decay;
    /** The stem stands straight: a crooked one falls long before a straight one does, so standing dead trees are straight. */
    public boolean upright;
    /** Height at which a dead tree is broken off. */
    public float broken;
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
    public final byte[] kx = new byte[160], ky = new byte[160], kz = new byte[160], ks = new byte[160];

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

    /** Whether a place has leaves of this tree, once it is finished. */
    public boolean leafy(int x, int y, int z) {
        return inside(x, y, z) && leaf[cell(x, y, z)] > 2;
    }

    private static boolean inside(int x, int y, int z) {
        return x >= -RX && x <= RX && z >= -RX && z <= RX && y >= Y0 && y <= Y1;
    }

    // ------------------------------------------------------------------ growing

    /** Forgets the ground that the last tree grew on, and with it the world: threads keep their TreeGrowth for as long as they live. */
    public void letGo() {
        site = OPEN;
    }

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
        bared = decay = stand = 0;
        girth = 1f;
        upright = false;
        broken = 999;
    }

    /** How closed the forest round the tree is, 0..1: 0 a tree standing free, 1 closed canopy on all sides. Set after {@link #begin}. */
    public float stand;

    /** Trunk radius in shares of the usual one for the height: old trees that are cut back every few years are stout and low. */
    public float girth = 1f;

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
        // young crowns reach further down
        float age = Math.min(1f, h / (0.7f * full));
        // a young tree in the open keeps its branches down to the ground; so does the open side of a tree at an edge
        float open = form.baseOpen * age * age, closed = form.baseForest * (0.35f + 0.65f * age);
        base = h * lerp(open, closed, crowd);
        low = 99;
        for (int i = 0; i < SECTORS; i++) {
            lows[i] = h * lerp(open, closed, room[i]);
            low = Math.min(low, lows[i]);
        }
        // (a green column narrower than its stem's block would be a bare pole: the leaves stand one block out)
        float least = form.flag("sleeve") >= 1 ? Math.max(0.6f, Math.min(1.1f, 0.25f * h)) : 0.6f;
        for (int i = 0; i < SECTORS; i++) {
            reach[i] = Math.max(least, form.crown(h, lerp(form.radiusOpen, form.radiusForest, room[i])) * sizeR);
        }
        float wind = form.flag("wind"), lean = (float) Math.sqrt(leanX * leanX + leanZ * leanZ);
        if (wind > 0 && lean > 1e-4f) {
            // flagged by the wind: the shoots on its side are killed, the crown streams away behind the stem
            for (int i = 0; i < SECTORS; i++) {
                float c = (OCT[i] * leanX + OCT[i + 6 & 7] * leanZ) / lean;
                reach[i] *= c > 0 ? 1f + 0.7f * wind * c : 1f + 0.8f * wind * c;
            }
        }
        trunkRadius = trunkRadius(h);
        if (form.arch == TreeForm.Arch.SPREADING || form.arch == TreeForm.Arch.MULTI) shed();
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
                if (form.flag("cloud") == 0) colonise();
                else sprigs();
            }
            case FORKED -> forked();
            case CACTUS -> cactus();
            default -> {
                float to = Math.min(h - 1f, base + form.leader * (h - base));
                trunk(to);
                // where limbs may go off to one side at the most, as over a way, the trunk goes on up until there is room for them
                while (to < h - 1f && top >= 0 && ny[top] + 1 > to && hemmed(nx[top], ny[top] + 1, nz[top])) trunk(to = Math.min(h - 1f, to + 1f));
                if (form.leader < 0.45f && h > 5.5f && top > 0 && kids[top] == 0 && ny[top] + 1 > to) crotch();
                colonise();
            }
        }
    }

    /** Whether fewer than three of the eight cells round (x, y, z) may be filled: less than beside a straight wall. */
    private boolean hemmed(int x, int y, int z) {
        int free = 0;
        for (int d = 0; d < 9; d++) if (d != 4 && site.free(x + d % 3 - 1, y, z + d / 3 - 1)) free++;
        return free < 3;
    }

    /**
     * Trunk radius from the height: D ~ H^1.35 along the life of a tree (Jucker et al. 2017). A tree in closed forest puts
     * its growth into height and carries a small crown, so its trunk stays much thinner than that of one standing free.
     */
    private float trunkRadius(float h) {
        float rel = h / Math.max(1f, form.heightMid());
        return Math.max(1f, form.trunk * rel * (float) Math.sqrt(Math.sqrt(rel)) * (float) Math.sqrt(Math.sqrt(Math.sqrt(rel)))
                * thickness(Math.max(stand, crowd)) * sizeR * girth);
    }

    /** {@link #girth} of an old tree that is kept at this height: its trunk went on growing while the crown was cut back. */
    public static float stout(TreeForm f, float height) {
        float rel = height / Math.max(1f, f.heightMid());
        float natural = rel * (float) Math.sqrt(Math.sqrt(rel)) * (float) Math.sqrt(Math.sqrt(Math.sqrt(rel)));
        return Math.max(1f, Math.min(3.4f, 1.05f / Math.max(0.05f, natural)));
    }

    /** How thick a trunk is for its height: 1.12 standing free, two thirds of that in closed forest (1). */
    static float thickness(float stand) {
        return 1.12f - 0.37f * stand;
    }

    private static final float[] OCT = {1f, 0.70711f, 0f, -0.70711f, -1f, -0.70711f, 0f, 0.70711f};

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
        // nothing may be left of the tree grown before: the same seed always gives the same tree
        wayX[i] = wayZ[i] = 0;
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
        // nothing may be left of the tree grown before: the same seed always gives the same tree
        wayX[i] = wayZ[i] = 0;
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
        lengthen(h, cells, full);
        finish();
    }

    /** The first half of {@link #step}: the wood grows; {@link #finish()} is the other half. */
    public void lengthen(float h, int cells, float full) {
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
                if (form.arch == TreeForm.Arch.CACTUS) continue;
                if (form.arch == TreeForm.Arch.FORKED && ny[t] >= fork()) break;
                if (form.arch != TreeForm.Arch.LEADER && ny[t] > h * lerp(form.baseOpen, form.baseForest, crowd) + form.leader * h) break;
            }
        }
        limit = cells;
        advance(h);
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
        return upright ? 0f : leanX * y + k * wave(y / 5.5f + 0.37f, 11);
    }

    private float stemZ(float y) {
        if (straight) return 0;
        float k = form.crooked * (0.4f + 0.16f * y) * Math.min(1f, y / 3f);
        return upright ? 0f : leanZ * y + k * wave(y / 5.5f + 0.37f, 12);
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
        boolean thick = trunkRadius(form.heightMid()) > Wood.MAX_BRANCH;
        while (ny[top] + 1 <= to) {
            int y = ny[top] + 1;
            float x = stemX(y), z = stemZ(y);
            x = Math.max(nx[top] - 1, Math.min(nx[top] + 1, x));
            z = Math.max(nz[top] - 1, Math.min(nz[top] + 1, z));
            // a thick trunk bends gently: one cell aside in three layers at the most
            if (thick && y < base + 2 && (y < 3 || nx[top] != nx[parent[top]] || nz[top] != nz[parent[top]]
                    || nx[top] != nx[parent[parent[top]]] || nz[top] != nz[parent[parent[top]]])) {
                x = nx[top];
                z = nz[top];
            }
            // a shoot of the last step that already goes up from here becomes the leader
            int own = -1;
            for (int j = top + 1; j < n; j++) {
                if (parent[j] != top || ny[j] != y || role[j] == ROOT) continue;
                if (own < 0 || far(j, x, z) < far(own, x, z)) own = j;
            }
            if (own >= 0 && far(own, Math.round(x), Math.round(z)) == 0) {
                role[own] = TRUNK;
                top = own;
                continue;
            }
            if (left <= 0) break;
            int in = inside(Math.round(x), y, Math.round(z)) ? grid[cell(Math.round(x), y, Math.round(z))] : 0;
            if (in != 0 && role[in - 1] == LIMB && had[in - 1] == 0) {
                // a side shoot in the leader's way gives way
                for (int j = 0; j < n; j++) drop[j] = j == in - 1;
                compact();
                continue;
            }
            left--;
            int i = add(x, y, z, top, TRUNK);
            if (i < 0 && own >= 0) {
                role[i = own] = TRUNK;
            }
            // round an obstacle: the free cell nearest to the way, else the leader is stopped
            for (int d = 0; i < 0 && d < 9; d++) {
                int ddx = d % 3 - 1, ddz = d / 3 - 1;
                i = add(nx[top] + ddx, y, nz[top] + ddz, top, TRUNK);
            }
            if (i < 0) break;
            top = i;
        }
    }

    private float far(int i, float x, float z) {
        return Math.abs(nx[i] - x) + Math.abs(nz[i] - z);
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
        float most1 = Math.max(0, base + form.leader * (height - base)), uneven = form.flag("uneven");
        int roots = 0;
        for (int i = 0; i < n; i++) {
            if (parent[i] >= 0 || role[i] != TRUNK) continue;
            int s = roots++;
            // the stems of one stool are not of one age, and end at different heights
            float to = s == 0 ? most1 : most1 * (1f - uneven * rnd(8, s, 0));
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
                float d = (float) Math.sqrt(x * x + z * z), most = 0.72f * radius(x, z);
                if (d > most && d > 1.2f && y > 1) {
                    x = fx[t];
                    z = fz[t];
                }
                int q = add(Math.max(nx[t] - 1, Math.min(nx[t] + 1, x)), y, Math.max(nz[t] - 1, Math.min(nz[t] + 1, z)), t, TRUNK);
                if (q < 0) q = add(nx[t], y, nz[t], t, TRUNK);
                if (q < 0) break;
                t = q;
            }
        }
    }

    /** The few twigs of small trees with domes ({@link #clouds}) that stand out of the crown, with a leaf at the end; new ones at every step. */
    private void sprigs() {
        for (int i = 0; i < n; i++) drop[i] = role[i] == LIMB;
        compact();
        if (height < 3f) return;
        int stemsNow = n;
        for (int i = 0; i < n; i++) stemEnd[i] = true;
        for (int i = 0; i < n; i++) if (parent[i] >= 0) stemEnd[parent[i]] = false;
        for (int i = 0, s = 0; i < stemsNow; i++) {
            if (!stemEnd[i] || ny[i] < 1) continue;
            s++;
            int many = height > 4.5f ? 2 : 1;
            double a = 2 * Math.PI * rnd(s, 1, 471);
            for (int k = 0; k < many; k++, a += 2.4) {
                int from = i;
                for (int d = (int) (rnd(s, k, 472) * 0.45f * ny[i]); d > 0 && parent[from] >= 0; d--) from = parent[from];
                float dx = (float) StrictMath.cos(a), dz = (float) StrictMath.sin(a), rise = 0.35f + 0.5f * rnd(s, k, 473);
                int steps = Math.round(form.flag("cloud") * height * (1.1f + 0.4f * rnd(s, k, 474)) + 0.6f);
                for (int q = from, d = 0; d < Math.max(2, steps) && q >= 0 && ny[q] + 1 < height; d++) q = add(fx[q] + dx, fy[q] + rise, fz[q] + dz, q, LIMB);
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

    /** How much further down leaves live in the crown of a slim tree that stands free: it is lit from all sides. */
    private float sideLight = 1f;

    private void centre() {
        sideLight = mono() ? 1f + (1f - crowd) * (1f - crowd) : 1f;
        float y = form.arch == TreeForm.Arch.MULTI ? 0 : base + 0.5f * (height - base);
        centreX = stemX(y);
        centreZ = stemZ(y);
        stamp++;
        float span = Math.max(1f, height - 0.5f - low);
        for (int i = 0; i < slice.length; i++) slice[i] = form.outline.at((i * 0.25f - low) / span);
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

    /** Height of the crown's foot in a direction. */
    private float foot(float dx, float dz) {
        float t = octant(dx, dz);
        int i = (int) t;
        return lerp(lows[i % SECTORS], lows[(i + 1) % SECTORS], t - i);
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
        if (r > 1f + slack * 0.35f || y < foot(x - centreX, z - centreZ) - slack) return false;
        float dep = depthAt(x, y, z);
        // light also comes from the side: the shell reaches further down near the outline
        if (dep > (form.depth * sideLight + slack) * (0.75f + 0.6f * r * r)) return false;
        int cx = Math.round(x), cy = Math.round(y), cz = Math.round(z);
        return site.free(cx, cy, cz) && site.light(cx, cy, cz) >= minLight;
    }

    /** Where the leader ends, the tree opens into three to five limbs that share the sky; else one might take all of it and stand aside. */
    private void crotch() {
        int t = top;
        double a0 = 2 * Math.PI * rnd(ny[t], 1, 251);
        int m = form.outline == TreeForm.Outline.UMBRELLA && height > 9 ? 5 : 3;
        boolean thick = trunkRadius > 14f;
        for (int k = 0; k < m; k++) {
            // out of a thick trunk they come one above the other, not all out of its middle
            t = top;
            for (int d = 0; thick && d < k % 3 && parent[t] > 0; d++) t = parent[t];
            double a = a0 + 2 * Math.PI * (k + 0.4 * (rnd(ny[t], k, 252) - 0.5)) / m;
            float dx = (float) StrictMath.cos(a), dz = (float) StrictMath.sin(a);
            if (site.light(Math.round(nx[t] + dx), ny[t] + 1, Math.round(nz[t] + dz)) < minLight) continue;
            int q = add(fx[t] + dx, fy[t] + 1, fz[t] + dz, t, LIMB);
            // through the wood of the trunk and one step on
            for (int d = 0; q >= 0 && d < (thick ? 2 : 1); d++) q = add(fx[q] + dx * 0.8f, fy[q] + (thick && d == 0 ? 0.6f : 1), fz[q] + dz * 0.8f, q, LIMB);
        }
    }

    // ------------------------------------------------------------------ space colonisation

    /** Height at which the limb a node belongs to leaves the stem. */
    private final byte[] joint = new byte[MAX];
    private int jointed;
    /** The piece of stem a limb grew from, and the way (over the ground) it set out from there. */
    private final short[] stemAt = new short[MAX];
    private final float[] wayX = new float[MAX], wayZ = new float[MAX];

    private void joints(int from) {
        for (int i = from; i < n; i++) {
            int p = parent[i];
            boolean first = role[i] == TRUNK || p < 0;
            joint[i] = first ? ny[i] : role[p] == TRUNK ? ny[p] : joint[p];
            wayX[i] = wayZ[i] = 0;
            stemAt[i] = (short) (first ? i : role[p] == TRUNK ? p : stemAt[p]);
            if (first || role[i] != LIMB) continue;
            if (role[p] == LIMB && (wayX[p] != 0 || wayZ[p] != 0)) {
                wayX[i] = wayX[p];
                wayZ[i] = wayZ[p];
                continue;
            }
            float dx = fx[i] - fx[stemAt[i]], dz = fz[i] - fz[stemAt[i]], l = (float) Math.sqrt(dx * dx + dz * dz);
            if (l < 0.6f) continue;
            wayX[i] = dx / l;
            wayZ[i] = dz / l;
        }
        jointed = n;
    }

    /** Whether a point lies on the side of the stem the limb of node i grows to: limbs do not turn round their own stem. */
    private boolean ahead(int i, float x, float z) {
        if (wayX[i] == 0 && wayZ[i] == 0) return true;
        float dx = x - fx[stemAt[i]], dz = z - fz[stemAt[i]];
        float along = dx * wayX[i] + dz * wayZ[i];
        return along > 0 && along * along > 0.06f * (dx * dx + dz * dz);
    }

    /**
     * Whether a limb leaves the stem so far under the crown that the tree has shed it: the clear bole of trees grown in
     * company, whose crowns move up. Thick old limbs hold out longer.
     */
    private boolean cast(int i) {
        return role[i] == LIMB && joint[i] < foot(nx[i], nz[i]) - 1.6f - Math.min(4f, had[i] * 0.5f);
    }

    /** Drops the limbs the tree has shed, so that their place and light are free again. */
    private void shed() {
        joints(0);
        for (int i = 0; i < n; i++) drop[i] = cast(i);
        compact();
    }

    private final boolean[] drop = new boolean[MAX];

    /** Takes the marked nodes, and what grew from them, out of the tree. */
    private void compact() {
        int m = 0;
        for (int i = 0; i < n; i++) {
            if (drop[i] || parent[i] >= 0 && drop[parent[i]]) {
                drop[i] = true;
                grid[cell(nx[i], ny[i], nz[i])] = 0;
                if (parent[i] >= 0 && !drop[parent[i]]) kids[parent[i]]--;
                pulled[i] = -1;
                continue;
            }
            pulled[i] = (short) m++;
        }
        if (m == n) return;
        life++;
        for (int i = 0; i < n; i++) {
            int k = pulled[i];
            if (k < 0 || k == i) continue;
            nx[k] = nx[i];
            ny[k] = ny[i];
            nz[k] = nz[i];
            fx[k] = fx[i];
            fy[k] = fy[i];
            fz[k] = fz[i];
            parent[k] = parent[i];
            role[k] = role[i];
            kids[k] = kids[i];
            had[k] = had[i];
            joint[k] = joint[i];
            grid[cell(nx[k], ny[k], nz[k])] = (short) (k + 1);
        }
        for (int k = 0; k < m; k++) if (parent[k] >= 0) parent[k] = pulled[parent[k]];
        n = m;
        jointed = n;
        top = -1;
        for (int i = 0; i < n; i++) if (role[i] == TRUNK && (top < 0 || ny[i] >= ny[top])) top = i;
    }

    private void colonise() {
        centre();
        joints(0);
        float s = Math.min(form.spacing, Math.max(1.3f, 0.34f * height));
        float rMax = 0;
        for (float r : reach) rMax = Math.max(rMax, r);
        rMax *= 1f + form.ragged;
        int i0 = (int) Math.floor((centreX - rMax) / s), i1 = (int) Math.ceil((centreX + rMax) / s);
        int k0 = (int) Math.floor((centreZ - rMax) / s), k1 = (int) Math.ceil((centreZ + rMax) / s);
        int j0 = (int) Math.floor(low / s), j1 = (int) Math.ceil(height / s);
        float kill = s * 0.62f, kill2 = kill * kill;
        int m = 0;
        for (int j = j0; j <= j1; j++) {
            for (int k = k0; k <= k1; k++) {
                for (int i = i0; i <= i1 && m < MAXA; i++) {
                    int key = ((j & 63) << 12 | (k + 32 & 63) << 6 | i + 32 & 63);
                    if (served[key] == life) continue;
                    float x = (i + 0.9f * rnd(i, j, k * 4 + 101)) * s, y = (j + 0.9f * rnd(i, j, k * 4 + 102)) * s,
                            z = (k + 0.9f * rnd(i, j, k * 4 + 103)) * s;
                    if (y < low || y > height - 0.8f || !alive(x, y, z, 0)) continue;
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
        float lowest = Math.max(0, low - 1.5f);
        for (int iter = 0; iter < Math.min(limit, 30); iter++) {
            joints(jointed);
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
                    if (d < best && ahead(i, ax[a], az[a])) {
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
                if (shoot(i)) continue;
                // no way in the middle of all its points: towards one of them; points without a way are given up
                for (int a = 0; a < m; a++) {
                    if (an[a] != i) continue;
                    float dx = ax[a] - fx[i], dy = ay[a] - fy[i], dz = az[a] - fz[i], l = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
                    if (l > 0.5f && add(fx[i] + dx / l, fy[i] + dy / l, fz[i] + dz / l, i, LIMB) >= 0) break;
                    an[a] = -2;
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
        // limbs rise to the crown; they do not sag on the way
        if (form.up >= 0 && fy[i] < foot(fx[i] - centreX, fz[i] - centreZ) + 1f) dy = Math.max(dy, 0.45f * (float) Math.sqrt(dx * dx + dz * dz));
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
            if (y < low || y > height - 1.6f) continue;
            int t = trunkAt(y);
            if (t < 0) continue;
            int per = form.perTier + (rnd(k, 1, 302) < 0.35f ? 1 : 0) - (rnd(k, 2, 303) < 0.25f ? 1 : 0);
            double turn = k * 2.399963 + 0.7 * rnd(k, 3, 304);
            float h = (y - low) / Math.max(1f, height - low);
            for (int b = 0; b < per; b++) {
                double a = turn + 2 * Math.PI * (b + 0.35 * (rnd(k, b, 305) - 0.5)) / per;
                float cx = (float) StrictMath.cos(a), cz = (float) StrictMath.sin(a);
                if (y < foot(cx, cz)) continue;
                float len = radius(cx, cz) * form.outline.at(h) * (0.85f + 0.3f * rnd(k, b, 306));
                // no branch reaches out of the point into which the needles run at the top
                if (height > 5.5f && height - y < 5f) len = Math.min(len, 0.42f * (height - y));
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
        for (int i = 0; i < n; i++) cut[i] = false;
        if (form.arch == TreeForm.Arch.PALM) {
            palm(leafy);
            return;
        }
        if (form.arch == TreeForm.Arch.FORKED || form.arch == TreeForm.Arch.CACTUS) {
            bare(leafy);
            return;
        }
        centre();
        for (int i = 0; i < leafCount; i++) leaf[leafCells[i]] = 0;
        leafCount = 0;
        boolean needles = form.arch == TreeForm.Arch.LEADER;
        pointed = needles && height > 5.5f && top >= 0;
        peak = pointed ? ny[top] + 1 : height;
        for (int i = n - 1; i >= 0; i--) tips[i] = 0;
        for (int i = n - 1; i >= 0; i--) {
            if (role[i] == ROOT) continue;
            if (tips[i] == 0) tips[i] = 1;
            if (parent[i] >= 0) tips[parent[i]] += tips[i];
        }
        // which nodes live: thin wood in the lit shell carries leaves; whatever feeds no leaves is shed
        for (int i = 0; i < n; i++) dead[i] = true;
        boolean bush = form.arch == TreeForm.Arch.MULTI && form.hHi <= 5.7f;
        for (int i = n - 1; i >= 0; i--) {
            if (role[i] == ROOT) continue;
            boolean live;
            if (role[i] == LIMB) {
                live = tips[i] <= (needles ? 5 : 3) && (needles ? site.light(nx[i], ny[i], nz[i]) >= minLight && ny[i] >= foot(nx[i] - centreX, nz[i] - centreZ) - 1
                        : alive(nx[i], ny[i], nz[i], 1.2f));
            } else {
                live = needles ? ny[i] >= low : ny[i] >= height - 1.6f || height < 3f || kids[i] == 0;
            }
            if (live) {
                if (dead[i] || needles && role[i] == TRUNK) bear(i, needles);
                for (int q = i; q >= 0 && dead[q]; q = parent[q]) dead[q] = false;
            }
        }
        if (n > 0) dead[0] = false;
        if (bush && leafy && form.flag("full") == 0) dome();
        else if (leafy && height < 5.5f && !needles && top >= 0 && role[top] == TRUNK) sapling();
        if (leafy && mono() && height >= 5.5f) spire();
        if (leafy && form.flag("cloud") > 0 && height >= 3f) clouds(form.flag("cloud"));
        // a crown that got no light at all keeps its leading shoot
        if (leafCount == 0 && top >= 0 && role[top] == TRUNK) {
            for (int q = top; q >= 0 && dead[q]; q = parent[q]) dead[q] = false;
            bear(top, needles);
        }
        if (!leafy) {
            // a dead tree keeps its bigger limbs
            for (int i = 0; i < leafCount; i++) leaf[leafCells[i]] = 0;
            leafCount = 0;
        }
        thicken();
        if (form.flag("cloud") > 0) for (int i = 0; i < n; i++) if (role[i] == LIMB) rad[i] = kids[i] == 0 ? 0 : 1;
        if (!leafy) rot();
        props();
        roots();
        if (leafy) twigs();
        if (leafy && leafCount > 0) {
            if (form.flag("full") > 0) plump(form.flag("full"));
            if (!needles) soften(bush || form.flag("full") > 0);
            if (!needles && !mono()) caps();
            if (bush || form.flag("full") > 0) waist();
            close(0, false);
            close(1, false);
            if (mono()) shoots();
            if (!needles) outline();
            if (!needles && !bush) vault();
            tufts();
        }
        write(leafy);
    }

    /** A last look at the wood that shows: an end with no leaf round it gets a tuft, and where none can be it falls back to the next twig. */
    private void tufts() {
        for (int i = 0; i < n; i++) drop[i] = false;
        for (int i = n - 1; i >= 0; i--) {
            boolean twig = role[i] == LIMB && Math.round(rad[i]) < form.minWood;
            if (dead[i] || role[i] == ROOT || parent[i] < 0 || !drop[i] && (twig || shoot1(i))) continue;
            if (!drop[i] && ny[i] >= 2 && bare(i)) {
                // first where the end points to, face to face with it, so that these leaves stay
                int p = parent[i], dx = nx[i] - nx[p], dz = nz[i] - nz[p];
                if (dx != 0) leaf(nx[i] + dx, ny[i], nz[i]);
                if (dz != 0) leaf(nx[i], ny[i], nz[i] + dz);
                if (ny[i] >= ny[p]) leaf(nx[i], ny[i] + 1, nz[i]);
                if (bare(i)) for (int d = 0; d < 4; d++) leaf(nx[i] + (d == 0 ? 1 : d == 1 ? -1 : 0), ny[i], nz[i] + (d == 2 ? 1 : d == 3 ? -1 : 0));
                if (role[i] == LIMB && had[i] < form.minWood && bare(i)) {
                    rad[i] = form.minWood - 1;
                    continue;
                }
            }
            // a thin end of the stem under a single leaf, which will not stay, or under none
            if (!drop[i] && role[i] == TRUNK && ny[i] >= 2 && had[i] < form.minWood && Math.round(rad[i]) < form.minWood && held(i)) {
                cut[i] = true;
                continue;
            }
            drop[parent[i]] = true;
        }
    }

    /** Whether no leaf but one that stands alone on top is at the end of node i. */
    private boolean held(int i) {
        for (int k = 0; k < 27; k++) {
            int x = nx[i] + k % 3 - 1, y = ny[i] + k / 9 - 1, z = nz[i] + k / 3 % 3 - 1;
            if (touches(i, parent[i], k) && leafAt(x, y, z) && !(k / 9 == 2 && alone(x, y, z))) return false;
        }
        return true;
    }

    /**
     * The heart of a crown is too dark for leaves: where the limbs leave the trunk of a tree the crown is open from below, and one
     * sees them run on into the leaves. Without that, blocks of leaves cut the thick limbs off right at the trunk.
     */
    private void vault() {
        if (trunkRadius < 5f || height < 6f) return;
        float wide = 0;
        for (float q : reach) wide += q / SECTORS;
        boolean any = false;
        // what lies round the ends of limbs stays, so that none of them stands there as a bare stump
        for (int i = 0; i < n; i++) drop[i] = false;
        for (int i = 0; i < n; i++) if (!dead[i] && parent[i] >= 0 && rad[i] >= form.minWood) drop[parent[i]] = true;
        ends(1, 9);
        for (int i = 0; i < n; i++) {
            if (dead[i] || role[i] == ROOT || rad[i] < 2.5f || ny[i] < base - 2) continue;
            float ax = nx[i] - stemX(ny[i]), az = nz[i] - stemZ(ny[i]);
            if (ax * ax + az * az > 0.3f * wide * wide) continue;
            // nothing covers the first two blocks of a bough, a twig with leaves neither
            int p = parent[i];
            if (role[i] == LIMB && p >= 0 && (role[p] == TRUNK || parent[p] >= 0 && role[parent[p]] == TRUNK)) {
                for (int k = 0; k < 9; k++) {
                    int x = nx[i] + k % 3 - 1, z = nz[i] + k / 3 - 1;
                    for (int y = ny[i] - 1; y <= ny[i]; y++) {
                        int o = inside(x, y, z) ? grid[cell(x, y, z)] - 1 : -1;
                        if (!inside(x, y, z) || leaf[cell(x, y, z)] != 1 || o >= 0 && !dead[o] && rad[o] >= form.minWood) continue;
                        leaf[cell(x, y, z)] = 0;
                        any = true;
                    }
                }
            }
            for (int k = 0; k < 9; k++) {
                int x = nx[i] + k % 3 - 1, z = nz[i] + k / 3 - 1, low = Math.max(Y0, (int) Math.floor(foot(x - centreX, z - centreZ)) - 4);
                for (int y = low; y <= ny[i]; y++) {
                    if (!inside(x, y, z)) continue;
                    int c = cell(x, y, z), o = grid[c] - 1;
                    // a twig among the leaves carries what hangs on it, and what stands on a limb is above it
                    if (o >= 0 && !dead[o]) break;
                    if (leaf[c] == 0) continue;
                    if (leaf[c] != 1 || depthAt(x, y, z) < 2f) break;
                    leaf[c] = 0;
                    any = true;
                }
            }
        }
        ends(9, 1);
        if (any) forget();
    }

    /** Marks the leaves round the ends of thick limbs, on the side they point to. */
    private void ends(int from, int to) {
        for (int i = 0; i < n; i++) {
            int p = parent[i];
            if (p < 0 || dead[i] || role[i] == ROOT || rad[i] < form.minWood || drop[i]) continue;
            for (int k = 0; k < 27; k++) {
                if ((k % 3 - 1) * (nx[i] - nx[p]) + (k / 9 - 1) * (ny[i] - ny[p]) + (k / 3 % 3 - 1) * (nz[i] - nz[p]) < 0) continue;
                int x = nx[i] + k % 3 - 1, y = ny[i] + k / 9 - 1, z = nz[i] + k / 3 % 3 - 1;
                if (inside(x, y, z) && leaf[cell(x, y, z)] == from) leaf[cell(x, y, z)] = (byte) to;
            }
        }
    }

    /** Thin ends of a stem that would stand out bare and are left out. */
    private final boolean[] cut = new boolean[MAX];

    /** Whether the end of a limb, as it is drawn, lies more than half a block away from the next leaf. */
    private boolean bare(int i) {
        int p = parent[i];
        for (int k = 0; k < 27; k++) if (touches(i, p, k) && leafAt(nx[i] + k % 3 - 1, ny[i] + k / 9 - 1, nz[i] + k / 3 % 3 - 1)) return false;
        return true;
    }

    /** Whether the end of node i, which grew from p, comes within half a block of the cell number k of the 27 round it. */
    private boolean touches(int i, int p, int k) {
        return sq(gap(nx[i] - nx[p], k % 3 - 1)) + sq(gap(ny[i] - ny[p], k / 9 - 1)) + sq(gap(nz[i] - nz[p], k / 3 % 3 - 1)) <= 0.25f;
    }

    /** How far the end of a step lies from a neighbouring cell along one axis: the end is on the far face of its own cell. */
    private static float gap(int step, int cell) {
        float end = 0.5f + 0.5f * step;
        return Math.max(0, Math.max(cell - end, end - cell - 1));
    }

    private boolean pointed;
    private float peak;

    /** Shrubs are leafy all through their outline, down to the ground. */
    private void dome() {
        int r = (int) Math.ceil(reach[0] * 1.4f) + 1;
        for (float q : reach) r = Math.max(r, (int) Math.ceil(q * (1f + form.ragged)));
        int cx = Math.round(centreX), cz = Math.round(centreZ);
        for (int y = Math.max(0, Math.round(low)); y <= Math.round(height); y++) {
            for (int z = cz - r; z <= cz + r; z++) {
                for (int x = cx - r; x <= cx + r; x++) {
                    if (Math.abs(x) >= RX || Math.abs(z) >= RX) continue;
                    float e = rho(x, Math.min(y + 0.3f, height - 0.55f), z);
                    if (e > 1.05f || depthAt(x, y, z) > form.depth) continue;
                    if ((x != 0 || z != 0) && rnd(x + 64 * y, z, 421) > form.fill + 0.25f * (1f - e)) continue;
                    leaf(x, y, z);
                }
            }
        }
    }

    /**
     * Small trees of several stems in the open (mountain birch): every stem carries a loose dome of its own over more than half
     * of its height, with a foot that rises and falls from one column to the next.
     */
    private void clouds(float wide) {
        for (int i = 0; i < n; i++) stemEnd[i] = role[i] == TRUNK;
        for (int i = 0; i < n; i++) if (role[i] == TRUNK && parent[i] >= 0) stemEnd[parent[i]] = false;
        for (int i = 0, s = 0; i < n; i++) {
            if (!stemEnd[i] || ny[i] < 1) continue;
            s++;
            float from = Math.max(0.6f, ny[i] * (0.25f + 0.35f * rnd(s, 1, 461))), to = Math.min(height, ny[i] + 1 + (0.18f + 0.1f * rnd(s, 2, 461)) * height);
            float mid = lerp(from, to, 0.45f), r = Math.max(1.5f, wide * height * (0.9f + 0.45f * rnd(s, 3, 461)));
            int a = (int) Math.ceil(r);
            boolean any = false;
            for (int z = nz[i] - a; z <= nz[i] + a; z++) {
                for (int x = nx[i] - a; x <= nx[i] + a; x++) {
                    float dx = (x - fx[i]) / (r + 0.2f), dz = (z - fz[i]) / (r + 0.2f), d = dx * dx + dz * dz;
                    if (d > 1f) continue;
                    // a lens: thick at the stem, one leaf at the edge
                    float half = 1f - (float) Math.sqrt(d) * (0.35f + 0.65f * d), u = rnd(x, z, 462);
                    int lo = Math.round(mid - (mid - from) * half + (d < 0.15f ? 0.2f : 1.1f) * (mid - from) * u * u), hi = Math.round(mid + (to - mid) * half - 0.9f * (d < 0.15f ? 0 : rnd(x, z, 463)));
                    // here and there a column is missing: one sees the sky through it
                    if (r > 1.9f && d > 0.2f && rnd(x, z, 464) > form.fill + 0.5f) continue;
                    for (int y = lo; y <= hi; y++) {
                        leaf(x, y, z);
                        any = true;
                    }
                }
            }
            for (int q = i; any && q >= 0 && dead[q]; q = parent[q]) dead[q] = false;
        }
        for (int i = 0; i < n; i++) {
            if (role[i] != LIMB || kids[i] > 0) continue;
            leaf(nx[i], ny[i], nz[i]);
            for (int q = i; q >= 0 && dead[q]; q = parent[q]) dead[q] = false;
        }
    }

    /** Leaves on limbs that run bare for some way outside the crown: short shoots on every third block of them. */
    private void shoots() {
        for (int i = 0; i < n; i++) {
            if (dead[i] || role[i] != LIMB) continue;
            float ax = nx[i] - stemX(ny[i]), az = nz[i] - stemZ(ny[i]), a = (float) Math.sqrt(ax * ax + az * az);
            if (a < 1.4f) continue;
            boolean bare = true;
            for (int d = 0; d < 27 && bare; d++) {
                int x = nx[i] + d % 3 - 1, y = ny[i] + d / 3 % 3 - 1, z = nz[i] + d / 9 - 1;
                bare = !inside(x, y, z) || leaf[cell(x, y, z)] == 0;
            }
            if (!bare) continue;
            boolean alongX = Math.abs(ax) > Math.abs(az) == rnd(nx[i], nz[i] + 64 * ny[i], 404) < 0.75f;
            leaf(nx[i] + (alongX ? ax > 0 ? 1 : -1 : 0), ny[i], nz[i] + (alongX ? 0 : az > 0 ? 1 : -1));
        }
    }

    /** Silhouette of the crown along one axis: highest and lowest leaf of every column, leftmost and rightmost of every layer. */
    private final int[] high = new int[W], deep = new int[W], west = new int[HT], east = new int[HT];
    /** Leaves put on and taken off by {@link #outline}: the crown is to have as many as before. */
    private int balance;

    /**
     * No straight edges: seen from any side, the outline of the crown runs level or upright for two blocks at the most. Where
     * it runs longer, leaves at its edge are taken away or one is put on in front, in turn, so that their number stays the same.
     */
    private void outline() {
        balance = 0;
        for (int round = 0; round < 5; round++) {
            boolean changed = edges(0, round);
            changed |= edges(1, round);
            forget();
            if (!changed) break;
        }
    }

    private boolean edges(int axis, int round) {
        java.util.Arrays.fill(high, Y0);
        java.util.Arrays.fill(deep, Y1);
        java.util.Arrays.fill(west, RX);
        java.util.Arrays.fill(east, -RX);
        for (int i = 0; i < leafCount; i++) {
            int c = leafCells[i];
            if (leaf[c] == 0) continue;
            int y = c / (W * W) + Y0, z = c / W % W - RX, x = c % W - RX, u = axis == 0 ? x : z;
            high[u + RX] = Math.max(high[u + RX], y);
            deep[u + RX] = Math.min(deep[u + RX], y);
            west[y - Y0] = Math.min(west[y - Y0], u);
            east[y - Y0] = Math.max(east[y - Y0], u);
        }
        boolean changed = false;
        for (int side = 0; side < 4; side++) {
            int[] line = side == 0 ? high : side == 1 ? deep : side == 2 ? west : east;
            int none = side == 0 ? Y0 : side == 1 ? Y1 : side == 2 ? RX : -RX;
            for (int a = 0; a < line.length; ) {
                int b = a + 1;
                while (b < line.length && line[b] == line[a]) b++;
                int run = b - a;
                if (line[a] != none && run > 2) {
                    int off = side < 2 ? RX : -Y0, v = line[a];
                    // three in a row: the outer end; more: every third
                    if (run == 3) changed |= edge(axis, side, (side == 0 || side == 2 && (round & 1) == 0 ? Math.abs(a - RX) > Math.abs(b - 1 - RX) ? a : b - 1 : a + 1) - off, v);
                    else for (int k = a + (rnd(a + side, round, 481) < 0.5f ? 0 : 2); k < b; k += 3) changed |= edge(axis, side, k - off, v);
                }
                a = b;
            }
        }
        return changed;
    }

    /** One place of a straight edge: its leaves go, or one more stands out in front of it. {@code p} counts along the edge, {@code v} is where the edge lies. */
    private boolean edge(int axis, int side, int p, int v) {
        int first = 99, many = 0;
        boolean wood = false;
        for (int k = 0; k <= 2 * RX; k++) {
            int d = (k & 1) == 0 ? k >> 1 : -(k + 1 >> 1), u = side < 2 ? p : v, y = side < 2 ? v : p, x = axis == 0 ? u : d, z = axis == 0 ? d : u;
            if (!leafAt(x, y, z)) continue;
            if (first == 99) first = d;
            many++;
            wood |= woodAt(x, y, z) || woodAt(x, y - 1, z);
        }
        if (many == 0) return false;
        // on top nothing is put on: a single leaf there would look like a chimney
        boolean more = side != 0 && (balance <= 0 || wood || many > 4);
        if (!more && (wood || many > 6)) return false;
        if (more) {
            int u = side < 2 ? p : side == 2 ? v - 1 : v + 1, y = side == 1 ? v - 1 : p, x = axis == 0 ? u : first, z = axis == 0 ? first : u;
            if (side == 1 && y < site.ground(x, z) + 1 || Math.abs(x) >= RX || Math.abs(z) >= RX || leafAt(x, y, z)) return false;
            int was = leafCount;
            leaf(x, y, z);
            balance += leafCount - was;
            return leafCount > was;
        }
        for (int d = -RX; d <= RX; d++) {
            int u = side < 2 ? p : v, y = side < 2 ? v : p, x = axis == 0 ? u : d, z = axis == 0 ? d : u;
            if (leafAt(x, y, z)) leaf[cell(x, y, z)] = 0;
        }
        balance -= many;
        return true;
    }

    private final boolean[] stemEnd = new boolean[MAX];

    private boolean leafAt(int x, int y, int z) {
        return inside(x, y, z) && leaf[cell(x, y, z)] != 0;
    }

    /** Whether a piece of wood that shows is at a cell. */
    private boolean woodAt(int x, int y, int z) {
        int w = inside(x, y, z) ? grid[cell(x, y, z)] - 1 : -1;
        return w >= 0 && !dead[w] && (role[w] != LIMB || Math.round(rad[w]) >= form.minWood);
    }

    /** Small crowns, of a few limbs only, would come out as a cross of leaves: the space between the limbs is filled to the outline. */
    private void plump(float share) {
        int r = 0, cx = Math.round(centreX), cz = Math.round(centreZ);
        for (float q : reach) r = Math.max(r, (int) Math.ceil(q * (1f + form.ragged)));
        for (int y = Math.max(1, (int) Math.ceil(low)); y <= Math.round(height); y++) {
            for (int z = cz - r; z <= cz + r; z++) {
                for (int x = cx - r; x <= cx + r; x++) {
                    float e = rho(x, Math.min(y, height - 0.6f), z);
                    if (e > 1f || y < foot(x - centreX, z - centreZ) || e < 0.4f && depthAt(x, y, z) > 2f || rnd(x + 64 * y, z, 423) > share) continue;
                    leaf(x, y, z);
                }
            }
        }
        // nothing sticks out of it
        for (int i = 0; i < leafCount; i++) {
            int c = leafCells[i], y = c / (W * W) + Y0, z = c / W % W - RX, x = c % W - RX;
            if (rho(x, Math.min(y, height - 0.6f), z) > 1.15f && !woodAt(x, y, z) && !woodAt(x, y - 1, z)) leaf[c] = 0;
        }
        forget();
    }

    /**
     * Takes the corners off the outside of a crown, so that it is round and not a heap of cubes. Bushes and other crowns that
     * fill their outline ({@code filled}) are round already where they are big enough: only the top and the edges of small ones.
     */
    private void soften(boolean filled) {
        int m = 0;
        for (int i = 0; i < leafCount && m < queue.length; i++) {
            int c = leafCells[i], y = c / (W * W) + Y0, z = c / W % W - RX, x = c % W - RX;
            boolean px = !leafAt(x + 1, y, z), mx = !leafAt(x - 1, y, z), pz = !leafAt(x, y, z + 1), mz = !leafAt(x, y, z - 1),
                    up = !leafAt(x, y + 1, z), down = !leafAt(x, y - 1, z);
            // thin layers and single twigs keep what they have
            if (px && mx || pz && mz || up && down || woodAt(x, y, z) || woodAt(x, y - 1, z)) continue;
            boolean sideX = px || mx, sideZ = pz || mz;
            if (!sideX || !sideZ || rho(x, y, z) < (filled ? 0.7f : 0.8f) && (!up || y < height - 2.5f)) continue;
            float share = filled ? up && y > height - 2.2f ? 0.9f : up ? 0.2f : 0.12f : up || down ? 0.85f : 0.5f;
            if (rnd(x + 64 * y, z, 441) < share) queue[m++] = c;
        }
        for (int i = 0; i < m; i++) leaf[queue[i]] = 0;
        forget();
    }

    /** The list of the leaves without those that were taken away. */
    private void forget() {
        int k = 0;
        for (int i = 0; i < leafCount; i++) if (leaf[leafCells[i]] != 0) leafCells[k++] = leafCells[i];
        leafCount = k;
    }

    /** Bushes have no waist: a gap of one or two blocks between leaves in the same column is closed. */
    private void waist() {
        for (int k = 0, m = leafCount; k < m; k++) {
            int c = leafCells[k], y = c / (W * W) + Y0, z = c / W % W - RX, x = c % W - RX;
            if (y < 2 || leafAt(x, y - 1, z) || woodAt(x, y - 1, z)) continue;
            if (leafAt(x, y - 2, z)) leaf(x, y - 1, z);
            else if (leafAt(x, y - 3, z) && !woodAt(x, y - 2, z)) {
                leaf(x, y - 1, z);
                leaf(x, y - 2, z);
            }
        }
    }

    /** Whether no leaf and no wood is round a cell in its layer. */
    private boolean alone(int x, int y, int z) {
        for (int k = 0; k < 9; k++) if (k != 4 && (leafAt(x + k % 3 - 1, y, z + k / 3 - 1) || woodAt(x + k % 3 - 1, y, z + k / 3 - 1))) return false;
        return true;
    }

    /** A single leaf that sits on a crown looks like a chimney: it goes, or gets company when the wood under it would show. */
    private void caps() {
        for (int k = 0, m = leafCount; k < m; k++) {
            int c = leafCells[k], y = c / (W * W) + Y0, z = c / W % W - RX, x = c % W - RX;
            if (leaf[c] == 0 || y < 1 || leafAt(x, y + 1, z)) continue;
            while (y > 0 && leafAt(x, y, z) && alone(x, y, z)) {
                if (woodAt(x, y, z) || woodAt(x, y - 1, z)) {
                    for (int s = 0; s < 4; s++) if (rnd(s, y, 412) < 0.8f) leaf(x + (s == 0 ? 1 : s == 1 ? -1 : 0), y, z + (s == 2 ? 1 : s == 3 ? -1 : 0));
                    break;
                }
                leaf[cell(x, y, z)] = 0;
                y--;
            }
            // two side by side do not make a top either
            for (int s = 0; s < 2; s++) {
                int ax = 1 - s, az = s;
                if (!leafAt(x, y, z) || !leafAt(x + ax, y, z + az) || leafAt(x, y + 1, z) || leafAt(x + ax, y + 1, z + az)) continue;
                int others = 0;
                for (int d = 0; d < 12; d++) {
                    int along = d % 4 - 1, off = d / 4 - 1;
                    if (off == 0 && (along == 0 || along == 1)) continue;
                    int qx = x + along * ax + off * az, qz = z + along * az + off * ax;
                    if (leafAt(qx, y, qz) || woodAt(qx, y, qz)) others++;
                }
                if (others > 0 || woodAt(x, y, z) || woodAt(x + ax, y, z + az) || woodAt(x, y - 1, z) || woodAt(x + ax, y - 1, z + az)) continue;
                leaf[cell(x, y, z)] = 0;
                leaf[cell(x + ax, y, z + az)] = 0;
            }
        }
        forget();
    }

    /** Puts a leaf somewhere along the line of sight, as near to the wood and to the middle as can be. */
    private void mend(int axis, int u, int y) {
        int best = 9, at = -1;
        for (int k = 0; k <= 2 * RX; k++) {
            int d = (k & 1) == 0 ? k >> 1 : -(k + 1 >> 1), x = axis == 0 ? u : d, z = axis == 0 ? d : u;
            if (!inside(x, y, z) || y <= Y0 || y >= Y1 || Math.abs(x) >= RX || Math.abs(z) >= RX) continue;
            int c = cell(x, y, z);
            if (leaf[c] != 0) continue;
            int m = 9;
            for (int s : SIX) if (leaf[c + s] >= 2) m = Math.min(m, leaf[c + s] + 1);
            if (m >= best || y < site.ground(x, z) || !site.free(x, y, z)) continue;
            best = m;
            at = c;
        }
        if (at < 0 || leafCount >= leafCells.length) return;
        leaf[at] = (byte) best;
        leafCells[leafCount++] = at;
    }

    private static final int[] SIX = {1, -1, W, -W, W * W, -W * W};

    /** Whether a leaf has nothing but a leaf under it: what lay beside it was too far from the wood. */
    private boolean lone(int c) {
        if (c < W * W || c + W * W + W + 1 >= leaf.length || leaf[c + W * W] > 1 || leaf[c - W * W] < 3) return false;
        for (int dz = -W; dz <= W; dz += W) for (int dx = -1; dx <= 1; dx++) if ((dx | dz) != 0 && leaf[c + dz + dx] > 1) return false;
        return true;
    }

    private final int[] nearest = new int[W * (Y1 - Y0 + 1)];
    private final int[] open = new int[W * (Y1 - Y0 + 1)];

    /**
     * No daylight through the middle of a crown: openings two or more blocks wide with leaves on all sides, seen along one axis,
     * are closed with leaves in line with those round them. {@code last}: once more on what is really written, when the marks hold
     * the distance from the wood; then a leaf goes only where the wood is near enough.
     */
    private void close(int axis, boolean last) {
        int lowest = Y1, highest = Y0, left = RX, right = -RX;
        for (int i = 0; i < leafCount; i++) {
            int c = leafCells[i], y = c / (W * W) + Y0, z = c / W % W - RX, x = c % W - RX, u = axis == 0 ? x : z;
            lowest = Math.min(lowest, y);
            highest = Math.max(highest, y);
            left = Math.min(left, u);
            right = Math.max(right, u);
        }
        int w = right - left + 3, h = highest - lowest + 3;
        if (w < 5 || h < 5) return;
        // 0: open, 1000: wood, else 100 + the place along the axis of the leaf nearest to the middle
        for (int i = 0; i < w * h; i++) nearest[i] = 0;
        for (int i = 0; i < (last ? woodCount : n); i++) {
            if (!last && (dead[i] || role[i] == ROOT)) continue;
            int u = (axis == 0 ? last ? wx[i] : nx[i] : last ? wz[i] : nz[i]) - left + 1, v = (last ? wy[i] : ny[i]) - lowest + 1;
            if (u >= 0 && u < w && v >= 0 && v < h) nearest[v * w + u] = 1000;
        }
        for (int i = 0; i < leafCount; i++) {
            int c = leafCells[i], y = c / (W * W) + Y0, z = c / W % W - RX, x = c % W - RX, u = axis == 0 ? x : z, d = axis == 0 ? z : x;
            int q = (y - lowest + 1) * w + u - left + 1;
            if (nearest[q] == 0 || nearest[q] == 1000 || Math.abs(d) < Math.abs(nearest[q] - 100)) nearest[q] = 100 + d;
        }
        for (int s = 0; s < w * h; s++) {
            if (nearest[s] != 0) continue;
            // one opening after the other; those that were looked at get -1
            int head = 0, tail = 0;
            boolean through = true, wide = false;
            open[tail++] = s;
            nearest[s] = -1;
            while (head < tail) {
                int c = open[head++], u = c % w, v = c / w;
                if (u + 1 < w && nearest[c + 1] <= 0) wide = true;
                for (int k = 0; k < 4; k++) {
                    int uu = u + (k == 0 ? 1 : k == 1 ? -1 : 0), vv = v + (k == 2 ? 1 : k == 3 ? -1 : 0);
                    if (uu < 0 || uu >= w || vv < 0 || vv >= h) {
                        through = false;
                        continue;
                    }
                    int q = vv * w + uu;
                    if (nearest[q] == 1000) through = false;
                    if (nearest[q] != 0) continue;
                    nearest[q] = -1;
                    open[tail++] = q;
                }
            }
            if (!through || !wide) continue;
            if (last) {
                for (int i = 0; i < tail; i++) mend(axis, open[i] % w + left - 1, open[i] / w + lowest - 1);
                continue;
            }
            boolean more = true;
            for (int turn = 0; turn < 12 && more; turn++) {
                more = false;
                for (int i = 0; i < tail; i++) {
                    int c = open[i];
                    if (nearest[c] != -1) continue;
                    for (int k = 0; k < 4; k++) {
                        int d = nearest[c + (k == 0 ? 1 : k == 1 ? -1 : k == 2 ? w : -w)];
                        if (d <= 0) continue;
                        int u = c % w + left - 1, y = c / w + lowest - 1;
                        leaf(axis == 0 ? u : d - 100, y, axis == 0 ? d - 100 : u);
                        nearest[c] = d;
                        more = true;
                        break;
                    }
                }
            }
        }
    }

    private boolean beside(int x, int y, int z) {
        for (int s = 0; s < 4; s++) {
            int qx = x + (s == 0 ? 1 : s == 1 ? -1 : 0), qz = z + (s == 2 ? 1 : s == 3 ? -1 : 0);
            if (!inside(qx, y, qz) || leaf[cell(qx, y, qz)] == 0) continue;
            int w = grid[cell(qx, y, qz)] - 1;
            if (w < 0 || dead[w] || role[w] == LIMB && Math.round(rad[w]) < form.minWood) return true;   // not a piece of wood that shows
        }
        return false;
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

    /** Whether a broadleaf keeps one stem to the very top (birch, aspen, alder). */
    private boolean mono() {
        return form.arch == TreeForm.Arch.SPREADING && form.leader > 0.9f;
    }

    /** The thin top of such a tree, leafy all along and narrowing to a point. */
    private void spire() {
        float len = Math.min(6f, 0.38f * height);
        for (int q = top; q >= 0 && role[q] == TRUNK && ny[q] > height - len; q = parent[q]) {
            for (int k = q; k >= 0 && dead[k]; k = parent[k]) dead[k] = false;
            int x = nx[q], y = ny[q], z = nz[q];
            if (q == top) leaf(x, y + 1, z);
            float down = (height - y) / len;
            for (int d = 0; d < 9; d++) {
                int dx = d % 3 - 1, dz = d / 3 - 1;
                if (d == 4 || rnd(d, y, 431) > (dx != 0 && dz != 0 ? 0.5f * down - 0.1f : 0.35f + 0.5f * down)) continue;
                leaf(x + dx, y, z + dz);
            }
        }
    }

    /** The leading shoot of a conifer: hidden in its needles. */
    private boolean shoot1(int i) {
        return (form.arch == TreeForm.Arch.LEADER || mono()) && role[i] == TRUNK && leafCount > 0 && ny[i] > 1 && ny[i] >= height - (height > 9 ? 3.6f : 2.4f) && had[i] < 2;
    }

    /** Twigs too thin to show are drawn as leaves, so that every cluster hangs on the wood it grew from. */
    private void twigs() {
        boolean shrub = form.arch == TreeForm.Arch.MULTI && form.hHi <= 5.7f;
        for (int i = 0; i < n; i++) drop[i] = false;
        for (int i = 0; i < n; i++) if (!dead[i] && role[i] != ROOT && parent[i] >= 0) drop[parent[i]] = true;
        for (int i = 0; i < n; i++) {
            // a limb that ends at the very top would stand out like a spike: its end is a twig among the leaves
            if (!dead[i] && !drop[i] && role[i] == LIMB && ny[i] + 1 > height + 0.5f && had[i] < form.minWood) rad[i] = Math.min(rad[i], form.minWood - 1);
            // no end of a limb or stem without a leaf
            if (!dead[i] && !drop[i] && role[i] != ROOT && ny[i] > 0 && (shrub || !beside(nx[i], ny[i], nz[i])) && !leafAt(nx[i], ny[i] + 1, nz[i])) {
                leaf(nx[i], ny[i] + 1, nz[i]);
                int p = parent[i], ex = p < 0 ? 0 : nx[i] - nx[p], ez = p < 0 ? 0 : nz[i] - nz[p];
                if ((ex | ez) != 0) leaf(nx[i] + (ex != 0 ? ex : 0), ny[i], nz[i] + (ex != 0 ? 0 : ez));
            }
            if (!dead[i] && shoot1(i)) leaf(nx[i], ny[i], nz[i]);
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
            float r = 0;
            for (float q : reach) r += q / SECTORS;
            r *= form.outline.at((ny[i] - low) / Math.max(1f, height - low));
            float sleeve = form.flag("sleeve");
            rh = ny[i] >= height - 1.6f ? 0.3f : Math.max(Math.min(1f, r), sleeve * r);
            rv = ny[i] >= height - 1.6f ? 1.1f : 0.3f;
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
                    if (rho(x, y, z) > 1.12f && e > (kids[i] == 0 && role[i] == TRUNK ? 0.6f : 0.15f)) continue;
                    leaf(x, y, z);
                }
            }
        }
        if (hang > 0 && role[i] == LIMB) veil(i, hang, b);
    }

    /**
     * Twigs that hang from a cluster: strands one block wide with room between them (only where a column's number is higher
     * than its neighbours'), of very different length, and none into the lowest part of the crown's height over the ground.
     * Long ones are broader above, so that no more than their last two blocks hang alone.
     */
    private void veil(int i, float hang, int b) {
        for (int c = 0; c < 5; c++) {
            int x = nx[i] + (c == 1 ? 1 : c == 2 ? -1 : 0), z = nz[i] + (c == 3 ? 1 : c == 4 ? -1 : 0);
            float u = rnd(x, z, 402);
            float ax = x - stemX(ny[i]), az = z - stemZ(ny[i]);
            // the outer shoots hang, the foot of the crown at the stem is clear
            if (ax * ax + az * az < 2.6f || u < 0.25f || u < rnd(x + 1, z, 402) || u < rnd(x - 1, z, 402) || u < rnd(x, z + 1, 402) || u < rnd(x, z - 1, 402)) continue;
            float v = rnd(x, z, 403);
            int len = Math.round(hang * (0.3f + 1.8f * v * v)), y = ny[i] - b;
            boolean alongX = Math.abs(ax) < Math.abs(az);
            int stop = site.ground(x, z) + Math.max(2, Math.round(0.14f * height));
            for (int d = 0; d < len && y - d >= stop; d++) {
                leaf(x, y - d, z);
                if (d < len - 2 && y - d >= stop + 2) leaf(x + (alongX ? v * 97 % 1 < 0.5f ? 1 : -1 : 0), y - d, z + (alongX ? 0 : v * 97 % 1 < 0.5f ? 1 : -1));
            }
        }
    }

    private void leaf(int x, int y, int z) {
        if (!inside(x, y, z) || leafCount >= leafCells.length) return;
        if (pointed && y > peak - 5f) {
            // conifers run out into a point
            boolean tip = y >= peak - 2;
            float dx = x - (tip ? nx[top] : stemX(y)), dz = z - (tip ? nz[top] : stemZ(y)), w = 0.45f + 0.42f * Math.max(0, peak - y);
            if (dx * dx + dz * dz > w * w) return;
        }
        int c = cell(x, y, z);
        if (leaf[c] != 0 || y > height + 0.5f || y < site.ground(x, z) || !site.free(x, y, z) || site.light(x, y, z) < minLight * 0.8f) return;
        leaf[c] = 1;
        leafCells[leafCount++] = c;
    }

    /** How the swollen foot of swamp trees and giants thins upwards. */
    private static final float[] FLARE = {1f, 0.68f, 0.46f, 0.31f, 0.21f, 0.14f, 0.1f, 0.06f, 0.03f};

    private final float[] capR = new float[MAX];
    private final boolean[] behind = new boolean[MAX], hidden = new boolean[MAX];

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
        // a shoot that goes straight on from the trunk's end and feeds most of the crown is trunk
        for (int i = 0; i < n && form.arch == TreeForm.Arch.SPREADING && form.leader > 0.02f; i++) {
            int p = parent[i];
            if (dead[i] || role[i] != LIMB || p < 0 || role[p] != TRUNK || ny[p] != ny[i] - 1) continue;
            if (pipe[i] < 0.55f * pipe[p]) continue;
            if (nx[p] != nx[i] || nz[p] != nz[i]) {
                int g = parent[p];
                if (g < 0 || parent[g] < 0 || nx[g] != nx[p] || nz[g] != nz[p] || nx[parent[g]] != nx[g] || nz[parent[g]] != nz[g]) continue;
            }
            // one trunk only: a leader that has fallen behind is a limb from here on
            for (int j = p + 1; j < n; j++) if (role[j] == TRUNK && parent[j] >= 0 && (parent[j] == p || j != i && behind[parent[j]])) behind[j] = true;
            for (int j = p + 1; j < n; j++) {
                if (!behind[j]) continue;
                behind[j] = false;
                role[j] = LIMB;
            }
            role[i] = TRUNK;
            if (p == top || role[top] != TRUNK) top = i;
        }
        float tip = Math.min(1.25f, 0.6f * trunkRadius + 0.4f);
        double exp = Math.log(Math.max(1.5, most)) / Math.max(0.35, Math.log(Math.max(1.05, trunkRadius * 0.92f / tip)));
        exp = 1 / Math.max(1.5, Math.min(3.4, exp));
        for (int i = 0; i < n; i++) {
            if (role[i] == ROOT) continue;
            rad[i] = tip * (float) StrictMath.pow(Math.max(1f, pipe[i]), exp);
        }
        float stout = form.flag("stout");
        if (stout > 0) for (int i = 0; i < n; i++) if (role[i] == LIMB && pipe[i] > 2) rad[i] *= stout;
        // the clear bole tapers slowly to the foot, which carries the trunk diameter that allometry gives
        float flare = Math.max(form.flag("flare"), form.arch != TreeForm.Arch.MULTI && trunkRadius > 14f ? 0.16f : 0f);
        for (int i = 0; i < n; i++) {
            if (role[i] != TRUNK || dead[i]) continue;
            float f = Math.min(1f, ny[i] / Math.max(1f, base + 0.35f * (height - base)));
            // the columns of the forest giants hardly taper below their crown
            float bole = trunkRadius / (form.arch == TreeForm.Arch.MULTI ? (float) Math.sqrt(stems) * 0.8f : 1f)
                    * (1f - (trunkRadius > 14f && form.arch == TreeForm.Arch.SPREADING ? 0.13f : 0.28f) * f);
            if (f < 1f) rad[i] = Math.max(rad[i], bole);
            if (ny[i] == 0) rad[i] *= 1.06f;
            if (flare > 0 && ny[i] < 9) rad[i] += trunkRadius * flare * Math.min(1f, height / form.heightMid()) * FLARE[Math.max(0, ny[i])];
        }
        // a tree with a leading stem keeps its limbs slender: a share of the stem they leave
        float slim = form.flag("limb") > 0 ? form.flag("limb") : form.arch == TreeForm.Arch.SPREADING && form.leader >= 0.6f ? 0.5f : 0f;
        if (slim > 0) {
            for (int i = 0; i < n; i++) {
                int p = parent[i];
                if (role[i] != LIMB || p < 0) continue;
                capR[i] = role[p] == TRUNK ? slim * rad[p] : capR[p];
                rad[i] = Math.min(rad[i], Math.max(tip, capR[i]));
            }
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
            float below = rad[i];
            if (below > Wood.MAX_BRANCH) heavy(i, below);
            // as thick at the top as the limbs that leave it together
            float sum = 0;
            for (int j = i + 1; j < n; j++) if (parent[j] == i && !dead[j]) sum += Math.min(Wood.MAX_BRANCH, rad[j]) * Math.min(Wood.MAX_BRANCH, rad[j]);
            float most1 = Math.max(had[i], Math.max(Wood.MAX_BRANCH, 1.1f * (float) Math.sqrt(sum)));
            // a thick trunk keeps its width up to a short shoulder under the fork
            if (below > 14f && form.flag("taper") == 0) most1 = Math.max(most1, 0.74f * below);
            float widens = Math.max(form.flag("taper") > 0 ? form.flag("taper") : 3f, 0.42f * (below - most1));
            for (int q = i; q >= 0 && role[q] == TRUNK; q = parent[q], most1 += widens) {
                if (rad[q] <= most1) break;
                if (parent[q] >= 0) rad[q] = Math.max(had[q], most1);
            }
        }
        if (form.arch == TreeForm.Arch.MULTI) apart();
        else if (form.arch == TreeForm.Arch.SPREADING) boughs();
        for (int i = 0; i < n; i++) {
            // never thicker than what carries it
            if (parent[i] >= 0 && role[i] != ROOT) rad[i] = Math.min(rad[i], rad[parent[i]]);
        }
    }

    /**
     * The limbs of a fork carry the whole cross-section of the trunk below it (da Vinci's rule), as far as a limb can be that
     * thick: each piece of them gets the share that goes with the twigs it feeds. Twigs among the leaves stay twigs.
     */
    private void heavy(int fork, float below) {
        float all = 0;
        int first = parent[fork] > 0 ? parent[fork] : fork;
        if (parent[first] > 0) first = parent[first];
        for (int j = 0; j < n; j++) {
            int p = parent[j];
            drop[j] = false;
            if (p < 0 || dead[j] || role[j] != LIMB) continue;
            boolean here = role[p] == TRUNK && ny[p] >= ny[first] && ny[p] <= ny[fork];
            if (here) all += pipe[j];
            drop[j] = here || drop[p];
        }
        if (all <= 0) return;
        for (int j = 0; j < n; j++) if (drop[j] && rad[j] >= form.minWood) rad[j] = Math.max(rad[j], Math.min(Wood.MAX_BRANCH, 0.92f * below * (float) Math.sqrt(pipe[j] / all)));
    }

    /**
     * What leaves a thick trunk as a limb begins with two fifths of its width and thins out along its way, so that the trunk does
     * not break off into twigs. A short limb begins thinner: it has to be down to a twig where it ends.
     */
    private void boughs() {
        for (int i = 0; i < n; i++) {
            int p = parent[i];
            if (dead[i] || role[i] != LIMB || p < 0 || role[p] != TRUNK || rad[p] < Wood.MAX_BRANCH || rad[i] < form.minWood) continue;
            int steps = 0;
            for (int q = i; q >= 0; q = onward(q)) steps++;
            float r = Math.min(Wood.MAX_BRANCH, 0.42f * rad[p]);
            if (steps < 9) r = Math.min(r, form.minWood * (float) StrictMath.pow(1.4, steps - 1));
            for (int q = i; q >= 0 && r > rad[q]; q = onward(q), r *= 0.87f) rad[q] = r;
        }
    }

    /** Where the limb goes on from node q: to the one that feeds most; -1: nowhere. */
    private int onward(int q) {
        int next = -1;
        for (int j = q + 1; j < n; j++) if (parent[j] == q && role[j] == LIMB && !dead[j] && (next < 0 || pipe[j] > pipe[next])) next = j;
        return next;
    }

    /** Stems of one stool that touch: only one of them can be wider than a block there. */
    private void apart() {
        for (int i = 1; i < n; i++) {
            if (role[i] != TRUNK || dead[i] || rad[i] <= Wood.MAX_BRANCH) continue;
            for (int j = 0; j < i; j++) {
                if (role[j] != TRUNK || dead[j] || rad[j] <= Wood.MAX_BRANCH || parent[i] == j || Math.abs(ny[i] - ny[j]) > 1
                        || Math.abs(nx[i] - nx[j]) > 1 || Math.abs(nz[i] - nz[j]) > 1) continue;
                rad[i] = Math.max(had[i], Wood.MAX_BRANCH);
                break;
            }
        }
    }

    /**
     * The roots that show at the foot. On good soil they swell from the trunk and are under the ground within one or
     * two widths of it. Old trees of kinds with shallow roots (beech, fig), trees on rock and those whose bank is
     * washed out show them further, following the ground.
     */
    private void roots() {
        int count = Math.round(form.roots * Math.min(1f, trunkRadius / 6f));
        if (trunkRadius < 4f || n == 0) return;
        float grown = Math.min(1f, height / Math.max(1f, form.heightMid()));
        float shows = Math.max(bared, form.flag("surface") * grown * grown);
        double turn = 2 * Math.PI * rnd(8, 0, 0);
        for (int r = 0; r < count; r++) {
            double a = turn + 2 * Math.PI * (r + 0.5 * (rnd(9, r, 0) - 0.5)) / count;
            float cx = (float) StrictMath.cos(a), cz = (float) StrictMath.sin(a);
            // the side where the ground falls away
            int far = site.ground(Math.round(cx * 2.4f), Math.round(cz * 2.4f));
            float open = Math.max(shows, far <= -1 && far > -4 ? 0.55f : 0f);
            if (open < 0.2f && count > 2 && rnd(9, r, 1) < 0.25f) continue;
            // a big trunk swells into the ground all round; single roots beside it show only where the soil is gone
            if (trunkRadius > 14f && open < 0.5f) continue;
            float len = trunkRadius / 16f + Math.max(0.6f, Math.min(1.7f, trunkRadius / 8f) * (0.35f + 0.6f * rnd(10, r, 0)))
                    + open * form.rootLength * (0.5f + 0.8f * rnd(10, r, 1)) * Math.min(1.6f, trunkRadius / 9f);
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
                if (Math.abs(y - ny[from]) > 1 || !site.soil(gx, gz)) break;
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

    /** The plates (buttresses) and stilts that carry tall trees on shallow or soft ground, and the knees of swamp cypresses. */
    private void props() {
        float full = Math.max(1f, form.heightMid()), grown = Math.min(1f, height / full);
        int plates = Math.round(form.roots * Math.min(1f, 1.4f * grown)), high = Math.round(form.buttress * grown);
        double turn = 2 * Math.PI * rnd(8, 0, 0);
        int in = Math.max(0, Math.round((Wood.coreRadius(trunkRadius) - 5) / 16f));
        for (int r = 0; r < plates && high >= 2; r++) {
            double a = turn + 2 * Math.PI * (r + 0.5 * (rnd(9, r, 0) - 0.5)) / plates;
            float cx = (float) StrictMath.cos(a), cz = (float) StrictMath.sin(a), m = Math.max(Math.abs(cx), Math.abs(cz));
            int h = Math.max(2, Math.round(high * (0.75f + 0.5f * rnd(10, r, 0))));
            // slanting ribs side by side make the plate: each runs up into the trunk
            for (int top = h; top > 0; top -= form.flag("stilts") > 0 ? 99 : 1) {
                int from = trunkAt(top);
                if (from < 0 || dead[from]) continue;
                float thick = Math.min(4.4f, 2.6f + trunkRadius * 0.16f) - (top < h ? 1.4f : 0f);
                for (int s = 1; ; s++) {
                    int gx = nx[trunkAt(0)] + Math.round(cx / m * (s + in)), gz = nz[trunkAt(0)] + Math.round(cz / m * (s + in));
                    int y = top - s, g = site.ground(gx, gz);
                    if (s == 1) {
                        // inside the trunk: the first cell lies outside its rim
                        from = through(from, gx, top - 1, gz);
                        if (from < 0) break;
                    } else {
                        if (y < g) break;
                        if (Dirs.of(nx[from] - gx, ny[from] - y, nz[from] - gz) < 0) break;
                        int there = inside(gx, y, gz) ? grid[cell(gx, y, gz)] : 0;
                        int q = there != 0 ? parent[there - 1] == from ? there - 1 : -1 : add(gx, y, gz, from, ROOT);
                        if (q < 0) break;
                        from = q;
                    }
                    if (role[from] == ROOT) {
                        dead[from] = false;
                        rad[from] = Math.max(had[from], form.flag("stilts") > 0 ? Math.max(2f, thick * 0.6f) : thick);
                    }
                }
            }
        }
        int knees = Math.round(form.flag("knees") * grown * grown);
        for (int k = 0; k < knees; k++) {
            double a = turn + k * 2.399963;
            float d = 2.2f + trunkRadius / 16f + 3.5f * rnd(k, 1, 720);
            int gx = Math.round(d * (float) StrictMath.cos(a)), gz = Math.round(d * (float) StrictMath.sin(a)), g = site.ground(gx, gz);
            if (Math.abs(g) > 1) continue;
            int from = -1, tall = 1 + (rnd(k, 2, 720) < 0.35f ? 1 : 0);
            for (int y = 0; y < tall; y++) {
                int q = add(gx, g + y, gz, from, ROOT);
                if (q < 0) break;
                dead[q] = false;
                rad[q] = 2.6f + 1.8f * rnd(k, 3, 720) - y;
                from = q;
            }
        }
    }

    /** The first cell of a rib beyond the rim of the trunk, hung on the trunk's middle. */
    private int through(int core, int gx, int y, int gz) {
        int x = nx[core], z = nz[core], cy = ny[core], from = core;
        for (int k = 0; k < 4; k++) {
            int sx = Integer.signum(gx - x), sz = Integer.signum(gz - z);
            if ((sx | sz) == 0) return from;
            x += sx;
            z += sz;
            if (cy > y) cy--;
            int there = inside(x, cy, z) ? grid[cell(x, cy, z)] : -1;
            if (there < 0) return -1;
            int q = there != 0 ? parent[there - 1] == from ? there - 1 : -1 : add(x, cy, z, from, ROOT);
            if (q < 0) return -1;
            from = q;
            dead[q] = false;
            rad[q] = Math.max(had[q], 4f);
        }
        return from;
    }

    // ------------------------------------------------------------------ forking stems and cacti

    /** Height of the first fork: the same at every age. */
    private float fork() {
        return Math.max(1f, form.heightMid() * form.baseOpen * (0.8f + 0.4f * rnd(1, 1, 700)));
    }

    /** A step along a line that is the same at every age: the cell that is there already, or a new one. */
    private int walk(int from, int x, int y, int z) {
        if (!inside(x, y, z)) return -1;
        int there = grid[cell(x, y, z)];
        if (there != 0) return parent[there - 1] == from ? there - 1 : -1;
        if (budget <= 0 || site.light(x, y, z) < minLight * 0.7f) return -1;
        budget--;
        return add(x, y, z, from, LIMB);
    }

    private int budget;

    /**
     * Leeuwenberg's model: the shoot ends in a rosette, flowers, and two or three equal shoots go on from under it, each
     * to the next flowering (dragon trees, Joshua trees, giant groundsels).
     */
    private void forked() {
        float at = fork();
        trunk(Math.min(at, height - 1f));
        if (n == 0 || height - 1f < at) return;
        int t = 0;
        for (int i = 0; i < n; i++) if (role[i] == TRUNK && ny[i] >= ny[t]) t = i;
        budget = limit >= 99 ? 2000 : 24 * limit;
        arms(t, 0, 1, 2 * Math.PI * rnd(5, 0, 0));
    }

    private void arms(int t, int gen, int id, double az) {
        int gens = form.flag("gens") > 0 ? (int) form.flag("gens") : 4;
        if (gen >= gens || id > 2_000_000) return;
        int k = 2 + (rnd(id, 1, 701) < form.flag("three") + (gen == 0 ? 0.35f : 0f) ? 1 : 0);
        for (int b = 0; b < k; b++) {
            double a = gen == 0 ? az + 2 * Math.PI * (b + 0.3 * (rnd(id, b, 702) - 0.5)) / k
                    : az + (b - 0.5 * (k - 1)) * (k == 2 ? 1.75 : 1.5) * (0.7 + 0.6 * rnd(id, b, 703));
            float el = (float) Math.toRadians(lerp(form.tierAt0, form.tierAt1, gens < 2 ? 1f : gen / (gens - 1f)) + form.crooked * 90 * (rnd(id, b, 704) - 0.5f));
            float dx = (float) (StrictMath.cos(a) * StrictMath.cos(el)), dy = (float) StrictMath.sin(el), dz = (float) (StrictMath.sin(a) * StrictMath.cos(el));
            float m = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
            int len = Math.max(1, Math.round(form.spacing * (0.7f + 0.6f * rnd(id, b, 705)) * (1f - 0.08f * gen)));
            float x = nx[t], y = ny[t], z = nz[t];
            int from = t, s = 1;
            for (; s <= len; s++) {
                x += dx / m;
                y += dy / m;
                z += dz / m;
                if (Math.round(y) > height - 1f) break;
                int q = walk(from, Math.round(x), Math.round(y), Math.round(z));
                if (q < 0) break;
                from = q;
            }
            if (s > len) arms(from, gen + 1, id * 3 + b, a);
        }
    }

    /** Ribbed columns; from a certain height on arms bend out of them and grow up beside them. */
    private void cactus() {
        budget = limit >= 99 ? 2000 : 6 * limit;
        if (n == 0 && add(0, 0, 0, -1, TRUNK) < 0) return;
        double a0 = 2 * Math.PI * rnd(5, 0, 0);
        float full = form.heightMid();
        for (int s = 0; s < stems; s++) {
            double a = a0 + s * 2.399963;
            float d = s == 0 ? 0 : (0.75f + 0.55f * (float) Math.sqrt(s)) * (1f + form.splay * rnd(s, 1, 711));
            int x = Math.round(d * (float) StrictMath.cos(a)), z = Math.round(d * (float) StrictMath.sin(a)), y0 = s == 0 ? 0 : site.ground(x, z);
            float hs = height * (s == 0 ? 1f : 0.5f + 0.5f * rnd(s, 2, 711));
            if (Math.abs(y0) > 1) continue;
            int t = 0;
            if (s > 0) {
                int there = inside(x, y0, z) ? grid[cell(x, y0, z)] : 0;
                t = there != 0 ? there - 1 : add(x, y0, z, -1, TRUNK);
                if (t < 0) continue;
            }
            role[t] = TRUNK;
            for (int y = 1; y < Math.round(hs); y++) {
                int q = walk(t, x, y0 + y, z);
                if (q < 0) break;
                role[q] = TRUNK;
                t = q;
            }
            int arms = s > 0 ? 0 : Math.round(form.flag("arms") * (0.3f + 1.4f * rnd(1, 3, 711)));
            for (int k = 0; k < arms; k++) {
                float ya = full * (0.27f + 0.24f * rnd(k, 4, 711));
                if (height < ya + 2.2f + 1.1f * k) continue;
                double b = a0 + k * 2.399963 + 0.6 * rnd(k, 5, 711);
                int ex = Math.round((float) StrictMath.cos(b)), ez = Math.round((float) StrictMath.sin(b)), y = Math.round(ya);
                int from = trunkAt(y);
                if (from < 0) continue;
                boolean wide = rnd(k, 6, 711) < 0.45f;
                from = walk(from, ex, y, ez);
                if (from >= 0 && wide) from = walk(from, 2 * ex, ++y, 2 * ez);
                float to = ya + (height - ya) * (0.5f + 0.45f * rnd(k, 7, 711));
                while (from >= 0 && ++y < to) from = walk(from, wide ? 2 * ex : ex, y, wide ? 2 * ez : ez);
            }
        }
    }

    /** Wood without leaf blocks: rosettes at the ends of forked stems, nothing on cacti. */
    private void bare(boolean leafy) {
        for (int i = 0; i < leafCount; i++) leaf[leafCells[i]] = 0;
        leafCount = 0;
        for (int i = n - 1; i >= 0; i--) tips[i] = 0;
        for (int i = 0; i < n; i++) dead[i] = false;
        boolean cactus = form.arch == TreeForm.Arch.CACTUS;
        if (cactus) {
            float r = Math.min(8f, form.trunk * (0.6f + 0.4f * Math.min(1f, height / Math.max(1f, 0.5f * form.heightMid()))));
            for (int i = 0; i < n; i++) if (role[i] != ROOT) rad[i] = Math.max(had[i], role[i] == TRUNK ? r : r * 0.82f);
        } else {
            thicken();
            // equal arms, each a little thinner than what it grew from
            float least = Math.max(form.minWood, form.flag("arm") > 0 ? form.flag("arm") : 3f);
            float fork = form.flag("thin") > 0 ? form.flag("thin") : 0.84f;
            for (int i = 0; i < n; i++) {
                if (role[i] != LIMB) continue;
                int p = parent[i], k = 0;
                for (int j = i > 40 ? p + 1 : 0; j < n; j++) if (parent[j] == p && role[j] != ROOT) k++;
                rad[i] = Math.max(had[i], Math.max(Math.min(least, rad[p]), Math.min(Wood.MAX_BRANCH, rad[p]) * (k > 1 ? fork : 0.985f)));
            }
            props();
            roots();
        }
        boolean[] ends = new boolean[n];
        java.util.Arrays.fill(ends, true);
        for (int i = 0; i < n; i++) if (parent[i] >= 0 && role[i] != ROOT) ends[parent[i]] = false;
        if (leafy && !cactus) shaded(ends);
        write(leafy);
        CrownKind kind = CrownKind.of(form.crown);
        if (!leafy || cactus || kind == null) return;
        float full = form.heightMid();
        int size = height < 0.12f * full ? 0 : height < 0.22f * full ? 1 : height < 0.4f * full ? 2 : 3;
        for (int i = 0; i < n && crownCount < kx.length; i++) {
            if (role[i] == ROOT || !ends[i] || dead[i]) continue;
            int x = nx[i], y = ny[i] + 1, z = nz[i];
            int above = inside(x, y, z) ? grid[cell(x, y, z)] : 0;
            if (!inside(x, y, z) || above != 0 && !dead[above - 1] || !site.free(x, y, z)) continue;
            kx[crownCount] = (byte) x;
            ky[crownCount] = (byte) y;
            kz[crownCount] = (byte) z;
            ks[crownCount++] = (byte) size;
        }
    }

    /** An arm that ends under another one has no light for a rosette of its own: it falls, back to the next fork. */
    private void shaded(boolean[] ends) {
        for (int i = n - 1; i >= 0; i--) {
            if (!ends[i] || role[i] != LIMB) continue;
            int x = nx[i], y = ny[i] + 1, z = nz[i];
            if (!inside(x, y, z)) continue;
            int o = grid[cell(x, y, z)] - 1;
            if (o < 0 || dead[o]) continue;
            dead[i] = true;
            int p = parent[i];
            boolean last = p >= 0;
            for (int j = p + 1; j < n && last; j++) last = parent[j] != p || dead[j] || role[j] == ROOT;
            if (last) ends[p] = true;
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
            stem(x, z, x, y, z, lx, lz, Math.max(2f, full * share - over), hs - over, r, form.flag("fork") > 0 ? (int) form.flag("fork") : 0, s * 8, size, leafy);
        }
    }

    private boolean blocked;

    /** One stem or arm from (x0, y0, z0), on the piece that ends at (bx, bz): {@code h} blocks high now, {@code full} one day, leaning over by (lx, lz) in all. */
    private void stem(float bx, float bz, float x0, int y0, float z0, float lx, float lz, float full, float h, float r, int forks, int id, int size, boolean leafy) {
        int cells = form.hHi < 2f ? 0 : Math.round(h);
        int part = forks > 0 ? Math.max(2, Math.round(full * (0.42f + 0.12f * rnd(id, 4, 601)))) : 999;
        int px = Math.round(bx), pz = Math.round(bz), top = -1;
        float x = bx, z = bz;
        for (int i = 0; i < Math.min(cells, part); i++) {
            float t = Math.min(1f, (i + 0.5f) / full);
            float bend = t * (2f - t);
            float k = form.crooked * Math.min(1f, i / 3f);
            float nx1 = x0 + lx * bend + k * wave(i / 6f, 610 + id), nz1 = z0 + lz * bend + k * wave(i / 6f, 650 + id);
            // never further aside than Wood.joined looks for the piece below
            float dx = nx1 - x, dz = nz1 - z, aside = Math.max(1f, (float) Math.sqrt(dx * dx + dz * dz) / 0.78f);
            x += dx / aside;
            z += dz / aside;
            int cx = Math.round(x), cz = Math.round(z);
            boolean foot = i == 0 && y0 <= 2 && forks == (int) form.flag("fork");
            // it stands where it leans to, which may be the next step of a slope
            if (foot && (cx | cz) != 0 && Math.abs(site.ground(cx, cz)) <= 2) y0 = site.ground(cx, cz);
            int y = y0 + i;
            if (!inside(cx, y + 1, cz) || !site.free(cx, y, cz)) {
                blocked = true;
                break;
            }
            int dir = foot ? Dirs.DOWN : Dirs.of(px - cx, -1, pz - cz);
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
                float cx = (float) StrictMath.cos(a), cz = (float) StrictMath.sin(a);
                // the arms part at once, into cells of their own
                stem(x, z, x + 0.75f * cx, top + 1, z + 0.75f * cz, o * cx, o * cz, rest, h - part, r * 0.86f, forks - 1, id * 2 + 101 + k, size, leafy);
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

    /**
     * What is left of a dead tree: the finest twigs fall first, then branch after branch snaps off and leaves a stub, and
     * the top breaks (the decay classes of standing dead wood of Maser and others 1979).
     */
    private void rot() {
        float finest = 4.5f * decay, snap = decay <= 0f ? 0f : 0.02f + 0.16f * decay * decay;
        for (int i = 1; i < n; i++) {
            if (dead[i]) continue;
            int p = parent[i];
            if (p >= 0 && dead[p]) dead[i] = true;
            else if (role[i] == TRUNK) dead[i] = ny[i] > broken || rad[i] < 0.6f * finest;
            else dead[i] = rad[i] < finest * (0.4f + 0.8f * rnd(i, 7, 734)) || ny[i] > broken || rnd(i, nx[i] * 64 + nz[i], 733) < snap;
            // where a stem ends in a fork at least the stub of its thickest limb stays, or the stem would seem to bend there
            if (dead[i] && role[i] == LIMB && ny[i] <= broken && p >= 0 && !dead[p] && role[p] == TRUNK && stemAbove(p) == i) dead[i] = false;
        }
        // A broken stem is the lower part of the living one and as straight as that was: it breaks where its last cells and
        // the first lost one stand in one line, not at a bend.
        for (int i = n - 1; i > 0; i--) {
            int c = role[i] == TRUNK && !dead[i] ? stemAbove(i) : -1;
            if (c < 0 || !dead[c]) continue;
            int best = i, bestRun = 0;
            for (int at = i, up = c; at > 0 && parent[at] >= 0 && ny[at] >= 0.65f * ny[i]; up = at, at = parent[at]) {
                int run = straight(up, at);
                if (run <= bestRun) continue;
                bestRun = run;
                best = at;
                if (run >= 4) break;
            }
            for (int at = i; at != best; at = parent[at]) dead[at] = true;
            // crooked all the way down: it breaks further up instead
            for (int at = c, up = stemAbove(c); bestRun == 0 && at >= 0; at = up, up = at < 0 ? -1 : stemAbove(at)) {
                dead[at] = false;
                best = at;
                if (up >= 0) bestRun = straight(up, at);
            }
            // no limb takes the place of the lost top
            for (int k = best + 1; k < n; k++) if (parent[k] == best && role[k] != TRUNK) dead[k] = true;
        }
        for (int i = 1; i < n; i++) if (parent[i] >= 0 && dead[parent[i]]) dead[i] = true;
        // the stub that ends a forked stem breaks where it runs straight, too
        for (int i = 1; i < n; i++) {
            if (dead[i] || role[i] != LIMB || role[parent[i]] != TRUNK || stemAbove(parent[i]) != i) continue;
            for (int at = i, up = stemAbove(i); up >= 0; at = up, up = stemAbove(up)) {
                if (dead[up] && straight(up, at) > 0) break;
                dead[up] = false;
            }
        }
    }

    /** How many steps down the stem goes on just as from {@code up} to {@code at}, at most 4; 0 also where a thick trunk leans. */
    private int straight(int up, int at) {
        int dx = nx[up] - nx[at], dy = ny[up] - ny[at], dz = nz[up] - nz[at];
        // a trunk is drawn through the middles of four layers
        boolean thick = rad[at] > Wood.MAX_BRANCH;
        if (thick) {
            int next = stemAbove(up);
            if ((dx | dz) != 0 || next >= 0 && (nx[next] != nx[up] || nz[next] != nz[up])) return 0;
        }
        int run = 0;
        for (int p = parent[at]; run < 4 && p >= 0 && nx[at] - nx[p] == dx && ny[at] - ny[p] == dy && nz[at] - nz[p] == dz; at = p, p = parent[p]) run++;
        return thick && run < 2 ? 0 : run;
    }

    /** The cell that carries this one on as {@link BranchMesh} draws it: the thickest, then the straightest; -1: none. */
    private int stemAbove(int i) {
        int best = -1, p = parent[i];
        float most = -1f;
        for (int c = i + 1; c < n; c++) {
            if (parent[c] != i || role[c] == ROOT) continue;
            int dx = nx[c] - nx[i], dy = ny[c] - ny[i], dz = nz[c] - nz[i], r = Math.max(1, Math.min(Wood.MAX_BRANCH, Math.round(rad[c])));
            float straight = p < 0 ? 0f : (dx * (nx[i] - nx[p]) + dy * (ny[i] - ny[p]) + dz * (nz[i] - nz[p])) / (float) Math.sqrt((dx * dx + dy * dy + dz * dz)
                    * (float) Math.max(1, sq(nx[i] - nx[p]) + sq(ny[i] - ny[p]) + sq(nz[i] - nz[p])));
            // of equals the first direction
            float score = Wood.BRANCH_RADII[Wood.branchClass(r)] * 4 + straight + 2f - 1e-4f * Dirs.of(dx, dy, dz);
            if (role[c] == TRUNK && rad[c] > Wood.MAX_BRANCH + 0.8f) score += 100f;
            if (score > most) {
                most = score;
                best = c;
            }
        }
        return best;
    }

    private void write(boolean leafy) {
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
                        int o = grid[cc] - 1;
                        if (o >= 0 && role[o] == TRUNK && !dead[o] && rad[o] > Wood.MAX_BRANCH + 0.8f) continue;
                        if (leaf[cc] == 2) continue;
                        leaf[cc] = 2;
                        put(x + dx, y, z + dz, Wood.shell(-dx, -dz, 0));
                    }
                }
            }
        }
        // wood that shows hangs on wood that shows
        for (int i = n - 1; i >= 0; i--) hidden[i] = leafy && !dead[i] && (Math.round(rad[i]) < form.minWood && role[i] == LIMB || shoot1(i) || cut[i]);
        for (int i = n - 1; i >= 0; i--) if (!dead[i] && !hidden[i] && parent[i] >= 0) hidden[parent[i]] = false;
        for (int i = 0; i < n; i++) {
            if (dead[i]) continue;
            int x = nx[i], y = ny[i], z = nz[i], c = cell(x, y, z);
            if (leaf[c] == 2) {   // inside the trunk
                hidden[i] = true;
                continue;
            }
            int r = Math.max(1, Math.min(Wood.MAX_BRANCH, Math.round(rad[i])));
            if (hidden[i]) continue;
            r = Wood.BRANCH_RADII[Wood.branchClass(r)];
            leaf[c] = 2;
            int p = parent[i];
            int dir = p < 0 ? Dirs.DOWN : Dirs.of(nx[p] - x, ny[p] - y, nz[p] - z);
            put(x, y, z, Wood.branch(dir, r, 0));
        }
        hollow(distances());
        // those too far from the wood go first: nothing may lean on them
        for (int i = 0; i < leafCount; i++) {
            int c = leafCells[i];
            if (leaf[c] != 2 && (leaf[c] < 3 || leaf[c] > 8)) leaf[c] = 0;
        }
        // a chimney goes from its top down, until it is level with the crown
        for (int i = 0; form.arch != TreeForm.Arch.LEADER && !mono() && i < leafCount; i++) {
            for (int c = leafCells[i]; c >= 0 && leaf[c] > 2 && lone(c); c -= W * W) leaf[c] = 0;
        }
        if (leafy && leafCount > 0) {
            forget();
            close(0, true);
            close(1, true);
            cover();
        }
        for (int i = 0; i < leafCount; i++) {
            int c = leafCells[i];
            int d = leaf[c] - 2;
            if (d < 1) continue;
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

    /**
     * The last of all: an end of a limb that shows and has lost its leaves on the way gets one where it points to. Where there is
     * no room for one, at a wall or before another limb, the end is taken off again, and what bore it may be the next.
     */
    private void cover() {
        for (int i = 0; i < n; i++) drop[i] = false;
        for (int i = 0; i < n; i++) if (!dead[i] && !hidden[i] && parent[i] >= 0) drop[parent[i]] = true;
        for (int i = n - 1; i >= 0; i--) {   // (what a limb bears comes after it)
            int p = parent[i];
            if (p < 0 || dead[i] || hidden[i] || drop[i] || role[i] == ROOT || ny[i] < 2) continue;
            boolean bare = true;
            for (int k = 0; k < 27 && bare; k++) {
                int x = nx[i] + k % 3 - 1, y = ny[i] + k / 9 - 1, z = nz[i] + k / 3 % 3 - 1;
                bare = !(touches(i, p, k) && inside(x, y, z) && leaf[cell(x, y, z)] > 2);
            }
            for (int d = 0; d < 3 && bare; d++) {
                int x = nx[i] + (d == 0 ? nx[i] - nx[p] : 0), y = ny[i] + (d == 2 ? ny[i] - ny[p] : 0), z = nz[i] + (d == 1 ? nz[i] - nz[p] : 0);
                if (x == nx[i] && y == ny[i] && z == nz[i] || !inside(x, y, z) || leafCount >= leafCells.length || !site.free(x, y, z) || y < site.ground(x, z)) continue;
                int c = cell(x, y, z);
                if (leaf[c] != 0) continue;
                leaf[c] = 3;
                leafCells[leafCount++] = c;
                bare = false;
            }
            if (!bare || role[i] != LIMB && ny[i] > ny[p]) continue;   // (of a stem only a piece that lies)
            hidden[i] = true;
            leaf[cell(nx[i], ny[i], nz[i])] = 0;
            for (int k = 0, m = 0, all = woodCount; k < all; k++) {
                if (wx[k] == nx[i] && wy[k] == ny[i] && wz[k] == nz[i]) {
                    woodCount--;
                    continue;
                }
                wx[m] = wx[k];
                wy[m] = wy[k];
                wz[m] = wz[k];
                w[m++] = w[k];
            }
            drop[p] = false;
            for (int j = p + 1; j < n && !drop[p]; j++) drop[p] = parent[j] == p && !dead[j] && !hidden[j];
        }
        // no block of leaves by itself: it gets up to three beside it and makes a tuft
        for (int i = 0, m = leafCount; i < m; i++) {
            int c = leafCells[i], x = c % W - RX, z = c / W % W - RX, y = c / (W * W) + Y0;
            if (leaf[c] < 3 || leaf[c] > 8 || y < 1) continue;
            boolean lone = true;
            for (int k = 0; k < 27 && lone; k++) {
                int ax = x + k % 3 - 1, ay = y + k / 9 - 1, az = z + k / 3 % 3 - 1;
                lone = k == 13 || !inside(ax, ay, az) || leaf[cell(ax, ay, az)] < 3;
            }
            if (!lone) continue;
            if (leaf[c] == 8) {
                leaf[c] = 0;   // the last one that lives so far from the wood
                continue;
            }
            beside(c, 3);
        }
        // and none on top of the crown by itself, like a chimney: it goes, or gets others beside it where wood under it would show
        if (form.arch == TreeForm.Arch.LEADER || mono()) return;
        for (int i = 0, m = leafCount; i < m; i++) {
            for (int c = leafCells[i]; c >= 0 && leaf[c] > 2 && lone(c); c -= W * W) {
                boolean holds = true;   // what is under it keeps a leaf face to face without it
                for (int d = 0; d < 4 && holds; d++) holds = leaf[c - W * W + SIX[d]] < 2;
                for (int k = 0; k < 18 && !holds; k++) holds = leaf[c + k % 3 - 1 + (k / 3 % 3 - 1) * W - k / 9 * W * W] == 2;
                if (holds) {
                    beside(c, 2);
                    break;
                }
                leaf[c] = 0;
            }
        }
    }

    /** Puts up to so many leaves round one, in its layer. */
    private void beside(int c, int most) {
        int x = c % W - RX, z = c / W % W - RX, y = c / (W * W) + Y0;
        if (leaf[c] >= 8) return;
        for (int d = 0, turn = (int) (4 * rnd(x + 50 * y, z, 413)); d < 4 && most > 0; d++) {
            int s = d + turn & 3, ax = x + (s == 0 ? 1 : s == 1 ? -1 : 0), az = z + (s == 2 ? 1 : s == 3 ? -1 : 0);
            if (!inside(ax, y, az) || leafCount >= leafCells.length || leaf[cell(ax, y, az)] != 0 || !site.free(ax, y, az) || y < site.ground(ax, az)) continue;
            leaf[cell(ax, y, az)] = (byte) (leaf[c] + 1);
            leafCells[leafCount++] = cell(ax, y, az);
            most--;
        }
    }

    /**
     * The shaded heart of a crown bears no leaves: those that have leaves or wood on all six sides are left out. Nobody
     * sees them from outside, and each would cost six faces to draw. Those that other leaves need as their way to the
     * wood stay. Call it after {@link #distances}.
     */
    private void hollow(int count) {
        int[] step = {1, -1, W, -W, W * W, -W * W};
        // the buried ones carry their distance with a minus sign
        for (int i = 0; i < count; i++) {
            int c = queue[i];
            boolean buried = true;
            for (int s : step) {
                int q = c + s;
                if (q < 0 || q >= leaf.length || leaf[q] == 0 || leaf[q] == 1) {
                    buried = false;
                    break;
                }
            }
            if (buried) leaf[c] = (byte) -leaf[c];
        }
        // from the outermost inwards: a leaf that stays keeps one neighbour that is a step nearer to the wood
        for (int i = count - 1; i >= 0; i--) {
            int c = queue[i], d = leaf[c] - 1, way = -1;
            if (d < 3) continue;
            for (int s : step) {
                int q = c + s;
                if (q < 0 || q >= leaf.length) continue;
                if (leaf[q] == d) {
                    way = -1;
                    break;
                }
                if (leaf[q] == -d && way < 0) way = q;
            }
            if (way >= 0) leaf[way] = (byte) d;
        }
        for (int i = 0; i < count; i++) if (leaf[queue[i]] < 0) leaf[queue[i]] = 0;
    }

    private final int[] queue = new int[24000];

    /** Steps from the wood through the leaves, as the game counts them for leaf decay; stored as 2 + steps. Returns how many it reached; {@code queue} holds them, the nearest first. */
    private int distances() {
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
        return tail;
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
