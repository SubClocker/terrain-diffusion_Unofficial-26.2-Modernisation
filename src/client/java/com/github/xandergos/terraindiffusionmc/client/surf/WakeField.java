package com.github.xandergos.terraindiffusionmc.client.surf;

import com.github.xandergos.terraindiffusionmc.client.surf.WakeObstacles.Thing;
import com.github.xandergos.terraindiffusionmc.hydro.WakeFlow;

import java.util.List;

/**
 * The still picture of the water round the things that stand in it, for one square of {@link #TILE} blocks: the waves that
 * stand there ({@link WakeWaves}) with those of all the others added, the white water, the slack behind each thing. What moves
 * in it (eddies, the foam's threads) is the shader's. Pure Java, for a worker thread. Everything is reckoned from the thing's
 * own place in double precision, so it is the same however far from the world's origin.
 */
final class WakeField {
    static final int TILE = 16, PER = 8, COARSE = 2, MESH = 4, N = TILE * PER, C = TILE * COARSE;
    /** Slopes, white water and slack under this are not seen. */
    private static final double NOTHING = 0.015;
    /** The furthest a thing reaches (blocks): down the stream, and sideways and up it. */
    static final int DOWN = WakeWaves.ALONG, SIDE = WakeWaves.ASIDE + 6;
    /** Clock steps in the time after which the shaders' clock starts anew: an eddy's frequency is a whole number of them. */
    static final double ROUND = 256 * 3.2;
    private static final double STEEP = 0.44;

    private final WakeWaves waves = new WakeWaves();
    private final double[] height = new double[(N + 2) * (N + 2)], bare = new double[N * N], calm = new double[N * N];
    /** The squares of the single waves at a place, and the same times the head of the water that makes them. */
    private final double[] power = new double[(N + 2) * (N + 2)], heads = new double[(N + 2) * (N + 2)];

    /** A square's texels, four half floats each. */
    static final class Tile {
        /** {@link #PER} a block: the slopes (x, z), white water 0..1, how much slower than the river the water is 0..1. */
        final short[] fine = new short[N * N * 4];
        /** The same at {@link #COARSE} a block, averaged; and round each thing where one is from it. */
        final short[] coarse = new short[C * C * 4];
        /** {@link #COARSE} a block: how far behind the nearest thing's lower edge and beside its middle (blocks), its eddies' beat, how much this counts 0..1. */
        final short[] place = new short[C * C * 4];
        /** {@link #COARSE} a block: that thing's width (blocks), the speed of the water that comes to it (blocks/s), the surface's height over the still water at the texel's north-west corner (blocks), 1 ({@link WakeTexture} fades it in). */
        final short[] own = new short[C * C * 4];
        /** The surface's height over the still water (blocks) at the corners of {@link #MESH} squares a block, edges included. */
        final float[] high = new float[(TILE * MESH + 1) * (TILE * MESH + 1)];
        /** The mean white water at the coarse places, for the mesh without a shader pack. */
        final float[] coarseFoam = new float[C * C];
        boolean empty = true;
    }

    /** Before the squares of one picture. */
    void begin() {
        waves.begin();
    }

    /** Practice squares after the wave patterns: the first ones of a session take five times as long, until their code is compiled. */
    private static final int PRACTICE = 8;
    private int practised;

    /** Makes one more of the wave patterns that most rivers need, then draws a square for practice; false when all is ready. */
    boolean prepare() {
        if (waves.prepare()) return true;
        if (practised >= PRACTICE) return false;
        WakeObstacles.Grid g = new WakeObstacles.Grid(0, 0, 64);
        for (int k = 0; k < 64 * 64; k++) g.water(k, 1.2f + 0.2f * practised, 0.1f, 3);
        for (int i = 0; i < 30; i++) g.block((8 + i * 23 % 48) * 64 + 6 + i * 7 % 50, 0, 1, 0, 1, 99, 0.1f);
        tile(24, 24, WakeObstacles.find(g, 32, 32, 60));
        practised++;
        return true;
    }

    int tables() {
        return waves.made;
    }

    /** Whether a thing may show in the square whose north-west corner is block (bx, bz). */
    static boolean reaches(Thing t, int bx, int bz) {
        double cx = bx + 0.5 * TILE - t.x, cz = bz + 0.5 * TILE - t.z, s = cx * t.dx + cz * t.dz, n = -cx * t.dz + cz * t.dx;
        double r = 0.5 * TILE * 1.4143 + 1;
        return s > -WakeWaves.BEFORE - 0.5 * t.l - r && s < DOWN + 0.5 * t.l + r && Math.abs(n) < SIDE + 0.5 * t.d + r + 0.5 * Math.abs(t.bend) * DOWN * DOWN;
    }

    /** The square whose north-west corner is block (bx, bz). */
    Tile tile(int bx, int bz, List<Thing> things) {
        Tile out = new Tile();
        java.util.Arrays.fill(height, 0);
        java.util.Arrays.fill(power, 0);
        java.util.Arrays.fill(heads, 0);
        java.util.Arrays.fill(bare, 1);
        java.util.Arrays.fill(calm, 1);
        // (a texel more on every side)
        int e2 = (C + 2) * (C + 2);
        double[] best = new double[e2], much = new double[e2];
        float[] bs = new float[e2], bn = new float[e2], beat = new float[e2], bd = new float[e2], bv = new float[e2];
        Thing[] whose = new Thing[e2];
        for (Thing t : things) {
            if (!reaches(t, bx, bz)) continue;
            out.empty = false;
            waves(t, bx, bz);
            if (t.over > 0) hole(t, bx, bz);
            else wake(t, bx, bz);
            place(t, bx, bz, best, much, whose, bs, bn, beat, bd, bv);
        }
        if (out.empty) return out;
        limit();
        for (Thing t : things) low(t, bx, bz);
        for (int j = 0; j <= TILE * MESH; j++) {
            for (int i = 0; i <= TILE * MESH; i++) {
                int o = j * PER / MESH * (N + 2) + i * PER / MESH;
                out.high[j * (TILE * MESH + 1) + i] = (float) (0.25 * (height[o] + height[o + 1] + height[o + N + 2] + height[o + N + 3]));
            }
        }
        for (int j = 0; j < N; j++) {
            for (int i = 0; i < N; i++) {
                int o = (j + 1) * (N + 2) + i + 1, q = (j * N + i) * 4;
                double gx = (height[o + 1] - height[o - 1]) * 0.5 * PER, gz = (height[o + N + 2] - height[o - N - 2]) * 0.5 * PER, g = Math.hypot(gx, gz);
                if (g > 1e-9) {
                    // (nothing steeper than water that breaks: a wave of the greatest height, H = 0.14 L, has slopes of 0.44)
                    double k = STEEP * Math.tanh(g / STEEP) / g;
                    gx *= k;
                    gz *= k;
                }
                // (denser on the crests, where the water comes to a stand and breaks, thinner in the troughs)
                double foam = 1 - bare[j * N + i], up = height[o] / (Math.abs(height[o]) + 0.08), slack = 1 - calm[j * N + i];
                put(out.fine, q, gx, gz, Math.min(1, foam * (1 + 0.40 * up)), slack);
            }
        }
        for (int j = 0; j < C; j++) {
            for (int i = 0; i < C; i++) {
                double a = 0, b = 0, c = 0, d = 0, most = 0;
                int k = PER / COARSE;
                for (int y = 0; y < k; y++) {
                    for (int x = 0; x < k; x++) {
                        int o = ((j * k + y) * N + i * k + x) * 4;
                        a += Float.float16ToFloat(out.fine[o]);
                        b += Float.float16ToFloat(out.fine[o + 1]);
                        c += Float.float16ToFloat(out.fine[o + 2]);
                        d += Float.float16ToFloat(out.fine[o + 3]);
                        for (int e = 0; e < 4; e++) most = Math.max(most, Math.abs(Float.float16ToFloat(out.fine[o + e])));
                    }
                }
                double w = 1.0 / (k * k);
                int o = j * C + i;
                put(out.coarse, o * 4, a * w, b * w, c * w, d * w);
                out.coarseFoam[o] = (float) (c * w);
                // (nothing where the next texel is another one's, for there it goes over from the one's pattern to the other's)
                int p = (j + 1) * (C + 2) + i + 1;
                boolean alone = true;
                for (int z = -1; z <= 1; z++) for (int x = -1; x <= 1; x++) alone &= whose[p + z * (C + 2) + x] == whose[p];
                // (0: there is nothing to be seen here, and the shader is done with it)
                put(out.place, o * 4, bs[p], bn[p], beat[p], much[p] < 0.02 && most < NOTHING ? 0 : Math.max(1e-3, alone ? much[p] : 0));
                put(out.own, o * 4, bd[p], bv[p], out.high[(j * (TILE * MESH + 1) + i) * MESH / COARSE], 1);
            }
        }
        for (int j = 0; j < TILE; j++) for (int i = 0; i < TILE; i++) uneven(out, bx, bz, i, j);
        for (Thing t : things) corners(t, bx, bz, out);
        return out;
    }

    /** How much of its height a wave lacks at most at a corner of the water's faces ({@link #uneven}). */
    static final double GAPS = 0.6;

    /**
     * Where many waves add up, or a wide one stands along the blocks, corner after corner of the water's faces would lie at one
     * height ({@link #limit}): an edge as straight as a board, and to an eye close over the water it looks as if the water ended
     * there. Waves that stand in a river have no such crests, they are rows of humps. So a wave does not reach its height at every
     * corner: of any nine that touch, some do and some lack more than half of it ({@link #rank}). Nothing stands higher for it, and water
     * that is piled up before a wall ({@link #before}: no wave) stays level.
     */
    private void uneven(Tile out, int bx, int bz, int i, int j) {
        int to = (j * C + i) * COARSE * 4 + 2, o = j * PER * (N + 2) + i * PER;
        double h = Float.float16ToFloat(out.own[to]), waves = 0.25 * (power[o] + power[o + 1] + power[o + N + 2] + power[o + N + 3]);
        if (h <= 0 || waves < 1e-6) return;
        out.own[to] = Float.floatToFloat16((float) (h - GAPS * WakeFlow.smooth((rank(bx + i, bz + j) - 0.3) / 0.4) * Math.min(h, 2 * Math.sqrt(waves))));
    }

    /** How many of the eight corners round a block's corner have a smaller number of their own than it has, 0..1: neighbours are seldom alike. */
    static double rank(int x, int z) {
        long mine = number(x, z);
        int less = 0;
        for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) if (number(x + i, z + j) < mine) less++;
        return less / 8.0;
    }

    private static long number(int x, int z) {
        long h = (x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 30) * 0x94D049BB133111EBL;
        return h ^ h >>> 31;
    }

    /**
     * The picture on its way from one state of a square to the next, {@code t} 0..1: slopes, foam, slack and height run into
     * each other. Which thing's eddies come by, and at what beat, cannot be half of each: that changes in the middle, where
     * they are faded down.
     */
    static void mix(Tile a, Tile b, float t, Tile to) {
        t = t * t * (3 - 2 * t);
        mix(a.fine, b.fine, t, to.fine);
        mix(a.coarse, b.coarse, t, to.coarse);
        Tile near = t < 0.5f ? a : b;
        float much = Math.max(0.02f, Math.abs(1 - 2 * t));
        System.arraycopy(near.place, 0, to.place, 0, near.place.length);
        System.arraycopy(near.own, 0, to.own, 0, near.own.length);
        for (int i = 3; i < to.place.length; i += 4) {
            float w = Float.float16ToFloat(near.place[i]);
            // (nothing to be seen only where neither has something)
            to.place[i] = a.place[i] == 0 && b.place[i] == 0 ? 0 : Float.floatToFloat16(Math.max(1e-3f, w * much));
            to.own[i - 1] = Float.floatToFloat16(Float.float16ToFloat(a.own[i - 1]) * (1 - t) + Float.float16ToFloat(b.own[i - 1]) * t);
        }
        to.empty = false;
    }

    private static void mix(short[] a, short[] b, float t, short[] to) {
        for (int i = 0; i < to.length; i++) to[i] = Float.floatToFloat16(Float.float16ToFloat(a[i]) * (1 - t) + Float.float16ToFloat(b[i]) * t);
    }

    /** The texels of a row, {@link #from}..{@link #to}: those a thing can reach. */
    private int from, to;

    /**
     * Which of a row's {@code n} texels, {@code per} a block from {@code x0} on ({@code z}: the row; both from the thing's
     * middle), lie between {@code s0} and {@code s1} along the current and no more than {@code wide} beside its middle line.
     */
    private void row(Thing t, double x0, double z, int n, double per, double s0, double s1, double wide) {
        double lo = x0, hi = x0 + (n - 1) / per;
        wide += 0.5 * Math.abs(t.bend) * Math.max(s0 * s0, s1 * s1);
        if (Math.abs(t.dx) > 1e-6) {
            double a = (s0 - z * t.dz) / t.dx, b = (s1 - z * t.dz) / t.dx;
            lo = Math.max(lo, Math.min(a, b));
            hi = Math.min(hi, Math.max(a, b));
        }
        if (Math.abs(t.dz) > 1e-6) {
            double a = (z * t.dx - wide) / t.dz, b = (z * t.dx + wide) / t.dz;
            lo = Math.max(lo, Math.min(a, b));
            hi = Math.min(hi, Math.max(a, b));
        } else if (Math.abs(z) > wide) {
            hi = lo - 1;
        }
        from = Math.max(0, (int) Math.ceil((lo - x0) * per - 1e-3));
        to = Math.min(n - 1, (int) Math.floor((hi - x0) * per + 1e-3));
    }

    private static void put(short[] to, int o, double a, double b, double c, double d) {
        to[o] = Float.floatToFloat16((float) a);
        to[o + 1] = Float.floatToFloat16((float) b);
        to[o + 2] = Float.floatToFloat16((float) c);
        to[o + 3] = Float.floatToFloat16((float) d);
    }

    /** The waves that stand round it, added to the height. */
    private void waves(Thing t, int bx, int bz) {
        double on = WakeFlow.smooth((t.u - WakeWaves.SLOWEST) / 0.2);
        if (on <= 0) return;
        if (t.banks == 3 || t.d > 9) {
            before(t, bx, bz, on);
            if (t.banks == 3) return;
            // the ends of a wide one send out the waves
            for (int e = -1; e <= 1; e += 2) {
                if (t.banks != 0 && (t.banks == 1) != (e > 0)) continue;
                double n = e * (0.5 * t.d - 1);
                stamp(t, waves.table(t.u, 2, Math.min(t.l, 2), t.h, 0), 0.5 * (t.front(n) + t.back(n)), n, 0.8 * on, bx, bz, true);
            }
            return;
        }
        double much = on * t.share * (t.banks == 0 ? 1 : 0.8);
        if (t.over > 0) much *= t.over < 0.6 ? 1 : WakeFlow.smooth((froude(t) - 0.55) / 0.4);
        stamp(t, waves.table(t.u, t.d, t.l, t.h, t.over), 0, 0, much, bx, bz, false);
    }

    /** The Froude number of the water over the top of a thing under the surface: a part goes over it, a part round it. */
    static double froude(Thing t) {
        double up = Math.max(0, t.h - t.over);
        return t.u * t.h / (t.over + 0.6 * up) / Math.sqrt(WakeFlow.G * t.over);
    }

    private void stamp(Thing t, WakeWaves.Table w, double s0, double n0, double much, int bx, int bz, boolean end) {
        // the table's speed is not quite this one's, and no two rocks are quite alike
        double own = 1 + 0.10 * (t.own(1) - 0.5), k = w.u * w.u / (t.u * t.u) * own, high = much * t.u * t.u / (w.u * w.u) * (0.85 + 0.3 * t.own(2));
        double breaks = WakeFlow.rapid(t.river, t.h), rapid = 0.2 + 0.8 * breaks, white = (0.64 + 0.30 * breaks) * much;
        double head = WakeFlow.head(Math.min(t.u, t.river)), lean = 0.12 * (t.own(3) - 0.5), odd = 0.5 * (t.own(4) - 0.5);
        double lastS = (WakeWaves.ALONG - 1) / k, firstS = -(WakeWaves.BEFORE - 1) / k, lastN = (WakeWaves.ASIDE - 0.5) / k;
        for (int j = 0; j < N + 2; j++) {
            double z = bz + (j - 0.5) / PER - t.z;
            row(t, bx - 0.5 / PER - t.x, z, N + 2, PER, firstS + s0, lastS + s0, lastN + Math.abs(n0) + Math.abs(lean) * lastS);
            for (int i = from; i <= to; i++) {
                double x = bx + (i - 0.5) / PER - t.x, s = x * t.dx + z * t.dz - s0, n = -x * t.dz + z * t.dx - 0.5 * t.bend * s * Math.abs(s) - n0;
                if (s < firstS || s > lastS) continue;
                n -= lean * Math.max(0, s) * 0.5;
                if (Math.abs(n) > lastN) continue;
                double p = (s * k + WakeWaves.BEFORE) * WakeWaves.PER, q = Math.abs(n) * k * WakeWaves.PER;
                int a = (int) p, b = (int) q;
                double f = p - a, g = q - b;
                int o = b * WakeWaves.W + a;
                double v = between(w.height, o, f, g);
                double side = 1 + odd * n / (Math.abs(n) + 0.6);
                double h = v * high * side;
                height[j * (N + 2) + i] += h;
                power[j * (N + 2) + i] += h * h;
                heads[j * (N + 2) + i] += h * h * head;
                if (i > 0 && j > 0 && i <= N && j <= N) {
                    // (the first wave breaks; those after it only in a rapid)
                    double c = Math.max(between(w.foam, o, f, g), rapid * between(w.later, o, f, g));
                    if (c > 0) white((j - 1) * N + i - 1, Math.min(0.94, c * side * white));
                }
            }
        }
    }

    /**
     * The waves of many things add up, but in a river that runs at {@code U} the water stands nowhere higher than the
     * velocity head {@code U^2 / 2g}, however many rocks it has passed: that is all the energy it has (where it runs faster
     * between them, its surface lies the lower for it). Nor does it sink deeper here.
     */
    private void limit() {
        for (int o = 0; o < height.length; o++) {
            if (power[o] < 1e-6) continue;
            double most = heads[o] / power[o], x = height[o] / most, q = x * x;
            q *= q;
            height[o] = height[o] / Math.sqrt(Math.sqrt(Math.sqrt(1 + q * q)));
        }
    }

    private static double between(short[] h, int o, double f, double g) {
        double a = Float.float16ToFloat(h[o]), b = Float.float16ToFloat(h[o + 1]), c = Float.float16ToFloat(h[o + WakeWaves.W]), d = Float.float16ToFloat(h[o + WakeWaves.W + 1]);
        return (a * (1 - f) + b * f) * (1 - g) + (c * (1 - f) + d * f) * g;
    }

    private static double between(byte[] h, int o, double f, double g) {
        int a = h[o] & 255, b = h[o + 1] & 255, c = h[o + WakeWaves.W] & 255, d = h[o + WakeWaves.W + 1] & 255;
        return (a | b | c | d) == 0 ? 0 : ((a * (1 - f) + b * f) * (1 - g) + (c * (1 - f) + d * f) * g) * (1 / 255.0);
    }

    /** Water does not stand higher at a thing than its top: it runs over a rock that hardly comes out. Nor does it sink to the bed. */
    private void low(Thing t, int bx, int bz) {
        if (t.over > 0 || t.banks == 3 && t.rise > 1) return;
        for (int j = 0; j < N + 2; j++) {
            double z = bz + (j - 0.5) / PER - t.z;
            row(t, bx - 0.5 / PER - t.x, z, N + 2, PER, -0.5 * t.l - 2, 0.5 * t.l + 2, 0.5 * t.d + 2);
            for (int i = from; i <= to; i++) {
                double x = bx + (i - 0.5) / PER - t.x, s = x * t.dx + z * t.dz, n = -x * t.dz + z * t.dx;
                double out = Math.max(Math.max(-0.5 * t.l - s, s - 0.5 * t.l), Math.abs(n) - 0.5 * t.d);
                if (out > 2) continue;
                int o = j * (N + 2) + i;
                if (t.rise < 1) height[o] = Math.min(height[o], t.rise + 0.45 * Math.max(0, out));
                height[o] = Math.max(height[o], -0.55 * t.h);
            }
        }
    }

    /**
     * The faces of the game's water bend only at the blocks' corners, and a thing's front lies between two or three of them.
     * What the surface does there within a hand's breadth, high in the middle and low at the very edge, would be a zigzag:
     * so at the corners along the front the water stands as high as it does along most of it.
     */
    private static void corners(Thing t, int bx, int bz, Tile out) {
        if (t.over > 0 || t.banks == 3) return;
        double a = 0.5 * t.d, far = Math.hypot(a, 0.5 * t.l) + 1, high = Math.min(0.62 * WakeFlow.head(Math.min(t.u, t.river)) * t.share, t.rise - 0.05);
        for (int z = Math.max(0, (int) Math.ceil(t.z - far) - bz); z <= Math.min(TILE - 1, (int) Math.floor(t.z + far) - bz); z++) {
            for (int x = Math.max(0, (int) Math.ceil(t.x - far) - bx); x <= Math.min(TILE - 1, (int) Math.floor(t.x + far) - bx); x++) {
                double px = bx + x - t.x, pz = bz + z - t.z, s = px * t.dx + pz * t.dz, n = -px * t.dz + pz * t.dx, m = Math.abs(n) / a;
                if (m > 1 + 0.2 / a || Math.abs(t.front(n * (1 - 0.05 / a)) - s) > 0.3) continue;
                // (less towards its sides, and none where the front runs back aslant and the water is already past)
                double h = high * (1 - 0.25 * m * m) * (1 - WakeFlow.smooth((s + 0.5 * t.l - 0.1) / (0.6 * t.d)));
                int o = (z * C + x) * COARSE * 4 + 2;
                if (h > Float.float16ToFloat(out.own[o])) out.own[o] = Float.floatToFloat16((float) h);
            }
        }
    }

    /** The water piled up before a wall or a deck that is wide. */
    private void before(Thing t, int bx, int bz, double on) {
        double head = WakeFlow.head(t.u) * t.share * on, far = 0.5 + 0.22 * Math.min(t.d, 8);
        for (int j = 0; j < N + 2; j++) {
            double z = bz + (j - 0.5) / PER - t.z;
            row(t, bx - 0.5 / PER - t.x, z, N + 2, PER, -0.5 * t.l - 6 * far, 0.5 * t.l, 0.5 * t.d + 4);
            for (int i = from; i <= to; i++) {
                double x = bx + (i - 0.5) / PER - t.x, s = x * t.dx + z * t.dz, n = -x * t.dz + z * t.dx;
                if (s > 0.5 * t.l || s < -0.5 * t.l - 6 * far) continue;
                double out = Math.max(0, Math.abs(n) - 0.5 * t.d), ahead = Math.max(0, t.front(n) - s);
                height[j * (N + 2) + i] += head * Math.exp(-Math.pow(ahead / far, 1.4) - out * out * 2);
            }
        }
    }

    /** So much white water at a place. Where two things send theirs it is mostly the same, taken along from the one to the other: hardly more than the more of the two. */
    private void white(int o, double f) {
        double was = 1 - bare[o], most = Math.max(was, f), least = Math.min(was, f);
        bare[o] = (1 - most) * (1 - 0.25 * least);
    }

    /** How far down the white water in a wake falls to a third (blocks), and where the last of it ends. */
    private static double trail(Thing t) {
        return (4 + 5 * Math.min(t.u, 3)) * Math.sqrt(Math.min(t.d, 6)) * (0.8 + 0.4 * t.own(12)) * (0.6 + 0.4 * WakeFlow.rapid(t.river, t.h));
    }

    private static double foamEnd(Thing t) {
        return Math.min(3 * trail(t) + t.d, DOWN - 6);
    }

    /** White water and slack of a thing that comes through the surface. */
    private void wake(Thing t, int bx, int bz) {
        double u = t.u, a = 0.5 * t.d, bubble = WakeFlow.bubble(t.d, t.h), size = Math.sqrt(Math.min(t.d, 6));
        // foam: some bubbles along the edges from half a metre a second on, white from about 1.7 on
        double line = (0.36 * WakeFlow.smooth((u - 0.25) / 0.5) + 0.39 * WakeFlow.smooth((u - 0.8) / 1.6)) * Math.min(1, 0.5 + 0.5 * t.d) * (0.8 + 0.4 * t.own(5));
        double churn = (0.80 + 0.16 * WakeFlow.rapid(t.river, t.h)) * WakeFlow.smooth((u - 1.2) / 1.4) * Math.min(1, 0.45 + 0.55 * t.d) * (0.8 + 0.4 * t.own(6)) * t.share;
        double cushion = 0.85 * WakeFlow.smooth((u - 0.9) / 1.5) * t.share;
        // at the thing and right behind it the water is white by its speed, further down only as far as the river is a rapid
        double rapid = WakeFlow.rapid(t.river, t.h);
        double last = (0.8 + 1.25 * u) * size * (0.75 + 0.5 * t.own(7)) * (0.7 + 0.3 * rapid), trail = Math.max(last, trail(t)), end = foamEnd(t);
        // what the white water leaves in the wake: single bubbles, for ten widths and more
        double veil = 0.40 * WakeFlow.smooth((u - 1.1) / 1.3) * Math.min(1, 0.5 + 0.5 * t.d) * t.share * (0.4 + 0.6 * rapid);
        boolean wall = t.banks == 3;
        if (wall) line = churn = veil = 0;
        double slackEnd = Math.min(DOWN - 4, 20 * t.d + 4), reach = Math.max(end, slackEnd), wide = Math.max(WakeFlow.halfWidth(slackEnd, t.d), a + 1) + 1;
        double left = 0.8 + 0.4 * t.own(8), right = 0.8 + 0.4 * t.own(9), lean = 0.10 * (t.own(10) - 0.5);
        double rub = WakeFlow.friction(t.h);
        for (int j = 0; j < N; j++) {
            double z = bz + (j + 0.5) / PER - t.z;
            row(t, bx + 0.5 / PER - t.x, z, N, PER, -0.5 * t.l - 1.5, 0.5 * t.l + reach, wide);
            for (int i = from; i <= to; i++) {
                double x = bx + (i + 0.5) / PER - t.x, s = x * t.dx + z * t.dz, n = -x * t.dz + z * t.dx - 0.5 * t.bend * s * Math.abs(s);
                if (s < -0.5 * t.l - 1.5 || s > 0.5 * t.l + reach || Math.abs(n) > wide) continue;
                n -= lean * Math.max(0, s);
                double m = Math.abs(n), back = s - t.back(n), ahead = t.front(n) - s;
                int o = j * N + i;
                double d = wall ? 1.0 * WakeFlow.smooth(1 - back / 9) * (back > -0.5 ? 1 : 0) : t.share * WakeFlow.deficit(back, n, t.d, t.h, bubble, rub);
                if (!wall) d *= WakeFlow.smooth((slackEnd - back) / (0.35 * slackEnd));
                if (d > 0) calm[o] = Math.min(calm[o], 1 - Math.min(0.97, d));   // (as WakeObstacles.shade)
                double f = 0;
                // the cushion the water makes before it, wrapped round the corners
                if (cushion > 0 && ahead > -0.6 && ahead < 1.2 && m < a + 0.5) {
                    double out = Math.max(0, m - a), e = Math.max(0, ahead), rough = grain(t, n * 2.7, s * 2.7, 1);
                    f = Math.max(f, cushion * Math.exp(-Math.pow(Math.hypot(e, out) / (0.10 + 0.06 * u * (0.5 + rough) * Math.min(1, t.d)), 2)));
                }
                if (back > -0.4 * t.l - 0.2 && back < end) {
                    double b = Math.max(0, back), fade = Math.min(1, 0.45 * Math.exp(-b / last) + 0.75 * Math.exp(-b / trail)) * WakeFlow.smooth((end - b) / (0.3 * end));
                    if (line > 0.01) {
                        // the lines where the slack and the fast water rub, closing behind the slack and spreading after it
                        double close = WakeFlow.smooth(b / (1.6 * bubble)), at = a * (1 + 0.10 * b / Math.max(bubble, 0.3) * (1 - close) - 0.25 * close) + 0.05 * b;
                        double thick = 0.10 + 0.07 * Math.sqrt(b * Math.min(t.d, 2)) + 0.02 * b, off = (m - at) / thick;
                        double rough = grain(t, s * 1.6, Math.signum(n) * 5, 2);
                        f = Math.max(f, line * (n < 0 ? left : right) * Math.exp(-off * off) * fade * (0.45 + 0.9 * rough) * WakeFlow.smooth((back + 0.5 * t.l + 0.2) * 3));
                    }
                    if (churn > 0.01 && back > -0.1) {
                        double w = a * (1.05 + 0.14 * b), in = 1 - WakeFlow.smooth((m / w - 0.65) / 0.6), rough = grain(t, s * 1.9, n * 2.6, 3);
                        double c = Math.exp(-Math.pow(Math.max(0, b - 0.8 * bubble) / (0.75 * last), 1.3));
                        f = Math.max(f, churn * in * c * (0.35 + 1.0 * rough));
                    }
                    if (veil > 0.01 && back > 0) {
                        double w = WakeFlow.halfWidth(b, t.d), in = 1 - WakeFlow.smooth((m / w - 0.4) / 0.6), rough = grain(t, s * 0.8, n * 1.9, 6);
                        f = Math.max(f, veil * in * Math.exp(-b / trail) * (0.45 + 1.1 * rough) * WakeFlow.smooth((end - b) / (0.3 * end)));
                    }
                }
                if (f > 0) white(o, Math.min(0.96, f));
            }
        }
    }

    /** Behind a rock under the surface: where the water shoots over it faster than waves run, it drops and breaks. */
    private void hole(Thing t, int bx, int bz) {
        double white = 0.85 * WakeFlow.smooth((froude(t) - 0.95) / 0.7);
        if (white <= 0.01) return;
        double a = 0.5 * t.d, last = (0.5 + 0.6 * t.u) * Math.sqrt(Math.min(t.d, 4)) * (0.8 + 0.4 * t.own(7));
        for (int j = 0; j < N; j++) {
            double z = bz + (j + 0.5) / PER - t.z;
            row(t, bx + 0.5 / PER - t.x, z, N, PER, 0.4 * t.l - 0.3, 0.4 * t.l + 4 * last, a + 1);
            for (int i = from; i <= to; i++) {
                double x = bx + (i + 0.5) / PER - t.x, s = x * t.dx + z * t.dz, n = -x * t.dz + z * t.dx, b = s - 0.4 * t.l;
                if (b < -0.3 || b > 4 * last || Math.abs(n) > a + 1) continue;
                double rough = grain(t, s * 1.7, n * 2.3, 4), in = 1 - WakeFlow.smooth((Math.abs(n) / a - 0.45 - 0.3 * rough) / 0.5);
                double f = white * in * WakeFlow.smooth((b + 0.3) / 0.35) * Math.exp(-Math.pow(Math.max(0, b - 0.3) / last, 1.2)) * (0.45 + 0.8 * rough);
                if (f > 0) white(j * N + i, Math.min(0.95, f));
            }
        }
    }

    /** Which thing's eddies come by here: those of the nearest up the river, of all in whose wake it lies. */
    private void place(Thing t, int bx, int bz, double[] best, double[] much, Thing[] whose, float[] bs, float[] bn, float[] beat, float[] bd, float[] bv) {
        if (t.over > 0 || t.banks == 3) return;
        double street = WakeFlow.shedding(t.d, t.h) * t.share, reach = Math.min(DOWN - 2, Math.max(22 * t.d + 3, foamEnd(t) + 4));
        // (the picture's water runs at so many blocks a second for each m/s)
        double f = WakeFlow.STROUHAL * t.u * com.github.xandergos.terraindiffusionmc.world.WaterDrag.BLOCKS_PER_METRE / t.d;
        int whole = (int) Math.max(1, Math.min(2047, Math.round(f * ROUND * (0.93 + 0.14 * t.own(11)))));
        double widest = WakeFlow.halfWidth(reach, t.d) + 0.4;
        for (int j = 0; j < C + 2; j++) {
            double z = bz + (j - 0.5) / COARSE - t.z;
            row(t, bx - 0.5 / COARSE - t.x, z, C + 2, COARSE, -0.5 * t.l - 2, 0.5 * t.l + reach, 3 * widest);
            for (int i = from; i <= to; i++) {
                double x = bx + (i - 0.5) / COARSE - t.x, s = x * t.dx + z * t.dz, n = -x * t.dz + z * t.dx - 0.5 * t.bend * s * Math.abs(s), b = s - 0.5 * t.l;
                if (b < -t.l - 2 || b > reach) continue;
                double w = WakeFlow.halfWidth(b, t.d) + 0.4, q = n / (1.5 * w);
                q *= q;
                if (q > 4) continue;   // (nothing left of it)
                double e = Math.exp(-q * q) * WakeFlow.smooth((reach - b) / Math.min(8, 0.6 * reach)) * WakeFlow.smooth((b + t.l + 2) / 1.5);
                e *= 0.15 + 0.85 * street;
                int o = j * (C + 2) + i;
                double right = Math.exp(-q * q - Math.max(0, b) / (3 + 3 * t.d)) * WakeFlow.smooth((b + t.l + 2) / 1.5);
                if (right > best[o]) {
                    best[o] = right;
                    whose[o] = t;
                    much[o] = e;
                    bs[o] = (float) b;
                    bn[o] = (float) n;
                    beat[o] = whole;
                    bd[o] = (float) t.d;
                    bv[o] = (float) (t.u * com.github.xandergos.terraindiffusionmc.world.WaterDrag.BLOCKS_PER_METRE);
                }
            }
        }
    }

    /** Value noise in the thing's own frame, 0..1. */
    private static double grain(Thing t, double a, double b, int salt) {
        double i = Math.floor(a), j = Math.floor(b), f = a - i, g = b - j;
        f = f * f * (3 - 2 * f);
        g = g * g * (3 - 2 * g);
        long s = t.seed + salt * 0x9E3779B97F4A7C15L;
        return (hash(s, (long) i, (long) j) * (1 - f) + hash(s, (long) i + 1, (long) j) * f) * (1 - g) + (hash(s, (long) i, (long) j + 1) * (1 - f) + hash(s, (long) i + 1, (long) j + 1) * f) * g;
    }

    private static double hash(long s, long i, long j) {
        long h = (s ^ i * 0x8da6b343L ^ j * 0xd8163841L) * 0xBF58476D1CE4E5B9L;
        h = (h ^ h >>> 29) * 0x94D049BB133111EBL;
        return (h >>> 12) * 0x1p-52;
    }
}
