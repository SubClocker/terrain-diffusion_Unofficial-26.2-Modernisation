package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.weather.BuriedClouds;
import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Under regional weather the clouds drift with the wind where the player is, instead of always
 * westward. Verified against 26.2: {@code public void render(int, CloudStatus, float, int, Vec3,
 * long, float)}, which reads the cloud layer at {@code camera.x + (gameTime % (width * 400) +
 * partialTick) * 0.03}: the game time and the partial tick are forced to 0, and the camera is moved
 * against the vanilla cloud layer's drift (FINAL_ATMOSPHERE §3.4, {@code CLOUD_VANILLA}), interpolated
 * with this frame's partial tick so the clouds glide at frame rate instead of stepping every tick.
 *
 * <p>And no clouds inside the ground ({@link BuriedClouds}), in every world: around {@code buildMesh}, which the game calls when the
 * camera or the layer has moved on by a cell. Sodium 0.9.2 puts a {@code buildMesh} of its own in its place, which reads the same cells.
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

    @Shadow
    private CloudRenderer.TextureData texture;
    @Shadow
    private int prevCellX;
    @Shadow
    private int prevCellZ;
    @Unique
    private final BuriedClouds terrainDiffusion$buried = new BuriedClouds();

    /** The camera handed over here may be moved against the wind; the one of the game is where it stands in the world. */
    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/CloudRenderer;buildMesh(Lnet/minecraft/client/renderer/CloudRenderer$RelativeCameraPos;Ljava/nio/ByteBuffer;IIZI)V"))
    private void terrainDiffusion$leaveOutBuried(int colour, CloudStatus status, float bottom, int chunks, Vec3 camera, long gameTime, float partialTick, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;
        Vec3 eye = mc.gameRenderer.mainCamera().position();
        // (chunks as seen, and cells of cloud)
        int radius = (chunks * 16 + BuriedClouds.CELL - 1) / BuriedClouds.CELL, far = (mc.options.getEffectiveRenderDistance() + 1) * 16 / BuriedClouds.CELL;
        boolean dark = level.getBrightness(LightLayer.SKY, BlockPos.containing(eye)) == 0;
        terrainDiffusion$buried.empty(texture.cells(), texture.width(), texture.height(), prevCellX, prevCellZ, eye.x, eye.z, bottom, radius, Math.min(far, radius), dark, BuriedClouds.loaded(level));
    }

    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/CloudRenderer;buildMesh(Lnet/minecraft/client/renderer/CloudRenderer$RelativeCameraPos;Ljava/nio/ByteBuffer;IIZI)V", shift = At.Shift.AFTER))
    private void terrainDiffusion$putBuriedBack(int colour, CloudStatus status, float bottom, int chunks, Vec3 camera, long gameTime, float partialTick, CallbackInfo ci) {
        if (texture != null) terrainDiffusion$buried.giveBack(texture.cells());
    }
}
