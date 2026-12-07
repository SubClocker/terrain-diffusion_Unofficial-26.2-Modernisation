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

    public final float[] r, mass, leak, solar, heat, overlayR;
    public final byte[] flags;

    public ThermalProps(int n) {
        r = new float[n];
        mass = new float[n];
        leak = new float[n];
        solar = new float[n];
        heat = new float[n];
        overlayR = new float[n];
        flags = new byte[n];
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

    public boolean has(int id, int flag) {
        return id >= 0 && id < flags.length && (flags[id] & flag) != 0;
    }

    public boolean passable(int id) {
        return has(id, PASSABLE);
    }

    /** Whether two states are thermally the same (an unknown id never is). */
    public boolean same(int a, int b) {
        int n = flags.length;
        return a >= 0 && b >= 0 && a < n && b < n && flags[a] == flags[b] && r[a] == r[b] && leak[a] == leak[b]
                && heat[a] == heat[b] && mass[a] == mass[b] && solar[a] == solar[b] && overlayR[a] == overlayR[b];
    }
}
