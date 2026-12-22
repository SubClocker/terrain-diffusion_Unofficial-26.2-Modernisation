package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework.Form;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework.Use;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import com.github.xandergos.terraindiffusionmc.worldgen.TDSurfaceRules;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The land round a village, worked out for one chunk at a time from the plan and the chunk's own ground.
 *
 * <p>Next to the houses lie paddocks, orchards and hay meadows. Along the roads that were there from the beginning the
 * land is cut into long strips that run away from the road, a few to one holder. Beyond them lie furlongs: blocks of
 * parallel strips, each block turned its own way, along the contour where the ground slopes, small near the village and
 * larger further out; at the rim the fields give way to scrub. Ploughland lies open, with a grass balk between strips.
 * Pasture and orchards are enclosed, each with a gate; in stony country everything is walled with what the plough turned
 * up. Hillsides of the terraced traditions are stepped instead.
 *
 * <p>None of it depends on how far the village has grown, only on its founding: later houses take fields, they do not move them.
 */
final class Fields {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private enum Of { ARABLE, PASTURE, MEADOW, ORCHARD, FALLOW, WILD }

    /**
     * A field: a rectangle in the frame it was laid out in. Frame 0 is the land's own net, turned with the slope and
     * slightly bent; the others belong to the old roads, along the road and away from it.
     */
    private static final class Field {
        long id;
        int frame, strips, way, side;
        double u0, u1, v0, v1;
        /** Strips run along u, or along v. */
        boolean along;
        Of of;
        /** A remainder between the houses: open ground of the village, neither ploughed nor walled. */
        boolean common;
    }

    private static final Field NONE = new Field();

    private final SettlementPlan p;
    private final BlockSink sink;
    private final int x0, z0;
    private final long seed;
    private final boolean stony;
    /** For the chunk's columns and one more row all round: the field and the place in it. */
    private static final int N = 18;
    private final Field[] at = new Field[N * N];
    private final double[] us = new double[N * N + 1], vs = new double[N * N + 1];
    private final RoadTile roads;
    private final int shift;

    private Fields(SettlementPlan p, BlockSink sink, int x0, int z0, RoadTile roads, int shift) {
        this.p = p;
        this.sink = sink;
        this.x0 = x0;
        this.z0 = z0;
        this.roads = roads;
        this.shift = shift;
        this.seed = p.settlement.seed();
        Tradition t = p.palette.tradition();
        this.stony = p.boundaryStyle == 2 && (t == Tradition.HIGHLAND || t == Tradition.INLAND || t == Tradition.COAST || t == Tradition.DESERT);
    }

    static void draw(SettlementPlan p, BlockSink sink, int x0, int z0, RoadTile roads, int shift) {
        double far = Math.hypot(x0 + 8 - p.centreX, z0 + 8 - p.centreZ);
        if (far > p.radius * 1.13 + 12) return;
        Fields f = new Fields(p, sink, x0, z0, roads, shift);
        f.layOut();
        for (int z = 0; z < 16; z++)
            for (int x = 0; x < 16; x++) {
                int i = (z + 1) * N + x + 1;
                if (f.at[i] != NONE && sink.writable(x0 + x, z0 + z)) f.column(x0 + x, z0 + z, i);
            }
    }

    // ================================================================================================ layout

    /** A piece of an old road. */
    private record Piece(double ax, double az, double bx, double bz, double along, int way, boolean open, boolean shut, double far) {
    }

    private List<Piece> near;
    private final Map<Long, Field> known = new HashMap<>();
    /** Direction of the net and the village's middle in it. */
    private double cos, sin, cu, cv;

    private static List<Piece> roadsNear(SettlementPlan p, double cx, double cz, double reach) {
        List<Piece> near = new ArrayList<>();
        double best = 1e9;
        for (int w = 0; w < p.streets.size(); w++) {
            SettlementPlan.Street s = p.streets.get(w);
            if (s.age() != 0 || s.rank() != 0) continue;
            double along = 0;
            int n = s.xs().length - 1;
            for (int i = 1; i <= n; i++) {
                double len = Math.hypot(s.xs()[i] - s.xs()[i - 1], s.zs()[i] - s.zs()[i - 1]), d = segment(cx, cz, s.xs()[i - 1], s.zs()[i - 1], s.xs()[i], s.zs()[i])[0];
                if (d < 100 + reach) {
                    near.add(new Piece(s.xs()[i - 1], s.zs()[i - 1], s.xs()[i], s.zs()[i], along, w, i == 1, i == n, d));
                    best = Math.min(best, d);
                }
                along += len;
            }
            // the road runs on beyond the plan, about as it left it
            if (s.link() == 0 || n < 9) continue;
            boolean first = Math.hypot(s.xs()[0] - p.centreX, s.zs()[0] - p.centreZ) > Math.hypot(s.xs()[n] - p.centreX, s.zs()[n] - p.centreZ);
            int e = first ? 0 : n, i = first ? 8 : n - 8;
            double dx = s.xs()[e] - s.xs()[i], dz = s.zs()[e] - s.zs()[i], q = p.radius / Math.max(1e-6, Math.hypot(dx, dz)), fx = s.xs()[e] + dx * q, fz = s.zs()[e] + dz * q;
            double d = segment(cx, cz, s.xs()[e], s.zs()[e], fx, fz)[0];
            if (d >= 100 + reach) continue;
            near.add(first ? new Piece(fx, fz, s.xs()[e], s.zs()[e], -Math.hypot(dx, dz) * q, w, true, false, d) : new Piece(s.xs()[e], s.zs()[e], fx, fz, along, w, false, true, d));
            best = Math.min(best, d);
        }
        double most = best + 2 * reach + 4;
        near.removeIf(q -> q.far > most);
        return near;
    }

    private void layOut() {
        near = roadsNear(p, x0 + 8, z0 + 8, 12);
        double a = p.fieldAngle;
        cos = Math.cos(a);
        sin = Math.sin(a);
        cu = p.centreX * cos + p.centreZ * sin;
        cv = p.centreZ * cos - p.centreX * sin;
        for (int z = 0; z < N; z++)
            for (int x = 0; x < N; x++) {
                int wx = x0 + x - 1, wz = z0 + z - 1, i = z * N + x;
                at[i] = p.inFarmland(wx, wz) && (roads == null || !roads.near(wx + shift, wz, 2)) ? field(wx + 0.5, wz + 0.5, i, near) : NONE;
            }
        for (Field q : List.copyOf(known.values())) if (q.of != Of.WILD && p.leftovers.computeIfAbsent(q.id, k -> small(q))) q.of = Of.WILD;
    }

    /** {distance to a piece of road, share along it, side}. */
    private static double[] segment(double x, double z, double ax, double az, double bx, double bz) {
        double dx = bx - ax, dz = bz - az, q = dx * dx + dz * dz, u = q < 1e-9 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (z - az) * dz) / q));
        double ex = x - ax - u * dx, ez = z - az - u * dz;
        return new double[]{Math.hypot(ex, ez), u, dx * ez - dz * ex > 0 ? 1 : -1};
    }

    private Field field(double x, double z, int i, List<Piece> near) {
        // strips along the old roads
        double bd = 1e9, bu = 0;
        int side = 1;
        Piece b = null;
        for (Piece q : near) {
            double[] g = segment(x, z, q.ax, q.az, q.bx, q.bz);
            if (g[0] >= bd) continue;
            bd = g[0];
            bu = g[1];
            side = (int) g[2];
            b = q;
        }
        if (b != null && bd < 80 && !(b.open && bu <= 0) && !(b.shut && bu >= 1)) {
            double s = b.along + bu * Math.hypot(b.bx - b.ax, b.bz - b.az);
            long h = SettlementIndex.mix(seed + 31, b.way, side);
            double w = 24 + 12 * SettlementIndex.unit(h);
            int g = (int) Math.floor(s / w);
            if (s < edge(h, g, w)) g--;
            else if (s >= edge(h, g + 1, w)) g++;
            double deep = 40 + 34 * SettlementIndex.unit(SettlementIndex.mix(h, Math.floorDiv(g, 3), 3));
            if (bd < deep) {
                int gg = g, bw = b.way, bsd = side;
                Field f = known.computeIfAbsent(SettlementIndex.mix(h, g, 11) | 1, id -> {
                    Field n = new Field();
                    n.id = id;
                    n.frame = 1 + (int) (h & 0x3FFFFFFF);
                    n.u0 = edge(h, gg, w);
                    n.u1 = edge(h, gg + 1, w);
                    n.v0 = 0;
                    n.v1 = deep;
                    n.way = bw;
                    n.side = bsd;
                    n.along = false;
                    n.strips = Math.max(1, (int) Math.round((n.u1 - n.u0) / 9));
                    n.of = use(id, 0.3, p.coreRadius);
                    return n;
                });
                us[i] = s;
                vs[i] = bd;
                return f;
            }
        }
        // the net: blocks shifted against each other from row to row, cut in two again and again, less often further out
        double bx = x + 26 * (Layout.noise(x, z, 73, seed + 91) - 0.5), bz = z + 26 * (Layout.noise(x, z, 73, seed + 92) - 0.5);
        double u = bx * cos + bz * sin, v = bz * cos - bx * sin, B = 92;
        us[i] = u;
        vs[i] = v;
        int r = (int) Math.floor(v / B);
        double off = B * SettlementIndex.unit(SettlementIndex.mix(seed, r, 71));
        int c = (int) Math.floor((u + off) / B);
        double u0 = c * B - off, u1 = u0 + B, v0 = r * B, v1 = v0 + B;
        long h = SettlementIndex.mix(seed + 5, c, r);
        for (int q = 0; q < 5; q++) {
            double du = u1 - u0, dv = v1 - v0, out = out(Math.hypot((u0 + u1) / 2 - cu, (v0 + v1) / 2 - cv)), k = SettlementIndex.unit(SettlementIndex.mix(h, q, 1));
            if (Math.max(du, dv) < 30 + 40 * out || du * dv < 500 + 1900 * out && k < 0.5) break;
            double m = 0.36 + 0.28 * SettlementIndex.unit(SettlementIndex.mix(h, q, 2));
            boolean cutU = du > dv * 1.25 || dv <= du * 1.25 && k < 0.5, low;
            if (cutU) {
                double e = u0 + m * du;
                low = u < e;
                if (low) u1 = e;
                else u0 = e;
            } else {
                double e = v0 + m * dv;
                low = v < e;
                if (low) v1 = e;
                else v0 = e;
            }
            h = SettlementIndex.mix(h, low ? 3 : 4, q);
        }
        double fu0 = u0, fu1 = u1, fv0 = v0, fv1 = v1;
        return known.computeIfAbsent(h | 1, id -> {
            Field n = new Field();
            n.id = id;
            n.u0 = fu0;
            n.u1 = fu1;
            n.v0 = fv0;
            n.v1 = fv1;
            double du = fu1 - fu0, dv = fv1 - fv0, dist = Math.hypot((fu0 + fu1) / 2 - cu, (fv0 + fv1) / 2 - cv);
            // long strips; on a slope always along it
            n.along = p.fieldSlope || du > dv * 1.15 || dv <= du * 1.15 && (id & 2) != 0;
            n.strips = Math.max(1, (int) Math.round((n.along ? dv : du) / (5.5 + 3 * SettlementIndex.unit(id >>> 29))));
            n.of = dist + Math.max(du, dv) * 0.3 > p.radius ? Of.WILD : use(id, out(dist), dist);
            double mu = (fu0 + fu1) / 2, mv = (fv0 + fv1) / 2;
            n.common = dist < p.coreRadius * 1.3 && p.builtNear((int) Math.floor(mu * cos - mv * sin), (int) Math.floor(mu * sin + mv * cos), 11);
            if (n.common && n.of != Of.ORCHARD) n.of = Of.MEADOW;
            return n;
        });
    }

    /** Whether less than about a hundred columns of a field are left between roads, houses and its neighbours. */
    private boolean small(Field f) {
        int n = 0;
        List<Piece> by = null;
        for (double v = f.v0 + 1.5; v < f.v1; v += 3)
            for (double u = f.u0 + 1.5; u < f.u1; u += 3) {
                double[] w = f.frame == 0 ? net(u, v) : beside(f.way, f.side, u, v);
                if (w == null) continue;
                if (by == null) by = roadsNear(p, w[0], w[1], 60);
                if (!p.inFarmland((int) Math.floor(w[0]), (int) Math.floor(w[1])) || field(w[0], w[1], N * N, by) != f) continue;
                // the narrow ends of a wedge do not count
                boolean wide = true;
                for (int e = 0; e < 4 && wide; e++) wide = field(w[0] + (e == 0 ? 3.5 : e == 1 ? -3.5 : 0), w[1] + (e == 2 ? 3.5 : e == 3 ? -3.5 : 0), N * N, by) == f;
                if (wide && ++n > 7) return false;
            }
        return true;
    }

    /** The place in the world of a point of the net. */
    private double[] net(double u, double v) {
        double bx = u * cos - v * sin, bz = u * sin + v * cos, x = bx, z = bz;
        for (int k = 0; k < 4; k++) {
            double nx = bx - 26 * (Layout.noise(x, z, 73, seed + 91) - 0.5);
            z = bz - 26 * (Layout.noise(x, z, 73, seed + 92) - 0.5);
            x = nx;
        }
        return new double[]{x, z};
    }

    /** The place in the world of a point beside a road: how far along and how far off. */
    private double[] beside(int way, int side, double along, double off) {
        SettlementPlan.Street s = p.streets.get(way);
        int n = s.xs().length - 1;
        double a = 0, ax = s.xs()[0], az = s.zs()[0], dx = s.xs()[Math.min(n, 8)] - ax, dz = s.zs()[Math.min(n, 8)] - az, len = Math.hypot(dx, dz), t = along;
        for (int i = 1; i <= n && along > 0; i++) {
            double ex = s.xs()[i] - s.xs()[i - 1], ez = s.zs()[i] - s.zs()[i - 1], l = Math.hypot(ex, ez);
            ax = s.xs()[i - 1];
            az = s.zs()[i - 1];
            if (i == n) {
                dx = s.xs()[n] - s.xs()[Math.max(0, n - 8)];
                dz = s.zs()[n] - s.zs()[Math.max(0, n - 8)];
            } else {
                dx = ex;
                dz = ez;
            }
            len = Math.hypot(dx, dz);
            t = along - a;
            if (t <= l) break;
            a += l;
        }
        if (len < 1e-6) return null;
        dx /= len;
        dz /= len;
        return new double[]{ax + dx * t - dz * side * off, az + dz * t + dx * side * off};
    }

    private static double edge(long h, int k, double w) {
        return w * (k + 0.5 * SettlementIndex.unit(SettlementIndex.mix(h, k, 5)));
    }

    /** 0 at the village, 1 at the rim of its land. */
    private double out(double dist) {
        return Math.max(0, Math.min(1, (dist - p.coreRadius) / Math.max(1.0, p.radius - p.coreRadius)));
    }

    private Of use(long h, double out, double dist) {
        double u = SettlementIndex.unit(SettlementIndex.mix(h, 1, 2));
        boolean infield = dist < p.coreRadius * 0.85 + 6;
        if (infield) return u < 0.3 ? Of.ORCHARD : u < 0.62 ? Of.PASTURE : u < 0.85 ? Of.MEADOW : Of.ARABLE;
        if (out > 0.8 && SettlementIndex.unit(SettlementIndex.mix(h, 3, 4)) < 0.35) return Of.WILD;
        return u < 0.6 ? Of.ARABLE : u < 0.74 ? Of.PASTURE : u < 0.86 ? Of.MEADOW : u < 0.91 && out < 0.5 ? Of.ORCHARD : Of.FALLOW;
    }

    // ================================================================================================ one column

    private void column(int x, int z, int i) {
        if (sink.waterSurface(x, z) != Integer.MIN_VALUE) return;
        Field f = at[i];
        Of k = f.of;
        int s = sink.surface(x, z);
        BlockState top = sink.get(x, s - 1, z);
        if (!top.is(BlockTags.DIRT) && !top.is(Blocks.GRASS_BLOCK) && !top.is(Blocks.FARMLAND)) return;
        // the boundary belongs to the field east or south of it, against open land to the field itself
        int j = -1, sides = 0;
        for (int e : new int[]{i - 1, i - N, i - N - 1}) if (at[e] != f) {
            if (j < 0) j = e;
            sides++;
        }
        for (int e : new int[]{i + 1, i + N, i + N + 1, i + N - 1, i - N + 1}) if (j < 0 && at[e] == NONE) j = e;
        boolean border = j >= 0;
        double slope = slope(x, z);
        long h = SettlementIndex.mix(seed, x, z), id = f.id;
        if (k == Of.WILD && !border || slope > 0.95) return;
        // ground kept for the next houses: open meadow
        if (p.inGrid(x, z) && p.reserved.length > 0 && p.reserved[(z - p.gz0) * p.gw + x - p.gx0]) {
            clearPlants(x, s, z);
            meadow(x, s, z, h);
            return;
        }
        double across = f.along ? (vs[i] - f.v0) / (f.v1 - f.v0) : (us[i] - f.u0) / (f.u1 - f.u0), wide = (f.along ? f.v1 - f.v0 : f.u1 - f.u0) / f.strips;
        int strip = (int) Math.floor(across * f.strips);
        boolean balk = (across * f.strips - strip) * wide < 1;
        if (terraced() && k != Of.PASTURE && k != Of.WILD && p.inGrid(x - 9, z - 9) && p.inGrid(x + 9, z + 9) && terrace(x, z, id, h, border)) return;
        if (k == Of.ARABLE && slope > 0.45) k = Of.PASTURE;   // too steep to plough
        clearPlants(x, s, z);
        if (border) {
            Field o = at[j];
            boolean rim = o == NONE, tight = enclosed(k) && !f.common || !rim && enclosed(o.of) && !o.common;
            // against the village's own walls and gardens only where animals are kept: a green way runs round behind the houses
            boolean behind = rim && p.builtNear(x, z, SettlementPlan.VILLAGE_PAD + 1), shut = tight || stony && !behind && !(f.common && (rim || o.common)) && (k != Of.WILD || !rim && o.of != Of.WILD);
            if (shut) barrier(x, s, z, gate(i, f, o), sides == 3 && at[i - 1] != at[i - N] && at[i - N - 1] != at[i - 1], tight, h);
            else {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                if ((h & 3) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
            }
            return;
        }
        switch (k) {
            case ARABLE -> {
                if (balk && strip > 0) {
                    if (p.irrigate && slope < 0.12 && Math.floorMod(strip, 2) == 0) sink.set(x, s - 1, z, Blocks.WATER.defaultBlockState());
                    else sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                    return;
                }
                long g = SettlementIndex.mix(id, Math.floorMod(strip, 5), 9);   // neighbours in one furlong grow different things
                if (SettlementIndex.unit(g) < 0.12) {
                    fallow(x, s, z, h);
                    return;
                }
                sink.set(x, s - 1, z, Blocks.FARMLAND.defaultBlockState().setValue(FarmlandBlock.MOISTURE, 7));
                sink.set(x, s, z, crop(SettlementIndex.unit(g >>> 9) < 0.55 ? id : g, h));
            }
            case PASTURE -> {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                if ((h & 15) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
                if ((h >>> 9 & 1023) < 2) sink.spawnAnimal(x + 0.5, s, z + 0.5, (id >>> 5 & 3) == 0 ? "cow" : "sheep");
            }
            case MEADOW -> meadow(x, s, z, h);
            case ORCHARD -> {
                sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
                if ((h >>> 40 & 7) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
                orchardTree(x, z, s);
            }
            default -> fallow(x, s, z, h);
        }
    }

    /**
     * Which way a gate opens between field f and its neighbour o at a column, or null: two columns in the middle of the
     * stretch they share; against a road or the village in the middle of the field's own side.
     */
    private Direction gate(int i, Field f, Field o) {
        double u = us[i], v = vs[i], mu, mv;
        boolean acrossU;   // the boundary is crossed going along u
        double du = Math.min(u - f.u0, f.u1 - u), dv = Math.min(v - f.v0, f.v1 - v);
        if (o == NONE || o.frame != f.frame) {
            acrossU = o == NONE ? f.frame == 0 && du < dv : false;
            mu = (f.u0 + f.u1) / 2;
            mv = (f.v0 + f.v1) / 2;
            if (o != NONE && f.frame == 0) return null;   // seen from the strips only
        } else {
            acrossU = du < dv;
            mu = (Math.max(f.u0, o.u0) + Math.min(f.u1, o.u1)) / 2;
            mv = (Math.max(f.v0, o.v0) + Math.min(f.v1, o.v1)) / 2;
            if ((acrossU ? Math.min(f.v1, o.v1) - Math.max(f.v0, o.v0) : Math.min(f.u1, o.u1) - Math.max(f.u0, o.u0)) < 6) return null;
        }
        if (Math.abs(acrossU ? v - mv : u - mu) > 1.05) return null;
        // the way through, in the world
        int w = at[i - 1] != f || at[i + 1] == NONE ? 1 : 0, n = at[i - N] != f || at[i + N] == NONE ? 1 : 0;
        if (w == n) return (acrossU ? Math.abs(cos) : Math.abs(sin)) > 0.7 ? Direction.EAST : Direction.SOUTH;
        return w == 1 ? Direction.EAST : Direction.SOUTH;
    }

    private void meadow(int x, int s, int z, long h) {
        sink.set(x, s - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
        int r = (int) (h & 31);
        double bloom = Layout.noise(x, z, 9, seed + 3);   // flowers stand in drifts
        BlockState b = r < 16 ? Blocks.SHORT_GRASS.defaultBlockState() : bloom < 0.6 ? AIR : r < 20 ? Blocks.OXEYE_DAISY.defaultBlockState()
                : r < 22 ? Blocks.DANDELION.defaultBlockState() : r < 24 ? (bloom > 0.8 ? Blocks.POPPY : Blocks.CORNFLOWER).defaultBlockState() : AIR;
        if (!b.isAir()) sink.set(x, s, z, b);
    }

    private void fallow(int x, int s, int z, long h) {
        double q = Layout.noise(x, z, 4, seed + 8);
        sink.set(x, s - 1, z, q < 0.4 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState());
        if (q > 0.55 && (h & 3) == 0) sink.set(x, s, z, Blocks.SHORT_GRASS.defaultBlockState());
    }

    private static boolean enclosed(Of k) {
        return k == Of.PASTURE || k == Of.ORCHARD;
    }

    // ================================================================================================ boundaries

    /** Wall, hedge, fence or ditch between two fields, with one gate between any two of them. */
    private void barrier(int x, int s, int z, Direction gate, boolean corner, boolean tight, long h) {
        int style = p.boundaryStyle == 3 && tight ? 1 : p.boundaryStyle;
        if (gate != null) {
            sink.set(x, s - 1, z, Blocks.COARSE_DIRT.defaultBlockState());
            if (tight) sink.set(x, s, z, p.palette.fenceGate().setValue(FenceGateBlock.FACING, gate));
            return;
        }
        double wild = Layout.noise(x, z, 6, seed + 21);
        switch (style) {
            case 0 -> {
                BlockState b = p.palette.leaves().setValue(LeavesBlock.PERSISTENT, true);
                sink.set(x, s, z, b);
                if (wild > 0.35) sink.set(x, s + 1, z, b);
                if (corner) standard(x, s, z, b);
            }
            case 1 -> sink.set(x, s, z, corner ? p.palette.strippedLog() : p.palette.fence());
            case 2 -> {
                // cleared stones: a rough wall, tumbled here and there where no animals are kept, heaps in the corners
                double damp = Stonework.damp(p.palette, 0, null, false, 99);
                Use use = p.palette.arid() ? Use.BRICK : Use.RUBBLE;
                if (corner) {
                    sink.set(x, s, z, Stonework.block(p.palette, use, Form.FULL, x, s, z, 0, damp, 0.6));
                    sink.set(x, s + 1, z, Stonework.block(p.palette, use, Form.SLAB, x, s + 1, z, 1, damp, 0.6));
                } else if (!tight && wild < 0.2) {
                    if (wild > 0.12) sink.set(x, s, z, Stonework.block(p.palette, use, Form.SLAB, x, s, z, 0, damp, 0.6));
                } else sink.set(x, s, z, Stonework.block(p.palette, use, Form.WALL, x, s, z, 0, damp, 0.6));
            }
            default -> {
                sink.set(x, s - 1, z, AIR);
                sink.set(x, s - 2, z, Blocks.MUD.defaultBlockState());
            }
        }
    }

    /** A tree left standing in a hedge, where it has room within its chunk. */
    private void standard(int x, int s, int z, BlockState leaf) {
        int lx = x & 15, lz = z & 15;
        if (lx < 2 || lx > 13 || lz < 2 || lz > 13) return;
        for (int y = 3; y < 7; y++)
            for (int dz = -2; dz <= 2; dz++)
                for (int dx = -2; dx <= 2; dx++) {
                    int r = Math.abs(dx) + Math.abs(dz);
                    if (r <= (y == 6 ? 1 : y == 3 ? 2 : 3) && sink.get(x + dx, s + y, z + dz).isAir()) sink.set(x + dx, s + y, z + dz, leaf);
                }
        for (int y = 0; y < 5; y++) sink.set(x, s + y, z, p.palette.log());
    }

    // ================================================================================================ terraces

    private boolean terraced() {
        Tradition t = p.palette.tradition();
        return t == Tradition.WET_HILLS || t == Tradition.COAST || t == Tradition.TROPICS || t == Tradition.HIGHLAND;
    }

    /** Level of the terrace a column lies on: steps of two blocks in the smoothed ground. */
    private int step(int x, int z) {
        int s = 0;
        for (int dz = -4; dz <= 4; dz += 2) for (int dx = -4; dx <= 4; dx += 2) s += p.groundAt(x + dx, z + dz);
        return Math.floorDiv(s + 25, 50) * 2;
    }

    /**
     * Terraced slope: level strips behind dry-stone walls, rows of clipped tea bushes in the warm wet hills, vegetables
     * elsewhere, a stepped path through the walls now and then. False where the ground does not ask for it.
     */
    private boolean terrace(int x, int z, long f, long h, boolean border) {
        int gx = 0, gz = 0;
        for (int k = -6; k <= 6; k += 3) {
            gx += p.groundAt(x + 6, z + k) - p.groundAt(x - 6, z + k);
            gz += p.groundAt(x + k, z + 6) - p.groundAt(x + k, z - 6);
        }
        double g = Math.hypot(gx, gz) / 60;
        if (g < 0.16 || g > 0.7) return false;
        int lv = step(x, z), s = sink.surface(x, z);
        if (Math.abs(lv - s) > 3) return false;
        int low = Math.min(Math.min(step(x + 1, z), step(x - 1, z)), Math.min(step(x, z + 1), step(x, z - 1)));
        clearPlants(x, s, z);
        boolean riser = low < lv;
        for (int y = lv; y <= Math.max(s, lv) + 1; y++) if (!sink.get(x, y, z).isAir()) sink.set(x, y, z, AIR);
        // up and down the slope, winding, with gaps
        boolean alongX = Math.abs(gx) < Math.abs(gz);
        double across = (alongX ? x : z) + 34 * Layout.noise(x, z, 41, seed + 77);
        boolean path = across - 52 * Math.floor(across / 52) < 2.2 && Layout.noise(x, z, 60, seed + 78) > 0.3;
        double damp = Stonework.damp(p.palette, 0, null, false, 99) * 0.8;
        for (int y = Math.min(s, riser ? low : s) - 1; y < lv - 1; y++)
            sink.set(x, y, z, riser ? Stonework.block(p.palette, p.palette.arid() ? Use.BRICK : Use.RUBBLE, Form.FULL, x, y, z, y - low, damp, 0.4) : Blocks.DIRT.defaultBlockState());
        if (riser) {
            if (path) sink.set(x, lv - 1, z, AIR);
            else sink.set(x, lv - 1, z, Stonework.block(p.palette, p.palette.arid() ? Use.BRICK : Use.RUBBLE, Form.FULL, x, lv - 1, z, 1, damp, 0.4));
            return true;
        }
        if (border || path) {
            sink.set(x, lv - 1, z, path ? Blocks.DIRT_PATH.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState());
            return true;
        }
        boolean tea = p.palette.tradition() == Tradition.WET_HILLS && p.tAnn > 9;
        int row = alongX ? z : x;
        if (tea) {
            sink.set(x, lv - 1, z, Blocks.GRASS_BLOCK.defaultBlockState());
            if ((row & 1) == 0 && (h & 31) != 0) sink.set(x, lv, z, Blocks.AZALEA_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true));
        } else {
            sink.set(x, lv - 1, z, Blocks.FARMLAND.defaultBlockState().setValue(FarmlandBlock.MOISTURE, 7));
            sink.set(x, lv, z, crop(SettlementIndex.mix(f, lv, 4), h));   // a crop to each step
        }
        return true;
    }

    // ================================================================================================ what grows

    private double slope(int x, int z) {
        if (!p.inGrid(x - 2, z - 2) || !p.inGrid(x + 2, z + 2)) return TDSurfaceRules.SlopeRuleSource.slopeAt(x, z);
        return Math.hypot(p.groundAt(x + 2, z) - p.groundAt(x - 2, z), p.groundAt(x, z + 2) - p.groundAt(x, z - 2)) / 4;
    }

    private void clearPlants(int x, int s, int z) {
        for (int y = s; y < s + 3; y++) {
            BlockState b = sink.get(x, y, z);
            if (!b.isAir() && (b.canBeReplaced() || b.is(BlockTags.FLOWERS) || b.is(BlockTags.LEAVES) || b.is(BlockTags.CROPS)
                    || b.getBlock() instanceof VegetationBlock || b.getBlock() instanceof StemBlock)) sink.set(x, y, z, AIR);
        }
    }

    /** Fruit trees on a 5-block lattice, kept off chunk borders so that each lies wholly in one chunk. */
    private void orchardTree(int x, int z, int s) {
        int lx = x & 15, lz = z & 15;
        if (Math.floorMod(x, 5) != 2 || Math.floorMod(z, 5) != 2 || lx == 0 || lx == 15 || lz == 0 || lz == 15) return;
        BlockState log = p.palette.log(), leaves = (SettlementIndex.mix(seed, x, z) & 3) == 0 ? Blocks.FLOWERING_AZALEA_LEAVES.defaultBlockState() : Blocks.OAK_LEAVES.defaultBlockState();
        if (p.palette.wood().equals("jungle") || p.palette.wood().equals("acacia")) leaves = p.palette.leaves();
        leaves = leaves.setValue(LeavesBlock.PERSISTENT, true);
        for (int dz = -1; dz <= 1; dz++)
            for (int dx = -1; dx <= 1; dx++)
                for (int y = s + 2; y <= s + 3; y++) if (sink.get(x + dx, y, z + dz).isAir()) sink.set(x + dx, y, z + dz, leaves);
        sink.set(x, s + 4, z, leaves);
        for (int y = s; y < s + 3; y++) sink.set(x, y, z, log);
    }

    /** A crop by the plan's climate weights, one to a strip, at a mid-season age. */
    private BlockState crop(long f, long h) {
        float total = 0;
        for (float w : p.cropWeights) total += w;
        double r = SettlementIndex.unit(SettlementIndex.mix(f, 7, 8)) * total;
        String key = "wheat";
        for (int i = 0; i < p.cropWeights.length; i++) {
            if (r < p.cropWeights[i]) {
                key = p.crops[i];
                break;
            }
            r -= p.cropWeights[i];
        }
        Block b = switch (key) {
            case "potato" -> Blocks.POTATOES;
            case "carrot" -> Blocks.CARROTS;
            case "beetroot" -> Blocks.BEETROOTS;
            case "pumpkin" -> Blocks.PUMPKIN_STEM;
            case "melon" -> Blocks.MELON_STEM;
            default -> Blocks.WHEAT;
        };
        int age = 2 + (int) (h >>> 20 & 3) + (int) (f >>> 40 & 1) * 2;
        return b instanceof CropBlock c ? c.getStateForAge(Math.min(c.getMaxAge(), age)) : b.defaultBlockState();
    }
}
