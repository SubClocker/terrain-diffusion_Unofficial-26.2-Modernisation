package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.lem.ContinentalErosion;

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
 * thickening history that {@link ContinentalErosion} turns into relief.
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
    final long seed;

    /** The rank-mapped elevation (m) the plates were built on. */
    final float[] e0ref;

    /**
     * Whether the plates are laid out so that trenches lie at the foot of the active margins and seven in ten sutures
     * close (new worlds; {@link com.github.xandergos.terraindiffusionmc.world.WorldTectonics#MARGINS}). Without, the
     * plates are the ones older worlds were made with, bit for bit.
     */
    private final boolean margins;

    PlanetTectonics(long seed, boolean supercontinent, float[] e0, int shift, boolean margins) {
        this.margins = margins;
        this.shift = shift;
        this.seed = seed;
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
        stages();
        classify();
        crustAge();
        fronts();
        paleoSutures(rnd);
        margins(e0);
        hotspots(rnd);
        // (the mechanisms added since draw from their own stream, so the plates, sutures and hotspots stay)
        SplittableRandom rnd2 = new SplittableRandom(seed ^ 0x2C0111DE5L);
        collisionStyle(rnd2);
        flatSlabs(rnd2);
        presentThickening();
        failedRifts(rnd2);
        reactivation();
        plumes(rnd2);
        foldBelts(rnd2);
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

    /** Continental blocks (million km2) from which on a block lies on more than one plate, and the size of a further piece. */
    private static final double SPLIT_MKM2 = 26, PIECE_MKM2 = 35;

    /**
     * On how many plates a continental block lies: two from {@link #SPLIT_MKM2} on, more by its size (Eurasia, Africa,
     * Arabia and India, joined by their collisions, are one block on four large plates).
     */
    private int pieces(double area) {
        return area < SPLIT_MKM2 ? 1 : !margins ? 2 : (int) Math.max(2, Math.min(5, Math.round(area / PIECE_MKM2)));
    }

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
            int n = supercontinent ? (int) Math.max(1, Math.min(6, Math.round(blockArea[b] / 30))) : pieces(blockArea[b]);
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
        if (margins) {
            settle();
            cleanUp();
        }
        for (Plate p : plates) p.area = 0;
        for (int k = 0; k < N; k++) plates.get(plate[k]).area += areaRow[k / GW] / 1e6;
    }

    /** Share of the continental margins that is active: about two fifths on Earth. */
    private static final double ACTIVE_SHARE = 0.40;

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
        Arrays.fill(marginDelay, ACTIVE_DELAY);
        int[] mk = new int[4096];           // the margin cells and their seaward directions
        float[] dir = new float[3 * 4096];
        int n = 0;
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
            if (n == mk.length) {
                mk = Arrays.copyOf(mk, 2 * n);
                dir = Arrays.copyOf(dir, 6 * n);
            }
            for (int q = 0; q < 3; q++) dir[3 * n + q] = (float) t[q];
            mk[n++] = k;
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
        if (margins) alongMargin(mk, dir, n, fetch);
        // the widest-facing share of the margins (outside the polar regions) is active: Earth's active margins are
        // about two fifths of its continental margins
        int nm = 0;
        float[] fs = new float[N];
        for (int k = 0; k < N; k++) if (fetch[k] > 0 && Math.abs(latDeg[k / GW]) < 60) fs[nm++] = fetch[k] * (float) cosLat[k / GW];
        Arrays.sort(fs, 0, nm);
        double thr0 = Math.max(3500, nm > 0 ? fs[(int) ((margins ? 1 - ACTIVE_SHARE : 0.48) * nm)] / 0.8 : 5000);
        float[] kind = new float[N];
        for (int k = 0; margins && k < N; k++)
            if (fetch[k] > 0) kind[k] = (float) Math.max(-0.2, Math.min(0.2, fetch[k] / (thr0 * (1 + 0.3 * noiseAt(nDelay, k, 0))) - 1));
        if (margins) alongMargin(mk, dir, n, kind);
        for (int k = 0; k < N; k++) {
            if (fetch[k] <= 0) continue;
            // (active: its front sets out only when nothing else has reached the water it faces, an enclosed sea)
            boolean active = margins ? kind[k] > 0 : fetch[k] > thr0 * (1 + 0.3 * noiseAt(nDelay, k, 0));
            if (active && Math.abs(latDeg[k / GW]) < 62) marginDelay[k] = ACTIVE_DELAY;
            else marginDelay[k] = 150 + 250 * (0.5 + 0.5 * noiseAt(nDelay, k, 977));
        }
    }

    /** Reach (km) along a margin over which the width of the sea it faces, and then its kind, are averaged. */
    private static final double MARGIN_KM = 1200;

    /**
     * Averages {@code v} along the margins: a margin is active or passive over thousands of km, not cell by cell.
     * Only cells of the same continent count that face the same way, so the two coasts of a narrow land stay apart.
     */
    private void alongMargin(int[] mk, float[] dir, int n, float[] v) {
        float[] f = new float[n];
        double cr = Math.cos(MARGIN_KM / R_KM);
        final float[] dr = dir;
        java.util.stream.IntStream.range(0, n).parallel().forEach(i -> {
            int a = mk[i];
            double sum = 0, sw = 0;
            for (int j = 0; j < n; j++) {
                int b = mk[j];
                double c = pv[3 * a] * pv[3 * b] + pv[3 * a + 1] * pv[3 * b + 1] + pv[3 * a + 2] * pv[3 * b + 2];
                if (c <= cr || block[b] != block[a] || plate[b] != plate[a]) continue;
                double w = (c - cr) * (dr[3 * i] * dr[3 * j] + dr[3 * i + 1] * dr[3 * j + 1] + dr[3 * i + 2] * dr[3 * j + 2]);
                if (w <= 0) continue;
                sum += w * v[b];
                sw += w;
            }
            f[i] = sw > 0 ? (float) (sum / sw) : v[a];
        });
        for (int i = 0; i < n; i++) v[mk[i]] = f[i];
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
        // the water in front of an active margin is not for that margin's own plate, whose front would come round from
        // the passive margins beside it and push the trench out to sea: it takes only what no other plate has reached
        int[] own = margins && within == null ? facingActive() : null;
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
                if (own != null && own[q] == o) nt = Math.max(nt, ACTIVE_DELAY + nt * 1e-3);
                if (nt < t[q]) {
                    t[q] = nt;
                    owner[q] = o;
                    heap.push(nt, q);
                }
            }
        }
        for (int k = 0; k < N; k++) if (owner[k] >= 0 && (in == null || in[k])) out[k] = owner[k];
    }

    /** The delay of an active margin: its plate's front sets out only when every other plate has arrived. */
    private static final double ACTIVE_DELAY = 30000;

    /** Per cell of the sea: the continental plate whose active margin is the nearest margin to it, or -1. */
    private int[] facingActive() {
        float[] d = new float[N];
        int[] at = new int[N], lab = new int[N];
        Arrays.fill(d, Float.MAX_VALUE);
        Arrays.fill(lab, -1);
        Heap heap = new Heap(1 << 14);
        for (int k = 0; k < N; k++) {
            if (block[k] == 0 || plate[k] < 0) continue;
            for (int i = 0; i < 8; i++) {
                int q = nb(k, i);
                if (q < 0 || block[q] == block[k]) continue;
                d[k] = 0;
                at[k] = k;
                lab[k] = marginDelay[k] >= ACTIVE_DELAY && fetch[k] > 0 ? plate[k] : -1;
                heap.push(0, k);
                break;
            }
        }
        spread(d, lab, at, heap, (k, q) -> block[q] == 0 || plate[q] < 0, Double.MAX_VALUE);
        int[] out = new int[N];
        warp(d, lab, out);
        return out;
    }

    /** The labels {@code lab} read up to 250 km aside (less near the coast), so their borders wander as plate boundaries do; -1 on the continents. */
    private void warp(float[] d, int[] lab, int[] out) {
        for (int k = 0; k < N; k++) {
            if (block[k] != 0 && plate[k] >= 0) {
                out[k] = -1;
                continue;
            }
            double amp = Math.min(250, 0.35 * d[k]) / R_KM;
            double[] v = vec(k);
            for (int q = 0; q < 3; q++) v[q] += amp * (noiseAt(nGrow1, k, 311 + 173 * q) + 0.5 * noiseAt(nGrow2, k, 911 + 173 * q));
            double l = Math.sqrt(dot(v, v));
            for (int q = 0; q < 3; q++) v[q] /= l;
            int q = cellOf(v);
            out[k] = block[q] != 0 && plate[q] >= 0 ? lab[k] : lab[q];
        }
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

    /** Odds that two pieces of one continental block close on each other (the others rift apart). */
    private static final double COLLIDE_SHARE = 0.7;

    /** Weight of a colliding suture among the boundaries that set the plates' motions (a choice, not measured). */
    private static final double COLLIDE_WEIGHT = 4;

    /** Weight of a boundary that runs against what it is asked for, against one that does as asked. */
    private static final double WRONG_WAY = 6;
    /** Rounds in which the motions are solved with those weights. */
    private static final int MOTION_ROUNDS = 6;
    /** Radius (km) over which the borders of the plates in the open water are smoothed. */
    private static final double SETTLE_KM = 200;

    /**
     * Smooths the plates' borders in the water: each cell joins the plate that holds most of the water round it, so that
     * tongues narrower than about {@link #SETTLE_KM} go. The continents keep their plates, and as only water counts, a
     * trench stays at the foot of its margin.
     */
    private void settle() {
        int rr = (int) Math.ceil(SETTLE_KM / CELL_KM), P = plates.size();
        for (int round = 0; round < 2; round++) {
            int[] old = plate.clone();
            java.util.stream.IntStream.range(0, GH).parallel().forEach(g -> {
                int[] cnt = new int[P], half = new int[2 * rr + 1];
                for (int d = -rr; d <= rr; d++) {
                    double y = d * CELL_KM, w = Math.sqrt(Math.max(0, SETTLE_KM * SETTLE_KM - y * y));
                    int gg = g + d;
                    half[d + rr] = gg < 0 || gg >= GH ? -1 : (int) Math.min(GW / 8, w / dxRow[gg]);
                }
                for (int c = 0; c < GW; c++) {
                    int k = g * GW + c;
                    if (block[k] != 0) continue;
                    // (only near a border)
                    boolean mixed = false;
                    for (int d = 0; d <= 2 * rr && !mixed; d += rr) {
                        if (half[d] < 0) continue;
                        int o = (g + d - rr) * GW, h = Math.max(half[d], half[rr] / 2);
                        for (int e = -h; e <= h && !mixed; e += Math.max(1, h)) mixed = old[o + Math.floorMod(c + e, GW)] != old[k];
                    }
                    if (!mixed) continue;
                    Arrays.fill(cnt, 0);
                    for (int d = 0; d <= 2 * rr; d++)
                        for (int e = -half[d]; e <= half[d]; e++) {
                            int q = (g + d - rr) * GW + Math.floorMod(c + e, GW);
                            if (block[q] == 0) cnt[old[q]]++;
                        }
                    int best = old[k];
                    for (int i = 0; i < P; i++) if (cnt[i] > cnt[best]) best = i;
                    plate[k] = best;
                }
            });
        }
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
        // (of the pieces of a block only those that touch; the longest suture first, so if none is drawn it collides)
        Map<Long, Double> suture = new HashMap<>();
        for (int i = 0; i < nEdge; i++)
            if (block[eA[i]] != 0 && block[eB[i]] != 0) suture.merge(pairKey(plate[eA[i]], plate[eB[i]]), edgeLen(i), Double::sum);
        if (margins) {
            splitPairs.removeIf(pk -> !suture.containsKey(pk));
            splitPairs.sort((x, y) -> Double.compare(suture.get(y), suture.get(x)));
        }
        boolean anyCollision = false;
        for (long pk : splitPairs) {
            boolean col = rnd.nextDouble() < (margins ? COLLIDE_SHARE : 0.5);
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
        // every pair's wish, and what the wishes come to: the Earth does not grow, so what is asked to open is scaled
        // down to what is asked to close (else trenches in the open sea swallow the surplus)
        double close = 0, open = 0;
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
            double w = edgeLen(i);
            if (ca && cb) close += splitMode.getOrDefault(key, M_COLLIDE) == M_RIFT ? 0 : w * pm[3];
            else if (ca || cb) close += w * pm[2];
            else if (pm[0] == M_RIDGE) open += w * pm[1];
            else close += w * pm[1];
        }
        double spread = margins ? Math.min(1, close / Math.max(1, open)) : 1;
        // a boundary that runs the wrong way weighs more in the next round: no trench without a cause in mid-ocean, no
        // ridge along the foot of a continent. Plates sliding past each other are allowed.
        double[] x = null;
        for (int round = 0; round < (margins ? MOTION_ROUNDS : 1); round++) {
            double[] ata = new double[9 * P * P];
            double[] atb = new double[3 * P];
            double wSum = 0;
            for (int i = 0; i < nEdge; i++) {
                int a = eA[i], b = eB[i], pa = plate[a], pb = plate[b];
                long key = pairKey(pa, pb);
                double[] pm = pairMode.get(key);
                boolean ca = block[a] != 0, cb = block[b] != 0;
                double target;
                if (ca && cb) {
                    Integer sm = splitMode.get(key);
                    target = sm != null && sm == M_RIFT ? -pm[4] : pm[3];
                } else if (ca || cb) target = pm[2];
                else target = pm[0] == M_RIDGE ? -pm[1] * spread : pm[1];
                double[] m = mid(i), n = {eN[3 * i], eN[3 * i + 1], eN[3 * i + 2]};
                double[] q = cross(m, n);   // (wA - wB) x m . n = (wA - wB) . (m x n)
                double w = edgeLen(i);
                wSum += w;
                if (x != null && !(ca && cb)) {
                    double now = 0;
                    for (int r = 0; r < 3; r++) now += (x[3 * pa + r] - x[3 * pb + r]) * q[r];
                    if (target < 0 && now > 0 || target > 0 && (ca || cb) && now < 0) {
                        w *= WRONG_WAY;
                        target = 0;
                    }
                }
                // (a suture meant to close counts more than its length: the long trenches round the continents outvote it)
                if (margins && ca && cb && splitMode.getOrDefault(key, M_RIFT) == M_COLLIDE) w *= COLLIDE_WEIGHT;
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
            x = solveSpd(ata, atb, 3 * P);
        }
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
        // the ridges, segmented (their transforms offset the isochrons where the sea floor is sampled: PlanetSeaFloor)
        ridges = new OceanRidges(this, seed);
    }

    /** The plates' ridges, segmented, and the ages along their flow lines. */
    OceanRidges ridges;

    // ---- two-stage plate motions (for hotspot tracks)

    /** Per plate: the Euler vector before its last change of motion (as {@link Plate#omega}), and when it changed (Myr ago). */
    double[][] pastOmega;
    double[] bendT;

    /**
     * Plates change their motion from time to time (the Hawaiian-Emperor bend, about 47 Myr ago: Sharp and Clague 2006).
     * Per plate (its own stream, so nothing else changes): with odds 0.6 a change 25-60 Myr ago, the earlier motion
     * turned 20-60 degrees about the plate's centre and 0.6-1.2 times as fast; else one motion throughout.
     */
    private void stages() {
        int P = plates.size();
        pastOmega = new double[P][];
        bendT = new double[P];
        double[][] cen = new double[P][3];
        for (int k = 0; k < N; k++) {
            double[] c = cen[plate[k]];
            double w = areaRow[k / GW];
            c[0] += w * pv[3 * k];
            c[1] += w * pv[3 * k + 1];
            c[2] += w * pv[3 * k + 2];
        }
        for (int p = 0; p < P; p++) {
            SplittableRandom r = new SplittableRandom(seed ^ 0xBE4D57A6EL ^ (p * 0x9E3779B97F4A7C15L));
            double[] om = plates.get(p).omega;
            double[] c = cen[p];
            double l = Math.sqrt(dot(c, c));
            if (r.nextDouble() >= 0.6 || l < 1e-9) {
                pastOmega[p] = om.clone();
                bendT[p] = 1e9;
                continue;
            }
            double[] ax = {c[0] / l, c[1] / l, c[2] / l};
            double ang = Math.toRadians(20 + 40 * r.nextDouble()) * (r.nextBoolean() ? 1 : -1);
            double f = 0.6 + 0.6 * r.nextDouble();
            double[] o2 = rotate(om, ax, ang);
            for (int q = 0; q < 3; q++) o2[q] *= f;
            pastOmega[p] = o2;
            bendT[p] = 25 + 35 * r.nextDouble();
        }
    }

    /** Where crust of plate p that was over unit vector h {@code tm} Myr ago is now (negative tm: where it will be over h). */
    double[] track(int p, double[] h, double tm) {
        double[] w1 = plates.get(p).omega, w2 = pastOmega[p];
        double t1 = Math.min(tm, bendT[p]), t2 = Math.max(0, tm - bendT[p]);
        double[] q = h;
        if (t2 > 0) q = rot(q, w2, t2);
        return rot(q, w1, t1);
    }

    /** Where crust of plate p now at unit vector x was {@code tm} Myr ago. */
    double[] trackBack(int p, double[] x, double tm) {
        double[] w1 = plates.get(p).omega, w2 = pastOmega[p];
        double t1 = Math.min(tm, bendT[p]), t2 = Math.max(0, tm - bendT[p]);
        double[] q = rot(x, w1, -t1);
        if (t2 > 0) q = rot(q, w2, -t2);
        return q;
    }

    /** Rotates unit vector p by the Euler vector w (mm/yr times the radius) over tm Myr. */
    private static double[] rot(double[] p, double[] w, double tm) {
        double wl = Math.sqrt(dot(w, w));
        if (wl < 1e-12) return p.clone();
        return rotate(p, new double[]{w[0] / wl, w[1] / wl, w[2] / wl}, wl / R_KM * tm);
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

    /**
     * Thickening (m/Myr) of the crust under a fast arc: 250 across its width is 44 km3 of magma per km of arc and Myr,
     * the mean of flare-ups (70-90 or more, about 30 Myr long) and the lulls between them (under 20; Paterson and
     * Ducea 2015).
     */
    static final double ARC_RATE = 250;
    /**
     * And behind an arc whose upper plate is squeezed: the central Andes shortened by about 300 km in 50 Myr (Giambiagi
     * et al. 2022), which makes 22-24 km of crust across the plateau and its thrust belt.
     */
    static final double BACK_RATE = 450;

    /** A trench lies about this far (km) off the coast of the continent above it. */
    static final double TRENCH_KM = 110;
    /** Per edge: how far from the trench the upper plate's land begins (km). */
    float[] eLand;

    /** The land each stretch of a trench faces: the first land met going into the upper plate from it, along 300 km. */
    private void landfall() {
        float[] near = new float[nEdge], has = new float[nEdge];
        Arrays.fill(near, Float.MAX_VALUE);
        for (int k = 0; k < N; k++) if (sSub[k] >= 0 && e0ref[k] > 0) near[sSub[k]] = Math.min(near[sSub[k]], dSub[k]);
        for (int i = 0; i < nEdge; i++) {
            has[i] = near[i] < 1800 ? 1f : 0f;
            if (has[i] == 0) near[i] = 0;
        }
        near = smoothEdges(near, 300);
        has = smoothEdges(has, 300);
        eLand = new float[nEdge];
        for (int i = 0; i < nEdge; i++) eLand[i] = has[i] > 0.02f ? near[i] / has[i] : 1800;
    }

    /** The present thickening, from the fronts (Cortial et al. 2019's uplift, as crustal thickening rates). */
    private void presentThickening() {
        thickNow = new float[N];
        act = new float[N];
        col = new float[N];
        flatNow = new float[N];
        flatPast = new float[N];
        gArc = new float[N];
        gFlat = new float[N];
        gFlatD = new float[N];
        gRoll = new float[N];
        hotArc = new float[N];
        final double arcRate = Double.parseDouble(System.getProperty("td.planet.arcRate", "" + ARC_RATE));
        final double backRate = Double.parseDouble(System.getProperty("td.planet.backRate", "" + BACK_RATE));
        FastNoiseLite nHot = noise((int) (seed ^ (seed >>> 32)) ^ 0x407A, (float) (PlanetMap.KM_PER_CELL / 1400), 2);
        // ---- subduction: the edge's numbers carried to each cell of the upper plate, then smoothed over about 200 km,
        // so neighbouring cells reached from different stretches of the boundary do not differ (no wedges)
        float[][] sp = new float[8][N];
        float[] sw = new float[N];
        landfall();
        for (int k = 0; k < N; k++) {
            int e = sSub[k];
            if (e < 0 || dSub[k] >= 1800) continue;
            sw[k] = 1;
            sp[7][k] = eLand[e];
            sp[0][k] = eArc[e];
            sp[1][k] = eBack[e];
            sp[2][k] = eComp[e];
            sp[3][k] = (float) Math.min(1.6, Math.max(0.25, eConv[e] / 60));
            sp[4][k] = eFlat[e];
            sp[5][k] = eFlatPast[e];
            sp[6][k] = eFlatD[e];
        }
        for (float[] f : sp) {
            for (int k = 0; k < N; k++) f[k] *= sw[k];
            PlanetMap.blur(f, 3, 3);
        }
        float[] sws = sw.clone();
        PlanetMap.blur(sws, 3, 3);
        for (int k = 0; k < N; k++) {
            double t = 0;
            int e = sSub[k];
            if (e >= 0 && dSub[k] < 1800 && sws[k] > 1e-4f) {
                double inv = 1.0 / sws[k];
                double da = sp[0][k] * inv, bw = sp[1][k] * inv, comp = sp[2][k] * inv, g = sp[3][k] * inv;
                double fl = sp[4][k] * inv, fp = sp[5][k] * inv, fd = sp[6][k] * inv;
                double d = dSub[k];
                // under a continent the arc stands 100-250 km from the trench, which is about 100 km off the coast:
                // where the shelf is wider, the distance is counted from the coast that faces the trench (the other
                // coasts of the same land have no arc); a trench across a wide sea makes no margin of the land
                boolean cu = plates.get(plate[eUpper[e]]).continental;
                if (cu) {
                    double land = sp[7][k] * inv;
                    d -= Math.max(0, land - TRENCH_KM);
                    g *= smooth(1000, 700, land);
                }
                double w = d < da ? 75 : 125;
                double arcShape = Math.exp(-((d - da) / w) * ((d - da) / w));
                // a flat slab has no mantle wedge above it: no arc where it is flat now (Gutscher et al. 2000)
                double arc = arcRate * (1 - fl) * arcShape;
                double back = comp * backRate * smooth(da - 90, da + 70, d) * smooth(da + bw, da + bw - 220, d);
                t += g * (arc + back);
                if (cu) {
                    act[k] = (float) (smooth(da + bw + 300, da + 100, d) * Math.min(1, g * 1.4));
                    double hw = 350 + 550 * smooth(-0.8, 0.8, 3.2 * noiseAt(nHot, k, 0));
                    // (even across the back-arc: Currie and Hyndman 2006; none in the fore-arc, which the slab cools)
                    hotArc[k] = (float) (smooth(da - 70, da + 10, d) * smooth(da + hw + 150, da + hw - 50, d) * Math.min(1, g * 1.4));
                    if (e0ref[k] > 0) gArc[k] = (float) ((1 - fl) * Math.exp(-((d - da + 15) / 45) * ((d - da + 15) / 45)) * Math.min(1, g * 1.4));
                    if (fl + fp > 0.02) {
                        // the flat slab drags the base of the upper plate far inland: distributed shortening and
                        // basement uplifts between the arc's old place and the slab's end (Bird 1998)
                        double band = smooth(da + 60, da + 220, d) * smooth(fd, fd - 260, d);
                        flatNow[k] = (float) (fl * band * g);
                        flatPast[k] = (float) (fp * band * g);
                        gFlat[k] = (float) ((fl + fp) * smooth(da + 150, da + 320, d) * smooth(fd - 60, fd - 240, d));
                        gFlatD[k] = dSub[k];
                        // where a past flat slab rolled back, the crust it had thickened stretched: basin and range
                        // between the arc and the uplifts (Great Basin)
                        gRoll[k] = (float) (fp * smooth(da + 40, da + 160, d) * smooth(0.62 * fd, 0.45 * fd, d));
                    }
                }
            }
            e = sRift[k];
            if (e >= 0 && dRift[k] < 900) {
                double d = dRift[k], g = Math.min(1.5, Math.max(0.4, -eConv[e] / 10));
                // twin shoulders either side of the rift floor, on a wide dome
                t += g * (48 * Math.exp(-((d - 70) / 40) * ((d - 70) / 40)) + 14 * Math.exp(-(d / 450) * (d / 450)));
            }
            thickNow[k] = (float) t;
        }
        // ---- collisions: the final belt's crust, for the coasts' kind
        for (int k = 0; k < N; k++) {
            if (colFlux[k] <= 0) continue;
            double dt = colProfile(colS[k], colFlux[k] * colT[k], colDt[k], colCap[k], colEdge[k]);
            col[k] = (float) smooth(2500, 9000, dt);
        }
    }

    // ---- collisions: a narrow doubly vergent wedge, or a wedge and a plateau (mechanism 1)

    /**
     * Width (km) a doubly vergent wedge has when its core reaches the thickest crust the plates can hold (Willett,
     * Beaumont and Fullsack 1993: an Alpine belt is about 200-300 km across), and the share of it on the lower plate
     * (the pro-wedge, the gentler side).
     */
    static final double W_CRIT = 260, F_PRO = 0.6;
    /**
     * Crust thickness (km) the colliding plates bring, and the share of it that stays in the belt. Between India and Asia
     * about half of the crust is missing at the surface (Ingalls et al. 2016), or 40-50 % of India's and 3 % of Asia's
     * (Replumaz et al. 2010), or 30 % of an average crust and none of one that was 23-29 km thick (Yakovlev and Clark
     * 2014): 50 to 100 % stays, some of which escapes sideways. What rivers carry off is the erosion run's part.
     */
    static final double H0 = 35, KEEP = 0.5;

    /** Ranges on a plateau, one every so many km. */
    static final double PLAT_STEP = 280;
    /** How wide (km) the far edge of a plateau is over the weakest crust, and whether it goes by the crust at all. */
    static final double EDGE_WEAK = 560;
    static final boolean EDGES = !"false".equals(System.getProperty("td.planet.plateauEdges"));

    /**
     * How the plateaus end on the far side from the plate that goes under. Against old, cold crust as steeply as a thrust
     * wedge (Tibet against the Tarim and Sichuan basins, 130 km from 4,000 m down to 1,000 m), over crust that an orogeny,
     * a rift or a running arc warmed in the last 250 Myr in a long ramp (its south-east and north-east, 360 km and more):
     * the thick lower crust pushes on under weak ground and not into a block. The widths are Tibet's on a height map, the
     * ages at which crust counts as weak (under 250 Myr) and strong (over 800) are general knowledge from no source read.
     */
    private void plateauEdges() {
        colEdge = new float[N];
        float[] f = new float[N], w = new float[N];
        for (int k = 0; k < N; k++) {
            if (block[k] == 0) continue;
            double a = 2500;
            if (paleoSrc != null && paleoSrc[k] >= 0 && paleoD[k] < 300) a = Math.min(a, paleo.get(paleoSrc[k])[0]);
            if (thickOld[k] > 50) a = Math.min(a, ageOld[k]);
            if (ageFlank[k] > 0 && dCoast[k] < 300) a = Math.min(a, ageFlank[k]);
            if (sSub[k] >= 0 && dSub[k] < 700) a = 0;
            f[k] = (float) (1 - smooth(250, 800, a));
            w[k] = 1;
        }
        // (over about 200 km, so that an edge does not jump along the belt)
        PlanetMap.blur(f, 4, 4);
        PlanetMap.blur(w, 4, 4);
        for (int k = 0; k < N; k++) {
            double steep = (1 - F_PRO) * W_CRIT, weakness = EDGES && w[k] > 1e-3f ? f[k] / w[k] : 0;
            colEdge[k] = (float) (steep + (EDGE_WEAK - steep) * weakness);
        }
    }

    /** Whether long collisions are as old as Earth's (off: most of them young by a draw, 12 Myr in the mean). */
    static final boolean COL_AGES = !"false".equals(System.getProperty("td.planet.colAges"));

    /** Per collision edge: how long ago it began (Myr), the thickest crust it can build (km), the cap of its plateau (km). */
    float[] eColT, eColDt, eColCap;
    /** Per cell: signed distance (km) from the nearest suture (upper plate +), the rate (km2/Myr) of crust its belt
     * keeps, how long ago it began (Myr), the thickest crust (km) and the plateau cap (km). */
    float[] colS, colFlux, colT, colDt, colCap;
    /** Per cell: how wide (km) the far edge of the plateau is there, once it has one ({@link #plateauEdges}). */
    float[] colEdge;

    /**
     * Crustal thickening (m) of a collision belt at signed distance {@code s} (km; the upper plate positive) once it
     * holds {@code area} km2 of extra crust per km of suture. A doubly vergent critical wedge (Willett, Beaumont and
     * Fullsack 1993) grows self-similarly, its width as the square root of what it holds, until its core reaches the
     * thickest crust {@code dtMax} the lithosphere can hold (England and Houseman 1986: the gravitational limit of a
     * thin viscous sheet); past that it grows only as a plateau behind the retro-wedge, on the upper plate (Vanderhaeghe
     * et al. 2003), at most {@code cap} km wide (what an indenter of its width can push: Houseman and England 1986; the
     * rest escapes sideways). Its far edge is {@code edge} km wide, from the wedge's own width on as the plateau grows.
     */
    static double colProfile(double s, double area, double dtMax, double cap, double edge) {
        if (area <= 0) return 0;
        double aCrit = 0.5 * W_CRIT * dtMax;
        double w, peak, lp = 0, far;
        if (area < aCrit) {
            w = Math.sqrt(2 * area * W_CRIT / dtMax);
            peak = dtMax * w / W_CRIT;
            far = (1 - F_PRO) * w;
        } else {
            w = W_CRIT;
            peak = dtMax;
            // (the edge widens first, then the plateau behind it: together they hold what the belt has beyond the wedge)
            double more = (area - aCrit) / dtMax;
            far = Math.min(Math.max(edge, (1 - F_PRO) * w), (1 - F_PRO) * w + 2 * more);
            lp = Math.min(cap, more - 0.5 * (far - (1 - F_PRO) * w));
        }
        double x;
        if (s < 0) x = -s / (F_PRO * w);
        else if (s < lp) {
            // the plateau grew outwards in steps, each a thrust range with a basin behind it, on the old terrane
            // sutures (Tapponnier et al. 2001): ranges about every 280 km, 1.5-2 km above the basins between them
            return 1000 * peak * (1 - 0.09 * (1 - Math.cos(2 * Math.PI * s / PLAT_STEP)) * smooth(lp, lp - 80, s));
        } else x = (s - lp) / far;
        if (x >= 1) return 0;
        // straight flanks (a constant taper), the crest rounded over its last tenth
        double u = 1 - x;
        double r = u > 0.9 ? 0.9 + 0.1 * smooth(0.9, 1.0, u) * (u - 0.9) / 0.1 : u;
        return 1000 * peak * Math.min(1, r / 0.95);
    }

    /**
     * Each collision gets a start time; its convergence since then is the shortening the belt took up. Short or slow
     * collisions (a microplate, a narrow ocean closing) build a narrow arcuate wedge (Alps, Pyrenees); long, fast ones
     * a plateau (Tibet). The closure of an ocean runs along its length (scissor closure), so one belt can be young at one
     * end and old at the other.
     */
    private void collisionStyle(SplittableRandom rnd) {
        final double keep = Double.parseDouble(System.getProperty("td.planet.keep", "" + KEEP));
        eColT = new float[nEdge];
        eColDt = new float[nEdge];
        eColCap = new float[nEdge];
        FastNoiseLite nSc = noise((int) (0xC0111 ^ shift), 1f / 260f, 1);
        Map<Long, double[]> pair = new HashMap<>();
        for (int i = 0; i < nEdge; i++) {
            if (!collision(i)) continue;
            long key = pairKey(plate[eA[i]], plate[eB[i]]);
            double[] pr = pair.get(key);
            if (pr == null) {
                // start of collision at the end that closed first, once the belt's length is known (below)
                pr = new double[]{rnd.nextDouble(), 0, rnd.nextDouble()};
                pair.put(key, pr);
            }
            pr[1] += edgeLen(i);
        }
        // A belt grows along its length as the ocean closes: long ones are old. By general knowledge India met Asia about
        // 50 Myr ago, Burma 45, Adria the Alps 35, Arabia Iran 30, while Taiwan and Timor are 4-5 Myr old; the mean over
        // Earth's running collisions, by length, is about 30 Myr.
        for (double[] pr : pair.values()) {
            double lng = smooth(500, 1500, pr[1]);
            pr[0] = COL_AGES ? (4 + 11 * pr[0]) * (1 - lng) + (15 + 35 * pr[0]) * lng : 4 + 56 * pr[0] * pr[0];
        }
        final double last = COL_AGES ? 0.6 : 0.12;
        // scissor closure: position of each edge along its belt's long axis (0-1, from the end that closed last)
        Map<Long, double[]> axis = new HashMap<>();
        for (int i = 0; i < nEdge; i++) {
            if (!collision(i)) continue;
            double[] m = mid(i), ax = axis.computeIfAbsent(pairKey(plate[eA[i]], plate[eB[i]]), z -> new double[16]);
            for (int q = 0; q < 3; q++) ax[q] += m[q];
            ax[3]++;
            for (int q = 0; q < 3; q++) for (int r = 0; r < 3; r++) ax[4 + 3 * q + r] += m[q] * m[r];
        }
        Map<Long, double[]> dir = new HashMap<>();
        for (Map.Entry<Long, double[]> en : axis.entrySet()) {
            double[] ax = en.getValue();
            double n = ax[3];
            double[] c = new double[9];
            for (int q = 0; q < 3; q++) for (int r = 0; r < 3; r++) c[3 * q + r] = ax[4 + 3 * q + r] / n - ax[q] * ax[r] / (n * n);
            double[] v = {1, 0.7, 0.3};
            for (int it = 0; it < 40; it++) {
                double[] w = {c[0] * v[0] + c[1] * v[1] + c[2] * v[2], c[3] * v[0] + c[4] * v[1] + c[5] * v[2], c[6] * v[0] + c[7] * v[1] + c[8] * v[2]};
                double l = Math.sqrt(dot(w, w));
                if (l < 1e-15) break;
                v = new double[]{w[0] / l, w[1] / l, w[2] / l};
            }
            double sg = pair.get(en.getKey())[2] < 0.5 ? 1 : -1;
            dir.put(en.getKey(), new double[]{sg * v[0], sg * v[1], sg * v[2], Double.MAX_VALUE, -Double.MAX_VALUE});
        }
        for (int i = 0; i < nEdge; i++) {
            if (!collision(i)) continue;
            double[] d = dir.get(pairKey(plate[eA[i]], plate[eB[i]]));
            double x = dot(mid(i), d);
            d[3] = Math.min(d[3], x);
            d[4] = Math.max(d[4], x);
        }
        for (int i = 0; i < nEdge; i++) {
            if (!collision(i)) continue;
            long key = pairKey(plate[eA[i]], plate[eB[i]]);
            double[] pr = pair.get(key), d = dir.get(key);
            int low = eUpper[i] == eA[i] ? eB[i] : eA[i];
            double sAx = d[4] - d[3] > 1e-9 ? (dot(mid(i), d) - d[3]) / (d[4] - d[3]) : 1;
            double t = pr[0] * (last + (1 - last) * sAx) * (1 + 0.2 * noiseAt(nSc, eA[i], 91));
            // a microplate or narrow promontory closes a narrow ocean: short-lived
            if (plates.get(plate[low]).area < 10) t *= 0.6;
            eColT[i] = (float) Math.max(1.5, t);
            // the thickest crust grows with the strain rate the sheet is pushed at (stress ~ rate^(1/n), n = 3)
            eColDt[i] = (float) Math.max(20, Math.min(30, 28 * Math.cbrt(Math.max(5, eConv[i]) / 40)));
            // a plateau reaches at most about half its indenter's width inland
            eColCap[i] = (float) Math.max(150, Math.min(1100, 0.45 * pr[1]));
        }
        eColT = smoothEdges(eColT, 300);
        colS = new float[N];
        colFlux = new float[N];
        colT = new float[N];
        colDt = new float[N];
        colCap = new float[N];
        float[] w = new float[N];
        for (int k = 0; k < N; k++) {
            boolean up = dColU[k] <= dColL[k];
            int e = up ? sColU[k] : sColL[k];
            if (e < 0) continue;
            double d = up ? dColU[k] : dColL[k];
            if (d > (up ? 2000 : 700)) continue;
            colS[k] = (float) (up ? d : -d);
            w[k] = 1;
            colFlux[k] = (float) (keep * Math.max(5, Math.min(50, eConv[e])) * H0 * eColW[e]);
            colT[k] = eColT[e];
            colDt[k] = eColDt[e];
            colCap[k] = eColCap[e];
        }
        // (smoothed, so a cell's numbers do not jump where its nearest suture edge changes)
        float[] ws = w.clone();
        PlanetMap.blur(ws, 2, 2);
        for (float[] f : new float[][]{colFlux, colT, colDt, colCap}) {
            for (int k = 0; k < N; k++) f[k] *= w[k];
            PlanetMap.blur(f, 2, 2);
            for (int k = 0; k < N; k++) f[k] = w[k] > 0 && ws[k] > 1e-4f ? f[k] / ws[k] : 0f;
        }
        for (int k = 0; k < N; k++) if (colFlux[k] > 0) colFlux[k] *= Math.min(1f, ws[k] * 1.6f);
        plateauEdges();
    }

    // ---- flat slabs (mechanism 2)

    /** Per edge: how flat the slab under it is now (0-1), was until it rolled back (0-1), and how far inland it reaches (km). */
    float[] eFlat, eFlatPast, eFlatD;
    /** Per cell: flat-slab thickening weight now and in the past; Laramide uplift weight and distance from the trench (km);
     * basin-and-range after roll-back; the volcanic arc (0-1). */
    float[] flatNow, flatPast, gFlat, gFlatD, gRoll, gArc;
    /** How hot the back-arc lithosphere is (0-1): all of it 250 to 900 km wide behind the arc (Hyndman et al. 2005). */
    float[] hotArc;
    static final double FLAT_RATE = 230, FLAT_MYR = 30, FLAT_PAST0 = 75, FLAT_PAST1 = 40;
    /** Where buoyant sea floor (aseismic ridges, oceanic plateaus) reaches a trench: {x, y, z, half length km, reach km, past}. */
    final List<double[]> flatHits = new ArrayList<>();

    /**
     * Flat slabs: where buoyant oceanic crust (an aseismic ridge a hotspot left, or an oceanic plateau) reaches a
     * trench under a continent whose plate advances on the trench, the slab flattens under it (Gutscher, Spakman, Bijwaard
     * and Engdahl 2000; van Hunen, van den Berg and Vlaar 2002): the arc goes out over it and the shortening moves far
     * inland, as thick-skinned basement uplifts (Laramide, Sierras Pampeanas). Some flat slabs belong to the past: their
     * slab has rolled back, the arc is back, and the crust it had thickened is stretching (basin and range).
     */
    private void flatSlabs(SplittableRandom rnd) {
        eFlat = new float[nEdge];
        eFlatPast = new float[nEdge];
        eFlatD = new float[nEdge];
        // subduction edges under continents, and the lower plate of each
        List<Integer> cand = new ArrayList<>();
        for (int i = 0; i < nEdge; i++)
            if (subduction(i) && eUpper[i] >= 0 && block[eUpper[i]] != 0 && plates.get(plate[eUpper[i]]).continental) cand.add(i);
        if (cand.isEmpty()) return;
        // aseismic ridges: the track of a hotspot carried by its plate to a trench
        for (double[] h : hot) {
            if (h[3] != 0) continue;
            int p = plate[cellOf(h)];
            double[] om = plates.get(p).omega;
            double wv = Math.sqrt(dot(om, om)) / R_KM;
            if (wv <= 0) continue;
            double[] last = null;
            for (double t = 0; t <= 140; t += 1.5) {
                double[] q = track(p, h, t);
                int kq = cellOf(q);
                if (plate[kq] != p) break;
                last = q;
            }
            if (last != null) hitTrench(cand, last, p, 260 + 160 * rnd.nextDouble(), false, rnd);
        }
        // oceanic plateaus on their way to a trench (Ontong Java, Shatsky Rise): one or two per world
        int nPlat = rnd.nextDouble() < 0.9 ? 1 + rnd.nextInt(2) : 0;
        List<Integer> push = new ArrayList<>();
        for (int i : cand) if (eComp[i] > 0.5) push.add(i);
        if (push.isEmpty()) push = cand;
        for (int j = 0; j < nPlat; j++) {
            int i = push.get(rnd.nextInt(push.size()));
            int low = eUpper[i] == eA[i] ? eB[i] : eA[i];
            if (block[low] != 0) continue;
            hitTrench(cand, mid(i), plate[low], 320 + 200 * rnd.nextDouble(), rnd.nextDouble() < 0.45, rnd);
        }
        for (int i : cand) {
            double[] m = mid(i);
            int up = eUpper[i], low = up == eA[i] ? eB[i] : eA[i];
            double sg = up == eA[i] ? 1 : -1;
            double[] n = {sg * eN[3 * i], sg * eN[3 * i + 1], sg * eN[3 * i + 2]};
            // van Hunen et al. 2002: an upper plate moving on the trench, and young (warm, buoyant) slab, help
            double adv = smooth(-12, 12, dot(velocity(plate[up], m), n));
            double young = smooth(60, 25, Math.max(0, age[low]));
            double now = 0, past = 0, reach = 0;
            for (double[] h : flatHits) {
                double dd = gc(m, new double[]{h[0], h[1], h[2]});
                double f = Math.exp(-(dd / h[3]) * (dd / h[3]));
                if (h[5] > 0) past = Math.max(past, f);
                else now = Math.max(now, f);
                if (f > 0.1) reach = Math.max(reach, h[4]);
            }
            eFlat[i] = (float) smooth(0.3, 0.6, now * (0.45 + 0.55 * adv) + 0.15 * young * adv);
            eFlatPast[i] = (float) smooth(0.3, 0.6, past * (0.45 + 0.55 * adv));
            eFlatD[i] = (float) (reach > 0 ? reach : 800);
        }
        // smoothed along the trench only: the pair's other edges (transform, ridge) carry no slab
        float[] on = new float[nEdge];
        for (int i : cand) on[i] = 1;
        eFlat = smoothOn(eFlat, on, 200);
        eFlatPast = smoothOn(eFlatPast, on, 200);
        eFlatD = smoothOn(eFlatD, on, 300);
    }

    /** {@link #smoothEdges} over the edges where {@code on} is 1 only. */
    private float[] smoothOn(float[] v, float[] on, double radiusKm) {
        float[] vw = new float[nEdge];
        for (int i = 0; i < nEdge; i++) vw[i] = v[i] * on[i];
        float[] a = smoothEdges(vw, radiusKm), b = smoothEdges(on, radiusKm);
        float[] out = new float[nEdge];
        for (int i = 0; i < nEdge; i++) out[i] = on[i] > 0 && b[i] > 1e-6f ? a[i] / b[i] : v[i];
        return out;
    }

    /** A ridge or plateau of plate {@code p} near {@code q}: if a trench under a continent is within reach, a flat slab there. */
    private void hitTrench(List<Integer> cand, double[] q, int p, double half, boolean past, SplittableRandom rnd) {
        double best = 260;
        int bi = -1;
        for (int i : cand) {
            int low = eUpper[i] == eA[i] ? eB[i] : eA[i];
            if (plate[low] != p) continue;
            double dd = gc(q, mid(i));
            if (dd < best) {
                best = dd;
                bi = i;
            }
        }
        if (bi < 0) return;
        double[] m = mid(bi);
        // Gutscher et al. 2000: flat segments carry the slab 300-700 km past the arc; the Laramide slab over 1,000 km
        flatHits.add(new double[]{m[0], m[1], m[2], half, 650 + 650 * rnd.nextDouble(), past ? 1 : 0});
    }

    // ---- old orogens: the sutures of an earlier assembly of each large continent

    /** The older blocks of the large continents, the distance (km) from their sutures and the suture pair. */
    int[] paleoRegion, paleoSrc;
    float[] paleoD;
    /** Earlier sutures found: {age Myr, gain, length km, region a, region b}. */
    final List<double[]> paleo = new ArrayList<>();

    private void paleoSutures(SplittableRandom rnd) {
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
                    // (young: from the last closures before the running ones on; the Cimmerian and Verkhoyansk belts
                    // are 100-250 Myr old, the Urals and Appalachians 250-350. The erosion run wears them down)
                    pairs.add(new double[]{young ? margins ? 60 + 430 * rnd.nextDouble() : 260 + 230 * rnd.nextDouble() : 600 + 1400 * rnd.nextDouble(),
                            0.65 + 0.6 * rnd.nextDouble(), 0, region[k], region[q]});
                }
                pairs.get(id)[2] += CELL_KM;
                d[k] = 0;
                src[k] = id;
                at[k] = k;
                heap.push(0, k);
            }
        }
        spread(d, src, at, heap, (k, q) -> block[q] == block[k], 600);
        paleoRegion = region;
        paleoD = d;
        paleoSrc = src;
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
    }

    // ---- failed rifts and the reactivation of weak zones (mechanism 3)

    /** Weak zones of the continents: 1 an old suture, 2 a failed rift arm. */
    byte[] weak;
    /** Failed rift arms: when they stretched (Myr ago, their ocean's opening) and how much (0-1, inland less). */
    float[] ageFailed, failedStrength;
    /** Inversion of weak zones under far-field compression: thickening rate (m/Myr) over the last {@link #INV_MYR} Myr. */
    float[] thickInv;
    /** Far-field compression (0-1.3) transmitted into each continental cell. */
    float[] stress;
    static final double INV_MYR = 25, INV_RATE = 560, INV_HALF = 46;

    /**
     * Failed rift arms: where a continent broke up, the third arm of each triple junction often stopped, leaving a
     * graben running inland from the passive margin (Burke and Dewey 1973: Benue Trough, Reelfoot rift). Its thinned,
     * faulted crust is weak.
     */
    private void failedRifts(SplittableRandom rnd) {
        weak = new byte[N];
        ageFailed = new float[N];
        failedStrength = new float[N];
        for (int k = 0; k < N; k++) if (paleoD != null && paleoSrc[k] >= 0 && paleoD[k] < 1) weak[k] = 1;
        for (int b = 0; b < blockArea.length; b++) {
            if (blockArea[b] < 6) continue;
            int n = (int) Math.max(1, Math.min(4, Math.round(blockArea[b] / 14 * (0.5 + rnd.nextDouble()))));
            List<Integer> starts = new ArrayList<>();
            for (int k = 0; k < N; k++) if (block[k] == b + 1 && thickFlank[k] > 0 && dCoast[k] < 60) starts.add(k);
            final int id = b + 1;
            for (int j = 0; j < n && !starts.isEmpty(); j++) {
                int k0 = starts.get(rnd.nextInt(starts.size()));
                double[] p = vec(k0);
                // inland: up the gradient of the distance from the coast
                double[] t = gradDir(dCoast, k0);
                if (t == null) continue;
                double len = 450 + 650 * rnd.nextDouble(), turn = 0;
                // (when its ocean opened, and how far it got: stronger near the margin, fading inland)
                final float opened = ageFlank[k0] > 0 ? ageFlank[k0] : 150f;
                for (double s = 0; s < len; s += 30) {
                    final double[] pp = p;
                    final float str = (float) (1 - 0.6 * s / len);
                    near(pp, 28, (k, d) -> {
                        if (block[k] == id) {
                            weak[k] = 2;
                            ageFailed[k] = opened;
                            failedStrength[k] = Math.max(failedStrength[k], str);
                        }
                    });
                    turn = 0.8 * turn + 0.12 * (rnd.nextDouble() - 0.5);
                    t = PlanetOrogeny.turn(p, t, turn);
                    p = PlanetOrogeny.step(p, t, 30);
                    int kk = cellOf(p);
                    if (block[kk] != b + 1 || s > 250 && dCoast[kk] < 120) break;
                }
            }
        }
    }

    /** The unit tangent (grid frame) pointing up the gradient of a cell field at k, or null if flat. */
    double[] gradDir(float[] f, int k) {
        int g = k / GW, c = k % GW;
        if (g < 1 || g > GH - 2) return null;
        double ge = (f[g * GW + (c + 1) % GW] - f[g * GW + (c + GW - 1) % GW]) / (2 * dxRow[g]);
        double gn = (f[k - GW] - f[k + GW]) / (2 * CELL_KM);
        if (!(Math.abs(ge) + Math.abs(gn) > 1e-6) || Math.abs(ge) > 1e6 || Math.abs(gn) > 1e6) return null;
        double[] e = {-sinLon[c], cosLon[c], 0}, nn = {-sinLat[g] * cosLon[c], -sinLat[g] * sinLon[c], cosLat[g]};
        double l = Math.hypot(ge, gn);
        return new double[]{(ge * e[0] + gn * nn[0]) / l, (ge * e[1] + gn * nn[1]) / l, (ge * e[2] + gn * nn[2]) / l};
    }

    /**
     * Far-field compression reactivates weak zones (Atlas, High Atlas, Tian Shan): the stress a collision or a
     * compressive (Andean) margin puts on its plate is carried into the interior, fading over a distance set by the
     * length of the boundary that pushes (a thin viscous sheet: about a third of the wavelength of the boundary's
     * velocity, less as the stress exponent n grows, as 1/sqrt(n); England, Houseman and Sonder 1985). Where it meets a
     * weak zone striking across it, the zone inverts (Ziegler, Cloetingh and van Wees 1995): a narrow range, 2-4 km high,
     * over the old rift or suture, while the strong crust round it stays as it was.
     */
    private void reactivation() {
        thickInv = new float[N];
        stress = new float[N];
        // ---- compressive boundaries: their push, decay length and direction
        Map<Long, Double> pairLen = new HashMap<>();
        for (int i = 0; i < nEdge; i++)
            if (eType[i] == CONVERGENT) pairLen.merge(pairKey(plate[eA[i]], plate[eB[i]]), edgeLen(i), Double::sum);
        float[] mag = new float[nEdge], ls = new float[nEdge];
        for (int i = 0; i < nEdge; i++) {
            if (eType[i] != CONVERGENT) continue;
            double m = 0;
            if (collision(i)) m = Math.min(1.3, Math.max(5, eConv[i]) / 32) * eColW[i];
            else if (subduction(i) && eUpper[i] >= 0 && plates.get(plate[eUpper[i]]).continental)
                m = (0.75 * eComp[i] + 0.6 * eFlat[i]) * Math.min(1.2, eConv[i] / 60);
            mag[i] = (float) m;
            double lambda = 2 * pairLen.get(pairKey(plate[eA[i]], plate[eB[i]]));
            ls[i] = (float) Math.max(250, Math.min(1100, lambda / (3 * Math.sqrt(3))));
        }
        mag = smoothEdges(mag, 350);
        ls = smoothEdges(ls, 350);
        float[] d = new float[N];
        int[] src = new int[N];
        Arrays.fill(d, Float.MAX_VALUE);
        Arrays.fill(src, -1);
        int[] at = new int[N];
        Heap heap = new Heap(1 << 12);
        for (int i = 0; i < nEdge; i++) {
            if (mag[i] <= 0.05) continue;
            for (int k : new int[]{eA[i], eB[i]}) {
                if (block[k] == 0) continue;
                if (subduction(i) && k != eUpper[i]) continue;
                d[k] = 0;
                src[k] = i;
                at[k] = k;
                heap.push(0, k);
            }
        }
        spread(d, src, at, heap, (k, q) -> plate[q] == plate[k] && block[q] != 0, 3000);
        // compression direction (east, north) per cell: the boundary's normal at the cell
        float[] ce = new float[N], cn = new float[N];
        for (int k = 0; k < N; k++) {
            int i = src[k];
            if (i < 0) continue;
            stress[k] = (float) (mag[i] * Math.exp(-d[k] / ls[i]));
            int g = k / GW, c = k % GW;
            double[] e = {-sinLon[c], cosLon[c], 0}, nn = {-sinLat[g] * cosLon[c], -sinLat[g] * sinLon[c], cosLat[g]};
            double[] n = {eN[3 * i], eN[3 * i + 1], eN[3 * i + 2]};
            ce[k] = (float) dot(n, e);
            cn[k] = (float) dot(n, nn);
        }
        // (smoothed: where the nearest pushing boundary changes, the stress does not step)
        PlanetMap.blur(stress, 3, 3);
        PlanetMap.blur(ce, 3, 3);
        PlanetMap.blur(cn, 3, 3);
        for (int k = 0; k < N; k++) {
            double l = Math.hypot(ce[k], cn[k]);
            if (l > 1e-6) {
                ce[k] /= (float) l;
                cn[k] /= (float) l;
            }
            if (block[k] == 0) stress[k] = 0;
        }
        // ---- weak zones: distance, and their strike from the structure tensor of that distance (doubled angles)
        float[] dw = new float[N];
        int[] ws = new int[N];
        Arrays.fill(dw, Float.MAX_VALUE);
        Arrays.fill(ws, -1);
        Heap h2 = new Heap(1 << 12);
        int[] at2 = new int[N];
        for (int k = 0; k < N; k++)
            if (weak[k] != 0) {
                dw[k] = 0;
                ws[k] = weak[k];
                at2[k] = k;
                h2.push(0, k);
            }
        spread(dw, ws, at2, h2, (k, q) -> block[q] != 0, 260);
        float[] jxx = new float[N], jxy = new float[N];
        for (int g = 1; g < GH - 1; g++)
            for (int c = 0; c < GW; c++) {
                int k = g * GW + c;
                if (dw[k] > 200) continue;
                int ke = g * GW + (c + 1) % GW, kw = g * GW + (c + GW - 1) % GW;
                if (dw[ke] > 1e6 || dw[kw] > 1e6 || dw[k - GW] > 1e6 || dw[k + GW] > 1e6) continue;
                double ge = (dw[ke] - dw[kw]) / (2 * dxRow[g]), gn = (dw[k - GW] - dw[k + GW]) / (2 * CELL_KM);
                jxx[k] = (float) (ge * ge - gn * gn);
                jxy[k] = (float) (2 * ge * gn);
            }
        PlanetMap.blur(jxx, 2, 2);
        PlanetMap.blur(jxy, 2, 2);
        for (int k = 0; k < N; k++) {
            if (dw[k] > 200 || stress[k] <= 0 || ws[k] < 0) continue;
            double l = Math.hypot(jxx[k], jxy[k]);
            if (l < 1e-6) continue;
            // the zone's normal is the dominant gradient direction; compression along it inverts the zone
            double ang = 0.5 * Math.atan2(jxy[k], jxx[k]);
            double ne = Math.cos(ang), nn = Math.sin(ang);
            double orient = (ne * ce[k] + nn * cn[k]) * (ne * ce[k] + nn * cn[k]);
            double weakness = ws[k] == 2 ? 1.0 : 0.8;
            double inv = stress[k] * orient * weakness;
            // (not inside the belt that pushes: that is its own range)
            double amp = smooth(0.18, 0.5, inv) * smooth(220, 420, d[k]);
            thickInv[k] = (float) (INV_RATE * amp * Math.exp(-(dw[k] / INV_HALF) * (dw[k] / INV_HALF)));
        }
    }

    // ---- plumes under continents (mechanism 4)

    /** Plumes under continents: {x, y, z (mantle frame), buoyancy flux Mg/s, swell radius km, swell height m, field radius km}. */
    final List<double[]> plumes = new ArrayList<>();
    /** Flood basalt provinces: {x, y, z, radius km, lava thickness m}. */
    final List<double[]> traps = new ArrayList<>();
    /** Per cell: volcanic field (0-1: scoria cones, maars, lava), flood basalt (0-1), volcanic rock (0-1). */
    float[] gVolc, gTrap, gVrock;

    /**
     * A plume under a continent lifts a swell whose cross-section is set by the plume's buoyancy flux B and the plate's
     * speed v over it, {@code B = rho_m W E v} (Sleep 1990; at sea rho_m - rho_w), with a width W that grows as
     * B^(1/2): a weak plume under a slow plate lifts a few hundred metres over 250-400 km (Massif Central, Eifel,
     * Hoggar). Small plumes rise preferentially under old orogens, whose lithosphere is thin and faulted (the
     * Cenozoic volcanism of Variscan Europe). A volcanic field stands over the plume; a plume with a large head
     * erupted a flood basalt (Deccan, Columbia River), since carried away from it by the plate.
     */
    private void plumes(SplittableRandom rnd) {
        thickHot = new float[N];
        gVolc = new float[N];
        gTrap = new float[N];
        gVrock = new float[N];
        List<double[]> pl = new ArrayList<>();
        for (double[] h : hot) {
            if (h[3] == 0) continue;
            // buoyancy flux (Mg/s): Sleep's 1990 list is mostly 0.3-2, a few up to 8
            double b = Math.min(6, Math.exp(Math.log(0.9) + 0.75 * gauss(rnd))) * h[4];
            pl.add(new double[]{h[0], h[1], h[2], b});
        }
        // small plumes under old orogens
        List<Integer> old = new ArrayList<>();
        for (int k = 0; k < N; k++) if (thickOld[k] > 150 && e0ref[k] > 0 && Math.abs(latDeg[k / GW]) < 60) old.add(k);
        int extra = old.isEmpty() ? 0 : 1 + rnd.nextInt(2);
        for (int j = 0; j < extra; j++) {
            double[] v = vec(old.get(rnd.nextInt(old.size())));
            boolean ok = true;
            for (double[] q : pl) ok &= gc(v, q) > 900;
            if (ok) pl.add(new double[]{v[0], v[1], v[2], 0.2 + 0.4 * rnd.nextDouble()});
        }
        // the head of a starting plume is far larger than its tail's flux tells (Campbell and Griffiths 1990): the
        // largest plume under a continent most often left a flood basalt, any very strong one did
        double[] biggest = null;
        for (double[] q : pl) if (block[cellOf(q)] != 0 && (biggest == null || q[3] > biggest[3])) biggest = q;
        boolean bigHead = rnd.nextDouble() < 0.75;
        for (double[] q : pl) {
            int k0 = cellOf(q);
            if (block[k0] == 0) continue;
            double[] vel = velocity(plate[k0], q);
            double v = Math.max(8, Math.sqrt(dot(vel, vel)));          // mm/yr
            double b = q[3];
            double rad = Math.max(120, Math.min(480, 190 * Math.sqrt(b)));       // swell half-width (km)
            double wM = 2 * rad * 1000, vMs = v * 1e-3 / 3.156e7;
            double e = Math.max(150, Math.min(1200, b * 1000 / (3300 * vMs * wM)));
            double rf = Math.max(45, Math.min(160, 0.38 * rad));
            plumes.add(new double[]{q[0], q[1], q[2], b, rad, e, rf});
            // (the swell is dynamic uplift, not thicker crust: ContinentalIsostasy raises it, thickHot stays 0)
            near(q, rf * 1.4, (k, d) -> {
                if (block[k] != 0) gVolc[k] = (float) Math.max(gVolc[k], smooth(rf * 1.35, rf * 0.6, d));
            });
            // a large plume head: flood basalt, erupted 15-60 Myr ago and carried along with the plate
            if ((b > 2.2 || (q == biggest && bigHead)) && traps.size() < 2) {
                double[] om = plates.get(plate[k0]).omega;
                double wv = Math.sqrt(dot(om, om)) / R_KM;
                double[] c = q;
                if (wv > 0) {
                    double[] axis = {om[0] / (wv * R_KM), om[1] / (wv * R_KM), om[2] / (wv * R_KM)};
                    double t = 15 + 45 * rnd.nextDouble();
                    double[] c2 = rotate(q, axis, wv * t);
                    if (block[cellOf(c2)] != 0 && plate[cellOf(c2)] == plate[k0]) c = c2;
                }
                double tr = 260 + 300 * rnd.nextDouble();
                traps.add(new double[]{c[0], c[1], c[2], tr, 700 + 900 * rnd.nextDouble()});
            }
        }
        for (double[] t : traps)
            near(t, t[3] * 1.3, (k, d) -> {
                if (block[k] != 0) gTrap[k] = (float) Math.max(gTrap[k], smooth(t[3] * 1.25, t[3] * 0.75, d));
            });
        for (int k = 0; k < N; k++) gVrock[k] = Math.max(Math.max(gVolc[k], gTrap[k]), 0.9f * gArc[k]);
    }

    private static double gauss(SplittableRandom r) {
        return Math.sqrt(-2 * Math.log(1 - r.nextDouble())) * Math.cos(2 * Math.PI * r.nextDouble());
    }

    // ---- fold-thrust belts (mechanism 5)

    /**
     * Per cell: fold-thrust belt weight in the forelands of old orogens (0-1, folds since eroded into valley and ridge),
     * and of young collision belts (0-1, folds that still stand: Jura, Zagros), the distance (km) across the belt the
     * folds run parallel to, and their wavelength (km).
     */
    float[] gVR, gVRy, gVRd, gVRlam;

    /**
     * Fold-thrust belts. Each old suture had a lower plate whose margin was thrust over its foreland; the cover there was
     * folded into long folds parallel to the suture (fault-bend folds over a basal detachment: Rich 1934, Suppe 1983),
     * 100-250 km from it (Appalachian Valley and Ridge, Ouachitas, Cape Fold Belt). Young collision belts have the same
     * on their lower plate just outside the pro-wedge (Jura, Zagros).
     */
    private void foldBelts(SplittableRandom rnd) {
        gVR = new float[N];
        gVRy = new float[N];
        gVRd = new float[N];
        gVRlam = new float[N];
        FastNoiseLite nVR = noise((int) (0xF01D ^ shift), 1f / 160f, 2);
        Map<Integer, double[]> side = new HashMap<>();
        if (paleoSrc != null)
            for (int k = 0; k < N; k++) {
                int s = paleoSrc[k];
                if (s < 0) continue;
                double[] pr = paleo.get(s);
                if (pr[0] > 520 || paleoRegion[k] < 0) continue;
                double[] f = side.computeIfAbsent(s, z -> new double[]{rnd.nextDouble() < 0.5 ? pr[3] : pr[4],
                        6 + 8 * rnd.nextDouble(), rnd.nextDouble() < 0.5 ? 1 : 0, 1000 * rnd.nextDouble()});
                if (f[2] == 0 || paleoRegion[k] != (int) f[0]) continue;
                double d = paleoD[k];
                // (along part of the suture only: the foreland was folded where a promontory met it)
                double along = smooth(-0.05, 0.25, noiseAt(nVR, k, f[3]));
                gVR[k] = (float) (along * smooth(70, 115, d) * smooth(290, 225, d));
                gVRd[k] = (float) d;
                gVRlam[k] = (float) f[1];
            }
        for (int k = 0; k < N; k++) {
            if (colFlux[k] <= 0 || colS[k] >= 0 || e0ref[k] <= 0) continue;
            double area = colFlux[k] * colT[k];
            double aCrit = 0.5 * W_CRIT * colDt[k];
            double w = area < aCrit ? Math.sqrt(2 * area * W_CRIT / colDt[k]) : W_CRIT;
            double wp = F_PRO * w, s = -colS[k];
            gVRy[k] = (float) (smooth(wp - 30, wp + 10, s) * smooth(wp + 170, wp + 110, s));
            if (gVR[k] <= 0) {
                gVRd[k] = (float) s;
                gVRlam[k] = 9;
            }
        }
    }

    /** Mean thickening rate (m/Myr) of each cell over [t0, t1] (Myr; the present is 0). */
    void rate(double t0, double t1, float[] out) {
        double dt = t1 - t0;
        double now = overlap(t0, t1, -ACTIVE_MYR, 0) / dt, hotW = overlap(t0, t1, -HOT_MYR, 0) / dt;
        double flatW = overlap(t0, t1, -FLAT_MYR, 0) / dt, pastW = overlap(t0, t1, -FLAT_PAST0, -FLAT_PAST1) / dt;
        double invW = overlap(t0, t1, -INV_MYR, 0) / dt;
        for (int k = 0; k < N; k++) {
            double r = now * thickNow[k] + hotW * thickHot[k] + invW * thickInv[k];
            if (flatNow[k] > 0) r += flatW * FLAT_RATE * flatNow[k];
            if (flatPast[k] > 0) r += pastW * FLAT_RATE * flatPast[k];
            if (colFlux[k] > 0 && t1 > -colT[k]) {
                double a0 = colFlux[k] * Math.max(0, t0 + colT[k]), a1 = colFlux[k] * Math.max(0, t1 + colT[k]);
                r += (colProfile(colS[k], a1, colDt[k], colCap[k], colEdge[k]) - colProfile(colS[k], a0, colDt[k], colCap[k], colEdge[k])) / dt;
            }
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

    /** Depth of oceanic crust of an age (Myr), m (positive down): GDH1 (Stein and Stein 1992). */
    static double depthOfAge(double t) {
        return PlanetSeaFloor.depthOfAge(t);
    }

    /** The sea floor the plates make ({@link PlanetSeaFloor}), and its values at the grid's cells (m; NaN on continents). */
    PlanetSeaFloor sea;
    float[] floor;

    /** Builds the sea floor: {@code gT} sea-level temperature (degC) of the grid, for the reefs. */
    void seaFloor(float[] e0, float[] gT) {
        sea = new PlanetSeaFloor(this, e0, gT, seed);
        floor = sea.floorG.clone();
        for (int k = 0; k < N; k++) if (block[k] != 0) floor[k] = Float.NaN;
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

    /**
     * On the grid: mean surface (m) of the land after uplift and erosion, relief above the isostatic platform (m),
     * erosion rate now (m/Myr), drainage (m3/yr), how much the ground changes the rain (1 = not at all), and
     * the share of each cell whose water never reaches the sea.
     */
    float[] surface, relief, erosionRate, drainage, rain, closed;
    /** The same surface (m) on every coarse cell of the hint (rows -ZP..ZP x {@link PlanetMap#NC}); 0 where it is not computed. */
    short[] fine;
    /** The continents' platform, swells, dynamic topography and stretched basins ({@link ContinentalIsostasy}). */
    ContinentalIsostasy iso;

    /**
     * The plates of a planet and their sea floor, and the platform the continents stand on: built on the rank-mapped
     * elevation {@code e0} (m) of its grid. The relief comes with {@link #erode}.
     */
    static PlanetTectonics of(long seed, boolean supercontinent, float[] e0, int shift, float[] gT, boolean margins) {
        PlanetTectonics t = new PlanetTectonics(seed, supercontinent, e0, shift, margins);
        t.seaFloor(e0, gT);
        t.iso = new ContinentalIsostasy(t);
        return t;
    }

    /** Coasts said to be cliffed rose during this time (Myr). */
    static final double COAST_MYR = 20;

    /**
     * Runs uplift and erosion over the planet's history, from the oldest orogeny still standing to now
     * ({@link ContinentalErosion}). The run starts from the old platform (freeboard, stretched margins, aulacogens, old
     * orogens' heat) and wears it down; what rose since (back-arc heat, dynamic topography, swells, rift floors) rises
     * during the run.
     *
     * @param land    land of every coarse cell (rows -ZP..ZP x NC)
     * @param gP      precipitation (mm/yr) of the grid, for the runoff
     * @param gT      sea-level temperature (degC) of the grid
     * @param wLat    0 on rows whose land is left alone (polar ice)
     * @param coastUp uplift (m) of the rocky coasts over the last {@link #COAST_MYR} Myr
     */
    void erode(boolean[] land, float[] gP, float[] gT, double[] wLat, float[] coastUp) {
        ContinentalErosion.Grid g = new ContinentalErosion.Grid();
        g.w = GW;
        g.h = GH;
        g.dy = CELL_KM * 1000;
        g.dx = new double[GH];
        g.area = new double[GH];
        for (int r = 0; r < GH; r++) {
            g.dx[r] = dxRow[r] * 1000;
            g.area[r] = Math.max(1e-3, areaRow[r]) * 1e6;
        }
        ContinentalErosion.Fine f = new ContinentalErosion.Fine();
        f.w = PlanetMap.NC;
        f.h = 2 * ZP + 1;
        f.stride = G;
        f.row0 = GR0 + ZP;
        f.dy = PlanetMap.KM_PER_CELL * 1000;
        f.dx = new double[f.h];
        f.land = land.clone();
        for (int r = 0; r < f.h; r++) {
            f.dx[r] = f.dy * Math.max(0.02, Math.cos(Math.toRadians(com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeOfRow(r - ZP))));
            if (wLat[Math.max(0, Math.min(GH - 1, (r - f.row0 + G / 2) / G))] <= 0) Arrays.fill(f.land, r * f.w, (r + 1) * f.w, false);
        }
        float[] precip = new float[N];
        double[] u = new double[GH], v = new double[GH];
        for (int k = 0; k < N; k++) precip[k] = gP[k] / 1000f;
        for (int r = 0; r < GH; r++) {
            // trades, westerlies, polar easterlies; the easterlies blow towards the equator
            double a = Math.abs(latDeg[r]), w = smooth(25, 35, a) * (1 - smooth(57, 67, a));
            u[r] = 11 * (2 * w - 1);
            v[r] = (latDeg[r] > 0 ? -3.5 : 3.5) * (1 - 2 * w) * (1 - smooth(60, 70, a));
        }
        ContinentalErosion.Params p = new ContinentalErosion.Params();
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
        p.windU = u;
        p.windV = v;
        p.temperature = gT;
        p.k = Double.parseDouble(System.getProperty("td.planet.lemK", "" + p.k));
        p.kQuiet = Double.parseDouble(System.getProperty("td.planet.lemQuiet", "" + p.kQuiet));
        p.weakAt = Double.parseDouble(System.getProperty("td.planet.lemWeak", "" + p.weakAt));
        p.agrade = Double.parseDouble(System.getProperty("td.planet.lemGrade", "" + p.agrade));
        p.fineFrom = Double.parseDouble(System.getProperty("td.planet.lemFine", "" + p.fineFrom));
        p.freeboard = Boolean.getBoolean("td.planet.lemNoLift") ? 0 : ContinentalIsostasy.E_REF;
        p.freeboardTo = Double.parseDouble(System.getProperty("td.planet.lemFreeboardTo", "" + p.freeboardTo));
        p.alphaKm = Double.parseDouble(System.getProperty("td.planet.lemAlpha", "" + p.alphaKm));
        if (!Boolean.getBoolean("td.planet.lemNoHot")) {
            p.hot = new float[N];
            for (int k = 0; k < N; k++) p.hot[k] = Math.min(1f, Math.max(hotArc[k], Math.max(gRoll[k], 0.7f * flatPast[k])));
        }
        if (Boolean.getBoolean("td.planet.lemLakes"))
            p.lakeEvap = (at0, z) -> com.github.xandergos.terraindiffusionmc.hydro.LakeEvaporation.fromSeaLevel(at0, z) / 1000;
        // where the crust is hot enough to flow: 45 km down where an orogeny, a rift or a plume warmed it in the last
        // 250 Myr, below any crust under blocks older than 800 (chosen numbers, from no source)
        p.weakBelow = new float[N];
        for (int k = 0; k < N; k++) p.weakBelow[k] = (float) (45 + 40 * smooth(250, 800, iso.thermoAge[k]));
        p.debug = Boolean.getBoolean("td.planet.lemDebug");
        String watch = System.getProperty("td.planet.lemWatch");
        if (watch != null) p.watch = java.util.Arrays.stream(watch.split(",")).mapToInt(Integer::parseInt).toArray();
        ContinentalErosion.Result r = ContinentalErosion.run(g, f, iso.platformOld, precip, new ContinentalErosion.Thickening() {
            @Override
            public void rate(double t0, double t1, float[] out) {
                PlanetTectonics.this.rate(t0, t1, out);
            }

            @Override
            public void surface(double t0, double t1, float[] out) {
                iso.surface(t0, t1, out);
                float c = (float) (overlap(t0, t1, -COAST_MYR, 0) / COAST_MYR);
                if (c > 0 && coastUp != null) for (int k = 0; k < N; k++) out[k] += c * coastUp[k];
            }
        }, new PlanetStructure(this, seed, shift), p);
        fine = r.surface;
        surface = r.mean;
        erosionRate = r.erosionRate;
        drainage = r.drainage;
        closed = r.closed;
        rain = r.rain;
        relief = new float[N];
        for (int k = 0; k < N; k++) {
            if (e0ref[k] <= 0) surface[k] = 0f;
            else if (surface[k] <= 0f) surface[k] = Math.max(1f, iso.platform[k]);
            relief[k] = e0ref[k] > 0 ? surface[k] - iso.platform[k] : 0f;
        }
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
