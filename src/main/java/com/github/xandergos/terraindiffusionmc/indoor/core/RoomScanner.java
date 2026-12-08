package com.github.xandergos.terraindiffusionmc.indoor.core;

import java.util.Arrays;
import java.util.HashMap;

/**
 * Finds the room around a cell and measures its shell (pure; one instance per thread, it reuses its buffers).
 *
 * <p>A flood fill of passable cells from the start: it gives up (outdoors) when it reaches a cell open to the sky, an
 * unloaded chunk, more than {@code maxCells} cells or a cell more than 16 blocks sideways or 8 up or down from the
 * start. Otherwise every face between a room cell and a solid block is a shell face, judged along the line of blocks
 * behind it up to the first passable cell:
 * <ul>
 *   <li>when that cell is the room's own air within four blocks (a furnace, a pillar or a thin partition in the room),
 *       the face is inside: its first block adds half its heat capacity and its heat, no conduction;</li>
 *   <li>a block with room air on both sides along some other axis (a stair or slab in the middle of a row, a furnace
 *       on the floor) is the room's furniture: it also adds half its heat capacity and its heat, and the face looks
 *       through it (three blocks at most) to the wall, floor or ceiling behind, with its resistance in series; a run
 *       of furniture with no shell within reach (a free-standing row, a tall stack) is inside like the first case;</li>
 *   <li>a face with enclosed air (passable, not this room's, not under the open sky) behind at most four blocks is a
 *       partition: conduction between two inside air films through every one of those blocks, plus their leaks, to
 *       that air (another room, the storey above or below, a cave). Furniture on either side and natural ground are
 *       layers like any other, so the face is the same seen from either side. Grouped by touching far cells
 *       ({@link RoomShell#partCells}), each group also keeps what it does when that air turns out to be outdoors (an
 *       outside face as below);</li>
 *   <li>otherwise a face whose second block is natural ground below the outdoor surface, or its third behind a second
 *       built one, couples to the ground at that depth;</li>
 *   <li>any other face conducts to the outdoor air through the furniture in front, its block and, when that is solid
 *       too, the block behind it (two layers at most), plus the leakage of doors and gaps; sunlit glass with nothing in
 *       front lets the sun in.</li>
 * </ul>
 * Cooling blocks ({@link ThermalProps#cools}) are registered when they stand in the room: a cold block (ice, snow) that
 * is inside or furniture (room air on three or more of its faces, or the room's own air behind it), a wet one (a water
 * cauldron, a wet sponge) wherever it faces the room, a snow layer or water source that is a cell of the room under its
 * air. Ice or snow in the shell (an igloo, an ice wall) only insulates.
 */
public final class RoomScanner {
    /** Surface resistances (m²K/W): inside and outside air films, the inside film alone, the soil beyond a buried face. */
    public static final float R_SURF = 0.17f, R_SURF_IN = 0.13f, R_SOIL = 0.5f;
    /** Infiltration per air cell and air change per hour (W/K), air heat capacity per cell (J/K), water's (J/K). */
    public static final float AIR_K = 0.335f, AIR_C = 1200f, WATER_C = 20000f;
    /** Half the largest room's extent (blocks): rooms up to 2·H + 1 wide or tall. */
    public static final int HX = 16, HY = 8, HZ = 16;
    /** Most cooling blocks of a room whose use (melting, drying) is tracked; the rest still cool. */
    public static final int MAX_COOL = 256;
    /** Most distinct sink temperatures of cold blocks in a room (more are merged into the last). */
    private static final int MAX_SINKS = 8;

    /** Why a place is not in a room. */
    public enum Outdoors { SKY, TOO_BIG, UNLOADED, NOT_PASSABLE }

    /**
     * A room, or why there is none. Outdoors (SKY, TOO_BIG) it also gives the cells the search went through and their
     * box (minX, minY, minZ, maxX, maxY, maxZ): every one of them is in the same open space, so the verdict holds for
     * all of them. For SKY, {@code path} is the way the search took from the start to the first cell under the open
     * sky (both included), for diagnostics: where the room's air gets out.
     */
    public record Result(RoomShell shell, Outdoors outdoors, long[] visited, int[] box, long[] path) {
        public Result(RoomShell shell, Outdoors outdoors) {
            this(shell, outdoors, null, null, null);
        }

        public Result(RoomShell shell, Outdoors outdoors, long[] visited, int[] box) {
            this(shell, outdoors, visited, box, null);
        }

        public boolean indoors() {
            return shell != null;
        }
    }

    /** Most blocks between a room and the air beyond that still make a partition. */
    private static final int MAX_LAYERS = 4;
    /** Most blocks of the room's own furniture a face looks through to the shell behind (the ray holds one more). */
    private static final int MAX_SKIP = MAX_LAYERS - 1;
    /** Margin of the work buffer around the largest room: a ray reads MAX_LAYERS + 1 cells beyond it. */
    private static final int M = MAX_LAYERS + 2;
    /** The work buffer: the room may reach twice the half size from the start in any direction. */
    private static final int NX = 4 * HX + 1 + 2 * M, NY = 4 * HY + 1 + 2 * M, NZ = 4 * HZ + 1 + 2 * M;
    private static final int[] DX = {0, 0, 0, 0, -1, 1}, DY = {-1, 1, 0, 0, 0, 0}, DZ = {0, 0, -1, 1, 0, 0};
    /** Direction index (DX order) to solar side index (N, E, S, W). */
    private static final int[] SIDE = {-1, -1, 0, 2, 3, 1};
    private static final int DOWN = 0, UP = 1;

    private final int[] visit = new int[NX * NY * NZ];
    /** Cache of {@link #inside}: computed this scan, and its value. */
    private final int[] insMark = new int[NX * NY * NZ];
    private final int[] insVal = new int[NX * NY * NZ];
    /** Blocks this scan has counted ({@link #count}), and how: their heat capacity's weight, whether their heat. */
    private final int[] counted = new int[NX * NY * NZ];
    private final int[] countedHow = new int[NX * NY * NZ];
    /** The states along a face's ray ({@link #ray}): 1 is the block next to the room's air. */
    private final int[] lay = new int[MAX_LAYERS + 2];
    private final int[] stateStamp = new int[NX * NY * NZ];
    private final int[] stateCache = new int[NX * NY * NZ];
    private int gen, stateGen;
    private int[] queue = new int[256];
    /** For each queued cell, the queue index of the cell it was reached from (-1: the start). */
    private int[] from = new int[256];
    private int ox, oy, oz;
    private ThermalGrid grid;
    private ThermalProps p;
    /** This pass goes through openings (open doors, trapdoors, gates). */
    private boolean throughOpenings;
    private boolean sawOpening;
    private int n;
    /**
     * Partition faces of this scan: far cell, conductance to the air there, and conduction, leak and vents when that air
     * is outdoors; then the groups.
     */
    private long[] partCell = new long[64];
    private double[][] partFace = new double[5][64];
    private int nPart;
    private long[] partCells;
    private float[] partU, partOutUa, partOutLeak, partOutVents, partOutVentsSide, partInfil;
    private static final long[] NO_CELLS = new long[0];
    private static final float[] NO_U = new float[0];
    private int bx0, by0, bz0, bx1, by1, bz1;
    /** Heat capacity, heat and (negative) cooling heat of the blocks counted by {@link #count}. */
    private double cAcc, qAcc, qcAcc;
    /** Cooling blocks registered this scan ({@link #cool}). */
    private final int[] coolMark = new int[NX * NY * NZ];
    private final long[] coolCell = new long[MAX_COOL];
    private final int[] coolSt = new int[MAX_COOL];
    private final float[] coolA = new float[MAX_COOL];
    private int nCool, nSink;
    private final float[] sinkTAcc = new float[MAX_SINKS];
    private final double[] sinkGAcc = new double[MAX_SINKS];
    private double wetAcc;

    public Result scan(ThermalGrid grid, ThermalProps p, int sx, int sy, int sz, int maxCells) {
        this.grid = grid;
        this.p = p;
        try {
            if (++stateGen == Integer.MAX_VALUE) {
                Arrays.fill(stateStamp, 0);
                stateGen = 1;
            }
            ox = sx - 2 * HX - M;
            oy = sy - 2 * HY - M;
            oz = sz - 2 * HZ - M;
            // first through open doors, so an open door between rooms joins them; an open door to the outside then
            // makes a leaky wall
            Result r = scan0(sx, sy, sz, maxCells, true);
            if (!r.indoors() && sawOpening && (r.outdoors() == Outdoors.SKY || r.outdoors() == Outdoors.TOO_BIG)) {
                r = scan0(sx, sy, sz, maxCells, false);
            }
            return r;
        } finally {
            this.grid = null;
            this.p = null;
        }
    }

    private boolean pass(int s) {
        return p.passable(s) || throughOpenings && p.has(s, ThermalProps.OPENING);
    }

    private Result outdoors(Outdoors why) {
        return outdoors(why, -1);
    }

    /** @param at for SKY, the queue index of the cell found under the open sky */
    private Result outdoors(Outdoors why, int at) {
        long[] v = new long[n];
        for (int k = 0; k < n; k++) {
            int ci = queue[k];
            v[k] = RoomShell.pack(xOf(ci), yOf(ci), zOf(ci));
        }
        long[] path = null;
        if (at >= 0) {
            int len = 0;
            for (int k = at; k >= 0; k = from[k]) len++;
            path = new long[len];
            for (int k = at; k >= 0; k = from[k]) {
                int ci = queue[k];
                path[--len] = RoomShell.pack(xOf(ci), yOf(ci), zOf(ci));
            }
        }
        return new Result(null, why, v, new int[]{bx0, by0, bz0, bx1, by1, bz1}, path);
    }

    /** How far above a cell past the heightmap a roof it does not see is looked for ({@link #openSky}). */
    public static final int COVER_REACH = 2 * HY + 1;

    /**
     * Whether a cell is under the open sky: at or above the heightmap's top of its column, with no roof above it the
     * heightmap does not see within {@link #COVER_REACH} blocks (a thin flat panel or a skylight laid flat is a barrier
     * here but does not block motion; leaves, which the heightmap leaves out on purpose, are full and do not count,
     * nor do openings). An unknown column is not open.
     */
    public static boolean openSky(ThermalGrid grid, ThermalProps p, int x, int y, int z) {
        int top = grid.skyTop(x, z);
        if (top == Integer.MIN_VALUE || y < top) return false;
        for (int yy = y + 1; yy <= y + COVER_REACH; yy++) {
            int s = grid.state(x, yy, z);
            if (s < 0) break;
            if (!p.passable(s) && !p.has(s, ThermalProps.FULL) && !p.has(s, ThermalProps.OPENING)) return false;
        }
        return true;
    }

    private Result scan0(int sx, int sy, int sz, int maxCells, boolean openings) {
        if (++gen == Integer.MAX_VALUE) {
            Arrays.fill(visit, 0);
            Arrays.fill(insMark, 0);
            Arrays.fill(insVal, 0);
            Arrays.fill(counted, 0);
            Arrays.fill(coolMark, 0);
            gen = 1;
        }
        throughOpenings = openings;
        sawOpening = false;
        n = 0;
        bx0 = bx1 = sx;
        by0 = by1 = sy;
        bz0 = bz1 = sz;
        int s0 = state(sx, sy, sz);
        if (s0 < 0) return new Result(null, Outdoors.UNLOADED);
        if (!pass(s0)) return new Result(null, Outdoors.NOT_PASSABLE);
        if (p.has(s0, ThermalProps.OPENING)) sawOpening = true;
        if (queue.length < maxCells + 1) {
            queue = new int[maxCells + 1];
            from = new int[maxCells + 1];
        }

        // flood fill, bounded by the room's own size (the same verdict from every cell of it)
        int head = 0;
        int i0 = idx(sx, sy, sz);
        visit[i0] = gen;
        from[n] = -1;
        queue[n++] = i0;
        while (head < n) {
            int at = head;
            int ci = queue[head++];
            int x = xOf(ci), y = yOf(ci), z = zOf(ci);
            if (openSky(grid, p, x, y, z)) return outdoors(Outdoors.SKY, at);
            for (int d = 0; d < 6; d++) {
                int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
                int ni = idx(nx, ny, nz);
                if (visit[ni] == gen) continue;
                int s = state(nx, ny, nz);
                if (s < 0) return new Result(null, Outdoors.UNLOADED);
                if (!pass(s)) continue;
                if (p.has(s, ThermalProps.OPENING)) sawOpening = true;
                if (n >= maxCells) return outdoors(Outdoors.TOO_BIG);
                int ax0 = Math.min(bx0, nx), ax1 = Math.max(bx1, nx), ay0 = Math.min(by0, ny), ay1 = Math.max(by1, ny);
                int az0 = Math.min(bz0, nz), az1 = Math.max(bz1, nz);
                if (ax1 - ax0 > 2 * HX || ay1 - ay0 > 2 * HY || az1 - az0 > 2 * HZ) return outdoors(Outdoors.TOO_BIG);
                bx0 = ax0;
                bx1 = ax1;
                by0 = ay0;
                by1 = ay1;
                bz0 = az0;
                bz1 = az1;
                visit[ni] = gen;
                from[n] = at;
                queue[n++] = ni;
            }
        }

        // the box, the middle cell, the outdoor surface
        int minX = bx0, minY = by0, minZ = bz0, maxX = bx1, maxY = by1, maxZ = bz1;
        long[] cells = new long[n];
        for (int k = 0; k < n; k++) {
            int ci = queue[k];
            cells[k] = RoomShell.pack(xOf(ci), yOf(ci), zOf(ci));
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
        double ua = 0, leak = 0, vents = 0, ventsSide = 0, c = 0, q = 0, qc = 0, solarUp = 0;
        double[] solarSide = new double[4];
        double[] gBins = new double[RoomShell.BIN_DEPTH.length];
        int airFaces = 0, groundFaces = 0, interior = 0, floor = 0, glass = 0;
        nPart = 0;
        cAcc = qAcc = qcAcc = 0;
        nCool = nSink = 0;
        wetAcc = 0;
        for (int k = 0; k < n; k++) {
            int ci = queue[k];
            int x = xOf(ci), y = yOf(ci), z = zOf(ci);
            int sa = state(x, y, z);
            if (p.heat[sa] > 0f) q += p.heat[sa];
            else if (p.heat[sa] < 0f) qc += p.heat[sa];
            // a snow layer or a water source of the room cools through its top, under the room's air (a pool's surface)
            if (p.cools(sa) && p.coolHas(sa, ThermalProps.CELL) && visit[idx(x, y + 1, z)] == gen
                    && !p.has(state(x, y + 1, z), ThermalProps.WATER)) {
                cool(x, y, z, sa, 1.0);
            }
            c += AIR_C + (p.has(sa, ThermalProps.WATER) ? WATER_C : 0f);
            for (int d = 0; d < 6; d++) {
                int s1 = state(x + DX[d], y + DY[d], z + DZ[d]);
                if (s1 < 0 || pass(s1)) continue;
                // the ray through the blocks to the first passable cell: lay[1..nl] are its layers, lay[nl + 1] that
                // cell when nl <= MAX_LAYERS (beyond the loaded world: as the layer before, no cell)
                int nl = ray(x, y, z, d, s1);
                boolean found = nl <= MAX_LAYERS;
                int fx = x + (nl + 1) * DX[d], fy = y + (nl + 1) * DY[d], fz = z + (nl + 1) * DZ[d];
                int x1 = x + DX[d], y1 = y + DY[d], z1 = z + DZ[d];
                boolean in1 = insideAt(x1, y1, z1);
                count(x1, y1, z1, s1, in1 ? HALF : FULL_MASS, true);
                if (p.cools(s1) && coolMark[idx(x1, y1, z1)] != gen) {
                    coolFace(x1, y1, z1, s1, d, in1 || found && visit[idx(fx, fy, fz)] == gen);
                }
                // a block or a stack with this room's own air behind it (a furnace, a pillar, a thin partition in the
                // room): stores heat, gives heat, does not conduct
                if (found && visit[idx(fx, fy, fz)] == gen) {
                    interior++;
                    continue;
                }
                // this room's furniture standing against the shell (a stair or slab in the middle of a row, a
                // furnace on the floor) is a layer in series; the face is the wall, floor or ceiling behind it
                int sk = 0;
                double rIn = 0;
                while (sk < MAX_SKIP && sk + 1 < nl
                        && insideAt(x + (sk + 1) * DX[d], y + (sk + 1) * DY[d], z + (sk + 1) * DZ[d])) {
                    sk++;
                    rIn += p.r[lay[sk]];
                    if (sk > 1) count(x + sk * DX[d], y + sk * DY[d], z + sk * DZ[d], lay[sk], HALF, true);
                }
                int t1x = x + (sk + 1) * DX[d], t1y = y + (sk + 1) * DY[d], t1z = z + (sk + 1) * DZ[d];
                // furniture with no shell behind it within reach (a free-standing row of slabs or furnaces, a tall
                // stack): inside the room, as a shorter run with the room's air behind it
                if (in1 && !found && insideAt(t1x, t1y, t1z)) {
                    if (sk > 0) count(t1x, t1y, t1z, lay[sk + 1], HALF, true);
                    interior++;
                    continue;
                }
                int t1 = lay[sk + 1], t2 = lay[sk + 2];
                int t2x = t1x + DX[d], t2y = t1y + DY[d], t2z = t1z + DZ[d];
                if (sk > 0) count(t1x, t1y, t1z, t1, insideAt(t1x, t1y, t1z) ? HALF : FULL_MASS, true);
                if (d == DOWN) floor++;
                float over = d == DOWN ? p.overlayR[sa] : 0f;
                boolean solid2 = p.has(t2, ThermalProps.FULL) && !pass(t2);
                // a partition: enclosed air (not this room's, not under the open sky) behind at most MAX_LAYERS
                // blocks. It comes before the ground, so ground between two rooms is the same partition from both sides
                boolean part = found && partition(fx, fy, fz);
                // natural ground below the outdoor surface behind the first layer, or behind a second, built one (a
                // floor laid on the ground under a furnace, a two-thick built wall dug into a hill)
                int gi = 0;
                if (!part && solid2 && p.has(t2, ThermalProps.GROUND) && y + (sk + 2) * DY[d] <= ysurf) {
                    gi = sk + 2;
                } else if (!part && solid2 && sk + 3 <= nl && p.has(lay[sk + 3], ThermalProps.FULL)
                        && p.has(lay[sk + 3], ThermalProps.GROUND) && y + (sk + 3) * DY[d] <= ysurf) {
                    gi = sk + 3;
                }
                if (gi > 0) {
                    double rg = R_SURF_IN + over + R_SOIL;
                    for (int i = 1; i <= gi; i++) rg += p.r[lay[i]];
                    float depth = Math.max(0.5f, Math.min(12f, ysurf - (y + gi * DY[d]) + 0.5f));
                    gBins[bin(depth)] += 1.0 / rg;
                    // the ground behind a built floor or wall stores heat with it; behind natural ground it is the
                    // ground node itself (already in G)
                    if (gi > sk + 2 || !p.has(t1, ThermalProps.GROUND)) count(t2x, t2y, t2z, t2, HALF, false);
                    groundFaces++;
                    continue;
                }
                // slabs and stairs leave gaps only at their sides
                boolean side = d != DOWN && d != UP;
                double faceLeak = leakOf(t1, side) * (pass(t2) ? 1f : 0.25f);
                // to the outdoor air: the furniture in front, the first layer and a full second one
                double r = R_SURF + rIn + p.r[t1] + over + (solid2 ? p.r[t2] : 0f);
                float v = p.has(t1, ThermalProps.OPENING) && pass(t2) ? (d == UP ? 1f : side ? 0.5f : 0f) : 0f;
                // a partition: every block between the two airs is a layer, whichever room it stands in, so the face
                // is the same seen from either side
                if (part) {
                    int sf = state(fx, fy, fz);
                    double rp = 2 * R_SURF_IN + over + (d == UP ? p.overlayR[sf] : 0f);
                    double lmin = Double.MAX_VALUE;
                    for (int i = 1; i <= nl; i++) {
                        rp += p.r[lay[i]];
                        lmin = Math.min(lmin, leakOf(lay[i], side));
                    }
                    double lp = nl == 1 ? lmin : 0.25 * lmin;
                    // and what it does when the air there turns out to be outdoors (under eaves, a porch, in a niche)
                    addPart(RoomShell.pack(fx, fy, fz), 1.0 / rp + lp, 1.0 / r, faceLeak, v, side ? v : 0.0);
                    // a second layer stores heat with this room, unless it is the other room's furniture
                    if (solid2 && !(sk + 2 == nl && farFurniture(t2x, t2y, t2z, d))) count(t2x, t2y, t2z, t2, HALF, false);
                    if (p.has(t1, ThermalProps.GLASS) && d != DOWN) glass++;   // in shade: no sun
                    continue;
                }
                ua += 1.0 / r;
                leak += faceLeak;
                // an opening vents warm air (more through the roof)
                vents += v;
                if (side) ventsSide += v;
                if (solid2) count(t2x, t2y, t2z, t2, HALF, false);
                airFaces++;
                if (p.has(t1, ThermalProps.GLASS) && d != DOWN) {
                    glass++;
                    // sunlit when nothing stands in front and the cell beyond (above a second pane of a roof) is
                    // under the open sky
                    int li = d == UP && !pass(t2) ? 3 : 2;
                    int lx = x + li * DX[d], ly = y + li * DY[d], lz = z + li * DZ[d];
                    int lt = grid.skyTop(lx, lz);
                    if (sk == 0 && lt != Integer.MIN_VALUE && ly >= lt) {
                        if (d == UP) solarUp += p.solar[t1];
                        else solarSide[SIDE[d]] += p.solar[t1];
                    }
                }
            }
        }
        c += cAcc;
        q += qAcc;
        qc += qcAcc;
        // infiltration of outdoor air: 0.05 ach and 0.4 ach by the share of the faces to the air; the partitions' share
        // is given per group (it draws the air beyond them when that is another room)
        int total = airFaces + nPart + groundFaces;
        double ach = 0.05 + 0.4 * (total > 0 ? (airFaces + nPart) / (double) total : 1.0);
        double infil = AIR_K * n * ach;
        double infilFace = total > 0 ? AIR_K * n * 0.4 / total : 0.0;
        float[] side = new float[4];
        for (int k = 0; k < 4; k++) side[k] = (float) solarSide[k];
        float[] bins = new float[gBins.length];
        for (int k = 0; k < bins.length; k++) bins[k] = (float) gBins[k];
        groupPartitions(infilFace);
        float[] sinkT = new float[nSink], sinkG = new float[nSink];
        for (int k = 0; k < nSink; k++) {
            sinkT[k] = sinkTAcc[k];
            sinkG[k] = (float) sinkGAcc[k];
        }
        RoomShell shell = new RoomShell(cells[0], cells, minX, minY, minZ, maxX, maxY, maxZ,
                xOf(rep), yOf(rep), zOf(rep), (float) ua, (float) leak, (float) vents, (float) ventsSide, (float) infil,
                (float) c, (float) q, (float) qc, (float) solarUp, side, floor, glass, bins, ysurf, airFaces,
                groundFaces, interior, partCells, partU, partOutUa, partOutLeak, partOutVents, partOutVentsSide,
                partInfil, nPart, Arrays.copyOf(coolCell, nCool), Arrays.copyOf(coolSt, nCool),
                Arrays.copyOf(coolA, nCool), (float) wetAcc, sinkT, sinkG);
        return new Result(shell, null);
    }

    /**
     * Reads the ray from a room cell along a direction into {@link #lay}: the blocks up to the first passable cell, at
     * most MAX_LAYERS + 1 of them. Returns their number; at most MAX_LAYERS means the cell after them is passable.
     * Beyond the loaded world the blocks are as the one before (no cell is found).
     */
    private int ray(int x, int y, int z, int d, int s1) {
        lay[0] = s1;
        for (int i = 1; i <= MAX_LAYERS + 1; i++) {
            int s = i == 1 ? s1 : state(x + i * DX[d], y + i * DY[d], z + i * DZ[d]);
            if (s < 0) {
                for (; i <= MAX_LAYERS + 1; i++) lay[i] = lay[i - 1];
                return MAX_LAYERS + 1;
            }
            lay[i] = s;
            if (pass(s)) return i - 1;
        }
        return MAX_LAYERS + 1;
    }

    /** Weights of a block's heat capacity ({@link #count}): half (furniture, a second layer), whole (a shell block). */
    private static final int HALF = 1, FULL_MASS = 2;

    /**
     * Counts a block's heat capacity (500 J/K per kJ/K of its mass for each step of weight) and, when asked, its heat,
     * once per scan each: a block reached by several faces in several roles keeps its largest weight, so the sum does
     * not depend on the order the faces are met in (on the cell the scan started from).
     */
    private void count(int x, int y, int z, int s, int weight, boolean heat) {
        int i = idx(x, y, z);
        if (counted[i] != gen) {
            counted[i] = gen;
            countedHow[i] = 0;
        }
        int how = countedHow[i], w = how & 3;
        if (weight > w) {
            cAcc += 500.0 * (weight - w) * p.mass[s];
            how = how & ~3 | weight;
        }
        if (heat && (how & 4) == 0) {
            if (p.heat[s] > 0f) qAcc += p.heat[s];
            else if (p.heat[s] < 0f) qcAcc += p.heat[s];
            how |= 4;
        }
        countedHow[i] = how;
    }

    /**
     * A cooling block met on a face of the room: a wet one (a water cauldron's top, a wet sponge) cools wherever it faces
     * the room's air; a cold one (ice, snow) only when it stands in the room ({@code inside}: furniture, or the room's own
     * air behind it; or room air on three or more of its faces, as in a corner): ice or snow in the shell only insulates.
     */
    private void coolFace(int x, int y, int z, int s, int d, boolean inside) {
        boolean top = p.coolHas(s, ThermalProps.TOP_ONLY);
        if (top && d != DOWN) return;
        int nb = roomFaces(x, y, z);
        boolean cold = !Float.isNaN(p.sinkC[s]);
        if (cold && !inside && nb < 3) return;
        cool(x, y, z, s, top ? 1.0 : nb);
    }

    /** Faces of a block open to this room's air. */
    private int roomFaces(int x, int y, int z) {
        int k = 0;
        for (int d = 0; d < 6; d++) if (visit[idx(x + DX[d], y + DY[d], z + DZ[d])] == gen) k++;
        return k;
    }

    /** Registers a cooling block or cell once per scan, with its area open to the room (m²). */
    private void cool(int x, int y, int z, int s, double area) {
        int i = idx(x, y, z);
        if (coolMark[i] == gen) return;
        coolMark[i] = gen;
        if (area <= 0) return;
        // a block that is used up cools only while it is tracked (booked and melted): past MAX_COOL such blocks, the
        // rest wait for their turn instead of cooling for free
        boolean used = p.consumed(s);
        if (used && nCool >= MAX_COOL) return;
        float ts = p.sinkC[s];
        if (!Float.isNaN(ts)) {
            int k = 0;
            while (k < nSink && sinkTAcc[k] != ts) k++;
            if (k == nSink) {
                if (nSink < MAX_SINKS) {
                    sinkTAcc[nSink] = ts;
                    sinkGAcc[nSink] = 0;
                    nSink++;
                } else {
                    k = MAX_SINKS - 1;
                }
            }
            sinkGAcc[k] += RoomPhysics.H_COLD * area;
        }
        if (p.wet[s] > 0f) wetAcc += p.wet[s] * area;
        if (used) {
            coolCell[nCool] = RoomShell.pack(x, y, z);
            coolSt[nCool] = s;
            coolA[nCool] = (float) area;
            nCool++;
        }
    }

    /**
     * Whether a block next to a partition's far air is furniture of the room there: passable air that is not this
     * room's on both sides of it along an axis across the face.
     */
    private boolean farFurniture(int x, int y, int z, int d) {
        int along = d >> 1;   // DX order: 0,1 y; 2,3 z; 4,5 x
        for (int a = 0; a < 3; a++) {
            if (a == (along == 0 ? 1 : along == 1 ? 2 : 0)) continue;
            int ex = a == 0 ? 1 : 0, ey = a == 1 ? 1 : 0, ez = a == 2 ? 1 : 0;
            if (farAir(x - ex, y - ey, z - ez) || farAir(x - 2 * ex, y - 2 * ey, z - 2 * ez)) {
                if (farAir(x + ex, y + ey, z + ez) || farAir(x + 2 * ex, y + 2 * ey, z + 2 * ez)) return true;
            }
        }
        return false;
    }

    private boolean farAir(int x, int y, int z) {
        int s = state(x, y, z);
        return s >= 0 && pass(s) && visit[idx(x, y, z)] != gen;
    }

    /** {@link #inside}, cached for this scan. */
    private boolean insideAt(int x, int y, int z) {
        int i = idx(x, y, z);
        if (insMark[i] != gen) {
            insMark[i] = gen;
            insVal[i] = inside(x, y, z) ? 1 : 0;
        }
        return insVal[i] != 0;
    }

    /** Whether the air at a far cell (behind a wall) is enclosed air outside this room: a partition's far side. */
    private boolean partition(int x, int y, int z) {
        int s = state(x, y, z);
        if (s < 0 || !pass(s) || visit[idx(x, y, z)] == gen) return false;
        return grid.skyTop(x, z) != Integer.MIN_VALUE && !openSky(grid, p, x, y, z);
    }

    private void addPart(long cell, double u, double outUa, double outLeak, double outVents, double outVentsSide) {
        if (nPart == partCell.length) {
            partCell = Arrays.copyOf(partCell, 2 * nPart);
            for (int k = 0; k < partFace.length; k++) partFace[k] = Arrays.copyOf(partFace[k], 2 * nPart);
        }
        partCell[nPart] = cell;
        partFace[0][nPart] = u;
        partFace[1][nPart] = outUa;
        partFace[2][nPart] = outLeak;
        partFace[3][nPart] = outVents;
        partFace[4][nPart] = outVentsSide;
        nPart++;
    }

    /** Leak of a block on a face (slabs and stairs leak only at their sides). */
    private double leakOf(int s, boolean side) {
        return side || !p.has(s, ThermalProps.SIDE_LEAK) ? p.leak[s] : 0.0;
    }

    /**
     * Groups the partition faces by touching far cells (a wall's or a floor's far side is one group; a neighbour room
     * reached through two walls may be two, which the caller merges by room).
     */
    private void groupPartitions(double infilFace) {
        if (nPart == 0) {
            partCells = NO_CELLS;
            partU = partOutUa = partOutLeak = partOutVents = partOutVentsSide = partInfil = NO_U;
            return;
        }
        HashMap<Long, Integer> at = new HashMap<>(2 * nPart);
        int[] parent = new int[nPart];
        for (int i = 0; i < nPart; i++) {
            Integer j = at.putIfAbsent(partCell[i], i);
            parent[i] = j != null ? j : i;
        }
        for (int i = 0; i < nPart; i++) {
            long cell = partCell[i];
            int x = RoomShell.unpackX(cell), y = RoomShell.unpackY(cell), z = RoomShell.unpackZ(cell);
            for (int d = 0; d < 6; d++) {
                Integer j = at.get(RoomShell.pack(x + DX[d], y + DY[d], z + DZ[d]));
                if (j != null) union(parent, i, j);
            }
        }
        // per group: its smallest cell, its sums and its number of faces
        HashMap<Integer, Integer> slot = new HashMap<>();
        long[] cells = new long[nPart];
        double[][] u = new double[5][nPart];
        int[] faces = new int[nPart];
        int g = 0;
        for (int i = 0; i < nPart; i++) {
            int root = find(parent, i);
            Integer k = slot.get(root);
            if (k == null) {
                k = g++;
                slot.put(root, k);
                cells[k] = partCell[i];
            } else if (partCell[i] < cells[k]) {
                cells[k] = partCell[i];
            }
            for (int a = 0; a < 5; a++) u[a][k] += partFace[a][i];
            faces[k]++;
        }
        partCells = Arrays.copyOf(cells, g);
        partU = new float[g];
        partOutUa = new float[g];
        partOutLeak = new float[g];
        partOutVents = new float[g];
        partOutVentsSide = new float[g];
        partInfil = new float[g];
        for (int k = 0; k < g; k++) {
            partU[k] = (float) u[0][k];
            partOutUa[k] = (float) u[1][k];
            partOutLeak[k] = (float) u[2][k];
            partOutVents[k] = (float) u[3][k];
            partOutVentsSide[k] = (float) u[4][k];
            partInfil[k] = (float) (infilFace * faces[k]);
        }
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    private static void union(int[] parent, int a, int b) {
        int ra = find(parent, a), rb = find(parent, b);
        if (ra != rb) parent[Math.max(ra, rb)] = Math.min(ra, rb);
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

    /** The ground surface (top block y) around the room: the lower quartile of 8 points 3 blocks out from its box. */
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
        // the lower quartile: a neighbouring roof or wall among the points must not bury the room
        return h[(k - 1) / 4];
    }

    private int state(int x, int y, int z) {
        int i = idx(x, y, z);
        if (stateStamp[i] == stateGen) return stateCache[i];
        int s = grid.state(x, y, z);
        stateStamp[i] = stateGen;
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
