package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import java.util.Arrays;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The country round the villages as people walk it, on a lattice of 8-block cells: heights and rivers at the terrain
 * model's own resolution of 30 m, without making a single finished terrain tile. It is read sheet by sheet, only where a
 * walk really leads, and is the same whoever asks.
 */
final class Country {
    /** Width of a cell and of a sheet in blocks. */
    static final int C = 8, SHEET = 512, K = SHEET / C;
    static final byte DRY = 0, RIVER = 1, OPEN = 2;

    /** One sheet of cells: mean height in blocks, steepness (rise per block), water. */
    static final class Sheet {
        final float[] g = new float[K * K], steep = new float[K * K];
        final byte[] water = new byte[K * K];
    }

    /** Where sheets come from; replaceable, so that tools can use made-up ground. */
    interface Source {
        Sheet sheet(int x0, int z0);
    }

    static final Source WORLD = Country::fromWorld;
    static volatile Source source = WORLD;
    private static final ConcurrentHashMap<Long, Sheet> SHEETS = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final int MAX_SHEETS = 256;
    /** Sheets made since the start (for tools). */
    static final AtomicInteger MADE = new AtomicInteger();

    private Country() {
    }

    static void clear() {
        SHEETS.clear();
    }

    private static Sheet sheet(int sx, int sz) {
        long k = ((long) sx << 32) ^ (sz & 0xffffffffL);
        Sheet s = SHEETS.get(k);
        if (s != null) return s;
        Home h = Home.now();
        try {
            s = source.sheet(sx * SHEET, sz * SHEET);
        } catch (RuntimeException e) {   // (as when the world is being closed)
            SettlementIndex.miss();
            throw e;
        }
        MADE.incrementAndGet();
        if (SHEETS.size() >= MAX_SHEETS) SHEETS.clear();
        return h.put(SHEETS, k, s);
    }

    private static Sheet fromWorld(int x0, int z0) {
        Sheet s = new Sheet();
        int scale = SettlementIndex.scale();
        if (WorldPlanet.active()) x0 = WorldPlanet.wrapBlockX(x0);
        int j0 = Math.floorDiv(x0, scale) - 1, i0 = Math.floorDiv(z0, scale) - 1, n = Math.floorDiv(SHEET - 1, scale) + 4;
        LocalTerrainProvider.NativeWater w;
        try {
            w = LocalTerrainProvider.getPipelineWater(i0, j0, i0 + n, j0 + n);
        } catch (Exception e) {
            throw new IllegalStateException("no heights at " + x0 + ", " + z0, e);
        }
        double perM = scale / (double) WorldPipelineModelConfig.nativeResolution();   // blocks of height for a metre of land
        for (int cz = 0; cz < K; cz++)
            for (int cx = 0; cx < K; cx++) {
                // the mean over the pixels of the cell, at least the one in its middle
                double sum = 0, gx = 0, gz = 0;
                int c = 0, wet = 0, open = 0, river = 0;
                int p0 = Math.floorDiv(x0 + cx * C, scale) - j0, p1 = Math.floorDiv(x0 + cx * C + C - 1, scale) - j0, q0 = Math.floorDiv(z0 + cz * C, scale) - i0, q1 = Math.floorDiv(z0 + cz * C + C - 1, scale) - i0;
                for (int q = q0; q <= q1; q++)
                    for (int p = p0; p <= p1; p++) {
                        int i = q * n + p;
                        float e = w.elev()[i];
                        sum += e;
                        gx += (w.elev()[i + 1] - w.elev()[i - 1]) / 2;
                        gz += (w.elev()[i + n] - w.elev()[i - n]) / 2;
                        byte k = w.kind() == null ? 0 : w.kind()[i];
                        if (k == LocalTerrainProvider.NativeWater.RIVER) river++;
                        else if (k != 0 || e < 0) open++;
                        c++;
                    }
                int o = cz * K + cx;
                s.g[o] = (float) (HeightConverter.seaLevel() + sum / c * perM);
                s.steep[o] = (float) (Math.hypot(gx / c, gz / c) * perM / scale);
                s.water[o] = 2 * open > c ? OPEN : 2 * (open + river) >= c ? RIVER : DRY;
            }
        return s;
    }

    // ------------------------------------------------------------------------------------------------- a walk

    /**
     * How far everything is on foot from where one starts, in blocks of level open ground, worked out over a square of
     * cells round a middle. A climb costs eight times its height (Naismith's rule), a river costs a detour to a ford.
     */
    static final class Walk {
        final int cx0, cz0, n;
        final float[] cost;
        /** Cells made cheaper by a road or bridge: what a block costs there; 0 for none. */
        float[] road;
        /** Which start a cell belongs to, with several. */
        byte[] from;
        private final PriorityQueue<long[]> open = new PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));
        private final Sheet[] sheets;
        private final int sx0, sz0, sn;
        /** By column and by row: the sheet (rows as steps of {@link #sn}) and the place in it. */
        private final int[] sheetX, sheetZ, inX, inZ;

        Walk(double x, double z, double reach) {
            int r = (int) Math.ceil(reach / C) + 1;
            cx0 = Math.floorDiv((int) Math.floor(x), C) - r;
            cz0 = Math.floorDiv((int) Math.floor(z), C) - r;
            n = 2 * r + 1;
            cost = new float[n * n];
            road = new float[n * n];
            from = new byte[n * n];
            Arrays.fill(cost, Float.POSITIVE_INFINITY);
            sx0 = Math.floorDiv(cx0, K);
            sz0 = Math.floorDiv(cz0, K);
            sn = (n - 1) / K + 2;   // (whatever sheet the first cell lies in, and however far from there it is to the middle of the world)
            sheets = new Sheet[sn * sn];
            sheetX = new int[n];
            sheetZ = new int[n];
            inX = new int[n];
            inZ = new int[n];
            for (int k = 0; k < n; k++) {
                sheetX[k] = Math.floorDiv(cx0 + k, K) - sx0;
                sheetZ[k] = (Math.floorDiv(cz0 + k, K) - sz0) * sn;
                inX[k] = Math.floorMod(cx0 + k, K);
                inZ[k] = Math.floorMod(cz0 + k, K) * K;
            }
        }

        int cell(double x, double z) {
            int cx = Math.floorDiv((int) Math.floor(x), C) - cx0, cz = Math.floorDiv((int) Math.floor(z), C) - cz0;
            return cx < 0 || cz < 0 || cx >= n || cz >= n ? -1 : cz * n + cx;
        }

        double midX(int i) {
            return (cx0 + i % n) * C + C / 2.0;
        }

        double midZ(int i) {
            return (cz0 + i / n) * C + C / 2.0;
        }

        /** Middle of the cell's sheet entry: {sheet, index}. */
        private Sheet at(int i) {
            return at(i % n, i / n);
        }

        private Sheet at(int x, int z) {
            int k = sheetZ[z] + sheetX[x];
            Sheet s = sheets[k];
            return s != null ? s : (sheets[k] = sheet(sheetX[x] + sx0, sheetZ[z] / sn + sz0));
        }

        private int in(int i) {
            return inZ[i / n] + inX[i % n];
        }

        float ground(int i) {
            return at(i).g[in(i)];
        }

        float steep(int i) {
            return at(i).steep[in(i)];
        }

        byte water(int i) {
            return water(i % n, i / n);
        }

        /** The same by the cell's column and row, for loops over neighbours: that saves the divisions. */
        byte water(int x, int z) {
            return at(x, z).water[inZ[z] + inX[x]];
        }

        float ground(int x, int z) {
            return at(x, z).g[inZ[z] + inX[x]];
        }

        /** Makes a line of road cheap to walk along. */
        void road(double x, double z, float per) {
            int i = cell(x, z);
            if (i >= 0) road[i] = per;
        }

        void start(double x, double z, double at, int who) {
            int i = cell(x, z);
            if (i < 0 || at >= cost[i]) return;
            cost[i] = (float) at;
            from[i] = (byte) who;
            open.add(new long[]{key(at), i});
        }

        private static long key(double c) {
            return Math.round(c * 256);
        }

        /**
         * Goes out from all starts until every way costs more than {@code most}. {@code focusX}, {@code focusZ}: only
         * ways that could still matter within {@code most} of that point are followed; NaN for all.
         */
        void run(double most, double focusX, double focusZ) {
            while (!open.isEmpty()) {
                long[] q = open.poll();
                int i = (int) q[1], x = i % n, z = i / n;
                float c = cost[i];
                if (q[0] > key(c)) continue;
                if (c > most || !Double.isNaN(focusX) && c + Math.hypot(midX(i) - focusX, midZ(i) - focusZ) > 2 * most + 2 * C) continue;
                float g = ground(i);
                for (int dz = -1; dz <= 1; dz++)
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx, nz = z + dz, j = nz * n + nx;
                        if (dx == 0 && dz == 0 || nx < 0 || nz < 0 || nx >= n || nz >= n || cost[j] <= c) continue;
                        double d = C * (dx != 0 && dz != 0 ? 1.41421 : 1), way = road[i] > 0 && road[j] > 0 ? road[j] : 1;
                        double s = d * way;
                        if (way == 1 || road[j] == 0) {
                            byte w = water(nx, nz);
                            if (w == OPEN) continue;
                            if (w == RIVER && water(i) != RIVER) s += 70;
                        }
                        double climb = Math.abs(ground(nx, nz) - g);
                        s += climb * (climb > 0.7 * d ? 14 : 8) * (way < 1 ? 0.6 : 1);
                        float to = (float) (c + s);
                        if (to >= cost[j] - 1e-3f && !(to < cost[j] + 1e-3f && from[i] < from[j])) continue;
                        cost[j] = to;
                        from[j] = from[i];
                        open.add(new long[]{key(to), j});
                    }
            }
            open.clear();
        }

        /** Lets go of everything but the costs. */
        void settle() {
            road = null;
            from = null;
            open.clear();
            Arrays.fill(sheets, null);
        }

        /** The cost at any point, between the middles of the cells. */
        double at(double x, double z) {
            double u = x / C - 0.5 - cx0, v = z / C - 0.5 - cz0;
            int a = (int) Math.floor(u), b = (int) Math.floor(v);
            if (a < 0 || b < 0 || a >= n - 1 || b >= n - 1) return Double.POSITIVE_INFINITY;
            u -= a;
            v -= b;
            double c00 = cost[b * n + a], c10 = cost[b * n + a + 1], c01 = cost[b * n + n + a], c11 = cost[b * n + n + a + 1];
            double sum = 0, w = 0, k;
            if (c00 < 1e9) {
                sum += c00 * (k = (1 - u) * (1 - v));
                w += k;
            }
            if (c10 < 1e9) {
                sum += c10 * (k = u * (1 - v));
                w += k;
            }
            if (c01 < 1e9) {
                sum += c01 * (k = (1 - u) * v);
                w += k;
            }
            if (c11 < 1e9) {
                sum += c11 * (k = u * v);
                w += k;
            }
            return w < 0.3 ? Double.POSITIVE_INFINITY : sum / w;
        }
    }
}
