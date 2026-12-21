package com.github.xandergos.terraindiffusionmc.client.shader;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;

import java.nio.file.Path;

/**
 * Which sun the shader pack in use gets with the climate sun ("Shader sun &amp; shadows",
 * {@link com.github.xandergos.terraindiffusionmc.weather.sun.ShaderSunMode}). Touched only when Iris is installed
 * (from the Iris mixins, or through {@link com.github.xandergos.terraindiffusionmc.client.sun.ClientSky}).
 * Read every frame, so a change of the setting or of the pack takes effect at once.
 */
public final class ShaderSun {
    private ShaderSun() {
    }

    private static String checkedPack;
    private static boolean checkedReadsRealSun;

    /** Whether the pack's own sun convention is used for this frame. */
    public static boolean packSun() {
        boolean inUse = IrisApi.getInstance().isShaderPackInUse();
        return ClientSettings.shaderSun().packSun(inUse, inUse && readsRealSun());
    }

    /**
     * Whether the pack in use lights from sunPosition / shadowLightPosition: the mod's own pack and patched Photon,
     * told by the marker the installer writes into them ({@link ShaderPackInstaller#readsRealSun}); checked once per
     * pack name.
     */
    private static boolean readsRealSun() {
        String name = Iris.getCurrentPackName();
        if (name == null) return false;
        if (!name.equals(checkedPack)) {
            Path dir = Iris.getShaderpacksDirectory();
            checkedReadsRealSun = dir != null && ShaderPackInstaller.readsRealSun(dir.resolve(name));
            checkedPack = name;
        }
        return checkedReadsRealSun;
    }

    /** The sunPathRotation of the pack in use (0 without one): Iris tilts the vanilla sky's bodies by it. */
    public static float sunPathRotation() {
        WorldRenderingPipeline p = Iris.getPipelineManager().getPipelineNullable();
        return p == null ? 0f : p.getSunPathRotation();
    }
}
