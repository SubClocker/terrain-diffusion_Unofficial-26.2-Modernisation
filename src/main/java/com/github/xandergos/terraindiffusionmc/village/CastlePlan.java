package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Castle;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/**
 * A castle on its ground, worked out once and then copied into the world chunk by chunk: the castle itself
 * ({@link Castle}) at one of its stages, and the way from its gate down to the foot of the hill.
 *
 * <p>All stages are laid out together for the largest the site carries, so a castle that grows with its town keeps its walls
 * where they are. {@link #stage} gives the same castle at another size.
 */
final class CastlePlan {
    /** Where the way leaves the castle: before gate and ditch. {@code end}: where it has got to, on the ground. */
    record Gate(int x, int y, int z, Direction out, int[] end) {
    }

    /** Someone who stands there from the beginning. */
    private record Being(double x, double y, double z, String kind, boolean villager) {
    }

    final Castles.Site s;
    final int stage;
    private final Palette pal;
    private final Terrain t;
    private final Castle castle;
    private Overlay.Baked work = Overlay.Baked.NONE, way = Overlay.Baked.NONE;
    private final List<Being> beings = new ArrayList<>();
    /** Barns and stables outside the walls. */
    final List<BuildingSite> sites = new ArrayList<>();
    /** What the castle, its way and its barns take, and of that the way and the barns alone: there the castle leaves nothing lying. */
    private boolean[] mine, trod;
    /** Whether the board with its name stands by the way already. */
    boolean named;
    /** Whether wagons get up, or only people on foot. */
    boolean wagons;
    private Gate gate;
    /** For checks: what has to be reached, how deep the walls stand; the steepest part of the way over 8 blocks. */
    Castle.Report report;
    double steepest;
    /** Length of the way by what the hill asks for: more than 1 where it goes round for another reason, since the gate looks away from the road. */
    double round;
    /** Why nobody would get about in it, though it is drawn; null where all is well. */
    String wrong;
    /** Steepest way for wagons. */
    static final double WAGON = 1 / 6.0;
    /** A place on the way a little before the gate. */
    int[] foot;

    /** The largest stage there is room for, and a way up that fits it. */
    private final int limit;

    private CastlePlan(Castles.Site s, int stage, Palette pal, Terrain t, Castle castle, int limit) {
        this.limit = limit;
        this.s = s;
        this.stage = stage;
        this.pal = pal;
        this.t = t;
        this.castle = castle;
    }

    /** The castle of a site on its finished ground, at the size it has now; null where it finds no room. */
    static CastlePlan of(Castles.Site s, Palette pal, Terrain t) { return of(s, pal, t, null); }

    /** @param caught gets a line for everything that was tried and not taken, because no way leads up or something in it cannot be reached; may be null */
    static CastlePlan of(Castles.Site s, Palette pal, Terrain t, List<String> caught) {
        // the piece of ground the castle may use: it reaches out towards the neck
        int r = 44 + 22 * s.most(), mx = s.x() + (int) Math.round(9 * s.most() * Math.cos(s.neck())), mz = s.z() + (int) Math.round(9 * s.most() * Math.sin(s.neck()));
        int x0 = Math.max(t.x0, mx - r), z0 = Math.max(t.z0, mz - r), w = Math.min(t.x0 + t.w, mx + r) - x0, h = Math.min(t.z0 + t.h, mz + r) - z0;
        if (w < 60 || h < 60) return null;
        short[] g = new short[w * h];
        boolean[] wet = new boolean[w * h];
        for (int z = 0; z < h; z++) for (int x = 0; x < w; x++) {
            int i = t.i(x0 + x, z0 + z);
            g[z * w + x] = t.g[i];
            wet[z * w + x] = t.wy[i] != Terrain.DRY;
        }
        // the same castle with its gate on another side, or with one wide ward: first those that can grow the most on this ground
        List<Castle> all = new ArrayList<>();
        int tried = 0;
        while (tried < Castle.FORMS && (all.isEmpty() || all.get(0).most() < s.most())) {
            Castle c = Castle.of(s, pal, x0, z0, w, h, g, wet, tried++);
            if (c == null) continue;
            int at = all.size();
            while (at > 0 && all.get(at - 1).most() < c.most()) at--;
            all.add(at, c);
        }
        if (all.isEmpty()) return null;
        int most = Math.min(s.size(), all.get(0).most());
        CastlePlan best = null;
        for (int n = most; n >= 0 && best == null; n--) for (int k = 0; k < all.size() || tried < Castle.FORMS; k++) {
            if (k == all.size()) {   // another form after all
                Castle c = Castle.of(s, pal, x0, z0, w, h, g, wet, tried++);
                if (c != null) all.add(c);
                k--;
                continue;
            }
            Castle c = all.get(k);
            if (c.most() < n) continue;
            CastlePlan p = new CastlePlan(s, n, pal, t, c, n == most ? c.most() : n).make(best);
            if (p != null && p.wrong == null) {
                if (p.round <= 1) return p;
                best = p;   // its way goes a long way round: perhaps a gate on another side has a shorter one
                continue;
            }
            if (p != null && best != null && p.round >= best.round) continue;
            // where no way fits its gate, or somebody would stand before a door that leads nowhere: another form, then the next smaller one, at last none
            if (caught != null) caught.add("size " + n + ": " + (p == null ? "no way up" : p.wrong));
        }
        return best;
    }

    /** The largest stage there is room for. */
    int most() { return limit; }

    /** The same castle at another stage of its growth; as it is where no way fits that one. */
    CastlePlan stage(int n) {
        int m = Math.max(0, Math.min(n, most()));
        CastlePlan p = m == stage ? this : new CastlePlan(s, m, pal, t, castle, limit).make(null);
        return p == null || p.wrong != null ? this : p;
    }

    /** What leads up to it. */
    String kind() { return gate.end() == null ? "no way" : wagons ? "wagon road" : "footpath with steps"; }

    /** Whether a column belongs to the castle: walls, yards, ditch, its way. */
    boolean takes(int x, int z) { return t.in(x, z) && mine[t.i(x, z)]; }

    /** Whether a yard runs out into a point between two walls at any size; only in worlds made before that was mended. */
    boolean pointed() { return castle.pointed(); }

    /** Whether a column lies within the walls. */
    boolean walled(int x, int z) { return castle.walled(stage, x, z); }

    /** Whether a block lies within the walls. */
    boolean yard(int x, int z) { return castle.yard(stage, x, z); }

    /** Castles have no fields of their own; those of the town feed them. */
    boolean fields(int x, int z) { return false; }

    Gate gate() { return gate; }

    String about() { return castle.about(stage) + "; " + kind(); }

    void draw(BlockSink sink, int chunkX, int chunkZ) {
        if (work.touches(chunkX, chunkZ)) work.draw(sink, chunkX, chunkZ);
        for (BuildingSite b : sites) if (SettlementPlacer.touches(b, chunkX << 4, chunkZ << 4)) BuildingCatalogue.place(b, new Paving.Mason(new Barns(sink)));
        if (way.touches(chunkX, chunkZ)) way.draw(sink, chunkX, chunkZ);
        for (Being b : beings) {
            if ((int) Math.floor(b.x) >> 4 != chunkX || (int) Math.floor(b.z) >> 4 != chunkZ) continue;
            if (b.villager) sink.spawnVillager(b.x, b.y, b.z, b.kind); else sink.spawnAnimal(b.x, b.y, b.z, b.kind);
        }
    }

    boolean touches(int chunkX, int chunkZ) { return sites.stream().anyMatch(b -> SettlementPlacer.touches(b, chunkX << 4, chunkZ << 4)) || way.touches(chunkX, chunkZ) || work.touches(chunkX, chunkZ); }

    // ================================================================================================= making

    /** @param than another plan; where the way of this one is no better it isn't drawn */
    private CastlePlan make(CastlePlan than) {
        mine = new boolean[t.w * t.h];
        for (int z = 0; z < t.h; z++) for (int x = 0; x < t.w; x++) mine[z * t.w + x] = castle.takes(stage, t.x0 + x, t.z0 + z);
        trod = new boolean[mine.length];
        if (!road()) return null;
        if (than != null && round >= than.round) { wrong = "the way is no shorter"; return this; }
        Overlay o = new Overlay(t);
        report = castle.draw(stage, new Sheet(o));
        work = o.bake();
        if (!report.missed().isEmpty()) wrong = "not reached: " + String.join(", ", report.missed());
        beasts();
        return this;
    }

    /** Null when one gets from the road's end to the gate on the way as it is laid, never up or down more than a block at once; else where one stops. */
    private String walked(Layout l, int ex, int ez, int[] g) {
        int[] q = new int[t.w * t.h];
        boolean[] seen = new boolean[q.length];
        int n = 0, last = -1;
        double near = 1e9;
        for (int z = ez - 1; z <= ez + 1; z++) for (int x = ex - 1; x <= ex + 1; x++) if (t.in(x, z) && Layout.walk(l.kind[t.i(x, z)])) { seen[t.i(x, z)] = true; q[n++] = t.i(x, z); }
        for (int h = 0; h < n; h++) {
            int i = q[h], x = i % t.w, z = i / t.w;
            if (Math.max(Math.abs(t.x0 + x - g[0]), Math.abs(t.z0 + z - g[1])) <= 1 && Math.abs(l.lv[i] - 2 * g[2]) <= 2) return null;
            double c = Math.hypot(t.x0 + x - g[0], t.z0 + z - g[1]);
            if (c < near) { near = c; last = i; }
            for (int d = 0; d < 4; d++) {
                int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = z + (d == 2 ? 1 : d == 3 ? -1 : 0), j = nz * t.w + nx;
                if (nx < 0 || nz < 0 || nx >= t.w || nz >= t.h || seen[j] || !Layout.walk(l.kind[j]) || Math.abs(l.lv[j] - l.lv[i]) > 2) continue;
                seen[j] = true;
                q[n++] = j;
            }
        }
        return last < 0 ? "no way before the gate" : "the way stops at " + (t.x0 + last % t.w - s.x()) + " " + (l.lv[last] / 2.0) + " " + (t.z0 + last / t.w - s.z()) + ", " + Math.round(near) + " blocks before the gate at " + g[2];
    }

    /** Those who live in the barns outside: as many as the number for the size of the castle leaves over ({@link Castle#beings}). */
    private void beasts() {
        int[] left = Castle.beings(s.of().holder(), stage);
        for (Being b : beings) if (b.villager) left[1]--; else if (!b.kind.equals("iron_golem")) left[2]--;
        for (BuildingSite b : sites) BuildingCatalogue.place(b, new Sheet(new Overlay(t)) {
            @Override public void spawnVillager(double x, double y, double z, String profession) { if (left[1]-- > 0) super.spawnVillager(x, y, z, profession); }

            @Override public void spawnAnimal(double x, double y, double z, String type) { if (left[2]-- > 0) super.spawnAnimal(x, y, z, type); }
        });
    }

    /** How a way is tried: half width, grade aimed at and steepest, deepest cut and highest fill, what a steep block costs and what a bend. */
    private record Try(double half, double grade, double limit, double work, double slope, double turn, double most) {
    }

    /**
     * The way from the gate to the road at the foot of the hill, in bends where it is steep, at most 1 in 6, so that wagons get
     * up. To a watch tower, a ruin and what a band holds a stepped path will do. False where there is none.
     */
    private boolean road() {
        int[] g = castle.gate(stage);
        Direction out = Direction.from2DDataValue(g[3]);
        gate = new Gate(g[0], g[2], g[1], out, null);
        Monasteries.Road to = s.road();
        if (to == null || !t.in(to.x(), to.z())) return true;
        Layout l = new Layout(t);
        for (int i = 0; i < mine.length; i++) if (mine[i]) l.claim(t.x0 + i % t.w, t.z0 + i / t.w, Layout.THING, 2 * t.g[i], 1);
        Palette works = Things.works(pal);
        Paving.Stones st = Paving.Stones.of(works);
        int sx = g[0], sz = g[1];
        double far = Math.hypot(to.x() - sx, to.z() - sz);
        if (far < 6) return true;
        boolean[] close = new boolean[mine.length];   // the way keeps its whole width clear of walls and ditch
        for (int z = 2; z < t.h - 2; z++) for (int x = 2; x < t.w - 2; x++) if (mine[z * t.w + x]) for (int b = -2; b <= 2; b++) for (int a = -2; a <= 2; a++) close[(z + b) * t.w + x + a] = true;
        Route r = null;
        double half = stage == 0 ? 1.1 : stage == 1 ? 1.6 : 2;
        List<Try> tries = new ArrayList<>();
        tries.add(new Try(half, 0.13, WAGON, 6, 9, 2, 150 * far + 6000));
        tries.add(new Try(Math.min(half, 1.6), 0.11, WAGON, 9, 14, 1, 400 * far + 15000));   // more bends, more digging
        if (stage == 0 || s.of().holder() != Castles.Holder.TOWN) {
            tries.add(new Try(1.1, 0.25, 0.4, 4, 4, 2, 60 * far + 2000));
            tries.add(new Try(1.1, 0.4, 1, 4, 4, 2, 60 * far + 2000));
        }
        for (Try k : tries) {
            Route.Params q = new Route.Params();
            q.half = k.half;
            q.grade = k.grade;
            q.gradeLimit = k.limit;
            q.slopeCost = k.slope;
            q.turnCost = k.turn;
            q.sideCost = 1;
            q.maxSpan = q.maxGap = 0;
            q.maxWork = k.work;
            q.most = k.most;
            Route c = Route.find(t, q, sx + 0.5, sz + 0.5, Math.atan2(out.getStepZ(), out.getStepX()), to.x() + 0.5, to.z() + 0.5, Double.NaN, (x, z) ->
                    !t.in(x, z) || t.wet(x, z) || mine[t.i(x, z)] && Math.max(Math.abs(x - sx), Math.abs(z - sz)) > 2 || close[t.i(x, z)] && Math.max(Math.abs(x - sx), Math.abs(z - sz)) > 6 ? Float.POSITIVE_INFINITY : 0.2f);
            if (c == null) continue;
            c.grade(t, g[2], Double.NaN);
            double steep = 0, dug = 0;
            for (int i = 0; i < c.n; i++) {
                if (i >= 8) steep = Math.max(steep, Math.abs(c.y[i] - c.y[i - 8]) / Math.max(1, c.s[i] - c.s[i - 8]));
                dug = Math.max(dug, Math.abs(c.y[i] - t.ground((int) Math.floor(c.x[i]), (int) Math.floor(c.z[i]))));
            }
            if (steep > k.limit + 0.015 || dug > k.work + 3) continue;
            half = q.half;
            wagons = k.limit <= WAGON;
            r = c;
            break;
        }
        if (r == null) return false;
        round = r.s[r.n - 1] / (1.3 * Math.max(far, 7.0 * Math.abs(g[2] - to.y())));
        boolean ruin = s.of().holder() == Castles.Holder.NOBODY, good = s.of().holder() == Castles.Holder.TOWN && s.of().wealth() > 0.45 && stage > 0;
        Paving.Style style = new Paving.Style(ruin ? Paving.Kind.TRAIL : good ? Paving.Kind.GRAVEL : Paving.Kind.EARTH, half, false, false, ruin ? 1 : 0.6, Math.max(0, Math.min(1, pal.wet())), st, works, s.of().seed());
        Paving.way(l, r, style, 0, r.n - 1, Layout.STREET, 3);
        if (s.of().holder() == Castles.Holder.TOWN) outside(l, r, style);
        // (past what the walls take, not in the view out of the gate, and not where the way comes to the road)
        if (board() != null && r.n > 14) named = LoneStand.board(l, r, Math.min(8, r.n / 2), r.n - 7, half, board(), pal, null, (x, z) -> mine[t.i(x, z)] || before(x - sx, z - sz, out));
        l.smooth(24);
        Earthworks.run(l, works, s.of().seed(), false, false);
        wrong = walked(l, (int) Math.floor(r.x[r.n - 1]), (int) Math.floor(r.z[r.n - 1]), g);
        int[] level = new int[mine.length];
        for (int i = 0; i < level.length; i++) level[i] = l.kind[i] == Layout.NONE || mine[i] ? t.g[i] : l.lv[i] >> 1;
        for (int i = 0; i < mine.length; i++) {
            if (l.kind[i] == Layout.NONE) continue;
            trod[i] = !mine[i];
            if (mine[i] || l.kind[i] == Layout.PLOT) l.clear(i);
            mine[i] = true;
        }
        faces(l, level, works);
        l.emit();
        way = l.o.bake();
        for (int i = 8; i < r.n; i++) steepest = Math.max(steepest, Math.abs(r.y[i] - r.y[i - 8]) / Math.max(1, r.s[i] - r.s[i - 8]));
        int e = r.n - 1, a = Math.min(14, e);
        foot = new int[]{(int) Math.floor(r.x[a]), (int) Math.round(r.y[a]), (int) Math.floor(r.z[a])};
        gate = new Gate(g[0], g[2], g[1], out, new int[]{(int) Math.floor(r.x[e]), (int) Math.round(r.y[e]), (int) Math.floor(r.z[e])});
        return true;
    }

    /** Whether a column so far from the gate lies straight before it. */
    private static boolean before(int x, int z, Direction out) {
        int far = x * out.getStepX() + z * out.getStepZ();
        return far > 0 && far < 14 && Math.abs(x * out.getStepZ()) + Math.abs(z * out.getStepX()) <= 3;
    }

    /** The name of the town that keeps it and what it is, for a board beside the way; null for one that no town keeps. */
    String[] board() {
        return s.of().holder() != Castles.Holder.TOWN || s.of().town() == null ? null : new String[]{SettlementNames.of(s.of().town().s().id()), stage == 0 ? "Watch Tower" : "Castle"};
    }

    /** Where digging for the way and the barns has left a face of earth of two blocks or more, a dry wall holds it. */
    private void faces(Layout l, int[] level, Palette stones) {
        int[] foot = level.clone();
        for (int z = 1; z < t.h - 1; z++) for (int x = 1; x < t.w - 1; x++) {
            int i = z * t.w + x;
            if (t.wy[i] != Terrain.DRY || mine[i] && !trod[i]) continue;
            for (int d = 0; d < 4; d++) {
                int j = i + (d == 0 ? 1 : d == 1 ? -1 : d == 2 ? t.w : -t.w), up = level[i] - level[j];
                if ((trod[i] || trod[j]) && up > 1 && up > Math.abs(t.g[i] - t.g[j])) foot[i] = Math.min(foot[i], level[j]);
            }
        }
        BlockState stone = stones.rubble();
        for (int i = 0; i < foot.length; i++) {
            if (foot[i] > level[i] - 2) continue;
            int wx = t.x0 + i % t.w, wz = t.z0 + i / t.w, top = level[i];
            if (Layout.walk(l.kind[i])) {   // the way itself keeps what it is paved with
                l.fill[i] = stone;
                top--;
            } else if (trod[i] && l.kind[i] == Layout.NONE) top--;   // a barn keeps its floor
            else {
                l.claim(wx, wz, Layout.WALL, 2 * top, 0);
                l.surface(wx, wz, null, null, stone);
            }
            double damp = Stonework.damp(stones, 1, null, false, 99);
            for (int y = foot[i] - 1; y < top; y++) l.o.set(wx, y, wz, Stonework.block(stones, stones.arid() ? Stonework.Use.BRICK : Stonework.Use.RUBBLE, Stonework.Form.FULL, wx, y, wz, y - foot[i], damp, 0.3));
            if (!mine[i]) trod[i] = mine[i] = true;
        }
    }

    /** What serves the castle but needs no wall: a barn, a stable, hay, by the way below the gate where the ground is nearly level. */
    private void outside(Layout l, Route r, Paving.Style style) {
        record Want(BuildingType type, int variant) { }
        List<Want> want = new ArrayList<>();
        double u = SettlementIndex.unit(SettlementIndex.mix(s.of().seed(), 71, 1));
        if (stage > 0) want.add(u < 0.5 ? new Want(BuildingType.BARN, 2) : new Want(BuildingType.HAY_BARN, 1));
        if (stage > 1) want.add(u < 0.5 ? new Want(BuildingType.HAY_BARN, 0) : new Want(BuildingType.STABLE, 1));
        if (stage > 2) { want.add(new Want(BuildingType.CART_SHED, 0)); want.add(new Want(BuildingType.BARN, 0)); }
        if (stage == 0 && u < 0.5) want.add(new Want(BuildingType.SHED, 1));
        for (Want q : want) {
            Plot best = null;
            double least = 1e9;
            int door = 0;
            for (int i = 16; i < r.n - 4 && i < 110; i += 3) for (int side = -1; side <= 1; side += 2) for (int off = 2; off <= 5; off++) {
                double hd = r.heading(i), nx = -Math.sin(hd) * side, nz = Math.cos(hd) * side;
                Direction f = Math.abs(nx) > Math.abs(nz) ? nx > 0 ? Direction.WEST : Direction.EAST : nz > 0 ? Direction.NORTH : Direction.SOUTH;   // it looks to the way
                int px = (int) Math.floor(r.x[i] + nx * (style.half() + off)), pz = (int) Math.floor(r.z[i] + nz * (style.half() + off));
                Plot p = Plot.of(q.type, q.variant, f, 0);
                int w = p.sizeX(), d = p.sizeZ();
                p.minX = f == Direction.WEST ? px : f == Direction.EAST ? px - w + 1 : px - w / 2;
                p.minZ = f == Direction.NORTH ? pz : f == Direction.SOUTH ? pz - d + 1 : pz - d / 2;
                int lo = 9999, hi = -9999, sum = 0;
                boolean ok = true;
                for (int z = p.minZ - 2; z < p.minZ + d + 2 && ok; z++) for (int x = p.minX - 2; x < p.minX + w + 2 && ok; x++) {
                    if (!t.in(x, z) || t.wet(x, z) || mine[t.i(x, z)]) { ok = false; break; }
                    boolean own = x >= p.minX && z >= p.minZ && x < p.minX + w && z < p.minZ + d;
                    byte k = l.kind[t.i(x, z)];
                    if (k == Layout.PLOT || own && k != Layout.NONE) ok = false;
                    if (own) { int g = t.ground(x, z); lo = Math.min(lo, g); hi = Math.max(hi, g); sum += g; }
                }
                if (!ok || hi - lo > 4) continue;
                p.gy = (int) Math.round(sum / (double) (w * d));
                if (Math.abs(p.gy - r.y[i]) > 1.6) continue;
                double c = 1.2 * (hi - lo) + 0.03 * i + 0.6 * off + 1.5 * SettlementIndex.unit(SettlementIndex.mix(s.of().seed() + q.type.ordinal(), i, side));
                if (c < least) { least = c; best = p; door = i; }
            }
            if (best == null) continue;
            best.seed = SettlementIndex.mix(s.of().seed(), q.type.ordinal() + 5, sites.size());
            best.wealth = s.of().wealth() < 0.33 ? 0 : s.of().wealth() < 0.7 ? 1 : 2;
            best.repair = 2;
            for (int z = best.minZ; z < best.minZ + best.sizeZ(); z++) for (int x = best.minX; x < best.minX + best.sizeX(); x++) l.claim(x, z, Layout.PLOT, 2 * best.gy, 1);
            BuildingSite b = best.site(t, pal, 24);
            sites.add(b);
            int lx = b.width() / 2;
            for (int[] e : BuildingCatalogue.doors(b)) if (e[1] <= 0) { lx = e[0]; break; }
            Route.Params p = new Route.Params();
            p.half = 1.1;
            p.grade = 0.4;
            p.gradeLimit = 1;
            Route e = Route.through(t, p, new double[]{b.worldX(lx, -1) + 0.5, b.worldZ(lx, -1) + 0.5}, new double[]{r.x[door], r.z[door]});
            if (e == null) continue;
            e.grade(t, best.gy, r.y[door]);
            Paving.way(l, e, new Paving.Style(Paving.Kind.EARTH, 1.1, false, false, 0.8, style.damp(), style.stones(), style.pal(), style.seed()), 0, e.n - 1, Layout.STREET, 2);
        }
    }

    /** What the castle is drawn on: the ground of the plan with everything set so far. */
    private class Sheet implements BlockSink {
        private static final BlockState AIR = Blocks.AIR.defaultBlockState(), EARTH = Blocks.DIRT.defaultBlockState();
        private final Overlay o;

        Sheet(Overlay o) { this.o = o; }

        public boolean writable(int x, int z) { return t.in(x, z) && !trod[t.i(x, z)]; }

        public BlockState get(int x, int y, int z) {
            BlockState b = o.get(x, y, z);
            return b != null ? b : y < t.ground(x, z) ? EARTH : AIR;
        }

        public void set(int x, int y, int z, BlockState b) { if (!trod[t.i(x, z)]) o.set(x, y, z, b); }

        public int surface(int x, int z) { return t.ground(x, z); }

        public int waterSurface(int x, int z) { return t.wet(x, z) ? t.wy[t.near(x, z)] : Integer.MIN_VALUE; }

        public int minY() { return Integer.MIN_VALUE >> 1; }   // (the plan knows no top or floor of the world)

        public int maxY() { return Integer.MAX_VALUE >> 1; }

        public void spawnVillager(double x, double y, double z, String profession) { beings.add(new Being(x, y, z, profession, true)); }

        public void spawnAnimal(double x, double y, double z, String type) { beings.add(new Being(x, y, z, type, false)); }
    }

    /** Takes the blocks of the barns; their animals come with the others ({@link #beasts}). */
    private record Barns(BlockSink to) implements BlockSink {
        public boolean writable(int x, int z) { return to.writable(x, z); }

        public BlockState get(int x, int y, int z) { return to.get(x, y, z); }

        public void set(int x, int y, int z, BlockState b) { to.set(x, y, z, b); }

        public int surface(int x, int z) { return to.surface(x, z); }

        public int waterSurface(int x, int z) { return to.waterSurface(x, z); }

        public int minY() { return to.minY(); }

        public int maxY() { return to.maxY(); }

        public void spawnVillager(double x, double y, double z, String profession) { }

        public boolean plant(KeptTree tree) { return to.plant(tree); }

        public void sign(int x, int y, int z, BlockState state, String[] lines) { to.sign(x, y, z, state, lines); }
    }

    /** Its map ({@link TownMap}): walls and towers, what stands in the yards, the ditch and the deck over it, the way down and the barns by it. One that has grown has a higher version. */
    TownMap map() {
        byte[] g = new byte[t.w * t.h];
        for (int i = 0; i < g.length; i++) {
            if (!mine[i]) continue;
            int x = t.x0 + i % t.w, z = t.z0 + i / t.w;
            g[i] = (byte) (castle.stone(stage, x, z) ? TownMap.Ground.WALL : castle.yard(stage, x, z) || castle.walled(stage, x, z) ? TownMap.Ground.YARD
                    : trod[i] ? TownMap.Ground.STREET : castle.deck(stage, x, z) ? TownMap.Ground.BRIDGE : castle.ditch(stage, x, z) ? TownMap.Ground.DITCH : TownMap.Ground.NONE).ordinal();
        }
        List<TownMap.Building> l = castle.buildings(stage);
        l.addAll(TownMap.buildings(sites));
        return new TownMap(Sights.id(s.of()), 1 + stage, s.x(), s.z(), TownMap.cut(t.x0, t.z0, t.w, g, 1), TownMap.cut(0, 0, 0, new byte[0], TownMap.CELL), l);
    }
}
