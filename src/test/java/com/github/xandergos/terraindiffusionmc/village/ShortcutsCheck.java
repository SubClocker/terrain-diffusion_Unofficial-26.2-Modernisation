package com.github.xandergos.terraindiffusionmc.village;

import java.util.PriorityQueue;
import java.util.Random;

/**
 * Self-checking test (run its main): what the planner uses in place of slower things of Java's gives the very same
 * answers. {@link Distance} says what {@link Math#hypot} says, also where the last digit decides, and {@link Nearest}
 * hands out cells in the order of a {@link PriorityQueue}, also those that cost the same. And the distances to water that
 * a {@link Terrain} works out are those of the plain sweeps over the ground.
 */
public class ShortcutsCheck {
    public static void main(String[] args) {
        int bad = distances() + queues() + waters();
        System.out.println(bad == 0 ? "all passed" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    private static int distances() {
        Random r = new Random(7);
        int bad = 0, close = 0;
        for (int k = 0; k < 6_000_000; k++) {
            double size = Math.pow(10, r.nextInt(9) - 3), x = (r.nextDouble() - 0.5) * size, z = r.nextInt(20) == 0 ? 0 : (r.nextDouble() - 0.5) * size;
            if (r.nextInt(4) == 0) {   // whole and half blocks, as most of them are
                x = Math.rint(2 * x) / 2;
                z = Math.rint(2 * z) / 2;
            }
            double h = Math.hypot(x, z), to = h;
            switch (r.nextInt(5)) {
                case 0 -> to = r.nextDouble() * size;
                case 1 -> to = 1e9;
                case 2 -> to = h * (1 + (r.nextDouble() - 0.5) * 1e-11);
                default -> {
                    for (int n = r.nextInt(5) - 2; n != 0; n -= Integer.signum(n)) to = n > 0 ? Math.nextUp(to) : Math.nextDown(to);
                    close++;
                }
            }
            if (to > 0 && Distance.within(x, z, to) != h < to) bad++;
            if (to >= 0 && Double.doubleToRawLongBits(Distance.least(to, x, z)) != Double.doubleToRawLongBits(Math.min(to, h))) bad++;
        }
        System.out.println(bad + " of 6,000,000 distances wrong, " + close + " of them within two last digits");
        return bad;
    }

    private static int queues() {
        Random r = new Random(8);
        int bad = 0, out = 0;
        Nearest a = new Nearest();
        for (int round = 0; round < 3000; round++) {
            PriorityQueue<long[]> b = new PriorityQueue<>((p, q) -> Long.compare(p[0], q[0]));
            int kinds = 1 + r.nextInt(round % 3 == 0 ? 3 : 200), next = 0;
            for (int k = 0; k < 600; k++) {
                if (b.isEmpty() || r.nextInt(100) < 55) {
                    long c = r.nextInt(kinds) - 5;
                    a.add(c, next);
                    b.add(new long[]{c, next++});
                } else {
                    long[] want = b.poll();
                    int got = a.poll();
                    out++;
                    if (got != want[1] || a.at != want[0]) bad++;
                }
                if (a.isEmpty() != b.isEmpty()) bad++;
            }
            a.clear();
            if (!a.isEmpty()) bad++;
        }
        System.out.println(bad + " of " + out + " cells out of turn");
        return bad;
    }

    private static int waters() {
        Random r = new Random(9);
        int bad = 0, all = 0;
        for (int round = 0; round < 4000; round++) {
            int w = 1 + r.nextInt(40), h = 1 + r.nextInt(40), kinds = r.nextInt(4), spots = r.nextInt(5);   // none, rivers, the sea, both
            Terrain t = new Terrain(0, 0, w, h);
            if (kinds > 0) for (int k = 0; k <= spots; k++) {
                int x = r.nextInt(w), z = r.nextInt(h), size = r.nextInt(6), level = r.nextInt(90);
                boolean salt = kinds == 2 || kinds == 3 && k % 2 == 0;
                for (int b = Math.max(0, z - size); b < Math.min(h, z + size + 1); b++)
                    for (int a = Math.max(0, x - size); a < Math.min(w, x + size + 1); a++) {
                        t.wy[b * w + a] = (short) (salt ? 63 : level);
                        t.sea[b * w + a] = salt;
                    }
            }
            for (int k = 0; k < 6; k++) {   // in any order: one is made of another where that is the same
                short[] got, want;
                switch ((k + round) * 5 % 4) {
                    case 0 -> {
                        got = t.waterDistance();
                        want = sweep(t, true, true);
                    }
                    case 1 -> {
                        got = t.freshDistance();
                        want = sweep(t, true, false);
                    }
                    case 2 -> {
                        got = t.seaDistance();
                        want = sweep(t, false, true);
                    }
                    default -> {
                        got = t.freshLevel();
                        want = level(t);
                    }
                }
                all++;
                if (!java.util.Arrays.equals(got, want)) bad++;
            }
        }
        System.out.println(bad + " of " + all + " distances over a ground or levels of its water wrong");
        return bad;
    }

    /** The distance to water, by the book. */
    private static short[] sweep(Terrain t, boolean fresh, boolean salt) {
        int w = t.w, h = t.h;
        short[] d = new short[w * h];
        for (int i = 0; i < d.length; i++) d[i] = t.wy[i] != Terrain.DRY && (t.sea[i] ? salt : fresh) ? 0 : (short) 16000;
        for (int turn = 0; turn < 2; turn++)
            for (int k = 0; k < d.length; k++) {
                int i = turn == 0 ? k : d.length - 1 - k, on = turn == 0 ? 1 : -1, x = i % w, z = i / w;
                for (int[] s : new int[][]{{-1, 0, 2}, {0, -1, 2}, {-1, -1, 3}, {1, -1, 3}}) {
                    int a = x + on * s[0], b = z + on * s[1];
                    if (a >= 0 && b >= 0 && a < w && b < h) d[i] = (short) Math.min(d[i], d[b * w + a] + s[2]);
                }
            }
        return d;
    }

    /** The level of the river or lake nearest to each column, by the book: that of the first neighbour one step closer to it. */
    private static short[] level(Terrain t) {
        int w = t.w, h = t.h;
        short[] d = sweep(t, true, false), v = new short[w * h];
        for (int i = 0; i < v.length; i++) v[i] = d[i] == 0 ? t.wy[i] : Terrain.DRY;
        for (int turn = 0; turn < 2; turn++)
            for (int k = 0; k < v.length; k++) {
                int i = turn == 0 ? k : v.length - 1 - k;
                if (d[i] == 0) continue;
                int x = i % w, z = i / w;
                for (int e = 0; e < 9; e++) {
                    int a = x + e % 3 - 1, b = z + e / 3 - 1, j = b * w + a;
                    if (e == 4 || a < 0 || b < 0 || a >= w || b >= h || v[j] == Terrain.DRY || d[j] + (e % 2 == 0 ? 3 : 2) != d[i]) continue;
                    v[i] = v[j];
                    break;
                }
            }
        return v;
    }
}
