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
        /** A narrow crack: across a band that does not dissolve, or an open joint of hard rock. */
        CLEFT,
        /** On top of a bed that does not dissolve: a flat floor under an arch. */
        STREAM,
        /** From a passage out to a hillside: a flat floor under an arch, wide enough to walk in. Only made where the ground may be open. */
        MOUTH
    }

    /**
     * Where a passage begins, and where the water of a level comes out. An {@link #OLD_SPRING} is a mouth on a hillside, a
     * {@link #MOUTH} a passage cut open by one, a {@link #CONTACT} a mouth where a hillside cuts the foot of a soluble bed. A
     * {@link #CLEFT} is where one walks into an open joint of hard rock; no water ever came out of it. At a {@link #SUMP} a cave that
     * falls ({@link CaveFalls}) goes under water; the way on is too narrow.
     */
    public enum End { SINK, CHOKE, DRAIN, GATE, SPRING, OLD_SPRING, MOUTH, CONTACT, CLEFT, SUMP }

    /** Pieces and marks of this level and higher ones belong to no water level: they run on top of beds, a number for each bed. */
    public static final int BEDS = 100;
    /** Level of the pieces of {@link CaveClefts}. */
    public static final int CLEFTS = 1 << 20;

    /**
     * A straight piece from a to b, the way the water went. {@code half} its half width, {@code high} its half height,
     * {@code slot} how deep (blocks) running water cut a slot into its floor, {@code level} the level it belongs to, or that it
     * leads down to. {@code lift}: highest level the water could stand to in it when it was made; NaN where it only fell.
     * {@code pool}: still water stands in it up to this height, in a dip along a bed; NaN where it runs off.
     */
    public record Piece(Kind kind, int level, double ax, double ay, double az, double bx, double by, double bz, double half, double high,
                        double slot, double lift, double pool) {
        Piece(Kind kind, int level, double ax, double ay, double az, double bx, double by, double bz, double half, double high, double slot, double lift) {
            this(kind, level, ax, ay, az, bx, by, bz, half, high, slot, lift, Double.NaN);
        }

        public double length() {
            return Math.sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay) + (bz - az) * (bz - az));
        }
    }

    /** An end of a passage. {@code next} the first piece from it downstream, -1 for where the water comes out. */
    public record Mark(End end, int level, double x, double y, double z, int next) {
    }

    /** Level of the standing water: open space below it is under water. NaN in a region without passages. */
    public final double water;
    /** Heights of the levels, the living one first. */
    public final double[] levels;
    public final List<Piece> pieces;
    /** Per piece the one the water goes on to, or -1 - m where it comes out at mark m. */
    public final int[] next;
    public final List<Mark> marks;

    /**
     * The rows of sections (height over the sea in blocks, floor of a 16th) that may hold open space of this network in a column
     * of 16 x 16 blocks, by its lowest corner: from the pieces alone. Rather one too many than one too few.
     */
    public java.util.BitSet rows(double x0, double z0, int lowestRow) {
        java.util.BitSet out = new java.util.BitSet();
        for (Piece p : pieces) {
            double[] b = CaveShape.box(p);
            if (b[3] < x0 || b[0] > x0 + 16 || b[5] < z0 || b[2] > z0 + 16) continue;
            out.set((int) Math.floor(b[1] / 16) - lowestRow, (int) Math.floor(b[4] / 16) - lowestRow + 1);
        }
        return out;
    }

    CaveNet(double water, double[] levels, List<Piece> pieces, int[] next, List<Mark> marks) {
        this.water = water;
        this.levels = levels;
        this.pieces = List.copyOf(pieces);
        this.next = next;
        this.marks = List.copyOf(marks);
    }
}
