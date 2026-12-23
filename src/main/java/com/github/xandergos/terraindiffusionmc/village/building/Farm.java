package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/** Farm buildings: threshing barn, hay barn, stable, cart shed, hen house, shed, dovecote, cellar. */
final class Farm {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final Yard yard;
    /** Timber or stone, whatever the region builds its barns of. */
    private final Wall wall;

    private Farm(Shell sh) {
        this.sh = sh;
        this.k = sh.k;
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.yard = new Yard(sh);
        this.wall = switch (l.t) {
            case BOREAL, NORTH_COAST -> l.single;
            case HIGHLAND -> k.chance(0.5) ? Wall.STONE : Wall.LOGS;
            case STEPPE, DESERT, SAVANNA -> l.single;
            case COAST -> k.chance(0.5) ? Wall.STONE : Wall.BOARDS;
            case TROPICS -> Wall.WEAVE;
            default -> Wall.BOARDS;
        };
    }

    /** Draws a stable into the current view of a larger design. */
    static void stable(Shell sh) {
        new Farm(sh).stable();
    }

    private BlockState hay(Direction.Axis a) { return B("hay_block").trySetValue(BlockStateProperties.AXIS, a); }

    /** Stable: stalls behind a roofed passage, a hayloft over them. */
    private void stable() {
        int w = k.w, d = k.d, high = 4;
        Box b = new Box(1, 1, w - 2, d - 2), stalls = new Box(1, 4, w - 2, d - 2);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) k.set(x, -1, z, z < stalls.z0() ? l.p.rubble() : B(k.h(x, 2, z) < 0.6 ? "coarse_dirt" : "packed_mud"));
        Wall w0 = wall == Wall.WEAVE || wall == Wall.LATTICE ? Wall.BOARDS : wall;
        boolean timber = w0 != Wall.STONE && w0 != Wall.LIME && w0 != Wall.MUD;
        for (Direction q : new Direction[]{Direction.EAST, Direction.SOUTH, Direction.WEST}) {
            Face a = f.face(stalls, q);
            if (timber) for (int i = 0; i < a.n; i++) a.paint(i, 0, l.plinth);
            sh.side(a, timber ? 1 : 0, high - 1, w0, new boolean[a.n], filled(a.n), false);
            for (int i = 2; i < a.n - 1; i += 3) a.set(i, 2, 0, l.fence);
        }
        for (Direction q : Frame.SIDES) sh.plate(f.face(b, q), high, timber ? w0 : Wall.BOARDS);
        sh.posts(f.face(b, Direction.NORTH), high, 4);
        sh.roof(b, high + 1, true, false, 1, true);
        int[] p = Frame.posts(stalls.w(), 3);
        for (int i = 0; i < stalls.w(); i++) {   // the stall front: gates between posts
            int x = stalls.x0() + i, z = stalls.z0();
            boolean post = Frame.has(p, i);
            if (post) for (int y = 0; y < high; y++) k.set(x, y, z, l.post);
            else k.set(x, 0, z, facing(l.gate, Direction.NORTH));
            if (!post) k.set(x, high - 1, z, l.boards.at(x, 0, z));
        }
        for (int j = 1; j + 1 < p.length; j++) for (int z = stalls.z0() + 1; z < stalls.z1(); z++) { int x = stalls.x0() + p[j]; k.set(x, 0, z, l.board); k.set(x, 1, z, l.fence); }
        for (int j = 0; j + 1 < p.length; j++) {
            int x = stalls.x0() + (p[j] + p[j + 1]) / 2;
            k.set(x, 0, stalls.z1() - 1, hay(Direction.Axis.X));
            k.animal(x, 0, stalls.z0() + 2, l.t == Tradition.DESERT || l.t == Tradition.SAVANNA ? k.pick("donkey", "horse", "goat") : k.pick("horse", "horse", "donkey", "cow"));
            k.set(x, high - 1, stalls.z0() + 2, hanging(B("lantern")));
        }
        k.set(w / 2, high - 1, 2, hanging(B("lantern")));
        k.set(b.x0() + 1, 0, stalls.z0() - 1, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        k.job(b.x1() - 1, 0, stalls.z0() - 1, facing(B("loom"), Direction.NORTH), "shepherd", b.x1() - 2, stalls.z0() - 1);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_CART);
    }

    static boolean[] filled(int n) {
        boolean[] b = new boolean[n];
        java.util.Arrays.fill(b, true);
        return b;
    }

}
