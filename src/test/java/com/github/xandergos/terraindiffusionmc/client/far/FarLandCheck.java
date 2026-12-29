package com.github.xandergos.terraindiffusionmc.client.far;

import com.github.xandergos.terraindiffusionmc.explorer.FarGround;
import com.github.xandergos.terraindiffusionmc.far.FarSnow;
import com.github.xandergos.terraindiffusionmc.far.FarTile;
import com.github.xandergos.terraindiffusionmc.far.FarWorld;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;

import java.util.Arrays;

/**
 * The rings of the distant view over made-up ground that can be worked out by hand: no gap and no double ground where two
 * rings meet, the right heights in the end. And no wall at any time while tiles arrive and the player moves: where a tile
 * is missing there is nothing, or coarser real ground that the finer one goes over into.
 */
public final class FarLandCheck {
    private static final int N = FarRing.CORNERS;
    /** Steps of a second that the player walks (-Dwalk=0: a short run that only looks at the finished rings). */
    private static final int WALK = Integer.getInteger("walk", 200);
    private static int failed;

    public static void main(String[] args) {
        for (double metresPerBlock : new double[]{3.75, 1}) run(metresPerBlock);
        borders();
        rim();
        haze();
        valley();
        coast();
        steep();
        deep();
        System.out.println(failed == 0 ? "PASS" : "FAIL: " + failed);
        if (failed > 0) System.exit(1);
    }

    /**
     * A ring full of narrow rivers, which are painted on ground raised to them, inside one with a valley 50 m deeper: where the ground
     * goes over into the valley no water may stand over it. A lake that both rings have stays.
     */
    private static void rim() {
        int n = N * N, over = 0, lake = 0, planted = 0;
        float[] low = new float[n], high = new float[n], river = new float[n], bed = new float[n];
        Arrays.fill(low, 50);
        Arrays.fill(high, 100.3f);
        Arrays.fill(river, 100);
        Arrays.fill(bed, 95);
        FarRing outer = new FarRing(-256, -256, 60), dry = new FarRing(-256, -256, 30), wet = new FarRing(-256, -256, 30), outerLake = new FarRing(-256, -256, 60);
        outer.join(low, FarRing.sea(), new int[n], null);
        dry.join(high, river, new int[n], outer);
        outerLake.join(bed, river, new int[n], null);
        wet.join(bed, river, new int[n], outerLake);
        for (int k = 0; k < n; k++) {
            if (dry.water[k] > dry.height[k]) over++;
            // (the fault itself, planted: the water left at its own height wherever the ground goes)
            if (river[k] > dry.height[k]) planted++;
            if (wet.water[k] == 100 && wet.height[k] == 95) lake++;
        }
        String said = "where a ring goes over into the next: " + over + " corners with a painted river's water over the ground, " + (n - lake) + " of " + n + " corners of a lake lost; planted, the water left as it was: " + planted + " corners found";
        System.out.println(said);
        if (over > 0 || lake < n || planted == 0) failed++;
    }

    /**
     * Haze where ground is missing: nothing is seen behind the nearest such patch, all of what lies well before it is, and rings without a gap
     * have none. A patch that a ring further in covers is no gap.
     */
    private static void haze() {
        FarRing[] rings = new FarRing[3];
        double x = 777, z = -3210;
        for (int r = 0; r < rings.length; r++) {
            double cell = 30 << r;
            int snap = 2 * FarRing.PATCH;
            rings[r] = new FarRing((int) Math.rint(z / cell / snap) * snap - FarRing.CELLS / 2, (int) Math.rint(x / cell / snap) * snap - FarRing.CELLS / 2, cell);
            rings[r].join(new float[N * N], FarRing.sea(), new int[N * N], null);
        }
        float[] gaps = new float[FarGap.WAYS];
        // (all there; and a hole under the ring further in)
        FarGap.find(rings, x, z, gaps);
        int none = lit(gaps);
        rings[2].whole[8 * FarRing.PATCHES + 8] = false;
        FarGap.find(rings, x, z, gaps);
        int hidden = lit(gaps);
        rings[2].whole[8 * FarRing.PATCHES + 8] = true;
        java.util.Random random = new java.util.Random(4);
        int behind = 0, before = 0, seen = 0, gone = 0, planted = 0, thin = 0, thinner = 0;
        for (int t = 0; t < 400; t++) {
            FarRing g = rings[1 + random.nextInt(2)];
            int a = random.nextInt(FarRing.PATCHES), b = random.nextInt(FarRing.PATCHES), k = a * FarRing.PATCHES + b;
            if (g.covered(rings[g == rings[1] ? 0 : 1], a, b)) continue;
            g.whole[k] = false;
            FarGap.find(rings, x, z, gaps);
            for (int q = 0; q < 50; q++) {
                // (a place in the patch from the eye, one behind it on the same way, one before it)
                double px = g.x0() + (b + random.nextDouble()) * g.cell * FarRing.PATCH - x, pz = g.z0() + (a + random.nextDouble()) * g.cell * FarRing.PATCH - z;
                double far = 1 + 3 * random.nextDouble();
                behind++;
                if (FarGap.seen(gaps, px * far, pz * far) > 0.02) seen++;
                // (planted: the same looked for in the opposite direction)
                if (FarGap.seen(gaps, -px * far, -pz * far) > 0.02) planted++;
                double near = 0.5 * Math.max(0, Math.hypot(px, pz) - 1.5 * g.cell * FarRing.PATCH) / Math.hypot(px, pz);
                before++;
                if (FarGap.seen(gaps, px * near, pz * near) < 1 || FarGap.dim(gaps, px * near, pz * near) > 0) gone++;
                // (where the points begin nearly all of the colour is the air's: no half of a mountain is to be seen through)
                for (double e = 0.05; e < 1.5; e += 0.01) {
                    float d = FarGap.seen(gaps, px * e, pz * e), c = FarGap.dim(gaps, px * e, pz * e);
                    if (d < 1 && c < 0.95) thin++;
                    if (d < 0.7 && FarGap.dim(gaps, px * e * 0.8, pz * e * 0.8) < 0.95) thinner++;
                }
            }
            g.whole[k] = true;
        }
        System.out.printf("haze: directions with a gap where none is %d, where a ring further in covers it %d; of %d places in or behind a gap %d still seen, of %d places well before it %d faded, %d places drawn in points before their colour is the air's; planted, looked for on the other side: %d still seen, the colour a fifth of the way late: %d%n",
                none, hidden, behind, seen, before, gone, thin, planted, thinner);
        check(none == 0 && hidden == 0, "haze without a gap");
        check(behind > 5000 && seen == 0 && gone == 0, "haze at a gap");
        check(thin == 0, "land in points that has its own colour");
        check(planted > 5000 && thinner > 5000, "planted haze");
        String pack = "";
        try (var in = FarLandCheck.class.getResourceAsStream("/td_shaders/photon/td_photon_far_haze.glsl")) {
            pack = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException | NullPointerException e) {
            System.out.println("the pack's haze cannot be read: " + e);
        }
        check(pack.contains("smoothstep(" + FarGap.FADE + ", 1.0, length(at) * td_far_gap(at))") && pack.contains("smoothstep(" + FarGap.DIM + ", " + FarGap.DIMMED + ", length(at) * td_far_gap(at))") && pack.contains("(" + FarGap.WAYS + ".0 / 6.28318530718)"), "the pack's haze is another one");
    }

    /**
     * On the floor of a valley, with smooth ground 90 m too high until the finest is made: never is any far land drawn while what is shown at the eye lies over it, once it is
     * drawn it stays, and in the end there is no haze. In a cave under finished ground, and high over smooth ground, there is none either.
     */
    private static void valley() {
        FarLand land = new FarLand(world(1), new FarLand.Source() {
            @Override
            public FarTile tile(int level, int ti, int tj, LocalTerrainProvider.Wish wish) {
                return made(level, ti, tj, 90);
            }

            @Override
            public int world() {
                return 0;
            }
        });
        // (500 m from the edge of the finest tile: the next one is needed too)
        double x = 7680 + 500, z = -40321.25, y = hills(x, z) + 1.6;
        land.eye = new FarLand.Eye(x, y, z);
        land.step(1);
        FarGap gap = new FarGap(), planted = new FarGap(), high = new FarGap();
        int looks = 0, over = 0, black = 0, dark = 0, up = 0, holes = 0, turns = 0;
        boolean more = true, hidden = true;
        float[] end = {};
        for (int s = 0; s < 4000 && (more || s % 8 != 0); s++) {
            if (s % 8 == 0) more = land.fetch();
            land.step(1);
            FarRing[] rings = land.rings();
            end = gap.look(rings, x, y, z, 1);
            float[] above = high.look(rings, x, y + 300, z, 1);
            byte[][] kept = new byte[rings.length][];
            for (int r = 0; r < rings.length; r++) {
                kept[r] = rings[r].standing;
                rings[r].standing = null;
            }
            float[] old = planted.look(rings, x, y, z, 1);
            for (int r = 0; r < rings.length; r++) rings[r].standing = kept[r];
            looks++;
            double ground = drawn(rings[0], x, z);
            if (Double.isNaN(ground)) continue;
            holes++;
            // (after half a minute of ground: before that it is the haze of the time without any)
            if (holes > 30 && lit(above) == FarGap.WAYS && above[0] > 1 / 100f) up++;
            boolean all = lit(end) == FarGap.WAYS && end[0] > 1 / 100f;
            if (all != hidden) turns++;
            hidden = all;
            // (the rule begins within half a second: the look in which the ground comes over the eye counts too)
            if (ground <= y + 2) continue;
            over++;
            for (int k = 0; k < FarGap.WAYS; k++) {
                double a = 2 * Math.PI * k / FarGap.WAYS;
                if (FarGap.seen(end, 100 * Math.cos(a), 100 * Math.sin(a)) > 0.02) black++;
                if (FarGap.seen(old, 100 * Math.cos(a), 100 * Math.sin(a)) > 0.02) dark++;
            }
        }
        int left = 0, cave = 0;
        for (int q = 0; q < 60; q++) end = gap.look(land.rings(), x, y, z, 1);
        for (float g : end) if (g > 1e-7) left++;
        for (int q = 0; q < 60; q++) end = gap.look(land.rings(), x, y - 50, z, 1);
        for (float g : end) if (g > 1e-7) cave++;
        System.out.printf("valley: %d looks, in %d of them the ground shown lies over the eye, land seen from below in %d directions of these, planted, without the rule, in %d; all of it hidden and shown %d times; haze in the end in %d directions, in a cave there in %d, 300 m higher up because of the rule in %d of %d looks%n",
                looks, over, black, dark, turns, left, cave, up, holes);
        check(over > 20 && black == 0, "smooth ground over the eye");
        check(dark > 500, "planted: smooth ground over the eye");
        check(turns == 1, "land that comes and goes");
        check(left == 0 && cave == 0 && holes > 20 && up == 0, "haze where none belongs");
    }

    private static int lit(float[] gaps) {
        int n = 0;
        for (float g : gaps) if (g > 0) n++;
        return n;
    }

    /** No smooth ground at all is made: there is the open sea, as far as the rough cells are sure of it, and nothing else. */
    private static void coast() {
        FarWorld world = world(1);
        FarLand land = new FarLand(world, new FarLand.Source() {
            @Override
            public FarTile tile(int level, int ti, int tj, LocalTerrainProvider.Wish wish) {
                if (level != FarGround.COARSE) throw new IllegalStateException("planted: never made");
                return made(level, ti, tj, 0);
            }

            @Override
            public int world() {
                return 0;
            }
        });
        FarLand.retryFirst = 60_000_000_000L;
        // (the rough cells' sea lies around x = -64 km)
        land.eye = new FarLand.Eye(-64_000, 300, 0);
        land.step(1);
        boolean more = true;
        FarRing[] before = null;
        for (int s = 0; s < 4000 && (more || moved(before, land.rings())); s++) {
            before = land.rings();
            more = land.fetch();
            land.step(1);
        }
        int sea = 0, dry = 0, shore = 0, nothing = 0, planted = 0;
        for (int r = 0; r < 4; r++) {
            FarRing g = land.rings()[r];
            for (int k = 0; k < N * N; k++) {
                double rough = 900 + 1200 * Math.sin((g.x0() + k % N * g.cell) / 41000);
                if (Float.isNaN(g.height[k])) {
                    nothing++;
                    // (planted: open sea looked for as far as 1,000 m over it)
                    if (rough < 900) planted++;
                    continue;
                }
                sea++;
                if (g.height[k] > 0) dry++;
                if (rough > -100) shore++;
            }
        }
        System.out.printf("coast: without any smooth ground %d corners of open sea, %d of them dry, %d where the rough cells are not sure; %d corners with nothing; planted, sure up to 900 m: %d of these would be sea%n", sea, dry, shore, nothing, planted);
        check(sea > 50_000 && nothing > 50_000 && dry == 0 && shore == 0, "open sea");
        check(planted > 10_000, "planted sea");
    }

    /** A plain at 500 m with round lakes 30 m deep in it; smooth ground 400 m too high; one in four of the finer tiles never made, and lakes of the 120 m tiles as shallow as if there were none. No water may stand over what is beside it. */
    private static void deep() {
        FarLand land = new FarLand(world(1), new FarLand.Source() {
            @Override
            public FarTile tile(int level, int ti, int tj, LocalTerrainProvider.Wish wish) {
                if (level <= FarGround.FINISHED && (ti + 2 * tj + level & 3) == 0) throw new IllegalStateException("planted: never made");
                int n = FarGround.side(level);
                double m = 30.0 * (1 << level);
                float[] h = new float[n * n];
                int[] colour = new int[n * n];
                FarTile.Water water = level > 1 ? null : new FarTile.Water(new byte[n * n], new short[n * n]);
                for (int k = 0; k < n * n; k++) {
                    double x = (tj * (double) n + k % n + 0.5) * m, z = (ti * (double) n + k / n + 0.5) * m;
                    boolean lake = Math.hypot(x - Math.rint(x / 3000) * 3000, z - Math.rint(z / 3000) * 3000) < LAKE;
                    h[k] = level > FarGround.FINISHED ? 900 : lake && water != null ? 470 : 500.4f;
                    if (lake && water != null) {
                        water.surface()[k] = 500;
                        water.share()[k] = -1;
                    }
                    colour[k] = 0x406030;
                }
                return new FarTile(1 << level, n, h, water, colour, null, null);
            }

            @Override
            public int world() {
                return 0;
            }
        });
        FarLand.retryFirst = 60_000_000_000L;
        land.eye = new FarLand.Eye(1234.5, 600, -4321.25);
        land.step(1);
        boolean more = true;
        FarRing[] before = null;
        for (int s = 0; s < 4000 && (more || moved(before, land.rings())); s++) {
            before = land.rings();
            more = land.fetch();
            land.step(1);
        }
        int wet = 0, over = 0, planted = 0;
        double most = 0;
        for (int r = 0; r < 3; r++) {
            FarRing g = land.rings()[r];
            for (int k = N; k < N * (N - 1); k++) {
                if (k % N == 0 || k % N == N - 1 || !(g.water[k] > g.height[k])) continue;
                wet++;
                double drop = 0;
                boolean dry = false;
                for (int d : new int[]{-1, 1, -N, N}) {
                    if (Float.isNaN(g.height[k + d])) continue;
                    drop = Math.max(drop, g.water[k] - Math.max(g.height[k + d], g.water[k + d]));
                    double x = g.x0() + (k + d) % N * g.cell, z = g.z0() + (k + d) / N * g.cell;
                    dry |= !(g.water[k + d] > g.height[k + d]) && Math.hypot(x - Math.rint(x / 3000) * 3000, z - Math.rint(z / 3000) * 3000) < LAKE - 2 * 120;
                }
                most = Math.max(most, drop);
                if (drop > 3) over++;
                if (dry) planted++;   // (the lake goes on there, but its water is not shown any more: with its bed left where it is, 30 m)
            }
        }
        System.out.printf("deep lakes: %d corners under water, %d of them more than 3 m over a neighbour, at most %.1f m; planted, their beds left where they are where no water is shown: %d%n", wet, over, most, planted);
        check(wet > 20_000 && over == 0, "water like a wall");
        check(planted > 100, "planted wall");
    }

    /** Bands of ground 1 km wide that rise or fall by 1.5 m a metre, 5 km apart; between them it rises or falls by 0.1. */
    private static double bands(double x) {
        double t = x - Math.floor(x / 12_000) * 12_000;
        return 3000 + (t < 1000 ? 1.5 * t : t < 6000 ? 1500 + 0.1 * (t - 1000) : t < 7000 ? 2000 - 1.5 * (t - 6000) : 500 - 0.1 * (t - 7000));
    }

    /** Steep ground under snow: bare rock on the steep bands, white between them. {@code tall} 0.1: nothing is steep, but looked at as if it were. */
    private static int[] bare(double tall) {
        FarLand land = new FarLand(world(1), new FarLand.Source() {
            @Override
            public FarTile tile(int level, int ti, int tj, LocalTerrainProvider.Wish wish) {
                int n = FarGround.side(level);
                float[] h = new float[n * n];
                int[] colour = new int[n * n];
                for (int k = 0; k < n * n; k++) {
                    h[k] = (float) (tall * bands((tj * (double) n + k % n + 0.5) * 30.0 * (1 << level)));
                    colour[k] = 0x407030;
                }
                return new FarTile(1 << level, n, h, null, colour, null, null);
            }

            @Override
            public int world() {
                return 0;
            }
        });
        land.eye = new FarLand.Eye(1234.5, 3000, -4321.25);
        land.paint(null, new FarSnow((x, z, h, snow) -> {
            snow.cover = 1;
            return true;
        }, 1234.5, -4321.25, 10));
        land.step(1);
        boolean more = true;
        FarRing[] before = null;
        for (int s = 0; s < 4000 && (more || moved(before, land.rings())); s++) {
            before = land.rings();
            more = land.fetch();
            land.step(1);
        }
        int rock = 0, white = 0, notRock = 0, notWhite = 0;
        for (int r = 0; r < 3; r++) {
            FarRing g = land.rings()[r];
            for (int k = 0; k < N * N; k += 3) {
                double x = g.x0() + k % N * g.cell, z = g.z0() + k / N * g.cell, t = (x - Math.floor(x / 12_000) * 12_000) % 6000, edge = 2.5 * 30 * (1 << r + (Math.min(Math.min(k % N, N - 1 - k % N), Math.min(k / N, N - 1 - k / N)) < FarRing.JOIN ? 1 : 0));
                if (Math.hypot(x - 1234.5, z + 4321.25) > 21_000) continue;
                int c = g.colour[k], dark = (c >> 16 & 255) + (c >> 8 & 255) + (c & 255);
                if (t > edge && t < 1000 - edge) {
                    rock++;
                    if (dark > 3 * 160) notRock++;   // (some snow stays on ledges)
                } else if (t > 1000 + edge && t < 6000 - edge) {
                    white++;
                    if (dark < 3 * 200) notWhite++;
                }
            }
        }
        return new int[]{rock, notRock, white, notWhite};
    }

    private static void steep() {
        int[] n = bare(1), flat = bare(0.1);
        System.out.printf("steep: %d corners on ground that falls by 1.5 under snow, %d of them white; %d on gentle ground, %d of them not white; planted, all of it gentle: %d%n", n[0], n[1], n[2], n[3], flat[1]);
        check(n[0] > 20_000 && n[1] == 0, "snow on steep ground");
        check(n[2] > 100_000 && n[3] == 0, "bare gentle ground");
        check(flat[1] > 20_000, "planted gentle ground");
    }

    /** Round lakes of this radius (m) every so far, those on dry land; their beds are flat, so deep. */
    private static final double LAKE = 900, APART = 7000, DEEP = 12;
    /** Heights off by this much (m) are wrong. */
    private static final double OFF = 0.5;

    /** The surface of the lake at a place (whole m, no two alike beside one another), 0 where there is none. */
    private static int lake(double x, double z) {
        double cx = Math.rint(x / APART) * APART, cz = Math.rint(z / APART) * APART;
        double level = Math.rint(hills(cx, cz));
        return Math.hypot(x - cx, z - cz) < LAKE && level > 50 ? (int) level : 0;
    }

    /** Hills with the lakes in them; dry land just beside a lake may well be lower than its surface here, which real land is not. */
    private static double metres(double x, double z) {
        int lake = lake(x, z);
        return lake > 0 ? lake - DEEP : hills(x, z);
    }

    /** Hills of 2 to 60 km across, a sea in the west. */
    private static double hills(double x, double z) {
        return 900 + 700 * Math.sin(x / 9000) * Math.cos(z / 7000) + 120 * Math.sin(x / 700 + 1) * Math.sin(z / 900) + 1200 * Math.sin(x / 41000);
    }

    /** A tile of the made-up ground; smooth ground lies {@code off} metres over it. */
    private static FarTile made(int level, int ti, int tj, double off) {
        int n = FarGround.side(level);
        double m = 30.0 * (1 << level);
        float[] h = new float[n * n];
        int[] colour = new int[n * n];
        FarTile.Water water = level > FarGround.FINISHED ? null : new FarTile.Water(new byte[n * n], new short[n * n]);
        for (int k = 0; k < n * n; k++) {
            double x = (tj * (double) n + k % n + 0.5) * m, z = (ti * (double) n + k / n + 0.5) * m;
            // (coarse cells: the mean, which is off by up to a few hundred metres here)
            h[k] = (float) (level == FarGround.COARSE ? 900 + 1200 * Math.sin(x / 41000) : level > FarGround.FINISHED ? hills(x, z) + off : metres(x, z));
            if (water != null && lake(x, z) > 0) {
                water.surface()[k] = (short) lake(x, z);
                water.share()[k] = -1;
            }
            colour[k] = h[k] <= 0 ? -1 : 0x406030;
        }
        return new FarTile(1 << level, n, h, water, colour, null, null);
    }

    /** Smooth ground 400 m too high, and one in four finished tiles never made: the ground has to go over from one into the other without a step, and no water may stand between. */
    private static void borders() {
        FarWorld world = world(1);
        double over = 400;
        FarLand land = new FarLand(world, new FarLand.Source() {
            @Override
            public FarTile tile(int level, int ti, int tj, LocalTerrainProvider.Wish wish) {
                if (level <= FarGround.FINISHED && (ti + 2 * tj + level & 3) == 0) throw new IllegalStateException("planted: never made");
                return made(level, ti, tj, over);
            }

            @Override
            public int world() {
                return 0;
            }
        });
        FarLand.retryFirst = 60_000_000_000L;
        land.eye = new FarLand.Eye(1234.5, 300, -40321.25);
        land.step(1);
        boolean more = true;
        int nothing = 0;
        double way = 0;
        FarRing[] before = null;
        for (int s = 0; s < 4000 && (more || moved(before, land.rings())); s++) {
            before = land.rings();
            more = land.fetch();
            land.step(1);
            if (s == 3) nothing = holes(land.rings())[0];
            if (land.rings() != before) way = Math.max(way, step(land.rings())[0]);
        }
        FarRing[] end = land.rings();
        double[] steps = step(end);
        double step = steps[0], bare = steps[1], most = bare + 1.6 * over / 32 + 1;
        int between = 0, high = 0, wet = 0;
        for (int r = 0; r <= FarGround.FINISHED; r++) {
            FarRing g = end[r];
            for (int i = FarRing.JOIN; i < N - FarRing.JOIN - 1; i++) {
                for (int j = FarRing.JOIN; j < N - FarRing.JOIN - 1; j++) {
                    int k = i * N + j;
                    double x = g.x0() + j * g.cell, z = g.z0() + i * g.cell, off = g.height[k] - hills(x, z);
                    boolean water = g.water[k] > g.height[k];
                    if (water) {
                        wet++;
                        if (toLake(x, z) > LAKE + 1.5 * 120 || g.water[k] != (float) world.waterOverSea(lake(Math.rint(x / APART) * APART, Math.rint(z / APART) * APART))) high++;
                    }
                    if (toLake(x, z) > LAKE + 3 * g.cell && hills(x, z) > 60 && off > 20 && off < over - 20) between++;
                }
            }
        }
        int[] h = holes(end);
        System.out.printf("borders: %d corners between the two grounds, largest step from corner to corner %.1f m, on the way there %.1f (the hills' own %.1f, the two grounds are %.0f apart); %d under water, %d of them where no lake is or at another height; corners without ground at first %d, at the end %d, patches drawn with such a corner %d%n",
                between, step, way, bare, over, wet, high, nothing, h[0], h[1]);
        check(between > 10_000, "nothing between the two grounds");
        check(step < most && way < most, "a step at a border");
        check(wet > 1000 && high == 0, "water at a border");
        check(nothing > 100_000 && h[0] == 0 && h[1] == 0, "places without ground");
        // (planted: one corner on the other ground)
        FarRing g = end[1];
        int k = at(g, false, 1);
        g.height[k] += (float) over;
        check(step(end)[0] > most, "planted step");
        g.height[k] = Float.NaN;
        check(holes(end)[0] == 1 && holes(end)[1] == 1, "planted hole");
        g.bounds();
        check(holes(end)[1] == 0, "a patch with a planted hole is drawn");
    }

    /** The largest step from a corner to the next in the inner three rings away from lakes and the sea, and that of the hills there (m). */
    private static double[] step(FarRing[] rings) {
        double step = 0, bare = 0;
        for (int r = 0; r <= FarGround.FINISHED; r++) {
            FarRing g = rings[r];
            for (int k = 0; k < N * (N - 1); k++) {
                float h = g.height[k];
                if (k % N == N - 1 || !(Math.abs(g.height[k + 1] - h) > step || Math.abs(g.height[k + N] - h) > step || k % 97 == 0)) continue;
                double x = g.x0() + k % N * g.cell, z = g.z0() + k / N * g.cell, a = hills(x, z), b = hills(x + g.cell, z), c = hills(x, z + g.cell);
                if (toLake(x, z) < LAKE + 3 * g.cell || a < 60 || b < 60 || c < 60) continue;
                if (!Float.isNaN(h)) step = Math.max(step, Math.max(gap(h, g.height[k + 1]), gap(h, g.height[k + N])));
                bare = Math.max(bare, Math.max(Math.abs(b - a), Math.abs(c - a)));
            }
        }
        return new double[]{step, bare};
    }

    private static double gap(float a, float b) {
        return Float.isNaN(b) ? 0 : Math.abs(a - b);
    }

    /** Corners of the rings of real ground where there is none, and patches that are drawn all the same. */
    private static int[] holes(FarRing[] rings) {
        int none = 0, drawn = 0;
        for (int r = 0; r < 4; r++) {
            for (int a = 0; a < FarRing.PATCHES; a++) {
                for (int b = 0; b < FarRing.PATCHES; b++) {
                    int here = 0;
                    for (int i = 0; i <= FarRing.PATCH; i++) for (int j = 0; j <= FarRing.PATCH; j++) if (Float.isNaN(rings[r].height[(a * FarRing.PATCH + i) * N + b * FarRing.PATCH + j])) here++;
                    if (here > 0 && rings[r].whole[a * FarRing.PATCHES + b]) drawn++;
                }
            }
            for (float h : rings[r].height) if (Float.isNaN(h)) none++;
        }
        return new int[]{none, drawn};
    }

    /** Corners of the inner three rings that lie where neither the finished nor the smooth ground is: rough cells in their place, or a wall. */
    private static int rough(FarRing[] rings, double metresPerBlock, int every) {
        int wrong = 0, seen = 0;
        for (int r = 0; r < 3; r++) {
            FarRing g = rings[r];
            for (int k = 0; k < N * N; k += every) {
                int i = k / N, j = k % N;
                if (Float.isNaN(g.height[k]) || Math.min(Math.min(i, N - 1 - i), Math.min(j, N - 1 - j)) < FarRing.JOIN) continue;
                double x = (g.x0() + j * g.cell) * metresPerBlock, z = (g.z0() + i * g.cell) * metresPerBlock;
                seen++;
                if (Math.abs(g.height[k] * metresPerBlock - Math.max(0, hills(x, z))) > 6 && toLake(x, z) > LAKE + 3 * g.cell * metresPerBlock) wrong++;
                if (toLake(x, z) > LAKE + 1.5 * g.cell * metresPerBlock && hills(x, z) > 50 && g.water[k] > g.height[k]) wrong++;
            }
        }
        looked += seen;
        return wrong;
    }

    private static long looked;

    private static FarWorld world(double metresPerBlock) {
        return new FarWorld() {
            @Override
            public double metresPerBlock() {
                return metresPerBlock;
            }

            @Override
            public double blocksOverSea(double metres) {
                return Math.max(0, metres / metresPerBlock);
            }

            @Override
            public double waterOverSea(int metres) {
                return Math.floor(metres / metresPerBlock) + SEA;
            }

            @Override
            public double metresPerPixel() {
                return 30;
            }
        };
    }

    private static void run(double metresPerBlock) {
        FarWorld world = world(metresPerBlock);
        int[] asked = {0}, failed = {0};
        FarLand.retryFirst = 1;
        FarLand land = new FarLand(world, new FarLand.Source() {
            @Override
            public FarTile tile(int level, int ti, int tj, LocalTerrainProvider.Wish wish) {
                // (every third one gives way first)
                if (++asked[0] % 3 == 0) throw new LocalTerrainProvider.Unwanted();
                // (now and then the disk is full: it is left out and asked for again)
                if (asked[0] % 7 == 0) {
                    failed[0]++;
                    throw new IllegalStateException("planted: no space left on device");
                }
                return made(level, ti, tj, 0);
            }

            @Override
            public int world() {
                return 0;
            }
        });
        double x = 1234.5, z = -40321.25;
        double seam = 0;
        int steps = 0, gaps = 0, apart = 0, rough = 0, empty = 0;
        looked = 0;
        FarRing[] before = null;
        boolean more = true;
        for (int s = 0; s < 4000 && (more || moved(before, land.rings())); s++, steps++) {
            before = land.rings();
            // walking at 60 blocks a second for the first seconds
            if (s < WALK) x += 60;
            FarLand.Eye e = new FarLand.Eye(x, 300, z);
            land.eye = e;
            try {
                if (s == 0) land.step(1);
                more = land.fetch();
            } catch (LocalTerrainProvider.Unwanted u) {
                more = true;
            }
            land.step(1);
            FarRing[] now = land.rings();
            if (now != before) {
                seam = Math.max(seam, seams(now));
                apart += apart(now, e);
                gaps += gaps(now);
                int[] h = holes(now);
                empty = Math.max(empty, h[0]);
                gaps += h[1];
                if (s % 5 == 0) rough += rough(now, metresPerBlock, 7);
            }
        }
        FarRing[] end = land.rings();
        int[] l = lakes(end, world, metresPerBlock);
        double[] off = heights(end, metresPerBlock);
        double worst = Arrays.stream(off).max().getAsDouble();
        System.out.printf("  %d corners in lakes, without the right water %d; %d corners on land, with water %d; %d corners two rings share that do not lie together to the last bit%n", l[0], l[1], l[2], l[3], apart);
        check(l[0] > 1000 && l[1] == 0, "lakes");
        check(l[3] == 0, "land under water");
        check(apart == 0, "corners");
        System.out.printf("%.2f m a block: %d steps, %d tiles; heights off by %.2f m at most (by ring %s); seams %.5f blocks; gaps or double ground %d%n",
                metresPerBlock, steps, land.made, worst, Arrays.toString(Arrays.stream(off).map(v -> Math.rint(v * 100) / 100).toArray()), seam, gaps);
        System.out.printf("  on the way there: at most %d corners without ground; %d of %d corners looked at on other ground than the real one%n", empty, rough, looked);
        check(empty > 100_000 && looked > 300_000 && rough == 0, "rough ground, or none looked at");
        int k0 = at(end[1], false, metresPerBlock);
        float was0 = end[1].height[k0];
        end[1].height[k0] += (float) (300 / metresPerBlock);
        check(rough(end, metresPerBlock, 1) == 1, "planted rough ground");
        end[1].height[k0] = was0;
        check(holes(end)[0] == 0, "no ground at the end");
        check(worst < OFF, "heights");
        check(seam < 0.01, "seams");
        check(gaps == 0, "gaps");
        check(land.missing == 0, "all there");
        System.out.printf("  %d times a tile could not be made at first%n", failed[0]);
        check(failed[0] > 5, "no tile failed");
        planted(end, world, metresPerBlock);
    }

    /** Faults put in on purpose, one at a time: the checks of heights and lakes must see each of them, and nothing once it is out again. */
    private static void planted(FarRing[] end, FarWorld world, double metresPerBlock) {
        int found = 0, places = 0;
        for (int r = 0; r < 4; r++) {
            FarRing g = end[r];
            for (int k : new int[]{at(g, false, metresPerBlock), last(g, metresPerBlock)}) {
                float was = g.height[k];
                g.height[k] += (float) (2 / metresPerBlock);
                double[] off = heights(end, metresPerBlock);
                g.height[k] = was;
                places++;
                boolean seen = off[r] >= OFF;
                for (int o = 0; o < 4; o++) if (o != r && off[o] >= OFF) seen = false;
                if (seen) found++;
            }
            if (r > FarGround.FINISHED) continue;
            int k = at(g, true, metresPerBlock);
            float was = g.water[k];
            for (float wrong : new float[]{was + 1, was - 1, (float) FarWorld.SEA}) {
                g.water[k] = wrong;
                places++;
                if (lakes(end, world, metresPerBlock)[1] == 1) found++;
            }
            g.water[k] = was;
        }
        int[] l = lakes(end, world, metresPerBlock);
        System.out.printf("  planted: %d heights off by 2 m and lake corners with the wrong water, one at a time in rings 1 to 4; found %d%n", places, found);
        check(found == places && l[1] == 0 && Arrays.stream(heights(end, metresPerBlock)).max().getAsDouble() < OFF, "planted faults");
    }

    /** A corner that the checks look at: in the middle of a lake, or on the first dry land. */
    private static int at(FarRing g, boolean inLake, double metresPerBlock) {
        for (int i = FarRing.JOIN; i < N - FarRing.JOIN; i++) {
            for (int j = FarRing.JOIN; j < N - FarRing.JOIN; j++) {
                double x = (g.x0() + j * g.cell) * metresPerBlock, z = (g.z0() + i * g.cell) * metresPerBlock, near = 3 * g.cell * metresPerBlock;
                if (inLake ? lake(x, z) > 0 && toLake(x, z) < 200 : toLake(x, z) > LAKE + near && hills(x, z) > 50) return i * N + j;
            }
        }
        throw new IllegalStateException("no such corner");
    }

    /** The last corner of the ring that the check of heights looks at. */
    private static int last(FarRing g, double metresPerBlock) {
        for (int k = N * N - 1; k > 0; k--) {
            int i = k / N, j = k % N;
            if (Math.min(Math.min(i, N - 1 - i), Math.min(j, N - 1 - j)) >= FarRing.JOIN
                    && !nearShore((g.x0() + j * g.cell) * metresPerBlock, (g.z0() + i * g.cell) * metresPerBlock, 3 * g.cell * metresPerBlock)) return k;
        }
        throw new IllegalStateException("no such corner");
    }

    /** The lakes: all of their middle under water at the one height, none beyond the cells at their shore. {in, without the right water, out, with water} */
    private static int[] lakes(FarRing[] end, FarWorld world, double metresPerBlock) {
        int in = 0, dry = 0, out = 0, stray = 0;
        for (int r = 0; r <= FarGround.FINISHED; r++) {
            FarRing g = end[r];
            double cell = g.cell * metresPerBlock;
            for (int i = FarRing.JOIN; i < N - FarRing.JOIN; i++) {
                for (int j = FarRing.JOIN; j < N - FarRing.JOIN; j++) {
                    double mx = (g.x0() + j * g.cell) * metresPerBlock, mz = (g.z0() + i * g.cell) * metresPerBlock, d = toLake(mx, mz);
                    int k = i * N + j, lake = lake(Math.rint(mx / APART) * APART, Math.rint(mz / APART) * APART);
                    boolean wet = g.water[k] > g.height[k];
                    if (lake > 0 && d < LAKE - 1.5 * cell) {
                        in++;
                        if (!wet || g.water[k] != (float) world.waterOverSea(lake)) dry++;
                    } else if (d > LAKE + 1.5 * cell && metres(mx, mz) > 50) {
                        out++;
                        if (wet) stray++;
                    }
                }
            }
        }
        return new int[]{in, dry, out, stray};
    }

    /** How far each of the inner four rings' heights are off (m), away from where they join the next ring and from the steps at the lakes' shores. */
    private static double[] heights(FarRing[] end, double metresPerBlock) {
        double[] off = new double[4];
        for (int r = 0; r < 4; r++) {
            FarRing g = end[r];
            for (int k = 0; k < N * N; k++) {
                int i = k / N, j = k % N, edge = Math.min(Math.min(i, N - 1 - i), Math.min(j, N - 1 - j));
                double mx = (g.x0() + j * g.cell) * metresPerBlock, mz = (g.z0() + i * g.cell) * metresPerBlock;
                if (edge < FarRing.JOIN || nearShore(mx, mz, 3 * g.cell * metresPerBlock)) continue;
                // (the tiles for the rings farther out know nothing of the lakes)
                double m = Math.max(0, r > FarGround.FINISHED ? hills(mx, mz) : metres(mx, mz));
                off[r] = Math.max(off[r], Math.abs(g.height[k] * metresPerBlock - m));
            }
        }
        return off;
    }

    private static double toLake(double x, double z) {
        return Math.hypot(x - Math.rint(x / APART) * APART, z - Math.rint(z / APART) * APART);
    }

    /** Whether a lake's edge (a step in the ground here) lies near. */
    private static boolean nearShore(double x, double z, double near) {
        return Math.abs(toLake(x, z) - LAKE) < near;
    }

    /** Corners on a ring's edge that lie elsewhere than the same corner of the next one out, worked out as the program does it. */
    private static int apart(FarRing[] rings, FarLand.Eye e) {
        float[] at = new float[4 * rings.length], eye = new float[3];
        FarRing.places(rings, e.x(), e.z(), at, eye);
        int wrong = 0;
        for (int r = 0; r + 1 < rings.length; r++) {
            FarRing g = rings[r], o = rings[r + 1];
            for (int n = 0; n < N; n++) {
                for (int[] p : new int[][]{{0, n}, {N - 1, n}, {n, 0}, {n, N - 1}}) {
                    // (every second corner lies down on the one before it)
                    int i = p[0], j = p[1];
                    if (i == 0 || i == N - 1) j -= j & 1;
                    if (j == 0 || j == N - 1) i -= i & 1;
                    int a = (g.i0 + i) / 2 - o.i0, b = (g.j0 + j) / 2 - o.j0;
                    if ((g.i0 + i & 1) != 0 || (g.j0 + j & 1) != 0 || a < 0 || b < 0 || a >= N || b >= N) {
                        wrong++;
                        continue;
                    }
                    int k = i * N + j, q = a * N + b;
                    if (place(at, eye, r, 0, j) != place(at, eye, r + 1, 0, b) || place(at, eye, r, 1, i) != place(at, eye, r + 1, 1, a)
                            || !(g.height[k] == o.height[q] || nothing(r, g.height[k], o.height[q])) || g.water[k] != o.water[q]) wrong++;
                }
            }
        }
        return wrong;
    }

    /** Whether a ring has no ground at its edge, and rightly so: the next one out has none either, or is the first of the coarse cells. */
    private static boolean nothing(int ring, double own, double outer) {
        return Double.isNaN(own) && (Double.isNaN(outer) || ring == 3);
    }

    private static float place(float[] at, float[] eye, int ring, int axis, int corner) {
        return (at[4 * ring + axis] + at[4 * ring + 2] * corner) * eye[0] - eye[1 + axis];
    }

    private static boolean moved(FarRing[] a, FarRing[] b) {
        return a != b;
    }

    private static void check(boolean ok, String what) {
        if (ok) return;
        failed++;
        System.out.println("  wrong: " + what);
    }

    /** The largest step between a ring's edge and the drawn ground of the next one out there. */
    private static double seams(FarRing[] rings) {
        double worst = 0;
        for (int r = 0; r + 1 < rings.length; r++) {
            FarRing g = rings[r], o = rings[r + 1];
            for (int e = 0; e < N; e++) {
                for (int[] p : new int[][]{{0, e}, {N - 1, e}, {e, 0}, {e, N - 1}}) {
                    double h = drawn(o, g.x0() + p[1] * g.cell, g.z0() + p[0] * g.cell);
                    double own = g.height[p[0] * N + p[1]];
                    // (beside a place without ground; whether a ring ends there together with the next one is seen corner by corner)
                    if (Double.isNaN(h) || Double.isNaN(own)) continue;
                    worst = Math.max(worst, Math.abs(h - own));
                }
            }
        }
        return worst;
    }

    /** Patches of a ring that are drawn twice or not at all: the ring inside must take the place of whole patches, a quarter of them. */
    private static int gaps(FarRing[] rings) {
        int wrong = 0;
        for (int r = 1; r < rings.length; r++) {
            int covered = 0;
            for (int a = 0; a < FarRing.PATCHES; a++) for (int b = 0; b < FarRing.PATCHES; b++) if (rings[r].covered(rings[r - 1], a, b)) covered++;
            if (covered != FarRing.PATCHES * FarRing.PATCHES / 4) wrong++;
        }
        return wrong;
    }

    /** The drawn ground (two triangles a cell) of one ring at a place, NaN outside. */
    private static double drawn(FarRing r, double x, double z) {
        double u = (x - r.x0()) / r.cell, v = (z - r.z0()) / r.cell;
        if (u < 0 || v < 0 || u > FarRing.CELLS || v > FarRing.CELLS) return Double.NaN;
        int j = Math.min(FarRing.CELLS - 1, (int) u), i = Math.min(FarRing.CELLS - 1, (int) v), k = i * N + j;
        u -= j;
        v -= i;
        double a = r.height[k], b = r.height[k + 1], c = r.height[k + N], d = r.height[k + N + 1];
        return u + v <= 1 ? a + u * (b - a) + v * (c - a) : d + (1 - u) * (c - d) + (1 - v) * (b - d);
    }
}
