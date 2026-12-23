package com.github.xandergos.terraindiffusionmc.client.smooth;

import com.github.xandergos.terraindiffusionmc.smooth.SmoothCells;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceSection;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceShape;

import java.util.Arrays;

/**
 * Self-checking test of rounded crowns without the game (run its main): over all faces of some crowns the picture of the leaves stays
 * upright and keeps the size of its pixels, no corner moves further than it may, and a single block of leaves keeps its size.
 */
public class LeafPictureCheck {
    /** The corners of the six sides as the game's cubes have them: x, y, z of each, and its place in the picture. */
    private static final int[][] SIDES = {
            {0, 0, 1, 0, 0, 0, 1, 0, 0, 1, 0, 1}, {0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0}, {1, 1, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0},
            {0, 1, 1, 0, 0, 1, 1, 0, 1, 1, 1, 1}, {0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 1, 1}, {1, 1, 1, 1, 0, 1, 1, 0, 0, 1, 1, 0}};
    private static final int[] U = {0, 0, 1, 1}, V = {0, 1, 1, 0};
    private static final float MOST = 0.3125f + 1e-4f;
    private static int fails;

    private static void ok(boolean good, String what) {
        System.out.println((good ? "PASS " : "FAIL ") + what);
        if (!good) {
            fails++;
        }
    }

    private static boolean crown(int kind, int x, int y, int z) {
        double r = Math.hypot(Math.hypot(x - 7.5, (y - 7.5) * 1.3), z - 7.5);
        return switch (kind) {
            case 0 -> r < 5.2 && r + 1.6 * Math.sin(x * 2.1 + y) * Math.cos(z * 1.7 - y) < 5;
            case 1 -> x >= 6 && x < 9 && z >= 6 && z < 9 && y >= 4 && y < 9;
            case 2 -> Math.hypot(x - 7.5, z - 7.5) < 7 && y >= 7 && y < (Math.hypot(x - 7.5, z - 7.5) < 4 ? 10 : 9);
            default -> x == 7 && y == 7 && z == 7;
        };
    }

    public static void main(String[] args) {
        String[] names = {"a ragged round crown", "a crown three blocks wide", "a flat crown", "a single block"};
        for (int kind = 0; kind < names.length; kind++) {
            check(kind, names[kind]);
        }
        System.exit(fails == 0 ? 0 : 1);
    }

    private static void check(int kind, String name) {
        SurfaceSection s = new SurfaceSection().read((x, y, z) -> crown(kind, x, y, z) ? SmoothCells.SOLID | SmoothCells.GROUND : 0, 0, 0, 0);
        s.solve(true);
        LeafPicture picture = new LeafPicture();
        float[][] at = new float[4][3];
        int faces = 0, cut = 0;
        double lean = 0, pulled = 0, large = 0, small = 9, far = 0, out = 0, narrow = 9, before = 0;
        double[] lo = {99, 99, 99}, hi = {-99, -99, -99};
        double[] slants = new double[20000], sizes = new double[20000], lengths = new double[20000];
        for (int x = 0; x < 16; x++) {
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int k = 0; k < 6; k++) {
                        int d = (k & 1) * 2 - 1;
                        if (!crown(kind, x, y, z) || crown(kind, x + (k > 3 ? d : 0), y + (k < 2 ? d : 0), z + (k == 2 || k == 3 ? d : 0))) {
                            continue;
                        }
                        faces++;
                        for (int i = 0; i < 4; i++) {
                            int[] c = {SIDES[k][3 * i], SIDES[k][3 * i + 1], SIDES[k][3 * i + 2]};
                            int from = s.find(x + c[0], y + c[1], z + c[2]);
                            for (int e = 0; e < 3; e++) {
                                float move = s.data()[from + e] / (float) SurfaceShape.UNIT;
                                far = Math.max(far, Math.abs(move));
                                at[i][e] = c[e] + move;
                                double p = at[i][e] + (e == 0 ? x : e == 1 ? y : z);
                                lo[e] = Math.min(lo[e], p);
                                hi[e] = Math.max(hi[e], p);
                            }
                            picture.corner(i, k, c[0], c[1], c[2], at[i][0], at[i][1], at[i][2], U[i], V[i]);
                        }
                        // as it was: the picture's corners stay with the corners of the face
                        before = Math.max(before, Math.abs(grid(at, k, new float[]{0, 0, 1, 1}, new float[]{0, 1, 1, 0}, 0)[0]));
                        picture.lay();
                        for (int half = 0; half < 2; half++) {
                            double[] g = grid(at, k, picture.u, picture.v, half);
                            lean = Math.max(lean, Math.abs(g[0]));
                            pulled = Math.max(pulled, g[4]);
                            large = Math.max(large, Math.max(g[1], g[2]));
                            small = Math.min(small, Math.min(g[1], g[2]));
                            slants[2 * faces - 2 + half] = g[3];
                            sizes[2 * faces - 2 + half] = Math.max(g[1], g[2]);
                            lengths[2 * faces - 2 + half] = g[4];
                        }
                        float u0 = 9, u1 = -9, v0 = 9, v1 = -9;
                        for (int i = 0; i < 4; i++) {
                            u0 = Math.min(u0, picture.u[i]);
                            u1 = Math.max(u1, picture.u[i]);
                            v0 = Math.min(v0, picture.v[i]);
                            v1 = Math.max(v1, picture.v[i]);
                        }
                        out = Math.max(out, Math.max(Math.max(-u0, u1 - 1), Math.max(-v0, v1 - 1)));
                        narrow = Math.min(narrow, Math.min(u1 - u0, v1 - v0));
                        cut += u1 - u0 < 0.999 || v1 - v0 < 0.999 ? 1 : 0;
                    }
                }
            }
        }
        int all = 2 * faces, nine = (int) (0.9 * all);
        Arrays.sort(slants, 0, all);
        Arrays.sort(sizes, 0, all);
        Arrays.sort(lengths, 0, all);
        ok(far <= MOST, String.format("%s, %d faces: a corner moves at most %.3f block along an axis", name, faces, far));
        ok(lean < 3, String.format("%s: seen straight at the side, the picture leans by at most %.2f degrees (%.0f before)", name, lean, before));
        // a face that grew to more than a block has not enough of its picture
        ok(small > 0.99 && sizes[nine] < 1.15 && large < 1.35, String.format("%s: seen so, a pixel is %.2f to %.2f times as large as on a cube, on nine faces of ten at most %.2f times",
                name, small, large, sizes[nine]));
        ok(slants[nine] < 10 && lengths[nine] < 1.5, String.format("%s: along the sloping face itself, the rows and columns of pixels are at most %.1f degrees off a right angle"
                + " and a pixel %.2f times as long on nine faces of ten; at worst %.0f degrees and %.1f times", name, slants[nine], lengths[nine], slants[all - 1], pulled));
        ok(out < 1e-5, String.format("%s: no face shows more than its own picture (%.6f over the edge), the narrowest %.2f of it", name, Math.max(0, out), narrow));
        if (kind == 3) {
            ok(hi[0] - lo[0] > 0.74, String.format("%s of leaves stays %.2f block wide", name, hi[0] - lo[0]));
        }
        if (kind == 1) {
            ok(hi[0] - lo[0] > 2.3, String.format("%s stays %.2f blocks wide", name, hi[0] - lo[0]));
        }
    }

    /**
     * How the picture lies on one of the two triangles of a face: by how many degrees its axes lean, seen straight at the side of the block; how long a
     * pixel is along each, on a cube 1; how far the axes are from a right angle on the face itself, and how long the longer one is there.
     */
    private static double[] grid(float[][] at, int k, float[] u, float[] v, int half) {
        int i = half == 0 ? 0 : 2, j = half == 0 ? 1 : 3, l = half == 0 ? 2 : 0;
        double u1 = u[j] - u[i], v1 = v[j] - v[i], u2 = u[l] - u[i], v2 = v[l] - v[i], area = u1 * v2 - u2 * v1;
        double[] pu = new double[3], pv = new double[3];
        for (int e = 0; e < 3; e++) {
            double p1 = at[j][e] - at[i][e], p2 = at[l][e] - at[i][e];
            pu[e] = (p1 * v2 - p2 * v1) / area;
            pv[e] = (p2 * u1 - p1 * u2) / area;
        }
        int a = k < 4 ? 0 : 2, b = k < 2 ? 2 : 1;
        double leanU = Math.toDegrees(Math.atan2(Math.abs(pu[b]), Math.abs(pu[a]))), leanV = Math.toDegrees(Math.atan2(Math.abs(pv[a]), Math.abs(pv[b])));
        double lu = Math.sqrt(pu[0] * pu[0] + pu[1] * pu[1] + pu[2] * pu[2]), lv = Math.sqrt(pv[0] * pv[0] + pv[1] * pv[1] + pv[2] * pv[2]);
        double right = Math.toDegrees(Math.asin(Math.min(1, Math.abs(pu[0] * pv[0] + pu[1] * pv[1] + pu[2] * pv[2]) / (lu * lv))));
        return new double[]{Math.max(leanU, leanV), Math.hypot(pu[a], pu[b]), Math.hypot(pv[a], pv[b]), right, Math.max(lu, lv)};
    }
}
