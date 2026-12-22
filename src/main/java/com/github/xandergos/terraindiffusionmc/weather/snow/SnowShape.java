package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.worldgen.SnowSlope;

/**
 * How the snow of a chunk settles over the single blocks of its ground. A block of snow laid evenly over the ground slips
 * from higher to lower snow surfaces, as wind and settling even it out: less stays on a block that stands out and at the
 * edge of a step, more lies in a hollow and at a step's foot, and the snow's surface runs on where the ground is stepped.
 * What one column loses its neighbours get, so the mean depth stays. Beside rock too steep for snow, and on ledges in it,
 * only a thin cover holds, and snow slopes down towards buildings.
 *
 * <p>A column's share depends on the ground within {@link #RIM} blocks and on nothing else, so it is the same whichever
 * chunk is laid first. Worked out from the blocks in small steps when a chunk is laid, and not kept.
 */
final class SnowShape {
    /** Blocks looked at beyond the chunk: one for each round of settling, and two for the slope at the last. */
    static final int RIM = 6;
    private static final int ROUNDS = RIM - 2, SIDE = 16 + 2 * RIM, ROWS_AT_ONCE = 4;
    /** Steps {@link #step} takes until the shape is done. */
    static final int STEPS = SIDE / ROWS_AT_ONCE + ROUNDS + 2;
    /** Snow that slips to a lower neighbour in a round: share of the difference in height, and the most that counts (blocks). */
    private static final float SLIPS = 0.2f, SLIPS_FROM = 1.5f;
    /** Share of its snow that a block standing out, or a ledge, keeps in any case. */
    private static final float KEEPS = 0.14f;
    /** Depth (m) from which snow has settled fully; a thin cover lies as it fell. */
    private static final float SETTLED_M = 0.5f;

    /** What a column is: not known, or carrying neither snow nor counting as rock (water, trunks); land; something built or trodden. */
    static final int NONE = 0, LAND = 1, BUILT = 2;

    /** The top ground block of a column: its height times 4, plus what it is. */
    interface Grounds {
        int at(int x, int z);
    }

    private final int x0, z0;
    private int stage;
    private final short[] h = new short[SIDE * SIDE];
    private final byte[] kind = new byte[SIDE * SIDE];
    private int base = Integer.MIN_VALUE;
    /** Whether snow holds on a column. */
    private final boolean[] holds = new boolean[SIDE * SIDE];
    private float[] d = new float[SIDE * SIDE], o = new float[SIDE * SIDE];
    /** The share of the mean depth of each column, in 1/64, and the most layers beside buildings. */
    private final byte[] share = new byte[256], most = new byte[256];

    SnowShape(int x0, int z0) {
        this.x0 = x0;
        this.z0 = z0;
    }

    static SnowShape of(Grounds g, int x0, int z0) {
        SnowShape s = new SnowShape(x0, z0);
        while (!s.step(g)) ;
        return s;
    }

    boolean done() {
        return stage >= STEPS;
    }

    /** A small part of the work; true once all is done. */
    boolean step(Grounds g) {
        int k = stage++, rows = SIDE / ROWS_AT_ONCE;
        if (k < rows) read(g, k * ROWS_AT_ONCE);
        else if (k == rows) hold();
        else if (k <= rows + ROUNDS) settle();
        else finish();
        return done();
    }

    private void read(Grounds g, int from) {
        for (int j = from; j < from + ROWS_AT_ONCE; j++) {
            for (int i = 0; i < SIDE; i++) {
                int v = g.at(x0 - RIM + i, z0 - RIM + j), at = j * SIDE + i;
                kind[at] = (byte) (v & 3);
                if ((v & 3) == NONE) continue;
                if (base == Integer.MIN_VALUE) base = v >> 2;
                h[at] = (short) Math.max(-30000, Math.min(30000, (v >> 2) - base));
            }
        }
    }

    private void hold() {
        for (int j = 2; j < SIDE - 2; j++) {
            for (int i = 2; i < SIDE - 2; i++) {
                int at = j * SIDE + i;
                if (kind[at] != LAND) continue;
                float gx = slope(at, 2), gz = slope(at, 2 * SIDE), g = gx * gx + gz * gz;
                float lo = SnowSlope.SHED_SLOPE - SnowSlope.JITTER, hi = SnowSlope.SHED_SLOPE + SnowSlope.JITTER;
                holds[at] = g < lo * lo || g < hi * hi && !SnowSlope.sheds((float) Math.sqrt(g), x0 - RIM + i, z0 - RIM + j);
                if (holds[at]) d[at] = 1f;
            }
        }
    }

    /** Rise over run along one axis, two blocks either side, one side only where the other is no land. */
    private float slope(int at, int step) {
        boolean p = kind[at + step] == LAND, m = kind[at - step] == LAND;
        return p && m ? (h[at + step] - h[at - step]) / 4f : p ? (h[at + step] - h[at]) / 2f : m ? (h[at] - h[at - step]) / 2f : 0f;
    }

    /** One round: every column gives to its lower neighbours, a quarter of its snow to each at most. */
    private void settle() {
        System.arraycopy(d, 0, o, 0, d.length);
        for (int j = 2; j < SIDE - 2; j++) {
            for (int i = 2; i < SIDE - 2; i++) {
                int at = j * SIDE + i;
                if (!holds[at]) continue;
                if (holds[at + 1]) slip(at, at + 1);
                if (holds[at + SIDE]) slip(at, at + SIDE);
            }
        }
        float[] t = d;
        d = o;
        o = t;
    }

    private void slip(int a, int b) {
        float fall = h[a] + d[a] - h[b] - d[b];
        if (fall < 0) {
            int t = a;
            a = b;
            b = t;
            fall = -fall;
        }
        float f = Math.min(SLIPS * Math.min(SLIPS_FROM, fall), 0.25f * d[a]);
        o[a] -= f;
        o[b] += f;
    }

    private void finish() {
        for (int c = 0; c < 256; c++) {
            int at = (RIM + (c >> 4)) * SIDE + RIM + (c & 15);
            int land = 0, held = 0, near = 3;
            for (int j = -2; j <= 2; j++) {
                for (int i = -2; i <= 2; i++) {
                    int q = at + j * SIDE + i, r = Math.max(Math.abs(i), Math.abs(j));
                    if (kind[q] == BUILT) near = Math.min(near, r);
                    if (r != 1 || kind[q] != LAND) continue;
                    land++;
                    if (holds[q]) held++;
                }
            }
            float v = d[at];
            if (land > 0) {
                float t = Math.max(0f, Math.min(1f, (held / (float) land - 0.25f) / 0.55f));
                v *= 0.15f + 0.85f * t * t * (3f - 2f * t);
            }
            if (kind[at] == BUILT) v = 1f;   // a roof, a street: one layer at most, which lies as it falls
            share[c] = (byte) Math.min(127, Math.round(64f * Math.max(KEEPS, v)));
            most[c] = (byte) (near == 0 ? 1 : near == 1 ? 3 : near == 2 ? 6 : 16);
        }
    }

    /** The depth (m) on column (dx, dz) of the chunk where the snow around is {@code depth} deep; one layer holds anywhere. */
    float depth(float depth, int dx, int dz) {
        return Math.max(Math.min(depth, SnowField.LAYER_M), depth * (1f + (share[dx | dz << 4] / 64f - 1f) * Math.min(1f, depth / SETTLED_M)));
    }

    /** The most layers a column may carry with what is built near it. */
    int most(int dx, int dz) {
        return most[dx | dz << 4];
    }
}
