package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.Monasteries.Living;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Patch;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Place;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Site;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;

/**
 * The plan of one monastery on its ground: church and ranges first, in one of several forms that suit the place, then what its
 * monks live from round them, a low edge about all with a simple gate towards the road, paths, gardens, and the fields outside.
 *
 * <p>It is a pure function of the site, the materials and the ground it is handed, and asks nobody else for anything: every
 * chunk gets the same answer and draws its own part. The ground must hold everything within the site's radius.
 */
final class MonasteryPlan {
    /** How church and ranges lie to each other. */
    enum Form {
        /** Ranges round a garth beside the church. */
        GARTH,
        /** A closed square of ranges with the church free in its yard. */
        CLOSED,
        /** Three ranges round a yard that is open to the view, the church at its open side. */
        OPEN,
        /** Two ranges in an angle, the church in the open corner. */
        ANGLE,
        /** One long range and the church in line, along a terrace or under a rock wall. */
        ROW,
        /** Ranges and church on terraces one above the other. */
        TERRACES,
        /** The church free in the middle, single ranges round it that all look at it. */
        RING,
        /** Cells with a garden each behind a covered walk, the church before them. */
        CELLS
    }

    /** The gate: the column before it, its level, and the direction out. */
    record Gate(int x, int z, int y, Direction out) {
    }

    /** One building of the plan in the plan's own frame: {@code u} along the open side, {@code v} away from it. */
    private static final class Piece {
        final BuildingType type;
        final int variant, face, level;
        int u, v, gy, wealth = -1, repair = -1, floors;
        boolean left, right;
        char side;
        final boolean core;

        /** @param face 0 to the open side, 1 to the right of it, 2 away from it, 3 to the left; {@code level}: those of the same number stand on one level, -1 for its own */
        Piece(BuildingType type, int variant, int u, int v, int face, int level, boolean core) {
            this.type = type;
            this.variant = variant;
            this.u = u;
            this.v = v;
            this.face = face;
            this.level = level;
            this.core = core;
        }

        int a() { return (face & 1) == 0 ? type.width(variant) : type.depth(variant); }

        int b() { return (face & 1) == 0 ? type.depth(variant) : type.width(variant); }
    }

    /** Most rise of the ground under the main buildings that share a level. */
    private static final int CUT = 8;
    /** Outbuildings by size. */
    private static final int[] OUTS = {0, 1, 4, 6, 10, 16};

    final List<BuildingSite> sites = new ArrayList<>();
    Form form;
    int size;
    private Overlay.Baked work = Overlay.Baked.NONE;
    private int x0, z0, w, h;
    /** 2: walls, buildings, yards, paths, beds; 1: fields and orchards outside. */
    private byte[] use;
    private Gate gate;

    private final Site s;
    private final Palette pal;
    private final Terrain t;
    private final long seed;
    private final Direction front, along;
    /** 0 poor, 1 common, 2 rich. */
    private final int wealth;
    private final boolean ruin, dry;
    /** Whether only the room for it is asked for; and whether nothing but the one house has room that is cell and chapel in one. */
    private boolean only, alone;
    private final List<Piece> pieces = new ArrayList<>();
    private Layout l;

    private MonasteryPlan(Site s, Palette pal, Terrain t, Direction front) {
        this.s = s;
        this.pal = pal;
        this.t = t;
        this.seed = s.of().seed();
        this.front = front;
        this.along = front.getClockWise();
        this.wealth = s.of().wealth() < 0.3 ? 0 : s.of().wealth() < 0.7 ? 1 : 2;
        this.ruin = s.of().ruin();
        this.dry = pal.arid();
    }

    /** The monastery of a site; of a smaller size where the ground does not carry what it wants; null where nothing fits. */
    static MonasteryPlan of(Site s, Palette pal, Terrain t) {
        return of(s, pal, t, false);
    }

    /** What {@link #of} plans there as far as its houses, its {@link #size} and its gate, null where that is nothing: the same search, without the rest of the plan. */
    static MonasteryPlan room(Site s, Palette pal, Terrain t) {
        return of(s, pal, t, true);
    }

    private static MonasteryPlan of(Site s, Palette pal, Terrain t, boolean only) {
        for (int size = s.size(); size >= -1; size--) {
            // a hermit's door looks to whoever comes up the way, a larger house looks out over the land
            Direction view = Things.dir(s.facing()), road = size > 1 || s.road() == null ? view : Things.dir((float) Math.atan2(s.road().z() - s.z(), s.road().x() - s.x()));
            for (Direction front : road == view ? new Direction[]{view} : new Direction[]{road, view}) for (Form f : forms(s, pal, size)) {
                MonasteryPlan p = new MonasteryPlan(s, pal, t, front);
                p.size = Math.max(0, size);
                p.alone = size < 0;
                p.form = f;
                p.only = only;
                if (p.core() && p.finish()) return p;
            }
        }
        return null;
    }

    /** Whether it has built on, paved or planted the column: walls, buildings, yards, paths, beds. */
    boolean takes(int x, int z) { return at(x, z) == 2; }

    /** Whether it is one of its fields, orchards or vineyards outside, or a lane to one. */
    boolean fields(int x, int z) { int k = at(x, z); return k == 1 || k == LANE; }

    /** Whether it is one of the lanes to its fields, which the way to the gate may use. */
    boolean lane(int x, int z) { return at(x, z) == LANE; }

    private static final byte LANE = 3;

    Gate gate() { return gate; }

    private int at(int x, int z) { return x < x0 || z < z0 || x >= x0 + w || z >= z0 + h ? 0 : use[(z - z0) * w + x - x0]; }

    void draw(BlockSink sink, int chunkX, int chunkZ) {
        for (BuildingSite b : sites) if (SettlementPlacer.touches(b, chunkX << 4, chunkZ << 4)) BuildingCatalogue.place(b, new Paving.Mason(sink));
        if (work.touches(chunkX, chunkZ)) work.draw(sink, chunkX, chunkZ);
    }

    // ================================================================================================= frame and dice

    private int wx(int u, int v) { return s.x() + along.getStepX() * u - front.getStepX() * v; }

    private int wz(int u, int v) { return s.z() + along.getStepZ() * u - front.getStepZ() * v; }

    private Direction way(int face) { return switch (face & 3) { case 0 -> front; case 1 -> along; case 2 -> front.getOpposite(); default -> along.getOpposite(); }; }

    private double roll(int n) { return SettlementIndex.unit(SettlementIndex.mix(seed, 0x4D0, n)); }

    private double noise(int x, int z, int n) { return SettlementIndex.unit(SettlementIndex.mix(seed + n, x, z)); }

    // ================================================================================================= church and ranges

    /** The forms that suit a place, the one of this monastery first. */
    private static List<Form> forms(Site s, Palette pal, int size) {
        if (size < 2) return List.of(Form.ROW, Form.CELLS);
        List<Form> all = new ArrayList<>(switch (s.place()) {
            case LEDGE, GORGE -> List.of(Form.ROW, Form.CELLS, Form.ANGLE);
            case SPUR, CAPE -> List.of(Form.CLOSED, Form.RING, Form.ANGLE, Form.OPEN);
            case ISLAND -> List.of(Form.RING, Form.ANGLE, Form.GARTH, Form.CLOSED);
            case SLOPE -> List.of(Form.TERRACES, Form.OPEN, Form.ANGLE, Form.TERRACES, Form.CELLS);
            case VALLEY_HEAD -> List.of(Form.GARTH, Form.OPEN, Form.CELLS, Form.CLOSED);
            default -> List.of(Form.GARTH, Form.CLOSED, Form.CELLS, Form.RING, Form.OPEN);
        });
        boolean west = pal.tradition() == Tradition.INLAND || pal.tradition() == Tradition.NORTH_COAST || pal.tradition() == Tradition.HIGHLAND;
        if (west && all.contains(Form.GARTH)) all.add(Form.GARTH);
        java.util.Collections.rotate(all, -Math.floorMod(s.of().shape(), all.size()));
        List<Form> out = new ArrayList<>();
        for (Form f : all) if (!out.contains(f)) out.add(f);
        for (Form f : new Form[]{Form.ANGLE, Form.ROW}) if (!out.contains(f)) out.add(f);   // what fits nearly anywhere
        return out;
    }

    private record Kind(BuildingType type, int variant) {
        int w() { return type.width(variant); }

        int d() { return type.depth(variant); }
    }

    /** The church: one size larger than the rest where money came late. */
    private Kind church() {
        boolean late = wealth > 0 && roll(1) < 0.22, small = roll(2) < 0.4;
        return switch (Math.min(5, size + (late && size > 1 ? 1 : 0))) {
            case 0, 1 -> new Kind(BuildingType.CHAPEL, small ? 1 : 2);
            case 2 -> small ? new Kind(BuildingType.CHAPEL, 0) : new Kind(BuildingType.CHURCH, 0);
            case 3 -> new Kind(BuildingType.CHURCH, small ? 1 : 2);
            case 4 -> new Kind(BuildingType.CHURCH, small ? 3 : 4);
            default -> size == 5 && wealth == 2 && !small ? new Kind(BuildingType.MINSTER, 0) : new Kind(BuildingType.TOWN_CHURCH, 0);
        };
    }

    private Piece add(BuildingType type, int variant, int u, int v, int face, int level) {
        Piece p = new Piece(type, variant, u, v, face, level, true);
        pieces.add(p);
        return p;
    }

    /** Lays out church and ranges and finds the spot where they lie best; false where they do not fit. */
    private boolean core() {
        boolean flip = roll(3) < 0.5;
        if (size < 2) hermits();
        else {
            Kind c = church();
            int cw = c.w(), cd = c.d();
            switch (form) {
                case GARTH -> {
                    int v = size < 4 ? 8 : size == 4 ? 9 : 10, gw = BuildingType.CLOISTER.width(v), gd = BuildingType.CLOISTER.depth(v);
                    // on the sunny side of the church, where the ground does not say otherwise
                    boolean before = Math.cos(s.sun() - Math.atan2(front.getStepZ(), front.getStepX())) > 0.3 && roll(4) < 0.7;
                    int off = Math.max(0, (cd - gw) / 2);
                    add(BuildingType.CLOISTER, v, Math.max(0, (cd - gw) / 4) + (flip ? off : 0), before ? 0 : cw, before ? 2 : 0, 0);
                    add(c.type, c.variant, gw > cd ? (gw - cd) / 2 : 0, before ? gd : 0, flip ? 1 : 3, 0);
                    if (size == 5) add(BuildingType.CLOISTER, 2, Math.max(gw, cd) + 4, before ? 0 : cw + 2, 0, 1);
                }
                case CLOSED -> {
                    int v = size == 2 ? 6 : 7;
                    Piece q = add(BuildingType.CLOISTER, v, 0, 0, 0, 0);
                    q.floors = size > 3 ? 3 : 0;
                    if (v == 7) { q.side = 'C'; Kind k = new Kind(BuildingType.CHURCH, 0); add(k.type, k.variant, (q.a() - k.w()) / 2, 13, 0, 0); }
                    else add(c.type, c.variant, flip ? -cw - 3 : q.a() + 3, 2, 0, 1);
                    if (size == 5) { add(BuildingType.CLOISTER, 3, q.a() + 4, 3, 0, 2); add(BuildingType.CHURCH, 2, -19, 6, 0, 3); }
                }
                case OPEN -> {
                    int v = size < 4 ? 4 : 5;
                    Piece q = add(BuildingType.CLOISTER, v, 0, 0, 0, 0);
                    add(c.type, c.variant, flip ? -cw - 3 : q.a() + 3, Math.max(-4, q.b() - cd - 6), 0, 1);
                    if (size == 5) add(BuildingType.CLOISTER, 3, flip ? q.a() + 3 : -36, 2, 0, 2);
                }
                case ANGLE -> {
                    int v = size < 3 || size == 3 && roll(5) < 0.4 ? 2 : 3;
                    Piece q = add(BuildingType.CLOISTER, v, 0, 0, 0, 0);
                    add(c.type, c.variant, q.a() + 2, -Math.min(6, cd / 4), 0, 1);
                    if (size > 3) add(BuildingType.CLOISTER, size == 4 ? 0 : 4, q.a() + cw + 3, 2, 0, 2);
                }
                case ROW -> {
                    int v = size == 2 ? 0 : 1;
                    Piece q = add(BuildingType.CLOISTER, v, 0, 0, 0, 0);
                    if (size == 2 && c.type == BuildingType.CHURCH) c = new Kind(BuildingType.CHAPEL, 0);
                    add(c.type, c.variant, flip ? -c.w() - 1 : q.a() + 1, q.b() - Math.min(q.b(), c.d()), 0, 1);
                    if (size > 2) add(BuildingType.CLOISTER, size == 3 ? 0 : 1, flip ? q.a() + 1 : q.a() + c.w() + 3, 0, 0, 2);
                    if (size > 4) add(BuildingType.CLOISTER, 0, flip ? -c.w() - 24 : -23, 0, 0, 3);
                }
                case TERRACES -> {
                    Piece q = add(BuildingType.CLOISTER, size == 2 ? 0 : 1, 0, 0, 0, 0);
                    add(c.type, c.variant, flip ? 2 : Math.max(0, q.a() - cd - 2), q.b() + 5, flip ? 1 : 3, 1);
                    if (size > 2) add(BuildingType.CLOISTER, size == 3 ? 0 : 1, flip ? 8 : -4, q.b() + cw + 11, 0, 2);
                    if (size > 4) add(BuildingType.CLOISTER, 2, flip ? -28 : q.a() + 4, 8, 0, 3);
                }
                case RING -> ring(c, flip);
                default -> cells(c, flip);
            }
        }
        apart();
        return settle();
    }

    /**
     * No building of the middle stands in another: of two that would, the one laid out later, which is the lesser, moves off to
     * the nearest side where it is clear of all before it and still stands beside one, and is left out where there is none.
     */
    private void apart() {
        for (int j = 1; j < pieces.size(); j++) {
            Piece q = pieces.get(j);
            int u = q.u, v = q.v, best = Integer.MAX_VALUE, bu = 0, bv = 0;
            if (clear(q, j)) continue;
            for (Piece p : pieces.subList(0, j)) for (int side = 0; side < 4; side++) {
                q.u = side == 0 ? p.u + p.a() + 3 : side == 1 ? p.u - q.a() - 3 : u;
                q.v = side == 2 ? p.v + p.b() + 3 : side == 3 ? p.v - q.b() - 3 : v;
                int far = Math.abs(q.u - u) + Math.abs(q.v - v);
                if (far >= best || !clear(q, j) || !beside(q, j)) continue;
                best = far;
                bu = q.u;
                bv = q.v;
            }
            if (best > 24) pieces.remove(j--);
            else {
                q.u = bu;
                q.v = bv;
            }
        }
    }

    /** Whether a building stands a few blocks from one of the first {@code n}, and not only corner to corner. */
    private boolean beside(Piece q, int n) {
        for (Piece p : pieces.subList(0, n)) {
            int du = Math.max(p.u - q.u - q.a(), q.u - p.u - p.a()), dv = Math.max(p.v - q.v - q.b(), q.v - p.v - p.b());
            if (Math.max(du, dv) < 5 && Math.min(du, dv) < -3) return true;
        }
        return false;
    }

    /** Whether a building stands in none of the first {@code n}; a church may stand in the yard made for one. */
    private boolean clear(Piece q, int n) {
        for (Piece p : pieces.subList(0, n))
            if (q.u < p.u + p.a() && p.u < q.u + q.a() && q.v < p.v + p.b() && p.v < q.v + q.b() && !(p.type == BuildingType.CLOISTER && p.variant == 7 && q.type == BuildingType.CHURCH)) return false;
        return true;
    }

    /** One, two or three who live by themselves. */
    private void hermits() {
        boolean bare = pal.tradition() == Tradition.NORTH_COAST || s.place() == Place.ISLAND && pal.tradition() != Tradition.BOREAL, flip = roll(4) < 0.5;
        int kind = alone ? 0 : Math.floorMod(s.of().shape(), 3);
        if (size == 0) {
            if (bare && kind != 0) { add(BuildingType.HERMITAGE, 1, 0, 0, 0, 0); add(BuildingType.CHAPEL, 1, flip ? 10 : -10, 1, 0, 1); }
            else if (kind == 1) { add(BuildingType.HERMITAGE, 2, 0, 0, 0, 0); add(BuildingType.CHAPEL, 1, flip ? 11 : -11, 0, 0, 1); }
            else add(BuildingType.HERMITAGE, 0, 0, 0, 0, 0);
            return;
        }
        Kind c = church();
        // round a small yard, the church at its back
        int left = -c.w() / 2 - 2, right = left + c.w() + 4, own = bare ? 7 : 9;
        add(c.type, c.variant, left + 2, 6, 0, 0);
        add(BuildingType.HERMITAGE, bare ? 1 : kind == 0 ? 3 : 0, flip ? right : left - own, flip ? 1 : 3, kind == 0 && !bare ? flip ? 3 : 1 : 0, 1);
        add(BuildingType.HERMITAGE, bare ? 1 : 0, flip ? left - own : right, flip ? 4 : 1, 0, 2);
        if (kind == 2 || roll(5) < 0.5) add(BuildingType.HERMITAGE, bare ? 1 : 3, flip ? -14 : 1, bare ? -7 : -9, 2, 3);
    }

    /** Single ranges about a church that stands free, set back and forth so that the ring is many-sided. */
    private void ring(Kind c, boolean flip) {
        int cw = c.w(), cd = c.d(), gap = size < 4 ? 8 : 11, n = 1;
        add(c.type, c.variant, -cw / 2, 0, 0, 0);
        int right = -cw / 2 + cw + gap, left = -cw / 2 - gap - 12;
        boolean large = size > 3 || cd > 30;
        add(BuildingType.CLOISTER, large || size == 3 ? 1 : 0, (large || size == 3 ? -16 : -10) + (flip ? 3 : -3), cd + gap - 2, 0, n++);
        add(BuildingType.CLOISTER, large ? 1 : 0, right, flip ? 2 : -2, 3, n++);
        if (size > 2) add(BuildingType.CLOISTER, large ? 1 : 0, left, flip ? -3 : 3, 1, n++);
        if (size > 4) {
            add(BuildingType.CLOISTER, 0, right - 3, flip ? 37 : 33, 3, n++);
            add(BuildingType.CLOISTER, 0, left + 3, flip ? 32 : 38, 1, n++);
            add(BuildingType.CLOISTER, 0, flip ? -cw / 2 - 26 : cw / 2 + 5, -gap - 13, 2, n);
        }
    }

    /** A row of cells, each with its garden, along the back; church and common house before it. */
    private void cells(Kind c, boolean flip) {
        int n = size == 2 ? 3 : size == 3 ? 5 : size == 4 ? 7 : 9, cw = c.w(), cd = c.d(), wide = 7 * n;
        int back = Math.max(cd, 23) + 7;
        for (int i = 0; i < n; i++) {
            Piece q = add(BuildingType.HERMITAGE, 2, 7 * i, back, 0, 0);
            q.left = i > 0;
            q.right = i < n - 1;
        }
        if (size > 3) for (int i = 0; i < size - 1; i++) {   // round the corner
            Piece q = add(BuildingType.HERMITAGE, 2, flip ? -15 : wide + 2, back - 7 * (size - 2 - i) - 8, flip ? 1 : 3, 1);
            q.left = flip ? i > 0 : i < size - 2;
            q.right = flip ? i < size - 2 : i > 0;
        }
        add(c.type, c.variant, flip ? 0 : wide - cw, back - 7 - cd, 0, 2);
        add(BuildingType.CLOISTER, size > 3 ? 1 : 0, flip ? Math.max(cw + 6, wide - 12) : -Math.max(0, 12 + 6 + cw - wide), back - 7 - (size > 3 ? 33 : 21), flip ? 3 : 1, 3);
    }

    /** Finds the spot for the pieces laid out so far and their levels. */
    private boolean settle() {
        int u0 = Integer.MAX_VALUE, v0 = u0, u1 = Integer.MIN_VALUE, v1 = u1;
        for (Piece p : pieces) {
            u0 = Math.min(u0, p.u);
            v0 = Math.min(v0, p.v);
            u1 = Math.max(u1, p.u + p.a());
            v1 = Math.max(v1, p.v + p.b());
        }
        int R = (int) (Monasteries.walls(s.size()) * 0.7), mu = (u0 + u1) / 2, mv = (v0 + v1) / 2, bu = 0, bv = 0;
        double best = Double.MAX_VALUE;
        for (int dv = -R; dv <= R; dv += 3) for (int du = -R; du <= R; du += 3) {
            double c = 0.12 * Math.hypot(du, dv);
            for (Piece p : pieces) {
                c += cost(p.u + du - mu, p.v + dv - mv, p.a(), p.b());
                if (c >= best) break;
            }
            if (c >= best) continue;
            best = c;
            bu = du;
            bv = dv;
        }
        if (best == Double.MAX_VALUE) return false;
        for (Piece p : pieces) {
            p.u += bu - mu;
            p.v += bv - mv;
        }
        // one level for those that belong together: the middle one of the ground under them
        for (Piece p : pieces) {
            List<int[]> all = new ArrayList<>();
            for (Piece q : pieces) if (q == p || p.level >= 0 && q.level == p.level) all.add(grounds(q));
            int[] g = all.stream().flatMapToInt(Arrays::stream).sorted().toArray();
            p.gy = g[g.length / 2];
            if (p.gy - g[0] > CUT || g[g.length - 1] - p.gy > CUT) return false;
        }
        return true;
    }

    /** Cost of building on a piece of ground; infinite off the ground meant for the walls. */
    private double cost(int u0, int v0, int a, int b) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE, off = 0, n = 0;
        for (int v = 0; ; v = Math.min(b - 1, v + 4)) {
            for (int u = 0; ; u = Math.min(a - 1, u + 4)) {
                int x = wx(u0 + u, v0 + v), z = wz(u0 + u, v0 + v);
                if (!t.in(x, z) || t.wet(x, z)) return Double.MAX_VALUE;
                int g = t.ground(x, z), c = s.ground() == null ? -1 : s.ground().at(x, z);
                lo = Math.min(lo, g);
                hi = Math.max(hi, g);
                n++;
                if (c >= 0 ? s.ground().use()[c] != 2 : s.ground() != null) off++;
                if (u == a - 1) break;
            }
            if (v == b - 1) break;
        }
        if (hi - lo > 2 * CUT || off * 12 > n) return Double.MAX_VALUE;
        return (hi - lo) * (hi - lo) * 0.25 + 40.0 * off / n;
    }

    private int[] grounds(Piece p) {
        int[] g = new int[p.a() * p.b()];
        for (int v = 0, i = 0; v < p.b(); v++) for (int u = 0; u < p.a(); u++) g[i++] = t.ground(wx(p.u + u, p.v + v), wz(p.u + u, p.v + v));
        Arrays.sort(g);
        return g;
    }

    // ================================================================================================= the rest

    /** Everything else, in the order in which one thing leaves room for the next. */
    private boolean finish() {
        x0 = t.x0;
        z0 = t.z0;
        w = t.w;
        h = t.h;
        use = new byte[w * h];
        l = new Layout(t);
        if (!ruin) reserve();
        outs();
        for (Piece p : pieces) site(p);
        boolean[] in = inside();
        if (!wall(in)) return false;
        if (only) return true;
        forecourt(in);
        paths();
        layFields(in);
        l.smooth(24);
        boolean[] was = l.taken.clone();   // the slope outside the wall stays as it is
        for (int i = 0; i < in.length; i++) l.taken[i] |= !in[i];
        Earthworks.run(l, Things.works(pal), seed, true, true);
        for (int i = 0; i < in.length; i++) if (!in[i]) l.taken[i] = was[i];
        border();
        for (BuildingSite b : sites) plinth(b);
        for (Piece p : pieces) if (p.type == BuildingType.CLOISTER) yard(p);
        if (!ruin) gardens(in);
        planted(in);
        fields();
        for (int i = 0; i < use.length; i++) if (in[i] || l.kind[i] != Layout.NONE && use[i] == 0) use[i] = 2;
        l.emit();
        work = l.o.bake();
        return true;
    }

    private static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    private void site(Piece p) {
        Plot q = Plot.of(p.type, p.variant, way(p.face), p.gy);
        int ax = wx(p.u, p.v), az = wz(p.u, p.v), bx = wx(p.u + p.a() - 1, p.v + p.b() - 1), bz = wz(p.u + p.a() - 1, p.v + p.b() - 1);
        q.minX = Math.min(ax, bx);
        q.minZ = Math.min(az, bz);
        q.seed = SettlementIndex.mix(seed, p.type.ordinal() * 31 + pieces.indexOf(p), 3);
        q.joinLeft = p.left;
        q.joinRight = p.right;
        q.side = p.side;
        q.floors = p.floors;
        q.wealth = p.wealth >= 0 ? p.wealth : wealth;
        q.repair = ruin ? 0 : p.repair >= 0 ? p.repair : wealth == 0 && !p.core ? 1 : 2;
        for (int z = q.minZ; z < q.minZ + q.sizeZ(); z++) for (int x = q.minX; x < q.minX + q.sizeX(); x++) l.claim(x, z, Layout.PLOT, 2 * p.gy, 1);
        sites.add(q.site(t, pal, 12 + 8 * size));
    }

    // ------------------------------------------------------------------------------------------------- outbuildings

    /** What it has beside church and ranges, the most needed first: by what it lives from, its trade and the region. */
    private List<Kind> wanted() {
        List<Kind> out = new ArrayList<>();
        Tradition r = pal.tradition();
        boolean big = size > 3;
        List<Living> from = new ArrayList<>();
        for (Patch p : s.living()) from.add(p.living());
        if (size > 1) out.add(new Kind(BuildingType.STABLE, big ? 2 : 1));
        for (Living v : from) switch (v) {
            case VINES -> { out.add(new Kind(BuildingType.PRESS_HOUSE, big ? 1 : 0)); if (big) out.add(new Kind(BuildingType.ROOT_CELLAR, 1)); }
            case GRAIN -> { out.add(new Kind(BuildingType.BARN, big ? 0 : 2)); if (size > 2 && r != Tradition.DESERT && r != Tradition.SAVANNA) out.add(new Kind(BuildingType.PRESS_HOUSE, 2)); out.add(new Kind(BuildingType.GRANARY, big ? 1 : 0)); if (big && r != Tradition.TROPICS) out.add(new Kind(BuildingType.WINDMILL, 0)); }
            case OLIVES -> out.add(new Kind(BuildingType.PRESS_HOUSE, 3));
            case PASTURE -> { out.add(new Kind(BuildingType.HAY_BARN, big ? 0 : 1)); out.add(new Kind(BuildingType.SHED, 1)); }
            case WOOD -> out.add(new Kind(BuildingType.WOODCUTTER_YARD, 1));
            case FISH -> out.add(new Kind(BuildingType.SMOKEHOUSE, 1));
            case DATES -> out.add(new Kind(BuildingType.SHED, 2));
            case ORCHARD -> out.add(new Kind(BuildingType.PRESS_HOUSE, 0));
            case BEES -> { out.add(new Kind(BuildingType.BEE_HOUSE, 1)); if (big) out.add(new Kind(BuildingType.BEE_HOUSE, 0)); }
        }
        if (size > 1) out.add(new Kind(BuildingType.BAKEHOUSE, big ? 1 : 0));
        Kind[] trades = {new Kind(BuildingType.SMITHY, 1), new Kind(BuildingType.POTTERY, 1), new Kind(BuildingType.WOODCUTTER_YARD, 1), new Kind(BuildingType.DOVECOTE, 0), new Kind(BuildingType.BEE_HOUSE, 0),
                new Kind(BuildingType.SMOKEHOUSE, 0), new Kind(BuildingType.SMITHY, 0), new Kind(BuildingType.POTTERY, 2), new Kind(BuildingType.CART_SHED, 0)};
        int k = Math.floorMod(s.of().trade(), trades.length);
        if (size > 1) out.add(trades[k]);
        if (size > 2) out.add(new Kind(BuildingType.HOUSE, big ? 1 : 0));   // guests
        if (big) {
            out.add(new Kind(BuildingType.CLOISTER, 0));   // the sick
            out.add(new Kind(BuildingType.CHAPEL, 1));
            for (int i = 1; i < 5; i++) out.add(trades[(k + 2 * i) % trades.length]);
        }
        if (size == 5) {
            out.add(new Kind(BuildingType.INN, 0));
            out.add(new Kind(BuildingType.BARN, 4));
            out.add(new Kind(BuildingType.WAREHOUSE, 0));
            for (int i = 0; i < 4; i++) out.add(new Kind(BuildingType.COTTAGE, i & 1));   // those who work for it
        }
        if (size == 1) out.add(new Kind(BuildingType.SHED, 0));
        int most = OUTS[size];
        return ruin ? out.subList(0, Math.min(out.size(), most / 2)) : out.subList(0, Math.min(out.size(), most));
    }

    /** What a garden is for. */
    private enum Bed { HERBS, KITCHEN, BURIAL, POND, FORECOURT }

    /** Ground kept for a garden within the wall, in the plan's frame. */
    private record Garden(Bed of, int u, int v, int a, int b) {
    }

    private final List<Garden> gardens = new ArrayList<>();

    /** Keeps ground for the gardens before the outbuildings take it: the dead by the church, herbs and vegetables near the ranges, a pond where they fish. */
    private void reserve() {
        for (Piece p : pieces) if (size > 1 && p.core && sacred(p.type)) {   // nothing stands before the church
            int deep = 7 + size, wide = (p.face & 1) == 0 ? p.a() : p.b();
            gardens.add(switch (p.face) {
                case 0 -> new Garden(Bed.FORECOURT, p.u, p.v - deep, wide, deep);
                case 1 -> new Garden(Bed.FORECOURT, p.u + p.a(), p.v, deep, wide);
                case 2 -> new Garden(Bed.FORECOURT, p.u, p.v + p.b(), wide, deep);
                default -> new Garden(Bed.FORECOURT, p.u - deep, p.v, deep, wide);
            });
        }
        boolean fish = false;
        for (Patch p : s.living()) fish |= p.living() == Living.FISH;
        if (size > 1) garden(Bed.BURIAL, size < 4 ? 13 : 19, size < 4 ? 11 : 16, true);
        garden(Bed.KITCHEN, size < 2 ? 9 : 12, size < 2 ? 6 : 8, false);
        if (size > 1) garden(Bed.HERBS, 9, 7, false);
        if (size > 1 && fish) garden(Bed.POND, 10, 7, false);
        if (size > 2) garden(Bed.KITCHEN, 12, 8, false);
        if (size > 4) garden(Bed.KITCHEN, 15, 11, false);
    }

    /** The most level free spot near the church or near the ranges, on the side away from the road. */
    private void garden(Bed of, int la, int lb, boolean church) {
        Piece at = pieces.get(0);
        for (Piece p : pieces) if (sacred(p.type) == church) { at = p; break; }
        double au = at.u + at.a() / 2.0, av = at.v + at.b() / 2.0, least = 1e9;
        int R = (int) (Monasteries.walls(s.size()) * 1.1), n = gardens.size();
        Garden best = null;
        for (int turn = 0; turn < 2; turn++) {
            int a = turn == 0 ? la : lb, b = turn == 0 ? lb : la;
            for (int v = -R; v <= R; v += 2) for (int u = -R; u <= R; u += 2) {
                double c = Math.hypot(u + a / 2.0 - au, v + b / 2.0 - av) + 5 * noise(u, v, 70 + n) + toRoad(u + a / 2, v + b / 2) * 4;
                if (c >= least || !clear(u, v, a, b, 3) || !near(u + a / 2, v + b / 2)) continue;
                double g = cost(u, v, a, b);
                if (g > 6) continue;
                c += 3 * g;
                if (c >= least) continue;
                least = c;
                best = new Garden(of, u, v, a, b);
            }
        }
        if (best != null) gardens.add(best);
    }

    /** Not on top of the rock wall or at the foot of the drop: within a few steps of the level of church or ranges. */
    private boolean near(int u, int v) {
        int x = wx(u, v), z = wz(u, v), g = t.in(x, z) ? t.ground(x, z) : Integer.MIN_VALUE;
        for (Piece p : pieces) if (p.core && g > p.gy - 8 && g < p.gy + 8) return true;
        return false;
    }

    /** 1 on the side of the road, -1 on the other. */
    private double toRoad(int u, int v) {
        if (s.road() == null) return 0;
        double rx = s.road().x() - s.x(), rz = s.road().z() - s.z(), x = wx(u, v) - s.x(), z = wz(u, v) - s.z();
        return (x * rx + z * rz) / Math.max(1, Math.hypot(rx, rz) * Math.hypot(x, z));
    }

    /** Places them round church and ranges, their fronts to the middle; one that finds no level spot is left out. */
    private void outs() {
        double mu = 0, mv = 0;
        for (Piece p : pieces) {
            mu += (p.u + p.a() / 2.0) / pieces.size();
            mv += (p.v + p.b() / 2.0) / pieces.size();
        }
        int R = (int) (Monasteries.walls(s.size()) * 1.15), n = 0;
        for (Kind k : wanted()) {
            // beasts, carts and guests near the road, the sick and the quiet trades away from it
            boolean quiet = k.type == BuildingType.CLOISTER || k.type == BuildingType.CHAPEL || k.type == BuildingType.BEE_HOUSE;
            Piece best = null;
            double least = 1e9;
            n++;
            for (int v = -R; v <= R; v += 2) for (int u = -R; u <= R; u += 2) for (int f = 0; f < 4; f++) {
                Piece p = new Piece(k.type, k.variant, u, v, f, -1, false);
                double cu = u + p.a() / 2.0, cv = v + p.b() / 2.0, du = mu - cu, dv = mv - cv, far = Math.hypot(du, dv);
                // the front looks to the middle
                double fu = f == 1 ? 1 : f == 3 ? -1 : 0, fv = f == 0 ? -1 : f == 2 ? 1 : 0, look = (fu * du + fv * dv) / Math.max(1, far);
                if (look < 0.65 || far + 8 > Monasteries.walls(s.size()) * 1.35) continue;
                double c = far * (k.type == BuildingType.WINDMILL ? -0.6 : 0.9) + 9 * noise(u, v, 10 + n) - 6 * look + (quiet ? 9 : -9) * toRoad((int) cu, (int) cv);
                if (c >= least || !clear(u, v, p.a(), p.b(), k.type == BuildingType.BEE_HOUSE ? 2 : 4) || !near((int) cu, (int) cv)) continue;
                double g = cost(u, v, p.a(), p.b());
                if (g > 9) continue;
                c += 2 * g;
                if (c >= least) continue;
                least = c;
                best = p;
            }
            if (best == null) continue;
            int[] g = grounds(best);
            best.gy = g[g.length / 2];
            if (g[g.length - 1] - best.gy > 4 || best.gy - g[0] > 4) continue;
            best.repair = !ruin && roll(20 + n) < 0.15 ? 1 : -1;
            pieces.add(best);
        }
    }

    /** Whether a piece keeps its distance from the others and from the ground before their doors. */
    private boolean clear(int u, int v, int a, int b, int gap) {
        for (Garden q : gardens) if (u < q.u + q.a + 2 && u + a > q.u - 2 && v < q.v + q.b + 2 && v + b > q.v - 2) return false;
        for (Piece q : pieces) {
            int f = q.core ? 7 : 4, u0 = q.u - (q.face == 3 ? f : gap), v0 = q.v - (q.face == 0 ? f : gap), u1 = q.u + q.a() + (q.face == 1 ? f : gap), v1 = q.v + q.b() + (q.face == 2 ? f : gap);
            if (u < u1 && u + a > u0 && v < v1 && v + b > v0) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------------------------------------- wall and gate

    /** What lies within the wall: the buildings and some ground round them, its notches filled; or a round about all. */
    private boolean[] inside() {
        boolean[] in = new boolean[w * h];
        int pad = size < 2 ? 5 : size < 4 ? 6 : 8;
        boolean round = size > 0 && size < 5 && (s.place() == Place.SPUR || s.place() == Place.ISLAND || form == Form.RING) && roll(6) < 0.75;
        if (round) {
            double cx = 0, cz = 0, r = 0;
            for (BuildingSite b : sites) { cx += (b.minX() + b.sizeX() / 2.0) / sites.size(); cz += (b.minZ() + b.sizeZ() / 2.0) / sites.size(); }
            for (BuildingSite b : sites) for (int i = 0; i < 4; i++) r = Math.max(r, Math.hypot(b.minX() + (i & 1) * b.sizeX() - cx, b.minZ() + (i >> 1) * b.sizeZ() - cz));
            for (int i = 0; i < in.length; i++) in[i] = Math.hypot(x0 + i % w + 0.5 - cx, z0 + i / w + 0.5 - cz) < r + 3;
        } else {
            List<double[]> about = new ArrayList<>();
            for (BuildingSite b : sites) for (int i = 0; i < 4; i++) about.add(new double[]{b.minX() - pad + (i & 1) * (b.sizeX() + 2 * pad), b.minZ() - pad + (i >> 1) * (b.sizeZ() + 2 * pad)});
            for (Garden g : gardens) for (int i = 0; i < 4; i++) about.add(new double[]{wx(g.u - 3 + (i & 1) * (g.a + 5), g.v - 3 + (i >> 1) * (g.b + 5)) + 0.5, wz(g.u - 3 + (i & 1) * (g.a + 5), g.v - 3 + (i >> 1) * (g.b + 5)) + 0.5});
            List<double[]> corners = CurtainWall.outline(about, size < 2 ? 5 : size < 4 ? 6 : 8, size < 2 ? 8 : 14);
            for (int i = 0; i < in.length; i++) in[i] = CurtainWall.within(corners, x0 + i % w + 0.5, z0 + i / w + 0.5);
        }
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (Piece p : pieces) { lo = Math.min(lo, p.gy); hi = Math.max(hi, p.gy); }
        boolean[] bad = new boolean[in.length];
        for (int i = 0; i < in.length; i++) bad[i] = t.wy[i] != Terrain.DRY || t.g[i] < lo - 9 || t.g[i] > hi + 9;
        bad = grown(bad, 1, false);
        boolean cut = false;
        for (int i = 0; i < in.length; i++) {
            int x = i % w, z = i / w;
            boolean off = bad[i] || Math.hypot(x0 + x - s.x(), z0 + z - s.z()) > s.radius() - 4;
            cut |= off && in[i];
            in[i] &= (!off || l.kind[i] == Layout.PLOT) && x > 6 && z > 6 && x < w - 7 && z < h - 7;
        }
        if (cut) {   // no crumbs and tongues along a shore or an edge
            boolean[] was = in;
            in = grown(grown(in, 4, true), 4, false);
            for (BuildingSite b : sites) for (int z = b.minZ() - 3; z < b.minZ() + b.sizeZ() + 3; z++) for (int x = b.minX() - 3; x < b.minX() + b.sizeX() + 3; x++) if (t.in(x, z)) in[t.i(x, z)] = true;
            for (int i = 0; i < in.length; i++) in[i] &= was[i];
        }
        return in;
    }

    /** The cells within {@code r} of a set, measured along the axes; {@code back}: those that far inside it. */
    private boolean[] grown(boolean[] a, int r, boolean back) {
        boolean[] out = a.clone();
        for (int pass = 0; pass < 2; pass++) {
            boolean[] from = out;
            out = new boolean[a.length];
            int step = pass == 0 ? 1 : w, lines = pass == 0 ? h : w, len = pass == 0 ? w : h;
            for (int k = 0; k < lines; k++) {
                int o = pass == 0 ? k * w : k, last = -r - 1;
                for (int i = 0; i < len; i++) { if (from[o + i * step] != back) last = i; if (i - last <= r) out[o + i * step] = true; }
                last = len + r;
                for (int i = len - 1; i >= 0; i--) { if (from[o + i * step] != back) last = i; if (last - i <= r) out[o + i * step] = true; }
            }
            if (back) for (int i = 0; i < out.length; i++) out[i] = !out[i];
        }
        return out;
    }

    private boolean rim(boolean[] in, int i) {
        if (!in[i]) return false;
        for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) if (!in[i + b * w + a]) return true;
        return false;
    }

    /** Whether the hill rises steeply behind the edge: there the rock is the edge. */
    private boolean rock(boolean[] in, int i) {
        for (int b = -2; b <= 2; b++) for (int a = -2; a <= 2; a++) { int j = i + b * w + a; if (!in[j] && t.g[j] - t.g[i] > 2) return true; }
        return false;
    }

    /** What marks the edge of the precinct. Nothing of it is higher than one block: a monastery is no castle. */
    private enum Edge { WALL, HEDGE, PALING, OPEN }

    private enum Gateway { POSTS, ROOFED, ARCH }

    /** The columns of the edge, {x, z, first block over the ground}, for the check. */
    List<int[]> edgeColumns() {
        List<int[]> all = new ArrayList<>();
        for (int i : rim) if (low != null && low[i]) all.add(new int[]{x0 + i % w, z0 + i / w, t.g[i]});
        return all;
    }

    /** The cells of the edge, and the same as a map. */
    private final List<Integer> rim = new ArrayList<>();
    private boolean[] low;

    private Edge edge() {
        double q = roll(44);
        if (s.place() == Place.LEDGE || s.place() == Place.GORGE || s.place() == Place.ISLAND || s.place() == Place.CAPE) return Edge.WALL;   // over the drop and in the wind
        return switch (pal.tradition()) {
            case HIGHLAND, NORTH_COAST -> q < 0.75 ? Edge.WALL : Edge.OPEN;
            case COAST -> q < 0.65 ? Edge.WALL : q < 0.85 ? Edge.HEDGE : Edge.OPEN;
            case DESERT -> Edge.WALL;
            case STEPPE, SAVANNA -> q < 0.5 ? Edge.WALL : Edge.PALING;
            case BOREAL -> q < 0.6 ? Edge.PALING : q < 0.8 ? Edge.WALL : Edge.OPEN;
            case TROPICS -> q < 0.45 ? Edge.HEDGE : q < 0.75 ? Edge.PALING : Edge.OPEN;
            default -> q < 0.4 ? Edge.HEDGE : q < 0.8 ? Edge.WALL : Edge.OPEN;
        };
    }

    /** Claims the line of the edge and opens the gate where the road comes nearest. */
    private boolean wall(boolean[] in) {
        line(in);
        low = new boolean[w * h];
        double tx = s.road() == null ? s.x() + 60 * front.getStepX() : s.road().x(), tz = s.road() == null ? s.z() + 60 * front.getStepZ() : s.road().z(), least = 1e9;
        int at = -1;
        Direction dir = front;
        for (int i : rim) for (Direction q : SIDES) {
            int x = x0 + i % w, z = z0 + i / w;
            double c = Math.hypot(x - tx, z - tz) + 0.35 * Math.hypot(x - s.x() - 20 * front.getStepX(), z - s.z() - 20 * front.getStepZ())
                    + (q == front ? 0 : (q == front.getOpposite() ? 2 : 1) * (size < 3 ? 16 : 7));   // in at the front, not round the house
            if (c >= least) continue;
            int bend = opens(in, x, z, q, size < 2 ? 3 : 5, size < 2 ? 2 : 5);
            if (bend < 0 || (c += 3 * bend) >= least) continue;
            least = c;
            at = i;
            dir = q;
        }
        if (at < 0) return size < 2 && open();   // a hermit needs no gate
        at = straight(in, at, dir, size < 2 ? 3 : 5);
        int x = x0 + at % w, z = z0 + at / w, gy = Math.max(Math.min(t.ground(x + 2 * dir.getStepX(), z + 2 * dir.getStepZ()), t.g[at] + 1), t.g[at] - 1);
        // not so far below the ground inside, nor above it, that the way to the door would need a leap
        int within = t.ground(x - 3 * dir.getStepX(), z - 3 * dir.getStepZ());
        gy = Math.max(Math.min(gy, Math.max(within + 2, t.g[at] - 1)), Math.min(within - 2, t.g[at] + 1));
        gateway(x, z, gy, dir);
        gate = new Gate(x + 3 * dir.getStepX(), z + 3 * dir.getStepZ(), gy, dir);
        inner = new int[]{x - 3 * dir.getStepX(), z - 3 * dir.getStepZ()};
        for (int i : rim) if (l.kind[i] == Layout.NONE && !l.taken[i]) { l.claim(x0 + i % w, z0 + i / w, Layout.THING, 2 * t.g[i], 1); low[i] = true; }
        return true;
    }

    /** A simple gate over the way: two stone posts, at a hermit's garden with a gate between them, a small roof on four posts, or a plain arch. */
    private void gateway(int x, int z, int y, Direction out) {
        double q = roll(7);
        Gateway of = ruin || wealth == 0 || size < 2 && q < 0.6 ? Gateway.POSTS : size < 4 ? q < 0.3 ? Gateway.POSTS : q < 0.75 || dry ? Gateway.ROOFED : Gateway.ARCH : dry || q < 0.45 ? Gateway.ARCH : Gateway.ROOFED;
        Direction r = out.getClockWise();
        Palette p = Things.works(pal);
        Paving.Style st = style(1.6, true);
        boolean narrow = of == Gateway.POSTS && size < 2;
        for (int b = -3; b <= 2; b++) for (int a = -1; a <= 1; a++) {
            if (narrow && b == 0 && a != 0) continue;
            int gx = x + r.getStepX() * a + out.getStepX() * b, gz = z + r.getStepZ() * a + out.getStepZ() * b;
            l.claim(gx, gz, Layout.STREET, 2 * y, 0);
            Paving.lay(l, gx, gz, st, b, a, 0, 0);
            l.fill[t.i(gx, gz)] = p.rubble();
        }
        for (int side = -1; side <= 1; side += 2) for (int b = of == Gateway.ROOFED ? -1 : 0; b <= (of == Gateway.ROOFED ? 1 : 0); b++) {
            int px = x + r.getStepX() * (narrow ? 1 : 2) * side + out.getStepX() * b, pz = z + r.getStepZ() * (narrow ? 1 : 2) * side + out.getStepZ() * b;
            l.claim(px, pz, Layout.THING, 2 * y, 0);
            for (int k = Math.min(t.ground(px, pz), y) - 2; k < y; k++) l.o.set(px, k, pz, p.dressed());
            int high = of == Gateway.POSTS ? 2 : of == Gateway.ARCH ? 4 : 0;
            for (int k = 0; k < 6; k++) l.o.set(px, y + k, pz, k < high ? p.dressed() : Things.s(Blocks.AIR));
            if (of == Gateway.POSTS && !(ruin && side > 0)) l.o.set(px, y + 2, pz, !ruin && wealth > 0 ? Things.s(Blocks.LANTERN) : p.dressedSlab());
            if (of != Gateway.ROOFED) continue;
            if (b == 0) l.o.set(px, y, pz, pal.woodStairs().setValue(StairBlock.FACING, side > 0 ? r : r.getOpposite()));   // a seat in the shade
            else { l.o.set(px, y, pz, p.dressed()); l.o.set(px, y + 1, pz, pal.fence()); l.o.set(px, y + 2, pz, pal.fence()); }
        }
        if (narrow && !ruin) l.o.set(x, y, z, pal.fenceGate().setValue(FenceGateBlock.FACING, out).setValue(FenceGateBlock.OPEN, true));   // it stands open all day
        if (of == Gateway.ARCH) {
            for (int a = -2; a <= 2; a++) {
                int px = x + r.getStepX() * a, pz = z + r.getStepZ() * a;
                if (Math.abs(a) == 1) l.o.set(px, y + 3, pz, p.dressedStairs().setValue(StairBlock.FACING, a > 0 ? r : r.getOpposite()).setValue(StairBlock.HALF, Half.TOP));
                l.o.set(px, y + 4, pz, p.dressed());
                l.o.set(px, y + 5, pz, a == 0 ? p.dressed() : p.dressedSlab());
            }
            l.o.set(x, y + 6, z, p.dressedSlab());
        } else if (of == Gateway.ROOFED) {
            Direction.Axis along = r.getAxis();
            for (int a = -3; a <= 3; a++) for (int b = -2; b <= 2; b++) {
                int px = x + r.getStepX() * a + out.getStepX() * b, pz = z + r.getStepZ() * a + out.getStepZ() * b;
                if (b == 0) l.o.set(px, y + 5, pz, pal.roofSlab());
                else l.o.set(px, y + 5 - Math.abs(b), pz, pal.roofStairs().setValue(StairBlock.FACING, b > 0 ? out.getOpposite() : out));
                if (Math.abs(b) == 1 && Math.abs(a) < 3) l.o.set(px, y + 3, pz, pal.strippedLog().setValue(BlockStateProperties.AXIS, along));
                if (b == 0 && Math.abs(a) < 3) l.o.set(px, y + 4, pz, pal.roofPlanks());
            }
            l.o.set(x, y + 3, z, Things.s(Blocks.LANTERN).setValue(BlockStateProperties.HANGING, true));
        }
    }

    /** Draws the edge: a dry wall, a hedge or a fence of one block, or a row of trees with nothing between them. */
    private void border() {
        Edge e = edge();
        Tradition tr = pal.tradition();
        Palette p = Things.works(pal);
        List<int[]> trees = new ArrayList<>();
        for (int i : rim) {
            if (!low[i]) continue;
            int x = x0 + i % w, z = z0 + i / w, y = t.g[i];
            double q = noise(x, z, 15);
            if (e == Edge.OPEN) {
                l.kind[i] = Layout.NONE;
                boolean free = true;
                for (int[] o : trees) free &= Math.hypot(o[0] - x, o[1] - z) > 7;
                for (int b = -3; b <= 3 && free; b++) for (int a = -3; a <= 3; a++) free &= l.kind[i + b * w + a] == Layout.NONE || low[i + b * w + a];
                if (!free) continue;
                trees.add(new int[]{x, z});
                Things.tree(l, x, z, y, Things.treeOf(pal, false, roll(45)), Things.ageOf(0.2, SettlementIndex.mix(seed, x, z)), Things.Use.HEDGE, SettlementIndex.mix(seed, x, z));
                continue;
            }
            l.take(x, z);
            if (ruin && Layout.noise(x, z, 7, seed + 7) < (e == Edge.WALL ? 0.45 : 0.62)) continue;   // the rest is gone
            l.o.set(x, y, z, switch (e) {
                case HEDGE -> Things.leaves(q < 0.12 ? "azalea_leaves" : tr == Tradition.TROPICS ? "jungle_leaves" : "oak_leaves");
                case PALING -> pal.fence();
                default -> wealth == 2 && Math.floorMod(x + z, 9) == 0 ? p.dressed() : Things.wall(p, seed, x, z);
            });
        }
    }

    /** The column inside the gate. */
    private int[] inner;

    private boolean open() {
        rim.clear();
        inner = new int[]{s.x() + 8 * front.getStepX(), s.z() + 8 * front.getStepZ()};
        gate = new Gate(inner[0], inner[1], t.ground(inner[0], inner[1]), front);
        return true;
    }

    /** How far the wall bends within {@code half} cells to both sides; -1 where it bends too much or the ground before and behind is not open and even. */
    private int opens(boolean[] in, int x, int z, Direction q, int half, int inside) {
        Direction r = q.getClockWise();
        int g = t.ground(x, z), lo = 9, hi = -9;
        for (int a = -half; a <= half; a++) {
            int ax = x + r.getStepX() * a, az = z + r.getStepZ() * a, e = edge(in, ax, az, q);
            if (e > 5) return -1;
            lo = Math.min(lo, e);
            hi = Math.max(hi, e);
            for (int b = -inside; b <= 7; b++) {
                int px = ax + q.getStepX() * b, pz = az + q.getStepZ() * b;
                if (!t.in(px - 1, pz - 1) || !t.in(px + 1, pz + 1)) return -1;
                int i = t.i(px, pz);
                if (t.wy[i] != Terrain.DRY || l.kind[i] == Layout.PLOT || Math.abs(t.g[i] - g) > (Math.abs(a) < 2 ? 3 : 5)) return -1;
            }
        }
        return hi - lo > 3 || edge(in, x, z, q) != 0 ? -1 : hi - lo;
    }

    /** How many steps outwards the last cell inside lies, -3 to 3; 9 where the edge is not near. */
    private int edge(boolean[] in, int x, int z, Direction q) {
        for (int e = -3; e <= 3; e++) {
            int px = x + q.getStepX() * e, pz = z + q.getStepZ() * e;
            if (!t.in(px, pz) || !t.in(px + q.getStepX(), pz + q.getStepZ()) || !in[t.i(px, pz)]) return 9;
            if (!in[t.i(px + q.getStepX(), pz + q.getStepZ())]) return e;
        }
        return 9;
    }

    /** Lays the wall straight before the gate, on the outermost line it touches there, and returns the cell of the gate on it. */
    private int straight(boolean[] in, int at, Direction q, int half) {
        Direction r = q.getClockWise();
        int x = x0 + at % w, z = z0 + at / w, most = 0;
        for (int a = -half; a <= half; a++) most = Math.max(most, edge(in, x + r.getStepX() * a, z + r.getStepZ() * a, q));
        for (int a = -half; a <= half; a++) for (int b = 0; b <= most; b++) in[t.i(x + r.getStepX() * a + q.getStepX() * b, z + r.getStepZ() * a + q.getStepZ() * b)] = true;
        rim.clear();
        line(in);
        return t.i(x + q.getStepX() * most, z + q.getStepZ() * most);
    }

    private void line(boolean[] in) {
        for (int i = 0; i < in.length; i++) if (rim(in, i) && l.kind[i] != Layout.PLOT && !rock(in, i)) rim.add(i);
    }

    /** Stones under the edge of a plot that stands above the ground beside it. */
    private void plinth(BuildingSite b) {
        for (int z = b.minZ(); z < b.minZ() + b.sizeZ(); z++) for (int x = b.minX(); x < b.minX() + b.sizeX(); x++) {
            if (x > b.minX() && z > b.minZ() && x < b.minX() + b.sizeX() - 1 && z < b.minZ() + b.sizeZ() - 1) continue;
            int low = b.groundY();
            for (Direction d : SIDES) { int j = t.i(x + d.getStepX(), z + d.getStepZ()); if (l.kind[j] != Layout.PLOT) low = Math.min(low, t.g[j]); }
            for (int y = low - 1; y < b.groundY() - 1; y++) l.o.set(x, y, z, CurtainWall.stone(pal, seed, Stonework.Form.FULL, x, y, z, y - low, null, ruin));
        }
    }

    // ------------------------------------------------------------------------------------------------- court and paths

    private Paving.Style style(double half, boolean main) {
        Palette p = Things.works(pal);
        Paving.Kind k = wealth == 2 && size > 2 ? main ? Paving.Kind.FLAGS : Paving.Kind.COBBLES : main && size > 1 ? Paving.Kind.COBBLES : size < 2 ? Paving.Kind.TRAIL : Paving.Kind.GRAVEL;
        return new Paving.Style(k, half, main && wealth > 0, false, ruin ? 1 : 0.5, Math.max(0, Math.min(1, pal.wet() + (ruin ? 0.4 : 0))), Paving.Stones.of(p), p, seed);
    }

    private static boolean sacred(BuildingType k) { return k == BuildingType.CHAPEL || k == BuildingType.CHURCH || k == BuildingType.TOWN_CHURCH || k == BuildingType.MINSTER; }

    /** A paved place before the church. */
    private void forecourt(boolean[] in) {
        if (size < 2) return;
        for (Piece p : pieces) {
            if (!sacred(p.type) || !p.core) continue;
            int deep = 5 + size, half = Math.max(4, ((p.face & 1) == 0 ? p.a() / 2 : p.b() / 2) + (size > 3 ? 2 : 1));
            double cu = p.u + p.a() / 2.0, cv = p.v + p.b() / 2.0;
            Direction f = way(p.face), r = f.getClockWise();
            int mx = wx((int) cu, (int) cv), mz = wz((int) cu, (int) cv), out = ((p.face & 1) == 0 ? p.b() : p.a()) / 2;
            Paving.Style st = style(half, true);
            for (int b = 0; b <= deep + 1; b++) for (int a = -half; a <= half; a++) {
                int x = mx + f.getStepX() * (out + b) + r.getStepX() * a, z = mz + f.getStepZ() * (out + b) + r.getStepZ() * a;
                if (!t.in(x, z) || !in[t.i(x, z)] || l.kind[t.i(x, z)] != Layout.NONE || t.wet(x, z) || Math.abs(t.ground(x, z) - p.gy) > 4) continue;
                l.claim(x, z, Layout.SQUARE, 2 * p.gy, 0);
                Paving.lay(l, x, z, st, b, a, 0, 0);
                l.fill[t.i(x, z)] = pal.rubble();
            }
            if (ruin) continue;
            // a tree to one side of the way to the door, or a fountain where there is money
            boolean water = wealth == 2 && half > 6 && !dry;
            int a = (roll(8) < 0.5 ? -1 : 1) * (half - (water ? 3 : 2)), b = deep - (water ? 3 : 2), x = mx + f.getStepX() * (out + b) + r.getStepX() * a, z = mz + f.getStepZ() * (out + b) + r.getStepZ() * a;
            boolean free = t.in(x - 5, z - 5) && t.in(x + 5, z + 5);
            for (int j = water ? -3 : -1; j <= (water ? 3 : 1) && free; j++) for (int i = water ? -3 : -1; i <= (water ? 3 : 1); i++) free &= l.at(x + i, z + j) == Layout.SQUARE && !l.taken(x + i, z + j);
            if (!free) continue;
            if (water) Things.fountain(l, x, z, p.gy, 2, Things.works(pal));
            else {
                l.top[t.i(x, z)] = Things.s(dry ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK);
                Things.tree(l, x, z, p.gy, Things.treeOf(pal, true, roll(9)), Things.Age.GROWN, Things.Use.SQUARE, SettlementIndex.mix(seed, x, z));
                Things.bench(l, x + f.getStepX() - r.getStepX(), z + f.getStepZ() - r.getStepZ(), p.gy, r, f, 2, pal, wealth == 2);
            }
        }
    }

    /** From the gate to the church, and from every door to the nearest way that is there. */
    private void paths() {
        List<int[]> doors = new ArrayList<>();   // x, z, level, facing
        for (BuildingSite b : sites) {
            int lx = b.width() / 2, lz = -1;
            for (int[] d : BuildingCatalogue.doors(b)) if (d[1] <= 0) { lx = d[0]; lz = Math.min(-1, d[1]); if (d[2] == BuildingCatalogue.DOOR_FRONT) break; }
            doors.add(new int[]{b.worldX(lx, lz), b.worldZ(lx, lz), b.groundY(), b.facing().get2DDataValue(), sacred(b.type()) ? 0 : 1});
        }
        doors.sort((a, b) -> a[4] != b[4] ? a[4] - b[4] : Double.compare(Math.hypot(a[0] - inner[0], a[1] - inner[1]), Math.hypot(b[0] - inner[0], b[1] - inner[1])));
        int gy = l.y(inner[0], inner[1]);
        if (gate != null) gy = gate.y;
        boolean first = true;
        for (int[] d : doors) {
            int[] to = first ? new int[]{inner[0], inner[1], gy} : nearest(d[0], d[1]);
            boolean main = first;
            first = false;
            if (to == null) continue;
            Direction f = Direction.from2DDataValue(d[3]);
            Route.Params q = lane(main ? size < 2 ? 0.8 : 1.6 : size < 2 ? 0.6 : 1.1);
            double far = Math.hypot(to[0] - d[0], to[1] - d[1]);
            q.most = 14 * far + 200;
            if (far < 1.5) continue;
            // a way leaves a door straight for seven blocks; where there is less room it turns after two
            boolean room = true;
            for (int k = 1; k < 10; k++) { int x = d[0] + f.getStepX() * k, z = d[1] + f.getStepZ() * k; byte o = t.in(x, z) ? l.at(x, z) : Layout.PLOT; room &= o != Layout.PLOT && o != Layout.THING; }
            if (!room && far >= 6) {
                int x = d[0] + 2 * f.getStepX(), z = d[1] + 2 * f.getStepZ();
                if (l.at(x, z) == Layout.PLOT || l.at(x, z) == Layout.THING) continue;
                Route r = Route.through(t, q, new double[]{d[0] + 0.5, d[1] + 0.5}, new double[]{x + 0.5, z + 0.5});
                r.grade(t, d[2], Double.NaN);
                Paving.way(l, r, style(q.half, main), 0, r.n - 1, Layout.STREET, main ? 0 : 1);
                d[0] = x;
                d[1] = z;
                d[2] = l.y(x, z);
            }
            Route r = far < 6 ? Route.through(t, q, new double[]{d[0] + 0.5, d[1] + 0.5}, new double[]{to[0] + 0.5, to[1] + 0.5})
                    : Route.find(t, q, d[0] + 0.5, d[1] + 0.5, room ? Math.atan2(f.getStepZ(), f.getStepX()) : Double.NaN, to[0] + 0.5, to[1] + 0.5, Double.NaN, (x, z) -> {
                if (!t.in(x, z) || t.wet(x, z)) return Float.POSITIVE_INFINITY;
                byte k = l.at(x, z);
                return k == Layout.PLOT || k == Layout.THING || byEdge(x, z) ? Float.POSITIVE_INFINITY : Layout.walk(k) ? 0f : 0.4f;
            });
            if (r == null) continue;
            r.grade(t, d[2], to[2]);
            Paving.way(l, r, style(q.half, main), 0, r.n - 1, Layout.STREET, main ? 0 : 1);
        }
    }

    /** Beside the edge; its line alone is so thin that a way would step over it. */
    private boolean byEdge(int x, int z) {
        for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) if (t.in(x + a, z + b) && low != null && low[t.i(x + a, z + b)]) return true;
        return false;
    }

    private static Route.Params lane(double half) {
        Route.Params q = new Route.Params();
        q.half = half;
        q.grade = 0.34;
        q.gradeLimit = 1;
        q.offAxis = 0.1;
        q.slopeCost = 2.5;
        q.turnCost = 2;
        q.maxSpan = q.maxGap = 0;
        q.maxWork = 2.5;
        return q;
    }

    /** The nearest paved column that can be reached on foot from a door, and its level. */
    private int[] nearest(int x, int z) {
        if (!t.in(x, z)) return null;
        int[] from = new int[w * h];
        ArrayDeque<Integer> q = new ArrayDeque<>();
        int a = t.i(x, z);
        from[a] = 1;
        q.add(a);
        while (!q.isEmpty()) {
            int i = q.poll();
            if (Layout.walk(l.kind[i])) return new int[]{x0 + i % w, z0 + i / w, l.lv[i] >> 1};
            if (from[i] > 90) return null;
            for (int d = 0; d < 4; d++) {
                int nx = i % w + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = i / w + (d == 2 ? 1 : d == 3 ? -1 : 0), j = nz * w + nx;
                if (nx < 0 || nz < 0 || nx >= w || nz >= h || from[j] != 0 || t.wy[j] != Terrain.DRY || l.kind[j] == Layout.PLOT || l.kind[j] == Layout.THING) continue;
                from[j] = from[i] + 1;
                q.add(j);
            }
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------- yards and gardens

    /** The yard between ranges, which the ranges leave to the plan: lawn with paved ways, a well or a tree. */
    private void yard(Piece p) {
        int v = p.variant;
        if (v < 2 || v == 6 || v > 7) return;
        BuildingSite b = null;
        for (BuildingSite q : sites) if (q.type() == p.type && q.variant() == v && q.minX() == Math.min(wx(p.u, p.v), wx(p.u + p.a() - 1, p.v + p.b() - 1)) && q.minZ() == Math.min(wz(p.u, p.v), wz(p.u + p.a() - 1, p.v + p.b() - 1))) b = q;
        if (b == null) return;
        int bw = b.width(), bd = b.depth(), ux0 = 11, ux1 = v < 4 ? bw - 1 : bw - 12, vz0 = v == 7 ? 11 : 0, vz1 = bd - 12, cx = (ux0 + ux1) / 2, cz = (vz0 + vz1) / 2;
        Paving.Stones st = Paving.Stones.of(Things.works(pal));
        BlockState grass = dry ? st.other() : Things.s(Blocks.GRASS_BLOCK);
        for (int z = vz0; z <= vz1; z++) for (int x = ux0; x <= ux1; x++) {
            int X = b.worldX(x, z), Z = b.worldZ(x, z);
            boolean built = false;
            for (BuildingSite q : sites) built |= q != b && X >= q.minX() && Z >= q.minZ() && X < q.minX() + q.sizeX() && Z < q.minZ() + q.sizeZ();
            if (built) continue;
            boolean path = x == ux0 || z == vz1 || v > 3 && x == ux1 || Math.abs(x - cx) < 2 || z == cz || v == 7 && z == vz0;
            double n = noise(X, Z, 3);
            l.o.set(X, b.groundY() - 1, Z, path ? n < 0.12 && pal.wet() > 0.4 ? st.mossy() : n < 0.4 ? st.other() : st.sett() : grass);
            if (!path && !dry && n < 0.3) l.o.soft(X, b.groundY(), Z, Things.s(n < 0.05 ? Blocks.OXEYE_DAISY : n < 0.08 ? Blocks.AZURE_BLUET : Blocks.SHORT_GRASS));
        }
        if (v == 7) return;
        // the well where the ways cross, a tree in the shade of which one sits
        int X = b.worldX(cx, cz), Z = b.worldZ(cx, cz);
        Plot q = Plot.of(BuildingType.WELL, 1, b.facing(), b.groundY());
        q.minX = X - 2;
        q.minZ = Z - 2;
        q.seed = SettlementIndex.mix(seed, X, Z);
        q.wealth = wealth;
        q.repair = ruin ? 0 : 2;
        sites.add(q.site(t, pal, 20));
        int tx = b.worldX(ux1 - 2, Math.max(vz0 + 2, cz - 5)), tz = b.worldZ(ux1 - 2, Math.max(vz0 + 2, cz - 5));
        Things.tree(l, tx, tz, b.groundY(), Things.treeOf(pal, true, roll(30)), Things.Age.GROWN, Things.Use.YARD, SettlementIndex.mix(seed, tx, tz));
    }

    /** A level piece of free ground inside the wall, a by b, nearest to (x, z); null when there is none. */
    private int[] room(boolean[] in, int a, int b, int x, int z, int rise) {
        int[] best = null;
        double least = 1e9;
        for (int j = 6; j < h - b - 6; j += 2) for (int i = 6; i < w - a - 6; i += 2) {
            double c = Math.hypot(x0 + i + a / 2.0 - x, z0 + j + b / 2.0 - z);
            if (c >= least || !in[j * w + i] || !in[(j + b) * w + i + a]) continue;
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            boolean ok = true;
            for (int q = j - 1; q <= j + b && ok; q++) for (int p = i - 1; p <= i + a && ok; p++) {
                int k = q * w + p;
                ok = in[k] && !l.taken[k] && (l.kind[k] == Layout.NONE || l.kind[k] == Layout.BANK) && use[k] == 0;
                lo = Math.min(lo, t.g[k]);
                hi = Math.max(hi, t.g[k]);
                ok &= hi - lo <= rise;
            }
            if (!ok) continue;
            least = c;
            best = new int[]{x0 + i, z0 + j};
        }
        return best;
    }

    private void gardens(boolean[] in) {
        for (Garden g : gardens) {
            if (g.of == Bed.FORECOURT) continue;
            int ax = wx(g.u, g.v), az = wz(g.u, g.v), bx = wx(g.u + g.a - 1, g.v + g.b - 1), bz = wz(g.u + g.a - 1, g.v + g.b - 1), x = Math.min(ax, bx), z = Math.min(az, bz), a = Math.abs(bx - ax) + 1, b = Math.abs(bz - az) + 1;
            switch (g.of) {
                case BURIAL -> burial(x, z, a, b);
                case POND -> pond(x, z, a, b);
                default -> beds(x, z, a, b, g.of == Bed.HERBS);
            }
        }
        if (size > 2 && wealth > 0) {
            int[] at = room(in, 5, 5, s.x(), s.z(), 0);
            if (at != null) { Decor.pavilion(l, at[0] + 2, at[1] + 2, t.ground(at[0] + 2, at[1] + 2), front, pal); mark(at[0], at[1], 5, 5); }
        }
    }

    /** Whether nothing stands or leads over a column yet. */
    private boolean open(int x, int z) { return t.in(x, z) && !l.taken(x, z) && (l.at(x, z) == Layout.NONE || l.at(x, z) == Layout.BANK) && !t.wet(x, z); }

    private void mark(int x, int z, int a, int b) { for (int j = z; j < z + b; j++) for (int i = x; i < x + a; i++) if (t.in(i, j)) { use[t.i(i, j)] = 2; l.take(i, j); } }

    /** Beds in rows with trodden ways between them, edged with low hedges where they hold herbs. */
    private void beds(int x, int z, int a, int b, boolean herbs) {
        boolean alongX = a >= b;
        Block[] leaf = {Blocks.FERN, Blocks.ALLIUM, Blocks.CORNFLOWER, Blocks.AZURE_BLUET, Blocks.OXEYE_DAISY, Blocks.LILY_OF_THE_VALLEY};
        String[] crops = {"carrots", "potatoes", "beetroots", "wheat"};
        for (int j = 0; j < b; j++) for (int i = 0; i < a; i++) {
            int X = x + i, Z = z + j, y = t.ground(X, Z), row = alongX ? j : i, at = alongX ? i : j;
            if (!open(X, Z)) continue;
            boolean rim = i == 0 || j == 0 || i == a - 1 || j == b - 1, path = row % 3 == 1 || at == (alongX ? a : b) / 2;
            double n = noise(X, Z, 5);
            if (rim) {
                boolean gap = at == (alongX ? a : b) / 2;
                l.o.set(X, y - 1, Z, Things.s(gap ? Blocks.DIRT_PATH : dry ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK));
                if (!gap) l.o.set(X, y, Z, herbs ? dry ? Things.wall(pal, seed, X, Z) : Things.s(Blocks.AZALEA) : (i + j) % 2 == 0 || (i == 0 || i == a - 1) && (j == 0 || j == b - 1) ? pal.fence() : pal.fence());
                continue;
            }
            if (path) { l.o.set(X, y - 1, Z, Things.s(n < 0.3 ? Blocks.GRAVEL : Blocks.DIRT_PATH)); continue; }
            int kind = (int) (SettlementIndex.unit(SettlementIndex.mix(seed, row / 3 + 5, at < (alongX ? a : b) / 2 ? 1 : 2)) * 97);
            if (herbs) {
                l.o.set(X, y - 1, Z, Things.s(Blocks.GRASS_BLOCK));
                if (n < 0.85) l.o.set(X, y, Z, Things.s(leaf[kind % leaf.length]));
            } else {
                l.o.set(X, y - 1, Z, Things.s(Blocks.FARMLAND).setValue(BlockStateProperties.MOISTURE, 7));
                l.o.set(X, y, Z, Things.b(crops[kind % crops.length]).trySetValue(BlockStateProperties.AGE_7, 4 + (int) (4 * n)).trySetValue(BlockStateProperties.AGE_3, 1 + (int) (3 * n)));
            }
        }
        mark(x, z, a, b);
    }

    /** Fruit trees in rows over the graves of the monks: low stones without a word on them, grass and flowers. */
    private void burial(int x, int z, int a, int b) {
        for (int j = 0; j < b; j++) for (int i = 0; i < a; i++) {
            int X = x + i, Z = z + j, y = t.ground(X, Z);
            double n = noise(X, Z, 6);
            if (!open(X, Z)) continue;
            if (i % 6 == 3 && j % 5 == 2) {
                Things.tree(l, X, Z, y, Things.fruit(pal.tradition(), s.meanTemp(), roll(50 + i)), Things.ageOf(0.2, SettlementIndex.mix(seed, X, Z)), Things.Use.ORCHARD, SettlementIndex.mix(seed, X, Z));
                continue;
            }
            if (i % 6 == 0 && j % 3 == 1 && n < 0.75) {
                l.o.set(X, y, Z, n < 0.25 ? pal.dressedWall() : n < 0.5 ? pal.rubbleWall() : pal.dressedSlab());
                l.take(X, Z);
            } else if (n < 0.35) herb(X, y, Z, n < 0.05 ? Blocks.OXEYE_DAISY : n < 0.1 ? Blocks.POPPY : Blocks.SHORT_GRASS);
        }
        mark(x, z, a, b);
    }

    /** A pond for fish with a stone rim, two deep. */
    private void pond(int x, int z, int a, int b) {
        int y = t.ground(x + a / 2, z + b / 2);
        for (int j = 0; j < b; j++) for (int i = 0; i < a; i++) {
            boolean corner = (i == 0 || i == a - 1) && (j == 0 || j == b - 1), rim = i == 0 || j == 0 || i == a - 1 || j == b - 1;
            if (corner) continue;
            for (int k = y - 4; k < y; k++) l.o.set(x + i, k, z + j, rim || k == y - 4 ? Things.rubble(pal, seed, x + i, k, z + j) : Things.s(Blocks.WATER));
            if (rim) l.o.set(x + i, y - 1, z + j, pal.dressed());
            else if (noise(x + i, z + j, 7) < 0.14) l.o.set(x + i, y, z + j, Things.s(Blocks.LILY_PAD));
            for (int k = y; k < y + 2; k++) if (rim) l.o.set(x + i, k, z + j, Overlay.AIR);
        }
        mark(x, z, a, b);
    }

    /** Trees and bushes on what is left inside the wall. */
    private void planted(boolean[] in) {
        List<int[]> at = new ArrayList<>();
        int gap = ruin ? 5 : 8;
        for (int j = 6; j < h - 6; j++) for (int i = 6; i < w - 6; i++) {
            int k = j * w + i, X = x0 + i, Z = z0 + j;
            if (!in[k] || l.taken[k] || use[k] != 0 || l.kind[k] != Layout.NONE && l.kind[k] != Layout.BANK) continue;
            double n = noise(X, Z, 8);
            int plot = 9;
            for (int b = -3; b <= 3; b++) for (int a = -3; a <= 3; a++) { byte q = l.kind[k + b * w + a]; if (q == Layout.PLOT || q == Layout.THING || Layout.walk(q)) plot = Math.min(plot, Math.max(Math.abs(a), Math.abs(b))); }
            if (plot > 2 && n < (ruin ? 0.05 : 0.03)) {
                boolean free = true;
                for (int[] o : at) free &= Math.hypot(o[0] - X, o[1] - Z) >= gap;
                if (free) {
                    at.add(new int[]{X, Z});
                    double v = noise(X, Z, 9);
                    Things.Tree kind = size > 0 && v < 0.45 ? Things.fruit(pal.tradition(), s.meanTemp(), noise(X, Z, 11)) : Things.treeOf(pal, false, noise(X, Z, 12));
                    Things.tree(l, X, Z, t.g[k], kind, ruin ? Things.Age.YOUNG : Things.ageOf(0.3, SettlementIndex.mix(seed, X, Z)), ruin ? Things.Use.WOOD : Things.Use.YARD, SettlementIndex.mix(seed, X, Z));
                    continue;
                }
            }
            if (plot == 2 && n < 0.09 && !dry) l.o.soft(X, t.g[k], Z, n < 0.05 ? Things.s(Blocks.AZALEA) : Things.leaves("oak_leaves"));
            else if (n < (ruin ? 0.55 : 0.25)) herb(X, t.g[k], Z, n < 0.02 ? Blocks.OXEYE_DAISY : n < 0.04 ? Blocks.DANDELION : n < 0.08 ? Blocks.FERN : Blocks.SHORT_GRASS);
        }
    }

    /** Something green on earth that carries it; next to nothing grows by itself in dry land. */
    private void herb(int x, int y, int z, Block of) {
        if (dry && noise(x, z, 14) < 0.8) return;
        l.o.soft(x, y - 1, z, Things.s(dry ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK));
        l.o.soft(x, y, z, Things.s(dry ? Blocks.DEAD_BUSH : of));
    }

    // ------------------------------------------------------------------------------------------------- what it lives from

    /** One of the grounds outside: four crooked sides, one to four plots in it with lanes between, a hedge, wall or fence round it. */
    private final class Field {
        final Patch of;
        final int r, no;
        final double[] in = new double[8];
        /** Whether a lane runs along z (u = 0) and along x (v = 0). */
        final boolean alongZ, alongX;
        /** Rows run along x. */
        boolean rows;

        Field(Patch of, int no) {
            this.of = of;
            this.no = no;
            this.r = Math.min(of.radius(), 30);
            for (int i = 0; i < 8; i++) in[i] = SettlementIndex.unit(SettlementIndex.mix(seed, 80 + no, i));
            boolean beasts = of.living() == Living.PASTURE || of.living() == Living.BEES;
            boolean one = SettlementIndex.unit(SettlementIndex.mix(seed, 90 + no, 0)) < 0.5;
            alongZ = r > 15 && !beasts || r > 9 && one;
            alongX = r > 15 && !beasts || r > 9 && !one || r <= 9;
        }

        /** Within its four sides, and not where the way comes up to the gate. */
        boolean has(int x, int z) {
            int out = (x - gate.x) * gate.out.getStepX() + (z - gate.z) * gate.out.getStepZ(), off = Math.abs((x - gate.x) * gate.out.getStepZ()) + Math.abs((z - gate.z) * gate.out.getStepX());
            if (off <= 2 && out >= 0 && out <= (s.road().reached() ? MonasteryRoads.OUT + 3 : 12)) return false;
            double u = x - of.x(), v = z - of.z(), k = r * 0.24;
            return u >= -r + k * in[0] + k * in[1] * v / r && u <= r - k * in[2] + k * in[3] * v / r && v >= -r + k * in[4] + k * in[5] * u / r && v <= r - k * in[6] + k * in[7] * u / r;
        }

        /** 0 outside, 1 its edge, 2 a lane, from 3 on the plots. */
        int part(int x, int z) {
            if (!has(x, z)) return 0;
            int u = x - of.x(), v = z - of.z(), wide = r > 15 ? 1 : 0;
            if (alongZ && u >= 0 && u <= wide || alongX && v >= 0 && v <= wide) return 2;
            if (!has(x - 1, z) || !has(x + 1, z) || !has(x, z - 1) || !has(x, z + 1)) return 1;
            return 3 + (alongZ && u > 0 ? 1 : 0) + (alongX && v > 0 ? 2 : 0);
        }

        /** The mouth of a lane that lies nearest to a point, just outside: {x, z}. */
        int[] mouth(int x, int z) {
            int[] best = null;
            double least = 1e9;
            for (int side = 0; side < 4; side++) {
                if (side < 2 ? !alongX : !alongZ) continue;
                int dx = side == 0 ? 1 : side == 1 ? -1 : 0, dz = side == 2 ? 1 : side == 3 ? -1 : 0, a = of.x(), b = of.z();
                while (has(a + dx, b + dz)) { a += dx; b += dz; }
                a += 2 * dx;
                b += 2 * dz;
                double c = Math.hypot(a - x, b - z);
                if (c < least && t.in(a, b) && !t.wet(a, b) && l.at(a, b) == Layout.NONE) { least = c; best = new int[]{a, b}; }
            }
            return best;
        }
    }

    private final List<Field> outside = new ArrayList<>();
    /** Which field a column belongs to, plus one; 0 none. */
    private byte[] field;

    /** Marks out the fields, and treads a path to each. */
    private void layFields(boolean[] in) {
        field = new byte[w * h];
        boolean[] near = grown(in, 4, false);
        for (Patch p : s.living()) {
            if (p.living() == Living.WOOD || p.living() == Living.FISH) continue;
            Field f = new Field(p, outside.size());
            outside.add(f);
            for (int z = p.z() - f.r; z <= p.z() + f.r; z++) for (int x = p.x() - f.r; x <= p.x() + f.r; x++) {
                if (!t.in(x - 2, z - 2) || !t.in(x + 2, z + 2) || !f.has(x, z)) continue;
                int i = t.i(x, z);
                if (near[i] || t.wy[i] != Terrain.DRY || l.kind[i] != Layout.NONE || steep(i)) continue;
                field[i] = (byte) outside.size();
            }
        }
        if (ruin) return;
        for (Field f : outside) {   // from the nearest way, through a gap in the edge; a hermit goes out by his gate
            int[] to = f.mouth(gate.x, gate.z);
            if (to == null) continue;
            boolean round = size < 2 && !rim.isEmpty();
            int x = gate.x, z = gate.z;
            double far = Math.hypot(to[0] - x, to[1] - z);
            for (int i = 0; i < w * h && !round; i++) if (l.kind[i] == Layout.STREET && Math.hypot(x0 + i % w - to[0], z0 + i / w - to[1]) < far) { far = Math.hypot(x0 + i % w - to[0], z0 + i / w - to[1]); x = x0 + i % w; z = z0 + i / w; }
            if (far < 3) continue;
            Route.Params q = lane(0.7);
            q.most = 6 * far + 200;
            Route r = Route.find(t, q, to[0] + 0.5, to[1] + 0.5, Double.NaN, x + 0.5, z + 0.5, Double.NaN, (a, b) -> {
                if (!t.in(a, b) || t.wet(a, b)) return Float.POSITIVE_INFINITY;
                int i = t.i(a, b);
                byte k = l.kind[i];
                return low[i] ? round ? Float.POSITIVE_INFINITY : 2f : k == Layout.PLOT || k == Layout.THING || l.taken[i] || field[i] != 0 || reserved(a, b) ? Float.POSITIVE_INFINITY : k == Layout.STREET ? 0f : 0.2f;
            });
            if (r == null) continue;
            for (int i : rim) if (low[i]) for (int k = 0; k < r.n; k++) if (Math.hypot(r.x[k] - x0 - i % w - 0.5, r.z[k] - z0 - i / w - 0.5) < 1.6) { low[i] = false; l.kind[i] = Layout.NONE; break; }
            r.grade(t, Double.NaN, Double.NaN);
            Paving.way(l, r, new Paving.Style(Paving.Kind.TRAIL, 0.7, false, false, 0.5, Math.max(0, Math.min(1, pal.wet())), Paving.Stones.of(Things.works(pal)), Things.works(pal), seed), 0, r.n - 1, Layout.STREET, 2);
            for (int i = 0; i < w * h; i++) if (l.owner[i] == 2 && l.kind[i] == Layout.STREET && !in[i]) use[i] = LANE;
        }
    }

    private boolean reserved(int x, int z) {
        for (Garden g : gardens) {
            int ax = wx(g.u, g.v), az = wz(g.u, g.v), bx = wx(g.u + g.a - 1, g.v + g.b - 1), bz = wz(g.u + g.a - 1, g.v + g.b - 1);
            if (x >= Math.min(ax, bx) && x <= Math.max(ax, bx) && z >= Math.min(az, bz) && z <= Math.max(az, bz)) return true;
        }
        return false;
    }

    private boolean steep(int i) { return Math.abs(t.g[i + 1] - t.g[i - 1]) > 2 || Math.abs(t.g[i + w] - t.g[i - w]) > 2; }

    /** What grows outside: vines and trees in rows along the slope, corn in strips, a walled pasture, a meadow for the bees. */
    private void fields() {
        for (Field f : outside) {
            Patch p = f.of;
            int r = f.r;
            double gx = t.mean(p.x() + r / 2.0, p.z(), 2) - t.mean(p.x() - r / 2.0, p.z(), 2), gz = t.mean(p.x(), p.z() + r / 2.0, 2) - t.mean(p.x(), p.z() - r / 2.0, 2);
            f.rows = Math.hypot(gx, gz) < 1.5 ? roll(60 + f.no) < 0.5 : Math.abs(gz) > Math.abs(gx);   // across the slope
            Tradition tr = pal.tradition();
            boolean stones = p.living() == Living.PASTURE && tr != Tradition.BOREAL || tr == Tradition.HIGHLAND || tr == Tradition.NORTH_COAST || dry, fence = tr == Tradition.BOREAL || tr == Tradition.STEPPE && p.living() == Living.PASTURE;
            for (int z = p.z() - r; z <= p.z() + r; z++) for (int x = p.x() - r; x <= p.x() + r; x++) {
                int i = t.in(x, z) ? t.i(x, z) : -1;
                if (i < 0 || field[i] != f.no + 1 || use[i] == 2 || l.kind[i] != Layout.NONE || l.taken[i]) continue;
                use[i] = 1;
                int y = t.g[i], part = f.part(x, z);
                double q = noise(x, z, 13);
                if (ruin) {   // grown over; the walls still show
                    if (part == 1 && stones && Layout.noise(x, z, 6, seed + 9) > 0.5) l.o.set(x, y, z, Things.wall(pal, seed, x, z));
                    else if (q < 0.4) herb(x, y, z, q < 0.1 ? Blocks.FERN : Blocks.SHORT_GRASS);
                    continue;
                }
                if (part == 2) l.o.set(x, y - 1, z, Things.s(q < 0.12 ? Blocks.COARSE_DIRT : q < 0.3 && !dry ? Blocks.GRASS_BLOCK : Blocks.DIRT_PATH));
                else if (part == 1) {
                    if (stones) { l.o.set(x, y - 1, z, Things.rubble(pal, seed, x, y - 1, z)); l.o.set(x, y, z, Things.wall(pal, seed, x, z)); }
                    else if (fence) l.o.set(x, y, z, pal.fence());
                    else if (q < 0.93) l.o.set(x, y, z, Things.leaves(q < 0.12 ? "azalea_leaves" : tr == Tradition.TROPICS ? "jungle_leaves" : "oak_leaves"));
                    l.take(x, z);
                } else grow(f, p.living(), part - 3, x, y, z, i, q);
            }
            if (ruin) continue;
            if (p.living() == Living.BEES) thing(p.x() + 2, p.z() + 2, (x, y, z) -> Decor.hives(l, x, z, y, front, size < 2 ? 3 : 5, pal), size < 2 ? 3 : 5, along);
            else if (p.living() == Living.PASTURE) thing(p.x() + 3, p.z() + 3, (x, y, z) -> Things.trough(l, x, z, y, along, 2, pal), 2, along);
        }
    }

    private interface Put { void at(int x, int y, int z); }

    /** Puts a thing of some length on level ground of a field. */
    private void thing(int x, int z, Put put, int len, Direction to) {
        for (int k = 0; k < len; k++) {
            int a = x + to.getStepX() * k, b = z + to.getStepZ() * k;
            if (!t.in(a, b) || field[t.i(a, b)] == 0 || l.taken(a, b) || t.ground(a, b) != t.ground(x, z)) return;
        }
        for (int k = 0; k < len; k++) l.o.remove(x + to.getStepX() * k, t.ground(x, z), z + to.getStepZ() * k);
        put.at(x, t.ground(x, z), z);
    }

    private static final String[] CROPS = {"wheat", "beetroots", "wheat", "potatoes", "wheat", "carrots"};

    private void grow(Field f, Living of, int plot, int x, int y, int z, int i, double q) {
        int row = f.rows ? z - f.of.z() : x - f.of.x(), at = f.rows ? x - f.of.x() : z - f.of.z();
        int turn = (int) (6 * SettlementIndex.unit(SettlementIndex.mix(seed, 100 + f.no, plot)));
        switch (of) {
            case VINES -> {
                boolean vine = Math.floorMod(row, 3) == 1, post = Math.floorMod(at, 4) == 0;
                l.o.set(x, y - 1, z, Things.s(vine ? Blocks.COARSE_DIRT : q < 0.25 ? Blocks.DIRT_PATH : dry ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK));
                if (!vine) return;
                l.o.set(x, y, z, post ? pal.fence() : Things.leaves(q < 0.2 ? "azalea_leaves" : "oak_leaves"));
                if (post) l.o.set(x, y + 1, z, pal.fence());
                else if (q < 0.45) l.o.set(x, y + 1, z, Things.leaves("oak_leaves"));
            }
            case GRAIN -> {
                if (plot > 0 && turn == 5) {   // this year it rests
                    if (q < 0.45) herb(x, y, z, q < 0.04 ? Blocks.POPPY : q < 0.08 ? Blocks.CORNFLOWER : Blocks.SHORT_GRASS);
                    return;
                }
                boolean strip = Math.floorMod(row, 9) == 4, holds = strip;
                for (int b = -1; b <= 1 && holds; b++) for (int a = -1; a <= 1; a++) holds &= t.g[i + b * w + a] >= y && t.wy[i + b * w + a] == Terrain.DRY && l.kind[i + b * w + a] == Layout.NONE;
                if (strip) { l.o.set(x, y - 1, z, holds ? Things.s(Blocks.WATER) : Things.s(dry ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK)); return; }
                l.o.set(x, y - 1, z, Things.s(Blocks.FARMLAND).setValue(BlockStateProperties.MOISTURE, 7));
                l.o.set(x, y, z, Things.b(CROPS[turn]).trySetValue(BlockStateProperties.AGE_7, 5 + (int) (3 * q)).trySetValue(BlockStateProperties.AGE_3, 2 + (int) (2 * q)));
            }
            case OLIVES, ORCHARD, DATES -> {
                if (Math.floorMod(row, 6) == 3 && Math.floorMod(at + (Math.floorMod(row, 12) == 3 ? 3 : 0), 6) == 0)
                    Things.tree(l, x, z, y, of == Living.OLIVES ? Things.Tree.OLIVE : of == Living.DATES ? Things.Tree.PALM : Things.fruit(pal.tradition(), s.meanTemp(), SettlementIndex.unit(SettlementIndex.mix(seed, 110 + f.no, plot))), Things.ageOf(0.25, SettlementIndex.mix(seed, x, z)), Things.Use.ORCHARD, SettlementIndex.mix(seed, x, z));
                else if (q < 0.2) herb(x, y, z, Blocks.SHORT_GRASS);
            }
            case BEES -> { if (q < 0.45) herb(x, y, z, q < 0.1 ? Blocks.CORNFLOWER : q < 0.18 ? Blocks.ALLIUM : q < 0.25 ? Blocks.POPPY : q < 0.3 ? Blocks.OXEYE_DAISY : Blocks.SHORT_GRASS); }
            default -> { if (q < 0.3) herb(x, y, z, Blocks.SHORT_GRASS); }
        }
    }

    /** Its map ({@link TownMap}). The edge is a line one column wide, and only where it has one that can be seen. {@code built}: what stands there, its landing too. */
    TownMap map(List<BuildingSite> built) {
        byte[] g = new byte[w * h];
        for (int i = 0; i < g.length; i++) {
            byte k = l.kind[i];
            boolean bed = !ruin && use[i] == 2 && (k == Layout.NONE || k == Layout.BANK) && reserved(x0 + i % w, z0 + i / w);
            g[i] = low != null && low[i] && k != Layout.NONE ? (byte) TownMap.Ground.WALL.ordinal() : bed ? (byte) TownMap.Ground.GARDEN.ordinal() : TownMap.ground(k);
        }
        int c = TownMap.CELL, a0 = Math.floorDiv(x0, c) + 1, b0 = Math.floorDiv(z0, c) + 1, n = w / c - 2, m = h / c - 2;   // (cells wholly inside)
        byte[] u = new byte[n * m];
        for (int i = 0; i < u.length && !ruin; i++) {
            int k = t.i((a0 + i % n) * c + c / 2, (b0 + i / n) * c + c / 2);
            if (field[k] != 0 && use[k] == 1) u[i] = (byte) (1 + (switch (outside.get(field[k] - 1).of.living()) {
                case GRAIN -> Land.Use.ARABLE;
                case PASTURE -> Land.Use.PASTURE;
                case BEES -> Land.Use.MEADOW;
                default -> Land.Use.ORCHARD;
            }).ordinal());
        }
        return new TownMap(Sights.id(s.of()), 1, s.x(), s.z(), TownMap.cut(x0, z0, w, g, 1), TownMap.cut(a0 * c, b0 * c, n, u, c), TownMap.buildings(built));
    }
}
