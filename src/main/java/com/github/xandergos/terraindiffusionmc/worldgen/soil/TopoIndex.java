package com.github.xandergos.terraindiffusionmc.worldgen.soil;

import com.github.xandergos.terraindiffusionmc.pipeline.FloraGrid;
import com.github.xandergos.terraindiffusionmc.weather.sun.SunField;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

/**
 * Site indices of a column for the soils, the plants and the ground decorations, from the terrain tiles only:
 *
 * <ul>
 *   <li>Topographic wetness index TWI = ln(a / tan&beta;) (Beven and Kirkby 1979), worked out on the 30 m ground
 *   with the multiple flow directions of Quinn et al. (1991) ({@code pipeline.TopoIndices}) and kept in the
 *   tile's {@link FloraGrid}.</li>
 *   <li>Heat load index of McCune and Keon (2002, J. Veg. Sci. 13: 603-606), their equation 1 (potential annual
 *   direct incident radiation, MJ cm<sup>-2</sup> yr<sup>-1</sup>, from latitude, slope and aspect) with the aspect
 *   folded about the north-east / south-west axis, so south-west faces are warmest ({@link #heatLoad}), as the
 *   paper (and spatialEco's {@code hli}) do for heat load; folded about north-west / south-east in the
 *   southern hemisphere.</li>
 * </ul>
 *
 * <p>World north is -Z. The latitude is the climate sun's effective latitude ({@link SunField#phiWorld}), the true
 * one on a planet.
 */
public final class TopoIndex {
    private TopoIndex() {
    }

    /** TWI where no index is known (a hillslope's typical value at 30 m). */
    public static final float TWI_DEFAULT = 6f;

    /**
     * McCune and Keon (2002) equation 1, heat load (aspect folded about 225 deg, or 315 deg south of the
     * equator), on the arithmetic scale.
     *
     * @param latDeg   latitude (deg, signed)
     * @param slopeRad slope angle
     * @param aspect   aspect (radians clockwise from north, the direction the slope faces)
     */
    public static float heatLoad(double latDeg, double slopeRad, double aspect) {
        double l = Math.toRadians(Math.min(89.0, Math.abs(latDeg)));
        double fold = latDeg >= 0 ? 1.25 * Math.PI : 1.75 * Math.PI;
        double a = Math.abs(Math.PI - Math.abs(aspect - fold));
        double cl = Math.cos(l), sl = Math.sin(l), cs = Math.cos(slopeRad), ss = Math.sin(slopeRad);
        return (float) Math.exp(-1.467 + 1.582 * cl * cs - 1.5 * Math.cos(a) * ss * sl - 0.262 * sl * ss
                + 0.607 * Math.sin(a) * ss);
    }

    /** Heat load of level ground at the latitude (the reference the plants are fitted to). */
    public static float heatLoadFlat(double latDeg) {
        return heatLoad(latDeg, 0.0, 0.0);
    }

    /**
     * ln(heat load / heat load of level ground) for a surface with gradient (dz/dx, dz/dz) (rise over run, world
     * axes): 0 on the level, about -0.4 on a 30 deg pole-facing slope and +0.3 on an equator-facing one at 45 deg.
     */
    public static float heatLoadLog(double latDeg, float gx, float gz, double xM, double zM) {
        double s = Math.sqrt(gx * gx + gz * gz);
        if (s < 1e-4) return 0f;
        // facing (downslope) direction: east = -gx, north = +gz (north is -Z), unless a planet runs the other way
        double north = gz * northSign(zM);
        double aspect = Math.atan2(-gx, north);
        if (aspect < 0) aspect += 2 * Math.PI;
        return (float) Math.log(heatLoad(latDeg, Math.atan(s), aspect) / heatLoadFlat(latDeg));
    }

    /** +1 where north (the way latitude grows) is -Z, -1 where it is +Z. */
    static double northSign(double zM) {
        double a = WorldPlanet.latitudeAtMetres(zM - 500.0), b = WorldPlanet.latitudeAtMetres(zM + 500.0);
        if (Double.isNaN(a) || Double.isNaN(b) || a == b) return 1.0;
        return a > b ? 1.0 : -1.0;
    }

    /** The latitude (deg) of world metres (x, z) for the heat load: the world's own effective latitude. */
    public static double latitude(double xM, double zM) {
        double p = SunField.phiWorld(xM, zM);
        return Double.isNaN(p) ? 45.0 : p;
    }

    /** TWI of column (x, z) (bilinear on the tile's grid), {@link #TWI_DEFAULT} when unknown. */
    public static float twi(int x, int z) {
        return SoilInputs.grid(FloraGrid.TWI, x, z, TWI_DEFAULT);
    }

    /**
     * ln(heat load / level ground) of column (x, z), the slope taken across about 30 m of the tile's ground (one
     * model pixel), so the index belongs to the hillside rather than to a single block.
     */
    public static float heatLoadLog(int x, int z) {
        double res = SoilInputs.metresPerBlock();
        int h = Math.max(1, (int) Math.round(15.0 / res));
        float e = SoilInputs.heightM(x + h, z), w = SoilInputs.heightM(x - h, z);
        float s = SoilInputs.heightM(x, z + h), n = SoilInputs.heightM(x, z - h);
        if (Float.isNaN(e) || Float.isNaN(w) || Float.isNaN(s) || Float.isNaN(n)) return 0f;
        float gx = (float) ((e - w) / (2 * h * res)), gz = (float) ((s - n) / (2 * h * res));
        double xM = x * res, zM = z * res;
        return heatLoadLog(latitude(xM, zM), gx, gz, xM, zM);
    }
}
