package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Under regional weather the clouds drift with the wind where the player is, instead of always
 * westward. Verified against 26.2: {@code public void render(int, CloudStatus, float, int, Vec3,
 * long, float)}, which reads the cloud layer at {@code camera.x + (gameTime % (width * 400) +
 * partialTick) * 0.03}: the game time and the partial tick are forced to 0, and the camera is moved
 * against the vanilla cloud layer's drift (FINAL_ATMOSPHERE §3.4, {@code CLOUD_VANILLA}), interpolated
 * with this frame's partial tick so the clouds glide at frame rate instead of stepping every tick.
 */
@Mixin(CloudRenderer.class)
public abstract class CloudRendererMixin {
    @ModifyVariable(method = "render", at = @At("HEAD"), argsOnly = true)
    private Vec3 terrainDiffusion$windDrift(Vec3 camera) {
        if (!ClientWeather.active()) return camera;
        float pt = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
        // the cloud layer is read at camera + offset: moving it with the wind moves the offset against it
        return camera.add(-ClientWeather.cloudOffset(ClientWeather.CLOUD_VANILLA, pt, 0), 0,
                -ClientWeather.cloudOffset(ClientWeather.CLOUD_VANILLA, pt, 1));
    }

    @ModifyVariable(method = "render", at = @At("HEAD"), argsOnly = true)
    private long terrainDiffusion$noFixedDrift(long gameTime) {
        return ClientWeather.active() ? 0L : gameTime;
    }

    /** The last float argument, the partial tick: vanilla's own 0.03-block sawtooth between ticks goes with the fixed drift. */
    @ModifyVariable(method = "render", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private float terrainDiffusion$noTickSawtooth(float partialTick) {
        return ClientWeather.active() ? 0f : partialTick;
    }
}
