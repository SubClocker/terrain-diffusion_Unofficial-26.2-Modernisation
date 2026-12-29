package com.github.xandergos.terraindiffusionmc.client.far;

import com.github.xandergos.terraindiffusionmc.explorer.FarGround;
import com.github.xandergos.terraindiffusionmc.far.FarSnow;
import com.github.xandergos.terraindiffusionmc.far.FarTile;
import com.github.xandergos.terraindiffusionmc.far.FarWorld;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The rings of far land around the player, filled in the background: first the mean heights of the coarse cells for all of
 * them, then the real ground from the middle outwards. Tiles are made one at a time, behind everything else the terrain
 * models have to do; a thread of its own keeps the rings around the player meanwhile, however long a tile takes.
 * <p>
 * <b>What can be seen does not jump.</b> When better ground arrives for a place in view, it moves there by no more than
 * {@link #STEP} a second as seen from the eye; out of view it is there at once.
 */
final class FarLand {
    /** Rings, from cells of one point of the terrain model (30 m) to 64 of them (1.9 km). */
    static final int RINGS = 7;
    /** Up to this ring the ground is real; beyond it is the coarse cells' mean. */
    private static final int REAL = 3;
    private static final int ALL = (1 << RINGS) - 1;
    /** How far the player may be from a ring's middle (cells) before it moves on; it moves by two patches of its own. */
    private static final int LOOSE = 40, SNAP = 2 * FarRing.PATCH;
    /** The most a place in view moves in a second (radians): about one point of a 1080-line picture at 70 degrees. */
    private static final double STEP = 0.0011;
    private static final long PAUSE_MILLIS = 1000, AGAIN_MILLIS = 200;

    /** The player as the drawing last saw it; {@code near}: how far the game's own chunks hide this land (blocks). */
    record Eye(double x, double y, double z, double lookX, double lookZ, double halfView, double near) {
        /** Whether a place may be in the picture (a wide guess: only the direction along the ground counts). */
        boolean sees(double px, double pz, double around) {
            double dx = px - x, dz = pz - z, d = Math.hypot(dx, dz);
            if (d <= 2 * around) return true;
            return dx * lookX + dz * lookZ >= d * Math.cos(Math.min(Math.PI, halfView + Math.asin(around / d)));
        }
    }

    /** Where the tiles come from ({@link FarGround}). */
    interface Source {
        FarTile tile(int level, int ti, int tj, LocalTerrainProvider.Wish wish) throws Exception;

        /** The number of the world they are of now ({@link WorldCaches#number}). */
        int world();
    }

    static final Source GROUND = new Source() {
        @Override
        public FarTile tile(int level, int ti, int tj, LocalTerrainProvider.Wish wish) throws Exception {
            return FarGround.tile(level, ti, tj, wish);
        }

        @Override
        public int world() {
            return WorldCaches.number();
        }
    };

    private final FarWorld world;
    private final Source source;
    private final int opened;
    private final double pixel;
    private final Map<Long, FarTile> tiles = new ConcurrentHashMap<>();
    /**
     * Tiles that could not be made (a full disk, a drive that is away): they are left out, coarser ground shows in their
     * place, and they are asked for again at the time given here, later and later up to {@link #RETRY_MOST}. Where there is
     * no ground at all it is never.
     */
    private final Map<Long, Retry> none = new ConcurrentHashMap<>();

    /** @param at the time ({@link System#nanoTime}) to ask again, {@code after} which wait (ns; 0: never) */
    private record Retry(long at, long after) {
        boolean due() {
            return after != 0 && System.nanoTime() - at >= 0;
        }
    }

    private static final long RETRY_MOST = 600_000_000_000L;
    /** The first wait (ns); a test makes it shorter. */
    static long retryFirst = 30_000_000_000L;
    private final int[] ringI = new int[RINGS], ringJ = new int[RINGS];
    /** Where the ground of each ring is to be, and where it is on the way there (before the rings are joined). */
    private final float[][] target = new float[RINGS][], shown = new float[RINGS][];
    private final int[][] colour = new int[RINGS][];
    /** The water's surface ({@link FarRing#water}). */
    private final float[][] water = new float[RINGS][];
    /** Rings to be filled anew, a bit each. */
    private final AtomicInteger stale = new AtomicInteger();
    /** Where the rings lie, for the thread that fetches: rows, columns. */
    private volatile int[][] placed;
    private boolean moving;

    private final LocalTerrainProvider.Wish wish = LocalTerrainProvider.Wish.background();
    private volatile boolean stopped;
    volatile Eye eye;
    /** The colours of the ground near the player; null as long as nothing was looked at. */
    private volatile FarColours.Paint paint;
    /** The snow of the last look at it; null where there is none to show. */
    private volatile FarSnow snow;
    private volatile FarRing[] rings = {};
    /** Tiles made so far, those still missing, and how often the making gave way. */
    volatile int made, missing, gaveWay;

    FarLand(FarWorld world, Source source) {
        this.world = world;
        this.source = source;
        this.opened = source.world();
        this.pixel = world.blocksPerPixel();
    }

    void start(Eye first) {
        eye = first;
        thread("terrain-diffusion-far", this::fetching);
        thread("terrain-diffusion-far-rings", this::shaping);
    }

    private static void thread(String name, Runnable what) {
        Thread t = new Thread(what, name);
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    void stop() {
        stopped = true;
        wish.drop();
    }

    /** Whether the world it was made for is still the open one. */
    boolean current() {
        return opened == source.world();
    }

    void eye(Eye e) {
        eye = e;
    }

    /** Other colours for all of it (null: as they were), and the snow of now. */
    void paint(FarColours.Paint p, FarSnow white) {
        FarColours.Paint before = paint;
        boolean other = p != null && (before == null || !before.like(p));
        if (!other && white == null && snow == null) return;
        if (other) paint = p;
        snow = white;
        stale.accumulateAndGet(ALL, (x, y) -> x | y);
    }

    /** What is to be drawn, outermost ring last; another array each time something changed. */
    FarRing[] rings() {
        return rings;
    }

    private void fetching() {
        while (!stopped) {
            try {
                if (!fetch()) pause(PAUSE_MILLIS);
            } catch (LocalTerrainProvider.Unwanted e) {
                gaveWay++;
                pause(AGAIN_MILLIS);
            } catch (Throwable e) {
                if (!stopped) FarView.LOG.error("No more distant land is fetched", e);
                return;
            }
        }
    }

    private void shaping() {
        long last = System.nanoTime();
        while (!stopped) {
            try {
                long now = System.nanoTime();
                step((now - last) / 1e9);
                last = now;
                pause(PAUSE_MILLIS);
            } catch (Throwable e) {
                if (!stopped) FarView.LOG.error("The distant land stays as it is", e);
                return;
            }
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // --- the tiles -------------------------------------------------------------------------------------------------------

    private static long id(int level, int ti, int tj) {
        return (long) level << 56 ^ (ti & 0xfffffffL) << 28 ^ tj & 0xfffffffL;
    }

    /** Makes the tile that is needed most; whether there was one. */
    boolean fetch() {
        Eye e = eye;
        int[][] at = placed;
        if (at == null) return false;
        int left = 0, bl = 0, bi = 0, bj = 0;
        double best = Double.MAX_VALUE;
        Set<Long> needed = new HashSet<>();
        int[] levels = {FarGround.COARSE, 0, 1, 3, 2};
        for (int rank = 0; rank < levels.length; rank++) {
            int level = levels[rank], side = FarGround.side(level);
            int first = level == FarGround.COARSE ? RINGS - 1 : level;
            double w = pixel * (1 << level) * side;   // (blocks along a tile's side)
            double x0 = at[1][first] * cell(first), z0 = at[0][first] * cell(first), reach = cell(first) * FarRing.CELLS;
            double edge = 2 * pixel * (1 << level);
            for (int ti = (int) Math.floor((z0 - edge) / w); ti <= Math.floor((z0 + reach + edge) / w); ti++) {
                for (int tj = (int) Math.floor((x0 - edge) / w); tj <= Math.floor((x0 + reach + edge) / w); tj++) {
                    long id = id(level, ti, tj);
                    needed.add(id);
                    if (tiles.containsKey(id)) continue;
                    Retry r = none.get(id);
                    if (r != null && !r.due()) continue;
                    left++;
                    double d = rank * 1e9 + Math.hypot(Math.max(0, Math.abs((tj + 0.5) * w - e.x) - w / 2), Math.max(0, Math.abs((ti + 0.5) * w - e.z) - w / 2));
                    if (d < best) {
                        best = d;
                        bl = level;
                        bi = ti;
                        bj = tj;
                    }
                }
            }
        }
        missing = left;
        tiles.keySet().retainAll(needed);
        none.keySet().retainAll(needed);
        if (left == 0) return false;
        long id = id(bl, bi, bj);
        if (!FarGround.exists(bl, bi, bj)) {
            none.put(id, new Retry(0, 0));
            return true;
        }
        try {
            FarTile t = source.tile(bl, bi, bj, wish);
            if (opened != source.world()) throw new LocalTerrainProvider.Unwanted();
            tiles.put(id, t);
            none.remove(id);
            made++;
            // (coarse cells may show through in every ring, finished ground only in its own and those further in)
            stale.accumulateAndGet(bl == FarGround.COARSE ? ALL : (2 << bl) - 1, (x, y) -> x | y);
        } catch (LocalTerrainProvider.Unwanted u) {
            throw u;
        } catch (Exception x) {
            if (stopped) throw new LocalTerrainProvider.Unwanted();
            Retry before = none.get(id);
            long after = before == null ? retryFirst : Math.min(RETRY_MOST, 2 * before.after());
            none.put(id, new Retry(System.nanoTime() + after, after));
            if (before == null) FarView.LOG.warn("No distant land yet at level {}, tile {} {}: {}", bl, bj, bi, x.toString());
        }
        return true;
    }

    // --- the rings ------------------------------------------------------------------------------------------------------

    private double cell(int ring) {
        return pixel * (1 << ring);
    }

    /** Has the rings follow the player; whether one moved. */
    private boolean place(Eye e, boolean all) {
        boolean any = false;
        for (int r = RINGS - 1; r >= 0; r--) {
            int ci = (int) Math.floor(e.z / cell(r)), cj = (int) Math.floor(e.x / cell(r)), half = FarRing.CELLS / 2;
            if (!all && Math.abs(ci - ringI[r] - half) <= LOOSE && Math.abs(cj - ringJ[r] - half) <= LOOSE) continue;
            int i = Math.floorDiv(ci - half + SNAP / 2, SNAP) * SNAP, j = Math.floorDiv(cj - half + SNAP / 2, SNAP) * SNAP;
            if (!all && i == ringI[r] && j == ringJ[r]) continue;
            ringI[r] = i;
            ringJ[r] = j;
            stale.accumulateAndGet(1 << r, (x, y) -> x | y);
            any = true;
        }
        if (any) placed = new int[][]{ringI.clone(), ringJ.clone()};
        return any;
    }

    /** One step of the picture: rings placed, new ground taken in, what is on its way moved on. */
    void step(double seconds) {
        Eye e = eye;
        FarRing[] before = rings;
        boolean moved = place(e, placed == null), change = moved | moving | before.length == 0;
        // (before the tiles are read: one that comes in while they are is seen in the next step)
        int anew = stale.getAndSet(0);
        if (!change && anew == 0) return;
        moving = false;
        FarRing[] now = new FarRing[RINGS];
        int n = FarRing.CORNERS;
        // a ring that has moved on uncovers ground of the next one and covers some: all of them start from the last picture
        if (moved && before.length > 0) for (int r = 0; r < RINGS; r++) shown[r] = drawn(before, r);
        for (int r = RINGS - 1; r >= 0; r--) {
            FarRing outer = r + 1 < RINGS ? now[r + 1] : null, ring = new FarRing(ringI[r], ringJ[r], cell(r));
            boolean same = !moved && before.length > 0 && (outer == null || outer == before[r + 1]);
            if ((anew >> r & 1) != 0 || target[r] == null) {
                float[] h = new float[n * n], w = FarRing.sea();
                int[] c = new int[n * n];
                fill(r, h, w, c);
                same &= Arrays.equals(h, target[r]) && Arrays.equals(w, water[r]) && Arrays.equals(c, colour[r]);
                target[r] = h;
                water[r] = w;
                colour[r] = c;
            }
            boolean first = shown[r] == null;
            if (first) shown[r] = target[r].clone();
            float[] s = shown[r], t = target[r];
            for (int k = 0; k < n * n && moved; k++) if (Float.isNaN(s[k])) s[k] = t[k];
            if (!first) same &= !approach(ring, s, t, e, seconds);
            if (same) {
                now[r] = before[r];
                continue;
            }
            ring.join(s, water[r], colour[r], outer);
            now[r] = ring;
        }
        rings = now;
    }

    /** What the last picture had at the corners of a ring where it lies now: from the finest ring there was; NaN where none was. */
    private float[] drawn(FarRing[] before, int ring) {
        int n = FarRing.CORNERS;
        float[] out = new float[n * n];
        Arrays.fill(out, Float.NaN);
        for (int q = RINGS - 1; q >= 0; q--) {   // (the finer ones over the coarser ones)
            FarRing f = before[q];
            int fine = Math.max(0, ring - q), coarse = Math.max(0, q - ring);
            for (int a = 0; a < n; a++) {
                int i = ringI[ring] + a;
                for (int b = 0; b < n; b++) {
                    int j = ringJ[ring] + b;
                    if (coarse == 0) {
                        int u = (i << fine) - f.i0, v = (j << fine) - f.j0;
                        if (u >= 0 && v >= 0 && u < n && v < n) out[a * n + b] = f.height[u * n + v];
                    } else {
                        double u = (double) i / (1 << coarse) - f.i0, v = (double) j / (1 << coarse) - f.j0;
                        if (u >= 0 && v >= 0 && u <= FarRing.CELLS && v <= FarRing.CELLS) out[a * n + b] = f.between(u, v);
                    }
                }
            }
        }
        return out;
    }

    /** Moves the ground shown towards where it is to be; whether anything moved. */
    private boolean approach(FarRing ring, float[] s, float[] t, Eye e, double seconds) {
        int n = FarRing.CORNERS, w = FarRing.PATCH;
        double around = ring.cell * w * 0.75;
        boolean any = false;
        for (int a = 0; a < FarRing.PATCHES; a++) {
            for (int b = 0; b < FarRing.PATCHES; b++) {
                double px = ring.x0() + (b + 0.5) * w * ring.cell, pz = ring.z0() + (a + 0.5) * w * ring.cell;
                double to0 = Math.hypot(px - e.x, pz - e.z), d = Math.max(e.near, to0 - around);
                float most = to0 + around > e.near && e.sees(px, pz, around) ? (float) (d * STEP * Math.min(seconds, 2)) : Float.MAX_VALUE;
                // (each corner belongs to one patch; the last row and column to the last patches)
                for (int r = a * w; r < (a + 1) * w + (a == FarRing.PATCHES - 1 ? 1 : 0); r++) {
                    for (int c = b * w; c < (b + 1) * w + (b == FarRing.PATCHES - 1 ? 1 : 0); c++) {
                        int k = r * n + c;
                        float to = t[k] - s[k];
                        if (to == 0) continue;
                        any = true;
                        if (Math.abs(to) <= most) {
                            s[k] = t[k];
                        } else {
                            s[k] += Math.copySign(most, to);
                            moving = true;
                        }
                    }
                }
            }
        }
        return any;
    }

    /** The ground of a ring from the best tiles there are, corner by corner. */
    private void fill(int ring, float[] height, float[] water, int[] colour) {
        int n = FarRing.CORNERS;
        int[] levels = ring < REAL ? new int[]{ring, 3, FarGround.COARSE} : ring == REAL ? new int[]{3, FarGround.COARSE} : new int[]{FarGround.COARSE};
        // (finer or coarser finished ground does as well while its own is not there)
        if (ring == 1) levels = new int[]{1, 2, 3, FarGround.COARSE};
        if (ring == 0) levels = new int[]{0, 1, 2, 3, FarGround.COARSE};
        FarColours.Paint colours = paint;
        Sampler[] from = new Sampler[levels.length];
        for (int l = 0; l < levels.length; l++) from[l] = new Sampler(levels[l], colours);
        FarSnow white = snow;
        Cold cold = new Cold(white);
        int snowRgb = colours == null ? FarColours.SNOW : colours.snow();
        double metres = world.metresPerPixel();
        for (int r = 0, k = 0; r < n; r++) {
            double pi = (double) (ringI[ring] + r) * (1 << ring);
            for (int c = 0; c < n; c++, k++) {
                double pj = (double) (ringJ[ring] + c) * (1 << ring);
                for (Sampler s : from) {
                    if (!s.at(pi, pj, this, height, water, colour, k)) continue;
                    if (white != null && s.dry) {
                        double share = white.cover(pj * metres, pi * metres, s.metres, cold.at(pi, pj));
                        if (share > 0.01) colour[k] = whiten(colour[k], snowRgb, share);
                    }
                    break;
                }
            }
        }
    }

    /** Ground under snow; woods hold less of it in view (shares as on the explorer's satellite map). */
    private static int whiten(int colour, int snow, double share) {
        double dark = 0.3 * (colour >> 16 & 255) + 0.59 * (colour >> 8 & 255) + 0.11 * (colour & 255);
        float w = (float) (share * (dark < 0.22 * 255 ? 0.45 : 0.92)), g = 1 - w;
        return colour & 0xff000000 | FarColours.pack(g * FarColours.linear(colour >> 16) + w * FarColours.linear(snow >> 16),
                g * FarColours.linear(colour >> 8) + w * FarColours.linear(snow >> 8), g * FarColours.linear(colour) + w * FarColours.linear(snow));
    }

    /** The day's temperature taken down to the sea, between the coarse cells. */
    private final class Cold {
        private final FarSnow snow;
        private final int side = FarGround.side(FarGround.COARSE);
        private long id = Long.MIN_VALUE;
        private float[] cells;

        Cold(FarSnow snow) {
            this.snow = snow;
        }

        /** NaN where no climate is known. */
        double at(double pi, double pj) {
            double step = 1 << FarGround.COARSE, u = pi / step - 0.5, v = pj / step - 0.5, sum = 0, weight = 0;
            int i = (int) Math.floor(u), j = (int) Math.floor(v);
            for (int q = 0; q < 4; q++) {
                int a = i + (q >> 1), b = j + (q & 1), ti = Math.floorDiv(a, side), tj = Math.floorDiv(b, side);
                long want = id(FarGround.COARSE, ti, tj);
                if (want != id) {
                    id = want;
                    FarTile t = tiles.get(want);
                    double cell = step * world.metresPerPixel();
                    cells = t == null ? null : snow.seaLevel(want, t, ti * side * cell, cell);
                }
                double w = ((q & 2) == 0 ? 1 - u + i : u - i) * ((q & 1) == 0 ? 1 - v + j : v - j);
                if (cells == null || w <= 0) continue;
                weight += w;
                sum += w * cells[Math.floorMod(a, side) * side + Math.floorMod(b, side)];
            }
            return weight > 0 ? sum / weight : Double.NaN;
        }
    }

    /** Reads one level of tiles between its points (Catmull-Rom, as the game does for its own ground). */
    private static final class Sampler {
        final int level, side;
        final double step;
        private long id = Long.MIN_VALUE;
        private FarTile tile;
        private final FarColours.Paint paint;
        /** What {@link #at} found last: metres over the sea, and whether it is land, for the most part without water. */
        double metres;
        boolean dry;

        Sampler(int level, FarColours.Paint paint) {
            this.paint = paint;
            this.level = level;
            this.side = FarGround.side(level);
            this.step = 1 << level;
        }

        private FarTile tile(FarLand land, int i, int j) {
            long want = id(level, Math.floorDiv(i, side), Math.floorDiv(j, side));
            if (want != id) {
                id = want;
                tile = land.tiles.get(want);
            }
            return tile;
        }

        /** The ground at a place counted in the model's points; false where a tile is missing. */
        boolean at(double pi, double pj, FarLand land, float[] height, float[] water, int[] colour, int k) {
            double u = pi / step - 0.5, v = pj / step - 0.5;
            int i = (int) Math.floor(u), j = (int) Math.floor(v);
            double fu = u - i, fv = v - j, h = 0;
            int c = -1;
            // how much of the land here is under water, how much in the wider square around, and the water's surface
            double near = -1, wet = 0, wide = 0, top = 0, has = 0;
            for (int a = -1; a < 3; a++) {
                double wa = weight(a, fu);
                for (int b = -1; b < 3; b++) {
                    FarTile t = tile(land, i + a, j + b);
                    if (t == null) return false;
                    double w = wa * weight(b, fv);
                    int p = Math.floorMod(i + a, side) * side + Math.floorMod(j + b, side);
                    h += w * t.metres()[p];
                    FarTile.Water of = t.water();
                    double under = of == null ? 0 : (of.share()[p] & 255) / 255.0;
                    if (under > 0) {
                        wide += under / 16;
                        double mine = a >> 1 != 0 || b >> 1 != 0 ? 0 : (a == 0 ? 1 - fu : fu) * (b == 0 ? 1 - fv : fv), part = mine * under;
                        has += mine;
                        wet += part;
                        top += part * land.world.waterOverSea(of.surface()[p]);
                    }
                    // (the colour of dry land, if there is some)
                    if (w * (1.01 - under) > near + 1e-9 && t.colour()[p] >= 0) {
                        near = w * (1.01 - under);
                        c = paint == null ? t.colour()[p] : paint.of(t.biome() == null ? -1 : t.biome()[p] & 255, t.colour()[p]);
                    }
                }
            }
            metres = h;
            dry = h > 0 && wet < 0.5;
            double ground = land.world.blocksOverSea(h);
            int seen = h <= 0 || c < 0 ? BED : c;
            if (wet > 1e-6) {
                float level = (float) (top / wet);
                water[k] = level;
                if (wet >= 0.5 && wide >= WIDE) {
                    // a lake, or a river at least about two cells across: its surface over its bed
                    ground = Math.min(ground, level - DEPTH);
                    seen = MUD;
                } else if (h > 0 || has >= 0.5) {
                    // beside it, or a river too narrow for corners so far apart: painted, no lower than the water (its channel is
                    // cut down to the sea's level in the 30 m blocks of the tiles; at a river's mouth the sea's bed stays as it is)
                    ground = Math.max(ground, level + ASHORE);
                    seen = FarRing.mix(seen, FRESH, wet);
                }
            }
            height[k] = (float) ground;
            colour[k] = FarRing.SOFT << 24 | seen;
            return true;
        }

        private static double weight(int a, double f) {
            double x = Math.abs(a - f);
            return x < 1 ? (1.5 * x - 2.5) * x * x + 1 : x < 2 ? ((-0.5 * x + 2.5) * x - 4) * x + 2 : 0;
        }
    }

    /** The beds of the sea and of lakes, and the water of rivers too narrow to have a surface of their own. */
    private static final int BED = 0xB9AC82, MUD = 0x6E6850, FRESH = 0x2C4F63;
    /** From which share of the 4 x 4 cells around a corner its water is wide enough to be drawn as such. */
    private static final double WIDE = 0.37;
    /** A lake's bed is so far under its surface at least, dry land beside it so far over it (blocks). */
    private static final double DEPTH = 0.5, ASHORE = 0.3;
}
