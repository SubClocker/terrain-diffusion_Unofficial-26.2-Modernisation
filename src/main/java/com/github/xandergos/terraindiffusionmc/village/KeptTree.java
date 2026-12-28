package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import com.github.xandergos.terraindiffusionmc.world.WorldFlora;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A tree that people planted and keep, for worlds with living trees: what the planner knows of its place. The walls,
 * lamps, ways and the ground round it come from the plan and never from the world, so that the tree is the same whichever
 * chunk is made first. The game grows it from the chunk that holds its foot ({@link KeptTrees}).
 */
public final class KeptTree {
    /** Columns round the foot that are known, and their number in a row. */
    static final int R = 12, W = 2 * R + 1;
    /** Nothing of the tree may be over this column. */
    static final byte NEVER = 127;

    private static volatile boolean game = Boolean.getBoolean("td.village.living");

    final Things.Planting p;
    /** Per column, relative to the foot: how high over it leaves may begin, and the first free block over the ground. */
    final byte[] low, ground;
    /** Whether a column is open earth, where roots may show. */
    final boolean[] soil;
    /** Open water within a few steps. */
    boolean water;
    /** The kept trees whose crowns it shares the light with. */
    Near[] near = {};
    /** What stands there ({@link KeptTrees#choose}), once it has been worked out. */
    KeptTrees.Choice choice;

    /** Another tree, its place relative to this one. */
    record Near(int dx, int dy, int dz, KeptTree tree) {
    }

    /** Stands in the paving of a street: no bough or foot of a limb low over it. */
    boolean pit;

    KeptTree(Things.Planting p) {
        this(p, new byte[W * W], new byte[W * W], new boolean[W * W]);
    }

    KeptTree(Things.Planting p, byte[] low, byte[] ground, boolean[] soil) {
        this.p = p;
        this.low = low;
        this.ground = ground;
        this.soil = soil;
    }

    /** The game itself draws the villages, not one of the tools that look at them. */
    static void inGame() {
        game = true;
    }

    /** Whether people plant living trees here. */
    static boolean living() {
        return game && WorldFlora.livingTrees();
    }

    static int i(int dx, int dz) {
        return (dz + R) * W + dx + R;
    }

    static boolean in(int dx, int dz) {
        return dx >= -R && dx <= R && dz >= -R && dz <= R;
    }

    void column(int dx, int dz, int level, int clear, boolean earth) {
        int i = i(dx, dz), g = Math.max(-100, Math.min(100, level - p.y()));
        ground[i] = (byte) g;
        low[i] = (byte) Math.min(NEVER - 1, Math.max(g, dx * dx + dz * dz <= 2 ? 0 : -3) + clear);
        soil[i] = earth;
    }

    /** Nothing of the tree over the column at (dx, dz) and the {@code margin} columns round it. */
    void bar(int dx, int dz, int margin) {
        for (int z = Math.max(-R, dz - margin); z <= Math.min(R, dz + margin); z++)
            for (int x = Math.max(-R, dx - margin); x <= Math.min(R, dx + margin); x++) low[i(x, z)] = NEVER;
    }

    /** Leaves begin at {@code y} over the foot at the lowest. */
    void raise(int dx, int dz, int y) {
        if (!in(dx, dz)) return;
        int i = i(dx, dz);
        if (y > low[i]) low[i] = (byte) Math.min(NEVER - 1, y);
    }

    static float[] climate(double x, double z) {
        return SiteClimate.at(x + 0.5, z + 0.5, SettlementIndex.coarseBlocks());
    }

    /** The same place with a tree that stands the climate there; null: none does. */
    private static Things.Planting suited(Things.Planting p, float[] climate) {
        Things.Tree k = KeptTrees.suited(p.kind(), climate);
        return k == p.kind() ? p : k == Things.Tree.NONE ? null : new Things.Planting(p.x(), p.y(), p.z(), k, p.age(), p.use(), p.room(), p.clear(), p.seed());
    }

    /** Between house fronts closer together than this, in blocks, no broad crown has room. */
    private static final int NARROW = 9;

    /**
     * A tree in proportion to its street: where the fronts stand close, one that grows slim or stays small. Walnuts, planes and
     * limes belong on squares, greens and wide streets. One kind of these for all narrow places of a village.
     */
    private static Things.Planting slim(Things.Planting p, Layout l, float[] climate) {
        if (p.old() || Things.crown(p.kind(), false) <= 2 || between(p, l) >= NARROW) return p;
        long village = SettlementIndex.mix(l.t.x0, l.t.z0, p.kind().ordinal());
        Things.Tree to = Things.Tree.NONE;
        double best = 0;
        for (Things.Tree k : SLIM) {
            double v = KeptTrees.stands(k, climate) * (0.5 + SettlementIndex.unit(SettlementIndex.mix(village, k.ordinal(), 9)));
            if (v > best) {
                best = v;
                to = k;
            }
        }
        return to == Things.Tree.NONE ? p : new Things.Planting(p.x(), p.y(), p.z(), to, p.age(), p.use(), p.room(), p.clear(), p.seed());
    }

    /**
     * A tree in the paving carries its crown over the heads of people and the loads of wagons. Apples, oranges, almonds, figs
     * and olives stay lower than that: with the way cleared under them a stump with a tuft would be left. In their place stands
     * one like them that gets high enough.
     */
    private static Things.Planting tall(Things.Planting p, float[] climate) {
        if (KeptTrees.tallest(p.kind()) >= 9) return p;
        long street = SettlementIndex.mix(p.kind().ordinal(), Math.floorDiv(p.x(), 64), Math.floorDiv(p.z(), 64));
        Things.Tree to = Things.Tree.NONE;
        double best = 0;
        for (Things.Tree k : TALL) {
            double v = KeptTrees.stands(k, climate) * (0.5 + SettlementIndex.unit(SettlementIndex.mix(street, k.ordinal(), 10))) * (k == Things.Tree.PALM ? 0.4 : 1);
            if (v > best) {
                best = v;
                to = k;
            }
        }
        return to == Things.Tree.NONE ? p : new Things.Planting(p.x(), p.y(), p.z(), to, Things.Age.GROWN, p.use(), p.room(), p.clear(), p.seed());
    }

    private static final Things.Tree[] TALL = {Things.Tree.PEAR, Things.Tree.CHERRY, Things.Tree.MULBERRY, Things.Tree.LINDEN, Things.Tree.BIRCH, Things.Tree.CYPRESS, Things.Tree.PALM,
            Things.Tree.COCONUT, Things.Tree.SHADE, Things.Tree.ACACIA};
    private static final Things.Tree[] SLIM = {Things.Tree.POPLAR, Things.Tree.CYPRESS, Things.Tree.PEAR, Things.Tree.MULBERRY, Things.Tree.BIRCH};

    /** Blocks from house to house through a place, the shortest way; {@link #NARROW} or more where it is wide or open to one side. */
    private static double between(Things.Planting p, Layout l) {
        double least = NARROW;
        for (int d = 0; d < 4; d++) {
            int dx = d == 1 ? 0 : 1, dz = d == 0 ? 0 : d == 3 ? -1 : 1, free = 1;
            double len = d < 2 ? 1 : Math.sqrt(2);
            for (int side = -1; side <= 1; side += 2)
                for (int k = 1; free * len < NARROW && l.at(p.x() + side * k * dx, p.z() + side * k * dz) != Layout.PLOT; k++) free++;
            least = Math.min(least, free * len);
        }
        return least;
    }

    /** Whether a tree planted as {@code kind} grows in the climate of this place, itself or one like it; always where trees are made of blocks. */
    static boolean stands(Things.Tree kind, Layout l) {
        return kind != Things.Tree.NONE && (!living() || KeptTrees.suited(kind, climate(l.t.x0 + l.t.w / 2, l.t.z0 + l.t.h / 2)) != Things.Tree.NONE);
    }

    /** A tree trained flat against a wall: {@code low} and {@code high} blocks to each side, {@code top} high, along x or along z. */
    static KeptTree wall(int x, int y, int z, Things.Tree kind, boolean alongX, int low, int high, int top, long seed, float[] climate) {
        Things.Planting p = suited(new Things.Planting(x, y, z, kind, Things.Age.GROWN, Things.Use.WALL, top, 1, seed), climate);
        if (p == null) return null;
        KeptTree k = new KeptTree(p);
        java.util.Arrays.fill(k.low, NEVER);
        for (int a = -low; a <= high; a++) k.low[alongX ? i(a, 0) : i(0, a)] = 1;
        k.soil[i(0, 0)] = true;
        return k;
    }

    /** Whether a tree in a pit at (x, z) will be there: no house stands within two blocks, and the climate suits it or one like it. A pit without its tree is a hole in the paving. */
    static boolean grows(Layout l, int x, int z, Things.Tree k) {
        if (!stands(k, l)) return false;
        if (living()) for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) if (l.at(x + dx, z + dz) == Layout.PLOT) return false;
        return true;
    }

    /** A tree of a village or road; null where it has no room or the climate kills it: the ground as it is laid out, no bough over a house, four blocks free over a way, five over a country road and over a street with a tree in its paving. */
    static KeptTree of(Things.Planting p, Layout l) {
        Terrain t = l.t;
        float[] climate = climate(t.x0 + t.w / 2, t.z0 + t.h / 2);
        p = suited(p, climate);
        if (p == null) return null;
        if (p.use() == Things.Use.STREET) p = slim(p, l, climate);
        // no trunk close to a wall: it would stand in the light of the windows and lift the footing; trees in pits are kept small and stand closer
        boolean street = p.use() == Things.Use.STREET, pit = street && Layout.walk(l.at(p.x(), p.z()));
        if (pit) p = tall(p, climate);
        int off = street && !pit || p.use() == Things.Use.AVENUE || p.use() == Things.Use.HEDGE || p.use() == Things.Use.WOOD ? 3 : 2;
        for (int dz = -off; dz <= off; dz++) for (int dx = -off; dx <= off; dx++) if (l.at(p.x() + dx, p.z() + dz) == Layout.PLOT) return null;
        KeptTree k = new KeptTree(p);
        k.pit = pit;
        // a loaded wagon needs four blocks; where trees stand in the paving itself awnings and signs hang beside them
        int over = pit && !p.old() && Things.crown(p.kind(), false) > 2 ? 5 : 4;
        // the road outside is not in this layout: trees along it are pruned up so far that carts pass
        boolean pruned = p.use() == Things.Use.AVENUE && Things.crown(p.kind(), false) > 2;
        for (int dz = -R; dz <= R; dz++)
            for (int dx = -R; dx <= R; dx++) {
                int x = p.x() + dx, z = p.z() + dz;
                if (!t.in(x, z)) {
                    k.column(dx, dz, p.y(), 3, true);
                    continue;
                }
                int i = t.i(x, z);
                byte of = l.kind[i];
                boolean laid = of != Layout.NONE && l.fill[i] != null, wet = t.wy[i] != Terrain.DRY && !laid;
                if (wet && dx * dx + dz * dz <= 30) k.water = true;
                k.column(dx, dz, wet ? t.wy[i] : laid ? (l.lv[i] + 1) >> 1 : t.g[i], Layout.walk(of) ? of == Layout.KERB && over < 5 ? 3 : over : l.road.get(i) ? 5 : wet ? 1 : pruned && dx * dx + dz * dz > 2 ? 5 : 2, !wet && (!laid || earth(l.top[i])));
                if (l.cart != null && l.cart[i] != Layout.NO_CART) k.raise(dx, dz, l.cart[i] - p.y());
            }
        for (int dz = -R - 2; dz <= R + 2; dz++)
            for (int dx = -R - 2; dx <= R + 2; dx++) if (l.at(p.x() + dx, p.z() + dz) == Layout.PLOT) k.bar(dx, dz, 2);   // the eaves reach one block out
        return k;
    }

    /** A small tree in a house garden or a corner of a yard: a crown five blocks wide at the most; null: none grows there, or trees are made of blocks. */
    public static KeptTree garden(int x, int y, int z, Tradition of, long seed) {
        if (!living()) return null;
        double u = SettlementIndex.unit(SettlementIndex.mix(seed, x, z));
        Things.Tree kind = switch (of) {
            case TROPICS -> Things.Tree.ORANGE;
            case SAVANNA -> Things.Tree.MULBERRY;
            default -> Things.fruit(of, Double.NaN, u);
        };
        Things.Planting p = suited(new Things.Planting(x, y, z, kind, Things.Age.GROWN, Things.Use.YARD, 2, 2, SettlementIndex.mix(seed, z, x)), climate(x, z));
        if (p == null) return null;
        KeptTree k = new KeptTree(p);
        k.flat(2.1, 1.5);
        return k;
    }

    /** Level ground, the crown within {@code wide} blocks of the trunk and roots within {@code roots}. */
    void flat(double wide, double roots) {
        for (int dz = -R; dz <= R; dz++)
            for (int dx = -R; dx <= R; dx++) {
                double d = dx * dx + dz * dz;
                column(dx, dz, p.y(), d > 2 ? 3 : 2, d <= roots * roots);
                if (d > wide * wide) low[i(dx, dz)] = NEVER;
            }
    }

    static boolean earth(BlockState s) {
        return s == null || s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.ROOTED_DIRT) || s.is(Blocks.PODZOL) || s.is(Blocks.MOSS_BLOCK) || s.is(Blocks.MUD);
    }

    /** What its neighbours need to know of it: kind, height and reach. */
    KeptTree outline() {
        KeptTree k = new KeptTree(p, null, null, null);
        k.choice = KeptTrees.choose(this);
        return k;
    }

    /** The same tree in a frame {@code shift} blocks further west. */
    KeptTree moved(int shift) {
        KeptTree k = new KeptTree(new Things.Planting(p.x() + shift, p.y(), p.z(), p.kind(), p.age(), p.use(), p.room(), p.clear(), p.seed()), low, ground, soil);
        k.water = water;
        k.pit = pit;
        k.near = near;
        k.choice = choice;
        return k;
    }
}
