package com.github.xandergos.terraindiffusionmc.client.smooth;

import java.util.Random;

/**
 * Self-checking test of the cut borders without the game (run its main): a piece that reaches over its neighbours stays on its own slope and
 * covers all it covered before. Pushed out level instead, it would open a gap on steep ground for whoever looks up at it.
 */
public class OverlapCheck {
    public static void main(String[] args) {
        Random r = new Random(5);
        double off = 0, least = 9, most = 0, level = 0;
        for (int n = 0; n < 20000; n++) {
            // a piece of a face with any slope: two directions in its plane, not always at a right angle, and its size
            double[] a = {1, 3 * r.nextDouble() - 1.5, 0}, b = {0.6 * r.nextDouble() - 0.3, 6 * r.nextDouble() - 3, 1};
            double wide = 0.02 + r.nextDouble(), deep = 0.02 + r.nextDouble();
            float[] x = new float[4], y = new float[4], z = new float[4];
            double[][] was = new double[4][3];
            for (int i = 0; i < 4; i++) {
                double u = i < 2 ? 0 : wide, v = i == 0 || i == 3 ? 0 : deep;
                for (int e = 0; e < 3; e++) {
                    was[i][e] = (e == 0 ? 5 : 3) + a[e] * u + b[e] * v;
                }
                x[i] = (float) was[i][0];
                y[i] = (float) was[i][1];
                z[i] = (float) was[i][2];
            }
            Overlap.widen(x, y, z);
            double[] up = cross(a, b);
            double l = Math.sqrt(dot(up, up));
            for (int i = 0; i < 4; i++) {
                double[] move = {x[i] - was[i][0], y[i] - was[i][1], z[i] - was[i][2]};
                off = Math.max(off, Math.abs(dot(move, up)) / l);
                // how far each side of the piece has gone out
                for (double[] side : new double[][]{a, b}) {
                    double[] out = cross(up, side);
                    double in = dot(out, new double[]{was[(i + 2) % 4][0] - was[i][0], was[(i + 2) % 4][1] - was[i][1], was[(i + 2) % 4][2] - was[i][2]});
                    double gone = -Math.signum(in) * dot(move, out) / Math.sqrt(dot(out, out));
                    least = Math.min(least, gone);
                    most = Math.max(most, gone);
                }
                level = Math.max(level, Math.abs(Overlap.OVER * up[0]) / l);
            }
        }
        boolean flat = off < 2e-6, covers = least > 0.0004 && most < 0.0021;
        System.out.printf((flat ? "PASS" : "FAIL") + " a piece that reaches over its neighbours stays on its slope (%.7f block off, %.4f if it were pushed out level)%n", off, level);
        System.out.printf((covers ? "PASS" : "FAIL") + " it covers all it did, and %.4f to %.4f block more on each side%n", least, most);
        System.exit(flat && covers ? 0 : 1);
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }
}
