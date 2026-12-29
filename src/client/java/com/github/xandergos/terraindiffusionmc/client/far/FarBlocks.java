package com.github.xandergos.terraindiffusionmc.client.far;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.joml.FrustumIntersection;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.DoubleUnaryOperator;

/**
 * The distant land as blocks: which patches of blocks are drawn (td_photon_far_vertex.glsl, TD_FAR_LOOK 1), and where on the
 * card what they look like is kept ({@link FarTops}).
 * <p>
 * Near the eye a block is a block. Further out, where one would be narrower than {@link #PIXELS} points of the picture, the blocks
 * drawn are 2, 4, 8 ... wide and high, on the world's own grid of that size. The size depends on the place's distance from the
 * eye alone, and a little on the block itself ({@link #SPREAD}), so there is no line to be seen where it doubles.
 * <p>
 * A patch is drawn in four pieces, those of them that hold a block to be drawn. What nearer land hides altogether is left out: round the eye it is kept how steeply one must look up, in each of
 * {@link #WAYS} directions, to see over the land gone through so far.
 */
final class FarBlocks {
    /** Blocks along a side of a patch, and of a piece; a piece's corners: one row of blocks more, for the sides towards them. */
    static final int SIDE = 32, PIECE = SIDE / 2, CORNERS = 4 * (PIECE + 1) * (PIECE + 1), INDICES = 18 * PIECE * PIECE;
    /** The largest blocks are 2 to this power wide. */
    static final int LARGEST = 12;
    /** Room for so many patches on the card, side by side and one below the other. */
    static final int ACROSS = 64, DOWN = 48;
    /** Numbers of a piece in the list: its first block (x, z) from the one the eye is over, its size as a power of two, its place on the card (x, over it y). */
    static final int NUMBERS = 4;
    /** A block is about so many points of the picture wide, and up to twice as many. */
    private static final double PIXELS = 4;
    /** From so many lines of the picture on it grows with the picture: more blocks than on such a screen are never drawn. */
    private static final double LINES = 1440;
    /** By this part a block's own distance may be nearer or farther than the others'. */
    private static final double SPREAD = 0.12, WIDER = (1 + SPREAD) / (1 - SPREAD);
    /** Blocks four wide begin beyond this many times the chunks' distance along the ground: beside the real ones the land is at most a block off. */
    private static final double BESIDE = 1.3;
    /** From so far behind the nearest place drawn on the land is there at every point of the picture (FarIris.join). */
    private static final double SHOWN = 17;
    /** Of a picture's time this part, but at least so many nanoseconds, goes into new patches while the old ones are still good. */
    private static final double PART = 0.05;
    private static final long LEAST = 1_000_000;

    /** Takes what a patch looks like to its room on the card: for each block four numbers ({@link FarTops#make}) and a colour. */
    interface Card {
        void put(int room, ShortBuffer tops, IntBuffer looks);
    }

    private static final class Patch {
        int room;
        long used;
        /** For each piece the lowest and the highest top of its blocks and of those of the next size, and how deep their sides go. */
        final short[] tops = new short[12];
    }

    /** The land that is drawn, and the one that takes its place once all its patches in sight are on the card. */
    private FarTops land, coming;
    private Long2ObjectOpenHashMap<Patch> patches = new Long2ObjectOpenHashMap<>(), others = new Long2ObjectOpenHashMap<>();
    private final int[] free = new int[ACROSS * DOWN];
    private int rooms = free.length;
    private long picture, before;
    private final ShortBuffer tops = ByteBuffer.allocateDirect(8 * FarTops.ROW * FarTops.ROW).order(ByteOrder.nativeOrder()).asShortBuffer();
    private final IntBuffer looks = ByteBuffer.allocateDirect(4 * FarTops.ROW * FarTops.ROW).order(ByteOrder.nativeOrder()).asIntBuffer();

    private final FrustumIntersection view;
    private double ex, ey, ez, two, beside, near;
    private int bx, bz;
    private DoubleUnaryOperator drop;

    /** Directions round the eye, and the slope over which something may be seen in each. */
    private static final int WAYS = 2048;
    private static final double[] BY_X = new double[WAYS + 1], BY_Z = new double[WAYS + 1];
    private final double[] over = new double[WAYS];
    // the patches found, before those that are hidden are left out; and those that are not, the nearest first
    private static final int MOST = 1 << 14;
    private int count;
    private final int[] found = new int[3 * MOST], seen = new int[MOST], pieces = new int[MOST];
    private final double[] nearest = new double[MOST], farthest = new double[MOST], lowest = new double[MOST], highest = new double[MOST];
    private final long[] order = new long[MOST], behind = new long[MOST];
    private int firstWay, lastWay;
    /** (off only to compare) */
    boolean hiding = true;

    static {
        for (int k = 0; k <= WAYS; k++) {
            // (how far one goes in that direction for one block in x, and in z)
            BY_X[k] = 1 / Math.cos((k - WAYS / 2) * 2 * Math.PI / WAYS);
            BY_Z[k] = 1 / Math.sin((k - WAYS / 2) * 2 * Math.PI / WAYS);
        }
    }

    FarBlocks(FrustumIntersection view) {
        this.view = view;
        for (int k = 0; k < free.length; k++) free[k] = free.length - 1 - k;
    }

    /**
     * From which distance on blocks are two wide.
     *
     * @param lines  height of the picture in points
     * @param focal  points of the picture for a length of 1 seen from a distance of 1, in its middle
     */
    static double two(double lines, double focal) {
        return focal / (PIXELS * Math.max(1, lines / LINES));
    }

    /**
     * From which distance along the ground on blocks may be four wide, however high the eye is; eight wide from 1.4 times as far,
     * and so on, so that a block that is drawn whole has no smaller one beside it that is not.
     *
     * @param chunks how far the game's own chunks reach (blocks)
     */
    static double beside(double chunks) {
        return BESIDE * chunks / (1 - SPREAD);
    }

    /**
     * Puts the patches that may be seen into the list, the nearest first. New land is taken in little by little, over some
     * pictures, and drawn once all of it that is in sight is there.
     *
     * @param y      the eye's height over the sea
     * @param two    see {@link #two}, and {@link #beside}
     * @param near   nothing is drawn nearer than this (blocks along the ground)
     * @param drop   how far the ground sinks at a squared distance
     * @return how many; -1 while there is no land at all yet
     */
    int list(FarRing[] rings, double x, double y, double z, double two, double beside, double near, DoubleUnaryOperator drop, IntBuffer out, Card card) {
        ex = x;
        ey = y;
        ez = z;
        this.two = two;
        this.beside = beside;
        this.near = near;
        this.drop = drop;
        bx = (int) Math.floor(x);
        bz = (int) Math.floor(z);
        picture++;
        long now = System.nanoTime(), time = Math.max(LEAST, Math.min(1_000_000_000L, (long) (PART * (now - before))));
        before = now;
        // (somewhere else at once: the land of the place before is of no use here)
        if (land != null && !land.holds(x, z)) {
            for (Patch p : patches.values()) free[rooms++] = p.room;
            patches.clear();
            land = null;
        }
        if (coming == null && (land == null || !land.of(rings))) coming = new FarTops(rings, land);
        if (coming != null && !coming.more()) {
            int n = look(coming, others), k = 0;
            long until = System.nanoTime() + time;
            // (one at least, however slow the computer is)
            for (boolean made = false; k < n; k++) {
                boolean there = has(others, seen[k]);
                if (!there && made && System.nanoTime() >= until) break;
                take(coming, others, seen[k], card);
                made |= !there;
            }
            if (k == n) {
                for (Patch p : patches.values()) free[rooms++] = p.room;
                patches.clear();
                Long2ObjectOpenHashMap<Patch> empty = patches;
                patches = others;
                others = empty;
                land = coming;
                coming = null;
            }
        }
        if (land == null) return -1;
        int n = look(land, patches), listed = 0;
        for (int k = 0; k < n; k++) {
            Patch p = take(land, patches, seen[k], card);
            if (p == null) continue;
            int o = 3 * seen[k], size = found[o + 2], column = p.room % ACROSS * (SIDE + 1), row = p.room / ACROSS * (SIDE + 1);
            for (int q = 0; q < 4; q++) {
                if ((pieces[k] >> q & 1) == 0 || out.remaining() < NUMBERS) continue;
                int right = (q & 1) * PIECE, down = (q >> 1) * PIECE;
                out.put(found[o] + (right << size)).put(found[o + 1] + (down << size)).put(size).put(column + right | row + down << 16);
                listed++;
            }
        }
        return listed;
    }

    /** Whether the land drawn is that of the rings given last. */
    boolean settled() {
        return coming == null;
    }

    /** The rings whose land was in the last list: not always the newest ones. */
    FarRing[] drawn() {
        return land.rings;
    }

    /** What is on the card is lost. */
    void forget() {
        land = coming = null;
        for (Long2ObjectOpenHashMap<Patch> m : List.of(patches, others)) {
            for (Patch p : m.values()) free[rooms++] = p.room;
            m.clear();
        }
    }

    // --- the patches on the card ---------------------------------------------------------------------------------------

    private long key(int k) {
        int size = found[3 * k + 2];
        return ((long) (bx + found[3 * k]) >> size + 5) << 34 ^ (((long) (bz + found[3 * k + 1]) >> size + 5) & 0x3fffffff) << 4 ^ size;
    }

    private boolean has(Long2ObjectOpenHashMap<Patch> in, int k) {
        return in.containsKey(key(k));
    }

    /** A patch of the land, made if it is not there; null if there is no room for it. */
    private Patch take(FarTops of, Long2ObjectOpenHashMap<Patch> in, int k, Card card) {
        long key = key(k);
        Patch p = in.get(key);
        if (p == null) {
            if (rooms == 0) clear();
            if (rooms == 0) return null;
            p = new Patch();
            p.room = free[--rooms];
            in.put(key, p);
            of.make(bx + (long) found[3 * k], bz + (long) found[3 * k + 1], found[3 * k + 2], tops.clear(), looks.clear());
            for (int q = 0; q < 4; q++) heights(p.tops, q);
            card.put(p.room, tops.flip(), looks.flip());
        }
        p.used = picture;
        return p;
    }

    /** Notes how high the blocks of a piece stand, with the next row. */
    private void heights(short[] of, int q) {
        int low = Short.MAX_VALUE, high = Short.MIN_VALUE, foot = Short.MAX_VALUE;
        for (int z = (q >> 1) * PIECE, i = 0; i <= PIECE; i++, z++) {
            for (int x = (q & 1) * PIECE, o = 4 * (z * (SIDE + 1) + x), j = 0; j <= PIECE; j++, o += 4) {
                int top = tops.get(o), wider = tops.get(o + 2);
                if (top == FarTops.NONE) continue;
                if (wider == FarTops.NONE) wider = top;
                low = Math.min(low, Math.min(top, wider));
                high = Math.max(high, Math.max(top, wider));
                foot = Math.min(foot, tops.get(o + 1));
            }
        }
        of[3 * q] = (short) low;
        of[3 * q + 1] = (short) high;
        of[3 * q + 2] = (short) Math.min(low, foot);
    }

    /** Gives up the quarter of the patches that has not been drawn for the longest time, none of this picture. */
    private void clear() {
        List<long[]> old = new ArrayList<>();
        for (int m = 0; m < 2; m++) {
            for (var e : (m == 0 ? patches : others).long2ObjectEntrySet()) if (e.getValue().used < picture) old.add(new long[]{e.getValue().used, e.getLongKey(), m});
        }
        old.sort((a, b) -> Long.compare(a[0], b[0]));
        for (long[] e : old.subList(0, Math.min(old.size(), free.length / 4))) free[rooms++] = (e[2] == 0 ? patches : others).remove(e[1]).room;
    }

    // --- which patches -------------------------------------------------------------------------------------------------

    /** Finds the patches of a land that may be seen, the nearest first, and which pieces of each that is there already; how many. */
    private int look(FarTops of, Long2ObjectOpenHashMap<Patch> there) {
        count = 0;
        int largest = LARGEST;
        while (largest > 0 && from(largest) > of.reach * 1.5) largest--;
        long w = (long) SIDE << largest;
        long i0 = Math.floorDiv((long) (ez - of.reach), w), i1 = Math.floorDiv((long) (ez + of.reach), w), j0 = Math.floorDiv((long) (ex - of.reach), w), j1 = Math.floorDiv((long) (ex + of.reach), w);
        for (long i = i0 - 1; i <= i1 + 1; i++) for (long j = j0 - 1; j <= j1 + 1; j++) square(of, largest, j * w - bx, i * w - bz, false);

        for (int k = 0; k < count; k++) {
            order[k] = (long) (nearest[k] * 16) << 16 | k;
            behind[k] = (long) Math.ceil(farthest[k] * 16) << 16 | k;
        }
        Arrays.sort(order, 0, count);
        Arrays.sort(behind, 0, count);
        Arrays.fill(over, Double.NEGATIVE_INFINITY);
        int n = 0;
        for (int o = 0, done = 0; o < count; o++) {
            int k = (int) (order[o] & 0xffff);
            while (done < count && behind[done] >> 16 <= order[o] >> 16) hide((int) (behind[done++] & 0xffff));
            double x = found[3 * k] - (ex - bx), z = found[3 * k + 1] - (ez - bz);
            int size = found[3 * k + 2];
            if (hidden(x, z, (double) ((long) SIDE + 1 << size), highest[k], nearest[k], farthest[k])) {
                lowest[k] = Double.NEGATIVE_INFINITY;   // (it hides nothing that is not hidden already)
                continue;
            }
            Patch p = there.get(key(k));
            int which = p == null ? 15 : 0;
            for (int q = 0; q < 4 && p != null; q++) if (piece(p.tops, q, size, x + ((q & 1) * PIECE << size), z + ((q >> 1) * PIECE << size))) which |= 1 << q;
            if (which == 0) continue;
            pieces[n] = which;
            seen[n++] = k;
        }
        return n;
    }

    /** Nearest distance at which a block of a size is drawn. */
    private double from(int size) {
        return size == 0 ? 0 : two * (1 << (size - 1)) * (1 - SPREAD);
    }

    /** The same along the ground. */
    private double along(int size) {
        return size < 2 ? 0 : beside * Math.pow(2, (size - 2) * 0.5) * (1 - SPREAD);
    }

    /** One square of the world, blocks of this size across it: what of it is drawn with them, and the rest with smaller ones. */
    private void square(FarTops of, int size, long x, long z, boolean inside) {
        double w = (double) ((long) SIDE << size), more = w + (1 << size);   // (with the next row of blocks, for the sides towards it)
        double x0 = x - (ex - bx), z0 = z - (ez - bz);
        double fx = Math.max(Math.abs(x0), Math.abs(x0 + more)), fz = Math.max(Math.abs(z0), Math.abs(z0 + more)), far2 = fx * fx + fz * fz;
        if (far2 < near * near || !of.bounds(x + (double) bx, z + (double) bz, more)) return;
        double nx = Math.max(0, Math.max(x0, -x0 - more)), nz = Math.max(0, Math.max(z0, -z0 - more));
        double low = of.low, high = of.high;
        boolean whole = of.complete;
        // (a block stands up to half its size over the ground, a side goes down behind the next block)
        double top = high + (1 << size), foot = low - drop.applyAsDouble(far2) - (1 << size);
        if (!inside) {
            int seen = view.intersectAab((float) x0, (float) (foot - ey), (float) z0, (float) (x0 + more), (float) (top - ey), (float) (z0 + more));
            if (seen != FrustumIntersection.INSIDE && seen != FrustumIntersection.INTERSECT) return;
            inside = seen == FrustumIntersection.INSIDE;
        }
        // (a block's distance is that of its top)
        double up = Math.max(0, Math.max(low - (1 << size) - ey, ey - top)), farUp = Math.max(Math.abs(low - (1 << size) - ey), Math.abs(top - ey));
        double nearest = Math.sqrt(nx * nx + nz * nz + up * up), farthest = Math.sqrt(far2 + farUp * farUp), flat = Math.sqrt(nx * nx + nz * nz);
        if (size > 0 && (nearest < from(size) * WIDER || flat < along(size) * WIDER)) {
            long half = (long) SIDE << (size - 1);
            for (int q = 0; q < 4; q++) square(of, size - 1, x + (q & 1) * half, z + (q >> 1) * half, inside);
        }
        if (farthest < from(size) || far2 < along(size) * along(size)) return;
        if (size < LARGEST && nearest > from(size + 1) * WIDER && flat > along(size + 1) * WIDER) return;
        if (count == MOST) return;
        found[3 * count] = (int) x;
        found[3 * count + 1] = (int) z;
        found[3 * count + 2] = size;
        this.nearest[count] = flat;
        this.farthest[count] = Math.sqrt(far2);
        highest[count] = top - ey;
        // (among its blocks may be some of the next size, half of it lower than the ground in their middle, and beds one under the water)
        lowest[count] = whole ? low - 2 * (1 << size) - 2 - ey : Double.NEGATIVE_INFINITY;
        count++;
    }

    /** Whether a piece holds a block that is drawn, is in the view and not hidden: as {@link #square}, but from the heights of its own blocks. */
    private boolean piece(short[] tops, int q, int size, double x0, double z0) {
        double low = tops[3 * q], high = tops[3 * q + 1], foot = tops[3 * q + 2], w = (double) ((long) PIECE + 1 << size);
        if (low > high) return false;
        double fx = Math.max(Math.abs(x0), Math.abs(x0 + w)), fz = Math.max(Math.abs(z0), Math.abs(z0 + w)), far2 = fx * fx + fz * fz;
        if (far2 < near * near) return false;
        double nx = Math.max(0, Math.max(x0, -x0 - w)), nz = Math.max(0, Math.max(z0, -z0 - w)), flat2 = nx * nx + nz * nz;
        double up = Math.max(0, Math.max(low - ey, ey - high)), farUp = Math.max(Math.abs(low - ey), Math.abs(high - ey));
        double from = from(size), next = from(size + 1) * WIDER, along = along(size), then = along(size + 1) * WIDER;
        if (far2 + farUp * farUp < from * from || far2 < along * along) return false;
        if (size < LARGEST && flat2 + up * up > next * next && flat2 > then * then) return false;
        if (!view.testAab((float) x0, (float) (foot - drop.applyAsDouble(far2) - ey), (float) z0, (float) (x0 + w), (float) (high - ey), (float) (z0 + w))) return false;
        return !hidden(x0, z0, w, high - ey, Math.sqrt(flat2), Math.sqrt(far2));
    }

    /** Notes the first and the last direction in which a square lies; not taken round to the beginning where they pass the end. */
    private void ways(double x0, double z0, double w) {
        // (from the outermost corners, seen from the direction of the middle)
        double mx = x0 + w / 2, mz = z0 + w / 2, least = 0, most = 0, ax = mx, az = mz, bx = mx, bz = mz;
        for (int c = 0; c < 4; c++) {
            double x = x0 + (c & 1) * w, z = z0 + (c >> 1) * w, aside = (mx * z - mz * x) / Math.max(1e-9, mx * x + mz * z);
            if (aside < least) {
                least = aside;
                ax = x;
                az = z;
            } else if (aside > most) {
                most = aside;
                bx = x;
                bz = z;
            }
        }
        double from = Math.atan2(az, ax), to = Math.atan2(bz, bx);
        if (to < from) to += 2 * Math.PI;
        firstWay = (int) Math.floor((from / (2 * Math.PI) + 0.5) * WAYS - 1e-6);
        lastWay = (int) Math.floor((to / (2 * Math.PI) + 0.5) * WAYS + 1e-6);
    }

    /** Whether a square of land whose highest point stands so far over the eye is hidden by what has been gone through. */
    private boolean hidden(double x0, double z0, double w, double up, double nearest, double farthest) {
        if (nearest <= 0 || !hiding) return false;
        double steep = (up > 0 ? up / nearest : up / farthest) - drop.applyAsDouble(nearest * nearest) / nearest;
        ways(x0, z0, w);
        for (int a = firstWay; a <= lastWay; a++) {
            if (over[Math.floorMod(a, WAYS)] <= steep) return false;
        }
        return true;
    }

    /** What lies behind a patch is seen only over it. */
    private void hide(int k) {
        if (nearest[k] < near + SHOWN || lowest[k] == Double.NEGATIVE_INFINITY) return;
        double w = (double) ((long) SIDE << found[3 * k + 2]), x0 = found[3 * k] - (ex - bx), z0 = found[3 * k + 1] - (ez - bz);
        double down = lowest[k] - drop.applyAsDouble(farthest[k] * farthest[k]);
        ways(x0, z0, w);
        for (int a = firstWay; a <= lastWay; a++) {
            // (where the two edges of this direction go into the square and out of it)
            int i = Math.floorMod(a, WAYS);
            double in = 0, end = Double.MAX_VALUE;
            boolean through = true;
            for (int e = i; e <= i + 1; e++) {
                double u0 = x0 * BY_X[e], u1 = (x0 + w) * BY_X[e], v0 = z0 * BY_Z[e], v1 = (z0 + w) * BY_Z[e];
                if (u0 > u1) {
                    double u = u0;
                    u0 = u1;
                    u1 = u;
                }
                if (v0 > v1) {
                    double v = v0;
                    v0 = v1;
                    v1 = v;
                }
                double into = u0 > v0 ? u0 : v0, out = u1 < v1 ? u1 : v1;
                through &= into > 0 && out > into;
                if (into > in) in = into;
                if (out < end) end = out;
            }
            if (!through || end <= in) continue;
            double least = down > 0 ? down / in : down / end;
            if (least > over[i]) over[i] = least;
        }
    }

    /**
     * The triangles of a piece: each block's top, its side towards the next one in x and that towards the next one in z. The last
     * corner of a triangle says how it looks: the block's 0, 1 and 2. In columns of a few blocks, so that corners are used again soon.
     * They run anticlockwise seen from where the top or side looks to; a side between two blocks turns round with which one is higher.
     */
    static void indices(ShortBuffer b) {
        int row = 4 * (PIECE + 1), wide = 8;
        for (int c = 0; c < PIECE; c += wide) {
            for (int z = 0; z < PIECE; z++) {
                for (int x = c; x < c + wide; x++) {
                    int o = z * row + 4 * x, e = o + 4, s = o + row;
                    for (int v : new int[]{o + 3, o + 1, o, o + 2, o + 3, o, o + 3, e + 2, o + 1, e + 2, e, o + 1, s + 1, o + 3, o + 2, s, s + 1, o + 2}) b.put((short) v);
                }
            }
        }
    }
}
