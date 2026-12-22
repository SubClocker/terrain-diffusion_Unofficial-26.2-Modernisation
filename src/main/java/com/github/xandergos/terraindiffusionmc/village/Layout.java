package com.github.xandergos.terraindiffusionmc.village;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What the columns of a plan or of a tile of roads are used for: the kind of each column, its walking level in half
 * blocks, its surface and who it belongs to, together with the {@link Overlay} everything is drawn into. Whoever comes
 * first keeps a column, so the more important things are laid out first. Levels are only written into the overlay at the
 * end ({@link #emit}), once every neighbour is known.
 */
final class Layout {
    static final byte NONE = 0, STREET = 1, SQUARE = 2, PLOT = 3, YARD = 4, GARDEN = 5, FENCE = 6, QUAY = 7, QUAY_EDGE = 8,
            BRIDGE = 9, JETTY = 10, KERB = 11, BANK = 12, VERGE = 13, WALL = 14, THING = 15;

    final Terrain t;
    final byte[] kind;
    /** Walking level in half blocks. */
    final short[] lv;
    final short[] owner;
    /** Surface block, the half step on it where the level is odd, and what the ground is made up with. */
    final BlockState[] top, half, fill;
    /** 0, or 1 + the 2D index of the way up where the surface block is a stair. */
    final byte[] stair;
    /** Where a street column lies on its street: distance along it and signed distance from its middle. */
    final float[] along, off;
    /** Something stands here. */
    final boolean[] taken;
    final Overlay o;
    /** Half step of earth and gravel roads. */
    BlockState sill = net.minecraft.world.level.block.Blocks.COBBLESTONE_SLAB.defaultBlockState();

    Layout(Terrain t) {
        this.t = t;
        int n = t.w * t.h;
        kind = new byte[n];
        lv = new short[n];
        owner = new short[n];
        stair = new byte[n];
        along = new float[n];
        off = new float[n];
        taken = new boolean[n];
        top = new BlockState[n];
        half = new BlockState[n];
        fill = new BlockState[n];
        java.util.Arrays.fill(owner, (short) -1);
        o = new Overlay(t);
    }

    byte at(int x, int z) {
        return t.in(x, z) ? kind[t.i(x, z)] : NONE;
    }

    void take(int x, int z) {
        if (t.in(x, z)) taken[t.i(x, z)] = true;
    }

    boolean taken(int x, int z) {
        return !t.in(x, z) || taken[t.i(x, z)];
    }

    boolean free(int x, int z) {
        if (!t.in(x, z)) return false;
        int i = t.i(x, z);
        return kind[i] == NONE && t.wy[i] == Terrain.DRY;
    }

    void claim(int x, int z, byte k, int level2, int own) {
        if (!t.in(x, z)) return;
        int i = t.i(x, z);
        kind[i] = k;
        lv[i] = (short) level2;
        owner[i] = (short) own;
    }

    void surface(int x, int z, BlockState top, BlockState half, BlockState fill) {
        if (!t.in(x, z)) return;
        int i = t.i(x, z);
        this.top[i] = top;
        this.half[i] = half;
        this.fill[i] = fill;
        this.stair[i] = 0;
    }

    /** First free block above the walking surface (a slab counts as a block), the natural ground where nothing is laid. */
    int y(int x, int z) {
        int i = t.near(x, z);
        return kind[i] == NONE ? t.g[i] : (lv[i] + 1) >> 1;
    }

    static boolean walk(byte k) {
        return k == STREET || k == SQUARE || k == QUAY || k == QUAY_EDGE || k == BRIDGE || k == KERB || k == JETTY;
    }

    boolean walkable(int x, int z) {
        return walk(at(x, z));
    }

    /** Neighbouring walking columns of one paved surface differ by half a block at most where neither is a stair or a bridge. */
    void smooth(int rounds) {
        int w = t.w, h = t.h;
        for (int r = 0; r < rounds; r++) {
            boolean any = false;
            for (int z = 1; z < h - 1; z++)
                for (int x = 1; x < w - 1; x++) {
                    int i = z * w + x;
                    byte k = kind[i];
                    if (k != STREET && k != SQUARE && k != KERB || stair[i] != 0) continue;
                    for (int d = 0; d < 4; d++) {
                        int j = d == 0 ? i + 1 : d == 1 ? i - 1 : d == 2 ? i + w : i - w;
                        if (!walk(kind[j]) || stair[j] != 0) continue;
                        // the later street gives way to the earlier one
                        if (kind[j] != BRIDGE && owner[j] > owner[i]) continue;
                        int df = lv[i] - lv[j];
                        if (df > 1) {
                            lv[i] = (short) (lv[j] + 1);
                            any = true;
                        } else if (df < -1) {
                            lv[i] = (short) (lv[j] - 1);
                            any = true;
                        }
                    }
                }
            if (!any) return;
        }
    }

    /** Writes the levels and surfaces into the overlay. */
    void emit() {
        for (int z = 0; z < t.h; z++)
            for (int x = 0; x < t.w; x++) {
                int i = z * t.w + x;
                byte k = kind[i];
                if (k == NONE || k == PLOT || k == BRIDGE || k == JETTY || fill[i] == null) continue;
                int wx = t.x0 + x, wz = t.z0 + z, level = lv[i] >> 1;
                BlockState s = top[i];
                boolean odd = (lv[i] & 1) != 0;
                BlockState slab = half[i];
                if (odd && slab == null && walk(k)) {
                    // earth and gravel: level ground, with a stone sill only where the next step goes up
                    boolean up = false;
                    for (int d = 0; d < 4 && !up; d++) {
                        int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = z + (d == 2 ? 1 : d == 3 ? -1 : 0);
                        if (nx < 0 || nz < 0 || nx >= t.w || nz >= t.h) continue;
                        int j = nz * t.w + nx;
                        up = walk(kind[j]) && lv[j] > lv[i];
                    }
                    if (up) slab = sill;
                }
                if (odd && slab != null && s != null && !s.isSolidRender()) s = net.minecraft.world.level.block.Blocks.COARSE_DIRT.defaultBlockState();
                if (stair[i] != 0 && s != null) s = s.hasProperty(StairBlock.FACING) ? s.setValue(StairBlock.FACING, Direction.from2DDataValue(stair[i] - 1)) : s;
                o.column(wx, wz, level, s, fill[i], walk(k) ? 4 : 2);
                if (odd && slab != null) o.soft(wx, level, wz, slab);
            }
    }

    // ------------------------------------------------------------------------------------------------- noise

    /** Smooth value noise in [0, 1) with the given wave length. */
    static double noise(double x, double z, double wave, long seed) {
        double fx = x / wave, fz = z / wave;
        int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
        double u = fx - ix, v = fz - iz;
        u = u * u * (3 - 2 * u);
        v = v * v * (3 - 2 * v);
        double a = SettlementIndex.unit(SettlementIndex.mix(seed, ix, iz)), b = SettlementIndex.unit(SettlementIndex.mix(seed, ix + 1, iz));
        double c = SettlementIndex.unit(SettlementIndex.mix(seed, ix, iz + 1)), d = SettlementIndex.unit(SettlementIndex.mix(seed, ix + 1, iz + 1));
        return (a + (b - a) * u) * (1 - v) + (c + (d - c) * u) * v;
    }
}
