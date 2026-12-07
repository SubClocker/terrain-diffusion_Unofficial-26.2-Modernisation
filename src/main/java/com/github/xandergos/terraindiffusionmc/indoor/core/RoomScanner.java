package com.github.xandergos.terraindiffusionmc.indoor.core;

import java.util.Arrays;

/**
 * Finds the room around a cell and measures its shell (pure; one instance per thread, it reuses its buffers).
 *
 * <p>A flood fill of passable cells from the start: it gives up (outdoors) when it reaches a cell open to the sky, an
 * unloaded chunk, more than {@code maxCells} cells or a cell more than 16 blocks sideways or 8 up or down from the
 * start. Otherwise every face between a room cell and a solid block is a shell face:
 * <ul>
 *   <li>a block with room air on both sides along some axis (a furnace, a pillar or a thin partition in the room) is
 *       inside: it adds half its heat capacity and its heat, no conduction;</li>
 *   <li>a face whose second block is natural ground below the outdoor surface couples to the ground at that depth;</li>
 *   <li>any other face conducts to the outdoor air through its block and, when that is solid too, the block behind it
 *       (two layers at most), plus the leakage of doors and gaps; sunlit glass lets the sun in.</li>
 * </ul>
 */
public final class RoomScanner {
    /** Surface resistances (m²K/W): inside and outside air films, the inside film alone, the soil beyond a buried face. */
    public static final float R_SURF = 0.17f, R_SURF_IN = 0.13f, R_SOIL = 0.5f;
    /** Infiltration per air cell and air change per hour (W/K), air heat capacity per cell (J/K), water's (J/K). */
    public static final float AIR_K = 0.335f, AIR_C = 1200f, WATER_C = 20000f;
    /** Half sizes of the search box (blocks). */
    public static final int HX = 16, HY = 8, HZ = 16;
    /** Sky light at which glass counts as sunlit. */
    public static final int SUNLIT = 13;

    /** Why a place is not in a room. */
    public enum Outdoors { SKY, TOO_BIG, UNLOADED, NOT_PASSABLE }

    /** A room, or why there is none. */
    public record Result(RoomShell shell, Outdoors outdoors) {
        public boolean indoors() {
            return shell != null;
        }
    }

    private static final int M = 4;
    private static final int NX = 2 * HX + 1 + 2 * M, NY = 2 * HY + 1 + 2 * M, NZ = 2 * HZ + 1 + 2 * M;
    private static final int[] DX = {0, 0, 0, 0, -1, 1}, DY = {-1, 1, 0, 0, 0, 0}, DZ = {0, 0, -1, 1, 0, 0};
    /** Direction index (DX order) to solar side index (N, E, S, W). */
    private static final int[] SIDE = {-1, -1, 0, 2, 3, 1};
    private static final int DOWN = 0, UP = 1;

    private final int[] visit = new int[NX * NY * NZ];
    private final int[] b1Mark = new int[NX * NY * NZ];
    private final int[] b1Inside = new int[NX * NY * NZ];
    private final int[] stateStamp = new int[NX * NY * NZ];
    private final int[] stateCache = new int[NX * NY * NZ];
    private int gen;
    private int[] queue = new int[256];
    private int ox, oy, oz;
    private ThermalGrid grid;

    public Result scan(ThermalGrid grid, ThermalProps p, int sx, int sy, int sz, int maxCells) {
        this.grid = grid;
        try {
            return scan0(p, sx, sy, sz, maxCells);
        } finally {
            this.grid = null;
        }
    }

    private Result scan0(ThermalProps p, int sx, int sy, int sz, int maxCells) {
        if (++gen == Integer.MAX_VALUE) {
            Arrays.fill(visit, 0);
            Arrays.fill(b1Mark, 0);
            Arrays.fill(b1Inside, 0);
            Arrays.fill(stateStamp, 0);
            gen = 1;
        }
        ox = sx - HX - M;
        oy = sy - HY - M;
        oz = sz - HZ - M;
        int s0 = state(sx, sy, sz);
        if (s0 < 0) return new Result(null, Outdoors.UNLOADED);
        if (!p.passable(s0)) return new Result(null, Outdoors.NOT_PASSABLE);
        int top0 = grid.skyTop(sx, sz);
        if (top0 != Integer.MIN_VALUE && sy >= top0) return new Result(null, Outdoors.SKY);
        if (queue.length < maxCells + 1) queue = new int[maxCells + 1];

        // flood fill
        int n = 0, head = 0;
        int i0 = idx(sx, sy, sz);
        visit[i0] = gen;
        queue[n++] = i0;
        while (head < n) {
            int ci = queue[head++];
            int x = xOf(ci), y = yOf(ci), z = zOf(ci);
            int top = grid.skyTop(x, z);
            if (top != Integer.MIN_VALUE && y >= top) return new Result(null, Outdoors.SKY);
            for (int d = 0; d < 6; d++) {
                int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
                if (Math.abs(nx - sx) > HX || Math.abs(ny - sy) > HY || Math.abs(nz - sz) > HZ) {
                    // a passable cell beyond the box: the space goes on
                    int s = grid.state(nx, ny, nz);
                    if (s < 0) return new Result(null, Outdoors.UNLOADED);
                    if (p.passable(s)) return new Result(null, Outdoors.TOO_BIG);
                    continue;
                }
                int ni = idx(nx, ny, nz);
                if (visit[ni] == gen) continue;
                int s = state(nx, ny, nz);
                if (s < 0) return new Result(null, Outdoors.UNLOADED);
                if (!p.passable(s)) continue;
                if (n >= maxCells) return new Result(null, Outdoors.TOO_BIG);
                visit[ni] = gen;
                queue[n++] = ni;
            }
        }

        // the box, the middle cell, the outdoor surface
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        long[] cells = new long[n];
        for (int k = 0; k < n; k++) {
            int ci = queue[k];
            int x = xOf(ci), y = yOf(ci), z = zOf(ci);
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
            maxZ = Math.max(maxZ, z);
            cells[k] = RoomShell.pack(x, y, z);
        }
        Arrays.sort(cells);
        double cx = (minX + maxX) / 2.0, cy = (minY + maxY) / 2.0, cz = (minZ + maxZ) / 2.0;
        int rep = queue[0];
        double best = Double.MAX_VALUE;
        for (int k = 0; k < n; k++) {
            int ci = queue[k];
            double dd = sq(xOf(ci) - cx) + sq(yOf(ci) - cy) + sq(zOf(ci) - cz);
            if (dd < best) {
                best = dd;
                rep = ci;
            }
        }
        int ysurf = surface(minX, minY, minZ, maxX, maxZ);

        // the shell
        double ua = 0, leak = 0, c = 0, q = 0, solarUp = 0;
        double[] solarSide = new double[4];
        double[] gBins = new double[RoomShell.BIN_DEPTH.length];
        int airFaces = 0, groundFaces = 0, interior = 0, floor = 0, glass = 0;
        for (int k = 0; k < n; k++) {
            int ci = queue[k];
            int x = xOf(ci), y = yOf(ci), z = zOf(ci);
            int sa = state(x, y, z);
            q += p.heat[sa];
            c += AIR_C + (p.has(sa, ThermalProps.WATER) ? WATER_C : 0f);
            for (int d = 0; d < 6; d++) {
                int x1 = x + DX[d], y1 = y + DY[d], z1 = z + DZ[d];
                int s1 = state(x1, y1, z1);
                if (s1 < 0 || p.passable(s1)) continue;
                int b1 = idx(x1, y1, z1);
                boolean first = b1Mark[b1] != gen;
                if (first) {
                    b1Mark[b1] = gen;
                    b1Inside[b1] = inside(x1, y1, z1) ? gen : 0;
                }
                int x2 = x1 + DX[d], y2 = y1 + DY[d], z2 = z1 + DZ[d];
                int x3 = x2 + DX[d], y3 = y2 + DY[d], z3 = z2 + DZ[d];
                if (b1Inside[b1] == gen) {
                    // inside the room: stores heat, gives heat, does not conduct to the outside
                    interior++;
                    if (first) {
                        c += 500.0 * p.mass[s1];
                        q += p.heat[s1];
                    }
                    continue;
                }
                if (first) {
                    c += 1000.0 * p.mass[s1];
                    q += p.heat[s1];
                }
                if (d == DOWN) floor++;
                float over = d == DOWN ? p.overlayR[sa] : 0f;
                int s2 = state(x2, y2, z2);
                if (s2 < 0) s2 = s1;   // beyond the loaded world: as the wall itself
                boolean solid2 = p.has(s2, ThermalProps.FULL) && !p.passable(s2);
                if (solid2 && p.has(s2, ThermalProps.GROUND) && y2 <= ysurf) {
                    double g = 1.0 / (R_SURF_IN + p.r[s1] + over + p.r[s2] + R_SOIL);
                    float depth = Math.max(0.5f, Math.min(12f, ysurf - y2 + 0.5f));
                    gBins[bin(depth)] += g;
                    // the ground behind a built floor or wall stores heat with it; behind natural ground it is the
                    // ground node itself (already in G)
                    if (!p.has(s1, ThermalProps.GROUND)) c += 500.0 * p.mass[s2];
                    groundFaces++;
                    continue;
                }
                double r = R_SURF + p.r[s1] + over + (solid2 ? p.r[s2] : 0f);
                ua += 1.0 / r;
                leak += p.leak[s1] * (p.passable(s2) ? 1f : 0.25f);
                if (solid2) c += 500.0 * p.mass[s2];
                airFaces++;
                if (p.has(s1, ThermalProps.GLASS) && d != DOWN) {
                    glass++;
                    int lx = x2, ly = y2, lz = z2;
                    if (d == UP && !p.passable(s2)) {
                        lx = x3;
                        ly = y3;
                        lz = z3;
                    }
                    if (grid.skyLight(lx, ly, lz) >= SUNLIT) {
                        if (d == UP) solarUp += p.solar[s1];
                        else solarSide[SIDE[d]] += p.solar[s1];
                    }
                }
            }
        }
        int total = airFaces + groundFaces;
        double ach = 0.1 + 0.5 * (total > 0 ? airFaces / (double) total : 1.0);
        double infil = AIR_K * n * ach;
        float[] side = new float[4];
        for (int k = 0; k < 4; k++) side[k] = (float) solarSide[k];
        float[] bins = new float[gBins.length];
        for (int k = 0; k < bins.length; k++) bins[k] = (float) gBins[k];
        RoomShell shell = new RoomShell(cells[0], cells, minX, minY, minZ, maxX, maxY, maxZ,
                xOf(rep), yOf(rep), zOf(rep), (float) ua, (float) leak, (float) infil, (float) c, (float) q,
                (float) solarUp, side, floor, glass, bins, ysurf, airFaces, groundFaces, interior);
        return new Result(shell, null);
    }

    /**
     * Whether a solid block stands inside the room: room air within two blocks on both sides of it along some axis (a
     * furnace on the floor, a pillar, a partition of at most two blocks between two parts of the room).
     */
    private boolean inside(int x, int y, int z) {
        for (int a = 0; a < 3; a++) {
            int ex = a == 0 ? 1 : 0, ey = a == 1 ? 1 : 0, ez = a == 2 ? 1 : 0;
            boolean minus = visit[idx(x - ex, y - ey, z - ez)] == gen || visit[idx(x - 2 * ex, y - 2 * ey, z - 2 * ez)] == gen;
            if (!minus) continue;
            if (visit[idx(x + ex, y + ey, z + ez)] == gen || visit[idx(x + 2 * ex, y + 2 * ey, z + 2 * ez)] == gen) return true;
        }
        return false;
    }

    /** Bin of a depth in {@link RoomShell#BIN_DEPTH}. */
    static int bin(float d) {
        if (d < 1f) return 0;
        if (d < 2f) return 1;
        if (d < 3.25f) return 2;
        if (d < 5f) return 3;
        if (d < 7.5f) return 4;
        return 5;
    }

    /** Median of the ground surface (top block y) at 8 points around the room's box, 3 blocks out. */
    private int surface(int minX, int minY, int minZ, int maxX, int maxZ) {
        int x0 = minX - 3, x1 = maxX + 3, z0 = minZ - 3, z1 = maxZ + 3, xm = (x0 + x1) >> 1, zm = (z0 + z1) >> 1;
        int[][] pts = {{x0, z0}, {xm, z0}, {x1, z0}, {x0, zm}, {x1, zm}, {x0, z1}, {xm, z1}, {x1, z1}};
        int[] h = new int[8];
        int k = 0;
        for (int[] pt : pts) {
            int t = grid.skyTop(pt[0], pt[1]);
            if (t != Integer.MIN_VALUE) h[k++] = t - 1;
        }
        if (k == 0) return minY - 1;
        Arrays.sort(h, 0, k);
        return h[k / 2];
    }

    private int state(int x, int y, int z) {
        int i = idx(x, y, z);
        if (stateStamp[i] == gen) return stateCache[i];
        int s = grid.state(x, y, z);
        stateStamp[i] = gen;
        stateCache[i] = s;
        return s;
    }

    private int idx(int x, int y, int z) {
        return ((x - ox) * NY + (y - oy)) * NZ + (z - oz);
    }

    private int xOf(int i) {
        return i / (NY * NZ) + ox;
    }

    private int yOf(int i) {
        return (i / NZ) % NY + oy;
    }

    private int zOf(int i) {
        return i % NZ + oz;
    }

    private static double sq(double v) {
        return v * v;
    }
}
