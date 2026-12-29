package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.End;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Kind;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Mark;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

/**
 * What the caves of one cell of the river network make of each block: a function of the passages, the finished ground and the
 * place, never of the blocks beside it, so it does not matter which section comes first. Places are blocks from the corner of
 * the cell, heights blocks over the sea.
 *
 * <p>What it keeps to:
 * <ul>
 * <li>{@link CavePlan#ROOF} blocks of ground over every open block, and some rock beside it on a cliff. Only the planned mouths
 * and shafts come to the surface, and those are left out as far as they lie shallow when anything has been built there.</li>
 * <li>No air beside or under water that is not its own: of two waters at different levels, or water and a dry passage that
 * happen to meet, the dry side is closed with rock. The same towards rivers, lakes and open slopes.</li>
 * <li>No floor of a single block between two passages.</li>
 * <li>Nothing loose over an open block. Round a mouth or a shaft the soil has slid off as far as there is no roof of rock, thins out
 * towards the rim, and what came down lies on the sill. Where no rock is near enough the way out stays shut.</li>
 * </ul>
 */
public final class CaveBlocks {
    /** The finished ground. */
    public interface Land {
        /** The first block over the ground, under rivers and lakes over their bed. */
        int top(int x, int z);

        /** The first block over a river, a lake or the sea, {@link #NO_WATER} where there is none. */
        int water(int x, int z);

        /** How many blocks of loose ground (soil, what has weathered, sand, scree) lie on the rock, counted down from the top. */
        int soil(int x, int z);

        /** Whether a house, a castle, a road, a field, a bridge or a quay is, or will be, in a rectangle. */
        boolean built(double x0, double z0, double x1, double z1);
    }

    public static final int NO_WATER = Integer.MIN_VALUE;

    /**
     * What a block becomes. ROCK: it stays as it is. FLOWSTONE, GRAVEL, CLAY, RUBBLE (what fell from a roof) and EARTH (coarse, slid from a slope) are solid. The
     * last two are pointed stones that hang or stand, plus 0 for the tip, 1 next to it, 2 for the middle and 3 at the rock.
     */
    public static final byte ROCK = 0, AIR = 1, WATER = 2, FLOWSTONE = 3, GRAVEL = 4, CLAY = 5, RUBBLE = 6, EARTH = 7, HANGS = 8, STANDS = 12;

    /** How far (blocks) a mouth or a shaft is led on to where the finished ground is, which has more detail than the plan's. */
    private static final int ON = 24;
    /** Rock (blocks) kept beside passages where the ground falls away steeply. */
    private static final int SIDE = 3;
    /** Rock (blocks) that a mouth needs over it, and rock between a cave and loose ground elsewhere. */
    private static final int HOLDS = 2, UNDER_SOIL = 4;
    /** Longest cutting (blocks) through loose ground to the first roof of rock, and thickest loose ground round a shaft. */
    private static final int CUTTING = 12, FUNNEL = 8;
    /** How far (blocks) from an opening soil still slides. */
    private static final int SLIDE = 12;
    /** Thickest loose ground there is (m). It is asked for only where a cave comes so near to the top that it matters: that takes long. */
    private static final double SOIL_METRES = 40;

    private final CavePlan plan;
    private final IntFunction<CaveNet> nets;
    private final Land land;
    private final Record[] records;
    /** Thickest loose ground in blocks, with the stones under it. */
    private final int thickest;

    /** For checks: a rule left out. 0 none, 1 water sealed, 2 roof, 3 what is built, 4 thin floors, 5 water in dips, 6 shafts and mouths led on, 7 nothing loose over a cave. 8: no short cuts, 9: one that cuts too much, 10: a heap under a shaft leaves the passage open, 11: heaps, 12: water that runs into an opening, 13: trees kept off the ways in, 14: also where rubble lies on them, 15: walls of shafts. */
    int without;

    public CaveBlocks(CavePlan plan, IntFunction<CaveNet> nets, Land land) {
        this.plan = plan;
        this.nets = nets;
        this.land = land;
        this.records = new Record[plan.regions()];
        this.thickest = (int) Math.ceil(SOIL_METRES / plan.mpb) + 4;
    }

    /** How far (blocks) a heap under a shaft may reach, and what is added to its height where it is of stones alone. */
    private static final int HEAP = 7, STONES = 1 << 20;
    /** How far (blocks) round a shaft the ground may be open. */
    private static final int ROUND = 16;
    /** How many canyons one after the other make a way in that one walks down: they are led to the ground together. */
    private static final int WAY_IN = 3;

    /** A piece as it is dug: it may come up to the surface within {@code open} blocks of a place, the mouth or shaft. */
    private record Way(Piece piece, double open, double x, double z) {
        Way(Piece piece) {
            this(piece, 0, 0, 0);
        }

        boolean open(int bx, int bz) {
            double dx = bx + 0.5 - x, dz = bz + 0.5 - z;
            return dx * dx + dz * dz < open * open;
        }
    }

    /** The pieces of a region, by the column of 16 x 16 blocks. */
    private final class Record implements CaveWays.Ground {
        final double water;
        final long seed;
        final double[] joints;
        final int x0, z0, side;
        final Way[][] ways;
        /** What each of them can open: {lowest x, y, z, highest x, y, z}. */
        final Map<Way, double[]> boxes = new IdentityHashMap<>();
        /** Shafts whose walls are not simply round. */
        final Map<Way, CaveShaft> shafts = new IdentityHashMap<>();
        /** By the column of 16 x 16 blocks, where soil has slid off: {first block over what is left}, then {lowest, first over} of a heap. */
        final int[][] left, heap;
        /** Mouths and shafts that stay shut: 0 not to be led out, 1 water, 2 something built, 3 no rock in reach, 4 beside a larger one. */
        final int[] shut = new int[5];
        /** The ways in that one walks. */
        final List<CaveWays.In> in = new ArrayList<>();
        CaveWays over;

        Record(int region) {
            CaveNet net = nets.apply(region);
            water = net.water;
            seed = plan.seed(region);
            side = plan.blocks / 16;
            x0 = region % plan.n * plan.blocks;
            z0 = region / plan.n * plan.blocks;
            joints = plan.rock.joints(plan.ground.originX() + (x0 + plan.blocks / 2.0) * plan.mpb, plan.ground.originZ() + (z0 + plan.blocks / 2.0) * plan.mpb);
            ways = new Way[side * side][];
            left = new int[side * side][];
            heap = new int[side * side][];
            List<Way> led = openings(net);
            for (Way w : led) {
                CaveShaft shaft = without == 15 || w.piece.kind() != Kind.SHAFT ? null : walls(w, led);
                if (shaft != null) shafts.put(w, shaft);
                double[] b = shaft == null ? CaveShape.box(w.piece) : shaft.box();
                boxes.put(w, b);
                // (a block further out: what is next to an opening counts too)
                for (int cz = Math.max(0, (int) Math.floor((b[2] - z0 - 17) / 16)); cz <= Math.min(side - 1, Math.floor((b[5] - z0 + 1) / 16)); cz++)
                    for (int cx = Math.max(0, (int) Math.floor((b[0] - x0 - 17) / 16)); cx <= Math.min(side - 1, Math.floor((b[3] - x0 + 1) / 16)); cx++) {
                        if (b[3] < x0 + cx * 16 - 1 || b[0] > x0 + cx * 16 + 17 || b[5] < z0 + cz * 16 - 1 || b[2] > z0 + cz * 16 + 17) continue;
                        Way[] a = ways[cz * side + cx];
                        a = ways[cz * side + cx] = a == null ? new Way[1] : Arrays.copyOf(a, a.length + 1);
                        a[a.length - 1] = w;
                    }
            }
        }

        private CaveShaft walls(Way way, List<Way> led) {
            Piece p = way.piece;
            List<Piece> about = new ArrayList<>();
            for (Way w : led)
                if (CaveShape.aside(w.piece, p.bx(), p.bz()) < w.piece.half() + 14 && Math.min(w.piece.ay(), w.piece.by()) - 12 < p.ay() && Math.max(w.piece.ay(), w.piece.by()) + 14 > p.by()) about.add(w.piece);
            // (never over the edge of the region, and with a full roof also where the way down is open to the sky)
            return CaveShaft.of(p, about, joints, seed, (x, y, z) -> x >= x0 + 2 && z >= z0 + 2 && x < x0 + plan.blocks - 2 && z < z0 + plan.blocks - 2
                    && (way.open == 0 || land.top(x, z) - land.soil(x, z) - y > CavePlan.ROOF + 1));
        }

        /** The pieces of a net, mouths and shafts led on to the finished ground, or left shut where they must not be open. */
        private List<Way> openings(CaveNet net) {
            Way[] all = new Way[net.pieces.size()];
            for (int i = 0; i < all.length; i++) all[i] = new Way(net.pieces.get(i));
            for (Mark m : net.marks) if (m.end() == End.SINK && m.next() >= 0) shaft(net, m.next(), all);
            for (int i = 0; i < all.length; i++) {
                if (all[i].piece.kind() != Kind.MOUTH) continue;
                if (twin(net, i)) shut[4]++;
                else {
                    // (the rest of a cleft goes on from its mouth, and may lie shallow for a while too)
                    List<Piece> on = new ArrayList<>();
                    for (int j = i + 1; all[i].piece.level() == CaveNet.CLEFTS && j < all.length && net.next[j] == j - 1 && all[j].piece.kind() == Kind.CLEFT; j++) on.add(all[j].piece);
                    all[i] = mouth(all[i].piece, net.next[i] < 0, on);
                    for (int j = 0; all[i].open > 0 && j < on.size(); j++) all[i + 1 + j] = new Way(on.get(j), all[i].open, all[i].x, all[i].z);
                }
            }
            if (without != 11) for (int i = 0; i < all.length; i++) foot(net, i, all);
            return List.of(all);
        }

        /** Whether a larger mouth opens at the same place: then the two passages have one. */
        private static boolean twin(CaveNet net, int i) {
            Piece p = net.pieces.get(i);
            boolean out = net.next[i] < 0;
            double x = out ? p.bx() : p.ax(), y = out ? p.by() : p.ay(), z = out ? p.bz() : p.az(), size = p.half() * p.high();
            for (int j = 0; j < net.pieces.size(); j++) {
                Piece q = net.pieces.get(j);
                if (j == i || q.kind() != Kind.MOUTH) continue;
                boolean o = net.next[j] < 0;
                double dx = (o ? q.bx() : q.ax()) - x, dy = (o ? q.by() : q.ay()) - y, dz = (o ? q.bz() : q.az()) - z, r = p.half() + q.half(), other = q.half() * q.high();
                if (dx * dx + dz * dz < r * r && Math.abs(dy) < 4 && (other > size || other == size && j < i)) return true;
            }
            return false;
        }

        @Override
        public int stands(int x, int z, int floor) {
            int[] h = within(x, z) ? heap[(z - z0 >> 4) * side + (x - x0 >> 4)] : null;
            int i = ((z & 15) << 4 | x & 15) * 2;
            if (h == null || h[i] == Integer.MIN_VALUE || Math.abs(h[i] - floor) > 2) return floor;
            return Math.max(floor, h[i + 1] > STONES / 2 ? h[i + 1] - STONES : h[i + 1]);
        }

        /** The first block over the ground after soil has slid off. */
        @Override
        public int top(int x, int z) {
            int t = land.top(x, z), cx = x - x0 >> 4, cz = z - z0 >> 4;
            if (cx < 0 || cz < 0 || cx >= side || cz >= side || left[cz * side + cx] == null) return t;
            return Math.min(t, left[cz * side + cx][(z & 15) << 4 | x & 15]);
        }

        /**
         * The way in from the outer end of a mouth, a block at a time, along it and along the pieces {@code on} that go on from it,
         * as far as it lies shallow: up to the first place with a full roof of rock.
         */
        private List<double[]> shallow(Piece p, double x, double z, double dx, double dz, double length, List<Piece> on) {
            List<double[]> out = new ArrayList<>();
            for (double t = 0; t <= length; t++) if (deep(out, x + t * dx, z + t * dz, p.ay() + p.high())) return out;
            for (Piece q : on) {
                double l = Math.sqrt((q.ax() - q.bx()) * (q.ax() - q.bx()) + (q.az() - q.bz()) * (q.az() - q.bz()));
                for (double t = 1; t <= l; t++)
                    if (deep(out, q.bx() + t / l * (q.ax() - q.bx()), q.bz() + t / l * (q.az() - q.bz()), q.by() + t / l * (q.ay() - q.by()) + 2 * q.high() - 1.2)) return out;
            }
            return out;
        }

        private boolean deep(List<double[]> out, double x, double z, double ceiling) {
            out.add(new double[]{x, z});
            int px = (int) Math.floor(x), pz = (int) Math.floor(z);
            return land.top(px, pz) - (without == 7 ? 0 : land.soil(px, pz)) - ceiling > CavePlan.ROOF;
        }

        /** How far (blocks) the ground round a mouth may be open. */
        private static double reach(List<double[]> way) {
            double far = 0;
            for (double[] q : way) far = Math.max(far, (q[0] - way.get(0)[0]) * (q[0] - way.get(0)[0]) + (q[1] - way.get(0)[1]) * (q[1] - way.get(0)[1]));
            return Math.sqrt(far) + 1;
        }

        /** Whether {@link #frame} said no because of water. */
        private boolean atWater;

        /** The ground round an opening: what is loose slides. False where no roof of rock is near enough, it would reach another region, or water would run in. */
        private boolean frame(List<Piece> pieces, double x, double z, List<double[]> way, double round) {
            atWater = false;
            if (without == 7) return true;
            boolean mouth = way != null;
            double[] b = {x, z, x, z};
            if (mouth) for (double[] q : way) b = new double[]{Math.min(b[0], q[0]), Math.min(b[1], q[1]), Math.max(b[2], q[0]), Math.max(b[3], q[1])};
            // (all that may be open, and as far as soil slides beside it)
            double wide = mouth ? pieces.get(0).half() + SLIDE + 2 : round + SLIDE + 1;
            int xa = (int) Math.floor(b[0] - wide), za = (int) Math.floor(b[1] - wide), w = (int) Math.ceil(b[2] + wide) - xa, n = (int) Math.ceil(b[3] + wide) - za;
            int[] top = new int[w * n], lo = new int[w * n], hi = new int[w * n];
            Arrays.fill(lo, Integer.MAX_VALUE);
            Arrays.fill(hi, Integer.MIN_VALUE);
            // (first loose block of a column)
            int[] known = new int[w * n];
            Arrays.fill(known, Integer.MIN_VALUE);
            IntUnaryOperator rock = c -> known[c] != Integer.MIN_VALUE ? known[c] : (known[c] = top[c] - land.soil(xa + c % w, za + c / w));
            boolean[] cut = new boolean[w * n], beside = new boolean[w * n];
            for (int c = 0; c < w * n; c++) {
                int px = xa + c % w, pz = za + c / w;
                top[c] = land.top(px, pz);
                double ex = px + 0.5 - x, ez = pz + 0.5 - z;
                if (ex * ex + ez * ez >= round * round) continue;
                for (Piece p : pieces) {
                    double[] q = CaveShape.box(p);
                    if (px + 1 < q[0] || px > q[3] || pz + 1 < q[2] || pz > q[5]) continue;
                    for (int y = (int) Math.floor(q[1]); y <= q[4] && y < top[c]; y++) {
                        if (!CaveShape.open(p, px + 0.5, y + 0.5, pz + 0.5)) continue;
                        lo[c] = Math.min(lo[c], y);
                        hi[c] = Math.max(hi[c], y + 1);
                    }
                }
                // where there is no roof of rock all of it comes down, also what hangs over the foot of a leaning shaft
                if (hi[c] < top[c] - thickest - HOLDS) continue;   // (rock over it in any case)
                for (int y = Math.max(lo[c], rock.applyAsInt(c) - HOLDS), end = Math.min(hi[c], top[c]); y < end && !cut[c]; y++)
                    if (open(pieces, px, y, pz) && (y + 1 == end || !open(pieces, px, y + 1, pz))) {
                        cut[c] = true;
                        hi[c] = y + 1;
                    }
            }
            // loose ground beside an opening slides
            for (int c = 0; c < w * n; c++) {
                if (lo[c] == Integer.MAX_VALUE) continue;
                int cx = c % w, cz = c / w;
                for (int d = 0; d < 4 && !cut[c]; d++) {
                    int ox = cx + (d == 0 ? 1 : d == 1 ? -1 : 0), oz = cz + (d == 2 ? 1 : d == 3 ? -1 : 0), o = oz * w + ox;
                    if (ox >= 0 && oz >= 0 && ox < w && oz < n && hi[o] < hi[c] && top[o] > lo[c] && hi[c] > top[o] - thickest) beside[c] |= rock.applyAsInt(o) < hi[c];
                }
            }
            double sx = x, sz = z, dx = 0, dz = 0;
            int floor = 0, free = 0;
            if (mouth) {
                // the way in to the first roof of rock
                int in = 0;
                boolean roofed = false;
                for (int t = 0; t < way.size() && in <= CUTTING && !roofed; t++) {
                    double[] q = way.get(t);
                    int cx = (int) Math.floor(q[0]) - xa, cz = (int) Math.floor(q[1]) - za, c = cz * w + cx;
                    if (cx < 0 || cz < 0 || cx >= w || cz >= n || lo[c] == Integer.MAX_VALUE) continue;
                    if (cut[c]) {
                        if (top[c] >= hi[c] + HOLDS) in++;   // (rock in place of the soil would hold here)
                        continue;
                    }
                    roofed = true;
                    sx = q[0];
                    sz = q[1];
                    double[] from = way.get(Math.max(0, t - 1)), to = way.get(Math.min(way.size() - 1, Math.max(0, t - 1) + 1));
                    double l = Math.max(1e-6, Math.sqrt((to[0] - from[0]) * (to[0] - from[0]) + (to[1] - from[1]) * (to[1] - from[1])));
                    dx = (to[0] - from[0]) / l;
                    dz = (to[1] - from[1]) / l;
                    floor = lo[c];
                    free = hi[c] - lo[c];
                }
                if (!roofed) return false;
            } else {
                int c = ((int) Math.floor(z) - za) * w + (int) Math.floor(x) - xa;
                if (top[c] - rock.applyAsInt(c) > FUNNEL) return false;
            }
            int[] now = top.clone();
            for (int c = 0; c < w * n; c++) {
                if (cut[c]) now[c] = Math.min(top[c], hi[c]);
                else {
                    int cx = c % w, cz = c / w;
                    for (int oz = Math.max(0, cz - SLIDE); oz <= Math.min(n - 1, cz + SLIDE); oz++)
                        for (int ox = Math.max(0, cx - SLIDE); ox <= Math.min(w - 1, cx + SLIDE); ox++) {
                            int o = oz * w + ox;
                            if (!cut[o] && !beside[o]) continue;
                            int far = (int) Math.ceil(Math.sqrt((ox - cx) * (ox - cx) + (oz - cz) * (oz - cz)));
                            if (lo[o] + far >= now[c] || !cut[o] && rock.applyAsInt(c) >= hi[o]) continue;
                            now[c] = Math.min(now[c], Math.max(rock.applyAsInt(c), lo[o]) + far);
                        }
                }
                if (now[c] < top[c] && !within(xa + c % w, za + c / w)) return false;
            }
            // (also water that the plan knows nothing of: brooks from the cell beside)
            for (int c = 0; c < w * n && without != 12; c++) if (now[c] < top[c] && (atWater = runsIn(xa + c % w, za + c / w, now[c]))) return false;
            for (int c = 0; c < w * n; c++) if (now[c] < top[c]) set(left, xa + c % w, za + c / w, 1, now[c], 0);
            if (!mouth) return true;
            // what came down: a small heap under the edge of the roof, over which one still gets
            long h = CavePlan.mix(seed + (long) sx * 0x3C6EF372L + (long) sz * 0x1B873593L);
            double high = Math.min(1.4 + 1.5 * CavePlan.unit(h), free - 2), off = (CavePlan.unit(h + 1) - 0.5) * pieces.get(0).half();
            sx -= dx + off * dz;
            sz -= dz - off * dx;
            for (int c = 0; c < w * n; c++) {
                int px = xa + c % w, pz = za + c / w;
                double ex = px + 0.5 - sx, ez = pz + 0.5 - sz;
                int up = (int) Math.floor(high + 0.5 - 0.62 * Math.sqrt(ex * ex + ez * ez) + 0.5 * CavePlan.unit(h + px * 31L + pz * 1009L));
                if (up < 1 || lo[c] == Integer.MAX_VALUE || !within(px, pz)) continue;
                set(heap, px, pz, 2, floor, Math.min(floor + up, hi[c] - 2));
            }
            return true;
        }

        /** Whether a river, lake or brook within two blocks stands higher than y. */
        private boolean runsIn(int x, int z, int y) {
            for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) if (land.water(x + dx, z + dz) > y) return true;
            return false;
        }

        private static boolean open(List<Piece> pieces, int x, int y, int z) {
            for (Piece p : pieces) if (CaveShape.open(p, x + 0.5, y + 0.5, z + 0.5)) return true;
            return false;
        }

        private boolean within(int x, int z) {
            return x >= x0 && z >= z0 && x < x0 + plan.blocks && z < z0 + plan.blocks;
        }

        private void set(int[][] in, int x, int z, int k, int a, int b) {
            int c = (z - z0 >> 4) * side + (x - x0 >> 4), i = ((z & 15) << 4 | x & 15) * k;
            if (in[c] == null) {
                in[c] = new int[256 * k];
                Arrays.fill(in[c], k == 1 ? Integer.MAX_VALUE : Integer.MIN_VALUE);
            }
            in[c][i] = k == 1 ? Math.min(in[c][i], a) : a;
            if (k == 2) in[c][i + 1] = b;
        }

        private void shaft(CaveNet net, int first, Way[] all) {
            Piece p = net.pieces.get(first);
            int x = (int) Math.floor(p.ax()), z = (int) Math.floor(p.az()), top = land.top(x, z);
            int shut = without != 6 && top > p.ay() + ON ? 0 : -1;
            for (int dz = -8; dz <= 8; dz += 2) for (int dx = -8; dx <= 8; dx += 2) if (land.water(x + dx, z + dz) != NO_WATER) shut = 1;
            double[] box = {p.ax(), p.az(), p.ax(), p.az()};
            int n = 0;
            for (int i = first; i >= 0 && n < 8; i = net.next[i], n++) {
                Piece q = net.pieces.get(i);
                if (n > 0 && land.top((int) Math.floor(q.ax()), (int) Math.floor(q.az())) - q.ay() - 2 * q.high() > CavePlan.ROOF + 2) break;
                reach(box, q);
            }
            // (a canyon one walks down is open to the sky until there is a full roof over it)
            boolean walked = p.kind() == Kind.CANYON;
            double open = ROUND;
            if (walked) {
                int i = first;
                for (int k = 0; k < n; k++, i = net.next[i]) {
                    Piece q = net.pieces.get(i);
                    open = Math.max(open, 1 + Math.sqrt((q.bx() - p.ax()) * (q.bx() - p.ax()) + (q.bz() - p.az()) * (q.bz() - p.az())));
                }
            }
            double slid = Math.min(SLIDE, land.soil(x, z));
            if (without != 3 && land.built(box[0] - slid, box[1] - slid, box[2] + slid, box[3] + slid)) shut = 2;
            // the pieces near the ground, led up to where it is found
            Piece[] near = new Piece[n];
            double higher = without == 6 ? 0 : top - p.ay();
            for (int i = first, k = 0; k < n; i = net.next[i], k++) {
                Piece q = net.pieces.get(i);
                double a = walked && k < WAY_IN ? higher * (WAY_IN - k) / WAY_IN : k == 0 ? Math.max(0, higher) : 0, b = walked && k < WAY_IN ? higher * (WAY_IN - 1 - k) / WAY_IN : 0;
                near[k] = a == 0 && b == 0 ? q : new Piece(q.kind(), q.level(), q.ax(), q.ay() + a, q.az(), q.bx(), q.by() + b, q.bz(), q.half(), q.high(), q.slot(), q.lift(), q.pool());
            }
            if (shut < 0 && !frame(List.of(near), p.ax(), p.az(), null, open)) shut = atWater ? 1 : 3;
            if (shut >= 0) {
                this.shut[shut]++;
                return;
            }
            for (int i = first, k = 0; k < n; i = net.next[i], k++) all[i] = new Way(near[k], open, p.ax(), p.az());
            double l = Math.sqrt((p.ax() - p.bx()) * (p.ax() - p.bx()) + (p.az() - p.bz()) * (p.az() - p.bz()));
            if (walked && l > 0) in.add(new CaveWays.In(List.of(near), (p.ax() - p.bx()) / l, (p.az() - p.bz()) / l));
        }

        /**
         * What came down a shaft lies in a heap at its foot, leaning on one wall of the passage there, so that one still gets by. Under an
         * open shaft there is earth in it. Where water stands there is none to be seen.
         */
        private void foot(CaveNet net, int i, Way[] all) {
            Piece p = net.pieces.get(i);
            int o = net.next[i];
            if (p.kind() != Kind.SHAFT || o < 0 || p.ay() - p.by() < 3) return;
            Piece q = net.pieces.get(o);
            if (q.kind() != Kind.TUBE && q.kind() != Kind.STREAM) return;
            List<Piece> about = new ArrayList<>();
            for (Piece a : net.pieces)
                if (a.kind() != Kind.MOUTH && CaveShape.aside(a, p.bx(), p.bz()) < a.half() + HEAP && Math.min(a.ay(), a.by()) - a.high() - a.slot() < p.by() + 4 && Math.max(a.ay(), a.by()) + a.high() > p.by() - 8) about.add(a);
            long h = CavePlan.mix(seed + (long) Math.floor(p.bx()) * 0x3C6EF372L + (long) Math.floor(p.bz()) * 0x1B873593L);
            double dx = q.bx() - q.ax(), dz = q.bz() - q.az(), l = Math.max(1e-6, Math.sqrt(dx * dx + dz * dz)), off = (CavePlan.unit(h) < 0.5 ? -0.7 : 0.7) * q.half() / l;
            double sx = p.bx() - off * dz, sz = p.bz() + off * dx, high = 2 + 1.8 * CavePlan.unit(h + 1);
            boolean stones = all[i].open == 0;
            for (int z = (int) Math.floor(sz) - HEAP; z <= sz + HEAP; z++)
                for (int x = (int) Math.floor(sx) - HEAP; x <= sx + HEAP; x++) {
                    double ex = x + 0.5 - sx, ez = z + 0.5 - sz;
                    int up = (int) Math.floor(high + 0.5 - 0.62 * Math.sqrt(ex * ex + ez * ez) + 0.5 * CavePlan.unit(h + x * 31L + z * 1009L));
                    if (up < 1 || !within(x, z)) continue;
                    int c = (z - z0 >> 4) * side + (x - x0 >> 4), k = ((z & 15) << 4 | x & 15) * 2;
                    if (heap[c] != null && heap[c][k] != Integer.MIN_VALUE) continue;
                    int lo = (int) Math.floor(p.by()) - 8, run = 0;
                    while (lo < p.by() + 3 && !open(about, x, lo, z)) lo++;
                    while (run < (without == 10 ? 24 : up + 3) && open(about, x, lo + run, z)) run++;
                    if (without != 10) {
                        up = Math.min(up, run - 2);
                        for (Piece a : about) if (a.kind() != Kind.ROOM && a.kind() != Kind.SHAFT && CaveShape.aside(a, x + 0.5, z + 0.5) < 1.3) up = Math.min(up, (int) Math.floor(CaveShape.height(a, x + 0.5, z + 0.5)) - lo);
                    } else up = run;
                    if (up > 0) set(heap, x, z, 2, lo, lo + up + (stones ? STONES : 0));
                }
        }

        private Way mouth(Piece p, boolean out, List<Piece> on) {
            double ox = out ? p.bx() : p.ax(), oz = out ? p.bz() : p.az(), y = out ? p.by() : p.ay(), dx = ox - (out ? p.ax() : p.bx()), dz = oz - (out ? p.az() : p.bz());
            double l = Math.max(1e-6, Math.sqrt(dx * dx + dz * dz)), s = 0;
            boolean shut = true, wet = false;
            dx /= l;
            dz /= l;
            for (; s <= (without == 6 ? 0 : ON) && shut; s++) {
                int x = (int) Math.floor(ox + s * dx), z = (int) Math.floor(oz + s * dz);
                // (every block belongs to the passages of its own region alone, so that no other one is ever needed for it)
                wet = land.water(x, z) > y - 1;
                if (wet || x < x0 + 8 || z < z0 + 8 || x >= x0 + plan.blocks - 8 || z >= z0 + plan.blocks - 8) break;
                shut = land.top(x, z) > y - 0.7;
            }
            if (without == 6) shut = false;
            // two blocks more, for the whole width to come out
            double ex = ox + (s + 1) * dx, ez = oz + (s + 1) * dz;
            double[] box = {ex, ez, ex, ez};
            Piece q = out ? new Piece(p.kind(), p.level(), p.ax(), p.ay(), p.az(), ex, y, ez, p.half(), p.high(), p.slot(), p.lift(), p.pool())
                    : new Piece(p.kind(), p.level(), ex, y, ez, p.bx(), p.by(), p.bz(), p.half(), p.high(), p.slot(), p.lift(), p.pool());
            for (double t = 0; t <= l + s; t += 4) {
                double x = ex - t * dx, z = ez - t * dz;
                if (land.top((int) Math.floor(x), (int) Math.floor(z)) - y - p.high() > CavePlan.ROOF + 2) continue;
                box = new double[]{Math.min(box[0], x), Math.min(box[1], z), Math.max(box[2], x), Math.max(box[3], z)};
            }
            List<double[]> way = shut ? List.of() : shallow(q, ex, ez, -dx, -dz, l + s + 1, on);
            for (double[] c : way) box = new double[]{Math.min(box[0], c[0]), Math.min(box[1], c[1]), Math.max(box[2], c[0]), Math.max(box[3], c[1])};
            List<Piece> open = new ArrayList<>(List.of(q));
            open.addAll(on);
            double r = p.half() + 4 + Math.min(SLIDE, land.soil((int) Math.floor(ox), (int) Math.floor(oz)));
            int why = shut ? wet ? 1 : 0 : without != 3 && land.built(box[0] - r, box[1] - r, box[2] + r, box[3] + r) ? 2 : frame(open, ex, ez, way, reach(way)) ? -1 : atWater ? 1 : 3;
            if (why < 0) {
                // (it was led two blocks further out than where it opens)
                List<Piece> inwards = new ArrayList<>();
                double tx = ex - 2 * dx, tz = ez - 2 * dz;
                inwards.add(new Piece(q.kind(), q.level(), tx, y, tz, out ? p.ax() : p.bx(), out ? p.ay() : p.by(), out ? p.az() : p.bz(), q.half(), q.high(), q.slot(), q.lift(), q.pool()));
                for (Piece c : on) inwards.add(new Piece(c.kind(), c.level(), c.bx(), c.by(), c.bz(), c.ax(), c.ay(), c.az(), c.half(), c.high(), c.slot(), c.lift(), c.pool()));
                in.add(new CaveWays.In(inwards, dx, dz));
                return new Way(q, reach(way), ex, ez);
            }
            this.shut[why]++;
            return new Way(p);
        }

        private void reach(double[] box, Piece p) {
            double r = p.half() + 4;
            box[0] = Math.min(box[0], Math.min(p.ax(), p.bx()) - r);
            box[1] = Math.min(box[1], Math.min(p.az(), p.bz()) - r);
            box[2] = Math.max(box[2], Math.max(p.ax(), p.bx()) + r);
            box[3] = Math.max(box[3], Math.max(p.az(), p.bz()) + r);
        }
    }

    private Record record(int region) {
        synchronized (records) {
            if (records[region] != null) return records[region];
        }
        Record made = new Record(region);   // (the same whoever makes it)
        synchronized (records) {
            return records[region] = made;
        }
    }

    /** Asks the ground for all that a region needs, so that whoever carves later finds it. */
    void ready(int region) {
        ways(region);
    }

    /** For checks: the shafts of a region with walls of their own. */
    Map<Piece, CaveShaft> shafts(int region) {
        Record r = about(region % plan.n * plan.blocks, region / plan.n * plan.blocks);
        Map<Piece, CaveShaft> out = new IdentityHashMap<>();
        r.shafts.forEach((w, s) -> out.put(w.piece, s));
        return out;
    }

    /** What keeps off the ways into the caves of a region. */
    CaveWays ways(int region) {
        Record r = record(region);
        CaveWays w = r.over;
        if (w == null) r.over = w = new CaveWays(without == 13 ? List.of() : r.in, without == 14 ? r::top : r);   // (the same whoever makes it)
        return w;
    }

    /** How many mouths and shafts of a region stay shut, by the reason. */
    int[] shut(int region) {
        return record(region).shut;
    }

    /** The record of the region a column of 16 x 16 blocks lies in. */
    private Record about(int x0, int z0) {
        return record(Math.floorDiv(z0, plan.blocks) * plan.n + Math.floorDiv(x0, plan.blocks));
    }

    /** The column of 16 x 16 blocks at (x0, z0): what all its sections have in common is looked up once. For one thread. */
    public Column column(int x0, int z0) {
        return new Column(x0, z0);
    }

    // ------------------------------------------------------------------
    // One section
    // ------------------------------------------------------------------

    /** Rows known under and over a section, for stones that hang or stand across its edge; blocks along a layer of what is worked on. */
    private static final int MORE = 11, W = 18, H = 16 + 2 * MORE;
    private static final byte DRY = 1, WET = 2, OUTSIDE = 3, RIVER = 4;
    private static final byte MIDDLE = 1, PASSAGE = 2, FALLEN = 4, BARE = 8;
    private static final Way[] NONE = {};

    /** A column of 16 x 16 blocks. */
    public final class Column {
        private final int x0, z0;
        private final Record r;
        /** The pieces that may open something in it or next to it. */
        private final Way[] ways;
        /** On W x W blocks, one further out on each side: the first block over the ground, the first one that needs a roof, blocks of loose ground (-1 not asked yet). */
        private int[] top, roof, soil;

        private Column(int x0, int z0) {
            this.x0 = x0;
            this.z0 = z0;
            r = about(x0, z0);
            Way[] w = r.ways[(z0 - r.z0 >> 4) * r.side + (x0 - r.x0 >> 4)];
            ways = without == 8 ? r.boxes.keySet().toArray(NONE) : w == null ? NONE : w;
        }

        /** The rows of sections (height over the sea, floor of a 16th) that may hold something of a cave. */
        public int[] rows() {
            TreeSet<Integer> out = new TreeSet<>();
            for (Way w : ways) {
                double[] b = r.boxes.get(w);
                for (int row = (int) Math.floor((b[1] - 1) / 16); row <= Math.floor((b[4] + 1) / 16); row++) out.add(row);
            }
            int[] left = r.left[(z0 - r.z0 >> 4) * r.side + (x0 - r.x0 >> 4)];
            for (int i = 0; left != null && i < 256; i++)
                if (left[i] != Integer.MAX_VALUE) for (int row = left[i] >> 4; row <= land.top(x0 + (i & 15), z0 + (i >> 4)) - 1 >> 4; row++) out.add(row);
            return out.stream().mapToInt(i -> i).toArray();
        }

        /**
         * What becomes of the blocks of the section whose lowest corner is (x0, y0, z0), all multiples of 16.
         *
         * @param out by y * 256 + z * 16 + x
         * @return whether any block changes
         */
        public boolean section(int y0, byte[] out) {
            Arrays.fill(out, ROCK);
            boolean any = slid(r, x0, y0, z0, out);
            int bx = x0 - 1, by = y0 - MORE, bz = z0 - 1, lowest = H, highest = -1;
            byte[] s = null, how = null;
            for (Way way : ways) {
                Piece p = way.piece;
                double[] b = r.boxes.get(way);
                int ya = Math.max(by, (int) Math.floor(b[1])), yb = Math.min(by + H - 1, (int) Math.floor(b[4]));
                if (ya > yb) continue;
                int xa = Math.max(bx, (int) Math.floor(b[0])), xb = Math.min(bx + W - 1, (int) Math.floor(b[3])), za = Math.max(bz, (int) Math.floor(b[2])), zb = Math.min(bz + W - 1, (int) Math.floor(b[5]));
                if (xa > xb || za > zb) continue;
                if (s == null) {
                    s = new byte[W * W * H];
                    how = new byte[s.length];
                    if (top == null) heights();
                }
                double pool = without == 5 || p.pool() != p.pool() ? Double.NEGATIVE_INFINITY : p.pool(), stands = r.water == r.water ? Math.max(pool, r.water) : pool;
                boolean room = p.kind() == Kind.ROOM, gentle = !room && !CaveShape.steep(p) && without != 8;
                CaveShaft shaft = r.shafts.get(way);
                double wide = without == 8 || shaft != null ? 1e9 : CaveShape.wide(p);
                for (int z = za; z <= zb; z++)
                    for (int x = xa; x <= xb; x++) {
                        double aside = CaveShape.aside(p, x + 0.5, z + 0.5);
                        if (aside > wide) continue;
                        int c = (z - bz) * W + x - bx;
                        boolean open = way.open(x, z) || without == 2;
                        int low = ya, high = Math.min(yb, (open ? top[c] : Math.min(roof[c], top[c] - Math.max(0, soil[c]) - UNDER_SOIL)) - 1);
                        if (gentle) {   // (each place has its height)
                            double floor = CaveShape.height(p, x + 0.5, z + 0.5);
                            low = Math.max(low, (int) Math.floor(floor - p.high() - p.slot()) - 2);
                            high = Math.min(high, (int) Math.floor(floor + (without == 9 ? 0.5 * p.high() : 2 * p.high() + 2)));
                        }
                        if (high < low) continue;
                        boolean middle = !room && aside < 1.7;
                        boolean bare = p.level() == CaveNet.CLEFTS;
                        double pile = room ? CaveShape.pile(p, x, z, plan.seed) : 0;
                        for (int y = low; y <= high; y++) {
                            if (shaft != null ? !shaft.open(x, y, z) : !CaveShape.open(p, x + 0.5, y + 0.5, z + 0.5)) continue;
                            if (!open && soil[c] < 0 && y >= top[c] - thickest - UNDER_SOIL) {
                                soil[c] = without == 7 ? 0 : land.soil(x, z);
                                high = Math.min(high, top[c] - soil[c] - UNDER_SOIL - 1);
                                if (y > high) break;
                            }
                            int i = (y - by) * W * W + c;
                            lowest = Math.min(lowest, y - by);
                            highest = Math.max(highest, y - by);
                            if (room && y + 0.5 < pile) {
                                how[i] |= FALLEN;
                                continue;
                            }
                            s[i] = s[i] == WET || y < stands ? WET : DRY;
                            how[i] |= (byte) (bare ? BARE : room ? 0 : middle ? MIDDLE | PASSAGE : PASSAGE);
                        }
                    }
            }
            if (without == 8 && s != null) {
                lowest = 0;
                highest = H - 1;
            }
            // (nothing open in the section or next to it)
            if (highest < MORE - 1 || lowest > MORE + 16) return any;
            for (int c = 0; c < W * W; c++) {
                if (top[c] >= by + H) continue;
                int sea = land.water(bx + c % W, bz + c / W);
                for (int y = Math.max(by, top[c]); y < by + H; y++) s[(y - by) * W * W + c] = y < sea ? RIVER : OUTSIDE;
            }
            byte[] t = without == 1 ? s.clone() : sealed(s, lowest, highest);
            if (without != 4) floors(t, lowest, highest);
            return finish(x0, y0, z0, r, s, t, how, out, Math.max(0, lowest - MORE - 1), Math.min(15, highest - MORE + 1)) || any;
        }

        private void heights() {
            final int n = W + 2 * SIDE;
            int[] h = new int[n * n];
            for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) h[z * n + x] = r.top(x0 - 1 + x - SIDE, z0 - 1 + z - SIDE);
            top = new int[W * W];
            roof = new int[W * W];
            soil = new int[W * W];
            Arrays.fill(soil, -1);
            for (int z = 0; z < W; z++)
                for (int x = 0; x < W; x++) {
                    int o = (z + SIDE) * n + x + SIDE;
                    top[z * W + x] = h[o];
                    roof[z * W + x] = Math.min(h[o], Math.min(Math.min(h[o - SIDE], h[o + SIDE]), Math.min(h[o - SIDE * n], h[o + SIDE * n]))) - CavePlan.ROOF;
                }
        }
    }

    /** The ground that slid off within a section. */
    private boolean slid(Record r, int x0, int y0, int z0, byte[] out) {
        int[] left = r.left[(z0 - r.z0 >> 4) * r.side + (x0 - r.x0 >> 4)];
        boolean any = false;
        for (int i = 0; left != null && i < 256; i++) {
            if (left[i] >= y0 + 16) continue;
            int top = land.top(x0 + (i & 15), z0 + (i >> 4));
            for (int y = Math.max(y0, left[i]); y < Math.min(y0 + 16, top); y++) {
                out[y - y0 << 8 | i] = AIR;
                any = true;
            }
        }
        return any;
    }

    /** Closes what is dry beside or under water, and water beside or over an open slope or a river. The outermost ring is not made. */
    private static byte[] sealed(byte[] s, int lowest, int highest) {
        byte[] t = s.clone();
        final int L = W * W;
        for (int y = lowest; y <= highest; y++)
            for (int z = 1; z < W - 1; z++)
                for (int x = 1; x < W - 1; x++) {
                    int i = y * L + z * W + x;
                    if (s[i] == DRY) {
                        if (wet(s[i - 1]) || wet(s[i + 1]) || wet(s[i - W]) || wet(s[i + W]) || y < H - 1 && wet(s[i + L])) t[i] = ROCK;
                    } else if (s[i] == WET) {
                        if (s[i - 1] > WET || s[i + 1] > WET || s[i - W] > WET || s[i + W] > WET || y > 0 && s[i - L] > WET || y < H - 1 && s[i + L] == RIVER) t[i] = ROCK;
                    }
                }
        return t;
    }

    private static boolean wet(byte s) {
        return s == WET || s == RIVER;
    }

    /** Closes the lowest open block over a floor that is only one block thick. */
    private static void floors(byte[] t, int lowest, int highest) {
        final int L = W * W;
        for (int c = 0; c < L; c++)
            for (int y = highest; y >= Math.max(2, lowest); y--) {   // (from above, so that each block sees the ones below it as they were)
                int i = y * L + c;
                if ((t[i] == DRY || t[i] == WET) && t[i - L] == ROCK && t[i - 2 * L] != ROCK) t[i] = ROCK;
            }
    }

    /** Floors, stones and what else is seen, and the result. */
    private boolean finish(int x0, int y0, int z0, Record r, byte[] s, byte[] t, byte[] how, byte[] out, int from, int to) {
        final int L = W * W;
        boolean any = false;
        for (int z = 0; z < 16; z++)
            for (int x = 0; x < 16; x++) {
                int c = (z + 1) * W + x + 1, wx = x0 + x, wz = z0 + z;
                long h = CavePlan.mix(plan.seed + wx * 0x3C6EF372L + wz * 0x1B873593L);
                double wide = Double.NaN;   // (to the next joint that drips, and worked out only where it matters)
                int firm = Integer.MIN_VALUE;   // (first loose block, asked for only where something would lie on the wall)
                for (int y = from; y <= to; y++) {
                    int i = (y + MORE) * L + c, o = y << 8 | z << 4 | x;
                    byte is = t[i];
                    if (is == OUTSIDE || is == RIVER || is == ROCK && (how[i] & FALLEN) == 0 && !beside(s, t, i)) continue;
                    if (is == WET) {
                        out[o] = WATER;
                        any = true;
                        continue;
                    }
                    double rich = rich(r, wx, y0 + y, wz);
                    if (wide != wide) wide = r.joints.length == 0 ? 9 : drips(r, wx + 0.5, wz + 0.5);
                    if (is == DRY && heaped(r, t, i, wx, y0 + y, wz)) out[o] = heap(r, wx, y0 + y, wz);
                    else if (is == DRY) out[o] = (how[i] & BARE) != 0 ? AIR : stone(t, how, i, rich * (wide < 0.8 ? 0.5 : 0.04), h);
                    else {
                        out[o] = rock(s, t, how, i, wide, rich, wx, y0 + y, wz);
                        if (out[o] == ROCK) continue;
                        if (firm == Integer.MIN_VALUE) firm = land.top(wx, wz) - (y0 + 16 < land.top(wx, wz) - thickest ? 0 : land.soil(wx, wz));
                        if (y0 + y >= firm && without != 7) out[o] = ROCK;   // (what is loose stays as it is)
                    }
                    any |= out[o] != ROCK;
                }
            }
        return any;
    }

    /** Whether anything open is next to a block of rock. */
    private static boolean beside(byte[] s, byte[] t, int i) {
        final int L = W * W;
        return t[i + L] == DRY || t[i + L] == WET || t[i - L] == DRY || s[i - 1] == DRY || s[i + 1] == DRY || s[i - W] == DRY || s[i + W] == DRY;
    }

    /** Whether a block belongs to the heap on a sill, which must lie on something. */
    private static boolean heaped(Record r, byte[] t, int i, int x, int y, int z) {
        int[] heap = r.heap[(z - r.z0 >> 4) * r.side + (x - r.x0 >> 4)];
        if (heap == null) return false;
        int c = (z & 15) << 4 | x & 15, lo = heap[2 * c], hi = heap[2 * c + 1];
        if (hi > STONES / 2) hi -= STONES;
        if (y < lo || y >= hi) return false;
        int down = 1;
        while (down < MORE && t[i - down * W * W] == DRY) down++;
        return t[i - down * W * W] == ROCK && y - down >= lo - 1;
    }

    private byte heap(Record r, int x, int y, int z) {
        double u = CavePlan.unit(plan.seed + x * 0x3C6EF372L + z * 0x1B873593L + y * 0x4CF5AD43L);
        if (r.heap[(z - r.z0 >> 4) * r.side + (x - r.x0 >> 4)][((z & 15) << 4 | x & 15) * 2 + 1] > STONES / 2) return u < 0.35 ? GRAVEL : RUBBLE;
        return u < 0.5 ? EARTH : u < 0.8 ? GRAVEL : RUBBLE;
    }

    /** Distance (blocks) to the nearest of the narrow joints that water drips from. */
    private static double drips(Record r, double x, double z) {
        double near = 9;
        for (int k = 0; k + 2 < r.joints.length; k += 3) {
            double apart = 7 + 2 * k / 3.0, u = (x * r.joints[k] + z * r.joints[k + 1]) / apart;
            if (CavePlan.unit(r.seed + 977 * (long) Math.rint(u) + k) < 0.55) near = Math.min(near, Math.abs(u - Math.rint(u)) * apart);
        }
        return near;
    }

    /** How much drips from the roof hereabouts, 0 .. 1: some stretches are full of stones, others bare. */
    private static double rich(Record r, int x, int y, int z) {
        double u = x / 40.0, v = z / 40.0;
        int i = (int) Math.floor(u), j = (int) Math.floor(v), k = Math.floorDiv(y, 28);
        u -= i;
        v -= j;
        double a = (1 - u) * part(r, i, k, j) + u * part(r, i + 1, k, j), b = (1 - u) * part(r, i, k, j + 1) + u * part(r, i + 1, k, j + 1), q = (1 - v) * a + v * b;
        return Math.max(0, Math.min(1, 2.2 * (q - 0.32)));
    }

    private static double part(Record r, int i, int k, int j) {
        return CavePlan.unit(r.seed + i * 0x2C1B3C6DL + j * 0x297A2D39L + k * 0x5BD1E995L);
    }

    /** Air, or part of a stone that hangs from the roof or stands on the floor under it. */
    private static byte stone(byte[] t, byte[] how, int i, double share, long h) {
        final int L = W * W;
        int up = 0, down = 0;
        while (up < 8 && t[i + (up + 1) * L] == DRY) up++;
        while (down < 8 && t[i - (down + 1) * L] == DRY) down++;
        int run = up + down + 1;
        if (run < 3 || CavePlan.unit(h) > share) return AIR;
        if (up < 8 && t[i + (up + 1) * L] != ROCK) return AIR;
        boolean over = down == 8 || t[i - (down + 1) * L] == ROCK, middle = down < 8 && (how[i - down * L] & MIDDLE) != 0 || down == 8 && (how[i] & MIDDLE) != 0;
        double u = CavePlan.unit(h + 1), v = CavePlan.unit(h + 2);
        int hangs = Math.min(1 + (int) (3.99 * u * u), middle ? run - 3 : (run - 1) / 2), stands = middle || !over || v > 0.7 ? 0 : Math.min(1 + (int) (3 * u * v), run - hangs - 1);
        if (!middle && over && run <= 5 && v < 0.2) {   // grown together
            hangs = (run + 1) / 2;
            stands = run - hangs;
        }
        if (up < hangs) return (byte) (HANGS + part(hangs, up));
        if (down < stands) return (byte) (STANDS + part(stands, down));
        return AIR;
    }

    /** Which part of a pointed stone {@code long_} blocks long is {@code at} blocks from the rock. */
    private static int part(int length, int at) {
        int tip = length - 1 - at;
        return tip <= 1 ? tip : at == 0 ? 3 : 2;
    }

    private double patch(double u, double v) {
        int i = (int) Math.floor(u), j = (int) Math.floor(v);
        u -= i;
        v -= j;
        u *= u * (3 - 2 * u);
        v *= v * (3 - 2 * v);
        return (1 - v) * ((1 - u) * spot(i, j) + u * spot(i + 1, j)) + v * ((1 - u) * spot(i, j + 1) + u * spot(i + 1, j + 1));
    }

    private double spot(int i, int j) {
        return CavePlan.unit(plan.seed + i * 0x165667B1L + j * 0x27D4EB2FL + 77);
    }

    /** What the rock round a passage is covered with. */
    private byte rock(byte[] s, byte[] t, byte[] how, int i, double wide, double rich, int x, int y, int z) {
        final int L = W * W;
        // (large blocks of the rock itself, and small stuff between them)
        if ((how[i] & FALLEN) != 0 && s[i] == ROCK) return CavePlan.unit(plan.seed + Math.floorDiv(x, 3) * 0x1D8E4E27L + Math.floorDiv(z, 3) * 0x7C5F3A19L + Math.floorDiv(y, 2)) < 0.6 ? ROCK : RUBBLE;
        byte over = t[i + L], under = t[i - L];
        // (in hard rock nothing was dissolved that could settle again: stones that fell from the walls, and what they weather to)
        if (((how[i + L] | how[i - L] | how[i - 1] | how[i + 1] | how[i - W] | how[i + W]) & BARE) != 0) {
            if (over != DRY || (how[i + L] & BARE) == 0) return ROCK;
            double u = patch(x / 4.0, z / 4.0) + 0.25 * (CavePlan.unit(plan.seed + x * 0x3C6EF372L + z * 0x1B873593L + y) - 0.5);
            return u < 0.36 ? GRAVEL : u > 0.72 ? RUBBLE : ROCK;
        }
        if (over == DRY || over == WET) {
            int f = how[i + L];
            if (over == DRY && wide < 0.8 && rich > 0.35 && (f & MIDDLE) == 0) return FLOWSTONE;
            if ((f & PASSAGE) == 0) return ROCK;
            // what the water left lies in patches: gravel where it ran, clay where it stood
            double u = patch(x / 5.0, z / 5.0) + 0.12 * (CavePlan.unit(plan.seed + x * 0x3C6EF372L + z * 0x1B873593L + y) - 0.5);
            return over == WET ? u < 0.45 ? CLAY : u > 0.75 ? GRAVEL : ROCK : (f & MIDDLE) != 0 ? u < 0.5 ? GRAVEL : u > 0.78 ? CLAY : ROCK : u < 0.3 ? GRAVEL : u > 0.7 ? CLAY : ROCK;
        }
        if (wide >= 1.3 || rich < 0.5) return ROCK;
        return under == DRY || s[i - 1] == DRY || s[i + 1] == DRY || s[i - W] == DRY || s[i + W] == DRY ? FLOWSTONE : ROCK;
    }
}
