package com.github.xandergos.terraindiffusionmc.village;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;

/**
 * Whether every bridge leads from one way to another. On the blocks as they are drawn somebody has to come from a street, a
 * road or a path onto the deck, over it, and off it onto another one; and a road that reaches the edge of a terrain tile has
 * to go on in the next one, which lays its part by itself.
 */
final class BridgeEnds {
    /** No bridge may be longer than this. */
    static final int MOST = 130;
    int bridges, open, edges, cut, wet, decks, deep, amiss, longest;
    String where = "", lost = "";
    private final Set<Long> seen = new HashSet<>(), drawn = new HashSet<>(), asked = new HashSet<>();
    private final Map<Long, List<SettlementIndex.Placed>> near = new HashMap<>();
    private final GrowthCheck.Ground g = new GrowthCheck.Ground(false) {
        @Override
        int[] land(int x, int z) {
            int T = Terrain.size();
            Terrain t = Terrain.tile(Math.floorDiv(x, T) * T, Math.floorDiv(z, T) * T);
            int c = t.i(x, z);
            return new int[]{t.g[c], t.wy[c]};
        }
    };

    /** What a column is used for, by the place that has it or else by the roads. */
    byte kind(int x, int z) {
        for (SettlementIndex.Placed p : near.computeIfAbsent(BlockPos.asLong(x >> 4, 0, z >> 4), k -> SettlementPlacer.near((x & ~15) + 8, (z & ~15) + 8, 12))) {
            SettlementPlan plan = SettlementPlanner.plan(p.s());
            byte k = plan.rejected ? Layout.NONE : plan.kindAt(x - p.shiftX(), z);
            if (k != Layout.NONE) return k;
        }
        int T = Terrain.size(), tx = Math.floorDiv(x, T) * T, tz = Math.floorDiv(z, T) * T;
        RoadTile r = RoadTile.tile(tx, tz);
        return r.kind == null ? Layout.NONE : r.kind[(z - tz) * T + x - tx];
    }

    private static boolean way(byte k) {
        return Layout.walk(k) && k != Layout.BRIDGE && k != Layout.JETTY;
    }

    /** The bridges in a rectangle of columns, each as far as it goes. */
    void look(int x0, int z0, int x1, int z1) {
        for (int z = z0; z < z1; z++)
            for (int x = x0; x < x1; x++) if (!seen.contains(BlockPos.asLong(x, 0, z)) && kind(x, z) == Layout.BRIDGE) bridge(x, z);
    }

    /** The bridges of the roads in a terrain tile. */
    void look(int tx, int tz) {
        int T = Terrain.size();
        byte[] k = RoadTile.tile(tx, tz).kind;
        if (k == null) return;
        for (int i = 0; i < T * T; i++) if (k[i] == Layout.BRIDGE && !seen.contains(BlockPos.asLong(tx + i % T, 0, tz + i / T)) && kind(tx + i % T, tz + i / T) == Layout.BRIDGE) bridge(tx + i % T, tz + i / T);
    }

    /** The terrain tiles that the roads between places cross, up to {@code R} blocks from the middle of the world. */
    static Set<Long> tiles(int R) {
        int T = Terrain.size();
        Set<Long> out = new java.util.TreeSet<>();
        for (RoadNetwork.PlacedLink k : RoadNetwork.linksIn(-R, -R, R, R, 0)) {
            double[] x = k.l().xs, z = k.l().zs;
            for (int i = 0; i + 1 < x.length; i++)
                for (double u = 0; u <= 1; u += 0.05) {
                    int tx = Math.floorDiv((int) (x[i] + u * (x[i + 1] - x[i]) + k.shiftX()), T) * T, tz = Math.floorDiv((int) (z[i] + u * (z[i + 1] - z[i])), T) * T;
                    if (Math.abs(tx) < R && Math.abs(tz) < R) out.add(BlockPos.asLong(tx, 0, tz));
                }
        }
        return out;
    }

    /** The open country in five climates: every road at every edge, every bridge. */
    public static void main(String[] args) throws Exception {
        GrowthCheck.prepare(args[0]);
        int R = args.length > 1 ? Integer.parseInt(args[1]) : 4000;
        boolean fine = true;
        for (int air : new int[]{1, 2, 3, 4, 6}) {
            GrowthCheck.country(air);
            BridgeEnds b = new BridgeEnds();
            for (long c : tiles(R)) {
                b.edges(BlockPos.getX(c), BlockPos.getZ(c));
                b.look(BlockPos.getX(c), BlockPos.getZ(c));
            }
            System.out.print("climate " + air + ", " + b.asked.size() + " tiles: ");
            fine &= b.report();
        }
        System.out.println((GrowthCheck.warned == 0 ? "PASS " : "FAIL ") + "warnings in the log: " + GrowthCheck.warned);
        System.exit(fine && GrowthCheck.warned == 0 ? 0 : 1);
    }

    private void bridge(int px, int pz) {
        Set<Long> deck = new HashSet<>(), ends = new HashSet<>();
        ArrayDeque<int[]> next = new ArrayDeque<>();
        next.add(new int[]{px, pz});
        boolean water = false;
        while (!next.isEmpty()) {
            int[] q = next.poll();
            long c = BlockPos.asLong(q[0], 0, q[1]);
            if (deck.contains(c)) continue;
            byte k = kind(q[0], q[1]);
            if (k != Layout.BRIDGE) {
                if (way(k)) ends.add(c);
                continue;
            }
            deck.add(c);
            seen.add(c);
            water |= g.waterSurface(q[0], q[1]) != Integer.MIN_VALUE;
            for (int i = 0; i < 9; i++) if (i != 4) next.add(new int[]{q[0] + i % 3 - 1, q[1] + i / 3 - 1});
        }
        if (!water) return;
        bridges++;
        for (long c : deck) for (int i = 0; i < 9; i++) draw(BlockPos.getX(c) + 6 * (i % 3 - 1) >> 4, BlockPos.getZ(c) + 6 * (i / 3 - 1) >> 4);
        // somebody comes onto it from every way beside it; then how far one gets over the deck
        int x0 = Integer.MAX_VALUE, z0 = x0, x1 = Integer.MIN_VALUE, z1 = x1;
        for (long c : deck) {
            x0 = Math.min(x0, BlockPos.getX(c));
            x1 = Math.max(x1, BlockPos.getX(c));
            z0 = Math.min(z0, BlockPos.getZ(c));
            z1 = Math.max(z1, BlockPos.getZ(c));
        }
        double length = Math.hypot(x1 - x0, z1 - z0);
        longest = Math.max(longest, (int) length);
        Set<Long> on = new HashSet<>(), left = new HashSet<>(ends);
        while (!left.isEmpty()) {
            long at = left.iterator().next();
            left.remove(at);
            List<Long> met = new ArrayList<>();
            ArrayDeque<int[]> walk = new ArrayDeque<>();
            for (int y : stands(BlockPos.getX(at), BlockPos.getZ(at))) walk.add(new int[]{BlockPos.getX(at), y, BlockPos.getZ(at)});
            while (!walk.isEmpty()) {
                int[] q = walk.poll();
                if (!on.add(BlockPos.asLong(q[0], q[1], q[2]))) continue;
                long c = BlockPos.asLong(q[0], 0, q[2]);
                if (ends.contains(c)) {
                    met.add(c);
                    left.remove(c);
                }
                for (int i = 1; i < 9; i += 2) {
                    int x = q[0] + i % 3 - 1, z = q[2] + i / 3 - 1, y = GrowthCheck.feet(g, x, q[1], z);
                    if (y != Integer.MIN_VALUE && (deck.contains(BlockPos.asLong(x, 0, z)) || ends.contains(BlockPos.asLong(x, 0, z)))) walk.add(new int[]{x, y, z});
                }
            }
            if (over(met, deck, 0.6 * length)) return;   // from one way over the water to another
        }
        open++;
        if (Boolean.getBoolean("show")) show(deck, ends);
        if (where.length() < 900) where += String.format(Locale.ROOT, " %d %d, %d columns, %d columns of ways beside it;", px, pz, deck.size(), ends.size());
    }

    /** Whether two of the columns lie on either side of water under the deck, most of its length apart. */
    private boolean over(List<Long> met, Set<Long> deck, double far) {
        int by = Math.max(1, met.size() / 300);
        for (int i = 0; i < met.size(); i += by)
            for (int j = 0; j < i; j += by) {
                int x = BlockPos.getX(met.get(i)), z = BlockPos.getZ(met.get(i)), dx = BlockPos.getX(met.get(j)) - x, dz = BlockPos.getZ(met.get(j)) - z, n = Math.max(Math.abs(dx), Math.abs(dz));
                if (Math.hypot(dx, dz) < far) continue;
                for (int k = 1; k < n; k++) {
                    int px = x + Math.round((float) dx * k / n), pz = z + Math.round((float) dz * k / n);
                    if (deck.contains(BlockPos.asLong(px, 0, pz)) && g.waterSurface(px, pz) != Integer.MIN_VALUE) return true;
                }
            }
        return false;
    }

    /** Where one stands on a bridge with an open end, as heights: b on the deck, . elsewhere. */
    private void show(Set<Long> deck, Set<Long> ends) {
        int x0 = Integer.MAX_VALUE, z0 = x0, x1 = Integer.MIN_VALUE, z1 = x1;
        for (long c : deck) {
            x0 = Math.min(x0, BlockPos.getX(c) - 4);
            x1 = Math.max(x1, BlockPos.getX(c) + 4);
            z0 = Math.min(z0, BlockPos.getZ(c) - 4);
            z1 = Math.max(z1, BlockPos.getZ(c) + 4);
        }
        System.out.println("bridge from " + x0 + " " + z0);
        for (int z = z0; z <= Math.min(z1, z0 + 60); z++) {
            StringBuilder o = new StringBuilder();
            for (int x = x0; x <= Math.min(x1, x0 + 60); x++) {
                long c = BlockPos.asLong(x, 0, z);
                List<Integer> y = stands(x, z);
                o.append(deck.contains(c) ? 'b' : ends.contains(c) ? 'e' : g.waterSurface(x, z) != Integer.MIN_VALUE ? '~' : ' ').append(y.isEmpty() ? "## " : String.format("%02d ", Math.floorMod(y.get(0), 100)));
            }
            System.out.println("| " + o);
        }
    }

    private void draw(int cx, int cz) {
        if (!drawn.add(BlockPos.asLong(cx, 0, cz))) return;
        g.chunkX = cx;
        g.chunkZ = cz;
        SettlementPlacer.placeChunk(g, cx, cz);
    }

    /** Where somebody can stand in a column, the highest place first: a road may lie deep in a cutting or high on a bank. */
    private List<Integer> stands(int x, int z) {
        List<Integer> out = new ArrayList<>();
        int s = Math.max(g.surface(x, z), g.waterSurface(x, z));
        for (int y = s + 48; y > s - 24; y--) if (g.get(x, y - 1, z).blocksMotion() && GrowthCheck.open(g.get(x, y, z)) && GrowthCheck.open(g.get(x, y + 1, z))) out.add(y);
        return out;
    }

    /** Whether the roads of a tile go on behind its edges. */
    void edges(int tx, int tz) {
        int T = Terrain.size();
        if (!asked.add(BlockPos.asLong(tx, 0, tz))) return;
        for (RoadTile.Way w : RoadTile.tile(tx, tz).ways) {
            // the low decks of a road that found no other way: over what they lead
            for (int i = 0; w.r.deck != null && i < w.r.n; i++) {
                if (w.r.deck[i] == Terrain.DRY) continue;
                int x = (int) Math.floor(w.r.x[i]), z = (int) Math.floor(w.r.z[i]);
                decks++;
                if (w.r.deck[i] - g.surface(x, z) > 4) deep++;
                byte k = kind(x, z);
                if (k == Layout.NONE || Layout.walk(k)) continue;
                amiss++;
                if (lost.length() < 900) lost += " a deck in the way at " + x + " " + z + ";";
            }
            for (RoadTile.End e : Arrays.asList(w.in, w.out)) {
                if (e == null || e.edge < 0) continue;
                edges++;
                int x = (int) Math.floor(e.x) + (e.edge == 0 ? -1 : e.edge == 1 ? 1 : 0), z = (int) Math.floor(e.z) + (e.edge == 2 ? -1 : e.edge == 3 ? 1 : 0);
                RoadTile r = RoadTile.tile(Math.floorDiv(x, T) * T, Math.floorDiv(z, T) * T);
                if (r.kind != null && r.kind[(z - r.z0) * T + x - r.x0] != Layout.NONE) continue;
                cut++;
                if (e.wet > 0) wet++;
                if (lost.length() < 900) lost += String.format(Locale.ROOT, " %d %d class %d%s %s;", x, z, w.cls(), e.wet > 0 ? " on a bridge" : "", r.notes);
            }
        }
    }

    /** One line for a report; true where nothing is wrong. */
    boolean report() {
        System.out.println((open == 0 && cut == 0 && amiss == 0 && longest <= MOST ? "PASS " : "FAIL ") + open + " of " + bridges + " bridges have an open end" + where + ", the longest is " + longest + " blocks," + " " + cut + " of " + edges + " roads stop at the edge of a terrain tile, " + wet
                + " of them on a bridge; low decks: " + decks + " blocks, " + deep + " of them over more than four blocks of water, " + amiss + " in a plot" + lost);
        return open == 0 && cut == 0 && amiss == 0 && longest <= MOST;
    }
}
