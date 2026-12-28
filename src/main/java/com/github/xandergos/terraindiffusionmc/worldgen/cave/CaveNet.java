package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import java.util.List;

/**
 * The passages of one region, worked out once and never changed. Places are blocks from the corner of the region's cell of the
 * river network, heights blocks above the sea.
 */
public final class CaveNet {
    /** What a piece of passage is like. */
    public enum Kind {
        /** Dissolved while full of water: round, or a lens along the bed. */
        TUBE,
        /** Cut by falling and running water on its way down: steep, tall and narrow. */
        CANYON,
        /** A drop straight down. */
        SHAFT,
        /** Where a wide roof fell. */
        ROOM,
        /** Across the edge of a region: the same from both sides. */
        GATE,
        /** A narrow crack across a band that does not dissolve. */
        CLEFT
    }

    /** Where a passage begins, and where the water of a level comes out. */
    public enum End { SINK, CHOKE, DRAIN, GATE, SPRING, OLD_SPRING, HOLLOW }

    /**
     * A straight piece from a to b, the way the water went. {@code half} its half width, {@code high} its half height,
     * {@code slot} how deep (blocks) running water cut a slot into its floor, {@code level} the level it belongs to, or that it
     * leads down to. {@code lift}: highest level the water could stand to in it when it was made; NaN where it only fell.
     */
    public record Piece(Kind kind, int level, double ax, double ay, double az, double bx, double by, double bz, double half, double high,
                        double slot, double lift) {
        public double length() {
            return Math.sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay) + (bz - az) * (bz - az));
        }
    }

    /** An end of a passage. {@code next} the first piece from it downstream, -1 for where the water comes out. */
    public record Mark(End end, int level, double x, double y, double z, int next) {
    }

    /** Level of the standing water: open space below it is under water. */
    public final double water;
    /** Heights of the levels, the living one first. */
    public final double[] levels;
    public final List<Piece> pieces;
    /** Per piece the one the water goes on to, or -1 - m where it comes out at mark m. */
    public final int[] next;
    public final List<Mark> marks;

    CaveNet(double water, double[] levels, List<Piece> pieces, int[] next, List<Mark> marks) {
        this.water = water;
        this.levels = levels;
        this.pieces = List.copyOf(pieces);
        this.next = next;
        this.marks = List.copyOf(marks);
    }
}
