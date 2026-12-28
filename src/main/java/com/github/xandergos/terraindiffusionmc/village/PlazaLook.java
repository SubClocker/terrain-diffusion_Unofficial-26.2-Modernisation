package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;

import static com.github.xandergos.terraindiffusionmc.village.Things.b;
import static com.github.xandergos.terraindiffusionmc.village.Things.s;

/**
 * What a square looks like: its paving, what stands in its midst, its trees, its edge and what it is used for. All five are
 * chosen on their own from what a stage of development, the tradition and the kind of square allow ({@link Plaza#stage}), so
 * that a town seldom has two alike. Every thing stands beside the ways across the square ({@link PlazaGround}).
 */
final class PlazaLook {
    enum Pave { GRASS, TRODDEN, GRAVEL, GRAVEL_RING, FIELD_WAYS, FIELD_RING, COBBLES, COBBLES_CROSS, COBBLES_RUNS, COBBLES_FLAGS, BANDS, LATTICE, DIAGONAL, FANS, FRAMES, CHECKER, HERRING, RAYS, RINGS, CARPET }

    enum Edge { NONE, BOLLARDS, BEDS, BENCHES, HEDGES, TREES }

    /** What closes a side with no house on it. */
    enum Fence { NONE, WALL, HEDGE, RAIL }

    enum Trees { NONE, ONE, PAIR, ROW, GROVE, CORNERS }

    enum Use { NONE, STALLS, POTS, TIMBER, HAY, CLOTH, TABLES, STAGE, WASHING, WAGONS, GAME, PENS }

    private final PlanFurniture f;
    private final Layout l;
    private final Plaza q;
    private final Palette pal;
    private Paving.Stones st;
    private final int n;
    private final Tradition tr;
    PlazaGround g;
    private Pave pave;
    private Monuments.Kind monument = Monuments.Kind.NONE;
    /** Middle of the pattern: the monument, or the middle of the square. */
    private int mx, mz;

    PlazaLook(PlanFurniture f, Plaza q, int n) {
        this.f = f;
        this.l = f.l;
        this.q = q;
        this.pal = f.pal;
        this.st = q.stage >= 4 ? f.stones.accent(f.pal, SettlementIndex.unit(q.seed + 19)) : f.stones;
        this.n = n;
        this.tr = f.pal.tradition();
        mx = (int) Math.floor(q.cx);
        mz = (int) Math.floor(q.cz);
    }

    /** How far a square has come and how it is kept, in a place of {@code n} houses. The only place where these two are set. */
    static void develop(PlanFurniture f, Plaza q, int n, boolean main) {
        Plaza.Row r = new Plaza.Row(q.seed + 101);
        double v = 2.1 * f.wealth + Math.max(-0.4, Math.min(1.7, (n - 7) / 26.0)) + (f.paved ? 0.95 : -0.2) + (main ? 0.45 : 0) + 0.9 * (r.next() - 0.5);
        v += switch (q.kind) {
            case HALL -> 0.6;
            case CHURCH -> 0.4;
            case QUAY -> 0.3;
            case COURT -> -0.6;
            case PASSAGE -> -0.4;
            case ANIMALS -> -2;
            case GREEN -> -0.4;
            default -> 0;
        };
        if (q.born > 0 && f.p.entries - q.born < 5) v -= 1;   // hardly begun
        int most = q.kind == Plaza.Kind.ANIMALS ? 2 : f.paved ? 5 : f.wealth > 0.6 ? 3 : 2;
        q.stage = (int) Math.max(0, Math.min(most, v));
        q.upkeep = Math.max(0.05, Math.min(1, 0.3 + 0.5 * f.wealth + 0.5 * (r.next() - 0.5) - (r.next() < 0.12 ? 0.4 : 0)));
    }

    /** Houses with a covered walk on one side of a rich square or on most of them: a flag of their own, set before their doors are known. */
    static void arcades(PlanFurniture f, Plaza q) {
        if (q.stage < 4 || q.kind == Plaza.Kind.GREEN || q.kind == Plaza.Kind.ANIMALS || q.kind == Plaza.Kind.COURT || q.kind == Plaza.Kind.CHURCH) return;
        Plaza.Row r = new Plaza.Row(q.seed + 111);
        Tradition tr = f.pal.tradition();
        double u = r.next(), share = tr == Tradition.STEPPE || tr == Tradition.SAVANNA || tr == Tradition.BOREAL ? 0.15 : 0.5;
        boolean hall = u > share;   // only the town hall
        if (u > share * 1.4 + 0.1) return;
        List<Way> sides = new ArrayList<>();
        for (Way w : f.lines) if (w.plaza == q) sides.add(w);
        boolean all = u < share * 0.4;
        int one = sides.isEmpty() ? 0 : (int) (r.next() * sides.size());
        for (Plot b : f.plots) {
            boolean type = switch (b.type) {
                case HOUSE_TALL, SHOP_HOUSE, ROW_HOUSE, TENEMENT, HOTEL, TOWN_HALL -> true;
                default -> false;
            };
            // the town hall has its own walk more often than not, whatever its neighbours do
            if (hall && b.type != BuildingType.TOWN_HALL) continue;
            if (type && !b.gone && (all || b.type == BuildingType.TOWN_HALL ? sides.contains(b.way) : !sides.isEmpty() && b.way == sides.get(one))) b.arcade = true;
        }
    }

    private static <T> T pick(double u, List<T> of) {
        return of.get(Math.min(of.size() - 1, (int) (u * of.size())));
    }

    // ================================================================================================ what is chosen

    private List<Pave> pavings() {
        if (q.kind == Plaza.Kind.GREEN) return List.of(q.stage < 2 ? Pave.GRASS : q.stage == 2 ? Pave.FIELD_WAYS : Pave.COBBLES_FLAGS);
        if (q.kind == Plaza.Kind.ANIMALS) return q.stage == 0 ? List.of(Pave.TRODDEN) : List.of(Pave.TRODDEN, Pave.GRAVEL);
        return switch (q.stage) {
            case 0 -> pal.arid() ? List.of(Pave.TRODDEN) : List.of(Pave.GRASS, Pave.GRASS, Pave.TRODDEN);
            case 1 -> List.of(Pave.GRAVEL, Pave.GRAVEL_RING, Pave.TRODDEN);
            case 2 -> List.of(Pave.FIELD_WAYS, Pave.FIELD_RING, Pave.GRAVEL_RING, Pave.COBBLES);
            case 3 -> List.of(Pave.COBBLES, Pave.COBBLES_CROSS, Pave.COBBLES_RUNS, Pave.COBBLES_FLAGS, Pave.FIELD_RING);
            case 4 -> tr == Tradition.COAST ? List.of(Pave.FANS, Pave.FANS, Pave.BANDS, Pave.LATTICE, Pave.FRAMES, Pave.HERRING, Pave.COBBLES_FLAGS)
                    : List.of(Pave.BANDS, Pave.LATTICE, Pave.DIAGONAL, Pave.FRAMES, Pave.CHECKER, Pave.HERRING, Pave.COBBLES_FLAGS, Pave.FANS);
            default -> tr == Tradition.COAST ? List.of(Pave.FANS, Pave.FANS, Pave.RAYS, Pave.RINGS, Pave.CARPET, Pave.DIAGONAL) : List.of(Pave.RAYS, Pave.RINGS, Pave.CARPET, Pave.DIAGONAL, Pave.LATTICE, Pave.FANS, Pave.FRAMES);
        };
    }

    private List<Monuments.Kind> monuments() {
        List<Monuments.Kind> k = new ArrayList<>();
        int d = q.stage;
        double size = q.area;
        boolean wet = tr == Tradition.WET_HILLS || tr == Tradition.TROPICS, plain = tr == Tradition.STEPPE || tr == Tradition.SAVANNA;
        if (q.kind == Plaza.Kind.ANIMALS) return List.of(Monuments.Kind.TROUGH, Monuments.Kind.TROUGH, plain ? Monuments.Kind.SWEEP : Monuments.Kind.OPEN_WELL);
        if (q.kind == Plaza.Kind.GREEN && size > 260 && !pal.arid()) for (int e = 0; e < 5; e++) k.add(Monuments.Kind.POND);
        if (plain && size > 180) for (int e = 0; e < 3; e++) k.add(Monuments.Kind.SWEEP);
        if (pal.arid() && tr != Tradition.STEPPE && size > 130) for (int e = 0; e < 3; e++) k.add(Monuments.Kind.CISTERN);
        if (d <= 2) {
            k.add(Monuments.Kind.OPEN_WELL);
            k.add(Monuments.Kind.OPEN_WELL);
            if (tr != Tradition.NORTH_COAST) k.add(Monuments.Kind.BIG_TREE);
            if (d > 0) k.add(Monuments.Kind.ROOFED_WELL);
            if (d > 0) k.add(Monuments.Kind.ROOFED_WELL);
            if (d > 1) k.add(Monuments.Kind.TROUGH);
            if (d > 1) k.add(Monuments.Kind.BELL);
            return k;
        }
        if (size < 190) return List.of(Monuments.Kind.OPEN_WELL, Monuments.Kind.ROOFED_WELL, Monuments.Kind.BASIN, Monuments.Kind.SUNDIAL, Monuments.Kind.FLOWERS, Monuments.Kind.BIG_TREE, Monuments.Kind.COLUMN);
        k.addAll(List.of(Monuments.Kind.BASIN, Monuments.Kind.BASIN, Monuments.Kind.LONG_BASIN, Monuments.Kind.GREAT_WELL, Monuments.Kind.COLUMN, Monuments.Kind.SHELTER));
        if (wet) for (int e = 0; e < 4; e++) k.add(Monuments.Kind.PAVILION);
        else if (tr == Tradition.INLAND) k.add(Monuments.Kind.PAVILION);
        if (d >= 4) {
            k.addAll(List.of(Monuments.Kind.STATUE, Monuments.Kind.OBELISK, Monuments.Kind.TALL_COLUMN));
            if (size > 380) for (int e = 0; e < 4; e++) k.add(Monuments.Kind.GREAT_BASIN);
        }
        return k;
    }

    // ================================================================================================ what stands on it

    void furnish(boolean main) {
        Plaza.Row r = new Plaza.Row(q.seed + 202);
        seal();
        pave = pick(r.next(), pavings());
        if (pave == Pave.COBBLES_FLAGS) st = f.stones;   // a coloured stone is for lines, not for whole floors
        q.look[0] = pave.name();
        g = new PlazaGround(l, q, f.ways);
        boolean alone = q.kind == Plaza.Kind.CHURCH;   // the middle line before the door stays open
        if (alone) keepOpen();
        double u = r.next();
        List<Monuments.Kind> ks = monuments();
        for (int e = 0; e < 5 && monument == Monuments.Kind.NONE; e++) {
            Monuments.Kind k = pick((u + e * 0.37) % 1, ks);
            if (monument(k, q.seed + 7)) monument = k;
        }
        // where many ways cross there is room for something small only
        if (main) for (int e = 0; e < 4 && monument == Monuments.Kind.NONE; e++) {
            Monuments.Kind k = pick((u * 7 + e * 0.25) % 1, List.of(Monuments.Kind.ROOFED_WELL, q.stage >= 3 ? Monuments.Kind.BASIN : Monuments.Kind.OPEN_WELL, q.stage >= 3 ? Monuments.Kind.COLUMN : Monuments.Kind.TROUGH, Monuments.Kind.OPEN_WELL));
            if (monument(k, q.seed + 7, 1)) monument = k;
        }
        q.look[1] = monument.name();
        // a second one on the larger squares: water if the first was none, else a column or a statue
        if (q.area > 520 && q.stage >= 2 || !monument.water() && monument != Monuments.Kind.NONE && q.area > 140) {
            List<Monuments.Kind> more = monument.water() ? q.stage >= 4 ? List.of(Monuments.Kind.STATUE, Monuments.Kind.TALL_COLUMN, Monuments.Kind.OBELISK, Monuments.Kind.SUNDIAL, Monuments.Kind.FLOWERS) : q.stage == 3 ? List.of(Monuments.Kind.COLUMN, Monuments.Kind.SHELTER, Monuments.Kind.BELL, Monuments.Kind.SUNDIAL) : List.of(Monuments.Kind.BELL)
                    : q.stage >= 3 ? List.of(Monuments.Kind.BASIN, Monuments.Kind.ROOFED_WELL, Monuments.Kind.LONG_BASIN, Monuments.Kind.OPEN_WELL) : List.of(Monuments.Kind.OPEN_WELL, Monuments.Kind.ROOFED_WELL);
            Monuments.Kind k = pick(r.next(), more);
            if (monument(k, q.seed + 17)) q.look[1] += "+" + k.name();
        }
        for (Plot b : f.plots) if (b.type == BuildingType.MARKET_HALL && !b.gone && q.in((int) b.midX(), (int) b.midZ())) q.look[1] = monument == Monuments.Kind.NONE ? "MARKET_HALL" : "MARKET_HALL+" + q.look[1];
        if (main) board(r);
        Use use = use(r, main && n >= 14 && q.kind != Plaza.Kind.GREEN && r.next() < 0.85 ? Use.STALLS : null);
        q.look[4] = use.name();
        if (main && use == Use.STALLS && q.area > 420) {
            Use more = use(r, null);
            if (more != Use.NONE && more != Use.STALLS) q.look[4] += "+" + more.name();
        }
        if (q.kind == Plaza.Kind.QUAY && q.stage >= 3 && n >= 20) {   // where the goods are weighed and the dues are paid
            int[] at = g.spot(3, 3, 2, -0.15, q.seed + 71);
            if (at != null) {
                Wares.booth(l, at[0], at[1], l.y(at[0], at[1]), Things.dir(Math.atan2(q.cz - at[1] - 1.5, q.cx - at[0] - 1.5)), pal, q.seed);
                q.look[4] += "+BOOTH";
                f.booths++;
                g.count();
            }
        }
        q.look[3] = trees(r);
        q.look[2] = edge(r).name();
        lights(r);
        bounds(new Plaza.Row(q.seed + 404));
        if (q.stage >= 3) drains(r);
        walls();
    }

    /** Ground between the square and the houses round it that belongs to nobody is paved with it. */
    private void seal() {
        for (int round = 0; round < 3; round++) {
            List<int[]> add = new ArrayList<>();
            for (int z = q.z0 - 3; z < q.z0 + q.h + 3; z++)
                for (int x = q.x0 - 3; x < q.x0 + q.w + 3; x++) {
                    if (!l.free(x, z) && !(l.t.in(x, z) && l.at(x, z) == Layout.NONE && l.t.wy[l.t.i(x, z)] == Terrain.DRY)) continue;
                    int way = 0, wall = 0, lv = 0;
                    for (Direction d : Direction.Plane.HORIZONTAL) {
                        byte k = l.at(x + d.getStepX(), z + d.getStepZ());
                        if (k == Layout.SQUARE || k == Layout.KERB) {
                            way++;
                            lv = l.lv[l.t.i(x + d.getStepX(), z + d.getStepZ())];
                        } else if (k == Layout.PLOT || k == Layout.STREET || k == Layout.WALL || k == Layout.QUAY || k == Layout.FENCE) wall++;
                    }
                    if (way > 0 && way + wall >= 3 && Math.abs(2 * l.t.ground(x, z) - lv) <= 5) add.add(new int[]{x, z, lv});
                }
            for (int[] c : add) l.claim(c[0], c[1], Layout.SQUARE, c[2], 0);
            if (add.isEmpty()) break;
        }
        // and small pockets closed in between the houses
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (int z = q.z0 - 2; z < q.z0 + q.h + 2; z++)
            for (int x = q.x0 - 2; x < q.x0 + q.w + 2; x++) {
                if (!pocket(x, z) || seen.contains(l.t.i(x, z))) continue;
                List<int[]> part = new ArrayList<>(List.of(new int[]{x, z}));
                seen.add(l.t.i(x, z));
                boolean way = false;
                int lv = 0;
                for (int e = 0; e < part.size() && part.size() < 40; e++)
                    for (Direction d : Direction.Plane.HORIZONTAL) {
                        int nx = part.get(e)[0] + d.getStepX(), nz = part.get(e)[1] + d.getStepZ();
                        if (l.at(nx, nz) == Layout.SQUARE) {
                            way = true;
                            lv = l.lv[l.t.i(nx, nz)];
                        }
                        if (pocket(nx, nz) && seen.add(l.t.i(nx, nz))) part.add(new int[]{nx, nz});
                    }
                if (!way || part.size() >= 26) continue;
                for (int[] c : part) if (reached(c[0], c[1]) && Math.abs(2 * l.t.ground(c[0], c[1]) - lv) <= 6) l.claim(c[0], c[1], Layout.SQUARE, lv, 0);
            }
    }

    /** Whether the paving of this square goes as far as a column: a pocket that runs on farther keeps its own ground there. */
    private boolean reached(int x, int z) {
        return x >= q.x0 - 3 && z >= q.z0 - 3 && x < q.x0 + q.w + 3 && z < q.z0 + q.h + 3;
    }

    private boolean pocket(int x, int z) {
        return l.t.in(x, z) && l.at(x, z) == Layout.NONE && l.t.wy[l.t.i(x, z)] == Terrain.DRY && !l.taken(x, z);
    }

    /** Where no house closes it the square ends in a low wall, a hedge or a rail; always where the ground falls away behind. */
    private void bounds(Plaza.Row r) {
        double u = r.next();
        boolean green = q.kind == Plaza.Kind.GREEN, dry = f.damp < 0.12;
        Fence want = q.kind == Plaza.Kind.ANIMALS ? Fence.RAIL : green ? Fence.NONE
                : q.stage >= 3 ? u < 0.55 ? Fence.WALL : u < 0.8 && !dry ? Fence.HEDGE : u < 0.88 ? Fence.RAIL : Fence.NONE
                : u < 0.3 ? Fence.WALL : u < 0.5 && !dry ? Fence.HEDGE : u < 0.75 ? Fence.RAIL : Fence.NONE;
        List<int[]> at = new ArrayList<>();
        for (int z = q.z0; z < q.z0 + q.h; z++)
            for (int x = q.x0; x < q.x0 + q.w; x++) {
                if (!g.free(x, z) || g.near[g.i(x, z)] <= 2 || l.trunk(x, z, 2)) continue;   // a tree in the line takes the place of a piece of it
                boolean edge = false, deep = false, near = false;
                for (int dz = -1; dz <= 1; dz++)
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx, nz = z + dz;
                        byte k = l.at(nx, nz);
                        if (k == Layout.NONE || k == Layout.VERGE) {
                            edge = true;
                            if (l.t.in(nx, nz) && 2 * l.t.ground(nx, nz) < l.lv[l.t.i(x, z)] - 2) deep = true;
                        } else if (k == Layout.STREET || k == Layout.QUAY || k == Layout.QUAY_EDGE || k == Layout.KERB) near = true;
                    }
                if (edge && !near && (want != Fence.NONE || deep)) at.add(new int[]{x, z});
            }
        for (int[] c : at) {
            int y = l.y(c[0], c[1]);
            switch (want) {
                case HEDGE -> {
                    l.o.set(c[0], y - 1, c[1], s(Blocks.ROOTED_DIRT));
                    l.o.set(c[0], y, c[1], Things.leaves((q.seed & 32) == 0 ? "azalea_leaves" : "oak_leaves"));
                }
                case RAIL -> l.o.set(c[0], y, c[1], pal.fence());
                default -> l.o.set(c[0], y, c[1], q.stage >= 4 ? pal.dressedWall() : pal.rubbleWall());
            }
            l.take(c[0], c[1]);
        }
        g.count();
        q.look[2] += "/" + want;
    }

    private void keepOpen() {
        for (Plot b : f.plots) {
            if (b.type != BuildingType.CHURCH && b.type != BuildingType.TOWN_CHURCH && b.type != BuildingType.MINSTER && b.type != BuildingType.TOWN_HALL) continue;
            for (int k = 1; k < 12; k++)
                for (int e = -2; e <= 2; e++) {
                    int x = b.wx(b.w / 2 + e, -k), z = b.wz(b.w / 2 + e, -k);
                    if (q.in(x, z)) g.way[g.i(x, z)] = true;
                }
        }
        g.count();
    }

    private boolean monument(Monuments.Kind k, long seed) {
        return monument(k, seed, k == Monuments.Kind.OPEN_WELL || k == Monuments.Kind.ROOFED_WELL || k == Monuments.Kind.TROUGH || k == Monuments.Kind.BELL ? 1 : 2);
    }

    /** @param gap free columns round it before the ways and walls begin */
    private boolean monument(Monuments.Kind k, long seed, int gap) {
        if (k == Monuments.Kind.NONE || k.stage > q.stage) return false;
        boolean ax = Math.abs(Math.cos(q.along)) > 0.7;
        boolean slim = k == Monuments.Kind.TROUGH || k == Monuments.Kind.LONG_BASIN || k == Monuments.Kind.SWEEP;
        int half = k.half, w = 2 * half + 1, h = w;
        if (slim) {
            if (ax) h = 3;
            else w = 3;
            if (k == Monuments.Kind.TROUGH) if (ax) h = 1;
            else w = 1;
        }
        if (k == Monuments.Kind.BIG_TREE) w = h = big();
        if (k == Monuments.Kind.BELL) if (ax) h = 1;
        else w = 1;
        int[] at = g.spot(w, h, gap, 0.7, seed);
        if (at == null) return false;
        int cx = at[0] + w / 2, cz = at[1] + h / 2, y = l.y(cx, cz);
        boolean dry = q.upkeep < 0.33 && q.stage >= 3;
        long v = SettlementIndex.mix(seed, 3, 9);
        Direction al = ax ? Direction.EAST : Direction.SOUTH;
        switch (k) {
            case OPEN_WELL -> Monuments.openWell(l, cx, cz, y, pal, (v & 1) == 0, q.stage > 0 || (v & 6) != 0);
            case ROOFED_WELL -> f.well(cx, cz, y);
            case GREAT_WELL -> {
                Plot p = Plot.of(BuildingType.WELL, 1, Direction.SOUTH, y);
                p.minX = at[0];
                p.minZ = at[1];
                f.add(p);
                for (int e = 0; e < 25; e++) l.take(at[0] + e % 5, at[1] + e / 5);
            }
            case SWEEP -> Decor.sweep(l, cx, cz, y, al, pal);
            case TROUGH -> Monuments.trough(l, cx, cz, y, (v & 1) == 0 ? al : al.getOpposite(), pal, dry);
            case CISTERN -> Monuments.cistern(l, cx, cz, y, pal);
            case POND -> {
                if (!Monuments.level(l, cx, cz, 5)) return false;
                Monuments.pond(l, cx, cz, y, pal, f.p.tAnn < 6, v);
            }
            case BIG_TREE -> tree(at[0] + big() - 3, at[1] + big() - 3, y, true, v);
            case BELL -> Things.bell(l, cx, cz, y, ax ? Direction.SOUTH : Direction.EAST, pal);
            case SUNDIAL -> Monuments.sundial(l, cx, cz, y, pal, Direction.NORTH);
            case COLUMN -> Decor.column(l, cx, cz, y, pal, false);
            case TALL_COLUMN -> Decor.column(l, cx, cz, y, pal, true);
            case OBELISK -> Monuments.obelisk(l, cx, cz, y, pal, 5 + (int) (v & 3));
            case STATUE -> Monuments.statue(l, cx, cz, y, pal, v);
            case SHELTER -> Monuments.shelter(l, cx, cz, y, pal, (v & 1) == 0);
            case FLOWERS -> Monuments.flowers(l, cx, cz, y, pal, f.p.tAnn, 2, v);
            case BASIN -> Monuments.basin(l, cx, cz, y, (int) (v & 3), 2, (int) (v >>> 4 & 0xffff) % 7, pal, dry, v);
            case LONG_BASIN -> Monuments.longBasin(l, cx, cz, y, (v & 1) == 0 ? al : al.getOpposite(), pal, dry, v);
            case GREAT_BASIN -> Monuments.basin(l, cx, cz, y, (int) (v & 3), 3, (int) (v >>> 4 & 0xffff) % 7, pal, dry, v);
            case PAVILION -> Decor.pavilion(l, cx, cz, y, (v & 1) == 0 ? al : al.getClockWise(), pal);
            default -> {
                return false;
            }
        }
        if (k.water()) f.waters.add(new int[]{cx, cz});
        if (monument == Monuments.Kind.NONE) {
            mx = cx;
            mz = cz;
        }
        g.count();
        return true;
    }

    /** Columns that an old tree takes with the seat round it. */
    private static int big() {
        return KeptTree.living() ? 5 : 4;
    }

    /** An old tree with a seat of stone round it. */
    private void tree(int x, int z, int y, boolean old, long v) {
        Things.Tree k = Things.treeOf(pal, true, SettlementIndex.unit(v));
        if (!KeptTree.grows(l, x, z, k)) return;
        // a living trunk stands in the middle of its column, and an old one fills the columns round it too
        int a = KeptTree.living() ? -2 : -1;
        for (int dz = a; dz <= 2; dz++)
            for (int dx = a; dx <= 2; dx++) {
                boolean in = dx > a && dx <= 1 && dz > a && dz <= 1, corner = (dx == a || dx == 2) && (dz == a || dz == 2);
                if (in) l.o.set(x + dx, y - 1, z + dz, s(Blocks.ROOTED_DIRT));
                else if (q.stage >= 2 && !corner) l.o.set(x + dx, y, z + dz, q.stage >= 3 ? pal.dressedSlab() : pal.rubbleSlab());
                l.take(x + dx, z + dz);
            }
        Things.tree(l, x, z, y, k, Things.Age.OLD, Things.Use.SQUARE, v);
    }

    /** A young or grown tree in a pit of its own, here or, where that is no place for one, a block beside; true where it found room. */
    private boolean small(int x, int z, Things.Tree k, long v) {
        Direction to = (v >>> 21 & 1) == 0 ? Direction.EAST : Direction.SOUTH;
        return stands(x, z, k, v) || stands(x + to.getStepX(), z + to.getStepZ(), k, v) || stands(x - to.getStepX(), z - to.getStepZ(), k, v);
    }

    private boolean stands(int x, int z, Things.Tree k, long v) {
        if (!g.fits(x, z, 1, 1, 1) || !KeptTree.grows(l, x, z, k) || !l.alone(x, z) || f.stall(x, z) || f.faces(x, z)) return false;
        for (Things.Planting p : l.trees) if (Math.hypot(p.x() - x, p.z() - z) < 2.5 + Things.crown(p.kind(), p.old())) return false;
        for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) if (l.at(x + dx, z + dz) == Layout.PLOT && Math.abs(dx) + Math.abs(dz) < 5) return false;   // not against a wall
        int y = l.y(x, z);
        if (!Greens.sits(l, x, z, y)) return false;
        Greens.pit(l, x, z, y, Greens.pit(q.stage, q.seed), false, pal, st, f.p.tAnn);
        Things.Age age = Things.ageOf(0.05, v);
        // an old plane is two blocks thick: it has a seat of its own ({@link #tree}) or none
        Things.tree(l, x, z, y, k, k == Things.Tree.PLANE && age == Things.Age.OLD ? Things.Age.GROWN : age, Things.Use.SQUARE, v);
        return true;
    }

    /** Takes the free columns round the old trees of the square, so that no stall comes to stand before a trunk; gives back which. */
    private List<int[]> shade() {
        List<int[]> all = new ArrayList<>();
        for (Things.Planting p : l.trees) if (q.in(p.x(), p.z()))
            for (int dz = -PlanFurniture.STALL; dz <= PlanFurniture.STALL + 1; dz++) for (int dx = -PlanFurniture.STALL; dx <= PlanFurniture.STALL + 1; dx++) {
                int x = p.x() + dx, z = p.z() + dz;
                if (l.taken(x, z)) continue;
                l.take(x, z);
                all.add(new int[]{x, z});
            }
        return all;
    }

    /** The trees of the square: an arrangement by its kind and size, another where that finds no room, two on the largest. */
    private String trees(Plaza.Row r) {
        double u = r.next(), v = r.next();
        if (tr == Tradition.NORTH_COAST || q.kind == Plaza.Kind.ANIMALS && u < 0.5) return Trees.NONE.name();
        boolean had = monument == Monuments.Kind.BIG_TREE || q.look[1].contains("BIG_TREE");
        List<Trees> want = new ArrayList<>();
        if (q.kind == Plaza.Kind.GREEN) want.add(Trees.GROVE);
        else if (q.area < 150) want.add(u < 0.8 ? Trees.ONE : Trees.NONE);
        else if (q.stage < 2) want.add(u < 0.6 ? Trees.ONE : u < 0.85 ? Trees.PAIR : Trees.NONE);
        else if (q.kind == Plaza.Kind.LONG || q.kind == Plaza.Kind.QUAY) want.add(u < 0.7 ? Trees.ROW : u < 0.9 ? Trees.CORNERS : Trees.ONE);
        else want.add(u < 0.2 ? Trees.ONE : u < 0.36 ? Trees.PAIR : u < 0.6 ? Trees.ROW : u < 0.76 ? Trees.GROVE : u < 0.93 ? Trees.CORNERS : Trees.NONE);
        if (want.get(0) == Trees.NONE) return Trees.NONE.name();
        int most = q.area > 620 && q.stage >= 2 ? 2 : 1;
        for (Trees e : new Trees[]{Trees.CORNERS, Trees.ROW, Trees.PAIR, Trees.ONE}) if (!want.contains(e)) want.add(e);
        String put = "";
        for (Trees e : want) {
            if (most == 0) break;
            if (had && e == Trees.ONE || !plant(e, r, v)) continue;
            put += (put.isEmpty() ? "" : "+") + e.name();
            most--;
        }
        return put.isEmpty() ? Trees.NONE.name() : put;
    }

    private boolean plant(Trees want, Plaza.Row r, double v) {
        Things.Tree k = Things.treeOf(pal, false, v), grand = Things.treeOf(pal, true, v);
        if (k == Things.Tree.FRUIT && q.stage >= 3) k = grand;
        int done = 0;
        switch (want) {
            case ONE -> {
                int[] at = q.area >= 150 ? g.spot(big(), big(), 1, 0.1, q.seed + 41) : null;
                if (at != null && !f.faces(at[0] + big() - 3, at[1] + big() - 3) && !f.faces(at[0] + big() - 2, at[1] + big() - 2)) {
                    tree(at[0] + big() - 3, at[1] + big() - 3, l.y(at[0] + 1, at[1] + 1), true, q.seed + 43);
                    done++;
                } else {
                    at = g.spot(1, 1, 1, 0, q.seed + 42);
                    if (at != null && small(at[0], at[1], k, q.seed + 43)) done++;
                }
            }
            case PAIR -> {
                for (int e = 0; e < 2; e++) {
                    int[] at = g.spot(1, 1, 2, -0.25, q.seed + 44 + e);
                    if (at != null && small(at[0], at[1], k, q.seed + 46 + e)) done++;
                    g.count();
                }
            }
            case ROW -> {
                // along the longest side, two columns before the houses or the water
                int n = q.corners(), best = 0;
                double len = 0;
                for (int i = 0; i < n; i++) {
                    double d = Math.hypot(q.xs[(i + 1) % n] - q.xs[i], q.zs[(i + 1) % n] - q.zs[i]) * (q.open[i] ? 1.6 : 1);
                    if (d > len) {
                        len = d;
                        best = i;
                    }
                }
                double dl = Math.hypot(q.xs[(best + 1) % n] - q.xs[best], q.zs[(best + 1) % n] - q.zs[best]), ux = (q.xs[(best + 1) % n] - q.xs[best]) / dl, uz = (q.zs[(best + 1) % n] - q.zs[best]) / dl, in = q.open[best] ? 3.5 : 4.5;
                double gap = 4 + (int) (r.next() * 3);
                for (double a = 3; a < dl - 2; a += gap) for (double e = 0; e < 2; e++) if (small((int) Math.floor(q.xs[best] + ux * a - uz * (in + e)), (int) Math.floor(q.zs[best] + uz * a + ux * (in + e)), k, SettlementIndex.mix(q.seed, (int) a, 6))) {
                    done++;
                    break;
                }
            }
            case GROVE -> {
                int step = 5, ox = (int) (r.next() * 5), oz = (int) (r.next() * 5), most = q.kind == Plaza.Kind.GREEN ? 3 + q.area / 90 : 3 + q.area / 160;
                boolean wild = q.kind == Plaza.Kind.GREEN || q.stage < 2;
                double cx = q.cx + (r.next() - 0.5) * q.w * 0.5, cz = q.cz + (r.next() - 0.5) * q.h * 0.5;
                List<int[]> at = new ArrayList<>();
                for (int z = q.z0 + oz; z < q.z0 + q.h; z += step) for (int x = q.x0 + ox; x < q.x0 + q.w; x += step) at.add(new int[]{wild ? x + (int) (r.next() * 3) - 1 : x, wild ? z + (int) (r.next() * 3) - 1 : z});
                at.sort(java.util.Comparator.comparingDouble(a -> wild ? SettlementIndex.unit(SettlementIndex.mix(q.seed, a[0], a[1])) : Math.hypot(a[0] - cx, a[1] - cz)));
                for (int[] a : at) if (done < most && small(a[0], a[1], wild ? Things.treeOf(pal, false, r.next()) : k, SettlementIndex.mix(q.seed, a[0], a[1]))) done++;
            }
            case CORNERS -> {
                for (int i = 0; i < q.corners(); i++) for (double in = 3; in < 6; in++) {
                    double d = Math.hypot(q.cx - q.xs[i], q.cz - q.zs[i]);
                    if (small((int) Math.floor(q.xs[i] + (q.cx - q.xs[i]) / d * in * 1.4), (int) Math.floor(q.zs[i] + (q.cz - q.zs[i]) / d * in * 1.4), k, SettlementIndex.mix(q.seed, i, 8))) {
                        done++;
                        break;
                    }
                }
            }
            default -> {
            }
        }
        g.count();
        return done > 0;
    }

    // ================================================================================================ use

    private Use use(Plaza.Row r, Use given) {
        double u = r.next();
        boolean tavern = false;
        for (Plot b : f.plots) if ((b.type == BuildingType.TAVERN || b.type == BuildingType.INN || b.type == BuildingType.HOTEL) && q.in(b.wx(b.w / 2, -2), b.wz(b.w / 2, -2))) tavern = true;
        Use want = switch (q.kind) {
            case ANIMALS -> Use.PENS;
            case GREEN -> u < 0.45 ? Use.GAME : u < 0.7 ? Use.WASHING : Use.NONE;
            case COURT -> u < 0.25 ? Use.WASHING : u < 0.4 ? Use.TIMBER : u < 0.6 ? Use.GAME : Use.NONE;
            case PASSAGE -> u < 0.3 ? Use.TIMBER : u < 0.55 ? Use.WASHING : Use.NONE;
            case CHURCH -> u < 0.25 ? Use.STALLS : Use.NONE;
            default -> tavern && u < 0.3 ? Use.TABLES : n < 12 ? u < 0.2 ? Use.WAGONS : u < 0.35 ? Use.HAY : Use.NONE
                    : u < 0.52 ? Use.STALLS : u < 0.6 ? Use.POTS : u < 0.67 ? Use.TIMBER : u < 0.74 ? Use.HAY : u < 0.8 ? Use.CLOTH : u < 0.86 ? Use.WAGONS : u < 0.93 && n >= 30 ? Use.STAGE : Use.NONE;
        };
        if (given != null) want = given;
        int done = 0;
        boolean ax = Math.abs(Math.cos(q.along)) > 0.7;
        Direction al = ax ? Direction.EAST : Direction.SOUTH;
        long h = q.seed + 61;
        switch (want) {
            case STALLS -> {
                int most = Math.max(2, Math.min(3 + n / 8, q.area / 75));
                boolean rows = q.stage >= 3 && r.next() < 0.6 || q.kind == Plaza.Kind.LONG;
                Direction face = Direction.from2DDataValue((int) (r.next() * 4));
                int[] last = null;
                List<int[]> shade = shade();
                for (int e = 0; e < most; e++) {
                    Plot b = Plot.of(BuildingType.MARKET_STALL, (int) (r.next() * 2), rows ? face : Direction.from2DDataValue((int) (r.next() * 4)), 0);
                    int[] at = null;
                    // a row stands along one line
                    if (rows && last != null) for (int d = 1; d < 4 && at == null; d++) for (int sg = -1; sg <= 1 && at == null; sg += 2) {
                        boolean x = face.getAxis() == Direction.Axis.Z;
                        int gap = d + (sg > 0 ? last[2] : (x ? b.sizeX() : b.sizeZ()));
                        int[] c = {last[0] + (x ? sg * gap : 0), last[1] + (x ? 0 : sg * gap)};
                        if (g.fits(c[0], c[1], b.sizeX(), b.sizeZ(), 1)) at = c;
                    }
                    if (at == null) at = g.spot(b.sizeX(), b.sizeZ(), 1, 0.15, h + e);
                    if (at == null) break;
                    b.minX = at[0];
                    b.minZ = at[1];
                    b.gy = l.y(at[0], at[1]);
                    f.add(b);
                    for (int z = 0; z < b.sizeZ(); z++) for (int x = 0; x < b.sizeX(); x++) l.take(at[0] + x, at[1] + z);
                    last = new int[]{at[0], at[1], face.getAxis() == Direction.Axis.Z ? b.sizeX() : b.sizeZ()};
                    done++;
                    g.count();
                }
                for (int[] c : shade) l.taken[l.t.i(c[0], c[1])] = false;
            }
            case POTS, TIMBER, HAY, CLOTH, WAGONS -> {
                int most = Math.max(1, Math.min(4, q.area / 150));
                for (int e = 0; e < most; e++) {
                    boolean turn = r.next() < 0.5;
                    Direction d = turn ? al : al.getClockWise();
                    int len = want == Use.CLOTH ? 4 : 3, wide = want == Use.WAGONS ? 3 : want == Use.CLOTH ? 1 : 2, w = d == Direction.EAST ? len : wide, hh = d == Direction.EAST ? wide : len;
                    if (d == Direction.NORTH || d == Direction.WEST) d = d.getOpposite();
                    int[] at = g.spot(w, hh, 1, -0.1, h + 5 * e);
                    if (at == null) break;
                    Wares.lot(l, at[0], at[1], l.y(at[0], at[1]), w, hh, want, pal, SettlementIndex.mix(h, e, 2));
                    done++;
                    g.count();
                }
            }
            case TABLES -> {
                for (Plot b : f.plots) if (b.type == BuildingType.TAVERN || b.type == BuildingType.INN || b.type == BuildingType.HOTEL)
                    for (int e = 0; e < 4 && done < 4; e++) for (int k = 3; k < 6; k++) {
                        int x = b.wx(1 + e * 4, -k), z = b.wz(1 + e * 4, -k);
                        if (1 + e * 4 >= b.w || !q.in(x, z) || !g.fits(x - 1, z - 1, 3, 3, 1)) continue;
                        Wares.table(l, x, z, l.y(x, z), al, pal, q.stage >= 3, SettlementIndex.mix(h, e, 4));
                        g.count();
                        done++;
                        break;
                    }
            }
            case STAGE -> {
                Direction d = Direction.from2DDataValue((int) (r.next() * 4));
                boolean x = d.getAxis() == Direction.Axis.Z;
                int[] at = g.spot(x ? 5 : 4, x ? 4 : 5, 2, 0, h);
                if (at != null) {
                    int bx = x ? at[0] + 2 : d == Direction.EAST ? at[0] + 2 : at[0] + 1, bz = !x ? at[1] + 2 : d == Direction.SOUTH ? at[1] + 2 : at[1] + 1;
                    Decor.stage(l, bx, bz, l.y(bx, bz), d, pal, h);
                    done++;
                }
            }
            case WASHING -> {
                int len = 4 + (int) (r.next() * 3);
                int[] at = g.spot(ax ? len : 1, ax ? 1 : len, 1, -0.2, h);
                if (at != null) {
                    Decor.line(l, at[0], at[1], l.y(at[0], at[1]), al, len, pal, false, h);
                    done++;
                }
            }
            case GAME -> {
                boolean swing = q.kind == Plaza.Kind.GREEN || r.next() < 0.4;
                int[] at = swing ? g.spot(ax ? 5 : 1, ax ? 1 : 5, 1, -0.1, h) : g.spot(ax ? 7 : 3, ax ? 3 : 7, 1, 0, h);
                if (at != null) {
                    if (swing) Decor.swing(l, at[0] + (ax ? 2 : 0), at[1] + (ax ? 0 : 2), l.y(at[0], at[1]), al, pal);
                    else Wares.bowls(l, at[0], at[1], l.y(at[0], at[1]), ax ? 7 : 3, ax ? 3 : 7, pal, h);
                    done++;
                }
            }
            case PENS -> {
                int most = Math.max(2, Math.min(5, q.area / 130));
                for (int e = 0; e < most; e++) {
                    int w = 5 + (int) (r.next() * 3), hh = 4 + (int) (r.next() * 2);
                    int[] at = g.spot(ax ? w : hh, ax ? hh : w, 2, -0.15, h + 3 * e);
                    if (at == null) break;
                    Wares.pen(l, at[0], at[1], l.y(at[0], at[1]), ax ? w : hh, ax ? hh : w, pal, SettlementIndex.mix(h, e, 7));
                    done++;
                    g.count();
                }
                int[] at = g.spot(3, 2, 1, -0.2, h + 91);
                if (at != null) Wares.lot(l, at[0], at[1], l.y(at[0], at[1]), 3, 2, Use.HAY, pal, h);
                g.count();
                for (int e = 0; e < 2; e++) {
                    at = g.spot(ax ? 4 : 1, ax ? 1 : 4, 1, -0.3, h + 93 + e);
                    if (at != null) Things.hitching(l, at[0], at[1], l.y(at[0], at[1]), al, 4, pal);
                    g.count();
                }
            }
            default -> {
            }
        }
        g.count();
        return done > 0 ? want : Use.NONE;
    }

    // ================================================================================================ the edge

    /** Notice board and bell of the place stand on its main square, their backs to a wall. */
    private void board(Plaza.Row r) {
        if (n < 7) return;
        for (int e = 0; e < 2; e++) {
            if (e == 1 && (n < 14 || q.look[1].contains("BELL"))) return;
            double best = 1e9;
            int[] at = null;
            Direction face = null;
            for (int z = q.z0; z < q.z0 + q.h; z++)
                for (int x = q.x0; x < q.x0 + q.w; x++) {
                    if (q.rim(x, z) > 2 || !g.free(x, z)) continue;
                    for (Direction d : Direction.Plane.HORIZONTAL) {
                        Direction a = d.getClockWise();
                        boolean ok = !l.trunk(x, z);
                        for (int k = -1; k <= 1 && ok; k++) {
                            int bx = x + a.getStepX() * k, bz = z + a.getStepZ() * k;
                            ok = g.free(bx, bz) && l.lv[l.t.i(bx, bz)] == l.lv[l.t.i(x, z)] && l.walkable(bx + d.getStepX(), bz + d.getStepZ()) && !l.taken(bx + d.getStepX(), bz + d.getStepZ()) && !l.walkable(bx - 2 * d.getStepX(), bz - 2 * d.getStepZ());
                        }
                        if (!ok) continue;
                        double c = SettlementIndex.unit(SettlementIndex.mix(q.seed + e, x, z)) + 0.05 * Math.hypot(x - mx, z - mz);
                        if (c < best) {
                            best = c;
                            at = new int[]{x, z};
                            face = d;
                        }
                    }
                }
            if (at == null) return;
            if (e == 0) Things.noticeBoard(l, at[0], at[1], l.y(at[0], at[1]), face, pal, f.p.name);
            else Things.bell(l, at[0], at[1], l.y(at[0], at[1]), face, pal);
            g.count();
        }
    }

    /** Walks round the square just inside its sides: {x, z, side}, about a block apart. */
    private List<int[]> round(double in) {
        List<int[]> at = new ArrayList<>();
        int n = q.corners(), lx = Integer.MIN_VALUE, lz = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            double len = Math.hypot(q.xs[j] - q.xs[i], q.zs[j] - q.zs[i]), ux = (q.xs[j] - q.xs[i]) / len, uz = (q.zs[j] - q.zs[i]) / len;
            for (double a = 0.5; a < len; a += 0.5) {
                int x = (int) Math.floor(q.xs[i] + ux * a - uz * in), z = (int) Math.floor(q.zs[i] + uz * a + ux * in);
                if (x == lx && z == lz) continue;
                lx = x;
                lz = z;
                at.add(new int[]{x, z, i});
            }
        }
        return at;
    }

    /** The direction from a side into the square, along the block grid. */
    private Direction inside(int side) {
        int j = (side + 1) % q.corners();
        return Things.dir(Math.atan2(q.xs[j] - q.xs[side], -(q.zs[j] - q.zs[side])));
    }

    private boolean spare(int x, int z) {
        return g.fits(x, z, 1, 1, 0) && f.room(x, z, 2);
    }

    private Edge edge(Plaza.Row r) {
        double u = r.next();
        Edge want = q.kind == Plaza.Kind.ANIMALS ? Edge.NONE : q.stage < 2 ? u < 0.5 ? Edge.BENCHES : Edge.NONE
                : q.stage == 2 ? u < 0.5 ? Edge.BENCHES : u < 0.8 ? Edge.BEDS : Edge.BOLLARDS
                : u < 0.2 ? Edge.BOLLARDS : u < 0.42 ? Edge.BEDS : u < 0.62 ? Edge.BENCHES : u < 0.74 ? Edge.HEDGES : Edge.TREES;
        int done = 0, wait = 2;
        List<int[]> ring = round(want == Edge.BOLLARDS ? 3.4 : 0.6);
        for (int e = 0; e < ring.size(); e++) {
            int[] c = ring.get(e);
            if (wait-- > 0) continue;
            int x = c[0], z = c[1];
            Direction in = inside(c[2]), al = SettlementPlanner.positive(in.getClockWise());
            boolean two = g.free(x + al.getStepX(), z + al.getStepZ()) && l.lv[l.t.near(x, z)] == l.lv[l.t.near(x + al.getStepX(), z + al.getStepZ())];
            if (!g.free(x, z) || !spare(x, z)) continue;
            // nothing stands before an open side but what guards it
            boolean wall = !l.walkable(x - in.getStepX(), z - in.getStepZ());
            int y = l.y(x, z);
            long h = SettlementIndex.mix(q.seed, x, z);
            switch (want) {
                case BOLLARDS -> {
                    if (l.trunk(x, z)) continue;
                    Things.bollard(l, x, z, y, pal);
                    wait = 3;
                }
                case BEDS -> {   // bushes in the ground at the foot of the houses
                    if (!wall) continue;
                    Greens.bed(l, x, z, y, al, two ? 2 : 1, pal, f.p.tAnn, q.seed + (h & 1));
                    wait = 5 + (int) (r.next() * 5);
                }
                case BENCHES -> {
                    if (!two || !wall && !q.open[c[2]] || l.trunk(x, z) || l.trunk(x + al.getStepX(), z + al.getStepZ())) continue;
                    Things.bench(l, x, z, y, al, in, 2, pal, q.stage >= 4 && (q.seed & 8) == 0);
                    wait = 7 + (int) (r.next() * 5);
                }
                case HEDGES -> {   // a low clipped hedge in short runs, with gaps to walk through
                    if (!two || !wall && !q.open[c[2]]) continue;
                    Greens.Bush k = f.p.tAnn < 4 ? Greens.Bush.FIR : Greens.Bush.BOX;
                    Greens.bush(l, x, z, y, k, pal);
                    Greens.bush(l, x + al.getStepX(), z + al.getStepZ(), y, k, pal);
                    wait = e % 3 == 0 ? 6 : 3;
                }
                case TREES -> {
                    Things.Tree k = Things.treeOf(pal, false, SettlementIndex.unit(q.seed + 17));
                    int tx = x + in.getStepX() * 2, tz = z + in.getStepZ() * 2;
                    if (k == Things.Tree.NONE || !g.free(tx, tz) || !small(tx, tz, k, h)) continue;
                    wait = 5;
                }
                default -> {
                    return Edge.NONE;
                }
            }
            done++;
        }
        g.count();
        return done > 0 ? want : Edge.NONE;
    }

    /** Lamps so that no corner of it is dark: on posts beside the ways, stone pillars where there is money. */
    private void lights(Plaza.Row r) {
        if (q.stage == 0 && n < 8) return;
        int gap = q.stage >= 3 ? 11 : 13, style = lampStyle();
        List<int[]> had = new ArrayList<>();
        for (int e = 0; e < 2 + q.area / 90; e++) {
            int[] at = null;
            double best = gap;
            for (int z = q.z0; z < q.z0 + q.h; z++)
                for (int x = q.x0; x < q.x0 + q.w; x++) {
                    if (!g.free(x, z) || !spare(x, z)) continue;
                    double d = 14;
                    for (int[] o : had) d = Math.min(d, Math.hypot(o[0] - x, o[1] - z));
                    // beside a way, or near a wall
                    double v = d + (g.near[g.i(x, z)] <= 3 ? 1.6 : 0) + (q.rim(x, z) <= 1 ? 1.2 : 0) + 0.8 * SettlementIndex.unit(SettlementIndex.mix(q.seed + 3, x, z));
                    if (d < gap || v <= best || tree(x, z)) continue;
                    best = v;
                    at = new int[]{x, z};
                }
            if (at == null) break;
            had.add(at);
            Direction to = Things.dir(Math.atan2(mz - at[1], mx - at[0]));
            Things.lamp(l, at[0], at[1], l.y(at[0], at[1]), to, pal, style);
            g.count();
        }
    }

    private boolean tree(int x, int z) {
        for (Things.Planting p : l.trees) if (Math.abs(p.x() - x) < 4 && Math.abs(p.z() - z) < 4) return true;
        return false;
    }

    /** One sort of lamp to a square. */
    private int lampStyle() {
        double u = SettlementIndex.unit(SettlementIndex.mix(q.seed, 12, 1));
        return q.stage < 3 ? u < 0.6 ? 1 : 0 : q.stage == 3 ? u < 0.4 ? 1 : u < 0.7 ? 3 : 4 : u < 0.4 ? 4 : u < 0.72 ? 5 : u < 0.88 ? 3 : 2;
    }

    /** Gratings where the water of the square runs off. */
    private void drains(Plaza.Row r) {
        int want = 1 + q.area / 260;
        for (int e = 0; e < 30 && want > 0; e++) {
            int x = q.x0 + (int) (r.next() * q.w), z = q.z0 + (int) (r.next() * q.h);
            if (q.rim(x, z) < 1 || q.rim(x, z) > 3 || l.at(x, z) != Layout.SQUARE || l.taken(x, z) || l.stair[l.t.i(x, z)] != 0 || (l.lv[l.t.i(x, z)] & 1) != 0) continue;
            Wares.grating(l, x, z, l.y(x, z));
            want--;
        }
    }

    /** The wall between two levels: its stones, and a parapet above the drop. */
    private void walls() {
        if (q.rise == 0) return;
        for (int z = q.z0; z < q.z0 + q.h; z++)
            for (int x = q.x0; x < q.x0 + q.w; x++) {
                if (!q.in(x, z) || l.at(x, z) != Layout.WALL) continue;
                int top = l.lv[l.t.i(x, z)] + 1 >> 1, foot = top, drop = top;
                for (Direction d : Direction.Plane.HORIZONTAL) if (l.walkable(x + d.getStepX(), z + d.getStepZ())) drop = Math.min(drop, l.lv[l.t.i(x + d.getStepX(), z + d.getStepZ())] >> 1);
                foot = drop - 1;
                double damp = Stonework.damp(pal, 1, null, false, 99);
                for (int y = foot; y < top; y++) l.o.set(x, y, z, Stonework.block(pal, y == top - 1 ? Stonework.Use.DRESSED : Stonework.Use.RUBBLE, Stonework.Form.FULL, x, y, z, y - foot, damp, 0.5 - 0.4 * q.upkeep));
                l.o.set(x, top, z, q.stage >= 3 ? pal.dressedWall() : q.stage == 2 ? pal.rubbleWall() : pal.fence());
                l.take(x, z);
            }
    }

    // ================================================================================================ paving

    private void put(int x, int z, BlockState top, BlockState slab) {
        int i = l.t.i(x, z);
        byte up = l.stair[i];
        l.surface(x, z, top, slab, s(Blocks.DIRT));
        l.stair[i] = up;
    }

    private void sett(int x, int z) {
        put(x, z, st.sett(), st.settSlab());
    }

    private void other(int x, int z) {
        put(x, z, st.other(), st.otherSlab());
    }

    private void flag(int x, int z) {
        put(x, z, st.flag(), st.flagSlab());
    }

    private void drain(int x, int z) {
        put(x, z, st.drain(), st.drainSlab());
    }

    /** Lays the ground of the whole square; after everything else is known. */
    void lay() {
        Plaza.Row r = new Plaza.Row(q.seed + 303);
        int p = 5 + (int) (r.next() * 3), tone = (int) (r.next() * 3), rays = 8 + 4 * (int) (r.next() * 3);
        boolean flip = r.next() < 0.5, ax = Math.abs(Math.cos(q.along)) > 0.7;
        boolean[] flags = pave == Pave.COBBLES_FLAGS && q.kind != Plaza.Kind.GREEN ? flagged() : null;
        if (pave == Pave.COBBLES_FLAGS && q.kind != Plaza.Kind.GREEN && flags == null) q.look[0] = (pave = Pave.COBBLES_CROSS).name();
        for (int z = q.z0 - 3; z < q.z0 + q.h + 3; z++)   // (as far as reached() says)
            for (int x = q.x0 - 3; x < q.x0 + q.w + 3; x++) {
                if (l.at(x, z) != Layout.SQUARE || !q.in(x, z) && !near(x, z)) continue;
                int i = l.t.i(x, z), e = Math.max(0, q.rim(x, z)), way = q.in(x, z) ? g.near[g.i(x, z)] : 99;
                if (l.stair[i] != 0) {
                    put(x, z, q.stage >= 2 ? st.step() : pal.rubbleStairs(), null);
                    continue;
                }
                double v = Layout.noise(x, z, 6, q.seed), w = Layout.noise(x, z, 15, q.seed + 4), fine = SettlementIndex.unit(SettlementIndex.mix(q.seed, x, z));
                if (q.stage >= 3 && !q.in(x, z)) {   // what lies between its edge and the houses is plain, so that the edge frames the pattern
                    stones(x, z, v, fine);
                    wear(x, z, e, way, v, fine);
                    continue;
                }
                int dx = x - mx, dz = z - mz, m = Math.max(Math.abs(dx), Math.abs(dz));
                double d = Math.hypot(dx, dz);
                int u = ax ? dx : dz, c = ax ? dz : dx;
                switch (pave) {
                    case GRASS -> ground(x, z, way <= 1 ? 2 : way == 2 && v > 0.45 || d < 3.2 && monument != Monuments.Kind.NONE ? 1 : 0, v, fine);
                    case TRODDEN -> ground(x, z, way <= 2 || w > 0.36 ? 2 : w < 0.2 ? 0 : 1, v, fine);
                    case GRAVEL -> ground(x, z, way <= 2 || w > 0.34 ? 3 : v > 0.5 ? 2 : e < 2 && w < 0.24 ? 0 : 1, v, fine);
                    case GRAVEL_RING -> {
                        if (d < 3.4 && monument != Monuments.Kind.NONE) stones(x, z, v, fine);
                        else ground(x, z, v > 0.24 ? 3 : 1, v, fine);
                    }
                    case FIELD_WAYS -> {
                        if (way <= 1 || d < 3.6 && monument != Monuments.Kind.NONE) stones(x, z, v, fine);
                        else ground(x, z, q.kind == Plaza.Kind.GREEN ? 0 : way == 2 || v > 0.3 ? 3 : e < 2 ? 0 : 1, v, fine);
                    }
                    case FIELD_RING -> {
                        if (d < 6 || e < 2 || way <= 1 && v > 0.3) stones(x, z, v, fine);
                        else ground(x, z, v > 0.2 || q.stage >= 3 ? 3 : 1, v, fine);
                    }
                    case COBBLES -> {
                        if (e == 0) flag(x, z);
                        else if (e == 2) drain(x, z);
                        else stones(x, z, v, fine);
                    }
                    case COBBLES_CROSS -> {
                        if (e == 0) flag(x, z);
                        else if (c == 0 || u == 0 && Math.abs(c) < 40) drain(x, z);
                        else stones(x, z, v, fine);
                    }
                    case COBBLES_RUNS -> {
                        if (e == 0) flag(x, z);
                        else if (Math.floorMod(c, p + 2) == 0) drain(x, z);
                        else if ((Math.floorMod(c, p + 2) & 1) == 0 && fine < 0.8) other(x, z);
                        else stones(x, z, v, fine);
                    }
                    case COBBLES_FLAGS -> {
                        if (q.kind == Plaza.Kind.GREEN) {
                            if (way <= 1 || d < 3.6) {
                                if (way == 0 || m <= 2) flag(x, z);
                                else stones(x, z, v, fine);
                            } else ground(x, z, 0, v, fine);
                        } else if (flags[l.t.i(x, z)]) flag(x, z);
                        else stones(x, z, v, fine);
                    }
                    case BANDS -> {
                        int k = Math.floorMod(flip ? u : c, p + 1);
                        if (e == 0 || k == 0) flag(x, z);
                        else if (tone > 0 && (k == 1 || k == p)) other(x, z);
                        else if (tone == 2 && fine < 0.2) other(x, z);
                        else sett(x, z);
                    }
                    case LATTICE -> {
                        int kx = Math.floorMod(dx + (p + 1) / 2, p + 1), kz = Math.floorMod(dz + (p + 1) / 2, p + 1);
                        if (e == 0 || kx == 0 || kz == 0) flag(x, z);
                        else {
                            int ring = Math.max(Math.abs(2 * kx - p - 1), Math.abs(2 * kz - p - 1)) / 2;
                            if ((ring + tone & 1) == 0) other(x, z);
                            else sett(x, z);
                        }
                    }
                    case DIAGONAL -> {
                        int ka = Math.floorMod(dx + dz, p + 2), kb = Math.floorMod(dx - dz, p + 2);
                        if (e == 0 || e == 2 && tone == 0) flag(x, z);
                        else if (ka == 0 || kb == 0) drain(x, z);
                        else if ((Math.floorDiv(dx + dz, p + 2) + Math.floorDiv(dx - dz, p + 2) & 1) == 0) other(x, z);
                        else sett(x, z);
                    }
                    case FANS -> {
                        int R = p > 6 ? 5 : 4, row = Math.floorDiv(c, R - 1), best = 0;
                        // scales: the row in front lies over the one behind it
                        for (int o = 1; o >= 0; o--) {
                            int cy = (row + o) * (R - 1), off = (row + o & 1) == 0 ? 0 : R;
                            int mu = Math.floorDiv(u - off + R, 2 * R) * 2 * R + off;
                            double rr = Math.hypot(u - mu, c - cy + (R - 1));
                            if (rr < R + 0.4) best = (int) Math.floor(rr + 0.3);
                        }
                        if (e == 0) flag(x, z);
                        else if (best == R && tone < 2) drain(x, z);   // the rim of each scale, in the richest in the second stone
                        else if (best == R) flag(x, z);
                        else if ((best & 1) == 0) other(x, z);
                        else sett(x, z);
                    }
                    case FRAMES -> {
                        int k = Math.floorMod(e, p);
                        if (k == 0) flag(x, z);
                        else if (k == 1 && tone > 0 || k == p - 1 && tone > 1) drain(x, z);
                        else if ((Math.floorDiv(e, p) & 1) == 0) sett(x, z);
                        else other(x, z);
                    }
                    case CHECKER -> {
                        int k = tone == 0 ? 2 : 3;
                        if (e == 0) flag(x, z);
                        else if ((Math.floorDiv(dx, k) + Math.floorDiv(dz, k) & 1) == 0) other(x, z);
                        else if (tone == 2) flag(x, z);
                        else sett(x, z);
                    }
                    case HERRING -> {
                        if (e == 0) flag(x, z);
                        else if (Math.floorMod(u + Math.abs(Math.floorMod(c, 2 * p) - p), 4) < 2) other(x, z);
                        else sett(x, z);
                    }
                    case RAYS -> {
                        double a = Math.atan2(dz, dx) / (2 * Math.PI) * rays, off = Math.abs(a - Math.round(a)) * 2 * Math.PI / rays * d;
                        if (e == 0 || d < 4.4 || Math.abs(d - 9.5) < 0.6 || off < 0.55) flag(x, z);
                        else if ((Math.floorMod((int) Math.floor(a), 2) == 0) == (d < 9.5)) other(x, z);
                        else sett(x, z);
                    }
                    case RINGS -> {
                        int k = Math.floorMod((int) Math.round(d), p);
                        if (e == 0 || k == 0) flag(x, z);
                        else if (tone > 0 && k == p - 1) drain(x, z);
                        else if ((Math.floorDiv((int) Math.round(d), p) + tone & 1) == 0) sett(x, z);
                        else other(x, z);
                    }
                    case CARPET -> {
                        if (e == 0 || e == 4) flag(x, z);
                        else if (e == 5) drain(x, z);
                        else if (e < 4) {
                            if (Math.floorMod(dx + dz, 4) == 0) other(x, z);
                            else sett(x, z);
                        } else {
                            int kx = Math.floorMod(dx, 4), kz = Math.floorMod(dz, 4);
                            if (kx == 0 && kz == 0) drain(x, z);
                            else if (kx == 0 || kz == 0) sett(x, z);
                            else other(x, z);
                        }
                    }
                }
                wear(x, z, e, way, v, fine);
            }
        if (q.stage >= 2) hollows();
    }

    /** Flags on the ways people walk and round what stands in the middle, without holes in them; null where that would be most of the square. */
    private boolean[] flagged() {
        boolean[] on = new boolean[l.kind.length];
        int all = 0, n = 0;
        for (int z = q.z0; z < q.z0 + q.h; z++)
            for (int x = q.x0; x < q.x0 + q.w; x++) {
                if (l.at(x, z) != Layout.SQUARE || !q.in(x, z)) continue;
                all++;
                if (q.rim(x, z) <= 0 || g.near[g.i(x, z)] <= 1 || Math.hypot(x - mx, z - mz) < 3.5) on[l.t.i(x, z)] = true;
            }
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (int z = q.z0; z < q.z0 + q.h; z++)
            for (int x = q.x0; x < q.x0 + q.w; x++) {
                if (l.at(x, z) != Layout.SQUARE || !q.in(x, z)) continue;
                if (!on[l.t.i(x, z)] && seen.add(l.t.i(x, z))) {
                    List<int[]> part = new ArrayList<>(List.of(new int[]{x, z}));
                    for (int e = 0; e < part.size(); e++)
                        for (Direction d : Direction.Plane.HORIZONTAL) {
                            int nx = part.get(e)[0] + d.getStepX(), nz = part.get(e)[1] + d.getStepZ();
                            if (l.at(nx, nz) == Layout.SQUARE && q.in(nx, nz) && !on[l.t.i(nx, nz)] && seen.add(l.t.i(nx, nz))) part.add(new int[]{nx, nz});
                        }
                    if (part.size() < 24) for (int[] c : part) on[l.t.i(c[0], c[1])] = true;
                }
            }
        for (boolean b : on) if (b) n++;
        return n > 0.6 * all ? null : on;
    }

    /** Earth has no half blocks: on a half step it lies lower than the stones round it, and a few columns of it would be a pit. */
    private void hollows() {
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (int round = 0; round < 3; round++)
            for (int z = q.z0 - 3; z < q.z0 + q.h + 3; z++)
                for (int x = q.x0 - 3; x < q.x0 + q.w + 3; x++) {
                    if (!sunk(x, z)) continue;
                    int up = 0;
                    for (Direction d : Direction.Plane.HORIZONTAL) if (l.walkable(x + d.getStepX(), z + d.getStepZ()) && !sunk(x + d.getStepX(), z + d.getStepZ()) && l.lv[l.t.i(x + d.getStepX(), z + d.getStepZ())] >= l.lv[l.t.i(x, z)]) up++;
                    if (up >= 3) sett(x, z);
                    if (round < 2 || !sunk(x, z) || !seen.add(l.t.i(x, z))) continue;
                    List<int[]> part = new ArrayList<>(List.of(new int[]{x, z}));
                    for (int e = 0; e < part.size(); e++) for (Direction d : Direction.Plane.HORIZONTAL) {
                        int cx = part.get(e)[0] + d.getStepX(), cz = part.get(e)[1] + d.getStepZ();
                        if (sunk(cx, cz) && seen.add(l.t.i(cx, cz))) part.add(new int[]{cx, cz});
                    }
                    if (part.size() < 16) for (int[] c : part) sett(c[0], c[1]);
                }
    }

    private boolean sunk(int x, int z) {
        if (l.at(x, z) != Layout.SQUARE) return false;
        int i = l.t.i(x, z);
        return (l.lv[i] & 1) != 0 && l.stair[i] == 0 && Paving.cover(l.top[i], f.stones) == 1;
    }

    private boolean near(int x, int z) {
        for (Plaza o : f.plazas) if (o != q && o.in(x, z)) return false;
        return true;
    }

    /** Bare ground: 0 grass, 1 thin, 2 trodden, 3 gravel. */
    private void ground(int x, int z, int how, double v, double fine) {
        boolean dry = f.damp < 0.12;
        BlockState t = s(switch (how) {
            case 0 -> dry ? v > 0.5 || l.taken(x, z) ? Blocks.COARSE_DIRT : Blocks.DIRT_PATH : Blocks.GRASS_BLOCK;
            case 1 -> Blocks.COARSE_DIRT;
            case 2 -> l.taken(x, z) ? Blocks.COARSE_DIRT : Blocks.DIRT_PATH;   // under a fence or a stone it would not last
            default -> Blocks.GRAVEL;
        });
        put(x, z, t, null);
        if (how == 0 && !dry && q.stage < 3 && !l.taken(x, z) && (l.lv[l.t.i(x, z)] & 1) == 0 && fine < 0.16 && q.in(x, z) && g.near[g.i(x, z)] > 2) {
            l.o.soft(x, l.y(x, z), z, fine < 0.012 ? Things.flower(q.seed) : s(Blocks.SHORT_GRASS));
        }
    }

    /** Field stones: two sorts as they came, moss where it is damp. */
    private void stones(int x, int z, double v, double fine) {
        if (Paving.mixed(v, fine)) other(x, z);
        else sett(x, z);
    }

    /** What time and neglect do: moss in the joints, stones gone and gravel in their place, and in poor places grass at the foot of the walls. */
    private void wear(int x, int z, int e, int way, double v, double fine) {
        if (q.stage < 2) return;
        BlockState top = l.top[l.t.i(x, z)];
        if (top == null || top.is(Blocks.GRAVEL) || top.is(Blocks.GRASS_BLOCK) || top.is(Blocks.COARSE_DIRT) || top.is(Blocks.DIRT_PATH)) return;
        boolean rim = false;   // earth would show its side where the ground falls away
        for (Direction d : Direction.Plane.HORIZONTAL) rim |= l.walkable(x + d.getStepX(), z + d.getStepZ()) && l.lv[l.t.i(x + d.getStepX(), z + d.getStepZ())] < l.lv[l.t.i(x, z)];
        double bad = (1 - q.upkeep) * (1 - q.upkeep), quiet = way > 3 ? 1 : way > 1 ? 0.45 : 0.1, patch = Layout.noise(x, z, 5, q.seed + 9);
        if (st.mossy() != st.sett() && fine < f.damp * (e < 2 ? 0.3 : 0.05 + 0.5 * bad) * (patch > 0.5 ? 1.5 : 0.4)) put(x, z, st.mossy(), st.mossySlab());
        else if (rim || top == st.flag() || top == st.drain() && top != st.sett()) return;   // the bands are the best stones, and last
        else if (patch > 1 - 1.1 * bad * quiet && f.damp > 0.12) {
            if (way > 1 && f.wealth < 0.4 && corner(x, z)) put(x, z, s(Blocks.GRASS_BLOCK), null);
            else if (st.mossy() != st.sett() && fine < 0.45) put(x, z, st.mossy(), st.mossySlab());
            else if (fine > 0.9) put(x, z, s(Blocks.GRAVEL), null);
        } else if (patch < 0.42 * bad && v < 0.6) put(x, z, s(Blocks.GRAVEL), null);
    }

    /** Where nobody steps: right at a wall, a fence or a trunk, two blocks clear of all doors and of everything that is put up on the square. */
    private boolean corner(int x, int z) {
        boolean at = false;
        for (int dz = -2; dz <= 2; dz++)
            for (int dx = -2; dx <= 2; dx++) {
                int cx = x + dx, cz = z + dz;
                byte k = l.at(cx, cz);
                boolean by = Math.abs(dx) < 2 && Math.abs(dz) < 2, tree = l.trunk(cx, cz, 1);
                if (by && (tree || k == Layout.PLOT || k == Layout.WALL || k == Layout.FENCE)) at = true;
                if (k == Layout.THING || l.walkable(cx, cz) && l.taken(cx, cz) && !tree) return false;
            }
        if (!at) return false;
        if (thresholds == null) {
            thresholds = new java.util.ArrayList<>();
            for (Plot o : f.plots) if (!o.gone) for (int[] d : f.doorsOf(o)) thresholds.add(new int[]{o.wx(d[0], d[1]), o.wz(d[0], d[1])});
        }
        for (int[] d : thresholds) if (Math.max(Math.abs(d[0] - x), Math.abs(d[1] - z)) < 4) return false;
        return true;
    }

    private List<int[]> thresholds;
}
