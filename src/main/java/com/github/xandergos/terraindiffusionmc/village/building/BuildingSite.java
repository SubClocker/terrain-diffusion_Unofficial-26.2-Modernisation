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
 * <p><b>Ground.</b> {@link BuildingCatalogue#place} first levels the building's part of the plot: foundation from the
 * terrain up to {@code ly = -1} under the footprint, and air above. The garden rows behind it stay on the natural ground.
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
 * @param terrainLocal planned natural ground, {@code width * plotDepth} values row-major by lz then lx (local frame)
 * @param garden      rows of garden behind the building ({@code lz} from {@link #depth} on) that belong to the plot; the
 *                    design draws them on the natural ground (0 up to {@link BuildingType#gardenMax})
 * @param joinLeft    the neighbour at {@code lx = -1} touches this plot: the wall stands on the footprint's edge, blank
 * @param joinRight   the same on the side of {@code lx = width}
 * @param wealth      0 poor, 1 common, 2 rich, -1 from the seed; changes materials and fittings, never walls, doors, floors or stairs
 * @param repair      0 falling down, 1 neglected, 2 kept, 3 just done up, -1 from the seed; the same promise
 * @param side        corner houses: the side along the second street, 'L' at lx = 0, 'R' at lx = width-1; passage houses: the side the lane runs on; 0 none
 * @param joinBack    corner houses: a neighbour touches the back
 * @param light       lights for ships: height of the lantern's floor above the tower's floor (tall on flat shores, low on cliffs), 0 from the
 *                    seed; plus 100 times one more than the day mark (0..8) where that is not to follow from the place, plus 1000 for an iron frame on legs (see {@link LightPlan})
 * @param floors      storeys wanted, ground floor included, 0 from the seed; the design takes the nearest it can; for a harbour light the blocks from the water up to its deck, 0 as 1
 * @param arcade      houses on a square: the first rows of the ground floor are a covered walk behind piers, open to joined neighbours
 */
public record BuildingSite(BuildingType type, int variant, int minX, int minZ, Direction facing, int groundY, long seed,
                           Palette palette, int settlementSize, char waterSide, short[] terrainLocal,
                           int garden, boolean joinLeft, boolean joinRight, int wealth, int repair, int light, char side, boolean joinBack, int floors, boolean arcade) {
    /** A building that carries no light. */
    public BuildingSite(BuildingType type, int variant, int minX, int minZ, Direction facing, int groundY, long seed,
                        Palette palette, int settlementSize, char waterSide, short[] terrainLocal,
                        int garden, boolean joinLeft, boolean joinRight, int wealth, int repair) {
        this(type, variant, minX, minZ, facing, groundY, seed, palette, settlementSize, waterSide, terrainLocal, garden, joinLeft, joinRight, wealth, repair, 0, (char) 0, false, 0, false);
    }

    /** A building whose wealth and repair follow from its seed. */
    public BuildingSite(BuildingType type, int variant, int minX, int minZ, Direction facing, int groundY, long seed,
                        Palette palette, int settlementSize, char waterSide, short[] terrainLocal,
                        int garden, boolean joinLeft, boolean joinRight) {
        this(type, variant, minX, minZ, facing, groundY, seed, palette, settlementSize, waterSide, terrainLocal, garden, joinLeft, joinRight, -1, -1);
    }

    /** The same plot and building in another state. */
    public BuildingSite with(int wealth, int repair) {
        return new BuildingSite(type, variant, minX, minZ, facing, groundY, seed, palette, settlementSize, waterSide, terrainLocal, garden, joinLeft, joinRight, wealth, repair, light, side, joinBack, floors, arcade);
    }

    /** The same with the lantern at a given height. */
    public BuildingSite light(int height) {
        return new BuildingSite(type, variant, minX, minZ, facing, groundY, seed, palette, settlementSize, waterSide, terrainLocal, garden, joinLeft, joinRight, wealth, repair, height, side, joinBack, floors, arcade);
    }

    /** The same with a second street, or a lane through it, on a side: 'L' or 'R'. */
    public BuildingSite side(char side) {
        return new BuildingSite(type, variant, minX, minZ, facing, groundY, seed, palette, settlementSize, waterSide, terrainLocal, garden, joinLeft, joinRight, wealth, repair, light, side, joinBack, floors, arcade);
    }

    /** The same with a neighbour against its back. */
    public BuildingSite joinBack(boolean joined) {
        return new BuildingSite(type, variant, minX, minZ, facing, groundY, seed, palette, settlementSize, waterSide, terrainLocal, garden, joinLeft, joinRight, wealth, repair, light, side, joined, floors, arcade);
    }

    /** The same with a wanted number of storeys, 0 as the seed has it. */
    public BuildingSite floors(int floors) {
        return new BuildingSite(type, variant, minX, minZ, facing, groundY, seed, palette, settlementSize, waterSide, terrainLocal, garden, joinLeft, joinRight, wealth, repair, light, side, joinBack, floors, arcade);
    }

    /** The same with a covered walk along its front. */
    public BuildingSite arcade(boolean arcade) {
        return new BuildingSite(type, variant, minX, minZ, facing, groundY, seed, palette, settlementSize, waterSide, terrainLocal, garden, joinLeft, joinRight, wealth, repair, light, side, joinBack, floors, arcade);
    }

    /** A free-standing building without a garden of its own. */
    public BuildingSite(BuildingType type, int variant, int minX, int minZ, Direction facing, int groundY, long seed,
                        Palette palette, int settlementSize, char waterSide, short[] terrainLocal) {
        this(type, variant, minX, minZ, facing, groundY, seed, palette, settlementSize, waterSide, terrainLocal, 0, false, false);
    }

    /** Footprint width along the front (local x extent). */
    public int width() {
        return type.width(variant);
    }

    /** Depth of the building away from the street (local z extent of the levelled ground). */
    public int depth() {
        return type.depth(variant);
    }

    /** Depth of the whole plot: the building and its garden. */
    public int plotDepth() {
        return type.depth(variant) + garden;
    }

    /** World X extent of the plot. */
    public int sizeX() {
        return facing.getAxis() == Direction.Axis.Z ? width() : plotDepth();
    }

    /** World Z extent of the plot. */
    public int sizeZ() {
        return facing.getAxis() == Direction.Axis.Z ? plotDepth() : width();
    }

    /** Planned natural ground (walking level) at local (lx, lz), relative to {@link #groundY}. */
    public int terrain(int lx, int lz) {
        int w = width();
        lx = Math.max(0, Math.min(w - 1, lx));
        lz = Math.max(0, Math.min(terrainLocal.length / w - 1, lz));
        return terrainLocal[lz * w + lx] - groundY;
    }

    /** World X of local (lx, lz). */
    public int worldX(int lx, int lz) {
        return switch (facing) {
            case SOUTH -> minX + (width() - 1 - lx);
            case EAST -> minX + (plotDepth() - 1 - lz);
            case WEST -> minX + lz;
            default -> minX + lx;
        };
    }

    /** World Z of local (lx, lz). */
    public int worldZ(int lx, int lz) {
        return switch (facing) {
            case SOUTH -> minZ + (plotDepth() - 1 - lz);
            case EAST -> minZ + lx;
            case WEST -> minZ + (width() - 1 - lx);
            default -> minZ + lz;
        };
    }
}
