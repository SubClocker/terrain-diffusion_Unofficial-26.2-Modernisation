package com.github.xandergos.terraindiffusionmc.client.surf;

import com.github.xandergos.terraindiffusionmc.hydro.RiverHydraulics;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Keeps the wakes of whatever stands in the rivers around the player ready for the picture. The client thread reads the
 * top layer of the running water from the chunks, a few a tick, those near the player twice a second, so that a pier just
 * built has its wake within a second; only a chunk that reads otherwise than before leads to more. A thread of its own then
 * finds the things ({@link WakeObstacles}) and draws the squares they reach anew ({@link WakeField}); each square knows
 * what it was drawn from and is left alone while that stays the same.
 */
final class Wakes {
    /** Squares in the picture on each axis: a torus of {@link #SPAN} blocks round the viewer. */
    static final int TILES = 8, SPAN = TILES * WakeField.TILE;
    /** How far from the viewer the picture holds for certain (blocks). */
    static final int REACH = 56;
    /** Chunks read on each axis: a wake comes from up to {@link WakeField#DOWN} blocks up the river. */
    private static final int CHUNKS = 14, HALF = CHUNKS / 2;
    /** The most things looked after, the nearest first. */
    private static final int MOST = 400;
    private static final int NEAR = 2, NEAR_TICKS = 10, FAR_TICKS = 300, DRY_TICKS = 100;

    /** What a chunk's columns hold; never changed once made. */
    private static final class Cells {
        final byte[] kind = new byte[256];
        /** The current at mean flow (m/s) and the depth (blocks). */
        final float[] u = new float[256], v = new float[256], depth = new float[256];
        /** Six for each {@link WakeObstacles#BLOCK}: x0, x1, z0, z1, draft, rise; the first of a bump is the water over it. */
        final float[] box = new float[256 * 6];
        boolean water;
        int hash;

        void seal() {
            hash = Arrays.hashCode(kind) * 31 + Arrays.hashCode(box);
            hash = hash * 31 + Arrays.hashCode(depth);
            hash = hash * 31 + Arrays.hashCode(u) * 17 + Arrays.hashCode(v);
        }
    }

    private static final class Seen {
        Cells cells;
        long tick;
    }

    /** A square for the texture: null texels, nothing there any more. */
    static final class Ready {
        final int tx, tz;
        final WakeField.Tile tile;

        Ready(int tx, int tz, WakeField.Tile tile) {
            this.tx = tx;
            this.tz = tz;
            this.tile = tile;
        }
    }

    private static final ScheduledExecutorService WORK = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "Terrain Diffusion wakes");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 2);
        return t;
    });

    // client thread
    private static final Long2ObjectOpenHashMap<Seen> CHUNKS_SEEN = new Long2ObjectOpenHashMap<>();
    private static Future<?> job;
    private static boolean changed;
    private static int jobX = Integer.MIN_VALUE, jobZ;
    private static float jobFlood, jobStrength;
    private static int far;

    // the worker's
    private static WakeField field;
    /** What each square of the torus was drawn from: its place and the things' prints. */
    private static final long[] PRINT = new long[TILES * TILES];
    /** The squares that run from what they showed into what they are to show, in this time (ns), a step at a time. */
    private static final Fade[] FADES = new Fade[TILES * TILES];
    private static final long FADE = 800_000_000L, FADE_STEP = 50_000_000L;
    private static long faded;
    private static boolean fading;

    /** A square that changes while it is seen: as the river rises and runs faster, or when something is built in it. */
    private static final class Fade {
        final int tx, tz;
        final long since = System.nanoTime();
        final WakeField.Tile from, to, now = new WakeField.Tile();
        boolean begun;

        Fade(int tx, int tz, WakeField.Tile from, WakeField.Tile to) {
            this.tx = tx;
            this.tz = tz;
            this.from = from;
            this.to = to;
        }
    }

    // between them and the render thread
    private static final ConcurrentLinkedQueue<Ready> READY = new ConcurrentLinkedQueue<>();
    private static volatile int epoch;
    /** The squares for the mesh without a shader pack; replaced as a whole. */
    private static volatile Ready[] picture = new Ready[TILES * TILES];

    /** For the measurements: how long the last search and drawing took (ns), and for how many things and squares. */
    static volatile long searchNanos, drawNanos, readNanos;
    static volatile int things, drawn;

    private Wakes() {
    }

    static void reset() {
        CHUNKS_SEEN.clear();
        jobX = Integer.MIN_VALUE;
        changed = false;
        epoch++;
        int e = epoch;
        WORK.execute(() -> {
            Arrays.fill(PRINT, 0);
            Arrays.fill(FADES, null);
            picture = new Ready[TILES * TILES];
            READY.clear();
        });
    }

    private static boolean prepared;

    /** Makes the wave patterns of the usual rocks ready while there is time, once a session: 0.7 s of the worker's. */
    static void prepare() {
        if (prepared) return;
        prepared = true;
        WORK.execute(Wakes::another);
    }

    private static void another() {
        if (field == null) field = new WakeField();
        // (one at a time: a picture that is asked for meanwhile comes first)
        if (field.prepare()) WORK.execute(Wakes::another);
    }

    /** The next square to upload, null when there is none. Render thread. */
    static Ready next() {
        return READY.poll();
    }

    /** The first of the {@link #TILES} squares on an axis for a viewer at block {@code at}. */
    static int first(int at) {
        return Math.floorDiv(at + SPAN / 2 - REACH, WakeField.TILE) - TILES / 2;
    }

    /** Once a client tick while a river's surface is shown. */
    static void tick(ClientLevel level, double x, double z, float flood, float strength, long tick) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z), cx = bx >> 4, cz = bz >> 4;
        long t0 = System.nanoTime();
        look(level, cx, cz, tick);
        readNanos = System.nanoTime() - t0;
        if (job != null && !job.isDone()) return;
        if (job != null) SurfManager.result(job);
        job = null;
        boolean moved = first(bx) != jobX || first(bz) != jobZ;
        boolean other = Math.abs(flood - jobFlood) > 0.03f * jobFlood || strength != jobStrength;
        if (!changed && !moved && !other) return;
        changed = false;
        jobX = first(bx);
        jobZ = first(bz);
        jobFlood = flood;
        jobStrength = strength;
        int x0 = cx - HALF, z0 = cz - HALF, tx = jobX, tz = jobZ, e = epoch;
        Cells[] all = new Cells[CHUNKS * CHUNKS];
        boolean any = false;
        for (int j = 0; j < CHUNKS; j++) {
            for (int i = 0; i < CHUNKS; i++) {
                Seen s = CHUNKS_SEEN.get(ChunkPos.pack(x0 + i, z0 + j));
                if (s == null) continue;
                all[j * CHUNKS + i] = s.cells;
                any |= s.cells != null && s.cells.water;
            }
        }
        float times = RiverHydraulics.floodSpeed(flood) * strength;
        boolean some = any;
        job = WORK.submit(() -> draw(some ? all : null, x0, z0, times, tx, tz, bx, bz, e));
    }

    // --- reading the blocks (client thread) ----------------------------------------------------------

    private static void look(ClientLevel level, int cx, int cz, long tick) {
        int budget = 6;
        // the chunks near the player, twice a second
        for (int dz = -NEAR; dz <= NEAR; dz++) {
            for (int dx = -NEAR; dx <= NEAR; dx++) {
                if (due(level, cx + dx, cz + dz, tick, NEAR_TICKS) && --budget <= 0) return;
            }
        }
        // the others in turn, those not seen yet first of all as they come
        for (int k = 0; k < CHUNKS * CHUNKS && budget > 0; k++) {
            far = (far + 1) % (CHUNKS * CHUNKS);
            if (due(level, cx + far % CHUNKS - HALF, cz + far / CHUNKS - HALF, tick, FAR_TICKS)) budget--;
        }
        if (CHUNKS_SEEN.size() > 800) {
            CHUNKS_SEEN.keySet().removeIf((long k) -> Math.abs(ChunkPos.getX(k) - cx) > HALF + 2 || Math.abs(ChunkPos.getZ(k) - cz) > HALF + 2);
        }
    }

    private static boolean due(ClientLevel level, int x, int z, long tick, int every) {
        long key = ChunkPos.pack(x, z);
        Seen s = CHUNKS_SEEN.get(key);
        if (s != null && tick - s.tick < (s.cells == null || !s.cells.water ? Math.max(every, DRY_TICKS) : every)) return false;
        LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
        if (chunk == null) return false;
        if (s == null) CHUNKS_SEEN.put(key, s = new Seen());
        // (not all of those near by in one tick)
        s.tick = tick - (every == NEAR_TICKS ? Math.floorMod(x * 3 + z * 7, 3) : 0);
        Cells c = read(level, chunk);
        if (s.cells == null ? c.water : s.cells.hash != c.hash) changed = true;
        s.cells = c;
        return true;
    }

    private static final RiverWater.Flow FLOW = new RiverWater.Flow();
    private static final int[] LEVEL = new int[256];
    private static final BlockPos.MutableBlockPos AT = new BlockPos.MutableBlockPos();
    private static final int DEEPEST = 7;

    /** The chunk's columns where a river runs. */
    private static Cells read(ClientLevel level, LevelChunk chunk) {
        Cells c = new Cells();
        int bx = chunk.getPos().getMinBlockX(), bz = chunk.getPos().getMinBlockZ();
        int[] tops = new int[4];
        for (int k = 0; k < 256; k++) {
            LEVEL[k] = Integer.MIN_VALUE;
            if (!RiverWater.flow(bx + (k & 15), bz + (k >> 4), FLOW)) {
                c.kind[k] = WakeObstacles.LAND;
                continue;
            }
            LEVEL[k] = FLOW.level;
            c.u[k] = FLOW.dx * FLOW.speed;
            c.v[k] = FLOW.dz * FLOW.speed;
            c.water = true;
            // where the water's top block is: within a block or so of what the hydraulics say
            for (int y = FLOW.level + 1; y >= FLOW.level - 2; y--) {
                BlockState b = state(level, chunk, k, y);
                if (b == null || !b.getFluidState().is(FluidTags.WATER)) continue;
                tops[y - FLOW.level + 2]++;
                break;
            }
        }
        if (!c.water) {
            c.seal();
            return c;
        }
        // a pier's column has no water: its level is that of the water round it, by rights the block under the flow's level
        // (the first of air). What most columns have, as beside a step some are off by one
        int shift = -1, sum = 0, runs = 0;
        for (int d = -2; d <= 1; d++) if (tops[d + 2] > tops[shift + 2]) shift = d;
        for (int k = 0; k < 256; k++) {
            if (LEVEL[k] == Integer.MIN_VALUE) continue;
            column(level, chunk, c, k, LEVEL[k] + shift);
            sum += LEVEL[k];
            runs++;
        }
        // still water beside the river (a lake, a harbour somebody dug) is not its bank
        int mean = Math.round(sum / (float) runs) + shift;
        for (int k = 0; k < 256; k++) {
            if (LEVEL[k] != Integer.MIN_VALUE) continue;
            BlockState b = state(level, chunk, k, mean);
            if (b != null && b.getFluidState().is(FluidTags.WATER)) c.kind[k] = WakeObstacles.UNKNOWN;
        }
        c.seal();
        return c;
    }

    private static BlockState state(ClientLevel level, LevelChunk chunk, int k, int y) {
        int i = y - level.getMinY() >> 4;
        LevelChunkSection[] s = chunk.getSections();
        return i < 0 || i >= s.length || y < level.getMinY() || s[i].hasOnlyAir() ? null : s[i].getBlockState(k & 15, y & 15, k >> 4);
    }

    private static VoxelShape shape(ClientLevel level, LevelChunk chunk, BlockState b, int k, int y) {
        return b == null || b.isAir() ? null : b.getCollisionShape(level, AT.set(chunk.getPos().getMinBlockX() + (k & 15), y, chunk.getPos().getMinBlockZ() + (k >> 4)));
    }

    /** One column: {@code y} is the block that holds the water's surface. */
    private static void column(ClientLevel level, LevelChunk chunk, Cells c, int k, int y) {
        BlockState b = state(level, chunk, k, y);
        if (b == null) return;
        boolean wet = b.getFluidState().is(FluidTags.WATER);
        VoxelShape s = shape(level, chunk, b, k, y);
        boolean solid = s != null && !s.isEmpty();
        if (!wet && !solid) {
            // the water's level is a block lower here (a step close by)
            BlockState low = state(level, chunk, k, y - 1);
            if (low == null || !low.getFluidState().is(FluidTags.WATER)) return;
            y--;
            b = low;
            wet = true;
            s = shape(level, chunk, b, k, y);
            solid = s != null && !s.isEmpty();
        }
        // how deep the water goes under it, and what lies there
        int deep = 0;
        for (int d = 1; d <= DEEPEST; d++) {
            BlockState q = state(level, chunk, k, y - d);
            if (q == null || !q.getFluidState().is(FluidTags.WATER)) break;
            VoxelShape t = shape(level, chunk, q, k, y - d);
            if (t != null && !t.isEmpty() && solid) break;   // (the thing goes on down)
            deep++;
        }
        c.depth[k] = SurfManager.SURFACE + deep;
        if (!solid) {
            c.kind[k] = WakeObstacles.WATER;
            return;
        }
        AABB box = s.bounds();
        if (box.maxY < SurfManager.SURFACE - 0.01) {
            // (a slab under water)
            c.kind[k] = wet ? WakeObstacles.BUMP : WakeObstacles.UNKNOWN;
            c.box[k * 6] = (float) (SurfManager.SURFACE - box.maxY);
            return;
        }
        if (box.maxX - box.minX < 0.05 || box.maxZ - box.minZ < 0.05) return;
        c.kind[k] = WakeObstacles.BLOCK;
        float top = (float) box.maxY;
        for (int d = 1; d <= 2 && top >= d - 0.01f; d++) {
            VoxelShape t = shape(level, chunk, state(level, chunk, k, y + d), k, y + d);
            if (t != null && !t.isEmpty()) top = Math.max(top, d + (float) t.bounds().maxY);
        }
        int o = k * 6;
        c.box[o] = (float) Math.max(0, box.minX);
        c.box[o + 1] = (float) Math.min(1, box.maxX);
        c.box[o + 2] = (float) Math.max(0, box.minZ);
        c.box[o + 3] = (float) Math.min(1, box.maxZ);
        // water under it: a deck that dips in by so much
        c.box[o + 4] = deep > 0 ? SurfManager.SURFACE - (float) box.minY : 99f;
        c.box[o + 5] = Math.min(3, top - SurfManager.SURFACE);
    }

    // --- drawing (the worker) -------------------------------------------------------------------------

    private static void draw(Cells[] all, int cx, int cz, float times, int tx0, int tz0, int px, int pz, int run) {
        if (field == null) field = new WakeField();
        long t0 = System.nanoTime();
        List<WakeObstacles.Thing> found = all == null ? List.of() : WakeObstacles.find(grid(all, cx, cz, times), px + 0.5, pz + 0.5, MOST);
        long t1 = System.nanoTime();
        searchNanos = t1 - t0;
        things = found.size();
        // each square's things; the nearest squares first
        List<int[]> order = new ArrayList<>();
        for (int j = 0; j < TILES; j++) for (int i = 0; i < TILES; i++) order.add(new int[]{tx0 + i, tz0 + j});
        order.sort(java.util.Comparator.comparingDouble(t -> Math.hypot(t[0] * 16 + 8 - px, t[1] * 16 + 8 - pz)));
        // what has come round the torus is no longer true: gone at once
        for (int[] t : order) {
            int slot = slot(t[0], t[1]);
            if (picture[slot] != null && (picture[slot].tx != t[0] || picture[slot].tz != t[1])) show(new Ready(t[0], t[1], null), 0);
        }
        field.begin();
        int n = 0;
        List<WakeObstacles.Thing> near = new ArrayList<>();
        for (int[] t : order) {
            if (run != epoch) return;
            int bx = t[0] * WakeField.TILE, bz = t[1] * WakeField.TILE;
            long print = 1;
            near.clear();
            for (WakeObstacles.Thing o : found) {
                if (!WakeField.reaches(o, bx, bz)) continue;
                near.add(o);
                print = print * 0x9E3779B97F4A7C15L + o.print();
            }
            int slot = slot(t[0], t[1]);
            if (near.isEmpty()) {
                if (picture[slot] != null && picture[slot].tile != null) show(new Ready(t[0], t[1], null), 0);
                PRINT[slot] = 0;
                continue;
            }
            if (PRINT[slot] == print && picture[slot] != null && picture[slot].tx == t[0] && picture[slot].tz == t[1]) continue;
            WakeField.Tile tile = field.tile(bx, bz, near);
            if (fading) fade();
            if (run != epoch) return;
            show(new Ready(t[0], t[1], tile.empty ? null : tile), print);
            n++;
        }
        drawn = n;
        if (n > 0) drawNanos = System.nanoTime() - t1;
    }

    private static int slot(int tx, int tz) {
        return (tz & TILES - 1) * TILES + (tx & TILES - 1);
    }

    private static void show(Ready r, long print) {
        int slot = slot(r.tx, r.tz);
        Ready[] next = picture.clone();
        Ready was = next[slot];
        next[slot] = r;
        picture = next;
        PRINT[slot] = print;
        Fade f = FADES[slot];
        FADES[slot] = null;
        if (r.tile != null && was != null && was.tile != null && was.tx == r.tx && was.tz == r.tz) {
            FADES[slot] = new Fade(r.tx, r.tz, f == null ? was.tile : f.begun ? f.now : f.from, r.tile);
            if (!fading) {
                fading = true;
                WORK.schedule(Wakes::later, FADE_STEP, TimeUnit.NANOSECONDS);
            }
            return;
        }
        send(r);
    }

    private static void later() {
        fade();
        if (fading) WORK.schedule(Wakes::later, FADE_STEP, TimeUnit.NANOSECONDS);
    }

    /** The next step of all that change, when it is time. */
    private static void fade() {
        long now = System.nanoTime();
        if (now - faded < FADE_STEP * 9 / 10) return;
        faded = now;
        boolean more = false;
        for (int k = 0; k < FADES.length; k++) {
            Fade f = FADES[k];
            if (f == null) continue;
            float t = (now - f.since) / (float) FADE;
            if (t >= 1) {
                FADES[k] = null;
                send(new Ready(f.tx, f.tz, f.to));
                continue;
            }
            // (one array for all steps: should the texture get half of one and half of the next, nobody can tell)
            WakeField.mix(f.from, f.to, Math.max(0, t), f.now);
            f.begun = true;
            send(new Ready(f.tx, f.tz, f.now));
            more = true;
        }
        fading = more;
    }

    private static void send(Ready r) {
        int slot = slot(r.tx, r.tz);
        // (without a shader pack nobody takes them: only the newest of each place is kept)
        READY.removeIf(o -> slot(o.tx, o.tz) == slot);
        READY.add(r);
    }

    private static WakeObstacles.Grid grid(Cells[] all, int cx, int cz, float times) {
        WakeObstacles.Grid g = new WakeObstacles.Grid(cx << 4, cz << 4, CHUNKS * 16);
        for (int q = 0; q < all.length; q++) {
            Cells c = all[q];
            if (c == null) continue;
            int x0 = q % CHUNKS * 16, z0 = q / CHUNKS * 16;
            for (int k = 0; k < 256; k++) {
                int at = (z0 + (k >> 4)) * g.m + x0 + (k & 15), o = k * 6;
                switch (c.kind[k]) {
                    case WakeObstacles.LAND -> g.kind[at] = WakeObstacles.LAND;
                    case WakeObstacles.WATER -> g.water(at, c.u[k] * times, c.v[k] * times, c.depth[k]);
                    case WakeObstacles.BUMP -> {
                        g.water(at, c.u[k] * times, c.v[k] * times, c.depth[k]);
                        g.kind[at] = WakeObstacles.BUMP;
                        g.over[at] = c.box[o];
                    }
                    case WakeObstacles.BLOCK -> g.block(at, c.box[o], c.box[o + 1], c.box[o + 2], c.box[o + 3], c.box[o + 4], c.box[o + 5]);
                    default -> { }
                }
            }
        }
        // rocks close under the surface: a block of water over them, and deeper all round
        int m = g.m;
        for (int z = 2; z < m - 2; z++) {
            for (int x = 2; x < m - 2; x++) {
                int k = z * m + x;
                if (g.kind[k] != WakeObstacles.WATER || g.depth[k] > 1) continue;
                double sum = 0;
                int n = 0;
                for (int q = 0; q < 8; q++) {
                    int a = k + (q % 4 == 0 ? 2 : q % 4 == 1 ? -2 : q % 4 == 2 ? 2 * m : -2 * m) + (q < 4 ? 0 : q % 4 < 2 ? m : 1);
                    if (g.kind[a] != WakeObstacles.WATER) continue;
                    sum += g.depth[a];
                    n++;
                }
                if (n >= 5 && sum / n >= g.depth[k] + 0.9) {
                    g.over[k] = g.depth[k];
                    g.kind[k] = WakeObstacles.BUMP;
                }
            }
        }
        return g;
    }

    // --- for the mesh without a shader pack -----------------------------------------------------------

    static Ready[] picture() {
        return picture;
    }
}
