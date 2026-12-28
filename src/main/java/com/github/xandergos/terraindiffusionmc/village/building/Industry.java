package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * Where a place lives from more than its fields: a mine with an adit into the hill or a shaft on level ground, the smelting house,
 * a quarry, brickworks, charcoal burners, a pottery, a sawmill, salt pans, a peat cutting, racks and sheds of fishermen. All of it
 * works the rock and the timber of the place. Whatever goes below ground is lined on every side, so no working ever opens
 * into a cave, water or lava, and it is short: one lit gallery to the ore at its end.
 */
final class Industry {
    final Kit k;
    final Shell sh;
    final Frame f;
    final Look l;
    final Inside in;
    final Yard yard;
    final String wood;
    final BlockState rock, raw;

    Industry(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.yard = new Yard(sh);
        this.wood = l.p.wood().equals("bamboo") ? "jungle" : l.p.wood();
        this.rock = B(switch (l.p.rock()) {
            case VOLCANIC -> "deepslate";
            case SANDSTONE -> l.p.stone().equals("red_sandstone") ? "red_sandstone" : "sandstone";
            case LIMESTONE -> "diorite";
            case GRANITE -> "granite";
            default -> l.p.stone().equals("sandstone") ? "sandstone" : "stone";
        });
        this.raw = B(switch (l.p.rock()) {
            case VOLCANIC -> "cobbled_deepslate";
            case SANDSTONE -> l.p.stone().equals("red_sandstone") ? "red_sandstone" : "sandstone";
            case LIMESTONE -> "diorite";
            case GRANITE -> "granite";
            default -> l.p.stone().equals("sandstone") ? "sandstone" : "cobblestone";
        });
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Industry b = new Industry(new Kit(s, c));
        switch (s.type()) {
            case MINE_ADIT -> b.adit();
            case MINE_SHAFT -> b.shaft();
            default -> b.warehouse();
        }
        b.k.flush();
    }

    // ================================================================================================= shared parts

    /** Trodden ground of a yard where carts turn. */
    void trodden(int x0, int z0, int x1, int z1) {
        String dust = l.p.arid() ? "packed_mud" : "coarse_dirt";
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            double q = k.h(x, 1, z);
            k.set(x, -1, z, q < 0.5 ? B(dust) : q < 0.8 ? B("gravel") : raw);
        }
    }

    /** A heap with a round foot: {@code r} its radius, {@code h} its height at the middle. */
    void heap(double cx, double cz, double r, double h, Paint p, BlockState slab) {
        for (int x = (int) Math.floor(cx - r); x <= cx + r; x++) for (int z = (int) Math.floor(cz - r); z <= cz + r; z++) {
            double q = Math.sqrt((x - cx) * (x - cx) + (z - cz) * (z - cz));
            if (q >= r) continue;
            double t = h * (1 - q / r) + 0.35 * k.h(x, 7, z);
            int full = (int) t;
            for (int y = 0; y < full; y++) k.put(x, y, z, p.at(x, y, z));
            if (slab != null && t - full > 0.45 && k.free(x, full, z)) k.set(x, full, z, bottom(slab));
        }
    }

    /** An underground space with rock all round it; spaces cut before stay open. */
    private void cased(int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0 - 1; x <= x1 + 1; x++) for (int y = y0 - 1; y <= y1 + 1; y++) for (int z = z0 - 1; z <= z1 + 1; z++) {
            boolean in = x >= x0 && x <= x1 && y >= y0 && y <= y1 && z >= z0 && z <= z1;
            if (in) k.set(x, y, z, Frame.AIR); else if (!k.drawn(x, y, z)) k.set(x, y, z, vein(x, y, z));
        }
    }

    /** The rock with a little rubble in it. */
    private BlockState vein(int x, int y, int z) { return k.h(x, y, z) < 0.12 ? raw : rock; }

    /** Ore as the rock of the place carries it. */
    private BlockState ore(int x, int y, int z) {
        boolean deep = l.p.rock() == com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province.VOLCANIC;
        String o = switch (l.p.rock()) { case VOLCANIC -> "iron_ore"; case GRANITE, SANDSTONE -> "copper_ore"; case LIMESTONE, SOFT_SEDIMENT -> "coal_ore"; default -> k.roll(70) < 0.5 ? "iron_ore" : "coal_ore"; };
        return B(deep ? "deepslate_" + o : o);
    }

    /** Ore in patches over the end of a gallery. */
    private void orebody(int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++)
            if (k.drawn(x, y, z) && Kit.full(k.at(x, y, z)) && k.h(x, y + 60, z) < 0.42) k.set(x, y, z, ore(x, y, z));
    }

    /** A pair of props with a cap across a gallery three wide and three high. */
    private void prop(int cx, int y, int z, boolean along) {
        for (int s = -1; s <= 1; s += 2) for (int j = 0; j < 2; j++) k.set(along ? cx + s : cx, y + j, along ? z : z + s, B(wood + "_fence"));
        for (int s = -1; s <= 1; s++) k.set(along ? cx + s : cx, y + 2, along ? z : z + s, Frame.log(B("stripped_" + wood + "_log"), along ? Direction.Axis.X : Direction.Axis.Z));
    }

    private Paint spoil() { return f.mix(Look.name(raw), "gravel", 35, "coarse_dirt", 15); }

    private BlockState slabBottom(BlockState full) { return bottom(slabOf(full)); }

    private BlockState slabOf(BlockState full) {
        BlockState s = B(Look.name(full) + "_slab");
        return s.isAir() ? B("cobblestone_slab") : s;
    }

    /** An open roof on four posts over a box. */
    void lean(Box b, int high) {
        for (Direction q : new Direction[]{Direction.NORTH, Direction.SOUTH}) sh.posts(f.face(b, q), high, 5);
        for (Direction q : Frame.SIDES) sh.plate(f.face(b, q), high, Wall.BOARDS);
        if (l.flat) { mat(b, high + 1); return; }
        sh.roof(b, high + 1, b.w() >= b.d(), false, 1, false);
    }

    /** A mat of reeds or palm leaves over a shade in dry country, where no one needs a terrace. */
    void mat(Box b, int y) {
        BlockState mat = Kit.bottom(B(l.t == Tradition.DESERT ? "birch_slab" : "bamboo_mosaic_slab"));
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) { k.set(x, y, z, mat); k.roofBottom.max(x, z, 2 * y); k.roofTop.max(x, z, 2 * y + 1); }
    }

    void lampPost(int x, int z) {
        k.set(x, 0, z, l.fence);
        k.set(x, 1, z, l.fence);
        k.set(x, 2, z, B("lantern"));
    }

    // ================================================================================================= mines

    /** A timbered mouth in a wall of rough stone, a gallery into the hill, spoil heap and ore shed before it. */
    private void adit() {
        int w = k.w, d = k.d, c = w / 2, z0 = 6, end = d - 2;
        trodden(0, 0, w - 1, z0 - 1);
        // the hill as it was, and enough earth over the gallery where it is too low
        int[][] top = new int[w][d];
        for (int x = 0; x < w; x++) for (int z = z0; z < d; z++) {
            int side = Math.max(0, Math.abs(x - c) - 2), back = Math.max(0, z - (d - 4));
            top[x][z] = Math.max(k.ground(x, z), Math.max(0, 5 - side - back));
        }
        cased(c - 1, 0, z0, c + 1, 2, end - 1);
        for (int x = c - 2; x <= c + 2; x++) for (int y = 0; y < 4; y++) k.set(x, y, z0 - 1, Frame.AIR);
        for (int x = 0; x < w; x++) for (int z = z0; z < d; z++) for (int y = -1; y < top[x][z]; y++) {
            if (k.drawn(x, y, z)) continue;
            int under = top[x][z] - 1 - y;
            k.set(x, y, z, z == z0 ? l.stone.at(x, y, z) : under == 0 ? B(l.p.arid() ? "coarse_dirt" : "grass_block") : under < 3 ? B("dirt") : vein(x, y, z));
        }
        mouth(c, z0, top);
        for (int z = z0 + 2; z < end - 1; z += 3) { prop(c, 0, z, true); if (z + 1 < end) lay(c, 2, z + 1, hanging(B("lantern"))); }
        lay(c - 1, 2, z0 + 1, hanging(B("lantern")));
        orebody(c - 2, 0, end - 1, c + 2, 3, end);
        for (int z = 2; z < end - 1; z++) lay(c, 0, z, B("rail"));
        // side walls where the yard is cut into the slope
        for (int x : new int[]{0, w - 1}) for (int z = 2; z < z0; z++) for (int y = 0; y < Math.min(4, k.ground(x, z)); y++) k.set(x, y, z, l.stone.at(x, y, z));
        boolean left = k.chance(0.5);
        double yard = k.roll(531);
        if (w >= 13 && yard < 0.5) {   // the miners' hut instead of a second heap
            Box h = left ? new Box(0, 0, 3, 4) : new Box(w - 4, 0, w - 1, 4);
            Cot hut = new Cot(sh);
            Wall q = l.single == Wall.LIME || l.single == Wall.MUD || l.single == Wall.LATTICE ? l.single == Wall.LATTICE ? Wall.BOARDS : l.single : k.roll(532) < 0.5 ? Wall.STONE : Wall.BOARDS;
            hut.hollow(h, 3);
            hut.walls(h, List.of(h), 3, q, false);
            hut.roof(h, 3, false, Shell.GABLE, h);
            Face a = f.face(h, left ? Direction.EAST : Direction.WEST);
            int[] at = hut.door(a, 2);
            Room r = in.room(h.grow(-1), 0, 3, at);
            r.anywhere(B("chest"));
            in.lamps(r);
        } else if (yard >= 0.8 || w < 13 && yard < 0.3) {   // an ore bin on legs, a chute over the cart below it
            int a = left ? 1 : w - 4;
            for (int x = a; x < a + 3; x += 2) for (int z = 1; z < 4; z += 2) for (int y = 0; y < 2; y++) k.set(x, y, z, Frame.log(B(wood + "_log"), Direction.Axis.Y));
            for (int x = a; x < a + 3; x++) for (int z = 1; z < 4; z++) {
                boolean mid = x == a + 1 && z == 2;
                k.set(x, 2, z, mid ? B(wood + "_trapdoor") : top(B(wood + "_slab")));
                k.set(x, 3, z, mid ? raw : B(wood + "_planks"));
                if (mid) k.set(x, 4, z, k.roll(533) < 0.5 ? slabBottom(raw) : ore(x, 4, z));
            }
            for (int z = 1; z < 4; z++) k.set(a + 1, 0, z, B("rail"));
            for (int i = 1; i < 3; i++) k.put(left ? a + 3 : a - 1, 0, i, i == 1 ? raw : slabBottom(raw));
        } else if (yard < 0.65) {   // rails on a trestle over the end of the heap
            heap(left ? 1.4 : w - 2.4, 1.8, 2.6, 2.4, spoil(), slabOf(raw));
            for (int i = 1; i < c - 1; i++) { int x = left ? c - i : c + i; if (k.free(x, 0, 3)) k.set(x, 0, 3, B("rail")); }
        } else heap(left ? 1.6 : w - 2.6, 2.6, 2.7, 2.6, spoil(), slabOf(raw));
        int s = left ? w - 4 : 1;
        k.view(s, 1, 3, 4, Direction.NORTH, () -> {
            Box b = new Box(0, 0, 2, 3);
            lean(b, 2);
            k.set(0, 0, 2, Inside.barrel());
            k.set(2, 0, 2, B("chest"));
        });
        int jx = left ? w - 2 : 1;
        k.job(jx, 0, 0, facing(B("stonecutter"), Direction.NORTH), "mason", left ? jx - 1 : jx + 1, 0);
        lay(c + (left ? 2 : -2), 0, z0 - 1, B(wood + "_fence"));
        lay(c + (left ? 2 : -2), 1, z0 - 1, B("lantern"));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_CART);
    }

    /** The way into the hill: a frame of logs, an arch of squared stone, a gabled porch before it, or a front of masonry across the slope. */
    private void mouth(int c, int z0, int[][] top) {
        double q = k.roll(530);
        BlockState log = B(wood + "_log");
        for (int x = c - 1; x <= c + 1; x++) k.put(x, 4, z0, l.quoin.at(x, 4, z0));
        k.put(c - 2, 3, z0, l.quoin.at(c - 2, 3, z0));
        k.put(c + 2, 3, z0, l.quoin.at(c + 2, 3, z0));
        if (q < 0.3 || q >= 0.55 && q < 0.8) {
            for (int s = -2; s <= 2; s += 4) for (int y = 0; y < 3; y++) k.set(c + s, y, z0, log);
            for (int x = c - 2; x <= c + 2; x++) k.set(x, 3, z0, Frame.log(log, Direction.Axis.X));
            for (int s = -1; s <= 1; s += 2) k.set(c + s, 2, z0, stair(B(wood + "_stairs"), s < 0 ? Direction.WEST : Direction.EAST, true));
            if (q < 0.55) return;
            Box b = new Box(c - 2, z0 - 3, c + 2, z0);   // the porch
            for (int s = -2; s <= 2; s += 4) { for (int y = 0; y < 3; y++) k.set(c + s, y, z0 - 3, y == 0 ? l.p.dressed() : Frame.log(log, Direction.Axis.Y)); for (int z = b.z0(); z < z0; z++) k.set(c + s, 3, z, Frame.log(log, Direction.Axis.Z)); }
            for (int x = c - 1; x <= c + 1; x++) k.set(x, 3, z0 - 3, Frame.log(log, Direction.Axis.X));
            if (l.flat) for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z < z0; z++) k.set(x, 4, z, bottom(l.infillSlab));
            else { sh.cover(4, false, new Shell.Part(b, false, Shell.GABLE, 1, 1)); f.upToRoof(f.face(b, Direction.NORTH), 4, l.boards != null ? l.boards : l.infill, l.boardSlab); }
            k.put(c, 3, z0 - 1, Frame.log(log, Direction.Axis.X));
            return;
        }
        // an arch of squared stone
        for (int s = -2; s <= 2; s += 4) for (int y = 0; y < 4; y++) k.set(c + s, y, z0, l.quoin.at(c + s, y, z0));
        for (int x = c - 1; x <= c + 1; x++) k.set(x, 3, z0, l.quoin.at(x, 3, z0));
        for (int s = -1; s <= 1; s += 2) k.set(c + s, 2, z0, stair(l.p.dressedStairs(), s < 0 ? Direction.WEST : Direction.EAST, true));
        if (q < 0.55) return;
        for (int x = 1; x < k.w - 1; x++) {   // the front steps down on both sides
            int e = Math.abs(x - c), high = e < 3 ? 6 : e < 5 ? 5 : 3;
            for (int y = 0; y < high; y++) if (k.free(x, y, z0) && (e > 1 || y > 2) || !k.free(x, y, z0) && e > 2) k.set(x, y, z0, (y == high - 1 ? l.quoin : l.stone).at(x, y, z0));
            k.put(x, high, z0, bottom(l.p.dressedSlab()));
        }
        k.set(c, 4, z0, l.quoin.at(c, 4, z0));
        for (int s = -3; s <= 3; s += 6) if (k.free(c + s, 2, z0 - 1) && Kit.full(k.at(c + s, 2, z0))) k.set(c + s, 2, z0 - 1, facing(B("wall_torch"), Direction.NORTH));
    }

    /** A shaft on level ground: the winding gear under its roof, ladders by the wall, a gallery to the ore ten blocks down. */
    private void shaft() {
        int w = k.w, d = k.d, c = w / 2, cz = 6, deep = 9;
        trodden(0, 0, w - 1, d - 1);
        for (int x = 0; x < w; x++) for (int z = d - 2; z < d; z++) k.set(x, -1, z, B(l.p.arid() ? "coarse_dirt" : "grass_block"));
        cased(c - 1, -deep, cz - 1, c + 1, -1, cz + 1);
        cased(c - 4, -deep, cz - 1, c + 4, -deep + 2, cz + 1);
        for (int y : new int[]{-1, -5}) for (int x = c - 1; x <= c + 1; x++) for (int z = cz - 1; z <= cz + 1; z++)
            if (x != c || z != cz - 1) k.set(x, y, z, l.board);
        for (int y = -deep; y < 0; y++) k.set(c, y, cz - 1, facing(B("ladder"), Direction.SOUTH));
        k.set(c - 1, -2, cz, hanging(B("lantern")));
        k.set(c + 1, -6, cz, hanging(B("lantern")));
        k.set(c, -1, cz + 1, top(l.boardSlab));   // the hatch the bucket goes through
        for (int s = -1; s <= 1; s += 2) {
            for (int j = 0; j < 2; j++) k.set(c + 2 * s, -deep + 2 * j, cz - 1 + 2 * (j == 0 ? 0 : 1), k.at(c + 2 * s, -deep + 2 * j, cz - 1 + 2 * (j == 0 ? 0 : 1)));
            for (int z = cz - 1; z <= cz + 1; z += 2) for (int j = 0; j < 2; j++) k.set(c + 2 * s, -deep + j, z, B(wood + "_fence"));
            for (int z = cz - 1; z <= cz + 1; z++) k.set(c + 2 * s, -deep + 2, z, Frame.log(B("stripped_" + wood + "_log"), Direction.Axis.Z));
            k.set(c + 3 * s, -deep + 2, cz, hanging(B("lantern")));
            orebody(c + (s < 0 ? -5 : 4), -deep - 1, cz - 2, c + (s < 0 ? -4 : 5), -deep + 3, cz + 2);
        }
        // the mouth: a stone rim, a gate before the ladder
        for (int x = c - 2; x <= c + 2; x++) for (int z = cz - 2; z <= cz + 2; z++) {
            boolean rim = Math.abs(x - c) == 2 || Math.abs(z - cz) == 2;
            if (!rim) continue;
            k.set(x, -1, z, l.p.dressed());
            k.set(x, 0, z, x == c && z == cz - 2 ? facing(l.gate, Direction.NORTH) : l.p.rubbleWall());
        }
        headframe(c, cz);
        // spoil and store
        boolean left = k.chance(0.5);
        heap(left ? 2.4 : w - 3.4, d - 4.2, 3.2, 3.2, spoil(), slabOf(raw));
        int sx = left ? w - 4 : 0;
        k.view(sx, d - 6, 4, 5, Direction.NORTH, () -> {
            Box b = new Box(0, 0, 3, 4);
            lean(b, 3);
            k.set(0, 0, 3, Inside.barrel());
            k.set(1, 0, 3, Inside.barrel());
            k.set(0, 1, 3, Inside.barrel());
            k.set(3, 0, 3, B("chest"));
            k.set(1, 2, 2, hanging(B("lantern")));
            lay(1, 3, 2, l.board);
        });
        k.job(left ? w - 2 : 1, 0, 2, facing(B("stonecutter"), Direction.NORTH), "mason", left ? w - 2 : 1, 1);
        lampPost(left ? 1 : w - 2, 2);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** Over the shaft: four posts, a drum with the rope, and a roof, walls round them, or a high frame with a wheel. */
    private void headframe(int c, int cz) {
        double q = k.roll(530);
        int h = q < 0.3 ? 5 : q < 0.6 ? 4 : 5;
        for (int sx = -2; sx <= 2; sx += 4) for (int sz = -2; sz <= 2; sz += 4) for (int y = 0; y < h; y++) k.set(c + sx, y, cz + sz, y == 0 ? l.p.dressed() : l.post);
        for (int s = -2; s <= 2; s += 4) {
            for (int i = -2; i <= 2; i++) { k.set(c + i, h, cz + s, Frame.log(l.post, Direction.Axis.X)); }
            for (int i = -1; i <= 1; i++) k.set(c + s, h, cz + i, Frame.log(l.post, Direction.Axis.Z));
            k.set(c + s, 2, cz + 1, l.fence);
            k.set(c + s, 1, cz + 1, l.fence);
        }
        for (int i = -2; i <= 2; i++) k.set(c + i, 3, cz + 1, Frame.log(B("stripped_" + wood + "_log"), Direction.Axis.X));
        for (int y = 1; y < 3; y++) k.set(c, y, cz + 1, B("iron_chain"));
        k.set(c, 0, cz + 1, B("hopper"));
        k.set(c + 1, h - 1, cz - 1, hanging(B("lantern")));
        k.put(c + 1, h, cz - 1, l.board);
        Box b = new Box(c - 2, cz - 2, c + 2, cz + 2);
        if (q < 0.6) {
            if (q >= 0.3) {   // a closed winding house of boards or stone, open to the front
                Paint m = l.single == Wall.STONE || l.single == Wall.TURF || k.roll(531) < 0.4 || l.boards == null ? l.single == Wall.LIME || l.single == Wall.MUD ? l.infill : l.stone : l.boards;
                for (Direction s : new Direction[]{Direction.EAST, Direction.WEST, Direction.SOUTH}) { Face a = f.face(b, s); for (int i = 1; i < a.n - 1; i++) for (int y = 1; y < h; y++) if (y != 2 || i != a.n / 2) a.paint(i, y, m); else a.set(i, y, 0, l.bars); }
            }
            sh.roof(b, h + 1, k.roll(532) < 0.5, false, 1, false);
            return;
        }
        // a high frame that leans to its wheel
        for (int s = -2; s <= 2; s += 4) {
            for (int y = h + 1; y < h + 4; y++) k.set(c + s / 2, y, cz, Frame.log(l.post, Direction.Axis.Y));
            k.set(c + s, h + 1, cz, stair(l.boardStair, s < 0 ? Direction.EAST : Direction.WEST, false));
            k.set(c + s / 2, h, cz, Frame.log(l.post, Direction.Axis.X));
            for (int e = -1; e <= 1; e += 2) { k.set(c + s / 2, h + 1, cz + e, stair(l.boardStair, e < 0 ? Direction.SOUTH : Direction.NORTH, false)); }
        }
        k.set(c, h, cz, l.board);
        for (int y = h + 1; y < h + 5; y++) for (int z = -2; z <= 2; z++) {   // the wheel between the posts
            double e = Math.sqrt((y - h - 2.5) * (y - h - 2.5) + z * z);
            if (e < 2.3 && e > 1.2) k.set(c, y, cz + z, l.board);
        }
        for (int x = c - 1; x <= c + 1; x++) k.set(x, h + 4, cz, x == c ? l.board : bottom(l.boardSlab));
    }

    // ================================================================================================= stone and clay

    /**
     * A warehouse: stone below with a wide door to the quay, a store under the roof with a loading door and the beam of a hoist over
     * it. Casks, bales and crates stand in rows with a way between them; what they are goes by the trade of the place.
     */
    private void warehouse() {
        int w = k.w, d = k.d, c = w / 2, up = 4, high = 7;
        boolean jl = k.s.joinLeft(), jr = k.s.joinRight();
        Box b = new Box(jl ? 0 : 1, 1, w - 1 - (jr ? 0 : 1), d - 2);
        java.util.List<Box> all = java.util.List.of(b);
        Wall low = l.single == Wall.MUD || l.single == Wall.LIME ? l.single : l.t == Tradition.TROPICS || l.t == Tradition.BOREAL || l.t == Tradition.NORTH_COAST ? Wall.BOARDS : Wall.STONE;
        Wall over = low == Wall.STONE && k.chance(0.5) ? Wall.STONE : low == Wall.STONE ? l.above == Wall.PLASTER || l.above == Wall.BRICK ? l.above : Wall.BOARDS : low;
        f.floor(b, -1, l.stone);
        f.hollow(b, 0, high);
        sh.storey(b, all, 0, up - 1, low, false);
        sh.storey(b, all, up, high - 1, over, false);
        for (Direction q : Frame.SIDES) sh.plate(f.face(b, q), high, over);
        sh.roof(b, high + 1, false, false, 1, true);
        for (int x = b.x0() + 1; x < b.x1(); x++) for (int z = b.z0() + 1; z < b.z1(); z++) k.set(x, up - 1, z, z % 3 == 1 ? Frame.log(l.post, Direction.Axis.X) : l.board);
        // ---- front: cart door, loading door above it, hoist
        Face a = f.face(b, Direction.NORTH);
        int m = c - b.x0();
        for (int i = m - 1; i <= m + 1; i++) { for (int y = 0; y < 3; y++) a.set(i, y, 0, Frame.AIR); a.set(i, 3, 0, Frame.log(l.post, Direction.Axis.X)); }
        for (int s = -1; s <= 1; s += 2) for (int y = 0; y < 4; y++) { if (low == Wall.STONE) a.paint(m + 2 * s, y, l.quoin); else a.set(m + 2 * s, y, 0, l.post); if (y < 3 && w > 9) a.put(m + 3 * s, y, 1, Kit.shutter(B(l.frameWood + "_trapdoor"), Direction.NORTH)); }
        for (int y = up; y < up + 2; y++) a.set(m, y, 0, Frame.AIR);
        f.door(a, m, up, l.door, false);
        for (int y = up; y < up + 3; y++) for (int s = -1; s <= 1; s += 2) a.set(m + s, y, 0, l.post);
        a.set(m, up - 1, 1, top(l.boardSlab));   // a sill to stand on
        for (int s = -1; s <= 1; s += 2) if (w > 9) { a.set(m + 3 * s, up + 1, 0, l.bars); }
        a.set(m, high, 0, Frame.log(l.post, Direction.Axis.Z));
        a.set(m, high, 1, Frame.log(l.post, Direction.Axis.Z));
        a.set(m, high - 1, 1, B("iron_chain"));
        // ---- slits for air along the sides
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) if (!sh.party(q, b)) {
            Face s = f.face(b, q);
            for (int i = 3; i < s.n - 2; i += 4) { s.set(i, 1, 0, l.bars); s.set(i, up + 1, 0, l.bars); }
        }
        // ---- the stair along the back, goods in rows, the way between them free
        boolean left = k.chance(0.5);
        int sx = left ? b.x0() + 1 : b.x1() - 1, sz = b.z1() - 1 - up;
        f.flight(sx, 0, sz, Direction.SOUTH, up, l.boardStair, null);
        for (int z = sz; z < sz + up - 1; z++) k.set(sx, up - 1, z, Frame.AIR);
        for (int z = sz - 0; z < sz + up - 1; z++) k.set(sx + (left ? 1 : -1), up, z, l.fence);
        k.set(sx, up, sz - 1, l.fence);
        String[][] trades = {{"barrel", "barrel", "hay_block"}, {"white_wool", "brown_wool", "barrel"}, {"barrel", "dried_kelp_block", "barrel"}, {"sponge", "barrel", "barrel"}, {"stripped_oak_wood", "barrel", "spruce_planks"}};
        String[] t = trades[(int) (k.roll(71) * trades.length)];
        if (t[0].equals("sponge")) t = new String[]{"barrel", l.p.arid() ? "melon" : "pumpkin", "barrel"};
        Room r = in.room(b.grow(-1), 0, up - 1, new int[]{sx, sz - 1}), o = in.room(b.grow(-1), up, high, new int[]{sx, sz + up}, new int[]{sx, sz + up - 1}, new int[]{sx + (left ? 1 : -1), sz + up - 1}, new int[]{c, b.z0() + 1});
        for (int z = b.z0() + 1; z < b.z1(); z++) { r.keep(c, z); o.keep(c, z); }
        for (Room q : new Room[]{r, o}) for (int side = -1; side <= 1; side += 2) for (int z = b.z0() + 2; z < b.z1(); z++) {
            int x = side < 0 ? b.x0() + 1 : b.x1() - 1, bay = Math.floorDiv(z - b.z0() - 1, 3);
            if ((z - b.z0() - 1) % 3 == 2 || k.h(side, 40 + q.y, bay) < 0.25 || !q.free(x, z)) continue;
            BlockState g = goods(t[(int) (k.h(side + 5, 50 + q.y, bay) * t.length)]);
            if (!q.put(x, z, g)) continue;
            if (k.h(x, 60 + q.y, z) < 0.6) k.set(x, q.y + 1, z, g);
            if (w > 9 && k.h(x, 70 + q.y, z) < 0.45) q.put(x - side, z, g);
        }
        in.lamps(r);
        in.lamps(o);
        // ---- before the door: casks waiting for the ship
        k.put(b.x0() + (left ? 0 : b.w() - 1), 0, 0, Inside.barrel());
        Face front = f.face(b, Direction.NORTH);
        front.put(m - 2, 2, 1, facing(B("wall_torch"), Direction.NORTH));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_CART);
    }

    private static BlockState goods(String n) { return n.equals("barrel") ? Inside.barrel() : B(n); }

    /** Bare rock as the wedges left it: the country's stone in level beds. */
    BlockState face(int x, int y, int z) { return Math.floorMod(y, 3) == 0 ? l.p.rubble() : vein(x, y, z); }

    /** Puts something where there is air, also where a pit or a gallery was dug before. */
    void lay(int x, int y, int z, BlockState b) { if (k.free(x, y, z)) k.set(x, y, z, b); }

    void lantern(int x, int y, int z) { if (k.free(x, y, z) && Kit.full(k.at(x, y - 1, z))) k.set(x, y, z, B("lantern")); }

}
