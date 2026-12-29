package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Kind;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;
import java.util.ArrayList;
import java.util.List;

/**
 * The walls of a shaft that falling water has cut: an oval along one of the joints, wider at its foot than at its top, whose middle and
 * width change from block to block, with ledges, and with flutes where it is wide enough. From one level to the next its walls move by one
 * block at most.
 *
 * <p>Only what is dug knows of it: passages are found, and tried on foot, with the round shaft of the piece. So next to every other passage
 * it is as wide as that and no wider, and straight down its middle line it is always open.
 */
final class CaveShaft {
    /** Shafts from this depth (blocks) on have such walls. */
    private static final int FROM = 5;
    /** Blocks at the top and at the foot where it is not narrower than the piece. */
    private static final double ENDS = 2;
    /** Least distance (blocks) from the middle line to the wall. */
    private static final double SLIM = 1.5;
    /** How many times as long as wide: at least, and how much more at most. */
    private static final double OVAL = 1.35, MORE = 0.9;
    /** Width against the piece's at the top, how much is added down to the foot, and by how much it changes on the way. */
    private static final double TOP = 0.95, FOOT = 0.5, CHANGES = 0.15;
    /** Width (blocks) from which there are flutes. */
    private static final double FLUTED = 6;
    /** How far (blocks) from the middle line anything of it lies at most. */
    private static final int FAR = 8, N = 2 * FAR + 1;

    final int low, x0, z0;
    /** By level from the lowest, then by z: a bit for each open block along x. */
    private final int[][] rows;

    interface Allowed {
        /** Whether a block may be otherwise than in the round shaft: not close under the ground, where a shaft is led out. */
        boolean at(int x, int y, int z);
    }

    private CaveShaft(int low, int x0, int z0, int[][] rows) {
        this.low = low;
        this.x0 = x0;
        this.z0 = z0;
        this.rows = rows;
    }

    /**
     * @param about  the pieces near by, itself among them
     * @param joints normals of the joints, as {@link CaveRock#joints}
     * @return null for one that stays round: too short, or not steep
     */
    static CaveShaft of(Piece p, List<Piece> about, double[] joints, long seed, Allowed allowed) {
        double fall = p.ay() - p.by(), dx = p.bx() - p.ax(), dz = p.bz() - p.az();
        if (p.kind() != Kind.SHAFT || fall < FROM || dx * dx + dz * dz > 0.1 * fall * fall) return null;
        int low = (int) Math.floor(p.by() - 0.5), high = (int) Math.ceil(p.ay() + 1), levels = high - low + 1;
        int x0 = (int) Math.floor((p.ax() + p.bx()) / 2) - FAR, z0 = (int) Math.floor((p.az() + p.bz()) / 2) - FAR;
        long h = CavePlan.mix(seed + (long) Math.floor(p.ax()) * 0x3C6EF372L + (long) Math.floor(p.az()) * 0x1B873593L + (long) Math.floor(p.ay()) * 0x51ED2701L);
        int set = joints.length >= 6 && CavePlan.unit(h) < 0.5 ? 3 : 0;
        double ux = joints.length >= 3 ? -joints[set + 1] : 1, uz = joints.length >= 3 ? joints[set] : 0;
        double oval = OVAL + MORE * CavePlan.unit(h + 1), narrow = Math.max(SLIM, p.half() / Math.sqrt(oval)), sway = Math.min(1.5, narrow - 0.6);
        int flutes = 4 + (int) (4 * CavePlan.unit(h + 2));
        // (shafts one under the other are one)
        List<Piece> others = new ArrayList<>(about);
        others.removeIf(a -> a == p || a.kind() == Kind.SHAFT && Math.abs(a.bx() - p.bx()) < 0.5 && Math.abs(a.bz() - p.bz()) < 0.5);
        int[][] round = new int[levels][N], out = new int[levels][N];
        for (int k = 0; k < levels; k++) {
            double y = low + k + 0.5, t = Math.max(0, Math.min(1, (p.ay() - y) / fall)), cx = p.ax() + t * dx, cz = p.az() + t * dz;
            boolean end = Math.min(p.ay() - y, y - p.by()) < ENDS;
            double mx = cx + sway * wave(h + 10, y / 5), mz = cz + sway * wave(h + 20, y / 5), s = TOP + FOOT * t + CHANGES * wave(h + 30, y / 3);
            double b = Math.max(SLIM, narrow * s), a = Math.max(p.half() * p.half() * s * s / b, OVAL * b), turned = 2 * Math.PI * CavePlan.unit(h + 3) + 0.5 * wave(h + 40, y / 9);
            boolean fluted = 2 * Math.sqrt(a * b) >= FLUTED;
            for (int j = 0; j < N; j++)
                for (int i = 0; i < N; i++) {
                    double x = x0 + i + 0.5, z = z0 + j + 0.5, rx = x - cx, rz = z - cz;
                    boolean in = CaveShape.open(p, x, y, z);
                    if (in) round[k][j] |= 1 << i;
                    rx = x - mx;
                    rz = z - mz;
                    double along = (rx * ux + rz * uz) / a, across = (rz * ux - rx * uz) / b, f = Math.sqrt(along * along + across * across);
                    // (no need to ask for more where it is clear)
                    if (f < 2 && f > 0.5) {
                        double wall = 0.8 / b * wave(h + 50, x / 2, y / 2, z / 2);
                        if (fluted) wall += 1.1 / b * Math.max(0, Math.cos(flutes * Math.atan2(across, along) + turned) - 0.6) / 0.4;
                        f -= wall;
                    }
                    boolean open = f < 1 && y > p.by() - 1 && y < p.ay() + 1.5 || in && (end || Math.hypot(x - cx, z - cz) < 0.8);
                    if (open && !in && (Math.max(Math.abs(rx), Math.abs(rz)) > FAR || near(others, x, y, z, 1, 2) || !allowed.at(x0 + i, low + k, z0 + j))) open = false;
                    if (!open && in && (!allowed.at(x0 + i, low + k, z0 + j) || near(others, x, y, z, 1, 1))) open = true;
                    if (open) out[k][j] |= 1 << i;
                }
        }
        for (int again = 0; again < 2; again++) {
            for (int k = 1; k < levels; k++) step(out[k], out[k - 1], round[k], round[k - 1]);
            for (int k = levels - 2; k >= 0; k--) step(out[k], out[k + 1], round[k], round[k + 1]);
        }
        return new CaveShaft(low, x0, z0, out);
    }

    /** Takes back what lies more than a block outside of the level next to it, and opens again what lies more than a block inside of it; only within the round shaft it may be the other level that gives way. */
    private static void step(int[] rows, int[] next, int[] round, int[] nextRound) {
        int[] wide = new int[N], slim = new int[N];
        for (int j = 0; j < N; j++) {
            wide[j] = beside(next[j]) | (j > 0 ? beside(next[j - 1]) : 0) | (j < N - 1 ? beside(next[j + 1]) : 0);
            slim[j] = within(next[j]) & (j > 0 ? within(next[j - 1]) : 0) & (j < N - 1 ? within(next[j + 1]) : 0);
        }
        for (int j = 0; j < N; j++) {
            next[j] |= rows[j] & ~wide[j] & round[j] & nextRound[j];   // (what had to stay open)
            rows[j] = rows[j] & (wide[j] | round[j]) | slim[j] & round[j];
        }
    }

    private static int beside(int row) {
        return row | row << 1 | row >>> 1;
    }

    private static int within(int row) {
        return row & row << 1 & row >>> 1;
    }

    /** Whether another passage is open within {@code aside} blocks on the level and {@code up} blocks above and below: opening more there could take its floor, its roof or its wall. */
    private static boolean near(List<Piece> others, double x, double y, double z, int aside, int up) {
        for (Piece a : others) {
            if (CaveShape.aside(a, x, z) > CaveShape.wide(a) + 1.5 * aside) continue;
            double floor = CaveShape.steep(a) ? Math.min(a.ay(), a.by()) : CaveShape.height(a, x, z), roof = CaveShape.steep(a) ? Math.max(a.ay(), a.by()) : floor;
            if (y < floor - a.high() - a.slot() - up - 3 || y > roof + 2 * a.high() + up + 3) continue;
            for (int dy = -up; dy <= up; dy++)
                for (int dz = -aside; dz <= aside; dz++)
                    for (int dx = -aside; dx <= aside; dx++) if (CaveShape.open(a, x + dx, y + dy, z + dz)) return true;
        }
        return false;
    }

    int levels() {
        return rows.length;
    }

    /** A copy of a level: by z a bit for each open block along x. */
    int[] level(int k) {
        return rows[k].clone();
    }

    boolean open(int x, int y, int z) {
        int k = y - low, i = x - x0, j = z - z0;
        return k >= 0 && k < rows.length && i >= 0 && j >= 0 && i < N && j < N && (rows[k][j] >> i & 1) != 0;
    }

    /** {lowest x, y, z, highest x, y, z} of what it can open. */
    double[] box() {
        return new double[]{x0, low, z0, x0 + N, low + rows.length, z0 + N};
    }

    /** -1 .. 1, smooth, about one hill for every two steps. */
    private static double wave(long h, double u) {
        long n = (long) Math.floor(u);
        double f = u - n;
        f = f * f * (3 - 2 * f);
        return 2 * ((1 - f) * CavePlan.unit(h + n * 0x9E3779B97F4A7C15L) + f * CavePlan.unit(h + (n + 1) * 0x9E3779B97F4A7C15L)) - 1;
    }

    private static double wave(long h, double x, double y, double z) {
        long nx = (long) Math.floor(x), nz = (long) Math.floor(z);
        double fx = x - nx, fz = z - nz;
        fx = fx * fx * (3 - 2 * fx);
        fz = fz * fz * (3 - 2 * fz);
        double out = 0;
        for (int k = 0; k < 4; k++) out += ((k & 1) == 0 ? 1 - fx : fx) * (k < 2 ? 1 - fz : fz) * wave(h + (nx + (k & 1)) * 0x4CF5AD43L + (nz + (k >> 1)) * 0x2745937FL, y);
        return out;
    }
}
