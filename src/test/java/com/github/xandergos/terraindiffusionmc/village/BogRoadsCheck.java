package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Self-checking test (run its main with a game folder that holds the terrain models; only their settings are read): roads
 * through a bog on made-up land. Wherever a pool one block deep was there before the road, the road goes over it, and no
 * water stands beside it so high that it would run onto it; a pond that is deeper stays.
 */
public final class BogRoadsCheck {
    /** The bog a tile is drawn into: moss on mud, with pools {@code deep} blocks deep. */
    private static final class Bog implements BlockSink {
        final Map<Long, BlockState> set = new HashMap<>();
        final int deep;
        int chunkX, chunkZ;

        Bog(int deep) {
            this.deep = deep;
        }

        private static int ground(int x, int z) {
            int T = Terrain.size();
            Terrain t = Terrain.tile(Math.floorDiv(x, T) * T, Math.floorDiv(z, T) * T);
            return t.g[t.i(x, z)];
        }

        boolean pool(int x, int z) {
            return deep > 0 && Math.sin(x * 0.7) + Math.sin(z * 0.45) > 0.7;
        }

        @Override
        public boolean writable(int x, int z) {
            return x >> 4 == chunkX && z >> 4 == chunkZ;
        }

        @Override
        public BlockState get(int x, int y, int z) {
            BlockState s = set.get(BlockPos.asLong(x, y, z));
            if (s != null) return s;
            int g = ground(x, z);
            return (y >= g ? Blocks.AIR : pool(x, z) && y >= g - deep ? Blocks.WATER : y == g - 1 ? Blocks.MOSS_BLOCK : Blocks.MUD).defaultBlockState();
        }

        @Override
        public void set(int x, int y, int z, BlockState s) {
            if (writable(x, z)) set.put(BlockPos.asLong(x, y, z), s);
        }

        @Override
        public int surface(int x, int z) {
            return ground(x, z) - (pool(x, z) ? deep : 0);
        }

        @Override
        public int waterSurface(int x, int z) {
            return pool(x, z) ? ground(x, z) : Integer.MIN_VALUE;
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
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        com.github.xandergos.terraindiffusionmc.village.building.WarmthCheck.tags();
        SettlementListCheck.game(Path.of(args[0]));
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
        SiteClimate.setSource((i, j) -> new float[]{100, 3, 778, 700, 30});
        short bog = 0;
        for (int i = 1; i < 0x3FFF; i++) {
            TDBiome b = TDBiome.byId(i);
            if (b != null && b.path.equals("string_bog")) bog = (short) i;
        }
        List<SettlementIndex.Placed> all = new ArrayList<>(SettlementIndex.inland(-12000, -12000, 12000, 12000));
        all.sort(Comparator.comparingInt(p -> Math.abs(p.s().buildings() - 24)));
        SettlementIndex.Settlement s = null;
        for (int i = 0; s == null; i++) {
            SettlementIndex.Placed q = SettlementIndex.onGround(all.get(i));
            if (q != null) s = q.s();
        }
        BrookLand land = new BrookLand(s.x(), s.z(), 1, Math.toRadians(90), 2.5, 70, 1);
        short everywhere = bog;
        Terrain.source = (tx, tz, n) -> land.tile(tx, tz, n, everywhere);
        Country.source = (x, z) -> BrookLand.sheet(land::at, x, z);

        int T = Terrain.size(), columns = 0, free = 0;
        int[] logs = new int[3], wet = new int[3], beside = new int[3], level = new int[5];
        Map<String, Integer> laid = new java.util.TreeMap<>();
        Set<Long> roads = new HashSet<>();
        Bog[] bogs = {new Bog(0), new Bog(1), new Bog(2)};
        for (int tj = -3; tj <= 3; tj++) for (int ti = -3; ti <= 3; ti++) {
            int tx = (Math.floorDiv(s.x(), T) + ti) * T, tz = (Math.floorDiv(s.z(), T) + tj) * T;
            RoadTile r = RoadTile.tile(tx, tz);
            Terrain t = Terrain.tile(tx, tz);
            Set<Long> road = new HashSet<>();
            for (RoadTile.Pass p : r.passes) for (int i = 0; p.line != null && i < p.line.n; i++) {
                if (p.line.spanAt(i) != null) continue;
                int x0 = (int) Math.floor(p.line.x[i]), z0 = (int) Math.floor(p.line.z[i]);
                for (int z = z0 - 5; z <= z0 + 5; z++) for (int x = x0 - 5; x <= x0 + 5; x++)
                    if (x >= tx && z >= tz && x < tx + T && z < tz + T && Math.hypot(x + 0.5 - p.line.x[i], z + 0.5 - p.line.z[i]) < p.line.halfAt(i) - 0.45
                            && t.wy[t.i(x, z)] == Terrain.DRY) road.add(BlockPos.asLong(x, 0, z));
            }
            columns += road.size();
            roads.addAll(road);
            for (int q = 0; q < 3; q++) {
                Bog w = bogs[q];
                for (int c = 0; c < T / 16 * (T / 16); c++) {
                    w.chunkX = (tx >> 4) + c % (T / 16);
                    w.chunkZ = (tz >> 4) + c / (T / 16);
                    r.draw(w, w.chunkX, w.chunkZ);
                }
                if (q == 0) for (long k : road) if (!r.near(BlockPos.getX(k), BlockPos.getZ(k), 0)) free++;
            }
        }
        for (int q = 0; q < 3; q++) for (long k : roads) {
            Bog w = bogs[q];
            int x = BlockPos.getX(k), z = BlockPos.getZ(k), g = Bog.ground(x, z), y = g + 3;
            while (y > g - 5 && w.get(x, y, z).isAir()) y--;
            BlockState b = w.get(x, y, z);
            if (b.is(BlockTags.LOGS)) logs[q]++;
            if (b.is(Blocks.WATER)) {
                wet[q]++;
                continue;
            }
            // (a half step counts with the block it lies on)
            int feet = b.isCollisionShapeFullBlock(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO) ? y + 1 : y;
            if (q == 1 && w.pool(x, z)) {
                level[Math.max(-2, Math.min(2, feet - g)) + 2]++;
                if (!b.is(BlockTags.LOGS)) laid.merge(b.getBlock().getName().getString(), 1, Integer::sum);
            }
            boolean runs = false;
            for (int d = 0; d < 4; d++) for (int up = 0; up < 3; up++) runs |= w.get(x + (d == 0 ? 1 : d == 1 ? -1 : 0), feet + up, z + (d == 2 ? 1 : d == 3 ? -1 : 0)).is(Blocks.WATER);
            if (runs) beside[q]++;
        }
        System.out.println(columns + " columns in the middle of roads through a bog; the tiles do not claim " + free + " of them for the road");
        System.out.println("the way against the surface of the pool it goes over: 2 or more lower " + level[0] + ", 1 lower " + level[1] + ", as high " + level[2] + ", 1 higher " + level[3] + ", more " + level[4]
                + "; other than logs there: " + laid);
        boolean ok = true;
        for (String[] c : new String[][]{
                {"" + (columns > 5000 && logs[0] > columns / 2 && free < columns / 200), "without pools " + logs[0] + " of them are logs, " + wet[0] + " water"},
                {"" + (logs[1] == logs[0] && wet[1] <= free), "with pools one block deep there before, " + logs[1] + " are logs, " + wet[1] + " water"},
                {"" + (beside[1] == 0), "water that would run onto the road stands beside " + beside[1] + " of them"},
                {"" + (wet[2] > columns / 10), "a pond two blocks deep stays: " + wet[2] + " water"}}) {
            System.out.println((c[0].equals("true") ? "PASS " : "FAIL ") + c[1]);
            ok &= c[0].equals("true");
        }
        System.out.println(ok ? "ALL PASS" : "FAILED");
        System.exit(ok ? 0 : 1);
    }
}
