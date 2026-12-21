package com.github.xandergos.terraindiffusionmc.weather.sun;

/**
 * Which sun a shader pack's sun, moon and shadow uniforms describe with the climate sun (client setting "Shader sun &amp;
 * shadows"). Day and night, sunrise and sunset come from the real local sun in every mode (sunAngle is the phase of
 * the local day, {@link com.github.xandergos.terraindiffusionmc.weather.core.SunModel#phaseAngleDeg}); the modes
 * differ in the <i>direction</i>:
 * <ul>
 *   <li>{@link #REAL}: sunPosition, moonPosition, shadowLightPosition and the shadow camera are the real directions on
 *   the sky tilted by the latitude ({@link CelestialFrame#computeAt}). Right for packs that light from those uniforms
 *   (the mod's own pack, patched Photon). A pack that draws its sun from sunAngle and its own sunPathRotation
 *   (Complementary) then shows a sun 7–45° away from where its shadows come from.</li>
 *   <li>{@link #PACK}: they are built the way Iris builds them for any world, from the pack's own sunPathRotation and
 *   the phase ({@link CelestialFrame#packSunDir}, {@link CelestialFrame#packShadowRotation}), so a pack's drawn sun,
 *   sky, light and shadows agree with each other on the pack's fixed path.</li>
 *   <li>{@link #AUTO}: {@link #REAL} for packs known to read the real direction, {@link #PACK} for any other.</li>
 * </ul>
 * Without a shader pack the vanilla sky always draws the real sun.
 */
public enum ShaderSunMode {
    AUTO("Auto"), REAL("Real sun"), PACK("Pack's sun");

    public final String label;

    ShaderSunMode(String label) {
        this.label = label;
    }

    /**
     * Whether the pack's own sun convention is used.
     *
     * @param packInUse        whether a shader pack draws the world
     * @param packReadsRealSun whether that pack is one known to light from sunPosition / shadowLightPosition
     */
    public boolean packSun(boolean packInUse, boolean packReadsRealSun) {
        if (!packInUse) return false;
        return switch (this) {
            case REAL -> false;
            case PACK -> true;
            case AUTO -> !packReadsRealSun;
        };
    }
}
