package com.github.xandergos.terraindiffusionmc.hydro;

/**
 * How much slower the water is at a place because of what stands up the river from it. Looks from the place against the
 * current for the nearest thing in the way, takes its width, and has the slack from {@link WakeFlow#deficit}: some tens of
 * looks at blocks, no memory, so that the server and the client, who both move a player, come to the same.
 */
public final class WakeShelter {
    /** How far up the river a body looks (blocks), and how far to either side a thing is measured. */
    static final int FAR = 12, WIDE = 6;
    private static final double STEP = 0.7;

    /** What stands in the water's top layer. */
    public interface Look {
        /** The box of what stands in column (x, z), in its block, into {@code box} (x0, x1, z0, z1); false for open water. */
        boolean box(int x, int z, double[] box);
    }

    private WakeShelter() {
    }

    /**
     * The share of the current that is missing at (x, z): 0 in the open river, 1 where the water stands, a little over it
     * where it turns back behind a rock.
     *
     * @param dx way of the current (unit), with {@code dz}
     * @param h the water's depth (blocks)
     */
    public static double slack(double x, double z, double dx, double dz, double h, Look look) {
        double most = 0;
        double[] box = new double[4];
        int seenX = Integer.MIN_VALUE, seenZ = 0;
        for (int line = -1; line <= 1; line++) {
            double ox = x - dz * line * 0.8, oz = z + dx * line * 0.8;
            for (double s = 0.3; s < FAR; s += STEP) {
                int bx = (int) Math.floor(ox - dx * s), bz = (int) Math.floor(oz - dz * s);
                if (!look.box(bx, bz, box)) continue;
                if (bx != seenX || bz != seenZ) most = Math.max(most, behind(x, z, dx, dz, h, look, bx, bz, box));
                seenX = bx;
                seenZ = bz;
                break;
            }
        }
        return most;
    }

    /** The slack from the thing that block (bx, bz) belongs to. */
    private static double behind(double x, double z, double dx, double dz, double h, Look look, int bx, int bz, double[] box) {
        // its extent across the current and its lower edge, seen from (x, z): s down the river, n across
        double[] e = {1e9, -1e9, -1e9};
        reach(e, bx - x, bz - z, dx, dz, box);
        for (int side = -1; side <= 1; side += 2) {
            int lx = bx, lz = bz;
            for (int k = 1; k <= WIDE; k++) {
                // the next block across, or one a step up or down the river from it
                boolean on = false;
                for (int t = 0; t < 3 && !on; t++) {
                    double q = t == 0 ? 0 : t == 1 ? 1 : -1;
                    int cx = (int) Math.floor(bx + 0.5 - dz * side * k + dx * q), cz = (int) Math.floor(bz + 0.5 + dx * side * k + dz * q);
                    if (cx == lx && cz == lz) {
                        on = true;
                        break;
                    }
                    if (!look.box(cx, cz, box) || Math.abs(lx - cx) > 1 || Math.abs(lz - cz) > 1) continue;
                    reach(e, cx - x, cz - z, dx, dz, box);
                    lx = cx;
                    lz = cz;
                    on = true;
                }
                if (!on) break;
            }
        }
        double wide = Math.max(0.1, e[1] - e[0]);
        return Math.max(0, WakeFlow.deficit(-e[2], -0.5 * (e[0] + e[1]), wide, h));
    }

    private static void reach(double[] e, double ox, double oz, double dx, double dz, double[] box) {
        for (int c = 0; c < 4; c++) {
            double px = ox + box[c & 1], pz = oz + box[2 + (c >> 1)], s = px * dx + pz * dz, n = -px * dz + pz * dx;
            e[0] = Math.min(e[0], n);
            e[1] = Math.max(e[1], n);
            e[2] = Math.max(e[2], s);
        }
    }
}
