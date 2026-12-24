package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.weather.core.ConvCell;
import com.github.xandergos.terraindiffusionmc.weather.core.DriverSample;
import com.github.xandergos.terraindiffusionmc.weather.core.Driver;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalSample;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalView;
import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;

import java.util.List;

/**
 * Today's weather ({@link WeatherSim} over {@link WeatherModel}) as a {@link RegionalView}, source 3 (FINAL_ATMOSPHERE
 * §10.3), so {@code WeatherService.air()} and every new consumer work on today's physics until WP2's physical view lands.
 *
 * <p>Immutable: one instance per published sim step ({@link LegacyEngine}); it holds the step's immutable
 * {@link WeatherSim.Snapshot}, the model, the {@code /weather} override and the clock of its publication, so
 * {@link #sample} is a pure function of them and the position (any thread, never blocks).
 *
 * <p>How today's fields map onto the regional sample ({@link #fill}):
 * <ul>
 *   <li>Temperature: today's climate at the cell's mean ground plus the spell and the day-night swing (T2), the same
 *   lapse as {@code local()} up to 1.5 km for θ850; Γθ, the tropopause and the jet height from the driver (seasonal).</li>
 *   <li>Wind: today's regional wind (its squall push counted once) is the 10 m wind; the 850 hPa wind is it veered 30°
 *   and divided by 0.55 (V10/Vg over open land, §3.2); 500 and 250 hPa add the driver's seasonal thermal-wind shear.</li>
 *   <li>Rain 0..1 → 8·rain² mm/h (the inverse of §9.2's {@code rain = sqrt(P/8)}); cloud layers as today; no snowpack,
 *   no lake ice. The season is in today's sample (its temperature anomaly, rain and seasonal sea), not in the
 *   climate fields ({@code tClimC} stays the annual mean, {@code amplitudeK} 0).</li>
 * </ul>
 */
public final class LegacyRegionalView implements RegionalView {
    /** V10/V850 over open land and the backing of the surface wind (radians) used to infer V850 (§3.2). */
    static final double V10_RATIO = 0.55, BACKING = Math.toRadians(30);

    private final WeatherModel model;
    private final WeatherSim.Snapshot snapshot;   // may be null: the model alone
    private final long generation;
    private final double weatherTime;
    private final long clock;
    private final float day;
    private final WeatherService.CommandOverride override;

    LegacyRegionalView(WeatherModel model, WeatherSim.Snapshot snapshot, long generation, double weatherTime, long clock,
                       float day, WeatherService.CommandOverride override) {
        this.model = model;
        this.snapshot = snapshot;
        this.generation = generation;
        this.weatherTime = weatherTime;
        this.clock = clock;
        this.day = day;
        this.override = override;
    }

    @Override
    public int source() {
        return 3;
    }

    @Override
    public long generation() {
        return generation;
    }

    @Override
    public double weatherTime() {
        return weatherTime;
    }

    /** The overworld clock this view was published at. */
    public long clock() {
        return clock;
    }

    @Override
    public boolean covers(double xM, double zM) {
        return snapshot != null && snapshot.covers(xM, zM);
    }

    @Override
    public void sample(double xM, double zM, RegionalSample out) {
        WeatherModel.Sample s = snapshot == null ? null : snapshot.sample(xM, zM);
        if (s == null) s = model.sample(xM, zM, weatherTime, WeatherService.legacyClimate(), day,
                Season.doyContinuous(clock));
        long tick = (long) Math.floor(weatherTime * 20);
        s = override.apply(s, tick);
        float bl = snapshot == null ? Float.NaN : snapshot.blDepth(xM, zM);
        fill(s, xM, zM, weatherTime, clock, bl, generation, out);
        physics(xM, zM, out, override.active(tick));
    }

    /**
     * WP2 S3-S6: the physical sim's column over today's fill (layer winds, CAPE/CIN, cloud top, precipitation and its
     * type's energy areas, freezing level); the precipitation stays the {@code /weather} command's while one is in force.
     */
    public void physics(double xM, double zM, RegionalSample out, boolean overridden) {
        if (snapshot != null) snapshot.physics(xM, zM, out, overridden);
    }

    /** Today's raw weather at world metres (snapshot or model, the {@code /weather} override applied; no S1 column). */
    public WeatherModel.Sample rawSample(double xM, double zM) {
        WeatherModel.Sample s = snapshot == null ? null : snapshot.sample(xM, zM);
        if (s == null) s = model.sample(xM, zM, weatherTime, WeatherService.legacyClimate(), day, Season.doyContinuous(clock));
        return override.apply(s, (long) Math.floor(weatherTime * 20));
    }

    /** The sim's boundary-layer depth at world metres (m), NaN where the snapshot does not cover (what {@link #sample} uses). */
    public float blDepth(double xM, double zM) {
        return snapshot == null ? Float.NaN : snapshot.blDepth(xM, zM);
    }

    @Override
    public List<ConvCell> cells(double xM, double zM, double radiusM) {
        return List.of();   // today's storms are a field (thunder 0..1), not Lagrangian cells
    }

    /**
     * Today's weather sample at world metres (xM, zM) as a regional sample (source 3).
     *
     * @param blDepthM the sim's boundary-layer depth there (m), NaN to estimate it from the day-night swing
     */
    public static void fill(WeatherModel.Sample s, double xM, double zM, double tSec, long clock, float blDepthM,
                            long generation, RegionalSample out) {
        s = ColumnEngine.adjust(s, xM, zM);   // WP2 S1: the column's day-night part (idempotent)
        out.provenance = 0;
        out.fogTopM = Float.NaN;
        WeatherModel.Climate climate = WeatherService.legacyClimate();
        float p = climate.precipitation(xM, zM), tc = climate.temperature(xM, zM), elev = climate.elevation(xM, zM);
        float floor = WeatherService.legacySeaFloor(xM, zM);
        if (Float.isNaN(p)) p = 700f;
        if (Float.isNaN(tc)) tc = 10f;
        if (Float.isNaN(elev)) elev = 100f;
        boolean sea = !Float.isNaN(floor) && floor < 0f;
        double lapse = WeatherService.legacyLapse(p);   // K per m, as local()
        double spell = s.tempAnomaly() - s.diurnal();
        double t2 = tc + s.tempAnomaly(), mean = tc + spell;

        double doy = Season.doyContinuous(clock);
        Driver driver = WeatherRuntime.driver();
        DriverSample d = DRIVER_SCRATCH.get();
        driver.sample(xM, zM, tSec, doy, d);

        out.source = 3;
        out.generation = generation;
        out.groundM = elev;
        out.seaFraction = sea ? 1f : 0f;
        double t850 = tc + lapse * (1500.0 - elev) + spell;
        out.theta850K = (float) Thermo.theta(t850 + Thermo.T0, 850.0);
        // the free air's stability: the driver's climatological Γθ (one seasonal value for the region), moved by today's
        // weather: the sinking air of fair weather far from the systems is more stable (subsidence warms it aloft:
        // +1.5 K/km under a clear sky), while the warm, moist air lifted ahead of and around a system is brought towards
        // the moist adiabat at mid levels (-2.5 K/km where a warm-season middle layer stands, more with storms), where
        // altocumulus turns turreted (castellanus). An estimate from the legacy model's covers, not a column; the
        // physical driver (WP2) replaces it.
        float gClim = d.gammaThetaKPerKm > 0 ? d.gammaThetaKPerKm : 3.5f;
        float cloudy = Math.max(s.mid(), Math.max(s.cloud(), s.high()));
        double warmMoist = Math.max(0, Math.min(1, (t850 - 2.0) / 12.0)) * Math.max(0, Math.min(1, (s.humidity() - 0.5) / 0.3));
        double unstableAloft = Math.max(s.thunder(), warmMoist * Math.min(1f, 2.5f * s.mid()) * (1 - s.rain()));
        out.gammaThetaKPerKm = (float) Math.max(1.0, Math.min(8.0, gClim + 1.5 * (1 - cloudy) - 2.5 * unstableAloft));
        out.zTropM = d.zTropM;
        out.zJetM = d.zJetM;
        out.invBaseM = d.invBaseM;
        out.invDThetaK = d.invDThetaK;
        // the free air's humidity: where a middle layer stands, the humidity its cover implies (WeatherModel's
        // altocumulus is Sundqvist cover over 80 %: RH = 1 - 0.2 (1 - mid / 0.85)^2, saturated in a deck); without one,
        // under the critical 80 %, moister where low cloud and cirrus stand, dry (25 %) in clear sinking air
        double mid = s.mid();
        double rhf = mid > 0.01 ? 1.0 - 0.2 * Math.pow(Math.max(0.0, 1.0 - mid / 0.85), 2.0)
                : 0.25 + 0.55 * Math.max(0.8 * s.cloud(), 0.6 * s.high());
        out.rhFree = (float) Math.max(0.1, Math.min(0.97, rhf));

        // winds: today's regional wind is the 10 m wind; the free air above it carries the driver's seasonal shear
        double u10 = s.windU(), v10 = s.windV();
        // the surface wind backs from the free air's (friction against the Coriolis turn): anticlockwise in the north,
        // clockwise in the south of a planet, and less near the equator
        double hs = WeatherModel.hemisphere(com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeAtMetres(zM));
        double c = Math.cos(BACKING * hs), sn = Math.sin(BACKING * hs);
        double u850 = (u10 * c - v10 * sn) / V10_RATIO, v850 = (u10 * sn + v10 * c) / V10_RATIO;
        out.u10 = (float) u10;
        out.v10 = (float) v10;
        out.u850 = (float) u850;
        out.v850 = (float) v850;
        out.u500 = (float) (u850 + d.u500 - d.u850);
        out.v500 = (float) (v850 + d.v500 - d.v850);
        out.u250 = (float) (out.u500 + d.u250 - d.u500);
        out.v250 = (float) (out.v500 + d.v250 - d.v500);
        out.uBl = out.u850;
        out.vBl = out.v850;
        float z0 = sea ? 0.0002f : 0.03f;   // open land (grass); rough ground is the micro field's (G1: grass 1.4-1.5)
        out.z0M = z0;
        out.ustar = (float) (0.4 * Math.hypot(u10, v10) / Math.log(10.0 / z0));

        // the boundary layer and the surface: today's day-night swing stands in for the energy balance
        double swing = s.diurnal();
        double heat = Math.max(0, Math.min(1, swing / 3.0)), chill = Math.max(0, Math.min(1, -swing / 3.0));
        double bl = Float.isNaN(blDepthM) ? (swing >= 0 ? 500 + 900 * heat : 300 + 200 * (1 - chill)) : blDepthM;
        out.t2C = (float) t2;
        out.t2DailyMeanC = (float) mean;
        double pG = Thermo.pressure(Math.max(0, elev));
        out.q2 = (float) Thermo.qFromRh(s.humidity(), mean, pG);
        out.blDepthM = (float) bl;
        out.residualTopM = Float.NaN;
        out.surfaceInversionK = (float) (4 * chill * (1 - s.cloud()));
        out.tSkinC = (float) t2;
        out.sensibleWm2 = (float) (swing >= 0 ? 200 * heat * (1 - 0.7 * s.cloud()) : -30 * (1 - s.cloud()));
        out.latentWm2 = 0f;

        // cloud and precipitation
        double td = Thermo.dewPoint(mean, s.humidity());
        double base = elev + Math.max(150, Math.min(3500, Thermo.lclHeight(t2, td)));
        out.cloudLow = s.cloud();
        out.cloudMid = s.mid();
        out.cloudHigh = s.high();
        out.cloudBaseM = (float) base;
        out.cloudTopM = (float) (base + (s.rain() > 0.1f ? 2500 + 4000 * s.thunder() : 400 + 1100 * (1 - s.form())));
        out.capCloud = 0f;
        out.fog = 0f;
        out.precipMmH = 8f * s.rain() * s.rain();
        out.convectiveShare = s.thunder();
        out.accumClock = 72f;
        out.freezingLevelM = (float) (elev + t2 / 0.0065);
        out.warmNoseKm = 0f;
        out.coldLayerKm = 0f;
        out.thunder = s.thunder();
        out.capeJkg = 0f;
        out.cinJkg = 0f;
        out.form = s.form();
        out.streets = s.streets();
        out.openCells = s.open();
        out.waves = s.waves();
        out.lens = s.lens();
        out.anvil = 0f;
        for (int k = 0; k < 4; k++) {
            out.sweMm[k] = 0f;
            out.bandHeightM[k] = elev + 300f * k;
        }
        out.soilWetness = 0.5f;
        out.recentRainMm = 0f;
        out.lakeIceM = 0f;
        out.lakeSurfaceC = Float.NaN;
        // the seasons as the weather has them (WeatherModel.forcing, WeatherSim's sea surface)
        float ac = Seasons.climateAmplitude(climate.temperatureStd(xM, zM), tc, p, elev);
        final float tcF = tc, seaAir = SeaSurface.airSwing(ac);
        out.sstC = sea ? (float) com.github.xandergos.terraindiffusionmc.world.WorldPlanet.seasonal(dd -> SeaSurface.surface(dd, tcF, seaAir), doy, zM) : Float.NaN;
        out.tClimC = tc;
        out.amplitudeK = Math.min(30f, ac * Seasons.scale());
        out.coldestDoy = Seasons.coldestDoy(ac);
        // a planet's southern hemisphere: the coldest day half a year on; over 8S-8N the two hemispheres' seasons
        // blend, and as the shape is a cosine the blend is the nearer hemisphere's phase at amplitude |1 - 2 wS|
        double planetLat = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeAtMetres(zM);
        if (!Double.isNaN(planetLat) && Math.abs(planetLat) < 8) {
            double wS = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.southWeight(planetLat);
            out.amplitudeK = (float) (out.amplitudeK * Math.abs(1 - 2 * wS));
            if (wS > 0.5) out.coldestDoy = (float) ((out.coldestDoy + 182.5) % 365.0);
        } else if (planetLat < 0) out.coldestDoy = (float) ((out.coldestDoy + 182.5) % 365.0);
        out.maritime = sea ? 1f : 0.5f;
        out.phiEffDeg = (float) com.github.xandergos.terraindiffusionmc.weather.sun.SunField.phi(xM, zM);
        out.pAnnualMm = p;
        out.rhClim = (float) Math.max(0.3, Math.min(0.8, 0.30 + 0.5 * p / (p + 600)));
        out.frontDistKm = Float.NaN;
        out.frontType = 0;
        ColumnEngine.overlay(xM, zM, out);   // WP2 S1: boundary layer, SEB, fog, cloud base, tropopause
    }

    private static final ThreadLocal<DriverSample> DRIVER_SCRATCH = ThreadLocal.withInitial(DriverSample::new);
}
