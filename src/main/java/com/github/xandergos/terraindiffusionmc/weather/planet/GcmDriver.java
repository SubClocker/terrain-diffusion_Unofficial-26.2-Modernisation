package com.github.xandergos.terraindiffusionmc.weather.planet;

import com.github.xandergos.terraindiffusionmc.weather.WeatherRuntime;
import com.github.xandergos.terraindiffusionmc.weather.core.Driver;
import com.github.xandergos.terraindiffusionmc.weather.core.DriverSample;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

/**
 * The synoptic driver of a planet world while its GCM runs (WP2 S2.6 hybrid bridge): the free-air winds at 850, 500
 * and 250 hPa, the system translation, the large-scale vertical velocity and the pressure anomaly come from the GCM;
 * everything else (stability, tropopause, humidity targets) from the driver it wraps. Off a planet, or before the GCM
 * has published, the wrapped driver answers alone. Unlike the stub, the answer depends on the GCM's current state, not
 * on (x, z, t) alone.
 *
 * <p>Axes as {@link DriverSample} is read by the regional view: u east, v along world +z (south).
 */
final class GcmDriver implements Driver {
    /** Air density at 500 hPa (standard atmosphere), for w = -omega / (rho g). */
    private static final double RHO500 = 0.69;
    final Driver base;

    GcmDriver(Driver base) {
        this.base = base;
    }

    static void install() {
        Driver d = WeatherRuntime.driver();
        if (!(d instanceof GcmDriver)) WeatherRuntime.setDriver(new GcmDriver(d));
    }

    static void uninstall() {
        if (WeatherRuntime.driver() instanceof GcmDriver g) WeatherRuntime.setDriver(g.base);
    }

    @Override
    public void sample(double xM, double zM, double tSec, double doy, DriverSample o) {
        base.sample(xM, zM, tSec, doy, o);
        if (Double.isNaN(WorldPlanet.latitudeAtMetres(zM))) return;
        GcmView v = GcmService.view();
        if (v == null) return;
        double[] w8 = v.wind(xM, zM, 850), w5 = v.wind(xM, zM, 500), w2 = v.wind(xM, zM, 250);
        o.u850 = (float) w8[0];
        o.v850 = (float) -w8[1];
        o.u500 = (float) w5[0];
        o.v500 = (float) -w5[1];
        o.u250 = (float) w2[0];
        o.v250 = (float) -w2[1];
        double sp = Math.hypot(o.u850, o.v850), cap = sp > 15 ? 15 / sp : 1;
        o.steerU = (float) (o.u850 * cap);
        o.steerV = (float) (o.v850 * cap);
        o.wLsMs = (float) (-v.omega500(xM, zM) / (RHO500 * SpeedyPhysics.GG));
        o.pAnomHpa = (float) (v.surface(xM, zM)[0] - 1013.25);
    }

    @Override
    public void setForcing(int kind, double tStartSec, double tEndSec) {
        base.setForcing(kind, tStartSec, tEndSec);
    }

    @Override
    public long epoch() {
        return base.epoch();
    }
}
