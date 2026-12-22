package com.github.xandergos.terraindiffusionmc.mixin.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothClip;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothLevel;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothTerrain;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothWalk;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceStore;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Mixin;

/** Looks and shots follow the smooth ground. */
@Mixin(Level.class)
public abstract class LevelClipSmoothMixin implements LevelAccessor {
    @Override
    public BlockHitResult clip(ClipContext c) {
        SurfaceStore store = terrainDiffusion$clips(c);
        if (store == null || !SmoothWalk.near(store, new AABB(c.getFrom(), c.getTo()))) {
            return LevelAccessor.super.clip(c);
        }
        BlockHitResult ground = SmoothClip.ground(store, c.getFrom(), c.getTo());
        BlockHitResult rest = LevelAccessor.super.clip(new SmoothClip.Rest(c, store, ((ClipContextAccessor) c).terrainDiffusion$block() == ClipContext.Block.OUTLINE));
        return ground != null && (rest.getType() == HitResult.Type.MISS
                || ground.getLocation().distanceToSqr(c.getFrom()) < rest.getLocation().distanceToSqr(c.getFrom())) ? ground : rest;
    }

    private SurfaceStore terrainDiffusion$clips(ClipContext c) {
        if (SmoothTerrain.mode() == SmoothTerrain.Mode.OFF || c instanceof SmoothClip.Rest) {
            return null;
        }
        ClipContextAccessor of = (ClipContextAccessor) c;
        return switch (of.terrainDiffusion$block()) {
            // what is aimed at is what is seen, also where the ground is only drawn
            case OUTLINE -> ((SmoothLevel) this).terrainDiffusion$surface();
            case VISUAL -> isClientSide() ? ((SmoothLevel) this).terrainDiffusion$surface() : SmoothWalk.of(this, SmoothWalk.who(of.terrainDiffusion$context()));
            case COLLIDER -> SmoothWalk.of(this, SmoothWalk.who(of.terrainDiffusion$context()));
            default -> null;
        };
    }
}
