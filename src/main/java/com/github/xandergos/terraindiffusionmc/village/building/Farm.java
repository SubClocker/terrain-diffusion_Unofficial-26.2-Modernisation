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
            case BOREAL -> l.single;
            case HIGHLAND -> k.chance(0.5) ? Wall.STONE : Wall.LOGS;
            case STEPPE, DESERT, SAVANNA -> l.single;
            case COAST -> k.chance(0.5) ? Wall.STONE : Wall.BOARDS;
            case TROPICS -> Wall.WEAVE;
            default -> Wall.BOARDS;
        };
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Farm b = new Farm(new Shell(new Kit(s, c)));
        b.draw(s.type());
        b.k.flush();
    }

    /** Draws one of the farm buildings into the current view of a larger design. */
    static void part(Shell sh, BuildingType t) {
        new Farm(sh).draw(t);
    }

    private void draw(BuildingType t) {
        switch (t) {
            case BARN -> barn();
            case HAY_BARN -> hayBarn();
            case STABLE -> stable();
            case CART_SHED -> cartShed();
            case COOP -> coop();
            case SHED -> shed();
            case DOVECOTE -> dovecote();
            case ROOT_CELLAR -> cellar();
            default -> granary();
        }
    }

    private BlockState hay(Direction.Axis a) { return B("hay_block").trySetValue(BlockStateProperties.AXIS, a); }

    /** Threshing barn: cart doors in the gable to the street and through to the back, hay on both sides, a loading door above. */
    private void barn() {
        int w = k.w, d = k.d, e = w > 11 ? 2 : 1, c = w / 2, high = 4;
        Box b = new Box(e, 1, w - 1 - e, d - 2);
        int top = sh.simple(b, high, wall, false, false, e, false, false);
        earth(b, c);
        // slits for air
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) {
            Face a = f.face(b, q);
            int[] p = Frame.posts(a.n, 4);
            for (int j = 0; j + 1 < p.length; j++) { int i = (p[j] + p[j + 1]) / 2; a.set(i, 2, 0, l.fence); }
        }
        for (Direction q : new Direction[]{Direction.NORTH, Direction.SOUTH}) {
            Face a = f.face(b, q);
            int m = a.n / 2;
            for (int i = m - 1; i <= m + 1; i++) for (int y = 0; y < 3; y++) a.set(i, y, 0, Frame.AIR);
            for (int i = m - 1; i <= m + 1; i++) a.set(i, 3, 0, Frame.log(l.post, Direction.Axis.X));
            for (int y = 0; y < 4; y++) { a.set(m - 2, y, 0, l.post); a.set(m + 2, y, 0, l.post); }
            // doors thrown open against the wall
            for (int y = 0; y < 3; y++) for (int s = -1; s <= 1; s += 2) if (a.n > 8) a.put(m + 3 * s, y, 1, Kit.shutter(B(l.frameWood + "_trapdoor"), Direction.NORTH));
            if (q == Direction.NORTH) for (int i = m - 1; i <= m + 1; i++) a.set(i, 0, 0, facing(l.gate, Direction.NORTH));
            else for (int i = m - 1; i <= m + 1; i++) a.set(i, 0, 0, facing(l.gate, Direction.NORTH));
            k.doorAt(a.px(m, 1), a.pz(m, 1), q == Direction.NORTH ? BuildingCatalogue.DOOR_CART : BuildingCatalogue.DOOR_YARD);
            if (!l.flat && k.roofUnderY(a.px(m, 0), a.pz(m, 0)) > top + 3) {   // loading door under a hoist beam
                for (int y = top; y < top + 2; y++) a.set(m, y, 0, Kit.shutter(l.trap, Direction.NORTH));
            }
        }
        // hay in the bays, up to the plate in the corners
        for (int z = b.z0() + 1; z < b.z1(); z++) for (int s = -1; s <= 1; s += 2) {
            int x = s < 0 ? b.x0() + 1 : b.x1() - 1;
            boolean bay = Math.floorDiv(z - b.z0(), 4) % 2 == (s < 0 ? 0 : 1);
            if (!bay) continue;
            int n = 1 + (int) (k.h(x, 1, z) * 3);
            for (int y = 0; y < n; y++) k.set(x, y, z, hay(Direction.Axis.Z));
            if (n > 1 && w > 11) k.set(x - s, 0, z, hay(Direction.Axis.X));
        }
        for (int z = b.z0() + 3; z < b.z1(); z += 5) {   // tie beams with lanterns
            for (int x = b.x0() + 1; x < b.x1(); x++) k.set(x, high, z, Frame.log(l.post, Direction.Axis.X));
            k.set(c, high - 1, z, hanging(B("lantern")));
        }
        Room r = in.room(b.grow(-1), 0, high);
        for (int z = b.z0() + 1; z < b.z1(); z++) for (int x = c - 1; x <= c + 1; x++) r.keep(x, z);
        r.job(b.x1() - 1, b.z0() + 2, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 6), "farmer");
        r.anywhere(Inside.barrel());
        r.anywhere(Inside.barrel());
    }

    private void earth(Box b, int c) {
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
            if (z == b.z0() || z == b.z1()) { if (Math.abs(x - c) <= 1) k.set(x, -1, z, l.p.rubble()); continue; }
            k.set(x, -1, z, Math.abs(x - c) <= 1 ? B("packed_mud") : B(k.h(x, 1, z) < 0.6 ? "coarse_dirt" : "dirt"));
        }
    }

    /** Hay barn: roof on posts, slatted at the back and sides, open to the front. */
    private void hayBarn() {
        int w = k.w, d = k.d;
        Box b = new Box(1, 1, w - 2, d - 2);
        for (Direction q : Frame.SIDES) sh.posts(f.face(b, q), 4, 3);
        sh.roof(b, 5, true, false, 1, false);
        for (Direction q : new Direction[]{Direction.EAST, Direction.SOUTH, Direction.WEST}) {
            Face a = f.face(b, q);
            int[] p = Frame.posts(a.n, 3);
            for (int i = 0; i < a.n; i++) if (!Frame.has(p, i)) { a.set(i, 0, 0, l.board); a.set(i, 1, 0, l.fence); if (q == Direction.SOUTH) a.set(i, 2, 0, l.fence); }
        }
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) {
            k.set(x, -1, z, B("coarse_dirt"));
            int n = z >= b.z0() + 3 ? 1 + Math.min(2, (z - b.z0() - 3)) - (k.h(x, 0, z) < 0.3 ? 1 : 0) : 0;
            for (int y = 0; y < n; y++) k.set(x, y, z, hay(k.h(x, y, z) < 0.5 ? Direction.Axis.X : Direction.Axis.Z));
        }
        k.set(w / 2, 3, b.z0() + 1, hanging(B("lantern")));
        k.job(b.x0() + 1, 0, b.z0() + 1, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 3), "farmer", b.x0() + 2, b.z0() + 1);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_CART);
    }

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

    /** Cart shed: open bays under a low roof, a cart in one, wood in the other. */
    private void cartShed() {
        int w = k.w, d = k.d;
        Box b = new Box(0, 1, w - 1, d - 1);
        for (int x = 0; x < w; x++) for (int z = 1; z < d; z++) k.set(x, -1, z, B(k.h(x, 2, z) < 0.5 ? "coarse_dirt" : "gravel"));
        for (Direction q : new Direction[]{Direction.EAST, Direction.SOUTH, Direction.WEST}) {
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) { a.paint(i, 0, l.plinth); for (int y = 1; y < 3; y++) a.set(i, y, 0, i == 0 || i == a.n - 1 ? l.post : l.board); }
            sh.plate(a, 3, Wall.BOARDS);
        }
        sh.posts(f.face(b, Direction.NORTH), 3, 4);
        // a lean-to: one slope down to the front
        if (l.flat) sh.flat(b, java.util.List.of(), 3, false);
        else {
            f.roofs(l.tile, new Roof(0, 0, w - 1, d - 1, 3, 1, 0, Direction.NORTH));
            for (Direction q : new Direction[]{Direction.EAST, Direction.SOUTH, Direction.WEST}) f.upToRoof(f.face(b, q), 4, l.boards, l.boardSlab);
        }
        cart(2, 3);
        yard.woodpile(w - 2, d - 2, 2, Direction.NORTH);
        k.put(w / 2, 2, d - 2, hanging(B("lantern")));
        k.doorAt(2, 0, BuildingCatalogue.DOOR_CART);
    }

    /** A two-wheeled cart, shafts to the front; (x, z) its bed. */
    void cart(int x, int z) {
        k.set(x, 0, z, top(l.boardSlab));
        k.set(x, 0, z + 1 < k.d - 1 ? z + 1 : z, top(l.boardSlab));
        for (int s = -1; s <= 1; s += 2) if (k.free(x + s, 0, z)) k.set(x + s, 0, z, Kit.shutter(B("spruce_trapdoor"), s < 0 ? Direction.WEST : Direction.EAST));
        k.put(x, 0, z - 1, l.fence);
        k.put(x, 1, z, k.chance(0.5) ? B("hay_block") : Inside.barrel());
    }

    /** Hen house on short legs with a run. */
    private void coop() {
        int w = k.w, d = k.d;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            boolean edge = x == 0 || x == w - 1 || z == 0 || z == d - 1;
            k.set(x, -1, z, edge ? B("dirt") : B(k.h(x, 1, z) < 0.45 ? "coarse_dirt" : "grass_block"));
            if (edge) k.set(x, 0, z, l.fence);
        }
        k.set(2, 0, 0, facing(l.gate, Direction.NORTH));
        k.doorAt(2, 0, BuildingCatalogue.DOOR_FRONT);
        int x0 = w - 4, z0 = d - 4;
        for (int x = x0; x < x0 + 3; x++) for (int z = z0; z < z0 + 3; z++) {
            boolean mid = x == x0 + 1 && z == z0 + 1;
            k.set(x, 0, z, mid ? B("hay_block") : l.boards.at(x, 0, z));
            k.set(x, 1, z, mid ? Frame.AIR : l.boards.at(x, 1, z));
        }
        k.set(x0, 0, z0 + 1, Frame.AIR);
        k.set(x0, 1, z0 + 1, l.boards.at(0, 1, 0));
        k.set(x0 + 1, 1, z0, l.trap.trySetValue(BlockStateProperties.OPEN, true));
        f.roofs(l.tile, new Roof(x0, z0, x0 + 2, z0 + 2, 2, 1, 0, Direction.NORTH, Direction.SOUTH));
        for (int i = 0; i < 3; i++) k.animal(1 + i % 2, 0, 1 + i, "chicken");
        k.set(1, 0, d - 2, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 2));
    }

    /** Shed: a small board room for tools with firewood against it. */
    private void shed() {
        int w = k.w, d = k.d;
        Box b = new Box(0, 1, w - 1, d - 1);
        Wall q = wall == Wall.LOGS ? Wall.BOARDS : wall;
        f.floor(b, -1, Frame.plain(B("coarse_dirt")));
        f.hollow(b, 0, 2);
        boolean timber = q != Wall.STONE && q != Wall.LIME && q != Wall.MUD;
        sh.storey(b, java.util.List.of(b), 0, 2, q, false);
        for (Direction s : Frame.SIDES) { Face a = f.face(b, s); if (timber) for (int i = 0; i < a.n; i++) a.paint(i, 0, l.plinth); }
        if (l.flat) sh.flat(b, java.util.List.of(), 3, false);
        else {
            f.roofs(l.tile, new Roof(0, 0, w - 1, d - 1, 3, 1, 0, Direction.NORTH));
            for (Direction s : new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) f.upToRoof(f.face(b, s), 3, timber ? l.boards : sh.gablePaint(), timber ? l.boardSlab : l.infillSlab);
        }
        sh.door(f.face(b, Direction.NORTH), 1, false);
        Room r = in.room(b.grow(-1), 0, 3);
        r.anywhere(Inside.barrel());
        r.anywhere(B("chest"));
        r.anywhere(B("crafting_table"));
        r.lamp();
        k.set(w - 2, 0, 0, Frame.log(B("oak_log"), Direction.Axis.Z));
    }

    /** Dovecote: a small square tower with flight holes under a pyramid roof. */
    private void dovecote() {
        int w = k.w;
        Box b = new Box(0, 0, w - 1, w - 1).grow(-1);
        b = new Box(1, 1, w - 2, k.d - 2);
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) for (int y = 0; y < 6; y++) {
                boolean corner = i == 0 || i == a.n - 1;
                if (y < 3) a.paint(i, y, corner ? l.quoin : l.stone);
                else if (y == 3) a.set(i, y, 0, Frame.log(l.post, Direction.Axis.X));
                else if (corner) a.set(i, y, 0, l.post);
                else a.set(i, y, 0, y == 4 ? l.trap.trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH).trySetValue(BlockStateProperties.OPEN, false) : l.infill.at(i, y, 0));
            }
            if (q != Direction.NORTH) continue;
            f.door(a, 1, 0, l.door, false);
        }
        int c = w / 2;
        for (int y = 0; y < 3; y++) k.set(c, y, c, Frame.AIR);
        k.set(c, 3, c, l.board);
        k.set(c, 2, c, hanging(B("lantern")));
        k.set(c, 4, c, B("hay_block"));
        Shell.Part p = new Shell.Part(b, true, true, 1, 1);
        if (l.flat) f.roofs(l.tile, new Roof(0, 0, w - 1, k.d - 1, 6, 1, 0, Frame.SIDES)); else sh.cover(6 + (l.pitch == 1 ? 1 : 0), false, p);
        f.upToRoof(b, 6, l.boards, l.boardSlab);
    }

    /** Cellar dug into the bank: a stone front with a door, turf over the vault. */
    private void cellar() {
        int w = k.w, d = k.d, h = 3;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            boolean wallCell = x == 0 || x == w - 1 || z == 0 || z == d - 1;
            k.set(x, -1, z, l.p.rubble());
            for (int y = 0; y < h; y++) k.set(x, y, z, wallCell ? (z == 0 && (x == 0 || x == w - 1) ? l.quoin : l.stone).at(x, y, z) : Frame.AIR);
            if (z > 0) {
                k.set(x, h, z, x == 0 || x == w - 1 || z == d - 1 ? B("grass_block") : l.p.rubble());
                if (x > 0 && x < w - 1 && z < d - 1) { k.set(x, h + 1, z, B("grass_block")); if (k.h(x, 3, z) < 0.4) k.set(x, h + 2, z, B(k.h(x, 4, z) < 0.7 ? "short_grass" : "fern")); }
            } else k.set(x, h, z, x == 0 || x == w - 1 ? bottom(l.stoneSlab) : l.stone.at(x, h, z));
        }
        for (int x = 1; x < w - 1; x++) k.set(x, h + 1, 0, bottom(l.stoneSlab));
        Face a = f.new Face(0, 0, w, Direction.NORTH);
        a.set(w / 2, 2, 0, l.quoin.at(0, 0, 0));
        f.door(a, w / 2, 0, l.door, false);
        Room r = in.room(new Box(1, 1, w - 2, d - 2), 0, h);
        r.anywhere(Inside.barrel());
        r.anywhere(Inside.barrel());
        r.anywhere(B("chest"));
        r.anywhere(Inside.barrel());
        r.anywhere(B("decorated_pot"));
        r.lamp(w / 2, 2);
        r.lamp(w / 2, d - 3);
    }

    /** Granary where none stand on tall posts: a tight little house raised on stones, or round clay bins in dry country. */
    private void granary() {
        int w = k.w, d = k.d;
        if (l.t == Tradition.SAVANNA || l.t == Tradition.DESERT) { bins(); return; }
        Box b = new Box(1, 1, w - 2, d - 2);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
            boolean e = x == b.x0() || x == b.x1() || z == b.z0() || z == b.z1();
            k.set(x, 0, z, (x - b.x0()) % 2 == 0 && (z - b.z0()) % 2 == 0 && e ? l.stoneWall : Frame.AIR);
            k.set(x, 1, z, !e ? l.board : Frame.log(l.post, z == b.z0() || z == b.z1() ? Direction.Axis.X : Direction.Axis.Z));
            for (int y = 2; y < 5; y++) if (!e) k.set(x, y, z, Frame.AIR);
        }
        for (Direction q : Frame.SIDES) {
            Face a = f.face(b, q);
            for (int i = 0; i < a.n; i++) for (int y = 2; y < 5; y++) a.set(i, y, 0, i == 0 || i == a.n - 1 ? l.post : l.boards.at(i, y, 0));
        }
        sh.roof(b, 5, false, false, 1, true);
        Face a = f.face(b, Direction.NORTH);
        int m = a.n / 2;
        f.door(a, m, 2, l.door, false);
        k.set(a.px(m, 1), 0, 0, stair(l.boardStair, Direction.EAST, false));
        k.set(a.px(m, 1), 1, 0, top(l.boardSlab));
        k.set(a.px(m, 1), 0, 0, l.p.rubble());
        k.set(a.px(m - 1, 1), 0, 0, stair(l.stoneStair, Direction.EAST, false));
        k.set(a.px(m, 1), 1, 0, stair(l.boardStair, Direction.EAST, false));
        k.set(a.px(m, 1), 1, 0, bottom(l.boardSlab));
        k.doorAt(a.px(m - 2, 1), 0, BuildingCatalogue.DOOR_FRONT);
        Room r = in.room(b.grow(-1), 2, 5);
        r.job(b.x1() - 1, b.z1() - 1, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 5), "farmer");
        r.anywhere(B("hay_block"));
        r.anywhere(Inside.barrel());
        r.anywhere(Inside.barrel());
        r.lamp();
    }

    /** Clay grain bins on stones with straw hats. */
    private void bins() {
        int w = k.w, d = k.d;
        int[][] at = w >= 9 ? new int[][]{{2, 2}, {6, 2}, {2, 6}, {6, 6}} : new int[][]{{3, 3}};
        for (int[] c : at) {
            int hgt = 3 + (int) (k.h(c[0], 0, c[1]) * 2);
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                boolean corner = x != 0 && z != 0;
                k.set(c[0] + x, 0, c[1] + z, corner ? l.stoneWall : Frame.AIR);
                if (corner) k.set(c[0] + x, 1, c[1] + z, top(l.infillSlab));
                for (int y = 1; y <= hgt; y++) if (!corner) k.set(c[0] + x, y, c[1] + z, x == 0 && z == 0 && y > 1 ? B("hay_block") : l.infill.at(c[0] + x, y, c[1] + z));
            }
            k.set(c[0], 0, c[1], l.p.rubble());
            k.set(c[0], hgt - 1, c[1] - 1, Kit.shutter(l.trap, Direction.NORTH));
            f.cone(c[0], c[1], 1.6, hgt + 1, 2, l.flat ? l.tile : l.tile);
        }
        k.job(w / 2, 0, d - 1, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 5), "farmer", w / 2, d - 2);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }
}
