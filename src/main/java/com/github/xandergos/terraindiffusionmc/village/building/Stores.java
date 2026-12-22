package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;

/** Storehouses that stand on posts, out of reach of damp and mice. */
final class Stores {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;

    private Stores(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
    }

    static void granary(BuildingSite s, BuildingCanvas c) {
        new Stores(new Kit(s, c)).granary();
    }

    /**
     * Storehouse on posts: a dark board box with slatted sides, stone heads under it against mice, a stair to its door.
     * In the wet hills under tiles with a gallery, in the north of logs under turf or boards.
     */
    private void granary() {
        int w = k.w, d = k.d, y0 = 3, m = w / 2;
        boolean logs = l.t == Tradition.BOREAL || l.t == Tradition.HIGHLAND;
        Box b = new Box(1, 1, w - 2, d - 2), core = w >= 9 && !logs ? new Box(2, 2, w - 3, d - 3) : b;
        BlockState post = logs ? l.log : l.post, boards = B(logs ? "spruce_planks" : "dark_oak_planks"), beam = l.post;
        // posts on stones, a stone head on each against mice
        int[] px = w >= 9 ? new int[]{b.x0(), m, b.x1()} : new int[]{b.x0(), b.x1()};
        for (int x : px) for (int z : new int[]{b.z0(), m, b.z1()}) {
            if (x != b.x0() && x != b.x1() && z == m) continue;
            k.set(x, -1, z, l.p.rubble());
            k.set(x, 0, z, logs ? l.p.rubble() : l.stoneWall);
            k.set(x, 1, z, l.fence);
            k.set(x, 2, z, l.stoneWall);
        }
        // platform
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++)
            k.set(x, y0, z, z == b.z0() || z == b.z1() ? Frame.log(beam, Direction.Axis.X) : x == b.x0() || x == b.x1() ? Frame.log(beam, Direction.Axis.Z) : boards);
        // the store: slats for the air to pass
        for (Direction q : Frame.SIDES) {
            Face a = f.face(core, q);
            for (int i = 0; i < a.n; i++) for (int y = y0 + 1; y <= y0 + 3; y++) {
                boolean corner = i == 0 || i == a.n - 1;
                if (logs) { if (!corner || (y & 1) == (q.getAxis() == Direction.Axis.Z ? 0 : 1)) a.set(i, y, 0, Frame.log(l.log, Direction.Axis.X)); }
                else a.set(i, y, 0, corner ? post : y == y0 + 2 ? l.fence : boards);
            }
        }
        f.hollow(core, y0 + 1, y0 + 3);
        if (core != b) for (Direction q : Frame.SIDES) {   // gallery with a rail
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) for (int y = y0 + 1; y <= (i == 0 || i == a.n - 1 ? y0 + 3 : y0 + 1); y++) a.set(i, y, 0, l.fence);
        }
        int top = y0 + 4;
        if (logs) {
            sh.cover(top, false, new Shell.Part(core, false, false, 1, 1));
        } else {
            Roof r = new Roof(0, 0, w - 1, d - 1, top, 1, 0, Frame.SIDES);
            f.roofs(l.tile, r);
            f.soffit(r, l.tile.soffit(), core);
            f.upToRoof(core, top, Frame.plain(boards), l.boardSlab);
        }
        f.ceiling(core, top, l.boardSlab);
        // the way up: steps along the front to a landing before the door
        Face fr = f.face(core, Direction.NORTH);
        int dx = w >= 9 ? m : m + 1;
        f.door(fr, dx - core.x0(), y0 + 1, B(logs ? "spruce_door" : "dark_oak_door"), false);
        for (int j = 0; j < 4; j++) {
            k.set(dx - 4 + j, j, 0, Kit.stair(l.boardStair, Direction.EAST, false));
            if (j == 2) { k.set(dx - 4 + j, 1, 0, l.fence); k.set(dx - 4 + j, 0, 0, l.fence); }
        }
        k.set(dx, y0, 0, Kit.top(l.boardSlab));
        k.set(dx + 1, y0, 0, Kit.top(l.boardSlab));
        k.set(dx + 1, y0 + 1, 0, l.fence);
        if (core != b) k.set(dx, y0 + 1, b.z0(), Frame.AIR);
        k.doorAt(Math.max(0, dx - 5), 0, BuildingCatalogue.DOOR_FRONT);
        // stores above, a composter and hay in the dry below
        Room s = new Inside(sh).room(core.grow(-1), y0 + 1, top);
        s.anywhere(Inside.barrel());
        s.anywhere(B("hay_block"));
        s.anywhere(Inside.barrel());
        s.lamp();
        int cx = b.x1() - 1, cz = b.z1() - 1;
        k.job(cx, 0, cz, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 4), "farmer", cx - 1, cz);
        k.set(b.x0() + 1, 0, cz, B("hay_block"));
        k.set(m, y0 - 1, m, Kit.hanging(B("lantern")));
        k.flush();
    }
}
