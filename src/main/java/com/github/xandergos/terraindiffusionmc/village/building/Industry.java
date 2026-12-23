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
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final Yard yard;
    private final String wood;
    private final BlockState rock, raw;

    private Industry(Kit k) {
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
            case SMELTER -> b.smelter();
            case QUARRY -> b.quarry();
            case WAREHOUSE -> b.warehouse();
            case BRICKWORKS -> b.brickworks();
            case CHARCOAL_BURNERS -> b.charcoal();
            case SAWMILL -> b.sawmill();
            case SALT_PANS -> b.saltPans();
            case PEAT_CUTTING -> b.peat();
            case FISH_RACKS -> b.fishRacks();
            default -> b.netShed();
        }
        b.k.flush();
    }

    // ================================================================================================= shared parts

    /** Trodden ground of a yard where carts turn. */
    private void trodden(int x0, int z0, int x1, int z1) {
        String dust = l.p.arid() ? "packed_mud" : "coarse_dirt";
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            double q = k.h(x, 1, z);
            k.set(x, -1, z, q < 0.5 ? B(dust) : q < 0.8 ? B("gravel") : raw);
        }
    }

    /** A heap with a round foot: {@code r} its radius, {@code h} its height at the middle. */
    private void heap(double cx, double cz, double r, double h, Paint p, BlockState slab) {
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

    private BlockState slabOf(BlockState full) {
        BlockState s = B(Look.name(full) + "_slab");
        return s.isAir() ? B("cobblestone_slab") : s;
    }

    /** An open roof on four posts over a box. */
    private void lean(Box b, int high) {
        for (Direction q : new Direction[]{Direction.NORTH, Direction.SOUTH}) sh.posts(f.face(b, q), high, 5);
        for (Direction q : Frame.SIDES) sh.plate(f.face(b, q), high, Wall.BOARDS);
        sh.roof(b, high + 1, b.w() >= b.d(), false, 1, false);
    }

    private void lampPost(int x, int z) {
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
        // the mouth
        for (int s = -2; s <= 2; s += 4) for (int y = 0; y < 3; y++) k.set(c + s, y, z0, B(wood + "_log"));
        for (int x = c - 2; x <= c + 2; x++) k.set(x, 3, z0, Frame.log(B(wood + "_log"), Direction.Axis.X));
        for (int s = -1; s <= 1; s += 2) k.set(c + s, 2, z0, stair(B(wood + "_stairs"), s < 0 ? Direction.WEST : Direction.EAST, true));
        for (int x = c - 1; x <= c + 1; x++) k.put(x, 4, z0, l.quoin.at(x, 4, z0));
        for (int z = z0 + 2; z < end - 1; z += 3) { prop(c, 0, z, true); if (z + 1 < end) k.put(c, 2, z + 1, hanging(B("lantern"))); }
        k.put(c - 1, 2, z0 + 1, hanging(B("lantern")));
        orebody(c - 2, 0, end - 1, c + 2, 3, end);
        for (int z = 2; z < end - 1; z++) k.put(c, 0, z, B("rail"));
        // side walls where the yard is cut into the slope
        for (int x : new int[]{0, w - 1}) for (int z = 2; z < z0; z++) for (int y = 0; y < Math.min(4, k.ground(x, z)); y++) k.set(x, y, z, l.stone.at(x, y, z));
        boolean left = k.chance(0.5);
        heap(left ? 1.6 : w - 2.6, 2.6, 2.7, 2.6, spoil(), slabOf(raw));
        int s = left ? w - 4 : 1;
        k.view(s, 1, 3, 4, Direction.NORTH, () -> {
            Box b = new Box(0, 0, 2, 3);
            lean(b, 2);
            k.set(0, 0, 2, Inside.barrel());
            k.set(2, 0, 2, B("chest"));
        });
        int jx = left ? w - 2 : 1;
        k.job(jx, 0, 0, facing(B("stonecutter"), Direction.NORTH), "mason", left ? jx - 1 : jx + 1, 0);
        k.put(c + (left ? 2 : -2), 0, z0 - 1, B(wood + "_fence"));
        k.put(c + (left ? 2 : -2), 1, z0 - 1, B("lantern"));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_CART);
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
        // headframe: four posts, a drum with the rope, a roof
        int h = 5;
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
        sh.roof(new Box(c - 2, cz - 2, c + 2, cz + 2), h + 1, true, false, 1, false);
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
            k.put(1, 3, 2, l.board);
        });
        k.job(left ? w - 2 : 1, 0, 2, facing(B("stonecutter"), Direction.NORTH), "mason", left ? w - 2 : 1, 1);
        lampPost(left ? 1 : w - 2, 2);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** Smelting house: a stone hall, the furnace stack against its gable, fuel under a roof, the slag heap behind. */
    private void smelter() {
        int w = k.w, d = k.d;
        trodden(0, 0, w - 1, d - 1);
        Box b = new Box(1, 1, 7, d - 2);
        int z = d / 2;
        Wall q = l.single == Wall.LIME || l.single == Wall.MUD ? l.single : Wall.STONE;
        sh.simple(b, 4, q, true, false, 1, false, true);
        sh.opening(f.face(b, Direction.NORTH), 2, 3, 3);
        k.doorAt(4, 0, BuildingCatalogue.DOOR_CART);
        // the stack
        Paint brick = f.mix("bricks", "granite", 16);
        int[] half = {2, 2, 2, 2, 1, 1, 1, 1};
        for (int y = 0; y < half.length; y++) for (int x = 10 - half[y]; x <= 10 + half[y]; x++) for (int zz = z - half[y]; zz <= z + half[y]; zz++) {
            boolean corner = Math.abs(x - 10) == half[y] && Math.abs(zz - z) == half[y];
            k.set(x, y, zz, y < 4 ? (corner ? l.quoin : l.stone).at(x, y, zz) : brick.at(x, y, zz));
        }
        k.set(10, 8, z, B("campfire"));
        for (int s = -1; s <= 1; s++) for (int y = 0; y < 3; y++) k.set(7, y, z + s, y == 2 || s != 0 ? B("bricks") : Frame.AIR);
        k.set(7, 0, z, B("campfire"));
        k.set(8, 0, z, B("bricks"));
        k.set(8, 1, z, B("bricks"));
        k.set(7, 1, z, stair(B("brick_stairs"), Direction.EAST, true));
        for (int zz = z - 1; zz <= z + 1; zz++) k.set(6, -1, zz, B("bricks"));
        Room r = in.room(b.grow(-1), 0, 4, new int[]{3, 2}, new int[]{4, 2}, new int[]{6, z});
        r.job(6, z + 2, facing(B("blast_furnace"), Direction.WEST), "armorer");
        r.put(5, z - 2, facing(B("anvil"), Direction.NORTH));
        r.put(2, d - 3, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3));
        r.anywhere(Inside.barrel());
        r.anywhere(B("chest"));
        in.lamps(r);
        // charcoal, ore and slag
        heap(10, 1.4, 2.3, 1.7, f.mix("blackstone", "coal_ore", 8), B("blackstone_slab"));
        heap(10.2, d - 2.2, 2.6, 2.2, f.mix("cobbled_deepslate", "blackstone", 35, "basalt", 12), B("cobbled_deepslate_slab"));
        yard.woodpile(0, 3, 4, Direction.WEST);
        lampPost(w - 1, 3);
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

    /**
     * A quarry: a ramp from the way down to a flat floor six blocks deep between upright faces of bare rock, cut in benches with the
     * marks of wedges; loose blocks at the foot, a crane on the edge.
     */
    private void quarry() {
        int w = k.w, d = k.d, deep = 6, side = k.chance(0.5) ? 1 : -1;
        trodden(0, 0, w - 1, 3);
        // the ramp runs down along one wall and turns at the back; the rest is floor below faces of rock, with a bench half way up
        int[][] low = new int[w][d];
        int ramp = side > 0 ? 1 : w - 3;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            boolean rim = x == 0 || x == w - 1 || z == d - 1 || z < 4;
            int in = Math.min(Math.min(x, w - 1 - x), Math.min(z - 3, d - 1 - z)), a = side > 0 ? x : w - 1 - x;
            if (rim) low[x][z] = 0;
            else if (a <= 3 && z >= 4) low[x][z] = Math.min(deep, Math.max(1, z - 4));   // the ramp, three wide, one down for each step
            else low[x][z] = in < 2 && k.h(x / 3, 2, z / 3) < 0.6 ? deep / 2 : deep;
        }
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            if (z < 4 && low[x][z] == 0) continue;
            for (int y = -deep - 1; y <= -1; y++) {
                boolean air = y >= -low[x][z], floor = y == -low[x][z] - 1, a = (side > 0 ? x : w - 1 - x) <= 3;
                k.set(x, y, z, air ? Frame.AIR : y == -1 ? B(l.p.arid() ? "coarse_dirt" : "grass_block") : floor && a ? B(k.h(x, y, z) < 0.6 ? "gravel" : "packed_mud")
                        : floor && k.h(x, y, z) < 0.3 ? B("gravel") : face(x, y, z));
            }
        }
        for (int x = 0; x < w; x++) for (int y = -deep; y < 0; y++) if (low[x][4] > 0 && -y <= low[x][4]) k.set(x, y, 3, y == -1 ? k.at(x, -1, 3) : face(x, y, 3));
        int cx = side > 0 ? w - 5 : 4, floor = -deep;
        BlockState cut = l.p.dressed();
        for (int z = 6; z < d - 1; z++) { int x = side > 0 ? 3 : w - 4, y = -low[x][z]; if (y > -deep + 1) k.put(x, y, z, l.p.rubbleWall()); }   // a parapet along the ramp
        // ---- on the floor: blocks split off the face, some waiting for the crane
        for (int i = 0; i < 3; i++) for (int j = 0; j < (i == 1 ? 2 : 1); j++) k.put(cx - 1 + i, floor + j, d - 4, cut);
        k.put(cx + side, floor, 8, cut);
        k.put(cx - side * 2, floor, 9, cut);
        k.put(cx - side * 2, floor + 1, 9, l.p.dressedSlab());
        lantern(cx + side, floor, 9);
        lantern(cx - side * 2, floor, 6);
        // ---- the crane on the front edge, its hook over the floor
        for (int y = 0; y < 6; y++) k.set(cx, y, 2, y == 0 ? cut : B(wood + "_log"));
        for (int z = 1; z < 8; z++) k.set(cx, 5, z, Frame.log(B("stripped_" + wood + "_log"), Direction.Axis.Z));
        k.set(cx, 4, 3, stair(B(wood + "_stairs"), Direction.NORTH, true));
        k.set(cx, 4, 1, B("cobbled_deepslate"));   // the counterweight
        for (int y = 4; y > floor + 2; y--) k.set(cx, y, 7, B("iron_chain"));
        k.set(cx, floor + 2, 7, cut);
        // ---- above: blocks ready for the cart, the mason's bench, a fence along the edge
        int bx = side > 0 ? 5 : w - 8;
        for (int x = 0; x < 3; x++) for (int y = 0; y < (x == 1 ? 2 : 1); y++) k.set(bx + x, y, 1, cut);
        for (int x = 0; x < w; x++) if (low[x][4] > 1 || (side > 0 ? x > 3 : x < w - 4) && low[x][4] > 0) if (x != cx) k.put(x, 0, 3, B(wood + "_fence"));
        k.job(cx + side * 2, 0, 1, facing(B("stonecutter"), Direction.NORTH), "mason", cx + side * 2, 0);
        k.set(cx + side * 3, 0, 1, Inside.barrel());
        lampPost(cx - side * 2, 1);
        k.doorAt(side > 0 ? 2 : w - 3, 0, BuildingCatalogue.DOOR_CART);
    }

    /** Bare rock as the wedges left it: the country's stone in level beds. */
    private BlockState face(int x, int y, int z) { return Math.floorMod(y, 3) == 0 ? l.p.rubble() : vein(x, y, z); }

    private void lantern(int x, int y, int z) { if (k.free(x, y, z) && Kit.full(k.at(x, y - 1, z))) k.set(x, y, z, B("lantern")); }

    /** Brickworks: the clay pit, the long drying roof with rows of raw bricks, the clamp kiln with its fire holes. */
    private void brickworks() {
        int w = k.w, d = k.d;
        trodden(0, 0, w - 1, d - 1);
        // drying roof on the left
        Box b = new Box(1, 1, 5, d - 2);
        for (Direction q : new Direction[]{Direction.EAST, Direction.WEST}) { sh.posts(f.face(b, q), 3, 4); sh.plate(f.face(b, q), 3, Wall.BOARDS); }
        for (Direction q : new Direction[]{Direction.NORTH, Direction.SOUTH}) sh.plate(f.face(b, q), 3, Wall.BOARDS);
        sh.roof(b, 4, false, false, 1, false);
        for (int z = 2; z < d - 2; z++) if (z % 3 != 1) for (int x : new int[]{2, 4}) { k.set(x, 0, z, B("mud_bricks")); if (k.h(x, 1, z) < 0.55) k.set(x, 1, z, bottom(B("mud_brick_slab"))); }
        for (int z : new int[]{3, d - 4}) { k.set(3, 2, z, hanging(B("lantern"))); k.put(3, 3, z, l.board); for (int x : new int[]{2, 4}) k.put(x, 3, z, Frame.log(l.post, Direction.Axis.X)); }
        // the kiln
        int kx = 8, kz = 1;
        Paint m = f.mix("bricks", "granite", 14, "mud_bricks", 10);
        for (int x = 0; x < 5; x++) for (int z = 0; z < 4; z++) for (int y = 0; y < 4; y++) {
            if (y == 3 && (x == 0 || x == 4)) { k.set(kx + x, 3, kz + z, stair(B("brick_stairs"), x == 0 ? Direction.EAST : Direction.WEST, false)); continue; }
            k.set(kx + x, y, kz + z, m.at(kx + x, y, kz + z));
        }
        for (int x : new int[]{1, 3}) {
            k.set(kx + x, 0, kz, B("campfire"));
            k.set(kx + x, 1, kz, stair(B("brick_stairs"), Direction.SOUTH, true));
            k.set(kx + x, -1, kz - 1, raw);
        }
        k.set(kx + 2, 4, kz + 2, B("bricks"));
        k.set(kx + 2, 5, kz + 2, B("campfire"));
        for (int x = 0; x < 3; x++) for (int y = 0; y < (x == 1 ? 2 : 1); y++) k.set(w - 2 - x, y, 6, B("bricks"));
        k.job(7, 0, 6, facing(B("stonecutter"), Direction.NORTH), "mason", 7, 5);
        // the clay pit
        for (int x = 7; x < w - 1; x++) for (int z = 8; z < d - 1; z++) {
            boolean rim = x == 7 || x == w - 2 || z == 8 || z == d - 2;
            k.set(x, -2, z, B("clay"));
            if (!rim || k.h(x, 1, z) < 0.35) k.set(x, -1, z, rim || k.h(x, 2, z) < 0.6 ? Frame.AIR : B("water")); else k.set(x, -1, z, B("clay"));
        }
        for (int x = 7; x < w - 1; x++) for (int z = 8; z < d - 1; z++) if (k.at(x, -1, z).is(B("water").getBlock())) for (Direction q : Frame.SIDES) if (k.free(x + q.getStepX(), -1, z + q.getStepZ())) { k.set(x, -1, z, B("clay")); break; }
        lampPost(6, d - 1);
        yard.woodpile(w - 1, 2, 3, Direction.EAST);
        k.doorAt(6, 0, BuildingCatalogue.DOOR_CART);
    }

    // ================================================================================================= wood and turf

    /** Charcoal burners: two smoking stacks under earth, wood set out for the next, a hut. */
    private void charcoal() {
        int w = k.w, d = k.d;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) { double q = k.h(x, 1, z); k.set(x, -1, z, B(q < 0.35 ? "coarse_dirt" : q < 0.6 ? "podzol" : "grass_block")); }
        boolean left = k.chance(0.5);
        Paint earth = f.mix("coarse_dirt", "podzol", 30, "rooted_dirt", 10);
        int n = 0;
        for (int[] at : new int[][]{{left ? 9 : 3, 3}, {left ? 8 : 4, 9}}) {
            double r = n++ == 0 ? 2.75 : 2.55;
            for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) for (int y = 0; y < 3; y++) if (x * x + z * z + 1.15 * y * y * 0.95 <= r * r) k.set(at[0] + x, y, at[1] + z, earth.at(at[0] + x, y, at[1] + z));
            k.set(at[0], 2, at[1], B("campfire").trySetValue(BlockStateProperties.SIGNAL_FIRE, false));
            for (int s = -1; s <= 1; s += 2) { k.set(at[0] + s, 0, at[1], Frame.log(B(wood + "_log"), Direction.Axis.Y)); }
        }
        int hx = left ? 0 : w - 6;
        k.view(hx, d - 7, 6, 6, Direction.NORTH, () -> {
            Box b = new Box(0, 0, 5, 5);
            sh.simple(b, 3, l.single == Wall.LIME || l.single == Wall.MUD ? l.single : Wall.LOGS, false, false, 0, false, true);
            sh.door(f.face(b, Direction.NORTH), 2, false);
            f.face(b, left ? Direction.EAST : Direction.WEST).set(left ? 3 : 2, 1, 0, l.pane);
            Room r = in.room(b.grow(-1), 0, 3);
            r.beds(k.s.type().beds(k.s.variant()));
            r.anywhere(B("chest"));
            in.lamps(r);
        });
        int px = left ? 1 : w - 5;
        for (int i = 0; i < 4; i++) for (int y = 0; y < (i == 0 || i == 3 ? 1 : 2); y++) for (int z = 1; z < 3; z++) k.set(px + i, y, z, Frame.log(B(wood + "_log"), Direction.Axis.Z));
        k.job(left ? 5 : w - 6, 0, 1, facing(B("fletching_table"), Direction.NORTH), "fletcher", left ? 5 : w - 6, 0);
        lampPost(left ? 5 : w - 6, 5);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** Sawmill: an open hall over the saw frame, a log on its carriage, the wheel over the water behind, boards in stacks. */
    private void sawmill() {
        int w = k.w, d = k.d, c = w / 2;
        trodden(0, 0, w - 1, d - 3);
        Box b = new Box(1, 2, w - 2, d - 3);
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) k.set(x, -1, z, l.floor.at(x, -1, z));
        Face back = f.face(b, Direction.SOUTH);
        sh.side(back, 0, 3, Wall.STONE, new boolean[back.n], Farm.filled(back.n), false);
        for (Direction q : new Direction[]{Direction.EAST, Direction.NORTH, Direction.WEST}) sh.posts(f.face(b, q), 4, 4);
        for (Direction q : new Direction[]{Direction.EAST, Direction.NORTH, Direction.WEST}) sh.plate(f.face(b, q), 4, Wall.BOARDS);
        sh.plate(back, 4, Wall.STONE);
        sh.roof(b, 5, true, false, 1, true);
        // the frame with its blades and the log that goes through it
        int z = (b.z0() + b.z1()) / 2;
        for (int s = -1; s <= 1; s += 2) for (int y = 0; y < 4; y++) k.set(c, y, z + s, l.post);
        for (int y = 1; y < 3; y++) k.set(c, y, z, y == 1 ? Frame.log(B("stripped_" + wood + "_log"), Direction.Axis.X) : B("iron_bars"));
        k.set(c, 3, z, Frame.log(l.post, Direction.Axis.Z));
        k.set(c, 0, z, l.fence);
        for (int i = 1; i < 4; i++) { k.set(c - i, 0, z, Frame.log(B("stripped_" + wood + "_log"), Direction.Axis.X)); k.set(c - i, 1, z, Frame.log(B(wood + "_log"), Direction.Axis.X)); k.set(c + i, 0, z, i % 2 == 1 ? l.fence : Frame.AIR); k.set(c + i, 1, z, top(B(wood + "_slab"))); }
        new Craft(sh).wheel(c, d - 1, d - 2);
        for (int zz = z + 1; zz < b.z1(); zz++) k.put(c, 2, zz, Frame.log(B("stripped_spruce_log"), Direction.Axis.Z));
        // boards in stacks, sawn ends to the street
        for (int i = 0; i < 2; i++) for (int y = 0; y < 3 - i; y++) for (int zz = 3; zz < 5; zz++) k.set(b.x1() - 1 - i, y, zz, B(wood + "_planks"));
        for (int i = 0; i < 2; i++) for (int y = 0; y < 2; y++) k.set(2 + i, y, 3, Frame.log(B(wood + "_log"), Direction.Axis.Z));
        k.job(2, 0, b.z1() - 1, facing(B("fletching_table"), Direction.EAST), "fletcher", 3, b.z1() - 1);
        k.put(b.x1() - 1, 0, b.z1() - 1, Inside.barrel());
        for (int x : new int[]{3, w - 4}) { k.put(x, 3, z - 1, hanging(B("lantern"))); k.put(x, 3, b.z1() - 1, hanging(B("lantern"))); }
        k.doorAt(c, 0, BuildingCatalogue.DOOR_CART);
    }

    /** Peat cutting: a trench in steps, the turves set up to dry in open stacks. */
    private void peat() {
        int w = k.w, d = k.d;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) { double q = k.h(x, 1, z); k.set(x, -1, z, B(q < 0.5 ? "grass_block" : q < 0.8 ? "podzol" : "moss_block")); }
        for (int x = 1; x < w - 1; x++) for (int z = 4; z < d - 1; z++) {
            int deep = Math.min(Math.min(x, w - 1 - x), z < 6 ? 1 : 2);
            for (int y = -4; y < 0; y++) k.set(x, y, z, y >= -deep ? Frame.AIR : y == -deep - 1 && k.h(x, 2, z) < 0.3 ? B("mud") : B("packed_mud"));
        }
        for (int i = 0; i < 4; i++) {
            int x = 1 + i * 3;
            if (i == 2) continue;
            for (int j = 0; j < 2; j++) { k.set(x + j, 0, 1 + (i & 1), B("packed_mud")); if (j == 0 || i == 0) k.set(x + j, 1, 1 + (i & 1), bottom(B("mud_brick_slab"))); }
        }
        k.set(7, 0, 1, Inside.barrel());
        k.set(7, 1, 1, B("lantern"));
        k.set(w - 1, 0, 5, l.fence);
        k.set(w - 1, 1, 5, B("lantern"));
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    // ================================================================================================= at the sea

    /** Salt pans: shallow beds edged with boards, the crust white where the sun has done its work, heaps and a store. */
    private void saltPans() {
        int w = k.w, d = k.d;
        trodden(0, 0, w - 1, d - 1);
        for (int i = 0; i < 3; i++) for (int j = 0; j < 2; j++) {
            int x0 = 1 + i * 5 - (i > 0 ? 1 : 0), z0 = 4 + j * 4;
            boolean dry = (i + j + (k.roll(71) < 0.5 ? 1 : 0)) % 3 == 0;
            for (int x = x0; x < x0 + 5 && x < w; x++) for (int z = z0; z < z0 + 4 && z < d; z++) {
                boolean rim = x == x0 || z == z0 || x == Math.min(w - 1, x0 + 4) || z == Math.min(d - 1, z0 + 3);
                k.set(x, -2, z, B("clay"));
                k.set(x, -1, z, rim ? l.board : dry ? B(k.h(x, 1, z) < 0.75 ? "calcite" : "smooth_quartz") : B("water"));
            }
        }
        for (int[] at : new int[][]{{6, 1}, {9, 2}}) heap(at[0], at[1], 1.9, 1.7, Frame.plain(B("calcite")), B("smooth_quartz_slab"));
        k.view(w - 4, 0, 4, 4, Direction.NORTH, () -> { lean(new Box(0, 0, 3, 3), 2); k.set(1, 0, 2, Inside.barrel()); k.set(2, 0, 2, Inside.barrel()); });
        k.set(1, 0, 1, l.fence);
        k.set(1, 1, 1, B("lantern"));
        k.set(2, 0, 2, B("cauldron"));
        k.doorAt(3, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** Frames of poles with split fish hung up by the tail. */
    private void fishRacks() {
        int w = k.w, d = k.d;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, -1, z, B(k.h(x, 1, z) < 0.5 ? "gravel" : l.p.arid() ? "sand" : k.h(x, 1, z) < 0.75 ? "coarse_dirt" : "grass_block"));
        BlockState pole = bottom(B("spruce_slab"));   // flat on the posts, the fish hangs from it
        for (int z : new int[]{2, 5}) for (int x = 1; x < w - 1; x++) {
            boolean post = (x - 1) % 4 == 0;
            for (int y = 0; y < 3; y++) if (post) k.set(x, y, z, l.fence);
            k.set(x, 3, z, pole);
            if (!post && k.h(x, 1, z) < 0.85) k.set(x, 2, z, B("hanging_roots"));
        }
        k.job(w - 1, 0, 0, Inside.barrel(), "fisherman", w - 2, 0);
        k.set(0, 0, 0, l.fence);
        k.set(0, 1, 0, B("lantern"));
        k.set(0, 0, d - 1, Inside.barrel());
        k.set(w - 1, 0, d - 1, l.fence);
        k.set(w - 1, 1, d - 1, B("lantern"));
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** A narrow, tall shed of dark boards by the shore for nets and oars. */
    private void netShed() {
        int w = k.w, d = k.d;
        Box b = new Box(1, 1, w - 2, d - 2);
        sh.simple(b, 4, l.single == Wall.LIME || l.single == Wall.MUD || l.single == Wall.STONE ? l.single : Wall.BOARDS, false, false, 1, false, true);
        sh.door(f.face(b, Direction.NORTH), b.w() / 2, false);
        f.face(b, Direction.EAST).set(3, 1, 0, l.pane);
        Room r = in.room(b.grow(-1), 0, 4);
        r.job(b.x1() - 1, b.z1() - 1, Inside.barrel(), "fisherman");
        r.anywhere(Inside.barrel());
        r.anywhere(B("chest"));
        r.anywhere(B("loom"));
        in.lamps(r);
        Face side = f.face(b, Direction.WEST);
        for (int i = 1; i < side.n - 1; i++) for (int y = 1; y < 3; y++) side.put(i, y, 1, facing(B("ladder"), Direction.NORTH));   // nets on their pegs
        k.put(0, 0, 0, Inside.barrel());
    }
}
