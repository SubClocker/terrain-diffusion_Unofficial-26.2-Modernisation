package com.github.xandergos.terraindiffusionmc.client.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothLevel;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothTerrain;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothWalk;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceStore;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceView;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** What is drawn on single blocks besides themselves, on the smooth ground: the outline of the one aimed at, and cracks. */
public final class SmoothOutline {
    private SmoothOutline() {
    }

    private static @Nullable SurfaceStore store(Level level) {
        return SmoothTerrain.mode() == SmoothTerrain.Mode.OFF ? null : ((SmoothLevel) level).terrainDiffusion$surface();
    }

    /** The outline of a block where it is drawn now. */
    public static VoxelShape outline(Level level, BlockState state, BlockPos pos, VoxelShape shape) {
        SurfaceStore store = store(level);
        if (store == null) {
            return shape;
        }
        if (SmoothWalk.shaped(store, state, pos)) {
            return new Moved(corners(store, pos));
        }
        Vec3 by = SmoothWalk.carried(store, level, state, pos);
        return by == Vec3.ZERO ? shape : shape.move(by.x, by.y, by.z);
    }

    /** What a shadow falls on: the block below as it is drawn now. */
    public static VoxelShape shadow(Level level, BlockState state, BlockPos pos, VoxelShape shape) {
        SurfaceStore store = store(level);
        return store != null && SmoothWalk.shaped(store, state, pos) ? new Moved(corners(store, pos)) : shape;
    }

    /** The model of a block that is being broken, moved as the block itself. */
    public static void crack(Level level, BlockState state, BlockPos pos, List<BlockStateModelPart> parts) {
        SurfaceStore store = store(level);
        if (store == null) {
            return;
        }
        float[] c = null;
        Vec3 by = Vec3.ZERO;
        if (SmoothWalk.shaped(store, state, pos)) {
            c = corners(store, pos);
        } else if ((by = SmoothWalk.carried(store, level, state, pos)) == Vec3.ZERO) {
            return;
        }
        float[] corners = c;
        Vec3 move = by;
        parts.replaceAll(p -> new Part(p, corners, move));
    }

    /** The eight corners of a block, by x + 2 y + 4 z, from its lowest corner. */
    private static float[] corners(SurfaceStore store, BlockPos pos) {
        float[] c = new float[24];
        for (int i = 0; i < 8; i++) {
            int x = i & 1, y = i >> 1 & 1, z = i >> 2, move = store.corner(pos.getX() + x, pos.getY() + y, pos.getZ() + z);
            c[3 * i] = x + SurfaceView.moveX(move);
            c[3 * i + 1] = y + SurfaceView.moveY(move);
            c[3 * i + 2] = z + SurfaceView.moveZ(move);
        }
        return c;
    }

    /** A cube with moved corners, for drawing its edges; for all else it is the cube. */
    public static final class Moved extends VoxelShape {
        private final float[] c;

        Moved(float[] c) {
            super(BitSetDiscreteVoxelShape.withFilledBounds(1, 1, 1, 0, 0, 0, 1, 1, 1));
            this.c = c;
        }

        /** A coordinate (0 to 2) of a corner, by x + 2 y + 4 z. */
        public float at(int corner, int axis) {
            return c[3 * corner + axis];
        }

        @Override
        public DoubleList getCoords(Direction.Axis axis) {
            return DoubleArrayList.wrap(new double[]{0, 1});
        }

        @Override
        public void forAllEdges(Shapes.DoubleLineConsumer to) {
            for (int i = 0; i < 8; i++) {
                for (int bit = 1; bit < 8; bit <<= 1) {
                    if ((i & bit) == 0) {
                        int a = 3 * i, b = 3 * (i | bit);
                        to.consume(c[a], c[a + 1], c[a + 2], c[b], c[b + 1], c[b + 2]);
                    }
                }
            }
        }
    }

    private record Part(BlockStateModelPart from, float @Nullable [] corners, Vec3 by) implements BlockStateModelPart {
        @Override
        public List<BakedQuad> getQuads(@Nullable Direction side) {
            List<BakedQuad> all = from.getQuads(side), moved = new ArrayList<>(all.size());
            for (BakedQuad q : all) {
                moved.add(new BakedQuad(move(q.position0()), move(q.position1()), move(q.position2()), move(q.position3()),
                        q.packedUV0(), q.packedUV1(), q.packedUV2(), q.packedUV3(), q.direction(), q.materialInfo()));
            }
            return moved;
        }

        private Vector3fc move(Vector3fc p) {
            if (corners == null) {
                return new Vector3f(p.x() + (float) by.x, p.y() + (float) by.y, p.z() + (float) by.z);
            }
            float x = Math.clamp(p.x(), 0f, 1f), y = Math.clamp(p.y(), 0f, 1f), z = Math.clamp(p.z(), 0f, 1f);
            Vector3f to = new Vector3f();
            for (int i = 0; i < 8; i++) {
                float w = ((i & 1) == 0 ? 1 - x : x) * ((i & 2) == 0 ? 1 - y : y) * ((i & 4) == 0 ? 1 - z : z);
                to.add(corners[3 * i] * w, corners[3 * i + 1] * w, corners[3 * i + 2] * w);
            }
            return to;
        }

        @Override
        public boolean useAmbientOcclusion() {
            return from.useAmbientOcclusion();
        }

        @Override
        public Material.Baked particleMaterial() {
            return from.particleMaterial();
        }

        @Override
        public int materialFlags() {
            return from.materialFlags();
        }
    }
}
