package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/** Something that happened to the rock once, in a limited space. Unchanging. */
abstract class RockEvent implements Comparable<RockEvent> {
    /** When (million years ago), and its number: lattice, cell and place in the cell. */
    final double age;
    final long id;

    RockEvent(double age, long id) {
        this.age = age;
        this.id = id;
    }

    /** Youngest first; the surface that ends an event's time comes before the event. */
    @Override
    public final int compareTo(RockEvent o) {
        int c = Double.compare(age, o.age);
        if (c == 0) c = Integer.compare(rank(), o.rank());
        return c != 0 ? c : Long.compare(id, o.id);
    }

    /** Order within one time: the surface (0), what broke the folds (1), the folds (2). */
    int rank() {
        return 1;
    }

    /**
     * Whether it may do anything to a point of this box; may say yes for nothing. If yes, the box grows by how far it moves
     * points.
     */
    abstract boolean reaches(Box b);

    /** Undoes it for the point. True if the point lies in rock this event made: then the way ends here. */
    abstract boolean undo(RockWalk w);

    /** Takes a direction across layers from before the event to after it, with what {@link #undo} kept. */
    void forward(double[] kept, int o, double[] n) {
    }

    /** A box of ground (m). */
    static final class Box {
        double x0, y0, z0, x1, y1, z1;

        Box set(double x0, double y0, double z0, double x1, double y1, double z1) {
            this.x0 = x0;
            this.y0 = y0;
            this.z0 = z0;
            this.x1 = x1;
            this.y1 = y1;
            this.z1 = z1;
            return this;
        }

        void grow(double across, double up) {
            x0 -= across;
            x1 += across;
            z0 -= across;
            z1 += across;
            y0 -= up;
            y1 += up;
        }

        /** Least and greatest value of a x + b y + c z over it, as middle and half width. */
        double middle(double a, double b, double c) {
            return 0.5 * (a * (x0 + x1) + b * (y0 + y1) + c * (z0 + z1));
        }

        double half(double a, double b, double c) {
            return 0.5 * (Math.abs(a) * (x1 - x0) + Math.abs(b) * (y1 - y0) + Math.abs(c) * (z1 - z0));
        }
    }
}
