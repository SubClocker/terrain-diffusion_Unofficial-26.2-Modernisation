package com.github.xandergos.terraindiffusionmc.weather.core;

import com.github.xandergos.terraindiffusionmc.weather.Season;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * L5 micro-climate per fine cell (FINAL_ATMOSPHERE §6.2-6.7): heat-deficit cold pools and thermal belts, slope and
 * valley winds, channelling, gap winds, downslope windstorms, sea/land/lake breezes and coastal DTR, aspect, canopy,
 * water, sub-cell snow, fog, blowing snow, rime and hoar, all zero-mean per L3 cell. Pure; the engine
 * ({@code MicroEngine}, WP3) owns the tiles and states. Owner WP3: signatures frozen in B0, bodies are WP3's.
 *
 * <p>Temperature terms come in three families, combined by {@link #finish}:
 * <ul>
 *   <li><b>local</b> (aspect, sub-cell snow, wetlands and rivers): made zero-mean over each L3 cell (3 km);</li>
 *   <li><b>pool</b> (cold-pool profile and thermal belt): its L3-cell mean is handed back to a physical L3 (source ≤ 2)
 *       as surface inversion and subtracted here, once the regional engine says it takes the hand-back
 *       ({@link #regionalTakesPoolHandback}); otherwise (legacy or stub view, or a physical view without it) it is kept
 *       whole. Pools are closed depressions (one budget per depression across tiles, profile from the true floor) and
 *       open valleys (D_eff = c·V_d, part of the cold air drains); the deltas are pool versus plain (the plain's own
 *       surface inversion is taken out), and the pool's own fog caps its cooling;</li>
 *   <li><b>meso</b> (coastal diurnal-range moderation, breeze cooling, lee shore): resolved-scale signals of 10-60 km
 *       that the 3 km mean must keep; the DTR term has a zero daily mean.</li>
 * </ul>
 * The canopy offset applies to the air below the canopy top only and is added at sample time, outside the zero-mean.
 */
public final class MicroClimate {
    private MicroClimate() {}

    /** L3 cell size (m) of the zero-mean rule, aligned at the world origin. */
    public static final double L3_CELL_M = 3000.0;
    /** Regional samples are taken per block of RB×RB fine cells (~1 km). */
    private static final int RB = 4;
    private static final byte SEA = 1, LAKE = 2, RIVER = 3, BANK = 4, WETLAND = 6;
    /** Slope (deg) from which slope winds blow: gentler ground (valley floors) is left to the valley wind. */
    private static final double SLOPE_WIND_DEG = 3.0;

    /** Prognostic state of one tile in its Grid2 order (heat deficits, labels with hysteresis, slew-limited dT2). */
    public static final class State {
        public final Grid2 grid;
        public final float[] heatDeficitJm2, poolDeltaK, dT2K, fog, snowFactor;
        public final byte[] label;       // 0 open, 1 pool, 2 belt (with hysteresis)
        public double weatherTime;
        // WP3 additions: the term families before finish(), winds and diagnostics per cell
        public final float[] localK, poolBeltK, mesoK, beltK, du10, dv10, dRh, shelter, speedUpDS, gapFactor;
        public final float[] convergence, cumulusLine, poolTopM, fogTopM, snowCover, snowRaw;
        /** Inversion depth (m) each cell's heat deficit was last spread over (a shrinking depth mixes the excess out). */
        public final float[] dInvM;
        /** The closed depressions of the last step (td-weather-grid only): {@link #finish} gives each one heat budget. */
        final List<Pool> pools = new ArrayList<>();
        /** Regional samples per RB×RB block (refreshed each step). */
        public RegionalSample[] regional;
        public int rbx, rbz;
        /** Generation stamped by the engine; true once the first step ran; pool hand-back to a physical L3. */
        public long generation;
        public boolean started, handback;

        public State(Grid2 grid) {
            this.grid = grid;
            heatDeficitJm2 = grid.newField();
            poolDeltaK = grid.newField();
            dT2K = grid.newField();
            fog = grid.newField();
            snowFactor = grid.newField();
            label = new byte[grid.size()];
            localK = grid.newField();
            poolBeltK = grid.newField();
            mesoK = grid.newField();
            beltK = grid.newField();
            du10 = grid.newField();
            dv10 = grid.newField();
            dRh = grid.newField();
            shelter = grid.newField();
            speedUpDS = grid.newField();
            gapFactor = grid.newField();
            convergence = grid.newField();
            cumulusLine = grid.newField();
            poolTopM = grid.newField();
            fogTopM = grid.newField();
            snowCover = grid.newField();
            snowRaw = grid.newField();
            dInvM = grid.newField();
            java.util.Arrays.fill(snowFactor, 1f);
            java.util.Arrays.fill(shelter, 1f);
            java.util.Arrays.fill(gapFactor, 1f);
            java.util.Arrays.fill(poolTopM, Float.NaN);
            java.util.Arrays.fill(fogTopM, Float.NaN);
            rbx = (grid.nx + RB - 1) / RB;
            rbz = (grid.nz + RB - 1) / RB;
            regional = new RegionalSample[rbx * rbz];
            for (int b = 0; b < regional.length; b++) regional[b] = new RegionalSample();
        }

        /** Copies what {@link #sample} reads into {@code dst} (same grid): the engine publishes such copies, never the working state. */
        public void copyOutputsTo(State dst) {
            float[][] a = {heatDeficitJm2, poolDeltaK, dT2K, fog, snowFactor, dRh, du10, dv10, speedUpDS, shelter, gapFactor,
                    fogTopM, cumulusLine, convergence, poolTopM, mesoK, localK, beltK};
            float[][] b = {dst.heatDeficitJm2, dst.poolDeltaK, dst.dT2K, dst.fog, dst.snowFactor, dst.dRh, dst.du10, dst.dv10,
                    dst.speedUpDS, dst.shelter, dst.gapFactor, dst.fogTopM, dst.cumulusLine, dst.convergence, dst.poolTopM,
                    dst.mesoK, dst.localK, dst.beltK};
            for (int q = 0; q < a.length; q++) System.arraycopy(a[q], 0, b[q], 0, a[q].length);
            System.arraycopy(label, 0, dst.label, 0, label.length);
            dst.weatherTime = weatherTime;
            dst.generation = generation;
            dst.started = started;
            dst.handback = handback;
        }

        public RegionalSample regionalAt(int k) {
            int i = k % grid.nx, j = k / grid.nx;
            return regional[(i / RB) + (j / RB) * rbx];
        }
    }

    /**
     * Set by the regional engine (WP2) once its surface inversion includes the L3-cell mean of the pool family handed
     * back by the micro-climate (§6.7). Until then the pool family is kept whole whatever the view's source, so a
     * physical view that does not take the hand-back does not leave rims and plains too warm at night.
     */
    public static volatile boolean regionalTakesPoolHandback = false;

    /** One closed depression as seen by one tile in one step (its cells in the tile, its budget's inputs and result). */
    static final class Pool {
        final long key;
        final int[] cells;
        final float[] hAbove;
        final int floorCell;
        final double floorM, localLowM, sat, plainShare;
        double dInv, heat;
        boolean pool;

        Pool(long key, int[] cells, float[] hAbove, int floorCell, double floorM, double localLowM, double sat, double plainShare) {
            this.key = key;
            this.cells = cells;
            this.hAbove = hAbove;
            this.floorCell = floorCell;
            this.floorM = floorM;
            this.localLowM = localLowM;
            this.sat = sat;
            this.plainShare = plainShare;
        }

        /** The pool's deficit relative to the plain (K, ≥ 0). */
        double relK() {
            return MicroState.poolDeficitK(heat, dInv, sat) * (1.0 - plainShare);
        }

        /** Writes the heat, depth and profile into the state's cells. */
        void apply(State st) {
            double rel = relK();
            for (int c = 0; c < cells.length; c++) {
                int q = cells[c];
                st.heatDeficitJm2[q] = (float) heat;
                st.dInvM[q] = (float) dInv;
                st.poolDeltaK[q] = pool ? (float) (-rel * Math.max(0.0, 1.0 - hAbove[c] / Math.max(1.0, dInv))) : 0f;
                st.poolTopM[q] = pool ? (float) (floorM + dInv) : Float.NaN;
            }
        }
    }

    static long poolKey(double spillM, double floorM) {
        return Math.round(spillM * 2.0) * 1_000_003L + Math.round(floorM * 2.0);
    }

    /** Advances a tile's state by dtSec of weather time to tSec, on the regional view and the overworld clock. */
    public static void step(TerrainIndices.Tile tile, State state, RegionalView regional, long clock, double tSec, double dtSec) {
        stepLocal(tile, state, regional, clock, tSec, dtSec);
        finish(List.of(state), dtSec);
    }

    /**
     * The per-tile part of {@link #step}: every term before the zero-mean and slew of {@link #finish}. The engine calls
     * this for all its tiles, then {@code finish} once over all of them so that the L3 means span tile borders.
     */
    public static void stepLocal(TerrainIndices.Tile tile, State st, RegionalView view, long clock, double tSec, double dtSec) {
        Grid2 g = st.grid;
        int nx = g.nx, nz = g.nz, n = g.size();
        for (int bj = 0; bj < st.rbz; bj++) {
            for (int bi = 0; bi < st.rbx; bi++) {
                double x = g.x0M + Math.min(nx, bi * RB + RB / 2.0) * g.cellM, z = g.z0M + Math.min(nz, bj * RB + RB / 2.0) * g.cellM;
                view.sample(x, z, st.regional[bi + bj * st.rbx]);
            }
        }
        RegionalSample rc = st.regional[(st.rbx / 2) + (st.rbz / 2) * st.rbx];
        st.handback = rc.source <= 2 && regionalTakesPoolHandback;
        double meanGround = 0;
        for (int k = 0; k < n; k++) meanGround += tile.groundM[k];
        meanGround /= Math.max(1, n);
        // the tile's local solar time (planet worlds; a 3 km tile spans a few seconds of it)
        long localClock = SolarTime.localClockAtMetres(clock, g.x0M + 0.5 * nx * g.cellM);
        SunState sun = SunModel.forWorld(localClock, phi(rc), meanGround);
        double tod = Math.floorMod(localClock, Season.TICKS_PER_DAY);
        int month = Season.month(clock);
        double dt = Math.max(0.0, dtSec);
        boolean first = !st.started;
        st.weatherTime = tSec;

        // sun geometry per cell: terrain shadow and the incidence on the slope (i = 90° in shadow)
        boolean[] shade = new boolean[n];
        float[] cosI = new float[n];
        double cosZ = sun.up() ? sun.sinAltitude() : 0.0, sinZ = Math.sqrt(Math.max(0.0, 1 - cosZ * cosZ));
        for (int k = 0; k < n; k++) {
            boolean sh = !sun.up() || horizonAt(tile, k, sun.azimuthDeg()) >= sun.altitudeDeg();
            double s = Math.toRadians(tile.slope[k]);
            double ci = cosZ * Math.cos(s) + sinZ * Math.sin(s) * Math.cos(Math.toRadians(sun.azimuthDeg() - tile.aspectDeg[k]));
            shade[k] = sh;
            cosI[k] = sh ? 0f : (float) Math.max(0.0, ci);
            RegionalSample r = st.regionalAt(k);
            st.snowCover[k] = (float) snowCover(r, tile.groundM[k]);
        }

        // ---- cold pools (§6.2) ----
        // closed depressions: one heat budget per depression (cells sharing a spill level and a floor, both found on the
        // whole input grid), profile from the true floor; open valleys: a budget per cell for the floor of its valley
        float[] prevFog = st.fog.clone();            // the pool's own fog or stratus of the last step caps its cooling
        java.util.Arrays.fill(st.poolBeltK, 0f);
        java.util.Arrays.fill(st.beltK, 0f);
        java.util.Arrays.fill(st.poolDeltaK, 0f);
        java.util.Arrays.fill(st.poolTopM, Float.NaN);
        java.util.Arrays.fill(st.fog, 0f);
        java.util.Arrays.fill(st.fogTopM, Float.NaN);
        st.pools.clear();
        boolean physical = rc.source <= 2;
        float[] labelDepth = new float[n];
        boolean[] closed = new boolean[n], isFloor = new boolean[n];
        HashMap<Long, int[]> groups = new HashMap<>();
        HashMap<Long, Integer> counts = new HashMap<>();
        for (int k = 0; k < n; k++) {
            float spill = tile.poolSpillM[k], fl = tile.poolFloorM[k];
            if (!(spill - fl > 0.5f)) continue;
            closed[k] = true;
            long key = poolKey(spill, fl);
            int c = counts.merge(key, 1, Integer::sum);
            int[] arr = groups.get(key);
            if (arr == null || arr.length < c) {
                int[] nw = new int[Math.max(8, c * 2)];
                if (arr != null) System.arraycopy(arr, 0, nw, 0, arr.length);
                groups.put(key, arr = nw);
            }
            arr[c - 1] = k;
        }
        List<double[]> pools = new ArrayList<>();   // floorCell, floorM, dInv, dT, clear, calm, night
        for (var e : groups.entrySet()) {
            int cn = counts.get(e.getKey());
            int[] cells = java.util.Arrays.copyOf(e.getValue(), cn);
            int floor = cells[0];
            for (int c = 1; c < cn; c++) if (tile.groundM[cells[c]] < tile.groundM[floor]) floor = cells[c];
            double floorM = tile.poolFloorM[floor], depth = tile.poolSpillM[floor] - floorM;
            float[] hAbove = new float[cn];
            for (int c = 0; c < cn; c++) {
                hAbove[c] = (float) Math.max(0.0, tile.groundM[cells[c]] - floorM);
                labelDepth[cells[c]] = (float) depth;
            }
            RegionalSample r = st.regionalAt(floor);
            double uRim = rimWind(r), lowR = clamp01(r.cloudLow + r.fog), mid = r.cloudMid, snow = st.snowCover[floor];
            double low = clamp01(lowR + prevFog[floor]);
            boolean nt = shade[floor];
            double plainS = MicroState.plainShare(physical, r.surfaceInversionK, lowR, mid);
            Pool p = new Pool(e.getKey(), cells, hAbove, floor, floorM, tile.groundM[floor], MicroState.dtSat(depth), plainS);
            p.dInv = Math.min(depth, MicroState.hInv(uRim));
            double heat = MicroState.rescaleForDepth(st.heatDeficitJm2[floor], st.dInvM[floor], p.dInv);
            if (depth > 10.0 * (1 - MicroState.HYSTERESIS)) {
                double hs = nt ? 0.0 : sensible(r, sun, cosZ, tile.albedo[floor], snow);
                if (persistentGate(r, month, snow)) hs = Math.min(hs, MicroState.PERSISTENT_HS_CAP);
                double dtGame = dt;
                if (first && nt) dtGame = ticksSinceSunset(tod, sun) / 20.0;           // spin-up: tonight's cooling so far
                double dtEarth = dtGame * 72.0 * (nt ? sun.kNight() : sun.kDay());
                heat = MicroState.stepHeat(heat, nt, tile.taf[floor], depth, uRim, low, mid, snow, hs, dtEarth);
            } else heat = 0.0;
            p.heat = heat;
            byte lab = MicroState.label(st.label[floor], depth, p.relK(), 0.0);
            p.pool = lab == 1;
            st.label[floor] = lab == 1 ? (byte) 1 : 0;
            isFloor[floor] = true;
            p.apply(st);
            st.pools.add(p);
            if (p.pool) pools.add(new double[]{floor, floorM, p.dInv, p.relK(), MicroState.fCloud(lowR, mid), MicroState.fWind(uRim), nt ? 1 : 0});
        }
        // open valleys (no closed rim): D_eff = OPEN_C·V_d of the valley floor, part of the cold air drains away;
        // each cell carries the budget of its own valley floor and takes the profile at its height above that floor
        for (int k = 0; k < n; k++) {
            if (closed[k]) continue;
            byte wk = tile.waterKind[k];
            double hv = Math.max(0.0, tile.groundM[k] - tile.valleyFloorM[k]);
            double vdF = tile.valleyDepthM[k] + hv;                                // V_d of the floor (the 5 km mean is smooth)
            double depth = MicroState.OPEN_C * vdF;
            // cells far above their floor's inversion top have neither pool nor belt
            if (wk == SEA || wk == LAKE || depth <= 10.0 * (1 - MicroState.HYSTERESIS) || hv > 2.0 * depth) {
                st.heatDeficitJm2[k] = 0f;
                st.dInvM[k] = 0f;
                continue;
            }
            labelDepth[k] = (float) depth;
            RegionalSample r = st.regionalAt(k);
            double uRim = rimWind(r), lowR = clamp01(r.cloudLow + r.fog), mid = r.cloudMid, snow = st.snowCover[k];
            double low = clamp01(lowR + prevFog[k]);
            boolean nt = shade[k];
            double dInv = Math.min(depth, MicroState.hInv(uRim));
            double heat = MicroState.rescaleForDepth(st.heatDeficitJm2[k], st.dInvM[k], dInv);
            double hs = nt ? 0.0 : sensible(r, sun, cosZ, tile.albedo[k], snow);
            if (persistentGate(r, month, snow)) hs = Math.min(hs, MicroState.PERSISTENT_HS_CAP);
            double dtGame = dt;
            if (first && nt) dtGame = ticksSinceSunset(tod, sun) / 20.0;
            double dtEarth = dtGame * 72.0 * (nt ? sun.kNight() : sun.kDay());
            double taf = Math.max(1.0, Math.min(2.5, 1.0 + vdF / 500.0));
            heat = MicroState.stepHeat(heat, nt, taf, depth, uRim, low, mid, snow, hs, dtEarth, MicroState.OPEN_DRAIN);
            st.heatDeficitJm2[k] = (float) heat;
            st.dInvM[k] = (float) dInv;
            double plainS = MicroState.plainShare(physical, r.surfaceInversionK, lowR, mid);
            double rel = MicroState.poolDeficitK(heat, dInv, MicroState.dtSat(depth)) * (1.0 - plainS);
            double prof = Math.max(0.0, 1.0 - hv / Math.max(1.0, dInv));
            st.poolDeltaK[k] = (float) (-rel * prof);
            if (prof > 0 && rel > 0) st.poolTopM[k] = (float) (tile.valleyFloorM[k] + dInv);
            // the open valley's thermal belt on the sidewalls at its inversion top
            if (nt && rel >= 0.5) {
                double b = MicroState.beltK(hv, dInv, MicroState.fCloud(lowR, mid), MicroState.fWind(uRim))
                        * MicroState.smoothstep(2.0, 5.0, tile.slope[k]);
                if (b > st.beltK[k]) st.beltK[k] = (float) b;
            }
        }
        // thermal belt on the slopes around each closed pool at its inversion top (fading out from 3 to 4 km)
        for (double[] p : pools) {
            if (p[6] == 0 || p[3] < 0.5) continue;
            int f = (int) p[0], fi = f % nx, fj = f / nx, rad = (int) Math.ceil(4000.0 / g.cellM);
            for (int j = Math.max(0, fj - rad); j <= Math.min(nz - 1, fj + rad); j++) {
                for (int i = Math.max(0, fi - rad); i <= Math.min(nx - 1, fi + rad); i++) {
                    int q = g.idx(i, j);
                    double h = tile.groundM[q] - p[1], dist = Math.hypot(i - fi, j - fj) * g.cellM;
                    if (h < 0 || dist > 4000.0) continue;
                    double b = MicroState.beltK(h, p[2], clamp01(p[4]), p[5]) * MicroState.smoothstep(2.0, 5.0, tile.slope[q])
                            * (1.0 - MicroState.smoothstep(3000.0, 4000.0, dist));
                    if (b > st.beltK[q]) st.beltK[q] = (float) b;
                }
            }
        }
        for (int k = 0; k < n; k++) {
            st.poolBeltK[k] = st.poolDeltaK[k] + st.beltK[k];
            if (!isFloor[k]) st.label[k] = MicroState.label(st.label[k], labelDepth[k], -st.poolDeltaK[k], st.beltK[k]);
            poolFog(st, tile, k);
        }

        // ---- per-cell winds and the local and meso temperature terms ----
        double clearSun = sun.up() ? 1.0 : 0.0;
        for (int j = 0; j < nz; j++) {
            for (int i = 0; i < nx; i++) {
                int k = g.idx(i, j);
                RegionalSample r = st.regionalAt(k);
                byte wk = tile.waterKind[k];
                boolean water = wk == SEA || wk == LAKE;
                double low = clamp01(r.cloudLow + r.fog), mid = r.cloudMid, high = r.cloudHigh;
                double cover = SunModel.totalCover(low, mid, high), beam = SunModel.beamTransmission(low, mid, high);
                double vFree = Math.hypot(r.u850, r.v850), fade = MicroState.thermalFade(vFree, cover);
                double u10 = r.u10, v10 = r.v10, sp10 = Math.hypot(u10, v10);
                double du = 0, dv = 0, local = 0, meso = 0, rh = 0, conv = 0;

                // slope winds: katabatic in shadow, anabatic in sun (along the fall line)
                double slope = tile.slope[k];
                if (!water && slope > SLOPE_WIND_DEG) {
                    double a = Math.toRadians(tile.aspectDeg[k]), fx = Math.sin(a), fz = -Math.cos(a);
                    if (shade[k] || cosI[k] <= 0f) {
                        double dTheta = 2.0 + 3.0 * MicroState.fCloud(low, mid) * MicroState.fWind(rimWind(r));
                        double uk = MicroState.katabatic(dTheta, 30.0, slope) * fade;
                        du += uk * fx;
                        dv += uk * fz;
                    } else {
                        double ua = MicroState.anabatic(cosI[k], beam) * fade;
                        du -= ua * fx;
                        dv -= ua * fz;
                    }
                }
                // valley wind along the up-valley axis
                double vd = tile.valleyDepthM[k];
                if (!water && vd > 100.0) {
                    double w = clamp01(vd / 300.0);
                    double vw = MicroState.valleyWind(tile.taf[k], MicroState.valleyPhase(tod)) * fade * w;
                    du += vw * tile.valleyAxisX[k];
                    dv += vw * tile.valleyAxisZ[k];
                }
                // sea breeze, land breeze, coastal moderation of the diurnal range
                double tAnom = r.t2C - r.t2DailyMeanC;
                double dCoast = tile.coastDistM[k], seaDtr = 0;
                if (Float.isFinite(tile.coastDistM[k])) {
                    double tMarine = r.source <= 2 && Float.isFinite(r.sstC) ? r.sstC : r.t2DailyMeanC;
                    if (!water) {
                        seaDtr = -0.6 * Math.exp(-dCoast / MicroState.DTR_SEA_M) * tAnom;
                        double nOnX = -tile.coastNx[k], nOnZ = -tile.coastNz[k];
                        double dTls = r.t2C - tMarine;
                        double uOff = -(u10 * nOnX + v10 * nOnZ);
                        double opp = MicroState.opposed(uOff);
                        double xf = MicroState.breezeReachM(dTls, r.t2DailyMeanC) * MicroState.breezePhase(tod) * opp;
                        if (dTls > 0 && xf > 1.0) {
                            double usb = MicroState.breezeSpeed(dTls) * opp;
                            if (dCoast < xf) {
                                double f = 1.0 - dCoast / xf, sp = usb * Math.sqrt(f);
                                double veer = Math.toRadians(40.0) * MicroState.smoothstep(8000, 12000, tod);
                                double bu = nOnX * Math.cos(veer) - nOnZ * Math.sin(veer), bv = nOnZ * Math.cos(veer) + nOnX * Math.sin(veer);
                                du += sp * bu;
                                dv += sp * bv;
                                meso += -0.6 * dTls * f;
                                rh += 0.15 * f;
                            }
                            double xBand = (dCoast - xf) / 1500.0;
                            conv = Math.max(conv, Math.min(2.5, usb * 0.4) * Math.exp(-xBand * xBand));
                        }
                        if (dCoast < 10_000.0) {
                            double lb = MicroState.landBreeze(tod, tMarine - r.t2C) * Math.exp(-dCoast / 5000.0) * MicroState.opposed(-uOff);
                            du -= lb * nOnX;
                            dv -= lb * nOnZ;
                        }
                    } else if (wk == SEA) seaDtr = -0.6 * tAnom;
                }
                // lakes: diurnal-range moderation, lake breeze, lee shore
                double dLake = tile.lakeDistM[k], lakeWidth = tile.lakeWidthM[k];
                if (Float.isFinite(tile.lakeDistM[k]) && lakeWidth > 2000.0) {
                    double lst = r.source <= 2 && Float.isFinite(r.lakeSurfaceC) ? r.lakeSurfaceC : r.t2DailyMeanC;
                    double wf = Math.min(1.0, lakeWidth / 20_000.0);
                    double lakeDtr = -0.6 * Math.exp(-dLake / MicroState.DTR_LAKE_M) * tAnom * wf;
                    if (Math.abs(lakeDtr) > Math.abs(seaDtr)) seaDtr = lakeDtr;      // the stronger moderation wins
                    if (!water && dLake > 0) {
                        double[] gl = gradient(tile.lakeDistM, g, i, j);
                        double gl2 = Math.hypot(gl[0], gl[1]);
                        if (gl2 > 1e-6) {
                            double nOnX = -gl[0] / gl2, nOnZ = -gl[1] / gl2;          // towards the lake
                            double dT = r.t2C - lst;
                            double uOff = (u10 * nOnX + v10 * nOnZ);                // wind towards the lake = offshore
                            double opp = MicroState.opposed(uOff);
                            double xf = Math.min(lakeWidth / 2.0, MicroState.breezeReachM(dT, r.t2DailyMeanC))
                                    * MicroState.breezePhase(tod) * opp;
                            if (dT > 0 && dLake < xf) {
                                double f = 1.0 - dLake / xf, sp = MicroState.breezeSpeed(dT, 150.0) * wf * opp * Math.sqrt(f);
                                du -= sp * nOnX;
                                dv -= sp * nOnZ;
                                meso += -0.4 * dT * f * wf;
                                rh += 0.1 * f;
                            }
                            // lee shore: the wind carries the lake's temperature onto the shore
                            if (sp10 > 2.0 && uOff < -0.5 * sp10)
                                meso += -MicroState.LEE_SHORE_K * Math.exp(-dLake / MicroState.LEE_SHORE_M) * (r.t2C - lst) * wf;
                        }
                    }
                }
                meso += seaDtr;
                // aspect (sun on the slope), wetlands and rivers by day, sub-cell snow
                if (sun.up() && !water) {
                    double ct = Math.max(cosZ, 1e-3);
                    double asp = MicroState.ASPECT_K * beam * clearSun
                            * Math.max(-1.0, Math.min(1.0, (cosI[k] - ct) / Math.max(0.2, ct)));
                    local += slope > 1.0 ? asp : 0.0;
                    double dayW = clamp01(cosZ / 0.5) * beam;
                    if (wk == WETLAND) {
                        local += MicroState.WET_K * dayW;
                        rh += 0.10;
                    } else if (wk == RIVER || wk == BANK) {
                        local += -0.5 * dayW;
                        rh += 0.05;
                    }
                }
                local += MicroState.SNOW_K * st.snowCover[k];
                // gap winds at saddles: cold-air damming of the adjoining pool drives the jet
                double gap = 1.0;
                if (tile.saddle[k]) {
                    double damK = 0, damD = 0;
                    for (int b = Math.max(0, j - 2); b <= Math.min(nz - 1, j + 2); b++)
                        for (int a = Math.max(0, i - 2); a <= Math.min(nx - 1, i + 2); a++) {
                            int q = g.idx(a, b);
                            if (-st.poolDeltaK[q] > damK) {
                                damK = -st.poolDeltaK[q];
                                damD = Float.isFinite(st.poolTopM[q]) ? st.poolTopM[q] - tile.groundM[q] : 0;
                            }
                        }
                    double dp = 1.2 * MicroState.G * Math.max(0.0, damD) * damK / MicroState.THETA_REF / 100.0;
                    gap = Math.max(1.0, Math.min(4.0, MicroState.gapWind(sp10, dp, 1.2) / Math.max(1.0, sp10)));
                }
                // downslope windstorm on lee slopes (Fr 0.5-1.5, crest wind ≥ 15 m/s, stable layer near the crest)
                double ds = 0, betaUp = 0;
                double uC = Math.hypot(r.u850, r.v850);
                if (uC > 1e-3) {
                    double upAz = Math.toDegrees(Math.atan2(-r.u850, r.v850));        // bearing the wind comes from
                    betaUp = horizonAt(tile, k, (upAz + 360.0) % 360.0);
                }
                if (uC >= 15.0 && slope > 3.0 && !water) {
                    double a = Math.toRadians(tile.aspectDeg[k]), fx = Math.sin(a), fz = -Math.cos(a);
                    double along = (fx * r.u850 + fz * r.v850) / uC;
                    double gamma = r.gammaThetaKPerKm > 0 ? r.gammaThetaKPerKm / 1000.0 : 0.003;
                    double nB = Math.sqrt(MicroState.G / MicroState.THETA_REF * gamma);
                    double relief = Math.max(200.0, Math.tan(Math.toRadians(betaUp)) * 2500.0);
                    double fr = uC / (nB * relief);
                    if (along > 0.5 && fr >= 0.5 && fr <= 1.5) ds = Math.max(0.0, 0.5 + 1.0 * (1.0 - 2.0 * Math.abs(fr - 1.0)));
                }
                // lee loading of snow by exposure (normalised to a mean of 1 per L3 cell in finish)
                double expo = Math.max(-1.0, Math.min(1.0, tile.tpi1M[k] / 100.0));
                double sf = 1.0 + 0.6 * MicroState.smoothstep(3.0, 10.0, sp10) * (-expo + 0.5 * MicroState.smoothstep(5.0, 25.0, betaUp));
                st.snowRaw[k] = (float) Math.max(0.3, Math.min(2.0, sf));

                st.du10[k] = (float) du;
                st.dv10[k] = (float) dv;
                st.localK[k] = (float) local;
                st.mesoK[k] = (float) meso;
                st.dRh[k] = (float) Math.min(0.3, rh);
                st.convergence[k] = (float) conv;
                st.cumulusLine[k] = (float) (clamp01(conv / 2.5) * (sun.up() ? 1 : 0) * clamp01((rhOf(r) - 0.4) / 0.3));
                st.gapFactor[k] = (float) gap;
                st.speedUpDS[k] = (float) ds;
                st.shelter[k] = (float) Math.max(0.2, 1.0 - 0.8 * MicroState.smoothstep(5.0, 35.0, betaUp));
            }
        }
    }

    /**
     * The zero-mean rule (§6.7) and the slew limit over a set of tiles: local terms lose their L3-cell mean, the pool
     * family its mean when handed back to a physical L3, meso terms are kept; dT2 moves at most 2 K per 100 ticks;
     * the snow factor is normalised to a mean of 1 per L3 cell.
     */
    public static void finish(List<State> states, double dtSec) {
        // one heat budget per closed depression across tiles: the tile that holds the depression's lowest cell owns it
        if (states.size() > 1) {
            HashMap<Long, Pool> owner = new HashMap<>();
            for (State st : states)
                for (Pool p : st.pools) {
                    Pool o = owner.get(p.key);
                    if (o == null || p.localLowM < o.localLowM) owner.put(p.key, p);
                }
            for (State st : states)
                for (Pool p : st.pools) {
                    Pool o = owner.get(p.key);
                    if (o == p || (o.heat == p.heat && o.dInv == p.dInv && o.pool == p.pool)) continue;
                    p.heat = o.heat;
                    p.dInv = o.dInv;
                    p.pool = o.pool;
                    p.apply(st);
                    st.label[p.floorCell] = p.pool ? (byte) 1 : 0;
                    for (int q : p.cells) st.poolBeltK[q] = st.poolDeltaK[q] + st.beltK[q];
                }
        }
        HashMap<Long, double[]> sums = new HashMap<>();
        for (State st : states) {
            Grid2 g = st.grid;
            for (int k = 0; k < g.size(); k++) {
                double[] s = sums.computeIfAbsent(l3Key(g.xOf(k % g.nx), g.zOf(k / g.nx)), x -> new double[4]);
                s[0] += st.localK[k];
                s[1] += st.poolBeltK[k];
                s[2] += st.snowRaw[k];
                s[3] += 1;
            }
        }
        double maxStep = MicroState.SLEW_K_PER_5S * Math.max(0.0, dtSec) / 5.0;
        for (State st : states) {
            Grid2 g = st.grid;
            for (int k = 0; k < g.size(); k++) {
                double[] s = sums.get(l3Key(g.xOf(k % g.nx), g.zOf(k / g.nx)));
                double target = st.localK[k] - s[0] / s[3] + st.poolBeltK[k] - (st.handback ? s[1] / s[3] : 0.0) + st.mesoK[k];
                double prev = st.dT2K[k];
                st.dT2K[k] = (float) (st.started ? prev + Math.max(-maxStep, Math.min(maxStep, target - prev)) : target);
                st.snowFactor[k] = (float) (st.snowRaw[k] / Math.max(1e-6, s[2] / s[3]));
            }
            st.started = true;
        }
    }

    /** The micro terms at (xM, zM) on top of the regional sample {@code r} (source 1); neutral outside the tile. */
    public static void sample(TerrainIndices.Tile tile, State state, RegionalSample r, long clock, double xM, double zM,
                              MicroSample out) {
        Grid2 g = state.grid;
        if (!g.contains(xM, zM) || !state.started) {
            Stubs.neutral(out);
            return;
        }
        int i = Math.min(g.nx - 1, (int) ((xM - g.x0M) / g.cellM)), j = Math.min(g.nz - 1, (int) ((zM - g.z0M) / g.cellM));
        int k = g.idx(i, j);
        out.source = 1;
        out.generation = state.generation;
        double ground = g.bilinear(tile.groundM, xM, zM);
        out.groundM = (float) ground;
        out.tpiM = tile.tpi1M[k];
        out.fillDepthM = tile.fillDepthM[k];
        out.svf = tile.svf[k];
        out.canopyM = tile.canopyM[k];
        out.z0M = tile.z0M[k];
        out.albedo = tile.albedo[k];
        for (int d = 0; d < 8; d++) out.horizonDeg[d] = tile.horizonDeg[8 * k + d];
        double dT2 = g.bilinear(state.dT2K, xM, zM);
        out.poolDeltaK = state.poolDeltaK[k];
        out.poolTopM = state.poolTopM[k];
        double drh = state.dRh[k];
        out.du10 = g.bilinear(state.du10, xM, zM);
        out.dv10 = g.bilinear(state.dv10, xM, zM);
        float vd = tile.valleyDepthM[k];
        out.channelAxisX = tile.valleyAxisX[k];
        out.channelAxisZ = tile.valleyAxisZ[k];
        out.channelWeight = vd > 150f ? (float) clamp01(vd / 300.0) : 0f;
        out.speedUpDS = state.speedUpDS[k];
        out.shelter = state.shelter[k];
        out.gapFactor = state.gapFactor[k];
        out.fog = state.fog[k];
        out.fogTopM = state.fogTopM[k];
        out.cumulusLine = state.cumulusLine[k];
        out.convergence = state.convergence[k];
        out.snowFactor = state.snowFactor[k];
        byte wk = tile.waterKind[k];
        out.waterKind = wk;
        out.coastDistM = tile.coastDistM[k];
        out.coastNx = tile.coastNx[k];
        out.coastNz = tile.coastNz[k];
        out.lakeSurfaceC = wk == LAKE ? (r.source <= 2 ? r.lakeSurfaceC : r.t2DailyMeanC) : Float.NaN;

        // canopy (below the canopy top only): T_max −4 K·c_f by day, T_min +1 K·c_f at night
        SunState sun = SunModel.forWorld(SolarTime.localClockAtMetres(clock, xM), phi(r), ground);
        double low = clamp01(r.cloudLow + r.fog), cover = SunModel.totalCover(low, r.cloudMid, r.cloudHigh);
        double cf = clamp01(tile.canopyM[k] / 18.0);
        if (cf > 0) {
            double dayW = sun.up() ? clamp01(sun.sinAltitude() / 0.5) * SunModel.beamTransmission(low, r.cloudMid, r.cloudHigh) : 0.0;
            double nightW = sun.up() ? 0.0 : 1.0 - 0.7 * cover;
            dT2 += cf * (MicroState.CANOPY_DAY_K * dayW + MicroState.CANOPY_NIGHT_K * nightW);
            drh += 0.07 * cf;
        }
        out.dT2K = (float) dT2;
        out.dRh = (float) drh;

        // wind-driven diagnostics at the point
        double u = r.u10 + out.du10, v = r.v10 + out.dv10, sp = Math.hypot(u, v) * out.shelter;
        double tC = r.t2C + dT2;
        double snow = snowCover(r, ground);
        boolean fresh = r.precipMmH > 0.05 && r.t2C < 0.5;
        out.blowingSnow = (float) MicroState.blowingSnow(sp, tC, fresh, snow > 0.5);
        boolean inCloud = (ground >= r.cloudBaseM && ground <= r.cloudTopM && r.cloudLow > 0.5) || r.capCloud > 0.5
                || out.fog > 0.5 || r.fog > 0.5;
        out.rimeMmH = (float) MicroState.rimeMmH(inCloud, tC, sp, r.capCloud > 0.5 ? 0.3 : 0.2);
        double tSkin = r.source <= 2 || (r.provenance & RegionalSample.PROV_COLUMN) != 0 ? r.tSkinC + dT2 : tC - (sun.up() ? 0.0 : 2.0 * (1 - cover));
        out.hoar = MicroState.hoar(cover, sp, tSkin, frostPoint(r));
        // sea fog over cold water (advection fog) when the air's dew point exceeds the sea surface
        out.seaFog = 0f;
        out.seaFogTopM = Float.NaN;
        if ((wk == SEA || (Float.isFinite(out.coastDistM) && out.coastDistM < 3000f)) && r.source <= 2 && Float.isFinite(r.sstC)) {
            double sf = clamp01((dewPoint(r) - r.sstC - 0.5) / 2.0);
            if (sf > 0) {
                out.seaFog = (float) sf;
                out.seaFogTopM = (float) (Math.max(0.0, ground) + 300.0);
            }
        }
        // waves from the fetch all round (CEM fetch-limited growth, capped at full development): the wind raises waves up to
        // 90 degrees off its own way, by cos^2, each over the open water it has (Seymour 1977). With the wind along a coast
        // those from the open side are the high ones, and the sea runs at a slant towards the shore
        out.onshore = Float.isFinite(out.coastDistM) && out.coastDistM < 20_000f && (u * out.coastNx + v * out.coastNz) < 0;
        double spd = Math.hypot(u, v);
        if ((wk == SEA || wk == LAKE) && spd > 0.5) {
            double bearing = (Math.toDegrees(Math.atan2(-u, v)) + 360.0) % 360.0;
            double e = 0, all = 0, ex = 0, ez = 0, per = 9.81 / (spd * spd);
            for (int d = 0; d < 16; d++) {
                double off = Math.toRadians(22.5 * d - bearing), c = Math.cos(off);
                if (c <= 1e-6) continue;
                // the energy (as Hs^2 in U^2/g) the wind gives over this way's water
                double ed = c * c * Math.min(0.2433 * 0.2433, 0.0016 * 0.0016 * per * FETCH_M[tile.fetchLog[16 * k + d] & 0xff]);
                all += c * c;
                e += ed;
                ex -= ed * WAY_X[d];
                ez -= ed * WAY_Z[d];
            }
            e /= all;
            double gf = e / (0.0016 * 0.0016);
            out.fetchM = (float) (gf / per);
            out.waveHs = (float) (Math.sqrt(e) / per);
            out.wavePeriodS = (float) (Math.min(8.134, 0.2857 * Math.cbrt(gf)) * spd / 9.81);
            out.waveDirDeg = e > 0 ? (float) Math.toDegrees(Math.atan2(ez, ex)) : Float.NaN;
        } else {
            out.fetchM = 0f;
            out.waveHs = 0f;
            out.wavePeriodS = 0f;
            out.waveDirDeg = Float.NaN;
        }
        out.swellHs = 0f;
        out.swellPeriodS = 0f;
        out.swellDirDeg = 0f;
    }

    /** Radiation fog or stratus in a pool where its air reaches saturation. */
    private static void poolFog(State st, TerrainIndices.Tile tile, int k) {
        if (!(st.poolDeltaK[k] < -0.5f)) return;
        RegionalSample r = st.regionalAt(k);
        double t = r.t2C + st.poolDeltaK[k], td = dewPoint(r);
        double fg = clamp01((td - t + 0.5) / 1.5);
        if (fg > 0) {
            st.fog[k] = (float) fg;
            double top = Float.isFinite(st.poolTopM[k]) ? st.poolTopM[k] - tile.groundM[k] : 10.0;
            st.fogTopM[k] = (float) (tile.groundM[k] + 0.6 * Math.max(10.0, top));
        }
    }

    // ---- helpers ----

    static long l3Key(double xM, double zM) {
        long a = (long) Math.floor(xM / L3_CELL_M), b = (long) Math.floor(zM / L3_CELL_M);
        return (a << 32) ^ (b & 0xffffffffL);
    }

    /** Horizon angle (degrees) of a cell towards the given bearing, interpolated between the 8 stored directions. */
    static double horizonAt(TerrainIndices.Tile tile, int k, double bearingDeg) {
        double f = ((bearingDeg % 360.0) + 360.0) % 360.0 / 45.0;
        int a = (int) Math.floor(f) & 7, b = (a + 1) & 7;
        double w = f - Math.floor(f);
        return (1 - w) * tile.horizonDeg[8 * k + a] + w * tile.horizonDeg[8 * k + b];
    }

    /** Snow cover 0..1 at a ground height from the regional snowpack per elevation band (10 mm SWE = full cover). */
    static double snowCover(RegionalSample r, double groundM) {
        double swe;
        if (groundM <= r.bandHeightM[0]) swe = r.sweMm[0];
        else if (groundM >= r.bandHeightM[3]) swe = r.sweMm[3];
        else {
            int b = 0;
            while (b < 2 && groundM > r.bandHeightM[b + 1]) b++;
            double span = Math.max(1e-3, r.bandHeightM[b + 1] - r.bandHeightM[b]);
            double w = (groundM - r.bandHeightM[b]) / span;
            swe = r.sweMm[b] + w * (r.sweMm[b + 1] - r.sweMm[b]);
        }
        return clamp01(swe / 10.0);
    }

    /** Wind at the rim of a hollow (~100 m above the floor on a stable night): 1.3 × the 10 m wind. */
    static double rimWind(RegionalSample r) {
        return 1.3 * Math.hypot(r.u10, r.v10);
    }

    /**
     * Share of the absorbed global radiation that heats a pool's air by day under the legacy view: the floor's own flux
     * (~22 %) plus the sunlit sidewalls' (Whiteman 1982), so a basin clears 2-5 h after sunrise.
     */
    static final double SENSIBLE_SHARE = 0.28;

    /** Daytime sensible heat flux (W/m²): the regional SEB when physical, else SENSIBLE_SHARE of the absorbed global radiation. */
    static double sensible(RegionalSample r, SunState sun, double cosZ, double albedo, double snow) {
        if (r.source <= 2 || (r.provenance & RegionalSample.PROV_COLUMN) != 0) return Math.max(0.0, r.sensibleWm2);
        if (!sun.up()) return 0.0;
        double low = clamp01(r.cloudLow + r.fog);
        double glob = sun.globalClear() * SunModel.globalFactor(SunModel.radiativeCover(low, r.cloudMid, r.cloudHigh));
        double alb = snow > 0.5 ? 0.75 : albedo;
        return SENSIBLE_SHARE * (1 - alb) * glob;
    }

    /**
     * Persistent winter pool gate (§6.2): December-February, snow, high pressure and warm air aloft. RegionalSample has no
     * p′ or θ850 anomaly, so the proxies are: no precipitation and no front nearby, and an elevated inversion
     * ({@code invDThetaK > 1} or a surface inversion > 2 K).
     */
    static boolean persistentGate(RegionalSample r, int month, double snow) {
        boolean winter = month == 11 || month == 0 || month == 1;
        boolean quiet = r.precipMmH < 0.05 && (r.frontType == 0 || !(Math.abs(r.frontDistKm) < 300f));
        return winter && snow > 0.5 && quiet && (r.invDThetaK > 1f || r.surfaceInversionK > 2f);
    }

    static double ticksSinceSunset(double tod) {
        return tod >= 12000 ? tod - 12000 : 0.0;                                 // sunset at tick 12000 (18:00)
    }

    /**
     * Clock ticks since the sun set, for the spin-up of tonight's cooling: under the fixed vanilla day sunset is 18:00;
     * under the climate sun it is the local sunset (12 h + half the day), and in polar night (no sunset for days) at
     * most half a day, the fixed day's longest spin-up. 0 while the sun is up (ground in terrain shade).
     */
    static double ticksSinceSunset(double tod, SunState sun) {
        if (!SunModel.climateMode()) return ticksSinceSunset(tod);
        if (sun.up()) return 0.0;
        double half = sun.dayLengthH() / 2.0;
        if (half <= 0) return 12000.0;
        double since = sun.hourOfDay() - (12.0 + half);
        if (since < 0) since += 24.0;
        return Math.min(12.0, Math.max(0.0, since)) * 1000.0;
    }

    static double phi(RegionalSample r) {
        // a planet: the true signed latitude (the sun of the south has the southern seasons and stands in the north)
        if (com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active() && !Float.isNaN(r.phiEffDeg)) return r.phiEffDeg;
        return r.phiEffDeg > 0f ? r.phiEffDeg : 45.0;
    }

    static double dewPoint(RegionalSample r) {
        double p = Thermo.pressure(Math.max(-400.0, r.groundM));
        return Thermo.dewPointFromE(Thermo.eFromQ(Math.max(1e-6, r.q2), p));
    }

    static double rhOf(RegionalSample r) {
        return Thermo.rh(r.q2, r.t2C, Thermo.pressure(Math.max(-400.0, r.groundM)));
    }

    /** Frost point (°C): the inverse of the saturation pressure over ice. */
    static double frostPoint(RegionalSample r) {
        double p = Thermo.pressure(Math.max(-400.0, r.groundM));
        double l = Math.log(Math.max(1e-9, Thermo.eFromQ(Math.max(1e-6, r.q2), p)) / 6.1115);
        return 272.55 * l / (22.452 - l);
    }

    /** The fetch (m) of each {@link TerrainIndices#fetchCode}, and the 16 directions the water lies in (x east, z south). */
    private static final double[] FETCH_M = new double[256], WAY_X = new double[16], WAY_Z = new double[16];

    static {
        for (int q = 0; q < 256; q++) FETCH_M[q] = 100.0 * (Math.pow(2.0, q / 20.0) - 1.0);
        for (int d = 0; d < 16; d++) {
            WAY_X[d] = Math.sin(2 * Math.PI * d / 16.0);
            WAY_Z[d] = -Math.cos(2 * Math.PI * d / 16.0);
        }
    }

    /** Decodes a fetch byte. */
    public static double fetchM(byte q) {
        return FETCH_M[q & 0xff];
    }

    private static double[] gradient(float[] f, Grid2 g, int i, int j) {
        int a0 = Math.max(0, i - 1), a1 = Math.min(g.nx - 1, i + 1), b0 = Math.max(0, j - 1), b1 = Math.min(g.nz - 1, j + 1);
        double fx = fin(f[g.idx(a1, j)]) - fin(f[g.idx(a0, j)]), fz = fin(f[g.idx(i, b1)]) - fin(f[g.idx(i, b0)]);
        return new double[]{a1 > a0 ? fx / ((a1 - a0) * g.cellM) : 0, b1 > b0 ? fz / ((b1 - b0) * g.cellM) : 0};
    }

    private static double fin(float x) {
        return Float.isFinite(x) ? x : 1e7;
    }

    static double clamp01(double x) {
        return x < 0 ? 0 : x > 1 ? 1 : x;
    }
}
