package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.trees.TreeLifeRules;
import com.mojang.serialization.DataResult;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Self-checking test (run its main with an empty folder; every build tries a part of it, see {@link #sample}): what is written down with a chunk about its ways is read again as it
 * was, at any height, and what is damaged is refused. On country roads of a made-up land no seedling comes up by itself, neither
 * on the way nor on its edge nor right beside it: by what is written down, though all the ground is made to look wild, and in
 * land without it by what lies there. With the note taken away seedlings must come up, or the test would see nothing.
 */
public class ClearAirCheck {
    private static void check(String what, boolean ok) {
        if (!ok) throw new AssertionError("FAIL " + what);
        System.out.println("PASS " + what);
    }

    /** Grass on earth, and what is drawn on it. */
    private static final class Meadow implements BlockSink {
        final Map<Long, BlockState> set = new HashMap<>();
        int chunkX, chunkZ;

        static int ground(int x, int z) {
            int n = Terrain.size();
            Terrain t = Terrain.tile(Math.floorDiv(x, n) * n, Math.floorDiv(z, n) * n);
            return t.g[t.i(x, z)];
        }

        @Override
        public boolean writable(int x, int z) {
            return x >> 4 == chunkX && z >> 4 == chunkZ;
        }

        @Override
        public BlockState get(int x, int y, int z) {
            BlockState s = set.get(BlockPos.asLong(x, y, z));
            return s != null ? s : bare(x, y, z);
        }

        static BlockState bare(int x, int y, int z) {
            int g = ground(x, z);
            return (y >= g ? Blocks.AIR : y == g - 1 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState();
        }

        @Override
        public void set(int x, int y, int z, BlockState s) {
            if (writable(x, z)) set.put(BlockPos.asLong(x, y, z), s);
        }

        @Override
        public int surface(int x, int z) {
            return ground(x, z);
        }

        @Override
        public int waterSurface(int x, int z) {
            return Integer.MIN_VALUE;
        }

        @Override
        public int minY() {
            return -64;
        }

        @Override
        public int maxY() {
            return 400;
        }

        @Override
        public void spawnVillager(double x, double y, double z, String profession) {
        }

        net.minecraft.world.level.BlockGetter blocks() {
            return new net.minecraft.world.level.BlockGetter() {
                @Override
                public net.minecraft.world.level.block.entity.BlockEntity getBlockEntity(BlockPos p) {
                    return null;
                }

                @Override
                public BlockState getBlockState(BlockPos p) {
                    return Meadow.this.get(p.getX(), p.getY(), p.getZ());
                }

                @Override
                public net.minecraft.world.level.material.FluidState getFluidState(BlockPos p) {
                    return getBlockState(p).getFluidState();
                }

                @Override
                public int getMinY() {
                    return -64;
                }

                @Override
                public int getHeight() {
                    return 464;
                }
            };
        }

        /** The highest block of a column that is not of leaves. */
        int top(int x, int z) {
            int y = ground(x, z) + 40;
            while (!get(x, y, z).blocksMotion() || get(x, y, z).getBlock() instanceof LeavesBlock) y--;
            return y;
        }
    }

    /** Where a column lies: on the way, on its edge (two columns), right beside that, or by the way well away from it. */
    private static final int WAY = 0, EDGE = 1, BESIDE = 2, AWAY = 3;
    private static final String[] WHERE = {"on the way", "on its edge", "right beside it", "well away"};

    /** The settlements of the made-up land, those of about this size first. */
    private static SettlementPlan settlement(int buildings) {
        List<SettlementIndex.Placed> all = new ArrayList<>(SettlementIndex.inland(-12000, -12000, 12000, 12000));
        all.sort(Comparator.comparingInt(p -> Math.abs(p.s().buildings() - buildings)));
        for (SettlementIndex.Placed p : all) {
            SettlementIndex.Placed q = SettlementIndex.onGround(p);
            SettlementPlan plan = q == null ? null : SettlementPlanner.plan(q.s());
            if (plan != null && !plan.rejected) return plan;
        }
        throw new IllegalStateException("no settlement of " + buildings);
    }

    /** The columns by the country roads round a settlement, by their distance from the edge of the nearest road; of the roads' lines, so that the note is not asked about itself. */
    private static Map<Long, Integer> byRoads(SettlementPlan s, boolean full) {
        int n = Terrain.size(), tiles = full ? 2 : 0;
        Map<Long, Double> off = new HashMap<>();
        for (int tj = -tiles; tj <= tiles; tj++) for (int ti = -tiles; ti <= tiles; ti++) {
            RoadTile r = RoadTile.tile((Math.floorDiv(s.centreX, n) + ti) * n, (Math.floorDiv(s.centreZ, n) + tj) * n);
            for (RoadTile.Pass p : r.passes) for (int i = 4, to = p.line == null ? 0 : full ? p.line.n - 4 : Math.min(p.line.n - 4, 64); i < to; i++) {
                if (p.line.spanAt(i) != null) continue;
                int x0 = (int) Math.floor(p.line.x[i]), z0 = (int) Math.floor(p.line.z[i]);
                for (int z = z0 - 16; z <= z0 + 16; z++) for (int x = x0 - 16; x <= x0 + 16; x++)
                    off.merge(BlockPos.asLong(x, 0, z), Math.hypot(x + 0.5 - p.line.x[i], z + 0.5 - p.line.z[i]) - p.line.halfAt(i), Math::min);
            }
            if (!full && off.size() > 1500) break;
        }
        Map<Long, Integer> where = new HashMap<>();
        off.forEach((k, d) -> {
            int w = d < -0.45 ? WAY : d > 0.5 && d < 2 ? EDGE : d > 2 && d < 2.6 ? BESIDE : d > 12 ? AWAY : -1;
            if (w >= 0) where.put(k, w);
        });
        return where;
    }

    /** The columns of a town's streets, squares and quays by its plan, and those beside them where no house stands. */
    private static Map<Long, Integer> byStreets(SettlementPlan s) {
        Map<Long, Integer> where = new HashMap<>();
        for (int z = s.gz0 + 4; z < s.gz0 + s.gh - 4; z++) for (int x = s.gx0 + 4; x < s.gx0 + s.gw - 4; x++) {
            if (s.kindAt(x, z) == Layout.PLOT) continue;
            int far = 4;
            for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) {
                byte k = s.kindAt(x + dx, z + dz);
                if (k == Layout.STREET || k == Layout.SQUARE || k == Layout.QUAY || k == Layout.QUAY_EDGE) far = Math.min(far, Math.max(Math.abs(dx), Math.abs(dz)));
            }
            if (far < 4) where.put(BlockPos.asLong(x, 0, z), far == 0 ? WAY : far < 3 ? EDGE : BESIDE);
        }
        return where;
    }

    /** Asks at every place whether a seedling may come up: by the note, without it, and by a look at what is drawn there. */
    private static void seedlings(String name, Map<Long, Integer> places, int least, boolean town) {
        Meadow drawn = new Meadow(), wild = new Meadow();
        Map<Long, ClearAir> notes = new HashMap<>(), looks = new HashMap<>();
        int[] of = new int[4], note = new int[4], lost = new int[4], look = new int[4];
        Map<String, Integer> on = new TreeMap<>();
        int less = 0;
        ClearAir.Near noted = near(notes, wild), seen = near(looks, drawn), none = near(null, wild);
        for (long k : places.keySet()) for (int d = 0; d < 9; d++) {
            int cx = (BlockPos.getX(k) >> 4) + d % 3 - 1, cz = (BlockPos.getZ(k) >> 4) + d / 3 - 1;
            if (looks.containsKey(BlockPos.asLong(cx, 0, cz))) continue;
            SettlementVeto.ready(cx << 4, cz << 4);
            drawn.chunkX = cx;
            drawn.chunkZ = cz;
            SettlementPlacer.placeChunk(drawn, cx, cz);
            notes.put(BlockPos.asLong(cx, 0, cz), ClearAir.CODEC.parse(NbtOps.INSTANCE, ClearAir.CODEC.encodeStart(NbtOps.INSTANCE, ClearAir.of(cx << 4, cz << 4)).getOrThrow()).getOrThrow());
            looks.put(BlockPos.asLong(cx, 0, cz), ClearAir.seen(cx << 4, cz << 4, drawn.blocks(), drawn::top));
        }
        for (var e : places.entrySet()) {
            int x = BlockPos.getX(e.getKey()), z = BlockPos.getZ(e.getKey()), w = e.getValue();
            of[w]++;
            BlockPos p = new BlockPos(x, Meadow.ground(x, z), z), q = new BlockPos(x, drawn.top(x, z) + 1, z);
            if (TreeLifeRules.free(wild.blocks(), p, noted)) note[w]++;
            if (TreeLifeRules.free(wild.blocks(), p, none)) lost[w]++;
            if (TreeLifeRules.free(drawn.blocks(), q, seen)) {
                look[w]++;
                if (w != AWAY) on.merge(WHERE[w] + " " + drawn.get(x, q.getY() - 1, z).getBlock().getName().getString(), 1, Integer::sum);
            }
            if (w == WAY) {
                int f = ClearAir.floor(looks.get(BlockPos.asLong(x >> 4, 0, z >> 4)), x, z, seen);
                if (f == Integer.MIN_VALUE || f < q.getY() + 4) less++;
            }
        }
        System.out.println(name + ", " + looks.size() + " chunks");
        for (int w = 0; w < 4; w++) System.out.println("     " + WHERE[w] + ": " + of[w] + " places; a seedling may come up on " + note[w] + " with the note, on " + lost[w] + " without it on ground that looks wild, on " + look[w] + " by a look at what lies there");
        System.out.println("     by the look on " + on + "; less than four blocks free by the look over " + less + " of " + of[WAY] + " columns of the way");
        check(name + ": no seedling comes up on a way, its edge or right beside it by what is written down", of[WAY] >= least && of[EDGE] > 0 && of[BESIDE] > 0 && note[WAY] + note[EDGE] + note[BESIDE] == 0);
        if (!town) check(name + ": some come up well away", note[AWAY] > 0);
        check(name + ": with the note taken away they come up everywhere, so this test would see it", lost[WAY] == of[WAY] && lost[EDGE] == of[EDGE] && lost[BESIDE] == of[BESIDE]);
        check(name + ": none by a look at old ground: " + (look[WAY] + look[EDGE] + look[BESIDE]), look[WAY] + look[EDGE] + look[BESIDE] == 0);
        if (!town) check(name + ": four blocks stay free over old ways", less == 0);
        boughs(name, places, drawn, looks, seen);
    }

    /** Hangs a bough as low as it may over the edges of ways that were only seen, and asks whether the next one could hang right below it. */
    private static void boughs(String name, Map<Long, Integer> places, Meadow drawn, Map<Long, ClearAir> looks, ClearAir.Near seen) {
        ClearAir.Near map = new ClearAir.Near() {
            @Override
            public ClearAir at(int x, int z) {
                return seen.at(x, z);
            }

            @Override
            public int ground(int x, int z) {
                return drawn.top(x, z);
            }
        };
        int hung = 0, lower = 0, before = 0;
        for (var e : places.entrySet()) {
            int x = BlockPos.getX(e.getKey()), z = BlockPos.getZ(e.getKey());
            ClearAir a = looks.get(BlockPos.asLong(x >> 4, 0, z >> 4));
            int f = a.floor(x, z) != Integer.MIN_VALUE ? Integer.MIN_VALUE : ClearAir.floor(a, x, z, seen);
            if (f == Integer.MIN_VALUE || f <= drawn.top(x, z)) continue;
            hung++;
            BlockState was = drawn.set.put(BlockPos.asLong(x, f, z), Blocks.OAK_LOG.defaultBlockState());
            if (f - 1 >= ClearAir.floor(a, x, z, seen)) lower++;
            if (f - 1 >= ClearAir.floor(a, x, z, map)) before++;
            if (was == null) drawn.set.remove(BlockPos.asLong(x, f, z));
            else drawn.set.put(BlockPos.asLong(x, f, z), was);
        }
        check(name + ": under a bough over the edge of an old way the next one may hang lower at " + lower + " of " + hung + " places", hung > 0 && lower == 0);
        check(name + ": with the bough taken for the ground it could at " + before + ", so this test would see it", before > hung * 0.9);
    }

    private static ClearAir.Near near(Map<Long, ClearAir> of, Meadow ground) {
        return new ClearAir.Near() {
            @Override
            public ClearAir at(int x, int z) {
                return of == null ? ClearAir.NOTHING : of.get(BlockPos.asLong(x >> 4, 0, z >> 4));
            }

            @Override
            public int ground(int x, int z) {
                BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(x, ground.top(x, z), z);
                ClearAir.under(ground.blocks(), p);
                return p.getY();
            }
        };
    }

    /** A few hundred places by one road, always the same: a few seconds of every build, run by {@link GrowthCheck} when its villages are done. */
    static void sample() {
        GrowthCheck.country(2);
        seedlings("a country road", byRoads(settlement(12), false), 100, false);
        bytes(200);
    }

    /** All roads round a village and the streets of a town; to be run when these rules change. */
    public static void main(String[] args) throws Exception {
        GrowthCheck.prepare(args[0]);
        GrowthCheck.country(2);
        seedlings("country roads", byRoads(settlement(12), true), 10000, false);
        SettlementPlan s = settlement(60);
        seedlings("the town " + s.name + " of " + s.placedBuildings + " buildings", byStreets(s), 1000, true);
        bytes(2000);
        System.out.println("ClearAirCheck passed");
    }

    private static void bytes(int times) {
        Random r = new Random(5);
        int wrong = 0, most = 0, cut = 0;
        for (int n = 0; n < times; n++) {
            int[] floor = n % 5 == 0 ? null : new int[256];
            long[] shut = n % 3 == 0 && floor != null ? null : new long[]{r.nextLong(), 0, -1, r.nextLong()};
            int y = r.nextInt(200_000) - 100_000;
            if (floor != null) for (int i = 0; i < 256; i++) floor[i] = r.nextInt(3) == 0 ? Integer.MIN_VALUE : y + r.nextInt(1 << n % 12);
            ClearAir a = new ClearAir(floor, shut);
            Tag saved = ClearAir.CODEC.encodeStart(NbtOps.INSTANCE, a).getOrThrow();
            ClearAir b = ClearAir.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
            for (int i = 0; i < 256; i++) if (b.floor(i & 15, i >> 4) != a.floor(i & 15, i >> 4) || b.shut(i & 15, i >> 4) != a.shut(i & 15, i >> 4)) wrong++;
            if (a.ways() != b.ways()) wrong++;
            ByteBuffer w = ClearAir.write(a);
            most = Math.max(most, w.remaining());
            DataResult<ClearAir> half = ClearAir.read(ByteBuffer.wrap(w.array(), 0, w.remaining() / 2));
            if (half.result().isEmpty()) cut++;
        }
        check("read as written: " + wrong + " columns differ, at most " + most + " bytes", wrong == 0);
        check("refused when half of it is missing: " + cut + " of " + times, cut == times);
    }
}
