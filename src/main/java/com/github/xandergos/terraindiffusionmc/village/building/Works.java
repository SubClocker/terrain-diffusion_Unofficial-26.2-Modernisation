package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Cover;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import com.github.xandergos.terraindiffusionmc.village.building.Mass.Wing;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.hanging;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/** Works of fire and water without a room for people: kilns, smokehouses, wash houses, and sheds for boats. */
final class Works {
    private final Mass m;
    private final Kit k;
    private final Shell sh;
    private final Frame f;
    private final Look l;
    private final Inside in;
    private final int w, d;
    private final boolean dry;

    private Works(Mass m) {
        this.m = m;
        this.k = m.k;
        this.sh = m.sh;
        this.f = m.f;
        this.l = m.l;
        this.in = m.in;
        this.w = k.w;
        this.d = k.d;
        this.dry = l.t == Tradition.DESERT || l.t == Tradition.SAVANNA;
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        Works b = new Works(new Mass(new Shell(new Kit(s, c))));
        switch (s.type()) {
            case SMOKEHOUSE -> b.smokehouse();
            case WASH_HOUSE -> b.washHouse();
            case BOAT_SHED -> b.boatShed();
            default -> b.kiln();
        }
        b.k.flush();
    }

    private String pick(int choice, Object... of) { return Barn.pick(k, choice, of); }

    private double at(double weight, int wide, int deep) { return w >= wide && d >= deep ? weight : 0; }

    /** A lantern under a roof, on a rod where the roof is higher. */
    private void lamp(int x, int y, int z) {
        if (!k.free(x, y, z)) return;
        k.set(x, y, z, hanging(B("lantern")));
        for (int q = y + 1; q < y + 6 && k.free(x, q, z); q++) k.set(x, q, z, l.fence);
    }

    private void lampPost(int x, int z) {
        if (!k.free(x, 0, z)) return;
        k.put(x, 0, z, l.fence);
        k.put(x, 1, z, B("lantern"));
    }

    // ================================================================================================= kilns

    private Paint brick;
    private BlockState brickStair, brickSlab, brickWall;

    private void kiln() {
        boolean lime = l.p.rock() == Province.LIMESTONE && k.roll(411) < 0.6;
        boolean mud = dry, stone = !mud && (l.t == Tradition.HIGHLAND || l.t == Tradition.NORTH_COAST || l.t == Tradition.WET_HILLS) && k.roll(412) < 0.4;
        String rubble = Look.name(l.p.rubble());
        brick = mud ? f.mix("mud_bricks", "packed_mud", 25) : stone ? l.stone : k.roll(413) < 0.5 ? f.mix("bricks", rubble, 22) : f.mix("bricks", "granite", 14, "mud_bricks", 8);
        brickStair = mud ? B("mud_brick_stairs") : stone ? l.p.rubbleStairs() : B("brick_stairs");
        brickSlab = mud ? B("mud_brick_slab") : stone ? l.stoneSlab : B("brick_slab");
        brickWall = mud ? B("mud_brick_wall") : stone ? l.stoneWall : B("brick_wall");
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, -1, z, B(k.h(x, 1, z) < 0.4 ? "coarse_dirt" : k.h(x, 1, z) < 0.7 ? "gravel" : rubble));
        String form = lime && w > 8 ? "lime" : pick(410, "bottle", 1.6, "beehive", at(1.2, 9, 8), "clamp", at(l.t == Tradition.STEPPE || dry || l.t == Tradition.INLAND ? 1.8 : 0.8, 8, 7), "climbing", d >= 14 ? 6 : 0, "lime", at(l.t == Tradition.COAST || l.t == Tradition.HIGHLAND ? 1.4 : 0.6, 9, 9),
                "twin", at(1.6, 13, 8), "house", at(l.flat ? 0.6 : 1.2, 9, 9));
        switch (form) {
            case "beehive" -> beehive();
            case "clamp" -> clamp();
            case "climbing" -> climbing();
            case "lime" -> limeKiln();
            case "twin" -> twin();
            case "house" -> kilnHouse();
            default -> bottle(w / 2, (d + 1) / 2, Math.min(w, d - 1) / 2.0 - (w > 8 ? 0.9 : 0.4), 0);
        }
        // the potter's or brickmaker's place
        int[][] corners = {{0, 0}, {w - 1, 0}, {0, 1}, {w - 1, 1}, {0, d - 1}, {w - 1, d - 1}, {w - 1, 2}, {0, 2}};
        boolean flip = k.roll(414) < 0.5, done = false;
        int n = 0;
        for (int[] c : corners) {
            int x = flip ? w - 1 - c[0] : c[0], z = c[1], sx = x == 0 ? 1 : w - 2;
            if (!k.free(x, 0, z) || !k.free(x, 1, z)) continue;
            if (!done && k.free(sx, 0, z)) { k.job(x, 0, z, facing(B("stonecutter"), Direction.NORTH), "mason", sx, z); done = true; }
            else if (n == 0) { lampPost(x, z); n++; }
            else if (n < 4) { k.set(x, 0, z, form.equals("lime") ? B(n == 1 ? "calcite" : "diorite") : n == 1 || form.equals("clamp") ? B(dry ? "mud_bricks" : "bricks") : B("decorated_pot")); if (n == 1 && !form.equals("lime")) k.set(x, 1, z, bottom(brickSlab)); n++; }
        }
        if (n == 0) lampPost(w - 1, d - 1);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** The stoking hole of a kiln in the row z of its front. */
    private void mouth(int c, int z, int into) {
        for (int s = -1; s <= 1; s += 2) for (int y = 0; y < 2; y++) k.set(c + s, y, z, l.p.dressed());
        k.set(c, 2, z, l.p.dressed());
        k.set(c, 1, z, stair(l.p.dressedStairs(), Direction.SOUTH, true));
        k.set(c, 0, z, Frame.AIR);
        for (int q = 1; q <= into; q++) { k.set(c, 0, z + q, B("campfire")); k.set(c, 1, z + q, l.p.dressed()); }
    }

    /** A round kiln that narrows to a neck: squat, or drawn up tall like a bottle. */
    private void bottle(int cx, int cz, double r0, int shape) {
        double q = k.roll(415 + shape);
        int high = (int) Math.round(r0 * (q < 0.35 ? 1.6 : q < 0.7 ? 2.3 : 3.0)) + 1, a = (int) Math.ceil(r0);
        double neck = r0 > 2.5 ? 1.45 : 1.0, belly = 0.25 + 0.3 * k.roll(417 + shape);
        double[] r = new double[high + 1];
        for (int y = 0; y <= high; y++) {
            double t = Math.max(0, (y / (double) high - belly) / (1 - belly));
            r[y] = neck + (r0 - neck) * (0.5 + 0.5 * Math.cos(Math.PI * Math.min(1, t * 1.05)));
        }
        for (int y = 0; y <= high; y++) for (int x = -a; x <= a; x++) for (int z = -a; z <= a; z++) {
            double e = Math.hypot(x, z);
            if (e <= r[y] + 0.1) k.set(cx + x, y, cz + z, (y < 2 ? l.stone : brick).at(cx + x, y, cz + z));
        }
        // a ledge where the body draws in, and the smoke
        for (int y = 2; y < high; y++) for (int x = -a; x <= a; x++) for (int z = -a; z <= a; z++) {
            double e = Math.hypot(x, z);
            if (e <= r[y - 1] + 0.1 && e > r[y] + 0.1 && k.h(cx + x, y, cz + z) < 0.9) {
                Direction in = Math.abs(x) > Math.abs(z) ? x < 0 ? Direction.EAST : Direction.WEST : z < 0 ? Direction.SOUTH : Direction.NORTH;
                k.put(cx + x, y, cz + z, y % 2 == 0 ? stair(brickStair, in, false) : bottom(brickSlab));
            }
        }
        k.set(cx, high, cz, B("campfire"));
        for (Direction s : Frame.SIDES) if (neck > 1.2) k.set(cx + s.getStepX(), high + 1, cz + s.getStepZ(), k.roll(419 + shape) < 0.5 ? brickWall : bottom(brickSlab));
        int z0 = (int) Math.ceil(cz - r0 - 0.1);
        mouth(cx, z0, 1);
    }

    /** A low dome with several fires round its foot and a chimney of its own. */
    private void beehive() {
        double r = Math.min(w - 2, d - 2) / 2.0, cx = w / 2, cz = d / 2.0 + 0.5;
        r = Math.min(r, 4.3);
        int c = (int) cx, zc = (int) cz, a = (int) Math.ceil(r);
        for (int x = -a; x <= a; x++) for (int z = -a; z <= a; z++) {
            double q = Math.hypot(x, z);
            if (q > r) continue;
            double h = 1.6 + 0.62 * Math.sqrt(Math.max(0, r * r - q * q));
            int t = (int) Math.floor(h);
            for (int y = 0; y < t; y++) k.set(c + x, y, zc + z, (y == 0 ? l.stone : brick).at(c + x, y, zc + z));
            k.set(c + x, t, zc + z, h - t > 0.5 ? brick.at(c + x, t, zc + z) : bottom(brickSlab));
        }
        int z0 = (int) Math.ceil(zc - r);
        mouth(c, z0, 1);
        for (int s = -1; s <= 1; s += 2) {   // side fires
            int x = c + s * (int) Math.floor(r);
            k.set(x, 0, zc, B("campfire"));
            k.set(x, 1, zc, stair(brickStair, s < 0 ? Direction.EAST : Direction.WEST, true));
        }
        int sx = k.roll(416) < 0.5 ? 0 : w - 1, high = 4 + (int) (k.roll(417) * 3);
        sx = sx == 0 ? Math.max(0, c - a) : Math.min(w - 1, c + a);
        int sz = Math.min(d - 1, zc + a);
        for (int y = 0; y < high; y++) k.set(sx, y, sz, y == 0 ? l.p.dressed() : brick.at(sx, y, sz));
        k.set(sx, high, sz, B("campfire"));
        k.set(c, (int) Math.floor(1.6 + 0.62 * r) + 1, zc, bottom(brickSlab));
    }

    /** Raw bricks stacked to a block with fire channels through it and earth on top: it is the kiln and the ware at once. */
    private void clamp() {
        int bw = Math.min(w - 2, 5 + 2 * (int) (k.roll(415) * 2.99)), bd = Math.min(d - 3, 4 + (int) (k.roll(416) * 3)), high = 3 + (int) (k.roll(417) * 2.4);
        int x0 = (w - bw) / 2, z0 = d - 1 - bd;
        String raw = dry ? "packed_mud" : "mud_bricks", burnt = dry ? "mud_bricks" : "bricks";
        for (int y = 0; y < high; y++) {
            int e = y > 1 ? (y - 1) / 2 : 0;
            for (int x = x0 + e; x < x0 + bw - e; x++) for (int z = z0 + e; z < z0 + bd - (y > 2 ? 1 : 0); z++) k.set(x, y, z, B((y & 1) == 0 && k.h(x, y, z) < 0.8 ? burnt : k.h(x, y, z) < 0.5 ? raw : burnt));
        }
        for (int x = x0 + 1; x < x0 + bw - 1; x += 2) {   // fire channels
            k.set(x, 0, z0, B("campfire"));
            k.set(x, 1, z0, B(burnt));
        }
        int e = high > 2 ? (high - 2) / 2 : 0;
        for (int x = x0 + e; x < x0 + bw - e; x++) for (int z = z0 + e; z < z0 + bd - 1; z++) {
            boolean smoke = (x - x0) % 3 == 1 && (z - z0) % 2 == 1;
            if (k.free(x, high, z)) k.set(x, high, z, smoke ? B("campfire") : k.h(x, 9, z) < 0.6 ? bottom(B("mud_brick_slab")) : B("coarse_dirt"));
        }
        // boards against the wind on one side, bricks drying in rows
        for (int z = z0; z < z0 + bd; z++) { int x = k.roll(418) < 0.5 ? x0 - 1 : x0 + bw; if (x > 0 && x < w - 1) for (int y = 0; y < 2; y++) k.put(x, y, z, Kit.shutter(l.trap, x < x0 ? Direction.WEST : Direction.EAST)); }
        for (int x = 1; x < w - 1; x++) if (x != w / 2 && k.h(x, 3, 1) < 0.6) k.put(x, 0, 1, bottom(B("mud_brick_slab")));
    }

    /** Chambers one above the other up a slope, the fire of the first warming all; its slope is built where the ground has none. */
    private void climbing() {
        int c = w / 2, n = (d - 3) / 3, half = w > 8 ? 2 : 1;
        boolean roofed = k.roll(415) < 0.6;
        for (int j = 0; j < n; j++) for (int q = 0; q < 3; q++) {
            int z = 2 + 3 * j + q, y0 = j;
            for (int x = c - half; x <= c + half; x++) {
                int e = half - Math.abs(x - c);
                for (int y = 0; y < y0; y++) k.set(x, y, z, l.stone.at(x, y, z));
                boolean end = q == 2 && j < n - 1 || q == 0 && j == 0;
                for (int y = y0; y < y0 + 2; y++) k.set(x, y, z, brick.at(x, y, z));
                if (e == 0) k.set(x, y0 + 2, z, stair(brickStair, x < c ? Direction.EAST : Direction.WEST, false));
                else { k.set(x, y0 + 2, z, brick.at(x, y0 + 2, z)); k.set(x, y0 + 3, z, e == half ? q == 1 ? brick.at(x, y0 + 3, z) : bottom(brickSlab) : bottom(brickSlab)); }
            }
            // a shoulder of earth on both sides
            for (int s = -1; s <= 1; s += 2) for (int o = 1; o <= Math.max(0, y0); o++) {
                int x = c + s * (half + o), h = y0 - o;
                if (x < 1 || x > w - 2) continue;
                boolean edge = x == 1 || x == w - 2 || j == n - 1 && q == 2 || o == y0;
                for (int y = 0; y <= h; y++) k.set(x, y, z, y == h ? B(dry ? "packed_mud" : "grass_block") : edge ? l.stone.at(x, y, z) : B("coarse_dirt"));
            }
            if (q == 1) for (int s = -1; s <= 1; s += 2) {   // the walled-up side doors
                int x = c + s * half;
                k.set(x, y0, z, B(dry ? "packed_mud" : "mud_bricks"));
                k.set(x, y0 + 1, z, B(dry ? "packed_mud" : "mud_bricks"));
            }
        }
        mouth(c, 1, 1);
        k.set(c, 0, 2, B("campfire"));
        int zb = 2 + 3 * n;
        if (zb < d) for (int x = c - half; x <= c + half; x++) {
            for (int y = 0; y < n + 2; y++) k.set(x, y, zb, brick.at(x, y, zb));
            k.set(x, n + 2, zb, (x - c & 1) == 0 ? B("campfire") : brickWall);
        }
        if (roofed) for (int j = 0; j < n; j++) {
            int y = j + 5, z = 2 + 3 * j;
            for (int s = -1; s <= 1; s += 2) { int x = c + s * (half + 1); for (int q = 0; q < y; q++) if (k.free(x, q, z + 1)) k.set(x, q, z + 1, q == 0 ? l.p.dressed() : l.post); else if (q == y - 1) k.set(x, q, z + 1, l.post); }
            for (int x = c - half - 2; x <= c + half + 2; x++) for (int q = 0; q < 3; q++) if (x >= 0 && x < w) {
                int e = half + 2 - Math.abs(x - c);
                k.put(x, y + e / 2, z + q, l.flat ? bottom(l.boardSlab) : (e & 1) == 0 ? bottom(l.tile.slab().at(x, y, z + q)) : top(l.tile.slab().at(x, y, z + q)));
            }
            for (int x = c - half - 1; x <= c + half + 1; x++) k.put(x, y, z + 1, Frame.log(l.post, Direction.Axis.X));
        }
    }

    /** A stone shaft built into a bank: charged from the top over a ramp, drawn below through a deep arch. */
    private void limeKiln() {
        int c = w / 2, high = 5 + (int) (k.roll(415) * 2), half = w > 10 ? 4 : 3, z0 = 2;
        for (int x = 0; x < w; x++) for (int z = z0; z < d; z++) {   // the bank
            int s = Math.abs(x - c), h = Math.min(high - 1, high + 1 - Math.max(0, s - 2) - Math.max(0, z - z0 - 5));
            if (h < 0 || z == z0 && s > half) continue;
            boolean edge = z == z0 || x == 0 || x == w - 1 || z == d - 1;   // held by walls where it does not run out on the ground
            for (int y = 0; y <= h; y++) k.set(x, y, z, y == h && z > z0 ? B(dry ? "coarse_dirt" : "grass_block") : edge ? l.stone.at(x, y, z) : B("dirt"));
        }
        for (int x = c - half; x <= c + half; x++) for (int y = 0; y <= high; y++) {   // the front wall leans back a little at the ends
            int s = Math.abs(x - c), h = high - Math.max(0, s - 2) * 1;
            if (y > h) continue;
            k.set(x, y, z0, s == half || s == 2 && y < 3 ? l.p.dressed() : l.stone.at(x, y, z0));
            if (y == h) k.set(x, y + 1, z0, bottom(l.stoneSlab));
        }
        for (int x = c - 1; x <= c + 1; x++) for (int y = 0; y < 3; y++) for (int z = z0; z < z0 + 2; z++) k.set(x, y, z, Frame.AIR);
        for (int z = z0; z < z0 + 2; z++) { k.set(c - 1, 2, z, stair(l.p.dressedStairs(), Direction.WEST, true)); k.set(c + 1, 2, z, stair(l.p.dressedStairs(), Direction.EAST, true)); k.set(c, 3, z, l.p.dressed()); k.set(c - 1, 3, z, l.p.dressed()); k.set(c + 1, 3, z, l.p.dressed()); for (int y = 0; y < 3; y++) { k.set(c - 2, y, z, l.p.dressed()); k.set(c + 2, y, z, l.p.dressed()); } }
        for (int x = c - 1; x <= c + 1; x++) for (int y = 0; y < 3; y++) k.set(x, y, z0 + 2, x == c && y == 0 ? B("campfire") : y == 0 ? B("calcite") : l.p.dressed());
        // shaft head
        int zc = z0 + 4;
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            boolean mid = x == 0 && z == 0;
            for (int y = high - 2; y <= high; y++) k.set(c + x, y, zc + z, mid ? y == high - 1 ? B("campfire") : y == high ? Frame.AIR : l.p.rubble() : l.stone.at(c + x, y, zc + z));
            if (!mid) k.set(c + x, high + 1, zc + z, x != 0 && z != 0 ? l.stoneWall : bottom(l.stoneSlab));
        }
        for (int i = 0; i < 3; i++) k.put(c - half + (i == 2 ? 2 * half : i), 0, 1, B(i == 1 ? "diorite" : "calcite"));
        lampPost(c + 2, 1);
    }

    /** Two kilns with a drying roof between them. */
    private void twin() {
        double r = Math.min(2.4, (d - 2) / 2.0);
        bottle(2, d / 2 + 1, r, 0);
        bottle(w - 3, d / 2 + 1, r, 20);
        Box b = new Box(5, 2, w - 6, d - 2);
        if (b.w() < 3) return;
        for (int x : new int[]{b.x0(), b.x1()}) for (int z : new int[]{b.z0(), b.z1()}) for (int y = 0; y < 3; y++) k.set(x, y, z, y == 0 ? l.p.dressed() : l.post);
        roof(b, 3);
        for (int z = b.z0() + 1; z < b.z1(); z += 2) for (int x = b.x0() + 1; x < b.x1(); x++) { k.put(x, 0, z, top(l.boardSlab)); if (k.h(x, 1, z) < 0.7) k.put(x, 1, z, B("decorated_pot")); }
        lamp(w / 2, 2, b.z0());
    }

    private void roof(Box b, int y) {
        if (l.flat || l.turf) { for (int x = Math.max(0, b.x0() - 1); x <= Math.min(w - 1, b.x1() + 1); x++) for (int z = Math.max(0, b.z0() - 1); z <= Math.min(d - 1, b.z1() + 1); z++) k.put(x, y, z, bottom(l.boardSlab)); return; }
        sh.cover(y, false, new Shell.Part(b, b.w() >= b.d(), sh.ends(), 1, 1));
    }

    /** A kiln standing half inside a shed on posts, its neck through the roof. */
    private void kilnHouse() {
        Box b = new Box(1, 1, w - 2, d - 2);
        Wing g = m.add(b, 4, l.single == Wall.LIME || l.single == Wall.MUD ? l.single : Wall.STONE).open(Direction.NORTH).roof(b, true, sh.ends()).floor(f.mix("coarse_dirt", "gravel", 40));
        g.windows = false;
        if (k.roll(418) < 0.5) g.open(Direction.EAST);
        if (k.roll(419) < 0.5) g.open(Direction.WEST);
        g.ceiling = false;
        m.build();
        int c = w / 2, z = d - 4;
        for (int y = 0; y < 3; y++) for (int x = -2; x <= 2; x++) for (int q = -1; q <= 1; q++) {
            if (Math.abs(x) == 2 && (y == 2 || q == -1)) continue;
            k.set(c + x, y, z + q, (y == 0 ? l.stone : brick).at(c + x, y, z + q));
        }
        for (int x = -1; x <= 1; x++) k.set(c + x, 3, z, x == 0 ? brick.at(c, 3, z) : stair(brickStair, x < 0 ? Direction.EAST : Direction.WEST, false));
        mouth(c, z - 1, 1);
        f.chimney(c, z, 4, l, 2);
        Room r = m.floor(g);
        for (int i = 0; i < 4; i++) r.anywhere(B("decorated_pot"));
        r.anywhere(B("clay"));
        m.lights(g, r);
    }

    // ================================================================================================= smokehouses

    private void smokehouse() {
        double stone = l.t == Tradition.HIGHLAND || l.t == Tradition.NORTH_COAST || l.t == Tradition.COAST ? 1.2 : 0.2;
        switch (pick(420, "tower", at(1.2, 6, 6), "louvre", at(l.flat || l.turf ? 0 : 1.6, 6, 6), "round", at(dry ? 1.6 : stone, 6, 6), "frames", l.t == Tradition.TROPICS || l.t == Tradition.SAVANNA || l.t == Tradition.COAST ? 1.8 : 0.6, "lean", at(1, 6, 6), "small", w < 6 ? 2 : 0)) {
            case "louvre" -> smokeBox(3, false, true);
            case "round" -> smokeRound();
            case "frames" -> frames();
            case "lean" -> smokeBox(4, true, false);
            case "small" -> smokeBox(3, false, false);
            default -> smokeBox(5, false, false);
        }
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    private Wall black() { return l.single == Wall.LIME || l.single == Wall.MUD ? l.single : l.single == Wall.LOGS ? Wall.LOGS : k.roll(421) < 0.25 ? Wall.STONE : Wall.BOARDS; }

    /** A closed chamber: high, or with a slatted ridge that lets the smoke out. */
    private void smokeBox(int high, boolean pent, boolean louvre) {
        Box b = w < 6 ? new Box(0, 1, w - 1, d - 1) : new Box(1, 1, w - 2, d - 2);
        Wall q = black();
        Wing g = m.add(b, high, q).roof(b, w > d, sh.ends()).floor(Frame.plain(l.p.rubble()));
        g.windows = g.ceiling = false;
        if (pent && !l.flat) g.pent(Direction.NORTH);
        m.build();
        for (Direction s : Frame.SIDES) {
            Face a = f.face(b, s);
            for (int i = 2; i < a.n - 1; i += 2) a.set(i, high - 1, 0, l.fence);
            for (int i = 0; i < a.n; i++) { a.paint(i, 0, l.stone); if (high > 4 && k.roll(422) < 0.6) a.paint(i, 1, l.stone); }
        }
        if (louvre) {   // the slatted ridge
            boolean along = w > d;
            int cx = (b.x0() + b.x1()) / 2, cz = (b.z0() + b.z1()) / 2, y = 0;
            for (int x = cx - 1; x <= cx + 1; x++) for (int z = cz - 1; z <= cz + 1; z++) if (k.roofUnderY(x, z) != Integer.MAX_VALUE) y = Math.max(y, k.roofTopY(x, z));
            for (int x = cx - 1; x <= cx + 1; x++) for (int z = cz - 1; z <= cz + 1; z++) {
                boolean e = x != cx || z != cz;
                for (int j = y - 2; j <= y + 1; j++) if (j > high && (j >= k.roofTopY(x, z) || !e)) k.set(x, j, z, e ? j == y + 1 ? l.fence : l.board : Frame.AIR);
            }
            f.roofs(l.tile, new Roof(cx - 2, cz - 2, cx + 2, cz + 2, y + 2, 1, 0, along ? new Direction[]{Direction.NORTH, Direction.SOUTH} : new Direction[]{Direction.WEST, Direction.EAST}));
        }
        Face n = f.face(b, Direction.NORTH);
        sh.door(n, n.n > 4 && k.roll(423) < 0.5 ? n.n - 2 : 1, false);
        int c = (b.x0() + b.x1()) / 2, cz = Math.min(b.z1() - 1, (b.z0() + b.z1()) / 2 + 1);
        if (b.w() > 4) { k.set(c, -1, cz, B("bricks")); k.set(c, 0, cz, B("campfire")); }
        for (int z = b.z0() + 1; z < b.z1(); z += 2) for (int x = b.x0() + 1; x < b.x1(); x++) k.set(x, Math.min(3, high), z, Frame.log(l.post, Direction.Axis.X));
        Room r = in.room(b.grow(-1), 0, 3);
        r.keep(c, cz - 1);
        for (Direction s : new Direction[]{Direction.SOUTH, Direction.EAST, Direction.WEST}) { int[] at = r.wallSpot(s); if (at != null && r.job(at[0], at[1], facing(B("smoker"), s.getOpposite()), "butcher")) break; }
        r.anywhere(Inside.barrel());
        for (int x = b.x0() + 1; x < b.x1(); x += 3) lamp(x, 2, b.z0() + 1);
        if (w > 5) wood(w - 1, 2, d - 2);
    }

    /** Split wood stacked against a side. */
    private void wood(int x, int z0, int z1) {
        BlockState s = Frame.log(B(l.p.wood().equals("bamboo") ? "oak_log" : l.p.wood() + "_log"), Direction.Axis.X);
        for (int z = z0; z < z1; z++) for (int y = 0; y < 2; y++) if (y == 0 || k.h(x, y, z) < 0.6) k.put(x, y, z, s);
    }

    /** A round smoke hut of stone or clay with a hole at the top. */
    private void smokeRound() {
        double r = Math.min(w, d) / 2.0 - 0.6, cx = (w - 1) / 2.0, cz = (d - 1) / 2.0;
        Paint p = l.single == Wall.LIME || l.single == Wall.MUD ? l.infill : l.stone;
        BlockState slab = l.single == Wall.LIME || l.single == Wall.MUD ? l.infillSlab : l.stoneSlab;
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            double q = Math.hypot(x - cx, z - cz);
            if (q > r) continue;
            k.set(x, -1, z, l.p.rubble());
            for (int y = 0; y < 3; y++) k.set(x, y, z, q <= r - 1.05 ? Frame.AIR : p.at(x, y, z));
        }
        f.dome(cx, cz, r, 3, k.roll(421) < 0.5 ? 1.2 : 0.8, new Cover(Frame.plain(slab), Frame.plain(slab), p, top(slab)));
        int c = (int) cx, z0 = (int) Math.ceil(cz - r);
        Face a = f.new Face(c - 1, z0, 3, Direction.NORTH);
        for (int i = 0; i < 3; i++) for (int y = 0; y < 3; y++) if (i != 1 || y == 2) a.paint(i, y, l.quoin);
        f.door(a, 1, 0, l.door, false);
        for (int z = z0 - 1; z >= 0; z--) k.set(c, -1, z, l.p.rubble());
        int y = k.roofTopY(c, (int) cz);
        k.set(c, y, (int) cz, B("campfire"));
        Room q = in.room(new Box(c - 1, z0 + 1, (int) Math.floor(cx + 1), (int) Math.floor(cz + 1)), 0, 3);
        q.keep(c, z0 + 1);
        for (Direction s : new Direction[]{Direction.SOUTH, Direction.EAST, Direction.WEST}) { int[] at = q.wallSpot(s); if (at != null && q.job(at[0], at[1], facing(B("smoker"), s.getOpposite()), "butcher")) break; }
        lamp(c, 2, (int) cz);
    }

    /** Poles for fish and meat over a long fire pit, a light roof above against the rain. */
    private void frames() {
        Box b = w < 6 ? new Box(0, 1, w - 1, d - 1) : new Box(1, 1, w - 2, d - 2);
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, -1, z, B(k.h(x, 1, z) < 0.5 ? "coarse_dirt" : "gravel"));
        for (int x : new int[]{b.x0(), b.x1()}) for (int z : new int[]{b.z0(), (b.z0() + b.z1()) / 2, b.z1()}) for (int y = 0; y < 4; y++) k.set(x, y, z, y == 0 ? l.p.dressed() : l.post);
        for (int z : new int[]{b.z0() + 1, b.z1() - 1}) for (int x = b.x0() + 1; x < b.x1(); x++) k.set(x, 2, z, l.fence);
        for (int s : new int[]{b.x0(), b.x1()}) for (int z = b.z0() + 1; z < b.z1(); z++) k.put(s, 2, z, l.fence);
        int cz = (b.z0() + b.z1()) / 2;
        for (int x = b.x0() + 1; x < b.x1(); x++) { k.set(x, -1, cz, B("cobblestone")); k.set(x, 0, cz, x % 2 == 0 ? B("campfire") : bottom(l.stoneSlab)); k.set(x, 3, cz, Frame.log(l.post, Direction.Axis.X)); }
        if (l.flat || l.turf || k.roll(421) < 0.4) for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.put(x, 4, z, (x + z) % 7 == 3 ? Frame.AIR : bottom(l.boardSlab));
        else sh.cover(4, false, new Shell.Part(b, w >= d, sh.ends(), 1, 1));
        k.job(b.x0() + 1, 0, b.z1(), facing(B("smoker"), Direction.NORTH), "butcher", b.x0() + 1, b.z1() - 1);
        k.put(b.x1() - 1, 0, b.z1(), Inside.barrel());
        lamp((b.x0() + b.x1()) / 2, 3, b.z0());
    }

    // ================================================================================================= wash houses

    private void washHouse() {
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) k.set(x, -1, z, f.mix(Look.name(l.p.rubble()), Look.name(l.p.dressed()), 25).at(x, -1, z));
        switch (pick(430, "hall", 1.6, "lean", l.flat ? 0 : 1, "open", dry || l.t == Tradition.COAST ? 1.8 : 0.8, "patio", at(l.t == Tradition.COAST || l.t == Tradition.INLAND || dry || l.t == Tradition.TROPICS ? 2 : 0.8, 9, 9))) {
            case "lean" -> washHall(true);
            case "open" -> openBasin();
            case "patio" -> patio();
            default -> washHall(false);
        }
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_FRONT);
    }

    /** A basin of dressed stone, sloping slabs to beat the linen on along its front. */
    private void basin(Box b) {
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) {
            boolean rim = !b.inside(x, z), corner = (x == b.x0() || x == b.x1()) && (z == b.z0() || z == b.z1());
            k.set(x, -1, z, l.p.rubble());
            Direction to = z == b.z0() ? Direction.SOUTH : z == b.z1() ? Direction.NORTH : x == b.x0() ? Direction.EAST : Direction.WEST;
            boolean slope = !corner && (x + z & 1) == 0 && k.free(x - to.getStepX(), 0, z - to.getStepZ());
            k.set(x, 0, z, !rim ? B("water") : slope ? stair(l.stoneStair, to, false) : l.quoin.at(x, 0, z));
        }
    }

    /** Water runs from a stone in the wall. */
    private void spout(int x, int z, Direction out) {
        k.set(x, 1, z, l.quoin.at(x, 1, z));
        k.set(x, 2, z, l.p.dressed());
        k.put(x + out.getStepX(), 1, z + out.getStepZ(), facing(B("lever"), out).trySetValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.ATTACH_FACE, net.minecraft.world.level.block.state.properties.AttachFace.WALL));
    }

    /** A roof over the basin, on posts or on arches, closed at the back. */
    private void washHall(boolean lean) {
        Box b = new Box(1, 1, w - 2, d - 2);
        Wing g = m.add(b, k.roll(431) < 0.5 ? 3 : 4, l.single == Wall.LIME || l.single == Wall.MUD ? l.single : Wall.STONE).open(Direction.NORTH).roof(b, w >= d, sh.ends()).floor(f.mix(Look.name(l.p.dressed()), Look.name(l.p.rubble()), 30));
        if (k.roll(432) < 0.7) g.open(Direction.EAST, Direction.WEST);
        g.windows = g.ceiling = false;
        m.pillars = k.roll(433) < (l.t == Tradition.COAST || l.flat ? 0.8 : 0.3);
        if (lean) g.pent(Direction.NORTH);
        m.build();
        Box q = new Box(b.x0() + (b.w() > 7 ? 2 : 1), b.z0() + 2, b.x1() - (b.w() > 7 ? 2 : 1), b.z1() - (b.d() > 7 ? 2 : 1));
        if (q.d() < 3) q = new Box(q.x0(), b.z1() - 3, q.x1(), b.z1() - 1);
        basin(q);
        spout(w / 2, b.z1(), Direction.NORTH);
        for (int x = b.x0() + 1; x < b.x1(); x += Math.max(3, b.w() - 4)) lamp(x, 2, b.z0() + 1);
        lamp(w / 2, 2, b.z1() - 1);
        Room r = m.floor(g);
        r.anywhere(Inside.barrel());
        line(g);
    }

    /** Linen on a line between two posts. */
    private void line(Wing g) { if (d > 9) for (int x = 2; x < w - 2; x++) if (k.free(x, 2, d - 1) && x % 2 == 0) k.put(x, 2, d - 1, facing(B("white_wall_banner"), Direction.SOUTH)); }

    /** A basin under the sky inside a low wall. */
    private void openBasin() {
        int high = 1 + (int) (k.roll(431) * 2);
        for (int x = 0; x < w; x++) for (int z = 0; z < d; z++) {
            boolean e = x == 0 || x == w - 1 || z == d - 1, gate = z == 0;
            if (!e || gate) continue;
            int h = z == d - 1 ? high + 1 + (Math.abs(2 * x - w + 1) < 4 ? 1 : 0) : high;
            for (int y = 0; y < h; y++) k.set(x, y, z, (x + z) % 5 == 0 || x == 0 && z == d - 1 || x == w - 1 && z == d - 1 ? l.quoin.at(x, y, z) : (l.single == Wall.LIME || l.single == Wall.MUD) && y > 0 ? l.infill.at(x, y, z) : l.stone.at(x, y, z));
            k.set(x, h, z, bottom(l.stoneSlab));
        }
        basin(new Box(2, 2, w - 3, d - 2));
        spout(w / 2, d - 1, Direction.NORTH);
        for (int x : new int[]{0, w - 1}) { k.set(x, 0, 0, l.quoin.at(x, 0, 0)); k.set(x, 1, 0, k.roll(432) < 0.5 ? l.stoneWall : l.quoin.at(x, 1, 0)); k.set(x, 2, 0, B("lantern")); }
        if (w > 10) k.put(1, 0, d - 2, Inside.barrel());
    }

    /** A covered walk round a basin that lies open to the sky. */
    private void patio() {
        boolean pillars = k.roll(433) < 0.6;
        int high = 4;
        for (int x = 1; x < w - 1; x++) for (int z = 1; z < d - 1; z++) {
            int e = Math.min(Math.min(x - 1, w - 2 - x), Math.min(z - 1, d - 2 - z));
            if (e == 0) {
                boolean corner = (x == 1 || x == w - 2) && (z == 1 || z == d - 2), door = z == 1 && (x - 1) % 3 != 0 && x != w - 2;
                for (int y = 0; y < high; y++) if (!door || y > 2) k.set(x, y, z, corner || z == 1 ? l.quoin.at(x, y, z) : (l.single == Wall.LIME || l.single == Wall.MUD) && y > 0 ? l.infill.at(x, y, z) : l.stone.at(x, y, z));
                k.set(x, high, z, l.flat ? l.infill.at(x, high, z) : l.tile.full().at(x, high, z));
                k.set(x, high + 1, z, bottom(l.flat ? l.infillSlab : l.tile.slab().at(x, high + 1, z)));
            } else if (e <= 2) {
                k.set(x, high, z, l.flat ? top(l.boardSlab) : e == 1 ? top(l.tile.slab().at(x, high, z)) : bottom(l.tile.slab().at(x, high, z)));
                boolean post = e == 2 && (x == 3 || x == w - 4 || (x - 3) % 3 == 0) && (z == 3 || z == d - 4 || (z - 3) % 3 == 0) && (x == 3 || x == w - 4 || z == 3 || z == d - 4);
                if (post) for (int y = 0; y < high; y++) k.set(x, y, z, pillars ? y == 0 || y == 3 ? l.quoin.at(x, y, z) : l.stoneWall : y == 0 ? l.p.dressed() : l.post);
            }
        }
        Box b = new Box(4, 4, w - 5, d - 5);
        if (b.w() >= 3 && b.d() >= 3) basin(b);
        else for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z <= b.z1(); z++) k.set(x, -1, z, B("water"));
        lamp(2, 3, 2);
        lamp(w - 3, 3, d - 3);
        lamp(w - 3, 3, 2);
        lamp(2, 3, d - 3);
        k.put(2, 0, d - 3, Inside.barrel());
    }

    // ================================================================================================= boat sheds

    /** Shed for boats, open to the water behind: of boards, of slats, of stone under turf, or only a roof on posts. */
    private void boatShed() {
        int n = w > 11 ? 2 : 1;
        double q = k.roll(440);
        Tradition t = l.t;
        String wall = pick(441, "boards", t == Tradition.TROPICS || dry ? 0.5 : 1.6, "slats", 0.8, "stone", t == Tradition.NORTH_COAST || t == Tradition.HIGHLAND || t == Tradition.COAST ? 1.5 : 0.4, "open", t == Tradition.TROPICS || t == Tradition.SAVANNA ? 2 : 0.4, "clay", l.single == Wall.LIME || l.single == Wall.MUD ? 1.5 : 0);
        Box b = new Box(q < 0.5 && w > 7 ? 1 : 0, 1, w - (q < 0.5 && w > 7 ? 2 : 1), d - 1);
        int high = w > 7 && k.roll(442) < 0.6 ? 4 : 3;
        for (int x = b.x0(); x <= b.x1(); x++) for (int z = 1; z < d; z++) k.set(x, -1, z, B(k.h(x, 1, z) < 0.5 ? "gravel" : "coarse_dirt"));
        for (Direction s : new Direction[]{Direction.EAST, Direction.WEST}) {
            Face a = f.face(b, s);
            int[] p = Frame.posts(a.n, 3);
            for (int i = 0; i < a.n; i++) for (int y = 0; y < high; y++) {
                boolean post = Frame.has(p, i);
                switch (wall) {
                    case "stone" -> a.paint(i, y, i == 0 || i == a.n - 1 ? l.quoin : l.stone);
                    case "clay" -> a.paint(i, y, y == 0 ? l.foot : l.infill);
                    case "open" -> { if (post) a.set(i, y, 0, y == 0 ? l.p.dressed() : l.post); else if (y == high - 1) a.set(i, y, 0, l.fence); }
                    case "slats" -> { if (y == 0) a.paint(i, 0, l.plinth); else a.set(i, y, 0, post ? l.post : (y & 1) == 0 ? l.fence : l.board); }
                    default -> { if (y == 0) a.paint(i, 0, l.plinth); else a.set(i, y, 0, post ? l.post : y == 2 && i % 3 == 1 ? l.fence : l.boards.at(i, y, 0)); }
                }
            }
            sh.plate(a, high, wall.equals("stone") ? Wall.STONE : wall.equals("clay") ? l.single : Wall.BOARDS);
        }
        for (int z : new int[]{1, d - 1}) for (int x = b.x0(); x <= b.x1(); x++) k.set(x, high, z, Frame.log(l.post, Direction.Axis.X));
        if (n == 2) for (int z = 1; z < d; z += Math.max(2, (d - 2) / 3)) for (int y = 0; y < high; y++) k.set(w / 2, y, z, y == 0 ? l.p.dressed() : l.post);
        if (k.roll(443) < 0.45 && !wall.equals("open")) {   // the land side closed by boards with a door
            Face a = f.face(b, Direction.NORTH);
            for (int i = 1; i < a.n - 1; i++) for (int y = 0; y < high; y++) if (!Kit.full(a.at(i, y, 0))) { if (y == 0) a.paint(i, y, l.plinth); else a.set(i, y, 0, y == high - 1 && i % 2 == 0 ? l.fence : l.boards.at(i, y, 0)); }
            for (int i = a.n / 2 - 1; i <= a.n / 2; i++) for (int y = 0; y < 2; y++) a.set(i, y, 0, Frame.AIR);
            if (n == 2) for (int y = 0; y < high; y++) a.set(a.n / 2 - 1, y, 0, y < 2 ? Frame.AIR : l.board);
        }
        if (l.flat) sh.flat(b, java.util.List.of(), high, false);
        else if (n == 2 && k.roll(444) < 0.5) sh.cover(high + 1, false, new Shell.Part(new Box(b.x0(), 1, w / 2, d - 1), false, Shell.GABLE, 1, 0), new Shell.Part(new Box(w / 2, 1, b.x1(), d - 1), false, Shell.GABLE, 1, 0));
        else sh.cover(high + 1, false, new Shell.Part(b.x0() == 0 ? new Box(1, 1, w - 2, d - 1) : b, false, k.roll(445) < 0.75 ? Shell.GABLE : Shell.HALF, 1, 0));
        if (b.x0() == 0 && !l.flat) for (int z = 1; z < d; z++) for (int x : new int[]{0, w - 1}) if (k.roofUnderY(x, z) == Integer.MAX_VALUE) k.put(x, high + 1, z, bottom(l.boardSlab));
        for (int i = 0; i < n; i++) {
            int c = n == 1 ? w / 2 : i == 0 ? (b.x0() + w / 2) / 2 : (w / 2 + b.x1() + 1) / 2;
            for (int z = 1; z < d; z++) for (int s = -1; s <= 1; s += 2) k.set(c + s, -1, z, Frame.log(l.post, Direction.Axis.Z));
            if (i == 0 || k.roll(446) < 0.6) boat(c, i == 1 != k.roll(447) < 0.35);
            else { k.put(c, 0, d - 3, Inside.barrel()); k.put(c + 1, 0, d - 3, Inside.barrel()); }
        }
        k.job(b.x0() + 1, 0, 2, Inside.barrel(), "fisherman", b.x0() + 2, 2);
        k.put(b.x1() - 1, 0, 2, Inside.barrel());
        k.put(b.x1() - 1, 1, 2, B("lantern"));
        lamp(n == 1 ? w / 2 : w / 2 - 1, high - 1, d - 2);
        lamp(n == 1 ? w / 2 : w / 2 + 1, high - 1, 1);
        k.doorAt(w / 2, 0, BuildingCatalogue.DOOR_CART);
    }

    /** A boat on the slip, or turned keel up for tarring. */
    private void boat(int c, boolean over) {
        String wood = k.pick("spruce", "oak", "dark_oak");
        BlockState hull = B(wood + "_stairs"), side = B(wood + "_slab");
        int z0 = 4, z1 = Math.min(d - 2, z0 + 3 + (int) (k.roll(448) * 3));
        for (int z = z0; z <= z1; z++) {
            boolean bow = z == z0, stern = z == z1;
            if (over) {
                k.set(c, 0, z, bow ? stair(hull, Direction.SOUTH, false) : stern ? stair(hull, Direction.NORTH, false) : B(wood + "_planks"));
                if (!bow && !stern) { k.set(c - 1, 0, z, stair(hull, Direction.EAST, false)); k.set(c + 1, 0, z, stair(hull, Direction.WEST, false)); k.set(c, 1, z, bottom(side)); }
                continue;
            }
            k.set(c, 0, z, bow ? stair(hull, Direction.NORTH, true) : stern ? stair(hull, Direction.SOUTH, true) : bottom(side));
            if (!bow) { k.set(c - 1, 0, z, stair(hull, Direction.WEST, true)); k.set(c + 1, 0, z, stair(hull, Direction.EAST, true)); }
            if (bow || z == (z0 + z1 + 1) / 2) k.set(c, 1, z, bottom(side));
        }
    }
}
