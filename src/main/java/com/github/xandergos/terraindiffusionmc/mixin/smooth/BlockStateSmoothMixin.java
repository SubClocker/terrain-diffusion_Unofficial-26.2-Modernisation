package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothState;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Room on each block state for what the smooth ground knows of it. */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockStateSmoothMixin implements SmoothState {
    @Unique
    private int terrainDiffusion$smooth;

    @Override
    public int terrainDiffusion$smooth() {
        return terrainDiffusion$smooth;
    }

    @Override
    public void terrainDiffusion$smooth(int known) {
        terrainDiffusion$smooth = known;
    }
}
