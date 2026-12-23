package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.LevelCells;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothLevel;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceStore;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/** The smooth surface kept with each level. */
@Mixin(Level.class)
public abstract class LevelSmoothMixin implements SmoothLevel {
    @Shadow
    @Final
    private Thread thread;

    @Unique
    private final LevelCells terrainDiffusion$cells = new LevelCells((Level) (Object) this);

    @Override
    public @Nullable SurfaceStore terrainDiffusion$surface() {
        return Thread.currentThread() == thread ? terrainDiffusion$cells.store() : null;
    }

    @Override
    public LevelCells terrainDiffusion$cells() {
        return terrainDiffusion$cells;
    }
}
