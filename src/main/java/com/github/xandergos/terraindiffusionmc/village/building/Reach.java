package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where one gets to on foot in a drawing that is not in the world yet: up steps of one block, down drops of three, through
 * doors and gates, up and down ladders.
 */
final class Reach {
    interface Blocks3 {
        BlockState at(int x, int y, int z);
    }

    /** Facts of a block: height one stands at in 16ths, whether one can be in it, whether one can stand on it, whether one climbs it. */
    private record Fact(int top, boolean open, boolean stand, boolean ladder) {
    }

    private static final Map<BlockState, Fact> FACTS = new ConcurrentHashMap<>();
    private static final int NO = Integer.MIN_VALUE;

    private final Blocks3 blocks;
    private final int y0, w, h, d;
    private final BitSet seen;
    private int[] queue = new int[1024];
    private int end;

    /** The box from (0, y0, 0), {@code w} by {@code h} by {@code d} blocks. */
    Reach(Blocks3 blocks, int y0, int w, int h, int d) {
        this.blocks = blocks;
        this.y0 = y0;
        this.w = w;
        this.h = h;
        this.d = d;
        seen = new BitSet(w * h * d);
    }

    private static Fact fact(BlockState b) {
        return FACTS.computeIfAbsent(b, k -> {
            VoxelShape v = k.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            boolean ladder = k.is(Blocks.LADDER), fluid = !k.getFluidState().isEmpty();
            boolean open = v.isEmpty() || ladder || k.getBlock() instanceof DoorBlock || k.getBlock() instanceof FenceGateBlock || k.is(BlockTags.TRAPDOORS) && k.getValue(BlockStateProperties.OPEN);
            int top = v.isEmpty() ? 0 : (int) Math.round(16 * v.max(Direction.Axis.Y));
            return new Fact(top, open && !fluid, !open && !fluid && top <= 16, ladder);
        });
    }

    private Fact fact(int x, int y, int z) { return fact(blocks.at(x, y, z)); }

    /** Height of the feet of someone in a cell, in 16ths of a block; {@link #NO} where nobody can stand. */
    private int feet(int x, int y, int z) {
        if (x < 0 || z < 0 || x >= w || z >= d || y <= y0 || y >= y0 + h - 1) return NO;
        Fact f = fact(x, y, z);
        if (!f.open && !(f.top <= 8 && f.stand) || !fact(x, y + 1, z).open) return NO;
        if (!f.open) return 16 * y + f.top;
        if (f.ladder) return 16 * y;
        Fact u = fact(x, y - 1, z);
        return u.stand ? 16 * (y - 1) + u.top : u.ladder ? 16 * y : NO;
    }

    /** Whether one stands in a cell at its own level, or half a block above it. */
    boolean stands(int x, int y, int z) {
        int f = feet(x, y, z);
        return f != NO && f >= 16 * y && f <= 16 * y + 8;
    }

    private int index(int x, int y, int z) { return ((y - y0) * d + z) * w + x; }

    private void visit(int x, int y, int z) {
        int i = index(x, y, z);
        if (seen.get(i)) return;
        seen.set(i);
        if (end == queue.length) queue = Arrays.copyOf(queue, 2 * end);
        queue[end++] = i;
    }

    /** Goes everywhere from the nearest place to a cell where one can stand, at most three blocks off; false where there is none. */
    boolean from(int cx, int cy, int cz) {
        end = 0;
        for (int r = 0; r < 4 && end == 0; r++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) for (int dy = -2; dy <= 2; dy++)
            if (end == 0 && feet(cx + dx, cy + dy, cz + dz) != NO) visit(cx + dx, cy + dy, cz + dz);
        if (end == 0) return false;
        for (int head = 0; head < end; head++) {
            int i = queue[head], x = i % w, z = i / w % d, y = i / w / d + y0, f = feet(x, y, z);
            if (fact(x, y, z).ladder && feet(x, y + 1, z) != NO) visit(x, y + 1, z);
            if (fact(x, y - 1, z).ladder && feet(x, y - 1, z) != NO) visit(x, y - 1, z);
            for (Direction o : Direction.Plane.HORIZONTAL) for (int v = y - 3; v <= y + 1; v++) {
                int nx = x + o.getStepX(), nz = z + o.getStepZ(), g = feet(nx, v, nz);
                if (g == NO || g - f > 16 || v > y && !fact(x, y + 2, z).open) continue;
                boolean clear = true;
                for (int k = v + 2; k <= y + 1; k++) clear &= fact(nx, k, nz).open;
                if (clear) visit(nx, v, nz);
            }
        }
        return true;
    }

    /** Whether one gets to a cell, or into the half block below it. */
    boolean has(int x, int y, int z) {
        if (x < 0 || z < 0 || x >= w || z >= d || y <= y0 || y >= y0 + h) return false;
        return seen.get(index(x, y, z)) || seen.get(index(x, y - 1, z));
    }
}
