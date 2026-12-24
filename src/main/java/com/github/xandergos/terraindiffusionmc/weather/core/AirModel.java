package com.github.xandergos.terraindiffusionmc.weather.core;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * L6 point diagnosis (FINAL_ATMOSPHERE §3.2, §4.3, §5.7, §7.2): free-air and BL profiles, natural-terrain speed-up and
 * shelter, micro terms, gust intensity, precipitation type, sun and beam. The server ({@code WeatherService.air}) and the
 * client ({@code ClientWeather.air}) run the same code over their views. Pure, allocation-free, any thread.
 * Owner WP1: signatures frozen in B0, bodies are WP1's.
 *
 * <p><b>Wind</b> (§3.2, the summit fix of §8). The reference wind is the cell's boundary-layer wind (log law from V10 up
 * to the BL-top wind) below the BL lid and the free-air profile V_F(z) of {@link FreeAir#wind} above it, blended over
 * ±200 m around the lid; on stable nights a point below its surroundings (a canyon or valley floor) stays in the
 * decoupled air of its cold pool whatever its height. Above the lid the 10 m wind is {@code V_F·f_rough} (f_rough 0.8 at
 * 10 m, 1 from 100 m up). On that, ONE terrain speed-up {@code 1 + ΔS ≤ 1.8} (Jackson-Hunt from the block rings plus the
 * fine cells, ΔS_max 0.8, 0.3 for crests more than 3 km above the regional mean, ~1 km above the BL lid, or of hills
 * over ~1.5 km standing above the lid, nothing when the flow over the hill is blocked, Fr = U/(N·H_hill) &lt; 0.3, in
 * stratified air), and the shelter of the
 * natural horizons (floor 0.2 of the reference wind), with the along-axis part kept in valleys and canyons (channelling;
 * 0.45 at most on the floor of a slot canyon). There is no altitude factor and no 45 m/s clamp; the only cap is a counted
 * safety cap of 80 m/s. Micro-climate winds and convective outflow are added as vectors, once.
 *
 * <p><b>Gust intensity</b> I (pinned convention): {@code 1/ln(z/z0)} (×1.3 convective, ×0.6 stable nights, ÷(1 + ΔS)
 * over crests) in the BL, {@code 0.06 + 0.4·min(ΔS, 0.3)} above the lid (exposed crests 0.12-0.18), plus terrain
 * (enclosure 0.10, lee 0.15), nearby cells 0.12, gust fronts 0.25 and heavy precipitation 0.08; softly limited to
 * [0.04, 0.45]. Expected peak = |V|·(1 + 2.5·I).
 *
 * <p><b>Temperature</b> (§4.3). Inside the BL: the cell's T2 carried to the point's natural ground along a 6.5 K/km
 * surface lapse plus the night inversion; when the ground sticks out of the BL: the free air T(θ850, Γθ) at the ground
 * plus a departure of 0.3× the cell's surface departure (±2 K). Above the ground: the BL column (dry adiabat by day,
 * stable at night) toward the free air above the lid. Micro deltas on top.
 */
public final class AirModel {
    private AirModel() {}

    /** Above the BL: 10 m / 100 m ratio of the rough internal boundary layer of a summit (physics.md §4.1). */
    public static final double F_ROUGH = 0.8;
    /** Largest ΔS, below and above 3 km over the regional mean terrain; largest total crest factor 1 + ΔS. */
    public static final double DS_MAX_LOW = 0.8, DS_MAX_HIGH = 0.3, CREST_FACTOR_MAX = 1.8;
    /** How much of the free-air coupling a full cold pool takes away on a stable night. */
    public static final double POOL_DECOUPLING = 1.0;
    /** Shelter floor relative to the reference wind; the logged safety cap. */
    public static final double SHELTER_FLOOR = 0.2, SAFETY_CAP_MS = 80.0;
    /** Blend of BL and free air: ±200 m around the BL lid. */
    public static final double BL_BLEND_M = 200.0;
    /** Gust convention: expected 3 s peak = |V|·(1 + GUST_PEAK·I), I within [I_MIN, I_MAX]. */
    public static final double GUST_PEAK = 2.5, I_MIN = 0.04, I_MAX = 0.45;
    /** Most of the along-axis wind left on the floor of a slot canyon. */
    public static final double CANYON_ALONG_MIN = 0.45;
    /** Surface lapse along the ground inside the BL (K/m) and the dry adiabat (K/m). */
    static final double SURFACE_LAPSE = -0.0065, DRY_LAPSE = -0.0098;
    /** Bulk snow density for depth from SWE when the regional layer gives none (kg/m³). */
    static final double SNOW_DENSITY = 250.0;

    private static final AtomicLong CAPPED = new AtomicLong();

    /** How often the 80 m/s safety cap has acted since start (it should stay 0; logged by the server). */
    public static long cappedCount() {
        return CAPPED.get();
    }

    private static final class Scratch {
        final float[] uv = new float[2];
        final double[] irr = new double[2];
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    /**
     * Full diagnosis at a point.
     *
     * @param r          L3 sample at (xM, zM); never null (Stubs.REGIONAL outside coverage)
     * @param m          L5 sample at (xM, zM); never null (Stubs.neutral when no micro field)
     * @param t          block-scale natural terrain from the ring scan ({@link LocalWindKernel}); {@code t.valid} false if none
     * @param sun        the sun now at the point ({@link SunModel#at})
     * @param cells      convective cells within 20 km (RegionalView.cells), possibly empty
     * @param xM         world metres (block × mpb), +x east
     * @param zM         world metres, +z south
     * @param heightAslM height of the point above sea level, m
     * @param mpb        metres per block (block y outputs are {@code seaLevelY + height/mpb})
     * @param seaLevelY  block y of the sea surface
     * @param out        filled with every field except yearPhase, source and generation (set by the caller)
     */
    public static void diagnose(RegionalSample r, MicroSample m, PointTerrain t, SunState sun, List<ConvCell> cells,
                                double xM, double zM, double heightAslM, double mpb, int seaLevelY, AirOut out) {
        Scratch s = SCRATCH.get();
        boolean micro = m.source != 4;
        double zg = ground(r, m, t, Double.NaN);
        double zAboveRaw = heightAslM - zg;
        double zA = Math.max(0, zAboveRaw);
        double h = zg + zA;
        out.belowGround = zAboveRaw < -1.0;

        thermo(r, m, micro, zg, h, mpb, seaLevelY, out);
        clouds(r, m, micro, zg, h, mpb, seaLevelY, out);
        precip(r, cells, xM, zM, h, out);
        wind(r, m, micro, t, cells, xM, zM, zg, zA, mpb, out, s);
        surface(r, m, micro, zg, out);

        // the sun and the beam (the large-scale horizon from the rings or the fine cells)
        out.sunAltitudeDeg = (float) sun.altitudeDeg();
        out.sunAzimuthDeg = (float) sun.azimuthDeg();
        float[] hz = t.valid ? t.horizonDeg : micro ? m.horizonDeg : null;
        out.terrainShaded = sun.up() && hz != null && sun.altitudeDeg() < horizonAt(hz, sun.azimuthDeg());
        double low = Math.max(out.lowCloud, out.fog);
        SunModel.irradiance(sun, low, out.midCloud, out.highCloud, out.terrainShaded, s.irr);
        out.directBeam = (float) s.irr[0];
        out.diffuse = (float) s.irr[1];
    }

    /**
     * {@code airLite}: temperature, humidity, precipitation rate and type, and the ground's snow and water (mobs, crops,
     * BiomeMixin, snowDepthAt, iceAt). No ring scan, no cells; ≤ 10 µs. Wind, gust, cloud and sun fields of {@code out}
     * are left as they are.
     *
     * @param groundAslM natural ground at the point, m a.s.l.; NaN to use the micro or regional ground
     */
    public static void diagnoseLite(RegionalSample r, MicroSample m, SunState sun, double xM, double zM, double heightAslM,
                                    double groundAslM, double mpb, int seaLevelY, AirOut out) {
        boolean micro = m.source != 4;
        double zg = ground(r, m, null, groundAslM);
        double zAboveRaw = heightAslM - zg;
        double h = zg + Math.max(0, zAboveRaw);
        out.belowGround = zAboveRaw < -1.0;
        float cover = out.cloudCover, low = out.lowCloud, mid = out.midCloud, high = out.highCloud;
        thermo(r, m, micro, zg, h, mpb, seaLevelY, out);
        clouds(r, m, micro, zg, h, mpb, seaLevelY, out);       // for saturation inside cloud and fog
        out.cloudCover = cover;
        out.lowCloud = low;
        out.midCloud = mid;
        out.highCloud = high;
        precip(r, List.of(), xM, zM, h, out);
        surface(r, m, micro, zg, out);                         // snow depth, water kind and ice (snowDepthAt, iceAt)
    }

    /**
     * The reference wind at a point before the terrain acts (BL below the lid, free air above, no speed-up, no shelter,
     * no f_rough): the wind the ring scan is made for. {@code outUV} = {U, V} m/s.
     */
    public static void referenceWind(RegionalSample r, double groundAslM, double heightAslM, float[] outUV) {
        double zA = Math.max(0, heightAslM - groundAslM);
        double zw = Math.max(LocalWindKernel.Z_WIND_M, zA);
        double z0 = r.z0M > 0 ? r.z0M : 0.1;
        double blDepth = r.blDepthM > 1 ? r.blDepthM : 800;
        double zp = groundAslM + zw;
        double bu = blU(r, zw, z0, blDepth), bv = blV(r, zw, z0, blDepth);
        FreeAir.wind(r.u850, r.v850, r.u500, r.v500, r.u250, r.v250, zJet(r), zp, outUV);
        double w = smoothstep(r.groundM + blDepth - BL_BLEND_M, r.groundM + blDepth + BL_BLEND_M, zp);
        outUV[0] = (float) (bu + w * (outUV[0] - bu));
        outUV[1] = (float) (bv + w * (outUV[1] - bv));
    }

    // ------------------------------------------------------------------
    // Wind
    // ------------------------------------------------------------------

    private static void wind(RegionalSample r, MicroSample m, boolean micro, PointTerrain t, List<ConvCell> cells,
                             double xM, double zM, double zg, double zA, double mpb, AirOut out, Scratch s) {
        double canopy = 0;
        if (t.valid && !Float.isNaN(t.canopyTopY)) canopy = Math.max(0, (t.canopyTopY - t.groundY) * mpb);
        else if (micro && m.canopyM > 0) canopy = m.canopyM;
        double disp = 0.7 * canopy;
        double zw = Math.max(LocalWindKernel.Z_WIND_M, zA - disp);   // height of the wind above the displacement
        double zp = zg + disp + zw;                                    // and above sea level
        double z0 = micro && m.z0M > 0 ? m.z0M : r.z0M > 0 ? r.z0M : 0.1;
        double blDepth = r.blDepthM > 1 ? r.blDepthM : 800;
        double zbl = r.groundM + blDepth;

        double bu = blU(r, zw, z0, blDepth), bv = blV(r, zw, z0, blDepth);
        FreeAir.wind(r.u850, r.v850, r.u500, r.v500, r.u250, r.v250, zJet(r), zp, s.uv);
        double fu = s.uv[0], fv = s.uv[1];
        double fRough = F_ROUGH + (1 - F_ROUGH) * clamp01(Math.log(zw / LocalWindKernel.Z_WIND_M) / Math.log(10.0));
        double wFree = smoothstep(zbl - BL_BLEND_M, zbl + BL_BLEND_M, zp);
        // cold pools: on stable nights a point below its surroundings (a canyon or valley floor, a hollow) keeps the
        // decoupled air of its own hollow, whatever its height above the cell's mean ground and lid (§3.2 item 3, §6.2)
        wFree *= 1 - POOL_DECOUPLING * coldPool(r, t, m, micro);
        double refU = bu + wFree * (fu - bu), refV = bv + wFree * (fv - bv);
        double baseU = bu + wFree * (fu * fRough - bu), baseV = bv + wFree * (fv * fRough - bv);
        double baseSpeed = Math.hypot(baseU, baseV);

        // one terrain speed-up (Jackson-Hunt), limited for high isolated crests and blocked flow. Isolated high crests
        // keep ΔS ≤ 0.3 (§3.2 item 4): more than 3 km above the regional mean, or, also where the cell's mean ground is
        // itself high (a massif), standing above the BL lid in the stratified free air (from 250 m, fully from 1.25 km),
        // or a big hill (0.5-1.5 km along the wind) standing above the lid
        double crest = zg - r.groundM, aboveLid = zg - zbl;
        double bigHill = t.valid ? smoothstep(500, 1500, t.hillM) : 0;
        double high = Math.max(smoothstep(2500, 3500, crest),
                Math.max(smoothstep(250, 1250, aboveLid), bigHill * smoothstep(0, 500, aboveLid)));
        double dsMax = DS_MAX_LOW - (DS_MAX_LOW - DS_MAX_HIGH) * high;
        double ds = Math.max(0, (t.valid ? t.ringSpeedUpDS : 0) + (micro ? m.speedUpDS : 0));
        // the Froude number of the hill the speed-up is made from (its height along the wind), not the ring-mean TPI
        double hill = Math.max(10, Math.max(t.valid ? Math.max(t.hillM, t.tpiBlockM) : 0, micro ? m.tpiM : 0));
        double froude = baseSpeed / (bruntVaisala(r) * hill);
        // (blocking needs stratified air: a hill inside a convective BL by day is not blocked)
        double flowOver = clamp01((froude - 0.3) / 0.7);
        double mixed = smoothstep(20, 80, r.sensibleWm2) * (1 - wFree);
        ds = Math.min(Math.min(dsMax, CREST_FACTOR_MAX - 1), ds) * (flowOver + (1 - flowOver) * mixed);

        // shelter by the natural horizons; channelling along valleys and canyons
        double sUp = t.valid ? t.ringShelter : 1;
        if (micro) sUp = Math.min(sUp, m.shelter);
        double ax = 1, az = 0, wch = 0;
        float[] hz = null;
        if (t.valid) { ax = t.channelAxisX; az = t.channelAxisZ; wch = t.channelWeight; hz = t.horizonDeg; }
        if (micro && m.channelWeight > wch) { ax = m.channelAxisX; az = m.channelAxisZ; wch = m.channelWeight; hz = m.horizonDeg; }
        double tU, tV;
        if (wch > 0 && hz != null) {
            double side = sideHorizon(hz, ax, az);
            double sAlong = 1 - (1 - CANYON_ALONG_MIN) * smoothstep(20, 60, side);
            double sCross = LocalWindKernel.shelter(side);
            double va = baseU * ax + baseV * az, nx = -az, nz = ax, vn = baseU * nx + baseV * nz;
            double chU = sAlong * va * ax + sCross * vn * nx, chV = sAlong * va * az + sCross * vn * nz;
            tU = sUp * baseU + wch * (chU - sUp * baseU);
            tV = sUp * baseV + wch * (chV - sUp * baseV);
        } else {
            tU = sUp * baseU;
            tV = sUp * baseV;
        }
        double sEff = baseSpeed > 1e-6 ? Math.hypot(tU, tV) / baseSpeed : 1;
        tU *= 1 + ds;
        tV *= 1 + ds;
        double refSpeed = Math.hypot(refU, refV), tSpeed = Math.hypot(tU, tV);
        if (tSpeed < SHELTER_FLOOR * refSpeed) {   // the floor: 0.2 of the reference wind, in the terrain's direction
            if (tSpeed > 1e-6) { tU *= SHELTER_FLOOR * refSpeed / tSpeed; tV *= SHELTER_FLOOR * refSpeed / tSpeed; }
            else { tU = SHELTER_FLOOR * refU; tV = SHELTER_FLOOR * refV; }
            sEff = Math.max(sEff, baseSpeed > 1e-6 ? SHELTER_FLOOR * refSpeed / baseSpeed : 1);
        }
        if (micro) {
            tU = tU * m.gapFactor + m.du10;
            tV = tV * m.gapFactor + m.dv10;
        }

        // convective cells: outflow and gust fronts, counted once (here and in I)
        double cellsNear = clamp01(r.thunder), front = 0;
        for (int i = 0, n = cells.size(); i < n; i++) {
            ConvCell c = cells.get(i);
            double dx = xM - c.xM(), dz = zM - c.zM(), dist = Math.hypot(dx, dz);
            if (dist < 20_000) cellsNear = Math.max(cellsNear, c.phase());
            if (c.gustFrontRadiusM() <= 0 || c.gustFrontMs() <= 0) continue;
            double band = clamp01(1 - Math.abs(dist - c.gustFrontRadiusM()) / 2000.0);
            double inside = dist < c.gustFrontRadiusM() ? 0.5 * (dist / c.gustFrontRadiusM()) : 0;
            double g = c.gustFrontMs() * c.phase() * Math.max(band, inside);
            if (g > 0 && dist > 1) { tU += g * dx / dist; tV += g * dz / dist; }
            front = Math.max(front, band * c.phase());
        }

        double speed = Math.hypot(tU, tV);
        if (speed > SAFETY_CAP_MS) {
            CAPPED.incrementAndGet();
            tU *= SAFETY_CAP_MS / speed;
            tV *= SAFETY_CAP_MS / speed;
        }
        out.windU = (float) tU;
        out.windV = (float) tV;

        // gust intensity
        double stab = 1;
        if (r.sensibleWm2 > 0) stab = 1 + 0.3 * smoothstep(20, 80, r.sensibleWm2);
        else if (r.surfaceInversionK > 0) stab = 1 - 0.4 * smoothstep(0, 2, r.surfaceInversionK);
        double iBl = stab / Math.log(Math.max(1.5, zw / z0)) / (1 + ds);
        double iTop = 0.06 + 0.4 * Math.min(ds, DS_MAX_HIGH);   // exposed crests 0.12-0.18 (§3.2 item 7)
        double enclosure = hz == null ? 0 : clamp01(meanPositive(hz) / 30.0);
        double lee = clamp01((0.6 - sEff) / 0.35);
        double iRaw = iBl + wFree * (iTop - iBl) + 0.10 * enclosure + 0.15 * lee + 0.12 * cellsNear + 0.25 * front
                + 0.08 * smoothstep(3, 7, out.precipRate);
        double gust = softLimit(iRaw);
        out.gustiness = (float) gust;
        out.gustPeakFactor = (float) (1 + GUST_PEAK * gust);

        // the free air at the point's height and the low-cloud drift wind
        FreeAir.wind(r.u850, r.v850, r.u500, r.v500, r.u250, r.v250, zJet(r), zg + zA, s.uv);
        out.freeU = s.uv[0];
        out.freeV = s.uv[1];
        double base = Float.isFinite(r.cloudBaseM) ? r.cloudBaseM : r.groundM + 1000;
        FreeAir.wind(r.u850, r.v850, r.u500, r.v500, r.u250, r.v250, zJet(r), Math.max(base, r.groundM) + 300, s.uv);
        out.lowCloudU = s.uv[0];
        out.lowCloudV = s.uv[1];
    }

    /**
     * How much the point sits in a cold pool now, 0..1: its depth below the surrounding ground (block TPI, else the fine
     * cells' TPI; 0 from level ground, fully 40 m below) times how stable the night is (surface inversion 0 to 2 K).
     */
    static double coldPool(RegionalSample r, PointTerrain t, MicroSample m, boolean micro) {
        if (!(r.surfaceInversionK > 0)) return 0;
        double tpi = t.valid ? t.tpiBlockM : micro ? m.tpiM : 0;
        return smoothstep(0, 40, -tpi) * smoothstep(0, 2, r.surfaceInversionK);
    }

    /** I limited to [0.04, 0.45]: linear up to 0.35, then a soft approach to 0.45. */
    static double softLimit(double i) {
        if (i <= 0.35) return Math.max(I_MIN, i);
        return 0.35 + (I_MAX - 0.35) * Math.tanh((i - 0.35) / (I_MAX - 0.35));
    }

    private static double blU(RegionalSample r, double zw, double z0, double blDepth) {
        return blComponent(r.u10, r.uBl != 0 || r.vBl != 0 ? r.uBl : r.u850, zw, z0, blDepth);
    }

    private static double blV(RegionalSample r, double zw, double z0, double blDepth) {
        return blComponent(r.v10, r.uBl != 0 || r.vBl != 0 ? r.vBl : r.v850, zw, z0, blDepth);
    }

    /** Log law from the 10 m wind, turning into the BL-top wind toward the lid (linear in log height). */
    private static double blComponent(double c10, double cTop, double zw, double z0, double blDepth) {
        double logf = Math.log(zw / z0) / Math.log(LocalWindKernel.Z_WIND_M / z0);
        double wt = clamp01(Math.log(zw / LocalWindKernel.Z_WIND_M) / Math.log(Math.max(20, blDepth) / LocalWindKernel.Z_WIND_M));
        return (1 - wt) * c10 * logf + wt * cTop;
    }

    private static double zJet(RegionalSample r) {
        return r.zJetM > 1000 ? r.zJetM : FreeAir.zJet(com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active() && !Float.isNaN(r.phiEffDeg) ? Math.abs(r.phiEffDeg) : r.phiEffDeg > 0 ? r.phiEffDeg : 45);
    }

    /** Brunt-Väisälä frequency (s⁻¹) from θ850 and Γθ; 0.01 when unknown. */
    static double bruntVaisala(RegionalSample r) {
        if (!(r.theta850K > 100) || !(r.gammaThetaKPerKm > 0)) return 0.01;
        double n2 = Thermo.G / r.theta850K * r.gammaThetaKPerKm / 1000.0;
        return Math.max(0.004, Math.min(0.025, Math.sqrt(n2)));
    }

    /** Mean horizon (degrees) perpendicular to an axis, both sides, from the 8 compass horizons. */
    private static double sideHorizon(float[] hz, double ax, double az) {
        // the two normals of the axis, as compass azimuths (clockwise from north = −z)
        double nx = -az, nz = ax;
        double a1 = azimuthOf(nx, nz), a2 = azimuthOf(-nx, -nz);
        return 0.5 * (Math.max(0, horizonAt(hz, a1)) + Math.max(0, horizonAt(hz, a2)));
    }

    /** Compass azimuth (degrees clockwise from north = −z) of a direction (x east, z south). */
    static double azimuthOf(double x, double z) {
        return (Math.toDegrees(Math.atan2(x, -z)) + 360.0) % 360.0;
    }

    /** Horizon (degrees) at a compass azimuth, interpolated between the 8 compass directions N, NE, ..., NW. */
    static double horizonAt(float[] hz, double azimuthDeg) {
        double f = ((azimuthDeg % 360.0) + 360.0) % 360.0 / 45.0;
        int i0 = (int) Math.floor(f) % 8, i1 = (i0 + 1) % 8;
        double a = f - Math.floor(f);
        return hz[i0] + a * (hz[i1] - hz[i0]);
    }

    private static double meanPositive(float[] hz) {
        double s = 0;
        for (float v : hz) s += Math.max(0, v);
        return s / hz.length;
    }

    // ------------------------------------------------------------------
    // Temperature and humidity
    // ------------------------------------------------------------------

    private static void thermo(RegionalSample r, MicroSample m, boolean micro, double zg, double h, double mpb, int seaLevelY,
                               AirOut out) {
        double zc = r.groundM;
        double blDepth = r.blDepthM > 1 ? r.blDepthM : 800;
        double zbl = zc + blDepth;
        boolean free = r.theta850K > 100;
        double inv = Math.max(0, r.surfaceInversionK);
        double hInv = Math.max(50, Math.min(300, blDepth));
        double dz = zg - zc;

        // T2 at the natural ground: inside the BL from the cell, sticking out of it from the free air
        double tBl = r.t2C + SURFACE_LAPSE * dz + inv * clamp(dz / hInv, -1, 1);
        double dExp = 0, tEx = tBl, wT = 0;
        if (free) {
            dExp = clamp(0.3 * (r.t2C - tFree(r, zc + 2)), -2, 2);
            tEx = tFree(r, zg + 2) + dExp;
            wT = smoothstep(zbl - BL_BLEND_M, zbl + BL_BLEND_M, zg);
        }
        double t2 = tBl + wT * (tEx - tBl) + (micro ? m.dT2K : 0);
        double zA = h - zg, t = t2, wq = wT;
        if (zA > 2) {
            double dzp = zA - 2;
            if (free) {
                double tf = tFree(r, h) + dExp * Math.exp(-dzp / 50.0);
                double tCol;
                if (r.sensibleWm2 > 0) {
                    // a mixed layer: dry adiabat from the surface until it meets the free-air profile (its cap)
                    tCol = Math.max(t2 + DRY_LAPSE * dzp, tf);
                } else {
                    // a stable night: the surface inversion over its depth, then back to the free (residual) air
                    double tInv = t2 + inv * clamp(dzp / hInv, 0, 1) + SURFACE_LAPSE * dzp;
                    tCol = tInv + smoothstep(0, 2 * hInv, dzp) * (tf - tInv);
                }
                double wb = Math.max(wT, smoothstep(zbl - 100, zbl + 100, h));
                t = tCol + wb * (tf - tCol);
                wq = wb;
            } else {
                double gamma = r.sensibleWm2 > 0 ? DRY_LAPSE : SURFACE_LAPSE;
                t = t2 + gamma * dzp + (r.sensibleWm2 > 0 ? 0 : inv * clamp(dzp / hInv, 0, 1));
            }
        }
        double p = pressure(r, h);
        double q = r.q2;
        if (free) {
            double qFree = Thermo.qFromRh(r.rhFree, tFree(r, h), p);
            q = q + wq * (qFree - q);
        }
        double rh = Thermo.rh(q, t, p) + (micro ? m.dRh : 0);
        out.tempC = (float) t;
        out.humidity = (float) clamp(rh, 0.01, 1.0);
        out.pressureHpa = (float) p;
        out.tFreeC = free ? (float) tFree(r, h) : Float.NaN;
        double off = t - r.t2C;
        out.tDailyMeanC = (float) (r.t2DailyMeanC + off);
        out.tClimC = (float) (r.tClimC + SURFACE_LAPSE * dz);
        out.poolDeltaK = micro ? m.poolDeltaK : 0f;
        out.microDeltaK = micro ? m.dT2K : 0f;
        out.blTopY = blockY(zbl, mpb, seaLevelY);
        out.freezingLevelY = Float.isFinite(r.freezingLevelM) ? blockY(r.freezingLevelM, mpb, seaLevelY) : Integer.MIN_VALUE;
        out.snowLevelY = Float.isFinite(r.freezingLevelM) ? blockY(r.freezingLevelM - 250, mpb, seaLevelY) : Integer.MIN_VALUE;
        dewAndWetBulb(out);
    }

    private static void dewAndWetBulb(AirOut out) {
        out.dewPointC = (float) Thermo.dewPoint(out.tempC, out.humidity);
        out.wetBulbC = (float) Thermo.wetBulb(out.tempC, out.humidity, out.pressureHpa);
    }

    private static double tFree(RegionalSample r, double z) {
        return FreeAir.temperatureC(r.theta850K, r.gammaThetaKPerKm, r.zTropM > 1000 ? r.zTropM : FreeAir.zTrop(45), z);
    }

    private static double pressure(RegionalSample r, double z) {
        if (r.theta850K > 100) return FreeAir.pressureHpa(r.theta850K, r.gammaThetaKPerKm, r.zTropM > 1000 ? r.zTropM : FreeAir.zTrop(45), z);
        return Thermo.pressure(z);
    }

    // ------------------------------------------------------------------
    // Cloud, fog and precipitation
    // ------------------------------------------------------------------

    private static void clouds(RegionalSample r, MicroSample m, boolean micro, double zg, double h, double mpb, int seaLevelY,
                               AirOut out) {
        double base = Float.isFinite(r.cloudBaseM) ? r.cloudBaseM : r.groundM + 1000;
        double top = Float.isFinite(r.cloudTopM) ? Math.max(base, r.cloudTopM) : base + 800;
        double low = clamp01(Math.max(r.cloudLow, micro ? m.cumulusLine : 0));
        double fog = clamp01(Math.max(r.fog, micro ? Math.max(m.fog, m.seaFog) : 0));
        double fogTop = Double.NaN;
        if (micro && Float.isFinite(m.fogTopM)) fogTop = m.fogTopM;
        if (micro && m.seaFog > m.fog && Float.isFinite(m.seaFogTopM)) fogTop = m.seaFogTopM;
        if (Float.isFinite(r.fogTopM) && r.fog > 0 && (Double.isNaN(fogTop) || r.fog >= (micro ? Math.max(m.fog, m.seaFog) : 0)))
            fogTop = Double.isNaN(fogTop) ? r.fogTopM : Math.max(fogTop, r.fogTopM);
        if (Double.isNaN(fogTop) && fog > 0) fogTop = zg + 50 + 150 * fog;
        boolean inFog = fog > 0.5 && h <= fogTop;
        boolean inLow = low >= 0.6 && h >= base && h <= top;
        boolean inCap = r.capCloud > 0.5 && zg >= base - 100 && h <= top + 200;
        double lowAbove = h > top ? 0 : low;
        double mid = clamp01(r.cloudMid) * (1 - smoothstep(4000, 6500, h));
        double zTrop = r.zTropM > 1000 ? r.zTropM : FreeAir.zTrop(45);
        double high = clamp01(r.cloudHigh) * (1 - smoothstep(zTrop - 1500, zTrop, h));
        if (inFog || inLow || inCap) {
            lowAbove = 1;
            out.humidity = 1f;
            dewAndWetBulb(out);
        }
        out.lowCloud = (float) lowAbove;
        out.midCloud = (float) mid;
        out.highCloud = (float) high;
        out.cloudCover = (float) SunModel.totalCover(lowAbove, mid, high);
        out.capCloud = clamp01f(r.capCloud);
        out.fog = (float) (inFog ? fog : 0);
        out.cloudBaseY = low > 0.05 ? blockY(base, mpb, seaLevelY) : Integer.MIN_VALUE;
        out.cloudTopY = low > 0.05 ? blockY(top, mpb, seaLevelY) : Integer.MIN_VALUE;
        out.fogTopY = fog > 0.05 && !Double.isNaN(fogTop) ? blockY(fogTop, mpb, seaLevelY) : Integer.MIN_VALUE;
    }

    private static void precip(RegionalSample r, List<ConvCell> cells, double xM, double zM, double h, AirOut out) {
        double top = Float.isFinite(r.cloudTopM) ? r.cloudTopM : r.groundM + 3000;
        double rate = h > top + 200 ? 0 : Math.max(0, r.precipMmH);
        double accum = rate * (r.accumClock > 0 ? r.accumClock : 72);
        boolean hail = false;
        double thunder = clamp01(r.thunder), thunderDist = thunder > 0.3 ? 0 : Double.NaN;
        for (int i = 0, n = cells.size(); i < n; i++) {
            ConvCell c = cells.get(i);
            double dist = Math.hypot(xM - c.xM(), zM - c.zM());
            if (c.thunder()) {
                thunder = Math.max(thunder, c.phase() * clamp01(1 - dist / 20_000));
                if (Double.isNaN(thunderDist) || dist < thunderDist) thunderDist = dist;
            }
            if (h > c.topM()) continue;
            double cr = c.rateAt(xM, zM);
            if (cr <= 0) continue;
            rate += cr;
            accum += cr * c.accumClock();
            if (c.hail() && cr > 10) hail = true;
        }
        double tw = out.wetBulbC;
        out.precipRate = (float) rate;
        out.precipType = Thermo.precipType(rate, tw, out.tempC, r.warmNoseKm, r.coldLayerKm, hail);
        out.snowFraction = (float) Thermo.snowProbability(tw);
        out.freezingRain = rate > 0 && Thermo.freezingRain(out.tempC, r.warmNoseKm, r.coldLayerKm);
        out.graupel = rate > 0 && r.convectiveShare > 0.5 && out.precipType == Thermo.SNOW && tw > -3;
        out.accumMmPerGameSecond = (float) (accum / 3600.0);
        out.thunder = (float) thunder;
        out.thunderDistanceM = (float) thunderDist;
        double vis = 30_000 * (1 - 0.6 * Math.pow(out.humidity, 6));
        if (rate > 0) vis = Math.min(vis, (out.precipType == Thermo.SNOW ? 4000.0 : 12_000.0) / (1 + rate));
        if (out.fog > 0) vis = Math.min(vis, 100 + 900 * (1 - out.fog));
        out.visibilityM = (float) Math.max(30, vis);
    }

    // ------------------------------------------------------------------
    // Snow, soil, water
    // ------------------------------------------------------------------

    private static void surface(RegionalSample r, MicroSample m, boolean micro, double zg, AirOut out) {
        double swe = bandValue(r.sweMm, r.bandHeightM, zg);
        if (micro) swe *= Math.max(0, m.snowFactor);
        out.sweMm = (float) swe;
        out.snowDepthM = (float) (swe / SNOW_DENSITY);
        out.soilWetness = r.soilWetness;
        out.recentRainMm = r.recentRainMm;
        out.blowingSnow = micro ? m.blowingSnow : 0f;
        out.rimeMmH = micro ? m.rimeMmH : 0f;
        out.hoar = micro && m.hoar;
        byte kind = micro ? m.waterKind : (byte) (r.seaFraction > 0.5f ? WaterKind.SEA.ordinal() : WaterKind.LAND.ordinal());
        out.waterKind = kind;
        out.iceThicknessM = kind == WaterKind.LAKE.ordinal() ? Math.max(0, r.lakeIceM) : 0f;   // open seas: the sea never freezes
        out.waterFrozen = SnowIce.frozen(kind, out.iceThicknessM, Double.NaN);
        out.waterTempC = kind == WaterKind.SEA.ordinal() ? Math.max(com.github.xandergos.terraindiffusionmc.weather.SeaSurface.FREEZES, r.sstC)
                : kind == WaterKind.LAKE.ordinal() ? (micro && Float.isFinite(m.lakeSurfaceC) ? m.lakeSurfaceC : r.lakeSurfaceC)
                : Float.NaN;
        if (micro) {
            out.waveHs = m.waveHs;
            out.wavePeriodS = m.wavePeriodS;
            out.swellHs = m.swellHs;
            out.swellPeriodS = m.swellPeriodS;
            out.swellDirDeg = m.swellDirDeg;
        } else {
            out.waveHs = out.wavePeriodS = out.swellHs = out.swellPeriodS = out.swellDirDeg = 0f;
        }
    }

    /** A per-band value at height z: linear between the band heights, constant beyond. */
    static double bandValue(float[] v, float[] zBand, double z) {
        int n = Math.min(v.length, zBand.length);
        if (n == 0) return 0;
        if (!(z > zBand[0])) return Math.max(0, v[0]);
        for (int k = 1; k < n; k++) {
            if (z <= zBand[k]) {
                double span = zBand[k] - zBand[k - 1];
                double f = span > 1e-3 ? (z - zBand[k - 1]) / span : 1;
                return Math.max(0, v[k - 1] + f * (v[k] - v[k - 1]));
            }
        }
        return Math.max(0, v[n - 1]);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Natural ground of the point: the ring scan, the given value, the fine cell, else the L3 cell mean. */
    private static double ground(RegionalSample r, MicroSample m, PointTerrain t, double given) {
        if (t != null && t.valid && Double.isFinite(t.groundAslM)) return t.groundAslM;
        if (Double.isFinite(given)) return given;
        if (m.source != 4 && Float.isFinite(m.groundM)) return m.groundM;
        return r.groundM;
    }

    static int blockY(double zM, double mpb, int seaLevelY) {
        return seaLevelY + (int) Math.floor(zM / mpb);
    }

    static double smoothstep(double a, double b, double x) {
        double t = clamp01((x - a) / (b - a));
        return t * t * (3 - 2 * t);
    }

    static double clamp01(double v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }

    private static float clamp01f(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
