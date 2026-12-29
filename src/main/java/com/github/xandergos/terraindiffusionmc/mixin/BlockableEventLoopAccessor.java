package com.github.xandergos.terraindiffusionmc.mixin;

import net.minecraft.util.thread.BlockableEventLoop;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Queue;

/** The tasks handed to a thread that it has not run yet. */
@Mixin(BlockableEventLoop.class)
public interface BlockableEventLoopAccessor {
    @Accessor("pendingRunnables")
    Queue<? extends Runnable> terrainDiffusionMc$waiting();
}
