package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Self-checking test (call {@link #run} with the game's folder known to the loader): a road is the same whoever asks for it
 * first, in whatever order, also when a thread asks first that may not wait and so knows only a part of the settlement
 * list; and a question about a road reads only a few regions of that list.
 */
public class RoadNetworkCheck {
    private static final int SCALE = 8, R = 16 * 256 * SCALE;
    private static final AtomicInteger surveys = new AtomicInteger();
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    private static double hills(double i, double j, long seed) {
        return Layout.noise(i, j, 9, seed) + 0.4 * Layout.noise(i, j, 3, seed + 1) - 0.52;
    }

    /** A made-up country with seas, climates and rivers. */
    static void country(int scale, long seed) {
        SettlementIndex.setForTools(scale, seed, 1);
        SiteClimate.setSource((i, j) -> new float[]{(float) (hills(i, j, seed) * 1600), (float) (4 + 20 * Layout.noise(i, j, 14, seed + 2)),
                800f, (float) (300 + 1100 * Layout.noise(i, j, 11, seed + 3)), 30});
        SiteSurvey.source = (ci0, cj0, n) -> {
            surveys.incrementAndGet();
            float[][] d = new float[6][n * n];
            for (int k = 0; k < n * n; k++) {
                int i = ci0 + k / n, j = cj0 + k % n, to = -1;
                float e = (float) (hills(i, j, seed) * 1600), low = e;
                for (int q = 0; q < 8; q++) {
                    float o = (float) (hills(i + HydroNetwork.DI[q], j + HydroNetwork.DJ[q], seed) * 1600);
                    if (o >= low) continue;
                    low = o;
                    to = q;
                }
                double u = SettlementIndex.unit(SettlementIndex.mix(seed, i, j));
                float flow = u < 0.6 ? 0 : (float) Math.pow(10, 3 * (u - 0.6) / 0.4);
                d[0][k] = e;
                d[1][k] = d[2][k] = e - 20;
                d[3][k] = flow;
                d[4][k] = to;
                d[5][k] = e <= 0 ? HydroNetwork.SEA : flow > 3 ? HydroNetwork.RIVER : 0;
            }
            return d;
        };
        RoadNetwork.missed();
    }

    private static String says(RoadNetwork.Link l) {
        return l.cls + " " + l.width + " " + l.traffic + " " + Arrays.hashCode(l.xs) + " " + Arrays.hashCode(l.zs) + " " + l.tAnn + " " + l.hi;
    }

    /** Every road met on the way through these squares. */
    private static Map<Long, String> roads(List<int[]> squares, int side) {
        Map<Long, String> m = new TreeMap<>();
        for (int[] q : squares)
            for (RoadNetwork.PlacedLink l : RoadNetwork.linksIn(q[0], q[1], q[0] + side, q[1] + side, 60)) {
                String s = says(l.l()), o = m.put(l.l().key, s);
                if (o != null && !o.equals(s)) m.put(l.l().key, "two answers");
            }
        return m;
    }

    private static List<int[]> squares(int half, int side, int order) {
        List<int[]> l = new ArrayList<>();
        for (int z = -half; z < half; z += side) for (int x = -half; x < half; x += side) l.add(new int[]{x, z});
        if (order == 1) Collections.reverse(l);
        if (order > 1) Collections.shuffle(l, new Random(order));
        return l;
    }

    public static void run(String[] args) throws Exception {
        country(SCALE, args.length > 0 ? Long.parseLong(args[0]) : 1000);
        int half = 28000;
        Map<Long, String> all = roads(squares(half, 4000, 0), 4000);
        check(all.size() + " roads", all.size() >= 200);

        SettlementIndex.clear();
        surveys.set(0);
        RoadNetwork.missed();
        SettlementIndex.open(null, Thread.currentThread());
        check("who may not wait is told that nothing is known", roads(squares(half, 4000, 3), 4000).isEmpty() && RoadNetwork.missed() && surveys.get() == 0);
        // another thread makes a corner of the list: now a part is known
        there(() -> SettlementIndex.in(-R, -R, R / 2, R / 2));
        Map<Long, String> part = roads(squares(half, 4000, 4), 4000);
        check(part.size() + " roads are known then, and that it is not all of them", part.size() < all.size() && RoadNetwork.missed());
        part.entrySet().removeIf(e -> e.getValue().equals(all.get(e.getKey())));
        check("they are the right ones" + (part.isEmpty() ? "" : ": " + part.size() + " differ"), part.isEmpty());
        List<Map<Long, String>> other = new ArrayList<>();
        there(() -> other.add(roads(squares(half, 4000, 1), 4000)));
        check("the other thread gets the same roads as in the first order", other.get(0).equals(all));
        RoadNetwork.missed();
        check("and so does the first one, which now misses nothing", roads(squares(half, 4000, 5), 4000).equals(all) && !RoadNetwork.missed());
        SettlementIndex.close();

        SettlementIndex.clear();
        check("in small squares and another order", roads(squares(half, 1000, 2), 1000).equals(all));

        int off = 0, broken = 0;
        for (RoadNetwork.PlacedLink p : RoadNetwork.linksIn(-half, -half, half, half, 60)) {   // nobody knows yet where a place stands
            RoadNetwork.Link l = p.l(), m = RoadNetwork.asKnown(l);
            SettlementIndex.About f = SettlementIndex.about(l.a), t = RoadNetwork.lone(l.b) ? new SettlementIndex.About(l.b.x(), l.b.z(), 0) : SettlementIndex.about(l.b);
            int e = m.xs.length - 1;
            if (Math.hypot(m.xs[0] - f.x(), m.zs[0] - f.z()) > l.a.coreRadius() + 100 || Math.hypot(m.xs[e] - t.x() - l.bShift, m.zs[e] - t.z()) > l.b.coreRadius() + 100) off++;
            if (longest(m) > Math.max(700, longest(l))) broken++;
        }
        check("on a map they lead to where it shows the places, " + off + " not, " + broken + " with a gap", off == 0 && broken == 0);

        int most = 0, sum = 0, n = 40;
        Random u = new Random(5);
        for (int k = 0; k < n; k++) {   // each time in new country
            SettlementIndex.clear();
            surveys.set(0);
            int x = u.nextInt(4 * R) - 2 * R, z = u.nextInt(4 * R) - 2 * R;
            RoadNetwork.linksIn(x, z, x + 256, z + 256, SettlementIndex.maxReach() + 350);   // as RoadNetwork.onGround asks
            most = Math.max(most, surveys.get());
            sum += surveys.get();
        }
        System.out.printf("a tile of 256 blocks in new country reads %.1f regions of the list, at most %d%n", sum / (double) n, most);
        check("at most 9", most <= 9);
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
    }

    /** The longest straight piece of a road. */
    private static double longest(RoadNetwork.Link l) {
        double d = 0;
        for (int i = 1; i < l.xs.length; i++) d = Math.max(d, Math.hypot(l.xs[i] - l.xs[i - 1], l.zs[i] - l.zs[i - 1]));
        return d;
    }

    private static void there(Runnable r) throws InterruptedException {
        Thread t = new Thread(r);
        t.start();
        t.join();
    }
}
