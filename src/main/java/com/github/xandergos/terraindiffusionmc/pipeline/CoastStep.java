package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;

/**
 * Beaches and coasts of {@link com.github.xandergos.terraindiffusionmc.world.WorldCoast#BEACHES coast
 * version 1}: the last height step of a tile (after the rivers and the ground detail), plus the per-column
 * shore zones that the shore surface rule, the coastal plants and the biome override read.
 *
 * <h2>What it does</h2>
 * <ol>
 *   <li><b>Shore analysis</b> on the native (30 m) elevation window the tile already fetched for its landform
 *   metrics: signed distance to the sea, and for every native sea pixel on the shore the seaward normal, a
 *   wave exposure {@code E} (rays over open water in 16 directions, weighted by a frozen wave and wind
 *   climate, {@link #WIND_V1}), the onshore-wind share {@code U} (sand is blown inland only by onshore winds)
 *   and how open the shore is (coves score low). Shore values are smoothed along the shore with a 2-D
 *   normalised Gaussian, and every pixel near the shore takes the values of its nearest shore pixel.</li>
 *   <li><b>Cross-shore profile</b> in metres from those values (Wright and Short beach states, the
 *   equilibrium beach face, berm, dry beach, an asymmetric foredune ridge; or a steep shingle face and a
 *   storm ridge on cold coasts), composed with the ground by one continuous formula: the sea cuts the
 *   beach into the land by at most {@link #CUT_MAX} metres (beaches narrow to nothing at the foot of
 *   hills and under cliffs), the dune is built on top, and the shallow sea floor in front of a beach is
 *   raised towards the equilibrium (Dean) profile but never above one block of water.</li>
 *   <li><b>Block quanta</b>: heights become blocks of {@code 30/scale} metres, so the whole beach (0..3 m
 *   above the sea at scale 8) is one level with the water; only the dune toe, the foredune and shingle
 *   ridges rise above it. Dune undulations are at least 60 m long and lone one-block bumps and pits on the
 *   dunes are levelled with their neighbours.</li>
 * </ol>
 *
 * <h2>Seams</h2>
 * Everything is a pure function of world position: the reach budget keeps every value inside the native
 * window ({@link LandformMetrics#PAD} = 34 px past the tile): profile reach {@link #REACH_PX} (13 px) +
 * smoothing {@link #SMOOTH_R} (7 px) + rays {@link #RAY_PX} (12 px) = 32 px; the disc of the openness
 * term ({@link #DISC_R}, 12 px) and the normal (6 px) fit as well. Block-level shore distance comes from an
 * exact distance transform of the tile's smooth upsampled elevation (48 blocks of margin), used only within
 * {@link #BLOCK_SDF_MAX} blocks of the shore. Height clean-up reads neighbours from the tile's one-block
 * ring, which holds the same values in both tiles.
 *
 * <p>Only water that is joined to the sea has a shore: ground below sea level that is shut off from it
 * ({@link #dips}) is left as it is, with the biome it has.
 *
 * <p>Rivers: columns with river or lake water are never touched, and the profile fades out within a few
 * blocks of them, so banks never sink below the water beside them. River channels are not moved.
 */
public final class CoastStep {
    private CoastStep() {
    }

    // ---- zones (low 5 bits of a zone word) ----
    public static final int NONE = 0, NEARSHORE = 1, FORESHORE = 2, WRACK = 3, BACKSHORE = 4, DUNE_TOE = 5,
            DUNE_SEA = 6, DUNE_CREST = 7, DUNE_LEE = 8, GREY_DUNE = 9, SHRUB = 10,
            SHINGLE_FACE = 11, SHINGLE_RIDGE = 12, SHINGLE_BACK = 13;
    /** An atoll's islet, all of it; and from {@link #REEF_FRONT} on the parts of a reef under water ({@link Reefs}): their two bits of climate say how open they are to the waves (3 most), and their distance is the depth in metres ({@link #reefDepth}), on the flat, which has hardly any, the share of living coral ({@link #reefCoral}). {@link #REEF_LEE}: the quiet strip between an islet and the lagoon. */
    public static final int ISLET = 14, REEF_FRONT = 17, REEF_GROOVE = 18, REEF_CREST = 19, REEF_FLAT = 20, REEF_BACK = 21, REEF_HEAD = 22, REEF_FLOOR = 23, REEF_LEE = 24;
    /** Metre worlds: gravel and frost-shattered stone before frozen coasts, in the biome of the land behind ({@link #strand}). */
    public static final int FROST_STRAND = 16;
    /** Climate of the shore (2 bits from bit 5). */
    public static final int CL_TEMPERATE = 0, CL_TROPICAL = 1, CL_COLD = 2, CL_ARID = 3;
    public static final int BIT_SHINGLE = 1 << 7, BIT_VOLCANIC = 1 << 8;
    /** Bits 9-15: distance from the shore in blocks (0..127). */
    public static final int DIST_SHIFT = 9;

    public static int zone(int word) {
        return word & 31;
    }

    public static int climate(int word) {
        return (word >> 5) & 3;
    }

    /** Climate class of a shore of mean temperature {@code t} (degC) and dryness {@code dry} (precipitation over demand). */
    static int climateClass(float t, float dry) {
        return t < -6f ? CL_COLD : t >= 21.5f && dry >= 0.8f ? CL_TROPICAL : dry < 0.45f ? CL_ARID
                : t < 8f ? CL_COLD : CL_TEMPERATE;
    }

    public static int distBlocks(int word) {
        return (word >>> DIST_SHIFT) & 127;
    }

    /** Depth (m) of a reef under water; -1 where the word does not hold one: on the flat, and outside a reef. */
    public static int reefDepth(int word) {
        int zone = zone(word);
        return zone < REEF_FRONT || zone > REEF_LEE || onFlat(zone) ? -1 : distBlocks(word);
    }

    /** How much of a reef's flat is living coral, in percent; -1 everywhere else. */
    public static int reefCoral(int word) {
        return onFlat(zone(word)) ? distBlocks(word) : -1;
    }

    static boolean onFlat(int zone) {
        return zone == REEF_FLAT || zone == REEF_LEE;
    }

    /** Whether a zone is dry shore (beach, dunes, shingle) rather than sea or inland. */
    public static boolean isBeach(int zone) {
        return zone >= FORESHORE && zone <= DUNE_LEE || zone >= SHINGLE_FACE && zone <= SHINGLE_BACK || zone == FROST_STRAND;
    }

    // ---- reach budget (native pixels) ----
    static final int REACH_PX = 13;
    static final int SMOOTH_R = 7;
    static final float SMOOTH_SIGMA = 3f;
    static final int RAY_PX = 12;
    static final int DISC_R = 12;
    static final int NORMAL_R = 6;
    static final int BLOCK_SDF_MAX = 40;
    /** Deepest cut of the beach into rising ground (m). */
    static final float CUT_MAX = 6f;
    /** Profile reach inland (m) beyond which nothing changes. */
    static final float REACH_M = REACH_PX * 30f;
    static final float OFFSHORE_M = 300f;

    /**
     * Frozen wave and wind climate of coast version 1, as the share of waves and onshore winds coming from
     * each of 16 directions (index k: the direction from the shore out to sea, angle k * 22.5 degrees from
     * +X towards +Z): 85 % westerlies spread within 70 degrees of west, 15 % from anywhere. Changing it
     * changes the beaches of existing worlds: only with a new coast version.
     */
    static final float[] WIND_V1 = windV1();

    private static float[] windV1() {
        float[] w = new float[16];
        float sum = 0f;
        for (int k = 0; k < 16; k++) {
            double a = k * Math.PI / 8;
            // angle between the ray (towards the sea) and west (-X): waves from the west hit west-facing shores
            double off = Math.abs(Math.atan2(Math.sin(a), -Math.cos(a)));
            float westerly = off <= Math.toRadians(70) + 1e-6 ? 1f : 0f;
            w[k] = westerly;
            sum += westerly;
        }
        for (int k = 0; k < 16; k++) w[k] = 0.85f * w[k] / sum + 0.15f / 16f;
        return w;
    }

    private static final float[] COS = new float[16], SIN = new float[16];

    static {
        for (int k = 0; k < 16; k++) {
            COS[k] = (float) Math.cos(k * Math.PI / 8);
            SIN[k] = (float) Math.sin(k * Math.PI / 8);
        }
    }

    // noises: hummock-free undulation of the dune (60 m), crest height along the shore (400 m), sediment (2 km)
    private static final FastNoiseLite N_DUNE = noise(41_101, 1f / 60f, 2);
    private static final FastNoiseLite N_CREST = noise(41_102, 1f / 400f, 2);
    private static final FastNoiseLite N_SED = noise(41_103, 1f / 2000f, 2);

    private static FastNoiseLite noise(int seed, float freq, int oct) {
        FastNoiseLite n = new FastNoiseLite(seed);
        n.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        n.SetFractalType(FastNoiseLite.FractalType.FBm);
        n.SetFractalOctaves(oct);
        n.SetFrequency(freq);
        return n;
    }

    /** Timing of the last calls (ns), for the tools. */
    public static final long[] TIMES = new long[8];

    /** Shore zones of a tile (H x W, row-major), or null when the tile has no coast. */
    public record Result(short[] zones, int height, int width) {
        /**
         * Biome override of coast version 1: beach and dune columns become sandy (or shingle / black sand)
         * beach; columns the classifier made wetland (mangrove, salt marsh, mud flats) keep their biome and
         * lose their zone (their plants and ground are the wetland's).
         */
        public void overrideBiomes(short[] biomes) {
            for (int i = 0; i < zones.length; i++) {
                int w = zones[i];
                int z = zone(w);
                if (z == NONE || z == FROST_STRAND) continue;
                com.github.xandergos.terraindiffusionmc.worldgen.TDBiome b =
                        com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.byId(biomes[i]);
                if (b == com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.MANGROVE_FOREST
                        || b == com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.SALT_MARSH
                        || b == com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.TIDAL_MUDFLATS
                        || b == com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.FRESHWATER_MARSH
                        // (since the deltas: an older world keeps the beaches it has)
                        || com.github.xandergos.terraindiffusionmc.world.WorldDeltas.all() && (b == com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.REED_BED
                        || b == com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.NIPA_PALM_SWAMP)) {
                    zones[i] = 0;
                    continue;
                }
                if (z < FORESHORE || z == GREY_DUNE || z == SHRUB) continue;
                com.github.xandergos.terraindiffusionmc.worldgen.TDBiome nb;
                if ((w & BIT_SHINGLE) != 0) {
                    nb = (w & BIT_VOLCANIC) != 0 ? com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.BLACK_SAND_BEACH
                            : com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.SHINGLE_BEACH;
                } else {
                    nb = (w & BIT_VOLCANIC) != 0 ? com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.BLACK_SAND_BEACH
                            : com.github.xandergos.terraindiffusionmc.worldgen.TDBiome.SANDY_BEACH;
                }
                biomes[i] = nb.id();
            }
        }
    }

    /**
     * Applies the shore profile to a tile's final elevation and returns its shore zones.
     *
     * @param elev     final elevation (m) of the tile plus a one-block ring, (H+2) x (W+2), changed in place
     * @param water    river and lake water surface (m) on the same grid, or null
     * @param up       smooth upsampled elevation (m) the tile was cropped from (coastline as drawn)
     * @param upR0     row of {@code up} holding block row {@code i1 - 1}; {@code upC0} likewise for columns
     * @param nat      native elevation window (m), {@code nH x nW}, first pixel at native row {@code ni0}, column {@code nj0}
     * @param climate  tile climate (4, H, W): temperature, temperature SD x 100, precipitation, precipitation CV
     * @param i1       first block row (Z) of the tile; {@code j1} first block column (X)
     * @return the zones, or null when there is no sea near the tile
     */
    public static Result apply(float[] elev, short[] water, float[][] up, int upR0, int upC0,
                               float[] nat, int nH, int nW, int ni0, int nj0,
                               float[] climate, int H, int W, int i1, int j1, int scale) {
        return apply(elev, water, up, upR0, upC0, nat, nH, nW, ni0, nj0, climate, climate, H, W, i1, j1, scale, null, null, null);
    }

    /**
     * Elevations beyond this many metres from sea level count alike when the shore is smoothed,
     * so a cliff does not pull the smoothed shoreline out to sea (nor a deep trench pull it inland).
     */
    static final float COAST_CAP = 8f;

    /** Gaussian weights (sigma 0.8 px) at offsets -2..2: about one model pixel of blur. */
    private static final float[] COAST_BLUR = coastBlur();

    private static float[] coastBlur() {
        float[] k = new float[5];
        float sum = 0f;
        for (int i = 0; i < 5; i++) sum += k[i] = (float) Math.exp(-0.5 * (i - 2) * (i - 2) / (0.8 * 0.8));
        for (int i = 0; i < 5; i++) k[i] /= sum;
        return k;
    }

    /**
     * The side of the shore each native pixel lies on as the blocks are drawn, below 0 for the sea: the elevation
     * capped at {@link #COAST_CAP} either side of the sea and blurred by about one pixel. The smoothed shoreline of a
     * tile and the rivers' mouths both follow it.
     */
    public static float[][] shoreSide(float[][] nat, int nH, int nW) {
        float[][] tmp = new float[nH][nW], blurred = new float[nH][nW];
        for (int r = 0; r < nH; r++) {
            for (int c = 0; c < nW; c++) {
                float v = 0f;
                for (int k = 0; k < 5; k++) {
                    float e = nat[r][Math.max(0, Math.min(nW - 1, c + k - 2))];
                    v += COAST_BLUR[k] * Math.max(-COAST_CAP, Math.min(COAST_CAP, e));
                }
                tmp[r][c] = v;
            }
        }
        for (int r = 0; r < nH; r++) {
            for (int c = 0; c < nW; c++) {
                float v = 0f;
                for (int k = 0; k < 5; k++) v += COAST_BLUR[k] * tmp[Math.max(0, Math.min(nH - 1, r + k - 2))][c];
                blurred[r][c] = v;
            }
        }
        return blurred;
    }

    /** Longest patch of ground below sea level, in native pixels, that is a dip in the land when no water joins it to the sea. */
    static final int DIP_PX = 32;

    /**
     * Marks the dips of the native window {@code nat} (first pixel at row {@code i0}, column {@code j0}): patches of
     * ground below sea level, at most {@link #DIP_PX} long, that are shut off from the sea. They have no beach. Null
     * when there are none. The same from every window: a short piece at the edge is looked at in a wider one.
     */
    static boolean[] dips(WorldPipeline p, float[] nat, int i0, int j0, int h, int w) {
        boolean[] out = new boolean[h * w];
        int found = patches(nat, h, w, out);
        if ((found & 2) != 0) {
            int m = DIP_PX, hh = h + 2 * m, ww = w + 2 * m;
            boolean[] wide = new boolean[hh * ww];
            found = patches(p.get(i0 - m, j0 - m, i0 + h + m, j0 + w + m, false)[0], hh, ww, wide) & 1;
            for (int r = 0; r < h; r++) System.arraycopy(wide, (r + m) * ww + m, out, r * w, w);
        }
        return (found & 1) != 0 ? out : null;
    }

    /** Marks the short patches below sea level that lie whole in {@code z}; 1 if there are any, plus 2 if the edge cuts a short piece. */
    public static int patches(float[] z, int h, int w, boolean[] dip) {
        boolean[] seen = new boolean[h * w];
        int[] q = new int[h * w];
        int found = 0;
        for (int s = 0; s < h * w; s++) {
            if (seen[s] || z[s] >= 0f) continue;
            int head = 0, tail = 0, r0 = h, r1 = 0, c0 = w, c1 = 0;
            q[tail++] = s;
            seen[s] = true;
            while (head < tail) {
                int x = q[head++], r = x / w, c = x - r * w;
                r0 = Math.min(r0, r);
                r1 = Math.max(r1, r);
                c0 = Math.min(c0, c);
                c1 = Math.max(c1, c);
                for (int a = Math.max(0, r - 1); a <= Math.min(h - 1, r + 1); a++)
                    for (int b = Math.max(0, c - 1); b <= Math.min(w - 1, c + 1); b++) {
                        int y = a * w + b;
                        if (!seen[y] && z[y] < 0f) {
                            seen[y] = true;
                            q[tail++] = y;
                        }
                    }
            }
            if (Math.max(r1 - r0, c1 - c0) >= DIP_PX) continue;
            if (r0 == 0 || c0 == 0 || r1 == h - 1 || c1 == w - 1) {
                found |= 2;
                continue;
            }
            found |= 1;
            for (int k = 0; k < tail; k++) dip[q[k]] = true;
        }
        return found;
    }

    /** The upsampled ground with the dips level with the sea, so that it has no shore there. */
    private static float[][] withoutDips(float[][] up, int row0, int col0, float[] nat, int nH, int nW, boolean[] dips, int scale) {
        float[][] out = new float[up.length][];
        for (int r = 0; r < up.length; r++) {
            out[r] = up[r];
            int i = Math.floorDiv(row0 + r, scale);
            if (i < 1 || i >= nH - 1) continue;
            for (int c = 0; c < up[r].length; c++) {
                int j = Math.floorDiv(col0 + c, scale), p = i * nW + j;
                if (up[r][c] >= 0f || j < 1 || j >= nW - 1) continue;
                boolean dip = dips[p], sea = !dip && nat[p] < 0f;
                if (!dip && !sea)
                    for (int a = p - nW; a <= p + nW; a += nW)
                        for (int b = a - 1; b <= a + 1; b++) {
                            dip |= dips[b];
                            sea |= nat[b] < 0f && !dips[b];
                        }
                if (!dip || sea) continue;
                if (out[r] == up[r]) out[r] = up[r].clone();
                out[r][c] = 0f;
            }
        }
        return out;
    }

    /**
     * As above; {@code lagoon} (null for none) marks the native pixels of the window that are lagoon water behind a
     * barrier island ({@link BarrierIslands}): their shores are fetch-limited, so they get little wave exposure
     * (narrow beaches, no foredune facing the lagoon). {@code dips} (null for none) marks the ground below sea level
     * that is not joined to the sea ({@link #dips}): it has no shore. {@code climate} shapes the ground; {@code living}
     * is the climate the biomes read, and gives the climate class of the zones ({@link #climate(int)}: palms, berries,
     * coarse sand), so the plants of the beach match the land behind it. The two differ on planets only.
     * {@code router} (may be null) knows the brooks whose mouths a metre world keeps open.
     */
    public static Result apply(float[] elev, short[] water, float[][] up, int upR0, int upC0,
                               float[] nat, int nH, int nW, int ni0, int nj0,
                               float[] climate, float[] living, int H, int W, int i1, int j1, int scale, byte[] lagoon,
                               boolean[] dips, com.github.xandergos.terraindiffusionmc.hydro.RiverRouter router) {
        long t0 = System.nanoTime();
        if (scale < 2) return null;
        float blockM = 30f / scale;
        boolean metre = scale == com.github.xandergos.terraindiffusionmc.world.WorldScaleManager.METRE;
        // native pixels of the tile
        int ti0 = Math.floorDiv(i1, scale) - ni0, tj0 = Math.floorDiv(j1, scale) - nj0;
        int ti1 = Math.floorDiv(i1 + H - 1, scale) - ni0 + 1, tj1 = Math.floorDiv(j1 + W - 1, scale) - nj0 + 1;
        // region whose values the blocks read (one more pixel for bilinear sampling)
        int ri0 = Math.max(0, ti0 - REACH_PX - 2), rj0 = Math.max(0, tj0 - REACH_PX - 2);
        int ri1 = Math.min(nH, ti1 + REACH_PX + 2), rj1 = Math.min(nW, tj1 + REACH_PX + 2);
        boolean anySea = false, anyLand = false;
        for (int i = ri0; i < ri1; i++) {
            for (int j = rj0; j < rj1; j++) {
                if (nat[i * nW + j] < 0f && (dips == null || !dips[i * nW + j])) anySea = true; else anyLand = true;
            }
        }
        if (!anySea || !anyLand) {
            TIMES[0] += System.nanoTime() - t0;
            return null;
        }
        boolean[] sea = new boolean[nH * nW];
        for (int p = 0; p < nH * nW; p++) sea[p] = nat[p] < 0f && (dips == null || !dips[p]);
        if (dips != null) up = withoutDips(up, i1 - 1 - upR0 - ni0 * scale, j1 - 1 - upC0 - nj0 * scale, nat, nH, nW, dips, scale);

        // ---- shore pixels: sea pixels with a land neighbour, within reach + smoothing of the tile ----
        int qi0 = Math.max(1, ti0 - REACH_PX - SMOOTH_R - 3), qj0 = Math.max(1, tj0 - REACH_PX - SMOOTH_R - 3);
        int qi1 = Math.min(nH - 1, ti1 + REACH_PX + SMOOTH_R + 3), qj1 = Math.min(nW - 1, tj1 + REACH_PX + SMOOTH_R + 3);
        int[] qIndex = new int[nH * nW];
        java.util.Arrays.fill(qIndex, -1);
        int nq = 0;
        int[] qPix = new int[(qi1 - qi0) * (qj1 - qj0)];
        for (int i = qi0; i < qi1; i++) {
            for (int j = qj0; j < qj1; j++) {
                int p = i * nW + j;
                if (!sea[p]) continue;
                boolean shore = false;
                for (int di = -1; di <= 1 && !shore; di++)
                    for (int dj = -1; dj <= 1; dj++)
                        if (!sea[(i + di) * nW + j + dj]) { shore = true; break; }
                if (!shore) continue;
                qIndex[p] = nq;
                qPix[nq++] = p;
            }
        }
        if (nq == 0) {
            TIMES[0] += System.nanoTime() - t0;
            return null;
        }
        // raw shore values
        float[] qE = new float[nq], qU = new float[nq], qOpen = new float[nq], qBack = new float[nq];
        float gsig = 2f;
        for (int q = 0; q < nq; q++) {
            int p = qPix[q], i = p / nW, j = p % nW;
            // seaward normal: gradient of a Gaussian-weighted sea fraction
            float gx = 0f, gz = 0f;
            for (int di = -NORMAL_R; di <= NORMAL_R; di++) {
                int ii = i + di;
                if (ii < 0 || ii >= nH) continue;
                for (int dj = -NORMAL_R; dj <= NORMAL_R; dj++) {
                    int jj = j + dj;
                    if (jj < 0 || jj >= nW || !sea[ii * nW + jj]) continue;
                    float w = (float) Math.exp(-(di * di + dj * dj) / (2 * gsig * gsig));
                    gx += w * dj;
                    gz += w * di;
                }
            }
            float gl = (float) Math.sqrt(gx * gx + gz * gz);
            float nx = gl > 1e-6f ? gx / gl : 0f, nz = gl > 1e-6f ? gz / gl : 0f;
            // regional openness: sea fraction within DISC_R
            int sc = 0, ac = 0;
            for (int di = -DISC_R; di <= DISC_R; di++) {
                int ii = i + di;
                if (ii < 0 || ii >= nH) continue;
                for (int dj = -DISC_R; dj <= DISC_R; dj++) {
                    int jj = j + dj;
                    if (jj < 0 || jj >= nW || di * di + dj * dj > DISC_R * DISC_R) continue;
                    ac++;
                    if (sea[ii * nW + jj]) sc++;
                }
            }
            float disc = ac > 0 ? (float) sc / ac : 0.5f;
            float regional = clamp01((disc - 0.25f) / 0.45f);
            float num = 0f, numWind = 0f, den = 0f, openNum = 0f, openDen = 0f;
            for (int k = 0; k < 16; k++) {
                float c = COS[k] * nx + SIN[k] * nz;   // ray direction (dx = cos, dz = sin) against the normal
                if (c <= 0f) continue;
                float len = RAY_PX;
                for (float s = 0.5f; s <= RAY_PX; s += 0.5f) {
                    int ii = Math.round(i + SIN[k] * s), jj = Math.round(j + COS[k] * s);
                    if (ii < 0 || jj < 0 || ii >= nH || jj >= nW) break;
                    if (!sea[ii * nW + jj]) { len = s; break; }
                }
                boolean free = len >= RAY_PX;
                float f = free ? 0.55f + 0.45f * regional : 0.5f * len / RAY_PX;
                float wave = 0.55f * WIND_V1[k] + 0.45f / 16f;
                num += wave * c * f;
                numWind += WIND_V1[k] * c;
                den += c / 16f;
                openNum += c * (free ? 1f : 0f);
                openDen += c;
            }
            // a straight open shore facing the westerlies scores about 1.66 before scaling
            qE[q] = den > 0f ? clamp01(num / den / 1.66f) : 0f;
            qU[q] = Math.max(0.3f, Math.min(1f, numWind / 0.70f));
            qOpen[q] = openDen > 0f ? openNum / openDen : 0f;
            if (lagoon != null && lagoon[p] != 0) {
                // a lagoon: only short, fetch-limited waves reach this shore
                qE[q] *= 0.2f;
                qOpen[q] *= 0.3f;
            }
            float back = 0f;
            for (int di = -2; di <= 2; di++) {
                int ii = i + di;
                if (ii < 0 || ii >= nH) continue;
                for (int dj = -2; dj <= 2; dj++) {
                    int jj = j + dj;
                    if (jj < 0 || jj >= nW) continue;
                    back = Math.max(back, nat[ii * nW + jj]);
                }
            }
            qBack[q] = back;
        }
        long tA = System.nanoTime(); TIMES[2] += tA - t0;
        // smoothed shore values (2-D normalised Gaussian over shore pixels), computed when first asked for
        float[] sE = new float[nq], sU = new float[nq], sOpen = new float[nq], sBack = new float[nq];
        boolean[] sDone = new boolean[nq];

        // ---- per native pixel of the region: signed distance (px) and its nearest shore pixel ----
        int RH = ri1 - ri0, RW = rj1 - rj0;
        float[] dn = new float[RH * RW];
        int[] nearQ = new int[RH * RW];
        // exact distance transforms with nearest-pixel indices over the native window
        boolean[] isSea = sea, isLand = new boolean[nH * nW], isQ = new boolean[nH * nW];
        for (int p = 0; p < nH * nW; p++) { isLand[p] = !sea[p]; isQ[p] = qIndex[p] >= 0; }
        float[] dSea = new float[nH * nW], dLand = new float[nH * nW], dQ = new float[nH * nW];
        int[] iQ = new int[nH * nW];
        edtIdx(isSea, nH, nW, dSea, null);     // distance to the nearest sea pixel
        edtIdx(isLand, nH, nW, dLand, null);   // distance to the nearest land pixel
        edtIdx(isQ, nH, nW, dQ, iQ);           // nearest shore pixel
        for (int i = ri0; i < ri1; i++) {
            for (int j = rj0; j < rj1; j++) {
                int p = i * nW + j;
                int r = (i - ri0) * RW + (j - rj0);
                dn[r] = sea[p] ? -((float) Math.sqrt(dLand[p]) - 0.5f) : (float) Math.sqrt(dSea[p]) - 0.5f;
                int bq = dQ[p] < 1e11f ? qIndex[iQ[p]] : -1;
                nearQ[r] = bq;
                if (bq >= 0 && !sDone[bq]) smooth(bq, qPix, qIndex, nW, nH, qE, qU, qOpen, qBack, sE, sU, sOpen, sBack, sDone);
            }
        }
        // per native pixel parameter planes (and the slow noises, sampled once per native pixel)
        float[] pE = new float[RH * RW], pU = new float[RH * RW], pOpen = new float[RH * RW], pBack = new float[RH * RW];
        float[] pSed = new float[RH * RW], pCrest = new float[RH * RW], pVolc = new float[RH * RW];
        for (int r = 0; r < RH * RW; r++) {
            float mx = (nj0 + rj0 + r % RW + 0.5f) * 30f, mz = (ni0 + ri0 + r / RW + 0.5f) * 30f;
            if (Math.abs(dn[r]) <= REACH_PX + 2) {
                pSed[r] = N_SED.GetNoise(mx, mz);
                pCrest[r] = N_CREST.GetNoise(mx, mz);
                pVolc[r] = BiomeClassifier.blackSand(mx, mz) ? 1f : 0f;
            }
            int q = nearQ[r];
            if (q < 0) { pE[r] = 0f; pU[r] = 0.3f; pOpen[r] = 0f; pBack[r] = 99f; continue; }
            pE[r] = sE[q]; pU[r] = sU[q]; pOpen[r] = sOpen[q]; pBack[r] = sBack[q];
        }

        long tB = System.nanoTime(); TIMES[3] += tB - tA;
        // ---- block-level shore distance near the shore: exact EDT of the drawn coastline ----
        int uH = up.length, uW = up[0].length;
        float[] edLand = chamfer(up, uH, uW, true), edSea = chamfer(up, uH, uW, false);

        // ---- river protection: distance (blocks) to the nearest water column of the ring grid ----
        int BH = H + 2, BW = W + 2;
        float[] riverD = waterDistance(water, BH, BW);

        long tC = System.nanoTime(); TIMES[4] += tC - tB;
        float[] brooks = metre ? PlanetCliffs.riverDistance(router, nat, nH, nW, ni0, nj0, ni0 + ri0, nj0 + rj0, RH, RW, 0, 0, RH, RW) : null;

        // ---- the profile, per block of the tile plus ring ----
        float[] out = elev.clone();
        short[] zw = new short[H * W];
        float[] xs = new float[BH * BW];
        float[] dunePart = new float[BH * BW];   // 1 inside the dune band (for the clean-up)
        float[] wbs = new float[BH * BW], kks = new float[BH * BW];
        int sea0 = 0;
        int n = H * W;
        Lerp4 lw = new Lerp4();
        for (int r = 0; r < BH; r++) {
            int bz = i1 - 1 + r;
            for (int c = 0; c < BW; c++) {
                int bx = j1 - 1 + c;
                int idx = r * BW + c;
                float g = elev[idx];
                xs[idx] = Float.NaN;
                // native coordinates of the block centre
                float u = ExactPlaces.pixel(bz, scale, ni0) - ri0, v = ExactPlaces.pixel(bx, scale, nj0) - rj0;
                lw.set(RH, RW, u, v);
                float dnat = lw.of(dn);
                if (dnat > REACH_PX + 1 || dnat < -(OFFSHORE_M / 30f + 1)) continue;
                // block distance
                int ur = upR0 + r, uc = upC0 + c;
                float db;
                if (ur >= 0 && uc >= 0 && ur < uH && uc < uW) {
                    int ui = ur * uW + uc;
                    db = up[ur][uc] >= 0f ? edLand[ui] - 0.5f : -(edSea[ui] - 0.5f);
                } else {
                    db = dnat * scale;
                }
                float wBlend = smoothstep(BLOCK_SDF_MAX - 10, BLOCK_SDF_MAX, Math.abs(db));
                float x = (1f - wBlend) * db * blockM + wBlend * dnat * 30f;
                xs[idx] = x;
                float E = lw.of(pE), U = lw.of(pU);
                float open = lw.of(pOpen), back = lw.of(pBack);
                int ci = Math.max(0, Math.min(H - 1, r - 1)) * W + Math.max(0, Math.min(W - 1, c - 1));
                float t = climate != null ? climate[ci] : 12f;
                float p = climate != null ? Math.max(0f, climate[2 * n + ci]) : 800f;
                float dry = p / (20f * Math.max(t, 0f) + 140f);
                // weights: cliffs, frozen coasts, rivers
                float kc = 1f - smoothstep(15f, 35f, back);
                float kf = smoothstep(-7f, -5f, t);
                float kr = water == null ? 1f : smoothstep(1.5f, 6f, riverD[idx]);
                boolean wet = water != null && water[idx] != RiverCarver.NO_WATER;
                float K = wet ? 0f : kc * kf * kr;
                kks[idx] = K;
                // (a metre a block: what is left where the rule keeps out, in front of cliffs and on frozen coasts, is no plate)
                float keep = metre && !wet && g >= 0f && x > 0f ? kr * (1f - kc * kf) : 0f;
                float left = keep > 0f ? keep * Math.max(0f, strand(x, E, lw.of(pSed), N_DUNE.at(bx * (double) blockM, bz * (double) blockM)) - g) : 0f;
                // (a brook's mouth stays open, also one so narrow that its water is not drawn yet)
                if (left > 0f && brooks != null) left *= smoothstep(4f, 10f + 15f * left, lw.of(brooks));
                // (as cold as this the biomes' classifier has no beach either; not on a slope that stands over the strand)
                boolean frost = keep > 0f && K < 0.35f && t < -6f && x < ridge(E, lw.of(pSed)) + 10f + 10f * E && g < strand(x, E, lw.of(pSed), 0f) + 1.5f;
                if (frost && r >= 1 && r <= H && c >= 1 && c <= W) zw[(r - 1) * W + (c - 1)] = (short) (FROST_STRAND | CL_COLD << 5 | BIT_SHINGLE
                        | (lw.of(pVolc) > 0.5f ? BIT_VOLCANIC : 0) | Math.max(0, Math.min(127, Math.round(x / blockM))) << DIST_SHIFT);
                if (K <= 0f) {
                    if (left > 0f) out[idx] = g + left;
                    continue;
                }
                // sediment: shingle on cold coasts and on exposed rocky ones
                float sh = smoothstep(9f, 4f, t) + 0.3f * smoothstep(25f, 60f, back) * E
                        + 0.18f * lw.of(pSed);
                float s = smoothstep(0.4f, 0.6f, sh);
                float vegF = dry < 0.45f ? 0.7f : dry < 0.8f ? 0.85f : 1f;
                // ---- sand profile ----
                float Hb = 0.3f + 2.2f * E, Tp = 5f + 7f * E;
                float omega = Hb / (0.03f * Tp);
                float tanB = 0.02f + 0.15f / (1f + omega);
                float hb = 0.6f * Hb + 0.8f;
                float Wf = hb / tanB;
                float pocket = 0.3f + 0.7f * open;
                float Wb = Math.max(Wf + 10f, (40f + 90f * E) * pocket);
                float eF = smoothstep(0.12f, 0.4f, E);
                float Hd = (3f + 7f * U) * vegF * eF * (1f + 0.22f * lw.of(pCrest));
                float Wd = 40f + 8f * Hd;
                float xc = 0.33f * Wd;
                float HdLoc = x > Wb && x < Wb + Wd ? Hd + 0.12f * Hd * N_DUNE.at(bx * (double) blockM, bz * (double) blockM) : Hd;
                float zSand = compose(g, x, hb, tanB, Wf, Wb, HdLoc, Wd, xc);
                // ---- shingle profile ----
                float zSh = g;
                float xr = 0f;
                if (s > 0f) {
                    float tanS = 0.18f + 0.1f * E;
                    float hr = 4.4f + 2.2f * E;
                    xr = hr / tanS;
                    zSh = composeShingle(g, x, tanS, hr, xr);
                }
                float z = g + K * ((1f - s) * zSand + s * zSh - g) + left;
                // never land below the sea where the ground was land, never land out of the sea
                if (g >= 0f) z = Math.max(z, Math.min(g, 0.3f));
                else z = Math.min(z, g >= -1f ? g : -1f);
                out[idx] = z;
                wbs[idx] = (1f - s) * Wb + s * xr;
                if (s < 0.5f && x >= Wb - 4f && x <= Wb + Wd + 20f) dunePart[idx] = 1f;
                if (r >= 1 && r <= H && c >= 1 && c <= W) {
                    int clim = living == climate || living == null ? climateClass(t, dry) : climateClass(living[ci],
                            Math.max(0f, living[2 * n + ci]) / (20f * Math.max(living[ci], 0f) + 140f));
                    int zn;
                    float xp = x - Wb;
                    if (K < 0.35f) zn = NONE;
                    else if (s >= 0.5f) {
                        if (x < xr - blockM) zn = SHINGLE_FACE;
                        else if (x < xr + 2 * blockM) zn = SHINGLE_RIDGE;
                        else if (x < xr + 60f) zn = SHINGLE_BACK;
                        else if (x < xr + 100f) zn = SHRUB;
                        else zn = NONE;
                    } else {
                        if (x < Wf - 1.5f * blockM) zn = FORESHORE;
                        else if (x < Wf + 1.5f * blockM) zn = WRACK;
                        else if (x < Wb) zn = BACKSHORE;
                        else if (xp < 0.4f * xc) zn = DUNE_TOE;
                        else if (xp < 0.85f * xc) zn = DUNE_SEA;
                        else if (xp < xc + 0.25f * (Wd - xc)) zn = DUNE_CREST;
                        else if (xp < Wd) zn = DUNE_LEE;
                        else if (xp < Wd + 60f) zn = GREY_DUNE;
                        else if (xp < Wd + 100f) zn = SHRUB;
                        else zn = NONE;
                    }
                    // where the ground stays well above the profile (a bluff the cut cannot reach), the zone ends:
                    // no beach sand or dune grass on a steep slope
                    if (zn != NONE) {
                        float aim = s >= 0.5f ? targetShingle(x, 0.18f + 0.1f * E, 4.4f + 2.2f * E, xr)
                                : target(x, hb, tanB, Wf, Wb, HdLoc, Wd, xc);
                        boolean front = zn <= DUNE_CREST || zn == SHINGLE_FACE || zn == SHINGLE_RIDGE;
                        if (front ? z - aim > (zn <= BACKSHORE || zn == SHINGLE_FACE ? 1.5f : 2.5f)
                                : z > (s >= 0.5f ? 4.4f + 2.2f * E : HdLoc) + 8f) zn = NONE;
                    }
                    int word = zn | clim << 5 | (s >= 0.5f ? BIT_SHINGLE : 0)
                            | (lw.of(pVolc) > 0.5f ? BIT_VOLCANIC : 0)
                            | Math.max(0, Math.min(127, Math.round(x / blockM))) << DIST_SHIFT;
                    if (!frost) zw[(r - 1) * W + (c - 1)] = (short) word;
                }
            }
        }
        long tD = System.nanoTime(); TIMES[5] += tD - tC;
        // ---- block quanta: level lone one-block bumps and pits on the dunes (tile only) ----
        float[] fin = out.clone();
        for (int r = 1; r <= H; r++) {
            for (int c = 1; c <= W; c++) {
                int idx = r * BW + c;
                if (dunePart[idx] == 0f || out[idx] < 0f) continue;
                int L = level(out[idx], blockM);
                int hi = 0, eq = 0, lo = 0, maxLo = Integer.MIN_VALUE, minHi = Integer.MAX_VALUE;
                int[] nb = {idx - 1, idx + 1, idx - BW, idx + BW};
                for (int q : nb) {
                    int Ln = level(out[q], blockM);
                    if (Ln > L) { hi++; minHi = Math.min(minHi, Ln); }
                    else if (Ln < L) { lo++; maxLo = Math.max(maxLo, Ln); }
                    else eq++;
                }
                if (eq >= 2) continue;
                int target = lo >= 3 ? maxLo : hi >= 3 ? minHi : L;
                if (target != L && target >= 0) fin[idx] = target * blockM + 0.5f * blockM;
            }
        }
        // zones of columns whose final ground is under water (river mouths, cuts): nearshore or none
        for (int r = 1; r <= H; r++) {
            for (int c = 1; c <= W; c++) {
                int idx = r * BW + c, zi = (r - 1) * W + (c - 1);
                int word = zw[zi];
                if (word == 0 && Float.isNaN(xs[idx])) continue;
                boolean wet = water != null && water[idx] != RiverCarver.NO_WATER;
                if (wet) { zw[zi] = 0; continue; }
                if (fin[idx] < 0f) {
                    float x = xs[idx];
                    if (!Float.isNaN(x) && x > -OFFSHORE_M && kks[idx] >= 0.35f && !dip(dips, nW, nH, i1 - 1 + r, j1 - 1 + c, scale, ni0, nj0)) {
                        zw[zi] = (short) ((word & ~31 & ~(127 << DIST_SHIFT)) | NEARSHORE);
                        sea0++;
                    } else zw[zi] = 0;
                }
            }
        }
        System.arraycopy(fin, 0, elev, 0, elev.length);
        TIMES[1] += System.nanoTime() - t0;
        return new Result(zw, H, W);
    }

    private static boolean dip(boolean[] dips, int nW, int nH, int bz, int bx, int scale, int ni0, int nj0) {
        if (dips == null) return false;
        int i = Math.floorDiv(bz, scale) - ni0, j = Math.floorDiv(bx, scale) - nj0;
        return i >= 0 && j >= 0 && i < nH && j < nW && dips[i * nW + j];
    }

    /** Sand beach and foredune, composed with the ground g (m) at shore distance x (m). */
    static float compose(float g, float x, float hb, float tanB, float Wf, float Wb, float Hd, float Wd, float xc) {
        if (g < 0f) return offshore(g, x, 0.1f);
        float xb = Math.max(0f, x);
        float pb = Math.min(hb, 0.3f + xb * tanB) + Math.max(0f, xb - Wf) * 0.012f;
        float wCut = 1f - smoothstep(Wb, Wb + 12f, xb);
        float cut = Math.max(0f, smin(g - pb, CUT_MAX, 1.5f));
        float z1 = g - wCut * cut;
        float pd = target(x, hb, tanB, Wf, Wb, Hd, Wd, xc);
        float wDune = 1f - smoothstep(Wd, Wd + 40f, Math.max(0f, xb - Wb));
        return z1 + wDune * Math.max(0f, pd - z1);
    }

    /** Height (m) the sand profile aims for at shore distance x: berm and beach face, then the dune rising
     *  from the berm at the toe to the crest and falling to a slack behind. */
    static float target(float x, float hb, float tanB, float Wf, float Wb, float Hd, float Wd, float xc) {
        float xb = Math.max(0f, x);
        float xp = xb - Wb;
        if (xp <= 0f) return Math.min(hb, 0.3f + xb * tanB) + Math.max(0f, xb - Wf) * 0.012f;
        float pbW = Math.min(hb, 0.3f + Wb * tanB) + Math.max(0f, Wb - Wf) * 0.012f;
        if (xp <= xc) return pbW + (Hd - pbW) * smoothstep(0f, xc, xp);
        float slack = hb + 0.6f;
        return slack + (Hd - slack) * (1f - smoothstep(xc, Wd, xp));
    }

    /**
     * The strand of a metre world where the rule for beaches keeps out, in front of cliffs and on frozen coasts: gravel and stones split
     * by the frost. With larger blocks it is one level with the water; at a metre a block the model's ground would lie there as a
     * plate, some decimetres over the sea for tens of metres. From the water it rises by the same law as the sand of {@link #apply},
     * for stuff that sinks five times as fast: 1 in 8 where hardly a wave comes, 1 in 12 in the open. As high as waves run up it ends in the
     * low ridge that storms pile up, and falls 1 in 40 to the land behind. (Law and numbers are chosen, no source was opened.)
     *
     * @param sed  how coarse the beach is, -1 to 1
     * @param wave slow noise, -1 to 1, so that the steps of a block do not run as straight as the shore
     */
    static float strand(float x, float E, float sed, float wave) {
        float top = 0.6f * (0.3f + 2.2f * E) + 0.8f, foot = ridge(E, sed);
        return (x < foot ? x * top / foot : top - Math.max(0f, x - foot - 10f - 10f * E) / 40f) + 0.3f * wave * Math.min(1f, x / 20f);
    }

    /** Metres from the water to the ridge of the {@link #strand}. */
    private static float ridge(float E, float sed) {
        float Hb = 0.3f + 2.2f * E, Tp = 5f + 7f * E, sinks = 0.15f * (1f + 0.35f * Math.max(-1f, Math.min(1f, sed)));
        return (0.6f * Hb + 0.8f) / (0.02f + 0.15f / (1f + Hb / (sinks * Tp)));
    }

    /** Shingle profile height (m) at shore distance x. */
    static float targetShingle(float x, float tanS, float hr, float xr) {
        float xb = Math.max(0f, x);
        return xb <= xr ? 0.3f + (hr - 0.3f) * (0.5f * smoothstep(0f, xr, xb) + 0.5f * xb / xr) : Math.max(2.5f, hr - (xb - xr) * 0.14f);
    }

    /** Shingle beach: steep face to a storm ridge crest hr at xr, back slope to a swale. */
    static float composeShingle(float g, float x, float tanS, float hr, float xr) {
        if (g < 0f) return offshore(g, x, 0.3f);
        float xb = Math.max(0f, x);
        float ps = targetShingle(x, tanS, hr, xr);
        float wCut = 1f - smoothstep(xr, xr + 12f, xb);
        float cut = Math.max(0f, smin(g - ps, CUT_MAX, 1.5f));
        float z1 = g - wCut * cut;
        float wBuild = 1f - smoothstep(xr + 30f, xr + 60f, xb);
        return z1 + wBuild * Math.max(0f, ps - z1);
    }

    /** The shallow sea in front of a beach: no deeper than the equilibrium profile h = A x^(2/3) near the shore. */
    static float offshore(float g, float x, float A) {
        if (x >= 0f || g >= -1f) return g;
        float h = A * (float) Math.pow(-x, 2.0 / 3.0);
        float w = 1f - smoothstep(OFFSHORE_M - 100f, OFFSHORE_M, -x);
        float z = Math.max(g, -Math.max(1f, h));
        return Math.min(-1f, g + w * (z - g));
    }

    static int level(float z, float blockM) {
        return z < 0f ? -1 : (int) (Math.floor(z) / blockM);
    }

    private static void smooth(int q0, int[] qPix, int[] qIndex, int nW, int nH, float[] qE, float[] qU, float[] qOpen,
                               float[] qBack, float[] sE, float[] sU, float[] sOpen, float[] sBack, boolean[] done) {
        int p0 = qPix[q0], i0 = p0 / nW, j0 = p0 % nW;
        float a = 0, b = 0, c = 0, d = 0, w = 0;
        for (int di = -SMOOTH_R; di <= SMOOTH_R; di++) {
            int ii = i0 + di;
            if (ii < 0 || ii >= nH) continue;
            for (int dj = -SMOOTH_R; dj <= SMOOTH_R; dj++) {
                int jj = j0 + dj;
                if (jj < 0 || jj >= nW) continue;
                int r2 = di * di + dj * dj;
                if (r2 > SMOOTH_R * SMOOTH_R) continue;
                int q = qIndex[ii * nW + jj];
                if (q < 0) continue;
                float g = (float) Math.exp(-r2 / (2f * SMOOTH_SIGMA * SMOOTH_SIGMA));
                a += g * qE[q]; b += g * qU[q]; c += g * qOpen[q]; d += g * qBack[q]; w += g;
            }
        }
        sE[q0] = a / w; sU[q0] = b / w; sOpen[q0] = c / w; sBack[q0] = d / w;
        done[q0] = true;
    }

    /**
     * Distance (blocks, 5-7-11 chamfer: within 2 % of Euclidean) from each cell to the nearest cell on the other
     * side of the shore (from land cells to the sea if {@code fromLand}, else from sea cells to land).
     */
    static float[] chamfer(float[][] up, int H, int W, boolean fromLand) {
        // 5-7-11 chamfer distance (/5 = blocks) to the nearest cell of the other side; padded by 2 so the
        // unrolled passes need no bounds tests
        final int INF = 1 << 28, P2 = 2, PW = W + 2 * P2, PH = H + 2 * P2;
        int[] d = new int[PH * PW];
        java.util.Arrays.fill(d, INF);
        for (int r = 0; r < H; r++) {
            float[] row = up[r];
            int o = (r + P2) * PW + P2;
            for (int c = 0; c < W; c++) d[o + c] = (row[c] >= 0f) != fromLand ? 0 : INF;
        }
        final int m1 = PW, m2 = 2 * PW;
        for (int r = P2; r < PH - P2; r++) {
            int i = r * PW + P2, e = i + W;
            for (; i < e; i++) {
                int v = d[i];
                if (v == 0) continue;
                int t;
                if ((t = d[i - 1] + 5) < v) v = t;
                if ((t = d[i - m1 - 1] + 7) < v) v = t;
                if ((t = d[i - m1] + 5) < v) v = t;
                if ((t = d[i - m1 + 1] + 7) < v) v = t;
                if ((t = d[i - m1 - 2] + 11) < v) v = t;
                if ((t = d[i - m2 - 1] + 11) < v) v = t;
                if ((t = d[i - m2 + 1] + 11) < v) v = t;
                if ((t = d[i - m1 + 2] + 11) < v) v = t;
                d[i] = v;
            }
        }
        for (int r = PH - P2 - 1; r >= P2; r--) {
            int e = r * PW + P2, i = e + W - 1;
            for (; i >= e; i--) {
                int v = d[i];
                if (v == 0) continue;
                int t;
                if ((t = d[i + 1] + 5) < v) v = t;
                if ((t = d[i + m1 + 1] + 7) < v) v = t;
                if ((t = d[i + m1] + 5) < v) v = t;
                if ((t = d[i + m1 - 1] + 7) < v) v = t;
                if ((t = d[i + m1 + 2] + 11) < v) v = t;
                if ((t = d[i + m2 + 1] + 11) < v) v = t;
                if ((t = d[i + m2 - 1] + 11) < v) v = t;
                if ((t = d[i + m1 - 2] + 11) < v) v = t;
                d[i] = v;
            }
        }
        float[] out = new float[H * W];
        for (int r = 0; r < H; r++) {
            int o = (r + P2) * PW + P2;
            for (int c = 0; c < W; c++) out[r * W + c] = d[o + c] / 5f;
        }
        return out;
    }

    /** Squared Euclidean distance (blocks^2) from each cell to the nearest cell of the other side (land if {@code fromLand}). */
    static float[] edt(float[][] up, int H, int W, boolean fromLand) {
        float INF = 1e12f;
        float[] f = new float[H * W];
        for (int r = 0; r < H; r++)
            for (int c = 0; c < W; c++) {
                boolean land = up[r][c] >= 0f;
                // distance from land cells to the nearest sea cell (fromLand), or from sea cells to the nearest land
                boolean target = fromLand ? !land : land;
                f[r * W + c] = target ? 0f : INF;
            }
        float[] tmp = new float[Math.max(H, W)], res = new float[Math.max(H, W)];
        int[] vv = new int[Math.max(H, W)];
        float[] zz = new float[Math.max(H, W) + 1];
        for (int c = 0; c < W; c++) {
            for (int r = 0; r < H; r++) tmp[r] = f[r * W + c];
            edt1(tmp, H, res, vv, zz, null);
            for (int r = 0; r < H; r++) f[r * W + c] = res[r];
        }
        for (int r = 0; r < H; r++) {
            System.arraycopy(f, r * W, tmp, 0, W);
            edt1(tmp, W, res, vv, zz, null);
            System.arraycopy(res, 0, f, r * W, W);
        }
        return f;
    }

    /**
     * Exact squared Euclidean distance (pixels^2) from every pixel to the nearest {@code target} pixel, and
     * (when {@code nearest} is given) that pixel's index; 1e12 where there is none.
     */
    static void edtIdx(boolean[] target, int H, int W, float[] dist, int[] nearest) {
        float INF = 1e12f;
        int M = Math.max(H, W);
        float[] f = new float[M], d = new float[M], z = new float[M + 1];
        int[] v = new int[M], arg = new int[M];
        float[] col = new float[H * W];
        int[] colArg = new int[H * W];
        for (int c = 0; c < W; c++) {
            for (int r = 0; r < H; r++) f[r] = target[r * W + c] ? 0f : INF;
            edt1(f, H, d, v, z, arg);
            for (int r = 0; r < H; r++) { col[r * W + c] = d[r]; colArg[r * W + c] = arg[r]; }
        }
        for (int r = 0; r < H; r++) {
            System.arraycopy(col, r * W, f, 0, W);
            edt1(f, W, d, v, z, arg);
            for (int c = 0; c < W; c++) {
                dist[r * W + c] = d[c] >= INF ? INF : d[c];
                if (nearest != null) nearest[r * W + c] = colArg[r * W + arg[c]] * W + arg[c];
            }
        }
    }

    /** Felzenszwalb-Huttenlocher 1-D squared distance transform. */
    private static void edt1(float[] f, int n, float[] d, int[] v, float[] z, int[] arg) {
        int k = 0;
        v[0] = 0;
        z[0] = Float.NEGATIVE_INFINITY;
        z[1] = Float.POSITIVE_INFINITY;
        for (int q = 1; q < n; q++) {
            float s;
            while (true) {
                s = ((f[q] + q * q) - (f[v[k]] + v[k] * v[k])) / (2f * q - 2f * v[k]);
                if (s <= z[k] && k > 0) k--;
                else break;
            }
            if (s <= z[k]) {   // k == 0 and the new parabola is lower everywhere
                v[0] = q;
                z[0] = Float.NEGATIVE_INFINITY;
                z[1] = Float.POSITIVE_INFINITY;
                continue;
            }
            k++;
            v[k] = q;
            z[k] = s;
            z[k + 1] = Float.POSITIVE_INFINITY;
        }
        k = 0;
        for (int q = 0; q < n; q++) {
            while (z[k + 1] < q) k++;
            float dq = q - v[k];
            d[q] = dq * dq + f[v[k]];
            if (arg != null) arg[q] = v[k];
        }
    }

    /** Distance (blocks, chamfer 1 / 1.41) to the nearest water column, capped at 8. */
    private static float[] waterDistance(short[] water, int H, int W) {
        float[] d = new float[H * W];
        java.util.Arrays.fill(d, 8f);
        if (water == null) return d;
        for (int i = 0; i < H * W; i++) if (water[i] != RiverCarver.NO_WATER) d[i] = 0f;
        float s2 = 1.4142f;
        for (int pass = 0; pass < 2; pass++) {
            for (int r = 0; r < H; r++) for (int c = 0; c < W; c++) {
                int i = r * W + c;
                float v = d[i];
                if (r > 0) { v = Math.min(v, d[i - W] + 1); if (c > 0) v = Math.min(v, d[i - W - 1] + s2); if (c < W - 1) v = Math.min(v, d[i - W + 1] + s2); }
                if (c > 0) v = Math.min(v, d[i - 1] + 1);
                d[i] = v;
            }
            for (int r = H - 1; r >= 0; r--) for (int c = W - 1; c >= 0; c--) {
                int i = r * W + c;
                float v = d[i];
                if (r < H - 1) { v = Math.min(v, d[i + W] + 1); if (c > 0) v = Math.min(v, d[i + W - 1] + s2); if (c < W - 1) v = Math.min(v, d[i + W + 1] + s2); }
                if (c < W - 1) v = Math.min(v, d[i + 1] + 1);
                d[i] = v;
            }
        }
        return d;
    }

    /** Bilinear weights of one sample position, reused for several planes of the same grid. */
    static final class Lerp4 {
        int k00, k01, k10, k11;
        float w00, w01, w10, w11;

        void set(int H, int W, float u, float v) {
            u = Math.max(0f, Math.min(H - 1.001f, u));
            v = Math.max(0f, Math.min(W - 1.001f, v));
            int r = (int) u, c = (int) v;
            float fu = u - r, fv = v - c;
            int r1 = Math.min(H - 1, r + 1), c1 = Math.min(W - 1, c + 1);
            k00 = r * W + c; k01 = r * W + c1; k10 = r1 * W + c; k11 = r1 * W + c1;
            w00 = (1 - fu) * (1 - fv); w01 = (1 - fu) * fv; w10 = fu * (1 - fv); w11 = fu * fv;
        }

        float of(float[] a) {
            return w00 * a[k00] + w01 * a[k01] + w10 * a[k10] + w11 * a[k11];
        }
    }

    static float bilerp(float[] a, int H, int W, float u, float v) {
        u = Math.max(0f, Math.min(H - 1.001f, u));
        v = Math.max(0f, Math.min(W - 1.001f, v));
        int r = (int) u, c = (int) v;
        float fu = u - r, fv = v - c;
        int r1 = Math.min(H - 1, r + 1), c1 = Math.min(W - 1, c + 1);
        return (1 - fu) * ((1 - fv) * a[r * W + c] + fv * a[r * W + c1]) + fu * ((1 - fv) * a[r1 * W + c] + fv * a[r1 * W + c1]);
    }

    /** Smooth minimum of a and b (softness k, m). */
    static float smin(float a, float b, float k) {
        float h = Math.max(k - Math.abs(a - b), 0f) / k;
        return Math.min(a, b) - h * h * k * 0.25f;
    }

    static float smoothstep(float e0, float e1, float x) {
        float t = clamp01((x - e0) / (e1 - e0));
        return t * t * (3f - 2f * t);
    }

    static float clamp01(float x) {
        return x < 0f ? 0f : x > 1f ? 1f : x;
    }
}
