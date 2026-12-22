package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.hydro.RiverHydraulics;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/** Self-checking test (run its main): which water {@link RiverIce} lets freeze, on made-up rivers. */
public class RiverIceCheck {
    static int bad;

    static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    /** A straight river along z, half blocks wide on each side of x = 0, its speeds spread as the carver spreads them. */
    static RiverIce.Speeds river(float mean, int half) {
        return (x, z) -> {
            float a = Math.abs(x) / (half + 0.5f);
            return a > 1 ? 0f : RiverHydraulics.speed(RiverHydraulics.code(RiverHydraulics.local(mean, 1.5f * (1 - a * a), a, 0f)));
        };
    }

    static int frozen(RiverIce.Speeds s, int half) {
        int n = 0;
        for (int x = -half; x <= half; x++) if (RiverIce.around(s, x, 0) == RiverIce.State.MAY_FREEZE) n++;
        return n;
    }

    public static void main(String[] args) {
        for (float v : new float[]{0.45f, 0.8f, 1.2f, 2f, 4f}) {
            for (int half : new int[]{0, 1, 3, 8, 12}) check("river of " + v + " m/s, " + (2 * half + 1) + " blocks wide: no ice, " + frozen(river(v, half), half), frozen(river(v, half), half) == 0);
        }
        for (float v : new float[]{0f, 0.1f, 0.25f}) check("creeping water, " + v + " m/s: all of it may freeze", frozen(river(v, 8), 8) == 17);
        // a pool below a rapid: open near the rapid, ice beyond the reach
        RiverIce.Speeds pool = (x, z) -> Math.abs(x) > 5 ? 0f : z < 0 ? 2f : 0.2f;
        check("pool 11 blocks below a rapid stays open", RiverIce.around(pool, 0, 11) == RiverIce.State.STAYS_OPEN);
        check("pool 13 blocks below a rapid may freeze", RiverIce.around(pool, 0, 13) == RiverIce.State.MAY_FREEZE);
        // a lake with a brisk river running in
        RiverIce.Speeds inlet = (x, z) -> z < 0 && Math.abs(x) <= 3 ? 1.5f : 0f;
        check("lake at the inlet stays open", RiverIce.around(inlet, 0, 1) == RiverIce.State.STAYS_OPEN);
        check("lake 4 blocks out may freeze", RiverIce.around(inlet, 0, 4) == RiverIce.State.MAY_FREEZE);
        // data missing next door: not decided, unless fast water is already in sight
        RiverIce.Speeds edge = (x, z) -> x > 4 ? Float.NaN : 0.2f, fastEdge = (x, z) -> x > 4 ? Float.NaN : x == -3 ? 1f : 0.2f;
        check("unknown neighbours: undecided", RiverIce.around(edge, 0, 0) == RiverIce.State.UNKNOWN);
        check("unknown neighbours, fast water in sight: open", RiverIce.around(fastEdge, 0, 0) == RiverIce.State.STAYS_OPEN);
        check("unknown itself: undecided", RiverIce.around((x, z) -> Float.NaN, 0, 0) == RiverIce.State.UNKNOWN);
        // every place within the reach is looked at once
        Set<Long> seen = new HashSet<>();
        int[] twice = {0};
        RiverIce.around((x, z) -> { if (!seen.add((long) x << 32 | z & 0xffffffffL)) twice[0]++; return 0.1f; }, 100, -50);
        int want = 0;
        for (int x = -12; x <= 12; x++) for (int z = -12; z <= 12; z++) if (x * x + z * z <= 145) want++;
        check("looks at " + seen.size() + " of " + want + " places, " + twice[0] + " twice", seen.size() == want && twice[0] == 0);
        // against the plain rule: the fastest water within the reach decides
        Random r = new Random(1);
        int wrong = 0;
        for (int t = 0; t < 4000; t++) {
            int fx = r.nextInt(31) - 15, fz = r.nextInt(31) - 15;
            RiverIce.State s = RiverIce.around((x, z) -> x == fx && z == fz ? 0.7f : 0.2f, 0, 0);
            if ((s == RiverIce.State.STAYS_OPEN) != (fx * fx + fz * fz <= 145)) wrong++;
        }
        check("4000 single fast spots, wrong: " + wrong, wrong == 0);
        System.out.println(bad == 0 ? "ALL PASS" : bad + " FAILED");
        if (bad > 0) System.exit(1);
    }
}
