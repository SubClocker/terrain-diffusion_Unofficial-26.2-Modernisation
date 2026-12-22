package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/** Rooms and what people keep in them: hall with hearth and table, chambers, kitchen, stores, byre. */
final class Inside {
    private final Kit k;
    private final Shell h;
    private final Look l;

    Inside(Shell h) {
        this.h = h;
        this.k = h.k;
        this.l = h.l;
    }

    static BlockState barrel() { return facing(B("barrel"), Direction.UP); }

    /** A room whose cells before the doors stay open; {@code keep}: more cells {x, z} that must stay open. */
    Room room(Box b, int y, int ceiling, int[]... keep) {
        Room r = new Room(k, b, y, ceiling);
        for (int[] d : k.doors) {
            if (d[1] != y) continue;
            for (Direction q : Frame.SIDES) if (Direction.from2DDataValue(d[3]).getAxis() == q.getAxis()) r.keep(d[0] + q.getStepX(), d[2] + q.getStepZ());
        }
        for (int[] c : keep) if (c != null) r.keep(c[0], c[1]);
        return r;
    }

    /** Splits a room by a board wall at x (or z) with a door in it. */
    void partition(Box in, boolean acrossX, int at, int doorAt, int y0, int y1) {
        for (int c = acrossX ? in.z0() : in.x0(); c <= (acrossX ? in.z1() : in.x1()); c++)
            for (int y = y0; y < y1; y++) k.set(acrossX ? at : c, y, acrossX ? c : at, l.t == Tradition.STEPPE || l.t == Tradition.DESERT || l.t == Tradition.SAVANNA ? l.infill.at(c, y, at) : l.board);
        Frame.Face w = h.f.new Face(acrossX ? at : doorAt, acrossX ? doorAt : at, 1, acrossX ? Direction.EAST : Direction.SOUTH);
        h.f.door(w, 0, y0, l.door, false);
    }

    /**
     * An open hearth on a wall ({@code out} = towards it) with a hood; the chimney goes up through the roof. In hot countries
     * a closed clay oven. {@code top}: first row above the ceiling's wall line, where the chimney starts. The fire burns on a stone
     * hearth before a wall of stone or brick without a window, nothing that burns touches it.
     */
    void hearth(Room r, int x, int z, Direction out, int top) { hearth(r, x, z, out, top, true); }

    /** Fires a hearth may have at most. */
    int most = 3;

    /** @param own whether it has a chimney of its own; otherwise it burns under one that is already there */
    void hearth(Room r, int x, int z, Direction out, int top, boolean own) {
        if (!r.fits(x, z)) return;
        String s = l.t == Tradition.STEPPE ? "smooth_quartz" : Look.name(l.chimney.at(x, 0, z));
        BlockState brick = B(s), hood = B(s.equals("smooth_quartz") ? "smooth_quartz_stairs" : s.endsWith("bricks") ? s.substring(0, s.length() - 1) + "_stairs" : s + "_stairs");
        Direction a = out.getClockWise();
        for (int i = -1; i <= 1; i++) for (int j = 0; j < 2; j++) {
            int xx = x + a.getStepX() * i - out.getStepX() * j, zz = z + a.getStepZ() * i - out.getStepZ() * j;
            if (r.has(xx, zz) && Kit.full(k.at(xx, r.y - 1, zz))) k.set(xx, r.y - 1, zz, l.hearth.at(xx, r.y - 1, zz));
        }
        r.keep(x - out.getStepX(), z - out.getStepZ());   // nobody sits in the fire
        int lo = 0, hi = 0;
        if (l.smoke) {
            fire(r, x, z, out, top, brick, hood);
            // a wider fireplace for a large room where winters are cold, its fires side by side under one hood
            int room = r.nx * r.nz * (r.ceiling - r.y), more = Math.min(most - 1, room > l.fires[1] ? 2 : room > l.fires[0] ? 1 : 0);
            for (int o : new int[]{1, -1, 2, -2}) {
                int xx = x + a.getStepX() * o, zz = z + a.getStepZ() * o;
                if (more == 0 || o != lo - 1 && o != hi + 1 || !r.fits(xx, zz) || r.has(xx + out.getStepX(), zz + out.getStepZ())) continue;
                fire(r, xx, zz, out, r.ceiling, brick, hood);
                if (o > 0) hi = o; else lo = o;
                more--;
                r.keep(xx - out.getStepX(), zz - out.getStepZ());
                if (Kit.full(k.at(xx, r.y - 1, zz))) k.set(xx, r.y - 1, zz, l.hearth.at(xx, r.y - 1, zz));
            }
        } else {
            h.solid(x + out.getStepX(), z + out.getStepZ(), out, r.y, top, brick);
            k.set(x, r.y, z, facing(B("furnace"), out.getOpposite()));
            k.set(x, r.y + 1, z, brick);
            r.take(x, z);
            k.mark(BuildingCatalogue.PLACE_HEARTH, x, r.y, z);
        }
        if (l.smoke && own) h.f.chimney(x, z, Math.max(top, r.y + 3), l, l.pitch == 2 || k.s.type().height < 5 ? 1 : 2);
        for (int o : new int[]{lo - 1, hi + 1}) {
            int xx = x + a.getStepX() * o, zz = z + a.getStepZ() * o;
            if (r.fits(xx, zz)) r.put(xx, zz, o < 0 && l.smoke ? facing(B("furnace"), out.getOpposite()) : barrel());
        }
    }

    /** One fire on the floor by a wall, stone behind it and a hood over it up to row {@code top}. */
    private void fire(Room r, int x, int z, Direction out, int top, BlockState brick, BlockState hood) {
        h.solid(x + out.getStepX(), z + out.getStepZ(), out, r.y, top, brick);
        k.set(x, r.y, z, B("campfire").trySetValue(BlockStateProperties.LIT, l.lit));
        if (r.ceiling - r.y > 2) k.set(x, r.y + 2, z, hood.isAir() ? brick : stair(hood, out, true));
        for (int y = r.y + 3; y < top; y++) k.set(x, y, z, brick);
        r.take(x, z);
        k.mark(BuildingCatalogue.PLACE_HEARTH, x, r.y, z);
    }

    /** A table with a bench or two, somewhere in the free floor. */
    boolean table(Room r) {
        for (int i = 0; i < 12; i++) {
            int x = r.x0 + k.r.nextInt(r.nx), z = r.z0 + k.r.nextInt(r.nz);
            Direction d = k.chance(0.5) ? Direction.EAST : Direction.SOUTH;
            int ax = x - d.getStepX(), az = z - d.getStepZ(), bx = x + d.getStepX(), bz = z + d.getStepZ();
            if (!r.fits(x, z, ax, az)) continue;
            r.put(x, z, l.fence);
            r.on(x, z, l.plate);
            r.put(ax, az, stair(l.boardStair, d.getOpposite(), false));
            if (r.fits(bx, bz)) r.put(bx, bz, stair(l.boardStair, d, false));
            return true;
        }
        return false;
    }

    /** Living room: bench along the front where windows are, table, stores, a rug, lamps. */
    void hall(Room r, boolean bench) { k.apart(part(r), () -> livingRoom(r, bench)); }

    /** Every room is furnished with dice of its own, so that what wealth adds to one never moves the bed in another. */
    private static int part(Room r) { return 1000 + (r.y + 8) * 4096 + (r.x0 & 63) * 64 + (r.z0 & 63); }

    /**
     * One or two things on the walls: a shelf above head height, a woven hanging, a candle or a pot on the chest, a hook with tools
     * above the workbench; one in a poor house, two in a rich one.
     */
    private void walls(Room r, boolean work) {
        if (l.repair == 0) return;
        int n = l.wealth == 2 || l.wealth == 1 && k.chance(0.5) ? 2 : 1, o = k.r.nextInt(4), first = k.r.nextInt(4);
        for (int i = 0, done = 0; i < 4 && done < n; i++) {
            Direction q = Frame.SIDES[(o + i) & 3];
            int kind = (first + i) & 3;
            java.util.List<int[]> free = new java.util.ArrayList<>(), over = new java.util.ArrayList<>();
            for (int x = r.x0; x < r.x0 + r.nx; x++) for (int z = r.z0; z < r.z0 + r.nz; z++) {
                int wx = x + q.getStepX(), wz = z + q.getStepZ();
                if (r.has(wx, wz) || k.free(x, r.ceiling, z) || !k.free(x, r.y + 1, z) || !k.free(x, r.y + 2, z) || !Kit.full(k.at(wx, r.y + 1, wz)) || !Kit.full(k.at(wx, r.y + 2, wz)) && r.y + 2 < r.ceiling) continue;
                if (r.free(x, z)) free.add(new int[]{x, z});
                else if (!k.free(x, r.y, z) && Kit.full(k.at(x, r.y, z))) over.add(new int[]{x, z});
            }
            boolean high = r.ceiling - r.y > 3;
            java.util.List<int[]> c = kind == 0 && high ? free.isEmpty() ? over : free : kind == 1 && l.wealth > 0 ? free : over;
            if (c.isEmpty()) continue;
            int[] at = c.get(k.r.nextInt(c.size()));
            Direction in = q.getOpposite();
            if (kind == 0 && high) k.set(at[0], r.y + 2, at[1], facing(B(shelfWood() + "_shelf"), in));
            else if (kind == 1 && l.wealth > 0) k.set(at[0], r.y + 2, at[1], facing(B(l.cloth + "_wall_banner"), in));
            else if (kind == 2 || work) k.set(at[0], r.y + 1, at[1], facing(B("tripwire_hook"), in));
            else k.set(at[0], r.y + 1, at[1], k.chance(0.5) ? k.flowerPot() : B("candle").trySetValue(BlockStateProperties.CANDLES, k.ri(1, 3)).trySetValue(BlockStateProperties.LIT, true));
            done++;
        }
    }

    private String shelfWood() { return l.boardWood; }

    private void livingRoom(Room r, boolean bench) {
        if (l.repair == 0) {   // left empty but for what nobody wanted
            r.anywhere(barrel());
            lamps(r);
            return;
        }
        if (bench) for (int x = r.x0; x < r.x0 + r.nx; x++) if (r.free(x, r.z0)) r.put(x, r.z0, stair(l.boardStair, Direction.NORTH, false));
        table(r);
        r.anywhere(B("crafting_table"));
        r.anywhere(barrel());
        if (l.wealth > 0) r.anywhere(B(k.pick("bookshelf", "chiseled_bookshelf", "loom", "chest")));
        r.anywhere(k.chance(0.5) ? B("decorated_pot") : barrel());
        if (l.wealth > 0 || k.chance(0.4)) r.rug(B(l.cloth + "_carpet"), Math.min(r.nx, r.nz) > 5 ? 2 : 1);
        lamps(r);
        walls(r, false);
    }

    /** Sleeping room: beds, a chest; returns how many beds found room. */
    int chamber(Room r, int beds) {
        int n = r.beds(beds);
        k.apart(part(r), () -> {
            if (l.repair == 0) { lamps(r); return; }
            r.anywhere(B("chest"));
            if (r.nx * r.nz > 11) r.anywhere(barrel());
            if (r.nx > 2 && r.nz > 3 && l.wealth > 0) r.rug(B(l.cloth + "_carpet"), 1);
            lamps(r);
            walls(r, false);
        });
        return n;
    }

    /** Common room of a tavern: a bar with casks along the back, tables with stools, a stove or oven with someone at it. */
    void taproom(Room r) {
        Direction side = k.chance(0.5) ? Direction.EAST : Direction.WEST;
        int[] c = r.wallSpot(side);
        if (c == null) c = r.wallSpot(side.getOpposite());
        if (c != null) r.job(c[0], c[1], facing(B("smoker"), r.has(c[0] + 1, c[1]) ? Direction.EAST : Direction.WEST), "butcher");
        for (int i = 0; i < 3; i++) if (r.against(Direction.SOUTH, facing(B("barrel"), Direction.NORTH)) && i == 0) k.chance(0.5);
        int n = Math.max(2, r.nx * r.nz / 16);
        for (int i = 0; i < n; i++) table(r);
        r.anywhere(B("brewing_stand"));
        r.anywhere(barrel());
        lamps(r);
        k.apart(part(r), () -> walls(r, false));
    }

    /** Stores, tools, a churn: ground floors under a living floor. */
    void stores(Room r) {
        r.anywhere(barrel());
        r.anywhere(B("chest"));
        r.anywhere(barrel());
        r.anywhere(B(k.pick("loom", "composter", "crafting_table", "decorated_pot")));
        if (r.nx * r.nz > 25) { r.anywhere(B("hay_block")); r.anywhere(barrel()); }
        lamps(r);
        k.apart(part(r), () -> walls(r, true));
    }

    void kitchen(Room r) {
        r.anywhere(B("smoker"));
        r.anywhere(barrel());
        r.anywhere(B("crafting_table"));
        r.anywhere(B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        lamps(r);
        k.apart(part(r), () -> walls(r, false));
    }

    /** The animals' end of a room: hay in the corner (x, z), water, a beast. */
    void byre(Room r, int x, int z, String... beasts) {
        int sx = x == r.x0 ? 1 : -1, sz = z == r.z0 ? 1 : -1;
        if (r.put(x, z, B("hay_block"))) r.on(x, z, B("hay_block"));
        r.put(x + sx, z, B("hay_block"));
        r.put(x, z + sz, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        if (beasts.length > 0 && r.has(x + 2 * sx, z + sz) && k.free(x + 2 * sx, r.y, z + sz)) k.animal(x + 2 * sx, r.y, z + sz, k.pick(beasts));
    }

    /** Enough lamps under the ceiling that no corner is dark. */
    void lamps(Room r) {
        int mx = Math.max(1, (r.nx + 5) / 8), mz = Math.max(1, (r.nz + 5) / 8);
        for (int i = 0; i < mx; i++) for (int j = 0; j < mz; j++) r.lamp(r.x0 + (2 * i + 1) * r.nx / (2 * mx), r.z0 + (2 * j + 1) * r.nz / (2 * mz));
    }
}
