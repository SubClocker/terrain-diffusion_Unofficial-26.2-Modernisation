package com.github.xandergos.terraindiffusionmc.mixin.iris;

import com.github.xandergos.terraindiffusionmc.client.curve.WorldCurvature;
import com.github.xandergos.terraindiffusionmc.client.shader.WeatherShaderBridge;
import net.irisshaders.iris.gl.state.FogMode;
import net.irisshaders.iris.gl.uniform.DynamicUniformHolder;
import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.uniforms.CommonUniforms;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Gives every program of a shader pack the regional weather's uniforms (see
 * {@link WeatherShaderBridge}). Iris adds a uniform only to programs that declare it.
 */
@Mixin(value = CommonUniforms.class, remap = false)
public abstract class IrisUniformsMixin {
    @Inject(method = "addDynamicUniforms", at = @At("TAIL"), remap = false)
    private static void terrainDiffusion$weatherUniforms(DynamicUniformHolder uniforms, FogMode fogMode, CallbackInfo ci) {
        UniformUpdateFrequency f = UniformUpdateFrequency.PER_FRAME;
        uniforms.uniform3f(f, "uWorldOrigin", () -> WeatherShaderBridge.worldOrigin(SystemTimeUniforms.COUNTER.getAsInt()))
                .uniform2f(f, "uWeatherGridOriginXZ", () -> WeatherShaderBridge.gridOrigin(SystemTimeUniforms.COUNTER.getAsInt()))
                .uniform1f(f, "uWeatherGridWorldSize", WeatherShaderBridge::gridWorldSize)
                .uniform2f(f, "uWeatherFarOriginXZ", () -> WeatherShaderBridge.farOrigin(SystemTimeUniforms.COUNTER.getAsInt()))
                .uniform1f(f, "uWeatherFarWorldSize", WeatherShaderBridge::farWorldSize)
                .uniform1f(f, "uWorldScaleMetersPerBlock", WeatherShaderBridge::metresPerBlock)
                .uniform1f(f, "uWaveMetresPerBlock", WeatherShaderBridge::waveMetresPerBlock)
                .uniform1f(f, "uCloudBaseAltitudeY", WeatherShaderBridge::baseAltitudeY)
                .uniform1f(f, "uCloudTopAltitudeY", WeatherShaderBridge::topAltitudeY)
                .uniform1f(f, "uSeaLevelY", WeatherShaderBridge::seaLevelY)
                .uniform1f(f, "uDhRenderDistanceBlocks", WeatherShaderBridge::renderDistance)
                .uniform2f(f, "uWindVector", WeatherShaderBridge::windVector)
                .uniform1f(f, "uWindGust", WeatherShaderBridge::windGust)
                .uniform3f(f, "uLightningFlashPos", () -> WeatherShaderBridge.flashPosition(SystemTimeUniforms.COUNTER.getAsInt()))
                .uniform1f(f, "uLightningFlashIntensity", WeatherShaderBridge::flashIntensity)
                .uniform1f(f, "uLightningCount", WeatherShaderBridge::lightningCount)
                .uniform1f(f, "uLightningAmbient", WeatherShaderBridge::lightningAmbient)
                .uniform1f(f, "uWeatherActive", WeatherShaderBridge::weatherActive)
                .uniform4f(f, "uWeatherHere", WeatherShaderBridge::here)
                .uniform2f(f, "uGroundWater", WeatherShaderBridge::groundWater)
                .uniform2f(f, "uCloudDriftXZ", WeatherShaderBridge::cloudDrift)
                .uniform2f(f, "uCloudDriftVel", WeatherShaderBridge::cloudDriftVelocity)
                .uniform2f(f, "uCloudDriftMidXZ", WeatherShaderBridge::cloudDriftMid)
                .uniform2f(f, "uCloudDriftHighXZ", WeatherShaderBridge::cloudDriftHigh)
                .uniform4f(f, "uCloudDriftVelMH", WeatherShaderBridge::cloudDriftVelocityMH)
                .uniform2f(f, "uCloudDriftStep", () -> WeatherShaderBridge.cloudDriftStep(SystemTimeUniforms.COUNTER.getAsInt()))
                .uniform4f(f, "uCloudDriftStepMH", () -> WeatherShaderBridge.cloudDriftStepMH(SystemTimeUniforms.COUNTER.getAsInt()))
                .uniform1f(f, "uCloudSkyBreak", () -> WeatherShaderBridge.cloudSkyBreak(SystemTimeUniforms.COUNTER.getAsInt()))
                .uniform4f(f, "uCloudTurnLow", () -> WeatherShaderBridge.patternTurn(SystemTimeUniforms.COUNTER.getAsInt(), WeatherShaderBridge.TURN_LOW))
                .uniform4f(f, "uCloudTurnMid", () -> WeatherShaderBridge.patternTurn(SystemTimeUniforms.COUNTER.getAsInt(), WeatherShaderBridge.TURN_MID))
                .uniform4f(f, "uCloudTurnHigh", () -> WeatherShaderBridge.patternTurn(SystemTimeUniforms.COUNTER.getAsInt(), WeatherShaderBridge.TURN_HIGH))
                .uniform4f(f, "uCloudTurnMidShear", () -> WeatherShaderBridge.patternTurn(SystemTimeUniforms.COUNTER.getAsInt(), WeatherShaderBridge.TURN_MID_SHEAR))
                .uniform4f(f, "uCloudTurnHighShear", () -> WeatherShaderBridge.patternTurn(SystemTimeUniforms.COUNTER.getAsInt(), WeatherShaderBridge.TURN_HIGH_SHEAR))
                .uniform4f(f, "uAirTurn", () -> WeatherShaderBridge.patternTurn(SystemTimeUniforms.COUNTER.getAsInt(), WeatherShaderBridge.TURN_AIR))
                .uniform1f(f, "uCloudMixedM", WeatherShaderBridge::mixedMetres)
                .uniform2f(f, "uAirDriftXZ", WeatherShaderBridge::airDrift)
                .uniform2f(f, "uDew", WeatherShaderBridge::dew)
                .uniform2f(f, "uWorldCurve", WorldCurvature::forPack)
                .uniform4f(f, "uGroundFogBox", () -> WeatherShaderBridge.groundFogBox(SystemTimeUniforms.COUNTER.getAsInt()))
                .uniform2f(f, "uWindOffsetXZ", WeatherShaderBridge::windOffset)
                .uniform1f(f, "uWindPhase", WeatherShaderBridge::windPhase)
                .uniform2f(f, "uCloudUpperWind", WeatherShaderBridge::cloudUpperWind)
                .uniform2f(f, "uCloudMidWind", WeatherShaderBridge::cloudMidWind)
                .uniform4f(f, "uCloudAir", WeatherShaderBridge::cloudAir)
                .uniform4f(f, "uSkyContext", WeatherShaderBridge::skyContext)
                .uniform4f(f, "uCloudQuality", WeatherShaderBridge::cloudQuality)
                .uniform4f(f, "uCloudOptions", WeatherShaderBridge::cloudOptions)
                .uniform4f(f, "uTempGrade", WeatherShaderBridge::tempGrade)
                .uniform4f(f, "uPrecipSlant", WeatherShaderBridge::precipSlant)
                .uniform4f(f, "uSeaStateBox", () -> WeatherShaderBridge.seaStateBox(SystemTimeUniforms.COUNTER.getAsInt()))
                .uniform4f(f, "uWaveSets", WeatherShaderBridge::waveSets)
                .uniform4f(f, "uWaveCtl", WeatherShaderBridge::waveCtl)
                .uniform4f(f, "uWaveAnchor", WeatherShaderBridge::waveAnchor)
                .uniform4f(f, "uWaveNoise", WeatherShaderBridge::waveNoise)
                .uniform4f(f, "uWaveNoise2", WeatherShaderBridge::waveNoise2)
                .uniform4f(f, "uRiverBox", WeatherShaderBridge::riverBox)
                .uniform4f(f, "uWakeBox", WeatherShaderBridge::wakeBox)
                .uniform3f(f, "uWaterTint", com.github.xandergos.terraindiffusionmc.client.surf.SurfManager::waterTint);
        com.github.xandergos.terraindiffusionmc.client.far.FarIris.uniforms(uniforms);
    }
}
