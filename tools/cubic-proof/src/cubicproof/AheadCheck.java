package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.TilesAhead;

import java.util.*;

/**
 * -Dtd.check=ahead: the choice of tiles ahead of a player, played through without the game: a tile takes a while, now and then one takes
 * long; how long would he have stood before land that is not there, with and without asking ahead? And what is made for nothing?
 */
final class AheadCheck {
    static void main(String[] a) throws Exception {
        int wrong = 0;
        // each kind of traveller: straight, and with turns; tile times as measured on this machine, and a long one behind each region's edge
        for (double[] v : new double[][]{{4.3, 12}, {14, 12}, {33, 5}, {33, 12}, {33, 32}, {78, 5}}) for (int turns = 0; turns < 2; turns++) for (double tile : new double[]{0.3, 1.0}) for (double big : new double[]{10, 50}) {
            double[] without = play(v[0], (int) v[1], turns == 1, 0, tile, big), with = play(v[0], (int) v[1], turns == 1, TilesAhead.TILES, tile, big), more = play(v[0], (int) v[1], turns == 1, 8, tile, big);
            System.out.printf("[ahead] %.0f m/s, view distance %.0f, %s, a tile %.1f s and one in 900 tiles' region edge %.0f s: seconds of 600 with land missing %.0f without, %.0f with 2 tiles ahead, %.0f with 8; tiles made for nothing %.0f of %.0f, with 8 %.0f of %.0f%n",
                    v[0], v[1], turns == 1 ? "turning every 20 s" : "straight on", tile, big, without[0], with[0], more[0], with[2], with[1], more[2], more[1]);
            if (with[0] > without[0] + 0.5) wrong++;
        }
        // standing still, or on a course that is not steady yet, asks for nothing; a tile on the way is found, one behind is not
        if (TilesAhead.next(new TilesAhead.Way(0, 0, 0.2, 0.2, 0, 0, 0, 9_000_000_000L), 224, 256, 512, 44, t -> false) != TilesAhead.NONE) wrong++;
        if (TilesAhead.next(new TilesAhead.Way(128, 128, 30, 0, 1, 0, 0, 4_900_000_000L), 224, 256, 512, 44, t -> false) != TilesAhead.NONE) wrong++;
        TilesAhead.Way east = new TilesAhead.Way(128, 128, 30, 0, 1, 0, 0, 5_100_000_000L);
        if ((int) (TilesAhead.next(east, 224, 256, 512, 44, q -> (int) (q >> 32) < 3) >> 32) != 3) wrong++;
        // 128 + 224 + 512 m: the tile that begins at 768 m is the last one, whatever else is missing
        if (TilesAhead.next(east, 224, 256, 512, 44, q -> (int) (q >> 32) < 4) != TilesAhead.NONE) wrong++;
        if (!TilesAhead.still(east, 768, 0, 224, 256, 512) || TilesAhead.still(east, -1_024, 0, 224, 256, 512) || TilesAhead.still(east, 768, 1_024, 224, 256, 512)) wrong++;
        // a turn by 20 degrees keeps the course, one by 40 begins a new one
        for (int turn : new int[]{20, 40}) {
            TilesAhead.Way w = TilesAhead.Way.at(0, 0, 0);
            double x = 0, z = 0;
            for (int n = 1; n <= 80; n++) {
                double angle = n <= 40 ? 0 : Math.toRadians(turn);
                w = w.to(x += 7.5 * Math.cos(angle), z += 7.5 * Math.sin(angle), n * 250_000_000L);
            }
            boolean kept = w.at() - w.since() > 15_000_000_000L;
            if (kept != (turn == 20)) wrong++;
        }
        System.out.println("[ahead] RESULT " + (wrong == 0 ? "pass" : "FAIL " + wrong));
    }

    /** Ten minutes: seconds in which a tile within reach was missing, tiles made, tiles that were never within reach. */
    private static double[] play(double speed, int view, boolean turns, int ahead, double tile, double big) throws Exception {
        int reach = (view + 9) * 16;
        double x = 100_000, z = 50_000, angle = 0.3, missing = 0, dt = 0.25;
        Set<Long> there = new HashSet<>(), used = new HashSet<>(), regions = new HashSet<>();
        Random r = new Random(7);
        long making = Long.MIN_VALUE;
        boolean forGame = false;
        double left = 0;
        // he starts where all is made
        for (int i = (int) (x - reach) >> 8; i <= (int) (x + reach) >> 8; i++) for (int j = (int) (z - reach) >> 8; j <= (int) (z + reach) >> 8; j++) {
            there.add((long) i << 32 | j & 0xffffffffL);
            regions.add((long) (i / 30) << 32 | j / 30);
        }
        TilesAhead.Way way = TilesAhead.Way.at(x, z, 0);
        for (int n = 0; n < 2_400; n++) {
            if (turns && n % 80 == 79) angle += (r.nextDouble() - 0.5) * 4;
            double vx = Math.cos(angle) * speed, vz = Math.sin(angle) * speed;
            x += vx * dt;
            z += vz * dt;
            way = way.to(x, z, (n + 1) * 250_000_000L);
            // what the game needs now, nearest first
            long need = Long.MIN_VALUE;
            double best = 1e18;
            for (int i = (int) (x - reach) >> 8; i <= (int) (x + reach) >> 8; i++) for (int j = (int) (z - reach) >> 8; j <= (int) (z + reach) >> 8; j++) {
                double dx = Math.max(0, Math.max(i * 256 - x, x - i * 256 - 256)), dz = Math.max(0, Math.max(j * 256 - z, z - j * 256 - 256)), d = dx * dx + dz * dz;
                if (d > (double) reach * reach) continue;
                long q = (long) i << 32 | j & 0xffffffffL;
                used.add(q);
                if (!there.contains(q) && d < best) {
                    best = d;
                    need = q;
                }
            }
            if (need != Long.MIN_VALUE) missing += dt;
            for (double time = dt; time > 0; ) {
                if (making == Long.MIN_VALUE) {
                    forGame = need != Long.MIN_VALUE && !there.contains(need);
                    making = forGame ? need : ahead > 0 ? TilesAhead.next(way, reach, 256, 256 * ahead, 44, there::contains) : Long.MIN_VALUE;
                    if (making == Long.MIN_VALUE) break;
                    left = tile + (regions.add((making >> 32) / 30 << 32 | (int) making / 30) ? big : 0);
                }
                double step = Math.min(time, left);
                left -= step;
                time -= step;
                if (left <= 0) {
                    there.add(making);
                    making = Long.MIN_VALUE;
                }
            }
        }
        int idle = 0;
        for (long q : there) if (!used.contains(q)) idle++;
        return new double[]{missing, there.size(), idle};
    }
}
