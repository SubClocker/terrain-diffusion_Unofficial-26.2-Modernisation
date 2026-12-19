package com.github.xandergos.terraindiffusionmc.tectonic;

import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import java.util.PriorityQueue;
import java.util.SplittableRandom;

/**
 * Kinematic plate tectonics on a sphere, after the style of Cortial et al. 2019 (Procedural Tectonic
 * Planets) and the GeoGenesis engine: plates carry rotation poles and angular velocities, their
 * relative motion classifies every boundary as convergent, divergent or transform, and the motion
 * over geological time builds orogenic belts, trenches, ridges and hotspot chains.
 *
 * <p>The model works on an equirectangular grid (longitude wraps, latitude does not). Each cell is
 * assigned to its nearest plate seed (a spherical Voronoi diagram). A plate's velocity at a point is
 * {@code v = omega R (pole x r)}, so the relative velocity across a boundary gives its type and its
 * convergence rate. Convergent boundaries raise an orogenic belt and a trench on the subducting side
 * (the slower plate, a simplification for want of crust age), divergent boundaries raise a ridge with
 * an axial rift, transform boundaries cut small fault scarps, and fixed mantle plumes leave
 * age-progressive hotspot chains as the plates move over them.
 *
 * <p>Isostasy is Airy crustal thickening with elastic flexure, not a smoothing filter: an orogenic
 * belt thickenings the crust, and the surface rises by {@code thicken - w} where the deflection
 * {@code w} (the root) solves {@code D laplacian^2(w) + rho_m g w = rho_c g thicken} on the grid
 * (anisotropic 13-point biharmonic stencil, successive over-relaxation). Locally that gives the Airy
 * surface height {@code thicken (rho_m - rho_c) / rho_m} and root {@code thicken rho_c / rho_m}; away
 * from the belt the deflection leaves foreland basins. Trenches, ridges, scarps and hotspot chains are
 * direct surface features, their buoyancy being thermal or dynamic rather than Airy.
 *
 * <p>Everything is a pure function of the seed and the parameters.
 */
public final class PlateTectonics {
    /** Bump this whenever the tectonic field computation changes, so explorer caches are invalidated. */
    public static final int CODE_VERSION = 3;

    /** Model parameters; lengths in metres or kilometres as named, rates in degrees per Myr. */
    public static final class Params {
        public int plateCount = 14;
        /** Geological time the plates have moved, Myr. */
        public double timeMyr = 200;
        public double minSpeedDegMyr = 0.2, maxSpeedDegMyr = 1.0;
        /** Target surface height of an orogenic belt (m) at full convergence; the crust thickens by
         * rho_m/(rho_m-rho_c) times that. */
        public double orogenHeight = 4500;
        /** Gaussian half-width of an orogenic belt (km). */
        public double beltWidthKm = 450;
        public double trenchDepth = 4500, trenchWidthKm = 120;
        public double ridgeHeight = 2500, ridgeWidthKm = 700;
        public double scarpHeight = 600, scarpWidthKm = 150;
        public int hotspotCount = 8;
        public double hotspotHeight = 2500, hotspotRadiusKm = 300, hotspotErosionMyr = 80;
        /** Reference convergence rate (km/Myr) that gives a full-height belt. */
        public double referenceRateKmMyr = 60;
        /** Elastic thickness of the lithosphere for flexure (km); 0 switches flexure off. */
        public double elasticThicknessKm = 30;
        /** Flexure solver: maximum conjugate-gradient iterations (it stops on the residual earlier). */
        public int flexureIterations = 400;
        public double youngModulusGPa = 70, poisson = 0.25;
        public double rhoCrust = 2700, rhoMantle = 3300, gravity = 9.81;
        /** Earth radius (km) for velocities and distances. */
        public double earthRadiusKm = 6371;
        /** Grid of the computation; longitude wraps, latitude does not. */
        public int gridW = 720, gridH = 360;
        /** Amplitude of boundary irregularity noise, as a fraction of the feature width (0 = straight). */
        public double boundaryNoiseAmp = 0.6;
        /** Wavelength of boundary irregularity noise (km). */
        public double boundaryNoiseWavelengthKm = 400;
        /** Half-spreading rate at divergent boundaries (km/Myr); crust age = distance / rate. */
        public double halfSpreadRateKmMyr = 20.0;
        /** Maximum crust age (Myr); older crust is capped at this age. */
        public double maxCrustAgeMyr = 200.0;
        /** Whether to use crust age for subduction polarity (older crust subducts). */
        public boolean ageBasedSubduction = true;
        /** Crust age difference (Myr) above which the older plate subducts; below this, fall back to speed. */
        public double subductionAgeThresholdMyr = 20.0;
        /** Thermal subsidence: depth increase at age 1 Myr (m). Depth = rate * sqrt(age). */
        public double thermalSubsidenceRate = 350.0;
        /** Reference ridge crest depth (m) below which subsidence adds. */
        public double ridgeCrestDepth = 2500.0;
        /** Whether to apply thermal subsidence to oceanic crust. Default off: PlateTectonics does not
         * know which cells are oceanic vs continental, so global subsidence drowns continents. */
        public boolean thermalSubsidence = false;
    }

    /** The evolved tectonic field. */
    public static final class Result {
        /** Surface elevation delta (m), row-major H*W, after isostasy and flexure. */
        public final float[] delta;
        /** Orogenic crustal thickening (m), the flexed load. */
        public final float[] load;
        /** Flexural deflection = Airy root (m). */
        public final float[] root;
        /** Boundary type per cell: 0 none, 1 convergent, 2 divergent, 3 transform. */
        public final byte[] boundary;
        /** Plate id per cell. */
        public final int[] plate;
        public final int width, height;

        Result(float[] delta, float[] load, float[] root, byte[] boundary, int[] plate, int w, int h) {
            this.delta = delta;
            this.load = load;
            this.root = root;
            this.boundary = boundary;
            this.plate = plate;
            this.width = w;
            this.height = h;
        }
    }

    /** One plate boundary edge, with the motion that formed it. */
    private static final class Edge {
        int a, b;
        byte type;              // 1 convergent, 2 divergent, 3 transform
        double approach;        // km/Myr, positive: plate a moves toward plate b
        int subPlate;           // plate that subducts at a convergent edge
        double strength;        // along-strike variation 0..1
    }

    private PlateTectonics() {
    }

    public static Result compute(long seed, Params p) {
        final int W = p.gridW, H = p.gridH, n = W * H;
        final double R = p.earthRadiusKm;
        final int P = p.plateCount;
        SplittableRandom rnd = new SplittableRandom(seed);

        // --- plates: a Voronoi seed and a rotation pole with an angular speed each
        double[][] seedPos = new double[P][3];
        double[][] axis = new double[P][3];
        double[] omega = new double[P];
        for (int k = 0; k < P; k++) {
            seedPos[k] = randomUnit(rnd);
            axis[k] = randomUnit(rnd);
            omega[k] = Math.toRadians(p.minSpeedDegMyr + rnd.nextDouble() * (p.maxSpeedDegMyr - p.minSpeedDegMyr));
        }

        // --- plate boundary irregularity: pure Voronoi boundaries are straight great-circle arcs.
        // Perturb each plate's assignment score with per-plate 3D noise so boundaries wiggle like
        // real plate boundaries instead of following straight Voronoi edges.
        FastNoiseLite plateNoise = new FastNoiseLite((int) (seed ^ 0xPL4TEB0UND));
        plateNoise.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        plateNoise.SetFractalType(FastNoiseLite.FractalType.FBm);
        plateNoise.SetFractalOctaves(3);
        plateNoise.SetFrequency(2.5f);   // large-scale wiggles (~1/2.5 of the sphere)

        // --- cell positions on the sphere and spherical Voronoi assignment
        double[][] pos = new double[n][3];
        int[] plate = new int[n];
        for (int r = 0; r < H; r++) {
            double lat = Math.PI / 2 - Math.PI * (r + 0.5) / H, cp = Math.cos(lat);
            for (int c = 0; c < W; c++) {
                double lon = 2 * Math.PI * (c + 0.5) / W;
                int i = r * W + c;
                pos[i] = new double[]{cp * Math.cos(lon), cp * Math.sin(lon), Math.sin(lat)};
                double best = -2;
                int bestK = 0;
                for (int k = 0; k < P; k++) {
                    double d = dot(pos[i], seedPos[k]);
                    // per-plate noise: each plate gets a different noise offset, so the
                    // perturbation breaks the symmetry and makes boundaries irregular
                    float nv = plateNoise.GetNoise((float) (pos[i][0] * 3.0 + k * 17.3),
                                                   (float) (pos[i][1] * 3.0 + k * 31.7),
                                                   (float) (pos[i][2] * 3.0 + k * 53.1));
                    d += nv * 0.08;
                    if (d > best) { best = d; bestK = k; }
                }
                plate[i] = bestK;
            }
        }

        // --- boundary edges (east and south of every cell; the other two are their neighbors')
        java.util.ArrayList<Edge> edges = new java.util.ArrayList<>();
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                int i = r * W + c;
                int e = r * W + (c + 1) % W;
                if (plate[e] != plate[i]) edges.add(makeEdge(i, e, pos, plate, axis, omega, R, p, rnd));
                if (r + 1 < H) {
                    int s = (r + 1) * W + c;
                    if (plate[s] != plate[i]) edges.add(makeEdge(i, s, pos, plate, axis, omega, R, p, rnd));
                }
            }
        }

        // --- distance (km) and nearest edge per cell, by Dijkstra from the boundary cells
        float[] dist = new float[n];
        int[] nearest = new int[n];
        java.util.Arrays.fill(dist, -1f);
        java.util.Arrays.fill(nearest, -1);
        // queue entries are {distance at push time, cell}; stale entries are skipped on poll
        PriorityQueue<double[]> pq = new PriorityQueue<>((x, y) -> Double.compare(x[0], y[0]));
        for (int k = 0; k < edges.size(); k++) {
            Edge e = edges.get(k);
            for (int i : new int[]{e.a, e.b}) {
                if (dist[i] < 0) {
                    dist[i] = 0f;
                    nearest[i] = k;
                    pq.add(new double[]{0, i});
                }
            }
        }
        while (!pq.isEmpty()) {
            double[] top = pq.poll();
            int u = (int) top[1];
            if (top[0] > dist[u] + 1e-4) continue;   // stale entry
            int r = u / W, c = u % W;
            // 8-connected propagation (cardinal + diagonal) so the distance field is isotropic;
            // 4-connected Dijkstra overestimates diagonal distances, creating grid-aligned artifacts
            for (int dr : new int[]{-1, 0, 1}) {
                for (int dc : new int[]{-1, 0, 1}) {
                    if (dr == 0 && dc == 0) continue;
                    int rr = r + dr, cc = Math.floorMod(c + dc, W);
                    if (rr < 0 || rr >= H) continue;
                    int v = rr * W + cc;
                    relax(u, v, pos, R, dist, nearest, pq);
                }
            }
        }

        // --- crust age: distance from the nearest divergent boundary (ridge) divided by the
        // half-spreading rate. Young crust near ridges, old crust in abyssal plains. Used for
        // density-dependent subduction polarity and thermal subsidence of oceanic crust.
        float[] ageDist = new float[n];
        java.util.Arrays.fill(ageDist, -1f);
        PriorityQueue<double[]> agePq = new PriorityQueue<>((x, y) -> Double.compare(x[0], y[0]));
        for (int k = 0; k < edges.size(); k++) {
            Edge e = edges.get(k);
            if (e.type != 2) continue;   // divergent boundaries only
            for (int i : new int[]{e.a, e.b}) {
                if (ageDist[i] < 0) {
                    ageDist[i] = 0f;
                    agePq.add(new double[]{0, i});
                }
            }
        }
        while (!agePq.isEmpty()) {
            double[] top = agePq.poll();
            int u = (int) top[1];
            if (top[0] > ageDist[u] + 1e-4) continue;
            int r = u / W, c = u % W;
            // 8-connected propagation (cardinal + diagonal) for isotropic distances
            for (int dr : new int[]{-1, 0, 1}) {
                for (int dc : new int[]{-1, 0, 1}) {
                    if (dr == 0 && dc == 0) continue;
                    int rr = r + dr, cc = Math.floorMod(c + dc, W);
                    if (rr < 0 || rr >= H) continue;
                    int v = rr * W + cc;
                    double nd = ageDist[u] + sphericalDist(pos[u], pos[v], R);
                    if (ageDist[v] < 0 || nd < ageDist[v]) {
                        ageDist[v] = (float) nd;
                        agePq.add(new double[]{nd, v});
                    }
                }
            }
        }
        float[] crustAge = new float[n];
        for (int i = 0; i < n; i++) {
            double d = ageDist[i] < 0 ? p.maxCrustAgeMyr * p.halfSpreadRateKmMyr : ageDist[i];
            crustAge[i] = (float) Math.min(p.maxCrustAgeMyr, d / p.halfSpreadRateKmMyr);
        }

        // --- subduction polarity: at convergent boundaries, the plate with older (denser, colder)
        // crust subducts. If the age difference is below the threshold, fall back to speed.
        if (p.ageBasedSubduction) {
            for (Edge e : edges) {
                if (e.type != 1) continue;
                double ageA = crustAge[e.a], ageB = crustAge[e.b];
                if (ageA > ageB + p.subductionAgeThresholdMyr) {
                    e.subPlate = plate[e.a];
                } else if (ageB > ageA + p.subductionAgeThresholdMyr) {
                    e.subPlate = plate[e.b];
                } else {
                    // similar ages: fall back to the slower plate (preserves old behaviour)
                    double[] va = velocity(plate[e.a], pos[e.a], axis, omega, R);
                    double[] vb = velocity(plate[e.b], pos[e.b], axis, omega, R);
                    double speedA = Math.hypot(va[0], Math.hypot(va[1], va[2]));
                    double speedB = Math.hypot(vb[0], Math.hypot(vb[1], vb[2]));
                    e.subPlate = speedA <= speedB ? plate[e.a] : plate[e.b];
                }
            }
        } else {
            // fallback: slower plate subducts
            for (Edge e : edges) {
                if (e.type != 1) continue;
                double[] va = velocity(plate[e.a], pos[e.a], axis, omega, R);
                double[] vb = velocity(plate[e.b], pos[e.b], axis, omega, R);
                double speedA = Math.hypot(va[0], Math.hypot(va[1], va[2]));
                double speedB = Math.hypot(vb[0], Math.hypot(vb[1], vb[2]));
                e.subPlate = speedA <= speedB ? plate[e.a] : plate[e.b];
            }
        }

        // --- tectonic loads: orogenic thickening (isostatically adjusted) and direct surface
        // features (trenches, ridges, scarps, hotspot chains, whose buoyancy is thermal or dynamic)
        // Boundary irregularity: real plate boundaries are not straight great-circle arcs; perturb
        // the distance to the nearest edge with 3D noise sampled on the sphere so ridges, rifts,
        // trenches and scarps wiggle along strike instead of following the Voronoi edges exactly.
        FastNoiseLite boundaryNoise = new FastNoiseLite((int) (seed ^ 0x5EED5EED));
        boundaryNoise.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        boundaryNoise.SetFractalType(FastNoiseLite.FractalType.FBm);
        boundaryNoise.SetFractalOctaves(4);
        // frequency: noise features at ~boundaryNoiseWavelengthKm on the sphere of radius R
        float noiseFreq = (float) (R / Math.max(1.0, p.boundaryNoiseWavelengthKm));
        boundaryNoise.SetFrequency(noiseFreq);
        float[] thicken = new float[n], other = new float[n];
        double refRate = p.referenceRateKmMyr;
        double thickScale = p.rhoMantle / (p.rhoMantle - p.rhoCrust);   // surface height -> thickening

        // --- thermal subsidence of oceanic crust: the lithosphere cools and thickens as it ages,
        // deepening the seafloor. Parsons & Sclater (1977): depth = ridge_crest + rate * sqrt(age).
        // Only applied to oceanic crust: cells near convergent boundaries (within the orogenic
        // belt width) are continental and are excluded, with a smooth transition outward.
        if (p.thermalSubsidence) {
            for (int i = 0; i < n; i++) {
                int k = nearest[i];
                double oceanic = 1.0;
                if (k >= 0) {
                    Edge e = edges.get(k);
                    if (e.type == 1) {
                        // near a convergent boundary: continental crust, no thermal subsidence
                        double belt = p.beltWidthKm;
                        if (dist[i] < belt) oceanic = 0.0;
                        else if (dist[i] < 2.0 * belt) oceanic = (dist[i] - belt) / belt;
                    }
                }
                if (oceanic <= 0) continue;
                double age = Math.max(0, crustAge[i]);
                other[i] -= (float) (oceanic * p.thermalSubsidenceRate * Math.sqrt(age));
            }
        }

        for (int i = 0; i < n; i++) {
            int k = nearest[i];
            if (k < 0) continue;
            Edge e = edges.get(k);
            double d = dist[i];
            // perturb the distance with noise near the boundary so features are irregular
            if (d >= 0 && d < 3.0 * p.beltWidthKm && p.boundaryNoiseAmp > 0) {
                double[] pp = pos[i];
                float nv = boundaryNoise.GetNoise((float) pp[0], (float) pp[1], (float) pp[2]);
                double featureWidth = e.type == 2 ? p.ridgeWidthKm : e.type == 1 ? p.beltWidthKm : p.scarpWidthKm;
                d = Math.max(0, d + nv * p.boundaryNoiseAmp * featureWidth);
            }
            double norm = Math.min(1.0, Math.abs(e.approach) / refRate);
            if (e.type == 1) {   // convergent: orogenic belt, trench on the subducting side
                thicken[i] = (float) (p.orogenHeight * thickScale * norm * e.strength
                        * Math.exp(-square(d / p.beltWidthKm)));
                if (plate[i] == e.subPlate) {
                    other[i] -= (float) (p.trenchDepth * norm * Math.exp(-square(d / p.trenchWidthKm)));
                }
            } else if (e.type == 2) {   // divergent: ridge with an axial rift
                other[i] += (float) (p.ridgeHeight * e.strength * Math.exp(-square(d / p.ridgeWidthKm)));
                other[i] -= (float) (0.35 * p.ridgeHeight * e.strength * Math.exp(-square(d / 80.0)));
            } else {   // transform: small fault scarps
                other[i] += (float) (p.scarpHeight * e.strength * Math.exp(-square(d / p.scarpWidthKm)));
            }
        }
        addHotspots(other, pos, plate, axis, omega, rnd, p);

        // along-strike variation is smooth over hundreds of kilometres, not per edge: blur the
        // thickening over half a belt width so the plate is not asked to support grid-scale noise
        thicken = smooth(thicken, W, H, 0.5 * p.beltWidthKm / (R * Math.PI / H));

        // --- isostasy: the deflection w is the root; the surface expression of the thickening is
        // thicken - w, and the direct features are added on top
        double[] w = flexure(thicken, W, H, R, p);
        float[] delta = new float[n], root = new float[n];
        for (int i = 0; i < n; i++) {
            root[i] = (float) w[i];
            delta[i] = (float) (thicken[i] - w[i] + other[i]);
        }

        // --- boundary type per cell, near the boundary only
        byte[] boundary = new byte[n];
        for (int i = 0; i < n; i++) {
            int k = nearest[i];
            if (k >= 0 && dist[i] <= p.beltWidthKm) boundary[i] = edges.get(k).type;
        }
        return new Result(delta, thicken, root, boundary, plate, W, H);
    }

    private static Edge makeEdge(int a, int b, double[][] pos, int[] plate, double[][] axis, double[] omega,
                                 double R, Params p, SplittableRandom rnd) {
        Edge e = new Edge();
        e.a = a;
        e.b = b;
        double[] va = velocity(plate[a], pos[a], axis, omega, R);
        double[] vb = velocity(plate[b], pos[b], axis, omega, R);
        // tangent normal from a to b at the edge midpoint
        double[] m = norm3(pos[a][0] + pos[b][0], pos[a][1] + pos[b][1], pos[a][2] + pos[b][2]);
        double[] t = new double[]{pos[b][0] - pos[a][0], pos[b][1] - pos[a][1], pos[b][2] - pos[a][2]};
        double dt = dot(t, m);
        t = norm3(t[0] - dt * m[0], t[1] - dt * m[1], t[2] - dt * m[2]);
        double approach = (va[0] - vb[0]) * t[0] + (va[1] - vb[1]) * t[1] + (va[2] - vb[2]) * t[2];
        double speedA = Math.hypot(va[0], Math.hypot(va[1], va[2]));
        double speedB = Math.hypot(vb[0], Math.hypot(vb[1], vb[2]));
        double scale = Math.max(1e-9, 0.5 * (speedA + speedB));
        if (approach > 0.35 * scale) {
            e.type = 1;
            e.approach = approach;
            e.subPlate = -1;   // determined later from crust age (density-dependent subduction)
        } else if (approach < -0.35 * scale) {
            e.type = 2;
            e.approach = approach;
            e.subPlate = -1;
        } else {
            e.type = 3;
            e.approach = approach;
            e.subPlate = -1;
        }
        e.strength = 0.35 + 0.65 * rnd.nextDouble();
        return e;
    }

    /** Plate velocity (km/Myr) at a position: omega R (axis x pos). */
    private static double[] velocity(int plate, double[] pos, double[][] axis, double[] omega, double R) {
        double[] a = axis[plate];
        double w = omega[plate] * R;
        return new double[]{w * (a[1] * pos[2] - a[2] * pos[1]),
                w * (a[2] * pos[0] - a[0] * pos[2]),
                w * (a[0] * pos[1] - a[1] * pos[0])};
    }

    /** Age-progressive hotspot chains: a cell is volcanic where its plate passed over a plume. */
    private static void addHotspots(float[] load, double[][] pos, int[] plate, double[][] axis, double[] omega,
                                    SplittableRandom rnd, Params p) {
        if (p.hotspotCount <= 0) return;
        double[][] plume = new double[p.hotspotCount][3];
        for (int k = 0; k < plume.length; k++) plume[k] = randomUnit(rnd);
        final int steps = 8;
        for (int i = 0; i < load.length; i++) {
            int k = plate[i];
            double best = Double.MAX_VALUE, bestT = 0;
            for (int s = 0; s <= steps; s++) {
                double t = p.timeMyr * s / steps;
                double[] back = rotate(pos[i], axis[k], -omega[k] * t);
                for (double[] h : plume) {
                    double d = Math.acos(Math.max(-1, Math.min(1, dot(back, h)))) * p.earthRadiusKm;
                    if (d < best) { best = d; bestT = t; }
                }
            }
            if (best < p.hotspotRadiusKm) {
                double height = p.hotspotHeight * Math.exp(-bestT / p.hotspotErosionMyr) * (1 - best / p.hotspotRadiusKm);
                load[i] += (float) height;
            }
        }
    }

    /** Rodrigues rotation of v around unit axis a by angle theta. */
    private static double[] rotate(double[] v, double[] a, double theta) {
        double cos = Math.cos(theta), sin = Math.sin(theta), d = dot(a, v);
        double[] cross = {a[1] * v[2] - a[2] * v[1], a[2] * v[0] - a[0] * v[2], a[0] * v[1] - a[1] * v[0]};
        return new double[]{v[0] * cos + cross[0] * sin + a[0] * d * (1 - cos),
                v[1] * cos + cross[1] * sin + a[1] * d * (1 - cos),
                v[2] * cos + cross[2] * sin + a[2] * d * (1 - cos)};
    }

    /**
     * Isostatic deflection (the root) w of the crustal thickening: with no elastic thickness, local
     * Airy isostasy {@code w = rho_c/rho_m thicken}; otherwise solve
     * {@code D laplacian^2(w) + rho_m g w = rho_c g thicken} by successive over-relaxation. The surface
     * expression of the thickening is {@code thicken - w}, which leaves foreland basins beside the
     * belts. East-west wraps; the deflection is zero on the northern and southern edge rows.
     * East-west cell size follows cos(latitude), clamped near the poles to keep the stencil sane.
     */
    private static double[] flexure(float[] thicken, int W, int H, double R, Params p) {
        final int n = W * H;
        if (p.elasticThicknessKm <= 0) {   // local Airy isostasy
            double[] w = new double[n];
            for (int i = 0; i < n; i++) w[i] = thicken[i] * p.rhoCrust / p.rhoMantle;
            return w;
        }
        double te = p.elasticThicknessKm * 1000.0;                 // m
        double D = p.youngModulusGPa * 1e9 * te * te * te / (12 * (1 - p.poisson * p.poisson));
        double drhog = p.rhoMantle * p.gravity;                     // N/m^3 per m of deflection
        double[] q = new double[n];
        for (int i = 0; i < n; i++) q[i] = p.rhoCrust * p.gravity * Math.max(0, thicken[i]);
        java.util.Arrays.fill(q, 0, W, 0);                       // edge rows are fixed at zero
        java.util.Arrays.fill(q, (H - 1) * W, n, 0);
        double dy = R * 1000 * Math.PI / H;                        // m, north-south cell size
        double dy2 = dy * dy, dy4 = dy2 * dy2;
        double[] dx4 = new double[H], dx2dy2 = new double[H];
        for (int r = 0; r < H; r++) {
            double lat = Math.PI / 2 - Math.PI * (r + 0.5) / H;
            double dx = R * 1000 * (2 * Math.PI / W) * Math.max(0.25, Math.cos(lat));
            double dx2 = dx * dx;
            dx4[r] = dx2 * dx2;
            dx2dy2[r] = dx2 * dy2;
        }
        // The operator A = D laplacian^2 + rho_m g I is symmetric positive definite, so solve
        // A w = q with Jacobi-preconditioned conjugate gradients (SOR converges far too slowly for
        // the long-wavelength isostatic response). Edge rows stay at zero deflection.
        double[] diag = new double[n];
        java.util.Arrays.fill(diag, 1);                          // edge rows: fixed, divide safely
        for (int r = 1; r < H - 1; r++) {
            double center = 6 / dx4[r] + 8 / dx2dy2[r] + 6 / dy4;
            java.util.Arrays.fill(diag, r * W, r * W + W, D * center + drhog);
        }
        double[] w = new double[n], res = q.clone(), z = new double[n], dir = new double[n], ap = new double[n];
        double rr = 0, qq = 0;
        for (int i = 0; i < n; i++) {
            z[i] = res[i] / diag[i];
            dir[i] = z[i];
            rr += res[i] * z[i];
            qq += q[i] * q[i];
        }
        double tol = 1e-10 * qq;
        for (int it = 0; it < p.flexureIterations && rr > tol; it++) {
            applyA(dir, ap, W, H, D, drhog, dx4, dx2dy2, dy4);
            double pAp = 0;
            for (int i = 0; i < n; i++) pAp += dir[i] * ap[i];
            if (pAp <= 0) break;
            double alpha = rr / pAp;
            for (int i = 0; i < n; i++) {
                w[i] += alpha * dir[i];
                res[i] -= alpha * ap[i];
            }
            double rz = 0;
            for (int i = 0; i < n; i++) {
                z[i] = res[i] / diag[i];
                rz += res[i] * z[i];
            }
            double beta = rz / rr;
            for (int i = 0; i < n; i++) dir[i] = z[i] + beta * dir[i];
            rr = rz;
        }
        // the edge rows are fixed in the solve; there the local Airy response applies instead
        for (int c = 0; c < W; c++) {
            w[c] = thicken[c] * p.rhoCrust / p.rhoMantle;
            w[(H - 1) * W + c] = thicken[(H - 1) * W + c] * p.rhoCrust / p.rhoMantle;
        }
        return w;
    }

    /** A x = D laplacian^2(x) + rho_m g x on the interior rows; edge rows stay zero. */
    private static void applyA(double[] x, double[] out, int W, int H, double D, double drhog,
                               double[] dx4, double[] dx2dy2, double dy4) {
        java.util.Arrays.fill(out, 0, W, 0);
        java.util.Arrays.fill(out, (H - 1) * W, H * W, 0);
        for (int r = 1; r < H - 1; r++) {
            double dx4r = dx4[r], dx2dy2r = dx2dy2[r];
            int row = r * W, rowN = (r - 1) * W, rowS = (r + 1) * W;
            int rowN2 = r >= 2 ? (r - 2) * W : -1, rowS2 = r + 2 < H ? (r + 2) * W : -1;
            for (int c = 0; c < W; c++) {
                int i = row + c;
                int cW1 = Math.floorMod(c - 1, W), cW2 = Math.floorMod(c - 2, W);
                int cE1 = (c + 1) % W, cE2 = (c + 2) % W;
                double wi = x[i];
                double xW2 = x[row + cW2], xW1 = x[row + cW1], xE1 = x[row + cE1], xE2 = x[row + cE2];
                double yN2 = rowN2 >= 0 ? x[rowN2 + c] : 0, yN1 = x[rowN + c];
                double yS1 = x[rowS + c], yS2 = rowS2 >= 0 ? x[rowS2 + c] : 0;
                double dxxxx = (xW2 - 4 * xW1 + 6 * wi - 4 * xE1 + xE2) / dx4r;
                double dyyyy = (yN2 - 4 * yN1 + 6 * wi - 4 * yS1 + yS2) / dy4;
                double dxxyy = (x[rowN + cW1] - 2 * yN1 + x[rowN + cE1]
                        - 2 * xW1 + 4 * wi - 2 * xE1
                        + x[rowS + cW1] - 2 * yS1 + x[rowS + cE1]) / dx2dy2r;
                out[i] = D * (dxxxx + 2 * dxxyy + dyyyy) + drhog * wi;
            }
        }
    }

    /** Separable Gaussian blur (longitude wraps, latitude clamps); sigma in cells. */
    private static float[] smooth(float[] in, int W, int H, double sigma) {
        if (sigma <= 0) return in;
        int radius = Math.max(1, (int) Math.ceil(3 * sigma));
        double[] kernel = new double[2 * radius + 1];
        double sum = 0;
        for (int k = -radius; k <= radius; k++) {
            double v = Math.exp(-0.5 * square(k / sigma));
            kernel[k + radius] = v;
            sum += v;
        }
        float[] tmp = new float[in.length], out = new float[in.length];
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                double v = 0;
                for (int k = -radius; k <= radius; k++) v += kernel[k + radius] * in[r * W + Math.floorMod(c + k, W)];
                tmp[r * W + c] = (float) (v / sum);
            }
        }
        for (int r = 0; r < H; r++) {
            for (int c = 0; c < W; c++) {
                double v = 0;
                for (int k = -radius; k <= radius; k++) {
                    int rr = Math.max(0, Math.min(H - 1, r + k));
                    v += kernel[k + radius] * tmp[rr * W + c];
                }
                out[r * W + c] = (float) (v / sum);
            }
        }
        return out;
    }

    private static void relax(int u, int v, double[][] pos, double R, float[] dist, int[] nearest,
                              PriorityQueue<double[]> pq) {
        double step = Math.acos(Math.max(-1, Math.min(1, dot(pos[u], pos[v])))) * R;
        double nd = dist[u] + step;
        if (dist[v] < 0 || nd < dist[v]) {
            dist[v] = (float) nd;
            nearest[v] = nearest[u];
            pq.add(new double[]{nd, v});
        }
    }

    private static double[] randomUnit(SplittableRandom rnd) {
        double z = rnd.nextDouble() * 2 - 1, a = rnd.nextDouble() * 2 * Math.PI, s = Math.sqrt(1 - z * z);
        return new double[]{s * Math.cos(a), s * Math.sin(a), z};
    }

    private static double[] norm3(double x, double y, double z) {
        double l = Math.sqrt(x * x + y * y + z * z);
        return l == 0 ? new double[]{1, 0, 0} : new double[]{x / l, y / l, z / l};
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    /** Great-circle distance (km) between two unit vectors on a sphere of radius R. */
    private static double sphericalDist(double[] a, double[] b, double R) {
        double d = Math.max(-1.0, Math.min(1.0, dot(a, b)));
        return R * Math.acos(d);
    }

    private static double square(double x) {
        return x * x;
    }
}
