package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.weather.snow.SnowOver;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntToDoubleFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Self-checking test (run its main with a game folder that holds the terrain models, of which only the settings are read, and
 * with how far from the middle of the world it looks): whoever slips off a country road can walk out again. On the blocks as
 * they are drawn, over the seams of the terrain tiles too, every column within two of a road has to lead back to one or out
 * into the open by steps of one block, and without the lining of the road having made it longer than {@link #WAY} blocks.
 * The same once more with deep snow on the ground, laid by the mod's own rules.
 */
public final class RoadPitsCheck {
    /** What a creature climbs in one jump and what it climbs onto snow, what a swimmer climbs, how far from a road the open begins, the longest way out. */
    private static final double UP = 1.125, UP_SNOW = 1.25, SWIM = 0.5;
    static final int OPEN = 6, WAY = 24;
    private static final int RIM = 48, FAR = Integer.MAX_VALUE;

    /** What was found under one kind of cover. */
    static final class Count {
        /** Columns beside a road; shut in, and those of them that the lining shuts in; shut in within water; shut in by the bare ground alone; with too long a way out, and those of them the lining is the reason for. */
        long columns, shut, lined, drowned, natural, far, made;
        int longest;
        String where = "", farWhere = "";
        final Map<String, Integer> by = new TreeMap<>();

        String report() {
            return String.format(Locale.ROOT, "%d beside them: shut in %d dry (%d by the lining), %d in water, %d more by the bare ground alone; longest way out %d, over %d blocks %d, because of the lining %d", columns, shut, lined, drowned, natural, longest, WAY, far, made);
        }

        void add(Count c) {
            columns += c.columns;
            shut += c.shut;
            lined += c.lined;
            drowned += c.drowned;
            natural += c.natural;
            far += c.far;
            made += c.made;
            longest = Math.max(longest, c.longest);
        }
    }

    final Count bare = new Count(), snow = new Count();
    long roads, tiles, fences, gates, walls, hedges, slabs;
    boolean snows = true;

    private final int T = Terrain.size(), W = T + 2 * RIM;
    private int x0, z0;
    private GrowthCheck.Ground g;
    private double[] stand;
    private boolean[] water;
    private byte[] kind;
    private int[] land, wild;

    private static Terrain ground(int x, int z) {
        int T = Terrain.size();
        return Terrain.tile(Math.floorDiv(x, T) * T, Math.floorDiv(z, T) * T);
    }

    /** One tile of roads with what lies round it, as the game would find it. */
    void tile(int tx, int tz) {
        if (RoadTile.tile(tx, tz).kind == null) return;
        tiles++;
        x0 = tx - RIM;
        z0 = tz - RIM;
        g = draw(tx, tz, RIM);
        kind = new byte[W * W];
        land = new int[W * W];
        for (int i = 0; i < W * W; i++) {
            int x = x0 + i % W, z = z0 + i / W, ax = Math.floorDiv(x, T) * T, az = Math.floorDiv(z, T) * T;
            RoadTile r = RoadTile.tile(ax, az);
            kind[i] = r.kind == null ? Layout.NONE : r.kind[(z - az) * T + x - ax];
            Terrain t = Terrain.tile(ax, az);
            land[i] = t.g[t.i(x, z)];
        }
        stand = new double[W * W];
        water = new boolean[W * W];
        for (int i = 0; i < W * W; i++) stand[i] = height(i);
        for (int i = 0; i < W * W; i++) if (mine(i)) {
            if (Layout.walk(kind[i])) roads++;
            if (kind[i] == Layout.FENCE) lining(i);
        }
        wild = null;
        look(bare, UP, tx, tz);
        if (!snows) return;
        for (int c = 0; c < (W >> 4) * (W >> 4); c++) {
            int cx = c % (W >> 4), cz = c / (W >> 4);
            if (cx < 1 || cz < 1 || cx > (W >> 4) - 2 || cz > (W >> 4) - 2) continue;
            int[] l = SnowOver.layers(new SnowOver.Land() {
                @Override
                public int top(int x, int z) {
                    int i = (z - z0) * W + x - x0;
                    return stand[i] < 1e6 ? (int) Math.ceil(stand[i]) - 1 : land[i];
                }

                @Override
                public BlockState at(int x, int y, int z) {
                    return g.get(x, y, z);
                }

                @Override
                public boolean trod(int x, int z) {
                    return kind[(z - z0) * W + x - x0] != Layout.NONE;
                }
            }, x0 + 16 * cx, z0 + 16 * cz, Float.parseFloat(System.getProperty("snow.m", "1")));
            for (int k = 0; k < 256; k++) laid[(16 * cz + (k >> 4)) * W + 16 * cx + (k & 15)] = Math.max(0, l[k] - 1) / 8.0;
        }
        for (int i = 0; i < W * W; i++) if (stand[i] < 1e6 && !water[i] && laid[i] > 0) stand[i] = Math.ceil(stand[i]) + laid[i];   // (on mud, which is lower than a block, it lies as high as on earth)
        look(snow, UP_SNOW, tx, tz);
        Arrays.fill(laid, 0);
    }

    private final double[] laid = new double[W * W];

    /** The blocks of a tile and of {@code rim} columns round it. */
    private GrowthCheck.Ground draw(int tx, int tz, int rim) {
        GrowthCheck.Ground b = new GrowthCheck.Ground(false) {
            @Override
            int[] land(int x, int z) {
                Terrain t = ground(x, z);
                int c = t.i(x, z);
                return new int[]{t.g[c], t.wy[c]};
            }
        };
        for (int cz = tz - rim >> 4; cz < tz + T + rim >> 4; cz++)
            for (int cx = tx - rim >> 4; cx < tx + T + rim >> 4; cx++) {
                b.chunkX = cx;
                b.chunkZ = cz;
                RoadTile.of(cx, cz).draw(b, cx, cz);
            }
        return b;
    }

    private boolean mine(int i) {
        int x = i % W - RIM, z = i / W - RIM;
        return x >= 0 && z >= 0 && x < T && z < T;
    }

    private void lining(int i) {
        for (int v = land[i] - 1; v < land[i] + 2; v++) {
            BlockState s = g.get(x0 + i % W, v, z0 + i / W);
            if (s.getBlock() instanceof FenceBlock) fences++;
            else if (s.getBlock() instanceof FenceGateBlock) gates++;
            else if (s.getBlock() instanceof WallBlock) walls++;
            else if (s.getBlock() instanceof LeavesBlock) hedges++;
            else if (v >= land[i] && s.getBlock() instanceof SlabBlock) slabs++;
            else continue;
            return;
        }
    }

    /** Where one stands in a column; infinite where something is in the way. */
    private double height(int i) {
        int x = x0 + i % W, z = z0 + i / W, y = land[i];
        // up through the ground a road has been raised by, not into the crown of a tree
        for (; y < land[i] + 40 && !empty(x, y, z); y++) if (!Layout.walk(kind[i]) && g.get(x, y, z).is(BlockTags.LOGS)) return Double.POSITIVE_INFINITY;   // (a trunk)
        if (Layout.walk(kind[i])) for (int v = y + 1; v < y + 12; v++) if (!empty(x, v, z)) y = v + 1;   // (a deck)
        for (int v = y; v > land[i] - 40; v--) {   // (a road can lie in a deep cutting)
            BlockState s = g.get(x, v, z);
            if (!s.getFluidState().isEmpty()) {
                water[i] = true;
                return v + 1;
            }
            VoxelShape q = s.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            if (q.isEmpty()) continue;
            return q.max(Direction.Axis.Y) <= 1 && empty(x, v + 2, z) ? v + q.max(Direction.Axis.Y) : Double.POSITIVE_INFINITY;   // (else a fence, or no room to stand)
        }
        return Double.POSITIVE_INFINITY;
    }

    private boolean empty(int x, int y, int z) {
        return g.get(x, y, z).getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
    }

    /** For every column how many blocks it is back to a road or out into the open. */
    private int[] ways(IntToDoubleFunction at, java.util.function.IntPredicate wet, boolean road, double up) {
        int[] way = new int[W * W];
        Arrays.fill(way, FAR);
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int i = 0; i < W * W; i++) {
            int x = i % W, z = i / W;
            if (at.applyAsDouble(i) > 1e6 || !(off[i] >= OPEN || road && off[i] == 0 || x == 0 || z == 0 || x == W - 1 || z == W - 1)) continue;
            way[i] = 0;
            q.add(i);
        }
        while (!q.isEmpty()) {
            int i = q.poll(), x = i % W, z = i / W;
            for (int k = 0; k < 4; k++) {
                int a = x + (k == 0 ? 1 : k == 1 ? -1 : 0), b = z + (k == 2 ? 1 : k == 3 ? -1 : 0), j = b * W + a;
                if (a < 0 || b < 0 || a >= W || b >= W || way[j] <= way[i] + 1 || at.applyAsDouble(j) > 1e6 || at.applyAsDouble(i) - at.applyAsDouble(j) > (wet.test(j) ? SWIM : up)) continue;
                way[j] = way[i] + 1;
                q.add(j);
            }
        }
        return way;
    }

    /** How far each column is from the next road, corners counted as one. */
    private byte[] off;

    private void look(Count c, double up, int tx, int tz) {
        off = new byte[W * W];
        for (int i = 0; i < W * W; i++) off[i] = (byte) (Layout.walk(kind[i]) ? 0 : 100);
        for (int turn = 0; turn < 2; turn++)
            for (int n = 0; n < W * W; n++) {
                int i = turn == 0 ? n : W * W - 1 - n, x = i % W, z = i / W, s = turn == 0 ? -1 : 1;
                for (int[] d : new int[][]{{s, 0}, {0, s}, {s, s}, {-s, s}}) {
                    int a = x + d[0], b = z + d[1];
                    if (a >= 0 && b >= 0 && a < W && b < W) off[i] = (byte) Math.min(off[i], off[b * W + a] + 1);
                }
            }
        int[] way = ways(i -> stand[i], i -> water[i], true, up);
        int[] open = ways(i -> stand[i] > 1e6 && kind[i] == Layout.FENCE ? land[i] : stand[i], i -> water[i], true, up);   // without any lining
        if (wild == null) wild = ways(i -> wet(i) ? wy(i) : land[i], this::wet, false, up);   // the bare ground alone
        int most = 0;
        for (int i = 0; i < W * W; i++) {
            if (!mine(i) || off[i] < 1 || off[i] > 2 || stand[i] > 1e6 || kind[i] == Layout.PLOT || kind[i] == Layout.GARDEN || kind[i] == Layout.YARD) continue;
            c.columns++;
            if (way[i] == FAR) {
                if (wild[i] == FAR) c.natural++;
                else if (water[i]) c.drowned++;
                else {
                    c.shut++;
                    if (open[i] < FAR) c.lined++;
                    c.by.merge(open[i] < FAR ? "the lining shuts it in" : "shut in without the lining too", 1, Integer::sum);
                    if (c.where.length() < 700) c.where += String.format(Locale.ROOT, " %d %.2f %d %s;", x0 + i % W, stand[i], z0 + i / W, round(i));
                }
                continue;
            }
            most = Math.max(most, way[i]);
            if (way[i] <= WAY) continue;
            c.far++;
            if (open[i] <= WAY) {
                c.made++;
                if (c.farWhere.length() < 400) c.farWhere += String.format(Locale.ROOT, " %d %.2f %d (%d);", x0 + i % W, stand[i], z0 + i / W, way[i]);
            }
        }
        c.longest = Math.max(c.longest, most);
        if (most > WAY) longs.append(String.format(Locale.ROOT, " %d %d%s: %d;", tx, tz, c == snow ? " in snow" : "", most));
    }

    /** The longest way out by tile, where it is too long. */
    final StringBuilder longs = new StringBuilder();

    private boolean wet(int i) {
        return wy(i) != Terrain.DRY;
    }

    private int wy(int i) {
        Terrain t = ground(x0 + i % W, z0 + i / W);
        return t.wy[t.i(x0 + i % W, z0 + i / W)];
    }

    /** What lies on the four sides of a column. */
    private String round(int i) {
        StringBuilder s = new StringBuilder("(");
        for (int j : new int[]{i + 1, i - 1, i + W, i - W}) {
            byte k = kind[j];
            boolean no = stand[j] > 1e6;
            s.append(k == Layout.BRIDGE ? no ? "rail" : "deck" : Layout.walk(k) ? no ? "something on the road" : "road" : k == Layout.FENCE && no ? "lining" : k == Layout.WALL ? "retaining wall" : k == Layout.PLOT ? "house" : no ? "something else" : k == Layout.BANK ? "bank" : "ground");
            if (!no) s.append(String.format(Locale.ROOT, " %+.2f", stand[j] - stand[i]));
            s.append(j == i - W ? ")" : ", ");
        }
        return s.toString();
    }

    long lined() {
        return fences + gates + walls + hedges + slabs;
    }

    String report() {
        return String.format(Locale.ROOT, "%d tiles, %d columns of road, lining: %d fences, %d gates, %d walls, %d hedges, %d slabs", tiles, roads, fences, gates, walls, hedges, slabs);
    }

    void print(String name) {
        System.out.println(name + ": " + report());
        for (Count c : new Count[]{bare, snow}) {
            if (c == snow && !snows) continue;
            System.out.println(name + (c == snow ? ", deep snow: " : ", bare: ") + c.report());
            if (c.shut > 0) System.out.println(name + "    " + c.by + c.where);
            if (c.made > 0) System.out.println(name + "    too far because of the lining:" + c.farWhere);
        }
        if (longs.length() > 0) System.out.println(name + "    longest way out by tile, where over " + WAY + ":" + (longs.length() > 700 ? longs.substring(0, 700) + " ..." : longs));
    }

    /** All tiles that the roads between places cross up to {@code R} from the middle. */
    static RoadPitsCheck count(int R, boolean snows) {
        RoadPitsCheck p = new RoadPitsCheck();
        p.snows = snows;
        for (long c : BridgeEnds.tiles(R)) p.tile(BlockPos.getX(c), BlockPos.getZ(c));
        return p;
    }

    /** Blocks that differ round the seams when the tiles are made in the other order; {different, looked at, lining among them, seams}. */
    static long[] seams(int R) {
        int T = Terrain.size();
        long[] n = new long[4];
        Set<Long> on = BridgeEnds.tiles(R);
        for (long c : on) for (int e = 0; e < 2; e++) {
            int ax = BlockPos.getX(c), az = BlockPos.getZ(c), bx = ax + (e == 0 ? T : 0), bz = az + (e == 1 ? T : 0);
            if (!on.contains(BlockPos.asLong(bx, 0, bz))) continue;
            RoadTile a = RoadTile.tile(ax, az);
            boolean meets = false;
            for (RoadTile.Way w : a.ways) for (RoadTile.End q : new RoadTile.End[]{w.in, w.out}) meets |= q != null && q.edge == (e == 0 ? 1 : 3);
            if (!meets) continue;
            n[3]++;
            Map<Long, BlockState> was = null;
            for (int turn = 0; turn < 2; turn++) {
                RoadTile.clear();
                RoadTile.tile(turn == 0 ? ax : bx, turn == 0 ? az : bz);
                RoadTile.tile(turn == 0 ? bx : ax, turn == 0 ? bz : az);
                GrowthCheck.Ground g = new GrowthCheck.Ground(false) {
                    @Override
                    int[] land(int x, int z) {
                        Terrain t = ground(x, z);
                        int k = t.i(x, z);
                        return new int[]{t.g[k], t.wy[k]};
                    }
                };
                for (int k = 0; k < 4 * (T >> 4); k++) {   // (two chunks on either side)
                    int m = (turn == 0 ? k : 4 * (T >> 4) - 1 - k), u = (e == 0 ? bx : bz) - 32 + 16 * (m & 3), v = (e == 0 ? bz : bx) + 16 * (m >> 2);
                    g.chunkX = (e == 0 ? u : v) >> 4;
                    g.chunkZ = (e == 0 ? v : u) >> 4;
                    RoadTile.of(g.chunkX, g.chunkZ).draw(g, g.chunkX, g.chunkZ);
                }
                if (was == null) {
                    was = new HashMap<>(g.put);
                    continue;
                }
                Set<Long> all = new HashSet<>(was.keySet());
                all.addAll(g.put.keySet());
                for (long k : all) {
                    BlockState p = was.get(k), q = g.put.get(k);
                    if (!java.util.Objects.equals(p, q)) n[0]++;
                    if (q != null && (q.getBlock() instanceof FenceBlock || q.getBlock() instanceof WallBlock || q.getBlock() instanceof LeavesBlock)) n[2]++;
                }
                n[1] += all.size();
            }
        }
        return n;
    }

    /**
     * Two faults made by hand on flat ground: beside a road two blocks high a column that a fence closes on its three other
     * sides, and a strip 120 blocks long between road and fence with a way out at one end only. {@code mended}: with what
     * the road works leave out then.
     */
    static RoadPitsCheck planted(boolean mended) {
        RoadPitsCheck p = new RoadPitsCheck();
        Terrain t = new Terrain(0, 0, p.T, p.T);
        Arrays.fill(t.g, (short) 100);
        Arrays.fill(t.sea, false);
        RoadWorks w = new RoadWorks(null, t, java.util.List.of(), false);
        BlockState stone = Blocks.COBBLESTONE.defaultBlockState(), fence = Blocks.OAK_FENCE.defaultBlockState();
        for (int x = 20; x < 230; x++) for (int z = 48; z < 51; z++) {
            w.l.claim(x, z, Layout.STREET, 204, 0);
            for (int y = 100; y < 102; y++) w.l.o.set(x, y, z, stone);
        }
        for (int x = 40; x < 211; x++) for (int z = 51; z < 53; z++) {
            boolean pit = z == 51 ? x == 199 || x == 201 : x > 198 && x < 202, strip = x <= 160 && (z == 52 || x == 40);
            if (!pit && !strip) continue;
            w.l.o.set(x, 100, z, fence);
            w.l.claim(x, z, Layout.FENCE, 200, 1000);
            w.l.take(x, z);
            w.lined.set(t.i(x, z));
        }
        if (mended) w.waysOut();
        p.g = new GrowthCheck.Ground(false) {
            @Override
            int[] land(int x, int z) {
                return new int[]{100, Terrain.DRY};
            }
        };
        p.x0 = p.z0 = -RIM;
        p.kind = new byte[p.W * p.W];
        p.land = new int[p.W * p.W];
        p.stand = new double[p.W * p.W];
        p.water = new boolean[p.W * p.W];
        Arrays.fill(p.land, 100);
        for (int i = 0; i < p.W * p.W; i++) {
            int x = i % p.W - RIM, z = i / p.W - RIM;
            p.kind[i] = w.l.at(x, z);
            for (int y = 100; t.in(x, z) && y < 103; y++) if (w.l.o.get(x, y, z) != null) p.g.put.put(BlockPos.asLong(x, y, z), w.l.o.get(x, y, z));
        }
        p.wild = new int[p.W * p.W];
        for (int i = 0; i < p.W * p.W; i++) p.stand[i] = p.height(i);
        for (int i = 0; i < p.W * p.W; i++) if (p.kind[i] == Layout.FENCE) p.lining(i);
        p.look(p.bare, UP, 0, 0);
        return p;
    }

    public static void main(String[] args) throws Exception {
        GrowthCheck.prepare(args[0]);
        int R = args.length > 1 ? Integer.parseInt(args[1]) : 4000;
        Count bare = new Count(), snow = new Count();
        long lined = 0;
        long[] seams = new long[4];
        for (int air : new int[]{0, 1, 2, 3, 4, 6}) {
            GrowthCheck.country(air);
            RoadPitsCheck p = count(R, true);
            p.print("climate " + air);
            bare.add(p.bare);
            snow.add(p.snow);
            lined += p.lined();
            long[] n = seams(R / 2);
            for (int k = 0; k < 4; k++) seams[k] += n[k];
        }
        RoadPitsCheck fault = planted(false), mended = planted(true);
        fault.print("planted");
        mended.print("planted, mended");
        boolean fine = true;
        for (Object[] c : new Object[][]{{fault.bare.lined == 1 && fault.bare.made > 60 && fault.bare.longest > 100, "the check sees the planted hole (" + fault.bare.lined + ") and the planted long strip (" + fault.bare.longest + " blocks to its end)"},
                {mended.bare.shut == 0 && mended.bare.made == 0 && mended.bare.longest <= WAY && fault.lined() - mended.lined() < 9, "the road works open them with " + (fault.lined() - mended.lined()) + " pieces of the lining, then the longest way is " + mended.bare.longest},
                {bare.shut == 0, bare.shut + " columns beside a road that nobody gets out of"}, {snow.lined == 0, snow.lined + " of them because of the lining in deep snow (" + snow.shut + " in all)"},
                {bare.made + snow.made == 0, bare.made + " columns from which the lining makes it more than " + WAY + " blocks back, " + snow.made + " in deep snow"}, {lined > 500, "roads are lined in " + lined + " columns"},
                {seams[0] == 0 && seams[3] > 0, seams[0] + " of " + seams[1] + " blocks round " + seams[3] + " seams differ with the order the tiles are made in (" + seams[2] + " of the lining)"},
                {GrowthCheck.warned == 0, "warnings in the log: " + GrowthCheck.warned}}) {
            System.out.println(((boolean) c[0] ? "PASS " : "FAIL ") + c[1]);
            fine &= (boolean) c[0];
        }
        System.out.println(fine ? "ALL PASS" : "FAILED");
        System.exit(fine ? 0 : 1);
    }
}
