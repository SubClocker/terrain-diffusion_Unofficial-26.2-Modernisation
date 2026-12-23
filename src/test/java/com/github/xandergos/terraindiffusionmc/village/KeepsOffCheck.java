package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.periglacial.ColdGroundFeature;
import com.github.xandergos.terraindiffusionmc.worldgen.periglacial.ColdTerrain;
import com.github.xandergos.terraindiffusionmc.worldgen.wetland.PeatBog;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Self-checking test (run its main with a folder to play in): on the made-up coast of {@link CoastLightsCheck} the first chunk
 * that is made near a farm by itself, a country road or a light knows of it before its first feature is placed. Every column of
 * the chunk is asked, for a needle of rock, a boulder (three blocks round) and a hollow (nine), and compared with what lies there
 * in the end. The roads are asked from the next tile of the map. And no stone ring, frost crack, bog or bog pool lies in a village
 * in the cold where people built or till the ground.
 */
public class KeepsOffCheck {
    private static final int SCALE = 8, R = 16 * 256 * SCALE;
    private static int bad, shown;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    private static void forget() {
        SettlementPlanner.clearCache();
        RoadTile.clear();
        SettlementVeto.clear();
        LightStand.clear();
    }

    /** What lies in a column once everything near is known: built, trodden or tilled. */
    private static boolean lies(int x, int z) {
        RoadTile r = RoadTile.of(x >> 4, z >> 4);
        if (r.near(x, z, 0) || LightStand.keepsOff(x, z, false)) return true;
        for (SettlementIndex.Placed pl : SettlementPlacer.near(x, z, 14)) {
            SettlementPlan p = SettlementPlanner.plan(pl.s());
            if (!p.rejected && (p.kindAt(x - pl.shiftX(), z) != Layout.NONE || p.land.farmNear(x, z, pl.shiftX(), 0) || p.land.tilled(x - pl.shiftX(), z, 0))) return true;
        }
        return false;
    }

    /** Asks for the chunk at a block as the first one of the world there; {what lies in it, not known without asking first, needle, boulder, hollow missed}. */
    private static int[] ask(int bx, int bz) {
        int x0 = bx & ~15, z0 = bz & ~15;
        int[] n = new int[5];
        boolean[][] got = new boolean[4][256];
        forget();
        for (int i = 0; i < 256; i++) got[3][i] = SettlementVeto.vetoed(x0 + i % 16, z0 + i / 16, true);
        SettlementFeature.before(x0, z0);
        for (int i = 0; i < 256; i++) {
            int x = x0 + i % 16, z = z0 + i / 16;
            got[0][i] = SettlementVeto.vetoed(x, z, true);
            got[1][i] = SettlementVeto.used(x, z, 3);
            got[2][i] = SettlementVeto.used(x, z, 9);
        }
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) SettlementFeature.before(x0 + 16 * dx, z0 + 16 * dz);
        boolean[] lies = new boolean[40 * 40];
        for (int i = 0; i < lies.length; i++) lies[i] = lies(x0 - 12 + i % 40, z0 - 12 + i / 40);
        for (int i = 0; i < 256; i++) {
            int at = (i / 16 + 12) * 40 + i % 16 + 12;
            if (lies[at]) {
                n[0]++;
                if (!got[3][i]) n[1]++;
                if (!got[0][i]) n[2]++;
            }
            if (!got[1][i] && any(lies, at, -3, 1)) n[3]++;
            if (!got[2][i] && any(lies, at, -8, 7)) n[4]++;
            if (shown < 12 && (lies[at] && !got[0][i] || !got[1][i] && any(lies, at, -3, 1) || !got[2][i] && any(lies, at, -8, 7))) {
                shown++;
                System.out.println("  at " + (x0 + i % 16) + " " + (z0 + i / 16) + (lies[at] ? " something lies" : " free") + ", needle " + got[0][i] + ", boulder " + got[1][i] + ", hollow " + got[2][i]);
            }
        }
        return n;
    }

    private static boolean any(boolean[] lies, int at, int from, int to) {
        for (int z = from; z <= to; z++) for (int x = from; x <= to; x++) if (lies[at + 40 * z + x]) return true;
        return false;
    }

    private static void all(String what, List<int[]> chunks) {
        int[] sum = new int[5];
        int with = 0;
        for (int[] c : chunks) {
            int[] n = ask(c[0], c[1]);
            if (n[0] > 0) with++;
            for (int i = 0; i < 5; i++) sum[i] += n[i];
        }
        System.out.println(what + ": " + 256 * chunks.size() + " columns asked; " + chunks.stream().map(c -> c[0] + " " + c[1]).toList() + " " + chunks.size() + " first chunks, " + with + " with something in them, " + sum[0] + " columns built or tilled, of which " + sum[1] + " are not known unless the plans are made first");
        check(what + ": needles " + sum[2] + ", boulders " + sum[3] + ", hollows " + sum[4] + " where something lies", sum[0] > 0 && sum[2] + sum[3] + sum[4] == 0);
    }

    private static int height(int x, int z) {
        return com.github.xandergos.terraindiffusionmc.world.HeightConverter.seaLevel() + 12 + (int) Math.round(3 * Math.sin(x / 170.0) * Math.cos(z / 210.0));
    }

    private static Terrain plain(int tx, int tz, int n) {
        Terrain t = new Terrain(tx, tz, n, n);
        for (int i = 0; i < n * n; i++) {
            t.g[i] = (short) height(tx + i % n, tz + i / n);
            t.biome[i] = 25;
        }
        return t;
    }

    private static Country.Sheet plain(int x0, int z0) {
        Country.Sheet s = new Country.Sheet();
        for (int o = 0; o < Country.K * Country.K; o++) {
            s.g[o] = height(x0 + o % Country.K * Country.C + Country.C / 2, z0 + o / Country.K * Country.C + Country.C / 2);
            s.water[o] = Country.DRY;
        }
        return s;
    }

    private static void places(int want, List<int[]> farms, List<int[]> roads) {
        int T = Terrain.size(), plans = 0, refused = 0;
        for (SettlementIndex.Placed pl : SettlementIndex.in(0, 0, R, R)) {
            if (farms.size() >= want && roads.size() >= want || plans >= 24) break;
            if (pl.shiftX() != 0) continue;
            plans++;
            SettlementPlan p = SettlementPlanner.plan(pl.s());
            if (p.rejected) {
                refused++;
                continue;
            }
            for (Homestead.Spot s : p.land.steads)
                if (farms.size() < want && Homestead.of(p, s, 0) != Homestead.NONE) farms.add(new int[]{(int) s.x(), (int) s.z()});
            search:
            for (int k = 0; k < 4 && roads.size() < want; k++) {
                RoadTile r = RoadTile.of((p.centreX >> 4) + (k % 2 * 2 - 1) * (T >> 4), (p.centreZ >> 4) + (k / 2 * 2 - 1) * (T >> 4));
                if (r.kind == null) continue;
                for (int i = 3; i < T - 3; i++) {
                    if (r.kind[i * T] != Layout.NONE) {
                        roads.add(new int[]{r.x0 - 1, r.z0 + i});
                        break search;
                    }
                    if (r.kind[i] != Layout.NONE) {
                        roads.add(new int[]{r.x0 + i, r.z0 - 1});
                        break search;
                    }
                }
            }
        }
        System.out.println(plans + " places planned, " + refused + " refused");
    }

    /** Frost patterns and bogs in the chunks of one village, as if it lay in the cold: how many columns they change, and how many of those people use. */
    private static void cold() throws Exception {
        for (Block b : BuiltInRegistries.BLOCK) tags(b, b == Blocks.GRASS_BLOCK || b == Blocks.DIRT ? Set.of(BlockTags.SUBSTRATE_OVERWORLD) : Set.of());
        SettlementPlan village = null;
        for (SettlementIndex.Placed pl : SettlementIndex.in(0, 0, R, R)) {
            if (pl.shiftX() != 0) continue;
            village = SettlementPlanner.plan(pl.s());
            if (!village.rejected) break;
        }
        if (village == null || village.rejected) throw new AssertionError("no village");
        int cx = village.centreX & ~15, cz = village.centreZ & ~15;
        for (int i = 0; i < 25; i++) SettlementFeature.before(cx + 16 * (i % 5 - 2), cz + 16 * (i / 5 - 2));
        for (TDBiome biome : COLD) {
            Map<Long, BlockState> set = drawn(biome, cx, cz);
            Map<Long, Integer> top = new HashMap<>();
            set.forEach((k, b) -> top.merge((long) BlockPos.getX(k) << 32 | BlockPos.getZ(k) & 0xffffffffL, BlockPos.getY(k) - ground(BlockPos.getX(k), BlockPos.getZ(k)) + 1, Math::max));
            int on = 0, beside = 0, highest = 0;
            for (Map.Entry<Long, Integer> e : top.entrySet()) {
                int x = (int) (e.getKey() >> 32), z = (int) (long) e.getKey();
                highest = Math.max(highest, e.getValue());
                if (lies(x, z)) on++;
                else if (e.getValue() > 0) for (int k = 0; k < 9; k++) if (lies(x + k % 3 - 1, z + k / 3 - 1)) {
                    beside++;
                    break;
                }
            }
            int pools = 0, there = 0, close = 0;
            for (Map.Entry<Long, BlockState> e : set.entrySet()) if (e.getValue().is(Blocks.WATER)) {
                int x = BlockPos.getX(e.getKey()), z = BlockPos.getZ(e.getKey());
                pools++;
                if (lies(x, z)) there++;
                else for (int k = 0; k < 25; k++) if (lies(x + k % 5 - 2, z + k / 5 - 2)) {
                    close++;
                    break;
                }
            }
            check(biome.path + " in a village (" + pools + " blocks of water, " + there + " of them where people built or till and " + close + " within two blocks of that): of " + top.size() + " columns that change in 25 chunks " + on + " lie where people built or till, and " + beside + " rise right beside that; the ground rises up to " + highest + " blocks", !top.isEmpty() && on + beside + close == 0);
        }
    }

    private static TDBiome[] COLD = {TDBiome.STRING_BOG, TDBiome.PEAT_BOG, TDBiome.WET_SEDGE_TUNDRA, TDBiome.HIGH_ARCTIC_TUNDRA};

    /**
     * The same where nobody is near, on land: there it must go on as ever. Three places for each biome that have all it can have:
     * pools for the bogs and the wet tundra, stone rings and frost cracks for the high Arctic. The sums are for comparing one
     * version of the code with another.
     */
    private static void open() throws Exception {
        for (Block b : BuiltInRegistries.BLOCK) tags(b, b == Blocks.GRASS_BLOCK || b == Blocks.DIRT ? Set.of(BlockTags.SUBSTRATE_OVERWORLD) : Set.of());
        List<int[]> places = new ArrayList<>();
        for (int n = 0; n < 400 && places.size() < 24; n++) {
            int x = (n % 20 - 10) * 1024, z = (n / 20 - 10) * 1024;
            boolean fits = true;
            for (int i = 0; i < 25 && fits; i++) fits = ground(x + 16 * (i % 5 - 2), z + 16 * (i / 5 - 2)) > com.github.xandergos.terraindiffusionmc.world.HeightConverter.seaLevel();
            for (int i = 0; i < 25 && fits; i++) fits = !SettlementVeto.ready(x + 16 * (i % 5 - 2), z + 16 * (i / 5 - 2));
            if (fits) places.add(new int[]{x, z});
        }
        for (TDBiome biome : COLD) {
            int found = 0;
            for (int[] at : places) {
                if (found == 3) break;
                Map<Long, BlockState> set = drawn(biome, at[0], at[1]);
                Set<Long> columns = new HashSet<>();
                long sum = 0;
                int pools = 0, stones = 0, cracks = 0;
                for (Map.Entry<Long, BlockState> e : set.entrySet()) {
                    sum += (e.getKey() * 31 + e.getValue().toString().hashCode()) * 0x9E3779B97F4A7C15L;
                    columns.add((long) BlockPos.getX(e.getKey()) << 32 | BlockPos.getZ(e.getKey()) & 0xffffffffL);
                    BlockState b = e.getValue();
                    if (b.is(Blocks.WATER)) pools++;
                    if (b.is(Blocks.GRAVEL) || b.is(Blocks.COBBLESTONE) || b.is(Blocks.STONE) || b.is(Blocks.ANDESITE)) stones++;
                    if (b.is(Blocks.MUD) || b.is(Blocks.MUDDY_MANGROVE_ROOTS)) cracks++;
                }
                boolean all = biome == TDBiome.HIGH_ARCTIC_TUNDRA ? stones > 0 && cracks > 0 : pools > 0;
                if (all) found++;
                System.out.println((all ? "" : "not all of it here: ") + biome.path + " with nobody near, 25 chunks at " + at[0] + " " + at[1] + ": " + columns.size() + " columns, " + set.size() + " blocks set (water " + pools + ", stones " + stones + ", mud " + cracks + "), sum " + Long.toHexString(sum));
            }
            check(biome.path + " with nobody near: " + found + " places that have all of it", found == 3);
        }
    }

    /** The ground of the map, whether anybody has asked for that tile yet or not. */
    private static int ground(int x, int z) {
        int n = Terrain.size();
        Terrain t = Terrain.tile(Math.floorDiv(x, n) * n, Math.floorDiv(z, n) * n);
        return t.g[t.i(x, z)];
    }

    /** What the frost and the bogs set in the 25 chunks round a place. */
    private static Map<Long, BlockState> drawn(TDBiome biome, int cx, int cz) throws ReflectiveOperationException {
        Field kept = PeatBog.class.getDeclaredField("CACHE");
        kept.setAccessible(true);
        ((Map<?, ?>) kept.get(null)).clear();
        Map<Long, BlockState> set = new HashMap<>();
        WorldGenLevel level = level(set);
        ColdTerrain land = land(biome);
        for (String part : new String[]{"patterned", "bogs"}) {
            Method m = ColdGroundFeature.class.getDeclaredMethod(part, WorldGenLevel.class, ColdTerrain.class, int.class, int.class);
            m.setAccessible(true);
            for (int i = 0; i < 25; i++) m.invoke(null, level, land, cx + 16 * (i % 5 - 2), cz + 16 * (i / 5 - 2));
        }
        return set;
    }

    private static void tags(Block b, Set<TagKey<Block>> tags) throws ReflectiveOperationException {
        Method m = Holder.Reference.class.getDeclaredMethod("bindTags", java.util.Collection.class);
        m.setAccessible(true);
        m.invoke(b.builtInRegistryHolder(), tags);
    }

    /** Grass on the ground of the map, and what has been set. */
    private static WorldGenLevel level(Map<Long, BlockState> set) {
        return (WorldGenLevel) Proxy.newProxyInstance(KeepsOffCheck.class.getClassLoader(), new Class<?>[]{WorldGenLevel.class}, (o, m, a) -> switch (m.getName()) {
            case "getHeight" -> ground((Integer) a[1], (Integer) a[2]);
            case "getBlockState" -> {
                BlockPos p = (BlockPos) a[0];
                BlockState b = set.get(p.asLong());
                int y = ground(p.getX(), p.getZ());
                yield b != null ? b : (p.getY() >= y ? Blocks.AIR : p.getY() == y - 1 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState();
            }
            case "setBlock" -> {
                set.put(((BlockPos) a[0]).asLong(), (BlockState) a[1]);
                yield true;
            }
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    private static ColdTerrain land(TDBiome biome) {
        return new ColdTerrain() {
            @Override
            public float heightM(int x, int z) {
                float plane = 200f + 0.01f * x + 0.004f * z;
                if (biome != TDBiome.WET_SEDGE_TUNDRA) return plane;
                // small hollows with a flat floor, where its pools lie
                double away = Math.hypot(Math.floorMod(x + 8, 32) - 16, Math.floorMod(z + 8, 32) - 16);
                return plane + 2 * (float) Math.clamp((away - 13) / 3, 0, 1);
            }

            @Override
            public boolean water(int x, int z) {
                return false;
            }

            @Override
            public TDBiome biome(int x, int z) {
                return biome;
            }

            @Override
            public boolean climate(int x, int z, float[] out) {
                out[0] = -7;
                out[1] = 11;
                out[2] = 500;
                return true;
            }

            @Override
            public double metresPerBlock() {
                return 30.0 / SCALE;
            }

            @Override
            public long seed() {
                return 7;
            }
        };
    }

    public static void main(String[] args) throws Exception {
        SettlementListCheck.game(Path.of(args[0]));
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        java.lang.reflect.Field f = WorldScaleManager.class.getDeclaredField("currentScale");
        f.setAccessible(true);
        f.set(null, SCALE);
        CoastLightsCheck.world();
        SettlementIndex.open(null, null);
        Terrain.source = LightStandCheck::tile;
        Country.source = LightStandCheck::sheet;
        Trades.rock = (x, z) -> y -> Blocks.STONE.defaultBlockState();
        int want = args.length > 1 ? Integer.parseInt(args[1]) : 4;
        String part = args.length > 2 ? args[2] : "all";

        // lights by themselves
        List<int[]> at = new ArrayList<>();
        if (part.equals("all") || part.equals("lights")) for (CoastLights.Light l : CoastLights.in(0, 0, R, R)) {
            if (at.size() >= want) break;
            if (l.kind() == CoastLights.Kind.HARBOUR) continue;
            CoastLights.Site s = CoastLights.onGround(l);
            if (s == null) continue;
            boolean stands = false;
            for (CoastLights.Alone q : LightStand.near(s.x() >> 4, s.z() >> 4)) stands |= q.site().light().equals(l) && !LightStand.standing(q).isEmpty();
            if (stands) at.add(new int[]{s.x(), s.z()});
        }
        if (part.equals("all") || part.equals("lights")) all("lights", at);
        if (!part.equals("all") && !part.equals("land")) {
            if (args.length > 3) COLD = new TDBiome[]{TDBiome.valueOf(args[3])};
            if (part.equals("cold")) cold();
            if (part.equals("cold") || part.equals("open")) open();
            if (part.equals("village")) cold();
            if (bad > 0) throw new AssertionError(bad + " failed");
            return;
        }

        // farms by themselves, and the roads of the tiles round their places where they run by a border; on rolling ground, and where that has too few on a plain
        List<int[]> farms = new ArrayList<>(), roads = new ArrayList<>();
        for (int land = 0; land < 2; land++) {
            if (land == 1) {
                if (farms.size() >= want && roads.size() >= want) break;
                System.out.println("on the rolling ground " + farms.size() + " farms and " + roads.size() + " roads; the rest on a plain");
                Terrain.source = KeepsOffCheck::plain;
                Country.source = KeepsOffCheck::plain;
                Terrain.clear();
                forget();
                farms.clear();
                roads.clear();
            }
            places(want, farms, roads);
        }
        all("farms by themselves", farms);
        all("roads, from the next tile", roads);
        cold();
        open();

        if (bad > 0) throw new AssertionError(bad + " failed");
        System.out.println("KeepsOffCheck passed");
    }
}
