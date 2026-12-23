package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;

/**
 * A lower building against a house: a lean-to under a single slope, or a wing with a ridge of its own. Often of another material
 * than the house, because it came later. It serves as kitchen, as byre with a gate, or as an open shelter for firewood.
 */
final class Annex {
    enum Use { KITCHEN, BYRE, WOOD }

    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    /** Its walls; the side towards the house is the house's own wall. */
    final Box b;
    /** The side it lies on, seen from the house. */
    final Direction to;
    final Use use;
    private final Wall wall;
    private final boolean ridge;
    /** Rows of wall under its plate. */
    private final int high;
    private int[] gate;

    Annex(Shell sh, Box b, Direction to, int high, Use use, Wall wall, boolean ridge) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
        this.b = b;
        this.to = to;
        this.high = high;
        this.use = use;
        this.wall = wall;
        this.ridge = ridge;
    }

    /** A material for it by the habits of the region; the house's own where that is earth. */
    static Wall wall(Look l, double q) {
        return l.below != Wall.STONE ? l.below : q < 0.45 ? Wall.STONE : l.t == Tradition.INLAND && q < 0.7 ? Wall.BRICK : Wall.BOARDS;
    }

    /** Drawn before the house, whose wall stands over the joint. */
    void walls(Paint floor) {
        f.floor(b, -1, use == Use.BYRE ? f.mix("coarse_dirt", "gravel", 30) : floor);
        f.hollow(b, 0, high);
        if (use == Use.WOOD) return;
        boolean timber = wall == Wall.BOARDS || wall == Wall.BRICK;
        sh.storey(b, List.of(b), 0, high - 1, wall, false);
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) {
                if (timber) { a.paint(i, 0, l.plinth); a.set(i, high, 0, Frame.log(l.post, Direction.Axis.X)); }
                else a.paint(i, high, wall == Wall.STONE ? l.stone : l.infill);
            }
        }
    }

    /** Its roof, before the roof of the house. {@code keepOut}: column (or {@link House#NONE}) of a back door that the woodpile leaves free. */
    void roof(int keepOut) {
        if (ridge) {
            Box in = switch (to) { case WEST -> new Box(b.x0(), b.z0(), b.x1() - 1, b.z1()); case EAST -> new Box(b.x0() + 1, b.z0(), b.x1(), b.z1()); default -> new Box(b.x0(), b.z0() + 1, b.x1(), b.z1()); };
            if (l.flat) sh.flat(b, List.of(), high, false);
            else sh.cover(high + 1, false, new Shell.Part(in, to != Direction.SOUTH, sh.ends(), l.pitch == 1 ? 2 : 1, 1, to.getOpposite()));
        } else {
            if (use == Use.WOOD) shelter(keepOut);
            sh.pent(b, to, high + 1);
        }
        if (use != Use.WOOD) sh.ceiling(b, high);
    }

    /** Posts instead of walls; split wood stacked against the house, a chopping block. */
    private void shelter(int keepOut) {
        Face a = f.face(b, to);
        for (int i : Frame.posts(a.n, 4)) for (int y = 0; y < high; y++) a.set(i, y, 0, y == 0 ? l.p.dressed() : l.fence);
        for (int i = 0; i < a.n; i++) a.set(i, high, 0, Frame.log(l.post, Direction.Axis.X));
        for (Direction q : new Direction[]{to.getClockWise(), to.getCounterClockWise()}) {
            Face s = f.face(b, q);
            for (int i = 0; i < s.n; i++) if (k.free(s.px(i, 0), high, s.pz(i, 0))) s.set(i, high, 0, Frame.log(l.post, Direction.Axis.X));
        }
        BlockState wood = B(l.p.wood().equals("bamboo") ? "oak_log" : l.p.wood() + "_log");
        int back = 2 - (to.getAxis() == Direction.Axis.X ? b.w() : b.d());
        for (int i = 1; i < a.n - 1; i++) {
            int x = a.px(i, back), z = a.pz(i, back);
            if (i % 5 == 4 || sh.nearDoor(x, z) || Math.abs(x - keepOut) < 2) continue;
            for (int y = 0; y < (i < a.n / 2 ? 2 : 1); y++) if (k.free(x, y, z)) k.set(x, y, z, Frame.log(wood, to.getAxis()));
        }
        int x = a.px(a.n / 2, -1), z = a.pz(a.n / 2, -1);
        if (k.free(x, 0, z) && !sh.nearDoor(x, z) && Math.abs(x - keepOut) > 1) k.set(x, 0, z, Frame.log(wood, Direction.Axis.Y));
        for (int xx = b.x0(); xx <= b.x1(); xx++) for (int zz = b.z0(); zz <= b.z1(); zz++)
            if (to == Direction.WEST ? xx < b.x1() : to == Direction.EAST ? xx > b.x0() : zz > b.z0()) k.set(xx, -1, zz, B(k.h(xx, 0, zz) < 0.5 ? "coarse_dirt" : "gravel"));
        k.put(a.px(1, -1), high - 1, a.pz(1, -1), Kit.hanging(B("lantern")));
    }

    /** Window and door; a byre has a wide gate. {@code garden}: a kitchen at the back has a door to the garden. */
    void openings(boolean garden) {
        if (use == Use.WOOD) return;
        Face a = f.face(b, to == Direction.SOUTH ? Direction.SOUTH : Direction.NORTH);
        int n = a.n, c = n / 2;
        if (use == Use.BYRE) {
            int i0 = n > 4 ? c - 1 : 1;
            for (int i = i0; i <= i0 + 1; i++) {
                for (int y = 0; y < 2; y++) a.set(i, y, 0, Frame.AIR);
                a.set(i, 2, 0, Frame.log(l.post, Direction.Axis.X));
                a.set(i, 0, 0, facing(l.gate, Direction.NORTH));
            }
            k.doorAt(a.px(i0, 1), a.pz(i0, 1), BuildingCatalogue.DOOR_CART);
            gate = new int[]{a.px(i0, -1), a.pz(i0, -1), a.px(i0 + 1, -1), a.pz(i0 + 1, -1)};
            return;
        }
        if (to != Direction.SOUTH) {
            for (int i : Frame.posts(n, 3)) if (i > 0 && i < n - 1) a.set(i, 1, 0, l.pane);
            if (n < 6) a.set(c, 1, 0, l.pane);
            Face s = f.face(b, to);
            for (int i : Frame.posts(s.n, 4)) if (i > 0 && i < s.n - 1) s.set(i, 1, 0, l.pane);
        } else {
            for (int i : Frame.posts(n, 4)) if (i > 1 && i < n - 2) a.set(i, 1, 0, l.pane);
            if (garden) {
                a.set(1, 2, 0, Frame.log(l.post, Direction.Axis.X));
                f.door(a, 1, 0, l.door, false);
            }
        }
    }

    void furnish(Inside in) {
        if (use == Use.WOOD) return;
        if (l.lattice != null) for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) for (int y = 0; y < high; y++) if (k.at(x, y, z).is(l.lattice.getBlock()) || k.at(x, y, z).is(net.minecraft.world.level.block.Blocks.LADDER)) k.set(x, y, z, Frame.AIR);   // the cladding of the house ends where the annex begins
        Room r = in.room(b.grow(-1), 0, high, gate == null ? null : new int[]{gate[0], gate[1]}, gate == null ? null : new int[]{gate[2], gate[3]});
        if (use == Use.BYRE) {
            in.byre(r, to == Direction.EAST ? b.x1() - 1 : b.x0() + 1, to == Direction.SOUTH ? b.z0() + 1 : b.z1() - 1, "cow", "sheep", "goat");
            r.anywhere(B("hay_block"));
            in.lamps(r);
            return;
        }
        if (ridge && to != Direction.SOUTH && k.chance(0.65)) in.hearth(r, to == Direction.WEST ? b.x0() + 1 : b.x1() - 1, b.z0() + b.d() / 2, to, high);
        in.kitchen(r);
    }
}
