package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Who works out the caves, and when: a region is the same whether it was made ahead of time or on demand, whatever was made before
 * it; it is made once, on the thread for it alone; and nobody waits for ever. Each with the fault it looks for planted. All
 * waiting here has an end.
 */
public final class CaveWorkCheck {
    private static final long LIMIT = 3000;
    private static int failed;

    public static void main(String[] args) throws Exception {
        all();
        System.out.println(failed == 0 ? "cave work: all checks passed" : "cave work: " + failed + " checks FAILED");
        System.exit(failed == 0 ? 0 : 1);
    }

    static int all() throws Exception {
        PlantedLand land = new PlantedLand(2048, 3.75, 0, PlantedLand.Look.BEDS);
        same(land);
        alone();
        lost();
        fails();
        itself();
        letGo();
        closed();
        stops();
        cells();
        return failed;
    }

    private static void say(boolean ok, String what) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (!ok) failed++;
    }

    /** What a region of made-up land comes to: its passages and some of its blocks. */
    private static CaveWork.Maker<Integer, Long> maker(PlantedLand land, long[] memory) {
        CavePlan plan = new CavePlan(land, land, CaveNetCheck.SEED, CavePlan.MANY);
        return region -> {
            CaveNet net = plan.solve(region);
            CaveBlocks blocks = new CaveBlocks(plan, r -> net, new CaveBlocks.Land() {
                @Override public int top(int x, int z) { return (int) Math.floor(land.top(x + 0.5, z + 0.5)); }
                @Override public int water(int x, int z) { return CaveBlocks.NO_WATER; }
                @Override public int soil(int x, int z) { return 2; }
                @Override public boolean built(double x0, double z0, double x1, double z1) { return false; }
            });
            blocks.ready(region);
            long h = memory == null ? 0 : memory[0]++;
            for (Piece p : pieces(net)) h = h * 31 + p.hashCode();
            byte[] s = new byte[4096];
            int x0 = region % plan.n * plan.blocks, z0 = region / plan.n * plan.blocks;
            for (int z = z0; z < z0 + plan.blocks; z += 128)
                for (int x = x0; x < x0 + plan.blocks; x += 128) {
                    CaveBlocks.Column column = blocks.column(x, z);
                    for (int row : column.rows()) if (column.section(row * 16, s)) h = h * 31 + Arrays.hashCode(s) + row;
                }
            return h;
        };
    }

    private static List<Piece> pieces(CaveNet net) {
        List<Piece> out = new ArrayList<>();
        for (CaveNet.Piece p : net.pieces) out.add(new Piece(p.toString()));
        return out;
    }

    private record Piece(String all) {
    }

    /** Regions made on demand one after the other, against regions made ahead in another order while many ask. */
    private static void same(PlantedLand land) throws Exception {
        for (boolean memory : new boolean[]{false, true}) {
            CaveWork<Integer, Long> one = work(maker(land, memory ? new long[1] : null)), two = work(maker(land, memory ? new long[1] : null));
            long[] a = new long[4], b = new long[4];
            for (int r = 0; r < 4; r++) a[r] = one.get(r);
            for (int r = 3; r >= 0; r--) two.ahead(r);
            Thread[] t = new Thread[8];
            for (int k = 0; k < t.length; k++) {
                int r = k * 3 % 4;
                (t[k] = new Thread(() -> {
                    long v = two.get(r);
                    synchronized (b) {
                        b[r] = v;
                    }
                })).start();
            }
            for (Thread q : t) q.join(60_000);
            int differ = 0;
            for (int r = 0; r < 4; r++) if (a[r] != b[r]) differ++;
            if (memory) say(differ > 0, "planted: a region that remembers what was made before it, " + differ + " of 4 regions differ");
            else say(differ == 0 && a[0] != a[1], "regions on demand and ahead of time in another order, 8 asking: " + differ + " of 4 differ");
        }
    }

    private static <V> CaveWork<Integer, V> work(CaveWork.Maker<Integer, V> maker) {
        return new CaveWork<>("caves of a check", 8, 200, maker);
    }

    /** What became of asking on another thread within the limit: the result, "waits" or why not. */
    private static String ask(CaveWork<Integer, ?> w, int key) throws InterruptedException {
        String[] out = {"waits"};
        Thread t = new Thread(() -> {
            try {
                out[0] = String.valueOf(w.get(key));
            } catch (Throwable e) {
                out[0] = e.getClass().getSimpleName();
            }
        });
        t.setDaemon(true);
        t.start();
        t.join(LIMIT);
        return out[0];
    }

    private static void alone() throws Exception {
        for (int without : new int[]{0, 1}) {
            Map<Thread, Integer> by = new ConcurrentHashMap<>();
            CaveWork<Integer, Integer> w = work(k -> {
                by.merge(Thread.currentThread(), 1, Integer::sum);
                Thread.sleep(30);
                return k;
            });
            w.without = without;
            Thread[] t = new Thread[16];
            for (int k = 0; k < t.length; k++) (t[k] = new Thread(() -> w.get(1), "asks")).start();
            for (Thread q : t) q.join(LIMIT);
            int times = by.values().stream().mapToInt(i -> i).sum();
            boolean asker = by.keySet().stream().anyMatch(q -> q.getName().equals("asks"));
            if (without == 0) say(times == 1 && !asker, "16 threads ask for one region at once: made " + times + " time, " + (asker ? "by who asked" : "by none of them"));
            else say(times > 1 && asker, "planted: who asks makes it himself, found: made " + times + " times by who asked");
        }
    }

    private static void lost() throws Exception {
        CaveWork<Integer, Integer> w = work(k -> k);
        w.without = 2;
        String healed = ask(w, 5);
        say(healed.equals("5"), "work that was never handed in is found by who waits: " + healed);
        CaveWork<Integer, Integer> blind = new CaveWork<>("caves of a check", 8, 1_000_000, k -> k);
        blind.without = 2;
        String s = ask(blind, 5);
        say(s.equals("waits"), "planted: nobody looks after it, found: after " + LIMIT + " ms the asker " + s);
    }

    private static void fails() throws Exception {
        for (int without : new int[]{0, 3}) {
            AtomicInteger tries = new AtomicInteger();
            CaveWork<Integer, Integer> w = work(k -> {
                Thread.sleep(200);
                if (tries.getAndIncrement() == 0) throw new IllegalStateException("no ground");
                return k;
            });
            w.without = without;
            String[] out = new String[6];
            Thread[] t = new Thread[out.length];
            for (int k = 0; k < t.length; k++) {
                int i = k;
                (t[k] = new Thread(() -> {
                    try {
                        out[i] = ask(w, 7);
                    } catch (InterruptedException e) {
                        out[i] = "interrupted";
                    }
                })).start();
            }
            for (Thread q : t) q.join(2 * LIMIT);
            String next = ask(w, 7);
            boolean told = Arrays.stream(out).allMatch(s -> s.equals("IllegalStateException"));
            if (without == 0) say(told && next.equals("7"), "work that fails: all " + out.length + " who waited are told, the next one gets " + next);
            else say(!next.equals("7"), "planted: what failed is kept, found: the next one gets " + next);
        }
    }

    private static void itself() throws Exception {
        for (int without : new int[]{0, 4}) {
            CaveWork<Integer, ?>[] w = new CaveWork[1];
            w[0] = work(k -> k == 1 ? w[0].get(2) : k);
            w[0].without = without;
            String s = ask(w[0], 1);
            if (without == 0) say(s.equals("IllegalStateException"), "a region that asks for another one is refused: " + s);
            else say(s.equals("waits"), "planted: not refused, found: after " + LIMIT + " ms the asker " + s);
        }
    }

    /** Another world is opened while somebody waits. */
    private static void letGo() throws Exception {
        String[] world = {"old"};
        CaveWork<Integer, String> w = work(k -> {
            String of = world[0];
            Thread.sleep(400);
            return of;
        });
        String[] got = new String[1];
        Thread t = new Thread(() -> {
            try {
                got[0] = ask(w, 3);
            } catch (InterruptedException e) {
                got[0] = "interrupted";
            }
        });
        t.start();
        Thread.sleep(150);
        world[0] = "new";
        w.clear();
        t.join(2 * LIMIT);
        say("new".equals(got[0]), "another world opened while one waits: he gets the caves of the " + got[0] + " one");
        // the old result, had nobody let go of it
        world[0] = "old";
        CaveWork<Integer, String> kept = work(k -> {
            String of = world[0];
            Thread.sleep(400);
            return of;
        });
        kept.ahead(3);
        Thread.sleep(150);
        world[0] = "new";
        String s = ask(kept, 3);
        say(s.equals("old"), "planted: nothing let go when another world opens, found: he gets the " + s + " one");
    }

    /** The world is closed while a chunk waits: whoever waits is told so, and the caves are not made anew. */
    private static void closed() throws Exception {
        for (boolean told : new boolean[]{true, false}) {
            AtomicInteger made = new AtomicInteger();
            boolean[] open = {true};
            CaveWork<Integer, Integer> w = work(k -> {
                made.incrementAndGet();
                Thread.sleep(400);
                return k;
            });
            String[] got = {"waits"};
            Thread t = new Thread(() -> {
                try {
                    got[0] = String.valueOf(told ? w.get(3, () -> open[0]) : w.get(3));
                } catch (Throwable e) {
                    got[0] = e.getClass().getSimpleName();
                }
            });
            t.start();
            Thread.sleep(150);
            open[0] = false;
            w.clear();
            t.join(2 * LIMIT);
            if (told) say(got[0].equals("null") && made.get() == 1, "world closed while a chunk waits: it gets " + got[0] + ", caves made " + made + " time");
            else say(made.get() == 2, "planted: not told that nobody needs it, found: caves made " + made + " times, the chunk of the closed world gets " + got[0]);
        }
    }

    /** The server stops while a chunk waits for caves that take long: closing the world does not wait for them, and caves that fail for lack of land are no fault then. */
    private static void stops() throws Exception {
        for (int without : new int[]{0, 6}) {
            boolean[] runs = {true};
            CaveWork<Integer, Integer> w = work(k -> {
                Thread.sleep(LIMIT);
                return k;
            });
            w.without = without;
            String[] got = {"waits"};
            Thread t = new Thread(() -> got[0] = String.valueOf(w.get(3, () -> runs[0])));
            t.setDaemon(true);
            t.start();
            Thread.sleep(100);
            runs[0] = false;
            long from = System.nanoTime();
            t.join(LIMIT / 2);
            long ms = (System.nanoTime() - from) / 1_000_000;
            if (without == 0) say(got[0].equals("null") && ms < 600, "server stops while a chunk waits for caves of " + LIMIT + " ms: it is told so after " + ms + " ms");
            else say(got[0].equals("waits"), "planted: who waits does not notice, found: after " + ms + " ms he still " + got[0]);
        }
        boolean[] runs = {true};
        CaveWork<Integer, Integer> w = work(k -> {
            runs[0] = false;
            throw new IllegalStateException("no land any more");
        });
        say(w.get(3, () -> runs[0]) == null, "no land any more because the server stops: no fault, whoever waits is told that it stops");
        // what the carver says then leaves the step undone; anything else is still a fault
        var left = com.github.xandergos.terraindiffusionmc.world.LeftUndoneCaves.step(new com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.Unwanted());
        var fault = com.github.xandergos.terraindiffusionmc.world.LeftUndoneCaves.step(new IllegalStateException("a fault"));
        say(left.equals("left undone") && fault.equals("IllegalStateException"), "a chunk whose caves are not wanted any more: " + left + "; one with a fault: " + fault);
    }

    /** Every scale: regions fill a cell and hold whole chunks. */
    private static void cells() {
        int bad = 0, plain = 0;
        for (int scale = 1; scale <= 64; scale++) {
            int size = 256 * scale, n = CavePlan.along(size), old = Math.max(1, (size + 1023) / 1024);
            if (size % n != 0 || size / n % 16 != 0 || size / n > 1024) bad++;
            if (size % old != 0 || size / old % 16 != 0) plain++;
        }
        say(bad == 0, "scales 1 to 64: regions fill the cell in whole chunks, " + bad + " exceptions");
        say(plain > 0, "planted: as few regions as possible, found: " + plain + " scales with blocks left over");
    }
}
