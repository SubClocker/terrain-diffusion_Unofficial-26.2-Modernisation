package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import net.minecraft.core.Direction;

/** A building's ground: the site while it can still change. */
final class Plot {
    BuildingType type;
    int variant, minX, minZ, w, d, garden, gy;
    Direction facing;
    long seed;
    /** After how many houses it was founded, itself counted: 1 for the first. */
    int age;
    boolean joinLeft, joinRight;
    char water;
    /** Rank of the street before the door: 0 for the main ones and the square, 9 where there is none. */
    int rank = 9;
    /** Wealth and repair of the building, -1 to leave them to its seed. */
    int wealth = -1, repair = -1;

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

    BuildingSite site(Terrain t, Palette p, int n) {
        BuildingSite s = new BuildingSite(type, variant, minX, minZ, facing, gy, seed, p, n, water, new short[w * (d + garden)], garden, joinLeft, joinRight, wealth, repair);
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
