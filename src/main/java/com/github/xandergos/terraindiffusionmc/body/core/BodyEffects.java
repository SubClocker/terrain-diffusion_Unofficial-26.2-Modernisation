package com.github.xandergos.terraindiffusionmc.body.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * What an extreme core temperature does to the player (task #70): nine named stages with hysteresis, the stepped
 * penalties of each (movement, attack speed, mining, healing), hunger from shivering and sweating, the damage
 * schedule at the critical stages, heat taken in with food and drink, and the logic that keeps the attribute
 * modifiers in step without churning them. Pure Java, no Minecraft: the server side ({@code BodyEffectsApplier})
 * turns these numbers into attribute modifiers, exhaustion and damage.
 */
public final class BodyEffects {
    private BodyEffects() {
    }

    /** Effect stages, coldest first. Separate from the meter's {@link BodyState.Band}. */
    public enum Stage {
        CRITICAL_COLD("critical hypothermia", "Freezing!"),
        SEVERE_COLD("severe hypothermia", "Severe hypothermia"),
        MODERATE_COLD("moderate hypothermia", "Hypothermia"),
        MILD_COLD("mild hypothermia", "Mild hypothermia"),
        NORMAL("normal", ""),
        HEAT_STRESS("heat stress", "Heat stress"),
        HEAT_EXHAUSTION("heat exhaustion", "Heat exhaustion"),
        HEAT_STROKE("heat stroke", "Heat stroke"),
        CRITICAL_HEAT("critical heat stroke", "Overheating!");

        /** For /td-body. */
        public final String label;
        /** Next to the meter. */
        public final String shortLabel;

        Stage(String label, String shortLabel) {
            this.label = label;
            this.shortLabel = shortLabel;
        }

        public boolean cold() {
            return ordinal() < NORMAL.ordinal();
        }

        public boolean hot() {
            return ordinal() > NORMAL.ordinal();
        }

        /** Steps away from normal (0..4). */
        public int severity() {
            return Math.abs(ordinal() - NORMAL.ordinal());
        }

        /** Severe or critical, either side: no sleeping. */
        public boolean noSleep() {
            return this == SEVERE_COLD || this == CRITICAL_COLD || this == HEAT_STROKE || this == CRITICAL_HEAT;
        }

        public boolean critical() {
            return this == CRITICAL_COLD || this == CRITICAL_HEAT;
        }

        public static Stage of(int ordinal) {
            Stage[] v = values();
            return ordinal >= 0 && ordinal < v.length ? v[ordinal] : NORMAL;
        }
    }

    /** Stage i (cold side) is below EDGES[i]; the hot stages are above EDGES[i - 1]. */
    public static final double[] EDGES = {30, 32, 33, 35, 38.5, 39.5, 40, 41};
    /** A stage is left only this far past its edge, K. */
    public static final double HYST = 0.15;

    /** The stage at {@code core} with no history: cold edges strict, hot edges inclusive (35.0 and 38.5 are normal). */
    public static Stage rawStage(double core) {
        if (Double.isNaN(core)) return Stage.NORMAL;
        if (core < 30) return Stage.CRITICAL_COLD;
        if (core < 32) return Stage.SEVERE_COLD;
        if (core < 33) return Stage.MODERATE_COLD;
        if (core < 35) return Stage.MILD_COLD;
        if (core <= 38.5) return Stage.NORMAL;
        if (core <= 39.5) return Stage.HEAT_STRESS;
        if (core <= 40) return Stage.HEAT_EXHAUSTION;
        if (core <= 41) return Stage.HEAT_STROKE;
        return Stage.CRITICAL_HEAT;
    }

    /** The stage at {@code core}, keeping {@code prev} while within {@link #HYST} of its range (null: no history). */
    public static Stage stage(double core, Stage prev) {
        Stage raw = rawStage(core);
        if (prev == null || raw == prev) return raw;
        int i = prev.ordinal();
        double lo = i == 0 ? Double.NEGATIVE_INFINITY : EDGES[i - 1];
        double hi = i >= EDGES.length ? Double.POSITIVE_INFINITY : EDGES[i];
        if (core >= lo - HYST && core <= hi + HYST) return prev;
        return raw;
    }

    // ------------------------------------------------------------------
    // Penalties
    // ------------------------------------------------------------------

    /** Per stage at full strength: movement, attack speed, mining (fractions lost), healing rate. */
    private static final double[][] TABLE = {
            {0.35, 0.45, 0.60, 0.00},   // CRITICAL_COLD
            {0.25, 0.35, 0.50, 0.50},   // SEVERE_COLD
            {0.12, 0.20, 0.30, 0.75},   // MODERATE_COLD
            {0.05, 0.10, 0.15, 1.00},   // MILD_COLD
            {0.00, 0.00, 0.00, 1.00},   // NORMAL
            {0.00, 0.00, 0.05, 0.75},   // HEAT_STRESS
            {0.08, 0.10, 0.10, 0.50},   // HEAT_EXHAUSTION
            {0.15, 0.20, 0.20, 0.25},   // HEAT_STROKE
            {0.20, 0.25, 0.25, 0.00},   // CRITICAL_HEAT
    };

    /** The most any penalty takes away. */
    public static final double MAX_PENALTY = 0.9;

    /**
     * A stage's effect: attribute modifier amounts ({@code ADD_MULTIPLIED_TOTAL}, ≤ 0) and the healing rate 0..1.
     */
    public record Penalty(double move, double attack, double mining, double regen) {
        public static final Penalty NONE = new Penalty(0, 0, 0, 1);

        public boolean any() {
            return move != 0 || attack != 0 || mining != 0 || regen < 1;
        }
    }

    /** Difficulty as the game numbers it: 0 peaceful, 1 easy, 2 normal, 3 hard. */
    public static final int PEACEFUL = 0, EASY = 1, NORMAL = 2, HARD = 3;

    /** The strength of the penalties and hunger: difficulty × {@code body.effects_strength} (0..2). */
    public static double factor(int difficulty, boolean hardcore, double strength) {
        double d = hardcore ? 1.0 : switch (difficulty) {
            case PEACEFUL -> 0.5;
            case EASY -> 0.75;
            default -> 1.0;
        };
        double s = Double.isNaN(strength) ? 1 : Math.max(0, Math.min(2, strength));
        return d * s;
    }

    /** The penalty of {@code stage} at strength {@code f}. */
    public static Penalty penalty(Stage stage, double f) {
        if (stage == null || stage == Stage.NORMAL || !(f > 0)) return Penalty.NONE;
        double[] r = TABLE[stage.ordinal()];
        return new Penalty(amount(r[0], f), amount(r[1], f), amount(r[2], f),
                Math.max(0, Math.min(1, 1 - (1 - r[3]) * f)));
    }

    private static double amount(double pct, double f) {
        double a = -pct * f;
        // rounded so the same stage always gives the very same number (no modifier churn)
        a = Math.round(a * 1000) / 1000.0;
        return a == 0 ? 0 : Math.max(-MAX_PENALTY, a);
    }

    // ------------------------------------------------------------------
    // Hunger
    // ------------------------------------------------------------------

    /** Exhaustion per real second at full shivering. 4 exhaustion is one food point. */
    public static final double EXH_SHIVER = 0.08;
    /** Most exhaustion per real second from sweating, and per watt of sweat produced. */
    public static final double EXH_SWEAT_MAX = 0.10, EXH_PER_SWEAT_W = 0.00025;

    /** Shivering as a share of its most, 0..1. */
    public static double shiverFrac(BodyPhysics.Diag d) {
        if (d == null) return 0;
        double s = d.shiv / (BodyPhysics.SHIV_MAX * BodyPhysics.MET);
        return Double.isFinite(s) ? Math.max(0, Math.min(1, s)) : 0;
    }

    /** Exhaustion per real second (before the strength factor) from shivering and, above 38.5 degC, sweating. */
    public static double exhaustion(BodyPhysics.Diag d, double core) {
        if (d == null) return 0;
        double cold = EXH_SHIVER * shiverFrac(d);
        double heat = 0;
        if (core > 38.5) {
            double sweatW = Math.max(0, Math.min(d.ersw, d.emax + 50)) * BodyPhysics.AD;
            heat = Math.min(EXH_SWEAT_MAX, EXH_PER_SWEAT_W * sweatW);
        }
        double e = cold + heat;
        return Double.isFinite(e) ? e : 0;
    }

    // ------------------------------------------------------------------
    // Damage
    // ------------------------------------------------------------------

    /** Real seconds between hits at a critical stage; 0: none (peaceful). */
    public static double damageInterval(int difficulty, boolean hardcore) {
        if (hardcore) return 3;
        return switch (difficulty) {
            case PEACEFUL -> 0;
            case EASY -> 10;
            case NORMAL -> 5;
            default -> 3;
        };
    }

    /** Health a hit may not take the player below (easy: 6, three hearts). */
    public static float damageFloor(int difficulty, boolean hardcore) {
        return !hardcore && difficulty == EASY ? 6f : 0f;
    }

    /** Counts real seconds at a critical stage: the first hit comes one full interval after it starts. */
    public static final class DamageClock {
        public double acc;

        /** Advances by {@code dt} real seconds; returns the hits due (0 when not critical or no interval). */
        public int advance(boolean critical, double dt, double interval) {
            if (!critical || !(interval > 0)) {
                acc = 0;
                return 0;
            }
            acc += Math.max(0, dt);
            int n = 0;
            while (acc >= interval && n < 8) {
                acc -= interval;
                n++;
            }
            return n;
        }
    }

    // ------------------------------------------------------------------
    // Healing (the regeneration timer)
    // ------------------------------------------------------------------

    /** Skips ticks of the natural healing timer so it runs at the stage's rate. */
    public static final class RegenGate {
        public double acc;

        /** 1 when this tick of the healing timer is to be undone, else 0. */
        public int skip(double regen) {
            if (!(regen < 1)) {
                acc = 0;
                return 0;
            }
            acc += 1 - Math.max(0, regen);
            if (acc >= 1) {
                acc -= 1;
                return 1;
            }
            return 0;
        }
    }

    // ------------------------------------------------------------------
    // Food and drink
    // ------------------------------------------------------------------

    /** Heat of one food or drink: kJ brought into the core (negative cools) over {@code seconds} real seconds. */
    public record FoodHeat(double kj, double seconds) {
        public boolean none() {
            return !(Math.abs(kj) > 1e-9);
        }
    }

    /** The food table: exact ids, globs and tags, in that order. */
    public static final class FoodRules {
        private final Map<String, FoodHeat> exact = new HashMap<>();
        private final List<Map.Entry<Pattern, FoodHeat>> globs = new ArrayList<>();
        private final List<Map.Entry<String, FoodHeat>> tags = new ArrayList<>();

        /** Adds an entry: an item id ({@code minecraft:} assumed), a glob with {@code *}, or a {@code #tag}. */
        public void add(String key, double kj, double seconds) {
            FoodHeat h = new FoodHeat(kj, Double.isFinite(seconds) && seconds > 0 ? Math.min(600, seconds) : 30);
            if (key.startsWith("#")) {
                String t = key.substring(1);
                tags.add(Map.entry(t.contains(":") ? t : "minecraft:" + t, h));
            } else if (key.contains("*")) {
                String g = key.contains(":") ? key : "minecraft:" + key;
                globs.add(Map.entry(Pattern.compile(Pattern.quote(g).replace("*", "\\E.*\\Q")), h));
            } else {
                exact.put(key.contains(":") ? key : "minecraft:" + key, h);
            }
        }

        /** The heat of item {@code id} (with its tags), or null when not listed. */
        public FoodHeat lookup(String id, Predicate<String> hasTag) {
            FoodHeat h = exact.get(id);
            if (h != null) return h;
            for (Map.Entry<Pattern, FoodHeat> e : globs) if (e.getKey().matcher(id).matches()) return e.getValue();
            if (hasTag != null) for (Map.Entry<String, FoodHeat> e : tags) if (hasTag.test(e.getKey())) return e.getValue();
            return null;
        }

        public int size() {
            return exact.size() + globs.size() + tags.size();
        }
    }

    /** Most food heats being delivered at once; the oldest is dropped. */
    public static final int MAX_INTAKES = 4;

    /** Heat being delivered to the core from what was eaten and drunk. */
    public static final class Intakes {
        private final Deque<double[]> list = new ArrayDeque<>();   // {joules per real second, real seconds left}

        public void add(FoodHeat h) {
            if (h == null || h.none()) return;
            if (list.size() >= MAX_INTAKES) list.pollFirst();
            list.addLast(new double[]{h.kj() * 1000 / h.seconds(), h.seconds()});
        }

        /** Delivers {@code dt} real seconds of heat: the joules for the core. */
        public double step(double dt) {
            double j = 0;
            for (var it = list.iterator(); it.hasNext(); ) {
                double[] e = it.next();
                double t = Math.min(e[1], Math.max(0, dt));
                j += e[0] * t;
                e[1] -= t;
                if (e[1] <= 1e-9) it.remove();
            }
            return j;
        }

        /** Joules per real second being delivered now. */
        public double rate() {
            double r = 0;
            for (double[] e : list) r += e[0];
            return r;
        }

        public boolean active() {
            return !list.isEmpty();
        }

        public void clear() {
            list.clear();
        }
    }

    /** The core after {@code joules} reach it (kept within {@link BodyState}'s range). */
    public static double warm(double core, double joules) {
        double c = core + joules / BodyPhysics.HEAT_CAP;
        return Double.isFinite(c) ? Math.max(BodyState.CORE_MIN, Math.min(BodyState.CORE_MAX, c)) : core;
    }

    // ------------------------------------------------------------------
    // Keeping modifiers in step
    // ------------------------------------------------------------------

    /** Where the modifiers live: the game's attribute instances, or a map in a probe. */
    public interface ModifierSink {
        /** The amount of modifier {@code id}, or NaN when absent. */
        double get(String id);

        void put(String id, double amount);

        void remove(String id);
    }

    /** Modifier ids, also the attribute they act on. */
    public static final String MOVE = "body_move", ATTACK = "body_attack", MINING = "body_mining";
    public static final String[] IDS = {MOVE, ATTACK, MINING};

    /**
     * Brings the modifiers to {@code p}: removes a zero one, puts a changed one, leaves an equal one alone. Returns
     * the number of changes (0 when already in step).
     */
    public static int sync(ModifierSink sink, Penalty p) {
        Penalty q = p == null ? Penalty.NONE : p;
        return one(sink, MOVE, q.move()) + one(sink, ATTACK, q.attack()) + one(sink, MINING, q.mining());
    }

    private static int one(ModifierSink sink, String id, double amount) {
        double cur = sink.get(id);
        if (amount == 0) {
            if (Double.isNaN(cur)) return 0;
            sink.remove(id);
            return 1;
        }
        if (cur == amount) return 0;
        if (!Double.isNaN(cur)) sink.remove(id);
        sink.put(id, amount);
        return 1;
    }

    /** Removes every modifier; returns how many were there. */
    public static int clear(ModifierSink sink) {
        int n = 0;
        for (String id : IDS) {
            if (!Double.isNaN(sink.get(id))) n++;
            sink.remove(id);
        }
        return n;
    }

    // ------------------------------------------------------------------
    // Payload bits
    // ------------------------------------------------------------------

    public static final int BIT_MOVE = 1, BIT_ATTACK = 2, BIT_MINING = 4, BIT_REGEN = 8, BIT_DAMAGE = 16,
            BIT_NO_SLEEP = 32, BIT_PARADOX = 64, BIT_FOOD = 128;

    public static int bits(Penalty p, boolean damage, boolean noSleep) {
        int b = 0;
        if (p != null) {
            if (p.move() != 0) b |= BIT_MOVE;
            if (p.attack() != 0) b |= BIT_ATTACK;
            if (p.mining() != 0) b |= BIT_MINING;
            if (p.regen() < 1) b |= BIT_REGEN;
        }
        if (damage) b |= BIT_DAMAGE;
        if (noSleep) b |= BIT_NO_SLEEP;
        return b;
    }
}
