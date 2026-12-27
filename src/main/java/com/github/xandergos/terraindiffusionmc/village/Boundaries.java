package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework.Form;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework.Use;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/**
 * What stands between one parcel and the next, and between a parcel and the street: courtyard walls, low walls, hedges
 * and fences. There is one boundary between two neighbours, on the ground of the one who was there first; the later one
 * joins on to it. A boundary runs along the edge of the parcel from house corner to house corner and closes, but for its
 * gate. How high it is follows from what it is for: about a block before a front garden, a block and a half round orchards,
 * vegetables and animals, two to three round a courtyard.
 */
final class Boundaries {
    /** NONE; pales; a clipped hedge; a dry wall of one block; one of a block and a half; a courtyard wall with a coping. */
    enum Kind { NONE, PALING, HEDGE, LOW, MID, COURT, BOARD }

    private static final int FRONT = 0, SIDE = 1, BACK = 2, GARDEN = 3;

    private final Layout l;
    private final Terrain t;
    private final List<Plot> plots;
    private final short[] parcel;
    /** The houses' own palette: a garden wall and the house behind it are of one stone. */
    private final Palette pal;
    private final Tradition tr;
    private final double wealth;
    private final boolean closed;
    private final long seed;
    private final double founded;
    private final Paving.Stones stones;
    private final boolean paved;
    /** 1 + the plot whose boundary stands on a column, its kind and class. */
    private final short[] wall;
    private final byte[] kind, cls;
    /** For tools: parcels, those without a way in from the street, columns of each kind. */
    int walled, shut;
    final int[] columns = new int[Kind.values().length];

    private final PlanGrowth g;

    Boundaries(PlanGrowth g) {
        this.g = g;
        this.l = g.l;
        this.t = g.t;
        this.plots = g.plots;
        this.parcel = g.parcel;
        this.pal = g.p.palette;
        this.tr = pal.tradition();
        this.wealth = g.wealth;
        this.closed = g.closed;
        this.seed = g.s.seed();
        this.founded = Math.max(8, g.founded());
        this.stones = g.stones;
        this.paved = g.paved;
        int n = t.w * t.h;
        wall = new short[n];
        kind = new byte[n];
        cls = new byte[n];
    }

    private double u(int salt, long what) {
        return SettlementIndex.unit(SettlementIndex.mix(seed ^ salt * 0x9E3779B97F4A7C15L, (int) what, (int) (what >>> 32)));
    }

    // ================================================================================================ which kind

    /** Kinds for the front, the sides, the back and a front garden of a plot. */
    private Kind[] kinds(Plot q) {
        // most of a place builds alike, some do not
        double u = u(1, q.seed) < 0.75 ? u(2, 0) : u(3, q.seed), v = u(4, q.seed);
        boolean farm = q.type.farm() || q.type == BuildingType.CROFT || q.type == BuildingType.FARMHOUSE, soft = pal.rock() == Province.SOFT_SEDIMENT && !pal.arid();
        Kind[] k = switch (tr) {
            case COAST -> u < 0.3 + 0.5 * wealth ? set(Kind.COURT, Kind.MID, Kind.MID, Kind.LOW) : set(Kind.MID, Kind.MID, Kind.MID, Kind.LOW);
            case INLAND -> u < 0.6 + 0.35 * wealth ? set(Kind.COURT, Kind.COURT, Kind.MID, Kind.LOW) : set(Kind.MID, Kind.MID, Kind.PALING, Kind.PALING);
            case DESERT -> set(Kind.COURT, Kind.COURT, Kind.COURT, Kind.LOW);
            case SAVANNA -> u < 0.5 ? set(Kind.MID, Kind.MID, Kind.MID, Kind.LOW) : set(Kind.PALING, Kind.HEDGE, Kind.HEDGE, Kind.PALING);
            case HIGHLAND -> set(Kind.MID, Kind.LOW, Kind.LOW, Kind.LOW);
            case WET_HILLS -> u < 0.5 ? set(Kind.LOW, Kind.HEDGE, Kind.HEDGE, Kind.LOW) : set(Kind.PALING, Kind.HEDGE, Kind.PALING, Kind.PALING);
            case STEPPE -> u < 0.3 ? set(Kind.MID, Kind.MID, Kind.NONE, Kind.PALING) : set(Kind.PALING, Kind.PALING, v < 0.4 ? Kind.NONE : Kind.PALING, Kind.PALING);
            case NORTH_COAST -> u < 0.6 ? set(Kind.LOW, Kind.LOW, v < 0.4 ? Kind.NONE : Kind.LOW, Kind.LOW) : set(Kind.PALING, Kind.PALING, Kind.NONE, Kind.PALING);
            case BOREAL -> set(Kind.PALING, Kind.PALING, v < 0.3 ? Kind.NONE : Kind.PALING, Kind.PALING);
            case TROPICS -> u < 0.6 ? set(Kind.HEDGE, Kind.HEDGE, Kind.HEDGE, Kind.HEDGE) : set(Kind.PALING, Kind.HEDGE, Kind.HEDGE, Kind.PALING);
        };
        for (int i = 0; i < 4; i++) {
            // clay lowlands have no field stone: brick walls for those who can pay, hedges for the rest
            if (soft && (k[i] == Kind.LOW || k[i] == Kind.MID || k[i] == Kind.COURT && wealth < 0.5)) k[i] = v < 0.6 ? Kind.HEDGE : Kind.PALING;
            // animals jump one block
            if (farm && i < GARDEN && (k[i] == Kind.LOW || k[i] == Kind.NONE)) k[i] = k[i] == Kind.LOW ? Kind.MID : Kind.PALING;
        }
        // open behind means open altogether: a fence along the street and nothing round the yard
        if (k[BACK] == Kind.NONE) k[SIDE] = Kind.NONE;
        // the poor of a crowded place put up nothing
        if (closed && !farm && wealth < 0.35 && v < 0.5) k[SIDE] = k[BACK] = Kind.NONE;
        return k;
    }

    private static Kind[] set(Kind front, Kind side, Kind back, Kind garden) {
        return new Kind[]{front, side, back, garden};
    }

    // ================================================================================================ where

    void run() {
        List<List<Integer>> of = new ArrayList<>();
        for (int i = 0; i < plots.size(); i++) of.add(new ArrayList<>());
        for (int i = 0; i < parcel.length; i++) if (parcel[i] > 0 && parcel[i] <= plots.size()) of.get(parcel[i] - 1).add(i);
        for (int i = 0; i < plots.size(); i++) if (!of.get(i).isEmpty()) lay(plots.get(i), i + 1, of.get(i));
        for (int i = 0; i < plots.size(); i++) if (!of.get(i).isEmpty()) gate(plots.get(i), i + 1, of.get(i));
        for (Way w : g.ways) for (int side = -1; side < 2; side += 2) between(w, side);
        for (int i = 0; i < wall.length; i++) if (wall[i] != 0) draw(i);
    }

    // ================================================================================================ between two houses of a row

    /** Gaps in the rows of the middle that got a wall, for tools. */
    int gaps;

    /**
     * In the middle of a town a gap between two houses is no open ground: a wall as high as a man goes from corner to
     * corner, in line with the front that stands further back, with a roofed way through into the court behind.
     */
    private void between(Way w, int side) {
        List<Way.Front> row = new ArrayList<>();
        for (Way.Front f : w.fronts) if (f.side == side && !f.plot.gone && g.inHeart(f.plot.midX(), f.plot.midZ(), g.count())) row.add(f);
        row.sort(java.util.Comparator.comparingDouble((Way.Front f) -> f.a0));
        for (int k = 0; k + 1 < row.size(); k++) {
            Way.Front f = row.get(k), o = row.get(k + 1);
            int sg = f.dir.getAxisDirection().getStep(), n = (o.before - f.after) * sg + 1;
            if (f.dir != o.dir || f.plot == o.plot || n < 1 || n > 10 || Math.abs(f.line - o.line) > 4) continue;
            boolean x = f.dir.getAxis() == Direction.Axis.X;
            int out = side * (x ? f.dir.getClockWise().getStepZ() : f.dir.getClockWise().getStepX()), line = out < 0 ? Math.min(f.line, o.line) : Math.max(f.line, o.line);
            int[] at = new int[n];
            boolean free = true;
            for (int e = 0; e < n && free; e++) {
                int a = f.after + sg * e, cx = x ? a : line, cz = x ? line : a;
                if (!(free = t.in(cx, cz) && t.in(cx - 2, cz - 2) && t.in(cx + 2, cz + 2))) break;
                int i = at[e] = t.i(cx, cz);
                byte q = l.kind[i];
                free = (q == Layout.NONE || q == Layout.YARD || q == Layout.GARDEN || q == Layout.KERB) && !l.taken[i] && !l.reserved[i] && wall[i] == 0 && t.wy[i] == Terrain.DRY && Math.abs(t.g[i] - t.g[at[0]]) <= 1;
            }
            if (!free) continue;
            boolean wood = tr == Tradition.BOREAL || tr == Tradition.NORTH_COAST || tr == Tradition.TROPICS;
            Kind kind = wood ? Kind.BOARD : Kind.COURT;
            int wide = n < 3 ? 0 : n < 6 ? 1 : 2, from = (n - wide) / 2, id = plots.indexOf(f.plot) + 1, y = Integer.MIN_VALUE;
            gaps++;
            for (int e = from; e < from + wide; e++) y = Math.max(y, t.g[at[e]]);
            for (int e = 0; e < n; e++) {
                int i = at[e], cx = t.x0 + i % t.w, cz = t.z0 + i / t.w;
                if (e >= from && e < from + wide) {
                    l.claim(cx, cz, Layout.KERB, 2 * y, 2000 + id);
                    path(cx, cz);
                    l.take(cx, cz);
                    for (int b = -2; b < 3; b++) l.take(x ? cx : cx + b, x ? cz + b : cz);
                    l.o.set(cx, y + 2, cz, pal.strippedLog().setValue(RotatedPillarBlock.AXIS, f.dir.getAxis()));
                } else if (wide > 0 && (e == from - 1 || e == from + wide)) {
                    columns[kind.ordinal()]++;
                    wall[i] = (short) id;
                    pier(kind, cx, cz, y, false);
                    wall[i] = 0;
                } else {
                    wall[i] = (short) id;
                    this.kind[i] = (byte) kind.ordinal();
                    cls[i] = (byte) FRONT;
                    continue;
                }
                roof(cx, y + 3, cz, x ? Direction.SOUTH : Direction.EAST);
            }
        }
    }

    private boolean house(int i, int id) {
        return l.kind[i] == Layout.PLOT && l.owner[i] == 999 + id;
    }

    private void lay(Plot q, int id, List<Integer> cells) {
        Kind[] k = kinds(q);
        int W = t.w;
        for (int i : cells) {
            byte g = l.kind[i];
            int x = i % W, z = i / W;
            if (g != Layout.YARD && g != Layout.GARDEN || l.taken[i] || x == 0 || z == 0 || x == W - 1 || z == t.h - 1) continue;
            int c = -1;
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int s = d.getStepX() + d.getStepZ() * W;
                if (!outside(i + s, id)) continue;
                boolean along = d.getAxis() != q.facing.getAxis();
                if (along && house(i - s, id)) continue;   // a passage of one column beside the house stays open
                boolean street = false;
                for (int e = 1; e < 5 && !street; e++) {
                    int j = t.near(t.x0 + x + d.getStepX() * e, t.z0 + z + d.getStepZ() * e);
                    if (l.kind[j] == Layout.PLOT || e > 1 && parcel[j] != 0) break;
                    street = Layout.walk(l.kind[j]);
                }
                int e = front(q, x + t.x0, z + t.z0) ? GARDEN : street || d == q.facing ? FRONT : d == q.facing.getOpposite() ? BACK : SIDE;
                if (c < 0 || e < c || e == GARDEN) c = e;
            }
            // the inner corner, so that nothing slips through where two pieces meet
            if (c < 0) for (int e = 0; e < 4 && c < 0; e++) {
                int sx = (e & 1) == 0 ? 1 : -1, sz = (e & 2) == 0 ? W : -W;
                if (outside(i + sx + sz, id) && !outside(i + sx, id) && !outside(i + sz, id) && parcel[i + sx] == id && parcel[i + sz] == id) c = SIDE;
            }
            if (c < 0 || k[c] == Kind.NONE) continue;
            wall[i] = (short) id;
            kind[i] = (byte) k[c].ordinal();
            cls[i] = (byte) c;
        }
        walled++;
    }

    /** Whether a column lies in the front garden, between the street and the house. */
    private static boolean front(Plot q, int x, int z) {
        return (x - q.wx(0, 0)) * q.facing.getStepX() + (z - q.wz(0, 0)) * q.facing.getStepZ() > 0;
    }

    /** Neither this parcel nor a building nor somebody's wall. */
    private boolean outside(int i, int id) {
        return parcel[i] != id && l.kind[i] != Layout.PLOT && wall[i] == 0;
    }

    // ================================================================================================ gates

    /**
     * One way in from the street, beside the house where that is possible: a roofed gate in a courtyard wall, an opening
     * between two piers elsewhere, a gate that shuts where animals are kept. Villagers open doors but no fence gates.
     */
    private void gate(Plot q, int id, List<Integer> cells) {
        Direction f = q.facing;
        int W = t.w, s = f.getStepX() + f.getStepZ() * W, a = f.getAxis() == Direction.Axis.Z ? 1 : W, best = -1, out = 0;
        double bs = 1e9;
        boolean any = false;
        for (int i : cells) {
            if (wall[i] != id) continue;
            any = true;
            if (cls[i] == GARDEN || wall[i - s] != 0 || parcel[i - s] != id || l.kind[i - s] == Layout.PLOT) continue;
            int e = 1;
            while (e < 6 && t.in(t.x0 + i % W + f.getStepX() * e, t.z0 + i / W + f.getStepZ() * e) && l.kind[i + s * e] == Layout.NONE && t.wy[i + s * e] == Terrain.DRY && !l.reserved[i + s * e]) e++;
            if (e == 6 || !Layout.walk(l.kind[i + s * e]) || Math.abs(t.g[i] - (l.lv[i + s * e] >> 1)) > e + 1) continue;
            int x = t.x0 + i % W, z = t.z0 + i / W;
            double c = Math.hypot(x + 0.5 - q.midX(), z + 0.5 - q.midZ()) + e + (wall[i - a] == id && wall[i + a] == id ? 0 : 4);
            if (c < bs) {
                bs = c;
                best = i;
                out = e;
            }
        }
        if (!any) return;
        if (best < 0) {
            shut++;
            return;
        }
        Kind k = Kind.values()[kind[best]];
        boolean farm = q.type.farm(), pen = farm || q.type == BuildingType.CROFT;
        // two columns wide for carts and where nothing stands beside it
        int two = wall[best + a] == id && (farm || k != Kind.COURT) ? a : wall[best - a] == id && (farm || k != Kind.COURT) ? -a : 0;
        int y = two == 0 ? t.g[best] : Math.max(t.g[best], t.g[best + two]);
        for (int i = best, n = 0; n < (two == 0 ? 1 : 2); n++, i += two) {
            wall[i] = 0;
            int x = t.x0 + i % W, z = t.z0 + i / W;
            l.claim(x, z, Layout.KERB, 2 * y, 2000 + id);
            path(x, z);
            for (int e = 1; e < out; e++) {
                int px = x + f.getStepX() * e, pz = z + f.getStepZ() * e;
                l.claim(px, pz, Layout.KERB, 2 * t.ground(px, pz), 2000 + id);
                path(px, pz);
            }
            l.take(x, z);
            for (int e = 1; e < 3; e++) l.take(x - f.getStepX() * e, z - f.getStepZ() * e);
            if (k == Kind.COURT) {
                BlockState door = pal.door().setValue(DoorBlock.FACING, f.getOpposite());
                l.o.set(x, y, z, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
                l.o.set(x, y + 1, z, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
                l.o.set(x, y + 2, z, pal.strippedLog().setValue(RotatedPillarBlock.AXIS, f.getClockWise().getAxis()));
            } else if (pen) l.o.set(x, y, z, Things.b(pal.wood() + "_fence_gate").setValue(FenceGateBlock.FACING, f));
        }
        // a pier or post on either side
        int lo = two < 0 ? best + two : best, hi = two > 0 ? best + two : best;
        for (int e = 0; e < 2; e++) {
            int i = e == 0 ? lo - a : hi + a, x = t.x0 + i % W, z = t.z0 + i / W;
            boolean mine = wall[i] == id;
            if (mine) {
                wall[i] = 0;
                columns[k.ordinal()]++;
                pier(k, x, z, y, farm && two != 0);
            }
            if (k == Kind.COURT && mine) roof(x, y + 3, z, f);
        }
        if (k == Kind.COURT) for (int i = lo; i <= hi; i += a) roof(t.x0 + i % W, y + 3, t.z0 + i / W, f);
    }

    private void path(int x, int z) {
        if (paved) l.surface(x, z, stones.flag(), stones.flagSlab(), Things.s(Blocks.DIRT));
        else l.surface(x, z, Things.s(Blocks.DIRT_PATH), null, Things.s(Blocks.DIRT));
    }

    private void roof(int x, int y, int z, Direction f) {
        l.o.set(x, y, z, pal.roofPlanks());
        l.o.set(x, y + 1, z, pal.roofSlab());
        for (Direction d : new Direction[]{f, f.getOpposite()}) {
            int cx = x + d.getStepX(), cz = z + d.getStepZ(), i = t.near(cx, cz);
            if (Layout.walk(l.kind[i]) && 2 * y - l.lv[i] < 5) continue;   // the street lies higher than the yard: no eaves at head height
            l.o.soft(cx, y, cz, pal.roofStairs().setValue(StairBlock.FACING, d.getOpposite()));
        }
    }

    /** The end of a boundary at a gate. */
    private void pier(Kind k, int x, int z, int y, boolean yard) {
        int g = Math.min(y, foot(x, z));
        claim(x, z);
        if (k == Kind.PALING || k == Kind.HEDGE) {
            for (int q = g; q < y; q++) l.o.set(x, q, z, stone(Use.RUBBLE, Form.FULL, x, q, z, 0));
            // a heavy post for a yard gate that carts go through, else one no thicker than the pales
            l.o.set(x, y, z, yard ? pal.strippedLog() : pal.fence());
            l.o.set(x, y + 1, z, pal.fence());
            return;
        }
        if (k == Kind.BOARD) {
            for (int q = g; q < y; q++) l.o.set(x, q, z, stone(Use.RUBBLE, Form.FULL, x, q, z, 0));
            for (int q = y; q < y + 3; q++) l.o.set(x, q, z, pal.strippedLog());
            return;
        }
        int h = k == Kind.COURT ? 3 : 2;
        for (int q = g; q < y + h; q++) l.o.set(x, q, z, stone(Use.DRESSED, Form.FULL, x, q, z, q - y));
        if (k != Kind.COURT) l.o.set(x, y + h, z, stone(Use.DRESSED, Form.SLAB, x, y + h, z, h));
    }

    // ================================================================================================ how

    private BlockState stone(Use use, Form form, int x, int y, int z, int above) {
        int i = t.near(x, z), id = wall[i] != 0 ? wall[i] : parcel[i];
        double age = id > 0 && id <= plots.size() ? 1 - 0.8 * Math.min(1, plots.get(id - 1).age / (1.25 * founded)) : 0.5;
        double damp = Stonework.damp(pal, above, null, false, t.waterDistance()[i] / 2) * (0.12 + 0.88 * age);
        return Stonework.block(pal, use == Use.RUBBLE && pal.arid() ? Use.BRICK : use, form, x, y, z, above, damp, Stonework.wear(age, wealth, above <= 0));
    }

    /** The lowest ground a wall at a column has to reach down to. */
    private int foot(int x, int z) {
        int g = Integer.MAX_VALUE;
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++) {
                int i = t.near(x + dx, z + dz);
                g = Math.min(g, l.kind[i] != Layout.NONE && l.fill[i] != null ? Math.min(l.lv[i] >> 1, t.g[i]) : t.g[i]);
            }
        return g - 1;
    }

    private void claim(int x, int z) {
        int i = t.i(x, z);
        l.kind[i] = Layout.WALL;
        l.fill[i] = null;
        l.taken[i] = true;
    }

    /** The middle of the ground levels along the boundary near a column, so that a wall steps seldom and not with every tuft. */
    private int base(int i) {
        int x = i % t.w, z = i / t.w, n = 0;
        int[] g = new int[49];
        for (int dz = -3; dz <= 3; dz++)
            for (int dx = -3; dx <= 3; dx++) {
                int cx = x + dx, cz = z + dz;
                if (cx < 0 || cz < 0 || cx >= t.w || cz >= t.h || wall[cz * t.w + cx] != wall[i]) continue;
                g[n++] = t.g[cz * t.w + cx];
            }
        java.util.Arrays.sort(g, 0, n);
        return Math.max(t.g[i] - 1, Math.min(t.g[i] + 1, g[n / 2]));
    }

    private void draw(int i) {
        int x = t.x0 + i % t.w, z = t.z0 + i / t.w, y = base(i), g = foot(x, z);
        Kind k = Kind.values()[kind[i]];
        columns[k.ordinal()]++;
        claim(x, z);
        boolean ew = wall[i - 1] != 0 || wall[i + 1] != 0, ns = wall[i - t.w] != 0 || wall[i + t.w] != 0;
        int links = 0;
        for (int e : new int[]{1, -1, t.w, -t.w}) if (wall[i + e] != 0 || l.kind[i + e] == Layout.PLOT || l.kind[i + e] == Layout.WALL) links++;
        // posts at the ends and at the corners towards the street
        boolean corner = links < 2 || ew && ns && links == 2 && cls[i] == FRONT || ew && ns && Math.floorMod(x + z, 3) == 0;
        switch (k) {
            case PALING -> {
                for (int q = g; q < Math.max(y, t.g[i]); q++) if (q < t.g[i] - 1 || q >= t.g[i]) l.o.set(x, q, z, stone(Use.RUBBLE, Form.FULL, x, q, z, 0));
                l.o.set(x, Math.max(y, t.g[i]), z, pal.fence());
            }
            case HEDGE -> {
                BlockState leaf = pal.leaves().setValue(LeavesBlock.PERSISTENT, true);
                double n = Layout.noise(x, z, 4, seed + 5);
                int from = t.g[i], h = n < 0.25 ? 1 : 2;
                for (int q = 0; q < h; q++) l.o.set(x, from + q, z, leaf);
                // now and then a tree was left to grow in it
                if (cls[i] != FRONT && Math.floorMod(SettlementIndex.mix(seed, x, z), 19L) == 0 && room(i, 4))
                    Things.tree(l, x, z, from, Things.treeOf(pal, false, SettlementIndex.unit(SettlementIndex.mix(seed + 3, x, z))), Things.ageOf(0, SettlementIndex.mix(seed + 4, x, z)), Things.Use.HEDGE, SettlementIndex.mix(seed + 4, x, z));
            }
            case LOW -> {
                int from = Math.max(y, t.g[i]);
                for (int q = g; q < from; q++) l.o.set(x, q, z, stone(Use.RUBBLE, Form.FULL, x, q, z, 0));
                l.o.set(x, from, z, corner ? stone(Use.DRESSED, Form.FULL, x, from, z, 0) : stone(Use.RUBBLE, tr == Tradition.HIGHLAND ? Form.FULL : Form.WALL, x, from, z, 0));
                if (corner) l.o.set(x, from + 1, z, stone(Use.DRESSED, Form.SLAB, x, from + 1, z, 1));
                else if (tr == Tradition.HIGHLAND && Layout.noise(x, z, 3, seed + 9) < 0.6) l.o.set(x, from + 1, z, stone(Use.RUBBLE, Form.SLAB, x, from + 1, z, 1));
            }
            case MID -> {
                int from = Math.max(y, t.g[i]);
                for (int q = g; q <= from; q++) l.o.set(x, q, z, stone(corner ? Use.DRESSED : Use.RUBBLE, Form.FULL, x, q, z, q - t.g[i]));
                l.o.set(x, from + 1, z, corner ? stone(Use.DRESSED, Form.FULL, x, from + 1, z, 1) : stone(Use.RUBBLE, Form.SLAB, x, from + 1, z, 1));
                if (corner) l.o.set(x, from + 2, z, stone(Use.DRESSED, Form.SLAB, x, from + 2, z, 2));
            }
            case COURT -> {
                int h = tr == Tradition.DESERT ? 3 : 2;
                for (int q = g; q < y + h; q++) l.o.set(x, q, z, stone(corner ? Use.DRESSED : Use.RUBBLE, Form.FULL, x, q, z, q - t.g[i]));
                BlockState top = tr == Tradition.DESERT ? stone(Use.RUBBLE, Form.SLAB, x, y + h, z, h) : Stonework.coping(pal, x, y + h, z, Stonework.damp(pal, 2, null, false, 99) * 0.7, 0.2);
                l.o.set(x, y + h, z, top);
            }
            case BOARD -> {
                int from = Math.max(y, t.g[i]);
                for (int q = g; q < from; q++) l.o.set(x, q, z, stone(Use.RUBBLE, Form.FULL, x, q, z, 0));
                for (int q = from; q < from + 2; q++) l.o.set(x, q, z, corner ? pal.strippedLog() : pal.planks());
                l.o.set(x, from + 2, z, pal.roofSlab());
            }
            default -> {
            }
        }
        growth(i, x, z, k, y);
    }

    /** Whether no building stands within {@code r} columns. */
    private boolean room(int i, int r) {
        int x = i % t.w, z = i / t.w;
        for (int cz = Math.max(0, z - r); cz <= Math.min(t.h - 1, z + r); cz++)
            for (int cx = Math.max(0, x - r); cx <= Math.min(t.w - 1, x + r); cx++) if (l.kind[cz * t.w + cx] == Layout.PLOT || Layout.walk(l.kind[cz * t.w + cx])) return false;
        return true;
    }

    /** Grass and nettles at the foot, ivy on old walls on the shady side. */
    private void growth(int i, int x, int z, Kind k, int y) {
        double wet = pal.wet();
        for (Direction d : Direction.Plane.HORIZONTAL) {
            int j = i + d.getStepX() + d.getStepZ() * t.w, ax = x + d.getStepX(), az = z + d.getStepZ();
            byte g = l.kind[j];
            if (g != Layout.NONE && g != Layout.YARD || wall[j] != 0 || l.taken[j] || t.wy[j] != Terrain.DRY) continue;
            double n = SettlementIndex.unit(SettlementIndex.mix(seed + 77, ax, az));
            boolean shade = d == (pal.south() ? Direction.SOUTH : Direction.NORTH);
            if (k == Kind.COURT && shade && wet > 0.45 && Layout.noise(x, z, 5, seed + 31) < 0.45 * wet && t.g[j] <= y) {
                for (int q = Math.max(t.g[j], y); q < y + 2; q++) l.o.soft(ax, q, az, Blocks.VINE.defaultBlockState().setValue(VineBlock.getPropertyForFace(d.getOpposite()), true));
                continue;
            }
            if (k != Kind.HEDGE && l.fill[j] == null && n < 0.05 + 0.3 * wet) l.o.soft(ax, t.g[j], az, n < 0.08 * wet && shade ? Blocks.FERN.defaultBlockState() : Blocks.SHORT_GRASS.defaultBlockState());
        }
    }
}
