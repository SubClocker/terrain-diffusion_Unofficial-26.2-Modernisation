package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;

/**
 * Footbridges: how people on foot cross a stream. The wide roads have their own bridges ({@link Bridges}); these are one or
 * two columns wide between their rails and as short as the water allows, for most streams are one to three blocks wide and
 * lie flush with their banks.
 *
 * <p>One is fitted to its place first ({@link #fit}): it finds the level of every column of its deck, in half blocks, so that
 * nobody has to jump: half a block up or down from one column to the next, from the ground on one bank to the ground on the
 * other. Where the banks are low the deck climbs over the water on steps of its own, where they are high it lies between
 * them. Over a stream three blocks wide or more the middle two columns leave a block of air above the water, room for a boat;
 * in a place with boats of its own the hump goes a block higher. Then it takes its ground ({@link #claim}) and is drawn
 * ({@link #build}). Nothing stands in the water but posts and piers, and stepping stones where the water is one block deep and
 * too narrow for a boat.
 *
 * <p>Which kind it is follows what is at hand and what it costs: a log in the forest and at a poor place, never in the
 * streets of a rich one ({@link Crossings}), slabs of stone where the fields are full of them, a small vault where masons
 * work, a roof over the planks in rich snowy country. The kinds are the usual ones of old country footpaths; how they are
 * shared out among the regions is a choice of the mod.
 */
final class Footbridges {
    enum Kind {
        /** One squared log, with a handrail. */
        LOG,
        /** Two logs side by side, in the tropics poles of bamboo. */
        LOGS,
        /** Planks on two beams, a rail on one side. */
        PLANKS,
        /** The same with a rail on both sides and posts at its ends. */
        RAILED,
        /** Planks that climb high enough for a boat to pass under them. */
        HUMP,
        /** A plank walk on low posts, that goes on over wet ground. */
        WALK,
        /** Slabs of stone from pier to pier. */
        SLABS,
        /** A small humped vault, without or with low walls. */
        ARCH,
        /** Stepping stones. */
        STONES,
        /** Planks under a little roof. */
        ROOFED,
        /** A deck hung on ropes over a gorge. */
        ROPE
    }

    /**
     * The water to be crossed, along an axis of the grid.
     *
     * @param cross the first of the {@code clear} rows people walk on
     * @param from  first and last wet column of these rows
     * @param wl    first block of air above the water
     * @param width how wide the stream is measured straight across, whatever way the bridge goes
     */
    record Site(boolean alongX, int cross, int clear, int from, int to, int wl, int width) {
        int span() {
            return to - from + 1;
        }
    }

    /** What is being built and by whom. {@code boats}: people here have boats; {@code daily}: many cross every day. */
    record Job(Palette pal, double wealth, boolean boats, boolean daily, long seed) {
    }

    /** The steps in which it is built, as in {@link Bridges}. */
    private static final int FOOT = 1, FILL = 4, DECK = 5, RAIL = 6, LAMPS = 7;
    /** How far the ends may lie from the water, and how much of the bank counts for the level of the deck. */
    private static final int REACH = 8, ZONE = 4;

    final Kind kind;
    final Site at;
    private final Job job;
    private final Palette pal;
    private final Terrain t;
    /** Rows of rail or posts before the first and behind the last row people walk on. */
    private final int lo, hi;
    /** Walking level of each column from {@code at.from - REACH} on, in half blocks. */
    private final int[] lv;
    /** The columns of natural ground at both ends, and the middle two columns under which a boat passes. */
    private int head0, head1;
    private final int c0, c1;
    /** When it was built, by the count of the plan that has it. */
    int age;
    /** The posts at its ends that were left out for a way, one bit for each end and side. */
    private int gone;

    private Overlay o;

    private Footbridges(Terrain t, Kind kind, Site at, Job job) {
        this.t = t;
        this.kind = kind;
        this.at = at;
        this.job = job;
        this.pal = job.pal;
        boolean odd = (job.seed & 1) == 0, rail = at.span() > 2 || drop() > 1 || at.span() > 1 && u(1, 1) < 0.35 + job.wealth || kind == Kind.LOG && u(1, 1) < 0.7;
        lo = switch (kind) {
            case RAILED, HUMP, ROOFED, ROPE -> 1;
            case ARCH -> walled() ? 1 : 0;
            case LOG, PLANKS -> odd && rail ? 1 : 0;
            case WALK -> odd ? 1 : 0;
            default -> 0;
        };
        hi = switch (kind) {
            case RAILED, HUMP, ROOFED, ROPE -> 1;
            case ARCH -> walled() ? 1 : 0;
            case LOG, PLANKS -> !odd && rail ? 1 : 0;
            case WALK -> odd ? 0 : 1;
            default -> 0;
        };
        c0 = Math.floorDiv(at.from + at.to, 2);
        c1 = c0 + 1 > at.to ? c0 : c0 + 1;
        lv = new int[at.span() + 2 * REACH];
    }

    private boolean walled() {
        return at.span() > 3 && u(1, 2) < 0.2 + job.wealth || drop() > 2;
    }

    private double u(int a, int b) {
        return SettlementIndex.unit(SettlementIndex.mix(job.seed, a, b));
    }

    private int x(int c, int r) {
        return at.alongX ? c : at.cross + r;
    }

    private int z(int c, int r) {
        return at.alongX ? at.cross + r : c;
    }

    private int ground(int c, int r) {
        return t.ground(x(c, r), z(c, r));
    }

    /** The ground, or the water's face where a side of the bridge hangs over it: nothing but posts of the deck goes into the water. */
    private int base(int c, int r) {
        return wet(c, r) ? at.wl : ground(c, r);
    }

    private boolean wet(int c, int r) {
        return t.wet(x(c, r), z(c, r));
    }

    /** Walking level of a column of the deck, in half blocks. */
    int level(int c) {
        return lv[c - at.from + REACH];
    }

    /** The ground at one end, where the path begins: column along the axis; row 0 is the first one people walk on. */
    int head(int end) {
        return end == 0 ? head0 : head1;
    }

    int headX(int end, int r) {
        return x(head(end), r);
    }

    int headZ(int end, int r) {
        return z(head(end), r);
    }

    /** How high the lower bank stands above the water. */
    private int drop() {
        return Math.min(bank(at.from - 1), bank(at.to + 1)) - at.wl;
    }

    /** The ground under a column of the deck, the higher one of its rows; the least number where a row is wet. */
    private int bank(int c) {
        int g = Integer.MIN_VALUE;
        for (int r = 0; r < at.clear; r++) {
            if (wet(c, r)) return Integer.MIN_VALUE;
            g = Math.max(g, ground(c, r));
        }
        return g;
    }

    // ================================================================================================= choice

    /**
     * The kinds that suit a place, the likeliest first. The people of one settlement keep to what they know: {@code custom}
     * is a number of the place (0 to 1) that favours the same kind at each of its streams.
     *
     * @param marsh whether the banks are wet ground
     * @param depth of the water in blocks
     */
    static List<Kind> kinds(Site s, Job j, int drop, int depth, boolean marsh, double custom) {
        Tradition tr = j.pal.tradition();
        double w = j.wealth, poor = Math.max(0, 1 - 2.2 * w), rich = Math.max(0, Math.min(1, 2 * w - 0.7));
        double[] q = new double[Kind.values().length];
        // wood
        boolean timber = tr == Tradition.BOREAL || tr == Tradition.TROPICS || tr == Tradition.HIGHLAND || tr == Tradition.WET_HILLS || tr == Tradition.NORTH_COAST;
        boolean bare = tr == Tradition.DESERT || tr == Tradition.SAVANNA;
        double wood = timber ? 1 : bare ? 0.35 : 0.7;
        q[Kind.LOG.ordinal()] = s.clear == 1 && s.span() <= 6 ? wood * (0.4 + poor) : 0;
        q[Kind.LOGS.ordinal()] = s.span() <= 6 ? wood * (0.35 + 0.8 * poor) * (tr == Tradition.TROPICS ? 2 : 1) : 0;
        q[Kind.PLANKS.ordinal()] = wood * (0.7 + 0.3 * poor);
        q[Kind.RAILED.ordinal()] = s.span() >= 2 || drop > 1 ? wood * (0.3 + w) : 0;
        q[Kind.HUMP.ordinal()] = s.width >= 3 && drop <= 1 && j.boats ? 6 : s.width >= 3 && drop <= 1 ? 0.4 * wood : 0;
        q[Kind.WALK.ordinal()] = marsh ? 5 : s.span() >= 5 && depth <= 2 ? wood * 0.6 : 0;
        q[Kind.ROOFED.ordinal()] = s.clear > 1 && s.span() >= 2 && w > 0.5 && (tr == Tradition.HIGHLAND || tr == Tradition.STEPPE || tr == Tradition.BOREAL || tr == Tradition.INLAND) ? 0.9 * rich : 0;
        // stone
        double stone = switch (tr) {
            case COAST, INLAND, DESERT -> 1;
            case WET_HILLS, HIGHLAND, NORTH_COAST -> 0.75;
            case SAVANNA -> 0.6;
            case STEPPE -> 0.35;
            case BOREAL, TROPICS -> 0.12;
        };
        if (j.pal.rubbleStem().equals("brick")) stone *= 0.3;   // no stone within carting distance
        q[Kind.SLABS.ordinal()] = s.span() <= 10 && depth <= 4 ? stone * (0.75 + 0.4 * poor) : 0;
        q[Kind.ARCH.ordinal()] = s.span() <= 10 && (s.span() > 1 || drop > 0) ? stone * (0.25 + 1.1 * w) : 0;
        q[Kind.STONES.ordinal()] = depth <= 1 && drop <= 1 && s.width <= 2 && s.span() >= 2 && !j.daily ? 0.5 + 1.4 * poor : 0;
        q[Kind.ROPE.ordinal()] = drop >= 6 && s.span() >= 6 ? 8 : 0;
        // whole logs and beams would have to lie high over low banks to let a boat through
        if (s.width >= 3 && drop < 1) for (Kind k : new Kind[]{Kind.LOG, Kind.LOGS, Kind.ROOFED}) q[k.ordinal()] *= 0.3;
        // a boat of the place goes under all of its bridges
        if (j.boats && s.width >= 4) for (Kind k : new Kind[]{Kind.LOG, Kind.LOGS, Kind.WALK, Kind.SLABS}) q[k.ordinal()] *= 0.1;
        double[] key = new double[q.length];
        List<Kind> all = new ArrayList<>();
        for (Kind k : Kind.values()) {
            int i = k.ordinal();
            if (q[i] <= 0) continue;
            double known = SettlementIndex.unit(SettlementIndex.mix((long) (custom * 1e9), i, 5)), own = SettlementIndex.unit(SettlementIndex.mix(j.seed, i, 6));
            key[i] = Math.pow(0.6 * known + 0.4 * own, 1 / q[i]);
            all.add(k);
        }
        all.sort(Comparator.comparingDouble((Kind k) -> -key[k.ordinal()]).thenComparingInt(Enum::ordinal));
        return all;
    }

    // ================================================================================================= fitting

    /** Fits a kind to a place; null where it would have to climb too far or finds no dry ground at its ends. */
    static Footbridges fit(Terrain t, Site at, Kind kind, Job job) {
        Footbridges b = new Footbridges(t, kind, at, job);
        return b.levels() ? b : null;
    }

    private boolean levels() {
        int n = lv.length, none = Integer.MIN_VALUE / 2, w = 2 * at.wl, left = bank(at.from - 1), right = bank(at.to + 1);
        if (left == Integer.MIN_VALUE || right == Integer.MIN_VALUE) return false;
        int[] m = new int[n];
        Arrays.fill(m, none);
        // least level over the water, and over the middle where a boat passes; the lowest slab lies on the banks, just above the water
        int low = switch (kind) {
            case STONES -> 0;
            case PLANKS, SLABS, WALK, HUMP, ROPE -> 1;
            case RAILED -> at.span() > 1 ? 1 : 2;
            default -> 2;
        };
        int boat = switch (kind) {
            case LOG, LOGS, ARCH, ROOFED -> 4;
            default -> 3;
        };
        for (int c = at.from - ZONE; c <= at.to + ZONE; c++) {
            int i = c - at.from + REACH;
            if (c < at.from || c > at.to) {
                int g = bank(c);
                if (g != Integer.MIN_VALUE) m[i] = 2 * g;
                continue;
            }
            // between banks of different height it slopes
            m[i] = Math.max(w + low, Math.floorDiv(2 * (left * (at.to + 1 - c) + right * (c - at.from + 1)), at.span() + 1));
            if (kind != Kind.STONES && at.width >= 3 && (c == c0 || c == c1)) m[i] = Math.max(m[i], w + boat);
        }
        int mid = c0 - at.from + REACH, mid1 = c1 - at.from + REACH, s0 = REACH - 1, s1 = n - REACH;
        switch (kind) {
            case HUMP -> m[mid] = m[mid1] = Math.max(Math.max(m[mid], Math.max(m[s0], m[s1]) + 2), w + (job.boats && at.width >= 4 ? 5 : 3));
            case RAILED -> m[mid] = m[mid1] = Math.max(m[mid], Math.max(m[s0], m[s1]) + (at.span() > 2 ? 1 : 0));
            case ARCH -> m[mid] = m[mid1] = Math.max(m[mid], Math.max(m[s0], m[s1]) + Math.max(1, at.span() / 2));
            case PLANKS -> {
                if (at.span() > 4) m[mid] = m[mid1] = Math.max(m[mid], Math.max(m[s0], m[s1]) + 1);
            }
            case LOG, LOGS, SLABS, ROOFED -> {
                // one level from bank to bank; logs and beams are whole blocks
                int top = none;
                for (int i = s0; i <= s1; i++) top = Math.max(top, m[i]);
                if (kind != Kind.SLABS && (top & 1) != 0) top++;
                for (int i = s0; i <= s1; i++) m[i] = top;
            }
            case WALK -> {
                // it goes on as far as the ground is wet
                int top = none;
                for (int i = s0; i <= s1; i++) top = Math.max(top, m[i]);
                for (int i = s0; i <= s1; i++) m[i] = top;
                for (int dir = -1; dir <= 1; dir += 2)
                    for (int c = dir < 0 ? at.from - 1 : at.to + 1, k = 0; k < REACH - 3 && marsh(c) && bank(c) != Integer.MIN_VALUE; c += dir, k++) m[c - at.from + REACH] = Math.max(2 * bank(c) + 1, top);
            }
            default -> {
            }
        }
        for (int i = 0; i < n; i++) {
            lv[i] = none;
            for (int j = 0; j < n; j++) if (m[j] != none) lv[i] = Math.max(lv[i], m[j] - Math.abs(i - j));
        }
        if (kind == Kind.ROPE) sag();
        // stones that rise out of the water would have to stand side by side
        if (kind == Kind.STONES) for (int c = at.from; c <= at.to; c++) if (level(c) > w) return false;
        head0 = end(-1);
        head1 = end(1);
        return head0 != Integer.MIN_VALUE && head1 != Integer.MIN_VALUE && at.to + at.from <= 2 * head1 && head1 - head0 <= at.span() + 13;
    }

    private boolean marsh(int c) {
        if (t.marsh == null) return false;
        for (int r = 0; r < at.clear; r++) if (t.in(x(c, r), z(c, r)) && t.marsh[t.i(x(c, r), z(c, r))]) return true;
        return false;
    }

    /** The first column outwards where the deck has come down to the ground. */
    private int end(int dir) {
        for (int c = dir < 0 ? at.from - 1 : at.to + 1, k = 1; k < REACH; k++, c += dir) {
            int g = bank(c);
            if (g == Integer.MIN_VALUE) return Integer.MIN_VALUE;
            if (level(c) <= 2 * g) return c;
        }
        return Integer.MIN_VALUE;
    }

    /** The ropes hang through in the middle. */
    private void sag() {
        int s0 = REACH - 1, s1 = lv.length - REACH;
        double deep = Math.min(2.5, 0.07 * (s1 - s0));
        for (int i = s0 + 1; i < s1; i++) {
            double q = (i - s0) / (double) (s1 - s0);
            lv[i] = (int) Math.round(lv[s0] + (lv[s1] - lv[s0]) * q - 8 * deep * q * (1 - q));
        }
        for (int i = s0 + 1; i < s1; i++) lv[i] = Math.max(lv[i - 1] - 1, Math.min(lv[i - 1] + 1, lv[i]));
        for (int i = s1 - 1; i > s0; i--) lv[i] = Math.max(lv[i + 1] - 1, Math.min(lv[i + 1] + 1, lv[i]));
    }

    interface Columns {
        /** @param foot people walk there, else it is a rail or a post */
        boolean at(int x, int z, boolean foot);
    }

    /** Whether something holds for every column it stands on or over. */
    boolean all(Columns f) {
        for (int c = head0 + 1; c < head1; c++)
            for (int r = -lo; r < at.clear + hi; r++) {
                boolean foot = r >= 0 && r < at.clear;
                if (!foot && (c < at.from - 1 || c > at.to + 1)) continue;
                if (!f.at(x(c, r), z(c, r), foot)) return false;
            }
        return true;
    }

    /** Takes its ground in a layout. */
    void claim(Layout l) {
        Columns all = (x, z, foot) -> {
            l.claim(x, z, Layout.BRIDGE, level(at.alongX ? x : z), -1);
            if (!foot) l.take(x, z);
            return true;
        };
        all(all);
        if (hung()) posts(all);
    }

    // ================================================================================================= posts on the banks

    /** Whether its roof or its ropes hang on the posts at its ends, so that none of them can be left out. */
    boolean hung() {
        return kind == Kind.ROOFED || kind == Kind.ROPE;
    }

    /** The bit of a post at an end of a rail; 0 where none stands on natural ground beside the path. */
    private int post(int c, int r) {
        // a deck that goes on over the bank takes its rails along, and those are in {@link #all}; boards over wet ground have none there
        if (kind == Kind.WALK || r >= 0 && r < at.clear || c != head0 && c != head1 || c != at.from - 1 && c != at.to + 1) return 0;
        return 1 << (c == head0 ? 0 : 2) + (r < 0 ? 0 : 1);
    }

    private boolean left(int c, int r) {
        return (gone & post(c, r)) != 0;
    }

    /** Whether something holds for every post that stands on natural ground beside the path at an end. */
    boolean posts(Columns f) {
        for (int end = 0; end < 2; end++)
            for (int r = -lo; r < at.clear + hi; r++) {
                int c = head(end);
                if (post(c, r) != 0 && !left(c, r) && !f.at(x(c, r), z(c, r), false)) return false;
            }
        return true;
    }

    /** Leaves out the posts on the banks that stand in the way of others; the rail over the water stays as it is. */
    void leave(Columns way) {
        if (hung()) return;
        for (int end = 0; end < 2; end++)
            for (int r = -lo; r < at.clear + hi; r++) {
                int c = head(end);
                if (post(c, r) != 0 && way.at(x(c, r), z(c, r), false)) gone |= post(c, r);
            }
    }

    /** Whether someone who walks along a line would come against what stands in a column. */
    static boolean meets(double[] x, double[] z, int cx, int cz) {
        for (int i = 0; i < x.length; i++)
            for (int k = i == 0 ? 3 : 0; k < 4; k++) {
                double u = (k + 1) / 4.0, px = i == 0 ? x[0] : x[i - 1] + u * (x[i] - x[i - 1]), pz = i == 0 ? z[0] : z[i - 1] + u * (z[i] - z[i - 1]);
                if (Math.max(Math.abs(px - cx - 0.5), Math.abs(pz - cz - 0.5)) < 0.8) return true;
            }
        return false;
    }

    // ================================================================================================= drawing

    private void set(int c, int y, int r, BlockState s) {
        o.set(x(c, r), y, z(c, r), s);
    }

    private BlockState along(BlockState log) {
        return log.setValue(RotatedPillarBlock.AXIS, at.alongX ? Direction.Axis.X : Direction.Axis.Z);
    }

    private BlockState across(BlockState log) {
        return log.setValue(RotatedPillarBlock.AXIS, at.alongX ? Direction.Axis.Z : Direction.Axis.X);
    }

    private Direction ahead() {
        return at.alongX ? Direction.EAST : Direction.SOUTH;
    }

    private Direction right() {
        return at.alongX ? Direction.SOUTH : Direction.EAST;
    }

    private double damp(int y) {
        return Stonework.damp(pal, Math.max(0, y - at.wl + 1), null, false, 1);
    }

    private BlockState stone(Stonework.Use use, Stonework.Form form, int c, int y, int r) {
        return Stonework.block(pal, use, form, x(c, r), y, z(c, r), 2, damp(y), Stonework.wear(0.6, job.wealth, false));
    }

    private BlockState rubble(int c, int y, int r) {
        return stone(Stonework.Use.RUBBLE, Stonework.Form.FULL, c, y, r);
    }

    private boolean bamboo() {
        return pal.tradition() == Tradition.TROPICS && u(3, 3) < 0.6;
    }

    private BlockState fence() {
        return bamboo() ? Palette.b("bamboo_fence") : pal.fence();
    }

    private BlockState post() {
        return bamboo() ? Palette.b("bamboo_block") : job.wealth > 0.4 ? pal.strippedLog() : pal.log();
    }

    /** A board of the deck; at a poor place one here and there is mended with other wood. */
    private BlockState board(int c, int r, SlabType type) {
        BlockState s = bamboo() ? Palette.b("bamboo_slab") : pal.woodSlab();
        if (job.wealth < 0.45 && !pal.arid() && u(c, 40) < 0.16) s = pal.roofSlab();
        return s.setValue(SlabBlock.TYPE, type);
    }

    /** Walking surface of one column, half blocks: a slab in the upper or the lower half of its block. */
    private void boards(int c, int r, int level) {
        set(c, (level & 1) == 0 ? (level >> 1) - 1 : level >> 1, r, board(c, r, (level & 1) == 0 ? SlabType.TOP : SlabType.BOTTOM));
    }

    /** First whole block free above a level. */
    private static int above(int level) {
        return (level + 1) >> 1;
    }

    /** Free above the deck, whatever grew there. */
    private void clear() {
        o.stage = DECK;
        for (int c = head0 + 1; c < head1; c++)
            for (int r = -lo; r < at.clear + hi; r++) {
                if ((r < 0 || r >= at.clear) && (c < at.from - 1 || c > at.to + 1)) continue;
                for (int y = level(c) >> 1; y < above(level(c)) + 3; y++) if (y >= ground(c, r) || wet(c, r)) set(c, y, r, Overlay.AIR);
            }
    }

    /** The steps up to the deck on either bank: half blocks of wood or stone on a made-up bank. */
    private void steps(boolean stone, int first, int last) {
        o.stage = FILL;
        for (int c = head0 + 1; c < head1; c++) {
            if (c >= first && c <= last) continue;
            for (int r = 0; r < at.clear; r++) {
                int lev = level(c), y = lev >> 1, g = ground(c, r);
                boolean half = (lev & 1) != 0;
                for (int q = g; q < (half ? y : y - 1); q++) set(c, q, r, rubble(c, q, r));
                if (half) set(c, y, r, stone ? stone(Stonework.Use.RUBBLE, Stonework.Form.SLAB, c, y, r) : board(c, r, SlabType.BOTTOM));
                else if (y - 1 >= g) set(c, y - 1, r, stone || job.wealth > 0.5 ? rubble(c, y - 1, r) : across(post()));
            }
        }
    }

    /** What carries an end of the deck on the bank, from two blocks down in the ground to just under it. */
    private void sill(int c, int r, int under) {
        o.stage = FOOT;
        for (int y = wet(c, r) ? at.wl : Math.min(under - 1, ground(c, r) - 1); y < under; y++) set(c, y, r, rubble(c, y, r));
    }

    /** A post from the bed or the ground to just under {@code top}. */
    private void stake(int c, int r, int top) {
        o.stage = FOOT;
        for (int y = ground(c, r) - 2; y < top; y++) set(c, y, r, post());
    }

    /** Columns in the water where a long deck is held up: beside the way of a boat, never in it. */
    private boolean held(int c) {
        return at.span() >= 6 && (c == c0 - 2 || c == c1 + 2 || at.span() >= 10 && (c == c0 - 5 || c == c1 + 5)) && c > at.from && c < at.to;
    }

    /** Draws it. Everything it needs to know it knew when it was fitted. */
    void build(Overlay to) {
        o = to;
        int stage = o.stage;
        clear();
        switch (kind) {
            case LOG, LOGS -> logs();
            case PLANKS, RAILED, HUMP -> planks();
            case WALK -> walk();
            case SLABS -> slabs();
            case ARCH -> arch();
            case STONES -> stones();
            case ROOFED -> roofed();
            case ROPE -> rope();
        }
        o.stage = stage;
        o = null;
    }

    private void logs() {
        int a = at.from - 1, b = at.to + 1, y = level(a) / 2 - 1;
        steps(false, a, b);
        for (int c = a; c <= b; c++)
            for (int r = 0; r < at.clear; r++) {
                // one of the two is older than the other, or neither was ever barked; white bark would make a poor walk
                boolean bark = kind == Kind.LOGS && !pal.wood().equals("birch") && ((r & 1) == (job.seed >> 1 & 1) || job.wealth < 0.35 && u(5, 1) < 0.4);
                if (c == a || c == b) sill(c, r, y);
                o.stage = DECK;
                set(c, y, r, along(bamboo() ? Palette.b("bamboo_block") : bark ? pal.log() : pal.strippedLog()));
            }
        o.stage = RAIL;
        for (int r : new int[]{-1, at.clear}) {
            if (r < 0 ? lo == 0 : hi == 0) continue;
            for (int c = a; c <= b; c++) {
                if (left(c, r)) continue;
                int g = base(c, r);
                boolean end = c == a || c == b;
                // the posts are nailed to the side of the log, those at the ends stand on the bank
                if (end) for (int q = g; q <= y; q++) set(c, q, r, fence());
                if (!end && (c - a) % 3 == 0 && y >= g) set(c, y, r, fence());
                if (y + 1 >= g) set(c, y + 1, r, fence());
            }
        }
    }

    /** Planks on beams, level or arched, with their rails. */
    private void planks() {
        int a = at.from - 1, b = at.to + 1;
        steps(false, a, b);
        for (int c = a; c <= b; c++) {
            int lev = level(c), y = (lev & 1) == 0 ? (lev >> 1) - 1 : lev >> 1;
            for (int r = 0; r < at.clear; r++) {
                if (c == a || c == b) sill(c, r, y);
                o.stage = DECK;
                boards(c, r, lev);
            }
            // beams under the edges where there is room above the water
            boolean way = at.width >= 3 && (c == c0 || c == c1);
            for (int r = 0; r < at.clear; r += Math.max(1, at.clear - 1)) {
                o.stage = FOOT;
                if (c > a && c < b && y - 1 >= at.wl + (way ? 1 : 0) && y - 1 >= ground(c, r)) set(c, y - 1, r, along(post()));
                if (held(c)) stake(c, r, y);
            }
        }
        for (int r : new int[]{-1, at.clear}) if (r < 0 ? lo > 0 : hi > 0) rail(r, a, b);
        lantern(a, b);
    }

    /**
     * The height of a rail: it climbs with the deck, but does not jump a block up and down for a column that lies half a block
     * higher. On a small bridge it is one block high throughout and hides nothing of the deck.
     */
    private int hand(int c) {
        if (at.span() <= 3) return level(c) >> 1;
        int y = above(level(c));
        for (int q = c - 1; q <= c + 1; q += 2) if (q >= at.from - 1 && q <= at.to + 1 && level(q) == level(c) + 1) y = Math.max(y, above(level(q)));
        return y;
    }

    /** A rail beside the deck: posts nailed to its edge every few steps and wherever it climbs, the last ones in the bank. */
    private void rail(int r, int a, int b) {
        boolean stout = kind != Kind.PLANKS && at.span() > 5;
        for (int c = a; c <= b; c++) {
            int foot = hand(c), g = base(c, r);
            o.stage = RAIL;
            if (left(c, r)) continue;
            if (c == a || c == b) {
                BlockState s = stout ? post() : fence();
                for (int y = g; y <= foot; y++) set(c, y, r, s);
                if (stout) set(c, foot + 1, r, board(c + 1000, r, SlabType.BOTTOM));
                continue;
            }
            boolean step = hand(c - 1) < foot || hand(c + 1) < foot;
            // at a poor place a stretch is missing now and then
            if (foot < g || !step && job.wealth < 0.25 && at.span() > 3 && u(c, 41 + r) < 0.14) continue;
            // no post hangs into the way of a boat
            boolean way = at.width >= 3 && (c == c0 || c == c1);
            if ((step || Math.floorMod(c - c0, 3) == 0) && foot - 1 >= g + (way ? 1 : 0)) set(c, foot - 1, r, fence());
            set(c, foot, r, fence());
        }
    }

    /** A lantern on a post at one end, at a rich place at both. */
    private void lantern(int a, int b) {
        if (!job.daily || job.wealth < 0.4 || lo + hi == 0 || at.span() < 2) return;
        o.stage = LAMPS;
        boolean first = u(2, 2) < 0.5;
        for (int e = 0; e < 2; e++) {
            if (job.wealth < 0.7 && (e == 0) != first) continue;
            int c = e == 0 ? a : b, r = lo > 0 && (hi == 0 || (e == 0) == first) ? -1 : at.clear;
            if (left(c, r)) {
                r = at.clear - 1 - r;
                if ((r < 0 ? lo : hi) == 0 || left(c, r)) continue;
            }
            int foot = kind == Kind.ARCH ? above(level(c)) : hand(c);
            if (kind == Kind.ARCH) set(c, foot, r, stone(Stonework.Use.RUBBLE, Stonework.Form.WALL, c, foot, r));
            set(c, foot + 1, r, Blocks.LANTERN.defaultBlockState());
        }
    }

    /** Boards on low posts, a hand post every few steps. */
    private void walk() {
        int side = lo > 0 ? -1 : at.clear;
        for (int c = head0 + 1; c < head1; c++) {
            int lev = level(c), y = (lev & 1) == 0 ? (lev >> 1) - 1 : lev >> 1;
            boolean way = at.width >= 3 && (c == c0 || c == c1), bent = Math.floorMod(c - c0, 3) == 2 && !way && (at.span() > 2 || c < at.from || c > at.to);
            for (int r = 0; r < at.clear; r++) {
                o.stage = DECK;
                boards(c, r, lev);
                if (bent && (r == 0 || r == at.clear - 1) || (c == head0 + 1 || c == head1 - 1) && !wet(c, r)) {
                    if (y > ground(c, r)) stake(c, r, y);
                }
            }
            if (bent && c >= at.from - 1 && c <= at.to + 1) {
                stake(c, side, above(lev));
                o.stage = RAIL;
                set(c, above(lev), side, fence());
            }
        }
    }

    /** Broad slabs of stone, on piers of rubble where the stream is wider than a slab is long. */
    private void slabs() {
        Paving.Stones s = Paving.Stones.of(pal);
        int a = at.from - 1, b = at.to + 1;
        steps(true, a, b);
        for (int c = a; c <= b; c++) {
            int lev = level(c), y = (lev & 1) == 0 ? (lev >> 1) - 1 : lev >> 1;
            boolean pier = at.span() > 3 && Math.floorMod(c - c0, 3) == 2 && c > at.from && c < at.to;
            for (int r = 0; r < at.clear; r++) {
                if (c == a || c == b) sill(c, r, y);
                if (pier) {
                    o.stage = FOOT;
                    for (int q = ground(c, r) - 2; q < y; q++) set(c, q, r, rubble(c, q, r));
                }
                o.stage = DECK;
                // each slab reaches from pier to pier
                double h = u(Math.floorDiv(c - c0 + 1, 3), 50 + r);
                boolean moss = pal.wet() > 0 && s.mossySlab() != s.settSlab() && h < 0.3 * pal.wet();
                BlockState q = moss ? s.mossySlab() : h > 0.75 ? s.otherSlab() : s.flagSlab();
                set(c, y, r, q.setValue(SlabBlock.TYPE, (lev & 1) == 0 ? SlabType.TOP : SlabType.BOTTOM));
            }
        }
    }

    /** A vault of squared stones, its back paved, its feet in the banks. */
    private void arch() {
        Paving.Stones s = Paving.Stones.of(pal);
        int a = at.from - 1, b = at.to + 1;
        steps(true, a, b);
        double m = (at.from + at.to) / 2.0, half = at.span() / 2.0;
        int crown = Math.max(level(c0), level(c1));
        boolean coping = drop() < 3 && u(4, 1) < 0.5;   // a kerb instead of a wall
        // underside of the crown: one block of stone, or half of one over a mere ditch
        double top = crown / 2.0 - (at.span() > 2 ? 1 : 0.5), rise = Math.max(0.5, top - at.wl);
        for (int c = a; c <= b; c++) {
            int lev = level(c), foot = lev >> 1;
            boolean odd = (lev & 1) != 0, over = c >= at.from && c <= at.to;
            double q = (c - m) / half, under = over ? at.wl + rise * Math.sqrt(Math.max(0, 1 - q * q)) : 0;
            for (int r = -lo; r < at.clear + hi; r++) {
                if (left(c, r)) continue;
                boolean face = r == -lo || r == at.clear - 1 + hi, walk = r >= 0 && r < at.clear;
                int g = ground(c, r);
                o.stage = FILL;
                int from = over ? (int) Math.ceil(under - 0.55) : wet(c, r) ? at.wl : Math.min(foot - 1, g - 1);
                if (over && at.width >= 3 && (c == c0 || c == c1)) from = Math.max(from, at.wl + 1);
                if (!odd) from = Math.min(from, foot - 1);   // never a hole in the deck
                for (int y = Math.max(from, over ? at.wl : Integer.MIN_VALUE); y < foot; y++) {
                    boolean ring = over && y == Math.max(from, at.wl) && c != c0 && c != c1 && y < foot - 1;
                    set(c, y, r, ring ? stone(Stonework.Use.DRESSED, Stonework.Form.STAIRS, c, y, r).setValue(StairBlock.HALF, Half.TOP).setValue(StairBlock.FACING, c < m ? ahead().getOpposite() : ahead())
                            : face ? stone(Stonework.Use.DRESSED, Stonework.Form.FULL, c, y, r) : y == foot - 1 ? s.sett() : rubble(c, y, r));
                }
                o.stage = DECK;
                if (walk) {
                    if (odd) set(c, foot, r, u(c, 60 + r) < 0.3 ? s.otherSlab() : s.settSlab());
                    continue;
                }
                // a low wall that follows the hump, whole blocks at its foot
                o.stage = RAIL;
                if (odd) set(c, foot, r, stone(Stonework.Use.DRESSED, Stonework.Form.FULL, c, foot, r));
                if (!wet(c, r) && above(lev) < g) continue;
                set(c, above(lev), r, coping ? stone(Stonework.Use.DRESSED, Stonework.Form.SLAB, c, above(lev), r) : stone(Stonework.Use.RUBBLE, Stonework.Form.WALL, c, above(lev), r));
            }
        }
        lantern(a, b);
    }

    /** Stones to step on, with a sunk one between each two so that nobody has to jump. */
    private void stones() {
        steps(true, at.from, at.to);
        for (int c = at.from; c <= at.to; c++)
            for (int r = 0; r < at.clear; r++) {
                boolean high = ((c - at.from) & 1) == (r & 1);
                if (!wet(c, r)) continue;
                o.stage = FOOT;
                for (int y = ground(c, r) - 1; y < at.wl - 1; y++) set(c, y, r, rubble(c, y, r));
                if (high) set(c, at.wl - 1, r, stone(Stonework.Use.RUBBLE, Stonework.Form.FULL, c, at.wl - 1, r));
                else if (r == 0) set(c, at.wl - 1, r, stone(Stonework.Use.RUBBLE, Stonework.Form.SLAB, c, at.wl - 1, r));
            }
    }

    /** A plank deck under a gable roof on posts, boarded knee-high. */
    private void roofed() {
        int a = at.from - 1, b = at.to + 1, d = level(a) >> 1, eave = d + 2, n = at.clear;
        steps(false, a, b);
        BlockState frame = pal.strippedLog(), roof = pal.roofStairs();
        for (int c = a; c <= b; c++) {
            boolean post = c == a || c == b || at.span() > 5 && (c == c0 || c == c1);
            for (int r = -1; r <= n; r++) {
                boolean side = r < 0 || r == n;
                if (c == a || c == b) sill(c, r, d - 1);
                o.stage = DECK;
                set(c, d - 1, r, side ? along(frame) : pal.planks());
                if (side && d - 2 >= at.wl + 1 && c > a && c < b) set(c, d - 2, r, pal.woodStairs().setValue(StairBlock.HALF, Half.TOP).setValue(StairBlock.FACING, c <= c0 ? ahead().getOpposite() : ahead()));
                if (!side) continue;
                o.stage = RAIL;
                for (int y = d; y < eave; y++) if (post) set(c, y, r, frame);
                if (!post) set(c, d, r, pal.fence());
            }
        }
        o.stage = RAIL;
        for (int c = a - 1; c <= b + 1; c++)
            for (int r = -1, y = eave; r <= (n - 1) / 2; r++, y++) {
                set(c, y, r, roof.setValue(StairBlock.FACING, right()));
                set(c, y, n - 1 - r, roof.setValue(StairBlock.FACING, right().getOpposite()));
            }
        o.stage = LAMPS;
        if (job.wealth > 0.4) set(c0, eave, 0, Blocks.LANTERN.defaultBlockState().setValue(net.minecraft.world.level.block.LanternBlock.HANGING, true));
    }

    /** Boards on two ropes, two more to hold on to, tied to posts on either bank. */
    private void rope() {
        int a = at.from - 1, b = at.to + 1, n = at.clear;
        steps(false, a, b);
        BlockState rope = along(Blocks.IRON_CHAIN.defaultBlockState());
        for (int c = a; c <= b; c++) {
            int lev = level(c);
            boolean end = c == a || c == b;
            for (int r = -1; r <= n; r++) {
                boolean side = r < 0 || r == n;
                if (end) {
                    sill(c, r, above(lev) - 1);
                    o.stage = DECK;
                    set(c, above(lev) - 1, r, across(pal.log()));
                } else {
                    o.stage = DECK;
                    boards(c, r, lev);
                }
                if (!side) continue;
                o.stage = RAIL;
                if (end) {
                    for (int y = above(lev); y < above(lev) + 2; y++) set(c, y, r, pal.log());
                    set(c, above(lev) + 2, r, pal.woodSlab());
                } else set(c, above(lev) + 1, r, rope);
            }
        }
    }

    /** Short name for the notes of a plan. */
    @Override
    public String toString() {
        return kind + " " + at.span() + " at " + x((at.from + at.to) / 2, 0) + "," + z((at.from + at.to) / 2, 0);
    }
}
