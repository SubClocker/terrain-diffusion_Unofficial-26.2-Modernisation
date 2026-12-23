package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import com.github.xandergos.terraindiffusionmc.village.building.Mass.Plan;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Mass.water;

/**
 * Workshops with a room beside them: smithy, tannery, pottery. The plan comes from {@link Mass}, by the liking of the region and
 * the size of the plot: a shed in a hamlet, a yard with house and store in a town. What stands in it is the trade's.
 */
final class Trade {
    private final Mass m;
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;

    private Trade(Mass m) {
        this.m = m;
        this.k = m.k;
        this.sh = m.sh;
        this.f = m.f;
        this.l = m.l;
        this.in = m.in;
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Trade t = new Trade(new Mass(new Shell(new Kit(s, c))));
        switch (s.type()) {
            case TANNERY -> t.tannery();
            case POTTERY -> t.pottery();
            case BAKEHOUSE -> t.bakehouse();
            case WOODCUTTER_YARD -> t.woodcutter();
            default -> t.smithy();
        }
        t.m.yard.garden();
        t.k.flush();
    }

    /** Boards where the house would show a fine lattice; the house's own wall otherwise. */
    private Wall live() { return l.single == Wall.LATTICE ? Wall.BOARDS : l.single; }

    /** Walls beside a fire: stone, or the clay of dry countries. */
    private Wall hard() { return l.single == Wall.LIME || l.single == Wall.MUD ? l.single : Wall.STONE; }

    private boolean dry() { return l.t == Tradition.DESERT || l.t == Tradition.SAVANNA; }

    private int beds() { return k.s.type().beds(k.s.variant()); }

    private int size() { return k.w < 12 ? 5 : k.w < 15 ? 6 : 7; }

    /** Wall of the workshop seen from inside that best holds {@code n} cells of masonry: its face, and the middle cell. */
    private Face wall() { return m.shop.face(m.back); }

    // ================================================================================================= smithy

    /** Smithy: the forge at the closed side, the anvil before it, trough and grindstone within reach. */
    private void smithy() {
        Plan p = m.choose(300, Plan.PORCH, 0.8, Plan.GABLE, 1.3, Plan.HALL, 0.7);
        m.lay(p, live(), hard(), size(), m.height(307));
        Room r = m.floor(m.shop);
        Mass.Spot at0 = m.spot(m.shop, r, 1, 1, m.back);
        if (at0 != null) {
            forge(r, at0.a(), at0.i());
            r.put(at0.x(-3), at0.z(-3), facing(B("anvil"), at0.a().along));
        }
        boolean shed = beds() == 0;
        // the bench: always there, somewhere along the walls
        boolean done = false;
        for (Direction q : new Direction[]{m.back, m.back.getClockWise(), m.back.getCounterClockWise(), m.back.getOpposite()}) {
            int[] at = done ? null : r.wallSpot(q);
            if (at != null) done = r.job(at[0], at[1], B("smithing_table"), "toolsmith");
        }
        trough(r);
        r.anywhere(B("grindstone"));
        if (k.w > 12) { r.anywhere(Inside.barrel()); r.anywhere(B("blast_furnace")); }
        k.apart(98, () -> { r.anywhere(B("crafting_table")); r.anywhere(Inside.barrel()); r.anywhere(B("chest")); });
        m.lights(m.shop, r);
        if (m.housed()) k.apart(97, () -> m.live(beds(), !shed));
        int kind = (int) (k.roll(310) * 3);   // 0 tools, 1 a farrier, 2 arms and bells
        if (m.store != null) { Room s = m.floor(m.store); fuel(s, "coal_block"); s.anywhere(Inside.barrel()); m.lights(m.store, s); }
        if (m.porch != null) { Room s = m.floor(m.porch); if (kind == 1) shoeing(s); else s.anywhere(B("grindstone")); m.lights(m.porch, s); }
        if (m.court != null) {
            Room o = m.ground(m.court);
            if (kind == 1) shoeing(o); else if (kind == 2 && o.nx > 4) bell(o); else cart(o);
            fuel(o, "coal_block");
            trough(o);
        }
        Face s = front();
        sh.sign(s, m.along(s, Math.max(1, s.px(1, 0))), 3);
    }

    /** The face with the entrance: that of the room when it lies at the street, else the workshop's. */
    private Face front() { return (m.housed() && m.plan != Plan.GABLE && m.plan != Plan.HALL && m.plan != Plan.TALL ? m.room : m.shop).face(Direction.NORTH); }

    /** Masonry of ovens and forges. */
    private BlockState brick() { return B(dry() ? "mud_bricks" : l.t == Tradition.NORTH_COAST || l.t == Tradition.HIGHLAND ? Look.name(l.p.dressed()) : "bricks"); }

    private BlockState brickStair() { return dry() ? B("mud_brick_stairs") : l.t == Tradition.NORTH_COAST || l.t == Tradition.HIGHLAND ? l.p.dressedStairs() : B("brick_stairs"); }

    /** A masonry hearth at breast height under a hood, against wall {@code a} at cell {@code c}; its flue goes up through the roof. */
    private void forge(Room r, Face a, int c) {
        BlockState brick = brick(), hood = brickStair();
        boolean wide = k.w > 13 && k.roll(311) < 0.5;
        for (int j = -1; j <= (wide ? 2 : 1); j++) {
            int i = c + j;
            if (j == 2 && (i >= a.n - 1 || !r.fits(a.px(i, -1), a.pz(i, -1)))) continue;
            a.set(i, 0, -1, j == 0 ? brick : l.p.dressed());
            a.set(i, 1, -1, j == 0 || j == 2 ? B("campfire") : j < 0 ? facing(B("blast_furnace"), Direction.SOUTH) : B(dry() ? "mud_brick_wall" : "brick_wall"));
            a.set(i, 2, -1, j < 0 ? brick : stair(hood, Direction.NORTH, true));
            if (m.shop.high > 3 || j == 0) a.set(i, 3, -1, brick);
            r.take(a.px(i, -1), a.pz(i, -1));
            stoneBehind(a, i);
        }
        k.jobs++;
        for (int j = -1; j <= 1; j++) r.keep(a.px(c + j, -2), a.pz(c + j, -2));
        f.chimney(a.px(c, -1), a.pz(c, -1), 4, l, k.pick(1, 2, 2));
    }

    /** No window, no shutter and nothing that burns behind a fire. */
    private void stoneBehind(Face a, int i) { sh.solid(a.px(i, 0), a.pz(i, 0), a.out, 0, 3, l.stone.at(a.px(i, 0), 1, a.pz(i, 0))); }

    /** A heap of coal, clay or bark in a corner. */
    private void fuel(Room r, String block) {
        for (int i = 0; i < 2; i++) {
            Direction q = i == 0 ? m.back : Direction.SOUTH;
            int[] at = r.wallSpot(q);
            if (at == null) continue;
            Direction s = q.getClockWise();
            int n = 0;
            for (int j = 0; j < 3; j++) {
                int x = at[0] + s.getStepX() * j, z = at[1] + s.getStepZ() * j;
                if (r.put(x, z, B(block))) { n++; if (j == 1 && k.free(x, 1, z)) k.set(x, 1, z, B(block.equals("coal_block") ? "black_carpet" : block)); }
            }
            if (n > 0) return;
        }
    }

    /** Water within reach of the fire. */
    private void trough(Room r) {
        for (Direction q : Frame.SIDES) { int[] at = r.wallSpot(q); if (at != null && r.use(at[0], at[1], water(3))) return; }
    }

    /** Where horses are shod: two posts with a bar between them, the beast tied to it. */
    private void shoeing(Room r) {
        for (int x = r.x0 + 1; x < r.x0 + r.nx - 2; x++) for (int z = r.z0 + 1; z < r.z0 + r.nz - 1; z++) {
            if (!r.fits(x, z, x + 2, z) || !r.free(x + 1, z)) continue;
            r.put(x, z, l.fence);
            r.put(x + 2, z, l.fence);
            for (int j = 0; j < 3; j += 2) k.set(x + j, 1, z, l.fence);
            k.set(x + 1, 1, z, l.fence);
            r.keep(x + 1, z);
            k.animal(x + 1, 0, z + 1, dry() ? "donkey" : "horse");
            return;
        }
    }

    /** A bell just cast, hung in its frame to be tried. */
    private void bell(Room r) {
        for (int x = r.x0 + 1; x < r.x0 + r.nx - 3; x++) for (int z = r.z0 + 2; z < r.z0 + r.nz - 1; z++) {
            if (!r.fits(x, z, x + 2, z) || !r.free(x + 1, z)) continue;
            for (int j = 0; j < 3; j += 2) { r.put(x + j, z, l.fence); k.set(x + j, 1, z, l.fence); }
            for (int j = 0; j < 3; j++) k.set(x + j, 2, z, Frame.log(l.post, Direction.Axis.X));
            k.set(x + 1, 1, z, facing(B("bell"), Direction.NORTH).trySetValue(BlockStateProperties.BELL_ATTACHMENT, net.minecraft.world.level.block.state.properties.BellAttachType.CEILING));
            r.keep(x + 1, z);
            return;
        }
    }

    /** A two-wheeled cart left on its shafts. */
    private void cart(Room r) {
        for (int z = r.z0 + r.nz - 2; z > r.z0 + 1; z--) for (int x = r.x0 + 1; x < r.x0 + r.nx - 1; x++) {
            if (!r.fits(x - 1, z, x, z, x + 1, z, x, z + 1)) continue;
            r.take(x, z); r.take(x, z + 1); r.take(x - 1, z); r.take(x + 1, z);
            k.set(x, 0, z, Kit.top(l.boardSlab));
            k.set(x, 0, z + 1, Kit.top(l.boardSlab));
            for (int s = -1; s <= 1; s += 2) k.set(x + s, 0, z, Kit.shutter(B("spruce_trapdoor"), s < 0 ? Direction.WEST : Direction.EAST));
            if (r.fits(x, z - 1)) r.put(x, z - 1, l.fence);
            k.set(x, 1, z + 1, k.chance(0.5) ? Inside.barrel() : B("hay_block"));
            return;
        }
    }

    // ================================================================================================= tannery

    /** Tannery: vats in rows, hides on racks in the wind, bark in the store. */
    private void tannery() {
        Plan p = m.choose(300, Plan.HALL, 2, Plan.BAY, 1.2, Plan.TEE, 0.4, Plan.GABLE, 0.6);
        m.lay(p, live(), hard(), size(), m.height(307));
        Room r = m.floor(m.shop);
        Face a = wall();
        vats(r, a, k.w > 12 ? 8 : 6);
        r.anywhere(Inside.barrel());
        m.lights(m.shop, r);
        if (m.housed()) k.apart(97, () -> m.live(beds(), true));
        if (m.store != null) { Room s = m.floor(m.store); fuel(s, "podzol"); s.anywhere(Inside.barrel()); m.lights(m.store, s); }
        if (m.porch != null) { Room s = m.floor(m.porch); hides(s); m.lights(m.porch, s); }
        if (m.court != null) { Room o = m.ground(m.court); hides(o); hides(o); fuel(o, "podzol"); }
        else outside();
    }

    /** Vats two and two along the closed side with ways between them. */
    private void vats(Room r, Face a, int n) {
        String[] vat = {"water_cauldron", "water_cauldron", "cauldron"};
        boolean job = false;
        int done = 0;
        for (int o = -1; o >= -4 && done < n; o -= 2) for (int i = 1; i < a.n - 1 && done < n; i++) {
            if (i % 3 == 0) continue;
            int x = a.px(i, o), z = a.pz(i, o);
            BlockState v = B(vat[(i + o + 9) % 3]).trySetValue(BlockStateProperties.LEVEL_CAULDRON, 1 + (i & 1) * 2);
            if (!job && r.job(x, z, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3), "leatherworker")) { job = true; done++; continue; }
            if (r.use(x, z, v)) done++;
        }
    }

    /** A rack of poles with hides stretched on it. */
    private void hides(Room r) {
        for (int z = r.z0 + 1; z < r.z0 + r.nz; z++) for (int x = r.x0; x < r.x0 + r.nx - 3; x++) {
            if (!r.fits(x, z, x + 1, z, x + 2, z, x + 3, z)) continue;
            for (int j = 0; j < 4; j++) {
                r.take(x + j, z);
                if (j % 3 == 0) { k.set(x + j, 0, z, l.fence); k.set(x + j, 1, z, l.fence); }
                else { k.set(x + j, 1, z, l.fence); if (z > r.z0) { k.set(x + j, 0, z, l.fence); k.put(x + j, 1, z - 1, facing(B(k.chance(0.6) ? "brown_wall_banner" : "orange_wall_banner"), Direction.NORTH)); } }
            }
            for (int j = 1; j < 3; j++) { k.set(x + j, 0, z, Frame.AIR); k.set(x + j, 1, z, l.board); k.set(x + j, 0, z, l.fence); }
            return;
        }
    }

    /** Hides against the outer walls where no yard belongs to the house. */
    private void outside() {
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) {
            Face o = m.shop.face(q);
            if (m.shop.open.contains(q)) continue;
            for (int i = 1; i < o.n - 1; i++) if (i % 3 != 2 && m.outdoors(o.px(i, 1), o.pz(i, 1)) && Kit.full(o.at(i, 1, 0)) && Kit.full(o.at(i, 2, 0)) && o.plot(i, 1) && o.free(i, 1, 1)) o.put(i, 2, 1, facing(B(k.h(o.px(i, 0), 2, o.pz(i, 0)) < 0.6 ? "brown_wall_banner" : "orange_wall_banner"), Direction.NORTH));
        }
    }

    // ================================================================================================= pottery

    /** Pottery: the wheel by the light, wares on boards, the kiln at the closed side or in the yard. */
    private void pottery() {
        Plan p = m.choose(300, Plan.PORCH, 1.4, Plan.COURT, 1.3, Plan.TALL, 0.7);
        m.lay(p, live(), hard(), size(), m.height(307));
        Room r = m.floor(m.shop);
        Room o = m.court == null ? null : m.ground(m.court);
        if (o == null || !dome(o)) {
            Mass.Spot at = m.spot(m.shop, r, 1, 2, m.back);
            if (at != null) oven(r, at.a(), at.i(), false);
        }
        for (Direction q : new Direction[]{Direction.NORTH, m.back.getClockWise(), m.back.getCounterClockWise(), m.back}) {
            int[] at = r.wallSpot(q);
            if (at != null && r.job(at[0], at[1], facing(B("stonecutter"), q.getOpposite()), "mason")) break;
        }
        for (int i = 0; i < (k.w > 12 ? 5 : 3); i++) r.anywhere(B("decorated_pot"));
        r.anywhere(B("clay"));
        trough(r);
        m.lights(m.shop, r);
        if (m.housed()) k.apart(97, () -> m.live(beds(), true));
        for (Mass.Wing g : new Mass.Wing[]{m.store, m.porch}) if (g != null) {
            Room s = m.floor(g);
            for (int i = 0; i < 3; i++) s.anywhere(B("decorated_pot"));
            if (g == m.store) fuel(s, "clay");
            m.lights(g, s);
        }
        if (o != null) { fuel(o, "clay"); for (int i = 0; i < 3; i++) o.anywhere(B("decorated_pot")); }
        Face s = front();
        for (int i = 1; i < s.n - 1; i++) if (i % 3 == 1 && Kit.full(s.at(i, 0, 0)) && s.free(i, 0, 1) && !k.nearDoor(s.px(i, 1), s.pz(i, 1))) s.put(i, 0, 1, B("decorated_pot"));
    }

    // ================================================================================================= bakehouse

    /** Bakehouse: the village's oven under a shed, a bakery with its counter to the street, or an oven built out behind a house. */
    private void bakehouse() {
        Plan p = m.choose(300, Plan.GABLE, 1.3, Plan.PORCH, 1.2, Plan.HALL, 0.6, Plan.TALL, 0.9, Plan.COURT, 0.6);
        m.lay(p, live(), hard(), size() - (k.w < 11 ? 1 : 0), m.height(307));
        Room r = m.floor(m.shop);
        Room o = m.court == null ? null : m.ground(m.court);
        Mass.Spot at = m.spot(m.shop, r, 1, 2, m.back);
        if (at != null) oven(r, at.a(), at.i(), true); else if (o != null) dome(o);
        for (Direction q : new Direction[]{m.back.getClockWise(), m.back.getCounterClockWise(), m.back, m.back.getOpposite()}) {
            int[] c = r.wallSpot(q);
            if (c != null && r.job(c[0], c[1], B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 4), "farmer")) break;
        }
        if (k.w > 9) in.table(r);
        r.anywhere(Inside.barrel());
        r.anywhere(Inside.barrel());
        m.lights(m.shop, r);
        if (m.housed()) k.apart(97, () -> { Room q = m.live(beds(), false); q.anywhere(B("hay_block")); q.anywhere(Inside.barrel()); });
        if (m.store != null) { Room s = m.floor(m.store); s.anywhere(B("hay_block")); s.anywhere(Inside.barrel()); m.lights(m.store, s); }
        if (m.porch != null) { Room s = m.floor(m.porch); s.anywhere(Inside.barrel()); m.lights(m.porch, s); }
        if (o != null) { stack(o, 3); trough(o); }
        Face s = front();
        sh.sign(s, m.along(s, Math.max(1, s.px(1, 0))), 3);
    }

    // ================================================================================================= woodcutter

    private String wood() { return l.p.wood().equals("bamboo") ? "jungle" : l.p.wood(); }

    /** Woodcutter's yard: trunks and boards under a roof, the saw on its trestle in the open. */
    private void woodcutter() {
        Plan p = m.choose(300, Plan.COURT, 2.6, Plan.LEAN, 1.4, Plan.ELL, 1.6, Plan.TEE, 0.3, Plan.TALL, 0.4, Plan.HALL, 0.6);
        m.lay(p, live(), hard(), size(), m.height(307));
        Room r = m.floor(m.shop);
        Room o = m.court == null ? null : m.ground(m.court);
        boolean sawn = o != null && trestle(o);
        if (!sawn) sawn = trestle(r);
        stack(r, 4);
        stack(r, 3);
        boolean done = false;
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH}) {
            int[] c = r.wallSpot(q);
            if (!done && c != null) done = r.job(c[0], c[1], facing(B("fletching_table"), q.getOpposite()), "fletcher");
        }
        r.anywhere(facing(B("stonecutter"), Direction.NORTH));
        r.anywhere(Inside.barrel());
        m.lights(m.shop, r);
        if (m.housed()) k.apart(97, () -> m.live(beds(), true));
        if (m.store != null) { Room s = m.floor(m.store); stack(s, 3); s.anywhere(Inside.barrel()); m.lights(m.store, s); }
        if (m.porch != null) { Room s = m.floor(m.porch); stack(s, 3); m.lights(m.porch, s); }
        if (o != null) { stack(o, 4); cart(o); }
    }

    /** Trunks or boards laid up on each other along a wall. */
    private void stack(Room r, int n) {
        for (Direction q : new Direction[]{m.back, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
            int[] at = r.wallSpot(q);
            if (at == null) continue;
            Direction s = q.getClockWise();
            boolean boards = k.chance(0.4);
            int done = 0;
            for (int j = 0; j < n; j++) {
                int x = at[0] + s.getStepX() * j, z = at[1] + s.getStepZ() * j;
                BlockState b = boards ? B(wood() + "_planks") : Frame.log(B(wood() + "_log"), s.getAxis());
                if (!r.put(x, z, b)) break;
                done++;
                if (boards || j > 0 || n < 4) k.put(x, 1, z, boards ? bottom(B(wood() + "_slab")) : b);
            }
            if (done > 1) return;
        }
    }

    /** A trunk on two horses, half sawn. */
    private boolean trestle(Room r) {
        for (int z = r.z0 + 1; z < r.z0 + r.nz - 1; z++) for (int x = r.x0; x < r.x0 + r.nx - 2; x++) {
            if (!r.fits(x, z, x + 1, z, x + 2, z)) continue;
            for (int j = 0; j < 3; j++) {
                r.take(x + j, z);
                if (j != 1) k.set(x + j, 0, z, l.fence);
                k.set(x + j, 1, z, Frame.log(B("stripped_" + wood() + "_log"), Direction.Axis.X));
            }
            return true;
        }
        return false;
    }

    /** A brick oven against a wall, two deep, with its mouth to the room. */
    private void oven(Room r, Face a, int c, boolean bread) {
        BlockState brick = brick(), st = brickStair();
        for (int j = -1; j <= 1; j++) for (int o = -1; o >= -2; o--) {
            for (int y = 0; y < 3; y++) a.set(c + j, y, o, y == 2 && j != 0 ? stair(st, j < 0 ? Direction.EAST : Direction.WEST, false) : brick);
            r.take(a.px(c + j, o), a.pz(c + j, o));
            stoneBehind(a, c + j);
        }
        if (bread) a.set(c, 1, -2, facing(B("smoker"), Direction.SOUTH));
        else {
            a.set(c, 0, -2, B("campfire"));
            a.set(c, 1, -2, stair(st, Direction.NORTH, true));
        }
        a.set(c, 3, -1, brick);
        r.keep(a.px(c, -3), a.pz(c, -3));
        f.chimney(a.px(c, -1), a.pz(c, -1), 4, l, 2);
    }

    /** A round domed kiln standing free in the yard. */
    private boolean dome(Room r) {
        BlockState brick = brick();
        for (int z = r.z0 + r.nz - 3; z > r.z0 + 2; z--) for (int x = r.x0 + 2; x < r.x0 + r.nx - 2; x++) {
            boolean ok = true;
            for (int i = -1; ok && i <= 1; i++) for (int j = -1; j <= 1; j++) ok &= r.free(x + i, z + j);
            if (!ok || !r.free(x, z - 2)) continue;
            int[] all = new int[18];
            int n = 0;
            for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) { all[n++] = x + i; all[n++] = z + j; }
            if (!r.fits(all)) continue;
            for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
                r.take(x + i, z + j);
                boolean corner = i != 0 && j != 0;
                k.set(x + i, 0, z + j, brick);
                if (corner) k.set(x + i, 1, z + j, stair(brickStair(), i < 0 ? Direction.EAST : Direction.WEST, false));
                else { k.set(x + i, 1, z + j, brick); if (i != 0 || j != 0) k.set(x + i, 2, z + j, stair(brickStair(), i != 0 ? i < 0 ? Direction.EAST : Direction.WEST : j < 0 ? Direction.SOUTH : Direction.NORTH, false)); }
            }
            k.set(x, 2, z, brick);
            k.set(x, 3, z, B(dry() ? "mud_brick_wall" : "brick_wall"));
            k.set(x, 0, z - 1, B("campfire"));
            k.set(x, 1, z - 1, stair(brickStair(), Direction.SOUTH, true));
            r.keep(x, z - 2);
            return true;
        }
        return false;
    }
}
