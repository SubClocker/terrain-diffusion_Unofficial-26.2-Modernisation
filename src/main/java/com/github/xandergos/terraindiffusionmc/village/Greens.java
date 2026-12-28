package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import net.minecraft.core.BlockPos;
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
 * a hole in the paving along a wall, a tree in the paving stands in a pit of soil one can see from afar. Bushes and trees follow the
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

    /** A bush one block high, whatever the place grows. */
    static void low(Layout l, int x, int z, int y, Palette p, float mean, long h) {
        Bush k = pick(p, mean, h);
        bush(l, x, z, y, switch (k) {
            case BOX_TALL, ROSE, LILAC, PEONY -> mean < 4 ? Bush.FIR : p.tradition() == Tradition.STEPPE ? Bush.SCRUB : Bush.BOX;
            case OLEANDER -> Bush.AZALEA_FLOWER;
            case FIR_TALL, FERN -> mean < 4 ? Bush.FIR : Bush.SCRUB;
            default -> k;
        }, p);
    }

    /** One block of soil at the foot of a wall with grass on it, or a flower. People walk over it. */
    static void tuft(Layout l, int x, int z, int y, Palette p, float mean, long h, boolean flower) {
        double u = SettlementIndex.unit(h);
        Tradition tr = p.tradition();
        boolean cold = mean < 4 || tr == Tradition.BOREAL || tr == Tradition.HIGHLAND, wet = tr == Tradition.WET_HILLS || tr == Tradition.TROPICS;
        l.o.set(x, y - 1, z, soil(p, mean, 0.12 + 0.88 * u));
        if (p.arid()) l.o.set(x, y, z, u < 0.5 ? s(Blocks.DEAD_BUSH) : b("short_dry_grass"));
        else if (flower) {
            String[] all = cold ? new String[]{"dandelion", "azure_bluet", "cornflower"} : wet ? new String[]{"oxeye_daisy", "allium", "azure_bluet"} : tr == Tradition.COAST ? new String[]{"poppy", "oxeye_daisy", "allium"} : new String[]{"cornflower", "poppy", "dandelion", "oxeye_daisy"};
            l.o.set(x, y, z, b(all[(int) Math.floorMod(h >>> 13, (long) all.length)]));
        } else if (u < 0.8) l.o.set(x, y, z, s(cold && u < 0.4 || wet && u < 0.3 ? Blocks.FERN : Blocks.SHORT_GRASS));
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

    /** How the paving ends round the trunk of a tree: trodden soil, turf with stones across the corners, turf in a kerb, a grate over the roots. */
    enum Pit { BARE, TURF, KERB, GRATE }

    /** One look for all trees of a street or a square. */
    static Pit pit(int stage, long h) {
        double u = SettlementIndex.unit(SettlementIndex.mix(h, 0x71, 5));
        return stage < 2 || stage == 2 && u < 0.5 ? Pit.BARE : stage < 4 || stage == 4 && u < 0.4 ? Pit.TURF : stage == 4 || u < 0.55 ? Pit.KERB : Pit.GRATE;
    }

    /** Whether a column is paving at one height, which can be cut out for a bed. The coping of a quay stays whole. */
    private static boolean cut(Layout l, int x, int z, int y) {
        if (!l.t.in(x, z) || !l.walkable(x, z) || l.at(x, z) == Layout.QUAY_EDGE || l.y(x, z) != y) return false;
        int i = l.t.i(x, z);
        return (l.lv[i] & 1) == 0 && l.stair[i] == 0;
    }

    /** Whether the green edge of a way lies in a column, about level with it. */
    private static boolean green(Layout l, int x, int z, int y) {
        if (!l.t.in(x, z)) return false;
        byte k = l.at(x, z);
        return (k == Layout.NONE || k == Layout.VERGE || k == Layout.YARD || k == Layout.GARDEN) && Math.abs(l.t.ground(x, z) - y) <= 1;
    }

    /**
     * Whether the bed of a tree finds room round a column: paving at its height, the green edge or the coping of a quay on all
     * four sides, no step; and open earth beside the trunk on three of them, so that it never looks stuck into the stones.
     */
    static boolean sits(Layout l, int x, int z, int y) {
        int bad = 0, earth = 0;
        for (int k = 0; k < 4; k++) {
            int cx = x + (k == 0 ? 1 : k == 1 ? -1 : 0), cz = z + (k == 2 ? 1 : k == 3 ? -1 : 0);
            if (cut(l, cx, cz, y) || (l.at(cx, cz) == Layout.NONE || l.at(cx, cz) == Layout.VERGE) && l.t.in(cx, cz) && l.t.ground(cx, cz) == y) earth++;
        }
        if (earth < 3) return false;
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++) {
                if (cut(l, x + dx, z + dz, y) || green(l, x + dx, z + dz, y) || l.at(x + dx, z + dz) == Layout.QUAY_EDGE) continue;
                if (dx == 0 || dz == 0 || ++bad > 1) return false;
            }
        return true;
    }

    /**
     * A tree in its bed, three blocks square and one more round a trunk that is two thick: the paving is cut out for it, level
     * with what lies round it, so that nobody stumbles. Towards the paving a kerb or stones across its corners close it; at the
     * green edge of a way the grass runs in round the trunk. A grate lies only where there is paving on all sides.
     */
    static void pit(Layout l, int x, int z, int y, Pit k, boolean thick, Palette p, Paving.Stones st, float mean) {
        BlockState[] was = ground(l, x, z, y);
        dig(l, x, z, y, k, thick, p, st, mean);
        l.beds.put(BlockPos.asLong(x, y, z), new BlockState[][]{was, ground(l, x, z, y)});
    }

    /** Fills the bed of a tree in again: the paving is as if it had never been. What has been laid there since stays. */
    static void fill(Layout l, int x, int z, int y) {
        BlockState[][] bed = l.beds.remove(BlockPos.asLong(x, y, z));
        if (bed == null) return;
        BlockState[] now = ground(l, x, z, y);
        for (int i = 0; i < now.length; i++) {
            if (bed[1][i] == bed[0][i] || now[i] != bed[1][i]) continue;
            int cx = x - 2 + i % 6, cz = z - 2 + i / 6 % 6, cy = y - 2 + i / 36;
            if (bed[0][i] == null) l.o.remove(cx, cy, cz);
            else l.o.set(cx, cy, cz, bed[0][i]);
        }
    }

    /** All that a bed can change: two blocks round a trunk that may be two wide, from two below its foot up to it. */
    private static BlockState[] ground(Layout l, int x, int z, int y) {
        BlockState[] b = new BlockState[108];
        for (int i = 0; i < b.length; i++) b[i] = l.o.get(x - 2 + i % 6, y - 2 + i / 36, z - 2 + i / 6 % 6);
        return b;
    }

    private static void dig(Layout l, int x, int z, int y, Pit k, boolean thick, Palette p, Paving.Stones st, float mean) {
        int in = thick ? 1 : 0;
        boolean open = false, whole = true;
        for (int dz = -1; dz <= in + 1; dz++)
            for (int dx = -1; dx <= in + 1; dx++) {
                if (cut(l, x + dx, z + dz, y)) continue;
                whole = false;
                open |= green(l, x + dx, z + dz, y);
            }
        if (k == Pit.GRATE && !whole) k = open ? Pit.TURF : Pit.KERB;
        int wide = k == Pit.KERB ? 2 : 1;
        // of a darker or redder stone than the paving, or of old mossy ones where moss grows
        BlockState kerb = k == Pit.KERB ? st.accent(p, 0.4).flag() : st.mossy() == st.sett() ? st.drain() : st.mossy();
        for (int dz = -wide; dz <= in + wide; dz++)
            for (int dx = -wide; dx <= in + wide; dx++) {
                int cx = x + dx, cz = z + dz;
                if (dx >= 0 && dx <= in && dz >= 0 && dz <= in) {
                    l.o.set(cx, y - 1, cz, s(Blocks.ROOTED_DIRT));
                    continue;
                }
                if (!cut(l, cx, cz, y)) continue;
                long h = SettlementIndex.mix(l.t.i(cx, cz), x, z);
                boolean ex = dx < -1 || dx > in + 1, ez = dz < -1 || dz > in + 1, corner = (dx == -1 || dx == in + 1) && (dz == -1 || dz == in + 1);
                if (ex || ez) {
                    if (!(ex && ez)) l.o.set(cx, y - 1, cz, kerb);
                } else if (k == Pit.GRATE) {
                    l.o.set(cx, y - 2, cz, s(Blocks.ROOTED_DIRT));
                    l.o.set(cx, y - 1, cz, b("waxed_weathered_copper_grate"));
                } else if (k == Pit.BARE) {
                    if (!corner) l.o.set(cx, y - 1, cz, s((h >>> 4 & 3) == 0 ? Blocks.ROOTED_DIRT : Blocks.COARSE_DIRT));
                } else if (k == Pit.TURF && corner && !green(l, cx + Integer.signum(dx), cz, y) && !green(l, cx, cz + Integer.signum(dz), y)) l.o.set(cx, y - 1, cz, kerb);   // the bed ends round
                else {
                    BlockState soil = soil(p, mean, SettlementIndex.unit(h));
                    l.o.set(cx, y - 1, cz, soil);
                    if (!soil.is(Blocks.COARSE_DIRT) && (h >>> 9 & 3) == 0) l.o.set(cx, y, cz, s(mean < 4 || p.tradition() == Tradition.WET_HILLS ? Blocks.FERN : Blocks.SHORT_GRASS));
                }
            }
    }

    /** What covers the earth of a pit: grass, needles in the cold, moss in the wet, bare soil where it is dry. */
    private static BlockState soil(Palette p, float mean, double u) {
        if (p.arid()) return s(Blocks.COARSE_DIRT);
        if (u < 0.12) return s(Blocks.COARSE_DIRT);
        Tradition tr = p.tradition();
        if (mean < 4 || tr == Tradition.BOREAL || tr == Tradition.HIGHLAND) return s(u < 0.55 ? Blocks.PODZOL : Blocks.GRASS_BLOCK);
        if (tr == Tradition.WET_HILLS || tr == Tradition.TROPICS) return s(u < 0.6 ? Blocks.MOSS_BLOCK : Blocks.GRASS_BLOCK);
        return s(Blocks.GRASS_BLOCK);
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
