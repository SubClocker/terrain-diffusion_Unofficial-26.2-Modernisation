package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

/**
 * Self-checking test of the growth of settlements (run its main with a game folder that holds the terrain models, only their
 * settings are read, and with the number of places, 220 if left out; numbers after that pick single ones): made-up places
 * on every kind of ground, in nine climates and of 10 to 100 buildings are planned. Each has to find room for at least 70 %
 * of its buildings and to leave the rivers as wide as they were. The first is a town between small streams that once stopped
 * after its fourth house. Then each is drawn chunk by chunk, every tenth with the roads, farms and fields round it: no drawing may
 * end with an error, nothing may be written to the log as a warning, and of each house as it is drawn by itself all but a
 * twentieth has to stand.
 */
public final class GrowthCheck {
    private static final double LEAST = 0.7;
    private static final String[] GROUND = {"plain", "brook", "river", "coast", "meet", "gentle slope", "slope", "steep slope", "hill", "valley", "wide river", "ridges"};
    private static final int[] SIZE = {10, 16, 24, 32, 45, 61, 80, 100};
    /** {name, mean, swing, rain, wood}. */
    private static final Object[][] CLIMATE = {
            {"coast", 14, 9, 950, "temperate_deciduous_forest"}, {"wet hills", 13.5, 9, 2000, "temperate_deciduous_forest"}, {"inland", 11, 11, 560, "temperate_deciduous_forest"},
            {"steppe", 9.5, 13, 480, "shortgrass_prairie"}, {"boreal", 2, 13, 600, "boreal_forest"}, {"desert", 23, 8, 330, "warm_steppe"},
            {"tropics", 26, 2, 2400, "tropical_rainforest"}, {"savanna", 25, 3, 1100, "open_savanna"}, {"high", 7, 10, 1000, "montane_chaparral"}};

    private static short biome;
    private static double ox, oz, turn;
    private static long seed;
    private static String ground;
    private static BrookLand brook;

    // ================================================================================================= land

    private static double noise(double x, double z, double cell, long s) {
        x /= cell;
        z /= cell;
        long i = (long) Math.floor(x), j = (long) Math.floor(z);
        double u = x - i, v = z - j;
        u = u * u * (3 - 2 * u);
        v = v * v * (3 - 2 * v);
        return (h(i, j, s) * (1 - u) + h(i + 1, j, s) * u) * (1 - v) + (h(i, j + 1, s) * (1 - u) + h(i + 1, j + 1, s) * u) * v - 0.5;
    }

    private static double h(long i, long j, long s) {
        return SettlementIndex.unit(SettlementIndex.mix(i, j, s + 1000 * seed));
    }

    private static double sm(double x, double a, double b) {
        double u = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return u * u * (3 - 2 * u);
    }

    /** First block above the ground, first block of air above the water or DRY, 1 for the sea. */
    private static int[] at(int px, int pz) {
        if (ground.equals("brook")) {
            int[] q = brook.at(px, pz);
            return new int[]{q[0], q[1], 0};
        }
        double x = px + 0.5, z = pz + 0.5, dx = x - ox, dz = z - oz, a = dx * Math.cos(turn) + dz * Math.sin(turn), b = dz * Math.cos(turn) - dx * Math.sin(turn);
        double roll = 5 * noise(x, z, 160, 1) + 3 * noise(x, z, 70, 2) + 1.4 * noise(x, z, 24, 3), y;
        switch (ground) {
            case "coast" -> {
                double d = 58 + 18 * noise(b, 0, 70, 4) + 6 * noise(b, 0, 22, 5) - a;
                y = d < 0 ? Math.max(48, 63 + d * 0.22) : 64.2 + 0.09 * d + roll * sm(d, 6, 60);
                return new int[]{(int) Math.floor(y), y < 63 ? 63 : Terrain.DRY, y < 63 ? 1 : 0};
            }
            case "gentle slope", "slope", "steep slope" -> y = 220 - a * (ground.equals("slope") ? 0.18 : ground.equals("steep slope") ? 0.28 : 0.1) + roll;
            case "hill" -> y = 74 + 46 * Math.exp(-(dx * dx + dz * dz) / (2 * 85 * 85)) + roll;
            case "ridges" -> y = 90 + 46 * noise(x, z, 210, 6) + roll;
            case "country" -> {   // hills and valleys as the roads between places meet them, a river across them every 1,100 blocks
                double m = z + 120 * noise(x, 0, 500, 8) + 30 * noise(x, 0, 130, 9), d = Math.abs(m - 1100 * Math.floor(m / 1100) - 550), hills = 70 * (noise(x, z, 620, 6) + 0.5) + 34 * noise(x, z, 210, 7);
                if (d < 9) return new int[]{(int) (69 - (int) (2 * Math.sqrt(1 - d / 9))), 70, 0};
                y = Math.max(70.6, 71.3 + (Math.max(0, hills) + roll) * sm(d, 20, 260) + 0.03 * Math.min(60, d - 9));
            }
            case "river", "wide river", "valley", "meet" -> {
                double wide = ground.equals("wide river") ? 26 : 12, d, level, reach;
                if (ground.equals("meet")) {
                    d = 1e9;
                    level = 70;
                    reach = wide;
                    for (int k = 0; k < 3; k++) {
                        double g = k == 0 ? Math.PI / 2 : k == 1 ? -0.9 : -2.3, t = Math.max(0, a * Math.cos(g) + (b - 58) * Math.sin(g));
                        double w = k == 0 ? 24 : k == 1 ? 18 : 12, e = Math.hypot(a - t * Math.cos(g), b - 58 - t * Math.sin(g)), side = 12 * noise(t, 900 * k, 90, 7) * sm(t, 10, 90);
                        double c = Math.abs((b - 58) * Math.cos(g) - a * Math.sin(g) - side);
                        if (t > 0) e = c;
                        if (e - w / 2 < d - reach / 2) {
                            d = e;
                            reach = w;
                        }
                    }
                    wide = reach;
                } else {
                    d = Math.abs(a - (ground.equals("valley") ? 0 : 46) - 28 * noise(b, 0, 120, 4) - 10 * noise(b, 0, 40, 5));
                    level = 70 - Math.floor(b / 90);
                }
                if (d < wide / 2) return new int[]{(int) (level - 1 - (int) (2 * Math.sqrt(1 - 2 * d / wide))), (int) level, 0};
                double e = d - wide / 2;
                y = level + 1.3 + (ground.equals("valley") ? 0.2 * Math.max(0, e - 14) : Math.min(8, 0.06 * Math.max(0, e - 4))) + roll * sm(e, 12, 40);
                y = Math.max(y, level + 0.6);
            }
            default -> y = 80 + roll;
        }
        return new int[]{(int) Math.floor(y), Terrain.DRY, 0};
    }

    private static Terrain tile(int tx, int tz, int n) {
        Terrain t = new Terrain(tx, tz, n, n);
        for (int i = 0; i < n * n; i++) {
            int[] q = at(tx + i % n, tz + i / n);
            t.g[i] = (short) q[0];
            t.wy[i] = (short) q[1];
            t.sea[i] = q[2] > 0;
            t.biome[i] = biome;
        }
        return t;
    }

    private static Country.Sheet sheet(int x0, int z0) {
        Country.Sheet s = BrookLand.sheet((x, z) -> at(x, z), x0, z0);
        for (int i = 0; i < s.water.length; i++) if (s.water[i] != Country.DRY && at(x0 + i % Country.K * Country.C + Country.C / 2, z0 + i / Country.K * Country.C + Country.C / 2)[2] > 0) s.water[i] = Country.OPEN;
        return s;
    }

    // ================================================================================================= drawing

    private static final Map<String, Integer> out = new TreeMap<>();
    private static final List<String> shades = new ArrayList<>();
    private static long darkness, walked, lanes, unlit, road, steep, lips;
    private static String climbs = "", steps = "";
    private static String leaks = "";
    private static int drawn, broken, thin, houses, flooded, waterside, doors, shut, barred, noticed;
    static int warned;
    /** More animals than this in one chunk, or in a place with its fields, would cost the game dearly. */
    private static final int CROWD = 16, HERD = 160;
    private static int animals, crowd, people, gathered, herds, bare, beds, folks;
    private static String crammed = "";
    static int roadsIn, lostRoads;
    private static BridgeEnds bridges;
    private static int pens, stray, across;
    private static String strays = "";
    /** Gates in the fences of fields by how many columns stand in a row; chunks where fields are cut off; parapets that gave way to a street. */
    private static final Map<Integer, Integer> gates = new TreeMap<>();
    private static int fields, cut, heads, walls;
    private static String cuts = "", rows = "";
    static String lost = "";
    private static final Map<String, Integer> bedless = new TreeMap<>();
    private static String crowded = "";
    static int beyond;
    static String over = "";
    private static String fault = "", runs = "", closed = "";

    /** The land with what has been put on it; {@code all}: every column may be written, not only those of the chunk being drawn. */
    static class Ground implements BlockSink {
        private static final BlockState STONE = Blocks.STONE.defaultBlockState(), DIRT = Blocks.DIRT.defaultBlockState(), GRASS = Blocks.GRASS_BLOCK.defaultBlockState(),
                WATER = Blocks.WATER.defaultBlockState(), AIR = Blocks.AIR.defaultBlockState();
        final Map<Long, BlockState> put = new HashMap<>();
        final Map<Long, int[]> columns = new HashMap<>();
        final boolean all;
        /** Animals and people by chunk. */
        final Map<Long, Integer> beasts = new HashMap<>();
        final Map<Long, Integer> people = new HashMap<>();
        final List<double[]> at = new ArrayList<>();
        int chunkX, chunkZ;
        boolean drawing;

        Ground(boolean all) {
            this.all = all;
        }

        /** A drawing sees its own chunk only: the one next door may be there already or not. */
        private void seen(int x, int z) {
            if (drawing && !writable(x, z) && ++beyond == 1) over = ", first at " + x + " " + z + " by " + StackWalker.getInstance().walk(q -> q.skip(2).filter(e -> !e.getClassName().contains("Mason") && !e.getClassName().contains("Shifted")).findFirst().map(Object::toString).orElse(""));
        }

        private int[] column(int x, int z) {
            return columns.computeIfAbsent(BlockPos.asLong(x, 0, z), k -> land(x, z));
        }

        /** The bare ground: {height, water level}. */
        int[] land(int x, int z) {
            return GrowthCheck.at(x, z);
        }

        @Override
        public boolean writable(int x, int z) {
            return all || x >> 4 == chunkX && z >> 4 == chunkZ;
        }

        @Override
        public BlockState get(int x, int y, int z) {
            seen(x, z);
            BlockState s = put.get(BlockPos.asLong(x, y, z));
            if (s != null) return s;
            int[] q = column(x, z);
            return y < q[0] - 4 ? STONE : y < q[0] - 1 ? DIRT : y < q[0] ? GRASS : q[1] != Terrain.DRY && y < q[1] ? WATER : AIR;
        }

        @Override
        public void set(int x, int y, int z, BlockState state) {
            if (writable(x, z)) put.put(BlockPos.asLong(x, y, z), state);
        }

        @Override
        public int surface(int x, int z) {
            seen(x, z);
            return column(x, z)[0];
        }

        @Override
        public int waterSurface(int x, int z) {
            seen(x, z);
            return column(x, z)[1] == Terrain.DRY ? Integer.MIN_VALUE : column(x, z)[1];
        }

        @Override
        public int minY() {
            return -64;
        }

        @Override
        public int maxY() {
            return 511;
        }

        @Override
        public void spawnVillager(double x, double y, double z, String profession) {
            people.merge(BlockPos.asLong((int) Math.floor(x) >> 4, 0, (int) Math.floor(z) >> 4), 1, Integer::sum);
        }

        @Override
        public void spawnAnimal(double x, double y, double z, String type) {
            at.add(new double[]{x, z});
            beasts.merge(BlockPos.asLong((int) Math.floor(x) >> 4, 0, (int) Math.floor(z) >> 4), 1, Integer::sum);
        }
    }

    /** What a wagon three blocks wide meets on the main roads within a village: climbs of more than one in six, and steps of more than half a block. */
    private static void wagons(SettlementPlan p, Ground g) {
        Map<Long, Integer> of = new HashMap<>();
        for (RoadNetwork.PlacedLink k : RoadNetwork.linksOf(p.settlement)) of.put(k.l().key, k.l().cls);
        for (SettlementPlan.Street q : p.streets) {
            if (q.rank() != 0 || of.getOrDefault(q.link(), 99) > RoadNetwork.TRUNK) continue;
            double[] x = q.xs(), z = q.zs(), y = q.ys();
            for (int i = 1; i + 1 < x.length; i++) {
                road++;
                if (i + 7 < x.length) {
                    double d = 0;
                    for (int k = i; k < i + 6; k++) d += Math.hypot(x[k + 1] - x[k], z[k + 1] - z[k]);
                    if (Math.abs(y[i + 6] - y[i]) > 0.175 * d) {
                        steep++;
                        if (steep % 25 == 1 && climbs.length() < 400) climbs += String.format(Locale.ROOT, " %.0f %.0f %.0f;", x[i], y[i], z[i]);
                    }
                }
                double h = Math.atan2(z[i + 1] - z[i], x[i + 1] - x[i]), len = Math.hypot(x[i + 1] - x[i], z[i + 1] - z[i]);
                for (int o = -1; o <= 1; o++) {
                    double lx = 0, lz = 0, was = Double.NaN;
                    boolean lip = false;
                    for (double d = 0; d <= len + 0.01 && !lip; d += 0.25) {
                        double px = x[i] + Math.cos(h) * d - Math.sin(h) * o, pz = z[i] + Math.sin(h) * d + Math.cos(h) * o, level = y[i] + (y[i + 1] - y[i]) * Math.min(1, d / Math.max(0.01, len)), now = top(g, px, level, pz);
                        if (!Double.isNaN(was) && !Double.isNaN(now) && Math.abs(now - was) > 0.6) {
                            // over a corner one comes upon the column on either hand first
                            double c = top(g, lx, level, pz), e = top(g, px, level, lz);
                            lip = Math.floor(px) == Math.floor(lx) || Math.floor(pz) == Math.floor(lz) || !(Math.abs(was - c) < 0.6 && Math.abs(c - now) < 0.6 || Math.abs(was - e) < 0.6 && Math.abs(e - now) < 0.6);
                            if (lip && steps.length() < 1600) steps += String.format(Locale.ROOT, " %.1f %.2f %.1f side %d: %.2f %s, then %.2f %s;", px, level, pz, o, was, name(g, lx, was, lz), now, name(g, px, now, pz));
                        }
                        lx = px;
                        lz = pz;
                        was = now;
                    }
                    if (lip) {
                        lips++;
                        break;
                    }
                }
            }
        }
    }

    static String name(Ground g, double x, double top, double z) {
        return BuiltInRegistries.BLOCK.getKey(g.get((int) Math.floor(x), (int) Math.ceil(top) - 1, (int) Math.floor(z)).getBlock()).getPath();
    }

    /** The height somebody stands at in a column near a level; NaN where there is no floor. */
    static double top(Ground g, double x, double level, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        for (int y = (int) Math.floor(level) + 1; y > level - 3; y--) {
            var s = g.get(bx, y, bz).getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            if (!s.isEmpty()) return y + s.max(Direction.Axis.Y);
        }
        return Double.NaN;
    }

    /** Lets the light of all lamps spread through the drawn village and counts the walked columns near houses that stay dark: monsters appear there. */
    private static void light(SettlementPlan p, Ground g) {
        Map<Long, Integer> light = new HashMap<>();
        List<ArrayDeque<Long>> by = new ArrayList<>();
        for (int k = 0; k < 16; k++) by.add(new ArrayDeque<>());
        for (var e : g.put.entrySet()) {
            int k = e.getValue().getLightEmission();
            if (k > 1 && light.merge(e.getKey(), k, Math::max) == k) by.get(k).add(e.getKey());
        }
        for (int k = 15; k > 1; k--)
            for (Long c; (c = by.get(k).poll()) != null; ) {
                if (light.get(c) != k) continue;
                for (Direction d : Direction.values()) {
                    int x = BlockPos.getX(c) + d.getStepX(), y = BlockPos.getY(c) + d.getStepY(), z = BlockPos.getZ(c) + d.getStepZ();
                    int v = k - Math.max(1, g.get(x, y, z).getLightDampening());
                    long q = BlockPos.asLong(x, y, z);
                    if (v < 1 || light.getOrDefault(q, 0) >= v) continue;
                    light.put(q, v);
                    by.get(v).add(q);
                }
            }
        boolean[] near = new boolean[p.gw * p.gh];
        for (BuildingSite b : p.buildings)
            for (int z = Math.max(p.gz0, b.minZ() - 8); z < Math.min(p.gz0 + p.gh, b.minZ() + b.sizeZ() + 8); z++)
                for (int x = Math.max(p.gx0, b.minX() - 8); x < Math.min(p.gx0 + p.gw, b.minX() + b.sizeX() + 8); x++) near[(z - p.gz0) * p.gw + x - p.gx0] = true;
        // the back lanes of poor places have none on purpose; they are counted by themselves
        boolean[] quiet = new boolean[p.gw * p.gh];
        if (p.notes.contains("back lanes without lamps")) for (SettlementPlan.Street q : p.streets) {
            if (q.rank() < 2) continue;
            for (int i = 0; i + 1 < q.xs().length; i++)
                for (double u = 0; u < 1; u += 0.2)
                    for (int o = 0; o < 9; o++) {
                        int x = (int) Math.floor(q.xs()[i] + u * (q.xs()[i + 1] - q.xs()[i])) + o % 3 - 1 - p.gx0, z = (int) Math.floor(q.zs()[i] + u * (q.zs()[i + 1] - q.zs()[i])) + o / 3 - 1 - p.gz0;
                        if (x >= 0 && z >= 0 && x < p.gw && z < p.gh) quiet[z * p.gw + x] = true;
                    }
        }
        int dark = 0, all = 0;
        StringBuilder where = new StringBuilder();
        for (int z = p.gz0; z < p.gz0 + p.gh; z++)
            for (int x = p.gx0; x < p.gx0 + p.gw; x++) {
                byte k = p.kindAt(x, z);
                if (!near[(z - p.gz0) * p.gw + x - p.gx0] || k != Layout.STREET && k != Layout.SQUARE && k != Layout.QUAY && k != Layout.QUAY_EDGE && k != Layout.KERB && k != Layout.BRIDGE) continue;
                int y = at(x, z)[0] + 6;
                while (y > at(x, z)[0] - 8 && !g.get(x, y - 1, z).blocksMotion()) y--;
                boolean aside = quiet[(z - p.gz0) * p.gw + x - p.gx0];
                if (aside) lanes++;
                else all++;
                if (light.getOrDefault(BlockPos.asLong(x, y, z), 0) > 0 || light.getOrDefault(BlockPos.asLong(x, y - 1, z), 0) > 0) continue;
                if (aside) {
                    unlit++;
                    continue;
                }
                dark++;
                if (dark % 40 == 1 && where.length() < 260) where.append(" ").append(x).append(" ").append(y).append(" ").append(z).append(" (").append(k).append(")");
            }
        darkness += dark;
        walked += all;
        shades.add(String.format(Locale.ROOT, "%.1f %% dark of %d%s", 100.0 * dark / Math.max(1, all), all, dark > 0.01 * all ? where : ""));
    }

    /** Counts where a river or a brook could run out of its bed: a cell beside its water that was ground before the village and is open now. */
    private static void runs(SettlementPlan p, Ground g) {
        Set<Long> seen = new HashSet<>();
        for (long k : g.put.keySet()) {
            int x = BlockPos.getX(k), y = BlockPos.getY(k), z = BlockPos.getZ(k);
            int[] here = at(x, z);
            if (y >= here[0] || !open(g.get(x, y, z)) || !g.get(x, y, z).getFluidState().isEmpty()) continue;   // what was open or wet before stays so
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int[] q = at(x + d.getStepX(), z + d.getStepZ());
                if (q[1] == Terrain.DRY || y >= q[1] || y < q[0] || !g.get(x + d.getStepX(), y, z + d.getStepZ()).is(Blocks.WATER) || !seen.add(k)) continue;
                byte kind = p.kindAt(x, z);
                out.merge(kind == Layout.PLOT ? "in a house" : kind == Layout.GARDEN || kind == Layout.YARD ? "in a yard or garden" : kind == Layout.QUAY || kind == Layout.QUAY_EDGE ? "at a quay" : "elsewhere, kind " + kind, 1, Integer::sum);
                if (kind != Layout.QUAY && kind != Layout.QUAY_EDGE && leaks.length() < 600) leaks += " " + x + " " + y + " " + z + " kind " + kind + ";";
            }
        }
    }

    /** Where the feet are of somebody who comes to a column from {@code from}: at most one block up or down and two blocks of room; MIN_VALUE where nobody can. */
    static int feet(Ground g, int x, int from, int z) {
        for (int y = from + 1; y >= from - 1; y--) if (g.get(x, y - 1, z).blocksMotion() && !(y > from && high(g.get(x, y - 1, z))) && open(g.get(x, y, z)) && open(g.get(x, y + 1, z))) return y;
        return Integer.MIN_VALUE;
    }

    /** A block nobody gets onto from the ground beside it: it stops one half a block above its top. */
    static boolean high(BlockState s) {
        return s.getBlock() instanceof net.minecraft.world.level.block.FenceBlock || s.getBlock() instanceof net.minecraft.world.level.block.WallBlock || s.getBlock() instanceof FenceGateBlock;
    }

    static boolean open(BlockState s) {
        return !s.blocksMotion() || s.getBlock() instanceof DoorBlock || s.getBlock() instanceof FenceGateBlock || s.getBlock() instanceof TrapDoorBlock;
    }

    /** Whether somebody can walk from the cell before a door to a street, a square or a quay. */
    private static boolean reached(SettlementPlan p, Ground g, int x0, int y0, int z0) {
        int y = feet(g, x0, y0, z0);
        if (y == Integer.MIN_VALUE) return false;
        Set<Long> seen = new HashSet<>();
        ArrayDeque<int[]> next = new ArrayDeque<>();
        next.add(new int[]{x0, y, z0});
        while (!next.isEmpty() && seen.size() < 6000) {
            int[] q = next.poll();
            if (!seen.add(BlockPos.asLong(q[0], q[1], q[2]))) continue;
            byte k = p.kindAt(q[0], q[2]);
            if (k == Layout.STREET || k == Layout.SQUARE || k == Layout.QUAY || k == Layout.BRIDGE) return true;
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int x = q[0] + d.getStepX(), z = q[2] + d.getStepZ(), e = feet(g, x, q[1], z);
                if (e != Integer.MIN_VALUE) next.add(new int[]{x, e, z});
            }
        }
        return false;
    }

    /** With -Dshow=true: the ground round a door that nobody reaches, as kind and height of the floor against the door's. */
    private static void show(SettlementPlan p, Ground g, int x0, int y0, int z0) {
        for (int z = z0 - 9; z <= z0 + 9; z++) {
            StringBuilder o = new StringBuilder();
            for (int x = x0 - 9; x <= x0 + 9; x++) {
                int y = y0 + 6;
                while (y > y0 - 9 && !g.get(x, y - 1, z).blocksMotion()) y--;
                o.append(x == x0 && z == z0 ? " *" : " ").append("-SQPYGFUEBJKbvWT".charAt(p.kindAt(x, z))).append(y - y0);
            }
            System.out.println("MAP" + o);
        }
        for (int z = z0 - 4; z <= z0 + 4; z++)
            for (int x = x0 - 4; x <= x0 + 4; x++) {
                StringBuilder o = new StringBuilder("AT " + (x - x0) + " " + (z - z0) + ":");
                for (int y = y0 - 1; y <= y0 + 2; y++) o.append(' ').append(BuiltInRegistries.BLOCK.getKey(g.get(x, y, z).getBlock()).getPath());
                System.out.println(o);
            }
    }

    /** Draws a place, {@code wide} with all that lies round it, and counts what broke off or is missing. */
    /** With -Dfields=true every place is drawn with its fields and roads, not only one in ten. */
    private static final boolean FIELDS = Boolean.getBoolean("fields");
    /** With -Dplans=true nothing is drawn. */
    private static final boolean PLANS = Boolean.getBoolean("plans");

    /** How high an animal stands in a column that it comes to from {@code from}: a jump of a good block, three down, room for a sheep; NaN if it cannot. */
    private static double hoof(Ground g, int x, double from, int z) {
        for (int y = (int) Math.floor(from + 1.2); y >= from - 4; y--) {
            BlockState b = g.get(x, y, z);
            if (!b.getFluidState().isEmpty()) return Double.NaN;
            var s = b.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            if (s.isEmpty()) continue;
            double top = y + s.max(Direction.Axis.Y);
            if (top > from + 1.2 || top < from - 3) return Double.NaN;
            for (int a = y + 1; a < top + 1.3; a++) if (!g.get(x, a, z).getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()) return Double.NaN;
            return top;
        }
        return Double.NaN;
    }

    /** The fields of a place as they are drawn. */
    private record Drawn(SettlementPlan p, Map<Long, FieldNet.Field[]> chunks) {
        FieldNet.Field at(int x, int z) {
            return chunks.computeIfAbsent(BlockPos.asLong(x >> 4, 0, z >> 4), k -> Fields.shown(p, x & ~15, z & ~15, RoadTile.of(x >> 4, z >> 4), 0))[(z & 15) << 4 | x & 15];
        }
    }

    /** Whether an animal of an enclosed pasture can get out of it, and where. */
    private static void strays(SettlementPlan p, Ground g, Drawn net, FieldNet.Field f, double[] at) {
        int x0 = (int) Math.floor(at[0]), z0 = (int) Math.floor(at[1]);
        Map<Long, long[]> seen = new HashMap<>();   // from where, how far outside
        ArrayDeque<double[]> next = new ArrayDeque<>();
        seen.put(BlockPos.asLong(x0, 0, z0), new long[]{0, 0});
        next.add(new double[]{x0, g.surface(x0, z0), z0, 0});
        pens++;
        int T = Terrain.size(), tx = Math.floorDiv(x0, T), tz = Math.floorDiv(z0, T);
        boolean wide = false;   // the pasture goes on in the next terrain tile
        while (!next.isEmpty() && seen.size() < 200000) {
            double[] q = next.poll();
            if (!wide && q[3] == 0 && (Math.floorDiv((int) q[0], T) != tx || Math.floorDiv((int) q[2], T) != tz)) {
                wide = true;
                across++;
            }
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int x = (int) q[0] + d.getStepX(), z = (int) q[2] + d.getStepZ();
                long k = BlockPos.asLong(x, 0, z);
                if (seen.containsKey(k)) continue;
                double y = hoof(g, x, q[1], z);
                if (Double.isNaN(y)) continue;
                long far = net.at(x, z) == f ? 0 : (long) q[3] + 1;
                seen.put(k, new long[]{BlockPos.asLong((int) q[0], 0, (int) q[2]), far});
                next.add(new double[]{x, y, z, far});
                if (far < 7) continue;
                stray++;
                long b = k;
                while (seen.get(b)[1] > 1) b = seen.get(b)[0];
                if (strays.length() < 500) strays += String.format(Locale.ROOT, " %d %d %d (%s);", BlockPos.getX(b), g.surface(BlockPos.getX(b), BlockPos.getZ(b)), BlockPos.getZ(b), p.land.kind);
                if (Boolean.getBoolean("show")) hole(p, g, net, f, BlockPos.getX(b), BlockPos.getZ(b));
                return;
            }
        }
    }

    /** Prints the blocks round a hole in a fence: how high the ground is, and what stands on it. */
    private static void hole(SettlementPlan p, Ground g, Drawn net, FieldNet.Field f, int x0, int z0) {
        StringBuilder o = new StringBuilder("HOLE " + x0 + " " + z0 + " " + p.land.kind + (f.common ? ", between the houses" : "") + ", fenced " + p.land.shut(f) + ", style " + p.boundaryStyle + ", ground " + g.get(x0, g.surface(x0, z0) - 1, z0) + "\n");
        for (int z = z0 - 6; z <= z0 + 6; z++) {
            for (int x = x0 - 8; x <= x0 + 8; x++) {
                int s = g.surface(x, z), n = 0;
                while (n < 5 && !g.get(x, s + n, z).getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()) n++;
                String b = n == 0 ? "." : BuiltInRegistries.BLOCK.getKey(g.get(x, s, z).getBlock()).getPath();
                o.append(String.format(Locale.ROOT, "%s%3d%-3s%d ", net.at(x, z) == f ? "" : Fields.kind(net.at(x, z)) == ' ' ? "'" : "" + Fields.kind(net.at(x, z)), s, b.length() > 3 ? b.substring(b.lastIndexOf('_') + 1).substring(0, Math.min(3, b.length() - b.lastIndexOf('_') - 1)) : b, n));
            }
            o.append('\n');
        }
        System.out.println(o);
    }

    private static boolean field(FieldNet.Field[] of) {
        for (FieldNet.Field f : of) if (f != null && Fields.kind(f) == ' ') return true;
        return false;
    }

    /** How many gates stand side by side in the fences of the fields, and whether fields are left out where nobody thinks of their village. */
    private static void edges(SettlementPlan p, Ground g) {
        Set<Long> open = new HashSet<>(), seen = new HashSet<>();
        for (var e : g.put.entrySet())
            if (e.getValue().getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock) {
                int x = BlockPos.getX(e.getKey()), z = BlockPos.getZ(e.getKey());
                if (p.kindAt(x, z) == Layout.NONE && !p.builtNear(x, z, 2)) open.add(BlockPos.asLong(x, 0, z));
            }
        for (long k : open) {
            if (!seen.add(k)) continue;
            ArrayDeque<Long> next = new ArrayDeque<>(List.of(k));
            int n = 0;
            while (!next.isEmpty()) {
                long q = next.poll();
                n++;
                for (int a = 0; a < 9; a++) {
                    long o = BlockPos.asLong(BlockPos.getX(q) + a % 3 - 1, 0, BlockPos.getZ(q) + a / 3 - 1);
                    if (open.contains(o) && seen.add(o)) next.add(o);
                }
            }
            gates.merge(n, 1, Integer::sum);
            if (n > 4 && rows.length() < 300) rows += " " + n + " at " + BlockPos.getX(k) + " " + BlockPos.getZ(k) + ";";
        }
        FieldNet net = p.land.net;
        for (int z = (net.z0 * FieldNet.S >> 4) - 4; z <= ((net.z0 + net.h) * FieldNet.S >> 4) + 4; z++)
            for (int x = (net.x0 * FieldNet.S >> 4) - 4; x <= ((net.x0 + net.w) * FieldNet.S >> 4) + 4; x++) {
                if (!p.land.touches(x << 4, z << 4, 64) || !field(Fields.shown(p, x << 4, z << 4, RoadTile.of(x, z), 0))) continue;
                fields++;
                if (SettlementPlacer.near((x << 4) + 8, (z << 4) + 8, 12).stream().anyMatch(q -> q.s().id() == p.settlement.id())) continue;
                cut++;
                if (cuts.length() < 300) cuts += " " + (x << 4) + " " + (z << 4) + ";";
            }
        for (String s : p.notes) {
            if (!s.startsWith("a street passes over the parapets of ")) continue;
            String[] q = s.split(" ");
            heads += Integer.parseInt(q[7]);
            walls += Integer.parseInt(q[12]);
        }
    }

    /** Whether every road that comes in ends at a street that leads on to the middle. */
    static void ends(SettlementPlan p) {
        if (p.rejected) return;
        Set<Long> way = new HashSet<>();
        ArrayDeque<int[]> next = new ArrayDeque<>();
        for (int d = 0; d < 40 && next.isEmpty(); d++)
            for (int z = p.centreZ - d; z <= p.centreZ + d; z++) for (int x = p.centreX - d; x <= p.centreX + d; x++) if (next.isEmpty() && Layout.walk(p.kindAt(x, z))) next.add(new int[]{x, z});
        while (!next.isEmpty()) {
            int[] q = next.poll();
            if (!way.add(BlockPos.asLong(q[0], 0, q[1]))) continue;
            for (Direction d : Direction.Plane.HORIZONTAL) if (Layout.walk(p.kindAt(q[0] + d.getStepX(), q[1] + d.getStepZ()))) next.add(new int[]{q[0] + d.getStepX(), q[1] + d.getStepZ()});
        }
        for (RoadNetwork.PlacedLink pl : RoadNetwork.linksOf(p.settlement)) {
            RoadNetwork.Joint j = RoadNetwork.joint(pl.l(), p.settlement);
            roadsIn++;
            boolean met = false, street = false;
            if (j != null) for (int z = -4; z <= 4; z++) for (int x = -4; x <= 4; x++) met |= way.contains(BlockPos.asLong((int) Math.floor(j.x()) + x, 0, (int) Math.floor(j.z()) + z));
            for (SettlementPlan.Street s : p.streets) street |= s.link() == pl.l().key;
            if (met) continue;
            double near = 1e9;
            if (j != null) for (long k : way) near = Math.min(near, Math.hypot(BlockPos.getX(k) + 0.5 - j.x(), BlockPos.getZ(k) + 0.5 - j.z()));
            lostRoads++;
            if (lost.length() < 1500) lost += String.format(Locale.ROOT, " %d %d class %d: %s;", p.centreX, p.centreZ, pl.l().cls, j == null ? "no joint" : String.format(Locale.ROOT, "%.0f %.0f, %.0f from the middle, plan %d wide, %s", j.x(), j.z(), Math.hypot(j.x() - p.centreX, j.z() - p.centreZ), p.gw, street ? "a street that leads nowhere, the nearest one of " + way.size() + " cells that does is " + Math.round(near) + " away" : p.inGrid((int) j.x(), (int) j.z()) ? "no street" : "outside the plan"));
        }
    }

    private static int beds(Ground g) {
        int n = 0;
        for (BlockState b : g.put.values()) if (b.getBlock() instanceof net.minecraft.world.level.block.BedBlock && b.getValue(net.minecraft.world.level.block.BedBlock.PART) == net.minecraft.world.level.block.state.properties.BedPart.FOOT) n++;
        return n;
    }

    private static int sum(Map<Long, Integer> n) {
        return n.values().stream().mapToInt(i -> i).sum();
    }

    private static int most(Map<Long, Integer> n) {
        return n.values().stream().mapToInt(i -> i).max().orElse(0);
    }

    private static String draw(SettlementPlan p, boolean wide) {
        Ground g = new Ground(false);
        int was = broken, less = thin, said = warned;
        int x0 = p.gx0, z0 = p.gz0, x1 = p.gx0 + p.gw - 1, z1 = p.gz0 + p.gh - 1;
        FieldNet net = p.land.net;
        if (wide && net != null) {   // as far as the fields go
            x0 = Math.min(x0, net.x0 * FieldNet.S);
            z0 = Math.min(z0, net.z0 * FieldNet.S);
            x1 = Math.max(x1, (net.x0 + net.w) * FieldNet.S);
            z1 = Math.max(z1, (net.z0 + net.h) * FieldNet.S);
        }
        for (int z = z0 >> 4; z <= z1 >> 4; z++)
            for (int x = x0 >> 4; x <= x1 >> 4; x++) {
                if ((x < p.gx0 >> 4 || x > p.gx0 + p.gw - 1 >> 4 || z < p.gz0 >> 4 || z > p.gz0 + p.gh - 1 >> 4) && !Fields.near(p, x << 4, z << 4, RoadTile.of(x, z), 0)) continue;
                g.chunkX = x;
                g.chunkZ = z;
                g.drawing = true;
                drawn++;
                try {
                    if (wide) SettlementPlacer.placeChunk(g, x, z);
                    else SettlementPlacer.draw(p, g, x, z);
                } catch (Throwable e) {
                    broken++;
                    StackTraceElement at = e.getStackTrace().length > 0 ? e.getStackTrace()[0] : null;
                    if (fault.length() < 600) fault += " chunk " + x + " " + z + ": " + e + " at " + at + ";";
                }
            }
        g.drawing = false;
        runs(p, g);
        light(p, g);
        wagons(p, g);
        int herd = sum(g.beasts), most = most(g.beasts), folk = sum(g.people), together = most(g.people);
        animals = Math.max(animals, herd);
        crowd = Math.max(crowd, most);
        people = Math.max(people, folk);
        gathered = Math.max(gathered, together);
        if (wide && net != null) edges(p, g);
        if (wide && net != null) {   // every herd that was planned has somebody on its pasture
            Set<FieldNet.Field> grazed = new HashSet<>(), met = new HashSet<>();
            for (Land.Beast b : p.land.beasts) grazed.add(net.at(b.x() + 0.5, b.z() + 0.5));
            for (double[] q : g.at) met.add(net.at(q[0], q[1]));
            herds += grazed.size();
            for (FieldNet.Field f : grazed) if (!met.contains(f)) bare++;
            Set<FieldNet.Field> tried = new HashSet<>();
            Drawn drawn = new Drawn(p, new HashMap<>());
            for (double[] q : g.at) {
                FieldNet.Field f = drawn.at((int) Math.floor(q[0]), (int) Math.floor(q[1]));
                if (grazed.contains(f) && !f.open && tried.add(f)) strays(p, g, drawn, f, q);
            }
        }
        if (most > CROWD || herd > HERD) crowded += " " + p.centreX + " " + p.centreZ + " has " + herd + " animals, " + most + " in one chunk;";
        int here = beds(g);   // with those of the farms and inns outside
        beds += here;
        folks += folk;
        if (folk > here) crammed += " " + p.centreX + " " + p.centreZ + " has " + folk + " people for " + here + " beds;";
        if (together > CROWD || folk > 5 * p.buildings.size() + 20) crowded += " " + p.centreX + " " + p.centreZ + " has " + folk + " people, " + together + " in one chunk;";
        for (BuildingSite b : p.buildings) {
            Ground one = new Ground(true);
            BuildingCatalogue.place(b, one);
            int want = 0, have = 0, sleep = beds(one);
            if (sleep < b.type().beds(b.variant()) && b.repair() > 0) System.out.println("BEDS " + sleep + " of " + b.type().beds(b.variant()) + " in " + b);
            if (sleep < b.type().beds(b.variant()) && b.repair() > 0) bedless.merge(b.type() + " " + b.variant(), b.type().beds(b.variant()) - sleep, Integer::sum);
            Map<String, Integer> gone = new TreeMap<>();
            StringBuilder where = new StringBuilder();
            for (var e : one.put.entrySet()) {
                if (e.getValue().isAir() || !e.getValue().blocksMotion()) continue;
                want++;
                if (g.put.containsKey(e.getKey()) && !g.put.get(e.getKey()).isAir()) have++;
                else if (gone.merge(BuiltInRegistries.BLOCK.getKey(e.getValue().getBlock()).getPath(), 1, Integer::sum) == 1) {
                    int x = BlockPos.getX(e.getKey()), z = BlockPos.getZ(e.getKey());
                    where.append(" ").append(x).append(" ").append(BlockPos.getY(e.getKey())).append(" ").append(z).append(" in ground of kind ").append(p.kindAt(x, z));
                }
            }
            houses++;
            int high = Integer.MIN_VALUE;
            for (int z = b.minZ() - 1; z <= b.minZ() + b.sizeZ(); z++)
                for (int x = b.minX() - 1; x <= b.minX() + b.sizeX(); x++) high = Math.max(high, at(x, z)[1] == Terrain.DRY ? high : at(x, z)[1]);
            if (high != Integer.MIN_VALUE) waterside++;
            if (high > b.groundY()) {
                flooded++;
                if (runs.length() < 600) runs += " " + b.type() + " at " + b.minX() + " " + b.groundY() + " " + b.minZ() + ", water up to " + (high - 1) + ";";
            }
            for (int[] d : BuildingCatalogue.doors(b)) {
                if (d[2] != BuildingCatalogue.DOOR_FRONT) continue;
                doors++;
                int x = b.worldX(d[0], d[1]), z = b.worldZ(d[0], d[1]);
                if (doors % 7 == 0) {   // now and then a stone before the door: the check has to see it
                    long at = BlockPos.asLong(x, b.groundY() + 1, z);
                    BlockState there = g.put.put(at, Ground.STONE);
                    barred++;
                    if (!reached(p, g, x, b.groundY(), z)) noticed++;
                    if (there == null) g.put.remove(at);
                    else g.put.put(at, there);
                }
                if (reached(p, g, x, b.groundY(), z)) continue;
                shut++;
                if (Boolean.getBoolean("show")) {
                    show(p, g, x, b.groundY(), z);
                    System.out.println("AT " + b.type() + " variant " + b.variant() + " facing " + b.facing() + " corner " + b.minX() + " " + b.groundY() + " " + b.minZ() + " seed " + b.seed() + "L " + b.palette().tradition() + " wealth " + b.wealth() + " repair " + b.repair() + " floors " + b.floors()
                            + " garden " + b.garden() + " joined " + b.joinLeft() + " " + b.joinRight() + " side " + b.side() + " land " + java.util.Arrays.toString(b.terrainLocal()));
                }
                if (closed.length() < 600) closed += " " + b.type() + " at " + x + " " + b.groundY() + " " + z + ";";
            }
            if (have >= 0.95 * want && want > 0) continue;
            thin++;
            if (fault.length() < 600) fault += " " + b.type() + " at " + b.minX() + " " + b.minZ() + " has " + have + " of " + want + " blocks, without " + gone + where + ";";
        }
        return broken == was && thin == less && warned == said ? "" : ", DRAWING BROKEN OFF in " + (broken - was) + " chunks, " + (thin - less) + " houses not whole, " + (warned - said) + " warnings";
    }

    /** What the game would write to its log as a warning or an error: some code goes on without a road or a light it could not make. */
    private static void listen() {
        var a = new AbstractAppender("growth", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent e) {
                if (!e.getLevel().isMoreSpecificThan(Level.WARN) || !e.getLoggerName().contains("terraindiffusion")) return;
                warned++;
                if (fault.length() < 600) fault += " " + e.getMessage().getFormattedMessage() + (e.getThrown() == null ? "" : " " + e.getThrown()) + ";";
            }
        };
        a.start();
        ((org.apache.logging.log4j.core.Logger) LogManager.getRootLogger()).addAppender(a);
    }

    // ================================================================================================= places

    private static void climate(Object[] c) {
        float t = ((Number) c[1]).floatValue(), a = (float) (((Number) c[2]).doubleValue() / Math.sqrt(2) * 100), p = ((Number) c[3]).floatValue();
        SiteClimate.setSource((i, j) -> new float[]{100, t + 0.65f, a, p, 30});
        for (int i = 1; i < 0x3FFF; i++) {
            TDBiome b = TDBiome.byId(i);
            if (b != null && b.path.equals(c[4])) {
                biome = (short) i;
                break;
            }
        }
    }

    /** The settlements of each climate: listing them takes longer than planning one. */
    private static final Map<Object, List<SettlementIndex.Placed>> LISTED = new HashMap<>();

    private static SettlementIndex.Settlement find(int n, Object climate) {
        List<SettlementIndex.Placed> all = new ArrayList<>(LISTED.computeIfAbsent(climate, c -> SettlementIndex.inland(-12000, -12000, 12000, 12000)));
        all.sort(Comparator.<SettlementIndex.Placed>comparingInt(p -> Math.abs(p.s().buildings() - n)).thenComparingLong(p -> Math.abs((long) p.s().x()) + Math.abs(p.s().z())));
        for (SettlementIndex.Placed p : all) {
            SettlementIndex.Placed q = SettlementIndex.onGround(p);
            if (q != null) return q.s();
        }
        throw new IllegalStateException("no settlement");
    }

    /** Columns of rivers that a place has built over, and where the first is: streets, quays, houses and yards; bridges and jetties stand in them. */
    private static int filled;
    private static String where;

    private static int overRiver(SettlementPlan p) {
        int n = 0;
        Map<Byte, String> first = new TreeMap<>();
        Map<Byte, Integer> many = new TreeMap<>();
        for (int z = p.gz0; z < p.gz0 + p.gh; z++)
            for (int x = p.gx0; x < p.gx0 + p.gw; x++) {
                byte k = p.kindAt(x, z);
                if (k == Layout.NONE || k == Layout.BRIDGE || k == Layout.JETTY) continue;
                int[] q = at(x, z);
                if (q[1] == Terrain.DRY || q[2] != 0) continue;
                n++;
                first.putIfAbsent(k, x + " " + z);
                many.merge(k, 1, Integer::sum);
            }
        where = "";
        for (var e : many.entrySet()) where += ", " + e.getValue() + " of kind " + e.getKey() + " from " + first.get(e.getKey());
        return n;
    }

    /** Plans a place; the share of its buildings that stand. */
    private static double plan(int no, String on, Object[] air, int n, long of, double degrees) {
        ground = on;
        seed = of;
        turn = Math.toRadians(degrees);
        climate(air);
        SettlementIndex.clear();
        SettlementIndex.Settlement s = find(n, air[0]);
        ox = s.x();
        oz = s.z();
        brook = new BrookLand(s.x(), s.z(), of, turn, 1.0, 70, 0);
        Terrain.source = GrowthCheck::tile;
        Country.source = GrowthCheck::sheet;
        Terrain.clear();
        RoadNetwork.clear();
        SettlementPlanner.clearCache();
        RoadTile.clear();
        long t0 = System.nanoTime();
        SettlementPlan p = SettlementPlanner.plan(s);
        int over = p.rejected ? 0 : overRiver(p);
        filled += over;
        double took = (System.nanoTime() - t0) / 1e9;
        if (!p.rejected) TrunkCheck.look(p);
        ends(p);
        if (!p.rejected) {
            int T = Terrain.size();
            BridgeEnds b = new BridgeEnds();
            if (bridges == null) bridges = new BridgeEnds();
            b.look(p.gx0 - 64, p.gz0 - 64, p.gx0 + p.gw + 64, p.gz0 + p.gh + 64);
            for (int z = Math.floorDiv(p.gz0, T); z * T < p.gz0 + p.gh; z++) for (int x = Math.floorDiv(p.gx0, T); x * T < p.gx0 + p.gw; x++) b.edges(x * T, z * T);
            bridges.open += b.open;
            bridges.longest = Math.max(bridges.longest, b.longest);
            bridges.bridges += b.bridges;
            bridges.cut += b.cut;
            bridges.wet += b.wet;
            bridges.edges += b.edges;
            bridges.decks += b.decks;
            bridges.deep += b.deep;
            bridges.amiss += b.amiss;
            bridges.where += b.where;
            bridges.lost += b.lost;
        }
        String ill = p.rejected || PLANS ? "" : draw(p, FIELDS || no % 10 == 0);
        double share = p.rejected ? 0 : p.placedBuildings / (double) Math.max(1, p.targetBuildings);
        System.out.printf(Locale.ROOT, "%-4s %3d %-12s %-9s seed %3d, %3.0f degrees: %3d of %3d, %s, %d streets, %.1f s%s%s%n", share < LEAST ? "FEW" : "ok", no, on, air[0], of, degrees, p.placedBuildings, p.targetBuildings,
                p.rejected ? "rejected: " + p.reason : p.form, p.streets.size(), took, ill + p.notes.stream().filter(q -> q.contains("bank") || q.contains("dark") || q.contains("terrace") || q.contains("parapets")).toList() + (over > 0 ? ", RIVER BUILT OVER" + where : ""), share < LEAST ? " " + p.notes : "");
        return share;
    }

    /** Binds the block tags, which the game does only when it loads a world: without them every question for a tag says no. */
    static void tags() {
        com.github.xandergos.terraindiffusionmc.village.building.WarmthCheck.tags();
        if (!net.minecraft.world.level.block.Blocks.OAK_DOOR.defaultBlockState().is(net.minecraft.tags.BlockTags.DOORS)) throw new IllegalStateException("the block tags are not bound: an oak door is no door");
    }

    /** A game folder with empty files in place of the terrain models, which are never asked here: else the game would fetch them, two gigabytes. */
    private static void standIns(Path game) throws java.io.IOException {
        Path models = Files.createDirectories(game.resolve("terrain-diffusion-models")), config = Files.createDirectories(game.resolve("config")).resolve("terrain-diffusion-mc.properties");
        if (!Files.exists(config) || !Files.readString(config).contains("validate_model=false")) Files.writeString(config, "validate_model=false\n");
        for (String n : new String[]{"base_model.onnx", "coarse_model.onnx", "decoder_model.onnx", "pipeline_data.json"}) if (!Files.exists(models.resolve(n))) Files.createFile(models.resolve(n));
        Path numbers = models.resolve("world_pipeline_config.json");
        if (!Files.exists(numbers)) Files.writeString(numbers, """
                {"coarse_means": [0, 0, 0, 0, 0, 0], "coarse_stds": [1, 1, 1, 1, 1, 1], "coarse_pooling": 1, "cond_snr": [0.5, 0.5, 0.5, 0.5, 0.5],
                 "frequency_mult": [1, 1, 1, 1, 1], "latent_compression": 8, "native_resolution": 30, "residual_mean": 0, "residual_std": 1}
                """);
    }

    /** The game's lists, and a world whose list of places does not need the terrain models. */
    static void prepare(String game) throws Exception {
        standIns(Path.of(game));
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        tags();
        listen();
        SettlementListCheck.game(Path.of(game));
        SiteSurvey.source = (i, j, n) -> {
            float[][] d = new float[6][n * n];
            Arrays.fill(d[0], 100);
            Arrays.fill(d[1], 95);
            Arrays.fill(d[2], 90);
            Arrays.fill(d[4], -1);
            return d;
        };
        SiteSearch.setGround((i, j, n, c) -> {
            float[] e = new float[n * n];
            Arrays.fill(e, 100);
            return new SiteSearch.Land(e, null);
        });
        Trades.rock = (x, z) -> y -> Blocks.STONE.defaultBlockState();
        // (at scale 4: heights of a hundred blocks are not yet mountains)
        var scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        scale.set(null, 4);
        SettlementIndex.setForTools(4, 11, 1.0);
        SettlementIndex.clear();
    }

    /** The rolling country with its rivers, in a climate by its number, far and wide. */
    static void country(int air) {
        ground = "country";
        seed = 100 + air;
        climate(CLIMATE[air]);
        SettlementIndex.clear();
        Terrain.source = GrowthCheck::tile;
        Country.source = GrowthCheck::sheet;
        Terrain.clear();
        RoadNetwork.clear();
        SettlementPlanner.clearCache();
        RoadTile.clear();
    }

    public static void main(String[] args) throws Exception {
        prepare(args[0]);
        KeptTree.inGame();   // (with the living trees, as in a new world)
        int places = args.length > 1 ? Integer.parseInt(args[1]) : 220;
        Set<Integer> only = new HashSet<>();
        for (int i = 2; i < args.length; i++) only.add(Integer.parseInt(args[i]));
        int few = 0;
        double sum = 0;
        Map<String, double[]> by = new TreeMap<>();
        for (int i = 0; i < places; i++) {
            if (!only.isEmpty() && !only.contains(i)) continue;
            String on = i == 0 ? "brook" : GROUND[i % GROUND.length];
            // every ground meets every climate and size: the three counts share no factor in step
            Object[] air = CLIMATE[i == 0 ? 2 : (i / GROUND.length * 2 + i) % CLIMATE.length];
            int n = i == 0 ? 60 : SIZE[(i / GROUND.length * 3 + i) % SIZE.length];
            double share = plan(i, on, air, n, i == 0 ? 10 : 100 + i, i == 0 ? 150 : i * 47 % 360);
            if (share < LEAST) few++;
            sum += Math.min(1, share);
            double[] g = by.computeIfAbsent(on, k -> new double[3]);
            g[0]++;
            g[1] += Math.min(1, share);
            if (share < LEAST) g[2]++;
        }
        for (var e : by.entrySet()) System.out.printf(Locale.ROOT, "     %-12s %3.0f places, %.0f %% of their buildings stand, %.0f under %.0f %%%n", e.getKey(), e.getValue()[0], 100 * e.getValue()[1] / e.getValue()[0], e.getValue()[2], 100 * LEAST);
        System.out.printf(Locale.ROOT, "%s %d of %d places found room for less than %.0f %% of their buildings; %.1f %% stand on average%n", few == 0 ? "PASS" : "FAIL", few, (int) by.values().stream().mapToDouble(g -> g[0]).sum(), 100 * LEAST, 100 * sum / Math.max(1, by.values().stream().mapToDouble(g -> g[0]).sum()));
        System.out.println((filled == 0 ? "PASS " : "FAIL ") + filled + " columns of rivers are built over by something else than bridges and jetties");
        boolean whole = broken == 0 && thin == 0 && warned == 0;
        System.out.println((beyond == 0 ? "PASS " : "FAIL ") + beyond + " looks of a drawing beyond its own chunk" + over);
        whole &= beyond == 0;
        System.out.println((whole ? "PASS" : "FAIL") + " drawings broken off: " + broken + " of " + drawn + " chunks; houses not whole: " + thin + " of " + houses + "; warnings in the log: " + warned + fault);
        boolean linked = bridges == null || BridgeEnds.planted() & bridges.report();
        System.out.println((stray == 0 ? "PASS " : "FAIL ") + stray + " of " + pens + " herds can get out of their pasture, " + across + " of these pastures lie in more than one terrain tile" + strays);
        if (fields > 0) System.out.println((cut == 0 && gates.keySet().stream().allMatch(n -> n < 5) ? "PASS " : "LOOK ") + cut + " of " + fields + " chunks with fields are cut off at the end of what a village may reach" + cuts
                + "; gates in the fences by columns side by side " + gates + rows + "; streets over the parapets of " + heads + " bridge heads and " + walls + " quays and terraces");
        System.out.println((lostRoads == 0 ? "PASS " : "FAIL ") + lostRoads + " of " + roadsIn + " roads that come in have no street to the middle" + lost);
        System.out.println((crammed.isEmpty() ? "PASS " : "FAIL ") + folks + " people for " + beds + " beds" + crammed + (bedless.isEmpty() ? "" : "; fewer beds than the type says: " + bedless));
        System.out.println((crowded.isEmpty() && bare == 0 ? "PASS " : "FAIL ") + "at most " + animals + " animals in a place, " + crowd + " in one chunk; at most " + people + " people, " + gathered + " in one chunk; " + bare + " of " + herds + " herds have no animal" + crowded);
        System.out.println((flooded == 0 ? "PASS " : "FAIL ") + flooded + " of " + waterside + " houses by the water have some at their edge that stands higher than their floor" + runs);
        System.out.println((leaks.isEmpty() ? "PASS " : "FAIL ") + "cells beside water that the villages have opened: " + out + leaks);
        System.out.println((shut == 0 ? "PASS " : "FAIL ") + shut + " of " + doors + " front doors have no way to a street, two blocks high and without a jump of more than one" + closed);
        System.out.println(String.format(Locale.ROOT, "%s %.2f %% of %d walked blocks near houses have no light", darkness < 0.01 * walked ? "PASS" : "DARK", 100.0 * darkness / Math.max(1, walked), walked) + (lanes == 0 ? "" : String.format(Locale.ROOT, "; of %d in the back lanes of poor places %.1f %%", lanes, 100.0 * unlit / lanes)) + shades);
        System.out.println((steep == 0 && lips == 0 ? "PASS " : "CART ") + steep + " of " + road + " samples of main roads climb more than one in six" + climbs + " " + lips + " have a step of more than half a block" + steps);
        System.out.println((noticed == barred ? "PASS " : "FAIL ") + noticed + " of " + barred + " doors with a stone before them are seen to be shut");
        boolean trunks = TrunkCheck.report();
        // (in this program, since starting one more takes longer than the few hundred places that are tried)
        ClearAirCheck.sample();
        System.exit(few == 0 && filled == 0 && whole && trunks && flooded == 0 && crowded.isEmpty() && bare == 0 && lostRoads == 0 && stray == 0 && linked && crammed.isEmpty() && leaks.isEmpty() && shut == 0 && noticed == barred ? 0 : 1);
    }
}
