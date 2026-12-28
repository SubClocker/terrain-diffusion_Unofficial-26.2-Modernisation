package com.github.xandergos.terraindiffusionmc.pipeline;

import java.util.Arrays;
import java.util.stream.IntStream;

/**
 * The streams of the sea on a planet's own land and sea. The warm water that westerly winds drive poleward along the east
 * side of an ocean (the North Atlantic Drift, the Alaska Current): how much warmer than its latitude it keeps the sea and
 * the shores ({@link #warmth}). And the cold water along the west side of the continents nearer the equator
 * ({@link #coldShare}).
 * <p>
 * The warm water leaves with the temperature of the place it comes from, one row nearer the equator and as far to the west,
 * or the next cell to the west, and fades towards the temperature of the place it reaches. How far it lasts is the
 * length {@link #reach}: the area of sea on the pole side that is joined to the opening, over the opening's width. Water
 * can only stream in where there is a sea beyond that cools it and takes it: wide seas reaching far poleward through a
 * wide opening get a long stream (Norwegian Sea), a gulf that ends at a coast gets none (Gulf of Alaska).
 * <p>
 * Poleward of a sea lane that runs all round the globe the current goes round the pole instead and carries no heat
 * across (Drake Passage, 58 degrees south): no stream there.
 * <p>
 * Both conditions depend on how wide an opening is. They are taken at {@link #HALF_WIDTHS five widths} from 120 to 280
 * km (lanes round the globe: twice that) and averaged, so that nothing hangs on one cell of land more or less.
 * <p>
 * Works on a whole grid at once (rows from the north pole to the south pole, columns round the globe), so the result
 * does not depend on where it is asked for and has no seam. Same input, same output.
 */
final class SeaStreams {
    /** The stream counts from this latitude on (degrees), where the westerlies have taken over. */
    static final double FROM_LAT = 38;
    /** A lane round the globe counts from this latitude on: one in the tropics carries no water past the pole's seas. */
    private static final double LANE_LAT = 40;
    /** Half the width (km) that an opening must have, five answers averaged; a lane round the globe needs twice that. */
    static final double[] HALF_WIDTHS = {60, 80, 100, 120, 140};
    /** Water never counts for more than this (degC). */
    private static final double WARMEST = 7;
    /** Mixing in the sea (km). */
    private static final double MIX_KM = 300;
    /** How far the air takes the warmth over land (km). */
    private static final double LAND_KM = 1100;
    /** How far from land the cold stream runs, how much open sea it needs to its west and how far inland it is felt (km). */
    private static final double COLD_KM = 800, COLD_OPEN_KM = 2000, COLD_INLAND_KM = 250;
    private static final double EARTH_KM = 6371;

    private final byte[] land;
    private final int w, h;
    /** True km of a grid step to the south, and to the east in each row. */
    private final double dy;
    private final double[] lat, dx;

    private SeaStreams(byte[] land, double[] lat, int width) {
        this.land = land;
        this.lat = lat;
        w = width;
        h = lat.length;
        dy = Math.toRadians(lat[h / 2 - 1] - lat[h / 2]) * EARTH_KM;
        dx = new double[h];
        for (int r = 0; r < h; r++) dx[r] = 2 * Math.PI * EARTH_KM / w * Math.max(1e-3, Math.cos(Math.toRadians(lat[r])));
    }

    /**
     * How much warmer (K, 0 and up) the stream makes each cell: the sea it runs through, and the land that the wind
     * comes to from that sea.
     *
     * @param land 1 land, 0 sea; row 0 is the northernmost, columns go east and close round the globe
     * @param t    the sea-level mean temperature (degC) without the stream
     * @param lat  latitude of the rows (degrees, evenly spaced, falling; rows beyond a pole hold the pole's)
     */
    static float[] warmth(byte[] land, float[] t, double[] lat, int width) {
        SeaStreams p = new SeaStreams(land, lat, width);
        return p.overLand(p.settled(p.stream(t, p.reach())));
    }

    /** {@link #warmth}'s length (km) alone, for the checks. */
    static float[] reach(byte[] land, double[] lat, int width) {
        return new SeaStreams(land, lat, width).reach();
    }

    /**
     * The cold stream along the west side of a continent in the trade winds and the horse latitudes (the California,
     * Humboldt, Canary and Benguela Currents, and the deep water that rises beside them): how much of it a cell feels, 0
     * to 1. At sea it is the share of land to the east times the share of open sea to the west, each fading with
     * distance, so a small island counts for little. Land has what the sea to the west of it has, fading inland.
     */
    static float[] coldShare(byte[] land, double[] lat, int width) {
        SeaStreams p = new SeaStreams(land, lat, width);
        int w = p.w;
        float[] east = new float[w * p.h], west = new float[w * p.h], out = new float[w * p.h];
        for (int r = 0; r < p.h; r++) {
            double toEast = Math.exp(-p.dx[r] / COLD_KM), toWest = Math.exp(-p.dx[r] / COLD_OPEN_KM), v = 0;
            for (int i = 3 * w - 1; i >= 0; i--) east[r * w + i % w] = (float) (v = toEast * v + (1 - toEast) * land[r * w + i % w]);
            v = 0;
            for (int i = 0; i < 3 * w; i++) west[r * w + i % w] = (float) (v = toWest * v + (1 - toWest) * land[r * w + i % w]);
        }
        PlanetMap.blur(east, w, p.h, 2, 5);
        PlanetMap.blur(west, w, p.h, 2, 5);
        float[] sea = new float[w * p.h];
        for (int r = 0; r < p.h; r++) {
            double a = Math.abs(lat[r]), belt = smooth(12, 20, a) * (1 - smooth(36, 46, a)), inland = Math.exp(-p.dx[r] / COLD_INLAND_KM), v = 0;
            if (belt <= 0) continue;
            for (int i = 0; i < 3 * w; i++) {
                int k = r * w + i % w;
                if (land[k] == 0) sea[k] = (float) (belt * east[k] * (1 - west[k]));
                v = land[k] == 1 ? v * inland : sea[k];
                out[k] = (float) v;
            }
        }
        PlanetMap.blur(out, w, p.h, 1, 2);
        for (int k = 0; k < out.length; k++) if (land[k] == 0) out[k] = sea[k];
        return out;
    }

    private static double smooth(double a, double b, double x) {
        double t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    // ---------------------------------------------------------------- how far a stream lasts

    /** Distance (km) of a sea cell's middle to the nearest land, 0 on land, at most {@code max}. */
    private float[] clearance(double max) {
        int[] off = new int[w * h];   // columns to the nearest land of the row
        for (int r = 0; r < h; r++) {
            for (int dir = -1; dir <= 1; dir += 2) {
                int d = w;
                for (int i = 0; i < 2 * w; i++) {
                    int k = r * w + Math.floorMod(dir * i, w);
                    d = land[k] == 1 ? 0 : Math.min(w, d + 1);
                    if (i >= w) off[k] = dir < 0 ? d : Math.min(off[k], d);
                }
            }
        }
        float[] out = new float[w * h];
        int ry = (int) Math.ceil(max / dy);
        IntStream.range(0, h).parallel().forEach(r -> {
            if (Math.abs(lat[r]) < FROM_LAT - 1) return;
            for (int c = 0; c < w; c++) {
                if (land[r * w + c] == 1) continue;
                double best = max * max;
                for (int k = -ry; k <= ry; k++) {
                    double y = Math.max(0, Math.abs(k) - 0.5) * dy;
                    int n = off[Math.max(0, Math.min(h - 1, r + k)) * w + c];
                    if (n >= w) continue;
                    double x = Math.max(0, n - 0.5) * dx[r];
                    best = Math.min(best, x * x + y * y);
                }
                out[r * w + c] = (float) Math.sqrt(best);
            }
        });
        return out;
    }

    private float[] reach() {
        float[] clear = clearance(2 * HALF_WIDTHS[HALF_WIDTHS.length - 1]);
        float[][] part = new float[2 * HALF_WIDTHS.length][];
        IntStream.range(0, part.length).parallel().forEach(i -> part[i] = reach(clear, HALF_WIDTHS[i / 2], i % 2 == 0));
        float[] out = new float[w * h];
        for (float[] p : part) for (int k = 0; k < out.length; k++) out[k] += p[k] / HALF_WIDTHS.length;
        return out;
    }

    /** One hemisphere's lengths for openings of at least twice {@code half} km. */
    private float[] reach(float[] clear, double half, boolean north) {
        float[] out = new float[w * h];
        int first = firstRow(clear, 2 * half, north), step = north ? 1 : -1, near = rowOf(FROM_LAT, north);
        Sets sets = new Sets();
        int[] above = new int[w], here = new int[w];
        Arrays.fill(above, -1);
        for (int r = first; r != near + step; r += step) {
            sets.row(clear, r, half, above, here);
            int[] cells = new int[sets.n];
            for (int c = 0; c < w; c++) if (here[c] >= 0) cells[here[c] = sets.root(here[c])]++;
            for (int c = 0; c < w; c++) if (here[c] >= 0) out[r * w + c] = (float) (sets.area[here[c]] / (cells[here[c]] * dx[r]));
            for (int s = 0; s < cells.length; s++) sets.area[s] += cells[s] * dx[r] * dy;
            int[] x = above;
            above = here;
            here = x;
        }
        // the cells along the shores, too near land to count themselves: the length of the open sea beside them
        int top = Math.min(first, near), end = Math.max(first, near);
        for (int ring = (int) Math.ceil(4 * half / dy); ring > 0; ring--) {
            float[] from = Arrays.copyOfRange(out, top * w, (end + 1) * w);
            for (int r = top; r <= end; r++)
                for (int c = 0; c < w; c++) {
                    int k = r * w + c;
                    if (land[k] == 1 || out[k] > 0) continue;
                    float m = 0;
                    for (int y = Math.max(top, r - 1); y <= Math.min(end, r + 1); y++)
                        for (int x = -1; x <= 1; x++) m = Math.max(m, from[(y - top) * w + Math.floorMod(c + x, w)]);
                    out[k] = m;
                }
        }
        return out;
    }

    /** The row next to a latitude on its pole side. */
    private int rowOf(double degrees, boolean north) {
        int r = h / 2, step = north ? -1 : 1;
        while (Math.abs(lat[r]) < degrees) r += step;
        return r;
    }

    /**
     * The row nearest to the pole that a stream can reach: the last one before sea at least {@code clearKm} from land
     * and poleward of {@link #LANE_LAT} holds a way round the globe, the pole's row where it never does.
     */
    private int firstRow(float[] clear, double clearKm, boolean north) {
        int step = north ? -1 : 1, end = north ? 0 : h - 1;
        Sets sets = new Sets();
        int[] below = new int[w], here = new int[w];
        Arrays.fill(below, -1);
        for (int r = rowOf(LANE_LAT, north); r != end; r += step) {
            sets.row(clear, r, clearKm, below, here);
            if (sets.closed) return r - step;
            int[] x = below;
            below = here;
            here = x;
        }
        return end;
    }

    /**
     * Seas joined row by row: stretches of sea wide enough, each in one set with those of the row before that touch it.
     * Every stretch knows how many turns round the globe lie between its set's root and itself; a stretch that meets its
     * own set with another count has closed a way round.
     */
    private final class Sets {
        int[] parent = new int[256], turns = new int[256];
        double[] area = new double[256];
        int n;
        boolean closed;

        private int add() {
            if (n == parent.length) {
                parent = Arrays.copyOf(parent, 2 * n);
                turns = Arrays.copyOf(turns, 2 * n);
                area = Arrays.copyOf(area, 2 * n);
            }
            parent[n] = n;
            return n++;
        }

        int root(int a) {
            while (parent[a] != a) a = parent[a];
            return a;
        }

        private int turnsOf(int a) {
            int t = 0;
            while (parent[a] != a) {
                t += turns[a];
                a = parent[a];
            }
            return t;
        }

        /** b's stretch, {@code shift} turns further east as a sees it, touches a's. */
        private void join(int a, int b, int shift) {
            int ra = root(a), rb = root(b), d = turnsOf(a) + shift - turnsOf(b);
            if (ra == rb) {
                closed |= d != 0;
                return;
            }
            parent[rb] = ra;
            turns[rb] = d;
            area[ra] += area[rb];
        }

        /** Stretches of row r with at least {@code least} km to land, into {@code here} (-1 none), joined to {@code last}'s. */
        void row(float[] clear, int r, double least, int[] last, int[] here) {
            Arrays.fill(here, -1);
            int first = 0;
            while (first < w && clear[r * w + first] >= least) first++;
            boolean all = first == w;   // the whole row: a way round by itself
            closed |= all;
            int[] turn = new int[w];   // a stretch across the seam: its cells beyond column 0 lie one turn on
            for (int i = 0, id = -1; i < w; i++) {
                int c = (first + i) % w;
                if (clear[r * w + c] < least) {
                    id = -1;
                    continue;
                }
                if (id < 0) id = add();
                here[c] = id;
                turn[c] = c < first ? 1 : 0;
            }
            for (int c = 0; c < w; c++) {
                if (here[c] < 0) continue;
                for (int x = -1; x <= 1; x++) {
                    int q = Math.floorMod(c + x, w);
                    if (last[q] < 0) continue;
                    // where the two cells lie in their stretches' own count of turns
                    int own = turn[c] + (c + x < 0 ? -1 : c + x >= w ? 1 : 0);
                    join(here[c], last[q], own - lastTurn[q]);
                }
            }
            System.arraycopy(turn, 0, lastTurn, 0, w);
        }

        private final int[] lastTurn = new int[w];
    }

    // ---------------------------------------------------------------- the stream

    /** Warmth (K) over the place's own temperature of the water that arrives, before it has mixed. */
    private float[] stream(float[] t, float[] reach) {
        float[] out = new float[w * h];
        IntStream.range(0, 2).parallel().forEach(side -> {
            boolean north = side == 0;
            int step = north ? -1 : 1, end = north ? -1 : h;
            for (int r = rowOf(FROM_LAT, north); r != end; r += step) {
                int from = (r - step) * w, at = r * w;
                int shift = (int) Math.rint(Math.min(dy / dx[r], w / 8.0));
                double along = Math.hypot(dy, shift * dx[r]);
                for (int c = 0; c < w; c++) {
                    if (land[at + c] == 1) continue;
                    int q = from + Math.floorMod(c - shift, w);
                    if (land[q] == 1) continue;
                    double more = Math.min(t[q] + out[q], WARMEST) - t[at + c];
                    if (more > 0) out[at + c] = (float) (more * Math.exp(-along / Math.max(30, reach[at + c])));
                }
                for (int i = 1; i < 2 * w; i++) {   // on to the east along the row: two turns, for a sea across the seam
                    int k = at + i % w, q = at + (i - 1) % w;
                    if (land[k] == 1 || land[q] == 1) continue;
                    double more = Math.min(t[q] + out[q], WARMEST) - t[k];
                    if (more > out[k]) out[k] = (float) Math.max(out[k], more * Math.exp(-dx[r] / Math.max(30, reach[k])));
                }
            }
        });
        return out;
    }

    /** The stream mixed with the sea around it over about {@link #MIX_KM}. */
    private float[] settled(float[] d) {
        float[] sea = new float[w * h];
        for (int k = 0; k < sea.length; k++) sea[k] = land[k] == 1 ? 0 : 1;
        float[] a = mixed(d), b = mixed(sea), out = new float[w * h];
        for (int k = 0; k < out.length; k++) if (land[k] == 0) out[k] = a[k] / Math.max(1e-3f, b[k]);
        return out;
    }

    /** Mean of a box in true distance, twice. */
    private float[] mixed(float[] f) {
        int ry = Math.max(1, (int) Math.rint(MIX_KM / 2.4 / dy));
        for (int pass = 0; pass < 2; pass++) {
            float[] in = f, mid = new float[w * h], out = new float[w * h];
            IntStream.range(0, h).parallel().forEach(r -> {
                int rx = (int) Math.max(1, Math.min(w / 8, Math.rint(MIX_KM / 2.4 / Math.max(dx[r], 0.05 * dx[h / 2]))));
                double sum = 0;
                for (int c = -rx; c <= rx; c++) sum += in[r * w + Math.floorMod(c, w)];
                for (int c = 0; c < w; c++) {
                    mid[r * w + c] = (float) (sum / (2 * rx + 1));
                    sum += in[r * w + (c + rx + 1) % w] - in[r * w + Math.floorMod(c - rx, w)];
                }
            });
            IntStream.range(0, h).parallel().forEach(r -> {
                for (int y = -ry; y <= ry; y++) {
                    int q = Math.max(0, Math.min(h - 1, r + y)) * w;
                    for (int c = 0; c < w; c++) out[r * w + c] += mid[q + c] / (2 * ry + 1);
                }
            });
            f = out;
        }
        return f;
    }

    /** Over land the warmth of the sea that lies to the west, fading inland; the sea keeps its own. */
    private float[] overLand(float[] d) {
        float[] in = new float[w * h];
        for (int r = 0; r < h; r++) {
            double fade = Math.exp(-dx[r] / LAND_KM), v = 0;
            for (int i = 0; i < 3 * w; i++) {
                int k = r * w + i % w;
                v = land[k] == 1 ? v * fade : d[k];
                in[k] = (float) v;
            }
        }
        PlanetMap.blur(in, w, h, 2, 5);
        for (int k = 0; k < in.length; k++) if (land[k] == 0) in[k] = d[k];
        return in;
    }
}
