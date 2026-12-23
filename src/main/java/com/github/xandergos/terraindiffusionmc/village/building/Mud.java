package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;

/**
 * What people add to houses of clay and sandstone: limewash round door and windows, a painted foot, bands of pattern under the
 * parapet; and on some flat roofs a wind tower, a small dome over the hall, a sunshade or a bin for the grain. One habit for the
 * whole house, the same at every rank. The kinds and their shares are a choice of the mod.
 */
final class Mud {
    private enum Habit { PLAIN, SURROUND, FOOT, BAND, DOORWAY, CORNERS, PATTERN }

    private final Shell sh;
    private final Kit k;
    private final Frame f;
    private final Look l;
    private final boolean desert;
    private final Habit habit;
    /** The two colours of the paint. */
    private final BlockState one, two;

    Mud(Shell sh) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
        this.desert = l.t == Tradition.DESERT;
        double q = k.roll(505);
        habit = desert ? q < 0.24 ? Habit.PLAIN : q < 0.42 ? Habit.SURROUND : q < 0.56 ? Habit.FOOT : q < 0.74 ? Habit.BAND : q < 0.88 ? Habit.DOORWAY : Habit.CORNERS
                : q < 0.3 ? Habit.PLAIN : q < 0.42 ? Habit.SURROUND : q < 0.52 ? Habit.FOOT : q < 0.62 ? Habit.BAND : q < 0.7 ? Habit.DOORWAY : Habit.PATTERN;
        String wall = Look.name(l.infill.at(0, 0, 0)), pale = wall.equals("calcite") || wall.equals("smooth_quartz") ? "smooth_sandstone" : "calcite";
        String[] tints = habit == Habit.SURROUND || habit == Habit.CORNERS ? new String[]{pale, pale, "white_terracotta"}
                : new String[]{pale, pale, pale, "orange_terracotta", "yellow_terracotta", "white_terracotta", "light_blue_terracotta"};   // strong colours only at the door and the foot
        one = B(habit == Habit.BAND && desert ? wall.contains("mud") ? "mud_bricks" : "chiseled_sandstone" : habit == Habit.PATTERN ? "white_terracotta" : tints[(int) (tints.length * k.roll(509))]);
        two = B(k.roll(509) * 13 % 1 < 0.6 ? "black_terracotta" : "red_terracotta");
    }

    static boolean built(Look l) { return l.single == Look.Wall.MUD && (l.t == Tradition.DESERT || l.t == Tradition.SAVANNA); }

    /** The wall of a round hut with its painted band. */
    Frame.Paint round(Frame.Paint wall) {
        if (habit == Habit.PLAIN || habit == Habit.SURROUND || habit == Habit.CORNERS) return wall;
        return (x, y, z) -> y == 1 && (habit != Habit.PATTERN && habit != Habit.BAND || (x + z & 1) == 0) || y == 2 && habit == Habit.PATTERN && (x + z & 1) != 0 ? y == 2 ? two : one : wall.at(x, y, z);
    }

    /** Paints the walls of these boxes and of all parts under flat roofs. */
    void paint(Box... walls) {
        Set<Box> all = new LinkedHashSet<>(List.of(walls));
        for (Shell.Flat q : sh.flats) all.add(q.b());
        if (habit != Habit.PLAIN) {
            Set<Block> own = new HashSet<>();
            for (int i = 0; i < 24; i++) own.add(l.infill.at(5 * i, i % 5, 3 * i).getBlock());
            for (Box b : all) for (Direction q : Frame.SIDES) if (!sh.party(q, b)) side(f.face(b, q), own);
        }
        for (Shell.Flat q : sh.flats) if (crown(q.b(), q.y())) break;
    }

    private boolean opening(Face a, int i, int y, int hi) {
        if (i < 1 || i > a.n - 2 || y < 0 || y >= hi) return false;
        BlockState s = a.at(i, y, 0);
        return !Kit.full(s) || s.getBlock() instanceof RotatedPillarBlock;
    }

    private void side(Face a, Set<Block> own) {
        int[] hi = new int[a.n];
        int top = 0, h = 0;
        for (int i = 0; i < a.n; i++) {
            hi[i] = -1;
            for (int y = 0; y < 22; y++) if (own.contains(a.at(i, y, 0).getBlock())) hi[i] = y;
            top = Math.max(top, hi[i]);
        }
        for (Shell.Flat q : sh.flats) if (q.b().in(a.px(1, 0), a.pz(1, 0))) h = Math.max(h, q.y());
        int band = h > 0 ? h - 1 : top - 1;   // the row under the beam ends, or under the eaves
        for (int i = 0; i < a.n; i++) for (int y = 0; y <= hi[i]; y++) {
            BlockState s = a.at(i, y, 0);
            if (!own.contains(s.getBlock()) && !(y == 0 && Kit.full(s) && !(s.getBlock() instanceof RotatedPillarBlock))) continue;
            boolean end = i == 0 || i == a.n - 1, near = false, door = false;
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) if (opening(a, i + dx, y + dy, hi[Math.clamp(i + dx, 0, a.n - 1)])) {
                near = true;
                door |= y + dy < 3 && a.at(i + dx, 0, 0).getBlock() instanceof net.minecraft.world.level.block.DoorBlock;
            }
            BlockState p = switch (habit) {
                case SURROUND -> near && y > 0 ? one : null;
                case FOOT -> y < 2 || y > band + 1 ? one : null;
                case BAND -> y == band && (i & 1) == 0 || y == band + 2 && h > 0 && (i & 1) == 1 ? one : null;
                case DOORWAY -> door || h > 0 && y > h + 1 ? one : null;
                case CORNERS -> end || y == band + 1 ? one : null;
                case PATTERN -> y == 1 ? (i & 1) == 0 ? one : two : y == 2 && (i & 3) == 0 ? one : y == band && band > 2 && (i & 1) == 1 ? two : null;
                default -> null;
            };
            if (p != null) a.set(i, y, 0, p);
        }
    }

    // ================================================================================================= on the roof

    /** One thing on a flat roof of some size, where nothing stands yet. */
    private boolean crown(Box b, int y) {
        double q = k.roll(507);
        if (b.w() < 7 || b.d() < 7 || q > (desert ? 0.62 : 0.4)) return false;
        int cz = b.z1() - 2 - (k.roll(508) < 0.5 && b.d() > 8 ? 2 : 0);
        for (int cx : k.roll(508) * 7 % 1 < 0.5 ? new int[]{b.x0() + 2, b.x1() - 2, (b.x0() + b.x1()) / 2} : new int[]{b.x1() - 2, b.x0() + 2, (b.x0() + b.x1()) / 2}) {
            boolean free = true;
            for (int x = cx - 1; x <= cx + 1; x++) for (int z = cz - 1; z <= cz + 1; z++) {
                free &= Kit.full(k.at(x, y, z));
                for (int u = y + 1; u < y + 7; u++) free &= k.free(x, u, z);
            }
            for (int[] o : k.doors) free &= o[1] <= y || Math.abs(o[0] - cx) > 2 || Math.abs(o[2] - cz) > 2;
            if (!free) continue;
            if (!desert) { if (q < 0.2) bin(cx, y + 1, cz); else shade(cx, y + 1, cz); }
            else if (q < 0.2) windTower(cx, y + 1, cz);
            else if (q < 0.4) f.dome(cx, cz, 1.9, y + 1, 0.95, l.tile);
            else shade(cx, y + 1, cz);
            return true;
        }
        return false;
    }

    /** A shaft that catches the wind for the room below: closed at the foot, slots on all sides at the head. */
    private void windTower(int cx, int y, int cz) {
        int h = k.roll(508) * 11 % 1 < 0.5 ? 4 : 5;
        for (int x = cx - 1; x <= cx + 1; x++) for (int z = cz - 1; z <= cz + 1; z++) {
            boolean corner = x != cx && z != cz;
            if (x != cx || z != cz) for (int u = 0; u < h; u++) k.set(x, y + u, z, corner || u < h - 2 ? (u == h - 3 && habit != Habit.PLAIN ? one : l.infill.at(x, y + u, z)) : l.bars);
            k.set(x, y + h, z, bottom(l.infillSlab));
        }
    }

    /** Four poles with mats: people sleep here in the hot months. */
    private void shade(int cx, int y, int cz) {
        for (int x = cx - 1; x <= cx + 1; x++) for (int z = cz - 1; z <= cz + 1; z++) {
            if (x != cx && z != cz) for (int u = 0; u < 2; u++) k.set(x, y + u, z, l.fence);
            k.set(x, y + 2, z, bottom(B(desert ? "birch_slab" : "bamboo_mosaic_slab")));
        }
        k.set(cx, y, cz, B(l.cloth + "_carpet"));
    }

    /** A clay bin for grain under a straw hat. */
    private void bin(int cx, int y, int cz) {
        for (Direction q : Frame.SIDES) for (int u = 0; u < 2; u++) k.set(cx + q.getStepX(), y + u, cz + q.getStepZ(), u == 1 && habit != Habit.PLAIN ? one : l.infill.at(cx, y + u, cz));
        for (int u = 0; u < 2; u++) k.set(cx, y + u, cz, l.infill.at(cx, y + u, cz));
        for (int x = cx - 1; x <= cx + 1; x++) for (int z = cz - 1; z <= cz + 1; z++) k.set(x, y + 2, z, x == cx && z == cz ? B("hay_block") : bottom(B("oak_slab")));
        k.set(cx, y + 3, cz, bottom(B("oak_slab")));
    }
}
