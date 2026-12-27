package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;

/** A building's ground: the site while it can still change. */
final class Plot {
    BuildingType type;
    int variant, minX, minZ, w, d, garden, gy;
    /** Column of the main door along the front, for a house by the road. */
    int enter;
    Direction facing;
    long seed;
    /** After how many houses it was founded, itself counted: 1 for the first. */
    int age;
    boolean joinLeft, joinRight;
    char water;
    /** Rank of the street before the door: 0 for the main ones and the square, 9 where there is none. */
    int rank = 9;
    /** The way it faces and its stretch of it; null for one that stands by itself. */
    Way way;
    Way.Front front;
    /** Columns of the strip before it: x, z, x, z... */
    final List<int[]> court = new ArrayList<>();
    /** The way from the heart of the place when it was built. */
    double out;
    /** Pulled down again: only its number is still in use. */
    boolean gone;
    /** A corner house: the side on its second street, and its stretch of that one. A passage house: the side its lane runs on. */
    char side;
    boolean joinBack;
    Way way2;
    Way.Front front2;
    /** Never to be touched: a player built, changed or lives in it. */
    boolean kept;
    /** Wealth and repair of the building, -1 to leave them to its seed. */
    int wealth = -1, repair = -1;
    /** On a rich square: its ground floor stands back behind piers, and people walk dry along the shops. */
    boolean arcade;
    /** Storeys the land under it is worth, 0 where the house may choose. */
    int floors;

    static Plot of(BuildingType type, int variant, Direction facing, int gy) {
        Plot q = new Plot();
        q.type = type;
        q.variant = variant;
        q.w = type.width(variant);
        q.d = type.depth(variant);
        q.facing = facing;
        q.gy = gy;
        return q;
    }

    Plot copy() {
        Plot q = new Plot();
        q.become(this);
        return q;
    }

    /** Takes over everything of another plot. */
    void become(Plot q) {
        type = q.type;
        variant = q.variant;
        minX = q.minX;
        minZ = q.minZ;
        w = q.w;
        d = q.d;
        garden = q.garden;
        gy = q.gy;
        facing = q.facing;
        seed = q.seed;
        age = q.age;
        out = q.out;
        joinLeft = q.joinLeft;
        joinRight = q.joinRight;
        water = q.water;
        rank = q.rank;
        way = q.way;
        front = q.front;
        gone = q.gone;
        side = q.side;
        joinBack = q.joinBack;
        way2 = q.way2;
        front2 = q.front2;
        kept = q.kept;
        wealth = q.wealth;
        repair = q.repair;
        arcade = q.arcade;
        floors = q.floors;
        court.clear();
        court.addAll(q.court);
    }

    BuildingSite site(Terrain t, Palette p, int n) {
        BuildingSite s = new BuildingSite(type, variant, minX, minZ, facing, gy, seed, p, n, water, new short[w * (d + garden)], garden, joinLeft, joinRight, wealth, repair, 0, side, joinBack, floors, false).arcade(arcade);
        short[] h = s.terrainLocal();
        for (int lz = 0; lz < d + garden; lz++)
            for (int lx = 0; lx < w; lx++) h[lz * w + lx] = (short) t.ground(s.worldX(lx, lz), s.worldZ(lx, lz));
        return s;
    }

    int sizeX() {
        return facing.getAxis() == Direction.Axis.Z ? w : d + garden;
    }

    int sizeZ() {
        return facing.getAxis() == Direction.Axis.Z ? d + garden : w;
    }

    int wx(int lx, int lz) {
        return switch (facing) {
            case SOUTH -> minX + w - 1 - lx;
            case EAST -> minX + d + garden - 1 - lz;
            case WEST -> minX + lz;
            default -> minX + lx;
        };
    }

    int wz(int lx, int lz) {
        return switch (facing) {
            case SOUTH -> minZ + d + garden - 1 - lz;
            case EAST -> minZ + lx;
            case WEST -> minZ + w - 1 - lx;
            default -> minZ + lz;
        };
    }

    double midX() {
        return (wx(0, 0) + wx(w - 1, d - 1)) / 2.0 + 0.5;
    }

    double midZ() {
        return (wz(0, 0) + wz(w - 1, d - 1)) / 2.0 + 0.5;
    }

    /** Whether the building itself, without its garden, stands on a column. */
    boolean housed(int x, int z) {
        int ax = wx(0, 0), az = wz(0, 0), bx = wx(w - 1, d - 1), bz = wz(w - 1, d - 1);
        return x >= Math.min(ax, bx) && x <= Math.max(ax, bx) && z >= Math.min(az, bz) && z <= Math.max(az, bz);
    }

    boolean covers(int x, int z) {
        return x >= minX && z >= minZ && x < minX + sizeX() && z < minZ + sizeZ();
    }
}
