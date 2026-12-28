package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Cover;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * What people have put up beside a road to stop at: a light in a niche on a post, a chapel with a porch to sit out the rain, a round one, a spring
 * under a roof. Variant 0 of the type, the plain open chapel, is drawn by {@link Worship}.
 */
final class Wayside {
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final int w, d, c;

    Wayside(Kit k) {
        this.k = k;
        this.sh = new Shell(k);
        this.f = sh.f;
        this.l = sh.l;
        this.w = k.w;
        this.d = k.d;
        this.c = w / 2;
    }

    static void draw(BuildingSite s, BuildingCanvas canvas) {
        Wayside b = new Wayside(new Kit(s, canvas));
        b.inner(s.variant());
        b.k.flush();
    }

    /** Draws variant {@code v} in the current view. */
    void inner(int v) {
        switch (v) {
            case 1 -> niche();
            case 2 -> porch();
            case 3 -> rotunda();
            default -> spring();
        }
    }

    private boolean wood() { return l.t == Tradition.BOREAL || l.t == Tradition.NORTH_COAST || l.t == Tradition.TROPICS; }

    /** Walls of the region that suit one small room. */
    private Wall wall() {
        return l.t == Tradition.BOREAL ? Wall.LOGS : l.single == Wall.LIME || l.single == Wall.MUD ? l.single : l.t == Tradition.TROPICS || l.t == Tradition.NORTH_COAST ? Wall.BOARDS : Wall.STONE;
    }

    private BlockState candles(int n) { return B("white_candle").trySetValue(BlockStateProperties.CANDLES, n).trySetValue(BlockStateProperties.LIT, true); }

    // ================================================================================================= a niche on a post

    /** Three by three: a pillar with a light in a niche under a roof of its own, in timber countries a lantern between two posts. */
    private void niche() {
        k.doorAt(1, 0, BuildingCatalogue.DOOR_FRONT);
        for (int x = 0; x < 3; x++) k.set(x, -1, 1, l.p.dressed());
        k.set(1, -1, 0, l.p.dressed());
        if (wood()) {
            for (int s = 0; s < 3; s += 2) { k.set(s, 0, 1, l.stoneWall); for (int y = 1; y < 3; y++) k.set(s, y, 1, l.fence); }
            k.set(1, 0, 1, l.p.dressed());
            k.set(1, 1, 1, candles(2));
            for (int x = 0; x < 3; x++) k.set(x, 3, 1, Frame.log(l.post, Direction.Axis.X));
            k.set(1, 2, 1, hanging(B("lantern")));
            for (int z = 0; z < 3; z += 2) for (int x = 0; x < 3; x++) k.set(x, 3, z, stair(l.tile.stair().at(x, 3, z), z == 0 ? Direction.SOUTH : Direction.NORTH, false));
            for (int x = 0; x < 3; x++) k.set(x, 4, 1, bottom(l.tile.slab().at(x, 4, 1)));
            return;
        }
        // a foot, a ledge in front of the opening, the light behind it, a gable on top
        boolean clay = l.flat || l.single == Wall.MUD;
        // one kind of stone and one of tile: so small a thing was put up in one go
        Paint body = l.infill == null ? l.stone : clay ? Frame.plain(l.infill.at(1, 1, 1)) : l.single == Wall.LIME && k.roll(1) < 0.5 ? l.infill : l.stone;
        body = Frame.plain(body.at(1, 1, 2));
        BlockState foot = l.plinth.at(1, 0, 2), post = l.quoin.at(0, 1, 1), tiles = l.tile.stair().at(1, 3, 1), ridge = l.tile.slab().at(1, 4, 1);
        boolean columns = !clay && k.roll(2) < 0.5;   // slim pillars stand at the opening, or the sides are solid
        for (int x = 0; x < 3; x++) for (int y = 0; y < 3; y++) k.set(x, y, 2, y == 0 ? foot : body.at(x, y, 2));
        for (int x = 0; x < 3; x += 2) for (int y = 0; y < 3; y++) k.set(x, y, 1, y == 0 ? foot : columns ? l.stoneWall : clay ? body.at(x, y, 1) : post);
        k.set(1, 0, 1, l.p.dressed());
        k.set(1, 1, 1, candles(3));
        for (int x = 0; x < 3; x++) k.set(x, 0, 0, stair(l.p.dressedStairs(), Direction.SOUTH, false));
        if (clay) {
            for (int z = 1; z < 3; z++) for (int x = 0; x < 3; x++) k.set(x, 3, z, x == 1 ? body.at(1, 3, z) : bottom(l.infillSlab));
            for (int z = 1; z < 3; z++) k.set(1, 4, z, bottom(l.infillSlab));
            return;
        }
        for (int z = 1; z < 3; z++) {
            for (int s = -1; s <= 1; s += 2) k.set(1 + s, 3, z, stair(tiles, s < 0 ? Direction.EAST : Direction.WEST, false));
            k.set(1, 3, z, body.at(1, 3, z));
            k.set(1, 4, z, bottom(ridge));
        }
    }

    // ================================================================================================= a chapel with a porch

    /** Five by nine: a closed room of three by three behind a door, before it a roofed porch with a bench on either side. */
    private void porch() {
        Box b = new Box(0, 4, w - 1, d - 1), all = new Box(0, 1, w - 1, d - 1);
        Wall q = wall();
        f.floor(new Box(0, 0, w - 1, 4), -1, l.stone);
        f.floor(b, -1, Frame.plain(l.p.dressed()));
        sh.simple(all, 3, q, false, false, 1, false, false);
        // the front part of the walls opens: a low wall with posts on it
        for (int z = 1; z < 4; z++) for (int x = 0; x < w; x++) for (int y = 0; y < 4; y++) {
            boolean side = x == 0 || x == w - 1, post = side && z == 1;
            if (y == 3 && tiled(x, y, z)) continue;   // a low roof lies on the posts itself
            if (y == 3 && (side || z == 1)) { k.set(x, y, z, Frame.log(l.post, side && z > 1 ? Direction.Axis.Z : Direction.Axis.X)); continue; }
            k.set(x, y, z, post ? y == 0 ? l.plinth.at(x, y, z) : l.post : side && y == 0 ? l.plinth.at(x, y, z) : Frame.AIR);
        }
        Face front = f.face(b, Direction.NORTH);
        for (int i = 1; i < front.n - 1; i++) for (int y = 0; y < 4; y++) if (y < 3 || !tiled(b.x0() + i, 3, b.z0())) front.paint(i, y, q == Wall.STONE ? l.stone : q == Wall.LOGS ? Frame.plain(Frame.log(l.post, Direction.Axis.X)) : q == Wall.BOARDS || l.infill == null ? Frame.plain(l.board) : l.infill);
        sh.door(front, c, k.roll(2) < 0.5);
        for (int s = -1; s <= 1; s += 2) for (int z = 2; z < 4; z++) k.set(c + s, 0, z, stair(l.boardStair, s < 0 ? Direction.WEST : Direction.EAST, false));
        k.set(c, 3, 2, Frame.log(l.post, Direction.Axis.X));
        for (int s = -1; s <= 1; s += 2) if (!tiled(c + s, 3, 2)) k.set(c + s, 3, 2, Frame.log(l.post, Direction.Axis.X));
        k.set(c, 2, 2, hanging(B("lantern")));
        Face back = f.face(b, Direction.SOUTH);
        for (int y = 1; y < 3; y++) back.set(c, y, 0, l.pane);
        Room r = new Inside(sh).room(b.grow(-1), 0, 3);
        r.keep(c, 5);
        r.put(c, d - 2, l.p.dressed());
        r.on(c, d - 2, candles(3));
        r.put(c - 1, d - 2, k.flowerPot());
        for (int s = -1; s <= 1; s += 2) r.put(c + s, 6, stair(l.boardStair, s < 0 ? Direction.WEST : Direction.EAST, false));
        r.lamp(c, 6);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** A stair or slab of the roof lies here. */
    private boolean tiled(int x, int y, int z) { BlockState b = k.at(x, y, z); return !b.isAir() && !Kit.full(b); }

    // ================================================================================================= a round chapel

    /** Nine across its eaves: a round wall with a door and narrow windows under a cone of tiles, in dry countries under a dome. */
    private void rotunda() {
        double r = 3.35;
        int cz = 5, high = 4;
        Paint body = l.infill != null && (l.single == Wall.LIME || l.single == Wall.MUD || l.flat) ? l.infill : wood() ? Frame.plain(l.board) : l.stone;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            double e = Math.hypot(x - c, z - cz);
            if (e >= r) continue;
            k.set(x, -1, z, l.p.dressed());
            boolean shell = e >= r - 1.05;
            for (int y = 0; y < high; y++) k.set(x, y, z, !shell ? Frame.AIR : (y == 0 ? l.plinth : body).at(x, y, z));
        }
        Cover m = l.flat ? new Cover(Frame.plain(l.infillSlab), Frame.plain(l.infillSlab), l.infill, l.infillSlab) : l.tile;
        if (l.flat || l.t == Tradition.STEPPE) f.dome(c, cz, r, high, 0.8, m); else f.cone(c, cz, r + 0.9, high, 2, m);
        for (int s = -1; s <= 1; s += 2) for (int y = 1; y < 3; y++) k.set(c + 3 * s, y, cz, l.flat ? l.bars : l.pane);
        for (int y = 1; y < 3; y++) k.set(c, y, cz + 3, l.flat ? l.bars : l.pane);
        k.set(c, 2, 2, l.p.dressed());
        f.door(f.new Face(c, 2, 1, Direction.NORTH), 0, 0, l.door, k.roll(2) < 0.5);
        k.doorAt(c, 0, BuildingCatalogue.DOOR_FRONT);
        for (int z = 0; z < 2; z++) k.set(c, -1, z, l.p.dressed());
        k.set(c, 0, cz + 2, l.p.dressed());
        k.set(c, 1, cz + 2, candles(4));
        for (int s = -1; s <= 1; s += 2) {
            k.set(c + 2 * s, 0, cz, stair(l.boardStair, s < 0 ? Direction.WEST : Direction.EAST, false));
            k.set(c + 2 * s, 0, cz + 1, stair(l.boardStair, s < 0 ? Direction.WEST : Direction.EAST, false));
        }
        int up = high;
        while (up < high + 6 && k.free(c, up, cz)) up++;
        k.set(c, 3, cz, hanging(B("lantern")));
        for (int y = 4; y < up; y++) k.set(c, y, cz, B("iron_chain"));
        int t = k.roofTopY(c, cz);
        k.set(c, t, cz, m.full().at(c, t, cz));
        k.set(c, t + 1, cz, l.stoneWall);
    }

    // ================================================================================================= a spring

    /** Five by five: a spout in a wall over a stone basin under a roof on two posts; a bench, a lamp. */
    private void spring() {
        for (int x = 0; x < 5; x++) for (int z = 1; z < 5; z++) k.set(x, -1, z, l.stone.at(x, -1, z));
        for (int x = 0; x < 5; x++) for (int y = 0; y < 3; y++) k.set(x, y, 4, x == 0 || x == 4 ? l.quoin.at(x, y, 4) : l.stone.at(x, y, 4));
        // the basin: a trough three long, water in the middle, a rim to drink from
        for (int x = 1; x < 4; x++) { k.set(x, -1, 3, l.p.dressed()); k.set(x, 0, 3, x == 2 ? B("water_cauldron").trySetValue(BlockStateProperties.LEVEL_CAULDRON, 3) : l.p.dressed()); }
        k.set(2, 1, 4, B(switch (l.p.rock()) { case VOLCANIC -> "chiseled_deepslate"; case SANDSTONE -> l.p.stone().equals("red_sandstone") ? "chiseled_red_sandstone" : "chiseled_sandstone"; case LIMESTONE -> "chiseled_quartz_block"; default -> "chiseled_stone_bricks"; }));
        k.set(2, 1, 3, Kit.facing(B("tripwire_hook"), Direction.NORTH));   // the spout
        k.set(1, 1, 3, candles(2));
        for (int x = 0; x < 5; x += 4) {
            k.set(x, 0, 1, l.plinth.at(x, 0, 1));
            for (int y = 1; y < 3; y++) k.set(x, y, 1, l.post);
            for (int z = 1; z < 5; z++) k.set(x, 3, z, Frame.log(l.post, Direction.Axis.Z));
        }
        for (int x = 1; x < 4; x++) { k.set(x, 3, 1, Frame.log(l.post, Direction.Axis.X)); k.set(x, 3, 4, Frame.log(l.post, Direction.Axis.X)); }
        k.set(0, 0, 2, stair(l.boardStair, Direction.WEST, false));
        k.set(0, 0, 3, stair(l.boardStair, Direction.WEST, false));
        if (l.flat) for (int x = 0; x < 5; x++) for (int z = 1; z < 5; z++) k.set(x, 4, z, bottom(l.boardSlab));
        else {
            f.roofs(l.tile, new Roof(0, 0, 4, 4, 4, l.pitch, 0, Direction.NORTH, Direction.SOUTH));
            for (int x = 0; x < 5; x += 4) f.upToRoof(f.face(new Box(0, 1, 4, 4), x == 0 ? Direction.WEST : Direction.EAST), 4, Frame.plain(l.board), l.boardSlab);
        }
        k.set(2, 3, 2, Frame.log(l.post, Direction.Axis.X));
        k.set(1, 3, 2, Frame.log(l.post, Direction.Axis.X));
        k.set(3, 3, 2, Frame.log(l.post, Direction.Axis.X));
        k.set(2, 2, 2, hanging(B("lantern")));
        k.doorAt(2, 0, BuildingCatalogue.DOOR_FRONT);
    }
}
