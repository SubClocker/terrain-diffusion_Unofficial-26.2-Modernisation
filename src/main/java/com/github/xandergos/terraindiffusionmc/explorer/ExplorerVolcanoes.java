package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.explorer.ExplorerFeatures.Features;
import com.github.xandergos.terraindiffusionmc.explorer.ExplorerFeatures.Place;
import com.github.xandergos.terraindiffusionmc.explorer.ExplorerFeatures.Volcano;
import com.github.xandergos.terraindiffusionmc.pipeline.Volcanism;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The volcanoes on a planet's map: the game's own young volcanic centres ({@link Volcanism}: volcanic rock, black sand
 * and hot springs are round them), and which of them are mountains.
 *
 * <p>The planet's map asks the terrain model for a cone at the larger ones, but the model makes its own ground of that:
 * a mountain at some, a ridge or the side of a valley at others. So a centre is called "Mount ..." only when the finished
 * ground says so. That ground is read from the map's climate tiles ({@link ExplorerTiles}: the mean heights of the
 * terrain's 7.7 km cells), which are made for whatever part of the map somebody looks at. Nothing is ever made for this
 * question: a centre whose ground is not there yet is shown as volcanic ground, and asked again next time.
 */
final class ExplorerVolcanoes {
    private ExplorerVolcanoes() {}

    /** What is known of a centre's ground: not made yet, no mountain of its own, a mountain. */
    static final byte UNSEEN = 0, FLAT = 1, MOUNT = 2;

    /**
     * How far the highest cell must stand over the land around (m). Mountain land begins at a relief of 300 m (Kapos et al.
     * 2000, the UNEP-WCMC classes); between the mean heights of whole cells that is a mountain well above it.
     */
    static final double RISE = 300;
    /** The summit's cell lies this near the centre (cells; the model's ground may sit a cell off the planet's map), or within half the foot's radius of a large volcano. */
    static final double NEAR = 1.5;
    /** The summit overlooks every cell this near it. */
    private static final int OWN = 2;
    /** Side of a coarse cell (km), and how many there are round the planet. */
    private static final double CELL_KM = 30.0 * WorldPlanet.CELL_PX / 1000;
    private static final int ROUND = WorldPlanet.PERIOD_CELLS;
    /** Centres nearer to each other than this would look at the same summit: only the larger is kept (km). */
    private static final double APART_KM = 2 * NEAR * CELL_KM;

    /** Mean height of a coarse cell of the finished ground (m); NaN where it is not made. */
    interface Ground {
        float at(int row, int col);
    }

    /** What the ground says of a centre: {@link #UNSEEN}, {@link #FLAT} or {@link #MOUNT}, its highest cell, that one's height and how far it stands over the land around. */
    record Look(byte what, int row, int col, double elev, double over) {
        static final Look NOT_YET = new Look(UNSEEN, 0, 0, Double.NaN, Double.NaN);
    }

    /**
     * Asks the ground. A centre is a mountain when the highest cell near it ({@link #NEAR}) is land, stands at least
     * {@link #RISE} over the middle height of the ring around the volcano's foot (the sea counts as sea level there), and no cell
     * within two of it is higher: a shoulder of a larger mountain is none of its own.
     *
     * @param row,col centre in coarse cells, whole numbers at the points where the planet's map is read (the cell of that number)
     * @param reachKm radius of the volcano's foot
     */
    static Look look(Ground g, double row, double col, double reachKm) {
        int r0 = (int) Math.round(row), c0 = (int) Math.round(col), tr = r0, tc = c0;
        double foot = Math.max(1, reachKm / CELL_KM), near = Math.max(NEAR, foot / 2), top = Double.NEGATIVE_INFINITY;
        int reach = (int) Math.ceil(foot + 3);
        double[] ring = new double[(2 * reach + 1) * (2 * reach + 1)];
        int n = 0;
        for (int dr = -reach; dr <= reach; dr++)
            for (int dc = -reach; dc <= reach; dc++) {
                double d = Math.sqrt(dr * dr + dc * dc);
                boolean around = d >= foot + 1.5 && d <= foot + 3;
                if (d > near && !around) continue;
                float h = g.at(r0 + dr, c0 + dc);
                if (Float.isNaN(h)) return Look.NOT_YET;
                if (around) ring[n++] = Math.max(0, h);
                if (d <= near && h > top) {
                    top = h;
                    tr = r0 + dr;
                    tc = c0 + dc;
                }
            }
        Arrays.sort(ring, 0, n);
        double over = top - (ring[(n - 1) / 2] + ring[n / 2]) / 2;
        boolean mount = top > 0 && over >= RISE;
        for (int dr = -OWN; dr <= OWN; dr++)
            for (int dc = -OWN; dc <= OWN; dc++) {
                float h = g.at(tr + dr, tc + dc);
                if (Float.isNaN(h)) return Look.NOT_YET;
                if (h > top) mount = false;
            }
        return new Look(mount ? MOUNT : FLAT, tr, tc, top, over);
    }

    /** The game's young centres on this planet, the larger one where two lie close together. */
    static List<Volcano> centres() {
        List<double[]> all = new ArrayList<>(Volcanism.field().centres());
        all.sort((a, b) -> Double.compare(b[3], a[3]));   // (stable: equal ones in the game's own order)
        List<Volcano> out = new ArrayList<>();
        List<double[]> at = new ArrayList<>();
        double cellM = CELL_KM * 1000, near = Math.cos(APART_KM * 2 * Math.PI / (ROUND * CELL_KM));
        for (double[] c : all) {
            double lat = WorldPlanet.latitudeOfRow(c[2] / cellM), lon = c[1] / cellM / ROUND * 360;
            if (lon > 180) lon -= 360;
            double la = Math.toRadians(lat), lo = Math.toRadians(lon);
            double[] u = {Math.cos(la) * Math.cos(lo), Math.cos(la) * Math.sin(lo), Math.sin(la)};
            boolean apart = true;
            for (double[] o : at) if (u[0] * o[0] + u[1] * o[1] + u[2] * o[2] > near) { apart = false; break; }
            if (!apart) continue;
            at.add(u);
            Volcano v = new Volcano();
            v.kind = c[0] == Volcanism.K_ARC ? "arc" : c[0] == Volcanism.K_RIFT ? "rift" : "hotspot";
            v.row = c[2] / cellM;
            v.col = c[1] / cellM;
            v.reachKm = c[3];
            v.at = ExplorerFeatures.placeAt(lat, lon, Double.NaN);
            v.fid = "volcano:" + v.at.x() + ":" + v.at.z();
            out.add(v);
        }
        return out;
    }

    /** Asks the ground of every centre it was not there for so far. Reads what is made already, and makes nothing. */
    static synchronized void look(Features f) {
        Made made = new Made();
        Set<Long> taken = new HashSet<>();   // a summit is one volcano's
        for (Volcano v : f.volcanoes) if (mount(v)) taken.add(cell(v.look));
        for (Volcano v : f.volcanoes) {
            if (v.look.what() != UNSEEN) continue;
            Look l = look(made, v.row, v.col, v.reachKm);
            if (l.what() == UNSEEN) continue;
            if (l.what() == MOUNT && !taken.add(cell(l))) l = new Look(FLAT, l.row(), l.col(), l.elev(), l.over());
            if (l.what() == MOUNT) v.top = ExplorerFeatures.placeAt(WorldPlanet.latitudeOfRow(l.row() + 0.5), (l.col() + 0.5) / ROUND * 360, l.elev());
            v.look = l;
        }
    }

    private static long cell(Look l) {
        return (long) l.row() << 32 ^ Math.floorMod(l.col(), ROUND);
    }

    /** The heights of the climate tiles that are made. */
    private static final class Made implements Ground {
        private static final float[] NONE = new float[0];
        private final Map<Long, float[]> tiles = new HashMap<>();

        /** The same cell lies on the map once more each time round the planet: any of them will do. */
        @Override
        public float at(int row, int col) {
            int c = Math.floorMod(col + ROUND / 2, ROUND) - ROUND / 2;
            float h = here(row, c);
            return Float.isNaN(h) ? here(row, c < 0 ? c + ROUND : c - ROUND) : h;
        }

        private float here(int row, int col) {
            int n = ExplorerTiles.C, ti = Math.floorDiv(row, n), tj = Math.floorDiv(col, n);
            float[] t = tiles.computeIfAbsent((long) ti << 32 ^ tj & 0xffffffffL, k -> read(ti, tj));
            return t == NONE ? Float.NaN : t[Math.floorMod(row, n) * n + Math.floorMod(col, n)];
        }

        private static float[] read(int ti, int tj) {
            byte[] b = ExplorerTiles.validClimateIndex(ti, tj) ? ExplorerTiles.made("c", 0, ti, tj) : null;
            if (b == null) return NONE;
            float[] h = new float[ExplorerTiles.C * ExplorerTiles.C];   // (the first channel is the height)
            ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(h);
            return h;
        }
    }

    /** Where a sign stands: on the summit when there is one, else at the centre. */
    static Place sign(Volcano v) {
        Place top = v.top;
        return top != null ? top : v.at;
    }

    static boolean mount(Volcano v) {
        return v.look.what() == MOUNT;
    }
}
