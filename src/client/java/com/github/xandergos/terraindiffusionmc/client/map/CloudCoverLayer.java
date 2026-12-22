package com.github.xandergos.terraindiffusionmc.client.map;

import com.github.xandergos.terraindiffusionmc.weather.ClientPages;
import com.github.xandergos.terraindiffusionmc.weather.WeatherGridPayload;
import com.github.xandergos.terraindiffusionmc.weather.core.FieldCodec;
import com.github.xandergos.terraindiffusionmc.weather.core.FieldIds;

import java.util.stream.IntStream;

/**
 * The clouds on the map as a satellite would see them: white and grey cloud with soft edges and texture, laid over
 * the map so the land shows through thin cloud. Brightness follows the cloud's thickness (a thick low deck or a
 * cumulus tower bright white, thin cirrus faint and wispy, a thunderstorm's anvil brightest of all with bubbling
 * overshooting tops), the forms follow the weather grid's fields as the Photon clouds do (td_weather.glsl): heaped
 * cumulus, cloud streets along the low wind, open cells over cold seas, closed cells and smooth sheets of layered
 * cloud, dappled or smooth middle cloud, cirrus streaked along the upper wind, anvils blown downwind of the storms.
 *
 * <p>The texture is deterministic noise anchored to the world and carried with each layer's drift (the same offsets
 * the shader packs get), so the picture moves smoothly between redraws and never jumps when the view moves. Every
 * scale of the noise fades out where a pixel is wider than it (its share is spread into soft edges instead), so the
 * layer reads as texture zoomed in and as smooth cover zoomed out over the far grid.
 *
 * <p>Pure functions of their arguments: safe off the client thread (the rows are drawn in parallel).
 */
public final class CloudCoverLayer {
    private CloudCoverLayer() {
    }

    /**
     * What the drawing needs besides the weather: how far each cloud layer has drifted (blocks, as
     * {@code ClientWeather.cloudOffset}), the wind at the cloud tops (m/s, x east, z south: cirrus streaks and anvils
     * follow it), the direction towards the sun over the ground (unit x, z) and the tangent of its zenith angle
     * (NaN or negative: the sun is down, no shadows), and whether the clouds cast shadows.
     */
    public record View(double lowX, double lowZ, double midX, double midZ, double highX, double highZ,
                       float upperU, float upperV, float sunX, float sunZ, float sunTan, boolean shadows) {
        /** No drift, the upper wind towards the east, the sun high in the south-east, with shadows (for tests). */
        public static View still() {
            return new View(0, 0, 0, 0, 0, 0, 12f, 3f, 0.6f, 0.8f, 0.6f, true);
        }
    }

    /** Heights of the layers (metres above the ground) for the shadows and the relief. */
    private static final float LOW_M = 1500f, MID_M = 5000f, HIGH_M = 10000f, ANVIL_M = 11500f;
    /** Opacity per unit of optical depth (alpha = 1 - exp(-K tau)). */
    private static final float K = 0.5f;

    // --- the cloud at one place -------------------------------------------------------------------

    /** Field indices in the per-place weather (see {@link #fields}). */
    static final int LOW = 0, MID = 1, HIGH = 2, FORM = 3, STREETS = 4, OPEN = 5, THUNDER = 6, RAIN = 7, WAVES = 8,
            U = 9, V = 10, FADE = 11, N_FIELDS = 12;
    /** Length of the array {@link #fields} fills: the fields, then room for the far grid's while blending. */
    static final int FIELDS_LEN = 2 * N_FIELDS;
    /** The near grid gives way to the far one over its outer cells (shared with the colour fill). */
    private static final float NEAR_FULL_CELLS = WeatherMapLayers.NEAR_FULL_CELLS, NEAR_FROM_CELLS = WeatherMapLayers.NEAR_FROM_CELLS;

    /**
     * The weather that makes the clouds at block (x, z), time t: the near grid's where it reaches, else the far one's,
     * the fine AIR page's low, middle and high cover laid over by {@code zoom} times its edge weight. False where no
     * grid covers the point. {@code o[FADE]} fades the cloud out over the outer 3 % of the square the layers cover.
     * The near grid blends into the far one over its outer few cells, so the thresholded cloud is not cut along a
     * straight line where the near grid ends. {@code o} has {@link #FIELDS_LEN} entries.
     */
    static boolean fields(WeatherMapLayers.Sources src, double x, double z, double t, float zoom, double[] box, float[] o) {
        WeatherGridPayload near = src.near(), far = src.far();
        double nearIn = near == null ? -1 : grid(near, x, z, t, o, 0);
        if (nearIn < 0) {
            if (far == null || grid(far, x, z, t, o, 0) < 0) return false;
        } else if (far != null) {
            float w = smooth(NEAR_FROM_CELLS, NEAR_FULL_CELLS, (float) nearIn);
            if (w < 1f && grid(far, x, z, t, o, N_FIELDS) >= 0) {
                for (int k = 0; k <= V; k++) o[k] = o[N_FIELDS + k] + (o[k] - o[N_FIELDS + k]) * w;
            }
        }
        FieldCodec.Page air = src.air();
        if (air != null && zoom > 0f) {
            float w = zoom * WeatherMapLayers.edgeWeight(air, x, z);
            if (w > 0f) {
                blend(o, LOW, ClientPages.bilinear(air, FieldIds.CLOUD_LOW, x, z), w);
                blend(o, MID, ClientPages.bilinear(air, FieldIds.CLOUD_MID, x, z), w);
                blend(o, HIGH, ClientPages.bilinear(air, FieldIds.CLOUD_HIGH, x, z), w);
            }
        }
        if (box != null) {
            double edge = box[2] * 0.03;
            double inset = Math.min(Math.min(x - box[0], box[0] + box[2] - x), Math.min(z - box[1], box[1] + box[2] - z));
            o[FADE] = (float) Math.max(0, Math.min(1, inset / edge));
        } else {
            o[FADE] = 1f;
        }
        return true;
    }

    private static void blend(float[] o, int k, float v, float w) {
        if (!Float.isNaN(v)) o[k] += (clamp01(v) - o[k]) * w;
    }

    /**
     * One grid's fields at (x, z), bilinear, into o from {@code at}: how far inside the grid's edge the point is
     * (cells), negative outside it (nothing written).
     */
    private static double grid(WeatherGridPayload g, double x, double z, double t, float[] o, int at) {
        double dt = t - g.gameTime();
        double fx = (x - g.originX() - g.driftX() * dt) / g.cellBlocks() - 0.5;
        double fz = (z - g.originZ() - g.driftZ() * dt) / g.cellBlocks() - 0.5;
        int n = g.size();
        if (fx < -0.5 || fz < -0.5 || fx > n - 0.5 || fz > n - 0.5) return -1;
        double inset = Math.min(Math.min(fx + 0.5, n - 0.5 - fx), Math.min(fz + 0.5, n - 0.5 - fz));
        int i0 = (int) Math.floor(fx), j0 = (int) Math.floor(fz);
        float ax = (float) (fx - i0), az = (float) (fz - j0);
        int i1 = clamp(i0 + 1, n), j1 = clamp(j0 + 1, n);
        i0 = clamp(i0, n);
        j0 = clamp(j0, n);
        int a = j0 * n + i0, b = j0 * n + i1, c = j1 * n + i0, d = j1 * n + i1;
        float wa = (1 - ax) * (1 - az), wb = ax * (1 - az), wc = (1 - ax) * az, wd = ax * az;
        o[at + LOW] = unit(g.cloud(), a, b, c, d, wa, wb, wc, wd);
        o[at + MID] = unit(g.mid(), a, b, c, d, wa, wb, wc, wd);
        o[at + HIGH] = unit(g.high(), a, b, c, d, wa, wb, wc, wd);
        o[at + FORM] = unit(g.form(), a, b, c, d, wa, wb, wc, wd);
        o[at + STREETS] = unit(g.streets(), a, b, c, d, wa, wb, wc, wd);
        o[at + OPEN] = unit(g.open(), a, b, c, d, wa, wb, wc, wd);
        o[at + THUNDER] = unit(g.thunder(), a, b, c, d, wa, wb, wc, wd);
        o[at + RAIN] = unit(g.rain(), a, b, c, d, wa, wb, wc, wd);
        o[at + WAVES] = unit(g.waves(), a, b, c, d, wa, wb, wc, wd);
        byte[] u = g.windU(), v = g.windV();
        o[at + U] = (u[a] * wa + u[b] * wb + u[c] * wc + u[d] * wd) * 0.5f;
        o[at + V] = (v[a] * wa + v[b] * wb + v[c] * wc + v[d] * wd) * 0.5f;
        return inset;
    }

    private static float unit(byte[] f, int a, int b, int c, int d, float wa, float wb, float wc, float wd) {
        return ((f[a] & 255) * wa + (f[b] & 255) * wb + (f[c] & 255) * wc + (f[d] & 255) * wd) * (1f / 255f);
    }

    /** The thunderstorm field only (for the anvils' reach upwind), near grid else far; 0 outside both. */
    private static float thunder(WeatherMapLayers.Sources src, double x, double z, double t) {
        WeatherGridPayload g = src.near();
        float v = g == null ? -1f : thunder(g, x, z, t);
        if (v < 0f && src.far() != null) v = thunder(src.far(), x, z, t);
        return Math.max(0f, v);
    }

    private static float thunder(WeatherGridPayload g, double x, double z, double t) {
        double dt = t - g.gameTime();
        double fx = (x - g.originX() - g.driftX() * dt) / g.cellBlocks() - 0.5;
        double fz = (z - g.originZ() - g.driftZ() * dt) / g.cellBlocks() - 0.5;
        int n = g.size();
        if (fx < -0.5 || fz < -0.5 || fx > n - 0.5 || fz > n - 0.5) return -1f;
        int i0 = (int) Math.floor(fx), j0 = (int) Math.floor(fz);
        float ax = (float) (fx - i0), az = (float) (fz - j0);
        int i1 = clamp(i0 + 1, n), j1 = clamp(j0 + 1, n);
        i0 = clamp(i0, n);
        j0 = clamp(j0, n);
        return unit(g.thunder(), j0 * n + i0, j0 * n + i1, j1 * n + i0, j1 * n + i1,
                (1 - ax) * (1 - az), ax * (1 - az), (1 - ax) * az, ax * az);
    }

    // --- the image ---------------------------------------------------------------------------------

    /**
     * Lays the clouds over {@code px} (ARGB, rows north to south, already holding any colour fill), which shows blocks
     * [minX, minX + width bx) x [minZ, minZ + height bz) at game time t. {@code zoom} is the fine page's share
     * ({@link WeatherMapLayers#zoomFine}).
     */
    public static void draw(WeatherMapLayers.Sources src, View view, float zoom, int[] px, int width, int height,
                            double minX, double minZ, double bx, double bz, double t) {
        WeatherGridPayload g = src.near() != null ? src.near() : src.far();
        if (g == null) return;
        float mpb = g.metresPerBlock() > 0 ? g.metresPerBlock() : 5f;
        double[] box = src.bounds(t);
        Light light = light(view, mpb, bx, bz);
        // the cloud is worked out over the image and, towards the sun, as far beyond it as the shadows reach (at most
        // half the image further; shadows from farther still are left out rather than smeared from the image's edge)
        int padW = 0, padE = 0, padN = 0, padS = 0;
        if (light.shadows) {
            for (int[] o : light.offsets) {
                padW = Math.max(padW, -o[0]);
                padE = Math.max(padE, o[0]);
                padN = Math.max(padN, -o[1]);
                padS = Math.max(padS, o[1]);
            }
            padW = Math.min(padW, width / 2);
            padE = Math.min(padE, width / 2);
            padN = Math.min(padN, height / 2);
            padS = Math.min(padS, height / 2);
        }
        // a pixel or two all round for the relief's slopes
        padW += 2;
        padE += 2;
        padN += 2;
        padS += 2;
        Buffers b = new Buffers(width + padW + padE, height + padN + padS, padW, padN);
        float pm = (float) (Math.max(bx, bz) * mpb);   // metres per pixel
        float ul = (float) Math.hypot(view.upperU(), view.upperV());
        float udx = ul > 0.3f ? view.upperU() / ul : 0.8f, udz = ul > 0.3f ? view.upperV() / ul : 0.6f;
        boolean storms = hasThunder(src.near()) || hasThunder(src.far());
        double x0 = minX - padW * bx, z0 = minZ - padN * bz;
        IntStream.range(0, b.h).parallel().forEach(y -> {
            float[] f = new float[FIELDS_LEN];
            float[] r = new float[2];
            double z = z0 + (y + 0.5) * bz;
            for (int x = 0; x < b.w; x++) {
                double wx = x0 + (x + 0.5) * bx;
                if (!fields(src, wx, z, t, zoom, box, f)) continue;
                cloudAt(src, view, f, r, storms, wx, z, t, mpb, pm, udx, udz, y * b.w + x, b.low, b.mid, b.high, b.anvil, b.top);
            }
        });
        composite(light, px, width, height, pm, b);
    }

    /** Whether a grid has any thunderstorm (else the anvils' upwind search is skipped). */
    private static boolean hasThunder(WeatherGridPayload g) {
        if (g == null) return false;
        for (byte v : g.thunder()) if ((v & 255) > 0) return true;
        return false;
    }

    /** The per-pixel optical depths and tops over the image and its margin ({@code ox, oy}: the image's corner). */
    private static final class Buffers {
        final int w, h, ox, oy;
        final float[] low, mid, high, anvil, top;

        Buffers(int w, int h, int ox, int oy) {
            this.w = w;
            this.h = h;
            this.ox = ox;
            this.oy = oy;
            int n = w * h;
            low = new float[n];
            mid = new float[n];
            high = new float[n];
            anvil = new float[n];
            top = new float[n];
        }

        /** The value at image pixel (x, y), clamped to the buffer's edge. */
        float at(float[] f, int x, int y) {
            x = Math.max(0, Math.min(w - 1, x + ox));
            y = Math.max(0, Math.min(h - 1, y + oy));
            return f[y * w + x];
        }

        /** The value at image pixel (x, y), 0 off the buffer. */
        float at0(float[] f, int x, int y) {
            x += ox;
            y += oy;
            return x < 0 || y < 0 || x >= w || y >= h ? 0f : f[y * w + x];
        }
    }

    /** The sun as the composite needs it: up or not, tan(zenith), the light's direction, the shadows' offsets. */
    private record Light(boolean sunUp, float tan, boolean shadows, float sx, float sz, float lsx, float lsz, int[][] offsets) {
    }

    private static Light light(View view, float mpb, double bx, double bz) {
        boolean sunUp = view.sunTan() >= 0f && !Float.isNaN(view.sunTan());
        float tan = sunUp ? Math.min(3f, view.sunTan()) : 0f;
        boolean shadows = view.shadows() && sunUp;
        // where the shadows of each layer come from, in pixels: towards the sun, by the height times tan(zenith)
        float sx = view.sunX(), sz = view.sunZ();
        float lsx = sunUp ? sx : 0.6f, lsz = sunUp ? sz : 0.8f;   // the relief's light (some light even at night)
        int[][] o = new int[4][];
        float[] hs = {LOW_M, MID_M, HIGH_M, ANVIL_M};
        for (int i = 0; i < 4; i++) {
            o[i] = new int[]{(int) Math.round(hs[i] * tan * sx / mpb / bx), (int) Math.round(hs[i] * tan * sz / mpb / bz)};
        }
        return new Light(sunUp, tan, shadows, sx, sz, lsx, lsz, o);
    }

    /** The optical depths of the layers at one pixel (block x, z) into the buffers at k ({@code r}: scratch, 2 long). */
    static void cloudAt(WeatherMapLayers.Sources src, View view, float[] f, float[] r, boolean storms, double x, double z,
                        double t, float mpb, float pm, float udx, float udz, int k,
                        float[] tLow, float[] tMid, float[] tHigh, float[] tAnvil, float[] top) {
        float fade = f[FADE];
        if (fade <= 0f) return;
        // world metres moving with each layer
        double lx = (x - view.lowX()) * mpb, lz = (z - view.lowZ()) * mpb;
        double mx = (x - view.midX()) * mpb, mz = (z - view.midZ()) * mpb;
        double hx = (x - view.highX()) * mpb, hz = (z - view.highZ()) * mpb;

        float low = 0f, lowTop = 0f;
        if (f[LOW] > 0.01f) {
            lowCloud(f, lx, lz, pm, r);
            low = r[0];
            lowTop = r[1];
        }
        float mid = f[MID] > 0.01f ? midCloud(f, mx, mz, pm) : 0f;
        float high = f[HIGH] > 0.01f ? highCloud(f, hx, hz, pm, udx, udz) : 0f;
        float anvil = 0f, anvilTop = 0f;
        if (storms) {
            // the anvil: storm tops blown downwind with the upper wind, up to ~60 km
            float storm = f[THUNDER];
            float reachM = 60000f;
            float a = storm;
            for (int s = 1; s <= 4; s++) {
                float d = reachM * s / 4f / mpb;
                float up = thunder(src, x - udx * d, z - udz * d, t);
                a = Math.max(a, up * (1f - 0.18f * s));
            }
            if (a > 0.12f) {
                anvil(storm, a, hx, hz, pm, udx, udz, r);
                anvil = r[0];
                anvilTop = r[1];
            }
        }
        tLow[k] = low * fade;
        tMid[k] = mid * fade;
        tHigh[k] = high * fade;
        tAnvil[k] = anvil * fade;
        // the top seen from above: the highest layer that hides what is under it
        float h = 0f;
        if (low > 0f) h = lowTop * (1f - (float) Math.exp(-K * low));
        if (mid > 0f) h = mix(h, MID_M + 300f * (mid - 1f), 1f - (float) Math.exp(-K * mid));
        if (anvil > 0f) h = mix(h, anvilTop, 1f - (float) Math.exp(-K * anvil));
        top[k] = h * fade;
    }

    /** Low cloud: optical depth and the height of its tops (metres) into out. */
    private static void lowCloud(float[] f, double x, double z, float pm, float[] out) {
        float cover = f[LOW], form = f[FORM];
        float heaped = 1f - smooth(0.2f, 0.55f, form), sheet = smooth(0.6f, 0.92f, form);
        float lumpy = Math.max(0f, 1f - heaped - sheet);
        // a soft warp, so no pattern lines up
        double wx = x + (fbm(x, z, 3000f, 2, 11, pm) - 0.5f) * 900f, wz = z + (fbm(x, z, 3000f, 2, 12, pm) - 0.5f) * 900f;
        // organisation: streets along the low wind, open cells, lee waves across it
        float org = 0f;
        if (f[STREETS] > 0.02f) org += f[STREETS] * (streets(wx, wz, f[U], f[V], pm) - 0.45f) * 0.9f;
        if (f[OPEN] > 0.02f) org += f[OPEN] * (openCells(wx, wz, pm) - 0.3f) * 2.0f;
        if (f[WAVES] > 0.02f) org += f[WAVES] * (leeWaves(x, z, f[U], f[V], pm) - 0.5f) * 0.6f;
        float tau = 0f, tops = 0f, wsum = 0f;
        if (heaped > 0.02f) {
            // cumulus: separate heaps of all sizes, more and bigger with more cover; their middles thick (towers)
            float p = cumulus(wx, wz, pm);
            float thr = quantile(CU, 1f - cover) - org;
            float w = 0.06f + 0.22f * clamp01(pm / 900f);
            float d = smooth(thr - w, thr + w, p);
            float core = smooth(thr, thr + 0.35f, p);
            float t = d * (1.5f + core * (4f + 9f * cover)) * (0.8f + 0.4f * fbm(wx, wz, 260f, 2, 86, pm));
            tau += heaped * t;
            tops += heaped * (900f + 3500f * cover * core);
            wsum += heaped;
        }
        if (lumpy > 0.02f) {
            // stratocumulus: closed cells, lumps of cloud with darker seams; breaking into rafts with less cover
            // (the cells shape the cloud's thickness: thick lumps, thin grey seams; the cover's edge is the rafts')
            float cells = closedCells(wx, wz, pm);
            float p = scRafts(wx, wz, cells, pm);
            float thr = quantile(SC, 1f - cover) - org * 0.7f;
            float w = 0.06f + 0.2f * clamp01(pm / 2500f);
            float d = smooth(thr - w, thr + w, p);
            float lumps = (0.4f + 0.8f * cells) * (0.8f + 0.4f * fbm(wx, wz, 600f, 3, 21, pm));
            float t = d * (2.2f + 2.8f * cover) * lumps;
            tau += lumpy * t;
            tops += lumpy * 1400f;
            wsum += lumpy;
        }
        if (sheet > 0.02f) {
            // stratus and nimbostratus: a smooth sheet, softly textured, ragged where it thins
            float p = fbm(wx * 0.6, wz * 0.6, 9000f, 4, 31, pm);
            float thr = quantile(ST, 1f - cover) - org * 0.5f;
            float w = 0.06f + 0.1f * clamp01(pm / 6000f);
            float d = smooth(thr - w, thr + w, p);
            float t = d * (2.6f + 3f * cover) * (0.8f + 0.4f * fbm(wx, wz, 2500f, 3, 32, pm));
            tau += sheet * t;
            tops += sheet * 1100f;
            wsum += sheet;
        }
        // raining cloud is deep and bright
        tau *= 1f + 1.4f * f[RAIN];
        out[0] = tau;
        out[1] = wsum > 0f ? tops / wsum : 1000f;
    }

    /**
     * Middle cloud: rafts of altocumulus where thin, in the same places as in the sky and none under about 5 % cover
     * ({@link MiddleRafts}, the shader's own sums), a smooth grey altostratus sheet where thick or raining.
     */
    private static float midCloud(float[] f, double x, double z, float pm) {
        float cover = f[MID];
        float smoothness = clamp01(smooth(0.6f, 0.92f, cover) + f[RAIN]);
        float tau = 0f;
        if (smoothness < 1f) {
            float[] raft = new float[3];
            if (MiddleRafts.raft(x, z, cover, raft)) {
                // its elements, some 500 m apart, tufts 210: the share of the sky that the raft fills with them
                float e = mix(cellBlobs(x, z, 1.35f * MiddleRafts.ELEMENT_M, 51, pm), cellBlobs(x, z, 1.35f * MiddleRafts.TUFT_M, 53, pm), raft[1]);
                tau = raft[0] * smooth(0.04f, 0.5f, raft[2]) * (0.9f + 1.1f * cover) * (0.35f + 1.85f * e);
            }
        }
        if (smoothness > 0f) {
            double wx = x + (fbm(x, z, 6000f, 2, 41, pm) - 0.5f) * 6000f, wz = z + (fbm(x, z, 6000f, 2, 42, pm) - 0.5f) * 6000f;
            float p = fbm(wx, wz, 14000f, 4, 43, pm);
            float thr = quantile(MIDQ, 1f - cover), w = 0.05f + 0.1f * clamp01(pm / 8000f);
            float d = smooth(thr - w, thr + w, p);
            float sheet = d <= 0f ? 0f : d * (0.6f + 2.2f * cover) * (0.85f + 0.3f * fbm(wx, wz, 3000f, 3, 52, pm));
            tau = mix(tau, sheet, smoothness);
        }
        return tau;
    }

    /** High cloud: cirrus in fibrous streaks along the upper wind, a thin veil of cirrostratus where it is thick. */
    private static float highCloud(float[] f, double x, double z, float pm, float dx, float dz) {
        float cover = f[HIGH];
        // along (a) and across (c) the upper wind, the streaks long along it
        double a = x * dx + z * dz, c = -x * dz + z * dx;
        double bend = (fbm(x, z, 30000f, 2, 61, pm) - 0.5f) * 14000f + (fbm(x, z, 7000f, 2, 65, pm) - 0.5f) * 3000f;
        c += bend;
        float fib = ridged(a * 0.1, c, 2500f, 3, 63, pm);
        float streak = fbm(a * 0.15, c, 4000f, 3, 66, pm);
        float p = cirrus(a, c, fib, pm);
        float thr = quantile(HI, 1f - cover);
        float w = 0.04f + 0.12f * clamp01(pm / 6000f);
        float d = smooth(thr - w, thr + w, p);
        // a fibre alone, far from any patch, would be a lone thin line (a scratch): only near a patch
        d *= smooth(thr - 0.12f, thr + 0.02f, fbm(a * 0.3, c, 14000f, 3, 62, pm));
        if (d <= 0f) return 0f;
        float hooks = fbm(a * 0.25, c, 5000f, 3, 64, pm);
        float veil = smooth(0.6f, 0.95f, cover);
        float strands = mix(0.2f + 1.1f * streak * streak * 2f + 0.5f * fib * hooks, 0.8f + 0.35f * hooks, veil);
        return d * (0.5f + 1.3f * cover) * strands;
    }

    /** The cirrus pattern at (along, across) the upper wind: patches long along it, their edges frayed by the fibres. */
    static float cirrus(double a, double c, float fib, float pm) {
        return fbm(a * 0.3, c, 14000f, 3, 62, pm) + 0.3f * (fib - 0.5f);
    }

    /**
     * The anvil of a thunderstorm: a broad smooth bright shield spreading downwind of the storm with a sharp upwind
     * edge and a frayed, fibrous downwind one; bubbling overshooting tops over the strongest cores. {@code storm} is
     * the thunder here, {@code a} the most of it within reach upwind. Optical depth and the tops' height (metres) into out.
     */
    private static void anvil(float storm, float a, double x, double z, float pm, float dx, float dz, float[] out) {
        double al = x * dx + z * dz, c = -x * dz + z * dx;
        float tex = fbm(x, z, 9000f, 4, 71, pm);
        float shield = smooth(0.12f, 0.35f, a + (tex - 0.5f) * 0.25f);
        if (shield <= 0f) {
            out[0] = 0f;
            out[1] = 0f;
            return;
        }
        // downwind (where the field comes from upwind, not here) it frays into cirrus streaks
        float downwind = clamp01((a - storm) * 2.5f);
        float fib = ridged(al * 0.15, c, 2500f, 3, 72, pm);
        float body = mix(0.9f + 0.25f * tex, 0.4f + 0.9f * fib, downwind * 0.7f);
        float tau = shield * (6f + 10f * a) * body;
        // overshooting tops: bubbles a few kilometres across over the strongest updraughts
        float over = 0f;
        if (storm > 0.45f) {
            float bub = cellBlobs(x, z, 4000f, 73, pm) * smooth(0.45f, 0.8f, storm);
            over = bub * smooth(0.3f, 0.7f, fbm(x, z, 12000f, 2, 74, pm));
            tau += 6f * over;
        }
        float topM = ANVIL_M + 1200f * (tex - 0.5f) + 500f * (fbm(x, z, 2500f, 3, 75, pm) - 0.5f) + 2500f * over - 600f * downwind;
        out[0] = tau;
        out[1] = topM;
    }

    /** Lays the layers' cloud and shadows over the pixels, with the tops shaded by the sun (relief). */
    private static void composite(Light light, int[] px, int width, int height, float pm, Buffers b) {
        boolean sunUp = light.sunUp, shadows = light.shadows;
        float tan = light.tan, sx = light.sx, sz = light.sz, lsx = light.lsx, lsz = light.lsz;
        int[] oL = light.offsets[0], oM = light.offsets[1], oH = light.offsets[2], oA = light.offsets[3];
        // the relief: brighter on slopes facing the sun, darker away from it, the slope over a few pixels
        float reliefGain = 0.8f / Math.max(30f, pm);
        IntStream.range(0, height).parallel().forEach(y -> {
            for (int x = 0; x < width; x++) {
                int k = (y + b.oy) * b.w + x + b.ox;
                float tLow = b.low[k], tHigh = b.high[k];
                float tau = tLow + b.mid[k] + tHigh + b.anvil[k];
                int dst = px[y * width + x];
                if (shadows) {
                    float s = b.at0(b.low, x + oL[0], y + oL[1]) + b.at0(b.mid, x + oM[0], y + oM[1])
                            + b.at0(b.high, x + oH[0], y + oH[1]) + b.at0(b.anvil, x + oA[0], y + oA[1]);
                    if (s > 0.02f) dst = WeatherMapLayers.over(dst, 0x0a0c14, 0.42f * (1f - (float) Math.exp(-0.45f * s)));
                }
                if (tau > 0.003f) {
                    float alpha = 1f - (float) Math.exp(-K * tau);
                    // thin cloud is grey (the dark ground shows through it, and it scatters less), thick cloud white
                    float bright = 0.8f + 0.2f * (1f - (float) Math.exp(-tau / 4f));
                    // the slope over two pixels each way, so a crease in the tops does not draw a line
                    float gx = (b.at(b.top, x + 2, y) - b.at(b.top, x - 2, y)) * 0.25f;
                    float gz = (b.at(b.top, x, y + 2) - b.at(b.top, x, y - 2)) * 0.25f;
                    float slope = (gx * lsx + gz * lsz) * reliefGain;
                    float shade = 1f + 0.2f * (slope / (1f + Math.abs(slope)));
                    if (!sunUp) shade = 1f + (shade - 1f) * 0.5f;
                    // tops in the shadow of higher tops towards the sun (towers, overshooting tops on an anvil)
                    // (soft-edged, and only for steps well above the tops' small-scale roughness: zoomed in, a
                    // hard on/off test outlines every dip in the tops with a sharp grey patch)
                    if (sunUp && tan > 0.05f) {
                        float h0 = b.top[k], rise = Math.max(pm, 40f) / tan, dark = 0f;
                        for (int st = 1; st <= 4; st++) {
                            float q = b.at0(b.top, x + Math.round(sx * st * 2), y + Math.round(sz * st * 2));
                            dark = Math.max(dark, smooth(1f, 2f, (q - h0) / (rise * st * 2)));
                        }
                        shade *= 1f - 0.2f * dark;
                    }
                    float v = clamp01(bright * shade);
                    // high thin cloud a touch cool, low thick cloud a touch warm
                    float cool = tHigh / Math.max(1e-4f, tau) * (1f - bright) * 0.25f;
                    int r = Math.round(255f * clamp01(v - cool * 0.5f)), gC = Math.round(255f * clamp01(v - cool * 0.2f));
                    int bl = Math.round(255f * clamp01(v + cool * 0.3f));
                    dst = WeatherMapLayers.over(dst, r << 16 | gC << 8 | bl, alpha);
                }
                px[y * width + x] = dst;
            }
        });
    }

    // --- patterns ----------------------------------------------------------------------------------

    /** Cumulus: blobs of two sizes (most small, some bigger) with ragged edges, 0..1-ish. */
    static float cumulus(double x, double z, float pm) {
        // two lattices of small heaps (one turned), a sparser one of big ones
        // joined by a smooth maximum: a plain one leaves a crease where two heaps meet, which the relief draws as a line
        float small = smax(cellBlobs(x, z, 1100f, 81, pm), cellBlobs(0.8 * x - 0.6 * z + 5000, 0.6 * x + 0.8 * z, 1500f, 85, pm), 0.2f);
        float big = cellBlobs(x + 7777, z - 3333, 4200f, 82, pm);
        float rag = fbm(x, z, 700f, 4, 83, pm);
        float cluster = fbm(x, z, 14000f, 3, 84, pm);
        float lobes = fbm(x, z, 2600f, 2, 87, pm);
        return smax(small, 0.95f * big, 0.2f) + 0.3f * (rag - 0.5f) + 0.25f * (lobes - 0.5f) + 0.5f * (cluster - 0.5f);
    }

    /** Stratocumulus: closed cells (bright middles, dark seams), 0..1-ish. */
    static float closedCells(double x, double z, float pm) {
        double wx = x + (fbm(x, z, 5000f, 2, 94, pm) - 0.5f) * 3000f + (fbm(x, z, 1500f, 2, 97, pm) - 0.5f) * 900f;
        double wz = z + (fbm(x, z, 5000f, 2, 95, pm) - 0.5f) * 3000f + (fbm(x, z, 1500f, 2, 98, pm) - 0.5f) * 900f;
        return cellInterior(wx, wz, 6000f, 91, pm);
    }

    /** Where stratocumulus stands (its cover pattern): rafts of cells, broken along the seams first. */
    static float scRafts(double x, double z, float cells, float pm) {
        return 0.9f * fbm(x, z, 12000f, 4, 93, pm) + 0.1f * cells;
    }

    /** Cloud streets: rows along the low wind (u, v), about 4 km apart, meandering and broken; 0..1. */
    static float streets(double x, double z, float u, float v, float pm) {
        float l = (float) Math.hypot(u, v);
        float dx = l > 0.3f ? u / l : 0.8f, dz = l > 0.3f ? v / l : 0.6f;
        double along = x * dx + z * dz, across = -x * dz + z * dx;
        float sp = 4000f;
        across += (fbm(x, z, 15000f, 2, 101, pm) - 0.5f) * 3000f;
        float rows = 0.5f + 0.5f * (float) Math.cos(across / sp * 2 * Math.PI);
        float breaks = smooth(0.3f, 0.6f, fbm(along / 3.0, across, 4000f, 2, 102, pm));
        float vis = 1f - clamp01((pm * 2.5f - sp) / sp);   // spread out when the rows are under a few pixels apart
        return mix(0.5f, rows * rows * (0.4f + 0.6f * breaks), vis);
    }

    /** Open cells: rings of cloud around clear middles, ~25 km across; 0..1 (1 on a ring). */
    static float openCells(double x, double z, float pm) {
        float s = 25000f;
        // the walls wander at two scales, so the cells are of all shapes
        double wx = x + (fbm(x, z, 7000f, 2, 113, pm) - 0.5f) * 6000f + (fbm(x, z, 17000f, 2, 114, pm) - 0.5f) * 9000f;
        double wz = z + (fbm(x, z, 7000f, 2, 115, pm) - 0.5f) * 6000f + (fbm(x, z, 17000f, 2, 116, pm) - 0.5f) * 9000f;
        double[] c = worley(wx / s, wz / s, 111);
        float edge = (float) (c[1] - c[0]);
        float width = 0.2f + 0.3f * fbm(x, z, 9000f, 2, 117, pm);
        // the wall's edge no sharper than a pixel or two
        float ring = 1f - smooth(0.0f, width + 2.5f * pm / s, edge);
        // along a wall the cloud stands in big separate heaps with gaps between, not one bank
        float heaps = cellBlobs(x, z, 3500f, 112, pm);
        float vis = 1f - clamp01((pm * 3f - s) / s);
        // too far out to show the heaps the walls are made of: a softer, fainter net, not one unbroken white wall
        vis *= 1f - 0.75f * smooth(250f, 1000f, pm);
        return mix(0.5f, ring * (0.35f + 1.0f * heaps), vis);
    }

    /** Lee waves: bands across the low wind, ~10 km apart; 0..1. */
    static float leeWaves(double x, double z, float u, float v, float pm) {
        float l = (float) Math.hypot(u, v);
        float dx = l > 0.3f ? u / l : 0.8f, dz = l > 0.3f ? v / l : 0.6f;
        double along = x * dx + z * dz;
        along += (fbm(x, z, 20000f, 2, 121, pm) - 0.5f) * 6000f;
        float sp = 10000f;
        float crest = (float) Math.pow(0.5 + 0.5 * Math.cos(along / sp * 2 * Math.PI), 3);
        float vis = 1f - clamp01((pm * 3f - sp) / sp);
        return mix(0.5f, crest, vis);
    }

    /** Round blobs on a jittered lattice of cell {@code size} metres, each its own size: 0 between, ~1 at a middle. */
    static float cellBlobs(double x, double z, float size, int seed, float pm) {
        if (pm * 6f > size) return 0.35f;   // finer than a few pixels: their mean
        double gx = x / size, gz = z / size;
        long ix = (long) Math.floor(gx), iz = (long) Math.floor(gz);
        float best = 0f;
        for (int j = -1; j <= 1; j++) {
            for (int i = -1; i <= 1; i++) {
                long cx = ix + i, cz = iz + j;
                if (hash(cx, cz, seed + 5) > 0.75f) continue;   // some places have none
                float r = 0.25f + 0.45f * hash(cx, cz, seed + 3);
                double px = cx + 0.15 + 0.7 * hash(cx, cz, seed), pz = cz + 0.15 + 0.7 * hash(cx, cz, seed + 1);
                double d = Math.hypot(gx - px, gz - pz);
                float v = 1f - (float) (d / r);
                if (v > 0f) best = Math.max(best, (float) Math.sqrt(v) * (0.6f + 0.4f * r / 0.7f));
            }
        }
        float fadeIn = clamp01((size / pm - 6f) / 6f);
        return mix(0.35f, best, fadeIn);
    }

    /** Cell interiors: high in a cell's middle, low along the seams between cells; 0..1. */
    static float cellInterior(double x, double z, float size, int seed, float pm) {
        if (pm * 4f > size) return 0.5f;
        double[] c = worley(x / size, z / size, seed);
        float v = smooth(0.0f, 0.8f, (float) (1.0 - c[0] / Math.max(1e-6, c[1])));
        return mix(0.5f, v, clamp01((size / pm - 4f) / 4f));
    }

    /** Distances to the nearest and second nearest feature point (cell units) of a jittered lattice. */
    static double[] worley(double gx, double gz, int seed) {
        long ix = (long) Math.floor(gx), iz = (long) Math.floor(gz);
        double f1 = 9, f2 = 9;
        for (int j = -1; j <= 1; j++) {
            for (int i = -1; i <= 1; i++) {
                long cx = ix + i, cz = iz + j;
                double px = cx + 0.1 + 0.8 * hash(cx, cz, seed), pz = cz + 0.1 + 0.8 * hash(cx, cz, seed + 1);
                double d = Math.hypot(gx - px, gz - pz);
                if (d < f1) {
                    f2 = f1;
                    f1 = d;
                } else if (d < f2) {
                    f2 = d;
                }
            }
        }
        return new double[]{f1, f2};
    }

    /**
     * Fractal value noise, 0..1 around 0.5: {@code octaves} octaves from wavelength {@code lambda} metres down, each
     * half the last. Octaves finer than a few pixels ({@code pm} metres each) give way to their mean.
     */
    static float fbm(double x, double z, float lambda, int octaves, int seed, float pm) {
        float sum = 0f, amp = 1f, norm = 0f;
        float l = lambda;
        for (int o = 0; o < octaves; o++) {
            float w = clamp01((l / pm - 2.5f) / 3f);
            float v = w > 0f ? value(x / l, z / l, seed + o * 17) : 0.5f;
            sum += amp * (0.5f + (v - 0.5f) * w);
            norm += amp;
            amp *= 0.5f;
            l *= 0.5f;
        }
        return sum / norm;
    }

    /** Ridged fractal noise (thin bright ridges), 0..1; fades to its mean as fbm does. */
    static float ridged(double x, double z, float lambda, int octaves, int seed, float pm) {
        float sum = 0f, amp = 1f, norm = 0f;
        float l = lambda;
        for (int o = 0; o < octaves; o++) {
            float w = clamp01((l / pm - 2.5f) / 3f);
            float r = w > 0f ? 1f - Math.abs(2f * value(x / l, z / l, seed + o * 13) - 1f) : 0.5f;
            sum += amp * (0.5f + (r * r - 0.5f) * w);
            norm += amp;
            amp *= 0.55f;
            l *= 0.5f;
        }
        return sum / norm;
    }

    /** Smooth value noise on the unit lattice, 0..1. */
    static float value(double x, double z, int seed) {
        double fx = Math.floor(x), fz = Math.floor(z);
        long ix = (long) fx, iz = (long) fz;
        float tx = (float) (x - fx), tz = (float) (z - fz);
        tx = tx * tx * tx * (tx * (tx * 6 - 15) + 10);
        tz = tz * tz * tz * (tz * (tz * 6 - 15) + 10);
        float a = hash(ix, iz, seed), b = hash(ix + 1, iz, seed), c = hash(ix, iz + 1, seed), d = hash(ix + 1, iz + 1, seed);
        float top = a + (b - a) * tx, bot = c + (d - c) * tx;
        return top + (bot - top) * tz;
    }

    static float hash(long x, long z, int seed) {
        long h = x * 0x9E3779B97F4A7C15L + z * 0xC2B2AE3D27D4EB4FL + seed * 0x165667B19E3779F9L;
        h ^= h >>> 29;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 32;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 29;
        return (h >>> 40) * (1f / 16777216f);
    }

    // --- cover to threshold -----------------------------------------------------------------------

    /**
     * Quantiles of each pattern, sampled once at full detail: the threshold above which a share {@code 1 - q} of the
     * pattern lies, so that a cover c leaves about c of the sky clouded.
     */
    private static final float[] CU = table(0), SC = table(1), ST = table(2), MIDQ = table(3), HI = table(4);

    private static float[] table(int kind) {
        int n = 6000;
        float[] v = new float[n];
        for (int i = 0; i < n; i++) {
            double x = (hash(i, 1, 991 + kind) - 0.5) * 4.0e6, z = (hash(i, 2, 991 + kind) - 0.5) * 4.0e6;
            v[i] = switch (kind) {
                case 0 -> cumulus(x, z, 20f);
                case 1 -> scRafts(x, z, closedCells(x, z, 20f), 20f);
                case 2 -> fbm(x * 0.6, z * 0.6, 9000f, 4, 31, 20f);
                case 3 -> fbm(x, z, 14000f, 4, 43, 20f);
                default -> cirrus(x, z, ridged(x * 0.1, z, 2500f, 3, 63, 20f), 20f);
            };
        }
        java.util.Arrays.sort(v);
        float[] q = new float[101];
        for (int i = 0; i <= 100; i++) q[i] = v[Math.min(n - 1, (int) ((long) i * (n - 1) / 100))];
        return q;
    }

    /** The threshold for cover: the pattern's q-quantile (q 0..1); past the ends a little beyond them. */
    private static float quantile(float[] table, float q) {
        if (q <= 0f) return table[0] - 0.2f;
        if (q >= 1f) return table[100] + 0.05f;
        float p = q * 100f;
        int i = Math.min(99, (int) p);
        return table[i] + (table[i + 1] - table[i]) * (p - i);
    }

    // --- legend ------------------------------------------------------------------------------------

    /** The legend's colour (ARGB) at fraction f from thin (faint grey) to thick (opaque white). */
    public static int legendColor(float f) {
        float tau = 0.2f + 14f * f * f;
        float alpha = 1f - (float) Math.exp(-K * tau);
        float bright = 0.8f + 0.2f * (1f - (float) Math.exp(-tau / 4f));
        int v = Math.round(255f * bright);
        return WeatherMapLayers.over(0xff3a4a3a, v << 16 | v << 8 | v, alpha) | 0xff000000;
    }

    // --- small helpers -----------------------------------------------------------------------------

    private static int clamp(int i, int n) {
        return Math.max(0, Math.min(n - 1, i));
    }

    /** Smooth maximum of a and b, blending within k of each other (polynomial). */
    static float smax(float a, float b, float k) {
        float h = clamp01(0.5f + 0.5f * (a - b) / k);
        return b + (a - b) * h + k * h * (1f - h);
    }

    static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    static float smooth(float a, float b, float v) {
        float t = clamp01((v - a) / (b - a));
        return t * t * (3f - 2f * t);
    }

    static float mix(float a, float b, float t) {
        return a + (b - a) * t;
    }
}
