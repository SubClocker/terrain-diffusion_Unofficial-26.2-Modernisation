package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.village.building.Frame.Box;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Face;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Paint;
import com.github.xandergos.terraindiffusionmc.village.building.Frame.Roof;
import com.github.xandergos.terraindiffusionmc.village.building.Look.Wall;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.github.xandergos.terraindiffusionmc.village.building.Kit.B;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.bottom;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.facing;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.stair;
import static com.github.xandergos.terraindiffusionmc.village.building.Kit.top;

/**
 * The houses of two and three storeys: a stone ground floor for stores, animals or a shop, a light timber living floor above it,
 * and a tiled, shingled or flat roof. The body ({@link Body}), the heights of the storeys, what stands out from the front
 * (jetty, bays, balcony) and the form of the roof are chosen one by one, each by the habits of the region, so they multiply. How the
 * living floor is walled comes from {@link Look}:
 * <ul>
 *   <li>wet hills (Rize, Trabzon, Adjara): a fine dark lattice filled with stone and lime, long rows of tall windows;</li>
 *   <li>warm coast (Nessebar, Sozopol, Sinop): dark weatherboard on brackets over rubble with courses of brick;</li>
 *   <li>inland (Safranbolu, Amasya, Kastamonu): limewashed or brick-filled frame, bays on brackets, shutters.</li>
 * </ul>
 *
 * <p>The design is rolled in stages with dice of their own: masses, roof, openings, stairs and rooms never ask for wealth or
 * repair, so a house that is done up or runs down keeps its walls, doors, floors and stairs.
 */
final class House {
    /** Plans of the house. */
    enum Body {
        /** One block. */
        BLOCK,
        /** A lean-to along one side: kitchen, byre or wood store. */
        LEAN,
        /** A wing of one storey with a roof of its own. */
        WING,
        /** An L: one half stands back, in the angle a stone stair goes up to the living floor. */
        SETBACK,
        /** A lean-to along the back. */
        REAR,
        /** An open gallery along the whole front of the living floor, under the main roof. */
        GALLERY,
        /** The same over one half of the front. */
        CORNER_GALLERY,
        /** The ground floor stands back behind posts. */
        ARCADE,
        /** The room over the door stands on posts before the front. */
        PORTICO,
        /** A cart passage through the ground floor to the yard. */
        PASSAGE,
        /** One part a storey lower with a roof terrace. */
        TERRACE
    }

    /** A storey above the ground floor: first row of its walls, the beam on top of them. */
    record Level(int floor, int beam) {
    }

    final Kit k;
    final Shell sh;
    final Frame f;
    final Look l;
    final Inside in;
    final BuildingType type;
    final boolean joinL, joinR;

    /** Set by callers that want a plain block without wings. */
    boolean plain;
    /** Rows before the front wall. */
    int front = 2;
    /** The side with the door when the house stands along a yard (null: the front). */
    Direction yard;

    private Body body = Body.BLOCK;
    /** Clear height of the ground floor. */
    private int ground = 3;
    private final List<Level> levels = new ArrayList<>();
    /** Ground floor and upper floors of the main part; a second part (wing, lean-to, terrace) and its upper floor. */
    private Box low, up, low2, up2;
    /** Open gallery of the top floor (cells of the floor), stands before its room. */
    private Box gallery;
    private boolean left, jetty, across;
    /** Door cell on the front face. */
    private int doorX;
    /** Bays standing out from the front, their depth, whether they carry a gable. */
    private final List<Box> bays = new ArrayList<>();
    private boolean bayGable;
    /** Balcony: columns, full width under the roof or small and open. */
    private int[] balcony;
    private boolean fullBalcony;
    private int ends;
    private List<Box> lows;
    private Paint floors;
    private Annex annex;

    House(Kit k) {
        this(new Shell(k));
    }

    House(Shell sh) {
        this.k = sh.k;
        this.sh = sh;
        this.f = sh.f;
        this.l = sh.l;
        this.in = new Inside(sh);
        this.type = k.s.type();
        this.joinL = k.s.joinLeft();
        this.joinR = k.s.joinRight();
    }

    static void draw(BuildingSite s, BuildingCanvas c) {
        new House(new Kit(s, c)).build();
    }

    private void build() {
        draw();
        k.stage(30);
        new Yard(sh).garden();
        k.flush();
    }

    /** Everything but the garden (also used for the house of a courtyard or an inn). */
    void draw() {
        k.stage(1);
        masses();
        k.stage(2);
        storeysBelow();
        beams();
        if (cut != Cut.NONE) cut();
        for (Level v : levels) storeyAbove(v);
        if (gallery != null) gallery();
        k.stage(3);
        covering();
        if (across) sh.fireWall(up);
        if (turret) turret();
        k.stage(4);
        openings();
        if (body == Body.SETBACK) porchStair();
        k.stage(5);
        inside();
        k.stage(6);
        outside();
    }

    private Level first() { return levels.get(0); }

    private Level last() { return levels.get(levels.size() - 1); }

    // ================================================================================================= masses

    /** The way through belongs to a public lane. */
    private boolean lane() { return type == BuildingType.PASSAGE_HOUSE; }

    /** What the corner of a corner house looks like at the ground: a cell cut off, three cells, a porch on a post, or square. */
    private enum Cut { NONE, ONE, THREE, PORCH }

    private Cut cut = Cut.NONE;
    private boolean turret;

    /** Side of the second street: -1 left, 1 right, 0 none. */
    private int corner() { return type != BuildingType.CORNER_HOUSE && (type != BuildingType.TAVERN || k.s.side() == 0) ? 0 : k.s.side() == 'R' ? 1 : -1; }

    /** Corner houses that keep no shop: a good half of them is a tavern with its door at the corner. */
    private boolean cornerTavern() { return type == BuildingType.CORNER_HOUSE && k.roll(191) >= 0.7 && k.roll(607) < 0.6; }

    private boolean shopHouse() { return type == BuildingType.SHOP_HOUSE || type == BuildingType.CORNER_HOUSE && k.roll(191) < 0.7; }

    private boolean town() { return lane() || corner() != 0 || type == BuildingType.ROW_HOUSE || type == BuildingType.SHOP_HOUSE || joinL || joinR; }

    /** Picks a body by weights; those that do not fit the plot have none. */
    private Body choose(Box all) {
        int bw = all.w(), bd = all.d();
        boolean town = town(), wide = bw >= 11 && !town, tall = l.t == Tradition.COAST || l.t == Tradition.INLAND || l.t == Tradition.WET_HILLS;
        double[] q = new double[Body.values().length];
        q[Body.BLOCK.ordinal()] = town ? 1.4 : 1;
        if (l.flat) {
            if (wide) q[Body.TERRACE.ordinal()] = 2.4;
            if (bd >= 9 && bw >= 9 && !town) q[Body.GALLERY.ordinal()] = 0.7;
            if (bd >= 9) q[Body.ARCADE.ordinal()] = 0.35;
        } else {
            boolean porches = l.t != Tradition.STEPPE && l.t != Tradition.SAVANNA && l.t != Tradition.BOREAL && l.t != Tradition.NORTH_COAST;
            if (wide) {
                q[Body.LEAN.ordinal()] = 0.9;
                q[Body.SETBACK.ordinal()] = 0.7;
                if (bw >= 12) q[Body.WING.ordinal()] = 0.6;
                if (bw >= 12) q[Body.PASSAGE.ordinal()] = type == BuildingType.FARMHOUSE ? 1 : tall ? 0.35 : 0.1;
                if (bd >= 10) q[Body.REAR.ordinal()] = 0.5;
                if (porches) q[Body.CORNER_GALLERY.ordinal()] = 0.9;
                if (bd >= 10) q[Body.PORTICO.ordinal()] = l.t == Tradition.INLAND ? 0.9 : tall ? 0.45 : 0.15;
            }
            if (bd >= 9 && bw >= 9 && porches) q[Body.GALLERY.ordinal()] = town ? 0.35 : 0.8;
            if (bd >= 9) q[Body.ARCADE.ordinal()] = town ? tall ? 0.6 : 0.2 : 0.12;
        }
        double sum = 0, at;
        for (double v : q) sum += v;
        at = k.rnd() * sum;
        for (Body b : Body.values()) if ((at -= q[b.ordinal()]) < 0) return b;
        return Body.BLOCK;
    }

    private void masses() {
        int w = k.w, d = k.d, e = w >= 13 ? 2 : 1;
        int x0 = joinL ? 0 : e, x1 = w - 1 - (joinR ? 0 : e), z1 = d - 1 - (d >= 13 ? 2 : 1);
        left = k.chance(0.5);
        int corner = corner();
        if (lane()) { left = k.s.side() != 'R'; x0 = 0; x1 = w - 1; }
        if (corner != 0) {
            x0 = corner < 0 ? 2 : joinL ? 0 : 1;
            x1 = w - 1 - (corner > 0 ? 2 : joinR ? 0 : 1);
            z1 = d - 1 - (k.s.joinBack() ? 0 : 1);
            sh.street = corner < 0 ? Direction.WEST : Direction.EAST;
            double q = k.roll(190);
            cut = q < 0.3 ? Cut.PORCH : q < 0.6 ? Cut.ONE : q < 0.85 ? Cut.THREE : Cut.NONE;
            turret = k.roll(193) < (cut == Cut.NONE ? 0.8 : 0.22) && !l.flat && w > 11;
        }
        double slim = k.rnd();
        if (!plain && !town() && x1 - x0 >= 12 && slim < 0.35) { if (left) x0 += 1 + (slim < 0.15 ? 1 : 0); else x1 -= 1 + (slim < 0.15 ? 1 : 0); }   // a side yard
        Box all = new Box(x0, front, x1, z1);
        body = plain ? Body.BLOCK : choose(all);
        if (lane()) body = Body.PASSAGE;
        if (corner != 0) body = Body.BLOCK;
        if (type == BuildingType.HOTEL && body != Body.ARCADE && body != Body.GALLERY && body != Body.REAR) body = Body.BLOCK;
        if (k.s.floors() > 2 && !stacks()) body = Body.BLOCK;
        square = k.s.arcade() && !plain && !lane() && corner == 0 && yard == null && k.d >= 11;
        if ((square || k.s.floors() > 2 && town() && corner == 0 && !lane()) && x1 - x0 < 8 && z1 < 10) { z1 = d - 1; all = new Box(x0, front, x1, z1); }   // stairs up to a high ceiling or two floors need the length
        if (square) {   // the walk along a square lies on the plot's own first two rows, open to the neighbours
            body = Body.ARCADE;
            front = 0;
            all = new Box(x0, 0, x1, z1);
        }
        under = !plain && corner == 0 && !lane() && !square && l.below == Wall.STONE && l.above != Wall.STONE && l.above != Wall.TURF && !inn()
                && k.roll(500) < switch (l.t) { case HIGHLAND, INLAND -> 0.34; case COAST, BOREAL, TROPICS -> 0.3; case WET_HILLS, NORTH_COAST -> 0.24; default -> 0; } ? l.above == Wall.LATTICE ? Wall.BOARDS : l.above : l.below;
        int bw = all.w();
        int part = Math.max(4, bw / 2 - (bw > 13 ? 1 : 0));
        low = all;
        switch (body) {
            case LEAN -> {
                int n = bw >= 14 && k.chance(0.5) ? 4 : 3, back = k.ri(0, 2), fore = k.ri(1, 2);
                low = left ? new Box(x0 + n, front, x1, z1) : new Box(x0, front, x1 - n, z1);
                low2 = left ? new Box(x0, front + fore, x0 + n, z1 - back) : new Box(x1 - n, front + fore, x1, z1 - back);
            }
            case WING -> {
                int fore = k.ri(0, 2), back = k.ri(0, 1);
                low = left ? new Box(x0 + part - 1, front, x1, z1) : new Box(x0, front, x1 - part + 1, z1);
                low2 = left ? new Box(x0, front + fore, x0 + part - 1, z1 - back) : new Box(x1 - part + 1, front + fore, x1, z1 - back);
            }
            case SETBACK -> {
                low = left ? new Box(x0 + part, front, x1, z1) : new Box(x0, front, x1 - part, z1);
                low2 = left ? new Box(x0, front + 3, x0 + part, z1) : new Box(x1 - part, front + 3, x1, z1);
                up2 = low2;
            }
            case REAR -> {
                int a = k.ri(0, bw / 3), b = k.ri(0, bw / 3);
                low = new Box(x0, front, x1, z1 - 3);
                low2 = new Box(x0 + (left ? 0 : a), z1 - 3, x1 - (left ? b : 0), z1);   // it covers the back door, away from the stair
            }
            case ARCADE -> low = new Box(x0, front + 2, x1, z1);
            case PORTICO -> low = new Box(x0, front + 2, x1, z1);
            case PASSAGE -> low = left ? new Box(x0 + 4, front, x1, z1) : new Box(x0, front, x1 - 4, z1);
            case TERRACE -> {
                int n = bw / 3 + 1;
                low = left ? new Box(x0 + n, front, x1, z1) : new Box(x0, front, x1 - n, z1);
                low2 = left ? new Box(x0, front, x0 + n, z1) : new Box(x1 - n, front, x1, z1);
            }
            default -> { }
        }
        if (body == Body.LEAN || body == Body.WING || body == Body.REAR) sh.blind = low2;
        heights();
        standOuts(all);
        // ---- the door
        int mid = (low.x0() + low.x1()) / 2, lw = low.w();
        boolean side = body == Body.LEAN || body == Body.WING || body == Body.SETBACK || body == Body.TERRACE || body == Body.PASSAGE || body == Body.CORNER_GALLERY || body == Body.REAR;
        boolean right = k.chance(0.5);
        if (side && lw < 9 || body == Body.SETBACK) right = lw < 9 ? !left : left;
        double spot = k.rnd();
        doorX = lw < 8 ? right ? low.x1() - 1 : low.x0() + 1
                : body == Body.PORTICO ? (bays.get(0).x0() + bays.get(0).x1()) / 2
                : body != Body.SETBACK && bays.size() == 1 && spot < 0.8 && bays.get(0).x0() > low.x0() + 2 && bays.get(0).x1() < low.x1() - 2 ? (bays.get(0).x0() + bays.get(0).x1()) / 2
                : body != Body.SETBACK && spot < 0.25 ? mid
                : right ? low.x1() - 2 - (lw > 11 && spot > 0.7 ? 1 : 0) : low.x0() + 2 + (lw > 11 && spot > 0.7 ? 1 : 0);
        if (corner != 0) {
            int c = corner < 0 ? low.x0() : low.x1();
            doorX = cut == Cut.PORCH ? c - corner : c - corner * (cut == Cut.THREE ? 3 : 2);
            if (cut == Cut.NONE) doorX = c - corner * 3;
        }
        toRight = corner != 0 ? corner < 0 : yard != null ? yard == Direction.WEST : side ? left : lw < 9 ? !right : doorX <= mid;   // away from the second part, or from the door
        lows = low2 == null ? List.of(low) : List.of(low, low2);
        floors = l.t == Tradition.DESERT || l.t == Tradition.SAVANNA ? l.floor : null;
        sh.rhythm = k.ri(0, 3);
        sh.gable = switch (l.above) { case BOARDS, LATTICE, LOGS -> l.boards; case PLASTER -> l.gableBoards ? l.boards : l.infill; case WEAVE -> l.infill; default -> null; };
        double lean = k.rnd();
        int use = k.ri(0, 2);
        if (body == Body.LEAN || body == Body.WING || body == Body.REAR)
            annex = new Annex(sh, low2, body == Body.REAR ? Direction.SOUTH : left ? Direction.WEST : Direction.EAST, ground,
                    body == Body.WING || use == 1 && body == Body.REAR ? Annex.Use.KITCHEN : Annex.Use.values()[use], Annex.wall(l, lean), body == Body.WING);
    }

    /** Bodies that carry more than one floor above the ground. */
    private boolean stacks() { return body == Body.BLOCK || body == Body.ARCADE || body == Body.REAR || body == Body.LEAN || body == Body.GALLERY; }

    /** The walk on a square ({@link BuildingSite#arcade}). */
    private boolean square;
    /** What the ground floor is built of: stone, or the timber of the floors above on a stone footing. */
    private Wall under;

    /** Storeys: a third one in the middle of larger towns; ground floors of rich houses and shops are higher, bedrooms lower. */
    private void heights() {
        int n = 1;
        double third = switch (l.t) { case COAST -> 0.36; case INLAND -> 0.3; case HIGHLAND -> 0.2; case DESERT -> 0.25; case WET_HILLS -> 0.12; default -> 0; };
        boolean centre = town() || type == BuildingType.HOUSE_TALL || type == BuildingType.TAVERN;
        Box in = low.grow(-1);
        boolean wide = in.w() >= 7;
        if (type == BuildingType.HOTEL) n = 2;
        else if ((lane() || corner() != 0) && (wide || in.d() >= 7) && k.roll(194) < (k.s.settlementSize() >= 40 ? 0.7 : 0.4) && third > 0) n = 2;
        else if (k.chance(third) && centre && !plain && k.s.settlementSize() >= 20 && (wide || in.d() >= 7) && stacks()) n = 2;
        int asked = plain ? 0 : k.s.floors() - 1;
        if (asked >= 0) n = Math.max(1, Math.min(asked, !stacks() && !lane() ? 1 : wide || in.d() >= 7 ? 3 : 1));   // the nearest that can be
        boolean high = k.chance(type == BuildingType.HOUSE_TALL || type == BuildingType.TAVERN || type == BuildingType.SHOP_HOUSE || corner() != 0 ? 0.45 : 0.1);
        if (high && !plain && body != Body.SETBACK && body != Body.TERRACE && (wide || in.d() >= 7)) ground = 4;
        if (square) ground = 4;
        double flat = switch (l.t) { case HIGHLAND, BOREAL -> 0.4; case DESERT, SAVANNA -> 0.5; default -> 0.15; };
        int floor = ground + 1;
        for (int i = 0; i < n; i++) {
            int h = k.chance(i > 0 ? 0.5 : flat) && !(plain && i == 0) ? 3 : 4;
            levels.add(new Level(floor, floor + h));
            floor += h + 1;
        }
    }

    /** What stands out from the front: a jetty, bays, a balcony. */
    private void standOuts(Box all) {
        boolean town = town(), room = front >= 2, simple = body == Body.BLOCK || body == Body.LEAN || body == Body.WING || body == Body.PASSAGE || body == Body.REAR;
        up = switch (body) { case ARCADE, PASSAGE -> all; default -> low; };
        double q = k.rnd();
        jetty = room && simple && q < switch (l.t) {
            case COAST -> 0.62;
            case INLAND -> town ? 0.75 : 0.25;
            case WET_HILLS -> 0.15;
            case BOREAL, TROPICS -> town ? 0.4 : 0;
            case HIGHLAND -> 0.1;
            default -> 0;
        };
        if (jetty) up = new Box(up.x0() - (corner() < 0 ? 1 : 0), up.z0() - 1, up.x1() + (corner() > 0 ? 1 : 0), up.z1());
        double b = k.rnd();
        if (body == Body.PORTICO) {
            int half = low.w() >= 13 && k.chance(0.5) ? 3 : 2, c = (low.x0() + low.x1()) / 2;
            bays.add(new Box(c - half, low.z0() - 2, c + half, low.z0()));
            bayGable = k.chance(0.6);
        } else if (room && simple && !jetty) {
            double bal = switch (l.t) { case HIGHLAND -> 0.7; case TROPICS -> 0.7; case COAST -> 0.45; case DESERT -> 0.4; case INLAND -> 0.2; case WET_HILLS -> 0.25; default -> 0; };
            double bay = switch (l.t) { case INLAND -> 0.65; case COAST -> 0.35; case WET_HILLS -> 0.3; case HIGHLAND, BOREAL -> 0.12; case DESERT -> 0.35; default -> 0; };
            if (b < bal) {
                fullBalcony = !l.flat && levels.size() == 1 && k.chance(0.6);
                int n = low.w(), len = fullBalcony ? n : Math.min(n, k.pick(3, 5, 5)), at = fullBalcony ? 0 : k.ri(1, Math.max(1, n - len - 1));
                balcony = new int[]{low.x0() + at, Math.min(low.x1(), low.x0() + at + len - 1)};
            } else if (b < bal + bay && low.w() >= 7) {
                int n = low.w(), half = n >= 13 && k.chance(0.5) ? 3 : 2, c = (low.x0() + low.x1()) / 2, kind = k.ri(0, 3);
                bayGable = k.chance(l.pitch == 2 ? 0.8 : 0.45);
                if (kind == 3 && n >= 13) { bays.add(new Box(low.x0() + 1, low.z0() - 1, low.x0() + 5, low.z0())); bays.add(new Box(low.x1() - 5, low.z0() - 1, low.x1() - 1, low.z0())); }
                else if (kind == 2 && n >= 9) { int s = k.chance(0.5) ? low.x0() + 1 : low.x1() - 2 * half - 1; bays.add(new Box(s, low.z0() - 1, s + 2 * half, low.z0())); }
                else if (n >= 7) bays.add(new Box(c - half, low.z0() - 1, c + half - (n % 2 == 0 && k.chance(0.5) ? 1 : 0) + (n % 2 == 0 ? 1 : 0), low.z0()));
            }
        }
        if (body == Body.GALLERY) gallery = new Box(up.x0(), up.z0(), up.x1(), up.z0() + 1);
        if (body == Body.CORNER_GALLERY) {   // the room beside it keeps four cells, the stair needs the rest
            int n = Math.max(6, up.w() - 5 - (up.w() > 13 ? k.ri(0, 1) : 0));
            gallery = left ? new Box(up.x1() - n + 1, up.z0(), up.x1(), up.z0() + 1) : new Box(up.x0(), up.z0(), up.x0() + n - 1, up.z0() + 1);
        }
        // the ridge runs along the street or a gable looks to it
        boolean joined = joinL || joinR;
        double g = k.rnd();
        boolean snow = l.t == Tradition.HIGHLAND || l.t == Tradition.BOREAL || l.t == Tradition.NORTH_COAST;
        boolean narrow = joined && up.w() <= 10 && !l.turf && corner() == 0 && !lane() && k.roll(503) < switch (l.t) { case HIGHLAND, BOREAL, NORTH_COAST -> 0.42; case INLAND -> 0.36; case COAST, TROPICS -> 0.28; case WET_HILLS -> 0.24; default -> 0.1; };
        across = joined && !narrow || up.w() > up.d() + 3 || !narrow && g > (snow ? 0.5 : up.w() < up.d() ? 0.55 : 0.22);
        if (body == Body.PORTICO || !bays.isEmpty() && bayGable) across = true;
        ends = sh.ends();
        if (narrow && ends == Shell.HIP) ends = Shell.HALF;
        if (corner() != 0) { ends = Shell.HIP; across = true; }
    }

    // ================================================================================================= the ground floor

    private void storeysBelow() {
        Paint stone = floors != null ? floors : shopHouse() ? f.mix("stone_bricks", "andesite", 25) : f.mix("cobblestone", "stone_bricks", 30, "andesite", 16);
        if (annex != null) annex.walls(stone);   // before the house, whose own wall stands over the joint
        if (body == Body.TERRACE) {
            f.floor(low2, -1, stone);
            f.hollow(low2, 0, ground);
            sh.storey(low2, List.of(low2), 0, ground - 1, l.below, false);
        }
        lower(low, stone);
        if (low2 != null && low2 == up2) lower(low2, stone);
        if (body == Body.ARCADE) arcade(stone);
        if (body == Body.PASSAGE) passage(stone);
    }

    private void lower(Box b, Paint floor) {
        f.floor(b, -1, floor);
        f.hollow(b, 0, last().beam());
        if (under == l.below) { sh.storey(b, lows, 0, ground - 1, l.below, false); return; }
        for (Direction q : Frame.SIDES) { Face a = f.face(b, q); for (int i = 0; i < a.n; i++) a.paint(i, 0, l.plinth); }
        sh.storey(b, lows, 1, ground - 1, under, false);
    }

    /** Posts or pillars along the street under the upper floor. */
    private void arcade(Paint stone) {
        for (int x = up.x0(); x <= up.x1(); x++) for (int z = up.z0(); z < low.z0(); z++) k.set(x, -1, z, stone.at(x, -1, z));
        boolean pillars = k.chance(l.t == Tradition.WET_HILLS || l.pitch == 2 ? 0.3 : 0.6) || l.flat;
        Face a = f.face(new Box(up.x0(), up.z0(), up.x1(), low.z0()), Direction.NORTH);
        int[] ps = Frame.posts(a.n, 3.6);
        if (square) ps = java.util.stream.IntStream.of(ps).filter(i -> i > 0 || !joinL).map(i -> i == doorX - up.x0() && i > 1 && i < a.n - 1 ? i - 1 : i).toArray();
        for (int i : ps) for (int y = 0; y < ground; y++) {
            if (square) a.set(i, y, 0, y == 0 || pillars ? l.flat && l.infill != null ? l.infill.at(a.px(i, 0), y, a.pz(i, 0)) : l.p.dressed() : l.post);
            else if (pillars) { if (l.below == Wall.STONE) a.paint(i, y, l.quoin); else a.paint(i, y, l.infill); }
            else a.set(i, y, 0, y == 0 ? l.p.dressed() : l.post);
        }
        for (int j = 0; j + 1 < ps.length; j++) {
            if (ps[j + 1] - ps[j] < 3) continue;
            BlockState s = pillars ? l.arch : l.bracket;
            a.set(ps[j] + 1, ground - 1, 0, stair(s, Direction.WEST, true));
            a.set(ps[j + 1] - 1, ground - 1, 0, stair(s, Direction.EAST, true));
        }
        if (square && joinL) a.set(ps[0] - 1, ground - 1, 0, stair(pillars ? l.arch : l.bracket, Direction.EAST, true));   // the neighbour's pier stands next to it
        for (int j = square && a.n > 9 ? 3 : (a.n - 1) / 2; j < a.n - 1; j += square ? 6 : a.n) k.set(a.px(j, -1), ground - 1, up.z0() + 1, Kit.hanging(B("lantern")));
    }

    /** The way through the ground floor to the yard, wide enough for a cart, vaulted at both ends. */
    private void passage(Paint stone) {
        int ox = left ? up.x0() : up.x1(), wx = left ? low.x0() : low.x1(), z0 = low.z0(), z1 = low.z1(), dir = left ? 1 : -1;
        Face o = f.new Face(ox, left ? z1 : z0, z1 - z0 + 1, left ? Direction.WEST : Direction.EAST);
        for (int i = 0; i < o.n; i++) for (int y = 0; y < ground; y++) o.paint(i, y, l.below != Wall.STONE ? y == 0 ? l.foot : l.infill : i == 0 || i == o.n - 1 ? l.quoin : y == 0 ? l.plinth : l.stone);
        for (int x = ox + dir; x != wx; x += dir) for (int z = z0; z <= z1; z++) {
            if (!lane()) k.set(x, -1, z, stone.at(x, -1, z));
            for (int y = 0; y < ground; y++) k.set(x, y, z, Frame.AIR);
        }
        for (int z : new int[]{z0, z1}) {
            k.set(ox + dir, ground - 1, z, stair(l.arch, left ? Direction.WEST : Direction.EAST, true));
            k.set(wx - dir, ground - 1, z, stair(l.arch, left ? Direction.EAST : Direction.WEST, true));
        }
        // ribs of stone or brackets of timber carry the floor over it, or it is plain
        double under = k.roll(196);
        BlockState rib = under < 0.3 ? l.arch : l.t == Tradition.DESERT || l.t == Tradition.SAVANNA ? l.arch : l.boardStair;
        if (under < 0.75) for (int z = z0 + 2 + (z1 - z0) % 2; z < z1 - 1; z += under < 0.5 ? 2 : 3) {
            k.set(ox + dir, ground - 1, z, stair(rib, left ? Direction.WEST : Direction.EAST, true));
            k.set(wx - dir, ground - 1, z, stair(rib, left ? Direction.EAST : Direction.WEST, true));
        }
        if (lane()) {
            if (k.roll(197) < 0.5) for (int z : new int[]{z0 + 1, z1 - 1}) k.set(ox + 2 * dir, ground - 1, z, Kit.hanging(B("lantern")));
            else for (int z : new int[]{z0 + 1, z1 - 1}) k.set(wx - dir, 1, z, facing(B("wall_torch"), left ? Direction.WEST : Direction.EAST));
            return;
        }
        k.set(ox + 2 * dir, ground - 1, (z0 + z1) / 2, Kit.hanging(B("lantern")));
        k.set(ox + dir, 0, z1 - 2, B("hay_block"));
        k.set(ox + dir, 0, z1 - 3, Inside.barrel());
        if (k.chance(0.5)) k.set(ox + dir, 1, z1 - 2, B("hay_block"));
        k.doorAt(ox + 2 * dir, z0 - 1, BuildingCatalogue.DOOR_CART);
        if (k.garden > 0) k.doorAt(ox + 2 * dir, z1 + 1, BuildingCatalogue.DOOR_YARD);
    }

    /** The timber level between the floors: sole beams, joist ends, brackets under what stands out. */
    private void beams() {
        if (up2 != null) { f.floor(up2, ground, l.floorUp); sh.course(up2, ground); }
        f.floor(up, ground, l.floorUp);
        if (up != low) {
            sh.course(low, ground);
            for (int x = up.x0() + 1; x < up.x1(); x++) for (int z = up.z0() + 1; z < low.z0(); z++) k.set(x, ground, z, l.floorUp.at(x, ground, z));
        }
        sh.course(up, ground);
        if (body == Body.PASSAGE && jetty) for (int x = up.x0(); x <= up.x1(); x++) if (!low.in(x, low.z0())) k.set(x, ground, low.z0(), Frame.log(l.post, Direction.Axis.X));
        if (balcony != null) balcony();
        Face a = f.face(low, Direction.NORTH);
        if (jetty) {
            for (int i : Frame.posts(a.n, 3)) if (a.px(i, 0) != doorX) f.bracket(a, i, ground - 1, l.bracket);
            if (corner() != 0) {
                Face s = f.face(low, sh.street);
                for (int i : Frame.posts(s.n, 3)) f.bracket(s, i, ground - 1, l.bracket);
                for (int x = low.x0(); x <= low.x1(); x++) if (x == low.x0() && corner() > 0 || x == low.x1() && corner() < 0) k.set(x, ground, up.z0(), Frame.log(l.post, Direction.Axis.X));
                for (int z = up.z0() + 1; z < up.z1(); z++) { int x = corner() < 0 ? low.x0() - 1 : low.x1() + 1; if (z >= low.z0()) k.set(corner() < 0 ? low.x0() : low.x1(), ground, z, l.floorUp.at(x, ground, z)); }
            }
        }
        for (Box b : bays) {
            boolean far = low.z0() - b.z0() > 1;
            for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z < low.z0(); z++) {
                boolean end = x == b.x0() || x == b.x1();
                k.set(x, ground, z, end ? Frame.log(l.post, Direction.Axis.Z) : z == b.z0() ? Frame.log(l.post, Direction.Axis.X) : l.floorUp.at(x, ground, z));
            }
            for (int x : new int[]{b.x0(), b.x1()}) {
                if (far) for (int y = 0; y < ground; y++) k.set(x, y, b.z0(), y == 0 ? l.p.dressed() : l.post);
                else f.bracket(a, x - low.x0(), ground - 1, l.bracket);
            }
            if (far) for (int x = b.x0(); x <= b.x1(); x++) for (int z = b.z0(); z < low.z0(); z++) k.set(x, -1, z, l.p.dressed());
        }
    }

    // ================================================================================================= the upper floors

    private void storeyAbove(Level v) {
        List<Box> ups = up2 == null ? List.of(up) : List.of(up, up2);
        if (v != first()) f.floor(up, v.floor() - 1, l.floorUp);
        for (Box b : ups) { f.hollow(b, v.floor(), v.beam()); sh.storey(b, ups, v.floor(), v.beam() - 1, l.above, true); sh.course(b, v.beam()); }
        if (corner() != 0 && (l.above == Wall.LIME || l.above == Wall.STONE)) for (Direction q : Frame.SIDES) if (!sh.party(q, up)) { Face a = f.face(up, q); for (int i = 0; i < a.n; i++) a.set(i, v.floor() - 1, 0, l.p.dressed()); }   // a string of dressed stone at every floor
        for (Box b : bays) bay(b, v);
    }

    /** A bay before the front of a storey: the wall behind it is taken out. */
    private void bay(Box b, Level v) {
        int floor = v.floor(), beam = v.beam();
        for (int x = b.x0() - 1; x <= b.x1() + 1; x++) for (int y = floor; y < beam; y++) for (int z = b.z0(); z < low.z0(); z++) k.set(x, y, z, x < b.x0() || x > b.x1() ? k.at(x, y, z) : Frame.AIR);
        Face fr = f.face(b, Direction.NORTH);
        boolean[] out = new boolean[fr.n];
        Arrays.fill(out, true);
        sh.course(fr, beam);
        sh.side(fr, floor, beam - 1, l.above, sh.windows(fr.n, Direction.NORTH, out, l.above, true), out, false);
        for (int s = -1; s <= 1; s += 2) {   // sides
            int x = s < 0 ? b.x0() : b.x1();
            for (int z = b.z0() + 1; z < low.z0(); z++) {
                for (int y = floor; y < beam; y++) k.set(x, y, z, y > floor && y < floor + (beam - floor > 3 ? 3 : 2) ? l.pane : l.above == Wall.LOGS ? l.board : l.infill.at(x, y, z));
                k.set(x, beam, z, Frame.log(l.post, Direction.Axis.Z));
            }
            for (int y = floor; y < beam; y++) for (int z = b.z0(); z < low.z0(); z++) if (Kit.isShutter(k.at(x + s, y, z))) k.set(x + s, y, z, Frame.AIR);
        }
        for (int x = b.x0(); x <= b.x1(); x++) {
            boolean end = x == b.x0() || x == b.x1();
            for (int y = floor; y < beam; y++) k.set(x, y, low.z0(), end ? l.post : Frame.AIR);
            k.set(x, beam, low.z0(), Frame.log(l.post, Direction.Axis.X));
            if (!end) {
                k.set(x, floor - 1, low.z0(), l.floorUp.at(x, floor - 1, low.z0()));
                for (int z = b.z0() + 1; z < low.z0(); z++) k.set(x, beam, z, l.board);
                if (v != first() || low.z0() - b.z0() > 1) for (int z = b.z0() + 1; z < low.z0(); z++) k.set(x, floor - 1, z, l.floorUp.at(x, floor - 1, z));
            }
        }
        if (v != first()) for (int x = b.x0(); x <= b.x1(); x++) k.set(x, floor - 1, b.z0(), Frame.log(l.post, Direction.Axis.X));
    }

    /** Takes the front wall of the top floor back by two cells: posts and a rail stand in its old place. */
    private void gallery() {
        Level v = last();
        int floor = v.floor(), beam = v.beam(), z0 = up.z0(), g0 = gallery.x0(), g1 = gallery.x1();
        boolean endL = g0 == up.x0(), endR = g1 == up.x1(), wallL = endL && sh.party(Direction.WEST, up), wallR = endR && sh.party(Direction.EAST, up);
        for (int x = g0 - 1; x <= g1 + 1; x++) for (int y = floor; y < beam; y++) for (int z = z0 - 1; z <= z0 + 1; z++) {
            if (z < 0 || x < g0 && (!endL || wallL) && z >= z0 || x > g1 && (!endR || wallR) && z >= z0 || (x == g0 && wallL || x == g1 && wallR) && z >= z0) continue;
            if (x < g0 && !endL || x > g1 && !endR) { if (Kit.isShutter(k.at(x, y, z)) && x != g0 - 1 && x != g1 + 1) k.set(x, y, z, Frame.AIR); continue; }
            k.set(x, y, z, Frame.AIR);
        }
        // the room's front, two cells back
        int a0 = endL ? g0 : g0 - 1, a1 = endR ? g1 : g1 + 1;
        Face a = f.new Face(a0, z0 + 2, a1 - a0 + 1, Direction.NORTH);
        boolean[] out = new boolean[a.n];
        Arrays.fill(out, true);
        Wall w = l.above == Wall.LATTICE ? Wall.BOARDS : l.above;
        boolean[] win = sh.windows(a.n, Direction.NORTH, out, w, true);
        sh.side(a, floor, beam - 1, w, win, out, false);
        if (w == Wall.LOGS) for (int y = floor; y < beam; y++) for (int i : new int[]{0, a.n - 1}) a.set(i, y, 0, l.log);
        for (int i = -1; i <= a.n; i += a.n + 1) for (int y = floor; y < beam; y++) {   // nothing sticks out at the ends
            int x = a.px(i, 1);
            if (x >= 0 && x < k.w && Kit.isShutter(k.at(x, y, z0 + 1))) k.set(x, y, z0 + 1, Frame.AIR);
        }
        for (int s = 0; s < 2; s++) {   // the return wall beside an open corner
            int x = s == 0 ? g0 - 1 : g1 + 1;
            if (s == 0 ? endL : endR) continue;
            for (int y = floor; y < beam; y++) { k.set(x, y, z0, l.post); k.set(x, y, z0 + 1, l.above == Wall.LOGS ? l.board : l.infill.at(x, y, z0 + 1)); }
        }
        // a plain rail; a parapet of boards under shallow arches; one end closed with a window; close posts
        double form = k.roll(608);
        boolean boarded = form >= 0.3 && form < 0.55, shutEnd = form >= 0.55 && form < 0.8 && gallery.w() >= 7 && l.above != Wall.LOGS;
        int[] ps = Frame.posts(gallery.w(), boarded ? 4 : form >= 0.8 ? 2 : 3);
        for (int i = 0; i < gallery.w(); i++) {
            int x = g0 + i, e = left ? gallery.w() - 1 - i : i;
            boolean corner = i == 0 && endL || i == gallery.w() - 1 && endR;
            if (corner && (i == 0 ? wallL : wallR)) continue;
            for (int y = floor; y < beam; y++) if (y == floor || Frame.has(ps, i)) k.set(x, y, z0, corner ? l.post : boarded ? y == floor ? l.boards != null ? l.boards.at(x, y, z0) : l.board : l.post : l.fence);
            if (boarded && !Frame.has(ps, i) && !corner && beam - floor > 2) for (int s = -1; s <= 1; s += 2) if (Frame.has(ps, i + s)) k.set(x, beam - 1, z0, stair(l.boardStair, s < 0 ? Direction.WEST : Direction.EAST, true));
            if (shutEnd && e > 0 && e < 4) for (int y = floor; y < beam; y++) k.set(x, y, z0, e == 3 ? l.post : e == 1 || y == floor || y > floor + 1 && beam - floor > 3 ? l.infill.at(x, y, z0) : l.pane);
            if (l.galleryArch && !corner && Frame.has(ps, i) && l.pitch == 1) k.set(x, beam - 1, z0, l.post);
        }
        if (endL && !wallL) k.set(g0, floor, z0 + 1, l.fence);
        if (endR && !wallR) k.set(g1, floor, z0 + 1, l.fence);
        // the door out of the hall, near the middle, windows beside it
        int n = a.n, best = -1;
        for (int i = 2; i < n - 2; i++) if (best < 0 || Math.abs(2 * i - n) < Math.abs(2 * best - n)) best = i;
        sh.clear(a, best, best, floor, floor + 2);
        a.set(best, floor + 2, 0, w == Wall.MUD || w == Wall.LIME ? l.infill.at(0, 0, 0) : Frame.log(l.post, Direction.Axis.X));
        f.door(a, best, floor, l.door, false);
        balconyDoor = a.px(best, 0);
        k.set(a.px(best > n / 2 ? best - 2 : best + 2, 0), beam - 1, z0 + 1, Kit.hanging(B("lantern")));
        int seat = best > n / 2 ? 1 : n - 2;
        if (k.free(a.px(seat, 1), floor, z0 + 1)) k.set(a.px(seat, 1), floor, z0 + 1, stair(l.boardStair, Direction.SOUTH, false));
    }

    /** A balcony before the living floor, on brackets, under the eaves. */
    private void balcony() {
        int x0 = balcony[0], x1 = balcony[1], z0 = low.z0() - 2, floor = first().floor();
        for (int x = x0; x <= x1; x++) for (int z = z0; z < low.z0(); z++) k.set(x, ground, z, z == z0 ? Frame.log(l.post, Direction.Axis.X) : l.board);
        Face a = f.face(low, Direction.NORTH);
        for (int i : Frame.posts(x1 - x0 + 1, 4)) f.bracket(a, x0 - low.x0() + i, ground - 1, l.bracket);
        for (int x = x0; x <= x1; x++) k.set(x, floor, z0, l.fence);
        for (int z = z0; z < low.z0(); z++) { k.set(x0, floor, z, l.fence); k.set(x1, floor, z, l.fence); }
    }

    /** Posts from the balcony's rail up to the roof, once the roof is there; the door that leads out. */
    private void balconyDoor() {
        int floor = first().floor(), x0 = balcony[0], x1 = balcony[1];
        if (fullBalcony) for (int i : Frame.posts(low.w(), 5)) {
            int x = low.x0() + i, z = low.z0() - 2;
            Integer r = k.roofBottom.get(x, z);
            int t = r == null ? floor + 1 : Math.floorDiv(r, 2);
            for (int y = floor + 1; y < t; y++) if (k.free(x, y, z)) k.set(x, y, z, l.fence);
        }
        Face a = f.face(up, Direction.NORTH);
        int best = fullBalcony ? -1 : (x0 + x1) / 2 - up.x0();
        if (best < 0) for (int i = 2; i < a.n - 2; i++) if (up.x0() + i > x0 && up.x0() + i < x1) if (best < 0 || Math.abs(2 * i - a.n) < Math.abs(2 * best - a.n)) best = i;
        sh.clear(a, best, best, floor + 1, floor + 2);
        for (int i = x0 - up.x0(); i <= x1 - up.x0(); i++) for (int y = floor; y < last().beam(); y++) if (a.at(i, y, 1).is(l.lattice == null ? Frame.AIR.getBlock() : l.lattice.getBlock()) && y > floor && Math.abs(i - best) < 2) a.set(i, y, 1, Frame.AIR);
        a.set(best, floor, 1, Frame.AIR);
        a.set(best, floor + 2, 0, l.above == Wall.MUD || l.above == Wall.LIME ? l.infill.at(0, 0, 0) : Frame.log(l.post, Direction.Axis.X));
        f.door(a, best, floor, l.door, false);
        balconyDoor = a.px(best, 0);
    }

    private int balconyDoor = Integer.MIN_VALUE;

    // ================================================================================================= roof

    private void covering() {
        int top = last().beam(), y = top + 1;
        if (annex != null) annex.roof(body == Body.REAR ? backDoor() : NONE);
        if (l.flat) {
            sh.flat(up, List.of(), top, false);
            if (body == Body.TERRACE) terrace();
            if (balcony != null) balconyDoor();
            return;
        }
        boolean full = balcony != null && fullBalcony;
        List<Shell.Part> ps = new ArrayList<>();
        Box main = full ? new Box(up.x0(), up.z0() - 1, up.x1(), up.z1()) : up;
        int eave = full ? 1 : l.eave;
        ps.add(new Shell.Part(main, across, ends, eave, 1));
        if (up2 != null) ps.add(new Shell.Part(up2, l.pitch == 2 ? !across : across, ends, l.eave, 1));
        boolean gabled = false;
        for (Box b : bays) {
            boolean far = low.z0() - b.z0() > 1;
            if (!bayGable && !far) continue;
            int half = b.w() / 2 + 1;
            ps.add(new Shell.Part(new Box(b.x0(), b.z0(), b.x1(), b.z0() + half + (far ? 2 : 0)), false, bayGable ? Shell.GABLE : Shell.HIP, 1, 1));
            gabled = true;
        }
        double g = k.rnd();
        if (!gabled && bays.isEmpty() && across && !full && up.w() >= 9 && gallery == null && g < switch (l.t) { case INLAND, COAST -> 0.25; case HIGHLAND, BOREAL -> 0.2; case WET_HILLS -> 0.12; default -> 0; }) {
            int half = up.w() >= 13 ? 3 : 2, c = (up.x0() + up.x1()) / 2;   // a gable over the middle of the front
            ps.add(new Shell.Part(new Box(c - half, up.z0(), c + half, up.z0() + half + 1), false, Shell.GABLE, 1, 1));
            gabled = true;
        }
        List<Roof> more = new ArrayList<>();
        List<int[]> dormers = new ArrayList<>();
        if (l.pitch == 2 && !l.turf && across && !gabled && up.d() >= 7 && k.chance(0.45)) {
            int n = up.w() < 9 ? 1 : up.w() < 13 ? 2 : k.ri(2, 3), z = main.z0() + 1, row = y - 1 + 2;
            for (int i = 0; i < n; i++) dormers.add(new int[]{main.x0() + (int) Math.round((2 * i + 1) * (main.w() - 1) / (2.0 * n)), z, row});
            for (int[] q : dormers) more.add(sh.dormer(q[0], q[1], q[2]));
        }
        sh.cover(y, true, more, ps.toArray(new Shell.Part[0]));
        for (int[] q : dormers) sh.dormerWindow(q[0], q[1], q[2]);
        if (full) f.upToRoof(f.face(up, Direction.NORTH), y, sh.gablePaint(), l.boardSlab);
        for (Box b : up2 == null ? List.of(up) : List.of(up, up2)) {
            if (l.pitch == 2) sh.gableWindows(b, y);
            sh.ceiling(b, top);
        }
        if (balcony != null) balconyDoor();
    }

    /** The lower part's flat roof: parapet, reached from the living floor, with a sunshade and pots. */
    private void terrace() {
        int floor = first().floor();
        sh.flat(low2, List.of(low), ground, false);
        Direction q = left ? Direction.WEST : Direction.EAST;
        Face a = f.face(up, q);
        int i = left ? a.n - 3 : 2;   // near the front, away from the stair
        for (int y = floor; y < floor + 3; y++) a.set(i, y, 1, Frame.AIR);
        a.set(i, floor + 2, 0, Frame.log(l.post, Direction.Axis.X));
        f.door(a, i, floor, l.door, false);
        Room r = in.room(low2.grow(-1), floor, floor + 3);
        r.anywhere(k.flowerPot());
        r.anywhere(B("decorated_pot"));
        r.anywhere(k.flowerPot());
        if (k.chance(0.6)) r.anywhere(stair(l.boardStair, Direction.NORTH, false));
        r.rug(B(l.cloth + "_carpet"), 2);
        k.set(left ? low2.x0() : low2.x1(), floor + 1, low2.z0(), B("lantern"));
    }

    // ================================================================================================= doors, small windows

    private void openings() {
        Face front = f.face(low, Direction.NORTH);
        int di = doorX - low.x0();
        if (shopHouse()) shopFront(front, di);
        if (corner() != 0) {
            Face s = f.face(low, sh.street);   // the counter runs on round the corner
            boolean first = corner() > 0;   // cell 0 of the side lies at the front corner
            int n = Math.min(s.n - 4, 6), skip = cut == Cut.PORCH || cut == Cut.THREE ? 2 : 1;
            if (shopHouse()) for (int j = skip + 1; j < n; j++) counter(s, first ? j : s.n - 1 - j);
        }
        if (yard != null) {   // the way in is from the yard
            Face y = f.face(low, yard);
            int i = yard == Direction.EAST ? 3 : y.n - 4;
            y.set(i, 2, 0, Frame.log(l.post, Direction.Axis.X));
            f.door(y, i, 0, l.door, false);
            hood(y, i);
            di = -9;
        } else {
            Face at = cut == Cut.PORCH ? f.new Face(doorX, low.z0() + 2, 1, Direction.NORTH) : front;
            int i = cut == Cut.PORCH ? 0 : di;
            at.set(i, 2, 0, Frame.log(l.post, Direction.Axis.X));
            f.door(at, i, 0, l.door, di > front.n / 2);
        }
        if (!jetty && balcony == null && bays.isEmpty() && body != Body.SETBACK && body != Body.ARCADE && !l.flat && k.chance(0.5) && cut != Cut.PORCH) hood(front, di);
        if (k.garden > 0 && yard == null || body == Body.REAR) {   // the way to the garden or the back building, away from the stair
            Face back = f.face(low, Direction.SOUTH);
            int bx = backDoor();
            boolean inner = body == Body.REAR && low2.inside(bx, low.z1() + 1);
            if (k.garden > 0 || inner) {
                int i = low.x1() - bx;
                back.set(i, 2, 0, Frame.log(l.post, Direction.Axis.X));
                f.door(back, i, 0, l.door, false);
            }
        }
        if (annex != null) annex.openings(k.garden > 0);
        boolean glass = inn() || type == BuildingType.HOUSE_TALL || k.chance(0.3) && l.below == Wall.STONE;
        double face = k.roll(501);   // the ground floor to the street: small barred windows, glass with shutters, or a stable gate
        glass |= !shopHouse() && face < 0.3;
        if (!shopHouse() && !inn() && face > 0.72 && yard == null && cut == Cut.NONE && front.n >= 7 && body != Body.SETBACK) gate(front, di);
        for (Box b : new Box[]{low, low2}) {
            if (b == null || b == low2 && body != Body.TERRACE && up2 == null) continue;
            for (Direction q : Frame.SIDES) {
                if (sh.party(q, b)) continue;
                Face a = f.face(b, q);
                int[] at = Frame.posts(a.n, 3.6);
                for (int j = 1; j < at.length - 1; j++) {
                    int i = at[j];
                    if (sh.nearDoor(a.px(i, 0), a.pz(i, 0)) || b == low && q == Direction.NORTH && Math.abs(i - di) < 2 || !sh.open(a, b, lows)[i] || !Kit.full(a.at(i, 1, 0))) continue;
                    if (q == Direction.SOUTH && j % 2 == 0 || body == Body.PASSAGE && q == (left ? Direction.WEST : Direction.EAST)) continue;
                    if (shopHouse() && q == Direction.NORTH) continue;
                    boolean street = glass && q == Direction.NORTH;
                    a.set(i, 1, 0, street || inn() ? l.pane : l.bars);
                    if (street && ground > 3) a.set(i, 2, 0, l.pane);
                    if (street && type != BuildingType.TAVERN && a.n > 7) for (int s = -1; s <= 1; s += 2) if (Math.abs(i + s - di) > 1) a.put(i + s, 1, 1, Kit.shutter(l.shutter, Direction.NORTH));
                }
            }
        }
    }

    /** A gate of two leaves for the beasts and the cart, as far from the house door as the wall allows. */
    private void gate(Face a, int di) {
        int i = di > a.n / 2 ? 1 + (a.n > 8 ? 1 : 0) : a.n - 3 - (a.n > 8 ? 1 : 0);
        if (Math.abs(i - di) < 2 || Math.abs(i + 1 - di) < 2) return;
        if (body == Body.ARCADE) for (int j : Frame.posts(a.n, 3.6)) if (j == i || j == i + 1) return;
        sh.clear(a, i, i + 1, 0, 2);
        for (int j = i; j <= i + 1; j++) a.set(j, 2, 0, l.below == Wall.LIME || l.below == Wall.MUD ? l.infill.at(a.px(j, 0), 2, a.pz(j, 0)) : Frame.log(l.post, Direction.Axis.X));
        f.doubleDoor(a, i, 0, l.door);
    }

    /** Column of the door in the back wall, away from the stair. */
    private int backDoor() {
        int n = low.w() >= 9 ? 2 : 1;
        return toRight ? low.x0() + n : low.x1() - n;
    }

    /** A little tiled roof on brackets over the door. */
    private void hood(Face a, int i) {
        if (!l.flat) for (int j = i - 1; j <= i + 1; j++) a.put(j, 2, 1, top(l.tile.slab().at(a.px(j, 1), 2, a.pz(j, 1))));
    }

    /** Wide counter under a hinged board, open to the street by day. */
    private void shopFront(Face a, int di) {
        int lo = corner() < 0 ? cut == Cut.NONE ? 1 : cut == Cut.ONE ? 2 : 3 : 1, hi = corner() > 0 ? a.n - 1 - (cut == Cut.NONE ? 1 : cut == Cut.ONE ? 2 : 3) : a.n - 2;
        boolean glazed = corner() == 0 && k.roll(502) < 0.4;   // a window for the goods, or the open counter
        for (int i = lo; i <= hi; i++) if (Math.abs(i - di) >= 2) if (glazed) {
            a.set(i, 0, 0, under == l.below ? l.board : l.plinth.at(a.px(i, 0), 0, a.pz(i, 0)));
            a.set(i, 1, 0, l.pane);
            a.set(i, 2, 0, ground > 3 ? l.pane : Frame.log(l.post, Direction.Axis.X));
        } else counter(a, i);
    }

    private void counter(Face a, int i) {
        boolean high = ground > 3 && corner() != 0;
        if (high && l.below == Wall.STONE) a.paint(i, 0, l.plinth); else a.set(i, 0, 0, l.board);
        a.set(i, 0, 1, Frame.AIR);
        a.set(i, high ? 3 : 2, 0, Frame.log(l.post, Direction.Axis.X));
        if (high) {   // tall enough for shutters that fold up over the counter
            BlockState flap = B(l.frameWood + "_trapdoor").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH).trySetValue(BlockStateProperties.HALF, net.minecraft.world.level.block.state.properties.Half.TOP);
            a.set(i, 2, 0, flap);
            a.set(i, 2, 1, flap);
        }
        a.set(i, 1, 0, B(l.frameWood + "_trapdoor").trySetValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH).trySetValue(BlockStateProperties.HALF, net.minecraft.world.level.block.state.properties.Half.BOTTOM));
    }

    // ================================================================================================= the corner of two streets

    /** Takes the corner off the ground floor, so that carts get round it; the upper floors go on over it on a bracket or a post. */
    private void cut() {
        int s = corner(), cx = s < 0 ? low.x0() : low.x1(), cz = low.z0(), n = cut == Cut.ONE ? 1 : 2;
        for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) {
            if (cut == Cut.THREE && i + j > 1) continue;
            for (int y = 0; y < ground; y++) k.set(cx - s * i, y, cz + j, Frame.AIR);
            k.set(cx - s * i, -1, cz + j, l.p.dressed());
        }
        for (int y = 0; y < ground; y++) {
            BlockState q = l.below == Wall.STONE ? l.quoin.at(cx, y, cz) : y == 0 ? l.p.dressed() : l.post;
            if (cut == Cut.PORCH) {
                for (int j = 0; j < 3; j++) { k.set(cx - 2 * s, y, cz + j, j == 1 ? low(cx - 2 * s, y, cz + j) : q); k.set(cx - j * s, y, cz + 2, j == 1 ? low(cx - j * s, y, cz + 2) : q); }
                k.set(cx, y, cz, y == 0 ? l.p.dressed() : l.below == Wall.STONE && k.roll(195) < 0.6 ? l.p.dressedWall() : l.post);
            } else {
                int m = n - (cut == Cut.THREE ? 1 : 0);
                k.set(cx - s * m, y, cz + m, q);
                k.set(cx - s * n, y, cz, q);
                k.set(cx, y, cz + n, q);
            }
        }
        if (cut == Cut.PORCH) { k.set(cx - 2 * s, 1, cz + 1, l.pane); k.set(cx - s, ground - 1, cz + 1, Kit.hanging(B("lantern"))); }
        else {
            k.set(cx, ground - 1, cz, stair(l.bracket, s < 0 ? Direction.EAST : Direction.WEST, true));
            if (cut == Cut.THREE) { k.set(cx - s, ground - 1, cz, stair(l.bracket, Direction.SOUTH, true)); k.set(cx, ground - 1, cz + 1, stair(l.bracket, s < 0 ? Direction.EAST : Direction.WEST, true)); k.set(cx, ground - 1, cz, l.board); }
        }
        for (int j = 0; j < 4; j++) { drop(cx + s, cz + j); drop(cx - s * j, cz - 1); }
        for (int y = 0; y < ground; y++) for (int j = 0; j < 2; j++) { int x = j == 0 ? cx + s : cx, z = j == 0 ? cz : cz - 1; if (y < ground - 1) k.set(x, y, z, Frame.AIR); else if (k.at(x, y, z).is(l.log.getBlock())) k.set(x, y, z, !jetty ? Frame.AIR : stair(l.bracket, j == 1 ? Direction.SOUTH : s < 0 ? Direction.EAST : Direction.WEST, true)); }   // the crossed ends of the logs
    }

    private BlockState low(int x, int y, int z) { return l.below == Wall.STONE ? l.stone.at(x, y, z) : y == 0 ? l.foot.at(x, y, z) : l.infill.at(x, y, z); }

    private static boolean edge(int x, int z, int r) {
        for (Direction q : Frame.SIDES) { int a = x + q.getStepX(), b = z + q.getStepZ(); if (a * a + b * b > r) return true; }
        return false;
    }

    /** A full block that goes with the tiles. */
    private static BlockState shell(Frame.Cover c, int x, int y, int z) {
        String s = Look.name(c.slab().at(x, y, z)).replace("_slab", "");
        return s.equals("brick") || s.endsWith("_brick") || s.endsWith("_tile") ? B(s + "s") : s.startsWith("cobble") || s.startsWith("mossy") || s.contains("copper") || s.contains("stone") || s.contains("deepslate") || s.contains("tuff") ? B(s) : c.full().at(x, y, z);
    }

    private void drop(int x, int z) { for (int y = 0; y < ground - 1; y++) if (Kit.isShutter(k.at(x, y, z))) k.set(x, y, z, Frame.AIR); }

    /** A round turret at the corner of the upper floors with a pointed roof of its own, open to the rooms behind it. */
    private void turret() {
        int s = corner(), cx = (s < 0 ? up.x0() : up.x1()) - s, cz = up.z0() + 1;
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            if (x * x + z * z > 5) continue;
            boolean room = up.inside(cx + x, cz + z), wall = Math.max(Math.abs(x), Math.abs(z)) == 2;
            if (cx + x < 0 || cx + x >= k.w || cz + z < 0) continue;
            for (Level v : levels) {
                k.set(cx + x, v.floor() - 1, cz + z, wall && !room ? v == first() ? stair(l.bracket, Tower.inward(x, z), true) : l.board : l.floorUp.at(cx + x, v.floor() - 1, cz + z));
                for (int y = v.floor(); y < v.beam(); y++) {
                    if (room) { if (!wall && Kit.full(k.at(cx + x, y, cz + z))) k.set(cx + x, y, cz + z, Frame.AIR); continue; }
                    k.set(cx + x, y, cz + z, !wall ? Frame.AIR : (x == 0 || z == 0) && y > v.floor() && y < v.floor() + 3 && y < v.beam() - 0 ? l.pane : l.above == Wall.LOGS ? l.board : l.above == Wall.STONE ? l.stone.at(cx + x, y, cz + z) : l.infill.at(cx + x, y, cz + z));
                }
                k.set(cx + x, v.beam(), cz + z, wall ? Frame.log(l.post, Math.abs(x) == 2 ? Direction.Axis.Z : Direction.Axis.X) : l.board);
            }
            if (!room && !wall && x * x + z * z > 0 && !low.in(cx + x, cz + z)) k.set(cx + x, ground - 1, cz + z, stair(l.bracket, Tower.inward(x, z), true));
        }
        int y = last().beam() + 1;
        for (int i = y; i < y + 2; i++) for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) if (x * x + z * z <= 5 && cx + x >= 0 && cx + x < k.w && cz + z >= 0) k.set(cx + x, i, cz + z, Math.max(Math.abs(x), Math.abs(z)) == 2 ? l.above == Wall.STONE ? l.stone.at(cx + x, i, cz + z) : l.infill.at(cx + x, i, cz + z) : i == y ? l.board : bottom(l.boardSlab));
        // rings of tiles, each a step further in, up to a ball or a spike
        int[] ring = {10, 5, 5, 2, 2};
        for (int i = 0; i < ring.length; i++) for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            int q = x * x + z * z, xx = cx + x, zz = cz + z;
            if (q > ring[i] || xx < 0 || xx >= k.w || zz < 0) continue;
            int next = i + 1 < ring.length ? ring[i + 1] : 0;
            boolean rim = q > next || i + 1 < ring.length && next == ring[i] && edge(x, z, ring[i]);
            k.set(xx, y + 2 + i, zz, !rim ? l.board : i == 0 ? l.tile.slab().at(xx, y + 2, zz) : i + 1 < ring.length && next == ring[i] ? shell(l.tile, xx, y + 2 + i, zz) : stair(l.tile.stair().at(xx, y + 2 + i, zz), Tower.inward(x, z), false));
        }
        k.set(cx, y + 2 + ring.length, cz, l.p.dressedWall());
        k.set(cx, y + 3 + ring.length, cz, B("lightning_rod"));
    }

    // ================================================================================================= stairs and rooms

    /** A stair in the house: cell before its foot, cell beside its head, its last step; whether it runs along the back wall. */
    private record Flight(int[] foot, int[] head, int[] top) {
    }

    /** Which end of the house holds the stair and the hearth. */
    private boolean toRight;

    /**
     * The stair from a floor to the next: along the back wall in wide houses, along the side wall in narrow ones, the flights
     * above each other. {@code rail}: whether the hole is guarded (it is not where the next flight goes up over it).
     */
    private Flight flight(int y, int n, boolean last) {
        Box in = low.grow(-1);
        boolean wide = in.w() >= 7;
        Direction dir = wide ? toRight ? Direction.EAST : Direction.WEST : Direction.SOUTH;
        int sx = wide ? toRight ? in.x1() - n : in.x0() + n : toRight ? in.x1() : in.x0(), sz = wide ? in.z1() : in.z1() - n;
        int dx = dir.getStepX(), dz = dir.getStepZ(), rx = wide ? 0 : toRight ? -1 : 1, rz = wide ? -1 : 0;   // towards the room
        f.flight(sx, y, sz, dir, n, l.boardStair, null);
        boolean boxed = l.winter < 10;
        int at = levelAt(y + n);
        if (boxed) well(sx, sz, dir, rx, rz, y + n, n, levels.get(at).beam(), last, last ? 0 : levels.get(at + 1).floor() - (y + n) - n);
        else for (int j = n - 4; j < n - 1; j++) k.set(sx + dx * j + rx, y + n, sz + dz * j + rz, l.fence);
        if (last && !boxed) k.set(sx + dx * (n - 4), y + n, sz + dz * (n - 4), l.fence);
        if (y == 0) {   // casks under the stair
            for (int j = 1; j < n; j++) k.set(sx + dx * j, 0, sz + dz * j, Inside.barrel());
            for (int j = 3; j < n; j++) k.set(sx + dx * j, 1, sz + dz * j, Inside.barrel());
        }
        if (wide && in.d() >= 6) for (int j = 1; j < 3; j++) for (int yy = y; yy < Math.min(y + j + 2, y + n - 1); yy++) if (k.free(sx + dx * j + rx, yy, sz + dz * j + rz)) k.set(sx + dx * j + rx, yy, sz + dz * j + rz, l.fence);   // handrail
        int off = boxed ? 2 : 1;
        return new Flight(new int[]{sx - dx, sz - dz}, new int[]{sx + (n - 1) * dx + off * rx, sz + (n - 1) * dz + off * rz}, new int[]{sx + (n - 1) * dx, sz + (n - 1) * dz});
    }

    /**
     * Cold winters: the stair is boarded in on the floor it leads to, with a door at its head, so that the fire warms one floor and not
     * the whole house. Under a second flight the boards end below its steps; {@code more}: steps it has more than the one below, as
     * its first step stands so much further out.
     */
    private void well(int sx, int sz, Direction dir, int rx, int rz, int floor, int n, int ceiling, boolean last, int more) {
        int dx = dir.getStepX(), dz = dir.getStepZ();
        for (int j = last ? n - 4 : 1 - more; j <= n; j++) {
            int x = sx + dx * j + rx, z = sz + dz * j + rz, to = last ? ceiling : Math.min(floor + j + more, ceiling);
            for (int y = floor; y < to; y++) k.set(x, y, z, this.in.boarding(x, y, z));
            if (j == n - 1) f.door(f.new Face(x, z, 1, Direction.getNearest(rx, 0, rz, Direction.NORTH)), 0, floor, l.door, false);
        }
        if (last) for (int y = floor; y < ceiling; y++) k.set(sx + dx * (n - 4), y, sz + dz * (n - 4), this.in.boarding(sx + dx * (n - 4), y, sz + dz * (n - 4)));
    }

    private int levelAt(int floor) {
        for (int i = 0; i < levels.size(); i++) if (levels.get(i).floor() == floor) return i;
        return 0;
    }

    private void inside() {
        Box in = low.grow(-1);
        List<Flight> up = new ArrayList<>();
        for (int i = 0, y = 0; i < levels.size(); y = levels.get(i++).floor()) up.add(flight(y, levels.get(i).floor() - y, i == levels.size() - 1));
        flights = up;
        Flight a = up.get(0), b = up.size() > 1 ? up.get(1) : null;
        // ---- ways through between the parts
        if (annex != null && annex.use != Annex.Use.WOOD && body != Body.REAR || up2 != null || body == Body.TERRACE) {
            int wx = left ? low.x0() : low.x1(), wz = low2.z0() + 2;
            Face w = f.new Face(wx, wz, 1, left ? Direction.WEST : Direction.EAST);
            f.door(w, 0, 0, l.door, false);
            w.set(0, 2, 0, Frame.log(l.post, Direction.Axis.X));
            if (up2 != null) f.door(w, 0, first().floor(), l.door, false);
        }
        want = type.beds(k.s.variant());
        // ---- beds first, top floor down, so that they stand where they stand whatever is furnished later
        List<Runnable> later = new ArrayList<>();
        Runnable beds = livingFloor(first(), a, b, later);   // its chimney goes up through the floor above
        for (int i = levels.size() - 1; i > 0; i--) bedFloor(levels.get(i), up.get(i), i + 1 < up.size() ? up.get(i + 1) : null);
        if (up2 != null) want -= this.in.chamber(this.in.room(up2.grow(-1), first().floor(), first().beam()), want);
        beds.run();
        groundFloor(a, later);
        for (Runnable r : later) r.run();
    }

    private int want;

    /** A floor of bedrooms above the living floor; {@code on}: the flight that goes on up from it. */
    private void bedFloor(Level v, Flight s, Flight on) {
        int[] foot = on == null ? null : on.foot;
        Box all = gallery != null && v == last() ? new Box(up.x0() + 1, up.z0() + 3, up.x1() - 1, up.z1() - 1) : up.grow(-1);
        Box main = all, side = null;
        if (all.w() >= 9) {
            int px = partitionAt(all, v);
            if (px != NONE) this.in.partition(all, true, px, all.z1() - 2, v.floor(), v.beam());
            if (px != NONE) side = toRight ? new Box(all.x0(), all.z0(), px - 1, all.z1()) : new Box(px + 1, all.z0(), all.x1(), all.z1());
            if (px != NONE) main = toRight ? new Box(px + 1, all.z0(), all.x1(), all.z1()) : new Box(all.x0(), all.z0(), px - 1, all.z1());
        }
        if (side != null) want -= this.in.chamber(this.in.room(side, v.floor(), v.beam(), s.head, s.top, foot), want > 0 ? Math.max(1, want - 1) : 0);
        want -= this.in.chamber(this.in.room(main, v.floor(), v.beam(), s.head, s.top, foot), want);
    }

    static final int NONE = Integer.MIN_VALUE + 1;

    /** Where the board wall between hall and chamber stands: clear of the stair, the bays and the balcony's door. */
    private int partitionAt(Box in, Level v) {
        int want = 3 + (in.w() > 11 ? 1 : 0), px = NONE, next = levels.indexOf(v) + 1, steps = next < levels.size() ? levels.get(next).floor() - v.floor() + 2 : 5, room = (toRight ? low.x1() - 1 - steps - in.x0() : in.x1() - low.x0() - 1 - steps);
        int[] fronts = {up.z0(), up.z1(), gallery != null && v == last() ? up.z0() + 2 : up.z0()};
        // {@code n} cells for the chamber, at most up to the stairwell; first where the wall ends between two windows
        for (int pass = 0; pass < 2 && px == NONE; pass++) for (int j : pass == 0 ? new int[]{0, -1, 1, 2, -2, 3} : new int[]{0, -1, 1, 2}) {
            int n = want + j, x = toRight ? in.x0() + n : in.x1() - n;
            boolean ok = n >= 2 && n <= room && x != balconyDoor;
            for (Box b : bays) ok &= x <= b.x0() || x >= b.x1();
            if (pass == 0) for (int z : fronts) for (int y = v.floor(); y < v.beam(); y++) ok &= !glass(x, y, z);
            if (ok) { px = x; break; }
        }
        if (px == NONE) return NONE;
        for (int z : fronts) for (int y = v.floor(); y < v.beam(); y++) {   // where it meets a window all the same, the whole window goes, not half of it
            if (!glass(px, y, z)) continue;
            int x0 = px, x1 = px;
            while (glass(x0 - 1, y, z)) x0--;
            while (glass(x1 + 1, y, z)) x1++;
            BlockState wall = k.at(x0 - 1, y, z);   // of what the wall beside it is made
            if (!Kit.full(wall) || wall.is(l.post.getBlock())) wall = k.at(x1 + 1, y, z);
            if (!Kit.full(wall) || wall.is(l.post.getBlock())) wall = l.above == Wall.LOGS ? l.log : l.infill.at(px, y, z);
            for (int x = x0; x <= x1; x++) k.set(x, y, z, wall);
            for (int x : new int[]{x0 - 1, x1 + 1}) for (int o : new int[]{z - 1, z + 1}) if (Kit.isShutter(k.at(x, y, o))) k.set(x, y, o, Frame.AIR);
        }
        return px;
    }

    private boolean glass(int x, int y, int z) { return !Kit.full(k.at(x, y, z)) && !k.free(x, y, z) && !(k.at(x, y, z).getBlock() instanceof net.minecraft.world.level.block.DoorBlock); }

    /** The column of the chimney, and the wall the hearth stands at. */
    private int[] stack;
    private Direction at;

    /** The flights of the house from below; those above the living floor must not meet the chimney. */
    private List<Flight> flights;

    /**
     * Finds a place for the hearth of the living floor: where it should be, else along that wall, the wall opposite or the back one, where
     * the floor stays in one piece, no door is near and nothing stands in the way of the flue up to the roof. Walls without a window first.
     * Every house has one: null only where the room has no such cell at all.
     */
    private int[] hearthPlace(Room h, Box hall, Level v, int cx, int cz, Direction to) {
        for (int pass = 0; pass < 3; pass++) for (Direction q : new Direction[]{to, to.getOpposite(), Direction.SOUTH}) {
            boolean back = q == Direction.SOUTH;
            int n = back ? hall.w() : hall.d(), from = back ? (n - 1) / 2 : cz - hall.z0();
            for (int j = 0; j < 2 * n; j++) {
                int i = from + ((j & 1) == 0 ? -j / 2 : (j + 1) / 2);
                if (i < 0 || i >= n || pass < 2 && i == 0 && !back) continue;   // the corner at the front window last
                int x = back ? hall.x0() + i : q == Direction.EAST ? hall.x1() : hall.x0(), z = back ? hall.z1() : hall.z0() + i;
                if (pass == 0 && (q != to || i != from)) continue;   // the place of old
                if (pass == 1 && glass(x + q.getStepX(), v.floor() + 1, z + q.getStepZ())) continue;
                if (h.fits(x, z) && clear(x, z, v) && h.has(x - q.getStepX(), z - q.getStepZ())) return new int[]{x, z, q.get3DDataValue()};
            }
        }
        return null;
    }

    /** Whether a flue may go up here from a floor to the roof: past no stair, no board wall of a stair, and not before a door. */
    private boolean clear(int x, int z, Level v) {
        for (int i = levels.indexOf(v); i < levels.size(); i++) {
            Level u = levels.get(i);
            for (int y = u.floor(); y < u.beam(); y++) if (!k.free(x, y, z)) return false;
            if (!Kit.full(k.at(x, u.floor() - 1, z))) return false;   // the hole over a stair
            for (int[] e : k.doors) if (e[1] == u.floor() && Math.abs(x - e[0]) + Math.abs(z - e[2]) < 2) return false;
            if (i + 1 < flights.size() && Arrays.equals(new int[]{x, z}, flights.get(i + 1).foot)) return false;
            if (i < flights.size() && (Arrays.equals(new int[]{x, z}, flights.get(i).head) || Arrays.equals(new int[]{x, z}, flights.get(i).top))) return false;
        }
        return true;
    }

    private Runnable livingFloor(Level v, Flight a, Flight b, List<Runnable> later) {
        int floor = v.floor(), beam = v.beam();
        boolean open = gallery != null && v == last();
        Box in = open && body == Body.GALLERY ? new Box(up.x0() + 1, up.z0() + 3, up.x1() - 1, up.z1() - 1) : up.grow(-1), hall = in, sleep = null;
        if (open && body == Body.CORNER_GALLERY) {
            int px = left ? gallery.x0() - 1 : gallery.x1() + 1;
            this.in.partition(new Box(in.x0(), up.z0() + 2, in.x1(), in.z1()), true, px, in.z1() - 2, floor, beam);
            sleep = left ? new Box(in.x0(), in.z0(), px - 1, in.z1()) : new Box(px + 1, in.z0(), in.x1(), in.z1());
            hall = left ? new Box(px + 1, in.z0() + 2, in.x1(), in.z1()) : new Box(in.x0(), in.z0() + 2, px - 1, in.z1());
        } else if (up2 == null && in.w() >= 9) {
            int px = partitionAt(in, v);
            if (px != NONE) this.in.partition(in, true, px, in.z1() - 2, floor, beam);
            if (px != NONE) sleep = toRight ? new Box(in.x0(), in.z0(), px - 1, in.z1()) : new Box(px + 1, in.z0(), in.x1(), in.z1());
            if (px != NONE) hall = toRight ? new Box(px + 1, in.z0(), in.x1(), in.z1()) : new Box(in.x0(), in.z0(), px - 1, in.z1());
        }
        Room h = this.in.room(hall, floor, beam, a.head, a.top, b == null ? null : b.foot);
        boolean wide = low.w() >= 9;
        Direction hw = toRight ? Direction.EAST : Direction.WEST;
        int cx = toRight ? hall.x1() : hall.x0(), cz = hall.z0() + (wide ? Math.max(1, hall.d() / 2 - 1) : Math.max(1, Math.min(2, hall.d() - 1 - floor - 1)));
        if (body == Body.TERRACE && left == !toRight) cz = hall.z0() + 3;
        this.in.stairs = b != null;
        int[] fire = hearthPlace(h, hall, v, cx, cz, hw);
        if (fire != null) {
            at = Direction.from3DDataValue(fire[2]);
            this.in.hearth(h, fire[0], fire[1], at, last().beam());
            stack = new int[]{fire[0], fire[1]};
        }
        this.in.stairs = false;
        for (Box q : bays) for (int x = q.x0() + 1; x < q.x1(); x++) k.set(x, floor, low.z0() - (low.z0() - q.z0() > 1 ? 1 : 0), stair(l.boardStair, Direction.NORTH, false));   // a seat in the bay
        later.add(() -> this.in.hall(h, bays.isEmpty() && balcony == null && gallery == null));
        Box chamber = sleep;
        return () -> {
            if (chamber != null) want -= this.in.chamber(this.in.room(chamber, floor, beam, a.head, a.top, b == null ? null : b.foot), want);
            if (want > 0) want -= h.beds(want);
        };
    }

    private void groundFloor(Flight s, List<Runnable> later) {
        Box in = low.grow(-1);
        Room g = this.in.room(in, 0, ground, s.foot);
        if (want > 0) want -= g.beds(want);
        // cold winters: a second fireplace under the same chimney where guests sit below
        if (l.winter < 2 && inn() && stack != null && at != Direction.SOUTH) for (int gz = Math.max(in.z0() + 1, stack[1]), i = 0; i < 3; i++) {
            int gx = at == Direction.EAST ? in.x1() : in.x0(), z = gz + (i == 2 ? -1 : i);
            if (!g.fits(gx, z)) continue;
            this.in.hearth(g, gx, z, at, ground, false);
            break;
        }
        if (shopHouse()) shop(g);
        else if (inn()) this.in.taproom(g);
        else if (type == BuildingType.WATERMILL) mill(g);
        else {
            boolean beasts = k.chance(0.5), byre = in.w() >= 7 && (annex == null || annex.use != Annex.Use.BYRE);
            if (byre) this.in.byre(g, toRight ? in.x1() : in.x0(), in.z0(), beasts ? new String[]{"cow", "cow", "sheep"} : new String[0]);
            if (type == BuildingType.FARMHOUSE) {
                int[] c = g.wallSpot(Direction.SOUTH);
                if (c == null) c = g.wallSpot(Direction.EAST);
                if (c != null) g.job(c[0], c[1], B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 5), "farmer");
            }
            this.in.stores(g);
        }
        if (annex != null) annex.furnish(this.in);
        else if (low2 != null) this.in.kitchen(this.in.room(low2.grow(-1), 0, ground));
    }

    private boolean inn() { return type == BuildingType.TAVERN || type == BuildingType.INN || type == BuildingType.HOTEL || cornerTavern(); }

    private void mill(Room g) {
        int[] c = g.wallSpot(Direction.SOUTH);
        if (c != null) g.job(c[0], c[1], B("composter").trySetValue(BlockStateProperties.LEVEL_COMPOSTER, 6), "farmer");
        g.anywhere(B("hay_block"));
        g.anywhere(Inside.barrel());
        g.anywhere(Inside.barrel());
        in.lamps(g);
    }

    private void shop(Room g) {
        String[][] trades = {{"cartography_table", "cartographer"}, {"loom", "shepherd"}, {"cauldron", "leatherworker"}, {"fletching_table", "fletcher"}, {"smoker", "butcher"}, {"lectern", "librarian"}};
        String[] t = trades[k.r.nextInt(trades.length)];
        int[] c = g.wallSpot(Direction.SOUTH);
        if (c == null) c = g.wallSpot(Direction.EAST);
        if (c != null) g.job(c[0], c[1], facing(B(t[0]), Direction.NORTH), t[1]);
        g.anywhere(Inside.barrel());
        g.anywhere(B("bookshelf"));
        g.anywhere(B("chest"));
        g.anywhere(Inside.barrel());
        in.lamps(g);
    }

    // ================================================================================================= outside

    private void outside() {
        // things by the wall: a bench by the door, a barrel, firewood
        Face a = f.face(low, Direction.NORTH);
        int di = doorX - low.x0();
        if (yard != null) return;
        if ((inn() || shopHouse()) && cut != Cut.PORCH) sh.sign(a, di > a.n / 2 ? di - 2 : di + 2, 2);
        if (square) return;   // people walk there
        int bench = di > a.n / 2 ? di - 3 : di + 3;
        if (bench > 0 && bench < a.n - 1 && k.chance(0.7) && !k.before(a.px(bench, 1), a.pz(bench, 1))) a.put(bench, 0, 1, stair(l.boardStair, Direction.SOUTH, false));
        if (cut == Cut.PORCH) return;
        if (!plain) new Life(sh).dress(low, doorX, up, first().floor() + 1, annex == null || annex.use != Annex.Use.WOOD);
    }

    /** The outside stair in the angle of the L: stone steps, without a rail as posts on steps never join to one, to a landing before the door of the living floor. */
    private void porchStair() {
        int floor = first().floor(), beam = first().beam();
        int z = low2.z0() - 1, end = left ? low.x0() - 1 : low.x1() + 1;   // landing beside the main part
        Direction up = left ? Direction.EAST : Direction.WEST;
        int sx = end - up.getStepX() * 4;
        for (int j = 0; j < 4; j++) {
            int x = sx + up.getStepX() * j;
            for (int q = 0; q < 2; q++) {
                k.set(x, j, z - q, stair(l.stoneStair, up, false));
                for (int y = 0; y < j; y++) k.set(x, y, z - q, l.stone.at(x, y, z - q));
            }
        }
        for (int q = 0; q < 2; q++) {
            for (int y = 0; y < 4; y++) k.set(end, y, z - q, y == 3 ? l.quoin.at(end, y, z - q) : l.stone.at(end, y, z - q));
        }
        k.set(end, 4, z - 1, l.fence);
        for (int y = 5; y < beam; y++) k.set(end, y, z - 1, l.fence);
        Face w = f.new Face(left ? low.x0() : low.x1(), z, 1, left ? Direction.WEST : Direction.EAST);
        for (int y = floor; y < floor + 2; y++) k.set(end, y, z, Frame.AIR);
        f.door(w, 0, floor, l.door, false);
        w.set(0, floor + 2, 0, l.post);
        k.c.doorAt(sx - up.getStepX(), z - 1, BuildingCatalogue.DOOR_FRONT);   // the outer row of the steps: log ends of the wing reach into the inner one
    }
}
