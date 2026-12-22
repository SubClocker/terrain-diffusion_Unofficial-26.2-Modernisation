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
     * @param walk   width of a footway of flagstones along both sides, half a block above the carriageway; 0 for none
     */
    record Style(Kind kind, double half, boolean edging, boolean gutter, double wear, double damp, Stones stones, Palette pal, long seed, double walk) {
        Style(Kind kind, double half, boolean edging, boolean gutter, double wear, double damp, Stones stones, Palette pal, long seed) {
            this(kind, half, edging, gutter, wear, damp, stones, pal, seed, 0);
        }

        /** Whether a column this far from the middle belongs to the footway: never so much that carts have less than three blocks. */
        boolean footway(double off) {
            return walk > 0 && half >= 2.45 && Math.abs(off) > Math.max(1.5, half - walk);
        }

        boolean paved() {
            return kind.ordinal() <= Kind.COBBLES.ordinal();
        }

        Style with(Kind k) {
            return new Style(k, half, edging, gutter, wear, damp, stones, pal, seed, walk);
        }

        Style wide(double h) {
            return new Style(kind, h, edging, gutter, wear, damp, stones, pal, seed, walk);
        }
    }

    /** The paving stones of a place: setts, a second colour for their pattern, flags, each with its slab, and steps. */
    record Stones(BlockState sett, BlockState settSlab, BlockState other, BlockState otherSlab, BlockState flag, BlockState flagSlab,
                  BlockState drain, BlockState drainSlab, BlockState step, BlockState mossy, BlockState mossySlab) {
        static Stones of(Palette p) {
            String s = p.rubbleStem();
            return switch (s) {
                case "diorite" -> of("andesite", "stone", "polished_diorite", "stone_brick", "stone_brick", "mossy_cobblestone");
                case "sandstone" -> of("smooth_sandstone", "cut_sandstone", "sandstone", "smooth_sandstone", "sandstone", null);
                case "red_sandstone" -> of("smooth_red_sandstone", "cut_red_sandstone", "red_sandstone", "smooth_red_sandstone", "red_sandstone", null);
                case "cobbled_deepslate" -> of("cobbled_deepslate", "deepslate_brick", "polished_deepslate", "deepslate_tile", "deepslate_brick", null);
                case "tuff" -> of("tuff_brick", "andesite", "polished_tuff", "polished_andesite", "tuff_brick", "mossy_cobblestone");
                case "andesite" -> of("andesite", "cobblestone", "polished_andesite", "stone_brick", "stone_brick", "mossy_cobblestone");
                case "mud_brick" -> of("mud_brick", "mud_brick", "smooth_sandstone", "smooth_sandstone", "mud_brick", null);
                default -> p.rock().name().equals("SOFT_SEDIMENT")
                        ? of("cobblestone", "andesite", "brick", "stone_brick", "stone_brick", "mossy_cobblestone")
                        : of("cobblestone", "andesite", "stone", "stone_brick", "stone_brick", "mossy_cobblestone");
            };
        }

        private static Stones of(String sett, String other, String flag, String drain, String step, String mossy) {
            String m = mossy == null ? sett : mossy;
            return new Stones(full(sett), Palette.b(sett + "_slab"), full(other), Palette.b(other + "_slab"), full(flag), Palette.b(flag + "_slab"),
                    full(drain), Palette.b(drain + "_slab"), Palette.b(step + "_stairs"), full(m), Palette.b(m + "_slab"));
        }

        private static BlockState full(String s) {
            return laid(Palette.b(s.endsWith("brick") || s.endsWith("deepslate_tile") ? s + "s" : s));
        }
    }

    private Paving() {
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

    /** A world into which stone is only ever laid ({@link #laid}). */
    record Mason(BlockSink w) implements BlockSink {
        public boolean writable(int x, int z) { return w.writable(x, z); }
        public BlockState get(int x, int y, int z) { return w.get(x, y, z); }
        public void set(int x, int y, int z, BlockState s) { w.set(x, y, z, laid(s)); }
        public int surface(int x, int z) { return w.surface(x, z); }
        public int waterSurface(int x, int z) { return w.waterSurface(x, z); }
        public int minY() { return w.minY(); }
        public int maxY() { return w.maxY(); }
        public void spawnVillager(double x, double y, double z, String prof) { w.spawnVillager(x, y, z, prof); }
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
     */
    static void lay(Layout l, int x, int z, Style s, double along, double off, double low) {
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
                else second = patch > 0.66;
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
                } else if (!s.footway(off) && patch < 0.1 && big > 0.6) {
                    top = second ? q.sett : q.other;   // mended once with what was at hand
                    half = second ? q.settSlab : q.otherSlab;
                }
            }
            case GRAVEL -> {
                boolean rut = s.half >= 1.4 && Math.abs(a - wheel(s.half)) < 0.55;
                if (rut) top = st(low > 0.5 && patch > 0.5 ? Blocks.PACKED_MUD : Blocks.DIRT_PATH);
                else if (edge < 0.8) top = st(patch < 0.55 ? Blocks.COARSE_DIRT : Blocks.GRAVEL);
                else top = patch > 0.8 ? st(Blocks.COARSE_DIRT) : st(Blocks.GRAVEL);
            }
            case EARTH -> {
                double w = wheel(s.half);
                boolean rut = s.half >= 1.4 && Math.abs(a - w) < 0.62;
                if (big > 0.74) top = edge < 0.8 && fine < 0.5 ? st(Blocks.COARSE_DIRT) : st(Blocks.GRAVEL);   // a stretch mended with a few loads of gravel
                else if (rut) top = low > 0.4 && patch > 0.42 ? st(patch > 0.6 ? Blocks.MUD : Blocks.PACKED_MUD) : st(patch < 0.25 ? Blocks.COARSE_DIRT : Blocks.DIRT_PATH);
                else if (a < w) top = fine < 0.25 + 0.55 * s.damp ? st(Blocks.GRASS_BLOCK) : st(Blocks.COARSE_DIRT);
                else top = edge < 0.9 && fine < 0.35 + 0.3 * s.damp ? st(Blocks.GRASS_BLOCK) : st(patch > 0.5 ? Blocks.COARSE_DIRT : Blocks.DIRT_PATH);
            }
            case TRAIL -> {
                if (edge < 0.7 && fine < 0.45) top = st(Blocks.GRASS_BLOCK);
                else top = patch > 0.62 ? st(Blocks.COARSE_DIRT) : low > 0.5 && patch > 0.4 ? st(Blocks.PACKED_MUD) : st(Blocks.DIRT_PATH);
            }
            default -> {
                top = null;   // LOGS: set by the caller, who knows the heading
            }
        }
        if (top != null && top.isAir()) top = q.sett;
        if (half != null && half.isAir()) half = q.settSlab;
        l.surface(x, z, top, half, fill);
    }

    /** Distance of the wheel tracks from the middle. */
    private static double wheel(double half) {
        return half < 2.2 ? 0.95 : half * 0.52;
    }

    // ================================================================================================= ways

    /** Walking level (half blocks) of each sample and where a stair stands: {@code out[0]} levels, {@code out[1]} 1 up / -1 down along the line. */
    static int[][] steps(Route r, boolean halves) {
        int n = r.n;
        int[] v = new int[n], st = new int[n];
        boolean[] steep = new boolean[n];
        for (int i = 0; i < n; i++) {
            int a = Math.max(0, i - 3), b = Math.min(n - 1, i + 3);
            steep[i] = !halves || Math.abs(r.y[b] - r.y[a]) / Math.max(0.5, r.s[b] - r.s[a]) > 0.53;
        }
        int cur = steep[0] ? 2 * (int) Math.round(r.y[0]) : (int) Math.round(2 * r.y[0]);
        for (int i = 0; i < n; i++) {
            double y2 = 2 * r.y[i];
            if (steep[i]) {
                if ((cur & 1) != 0) cur += y2 > cur ? 1 : -1;
                else if (y2 > cur + 1.15) cur += 2;
                else if (y2 < cur - 1.15) cur -= 2;
            } else if (y2 > cur + 0.6) cur++;
            else if (y2 < cur - 0.6) cur--;
            v[i] = cur;
        }
        // fixed ends
        int e = (int) Math.round(2 * r.y[n - 1]);
        for (int i = n - 1; i > 0 && Math.abs(v[i] - e) > 0 && n - 1 - i < 3; i--) {
            v[i] = e;
            if (Math.abs(v[i - 1] - e) <= 1) break;
        }
        for (int i = 1; i < n; i++) {
            if (v[i] - v[i - 1] >= 2) st[i] = 1;
            else if (v[i - 1] - v[i] >= 2) st[i - 1] = -1;
        }
        return new int[][]{v, st};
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
                boolean raised = q.footway(off) && lev[1][i] == 0 && (i == 0 || lev[1][i - 1] == 0) && (i == r.n - 1 || lev[1][i + 1] == 0);
                l.claim(x, z, kind, lev[0][i] + (raised ? 1 : 0), owner);
                l.along[c] = (float) (r.s[i] + al);
                l.off[c] = (float) off;
                if (s.kind == Kind.EARTH || s.kind == Kind.GRAVEL || s.kind == Kind.TRAIL) if (boggy(t, x, z)) q = q.with(Kind.LOGS);
                lay(l, x, z, q, r.s[i] + al, off, low[i]);
                if (q.kind == Kind.LOGS) {
                    boolean alongX = Math.abs(Math.cos(hd)) >= Math.abs(Math.sin(hd));
                    BlockState log = SettlementIndex.unit(SettlementIndex.mix(s.seed, alongX ? x : z, 5)) < 0.3 ? s.pal.strippedLog() : s.pal.log();
                    l.surface(x, z, log.setValue(RotatedPillarBlock.AXIS, alongX ? Direction.Axis.Z : Direction.Axis.X), null, st(Blocks.DIRT));
                }
                if (lev[1][i] != 0) {
                    double g = lev[1][i] > 0 ? hd : hd + Math.PI;
                    Direction d = Math.abs(Math.cos(g)) >= Math.abs(Math.sin(g)) ? (Math.cos(g) > 0 ? Direction.EAST : Direction.WEST) : (Math.sin(g) > 0 ? Direction.SOUTH : Direction.NORTH);
                    BlockState step = s.kind == Kind.TRAIL && !s.pal.arid() ? s.pal.woodStairs() : s.stones.step;
                    l.surface(x, z, step, null, st(Blocks.DIRT));
                    l.stair[c] = (byte) (1 + d.get2DDataValue());
                }
                laid++;
            }
        return laid;
    }

    /** Wet ground: swamp and the lowest bank of still water, where a road lies on logs. */
    private static boolean boggy(Terrain t, int x, int z) {
        return t.marsh != null && t.marsh[t.i(x, z)];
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
