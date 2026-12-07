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

    public final float[] r, mass, leak, solar, heat, overlayR;
    public final byte[] flags;
    /** A hash of everything above: two states with the same key are thermally the same (for the change listener). */
    public final int[] key;

    public ThermalProps(int n) {
        r = new float[n];
        mass = new float[n];
        leak = new float[n];
        solar = new float[n];
        heat = new float[n];
        overlayR = new float[n];
        flags = new byte[n];
        key = new int[n];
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
        int k = flags;
        k = 31 * k + Math.round(r * 100f);
        k = 31 * k + Math.round(mass);
        k = 31 * k + Math.round(leak * 10f);
        k = 31 * k + Math.round(heat);
        k = 31 * k + Math.round(solar * 100f);
        k = 31 * k + Math.round(overlayR * 100f);
        key[id] = k;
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
        return a >= 0 && b >= 0 && a < n && b < n && key[a] == key[b];
    }
}
