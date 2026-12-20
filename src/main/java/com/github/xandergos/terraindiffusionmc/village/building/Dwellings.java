package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BellAttachType;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.axis;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * Houses and the large timber buildings: cottages and longhouses, two-storey houses with a stone ground floor,
 * farmhouses, the tavern and the village hall. One parametric house drives them all: storeys, wall height, stone or
 * timber ground floor, proud frame posts, gabled / hipped / flat slab roof with a 1-block overhang, exterior or inner
 * chimney, door to the street, windows with shutters and flower boxes, furnished rooms, clutter outside.
 */
final class Dwellings {
    private Dwellings() {
    }

    static void register() {
        BuildingCatalogue.register(BuildingType.HOUSE, (s, c) -> house(new Kit(s, c), Kind.HOUSE));
        BuildingCatalogue.register(BuildingType.HOUSE_TALL, (s, c) -> house(new Kit(s, c), Kind.TALL));
        BuildingCatalogue.register(BuildingType.FARMHOUSE, (s, c) -> house(new Kit(s, c), Kind.FARM));
        BuildingCatalogue.register(BuildingType.TAVERN, (s, c) -> house(new Kit(s, c), Kind.TAVERN));
        BuildingCatalogue.register(BuildingType.VILLAGE_HALL, (s, c) -> hall(new Kit(s, c)));
    }

    enum Kind { HOUSE, TALL, FARM, TAVERN }

    /** What a house was drawn with (for the rooms and the outside). */
    static final class Shell {
        int bx0, bz0, bx1, bz1, h1, h2, roofBase, doorX, shape;
        boolean two, stoneGround;
    }

    static void house(Kit k, Kind kind) {
        int w = k.w, d = k.d;
        Shell sh = new Shell();
        sh.bx0 = 1; sh.bz0 = 1; sh.bx1 = w - 2; sh.bz1 = d - 2;
        int beds = k.s.type().beds(k.s.variant());
        sh.two = kind == Kind.TALL || kind == Kind.TAVERN || kind == Kind.FARM && k.chance(0.4)
                || kind == Kind.HOUSE && k.s.variant() >= 2 && k.s.settlementSize() >= 20 && k.chance(0.2);
        if (sh.bz1 - sh.bz0 - 1 < 5) sh.two = false;   // no room for the stair
        sh.stoneGround = kind == Kind.TALL || kind == Kind.TAVERN && k.chance(0.7) || k.chance(sh.two ? 0.5 : 0.15);
        sh.h1 = sh.two ? 3 : (w >= 11 && k.chance(0.6) ? 5 : 4);
        sh.h2 = sh.two ? 3 : 0;
        int wallTop = sh.two ? sh.h1 + sh.h2 : sh.h1 - 1;
        sh.roofBase = wallTop + 1;
        Kit.Style st = k.st;
        int bay = k.chance(0.5) ? 3 : 4;
        // ---- floor and foundation course
        k.floor(sh.bx0, sh.bz0, sh.bx1, sh.bz1, -1, st.base);
        k.floor(sh.bx0 + 1, sh.bz0 + 1, sh.bx1 - 1, sh.bz1 - 1, -1, st.floor);
        // ---- ground storey
        int g1 = sh.h1 - 1;
        if (sh.stoneGround) {
            k.masonryWalls(sh.bx0, sh.bz0, sh.bx1, sh.bz1, 0, g1, st.base, sh.two ? null : st.post);
        } else {
            k.walls(sh.bx0, sh.bz0, sh.bx1, sh.bz1, 0, g1, st.infill, st.post, bay);
            if (k.chance(0.45)) {   // a stone plinth course under the timber
                for (int x = sh.bx0 + 1; x < sh.bx1; x++) { k.set(x, 0, sh.bz0, k.weathered(x, 0, sh.bz0, st.base, 0)); k.set(x, 0, sh.bz1, k.weathered(x, 0, sh.bz1, st.base, 0)); }
                for (int z = sh.bz0 + 1; z < sh.bz1; z++) { k.set(sh.bx0, 0, z, k.weathered(sh.bx0, 0, z, st.base, 0)); k.set(sh.bx1, 0, z, k.weathered(sh.bx1, 0, z, st.base, 0)); }
                k.walls(sh.bx0, sh.bz0, sh.bx1, sh.bz1, 0, g1, Blocks.AIR.defaultBlockState(), st.post, bay); // posts again over the plinth
                rePlinth(k, sh, st, bay, g1);
            }
            if (!sh.two) k.beams(sh.bx0, sh.bz0, sh.bx1, sh.bz1, g1, st.beam);
            k.proudPosts(sh.bx0, sh.bz0, sh.bx1, sh.bz1, 0, g1, st.post, bay);
        }
        // ---- upper storey
        if (sh.two) {
            k.beams(sh.bx0, sh.bz0, sh.bx1, sh.bz1, sh.h1, st.beam);
            k.set(sh.bx0, sh.h1, sh.bz0, st.post); k.set(sh.bx1, sh.h1, sh.bz0, st.post); k.set(sh.bx0, sh.h1, sh.bz1, st.post); k.set(sh.bx1, sh.h1, sh.bz1, st.post);
            k.floor(sh.bx0 + 1, sh.bz0 + 1, sh.bx1 - 1, sh.bz1 - 1, sh.h1, st.floorUpper);
            k.walls(sh.bx0, sh.bz0, sh.bx1, sh.bz1, sh.h1 + 1, sh.h1 + sh.h2, st.infillUpper, st.post, bay);
            k.beams(sh.bx0, sh.bz0, sh.bx1, sh.bz1, sh.h1 + sh.h2, st.beam);
            k.proudPosts(sh.bx0, sh.bz0, sh.bx1, sh.bz1, sh.h1 + 1, sh.h1 + sh.h2, st.post, bay);
            if (sh.stoneGround) {   // corbels under the proud posts of the timber storey
                for (int x = sh.bx0 + 1; x < sh.bx1; x++) if (Kit.isPost(x - sh.bx0, sh.bx1 - sh.bx0, bay)) {
                    k.set(x, sh.h1, sh.bz0 - 1, stair(st.baseStair, Direction.SOUTH, true)); k.set(x, sh.h1, sh.bz1 + 1, stair(st.baseStair, Direction.NORTH, true)); }
                for (int z = sh.bz0 + 1; z < sh.bz1; z++) if (Kit.isPost(z - sh.bz0, sh.bz1 - sh.bz0, bay)) {
                    k.set(sh.bx0 - 1, sh.h1, z, stair(st.baseStair, Direction.EAST, true)); k.set(sh.bx1 + 1, sh.h1, z, stair(st.baseStair, Direction.WEST, true)); }
            }
        }
        // ---- roof
        if (st.flat) {
            k.roof(sh.bx0, sh.bz0, sh.bx1, sh.bz1, sh.roofBase, Kit.FLAT, 2, st.roof);
            for (int x = sh.bx0; x <= sh.bx1; x++) { k.set(x, sh.roofBase, sh.bz0, st.infill); k.set(x, sh.roofBase, sh.bz1, st.infill); }
            for (int z = sh.bz0; z <= sh.bz1; z++) { k.set(sh.bx0, sh.roofBase, z, st.infill); k.set(sh.bx1, sh.roofBase, z, st.infill); }
            for (int x = sh.bx0 + 1; x < sh.bx1; x += 2) { k.set(x, wallTop, 0, axis(st.post, Direction.Axis.Z)); k.set(x, wallTop, d - 1, axis(st.post, Direction.Axis.Z)); }   // vigas
            sh.shape = Kit.FLAT;
        } else {
            int shape = st.shape == Kit.HIP ? Kit.HIP : (w > d + 1 ? Kit.GABLE_X : d > w + 1 ? Kit.GABLE_Z : k.chance(0.6) ? Kit.GABLE_X : Kit.GABLE_Z);
            if (shape == Kit.GABLE_Z && w > 11) shape = Kit.GABLE_X;
            sh.shape = shape;
            k.roof(0, 0, w - 1, d - 1, sh.roofBase, shape, st.pitch2, st.roof);
            k.gables(sh.bx0, sh.bz0, sh.bx1, sh.bz1, sh.roofBase, sh.two ? st.infillUpper : st.infill, st.infillSlab);
            // a gable post at the apex of timber gables
            if (!sh.stoneGround || sh.two) gablePosts(k, sh, st);
        }
        // ---- door
        sh.doorX = doorX(k, sh.bx0, sh.bx1, bay);
        k.door(sh.doorX, 0, sh.bz0, Direction.NORTH, st.door);
        k.air(sh.doorX, 0, 0, sh.doorX, 1, 0);
        if (kind == Kind.TAVERN && sh.doorX + 1 < sh.bx1 && !Kit.isPost(sh.doorX + 1 - sh.bx0, sh.bx1 - sh.bx0, bay)) {
            // double doors on the tavern
            BlockState dd = st.door.trySetValue(BlockStateProperties.DOOR_HINGE, net.minecraft.world.level.block.state.properties.DoorHingeSide.RIGHT);
            k.door(sh.doorX + 1, 0, sh.bz0, Direction.NORTH, dd);
            k.air(sh.doorX + 1, 0, 0, sh.doorX + 1, 1, 0);
        }
        // ---- windows
        boolean shutters = k.chance(0.6), boxes = k.chance(0.55);
        windows(k, sh, bay, 1, sh.stoneGround && sh.two ? 1 : (sh.h1 >= 4 ? 2 : 1), shutters && !sh.stoneGround, boxes);
        if (sh.two) windows(k, sh, bay, sh.h1 + 2, 1, shutters, boxes && k.chance(0.7));
        // ---- chimney
        boolean chim = kind == Kind.TAVERN || kind == Kind.TALL || k.chance(k.p.cold() ? 0.85 : 0.55);
        int[] hearth = chim ? chimney(k, sh) : null;
        // ---- the stair of two-storey houses
        List<int[]> keepG = new ArrayList<>(), keepU = new ArrayList<>();
        keepG.add(new int[]{sh.doorX, sh.bz0 + 1});
        if (kind == Kind.TAVERN) keepG.add(new int[]{sh.doorX + 1, sh.bz0 + 1});
        if (hearth != null) keepG.add(new int[]{hearth[0], hearth[1], 0});
        if (sh.two) {
            int sx = sh.doorX > (sh.bx0 + sh.bx1) / 2 ? sh.bx0 + 1 : sh.bx1 - 1;
            int z0 = sh.bz1 - 1;
            // h1 + 1 steps: the last one lies in the upper floor, so every step is half a block (walkable by villagers)
            for (int i = 0; i <= sh.h1; i++) {
                int z = z0 - i;
                k.set(sx, i, z, stair(st.woodStair, Direction.NORTH, false));
                for (int y = 0; y < i; y++) k.set(sx, y, z, st.floorUpper);
                keepG.add(new int[]{sx, z, 0});
                for (int y = i + 1; y <= i + 2; y++) k.set(sx, y, z, Blocks.AIR.defaultBlockState());   // headroom
                keepU.add(new int[]{sx, z, 0});
            }
            k.set(sx, sh.h1, z0, st.floorUpper);
            keepG.add(new int[]{sx, z0 - sh.h1 - 1, 0});
            keepU.add(new int[]{sx, z0 - sh.h1 - 1});
            // the way onto the bottom step (from the side: the back wall is behind it) stays clear
            keepG.add(new int[]{sx == sh.bx0 + 1 ? sx + 1 : sx - 1, z0, 0});
            int rx = sx == sh.bx0 + 1 ? sx + 1 : sx - 1;
            for (int z = z0 - 2; z <= z0 - 1; z++) { k.set(rx, sh.h1 + 1, z, st.fence); keepU.add(new int[]{rx, z, 0}); }
        }
        // ---- rooms
        int ix0 = sh.bx0 + 1, iz0 = sh.bz0 + 1, ix1 = sh.bx1 - 1, iz1 = sh.bz1 - 1;
        int bedsG = sh.two ? (kind == Kind.TAVERN ? 0 : Math.min(1, beds)) : beds;
        int bedsU = beds - bedsG;
        int ceilG = sh.two ? sh.h1 : Integer.MAX_VALUE;
        if (kind == Kind.TAVERN) taproom(k, sh, ix0, iz0, ix1, iz1, keepG);
        else if (!sh.two && ix1 - ix0 >= 8) {
            // longhouse: living end and byre/store end, a partition with a door
            int want = ix0 + (ix1 - ix0) / 2 + 1, px = want;
            for (int c = ix0 + 3, best = Integer.MAX_VALUE; c <= ix1 - 2; c++)
                if (Math.abs(c - sh.doorX) >= 2 && Math.abs(c - want) < best) { best = Math.abs(c - want); px = c; }
            for (int y = 0; y < sh.h1; y++) for (int z = iz0; z <= iz1; z++) k.set(px, y, z, st.infill);
            k.door(px, 0, (iz0 + iz1) / 2, Direction.EAST, st.door);
            keepG.add(new int[]{px - 1, (iz0 + iz1) / 2});
            List<int[]> keepB = new ArrayList<>(keepG);
            keepB.add(new int[]{px + 1, (iz0 + iz1) / 2});
            k.furnish(ix0, iz0, px - 1, iz1, 0, bedsG, keepG, ceilG, true);
            byre(k, px + 1, iz0, ix1, iz1, keepB);
            torches(k, ix0, iz0, px - 1, iz1, 1);
        } else {
            k.furnish(ix0, iz0, ix1, iz1, 0, bedsG, keepG, ceilG, k.chance(0.6));
            if (!sh.two) torches(k, ix0, iz0, ix1, iz1, 1);
        }
        if (sh.two) {
            int y = sh.h1 + 1;
            if (kind == Kind.TAVERN) {
                // guest rooms: a partition across the middle with a door
                int pz = (iz0 + iz1) / 2;
                k.furnish(ix0, iz0, ix1, iz1, y, bedsU, keepU, Integer.MAX_VALUE, true);
            } else k.furnish(ix0, iz0, ix1, iz1, y, bedsU, keepU, Integer.MAX_VALUE, k.chance(0.5));
            torches(k, ix0, iz0, ix1, iz1, y + 1);
        }
        // ---- jobs
        switch (kind) {
            case FARM -> { int[] f = outsideSpot(k, sh); if (f != null) k.job(f[0], 0, f[1], B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 3), "farmer", f[0], f[1]); }
            case TAVERN -> { }
            default -> {
                if (k.chance(0.35)) {
                    int[] f = freeInside(k, ix0, iz0, ix1, iz1);
                    if (f != null) {
                        String[][] jobs = {{"loom", "shepherd"}, {"fletching_table", "fletcher"}, {"smoker", "butcher"}, {"barrel", "fisherman"},
                                {"cartography_table", "cartographer"}, {"lectern", "librarian"}, {"composter", "farmer"}, {"stonecutter", "mason"}};
                        String[] j = jobs[k.r.nextInt(jobs.length)];
                        k.job(f[0], 0, f[1], facing(B(j[0]), Direction.NORTH), j[1], f[0], f[1]);
                    }
                }
            }
        }
        // ---- outside: lantern by the door, bench, clutter, laundry, tavern sign
        doorLamp(k, sh);
        if (kind == Kind.TAVERN) tavernSign(k, sh);
        k.yardClutter(sh.bx0, sh.bz0, sh.bx1, sh.bz1, kind == Kind.FARM ? 0.4 : 0.28);
        if (kind == Kind.FARM) for (int i = 0; i < 2; i++) { int[] f = outsideSpot(k, sh); if (f != null) k.set(f[0], 0, f[1], B("hay_block")); }
        if (k.chance(0.3)) k.laundry(sh.bx0, sh.bx1, d - 1);
        k.flush();
    }

    private static void rePlinth(Kit k, Shell sh, Kit.Style st, int bay, int g1) {
        // walls() above re-drew the posts over the plinth; restore the infill above the plinth course
        for (int y = 1; y <= g1; y++) {
            for (int x = sh.bx0 + 1; x < sh.bx1; x++) if (!Kit.isPost(x - sh.bx0, sh.bx1 - sh.bx0, bay)) { k.set(x, y, sh.bz0, st.infill); k.set(x, y, sh.bz1, st.infill); }
            for (int z = sh.bz0 + 1; z < sh.bz1; z++) if (!Kit.isPost(z - sh.bz0, sh.bz1 - sh.bz0, bay)) { k.set(sh.bx0, y, z, st.infill); k.set(sh.bx1, y, z, st.infill); }
        }
        for (int x = sh.bx0 + 1; x < sh.bx1; x++) if (!Kit.isPost(x - sh.bx0, sh.bx1 - sh.bx0, bay)) { k.set(x, 0, sh.bz0, k.weathered(x, 0, sh.bz0, st.base, 0)); k.set(x, 0, sh.bz1, k.weathered(x, 0, sh.bz1, st.base, 0)); }
        for (int z = sh.bz0 + 1; z < sh.bz1; z++) if (!Kit.isPost(z - sh.bz0, sh.bz1 - sh.bz0, bay)) { k.set(sh.bx0, 0, z, k.weathered(sh.bx0, 0, z, st.base, 0)); k.set(sh.bx1, 0, z, k.weathered(sh.bx1, 0, z, st.base, 0)); }
    }

    /** A vertical post up the middle of each timber gable (king post). */
    private static void gablePosts(Kit k, Shell sh, Kit.Style st) {
        if (sh.shape == Kit.GABLE_X) {
            int zm = (sh.bz0 + sh.bz1) / 2;
            for (int x : new int[]{sh.bx0, sh.bx1})
                for (int y = sh.roofBase; y <= k.roofUnderY(x, zm); y++) if (!k.free(x, y, zm) && Kit.full(k.at(x, y, zm))) k.set(x, y, zm, st.post);
        } else if (sh.shape == Kit.GABLE_Z) {
            int xm = (sh.bx0 + sh.bx1) / 2;
            for (int z : new int[]{sh.bz0, sh.bz1})
                for (int y = sh.roofBase; y <= k.roofUnderY(xm, z); y++) if (!k.free(xm, y, z) && Kit.full(k.at(xm, y, z))) k.set(xm, y, z, st.post);
        }
    }

    /** Door column on the front wall: near the middle, never on a post. */
    static int doorX(Kit k, int x0, int x1, int bay) {
        int mid = (x0 + x1) / 2 + (k.chance(0.5) ? 0 : k.ri(-1, 1));
        for (int dx = 0; dx <= x1 - x0; dx++)
            for (int sg = -1; sg <= 1; sg += 2) {
                int x = mid + dx * sg;
                if (x > x0 && x < x1 && !Kit.isPost(x - x0, x1 - x0, bay) && x - 1 > x0 - 1) return x;
            }
        return (x0 + x1) / 2;
    }

    /** Windows in the middle of each wall panel at height y. */
    static void windows(Kit k, Shell sh, int bay, int y, int hgt, boolean shutters, boolean boxes) {
        for (int side = 0; side < 4; side++) {
            boolean alongX = side == 0 || side == 2;
            int a0 = alongX ? sh.bx0 : sh.bz0, a1 = alongX ? sh.bx1 : sh.bz1;
            int fixed = switch (side) { case 0 -> sh.bz0; case 2 -> sh.bz1; case 1 -> sh.bx1; default -> sh.bx0; };
            Direction out = switch (side) { case 0 -> Direction.NORTH; case 2 -> Direction.SOUTH; case 1 -> Direction.EAST; default -> Direction.WEST; };
            // panels between posts
            int start = a0;
            for (int a = a0 + 1; a <= a1; a++) {
                boolean post = Kit.isPost(a - a0, a1 - a0, bay) || a == a1;
                if (!post) continue;
                int lo = start + 1, hi = a - 1;
                start = a;
                if (hi < lo) continue;
                int m = (lo + hi) / 2;
                if (side == 0 && y <= 1 && Math.abs(m - sh.doorX) <= 1) {
                    // beside the door: put it in the other half of the panel or skip
                    m = sh.doorX - m >= 0 ? sh.doorX - 2 : sh.doorX + 2;
                    if (m < lo || m > hi) continue;
                }
                if (side == 2 && k.chance(0.35)) continue;
                if (side != 0 && k.chance(0.2)) continue;
                int x = alongX ? m : fixed, z = alongX ? fixed : m;
                if (!k.drawn(x, y, z) || k.at(x, y, z).is(Blocks.AIR)) continue;
                boolean sh2 = shutters && hi - lo >= 2;
                k.window(x, y, z, out, hgt, sh2, boxes && (side == 0 || k.chance(0.3)));
                if (hi - lo >= 5) {   // long panels get two
                    int m2 = m + 3 <= hi ? m + 3 : m - 3;
                    int x2 = alongX ? m2 : fixed, z2 = alongX ? fixed : m2;
                    if (!(side == 0 && y <= 1 && Math.abs(m2 - sh.doorX) <= 1)) k.window(x2, y, z2, out, hgt, false, false);
                }
            }
        }
    }

    /** Exterior chimney on a gable end (or inner stack under a hipped roof); returns the hearth cell inside. */
    static int[] chimney(Kit k, Shell sh) {
        Kit.Style st = k.st;
        boolean smoke = k.chance(0.6);
        int y0 = 0;
        if (sh.shape == Kit.GABLE_X || sh.shape == Kit.GABLE_Z) {
            boolean xEnd = sh.shape == Kit.GABLE_X;
            boolean far = k.chance(0.5);
            int cx, cz, hx, hz, ox, oz;
            if (xEnd) {
                cz = (sh.bz0 + sh.bz1) / 2 + (k.chance(0.5) ? 0 : 1);
                cx = far ? sh.bx1 : sh.bx0;
                ox = far ? k.w - 1 : 0; oz = cz;
                hx = far ? cx - 1 : cx + 1; hz = cz;
            } else {
                cx = (sh.bx0 + sh.bx1) / 2 + (k.chance(0.5) ? 0 : 1);
                if (cx == sh.doorX) cx++;
                cz = sh.bz1; ox = cx; oz = k.d - 1; hx = cx; hz = cz - 1;
            }
            // the stack outside the gable wall, the breast in the wall, the hearth inside
            k.chimney(ox, oz, y0, st.chimneyStone, smoke);
            for (int y = 0; y <= sh.h1 - 1; y++) k.set(cx, y, cz, k.weathered(cx, y, cz, st.chimneyStone, 0));
            k.set(cx, 0, cz, B("campfire"));
            k.set(hx, -1, hz, st.base);
            return new int[]{hx, hz};
        }
        // inner stack through the roof, a stove at its foot
        int cx = sh.bx0 + 1, cz = sh.bz1 - 1;
        k.chimney(cx, cz, 1, st.chimneyStone, smoke);
        k.set(cx, 0, cz, facing(B(k.p.arid() ? "smoker" : "furnace"), Direction.EAST));
        return new int[]{cx, cz};
    }

    /** Wall torches on the inner faces of the back and side walls of a room. */
    static void torches(Kit k, int x0, int z0, int x1, int z1, int y) {
        int mx = (x0 + x1) / 2;
        if (k.free(mx, y, z1)) k.torch(mx, y, z1, Direction.NORTH);
        if (x1 - x0 >= 6) {
            int mz = (z0 + z1) / 2;
            if (k.free(x0, y, mz)) k.torch(x0, y, mz, Direction.EAST);
            if (k.free(x1, y, mz)) k.torch(x1, y, mz, Direction.WEST);
        }
    }

    static void doorLamp(Kit k, Shell sh) {
        int y = sh.two ? sh.h1 : Math.min(2, sh.h1 - 1);
        int x = sh.doorX + (k.chance(0.5) ? 1 : -1);
        if (x > sh.bx0 && x < sh.bx1 && k.free(x, y, 0) && k.free(x, y - 1, 0) && Kit.full(k.at(x, y, sh.bz0))) {
            k.set(x, y, 0, k.st.fence);   // bracket from the wall
            k.set(x, y - 1, 0, Kit.hanging(B("lantern")));
        }
        if (k.chance(0.4)) {
            int bx = sh.doorX + (x > sh.doorX ? -2 : 2);
            if (bx > sh.bx0 && bx < sh.bx1 && k.free(bx, 0, 0)) k.set(bx, 0, 0, stair(k.st.woodStair, Direction.SOUTH, false));
        }
    }

    static int[] outsideSpot(Kit k, Shell sh) {
        for (int t = 0; t < 12; t++) {
            int side = k.r.nextInt(3) + 1;
            int x, z;
            if (side == 2) { x = k.ri(sh.bx0, sh.bx1); z = k.d - 1; }
            else if (side == 1) { x = k.w - 1; z = k.ri(sh.bz0, sh.bz1); }
            else { x = 0; z = k.ri(sh.bz0, sh.bz1); }
            if (k.free(x, 0, z) && k.free(x, 1, z) && !k.nearDoor(x, z)) return new int[]{x, z};
        }
        return null;
    }

    static int[] freeInside(Kit k, int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++)
            for (int z : new int[]{z1, z0}) if (k.free(x, 0, z) && k.free(x, 1, z) && z != z0) return new int[]{x, z};
        for (int z = z0 + 1; z <= z1; z++) for (int x : new int[]{x0, x1}) if (k.free(x, 0, z)) return new int[]{x, z};
        return null;
    }

    /** The tavern's ground floor: bar along the back, barrels, tables with chairs, the fire. */
    static void taproom(Kit k, Shell sh, int x0, int z0, int x1, int z1, List<int[]> keep) {
        Kit.Style st = k.st;
        int bz = z1 - 1;
        for (int x = x0 + 1; x <= x1 - 1; x++) {
            boolean blocked = false;
            for (int[] q : keep) if (q[0] == x && Math.abs(q[1] - bz) <= 1) blocked = true;
            if (blocked) continue;
            k.set(x, 0, bz, stair(st.woodStair, Direction.NORTH, true));   // counter
            if (k.chance(0.3)) k.set(x, 1, bz, B(k.pick("flower_pot", "lantern", "candle")));
            if (k.free(x, 0, z1)) k.set(x, 0, z1, facing(B("barrel"), Direction.NORTH));
            if (k.free(x, 1, z1) && k.chance(0.6)) k.set(x, 1, z1, facing(B("barrel"), Direction.NORTH));
        }
        k.job(x0 + 1, 0, z1, facing(B("barrel"), Direction.UP), "fisherman", x0 + 1, z1 - 1);
        for (int x = x0 + 1; x <= x1 - 1; x += 3)
            for (int z = z0 + 1; z <= bz - 2; z += 3) {
                boolean blocked = false;
                for (int[] q : keep) if (Math.abs(q[0] - x) + Math.abs(q[1] - z) <= 1) blocked = true;
                if (!blocked && k.free(x, 0, z)) k.table(x, 0, z, true);
            }
        k.lamp((x0 + x1) / 2, 0, (z0 + z1) / 2, sh.h1);
        k.lamp(x0 + 1, 0, z0 + 1, sh.h1);
        k.lamp(x1 - 1, 0, z0 + 1, sh.h1);
    }

    /** The store / byre end of a longhouse: hay, a trough, barrels; sometimes a cow. */
    static void byre(Kit k, int x0, int z0, int x1, int z1, List<int[]> keep) {
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++) {
                boolean blocked = false;
                for (int[] q : keep) if (Math.abs(q[0] - x) + Math.abs(q[1] - z) <= 1) blocked = true;
                if (blocked || !k.free(x, 0, z)) continue;
                boolean edge = x == x1 || z == z0 || z == z1;
                if (!edge) continue;
                double q = k.rnd();
                if (q < 0.3) k.set(x, 0, z, B("hay_block"));
                else if (q < 0.45) k.set(x, 0, z, facing(B("barrel"), Direction.UP));
                else if (q < 0.55) k.set(x, 0, z, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
                else if (q < 0.65) k.set(x, 0, z, B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 4));
            }
        k.floor(x0, z0, x1, z1, -1, B(k.chance(0.5) ? "coarse_dirt" : "packed_mud"));
        k.torch(x1, 1, (z0 + z1) / 2, Direction.WEST);
        if (k.chance(0.4)) k.animal((x0 + x1) / 2, 0, (z0 + z1) / 2, k.chance(0.5) ? "cow" : "sheep");
    }

    /** Tavern sign: a coloured banner on the front and a lantern on an iron bracket. */
    static void tavernSign(Kit k, Shell sh) {
        int y = sh.h1 + 2;
        int x = sh.doorX;
        if (k.free(x, y, 0)) k.set(x, y, 0, B(k.pick("red", "green", "blue", "yellow", "brown", "purple") + "_wall_banner").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        int bx = x + 2 < sh.bx1 ? x + 2 : x - 2;
        if (k.free(bx, sh.h1 + 1, 0)) {
            k.set(bx, sh.h1 + 1, 0, B("iron_bars"));
            k.set(bx, sh.h1, 0, Kit.hanging(B("lantern")));
        }
    }

    // ================================================================================================= village hall

    /**
     * Village hall on the square: an open arcade of stone piers in front (market under the hall), an office behind,
     * a timber-framed hall upstairs reached by an outside stair, hipped slab roof with a bell turret.
     */
    static void hall(Kit k) {
        int w = k.w, d = k.d;
        Kit.Style st = k.st;
        int bx0 = 1, bz0 = 1, bx1 = w - 2, bz1 = d - 2;
        int h1 = 4, h2 = 4, roofBase = h1 + h2 + 1;
        int split = bz0 + (bz1 - bz0) / 2;   // arcade in front of this line, office behind
        k.floor(bx0, bz0, bx1, bz1, -1, st.base);
        // arcade paving
        BlockState pave = B(k.p.arid() ? "smooth_sandstone" : k.pick("polished_andesite", "stone_bricks", "polished_tuff"));
        k.floor(bx0 + 1, bz0, bx1 - 1, split - 1, -1, pave);
        k.floor(bx0 + 1, split + 1, bx1 - 1, bz1 - 1, -1, st.floor);
        // piers along the front and sides of the arcade
        for (int x = bx0; x <= bx1; x++) if (x == bx0 || x == bx1 || (x - bx0) % 3 == 0) for (int y = 0; y < h1; y++) k.set(x, y, bz0, k.weathered(x, y, bz0, st.base, 0));
        for (int z = bz0; z <= split; z++) if (z == bz0 || z == split || (z - bz0) % 3 == 0) for (int y = 0; y < h1; y++) { k.set(bx0, y, z, k.weathered(bx0, y, z, st.base, 0)); k.set(bx1, y, z, k.weathered(bx1, y, z, st.base, 0)); }
        // arches: upside-down stairs at the top of each opening
        for (int x = bx0 + 1; x < bx1; x++) if (k.free(x, h1 - 1, bz0)) {
            boolean l = !k.free(x - 1, h1 - 1, bz0), r = !k.free(x + 1, h1 - 1, bz0);
            k.set(x, h1 - 1, bz0, l ? stair(st.baseStair, Direction.WEST, true) : r ? stair(st.baseStair, Direction.EAST, true) : bottom(st.baseSlab).trySetValue(BlockStateProperties.SLAB_TYPE, net.minecraft.world.level.block.state.properties.SlabType.TOP));
        }
        // office behind: masonry walls, door from the arcade
        k.masonryWalls(bx0, split, bx1, bz1, 0, h1 - 1, st.base, null);
        int dx = (bx0 + bx1) / 2;
        k.door(dx, 0, split, Direction.NORTH, st.door);
        k.window(bx0 + 2, 1, split, Direction.NORTH, 2, false, false);
        k.window(bx1 - 2, 1, split, Direction.NORTH, 2, false, false);
        k.window(bx0, 1, (split + bz1) / 2, Direction.WEST, 2, false, true);
        k.window(bx1, 1, (split + bz1) / 2, Direction.EAST, 2, false, true);
        // hall floor over everything, beams, timber walls
        k.floor(bx0, bz0, bx1, bz1, h1, st.floorUpper);
        k.beams(bx0, bz0, bx1, bz1, h1, st.beam);
        int bay = 3;
        k.walls(bx0, bz0, bx1, bz1, h1 + 1, h1 + h2 - 1, st.infillUpper, st.post, bay);
        k.beams(bx0, bz0, bx1, bz1, h1 + h2, st.beam);
        k.set(bx0, h1 + h2, bz0, st.post); k.set(bx1, h1 + h2, bz0, st.post); k.set(bx0, h1 + h2, bz1, st.post); k.set(bx1, h1 + h2, bz1, st.post);
        k.proudPosts(bx0, bz0, bx1, bz1, h1 + 1, h1 + h2 - 1, st.post, bay);
        Shell sh = new Shell();
        sh.bx0 = bx0; sh.bz0 = bz0; sh.bx1 = bx1; sh.bz1 = bz1; sh.doorX = -9;
        windows(k, sh, bay, h1 + 2, 2, k.chance(0.5), k.chance(0.6));
        k.roof(0, 0, w - 1, d - 1, roofBase, k.chance(0.6) ? Kit.HIP : Kit.GABLE_X, Math.max(3, st.pitch2), st.roof);
        k.gables(bx0, bz0, bx1, bz1, roofBase, st.infillUpper, st.infillSlab);
        // outside stair up the side to a door in the hall's side wall (left side, from the front): it climbs from the
        // back corner towards the front, one half block per step, the last step level with a landing at the door
        int sx = 0, zs = d - 1, zl = zs - h1 - 1;
        for (int i = 0; i <= h1; i++) {
            int z = zs - i;
            k.set(sx, i, z, stair(st.baseStair, Direction.NORTH, false));
            for (int y = 0; y < i; y++) k.set(sx, y, z, st.base);
            for (int y = i + 1; y <= i + 3; y++) k.set(sx, y, z, Blocks.AIR.defaultBlockState());
        }
        for (int y = 0; y <= h1; y++) k.set(sx, y, zl, st.base);
        k.air(sx, h1 + 1, zl, sx, h1 + 3, zl);
        k.door(bx0, h1 + 1, zl, Direction.WEST, st.door);
        k.set(sx, h1 + 1, zl - 1, st.baseWall);
        // the hall: long table, benches, lectern, bookshelves, banners
        int y = h1 + 1;
        int zt = (bz0 + bz1) / 2;
        for (int x = bx0 + 3; x <= bx1 - 3; x++) {
            k.set(x, y, zt, st.fence);
            k.set(x, y + 1, zt, st.plate);
            k.set(x, y, zt - 1, stair(st.woodStair, Direction.NORTH, false));
            k.set(x, y, zt + 1, stair(st.woodStair, Direction.SOUTH, false));
        }
        for (int x = bx0 + 2; x <= bx1 - 1; x++) if (k.free(x, y, bz1 - 1) && x % 2 == 0) k.set(x, y, bz1 - 1, B(k.pick("bookshelf", "bookshelf", "chiseled_bookshelf", "barrel")));
        k.set((bx0 + bx1) / 2, y, bz0 + 1, facing(B("lectern"), Direction.SOUTH));
        k.lamp((bx0 + bx1) / 2, y, zt - 2, Integer.MAX_VALUE);
        torches(k, bx0 + 1, bz0 + 1, bx1 - 1, bz1 - 1, y + 2);
        for (int x = bx0 + 2; x < bx1 - 1; x += 4) if (k.free(x, y + 2, bz0 + 1)) k.set(x, y + 2, bz0 + 1, B(k.pick("red", "blue", "green", "yellow") + "_wall_banner").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
        // office: the jobs (librarian, cartographer), lit
        k.job(bx0 + 1, 0, bz1 - 1, facing(B("lectern"), Direction.NORTH), "librarian", bx0 + 2, bz1 - 1);
        k.job(bx1 - 1, 0, bz1 - 1, facing(B("cartography_table"), Direction.NORTH), "cartographer", bx1 - 2, bz1 - 1);
        k.set(bx0 + 2, 0, bz1 - 1, B("bookshelf"));
        k.lamp(dx, 0, (split + bz1) / 2 + 1, h1);
        // arcade: benches, a lantern per bay, market barrels
        for (int x = bx0 + 2; x < bx1 - 1; x += 3) k.lamp(x, 0, bz0 + 1, h1);
        if (k.free(bx0 + 1, 0, split - 1)) k.set(bx0 + 1, 0, split - 1, stair(st.woodStair, Direction.WEST, false));
        if (k.free(bx1 - 1, 0, split - 1)) k.set(bx1 - 1, 0, split - 1, stair(st.woodStair, Direction.EAST, false));
        if (k.free(bx1 - 1, 0, bz0 + 1)) k.set(bx1 - 1, 0, bz0 + 1, facing(B("barrel"), Direction.UP));
        // bell turret on the ridge
        int cx = w / 2, cz = d / 2;
        int ry = k.roofTopY(cx, cz) + 1;
        for (int[] q : new int[][]{{-1, -1}, {1, -1}, {-1, 1}, {1, 1}}) for (int yy = Math.min(ry - 1, k.roofTopY(cx + q[0], cz + q[1]) + 1); yy <= ry + 1; yy++) k.set(cx + q[0], yy, cz + q[1], st.fence);
        k.set(cx, ry - 1, cz, st.roof.full());
        k.fill(cx - 1, ry + 2, cz - 1, cx + 1, ry + 2, cz + 1, bottom(st.roof.slab()));
        k.set(cx, ry + 2, cz, st.roof.full());
        k.set(cx, ry + 3, cz, bottom(st.roof.slab()));
        k.set(cx, ry + 1, cz, B("bell").trySetValue(BlockStateProperties.BELL_ATTACHMENT, BellAttachType.CEILING));
        k.flush();
    }
}
