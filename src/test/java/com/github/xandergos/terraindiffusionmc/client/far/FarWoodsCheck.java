package com.github.xandergos.terraindiffusionmc.client.far;

import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.Arrays;

/**
 * The woods of the distant land: as much ground under crowns as the biome has, whatever the width of the blocks; no block higher than
 * its ring says for the choice of what is drawn; none on water, on rock or where the biome is not known; the same place always the same.
 */
public final class FarWoodsCheck {
    private static int failed;

    public static void main(String[] args) {
        double[] out = new double[3];
        for (double cover : new double[]{0.05, 0.2, 0.5, 0.8, 0.9}) {
            for (int wide : new int[]{1, 4, 16, 128}) {
                double under = 0, high = 0, most = 0, narrow = 0;
                int n = 0;
                for (int i = 0; i < 300; i++) {
                    for (int j = 0; j < 300; j++, n++) {
                        FarWoods.at(-4000 + (j + 0.5) * wide, 9000 + (i + 0.5) * wide, wide, cover, 16, out);
                        under += out[1];
                        high += out[0];
                        most = Math.max(most, out[0]);
                    }
                }
                say(Math.abs(under / n - cover) < 0.05 && most <= 1.2 * 16 + 1, String.format("cover %.2f, blocks %d wide: %.3f under crowns, %.1f high in the mean, %.1f at most", cover, wide, under / n, high / n, most));
            }
        }
        FarWoods.at(5, 5, 1, 0, 16, out);
        say(out[0] == 0 && out[1] == 0, "no trees without cover");

        int count = 3, wood = FarWoods.pack(1, 0, 0);
        FarWoods.Trees trees = new FarWoods.Trees(new float[]{0, 0.8f, 0}, new float[]{0, 20, 0}, new int[]{-1, 0x40A030, -1}, new int[]{-1, 0x705030, -1});
        int[] own = {-1, 0x306020, 0xC0B080};
        FarColours.Paint paint = new FarColours.Paint(own, new float[]{1, 1, 1}, 0xFFFFFF, 0x808080, new int[]{-1, 0x2F6322, 0xBFB283}, trees, new byte[1 << 15]);
        say(paint.guess(0x2E6424) == 1 && paint.guess(0xC4AF80) == 2 && paint.guess(-1) == 0 && paint.guess(0x2020F0) == 0 && paint.guess(0x2E6424) == 1, "a biome from its colour, none from one that no biome has");
        say(paint.like(paint) && !paint.like(new FarColours.Paint(own, new float[]{1, 1, 1}, 0xFFFFFF, 0x808080, new int[count], new FarWoods.Trees(new float[]{0, 0.6f, 0}, trees.high(), trees.crown(), trees.floor()), new byte[0])), "other trees are another paint");

        // two rings of level land; a lake over a part, bare rock over another
        int n = FarRing.CORNERS;
        FarRing outer = ring(new FarRing(-256, -256, 60), null, paint, wood), inner = ring(new FarRing(-256, -256, 30), outer, paint, wood);
        FarRing[] rings = {inner, outer};
        FarTops tops = new FarTops(rings, null);
        while (tops.more()) ;
        ShortBuffer t = ShortBuffer.allocate(4 * FarTops.ROW * FarTops.ROW);
        IntBuffer c = IntBuffer.allocate(FarTops.ROW * FarTops.ROW);
        boolean inside = true, lake = true, rock = true, same = true, trees2 = false;
        for (int size = 0; size < 6; size++) {
            for (long[] at : new long[][]{{1000, 1000}, {-3000, 1000}, {1000, -3000}, {7600, 0}, {-9000, -9000}}) {
                t.clear();
                c.clear();
                tops.make(at[0], at[1], size, t, c);
                tops.bounds(at[0], at[1], (long) FarBlocks.SIDE << size);
                double high = tops.high;
                for (int i = 0; i < FarBlocks.SIDE; i++) {
                    for (int j = 0; j < FarBlocks.SIDE; j++) {
                        int top = t.get(4 * (i * FarTops.ROW + j));
                        long x = at[0] + ((long) j << size), z = at[1] + ((long) i << size);
                        inside &= top <= high + 1;
                        if (x < -2100 && z > 0 && x > -5000 && z < 5000) lake &= top < 60;
                        if (z < -2100 && x > 0 && z > -5000 && x < 5000) rock &= top == 50;
                        trees2 |= top > 65;
                    }
                }
                int[] first = Arrays.copyOf(c.array(), c.capacity());
                t.clear();
                c.clear();
                tops.make(at[0], at[1], size, t, c);
                same &= Arrays.equals(first, c.array());
            }
        }
        say(trees2, "there are trees");
        say(inside, "no block higher than its ring says");
        say(lake, "none on the lake");
        say(rock, "none on rock");
        say(same, "the same each time");
        boolean fits = true;
        for (int k = 0; k <= FarRing.CELLS; k += 2) fits &= inner.lit(k) == outer.lit(outer.nearest(inner.i0, inner.j0 + k));
        say(fits, "the smooth land of two rings has the same height at their edge");
        System.out.println(failed == 0 ? "PASS" : "FAIL: " + failed);
        if (failed > 0) System.exit(1);
    }

    private static FarRing ring(FarRing r, FarRing outer, FarColours.Paint paint, int wood) {
        int n = FarRing.CORNERS;
        float[] h = new float[n * n], w = FarRing.sea();
        int[] c = new int[n * n], own = new int[n * n];
        for (int k = 0; k < n * n; k++) {
            double x = (r.j0 + k % n) * r.cell, z = (r.i0 + k / n) * r.cell;
            boolean lake = x < -2000 && z > -100, rock = z < -2000 && x > -100;
            h[k] = lake ? 40 : 50;
            if (lake) w[k] = 55;
            c[k] = FarRing.SOFT << 24 | 0x306020;
            own[k] = lake ? 0 : rock ? FarWoods.pack(1, 1, 0) : wood;
        }
        r.woods(own, paint, outer);
        r.join(h, w, c, outer);
        return r;
    }

    private static void say(boolean ok, String what) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (!ok) failed++;
    }
}
