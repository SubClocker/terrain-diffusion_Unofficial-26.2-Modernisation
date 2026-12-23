package cubicproof.cubes.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import cubicproof.cubes.Cubes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Level.class)
public abstract class LevelCubesMixin {
    /** The game's own question "is this place there?" now means the cube, not only the column. */
    @ModifyReturnValue(method = "isLoaded", at = @At("RETURN"))
    private boolean cubicproof$cubeToo(boolean there, BlockPos p) {
        if (!there) return false;
        Cubes c = Cubes.of((Level) (Object) this);
        return c == null || c.isLoaded(p);
    }
}
