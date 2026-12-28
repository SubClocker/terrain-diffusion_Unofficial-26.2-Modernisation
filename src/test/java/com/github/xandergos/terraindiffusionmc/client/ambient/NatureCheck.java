package com.github.xandergos.terraindiffusionmc.client.ambient;

import com.github.xandergos.terraindiffusionmc.client.surf.ShoreVoices;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Self-checking test (run its main; no game needed) of the wind and the running water: no piece comes again before two others,
 * no gap and no bulge where they meet, silence in calm air and by a slow river, louder with more wind and more water, a
 * needle's note that goes on through the change of files, a gust that reaches the upwind tree first, channels and cost.
 */
public class NatureCheck {
    private static final List<String> BAD = new ArrayList<>();

    public static void main(String[] args) {
        chain();
        calm();
        rising();
        louder();
        room();
        notes();
        passing();
        crowd();
        cells();
        banks();
        System.out.println(BAD.isEmpty() ? "nature: PASS" : "nature: " + BAD.size() + " failed");
        System.exit(BAD.isEmpty() ? 0 : 1);
    }

    /** Time (ns) this thread had the processor: the machine may be busy with other things. */
    private static long cpu() {
        return java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
    }

    private static void check(boolean ok, String what, Object... a) {
        String s = String.format(Locale.ROOT, what, a);
        System.out.println((ok ? "  ok   " : "  BAD  ") + s);
        if (!ok) BAD.add(s);
    }

    private static NatureSpot spot(NatureGroup g, long key, double x, double z, double mass, double a, double b) {
        NatureSpot k = new NatureSpot(g, key, x, 2, z, (float) mass);
        k.a = (float) a;
        k.b = (float) b;
        k.size = 6;
        return k;
    }

    private static NatureScene.Air steady(double u) {
        return new NatureScene.Air() {
            @Override
            public float gust(double x, double y, double z) {
                return (float) u;
            }

            @Override
            public float mean(double x, double y, double z) {
                return (float) u;
            }
        };
    }

    private static double fade(NatureVoices.Piece p) {
        double t = Math.min(p.at, p.kind.seconds - p.at) / NatureKind.FADE;
        return Math.sin(0.5 * Math.PI * Math.max(0, Math.min(1, t))) * Math.sin(0.5 * Math.PI * p.leave);
    }

    /** Ten minutes of one tree in a steady wind and a tree whose files change. */
    private static void chain() {
        NatureVoices v = new NatureVoices(5);
        NatureVoices.Source q = v.source(NatureGroup.BROAD, 1);
        int again = 0, pieces = 0;
        double least = 9, most = 0;
        List<NatureVoices.Piece> seen = new ArrayList<>();
        for (int t = 0; t < 12000; t++) {
            v.begin(0.05);
            q.kind = NatureKind.BROAD_SOFT;
            q.wantGain = 0.1f;
            q.wantPitch = 1.1f;
            v.step(0.05);
            double power = 0;
            for (NatureVoices.Piece p : q.pieces) {
                power += fade(p) * fade(p);
                if (!p.fresh) continue;
                pieces++;
                int n = seen.size();
                if (n > 0 && seen.get(n - 1).variant == p.variant || n > 1 && seen.get(n - 2).variant == p.variant) again++;
                seen.add(p);
            }
            if (t > 40) {
                least = Math.min(least, power);
                most = Math.max(most, power);
            }
        }
        check(again == 0 && pieces > 150, "%d pieces in ten minutes, none again before two others (%d)", pieces, again);
        check(10 * Math.log10(least) > -0.6 && 10 * Math.log10(most) < 0.6, "where they meet the level stays within %.2f and %.2f dB", 10 * Math.log10(least), 10 * Math.log10(most));
    }

    private static double sound(NatureSpot k, double u, int[] channels) {
        NatureScene s = new NatureScene(3);
        s.gains[NatureGroup.Family.WIND.ordinal()] = s.gains[NatureGroup.Family.AIR.ordinal()] = 0;
        NatureScene.Ear e = new NatureScene.Ear();
        NatureScene.Weather w = new NatureScene.Weather();
        w.cold = k.group == NatureGroup.SNOW;
        w.turbulence = 0;
        double sum = 0;
        int n = 0;
        for (int t = 0; t < 400; t++) {
            if (t % 10 == 0) s.choose(List.of(k), e, steady(u), w, 7);
            s.step(e, steady(u), w, 0.05);
            if (channels != null) channels[0] = Math.max(channels[0], s.voices.channels() + s.voices.plays.size());
            if (t < 200 || s.heard.isEmpty()) continue;
            NatureVoices.Source q = s.heard.getFirst().source;
            sum += q.gain * Math.pow(10, (q.kind.level + q.kind.rise * Math.log(q.pitch) / Math.log(2)) / 20);
            n++;
        }
        return n == 0 ? 0 : sum / n;
    }

    private static void calm() {
        int[] n = {0};
        for (NatureGroup g : NatureGroup.values()) {
            if (g.family == NatureGroup.Family.WATER || g == NatureGroup.LITTER || g == NatureGroup.AIR || g == NatureGroup.EAR) continue;
            sound(spot(g, 1, 5, 0, 60, 0, 0), 0.3, n);
        }
        check(n[0] == 0, "in 0.3 m/s nothing stirs (%d sounds)", n[0]);
        sound(spot(NatureGroup.RIVER, 1, 6, 0, 300 * NatureMix.runPower(1.1f, 6), 1.1, 6), 0, n);
        check(n[0] == 0, "a river of 1.1 m/s, 6 deep, is silent (%d)", n[0]);
        check(NatureMix.earLevel(1.5f) == 0 && NatureMix.airLevel(1.5f) == 0, "and so is the wind itself at 1.5 m/s");
    }

    private static void rising() {
        StringBuilder all = new StringBuilder();
        boolean ok = true;
        for (NatureGroup g : new NatureGroup[]{NatureGroup.BROAD, NatureGroup.ASPEN, NatureGroup.NEEDLE, NatureGroup.PALM, NatureGroup.TWIG, NatureGroup.TALL, NatureGroup.DRY, NatureGroup.REED, NatureGroup.SAND, NatureGroup.SNOW}) {
            double last = 0;
            all.append("\n         ").append(String.format("%-7s", g));
            for (double u : new double[]{2, 4, 7, 11, 16, 22}) {
                double p = sound(spot(g, 1, 6, 0, 60, 0, 0), u, null);
                if (p < last) ok = false;
                last = p;
                all.append(p == 0 ? "      -" : String.format(Locale.ROOT, " %6.1f", 20 * Math.log10(p)));
            }
        }
        check(ok, "louder with every step of the wind (dB(A) under full scale at 2, 4, 7, 11, 16, 22 m/s):%s", all);
        double brook = NatureMix.waterLevel(20 * NatureMix.runPower(0.7f, 1), 3, 3), fast = NatureMix.waterLevel(200 * NatureMix.runPower(3, 2), 3, 9),
                fall = NatureMix.waterLevel(5 * NatureMix.fallPower(1, 5), 3, 3), big = NatureMix.waterLevel(20 * NatureMix.fallPower(2, 30), 3, 3);
        check(brook > 28 && brook < fast && fast < big && brook < fall && fall < big, "at 3 blocks a brook has %.0f, a fast river %.0f, a fall of 5 %.0f, one of 30 %.0f dB(A)", brook, fast, fall, big);
    }

    /** Nothing stands still at full volume before a storm is one. */
    private static void room() {
        StringBuilder all = new StringBuilder();
        boolean ok = true;
        for (int u = 6; u <= 30; u += 3) {
            float g = NatureMix.gain(NatureKind.EAR, NatureMix.earLevel(u), NatureMix.earPitch(u));
            all.append(String.format(Locale.ROOT, " %d: %.2f", u, g));
            ok &= u > 21 || g < 1;
        }
        check(ok, "the wind in the ears has room to grow to 21 m/s (m/s: volume)%s", all);
    }

    /** The other balance: a light wind 5 dB louder, a strong one as it was, and still louder with every step of the wind. */
    private static void louder() {
        double[] was = new double[7], now = new double[7], at = {2.5, 3, 4, 6, 8, 11, 16};
        for (int i = 0; i < 7; i++) was[i] = sound(spot(NatureGroup.BROAD, 1, 6, 0, 60, 0, 0), at[i], null);
        NatureMix.light = 5;
        for (int i = 0; i < 7; i++) now[i] = sound(spot(NatureGroup.BROAD, 1, 6, 0, 60, 0, 0), at[i], null);
        NatureMix.light = 0;
        boolean up = true;
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            up &= i == 0 || now[i] > now[i - 1];
            all.append(String.format(Locale.ROOT, " %.1f", 20 * Math.log10(now[i] / was[i])));
        }
        check(up && Math.abs(20 * Math.log10(now[1] / was[1]) - 5) < 0.2 && Math.abs(now[6] - was[6]) < 1e-3 * was[6], "with light wind lifted by 5 dB, at 2.5, 3, 4, 6, 8, 11, 16 m/s:%s dB", all);
    }

    private static void notes() {
        double worst = 0;
        NatureKind was = null;
        double last = 0;
        for (double u = 2; u < 16; u += 0.05) {
            NatureKind k = NatureMix.needles((float) u, was);
            double hz = (k == NatureKind.NEEDLES_LOW ? 555 : 1444) * NatureMix.needlePitch(k, (float) u);
            if (last > 0) worst = Math.max(worst, Math.abs(hz / last - 1));
            last = hz;
            was = k;
        }
        check(worst < 0.04, "a needle's note rises with the wind without a step (largest %.1f %% for 0.05 m/s)", 100 * worst);
    }

    /** A gust that runs with 6 m/s through trees 24 apart. */
    private static void passing() {
        double[] now = {0};
        NatureScene.Air gust = new NatureScene.Air() {
            @Override
            public float gust(double x, double y, double z) {
                double q = (x - 6 * (now[0] - 15)) / 14;
                return (float) (3 + 8 * Math.exp(-q * q));
            }

            @Override
            public float mean(double x, double y, double z) {
                return 4;
            }
        };
        NatureScene s = new NatureScene(4);
        NatureScene.Ear e = new NatureScene.Ear();
        NatureScene.Weather w = new NatureScene.Weather();
        w.turbulence = 0;
        List<NatureSpot> trees = List.of(spot(NatureGroup.BROAD, 1, -12, 0, 200, 0, 0), spot(NatureGroup.BROAD, 2, 12, 0, 200, 0, 0));
        Map<Long, double[]> peak = new HashMap<>();
        for (; now[0] < 30; now[0] += 0.05) {
            if (Math.round(now[0] * 20) % 10 == 0) s.choose(trees, e, gust, w, 7);
            s.step(e, gust, w, 0.05);
            for (NatureScene.Voice v : s.heard) {
                double g = v.source.gain * Math.pow(10, v.source.kind.level / 20.0);
                double[] p = peak.computeIfAbsent(v.spot.key, k -> new double[2]);
                if (g > p[0]) {
                    p[0] = g;
                    p[1] = now[0];
                }
            }
        }
        double lag = peak.get(2L)[1] - peak.get(1L)[1];
        check(Math.abs(lag - 4) < 0.7, "a gust of 6 m/s is loudest in the second tree %.1f s after the first, 24 blocks on (4.0)", lag);
    }

    private static List<NatureSpot> everything(Random r) {
        List<NatureSpot> l = new ArrayList<>();
        for (NatureGroup g : NatureGroup.values()) {
            if (g == NatureGroup.AIR || g == NatureGroup.EAR) continue;
            boolean water = g.family == NatureGroup.Family.WATER;
            for (int k = 0; k < 4; k++) l.add(spot(g, k, 14 * (r.nextDouble() - 0.5), 14 * (r.nextDouble() - 0.5), water ? 3e6 : 80, g == NatureGroup.FALL ? 9 : 1.4, g == NatureGroup.FALL ? 1 : 1.5));
        }
        return l;
    }

    /** Where everything sounds at once. */
    private static void crowd() {
        NatureScene s = new NatureScene(6);
        NatureScene.Ear e = new NatureScene.Ear();
        NatureScene.Weather w = new NatureScene.Weather();
        List<NatureSpot> all = everything(new Random(2));
        int most = 0, events = 0;
        double sum = 0;
        long t0 = 0;
        for (int t = 0; t < 14000; t++) {
            if (t == 2000) t0 = cpu();
            if (t % 10 == 0) s.choose(all, e, steady(9), w, 5);
            s.step(e, steady(9), w, 0.05);
            if (t < 2000) continue;
            most = Math.max(most, s.voices.channels());
            sum += s.voices.channels();
            events += s.voices.plays.size();
        }
        double us = (cpu() - t0) / 1e3 / 12000;
        check(sum / 12000 < 10 && most <= 14, "with ten sounds allowed and everything around, %.1f play on average, %d at most, and %.1f events a second", sum / 12000, most, events / 600.0);
        check(NatureScene.places(10, 0) == 5 && NatureScene.places(10, 2) == 3 && NatureScene.places(10, 3) == 2 && NatureScene.places(10, 11) == 1 && NatureScene.places(4, 0) == 3,
                "of ten sounds five are places far from water, %d at a brook, %d by a lake, %d beside the surf", NatureScene.places(10, 2), NatureScene.places(10, 3), NatureScene.places(10, 11));
        check(us < 60, "a tick costs %.1f us of the processor", us);
    }

    /** From the chunk's sums to places. */
    private static void cells() {
        List<ChunkSummary> l = new ArrayList<>();
        ChunkSummary c = new ChunkSummary(1875, -1250);
        c.scannedAt = 1;
        double x0 = 30000, z0 = -20000;
        for (int i = 0; i < 64; i++) c.add(0, NatureGroup.BROAD, x0 + (i & 7) + 0.5, 80, z0 + (i >> 3) + 0.5, 3, 0, 0);
        c.add(3, NatureGroup.FALL, x0 + 12.5, 60, z0 + 9.5, 1e7f, 12, 0.8f);
        c.add(3, NatureGroup.FALL, x0 + 13.5, 60, z0 + 9.5, 1e7f, 14, 0.6f);
        l.add(c);
        List<NatureSpot> s = NatureSpot.find(l, x0 + 4, 80, z0 - 20);
        NatureSpot wood = s.stream().filter(k -> k.group == NatureGroup.BROAD).findFirst().orElseThrow(), fall = s.stream().filter(k -> k.group == NatureGroup.FALL).findFirst().orElseThrow();
        check(Math.abs(wood.x - x0 - 4) < 0.1 && wood.mass == 192 && wood.z < z0 + 4 && wood.z > z0, "a wood is heard from its near side (%.1f of 0 to 8)", wood.z - z0);
        check(Math.abs(fall.a - 13) < 0.01 && Math.abs(fall.b - 0.7) < 0.01 && Math.abs(fall.x - x0 - 13) < 0.6, "a fall at its foot (%.2f), with its height %.1f and flow %.2f", fall.x - x0, fall.a, fall.b);
    }

    /** The water's edge: 5 dB louder where a river flows, to the last bit as it was at lakes and at the sea. */
    private static void banks() {
        ShoreVoices shore = new ShoreVoices(3);
        ShoreVoices.Ripples ripples = new ShoreVoices.Ripples(4);
        int all = 0, other = 0;
        for (int t = 0; t < 40000; t++) {
            double hs = 0.01 + 0.3 * (t / 40000.0), near = 0.2 + 1.2 * Math.abs(Math.sin(t / 700.0));
            shore.step(List.of(ripples.step(0, 2, 0, -3, hs, near), ripples.step(1, 2, 0, 3, hs, near)), new int[]{t / 10000, 3 - t / 10000}, 0, 0);
            float bank = NatureMix.bank(0, 2 * near);
            for (int i = 0; i < 2; i++, all++) if (Float.floatToRawIntBits(shore.loops[i].gain * bank) != Float.floatToRawIntBits(shore.loops[i].gain)) other++;
            for (ShoreVoices.Play p : shore.plays) {
                all++;
                if (Float.floatToRawIntBits(p.gain() * bank) != Float.floatToRawIntBits(p.gain())) other++;
            }
        }
        check(other == 0 && all > 80000, "at a lake and at the sea the water's edge is exactly as loud as before (%d of %d otherwise)", other, all);
        double up = 20 * Math.log10(NatureMix.bank(2, 2)), half = 20 * Math.log10(NatureMix.bank(1, 2));
        check(Math.abs(up - 5) < 1e-3 && half > 0 && half < up, "at the bank of a river %.2f dB louder, at its mouth %.2f", up, half);
    }
}
