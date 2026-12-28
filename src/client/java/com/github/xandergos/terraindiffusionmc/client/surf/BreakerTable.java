package com.github.xandergos.terraindiffusionmc.client.surf;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * The cross-section of a wave as it steepens, throws its lip and closes over a tube, from a stored simulation: the fully
 * nonlinear potential flow of a solitary wave that shoals and overturns on a 1:15 slope (Longuet-Higgins and Cokelet
 * 1976's mixed Eulerian-Lagrangian method with Cauchy's integral, Vinje and Brevig 1981; the case of Grilli, Svendsen
 * and Subramanya 1997), made by {@code tools/surf/breaking_wave.py}. What follows the touch-down is no longer potential
 * flow: the splash-up thrown ahead of the plunging jet (Peregrine 1983) and the turbulent bore (Svendsen 1984's roller)
 * are drawn frames after it.
 *
 * <p>Each frame has the same {@link #POINTS} points from the trough behind the wave over the back ({@link #REAR} points),
 * the crest, the lip to its tip ({@link #TOP}), its underside to the back of the tube ({@link #UNDER}) and the face down
 * to the trough ahead ({@link #FACE}). Lengths are in breaker heights, x ahead of the crest's travelling place, y over
 * the trough. The stage p is 0 when the face first stands vertical and 1 when the jet touches the water, {@link #TOUCH}
 * {@code (H / g)^(1/2)} later; the drawn frames go on to {@link #BORE}.
 */
public final class BreakerTable {
    public static final int REAR = 10, TOP = 7, UNDER = 8, FACE = 9, POINTS = REAR + TOP + UNDER + FACE;
    /** Stage by which the wave has become a bore. */
    public static final double BORE = 2.8;
    /** Time from the vertical face to the touch-down in (H / g)^(1/2). */
    public final float touch;
    private final float[] stage;
    private final float[][] x, y;
    private final float[] boreX = new float[POINTS], boreY = new float[POINTS];

    private static BreakerTable shared;

    public static synchronized BreakerTable get() {
        if (shared == null) {
            try (InputStream in = BreakerTable.class.getResourceAsStream("/td_surf/breaker.bin")) {
                if (in == null) throw new IOException("missing td_surf/breaker.bin");
                shared = new BreakerTable(new DataInputStream(new java.io.BufferedInputStream(in)));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return shared;
    }

    BreakerTable(DataInputStream in) throws IOException {
        int frames = in.readInt(), points = in.readInt();
        if (points != POINTS || frames < 2 || frames > 200) throw new IOException("bad breaker table");
        touch = in.readFloat();
        int extra = 2;
        stage = new float[frames + extra];
        x = new float[frames + extra][POINTS];
        y = new float[frames + extra][POINTS];
        for (int f = 0; f < frames; f++) {
            stage[f] = in.readFloat();
            for (int i = 0; i < POINTS; i++) {
                x[f][i] = in.readFloat();
                y[f][i] = in.readFloat();
            }
        }
        bore();
        after(frames);
    }

    /**
     * The turbulent bore: a front that tumbles down at about forty degrees and a long low back, nine heights long (a broken
     * wave has the shape of a saw's tooth, its back falls away nearly evenly to the next wave; the numbers are our choice).
     */
    private void bore() {
        for (int i = 0; i < REAR; i++) {
            // (the points close together at the crest, where the froth is)
            double t = Math.pow(1 - i / (double) (REAR - 1), 1.5);
            boreX[i] = (float) (-9 * t);
            boreY[i] = (float) (0.95 * Math.pow(1 - t, 1.3));
        }
        int m = POINTS - REAR;
        for (int i = 0; i < m; i++) {
            float t = (i + 1f) / m;
            boreX[REAR + i] = 1.35f * t + 0.1f * (float) Math.sin(Math.PI * t);
            boreY[REAR + i] = (float) (0.95 * (1 - t * t * (3 - 2 * t)) + 0.06 * Math.sin(3 * Math.PI * t) * (1 - t));
        }
    }

    /** The frames after the touch-down: the jet ploughs in and throws up a splash ahead, which the wave runs into. */
    private void after(int f) {
        float[] lx = x[f - 1], ly = y[f - 1];
        int tip = REAR + TOP - 1;
        float hit = lx[tip];
        for (int q = 0; q < 2; q++) {
            float[] ox = x[f + q], oy = y[f + q];
            stage[f + q] = q == 0 ? 1.5f : 2.2f;
            float adv = q == 0 ? 0.35f : 0.6f, fall = q == 0 ? 0.86f : 0.72f, splash = q == 0 ? 0.72f : 0.66f;
            for (int i = 0; i < POINTS; i++) {
                if (i < REAR) {
                    ox[i] = lx[i] + 0.1f * q;
                    oy[i] = ly[i] * fall;
                } else if (i <= tip) {
                    float t = (i - REAR + 1f) / TOP;
                    ox[i] = lx[i] + adv * t;
                    oy[i] = Math.max(0.28f + 0.12f * q, ly[i] * fall);
                } else if (i < REAR + TOP + UNDER) {
                    // the tube closes to a seam behind the plunging jet
                    float t = (i - tip) / (float) UNDER;
                    ox[i] = hit + adv + 0.12f * t;
                    oy[i] = 0.28f + 0.12f * q - 0.05f * (float) Math.sin(Math.PI * t) * (1 - q);
                } else {
                    // the splash-up
                    float t = (i - REAR - TOP - UNDER + 1f) / FACE;
                    ox[i] = hit + adv + 0.12f + (1.5f + 0.2f * q) * t;
                    oy[i] = (float) ((0.28 + 0.12 * q) * (1 - t) + (splash - 0.1) * Math.sin(Math.PI * Math.min(1, 1.15 * t)) * (t < 0.87 ? 1 : 0));
                    if (i == POINTS - 1) oy[i] = 0;
                }
            }
        }
        stage[f] = 1.5f;
        stage[f + 1] = 2.2f;
    }

    /** The radius of a round tube as large as the one the lip shuts, in breaker heights. */
    public double tube() {
        int f = 0, tip = REAR + TOP - 1;
        while (f < stage.length - 3 && stage[f] < 1) f++;
        double area = 0;
        for (int i = tip; i < POINTS; i++) {
            // from the tip round the tube to the water below the tip, and back up to it
            int n = i + 1 < POINTS && x[f][i] <= x[f][tip] ? i + 1 : tip;
            area += x[f][i] * y[f][n] - x[f][n] * y[f][i];
            if (n == tip) break;
        }
        return Math.sqrt(Math.abs(area) / 2 / Math.PI);
    }

    public float firstStage() {
        return stage[0];
    }

    /** The points at stage p (from {@link #firstStage}) of a wave that plunges (1) or spills (0). */
    public void sample(double p, double plunge, float[] ox, float[] oy) {
        int last = stage.length - 1;
        if (p >= BORE) {
            System.arraycopy(boreX, 0, ox, 0, POINTS);
            System.arraycopy(boreY, 0, oy, 0, POINTS);
            return;
        }
        if (p > stage[last]) {
            float t = (float) ((p - stage[last]) / (BORE - stage[last]));
            t = t * t * (3 - 2 * t);
            mix(x[last], y[last], boreX, boreY, t, ox, oy);
        } else {
            int f = 0;
            while (f < last - 1 && stage[f + 1] <= p) f++;
            float t = (float) Math.max(0, Math.min(1, (p - stage[f]) / (stage[f + 1] - stage[f])));
            mix(x[f], y[f], x[f + 1], y[f + 1], t, ox, oy);
        }
        if (plunge < 1 && p > -0.6) {
            // a spilling wave: its face never stands up; the crest crumbles down it into the bore
            int f = 0;
            while (f < last - 1 && stage[f + 1] <= -0.6) f++;
            float t = (float) Math.max(0, Math.min(1, (p + 0.6) / 2.2));
            t = t * t * (3 - 2 * t);
            float w = (float) (1 - plunge);
            for (int i = 0; i < POINTS; i++) {
                float sx = x[f][i] + (boreX[i] - x[f][i]) * t, sy = y[f][i] + (boreY[i] - y[f][i]) * t;
                ox[i] += (sx - ox[i]) * w;
                oy[i] += (sy - oy[i]) * w;
            }
        }
    }

    private static void mix(float[] ax, float[] ay, float[] bx, float[] by, float t, float[] ox, float[] oy) {
        for (int i = 0; i < POINTS; i++) {
            ox[i] = ax[i] + (bx[i] - ax[i]) * t;
            oy[i] = ay[i] + (by[i] - ay[i]) * t;
        }
    }

    /** Heights (over the wave's) of the first frame's points: the symmetrical wave before it is laid out by these. */
    float firstY(int i) {
        return y[0][i];
    }
}
