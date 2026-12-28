package com.github.xandergos.terraindiffusionmc.worldgen.rock;

/**
 * What was laid down when, the same all over a world and drawn from its seed: three piles of rock, each on a surface to which
 * the land had been worn down, cut into stages and these into beds. Each bed has its own level of the sea. What kind of rock it
 * is follows at every place from how deep the water stood there and how much sand and mud the rivers brought: clean shallow
 * water leaves limestone, deeper water marl and shale, a shore sand, a swamp coal, a dry land red beds. So one bed changes its
 * kind from place to place, and shore and open sea interlock where the sea came and went (Walther's rule).
 *
 * <p>Ages in million years ago. The lengths of stages and the heights of the sea are of the order known from Earth (general
 * knowledge, no table was used).
 */
final class RockCalendar {
    /** Piles, from the oldest. */
    static final int PILES = 3;
    /** Age of the surface under each pile, and when the pile ended. */
    final double[] worn = new double[PILES], ended = new double[PILES];
    /** First stage of each pile, and one more. */
    final int[] first = new int[PILES + 1];
    final int stages;
    /** Age of a stage's base and top; its share of its pile's thickness where the water was neither very shallow nor deep. */
    final double[] from, to, share;
    /** Whether the stage was one of drought, and whether lava came up in it. */
    final boolean[] dry, lava;
    /** First bed of each stage, and one more. */
    final int[] firstBed;
    /** Top of a bed as a part of its stage (0..1), sea level (m) while it was laid down, and how much harder it is than its kind. */
    final double[] top, sea;
    final float[] harder;
    private final double[] chance;

    RockCalendar(long seed) {
        RockDice d = RockDice.of(seed, 0xCA1, 0, 0);
        worn[0] = d.between(500, 560);
        worn[1] = d.between(235, 300);
        worn[2] = d.between(50, 95);
        ended[0] = worn[1] + d.between(15, 60);
        ended[1] = worn[2] + d.between(10, 30);
        ended[2] = 0;
        int[] many = {7 + (int) (d.next() * 3), 8 + (int) (d.next() * 3), 6 + (int) (d.next() * 2)};
        for (int p = 0; p < PILES; p++) first[p + 1] = first[p] + many[p];
        stages = first[PILES];
        from = new double[stages];
        to = new double[stages];
        share = new double[stages];
        dry = new boolean[stages];
        lava = new boolean[stages];
        firstBed = new int[stages + 1];
        double[] t = new double[stages * 8], s = new double[stages * 8];
        for (int p = 0; p < PILES; p++) {
            double[] cut = new double[many[p] + 1];
            double sum = 0;
            for (int i = 0; i < many[p]; i++) sum += cut[i + 1] = d.between(0.5, 1.6);
            double age = worn[p];
            for (int i = 0; i < many[p]; i++) {
                int q = first[p] + i;
                from[q] = age;
                age = i == many[p] - 1 ? ended[p] : age - cut[i + 1] / sum * (worn[p] - ended[p]);
                to[q] = age;
                share[q] = (from[q] - to[q]) / (worn[p] - ended[p]) * Math.exp(0.45 * d.bell());
                dry[q] = d.next() < 0.3;
                lava[q] = d.next() < 0.3;
            }
        }
        double turn = d.next();
        for (int q = 0, b = 0; q < stages; q++) {
            // (long swings of the sea over some 200 million years, shorter ones per stage and per bed)
            double level = 90 * Math.sin(2 * Math.PI * (from[q] / 230 + turn)) + 45 * d.bell();
            int n = 3 + (int) (d.next() * 5);
            double sum = 0;
            for (int i = 0; i < n; i++) sum += s[b + i] = d.between(0.35, 1.7);
            double at = 0;
            for (int i = 0; i < n; i++) {
                at += s[b + i] / sum;
                t[b + i] = i == n - 1 ? 1 : at;
                s[b + i] = level + 38 * d.bell();
            }
            b += n;
            firstBed[q + 1] = b;
        }
        int beds = firstBed[stages];
        top = java.util.Arrays.copyOf(t, beds);
        sea = java.util.Arrays.copyOf(s, beds);
        harder = new float[beds];
        chance = new double[beds];
        for (int b = 0; b < beds; b++) {
            harder[b] = (float) d.between(-0.15, 0.15);
            chance[b] = d.next();
        }
    }

    /** Thickness of a stage before it is fitted into the room its pile has, by the depth of water at the place (m). */
    double thick(int stage, double ground) {
        double w = 0;
        for (int b = firstBed[stage]; b < firstBed[stage + 1]; b++) w += sea[b] - ground;
        w /= firstBed[stage + 1] - firstBed[stage];
        // dry land keeps little of what is laid down, shallow sea most of it, the deep sea starves
        return share[stage] * (0.12 + RockSource.ramp(-90, 15, w) * (1 - 0.6 * RockSource.ramp(120, 420, w)));
    }

    /**
     * What a bed is made of at a place.
     *
     * @param ground height (m) of the land there while the pile was laid down, against the calendar's zero of the sea
     * @param mud    how much sand and mud the rivers brought there (0..1)
     * @param molten how much melt came up there (0..1)
     */
    RockKind kind(int stage, int bed, double ground, double mud, double molten) {
        double w = sea[bed] - ground, c = chance[bed];
        if (lava[stage] && molten > 0.25 + 0.5 * c) return c < 0.5 ? RockKind.BASALT : c < 0.7 ? RockKind.ANDESITE : c < 0.85 ? RockKind.TUFF : RockKind.RHYOLITE;
        if (w < -45) {
            if (dry[stage]) return c < 0.55 ? RockKind.RED_BEDS : c < 0.75 ? RockKind.ARKOSE : c < 0.87 ? RockKind.CONGLOMERATE : RockKind.MUDSTONE;
            return c < 0.4 ? RockKind.SANDSTONE : c < 0.62 ? RockKind.MUDSTONE : c < 0.8 ? RockKind.SILTSTONE : c < 0.9 ? RockKind.COAL_MEASURES : RockKind.CONGLOMERATE;
        }
        if (w < 6) {
            if (dry[stage] && mud < 0.5) return c < 0.35 ? RockKind.GYPSUM : c < 0.45 ? RockKind.SALT : c < 0.75 ? RockKind.DOLOMITE : RockKind.RED_BEDS;
            return c < 0.6 ? RockKind.SANDSTONE : c < 0.8 ? RockKind.COAL_MEASURES : RockKind.SILTSTONE;
        }
        double clean = w < 75 ? 0.62 : 0.42;
        if (mud < clean) {
            if (w < 75) return dry[stage] && c < 0.6 || c < 0.18 ? RockKind.DOLOMITE : RockKind.LIMESTONE;
            if (w < 170) return from[stage] < 130 && c < 0.6 ? RockKind.CHALK : c < 0.65 ? RockKind.LIMESTONE : RockKind.MARL;
            return c < 0.5 ? RockKind.MARL : RockKind.SHALE;
        }
        if (w < 40) return c < 0.55 ? RockKind.SANDSTONE : c < 0.8 ? RockKind.SILTSTONE : RockKind.SHALE;
        if (w < 120) return c < 0.25 ? RockKind.SANDSTONE : c < 0.55 ? RockKind.SILTSTONE : RockKind.SHALE;
        return c < 0.12 ? RockKind.SANDSTONE : c < 0.7 ? RockKind.SHALE : RockKind.MUDSTONE;
    }
}
