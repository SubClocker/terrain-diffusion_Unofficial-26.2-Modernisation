package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.Arrays;

/**
 * Checks the streams of {@link SeaStreams} on a planet made of plain shapes: two continents from pole to pole
 * with an ocean between them, open to the pole's sea.
 * <ul>
 *   <li>The same answer whichever column the map starts with, and with north and south changed over.</li>
 *   <li>The west shore of a continent is warmed, its east shore is not.</li>
 *   <li>A sea lane round the globe stops the stream, and closing the lane or an opening bit by bit changes the shore's
 *   temperature in small steps, never at once.</li>
 *   <li>The cold stream runs along the west shore nearer the equator, not along the east shore, and an island a few
 *   cells wide has next to none.</li>
 * </ul>
 */
public final class SeaStreamsCheck {
    private static final int W = 1296, H = 649;
    private static final double[] LAT = new double[H];
    private static int bad;

    public static void main(String[] args) {
        for (int r = 0; r < H; r++) LAT[r] = 90 - 180.0 * r / (H - 1);
        float[] t = new float[W * H];
        for (int k = 0; k < t.length; k++) t[k] = (float) (28 - 45 * Math.pow(Math.sin(Math.toRadians(LAT[k / W])), 2));

        byte[] land = world(90, 90);
        float[] d = SeaStreams.warmth(land, t, LAT, W);
        byte[] turned = new byte[land.length], over = new byte[land.length];
        for (int k = 0; k < land.length; k++) {
            turned[k / W * W + (k + 500) % W] = land[k];
            over[(H - 1 - k / W) * W + k % W] = land[k];
        }
        float[] a = SeaStreams.warmth(turned, t, LAT, W), b = SeaStreams.warmth(over, t, LAT, W);
        double da = 0, db = 0;
        for (int k = 0; k < land.length; k++) {
            da = Math.max(da, Math.abs(d[k] - a[k / W * W + (k + 500) % W]));
            db = Math.max(db, Math.abs(d[k] - b[(H - 1 - k / W) * W + k % W]));
        }
        say(da < 1e-4, "the same with the map's first column 500 further on: largest difference " + da);
        say(db < 1e-4, "the same with north and south changed over: largest difference " + db);
        say(Arrays.equals(d, SeaStreams.warmth(land, t, LAT, W)), "the same when asked again");

        double west = at(d, 64, 602), east = at(d, 64, 898);
        say(west > 2 && east < west / 4, String.format("at 64 degrees: %.1f K on a west shore, %.1f K on an east shore", west, east));

        // the continents reach the ice cap at 80 degrees less and less, and a sea lane opens round the globe
        double first = Double.NaN, last = Double.NaN, step = 0, prev = Double.NaN;
        for (double end = 78; end >= 72.5; end -= 180.0 / (H - 1)) {
            double v = at(SeaStreams.warmth(world(end, 80), t, LAT, W), 76, 590);
            if (Double.isNaN(prev)) first = v;
            else step = Math.max(step, Math.abs(v - prev));
            prev = last = v;
        }
        say(first > 1 && last < 0.1 && step < 0.35 * first,
                String.format("a lane opens round the globe: %.1f K falls to %.1f K, at most %.1f K at a time", first, last, step));

        // the opening of the pole's sea at 66 degrees narrows to nothing: what is left is that sea's own stream
        step = 0;
        prev = first = Double.NaN;
        for (int w = 60; w >= 0; w -= 4) {
            byte[] m = world(90, 90);
            for (int r = 0; r < H; r++) {
                if (Math.abs(LAT[r] - 66) > 0.6) continue;
                for (int c = 0; c < W; c++) if (Math.floorMod(c - 600 + w, W) > w) m[r * W + c] = 1;
            }
            double v = at(SeaStreams.warmth(m, t, LAT, W), 68, 599);
            if (Double.isNaN(prev)) first = v;
            else step = Math.max(step, Math.abs(v - prev));
            prev = v;
        }
        say(first > 2 && prev < 0.5 * first && step < 0.35 * (first - prev),
                String.format("an opening closes: %.1f K falls to %.1f K, at most %.1f K at a time", first, prev, step));

        float[] cold = SeaStreams.coldShare(land, LAT, W), ca = SeaStreams.coldShare(turned, LAT, W), cb = SeaStreams.coldShare(over, LAT, W);
        da = db = 0;
        for (int k = 0; k < land.length; k++) {
            da = Math.max(da, Math.abs(cold[k] - ca[k / W * W + (k + 500) % W]));
            db = Math.max(db, Math.abs(cold[k] - cb[(H - 1 - k / W) * W + k % W]));
        }
        say(da < 1e-4 && db < 1e-4, "the cold stream, first column 500 further on and north and south changed over: " + da + ", " + db);
        for (int r = 0; r < H; r++) if (Math.abs(LAT[r] - 28) < 1) for (int c = 398; c < 402; c++) land[r * W + c] = 1;
        float[] isle = SeaStreams.coldShare(land, LAT, W);
        double isles = 0;
        for (int r = 0; r < H; r++) for (int c = 201; c < 398; c++) isles = Math.max(isles, isle[r * W + c] - cold[r * W + c]);
        say(at(cold, 28, 598) > 0.5 && at(cold, 28, 602) > 0.4 && at(cold, 28, 902) < 0.05 && at(cold, 5, 598) == 0 && at(cold, 50, 598) == 0 && isles < 0.15,
                String.format("at 28 degrees: share of the cold stream %.2f off a west shore, %.2f on it, %.2f off an east shore; an island adds %.2f",
                        at(cold, 28, 598), at(cold, 28, 602), at(cold, 28, 902), isles));
        System.out.println(bad == 0 ? "PASS" : bad + " FAILED");
        if (bad > 0) System.exit(1);
    }

    /** Land in columns 0-199 and 600-899 from the equator to {@code end} degrees, and all round the poles from {@code cap} on. */
    private static byte[] world(double end, double cap) {
        byte[] m = new byte[W * H];
        for (int r = 0; r < H; r++) {
            double a = Math.abs(LAT[r]);
            for (int c = 0; c < W; c++) if (a >= cap || a <= end && (c < 200 || c >= 600 && c < 900)) m[r * W + c] = 1;
        }
        return m;
    }

    private static double at(float[] d, double lat, int col) {
        int r = 0;
        while (LAT[r] > lat) r++;
        return d[r * W + col];
    }

    private static void say(boolean ok, String s) {
        System.out.println((ok ? "ok      " : "FAILED  ") + s);
        if (!ok) bad++;
    }
}
