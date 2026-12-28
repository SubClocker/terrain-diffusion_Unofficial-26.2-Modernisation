package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import java.util.ArrayList;
import java.util.List;

/**
 * The large stones of a river's bed: which stand out of it, how big each is and how they lie. Pure functions of the
 * world seed, the position and the bed of the terrain tile ({@link Riverbed}), in real sizes.
 *
 * <ul>
 *   <li><b>How many.</b> River gravel is close to log-normal in size, its D84 about twice its D50, so the spread of
 *       ln D is {@link #SIGMA} = 0.70. A pebble count (Wolman 1954) picks stones by the area they cover, so the share of
 *       the bed under stones of a size and more is the upper tail of that distribution ({@link #share}): with blocks of
 *       3.75 m and a D50 of 1.5 m, 9 % of it lies under stones of a block and more; with a D50 of 0.5 m, 0.2 %. The number
 *       of stones follows by dividing by each one's own area, which leaves a log-normal distribution again
 *       ({@link #density}). Stones smaller than about a block show in the bed's material only.</li>
 *   <li><b>Shape.</b> Each has its own size, drawn from that tail; its axes are as 1 : 0.8 : 0.55, the shape rivers and
 *       rock falls leave (Zingg 1935; Domokos and others 2020), so it is about half as high as it is long. It lies on its broad
 *       side with the long axis across the current, as stones rolled along a bed do (Johansson 1976), and a third of it
 *       is sunk in the bed. What stands out is less than half a stone's width high: only a stone larger than twice
 *       the water's depth reaches its surface.</li>
 *   <li><b>Clusters</b> (Brayshaw 1984): the largest stone stops others against its upstream side, and finer gravel
 *       settles in a tapering tail in its lee. Such clusters tend to the spacing at which they brake the flow most (Hassan
 *       and Reid 1990), reported as about twenty times their height: some eight to ten blocks for the stones of a block or
 *       two that a world of 3.75 m blocks can show ({@link #CELL}). A third of the stones lie alone.</li>
 *   <li><b>Lag.</b> Where glacial till or a cliff feeds the river it is left with stones its flow cannot move: in the rivers
 *       of glaciated shields the size and number of the boulders are those of the till, not of the flow
 *       (Mason and Polvi 2023), and blocks fallen from a hillside lie until they are worn down (Shobe, Tucker and
 *       Anderson 2016). They are larger than the bed's D84, twice its D50 ({@link #LAG_D50}).</li>
 * </ul>
 */
public final class BedStones {
    /** Standard deviation of ln D: ln 2 over 0.9945, the standard score of the 84th percentile. */
    static final double SIGMA = 0.697;
    /** Long and short axis over the middle one (1 : 0.8 : 0.55), and the share of the height sunk in the bed. */
    static final float LONG = 1.25f, SHORT = 0.6875f, SUNK = 1f / 3f;
    /** Plan area of a stone over the square of its middle axis. */
    private static final double AREA = Math.PI / 4 * LONG;
    /** The smallest stone laid (middle axis, blocks): it stands about a slab high. */
    public static final float LEAST = 0.8f;
    /** The largest stone laid (blocks), so that a cluster stays within {@link #REACH} of its middle. */
    static final float MOST = 4f;
    /** Clusters: one to every square of so many blocks. */
    public static final int CELL = 8;
    /** How far (blocks) from the middle of its cluster any part of it may lie. */
    public static final int REACH = 6;
    /** Median size (m) of the boulders in a till or below a cliff that a river cannot carry off. */
    static final float LAG_D50 = 1.2f;
    private static final int MAX_N = 24;
    /** Slope of the heap of stones a cluster lies on in a rapid (blocks per block). */
    private static final float HEAP_SLOPE = 1.2f;

    private BedStones() {
    }

    // ------------------------------------------------------------------
    // The distribution of sizes
    // ------------------------------------------------------------------

    /** Share of a bed of median grain {@code d50} that lies under stones of size {@code d} and more (same unit). */
    public static double share(double d50, double d) {
        return upper(Math.log(d / d50) / SIGMA);
    }

    /** Stones of size {@code d} (m) and more on a square metre of such a bed. */
    public static double density(double d50, double d) {
        double mu = Math.log(d50), s2 = SIGMA * SIGMA;
        return Math.exp(2 * s2 - 2 * mu) / AREA * upper((Math.log(d) - mu + 2 * s2) / SIGMA);
    }

    /** The size (m) of one of the stones of {@code least} (m) and more, drawn by {@code u} (0 to 1). */
    static double draw(double d50, double least, double u) {
        double m = Math.log(d50) - 2 * SIGMA * SIGMA, z = (Math.log(least) - m) / SIGMA;
        return Math.max(least, Math.exp(m + SIGMA * score(upper(z) * Math.max(1e-6, 1 - u))));
    }

    /** Upper tail of the standard normal distribution (Abramowitz and Stegun 1964, 26.2.17). */
    static double upper(double z) {
        double x = Math.abs(z), t = 1 / (1 + 0.2316419 * x);
        double q = 0.3989422804 * Math.exp(-0.5 * x * x)
                * t * (0.319381530 + t * (-0.356563782 + t * (1.781477937 + t * (-1.821255978 + t * 1.330274429))));
        return z >= 0 ? q : 1 - q;
    }

    /** The standard score whose upper tail is {@code q} (Abramowitz and Stegun 1964, 26.2.23). */
    static double score(double q) {
        if (q > 0.5) return -score(1 - q);
        double t = Math.sqrt(-2 * Math.log(Math.max(q, 1e-300)));
        return t - (2.515517 + t * (0.802853 + t * 0.010328)) / (1 + t * (1.432788 + t * (0.189269 + t * 0.001308)));
    }

    /** The D50 (m) a bed code stands for. */
    public static float d50(int code) {
        return Riverbed.known(code) ? Math.min(Riverbed.D_MAX, (float) Math.pow(2, Riverbed.psi(code)) / 1000f) : 0f;
    }

    // ------------------------------------------------------------------
    // Laying them
    // ------------------------------------------------------------------

    /** What the stones need to know of the land. */
    public interface Land {
        /** Top solid block of the column. */
        int ground(int x, int z);

        /** Whether river water stands on the column. */
        boolean water(int x, int z);

        /** Median grain (m) of the river's bed at the column, or at the water beside it on a bank; 0 for none. */
        float d50(int x, int z);

        /** Direction of the current there, radians from +X towards +Z. */
        double angle(int x, int z);

        /** Share of the bed there under boulders of till or rock fall ({@link #LAG_D50}) that the river cannot move. */
        float lag(int x, int z);

        /**
         * How far (blocks) the bed has to come up for the water over it to be as deep as the real river's: a channel is drawn
         * several times deeper, so that it holds a block of water. 0 where stones lie on the bed as it is.
         */
        default float rise(int x, int z) {
            return 0f;
        }
    }

    /** A stone: its middle (block position), middle axis (blocks) and the direction of the current over it. */
    public static final class Stone {
        final double x, z;
        final float b, ux, uz;
        /** Top of the ground it lies on (block position of its surface). */
        final float base;
        /** A lag stone, of whatever rock the till or the cliff has. */
        public final boolean lag;
        /** Its own random number (0 to 1), for its rock. */
        public final float pick;
        /** How far (blocks) the heap of stones it lies on rises over the bed. */
        final float heap;

        Stone(double x, double z, float b, double angle, float base, boolean lag, float pick, float heap) {
            this.x = x;
            this.z = z;
            this.b = b;
            this.ux = (float) Math.cos(angle);
            this.uz = (float) Math.sin(angle);
            this.base = base;
            this.lag = lag;
            this.pick = pick;
            this.heap = heap;
        }

        /** The middle of the stone, whole blocks. */
        public int blockX() {
            return (int) Math.floor(x);
        }

        public int blockZ() {
            return (int) Math.floor(z);
        }

        /** The block of the bed it lies on. */
        public int blockY() {
            return (int) base - 1;
        }

        /** How high (blocks) it stands out of the bed at a point: a rounded block, its middle a sixth of its height above the bed. */
        float height(double px, double pz) {
            float dx = (float) (px - x), dz = (float) (pz - z);
            float v = (dx * ux + dz * uz) / (0.5f * b), u = (dz * ux - dx * uz) / (0.5f * LONG * b);
            float r2 = u * u + v * v;
            // (the heap under it falls off at about 50 degrees)
            if (r2 >= 1f) return heap <= 0f ? 0f : -HEAP_SLOPE * (1f - 1f / (float) Math.sqrt(r2)) * (float) Math.hypot(dx, dz);
            float c = 0.5f * SHORT * b;
            return c * (1f - 2f * SUNK) + c * (float) Math.sqrt(1f - r2 * (float) Math.sqrt(r2));
        }
    }

    /** The stones over a square of columns: how high each stands and which it is. */
    public static final class Field {
        public final int x0, z0, n;
        /** Top of the stone on each column (block position of its surface), {@link Float#NEGATIVE_INFINITY} for none. */
        public final float[] top;
        /** Index of that stone in {@link #stones}. */
        public final short[] of;
        /** Columns in the lee of a cluster, where finer gravel lies. */
        public final boolean[] lee;
        public final List<Stone> stones = new ArrayList<>();

        Field(int x0, int z0, int n) {
            this.x0 = x0;
            this.z0 = z0;
            this.n = n;
            top = new float[n * n];
            of = new short[n * n];
            lee = new boolean[n * n];
            java.util.Arrays.fill(top, Float.NEGATIVE_INFINITY);
        }

        /** Top of the stone on a column, no more than a block above the highest beside it, so none stands as a pillar. */
        public float top(int x, int z) {
            int k = (z - z0) * n + x - x0;
            float t = top[k], side = Math.max(Math.max(at(x - 1, z), at(x + 1, z)), Math.max(at(x, z - 1), at(x, z + 1)));
            return side == Float.NEGATIVE_INFINITY ? Math.min(t, stones.get(of[k]).base + 0.5f) : Math.min(t, side + 1f);
        }

        /** As laid, without that limit. */
        public float at(int x, int z) {
            return x < x0 || z < z0 || x >= x0 + n || z >= z0 + n ? Float.NEGATIVE_INFINITY : top[(z - z0) * n + x - x0];
        }

        /** Lays a stone of the cluster around (mx, mz). */
        private void lay(Stone s, int mx, int mz) {
            int id = stones.size();
            stones.add(s);
            float r = 0.5f * LONG * s.b + s.heap / HEAP_SLOPE;
            for (int z = Math.max(z0, (int) Math.floor(ExactPlaces.of(s.z - r))); z < Math.min(z0 + n, (int) Math.ceil(ExactPlaces.of(s.z + r))); z++) {
                for (int x = Math.max(x0, (int) Math.floor(ExactPlaces.of(s.x - r))); x < Math.min(x0 + n, (int) Math.ceil(ExactPlaces.of(s.x + r))); x++) {
                    // (a heap stays within reach of its middle)
                    if (s.heap > 0f && (x - mx) * (x - mx) + (z - mz) * (z - mz) > REACH * REACH) continue;
                    // the mean over the column
                    float h = 0f;
                    for (int q = 0; q < 9; q++) h += s.height(ExactPlaces.of(x, (q % 3 + 0.5f) / 3f), ExactPlaces.of(z, (q / 3 + 0.5f) / 3f));
                    h /= 9f;
                    int k = (z - z0) * n + x - x0;
                    if (h > 0.2f - s.heap && s.base + h > top[k]) {
                        top[k] = s.base + h;
                        of[k] = (short) id;
                    }
                }
            }
        }
    }

    /**
     * The stones of the {@code n} columns from (x0, z0) each way, or null where none lies. The land is asked within
     * {@link #REACH} of them, so the same stones come out from whichever side they are looked at.
     *
     * @param bm metres per block
     */
    public static Field lay(Land land, int x0, int z0, int n, float bm, long seed) {
        Field f = null;
        for (int gz = Math.floorDiv(z0 - REACH, CELL); gz <= Math.floorDiv(z0 + n - 1 + REACH, CELL); gz++) {
            for (int gx = Math.floorDiv(x0 - REACH, CELL); gx <= Math.floorDiv(x0 + n - 1 + REACH, CELL); gx++) {
                int x = gx * CELL + (int) (CELL * hash(seed, gx, gz, 101)), z = gz * CELL + (int) (CELL * hash(seed, gx, gz, 102));
                if (x < x0 - REACH || z < z0 - REACH || x >= x0 + n + REACH || z >= z0 + n + REACH) continue;
                float d50 = land.d50(x, z);
                if (d50 <= 0f) continue;
                float lag = land.lag(x, z), least = LEAST * bm, lagLeast = Math.max(least, 2f * d50), area = CELL * CELL * bm * bm;
                boolean wet = land.water(x, z);
                int a = count(area * density(d50, least), hash(seed, gx, gz, 103));
                int b = lag <= 0f ? 0 : count(area * lag * density(LAG_D50, lagLeast), hash(seed, gx, gz, 104));
                int m = Math.min(MAX_N, a + b);
                if (m == 0) continue;
                // their sizes, the largest first
                float[] size = new float[m];
                boolean[] old = new boolean[m];
                for (int k = 0; k < m; k++) {
                    old[k] = k < b;
                    float d = (float) Math.min(MOST, draw(old[k] ? LAG_D50 : d50, old[k] ? lagLeast : least, hash(seed, gx * 31 + k, gz, 105)) / bm);
                    int q = k;
                    for (; q > 0 && size[q - 1] < d; q--) {
                        size[q] = size[q - 1];
                        old[q] = old[q - 1];
                    }
                    old[q] = k < b;
                    size[q] = d;
                }
                if (f == null) f = new Field(x0, z0, n);
                cluster(f, land, seed, x, z, size, old, wet);
            }
        }
        return f;
    }

    private static void cluster(Field f, Land land, long seed, int x, int z, float[] size, boolean[] old, boolean wet) {
        double flow = land.angle(x, z);
        float ux = (float) Math.cos(flow), uz = (float) Math.sin(flow), big = size[0];
        float up = 0.5f * big;   // how far the cluster reaches upstream
        int stopped = 0;
        for (int k = 0; k < size.length; k++) {
            float b = size[k], along = 0f, across = 0f, h = hash(seed, x * 7 + k, z, 106), room = REACH - 0.5f * LONG * b;
            if (k > 0 && wet && (k % 3 != 0) && stopped < 5) {
                // stopped against the upstream side of the largest, each a little further up and to the other shoulder
                float side = (stopped % 2 == 0 ? 1f : -1f) * (0.12f + 0.3f * h) * LONG * big;
                along = -(up + 0.4f * b);
                across = side;
                if (stopped % 2 == 1) up += 0.75f * b;
                stopped++;
            } else if (k > 0) {
                // alone, beside the cluster or below it
                double turn = Math.PI * (1.55 * hash(seed, x * 7 + k, z, 107) - 0.775);
                float far = Math.min(room, 0.62f * LONG * big + b + (REACH - 1f) * h * h + 0.6f);
                along = far * (float) Math.cos(turn);
                across = far * (float) Math.sin(turn);
            }
            float len = (float) Math.hypot(along, across);
            if (len > room) {
                along *= room / len;
                across *= room / len;
            }
            double px = ExactPlaces.of(ExactPlaces.of(ExactPlaces.of(x, 0.5f) + ux * along) - uz * across);
            double pz = ExactPlaces.of(ExactPlaces.of(ExactPlaces.of(z, 0.5f) + uz * along) + ux * across);
            int cx = (int) Math.floor(px), cz = (int) Math.floor(pz);
            // (the land is known a little way round the columns only: a stone further off does not reach them)
            if (cx < f.x0 - REACH || cz < f.z0 - REACH || cx >= f.x0 + f.n + REACH || cz >= f.z0 + f.n + REACH) continue;
            if (wet && !land.water(cx, cz)) continue;
            double turn = flow + (hash(seed, x * 7 + k, z, 108) - 0.5) * 0.9;   // (about across the flow)
            float heap = wet ? land.rise(cx, cz) : 0f;
            f.lay(new Stone(px, pz, b, turn, land.ground(cx, cz) + 1f + heap, old[k], hash(seed, x * 7 + k, z, 109), heap), x, z);
        }
        if (!wet || big < 1f) return;
        // finer gravel in its lee, a tail tapering over two and a half widths
        float from = 0.4f * big, to = Math.min(REACH, from + 2.5f * big), half = 0.5f * LONG * big;
        for (int cz = Math.max(f.z0, z - REACH); cz <= Math.min(f.z0 + f.n - 1, z + REACH); cz++) {
            for (int cx = Math.max(f.x0, x - REACH); cx <= Math.min(f.x0 + f.n - 1, x + REACH); cx++) {
                float along = (cx - x) * ux + (cz - z) * uz, across = (cz - z) * ux - (cx - x) * uz;
                if (along < from || along > to) continue;
                if (Math.abs(across) <= half * (1f - 0.8f * (along - from) / (to - from)) + 0.2f) f.lee[(cz - f.z0) * f.n + cx - f.x0] = true;
            }
        }
    }

    /** A Poisson number of mean {@code m}, drawn by {@code u}. */
    static int count(double m, double u) {
        double p = Math.exp(-m), s = p;
        int k = 0;
        while (u > s && k < MAX_N) {
            p *= m / ++k;
            s += p;
        }
        return k;
    }

    static float hash(long seed, int x, int z, int salt) {
        long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL) ^ (salt * 0x165667B19E3779F9L);
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        h ^= h >>> 31;
        return (h >>> 40) / (float) (1L << 24);
    }
}
