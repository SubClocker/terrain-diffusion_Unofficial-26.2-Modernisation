package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;

/**
 * One reserved building plot, as the settlement planner hands it to a {@link BuildingDesign}.
 *
 * <p><b>Frame.</b> Designs draw in the building's own frame: {@code lx} in {@code [0, width)} along the front,
 * {@code lz} in {@code [0, depth)} away from the street (front wall at {@code lz = 0}, which faces the street), and
 * {@code ly} upwards with {@code ly = 0} the walking level of the ground floor (the floor block itself is at
 * {@code ly = -1}). A design is drawn as if its front faced north; {@link BuildingCanvas} turns it and every
 * directional block state to {@link #facing}.
 *
 * <p><b>Ground.</b> Before a design draws, the placer has levelled the plot: masonry foundation from the terrain up to
 * {@code ly = -1} under the whole footprint, and air from {@code ly = 0} up to {@link BuildingType#height} blocks.
 * {@link #terrain(int, int)} is the planned natural ground (walking level of the bare terrain) in the local frame,
 * for designs that step with the slope (root cellars dug into a bank, a cellar door on the low side).
 *
 * @param type        building type
 * @param variant     size variant (index into the type's sizes)
 * @param minX        world X of the footprint's west edge
 * @param minZ        world Z of the footprint's north edge
 * @param facing      direction the front faces (towards the street)
 * @param groundY     world Y of {@code ly = 0}
 * @param seed        seed of this building (stable for the world)
 * @param palette     the settlement's materials
 * @param settlementSize number of buildings in the settlement (3..50)
 * @param waterSide   local side that touches water ('L' lx = 0, 'R' lx = width-1, 'B' back, 0 none): mills, tanneries
 * @param terrainLocal planned natural ground, {@code width * depth} values row-major by lz then lx (local frame)
 */
public record BuildingSite(BuildingType type, int variant, int minX, int minZ, Direction facing, int groundY, long seed,
                           Palette palette, int settlementSize, char waterSide, short[] terrainLocal) {
    /** Footprint width along the front (local x extent). */
    public int width() {
        return type.width(variant);
    }

    /** Footprint depth away from the street (local z extent). */
    public int depth() {
        return type.depth(variant);
    }

    /** World X extent of the footprint. */
    public int sizeX() {
        return facing.getAxis() == Direction.Axis.Z ? width() : depth();
    }

    /** World Z extent of the footprint. */
    public int sizeZ() {
        return facing.getAxis() == Direction.Axis.Z ? depth() : width();
    }

    /** Planned natural ground (walking level) at local (lx, lz), relative to {@link #groundY}. */
    public int terrain(int lx, int lz) {
        int w = width();
        lx = Math.max(0, Math.min(w - 1, lx));
        lz = Math.max(0, Math.min(depth() - 1, lz));
        return terrainLocal[lz * w + lx] - groundY;
    }

    /** World X of local (lx, lz). */
    public int worldX(int lx, int lz) {
        return switch (facing) {
            case SOUTH -> minX + (width() - 1 - lx);
            case EAST -> minX + (depth() - 1 - lz);
            case WEST -> minX + lz;
            default -> minX + lx;
        };
    }

    /** World Z of local (lx, lz). */
    public int worldZ(int lx, int lz) {
        return switch (facing) {
            case SOUTH -> minZ + (depth() - 1 - lz);
            case EAST -> minZ + lx;
            case WEST -> minZ + (width() - 1 - lx);
            default -> minZ + lz;
        };
    }
}
