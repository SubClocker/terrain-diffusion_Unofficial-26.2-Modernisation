package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * Yards and gardens: walls with a coping, roofed gates, vine arbours, kitchen beds, woodpiles under a roof, washing lines,
 * hens in a run. Every piece stands on its own ground height, so gardens follow the slope.
 */
final class Yard {
    private final Kit k;
    private final Shell h;
    private final Frame f;
    private final Look l;

    Yard(Shell h) {
        this.h = h;
        this.k = h.k;
        this.f = h.f;
        this.l = h.l;
    }

    boolean in(int x, int z) { return x >= 0 && z >= 0 && x < k.w && z < k.d + k.garden; }

    /** Walking level at a cell: 0 on the levelled part, the natural ground in the garden. */
    int y(int x, int z) { return z < k.d ? 0 : k.ground(x, z); }

    /** Nothing stands on a cell yet. */
    boolean bare(int x, int z) {
        int y = y(x, z);
        return in(x, z) && k.free(x, y, z) && k.free(x, y + 1, z);
    }

    // ================================================================================================= walls and gates

    /** A rubble wall with tile or stone coping along a row of cells, following the ground. */
    void wall(int x0, int z0, int x1, int z1, int high) {
        int dx = Integer.signum(x1 - x0), dz = Integer.signum(z1 - z0), n = Math.max(Math.abs(x1 - x0), Math.abs(z1 - z0));
        Direction across = dx != 0 ? Direction.NORTH : Direction.EAST;
        for (int i = 0; i <= n; i++) {
            int x = x0 + dx * i, z = z0 + dz * i, y = y(x, z);
            if (!k.free(x, y, z)) continue;
            for (int j = -1; j < high; j++) k.set(x, y + j, z, j == 0 ? l.plinth.at(x, j, z) : l.stone.at(x, j, z));
            k.set(x, y + high, z, coping(across));
        }
    }

    private BlockState coping(Direction across) {
        boolean clay = !l.flat && l.t != Tradition.HIGHLAND && l.t != Tradition.BOREAL && l.t != Tradition.SAVANNA && l.t != Tradition.TROPICS;
        return bottom(clay ? B("brick_slab") : l.stoneSlab);
    }

    /** A roofed double gate in a wall along x at row z: pillars, plank doors, lintel, a little tiled saddle roof. */
    void gate(int x, int z) {
        for (int i : new int[]{x - 1, x + 2}) for (int y = -1; y < 3; y++) k.set(i, y, z, l.quoin.at(i, y, z));
        Frame.Face a = f.new Face(x, z, 2, Direction.NORTH);
        f.doubleDoor(a, 0, 0, l.door);
        for (int i = x - 1; i <= x + 2; i++) {
            k.set(i, 2, z, Frame.log(l.post, Direction.Axis.X));
            k.set(i, 3, z, l.board);
        }
        k.set(x - 1, 2, z, l.quoin.at(0, 0, 0));
        k.set(x + 2, 2, z, l.quoin.at(0, 0, 0));
        if (l.flat) {
            for (int i = x - 1; i <= x + 2; i++) k.set(i, 3, z, l.infill.at(i, 3, z));
            for (int i = x - 1; i <= x + 2; i++) k.set(i, 4, z, i == x - 1 || i == x + 2 ? l.infill.at(i, 4, z) : bottom(l.infillSlab));
        } else {
            f.roofs(l.tile, new Roof(x - 2, z - 1, x + 3, z + 1, 3, 2, 0, Direction.NORTH, Direction.SOUTH));
        }
        k.put(x - 1, 2, z + 1, facing(B("wall_torch"), Direction.SOUTH));
    }

    // ================================================================================================= pieces

    /** Paving of a yard: worn cobbles with some grass between them. */
    void paving(int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            double r = k.h(x, 11, z);
            BlockState s = l.t == Tradition.DESERT || l.t == Tradition.SAVANNA ? B(r < 0.7 ? "packed_mud" : r < 0.85 ? "coarse_dirt" : "smooth_sandstone")
                    : r < 0.42 ? l.p.rubble() : r < 0.62 ? B("gravel") : r < 0.78 ? B("andesite") : r < 0.9 ? B("coarse_dirt") : B("mossy_cobblestone");
            k.set(x, y(x, z) - 1, z, s);
        }
    }

    void grass(int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) k.set(x, y(x, z) - 1, z, B("grass_block"));
    }

    /** A vine arbour: posts, laths, leaves above; shade over a table or a bench. */
    void arbour(int x0, int z0, int x1, int z1) {
        int y = Math.max(Math.max(y(x0, z0), y(x1, z1)), Math.max(y(x0, z1), y(x1, z0)));
        for (int x : new int[]{x0, x1}) for (int z : new int[]{z0, z1}) {
            if (!bare(x, z)) return;
        }
        for (int x : new int[]{x0, x1}) for (int z : new int[]{z0, z1}) for (int j = y(x, z); j < y + 3; j++) k.set(x, j, z, l.fence);
        boolean dry = l.t == Tradition.DESERT || l.t == Tradition.SAVANNA;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            boolean edge = x == x0 || x == x1 || z == z0 || z == z1;
            if (edge) k.put(x, y + 3, z, l.fence);
            if (k.h(x, 3, z) < (dry ? 0.45 : 0.8)) k.put(x, edge ? y + 4 : y + 3, z, B(dry ? "oak_leaves" : k.h(x, 4, z) < 0.25 ? "flowering_azalea_leaves" : "oak_leaves"));
            else if (!edge) k.put(x, y + 3, z, l.fence);
        }
        int cx = (x0 + x1) / 2, cz = (z0 + z1) / 2;
        if (x1 - x0 >= 3 && bare(cx, cz) && bare(cx + 1, cz) && y(cx, cz) == y(cx + 1, cz)) {
            int yy = y(cx, cz);
            k.set(cx, yy, cz, l.fence);
            k.set(cx, yy + 1, cz, l.plate);
            k.set(cx + 1, yy, cz, stair(l.boardStair, Direction.EAST, false));
        }
        k.put(x0, y + 2, z0 + 1, Frame.AIR);
    }

    /** Vegetables in rows, edged with boards or stones; on flat enough ground. */
    void bed(int x0, int z0, int x1, int z1) {
        String[] crops = l.t == Tradition.TROPICS || l.t == Tradition.SAVANNA ? new String[]{"melon_stem", "wheat", "beetroots"} : new String[]{"carrots", "potatoes", "beetroots", "wheat", "cabbage"};
        boolean alongX = x1 - x0 >= z1 - z0;
        int off = k.r.nextInt(crops.length);
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            if (!bare(x, z)) continue;
            int y = y(x, z);
            String c = crops[(off + (alongX ? z - z0 : x - x0)) % crops.length];
            if (c.equals("cabbage")) { k.set(x, y - 1, z, B("grass_block")); k.set(x, y, z, B(k.h(x, 1, z) < 0.5 ? "cornflower" : "oxeye_daisy")); continue; }
            k.set(x, y - 1, z, B("farmland").trySetValue(BlockStateProperties.MOISTURE, 7));
            BlockState s = B(c);
            int g = (int) (k.h(x, 2, z) * 3);
            s = s.trySetValue(BlockStateProperties.AGE_7, 5 + g).trySetValue(BlockStateProperties.AGE_3, 1 + g);
            k.set(x, y, z, s);
        }
    }

    /** Split firewood stacked under a small lean-to against a wall, seen from {@code out}. */
    void woodpile(int x, int z, int n, Direction out) {
        Direction a = out.getClockWise();
        for (int i = 0; i < n; i++) {
            int xx = x + a.getStepX() * i, zz = z + a.getStepZ() * i;
            if (!bare(xx, zz) || !k.free(xx, y(xx, zz) + 2, zz)) continue;
            int y = y(xx, zz);
            BlockState w = Frame.log(B(l.p.wood().equals("bamboo") ? "oak_log" : l.p.wood() + "_log"), out.getAxis());
            k.set(xx, y, zz, w);
            if (i > 0 && i < n - 1 || n < 3) k.set(xx, y + 1, zz, w);
            else k.set(xx, y + 1, zz, l.fence);
            k.set(xx, y + 2, zz, bottom(l.boardSlab));
        }
    }

    /** A washing line between two posts, coloured cloth on it. */
    void line(int x0, int x1, int z) {
        int y = Math.max(y(x0, z), y(x1, z));
        if (!bare(x0, z) || !bare(x1, z) || Math.abs(y(x0, z) - y(x1, z)) > 1) return;
        for (int x : new int[]{x0, x1}) for (int j = y(x, z); j <= y + 1; j++) k.set(x, j, z, l.fence);
        for (int x = x0 + 1; x < x1; x++) {
            if (!k.free(x, y + 1, z) || y(x, z) > y) continue;
            k.set(x, y + 1, z, k.h(x, 1, z) < 0.6 ? facing(B(k.pick("white", "light_blue", "white", l.cloth, "yellow", "white") + "_wall_banner"), Direction.NORTH) : B("iron_chain").trySetValue(BlockStateProperties.AXIS, Direction.Axis.X));
        }
    }

    /** A small well: ring wall, water, bucket roof on posts. */
    void well(int x, int z) {
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
            boolean mid = i == 0 && j == 0;
            for (int y = -3; y < 0; y++) k.set(x + i, y, z + j, mid ? B("water") : l.plinth.at(x + i, y, z + j));
            if (!mid) k.set(x + i, 0, z + j, i != 0 && j != 0 ? l.quoin.at(x, 0, z) : l.stoneWall);
        }
        for (int s = -1; s <= 1; s += 2) { k.set(x + s, 0, z, l.quoin.at(x, 0, z)); k.set(x + s, 1, z, l.fence); k.set(x + s, 2, z, l.fence); }
        k.set(x, 2, z, Frame.log(l.post, Direction.Axis.X));
        k.set(x, 1, z, B("iron_chain"));
        for (int i = -1; i <= 1; i++) k.set(x + i, 3, z, bottom(l.tile.slab().at(x + i, 3, z)));
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j += 2) k.set(x + i, 2, z + j, Kit.top(l.tile.slab().at(x + i, 2, z + j)));
    }

    /** A young fruit tree. */
    void tree(int x, int z) {
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) if (!in(x + i, z + j) || !k.free(x + i, y(x, z) + 2, z + j) || !k.free(x + i, y(x, z) + 3, z + j)) return;
        if (!bare(x, z)) return;
        int y = y(x, z);
        boolean dry = l.t == Tradition.DESERT, cold = l.t == Tradition.BOREAL || l.t == Tradition.HIGHLAND;
        String leaf = l.t == Tradition.TROPICS ? "jungle_leaves" : l.t == Tradition.SAVANNA || dry ? "acacia_leaves" : cold ? "birch_leaves" : k.pick("oak_leaves", "cherry_leaves", "flowering_azalea_leaves", "oak_leaves");
        String trunk = leaf.startsWith("cherry") ? "cherry_log" : leaf.startsWith("birch") ? "birch_log" : leaf.startsWith("acacia") ? "acacia_log" : leaf.startsWith("jungle") ? "jungle_log" : "oak_log";
        k.set(x, y - 1, z, B("dirt"));
        for (int j = 0; j < 4; j++) k.set(x, y + j, z, B(trunk));
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) for (int q = 2; q <= 4; q++) {
            boolean corner = i != 0 && j != 0;
            if (q == 4 && corner || corner && k.h(x + i, q, z + j) < 0.35) continue;
            k.put(x + i, y + q, z + j, B(leaf));
        }
        k.put(x, y + 5, z, B(leaf));
    }

    /** Hens in a fenced run with a small house. */
    void hens(int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) if (!bare(x, z)) return;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            boolean edge = x == x0 || x == x1 || z == z0 || z == z1;
            int y = y(x, z);
            if (edge) {
                k.set(x, y, z, l.fence);
                for (Direction d : Frame.SIDES) {   // no gap where the ground steps
                    int xx = x + d.getStepX(), zz = z + d.getStepZ();
                    if (xx >= x0 && xx <= x1 && zz >= z0 && zz <= z1 && y(xx, zz) > y) k.set(x, y + 1, z, l.fence);
                }
            } else k.set(x, y - 1, z, B(k.h(x, 1, z) < 0.5 ? "coarse_dirt" : "grass_block"));
        }
        int cx = x1 - 1, cz = z1 - 1, y = y(cx, cz);
        k.set(cx, y, cz, B("hay_block"));
        k.set(cx, y + 1, cz, bottom(l.boardSlab));
        for (int i = 0; i < 2; i++) k.animal(x0 + 1, y(x0 + 1, z0 + 1), z0 + 1 + (i * (z1 - z0 > 3 ? 1 : 0)), "chicken");
    }

    // ================================================================================================= the garden behind a house

    /** Fills the garden rows behind the building: enclosure, beds, a tree, washing, a woodpile; by size and habit. */
    void garden() {
        int g = k.garden, w = k.w, z0 = k.d, z1 = k.d + g - 1;
        if (g < 3) return;
        boolean stone = l.t == Tradition.COAST || l.t == Tradition.HIGHLAND || l.t == Tradition.DESERT || l.t == Tradition.SAVANNA || l.t == Tradition.INLAND && l.wealth == 2;
        // enclosure on the two sides and the back
        for (int z = z0; z <= z1; z++) for (int x : new int[]{0, w - 1}) edge(x, z, stone, x, z - 1, x, z + 1);
        for (int x = 1; x < w - 1; x++) edge(x, z1, stone, x - 1, z1, x + 1, z1);
        List<Runnable> parts = new ArrayList<>();
        int mid = w / 2, a = 2, b = mid - 1, c = mid + 1, e = w - 3;
        boolean flip = k.chance(0.5);
        int bx0 = flip ? c : a, bx1 = flip ? e : b, ox0 = flip ? a : c, ox1 = flip ? b : e;
        // one half beds, the other tree, washing and hens
        if (bx1 - bx0 >= 1) {
            if (g >= 8) { bed(bx0, z0 + 1, bx1, z0 + g / 2 - 1); bed(bx0, z0 + g / 2 + 1, bx1, z1 - 2); }
            else bed(bx0, z0 + 1, bx1, z1 - 2);
        }
        if (g >= 7 && ox1 - ox0 >= 3 && k.chance(0.45)) hens(ox0, z1 - 4, Math.min(ox1, ox0 + 4), z1 - 1);
        if (g >= 5 && ox1 - ox0 >= 2) tree((ox0 + ox1) / 2, z1 - 2);
        if (ox1 - ox0 >= 3 && k.chance(0.7)) line(ox0, Math.min(ox1, ox0 + 4), z0 + 1);
        for (int x = 1; x < w - 1; x++) for (int z = z0; z < z1; z++) {   // some meadow in the grass
            if (k.h(x, 9, z) > 0.1 || !bare(x, z) || k.drawn(x, y(x, z), z)) continue;
            if (l.t == Tradition.DESERT) continue;
            k.set(x, y(x, z), z, B(k.h(x, 8, z) < 0.6 ? "short_grass" : k.h(x, 7, z) < 0.5 ? "dandelion" : "poppy"));
        }
    }

    private void edge(int x, int z, boolean stone, int ax, int az, int bx, int bz) {
        int y = y(x, z), t = y;
        if (!k.free(x, y, z)) return;
        if (in(ax, az)) t = Math.max(t, y(ax, az));
        if (in(bx, bz)) t = Math.max(t, y(bx, bz));
        for (int j = y; j <= Math.min(t, y + 3); j++) k.set(x, j, z, stone ? l.stoneWall : l.fence);
    }
}
