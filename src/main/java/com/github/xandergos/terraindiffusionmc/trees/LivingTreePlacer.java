package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.trees.block.LivingBlocks;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWood;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.CrownKind;
import com.github.xandergos.terraindiffusionmc.trees.core.Neighbours;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeGrowth;
import com.github.xandergos.terraindiffusionmc.trees.core.Wood;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Grows a tree in one go and writes it into a level: how the forests of new land are made. */
public final class LivingTreePlacer {
    /** Height of the ground (first free cell) of a column in world coordinates; {@code Integer.MIN_VALUE}: none. */
    public interface Ground {
        int at(int x, int z);
    }

    /** One tree to be placed. */
    public static final class Plan {
        public TreeForm form;
        public long seed;
        public BlockPos foot;
        public float height;
        public float leanX, leanZ;
        /** Dead and leafless; {@link #wood} then says what is left of it. */
        public boolean dead;
        /** The wood instead of the form's own, or null; {@code topWood} for the upper part of a dead tree. */
        public LivingWood wood, topWood;
        public Ground ground;
    }

    private static final class Scratch {
        final TreeGrowth growth = new TreeGrowth();
        final float[] room = new float[TreeGrowth.SECTORS];
        final BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        final int[] ground = new int[25];
    }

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
        int fx = plan.foot.getX(), fy = plan.foot.getY(), fz = plan.foot.getZ();
        for (int i = 0; i < 25; i++) {
            int g = i == 12 ? fy : plan.ground.at(fx + i % 5 - 2, fz + i / 5 - 2);
            s.ground[i] = g == Integer.MIN_VALUE ? 99 : g - fy;
        }
        TreeGrowth.Site site = new TreeGrowth.Site() {
            @Override
            public boolean free(int x, int y, int z) {
                return y >= ground(x, z) || (x == 0 && z == 0);
            }

            @Override
            public float light(int x, int y, int z) {
                return others.light(x, y, z);
            }

            @Override
            public int ground(int x, int z) {
                if (x >= -2 && x <= 2 && z >= -2 && z <= 2) return s.ground[(z + 2) * 5 + x + 2];
                return groundFar(plan, x, z, fy);
            }
        };
        others.room(s.room);
        TreeGrowth g = s.growth;
        g.begin(plan.form, plan.seed, site, s.room, plan.leanX, plan.leanZ);
        g.growTo(plan.height);
        g.finish(!plan.dead);
        if (g.woodCount + g.crownCount == 0) return false;
        BlockPos.MutableBlockPos p = s.p;
        // the way up must be free: a tree does not start inside a house or a neighbour's trunk
        for (int i = 0; i < g.woodCount; i++) {
            if (g.wx[i] != 0 || g.wz[i] != 0 || g.wy[i] > 3 || g.wy[i] < 0) continue;
            if (!replaceable(level.getBlockState(p.set(fx, fy + g.wy[i], fz)))) return false;
        }
        LivingWood wood = plan.wood != null ? plan.wood : LivingWood.get(plan.form.wood);
        for (int i = 0; i < g.woodCount; i++) {
            p.set(fx + g.wx[i], fy + g.wy[i], fz + g.wz[i]);
            if (level.isOutsideBuildHeight(p)) continue;
            BlockState old = level.getBlockState(p);
            boolean ground = g.wy[i] <= 0 && old.is(BlockTags.SUBSTRATE_OVERWORLD) && Wood.kind(g.w[i]) != Wood.BRANCH;
            if (!ground && !replaceable(old)) continue;
            LivingWood w = plan.topWood != null && g.wy[i] > plan.height * 0.4f ? plan.topWood : wood;
            boolean water = old.getFluidState().is(net.minecraft.world.level.material.Fluids.WATER);
            level.setBlock(p, LivingBlocks.state(w, g.w[i], water), FLAGS);
        }
        CrownKind crown = CrownKind.of(plan.form.crown);
        for (int i = 0; crown != null && i < g.crownCount; i++) {
            p.set(fx + g.kx[i], fy + g.ky[i], fz + g.kz[i]);
            BlockState old = level.getBlockState(p);
            if (level.isOutsideBuildHeight(p) || !replaceable(old)) continue;
            level.setBlock(p, LivingBlocks.crown(crown, g.ks[i], old.getFluidState().is(net.minecraft.world.level.material.Fluids.WATER)), FLAGS);
        }
        if (g.leavesCount > 0) {
            BlockState a = leaves(plan.form.leaves), b = plan.form.leaves2.isEmpty() ? a : leaves(plan.form.leaves2);
            if (a.getBlock() instanceof LeavesBlock) {
                for (int i = 0; i < g.leavesCount; i++) {
                    p.set(fx + g.lx[i], fy + g.ly[i], fz + g.lz[i]);
                    if (level.isOutsideBuildHeight(p)) continue;
                    BlockState old = level.getBlockState(p);
                    if (old.getBlock() instanceof LeavesBlock || !replaceable(old)) continue;
                    int l = g.l[i];
                    BlockState st = ((l & 8) != 0 ? b : a).setValue(LeavesBlock.DISTANCE, Math.max(1, l & 7));
                    if (!old.getFluidState().isEmpty()) st = st.setValue(BlockStateProperties.WATERLOGGED, true);
                    level.setBlock(p, st, FLAGS);
                }
            }
        }
        return true;
    }

    private static int groundFar(Plan plan, int x, int z, int fy) {
        // only roots and low leaves ask this far out
        int g = plan.ground.at(plan.foot.getX() + x, plan.foot.getZ() + z);
        return g == Integer.MIN_VALUE ? 99 : g - fy;
    }

    /** What a tree may take the place of. */
    static boolean replaceable(BlockState s) {
        return s.isAir() || s.is(BlockTags.REPLACEABLE_BY_TREES) || s.is(BlockTags.LEAVES) || s.is(Blocks.WATER)
                || s.canBeReplaced() && !(s.getBlock() instanceof LivingWoodBlock);
    }
}
