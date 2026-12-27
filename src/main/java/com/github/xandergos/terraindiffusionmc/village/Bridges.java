package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;

/**
 * Bridges along an axis of the block grid, chosen by span, height, road and country.
 *
 * <p>Proportions of the masonry ones follow the old stone bridges round the Black Sea (Çulpan 2002; Ural and others 2008,
 * "Turkish historical arch bridges and their deteriorations and failures"): one arch up to about 26 blocks, its rise near
 * half the span where the banks allow it and never below a quarter, the ring a sixteenth of the span thick, the roadway
 * climbing straight to a rounded crown; longer ones with an odd number of arches that grow towards the middle, piers a
 * quarter of the span thick with pointed cutwaters to a little above high water, and an opening through the pier's head where the
 * spandrel is high. Piers and abutments stand on the bed or in the bank; between them the river runs free.
 */
final class Bridges {
    enum Kind { ARCH, ARCHES, PIERS, TRESTLE, COVERED, PLANK, ROPE, FORD }

    /** The steps in which a bridge is built, for {@link Overlay#stage}. */
    private static final int FOOT = 1, ABUTMENT = 2, RING = 3, FILL = 4, DECK = 5, RAIL = 6, LAMPS = 7;

    /** What is being built and by whom. */
    record Job(Palette pal, int width, boolean path, boolean trunk, double wealth, long seed) {
    }

    private final Overlay o;
    private final Terrain t;
    private final Layout l;
    private final Job job;
    private final Palette pal;
    private final boolean alongX;
    private final int from, sg, cross, L, ya, yb, wl;
    /** Half width of the carriageway in whole blocks; the parapet stands one further out. */
    private final int wi, W;
    private final Direction ahead, right;

    private Bridges(Layout l, Route.Span sp, int ya, int yb, Job job) {
        this.l = l;
        this.o = l.o;
        this.t = l.t;
        this.job = job;
        this.pal = job.pal;
        this.alongX = sp.alongX();
        this.from = sp.from();
        this.sg = sp.to() > sp.from() ? 1 : -1;
        this.cross = sp.cross();
        this.L = sp.length();
        this.ya = ya;
        this.yb = yb;
        this.wl = sp.water();
        this.wi = Math.max(1, (job.width - 1) / 2);
        this.W = wi + 1;
        this.ahead = alongX ? (sg > 0 ? Direction.EAST : Direction.WEST) : (sg > 0 ? Direction.SOUTH : Direction.NORTH);
        this.right = alongX ? Direction.SOUTH : Direction.EAST;
    }

    private int wx(int u, int v) {
        return alongX ? from + sg * u : cross + v;
    }

    private int wz(int u, int v) {
        return alongX ? cross + v : from + sg * u;
    }

    private void set(int u, int y, int v, BlockState s) {
        o.set(wx(u, v), y, wz(u, v), s);
    }

    private int ground(int u, int v) {
        return t.ground(wx(u, v), wz(u, v));
    }

    private boolean wet(int u, int v) {
        return t.wet(wx(u, v), wz(u, v));
    }

    /** From {@code top} down into the ground, two blocks deep. */
    private void down(int u, int v, int top, BlockState s) {
        for (int y = Math.min(top, ground(u, v) - 1) - 1; y <= top; y++) set(u, y, v, s);
    }

    // ================================================================================================= choice

    /** Builds the bridge and writes its deck level back into the route; returns its kind. */
    static String build(Layout l, Route r, Route.Span sp, Job job) {
        boolean ford = r.p.ford && Route.fordable(l.t, sp);
        // a hamlet that would wade also has no more than a footbridge where its stream is too deep
        String foot = (job.path || r.p.ford) && !ford ? LoneBridges.path(l, r, sp, job) : null;
        if (foot != null) return foot;
        int ya = (int) Math.round(r.y[sp.i0()]), yb = (int) Math.round(r.y[sp.i1()]);
        Bridges b = new Bridges(l, sp, ya, yb, job);
        Kind k = b.choose();
        if (ford) k = Kind.FORD;
        switch (k) {
            case ARCH -> b.arch();
            case ARCHES -> b.arches();
            case PIERS -> b.trestle(false, true);
            case TRESTLE -> b.trestle(false, false);
            case COVERED -> b.trestle(true, false);
            case PLANK -> b.plank();
            case ROPE -> b.rope();
            case FORD -> b.ford();
        }
        if (k.ordinal() <= Kind.COVERED.ordinal()) b.wings();
        l.o.stage = 0;
        for (int i = sp.i0(); i <= sp.i1(); i++) {
            double u = Math.abs((b.alongX ? r.x[i] : r.z[i]) - 0.5 - b.from);
            r.y[i] = b.deck[Math.max(0, Math.min(b.L, (int) Math.round(u)))] / 2.0;
        }
        return k.name();
    }

    /** First and last column of the opening: the water, or where the ground lies 3 blocks below the deck. */
    private int a0, a1;
    private int depth;
    private int[] deck;

    private Kind choose() {
        a0 = L;
        a1 = 0;
        int low = Integer.MAX_VALUE;
        for (int u = 0; u <= L; u++) {
            boolean open = false;
            for (int v = -W; v <= W; v++) {
                if (wl != Terrain.DRY ? wet(u, v) : ground(u, v) < Math.min(ya, yb) - 3) open = true;
                low = Math.min(low, ground(u, v));
            }
            if (open) {
                a0 = Math.min(a0, u);
                a1 = Math.max(a1, u);
            }
        }
        if (a0 > a1) a0 = a1 = L / 2;
        a0 = Math.max(2, a0);
        a1 = Math.min(L - 2, a1);
        depth = Math.min(ya, yb) - (wl != Terrain.DRY ? wl : low);
        deck = new int[L + 1];
        int span = a1 - a0 + 1;
        double u = SettlementIndex.unit(SettlementIndex.mix(job.seed, 71, L)), u2 = SettlementIndex.unit(SettlementIndex.mix(job.seed, 72, L));
        Tradition tr = pal.tradition();
        boolean timber = switch (tr) {
            case BOREAL, TROPICS -> true;
            case HIGHLAND -> u < 0.45;
            case STEPPE -> u < 0.4 && pal.wood().length() > 0;
            default -> false;
        };
        if (job.path) {
            if (depth >= 7 && span >= 10) return Kind.ROPE;
            if (span <= 20 && !timber && u < (tr == Tradition.WET_HILLS || tr == Tradition.HIGHLAND ? 0.6 : 0.3)) return Kind.ARCH;
            return span <= 12 ? Kind.PLANK : span <= 26 ? Kind.TRESTLE : depth >= 5 ? Kind.ROPE : Kind.TRESTLE;
        }
        if (timber && !job.trunk || timber && u2 < 0.4) return span >= 9 && span <= 26 && u2 < 0.45 ? Kind.COVERED : Kind.TRESTLE;
        if (!job.trunk && job.wealth < 0.25) return span <= 9 && u2 < 0.4 ? Kind.ARCH : Kind.TRESTLE;
        if (!job.trunk && job.wealth < 0.5 && span > 9 && wl != Terrain.DRY && depth < 10) return Kind.PIERS;
        if (span >= 9 && span <= 22 && !job.trunk && u2 > 0.93 && tr == Tradition.INLAND) return Kind.COVERED;
        return span <= 22 ? Kind.ARCH : Kind.ARCHES;
    }

    // ================================================================================================= masonry

    private BlockState rubble(int u, int y, int v) {
        String stem = pal.rubbleStem();
        if (light()) return stone(u, y, v);
        double fine = SettlementIndex.unit(SettlementIndex.mix(job.seed, u * 31L + v, y)), a = Layout.noise(u + v * 7, y * 1.6, 4.5, job.seed), damp = damp(y);
        if (!stem.equals("cobblestone")) return fine > 0.85 ? pal.dressed() : pal.rubble();
        if (a * 0.75 + fine * 0.35 + damp * 0.45 > 0.88) return Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        return a < 0.3 ? fine < 0.7 ? Blocks.STONE.defaultBlockState() : Blocks.ANDESITE.defaultBlockState() : fine < 0.12 ? Blocks.ANDESITE.defaultBlockState() : pal.rubble();
    }

    /** 1 at the water, 0 from five blocks above it. */
    private double damp(int y) {
        return wl == Terrain.DRY ? 0 : Math.max(0, Math.min(1, 1 - (y - wl) / 5.0));
    }

    /** Sandstone, limestone and mud brick do not last in water, and a whole bridge of them is one bright sheet. */
    private boolean light() {
        String stem = pal.rubbleStem();
        return stem.contains("sandstone") || stem.contains("mud") || stem.equals("diorite");
    }

    /** The stone of rings, edges, steps and cutwaters: where the local one is soft it was carted here from farther off. */
    private String hard() {
        return !light() ? pal.dressedStem() : pal.arid() ? "polished_granite" : "stone_brick";
    }

    private BlockState hardSlab() { return Palette.b(hard() + "_slab"); }
    private BlockState hardStairs() { return Palette.b(hard() + "_stairs"); }

    /** Masonry of a soft light stone, as in the walls of the place: its foot of the hard setts, mossy where the water reaches. */
    private BlockState stone(int u, int y, int v) {
        double fine = SettlementIndex.unit(SettlementIndex.mix(job.seed, u * 31L + v, y)), a = Layout.noise(u + v * 7, y * 1.6, 4.5, job.seed);
        if (1.5 * damp(y) + 0.5 * a > 0.95) return a * 0.75 + fine * 0.35 > 0.5 && !pal.arid() ? setts().mossy() : fine < 0.25 ? setts().other() : setts().sett();
        return Stonework.block(pal, Stonework.Use.RUBBLE, Stonework.Form.FULL, wx(u, v), y, wz(u, v), wl == Terrain.DRY ? y & 7 : Math.max(1, y - wl), 0, 0.5);
    }

    /** A stone of the parapet: the town's own, so that bridge and houses belong together. */
    private BlockState guard(int u, int y, int v) {
        return light() ? stone(u, y, v) : squared(u, y, v);
    }

    /** Squared stone of rings, quoins and parapets, cracked and mossy with age. */
    private BlockState squared(int u, int y, int v) {
        if (!hard().equals("stone_brick")) return Palette.b(Paving.blocks(hard()));
        double fine = SettlementIndex.unit(SettlementIndex.mix(job.seed + 3, u * 31L + v, y)), a = Layout.noise(u + v * 5, y, 5, job.seed + 9);
        return a * 0.7 + fine * 0.4 + damp(y) * 0.4 > 0.86 ? Blocks.MOSSY_STONE_BRICKS.defaultBlockState() : fine < 0.12 ? Blocks.CRACKED_STONE_BRICKS.defaultBlockState() : Blocks.STONE_BRICKS.defaultBlockState();
    }

    /** Walking level (half blocks) along a roadway that climbs straight from both heads to a rounded crown of height {@code top}. */
    private void hump(double top, double crownAt) {
        double[] d = new double[L + 1];
        for (int u = 0; u <= L; u++) {
            double a = u <= crownAt ? ya + (top - ya) * u / crownAt : yb + (top - yb) * (L - u) / (L - crownAt);
            d[u] = a;
        }
        // round the crown, keep the heads
        for (int k = 0; k < 6; k++) {
            double[] c = d.clone();
            for (int u = 1; u < L; u++) d[u] = (c[u - 1] + 2 * c[u] + c[u + 1]) / 4;
        }
        for (int u = 0; u <= L; u++) deck[u] = (int) Math.round(d[u] * 2);
        deck[0] = ya * 2;
        deck[L] = yb * 2;
        for (int u = 1; u <= L; u++) deck[u] = Math.max(deck[u - 1] - 1, Math.min(deck[u - 1] + 1, deck[u]));
        for (int u = L - 1; u >= 0; u--) deck[u] = Math.max(deck[u + 1] - 1, Math.min(deck[u + 1] + 1, deck[u]));
        if (deck[0] == ya * 2 && deck[L] == yb * 2) return;
        // a high crown close to a low head: the head stays where the road is
        deck[0] = ya * 2;
        deck[L] = yb * 2;
        for (int u = 1; u < L; u++) deck[u] = Math.max(deck[u], Math.max(ya * 2 - u, yb * 2 - (L - u)));
        for (int u = 1; u <= L; u++) deck[u] = Math.min(deck[u], deck[u - 1] + 1);
        for (int u = L - 1; u >= 0; u--) deck[u] = Math.min(deck[u], deck[u + 1] + 1);
    }

    /** An opening under the deck: clear from {@code c0} to {@code c1} (continuous), springing at y0, rise f. */
    private record Vault(double c0, double c1, double y0, double f) {
        /** Height of the underside at u, or -inf outside. */
        double under(double u) {
            double a = (c1 - c0) / 2, m = (c0 + c1) / 2, x = u - m;
            if (Math.abs(x) >= a) return Double.NEGATIVE_INFINITY;
            double R = (a * a + f * f) / (2 * f);
            return y0 + Math.sqrt(Math.max(0, R * R - x * x)) - (R - f);
        }

        /** Distance outside the underside's circle (the ring's thickness runs along it). */
        double beyond(double u, double y) {
            double a = (c1 - c0) / 2, m = (c0 + c1) / 2, R = (a * a + f * f) / (2 * f);
            if (y < y0) return Math.min(Math.abs(u - c0), Math.abs(u - c1));
            return Math.hypot(u - m, y - (y0 + f - R)) - R;
        }
    }

    private void arch() {
        double c0 = a0 - 0.5, c1 = a1 + 0.5;
        if (c1 - c0 < 3) {
            c0 -= 0.5;
            c1 += 0.5;
        }
        double span = c1 - c0, m = (c0 + c1) / 2, ring = Math.max(1, span / 16);
        double climb = job.path ? 0.5 : job.trunk ? 0.24 : 0.42;
        double base = wl != Terrain.DRY ? wl : Math.min(ya, yb) - depth;
        // the highest crown the ramps allow, and the one a half circle would need
        double most = Math.min(ya + climb * m, yb + climb * (L - m)) - 0.3, want = base + span * 0.5 + ring + 0.6;
        double low = Math.max(Math.max(ya, yb) + Math.min(2, span * 0.08), base + span * 0.25 + ring + 0.6);
        double top = Math.max(Math.max(ya, yb), Math.min(most, Math.max(want, low)));
        double f = Math.min(span / 2, top - ring - 0.6 - base);
        hump(top, m);
        double crown = deck[(int) Math.round(m)] / 2.0;
        f = Math.max(1, Math.min(f, crown - ring - 0.4 - base));
        double y0 = Math.max(base, crown - ring - 0.6 - f);
        masonry(new Vault[]{new Vault(c0, c1, y0, f)}, ring);
        ivy();
    }

    private void arches() {
        double c0 = a0 - 0.5, c1 = a1 + 0.5, all = c1 - c0;
        boolean high = wl == Terrain.DRY || depth > 12;
        double want = (job.trunk ? 12 : 10) + (high ? 1 : 0);
        double pier = want > 11 ? 3 : 2;
        int k = Math.max(2, (int) Math.round((all + pier) / (want + pier)));
        if ((k & 1) == 0 && k > 2) k += (all + pier) / (k + 1) - pier >= 7 ? 1 : -1;
        double climb = job.trunk ? 0.12 : 0.18, m = (c0 + c1) / 2;
        double top = Math.min(Math.max(ya, yb) + Math.min(4, all * 0.05), Math.min(ya + climb * m, yb + climb * (L - m)));
        top = Math.max(top, Math.max(ya, yb));
        hump(top, m);
        // the arches grow towards the middle
        double[] w = new double[k];
        double sum = 0;
        for (int i = 0; i < k; i++) sum += w[i] = 1 - (high ? 0 : 0.14) * Math.abs(i - (k - 1) / 2.0) / Math.max(1, (k - 1) / 2.0) * Math.min(3, k - 1) / 1.5;
        double clear = all - pier * (k - 1), at = c0;
        Vault[] va = new Vault[k];
        for (int i = 0; i < k; i++) {
            double a = at, b = i == k - 1 ? c1 : Math.rint(at + clear * w[i] / sum + 0.5) - 0.5;
            double sp = b - a, ring = Math.max(1, sp / 16);
            int ua = (int) Math.max(0, Math.floor(a)), ub = (int) Math.min(L, Math.ceil(b));
            double lowDeck = Math.min(deck[Math.min(L, ua + 1)], deck[Math.max(0, ub - 1)]) / 2.0, mid = deck[(int) Math.round((a + b) / 2)] / 2.0;
            double under = Math.min(mid, lowDeck + sp * 0.25) - ring - 0.5;
            double base = wl != Terrain.DRY ? wl : under - sp / 2 - 1;
            double f = Math.min(sp / 2, under - base), y0 = under - f;
            va[i] = new Vault(a, b, y0, Math.max(1, f));
            at = b + pier;
        }
        masonry(va, 1);
        for (int i = 0; i + 1 < k; i++) cutwater((int) Math.ceil(va[i].c1), (int) Math.floor(va[i + 1].c0), Math.min(va[i].y0, va[i + 1].y0));
    }

    private void masonry(Vault[] va, double ring) {
        for (int u = 0; u <= L; u++) {
            int top = deck[u] >> 1;             // whole blocks reach up to here
            boolean half = (deck[u] & 1) != 0;
            for (int v = -W; v <= W; v++) {
                boolean face = Math.abs(v) == W;
                int g = ground(u, v), foot = Math.min(g, top) - 3;
                for (int y = foot; y < top; y++) {
                    // how much of the cell is stone
                    int in = 0;
                    Vault near = null;
                    double nb = Double.MAX_VALUE;
                    for (Vault q : va) {
                        double b = q.beyond(u, y + 0.5);
                        if (Math.abs(b) < Math.abs(nb)) {
                            nb = b;
                            near = q;
                        }
                    }
                    for (int a = 0; a < 4; a++)
                        for (int b = 0; b < 4; b++) {
                            double pu = u - 0.375 + 0.25 * a, py = y + 0.125 + 0.25 * b, un = Double.NEGATIVE_INFINITY;
                            for (Vault q : va) un = Math.max(un, q.under(pu));
                            if (py > un) in++;
                        }
                    if (y < g - 1 && in < 16) continue;                  // the bed and the bank stay as they are
                    boolean pier = u > va[0].c1 && u < va[va.length - 1].c0;
                    double low = near == null ? y : near.y0;
                    o.stage = y < low ? pier ? FOOT : ABUTMENT : nb < ring + 0.35 && nb > -1 ? RING : FILL;
                    if (in >= 12) set(u, y, v, face && nb < ring + 0.35 && nb > -1 ? squared(u, y, v) : rubble(u, y, v));
                    else if (in >= 4 && near != null && (wl == Terrain.DRY || y >= wl - 1)) {
                        double mid = (near.c0 + near.c1) / 2, slope = Math.abs(u - mid) / Math.max(1, (near.c1 - near.c0) / 2);
                        if (slope < 0.42) set(u, y, v, hardSlab().setValue(SlabBlock.TYPE, SlabType.TOP));
                        else set(u, y, v, hardStairs().setValue(StairBlock.HALF, Half.TOP).setValue(StairBlock.FACING, u < mid ? ahead.getOpposite() : ahead));
                    } else if (y >= g) set(u, y, v, Overlay.AIR);
                }
                // roadway and parapet
                o.stage = face ? RAIL : DECK;
                if (face) {
                    set(u, top, v, guard(u, top, v));
                    if (half) set(u, top + 1, v, light() ? pal.rubbleSlab() : pal.dressedSlab());
                    if ((u == 0 || u == L) && !job.path) {
                        set(u, top + 1, v, squared(u, top + 1, v));
                        o.stage = LAMPS;
                        set(u, top + 2, v, job.wealth > 0.45 ? Blocks.LANTERN.defaultBlockState() : pal.dressedSlab());
                    }
                } else {
                    set(u, top - 1, v, paving(u, v));
                    if (half) set(u, top, v, slab(u, v));
                    for (int y = top + (half ? 1 : 0); y < top + 4; y++) set(u, y, v, Overlay.AIR);
                }
                l.claim(wx(u, v), wz(u, v), Layout.BRIDGE, face ? deck[u] + 2 : deck[u], -1);
            }
        }
    }

    /** Ivy on the faces, thicker towards the banks. */
    private void ivy() {
        o.stage = 0;
        if (pal.arid() || pal.cold()) return;
        for (int side = -1; side <= 1; side += 2)
            for (int u = 1; u < L; u++) {
                double bank = Math.abs(2.0 * u / L - 1), n = Layout.noise(u, side * 40, 5, job.seed + 21);
                if (n * (0.45 + 0.75 * bank) < 0.5) continue;
                int y = (deck[u] >> 1) - (int) (3 * SettlementIndex.unit(SettlementIndex.mix(job.seed, u, side))), len = 2 + (int) (5 * n * bank);
                Direction to = side > 0 ? right.getOpposite() : right;
                for (int k = 0; k < len; k++) {
                    int yy = y - k;
                    BlockState behind = o.get(wx(u, side * W), yy, wz(u, side * W));
                    if (yy <= ground(u, side * (W + 1)) || wl != Terrain.DRY && yy <= wl || behind == null || !behind.isSolidRender()) break;
                    o.soft(wx(u, side * (W + 1)), yy, wz(u, side * (W + 1)), Blocks.VINE.defaultBlockState().setValue(net.minecraft.world.level.block.VineBlock.getPropertyForFace(to), true));
                }
            }
    }

    /** Rows of setts across, those of the streets at both ends, and a line of flagstones along the parapets. */
    private BlockState paving(int u, int v) {
        if (Math.abs(v) == wi && wi > 1) return squared(u, 0, v);
        return (u + (v & 1)) % 4 == 0 ? setts().other() : setts().sett();
    }

    private BlockState slab(int u, int v) {
        return Math.abs(v) == wi && wi > 1 ? hardSlab() : (u + (v & 1)) % 4 == 0 ? setts().otherSlab() : setts().settSlab();
    }

    private Paving.Stones setts;

    private Paving.Stones setts() {
        if (setts == null) setts = Paving.Stones.of(pal);
        return setts;
    }

    /** Pointed noses up- and downstream of a pier (columns p0..p1), to a little above high water, with a sloped cap. */
    private void cutwater(int p0, int p1, double springing) {
        o.stage = FOOT;
        int w = p1 - p0 + 1, mid = (p0 + p1) / 2;
        int top = wl != Terrain.DRY ? wl + 1 : (int) Math.floor(springing) - 1;
        if (wl == Terrain.DRY) {
            // a tall pier over a dry gap: a slim buttress with a weathered head
            for (int side = -1; side <= 1; side += 2) {
                for (int u = p0; u <= p1; u++) {
                    down(u, side * (W + 1), top, rubble(u, top, side));
                    set(u, top + 1, side * (W + 1), hardStairs().setValue(StairBlock.FACING, side > 0 ? right.getOpposite() : right));
                }
            }
            return;
        }
        for (int side = -1; side <= 1; side += 2) {
            Direction in = side > 0 ? right.getOpposite() : right;
            for (int u = p0; u <= p1; u++) {
                for (int y = ground(u, side * (W + 1)) - 2; y <= top; y++) set(u, y, side * (W + 1), rubble(u, y, side * (W + 1)));
                set(u, top + 1, side * (W + 1), hardStairs().setValue(StairBlock.FACING, in));
            }
            if (w >= 3) {
                for (int y = ground(mid, side * (W + 2)) - 2; y < top; y++) set(mid, y, side * (W + 2), rubble(mid, y, side * (W + 2)));
                set(mid, top, side * (W + 2), hardStairs().setValue(StairBlock.FACING, in));
            }
        }
        // relief opening through the pier's head
        int head = deck[mid] >> 1;
        if (head - top >= 6 && w >= 3)
            for (int v = -W; v <= W; v++) {
                set(mid, top + 2, v, Overlay.AIR);
                set(mid, top + 3, v, Overlay.AIR);
                if (Math.abs(v) == W) set(mid, top + 4, v, pal.dressed());
            }
    }

    // ================================================================================================= timber

    private BlockState logAlong() {
        return pal.log().setValue(RotatedPillarBlock.AXIS, alongX ? Direction.Axis.X : Direction.Axis.Z);
    }

    private BlockState logAcross() {
        return pal.log().setValue(RotatedPillarBlock.AXIS, alongX ? Direction.Axis.Z : Direction.Axis.X);
    }

    private void level() {
        for (int u = 0; u <= L; u++) deck[u] = (int) Math.round((ya + (yb - ya) * u / (double) L) * 2);
    }

    /**
     * Trestle: bents of two raking posts with a cap, longitudinal beams with knee braces, plank deck, post-and-rail; on
     * stone abutments. {@code roofed}: the covered kind, with boarded sides and a gable roof. {@code stone}: piers of
     * rubble with pointed heads in the stream instead of the bents, as built where stone is at hand but no mason for arches.
     */
    private void trestle(boolean roofed, boolean stone) {
        level();
        BlockState post = pal.log(), plank = pal.planks();
        o.stage = ABUTMENT;
        abutment(0);
        abutment(L);
        int span = a1 - a0 + 1, bays = Math.max(1, (int) Math.round(span / (stone ? 8.0 : 5.0)));
        boolean[] bent = new boolean[L + 1];
        for (int i = 1; i < bays; i++) bent[(int) Math.round(a0 - 0.5 + (span) * i / (double) bays)] = true;
        for (int u = 0; u <= L; u++) {
            int top = deck[u] >> 1;
            boolean half = (deck[u] & 1) != 0;
            for (int v = -W; v <= W; v++) {
                int g = ground(u, v);
                o.stage = DECK;
                if (g < top) for (int y = Math.max(g, wl == Terrain.DRY ? g : wl); y < top - 1; y++) if (o.get(wx(u, v), y, wz(u, v)) == null) set(u, y, v, Overlay.AIR);
                set(u, top - 1, v, plank);
                if (half) set(u, top, v, pal.woodSlab());
                for (int y = top + (half ? 1 : 0); y < top + (roofed ? 3 : 4); y++) set(u, y, v, Overlay.AIR);
                o.stage = FILL;
                if (Math.abs(v) == wi || v == 0) if (g < top - 1) set(u, top - 2, v, logAlong());
                l.claim(wx(u, v), wz(u, v), Layout.BRIDGE, deck[u], -1);
            }
            if (!roofed) {
                o.stage = RAIL;
                int y = top + (half ? 1 : 0);
                for (int v = -W; v <= W; v += 2 * W) {
                    boolean head = u == 0 || u == L || bent[u];
                    set(u, y, v, head ? pal.strippedLog() : pal.fence());
                    if (head) set(u, y + 1, v, pal.woodSlab());
                }
            }
        }
        for (int u = 0; u <= L; u++) {
            if (!bent[u]) continue;
            int top = deck[u] >> 1, cap = top - 3;
            boolean low = wl != Terrain.DRY && cap < wl;
            if (stone) {
                int p1 = Math.min(L, u + 1), head = low ? top - 3 : cap - 1;
                o.stage = FOOT;
                for (int q = u; q <= p1; q++) for (int v = -W; v <= W; v++) for (int y = ground(q, v) - 2; y <= head; y++) set(q, y, v, rubble(q, y, v));
                for (int side = -1; side <= 1; side += 2)
                    for (int q = u; q <= p1; q++) {
                        int nose = Math.min(head, wl);
                        for (int y = ground(q, side * (W + 1)) - 2; y < nose; y++) set(q, y, side * (W + 1), rubble(q, y, side * (W + 1)));
                        set(q, nose, side * (W + 1), hardStairs().setValue(StairBlock.FACING, side > 0 ? right.getOpposite() : right));
                    }
                o.stage = RING;
                if (!low) for (int q = u; q <= p1; q++) for (int v = -W; v <= W; v++) set(q, cap, v, logAcross());
                continue;
            }
            o.stage = RING;
            if (!low) for (int v = -W; v <= W; v++) set(u, cap, v, logAcross());
            for (int s = -1; s <= 1; s += 2) {
                int y1 = low ? top - 2 : cap - 1, g = ground(u, s * W);
                int rake = y1 - g > 6 ? 1 : 0;
                o.stage = FOOT;
                for (int y = y1; y >= g - 2 - (wl != Terrain.DRY ? 1 : 0); y--) {
                    int v = s * (W + (rake == 1 && y < (y1 + g) / 2 ? 1 : 0));
                    set(u, y, v, post);
                }
                o.stage = RING;
                if (!low) {
                    // knee braces towards both sides, under the outer beams
                    for (int e = -1; e <= 1; e += 2) {
                        int q = u + e;
                        if (q <= 0 || q >= L || ground(q, s * wi) >= cap) continue;
                        set(q, cap, s * wi, pal.woodStairs().setValue(StairBlock.HALF, Half.TOP).setValue(StairBlock.FACING, e > 0 ? ahead.getOpposite() : ahead));
                    }
                    if (cap - Math.max(g, wl) > 5) for (int v = -W + 1; v < W; v++) set(u, cap - 3, v, logAcross());
                }
            }
        }
        o.stage = RAIL;
        if (roofed) roof();
    }

    /**
     * Wing walls: where the bank is steep beside an abutment, a wall runs from the abutment along the waterside, falling
     * from the deck to the bank's own height, with turf behind it; beyond its end stones hold the foot of the bank.
     */
    private void wings() {
        if (wl == Terrain.DRY) return;
        o.stage = ABUTMENT;
        for (int e = 0; e < 2; e++) {
            int dir = e == 0 ? 1 : -1, end = e == 0 ? 0 : L, mid = (a0 + a1) / 2, before = 0;
            for (int s = -1; s <= 1; s += 2)
                for (int k = 1; k <= 7; k++) {
                    int v = s * (W + k), edge = Integer.MIN_VALUE;
                    for (int u = end - 4 * dir; u != mid; u += dir)
                        if (t.in(wx(u, v), wz(u, v)) && wet(u, v)) {
                            edge = u - dir;
                            break;
                        }
                    if (edge == Integer.MIN_VALUE || Math.abs(edge - (e == 0 ? a0 : a1)) > 6 + k) break;
                    int head = (deck[Math.max(0, Math.min(L, edge))] >> 1) - 1, g = ground(edge, v), back = ground(edge - 3 * dir, v);
                    int top = Math.min(head - (k + 1) / 2, Math.max(back, head - k - 1));
                    if (free(edge, v) && top > g && top > wl) {
                        for (int y = Math.min(g, ground(edge + dir, v)) - 2; y < top; y++) set(edge, y, v, y == top - 1 ? squared(edge, y, v) : rubble(edge, y, v));
                        l.claim(wx(edge, v), wz(edge, v), Layout.WALL, 2 * top, -1);
                        for (int u = edge - dir, y = top; Math.abs(u - edge) < 7 && free(u, v) && ground(u, v) < y; u -= dir) {
                            l.claim(wx(u, v), wz(u, v), Layout.BANK, 2 * y, -1);
                            l.surface(wx(u, v), wz(u, v), null, null, Blocks.DIRT.defaultBlockState());
                        }
                        before = k;
                    } else {
                        // stones along the foot of a steep bank
                        for (int u = edge; Math.abs(u - edge) < 3 && free(u, v); u -= dir)
                            if (ground(u, v) - Math.max(ground(u + dir, v), wl - 1) >= 2 && SettlementIndex.unit(SettlementIndex.mix(job.seed + 5, u, v)) < 1 - (k - before) * 0.12)
                                for (int y = Math.max(ground(u + dir, v), wl - 1); y < ground(u, v); y++) set(u, y, v, rubble(u, y, v));
                    }
                }
        }
        o.stage = 0;
    }

    private boolean free(int u, int v) {
        int x = wx(u, v), z = wz(u, v);
        if (!t.in(x, z)) return false;
        byte k = l.at(x, z);
        return k == Layout.NONE || k == Layout.VERGE || k == Layout.BANK;
    }

    private void abutment(int end) {
        int dir = end == 0 ? 1 : -1, reach = end == 0 ? a0 - 1 : L - a1 - 1;
        for (int k = 0; k <= Math.min(3, Math.max(1, reach)); k++) {
            int u = end + dir * k;
            int top = (int) Math.round(ya + (yb - ya) * u / (double) L) - 2;
            for (int v = -W; v <= W; v++) if (ground(u, v) <= top + 1) for (int y = ground(u, v) - 2; y <= top; y++) set(u, y, v, rubble(u, y, v));
        }
    }

    private void roof() {
        int u0 = Math.max(0, a0 - 2), u1 = Math.min(L, a1 + 2);
        int top = Math.max(ya, yb), eave = top + 3;
        BlockState frame = pal.strippedLog();
        for (int u = u0; u <= u1; u++) {
            int d = (deck[u] + 1) >> 1;
            boolean post = (u - u0) % 4 == 0 || u == u1;
            for (int s = -1; s <= 1; s += 2) {
                for (int y = d; y < eave; y++) set(u, y, s * W, post ? frame : y == d ? pal.planks() : y == d + 1 && (u & 1) == 0 ? pal.fence() : Overlay.AIR);
                set(u, eave, s * W, frame.setValue(RotatedPillarBlock.AXIS, alongX ? Direction.Axis.X : Direction.Axis.Z));
            }
            for (int v = -W - 1, y = eave; v <= 0; v++, y++) {
                BlockState st = pal.roofStairs();
                if (v < 0) {
                    set(u, y, v, st.setValue(StairBlock.FACING, right));
                    set(u, y, -v, st.setValue(StairBlock.FACING, right.getOpposite()));
                    if (v > -W) for (int q = v + 1; q < -v; q++) if (post) set(u, eave + (y > eave + 1 ? 1 : 0), q, logAcross());
                } else set(u, y, 0, pal.roofSlab());
                if ((u == u0 || u == u1) && v < 0 && y > eave) for (int q = v + 1; q < -v; q++) set(u, y, q, pal.planks());
            }
        }
        set((u0 + u1) / 2, eave, 0, Blocks.LANTERN.defaultBlockState().setValue(net.minecraft.world.level.block.LanternBlock.HANGING, true));
    }

    /** Two beams and planks, a rail on one side: the footbridge over a stream. */
    private void plank() {
        level();
        int w = Math.min(1, wi), side = (job.seed & 1) == 0 ? 1 : -1;
        for (int u = 0; u <= L; u++) {
            int top = deck[u] >> 1, half = deck[u] & 1;
            for (int v = -w; v <= w; v++) {
                boolean over = half > 0 || ground(u, v) < top;
                if (over) set(u, top - 1, v, u % 5 == 2 ? pal.strippedLog().setValue(RotatedPillarBlock.AXIS, logAcross().getValue(RotatedPillarBlock.AXIS)) : pal.planks());
                if (over && v != 0 && ground(u, v) < top - 1) set(u, top - 2, v, logAlong());
                for (int y = top; y < top + 3 + half; y++) set(u, y, v, Overlay.AIR);
                if (half > 0) set(u, top, v, pal.woodSlab());
                l.claim(wx(u, v), wz(u, v), Layout.BRIDGE, deck[u], -1);
            }
            if (u >= a0 - 2 && u <= a1 + 2) set(u, top + half, side * w, pal.fence());
        }
        for (int u : new int[]{Math.max(0, a0 - 1), Math.min(L, a1 + 1)})
            for (int v = -w; v <= w; v++) for (int y = ground(u, v) - 2; y < (deck[u] >> 1) - 1; y++) set(u, y, v, rubble(u, y, v));
        if (a1 - a0 > 7) {
            int m = (a0 + a1) / 2;
            for (int v = -w; v <= w; v += 2 * w) for (int y = ground(m, v) - 2; y < (deck[m] >> 1) - 1; y++) set(m, y, v, pal.log());
        }
    }

    /** Hanging footbridge: a deck of boards in a catenary, hand ropes, posts anchored in stone. */
    private void rope() {
        double sag = Math.min(3.5, 0.075 * L);
        for (int u = 0; u <= L; u++) {
            double q = u / (double) L;
            deck[u] = (int) Math.round((ya + (yb - ya) * q - 4 * sag * q * (1 - q)) * 2);
        }
        for (int u = 1; u <= L; u++) deck[u] = Math.max(deck[u - 1] - 1, Math.min(deck[u - 1] + 1, deck[u]));
        BlockState rope = Blocks.IRON_CHAIN.defaultBlockState().setValue(RotatedPillarBlock.AXIS, alongX ? Direction.Axis.X : Direction.Axis.Z);
        for (int u = 0; u <= L; u++) {
            int top = deck[u] >> 1;
            boolean half = (deck[u] & 1) != 0, land = u < 2 || u > L - 2;
            for (int v = -1; v <= 1; v++) {
                if (land) {
                    set(u, top - 1, v, pal.planks());
                    if (half) set(u, top, v, pal.woodSlab());
                } else if (half) set(u, top, v, pal.woodSlab());
                else set(u, top - 1, v, pal.woodSlab().setValue(SlabBlock.TYPE, SlabType.TOP));
                for (int y = top + (half ? 1 : 0); y < top + 4; y++) set(u, y, v, Overlay.AIR);
                l.claim(wx(u, v), wz(u, v), Layout.BRIDGE, deck[u], -1);
            }
            if (!land) for (int v = -1; v <= 1; v += 2) set(u, top + 1, v, rope);
        }
        for (int e = 0; e < 2; e++) {
            int u = e == 0 ? 1 : L - 1, top = (deck[u] + 1) >> 1;
            for (int v = -1; v <= 1; v += 2) {
                for (int y = top; y < top + 3; y++) set(u, y, v, pal.log());
                set(u, top + 3, v, pal.woodSlab());
                for (int y = ground(u, v) - 2; y < top - 1; y++) set(u, y, v, rubble(u, y, v));
            }
            for (int v = -1; v <= 1; v++) for (int y = ground(u, v) - 2; y < top - 1; y++) set(u, y, v, rubble(u, y, v));
        }
    }

    // ================================================================================================= fords and causeways

    /** A ford: the bed made up with stones to knee depth, stepping stones along one side, a post on either bank. */
    private void ford() {
        int side = (job.seed & 1) == 0 ? W : -W;
        for (int u = 0; u <= L; u++) deck[u] = wet(u, 0) ? 2 * (wl - 1) : 2 * Math.max(wl, Math.min(ground(u, 0), u < L / 2 ? ya : yb));
        deck[0] = 2 * ya;
        deck[L] = 2 * yb;
        for (int u = 1; u <= L; u++) deck[u] = Math.min(deck[u - 1] + 2, Math.max(deck[u - 1] - 2, deck[u]));
        for (int u = L - 1; u >= 0; u--) deck[u] = Math.min(deck[u + 1] + 2, Math.max(deck[u + 1] - 2, deck[u]));
        for (int u = 0; u <= L; u++) {
            int top = deck[u] >> 1;
            for (int v = -wi; v <= wi; v++) {
                long h = SettlementIndex.mix(job.seed, u * 31L + v, 7);
                BlockState bed = (h & 7) < 4 ? Blocks.GRAVEL.defaultBlockState() : rubble(u, top, v);
                for (int y = Math.min(ground(u, v), top) - 1; y < top; y++) set(u, y, v, bed);
                for (int y = top; y < top + 4; y++) if (!wet(u, v) || y >= wl) set(u, y, v, Overlay.AIR);
                l.claim(wx(u, v), wz(u, v), Layout.BRIDGE, deck[u], -1);
            }
            if (wet(u, side) && (u & 1) == 0) down(u, side, wl - 1, pal.dressed());
        }
        for (int u : new int[]{Math.max(0, a0 - 2), Math.min(L, a1 + 2)}) {
            if (wet(u, side)) continue;
            int g = ground(u, side);
            set(u, g, side, pal.dressedWall());
            set(u, g + 1, side, pal.dressedWall());
        }
    }

    /**
     * The half of a causeway that one tile draws where a road meets the tile's edge in water: from the edge column (x, z)
     * {@code len} blocks inwards along (dx, dz). Its piers stand at fixed places of the world's grid, so the two halves fit.
     *
     * @param level walking level in half blocks at a distance from the edge
     */
    static void causeway(Layout l, int x, int z, int dx, int dz, int len, java.util.function.IntUnaryOperator level, int wi, boolean stone, Palette pal, long seed) {
        Terrain t = l.t;
        Overlay o = l.o;
        int W = wi + 1, rx = dz != 0 ? 1 : 0, rz = dx != 0 ? 1 : 0;
        for (int k = 0; k <= len; k++) {
            int cx = x + dx * k, cz = z + dz * k, at = Math.floorMod(dx != 0 ? cx : cz, stone ? 7 : 5), lv = level.applyAsInt(k), top = lv >> 1;
            boolean half = (lv & 1) != 0, pier = stone ? at < 2 : at == 2, end = k == len;
            for (int v = -W; v <= W; v++) {
                int px = cx + rx * v, pz = cz + rz * v;
                if (!t.in(px, pz)) continue;
                int g = t.ground(px, pz);
                boolean face = Math.abs(v) == W;
                BlockState deck = stone ? (face ? pal.dressed() : (k + (v & 1)) % 4 == 0 ? pal.dressed() : pal.rubble()) : pal.planks();
                o.set(px, top - 1, pz, deck);
                if (half) o.set(px, top, pz, stone ? face ? pal.dressedSlab() : pal.rubbleSlab() : pal.woodSlab());
                for (int y = top + (half ? 1 : 0); y < top + 4; y++) o.set(px, y, pz, Overlay.AIR);
                boolean down = pier && (stone || face) || end || stone && g >= top - 2;
                if (down) for (int y = Math.min(g, top) - 2; y < top - 1; y++) o.set(px, y, pz, stone || end ? pal.rubble() : pal.log());
                else if (!stone && Math.abs(v) == wi) o.set(px, top - 2, pz, pal.log().setValue(RotatedPillarBlock.AXIS, dx != 0 ? Direction.Axis.X : Direction.Axis.Z));
                if (face) {
                    int y = top + (half ? 1 : 0);
                    o.set(px, y, pz, stone ? Things.wall(pal, seed, px, pz) : pier ? pal.strippedLog() : pal.fence());
                    if (pier && !stone) o.set(px, y + 1, pz, pal.woodSlab());
                }
                l.claim(px, pz, Layout.BRIDGE, lv, -1);
            }
        }
    }

    /** The decks of a line that wades (see {@link Route#deck}): on piles, along whatever bends the line takes, open where it comes ashore. */
    static void boards(Layout l, Route r, int wi, boolean stone, Palette pal, long seed) {
        if (r.deck == null) return;
        Terrain t = l.t;
        int R = wi + 2;
        java.util.TreeMap<Integer, double[]> cells = new java.util.TreeMap<>();   // the sample nearest to a column, how far off
        java.util.Set<Integer> on = new java.util.HashSet<>();   // where the road goes on behind the deck's ends: no rail across it
        for (int i = 0; i < r.n; i++) {
            if (r.deck[i] == Terrain.DRY) continue;
            for (int e = -1; e < 2; e += 2) {
                if (i + e >= 0 && i + e < r.n && r.deck[i + e] != Terrain.DRY) continue;
                int a = Math.max(0, Math.min(r.n - 1, i - e));   // one sample back on the deck
                for (int k = 1; k < R + 3; k++) {
                    int j = i + e * k;
                    double m = Math.max(1e-6, Math.hypot(r.x[i] - r.x[a], r.z[i] - r.z[a]));
                    double x = j >= 0 && j < r.n ? r.x[j] : r.x[i] + (r.x[i] - r.x[a]) / m * k, z = j >= 0 && j < r.n ? r.z[j] : r.z[i] + (r.z[i] - r.z[a]) / m * k;
                    for (int c = 0; c < (2 * R + 1) * (2 * R + 1); c++) {
                        int px = (int) Math.floor(x) + c % (2 * R + 1) - R, pz = (int) Math.floor(z) + c / (2 * R + 1) - R;
                        if (t.in(px, pz) && Math.hypot(px + 0.5 - x, pz + 0.5 - z) <= wi + 1.5) on.add(t.i(px, pz));
                    }
                }
            }
            int cx = (int) Math.floor(r.x[i]), cz = (int) Math.floor(r.z[i]);
            for (int z = cz - R; z <= cz + R; z++)
                for (int x = cx - R; x <= cx + R; x++) {
                    double d = Math.hypot(x + 0.5 - r.x[i], z + 0.5 - r.z[i]);
                    if (!t.in(x, z) || d > wi + 1.5) continue;
                    double[] q = cells.get(t.i(x, z));
                    if (q == null || d < q[1]) cells.put(t.i(x, z), new double[]{i, d});
                }
        }
        // it ends square to the road, where the paving comes up to it
        cells.entrySet().removeIf(e -> {
            int i = (int) e.getValue()[0];
            double hd = r.heading(i), al = (t.x0 + e.getKey() % t.w + 0.5 - r.x[i]) * Math.cos(hd) + (t.z0 + e.getKey() / t.w + 0.5 - r.z[i]) * Math.sin(hd);
            return al < -0.6 && i > 0 && r.deck[i - 1] == Terrain.DRY || al > 0.6 && i < r.n - 1 && r.deck[i + 1] == Terrain.DRY;
        });
        int[][] step = Paving.steps(r, true);
        for (var e : cells.entrySet()) {
            int px = t.x0 + e.getKey() % t.w, pz = t.z0 + e.getKey() / t.w, i = (int) e.getValue()[0], lv = step[0][i], top = lv >> 1, g = t.ground(px, pz);
            boolean ashore = i > 0 && r.deck[i - 1] == Terrain.DRY || i < r.n - 1 && r.deck[i + 1] == Terrain.DRY, half = (lv & 1) != 0, face = false;
            // the rail runs from column to column along the side, also where that lies aslant
            for (int k = 0; k < 9 && !ashore; k++) {
                int x = px + k % 3 - 1, z = pz + k / 3 - 1;
                face |= t.in(x, z) && !cells.containsKey(t.i(x, z)) && !on.contains(t.i(x, z));
            }
            if (ashore && e.getValue()[1] > wi + 0.6 || l.at(px, pz) == Layout.BRIDGE) continue;
            boolean pier = stone ? Math.floorMod(px, 7) < 2 && Math.floorMod(pz, 7) < 2 : Math.floorMod(px, 4) == 0 && Math.floorMod(pz, 4) == 0;
            l.o.set(px, top - 1, pz, stone ? face ? pal.dressed() : pal.rubble() : pal.planks());
            if (half) l.o.set(px, top, pz, stone ? face ? pal.dressedSlab() : pal.rubbleSlab() : pal.woodSlab());
            else if (step[1][i] != 0) l.o.set(px, top - 1, pz, (stone ? pal.rubbleStairs() : pal.woodStairs()).setValue(StairBlock.FACING, Paving.facing(r.heading(i) + (step[1][i] > 0 ? 0 : Math.PI))));
            for (int y = top + (half ? 1 : 0); y < top + 4; y++) l.o.set(px, y, pz, Overlay.AIR);
            if (pier || ashore) for (int y = Math.min(g, top) - 2; y < top - 1; y++) l.o.set(px, y, pz, stone || ashore ? pal.rubble() : pal.log());
            boolean head = i < 3 || i > r.n - 4 || r.deck[i - 3] == Terrain.DRY || r.deck[i + 3] == Terrain.DRY;   // it widens there: no rail but over water or a deep drop
            if (face && (t.wet(px, pz) || g < top - (head ? 3 : 1))) l.o.set(px, top + (half ? 1 : 0), pz, stone ? Things.wall(pal, seed, px, pz) : pal.fence());
            l.claim(px, pz, Layout.BRIDGE, lv, -1);
        }
    }
}
