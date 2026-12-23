package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import static com.github.xandergos.terraindiffusionmc.village.Things.b;
import static com.github.xandergos.terraindiffusionmc.village.Things.s;

/**
 * What grows in streets and on squares. Everything but the pairs of trees before great doors is rooted in the ground: a bed is
 * a hole in the paving along a wall, a street tree stands in a pit with a rim of flat stones. Bushes and trees follow the
 * tradition and the warmth of the place.
 */
final class Greens {
    private Greens() {
    }

    enum Bush { BOX, BOX_TALL, AZALEA, AZALEA_FLOWER, OLEANDER, ROSE, LILAC, PEONY, FIR, FIR_TALL, FERN, SCRUB }

    /** The bushes a place grows, the commoner ones named more than once. */
    private static Bush[] of(Tradition tr, float mean) {
        return switch (tr) {
            case COAST -> new Bush[]{Bush.OLEANDER, Bush.BOX, Bush.ROSE, Bush.AZALEA_FLOWER, Bush.BOX_TALL, Bush.AZALEA};
            case INLAND -> new Bush[]{Bush.BOX, Bush.ROSE, Bush.LILAC, Bush.PEONY, Bush.BOX_TALL, Bush.AZALEA};
            case WET_HILLS -> new Bush[]{Bush.AZALEA_FLOWER, Bush.AZALEA, Bush.PEONY, Bush.BOX, Bush.FERN, Bush.ROSE};
            case STEPPE -> new Bush[]{Bush.LILAC, Bush.ROSE, Bush.PEONY, Bush.LILAC, Bush.SCRUB};
            case HIGHLAND, BOREAL -> new Bush[]{Bush.FIR, Bush.FIR_TALL, Bush.ROSE, Bush.FERN, Bush.LILAC};
            case NORTH_COAST -> new Bush[]{Bush.SCRUB, Bush.FERN, Bush.ROSE};
            case DESERT, SAVANNA -> new Bush[]{Bush.OLEANDER, Bush.AZALEA, Bush.SCRUB, Bush.BOX};
            case TROPICS -> new Bush[]{Bush.AZALEA_FLOWER, Bush.OLEANDER, Bush.FERN, Bush.AZALEA, Bush.BOX_TALL};
        };
    }

    static Bush pick(Palette p, float mean, long h) {
        Bush[] all = of(p.tradition(), mean);
        Bush one = all[(int) Math.floorMod(h >>> 5, (long) all.length)];
        // where the winters are long nothing stays green but firs
        if (mean < 4) return switch (one) {
            case BOX, AZALEA, AZALEA_FLOWER, OLEANDER -> Bush.FIR;
            case BOX_TALL -> Bush.FIR_TALL;
            default -> one;
        };
        return one;
    }

    /** One bush on its own block of soil; the paving stays round it. */
    static void bush(Layout l, int x, int z, int y, Bush k, Palette p) {
        boolean acid = k == Bush.FIR || k == Bush.FIR_TALL || k == Bush.FERN;
        l.o.set(x, y - 1, z, s(p.arid() ? Blocks.COARSE_DIRT : acid ? Blocks.PODZOL : Blocks.GRASS_BLOCK));
        switch (k) {
            case BOX -> l.o.set(x, y, z, Things.leaves("azalea_leaves"));
            case BOX_TALL -> tall(l, x, y, z, Things.leaves("azalea_leaves"));
            case OLEANDER -> tall(l, x, y, z, Things.leaves("flowering_azalea_leaves"));
            case FIR -> l.o.set(x, y, z, Things.leaves("spruce_leaves"));
            case FIR_TALL -> tall(l, x, y, z, Things.leaves("spruce_leaves"));
            case AZALEA -> l.o.set(x, y, z, s(Blocks.AZALEA));
            case AZALEA_FLOWER -> l.o.set(x, y, z, s(Blocks.FLOWERING_AZALEA));
            case ROSE -> two(l, x, y, z, Blocks.ROSE_BUSH);
            case LILAC -> two(l, x, y, z, Blocks.LILAC);
            case PEONY -> two(l, x, y, z, Blocks.PEONY);
            case FERN -> two(l, x, y, z, Blocks.LARGE_FERN);
            case SCRUB -> l.o.set(x, y, z, b("bush"));
        }
        Things.mark(l, x, z);
    }

    private static void tall(Layout l, int x, int y, int z, BlockState leaf) {
        l.o.set(x, y, z, leaf);
        l.o.set(x, y + 1, z, leaf);
    }

    private static void two(Layout l, int x, int y, int z, Block plant) {
        l.o.set(x, y, z, s(plant).setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER));
        l.o.set(x, y + 1, z, s(plant).setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER));
    }

    /** A bed in the ground, {@code len} blocks along {@code al}: one kind of bush, or a tall one between two low ones. */
    static void bed(Layout l, int x, int z, int y, Direction al, int len, Palette p, float mean, long h) {
        Bush one = pick(p, mean, h), two = pick(p, mean, h >>> 9);
        boolean mixed = len > 2 && (h & 3) != 0;
        for (int k = 0; k < len; k++) bush(l, x + al.getStepX() * k, z + al.getStepZ() * k, y, mixed && k % 2 == 1 ? two : one, p);
    }

    /**
     * A street tree in its pit: soil under the trunk, a rim of flat stones round it from stage 3 on, turf where a place is plain.
     * {@code same} tells which columns belong to the paving round it.
     */
    static void pit(Layout l, int x, int z, int y, int stage, Palette p) {
        l.o.set(x, y - 1, z, s(Blocks.ROOTED_DIRT));
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++) {
                int cx = x + dx, cz = z + dz;
                if (dx == 0 && dz == 0 || !l.t.in(cx, cz) || !l.walkable(cx, cz) || l.y(cx, cz) != y || (l.lv[l.t.i(cx, cz)] & 1) != 0 || l.stair[l.t.i(cx, cz)] != 0) continue;
                if (stage >= 3) l.o.set(cx, y - 1, cz, p.dressed());
                else if (dx == 0 || dz == 0) l.o.set(cx, y - 1, cz, s(p.arid() ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK));
            }
    }

    // ============================================================================================ trees before great doors

    /** Whether trees can stand in tubs all the year: not where the soil in them would freeze through for months. */
    static boolean tubs(Palette p, float mean) {
        return mean > 4 && p.tradition() != Tradition.STEPPE;
    }

    /** A small clipped tree in a tub; {@code h} picks one, the same for both of a pair. They stand beside great doors only. */
    static void tub(Layout l, int x, int z, int y, Palette p, float mean, long h) {
        boolean warm = p.tradition() == Tradition.COAST || p.arid() || p.tradition() == Tradition.TROPICS;
        l.o.set(x, y, z, warm && (h & 16) == 0 ? s(Blocks.TERRACOTTA) : (h & 32) == 0 ? p.dressed() : b("dark_oak_planks"));
        int k = (int) Math.floorMod(h >>> 7, 4L);
        if (mean > 11 && k == 0) for (int q = 1; q < 5; q++) l.o.set(x, y + q, z, Things.leaves("spruce_leaves"));   // cypress
        else if (mean > 11) {   // bay, olive, orange
            l.o.set(x, y + 1, z, b("oak_fence"));
            for (int q = 2; q < 4; q++) l.o.set(x, y + q, z, Things.leaves(k == 1 ? "azalea_leaves" : k == 2 ? "oak_leaves" : "flowering_azalea_leaves"));
        } else for (int q = 1; q < 4 - (k & 1); q++) l.o.set(x, y + q, z, Things.leaves(k < 2 ? "azalea_leaves" : "spruce_leaves"));   // box, fir
        Things.mark(l, x, z);
    }
}
