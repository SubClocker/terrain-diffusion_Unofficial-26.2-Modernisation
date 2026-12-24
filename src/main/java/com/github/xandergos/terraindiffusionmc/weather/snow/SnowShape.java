package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.worldgen.SnowSlope;

/**
 * How the snow of a chunk settles over the single blocks of its ground. A block of snow laid evenly over the ground slips
 * from higher to lower snow surfaces, as wind and settling even it out: less stays on a block that stands out and at the
 * edge of a step, more lies in a hollow and at a step's foot, and the snow's surface runs on where the ground is stepped.
 * What one column loses its neighbours get, so the mean depth stays. The wind drifts it up behind boulders and humps and
 * scours it away before them. Beside rock too steep for snow, and on ledges in it, only a thin cover holds, snow slopes
 * down towards buildings, and where the bare ground could be walked up the snow can be too.
 *
 * <p>A column's share depends on the ground within {@link #RIM} blocks and on nothing else, so it is the same whichever
 * chunk is laid first. Worked out from the blocks in small steps when a chunk is laid, and not kept.
 */
final class SnowShape {
    /** Blocks looked at beyond the chunk: one for each round of settling, one for the last look round, and the slope's. */
    static final int RIM = 8;
    private static final int FAR = 3, ROUNDS = RIM - FAR - 1, SIDE = 16 + 2 * RIM, ROWS_AT_ONCE = 4;
    /** Steps {@link #step} takes until the shape is done. */
    static final int STEPS = SIDE / ROWS_AT_ONCE + ROUNDS + 2;
    /** Snow that slips to a lower neighbour in a round: share of the difference in height, and the most that counts (blocks). */
    private static final float SLIPS = 0.2f, SLIPS_FROM = 1.5f;
    /** Share of its snow that a block standing out, or a ledge, keeps in any case. */
    private static final float KEEPS = 0.14f;
    /** Depth (m) from which snow has settled fully; a thin cover lies as it fell. */
    private static final float SETTLED_M = 0.5f;
    /** Slope over {@link #FAR} blocks either side that makes a bank steep ground; a boulder or a step a few blocks high is none. */
    private static final float STEEP_FAR = 0.6f;
    /**
     * What the wind takes from the top of a boulder two blocks high and more and from before it, and lays down behind it
     * (half as much two blocks on, and all of it less at one a block high).
     */
    private static final float SCOURS = 0.45f, MOAT = 0.2f, DRIFT = 0.5f;
    /**
     * Layers of difference that a step up can be and still be walked (1.25 blocks), and how many such steps in a row, away
     * from something built or a trunk, are looked at.
     */
    private static final int WALKED = 10, STAIRS = 4;

    /**
     * What a column is: not known, or carrying neither snow nor counting as rock (water, trunks); land; something built or
     * trodden; land taken up by a plant or a stone that snow does not bury.
     */
    static final int NONE = 0, LAND = 1, BUILT = 2, TAKEN = 3;

    /** What snow falls on. */
    interface Grounds {
        /** The top ground block of a column: its height times 4, plus what it is. */
        int at(int x, int z);

        /** Whether a door stands at a block. */
        default boolean door(int x, int y, int z) {
            return false;
        }
    }

    private final int x0, z0, lee;
    private int stage;
    private final short[] h = new short[SIDE * SIDE];
    private final byte[] kind = new byte[SIDE * SIDE];
    private int base = Integer.MIN_VALUE;
    /** Whether anything built is near, and any trunk. */
    private boolean built, wood;
    /** Whether snow holds on a column. */
    private final boolean[] holds = new boolean[SIDE * SIDE];
    private float[] d = new float[SIDE * SIDE], o = new float[SIDE * SIDE];
    /** The share of the mean depth of each column, in 1/64, and the most layers beside buildings. */
    private final byte[] share = new byte[256], most = new byte[256], sure = new byte[256];

    /** @param wind where the winds of winter blow to, radians from +X towards +Z */
    SnowShape(int x0, int z0, double wind) {
        this.x0 = x0;
        this.z0 = z0;
        lee = (int) Math.round(Math.cos(wind)) + SIDE * (int) Math.round(Math.sin(wind));
    }

    static SnowShape of(Grounds g, int x0, int z0, double wind) {
        SnowShape s = new SnowShape(x0, z0, wind);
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
        else if (k == rows) {
            doorsteps(g);
            hold();
        }
        else if (k <= rows + ROUNDS) settle();
        else finish();
        return done();
    }

    private void read(Grounds g, int from) {
        for (int j = from; j < from + ROWS_AT_ONCE; j++) {
            for (int i = 0; i < SIDE; i++) {
                int v = g.at(x0 - RIM + i, z0 - RIM + j), at = j * SIDE + i;
                kind[at] = (byte) (v & 3);
                if ((v & 3) == BUILT) built = true;
                else if ((v & 3) != LAND) wood = true;
                if (base == Integer.MIN_VALUE) base = v >> 2;
                h[at] = (short) Math.max(-30000, Math.min(30000, (v >> 2) - base));
            }
        }
    }

    /** The ground before a door counts as trodden, whatever the walls are made of: one layer there, a few beside it. */
    private void doorsteps(Grounds g) {
        for (int j = 1; j < SIDE - 1; j++) {
            for (int i = 1; i < SIDE - 1; i++) {
                int at = j * SIDE + i;
                if (!land(at)) continue;
                for (int k = 0; k < 4; k++) {
                    int q = at + around(k);
                    if (kind[q] != NONE && h[q] - h[at] < 3) continue;   // a doorway has a lintel over it
                    int x = x0 - RIM + q % SIDE, y = base + h[at] + 1, z = z0 - RIM + q / SIDE;
                    if (!g.door(x, y, z) && !g.door(x, y + 1, z)) continue;
                    kind[at] = BUILT;
                    built = true;
                    break;
                }
            }
        }
    }

    private void hold() {
        for (int j = FAR; j < SIDE - FAR; j++) {
            for (int i = FAR; i < SIDE - FAR; i++) {
                int at = j * SIDE + i;
                if (kind[at] != LAND) continue;
                holds[at] = !steep(at, i, j);
                if (holds[at]) d[at] = 1f;
            }
        }
    }

    /** Too steep for snow, as {@link SnowSlope} has it, and not for a boulder or a low bank alone. */
    private boolean steep(int at, int i, int j) {
        float gx = slope(at, 1, 2), gz = slope(at, SIDE, 2), g = gx * gx + gz * gz;
        float lo = SnowSlope.SHED_SLOPE - SnowSlope.JITTER, hi = SnowSlope.SHED_SLOPE + SnowSlope.JITTER;
        if (g < lo * lo || g < hi * hi && !SnowSlope.sheds((float) Math.sqrt(g), x0 - RIM + i, z0 - RIM + j)) return false;
        gx = slope(at, 1, FAR);
        gz = slope(at, SIDE, FAR);
        return gx * gx + gz * gz >= STEEP_FAR * STEEP_FAR;
    }

    /** Rise over run along one axis, {@code n} blocks either side, one side only where the other is no land or lies past a wall. */
    private float slope(int at, int step, int n) {
        int a = at + n * step, b = at - n * step;
        boolean p = land(a) && !walled(at, step, n), m = land(b) && !walled(at, -step, n);
        return p && m ? (h[a] - h[b]) / (2f * n) : p ? (h[a] - h[at]) / (float) n : m ? (h[at] - h[b]) / (float) n : 0f;
    }

    /** Whether something built lies between: a terrace is flat up to its wall, and a roof of turf up to its eaves. */
    private boolean walled(int at, int step, int n) {
        for (int k = 1; built && k < n; k++) if (kind[at + k * step] == BUILT) return true;
        return false;
    }

    private boolean land(int at) {
        return kind[at] == LAND || kind[at] == TAKEN;
    }

    /** One round: every column gives to its lower neighbours, a quarter of its snow to each at most. */
    private void settle() {
        System.arraycopy(d, 0, o, 0, d.length);
        for (int j = FAR; j < SIDE - FAR; j++) {
            for (int i = FAR; i < SIDE - FAR; i++) {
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

    /** The share of a column once its surroundings are counted in: beside rock too steep for snow only little holds. */
    private float shareAt(int at) {
        if (kind[at] == BUILT) return 1f;   // a roof, a street: one layer at most, which lies as it falls
        int land = 0, held = 0;
        for (int j = -1; j <= 1; j++) {
            for (int i = -1; i <= 1; i++) {
                int q = at + j * SIDE + i;
                if (q == at || kind[q] != LAND) continue;
                land++;
                if (holds[q]) held++;
            }
        }
        float v = d[at];
        if (land > 0) {
            float t = Math.max(0f, Math.min(1f, (held / (float) land - 0.25f) / 0.55f));
            v *= 0.15f + 0.85f * t * t * (3f - 2f * t);
        }
        return Math.max(KEEPS, v + drift(at));
    }

    /** What the wind adds behind a boulder or a hump, and takes from its top and from before it. */
    private float drift(int at) {
        int a = h[at], up = h[at - lee], on = h[at + lee];
        if (!land(at - lee) || !land(at + lee)) return 0f;
        if (a > up && a > on) return -SCOURS * high(a - on);
        if (up > a) return stands(at - lee, -lee) ? DRIFT * high(up - a) : 0f;
        if (on > a) return stands(at + lee, lee) ? -MOAT * high(on - a) : 0f;
        up = h[at - 2 * lee];
        return up > a && land(at - 2 * lee) && stands(at - 2 * lee, -lee) ? 0.5f * DRIFT * high(up - a) : 0f;
    }

    /** Whether the ground falls again two or three blocks beyond, so that a column is a boulder or a hump and no slope. */
    private boolean stands(int at, int step) {
        int a = at + 2 * step, b = a + step;
        return land(a) && h[a] < h[at] || land(b) && h[b] < h[at];
    }

    private static float high(int blocks) {
        return blocks > 1 ? 1f : 0.6f;
    }

    /** The most layers a column may carry by itself: beside buildings, and where one steps up to it from bare rock. */
    private int mostAt(int at) {
        int near = 3, m = 16;
        for (int j = -2; built && j <= 2; j++)
            for (int i = -2; i <= 2; i++) if (kind[at + j * SIDE + i] == BUILT) near = Math.min(near, Math.max(Math.abs(i), Math.abs(j)));
        if (near < 3) m = near == 0 ? 1 : 3 * near;
        for (int k = 0; k < 4; k++) {
            int q = at + around(k), up = h[at] - h[q];
            if (land(q) && !holds[q] && (up == 0 || up == 1)) m = Math.min(m, 1 + WALKED - 8 * up);
        }
        return m;
    }

    private static int around(int k) {
        return k == 0 ? 1 : k == 1 ? -1 : k == 2 ? SIDE : -SIDE;
    }

    /**
     * The fewest layers a column has when much snow lies and it may carry {@code m}: a street can be bare and a path is a
     * little lower than a block; against a wall lies one layer, against a trunk two.
     */
    private int fewest(int at, int m) {
        if (kind[at] == BUILT) return 0;
        for (int k = 0; (built || wood) && k < 4; k++) {
            int q = at + around(k);
            if (kind[q] == BUILT && h[q] > h[at]) return 1;
            if (kind[q] == NONE && h[q] > h[at] || kind[q] == TAKEN && h[q] == h[at]) m = Math.min(m, 2);
        }
        return m;
    }

    /** Whether one walks up from q to a column, a block at most, so that the snow must let one, too. */
    private boolean leadsUp(int q, int at) {
        int up = h[at] - h[q];
        return up >= 0 && up <= 1 && kind[q] != NONE && (holds[q] || !land(q));
    }

    private void finish() {
        // the most layers by itself, and then where the ground lets one walk up, step by step away from streets, walls and trunks
        byte[] m = new byte[SIDE * SIDE], n = new byte[SIDE * SIDE];
        boolean less = wood;
        for (int j = RIM - STAIRS; j < RIM + 16 + STAIRS; j++) {
            for (int i = RIM - STAIRS; i < RIM + 16 + STAIRS; i++) {
                int at = j * SIDE + i;
                m[at] = (byte) mostAt(at);
                less |= m[at] < 16;
            }
        }
        for (int rim = STAIRS - 1; less && rim >= 0; rim--) {
            for (int j = RIM - rim; j < RIM + 16 + rim; j++) {
                for (int i = RIM - rim; i < RIM + 16 + rim; i++) {
                    int at = j * SIDE + i, l = m[at];
                    for (int k = 0; k < 4 && kind[at] == LAND; k++) {
                        int q = at + around(k);
                        if (leadsUp(q, at)) l = Math.min(l, fewest(q, m[q]) + WALKED - 8 * (h[at] - h[q]));
                    }
                    n[at] = (byte) l;
                }
            }
            byte[] t = m;
            m = n;
            n = t;
        }
        for (int j = RIM - 1; j <= RIM + 16; j++) for (int i = RIM - 1; i <= RIM + 16; i++) o[j * SIDE + i] = shareAt(j * SIDE + i);
        for (int c = 0; c < 256; c++) {
            int at = (RIM + (c >> 4)) * SIDE + RIM + (c & 15);
            float v = o[at];
            for (int k = 0; k < 4 && kind[at] == LAND; k++) {
                int q = at + around(k);
                if (leadsUp(q, at)) v = Math.min(v, o[q] + (WALKED - 8 * (h[at] - h[q])) / 8f);
            }
            share[c] = (byte) Math.min(127, Math.round(64f * v));
            most[c] = m[at];
            sure[c] = (byte) (kind[at] == BUILT ? 1 : fewest(at, m[at]));
        }
    }

    /** Whether the ground of a column is flat enough for snow. */
    boolean holds(int dx, int dz) {
        return !land((RIM + dz) * SIDE + RIM + dx) || holds[(RIM + dz) * SIDE + RIM + dx];
    }

    /** The depth (m) on column (dx, dz) of the chunk where the snow around is {@code depth} deep; one layer holds anywhere. */
    float depth(float depth, int dx, int dz) {
        return Math.max(Math.min(depth, SnowField.LAYER_M), depth * (1f + (share[dx | dz << 4] / 64f - 1f) * Math.min(1f, depth / SETTLED_M)));
    }

    /** The most layers a column may carry with what is built near it. */
    int most(int dx, int dz) {
        return most[dx | dz << 4];
    }

    /** Layers that nothing beside the column can forbid: past them its blocks have to be asked. */
    int sure(int dx, int dz) {
        return sure[dx | dz << 4];
    }
}
