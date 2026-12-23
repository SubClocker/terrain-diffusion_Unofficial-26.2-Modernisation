package cubicproof.cubes.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import cubicproof.cubes.Cubes;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** What came due in a cube that does not tick waits until it does. */
@Mixin(ServerLevel.class)
public abstract class ServerLevelCubesMixin {
    @Shadow
    private void tickBlock(BlockPos p, Block b) {
    }

    @Shadow
    private void tickFluid(BlockPos p, Fluid f) {
    }

    @Inject(method = "tickBlock", at = @At("HEAD"), cancellable = true)
    private void cubicproof$block(BlockPos p, Block b, CallbackInfo ci) {
        Cubes c = Cubes.of((ServerLevel) (Object) this);
        if (c == null || c.ticks(p, FullChunkStatus.BLOCK_TICKING)) return;
        c.park(p, () -> tickBlock(p, b));
        ci.cancel();
    }

    @Inject(method = "tickFluid", at = @At("HEAD"), cancellable = true)
    private void cubicproof$fluid(BlockPos p, Fluid f, CallbackInfo ci) {
        Cubes c = Cubes.of((ServerLevel) (Object) this);
        if (c == null || c.ticks(p, FullChunkStatus.BLOCK_TICKING)) return;
        c.park(p, () -> tickFluid(p, f));
        ci.cancel();
    }

    @ModifyReturnValue(method = "isPositionEntityTicking", at = @At("RETURN"))
    private boolean cubicproof$entities(boolean ticks, BlockPos p) {
        Cubes c = Cubes.of((ServerLevel) (Object) this);
        return ticks && (c == null || c.ticks(p, FullChunkStatus.ENTITY_TICKING));
    }

    @Inject(method = "tickNonPassenger", at = @At("HEAD"), cancellable = true)
    private void cubicproof$entity(Entity e, CallbackInfo ci) {
        Cubes c = Cubes.of((ServerLevel) (Object) this);
        if (c == null || e instanceof Player || c.ticks(e.blockPosition(), FullChunkStatus.ENTITY_TICKING)) return;
        c.frozen();
        ci.cancel();
    }
}
