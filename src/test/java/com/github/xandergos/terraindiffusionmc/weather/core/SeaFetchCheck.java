package com.github.xandergos.terraindiffusionmc.weather.core;

/** Self-checking test (run its main): the wind sea {@link MicroClimate} gives for made-up coasts, far from the origin. */
public class SeaFetchCheck {
    static int bad;

    interface Sea {
        boolean at(double x, double z);
    }

    static final int TILE = 32, HALO = 21;
    static final double CELL = 240, X = 16_073_613, Z = 6_464_943;

    static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    static MicroSample sample(Sea sea, double wu, double wv, double xM, double zM) {
        int n = TILE + 2 * HALO;
        double x0 = Math.floor(xM / (TILE * CELL)) * TILE * CELL, z0 = Math.floor(zM / (TILE * CELL)) * TILE * CELL;
        TerrainIndices.Input in = new TerrainIndices.Input();
        Grid2 g = in.grid = new Grid2(n, n, x0 - HALO * CELL, z0 - HALO * CELL, CELL);
        in.groundM = g.newField();
        in.waterKind = new byte[g.size()];
        for (int k = 0; k < g.size(); k++) {
            boolean s = sea.at(g.x0M + (k % n + 0.5) * CELL, g.z0M + (k / n + 0.5) * CELL);
            in.waterKind[k] = (byte) (s ? WaterKind.SEA : WaterKind.LAND).ordinal();
            in.groundM[k] = s ? 0 : 20;
        }
        in.beyond = (x, z, ux, uz) -> {
            for (double q = 7680; q < TerrainIndices.OPEN_SEA_M; q += 7680) if (!sea.at(x + ux * q, z + uz * q)) return q - 3840;
            return TerrainIndices.OPEN_SEA_M;
        };
        TerrainIndices.Tile t = new TerrainIndices.Tile(new Grid2(TILE, TILE, x0, z0, CELL));
        TerrainIndices.build(in, t);
        MicroClimate.State st = new MicroClimate.State(t.grid);
        st.started = true;
        RegionalSample r = new RegionalSample();
        r.source = 3;
        r.u10 = r.uBl = r.u850 = (float) wu;
        r.v10 = r.vBl = r.v850 = (float) wv;
        r.t2C = r.t2DailyMeanC = 12;
        r.q2 = 0.006f;
        r.blDepthM = 800;
        r.gammaThetaKPerKm = 4;
        r.sstC = 10;
        MicroSample m = new MicroSample();
        MicroClimate.sample(t, st, r, 6000, xM, zM, m);
        return m;
    }

    static void sea(String name, MicroSample m, double hsLow, double hsHigh, double way, double off) {
        double d = Math.abs(Math.IEEEremainder(m.waveDirDeg - way, 360));
        check(String.format("%s: %.2f m, %.1f s, towards %.0f degrees", name, m.waveHs, m.wavePeriodS, m.waveDirDeg),
                m.waveHs >= hsLow && m.waveHs <= hsHigh && d <= off);
    }

    public static void main(String[] args) {
        // directions: 0 east, 90 south, 180 west
        Sea open = (x, z) -> true, coast = (x, z) -> x > X - 700,
                head = (x, z) -> x > X - 700 && !(z < Z - 2500 && z > Z - 9000 && x < X + 1500),
                lake = (x, z) -> Math.hypot(x - X, z - Z) < 1500, strait = (x, z) -> x > X - 700 && x < X + 40_000;
        sea("open sea, 12 m/s from the north", sample(open, 0, 12, X, Z), 3.2, 3.6, 90, 1);
        for (int a = 0; a < 360; a += 15) {
            double t = Math.toRadians(a);
            MicroSample m = sample(open, 12 * Math.cos(t), 12 * Math.sin(t), X, Z);
            if (m.waveHs < 3.3 || m.waveHs > 3.4 || Math.abs(Math.IEEEremainder(m.waveDirDeg - a, 360)) > 1.5) check("open sea, wind towards " + a + ": " + m.waveHs + " m towards " + m.waveDirDeg, false);
        }
        sea("coast in the west, wind along it", sample(coast, 0, 12, X, Z), 2.2, 3.0, 112, 15);
        sea("the same behind a headland", sample(head, 0, 12, X, Z), 1.0, 1.9, 140, 15);
        sea("coast in the west, wind onto it", sample(coast, -12, 0, X, Z), 3.2, 3.6, 180, 1);
        sea("coast in the west, wind off it, 700 m out", sample(coast, 12, 0, X, Z), 0.1, 0.3, 0, 5);
        sea("strait of 40 km, wind onto the coast", sample(strait, -12, 0, X, Z), 1.0, 2.2, 180, 5);
        sea("water of 3 km", sample(lake, 0, 12, X, Z), 0.15, 0.35, 90, 10);
        sea("open sea, 4 m/s", sample(open, 0, 4, X, Z), 0.35, 0.45, 90, 1);
        check("no wind, no waves", sample(open, 0, 0.2, X, Z).waveHs == 0);
        // the codes hold every distance to 2 percent
        double worst = 0;
        for (double f = 300; f <= TerrainIndices.OPEN_SEA_M; f *= 1.01) worst = Math.max(worst, Math.abs(MicroClimate.fetchM(TerrainIndices.fetchCode(f)) / f - 1));
        check(String.format("distances are kept to %.1f percent", 100 * worst), worst < 0.025);
        System.out.println(bad == 0 ? "ALL PASS" : bad + " FAILED");
        if (bad > 0) System.exit(1);
    }
}
