package com.github.xandergos.terraindiffusionmc.client.smooth;

import com.github.xandergos.terraindiffusionmc.client.foliage.GroundSurface;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothCells;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothRules;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothTerrain;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3f;

/** Puts the short grass on the smooth ground. */
final class SmoothSurface implements GroundSurface {
    /** How far below a block that is not there the ground is looked for. */
    private static final int DOWN = 2;

    private static SmoothTop top(BlockGetter level, BlockPos pos) {
        SmoothSections s;
        if (SmoothTerrain.mode() == SmoothTerrain.Mode.OFF || !(level instanceof BlockAndTintGetter l) || (s = SmoothSections.of(l)) == null) {
            return null;
        }
        SmoothTop top = SmoothTop.OF_THREAD.get();
        return top.read(s, pos.getX(), pos.getY(), pos.getZ()) ? top : null;
    }

    @Override
    public float height(BlockGetter level, BlockPos pos, float x, float z) {
        SmoothTop t = top(level, pos);
        if (t != null) {
            return t.height(x, z);
        }
        SmoothSections s = SmoothTerrain.mode() != SmoothTerrain.Mode.OFF && level instanceof BlockAndTintGetter l ? SmoothSections.of(l) : null;
        if (s == null || full(s, pos, 0)) {
            return 1;
        }
        // beside the foot of a tree the ground may lie lower
        for (int down = 1; down <= DOWN; down++) {
            if (full(s, pos, down)) {
                t = SmoothTop.OF_THREAD.get();
                return (t.read(s, pos.getX(), pos.getY() - down, pos.getZ()) ? t.height(x, z) : 1) - down;
            }
        }
        return 1 - DOWN;
    }

    private static boolean full(SmoothSections s, BlockPos pos, int down) {
        BlockState b = s.state(pos.getX(), pos.getY() - down, pos.getZ());
        return b == null || (SmoothRules.bits(b) & SmoothCells.SOLID) != 0;
    }

    @Override
    public void normal(BlockGetter level, BlockPos pos, float x, float z, Vector3f out) {
        SmoothTop t = top(level, pos);
        if (t == null) {
            out.set(0, 1, 0);
        } else {
            out.set(t.over(x, z, 3), t.over(x, z, 4), t.over(x, z, 5));
            if (out.lengthSquared() < 1e-6f) {
                out.set(0, 1, 0);
            }
            out.normalize();
        }
    }

    @Override
    public boolean continues(BlockGetter level, BlockPos pos, BlockPos.MutableBlockPos scratch, Direction side) {
        if (BLOCK_TOP.continues(level, pos, scratch, side)) {
            return true;
        }
        // a step down is a slope
        SmoothTop t = top(level, pos);
        return t != null && (SmoothRules.bits(level.getBlockState(scratch.setWithOffset(pos, side).move(0, -1, 0))) & SmoothCells.GROUND) != 0;
    }

    @Override
    public boolean carries(BlockGetter level, BlockPos pos, float x, float z) {
        SmoothTop t = top(level, pos);
        return t == null || t.carries(x, z);
    }

    @Override
    public boolean grown(BlockGetter level, BlockPos pos) {
        SmoothTop t = top(level, pos);
        return t == null || GroundPatches.grown(pos.getX(), pos.getY(), pos.getZ(),
                (t.corner[0][7] + t.corner[1][7] + t.corner[2][7] + t.corner[3][7]) / 4000f);
    }

    @Override
    public boolean light(BlockAndTintGetter level, BlockPos pos, float[] block, float[] sky, float[] shade) {
        SmoothTop t = top(level, pos);
        if (t == null) {
            return false;
        }
        SmoothSections s = SmoothSections.of(level);
        for (int i = 0; i < 4; i++) {
            int l = s.light(level, pos.getX() + (i & 1), pos.getY() + 1, pos.getZ() + (i >> 1));
            block[i] = LightCoordsUtil.smoothBlock(l);
            sky[i] = LightCoordsUtil.smoothSky(l);
            shade[i] = SmoothFaces.shade(t.corner[i][6]);
        }
        return true;
    }
}
