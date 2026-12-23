package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** What a line of sight or of flight looks for. */
@Mixin(ClipContext.class)
public interface ClipContextAccessor {
    @Accessor("block")
    ClipContext.Block terrainDiffusion$block();

    @Accessor("fluid")
    ClipContext.Fluid terrainDiffusion$fluid();

    @Accessor("collisionContext")
    CollisionContext terrainDiffusion$context();
}
