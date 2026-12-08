package com.github.xandergos.terraindiffusionmc.weather.column;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The S1 columns of the world-anchored 3 km cells the players need, in tiles of {@link ColumnView#TILE}². One writer
 * (the engine's thread, or the harness); {@link #publish} makes the immutable {@link ColumnView}. Pure Java.
 *
 * <p>Clock: everything is in model time τ (D1). Ticks of the overworld clock per model second = 20 / 72.
 */
public final class ColumnGrid {
    /** Model seconds per overworld-clock tick (D1: τ = 72 × clock seconds). */
    public static final double TAU_PER_TICK = 72.0 / 20.0;
    /** Normal step (s of τ) and the spin-up step. */
    public static final double STEP_S = 900.0, SPIN_STEP_S = 1800.0;
    /** Spin-up length (s of τ): one model day ending at the moment the tile starts. */
    public static final double SPIN_S = 86400.0;

    /** Where the per-cell inputs come from (the Minecraft side: legacy weather, climate, sun). */
    public interface Inputs {
        /** Fills the whole forcing of the cell centred at world metres (x, z) at clock; false where the climate is unknown. */
        boolean forcing(double xM, double zM, long clock, ColumnPhysics.Forcing out);

        /** Refreshes only the sun of a forcing (sunSin, swClear) at clock (the spin-up's synoptic state stays). */
        void sun(double xM, double zM, long clock, ColumnPhysics.Forcing f);
    }

    static final int N = ColumnView.TILE * ColumnView.TILE;

    private static final class Tile {
        final long tx, tz;
        final ColumnPhysics.State st = new ColumnPhysics.State(N);
        final ColumnPhysics.Forcing[] last = new ColumnPhysics.Forcing[N];
        final boolean[] valid = new boolean[N];
        boolean spun;
        long lastWanted;
        /** Spin-up progress: the next cell to spin, and the clock the tile's spin-up started at. */
        int spinNext;
        long spinClock;
        /** Cells of a spun tile whose climate became known after its spin-up: spun under the budget, not in the step. */
        boolean cellsPending;
        /** Rank in the latest wanted list (0 = nearest a player): spin-up order and eviction order. */
        int rank = Integer.MAX_VALUE;

        Tile(long tx, long tz) {
            this.tx = tx;
            this.tz = tz;
            for (int k = 0; k < N; k++) last[k] = new ColumnPhysics.Forcing();
        }

        double x(int k) { return (tx * ColumnView.TILE + (k % ColumnView.TILE) + 0.5) * ColumnView.CELL_M; }
        double z(int k) { return (tz * ColumnView.TILE + (k / ColumnView.TILE) + 0.5) * ColumnView.CELL_M; }
    }

    private final Map<Long, Tile> tiles = new HashMap<>();
    private final ColumnPhysics.Scratch scratch = new ColumnPhysics.Scratch();
    private long runCount;

    public int tileCount() { return tiles.size(); }

    /** Tiles still spinning up, or with cells waiting for their spin-up. */
    public int pendingSpinUps() {
        int c = 0;
        for (Tile t : tiles.values()) if (!t.spun || t.cellsPending) c++;
        return c;
    }

    /** {@link #want(Collection, int, int)} without a tile cap. */
    public void want(Collection<Long> keys, int keepRuns) {
        want(keys, keepRuns, Integer.MAX_VALUE);
    }

    /**
     * Marks the tiles wanted now (keys of {@link ColumnView#key}, nearest a player first, at most maxTiles are taken).
     * Tiles unwanted for more than keepRuns calls go; beyond maxTiles, the unwanted ones go at once, oldest first.
     * Counted in calls, not in model steps, so eviction also works while τ is frozen (D8).
     */
    public void want(Collection<Long> keys, int keepRuns, int maxTiles) {
        runCount++;
        int rank = 0;
        for (long k : keys) {
            if (rank >= maxTiles) break;
            Tile t = tiles.get(k);
            if (t == null) tiles.put(k, t = new Tile(k >> 32, (int) k));
            t.lastWanted = runCount;
            t.rank = rank++;
        }
        Iterator<Tile> it = tiles.values().iterator();
        while (it.hasNext()) {
            Tile t = it.next();
            if (t.lastWanted != runCount) t.rank = Integer.MAX_VALUE;
            if (runCount - t.lastWanted > keepRuns) it.remove();
        }
        if (tiles.size() > maxTiles) {
            List<Tile> stale = new ArrayList<>();
            for (Tile t : tiles.values()) if (t.lastWanted != runCount) stale.add(t);
            stale.sort(Comparator.comparingLong(t -> t.lastWanted));
            for (int i = 0; i < stale.size() && tiles.size() > maxTiles; i++) tiles.remove(ColumnView.key(stale.get(i).tx, stale.get(i).tz));
        }
    }

    /** Forgets every tile's state (a clock jump too long to integrate): they spin up again. */
    public void respinAll() {
        for (Tile t : tiles.values()) { t.spun = false; t.spinNext = 0; t.cellsPending = false; java.util.Arrays.fill(t.valid, false); }
    }

    /**
     * Spins up at most maxTiles tiles: each cell is initialised from its forcing at clock and integrated over the model
     * day before it (the synoptic state held, the sun moving), so the boundary layer, the soil wave and the night layer
     * are in phase with the hour. Returns the number of tiles spun.
     */
    public int spinUp(Inputs in, long clock, int maxTiles) {
        int done = 0;
        for (Tile t : tiles.values()) {
            if (t.spun || done >= maxTiles) continue;
            t.spinNext = 0;
            t.spinClock = clock;
            for (int k = 0; k < N; k++) spinCell(in, t, k, clock);
            t.spinNext = N;
            t.spun = true;
            done++;
        }
        return done;
    }

    /**
     * Spins up cell by cell, nearest tiles first, until deadlineNanos ({@link System#nanoTime}); a tile may take several
     * calls. Its cells all start from the clock its spin-up began at; when the last cell is done the whole tile is
     * integrated from there to clock (a gap of a few calls), so it joins the stepping in phase. Returns cells spun.
     */
    public int spinUpBudget(Inputs in, long clock, long deadlineNanos) {
        int cells = 0;
        while (System.nanoTime() < deadlineNanos) {
            Tile t = null;
            for (Tile c : tiles.values()) if (!c.spun && (t == null || c.rank < t.rank)) t = c;
            if (t == null) { cells += spinPendingCells(in, clock, deadlineNanos); break; }
            if (t.spinNext > 0 && (clock < t.spinClock || (clock - t.spinClock) * TAU_PER_TICK > SPIN_S)) t.spinNext = 0;
            if (t.spinNext == 0) t.spinClock = clock;
            while (t.spinNext < N && System.nanoTime() < deadlineNanos) {
                spinCell(in, t, t.spinNext++, t.spinClock);
                cells++;
            }
            if (t.spinNext < N) break;
            double gap = (clock - t.spinClock) * TAU_PER_TICK;
            if (gap > 0) for (int k = 0; k < N; k++) if (t.valid[k]) advance(in, t, k, clock, gap);
            t.spun = true;
        }
        return cells;
    }

    /** The cells of spun tiles whose climate became known since: spun at clock (the rest of the tile is at clock too). */
    private int spinPendingCells(Inputs in, long clock, long deadlineNanos) {
        int cells = 0;
        List<Tile> order = new ArrayList<>();
        for (Tile t : tiles.values()) if (t.spun && t.cellsPending) order.add(t);
        order.sort(Comparator.comparingInt(t -> t.rank));                  // nearest a player first
        for (Tile t : order) {
            boolean done = true;
            for (int k = 0; k < N; k++) {
                if (t.valid[k]) continue;
                if (System.nanoTime() >= deadlineNanos) { done = false; break; }
                spinCell(in, t, k, clock);
                cells++;
            }
            if (!done) return cells;
            t.cellsPending = false;
        }
        return cells;
    }

    private void spinCell(Inputs in, Tile t, int k, long clock) {
        ColumnPhysics.Forcing f = t.last[k];
        double x = t.x(k), z = t.z(k);
        if (!in.forcing(x, z, clock, f)) { t.valid[k] = false; return; }
        ColumnPhysics.init(t.st, k, f);
        int steps = (int) (SPIN_S / SPIN_STEP_S);
        for (int i = 0; i < steps; i++) {
            double ago = SPIN_S - (i + 0.5) * SPIN_STEP_S;                  // model seconds before clock (mid-step)
            in.sun(x, z, clock - Math.round(ago / TAU_PER_TICK), f);
            ColumnPhysics.step(t.st, k, f, SPIN_STEP_S, scratch);
        }
        in.sun(x, z, clock, f);
        t.valid[k] = true;
    }

    /**
     * Advances every spun tile by dtTau seconds of model time ending at clock. Long gaps are integrated in pieces of
     * ≤ {@link #STEP_S} with the sun following the clock; the synoptic forcing is fetched once, at the end.
     */
    public void step(Inputs in, long clock, double dtTau) {
        if (!(dtTau > 0)) return;
        for (Tile t : tiles.values()) {
            if (!t.spun) continue;
            for (int k = 0; k < N; k++) advance(in, t, k, clock, dtTau);
        }
    }

    /** At most this many sun refreshes per call (a long gap is integrated in fewer, longer pieces; the physics substeps). */
    static final int MAX_PIECES = 16;

    private void advance(Inputs in, Tile t, int k, long clock, double dtTau) {
        int pieces = Math.max(1, Math.min(MAX_PIECES, (int) Math.ceil(dtTau / STEP_S)));
        double h = dtTau / pieces;
        ColumnPhysics.Forcing f = t.last[k];
        double x = t.x(k), z = t.z(k);
        long mid = clock - Math.round(0.5 * h / TAU_PER_TICK);
        if (!in.forcing(x, z, mid, f)) { t.valid[k] = false; return; }
        if (!t.valid[k]) { t.cellsPending = true; return; }               // its climate just became known: spin it
        for (int i = 0; i < pieces; i++) {
            if (pieces > 1) in.sun(x, z, clock - Math.round((dtTau - (i + 0.5) * h) / TAU_PER_TICK), f);
            ColumnPhysics.step(t.st, k, f, h, scratch);
        }
    }

    /** An immutable copy of every spun tile's fields. */
    public ColumnView publish(long generation, double tau, long clock) {
        Map<Long, float[][]> out = new HashMap<>(tiles.size() * 2);
        float[] cell = new float[ColumnView.FIELDS];
        for (Map.Entry<Long, Tile> e : tiles.entrySet()) {
            Tile t = e.getValue();
            if (!t.spun) continue;
            float[][] a = new float[ColumnView.FIELDS][N];
            for (int k = 0; k < N; k++) {
                if (!t.valid[k]) continue;
                fill(t.st, k, t.last[k], cell);
                for (int f = 0; f < ColumnView.FIELDS; f++) a[f][k] = cell[f];
            }
            out.put(e.getKey(), a);
        }
        return new ColumnView(out, generation, tau, clock);
    }

    /** The published fields of cell k into c. */
    public static void fill(ColumnPhysics.State s, int k, ColumnPhysics.Forcing f, float[] c) {
        boolean day = s.h[k] > 0;
        c[ColumnView.T2] = (float) s.t2[k];
        c[ColumnView.Q2] = (float) s.q2[k];
        c[ColumnView.TSKIN] = (float) s.ts[k];
        c[ColumnView.SENS] = (float) s.sens[k];
        c[ColumnView.LAT] = (float) s.lat[k];
        c[ColumnView.USTAR] = (float) s.ustar[k];
        c[ColumnView.BL] = (float) (day ? s.h[k] : s.hS[k]);
        c[ColumnView.H_RES] = (float) s.hRes[k];
        c[ColumnView.SURF_INV] = (float) s.surfInv[k];
        c[ColumnView.INV_DTHETA] = (float) s.invDTheta[k];
        c[ColumnView.LCL] = (float) s.lcl[k];
        c[ColumnView.FOG] = (float) s.fog[k];
        c[ColumnView.FOG_TOP] = (float) s.fogTop[k];
        c[ColumnView.GROUND] = (float) f.groundM;
        c[ColumnView.TREF] = (float) f.tRefC;
        c[ColumnView.DAY] = day ? 1f : 0f;
        c[ColumnView.THM] = (float) s.thm[k];
        c[ColumnView.QM] = (float) s.qm[k];
        c[ColumnView.HS] = (float) s.hS[k];
        c[ColumnView.QDEF] = (float) s.qDef[k];
        c[ColumnView.QS] = (float) s.qS[k];
        c[ColumnView.THRES] = (float) s.thRes[k];
        c[ColumnView.QRES] = (float) s.qRes[k];
        c[ColumnView.TS] = (float) s.ts[k];
        c[ColumnView.TD] = (float) s.td[k];
        c[ColumnView.OFF] = (float) s.ftOff[k];
        c[ColumnView.GAMMA] = (float) f.gammaFt;
        c[ColumnView.RH_FT] = (float) f.rhFt;
        c[ColumnView.RH_AIR] = (float) f.rhAirMass;
        c[ColumnView.RNET] = (float) s.rnet[k];
        c[ColumnView.GFLUX] = (float) s.gflux[k];
        c[ColumnView.SW] = (float) s.swDown[k];
        c[ColumnView.LW] = (float) s.lwDown[k];
        c[ColumnView.VALID] = 1f;
        c[ColumnView.TPI] = (float) f.tpiM;
        c[ColumnView.SEA] = f.sea ? 1f : 0f;
        c[ColumnView.WIND] = (float) f.wind10;
        c[ColumnView.LOW] = (float) f.low;
        c[ColumnView.MID] = (float) f.mid;
        c[ColumnView.HIGH] = (float) f.high;
        c[ColumnView.RAIN] = (float) f.rainMmH;
        c[ColumnView.PHI] = (float) f.phiDeg;
        c[ColumnView.G_RES] = (float) s.gRes[k];
        c[ColumnView.DMIX] = (float) s.dMix[k];
        c[ColumnView.ZTROP] = (float) ColumnProfile.tropopauseAgl(c);
    }
}
