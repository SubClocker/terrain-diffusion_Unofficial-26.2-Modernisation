package com.github.xandergos.terraindiffusionmc.village;

/**
 * The middle line of a road as one curve from the edge of one settlement to the edge of the next, with its height, for
 * whoever travels along it. It is put together from the tiles the road runs through: they cross each other's edges at the
 * same place in the same direction, so the pieces fit. Within a settlement the line goes on in
 * {@link SettlementPlan#streets}.
 */
public final class RoadLine {
    /**
     * @param y       walking level (blocks; halves where a slab lies)
     * @param heading direction from the link's first settlement to its second, radians
     * @param half    half width of the carriageway
     */
    public record Point(double x, double y, double z, double heading, double half, boolean bridge) {
    }

    private RoadLine() {
    }

    /**
     * The point at a distance along a link, or null where the ground there has not been made yet or no road could be built.
     *
     * @param arc distance along the link's rough line ({@link RoadNetwork.Link#length()}), from its first settlement
     */
    public static Point at(RoadNetwork.PlacedLink pl, double arc) {
        return at(pl, arc, false);
    }

    /**
     * The same, but what is missing is made first, which takes seconds: not for the main or the render thread. Null only
     * where no road could be built.
     */
    public static Point make(RoadNetwork.PlacedLink pl, double arc) {
        return at(pl, arc, true);
    }

    private static Point at(RoadNetwork.PlacedLink pl, double arc, boolean make) {
        RoadNetwork.Link l = pl.l();
        int i = 1;
        while (i < l.xs.length - 1 && l.cum[i] < arc) i++;
        double u = Math.max(0, Math.min(1, (arc - l.cum[i - 1]) / Math.max(1e-6, l.cum[i] - l.cum[i - 1])));
        double rx = l.xs[i - 1] + u * (l.xs[i] - l.xs[i - 1]) + pl.shiftX(), rz = l.zs[i - 1] + u * (l.zs[i] - l.zs[i - 1]);
        int T = Terrain.size();
        // the road proper strays from the rough line, by a tile at most
        for (int k = 0; k < (make ? 18 : 9); k++) {
            int dx = new int[]{0, 1, -1, 0, 0, 1, 1, -1, -1}[k % 9], dz = new int[]{0, 0, 0, 1, -1, 1, -1, 1, -1}[k % 9];
            int tx = (int) Math.floor(rx) + dx * T, tz = (int) Math.floor(rz) + dz * T;
            // (nothing is made before all of what is known has been looked at)
            RoadBook.Tile r = !make ? RoadBook.peek(tx, tz) : k < 9 ? RoadBook.known(tx, tz) : RoadBook.make(tx, tz);
            if (r == null) continue;
            for (RoadTile.Pass p : r.passes()) {
                if (p.link().key != l.key || p.pl.shiftX() != pl.shiftX() || arc < p.arc0 || arc > p.arc1 || p.line == null) continue;
                Route q = p.line;
                double at = (arc - p.arc0) / Math.max(1e-6, p.arc1 - p.arc0) * q.length();
                int a = 0, b = q.n - 1;
                while (b - a > 1) {
                    int m = (a + b) >> 1;
                    if (q.s[m] <= at) a = m;
                    else b = m;
                }
                double v = Math.max(0, Math.min(1, (at - q.s[a]) / Math.max(1e-6, q.s[b] - q.s[a])));
                return new Point(q.x[a] + v * (q.x[b] - q.x[a]), q.y[a] + v * (q.y[b] - q.y[a]), q.z[a] + v * (q.z[b] - q.z[a]), q.heading(a), q.halfAt(a), q.spanAt(a) != null);
            }
        }
        return null;
    }
}
