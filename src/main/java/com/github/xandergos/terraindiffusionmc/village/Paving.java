package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;

/**
 * Surfaces of streets, squares and roads. Stone ones are laid in a pattern that can be read from eye height (setts in
 * arcs or courses across the way, flagstones along the walls, a gutter down the middle), wear in smooth patches where
 * feet and wheels go and gather moss where they do not; earth ones have wheel ruts, a grass strip between them, gravel
 * where someone mended them and mud in the hollows.
 */
final class Paving {
    enum Kind { ARCS, COURSES, FLAGS, COBBLES, GRAVEL, EARTH, TRAIL, LOGS }

    /**
     * @param half   half width of the carriageway in blocks
     * @param edging a line of flagstones or kerb stones along both sides
     * @param gutter a drain down the middle
     * @param wear   0 (new) to 1
     * @param damp   0 (dry country) to 1: moss, mud, grass
     * @param inner  half width of the carriageway between two footways of flagstones, which take the rest; 0 for no footways.
     *               The kerb runs straight on where the street widens
     */
    record Style(Kind kind, double half, boolean edging, boolean gutter, double wear, double damp, Stones stones, Palette pal, long seed, double inner) {
        Style(Kind kind, double half, boolean edging, boolean gutter, double wear, double damp, Stones stones, Palette pal, long seed) {
            this(kind, half, edging, gutter, wear, damp, stones, pal, seed, 0);
        }

        /** Whether a column this far from the middle belongs to the footway. */
        boolean footway(double off) {
            return inner > 0 && half >= inner + 0.55 && Math.abs(off) > inner;
        }

        boolean paved() {
            return kind.ordinal() <= Kind.COBBLES.ordinal();
        }

        Style with(Kind k) {
            return new Style(k, half, edging, gutter, wear, damp, stones, pal, seed, inner);
        }

        Style wide(double h) {
            return new Style(kind, h, edging, gutter, wear, damp, stones, pal, seed, inner);
        }
    }

    /** The paving stones of a place: setts, a second colour for their pattern, flags, each with its slab, and steps. */
    record Stones(BlockState sett, BlockState settSlab, BlockState other, BlockState otherSlab, BlockState flag, BlockState flagSlab,
                  BlockState drain, BlockState drainSlab, BlockState step, BlockState mossy, BlockState mossySlab) {
        static Stones of(Palette p) {
            String s = p.rubbleStem();
            return switch (s) {
                case "diorite" -> of("andesite", "cobblestone", "stone", "stone_brick", "stone_brick", "mossy_cobblestone");
                // all sandstone looks the same from above: the setts are another stone, so that a street can be told from the sand
                case "sandstone" -> p.arid() ? of("mud_brick", "granite", "polished_granite", "mud_brick", "sandstone", null)
                        : of("cobblestone", "andesite", "sandstone", "stone_brick", "sandstone", "mossy_cobblestone");
                case "red_sandstone" -> of("granite", "mud_brick", "smooth_red_sandstone", "polished_granite", "red_sandstone", null);
                case "cobbled_deepslate" -> of("cobbled_deepslate", "deepslate_brick", "polished_deepslate", "deepslate_tile", "deepslate_brick", null);
                case "tuff" -> of("tuff_brick", "andesite", "polished_tuff", "stone_brick", "tuff_brick", "mossy_cobblestone");
                case "andesite" -> of("andesite", "cobblestone", "stone", "stone_brick", "stone_brick", "mossy_cobblestone");
                case "mud_brick" -> of("mud_brick", "mud_brick", "smooth_sandstone", "smooth_sandstone", "mud_brick", null);
                default -> p.rock().name().equals("SOFT_SEDIMENT")
                        ? of("cobblestone", "andesite", "brick", "stone_brick", "stone_brick", "mossy_cobblestone")
                        : of("cobblestone", "andesite", "stone", "stone_brick", "stone_brick", "mossy_cobblestone");
            };
        }

        /**
         * The same with another stone for bands, frames and rims, as a place buys it for its finest squares: a shade lighter,
         * darker or redder than its field. {@code u} from 0 to 1 picks it.
         */
        Stones accent(Palette p, double u) {
            String[] k = switch (p.rubbleStem()) {
                case "sandstone" -> p.arid() ? new String[]{"smooth_sandstone", "polished_granite", "brick"} : new String[]{"sandstone", "polished_granite", "brick"};
                case "red_sandstone" -> new String[]{"smooth_sandstone", "polished_granite", "brick"};
                case "cobbled_deepslate" -> new String[]{"polished_tuff", "tuff_brick", "stone_brick"};
                case "tuff" -> new String[]{"stone_brick", "polished_granite", "brick"};
                case "mud_brick" -> new String[]{"smooth_sandstone", "polished_granite", "brick"};
                default -> new String[]{"stone_brick", "polished_granite", "brick", "stone"};
            };
            String a = k[(int) (u * k.length)];
            return new Stones(sett, settSlab, other, otherSlab, full(a), Palette.b(a + "_slab"), drain, drainSlab, step, mossy, mossySlab);
        }

        private static Stones of(String sett, String other, String flag, String drain, String step, String mossy) {
            String m = mossy == null ? sett : mossy;
            return new Stones(full(sett), Palette.b(sett + "_slab"), full(other), Palette.b(other + "_slab"), full(flag), Palette.b(flag + "_slab"),
                    full(drain), Palette.b(drain + "_slab"), Palette.b(step + "_stairs"), full(m), Palette.b(m + "_slab"));
        }

        private static BlockState full(String s) {
            return laid(Palette.b(blocks(s)));
        }
    }

    private Paving() {
    }

    /** The name of the full block of a stem of slabs and stairs. */
    static String blocks(String stem) {
        return stem.endsWith("brick") || stem.endsWith("deepslate_tile") ? stem + "s" : stem;
    }

    /**
     * Stone that somebody laid, not grown: blocks that are natural ground as well are set as two slabs of the same stone,
     * which look the same. So whatever smooths the ground between blocks can tell a pavement or a wall from a rock.
     */
    static BlockState laid(BlockState s) {
        BlockState q = LAID.get(s.getBlock());
        return q != null ? q : s;
    }

    private static final java.util.Map<Block, BlockState> LAID = new java.util.IdentityHashMap<>();

    static {
        Block[] of = {Blocks.COBBLESTONE, Blocks.COBBLESTONE_SLAB, Blocks.MOSSY_COBBLESTONE, Blocks.MOSSY_COBBLESTONE_SLAB, Blocks.STONE, Blocks.STONE_SLAB, Blocks.ANDESITE, Blocks.ANDESITE_SLAB,
                Blocks.GRANITE, Blocks.GRANITE_SLAB, Blocks.DIORITE, Blocks.DIORITE_SLAB, Blocks.TUFF, Blocks.TUFF_SLAB, Blocks.COBBLED_DEEPSLATE, Blocks.COBBLED_DEEPSLATE_SLAB,
                Blocks.SANDSTONE, Blocks.SANDSTONE_SLAB, Blocks.SMOOTH_SANDSTONE, Blocks.SMOOTH_SANDSTONE_SLAB, Blocks.RED_SANDSTONE, Blocks.RED_SANDSTONE_SLAB,
                Blocks.SMOOTH_RED_SANDSTONE, Blocks.SMOOTH_RED_SANDSTONE_SLAB};
        for (int i = 0; i < of.length; i += 2) LAID.put(of[i], of[i + 1].defaultBlockState().setValue(SlabBlock.TYPE, SlabType.DOUBLE));
        LAID.put(Blocks.PACKED_MUD, Blocks.MUD_BRICKS.defaultBlockState());
    }

    /** A world into which stone is only ever laid ({@link #laid}); {@code away}: people of the houses who are not there, by place. */
    record Mason(BlockSink w, it.unimi.dsi.fastutil.longs.LongSet away) implements BlockSink {
        Mason(BlockSink w) {
            this(w, it.unimi.dsi.fastutil.longs.LongSets.EMPTY_SET);
        }

        public boolean writable(int x, int z) { return w.writable(x, z); }
        public BlockState get(int x, int y, int z) { return w.get(x, y, z); }
        public void set(int x, int y, int z, BlockState s) { w.set(x, y, z, laid(s)); }
        public int surface(int x, int z) { return w.surface(x, z); }
        public int waterSurface(int x, int z) { return w.waterSurface(x, z); }
        public int minY() { return w.minY(); }
        public int maxY() { return w.maxY(); }
        public void spawnVillager(double x, double y, double z, String prof) { if (!away.contains(net.minecraft.core.BlockPos.containing(x, y, z).asLong())) w.spawnVillager(x, y, z, prof); }
        public void spawnAnimal(double x, double y, double z, String type) { w.spawnAnimal(x, y, z, type); }
        public boolean plant(KeptTree t) { return w.plant(t); }
        public void sign(int x, int y, int z, BlockState s, String[] lines) { w.sign(x, y, z, s, lines); }
    }

    private static BlockState st(Block b) {
        return b.defaultBlockState();
    }

    // ================================================================================================= surface

    /**
     * Lays one column.
     *
     * @param along distance along the way
     * @param off   signed distance from its middle
     * @param low   0 on a crest or slope, 1 in a hollow (mud gathers there)
     * @param climb how steep the way is there, blocks up per block along
     */
    static void lay(Layout l, int x, int z, Style s, double along, double off, double low, double climb) {
        Stones q = s.stones;
        long h = SettlementIndex.mix(s.seed ^ 0x9A7E, x, z);
        double a = Math.abs(off), edge = s.half - a, fine = SettlementIndex.unit(h), patch = Layout.noise(x, z, 7, s.seed), big = Layout.noise(x, z, 19, s.seed + 5);
        BlockState top, half = null, fill = st(Blocks.DIRT);
        switch (s.kind) {
            case ARCS, COURSES, FLAGS, COBBLES -> {
                boolean second;
                if (s.kind == Kind.ARCS) {
                    double sag = 2.2 * (off / Math.max(1.5, s.half)) * (off / Math.max(1.5, s.half));
                    second = Math.floorMod((int) Math.floor(along + sag), 3) == 0;
                } else if (s.kind == Kind.COURSES) second = Math.floorMod((int) Math.floor(along), 2) == 0;
                else if (s.kind == Kind.FLAGS) second = Math.floorMod((int) Math.floor(along) + 2 * Math.floorMod((int) Math.floor(off), 2), 4) < 2;
                else second = mixed(patch, fine);
                top = second ? q.other : q.sett;
                half = second ? q.otherSlab : q.settSlab;
                if (s.kind == Kind.FLAGS) {
                    top = second ? q.flag : q.drain;
                    half = second ? q.flagSlab : q.drainSlab;
                }
                if (s.gutter && a < 0.6) {
                    top = q.drain;
                    half = q.drainSlab;
                }
                if (s.edging && edge < 0.75 || s.footway(off)) {
                    top = q.flag;
                    half = q.flagSlab;
                }
                double moss = s.damp * (edge < 1.1 ? 0.5 : edge < 2 ? 0.12 : 0.02) * (patch > 0.55 ? 1.5 : 0.3);
                if (fine < moss && q.mossy != q.sett) {
                    top = q.mossy;
                    half = q.mossySlab;
                } else if (s.kind == Kind.COBBLES && edge < 1 && patch < 0.4 * s.wear) {
                    top = st(big > 0.55 ? Blocks.GRAVEL : Blocks.COARSE_DIRT);   // the edge has gone in places; the middle is kept up
                } else if (s.kind != Kind.COBBLES && !s.footway(off) && patch < 0.1 && big > 0.6) {
                    top = second ? q.sett : q.other;   // mended once with what was at hand
                    half = second ? q.settSlab : q.otherSlab;
                }
            }
            case GRAVEL, EARTH, TRAIL -> top = st(trodden(s, along, off, low, climb));
            default -> {
                top = null;   // LOGS: set by the caller, who knows the heading
            }
        }
        if (top != null && top.isAir()) top = q.sett;
        if (half != null && half.isAir()) half = q.settSlab;
        l.surface(x, z, top, half, fill);
    }

    /**
     * Whether a field stone is one of the second sort: they lie singly among the others, more of them where a load of them
     * was used up, and never as a patch with an edge.
     */
    static boolean mixed(double patch, double fine) {
        double t = Math.max(0, Math.min(1, (patch - 0.4) / 0.4));
        return 1 - fine < 0.07 + 0.3 * t * t * (3 - 2 * t);
    }

    /** What a column is laid with: 0 nothing, 1 earth and gravel, 2 the stones of gutters, 3 setts, 4 flags. */
    static int cover(BlockState top, Stones q) {
        if (top == null) return 0;
        if (top.is(Blocks.GRAVEL) || top.is(Blocks.GRASS_BLOCK) || top.is(Blocks.COARSE_DIRT) || top.is(Blocks.DIRT_PATH) || top.is(Blocks.DIRT) || top.is(Blocks.MUD)) return 1;
        return top == q.sett || top == q.other || top == q.mossy ? 3 : top == q.drain ? 2 : 4;
    }

    /**
     * A way without paving is one ribbon, trodden where people walk or two tracks where carts go. All that changes on it
     * changes along the way in runs of several blocks and over the whole width of a track, so that the ribbon holds together:
     * the edges grow in and out, a green strip comes up between the wheels outside the houses, wet hollows are worn to bare
     * earth over four to twelve blocks, and broken stone lies where the way climbs.
     */
    private static Block trodden(Style s, double along, double off, double low, double climb) {
        double a = Math.abs(off), edge = s.half - a, w = wheel(s.half);
        int side = off > 0 ? 1 : 0;
        boolean cart = s.half >= 1.4;
        // each edge has its own line, one block deep at most
        double line = Layout.noise(along, side * 40, 9, s.seed + 21);
        // where it climbs the edge is kept up: turf between the steps looks like holes in them
        if (s.half > 1 && Math.abs(climb) < 0.08 && edge < (s.half < 1.7 ? line > 0.58 ? 0.6 : 0 : 0.2 + 0.65 * line)) return s.damp > 0.12 ? Blocks.GRASS_BLOCK : Blocks.COARSE_DIRT;
        boolean wet = low > 0.25 && Layout.noise(along, 7, 14, s.seed + 23) > 0.62 - 0.12 * s.damp && a < Math.max(1.2, w + 0.7);
        if (wet) return Blocks.COARSE_DIRT;   // no mud: it lies an eighth lower, too deep for a step onto a slab
        boolean track = !cart || Math.abs(a - w) < 0.62;
        if (s.kind == Kind.GRAVEL) {   // one wheel's track runs out before the other's does
            double worn = 0.72 * Layout.noise(along, 60, 21, s.seed + 27) + 0.28 * Layout.noise(along, 200 + 40 * side, 9, s.seed + 33);
            return cart && track && worn < 0.54 ? Blocks.DIRT_PATH : Blocks.GRAVEL;
        }
        if (Math.abs(climb) > 0.22 && Layout.noise(along, 90, 12, s.seed + 29) > 0.3) return Blocks.GRAVEL;
        if (!track && a < w && Math.abs(climb) < 0.08 && s.damp > 0.2 && s.wear > 0.55 && Layout.noise(along, 120, 24, s.seed + 31) > 0.35) return Blocks.GRASS_BLOCK;
        return Blocks.DIRT_PATH;
    }

    /** Distance of the wheel tracks from the middle. */
    private static double wheel(double half) {
        return half < 2.2 ? 0.95 : half * 0.52;
    }

    // ================================================================================================= ways

    /**
     * Walking level (half blocks) of each sample and where a stair stands: {@code out[0]} levels, {@code out[1]} 1 up / -1
     * down along the line. Stairs run in rows along the block grid, also where the way goes aslant, or one could not climb
     * them; {@code out[2]} says on which axis the rows of a flight follow each other (1 x, 2 z, 0 no flight): see {@link #row}.
     */
    static int[][] steps(Route r, boolean halves) {
        int n = r.n;
        int[] v = new int[n], st = new int[n];
        boolean[] steep = new boolean[n];
        for (int i = 0; i < n; i++) {
            int a = Math.max(0, i - 3), b = Math.min(n - 1, i + 3);
            steep[i] = !halves || Math.abs(r.y[b] - r.y[a]) / Math.max(0.5, r.s[b] - r.s[a]) > 0.53;
        }
        int[] deck = r.decks(), axis = new int[n];
        boolean[] same = new boolean[n];   // in one row with the sample before
        for (int i = 0; i < n; i++) {
            double h = r.heading(i), c = Math.abs(Math.cos(h)), s = Math.abs(Math.sin(h));
            axis[i] = i > 0 && (axis[i - 1] == 1 ? c : s) > 0.6 ? axis[i - 1] : c >= s ? 1 : 2;
            same[i] = i > 0 && (axis[i] != axis[i - 1] || at(r, axis[i], i) == at(r, axis[i], i - 1));
        }
        int cur = steep[0] ? 2 * (int) Math.round(r.y[0]) : (int) Math.round(2 * r.y[0]);
        for (int i = 0; i < n; i++) {
            double y2 = halves ? flight(r, i) : 2 * r.y[i];
            if (deck[i] >= 0) cur = (int) Math.round(2 * r.y[deck[i]]);
            else if (steep[i]) {
                if (same[i]) y2 = cur;
                if (Math.abs(y2 - cur) < 0.6) y2 = cur;
                else if ((cur & 1) != 0) cur += y2 > cur ? 1 : -1;
                else if (y2 > cur + 1.15) cur += 2;
                else if (y2 < cur - 1.15) cur -= 2;
            } else if (y2 > cur + 0.6) cur++;
            else if (y2 < cur - 0.6) cur--;
            v[i] = cur;
        }
        // the end is fixed, and what lies before it comes up to it step by step
        v[n - 1] = (int) Math.round(2 * r.y[n - 1]);
        for (int i = n - 2; i > 0; i--) {
            int most = !steep[i] && !steep[i + 1] ? 1 : same[i + 1] ? 0 : (v[i + 1] & 1) == 0 ? 2 : 1, to = Math.max(v[i + 1] - most, Math.min(v[i + 1] + most, v[i]));
            if (to == v[i] && most > 0) break;
            v[i] = to;
        }
        // so does what lies before a bridge
        for (int k = n - 1; k > 1; k--) {
            if (deck[k] < 0 || deck[k - 1] >= 0) continue;
            for (int i = k - 1; i > 0 && deck[i] < 0; i--) {
                int most = same[i + 1] ? 0 : (v[i + 1] & 1) == 0 ? 2 : 1, to = Math.max(v[i + 1] - most, Math.min(v[i + 1] + most, v[i]));   // a stair ends at a whole block
                if (to == v[i] && most > 0) break;
                v[i] = to;
                steep[i] = true;
            }
        }
        level(v);
        for (int i = 1; i < n; i++) {
            if (Math.abs(v[i] - v[i - 1]) < 2) continue;
            steep[i] = steep[i - 1] = true;
            if (v[i] > v[i - 1]) for (int k = i; k < n && (k == i || same[k] && v[k] == v[i]); k++) st[k] = 1;
            else for (int k = i - 1; k >= 0 && (k == i - 1 || same[k + 1] && v[k] == v[i - 1]); k--) st[k] = -1;
        }
        for (int i = 0; i < n; i++) if (!steep[i]) axis[i] = 0;
        return new int[][]{v, st, axis};
    }

    private static int at(Route r, int axis, int i) {
        return (int) Math.floor(axis == 1 ? r.x[i] : r.z[i]);
    }

    /** The sample whose level a column of the way takes: the nearest one {@code i}, in a flight of stairs that of its row. */
    private static int row(Route r, int[] axis, int i, int x, int z, int reach) {
        int a = axis[i], p = a == 1 ? x : z;
        if (a == 0) return i;
        boolean on = true, back = true;
        for (int k = 0; k <= reach && (on || back); k++) {
            on &= i + k < r.n && (axis[i + k] == a || axis[i + k] == 0);
            back &= i - k >= 0 && (axis[i - k] == a || axis[i - k] == 0);
            if (on && at(r, a, i + k) == p) return i + k;
            if (back && at(r, a, i - k) == p) return i - k;
        }
        return i;
    }

    /**
     * The grade line in half blocks. Where a street is too steep to be driven the steps are drawn together into flights of
     * four with a landing between them, at the same heights for every street of a place.
     */
    private static double flight(Route r, int i) {
        double y2 = 2 * r.y[i], g = Math.abs(climb(r, i, 7)), most = Math.min(r.s[i], r.s[r.n - 1] - r.s[i]);
        if (r.p.half >= 2 || g < 0.19 || g > 0.5 || most < 9) return y2;
        double steep = 1 + (0.5 / g - 1) * Math.min(1, (g - 0.19) / 0.04) * Math.min(1, (most - 9) / 6), base = 4 * Math.floor(y2 / 4);
        return base + Math.max(0, Math.min(4, (y2 - base - 2) * steep + 2));
    }

    /** Blocks up per block along the way over {@code by} samples to either side. */
    static double climb(Route r, int i, int by) {
        int a = Math.max(0, i - by), b = Math.min(r.n - 1, i + by);
        return (r.y[b] - r.y[a]) / Math.max(0.5, r.s[b] - r.s[a]);
    }

    /** Takes out the humps and pits of half a block that are shorter than a dozen blocks: nobody paves those. */
    private static void level(int[] v) {
        for (int len = 1; len <= 12; len++)
            for (int i = 1; i + len < v.length; i++) {
                int o = v[i - 1];
                if (Math.abs(v[i] - o) != 1 || v[i + len] != o) continue;
                boolean one = true;
                for (int k = i + 1; k < i + len; k++) one &= v[k] == v[i];
                if (one) java.util.Arrays.fill(v, i, i + len, o);
            }
    }

    /**
     * Paints samples {@code i0..i1} of a graded route onto free ground.
     *
     * @return the number of columns laid
     */
    static int way(Layout l, Route r, Style s, int i0, int i1, byte kind, int owner) {
        Terrain t = l.t;
        int[][] lev = steps(r, true);
        double most = s.half;
        if (r.wide != null) for (int i = i0; i <= i1; i++) most = Math.max(most, r.wide[i]);
        int R = (int) Math.ceil(most + 0.05) + 1;
        int mx = Integer.MAX_VALUE, mz = mx, xx = Integer.MIN_VALUE, xz = xx;
        for (int i = i0; i <= i1; i++) {
            mx = Math.min(mx, (int) Math.floor(r.x[i]) - R);
            mz = Math.min(mz, (int) Math.floor(r.z[i]) - R);
            xx = Math.max(xx, (int) Math.floor(r.x[i]) + R);
            xz = Math.max(xz, (int) Math.floor(r.z[i]) + R);
        }
        int w = xx - mx + 1, h = xz - mz + 1;
        float[] best = new float[w * h];
        int[] at = new int[w * h];
        java.util.Arrays.fill(best, Float.MAX_VALUE);
        for (int i = i0; i <= i1; i++) {
            int cx = (int) Math.floor(r.x[i]), cz = (int) Math.floor(r.z[i]);
            for (int z = cz - R; z <= cz + R; z++)
                for (int x = cx - R; x <= cx + R; x++) {
                    double dx = x + 0.5 - r.x[i], dz = z + 0.5 - r.z[i];
                    float d = (float) (dx * dx + dz * dz);
                    int k = (z - mz) * w + x - mx;
                    if (d < best[k]) {
                        best[k] = d;
                        at[k] = i;
                    }
                }
        }
        int laid = 0;
        double[] low = hollows(r);
        for (int z = mz; z <= xz; z++)
            for (int x = mx; x <= xx; x++) {
                int k = (z - mz) * w + x - mx;
                if (best[k] == Float.MAX_VALUE || !t.in(x, z)) continue;
                int i = at[k];
                double hd = r.heading(i), dx = x + 0.5 - r.x[i], dz = z + 0.5 - r.z[i];
                double off = -dx * Math.sin(hd) + dz * Math.cos(hd), al = dx * Math.cos(hd) + dz * Math.sin(hd);
                double half = r.wide == null ? s.half : r.wide[i], reach = half + 0.05;
                if (Math.abs(off) > reach || Math.abs(al) > 1.6 && (i == i0 || i == i1)) continue;
                if (Math.hypot(off, al) > reach + 0.6) continue;
                int c = t.i(x, z);
                if (l.kind[c] != Layout.NONE && l.kind[c] != Layout.VERGE && l.kind[c] != Layout.BANK || t.wy[c] != Terrain.DRY) continue;
                Style q = r.wide == null ? s : s.wide(half);
                int j = row(r, lev[2], i, x, z, (int) Math.ceil(0.5 + 1.35 * Math.abs(off)));
                l.claim(x, z, kind, lev[0][j], owner);
                l.along[c] = (float) (r.s[i] + al);
                l.off[c] = (float) off;
                if (s.kind == Kind.EARTH || s.kind == Kind.GRAVEL || s.kind == Kind.TRAIL) if (boggy(t, x, z)) q = q.with(Kind.LOGS);
                lay(l, x, z, q, r.s[i] + al, off, low[i], climb(r, i, 5));
                if (q.kind == Kind.LOGS) {
                    boolean alongX = Math.abs(Math.cos(hd)) >= Math.abs(Math.sin(hd));
                    BlockState log = SettlementIndex.unit(SettlementIndex.mix(s.seed, alongX ? x : z, 5)) < 0.3 ? s.pal.strippedLog() : s.pal.log();
                    l.surface(x, z, log.setValue(RotatedPillarBlock.AXIS, alongX ? Direction.Axis.Z : Direction.Axis.X), null, st(Blocks.DIRT));
                }
                if (lev[1][j] != 0) {
                    double g = r.heading(j) + (lev[1][j] > 0 ? 0 : Math.PI);
                    Direction d = lev[2][j] == 1 ? Math.cos(g) > 0 ? Direction.EAST : Direction.WEST : Math.sin(g) > 0 ? Direction.SOUTH : Direction.NORTH;
                    BlockState step = s.kind == Kind.TRAIL && !s.pal.arid() ? s.pal.woodStairs() : s.stones.step;
                    l.surface(x, z, step, null, st(Blocks.DIRT));
                    l.stair[c] = (byte) (1 + d.get2DDataValue());
                }
                laid++;
            }
        return laid;
    }

    /** The side of a block that a heading points at. */
    static Direction facing(double g) {
        return Math.abs(Math.cos(g)) >= Math.abs(Math.sin(g)) ? (Math.cos(g) > 0 ? Direction.EAST : Direction.WEST) : Math.sin(g) > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    /** Wet ground: swamp and the lowest bank of still water, where a road lies on logs. */
    private static boolean boggy(Terrain t, int x, int z) {
        return t.marsh != null && t.marsh[t.i(x, z)];
    }

    /**
     * The half steps of a way without paving. Its level stretches show no slab; where it goes up, one row of slabs lies
     * across the whole width just before the rise.
     */
    static void rows(Layout l, Route r, int owner, byte kind, BlockState slab) {
        int[] v = steps(r, true)[0];
        for (int c = 0; c < l.kind.length; c++) {
            if (l.kind[c] != kind || l.owner[c] != owner || (l.lv[c] & 1) == 0 || l.half[c] != null || l.stair[c] != 0) continue;
            double a = l.along[c];
            int i = r.nearestArc(a);
            for (int k = Math.max(0, i - 2); k <= Math.min(r.n - 1, i + 2); k++) if (Math.abs(r.s[k] - a) < Math.abs(r.s[i] - a)) i = k;
            if (v[i] != l.lv[c]) continue;   // fitted to another way: see Layout.emit
            double hd = r.heading(i), deep = Math.abs(Math.cos(hd)) + Math.abs(Math.sin(hd)) + 0.05;
            boolean up = false;
            for (int d = -1; d <= 1 && !up; d += 2)
                for (int k = i + d; k >= 0 && k < r.n; k += d) {
                    double edge = Math.abs((r.s[k] + r.s[k - d]) / 2 - a);
                    if (v[k] != v[i]) {
                        up = v[k] > v[i] && edge <= deep;
                        break;
                    }
                    if (edge > deep) break;
                }
            if (up) l.half[c] = slab;
            else l.flat[c] = true;
        }
    }

    /** Where a lane without slabs meets a lower one, or a square: one row of slabs at its mouth. After {@link #rows}. */
    static void sills(Layout l, BlockState slab) {
        int w = l.t.w;
        boolean[] was = l.flat.clone();
        for (int i = w; i < l.kind.length - w; i++) {
            if (!was[i] || !Layout.walk(l.kind[i])) continue;
            for (int j : new int[]{i + 1, i - 1, i + w, i - w})
                if (Layout.walk(l.kind[j]) && l.stair[j] == 0 && l.lv[j] + (was[j] ? 1 : 0) == l.lv[i] - 1) {
                    l.half[i] = slab;
                    l.flat[i] = false;
                }
        }
        // where two ways meet a half step left out would make the next one a whole block: it is laid after all
        for (int i = w; i < l.kind.length - w; i++) {
            if (!l.flat[i] || (l.lv[i] & 1) == 0 || l.stair[i] != 0 || !Layout.walk(l.kind[i])) continue;
            for (int j : new int[]{i + 1, i - 1, i + w, i - w})
                if (Layout.walk(l.kind[j]) && l.stair[j] == 0 && l.lv[j] - (l.flat[j] ? 1 : 0) == l.lv[i] + 1) {
                    l.half[i] = slab;
                    l.flat[i] = false;
                    break;
                }
        }
        // a row of slabs has no holes: a column with raised ones on both sides goes up with them
        for (int again = 0, up = 1; again < 3 && up > 0; again++) {
            up = 0;
            for (int i = w; i < l.kind.length - w; i++) {
                if (!l.flat[i] || (l.lv[i] & 1) == 0 || l.stair[i] != 0 || !Layout.walk(l.kind[i])) continue;
                if (!raised(l, i - 1, l.lv[i]) || !raised(l, i + 1, l.lv[i])) if (!raised(l, i - w, l.lv[i]) || !raised(l, i + w, l.lv[i])) continue;
                l.half[i] = slab;
                l.flat[i] = false;
                up++;
            }
        }
        // a trodden path lies a little lower than a whole block: beside a slab the step would be more than half a one
        for (int i = w + 1; i < l.kind.length - w - 1; i++) {
            if (l.top[i] == null || !l.top[i].is(Blocks.DIRT_PATH) || !Layout.walk(l.kind[i]) || l.stair[i] != 0) continue;
            int own = l.lv[i] - (l.flat[i] ? 1 : 0);
            if ((own & 1) == 0) for (int k = 0; k < 9; k++) if (raised(l, i + k % 3 - 1 + (k / 3 - 1) * w, own + 1)) {
                l.top[i] = Blocks.GRAVEL.defaultBlockState();
                break;
            }
        }
    }

    /** Whether a walked column is drawn at {@code level} or above. */
    private static boolean raised(Layout l, int i, int level) {
        return Layout.walk(l.kind[i]) && l.lv[i] - (l.flat[i] ? 1 : 0) >= level;
    }

    /** 1 in the hollows of the grade line, 0 on its slopes and crests. */
    private static double[] hollows(Route r) {
        double[] d = new double[r.n];
        for (int i = 0; i < r.n; i++) {
            int a = Math.max(0, i - 14), b = Math.min(r.n - 1, i + 14);
            d[i] = Math.max(0, Math.min(1, (Math.min(r.y[a], r.y[b]) - r.y[i]) * 1.2 + 0.1));
        }
        return d;
    }
}
