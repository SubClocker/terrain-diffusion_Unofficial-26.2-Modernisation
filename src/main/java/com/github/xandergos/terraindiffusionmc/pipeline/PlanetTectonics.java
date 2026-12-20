package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * Plate tectonics of a planet world, on {@link PlanetMap}'s grid (30.7 km cells, periodic in longitude), after
 * Cortial, Peytavie, Galin and Guérin 2019, "Procedural Tectonic Planets" (Computer Graphics Forum 38(2)): rigid
 * plates on the sphere, each turning about its own Euler pole; continental and oceanic crust; subduction (oceanic
 * crust under continental crust: a cordillera behind a trench; oceanic under oceanic: an island arc), continental
 * collision (a wide orogen with a plateau on the upper plate), oceanic ridges whose crust ages and sinks away from
 * them, continental rifts and hotspots.
 *
 * <p><b>Agreeing with the continents.</b> The continents of {@link PlanetMap} are given, so the plates are built
 * round them instead of drifting them: every large continental block (land, shelf and slope: the rank-mapped
 * elevation above {@link #CONT_E}) is the continental crust of a plate, the largest blocks split along irregular
 * sutures; oceanic plates grow out of the widest oceans. Plates grow by a race on the sphere (multi-source
 * shortest paths, slowed and sped up by noise, so no boundary is a straight Voronoi edge); a continental plate's
 * front sets out from its margin after a delay, so a margin an oceanic plate reaches first is an active margin
 * (the plate boundary at the foot of its slope), and the others are passive margins in the middle of their plate,
 * with a ridge out in the ocean (Atlantic). The Euler poles are then solved (least squares) so that the plates do
 * what their boundaries ask of them (oceanic crust converges on continental margins, ridges spread, split blocks
 * collide or rift), and the boundaries are classified again from the motions so found: convergent, divergent or
 * transform, with the rates the solution gives.
 *
 * <p><b>History.</b> The present motions are taken to have lasted the last {@link #ACTIVE_MYR} Myr; old orogens
 * come from an earlier assembly of each large continent (sutures between its older blocks, each with its own age),
 * and passive margins had a rift shoulder when their ocean opened (its oldest crust). These give the crustal
 * thickening history that {@link com.github.xandergos.terraindiffusionmc.lem.ContinentalErosion} turns into relief.
 *
 * <p>Ocean depth follows the age of the crust (Parsons and Sclater 1977), with trenches, outer rises, island arcs,
 * continental rises and hotspot swells and seamount chains.
 */
final class PlanetTectonics {
    static final int G = PlanetMap.G, GW = PlanetMap.GW, GH = PlanetMap.GH, GR0 = PlanetMap.GR0, ZP = PlanetMap.ZP;
    static final int N = GW * GH;
    static final double R_KM = PlanetPeninsulas.R_KM;
    static final double CELL_KM = G * PlanetMap.KM_PER_CELL;
    /** Rank-mapped elevation (m) above which the crust is continental: land, shelf and slope. */
    static final double CONT_E = -2000;
    /** Smallest continental block (M km2) that is a plate of its own; smaller ones ride on whatever plate takes them. */
    static final double A_PLATE = 2.0;
    /** Smallest continental block (M km2) counted as continental crust at all (smaller: volcanic islands). */
    static final double A_MICRO = 0.25;
    /** How long the present plate motions have lasted (Myr). */
    static final double ACTIVE_MYR = 50;

    static final int CONVERGENT = 1, DIVERGENT = 2, TRANSFORM = 3;
    private static final int M_SUBDUCT = 0, M_COLLIDE = 1, M_RIFT = 2, M_RIDGE = 3, M_ARC = 4;

    private static final int[] DG = {-1, -1, -1, 0, 0, 1, 1, 1};
    private static final int[] DC = {-1, 0, 1, -1, 1, -1, 0, 1};

    final double[] latDeg = new double[GH], cosLat = new double[GH], sinLat = new double[GH];
    final double[] cosLon = new double[GW], sinLon = new double[GW];
    /** East-west spacing of a grid row (km of true distance). */
    final double[] dxRow = new double[GH];
    /** True area (km2) of a cell of a grid row. */
    final double[] areaRow = new double[GH];

    /** A plate: continental (it carries a block) or oceanic; angular velocity times the planet's radius (mm/yr). */
    static final class Plate {
        int id;
        boolean continental;
        int block = -1;
        double area;
        final double[] omega = new double[3];
        /** Its growth speed through oceanic crust, and (continental) the delay before its front leaves its margin. */
        double speed, delay;
    }

    final List<Plate> plates = new ArrayList<>();
    /** Plate of each cell. */
    final int[] plate = new int[N];
    /** Continental crust (block id + 1), 0 oceanic. */
    final int[] block = new int[N];
    /** Area (M km2) of each continental block (index block id). */
    final double[] blockArea;
    /** Age (Myr) of oceanic crust; -1 on continental crust. */
    final float[] age = new float[N];

    // ---- boundary edges between grid neighbours (east and south) of different plates
    int nEdge;
    int[] eA = new int[1024], eB = new int[1024];
    /** Convergence (mm/yr, positive when the two sides approach), slip along the boundary (mm/yr), type. */
    float[] eConv = new float[1024], eSlip = new float[1024];
    byte[] eType = new byte[1024];
    /** Unit normal (from the A cell towards the B cell), smoothed along the boundary. */
    double[] eN = new double[3 * 1024];
    /** For convergent edges: the cell on the upper (overriding) plate side, or -1 for a collision. */
    int[] eUpper = new int[1024];

    private final FastNoiseLite nGrow1, nGrow2, nDelay;
    private final int shift;

    /** The rank-mapped elevation (m) the plates were built on. */
    private final float[] e0ref;

    PlanetTectonics(long seed, boolean supercontinent, float[] e0, int shift) {
        this.shift = shift;
        this.e0ref = e0;
        int s = (int) (seed ^ (seed >>> 32));
        nGrow1 = noise(s ^ 0x5001, 1f / 140f, 3);
        nGrow2 = noise(s ^ 0x5002, 1f / 35f, 2);
        nDelay = noise(s ^ 0x5003, 1f / 160f, 2);
        SplittableRandom rnd = new SplittableRandom(seed ^ 0x7EC70A1C5L);
        for (int g = 0; g < GH; g++) {
            latDeg[g] = WorldPlanetGrid.lat(g);
            cosLat[g] = Math.cos(Math.toRadians(latDeg[g]));
            sinLat[g] = Math.sin(Math.toRadians(latDeg[g]));
            dxRow[g] = CELL_KM * Math.max(0.02, cosLat[g]);
            areaRow[g] = CELL_KM * CELL_KM * Math.max(0, cosLat[g]);
        }
        for (int c = 0; c < GW; c++) {
            cosLon[c] = Math.cos(2 * Math.PI * c / GW);
            sinLon[c] = Math.sin(2 * Math.PI * c / GW);
        }
        pv = new float[3 * N];
        for (int k = 0; k < N; k++) {
            int g = k / GW, c = k % GW;
            pv[3 * k] = (float) (cosLat[g] * cosLon[c]);
            pv[3 * k + 1] = (float) (cosLat[g] * sinLon[c]);
            pv[3 * k + 2] = (float) sinLat[g];
        }

        // ---- continental blocks (4-connected)
        List<Double> areas = new ArrayList<>();
        int[] stack = new int[N];
        for (int k0 = 0; k0 < N; k0++) {
            if (e0[k0] <= CONT_E || block[k0] != 0) continue;
            int id = areas.size() + 1, sp = 0;
            double a = 0;
            stack[sp++] = k0;
            block[k0] = id;
            while (sp > 0) {
                int k = stack[--sp], g = k / GW, c = k % GW;
                a += areaRow[g];
                for (int d = 0; d < 4; d++) {
                    int q = d == 0 ? g * GW + (c + 1) % GW : d == 1 ? g * GW + (c + GW - 1) % GW
                            : d == 2 ? (g > 0 ? k - GW : -1) : (g < GH - 1 ? k + GW : -1);
                    if (q >= 0 && e0[q] > CONT_E && block[q] == 0) {
                        block[q] = id;
                        stack[sp++] = q;
                    }
                }
            }
            areas.add(a / 1e6);
        }
        blockArea = new double[areas.size()];
        for (int i = 0; i < blockArea.length; i++) blockArea[i] = areas.get(i);
        // blocks too small to be continental crust are volcanic islands on oceanic crust
        for (int k = 0; k < N; k++) if (block[k] != 0 && blockArea[block[k] - 1] < A_MICRO) block[k] = 0;

        buildPlates(rnd, supercontinent);
        solveMotions(rnd, supercontinent);
        classify();
        crustAge();
        fronts();
        paleoSutures(rnd);
        margins(e0);
        hotspots(rnd);
        seaFloor(e0);
    }

    // =========================================================================
    // Geometry
    // =========================================================================

    static FastNoiseLite noise(int seed, float frequency, int octaves) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFrequency(frequency);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(octaves);
        n.SetFractalLacunarity(2.0f);
        n.SetFractalGain(0.5f);
        return n;
    }

    /** Unit vector of grid cell k (the grid's own frame: canonical longitude). */
    double[] vec(int k) {
        int g = k / GW, c = k % GW;
        return new double[]{cosLat[g] * cosLon[c], cosLat[g] * sinLon[c], sinLat[g]};
    }

    void vec(int k, double[] out) {
        int g = k / GW, c = k % GW;
        out[0] = cosLat[g] * cosLon[c];
        out[1] = cosLat[g] * sinLon[c];
        out[2] = sinLat[g];
    }

    /** Noise at cell k, read in the continents' frame (canonical column + shift), as the rest of the relief. */
    double noiseAt(FastNoiseLite n, int k, double off) {
        double[] u = PlanetMap.unitOf((k % GW) * G + shift, Math.max(-ZP, Math.min(ZP, GR0 + (k / GW) * G)));
        return n.GetNoise((float) (PlanetMap.RC * u[0] + off), (float) (PlanetMap.RC * u[1] - 0.7 * off),
                (float) (PlanetMap.RC * u[2] + 0.4 * off));
    }

    /** The d-th of the 8 neighbours of cell k (periodic east-west), or -1 past the grid's first or last row. */
    static int nb(int k, int d) {
        int g = k / GW + DG[d];
        if (g < 0 || g >= GH) return -1;
        return g * GW + Math.floorMod(k % GW + DC[d], GW);
    }

    /** Length (km) of the step from cell k to its d-th neighbour. */
    double len(int k, int d) {
        int g = k / GW;
        if (DG[d] == 0) return dxRow[g];
        if (DC[d] == 0) return CELL_KM;
        return Math.hypot(CELL_KM, 0.5 * (dxRow[g] + dxRow[Math.max(0, Math.min(GH - 1, g + DG[d]))]));
    }

    static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    static double[] cross(double[] a, double[] b) {
        return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    static double gc(double[] a, double[] b) {
        return R_KM * Math.acos(Math.max(-1, Math.min(1, dot(a, b))));
    }

    static double smooth(double e0, double e1, double x) {
        double t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    /** Velocity (mm/yr) of plate p at unit vector r: omega x r. */
    double[] velocity(int p, double[] r) {
        return cross(plates.get(p).omega, r);
    }

    // =========================================================================
    // Plates
    // =========================================================================

    private void buildPlates(SplittableRandom rnd, boolean supercontinent) {
        Arrays.fill(plate, -1);
        // ---- continental plates: one per block, the largest split along irregular sutures
        Integer[] order = new Integer[blockArea.length];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, (x, y) -> Double.compare(blockArea[y], blockArea[x]));
        List<int[]> cellsOf = new ArrayList<>();
        {
            int[] cnt = new int[blockArea.length];
            for (int k = 0; k < N; k++) if (block[k] != 0) cnt[block[k] - 1]++;
            for (int i = 0; i < blockArea.length; i++) cellsOf.add(new int[cnt[i]]);
            Arrays.fill(cnt, 0);
            for (int k = 0; k < N; k++) if (block[k] != 0) cellsOf.get(block[k] - 1)[cnt[block[k] - 1]++] = k;
        }
        splitPairs.clear();
        for (int b : order) {
            if (blockArea[b] < A_PLATE) continue;
            int n = supercontinent ? (int) Math.max(1, Math.min(6, Math.round(blockArea[b] / 30))) : blockArea[b] >= 26 ? 2 : 1;
            int first = plates.size();
            for (int i = 0; i < n; i++) {
                Plate p = new Plate();
                p.id = plates.size();
                p.continental = true;
                p.block = b;
                p.speed = 1.0;
                p.delay = 700 + 900 * rnd.nextDouble();
                plates.add(p);
            }
            int[] cells = cellsOf.get(b);
            if (n == 1) {
                for (int k : cells) plate[k] = first;
            } else {
                int[] seeds = kMeansSeeds(cells, n, rnd);
                double[] speed = new double[n];
                for (int i = 0; i < n; i++) speed[i] = 0.8 + 0.4 * rnd.nextDouble();
                grow(seeds, first, speed, cells);
                for (int i = 0; i < n; i++)
                    for (int j = i + 1; j < n; j++) splitPairs.add(((long) (first + i) << 32) | (first + j));
            }
        }
        int nCont = plates.size();

        // ---- oceanic plates: seeds in the widest oceans
        dCont = distanceFrom(k -> block[k] != 0 && blockArea[block[k] - 1] >= A_PLATE);
        marginDelays(rnd);
        Integer[] cand;
        {
            List<Integer> l = new ArrayList<>();
            for (int k = 0; k < N; k++) if (block[k] == 0 && dCont[k] > 700 && Math.abs(latDeg[k / GW]) < 80) l.add(k);
            cand = l.toArray(new Integer[0]);
            Arrays.sort(cand, (x, y) -> Float.compare(dCont[y], dCont[x]));
        }
        List<double[]> seedVec = new ArrayList<>();
        List<Double> seedR = new ArrayList<>();
        List<Integer> oceanSeeds = new ArrayList<>();
        int maxOcean = supercontinent ? 9 : 8;
        for (int k : cand) {
            if (oceanSeeds.size() >= maxOcean) break;
            double[] v = vec(k);
            boolean ok = true;
            for (int i = 0; i < seedVec.size() && ok; i++) ok = gc(v, seedVec.get(i)) > seedR.get(i);
            if (!ok) continue;
            oceanSeeds.add(k);
            seedVec.add(v);
            // the first oceanic plates are large (Pacific), later ones smaller (Nazca, Cocos, Philippine Sea)
            seedR.add(oceanSeeds.size() <= 2 ? 4200 + 1600 * rnd.nextDouble() : 2400 + 1200 * rnd.nextDouble());
        }
        int[] seeds = new int[nCont + oceanSeeds.size()];
        double[] speed = new double[seeds.length];
        for (int i = 0; i < oceanSeeds.size(); i++) {
            Plate p = new Plate();
            p.id = plates.size();
            p.continental = false;
            p.speed = 2.2 + 1.4 * rnd.nextDouble();
            plates.add(p);
        }
        for (int i = 0; i < seeds.length; i++) {
            seeds[i] = i < nCont ? -1 : oceanSeeds.get(i - nCont);
            speed[i] = plates.get(i).speed;
        }
        grow(seeds, 0, speed, null);
        cleanUp();
        for (Plate p : plates) p.area = 0;
        for (int k = 0; k < N; k++) plates.get(plate[k]).area += areaRow[k / GW] / 1e6;
    }

    /** Per margin cell of a continental plate: when its front sets out into the ocean (never: an active margin). */
    private double[] marginDelay;
    /** Width of ocean (km) a margin cell faces. */
    float[] fetch;
    /** Distance (km) from the continental plates' blocks. */
    float[] dCont;

    /**
     * The margins of the continental plates: a margin facing a wide ocean (more than about 5,000 km of open water
     * seawards: the remnant of a world ocean, as the Pacific is of Panthalassa) is an active margin, in long
     * stretches (a slow noise moves the threshold), and its plate's front never leaves it, so the oceanic plates of
     * that ocean reach it; the others are passive margins, from which the plate's front sets out after a short delay.
     */
    private void marginDelays(SplittableRandom rnd) {
        marginDelay = new double[N];
        fetch = new float[N];
        Arrays.fill(marginDelay, 30000);
        double[] p = new double[3];
        for (int k = 0; k < N; k++) {
            if (block[k] == 0 || plate[k] < 0 || Math.abs(latDeg[k / GW]) > 84) continue;
            boolean margin = false;
            for (int d = 0; d < 8 && !margin; d++) {
                int q = nb(k, d);
                margin = q >= 0 && block[q] != block[k];
            }
            if (!margin) continue;
            // seaward: the mean direction to non-block cells within 2 rings
            vec(k, p);
            double sx = 0, sy = 0, sz = 0;
            int g0 = k / GW, c0 = k % GW;
            for (int dg = -2; dg <= 2; dg++)
                for (int dc = -2; dc <= 2; dc++) {
                    int g = g0 + dg;
                    if (g < 0 || g >= GH || (dg == 0 && dc == 0)) continue;
                    int q = g * GW + Math.floorMod(c0 + dc, GW);
                    if (block[q] == block[k]) continue;
                    double[] v = vec(q);
                    sx += v[0] - p[0];
                    sy += v[1] - p[1];
                    sz += v[2] - p[2];
                }
            double tm = sx * p[0] + sy * p[1] + sz * p[2];
            double[] t = {sx - tm * p[0], sy - tm * p[1], sz - tm * p[2]};
            double l = Math.sqrt(dot(t, t));
            if (l < 1e-12) continue;
            for (int q = 0; q < 3; q++) t[q] /= l;
            // three rays (straight on and 25 degrees either side): the widest open water they cross
            double w = 0;
            for (int r = -1; r <= 1; r++) {
                double[] h = PlanetOrogeny.turn(p, t, r * 0.44);
                double[] q = PlanetOrogeny.step(p, h, 150);
                double dist = 150;
                for (; dist < 11000; dist += 120) {
                    int kk = cellOf(q);
                    if (block[kk] != 0 && block[kk] != block[k] || block[kk] == block[k] && dist > 600) break;
                    q = PlanetOrogeny.step(q, h, 120);
                }
                w = Math.max(w, dist);
            }
            fetch[k] = (float) w;
        }
        // the widest-facing share of the margins (outside the polar regions) is active: Earth's active margins are
        // about two fifths of its continental margins
        int nm = 0;
        float[] fs = new float[N];
        for (int k = 0; k < N; k++) if (fetch[k] > 0 && Math.abs(latDeg[k / GW]) < 60) fs[nm++] = fetch[k] * (float) cosLat[k / GW];
        Arrays.sort(fs, 0, nm);
        double thr0 = Math.max(3500, nm > 0 ? fs[(int) (0.48 * nm)] / 0.8 : 5000);
        for (int k = 0; k < N; k++) {
            if (fetch[k] <= 0) continue;
            double thr = thr0 * (1 + 0.3 * noiseAt(nDelay, k, 0));
            // (active: its front sets out only when nothing else has reached the water it faces, an enclosed sea)
            if (fetch[k] > thr && Math.abs(latDeg[k / GW]) < 62) marginDelay[k] = 30000;
            else marginDelay[k] = 150 + 250 * (0.5 + 0.5 * noiseAt(nDelay, k, 977));
        }
    }

    /** The grid cell nearest a unit vector. */
    static int cellOf(double[] p) {
        double lat = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, p[2]))));
        int g = (int) Math.round((PlanetMap.rowOf(lat) - GR0) / G);
        g = Math.max(0, Math.min(GH - 1, g));
        int c = Math.floorMod((int) Math.round(Math.atan2(p[1], p[0]) / (2 * Math.PI) * GW), GW);
        return g * GW + c;
    }

    /** Pairs of plates split from one block (high id in the low word). */
    private final List<Long> splitPairs = new ArrayList<>();

    /** Area-weighted k-means of a block's cells on the sphere (farthest-point start); returns the cell nearest each mean. */
    private int[] kMeansSeeds(int[] cells, int n, SplittableRandom rnd) {
        double[][] m = new double[n][];
        m[0] = vec(cells[rnd.nextInt(cells.length)]);
        double[] best = new double[cells.length];
        Arrays.fill(best, Double.MAX_VALUE);
        double[] v = new double[3];
        for (int i = 1; i < n; i++) {
            int far = cells[0];
            double fd = -1;
            for (int j = 0; j < cells.length; j++) {
                vec(cells[j], v);
                best[j] = Math.min(best[j], 1 - dot(v, m[i - 1]));
                if (best[j] > fd) {
                    fd = best[j];
                    far = cells[j];
                }
            }
            m[i] = vec(far);
        }
        for (int it = 0; it < 8; it++) {
            double[][] sum = new double[n][3];
            for (int k : cells) {
                vec(k, v);
                int bi = 0;
                double bd = -2;
                for (int i = 0; i < n; i++) {
                    double d = dot(v, m[i]);
                    if (d > bd) {
                        bd = d;
                        bi = i;
                    }
                }
                double w = areaRow[k / GW];
                for (int q = 0; q < 3; q++) sum[bi][q] += w * v[q];
            }
            for (int i = 0; i < n; i++) {
                double l = Math.sqrt(dot(sum[i], sum[i]));
                if (l > 0) m[i] = new double[]{sum[i][0] / l, sum[i][1] / l, sum[i][2] / l};
            }
        }
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            double bd = -2;
            for (int k : cells) {
                vec(k, v);
                double d = dot(v, m[i]);
                if (d > bd) {
                    bd = d;
                    out[i] = k;
                }
            }
        }
        return out;
    }

    /**
     * Grows plates by a race on the sphere (multi-source shortest paths in time): from {@code seeds[i]} (plate
     * {@code first + i}) at speed {@code speed[i]}, the step cost of a step slowed or sped up by noise so the
     * boundaries wander. With {@code within} the growth stays inside those cells (splitting a block); otherwise
     * continental plates hold their block's cells and their front leaves the block's margin after the plate's delay
     * (lengthened or shortened along the margin by noise), and no plate enters another's continental block.
     */
    private void grow(int[] seeds, int first, double[] speed, int[] within) {
        grow(seeds, first, speed, within, plate, 0);
    }

    private void grow(int[] seeds, int first, double[] speed, int[] within, int[] out, double noiseOff) {
        boolean[] in = null;
        if (within != null) {
            in = new boolean[N];
            for (int k : within) in[k] = true;
        }
        double[] t = new double[N];
        Arrays.fill(t, Double.MAX_VALUE);
        int[] owner = new int[N];
        Arrays.fill(owner, -1);
        Heap heap = new Heap(1 << 16);
        for (int i = 0; i < seeds.length; i++) {
            if (seeds[i] >= 0) {
                t[seeds[i]] = 0;
                owner[seeds[i]] = first + i;
                heap.push(0, seeds[i]);
            }
        }
        if (within == null) {
            // continental plates: their blocks are theirs; the front leaves the margin after a delay
            for (int k = 0; k < N; k++) {
                if (block[k] == 0 || out[k] < 0) continue;
                owner[k] = out[k];
                t[k] = -1;
                boolean margin = false;
                for (int d = 0; d < 8 && !margin; d++) {
                    int q = nb(k, d);
                    margin = q >= 0 && block[q] != block[k];
                }
                if (!margin) continue;
                double dl = marginDelay[k];
                heap.push(dl, k);
                t[k] = dl;
            }
        }
        boolean[] done = new boolean[N];
        while (heap.size > 0) {
            double key = heap.topKey();
            int k = heap.pop();
            if (done[k] || key > t[k] && t[k] >= 0) continue;
            done[k] = true;
            int o = owner[k];
            double sp = speed[o - first];
            double f = Math.max(0.3, 1 + 0.55 * noiseAt(nGrow1, k, noiseOff) + 0.3 * noiseAt(nGrow2, k, noiseOff));
            for (int d = 0; d < 8; d++) {
                int q = nb(k, d);
                if (q < 0 || done[q]) continue;
                if (in != null && !in[q]) continue;
                if (in == null && block[q] != 0 && out[q] >= 0) continue;   // another plate's block
                double nt = key + len(k, d) * f / sp;
                if (nt < t[q]) {
                    t[q] = nt;
                    owner[q] = o;
                    heap.push(nt, q);
                }
            }
        }
        for (int k = 0; k < N; k++) if (owner[k] >= 0 && (in == null || in[k])) out[k] = owner[k];
    }

    /** Pieces of a plate cut off from it (small exclaves) join the plate round them. */
    private void cleanUp() {
        int[] comp = new int[N];
        Arrays.fill(comp, -1);
        int[] stack = new int[N];
        List<int[]> pieces = new ArrayList<>();
        int nc = 0;
        double[] largest = new double[plates.size()];
        List<Double> pieceArea = new ArrayList<>();
        for (int k0 = 0; k0 < N; k0++) {
            if (comp[k0] >= 0) continue;
            int sp = 0, p = plate[k0];
            stack[sp++] = k0;
            comp[k0] = nc;
            double a = 0;
            List<Integer> cells = new ArrayList<>();
            while (sp > 0) {
                int k = stack[--sp];
                cells.add(k);
                a += areaRow[k / GW];
                for (int d = 0; d < 8; d++) {
                    int q = nb(k, d);
                    if (q >= 0 && comp[q] < 0 && plate[q] == p) {
                        comp[q] = nc;
                        stack[sp++] = q;
                    }
                }
            }
            int[] arr = new int[cells.size()];
            for (int i = 0; i < arr.length; i++) arr[i] = cells.get(i);
            pieces.add(arr);
            pieceArea.add(a);
            largest[p] = Math.max(largest[p], a);
            nc++;
        }
        for (int i = 0; i < nc; i++) {
            int[] cells = pieces.get(i);
            int p = plate[cells[0]];
            if (pieceArea.get(i) >= largest[p]) continue;
            // the neighbouring plate it shares the longest border with
            Map<Integer, Integer> cnt = new HashMap<>();
            for (int k : cells)
                for (int d = 0; d < 8; d++) {
                    int q = nb(k, d);
                    if (q >= 0 && plate[q] != p) cnt.merge(plate[q], 1, Integer::sum);
                }
            int bestP = p, bestC = 0;
            for (Map.Entry<Integer, Integer> e : cnt.entrySet())
                if (e.getValue() > bestC) {
                    bestC = e.getValue();
                    bestP = e.getKey();
                }
            for (int k : cells) plate[k] = bestP;
        }
    }

    interface CellTest {
        boolean ok(int k);
    }

    /** Distance (km, straight on the sphere) from the nearest cell that passes. */
    float[] distanceFrom(CellTest src) {
        float[] d = new float[N];
        int[] at = new int[N];
        Arrays.fill(d, Float.MAX_VALUE);
        Heap heap = new Heap(1 << 16);
        for (int k = 0; k < N; k++)
            if (src.ok(k)) {
                d[k] = 0;
                at[k] = k;
                heap.push(0, k);
            }
        spread(d, null, at, heap, null, Double.MAX_VALUE);
        return d;
    }

    /** Which steps between neighbouring cells a {@link #spread} may take. */
    interface Pass {
        boolean ok(int from, int to);
    }

    /** Unit vectors of the cells (x, y, z interleaved). */
    private float[] pv;

    /** Great-circle distance (km) between cells a and b (from the chord). */
    double km(int a, int b) {
        double dx = pv[3 * a] - pv[3 * b], dy = pv[3 * a + 1] - pv[3 * b + 1], dz = pv[3 * a + 2] - pv[3 * b + 2];
        double c = Math.sqrt(dx * dx + dy * dy + dz * dz);
        return R_KM * 2 * Math.asin(Math.min(1, 0.5 * c));
    }

    /**
     * Nearest-source distances (km) measured straight on the sphere from each cell's source cell ({@code at}), the
     * source's label carried along ({@code label}, if given): a vector propagation over the grid, so the distance
     * contours are round and not the grid's octagons. Only steps that {@code pass} allows; not past maxKm.
     */
    void spread(float[] d, int[] label, int[] at, Heap heap, Pass pass, double maxKm) {
        while (heap.size > 0) {
            double key = heap.topKey();
            int k = heap.pop();
            if (key > d[k] || key > maxKm) continue;
            int s = at[k];
            for (int dd = 0; dd < 8; dd++) {
                int q = nb(k, dd);
                if (q < 0 || pass != null && !pass.ok(k, q)) continue;
                float nd = (float) km(q, s);
                if (nd < d[q]) {
                    d[q] = nd;
                    at[q] = s;
                    if (label != null) label[q] = label[k];
                    heap.push(nd, q);
                }
            }
        }
    }

    // =========================================================================
    // Motions
    // =========================================================================

    private void addEdge(int a, int b) {
        if (nEdge == eA.length) {
            int n = nEdge * 2;
            eA = Arrays.copyOf(eA, n);
            eB = Arrays.copyOf(eB, n);
            eConv = Arrays.copyOf(eConv, n);
            eSlip = Arrays.copyOf(eSlip, n);
            eType = Arrays.copyOf(eType, n);
            eN = Arrays.copyOf(eN, 3 * n);
            eUpper = Arrays.copyOf(eUpper, n);
        }
        eA[nEdge] = a;
        eB[nEdge] = b;
        nEdge++;
    }

    /** Midpoint (unit vector) of edge i. */
    double[] mid(int i) {
        double[] a = vec(eA[i]), b = vec(eB[i]);
        double[] m = {a[0] + b[0], a[1] + b[1], a[2] + b[2]};
        double l = Math.sqrt(dot(m, m));
        return new double[]{m[0] / l, m[1] / l, m[2] / l};
    }

    /** Edge i's length of boundary (km). */
    private double edgeLen(int i) {
        int a = eA[i], b = eB[i];
        return a / GW == b / GW ? CELL_KM : dxRow[Math.max(a, b) / GW];
    }

    private long pairKey(int p, int q) {
        return p < q ? ((long) p << 32) | q : ((long) q << 32) | p;
    }

    private void solveMotions(SplittableRandom rnd, boolean supercontinent) {
        // edges: each cell with its east and south neighbour
        nEdge = 0;
        for (int k = 0; k < N; k++) {
            int g = k / GW, c = k % GW;
            int e = g * GW + (c + 1) % GW;
            if (plate[e] != plate[k]) addEdge(k, e);
            if (g < GH - 1 && plate[k + GW] != plate[k]) addEdge(k, k + GW);
        }
        // raw normals, then smoothed along the boundary of the same pair (the grid's steps are not the boundary)
        double[] raw = new double[3 * nEdge];
        for (int i = 0; i < nEdge; i++) {
            double[] a = vec(eA[i]), b = vec(eB[i]), m = mid(i);
            double[] t = {b[0] - a[0], b[1] - a[1], b[2] - a[2]};
            double tm = dot(t, m);
            for (int q = 0; q < 3; q++) t[q] -= tm * m[q];
            double l = Math.sqrt(dot(t, t));
            for (int q = 0; q < 3; q++) raw[3 * i + q] = t[q] / l;
        }
        smoothNormals(raw, 160);

        // what each pair of plates is asked to do
        int P = plates.size();
        Map<Long, Integer> splitMode = new HashMap<>();
        boolean anyCollision = false;
        for (long pk : splitPairs) {
            boolean col = rnd.nextDouble() < 0.5;
            anyCollision |= col;
            splitMode.put(pk, col ? M_COLLIDE : M_RIFT);
        }
        if (!anyCollision && !splitPairs.isEmpty()) splitMode.put(splitPairs.get(0), M_COLLIDE);
        Map<Long, double[]> pairMode = new HashMap<>();   // {oceanic-oceanic mode, rates}
        Map<Long, double[]> pairNear = new HashMap<>();   // {edges, of them near a continent}
        for (int i = 0; i < nEdge; i++) {
            double[] c = pairNear.computeIfAbsent(pairKey(plate[eA[i]], plate[eB[i]]), z -> new double[2]);
            c[0]++;
            if (Math.min(dCont[eA[i]], dCont[eB[i]]) < 1500) c[1]++;
        }
        double[] ata = new double[9 * P * P];
        double[] atb = new double[3 * P];
        double wSum = 0;
        for (int i = 0; i < nEdge; i++) {
            int a = eA[i], b = eB[i], pa = plate[a], pb = plate[b];
            long key = pairKey(pa, pb);
            double[] pm = pairMode.get(key);
            if (pm == null) {
                boolean bothCont = plates.get(pa).continental && plates.get(pb).continental;
                boolean oneCont = plates.get(pa).continental != plates.get(pb).continental;
                // the ocean of a continent's own plate ends at a ridge, mostly (Atlantic); where it does not, the
                // other plate goes under it. Island arcs mostly where two oceanic plates meet by the margins of the
                // continents, as in the western Pacific
                double[] near = pairNear.get(key);
                double ridgeShare = bothCont ? 1.0 : oneCont ? 0.8 : near[1] > 0.5 * near[0] ? 0.5 : 0.8;
                boolean ridge = rnd.nextDouble() < ridgeShare;
                pm = new double[]{ridge ? M_RIDGE : M_ARC,
                        ridge ? (bothCont ? 20 + 25 * rnd.nextDouble() : 50 + 90 * rnd.nextDouble()) : 40 + 40 * rnd.nextDouble(),
                        50 + 40 * rnd.nextDouble(),          // subduction under a continent
                        25 + 20 * rnd.nextDouble(),          // collision
                        6 + 10 * rnd.nextDouble()};          // rift
                pairMode.put(key, pm);
            }
            boolean ca = block[a] != 0, cb = block[b] != 0;
            double target;
            if (ca && cb) {
                Integer sm = splitMode.get(key);
                target = sm != null && sm == M_RIFT ? -pm[4] : pm[3];
            } else if (ca || cb) target = pm[2];
            else target = pm[0] == M_RIDGE ? -pm[1] : pm[1];
            double[] m = mid(i), n = {eN[3 * i], eN[3 * i + 1], eN[3 * i + 2]};
            double[] q = cross(m, n);   // (wA - wB) x m . n = (wA - wB) . (m x n)
            double w = edgeLen(i);
            wSum += w;
            for (int r = 0; r < 3; r++) {
                for (int c2 = 0; c2 < 3; c2++) {
                    double v = w * q[r] * q[c2];
                    ata[(3 * pa + r) * 3 * P + 3 * pa + c2] += v;
                    ata[(3 * pb + r) * 3 * P + 3 * pb + c2] += v;
                    ata[(3 * pa + r) * 3 * P + 3 * pb + c2] -= v;
                    ata[(3 * pb + r) * 3 * P + 3 * pa + c2] -= v;
                }
                atb[3 * pa + r] += w * q[r] * target;
                atb[3 * pb + r] -= w * q[r] * target;
            }
        }
        // damping: each plate's own motion (continental plates slow, oceanic plates free to be fast)
        for (int p = 0; p < P; p++) {
            double lam = wSum / P * (plates.get(p).continental ? 0.06 : 0.01);
            for (int r = 0; r < 3; r++) ata[(3 * p + r) * 3 * P + 3 * p + r] += lam;
        }
        double[] x = solveSpd(ata, atb, 3 * P);
        for (int p = 0; p < P; p++) {
            Plate pl = plates.get(p);
            // no plate faster than Earth's fastest (about 110 mm/yr oceanic, 70 mm/yr continental)
            double v = Math.sqrt(x[3 * p] * x[3 * p] + x[3 * p + 1] * x[3 * p + 1] + x[3 * p + 2] * x[3 * p + 2]);
            double f = Math.min(1, (pl.continental ? 70 : 110) / Math.max(1e-9, v));
            for (int r = 0; r < 3; r++) pl.omega[r] = f * x[3 * p + r];
        }
    }

    /** Averages each edge's normal with those of the same plate pair within {@code radiusKm}. */
    private void smoothNormals(double[] raw, double radiusKm) {
        Map<Long, List<Integer>> byPair = new HashMap<>();
        for (int i = 0; i < nEdge; i++) byPair.computeIfAbsent(pairKey(plate[eA[i]], plate[eB[i]]), z -> new ArrayList<>()).add(i);
        double cosR = Math.cos(radiusKm / R_KM);
        double[][] mids = new double[nEdge][];
        for (int i = 0; i < nEdge; i++) mids[i] = mid(i);
        for (List<Integer> l : byPair.values()) {
            for (int i : l) {
                double sx = 0, sy = 0, sz = 0;
                int pa = plate[eA[i]];
                for (int j : l) {
                    double cd = dot(mids[i], mids[j]);
                    if (cd < cosR) continue;
                    double w = 1 + 4 * (cd - cosR) / (1 - cosR);
                    double sg = plate[eA[j]] == pa ? 1 : -1;   // the same sense: from plate pa outwards
                    sx += sg * w * raw[3 * j];
                    sy += sg * w * raw[3 * j + 1];
                    sz += sg * w * raw[3 * j + 2];
                }
                double[] m = mids[i];
                double tm = sx * m[0] + sy * m[1] + sz * m[2];
                sx -= tm * m[0];
                sy -= tm * m[1];
                sz -= tm * m[2];
                double l2 = Math.sqrt(sx * sx + sy * sy + sz * sz);
                if (l2 < 1e-9) {
                    for (int q = 0; q < 3; q++) eN[3 * i + q] = raw[3 * i + q];
                } else {
                    eN[3 * i] = sx / l2;
                    eN[3 * i + 1] = sy / l2;
                    eN[3 * i + 2] = sz / l2;
                }
            }
        }
    }

    /** Solves the symmetric positive definite system A x = b (Cholesky); A row-major n x n. */
    static double[] solveSpd(double[] a, double[] b, int n) {
        double[] l = new double[n * n];
        for (int i = 0; i < n; i++)
            for (int j = 0; j <= i; j++) {
                double s = a[i * n + j];
                for (int k = 0; k < j; k++) s -= l[i * n + k] * l[j * n + k];
                if (i == j) l[i * n + i] = Math.sqrt(Math.max(s, 1e-12));
                else l[i * n + j] = s / l[j * n + j];
            }
        double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            double s = b[i];
            for (int k = 0; k < i; k++) s -= l[i * n + k] * y[k];
            y[i] = s / l[i * n + i];
        }
        double[] x = new double[n];
        for (int i = n - 1; i >= 0; i--) {
            double s = y[i];
            for (int k = i + 1; k < n; k++) s -= l[k * n + i] * x[k];
            x[i] = s / l[i * n + i];
        }
        return x;
    }

    // =========================================================================
    // Boundaries and crust age
    // =========================================================================

    private void classify() {
        for (int i = 0; i < nEdge; i++) {
            double[] m = mid(i), n = {eN[3 * i], eN[3 * i + 1], eN[3 * i + 2]};
            double[] va = velocity(plate[eA[i]], m), vb = velocity(plate[eB[i]], m);
            double[] v = {va[0] - vb[0], va[1] - vb[1], va[2] - vb[2]};
            double conv = dot(v, n);
            double slip = Math.sqrt(Math.max(0, dot(v, v) - conv * conv));
            eConv[i] = (float) conv;
            eSlip[i] = (float) slip;
        }
        // (along the boundary, so its type and rates do not flicker from one grid step to the next)
        eConv = smoothEdges(eConv, 220);
        eSlip = smoothEdges(eSlip, 220);
        for (int i = 0; i < nEdge; i++) {
            double conv = eConv[i], mag = Math.hypot(conv, eSlip[i]);
            eType[i] = (byte) (conv > Math.max(6, 0.4 * mag) ? CONVERGENT : conv < -Math.max(4, 0.4 * mag) ? DIVERGENT : TRANSFORM);
        }
    }

    /** Edges of each plate pair, and their midpoints (for smoothing along a boundary). */
    private List<int[]> pairEdges;
    private double[][] mids;

    /** A per-edge value averaged over the edges of the same plate pair within {@code radiusKm} (a tent). */
    float[] smoothEdges(float[] v, double radiusKm) {
        if (pairEdges == null) {
            Map<Long, List<Integer>> byPair = new HashMap<>();
            for (int i = 0; i < nEdge; i++) byPair.computeIfAbsent(pairKey(plate[eA[i]], plate[eB[i]]), z -> new ArrayList<>()).add(i);
            pairEdges = new ArrayList<>();
            for (List<Integer> l : byPair.values()) {
                int[] a = new int[l.size()];
                for (int j = 0; j < a.length; j++) a[j] = l.get(j);
                pairEdges.add(a);
            }
            mids = new double[nEdge][];
            for (int i = 0; i < nEdge; i++) mids[i] = mid(i);
        }
        float[] out = new float[nEdge];
        double cosR = Math.cos(radiusKm / R_KM);
        for (int[] l : pairEdges)
            for (int i : l) {
                double sum = 0, ws = 0;
                double[] mi = mids[i];
                for (int j : l) {
                    double cd = mi[0] * mids[j][0] + mi[1] * mids[j][1] + mi[2] * mids[j][2];
                    if (cd < cosR) continue;
                    double w = (cd - cosR) / (1 - cosR);
                    sum += w * v[j];
                    ws += w;
                }
                out[i] = (float) (ws > 0 ? sum / ws : v[i]);
            }
        return out;
    }

    /**
     * Age of the oceanic crust (Myr): the time since it left a ridge of its own plate, at the ridge's half spreading
     * rate (shortest paths from the divergent boundaries through the plate's oceanic crust); crust no ridge reaches is
     * the oldest (170 Myr), and none is older than 200 Myr.
     */
    private void crustAge() {
        float[] t = new float[N];
        Arrays.fill(t, Float.MAX_VALUE);
        float[] half = new float[N];
        int[] at = new int[N];
        Heap heap = new Heap(1 << 16);
        for (int i = 0; i < nEdge; i++) {
            if (eType[i] != DIVERGENT) continue;
            float h = (float) Math.max(5, -eConv[i] / 2);
            for (int k : new int[]{eA[i], eB[i]}) {
                if (block[k] != 0) continue;
                t[k] = 0;
                at[k] = k;
                half[k] = Math.max(half[k], h);
                heap.push(0, k);
            }
        }
        // straight distance from the nearest ridge cell of the plate, then over that cell's half rate
        float[] dist = t;
        int[] lab = new int[N];
        for (int k = 0; k < N; k++) lab[k] = k;
        spread(dist, lab, at, heap, (k, q) -> plate[q] == plate[k] && block[q] == 0, Double.MAX_VALUE);
        // the spreading rate varies along a ridge: smoothed over about 1,000 km, so ages have no steps across the
        // lines where the nearest ridge cell changes
        float[] hs = new float[N], wt = new float[N];
        for (int k = 0; k < N; k++)
            if (dist[k] != Float.MAX_VALUE) {
                hs[k] = half[at[k]];
                wt[k] = 1;
            }
        PlanetMap.blur(hs, 16, 16);
        PlanetMap.blur(wt, 16, 16);
        for (int k = 0; k < N; k++) if (dist[k] != Float.MAX_VALUE) t[k] = dist[k] / Math.max(5f, hs[k] / Math.max(1e-3f, wt[k]));
        for (int k = 0; k < N; k++) age[k] = block[k] != 0 ? -1f : Math.min(200f, t[k] == Float.MAX_VALUE ? 170f : t[k]);
    }


    // =========================================================================
    // Fronts and the thickening they drive
    // =========================================================================

    /** Per convergent/divergent edge: arc distance (km), back-arc width (km), compression 0-1, collision radius (km). */
    float[] eArc, eBack, eComp, eRad;
    /** Distance (km) on the upper plate from a subduction front, and the edge; the same on the lower plate. */
    float[] dSub, dLow;
    int[] sSub, sLow;
    /** Distance (km) from a collision suture on the upper and the lower plate, and the edge. */
    float[] dColU, dColL;
    int[] sColU, sColL;
    /** Distance (km) from a continental rift, and the edge. */
    float[] dRift;
    int[] sRift;

    /** Whether edge i is a subduction (convergent, oceanic crust on at least one side). */
    boolean subduction(int i) {
        return eType[i] == CONVERGENT && (block[eA[i]] == 0 || block[eB[i]] == 0);
    }

    boolean collision(int i) {
        return eType[i] == CONVERGENT && block[eA[i]] != 0 && block[eB[i]] != 0;
    }

    boolean rift(int i) {
        return eType[i] == DIVERGENT && (block[eA[i]] != 0 || block[eB[i]] != 0);
    }

    private void fronts() {
        eArc = new float[nEdge];
        eBack = new float[nEdge];
        eComp = new float[nEdge];
        eRad = new float[nEdge];
        FastNoiseLite nArc = noise((int) (0x5A7C ^ shift), 1f / 90f, 2);
        for (int i = 0; i < nEdge; i++) {
            eUpper[i] = -1;
            if (eType[i] != CONVERGENT) continue;
            int a = eA[i], b = eB[i];
            boolean ca = block[a] != 0, cb = block[b] != 0;
            int up;
            if (ca != cb) up = ca ? a : b;                         // oceanic under continental
            else if (!ca) {
                boolean pa = plates.get(plate[a]).continental, pb = plates.get(plate[b]).continental;
                // a continent's plate overrides (its margin turns active); else the older oceanic plate sinks
                up = pa != pb ? (pa ? a : b) : age[a] < age[b] ? a : b;
            }
            else up = plates.get(plate[a]).area >= plates.get(plate[b]).area ? a : b;   // the smaller block indents
            eUpper[i] = up;
            double[] m = mid(i);
            double sg = up == a ? 1 : -1;
            double[] n = {sg * eN[3 * i], sg * eN[3 * i + 1], sg * eN[3 * i + 2]};   // from the upper plate to the trench
            double[] vu = velocity(plate[up], m);
            // Uyeda and Kanamori (1979): an upper plate advancing on the trench is squeezed (Chilean type: a
            // cordillera with a plateau and thrust belt behind it); one moving away from it is stretched (Mariana
            // type: a narrow arc, a back-arc basin)
            eComp[i] = (float) smooth(-8, 22, dot(vu, n));
            double u = noiseAt(nArc, up, 0);
            eArc[i] = (float) (190 + 70 * u);                       // the arc above the slab at about 100 km depth
            eBack[i] = (float) (260 + 320 * (0.5 + 0.5 * noiseAt(nArc, up, 613)));
            if (collision(i)) {
                int low = up == a ? b : a;
                double g = Math.min(1.6, Math.max(0.25, eConv[i] / 40));
                // Cortial et al.: the reach of a collision grows with the speed and the area of the colliding plate
                eRad[i] = (float) Math.max(350, Math.min(1200, 950 * Math.sqrt(g * Math.min(3, plates.get(plate[low]).area / 25))));
            }
        }
        eComp = smoothEdges(eComp, 220);
        eRad = smoothEdges(eRad, 300);
        // (a collision belt tapers out where the plates stop colliding)
        float[] cw = new float[nEdge];
        for (int i = 0; i < nEdge; i++) cw[i] = collision(i) ? 1f : 0f;
        eColW = smoothEdges(cw, 450);
        dSub = new float[N];
        sSub = new int[N];
        dLow = new float[N];
        sLow = new int[N];
        dColU = new float[N];
        sColU = new int[N];
        dColL = new float[N];
        sColL = new int[N];
        dRift = new float[N];
        sRift = new int[N];
        dCoast = distanceFrom(k -> e0ref[k] <= 0);
        onPlate(dSub, sSub, i -> subduction(i), true, 1800);
        onPlate(dLow, sLow, i -> subduction(i), false, 600);
        onPlate(dColU, sColU, i -> collision(i), true, 2000);
        onPlate(dColL, sColL, i -> collision(i), false, 700);
        onPlate(dRift, sRift, i -> rift(i), null, 900);
    }

    interface EdgeTest {
        boolean ok(int i);
    }

    /**
     * Distance (km) from the edges that pass, through the cells of the plate on the chosen side (upper: true, lower:
     * false, both: null), carrying the edge; not past {@code maxKm}.
     */
    private void onPlate(float[] d, int[] src, EdgeTest test, Boolean upper, double maxKm) {
        Arrays.fill(d, Float.MAX_VALUE);
        Arrays.fill(src, -1);
        int[] at = new int[N];
        Heap heap = new Heap(1 << 12);
        for (int i = 0; i < nEdge; i++) {
            if (!test.ok(i)) continue;
            for (int k : new int[]{eA[i], eB[i]}) {
                if (upper != null) {
                    boolean isUp = eUpper[i] == k || eUpper[i] < 0 && k == eA[i];
                    if (isUp != upper) continue;
                }
                // (rifts: only the continental side)
                if (upper == null && block[k] == 0) continue;
                d[k] = 0;
                src[k] = i;
                at[k] = k;
                heap.push(0, k);
            }
        }
        spread(d, src, at, heap, (k, q) -> plate[q] == plate[k], maxKm);
    }

    /** Thickening rate (m/Myr) of the present plate motions at cell k. */
    float[] thickNow;
    /** An earlier orogeny: thickening rate (m/Myr) and the time it ended (Myr ago). */
    float[] thickOld, ageOld;
    /** The rift shoulder of a passive margin when its ocean opened: rate (m/Myr) and when (Myr ago). */
    float[] thickFlank, ageFlank;
    /** Hotspot domes on continents (m/Myr, the last {@link #HOT_MYR} Myr). */
    float[] thickHot;
    static final double OLD_PULSE = 40, FLANK_PULSE = 20, HOT_MYR = 30;
    /** Weight of an active margin (upper plate, continental) behind a cell, 0-1; of a collision belt; of a young escarpment. */
    float[] act, col, esc;
    /** Per edge: how much of the boundary round it is collision (0-1). */
    private float[] eColW;

    /** The present thickening, from the fronts (Cortial et al. 2019's uplift, as crustal thickening rates). */
    private void presentThickening() {
        thickNow = new float[N];
        act = new float[N];
        col = new float[N];
        for (int k = 0; k < N; k++) {
            double t = 0;
            int e = sSub[k];
            if (e >= 0 && dSub[k] < 1800) {
                double d = dSub[k], g = Math.min(1.6, Math.max(0.25, eConv[e] / 60));
                // under a continent the arc stands 100-250 km from the trench, which is about 100 km off the coast:
                // where the shelf is wider, the distance is counted from the coast
                boolean cu = plates.get(plate[eUpper[e]]).continental;
                if (cu) d = Math.min(d, dCoast[k] + 110);
                double da = eArc[e], w = d < da ? 75 : 125;
                double arc = 430 * Math.exp(-((d - da) / w) * ((d - da) / w));
                double back = eComp[e] * 380 * smooth(da - 90, da + 70, d) * smooth(da + eBack[e], da + eBack[e] - 220, d);
                t += g * (arc + back);
                if (cu) act[k] = (float) (smooth(da + eBack[e] + 300, da + 100, d) * Math.min(1, g * 1.4));
            }
            e = sColU[k];
            if (e >= 0 && dColU[k] < eRad[e] + 200) {
                double d = dColU[k], g = Math.min(1.6, Math.max(0.25, eConv[e] / 40)) * eColW[e], r = eRad[e];
                t += g * (520 * Math.exp(-(d / 150) * (d / 150)) + 380 * smooth(50, 230, d) * smooth(r, 0.72 * r, d));
                col[k] = (float) Math.max(col[k], smooth(r + 150, 0.6 * r, d));
            }
            e = sColL[k];
            if (e >= 0 && dColL[k] < 700) {
                double d = dColL[k], g = Math.min(1.6, Math.max(0.25, eConv[e] / 40)) * eColW[e];
                t += g * 520 * Math.exp(-(d / 115) * (d / 115));
                col[k] = (float) Math.max(col[k], smooth(450, 150, d));
            }
            e = sRift[k];
            if (e >= 0 && dRift[k] < 900) {
                double d = dRift[k], g = Math.min(1.5, Math.max(0.4, -eConv[e] / 10));
                // twin shoulders either side of the rift floor, on a wide dome
                t += g * (48 * Math.exp(-((d - 70) / 40) * ((d - 70) / 40)) + 14 * Math.exp(-(d / 450) * (d / 450)));
            }
            thickNow[k] = (float) t;
        }
    }

    // ---- old orogens: the sutures of an earlier assembly of each large continent

    /** Earlier sutures found: {age Myr, gain, length km}. */
    final List<double[]> paleo = new ArrayList<>();

    private void paleoSutures(SplittableRandom rnd) {
        presentThickening();
        thickOld = new float[N];
        ageOld = new float[N];
        int[] region = new int[N];
        Arrays.fill(region, -1);
        List<int[]> cellsOf = new ArrayList<>();
        {
            int[] cnt = new int[blockArea.length];
            for (int k = 0; k < N; k++) if (block[k] != 0) cnt[block[k] - 1]++;
            for (int i = 0; i < blockArea.length; i++) cellsOf.add(new int[cnt[i]]);
            Arrays.fill(cnt, 0);
            for (int k = 0; k < N; k++) if (block[k] != 0) cellsOf.get(block[k] - 1)[cnt[block[k] - 1]++] = k;
        }
        int nextRegion = 0;
        List<double[]> pairs = new ArrayList<>();   // per region pair: {age, gain}
        Map<Long, Integer> pairId = new HashMap<>();
        for (int b = 0; b < blockArea.length; b++) {
            if (blockArea[b] < 6) continue;
            int n = (int) Math.max(2, Math.min(7, Math.round(blockArea[b] / 8)));
            int[] seeds = kMeansSeeds(cellsOf.get(b), n, rnd);
            double[] sp = new double[n];
            for (int i = 0; i < n; i++) sp[i] = 0.8 + 0.4 * rnd.nextDouble();
            grow(seeds, nextRegion, sp, cellsOf.get(b), region, 4021);
            nextRegion += n;
        }
        // suture cells and their pair; each pair its own age (only the Phanerozoic ones still stand)
        float[] d = new float[N];
        int[] src = new int[N];
        Arrays.fill(d, Float.MAX_VALUE);
        Arrays.fill(src, -1);
        int[] at = new int[N];
        Heap heap = new Heap(1 << 12);
        for (int k = 0; k < N; k++) {
            if (region[k] < 0) continue;
            for (int dd : new int[]{1, 3, 4, 6}) {
                int q = nb(k, dd);
                if (q < 0 || region[q] < 0 || region[q] == region[k] || block[q] != block[k]) continue;
                long key = pairKey(region[k], region[q]);
                Integer id = pairId.get(key);
                if (id == null) {
                    id = pairs.size();
                    pairId.put(key, id);
                    boolean young = rnd.nextDouble() < 0.55;
                    pairs.add(new double[]{young ? 260 + 230 * rnd.nextDouble() : 600 + 1400 * rnd.nextDouble(),
                            0.65 + 0.6 * rnd.nextDouble(), 0});
                }
                pairs.get(id)[2] += CELL_KM;
                d[k] = 0;
                src[k] = id;
                at[k] = k;
                heap.push(0, k);
            }
        }
        spread(d, src, at, heap, (k, q) -> block[q] == block[k], 600);
        for (int k = 0; k < N; k++) {
            if (src[k] < 0) continue;
            double[] pr = pairs.get(src[k]);
            if (pr[0] > 520) continue;
            thickOld[k] = (float) (pr[1] * 640 * Math.exp(-(d[k] / 135) * (d[k] / 135)));
            ageOld[k] = (float) pr[0];
        }
        for (double[] pr : pairs) paleo.add(pr);
    }

    // ---- passive margins: the rift shoulder when their ocean opened

    /** Distance (km) from the coast over land. */
    float[] dCoast;

    private void margins(float[] e0) {
        thickFlank = new float[N];
        ageFlank = new float[N];
        esc = new float[N];
        // the age of the ocean each continental cell faces, if that ocean is its own plate's (a passive margin)
        float[] dFace = new float[N];
        int[] src = new int[N];
        Arrays.fill(dFace, Float.MAX_VALUE);
        Arrays.fill(src, -1);
        int[] at = new int[N];
        Heap heap = new Heap(1 << 12);
        for (int k = 0; k < N; k++) {
            if (block[k] != 0) continue;
            for (int dd = 0; dd < 8; dd++) {
                int q = nb(k, dd);
                if (q >= 0 && block[q] != 0 && plate[q] == plate[k]) {
                    dFace[k] = 0;
                    src[k] = k;
                    at[k] = k;
                    heap.push(0, k);
                    break;
                }
            }
        }
        spread(dFace, src, at, heap, (k, q) -> block[q] != 0 && plate[q] == plate[k], 700);
        for (int k = 0; k < N; k++) {
            if (block[k] == 0 || src[k] < 0 || e0[k] <= 0) continue;
            float a = age[src[k]];
            if (a <= 0 || a >= 165) continue;
            double dc = dCoast[k];
            thickFlank[k] = (float) (70 * Math.exp(-((dc - 120) / 65) * ((dc - 120) / 65)));
            ageFlank[k] = a;
            esc[k] = (float) (smooth(400, 200, dc) * smooth(165, 120, a));
        }
    }

    // ---- hotspots

    /** Hotspots (unit vectors, mantle frame), and whether each is under a continent. */
    final List<double[]> hot = new ArrayList<>();

    private void hotspots(SplittableRandom rnd) {
        thickHot = new float[N];
        int n = 10 + rnd.nextInt(6);
        for (int i = 0; i < n; i++) {
            double z = 2 * rnd.nextDouble() - 1, lon = 2 * Math.PI * rnd.nextDouble();
            if (Math.abs(z) > 0.9) {
                i--;
                continue;
            }
            double r = Math.sqrt(1 - z * z);
            double[] h = {r * Math.cos(lon), r * Math.sin(lon), z};
            int k = cellOf(h);
            hot.add(new double[]{h[0], h[1], h[2], block[k] != 0 ? 1 : 0, 0.7 + 0.6 * rnd.nextDouble()});
        }
        for (double[] h : hot) {
            if (h[3] == 0) continue;
            near(h, 800, (k, d) -> thickHot[k] += (float) (h[4] * 130 * Math.exp(-(d / 320) * (d / 320))));
        }
    }

    /** Mean thickening rate (m/Myr) of each cell over [t0, t1] (Myr; the present is 0). */
    void rate(double t0, double t1, float[] out) {
        double dt = t1 - t0;
        double now = overlap(t0, t1, -ACTIVE_MYR, 0) / dt, hotW = overlap(t0, t1, -HOT_MYR, 0) / dt;
        for (int k = 0; k < N; k++) {
            double r = now * thickNow[k] + hotW * thickHot[k];
            if (thickOld[k] > 0) r += thickOld[k] * overlap(t0, t1, -ageOld[k] - OLD_PULSE, -ageOld[k]) / dt;
            if (thickFlank[k] > 0) r += thickFlank[k] * overlap(t0, t1, -ageFlank[k] - FLANK_PULSE * 0.75, -ageFlank[k] + FLANK_PULSE * 0.25) / dt;
            out[k] = (float) r;
        }
    }

    private static double overlap(double a0, double a1, double b0, double b1) {
        return Math.max(0, Math.min(a1, b1) - Math.max(a0, b0));
    }

    // =========================================================================
    // Sea floor
    // =========================================================================

    /** Depth of oceanic crust of an age (Myr), m (positive down): Parsons and Sclater 1977. */
    static double depthOfAge(double t) {
        return t < 70 ? 2500 + 350 * Math.sqrt(Math.max(0, t)) : 6400 - 3200 * Math.exp(-t / 62.8);
    }

    /** The sea floor (m) the plates make: age-depth, trenches, outer rises, arcs, continental rises, hotspots. */
    float[] floor;

    private void seaFloor(float[] e0) {
        floor = new float[N];
        float[] dBlock = distanceFrom(k -> block[k] != 0);
        FastNoiseLite nPk = noise((int) (0x5EA ^ shift), 1f / 9f, 2);
        for (int k = 0; k < N; k++) {
            if (block[k] != 0) {
                floor[k] = Float.NaN;
                continue;
            }
            double z = -depthOfAge(age[k]);
            // the continental rise: sediment off the margins
            z += 1100 * Math.exp(-dBlock[k] / 280);
            int e = sLow[k];
            if (e >= 0 && dLow[k] < 600) {
                double d = dLow[k], g = Math.min(1.4, Math.max(0.4, eConv[e] / 60));
                // trench (deeper on older, faster slabs), outer rise beyond it
                double deep = 2600 * g * (0.75 + 0.25 * Math.min(1, age[k] / 100.0));
                z += -deep * Math.exp(-(d / 55) * (d / 55)) + 280 * Math.exp(-((d - 170) / 70) * ((d - 170) / 70));
            }
            e = sSub[k];
            if (e >= 0 && dSub[k] < 700 && !plates.get(plate[eUpper[e]]).continental) {
                // an island arc on the upper oceanic plate: a ridge with volcanoes along it
                double d = dSub[k], da = eArc[e];
                double ridge = Math.exp(-((d - da) / 70) * ((d - da) / 70));
                double pk = Math.max(0, noiseAt(nPk, k, 0));
                z = Math.max(z, -3600 + (2900 + 1900 * pk) * ridge);
            }
            floor[k] = (float) z;
        }
        // hotspots at sea: a swell round each, and the chain of volcanoes the plate carried away from it
        double[] v = new double[3];
        for (double[] h : hot) {
            if (h[3] != 0) continue;
            int p = plate[cellOf(h)];
            double[] om = plates.get(p).omega;
            double w = Math.sqrt(dot(om, om)) / R_KM;   // rad/Myr
            double[] axis = w > 0 ? new double[]{om[0] / (w * R_KM), om[1] / (w * R_KM), om[2] / (w * R_KM)} : new double[]{0, 0, 1};
            List<double[]> chain = new ArrayList<>();
            for (double t = 0; t <= 80; t += 2.5) {
                double[] q = rotate(h, axis, w * t);
                int kq = cellOf(q);
                if (plate[kq] != p || block[kq] != 0) break;
                chain.add(new double[]{q[0], q[1], q[2], t});
            }
            near(h, 700, (k, d) -> {
                if (block[k] == 0) floor[k] += (float) (h[4] * 1000 * Math.exp(-(d / 420) * (d / 420)));
            });
            for (double[] q : chain) {
                // a young volcano stands above the sea; older ones sink with their plate and wear down
                double crest = h[4] * (900 - 4200 * (1 - Math.exp(-q[3] / 28)));
                near(q, 110, (k, d) -> {
                    if (block[k] != 0) return;
                    double cone = Math.exp(-(d / 38) * (d / 38));
                    floor[k] = (float) Math.max(floor[k], floor[k] + (crest - floor[k]) * cone);
                });
            }
        }
    }

    /** Calls {@code f} with every grid cell within about {@code km} of unit vector p and its distance (km). */
    void near(double[] p, double km, java.util.function.BiConsumer<Integer, Double> f) {
        double lat = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, p[2])))), dLat = Math.toDegrees(km / R_KM);
        int g0 = (int) Math.floor((PlanetMap.rowOf(Math.min(90, lat + dLat)) - GR0) / G) - 1;
        int g1 = (int) Math.ceil((PlanetMap.rowOf(Math.max(-90, lat - dLat)) - GR0) / G) + 1;
        int lo = Math.max(0, Math.min(g0, g1)), hi = Math.min(GH - 1, Math.max(g0, g1));
        int c0 = (int) Math.round(Math.atan2(p[1], p[0]) / (2 * Math.PI) * GW);
        double cosR = Math.cos(km / R_KM);
        double[] v = new double[3];
        for (int g = lo; g <= hi; g++) {
            int dc = (int) Math.min(GW / 2, Math.ceil(km / Math.max(1e-3, dxRow[g])) + 1);
            for (int c = c0 - dc; c <= c0 + dc; c++) {
                int k = g * GW + Math.floorMod(c, GW);
                vec(k, v);
                double cd = dot(v, p);
                if (cd < cosR) continue;
                f.accept(k, R_KM * Math.acos(Math.min(1, cd)));
            }
        }
    }

    /** Rotates unit vector p about the unit axis by angle a (rad, right-handed). */
    static double[] rotate(double[] p, double[] ax, double a) {
        double c = Math.cos(a), s = Math.sin(a), d = dot(ax, p);
        double[] x = cross(ax, p);
        return new double[]{p[0] * c + x[0] * s + ax[0] * d * (1 - c), p[1] * c + x[1] * s + ax[1] * d * (1 - c),
                p[2] * c + x[2] * s + ax[2] * d * (1 - c)};
    }

    // =========================================================================
    // Erosion
    // =========================================================================

    /** Relief (m above the lowland base) the uplift and erosion leave; its erosion rate (m/Myr) now; drainage (m2). */
    float[] relief, erosionRate, drainage;

    /**
     * Runs uplift and erosion over the planet's history (from the oldest orogeny still standing to now).
     *
     * @param base lowland elevation (m above the sea) the relief stands on; the sea and the polar ice are fixed
     * @param gP   precipitation (mm/yr), for the runoff
     */
    /**
     * The plates of a planet and the relief they leave: built on the rank-mapped elevation {@code e0} (m) of its
     * grid, eroded with its precipitation {@code gP} (mm) outside the polar rows ({@code wLat} 0).
     */
    static PlanetTectonics of(long seed, boolean supercontinent, float[] e0, int shift, float[] gP, double[] wLat) {
        PlanetTectonics t = new PlanetTectonics(seed, supercontinent, e0, shift);
        float[] base = new float[N];
        for (int k = 0; k < N; k++) base[k] = e0[k] > 0 ? 0.8f * e0[k] : 0f;
        t.erode(base, gP, wLat, seed);
        return t;
    }

    void erode(float[] base, float[] gP, double[] wLat, long seed) {
        com.github.xandergos.terraindiffusionmc.lem.ContinentalErosion.Grid g = new com.github.xandergos.terraindiffusionmc.lem.ContinentalErosion.Grid();
        g.w = GW;
        g.h = GH;
        g.dy = CELL_KM * 1000;
        g.dx = new double[GH];
        g.area = new double[GH];
        for (int r = 0; r < GH; r++) {
            g.dx[r] = dxRow[r] * 1000;
            g.area[r] = Math.max(1e-3, areaRow[r]) * 1e6;
        }
        boolean[] fixed = new boolean[N];
        float[] runoff = new float[N];
        for (int k = 0; k < N; k++) {
            fixed[k] = base[k] <= 0 || wLat[k / GW] <= 0;
            double p = gP[k] / 1000.0;
            // (a Budyko-like share of the rain runs off: little in dry country, most in wet)
            runoff[k] = (float) (p * p / (p + 0.7));
        }
        com.github.xandergos.terraindiffusionmc.lem.ContinentalErosion.Params p = new com.github.xandergos.terraindiffusionmc.lem.ContinentalErosion.Params();
        double oldest = 0;
        for (int k = 0; k < N; k++) {
            if (thickOld[k] > 0) oldest = Math.max(oldest, ageOld[k] + OLD_PULSE);
            if (thickFlank[k] > 0) oldest = Math.max(oldest, ageFlank[k] + FLANK_PULSE);
        }
        List<Double> ts = new ArrayList<>();
        double t = -60 - Math.max(0, Math.ceil((oldest - 60) / 40) * 40);
        while (t < -60) {
            ts.add(t);
            t += 40;
        }
        for (t = -60; t < 0; t += 10) ts.add(t);
        ts.add(0.0);
        p.times = new double[ts.size()];
        for (int i = 0; i < p.times.length; i++) p.times[i] = ts.get(i);
        p.seed = seed;
        com.github.xandergos.terraindiffusionmc.lem.ContinentalErosion.Result r =
                com.github.xandergos.terraindiffusionmc.lem.ContinentalErosion.run(g, base, fixed, runoff, null, null, this::rate, p);
        relief = r.relief;
        erosionRate = r.erosionRate;
        drainage = r.drainage;
    }

    // =========================================================================
    // Heap
    // =========================================================================

    /** Binary min-heap of (key, cell). */
    static final class Heap {
        double[] key;
        int[] id;
        int size;

        Heap(int cap) {
            key = new double[cap];
            id = new int[cap];
        }

        double topKey() {
            return key[0];
        }

        void push(double k, int v) {
            if (size == key.length) {
                key = Arrays.copyOf(key, size * 2);
                id = Arrays.copyOf(id, size * 2);
            }
            int c = size++;
            while (c > 0) {
                int p = (c - 1) >> 1;
                if (key[p] <= k) break;
                key[c] = key[p];
                id[c] = id[p];
                c = p;
            }
            key[c] = k;
            id[c] = v;
        }

        int pop() {
            int top = id[0];
            size--;
            if (size > 0) {
                double k = key[size];
                int v = id[size];
                int c = 0;
                while (true) {
                    int l = 2 * c + 1;
                    if (l >= size) break;
                    int m = l + 1 < size && key[l + 1] < key[l] ? l + 1 : l;
                    if (key[m] >= k) break;
                    key[c] = key[m];
                    id[c] = id[m];
                    c = m;
                }
                key[c] = k;
                id[c] = v;
            }
            return top;
        }
    }

    /** Latitude of the grid rows (the same as PlanetOrogeny's). */
    static final class WorldPlanetGrid {
        static double lat(int g) {
            return com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeOfRow(Math.max(-ZP, Math.min(ZP, GR0 + g * G)));
        }
    }
}
