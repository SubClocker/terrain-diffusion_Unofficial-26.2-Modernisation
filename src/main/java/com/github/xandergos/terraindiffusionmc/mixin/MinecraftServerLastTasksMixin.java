package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.world.LastTasks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Queue;

/** No task handed to the server is left waiting for ever when it stops: see {@link LastTasks}. */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerLastTasksMixin {
    @Shadow
    protected abstract void doRunTask(TickTask task);

    @Unique
    @SuppressWarnings("unchecked")
    private Queue<TickTask> terrainDiffusionMc$waiting() {
        return (Queue<TickTask>) (Queue<?>) ((BlockableEventLoopAccessor) this).terrainDiffusionMc$waiting();
    }

    @Unique
    private static Runnable terrainDiffusionMc$inner(TickTask task) {
        return ((TickTaskAccessor) (Object) task).terrainDiffusionMc$runnable();
    }

    /** The world is as in any tick still, and nobody has been told that the server stops. */
    @Inject(method = "runServer", at = @At(value = "FIELD", target = "Lnet/minecraft/server/MinecraftServer;stopped:Z", opcode = Opcodes.PUTFIELD))
    private void terrainDiffusionMc$beforeStopping(CallbackInfo ci) {
        LastTasks.run(terrainDiffusionMc$waiting(), MinecraftServerLastTasksMixin::terrainDiffusionMc$inner, this::doRunTask);
    }

    /** Handed over by a thread that still saw the server running. */
    @Inject(method = "stopServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;saveAllChunks(ZZZ)Z"))
    private void terrainDiffusionMc$beforeTheLastSaving(CallbackInfo ci) {
        LastTasks.run(terrainDiffusionMc$waiting(), MinecraftServerLastTasksMixin::terrainDiffusionMc$inner, this::doRunTask);
    }

    /** The levels are closed, or the saving broke off: only for whoever may be waiting; what nobody waits for is left, as the game leaves it. */
    @Inject(method = "runServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;onServerExit()V"))
    private void terrainDiffusionMc$atTheEnd(CallbackInfo ci) {
        LastTasks.runAwaited(terrainDiffusionMc$waiting(), MinecraftServerLastTasksMixin::terrainDiffusionMc$inner, this::doRunTask);
    }
}
