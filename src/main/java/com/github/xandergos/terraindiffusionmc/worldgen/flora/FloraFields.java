package com.github.xandergos.terraindiffusionmc.worldgen.flora;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.CoastStep;
import com.github.xandergos.terraindiffusionmc.pipeline.FloraGrid;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.HeightmapData;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.TDSurfaceRules;
import com.github.xandergos.terraindiffusionmc.worldgen.soil.TopoIndex;

/**
 * The environment of every column around one chunk, from the terrain tiles only (never from blocks), so a
 * column reads the same in every chunk that looks at it: the classifier's climate corrected for the
 * column's own height, slope, heat load (McCune and Keon 2002), wetness (the topographic wetness index of
 * Beven and Kirkby 1979 and the water table beside rivers and lakes), salinity, the coast, rock exposure and the
 * biome. The window is the chunk and {@link #M} blocks round it (the widest crown); water
 * is looked for {@link #WM} blocks further out, which keeps every read inside the chunk's 3x3 neighbourhood.
 */
final class FloraFields {
    /** Margin (blocks) of the decision window round the chunk. */
    static final int M = 8;
    /** Extra margin for the water search. */
    static final int WM = 8;
    static final int N = 16 + 2 * M;
    static final int NW = N + 2 * WM;
    /** Reach (blocks) of the zone mixing at biome borders; at most {@link #WM}, so the reads stay in the 3x3 chunks. */
    static final int ZR = 8;
    private static final int[][] ZONE_RING = {{4, 0}, {-4, 0}, {0, 4}, {0, -4}, {3, 3}, {-3, 3}, {3, -3}, {-3, -3},
            {8, 0}, {-8, 0}, {0, 8}, {0, -8}, {6, 6}, {-6, 6}, {6, -6}, {-6, -6}};
    private static final int ZONE_OWN = 4;
    private static final float LAPSE = -0.0065f;
    private static final int NO_WATER_Y = Integer.MIN_VALUE;

    final int x0, z0;           // world origin of the decision window
    /** Columns per row of this field set: {@link #N} for a chunk's window, {@link #P} for a cached patch. */
    final int n;
    final float mpb;            // metres per block
    final int riparian;         // blocks within which a river or lake waters the ground

    // per column of the decision window (n x n), row-major by z
    final float[] t, tMin, tMax, tStd, p, pCv, dry, w, sal, coast, slope, elev, rockP, expo, tpiS;
    /** Topographic wetness index ln(a / tan&beta;) and ln(heat load / heat load of level ground) (see {@link TopoIndex}). */
    final float[] twi, heat;
    final TDBiome[] biome;
    /** On an atoll how thick trees and shrubs may stand, 1 (none: beach and reef) to 100; 0 everywhere else. Null where no atoll lies. */
    byte[] islet;
    /** How thick they may stand in the strip between an islet and the lagoon (chosen). */
    private static final byte QUIET = 30;
    /**
     * Vegetation zone of the column ({@link FloraZones}), the other zone met within {@link #ZR} blocks (the same
     * zone where there is none) and that zone's share (0 well inside the column's own zone, up to one half at the
     * border): the plants of two neighbouring biomes mix across their border and thin out into each other.
     */
    final byte[] zoneA, zoneB;
    final float[] zoneMix;
    /** Top of the tile's river or lake water (Minecraft Y), {@link Integer#MIN_VALUE} where there is none. */
    final int[] waterTop;
    /** Ground (Minecraft Y of the top solid block) as the tile gives it. */
    final int[] ground;
    /** River current strength (0..255; 0 in still water). */
    final int[] current;
    final boolean ok;

    private final LocalTerrainProvider provider;
    private final int tileSize, tileShift;
    private HeightmapData cache0, cache1;
    private int c0x = Integer.MIN_VALUE, c0z, c1x = Integer.MIN_VALUE, c1z;

    /** Patch size (blocks): every column's fields are computed once per patch and cached (window = 4 x 4 patches). */
    static final int P = 8;
    private static final int SLOTS = 2048;
    private static final java.util.concurrent.atomic.AtomicReferenceArray<FloraFields> PATCHES =
            new java.util.concurrent.atomic.AtomicReferenceArray<>(SLOTS);

    /** The tiles' cache stamp (seed, scale, world options) the patch was computed for: a new world never reuses it. */
    private final long stamp;

    /** The fields of the decision window of the chunk at (cx, cz), assembled from cached patches. */
    FloraFields(LocalTerrainProvider provider, int cx, int cz) {
        this.provider = provider;
        this.tileSize = TerrainDiffusionConfig.tileSize();
        this.tileShift = Integer.numberOfTrailingZeros(tileSize);
        this.stamp = LocalTerrainProvider.cacheStamp();
        this.n = N;
        this.x0 = cx - M;
        this.z0 = cz - M;
        this.mpb = (WorldPipelineModelConfig.nativeResolution() / WorldScaleManager.getCurrentScale());
        this.riparian = Math.max(2, Math.min(WM, Math.round(40f / mpb)));
        t = new float[N * N]; tMin = new float[N * N]; tMax = new float[N * N]; tStd = new float[N * N];
        p = new float[N * N]; pCv = new float[N * N]; dry = new float[N * N]; w = new float[N * N];
        sal = new float[N * N]; coast = new float[N * N]; slope = new float[N * N]; elev = new float[N * N];
        rockP = new float[N * N]; expo = new float[N * N]; tpiS = new float[N * N];
        twi = new float[N * N]; heat = new float[N * N];
        biome = new TDBiome[N * N];
        zoneA = new byte[N * N]; zoneB = new byte[N * N]; zoneMix = new float[N * N];
        waterTop = new int[N * N];
        ground = new int[N * N];
        current = new int[N * N];
        boolean good = (x0 & (P - 1)) == 0 && (z0 & (P - 1)) == 0;
        for (int pz = 0; good && pz < N / P; pz++) {
            for (int px = 0; px < N / P; px++) {
                FloraFields q = patch(provider, x0 + px * P, z0 + pz * P);
                if (q == null) {
                    good = false;
                    break;
                }
                for (int r = 0; r < P; r++) {
                    int src = r * P, dst = (pz * P + r) * N + px * P;
                    copy(q, src, dst);
                }
            }
        }
        this.ok = good;
    }

    private void copy(FloraFields q, int src, int dst) {
        System.arraycopy(q.t, src, t, dst, P);
        System.arraycopy(q.tMin, src, tMin, dst, P);
        System.arraycopy(q.tMax, src, tMax, dst, P);
        System.arraycopy(q.tStd, src, tStd, dst, P);
        System.arraycopy(q.p, src, p, dst, P);
        System.arraycopy(q.pCv, src, pCv, dst, P);
        System.arraycopy(q.dry, src, dry, dst, P);
        System.arraycopy(q.w, src, w, dst, P);
        System.arraycopy(q.sal, src, sal, dst, P);
        System.arraycopy(q.coast, src, coast, dst, P);
        System.arraycopy(q.slope, src, slope, dst, P);
        System.arraycopy(q.elev, src, elev, dst, P);
        System.arraycopy(q.rockP, src, rockP, dst, P);
        System.arraycopy(q.expo, src, expo, dst, P);
        System.arraycopy(q.tpiS, src, tpiS, dst, P);
        System.arraycopy(q.twi, src, twi, dst, P);
        System.arraycopy(q.heat, src, heat, dst, P);
        System.arraycopy(q.biome, src, biome, dst, P);
        if (q.islet != null) {
            if (islet == null) islet = new byte[biome.length];
            System.arraycopy(q.islet, src, islet, dst, P);
        }
        System.arraycopy(q.zoneA, src, zoneA, dst, P);
        System.arraycopy(q.zoneB, src, zoneB, dst, P);
        System.arraycopy(q.zoneMix, src, zoneMix, dst, P);
        System.arraycopy(q.waterTop, src, waterTop, dst, P);
        System.arraycopy(q.ground, src, ground, dst, P);
        System.arraycopy(q.current, src, current, dst, P);
    }

    /**
     * The cached patch with origin (px, pz), computed on a miss; null where the tiles are missing. Two-way
     * set-associative (slots s and s^1, the newer in s); entries are immutable once published, so a race only
     * computes a patch twice, with the same result.
     */
    private static FloraFields patch(LocalTerrainProvider provider, int px, int pz) {
        long stamp = LocalTerrainProvider.cacheStamp();
        int slot = (int) (FloraFeature.hash(0x5EEDL, px >> 3, pz >> 3, 77) & (SLOTS - 1)) & ~1;
        FloraFields q = PATCHES.get(slot);
        if (q != null && q.x0 == px && q.z0 == pz && q.provider == provider && q.stamp == stamp) return q;
        FloraFields q2 = PATCHES.get(slot | 1);
        if (q2 != null && q2.x0 == px && q2.z0 == pz && q2.provider == provider && q2.stamp == stamp) return q2;
        FloraFields fresh = new FloraFields(provider, px, pz, P);
        if (!fresh.ok) return null;
        if (q != null) PATCHES.set(slot | 1, q);
        PATCHES.set(slot, fresh);
        return fresh;
    }

    /** The patch holding a column (single questions); null where the terrain is not ready. */
    static FloraFields at(LocalTerrainProvider provider, int x, int z) {
        return patch(provider, x & -P, z & -P);
    }

    /** The fields of the n x n columns from (px, pz), computed from the tiles. */
    private FloraFields(LocalTerrainProvider provider, int px, int pz, int size) {
        this.provider = provider;
        this.tileSize = TerrainDiffusionConfig.tileSize();
        this.tileShift = Integer.numberOfTrailingZeros(tileSize);
        this.stamp = LocalTerrainProvider.cacheStamp();
        this.n = size;
        this.x0 = px;
        this.z0 = pz;
        this.mpb = (WorldPipelineModelConfig.nativeResolution() / WorldScaleManager.getCurrentScale());
        this.riparian = Math.max(2, Math.min(WM, Math.round(40f / mpb)));
        int nn = size * size;
        t = new float[nn]; tMin = new float[nn]; tMax = new float[nn]; tStd = new float[nn];
        p = new float[nn]; pCv = new float[nn]; dry = new float[nn]; w = new float[nn];
        sal = new float[nn]; coast = new float[nn]; slope = new float[nn]; elev = new float[nn];
        rockP = new float[nn]; expo = new float[nn]; tpiS = new float[nn];
        twi = new float[nn]; heat = new float[nn];
        biome = new TDBiome[nn];
        zoneA = new byte[nn]; zoneB = new byte[nn]; zoneMix = new float[nn];
        waterTop = new int[nn];
        ground = new int[nn];
        current = new int[nn];
        this.ok = compute();
        cache0 = cache1 = null;      // a kept patch must not keep whole tiles past the tiles' own cache
    }

    int k(int x, int z) {
        return (z - z0) * n + (x - x0);
    }

    boolean inside(int x, int z) {
        return x >= x0 && z >= z0 && x < x0 + n && z < z0 + n;
    }

    private HeightmapData tile(int x, int z) {
        int bx = (x >> tileShift) << tileShift, bz = (z >> tileShift) << tileShift;
        if (bx == c0x && bz == c0z) return cache0;
        if (bx == c1x && bz == c1z) {
            HeightmapData d = cache1;
            cache1 = cache0; c1x = c0x; c1z = c0z;
            cache0 = d; c0x = bx; c0z = bz;
            return d;
        }
        HeightmapData d = provider.fetchHeightmap(bz, bx, bz + tileSize, bx + tileSize);
        cache1 = cache0; c1x = c0x; c1z = c0z;
        cache0 = d; c0x = bx; c0z = bz;
        return d;
    }

    private boolean compute() {
        final int N = n, NW = n + 2 * WM;
        // 1. water of the wider window: where it is, its level, and the distance to it
        int wx0 = x0 - WM, wz0 = z0 - WM;
        int[] wLevel = new int[NW * NW];
        int[] dist = new int[NW * NW];
        final int INF = 1 << 20;
        boolean anyWater = false;
        for (int z = 0; z < NW; z++) {
            for (int x = 0; x < NW; x++) {
                int i = z * NW + x;
                wLevel[i] = NO_WATER_Y;
                dist[i] = INF;
                HeightmapData d = tile(wx0 + x, wz0 + z);
                if (d == null || d.water == null) continue;
                int lx = wx0 + x - (((wx0 + x) >> tileShift) << tileShift), lz = wz0 + z - (((wz0 + z) >> tileShift) << tileShift);
                short wv = d.water[lz][lx];
                if (wv != HeightmapData.NO_WATER) {
                    wLevel[i] = wv;   // metres
                    dist[i] = 0;
                    anyWater = true;
                }
            }
        }
        // chamfer distance (3-4), carrying the level of the nearest water (nothing to carry on dry land)
        for (int z = 0; anyWater && z < NW; z++) {
            for (int x = 0; x < NW; x++) {
                int i = z * NW + x;
                if (x > 0) relax(dist, wLevel, i, i - 1, 3);
                if (z > 0) {
                    relax(dist, wLevel, i, i - NW, 3);
                    if (x > 0) relax(dist, wLevel, i, i - NW - 1, 4);
                    if (x < NW - 1) relax(dist, wLevel, i, i - NW + 1, 4);
                }
            }
        }
        for (int z = NW - 1; anyWater && z >= 0; z--) {
            for (int x = NW - 1; x >= 0; x--) {
                int i = z * NW + x;
                if (x < NW - 1) relax(dist, wLevel, i, i + 1, 3);
                if (z < NW - 1) {
                    relax(dist, wLevel, i, i + NW, 3);
                    if (x < NW - 1) relax(dist, wLevel, i, i + NW + 1, 4);
                    if (x > 0) relax(dist, wLevel, i, i + NW - 1, 4);
                }
            }
        }

        // 2. the classifier's climate on the 4-block grid points the window needs
        int gx0 = Math.floorDiv(x0, FloraGrid.STEP), gz0 = Math.floorDiv(z0, FloraGrid.STEP);
        int gx1 = Math.floorDiv(x0 + N - 1, FloraGrid.STEP) + 1, gz1 = Math.floorDiv(z0 + N - 1, FloraGrid.STEP) + 1;
        int gnx = gx1 - gx0 + 1, gnz = gz1 - gz0 + 1;
        float[] gT = new float[gnx * gnz], gStd = new float[gnx * gnz], gP = new float[gnx * gnz], gCv = new float[gnx * gnz];
        float[] gTpi = new float[gnx * gnz], gRel = new float[gnx * gnz], gSea = new float[gnx * gnz], gElev = new float[gnx * gnz];
        float[] gTwi = new float[gnx * gnz];
        float[] out = new float[4];
        double pix = mpb;
        for (int gz = 0; gz < gnz; gz++) {
            for (int gx = 0; gx < gnx; gx++) {
                int wx = (gx0 + gx) * FloraGrid.STEP, wz = (gz0 + gz) * FloraGrid.STEP;
                HeightmapData d = tile(wx, wz);
                if (d == null || d.flora == null) return false;
                FloraGrid g = d.flora;
                int tx = (wx - ((wx >> tileShift) << tileShift)) / FloraGrid.STEP;
                int tz = (wz - ((wz >> tileShift) << tileShift)) / FloraGrid.STEP;
                BiomeClassifier.floraClimate(g.at(FloraGrid.T, tx, tz), g.at(FloraGrid.TSTD, tx, tz),
                        g.at(FloraGrid.P, tx, tz), g.at(FloraGrid.PCV, tx, tz), wx * pix, wz * pix, out);
                int i = gz * gnx + gx;
                gT[i] = out[0];
                gStd[i] = out[1];
                gP[i] = out[2];
                gCv[i] = out[3];
                gTpi[i] = g.at(FloraGrid.TPI_S, tx, tz);
                gRel[i] = g.at(FloraGrid.RELIEF, tx, tz);
                gSea[i] = g.at(FloraGrid.SEA, tx, tz);
                gElev[i] = g.at(FloraGrid.ELEV, tx, tz);
                float tw = g.at(FloraGrid.TWI, tx, tz);
                gTwi[i] = Float.isNaN(tw) ? TopoIndex.TWI_DEFAULT : tw;
            }
        }

        // 3. every column of the decision window
        float seaTable = Math.max(2f, mpb);
        // the latitude of the heat load: smooth over hundreds of kilometres, one value per field set
        double latM = (x0 + N / 2) * (double) mpb, latZ = (z0 + N / 2) * (double) mpb;
        double lat = TopoIndex.latitude(latM, latZ);
        int hs = Math.max(1, Math.round(15f / mpb));
        FloraZones zones = FloraZones.get();
        int[] zoneCount = new int[zones.count];
        for (int z = z0; z < z0 + N; z++) {
            for (int x = x0; x < x0 + N; x++) {
                int k = k(x, z);
                HeightmapData d = tile(x, z);
                if (d == null) return false;
                int lx = x - ((x >> tileShift) << tileShift), lz = z - ((z >> tileShift) << tileShift);
                // bilinear on the grid
                int ax = Math.floorDiv(x, FloraGrid.STEP), az = Math.floorDiv(z, FloraGrid.STEP);
                float fx = (x - ax * FloraGrid.STEP) / (float) FloraGrid.STEP, fz = (z - az * FloraGrid.STEP) / (float) FloraGrid.STEP;
                int i00 = (az - gz0) * gnx + (ax - gx0), i10 = i00 + 1, i01 = i00 + gnx, i11 = i01 + 1;
                float w00 = (1 - fx) * (1 - fz), w10 = fx * (1 - fz), w01 = (1 - fx) * fz, w11 = fx * fz;
                float eCol = d.heightmap[lz][lx];
                float eGrid = gElev[i00] * w00 + gElev[i10] * w10 + gElev[i01] * w01 + gElev[i11] * w11;
                float tc = gT[i00] * w00 + gT[i10] * w10 + gT[i01] * w01 + gT[i11] * w11;
                tc += LAPSE * (Math.max(0f, eCol) - Math.max(0f, eGrid));
                float sd = gStd[i00] * w00 + gStd[i10] * w10 + gStd[i01] * w01 + gStd[i11] * w11;
                float pc = gP[i00] * w00 + gP[i10] * w10 + gP[i01] * w01 + gP[i11] * w11;
                float cv = gCv[i00] * w00 + gCv[i10] * w10 + gCv[i01] * w01 + gCv[i11] * w11;
                float tpi = gTpi[i00] * w00 + gTpi[i10] * w10 + gTpi[i01] * w01 + gTpi[i11] * w11;
                float rel = gRel[i00] * w00 + gRel[i10] * w10 + gRel[i01] * w01 + gRel[i11] * w11;
                float sea = gSea[i00] * w00 + gSea[i10] * w10 + gSea[i01] * w01 + gSea[i11] * w11;
                float sl = TDSurfaceRules.SlopeRuleSource.slopeIn(d, lx, lz);

                // microclimate: the heat load of the slope (McCune and Keon 2002) warms equator-facing and cools
                // pole-facing ground and dries or wets it in step; cold air pools in frost hollows
                float hl = heatLoad(x, z, hs, lat, latM, latZ);
                float R = Math.max(6f, 0.25f * rel);
                float flat = 1f - smooth(0.05f, 0.2f, sl);
                float coldPool = -0.6f * clamp(-tpi / R, 0f, 1f) * flat;
                tc += HEAT_T * hl + coldPool;
                heat[k] = hl;

                t[k] = tc;
                tStd[k] = sd;
                tMax[k] = tc + 1.414f * sd;
                tMin[k] = tc - 1.414f * sd;
                p[k] = pc * (float) Math.exp(-HEAT_P * hl);
                pCv[k] = cv;
                dry[k] = p[k] / (20f * Math.max(tc, 0f) + 140f);
                slope[k] = sl;
                elev[k] = eCol;
                tpiS[k] = tpi;
                coast[k] = sea;
                int zone = d.shore == null ? 0 : CoastStep.zone(d.shore[lz * d.width + lx]);
                float fresh = 0f;
                if (zone == CoastStep.ISLET || zone >= CoastStep.REEF_FRONT && zone <= CoastStep.REEF_LEE) {
                    if (islet == null) islet = new byte[N * N];
                    // nothing stands in the water of the reef but a few in the quiet strip to the lagoon; the beach stays bare, and 40 m from the shore they stand as thick as they can
                    if (zone == CoastStep.ISLET) fresh = clamp((CoastStep.distBlocks(d.shore[lz * d.width + lx]) * mpb - 10f) / 30f, 0f, 1f);
                    islet[k] = (byte) (zone == CoastStep.REEF_LEE ? QUIET : 1 + Math.round(99 * fresh));
                }
                rockP[k] = smooth(0.8f, 1.1f, sl);
                expo[k] = clamp(tpi / R, 0f, 1f) * clamp(sea * 4f + (eCol > 1500f ? 0.5f : 0f), 0f, 1f);
                TDBiome b = d.biomeIds != null ? TDBiome.byId(d.biomeIds[lz][lx]) : null;
                biome[k] = b;
                zone(zones, zoneCount, x, z, k, b);
                ground[k] = HeightConverter.convertToMinecraftHeight(d.heightmap[lz][lx]) - 1;

                // wetness: saturation by the topographic wetness index (TOPMODEL: ground saturates where
                // ln(a / tan b) passes a threshold that falls as the climate gets wetter), and the water table
                // beside rivers, lakes and the sea (height above the water)
                int wi = (z - wz0) * NW + (x - wx0);
                float dBlocks = dist[wi] / 3f;
                float table = 0f;
                if (wLevel[wi] != NO_WATER_Y && dBlocks <= riparian) {
                    table = 1f - clamp((eCol - wLevel[wi]) / Math.max(4f, mpb), 0f, 1f);
                }
                if (sea > 0.25f && eCol <= seaTable) table = Math.max(table, 1f - clamp(eCol / seaTable, 0f, 1f));
                float tw = gTwi[i00] * w00 + gTwi[i10] * w10 + gTwi[i01] * w01 + gTwi[i11] * w11;
                twi[k] = tw;
                float wv = 1f - (1f - saturation(tw, dry[k])) * (1f - table);
                if (rockP[k] > 0.5f) wv *= 0.3f;
                // wetland biomes are wet ground by definition (the classifier saw the basin or the fen)
                if (b != null) wv = Math.max(wv, wetBiome(b));
                w[k] = clamp(wv, 0f, 1f);

                float sv = smooth(0.05f, 0.25f, sea) * (1f - smooth(Math.max(2f, mpb), Math.max(4f, 2f * mpb), eCol));
                if (b != null) sv = Math.max(sv, saltBiome(b));
                // an islet carries a lens of fresh water under its middle (Laura on Majuro: fresh up to 30 m from the lagoon's shore)
                if (fresh > 0f) sv *= 1f - 0.9f * fresh;
                sal[k] = sv;

                if (d.water != null && d.water[lz][lx] != HeightmapData.NO_WATER) {
                    waterTop[k] = HeightConverter.convertToMinecraftHeight(d.water[lz][lx]) - 1;
                    current[k] = d.flow != null ? d.flow[lz][lx] & 0xff : 0;
                } else {
                    waterTop[k] = NO_WATER_Y;
                }
            }
        }
        return true;
    }

    /**
     * The column's zone and its mix with the neighbouring zone, from the biomes on two rings round it. A biome
     * without a zone of its own (coast, cliff, azonal landform, sea) takes the commonest zone on the rings.
     */
    private void zone(FloraZones zones, int[] count, int x, int z, int k, TDBiome own) {
        int zo = zones.zoneOf(own);
        java.util.Arrays.fill(count, 0);
        for (int[] o : ZONE_RING) {
            HeightmapData d = tile(x + o[0], z + o[1]);
            if (d == null || d.biomeIds == null) continue;
            int px = x + o[0], pz = z + o[1];
            int lx = px - ((px >> tileShift) << tileShift), lz = pz - ((pz >> tileShift) << tileShift);
            count[zones.zoneOf(TDBiome.byId(d.biomeIds[lz][lx]))]++;
        }
        int best = FloraZones.ANY, bestN = 0;
        for (int i = 1; i < count.length; i++) {
            if (i != zo && count[i] > bestN) {
                bestN = count[i];
                best = i;
            }
        }
        if (zo == FloraZones.ANY) {
            // the commonest zonal biome round the column decides
            int zn = bestN > 0 ? best : FloraZones.ANY;
            zoneA[k] = (byte) zn;
            zoneB[k] = (byte) zn;
            zoneMix[k] = 0f;
            return;
        }
        zoneA[k] = (byte) zo;
        zoneB[k] = (byte) (bestN > 0 ? best : zo);
        zoneMix[k] = bestN > 0 ? Math.min(0.5f, bestN / (float) (ZONE_RING.length + ZONE_OWN)) : 0f;
    }

    private static void relax(int[] dist, int[] level, int i, int j, int step) {
        int nd = dist[j] + step;
        if (nd < dist[i]) {
            dist[i] = nd;
            level[i] = level[j];
        }
    }

    /** Warming (deg C) per unit of ln(heat load / level ground): about -0.8 C on a 30 deg pole-facing slope at 45 deg. */
    static final float HEAT_T = 2f;
    /** Effective precipitation ~ exp(-HEAT_P ln(heat load ratio)): pole-facing slopes keep more water. */
    static final float HEAT_P = 0.3f;
    /** Wetness index at which ground saturates in a dry and a very wet climate, and the width of the transition. */
    static final float TWI_SAT_DRY = 12f, TWI_SAT_WET = 9.5f, TWI_SAT_W = 1.5f;

    /**
     * Share of the year the ground is saturated, from its wetness index and the climate's moisture index {@code dry}
     * (precipitation over the Koppen dryness limit): in TOPMODEL the saturation deficit of a place is the catchment
     * mean less m (TWI - mean), so the index at which ground saturates falls as the climate gets wetter.
     */
    static float saturation(float twi, float dry) {
        float c = TWI_SAT_DRY + (TWI_SAT_WET - TWI_SAT_DRY) * smooth(1f, 3f, dry);
        return smooth(c - TWI_SAT_W, c + TWI_SAT_W, twi) * smooth(0.4f, 1f, dry);
    }

    /** ln(heat load / level ground) of column (x, z), the slope taken across {@code hs} blocks either side (~30 m). */
    private float heatLoad(int x, int z, int hs, double lat, double xM, double zM) {
        float e = groundM(x + hs, z), wv = groundM(x - hs, z), s = groundM(x, z + hs), n = groundM(x, z - hs);
        if (Float.isNaN(e + wv + s + n)) return 0f;
        float gx = (e - wv) / (2 * hs * mpb), gz = (s - n) / (2 * hs * mpb);
        return TopoIndex.heatLoadLog(lat, gx, gz, xM, zM);
    }

    private float groundM(int x, int z) {
        HeightmapData d = tile(x, z);
        if (d == null) return Float.NaN;
        return d.heightmap[z - ((z >> tileShift) << tileShift)][x - ((x >> tileShift) << tileShift)];
    }

    static float wetBiome(TDBiome b) {
        return switch (b) {
            case PEAT_BOG, FEN, STRING_BOG, PALSA_MIRE, BLACK_SPRUCE_MUSKEG, BOFEDAL -> 0.75f;
            case FRESHWATER_MARSH, REED_BED, DEEPWATER_SWAMP, ALDER_CARR, NIPA_PALM_SWAMP, MANGROVE_FOREST -> 0.85f;
            case WET_MEADOW, FLOODED_GRASSLAND, FLOODED_SAVANNA, PRAIRIE_POTHOLES, WET_SEDGE_TUNDRA,
                 TUSSOCK_SEDGE_MEADOW, RIPARIAN_FOREST, BOTTOMLAND_HARDWOOD_FOREST, MURUNDU_SAVANNA -> 0.6f;
            case TUSSOCK_TUNDRA, LONGLEAF_PINE_FLATWOODS -> 0.5f;
            case DESERT_PALM_OASIS -> 0.7f;
            default -> 0f;
        };
    }

    static float saltBiome(TDBiome b) {
        return switch (b) {
            case SALT_MARSH, TIDAL_MUDFLATS, SALT_FLATS, MANGROVE_FOREST, NIPA_PALM_SWAMP -> 0.7f;
            case SALINE_STEPPE, CHENOPOD_SHRUBLAND, TAKYR_CLAY_PAN -> 0.45f;
            default -> 0f;
        };
    }

    static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }

    static float smooth(float a, float b, float x) {
        float u = clamp((x - a) / (b - a), 0f, 1f);
        return u * u * (3f - 2f * u);
    }
}
