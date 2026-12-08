package com.github.xandergos.terraindiffusionmc.weather.core;
/** What the regional layer (L3, 3 km) knows at a horizontal point. Mutable scratch, one per thread. */
public final class RegionalSample {
    public int source; public long generation;                                  // 2 physical, 3 legacy, 4 stub
    public float groundM, seaFraction;                                          // cell-mean natural ground a.s.l. (m)
    public float theta850K, gammaThetaKPerKm, zTropM, zJetM, invBaseM, invDThetaK, rhFree;
    public float u850, v850, u500, v500, u250, v250;
    public float t2C, t2DailyMeanC, q2, blDepthM, residualTopM, surfaceInversionK, tSkinC;
    public float u10, v10, uBl, vBl, ustar, z0M, sensibleWm2, latentWm2;
    public float cloudLow, cloudMid, cloudHigh, cloudBaseM, cloudTopM, capCloud, fog;
    public float precipMmH, convectiveShare, accumClock, freezingLevelM, warmNoseKm, coldLayerKm, thunder, capeJkg, cinJkg;
    public float form, streets, openCells, waves, lens, anvil;                  // cloud morphology 0..1 for renderers
    public final float[] sweMm = new float[4], bandHeightM = new float[4];     // snowpack per elevation band
    public float soilWetness, recentRainMm, lakeIceM, lakeSurfaceC, sstC;
    public float tClimC, amplitudeK, coldestDoy, maritime, phiEffDeg, pAnnualMm, rhClim;
    public float frontDistKm; public int frontType;
    /** WP2 S1 (CC): which field groups are physical in a legacy (source 3) sample; fog top a.s.l. (NaN: unknown). */
    public int provenance; public float fogTopM = Float.NaN;
    /** Provenance bit: the S1 column (BL, SEB, T2/q2 day-night, fog, cloud base, tropopause). */
    public static final int PROV_COLUMN = 1;
}
