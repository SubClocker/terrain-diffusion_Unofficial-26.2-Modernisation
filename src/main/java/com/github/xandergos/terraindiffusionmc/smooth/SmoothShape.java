package com.github.xandergos.terraindiffusionmc.smooth;

import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The smooth ground around a box, handed to the game as one more thing to bump into. Moving a box along an axis
 * is answered by the surface itself. For all else it is the blocks it belongs to.
 */
public final class SmoothShape extends VoxelShape {
    private final SurfaceCollider ground;
    private final SurfaceStore store;
    private final AABB box;

    /** @param box what was asked about; the shape is empty if the surface does not pass through it */
    public SmoothShape(SurfaceCollider ground, SurfaceStore store, AABB box) {
        super(BitSetDiscreteVoxelShape.withFilledBounds(1, 1, 1, 0, 0, 0, 1, 1, 1));
        this.ground = ground;
        this.store = store;
        this.box = box;
    }

    public SurfaceCollider ground() {
        return ground;
    }

    /** See {@link SurfaceCollider#rise}. */
    public double rise(AABB b, double dx, double dz, double most) {
        return ground.rise(store, b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ, dx, dz, most);
    }

    public boolean meets(AABB b) {
        return ground.meets(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
    }

    @Override
    public boolean isEmpty() {
        return !meets(box);
    }

    @Override
    public double collide(Direction.Axis axis, AABB b, double by) {
        double got = ground.slide(axis.ordinal(), b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ, by);
        if (axis == Direction.Axis.Y && by < 0) {
            store.sunk = Math.max(store.sunk, ground.sunk());
        }
        return got;
    }

    @Override
    public DoubleList getCoords(Direction.Axis axis) {
        double[] c = {Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY};
        ground.blocks((x, y, z) -> {
            int v = axis.choose(x, y, z);
            c[0] = Math.min(c[0], v);
            c[1] = Math.max(c[1], v + 1);
        });
        return DoubleArrayList.wrap(c);
    }

    @Override
    public void forAllBoxes(Shapes.DoubleLineConsumer to) {
        ground.blocks((x, y, z) -> to.consume(x, y, z, x + 1, y + 1, z + 1));
    }
}
