package com.github.xandergos.terraindiffusionmc.lem;

import java.util.Arrays;
import java.util.stream.IntStream;

/**
 * Tectonic uplift and fluvial erosion at the scale of continents (Cordonnier, Braun, Cani, Benes, Galin, Peytavie
 * and Guérin 2016, "Large Scale Terrain Generation from Tectonic Uplift and Fluvial Erosion", Computer Graphics Forum
 * 35(2)), on a longitude/latitude grid that repeats east-west (a planet), with flexural isostasy.
 *
 * <p>Two grids. The <b>plates' grid</b> (coarse, 30 km) carries what is smooth: thickening, the load, its flexure,
 * the climate. The <b>erosion grid</b> (fine) carries the ground: its rivers, valleys and ridges. The fine grid runs
 * at half its resolution through the distant past and at full resolution for the last steps.
 *
 * <p>Each time step:
 * <ol>
 *   <li><b>Uplift</b>: the crust thickens at the given rates (m/Myr, from the plate tectonics) and loses what
 *   erosion took in the last step; the surface answers that change of load by flexural isostasy: a thin elastic
 *   plate over the mantle (point-load deflection {@code kei(r/alpha)}, Hetényi 1946; Brotchie and Silvester 1969),
 *   so a wide load sinks by {@code rho_c / rho_m} of itself (Airy), a narrow one is held up by the plate, the ground
 *   next to a growing range sinks into a foreland basin with a forebulge beyond, and the ground round an eroding
 *   range rebounds. {@link Structure} divides the thickening between thrust sheets and massifs.</li>
 *   <li><b>Routing</b>: Priority-Flood (Barnes, Lehman and Mulla 2014) from the sea, on a bucket queue; ground below
 *   its outlet is filled to the grade of an alluvial river ({@link Params#agrade}), so basins are plains that fall
 *   towards their outlet; each cell drains to its steepest lower neighbour (single flow direction, as Fastscape and
 *   Cordonnier et al.), and the cells are put in Braun and Willett's (2013) stack: catchment by catchment, each cell
 *   after the one it drains to, so that catchments can be worked on side by side.</li>
 *   <li><b>Discharge</b>: Q = sum of upstream runoff x true cell area. In the last steps the rain is redistributed
 *   by the ground itself ({@link OrographicRain}, Smith and Barstad 2004): wet windward flanks wear down faster than
 *   dry lee ones, so ranges are asymmetric.</li>
 *   <li><b>Stream-power incision</b>, solved implicitly receivers first (Braun and Willett 2013, Fastscape):
 *   {@code dz/dt = U - K F(Q^m S)}, n = 1, with the smooth threshold {@code F(x) = x - x_c (1 - exp(-x/x_c))}
 *   (Shobe, Tucker and Barnhart 2017) as Tadpole solves it ({@link LandscapeEvolution#solveX}). The threshold makes
 *   low, gentle relief wear down far more slowly than steep ranges (Baldwin, Whipple and Tucker 2003), so old orogens
 *   last hundreds of Myr as low mountains. A filled basin is cut down with its outlet in the same step (an
 *   antecedent river keeps pace with the range that rises across it).</li>
 * </ol>
 * The surface computed is that of the rivers. The mean height of a cell adds the hillslopes and side valleys inside
 * it, whose relief follows the erosion rate ({@link #localRelief}, Montgomery and Brandon 2002).
 *
 * <p>Deterministic: the parallel parts write only their own cells, whatever the number of threads.
 */
public final class ContinentalErosion {
    private ContinentalErosion() {
    }

    /** The plates' grid: w columns (periodic), h rows; spacing and cell area per row. */
    public static final class Grid {
        public int w, h;
        /** North-south spacing (m). */
        public double dy;
        /** East-west spacing per row (m), and true cell area per row (m2). */
        public double[] dx, area;
    }

    /** The erosion grid: {@code stride} of its cells per cell of the plates' grid each way. */
    public static final class Fine {
        public int w, h, stride;
        /** Fine row of the plates' grid's row 0 (may be negative); column 0 is column 0. */
        public int row0;
        /** Spacing north-south (m), and east-west per row (m). */
        public double dy;
        public double[] dx;
        /** Land the run works on (row-major); every other cell is sea or ice at the base level 0. */
        public boolean[] land;
    }

    /** Crustal thickening rates, on the plates' grid. */
    public interface Thickening {
        /** Mean thickening rate (m/Myr) of each cell over [t0, t1] (Myr, negative in the past), into {@code out}. */
        void rate(double t0, double t1, float[] out);

        /**
         * Change of the surface (m) over [t0, t1] that is not carried by a change of the crust's load (heat in the
         * lithosphere, dynamic topography, plume swells, the sinking of stretched lithosphere), added to {@code out};
         * none by default.
         */
        default void surface(double t0, double t1, float[] out) {
        }
    }

    /** What the plates' grid is too coarse to carry, at a cell of the erosion grid. */
    public interface Structure {
        /**
         * Into {@code out}: {share of the mean thickening this place gets (1 = the mean), erodibility factor, where the
         * thickening is read (m east, m north of the place), initial roughness (m)}.
         */
        void at(int row, int col, float[] out);
    }

    public static final class Params {
        /** Erodibility K (yr^-0.5 m^-0.5 for m = 0.5, discharge in m3/yr) of rock that is being deformed. */
        public double k = 2.0e-6;
        public double m = 0.5;
        /** Smooth-threshold scale of Q^m S (m^1.5 yr^-0.5). */
        public double omegaC = 15;
        /** Erodibility of crust that is not being deformed, as a share of that of an active belt. */
        public double kQuiet = 0.12;
        /**
         * Thickening (m/Myr) at which rock is as weak as an active belt's. 500 m/Myr of a 35 km crust is a strain rate of
         * 14e-9 per year; deforming regions strain at about 3 to 100e-9, the inside of plates at under 1e-9 (Kreemer,
         * Blewitt and Klein 2014).
         */
        public double weakAt = 500;
        /**
         * Grade of an alluvial river of 5e12 m3/yr along the grid; it goes with discharge to the -1/3. Real rivers: the
         * lower Amazon 2e-5 (6.6e12 m3/yr), the Volga 6e-5 (2.5e11), sand and gravel rivers of 1e9 about 4e-4; half
         * as much again here, for the bends the grid's straight lines leave out. A river loaded with more sediment than
         * those needs a steeper bed to carry it (Lane's balance; Engelund and Hansen 1967: about the square root of the
         * concentration): the megafans in front of young ranges are several times steeper than the plains of old land.
         */
        public double agrade = 3.3e-5;
        /** Sediment (share of the river's volume) the grade holds for (the Volga 4e-5, the Amazon 7e-5). */
        public double gradeLoad = 6e-5;
        /**
         * Weathering (m/Myr) of any ground in wet country, whatever its relief: the 0.01 mm/yr Montgomery and Brandon
         * (2002) find at no relief (old, flat shields lose 1 to 10 m/Myr); in proportion to P / (P + 0.5 m) elsewhere.
         */
        public double weather = 10;
        /**
         * How far below today's (m) the sea stood in the last step's mean: it swung between today's level and 120-130 m
         * below it through the ice ages, so rivers cut down to about half of that and silted their mouths up since.
         */
        public double lowstand = 60;
        /**
         * Until this time (Myr, negative) the freeboard is constant (Wise 1974): the height quiet crust loses to
         * erosion on average is given back to all the ground, which stands for the support (isostatic and dynamic) that
         * has kept the continents' place against the sea over the long past. Its size follows from the erosion and is
         * no parameter: a surface lowering by s needs a denudation of about s / (1 - rho_c / rho_m), 6 times as much.
         */
        public double freeboardTo = -60;
        /** The height (m) quiet crust starts from and so keeps; 0 = not kept. */
        public double freeboard = 0;
        /** How much (either way) the grain of the rocks favours one way down over another. */
        public double grain = 0.4;
        /**
         * What the air takes from open water in a year (m), by the temperature at sea level (degC) and the height (m):
         * lakes and the plains rivers cross lose it, so dry basins keep no way out. Null: no lake loses anything and
         * every basin overflows. Needs {@link #temperature}.
         */
        public java.util.function.DoubleBinaryOperator lakeEvap;
        /** Crust and mantle density ratio. */
        public double rhoRatio = 2700.0 / 3300.0;
        /**
         * Highest surface (m) thickening crust can be pushed to, and the band (m) below it over which thickening
         * fades: above it the crust spreads under its own weight as fast as the plates push (general knowledge), so
         * plateaus level off near 5 km.
         */
        public double zMax = 5500, zMaxBand = 2000;
        /**
         * Depth (km) below which the crust is hot enough to flow (about 700 degrees), on the plates' grid; null: nowhere.
         * And the viscosity (Pa s) of what lies below it; 0: it stands still. See {@link ContinentalErosion#relax}.
         */
        public float[] weakBelow;
        public double viscosity = Double.parseDouble(System.getProperty("td.planet.lemViscosity", "1e20"));
        /**
         * The plate's length {@code l = (D / (rho_m g))^(1/4)} (km) under a point load: 64 km for an elastic thickness of
         * 45 km (its flexural parameter under a line load is sqrt(2) l = 90 km); 28 km (15 km thick) where the
         * lithosphere is hot (arcs, back-arcs, plateaus over flat slabs).
         */
        public double alphaKm = 64, alphaHotKm = 28;
        /** How hot (0-1) the lithosphere of each cell of the plates' grid is, or null. */
        public float[] hot;
        /** Grid cells per flexure cell (each way). */
        public int flexBlock = 3;
        /** Time step boundaries (Myr, increasing, negative = past). */
        public double[] times;
        /** Time (Myr) from which the erosion grid runs at full resolution. */
        public double fineFrom = -40;
        /** Time (Myr) from which the rain follows the ground (null wind: never). */
        public double rainFrom = -20;
        /** Prevailing wind (m/s, east and north) at each row of the plates' grid, or null. */
        public double[] windU, windV;
        /** Sea-level temperature (degC) on the plates' grid (how much water the air holds), or null for 15. */
        public float[] temperature;
        public long seed;
        /** Cells of the plates' grid whose budget is printed at each step (tests), or null. */
        public int[] watch;
        /** Print the time of each part. */
        public boolean debug;
    }

    public static final class Result {
        /** Mean surface (m) of each cell of the erosion grid, rivers and hillslopes; 0 where it did not run. */
        public short[] surface;
        /** On the plates' grid: mean surface (m) over its land, erosion rate (m/Myr) now, drainage (m3/yr, the largest). */
        public float[] mean, erosionRate, drainage;
        /** Share of each cell of the plates' grid whose water never reaches the sea. */
        public float[] closed;
        /** On the plates' grid: how much the ground changes the rain (1 = not at all). */
        public float[] rain;
    }

    private static final int[] DR = {-1, -1, -1, 0, 0, 1, 1, 1};
    private static final int[] DC = {-1, 0, 1, -1, 1, -1, 0, 1};
    /** Width (m) of a flood bucket, and the elevation of the first. */
    private static final float BUCKET = 0.25f, BUCKET0 = -500f;

    /** The erosion grid at one resolution (every {@code s}-th cell of the fine grid), land cells only. */
    private static final class Level {
        final int s, w, h, n;
        final double dy;
        final double[] dx, diag;
        /** Index of each cell among the land cells, or -1; the cell of each land cell; first land cell of each row. */
        final int[] id, cell, rowAt;
        /** River level, filled surface (m), discharge (m3/yr), erodibility, the structure's four (offsets in 4 m), loss in the step (m). */
        final float[] z, zf, q, kk, um, kf, ero;
        final short[] we, wn;
        /** Rock cut in the last step (m), then the sediment on its way down (m3); its share of the river's volume. */
        final float[] sed, conc;
        /** The discharge (m3/yr) below which a river's bed is as steep as at this one: those that dry up. */
        float leastQ;
        /** The hollow a cell lies in (their number), or -1: hollows are numbered as the flood finds them. */
        final int[] hollow;
        int hollows;
        /** Where each cell drains: direction and cell (-1 the base level). */
        final byte[] dir;
        final int[] rec;
        /** The cells catchment by catchment, each after the one it drains to; slices of whole catchments (ends). */
        final int[] stack;
        int[] slices;
        /** Scratch, a byte a cell. */
        final byte[] mark;
        /** The landmasses shared out between a few parts (they flood side by side): each cell's, and its shore cells. */
        final byte[] part;
        final int[][] shore;

        Level(Fine f, int s) {
            this.s = s;
            w = f.w / s;
            h = (f.h + s - 1) / s;
            dy = f.dy * s;
            dx = new double[h];
            diag = new double[h];
            id = new int[w * h];
            rowAt = new int[h + 1];
            int m = 0;
            for (int r = 0; r < h; r++) {
                dx[r] = f.dx[r * s] * s;
                diag[r] = Math.hypot(dx[r], dy);
                rowAt[r] = m;
                for (int c = 0; c < w; c++) id[r * w + c] = f.land[r * s * f.w + c * s] ? m++ : -1;
            }
            rowAt[h] = n = m;
            cell = new int[n];
            for (int k = 0; k < id.length; k++) if (id[k] >= 0) cell[id[k]] = k;
            z = new float[n];
            zf = new float[n];
            q = new float[n];
            kk = new float[n];
            um = new float[n];
            kf = new float[n];
            we = new short[n];
            wn = new short[n];
            ero = new float[n];
            sed = new float[n];
            conc = new float[n];
            hollow = new int[n];
            rec = new int[n];
            stack = new int[n];
            mark = new byte[n];
            dir = new byte[n];
            part = new byte[n];
            shore = landmasses();
        }

        private static final int PARTS = 8;

        /** Finds the landmasses, shares them out (the largest first, each to the part with least) and lists the shore cells. */
        private int[][] landmasses() {
            final int[] of = stack, work = rec;
            Arrays.fill(of, -1);
            int[] size = new int[64];
            int count = 0;
            for (int i0 = 0; i0 < n; i0++) {
                if (of[i0] >= 0) continue;
                int a = 0, m = 0;
                work[m++] = i0;
                of[i0] = count;
                while (a < m) {
                    int k = cell[work[a++]], r = k / w, c = k - r * w;
                    for (int d = 0; d < 8; d++) {
                        int j = nb(r, c, d);
                        if (j < 0 || of[j] >= 0) continue;
                        of[j] = count;
                        work[m++] = j;
                    }
                }
                if (count == size.length) size = Arrays.copyOf(size, 2 * count);
                size[count++] = m;
            }
            final int[] sz = size;
            int[] by = IntStream.range(0, count).boxed().sorted((x, y) -> sz[x] != sz[y] ? Integer.compare(sz[y], sz[x]) : Integer.compare(x, y))
                    .mapToInt(x -> x).toArray();
            long[] full = new long[PARTS];
            byte[] to = new byte[count];
            for (int m : by) {
                int t = 0;
                for (int k = 1; k < PARTS; k++) if (full[k] < full[t]) t = k;
                to[m] = (byte) t;
                full[t] += sz[m];
            }
            int[] cnt = new int[PARTS];
            for (int pass = 0; ; pass++) {
                for (int r = 0; r < h; r++)
                    for (int i = rowAt[r]; i < rowAt[r + 1]; i++) {
                        part[i] = to[of[i]];
                        boolean sea = false;
                        for (int d = 0; d < 8 && !sea; d++) sea = nb(r, cell[i] - r * w, d) == -1;
                        if (!sea) continue;
                        if (pass == 1) lists[part[i]][cnt[part[i]]] = i;
                        cnt[part[i]]++;
                    }
                if (pass == 1) return lists;
                lists = new int[PARTS][];
                for (int t = 0; t < PARTS; t++) lists[t] = new int[cnt[t]];
                Arrays.fill(cnt, 0);
            }
        }

        private int[][] lists;

        double len(int r, int d) {
            return DR[d] == 0 ? dx[r] : DC[d] == 0 ? dy : diag[r];
        }

        /** The cell's d-th neighbour: its land index, -1 the base level, -2 past the grid. */
        int nb(int r, int c, int d) {
            int r2 = r + DR[d];
            if (r2 < 0 || r2 >= h) return -2;
            int c2 = c + DC[d];
            if (c2 < 0) c2 += w;
            else if (c2 >= w) c2 -= w;
            return id[r2 * w + c2];
        }
    }

    /**
     * Runs the model.
     *
     * @param g       the plates' grid
     * @param fine    the erosion grid
     * @param start   surface (m) the run starts from, on the plates' grid
     * @param precip  precipitation (m/yr), on the plates' grid
     */
    public static Result run(Grid g, Fine fine, float[] start, float[] precip, Thickening thick, Structure str, Params p) {
        final int gn = g.w * g.h, gs = fine.stride;
        final Flexure flex = new Flexure(g, p.alphaKm * 1000, p.flexBlock);
        // (a load bends the plate it stands on: one part of it a cold stiff plate, the other a hot weak one)
        final Flexure flexHot = p.hot == null ? null : new Flexure(g, p.alphaHotKm * 1000, 1);
        final double[] loadHot = p.hot == null ? null : new double[gn];
        final float[] th = new float[gn], sub = new float[gn], ePrev = new float[gn], zc = new float[gn], landShare = new float[gn], high = new float[gn], goal = new float[gn];
        final double[] load = new double[gn];
        float[] rain = null;
        // the freeboard: how fully each cell shares it (margins stretched thin do less), and the cells never thickened
        final boolean[] moved = new boolean[gn];
        double lift = 0, given = 0;
        Level L = null;
        double prev = 0;
        long[] tm = new long[8];
        // (for the split of the highest place: thickening, flow, erosion, plate; the last step's heights before the flow,
        // as asked for by it, on the finer grid once and at the end)
        final float[][] split = p.debug ? new float[8][gn] : null;
        for (int step = 0; step + 1 < p.times.length; step++) {
            final double t0 = p.times[step], t1 = p.times[step + 1], dt = t1 - t0;
            int s = t0 >= p.fineFrom - 1e-6 ? 1 : 2;
            long c0 = System.nanoTime();
            if (L == null || L.s != s) {
                L = refine(L, fine, g, start, str, s, p);
                means(L, fine, g, L.z, zc, landShare);
                // (the discharge, for the alluvial grade of the first flood)
                discharge(L, fine, g, precip, rain, p, null);
                Arrays.fill(L.zf, 0f);
                flood(L, 1e-7, 1, 0);
                receivers(L, p.grain, (int) p.seed);
                order(L);
                accumulate(L, false);
                L.leastQ = p.lakeEvap == null ? 0 : 2e7f;
            }
            final Level l = L;
            long c1 = System.nanoTime();
            tm[0] += c1 - c0;
            // ---- 1. uplift with flexural isostasy of the change in load (thickening minus last step's erosion)
            Arrays.fill(th, 0f);
            Arrays.fill(sub, 0f);
            thick.rate(t0, t1, th);
            thick.surface(t0, t1, sub);
            for (int k = 0; k < gn; k++) {
                if (th[k] > 5) moved[k] = true;
                if (th[k] > 0 && zc[k] > p.zMax - p.zMaxBand) {
                    // (and not past it within the step: the surface rises by about (1 - rho_c / rho_m) of the thickening)
                    double room = (p.zMax - zc[k]) / ((1 - p.rhoRatio) * dt);
                    th[k] = (float) Math.max(0, Math.min(th[k] * (1 - smooth01((zc[k] - p.zMax + p.zMaxBand) / p.zMaxBand)), room));
                }
                load[k] = (th[k] - ePrev[k]) * dt * landShare[k];
            }
            if (flexHot != null) for (int k = 0; k < gn; k++) {
                loadHot[k] = load[k] * p.hot[k];
                load[k] -= loadHot[k];
            }
            double[] defl = flex.deflect(load);
            if (flexHot != null) {
                double[] d = flexHot.deflect(loadHot);
                for (int k = 0; k < gn; k++) defl[k] += d[k];
            }
            for (int k = 0; k < gn; k++)
                sub[k] += (float) ((lift > 0 ? lift * Math.min(1, Math.max(0, start[k] / p.freeboard)) : 0) - p.rhoRatio * defl[k]);
            Arrays.fill(high, 0f);
            for (int k = 0; k < gn; k++) {
                double up = zc[k] + th[k] * dt + sub[k];
                if (th[k] > 0 && up > p.zMax) up = Math.max(zc[k], p.zMax);   // (thickening is held back cell by cell)
                high[k] = (float) (up - ePrev[k] * dt);   // (this step's rivers taken to cut what the last one's did)
            }
            spread(g, p, high, ePrev, landShare, goal, true);
            for (int k = 0; k < gn; k++) sub[k] += high[k];
            if (split != null) for (int k = 0; k < gn; k++) {
                split[0][k] += th[k] * dt;
                split[1][k] += high[k];
                split[3][k] += sub[k] - high[k];
            }
            IntStream.range(0, l.h).parallel().forEach(r -> {
                for (int i = l.rowAt[r]; i < l.rowAt[r + 1]; i++) {
                    int c = l.cell[i] - r * l.w;
                    double fr = r * l.s - fine.row0, fc = c * l.s;
                    float t = bilinear(th, g, (fc + 4 * l.we[i] / fine.dx[r * l.s]) / gs, (fr - 4 * l.wn[i] / fine.dy) / gs);
                    float z0 = l.z[i], z = z0 + (float) (t * dt) * l.um[i] + bilinear(sub, g, fc / gs, fr / gs);
                    l.ero[i] = 0f;
                    // thickening never pushes the surface past the plateau limit within a step: a narrow belt is not held
                    // down by the plate as a wide one is (the cap above credits it with full Airy compensation), and the
                    // crust that would stand higher spreads away, and leaves the load with it
                    if (t > 0 && z > p.zMax && z > z0) {
                        float cap = Math.max(z0, (float) p.zMax);
                        l.ero[i] = z - cap;
                        z = cap;
                    }
                    l.z[i] = Math.max(z, -400f);
                    // rock is weak where the crust is being deformed now (fractured, young sediment) and strong where it
                    // has been quiet (old crystalline cores): Molnar, Anderson and Anderson 2007
                    l.kk[i] = (float) (p.k * (p.kQuiet + (1 - p.kQuiet) * smooth01(t / p.weakAt))) * l.kf[i];
                }
            });
            long c2 = System.nanoTime();
            tm[1] += c2 - c1;
            // ---- 2. routing
            flood(l, p.agrade, p.gradeLoad, (int) (p.seed * 31 + step));
            long c3 = System.nanoTime();
            tm[2] += c3 - c2;
            receivers(l, p.grain, (int) p.seed);
            order(l);
            // ---- 3. discharge, with the rain the ground makes
            if (p.windU != null && t0 >= p.rainFrom - 1e-6) rain = rain(l, fine, g, p);
            long c4 = System.nanoTime();
            tm[3] += c4 - c3;
            discharge(l, fine, g, precip, rain, p, p.lakeEvap);
            accumulate(l, p.lakeEvap != null);
            // ---- 4. the rock cut in the last step fills the hollows on its way down
            deposit(l, fine, g, precip, p.weather, prev > 0 ? dt / prev : 1, dt * 1e6);
            prev = dt;
            // ---- 5. incision, receivers first
            incise(l, dt * 1e6, p, t1 >= 0 ? -p.lowstand : 0);
            means(l, fine, g, l.ero, ePrev, landShare);
            for (int k = 0; k < gn; k++) ePrev[k] /= (float) dt;
            if (p.weakBelow != null && p.viscosity > 0) {
                means(l, fine, g, l.z, high, landShare);
                relax(g, p, high, ePrev, landShare, dt);
                IntStream.range(0, l.h).parallel().forEach(r -> {
                    double y = (double) (r * l.s - fine.row0) / gs;
                    for (int i = l.rowAt[r]; i < l.rowAt[r + 1]; i++)
                        l.z[i] += bilinear(high, g, (double) ((l.cell[i] - r * l.w) * l.s) / gs, y);
                });
            }
            // (what the guess at the rivers' cut left too high)
            // (several times: laid over the finer grid the change comes out softer than the coarse cells asked for)
            for (int pass = 0; pass < 6; pass++) {
                means(l, fine, g, l.z, high, landShare);
                if (split != null && pass < 2) for (int k = 0; k < gn; k++) split[pass == 0 ? 4 : 6][k] = (float) (high[k] + HILLSLOPE_SHARE * localRelief(ePrev[k]));
                if (!spread(g, p, high, ePrev, landShare, goal, pass == 0)) break;
                if (split != null) for (int k = 0; k < gn; k++) {
                    split[1][k] += high[k];
                    if (pass == 0) split[5][k] = split[4][k] + high[k];
                }
                IntStream.range(0, l.h).parallel().forEach(r -> {
                    double y = (double) (r * l.s - fine.row0) / gs;
                    for (int i = l.rowAt[r]; i < l.rowAt[r + 1]; i++)
                        l.z[i] += bilinear(high, g, (double) ((l.cell[i] - r * l.w) * l.s) / gs, y);
                });
            }
            if (t1 >= 0) drown(l, p, (int) (p.seed * 31 + step));
            means(l, fine, g, l.z, zc, landShare);
            if (split != null) for (int k = 0; k < gn; k++) {
                split[2][k] += ePrev[k] * dt;
                split[7][k] = (float) (zc[k] + HILLSLOPE_SHARE * localRelief(ePrev[k]));
            }
            final double lifted = lift;
            lift = 0;
            if (p.watch != null) for (int k : p.watch) System.out.printf(java.util.Locale.ROOT,
                    "watch %6d to %6.0f: height %6.0f  thickened %6.0f  surface change %6.0f (kept freeboard %4.0f, flexure %6.0f)  eroded %6.0f%n",
                    k, t1, zc[k], th[k] * dt, sub[k], lifted, -p.rhoRatio * defl[k], ePrev[k] * dt);
            if (p.freeboard > 0 && t1 <= p.freeboardTo + 1e-6) {
                double lost = 0, area = 0;
                for (int k = 0; k < gn; k++) {
                    if (moved[k] || landShare[k] < 0.99f || start[k] < 0.9 * p.freeboard) continue;
                    double a = g.area[k / g.w];
                    lost += a * (start[k] - zc[k]);
                    area += a;
                }
                if (area > 0) lift = Math.max(0, lost / area);
                given += lift;
            }
            tm[4] += System.nanoTime() - c4;
        }
        // ---- the mean surface: the rivers' and the hillslopes' between them
        final Level l = L;
        final double last = p.times[p.times.length - 1] - p.times[p.times.length - 2];
        Result res = new Result();
        res.surface = new short[fine.w * fine.h];
        IntStream.range(0, l.h).parallel().forEach(r -> {
            for (int i = l.rowAt[r]; i < l.rowAt[r + 1]; i++) l.sed[i] = (float) (l.z[i] + HILLSLOPE_SHARE * localRelief(l.ero[i] / last));
        });
        // (so far the height at the cell's river; a cell's mean is that of the surface between it and its neighbours'
        // rivers, over the cell: 9/16 of its own, 3/32 of each at its sides, 1/64 of each at its corners; the sea's is 0)
        IntStream.range(0, l.h).parallel().forEach(r -> {
            for (int i = l.rowAt[r]; i < l.rowAt[r + 1]; i++) {
                float z = l.sed[i], s = 0.5625f * z;
                for (int d = 0; d < 8; d++) {
                    int j = l.nb(r, l.cell[i] - r * l.w, d);
                    s += (DR[d] == 0 || DC[d] == 0 ? 0.09375f : 0.015625f) * (j == -1 ? 0 : j < 0 ? z : l.sed[j]);
                }
                l.zf[i] = s;
                res.surface[l.cell[i]] = (short) Math.max(1, Math.min(32000, Math.round(s)));
            }
        });
        res.mean = new float[gn];
        means(l, fine, g, l.zf, res.mean, landShare);
        res.erosionRate = ePrev;
        if (split != null) highest(g, p, split, res.mean, landShare, start, goal);
        res.drainage = new float[gn];
        for (int i = 0; i < l.n; i++) {
            int k = coarseOf(l, fine, g, l.cell[i]);
            if (k >= 0) res.drainage[k] = Math.max(res.drainage[k], l.q[i]);
        }
        // (receivers first: a cell's water ends on the way when its own river or one further down dries up)
        res.closed = new float[gn];
        double shut = 0, all = 0;
        for (int a = 0; a < l.n; a++) {
            int i = l.stack[a], r = l.rec[i], k = coarseOf(l, fine, g, l.cell[i]), row = l.cell[i] / l.w;
            boolean ends = l.q[i] <= 1.01f * DRY || r >= 0 && l.mark[r] != 0;
            l.mark[i] = (byte) (ends ? 1 : 0);
            double area = l.dx[row] * l.dy;
            all += area;
            if (!ends) continue;
            shut += area;
            if (k >= 0) res.closed[k] += (float) (area / g.area[k / g.w]);
        }
        res.rain = rain;
        if (p.debug) System.out.printf(java.util.Locale.ROOT, "erosion: land cells %d; without outlet to the sea %.1f %%; freeboard kept by %.2f m/Myr; set-up %.1f uplift %.1f flood %.1f route+rain %.1f incise %.1f s%n",
                l.n, 100 * shut / all, given / Math.max(1, p.freeboardTo - p.times[0]), tm[0] / 1e9, tm[1] / 1e9, tm[2] / 1e9, tm[3] / 1e9, tm[4] / 1e9);
        return res;
    }

    /** Crust (km) under ground at sea level; the thickest channel (km) in it that flows. */
    private static final double CRUST_KM = 35, CHANNEL_KM = 25;

    /**
     * Thick, hot crust can't carry ranges and basins 50 to 200 km wide for long: its lowest part flows from under the high
     * ground to under the low, as in a channel (flux {@code rho g h^3 / (12 eta)} times the slope of the surface). The
     * channel is what lies deeper than the crust gets hot enough to flow ({@link Params#weakBelow}): 45 km down where
     * it was warmed not long ago, deeper than any crust under old blocks. So it opens at about 2 km of height and widens
     * from there, and ends at a plateau's edge, whose slopes stay as they are. The surface follows in balance with
     * the mantle, smoothed over about 100 km as a thin hot plate does: what is narrower the plate carries.
     *
     * <p>On Earth the 7.7 km cells of high ground scatter by 485 m about their mean over 100 km at 3,000 to 4,000 m, by
     * 342 at 4,000 to 5,000 and by 238 above that, alike whether it drains to the sea (271) or not (212). The depth, the
     * viscosity (laboratory and field estimates span 1e18 to 1e21) and the crust's thickness are general knowledge, from
     * no source read; within that span the viscosity is chosen by this scatter: 2e19 first on one small continent, then
     * 1e20 on world 5225971578199142948 by six classes of height and distance from low ground.
     *
     * <p><b>A working state: it misses limits set before it was judged</b> (24 December 2026). Earth, then world
     * 5225971578199142948, then 1669759442707265981 without and with it:
     * <pre>
     * scatter at 5,000 to 5,500 m (190 to 290 m)          238 |   377* |    658* |   387*
     * ground above 6,000 m, 1000 km2 (at most 20)           5 |    25* |     89* |    23*
     * highest cell, m (at most 7,500)                   6,880 | 7,079  | 12,032* | 7,619*
     * highest mean over 100 km, m (at most 5,700)       5,522 | 5,613  |  5,822* | 5,898*
     * nearly flat piece above 5,400 m, km2 (at most 2,000) 152 |  526  |    644  | 2,895*
     * steep edges, km from 4,000 to 1,000 m (at most 5 % wider)   | 99 (99) |  81 | 88*
     * </pre>
     * The scatter left over sits where rivers cut into the plateau at 25 to 200 m/Myr; ground they hardly cut matches
     * Earth. The four records of 1669759442707265981 all lie more than 40 degrees from the equator, where no ground on
     * Earth has a mean over 100 km above 4,000 m: ice may hold it down there, and the model has none.
     *
     * <p>Takes the mean heights (m) at the rivers, the erosion (m/Myr) and the time (Myr); leaves how far the ground rises.
     */
    private static void relax(Grid g, Params p, float[] mean, float[] ero, float[] share, double dtMyr) {
        final int n = mean.length, w = g.w, h = g.h;
        final double light = 1 - p.rhoRatio, sec = dtMyr * 3.156e13;
        final float[] z = new float[n], kap = new float[n], fl = new float[n];
        double top = 0;
        for (int k = 0; k < n; k++) z[k] = (float) (mean[k] + HILLSLOPE_SHARE * localRelief(ero[k]));
        final float[] m = new float[n], s = share.clone();
        for (int k = 0; k < n; k++) m[k] = z[k] * share[k];
        blur(m, w, h, 1);
        blur(s, w, h, 1);
        for (int k = 0; k < n; k++) {
            if (share[k] < 0.5f) continue;
            double c = Math.max(0, Math.min(CHANNEL_KM, CRUST_KM + m[k] / s[k] / light / 1000 - p.weakBelow[k])) * 1000;
            kap[k] = (float) (2700 * 9.81 * c * c * c / (12 * p.viscosity) * sec);   // m2 in the whole step
            top = Math.max(top, kap[k] / Math.min(g.dx[k / w], g.dy) / Math.min(g.dx[k / w], g.dy));
        }
        if (top == 0) {
            Arrays.fill(mean, 0f);
            return;
        }
        // Stabilised explicit steps (Runge-Kutta-Legendre, first order: s stages reach as far as (s^2 + s) / 2 plain ones)
        final double plain = top * light / 0.2;
        final int parts = plain > 40 ? 4 : 1, stages = Math.max(1, (int) Math.ceil((Math.sqrt(1 + 8 * plain / parts) - 1) / 2));
        final double w1 = 2.0 / (stages * (stages + 1.0)) / parts;
        final float[] z0 = z.clone();
        float[] now = z, before = new float[n];
        for (int q = 0; q < parts; q++) for (int j = 1; j <= stages; j++) {
            final float[] y = now;
            IntStream.range(0, h).parallel().forEach(r -> {
                for (int c = 0; c < w; c++) {
                    int k = r * w + c, e = r * w + (c + 1) % w, ww = r * w + (c + w - 1) % w;
                    if (kap[k] == 0) {
                        fl[k] = 0f;
                        continue;
                    }
                    // (between two cells the narrower channel counts: nothing leaves into cold or thin crust)
                    double in = (Math.min(kap[k], kap[e]) * (y[e] - y[k]) + Math.min(kap[k], kap[ww]) * (y[ww] - y[k])) * g.dy / g.dx[r];
                    if (r > 0) in += Math.min(kap[k], kap[k - w]) * (y[k - w] - y[k]) * 0.5 * (g.dx[r] + g.dx[r - 1]) / g.dy;
                    if (r < h - 1) in += Math.min(kap[k], kap[k + w]) * (y[k + w] - y[k]) * 0.5 * (g.dx[r] + g.dx[r + 1]) / g.dy;
                    fl[k] = (float) (in / g.area[r] * light);
                }
            });
            blur(fl, w, h, 1);
            final float mu = j == 1 ? 1f : (2f * j - 1) / j, nu = 1 - mu, step = (float) (mu * w1);
            for (int k = 0; k < n; k++) before[k] = mu * y[k] + (j == 1 ? 0f : nu * before[k]) + (share[k] > 0 ? step * fl[k] : 0f);
            now = before;
            before = y;
        }
        final float[] end = now;
        double moved = 0;
        for (int k = 0; k < n; k++) {
            mean[k] = end[k] - z0[k];
            moved += Math.abs(mean[k]) * share[k] * g.area[k / w] / 2e9;
        }
        if (p.debug) System.out.printf(java.util.Locale.ROOT, "erosion: crust moved within the plateaus %.1f thousand km3 in %d stages (plain steps %.0f)%n", moved / light / 1e3, parts * stages, plain);
    }

    /**
     * Crust too high for its own strength flows out from under a plateau, whatever lifts it: a plateau that has stopped
     * thickening still rises with the rebound of the valleys cut into its edges, to 10 km without this. It is the mean
     * height over about 100 km that counts, so ranges and valleys stay as they are; the way it settles towards
     * {@link Params#zMax} is that of today's Tibet (over 100 km nowhere above 5,520 m in the mean, over 5,300 m on 67,000
     * km2, over 5,000 m on 570,000).
     *
     * <p>None of it is lost: it goes under the lower ground of the same belt within about 200 km, the more the lower that
     * is, but not under the forelands, whose crust is cold. In balance with the mantle a surface that sinks by s
     * loses 5.5 s of crust everywhere alike, so the heights balance as the crust does, and no load changes.
     *
     * <p>Takes the mean heights (m) at the rivers and the erosion (m/Myr), and leaves how far the ground rises (m); sets
     * the heights to settle at ({@code goal}) if {@code first}. False if nothing stands too high.
     */
    private static boolean spread(Grid g, Params p, float[] mean, float[] ero, float[] share, float[] goal, boolean first) {
        if (!Boolean.getBoolean("td.planet.lemPlateauLimit")) {   // (off: relax() holds the height; only to compare)
            Arrays.fill(mean, 0f);
            return false;
        }
        final double from = p.zMax - 500;
        final int n = mean.length;
        final float[] s = share.clone(), m = new float[n], takes = new float[n], near = new float[n], give = new float[n], rise = new float[n];
        blur(s, g.w, g.h, 1);
        for (int k = 0; k < n; k++) mean[k] += (float) (HILLSLOPE_SHARE * localRelief(ero[k]));
        double out = 0, in = 0;
        int round = 0;
        // (the ground sinks where the mean is too high, but the mean of what sinks is less at a narrow height: a few rounds)
        for (; round < 24; round++) {
            for (int k = 0; k < n; k++) m[k] = share[k] * (mean[k] + rise[k]);
            blur(m, g.w, g.h, 1);
            double worst = 0;
            for (int k = 0; k < n; k++) {
                double z = s[k] > 0.01f ? m[k] / s[k] : 0;
                if (first && round == 0) goal[k] = (float) (from + 500 * (1 - Math.exp(-Math.max(0, z - from) / 500)));
                double a = share[k] * g.area[k / g.w] / 1e9;
                near[k] = takes[k] = (float) (a * Math.max(0, from - z) / from * smooth01((z - 500) / 1500));
                m[k] = share[k] > 0 && z > goal[k] ? (float) (z - goal[k]) : 0f;
                worst = Math.max(worst, m[k]);
            }
            if (worst < 25) break;
            blur(near, g.w, g.h, 4);
            for (int k = 0; k < n; k++) {
                if (near[k] <= 1e-6f) m[k] = 0f;   // (nowhere to go)
                give[k] = m[k] == 0 ? 0f : (float) (m[k] * share[k] * g.area[k / g.w] / 1e9 / near[k]);
            }
            blur(give, g.w, g.h, 4);
            for (int k = 0; k < n; k++) {
                if (share[k] <= 0) continue;
                double a = share[k] * g.area[k / g.w] / 1e9, up = takes[k] / a * give[k];
                out += a * m[k];
                in += a * up;
                rise[k] += (float) (up - m[k]);
            }
        }
        System.arraycopy(rise, 0, mean, 0, n);
        if (p.debug) System.out.printf(java.util.Locale.ROOT, "erosion: crust from under the plateaus %.1f thousand km3, under their flanks %.1f%n",
                out / (1 - p.rhoRatio) / 1e3, in / (1 - p.rhoRatio) / 1e3);
        return round > 0;
    }

    /** Prints what makes the highest places (means over about 100 km), one line each, at least 700 km apart. */
    private static void highest(Grid g, Params p, float[][] split, float[] mean, float[] share, float[] start, float[] goal) {
        final int n = mean.length;
        final float[] s = share.clone();
        blur(s, g.w, g.h, 1);
        final float[][] m = new float[split.length + 2][];
        for (int j = 0; j < m.length; j++) {
            m[j] = (j < split.length ? split[j] : j == split.length ? mean : start).clone();
            for (int k = 0; k < n; k++) m[j][k] *= share[k];
            blur(m[j], g.w, g.h, 1);
            for (int k = 0; k < n; k++) m[j][k] = s[k] > 0.01f && Math.abs(k / g.w - g.h / 2) < g.h * 0.31 ? m[j][k] / s[k] : 0f;
        }
        final float[] rank = m[split.length].clone();
        for (int a = 0; a < 4; a++) {
            int b = 0;
            for (int k = 1; k < n; k++) if (rank[k] > rank[b]) b = k;
            System.out.printf(java.util.Locale.ROOT, "highest %d,%d: %.0f m over 100 km; from %.0f, thickened %.0f, flow %.0f, cut %.0f, plate and rest %.0f; last step: before the flow %.0f, goal %.0f, asked for %.0f, on the finer grid once %.0f, at the end %.0f; cell itself %.0f%n",
                    b % g.w, b / g.w, rank[b], m[9][b], m[0][b], m[1][b], -m[2][b], m[3][b], m[4][b], goal[b], m[5][b], m[6][b], m[7][b], mean[b]);
            for (int k = 0; k < n; k++) if (Math.abs(k / g.w - b / g.w) < 23 && Math.abs(Math.floorMod(k % g.w - b % g.w + g.w / 2, g.w) - g.w / 2) < 23) rank[k] = 0f;
        }
    }

    /** How far (m) the floor of a closed basin can lie below its outlet. */
    static final float DEEPEST = 220f;

    /** Share of the local relief a cell's mean height stands above its river. */
    static final double HILLSLOPE_SHARE = 0.4;

    /**
     * Mean local relief (m, over about 10 km) of ground that erodes at {@code e} m/Myr: Montgomery and Brandon (2002),
     * {@code E = E0 + K R / (1 - (R / Rc)^2)} with E0 = 0.01 mm/yr, K = 2.5e-4 mm/yr/m and Rc = 1500 m, inverted. Beyond
     * about 0.5 mm/yr landslides keep the slopes at their threshold and relief stops growing.
     */
    public static double localRelief(double e) {
        double x = (e / 1000 - 0.01) / 2.5e-4;   // R / (1 - (R/Rc)^2)
        if (x <= 0) return 0;
        double rc2 = 1500.0 * 1500.0;
        // x R^2 / Rc^2 + R - x = 0
        return 2 * x / (1 + Math.sqrt(1 + 4 * x * x / rc2));
    }

    private static double smooth01(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    /** A field of the plates' grid at (column, row) of it: periodic east-west, clamped north-south. */
    static float bilinear(float[] f, Grid g, double x, double y) {
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        y0 = Math.max(0, Math.min(g.h - 2, y0));
        float fx = (float) (x - Math.floor(x)), fy = (float) Math.max(0, Math.min(1, y - y0));
        int xa = Math.floorMod(x0, g.w), xb = xa + 1 == g.w ? 0 : xa + 1, r = y0 * g.w, r2 = r + g.w;
        return (f[r + xa] * (1 - fx) + f[r + xb] * fx) * (1 - fy) + (f[r2 + xa] * (1 - fx) + f[r2 + xb] * fx) * fy;
    }

    /** The erosion grid at another resolution: the ground of the last one (or the start), and its structure. */
    private static Level refine(Level old, Fine fine, Grid g, float[] start, Structure str, int s, Params p) {
        Level l = new Level(fine, s);
        IntStream.range(0, l.h).parallel().forEach(r -> {
            float[] o = new float[5];
            for (int i = l.rowAt[r]; i < l.rowAt[r + 1]; i++) {
                int c = l.cell[i] - r * l.w;
                str.at(r * s, c * s, o);
                l.um[i] = o[0];
                l.kf[i] = o[1];
                l.we[i] = (short) Math.max(-32000, Math.min(32000, o[2] / 4));
                l.wn[i] = (short) Math.max(-32000, Math.min(32000, o[3] / 4));
                double z = Double.NaN;
                if (old != null) {
                    // bilinear over the land of the coarser grid
                    double y = (double) (r * s) / old.s, x = (double) (c * s) / old.s;
                    int y0 = (int) Math.floor(y), x0 = (int) Math.floor(x);
                    double sw = 0, sz = 0;
                    for (int a = 0; a < 2; a++)
                        for (int b = 0; b < 2; b++) {
                            double wt = (a == 0 ? 1 - (y - y0) : y - y0) * (b == 0 ? 1 - (x - x0) : x - x0);
                            if (wt <= 0 || y0 + a >= old.h) continue;
                            int q = old.id[(y0 + a) * old.w + Math.floorMod(x0 + b, old.w)];
                            if (q < 0) continue;
                            sw += wt;
                            sz += wt * old.z[q];
                            l.sed[i] += (float) (wt * old.sed[q]);
                            l.conc[i] += (float) (wt * old.conc[q]);
                        }
                    if (sw > 1e-6) {
                        z = sz / sw;
                        l.sed[i] /= (float) sw;
                        l.conc[i] /= (float) sw;
                    }
                    if (z == z) z += 0.4 * o[4];
                }
                if (!(z == z)) z = Math.max(1, bilinear(start, g, (double) (c * s) / fine.stride, (double) (r * s - fine.row0) / fine.stride)) + o[4];
                l.z[i] = (float) z;
            }
        });
        return l;
    }

    /** The plates' cell a cell of level {@code l} lies in, or -1. */
    private static int coarseOf(Level l, Fine f, Grid g, int cell) {
        int r = cell / l.w, c = cell % l.w;
        int gr = Math.floorDiv(r * l.s - f.row0 + f.stride / 2, f.stride);
        return gr < 0 || gr >= g.h ? -1 : gr * g.w + (c * l.s + f.stride / 2) / f.stride % g.w;
    }

    /** Means of a field over the land of each cell of the plates' grid, and the share of the cell that is land. */
    private static void means(Level l, Fine f, Grid g, float[] v, float[] out, float[] share) {
        int per = f.stride / l.s;
        IntStream.range(0, g.h).parallel().forEach(gr -> {
            double[] sum = new double[g.w];
            int[] cnt = new int[g.w];
            // fine rows whose nearest row of the plates' grid is gr
            int a = gr * f.stride + f.row0 - f.stride / 2;
            int r0 = Math.max(0, Math.floorDiv(a + l.s - 1, l.s)), r1 = Math.min(l.h, Math.floorDiv(a + f.stride + l.s - 1, l.s));
            for (int i = r0 < r1 ? l.rowAt[r0] : 0, e = r0 < r1 ? l.rowAt[r1] : 0; i < e; i++) {
                int c = (l.cell[i] % l.w * l.s + f.stride / 2) / f.stride % g.w;
                sum[c] += v[i];
                cnt[c]++;
            }
            for (int c = 0; c < g.w; c++) {
                out[gr * g.w + c] = cnt[c] == 0 ? 0f : (float) (sum[c] / cnt[c]);
                share[gr * g.w + c] = cnt[c] / (float) (per * per);
            }
        });
    }

    /**
     * Priority-Flood from the base level: {@code zf} is the surface with every depression filled to a river's grade
     * towards its outlet. Cells wait in buckets {@link #BUCKET} m apart (first in, first out), so the flood is linear
     * in the cells; the grade varies from cell to cell, so that rivers on a filled plain wander and join.
     */
    private static void flood(Level l, double agrade, double load, int seed) {
        Arrays.fill(l.mark, (byte) 0);
        final int parts = l.shore.length;
        final int[] hollows = new int[parts + 1];
        IntStream.range(0, parts).parallel().forEach(t -> hollows[t + 1] = flood(l, agrade, load, seed, l.shore[t]));
        for (int t = 0; t < parts; t++) hollows[t + 1] += hollows[t];
        l.hollows = hollows[parts];
        IntStream.range(0, l.h).parallel().forEach(r -> {
            for (int i = l.rowAt[r]; i < l.rowAt[r + 1]; i++) if (l.hollow[i] >= 0) l.hollow[i] += hollows[l.part[i]];
        });
    }

    /** The flood of the landmasses with these shore cells; how many hollows it found. */
    private static int flood(Level l, double agrade, double load, int seed, int[] shore) {
        final int nb = 60_000;
        final int[] head = new int[nb], tail = new int[nb], next = l.rec, hollow = l.hollow;
        Arrays.fill(head, -1);
        final byte[] seen = l.mark;
        final float[] z = l.z, zf = l.zf;
        int hollows = 0;
        for (int i : shore) {
            int k = l.cell[i], r = k / l.w, c = k - r * l.w;
            double best = Double.MAX_VALUE;
            for (int d = 0; d < 8; d++) if (l.nb(r, c, d) == -1) best = Math.min(best, l.len(r, d));
            seen[i] = 1;
            zf[i] = Math.max(z[i], (float) (grade(l, i, agrade, load, seed) * best));
            hollow[i] = zf[i] > z[i] ? hollows++ : -1;
            push(head, tail, next, bucket(zf[i], nb), i);
        }
        for (int b = 0; b < nb; b++)
            while (head[b] >= 0) {
                int i = head[b];
                head[b] = next[i];
                int k = l.cell[i], r = k / l.w, c = k - r * l.w;
                for (int d = 0; d < 8; d++) {
                    int j = l.nb(r, c, d);
                    if (j < 0 || seen[j] != 0) continue;
                    seen[j] = 1;
                    zf[j] = Math.max(z[j], zf[i] + (float) (grade(l, j, agrade, load, seed) * l.len(r, d)));
                    hollow[j] = zf[j] > z[j] ? hollow[i] >= 0 ? hollow[i] : hollows++ : -1;
                    push(head, tail, next, Math.max(b, bucket(zf[j], nb)), j);
                }
            }
        return hollows;
    }

    /** The grade a cell needs to drain, from its discharge and the sediment in it in the last step. */
    private static double grade(Level l, int i, double agrade, double load, int seed) {
        double q = l.q[i] > 0 ? Math.max(l.q[i], l.leastQ) : 2e7;
        double u = (LandscapeEvolution.mix(seed, l.cell[i] / l.w * l.s, l.cell[i] % l.w * l.s) & 4095) / 4095.0;
        double steep = Math.max(0.7, Math.min(5, Math.sqrt(l.conc[i] / load)));
        return agrade * steep / Math.cbrt(q / 5e12) * (0.15 + 1.7 * u);
    }

    private static int bucket(float z, int n) {
        return Math.max(0, Math.min(n - 1, (int) ((z - BUCKET0) / BUCKET)));
    }

    private static void push(int[] head, int[] tail, int[] next, int b, int i) {
        next[i] = -1;
        if (head[b] < 0) head[b] = i;
        else next[tail[b]] = i;
        tail[b] = i;
    }

    /**
     * Each cell's steepest lower neighbour on the filled surface (-1: the base level). Each cell weighs its eight ways a
     * little differently, always the same (the grain of its rocks), so that water on an even slope does not run down it
     * in parallel lines (after Fairfield and Leymarie 1991's rho8).
     */
    private static void receivers(Level l, double grain, int seed) {
        IntStream.range(0, l.h).parallel().forEach(r -> {
            for (int i = l.rowAt[r]; i < l.rowAt[r + 1]; i++) {
                int c = l.cell[i] - r * l.w, br = -1;
                double best = 0;
                byte bd = 0;
                for (int d = 0; d < 8; d++) {
                    int j = l.nb(r, c, d);
                    if (j == -2) continue;
                    double s = (l.zf[i] - (j < 0 ? 0f : l.zf[j])) / l.len(r, d);
                    if (s <= 0) continue;
                    s *= 1 + grain * ((LandscapeEvolution.mix(seed + d, r * l.s, c * l.s) & 1023) / 511.5 - 1);
                    if (s > best) {
                        best = s;
                        br = j;
                        bd = (byte) d;
                    }
                }
                l.rec[i] = br;
                l.dir[i] = bd;
            }
        });
    }

    /** Puts the cells in the stack, catchment by catchment, each after the one it drains to; and cuts it in slices. */
    private static void order(Level l) {
        final byte[] donors = l.mark;
        IntStream.range(0, l.h).parallel().forEach(r -> {
            for (int i = l.rowAt[r]; i < l.rowAt[r + 1]; i++) {
                int c = l.cell[i] - r * l.w, m = 0;
                for (int d = 0; d < 8; d++) {
                    int j = l.nb(r, c, d);
                    // (direction 7 - d leads back)
                    if (j >= 0 && l.rec[j] >= 0 && l.dir[j] == 7 - d) m |= 1 << d;
                }
                donors[i] = (byte) m;
            }
        });
        int[] todo = new int[1024], cut = new int[256];
        int m = 0, cuts = 0, last = 0;
        for (int i0 = 0; i0 < l.n; i0++) {
            if (l.rec[i0] >= 0) continue;
            if (m - last >= l.n / 200) {
                cut[cuts++] = m;
                last = m;
            }
            int top = 0;
            todo[top++] = i0;
            while (top > 0) {
                int i = todo[--top], v = donors[i] & 255;
                l.stack[m++] = i;
                if (v == 0) continue;
                if (top + 8 > todo.length) todo = Arrays.copyOf(todo, 2 * todo.length);
                int k = l.cell[i], r = k / l.w, c = k - r * l.w;
                for (int d = 7; d >= 0; d--) if ((v >> d & 1) != 0) todo[top++] = l.nb(r, c, d);
            }
        }
        cut[cuts++] = m;
        l.slices = Arrays.copyOf(cut, cuts);
    }

    /** What the air takes from land in a year at most (m): of the rain P, P^2 / (P + this) runs off. */
    static final double EVAP = 0.7;

    /** Floodplain a river waters (m) over the root of its discharge (m3/yr): 300 m for 1 m3/s, 10 km for 1000. */
    static final double PLAIN = 300 / Math.sqrt(3.156e7);

    /** What is left (m3/yr) in a river that dries up. */
    static final float DRY = 1e4f;

    /**
     * Runoff of each cell (m3/yr): a Budyko-like share of the rain, little in dry country, most in wet. With
     * {@code lake} (m/yr) also what open water loses beyond that (in {@link Level#conc} until {@link #deposit} writes
     * it): in hollows, and where a river runs at the grade of its own sediment.
     */
    private static void discharge(Level l, Fine f, Grid g, float[] precip, float[] rain, Params prm, java.util.function.DoubleBinaryOperator lake) {
        IntStream.range(0, l.h).parallel().forEach(r -> {
            double area = l.dx[r] * l.dy;
            for (int i = l.rowAt[r]; i < l.rowAt[r + 1]; i++) {
                double x = (double) ((l.cell[i] - r * l.w) * l.s) / f.stride, y = (double) (r * l.s - f.row0) / f.stride;
                double p = bilinear(precip, g, x, y);
                if (rain != null) p *= bilinear(rain, g, x, y);
                if (lake != null) {
                    boolean wet = l.hollow[i] >= 0;
                    if (!wet) {
                        int to = l.rec[i];
                        double q = Math.max(l.q[i], 2e7), steep = Math.max(0.7, Math.min(5, Math.sqrt(l.conc[i] / prm.gradeLoad)));
                        wet = l.zf[i] - (to < 0 ? 0f : l.zf[to]) <= 2 * prm.agrade * steep / Math.cbrt(q / 5e12) * l.len(r, l.dir[i]);
                    }
                    l.conc[i] = wet ? (float) Math.max(0, lake.applyAsDouble(bilinear(prm.temperature, g, x, y), l.zf[i]) - EVAP * p / (p + EVAP)) : 0f;
                }
                l.q[i] = (float) (p * p / (p + EVAP) * area);
            }
        });
    }

    /**
     * The runoff down the rivers. With {@code lakes} a hollow lets out only what the air over its water at the outlet's
     * level cannot take up: one with too little inflow for that has no outlet, however high it lies (Tibet's and the
     * Altiplano's lakes), its pass is not cut, and it stays the base level of the ground around it. A river on a plain
     * of its own sediment loses water along the way and can end there (the Tarim, the Okavango).
     */
    private static void accumulate(Level l, boolean lakes) {
        if (!lakes) {
            IntStream.range(0, l.slices.length).parallel().forEach(t -> {
                for (int a = l.slices[t] - 1, e = t == 0 ? 0 : l.slices[t - 1]; a >= e; a--) {
                    int i = l.stack[a], r = l.rec[i];
                    if (r >= 0) l.q[r] += l.q[i];
                }
            });
            return;
        }
        final double[] thirst = new double[l.hollows];
        for (int r = 0; r < l.h; r++) {
            double area = l.dx[r] * l.dy;
            for (int i = l.rowAt[r]; i < l.rowAt[r + 1]; i++) if (l.hollow[i] >= 0) thirst[l.hollow[i]] += l.conc[i] * area;
        }
        for (int a = l.n - 1; a >= 0; a--) {
            int i = l.stack[a], r = l.rec[i], b = l.hollow[i];
            double q = l.q[i];
            if (b < 0) {
                if (l.conc[i] > 0) {
                    int row = l.cell[i] / l.w;
                    q -= l.conc[i] * l.len(row, l.dir[i]) * Math.min(l.dx[row], PLAIN * Math.sqrt(q));
                }
            } else if (r < 0 || l.hollow[r] != b) {
                double loss = Math.min(q, thirst[b]);
                thirst[b] -= loss;
                q -= loss;
            }
            l.q[i] = (float) Math.max(DRY, q);
            if (r >= 0) l.q[r] += l.q[i];
        }
    }

    /**
     * Weathering, then donors first: the rock cut upstream in the last step ({@code scale} times, for this step's length) is laid down in
     * the hollows on its way, the rest goes on. A hollow takes what its rivers bring until it is full; one they bring too
     * little to stays a hollow (a lake in wet country, the Tarim or the Caspian lowland in dry).
     */
    private static void deposit(Level l, Fine fine, Grid g, float[] precip, double weather, double scale, double dtYr) {
        final float[] sed = l.sed;
        final double[] room = new double[l.hollows], in = new double[l.hollows], out = new double[l.hollows];
        final boolean[] open = new boolean[l.hollows];
        // weathering takes a little everywhere above the plains
        IntStream.range(0, l.h).parallel().forEach(r -> {
            double area = l.dx[r] * l.dy, y = (double) (r * l.s - fine.row0) / fine.stride;
            for (int i = l.rowAt[r]; i < l.rowAt[r + 1]; i++) {
                double v = scale * sed[i];
                if (l.hollow[i] < 0 && l.z[i] > 0) {
                    double p = bilinear(precip, g, (double) ((l.cell[i] - r * l.w) * l.s) / fine.stride, y);
                    double w = weather * dtYr * 1e-6 * p / (p + 0.5) * (1 - Math.exp(-l.z[i] / 150));
                    l.z[i] -= (float) w;
                    l.ero[i] += (float) w;
                    v += w;
                }
                sed[i] = (float) (v * area);
            }
        });
        for (int r = 0; r < l.h; r++) {
            double area = l.dx[r] * l.dy;
            for (int i = l.rowAt[r]; i < l.rowAt[r + 1]; i++)
                if (l.hollow[i] >= 0) room[l.hollow[i]] += (l.zf[i] - l.z[i]) * area;
        }
        for (int a = l.n - 1; a >= 0; a--) {
            int i = l.stack[a], r = l.rec[i], b = l.hollow[i];
            double v = sed[i];
            l.conc[i] = (float) (v / (Math.max(l.q[i], l.leastQ) * dtYr));
            if (b >= 0) {
                in[b] += v;
                v = 0;
                // (what the hollow cannot take leaves with the water)
                if (r < 0 || l.hollow[r] != b) {
                    if (l.q[i] > 1.01f * DRY) open[b] = true;
                    v = Math.max(0, in[b] - room[b] - out[b]);
                    out[b] += v;
                }
            }
            if (r >= 0) sed[r] += (float) v;
        }
        // how full each hollow is, smoothed over about 100 km: hollows that touch share no wall, the fuller one's fans
        // slope down into the emptier one
        final float[] num = new float[g.w * g.h], den = new float[g.w * g.h];
        for (int i = 0; i < l.n; i++) {
            int b = l.hollow[i], k = b < 0 ? -1 : coarseOf(l, fine, g, l.cell[i]);
            if (k < 0) continue;
            num[k] += (float) Math.min(1, in[b] / Math.max(1e-9, room[b]));
            den[k]++;
        }
        blur(num, g.w, g.h, 2);
        blur(den, g.w, g.h, 2);
        IntStream.range(0, l.h).parallel().forEach(r -> {
            double y = (double) (r * l.s - fine.row0) / fine.stride;
            for (int i = l.rowAt[r]; i < l.rowAt[r + 1]; i++) {
                if (l.hollow[i] < 0) continue;
                double x = (double) ((l.cell[i] - r * l.w) * l.s) / fine.stride;
                float full = bilinear(num, g, x, y) / Math.max(1e-6f, bilinear(den, g, x, y)), zf = l.zf[i], z = l.z[i];
                // however little the rivers bring, dust, salt and the shores' own waste leave no wide basin deep below
                // its outlet (the Caspian and Chad about 50 m, Lake Eyre 120 m, the Great Salt Lake 270 m)
                float deep = (1 - Math.min(1f, full)) * (zf - z);
                // (where no water leaves the outlet is not cut, and the basin gets what its rivers bring, no more: the
                // Qaidam's and the Tarim's floors lie about 500 m below their outlets)
                float d = zf - z - (open[l.hollow[i]] ? DEEPEST * (float) (1 - Math.exp(-deep / DEEPEST)) : deep);
                // (and a floor below the sea's level holds water or salt up to a little above it)
                d = Math.max(d, Math.min(zf, 5 + 0.25f * zf) - z);
                if (d <= 0) continue;
                l.z[i] = z + d;
                l.ero[i] -= d;
            }
        });
    }

    /** Box blur, +-n cells each way (periodic east-west, clamped north-south), twice. */
    private static void blur(float[] f, int w, int h, int n) {
        float[] t = new float[f.length];
        for (int pass = 0; pass < 2; pass++) {
            IntStream.range(0, h).parallel().forEach(r -> {
                for (int c = 0; c < w; c++) {
                    float s = 0;
                    for (int d = -n; d <= n; d++) s += f[r * w + Math.floorMod(c + d, w)];
                    t[r * w + c] = s / (2 * n + 1);
                }
            });
            IntStream.range(0, h).parallel().forEach(r -> {
                for (int c = 0; c < w; c++) {
                    float s = 0;
                    for (int d = -n; d <= n; d++) s += t[Math.max(0, Math.min(h - 1, r + d)) * w + c];
                    f[r * w + c] = s / (2 * n + 1);
                }
            });
        }
    }

    /**
     * Implicit stream-power incision with the smooth threshold, receivers first; adds what it takes to {@code ero}. A
     * hollow's water stands at its filled surface ({@code zf}, then the level cut down with the outlet); its bed is
     * cut once the water falls below it.
     */
    private static void incise(Level l, double dtYr, Params p, double sea) {
        IntStream.range(0, l.slices.length).parallel().forEach(t -> incise(l, dtYr, p, sea, t == 0 ? 0 : l.slices[t - 1], l.slices[t]));
    }

    /** The sea back at its level: the valleys cut below it fill up with their rivers' sediment, from the shore up at their grade. */
    private static void drown(Level l, Params p, int seed) {
        Arrays.fill(l.mark, (byte) 0);
        for (int a = 0; a < l.n; a++) {
            int i = l.stack[a], r = l.rec[i];
            if (r >= 0 && l.mark[r] == 0) continue;
            float fill = (float) ((r < 0 ? 0 : l.z[r]) + grade(l, i, p.agrade, p.gradeLoad, seed) * l.len(l.cell[i] / l.w, l.dir[i]));
            if (l.z[i] >= fill) continue;
            l.z[i] = fill;
            l.mark[i] = 1;
        }
    }

    private static void incise(Level l, double dtYr, Params p, double sea, int from, int to) {
        final boolean half = p.m == 0.5;
        for (int a = from; a < to; a++) {
            int i = l.stack[a], r = l.rec[i];
            double z0 = l.z[i], zk = Math.max(z0, l.zf[i]), ze = r < 0 ? sea : l.zf[r], drop = zk - ze, zn = zk;
            if (drop > 0) {
                double f = (half ? Math.sqrt(l.q[i]) : Math.pow(l.q[i], p.m)) / l.len(l.cell[i] / l.w, l.dir[i]);
                zn = ze + solve(f, dtYr * l.kk[i], p.omegaC, drop) / f;
            }
            l.zf[i] = (float) zn;
            float cut = (float) Math.max(0, z0 - zn);
            l.z[i] = (float) z0 - cut;
            l.ero[i] += cut;
            l.sed[i] = cut;
        }
    }

    /**
     * The new {@code x = Q^m S} of a cell: {@code x / f + c (x - xc (1 - exp(-x / xc))) = drop}, as Tadpole's
     * {@link LandscapeEvolution#solveX}. The left side is convex and rises, so Newton's steps from above never overshoot;
     * the start is the smaller of the answers without erosion and without the threshold's exponential (the exact one
     * far above it), both above the root.
     */
    static double solve(double f, double c, double xc, double drop) {
        double x = xc > 0 ? Math.min(f * drop, (drop + c * xc) / (1 / f + c)) : drop / (1 / f + c);
        if (xc <= 0 || x > 16 * xc) return x;
        for (int it = 0; it < 30; it++) {
            double e = Math.exp(-x / xc), nx = x - (x / f + c * (x - xc * (1 - e)) - drop) / (1 / f + c * (1 - e));
            if (nx < 0) nx = 0;
            if (x - nx < 1e-6 * (1e-3 + x)) return nx;
            x = nx;
        }
        return x;
    }

    /** How much the ground changes the rain (1 = not at all), on the plates' grid: {@link OrographicRain}. */
    private static float[] rain(Level l, Fine f, Grid g, Params p) {
        // the ground on a grid twice as fine as the plates'
        int s = f.stride / 2, w = f.w / s, h = f.h / s;
        float[] z = new float[w * h];
        int per = s / l.s;
        IntStream.range(0, h).parallel().forEach(r -> {
            for (int rr = r * per; rr < Math.min(l.h, (r + 1) * per); rr++)
                for (int i = l.rowAt[rr]; i < l.rowAt[rr + 1]; i++)
                    z[r * w + (l.cell[i] - rr * l.w) / per] += Math.max(0f, l.z[i]) / (per * per);
        });
        double[] dx = new double[h], u = new double[h], v = new double[h];
        float[] t = new float[w * h];
        for (int r = 0; r < h; r++) {
            dx[r] = f.dx[Math.min(f.h - 1, r * s)] * s;
            double y = (double) (r * s - f.row0) / f.stride;
            int y0 = Math.max(0, Math.min(g.h - 1, (int) Math.round(y)));
            u[r] = p.windU[y0];
            v[r] = p.windV[y0];
            for (int c = 0; c < w; c++) t[r * w + c] = p.temperature == null ? 15f : bilinear(p.temperature, g, (double) (c * s) / f.stride, y);
        }
        float[] fine = OrographicRain.factor(z, w, h, dx, f.dy * s, u, v, t);
        float[] out = new float[g.w * g.h];
        for (int gr = 0; gr < g.h; gr++) {
            int r = Math.max(0, Math.min(h - 1, (gr * f.stride + f.row0) / s));
            for (int c = 0; c < g.w; c++) {
                int q = r * w + 2 * c;
                out[gr * g.w + c] = 0.5f * (fine[q] + fine[Math.min(h - 1, r + 1) * w + 2 * c + (2 * c + 1 < w ? 1 : 0)]);
            }
        }
        return out;
    }

    /**
     * Flexure of a thin elastic plate under a load of crust, on a coarser grid (blocks of b x b cells): the
     * deflection under a point load is proportional to {@code -kei(r / alpha)} (Hetényi 1946), normalised so that
     * a wide uniform load sinks by exactly its own thickness (times the density ratio, applied by the caller).
     */
    static final class Flexure {
        final Grid g;
        final int b, cw, ch;
        final double[] cArea;
        /** Per coarse row: the stencil (row offsets, column offsets, weights normalised by the source's sum). */
        final int[][] sRow, sCol;
        final double[][] sW;
        /** Per coarse row: where the stencil's entries of each row offset start (index dr + rr; one past the end). */
        final int[][] sStart;
        final int rr;

        Flexure(Grid g, double alpha, int b) {
            this.g = g;
            this.b = b;
            this.cw = g.w / b;
            this.ch = (g.h + b - 1) / b;
            cArea = new double[ch];
            double[] cdx = new double[ch];
            for (int r = 0; r < ch; r++) {
                double a = 0, dx = 0;
                int m = 0;
                for (int i = r * b; i < Math.min(g.h, r * b + b); i++) {
                    a += g.area[i];
                    dx += g.dx[i];
                    m++;
                }
                cArea[r] = a * b;
                cdx[r] = dx / m * b;
            }
            double cdy = g.dy * b;
            rr = (int) Math.ceil(4.5 * alpha / cdy);
            sStart = new int[ch][2 * rr + 2];
            sRow = new int[ch][];
            sCol = new int[ch][];
            sW = new double[ch][];
            for (int r = 0; r < ch; r++) {
                java.util.List<int[]> off = new java.util.ArrayList<>();
                java.util.List<Double> wt = new java.util.ArrayList<>();
                double sum = 0;
                for (int dr = -rr; dr <= rr; dr++) {
                    int r2 = r + dr;
                    sStart[r][dr + rr] = off.size();
                    if (r2 < 0 || r2 >= ch) continue;
                    double dxm = 0.5 * (cdx[r] + cdx[r2]);
                    int rc = (int) Math.min(cw / 2, Math.ceil(4.5 * alpha / Math.max(dxm, 0.05 * cdy)));
                    rc = Math.min(rc, 40);
                    for (int dc = -rc; dc <= rc; dc++) {
                        double d = Math.hypot(dr * cdy, dc * dxm);
                        double v = -kei(d / alpha);
                        if (d > 4.5 * alpha) continue;
                        off.add(new int[]{dr, dc});
                        wt.add(v);
                        sum += v * cArea[r2];
                    }
                }
                int m = off.size();
                sStart[r][2 * rr + 1] = m;
                sRow[r] = new int[m];
                sCol[r] = new int[m];
                sW[r] = new double[m];
                for (int i = 0; i < m; i++) {
                    sRow[r][i] = off.get(i)[0];
                    sCol[r][i] = off.get(i)[1];
                    // a load of thickness L on this coarse cell: deflection L * area * kei / sum at each target
                    sW[r][i] = wt.get(i) * cArea[r] / sum;
                }
            }
        }

        /** Deflection (m, positive down) of each cell under the load (m of crust; positive = added). */
        double[] deflect(double[] load) {
            int w = g.w, h = g.h;
            double[] cl = new double[cw * ch];
            boolean any = false;
            for (int r = 0; r < h; r++) {
                int cr = r / b;
                for (int c = 0; c < w; c++) {
                    double v = load[r * w + c];
                    if (v == 0) continue;
                    any = true;
                    cl[cr * cw + Math.min(cw - 1, c / b)] += v * g.area[r] / cArea[cr];
                }
            }
            double[] out = new double[w * h];
            if (!any) return out;
            double[] cd = new double[cw * ch];
            // scatter, by target rows in parallel (each target row gathers from its sources)
            IntStream.range(0, ch).parallel().forEach(tr -> {
                for (int sr = Math.max(0, tr - rr); sr < Math.min(ch, tr + rr + 1); sr++) {
                    int dr = tr - sr;
                    int[] colO = sCol[sr];
                    double[] wt = sW[sr];
                    for (int i = sStart[sr][dr + rr], i1 = sStart[sr][dr + rr + 1]; i < i1; i++) {
                        int dc = colO[i];
                        double wv = wt[i];
                        for (int sc = 0; sc < cw; sc++) {
                            double v = cl[sr * cw + sc];
                            if (v == 0) continue;
                            cd[tr * cw + Math.floorMod(sc + dc, cw)] += v * wv;
                        }
                    }
                }
            });
            // back to the fine grid (bilinear between coarse cell centres, periodic east-west)
            for (int r = 0; r < h; r++) {
                double fy = (r + 0.5) / b - 0.5;
                int y0 = (int) Math.floor(fy);
                double ty = fy - y0;
                int ya = Math.max(0, Math.min(ch - 1, y0)), yb = Math.max(0, Math.min(ch - 1, y0 + 1));
                for (int c = 0; c < w; c++) {
                    double fx = (c + 0.5) / b - 0.5;
                    int x0 = (int) Math.floor(fx);
                    double tx = fx - x0;
                    int xa = Math.floorMod(x0, cw), xb = Math.floorMod(x0 + 1, cw);
                    out[r * w + c] = (cd[ya * cw + xa] * (1 - tx) + cd[ya * cw + xb] * tx) * (1 - ty)
                            + (cd[yb * cw + xa] * (1 - tx) + cd[yb * cw + xb] * tx) * ty;
                }
            }
            return out;
        }
    }

    /**
     * The Kelvin function kei(x) (series of Abramowitz and Stegun 9.9.12 with 9.9.10-11), for 0 &lt;= x &lt;= about 8.
     * kei(0) = -pi/4; its first zero is near 3.91 (where the plate's deflection changes sign: the forebulge beyond).
     */
    static double kei(double x) {
        if (x < 1e-9) return -Math.PI / 4;
        double y = x * x / 4;          // (x/2)^2
        double ber = 0, bei = 0, sum = 0;
        double termBer = 1;            // (x/2)^(4k) / ((2k)!)^2, signed
        double termBei = y;            // (x/2)^(4k+2) / ((2k+1)!)^2, signed
        double psi = -0.5772156649015329 + 1.0;   // psi(2) = 1 - gamma
        for (int k = 0; k < 30; k++) {
            ber += termBer;
            bei += termBei;
            sum += psi * termBei;
            // next: psi(2k+4) = psi(2k+2) + 1/(2k+2) + 1/(2k+3)
            psi += 1.0 / (2 * k + 2) + 1.0 / (2 * k + 3);
            double a = (2 * k + 1.0) * (2 * k + 2.0), c = (2 * k + 2.0) * (2 * k + 3.0);
            termBer *= -y * y / (a * a);
            termBei *= -y * y / (c * c);
            if (Math.abs(termBer) + Math.abs(termBei) < 1e-17 * (Math.abs(ber) + Math.abs(bei) + 1)) break;
        }
        return -Math.log(x / 2) * bei - Math.PI / 4 * ber + sum;
    }
}
