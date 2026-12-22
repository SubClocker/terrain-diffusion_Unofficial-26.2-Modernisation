package com.github.xandergos.terraindiffusionmc.client.foliage;

/**
 * Paints the textures of the short grass and of the leaf tufts out of a resource pack's own block
 * textures. Pixels are 0xAARRGGBB, row by row from the top; no game classes here.
 */
public final class DetailImages {
    /** Rows of blades in one picture, one above the other. */
    public static final int ROWS = 2;
    /** Largest side of a painted picture: finer packs are halved until they fit. */
    static final int MAX_SIDE = 256;

    /** Each blade's height is multiplied by between this and as much over 1. */
    private static final float JITTER = 0.86f;

    private DetailImages() {
    }

    /** How a kind of ground is covered: blades per block width, their height (of half a block) and shade from root to tip. */
    public record Blades(int count, float low, float high, float root, float tip) {
        public static final Blades GRASS = new Blades(17, 0.30f, 1.00f, 0.92f, 1.10f);
        /** Low, dense cushions and threads. */
        public static final Blades FUZZ = new Blades(20, 0.18f, 0.55f, 0.92f, 1.07f);
        /** Few, uneven shoots. */
        public static final Blades SPARSE = new Blades(10, 0.18f, 0.75f, 0.92f, 1.07f);
        /** Tall dry blades only, for ground under snow: what stands out of it stands well out. */
        public static final Blades STALKS = new Blades(7, 0.85f, 1.00f, 0.92f, 1.10f);

        /** Height of the shortest blade there may be, as a share of its row of the picture. */
        float shortest() {
            return low * JITTER;
        }
    }

    /** A square picture halved (each texel the mean of four) until its side is at most {@code max}. */
    static int[] shrink(int[] px, int n, int max) {
        while (n > max) {
            int h = n / 2;
            int[] out = new int[h * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < h; x++) {
                    out[y * h + x] = mean(px[2 * y * n + 2 * x], px[2 * y * n + 2 * x + 1],
                            px[(2 * y + 1) * n + 2 * x], px[(2 * y + 1) * n + 2 * x + 1]);
                }
            }
            px = out;
            n = h;
        }
        return px;
    }

    static int shrunkSide(int n, int max) {
        while (n > max) n /= 2;
        return n;
    }

    private static int mean(int a, int b, int c, int d) {
        int aa = (a >>> 24) + (b >>> 24) + (c >>> 24) + (d >>> 24);
        if (aa == 0) return 0;
        int out = Math.min(255, (aa + 2) / 4) << 24;
        for (int s = 16; s >= 0; s -= 8) {
            int v = (a >>> 24) * (a >> s & 255) + (b >>> 24) * (b >> s & 255) + (c >>> 24) * (c >> s & 255) + (d >>> 24) * (d >> s & 255);
            out |= (v / aa) << s;
        }
        return out;
    }

    /** The mean colour of the texels that show (0xFFRRGGBB; white if there is none). */
    public static int meanColour(int[] px) {
        long n = 0, r = 0, g = 0, b = 0;
        for (int p : px) {
            if ((p >>> 24) < 128) continue;
            n++;
            r += p >> 16 & 255;
            g += p >> 8 & 255;
            b += p & 255;
        }
        if (n == 0) return 0xFFFFFFFF;
        return 0xFF000000 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
    }

    /** The texture in greys, its mean brought to a light grey: to be coloured with another colour. */
    public static int[] neutral(int[] px) {
        int m = meanColour(px);
        float mean = Math.max(8f, luma(m));
        int[] out = new int[px.length];
        for (int i = 0; i < px.length; i++) {
            int v = Math.clamp(Math.round(luma(px[i]) / mean * NEUTRAL_MEAN), 0, 255);
            out[i] = px[i] & 0xFF000000 | v << 16 | v << 8 | v;
        }
        return out;
    }

    /** The mean grey of {@link #neutral}. */
    public static final int NEUTRAL_MEAN = 200;

    private static float luma(int p) {
        return 0.30f * (p >> 16 & 255) + 0.59f * (p >> 8 & 255) + 0.11f * (p & 255);
    }

    /**
     * A picture of two rows of blades, each half a block high and a block wide, cut from the ground
     * texture {@code ground} (side n): every blade keeps the texels of its own column of the ground,
     * darker at the root and lighter at the tip.
     */
    public static int[] blades(int[] ground, int n, Blades kind, long seed) {
        int[] out = new int[n * n];
        int rowHeight = n / ROWS;
        int fill = meanColour(ground);
        for (int row = 0; row < ROWS; row++) {
            long s = DetailHash.mix(seed * 31 + row);
            int top = row * rowHeight;
            // a texel is 1/16 block in the game's own textures: finer packs get slimmer, tapering blades
            float scale = n / 16f;
            int count = Math.round(kind.count() * (scale > 1.5f ? 1.35f : 1f));
            for (int pass = 0; pass < count; pass++) {
                // back to front: the tall blades first, the short ones before them
                float rank = 1f - (pass + 0.5f) / count;
                int k = pass * 8;
                float spread = kind.low() + (kind.high() - kind.low()) * (float) Math.pow(rank, 1.25);
                float height = Math.max(1f, rowHeight * Math.min(1f, spread * (JITTER + 2f * (1f - JITTER) * DetailHash.unit(s, k))));
                float slot = ((pass * 0.61803f) % 1f + 0.9f * DetailHash.unit(s, k + 1) / count) % 1f;
                float x0 = slot * n;
                float lean = DetailHash.signed(s, k + 2) * height * 0.42f;
                float width = Math.max(1f, scale * (0.85f + 0.5f * DetailHash.unit(s, k + 3)));
                int column = (int) (DetailHash.unit(s, k + 4) * n);
                int line = (int) (DetailHash.unit(s, k + 5) * n);
                float tone = 0.92f + 0.16f * DetailHash.unit(s, k + 6);
                // a blade that would leave the picture bends the other way
                if (x0 + lean < 0f || x0 + lean > n - 1f) lean = -lean;
                int h = Math.round(height);
                for (int y = 0; y < h; y++) {
                    float t = (y + 0.5f) / h;
                    float cx = x0 + lean * (float) Math.pow(t, 1.7);
                    float half = 0.5f * Math.max(1f, width * (1f - 0.85f * t * t));
                    int from = Math.round(cx - half), to = Math.max(from + 1, Math.round(cx + half));
                    int py = top + rowHeight - 1 - y;
                    // roots stay darker the denser the grass: light reaches the upper half
                    float shade = tone * (kind.root() + (kind.tip() - kind.root()) * smooth(t * 1.25f));
                    for (int px = from; px < to; px++) {
                        if (px < 0 || px >= n) continue;
                        int c = ground[Math.floorMod(line - y, n) * n + Math.floorMod(column + px - from, n)];
                        if ((c >>> 24) < 128) c = fill;
                        // the lit side and the far side of a wide blade
                        float side = to - from > 1 ? 1.06f - 0.14f * (px - from) / (to - from - 1f) : 1f;
                        out[py * n + px] = 0xFF000000 | scaled(c, shade * side);
                    }
                }
            }
        }
        return out;
    }

    /**
     * A tuft of leaves two blocks wide (side 2n) from a leaf texture of side n: its texels at their own
     * size, within a ragged round outline, so that the edge of the card never shows as a straight line.
     */
    public static int[] tuft(int[] leaf, int n, long seed) {
        int side = 2 * n;
        int[] out = new int[side * side];
        int ox = (int) (DetailHash.unit(seed, 1) * n), oy = (int) (DetailHash.unit(seed, 2) * n);
        float cell = Math.max(1f, n / 16f);
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                int c = leaf[Math.floorMod(y + oy, n) * n + Math.floorMod(x + ox, n)];
                if ((c >>> 24) < 128) continue;
                float dx = (x + 0.5f) / n - 1f, dy = (y + 0.5f) / n - 1f;
                float r = (float) Math.sqrt(dx * dx + dy * dy);
                float a = (float) Math.atan2(dy, dx);
                // lobes around the outline, and leaves (a few texels each) missing towards it
                float edge = 0.86f + 0.06f * (float) Math.sin(3 * a + 6.28f * DetailHash.unit(seed, 3))
                        + 0.05f * (float) Math.sin(7 * a + 6.28f * DetailHash.unit(seed, 4));
                float grain = noise(x / (2.2f * cell), y / (2.2f * cell), seed);
                if (r > edge - 0.55f * grain) continue;
                out[y * side + x] = 0xFF000000 | c & 0xFFFFFF;
            }
        }
        return out;
    }

    private static float noise(float x, float y, long seed) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y);
        float fx = smooth(x - xi), fy = smooth(y - yi);
        float a = cell(xi, yi, seed), b = cell(xi + 1, yi, seed), c = cell(xi, yi + 1, seed), d = cell(xi + 1, yi + 1, seed);
        return a + (b - a) * fx + (c - a) * fy + (a - b - c + d) * fx * fy;
    }

    private static float cell(int x, int y, long seed) {
        return DetailHash.unit(DetailHash.seed(x, 7, y) ^ seed, 0);
    }

    private static float smooth(float t) {
        t = Math.clamp(t, 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    static int scaled(int c, float f) {
        int r = Math.min(255, Math.round((c >> 16 & 255) * f));
        int g = Math.min(255, Math.round((c >> 8 & 255) * f));
        int b = Math.min(255, Math.round((c & 255) * f));
        return r << 16 | g << 8 | b;
    }
}
