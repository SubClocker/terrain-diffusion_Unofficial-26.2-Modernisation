package com.github.xandergos.terraindiffusionmc.indoor.core;

/**
 * The thermal properties of every block state, indexed by state id (pure). Built once by {@code InsulationTable} (or
 * by hand in the probe) and never changed afterwards: a new table is a new instance.
 *
 * <ul>
 *   <li>{@code r}: thermal resistance of one block thickness (m²K/W, game-scaled; a face is 1 m²)</li>
 *   <li>{@code mass}: heat capacity per shell face (kJ/K, game-scaled)</li>
 *   <li>{@code leak}: air leakage of an opening or gap (W/K per exposed face)</li>
 *   <li>{@code solar}: fraction of sunlight passed (glass, ice)</li>
 *   <li>{@code heat}: heat given off inside a room (W)</li>
 *   <li>{@code overlayR}: resistance added to the floor under a passable block (carpets)</li>
 *   <li>{@code heat}: may be negative: a fixed cooler (another mod's fridge)</li>
 *   <li>cooling ({@link #setCooling}): a cold block's sink temperature ({@code sinkC}, NaN: none), the energy it takes
 *       up before it changes ({@code budget}, J; 0: never used up and not tracked; +Inf: never used up), its wet area
 *       per exposed face ({@code wet}, m²), the state it becomes ({@code into}, -1: air) and {@code coolFlags}</li>
 * </ul>
 */
public final class ThermalProps {
    /** The flood fill goes through it (air, plants, torches, fluids, carpets...). */
    public static final byte PASSABLE = 1;
    /** Its collision fills (nearly) the whole cell: counts as a second wall layer or as ground. */
    public static final byte FULL = 2;
    /** Natural ground (soil, sand, stone, snow, ice): couples a room to the ground when deep enough. */
    public static final byte GROUND = 4;
    /** Lets the sun in. */
    public static final byte GLASS = 8;
    /** Water: adds heat capacity to a room. */
    public static final byte WATER = 16;
    /**
     * An opening (an open door, trapdoor or fence gate): the first search goes through it, so an open door between two
     * rooms joins them; when that reaches the sky or grows too big, it is a leaky wall instead (an open front door).
     */
    public static final byte OPENING = 32;
    /** Leaks only through its side faces (a slab or stairs: no gap up or down). */
    public static final byte SIDE_LEAK = 64;

    /** Cooling: only the face under the room's air counts (water, a cauldron). */
    public static final byte TOP_ONLY = 1;
    /** Cooling: a passable cell of the room itself (a snow layer, a water source) cools through its top. */
    public static final byte CELL = 2;

    public final float[] r, mass, leak, solar, heat, overlayR;
    public final byte[] flags;
    public final float[] sinkC, budget, wet;
    public final int[] into;
    public final byte[] coolFlags;

    public ThermalProps(int n) {
        r = new float[n];
        mass = new float[n];
        leak = new float[n];
        solar = new float[n];
        heat = new float[n];
        overlayR = new float[n];
        flags = new byte[n];
        sinkC = new float[n];
        budget = new float[n];
        wet = new float[n];
        into = new int[n];
        coolFlags = new byte[n];
        java.util.Arrays.fill(sinkC, Float.NaN);
        java.util.Arrays.fill(into, -1);
    }

    public int size() {
        return flags.length;
    }

    /** Sets one state. */
    public void set(int id, float r, float mass, float leak, float solar, float heat, float overlayR, int flags) {
        this.r[id] = r;
        this.mass[id] = mass;
        this.leak[id] = leak;
        this.solar[id] = solar;
        this.heat[id] = heat;
        this.overlayR[id] = overlayR;
        this.flags[id] = (byte) flags;
    }

    /** Sets how a state cools a room it stands in (see the class doc). */
    public void setCooling(int id, float sinkC, float budget, float wet, int into, int coolFlags) {
        this.sinkC[id] = sinkC;
        this.budget[id] = budget;
        this.wet[id] = wet;
        this.into[id] = into;
        this.coolFlags[id] = (byte) coolFlags;
    }

    /** Whether a state cools a room it stands in: a cold block (melting ice, snow, a freezer) or a wet one. */
    public boolean cools(int id) {
        return id >= 0 && id < flags.length && (!Float.isNaN(sinkC[id]) || wet[id] > 0f);
    }

    /** Whether a cooling state is used up (melts or dries out) after a finite energy. */
    public boolean consumed(int id) {
        return id >= 0 && id < flags.length && budget[id] > 0f && budget[id] < Float.POSITIVE_INFINITY;
    }

    public boolean coolHas(int id, int flag) {
        return id >= 0 && id < flags.length && (coolFlags[id] & flag) != 0;
    }

    public boolean has(int id, int flag) {
        return id >= 0 && id < flags.length && (flags[id] & flag) != 0;
    }

    public boolean passable(int id) {
        return has(id, PASSABLE);
    }

    /** Whether two states are the same as a room's shell and heat, cooling aside (an unknown id never is). */
    public boolean sameShell(int a, int b) {
        int n = flags.length;
        return a >= 0 && b >= 0 && a < n && b < n && flags[a] == flags[b] && r[a] == r[b] && leak[a] == leak[b]
                && heat[a] == heat[b] && mass[a] == mass[b] && solar[a] == solar[b] && overlayR[a] == overlayR[b];
    }

    /** Whether two states are thermally the same (an unknown id never is). */
    public boolean same(int a, int b) {
        int n = flags.length;
        return a >= 0 && b >= 0 && a < n && b < n && flags[a] == flags[b] && r[a] == r[b] && leak[a] == leak[b]
                && heat[a] == heat[b] && mass[a] == mass[b] && solar[a] == solar[b] && overlayR[a] == overlayR[b]
                // cooling, but not what it becomes: one snow layer or cauldron level less needs no rescan
                && Float.compare(sinkC[a], sinkC[b]) == 0 && budget[a] == budget[b] && wet[a] == wet[b]
                && coolFlags[a] == coolFlags[b];
    }
}
