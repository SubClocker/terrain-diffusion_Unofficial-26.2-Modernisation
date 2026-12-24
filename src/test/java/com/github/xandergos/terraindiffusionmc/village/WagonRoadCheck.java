package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Self-checking test of the main roads between settlements (run its main with a game folder that holds the terrain models,
 * only their settings are read, and with the number of tiles for each climate, 24 if left out): made-up hills and rivers in
 * five climates. A wagon three blocks wide and eight long has to pass: no climb of more than one in six over eight blocks, no
 * step of more than half a block, no bend with less than eight blocks of radius (five in a hairpin on a slope), nothing solid within half a
 * block of the paving on either side, and four blocks of free height above the middle. What breaks a rule is counted and named.
 */
public final class WagonRoadCheck {
    /** From the edge of the paving to the middle of a block that must be free, and the free height. */
    private static final double SIDE = 0.95, HIGH = 4;
    private static final Map<String, Integer> beside = new TreeMap<>(), over = new TreeMap<>();
    private static final Map<String, String> first = new TreeMap<>();
    private static long samples, steep, lips, tight, hairpins, narrow, low, bridges;
    private static double blocks;

    private static void note(String rule, double x, double y, double z) {
        first.merge(rule, String.format(Locale.ROOT, "%.0f %.0f %.0f", x, y, z), (a, b) -> a.length() > 160 ? a : a + "; " + b);
    }

    /** What lies near a sample that may be the reason. */
    private static String why(Route r, int i) {
        String q = i < 20 ? " near the start" : i > r.n - 21 ? " near the end" : "";
        for (Route.Span b : r.spans) if (i > b.i0() - 20 && i < b.i1() + 20) return " by a bridge" + q;
        return q;
    }

    private static boolean solid(BlockState s) {
        return !s.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
    }

    /** Whether a sample lies on a bridge: it has railings of its own, and its deck is as wide as the road. */
    private static void way(GrowthCheck.Ground g, RoadTile.Way w, int x0, int z0, int T) {
        Route r = w.r;
        for (int i = 4; i < r.n - 4; i++) {
            if (r.x[i] < x0 + 18 || r.z[i] < z0 + 18 || r.x[i] > x0 + T - 18 || r.z[i] > z0 + T - 18) continue;
            samples++;
            blocks += r.s[i] - r.s[i - 1];
            boolean deck = r.spanAt(i) != null;
            if (deck) bridges++;
            int e = i;
            while (e < r.n - 1 && r.s[e] - r.s[i] < 8) e++;
            double len = r.s[e] - r.s[i];
            double y0 = GrowthCheck.top(g, r.x[i], r.y[i] + 1, r.z[i]), y1 = GrowthCheck.top(g, r.x[e], r.y[e] + 1, r.z[e]);
            if (len >= 7.5 && Math.abs(y1 - y0) > len / 6 + 0.5) {
                if (steep++ % 7 == 0) {
                    StringBuilder q = new StringBuilder("     climb at " + (int) r.x[i] + " " + (int) r.z[i] + ", level/floor:");
                    for (int k = Math.max(0, i - 6); k < Math.min(r.n, i + 14); k++) q.append(String.format(Locale.ROOT, " %.2f/%.1f%s", r.y[k], GrowthCheck.top(g, r.x[k], r.y[k] + 1, r.z[k]), r.spanAt(k) != null ? "b" : ""));
                    System.out.println(q);
                }
                note("steep" + why(r, i), r.x[i], y0, r.z[i]);
            }
            double turn = Math.abs(Math.IEEEremainder(r.heading(Math.min(r.n - 3, e)) - r.heading(i), 2 * Math.PI));
            double rise = Math.abs(Terrain.tile(x0, z0).ground((int) r.x[e], (int) r.z[e]) - Terrain.tile(x0, z0).ground((int) r.x[i], (int) r.z[i])) / Math.max(1, len);
            boolean hairpin = rise > 1 / 12.0 && len / turn >= 5;
            if (len >= 7.5 && turn > 0.3 && len / turn < 8 && hairpin) hairpins++;
            else if (len >= 7.5 && turn > 0.3 && len / turn < 8) {
                if (tight++ % 9 == 0) {
                    StringBuilder q = new StringBuilder(String.format(Locale.ROOT, "     bend of %.1f at %d %d, ground:", len / turn, (int) r.x[i], (int) r.z[i]));
                    for (int k = Math.max(0, i - 12); k < Math.min(r.n, i + 24); k += 3) q.append(String.format(Locale.ROOT, " %.0f,%.0f:%d", r.x[k] - r.x[i], r.z[k] - r.z[i], Terrain.tile(x0, z0).ground((int) r.x[k], (int) r.z[k])));
                    System.out.println(q);
                }
                note("bend" + why(r, i), r.x[i], y0, r.z[i]);
            }
            double h = r.heading(i);
            boolean lip = false, wall = false, roof = false;
            for (int o = -1; o <= 1 && !lip; o++) {
                double lx = r.x[i] - Math.sin(h) * o, lz = r.z[i] + Math.cos(h) * o, was = GrowthCheck.top(g, lx, r.y[i] + 1, lz);
                for (double d = 0.25; d <= 1.01 && !lip; d += 0.25) {
                    double px = r.x[i] + Math.cos(h) * d - Math.sin(h) * o, pz = r.z[i] + Math.sin(h) * d + Math.cos(h) * o, now = GrowthCheck.top(g, px, r.y[i] + 1, pz);
                    if (Math.abs(now - was) > 0.6) {
                        double c = GrowthCheck.top(g, lx, r.y[i] + 1, pz), k = GrowthCheck.top(g, px, r.y[i] + 1, lz);
                        lip = Math.floor(px) == Math.floor(lx) || Math.floor(pz) == Math.floor(lz) || !(Math.abs(was - c) < 0.6 && Math.abs(c - now) < 0.6 || Math.abs(was - k) < 0.6 && Math.abs(k - now) < 0.6);
                        if (lip) note("step " + GrowthCheck.name(g, lx, was, lz) + " to " + GrowthCheck.name(g, px, now, pz), px, now, pz);
                    }
                    lx = px;
                    lz = pz;
                    was = now;
                }
            }
            if (lip) lips++;
            if (deck || Double.isNaN(y0)) continue;
            int foot = (int) Math.ceil(y0 - 0.01);
            double side = r.p.half + SIDE;
            for (int z = (int) Math.floor(r.z[i] - 6); z <= r.z[i] + 6; z++)
                for (int x = (int) Math.floor(r.x[i] - 6); x <= r.x[i] + 6; x++) {
                    double dx = x + 0.5 - r.x[i], dz = z + 0.5 - r.z[i], off = Math.abs(dz * Math.cos(h) - dx * Math.sin(h));
                    if (Math.abs(dx * Math.cos(h) + dz * Math.sin(h)) > 0.7 || off > side) continue;
                    for (int y = foot + 1; y < foot + HIGH; y++) {
                        BlockState s = g.get(x, y, z);
                        if (!solid(s)) continue;
                        boolean up = y >= foot + 3;
                        String n = BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
                        if (up && off > 1.6) break;
                        if (up ? !roof : !wall) {
                            (up ? over : beside).merge(n, 1, Integer::sum);
                            note((up ? "over " : "beside ") + n, x, y, z);
                        }
                        if (up) roof = true;
                        else wall = true;
                        break;
                    }
                }
            if (wall) narrow++;
            if (roof) low++;
        }
    }

    public static void main(String[] args) throws Exception {
        GrowthCheck.prepare(args[0]);
        int most = args.length > 1 ? Integer.parseInt(args[1]) : 24, broken = 0, T = Terrain.size();
        String fault = "";
        boolean whole = true;
        for (int air : args.length > 2 ? new int[]{Integer.parseInt(args[2])} : new int[]{1, 2, 3, 4, 6}) {
            GrowthCheck.country(air);
            BridgeEnds ends = new BridgeEnds();
            Set<Long> seen = new HashSet<>();
            List<int[]> tiles = new ArrayList<>();
            for (RoadNetwork.PlacedLink k : RoadNetwork.linksIn(-6000, -6000, 6000, 6000, 0)) {
                if (k.l().cls > RoadNetwork.TRUNK) continue;
                // every third tile that the line crosses, so that many roads are seen
                double[] x = k.l().xs, z = k.l().zs;
                for (int i = 0; i + 1 < x.length; i++)
                    for (double u = 0; u < 1; u += 0.1) {
                        int tx = Math.floorDiv((int) (x[i] + u * (x[i + 1] - x[i]) + k.shiftX()), T), tz = Math.floorDiv((int) (z[i] + u * (z[i + 1] - z[i])), T);
                        if (Math.floorMod(tx + tz, 3) == 0 && seen.add(((long) tx << 32) ^ (tz & 0xffffffffL))) tiles.add(new int[]{tx * T, tz * T});
                    }
            }
            tiles.sort(java.util.Comparator.comparingLong(q -> SettlementIndex.mix(5, q[0], q[1])));
            int done = 0;
            for (int[] q : tiles) {
                if (done >= most) break;
                RoadTile tile = RoadTile.tile(q[0], q[1]);
                if (tile.ways.stream().noneMatch(w -> w.cls() <= RoadNetwork.TRUNK)) continue;
                done++;
                GrowthCheck.Ground g = new GrowthCheck.Ground(false);
                for (int cz = q[1] >> 4; cz < q[1] + T >> 4; cz++)
                    for (int cx = q[0] >> 4; cx < q[0] + T >> 4; cx++) {
                        g.chunkX = cx;
                        g.chunkZ = cz;
                        try {
                            SettlementPlacer.placeChunk(g, cx, cz);
                        } catch (Throwable e) {
                            broken++;
                            if (fault.length() < 400) fault += " chunk " + cx + " " + cz + ": " + e;
                        }
                    }
                ends.edges(q[0], q[1]);
                ends.look(q[0], q[1], q[0] + T, q[1] + T);
                for (RoadTile.Way w : tile.ways) if (w.cls() <= RoadNetwork.TRUNK) way(g, w, q[0], q[1], T);
            }
            whole &= ends.report();
            System.out.println("climate " + air + ": " + done + " tiles, " + samples + " places on main roads so far");
        }
        System.out.printf(Locale.ROOT, "%.1f km of main roads, %d on bridges%n", blocks / 1000, bridges);
        System.out.printf(Locale.ROOT, "%d of %d climb more than one in six%n%d have a step of more than half a block%n%d bend with less than eight blocks of radius, besides %d in hairpins on slopes%n%d have something solid less than half a block beside the paving (%.2f to its middle) %s%n%d less than four blocks of height %s%n",
                steep, samples, lips, tight, hairpins, narrow, SIDE, beside, low, over);
        for (var e : first.entrySet()) System.out.println("     " + e.getKey() + ": " + e.getValue());
        boolean ok = broken == 0 && whole && samples > 0 && steep + lips + tight + narrow + low < 0.002 * samples;
        System.out.println((ok ? "PASS " : "FAIL ") + "drawings broken off: " + broken + fault);
        System.exit(ok ? 0 : 1);
    }
}
