package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.Land.Use;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * How the land round a village is cut into fields. Along the roads that were there from the beginning lie long strips
 * that run away from the road; between them a net of blocks, turned with the slope and slightly bent, each cut in two
 * again and again: small where the way to the houses is short, larger further out. It is the same for every size of the
 * village and answers for any place without knowing the ground there.
 */
final class FieldNet {
    /**
     * A field: a rectangle in the frame it was laid out in. Frame 0 is the land's own net; the others belong to the old
     * roads, along the road and away from it.
     */
    static final class Field {
        long id;
        int frame, strips;
        double u0, u1, v0, v1;
        /** Strips run along u, or along v. */
        boolean along;
        Use of;
        /** A remainder between the houses: open ground of the village, neither ploughed nor walled. */
        boolean common;
        /** Common grazing without a fence. */
        boolean open;
    }

    /** A road the strips lie along: its line from outside inwards, and where its arc counts from. */
    record Road(double[] xs, double[] zs, double from, int way) {
    }

    /** A piece of such a road. */
    private record Piece(double ax, double az, double bx, double bz, double along, int way, boolean open, boolean shut) {
    }

    /** Width of the net's blocks, and how far strips reach from a road at most. */
    private static final double B = 92, DEEP = 74;

    private final SettlementPlan p;
    private final long seed;
    final double cos, sin;
    private final List<Piece> near = new ArrayList<>();
    private final Map<Long, Field> known = new HashMap<>();
    /** Where in its field the last place asked for lies. */
    double u, v;

    FieldNet(SettlementPlan p) {
        this.p = p;
        this.seed = p.settlement.seed();
        cos = Math.cos(p.fieldAngle);
        sin = Math.sin(p.fieldAngle);
    }

    /** Gets ready for places within {@code reach} blocks of a point. */
    void around(double cx, double cz, double reach) {
        near.clear();
        for (Road r : p.land.roads) {
            double along = r.from;
            int n = r.xs.length - 1;
            for (int i = 1; i <= n; i++) {
                double len = Math.hypot(r.xs[i] - r.xs[i - 1], r.zs[i] - r.zs[i - 1]);
                if (segment(cx, cz, r.xs[i - 1], r.zs[i - 1], r.xs[i], r.zs[i])[0] < DEEP + 1.5 * reach) near.add(new Piece(r.xs[i - 1], r.zs[i - 1], r.xs[i], r.zs[i], along, r.way, i == 1, i == n));
                along += len;
            }
        }
    }

    /** {distance to a piece of road, share along it, side}. */
    private static double[] segment(double x, double z, double ax, double az, double bx, double bz) {
        double dx = bx - ax, dz = bz - az, q = dx * dx + dz * dz, u = q < 1e-9 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (z - az) * dz) / q));
        double ex = x - ax - u * dx, ez = z - az - u * dz;
        return new double[]{Math.hypot(ex, ez), u, dx * ez - dz * ex > 0 ? 1 : -1};
    }

    private static double edge(long h, int k, double w) {
        return w * (k + 0.5 * SettlementIndex.unit(SettlementIndex.mix(h, k, 5)));
    }

    /** 0 beside the houses, 1 at the end of a day's walk to the fields. */
    private double out(double x, double z) {
        return Math.max(0, Math.min(1, p.land.cost(x, z) / p.land.most));
    }

    /** The field at a place; only what {@link #around} got ready for. */
    Field at(double x, double z) {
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
        if (b != null && bd < DEEP && !(b.open && bu <= 0) && !(b.shut && bu >= 1)) {
            // the balks bend a little the further they are from the road, as a turning plough leaves them
            double s = b.along + bu * Math.hypot(b.bx - b.ax, b.bz - b.az) + (Layout.noise(x, z, 58, seed + 95) - 0.5) * 0.5 * Math.min(40, bd);
            bd += (Layout.noise(x, z, 41, seed + 96) - 0.5) * 0.4 * Math.min(45, bd);
            long h = SettlementIndex.mix(seed + 31, b.way, side);
            double w = 24 + 12 * SettlementIndex.unit(h);
            int g = (int) Math.floor(s / w);
            if (s < edge(h, g, w)) g--;
            else if (s >= edge(h, g + 1, w)) g++;
            double deep = 40 + 34 * (0.65 * SettlementIndex.unit(SettlementIndex.mix(h, Math.floorDiv(g, 3), 3)) + 0.35 * SettlementIndex.unit(SettlementIndex.mix(h, g, 4)));
            if (bd < deep) {
                u = s;
                v = bd;
                int gg = g;
                return known.computeIfAbsent(SettlementIndex.mix(h, g, 11) | 1, id -> {
                    Field n = new Field();
                    n.id = id;
                    n.frame = 1 + (int) (h & 0x3FFFFFFF);
                    n.u0 = edge(h, gg, w);
                    n.u1 = edge(h, gg + 1, w);
                    n.v1 = deep;
                    n.strips = Math.max(1, (int) Math.round((n.u1 - n.u0) / 9));
                    return n;
                });
            }
        }
        double bx = x + 26 * (Layout.noise(x, z, 73, seed + 91) - 0.5), bz = z + 26 * (Layout.noise(x, z, 73, seed + 92) - 0.5);
        double fu = bx * cos + bz * sin, fv = bz * cos - bx * sin;
        u = fu;
        v = fv;
        // blocks shifted against each other from row to row
        int r = (int) Math.floor(fv / B);
        double off = B * SettlementIndex.unit(SettlementIndex.mix(seed, r, 71));
        int c = (int) Math.floor((fu + off) / B);
        double u0 = c * B - off, u1 = u0 + B, v0 = r * B, v1 = v0 + B;
        long h = SettlementIndex.mix(seed + 5, c, r);
        for (int q = 0; q < 5; q++) {
            double du = u1 - u0, dv = v1 - v0, mu = (u0 + u1) / 2, mv = (v0 + v1) / 2, out = out(mu * cos - mv * sin, mu * sin + mv * cos), k = SettlementIndex.unit(SettlementIndex.mix(h, q, 1));
            if (Math.max(du, dv) < 30 + 40 * out || du * dv < 500 + 1900 * out && k < 0.5) break;
            double m = 0.36 + 0.28 * SettlementIndex.unit(SettlementIndex.mix(h, q, 2));
            boolean cutU = du > dv * 1.25 || dv <= du * 1.25 && k < 0.5, low;
            if (cutU) {
                double e = u0 + m * du;
                low = fu < e;
                if (low) u1 = e;
                else u0 = e;
            } else {
                double e = v0 + m * dv;
                low = fv < e;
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
            double du = fu1 - fu0, dv = fv1 - fv0, mu = (fu0 + fu1) / 2, mv = (fv0 + fv1) / 2;
            // long strips; on a slope always along it
            n.along = p.fieldSlope || du > dv * 1.15 || dv <= du * 1.15 && (id & 2) != 0;
            n.strips = Math.max(1, (int) Math.round((n.along ? dv : du) / (5.5 + 3 * SettlementIndex.unit(id >>> 29))));
            n.common = p.builtNear((int) Math.floor(mu * cos - mv * sin), (int) Math.floor(mu * sin + mv * cos), 11);
            return n;
        });
    }
}
