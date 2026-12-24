package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.FileInputStream;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.GZIPInputStream;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Self-checking test of the footbridges (run its main with a game folder that holds the terrain models, only their settings are
 * read, and the files with the ground of real places that the game has written, if there are any).
 * Every kind over streams of every width, and every footbridge of a dozen made-up villages by small streams and of the places
 * given: it is walked from street to street without a jump and with head room, both ends stand on natural ground and lead to
 * streets with houses, the stream runs on under it, a boat passes where the stream has room for one, no field or garden is
 * crossed; and the same blocks come out whatever order the chunks are made in, and when the place is planned a second time.
 */
public final class FootbridgesCheck {
    private static int fails;

    private static void check(boolean ok, String what) {
        if (!ok) fails++;
        System.out.println((ok ? "PASS " : "FAIL ") + what);
    }

    // ================================================================================================= world

    /** Blocks on the ground of a {@link Terrain}; knows which chunk is being made. */
    private static final class World implements BlockSink {
        final Map<Long, BlockState> m = new HashMap<>();
        int cx, cz, outside;

        static Terrain at(int x, int z) {
            int n = Terrain.size();
            return Terrain.tile(Math.floorDiv(x, n) * n, Math.floorDiv(z, n) * n);
        }

        public boolean writable(int x, int z) {
            return x >> 4 == cx && z >> 4 == cz;
        }

        public BlockState get(int x, int y, int z) {
            if (!writable(x, z)) outside++;
            return see(x, y, z);
        }

        BlockState see(int x, int y, int z) {
            BlockState s = m.get(BlockPos.asLong(x, y, z));
            if (s != null) return s;
            Terrain t = at(x, z);
            int i = t.i(x, z), g = t.g[i];
            if (y < g) return (y < g - 1 ? Blocks.DIRT : t.wy[i] == Terrain.DRY ? Blocks.GRASS_BLOCK : Blocks.GRAVEL).defaultBlockState();
            return (t.wy[i] != Terrain.DRY && y < t.wy[i] ? Blocks.WATER : Blocks.AIR).defaultBlockState();
        }

        public void set(int x, int y, int z, BlockState s) {
            if (writable(x, z)) m.put(BlockPos.asLong(x, y, z), s);
        }

        public int surface(int x, int z) {
            return at(x, z).ground(x, z);
        }

        public int waterSurface(int x, int z) {
            Terrain t = at(x, z);
            int w = t.wy[t.i(x, z)];
            return w == Terrain.DRY ? Integer.MIN_VALUE : w;
        }

        public int minY() {
            return -1024;
        }

        public int maxY() {
            return 1000;
        }

        public void spawnVillager(double x, double y, double z, String profession) {
        }

        /** Where feet rest in a quarter of a column (half blocks x2, z2) near a height, NaN where nobody can stand there. */
        double stand(int x2, int z2, double near) {
            double best = Double.NaN;
            for (int y = (int) Math.floor(near) - 3; y <= near + 2; y++) {
                double top = top(x2, y, z2, true);
                if (Double.isNaN(top) || !clear(x2, z2, top) || !Double.isNaN(best) && Math.abs(top - near) >= Math.abs(best - near)) continue;
                best = top;
            }
            return best;
        }

        /** The upper or lower side of what is solid in a quarter of a block. */
        private double top(int x2, int y, int z2, boolean upper) {
            VoxelShape s = shape(x2 >> 1, y, z2 >> 1);
            if (s.isEmpty()) return Double.NaN;
            double r = Double.NaN, u = (x2 & 1) * 0.5 + 0.25, v = (z2 & 1) * 0.5 + 0.25;
            for (AABB b : s.toAabbs()) if (b.minX < u + 0.2 && b.maxX > u - 0.2 && b.minZ < v + 0.2 && b.maxZ > v - 0.2) r = upper ? Math.max(Double.isNaN(r) ? -9 : r, b.maxY) : Math.min(Double.isNaN(r) ? 9 : r, b.minY);
            return y + r;
        }

        /** Whether a body has room with its feet at a height. */
        boolean room(double x, double z, double feet) {
            for (int c = (int) Math.floor(z - BODY); c < z + BODY; c++)
                for (int a = (int) Math.floor(x - BODY); a < x + BODY; a++)
                    for (int b = (int) Math.floor(feet) - 1; b < feet + TALL; b++)   // fences reach half a block over their own
                        for (AABB q : boxes(a, b, c)) if (beside(q, x - a, z - c) && b + q.maxY > feet + 1e-6 && b + q.minY < feet + TALL - 1e-6) return false;
            return true;
        }

        /** What a body comes to rest on, no higher than {@code most}; NaN where there is nothing within three blocks. */
        double rest(double x, double z, double most) {
            double r = Double.NaN;
            for (int c = (int) Math.floor(z - BODY); c < z + BODY; c++)
                for (int a = (int) Math.floor(x - BODY); a < x + BODY; a++)
                    for (int b = (int) Math.floor(most) - 3; b <= most; b++)
                        for (AABB q : boxes(a, b, c)) if (beside(q, x - a, z - c) && b + q.maxY <= most + 1e-6 && !(b + q.maxY <= r)) r = b + q.maxY;
            return r;
        }

        private static boolean beside(AABB q, double x, double z) {
            return q.minX < x + BODY - 1e-6 && q.maxX > x - BODY + 1e-6 && q.minZ < z + BODY - 1e-6 && q.maxZ > z - BODY + 1e-6;
        }

        private static final Map<BlockState, List<AABB>> BOXES = new HashMap<>();

        private List<AABB> boxes(int x, int y, int z) {
            return BOXES.computeIfAbsent(see(x, y, z), s -> s.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs());
        }

        VoxelShape shape(int x, int y, int z) {
            return see(x, y, z).getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        }

        private boolean clear(int x2, int z2, double feet) {
            for (int y = (int) Math.floor(feet); y < feet + 1.8; y++) {
                double top = top(x2, y, z2, true);
                if (!Double.isNaN(top) && top > feet + 1e-6 && top(x2, y, z2, false) < feet + 1.8) return false;
            }
            return true;
        }
    }

    // ================================================================================================= one footbridge

    /** A way over a stream as it is drawn: its line, and what one asks of the ground round it. */
    private record Over(double[] x, double[] z, double[] y, Set<Long> deck) {
        static long key(int x, int z) {
            return (long) x << 32 | z & 0xFFFFFFFFL;
        }
    }

    /** What is wrong with a footbridge, one word each. */
    private static Set<String> faults(World w, Over o) {
        Set<String> bad = new TreeSet<>();
        // on foot from path to path, there and back
        int n = o.x.length;
        walk(w, o, 0, n - 1, "there", bad);
        walk(w, o, n - 1, 0, "back", bad);

        // both ends of the deck on natural ground
        int first = -1, last = -1;
        for (int i = 0; i < n; i++)
            if (o.deck.contains(Over.key((int) Math.floor(o.x[i]), (int) Math.floor(o.z[i])))) {
                if (first < 0) first = i;
                last = i;
            }
        if (first < 1 || last > n - 2) bad.add("no path to an end");
        else for (int i : new int[]{first - 1, last + 1}) {
            int x = (int) Math.floor(o.x[i]), z = (int) Math.floor(o.z[i]);
            Terrain t = World.at(x, z);
            double h = w.stand((int) Math.floor(2 * o.x[i]), (int) Math.floor(2 * o.z[i]), o.y[i]);
            if (t.wy[t.i(x, z)] != Terrain.DRY) bad.add("ends in the water");
            if (Double.isNaN(h) || Math.abs(h - t.ground(x, z)) > 1.01) bad.add("ends off the ground");
            for (int y = t.ground(x, z) - 3; y < t.ground(x, z) - 1; y++) if (w.shape(x, y, z).isEmpty()) bad.add("hollow under an end");
        }

        // no crops under foot
        for (int i = 0; i < n; i++)
            for (int y = (int) Math.floor(o.y[i]) - 2; y <= o.y[i] + 1; y++) {
                var b = w.see((int) Math.floor(o.x[i]), y, (int) Math.floor(o.z[i])).getBlock();
                if (b instanceof FarmlandBlock || b instanceof CropBlock) bad.add("through a field");
            }

        water(w, o, bad);
        return bad;
    }

    /** Half the breadth of a villager and of a player, the height of the taller of them, and what both climb without a jump. */
    private static final double BODY = 0.3, TALL = 1.95, STEP = 0.6;

    /**
     * Walks with a whole body from one end of a line to the other as villagers do, straight from the middle of one column to
     * the middle of the next, no more than two columns beside the line; never through a block, up or down more than a step, or
     * through water.
     */
    private static void walk(World w, Over o, int from, int to, String way, Set<String> bad) {
        int x0 = 4 * (int) Math.floor(o.x[from]) + 2, z0 = 4 * (int) Math.floor(o.z[from]) + 2, x1 = 4 * (int) Math.floor(o.x[to]) + 2, z1 = 4 * (int) Math.floor(o.z[to]) + 2;
        double h0 = w.rest(x0 / 4.0, z0 / 4.0, o.y[from] + STEP);
        if (Double.isNaN(h0) || !w.room(x0 / 4.0, z0 / 4.0, h0)) {
            bad.add("blocked end, " + way);
            return;
        }
        Set<List<Integer>> seen = new HashSet<>();
        Set<Long> been = new HashSet<>();
        ArrayDeque<double[]> q = new ArrayDeque<>();
        q.add(new double[]{x0, z0, h0});
        seen.add(List.of(x0, z0, (int) Math.round(16 * h0)));
        while (!q.isEmpty()) {
            double[] c = q.poll();
            been.add(Over.key((int) Math.floor(c[0] / 4), (int) Math.floor(c[1] / 4)));
            if (c[0] == x1 && c[1] == z1) return;
            for (int d = 0; d < 4; d++) {
                int x = (int) c[0] + (d == 0 ? 1 : d == 1 ? -1 : 0), z = (int) c[1] + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if ((x & 3) != 2 && (z & 3) != 2 || off(o, x >> 2, z >> 2) > 1.6) continue;
                double y = w.rest(x / 4.0, z / 4.0, c[2] + STEP), top = Math.max(y, c[2]);
                if (Double.isNaN(y) || y < c[2] - STEP - 1e-6 || !w.see(x >> 2, (int) Math.floor(y + 0.6), z >> 2).getFluidState().isEmpty()) continue;
                if (!w.room(c[0] / 4, c[1] / 4, top) || !w.room(x / 4.0, z / 4.0, top) || !w.room(x / 4.0, z / 4.0, y)) continue;
                if (seen.add(List.of(x, z, (int) Math.round(16 * y)))) q.add(new double[]{x, z, y});
            }
        }
        int i = from, by = Integer.signum(to - from);
        while (i != to && been.contains(Over.key((int) Math.floor(o.x[i]), (int) Math.floor(o.z[i])))) i += by;
        bad.add("cannot be walked " + way + " at " + (int) Math.floor(o.x[i]) + " " + o.y[i] + " " + (int) Math.floor(o.z[i]) + ", point " + i + " of " + o.x.length);
    }

    private static double off(Over o, int x, int z) {
        double best = 1e9;
        for (int i = 0; i < o.x.length; i++) best = Math.min(best, Math.max(Math.abs(o.x[i] - x - 0.5), Math.abs(o.z[i] - z - 0.5)));
        return best;
    }

    /** The stream is as joined up as it was, at most half of the water under the deck gives way to posts, and boats pass where it is wide. */
    private static void water(World w, Over o, Set<String> bad) {
        int x0 = Integer.MAX_VALUE, z0 = x0, x1 = Integer.MIN_VALUE, z1 = x1;
        for (long k : o.deck) {
            x0 = Math.min(x0, (int) (k >> 32));
            x1 = Math.max(x1, (int) (k >> 32));
            z0 = Math.min(z0, (int) k);
            z1 = Math.max(z1, (int) k);
        }
        x0 -= 5;
        z0 -= 5;
        x1 += 5;
        z1 += 5;
        Set<Long> before = new HashSet<>(), after = new HashSet<>();
        int under = 0, shut = 0;
        for (int z = z0; z <= z1; z++)
            for (int x = x0; x <= x1; x++) {
                Terrain t = World.at(x, z);
                int wl = t.wy[t.i(x, z)];
                if (wl == Terrain.DRY) continue;
                before.add(Over.key(x, z));
                boolean runs = w.see(x, wl - 1, z).getFluidState().isSource();
                if (runs) after.add(Over.key(x, z));
                if (o.deck.contains(Over.key(x, z))) {
                    under++;
                    if (!runs) shut++;
                } else if (!runs) shut += 100;
            }
        if (under == 0) bad.add("not over water");
        if (shut > (under + 1) / 2) bad.add("water filled");
        if (pools(before) < pools(after)) bad.add("a dam");

        // the middle of the stream along the deck: two columns side by side with room for a boat
        int n = o.x.length, a = -1, b = -1;
        for (int i = 0; i < n; i++) if (before.contains(Over.key((int) Math.floor(o.x[i]), (int) Math.floor(o.z[i]))) && o.deck.contains(Over.key((int) Math.floor(o.x[i]), (int) Math.floor(o.z[i])))) {
            if (a < 0) a = i;
            b = i;
        }
        if (a < 0) return;
        boolean ax = Math.abs(o.x[b] - o.x[a]) >= Math.abs(o.z[b] - o.z[a]) && (b > a || Math.abs(o.x[Math.min(n - 1, b + 1)] - o.x[a]) > 0.5);
        int m = (a + b) / 2, mx = (int) Math.floor(o.x[m]), mz = (int) Math.floor(o.z[m]), across = 1;
        for (int d = -1; d <= 1; d += 2) for (int q = 1; q <= 12 && wet(ax ? mx : mx + d * q, ax ? mz + d * q : mz); q++) across++;
        if (Math.min(across, b - a + 1) < 3) return;
        boolean room = false;
        for (int i = a; i < b && !room; i++) {
            room = true;
            for (int c = i; c <= i + 1; c++)
                for (int r = -1; r <= 1; r++) {
                    int x = (int) Math.floor(o.x[c]) + (ax ? 0 : r), z = (int) Math.floor(o.z[c]) + (ax ? r : 0);
                    if (!o.deck.contains(Over.key(x, z)) && r != 0) continue;
                    Terrain t = World.at(x, z);
                    int wl = t.wy[t.i(x, z)];
                    if (wl == Terrain.DRY) continue;
                    VoxelShape s = w.shape(x, wl, z);
                    if (!s.isEmpty() && s.min(Direction.Axis.Y) < 0.5 || !w.see(x, wl - 1, z).getFluidState().isSource()) room = false;
                }
        }
        if (!room) bad.add("no room for a boat");
    }

    private static boolean wet(int x, int z) {
        Terrain t = World.at(x, z);
        return t.wy[t.i(x, z)] != Terrain.DRY;
    }

    private static int pools(Set<Long> all) {
        Set<Long> left = new HashSet<>(all);
        int n = 0;
        while (!left.isEmpty()) {
            n++;
            ArrayDeque<Long> q = new ArrayDeque<>();
            long s = left.iterator().next();
            left.remove(s);
            q.add(s);
            while (!q.isEmpty()) {
                long k = q.poll();
                int x = (int) (k >> 32), z = (int) k;
                for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) if (left.remove(Over.key(x + dx, z + dz))) q.add(Over.key(x + dx, z + dz));
            }
        }
        return n;
    }

    // ================================================================================================= kinds

    private static Palette palette(Tradition t) {
        return switch (t) {
            case COAST, INLAND -> new Palette("oak", "stone_bricks", false, false, false, com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.values()[0], t);
            case STEPPE -> new Palette("birch", "cobblestone", true, false, false, com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.values()[0], t);
            case DESERT -> new Palette("acacia", "sandstone", true, false, false, com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.values()[0], t);
            case SAVANNA -> new Palette("acacia", "mud_bricks", true, false, false, com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.values()[0], t);
            case TROPICS -> new Palette("jungle", "stone_bricks", false, false, false, com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.values()[0], t);
            default -> new Palette("spruce", "cobblestone", false, true, true, com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.values()[0], t);
        };
    }

    /** The walk itself is tried first: it must notice a wall across the way, a post in a gap, a whole block to climb and a low beam. */
    private static void walker() {
        Terrain.Source was = Terrain.source;
        Terrain.source = (tx, tz, n) -> {
            Terrain t = new Terrain(tx, tz, n, n);
            Arrays.fill(t.g, (short) 60);
            return t;
        };
        Terrain.clear();
        String[] what = {"open ground", "a half slab", "a gap one block wide", "a wall across", "a post in the gap", "a whole block", "a beam at the height of the head"};
        List<String> wrong = new ArrayList<>();
        for (int k = 0; k < what.length; k++) {
            World w = new World();
            w.cx = w.cz = 6;
            for (int z = 97; z <= 111; z++) {
                BlockState s = switch (k) {
                    case 1 -> Blocks.STONE_SLAB.defaultBlockState();
                    case 2 -> z == 104 ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState();
                    case 3 -> Blocks.COBBLESTONE_WALL.defaultBlockState().setValue(WallBlock.UP, true);
                    case 4 -> z == 104 ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState();
                    case 5 -> Blocks.STONE.defaultBlockState();
                    default -> Blocks.AIR.defaultBlockState();
                };
                w.set(104, 60, z, s);
                if (k == 2 || k == 3 || k == 4) w.set(104, 61, z, s);
                if (k == 6) w.set(104, 61, z, Blocks.STONE_SLAB.defaultBlockState());
            }
            // a quarter of a block is left on either side of the post
            if (k == 4) for (int y = 60; y <= 61; y++) w.set(104, y, 104, Blocks.COBBLESTONE_WALL.defaultBlockState().setValue(WallBlock.UP, true));
            double[] x = new double[9], z = new double[9], y = new double[9];
            for (int i = 0; i < 9; i++) {
                x[i] = 100.5 + i;
                z[i] = 104.5;
                y[i] = 60;
            }
            for (int way = 0; way < 2; way++) {
                Set<String> bad = new TreeSet<>();
                walk(w, new Over(x, z, y, Set.of()), way == 0 ? 0 : 8, way == 0 ? 8 : 0, "", bad);
                if (bad.isEmpty() != k < 3) wrong.add(what[k] + (way == 0 ? " there" : " back"));
            }
        }
        Terrain.source = was;
        Terrain.clear();
        check(wrong.isEmpty(), "the walk passes where a villager can and stops where he cannot " + wrong);
    }

    /** Every kind over straight streams of one to ten blocks, both ways round, with low, high and uneven banks. */
    private static void kinds() {
        Terrain.Source was = Terrain.source;
        Map<Footbridges.Kind, Integer> built = new TreeMap<>();
        Map<String, String> bad = new TreeMap<>();
        for (Footbridges.Kind k : Footbridges.Kind.values())
            for (int span = 1; span <= 10; span++)
                for (int form = 0; form < 12; form++) {
                    boolean ax = form % 2 == 0;
                    int left = form / 2 % 3, right = form / 2 % 3 == 2 ? 0 : left + form / 6, cut = k == Footbridges.Kind.ROPE ? 8 : 0, wl = -655, sp = span, deep = k == Footbridges.Kind.STONES ? 1 : 2;
                    Terrain.source = (tx, tz, n) -> {
                        Terrain t = new Terrain(tx, tz, n, n);
                        for (int i = 0; i < n * n; i++) {
                            int c = ax ? tx + i % n : tz + i / n;
                            boolean in = c >= 100 && c < 100 + sp;
                            t.g[i] = (short) (in ? wl - deep : wl + cut + (c < 100 ? left : right));
                            if (in) t.wy[i] = (short) wl;
                        }
                        return t;
                    };
                    Terrain.clear();
                    Terrain t = Terrain.box(60, 60, 100, 100);
                    for (int clear = 1; clear <= 2; clear++) {
                        Footbridges.Site s = Crossings.site(t, ax, 100, clear, 100);
                        Footbridges.Job job = new Footbridges.Job(palette(Tradition.values()[form % Tradition.values().length]), 0.15 + 0.07 * form, form % 3 == 0, clear == 2, 77L * form + span);
                        if (k == Footbridges.Kind.LOG && clear == 2 || k == Footbridges.Kind.STONES && (span != 2 || left > 1 || right > 1) || k == Footbridges.Kind.ROPE && span < 5) continue;
                        Footbridges f = Footbridges.fit(t, s, k, job);
                        if (f == null) continue;
                        Layout l = new Layout(t);
                        f.claim(l);
                        f.build(l.o);
                        World w = new World();
                        for (w.cx = 3; w.cx <= 10; w.cx++) for (w.cz = 3; w.cz <= 10; w.cz++) l.o.bake().draw(w, w.cx, w.cz);
                        int a = f.head(0) - 2, n = f.head(1) + 3 - a;
                        double[] x = new double[n], z = new double[n], y = new double[n];
                        Set<Long> deck = new HashSet<>();
                        for (int i = 0; i < n; i++) {
                            int c = a + i;
                            x[i] = ax ? c + 0.5 : 100.5;
                            z[i] = ax ? 100.5 : c + 0.5;
                            y[i] = c > f.head(0) && c < f.head(1) ? f.level(c) / 2.0 : t.ground((int) x[i], (int) z[i]);
                        }
                        for (int i = 0; i < t.w * t.h; i++) if (l.kind[i] == Layout.BRIDGE) deck.add(Over.key(t.x0 + i % t.w, t.z0 + i / t.w));
                        built.merge(k, 1, Integer::sum);
                        for (String e : faults(w, new Over(x, z, y, deck))) bad.merge(k + " " + e, "span " + span + " banks " + left + "/" + right + " rows " + clear, (p, q) -> p.length() > 200 ? p : p + "; " + q);
                    }
                }
        Terrain.source = was;
        Terrain.clear();
        System.out.println("  " + built);
        check(built.size() == Footbridges.Kind.values().length, "every kind is built over some of the streams");
        check(bad.isEmpty(), "every kind: walked without a jump, ground at both ends, water free, boats pass " + bad);
    }

    /**
     * A path that turns back beside the stream over the ground where the rail would end, with walls on its other side: shut by
     * the post, open without it, and the rail over the water the same.
     */
    private static void turns() {
        Terrain.Source was = Terrain.source;
        Map<Footbridges.Kind, Integer> shut = new TreeMap<>();
        List<String> wrong = new ArrayList<>();
        int none = 0;
        for (Footbridges.Kind k : Footbridges.Kind.values())
            for (int span = 1; span <= 6; span++)
                for (int form = 0; form < 24; form++) {
                    boolean ax = form % 2 == 0;
                    int wl = 62, sp = span, bank = form / 2 % 2, clear = form / 4 % 2 + 1;
                    Terrain.source = (tx, tz, n) -> {
                        Terrain t = new Terrain(tx, tz, n, n);
                        for (int i = 0; i < n * n; i++) {
                            int c = ax ? tx + i % n : tz + i / n, r = ax ? tz + i / n : tx + i % n;
                            boolean in = c >= 100 && c < 100 + sp && r >= 99;
                            t.g[i] = (short) (in ? wl - 2 : wl + bank);
                            if (in) t.wy[i] = (short) wl;
                        }
                        return t;
                    };
                    Terrain.clear();
                    Terrain t = Terrain.box(60, 60, 100, 100);
                    Footbridges.Site s = Crossings.site(t, ax, 100, clear, 100);
                    if (k == Footbridges.Kind.LOG && clear == 2 || k == Footbridges.Kind.STONES && span != 2) continue;
                    Footbridges f = Footbridges.fit(t, s, k, new Footbridges.Job(palette(Tradition.INLAND), 0.3 + 0.1 * (form / 8), false, clear == 2, 31L * form + span));
                    if (f == null || f.head(1) != s.to() + 1) continue;
                    int h = f.head(1);
                    int[][] at = {{h, 0}, {h + 1, 0}, {h, -1}, {h - 1, -2}, {h - 2, -2}}, walls = {{h + 2, 0}, {h + 2, -1}, {h + 1, -2}, {h + 2, -2}, {h, -3}, {h + 1, -3}, {h - 1, -3}, {h - 2, -3}};
                    int m = s.span() + at.length, first = s.from();
                    double[] x = new double[m], z = new double[m], y = new double[m];
                    for (int i = 0; i < m; i++) {
                        int c = i < s.span() ? first + i : at[i - s.span()][0], r = 100 + (i < s.span() ? 0 : at[i - s.span()][1]);
                        x[i] = (ax ? c : r) + 0.5;
                        z[i] = (ax ? r : c) + 0.5;
                        y[i] = i < s.span() ? f.level(c) / 2.0 : wl + bank;
                    }
                    List<int[]> post = new ArrayList<>();
                    f.posts((a, b, foot) -> !Footbridges.meets(x, z, a, b) || post.add(new int[]{a, b}));
                    String what = k + " span " + span + " bank " + bank + " rows " + clear + (ax ? " x" : " z");
                    World[] w = new World[2];
                    for (int e = 0; e < 2; e++) {
                        if (e == 1) f.leave((a, b, foot) -> Footbridges.meets(x, z, a, b));
                        Layout l = new Layout(t);
                        f.claim(l);
                        f.build(l.o);
                        for (int[] q : walls) for (int v = 0; v < 2; v++) l.o.set(ax ? q[0] : 100 + q[1], wl + bank + v, ax ? 100 + q[1] : q[0], Blocks.STONE.defaultBlockState());
                        w[e] = new World();
                        for (w[e].cx = 5; w[e].cx <= 7; w[e].cx++) for (w[e].cz = 5; w[e].cz <= 7; w[e].cz++) l.o.bake().draw(w[e], w[e].cx, w[e].cz);
                        Set<String> bad = new TreeSet<>();
                        walk(w[e], new Over(x, z, y, Set.of()), 0, m - 1, "there", bad);
                        walk(w[e], new Over(x, z, y, Set.of()), m - 1, 0, "back", bad);
                        // (over a kerb of half a block one can step)
                        if (e == 0) post.removeIf(q -> w[0].rest(q[0] + 0.5, q[1] + 0.5, wl + bank + 3) <= wl + bank + STEP);
                        if (bad.isEmpty() != (e == 1 && !f.hung() || post.isEmpty())) wrong.add(what + (e == 0 ? " with its post " : " without it ") + bad);
                    }
                    if (post.isEmpty()) none++;
                    else shut.merge(k, 1, Integer::sum);
                    // over the water nothing has changed
                    for (int c = s.from(); c <= s.to(); c++)
                        for (int r = 99; r <= 100 + clear; r++)
                            for (int v = wl - 2; v < wl + 6; v++) if (w[0].see(ax ? c : r, v, ax ? r : c) != w[1].see(ax ? c : r, v, ax ? r : c)) wrong.add(what + " changed over the water");
                }
        Terrain.source = was;
        Terrain.clear();
        System.out.println("  a post in the way: " + shut + ", none there: " + none);
        check(shut.size() >= 6 && wrong.isEmpty(), "a path that turns back beside the stream is shut by the post of a rail and open without it, the rail over the water unchanged " + wrong.stream().limit(12).toList());
    }

    // ================================================================================================= villages

    private static short biome;

    private static void climate(double mean, double swing, double rain, String wood) {
        float t = (float) mean, a = (float) (swing / Math.sqrt(2) * 100), p = (float) rain;
        SiteClimate.setSource((i, j) -> new float[]{100, t + 0.65f, a, p, 30});
        for (int i = 1; i < 0x3FFF; i++) {
            TDBiome b = TDBiome.byId(i);
            if (b != null && b.path.equals(wood)) {
                biome = (short) i;
                break;
            }
        }
    }

    private static void forget() {
        Terrain.clear();
        RoadNetwork.clear();
        SettlementPlanner.clearCache();
        RoadTile.clear();
    }

    /** The settlement of the made-up list whose size is nearest to {@code n}. */
    private static SettlementIndex.Settlement find(int n) {
        List<SettlementIndex.Placed> all = new ArrayList<>(SettlementIndex.inland(-12000, -12000, 12000, 12000));
        all.sort(Comparator.<SettlementIndex.Placed>comparingInt(p -> Math.abs(p.s().buildings() - n)).thenComparingLong(p -> Math.abs((long) p.s().x()) + Math.abs(p.s().z())));
        for (SettlementIndex.Placed p : all) {
            SettlementIndex.Placed q = SettlementIndex.onGround(p);
            if (q != null) return q.s();
        }
        throw new IllegalStateException("no settlement");
    }

    private static int bridges, twice, places, lanes;
    private static final Map<String, Integer> found = new TreeMap<>();
    private static final Map<Footbridges.Kind, Integer> onLanes = new TreeMap<>();

    private static void village(String name, SettlementIndex.Settlement s) {
        SettlementPlan p = SettlementPlanner.plan(s);
        List<String> made = p.bridges.stream().filter(b -> b.startsWith("footbridge")).toList();
        for (String b : made) found.merge(b.split(" ")[1], 1, Integer::sum);
        List<Over> all = new ArrayList<>();
        for (SettlementPlan.Street r : p.streets) if (r.rank() == 2) {
            Over o = over(p, r);
            if (!o.deck.isEmpty()) all.add(o);
        }
        places++;
        bridges += all.size();
        if (!all.isEmpty()) twice++;
        if (p.placedBuildings * 2 < p.targetBuildings) System.out.println("NOTE only " + p.placedBuildings + " of " + p.targetBuildings + " houses found room in the next place");
        check(p.placedBuildings > 0 && all.size() == made.size(), name + ": " + p.placedBuildings + " buildings, footbridges " + made);
        Map<String, String> bad = new TreeMap<>();
        int outside = 0, differ = 0;
        for (Over o : all) {
            List<int[]> chunks = chunks(o);
            World w = draw(chunks, 0);
            outside += w.outside;
            for (String f : faults(w, o)) bad.merge(f, (int) o.x[o.x.length / 2] + "," + (int) o.z[o.z.length / 2], (a, b) -> a + " " + b);
            if (!leads(p, o, 0) || !leads(p, o, o.x.length - 1)) bad.merge("leads nowhere", (int) o.x[0] + "," + (int) o.z[0], (a, b) -> a + " " + b);
            for (int order = 1; order <= 2; order++) if (!draw(chunks, order).m.equals(w.m)) differ++;
        }
        // those of the field lanes, tile by tile
        int lone = 0, T = Terrain.size();
        List<Footbridges> theirs = new ArrayList<>();
        Set<Long> tiles = new TreeSet<>();
        for (double[] l : p.land.net.lanes) for (int i = 0; i < l.length; i += 2) tiles.add(Over.key(Math.floorDiv((int) Math.floor(l[i]), T), Math.floorDiv((int) Math.floor(l[i + 1]), T)));
        for (long k : tiles) {
            LoneBridges b = p.land.crossings(p, (int) (k >> 32) * T, (int) k * T, 0);
            theirs.addAll(b.built);
            for (Crossings.Path r : b.paths) {
                lone++;
                World[] w = new World[3];
                List<int[]> chunks = chunks(new Over(r.x(), r.z(), r.y(), Set.of()));
                for (int order = 0; order < 3; order++) w[order] = draw(chunks, order);
                Over o = new Over(r.x(), r.z(), r.y(), laneDeck(w[0], b, r));
                outside += w[0].outside;
                if (!w[1].m.equals(w[0].m) || !w[2].m.equals(w[0].m)) differ++;
                for (String f : faults(w[0], o)) bad.merge("lane: " + f, (int) o.x[o.x.length / 2] + "," + (int) o.z[o.z.length / 2], (u, v) -> u + " " + v);
            }
        }
        lanes += lone;
        System.out.println("  " + lone + " over " + p.land.net.lanes.size() + " field lanes " + theirs);
        for (Footbridges f : theirs) onLanes.merge(f.kind, 1, Integer::sum);
        check(bad.isEmpty(), name + ": from street to street on foot, water free " + bad);
        check(outside == 0 && differ == 0, name + ": the same in any order of chunks, nothing read outside the chunk" + (outside + differ == 0 ? "" : " " + outside + " " + differ));
        if (all.isEmpty()) return;
        World one = draw(chunks(all.getFirst()), 0);
        forget();
        check(draw(chunks(all.getFirst()), 2).m.equals(one.m) && SettlementPlanner.plan(s).bridges.equals(p.bridges), name + ": the same when it is planned again");
    }

    /** The columns of a footbridge of a field lane that are not path. */
    private static Set<Long> laneDeck(World w, LoneBridges b, Crossings.Path r) {
        Set<Long> deck = new HashSet<>();
        for (int i = 0; i < r.x().length; i++)
            for (int dz = -2; dz <= 2; dz++)
                for (int dx = -2; dx <= 2; dx++) {
                    int x = (int) Math.floor(r.x()[i]) + dx, z = (int) Math.floor(r.z()[i]) + dz;
                    if (b.takes(x, z) && !w.see(x, World.at(x, z).ground(x, z) - 1, z).is(Blocks.DIRT_PATH)) deck.add(Over.key(x, z));
                }
        return deck;
    }

    /** Country paths over small streams, each looked for on the paths between the hamlets of the made-up list. */
    private static void country() {
        climate(11, 11, 560, "temperate_deciduous_forest");
        Map<String, Integer> kinds = new TreeMap<>();
        Map<String, String> bad = new TreeMap<>();
        int seen = 0, differ = 0, outside = 0;
        Set<Long> had = new HashSet<>();
        for (SettlementIndex.Placed p : SettlementIndex.inland(-9000, -9000, 9000, 9000)) {
            Terrain.source = (tx, tz, n) -> new BrookLand(0, 0, 1, 0, 1, 70, 0).tile(tx, tz, n, biome);
            for (RoadNetwork.PlacedLink q : RoadNetwork.linksOf(p.s())) {
                RoadNetwork.Link k = q.l();
                if (k.cls != RoadNetwork.PATH || q.shiftX() != 0 || seen >= 12 || k.length() < 400 || !had.add(k.key)) continue;
                seen++;
                int i = 1;
                while (i < k.cum.length - 1 && k.cum[i] < k.length() / 2) i++;
                BrookLand land = new BrookLand(k.xs[i], k.zs[i], seen, Math.atan2(k.zs[i] - k.zs[i - 1], k.xs[i] - k.xs[i - 1]), 0.4 + 0.05 * seen, seen % 2 == 0 ? 70 : -655, seen % 3 == 2 ? 1 : 0);
                Terrain.source = (tx, tz, n) -> land.tile(tx, tz, n, biome);
                Terrain.clear();
                RoadTile.clear();
                int T = Terrain.size(), tx = Math.floorDiv((int) k.xs[i], T) * T, tz = Math.floorDiv((int) k.zs[i], T) * T;
                for (int e = 0; e < 9; e++) {
                    RoadTile tile = RoadTile.tile(tx + (e % 3 - 1) * T, tz + (e / 3 - 1) * T);
                    for (String b : tile.bridges) kinds.merge(b.startsWith("footbridge") ? b.substring(0, b.indexOf(' ', 11)) : b.split(" ")[0], 1, Integer::sum);
                    for (RoadTile.Way w : tile.ways) for (Route.Span sp : w.r.spans) {
                        String at = (sp.alongX() ? (sp.from() + sp.to()) / 2 + "," + sp.cross() : sp.cross() + "," + (sp.from() + sp.to()) / 2);
                        if (tile.bridges.stream().noneMatch(b -> b.startsWith("footbridge") && b.endsWith("at " + at))) continue;
                        int a = Math.max(0, sp.i0() - 6), n = Math.min(w.r.n, sp.i1() + 7) - a;
                        double[] x = Arrays.copyOfRange(w.r.x, a, a + n), z = Arrays.copyOfRange(w.r.z, a, a + n), y = Arrays.copyOfRange(w.r.y, a, a + n);
                        Set<Long> deck = new HashSet<>();
                        for (int c = 0; c < n; c++) for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) {
                            int u = (int) Math.floor(x[c]) + dx, v = (int) Math.floor(z[c]) + dz;
                            if (u >= tile.x0 && v >= tile.z0 && u < tile.x0 + T && v < tile.z0 + T && tile.kind[(v - tile.z0) * T + u - tile.x0] == Layout.BRIDGE) deck.add(Over.key(u, v));
                        }
                        Over o = new Over(x, z, y, deck);
                        World[] ws = new World[3];
                        for (int order = 0; order < 3; order++) ws[order] = draw(chunks(o), order);
                        outside += ws[0].outside;
                        if (!ws[1].m.equals(ws[0].m) || !ws[2].m.equals(ws[0].m)) differ++;
                        for (String f : faults(ws[0], o)) bad.merge(f, at, (c, d) -> c + " " + d);
                    }
                }
            }
        }
        System.out.println("  " + seen + " paths between hamlets: " + kinds);
        check(kinds.keySet().stream().anyMatch(k -> k.startsWith("footbridge")), "country paths cross small streams on footbridges");
        check(bad.isEmpty() && outside == 0 && differ == 0, "those of the country paths: on foot, water free, the same in any order of chunks " + bad + " " + outside + " " + differ);
    }

    private static Over over(SettlementPlan p, SettlementPlan.Street r) {
        Set<Long> deck = new HashSet<>();
        for (int i = 0; i < r.xs().length; i++)
            for (int dz = -2; dz <= 2; dz++)
                for (int dx = -2; dx <= 2; dx++) {
                    int x = (int) Math.floor(r.xs()[i]), z = (int) Math.floor(r.zs()[i]);
                    if (p.kindAt(x, z) == Layout.BRIDGE && p.kindAt(x + dx, z + dz) == Layout.BRIDGE) deck.add(Over.key(x + dx, z + dz));
                }
        return new Over(r.xs(), r.zs(), r.ys(), deck);
    }

    private static List<int[]> chunks(Over o) {
        Set<Long> all = new TreeSet<>();
        for (int i = 0; i < o.x.length; i++) for (int dz = -9; dz <= 9; dz += 9) for (int dx = -9; dx <= 9; dx += 9) all.add(Over.key((int) Math.floor(o.x[i]) + dx >> 4, (int) Math.floor(o.z[i]) + dz >> 4));
        List<int[]> r = new ArrayList<>();
        for (long k : all) r.add(new int[]{(int) (k >> 32), (int) k});
        return r;
    }

    /** The chunks as the game makes them: in rows, backwards, or in no order. */
    private static World draw(List<int[]> chunks, int order) {
        List<int[]> c = new ArrayList<>(chunks);
        if (order == 1) Collections.reverse(c);
        if (order == 2) Collections.shuffle(c, new Random(9));
        World w = new World();
        for (int[] q : c) {
            w.cx = q[0];
            w.cz = q[1];
            SettlementPlacer.placeChunk(w, q[0], q[1]);
        }
        return w;
    }

    /** Whether an end of the line lies on a street or path that goes on or leads to a house, with a house within thirty blocks. */
    private static boolean leads(SettlementPlan p, Over o, int end) {
        int x = (int) Math.floor(o.x[end]), z = (int) Math.floor(o.z[end]);
        if (!Layout.walk(p.kindAt(x, z))) return false;
        Set<Long> seen = new HashSet<>();
        ArrayDeque<int[]> q = new ArrayDeque<>();
        seen.add(Over.key(x, z));
        q.add(new int[]{x, z});
        boolean door = false;
        while (!q.isEmpty() && seen.size() < 90 && !door) {
            int[] c = q.poll();
            for (int d = 0; d < 4; d++) {
                int a = c[0] + (d == 0 ? 1 : d == 1 ? -1 : 0), b = c[1] + (d == 2 ? 1 : d == 3 ? -1 : 0);
                door |= p.kindAt(a, b) == Layout.PLOT;
                if (Layout.walk(p.kindAt(a, b)) && !o.deck.contains(Over.key(a, b)) && seen.add(Over.key(a, b))) q.add(new int[]{a, b});
            }
        }
        boolean house = false;
        for (BuildingSite b : p.buildings) house |= x > b.minX() - 32 && x < b.minX() + b.sizeX() + 32 && z > b.minZ() - 32 && z < b.minZ() + b.sizeZ() + 32;
        return house && (door || seen.size() >= 90);
    }

    /** The ground of a place in a record of the game: heights and water as they were there. */
    private static final class Ground {
        int x0, z0, w, d, cx, cz, sea;
        String name;
        int[] g, wy;

        Ground(String file) throws java.io.IOException {
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(new FileInputStream(file))))) {
                x0 = in.readInt();
                in.readInt();
                z0 = in.readInt();
                w = in.readInt();
                int h = in.readInt();
                d = in.readInt();
                for (int n = in.readInt(); n > 0; n--) in.readUTF();
                in.skipNBytes(2L * w * h * d);
                g = new int[w * d];
                wy = new int[w * d];
                for (int i = 0; i < w * d; i++) g[i] = in.readInt();
                for (int i = 0; i < w * d; i++) wy[i] = in.readInt();
                in.readInt();
                name = in.readUTF();
                cx = in.readInt();
                cz = in.readInt();
            }
            Map<Integer, Integer> m = new HashMap<>();
            for (int v : wy) if (v != Integer.MIN_VALUE) m.merge(v, 1, Integer::sum);
            sea = m.isEmpty() ? Integer.MIN_VALUE : Collections.max(m.entrySet(), Map.Entry.comparingByValue()).getKey();
        }

        /** A column when the place is turned by {@code q} quarters round its middle, which comes to (ox, oz). */
        int[] at(int ox, int oz, int q, int x, int z) {
            int e = x - ox, f = z - oz, u = q == 0 ? e : q == 1 ? f : q == 2 ? -e : -f, v = q == 0 ? f : q == 1 ? -e : q == 2 ? -f : e;
            int k = Math.max(0, Math.min(d - 1, cz + v - z0)) * w + Math.max(0, Math.min(w - 1, cx + u - x0));
            return new int[]{g[k], wy[k] > g[k] ? wy[k] : Terrain.DRY};
        }

        Terrain tile(int ox, int oz, int q, int tx, int tz, int n) {
            Terrain t = new Terrain(tx, tz, n, n);
            for (int i = 0; i < n * n; i++) {
                int[] c = at(ox, oz, q, tx + i % n, tz + i / n);
                t.g[i] = (short) c[0];
                t.wy[i] = (short) c[1];
                t.sea[i] = c[1] == sea;
                t.biome[i] = biome;
            }
            return t;
        }
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        SettlementListCheck.game(Path.of(args[0]));
        walker();
        kinds();
        turns();

        SiteSurvey.source = (i, j, n) -> {
            float[][] d = new float[6][n * n];
            Arrays.fill(d[0], 100);
            Arrays.fill(d[1], 95);
            Arrays.fill(d[2], 90);
            Arrays.fill(d[4], -1);
            return d;
        };
        SiteSearch.setGround((i, j, n, c) -> {
            float[] e = new float[n * n];
            Arrays.fill(e, 100);
            return new SiteSearch.Land(e, null);
        });
        Trades.rock = (x, z) -> y -> Blocks.STONE.defaultBlockState();
        var scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        scale.set(null, 4);
        SettlementIndex.setForTools(4, 11, 1.0);
        SettlementIndex.clear();
        // {name, mean, swing, rain, wood, buildings, seed of the streams, direction, width of the streams, height of the banks}
        Object[][] made = {
                {"inland", 11, 11, 560, "temperate_deciduous_forest", 24, 1, 90, 1.0, 0}, {"steppe", 9.5, 13, 480, "shortgrass_prairie", 18, 2, 90, 1.0, 0},
                {"mild coast", 14, 9, 950, "temperate_deciduous_forest", 30, 3, 20, 1.0, 0}, {"wet hills", 13.5, 9, 2000, "temperate_deciduous_forest", 40, 4, 90, 1.0, 0},
                {"tropics", 26, 2, 2400, "tropical_rainforest", 24, 5, 60, 0.7, 0}, {"northern forest", 2, 13, 600, "boreal_forest", 16, 6, 0, 0.6, 1},
                {"desert", 23, 8, 330, "warm_steppe", 30, 7, 45, 0.5, 0}, {"savanna", 25, 3, 1100, "open_savanna", 20, 8, 120, 1.0, 1},
                {"high pastures", 7, 10, 1000, "montane_chaparral", 24, 9, 90, 0.8, 2}, {"inland town", 11, 11, 560, "temperate_deciduous_forest", 60, 10, 150, 1.0, 0},
                {"coast town", 14, 9, 950, "temperate_deciduous_forest", 50, 11, 0, 0.7, 0}, {"hamlet", 11, 11, 560, "temperate_deciduous_forest", 10, 12, 90, 0.6, 0}};
        for (Object[] c : made) {
            climate(((Number) c[1]).doubleValue(), ((Number) c[2]).doubleValue(), ((Number) c[3]).doubleValue(), (String) c[4]);
            SettlementIndex.Settlement s = find((int) c[5]);
            BrookLand land = new BrookLand(s.x(), s.z(), (int) c[6], Math.toRadians((int) c[7]), (double) c[8], (int) c[6] % 2 == 0 ? 70 : -655, (int) c[9]);
            Terrain.source = (tx, tz, n) -> land.tile(tx, tz, n, biome);
            Country.source = (x, z) -> BrookLand.sheet(land::at, x, z);
            forget();
            village("made-up " + c[0], s);
        }
        check(twice * 2 >= places, "every second made-up place by small streams has footbridges: " + twice + " of " + places + ", " + bridges + " in all " + found);
        check(lanes > 0, "field lanes cross small streams on footbridges: " + lanes + " " + onLanes);
        country();
        climate(14, 9, 950, "temperate_deciduous_forest");
        for (String file : Arrays.copyOfRange(args, 1, args.length)) {
            Ground g = new Ground(file);
            int had = bridges;
            for (int q = 0; q < 2; q++) {
                SettlementIndex.Settlement s = find(24 + 12 * q);
                int turn = q;
                Terrain.source = (tx, tz, n) -> g.tile(s.x(), s.z(), turn, tx, tz, n);
                Country.source = (x, z) -> BrookLand.sheet((a, b) -> g.at(s.x(), s.z(), turn, a, b), x, z);
                forget();
                village("ground of " + g.name + (q == 0 ? "" : " turned"), s);
            }
            System.out.println("  " + (bridges - had) + " footbridges on this ground");
        }
        System.out.printf(Locale.ROOT, "%s%n", fails == 0 ? "ALL PASS" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
