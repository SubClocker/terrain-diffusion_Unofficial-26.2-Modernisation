package com.github.xandergos.terraindiffusionmc.client.ambient;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Which candidate sounds play: the most audible first, at most {@code max} in all and each kind
 * within its cap ({@link AmbientMix.Cat#cap}). A sound already playing keeps its place against a
 * newcomer unless the newcomer is {@link #REPLACE} times as audible and the old one has played
 * {@link #MIN_AGE} ticks; one just started is never replaced. Pure: no game classes.
 */
public final class AmbientBudget {
    /** A newcomer must be this many times as audible to replace a playing sound. */
    public static final float REPLACE = 1.25f;
    /** Ticks a sound plays before it can be replaced. */
    public static final int MIN_AGE = 40;

    private AmbientBudget() {
    }

    /** A sound that could play. */
    public static final class Candidate {
        public final AmbientMix.Cat cat;
        public final long key;
        /** Volume times distance law times occlusion. */
        public final float audible;
        /** Already playing, and for how many ticks. */
        public final boolean active;
        public final int age;
        /** Anything the caller needs back. */
        public final Object payload;

        public Candidate(AmbientMix.Cat cat, long key, float audible, boolean active, int age, Object payload) {
            this.cat = cat;
            this.key = key;
            this.audible = audible;
            this.active = active;
            this.age = age;
            this.payload = payload;
        }

        float rank() {
            if (!active) return audible;
            return age < MIN_AGE ? audible * 1000f + 1f : audible * REPLACE;
        }
    }

    /** The candidates to play, in order of rank. */
    public static List<Candidate> select(List<Candidate> candidates, int max) {
        List<Candidate> sorted = new ArrayList<>(candidates);
        sorted.sort(Comparator.comparingDouble(c -> -c.rank()));
        int[] count = new int[AmbientMix.Cat.values().length];
        List<Candidate> out = new ArrayList<>();
        for (Candidate c : sorted) {
            if (out.size() >= max) break;
            if (!c.active && c.audible < AmbientMix.MIN_AUDIBLE) continue;
            if (count[c.cat.ordinal()] >= c.cat.cap) continue;
            count[c.cat.ordinal()]++;
            out.add(c);
        }
        return out;
    }
}
