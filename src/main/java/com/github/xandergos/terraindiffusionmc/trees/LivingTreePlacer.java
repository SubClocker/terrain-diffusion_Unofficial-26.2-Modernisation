package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.trees.block.CrownBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingBlocks;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWood;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.SeedlingBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.CrownKind;
import com.github.xandergos.terraindiffusionmc.trees.core.FallenStem;
import com.github.xandergos.terraindiffusionmc.trees.core.Neighbours;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeGrowth;
import com.github.xandergos.terraindiffusionmc.trees.core.Wood;
import com.github.xandergos.terraindiffusionmc.worldgen.decor.GroundDecorBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BigDripleafBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LeafLitterBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BambooLeaves;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Grows a tree in one go and writes it into a level: how the forests of new land are made. */
public final class LivingTreePlacer {
    /** Height of the ground (first free cell) of a column in world coordinates; {@code Integer.MIN_VALUE}: none. */
    public interface Ground {
        int at(int x, int z);
    }

    /** Where a tree that people keep may not grow; places relative to its foot. */
    public interface Limits {
        /** Whether leaves may be there, or, for {@code wood}, a branch. */
        boolean open(int x, int y, int z, boolean wood);

        /** Whether roots may show there. */
        boolean soil(int x, int z);
    }

    /** Columns of the world. */
    public interface Columns {
        boolean at(int x, int z);
    }

    /** One tree to be placed. */
    public static final class Plan {
        public TreeForm form;
        public long seed;
        public BlockPos foot;
        public float height;
        public float leanX, leanZ;
        /** Dead and leafless. */
        public boolean dead;
        /** How long a dead tree has stood, 0..1, the height it broke at, and how much of its bark is left, 0..1. */
        public float decay, broken = 999f, bark = 1f;
        /** Blackened by fire. */
        public boolean charred;
        /** How much of the ground round it is rock or washed out, 0..1: its roots then lie open. */
        public float bared;
        /** How closed the forest is that it grew up in, 0..1. */
        public float stand;
        public Ground ground;
        /** Share of its leaves that a sick tree still has; 0 for a sound (or a dead) one. */
        public float thin;
        /** Set for a tree that people keep; it then also takes the place of what stands in the column of its foot. */
        public Limits limits;
        /** {@link TreeGrowth#girth}. */
        public float girth = 1f;
        /** The columns a tree may fill (new land: the chunks round the one being made). */
        public int minX = Integer.MIN_VALUE, minZ = Integer.MIN_VALUE, maxX = Integer.MAX_VALUE, maxZ = Integer.MAX_VALUE;
        /** Blocks of lianas, moss and pods that came with the tree placed last. */
        public int hung;
        /**
         * New land: the columns in which lianas and beards of this tree may hang; null: all. Where crowns overlap each column belongs
         * to one tree, else the first one made would have it.
         */
        public Columns hangs;
        /** New land: whether trees round it wear beards of moss, which end above its leaves. */
        public boolean beards;
        /** Set while a wild tree is placed: the air over the ways round it. A kept tree has its {@link #limits} for that. */
        WayRoom ways;

        /** Whether a wild tree must leave this block to those who pass below. */
        boolean low(int x, int y, int z) {
            return ways != null && ways.low(x, y, z);
        }

        /** The tree is made with the chunk that begins there: it may reach into the chunks round it, no further. */
        public void round(int cx, int cz) {
            minX = cx - 16;
            minZ = cz - 16;
            maxX = cx + 31;
            maxZ = cz + 31;
        }

        boolean within(int x, int z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }

        public void reset() {
            dead = charred = false;
            decay = bared = stand = leanX = leanZ = thin = 0f;
            broken = 999f;
            bark = girth = 1f;
            limits = null;
            hangs = null;
        }
    }

    private static final class Scratch {
        final TreeGrowth growth = new TreeGrowth();
        final float[] room = new float[TreeGrowth.SECTORS];
        final BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        final int[] ground = new int[25];
        /** The ground round the tree as far as it was asked for: a crown asks before every leaf. {@link #UNASKED} for the rest. */
        final int[] far = new int[WIDE * WIDE];
        final FallenStem fallen = new FallenStem();
        final WayRoom ways = new WayRoom();
        /** Cells where a leaf or a liana of another tree had to give way. */
        final it.unimi.dsi.fastutil.longs.LongArrayList changed = new it.unimi.dsi.fastutil.longs.LongArrayList();
    }

    private static final int WIDE = 2 * TreeGrowth.RX + 1, UNASKED = Integer.MIN_VALUE + 1;
    /** No ground to stand on, and none of its leaves may be there either. */
    private static final int NONE = 99;

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);
    private static final int FLAGS = Block.UPDATE_ALL | Block.UPDATE_KNOWN_SHAPE;
    private static final Map<String, BlockState> LEAVES = new ConcurrentHashMap<>();

    private LivingTreePlacer() {
    }

    /** The leaves of this name, not persistent; air for none. */
    public static BlockState leaves(String name) {
        return LEAVES.computeIfAbsent(name, n -> {
            if (n.isEmpty()) return Blocks.AIR.defaultBlockState();
            Block b = BuiltInRegistries.BLOCK.getValue(n.contains(":") ? Identifier.parse(n) : Identifier.withDefaultNamespace(n));
            return b.defaultBlockState();
        });
    }

    /** Grows and places the tree; false if there is no room for its trunk. */
    public static boolean place(LevelAccessor level, Plan plan, Neighbours others) {
        Scratch s = SCRATCH.get();
        try {
            return place(s, level, plan, others);
        } finally {
            // else this thread would keep the 23 x 23 chunks round the last tree, also those of a closed world
            s.growth.letGo();
        }
    }

    private static boolean place(Scratch s, LevelAccessor level, Plan plan, Neighbours others) {
        int fx = plan.foot.getX(), fy = plan.foot.getY(), fz = plan.foot.getZ();
        for (int i = 0; i < 25; i++) {
            int g = i == 12 ? fy : plan.ground.at(fx + i % 5 - 2, fz + i / 5 - 2);
            s.ground[i] = g == Integer.MIN_VALUE ? NONE : g - fy;
        }
        java.util.Arrays.fill(s.far, UNASKED);
        plan.ways = plan.limits == null ? s.ways : null;
        if (plan.ways != null) plan.ways.begin(fx, fz, level instanceof ServerLevel);
        TreeGrowth.Site site = new TreeGrowth.Site() {
            @Override
            public boolean free(int x, int y, int z) {
                return (y >= ground(x, z) || x == 0 && z == 0) && plan.within(fx + x, fz + z) && (plan.limits == null ? !plan.low(fx + x, fy + y, fz + z) : plan.limits.open(x, y, z, false));
            }

            @Override
            public float light(int x, int y, int z) {
                return others.light(x, y, z);
            }

            @Override
            public int ground(int x, int z) {
                if (x >= -2 && x <= 2 && z >= -2 && z <= 2) return s.ground[(z + 2) * 5 + x + 2];
                int i = (z + TreeGrowth.RX) * WIDE + x + TreeGrowth.RX;
                if (Math.abs(x) > TreeGrowth.RX || Math.abs(z) > TreeGrowth.RX) return groundFar(plan, x, z, fy);
                return s.far[i] != UNASKED ? s.far[i] : (s.far[i] = groundFar(plan, x, z, fy));
            }

            @Override
            public boolean soil(int x, int z) {
                return plan.limits == null || plan.limits.soil(x, z);
            }
        };
        others.room(s.room);
        TreeGrowth g = s.growth;
        s.changed.clear();
        plan.hung = 0;
        g.begin(plan.form, plan.seed, site, s.room, plan.leanX, plan.leanZ);
        g.bared = plan.bared;
        g.stand = plan.stand;
        g.girth = plan.girth;
        g.decay = plan.decay;
        g.upright = plan.dead;
        g.broken = plan.broken;
        g.growTo(plan.height);
        g.finish(!plan.dead);
        if (g.woodCount + g.crownCount == 0) return false;
        BlockPos.MutableBlockPos p = s.p;
        boolean making = !(level instanceof net.minecraft.server.level.ServerLevel);
        // the way up must be free: a tree does not start inside a house or a neighbour's trunk
        for (int i = 0; i < g.woodCount; i++) {
            if (plan.limits != null || g.wx[i] != 0 || g.wz[i] != 0 || g.wy[i] > 3 || g.wy[i] < 0) continue;
            BlockState there = level.getBlockState(p.set(fx, fy + g.wy[i], fz));
            // in new land the stilts and boughs of a tree that came first are no hindrance: the wood of the two is sorted out below
            if (!replaceable(there) && !(making && (there.getBlock() instanceof LivingWoodBlock || yields(level, p, there)))) return false;
        }
        LivingWood own = LivingWood.get(plan.form.wood), bare = LivingWood.get("weathered");
        LivingWood wood = plan.charred ? LivingWood.get("charred") : own;
        for (int i = 0; i < g.woodCount; i++) {
            p.set(fx + g.wx[i], fy + g.wy[i], fz + g.wz[i]);
            if (level.isOutsideBuildHeight(p)) continue;
            if (plan.limits != null ? !plan.limits.open(g.wx[i], g.wy[i], g.wz[i], true) : plan.low(p.getX(), p.getY(), p.getZ())) continue;
            BlockState old = level.getBlockState(p);
            boolean mid = plan.limits != null && g.wx[i] == 0 && g.wz[i] == 0 && g.wy[i] >= 0;
            boolean ground = mid || g.wy[i] <= 0 && old.is(BlockTags.SUBSTRATE_OVERWORLD) && Wood.kind(g.w[i]) != Wood.BRANCH;
            // the bark peels from the top down
            LivingWood w = plan.dead && !plan.charred && g.wy[i] > 0 && g.wy[i] / plan.height + 0.3f * (speck(plan.seed, g.wy[i] >> 1) - 0.5f) > plan.bark ? bare : wood;
            boolean water = old.getFluidState().is(net.minecraft.world.level.material.Fluids.WATER);
            BlockState now = LivingBlocks.state(w, g.w[i], water);
            if (making && old.getBlock() instanceof LivingWoodBlock && !mid) {
                boolean foot = !plan.dead && g.wx[i] == 0 && g.wz[i] == 0 && g.wy[i] >= 0 && g.wy[i] <= 3;
                if (!foot && !stronger(now, old, level, p)) continue;
            } else if (!ground && !replaceable(old) && !(making && yields(level, p, old))) continue;
            if (!mid && planted(old)) continue;
            // a pool of the next chunk, dug already or not: the wood stands in its water where it would stand in the soil, and nowhere else
            if (making && old.is(Blocks.WATER) && (g.wy[i] > 0 || Wood.kind(g.w[i]) == Wood.BRANCH)) {
                int soil = site.ground(g.wx[i], g.wz[i]);
                if (soil != NONE && g.wy[i] < soil) continue;
            }
            if (!making && (old.is(BlockTags.LEAVES) || Hangings.hangs(old))) s.changed.add(p.asLong());
            level.setBlock(p, now, FLAGS);
            if (making) taken(level, plan::within, p, old);
        }
        CrownKind crown = CrownKind.of(plan.form.crown);
        for (int i = 0; crown != null && i < g.crownCount; i++) {
            p.set(fx + g.kx[i], fy + g.ky[i], fz + g.kz[i]);
            BlockState old = level.getBlockState(p);
            if (level.isOutsideBuildHeight(p) || planted(old) || plan.low(p.getX(), p.getY(), p.getZ())) continue;
            BlockState st = LivingBlocks.crown(crown, g.ks[i], old.getFluidState().is(net.minecraft.world.level.material.Fluids.WATER));
            boolean foot = making && !plan.dead && g.kx[i] == 0 && g.kz[i] == 0 && g.ky[i] >= 0 && g.ky[i] <= 3;
            if (making && old.getBlock() instanceof LivingWoodBlock ? !foot && !stronger(st, old, level, p) : !replaceable(old) && !(making && yields(level, p, old))) continue;
            if (making && !foot && crown.low() && old.is(BlockTags.LEAVES)) continue;
            if (!making && (old.is(BlockTags.LEAVES) || Hangings.hangs(old))) s.changed.add(p.asLong());
            level.setBlock(p, st, FLAGS);
            if (making) taken(level, plan::within, p, old);
        }
        if (g.leavesCount > 0) {
            BlockState a = leaves(plan.form.leaves), b = plan.form.leaves2.isEmpty() ? a : leaves(plan.form.leaves2);
            if (a.getBlock() instanceof LeavesBlock) {
                for (int i = 0; i < g.leavesCount; i++) {
                    p.set(fx + g.lx[i], fy + g.ly[i], fz + g.lz[i]);
                    if (level.isOutsideBuildHeight(p)) continue;
                    BlockState old = level.getBlockState(p);
                    if (!replaceable(old) && !(making && yields(level, p, old)) || plan.low(p.getX(), p.getY(), p.getZ())) continue;
                    int l = g.l[i];
                    // a sick crown keeps leaves on the twigs only
                    if (plan.thin > 0f && ((l & 7) > 1 || speck(plan.seed, i + 67000) > plan.thin)) continue;
                    if (!making && Hangings.hangs(old)) s.changed.add(p.asLong());
                    BlockState st = ((l & 8) != 0 ? b : a).setValue(LeavesBlock.DISTANCE, Math.max(1, l & 7));
                    if (!old.getFluidState().isEmpty()) st = st.setValue(BlockStateProperties.WATERLOGGED, true);
                    if (old.getBlock() instanceof LeavesBlock && !nearer(st, old)) continue;
                    level.setBlock(p, st, FLAGS);
                    if (making && !(old.getBlock() instanceof LeavesBlock)) taken(level, plan::within, p, old);
                }
            }
        }
        if (!s.changed.isEmpty()) Hangings.settle(level, s.changed);
        if (making && plan.beards) Hangings.trim(level, plan, g);
        if (!plan.dead && plan.thin == 0f && plan.limits == null) plan.hung = Hangings.add(level, plan, g, making ? site : null);
        return true;
    }

    /** Where two crowns meet the leaf nearer to its wood stays, whichever tree comes first: chunks are made in any order. */
    private static boolean nearer(BlockState leaf, BlockState there) {
        if (there.getValue(LeavesBlock.PERSISTENT)) return false;
        int d = leaf.getValue(LeavesBlock.DISTANCE) - there.getValue(LeavesBlock.DISTANCE);
        return d != 0 ? d < 0 : Block.getId(leaf) < Block.getId(there);
    }

    /**
     * Where the wood of two trees of new land meets, the thicker stays, whichever tree comes first; the foot of a living tree stays
     * in any case.
     */
    private static boolean stronger(BlockState wood, BlockState there, LevelAccessor level, BlockPos p) {
        int d = strength(wood) - strength(there);
        return (d != 0 ? d > 0 : Block.getId(wood) < Block.getId(there)) && !feet.test(level, p);
    }

    /** Whether a place belongs to the foot of a living tree (a test without chunks puts its own here). */
    static java.util.function.BiPredicate<LevelAccessor, BlockPos> feet = LivingTrees::foot;

    private static int strength(BlockState s) {
        if (s.getBlock() instanceof CrownBlock) return 0;
        int w = LivingWoodBlock.packed(s);
        return Wood.kind(w) != Wood.BRANCH ? 100 : Wood.isCrown(w) ? 0 : Wood.radius(w);
    }

    static float speck(long seed, int i) {
        long h = (seed ^ i * 0x9E3779B97F4A7C15L) * 0xBF58476D1CE4E5B9L;
        return ((h ^ h >>> 29) * 0x94D049BB133111EBL >>> 40) / (float) (1 << 24);
    }

    /**
     * Ground for a stem that comes down with the chunk that begins there: none beyond the chunks round it. A long stem that is
     * turned aside for want of room points further than it was cut for.
     */
    public static Ground round(Ground ground, int cx, int cz) {
        return (x, z) -> x >= cx - 16 && z >= cz - 16 && x <= cx + 31 && z <= cz + 31 ? ground.at(x, z) : Integer.MIN_VALUE;
    }

    /**
     * Lays a dead stem on the ground from {@code foot} towards {@code angle}: length in blocks, radius of the butt in
     * sixteenths, {@code rot} 0..1, and whether it came down with its roots. It stays within {@code reach} blocks of
     * the foot. False, and nothing done, if there is no room for it.
     */
    public static boolean fallen(LevelAccessor level, BlockPos foot, LivingWood wood, float angle, float length, float radius, float rot,
                                 boolean roots, boolean mossy, long seed, Ground ground) {
        Scratch s = SCRATCH.get();
        FallenStem f = s.fallen;
        BlockPos.MutableBlockPos p = s.p;
        int fx = foot.getX(), fy = foot.getY(), fz = foot.getZ();
        FallenStem.Ground under = (x, z) -> {
            int g = ground.at(fx + x, fz + z);
            return g == Integer.MIN_VALUE ? FallenStem.Ground.NONE : g - fy;
        };
        s.ways.begin(fx, fz, level instanceof net.minecraft.server.level.ServerLevel);
        boolean fresh = !(level instanceof net.minecraft.server.level.ServerLevel);
        boolean laid = false;
        for (int t = 0; t < 4 && !laid; t++) {
            laid = f.lay(under, angle + (t + 1) / 2 * (t % 2 == 0 ? 0.45f : -0.45f), length, radius, rot, roots, seed);
            for (int i = 0; i < f.stem && laid; i++) {
                BlockState old = level.getBlockState(p.set(fx + f.x[i], fy + f.y[i], fz + f.z[i]));
                laid = !level.isOutsideBuildHeight(p) && !old.is(BlockTags.LEAVES) && old.getFluidState().isEmpty() && (replaceable(old) || fresh && yields(level, p, old)) && !s.ways.way(p.getX(), p.getY(), p.getZ());
            }
        }
        if (!laid) return false;
        for (int i = 0; i < f.count; i++) {
            BlockState old = level.getBlockState(p.set(fx + f.x[i], fy + f.y[i], fz + f.z[i]));
            if (level.isOutsideBuildHeight(p) || !replaceable(old) && !(fresh && yields(level, p, old)) || s.ways.cave(p.getX(), p.getY(), p.getZ())) continue;
            if (!fresh) clear(level, p, old);
            level.setBlock(p, LivingBlocks.state(wood, f.w[i], old.getFluidState().is(net.minecraft.world.level.material.Fluids.WATER)), FLAGS);
            if (fresh) taken(level, (x, z) -> ground.at(x, z) != Integer.MIN_VALUE, p, old);
        }
        for (int i = 0; mossy && i < f.stem; i++) {
            if (com.github.xandergos.terraindiffusionmc.trees.core.Wood.radius(f.w[i]) < 8 || speck(seed, i + 40) > 0.55f) continue;
            if (level.getBlockState(p.set(fx + f.x[i], fy + f.y[i] + 1, fz + f.z[i])).isAir()) level.setBlock(p, Blocks.MOSS_CARPET.defaultBlockState(), FLAGS);
        }
        return true;
    }

    /** The other half of a tall plant goes with the half that gives way. */
    private static void clear(LevelAccessor level, BlockPos p, BlockState old) {
        if (!old.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) return;
        BlockPos o = old.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER
                ? p.above() : p.below();
        if (level.getBlockState(o).is(old.getBlock())) level.setBlock(o, Blocks.AIR.defaultBlockState(), FLAGS);
    }

    /**
     * Ground further out, for roots and leaves. A column that the tree may not fill is not asked for: a chunk that is being made
     * may look at the chunks round it only, those further out may not be there yet, and a wide crown at its edge reaches there.
     */
    private static int groundFar(Plan plan, int x, int z, int fy) {
        int gx = plan.foot.getX() + x, gz = plan.foot.getZ() + z;
        int g = plan.within(gx, gz) ? plan.ground.at(gx, gz) : Integer.MIN_VALUE;
        return g == Integer.MIN_VALUE ? NONE : g - fy;
    }

    /**
     * What a tree takes the place of while land is made, as it always does with grass: where a limb or the leaves of a tree reach the
     * ground, or a cane, it must not matter which of the two was there first. A shrub of its own stays, and so do crops.
     */
    private static boolean yields(LevelAccessor level, BlockPos p, BlockState s) {
        Block b = s.getBlock();
        if (b instanceof CrownBlock) return CrownBlock.kind(s).low() && !feet.test(level, p);
        return b instanceof VegetationBlock && !(b instanceof CropBlock) || b instanceof SugarCaneBlock || b instanceof BigDripleafBlock || b == Blocks.BAMBOO || Hangings.loose(s);
    }

    /** While land is made: a tree has taken a place where {@code old} was; what hung from it or stood on it goes too, as if it had never been. */
    private static void taken(LevelAccessor level, Columns within, BlockPos at, BlockState old) {
        if (old.isAir()) return;
        Hangings.cut(level, within, at, old);
        if (old.is(BlockTags.SUBSTRATE_OVERWORLD)) {
            // a root in the place of the soil: what grew on it finds none there, whichever came first (fallen leaves lie on anything)
            BlockPos above = at.above();
            BlockState on = level.getBlockState(above);
            if (on.getBlock() instanceof GroundDecorBlock || !(on.getBlock() instanceof LeafLitterBlock) && !Hangings.loose(on) && yields(level, above, on)) {
                gone(level, above);
                taken(level, within, above, on);
            }
            return;
        }
        Block b = old.getBlock();
        if (b instanceof SeedlingBlock) LivingTrees.forget(level, at);
        boolean tall = b instanceof DoublePlantBlock;
        if (!tall && !(b instanceof SugarCaneBlock) && !(b instanceof BigDripleafBlock) && b != Blocks.BAMBOO) return;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        if (tall && old.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER) gone(level, p.setWithOffset(at, 0, -1, 0));
        else for (p.setWithOffset(at, 0, 1, 0); level.getBlockState(p).is(b); p.move(0, 1, 0)) gone(level, p);
        if (b != Blocks.BAMBOO) return;
        int n = 0;
        while (level.getBlockState(p.setWithOffset(at, 0, -n - 1, 0)).is(b)) n++;
        if (n > 0) cane(level, at.below(n), n);
    }

    private static void gone(LevelAccessor level, BlockPos p) {
        level.setBlock(p, level.getFluidState(p).createLegacyBlock(), FLAGS);
    }

    /** While land is made: whether bamboo may grow through a place: nothing is there but what hangs from a tree. */
    public static boolean caneRoom(BlockState s) {
        return s.isAir() || Hangings.hangs(s);
    }

    /** While land is made: a cane of bamboo of this many blocks, its leaves at the top as in the game. */
    public static void cane(LevelAccessor level, BlockPos foot, int n) {
        BlockState stem = Blocks.BAMBOO.defaultBlockState().setValue(BlockStateProperties.AGE_1, 1);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int i = 0; i < n; i++) {
            int top = n < 4 ? 9 : n - 1 - i;
            BlockState now = top > 2 ? stem : stem.setValue(BlockStateProperties.BAMBOO_LEAVES, top < 2 ? BambooLeaves.LARGE : BambooLeaves.SMALL)
                    .setValue(BlockStateProperties.STAGE, top == 0 ? 1 : 0);
            BlockState old = level.getBlockState(p.setWithOffset(foot, 0, i, 0));
            if (old == now) continue;
            level.setBlock(p, now, FLAGS);
            if (Hangings.hangs(old)) Hangings.under(level, p, old);
        }
        Hangings.trim(level, p.setWithOffset(foot, 0, n - 1, 0));
    }

    /** Leaves that people set: a hedge or a clipped bush. No tree grows through them. */
    private static boolean planted(BlockState s) {
        return s.getBlock() instanceof LeavesBlock && s.getValue(LeavesBlock.PERSISTENT);
    }

    /** What a tree may take the place of. */
    static boolean replaceable(BlockState s) {
        return s.isAir() || s.is(BlockTags.REPLACEABLE_BY_TREES) || s.is(BlockTags.LEAVES) || s.is(Blocks.MOSS_CARPET) || s.is(Blocks.WATER)
                || s.canBeReplaced() && !(s.getBlock() instanceof LivingWoodBlock);
    }
}
