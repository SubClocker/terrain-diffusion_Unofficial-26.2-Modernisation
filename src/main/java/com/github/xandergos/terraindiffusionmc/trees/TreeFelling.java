package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.trees.block.CrownBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWood;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.TrunkBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Felling: when a piece of trunk or branch goes, everything that grew from it comes down as one piece
 * ({@link FallingTree}) with the leaves that hang on it. A trunk turns over its hinge, away from the cut and to the
 * side it is heavy on; a cut limb drops. The wood it was made of falls out as ordinary logs by its volume.
 */
public final class TreeFelling {
    private record Cut(BlockPos pos, Player player) {
    }

    private static final ThreadLocal<int[]> QUIET = ThreadLocal.withInitial(() -> new int[1]);
    private static final ThreadLocal<Cut> CUT = new ThreadLocal<>();

    private TreeFelling() {
    }

    /** Runs changes to living wood that must not bring anything down (growth, stripping, felling itself). */
    public static void quietly(Runnable r) {
        int[] q = QUIET.get();
        q[0]++;
        try {
            r.run();
        } finally {
            q[0]--;
        }
    }

    /** Factor on the time a cut takes. */
    public static float cutTime() {
        return TreeSettings.cutTime();
    }

    /** A player is about to break the wood at pos. */
    public static void cutBy(ServerLevel level, BlockPos pos, BlockState state, Player player) {
        CUT.set(new Cut(pos.immutable(), player));
    }

    /** The wood at pos has gone, by whatever cause. */
    public static void removed(ServerLevel level, BlockPos pos, BlockState was) {
        Cut c = CUT.get();
        CUT.remove();
        if (QUIET.get()[0] > 0 || level.getServer().isStopped()) return;
        fell(level, pos.immutable(), was, c != null && c.pos.equals(pos) ? c.player : null);
    }

    private static void fell(ServerLevel level, BlockPos pos, BlockState was, Player player) {
        Long2ObjectLinkedOpenHashMap<BlockState> cut = new Long2ObjectLinkedOpenHashMap<>(), up = new Long2ObjectLinkedOpenHashMap<>(),
                leaves = new Long2ObjectLinkedOpenHashMap<>();
        if (TreeSettings.felling()) {
            TreeCells.above(level, pos, was, cut, up);
        } else if (was.getBlock() instanceof TrunkBlock) {
            // without felling a cut takes its own layer only
            TreeCells.layer(level, TrunkBlock.core(was, pos), cut);
        }
        cut.putIfAbsent(pos.asLong(), was);
        BlockPos foot = TreeCells.footOf(level, pos, was);
        TreeRecord tree = LivingTrees.at(level, foot);
        Long2ObjectLinkedOpenHashMap<BlockState> roots = new Long2ObjectLinkedOpenHashMap<>();
        TreeCells.roots(foot, cut, up, roots);
        cut.putAll(roots);   // roots come out with the stump; they are not carried by the trunk
        List<Long> wood = new ArrayList<>(up.size() + cut.size());
        wood.addAll(up.keySet());
        wood.addAll(cut.keySet());
        TreeCells.leaves(level, wood, leaves);

        Map<LivingWood, Float> volume = new LinkedHashMap<>();
        for (BlockState s : cut.values()) volume.merge(((LivingWoodBlock) s.getBlock()).wood, TreeCells.volume(s), Float::sum);
        for (BlockState s : up.values()) volume.merge(((LivingWoodBlock) s.getBlock()).wood, TreeCells.volume(s), Float::sum);
        boolean drops = player == null || !player.preventsBlockDrops();
        List<ItemStack> items = new ArrayList<>();
        if (drops) {
            logs(volume, level.getRandom(), items);
            TreeSeeds.fromTree(tree, () -> foliage(level, leaves, player, items));
            int crowns = 0;
            for (var m : List.of(cut, up)) for (BlockState s : m.values()) if (s.getBlock() instanceof CrownBlock) crowns++;
            TreeSeeds.fromCrowns(level, tree, crowns, items);
        }

        quietly(() -> {
            clear(level, cut);
            clear(level, up);
            clear(level, leaves);
        });
        tidy(level, up, leaves);
        for (var m : List.of(cut, up, leaves)) TreeCells.recount(level, m.keySet());
        if (tree != null) after(level, foot, tree);

        if (up.isEmpty() && leaves.size() < 4) {
            for (ItemStack i : items) Block.popResource(level, pos, i);
            return;
        }
        FallingTree.start(level, pos, was, up, leaves, items, player == null ? null : player.position());
    }

    /** Notes in the register what is left of a tree: a stump of a broadleaf sprouts again, one of a conifer dies. */
    private static void after(ServerLevel level, BlockPos foot, TreeRecord tree) {
        BlockState at = level.getBlockState(foot);
        TreeForm form = TreeForm.get(tree.form);
        if (!TreeCells.isWood(at) || form == null) {
            LivingTrees.remove(level, foot, tree);
            return;
        }
        Long2ObjectLinkedOpenHashMap<BlockState> own = new Long2ObjectLinkedOpenHashMap<>(), up = new Long2ObjectLinkedOpenHashMap<>(),
                leaves = new Long2ObjectLinkedOpenHashMap<>();
        TreeCells.above(level, foot, at, own, up);
        List<Long> wood = new ArrayList<>(up.keySet());
        wood.addAll(own.keySet());
        wood.add(foot.asLong());
        TreeCells.leaves(level, wood, leaves);
        boolean crowns = false;
        for (BlockState s : up.values()) crowns |= s.getBlock() instanceof CrownBlock;
        if (leaves.isEmpty() && !crowns && (form.arch == TreeForm.Arch.LEADER || form.arch == TreeForm.Arch.PALM) && form.flag("sprouts") == 0) {
            LivingTrees.remove(level, foot, tree);
            return;
        }
        int top = 0;
        for (long k : wood) top = Math.max(top, BlockPos.getY(k) - foot.getY());
        tree.height = Math.min(tree.height, top + 1f);
        tree.years = Math.min(tree.years, TreeLife.yearsAt(form, tree.height, tree.full));
        tree.flags |= TreeRecord.PRUNED;
        tree.next = level.getGameTime() + 24000;
        level.getChunkAt(foot).markUnsaved();
    }

    /** A dead tree comes down at last: its stem turns over at the foot; nothing drops. */
    static void collapse(ServerLevel level, BlockPos foot) {
        BlockState was = level.getBlockState(foot);
        Long2ObjectLinkedOpenHashMap<BlockState> cut = new Long2ObjectLinkedOpenHashMap<>(), up = new Long2ObjectLinkedOpenHashMap<>();
        TreeCells.above(level, foot, was, cut, up);
        cut.putIfAbsent(foot.asLong(), was);
        Long2ObjectLinkedOpenHashMap<BlockState> roots = new Long2ObjectLinkedOpenHashMap<>();
        TreeCells.roots(foot, cut, up, roots);
        cut.putAll(roots);
        quietly(() -> {
            clear(level, cut);
            clear(level, up);
        });
        tidy(level, up, cut);
        if (!up.isEmpty()) FallingTree.start(level, foot, was, up, new Long2ObjectLinkedOpenHashMap<>(), new ArrayList<>(), null);
    }

    private static void clear(ServerLevel level, Long2ObjectLinkedOpenHashMap<BlockState> cells) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (var e : cells.long2ObjectEntrySet()) {
            p.set(e.getLongKey());
            if (level.getBlockState(p) != e.getValue()) continue;   // the cut cell itself has gone already
            level.setBlock(p, e.getValue().getFluidState().createLegacyBlock(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
        }
    }

    /** Vines, moss, pods and snow that hung on the tree or lay on it go with it. */
    static void tidy(ServerLevel level, Long2ObjectLinkedOpenHashMap<BlockState> up, Long2ObjectLinkedOpenHashMap<BlockState> leaves) {
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        for (var cells : List.of(up, leaves)) {
            for (long k : cells.keySet()) {
                BlockPos p = BlockPos.of(k);
                for (Direction d : Direction.values()) {
                    q.setWithOffset(p, d);
                    BlockState s = level.getBlockState(q);
                    if (s.isAir() || s.isSolid() && !s.is(Blocks.COCOA)) continue;
                    if (s.getBlock() instanceof VineBlock) {
                        BlockState n = Block.updateFromNeighbourShapes(s, level, q);
                        for (int i = 0; n.isAir() && i < 40; i++) {
                            level.setBlock(q, n, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                            q.move(Direction.DOWN);
                            s = level.getBlockState(q);
                            if (!(s.getBlock() instanceof VineBlock)) break;
                            n = Block.updateFromNeighbourShapes(s, level, q);
                        }
                        if (s.getBlock() instanceof VineBlock && !n.isAir() && n != s) level.setBlock(q, n, Block.UPDATE_CLIENTS);
                    } else if (!s.canSurvive(level, q) && !s.is(BlockTags.LEAVES)) {
                        level.destroyBlock(q, !s.is(Blocks.SNOW), null);
                        for (int i = 0; i < 40; i++) {
                            q.move(Direction.DOWN);
                            s = level.getBlockState(q);
                            if (s.isAir() || !s.is(Blocks.PALE_HANGING_MOSS) || s.canSurvive(level, q)) break;
                            level.setBlock(q, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                        }
                    }
                }
            }
        }
    }

    /** Ordinary logs for the volume of wood; what is left over as sticks. Charred wood gives charcoal. */
    static void logs(Map<LivingWood, Float> volume, RandomSource random, List<ItemStack> out) {
        float rest = 0;
        for (var e : volume.entrySet()) {
            LivingWood w = e.getKey();
            float v = e.getValue();
            boolean charcoal = w.log.isEmpty();
            int n = (int) v;
            rest += v - n;
            add(out, charcoal ? new ItemStack(Items.CHARCOAL) : new ItemStack(w.logBlock()), n);
        }
        // eight sticks to a log
        add(out, new ItemStack(Items.STICK), (int) Math.min(24, rest * 8 + random.nextFloat()));
    }

    private static void add(List<ItemStack> out, ItemStack one, int n) {
        while (n > 0) {
            int k = Math.min(n, one.getMaxStackSize());
            out.add(one.copyWithCount(k));
            n -= k;
        }
    }

    /** What the leaves give, as if a hundred of them at most decayed. */
    private static void foliage(ServerLevel level, Long2ObjectLinkedOpenHashMap<BlockState> leaves, Player player, List<ItemStack> out) {
        float share = Math.min(1f, 100f / Math.max(1, leaves.size()));
        Map<net.minecraft.world.item.Item, Integer> sum = new HashMap<>();
        for (var e : leaves.long2ObjectEntrySet()) {
            if (share < 1f && level.getRandom().nextFloat() >= share) continue;
            BlockPos p = BlockPos.of(e.getLongKey());
            for (ItemStack i : Block.getDrops(e.getValue(), level, p, null)) sum.merge(i.getItem(), i.getCount(), Integer::sum);
        }
        for (var e : sum.entrySet()) add(out, new ItemStack(e.getKey()), e.getValue());
    }
}
