package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.End;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Kind;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Mark;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.function.IntFunction;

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
 * </ul>
 */
public final class CaveBlocks {
    /** The finished ground. */
    public interface Land {
        /** The first block over the ground, under rivers and lakes over their bed. */
        int top(int x, int z);

        /** The first block over a river, a lake or the sea, {@link #NO_WATER} where there is none. */
        int water(int x, int z);

        /** Whether a house, a castle, a road, a field, a bridge or a quay is, or will be, in a rectangle. */
        boolean built(double x0, double z0, double x1, double z1);
    }

    public static final int NO_WATER = Integer.MIN_VALUE;

    /**
     * What a block becomes. ROCK: it stays as it is. FLOWSTONE, GRAVEL, CLAY and RUBBLE (what fell from a roof) are solid. The
     * last two are pointed stones that hang or stand, plus 0 for the tip, 1 next to it, 2 for the middle and 3 at the rock.
     */
    public static final byte ROCK = 0, AIR = 1, WATER = 2, FLOWSTONE = 3, GRAVEL = 4, CLAY = 5, RUBBLE = 6, HANGS = 8, STANDS = 12;

    /** How far (blocks) a mouth or a shaft is led on to where the finished ground is, which has more detail than the plan's. */
    private static final int ON = 24;
    /** Rock (blocks) kept beside passages where the ground falls away steeply. */
    private static final int SIDE = 3;

    private final CavePlan plan;
    private final IntFunction<CaveNet> nets;
    private final Land land;
    private final Record[] records;

    /** For checks: a rule left out. 0 none, 1 water sealed, 2 roof, 3 what is built, 4 thin floors, 5 water in dips, 6 shafts and mouths led on. */
    int without;

    public CaveBlocks(CavePlan plan, IntFunction<CaveNet> nets, Land land) {
        this.plan = plan;
        this.nets = nets;
        this.land = land;
        this.records = new Record[plan.regions()];
    }

    /** How far (blocks) round a shaft the ground may be open. */
    private static final int ROUND = 16;

    /** A piece as it is dug: {@code open} where it may come up to the surface, under a shaft only close to it. */
    private record Way(Piece piece, boolean open, double x, double z) {
        Way(Piece piece, boolean open) {
            this(piece, open, Double.NaN, Double.NaN);
        }

        boolean open(int bx, int bz) {
            double dx = bx + 0.5 - x, dz = bz + 0.5 - z;
            return open && !(dx * dx + dz * dz > ROUND * ROUND);   // (a mouth has no place: true)
        }
    }

    /** The pieces of a region, by the column of 16 x 16 blocks. */
    private final class Record {
        final double water;
        final long seed;
        final double[] joints;
        final int x0, z0, side;
        final Way[][] ways;
        int shut;

        Record(int region) {
            CaveNet net = nets.apply(region);
            water = net.water;
            seed = plan.seed(region);
            side = plan.blocks / 16;
            x0 = region % plan.n * plan.blocks;
            z0 = region / plan.n * plan.blocks;
            joints = plan.rock.joints(plan.ground.originX() + (x0 + plan.blocks / 2.0) * plan.mpb, plan.ground.originZ() + (z0 + plan.blocks / 2.0) * plan.mpb);
            ways = new Way[side * side][];
            for (Way w : openings(net)) {
                double[] b = CaveShape.box(w.piece);
                for (int cz = Math.max(0, (int) Math.floor((b[2] - z0) / 16)); cz <= Math.min(side - 1, Math.floor((b[5] - z0) / 16)); cz++)
                    for (int cx = Math.max(0, (int) Math.floor((b[0] - x0) / 16)); cx <= Math.min(side - 1, Math.floor((b[3] - x0) / 16)); cx++) {
                        Way[] a = ways[cz * side + cx];
                        a = ways[cz * side + cx] = a == null ? new Way[1] : Arrays.copyOf(a, a.length + 1);
                        a[a.length - 1] = w;
                    }
            }
        }

        /** The pieces of a net, mouths and shafts led on to the finished ground, or left shut where they must not be open. */
        private List<Way> openings(CaveNet net) {
            Way[] all = new Way[net.pieces.size()];
            for (int i = 0; i < all.length; i++) all[i] = new Way(net.pieces.get(i), false);
            for (Mark m : net.marks) if (m.end() == End.SINK && m.next() >= 0) shaft(net, m.next(), all);
            for (int i = 0; i < all.length; i++) if (all[i].piece.kind() == Kind.MOUTH) all[i] = mouth(all[i].piece, net.next[i] < 0);
            return List.of(all);
        }

        private void shaft(CaveNet net, int first, Way[] all) {
            Piece p = net.pieces.get(first);
            int x = (int) Math.floor(p.ax()), z = (int) Math.floor(p.az()), top = land.top(x, z);
            boolean shut = without != 6 && top > p.ay() + ON;
            for (int dz = -8; dz <= 8; dz += 2) for (int dx = -8; dx <= 8; dx += 2) shut |= land.water(x + dx, z + dz) != NO_WATER;
            double[] box = {p.ax(), p.az(), p.ax(), p.az()};
            int n = 0;
            for (int i = first; i >= 0 && n < 8; i = net.next[i], n++) {
                Piece q = net.pieces.get(i);
                if (n > 0 && land.top((int) Math.floor(q.ax()), (int) Math.floor(q.az())) - q.ay() - 2 * q.high() > CavePlan.ROOF + 2) break;
                reach(box, q);
            }
            if (without != 3) shut |= land.built(box[0], box[1], box[2], box[3]);
            if (shut) {
                this.shut++;
                return;
            }
            for (int i = first; n-- > 0; i = net.next[i]) all[i] = new Way(net.pieces.get(i), true, p.ax(), p.az());
            if (top > p.ay() && without != 6) all[first] = new Way(new Piece(p.kind(), p.level(), p.ax(), top, p.az(), p.bx(), p.by(), p.bz(), p.half(), p.high(), p.slot(), p.lift(), p.pool()), true, p.ax(), p.az());
        }

        private Way mouth(Piece p, boolean out) {
            double ox = out ? p.bx() : p.ax(), oz = out ? p.bz() : p.az(), y = out ? p.by() : p.ay(), dx = ox - (out ? p.ax() : p.bx()), dz = oz - (out ? p.az() : p.bz());
            double l = Math.max(1e-6, Math.sqrt(dx * dx + dz * dz)), s = 0;
            boolean shut = true;
            dx /= l;
            dz /= l;
            for (; s <= (without == 6 ? 0 : ON) && shut; s++) {
                int x = (int) Math.floor(ox + s * dx), z = (int) Math.floor(oz + s * dz);
                // (every block belongs to the passages of its own region alone, so that no other one is ever needed for it)
                if (land.water(x, z) > y - 1 || x < x0 + 8 || z < z0 + 8 || x >= x0 + plan.blocks - 8 || z >= z0 + plan.blocks - 8) break;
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
            double r = p.half() + 4;
            if (without != 3) shut |= land.built(box[0] - r, box[1] - r, box[2] + r, box[3] + r);
            if (!shut) return new Way(q, true);
            this.shut++;
            return new Way(p, false);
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

    /** How many mouths and shafts of a region stay shut. */
    int shut(int region) {
        return record(region).shut;
    }

    /** The record of the region a column of 16 x 16 blocks lies in. */
    private Record about(int x0, int z0) {
        return record(Math.floorDiv(z0, plan.blocks) * plan.n + Math.floorDiv(x0, plan.blocks));
    }

    /** The pieces that may open something within a block of a column of 16 x 16 blocks. */
    private static List<Way> ways(int x0, int z0, Record r) {
        List<Way> out = new ArrayList<>();
        int cx = (x0 - r.x0) / 16, cz = (z0 - r.z0) / 16;
        for (int pz = Math.max(0, cz - 1); pz <= Math.min(r.side - 1, cz + 1); pz++)
            for (int px = Math.max(0, cx - 1); px <= Math.min(r.side - 1, cx + 1); px++) {
                if (r.ways[pz * r.side + px] == null) continue;
                for (Way w : r.ways[pz * r.side + px]) {
                    double[] b = CaveShape.box(w.piece);
                    if (b[3] >= x0 - 1 && b[0] <= x0 + 17 && b[5] >= z0 - 1 && b[2] <= z0 + 17 && !out.contains(w)) out.add(w);
                }
            }
        return out;
    }

    /** The rows of sections (height over the sea, floor of a 16th) in which a column of 16 x 16 blocks may hold something of a cave. */
    public int[] rows(int x0, int z0) {
        TreeSet<Integer> out = new TreeSet<>();
        for (Way w : ways(x0, z0, about(x0, z0))) {
            double[] b = CaveShape.box(w.piece);
            for (int r = (int) Math.floor((b[1] - 1) / 16); r <= Math.floor((b[4] + 1) / 16); r++) out.add(r);
        }
        return out.stream().mapToInt(i -> i).toArray();
    }

    // ------------------------------------------------------------------
    // One section
    // ------------------------------------------------------------------

    /** Rows known under and over a section, for stones that hang or stand across its edge; blocks along a layer of what is worked on. */
    private static final int MORE = 11, W = 18, H = 16 + 2 * MORE;
    private static final byte DRY = 1, WET = 2, OUTSIDE = 3, RIVER = 4;
    private static final byte MIDDLE = 1, PASSAGE = 2, FALLEN = 4;

    /**
     * What becomes of the blocks of a section whose lowest corner is (x0, y0, z0), all multiples of 16.
     *
     * @param out by y * 256 + z * 16 + x
     * @return whether any block changes
     */
    public boolean section(int x0, int y0, int z0, byte[] out) {
        Arrays.fill(out, ROCK);
        Record r = about(x0, z0);
        List<Way> ways = ways(x0, z0, r);
        if (ways.isEmpty()) return false;
        int bx = x0 - 1, by = y0 - MORE, bz = z0 - 1;
        int[] top = new int[W * W], roof = new int[W * W];
        byte[] s = new byte[W * W * H], how = new byte[s.length];
        boolean any = false;
        for (Way way : ways) {
            Piece p = way.piece;
            double[] b = CaveShape.box(p);
            int xa = Math.max(bx, (int) Math.floor(b[0])), xb = Math.min(bx + W - 1, (int) Math.floor(b[3])), za = Math.max(bz, (int) Math.floor(b[2])), zb = Math.min(bz + W - 1, (int) Math.floor(b[5]));
            int ya = Math.max(by, (int) Math.floor(b[1])), yb = Math.min(by + H - 1, (int) Math.floor(b[4]));
            if (xa > xb || za > zb || ya > yb) continue;
            if (!any) heights(bx, bz, top, roof);
            any = true;
            double pool = without == 5 || p.pool() != p.pool() ? Double.NEGATIVE_INFINITY : p.pool(), stands = r.water == r.water ? Math.max(pool, r.water) : pool;
            boolean room = p.kind() == Kind.ROOM;
            for (int z = za; z <= zb; z++)
                for (int x = xa; x <= xb; x++) {
                    int c = (z - bz) * W + x - bx, high = Math.min(yb, (way.open(x, z) || without == 2 ? top[c] : roof[c]) - 1);
                    if (high < ya) continue;
                    boolean middle = !room && CaveShape.aside(p, x + 0.5, z + 0.5) < 1.7;
                    double pile = room ? CaveShape.pile(p, x, z, plan.seed) : 0;
                    for (int y = ya; y <= high; y++) {
                        if (!CaveShape.open(p, x + 0.5, y + 0.5, z + 0.5)) continue;
                        int i = (y - by) * W * W + c;
                        if (room && y + 0.5 < pile) {
                            how[i] |= FALLEN;
                            continue;
                        }
                        s[i] = s[i] == WET || y < stands ? WET : DRY;
                        how[i] |= (byte) (room ? 0 : middle ? MIDDLE | PASSAGE : PASSAGE);
                    }
                }
        }
        if (!any) return false;
        for (int c = 0; c < W * W; c++) {
            if (top[c] >= by + H) continue;
            int sea = land.water(bx + c % W, bz + c / W);
            for (int y = Math.max(by, top[c]); y < by + H; y++) s[(y - by) * W * W + c] = y < sea ? RIVER : OUTSIDE;
        }
        byte[] t = without == 1 ? s.clone() : sealed(s);
        if (without != 4) floors(t);
        return finish(x0, y0, z0, r, s, t, how, out);
    }

    private void heights(int bx, int bz, int[] top, int[] roof) {
        final int n = W + 2 * SIDE;
        int[] h = new int[n * n];
        for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) h[z * n + x] = land.top(bx + x - SIDE, bz + z - SIDE);
        for (int z = 0; z < W; z++)
            for (int x = 0; x < W; x++) {
                int o = (z + SIDE) * n + x + SIDE;
                top[z * W + x] = h[o];
                roof[z * W + x] = Math.min(h[o], Math.min(Math.min(h[o - SIDE], h[o + SIDE]), Math.min(h[o - SIDE * n], h[o + SIDE * n]))) - CavePlan.ROOF;
            }
    }

    /** Closes what is dry beside or under water, and water beside or over an open slope or a river. The outermost ring is not made. */
    private static byte[] sealed(byte[] s) {
        byte[] t = s.clone();
        final int L = W * W;
        for (int y = 0; y < H; y++)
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
    private static void floors(byte[] t) {
        final int L = W * W;
        for (int c = 0; c < L; c++)
            for (int y = H - 1; y >= 2; y--) {   // (from above, so that each block sees the ones below it as they were)
                int i = y * L + c;
                if ((t[i] == DRY || t[i] == WET) && t[i - L] == ROCK && t[i - 2 * L] != ROCK) t[i] = ROCK;
            }
    }

    /** Floors, stones and what else is seen, and the result. */
    private boolean finish(int x0, int y0, int z0, Record r, byte[] s, byte[] t, byte[] how, byte[] out) {
        final int L = W * W;
        boolean any = false;
        for (int z = 0; z < 16; z++)
            for (int x = 0; x < 16; x++) {
                int c = (z + 1) * W + x + 1, wx = x0 + x, wz = z0 + z;
                long h = CavePlan.mix(plan.seed + wx * 0x3C6EF372L + wz * 0x1B873593L);
                double wide = r.joints.length == 0 ? 9 : drips(r, wx + 0.5, wz + 0.5);
                for (int y = 0; y < 16; y++) {
                    int i = (y + MORE) * L + c, o = y << 8 | z << 4 | x;
                    byte is = t[i];
                    if (is == OUTSIDE || is == RIVER) continue;
                    double rich = rich(r, wx, y0 + y, wz);
                    if (is == WET) out[o] = WATER;
                    else if (is == DRY) out[o] = stone(t, how, i, rich * (wide < 0.8 ? 0.5 : 0.04), h);
                    else out[o] = rock(s, t, how, i, wide, rich, wx, y0 + y, wz);
                    any |= out[o] != ROCK;
                }
            }
        return any;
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
