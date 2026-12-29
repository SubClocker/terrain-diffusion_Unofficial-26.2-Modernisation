package com.github.xandergos.terraindiffusionmc.mixin;

import net.minecraft.server.TickTask;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** What was handed to the server, without the tick it came in. */
@Mixin(TickTask.class)
public interface TickTaskAccessor {
    @Accessor("runnable")
    Runnable terrainDiffusionMc$runnable();
}
