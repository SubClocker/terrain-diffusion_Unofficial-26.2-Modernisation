package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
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
class BridgeEnds {
    /** No bridge may be longer than this. */
    static final int MOST = 130;
    int walked, jumps;
    final Map<String, Integer> kinds = new java.util.TreeMap<>();
    final Map<String, String> spots = new HashMap<>();
    int bridges, open, edges, cut, wet, shores, decks, deep, amiss, longest;
    String where = "", lost = "";
    private final Set<Long> seen = new HashSet<>(), drawn = new HashSet<>(), asked = new HashSet<>();
    private final Map<Long, List<SettlementIndex.Placed>> near = new HashMap<>();
    GrowthCheck.Ground g = new GrowthCheck.Ground(false) {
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

    /**
     * A small bridge may lead to a single house: whether a column of its plot lies in line with one of its front doors, three
     * steps before it or less. The last boards may lie in the gate of a yard, so that the first step off them is behind it.
     */
    private boolean doorstep(int x, int z) {
        for (int[] d : fronts(x, z)) {
            int away = (x - d[0]) * d[2] + (z - d[1]) * d[3];
            if (away > -4 && away < 3 && (x - d[0]) * d[3] == (z - d[1]) * d[2]) return true;
        }
        return false;
    }

    /** A yard without a house's door, as a quarry's: whether one can go straight on into it from a column of its plot, four steps over what is drawn there. */
    private boolean yard(int x, int z) {
        int[] in = inward(x, z);
        if (in == null) return false;
        for (int k = 0; k < 5; k++) draw(x + k * in[0] >> 4, z + k * in[1] >> 4);
        for (int y : stands(x, z)) {
            for (int k = 1; k < 5 && y != Integer.MIN_VALUE; k++) y = GrowthCheck.feet(g, x + k * in[0], y, z + k * in[1]);
            if (y != Integer.MIN_VALUE) return true;
        }
        return false;
    }

    /** Which way leads into the yard whose plot a column belongs to; null where that is no yard or has a front door. */
    int[] inward(int x, int z) {
        for (SettlementIndex.Placed p : near.computeIfAbsent(BlockPos.asLong(x >> 4, 0, z >> 4), k -> SettlementPlacer.near((x & ~15) + 8, (z & ~15) + 8, 12))) {
            SettlementPlan plan = SettlementPlanner.plan(p.s());
            int px = x - p.shiftX();
            if (plan.rejected || plan.kindAt(px, z) != Layout.PLOT) continue;
            for (BuildingSite b : plan.buildings) {
                if (px < b.minX() || z < b.minZ() || px >= b.minX() + b.sizeX() || z >= b.minZ() + b.sizeZ()) continue;
                boolean front = false;
                for (int[] d : BuildingCatalogue.doors(b)) front |= d[2] == BuildingCatalogue.DOOR_FRONT;
                return front ? null : new int[]{b.worldX(0, 1) - b.worldX(0, 0), b.worldZ(0, 1) - b.worldZ(0, 0)};
            }
        }
        return null;
    }

    /** The front doors of the houses near a column of their plots: the column outside the door, and which way out of the house leads. */
    List<int[]> fronts(int x, int z) {
        List<int[]> out = new ArrayList<>();
        for (SettlementIndex.Placed p : near.computeIfAbsent(BlockPos.asLong(x >> 4, 0, z >> 4), k -> SettlementPlacer.near((x & ~15) + 8, (z & ~15) + 8, 12))) {
            SettlementPlan plan = SettlementPlanner.plan(p.s());
            int px = x - p.shiftX();
            if (plan.rejected || plan.kindAt(px, z) != Layout.PLOT) continue;
            for (BuildingSite b : plan.buildings) {
                if (Math.abs(b.worldX(b.width() / 2, b.depth() / 2) - px) > 40 || Math.abs(b.worldZ(b.width() / 2, b.depth() / 2) - z) > 40) continue;
                for (int[] d : BuildingCatalogue.doors(b))
                    if (d[2] == BuildingCatalogue.DOOR_FRONT)
                        out.add(new int[]{b.worldX(d[0], d[1] - 1) + p.shiftX(), b.worldZ(d[0], d[1] - 1), b.worldX(d[0], d[1] - 1) - b.worldX(d[0], d[1]), b.worldZ(d[0], d[1] - 1) - b.worldZ(d[0], d[1])});
            }
        }
        return out;
    }

    /**
     * The check against itself: a deck over a brook to a house that stands right behind the water, made up. With the door
     * in line it leads somewhere; it leads nowhere before a blank wall, with the door two blocks beside the deck, and with
     * a fence before the door. The same with a yard that lies open, and with one behind a fence.
     */
    static boolean planted() {
        String wrong = "";
        for (int c = 0; c < 8; c++) {
            // where the door is, by the rows of the deck: 0 the middle one, 1 the last one, 3 two blocks beside it; none; fenced off; a door on the far side
            int door = c == 0 ? 0 : c == 1 ? 1 : c == 2 ? 3 : c == 3 || c > 5 ? 99 : 0, way = c == 5 ? 1 : -1;
            boolean fenced = c == 4 || c == 7, yard = c > 5;
            BridgeEnds b = new BridgeEnds() {
                @Override
                byte kind(int x, int z) {
                    return x < 0 ? Layout.STREET : x < 4 ? Math.abs(z) < 2 ? Layout.BRIDGE : Layout.NONE : x < 20 ? Layout.PLOT : Layout.NONE;
                }

                @Override
                List<int[]> fronts(int x, int z) {
                    return door == 99 || kind(x, z) != Layout.PLOT ? List.of() : List.of(new int[]{way < 0 ? 5 : 12, door, way, 0});
                }

                @Override
                int[] inward(int x, int z) {
                    return yard ? new int[]{1, 0} : null;
                }

                @Override
                void draw(int cx, int cz) {
                }

                @Override
                boolean shore(int x, int z) {
                    return false;
                }
            };
            b.g = new GrowthCheck.Ground(true) {
                @Override
                int[] land(int x, int z) {
                    return x >= 0 && x < 4 ? new int[]{66, 69} : new int[]{70, Terrain.DRY};
                }
            };
            for (int z = -6; z <= 6; z++) {
                for (int y = 70; y < 74 && !yard; y++) if (z != door || way > 0 || y > 71) b.g.set(6, y, z, net.minecraft.world.level.block.Blocks.BRICKS.defaultBlockState());
                if (fenced) b.g.set(4, 70, z, net.minecraft.world.level.block.Blocks.OAK_FENCE.defaultBlockState());
                if (Math.abs(z) < 2) for (int x = 0; x < 4; x++) b.g.set(x, 69, z, net.minecraft.world.level.block.Blocks.OAK_PLANKS.defaultBlockState());
            }
            b.look(-2, -4, 8, 5);
            if (b.bridges != 1 || b.open != (c < 2 || c == 6 ? 0 : 1)) wrong += " case " + c + ": " + b.open + " of " + b.bridges + " open;";
        }
        System.out.println((wrong.isEmpty() ? "PASS" : "FAIL") + " planted: two bridges to a door and one to an open yard count as whole; one before a blank wall, one two blocks beside the door, two with a fence between and one to a house's back have an open end" + wrong);
        return wrong.isEmpty();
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
        boolean fine = planted();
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
                if (way(k) || shore(q[0], q[1]) || k == Layout.PLOT && (doorstep(q[0], q[1]) || yard(q[0], q[1]))) ends.add(c);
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
                for (int i = 0; i < 9; i++) {
                    int x = q[0] + i % 3 - 1, z = q[2] + i / 3 - 1, y = GrowthCheck.feet(g, x, q[1], z);
                    long to = BlockPos.asLong(x, 0, z);
                    if (i % 2 == 0 && deck.contains(to) == deck.contains(c)) continue;   // over a corner only from land onto the deck
                    if (y != Integer.MIN_VALUE && (deck.contains(to) || ends.contains(to))) walk.add(new int[]{x, y, z});
                }
            }
            if (over(met, deck, 0.6 * length) || along(met, deck, px, pz)) return;   // from one way over the water to another
        }
        open++;
        if (Boolean.getBoolean("show")) show(deck, ends);
        if (where.length() < 900) where += String.format(Locale.ROOT, " %d %d, %d columns, %d columns of ways beside it;", px, pz, deck.size(), ends.size());
    }

    /** Whether a column lies on the bank where a road ends at a wide water. */
    boolean shore(int x, int z) {
        int T = Terrain.size();
        if (Terrain.tile(Math.floorDiv(x, T) * T, Math.floorDiv(z, T) * T).wet(x, z)) return false;
        for (RoadTile.Way w : RoadTile.tile(Math.floorDiv(x, T) * T, Math.floorDiv(z, T) * T).ways)
            for (int e = 0; e < 2; e++) if ((e == 0 ? w.shore0 : w.shore1) && Math.hypot(x + 0.5 - w.r.x[e == 0 ? 0 : w.r.n - 1], z + 0.5 - w.r.z[e == 0 ? 0 : w.r.n - 1]) < 6) return true;
        return false;
    }

    /** Whether two of the columns lie most of the deck's length apart, on a short one also on either side of water: a deck in a bend may have none on the line between. */
    private boolean over(List<Long> met, Set<Long> deck, double far) {
        int by = Math.max(1, met.size() / 300);
        for (int i = 0; i < met.size(); i += by)
            for (int j = 0; j < i; j += by) {
                int x = BlockPos.getX(met.get(i)), z = BlockPos.getZ(met.get(i)), dx = BlockPos.getX(met.get(j)) - x, dz = BlockPos.getZ(met.get(j)) - z, n = Math.max(Math.abs(dx), Math.abs(dz));
                if (Math.hypot(dx, dz) < far) continue;
                if (Math.hypot(dx, dz) >= 12) return true;   // more than the breadth of any deck
                for (int k = 1; k < n; k++) {
                    int px = x + Math.round((float) dx * k / n), pz = z + Math.round((float) dz * k / n);
                    if (deck.contains(BlockPos.asLong(px, 0, pz)) && g.waterSurface(px, pz) != Integer.MIN_VALUE) return true;
                }
            }
        return false;
    }

    /** Whether a road is reached before and behind a low deck: one over the corner of a pond has no water in its middle. */
    private static boolean along(List<Long> met, Set<Long> deck, int px, int pz) {
        int T = Terrain.size();
        for (RoadTile.Way w : RoadTile.tile(Math.floorDiv(px, T) * T, Math.floorDiv(pz, T) * T).ways) {
            Route r = w.r;
            if (r.deck == null) continue;
            for (int i = 1, j; i < r.n; i = j + 1) {
                j = i;
                if (r.deck[i] == Terrain.DRY || !deck.contains(BlockPos.asLong((int) Math.floor(r.x[i]), 0, (int) Math.floor(r.z[i])))) continue;
                while (j < r.n && r.deck[j] != Terrain.DRY) j++;
                if (j < r.n && near(met, r.x[i - 1], r.z[i - 1]) && near(met, r.x[j], r.z[j])) return true;
            }
        }
        return false;
    }

    private static boolean near(List<Long> met, double x, double z) {
        for (long c : met) if (Math.hypot(BlockPos.getX(c) + 0.5 - x, BlockPos.getZ(c) + 0.5 - z) < 2.5) return true;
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

    void draw(int cx, int cz) {
        if (!drawn.add(BlockPos.asLong(cx, 0, cz))) return;
        g.chunkX = cx;
        g.chunkZ = cz;
        SettlementPlacer.placeChunk(g, cx, cz);
    }

    /** Where somebody can stand in a column, the highest place first: a road may lie deep in a cutting or high on a bank. */
    private List<Integer> stands(int x, int z) {
        List<Integer> out = new ArrayList<>();
        int s = Math.max(g.surface(x, z), g.waterSurface(x, z));
        for (int y = s + 48; y > s - 24; y--) if (g.get(x, y - 1, z).blocksMotion() && !GrowthCheck.high(g.get(x, y - 1, z)) && GrowthCheck.open(g.get(x, y, z)) && GrowthCheck.open(g.get(x, y + 1, z))) out.add(y);
        return out;
    }

    /** Whether somebody walks along the middle of the roads of a tile without a jump: no rise of more than half a block but over a stair. */
    void jumps(int tx, int tz) {
        for (RoadTile.Way w : RoadTile.tile(tx, tz).ways) {
            Route r = w.r;
            for (int i = 1; i < r.n - 1; i++) {
                draw((int) Math.floor(r.x[i]) >> 4, (int) Math.floor(r.z[i]) >> 4);
                draw((int) Math.floor(r.x[i + 1]) >> 4, (int) Math.floor(r.z[i + 1]) >> 4);
                walked++;
                double h = r.heading(i), lx = r.x[i], lz = r.z[i], was = floor(lx, r.y[i] + 1, lz);
                for (double d = 0.25; d <= 1.01; d += 0.25) {
                    double px = r.x[i] + Math.cos(h) * d, pz = r.z[i] + Math.sin(h) * d;
                    draw((int) Math.floor(px) >> 4, (int) Math.floor(pz) >> 4);
                    double now = floor(px, r.y[i] + 1, pz);
                    if (Math.abs(now - was) > 0.6) {
                        // over a corner one steps to the side
                        double c = floor(lx, r.y[i] + 1, pz), k = floor(px, r.y[i] + 1, lz);
                        if (Math.floor(px) == Math.floor(lx) || Math.floor(pz) == Math.floor(lz) || !(Math.abs(was - c) < 0.6 && Math.abs(c - now) < 0.6 || Math.abs(was - k) < 0.6 && Math.abs(k - now) < 0.6)) {
                            jumps++;
                            boolean deck = r.deck != null, by = false;
                            for (int j = Math.max(0, i - 4); j < Math.min(r.n, i + 6); j++) by |= r.spanAt(j) != null || deck && r.deck[j] != Terrain.DRY;
                            int a = Math.max(0, i - 3), b = Math.min(r.n - 1, i + 3);
                            double steep = Math.abs(r.y[b] - r.y[a]) / Math.max(0.5, r.s[b] - r.s[a]), aslant = Math.min(Math.abs(Math.sin(h)), Math.abs(Math.cos(h)));
                            String at = (by ? "bridge" : i < 12 ? end(w.in) : i > r.n - 14 ? end(w.out) : "road") + (steep < 0.3 ? ", under 0.3" : steep < 0.53 ? ", 0.3 to 0.53" : steep < 0.75 ? ", 0.53 to 0.75" : steep < 1.05 ? ", 0.75 to 1.05" : ", steeper than 1.05") + (aslant < 0.35 ? ", straight" : ", aslant");
                            kinds.merge(at, 1, Integer::sum);
                            spots.merge(at, String.format(Locale.ROOT, "%.0f %.1f %.0f class %d %s to %s;", px, now, pz, w.cls(), GrowthCheck.name(g, lx, was, lz), GrowthCheck.name(g, px, now, pz)), (p, q) -> p.length() < 260 ? p + " " + q : p);
                            break;
                        }
                    }
                    lx = px;
                    lz = pz;
                    was = now;
                }
            }
        }
    }

    private static String end(RoadTile.End e) {
        return e == null ? "where it joins a road" : e.edge < 0 ? "where a place begins" : "at a tile's edge";
    }

    /** Height of the floor at a point, on a stair that of the tread there; NaN where there is none. */
    private double floor(double x, double level, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        for (int y = (int) Math.floor(level) + 1; y > level - 4; y--) {
            double top = Double.NaN;
            for (var q : g.get(bx, y, bz).getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs())
                if (x - bx >= q.minX && x - bx <= q.maxX && z - bz >= q.minZ && z - bz <= q.maxZ && !(q.maxY + y <= top)) top = q.maxY + y;
            if (!Double.isNaN(top)) return top;
        }
        return Double.NaN;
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
            shores += (w.shore0 ? 1 : 0) + (w.shore1 ? 1 : 0);
            for (RoadTile.End e : Arrays.asList(w.in, w.out)) {
                if (e == null || e.edge < 0) continue;
                edges++;
                int x = (int) Math.floor(e.x) + (e.edge == 0 ? -1 : e.edge == 1 ? 1 : 0), z = (int) Math.floor(e.z) + (e.edge == 2 ? -1 : e.edge == 3 ? 1 : 0);
                RoadTile r = RoadTile.tile(Math.floorDiv(x, T) * T, Math.floorDiv(z, T) * T);
                if (r.kind != null && r.kind[(z - r.z0) * T + x - r.x0] != Layout.NONE) continue;
                if (e.wet == 0 && RoadTile.bank(Terrain.tile(Math.floorDiv(x, T) * T, Math.floorDiv(z, T) * T), e, e.edge ^ 1) < 0) {   // on dry ground, before a wide water
                    shores++;
                    continue;
                }
                cut++;
                if (e.wet > 0) wet++;
                if (lost.length() < 900) lost += String.format(Locale.ROOT, " %d %d class %d%s %s;", x, z, w.cls(), e.wet > 0 ? " on a bridge" : "", r.notes);
            }
        }
    }

    /** One line for a report; true where nothing is wrong. */
    boolean report() {
        System.out.println((open == 0 && cut == 0 && amiss == 0 && longest <= MOST ? "PASS " : "FAIL ") + open + " of " + bridges + " bridges have an open end" + where + ", the longest is " + longest + " blocks," + " " + cut + " of " + edges + " roads stop at the edge of a terrain tile, " + wet
                + " of them on a bridge, " + shores + " end on the shore of a wide water; low decks: " + decks + " blocks, " + deep + " of them over more than four blocks of water, " + amiss + " in a plot" + lost);
        return open == 0 && cut == 0 && amiss == 0 && longest <= MOST;
    }
}
