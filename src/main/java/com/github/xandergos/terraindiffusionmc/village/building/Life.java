package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * What tells that a house is lived in, and by whom: goods of the household's trade by the wall, firewood stacked under the
 * eaves, flowers on the sills, a rug aired from a window, herbs hung up to dry, a vine over the bench. Each house has a few of
 * these, chosen once; it stands on the plot's own ground beside the wall and never before a door.
 */
final class Life {
    /** What the household makes or keeps beside its fields; most have none. */
    private enum Trade { NONE, COOPER, BENCH, WEAVER, CARPENTER, CARTER, HERBS, BEES }

    private final Shell sh;
    private final Kit k;
    private final Frame f;
    private final Look l;

    Life(Shell sh) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
    }

    /**
     * @param low   the walls at the ground, {@code door} the column of the front door on them (outside the box: no front door)
     * @param up    the walls whose windows look to the street, their windows' lowest row
     * @param stack firewood is still to be stacked (no shed for it)
     */
    void dress(Box low, int door, Box up, int row, boolean stack) {
        if (Mud.built(l)) new Mud(sh).paint(low, up);
        walledUp(up, row);
        if (door >= low.x0()) dateStone(f.face(low, Direction.NORTH), door - low.x0());
        k.apart(40, () -> {
            if (l.repair == 0) return;
            Face front = f.face(low, Direction.NORTH), high = f.face(up, Direction.NORTH);
            int di = door - low.x0();
            if (k.roll(63) < 0.22 && (l.t == Tradition.COAST || l.t == Tradition.INLAND || l.t == Tradition.WET_HILLS || l.t == Tradition.STEPPE)) pergola(front, di);
            trade(front, low, di);
            if (l.wealth > 0 && l.repair > 1 && k.roll(64) < (l.flat ? 0.12 : l.wealth == 2 ? 0.75 : 0.42)) sills(high, row);
            else if (k.roll(64) > 0.86) airing(high, row);
            if (l.wealth > 0) lamp(front, di);
            if (k.s.type() == BuildingType.SHOP_HOUSE) awning(front, di);
            if (l.repair == 3 && k.roll(69) < 0.3) scaffold(low);
            if (stack && l.smoke) firewood(low);
            if (herbs >= 0 && walk(front, herbs, di)) front.set(herbs, 0, 1, B("composter"));
            if (k.roll(65) < 0.07) for (int i = 1; i < front.n - 1; i++) if (front.at(i, 0, 1).getBlock() instanceof net.minecraft.world.level.block.StairBlock) { k.animal(front.px(i, 1), 1, front.pz(i, 1), "cat"); break; }
        });
    }

    /** A window on a side or at the back that was walled up long ago, in some houses; at every rank the same one. */
    private void walledUp(Box b, int row) {
        if (k.roll(61) > 0.17 || k.s.side() != 0) return;   // at a corner the sides are fronts too
        for (Direction q : k.roll(66) < 0.5 ? new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH} : new Direction[]{Direction.WEST, Direction.SOUTH, Direction.EAST}) {
            Face a = f.face(b, q);
            List<Integer> at = new ArrayList<>();
            for (int i = 1; i < a.n - 1; i++) if (pane(a, i, row)) at.add(i);
            if (at.size() < 2) continue;
            int i = at.get((int) (k.roll(67) * at.size()));
            String s = switch (l.t) { case COAST, INLAND, WET_HILLS -> "bricks"; case STEPPE, SAVANNA -> "packed_mud"; case DESERT -> "cut_sandstone"; default -> Look.name(l.p.rubble()); };
            for (int y = row; y < row + 2 && pane(a, i, y); y++) {
                a.set(i, y, 0, B(s));
                for (int d = -1; d <= 1; d += 2) if (!pane(a, i + 2 * d, y) && Kit.isShutter(a.at(i + d, y, 1))) a.set(i + d, y, 1, Frame.AIR);
            }
            return;
        }
    }

    /** A carved stone over the door of some stone houses, with the year they were built. */
    private void dateStone(Face a, int di) {
        if (k.roll(68) > 0.3) return;
        for (int y = 2; y < 4; y++) {
            BlockState b = a.at(di, y, 0);
            if (!Kit.full(b) || b.getBlock() instanceof net.minecraft.world.level.block.RotatedPillarBlock) continue;
            if (l.below != Look.Wall.STONE && l.single != Look.Wall.STONE) return;
            a.set(di, y, 0, B(switch (l.p.rock()) { case VOLCANIC -> "chiseled_deepslate"; case SANDSTONE -> l.p.stone().equals("red_sandstone") ? "chiseled_red_sandstone" : "chiseled_sandstone"; case LIMESTONE -> "chiseled_quartz_block"; default -> "chiseled_stone_bricks"; }));
            return;
        }
    }

    /** Cloth over the counter of a shop, laid on narrow boards. */
    private void awning(Face a, int di) {
        BlockState board = B((l.frameWood.equals("bamboo") ? "jungle" : l.frameWood) + "_trapdoor").trySetValue(BlockStateProperties.HALF, net.minecraft.world.level.block.state.properties.Half.TOP);
        for (int i = 1; i < a.n - 1; i++) {
            if (!a.plot(i, 1) || !a.free(i, 3, 1) || !Kit.full(a.at(i, 2, 0)) && i != di || !(a.free(i, 2, 1) || Kit.isShutter(a.at(i, 2, 1)))) continue;
            a.set(i, 2, 1, board);
            a.set(i, 3, 1, B(((i & 1) == 0 ? l.cloth : "white") + "_carpet"));
        }
    }

    /** Poles and boards still up on a side where the walls were just done. */
    private void scaffold(Box low) {
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH}) {
            if (sh.party(q, low)) continue;
            Face a = f.face(low, q);
            List<Integer> s = spots(a, 3);
            if (s.size() < 2) continue;
            for (int i : s) {
                int h = 0;
                while (h < 7 && a.free(i, h, 1) && !a.free(i, h, 0)) h++;
                if (h < 3) return;
                for (int y = 0; y < h - 1; y++) a.put(i, y, 1, B("scaffolding").trySetValue(BlockStateProperties.STABILITY_DISTANCE, 0).trySetValue(BlockStateProperties.BOTTOM, false));
            }
            return;
        }
    }

    private static boolean pane(Face a, int i, int y) { return i > 0 && i < a.n && a.at(i, y, 0).getBlock() instanceof IronBarsBlock; }

    /** Free ground before a solid piece of wall, not beside a door. */
    private boolean spot(Face a, int i) {
        if (i > 0 && sh.blind != null && sh.blind.inside(a.px(i, 1), a.pz(i, 1))) return false;   // inside the annex
        return i > 0 && i < a.n - 1 && a.plot(i, 1) && a.free(i, 0, 1) && a.free(i, 1, 1) && Kit.full(a.at(i, 0, 0)) && !k.before(a.px(i, 1), a.pz(i, 1)) && !k.nearDoor(a.px(i, 2), a.pz(i, 2));
    }

    /** Two or three neighbouring free spots nearest to one end of a wall; fewer where there is no room. */
    private List<Integer> spots(Face a, int n) {
        List<Integer> s = new ArrayList<>();
        boolean back = k.chance(0.5);
        for (int j = 1; j < a.n - 1 && s.size() < n; j++) {
            int i = back ? a.n - 1 - j : j;
            if (spot(a, i)) s.add(i); else if (!s.isEmpty()) break;
        }
        return s;
    }

    /** Where the herb grower's bin may stand on the front wall, nearest the door; -1 for none. */
    private int herbs = -1;

    /** Whether one gets along the wall from the door to a cell before it. */
    private boolean walk(Face a, int i, int di) {
        if (di < 1 || di > a.n - 2 || i == di) return false;
        for (int s = Integer.signum(di - i), c = i + s; c != di + s; c += s) if (!a.free(c, 0, 1) || !a.free(c, 1, 1)) return false;
        return true;
    }

    private void trade(Face front, Box low, int di) {
        double q = k.roll(60) * 16;
        Trade t = q < Trade.values().length - 1 ? Trade.values()[1 + (int) q] : Trade.NONE;
        if (t == Trade.NONE || k.s.type() == BuildingType.TAVERN || k.s.type() == BuildingType.INN || !k.s.type().dwelling()) return;
        List<Integer> s = spots(front, 3);
        Face a = front;
        if (s.size() < 2 || t == Trade.BEES || t == Trade.CARTER || t == Trade.WEAVER) {   // no room at the street, or better away from it
            Face side = f.face(low, k.chance(0.5) ? Direction.EAST : Direction.WEST);
            List<Integer> o = spots(side, 3);
            if (!o.isEmpty()) { a = side; s = o; }
        }
        String wood = l.p.wood().equals("bamboo") ? "oak" : l.p.wood();
        for (int j = 0; j < s.size(); j++) {
            int i = s.get(j);
            switch (t) {
                case COOPER -> { a.put(i, 0, 1, Inside.barrel()); if (j == 0) a.put(i, 1, 1, facing(B("barrel"), Direction.NORTH)); }
                case BENCH -> { if (j < 2) a.put(i, 0, 1, stair(l.boardStair, Direction.SOUTH, false)); }
                case WEAVER -> { a.put(i, 0, 1, l.fence); a.put(i, 1, 1, B((j == 1 ? "white" : l.cloth) + "_carpet")); }   // lengths of cloth over a rail
                case CARPENTER -> { a.put(i, 0, 1, Frame.log(B("stripped_" + wood + "_log"), Direction.Axis.X)); if (j > 0) a.put(i, 1, 1, Frame.log(B("stripped_" + wood + "_log"), Direction.Axis.X)); }
                case CARTER -> a.put(i, 0, 1, j == 1 ? Inside.barrel() : B("hay_block"));
                case HERBS -> { a.put(i, 0, 1, Inside.barrel()); if (a == front && (herbs < 0 || Math.abs(i - di) < Math.abs(herbs - di))) herbs = i; }
                case BEES -> { if (j < 2) a.put(i, 0, 1, facing(B("beehive"), Direction.NORTH)); }
                default -> { }
            }
        }
        if (t == Trade.HERBS) for (int i = 1; i < front.n - 1; i++) for (int y = 2; y < 4; y++)   // bundles under whatever juts out
            if ((i & 1) == 0 && front.free(i, y, 1) && Kit.full(front.at(i, y + 1, 1)) && !k.nearDoor(front.px(i, 1), front.pz(i, 1))) front.put(i, y, 1, B("hanging_roots"));
    }

    /** A shelf with a pot before the windows, one kind of flower in the whole house. */
    private void sills(Face a, int row) {
        if (row < 2) return;   // the yard is brought to the floor: a sill one block above it stands at the hands of whoever passes
        BlockState pot = k.flowerPot(), shelf = B((l.frameWood.equals("bamboo") ? "jungle" : l.frameWood) + "_trapdoor").trySetValue(BlockStateProperties.HALF, net.minecraft.world.level.block.state.properties.Half.TOP);
        int n = 0;
        for (int i = 1; i < a.n - 1; i++) {
            if (!pane(a, i, row) || pane(a, i - 1, row) && pane(a, i + 1, row) || !a.plot(i, 1) || !a.free(i, row, 1) || !a.free(i, row - 1, 1) || onGround(a, i, row)) continue;
            if (k.nearDoor(a.px(i, 1), a.pz(i, 1)) && row < 3 || n++ % 2 == 1 && a.n > 9) continue;
            a.put(i, row - 1, 1, shelf);
            a.put(i, row, 1, pot);
        }
    }

    /** Whether somebody walks beside what stands on the sill of a window, as where a street climbs along the house: the land before it or a step to the side is no more than a block lower. */
    private boolean onGround(Face a, int i, int row) {
        for (int o = 1; o < 4; o++) for (int s = -2; s < 3; s++) if (k.ground(a.px(i + s, o), a.pz(i + s, o)) >= row - 1) return true;
        return false;
    }

    /** A sheet or a blanket over the sill of one window, of undyed cloth: a coloured one looks like a hole in the wall from afar. */
    private void airing(Face a, int row) {
        for (int i = 1; i < a.n - 1; i++)
            if (row > 2 && pane(a, i, row) && a.plot(i, 1) && a.free(i, row - 1, 1) && a.free(i, row - 2, 1) && Kit.full(a.at(i, row - 1, 0))) {
                a.put(i, row - 1, 1, facing(B((k.chance(0.5) ? "white" : "light_gray") + "_wall_banner"), Direction.NORTH));
                return;
            }
    }

    /** A lantern beside the door under whatever juts out over it. */
    private void lamp(Face a, int di) {
        for (int s : new int[]{1, -1}) for (int y = 2; y < 4; y++)
            if (di + s > 0 && di + s < a.n - 1 && a.free(di + s, y, 1) && a.plot(di + s, 1) && Kit.full(a.at(di + s, y + 1, 1))) { a.put(di + s, y, 1, hanging(B("lantern"))); return; }
    }

    /** Three posts and a vine over a bench at the front, where nothing juts out. */
    private void pergola(Face a, int di) {
        for (int at : di > a.n / 2 ? new int[]{1, 2} : new int[]{a.n - 5, a.n - 4}) {
            boolean ok = at > 0 && at + 3 < a.n && (at > di + 1 || at + 3 < di - 1);
            for (int i = at; i <= at + 3 && ok; i++) ok = !k.nearDoor(a.px(i, 1), a.pz(i, 1));   // a gate for carts, or the stable's door
            for (int i = at; i <= at + 3 && ok; i++) for (int o = 1; o < 3; o++) for (int y = 0; y < 4; y++) ok &= a.plot(i, o) && (a.free(i, y, o) || o == 1 && y > 0 && y < 3 && Kit.isShutter(a.at(i, y, o)));
            if (!ok) continue;
            BlockState leaf = B(l.t == Tradition.STEPPE || l.t == Tradition.INLAND ? "oak_leaves" : "azalea_leaves");
            for (int i = at; i <= at + 3; i++) {
                if (i == at || i == at + 3) for (int y = 0; y < 3; y++) a.put(i, y, 2, l.fence);
                for (int o = 1; o < 3; o++) a.put(i, 3, o, i == at || i == at + 3 || k.chance(0.8) ? leaf : top(l.boardSlab));
            }
            a.put(at + 1, 0, 1, stair(l.boardStair, Direction.SOUTH, false));
            a.put(at + 2, 0, 1, stair(l.boardStair, Direction.SOUTH, false));
            return;
        }
    }

    /** Split logs along a side or the back wall, the ends outward, lower under windows. */
    private void firewood(Box low) {
        BlockState log = B((l.p.wood().equals("bamboo") ? "oak" : l.p.wood()) + "_log");
        for (Direction q : k.chance(0.5) ? new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH} : new Direction[]{Direction.SOUTH, Direction.WEST, Direction.EAST}) {
            if (sh.party(q, low) || q == sh.street) continue;   // not before the shop round the corner
            Face a = f.face(low, q);
            List<Integer> s = spots(a, 4);
            if (s.size() < 2) continue;
            k.mark(BuildingCatalogue.PLACE_WOOD, a.px(s.get(0), 1), 0, a.pz(s.get(0), 1));
            for (int i : s) for (int y = 0; y < (pane(a, i, 1) || i == s.get(s.size() - 1) ? 1 : 2); y++) if (a.free(i, y, 1)) a.put(i, y, 1, Frame.log(log, Direction.Axis.Z));
            return;
        }
    }
}
