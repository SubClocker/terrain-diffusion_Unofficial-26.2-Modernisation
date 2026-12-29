package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.trees.block.LivingWood;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.Dirs;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeGrowth;
import com.github.xandergos.terraindiffusionmc.trees.core.Wood;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.HangingMossBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTypes;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What lives on the trees of new land: lianas from the rim of rain forest crowns, beards of moss (Tillandsia on bald
 * cypress and live oak, Usnea in cloud forest), cocoa pods on the trunk, a wild bees' nest. How much a form carries is
 * in its line of {@code tree_forms_v1.txt}: {@code vine=} share of the leaf blocks with a liana, {@code moss=} share with
 * a beard, {@code cocoa=} and {@code bees=} share of the trees.
 */
public final class Hangings {
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private Hangings() {
    }

    /**
     * Number of blocks added to the tree just grown and placed. {@code land}: its surroundings while land is made, else null. Then it
     * must not matter which of two trees comes first: every column belongs to one tree and has one liana or beard at most, these
     * give way to the wood and the leaves of the others ({@link #cut}, {@link #trim}), and they end above the plants of the ground.
     */
    static int add(LevelAccessor level, LivingTreePlacer.Plan plan, TreeGrowth g, TreeGrowth.Site land) {
        TreeForm form = plan.form;
        float vines = form.flag("vine"), moss = form.flag("moss"), cocoa = form.flag("cocoa"), bees = form.flag("bees");
        if (vines + moss + cocoa + bees == 0f || plan.height < 0.4f * form.hLo) return 0;
        // one tree is hung with them, the next has hardly any
        float own = LivingTreePlacer.speck(plan.seed, 5), share = Math.max(0f, 2.2f * own - 0.5f);
        int n = 0;
        if (vines + moss > 0f && share > 0f) n = land == null ? crown(level, plan, g, vines * share, moss * share) : made(level, plan, g, land, MORE_VINES * vines * share, MORE_MOSS * moss * share);
        if (cocoa > 0f && LivingTreePlacer.speck(plan.seed, 6) < cocoa) n += pods(level, plan, g, land != null);
        if (bees > 0f && LivingTreePlacer.speck(plan.seed, 7) < bees) n += nest(level, plan, g);
        return n;
    }

    private static int crown(LevelAccessor level, LivingTreePlacer.Plan plan, TreeGrowth g, float vines, float moss) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int fx = plan.foot.getX(), fy = plan.foot.getY(), fz = plan.foot.getZ(), made = 0;
        BlockState beard = Blocks.PALE_HANGING_MOSS.defaultBlockState();
        for (int i = 0; i < g.leavesCount; i++) {
            boolean liana = LivingTreePlacer.speck(plan.seed, i + 27000) < vines, hair = LivingTreePlacer.speck(plan.seed, i + 7000) < moss;
            if (!liana && !hair) continue;
            int x = fx + g.lx[i], y = fy + g.ly[i], z = fz + g.lz[i];
            if (!level.getBlockState(p.set(x, y, z)).is(BlockTags.LEAVES)) continue;
            if (hair) {
                float u = LivingTreePlacer.speck(plan.seed, i + 17000);
                int want = 1 + (int) (4.4f * u * u), n = 0;
                // the last block over the ground stays free
                while (n <= want && !plan.low(x, y - n - 1, z) && open(level, p.set(x, y - n - 1, z))) n++;
                n = Math.min(want, n - 1);
                for (int k = 1; k <= n; k++, made++) level.setBlock(p.set(x, y - k, z), beard.setValue(HangingMossBlock.TIP, k == n), FLAGS);
            }
            if (!liana) continue;
            Direction d = Direction.from2DDataValue((int) (4 * LivingTreePlacer.speck(plan.seed, i + 37000)));
            int vx = x + d.getStepX(), vz = z + d.getStepZ();
            if (!plan.within(vx, vz)) continue;
            BlockState vine = Blocks.VINE.defaultBlockState().setValue(VineBlock.getPropertyForFace(d.getOpposite()), true);
            float u = LivingTreePlacer.speck(plan.seed, i + 47000);
            int want = 2 + (int) (Math.min(14f, 0.45f * plan.height) * u * u);
            for (int k = 0; k < want && !plan.low(vx, y - k, vz) && open(level, p.set(vx, y - k, vz)); k++, made++) level.setBlock(p, vine, FLAGS);
        }
        return made;
    }

    /** Where a column has one strand only and crowns share the columns, more leaves must bear one for as many to hang in the end. */
    private static final float MORE_VINES = 1.73f, MORE_MOSS = 1.36f;

    /** {@link #crown} while land is made. */
    private static int made(LevelAccessor level, LivingTreePlacer.Plan plan, TreeGrowth g, TreeGrowth.Site land, float vines, float moss) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        java.util.BitSet used = new java.util.BitSet();
        int fx = plan.foot.getX(), fy = plan.foot.getY(), fz = plan.foot.getZ(), made = 0;
        BlockState beard = Blocks.PALE_HANGING_MOSS.defaultBlockState();
        for (int i = 0; i < g.leavesCount; i++) {
            boolean liana = LivingTreePlacer.speck(plan.seed, i + 27000) < vines, hair = LivingTreePlacer.speck(plan.seed, i + 7000) < moss;
            if (!liana && !hair) continue;
            int x = g.lx[i], y = g.ly[i], z = g.lz[i];
            boolean leaf = level.getBlockState(p.set(fx + x, fy + y, fz + z)).is(BlockTags.LEAVES);
            if (hair && first(used, x, z) && leaf && (plan.hangs == null || plan.hangs.at(fx + x, fz + z))) {
                float u = LivingTreePlacer.speck(plan.seed, i + 17000);
                int want = 1 + (int) (4.4f * u * u), n = 0, low = land.ground(x, z) + 2;
                while (n <= want && y - n - 1 >= low && !plan.low(fx + x, fy + y - n - 1, fz + z) && open(level, p.set(fx + x, fy + y - n - 1, fz + z))) n++;
                n = Math.min(want, n - 1);
                for (int k = 1; k <= n; k++, made++) level.setBlock(p.set(fx + x, fy + y - k, fz + z), beard.setValue(HangingMossBlock.TIP, k == n), FLAGS);
            }
            if (!liana) continue;
            Direction d = Direction.from2DDataValue((int) (4 * LivingTreePlacer.speck(plan.seed, i + 37000)));
            x += d.getStepX();
            z += d.getStepZ();
            if (!first(used, x, z) || !leaf || !plan.within(fx + x, fz + z) || plan.hangs != null && !plan.hangs.at(fx + x, fz + z)) continue;
            BlockState vine = Blocks.VINE.defaultBlockState().setValue(VineBlock.getPropertyForFace(d.getOpposite()), true);
            float u = LivingTreePlacer.speck(plan.seed, i + 47000);
            int want = 2 + (int) (Math.min(14f, 0.45f * plan.height) * u * u), low = land.ground(x, z) + 3;
            for (int k = 0; k < want && y - k >= low && !plan.low(fx + x, fy + y - k, fz + z) && open(level, p.set(fx + x, fy + y - k, fz + z)); k++, made++) level.setBlock(p, vine, FLAGS);
        }
        return made;
    }

    private static boolean first(java.util.BitSet used, int x, int z) {
        int i = (z + TreeGrowth.RX + 1) * (2 * TreeGrowth.RX + 3) + x + TreeGrowth.RX + 1;
        if (used.get(i)) return false;
        used.set(i);
        return true;
    }

    /**
     * The square of how far a tree reaches. The tree for which the square of the distance is the smallest share of it has a column
     * where crowns overlap. (Of two with the same share the one further west, then north.)
     */
    public static float reach(TreeForm form, float height) {
        float r = Math.max(1f, form.crown(height, form.radiusOpen));
        return r * r;
    }

    /** What gives way to the wood and the leaves of another tree while land is made. */
    public static boolean loose(BlockState s) {
        return hangs(s) || s.is(Blocks.COCOA) || s.is(Blocks.BEE_NEST);
    }

    /**
     * While land is made: a tree has taken a place where {@code old} was. What hung there goes with all of it that hung below, and
     * where wood takes the place of a leaf, what began at that leaf: as if this tree had stood there first.
     */
    static void cut(LevelAccessor level, LivingTreePlacer.Columns within, BlockPos at, BlockState old) {
        boolean leaf = old.is(BlockTags.LEAVES);
        if (!leaf && !hangs(old)) return;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        p.setWithOffset(at, Direction.DOWN);
        if (!leaf) {
            fall(level, p, old);
            return;
        }
        BlockState s = level.getBlockState(p);
        if (s.is(Blocks.PALE_HANGING_MOSS)) fall(level, p, s);
        for (Direction d : Direction.Plane.HORIZONTAL) {
            p.setWithOffset(at, d);
            if (!within.at(p.getX(), p.getZ())) continue;
            s = level.getBlockState(p);
            if (!(s.getBlock() instanceof VineBlock) || !s.getValue(VineBlock.getPropertyForFace(d.getOpposite()))) continue;
            // (one that began higher up hangs on)
            if (level.getBlockState(p.move(Direction.UP)) == s) continue;
            fall(level, p.move(Direction.DOWN), s);
        }
    }

    private static void fall(LevelAccessor level, BlockPos.MutableBlockPos p, BlockState like) {
        for (; !level.isOutsideBuildHeight(p); p.move(Direction.DOWN)) {
            BlockState s = level.getBlockState(p);
            if (s != like && !(s.is(Blocks.PALE_HANGING_MOSS) && like.is(Blocks.PALE_HANGING_MOSS))) return;
            level.setBlock(p, Blocks.AIR.defaultBlockState(), FLAGS);
        }
    }

    /** While land is made: beards that touch the tree just placed from above end a block higher. */
    static void trim(LevelAccessor level, LivingTreePlacer.Plan plan, TreeGrowth g) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int fx = plan.foot.getX(), fy = plan.foot.getY(), fz = plan.foot.getZ();
        for (int i = 0; i < g.woodCount; i++) trim(level, p.set(fx + g.wx[i], fy + g.wy[i], fz + g.wz[i]));
        for (int i = 0; i < g.crownCount; i++) trim(level, p.set(fx + g.kx[i], fy + g.ky[i], fz + g.kz[i]));
        // (what is below leaves of its own has no beard of another right over it)
        for (int i = 0; i < g.leavesCount; i++) if (!g.leafy(g.lx[i], g.ly[i] + 1, g.lz[i])) trim(level, p.set(fx + g.lx[i], fy + g.ly[i], fz + g.lz[i]));
    }

    /** While land is made: something has taken a place where a liana or beard was; what hung below it goes. */
    static void under(LevelAccessor level, BlockPos at, BlockState old) {
        fall(level, new BlockPos.MutableBlockPos().setWithOffset(at, Direction.DOWN), old);
    }

    static void trim(LevelAccessor level, BlockPos.MutableBlockPos p) {
        if (!level.getBlockState(p.move(Direction.UP)).is(Blocks.PALE_HANGING_MOSS)) return;
        BlockState under = level.getBlockState(p.move(Direction.DOWN));
        if (under.isAir() || hangs(under)) return;
        level.setBlock(p.move(Direction.UP), Blocks.AIR.defaultBlockState(), FLAGS);
        BlockState above = level.getBlockState(p.move(Direction.UP));
        if (above.is(Blocks.PALE_HANGING_MOSS)) level.setBlock(p, above.setValue(HangingMossBlock.TIP, true), FLAGS);
    }

    private static boolean open(LevelAccessor level, BlockPos p) {
        return !level.isOutsideBuildHeight(p) && level.getBlockState(p).isAir();
    }

    /** Pods sit on the trunk itself, where it is one block thick. */
    private static int pods(LevelAccessor level, LivingTreePlacer.Plan plan, TreeGrowth g, boolean making) {
        int made = 0;
        for (int i = 0, places = 0; i < g.woodCount && places < 4; i++) {
            if (g.wy[i] < 1 || g.wy[i] > 9 || LivingTreePlacer.speck(plan.seed, i + 57000) > 0.35f) continue;
            BlockPos at = plan.foot.offset(g.wx[i], g.wy[i], g.wz[i]);
            Direction d = Direction.from2DDataValue((int) (4 * LivingTreePlacer.speck(plan.seed, i + 58000)));
            BlockPos q = at.relative(d);
            if (!plan.within(q.getX(), q.getZ())) continue;
            // (while land is made its own wood counts, not what another tree has made of it, and a place that is taken counts too)
            if (making ? !bearsPods(plan.form.wood, g.w[i]) : !bearsPods(level.getBlockState(at))) continue;
            boolean free = open(level, q);
            if (free || making) places++;
            if (!free) continue;
            level.setBlock(q, Blocks.COCOA.defaultBlockState().setValue(CocoaBlock.FACING, d.getOpposite())
                    .setValue(CocoaBlock.AGE, (int) (3 * LivingTreePlacer.speck(plan.seed, i + 59000))), FLAGS);
            made++;
        }
        return made;
    }

    /** Whether cocoa can sit on this: a stem of jungle wood just as thick as a block, so that the pod touches the bark. */
    public static boolean bearsPods(BlockState s) {
        return s.getBlock() instanceof LivingWoodBlock b && b.wood == LivingWood.get("jungle") && bearsPods("jungle", LivingWoodBlock.packed(s));
    }

    private static boolean bearsPods(String wood, int w) {
        return wood.equals("jungle") && Wood.kind(w) == Wood.BRANCH && Wood.radius(w) == 8 && Wood.dir(w) == Dirs.DOWN;
    }

    /** A nest on the trunk just under the crown. */
    private static int nest(LevelAccessor level, LivingTreePlacer.Plan plan, TreeGrowth g) {
        int low = Integer.MAX_VALUE;
        for (int i = 0; i < g.leavesCount; i++) if (Math.abs(g.lx[i]) + Math.abs(g.lz[i]) <= 2) low = Math.min(low, g.ly[i]);
        for (int i = 0; i < g.woodCount && low != Integer.MAX_VALUE; i++) {
            int w = g.w[i];
            // the nest is a full block: it needs a stem that reaches it
            if (g.wy[i] < 2 || g.wy[i] >= low || g.wy[i] < low - 3 || Wood.kind(w) != Wood.BRANCH || Wood.radius(w) < 6 || Wood.dir(w) != Dirs.DOWN) continue;
            Direction d = Direction.from2DDataValue((int) (4 * LivingTreePlacer.speck(plan.seed, 8)));
            BlockPos at = plan.foot.offset(g.wx[i], g.wy[i], g.wz[i]).relative(d);
            if (!plan.within(at.getX(), at.getZ()) || !open(level, at)) return 0;
            level.setBlock(at, Blocks.BEE_NEST.defaultBlockState().setValue(BeehiveBlock.FACING, d), FLAGS);
            level.getBlockEntity(at, BlockEntityTypes.BEEHIVE).ifPresent(b -> {
                for (int k = 2 + (int) (2 * LivingTreePlacer.speck(plan.seed, 9)); k > 0; k--) {
                    b.storeBee(BeehiveBlockEntity.Occupant.create((int) (599 * LivingTreePlacer.speck(plan.seed, 9 + k))));
                }
            });
            return 1;
        }
        return 0;
    }

    /**
     * Takes away the lianas and beards that a change at these cells has left hanging on nothing. (Trees are written
     * without the game's updates of neighbours.)
     */
    static void settle(LevelAccessor level, LongArrayList changed) {
        for (int i = 0; i < changed.size(); i++) settle(level, changed.getLong(i));
    }

    static void settle(LevelAccessor level, long changed) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(), q = new BlockPos.MutableBlockPos();
        p.set(changed);
        for (Direction d : Direction.values()) {
            if (d == Direction.UP) continue;
            q.setWithOffset(p, d);
            for (int k = 0; k < 40 && !level.isOutsideBuildHeight(q); k++) {
                BlockState s = level.getBlockState(q), n;
                if (s.getBlock() instanceof VineBlock) n = Block.updateFromNeighbourShapes(s, level, q);
                else if (s.is(Blocks.PALE_HANGING_MOSS)) n = s.canSurvive(level, q) ? s : Blocks.AIR.defaultBlockState();
                else break;
                if (n == s) break;
                level.setBlock(q, n, FLAGS);
                q.move(Direction.DOWN);
            }
        }
    }

    static boolean hangs(BlockState s) {
        return s.getBlock() instanceof VineBlock || s.is(Blocks.PALE_HANGING_MOSS);
    }
}
