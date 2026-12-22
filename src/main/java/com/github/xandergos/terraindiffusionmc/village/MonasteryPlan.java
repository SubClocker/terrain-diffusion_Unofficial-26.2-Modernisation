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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * The plan of one monastery on its ground: church and ranges first, in one of several forms that suit the place, then what its
 * monks live from round them, a wall about all with a gate towards the road, paths, gardens, and the fields outside.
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
    /** Outbuildings by size, and rows of the wall. */
    private static final int[] OUTS = {0, 1, 4, 6, 10, 16}, HIGH = {1, 1, 3, 4, 4, 5};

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
    private final boolean ruin, dry, fort;
    private final List<Piece> pieces = new ArrayList<>();
    private Layout l;

    private MonasteryPlan(Site s, Palette pal, Terrain t) {
        this.s = s;
        this.pal = pal;
        this.t = t;
        this.seed = s.of().seed();
        this.front = Things.dir(s.facing());
        this.along = front.getClockWise();
        this.wealth = s.of().wealth() < 0.3 ? 0 : s.of().wealth() < 0.7 ? 1 : 2;
        this.ruin = s.of().ruin();
        this.dry = pal.arid();
        this.fort = pal.tradition() == Tradition.STEPPE || pal.tradition() == Tradition.HIGHLAND || pal.tradition() == Tradition.COAST && s.place() != Place.CLEARING;
    }

    /** The monastery of a site; of a smaller size where the ground does not carry what it wants; null where nothing fits. */
    static MonasteryPlan of(Site s, Palette pal, Terrain t) {
        for (int size = s.size(); size >= 0; size--) {
            for (Form f : forms(s, pal, size)) {
                MonasteryPlan p = new MonasteryPlan(s, pal, t);
                p.size = size;
                p.form = f;
                if (p.core() && p.finish()) return p;
            }
        }
        return null;
    }

    /** Whether it has built on, paved or planted the column: walls, buildings, yards, paths, beds. */
    boolean takes(int x, int z) { return at(x, z) == 2; }

    /** Whether it is one of its fields, orchards or vineyards outside. */
    boolean fields(int x, int z) { return at(x, z) == 1; }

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
                    else add(c.type, c.variant, flip ? -cw - 1 : q.a() + 1, 2, 0, 1);
                    if (size == 5) { add(BuildingType.CLOISTER, 3, q.a() + 4, 3, 0, 2); add(BuildingType.CHURCH, 2, -19, 6, 0, 3); }
                }
                case OPEN -> {
                    int v = size < 4 ? 4 : 5;
                    Piece q = add(BuildingType.CLOISTER, v, 0, 0, 0, 0);
                    add(c.type, c.variant, flip ? -cw - 1 : q.a() + 1, Math.max(0, q.b() - cd), 0, 1);
                    if (size == 5) add(BuildingType.CLOISTER, 3, flip ? q.a() + 3 : -36, 2, 0, 2);
                }
                case ANGLE -> {
                    int v = size < 3 || size == 3 && roll(5) < 0.4 ? 2 : 3;
                    Piece q = add(BuildingType.CLOISTER, v, 0, 0, 0, 0);
                    add(c.type, c.variant, q.a() + 1, -Math.min(6, cd / 4), 0, 1);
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
        return settle();
    }

    /** One, two or three who live by themselves. */
    private void hermits() {
        boolean bare = pal.tradition() == Tradition.NORTH_COAST || s.place() == Place.ISLAND && pal.tradition() != Tradition.BOREAL, flip = roll(4) < 0.5;
        int kind = Math.floorMod(s.of().shape(), 3);
        if (size == 0) {
            if (bare && kind != 0) { add(BuildingType.HERMITAGE, 1, 0, 0, 0, 0); add(BuildingType.CHAPEL, 1, flip ? 10 : -10, 1, 0, 1); }
            else if (kind == 1) { add(BuildingType.HERMITAGE, 2, 0, 0, 0, 0); add(BuildingType.CHAPEL, 1, flip ? 11 : -11, 0, 0, 1); }
            else add(BuildingType.HERMITAGE, 0, 0, 0, 0, 0);
            return;
        }
        Kind c = church();
        add(c.type, c.variant, -c.w() / 2, 9, 0, 0);
        int n = kind == 2 || roll(5) < 0.5 ? 3 : 2;
        add(BuildingType.HERMITAGE, bare ? 1 : kind == 0 ? 3 : 0, -c.w() / 2 - (bare ? 11 : 15), 4, kind == 0 && !bare ? 1 : 0, 1);
        add(BuildingType.HERMITAGE, bare ? 1 : 0, c.w() / 2 + 5, flip ? 5 : 2, 0, 2);
        if (n > 2) add(BuildingType.HERMITAGE, bare ? 1 : 3, flip ? -15 : 4, -8, 2, 3);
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
                c += cost(p, du - mu, dv - mv);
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

    /** Cost of a piece where it would stand; infinite off the ground meant for the walls. */
    private double cost(Piece p, int du, int dv) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE, off = 0, n = 0, a = p.a(), b = p.b();
        for (int v = 0; ; v = Math.min(b - 1, v + 4)) {
            for (int u = 0; ; u = Math.min(a - 1, u + 4)) {
                int x = wx(p.u + du + u, p.v + dv + v), z = wz(p.u + du + u, p.v + dv + v);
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
        outs();
        for (Piece p : pieces) site(p);
        boolean[] in = inside();
        if (!wall(in)) return false;
        forecourt();
        paths();
        l.smooth(24);
        Earthworks.run(l, Things.works(pal), seed, true, true);
        raise(in);
        for (Piece p : pieces) if (p.type == BuildingType.CLOISTER) yard(p);
        if (!ruin) gardens(in);
        planted(in);
        fields(in);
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
            case GRAIN -> { out.add(new Kind(BuildingType.BARN, big ? 0 : 2)); if (size > 2 && r != Tradition.DESERT && r != Tradition.SAVANNA) out.add(new Kind(BuildingType.PRESS_HOUSE, 2)); out.add(new Kind(BuildingType.GRANARY, big ? 1 : 0)); }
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
        if (fort && size > 2) out.add(new Kind(BuildingType.WATCHTOWER, 0));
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

    /** Places them round church and ranges, their fronts to the middle; one that finds no level spot is left out. */
    private void outs() {
        double mu = 0, mv = 0;
        for (Piece p : pieces) {
            mu += (p.u + p.a() / 2.0) / pieces.size();
            mv += (p.v + p.b() / 2.0) / pieces.size();
        }
        double road = Math.atan2(s.road() == null ? front.getStepZ() : s.road().z() - s.z(), s.road() == null ? front.getStepX() : s.road().x() - s.x());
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
                int x = wx((int) cu, (int) cv), z = wz((int) cu, (int) cv);
                double toRoad = Math.cos(Math.atan2(z - s.z(), x - s.x()) - road);
                double c = far * 0.9 + 9 * noise(u, v, 10 + n) - 6 * look + (quiet ? 9 : -9) * toRoad;
                if (c >= least || !clear(p, k.type == BuildingType.BEE_HOUSE ? 2 : 4)) continue;
                double g = cost(p, 0, 0);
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
    private boolean clear(Piece p, int gap) {
        for (Piece q : pieces) {
            int f = q.core ? 7 : 4, u0 = q.u - (q.face == 3 ? f : gap), v0 = q.v - (q.face == 0 ? f : gap), u1 = q.u + q.a() + (q.face == 1 ? f : gap), v1 = q.v + q.b() + (q.face == 2 ? f : gap);
            if (p.u < u1 && p.u + p.a() > u0 && p.v < v1 && p.v + p.b() > v0) return false;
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
            for (BuildingSite b : sites) for (int z = b.minZ() - pad; z < b.minZ() + b.sizeZ() + pad; z++) for (int x = b.minX() - pad; x < b.minX() + b.sizeX() + pad; x++) if (t.in(x, z)) in[t.i(x, z)] = true;
            in = grown(in, 7, false);
            in = grown(in, 7, true);
        }
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (Piece p : pieces) { lo = Math.min(lo, p.gy); hi = Math.max(hi, p.gy); }
        boolean[] bad = new boolean[in.length];
        for (int i = 0; i < in.length; i++) bad[i] = t.wy[i] != Terrain.DRY || t.g[i] < lo - 9 || t.g[i] > hi + 9;
        bad = grown(bad, 1, false);
        for (int i = 0; i < in.length; i++) {
            int x = i % w, z = i / w;
            in[i] &= (!bad[i] || l.kind[i] == Layout.PLOT) && x > 4 && z > 4 && x < w - 5 && z < h - 5;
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

    private final List<Integer> walls = new ArrayList<>();

    /** Claims the line of the wall and opens the gate where the road comes nearest. */
    private boolean wall(boolean[] in) {
        for (int i = 0; i < in.length; i++) if (rim(in, i) && l.kind[i] != Layout.PLOT) walls.add(i);
        double tx = s.road() == null ? s.x() + 60 * front.getStepX() : s.road().x(), tz = s.road() == null ? s.z() + 60 * front.getStepZ() : s.road().z();
        int variant = size < 2 ? -1 : size == 2 ? 0 : size == 3 || wealth == 0 ? roll(7) < 0.5 ? 1 : 0 : wealth == 2 && fort ? 2 : 1;
        for (; ; variant = 0) {
            int gw = variant < 0 ? 5 : BuildingType.ABBEY_GATE.width(variant), gd = variant < 0 ? 1 : BuildingType.ABBEY_GATE.depth(variant), at = -1;
            Direction dir = front;
            double least = 1e9;
            for (int i : walls) for (Direction q : SIDES) {
                int x = x0 + i % w, z = z0 + i / w;
                double c = Math.hypot(x - tx, z - tz) + 0.35 * Math.hypot(x - s.x() - 20 * front.getStepX(), z - s.z() - 20 * front.getStepZ());
                if (c >= least || !opens(in, x, z, q, gw / 2 + 1, gd / 2)) continue;
                least = c;
                at = i;
                dir = q;
            }
            if (at < 0 && variant > 0) continue;
            if (at < 0) return size < 2 && open();   // a hermit needs no gate
            int x = x0 + at % w, z = z0 + at / w, gy = t.g[t.i(x + 2 * dir.getStepX(), z + 2 * dir.getStepZ())], low = t.g[at];
            gy = Math.max(Math.min(gy, low + 1), low - 1);
            if (variant < 0) {
                Direction r = dir.getClockWise();
                List<Integer> gone = new ArrayList<>();
                for (int k = -1; k <= 1; k++) gone.add(t.i(x + r.getStepX() * k, z + r.getStepZ() * k));
                walls.removeAll(gone);
                gate = new Gate(x + dir.getStepX(), z + dir.getStepZ(), gy, dir);
                Things.gateposts(l, x, z, gy, dir.getOpposite(), 1, "", pal);
                inner = new int[]{x - dir.getStepX(), z - dir.getStepZ()};
            } else {
                Plot q = Plot.of(BuildingType.ABBEY_GATE, variant, dir, gy);
                int mid = variant == 2 ? 4 : q.w / 2;
                q.minX = 0;
                q.minZ = 0;
                q.minX = x - q.wx(mid, gd / 2);
                q.minZ = z - q.wz(mid, gd / 2);
                q.seed = SettlementIndex.mix(seed, 991, 3);
                q.wealth = wealth;
                q.repair = ruin ? 0 : 2;
                for (int b = q.minZ; b < q.minZ + q.sizeZ(); b++) for (int a = q.minX; a < q.minX + q.sizeX(); a++) { l.claim(a, b, Layout.PLOT, 2 * gy, 1); walls.remove((Integer) t.i(a, b)); }
                sites.add(q.site(t, pal, 12 + 8 * size));
                gate = new Gate(q.wx(mid, -1), q.wz(mid, -1), gy, dir);
                inner = new int[]{q.wx(mid, gd), q.wz(mid, gd)};
            }
            break;
        }
        for (int i : walls) l.claim(x0 + i % w, z0 + i / w, Layout.THING, 2 * t.g[i], 1);
        return true;
    }

    /** The column inside the gate. */
    private int[] inner;

    private boolean open() {
        walls.clear();
        inner = new int[]{s.x() + 8 * front.getStepX(), s.z() + 8 * front.getStepZ()};
        gate = new Gate(inner[0], inner[1], t.ground(inner[0], inner[1]), front);
        return true;
    }

    /** Whether the wall runs straight for {@code half} cells to both sides, with even open ground before and behind. */
    private boolean opens(boolean[] in, int x, int z, Direction q, int half, int deep) {
        Direction r = q.getClockWise();
        int g = t.ground(x, z);
        for (int a = -half; a <= half; a++) {
            int ax = x + r.getStepX() * a, az = z + r.getStepZ() * a;
            for (int b = -deep - 3; b <= deep + 5; b++) {
                int px = ax + q.getStepX() * b, pz = az + q.getStepZ() * b;
                if (!t.in(px - 1, pz - 1) || !t.in(px + 1, pz + 1)) return false;
                int i = t.i(px, pz);
                if (t.wy[i] != Terrain.DRY || l.kind[i] == Layout.PLOT || in[i] != b <= 0 || Math.abs(t.g[i] - g) > (Math.abs(a) < 2 ? 3 : 5)) return false;
            }
        }
        return true;
    }

    /** Puts up the wall, now that the ground on both sides has its level. */
    private void raise(boolean[] in) {
        int n = walls.size(), high = HIGH[size];
        if (n == 0) return;
        int[] foot = new int[n], top = new int[n];
        boolean[] line = new boolean[w * h];
        int[] tops = new int[w * h];
        for (int k = 0; k < n; k++) {
            int i = walls.get(k), lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            line[i] = true;
            for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) { int y = t.g[i + b * w + a]; lo = Math.min(lo, y); hi = Math.max(hi, y); }
            foot[k] = lo;
            tops[i] = hi + high;
        }
        for (int k = 0; k < n; k++) {   // level stretches with steps between them
            int i = walls.get(k), y = tops[i];
            for (int b = -3; b <= 3; b++) for (int a = -3; a <= 3; a++) if (line[i + b * w + a] && (a == 0 || b == 0)) y = Math.max(y, tops[i + b * w + a]);
            top[k] = high < 2 ? tops[i] : y;
        }
        double damp = Stonework.damp(pal, 1, null, false, 99);
        boolean tiled = high > 2 && !dry && wealth > 0 && pal.tradition() != Tradition.NORTH_COAST, crown = fort && size > 2 || dry && size > 1;
        Stonework.Use of = dry ? Stonework.Use.BRICK : Stonework.Use.RUBBLE;
        for (int k = 0; k < n; k++) {
            int i = walls.get(k), x = x0 + i % w, z = z0 + i / w, y1 = top[k];
            if (ruin) {   // fallen in stretches
                double e = Layout.noise(x, z, 9, seed + 7);
                y1 = foot[k] + (int) Math.round((y1 - foot[k]) * Math.max(0, Math.min(1, 1.7 * e - 0.2)));
            }
            boolean pier = high > 2 && (x + z) % 7 == 0;
            for (int y = foot[k] - 2; y < y1; y++) l.o.set(x, y, z, Stonework.block(pal, of, high < 2 && y == y1 - 1 ? Stonework.Form.WALL : Stonework.Form.FULL, x, y, z, y - foot[k], damp, 0.4));
            if (ruin || high < 2) continue;
            BlockState cope = crown ? (x + z) % 3 == 0 ? null : Stonework.block(pal, of, Stonework.Form.FULL, x, y1, z, 9, damp, 0.4) : tiled ? Things.b(pal.tradition() == Tradition.BOREAL ? "spruce_slab" : pal.tradition() == Tradition.INLAND || pal.tradition() == Tradition.COAST ? "brick_slab" : "cobbled_deepslate_slab") : pal.rubbleSlab();
            if (cope != null) l.o.set(x, y1, z, cope);
            if (pier && !crown) l.o.set(x, y1, z, pal.dressed());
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
    private void forecourt() {
        if (size < 2) return;
        for (Piece p : pieces) {
            if (!sacred(p.type) || !p.core) continue;
            int deep = 4 + size, half = Math.max(3, (p.face & 1) == 0 ? p.a() / 2 : p.b() / 2);
            double cu = p.u + p.a() / 2.0, cv = p.v + p.b() / 2.0;
            Direction f = way(p.face), r = f.getClockWise();
            int mx = wx((int) cu, (int) cv), mz = wz((int) cu, (int) cv), out = ((p.face & 1) == 0 ? p.b() : p.a()) / 2;
            Paving.Style st = style(half, true);
            for (int b = 0; b <= deep + 1; b++) for (int a = -half; a <= half; a++) {
                int x = mx + f.getStepX() * (out + b) + r.getStepX() * a, z = mz + f.getStepZ() * (out + b) + r.getStepZ() * a;
                if (!t.in(x, z) || l.kind[t.i(x, z)] != Layout.NONE || t.wet(x, z) || Math.abs(t.ground(x, z) - p.gy) > 4) continue;
                l.claim(x, z, Layout.SQUARE, 2 * p.gy, 0);
                Paving.lay(l, x, z, st, b, a, 0, 0);
            }
        }
    }

    /** From the gate to the church, and from every door to the nearest way that is there. */
    private void paths() {
        List<int[]> doors = new ArrayList<>();   // x, z, level, facing
        for (BuildingSite b : sites) {
            if (b.type() == BuildingType.ABBEY_GATE) continue;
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
            Route.Params q = new Route.Params();
            q.half = main ? size < 2 ? 0.8 : 1.6 : size < 2 ? 0.6 : 1.1;
            q.grade = 0.34;
            q.gradeLimit = 1;
            q.offAxis = 0.1;
            q.slopeCost = 2.5;
            q.turnCost = 2;
            q.maxSpan = q.maxGap = 0;
            q.maxWork = 2.5;
            double far = Math.hypot(to[0] - d[0], to[1] - d[1]);
            q.most = 14 * far + 200;
            if (far < 1.5) continue;
            Route r = far < 6 ? Route.through(t, q, new double[]{d[0] + 0.5, d[1] + 0.5}, new double[]{to[0] + 0.5, to[1] + 0.5})
                    : Route.find(t, q, d[0] + 0.5, d[1] + 0.5, Math.atan2(f.getStepZ(), f.getStepX()), to[0] + 0.5, to[1] + 0.5, Double.NaN, (x, z) -> {
                if (!t.in(x, z) || t.wet(x, z)) return Float.POSITIVE_INFINITY;
                byte k = l.at(x, z);
                return k == Layout.PLOT || k == Layout.THING ? Float.POSITIVE_INFINITY : Layout.walk(k) ? 0f : 0.4f;
            });
            if (r == null) continue;
            r.grade(t, d[2], to[2]);
            Paving.way(l, r, style(q.half, main), 0, r.n - 1, Layout.STREET, main ? 0 : 1);
        }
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
        BlockState grass = Things.s(Blocks.GRASS_BLOCK);
        for (int z = vz0; z <= vz1; z++) for (int x = ux0; x <= ux1; x++) {
            int X = b.worldX(x, z), Z = b.worldZ(x, z);
            boolean built = false;
            for (BuildingSite q : sites) built |= q != b && X >= q.minX() && Z >= q.minZ() && X < q.minX() + q.sizeX() && Z < q.minZ() + q.sizeZ();
            if (built) continue;
            boolean path = x == ux0 || z == vz1 || v > 3 && x == ux1 || Math.abs(x - cx) < 2 || z == cz || v == 7 && z == vz0;
            double n = noise(X, Z, 3);
            l.o.set(X, b.groundY() - 1, Z, path ? n < 0.12 && pal.wet() > 0.4 ? st.mossy() : n < 0.4 ? st.other() : st.sett() : grass);
            if (!path && n < 0.3) l.o.soft(X, b.groundY(), Z, Things.s(n < 0.05 ? Blocks.OXEYE_DAISY : n < 0.08 ? Blocks.AZURE_BLUET : Blocks.SHORT_GRASS));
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
        int cx = s.x(), cz = s.z(), qx = cx - 12 * front.getStepX(), qz = cz - 12 * front.getStepZ();
        // herbs by the sick, vegetables behind the kitchen, the dead under fruit trees by the church
        for (int n = 0; n < (size < 2 ? 1 : size < 4 ? 2 : 4); n++) {
            boolean turn = roll(40 + n) < 0.5;
            int a = size < 2 ? 7 : 11, b = size < 2 ? 5 : 8;
            if (turn) { int e = a; a = b; b = e; }
            int[] at = room(in, a, b, qx, qz, 2);
            if (at != null) beds(at[0], at[1], a, b, n == 0 && size > 1);
        }
        if (size > 1) {
            int a = size < 4 ? 13 : 19, b = size < 4 ? 11 : 15;
            int[] at = room(in, a, b, cx, cz, 4);
            if (at != null) burial(at[0], at[1], a, b);
        }
        boolean pond = false;
        for (Patch p : s.living()) pond |= p.living() == Living.FISH;
        if (pond && size > 1) {
            int[] at = room(in, 9, 7, gate.x, gate.z, 1);
            if (at != null) pond(at[0], at[1], 9, 7);
        }
        if (size > 2 && wealth > 0) {
            int[] at = room(in, 5, 5, cx, cz, 0);
            if (at != null) { Decor.pavilion(l, at[0] + 2, at[1] + 2, t.ground(at[0] + 2, at[1] + 2), front, pal); mark(at[0], at[1], 5, 5); }
        }
    }

    private void mark(int x, int z, int a, int b) { for (int j = z; j < z + b; j++) for (int i = x; i < x + a; i++) if (t.in(i, j)) { use[t.i(i, j)] = 2; l.take(i, j); } }

    /** Beds in rows with trodden ways between them, edged with low hedges where they hold herbs. */
    private void beds(int x, int z, int a, int b, boolean herbs) {
        boolean alongX = a >= b;
        Block[] leaf = {Blocks.FERN, Blocks.ALLIUM, Blocks.CORNFLOWER, Blocks.AZURE_BLUET, Blocks.OXEYE_DAISY, Blocks.LILY_OF_THE_VALLEY};
        String[] crops = {"carrots", "potatoes", "beetroots", "wheat"};
        for (int j = 0; j < b; j++) for (int i = 0; i < a; i++) {
            int X = x + i, Z = z + j, y = t.ground(X, Z), row = alongX ? j : i, at = alongX ? i : j;
            boolean rim = i == 0 || j == 0 || i == a - 1 || j == b - 1, path = row % 3 == 1 || at == (alongX ? a : b) / 2;
            double n = noise(X, Z, 5);
            if (rim) {
                boolean gap = at == (alongX ? a : b) / 2;
                l.o.set(X, y - 1, Z, Things.s(gap ? Blocks.DIRT_PATH : Blocks.GRASS_BLOCK));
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
            if (i % 6 == 3 && j % 5 == 2) {
                Things.tree(l, X, Z, y, Things.fruit(pal.tradition(), s.meanTemp(), roll(50 + i)), Things.ageOf(0.2, SettlementIndex.mix(seed, X, Z)), Things.Use.ORCHARD, SettlementIndex.mix(seed, X, Z));
                continue;
            }
            if (i % 6 == 0 && j % 3 == 1 && n < 0.75) {
                l.o.set(X, y, Z, n < 0.25 ? pal.dressedWall() : n < 0.5 ? pal.rubbleWall() : pal.dressedSlab());
                l.take(X, Z);
            } else if (n < 0.35) l.o.soft(X, y, Z, Things.s(n < 0.05 ? Blocks.OXEYE_DAISY : n < 0.1 ? Blocks.POPPY : Blocks.SHORT_GRASS));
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
            else if (n < (ruin ? 0.55 : 0.25)) l.o.soft(X, t.g[k], Z, Things.s(n < 0.02 ? Blocks.OXEYE_DAISY : n < 0.04 ? Blocks.DANDELION : n < 0.08 ? Blocks.FERN : Blocks.SHORT_GRASS));
        }
    }

    // ------------------------------------------------------------------------------------------------- what it lives from

    /** The fields outside: rows of vines and trees along the slope, corn, a fold on the pasture. */
    private void fields(boolean[] in) {
        boolean[] near = grown(in, 4, false);
        int n = 0;
        for (Patch p : s.living()) {
            n++;
            if (p.living() == Living.WOOD || p.living() == Living.FISH) continue;
            int r = Math.min(p.radius(), size < 2 ? 9 : 26);
            double gx = t.mean(p.x() + r / 2.0, p.z(), 2) - t.mean(p.x() - r / 2.0, p.z(), 2), gz = t.mean(p.x(), p.z() + r / 2.0, 2) - t.mean(p.x(), p.z() - r / 2.0, 2);
            boolean level = Math.hypot(gx, gz) < 1.5, alongX = level ? roll(60 + n) < 0.5 : Math.abs(gz) > Math.abs(gx);   // rows run across the slope
            for (int z = p.z() - r; z <= p.z() + r; z++) for (int x = p.x() - r; x <= p.x() + r; x++) {
                if (!t.in(x - 2, z - 2) || !t.in(x + 2, z + 2)) continue;
                int i = t.i(x, z), row = alongX ? z : x, at = alongX ? x : z;
                double e = Math.max(Math.abs(x - p.x()), Math.abs(z - p.z())) + 3 * Layout.noise(row, 0, 6, seed + n);
                if (e > r || near[i] || t.wy[i] != Terrain.DRY || l.kind[i] != Layout.NONE || use[i] != 0 || l.taken[i]) continue;
                int y = t.g[i];
                double q = noise(x, z, 13);
                use[i] = 1;
                if (ruin) continue;
                BlockState grass = Things.s(Blocks.GRASS_BLOCK);
                switch (p.living()) {
                    case VINES -> {
                        boolean vine = Math.floorMod(row, 3) == 0;
                        l.o.set(x, y - 1, z, Things.s(vine ? Blocks.COARSE_DIRT : q < 0.25 ? Blocks.DIRT_PATH : Blocks.GRASS_BLOCK));
                        if (!vine || Math.floorMod(at, 17) == 0) continue;
                        boolean post = Math.floorMod(at, 4) == 0;
                        l.o.set(x, y, z, post ? pal.fence() : Things.leaves(q < 0.2 ? "azalea_leaves" : "oak_leaves"));
                        if (!post && q < 0.45) l.o.set(x, y + 1, z, Things.leaves("oak_leaves"));
                        else if (post) l.o.set(x, y + 1, z, pal.fence());
                    }
                    case GRAIN -> {
                        boolean strip = Math.floorMod(row, 11) == 0;
                        l.o.set(x, y - 1, z, strip ? grass : Things.s(Blocks.FARMLAND).setValue(BlockStateProperties.MOISTURE, 7));
                        if (!strip) l.o.set(x, y, z, Things.b("wheat").trySetValue(BlockStateProperties.AGE_7, 5 + (int) (3 * q)));
                    }
                    case OLIVES, ORCHARD, DATES -> {
                        if (Math.floorMod(row, 6) == 0 && Math.floorMod(at + (Math.floorMod(row, 12) == 0 ? 3 : 0), 6) == 0)
                            Things.tree(l, x, z, y, p.living() == Living.OLIVES ? Things.Tree.OLIVE : p.living() == Living.DATES ? Things.Tree.PALM : Things.fruit(pal.tradition(), s.meanTemp(), q), Things.ageOf(0.25, SettlementIndex.mix(seed, x, z)), Things.Use.ORCHARD, SettlementIndex.mix(seed, x, z));
                        else if (q < 0.2) l.o.soft(x, y, z, Things.s(Blocks.SHORT_GRASS));
                    }
                    case BEES -> { if (q < 0.4) l.o.soft(x, y, z, Things.s(q < 0.1 ? Blocks.CORNFLOWER : q < 0.18 ? Blocks.ALLIUM : q < 0.25 ? Blocks.POPPY : Blocks.SHORT_GRASS)); }
                    default -> {   // pasture: a fold of rough stones in its middle
                        int a = Math.abs(x - p.x()), b = Math.abs(z - p.z());
                        if (Math.max(a, b) == 5 && !(x == p.x() + 5 && b < 2)) { l.o.set(x, y - 1, z, Things.rubble(pal, seed, x, y - 1, z)); l.o.set(x, y, z, Things.wall(pal, seed, x, z)); use[i] = 2; l.take(x, z); }
                        else if (q < 0.3) l.o.soft(x, y, z, Things.s(Blocks.SHORT_GRASS));
                    }
                }
            }
        }
    }
}
