package com.github.xandergos.terraindiffusionmc.client.far;

import com.github.xandergos.terraindiffusionmc.explorer.FarGround;
import com.github.xandergos.terraindiffusionmc.far.FarSlope;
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
 * The rings of far land around the player, filled in the background: first the mean heights of the coarse cells for the outer
 * rings, then the real ground from the middle outwards. Tiles are made one at a time, behind everything else the terrain
 * models have to do; a thread of its own keeps the rings around the player meanwhile, however long a tile takes.
 * <p>
 * <b>Better nothing than a wall.</b> The coarse cells (7.7 km) may lie a kilometre over or under the ground that belongs there:
 * they are shown beyond the rings of real ground alone, never in place of a tile that is not made yet. There is nothing there
 * until it is (NaN in the rings). A finer tile goes over into the coarser ground beside it within {@link #BLEND} of its points,
 * and water is shown only where the finest tile there says so, at its height.
 * <p>
 * <b>One ground turns into another as a whole.</b> When better ground arrives, all of a ring goes over from what is shown to
 * what is to be shown in {@link #CHANGE} seconds, every corner by the same share: each picture on the way is a mean of two
 * grounds that fit together in themselves. (Until 29 December every patch moved at a speed of its own, from the sea's level up
 * where nothing had been: walls stood between them, and the water over them, for up to hours.)
 */
final class FarLand {
    /** Rings, from cells of one point of the terrain model (30 m) to 64 of them (1.9 km). */
    static final int RINGS = 7;
    /** Up to this ring the ground is real; beyond it is the coarse cells' mean. */
    private static final int REAL = 3;
    private static final int ALL = (1 << RINGS) - 1;
    /** How far the player may be from a ring's middle (cells) before it moves on; it moves by two patches of its own. */
    private static final int LOOSE = 40, SNAP = 2 * FarRing.PATCH;
    /** Seconds in which better ground takes the place of what was shown. */
    private static final double CHANGE = 6;
    private static final long PAUSE_MILLIS = 1000, AGAIN_MILLIS = 200;

    /** The player as the drawing last saw it. */
    record Eye(double x, double y, double z) {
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
     * Tiles that could not be made (a full disk, a drive that is away): they are left out, coarser real ground shows in their
     * place, or nothing if there is none, and they are asked for again at the time given here, later and later up to {@link #RETRY_MOST}. Where there is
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
    /** Where the ground of each ring is to be, and where it is on the way there (before the rings are joined); NaN where there is none. */
    private final float[][] target = new float[RINGS][], shown = new float[RINGS][];
    private final int[][] colour = new int[RINGS][];
    /** The trees ({@link FarWoods#pack}), and the paint they were made with. */
    private final int[][] wood = new int[RINGS][];
    private final FarColours.Paint[] painted = new FarColours.Paint[RINGS];
    /** The water's surface ({@link FarRing#water}). */
    private final float[][] water = new float[RINGS][];
    /** Where coarser ground stands in for the ring's own ({@link FarRing#standing}): as the ground is to be, and as it is shown. */
    private final byte[][] standIn = new byte[RINGS][], standing = new byte[RINGS][];
    /** Rings to be filled anew, a bit each. */
    private final AtomicInteger stale = new AtomicInteger();
    /** Where the rings lie, for the thread that fetches: rows, columns. */
    private volatile int[][] placed;
    /** Seconds until each ring shows what it is to show (0: it does). */
    private final double[] left = new double[RINGS];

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
        // (the smooth ground carries all the finer one: where the inner two rings lie it comes before that)
        int[] levels = {FarGround.COARSE, REAL, 0, 1, 2};
        double inner = cell(1) * FarRing.CELLS / 2;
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
                    double away = Math.hypot(Math.max(0, Math.abs((tj + 0.5) * w - e.x) - w / 2), Math.max(0, Math.abs((ti + 0.5) * w - e.z) - w / 2));
                    double d = away + 1e9 * (level == REAL && away > inner ? 3.5 : rank);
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
            // (the coarse cells' climate gives every ring its snow; finished ground shows in its own ring and those further in)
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
        boolean moved = place(e, placed == null), change = moved | before.length == 0;
        for (double l : left) change |= l > 0;
        // (before the tiles are read: one that comes in while they are is seen in the next step)
        int anew = stale.getAndSet(0);
        if (!change && anew == 0) return;
        FarRing[] now = new FarRing[RINGS];
        int n = FarRing.CORNERS;
        // a ring that has moved on uncovers ground of the next one and covers some: all of them start from the last picture
        if (moved && before.length > 0) for (int r = 0; r < RINGS; r++) shown[r] = drawn(before, r);
        for (int r = RINGS - 1; r >= 0; r--) {
            FarRing outer = r + 1 < RINGS ? now[r + 1] : null, ring = new FarRing(ringI[r], ringJ[r], cell(r));
            boolean same = !moved && before.length > 0 && (outer == null || outer == before[r + 1]);
            if ((anew >> r & 1) != 0 || target[r] == null) {
                float[] h = new float[n * n], w = FarRing.sea();
                int[] c = new int[n * n], trees = new int[n * n];
                FarColours.Paint with = paint;
                byte[] s = new byte[n * n], old = standing[r];
                fill(r, h, w, c, trees, s, with);
                if (!Arrays.equals(h, target[r])) left[r] = CHANGE;
                standIn[r] = s;
                // (until the finer ground has taken its place the coarser one is what is seen)
                standing[r] = s;
                if (left[r] > 0 && !moved && old != null) {
                    standing[r] = s.clone();
                    for (int k = 0; k < s.length; k++) standing[r][k] = (byte) Math.max(s[k], old[k]);
                }
                same &= left[r] == 0 && Arrays.equals(w, water[r]) && Arrays.equals(c, colour[r]) && Arrays.equals(trees, wood[r]) && with == painted[r];
                target[r] = h;
                water[r] = w;
                colour[r] = c;
                wood[r] = trees;
                painted[r] = with;
            }
            if (moved) left[r] = CHANGE;
            if (shown[r] == null) shown[r] = target[r].clone();
            if (left[r] > 0) same &= !approach(r, seconds);
            if (left[r] == 0 && standing[r] != standIn[r]) {
                standing[r] = standIn[r];
                same = false;
            }
            if (same) {
                now[r] = before[r];
                continue;
            }
            ring.standing = any(standing[r]) ? standing[r] : null;
            ring.woods(wood[r], painted[r], outer);
            ring.join(shown[r], over(water[r], shown[r], target[r]), colour[r], outer);
            now[r] = ring;
        }
        rings = now;
    }

    private static boolean any(byte[] of) {
        for (byte b : of) if (b != 0) return true;
        return false;
    }

    /** The water that is shown: a lake comes when its bed and its shore have arrived where they are to be, else it would stand over the land like a wall. */
    private static float[] over(float[] water, float[] shown, float[] target) {
        float sea = (float) FarWorld.SEA;
        float[] out = water;
        for (int k = 0; k < water.length; k++) {
            if (water[k] == sea || !(Math.abs(shown[k] - target[k]) > ARRIVED)) continue;
            if (out == water) out = water.clone();
            out[k] = sea;
        }
        return out;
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
    private boolean approach(int ring, double seconds) {
        float[] s = shown[ring], t = target[ring];
        if (Arrays.equals(s, t)) {
            left[ring] = 0;
            return false;
        }
        // (land that appears, or goes, does it at once, and with it all of the ring: what was there already has a border that fits it then)
        boolean all = seconds >= left[ring];
        for (int k = 0; k < s.length && !all; k++) all = Float.isNaN(s[k]) != Float.isNaN(t[k]);
        if (all) {
            System.arraycopy(t, 0, s, 0, s.length);
            left[ring] = 0;
            return true;
        }
        float share = (float) (seconds / left[ring]);
        for (int k = 0; k < s.length; k++) s[k] += share * (t[k] - s[k]);
        left[ring] -= seconds;
        return true;
    }

    /**
     * The ground of a ring, corner by corner: the smooth ground, and over it what there is of finer ground, each going over into
     * the coarser one under it within {@link #BLEND} from where it ends. Without the smooth ground there is nothing (NaN), so no
     * tile ever ends in the open or against another one of a different height; only the open sea is known without it.
     */
    private void fill(int ring, float[] height, float[] water, int[] colour, int[] wood, byte[] standing, FarColours.Paint colours) {
        int n = FarRing.CORNERS;
        // (the coarse cells only where the rings of real ground end)
        Sampler under = new Sampler(ring > REAL ? FarGround.COARSE : REAL, colours);
        Sampler rough = ring > REAL ? null : new Sampler(FarGround.COARSE, colours);
        Sampler[] over = new Sampler[Math.max(0, REAL - ring)];
        for (int l = 0; l < over.length; l++) over[l] = new Sampler(ring + l, colours);
        double[] share = new double[over.length];
        FarSnow white = snow;
        Cold cold = new Cold(white);
        for (int r = 0, k = 0; r < n; r++) {
            double pi = (double) (ringI[ring] + r) * (1 << ring);
            for (int c = 0; c < n; c++, k++) {
                double pj = (double) (ringJ[ring] + c) * (1 << ring);
                height[k] = Float.NaN;
                colour[k] = FarRing.SOFT << 24;
                // (the finest that covers all under it is where to begin; where it is all there is, nothing else is read)
                if (!under.covers(pi, pj, this)) {
                    if (rough != null && rough.covers(pi, pj, this) && rough.open(pi, pj, this)) {
                        rough.read(pi, pj, this, white, cold);
                        height[k] = rough.ground;
                        colour[k] = rough.colour;
                        wood[k] = rough.wood;
                    }
                    continue;
                }
                int first = 0;
                while (first < over.length && (share[first] = over[first].covers(pi, pj, this) ? over[first].inside(pi, pj, this) : 0) < 1) first++;
                standing[k] = (byte) (first == 0 ? 0 : first < over.length ? FarRing.ROUGH : FarRing.SMOOTH);
                Sampler s = first == over.length ? under : over[first];
                s.read(pi, pj, this, white, cold);
                // (where no water can be shown, the ground is what is seen from above: the water of a deep lake painted on it)
                float h = s.ground, level = s.level, top = s.top();
                int seen = s.colour, above = s.above();
                for (int l = first - 1; l >= 0; l--) {
                    double w = share[l];
                    if (w <= 0) continue;
                    s = over[l];
                    s.read(pi, pj, this, white, cold);
                    h = (float) (w * s.ground + (1 - w) * h);
                    top = (float) (w * s.top() + (1 - w) * top);
                    seen = FarRing.mix(seen, s.colour, w);
                    above = FarRing.mix(above, s.above(), w);
                    // (between two heights of the ground no water fits both, but the same lake in both)
                    if (level != s.level) level = Float.NaN;
                }
                height[k] = Float.isNaN(level) ? top : h;
                colour[k] = Float.isNaN(level) ? above : seen;
                wood[k] = top > h + 0.01f && Float.isNaN(level) ? 0 : s.wood;
                if (!Float.isNaN(level)) water[k] = level;
            }
        }
    }

    /** Ground under snow; woods hold less of it in view (shares as on the explorer's satellite map). */
    static int whiten(int colour, int snow, double share) {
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
        final int size, side;
        final double step;
        private long id = Long.MIN_VALUE;
        private FarTile tile;
        private final FarColours.Paint paint;
        /** What {@link #at} found last: metres over the sea, and whether it is land, for the most part without water. */
        double metres;
        boolean dry;
        /** The slope there (rise over run). */
        double slope;
        /** The ground and, NaN where there is none, the water's surface (blocks over the sea); the colour, with what lies there. */
        float ground, level;
        int colour;
        /** The trees there ({@link FarWoods#pack}). */
        int wood;

        Sampler(int level, FarColours.Paint paint) {
            this.paint = paint;
            this.size = level;
            this.side = FarGround.side(level);
            this.step = 1 << level;
        }

        private FarTile tile(FarLand land, int i, int j) {
            long want = id(size, Math.floorDiv(i, side), Math.floorDiv(j, side));
            if (want != id) {
                id = want;
                tile = land.tiles.get(want);
            }
            return tile;
        }

        /** How far a place that it {@link #covers} lies from the next one that it does not: 0 there, 1 from {@link #BLEND} points on. */
        double inside(double pi, double pj, FarLand land) {
            double u = pi / step - 0.5, v = pj / step - 0.5, best = BLEND;
            int i = (int) Math.floor(u), j = (int) Math.floor(v), ti = Math.floorDiv(i, side), tj = Math.floorDiv(j, side);
            double r = u - (double) ti * side, c = v - (double) tj * side;
            // (it needs one point before the place and two after it)
            double[] down = {r - 1, 0, side - 2 - r}, right = {c - 1, 0, side - 2 - c};
            for (int a = -1; a <= 1; a++) {
                for (int b = -1; b <= 1; b++) {
                    double d = Math.max(down[a + 1], right[b + 1]);
                    if (d < best && !land.tiles.containsKey(id(size, ti + a, tj + b))) best = d;
                }
            }
            double w = Math.max(0, best) / BLEND;
            return w * w * (3 - 2 * w);
        }

        /** Whether all the tiles are there that the ground at a place (counted in the model's points) is read from. */
        boolean covers(double pi, double pj, FarLand land) {
            int i = (int) Math.floor(pi / step - 0.5), j = (int) Math.floor(pj / step - 0.5);
            return tile(land, i - 1, j - 1) != null && tile(land, i + 2, j + 2) != null && tile(land, i - 1, j + 2) != null && tile(land, i + 2, j - 1) != null;
        }

        /** Whether all is deep sea around a place it {@link #covers}: no point of the 4 x 4 is higher than {@link #OPEN}. */
        boolean open(double pi, double pj, FarLand land) {
            int i = (int) Math.floor(pi / step - 0.5), j = (int) Math.floor(pj / step - 0.5);
            for (int a = i - 1; a <= i + 2; a++) {
                for (int b = j - 1; b <= j + 2; b++) {
                    if (!(tile(land, a, b).metres()[Math.floorMod(a, side) * side + Math.floorMod(b, side)] < OPEN)) return false;
                }
            }
            return true;
        }

        /** What is seen from above: the ground or the water over it, and its colour. */
        float top() {
            return level > ground ? level : ground;
        }

        int above() {
            return level > ground ? FarRing.SOFT << 24 | FRESH : colour;
        }

        /** The ground at a place it {@link #covers}, with its water and its colour under the snow of now. */
        void read(double pi, double pj, FarLand land, FarSnow white, Cold cold) {
            at(pi, pj, land);
            if (!dry) {
                wood = 0;
                return;
            }
            // (steep ground is rock, and no snow lies there: the rule of the blocks)
            double metre = land.world.metresPerPixel(), bare = FarSlope.bare(size, slope / metre);
            if (bare > 0.01) colour = FarRing.mix(colour, FarRing.SOFT << 24 | (paint == null ? FarColours.ROCK : paint.rock()), bare);
            wood = FarWoods.pack(biome, Math.max(bare, Math.min(1, 3 * wetness)), 0);
            if (white == null) return;
            double part = (1 - bare) * white.cover(pj * metre, pi * metre, metres, cold.at(pi, pj));
            wood = FarWoods.pack(biome, Math.max(bare, Math.min(1, 3 * wetness)), part);
            if (part > 0.01) colour = whiten(colour, paint == null ? FarColours.SNOW : paint.snow(), part);
        }

        /** The biome (0: not known), and the share of the ground under water. */
        private int biome;
        private double wetness;

        private void at(double pi, double pj, FarLand land) {
            double u = pi / step - 0.5, v = pj / step - 0.5;
            int i = (int) Math.floor(u), j = (int) Math.floor(v);
            double fu = u - i, fv = v - j, h = 0, down = 0, right = 0;
            int c = -1;
            biome = 0;
            // how much of the land here is under water, how much in the wider square around, and the water's surface
            double near = -1, wet = 0, wide = 0, top = 0, has = 0;
            for (int a = -1; a < 3; a++) {
                double wa = weight(a, fu), da = rise(a, fu);
                for (int b = -1; b < 3; b++) {
                    FarTile t = tile(land, i + a, j + b);
                    double wb = weight(b, fv), w = wa * wb;
                    int p = Math.floorMod(i + a, side) * side + Math.floorMod(j + b, side);
                    float m = t.metres()[p];
                    h += w * m;
                    down += da * wb * m;
                    right += wa * rise(b, fv) * m;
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
                        biome = t.biome() != null ? t.biome()[p] & 255 : paint == null ? 0 : paint.guess(t.colour()[p]);
                        c = paint == null ? t.colour()[p] : paint.of(biome == 0 ? -1 : biome, t.colour()[p]);
                    }
                }
            }
            metres = h;
            slope = Math.hypot(down, right) / step;
            dry = h > 0 && wet < 0.5;
            wetness = wet;
            double ground = land.world.blocksOverSea(h);
            level = Float.NaN;
            int seen = h <= 0 || c < 0 ? BED : c;
            if (wet > 1e-6) {
                level = (float) (top / wet);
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
            this.ground = (float) ground;
            colour = FarRing.SOFT << 24 | seen;
        }

        private static double weight(int a, double f) {
            double x = Math.abs(a - f);
            return x < 1 ? (1.5 * x - 2.5) * x * x + 1 : x < 2 ? ((-0.5 * x + 2.5) * x - 4) * x + 2 : 0;
        }

        /** How {@link #weight} grows with {@code f}. */
        private static double rise(int a, double f) {
            double x = Math.abs(f - a), r = x < 1 ? (4.5 * x - 5) * x : x < 2 ? (-1.5 * x + 5) * x - 4 : 0;
            return f < a ? -r : r;
        }
    }

    /** The beds of the sea and of lakes, and the water of rivers too narrow to have a surface of their own. */
    private static final int BED = 0xB9AC82, MUD = 0x6E6850;
    static final int FRESH = 0x2C4F63;
    /** From which share of the 4 x 4 cells around a corner its water is wide enough to be drawn as such. */
    private static final double WIDE = 0.37;
    /** So many of its points from the next place without it a tile is what is shown, and nothing of the coarser ground there. */
    private static final double BLEND = 32;
    /** Coarse cells whose mean is lower than this (metres) are open sea. */
    private static final double OPEN = -100;
    /** Ground so near to where it is to be (blocks) may have its water. */
    private static final float ARRIVED = 0.1f;
    /** A lake's bed is so far under its surface at least, dry land beside it so far over it (blocks). */
    private static final double DEPTH = 0.5, ASHORE = 0.3;
}
