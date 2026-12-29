package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldTectonics;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.PlanetSource;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.Rock;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockEarthCheck;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockFault;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockField;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockFieldCheck;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockHistory;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockKind;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Whether the rock of planet worlds tells the story of their plates: folds and thrusts where they met, faults and lava where
 * they part, quiet old cores between, basalt under the sea. The rock is asked only through what everybody can ask; the plates'
 * own edges, their kind and age are the measure. The limits were written down before the code was. Then the same table as
 * {@link RockEarthCheck} for these planets.
 *
 * <pre>java -Dtd.planet.keepPlates=true -Dgame=folder ... PlanetRockCheck [seed ...]    (default 16 to 20)</pre>
 * The folder needs the models' {@code pipeline_data.json}, which the mod loads itself; so this is not part of the build.
 */
public final class PlanetRockCheck {
    private static final int G = PlanetMap.G, GW = PlanetMap.GW, GH = PlanetMap.GH;
    private static final double M = PlateHistory.M_PER_CELL, CELL = G * M;
    private static int bad;
    private static boolean ready;

    /** The map of a planet; with {@code -Dplanets=folder} it is kept there for the next time. {@code -Dgame=folder} has the models' table of climates. */
    static KeptPlanet.Planet planet(long seed) throws Exception {
        if (!ready) {
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
            RockFieldCheck.gameDir(Path.of(System.getProperty("game")));
            ready = true;
        }
        String dir = System.getProperty("planets");
        if (dir == null) return KeptPlanet.of(seed, ContinentSize.EARTH, WorldTectonics.PLATES, true);
        Path own = Path.of(dir, Long.toString(seed));
        Files.createDirectories(own);
        KeptPlanet.open(own, seed);
        KeptPlanet.Planet p = KeptPlanet.of(seed, ContinentSize.EARTH, WorldTectonics.PLATES, true);
        for (int i = 0; i < 600 && !Files.exists(own.resolve("planet/plates.bin")); i++) Thread.sleep(100);
        return p;
    }

    /** The rock of a planet, for other tests and probes; see {@link #planet}. */
    public static RockHistory rock(long seed) throws Exception {
        KeptPlanet.Planet p = planet(seed);
        return new RockHistory(new PlanetSource(seed, p.plates(), p.map()));
    }

    /** All of one planet. (A method of its own, so that nothing holds one planet while the next is made.) */
    private static double[] one(long seed) throws Exception {
        long t0 = System.nanoTime();
        KeptPlanet.Planet p = planet(seed);
        PlanetMap map = p.map();
        System.out.printf(Locale.ROOT, "planet %d: made in %.1f s, %d MB in use%n", seed, (System.nanoTime() - t0) / 1e9, Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory() >> 20);
        RockHistory h = new RockHistory(new PlanetSource(seed, p.plates(), map));
        plates(map.orogeny.tect, map::trueElevation, h);
        map.orogeny.tect = null;
        return earth(seed, map::trueElevation, h);
    }

    public static void main(String[] a) throws Exception {
        String[] seeds = a.length > 0 ? a : new String[]{"16", "17", "18", "19", "20"};
        List<double[]> earth = new ArrayList<>();
        for (String s : seeds) earth.add(one(Long.parseLong(s)));
        bad += judge();
        bad += RockEarthCheck.judge(earth.toArray(new double[0][]));
        System.out.println(bad == 0 ? "PlanetRockCheck: all right" : "PlanetRockCheck: " + bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    @FunctionalInterface
    interface Own {
        /** Height (m) at a column and row of the planet's map. */
        float at(double col, double row);
    }

    static double[] earth(long seed, Own own, RockHistory h) throws Exception {
        // (places by true area, outside the polar regions, where the ice lies)
        return RockEarthCheck.one("planet " + seed, seed, h, d -> {
            while (true) {
                double x = d.nextDouble() * WorldPlanet.PERIOD_CELLS, lat = 132 * d.nextDouble() - 66;
                if (d.nextDouble() > Math.cos(Math.toRadians(lat))) continue;
                double z = WorldPlanet.rowOfLatitude(lat);
                if (own.at(x, z) > 0) return new double[]{x * M, z * M};
            }
        });
    }

    /** Per check: sum over the planets, their number, least and greatest, the limits. */
    private static final java.util.Map<String, double[]> ALL = new java.util.LinkedHashMap<>();

    private static void is(String what, double v, double low, double high) {
        if (Double.isNaN(v)) {
            // (a planet without any rift on land, for one: the mean is that of the others)
            System.out.println("none   " + what);
            return;
        }
        System.out.printf(Locale.ROOT, "%s %-86s %8.3f   (%.3g .. %.3g)%n", v >= low && v <= high ? "in   " : "out  ", what, v, low, high);
        double[] a = ALL.computeIfAbsent(what, k -> new double[]{0, 0, v, v, low, high});
        a[0] += v;
        a[1]++;
        a[2] = Math.min(a[2], v);
        a[3] = Math.max(a[3], v);
    }

    /** The limits hold for the mean of the planets. */
    static int judge() {
        System.out.println("rock and plates, mean of the planets:");
        int off = 0;
        for (java.util.Map.Entry<String, double[]> e : ALL.entrySet()) {
            double[] a = e.getValue();
            double v = a[0] / a[1];
            boolean good = v >= a[4] && v <= a[5];
            if (!good) off++;
            System.out.printf(Locale.ROOT, "%s %-86s %8.3f   (%.3g .. %.3g)   single planets %.3g to %.3g%n", good ? "ok   " : "FAIL ", e.getKey(), v, a[4], a[5], a[2], a[3]);
        }
        return off;
    }

    private static double part(List<Double> v, double p) {
        if (v.isEmpty()) return Double.NaN;
        v.sort(null);
        return v.get((int) Math.min(v.size() - 1, p * v.size()));
    }

    @FunctionalInterface
    private interface Cells {
        boolean at(int k);
    }

    /** Some of the cells that pass, each once, strewn by a seed. */
    private static int[] some(Cells test, int most) {
        int[] all = java.util.stream.IntStream.range(GW, GW * (GH - 1)).filter(test::at).toArray();
        Random r = new Random(5);
        for (int i = 0; i < Math.min(most, all.length); i++) {
            int j = i + r.nextInt(all.length - i), t = all[i];
            all[i] = all[j];
            all[j] = t;
        }
        return java.util.Arrays.copyOf(all, Math.min(most, all.length));
    }

    private static double x(int k) {
        return k % GW * CELL;
    }

    private static double z(int k) {
        return (PlanetMap.GR0 + k / GW * G) * M;
    }

    /** Faults whose middle comes to the ground in a cell's square, by kind: {thrusts, normal faults}. */
    private static List<List<RockFault>> faults(RockHistory h, int k) {
        double x = x(k), z = z(k), half = CELL / 2, y = RockEarthCheck.ground(h, x, z);
        List<List<RockFault>> out = List.of(new ArrayList<>(), new ArrayList<>());
        for (RockFault f : h.faults(x - half, z - half, x + half, z + half)) {
            double[] line = f.trace(y);
            if (line.length < 4) continue;
            double mx = line[line.length / 4 * 2], mz = line[line.length / 4 * 2 + 1];
            if (Math.abs(mx - x) <= half && Math.abs(mz - z) <= half) out.get(f.kind() == RockFault.Kind.THRUST ? 0 : 1).add(f);
        }
        return out;
    }

    /** Angle (degrees, 0 to 90) between a fault's line and a plate edge, on the flat map. */
    private static double off(PlanetTectonics t, int e, double[] n) {
        int k = t.eA[e], g = k / GW, c = k % GW;
        double nx = t.eN[3 * e], ny = t.eN[3 * e + 1], nz = t.eN[3 * e + 2];
        double east = -nx * t.sinLon[c] + ny * t.cosLon[c], north = -nx * t.sinLat[g] * t.cosLon[c] - ny * t.sinLat[g] * t.sinLon[c] + nz * t.cosLat[g];
        // the edge runs at right angles to that; to the east the flat map is stretched
        double ax = -north / Math.max(0.05, t.cosLat[g]), az = -east, bx = -n[2], bz = n[0];
        double cos = Math.abs(ax * bx + az * bz) / (Math.hypot(ax, az) * Math.hypot(bx, bz));
        return Math.toDegrees(Math.acos(Math.min(1, cos)));
    }

    static void plates(PlanetTectonics t, Own own, RockHistory h) {
        double[][] at = new double[t.nEdge][];
        for (int i = 0; i < t.nEdge; i++) at[i] = unit(t, t.eA[i]);
        Cells land = k -> t.block[k] != 0 && own.at(k % GW * G, PlanetMap.GR0 + k / GW * G) > 0;
        int[] met = some(k -> t.colFlux[k] > 0 && Math.abs(t.colS[k]) <= 200 && PlanetTectonics.colProfile(t.colS[k], t.colFlux[k] * t.colT[k], t.colDt[k], t.colCap[k]) > 5000 && land.at(k), 300);
        int[] quiet = some(k -> {
            if (t.block[k] == 0 || t.paleoSrc[k] >= 0 && t.ageOld[k] > 0 && t.paleoD[k] < 400 || !land.at(k)) return false;
            double[] p = unit(t, k);
            for (double[] q : at) if (p[0] * q[0] + p[1] * q[1] + p[2] * q[2] > Math.cos(1000 / PlanetTectonics.R_KM)) return false;
            return true;
        }, 300);
        int[] apart = some(k -> t.sRift[k] >= 0 && t.dRift[k] <= 100 && land.at(k), 300);
        double[] n = new double[3];
        int thrusts = 0, back = 0, young = 0, all = 0, quietThrusts = 0, quietFaults = 0, normal = 0;
        List<Double> strike = new ArrayList<>(), torn = new ArrayList<>();
        for (int k : met) {
            int e = t.dColU[k] <= t.dColL[k] ? t.sColU[k] : t.sColL[k];
            for (RockFault f : faults(h, k).get(0)) {
                thrusts++;
                double d = Math.abs(t.colS[k]);
                f.normal(x(k), 0, z(k), n);
                strike.add(off(t, e, n));
                if (d >= 60) {
                    double dx = x(t.eA[e]) - x(k), dz = z(t.eA[e]) - z(k), round = GW * CELL;
                    dx -= round * Math.rint(dx / round);
                    all++;
                    if (n[0] * dx + n[2] * dz < 0) back++;
                }
                if (f.age() <= 1.5 * t.eColT[e] + 10) young++;
            }
        }
        for (int k : apart)
            for (RockFault f : faults(h, k).get(1)) {
                normal++;
                f.normal(x(k), 0, z(k), n);
                torn.add(off(t, t.sRift[k], n));
            }
        for (int k : quiet) {
            quietThrusts += faults(h, k).get(0).size();
            quietFaults += faults(h, k).get(1).size();
        }
        System.out.printf(Locale.ROOT, "      %d cells where continents met, %d quiet ones inland, %d at rifts; thrusts a cell %.2f and %.3f, normal faults %.2f and %.2f%n", met.length, quiet.length, apart.length,
                thrusts / (double) met.length, quietThrusts / (double) quiet.length, normal / (double) apart.length, quietFaults / (double) quiet.length);
        is("where continents met: thrusts, against quiet inland (times)", thrusts / (double) met.length / Math.max(0.01, quietThrusts / (double) quiet.length), 10, 1e9);
        is("  part of them that fall towards the suture, 60 to 200 km from it", 1 - back / (double) all, 0.8, 1);
        is("  their line against the suture's, middle angle (degrees)", part(strike, 0.5), 0, 25);
        is("  part of them not much older than the plates say", young / (double) thrusts, 0.9, 1);
        is("at rifts: normal faults, against quiet inland (times)", normal / (double) apart.length / Math.max(0.01, quietFaults / (double) quiet.length), 4, 1e9);
        is("  their line against the rift's, middle angle (degrees)", part(torn, 0.5), 0, 25);

        // ---- rock at the ground
        int[] hot = some(k -> (t.gArc[k] > 0.5 || t.sRift[k] >= 0 && t.dRift[k] < 60 || t.gTrap[k] > 0.5) && land.at(k), 400), floods = some(k -> t.gTrap[k] > 0.8 && land.at(k), 200),
                rest = some(k -> t.gArc[k] < 0.05 && !(t.sRift[k] >= 0 && t.dRift[k] < 200) && t.gTrap[k] < 0.05 && t.gVolc[k] < 0.05 && land.at(k), 400), sea = some(k -> t.block[k] == 0 && t.age[k] > 0, 300);
        is("lava at the ground at arcs, rifts and floods, against the rest (times)", lava(h, hot) / Math.max(0.002, lava(h, rest)), 3, 1e9);
        if (floods.length > 0) is("  in floods of basalt, part of the ground", lava(h, floods), 0.5, 1);
        List<Double> dips = new ArrayList<>();
        int old = 0, places = 0, floor = 0;
        Rock r = new Rock();
        Random d = new Random(9);
        for (int k : quiet) {
            for (int i = 0; i < 10; i++) {
                double x = x(k) + CELL * (d.nextDouble() - 0.5), z = z(k) + CELL * (d.nextDouble() - 0.5);
                h.at(x, RockEarthCheck.ground(h, x, z) - 1, z, RockField.KIND | RockField.PLANE, r);
                places++;
                if (r.age > 540) old++;
                else if (r.layered) dips.add(r.dip());
            }
        }
        is("quiet inland: beds, nine in ten under (degrees)", part(dips, 0.9), 0, 10);
        is("  rock older than 540 million years at the ground, part", old / (double) places, 0.1, 0.45);
        for (int k : sea) {
            h.at(x(k), own.at(k % GW * G, PlanetMap.GR0 + k / GW * G) - 1500, z(k), RockField.KIND, r);
            if (r.kind == RockKind.BASALT || r.kind == RockKind.DOLERITE || r.kind == RockKind.GABBRO) floor++;
        }
        is("deep sea, 1.5 km below the floor: basalt, dolerite, gabbro, part", floor / (double) sea.length, 0.95, 1);
    }

    private static double lava(RockHistory h, int[] cells) {
        Rock r = new Rock();
        Random d = new Random(8);
        int n = 0;
        for (int k : cells) {
            for (int i = 0; i < 6; i++) {
                double x = x(k) + CELL * (d.nextDouble() - 0.5), z = z(k) + CELL * (d.nextDouble() - 0.5);
                h.at(x, RockEarthCheck.ground(h, x, z) - 1, z, RockField.KIND, r);
                if (r.kind.group == RockKind.Group.VOLCANIC) n++;
            }
        }
        return n / (6.0 * Math.max(1, cells.length));
    }

    private static double[] unit(PlanetTectonics t, int k) {
        int g = k / GW, c = k % GW;
        return new double[]{t.cosLat[g] * t.cosLon[c], t.cosLat[g] * t.sinLon[c], t.sinLat[g]};
    }
}
