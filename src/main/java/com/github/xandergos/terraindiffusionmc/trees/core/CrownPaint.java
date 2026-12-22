package com.github.xandergos.terraindiffusionmc.trees.core;

/**
 * Paints the pictures of palm leaves, fern fronds, fruit and palm bark from the textures of the resource pack in use:
 * the light and dark of its leaves and bark in the shapes of leaflets and leaf scars. Pictures are grey (0xAARRGGBB)
 * and take their colour from the plant; side lengths follow the pack's.
 */
public final class CrownPaint {
    private CrownPaint() {
    }

    /** Brightness 0..1 of a texel relative to the texture's mean, squeezed towards 1. */
    private static float[] relief(int[] px) {
        float[] l = new float[px.length];
        double sum = 0;
        int n = 0;
        for (int i = 0; i < px.length; i++) {
            if ((px[i] >>> 24) < 128) {
                l[i] = -1;
                continue;
            }
            l[i] = ((px[i] >> 16 & 255) * 0.3f + (px[i] >> 8 & 255) * 0.59f + (px[i] & 255) * 0.11f) / 255f;
            sum += l[i];
            n++;
        }
        float mean = n == 0 ? 0.5f : (float) (sum / n);
        for (int i = 0; i < l.length; i++) l[i] = l[i] < 0 ? 0.95f : Math.max(0.55f, Math.min(1.45f, l[i] / Math.max(0.05f, mean)));
        return l;
    }

    private static int grey(float v, float warm) {
        int g = Math.max(0, Math.min(255, Math.round(v * 255)));
        int r = Math.max(0, Math.min(255, Math.round(v * 255 * (1 + warm)))), b = Math.max(0, Math.min(255, Math.round(v * 255 * (1 - warm))));
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    private static float hash(int a, int b) {
        return (TreeGrowth.mix(a * 0x9E3779B97F4A7C15L + b * 0xC2B2AE3D27D4EB4FL) >>> 40) / (float) (1L << 24);
    }

    /** Picture number {@code kind} of {@link CrownMesh} with a side of {@code s} (twice that for fans). */
    public static int[] paint(int kind, int[] leaves, int side, int s) {
        float[] light = relief(leaves);
        return switch (kind) {
            case CrownMesh.FEATHER -> feather(light, side, s, 4, 0.6f);
            case CrownMesh.FERN -> feather(light, side, s, 5, 0.3f);
            case CrownMesh.FAN -> fan(light, side, 2 * s);
            case CrownMesh.SWORD -> sword(light, side, s);
            case CrownMesh.BUNCH -> bunch(s);
            case CrownMesh.NUT -> nut(light, side, s);
            case CrownMesh.SPRIG -> sprig(light, side, 2 * s, false);
            case CrownMesh.NEEDLES -> sprig(light, side, 2 * s, true);
            case CrownMesh.BLOOM -> bloom(2 * s);
            case CrownMesh.PAD -> pad(light, side, s);
            default -> stalk(s);
        };
    }

    private static float light(float[] l, int side, int x, int y) {
        return l[Math.floorMod(y, side) * side + Math.floorMod(x, side)];
    }

    /** Leaflets that rise slanting from the midrib along the lower edge; the picture repeats sideways. */
    private static int[] feather(float[] l, int side, int s, int per, float slant) {
        int[] o = new int[s * s];
        for (int y = 0; y < s; y++) {
            float h = (s - 0.5f - y) / s;      // 0 at the midrib, 1 at the tips
            for (int x = 0; x < s; x++) {
                float at = ((x + 0.5f) / s - slant * h) * per;
                int id = Math.floorMod((int) Math.floor(at), per);
                float f = at - (float) Math.floor(at);
                float len = 0.86f + 0.14f * hash(id, 3);
                float half = 0.41f * (1f - 0.6f * h / len);
                float d = Math.abs(f - 0.5f);
                float v;
                if (h * s < 1.3f) v = 1.0f;                                // the midrib
                else if (h < len && d < half) {
                    // a fold along the leaflet: one half in the light, one in the shade
                    v = (f < 0.5f ? 0.93f : 0.77f) * (0.82f + 0.18f * light(l, side, x * side / s, y * side / s)) * (0.93f + 0.14f * hash(id, 5));
                } else continue;
                o[y * s + x] = grey(Math.min(1f, v), 0f);
            }
        }
        return o;
    }

    /** A round blade of joined pleats that part into fingers; the stalk joins at the middle, a quarter up. */
    private static int[] fan(float[] l, int side, int s) {
        int[] o = new int[s * s];
        int fingers = 21;
        double spread = Math.toRadians(272);
        for (int y = 0; y < s; y++) {
            for (int x = 0; x < s; x++) {
                float dx = (x + 0.5f) / s - 0.5f, dy = 0.75f - (y + 0.5f) / s;
                float r = (float) Math.sqrt(dx * dx + dy * dy) * 2f;       // 1 at the picture's edge to the sides
                double a = Math.atan2(dx, dy) / spread + 0.5;
                if (a < 0 || a > 1) continue;
                float at = (float) (a * fingers);
                int id = (int) at;
                float f = at - id, d = Math.abs(f - 0.5f) * 2f;
                float len = (0.86f + 0.14f * (float) Math.cos((a - 0.5) * 2.6)) * (0.92f + 0.08f * hash(id, 7)) * 1.02f;
                float split = 0.52f;
                if (r > len) continue;
                if (r > split && d > 1f - 0.88f * (r - split) / (len - split)) continue;
                float v = (f < 0.5f ? 0.95f : 0.72f) * (0.84f + 0.16f * light(l, side, x * side / s * 2, y * side / s * 2)) * (0.86f + 0.14f * Math.min(1f, r * 2.2f));
                o[y * s + x] = grey(Math.min(1f, v), 0f);
            }
        }
        return o;
    }

    private static int[] sword(float[] l, int side, int s) {
        int[] o = new int[s * s];
        for (int y = 0; y < s; y++) {
            float h = (s - 0.5f - y) / s;
            float half = 0.5f * (h < 0.25f ? 0.75f + h : (float) Math.pow(1f - (h - 0.25f) / 0.75f, 0.7));
            for (int x = 0; x < s; x++) {
                float d = Math.abs((x + 0.5f) / s - 0.5f);
                if (d > Math.max(half, 0.5f / s)) continue;
                float v = (0.72f + 0.3f * (1 - d * 2)) * (0.86f + 0.14f * light(l, side, x * side / s, y * side / s)) * (0.8f + 0.2f * h);
                o[y * s + x] = grey(Math.min(1f, v), 0f);
            }
        }
        return o;
    }

    /** Hanging strings of small fruit. */
    private static int[] bunch(int s) {
        int[] o = new int[s * s];
        float u = s / 16f;
        for (int k = 0; k < 7; k++) {
            float x0 = (2.2f + k * 1.95f) * u, len = (0.72f + 0.28f * hash(k, 9)) * s, drift = (k - 3) * 0.32f * u;
            for (int j = 0; j * 2.1f * u < len; j++) {
                float cy = (j * 2.1f + 1.2f + hash(k, j + 20)) * u, cx = 8 * u + (x0 - 8 * u) * Math.min(1f, 0.35f + cy / s) + drift * cy / s;
                float r = (0.95f + 0.25f * hash(k * 31 + j, 11)) * u;
                for (int y = (int) (cy - r); y <= cy + r; y++) {
                    for (int x = (int) (cx - r); x <= cx + r; x++) {
                        if (x < 0 || y < 0 || x >= s || y >= s) continue;
                        float dx = (x + 0.5f - cx) / r, dy = (y + 0.5f - cy) / r;
                        if (dx * dx + dy * dy > 1.1f) continue;
                        o[y * s + x] = grey(Math.min(1f, 0.8f - 0.2f * dx - 0.2f * dy), 0f);
                    }
                }
            }
        }
        return o;
    }

    private static int[] nut(float[] l, int side, int s) {
        int[] o = new int[s * s];
        for (int y = 0; y < s; y++) for (int x = 0; x < s; x++) o[y * s + x] = grey(Math.min(1f, 0.84f * (0.88f + 0.12f * light(l, side, x * side / s, y * side / s))), 0f);
        return o;
    }

    /** A twig that branches from the foot of the picture, set with small leaves or with needles. */
    private static int[] sprig(float[] l, int side, int s, boolean needles) {
        int[] o = new int[s * s];
        float u = s / 32f;
        int stems = needles ? 9 : 7;
        for (int k = 0; k < stems; k++) {
            float lean = (k - (stems - 1) / 2f) / ((stems - 1) / 2f);
            float len = (needles ? 27f : 25f) * (1f - 0.3f * lean * lean) * (0.86f + 0.14f * hash(k, 70)), from = 2f * hash(k, 71);
            float x = 16 + lean * 2.5f, y = 31.5f - from;
            float dir = lean * 0.62f;
            for (float t = 0; t < len; t += 0.5f) {
                x += 0.5f * (float) Math.sin(dir);
                y -= 0.5f * (float) Math.cos(dir);
                dir *= 0.985f;
                blot(o, s, x * u, y * u, 0.5f * u, 0.62f);
                int j = Math.round(t * 2);
                if (needles) {
                    if (t > 2 && j % 2 == 0) {
                        int d = j % 4 == 0 ? 1 : -1;
                        float v = (0.78f + 0.3f * hash(k * 97 + j, 72)) * (0.72f + 0.28f * t / len) * light(l, side, (int) (x * side / 16), (int) (y * side / 16));
                        for (float w = 0.3f; w < 3.1f; w += 0.5f) blot(o, s, (x + d * w * 0.8f) * u, (y - w * 0.62f) * u, 0.5f * u, Math.min(1f, v));
                    }
                } else if (t > 3 && j % 5 == 0) {
                    int d = j % 10 == 0 ? 1 : -1;
                    float v = (0.74f + 0.32f * hash(k * 97 + j, 72)) * (0.74f + 0.26f * t / len) * light(l, side, (int) (x * side / 16), (int) (y * side / 16));
                    leaflet(o, s, (x + d * 1.9f) * u, (y - 1.1f) * u, 1.75f * u, 1.15f * u, d * 0.6f, Math.min(1f, v));
                }
            }
            if (!needles) leaflet(o, s, x * u, (y - 1) * u, 1.7f * u, 1.2f * u, -1.5f, 1f);
        }
        return o;
    }

    private static void blot(int[] o, int s, float cx, float cy, float r, float v) {
        for (int y = (int) Math.floor(cy - r); y <= cy + r; y++) {
            for (int x = (int) Math.floor(cx - r); x <= cx + r; x++) {
                if (x < 0 || y < 0 || x >= s || y >= s || Math.abs(x + 0.5f - cx) > Math.max(0.5f, r) || Math.abs(y + 0.5f - cy) > Math.max(0.5f, r)) continue;
                o[y * s + x] = grey(v, 0f);
            }
        }
    }

    /** An oval leaf with a darker lower half. */
    private static void leaflet(int[] o, int s, float cx, float cy, float a, float b, float turn, float v) {
        float c = (float) Math.cos(turn), n = (float) Math.sin(turn);
        int r = (int) Math.ceil(Math.max(a, b)) + 1;
        for (int y = (int) cy - r; y <= cy + r; y++) {
            for (int x = (int) cx - r; x <= cx + r; x++) {
                if (x < 0 || y < 0 || x >= s || y >= s) continue;
                float dx = x + 0.5f - cx, dy = y + 0.5f - cy, p = (dx * c + dy * n) / a, q = (dy * c - dx * n) / b;
                if (p * p + q * q > 1) continue;
                o[y * s + x] = grey(Math.min(1f, v * (q > 0.15f ? 0.82f : 1f)), 0f);
            }
        }
    }

    /** Small flowers over the upper half of a sprig. */
    private static int[] bloom(int s) {
        int[] o = new int[s * s];
        float u = s / 32f;
        for (int k = 0; k < 30; k++) {
            float lean = 2 * hash(k, 80) - 1, h = (float) Math.sqrt(hash(k, 81));
            float x = 16 + lean * (3 + 9 * h), y = 20 - 17 * h * (1 - 0.3f * lean * lean), r = 1.15f + 0.45f * hash(k, 82);
            leaflet(o, s, x * u, y * u, r * u, r * u, 0, 0.82f + 0.18f * hash(k, 83));
        }
        return o;
    }

    /** An egg-shaped pad with rows of thorns. */
    private static int[] pad(float[] l, int side, int s) {
        int[] o = new int[s * s];
        for (int y = 0; y < s; y++) {
            for (int x = 0; x < s; x++) {
                float dx = (x + 0.5f) / s * 2 - 1, h = 1 - (y + 0.5f) / s;
                float half = h < 0.6f ? 0.26f + 0.72f * (float) Math.sin(0.5 * Math.PI * h / 0.6) : 0.98f * (float) Math.sqrt(Math.max(0, 1 - Math.pow((h - 0.6f) / 0.4f, 2)));
                if (Math.abs(dx) > half) continue;
                float u = (x + 0.5f) * 16 / s, v = (y + 0.5f) * 16 / s;
                boolean thorn = Math.floorMod((int) u + ((int) v / 3 % 2) * 2, 4) == 1 && (int) v % 3 == 1;
                float b = thorn ? 1.0f : (0.8f + 0.06f * light(l, side, x * side / s, y * side / s)) * (Math.abs(dx) > half - 0.13f ? 0.86f : 1f);
                o[y * s + x] = grey(Math.min(1f, b), thorn ? 0.05f : 0f);
            }
        }
        return o;
    }

    private static int[] stalk(int s) {
        int[] o = new int[s * s];
        for (int y = 0; y < s; y++) for (int x = 0; x < s; x++) o[y * s + x] = grey(x * 4 / s % 2 == 0 ? 0.92f : 0.76f, 0f);
        return o;
    }

    // ------------------------------------------------------------------ bark

    /** Palm bark: rings of leaf scars ({@code boots} false) or the lattice of old leaf bases, in the relief of a log. */
    public static int[] bark(int[] log, int side, int s, boolean boots) {
        float[] l = relief(log);
        int[] o = new int[s * s];
        for (int y = 0; y < s; y++) {
            for (int x = 0; x < s; x++) {
                float u = (x + 0.5f) * 16 / s, v = (y + 0.5f) * 16 / s;
                float grain = 0.9f + 0.1f * light(l, side, x * side / s, y * side / s);
                float b;
                if (boots) {
                    // two sets of slanting rows, eight pixels to a base
                    float p = Math.floorMod((int) Math.floor((u + v)), 8) + (u + v) - (float) Math.floor(u + v), q = Math.floorMod((int) Math.floor((u - v)), 8) + (u - v) - (float) Math.floor(u - v);
                    float edge = Math.min(Math.min(p, 8 - p), Math.min(q, 8 - q));
                    b = edge < 0.9f ? 0.42f : 0.62f + 0.36f * Math.min(1f, edge / 3.2f) - 0.018f * Math.floorMod((int) v, 8);
                } else {
                    float w = v + 0.5f * (hash((int) (u / 3), 60) - 0.5f);
                    float p = w % 5.333f;
                    b = p < 0.95f ? 0.55f : p < 1.9f ? 0.98f : 0.86f - 0.018f * p;
                    if (hash((int) u, 61 + (int) (v / 5.333f)) < 0.14f) b *= 0.9f;
                }
                o[y * s + x] = grey(Math.min(1f, b * grain), 0.05f);
            }
        }
        return o;
    }

    /**
     * What each colour of a leaf texture is multiplied by to make its mean a plain grey, or null if the texture has
     * colours of its own. Leaf textures wait for a tint, but few packs keep them quite grey: those of Patrix are off by
     * 8 to 23 % of their brightest colour, green or autumn leaves painted as they should look by 50 % and more.
     */
    public static float[] toGrey(int[] px) {
        double r = 0, g = 0, b = 0;
        for (int c : px) {
            if ((c >>> 24) < 128) continue;
            r += c >> 16 & 255;
            g += c >> 8 & 255;
            b += c & 255;
        }
        double most = Math.max(r, Math.max(g, b)), least = Math.min(r, Math.min(g, b)), mean = (r + g + b) / 3;
        if (least <= 0) return most > 0 ? null : new float[]{1, 1, 1};
        return most - least > most * 0.35 ? null : new float[]{(float) (mean / r), (float) (mean / g), (float) (mean / b)};
    }
}
