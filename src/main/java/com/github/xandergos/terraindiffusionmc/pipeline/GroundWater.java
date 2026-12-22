package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;

/**
 * How deep the water table lies under a place, for the biomes that need wet ground ({@link BiomeClassifier}): bogs,
 * fens, marshes, swamps, wet meadows and wet tundra stand where the climate's water cannot drain away.
 *
 * <h2>Regional water table</h2>
 * Haitjema and Mitchell-Bruker (2005, Ground Water 43, 781-786) tell ground whose water table follows the surface
 * from ground whose water table lies deep by one ratio,
 * <pre>   lambda = R L^2 / (8 T d)   </pre>
 * with R the recharge, L the distance between the drains, T the transmissivity of the ground and d the largest rise
 * of the land between them: lambda is the height the recharge would mound the water table to, over the height of the
 * land. At lambda = 1 and more the ground is waterlogged up to its rises; below, the water table is a subdued copy of
 * the land (Toth 1963) and only what lies near the drained base is wet:
 * <pre>   depth = max(0, height above the base) (1 - lambda)   </pre>
 * Here L is the landform window ({@link LandformMetrics#R_LARGE}, 1.95 km), d and the base come from the relief in it
 * (standard deviation s: a sine of the same s rises 2.83 s and has its hollows 1.41 s below its mean), and R is the
 * surplus of rain over evapotranspiration that also feeds the rivers ({@link HydroNetwork#runoff}, Budyko's curve in
 * Fu's form).
 *
 * <h2>Transmissivity</h2>
 * {@link #T0} = 2e-3 m2/s was set on the real Earth (420 random 30 m windows of Copernicus DEM with ERA5 climate against
 * ESA WorldCover's wetlands, see the wiki page Biome-Selection): wet ground then covers 7-9 % of the land, some 14 % of
 * the Arctic, 9 % of the boreal zone and 4 % of the subtropics. It is scaled by
 * <ul>
 *   <li>frost: Fan, Li and Miguez-Macho (2013, Science 339, 940-943) shrink the depth over which the ground conducts
 *   water with the January temperature, 1 above -5 degC to 0.17 at -14 degC and below: frozen ground drains poorly, so the
 *   tundra and the northern taiga are wet under little rain;</li>
 *   <li>the rock: karst limestone and sandstone conduct more, clays and massive granite less (the order of Gleeson et
 *   al. 2014, Geophys. Res. Lett. 41; their contrasts of decades are damped, since the soil mantle conducts too);</li>
 *   <li>till: ground the last ice covered is less permeable and its drainage young and deranged (Halsey et al. 1997;
 *   the great northern peatlands lie within the ice sheets' limits).</li>
 * </ul>
 *
 * <h2>What the wet ground evaporates</h2>
 * Ground wet to the surface evaporates at the potential rate E, not at the lower rate the budget of ordinary ground has.
 * Where rain P falls short of E, a wetland lives off the surplus of the drier ground round it, so it can cover at most the
 * share {@code f = R / (R + E - P)} of the land, its lowest part ({@link #lowest}): under half where P is three quarters
 * of E, a tenth where it is half.
 *
 * <h2>Catchment water and rivers</h2>
 * Valley floors and footslopes also gather the water of the slopes above: TOPMODEL (Beven and Kirkby 1979) saturates
 * the ground where {@code R a / tan(beta)} exceeds its transmissivity, with {@code ln(a / tan(beta))} the wetness index
 * of {@link TopoIndices}. A river or lake is a drain at its water level: the water table between drains stands at most
 * {@code R d (L - d) / (2 T)} above it at the distance d (Dupuit), so a plain a river has cut a deep channel into is dry
 * beside it, and ground at the river's own level is wet.
 */
public final class GroundWater {
    private GroundWater() {
    }

    /** Distance between drains (m): the width of the landform window. */
    static final float L = (2 * LandformMetrics.R_LARGE + 1) * 30f;
    /** Transmissivity (m2/s) of ordinary unfrozen ground. */
    static final float T0 = 2e-3f;
    /** Rise of the land over the standard deviation of its height, and depth of its hollows under its mean over the same. */
    private static final float RISE = 2.83f, BASE = 1.41f;
    /** mm a year in m/s. */
    private static final float MM_YEAR = 1f / 3.156e10f;
    /** Least relief (m) counted: the ground's own hummocks. */
    private static final float RELIEF_MIN = 0.2f;

    /** Water surplus (mm/yr): rain less evapotranspiration. */
    static float surplus(float t, float p) {
        return HydroNetwork.runoff(t, p);
    }

    /** Potential evapotranspiration (mm/yr), as the rivers use it. */
    static float pet(float t) {
        return HydroNetwork.pet(t);
    }

    /** Transmissivity (m2/s) under a coldest-month mean temperature (degC), a rock and a share of glacial till (0..1). */
    static float transmissivity(float tCold, BiomeClassifier.Province rock, float till) {
        float frost = tCold > -5f ? 1f : tCold > -14f ? 1.075f + 0.075f * tCold : Math.max(0.05f, 0.17f + 0.005f * tCold);
        // the unfrozen season's active layer still drains: never under 0.3 of the unfrozen ground
        frost = Math.max(0.3f, frost);
        float k = switch (rock) {
            case LIMESTONE -> 2.5f;
            case SANDSTONE -> 1.8f;
            case VOLCANIC -> 1.5f;
            case GRANITE -> 0.8f;
            case SOFT_SEDIMENT -> 0.7f;
            default -> 1f;
        };
        return T0 * frost * k * (1f - 0.4f * till);
    }

    /** The water-table ratio lambda of Haitjema and Mitchell-Bruker for a surplus (mm/yr) and a relief (m, std). */
    static float ratio(float surplus, float transmissivity, float relief) {
        return surplus * MM_YEAR * L * L / (8f * transmissivity * RISE * Math.max(RELIEF_MIN, relief));
    }

    /** Depth (m) of the regional water table at a height {@code tpi} (m) over the mean of its surroundings. */
    static float depth(float ratio, float tpi, float relief) {
        return Math.max(0f, tpi + BASE * Math.max(RELIEF_MIN, relief)) * Math.max(0f, 1f - ratio);
    }

    /**
     * The greatest height over the mean of the surroundings, in standard deviations of the relief, at which the surplus
     * (mm/yr) can keep up with what ground wet to the surface evaporates more than the rain brings ({@code gap}, mm/yr):
     * the lowest {@code R / (R + gap)} of the land, for heights spread as a logistic curve. Infinite without a gap.
     */
    static float lowest(float surplus, float gap) {
        if (gap <= 0f) return Float.POSITIVE_INFINITY;
        return surplus <= 0f ? Float.NEGATIVE_INFINITY : 0.551f * (float) Math.log(surplus / gap);
    }

    /** TOPMODEL's saturation: R a / (T tan(beta)) for a wetness index ln(a / tan(beta)); 1 and more: saturated. */
    static float convergence(float surplus, float transmissivity, float twi) {
        return Float.isNaN(twi) ? 0f : surplus * MM_YEAR * (float) Math.exp(twi) / transmissivity;
    }

    /** Height (m) the surplus holds the water table above a drain at a distance {@code d} (m) from it (Dupuit). */
    static float mound(float surplus, float transmissivity, float d) {
        float x = Math.min(d, 0.5f * L);
        return surplus * MM_YEAR * x * (L - x) / (2f * transmissivity);
    }
}
