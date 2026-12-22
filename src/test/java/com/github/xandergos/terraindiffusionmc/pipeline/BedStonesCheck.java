package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.Random;

/**
 * Self-checking test of the large stones of river beds (run its main). On flat beds of one grain size: the stones cover
 * the share of the bed the grain size distribution gives them, none stands as a pillar, and chunks laid one by one
 * have the same stones as the whole laid at once.
 */
public class BedStonesCheck {
    private static final int N = 512;
    private static final long SEED = 20260101L;
    private static int fails;

    private static void ok(boolean good, String what) {
        System.out.println((good ? "ok    " : "FAIL  ") + what);
        if (!good) fails++;
    }

    private static BedStones.Land flat(float d50, float lag, float rise) {
        return new BedStones.Land() {
            @Override
            public int ground(int x, int z) {
                return 0;
            }

            @Override
            public boolean water(int x, int z) {
                return true;
            }

            @Override
            public float d50(int x, int z) {
                return d50;
            }

            @Override
            public double angle(int x, int z) {
                return 0.4;
            }

            @Override
            public float lag(int x, int z) {
                return lag;
            }

            @Override
            public float rise(int x, int z) {
                return rise;
            }
        };
    }

    public static void main(String[] args) {
        // the stones drawn lie on the area the distribution gives them
        Random r = new Random(5);
        for (double d : new double[] {0.5, 1, 1.5}) {
            double area = 0;
            int n = 200000;
            for (int k = 0; k < n; k++) {
                double b = BedStones.draw(d, 3, r.nextDouble());
                area += Math.PI / 4 * BedStones.LONG * b * b;
            }
            double got = area / n * BedStones.density(d, 3), want = BedStones.share(d, 3);
            ok(Math.abs(got / want - 1) < 0.02, String.format("D50 %.1f m: number x mean area %.4f, share of the bed %.4f", d, got, want));
        }
        for (float bm : new float[] {3.75f, 7.5f, 15f}) {
            for (float d : new float[] {0.5f, 1f, 1.5f}) {
                for (float lag : new float[] {0f, 0.15f}) check(bm, d, lag);
            }
        }
        // in a rapid drawn 4 blocks deep, on heaps 3.6 blocks high
        for (float bm : new float[] {1.875f, 3.75f}) rapid(bm, 4f, 0.4f);
        asked();
        System.exit(fails == 0 ? 0 : 1);
    }

    /** How far outside a chunk the land is asked for, on dry banks and in the water: what the feature has to read round it. */
    private static void asked() {
        for (boolean wet : new boolean[] {false, true}) {
            int[] far = {0};
            for (int cz = 0; cz < N; cz += 16) {
                for (int cx = 0; cx < N; cx += 16) {
                    int x0 = cx, z0 = cz;
                    BedStones.Land flat = flat(1f, 0.4f, 0f), land = new BedStones.Land() {
                        void ask(int x, int z) {
                            far[0] = Math.max(far[0], Math.max(Math.max(x0 - x, x - x0 - 15), Math.max(z0 - z, z - z0 - 15)));
                        }

                        @Override
                        public int ground(int x, int z) {
                            ask(x, z);
                            return flat.ground(x, z);
                        }

                        @Override
                        public boolean water(int x, int z) {
                            ask(x, z);
                            return wet;
                        }

                        @Override
                        public float d50(int x, int z) {
                            ask(x, z);
                            return flat.d50(x, z);
                        }

                        @Override
                        public double angle(int x, int z) {
                            ask(x, z);
                            return flat.angle(x, z);
                        }

                        @Override
                        public float lag(int x, int z) {
                            ask(x, z);
                            return flat.lag(x, z);
                        }
                    };
                    BedStones.lay(land, cx - 1, cz - 1, 18, 1.875f, SEED);
                }
            }
            ok(far[0] <= BedStones.REACH + 1, String.format("%s: land asked for up to %d columns outside the chunk (known: %d)",
                    wet ? "water" : "bank", far[0], BedStones.REACH + 1));
        }
    }

    private static void check(float bm, float d50, float lag) {
        BedStones.Land land = flat(d50, lag, 0f);
        BedStones.Field all = BedStones.lay(land, -1, -1, N + 2, bm, SEED);
        int covered = 0, seams = 0, pillars = 0;
        float high = 0f;
        for (int cz = 0; cz < N; cz += 16) {
            for (int cx = 0; cx < N; cx += 16) {
                BedStones.Field f = BedStones.lay(land, cx - 1, cz - 1, 18, bm, SEED);
                for (int z = cz; z < cz + 16; z++) {
                    for (int x = cx; x < cx + 16; x++) {
                        float a = f == null ? Float.NEGATIVE_INFINITY : f.at(x, z), b = all == null ? Float.NEGATIVE_INFINITY : all.at(x, z);
                        if (a != b) seams++;
                        if (a == Float.NEGATIVE_INFINITY) continue;
                        float h = f.top(x, z) - 1f, side = 0f;
                        if (h >= 0.25f) covered++;
                        high = Math.max(high, h);
                        for (int q = 0; q < 4; q++) side = Math.max(side, f.at(x + (q == 0 ? 1 : q == 1 ? -1 : 0), z + (q == 2 ? 1 : q == 3 ? -1 : 0)) - 1f);
                        if (h - side > 1.001f) pillars++;
                    }
                }
            }
        }
        double got = (double) covered / N / N, most = BedStones.share(d50, BedStones.LEAST * bm) + (lag > 0 ? lag * BedStones.share(BedStones.LAG_D50, BedStones.LEAST * bm) : 0);
        ok(seams == 0 && pillars == 0 && got <= 1.3 * most + 5e-4 && high < 2.2f, String.format(
                "%.2f m a block, D50 %.1f m, lag %.2f: %.2f %% of the columns (stones that large: %.2f %% of the bed), highest %.2f blocks, seams %d, pillars %d",
                bm, d50, lag, 100 * got, 100 * most, high, seams, pillars));
    }

    /** Boulders on heaps in a rapid: the same from every chunk, and out of the water only as far as in water a tenth as deep. */
    private static void rapid(float bm, float deep, float lag) {
        BedStones.Land land = flat(0.4f, lag, 0.9f * deep);
        BedStones.Field all = BedStones.lay(land, -1, -1, N + 2, bm, SEED);
        int seams = 0, out = 0, heaps = 0;
        float high = 0f;
        for (int cz = 0; cz < N; cz += 16) {
            for (int cx = 0; cx < N; cx += 16) {
                BedStones.Field f = BedStones.lay(land, cx - 1, cz - 1, 18, bm, SEED);
                for (int z = cz; z < cz + 16; z++) {
                    for (int x = cx; x < cx + 16; x++) {
                        float a = f == null ? Float.NEGATIVE_INFINITY : f.at(x, z);
                        if (a != all.at(x, z)) seams++;
                        if (a == Float.NEGATIVE_INFINITY) continue;
                        if (f.top(x, z) - 1f > 0.25f) heaps++;
                        float over = f.top(x, z) - 1f - deep;
                        if (over > 0f) out++;
                        high = Math.max(high, over);
                    }
                }
            }
        }
        // the largest stone stands (1 - SUNK) SHORT b out of its bed, a tenth of the drawn depth under the water
        float most = (1f - BedStones.SUNK) * BedStones.SHORT * BedStones.MOST - 0.1f * deep;
        ok(seams == 0 && out > 0 && high <= most + 0.01f, String.format(
                "rapid, %.2f m a block: %.1f %% of the columns raised, %.2f %% out of the water, highest %.2f blocks over it (at most %.2f), seams %d",
                bm, 100.0 * heaps / N / N, 100.0 * out / N / N, high, most, seams));
    }
}
