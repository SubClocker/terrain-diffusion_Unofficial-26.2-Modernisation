package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.weather.WeatherRuntime;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalSample;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalView;

/**
 * The physical weather's snow ({@code weather.physics=physical}: an energy balance on four height bands of each grid cell)
 * behind {@link SnowSource}: its water equivalent between the bands around the height, at a settled pack's density.
 * Its melt is not published yet, so none is given.
 */
final class PhysicalSnow implements SnowSource {
    /** Density (kg/m3) of a settled pack, as the point diagnosis takes it. */
    private static final float DENSITY = 250f;

    @Override
    public boolean at(double xM, double zM, double altitudeM, Snow out) {
        out.clear();
        RegionalView v = WeatherRuntime.regional();
        if (v.source() > 2 || !v.covers(xM, zM)) return false;
        RegionalSample r = new RegionalSample();
        v.sample(xM, zM, r);
        float below = Float.NaN, above = Float.NaN, zb = Float.NEGATIVE_INFINITY, za = Float.POSITIVE_INFINITY;
        for (int k = 0; k < r.sweMm.length; k++) {
            float z = r.bandHeightM[k], w = r.sweMm[k];
            if (!Float.isFinite(z) || !Float.isFinite(w)) continue;
            if (z <= altitudeM && z > zb) {
                zb = z;
                below = w;
            }
            if (z >= altitudeM && z < za) {
                za = z;
                above = w;
            }
        }
        if (Float.isNaN(below) && Float.isNaN(above)) return false;
        out.sweMm = Float.isNaN(below) ? above : Float.isNaN(above) || za <= zb ? below
                : below + (above - below) * (float) ((altitudeM - zb) / (za - zb));
        out.depthM = out.sweMm / DENSITY;
        out.cover = Math.min(1f, out.sweMm / 10f);
        return true;
    }
}
