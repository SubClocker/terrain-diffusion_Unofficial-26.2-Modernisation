package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/** Made-up ground for castles: a spur, a hilltop, a ridge, a crag and a river bend, with the unevenness of real ground, and the site on it. */
public final class CastleGrounds {
    static {
        com.github.xandergos.terraindiffusionmc.village.building.WarmthCheck.tags();   // without them doors, stairs and boards would not be known as such, and a check would see another castle than the game
    }

    private CastleGrounds() {
    }

    /** A piece of made-up land with whatever is drawn on it. */
    public static final class Land implements BlockSink {
        public final Castles.Place place;
        final long seed;
        final int cx, cz, size;
        final double turn;
        public final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<BlockState> m = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>(1 << 16);
        public final List<String> beings = new ArrayList<>();
        /** Only this chunk is drawn, when set. */
        public int chunkX = Integer.MIN_VALUE, chunkZ;
        private static final int R = 300;
        private final short[] heights = new short[4 * R * R];
        public static final int WATER = 66;

        private java.util.function.IntBinaryOperator given;

        /** Ground from elsewhere, for instance recorded in the game. */
        public Land(Castles.Place place, long seed, int size, int cx, int cz, java.util.function.IntBinaryOperator ground) {
            this(place, seed, size, cx, cz);
            given = ground;
        }

        public Land(Castles.Place place, long seed, int size, int cx, int cz) {
            this.place = place;
            this.seed = seed;
            this.size = size;
            this.cx = cx;
            this.cz = cz;
            this.turn = 2 * Math.PI * u(1);
        }

        double u(int n) { return SettlementIndex.unit(SettlementIndex.mix(seed, 77, n)); }

        private double soft(double x, double z, double w, int n) {
            double a = x / w, b = z / w;
            int i = (int) Math.floor(a), j = (int) Math.floor(b);
            double p = a - i, q = b - j;
            p = p * p * (3 - 2 * p);
            q = q * q * (3 - 2 * q);
            return (v(i, j, n) * (1 - p) + v(i + 1, j, n) * p) * (1 - q) + (v(i, j + 1, n) * (1 - p) + v(i + 1, j + 1, n) * p) * q - 0.5;
        }

        private double v(int i, int j, int n) { return SettlementIndex.unit(SettlementIndex.mix(seed + n, i, j)); }

        private static double ramp(double x, double a, double b) { double t = Math.max(0, Math.min(1, (x - a) / (b - a))); return t * t * (3 - 2 * t); }

        /** Walking level of the bare ground. */
        public int g(int x, int z) {
            if (given != null) return given.applyAsInt(x, z);
            int a = x - cx + R, b = z - cz + R;
            if (a < 0 || b < 0 || a >= 2 * R || b >= 2 * R) return (int) Math.round(height(x - cx, z - cz));
            int i = b * 2 * R + a;
            return heights[i] != 0 ? heights[i] : (heights[i] = (short) Math.round(height(x - cx, z - cz)));
        }

        /** Angle of the side where one comes on level ground, in the land's frame turned by {@link #turn}. */
        private double height(double x, double z) {
            double c = Math.cos(turn), s = Math.sin(turn), a = x * c + z * s, b = -x * s + z * c;   // a runs out of the neck, b across
            double n = 7 * soft(x, z, 23, 1) + 2.4 * soft(x, z, 9, 2), wide = 14 + 9 * size;
            return switch (place) {
                case SPUR -> {   // a tongue of high ground that ends at a = -wide
                    double half = wide * (0.75 + 0.35 * ramp(a, -wide, 2.5 * wide)) + 6 * soft(a, 5, 31, 3) + 8 * ramp(a, wide, 4 * wide) * 3;
                    double out = Math.max(Math.abs(b) - half, a < -wide * 0.4 ? Math.hypot(Math.max(0, -a - wide * 0.4) * 1.05, b) - half : -99);
                    yield 118 + 0.06 * a + n * 0.55 - 46 * ramp(out, -4, 62) - (out > 0 ? Math.min(6, out * 0.5) : 0);
                }
                case HILLTOP -> {   // steep on three sides, gentler where one comes up
                    double r = Math.hypot(a / 1.35, b), soft = r < 1 ? 0 : Math.max(0, (a / 1.35 * 0.76 + b * 0.64) / r), far = 75 + 70 * soft * soft;
                    yield 122 - 0.0055 * Math.min(r * r, 60 * r - 900) * 30 / wide * (1 - 0.6 * soft) - 30 * ramp(r, wide * 0.8, wide * 0.8 + far) + 0.7 * n;
                }
                case RIDGE -> 120 + 3.5 * Math.cos(a / (0.9 * wide)) - 44 * ramp(Math.abs(b + 7 * soft(a, 9, 45, 4)), wide * 0.42, wide * 0.42 + 58) + 0.5 * n - 0.02 * Math.abs(a);
                case CRAG -> { double r = Math.hypot(a, b) + 5 * soft(x, z, 17, 6); yield 104 + 22 * (1 - ramp(r, 11 + 4 * size, 27 + 5 * size)) - 18 * ramp(r, 30, 90) + 0.5 * n; }
                case WATER -> {   // level ground in a bend of a river
                    double r = Math.hypot(a - 25, b * 1.05), k = Math.abs(r - (wide + 42 + 6 * soft(a, b, 40, 7)));
                    yield a > 30 + wide ? 71 + 0.35 * n + 2 : 71 + 0.35 * n + 1.5 * (1 - ramp(Math.hypot(a, b), 10, wide + 12)) - 10 * (1 - ramp(k, 3, 16)) ;
                }
            };
        }

        public BlockState get(int x, int y, int z) {
            BlockState s = m.get(BlockPos.asLong(x, y, z));
            if (s != null) return s;
            int g = g(x, z);
            if (y >= g) return y < WATER && place == Castles.Place.WATER ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
            int fall = Math.max(Math.abs(g(x + 1, z) - g(x - 1, z)), Math.abs(g(x, z + 1) - g(x, z - 1)));
            if (fall > 2) return (soft(x, y * 2.0 + z, 5, 9) > 0.1 ? Blocks.ANDESITE : Blocks.STONE).defaultBlockState();
            return y < g - 1 ? Blocks.DIRT.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
        }

        public boolean writable(int x, int z) { return chunkX == Integer.MIN_VALUE || x >> 4 == chunkX && z >> 4 == chunkZ; }

        public void set(int x, int y, int z, BlockState s) { if (writable(x, z)) m.put(BlockPos.asLong(x, y, z), s); }

        public int surface(int x, int z) { return g(x, z); }

        public int waterSurface(int x, int z) { return given == null && place == Castles.Place.WATER && g(x, z) < WATER ? WATER : Integer.MIN_VALUE; }

        public int minY() { return 0; }

        public int maxY() { return 319; }

        public void spawnVillager(double x, double y, double z, String p) { beings.add("villager " + p + " " + x + " " + y + " " + z); }

        public void spawnAnimal(double x, double y, double z, String t) { beings.add(t + " " + x + " " + y + " " + z); }

        /** The finished ground as the planner gets it. */
        Terrain terrain(int r) {
            Terrain t = new Terrain(cx - r, cz - r, 2 * r, 2 * r);
            for (int z = 0; z < 2 * r; z++) for (int x = 0; x < 2 * r; x++) {
                int i = z * 2 * r + x, g = g(cx - r + x, cz - r + z);
                t.g[i] = (short) g;
                if (given == null && place == Castles.Place.WATER && g < WATER) t.wy[i] = WATER;
            }
            return t;
        }
    }

    /** The site a search would hand over for that land. */
    public static Castles.Site site(Land l, int size, int most, double wealth, Castles.Holder holder) {
        int[] area = {380, 1000, 3000, 7500};
        int r = (int) (Math.sqrt(area[most] / Math.PI) * 1.9) + 24, step = 4, n = 2 * r / step + 1;
        short[] y = new short[n * n];
        byte[] use = new byte[n * n];
        int top = l.g(l.cx, l.cz), drop = 4 + 3 * most;
        for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) {
            int x = l.cx - r + j * step + 2, z = l.cz - r + i * step + 2, g = l.g(x, z);
            double s = Math.max(Math.abs(l.g(x + 3, z) - l.g(x - 3, z)), Math.abs(l.g(x, z + 3) - l.g(x, z - 3))) / 6.0;
            y[i * n + j] = (short) g;
            use[i * n + j] = (byte) (l.waterSurface(x, z) != Integer.MIN_VALUE || s > 1.2 ? 0 : s > 0.7 || Math.abs(g - top) > drop ? 1 : 2);
        }
        Monasteries.Ground ground = new Monasteries.Ground(l.cx - r, l.cz - r, step, n, n, y, use);
        float neck = (float) (l.turn + (l.place == Castles.Place.HILLTOP ? 0.7 : 0));
        Castles.Castle c = new Castles.Castle(l.seed, l.cx, l.cz, size, wealth, holder, null, SettlementIndex.mix(l.seed, 5, 5));
        int road = r + 40, rx = l.cx + (int) (road * Math.cos(neck)), rz = l.cz + (int) (road * Math.sin(neck));
        return new Castles.Site(c, l.place, Castles.Watch.ROAD, l.cx, l.cz, top, size, most, r + 50, ground, neck + (float) Math.PI, neck, 20, 0, Monasteries.Water.NONE, 0, 0, 0, 0, 0,
                new Monasteries.Road(rx, rz, l.g(rx, rz), neck, true), 11, 0.8f, 400);
    }

    /** The plan of a site as the world would make it. */
    static CastlePlan plan(Land l, Castles.Site s, Palette pal) { return CastlePlan.of(s, pal, l.terrain(CastleStand.window(s)), CAUGHT); }

    /** What was drawn and not taken since something in it cannot be reached: the plan looks for that itself. */
    static final List<String> CAUGHT = new ArrayList<>();

    /** Processor time (ns) of the chunk that took longest to draw. */
    static long slowest;

    /** Draws a plan chunk by chunk, in one order or another. */
    static void chunks(Land l, Castles.Site s, CastlePlan p, boolean odd) {
        int r = CastleStand.window(s), x0 = l.cx - r >> 4, z0 = l.cz - r >> 4, n = (2 * r >> 4) + 2;
        for (int i = 0; i < n * n; i++) {
            int k = odd ? (int) ((i * 7919L + 13) % (n * n)) : i;   // 7919 is prime and larger than any n
            l.chunkX = x0 + k % n;
            l.chunkZ = z0 + k / n;
            long a = java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
            p.draw(l, l.chunkX, l.chunkZ);
            slowest = Math.max(slowest, java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime() - a);
        }
        l.chunkX = Integer.MIN_VALUE;
    }

    public interface Within { boolean test(int x, int z); }

    /** What lies within the walls of the castle that {@link #draw} drew last. */
    public static Within last;

    /** For tools of other packages: plans a castle, draws all of it onto the land and tells about it; null where none fits. {@code gate}: 4 or 8 numbers to fill in. */
    public static String draw(Land l, Castles.Site s, Palette pal, int[] gate) {
        CastlePlan p = plan(l, s, pal);
        if (p == null) return null;
        chunks(l, s, p, false);
        last = p::yard;
        CastlePlan.Gate g = p.gate();
        gate[0] = g.x(); gate[1] = g.z(); gate[2] = g.y(); gate[3] = g.out().get2DDataValue();
        if (gate.length > 7) {   // the middle of the walls, how far they reach, and how far behind the gate the yard begins
            int ax = Integer.MAX_VALUE, az = ax, bx = Integer.MIN_VALUE, bz = bx, r = s.radius() + 56;
            for (int z = l.cz - r; z < l.cz + r; z++) for (int x = l.cx - r; x < l.cx + r; x++) if (p.walled(x, z)) { ax = Math.min(ax, x); az = Math.min(az, z); bx = Math.max(bx, x); bz = Math.max(bz, z); }
            gate[4] = (ax + bx) / 2; gate[5] = (az + bz) / 2; gate[6] = Math.max(bx - ax, bz - az) / 2;
            for (int k = 0; k < 60 && !p.yard(g.x() - k * g.out().getStepX(), g.z() - k * g.out().getStepZ()); k++) gate[7] = k + 7;
        }
        return p.about() + (g.end() == null ? " NO WAY" : " way to " + g.end()[0] + " " + g.end()[1] + " " + g.end()[2]);
    }
}
