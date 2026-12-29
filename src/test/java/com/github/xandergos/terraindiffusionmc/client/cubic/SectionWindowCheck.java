package com.github.xandergos.terraindiffusionmc.client.cubic;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/**
 * {@link SectionWindow} against a renderer that is played here: whatever the camera and the columns do, the renderer knows exactly the sections of its
 * columns that lie in the window, none twice, none after its column has gone; every section it could draw is among them; and it is told of no change while the
 * camera only climbs or falls a little. Two faults planted on purpose have to be told. args: number of steps
 */
public final class SectionWindowCheck {
    private static final int LOW = -694, HIGH = 748;

    private static final class Renderer {
        final Set<Long> known = new HashSet<>(), columns = new HashSet<>();
        int twice, unknown, asked;
        boolean forgets;

        static long key(int x, int y, int z) {
            return ((long) x & 0x3fffff) << 42 | ((long) z & 0x3fffff) << 20 | y & 0xfffff;
        }

        void add(int x, int y, int z) {
            asked++;
            if (forgets && (x + y + z) % 1_009 == 0) return;
            if (!known.add(key(x, y, z))) twice++;
        }

        void remove(int x, int y, int z) {
            asked++;
            if (!known.remove(key(x, y, z))) unknown++;
        }

        /** Sections in reach of the camera that it does not know, and those it knows for nothing. */
        int[] judge(SectionWindow w, int camera, int view) {
            int missing = 0, idle = known.size();
            for (long c : columns) {
                int x = (int) c, z = (int) (c >> 32);
                for (int y = Math.max(LOW, camera - view - 1); y <= Math.min(HIGH, camera + view + 1); y++) if (!known.contains(key(x, y, z))) missing++;
                for (int y = w.low(); y <= w.high(); y++) if (known.contains(key(x, y, z))) idle--;
            }
            return new int[]{missing, idle};
        }
    }

    public static void main(String[] a) {
        int steps = a.length > 0 ? Integer.parseInt(a[0]) : 4_000, bad = 0, judged = 0, still = 0, moved = 0, most = 0;
        for (int view : new int[]{2, 5, 12}) {
            Random r = new Random(7 + view);
            Renderer to = new Renderer();
            int camera = 4;
            SectionWindow w = new SectionWindow(view, LOW, HIGH, camera);
            for (int i = 0; i < steps / view; i++) {
                int before = to.asked;
                int kind = r.nextInt(100), was = camera;
                if (kind < 70) camera += r.nextInt(3) - 1;
                else if (kind < 80) camera += r.nextInt(41) - 20;
                else if (kind == 80) camera = LOW - 3 + r.nextInt(HIGH - LOW + 7); // (a jump, also a little out of the world)
                boolean f = w.follow(camera, to::add, to::remove);
                if (f) moved++;
                else {
                    still++;
                    if (to.asked != before) bad++;
                }
                for (int k = r.nextInt(3); k > 0; k--) {
                    int x = r.nextInt(9) - 4, z = r.nextInt(9) - 4;
                    long c = x & 0xffffffffL | (long) z << 32;
                    if (to.columns.add(c)) w.columnAdded(x, z, to::add);
                    else {
                        to.columns.remove(c);
                        w.columnRemoved(x, z, to::remove);
                    }
                }
                int[] j = to.judge(w, camera, view);
                judged += to.columns.size();
                most = Math.max(most, to.columns.isEmpty() ? 0 : to.known.size() / to.columns.size());
                if (j[0] + j[1] + to.twice + to.unknown > 0 || w.columns() != to.columns.size() || w.high() - w.low() >= SectionWindow.most(view)) {
                    System.out.printf("[window] view %d, step %d, camera %d (before %d): %d missing, %d for nothing, %d twice, %d unknown%n", view, i, camera, was, j[0], j[1], to.twice, to.unknown);
                    if (++bad > 5) break;
                }
            }
        }
        System.out.printf("[window] %d columns judged in %d pictures without and %d with a move of the window; at most %d sections a column of %d: %d wrong%n", judged, still, moved, most, HIGH - LOW + 1, bad);
        // planted: a renderer that loses a section now and then, and a camera that the window was not told of
        Renderer loses = new Renderer();
        loses.forgets = true;
        SectionWindow w = new SectionWindow(5, LOW, HIGH, 0);
        for (int x = 0; x < 9; x++) for (int z = 0; z < 9; z++) {
            loses.columns.add(x & 0xffffffffL | (long) z << 32);
            w.columnAdded(x, z, loses::add);
        }
        boolean told = loses.judge(w, 0, 5)[0] + loses.judge(w, 0, 5)[1] > 0;
        Renderer late = new Renderer();
        SectionWindow v = new SectionWindow(5, LOW, HIGH, 0);
        late.columns.add(0L);
        v.columnAdded(0, 0, late::add);
        boolean told2 = late.judge(v, SectionWindow.SLACK, 5)[0] == 0 && late.judge(v, SectionWindow.SLACK + 1, 5)[0] == 1;
        System.out.println("[window] planted: a lost section " + (told ? "told" : "NOT TOLD") + ", a window left behind " + (told2 ? "told" : "NOT TOLD"));
        if (judged < 1_000 || moved < 100 || still < 100) throw new IllegalStateException("next to nothing was compared");
        if (bad > 0 || !told || !told2) throw new IllegalStateException("the window of sections is wrong");
        System.out.println("[window] RESULT pass");
    }
}
