package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;

import static com.github.xandergos.terraindiffusionmc.village.Things.b;
import static com.github.xandergos.terraindiffusionmc.village.Things.s;

/**
 * Life in the streets: what stands against the houses' walls, hangs on them and crosses from one to the other. Each building
 * is drawn once into a map before anything is chosen, so that a bench finds a stretch of bare wall, a lamp a stone to hang
 * from and a washing line two walls that face each other. Things stand on the strip under the eaves, against the wall, and
 * never on the way; streets under five blocks wide carry their lamps on the walls. How much there is follows from the rank of
 * the street, the wealth of the place and of the house; quiet lanes have little.
 */
final class StreetLife {
    private final PlanFurniture f;
    private final Layout l;
    private final Palette pal;
    private final int n;
    private final Tradition tr;
    /** The outer blocks of all buildings, up to eight above their floors. */
    private final Long2ObjectOpenHashMap<BlockState> built = new Long2ObjectOpenHashMap<>();
    /** Places on walls for a lantern: x, y of the bracket, z, direction away from the wall, used. */
    private final List<int[]> hooks = new ArrayList<>();
    private final List<int[]> lit = new ArrayList<>(), over = new ArrayList<>();
    /** Fountains at house walls so far. */
    private int fountains;
    /** For tools: piles of wood and barrels one, two and three long, as drawn and as they found room; beds with bushes and beds with flowers alone. */
    private final int[] piles = new int[6], beds = new int[2];

    String drawn() {
        return "piles 1, 2, 3 long drawn " + piles[0] + " " + piles[1] + " " + piles[2] + ", laid " + piles[3] + " " + piles[4] + " " + piles[5] + "; beds with bushes " + beds[0] + ", with flowers " + beds[1];
    }

    StreetLife(PlanFurniture f, int n) {
        this.f = f;
        this.l = f.l;
        this.pal = f.pal;
        this.n = n;
        this.tr = f.pal.tradition();
    }

    // ================================================================================================ the walls

    private static long key(int x, int y, int z) {
        return BlockPos.asLong(x, y, z);
    }

    /** Somebody the houses are drawn with: where he stands and whose house it is. */
    private record Person(long at, Plot of) {
    }

    /** One for each bed, and those who work in a building without beds. */
    private final List<Person> asleep = new ArrayList<>(), working = new ArrayList<>();

    /**
     * Not every bed is taken: a place starts with nine people for ten beds, those who work in a mill or a hall counted, so
     * that travellers can settle and families can grow. The others are left out, first one of a larger household.
     */
    private void census() {
        int beds = asleep.size(), people = beds == 0 ? working.size() : Math.max(1, beds * 9 / 10), stay = Math.min(beds, Math.max((beds + 1) / 2, people - working.size()));
        f.p.beds = beds;
        java.util.Comparator<Person> lot = java.util.Comparator.<Person>comparingLong(a -> SettlementIndex.mix(a.at, 9, 10)).thenComparingLong(a -> a.at);
        asleep.sort(lot);
        working.sort(lot);
        java.util.Map<Plot, Integer> left = new java.util.IdentityHashMap<>();
        for (Person a : asleep) left.merge(a.of, 1, Integer::sum);
        for (int most = 4; most >= 0; most--)   // from the largest households first
            for (Person a : asleep) {
                if (beds <= stay) break;
                if (left.get(a.of) <= most || f.p.away.contains(a.at)) continue;
                f.p.away.add(a.at);
                left.merge(a.of, -1, Integer::sum);
                beds--;
            }
        for (int k = 0; k < working.size() - Math.max(0, people - stay); k++) f.p.away.add(working.get(k).at);
    }

    void probe() {
        for (Plot q : f.plots) {
            if (q.gone || q.type.ownGround()) continue;
            f.standing(q);
            BuildingSite b = q.site(f.t, f.p.palette, n);
            int x0 = q.minX - 1, z0 = q.minZ - 1, x1 = q.minX + q.sizeX(), z1 = q.minZ + q.sizeZ(), y0 = q.gy, y1 = q.gy + 8;
            BuildingCatalogue.build(b, new BlockSink() {
                public boolean writable(int x, int z) {
                    return x >= x0 && x <= x1 && z >= z0 && z <= z1;
                }

                public BlockState get(int x, int y, int z) {
                    BlockState s = built.get(key(x, y, z));
                    return s == null ? Overlay.AIR : s;
                }

                public void set(int x, int y, int z, BlockState s) {
                    if (y < y0 || y > y1 || !writable(x, z) || x >= x0 + 5 && x <= x1 - 5 && z >= z0 + 5 && z <= z1 - 5) return;
                    if (s.isAir()) built.remove(key(x, y, z));
                    else built.put(key(x, y, z), s);
                }

                public int surface(int x, int z) {
                    return f.t.ground(x, z);
                }

                public int waterSurface(int x, int z) {
                    return f.t.in(x, z) && f.t.wet(x, z) ? f.t.wy[f.t.i(x, z)] : Integer.MIN_VALUE;
                }

                public int minY() {
                    return -64;
                }

                public int maxY() {
                    return 320;
                }

                public void spawnVillager(double x, double y, double z, String profession) {
                    (profession == null ? asleep : working).add(new Person(key((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)), q));
                }
            });
        }
        census();
        for (var e : built.long2ObjectEntrySet()) if (e.getValue().getBlock() instanceof LanternBlock) lit.add(new int[]{BlockPos.getX(e.getLongKey()), BlockPos.getY(e.getLongKey()), BlockPos.getZ(e.getLongKey())});
        lit.sort((a, c) -> a[0] != c[0] ? a[0] - c[0] : a[2] != c[2] ? a[2] - c[2] : a[1] - c[1]);
    }

    private boolean wall(int x, int y, int z) {
        BlockState s = built.get(key(x, y, z));
        return s != null && s.isSolidRender();
    }

    /** Whether a house has a doorstep there: who stands on it needs the room a lantern would take. */
    private boolean step(int x, int y, int z) {
        BlockState s = built.get(key(x, y, z));
        return s != null && (s.isSolidRender() || s.getBlock() instanceof StairBlock || s.getBlock() instanceof SlabBlock);
    }

    private boolean air(int x, int y, int z) {
        BlockState s = l.o.get(x, y, z);
        return !built.containsKey(key(x, y, z)) && (s == null || s.isAir());
    }

    // ================================================================================================ before one house

    /** The foot of a house's front: by column the row before the wall that is free, {@link #NO} where there is none. */
    private static final int NO = -99;

    void run() {
        List<int[]> waters = new ArrayList<>(f.waters);
        for (Plot q : f.plots) {
            if (q.gone || q.type.ownGround() || q.type == BuildingType.MARKET_HALL || q.type == BuildingType.MARKET_STALL || q.type == BuildingType.WELL) continue;
            house(q, waters);
        }
        across();
        trees();
        nooks(waters);
        terraces();
        strips();
        drains();
        shrine();
    }

    /**
     * How far the life of each street has come and how it is kept. This is the only place that decides it: all that follows
     * reads {@link Way#stage} and {@link Way#upkeep}, so that both can change in a living village.
     */
    static void develop(PlanFurniture f, int n) {
        for (Way w : f.ways) {
            Plaza.Row r = new Plaza.Row(SettlementIndex.mix(f.s.seed(), 0x5B, w.owner));
            double v = 2 * f.wealth + Math.max(-0.5, Math.min(1.3, (n - 8) / 34.0)) + (f.paved ? 0.7 : -0.3) + (w.rank <= 0 ? 0.9 : w.rank == 1 ? 0.2 : -0.7) + 0.8 * (r.next() - 0.5);
            if (w.link != null && w.fronts.size() < 3) v -= 1;
            w.stage = (int) Math.max(0, Math.min(f.paved ? 5 : 3, v));
            w.upkeep = Math.max(0.05, Math.min(1, 0.3 + 0.5 * f.wealth + 0.5 * (r.next() - 0.5)));
        }
        // a terrace is a side street with one row of houses
        for (Way w : f.lines) if (w.hill) {
            Plaza.Row r = new Plaza.Row(SettlementIndex.mix(f.s.seed(), 0x5C, SettlementIndex.mix(11, (long) w.r.x[0], (long) w.r.z[0])));
            double v = 2 * f.wealth + Math.max(-0.5, Math.min(1.3, (n - 8) / 34.0)) + (f.paved ? 0.9 : -0.1) + 0.8 * (r.next() - 0.5);
            w.stage = (int) Math.max(0, Math.min(f.paved ? 5 : 3, v));
            w.upkeep = Math.max(0.05, Math.min(1, 0.3 + 0.5 * f.wealth + 0.5 * (r.next() - 0.5)));
        }
        // the houses round a square live with it
        for (Way w : f.lines) if (w.plaza != null) {
            w.stage = Math.max(1, w.plaza.stage);
            w.upkeep = w.plaza.upkeep;
        }
    }

    private void house(Plot q, List<int[]> waters) {
        Plaza.Row r = new Plaza.Row(SettlementIndex.mix(q.seed, 0x57, 3));
        int fw = q.type.frontWall, w = q.w;
        int[] foot = new int[w];
        for (int lx = 0; lx < w; lx++) {
            foot[lx] = NO;
            for (int lz = 0; lz <= Math.min(q.d - 1, fw + 1); lz++) {
                int x = q.wx(lx, lz), z = q.wz(lx, lz);
                if (!wall(x, q.gy, z) || !wall(x, q.gy + 1, z)) {
                    if (built.containsKey(key(x, q.gy, z))) break;   // something of the house's own stands there
                    continue;
                }
                int cx = q.wx(lx, lz - 1), cz = q.wz(lx, lz - 1);
                if (cell(q, cx, cz)) foot[lx] = lz - 1;
                break;
            }
            // a bracket goes three blocks up, clear of doors and windows
            for (int lz = 0; lz <= Math.min(q.d - 1, fw + 1); lz++) {
                int x = q.wx(lx, lz), z = q.wz(lx, lz), hx = q.wx(lx, lz - 1), hz = q.wz(lx, lz - 1);
                if (!wall(x, q.gy + 3, z)) {
                    if (built.containsKey(key(x, q.gy + 3, z))) break;
                    continue;
                }
                if (air(hx, q.gy + 3, hz) && air(hx, q.gy + 2, hz) && !step(hx, q.gy, hz) && lx > 0 && lx < w - 1) hooks.add(new int[]{hx, q.gy + 3, hz, q.facing.get2DDataValue(), 0});
                break;
            }
        }
        thresholds(q, r);
        if (q.way == null) return;
        int stage = q.way.stage;
        double half = q.way.plaza != null ? 9 : q.way.r == null ? 2.5 : q.way.r.p.half;
        boolean lane = half < 2;
        // a narrow or poor street has nothing but what its people work with
        double much = (lane ? 0.1 : 0.15) + (lane ? 0.1 : 0.21) * stage + 0.25 * (q.wealth - 1) - (q.repair < 2 ? 0.3 : 0) - (q.way.upkeep < 0.3 ? 0.2 : 0);
        int want = (int) (much * w / 7.0 + r.next());
        boolean shop = q.type == BuildingType.SHOP_HOUSE || q.type == BuildingType.BAKEHOUSE || q.type == BuildingType.CORNER_HOUSE || q.type == BuildingType.TENEMENT, inn = q.type == BuildingType.TAVERN || q.type == BuildingType.INN || q.type == BuildingType.HOTEL,
                work = q.type == BuildingType.SMITHY || q.type.farm() || q.type == BuildingType.WAREHOUSE || q.type == BuildingType.NET_SHED;
        boolean live = q.type.dwelling() || shop || inn, wet = tr == Tradition.WET_HILLS || tr == Tradition.TROPICS || tr == Tradition.COAST || tr == Tradition.INLAND;
        // water for the street: a basin at a house wall, where none is near
        if (live && f.paved && w >= 9 && fountains < n / 16 && r.next() < 0.5) {
            int lx = stretch(foot, r, 5, 1);
            if (lx != NO && foot[lx] == 1 && far(waters, q.wx(lx + 2, 0), q.wz(lx + 2, 0), 27)) {
                int x = q.wx(lx + 2, 1), z = q.wz(lx + 2, 1);
                Things.wallFountain(l, x, z, q.gy, q.facing, pal);
                waters.add(new int[]{x, z});
                fountains++;
                use(q, foot, lx, 5);
            }
        }
        if (live || q.type == BuildingType.TOWN_HALL) green(q, foot, r, stage, lane, inn);
        boolean[] done = new boolean[7];
        for (int k = 0, put = 0; k < 12 && put < want; k++) {
            boolean calm = stage >= 2 && !lane;
            double[] c = {!calm ? 0 : live ? 1.6 : inn ? 2 : 0.2, shop ? 2.2 : inn || work ? 1.6 : 0.2, shop || inn ? 0.9 : live ? 0.35 : 0,
                    live && (tr == Tradition.HIGHLAND || tr == Tradition.BOREAL || tr == Tradition.WET_HILLS || tr == Tradition.INLAND) ? lane ? 1 : 0.5 : 0, wet && live && !lane ? 0.8 : 0, work || shop && r.next() < 0.3 ? 1.1 : 0.1, w > 6 ? 0.45 : 0.2};
            double sum = 0, u = r.next();
            for (int e = 0; e < c.length; e++) sum += done[e] ? 0 : c[e];
            int what = 0;
            for (int e = 0; e < c.length; e++) if (!done[e] && (u -= c[e] / sum) < 0) {
                what = e;
                break;
            }
            if (done[what]) break;
            done[what] = true;
            if (thing(what, q, foot, r)) put++;
        }
    }

    /**
     * What grows before a house, in the ground against its wall: beds of one to three bushes where three blocks of way stay free
     * before them. A pair of trees in tubs only beside the door of an inn, a hall or a rich house.
     */
    private void green(Plot q, int[] foot, Plaza.Row r, int stage, boolean lane, boolean inn) {
        double u = r.next(), v = r.next();
        int[] d = front(q);
        if (stage >= 3 && d != null && (q.wealth == 2 || inn || q.type == BuildingType.TOWN_HALL) && u < 0.45 && Greens.tubs(pal, f.p.tAnn)) for (int k = 2; k < 4; k++) {
            int a = d[0] - k, b = d[0] + k;
            if (a < 0 || b >= q.w || foot[a] == NO || foot[a] != foot[b] || open(q, a, foot[a]) < 3 || open(q, b, foot[b]) < 3) continue;
            if (!air(q.wx(a, foot[a]), q.gy + 3, q.wz(a, foot[a])) || !air(q.wx(b, foot[b]), q.gy + 3, q.wz(b, foot[b]))) continue;
            for (int lx : new int[]{a, b}) {
                Greens.tub(l, q.wx(lx, foot[lx]), q.wz(lx, foot[lx]), q.gy, pal, f.p.tAnn, q.seed);
                use(q, foot, lx, 1);
            }
            break;
        }
        if (stage < 2 || lane || q.repair < 1 || v > 0.16 + 0.13 * stage + 0.12 * (q.wealth - 1)) return;
        Direction al = SettlementPlanner.positive(q.facing.getClockWise());
        long h = SettlementIndex.mix(q.seed, 0x5C, 1);
        for (int k = 0, most = q.w >= 10 && stage >= 3 ? 2 : 1; k < most; k++) for (int len = 1 + (int) (r.next() * 3); len > 0; len--) {
            int a = stretch(foot, r, len, -1);
            if (a == NO) continue;
            boolean ok = true;
            for (int e = 0; e < len; e++) ok &= open(q, a + e, foot[a]) >= 3 && ground(q, a + e, foot[a]);
            if (!ok) continue;
            int e = q.wx(a + 1, 0) + q.wz(a + 1, 0) > q.wx(a, 0) + q.wz(a, 0) ? a : a + len - 1;
            Greens.bed(l, q.wx(e, foot[a]), q.wz(e, foot[a]), q.gy, al, len, pal, f.p.tAnn, h);
            // now and then a climber behind it, from the bush up to the eaves
            if (f.p.tAnn > 6 && !pal.arid() && r.next() < 0.3) {
                int lx = a + (int) (r.next() * len), high = 3 + (int) (r.next() * 3);
                BlockState vine = s(Blocks.VINE).setValue(VineBlock.getPropertyForFace(q.facing.getOpposite()), true);
                for (int up = 2; up < high; up++) {
                    if (!air(q.wx(lx, foot[a]), q.gy + up, q.wz(lx, foot[a])) || !wall(q.wx(lx, foot[a] + 1), q.gy + up, q.wz(lx, foot[a] + 1))) break;
                    l.o.set(q.wx(lx, foot[a]), q.gy + up, q.wz(lx, foot[a]), vine);
                }
            }
            use(q, foot, a, len);
            break;
        }
    }

    /** How many blocks one can walk straight out from a column before a house, up to 9; its own is not counted. */
    private int open(Plot q, int lx, int lz) {
        for (int k = 1; k < 10; k++) {
            int x = q.wx(lx, lz - k), z = q.wz(lx, lz - k);
            byte b = l.at(x, z);
            if (!l.walkable(x, z) && b != Layout.PLOT || !air(x, l.y(x, z), z) || Math.abs(l.y(x, z) - q.gy) > 1) return k - 1;
        }
        return 9;
    }

    /** Whether the block under a column is ground, where roots can go down. */
    private boolean ground(Plot q, int lx, int lz) {
        int x = q.wx(lx, lz), z = q.wz(lx, lz);
        return f.t.ground(x, z) >= q.gy - 1 && !f.t.wet(x, z);
    }

    /** Whether something may stand on a column before a house: under its eaves, or on a way that stays wide enough. */
    private boolean cell(Plot q, int x, int z) {
        if (!l.t.in(x, z) || l.taken(x, z) || f.over(x, z) || walked(x, z)) return false;
        for (int y = 0; y < 3; y++) if (!air(x, q.gy + y, z)) return false;
        byte k = l.at(x, z);
        return k == Layout.PLOT || k == Layout.YARD && l.y(x, z) == q.gy || f.room(x, z, 3) && l.y(x, z) == q.gy;
    }

    /** Where {@code len} columns of bare wall with one row before them lie together; the first of them, {@link #NO} without. */
    private static int stretch(int[] foot, Plaza.Row r, int len, int least) {
        int from = (int) (r.next() * foot.length);
        for (int e = 0; e < foot.length; e++) {
            int a = (from + e) % foot.length;
            if (a + len > foot.length || foot[a] < least) continue;
            boolean ok = true;
            for (int k = 1; k < len; k++) ok &= foot[a + k] == foot[a];
            if (ok) return a;
        }
        return NO;
    }

    private void use(Plot q, int[] foot, int lx, int len) {
        for (int k = lx; k < lx + len; k++) {
            l.take(q.wx(k, foot[k]), q.wz(k, foot[k]));
            foot[k] = NO;
        }
    }

    private boolean thing(int what, Plot q, int[] foot, Plaza.Row r) {
        int y = q.gy, least = -1;
        long h = r.own();
        // along the wall, from the lower to the higher coordinate
        Direction al = SettlementPlanner.positive(q.facing.getClockWise());
        switch (what) {
            case 0 -> {   // a bench
                int len = r.next() < 0.7 ? 2 : 3, a = stretch(foot, r, len, least);
                if (a == NO) return false;
                boolean stone = q.wealth == 2 && r.next() < 0.5 || pal.arid();
                for (int k = 0; k < len; k++) l.o.set(q.wx(a + k, foot[a]), y, q.wz(a + k, foot[a]), stone ? pal.dressedStairs().setValue(StairBlock.FACING, q.facing.getOpposite()) : pal.woodStairs().setValue(StairBlock.FACING, q.facing.getOpposite()));
                use(q, foot, a, len);
                return true;
            }
            case 1 -> {   // wares of the house
                int len = r.next() < 0.5 ? 1 : 2, a = stretch(foot, r, len, least);
                if (a == NO) return false;
                Wares.Goods g = q.type == BuildingType.WAREHOUSE ? Wares.Goods.CRATES : q.type.farm() ? Wares.Goods.HAY : r.next() < 0.6 ? Wares.Goods.BARRELS : Wares.Goods.CRATES;
                int x0 = Math.min(q.wx(a, foot[a]), q.wx(a + len - 1, foot[a])), z0 = Math.min(q.wz(a, foot[a]), q.wz(a + len - 1, foot[a]));
                Wares.stack(l, x0, z0, y, al == Direction.EAST ? len : 1, al == Direction.EAST ? 1 : len, q.facing, g, pal, h);
                use(q, foot, a, len);
                return true;
            }
            case 2 -> {   // flaps over the steps to the cellar
                int a = stretch(foot, r, 2, least);
                if (a == NO || l.at(q.wx(a, foot[a]), q.wz(a, foot[a])) != Layout.PLOT) return false;
                for (int k = 0; k < 2; k++) {
                    int x = q.wx(a + k, foot[a]), z = q.wz(a + k, foot[a]);
                    l.o.set(x, y - 2, z, pal.rubble());
                    l.o.set(x, y - 1, z, b("dark_oak_trapdoor").setValue(TrapDoorBlock.HALF, Half.TOP).setValue(TrapDoorBlock.OPEN, false).setValue(TrapDoorBlock.FACING, k == 0 ? q.facing.getCounterClockWise() : q.facing.getClockWise()));
                }
                use(q, foot, a, 2);
                return true;
            }
            case 3 -> {   // firewood
                int len = 2 + (int) (r.next() * 2), a = stretch(foot, r, len, least);
                if (a == NO) return false;
                int e = q.wx(a + 1, 0) + q.wz(a + 1, 0) > q.wx(a, 0) + q.wz(a, 0) ? a : a + len - 1;
                Decor.wood(l, q.wx(e, foot[a]), q.wz(e, foot[a]), y, al, len, pal, h);
                use(q, foot, a, len);
                return true;
            }
            case 4 -> {   // a creeper on the wall, its roots in a hole in the paving
                int len = 1 + (int) (r.next() * 3), a = stretch(foot, r, len, least);
                if (a == NO) return false;
                BlockState vine = s(Blocks.VINE).setValue(VineBlock.getPropertyForFace(q.facing.getOpposite()), true);
                for (int k = 0; k < len; k++) {
                    int x = q.wx(a + k, foot[a]), z = q.wz(a + k, foot[a]), top = 3 + (int) (r.next() * 4);
                    if (k == len / 2) l.o.set(x, y - 1, z, s(Blocks.ROOTED_DIRT));
                    for (int v = k == len / 2 ? 0 : 1 + (int) (r.next() * 2); v < top; v++) if (air(x, y + v, z) && wall(q.wx(a + k, foot[a] + 1), y + v, q.wz(a + k, foot[a] + 1))) l.o.set(x, y + v, z, vine);
                    else if (v > 0) break;
                }
                use(q, foot, a, len);
                return true;
            }
            case 5 -> {   // a handcart, where the street is wide enough
                for (int k = 0; k < 6; k++) {
                    int lx = 1 + (int) (r.next() * (q.w - 3)), lz = -1;
                    boolean ok = true;
                    for (int e = -1; e <= 2 && ok; e++) for (int c = -1; c <= 1 && ok; c++) {
                        int x = q.wx(lx + e, lz + c), z = q.wz(lx + e, lz + c);
                        ok = l.t.in(x, z) && !l.taken(x, z) && (l.at(x, z) == Layout.PLOT && lz + c >= 0 || l.walkable(x, z) && l.y(x, z) == y && (l.lv[l.t.i(x, z)] & 1) == 0 && l.stair[l.t.i(x, z)] == 0) && air(x, y, z) && air(x, y + 1, z);
                        for (int g = 1; g < 5 && ok && c == -1; g++) ok = l.walkable(q.wx(lx + e, lz - 1 - g), q.wz(lx + e, lz - 1 - g)) && !l.taken(q.wx(lx + e, lz - 1 - g), q.wz(lx + e, lz - 1 - g));
                    }
                    if (!ok) continue;
                    Direction along = q.facing.getClockWise();
                    Things.cart(l, q.wx(lx, lz), q.wz(lx, lz), y, q.wx(lx + 1, lz) - q.wx(lx, lz) == along.getStepX() && q.wz(lx + 1, lz) - q.wz(lx, lz) == along.getStepZ() ? along.getOpposite() : along, pal, h, false);
                    return true;
                }
                return false;
            }
            default -> {   // guard stones at the corners, against the hubs of carts
                boolean any = false;
                for (int e = 0; e < 2; e++) {
                    int lx = e == 0 ? 0 : q.w - 1;
                    if ((e == 0 ? q.joinLeft : q.joinRight) || foot[lx] == NO || l.at(q.wx(lx, foot[lx]), q.wz(lx, foot[lx])) != Layout.PLOT) continue;
                    l.o.set(q.wx(lx, foot[lx]), y, q.wz(lx, foot[lx]), f.paved ? pal.dressedWall() : pal.rubbleSlab());
                    use(q, foot, lx, 1);
                    any = true;
                }
                return any;
            }
        }
    }

    private int[] front(Plot q) {
        for (int[] d : f.doorsOf(q)) if (d[2] == BuildingCatalogue.DOOR_FRONT) return d;
        return null;
    }

    /** A flat stone before the door, three of them before a rich one. */
    private void thresholds(Plot q, Plaza.Row r) {
        double u = r.next();
        for (int[] d : f.doorsOf(q)) {
            if (d[2] != BuildingCatalogue.DOOR_FRONT || d[1] >= q.type.frontWall || d[1] < 0) continue;
            int wide = q.wealth == 2 || q.type.siting == BuildingType.Siting.SQUARE ? 1 : 0;
            for (int e = -wide; e <= wide; e++) {
                int x = q.wx(d[0] + e, d[1]), z = q.wz(d[0] + e, d[1]);
                if (l.at(x, z) != Layout.PLOT || !built.containsKey(key(x, q.gy, z)) && u > 0.85) continue;
                l.o.set(x, q.gy - 1, z, f.paved || q.wealth > 0 ? u < 0.5 ? pal.dressed() : f.stones.flag() : pal.rubble());
            }
        }
    }

    private static boolean far(List<int[]> of, int x, int z, double d) {
        for (int[] o : of) if (Math.hypot(o[0] - x, o[o.length - 1] - z) < d) return false;
        return true;
    }

    // ================================================================================================ from house to house

    /** Lanterns on a chain, buttress arches and shade over narrow lanes: only where two walls stand face to face. */
    private void across() {
        boolean south = tr == Tradition.COAST || tr == Tradition.DESERT || tr == Tradition.INLAND || tr == Tradition.WET_HILLS;
        double share = f.closed ? 0.8 : 0.35;
        for (Plot q : f.plots) {
            if (q.gone || q.way == null || !q.type.dwelling() && q.type != BuildingType.SHOP_HOUSE || q.type.ownGround()) continue;
            Plaza.Row r = new Plaza.Row(SettlementIndex.mix(q.seed, 0x58, 5));
            if (r.next() > share) continue;
            for (int k = 0; k < 8; k++) {
                int lx = 1 + (int) (r.next() * (q.w - 2)), y = q.gy + 4 + (int) (r.next() * 2);
                int[] a = ray(q, lx, y);
                if (a == null || !far(over, a[0], a[1], 13)) continue;
                double u = r.next();
                int len = a[4];
                if (u < 0.34 && f.closed && len <= 5 && f.paved) {
                    if (!clear(a, y + 1) || !clear(a, y + 2)) continue;
                    arch(a, y);
                } else if (u < 0.6 && south && len <= 7) {
                    int[] c = ray(q, lx + 1, y), e = ray(q, lx - 1, y);
                    if (c == null || e == null || c[4] != len || e[4] != len || !clear(a, y + 1) || !clear(c, y + 1) || !clear(e, y + 1)) continue;
                    shade(new int[][]{e, a, c}, y, r);
                } else {
                    // (the back lanes of poor places stay dark)
                    if (f.wealth <= 0.35 || !lantern(a, y)) break;
                }
                over.add(new int[]{a[0], a[1]});
                break;
            }
        }
    }

    /**
     * Straight over the way from a column of a front at a height: x and z of the first block of air, its direction, and how many
     * there are up to the wall on the other side; null where none stands there.
     */
    private int[] ray(Plot q, int lx, int y) {
        if (lx < 0 || lx >= q.w) return null;
        int from = NO;
        for (int lz = -1; lz <= q.type.frontWall + 1; lz++) if (wall(q.wx(lx, lz), y, q.wz(lx, lz))) {
            from = lz - 1;
            break;
        } else if (built.containsKey(key(q.wx(lx, lz), y, q.wz(lx, lz)))) return null;
        if (from == NO) return null;
        int way = 0;
        for (int k = 0; k < 10; k++) {
            int x = q.wx(lx, from - k), z = q.wz(lx, from - k);
            if (wall(x, y, z)) return k >= 3 && way >= 2 ? new int[]{q.wx(lx, from), q.wz(lx, from), q.facing.getStepX(), q.facing.getStepZ(), k} : null;
            if (!air(x, y, z) || !l.t.in(x, z)) return null;
            byte b = l.at(x, z);
            if (Layout.walk(b)) {
                way++;
                if (y - l.y(x, z) < 3) return null;   // over a way that climbs
            }
            if (plaza(x, z)) return null;
        }
        return null;
    }

    private boolean plaza(int x, int z) {
        return l.at(x, z) == Layout.SQUARE;
    }

    private boolean clear(int[] a, int y) {
        for (int k = 0; k < a[4]; k++) if (!air(a[0] + a[2] * k, y, a[1] + a[3] * k)) return false;
        return true;
    }

    /** A lantern in the middle of a chain from wall to wall; false where it is light already or the lantern would hang too low. */
    private boolean lantern(int[] a, int y) {
        int m = a[4] / 2, mx = a[0] + a[2] * m, mz = a[1] + a[3] * m;
        if (!air(mx, y - 1, mz) || !l.clears(mx, mz, y - 1) || light(mx + 0.5, mz + 0.5, 7)) return false;
        // four blocks stay free below it where wagons pass
        for (int k = 0; k < a[4]; k++) if (f.over(a[0] + a[2] * k, a[1] + a[3] * k) && y - 1 - l.y(mx, mz) < 4) return false;
        BlockState line = s(Blocks.IRON_CHAIN).setValue(RotatedPillarBlock.AXIS, a[2] != 0 ? Direction.Axis.X : Direction.Axis.Z);
        for (int k = 0; k < a[4]; k++) l.o.set(a[0] + a[2] * k, y, a[1] + a[3] * k, k == m ? line.setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y) : line);
        l.o.set(mx, y - 1, mz, s(Blocks.LANTERN).setValue(LanternBlock.HANGING, true));
        return true;
    }

    /** A low arch that props one house against the other. */
    private void arch(int[] a, int y) {
        Direction out = Direction.getNearest(a[2], 0, a[3], Direction.EAST);
        for (int k = 0; k < a[4]; k++) {
            int x = a[0] + a[2] * k, z = a[1] + a[3] * k;
            if (k == 0 || k == a[4] - 1) l.o.set(x, y, z, pal.dressedStairs().setValue(StairBlock.HALF, Half.TOP).setValue(StairBlock.FACING, k == 0 ? out.getOpposite() : out));
            l.o.set(x, y + 1, z, pal.dressed());
            l.o.set(x, y + 2, z, pal.dressedSlab());
        }
    }

    /** Beams with a vine grown over them, or laths against the sun where it is dry. */
    private void shade(int[][] rows, int y, Plaza.Row r) {
        boolean dry = pal.arid();
        for (int e = 0; e < rows.length; e++) {
            int[] a = rows[e];
            for (int k = 0; k < a[4]; k++) {
                int x = a[0] + a[2] * k, z = a[1] + a[3] * k;
                if (dry) l.o.set(x, y, z, (k + e & 1) == 0 ? pal.woodSlab().setValue(SlabBlock.TYPE, SlabType.TOP) : s(Blocks.SPRUCE_TRAPDOOR).setValue(TrapDoorBlock.HALF, Half.TOP));
                else {
                    if (e != 1) l.o.set(x, y, z, pal.strippedLog().setValue(RotatedPillarBlock.AXIS, a[2] != 0 ? Direction.Axis.X : Direction.Axis.Z));
                    if (r.next() < 0.78) l.o.set(x, y + 1, z, Things.leaves(r.next() < 0.2 ? "flowering_azalea_leaves" : "oak_leaves"));
                }
            }
        }
    }

    // ================================================================================================ light

    /** Takes in the lanterns that squares, quays and bridges have been given. */
    void lights() {
        l.o.lanterns(lit);
    }

    void lit(int x, int y, int z) {
        lit.add(new int[]{x, y, z});
    }

    /** Whether a lantern within {@code reach} of a point throws its light there: one that hangs behind a house wall does not. */
    boolean light(double x, double z, double reach) {
        for (int[] o : lit) {
            if (Math.hypot(x - o[0] - 0.5, z - o[2] - 0.5) < reach && shines(o, x, z)) return true;
        }
        return false;
    }

    /** Whether no house wall stands between a lantern and a point, at the height of the lantern. */
    private boolean shines(int[] o, double x, double z) {
        double dx = x - o[0] - 0.5, dz = z - o[2] - 0.5, d = Math.hypot(dx, dz);
        for (double s = 0.5; s < d; s += 0.5) if (wall((int) Math.floor(o[0] + 0.5 + dx * s / d), o[1], (int) Math.floor(o[2] + 0.5 + dz * s / d))) return false;
        return true;
    }

    /**
     * Hangs a lantern on a house wall near a point at the edge of a way, whose middle lies at {@code mx}, {@code mz}: one that
     * shines on it, and never close beside another. True as well where one of the houses' own lamps is near enough.
     */
    boolean onWall(double x, double z, double reach, double mx, double mz) {
        if (light(x, z, reach)) return true;
        int[] best = null;
        double bd = reach + 1.5;
        for (int[] h : hooks) {
            double d = Math.hypot(h[0] + 0.5 - x, h[2] + 0.5 - z);
            if (d >= bd || !air(h[0], h[1], h[2]) || !air(h[0], h[1] - 1, h[2]) || !l.clears(h[0], h[2], h[1] - 1) || !shines(h, mx, mz) || crowded(h)) continue;
            bd = d;
            best = h;
        }
        return best != null && hang(best);
    }

    /** Hangs a lantern on a hook. */
    boolean hang(int[] h) {
        l.o.set(h[0], h[1], h[2], f.wealth > 0.6 ? b("nether_brick_fence") : pal.fence());
        l.o.set(h[0], h[1] - 1, h[2], s(Blocks.LANTERN).setValue(LanternBlock.HANGING, true));
        lit.add(new int[]{h[0], h[1], h[2]});
        return true;
    }

    /** The hooks near a point where a lantern can still hang. */
    List<int[]> hooks(double x, double z, double reach) {
        List<int[]> out = new ArrayList<>();
        for (int[] h : hooks) if (Math.hypot(h[0] + 0.5 - x, h[2] + 0.5 - z) < reach && air(h[0], h[1], h[2]) && air(h[0], h[1] - 1, h[2]) && l.clears(h[0], h[2], h[1] - 1)) out.add(h);
        return out;
    }

    /** Whether a bracket for a lantern can go from a wall of any house out over a column, three blocks above it. */
    boolean bracket(int x, int y, int z) {
        if (!air(x, y + 3, z) || !air(x, y + 2, z) || step(x, y, z) || !l.clears(x, z, y + 2)) return false;
        for (Direction d : Direction.Plane.HORIZONTAL) if (wall(x + d.getStepX(), y + 3, z + d.getStepZ())) return true;
        return false;
    }

    /** All lanterns known so far: those the streets have and those of the houses' own fronts. */
    List<int[]> lamps() {
        return lit;
    }

    /** Shows all that is known of the houses near their outer walls, in no order. */
    void houses(Overlay.Sight to) {
        for (var e : built.long2ObjectEntrySet()) to.block(BlockPos.getX(e.getLongKey()), BlockPos.getY(e.getLongKey()), BlockPos.getZ(e.getLongKey()), e.getValue());
    }

    /** What a house has at a place near its outer walls, null where nothing is known. */
    BlockState house(int x, int y, int z) {
        return built.get(key(x, y, z));
    }

    private boolean crowded(int[] h) {
        for (int[] o : lit) if (Math.abs(o[1] - h[1]) < 3 && Math.hypot(o[0] - h[0], o[2] - h[2]) < 4) return true;
        return false;
    }

    // ================================================================================================ in the way itself

    /** Whether a column of the way has {@code clear} blocks free on one side across it, and is not kept for a door. */
    private boolean spare(int x, int z, int clear) {
        return l.at(x, z) == Layout.STREET && f.room(x, z, clear);
    }

    /** How a street has its trees: none in the paving, one here and there, a row on one side, a row on both. */
    private enum Rows { NONE, FEW, ONE, BOTH }

    /** The streets that have trees in their paving, for {@link #roadside}. */
    private final Map<Way, Rows> rows = new HashMap<>();
    /** Up to this share of the built-up radius a street belongs to the middle of the place: there it may have trees on both sides. */
    private static final double MIDDLE = 0.62;

    /** Which streets get trees, and how many: by the wealth of the place, by what its people care for, and by the street. */
    private Rows rowsOf(Way w, double u) {
        if (w.stage < 2 || w.r.p.half < 2.9) return Rows.NONE;
        double v = 0.55 * f.wealth + 0.3 * SettlementIndex.unit(SettlementIndex.mix(f.s.seed(), 0x63, 1)) + 0.3 * (w.upkeep - 0.5) + 0.05 * (w.stage - 3) + 0.3 * (u - 0.5);
        return v < 0.3 ? Rows.NONE : v < 0.5 ? Rows.FEW : v < 0.68 || w.stage < 4 ? Rows.ONE : Rows.BOTH;
    }

    /**
     * Trees in pits along wide streets, all of one kind, a bench between two of them now and then: an avenue in the middle of
     * a place that is well off, a row on one side, or a single tree here and there; a poor place has its trees in the yards
     * ({@link #roadside}). They stand 7 to 12 blocks apart, further where a door, a lamp or a crossing is.
     */
    private void trees() {
        List<double[]> kept = null;
        for (Way w : f.ways) {
            Plaza.Row r = new Plaza.Row(SettlementIndex.mix(f.s.seed(), 0x5D, w.owner));
            Rows how = rowsOf(w, r.next());
            if (how == Rows.NONE) continue;
            Things.Tree k = Things.treeOf(pal, false, r.next());
            if (k == Things.Tree.FRUIT) k = Things.treeOf(pal, true, r.next());
            if (!KeptTree.stands(k, l)) continue;
            if (kept == null) kept = fronts();
            Greens.Pit pit = Greens.pit(w.stage, SettlementIndex.mix(f.s.seed(), w.owner, 7));
            double side = r.next() < 0.5 ? -1 : 1;
            rows.put(w, how);
            // along one side; along the other where that has no room for a single tree
            boolean any = row(w, r, k, pit, side, how, 5, kept);
            if (how == Rows.BOTH || !any) row(w, r, k, pit, -side, how, any ? 9 : 5, kept);
        }
    }

    /**
     * The trees along one side of a street; false if there was no room for one. They stand in the outer third, where the way
     * for feet and the way for carts part: two blocks stay free between a trunk and the houses, or it stands at the very edge
     * where no house is; beside its bed three stay free for a cart. A street too narrow for that has none, and there is none
     * before a door or the middle of a shop. Every place of it is looked at, so that a row only ends where there is none.
     */
    private boolean row(Way w, Plaza.Row r, Things.Tree k, Greens.Pit pit, double side, Rows how, double first, List<double[]> kept) {
        boolean any = false;
        double next = Math.max(first, w.begins + first - 1);
        for (int i = 3; i < w.r.n - 3; i++) {
            if (w.r.s[i] < next || w.r.spanAt(i) != null) continue;
            next = w.r.s[i] + 1;
            if (how == Rows.BOTH && Math.hypot(w.r.x[i] - f.p.centreX, w.r.z[i] - f.p.centreZ) > MIDDLE * f.p.coreRadius && any && r.next() < 0.35) {   // the avenue thins out towards the edge of the place
                next = w.r.s[i] + 8;
                continue;
            }
            if (!tree(w, r, k, pit, side, i, kept)) continue;
            any = true;
            next = w.r.s[i] + (how == Rows.FEW ? r.in(16, 30) : r.in(7, 12));
            if (how == Rows.FEW && r.next() < 0.5) side = -side;
        }
        return any;
    }

    private boolean tree(Way w, Plaza.Row r, Things.Tree k, Greens.Pit pit, double side, int i, List<double[]> kept) {
        double h = w.r.heading(i), nx = -Math.sin(h) * side, nz = Math.cos(h) * side;
        Direction out = Things.dir(Math.atan2(nz, nx));
        // (where wagons pass {@link #narrow} asks for more: three blocks stay free for the one that drives there; two meet between the trees)
        for (double off = w.r.halfAt(i) + 0.1; off > 2; off -= 0.15) {
            int x = (int) Math.floor(w.r.x[i] + nx * off), z = (int) Math.floor(w.r.z[i] + nz * off);
            if (!spare(x, z, 4) || !l.alone(x, z) || f.stall(x, z) || amid(w, x, z) || k == Things.Tree.PLANE && broad(w, x, z) || !aside(x, z, out) || !passes(x, z, nx, nz)
                    || kept(kept, x, z) || narrow(x + 0.5, z + 0.5, 1, null) || !Greens.sits(l, x, z, l.y(x, z)) || !roomy(x, l.y(x, z), z, k) || !KeptTree.grows(l, x, z, k)) continue;
            long v = r.own();
            Things.Age age = Things.ageOf(0.1 * w.upkeep, v);
            Greens.pit(l, x, z, l.y(x, z), pit, k == Things.Tree.PLANE && age == Things.Age.OLD, pal, f.stones, f.p.tAnn);
            Things.tree(l, x, z, l.y(x, z), k, age, Things.Use.STREET, v);
            Direction al = SettlementPlanner.positive(Things.dir(Math.atan2(Math.sin(h), Math.cos(h)))), look = Things.dir(Math.atan2(-nz, -nx));
            int bx = x + al.getStepX() * 3, bz = z + al.getStepZ() * 3;
            if (w.stage >= 3 && r.next() < 0.4 && look.getAxis() != al.getAxis() && bench(w, bx, bz) && bench(w, bx + al.getStepX(), bz + al.getStepZ()) && l.lv[l.t.i(bx, bz)] == l.lv[l.t.i(x, z)] && l.lv[l.t.i(bx + al.getStepX(), bz + al.getStepZ())] == l.lv[l.t.i(x, z)])
                Things.bench(l, bx, bz, l.y(x, z), al, look, 2, pal, w.stage >= 5);
            return true;
        }
        return false;
    }

    /**
     * So far from the middle line of a way that wagons use every trunk keeps, whoever planted it and whichever way it belongs to:
     * 2.4, and a little because the finished plan keeps only every third point of the line.
     */
    private static final double WAGON = 2.45;
    /** The same for the ways of people: no trunk stands on the line they walk. */
    private static final double FEET = 1.1;

    /**
     * Whether a trunk, {@code wide} blocks across with its middle there, stands in the way of wagons, or leaves less than four
     * blocks to the next trunk where they pass between the two; less than three on other ways and squares.
     */
    private boolean narrow(double x, double z, int wide, Things.Planting but) {
        double half = (wide - 1) / 2.0;
        for (Way w : f.ways) if (w.rank >= 0 && beside(w.r.x, w.r.z, w.r.n, x, z, x, z) < (w.carts() ? WAGON : FEET) + half) return true;
        for (Crossings.Path c : f.crossings.paths) if (beside(c.x(), c.z(), c.x().length, x, z, x, z) < FEET + half) return true;
        for (Things.Planting p : l.trees) {
            if (p == but) continue;
            double o = p.thick() ? 1 : 0.5, px = p.x() + o, pz = p.z() + o, gap = Math.hypot(px - x, pz - z) - o - wide / 2.0;
            if (gap >= 4) continue;
            boolean way = gap < 3 && paved(x, z) && paved(px, pz);
            for (int i = 0; i < f.ways.size() && !way; i++) {
                Way w = f.ways.get(i);
                way = (gap < 3 || w.carts()) && beside(w.r.x, w.r.z, w.r.n, x, z, px, pz) == 0;
            }
            if (way) return true;
        }
        return false;
    }

    private boolean paved(double x, double z) {
        return l.walkable((int) Math.floor(x), (int) Math.floor(z));
    }

    /** How far a place lies from the middle line of a way; from {@code a} to {@code b} 0 where the line runs between the two. */
    private static double beside(double[] xs, double[] zs, int n, double ax, double az, double bx, double bz) {
        double d = Double.MAX_VALUE;
        for (int i = 0; i + 1 < n; i++) {
            double x = xs[i] - ax, z = zs[i] - az, u = xs[i + 1] - xs[i], v = zs[i + 1] - zs[i], dx = bx - ax, dz = bz - az;
            if (Math.min(x * x + z * z, (x - dx) * (x - dx) + (z - dz) * (z - dz)) > 200) continue;
            double e = Math.max(0, Math.min(1, -(x * u + z * v) / Math.max(1e-9, u * u + v * v)));
            d = Math.min(d, Math.hypot(x + e * u, z + e * v));
            // the ends of each of the two on different sides of the other one
            if (dx != 0 || dz != 0) if ((dx * z - dz * x) * (dx * (z + v) - dz * (x + u)) <= 0 && (u * -z + v * x) * (u * (dz - z) - v * (dx - x)) <= 0) return 0;
        }
        return d;
    }

    /**
     * A last look over the place, at every trunk whoever planted it: one that stands in the way of wagons, too near to another
     * one across a way, or on the paving before a front door is taken out again, and the paving is laid where its bed was.
     */
    void last() {
        List<double[]> doors = new ArrayList<>();
        for (Plot q : f.plots) {
            if (q.gone || l.trees.stream().noneMatch(p -> p.x() > q.minX - 8 && p.x() < q.minX + q.sizeX() + 8 && p.z() > q.minZ - 8 && p.z() < q.minZ + q.sizeZ() + 8 && paved(p.x(), p.z()))) continue;
            // (asked anew: with its wealth and its storeys the house has got them now, and its door may be elsewhere than when the plots were laid out)
            for (int[] d : BuildingCatalogue.doors(q.site(f.t, f.p.palette, n))) if (d[2] == BuildingCatalogue.DOOR_FRONT)
                doors.add(new double[]{q.wx(d[0], d[1]) + 0.5, q.wz(d[0], d[1]) + 0.5, q.facing.getStepX(), q.facing.getStepZ(), 1.6});
        }
        for (int i = l.trees.size() - 1; i >= 0; i--) {
            Things.Planting p = l.trees.get(i);
            if (p.old() && p.use() == Things.Use.SQUARE) continue;   // (it has its seat round it, and a place that was sought clear of the ways)
            int wide = p.thick() ? 2 : 1;
            boolean out = narrow(p.x() + wide / 2.0, p.z() + wide / 2.0, wide, p);
            for (int c = 0; c < wide * wide && !out; c++) out = paved(p.x() + c % 2, p.z() + c / 2) && kept(doors, p.x() + c % 2, p.z() + c / 2);
            if (!out) continue;
            l.trees.remove(i);
            for (int c = 0; c < wide * wide; c++) l.leave(p.x() + c % 2, p.z() + c / 2);
            Greens.fill(l, p.x(), p.z(), p.y());
        }
    }

    /** So far, in blocks, one may walk along a main street or another one of the town without a tree in sight. */
    private static final double SHADE = 15, LANE = 28;

    /**
     * Trees that one sees from the streets where these have none of their own: on the grass and in the front yards beside them,
     * on the leftover corners where they widen, and best of all on the outer side of a bend, where one walks towards them.
     * They come after everything else that stands beside a street and take what is left.
     */
    void roadside() {
        List<double[]> kept = null;
        for (Way w : f.ways) {
            if (w.rank < 0 || w.rank > 1 || w.stage < 1 || w.fronts.isEmpty()) continue;
            Plaza.Row r = new Plaza.Row(SettlementIndex.mix(f.s.seed(), 0x61, w.owner));
            Things.Tree k = Things.treeOf(pal, false, r.next()), other = Things.treeOf(pal, false, r.next());
            if (k == Things.Tree.NONE || !KeptTree.stands(k, l)) continue;
            Rows has = rows.getOrDefault(w, Rows.NONE);
            // a place without trees in its paving has them on the grass and before the houses instead
            double gap = (w.rank == 0 ? SHADE : LANE) * (has == Rows.NONE || has == Rows.FEW ? 0.75 : 1), last = w.begins - gap / 2;
            for (int i = 2; i < w.r.n - 2; i++) {
                if (w.r.s[i] < w.begins || w.r.spanAt(i) != null || Math.hypot(w.r.x[i] - f.p.centreX, w.r.z[i] - f.p.centreZ) > f.p.coreRadius) continue;
                if (l.trunk((int) Math.floor(w.r.x[i]), (int) Math.floor(w.r.z[i]), 9)) last = w.r.s[i];
                if (w.r.s[i] - last < gap) continue;
                if (kept == null) kept = fronts();
                double best = 0;
                int bx = 0, bz = 0, at = i;
                Things.Tree is = k;
                for (int j = i; j < w.r.n - 2 && w.r.s[j] < w.r.s[i] + 10; j++) {
                    if (w.r.spanAt(j) != null) break;
                    double h = w.r.heading(j), turn = Math.IEEEremainder(w.r.heading(Math.min(w.r.n - 1, j + 4)) - w.r.heading(Math.max(0, j - 4)), 2 * Math.PI);
                    for (int side = -1; side <= 1; side += 2) for (double off = w.r.halfAt(j) + 0.8; off < w.r.halfAt(j) + 5.5; off += 0.8) {
                        int x = (int) Math.floor(w.r.x[j] - Math.sin(h) * side * off), z = (int) Math.floor(w.r.z[j] + Math.cos(h) * side * off);
                        double v = 3 - 0.4 * Math.abs(off - w.r.halfAt(j) - 1.6) + (side * turn < -0.25 ? 0.8 : 0) + 0.6 * SettlementIndex.unit(SettlementIndex.mix(f.s.seed() ^ 0x61, x, z));
                        if (v <= best) continue;
                        Things.Tree one = SettlementIndex.unit(SettlementIndex.mix(f.s.seed() ^ 0x62, x, z)) < 0.7 ? k : other;
                        if (!planted(x, z, l.y((int) Math.floor(w.r.x[j]), (int) Math.floor(w.r.z[j])), one, kept)) continue;
                        best = v;
                        bx = x;
                        bz = z;
                        at = j;
                        is = one;
                    }
                }
                if (best == 0) {
                    last += 5;   // nothing here: on to the next blocks
                    continue;
                }
                int y = f.t.ground(bx, bz);
                long h = r.own();
                Things.tree(l, bx, bz, y, is, Things.ageOf(0.1, h), Things.Use.STREET, h);
                i = at;
                last = w.r.s[at];
            }
        }
    }

    /** Whether a tree can grow on a column beside a street: on grass or in an open yard, with air for its crown, before no door and in nobody's way. */
    private boolean planted(int x, int z, int street, Things.Tree k, List<double[]> kept) {
        if (!l.t.in(x, z) || l.taken(x, z) || f.t.wet(x, z)) return false;
        byte b = l.at(x, z);
        if (b == Layout.NONE ? !l.free(x, z) : b != Layout.VERGE && b != Layout.YARD && b != Layout.GARDEN) return false;
        int y = f.t.ground(x, z);
        if (Math.abs(y - street) > 2 || l.o.get(x, y, z) != null && l.o.get(x, y, z).blocksMotion() || k == Things.Tree.NONE) return false;
        return !kept(kept, x, z) && !narrow(x + 0.5, z + 0.5, 1, null) && !f.stall(x, z) && l.alone(x, z) && roomy(x, y, z, k) && !walked(x, z) && KeptTree.grows(l, x, z, k);
    }

    /**
     * Whether a trunk stands in the outer third of a street and leaves a cart its way: on the inner side one column of its bed
     * and three of paving. {@code nx}, {@code nz} point to the outer side.
     */
    private boolean passes(int x, int z, double nx, double nz) {
        int in = free(x, z, -nx, -nz), to = free(x, z, nx, nz);
        return in >= 4 && 3 * (to + 0.5) <= in + to + 1;
    }

    /** How many columns of paving are free beside a column in one direction. */
    private int free(int x, int z, double nx, double nz) {
        int y = l.y(x, z), k = 1;
        for (; k < 12; k++) {
            int cx = (int) Math.floor(x + 0.5 + nx * k), cz = (int) Math.floor(z + 0.5 + nz * k);
            if (!l.t.in(cx, cz) || !l.walkable(cx, cz) || l.taken(cx, cz) || Math.abs(l.y(cx, cz) - y) > 1 || solid(cx, l.y(cx, cz), cz) || solid(cx, l.y(cx, cz) + 1, cz)) break;
        }
        return k - 1;
    }

    /** Whether two blocks stay free to walk on the outer side of a trunk; or none at all, where no house stands behind it. */
    private boolean aside(int x, int z, Direction out) {
        int y = l.y(x, z);
        for (int k = 1; k < 3; k++) {
            int cx = x + out.getStepX() * k, cz = z + out.getStepZ() * k;
            if (!l.t.in(cx, cz)) return false;
            boolean house = built.containsKey(key(cx, y, cz)) || built.containsKey(key(cx, y + 1, cz));
            boolean shut = house || solid(cx, y, cz) || solid(cx, y + 1, cz) || Math.abs((l.walkable(cx, cz) || l.at(cx, cz) == Layout.PLOT ? l.y(cx, cz) : f.t.ground(cx, cz)) - y) > 1;
            if (shut) return k == 1 && !house;
        }
        return true;
    }

    private boolean solid(int x, int y, int z) {
        BlockState s = l.o.get(x, y, z);
        return s != null && s.blocksMotion();
    }

    /** What must be seen and reached from the street: x, z, the way it looks, half its width; doors, and the middle of shops and inns. */
    private List<double[]> fronts() {
        List<double[]> all = new ArrayList<>();
        for (Plot q : f.plots) {
            if (q.gone) continue;
            for (int[] d : f.doorsOf(q)) if (d[2] == BuildingCatalogue.DOOR_FRONT) all.add(new double[]{q.wx(d[0], d[1]) + 0.5, q.wz(d[0], d[1]) + 0.5, q.facing.getStepX(), q.facing.getStepZ(), 1.6});
            if (q.type == BuildingType.SHOP_HOUSE || q.type == BuildingType.BAKEHOUSE || q.type == BuildingType.CORNER_HOUSE || q.type == BuildingType.TAVERN || q.type == BuildingType.INN || q.type == BuildingType.HOTEL)
                all.add(new double[]{(q.wx(0, 0) + q.wx(q.w - 1, 0)) / 2.0 + 0.5, (q.wz(0, 0) + q.wz(q.w - 1, 0)) / 2.0 + 0.5, q.facing.getStepX(), q.facing.getStepZ(), q.w / 6.0 + 0.6});
        }
        return all;
    }

    private static boolean kept(List<double[]> fronts, int x, int z) {
        for (double[] q : fronts) {
            double dx = x + 0.5 - q[0], dz = z + 0.5 - q[1], ahead = dx * q[2] + dz * q[3], beside = Math.abs(dx * q[3] - dz * q[2]);
            if (ahead > -2 && ahead < 7 && beside < q[4]) return true;
        }
        return false;
    }

    /** Whether a column lies on the walked line of a street: of another where two of them meet, of its own in a bend or before a bridge, or of a quay it runs along. */
    private boolean amid(Way w, int x, int z) {
        for (Way o : f.ways) {
            int j = o.r.nearest(x + 0.5, z + 0.5);
            // (in a bend the edge of the street itself can lie on the line of what comes after it)
            if (Math.hypot(o.r.x[j] - x - 0.5, o.r.z[j] - z - 0.5) < (o == w ? Math.max(2.1, o.r.halfAt(j) - 1.9) : Math.min(o.r.halfAt(j), 2) + 0.8)) return true;
        }
        int own = w.r.nearest(x + 0.5, z + 0.5);
        for (int j = 0; j < w.r.n; j += 2) if (Math.abs(w.r.s[j] - w.r.s[own]) < 8 && w.r.spanAt(j) != null) return true;
        for (Quay q : f.quays) {
            int c = q.along(x + 0.5, z + 0.5), k = (x - q.cx) * q.sea.getStepX() + (z - q.cz) * q.sea.getStepZ();
            if (q.at(c) && Math.abs(k - q.mid(c)) <= 1) return true;
        }
        return false;
    }

    /** Whether the trunk of an old plane tree, two blocks thick, would reach the walked line. */
    private boolean broad(Way w, int x, int z) {
        return amid(w, x + 1, z) || amid(w, x, z + 1) || amid(w, x + 1, z + 1);
    }

    /** Whether half a bench can stand on a column of a way and nobody walks into it. */
    private boolean bench(Way w, int x, int z) {
        return spare(x, z, 4) && !amid(w, x, z) && !l.trunk(x, z);
    }

    /** Whether a crown has air round it: no wall within two blocks, no other tree close by. */
    private boolean roomy(int x, int y, int z, Things.Tree k) {
        for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) if (wall(x + dx, y + 3, z + dz)) return false;
        return alone(x, z, k);
    }

    /** Whether no other tree stands so near that the crowns meet. */
    boolean alone(int x, int z, Things.Tree k) {
        for (Things.Planting p : l.trees) if (Math.hypot(p.x() - x, p.z() - z) < Math.max(3 + Things.crown(p.kind(), p.old()), 2 + Things.crown(k, false))) return false;
        return true;
    }

    /**
     * Leftover ground beside a street, three blocks each way and level with it, as it lies where a lane turns or two houses stand
     * apart: a tree with a bench under it, a group of bushes, a well for the quarter, an arbour. One of them to a long stretch.
     */
    private void nooks(List<int[]> waters) {
        List<int[]> had = new ArrayList<>();
        for (Way w : f.ways) {
            if (w.stage < 1 || w.fronts.isEmpty() || !w.street()) continue;
            Plaza.Row r = new Plaza.Row(SettlementIndex.mix(f.s.seed(), 0x5E, w.owner));
            double apart = 40 - 5 * w.stage;
            for (int i = 4; i < w.r.n - 4; i += 2) {
                if (w.r.spanAt(i) != null || w.r.s[i] < w.begins) continue;
                double h = w.r.heading(i);
                for (int side = -1; side <= 1; side += 2) {
                    double nx = -Math.sin(h) * side, nz = Math.cos(h) * side;
                    Direction to = Things.dir(Math.atan2(-nz, -nx)), al = SettlementPlanner.positive(to.getClockWise());
                    for (double off = w.r.halfAt(i) + 1.3; off < w.r.halfAt(i) + 3; off += 0.6) {
                        int x = (int) Math.floor(w.r.x[i] + nx * off), z = (int) Math.floor(w.r.z[i] + nz * off);
                        if (!far(had, x, z, apart) || !nook(x, z, to)) continue;
                        if (r.next() < 0.75) nook(w, x, z, to, al, waters, r);
                        had.add(new int[]{x, z});
                        break;
                    }
                }
            }
        }
    }

    private boolean nook(int x, int z, Direction to) {
        if (!l.t.in(x, z) || l.trunk(x, z, 4)) return false;
        int y = f.t.ground(x, z);
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) if (!l.free(x + dx, z + dz) || l.taken(x + dx, z + dz) || f.t.ground(x + dx, z + dz) != y) return false;
        // from its middle one steps out onto the way
        for (int k = 2; k < 4; k++) {
            int cx = x + to.getStepX() * k, cz = z + to.getStepZ() * k;
            if (l.walkable(cx, cz)) return Math.abs(l.y(cx, cz) - y) < 1;
            if (!l.free(cx, cz) || f.t.ground(cx, cz) != y) return false;
        }
        return false;
    }

    private void nook(Way w, int x, int z, Direction to, Direction al, List<int[]> waters, Plaza.Row r) {
        int y = f.t.ground(x, z);
        long h = r.own();
        double u = r.next();
        Things.Tree k = Things.treeOf(pal, false, r.next());
        // a trunk two blocks behind its bench where the ground goes on level, else no bench
        int deep = 1;
        if (l.free(x - to.getStepX() * 2, z - to.getStepZ() * 2) && !l.taken(x - to.getStepX() * 2, z - to.getStepZ() * 2) && f.t.ground(x - to.getStepX() * 2, z - to.getStepZ() * 2) == y) deep = 2;
        int gx = x - to.getStepX() * deep, gz = z - to.getStepZ() * deep;
        if (far(waters, x, z, 34) && u < 0.45 && Apart.clean(f.plots, x, z) && !l.trunk(x - 1, z - 1) && !l.trunk(x + 1, z + 1) && !l.trunk(x - 1, z + 1) && !l.trunk(x + 1, z - 1)) {
            Monuments.openWell(l, x, z, y, pal, al == Direction.EAST, w.stage >= 2);
            waters.add(new int[]{x, z});
        } else if (u < 0.75 && k != Things.Tree.NONE && roomy(gx, y, gz, k) && l.alone(gx, gz) && !f.stall(gx, gz)) {
            Things.tree(l, gx, gz, y, k, Things.ageOf(0.15, h), Things.Use.STREET, h);
            int bx = x + to.getStepX(), bz = z + to.getStepZ();
            if (w.stage >= 2 && deep == 2) Things.bench(l, bx, bz, y, r.next() < 0.5 ? al : al.getOpposite(), to, 2, pal, w.stage >= 5);
        } else if (u < 0.87 && w.stage >= 3 && (tr == Tradition.COAST || tr == Tradition.INLAND || tr == Tradition.WET_HILLS || tr == Tradition.DESERT)) {
            Decor.arbour(l, x + to.getStepX(), z + to.getStepZ(), y, to, pal, h);
        } else {   // three to five bushes in a loose group
            Greens.Bush a = Greens.pick(pal, f.p.tAnn, h), b = Greens.pick(pal, f.p.tAnn, h >>> 11);
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                boolean back = dx * to.getStepX() + dz * to.getStepZ() <= 0;
                if (back && SettlementIndex.unit(SettlementIndex.mix(h, dx, dz)) < 0.6) Greens.bush(l, x + dx, z + dz, y, (dx + dz & 1) == 0 ? a : b, pal);
            }
        }
    }

    // ================================================================================================ terraces

    /** Which side of a terrace its houses and the wall behind it stand on, as the side of its line; 0 for any other way. */
    private double upper(Way w) {
        if (!w.hill) return 0;
        int m = w.r.n / 2;
        double h = w.r.heading(m);
        for (Quay q : f.quays) if (q.land) {
            int c = q.along(w.r.x[m], w.r.z[m]);
            if (!q.at(c) || Math.abs((w.r.x[m] - q.cx) * q.sea.getStepX() + (w.r.z[m] - q.cz) * q.sea.getStepZ() - q.mid(c)) > 4) continue;
            return -Math.sin(h) * q.sea.getStepX() + Math.cos(h) * q.sea.getStepZ() > 0 ? -1 : 1;
        }
        return 0;
    }

    /**
     * What stands on a terrace street between its doors: at the foot of the wall on the upper side a bench that looks out over
     * the slope, a stack of firewood, a few barrels. The row at the parapet and the way behind it stay free.
     */
    private void terraces() {
        List<int[]> doors = doors();
        for (Way w : f.lines) {
            double side = upper(w);
            if (side == 0 || w.r.n < 8) continue;
            Plaza.Row r = new Plaza.Row(SettlementIndex.mix(f.s.seed(), 0x61, SettlementIndex.mix(13, (long) w.r.x[0], (long) w.r.z[0])));
            double next = w.r.s[0] + 3 + 5 * r.next();
            for (int i = 2; i < w.r.n - 2; i++) {
                if (w.r.s[i] < next) continue;
                double h = w.r.heading(i), nx = -Math.sin(h) * side, nz = Math.cos(h) * side, u = r.next();
                long v = r.own();
                Direction out = Things.dir(Math.atan2(nz, nx)), al = SettlementPlanner.positive(out.getClockWise());
                int len = u < 0.55 ? 2 : 1 + (int) (3 * SettlementIndex.unit(SettlementIndex.mix(v, 3, 1)));
                if (u >= 0.55) piles[len - 1]++;
                int[] at = foot(w, i, nx, nz, out, al, len, false, doors);
                if (at == null && (at = foot(w, i, nx, nz, out, al, 2, true, doors)) != null) {   // no wall: a bench with its back to the meadow
                    len = 2;
                    u = 0;
                }
                next = w.r.s[i] + (at == null ? 1 : 11 - w.stage + 6 * r.next());
                if (at == null) continue;
                int y = floor(at[0], at[1]);
                if (u >= 0.55) piles[len + 2]++;
                if (u < 0.55) Things.bench(l, at[0], at[1], y, al, out.getOpposite(), 2, pal, w.stage >= 5);
                else if (u < 0.78) Decor.wood(l, at[0], at[1], y, al, len, pal, v);
                else Wares.stack(l, at[0], at[1], y, al == Direction.EAST ? len : 1, al == Direction.EAST ? 1 : len, out.getOpposite(), Wares.Goods.BARRELS, pal, v);
                for (int k = 0; k < len; k++) l.take(at[0] + al.getStepX() * k, at[1] + al.getStepZ() * k);
            }
        }
    }

    /** The first of {@code len} free columns at the foot of the first wall beside a sample, or ({@code open}) at the open edge of the way, with three to walk on before them; null without. */
    private int[] foot(Way w, int i, double nx, double nz, Direction out, Direction al, int len, boolean open, List<int[]> doors) {
        for (double k = 0; k < Math.min(7, w.r.halfAt(i) + 4); k += 0.5) {
            int x = (int) Math.floor(w.r.x[i] + nx * k), z = (int) Math.floor(w.r.z[i] + nz * k);
            if (!l.t.in(x, z) || !l.walkable(x, z) && l.at(x, z) != Layout.PLOT || solid(x, floor(x, z), z) || wall(x, floor(x, z), z)) return null;
            boolean ok = true;
            for (int e = 0; e < len && ok; e++) {
                int cx = x + al.getStepX() * e, cz = z + al.getStepZ() * e;
                ok = (open ? rim(cx, cz, out, doors) : foot(cx, cz, out, doors)) && floor(cx, cz) == floor(x, z) && (l.lv[l.t.i(cx, cz)] & 1) == 0 && before(cx, cz, -nx, -nz) >= 3 && !walked(cx, cz);
            }
            if (ok) return new int[]{x, z};
        }
        return null;
    }

    /** Whether a column of a terrace is the last one of the way, with open meadow or garden at its level behind it. */
    private boolean rim(int x, int z, Direction out, List<int[]> doors) {
        int bx = x + out.getStepX(), bz = z + out.getStepZ(), y = floor(x, z);
        if (!plain(x, z, doors) || !l.t.in(bx, bz) || l.walkable(bx, bz) || l.taken(bx, bz) || Math.abs(f.t.ground(bx, bz) - y) > 1) return false;
        byte k = l.at(bx, bz);
        return k == Layout.NONE || k == Layout.VERGE || k == Layout.WALL || k == Layout.BANK || k == Layout.GARDEN;
    }

    /** How many columns of way are free before one at the foot of a house, its forecourt not counted. */
    private int before(int x, int z, double nx, double nz) {
        int y = floor(x, z), way = 0;
        for (int k = 1; k < 12; k++) {
            int cx = (int) Math.floor(x + 0.5 + nx * k), cz = (int) Math.floor(z + 0.5 + nz * k);
            boolean own = way == 0 && l.at(cx, cz) == Layout.PLOT;
            if (!l.t.in(cx, cz) || !own && !l.walkable(cx, cz) || l.taken(cx, cz) || Math.abs(l.y(cx, cz) - y) > 1 || solid(cx, l.y(cx, cz), cz) || solid(cx, l.y(cx, cz) + 1, cz)) break;
            if (!own) way++;
        }
        return way;
    }

    /** Whether the walked line of a street or a terrace runs over a column. */
    private boolean walked(int x, int z) {
        for (Way w : f.ways) if (walked(w, x, z)) return true;
        for (Way w : f.lines) if (w.hill && walked(w, x, z)) return true;
        return false;
    }

    private static boolean walked(Way w, int x, int z) {
        int j = w.r.nearest(x + 0.5, z + 0.5);
        return Math.hypot(w.r.x[j] - x - 0.5, w.r.z[j] - z - 0.5) < 0.95;
    }

    private List<int[]> doors() {
        List<int[]> doors = new ArrayList<>();
        for (Plot q : f.plots) if (!q.gone) for (int[] d : f.doorsOf(q)) doors.add(new int[]{q.wx(d[0], d[1]), q.wz(d[0], d[1])});
        return doors;
    }

    // ================================================================================================ green at the walls

    /** So long may a street run on without anything that grows, in blocks. */
    private static final double BARE = 14;

    /**
     * Where a street runs on for long with nothing green in sight, something flat grows at the foot of a wall or a fence, or in the
     * rim of a yard: a strip of grass with a flower in it, a climber on bare wall, a low bush where three blocks stay free beside
     * it. Nothing before a door, no climber over a window, and nothing on the walked line.
     */
    private void strips() {
        List<int[]> doors = doors();
        List<Way> all = new ArrayList<>(f.ways);
        for (Way w : f.lines) if (w.hill) all.add(w);
        for (Way w : all) {
            Plaza.Row r = new Plaza.Row(SettlementIndex.mix(f.s.seed(), 0x5F, w.hill ? SettlementIndex.mix(17, (long) w.r.x[0], (long) w.r.z[0]) : w.owner));
            double up = upper(w);   // nothing at the parapet of a terrace
            double since = w.r.s[0];   // where the last green was
            int from = 0;
            for (int i = 0; i <= w.r.n; i++) {
                if (i < w.r.n && !grows(w, i)) continue;
                double end = i < w.r.n ? w.r.s[i] : w.r.s[w.r.n - 1];
                // a gap: one strip about every twelve blocks, the ends of it kept for what is there
                if (end - since > BARE) for (double next = since + 6 + 4 * r.next(); next < end - 4; ) {
                    while (from < w.r.n - 1 && w.r.s[from] < next) from++;
                    double side = up != 0 ? up : r.next() < 0.5 ? -1 : 1;
                    int len = strip(w, from, side, doors, r);
                    if (len == 0 && up == 0) len = strip(w, from, -side, doors, r);
                    next = w.r.s[from] + (len == 0 ? 1 : len == 1 ? 5 : 8 + 5 * r.next());
                }
                since = end;
                from = Math.min(i, w.r.n - 1);
            }
        }
    }

    /** Whether something green can be seen from a sample of a street, across it as far as the first wall on both sides. */
    private boolean grows(Way w, int i) {
        double h = w.r.heading(i), nx = -Math.sin(h), nz = Math.cos(h);
        for (int side = -1; side <= 1; side += 2) for (double k = 0; k < w.r.halfAt(i) + 3; k += 0.5) {
            int x = (int) Math.floor(w.r.x[i] + nx * k * side), z = (int) Math.floor(w.r.z[i] + nz * k * side);
            if (!l.t.in(x, z)) break;
            byte b = l.at(x, z);
            boolean way = l.walkable(x, z) || b == Layout.PLOT;
            int y = way ? l.y(x, z) : f.t.ground(x, z);
            if (l.trunk(x, z, 1)) return true;
            for (int v = y - 1; v < y + 3; v++) if (green(l.o.get(x, v, z))) return true;
            // (a yard may be paved or trodden bare)
            if (!way && !pal.arid() && (b == Layout.NONE || b == Layout.VERGE) && l.o.get(x, y - 1, z) == null && !shore(x, z)) return true;
            if (wall(x, y + 1, z) || solid(x, y + 1, z)) break;
        }
        return false;
    }

    /** Whether water lies so near that the ground may be sand or gravel. */
    private boolean shore(int x, int z) {
        for (int k = 4; k <= 12; k += 4) for (int dz = -k; dz <= k; dz += k) for (int dx = -k; dx <= k; dx += k) if (f.t.in(x + dx, z + dz) && f.t.wet(x + dx, z + dz)) return true;
        return false;
    }

    private static boolean green(BlockState s) {
        return s != null && (s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.MOSS_BLOCK) || s.getBlock() instanceof VegetationBlock || s.getBlock() instanceof LeavesBlock || s.getBlock() instanceof VineBlock);
    }

    /** The first free block over a column of a way or of a yard beside it. */
    private int floor(int x, int z) {
        return l.walkable(x, z) || l.at(x, z) == Layout.PLOT ? l.y(x, z) : f.t.ground(x, z);
    }

    /** One strip on one side of a street at a sample of it, against the first wall or fence there or in the rim of an open yard; how long it is, 0 where there is no room. */
    private int strip(Way w, int i, double side, List<int[]> doors, Plaza.Row r) {
        if (w.r.spanAt(i) != null) return 0;
        double h = w.r.heading(i), nx = -Math.sin(h) * side, nz = Math.cos(h) * side;
        Direction out = Things.dir(Math.atan2(nz, nx)), al = SettlementPlanner.positive(out.getClockWise());
        int x = 0, z = 0;
        boolean found = false;
        int[] rim = null;   // the first free column of a yard that lies open to the street
        for (double k = 0; k < Math.min(7, w.r.halfAt(i) + 4) && !found; k += 0.5) {
            x = (int) Math.floor(w.r.x[i] + nx * k);
            z = (int) Math.floor(w.r.z[i] + nz * k);
            if (!l.t.in(x, z) || !l.walkable(x, z) && l.at(x, z) != Layout.PLOT && l.at(x, z) != Layout.YARD || solid(x, floor(x, z), z) || wall(x, floor(x, z), z)) break;
            found = foot(x, z, out, doors);
            if (rim == null && l.at(x, z) == Layout.YARD && plain(x, z, doors)) rim = new int[]{x, z};
        }
        if (!found && rim != null) {
            x = rim[0];
            z = rim[1];
        }
        if (!found && rim == null || Math.hypot(w.r.x[i] - x - 0.5, w.r.z[i] - z - 0.5) < 1.2) return 0;
        int y = floor(x, z), len = 1, most = (w.stage < 2 ? 2 : 3) + (int) (r.next() * 3);
        boolean soil = (l.lv[l.t.i(x, z)] & 1) == 0 || l.at(x, z) == Layout.YARD, bare = true;   // bare: wall without windows, three blocks high
        for (int up = 1; up < 4; up++) bare &= wall(x + out.getStepX(), y + up, z + out.getStepZ()) && air(x, y + up, z);
        long v = r.own();
        boolean climber = bare && f.p.tAnn > 6 && !pal.arid() && (!soil || SettlementIndex.unit(v) < 0.55);
        if (!soil && !climber) return 0;
        while (soil && len < most && floor(x + al.getStepX() * len, z + al.getStepZ() * len) == y && (found ? foot(x + al.getStepX() * len, z + al.getStepZ() * len, out, doors) : l.at(x + al.getStepX() * len, z + al.getStepZ() * len) == Layout.YARD && plain(x + al.getStepX() * len, z + al.getStepZ() * len, doors))) len++;
        boolean bush = !climber && w.stage >= 2 && free(x, z, -nx, -nz) >= 4;
        if (bush) beds[(bush = SettlementIndex.unit(SettlementIndex.mix(v, 3, 2)) < 0.6) ? 0 : 1]++;
        for (int k = 0; k < len && soil; k++) {
            int cx = x + al.getStepX() * k, cz = z + al.getStepZ() * k;
            if (bush && k % 3 < 2 && free(cx, cz, -nx, -nz) >= 3 && !walked(cx, cz)) Greens.low(l, cx, cz, y, pal, f.p.tAnn, v);
            else Greens.tuft(l, cx, cz, y, pal, f.p.tAnn, SettlementIndex.mix(v, cx, cz), w.stage >= 2 && k % 3 == 1);
        }
        BlockState vine = s(Blocks.VINE).setValue(VineBlock.getPropertyForFace(out), true);
        for (int k = 0; k < (climber ? Math.max(1, len - 1) : 0); k++) {   // one stem, higher in the middle than at its ends
            int cx = x + al.getStepX() * k, cz = z + al.getStepZ() * k;
            for (int up = 1, high = 3 + (int) (r.next() * 3) + (k == 1 ? 1 : 0); up < high; up++) {
                if (!air(cx, y + up, cz) || !wall(cx + out.getStepX(), y + up, cz + out.getStepZ())) break;
                l.o.set(cx, y + up, cz, vine);
            }
            l.take(cx, cz);
        }
        return len;
    }

    /** Whether something can stand or grow in a column with a wall, a fence or a bank of earth behind it. */
    private boolean foot(int x, int z, Direction out, List<int[]> doors) {
        if (!plain(x, z, doors)) return false;
        int y = floor(x, z), bx = x + out.getStepX(), bz = z + out.getStepZ();
        BlockState b = l.o.get(bx, y, bz);
        if (b == null && l.at(bx, bz) != Layout.PLOT && l.t.in(bx, bz) && f.t.ground(bx, bz) > y) return true;   // the bank the way is cut into
        return wall(bx, y, bz) || b != null && (b.getBlock() instanceof WallBlock || b.getBlock() instanceof FenceBlock || b.getBlock() instanceof SlabBlock || b.isSolidRender());
    }

    /** Whether a column of a way or a yard lies free on the ground, with no door by. */
    private boolean plain(int x, int z, List<int[]> doors) {
        byte k = l.at(x, z);
        if (!l.t.in(x, z) || l.taken(x, z) || k != Layout.STREET && k != Layout.SQUARE && k != Layout.KERB && k != Layout.QUAY && k != Layout.PLOT && k != Layout.YARD) return false;
        int y = floor(x, z);
        if (k != Layout.YARD && l.stair[l.t.i(x, z)] != 0 || k != Layout.QUAY && f.t.ground(x, z) < y - 1 || f.t.wet(x, z) || !air(x, y, z) || !air(x, y + 1, z)) return false;
        for (int[] d : doors) if (Math.max(Math.abs(d[0] - x), Math.abs(d[1] - z)) < 2) return false;
        return true;
    }

    /** Gratings in the gutter of paved streets, where the water of a stretch gathers. */
    private void drains() {
        if (!f.paved) return;
        for (Way w : f.ways) {
            if (w.stage < 3 || w.rank > 1) continue;
            Plaza.Row r = new Plaza.Row(SettlementIndex.mix(f.s.seed(), 0x59, w.owner));
            double next = Math.max(6, w.begins + 5) + 10 * r.next();
            for (int i = 3; i < w.r.n - 3; i++) {
                if (w.r.s[i] < next || w.r.spanAt(i) != null) continue;
                double h = w.r.heading(i), side = r.next() < 0.5 ? -1 : 1, off = Math.max(0.6, w.r.halfAt(i) - 1);
                int x = (int) Math.floor(w.r.x[i] - Math.sin(h) * off * side), z = (int) Math.floor(w.r.z[i] + Math.cos(h) * off * side), k = l.t.near(x, z);
                if (l.at(x, z) != Layout.STREET || l.stair[k] != 0 || (l.lv[k] & 1) != 0 || l.taken(x, z)) {
                    next += 1.5;
                    continue;
                }
                Wares.grating(l, x, z, l.y(x, z));
                next = w.r.s[i] + 20 + 14 * r.next();
            }
        }
    }

    /** One little shrine with a light, where a way leaves the houses or two of them part. */
    private void shrine() {
        Plaza.Row r = new Plaza.Row(SettlementIndex.mix(f.s.seed(), 0x5A, 1));
        if (n < 9 || r.next() > 0.65) return;
        for (int e = 0; e < 60; e++) {
            Way w = f.ways.get((int) (r.next() * f.ways.size()));
            int i = 4 + (int) (r.next() * Math.max(1, w.r.n - 8));
            if (i >= w.r.n || w.r.spanAt(i) != null || w.r.s[i] < w.begins) continue;
            double h = w.r.heading(i), side = r.next() < 0.5 ? -1 : 1, off = w.r.halfAt(i) + 1.6;
            int x = (int) Math.floor(w.r.x[i] - Math.sin(h) * off * side), z = (int) Math.floor(w.r.z[i] + Math.cos(h) * off * side), y = f.t.in(x, z) ? f.t.ground(x, z) : 0;
            Direction to = Things.dir(Math.atan2(-Math.cos(h) * side, Math.sin(h) * side));
            boolean ok = l.t.in(x, z);
            for (int a = -1; a <= 1 && ok; a++) for (int c = 0; c < 2 && ok; c++) {
                int cx = x + to.getClockWise().getStepX() * a - to.getStepX() * c, cz = z + to.getClockWise().getStepZ() * a - to.getStepZ() * c;
                ok = l.free(cx, cz) && !l.taken(cx, cz) && f.t.ground(cx, cz) == y;
            }
            if (!ok || Math.abs(y - l.y((int) Math.floor(w.r.x[i]), (int) Math.floor(w.r.z[i]))) > 1) continue;
            Things.shrine(l, x, z, y, to, pal, r.own());
            return;
        }
    }
}
