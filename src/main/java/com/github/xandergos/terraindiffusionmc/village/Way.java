package com.github.xandergos.terraindiffusionmc.village;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;

/** A street of a plan, or a line that houses face: the side of a square, the back of a quay. */
final class Way {
    /** A building along a way: the stretch it takes, and where its neighbour may begin. */
    static final class Front {
        final Plot plot;
        /** Stretch of the way, and side (1 right). */
        final double a0, a1;
        final int side;
        /** Direction of the way there, the columns just past the front along it and just before it, and the front's line. */
        final Direction dir;
        final int after, before, line;

        Front(Plot plot, double a0, double a1, int side, Direction dir, int after, int before, int line) {
            this.plot = plot;
            this.a0 = a0;
            this.a1 = a1;
            this.side = side;
            this.dir = dir;
            this.after = after;
            this.before = before;
            this.line = line;
        }
    }

    /** 0 main street, 1 lane, 2 back lane or path; -1 the side of a square, -2 of a quay. */
    final int rank, owner;
    Route r;
    final RoadNetwork.Link link;
    /** Sides that can be built on: 0 both. */
    final int only;
    /** Arc at which the village begins when the way comes in from outside (samples run inwards), else 0. */
    double begins = 0;
    /** Sample where a gate or board stands, -1 for none, and whether the ground there is level and the road straight. */
    int gate = -1;
    boolean level;
    /** Junctions along it: arc, side and when the other way was laid. */
    final List<double[]> mouths = new ArrayList<>();
    final List<Front> fronts = new ArrayList<>();
    /** Whether its far end runs into another street, square or quay; a dead end is cut back to its last door. */
    boolean joined;
    /** A house closes its end; how often a way on from its end was looked for in vain. */
    boolean blind;
    int tries;
    /** After how many houses it was laid; the way it leaves, and whether it goes on from that one's end. */
    int age;
    Way from;
    boolean onward;
    /**
     * How far the life of the street has come, as with squares and quays: 0 a trodden lane with nothing on it, 3 benches, beds
     * and lamps, 5 trees in pits, fountains and gratings; upkeep from 0, let go, to 1.
     */
    int stage;
    double upkeep = 0.7;
    /** A side of the main square on which only halls and churches are built at first. */
    boolean held;
    /** Rank -2: the street above a retaining wall on a hillside, not above water. */
    boolean hill;
    /** Rank -1: the square whose side this is. */
    Plaza plaza;

    Way(int rank, int owner, Route r, RoadNetwork.Link link, int only) {
        this.rank = rank;
        this.owner = owner;
        this.r = r;
        this.link = link;
        this.only = only;
    }

    boolean street() {
        return rank >= 0;
    }

    /** Whether loaded wagons pass: the main streets and those that a road goes on from. */
    boolean carts() {
        return rank == 0 || rank > 0 && link != null && link.cls <= RoadNetwork.ROAD;
    }
}
