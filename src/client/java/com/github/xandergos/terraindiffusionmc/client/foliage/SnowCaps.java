package com.github.xandergos.terraindiffusionmc.client.foliage;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.DirtPathBlock;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.StairsShape;

/**
 * The snow drawn on what people built and the game lays no snow on: stairs and lower slabs (roofs, mostly), paths and
 * tilled ground. How deep it is there, and its outline. Heights are in pixels, sixteenths of a block; a block's top is told
 * by its four quarters, numbered {@code x + 2 z}. Pure: no world, no renderer.
 */
final class SnowCaps {
    private SnowCaps() {
    }

    enum Kind {
        /** Lower slabs: flat roofs and those of about 27 degrees. */
        SLAB,
        /** Stairs: roofs of 45 degrees. */
        STAIRS,
        /** Paths and tilled ground, a pixel lower than a block. */
        GROUND
    }

    /**
     * Snow on a roof against that on the ground: 0.8 up to a slope of 30 degrees, from there evenly down to none at 60, where
     * it slides off. (The rule engineers use for roof snow, from general knowledge.)
     */
    static float share(double slopeDeg) {
        return (float) (0.8 * Math.clamp((60 - slopeDeg) / 30, 0, 1));
    }

    private static final float ON_SLAB = share(26.6), ON_STAIRS = share(45);
    /** The deepest snow drawn, and that on steps people walk (pixels): as one layer of the game's. */
    static final int MOST = 14, WALKED = 2;
    /** Depth (m) from which snow shows at all, as on the ground. */
    private static final float SHOWS_M = 0.015f;

    static Kind kind(BlockState s) {
        if (s.getBlock() instanceof SlabBlock) return s.getValue(SlabBlock.TYPE) == SlabType.BOTTOM ? Kind.SLAB : null;
        if (s.getBlock() instanceof StairBlock) return s.getValue(StairBlock.HALF) == Half.BOTTOM ? Kind.STAIRS : null;
        return s.getBlock() instanceof DirtPathBlock || s.getBlock() instanceof FarmlandBlock ? Kind.GROUND : null;
    }

    /** Pixels of snow on a kind of surface where {@code depth} metres lie on the ground. */
    static int pixels(Kind kind, float depth) {
        if (!(depth >= SHOWS_M)) return 0;
        if (kind == Kind.GROUND) return 1 + WALKED;   // level with a layer of snow on the block beside it
        float px = 16 * depth * (kind == Kind.SLAB ? ON_SLAB : ON_STAIRS);
        // by single pixels while it is thin, then by twos: a chunk section is built again at every step
        return Math.clamp(px < 5 ? Math.round(px) : 2 * Math.round(px / 2), 1, MOST);
    }

    // ------------------------------------------------------------------ outlines

    /** Heights of a block's top by quarters, a byte each. */
    static int tops(BlockState s, Kind kind) {
        if (kind == Kind.SLAB) return 0x08080808;
        if (kind == Kind.GROUND) return 0x0F0F0F0F;
        Direction back = s.getValue(StairBlock.FACING);
        StairsShape shape = s.getValue(BlockStateProperties.STAIRS_SHAPE);
        int out = 0;
        for (int q = 0; q < 4; q++) {
            int dx = (q & 1) * 2 - 1, dz = (q >> 1) * 2 - 1;
            boolean behind = dx * back.getStepX() + dz * back.getStepZ() > 0;
            Direction left = back.getCounterClockWise();
            boolean onLeft = dx * left.getStepX() + dz * left.getStepZ() > 0;
            boolean high = switch (shape) {
                case STRAIGHT -> behind;
                case OUTER_LEFT -> behind && onLeft;
                case OUTER_RIGHT -> behind && !onLeft;
                case INNER_LEFT -> behind || onLeft;
                case INNER_RIGHT -> behind || !onLeft;
            };
            out |= (high ? 16 : 8) << 8 * q;
        }
        return out;
    }

    static int top(int tops, int quarter) {
        return tops >> 8 * quarter & 0xff;
    }

    /** Takes the faces of a cap: {@code side} the way it looks, and its corners in pixels. */
    interface Faces {
        void put(Direction side, int x0, int y0, int z0, int x1, int y1, int z1);
    }

    /** How high (pixels over this block's floor) the block on a side covers the half of the edge beside {@code quarter}. */
    interface Beside {
        int covers(Direction side, int quarter);
    }

    /** The faces of the snow, {@code deep} pixels of it on a block with these tops; those that something covers are left out. */
    static void draw(int tops, int deep, Beside beside, Faces out) {
        int h0 = top(tops, 0) + deep, h1 = top(tops, 1) + deep, h2 = top(tops, 2) + deep, h3 = top(tops, 3) + deep;
        // the tops, in as few pieces as there can be
        if (h0 == h1 && h2 == h3 && h0 == h2) {
            up(out, 0, 0, 16, 16, h0);
        } else if (h0 == h2 && h1 == h3) {
            up(out, 0, 0, 8, 16, h0);
            up(out, 8, 0, 16, 16, h1);
        } else {
            for (int z = 0; z < 2; z++) {
                int a = z == 0 ? h0 : h2, b = z == 0 ? h1 : h3;
                if (a == b) {
                    up(out, 0, 8 * z, 16, 8 * z + 8, a);
                } else {
                    up(out, 0, 8 * z, 8, 8 * z + 8, a);
                    up(out, 8, 8 * z, 16, 8 * z + 8, b);
                }
            }
        }
        // the sides on the block's edge
        for (Direction d : Direction.Plane.HORIZONTAL) {
            int a = first(d), b = a + (d.getAxis() == Direction.Axis.X ? 2 : 1);
            int ha = top(tops, a) + deep, hb = top(tops, b) + deep;
            int la = Math.max(top(tops, a), beside.covers(d, a)), lb = Math.max(top(tops, b), beside.covers(d, b));
            sides(out, d, d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 16 : 0, la, ha, lb, hb);
        }
        // and those between its quarters: the snow on the upper step over that on the lower
        for (Direction d : Direction.Plane.HORIZONTAL) {
            int a = first(d), step = d.getAxis() == Direction.Axis.X ? 2 : 1, across = 3 - step;
            // the pieces that look towards d end at the middle and belong to the quarters behind it
            int qa = d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? a - across : a + across, qb = qa + step;
            sides(out, d, 8, Math.max(top(tops, qa), top(tops, a) + deep), top(tops, qa) + deep,
                    Math.max(top(tops, qb), top(tops, a + step) + deep), top(tops, qb) + deep);
        }
    }

    /** The first of the two quarters on an edge. */
    private static int first(Direction d) {
        return switch (d) {
            case EAST -> 1;
            case SOUTH -> 2;
            default -> 0;
        };
    }

    private static void up(Faces out, int x0, int z0, int x1, int z1, int y) {
        out.put(Direction.UP, x0, y, z0, x1, y, z1);
    }

    private static void sides(Faces out, Direction d, int at, int la, int ha, int lb, int hb) {
        if (la == lb && ha == hb) {
            side(out, d, at, 0, 16, la, ha);
        } else {
            side(out, d, at, 0, 8, la, ha);
            side(out, d, at, 8, 16, lb, hb);
        }
    }

    private static void side(Faces out, Direction d, int at, int from, int to, int low, int high) {
        if (high <= low) return;
        if (d.getAxis() == Direction.Axis.X) out.put(d, at, low, from, at, high, to);
        else out.put(d, from, low, at, to, high, at);
    }
}
