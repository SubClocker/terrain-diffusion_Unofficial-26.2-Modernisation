package com.github.xandergos.terraindiffusionmc.village;

/**
 * A made-up country of small streams for checks: gentle ground with one winding stream, one to six blocks wide, and a brook
 * that joins it. Their banks lie flush with the water and their beds one or two blocks below it, as the streams of recorded
 * worlds do; every sixty blocks or so the water drops by a block, with {@code -Ddrop=12} every twelve.
 */
final class BrookLand {
    private static final double DROP = Double.parseDouble(System.getProperty("drop", "63"));
    final double ox, oz, turn, wide;
    final long seed;
    final int level, cut;

    /**
     * @param turn  direction of the stream in radians
     * @param wide  1 for streams of one to six blocks, less for thinner ones
     * @param level first block of air above the water in the middle
     * @param cut   how many blocks the banks stand above the water
     */
    BrookLand(double ox, double oz, long seed, double turn, double wide, int level, int cut) {
        this.ox = ox;
        this.oz = oz;
        this.seed = seed;
        this.turn = turn;
        this.wide = wide;
        this.level = level;
        this.cut = cut;
    }

    private double noise(double x, double z, double cell, long s) {
        x /= cell;
        z /= cell;
        long i = (long) Math.floor(x), j = (long) Math.floor(z);
        double u = x - i, v = z - j;
        u = u * u * (3 - 2 * u);
        v = v * v * (3 - 2 * v);
        return (h(i, j, s) * (1 - u) + h(i + 1, j, s) * u) * (1 - v) + (h(i, j + 1, s) * (1 - u) + h(i + 1, j + 1, s) * u) * v - 0.5;
    }

    private double h(long i, long j, long s) {
        return SettlementIndex.unit(SettlementIndex.mix(i, j, s + 1000 * seed));
    }

    private static double sm(double x, double a, double b) {
        double u = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return u * u * (3 - 2 * u);
    }

    /** First block above the ground of a column (under water its bed), and the first block of air above its water or {@link Terrain#DRY}. */
    int[] at(int x, int z) {
        double dx = x + 0.5 - ox, dz = z + 0.5 - oz, a = dx * Math.cos(turn) + dz * Math.sin(turn), b = dz * Math.cos(turn) - dx * Math.sin(turn);
        double c = 24 + 34 * noise(b, 0, 75, 3) + 9 * noise(b, 0, 21, 4), w = wide * (1 + 5.5 * Math.max(0, 0.45 + noise(b, 0, 60, 5))), d = Math.abs(a - c);
        double c2 = -26 + 30 * noise(a, 0, 64, 6) + 7 * noise(a, 0, 19, 7), w2 = wide * (1 + 2.4 * Math.max(0, 0.4 + noise(a, 0, 50, 8))), d2 = a < c ? Math.abs(b - c2) : Math.hypot(a - c, b - c2);
        int l = level - (int) Math.floor(b / DROP), l2 = level - (int) Math.floor(c2 / DROP) + (int) Math.max(0, Math.floor((c - a) / (DROP - 5)));
        double roll = level + cut - b / DROP + 1.2 + 0.03 * Math.max(0, d - 10) + 5 * noise(x, z, 70, 9) + 1.6 * noise(x, z, 24, 10);
        double g = l + cut + 0.5 + (Math.max(l + cut + 0.5, roll) - l - cut - 0.5) * sm(d - w / 2, 2.5, 20);
        g = l2 + cut + 0.5 + (Math.max(l2 + cut + 0.5, g) - l2 - cut - 0.5) * sm(d2 - w2 / 2, 2.5, 18);
        if (d < w / 2) return new int[]{l - (w > 4 && d < w / 4 ? 2 : 1), l};
        if (d2 < w2 / 2) return new int[]{l2 - 1, l2};
        return new int[]{(int) Math.floor(g), Terrain.DRY};
    }

    Terrain tile(int tx, int tz, int n, short biome) {
        Terrain t = new Terrain(tx, tz, n, n);
        for (int z = 0; z < n; z++)
            for (int x = 0; x < n; x++) {
                int[] q = at(tx + x, tz + z);
                int i = z * n + x;
                t.g[i] = (short) q[0];
                t.wy[i] = (short) q[1];
                t.biome[i] = biome;
            }
        return t;
    }

    /** The ground of single columns as {@link #at} gives it. */
    interface Columns {
        int[] at(int x, int z);
    }

    /** The same land in the coarse cells that fields and farms are laid out by. */
    static Country.Sheet sheet(Columns land, int x0, int z0) {
        Country.Sheet s = new Country.Sheet();
        int n = Country.K, c = Country.C;
        for (int j = 0; j < n; j++)
            for (int i = 0; i < n; i++) {
                int x = x0 + i * c + c / 2, z = z0 + j * c + c / 2, wet = 0;
                for (int k = 0; k < 4; k++) if (land.at(x + (k % 2 == 0 ? -2 : 2), z + (k < 2 ? -2 : 2))[1] != Terrain.DRY) wet++;
                s.g[j * n + i] = land.at(x, z)[0];
                s.steep[j * n + i] = (float) (Math.hypot(land.at(x + 8, z)[0] - land.at(x - 8, z)[0], land.at(x, z + 8)[0] - land.at(x, z - 8)[0]) / 16);
                s.water[j * n + i] = wet > 1 ? Country.RIVER : Country.DRY;
            }
        return s;
    }
}
