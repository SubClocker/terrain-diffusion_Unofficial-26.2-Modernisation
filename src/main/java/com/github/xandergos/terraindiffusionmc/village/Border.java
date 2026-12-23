package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where the land of two villages meets: at every place the village that is nearer on foot has it, the bigger one with a
 * start of its own size (areas after Thiessen, weighted by the cost of the way). A river or a ridge between them costs a
 * long way round, so the line comes to lie there by itself. Both villages ask the same object, so their fields never lap.
 */
final class Border {
    private static final ConcurrentHashMap<Long, Border> BORDERS = WorldCaches.kept(new ConcurrentHashMap<>());
    /** How near to the line a field may come, in blocks of way. */
    static final double GAP = 3;

    /** The village with the smaller number, in whose own frame everything counts. */
    private final long low;
    private final Country.Walk a, b;

    private Border(SettlementIndex.Settlement a, SettlementIndex.Settlement b, double bx) {
        this.low = a.id();
        double ax = a.x() + 0.5, az = a.z() + 0.5, bz = b.z() + 0.5, d = Math.hypot(bx - ax, bz - az), reach = Math.max(d / 2, Math.max(Land.bound(a), Land.bound(b))) + 60;
        this.a = walk((ax + bx) / 2, (az + bz) / 2, reach, ax, az, a.buildings());
        this.b = walk((ax + bx) / 2, (az + bz) / 2, reach, bx, bz, b.buildings());
    }

    private static Country.Walk walk(double mx, double mz, double reach, double x, double z, int n) {
        Country.Walk w = new Country.Walk(mx, mz, reach);
        w.start(x, z, 200 - Math.min(180, 12 + 15 * Math.sqrt(n)), 0);
        w.run(4 * reach, Double.NaN, Double.NaN);
        w.settle();
        return w;
    }

    static void clear() {
        BORDERS.clear();
    }

    /** One border as a village sees it from its own frame. */
    record Side(Border border, int shift, int sign, SettlementIndex.Settlement other) {
        /** Negative on the village's own side, zero on the line; it changes by about two a block. */
        double at(double x, double z) {
            double c = border.a.at(x + shift, z) - border.b.at(x + shift, z);
            return Double.isNaN(c) ? -1e9 : sign * c;
        }
    }

    /** The borders with all villages whose land could meet that of {@code s}, which reaches {@code own} blocks at most. */
    static List<Side> of(SettlementIndex.Settlement s, double own) {
        List<Side> out = new ArrayList<>();
        Home h = Home.now();
        for (SettlementIndex.Placed o : SettlementIndex.near(s.x(), s.z(), (int) own + Land.SLACK)) {
            SettlementIndex.Settlement q = o.s();
            if (q.id() == s.id() || Math.hypot(o.x() - s.x(), q.z() - s.z()) >= own + Land.bound(q)) continue;
            boolean low = s.id() < q.id();
            // the frame of the one with the smaller number: from there the other lies as far as from here
            Border b = BORDERS.get(key(s.id(), q.id()));
            if (b == null) {
                b = low ? new Border(s, q, o.x() + 0.5) : new Border(q, s, s.x() - o.shiftX() + 0.5);
                if (BORDERS.size() > 200) BORDERS.clear();
                if (s.world() == h.world() && q.world() == h.world()) b = h.put(BORDERS, key(s.id(), q.id()), b);
            }
            out.add(new Side(b, low ? 0 : -o.shiftX(), low ? 1 : -1, q));
        }
        return out;
    }

    private static long key(long a, long b) {
        return SettlementIndex.mix(Math.min(a, b), Math.max(a, b), 17);
    }
}
