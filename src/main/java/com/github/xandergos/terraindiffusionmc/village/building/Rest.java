package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;

/**
 * Where the dead of a place lie: rows of plain stones on either side of a path, behind a low wall, a hedge or pales. The smallest is a
 * plain yard, which also fits beside a church; the others have a small chapel at the end of the path. The rows fill up from the far end;
 * how far depends on the size of the place, and the free graves are places of the kind {@link BuildingCatalogue#PLACE_GRAVE}, in their order.
 */
final class Rest {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final int w, d, c;
    private final boolean dry, timber;

    private Rest(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
        this.w = k.w;
        this.d = k.d;
        this.c = w / 2;
        this.dry = l.t == Tradition.DESERT || l.t == Tradition.SAVANNA;
        this.timber = l.t == Tradition.BOREAL || l.t == Tradition.NORTH_COAST || l.t == Tradition.TROPICS;
    }

    static void draw(BuildingSite s, BuildingCanvas canvas) {
        Rest b = new Rest(new Kit(s, canvas));
        b.yard();
        b.k.flush();
    }

    private void yard() {
        boolean sand = l.t == Tradition.DESERT, chapel = d > 14, large = w > 16;
        BlockState ground = B(sand ? "sand" : dry ? "coarse_dirt" : "grass_block");
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) { if (sand) k.set(x, -2, z, B("sandstone")); k.set(x, -1, z, ground); }
        Box b = chapel ? new Box(c - 2, d - 7, c + 2, d - 3) : null;
        int end = chapel ? b.z0() : d - 3, cross = large ? (d - 7) / 2 : -9;
        edge(large || chapel && k.roll(4) < 0.4);
        // the path, worn at its edges, and one across a large yard
        for (int z = 0; z < end; z++) for (int x = c - 1; x <= c + 1; x++) if (x == c || z < 2 || z > end - 3 || k.h(x, 3, z) < 0.35) k.set(x, -1, z, x == c ? l.stone.at(x, -1, z) : B(sand ? "sandstone" : dry ? "coarse_dirt" : "gravel"));
        if (large) for (int x = 2; x < w - 2; x++) if (Math.abs(x - c) > 1 && k.h(x, 4, cross) < 0.85) k.set(x, -1, cross, B(sand ? "sandstone" : dry ? "coarse_dirt" : "gravel"));
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
        if (chapel) chapel(b);
        else {   // a seat at the end of the path
            for (int x = c - 1; x <= c + 1; x++) k.set(x, 0, end + 1, stair(l.boardStair, Direction.SOUTH, false));
        }
        // trees: one, or three in a large yard
        boolean left = k.roll(2) < 0.5;
        List<int[]> trees = new ArrayList<>();
        trees.add(new int[]{left ? 2 : w - 3, d - 4});
        if (large) { trees.add(new int[]{left ? w - 3 : 2, d - 4}); trees.add(new int[]{left ? w - 3 : 2, 5}); }
        for (int[] t : trees) {
            k.set(t[0], -1, t[1], B("grass_block"));
            if (k.tree(t[0], 0, t[1], l.t)) continue;
            BlockState leaf = B("azalea_leaves").trySetValue(BlockStateProperties.PERSISTENT, true);
            for (int y = 0; y < 2; y++) k.set(t[0], y, t[1], leaf);
        }
        // the graves in their order: from the far end to the gate, from the path outwards
        List<int[]> graves = new ArrayList<>();
        for (int z = d - 3; z > 3; z -= 3) for (int o = 2; c + o < w - 2; o += 2) for (int s = left ? -1 : 1, i = 0; i < 2; i++, s = -s) {
            int x = c + s * o;
            boolean no = Math.abs(z - cross) < 2 || Math.abs(z - 1 - cross) < 1 || chapel && z > b.z0() - 2 && o < 4 || k.h(x, 5, z) < 0.12;
            for (int[] t : trees) no |= Math.abs(x - t[0]) < 3 && Math.abs(z - t[1]) < 3;
            if (!no) graves.add(new int[]{x, z});
        }
        int used = (int) Math.min(graves.size() * 0.85, 3 + k.s.settlementSize() * 0.4);
        for (int i = 0; i < graves.size(); i++) {
            int x = graves.get(i)[0], z = graves.get(i)[1];
            if (i < used) grave(x, z);
            else {
                k.mark(BuildingCatalogue.PLACE_GRAVE, x, 0, z);
                if (!dry && k.h(x, 10, z) < 0.35) k.set(x, 0, z - 1, B(k.h(x, 11, z) < 0.8 ? "short_grass" : "oxeye_daisy"));
            }
        }
        k.set(left ? c + 2 : c - 2, 0, 2, B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 2));   // for the flowers
    }

    /** One small room with a light. */
    private void chapel(Box b) {
        Wall q = Chapels.wall(l);
        sh.simple(b, 3, q, false, false, 1, false, true);
        if (l.flat) Chapels.rim(k, l, b, 3);
        Face front = f.face(b, Direction.NORTH);
        sh.door(front, front.n / 2, k.roll(1) < 0.5);
        if (q == Wall.LOGS) front.set(front.n / 2, 2, 0, Frame.log(l.log, Direction.Axis.X));   // no white block under the white plate: the two would make a sign
        for (Direction e : new Direction[]{Direction.EAST, Direction.WEST}) f.face(b, e).set(2, 1, 0, l.flat ? l.bars : l.pane);
        Room r = new Inside(sh).room(b.grow(-1), 0, 3, new int[]{c, b.z0() + 1});
        r.keep(c, b.z0() + 2);
        r.put(c, b.z1() - 1, l.p.dressed());
        r.on(c, b.z1() - 1, B("white_candle").trySetValue(BlockStateProperties.CANDLES, 3).trySetValue(BlockStateProperties.LIT, true));
        for (int o = -1; o <= 1; o += 2) r.put(c + o, b.z0() + 2, stair(l.boardStair, o < 0 ? Direction.WEST : Direction.EAST, false));
        r.put(c - 1, b.z1() - 1, k.flowerPot());
        r.lamp(c, b.z0() + 2);
    }

    /** What closes the yard: dry stones, a hedge or pales, with a gap at the path between two posts, or under a small roof. */
    private void edge(boolean roofed) {
        double q = k.roll(3);
        int kind = timber ? q < 0.65 ? 2 : 0 : !dry && q < 0.25 ? 1 : 0;   // 0 stones, 1 hedge, 2 pales
        BlockState leaf = B(l.t == Tradition.TROPICS ? "jungle_leaves" : l.t == Tradition.INLAND ? "oak_leaves" : "azalea_leaves").trySetValue(BlockStateProperties.PERSISTENT, true);
        for (int x = 0; x < w; x++) for (int z = 1; z < d; z++) {
            if (x > 0 && x < w - 1 && z > 1 && z < d - 1 || z == 1 && x == c) continue;
            boolean post = z == 1 && Math.abs(x - c) == 1, corner = (x == 0 || x == w - 1) && (z == 1 || z == d - 1);
            if (post) {
                k.set(x, 0, z, kind == 2 && !roofed ? l.post : l.quoin.at(x, 0, z));
                k.set(x, 1, z, roofed ? l.post : kind == 2 ? l.fence : l.stoneWall);
                k.set(x, 2, z, roofed ? l.post : B("lantern"));
            } else if (kind == 1) k.set(x, 0, z, leaf);
            else if (kind == 2) k.set(x, 0, z, corner ? l.post : l.fence);
            else if (corner || k.h(x / 3, 7, z / 3) < 0.6) { k.set(x, 0, z, l.stone.at(x, 0, z)); if (k.h(x, 8, z) < 0.9) k.set(x, 1, z, bottom(l.stoneSlab)); }
            else k.set(x, 0, z, l.stoneWall);
        }
        if (!roofed) return;
        for (int x = c - 1; x <= c + 1; x++) {
            k.set(x, 3, 1, Frame.log(l.post, Direction.Axis.X));
            for (int z = 0; z < 3; z += 2) k.set(x, 3, z, l.flat ? bottom(l.boardSlab) : stair(l.tile.stair().at(x, 3, z), z == 0 ? Direction.SOUTH : Direction.NORTH, false));
            k.set(x, 4, 1, l.flat ? bottom(l.boardSlab) : bottom(l.tile.slab().at(x, 4, 1)));
        }
        k.set(c, 2, 1, hanging(B("lantern")));
    }

    /** A stone at the head, the ground before it raised and planted, or a slab over all of it. */
    private void grave(int x, int z) {
        double q = k.h(x, 6, z), u = k.h(x, 7, z);
        boolean old = k.h(x, 8, z) < 0.3 + 0.15 * l.age;
        if (timber && q < 0.4) k.set(x, 0, z, B(old ? "spruce_fence" : "dark_oak_fence"));   // a post of wood
        else if (q < 0.5) k.set(x, 0, z, old && !dry ? B("mossy_cobblestone_wall") : l.stoneWall);
        else if (q < 0.92) k.set(x, 0, z, stair(old && !dry ? B("mossy_cobblestone_stairs") : l.stoneStair, Direction.SOUTH, false));
        else k.set(x, 0, z, l.p.dressed());
        if (u < 0.25) k.set(x, 0, z - 1, bottom(l.stoneSlab));
        else if (dry) { k.set(x, -1, z - 1, B(l.t == Tradition.DESERT ? "sandstone" : "coarse_dirt")); if (u < 0.6) k.set(x, 0, z - 1, bottom(l.infill == null ? l.stoneSlab : l.infillSlab)); }
        else {
            k.set(x, -1, z - 1, B(u < 0.45 ? "podzol" : u < 0.7 ? "coarse_dirt" : "grass_block"));
            String[] plants = {"azure_bluet", "oxeye_daisy", "lily_of_the_valley", "white_tulip", "short_grass", "moss_carpet", "fern", "cornflower"};
            if (u > 0.35) k.set(x, 0, z - 1, B(plants[(int) (k.h(x, 9, z) * plants.length)]));
        }
    }
}
