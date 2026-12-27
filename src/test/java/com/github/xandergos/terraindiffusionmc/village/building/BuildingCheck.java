package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province;
import com.github.xandergos.terraindiffusionmc.village.BlockSink;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.AbstractBannerBlock;
import net.minecraft.world.level.block.AbstractCandleBlock;
import net.minecraft.world.level.block.BaseTorchBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.TripWireHookBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Self-checking test of the village buildings (run its main; optional arguments: seeds per case, a type's name or "all", a
 * tradition's name or "all", a state of repair). Every type in every tradition, size, facing, joined or free, with and without garden, on flat and sloping
 * plots keeps these rules: the design is a pure function of its site and comes out the same chunk by chunk; nothing is drawn
 * outside the plot; all blocks hang together with the ground; every door is walked through from the street; every bed,
 * and workplace is reached on foot by a villager (no ladders, no shut gates, no step of more than a block), every floor by a
 * player who opens gates; each has the beds its type promises; no hole in a floor to fall through; no floor under a roof without lamp light, so no monster
 * appears indoors; no still water with air at its side, which would run out into the yard; no flower pots standing about outdoors. At the end the time per building, after warming up.
 */
public final class BuildingCheck {
    private static final int GY = 64, BELOW = 8, HIGH = 84;
    private static final String[] RULES = {"outside the plot", "differs by chunk", "not a pure function", "hanging in the air", "door blocked", "bed out of reach",
            "work block out of reach", "beds missing", "dark floor", "floor hole", "exception", "floor out of reach", "villager not on a walkable place", "hearth without a fire", "drawing never ends", "falls off", "sign without words", "shutter without a window", "too many animals", "home without a fire", "water runs out", "flower pot in the open", "no way for a wagon"};
    /** Seconds a single drawing may take before it counts as never ending (it takes about a millisecond). */
    private static final int PATIENCE = 5;
    /** The most animals one building may bring with it; a byre or a coop holds about four. */
    private static final int HERD = 6;
    /** The most animals and people met at each type, {animals, people}. */
    private static final Map<BuildingType, int[]> CROWD = new TreeMap<>();

    /** Flat or sloping ground with the drawn blocks on it. */
    static class World implements BlockSink {
        final Map<Long, BlockState> m = new HashMap<>();
        final List<double[]> people = new ArrayList<>();
        int cx = Integer.MIN_VALUE, cz, slope, raised, outside, blank, beasts;   // raised: how much higher than its floor all the land about a building is
        BuildingSite site;

        /** The ground rises or falls behind the front wall. */
        int g(int x, int z) {
            if (slope == 0 || site == null) return GY + raised;
            int back = switch (site.facing()) {
                case SOUTH -> site.minZ() + site.plotDepth() - 1 - z;
                case NORTH -> z - site.minZ();
                case EAST -> site.minX() + site.plotDepth() - 1 - x;
                default -> x - site.minX();
            };
            return GY + Math.max(-4, Math.min(slope > 1 ? 9 : 5, back <= 0 ? 0 : back * slope / 7));
        }

        public boolean writable(int x, int z) { return cx == Integer.MIN_VALUE || x >> 4 == cx && z >> 4 == cz; }

        public BlockState get(int x, int y, int z) {
            BlockState s = m.get(BlockPos.asLong(x, y, z));
            if (s != null) return s;
            int g = g(x, z);
            return y < g - 1 ? Blocks.DIRT.defaultBlockState() : y == g - 1 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.AIR.defaultBlockState();
        }

        public void set(int x, int y, int z, BlockState s) {
            if (x < site.minX() || z < site.minZ() || x >= site.minX() + site.sizeX() || z >= site.minZ() + site.sizeZ()) outside++;
            if (s.getBlock() instanceof net.minecraft.world.level.block.WallHangingSignBlock) blank++;
            if (writable(x, z)) m.put(BlockPos.asLong(x, y, z), s);
        }

        /** Every line has its words in the language file. */
        public void sign(int x, int y, int z, BlockState s, String[] lines) {
            set(x, y, z, s);
            boolean any = false, known = true;
            for (String l : lines) if (!l.isEmpty()) { any = true; known &= words().contains('"' + l + '"'); }
            if (any && known) blank--;
        }

        public int surface(int x, int z) { return g(x, z); }
        public int waterSurface(int x, int z) { return Integer.MIN_VALUE; }
        public int minY() { return 0; }
        public int maxY() { return 320; }
        public void spawnVillager(double x, double y, double z, String p) { people.add(new double[]{x, y, z}); }
        @Override public void spawnAnimal(double x, double y, double z, String kind) { beasts++; }
    }

    private static String words;

    /** The language file. */
    private static String words() {
        if (words == null) try (var in = BuildingCheck.class.getResourceAsStream("/assets/terrain-diffusion-mc/lang/en_us.json")) { words = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); }
        catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        return words;
    }

    static Palette palette(Tradition t, int seed) {
        Province[] rocks = Province.values();
        Province r = rocks[Math.floorMod(seed * 7, rocks.length)];
        return switch (t) {
            case WET_HILLS -> new Palette("spruce", "cobblestone", false, false, true, r, t);
            case COAST, INLAND -> new Palette("oak", "stone_bricks", false, false, false, r, t);
            case HIGHLAND, BOREAL -> new Palette("spruce", "cobblestone", false, true, true, r, t);
            case STEPPE -> new Palette("oak", "cobblestone", true, false, false, r, t);
            case DESERT -> new Palette("acacia", (seed & 1) == 0 ? "sandstone" : "mud_bricks", true, false, false, r, t);
            case SAVANNA -> new Palette("acacia", "mud_bricks", true, false, false, r, t);
            case NORTH_COAST -> new Palette("spruce", "cobblestone", false, true, true, r, t);
            case TROPICS -> new Palette((seed & 1) == 0 ? "jungle" : "mangrove", "cobblestone", false, false, true, r, t);
        };
    }

    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        System.exit(run(a) ? 0 : 1);
    }

    /** Runs the check and prints what it finds; true when every rule holds. */
    public static boolean run(String[] a) {
        WarmthCheck.tags();
        com.github.xandergos.terraindiffusionmc.village.SiteClimate.setSource((i, j) -> null);   // no world: garden trees keep their kind
        int seeds = a.length > 0 ? Integer.parseInt(a[0]) : 4, n = 0;
        String type = a.length > 1 && !a[1].equals("all") ? a[1] : "", trad = a.length > 2 && !a[2].equals("all") ? a[2] : "";
        int repair = a.length > 3 ? Integer.parseInt(a[3]) : -1;
        Map<String, List<String>> found = new TreeMap<>();
        for (BuildingType t : BuildingType.values()) {
            if (!type.isEmpty() && !List.of(type.split(",")).contains(t.name())) continue;
            for (int v = 0; v < t.variants(); v++) for (Tradition tr : Tradition.values()) for (int i = 0; i < seeds; i++) {
                if (!trad.isEmpty() && !tr.name().equals(trad)) continue;
                World w = new World();
                BuildingSite s = site(w, t, v, tr, i);
                if (repair >= 0) w.site = s = s.with(-1, repair);
                String id = t + ":" + v + ":" + tr + " i=" + i + (s.garden() > 0 ? " garden" : "") + (s.joinLeft() ? " L" : "") + (s.joinRight() ? " R" : "") + (w.slope != 0 ? " slope" + w.slope : "");
                n++;
                try {
                    BuildingCatalogue.place(s, w);
                    new Case(s, w, id, found).check(i < 2);
                } catch (RuntimeException e) {
                    add(found, 10, id + " " + e + " " + Arrays.toString(Arrays.copyOf(e.getStackTrace(), Math.min(4, e.getStackTrace().length))));
                }
            }
        }
        if (repair < 0) n += ruins(type, trad, found);
        if (repair < 0 && (type.isEmpty() || List.of(type.split(",")).contains("COTTAGE"))) n += sills(found);
        int off = found.getOrDefault(RULES[10], List.of()).size() + found.getOrDefault(RULES[14], List.of()).size();
        System.out.println(n + " buildings drawn; broken off: " + off + " of " + n);
        for (String rule : RULES) {
            List<String> l = found.get(rule);
            System.out.println((l == null ? "ok    " : "FAULT ") + rule + (l == null ? "" : ": " + l.size()));
            if (l == null) continue;
            Map<String, Integer> by = new TreeMap<>();
            Set<String> seen = new HashSet<>();
            for (String q : l) by.merge(q.substring(0, q.indexOf(':')), 1, Integer::sum);
            System.out.println("      " + by);
            for (String q : l) if (seen.add(type.isEmpty() ? q.substring(0, q.indexOf(':')) : q.substring(0, q.indexOf(' '))) && seen.size() <= 14) System.out.println("      " + q);
        }
        StringBuilder crowd = new StringBuilder("most creatures in one building, animals + people:");
        CROWD.forEach((t, most) -> { if (most[0] + most[1] > 0) crowd.append(' ').append(t).append(' ').append(most[0]).append('+').append(most[1]); });
        System.out.println(crowd);
        if (type.isEmpty()) System.out.println(speed());
        return found.isEmpty();
    }

    /** Pots on the sills of cottages: some where the land is level with the floor, none where it is a block higher and people would walk beside them. */
    private static int sills(Map<String, List<String>> found) {
        int n = 0, level = 0;
        for (int raised = 0; raised < 2; raised++) for (int v = 0; v < BuildingType.COTTAGE.variants(); v++) for (Tradition tr : Tradition.values()) for (int i = 0; i < 12; i += 3) {
            World w = new World();
            w.raised = raised;
            BuildingSite s = w.site = site(w, BuildingType.COTTAGE, v, tr, i).with(2, 3);   // (the poor have no pots)
            BuildingCatalogue.place(s, w);
            n++;
            for (var e : w.m.entrySet()) {
                BlockPos p = BlockPos.of(e.getKey());
                if (!(e.getValue().getBlock() instanceof net.minecraft.world.level.block.FlowerPotBlock) || !(w.m.getOrDefault(p.below().asLong(), Blocks.AIR.defaultBlockState()).getBlock() instanceof TrapDoorBlock)) continue;
                if (raised == 0) level++;
                else if (p.getY() <= GY + raised) add(found, 21, "COTTAGE:" + v + ":" + tr + " i=" + i + " at walking level " + p.toShortString());
            }
        }
        if (level == 0) add(found, 21, "COTTAGE: no pot on any sill, so nothing was looked at");
        return n;
    }

    /**
     * Two ruins of every type, size and tradition: whatever a town lets fall, its drawing comes to an end, stays on its plot and is
     * empty of people. Each is drawn on a thread of its own, so that a loop shows as a fault and not as a check that hangs.
     */
    private static int ruins(String type, String trad, Map<String, List<String>> found) {
        int n = 0, stuck = 0;
        for (BuildingType t : BuildingType.values()) {
            if (!type.isEmpty() && !List.of(type.split(",")).contains(t.name())) continue;
            for (int v = 0; v < t.variants(); v++) for (Tradition tr : Tradition.values()) for (int i = 0; i < 2; i++) {
                if (!trad.isEmpty() && !tr.name().equals(trad) || stuck > 2) continue;
                String id = t + ":" + v + ":" + tr + " i=" + i + " ruin";
                Map<String, List<String>> own = new TreeMap<>();
                int seed = i;
                BuildingSite plan = site(new World(), t, v, tr, i);
                Thread worker = new Thread(() -> {
                    World w = new World();
                    BuildingSite s = w.site = site(w, plan.type(), plan.variant(), plan.palette().tradition(), seed).with(-1, 0);
                    try {
                        BuildingCatalogue.place(s, w);
                        new Case(s, w, id, own).check(seed == 0);
                    } catch (RuntimeException e) {
                        add(own, 10, id + " " + e + " " + Arrays.toString(Arrays.copyOf(e.getStackTrace(), Math.min(4, e.getStackTrace().length))));
                    }
                }, "ruin");
                worker.setDaemon(true);
                worker.start();
                n++;
                // its own time counts, not the clock's: a busy machine is no fault
                var clock = java.lang.management.ManagementFactory.getThreadMXBean();
                try { while (worker.isAlive() && clock.getThreadCpuTime(worker.threadId()) < 1_000_000_000L * PATIENCE) worker.join(200); } catch (InterruptedException e) { return n; }
                if (worker.isAlive()) {
                    stuck++;
                    StackTraceElement[] at = worker.getStackTrace();
                    add(found, 14, id + " " + Arrays.toString(Arrays.copyOf(at, Math.min(6, at.length))));
                } else own.forEach((rule, l) -> found.computeIfAbsent(rule, k -> new ArrayList<>()).addAll(l));
            }
        }
        return n;
    }

    /** The {@code i}-th case of a type: facing, garden, neighbours, slope and seed all change with it. */
    static BuildingSite site(World w, BuildingType t, int v, Tradition tr, int i) {
        Direction[] dirs = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
        int garden = i % 2 == 1 ? t.gardenMax : 0, joins = t.joinable ? i % 4 : 0;
        w.slope = t == BuildingType.HILL_CHAPEL ? 1 + i % 3 : t == BuildingType.ROOT_CELLAR ? 1 : i % 3 == 1 ? 1 : i % 3 == 2 ? -1 : 0;
        return site(w, t, v, 5, 7, dirs[(i + v + tr.ordinal()) & 3], 7919L * i + 31L * tr.ordinal() + v, palette(tr, i + tr.ordinal()), garden, (joins & 1) == 1, joins >= 2);
    }

    static BuildingSite site(World w, BuildingType t, int v, int x, int z, Direction f, long seed, Palette p, int garden, boolean left, boolean right) {
        int wd = t.width(v), d = t.depth(v) + garden;
        BuildingSite s = new BuildingSite(t, v, x, z, f, GY, seed * 0x9E3779B97F4A7C15L, p, 25, (char) 0, new short[wd * d], garden, left, right);
        if (t == BuildingType.CORNER_HOUSE || t == BuildingType.PASSAGE_HOUSE || t == BuildingType.TAVERN && !(left && right) && (seed & 4) == 0) {   // the second street never lies on a joined side
            s = s.side(left ? 'R' : right ? 'L' : (seed & 1) == 0 ? 'L' : 'R');
            if (t != BuildingType.PASSAGE_HOUSE) s = s.joinBack((seed & 2) == 0 && garden == 0);
        }
        if ((t == BuildingType.STABLE || t == BuildingType.BARRACKS || t == BuildingType.ARMOURY || t == BuildingType.GUARDROOM) && garden == 0 && (seed & 2) != 0) s = s.joinBack(true);   // against a castle's wall
        int n = Math.floorMod((int) seed, 12);
        s = s.arcade(n % 4 == 3).floors(n > 7 ? n - 7 : 0);
        w.site = s;
        for (int lz = 0; lz < d; lz++) for (int lx = 0; lx < wd; lx++) s.terrainLocal()[lz * wd + lx] = (short) w.g(s.worldX(lx, lz), s.worldZ(lx, lz));
        return s;
    }

    /** Time to draw one building, after warming up. A chunk draws every building that reaches into it once. */
    static String speed() {
        var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
        List<BuildingSite> l = new ArrayList<>();
        for (BuildingType t : BuildingType.values()) for (int v = 0; v < t.variants(); v++) for (Tradition tr : Tradition.values())
            l.add(site(new World(), t, v, 0, 0, Direction.NORTH, tr.ordinal() * 77L + v, palette(tr, v), t.gardenMax, false, false));
        double best = 1e9, worst = 0, house = 0;
        String slow = "";
        for (int round = 0; round < 8; round++) {
            double sum = 0, houses = 0, top = 0;
            int nh = 0;
            String who = "";
            for (BuildingSite s : l) {
                long q = cpu.getCurrentThreadCpuTime();
                BuildingCatalogue.doors(s);
                double ms = (cpu.getCurrentThreadCpuTime() - q) / 1e6;
                sum += ms;
                if (s.type().dwelling()) { houses += ms; nh++; }
                if (ms > top) { top = ms; who = s.type() + " " + s.palette().tradition(); }
            }
            if (sum / l.size() < best) { best = sum / l.size(); worst = top; slow = who; house = houses / nh; }
        }
        return String.format(Locale.ROOT, "processor time per building after warming up: %.3f ms on average (dwellings %.3f), slowest %.2f ms (%s)", best, house, worst, slow);
    }

    private static void add(Map<String, List<String>> m, int rule, String what) {
        m.computeIfAbsent(RULES[rule], k -> new ArrayList<>()).add(what);
    }

    // ================================================================================================= one building

    private static final Map<BlockState, double[]> SHAPES = new IdentityHashMap<>();

    /** {top of the collision shape, lets a body through, full block that stops light, may be stood on}. */
    private static double[] facts(BlockState b) {
        return SHAPES.computeIfAbsent(b, s -> {
            Block k = s.getBlock();
            double top = s.isAir() ? 0 : height(s);
            boolean pass = s.isAir() || k instanceof DoorBlock || k instanceof CarpetBlock || k instanceof FenceGateBlock && s.getValue(FenceGateBlock.OPEN) || s.getFluidState().isEmpty() && top <= 0;
            boolean solid = !s.isAir() && s.canOcclude() && Kit.full(s);
            boolean stand = top > 0 && top <= 1.001 && !(k instanceof FenceBlock || k instanceof WallBlock || k instanceof FenceGateBlock) && k != Blocks.CAMPFIRE && k != Blocks.SOUL_CAMPFIRE;
            return new double[]{top, pass ? 1 : 0, solid ? 1 : 0, stand ? 1 : 0};
        });
    }

    private static double height(BlockState b) {
        var sh = b.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        return sh.isEmpty() ? 0 : sh.max(Direction.Axis.Y);
    }

    static final class Case {
        final BuildingSite s;
        final World w;
        final String id;
        final Map<String, List<String>> found;
        final int x0, y0, z0, nx, ny, nz;
        final BlockState[] b;
        final double[][] f;
        /** Height of the feet when standing in a cell, NaN when nobody can; and whether a walk from the street gets there. */
        final double[] feet;
        boolean[] seen;

        Case(BuildingSite s, World w, String id, Map<String, List<String>> found) {
            this.s = s;
            this.w = w;
            this.id = id;
            this.found = found;
            x0 = s.minX() - 3;
            y0 = GY - BELOW;
            z0 = s.minZ() - 3;
            nx = s.sizeX() + 6;
            ny = BELOW + HIGH;
            nz = s.sizeZ() + 6;
            b = new BlockState[nx * ny * nz];
            f = new double[b.length][];
            feet = new double[b.length];
            seen = new boolean[b.length];
            for (int i = 0; i < b.length; i++) f[i] = facts(b[i] = w.get(x(i), y(i), z(i)));
        }

        int x(int i) { return x0 + i % nx; }
        int z(int i) { return z0 + i / nx % nz; }
        int y(int i) { return y0 + i / (nx * nz); }

        /** Index of a world cell, -1 outside. */
        int at(int x, int y, int z) {
            x -= x0; y -= y0; z -= z0;
            return x < 0 || y < 0 || z < 0 || x >= nx || y >= ny || z >= nz ? -1 : (y * nz + z) * nx + x;
        }

        boolean pass(int x, int y, int z) { int i = at(x, y, z); return i >= 0 && through(i); }

        String where(int i) {
            for (int lz = -3; lz < s.plotDepth() + 3; lz++) for (int lx = -3; lx < s.width() + 3; lx++)
                if (s.worldX(lx, lz) == x(i) && s.worldZ(lx, lz) == z(i)) return "(" + lx + "," + (y(i) - GY) + "," + lz + ")";
            return "?";
        }

        boolean inPlot(int i) { return x(i) >= s.minX() && z(i) >= s.minZ() && x(i) < s.minX() + s.sizeX() && z(i) < s.minZ() + s.sizeZ(); }

        /** Something overhead within n blocks of the head. */
        boolean covered(int i, int n) {
            for (int k = 2; k < 2 + n; k++) {
                int j = i + k * nx * nz;
                if (j >= b.length) return false;
                if (!b[j].isAir() && !(b[j].getBlock() instanceof LeavesBlock)) return true;
            }
            return false;
        }

        /** Walls round a cell: how many of the four directions end at something within 14 blocks. */
        int shut(int i) {
            int n = 0;
            for (Direction d : Direction.Plane.HORIZONTAL) for (int k = 1; k < 14; k++) {
                int j = at(x(i) + d.getStepX() * k, y(i), z(i) + d.getStepZ() * k);
                if (j < 0) break;
                if (f[j][0] > 0) { n++; break; }
            }
            return n;
        }

        /** Every hearth has its fire, open or in a stove. */
        void hearths() {
            if (!ruin) for (int[] p : BuildingCatalogue.places(s)) if (p[3] == BuildingCatalogue.PLACE_HEARTH) {
                int i = at(s.worldX(p[0], p[2]), s.groundY() + p[1], s.worldZ(p[0], p[2]));
                if (i < 0 || !b[i].hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT)) add(found, 13, id + " " + (i < 0 ? "?" : where(i) + " " + b[i].getBlock()));
            }
        }

        /** Still water spreads into the air beside it; what lies beside the plot counts as open, as the land there may be lower. */
        void water() {
            if (s.type() == BuildingType.HARBOUR_LIGHT) return;   // it stands in the sea, and the rungs down to the boats are wet
            for (int i = 0; i < b.length; i++) if (b[i].getFluidState().getType() == net.minecraft.world.level.material.Fluids.WATER) for (Direction d : Direction.Plane.HORIZONTAL) {
                int j = at(x(i) + d.getStepX(), y(i), z(i) + d.getStepZ());
                if (j < 0 || inPlot(j) && !b[j].isAir() || b[i].isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, d)) continue;
                add(found, 20, id + " " + where(i) + " " + b[i].getBlock() + " open to the " + d);
                return;
            }
        }

        /** Through a gatehouse a way five wide and four high is free, but for the leaves folded back against the piers. */
        void wagon() {
            if (s.type() != BuildingType.GATEHOUSE) return;
            for (int lz = 0; lz < s.depth(); lz++) for (int lx = s.width() / 2 - 2; lx <= s.width() / 2 + 2; lx++) for (int y = 0; y < 4; y++) {
                int i = at(s.worldX(lx, lz), GY + y, s.worldZ(lx, lz));
                if (i < 0 || b[i].getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty() || b[i].getBlock() instanceof TrapDoorBlock) continue;
                add(found, 22, id + " " + where(i) + " " + b[i].getBlock());
                return;
            }
        }

        /** Pots stand indoors, on a shelf before a window or up on a roof, never in the yard or by the street, not even under the eaves. */
        void pots() {
            for (int i = 0; i < b.length; i++) {
                if (!(b[i].getBlock() instanceof net.minecraft.world.level.block.FlowerPotBlock) || y(i) > Math.max(GY, w.g(x(i), z(i))) + 1) continue;
                int under = at(x(i), y(i) - 1, z(i));
                if (under >= 0 && b[under].getBlock() instanceof TrapDoorBlock) continue;   // the shelf
                boolean open = sky(i);
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    int j = at(x(i) + d.getStepX(), y(i), z(i) + d.getStepZ());
                    open |= j >= 0 && b[j].isAir() && sky(j);
                }
                if (!open) continue;
                add(found, 21, id + " " + where(i) + " " + b[i].getBlock());
                return;
            }
        }

        /** Nothing but leaves and small things above the cell. */
        private boolean sky(int i) {
            for (i += nx * nz; i < b.length; i += nx * nz) if (b[i].blocksMotion() && !(b[i].getBlock() instanceof net.minecraft.world.level.block.LeavesBlock)) return false;
            return true;
        }

        /** Open leaves on a wall have a window or a door beside them, or go down to the floor as those of a gate do. */
        void shutters() {
            if (ruin) return;
            int n = 0, first = 0;
            for (int i = 0; i < b.length; i++) {
                if (!(b[i].getBlock() instanceof TrapDoorBlock) || !b[i].getValue(TrapDoorBlock.OPEN) || y(i) <= GY) continue;
                Direction o = b[i].getValue(TrapDoorBlock.FACING), a = o.getClockWise();
                int x = x(i) - o.getStepX(), z = z(i) - o.getStepZ(), wall = at(x, y(i), z), p = at(x + a.getStepX(), y(i), z + a.getStepZ()), q = at(x - a.getStepX(), y(i), z - a.getStepZ());
                if (wall < 0 || p < 0 || q < 0 || !b[wall].isSolidRender() || !b[p].isSolidRender() || !b[q].isSolidRender()) continue;
                int down = i;
                while (y(down) > GY && b[down] == b[i]) down -= nx * nz;
                if (b[down] == b[i]) continue;   // a gate's leaf, thrown back against the wall
                if (n++ == 0) first = i;
            }
            if (n > 0) add(found, 17, id + " " + n + " " + where(first) + " " + b[first].getBlock());
        }

        /** Lanterns, ladders, torches, signs, banners, buttons, carpets and doors that the game would drop as soon as something beside them changes. */
        void hold() {
            var level = (net.minecraft.world.level.LevelReader) java.lang.reflect.Proxy.newProxyInstance(BuildingCheck.class.getClassLoader(), new Class<?>[]{net.minecraft.world.level.LevelReader.class}, (p, m, a) -> {
                if (m.getName().equals("getBlockState") && a.length == 1) { BlockPos q = (BlockPos) a[0]; return w.get(q.getX(), q.getY(), q.getZ()); }
                if (m.isDefault()) return java.lang.reflect.InvocationHandler.invokeDefault(p, m, a);
                throw new UnsupportedOperationException(m.toString());
            });
            Set<Block> told = new HashSet<>();   // each kind of block once in a building
            for (int i = 0; i < b.length; i++) {
                Block k = b[i].getBlock();
                if (!(k instanceof LanternBlock || k instanceof LadderBlock || k instanceof BaseTorchBlock || k instanceof SignBlock || k instanceof AbstractBannerBlock || k instanceof FaceAttachedHorizontalDirectionalBlock
                        || k instanceof CarpetBlock || k instanceof AbstractCandleBlock || k instanceof BellBlock || k instanceof DoorBlock || k instanceof TripWireHookBlock)) continue;
                if (!b[i].canSurvive(level, new BlockPos(x(i), y(i), z(i)))) { if (told.add(k)) add(found, 15, id + " " + where(i) + " " + b[i]); }
            }
        }

        void check(boolean twice) {
            hold();
            if (w.outside > 0) add(found, 0, id + " " + w.outside);
            if (w.blank > 0) add(found, 16, id + " " + w.blank);
            if (twice) again();
            hanging();
            ruin = new Look(new Frame(new Kit(s, new BuildingCanvas(s, w)))).repair == 0;
            walk(s.type() == BuildingType.ROCK_LIGHT);   // its keepers climb in by rungs and stay
            goals();
            hearths();
            shutters();
            water();
            pots();
            wagon();
            walk(true);
            doors();
            floors();
            dark();
        }

        /** The same building drawn chunk by chunk in an odd order, and once more in one go. */
        void again() {
            World c = new World();
            c.slope = w.slope;
            c.site = s;
            for (int cx = 4; cx >= -1; cx--) for (int cz = -1; cz <= 4; cz++) { c.cx = cx; c.cz = cz; BuildingCatalogue.place(s, c); }
            if (!c.m.equals(w.m)) add(found, 1, id);
            World q = new World();
            q.slope = w.slope;
            q.site = s;
            BuildingCatalogue.place(s, q);
            if (!q.m.equals(w.m)) add(found, 2, id);
        }

        /** Fences, walls, panes, chains and lanterns: what touches them only along an edge neither carries them nor is carried. */
        private static boolean thin(BlockState s) {
            Block c = s.getBlock();
            return c instanceof FenceBlock || c instanceof WallBlock || c instanceof IronBarsBlock || c instanceof LanternBlock || Look.name(s).endsWith("chain");
        }

        /** All blocks hang together with the ground, by faces, whole ones also by edges. */
        void hanging() {
            boolean[] held = new boolean[b.length];
            int[] q = new int[b.length];
            int n = 0;
            for (int i = 0; i < nx * nz; i++) { held[i] = true; q[n++] = i; }
            for (int h = 0; h < n; h++) {
                int i = q[h], x = x(i), y = y(i), z = z(i);
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                    if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) > 2) continue;
                    int j = at(x + dx, y + dy, z + dz);
                    if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) == 2 && j >= 0 && (thin(b[i]) || thin(b[j]))) continue;
                    if (j >= 0 && !held[j] && !b[j].isAir()) { held[j] = true; q[n++] = j; }
                }
            }
            int loose = 0, first = -1;
            for (int i = 0; i < b.length; i++) if (!b[i].isAir() && !held[i]) { if (first < 0) first = i; loose++; }
            if (loose > 0) add(found, 3, id + " " + loose + " " + where(first) + " " + b[first].getBlock());
        }

        boolean gates;

        boolean through(int i) { return f[i][1] > 0 || gates && (b[i].getBlock() instanceof FenceGateBlock || climb(i)); }

        /** The player's flood may use ladders. */
        boolean climb(int i) { return gates && b[i].is(Blocks.LADDER); }

        /** Floods all ways from the street; {@code gates}: shut gates are opened. */
        void walk(boolean gates) {
            this.gates = gates;
            seen = new boolean[b.length];
            int up = nx * nz;
            for (int i = 0; i < b.length; i++) feet[i] = i < up || i + up >= b.length || !through(i) || !through(i + up) || f[i - up][3] == 0 ? Double.NaN : y(i) - 1 + f[i - up][0];
            int[] q = new int[b.length];
            int n = 0;
            for (int o = 1; o <= 2; o++) for (int lx = -2; lx < s.width() + 2; lx++) {
                int x = s.worldX(lx, -o), z = s.worldZ(lx, -o), i = at(x, w.g(x, z), z);
                if (i >= 0 && !Double.isNaN(feet[i]) && !seen[i]) { seen[i] = true; q[n++] = i; }
            }
            for (int h = 0; h < n; h++) {
                int i = q[h], x = x(i), y = y(i), z = z(i);
                if (climb(i)) for (int j : new int[]{i + up, i - up}) if (j >= 0 && j < b.length && !seen[j] && through(j)) { seen[j] = true; q[n++] = j; }
                for (Direction d : Direction.Plane.HORIZONTAL) for (int yy = y - 3; yy <= y + 1; yy++) {
                    int xx = x + d.getStepX(), zz = z + d.getStepZ(), j = at(xx, yy, zz);
                    if (j < 0 || seen[j] || Double.isNaN(feet[j]) && !(climb(j) && yy == y) || feet[j] - feet[i] > 1.126) continue;
                    if (yy > y && !pass(x, y + 2, z)) continue;
                    boolean clear = true;
                    for (int k = yy + 2; k <= y + 1; k++) clear &= pass(xx, k, zz);
                    if (!clear) continue;
                    seen[j] = true;
                    q[n++] = j;
                }
            }
        }

        boolean near(int x, int y, int z, int lo, int hi) {
            for (int k = lo; k <= hi; k++) { int i = at(x, y + k, z); if (i >= 0 && seen[i]) return true; }
            return false;
        }

        boolean beside(int x, int y, int z, int lo, int hi) {
            for (Direction d : Direction.Plane.HORIZONTAL) if (near(x + d.getStepX(), y, z + d.getStepZ(), lo, hi)) return true;
            return false;
        }

        /** Nobody lives in a ruin; rubble may bar its rooms. */
        private boolean ruin;

        void goals() {
            int[] most = CROWD.computeIfAbsent(s.type(), t -> new int[2]);
            most[0] = Math.max(most[0], w.beasts);
            most[1] = Math.max(most[1], w.people.size());
            if (w.beasts > (ruin ? 0 : HERD)) add(found, 18, id + " " + w.beasts);
            if (ruin) { if (!w.people.isEmpty()) add(found, 7, id + " people in a ruin"); return; }
            int beds = 0;
            for (int i = 0; i < b.length; i++) {
                BlockState k = b[i];
                if (k.isAir()) continue;
                int x = x(i), y = y(i), z = z(i);
                if (k.getBlock() instanceof BedBlock && k.getValue(BedBlock.PART) == BedPart.FOOT) {
                    beds++;
                    Direction d = k.getValue(BedBlock.FACING);
                    if (!beside(x + d.getStepX(), y, z + d.getStepZ(), 0, 0)) add(found, 5, id + " " + where(i));
                } else if ((work(k) || k.is(Blocks.WATER_CAULDRON) && s.type() == BuildingType.TANNERY) && !beside(x, y, z, -1, 0)) add(found, 6, id + " " + where(i) + " " + k.getBlock());
            }
            int want = s.type().beds(s.variant());
            // tents have their fire between them; the room over a gate has no wall for one
            if (want > 0 && s.type() != BuildingType.ARMY_CAMP && s.type() != BuildingType.ABBEY_GATE && s.palette().tradition() != Tradition.DESERT && s.palette().tradition() != Tradition.SAVANNA && s.palette().tradition() != Tradition.TROPICS
                    && Arrays.stream(BuildingCatalogue.places(s)).noneMatch(p -> p[3] == BuildingCatalogue.PLACE_HEARTH)) add(found, 19, id);
            if (beds != want) add(found, 7, id + " " + beds + " of " + want);
            if (want > 0 ? w.people.size() != want : w.people.size() > 2) add(found, 7, id + " " + w.people.size() + " people for " + want + " beds");
            for (double[] p : w.people) {
                int x = (int) Math.floor(p[0]), y = (int) Math.floor(p[1]), z = (int) Math.floor(p[2]);
                if (!near(x, y, z, 0, 0) && !beside(x, y, z, 0, 0)) add(found, 12, id + " " + where(at(x, y, z)));
            }
        }

        void doors() {
            if (ruin) return;
            for (int i = 0; i < b.length; i++) {
                BlockState k = b[i];
                if (!(k.getBlock() instanceof DoorBlock) || k.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER) continue;
                int x = x(i), y = y(i), z = z(i);
                Direction d = k.getValue(DoorBlock.FACING);
                if (!seen[i] || !near(x + d.getStepX(), y, z + d.getStepZ(), -1, 1) || !near(x - d.getStepX(), y, z - d.getStepZ(), -1, 1)) add(found, 4, id + " " + where(i));
            }
            for (int[] d : BuildingCatalogue.doors(s)) {
                if (d[0] < 0 || d[1] < 0 || d[0] >= s.width() || d[1] >= s.plotDepth()) continue;
                if (!near(s.worldX(d[0], d[1]), GY, s.worldZ(d[0], d[1]), -2, 2)) add(found, 4, id + " no way to the door at " + d[0] + "," + d[1] + " kind " + d[2]);
            }
        }

        /** Part of a floor at least two by two (not the top of a beam or a wall). */
        private boolean square(boolean[] flat, int i) {
            for (int dx = -1; dx <= 1; dx += 2) for (int dz = -1; dz <= 1; dz += 2) {
                int p = at(x(i) + dx, y(i), z(i)), q = at(x(i), y(i), z(i) + dz), r = at(x(i) + dx, y(i), z(i) + dz);
                if (p >= 0 && q >= 0 && r >= 0 && flat[p] && flat[q] && flat[r]) return true;
            }
            return false;
        }

        /** Things lying on a floor or table, whose tops are no floor. */
        private static boolean goods(BlockState k) {
            String n = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(k.getBlock()).getPath();
            return n.equals("hay_block") || n.equals("moss_block") || n.equals("melon") || n.equals("pumpkin") || n.equals("barrel") || n.endsWith("_wool") || n.endsWith("bookshelf") || n.equals("crafting_table");
        }

        /** Not only under the edge of a roof: every column around is covered too. */
        private boolean indoors(int i) {
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                int j = at(x(i) + dx, y(i), z(i) + dz);
                if (j < 0 || f[j][0] <= 0 && !covered(j, 9)) return false;
            }
            return true;
        }

        /** Holes beside the ways indoors, and floors nobody gets to. */
        void floors() {
            int up = 0, reached = 0, miss = -1;
            boolean[] flat = new boolean[b.length];
            for (int i = nx * nz; i < b.length; i++) flat[i] = !Double.isNaN(feet[i]) && (f[i - nx * nz][2] > 0 || y(i) == GY) && !goods(b[i - nx * nz]);
            for (int i = 0; i < b.length; i++) {
                if (Double.isNaN(feet[i]) || !inPlot(i) || !covered(i, 9) || shut(i) < 4) continue;
                if (y(i) >= GY && b[i - nx * nz].isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.UP)) {
                    if (flat[i] && square(flat, i)) { up++; if (seen[i]) reached++; else if (miss < 0) miss = i; }
                }
                if (!seen[i] || climb(i)) continue;
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    int x = x(i) + d.getStepX(), z = z(i) + d.getStepZ(), y = y(i);
                    if (!pass(x, y, z) || !pass(x, y + 1, z) || climb(at(x, y, z)) || climb(at(x, y - 1, z))) continue;
                    int drop = 0;
                    while (drop < 12 && pass(x, y - drop - 1, z)) drop++;
                    if (drop >= 4 && !ruin && indoors(i)) { add(found, 9, id + " " + where(i) + " to " + d + " " + drop + " deep"); return; }
                }
            }
            if (!ruin && up - reached > 6) add(found, 11, id + " " + (up - reached) + " of " + up + " cells, " + where(miss));
        }

        /** Floors in the dark: neither lamp light nor the sky's. */
        void dark() {
            int up = nx * nz, dark = 0, first = -1;
            int[] lamps = new int[b.length], sky = new int[b.length];
            for (int i = 0; i < b.length; i++) lamps[i] = b[i].getLightEmission();
            for (int c = 0; c < up; c++) for (int i = c + b.length - up; i >= 0 && f[i][2] == 0 && !(b[i].getBlock() instanceof SlabBlock) && !(b[i].getBlock() instanceof StairBlock); i -= up) sky[i] = 15;
            flood(lamps);
            flood(sky);
            for (int i = up; i + up < b.length; i++) {
                if (!b[i].isAir() || !b[i + up].isAir() || b[i - up].isAir() || lamps[i] > 0 || sky[i] > 6 || !inPlot(i)) continue;
                if (b[i - up].getBlock() instanceof LeavesBlock || !b[i - up].isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.UP)) continue;
                dark++;
                if (first < 0) first = i;
            }
            if (dark > 0) add(found, 8, id + " " + dark + " " + where(first) + " on " + b[first - up].getBlock());
        }

        private void flood(int[] light) {
            int up = nx * nz;
            for (int l = 15; l > 1; l--) for (int i = 0; i < b.length; i++) {   // brightest first, so every cell is set once
                if (light[i] != l) continue;
                int x = i % nx, z = i / nx % nz, y = i / up;
                if (x > 0) spread(light, i - 1, l);
                if (x < nx - 1) spread(light, i + 1, l);
                if (z > 0) spread(light, i - nx, l);
                if (z < nz - 1) spread(light, i + nx, l);
                if (y > 0) spread(light, i - up, l);
                if (y < ny - 1) spread(light, i + up, l);
            }
        }

        private void spread(int[] light, int j, int l) {
            if (light[j] < l - 1 && f[j][2] == 0) light[j] = l - 1;
        }
    }

    private static boolean work(BlockState b) {
        Block k = b.getBlock();
        return k == Blocks.COMPOSTER || k == Blocks.SMOKER || k == Blocks.BLAST_FURNACE || k == Blocks.CARTOGRAPHY_TABLE || k == Blocks.LOOM || k == Blocks.FLETCHING_TABLE
                || k == Blocks.LECTERN || k == Blocks.STONECUTTER || k == Blocks.SMITHING_TABLE || k == Blocks.GRINDSTONE || k == Blocks.BREWING_STAND || k == Blocks.CAULDRON;
    }
}
