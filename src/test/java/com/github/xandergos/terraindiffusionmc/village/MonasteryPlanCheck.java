package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Living;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Monastery;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Patch;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Place;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Road;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Site;
import com.github.xandergos.terraindiffusionmc.village.Monasteries.Water;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Self-checking test of the monasteries' plans on made-up ground (run its main; optional arguments: seeds per case, a place or -, the least size):
 * each stands within its radius, is the same whichever chunk is drawn first, its buildings do not run into each other, and one
 * can walk from the road through the gate to every front door. Prints how often each size found room and the time a plan takes.
 */
public final class MonasteryPlanCheck {
    private static final int SEA = 63;

    /** Made-up ground of a kind of place, with what has been drawn on it. */
    static final class Land implements BlockSink {
        final Map<Long, BlockState> m = new HashMap<>();
        final double slope;
        final Place place;
        final long seed;
        final int reach;
        /** The chunk that may be drawn, or everything. */
        int cx = Integer.MIN_VALUE, cz;

        Land(Place place, long seed, int size, double slope) {
            this.place = place;
            this.seed = seed;
            this.slope = slope;
            this.reach = Math.max((int) Monasteries.walls(size) + 8, 20);
        }

        int g(int x, int z) {
            double n = 5 * (Layout.noise(x, z, 46, seed) - 0.5) + 1.6 * (Layout.noise(x, z, 17, seed + 1) - 0.5), y = 90 - slope * z + n;
            switch (place) {
                case LEDGE -> {
                    double c = 5 * (Layout.noise(x, 0, 30, seed + 2) - 0.5);
                    if (z < -22 + c) y += Math.min(34, 2.6 * (-22 + c - z));
                    if (z > 24 + c) y -= Math.min(26, 2.2 * (z - 24 - c));
                }
                case ISLAND, CAPE -> {
                    boolean cape = place == Place.CAPE;
                    double d = (cape ? Math.max(Math.abs(x) * 0.9, z) : Math.hypot(x, z * 1.15)) + 9 * (Layout.noise(x, z, 34, seed + 2) - 0.5), e = reach * (cape ? 0.8 : 0.86);
                    y = SEA + 1 + (d < e ? Math.min(cape ? 12 : 9, (e - d) * 0.6) + 0.3 * n : -Math.min(16, (d - e) * 0.7));
                }
                case SPUR -> {
                    double d = Math.hypot(x, Math.min(0, z) * 0.4 + Math.max(0, z));
                    if (d > reach * 0.55) y -= (d - reach * 0.55) * 0.55;
                }
                case VALLEY_HEAD -> y += Math.max(0, Math.abs(x) - reach * 0.8) * 0.5 + Math.max(0, -z - reach * 0.8) * 0.4;
                default -> { }
            }
            return (int) Math.floor(y);
        }

        public boolean writable(int x, int z) { return cx == Integer.MIN_VALUE || x >> 4 == cx && z >> 4 == cz; }

        public BlockState get(int x, int y, int z) {
            BlockState s = m.get(BlockPos.asLong(x, y, z));
            if (s != null) return s;
            int g = g(x, z);
            if (y >= g) return (y <= SEA && g <= SEA ? Blocks.WATER : Blocks.AIR).defaultBlockState();
            int steep = Math.max(Math.abs(g(x + 1, z) - g(x - 1, z)), Math.abs(g(x, z + 1) - g(x, z - 1)));
            return (steep > 2 ? Blocks.STONE : g <= SEA + 1 ? Blocks.SAND : y == g - 1 ? Blocks.GRASS_BLOCK : y > g - 4 ? Blocks.DIRT : Blocks.STONE).defaultBlockState();
        }

        public void set(int x, int y, int z, BlockState s) {
            if (writable(x, z)) m.put(BlockPos.asLong(x, y, z), s);
        }

        public int surface(int x, int z) { return g(x, z); }

        public int waterSurface(int x, int z) { return g(x, z) <= SEA ? SEA + 1 : Integer.MIN_VALUE; }

        public int minY() { return -64; }

        public int maxY() { return 300; }

        public void spawnVillager(double x, double y, double z, String p) { }
    }

    /** A site on that ground, as the search for places would hand it over. */
    static Site site(Land wd, int size, int shape, int trade, double wealth, boolean ruin, Living... from) {
        int walls = (int) Monasteries.walls(size), r = Monasteries.radius(size), step = 8, n = 2 * r / step + 2;
        short[] y = new short[n * n];
        byte[] use = new byte[n * n];
        for (int i = 0; i < n * n; i++) {
            int x = -r + i % n * step + 4, z = -r + i / n * step + 4, d = Math.max(Math.abs(wd.g(x + 4, z) - wd.g(x - 4, z)), Math.abs(wd.g(x, z + 4) - wd.g(x, z - 4)));
            y[i] = (short) wd.g(x, z);
            use[i] = (byte) (wd.waterSurface(x, z) != Integer.MIN_VALUE || d > 5 ? 0 : Math.hypot(x, z) < walls + 5 ? 2 : 1);
        }
        List<Patch> living = new ArrayList<>();
        double[] to = {2.5, 0.55, -2.2};
        for (int k = 0; k < from.length; k++) {
            int e = size < 2 ? 9 : 12 + 3 * size, far = walls + e + 5;
            living.add(new Patch(from[k], (int) (Math.cos(to[k]) * far), (int) (Math.sin(to[k]) * far), e, 0.8f));
        }
        float south = (float) (Math.PI / 2);
        boolean ledge = wd.place == Place.LEDGE;
        return new Site(new Monastery(wd.seed, 0, 0, size, wealth, ruin, shape, trade, null, wd.seed), wd.place, 0, 0, wd.g(0, 0), size, r, new Monasteries.Ground(-r, -r, step, n, n, y, use), south, south, (float) wd.slope,
                south, 3.5f, Water.SPRING, 0, -20, wd.g(0, -20), -south, ledge ? 30 : 0, south, ledge ? 25 : 0, false, 0, 0, new Road(walls / 2, walls + 20, wd.g(walls / 2, walls + 20), south, true), living, 9, 0.8f, 2000);
    }

    static Terrain terrain(Land wd, Site s) {
        int r = s.radius() + 8;
        Terrain t = new Terrain(-r, -r, 2 * r, 2 * r);
        for (int z = -r; z < r; z++) for (int x = -r; x < r; x++) {
            int i = t.i(x, z), wl = wd.waterSurface(x, z);
            t.g[i] = (short) wd.g(x, z);
            t.wy[i] = wl == Integer.MIN_VALUE ? Terrain.DRY : (short) wl;
            t.sea[i] = wl != Integer.MIN_VALUE;
        }
        return t;
    }

    static Palette palette(Tradition t, int seed) {
        Province r = Province.values()[Math.floorMod(seed * 7, Province.values().length)];
        return switch (t) {
            case WET_HILLS -> new Palette("spruce", "cobblestone", false, false, true, r, t);
            case COAST, INLAND -> new Palette("oak", "stone_bricks", false, false, false, r, t);
            case STEPPE -> new Palette("oak", "cobblestone", true, false, false, r, t);
            case DESERT -> new Palette("acacia", "sandstone", true, false, false, r, t);
            case SAVANNA -> new Palette("acacia", "mud_bricks", true, false, false, r, t);
            case TROPICS -> new Palette("jungle", "cobblestone", false, false, true, r, t);
            default -> new Palette("spruce", "cobblestone", false, true, true, r, t);
        };
    }

    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        System.exit(run(a) ? 0 : 1);
    }

    private static final Map<String, List<String>> FOUND = new TreeMap<>();

    private static void add(String rule, String what) { FOUND.computeIfAbsent(rule, k -> new ArrayList<>()).add(what); }

    public static boolean run(String[] a) {
        com.github.xandergos.terraindiffusionmc.village.building.WarmthCheck.tags();
        SiteClimate.setSource((i, j) -> null);
        int seeds = a.length > 0 ? Integer.parseInt(a[0]) : 2, n = 0;
        String only = a.length > 1 && !a[1].equals("-") ? a[1] : "";
        int least = a.length > 2 ? Integer.parseInt(a[2]) : 0;
        double sum = 0, most = 0;
        String slow = "";
        int[][] got = new int[6][7];
        Map<String, Integer> forms = new TreeMap<>();
        Living[] all = Living.values();
        var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
        for (Place place : Place.values()) for (int size = least; size < 6; size++) for (int i = 0; i < seeds; i++) {
            if (!only.isEmpty() && !place.name().equals(only)) continue;
            int k = place.ordinal() * 5 + size * 7 + i * 3;
            Tradition tr = Tradition.values()[k % 10];
            Land wd = new Land(place, SettlementIndex.mix(41, k, i), size, place == Place.SLOPE ? 0.22 : 0.08);
            Site s = site(wd, size, k % 9, (k / 2) % 9, (k % 5) / 4.0, k % 8 == 5, size == 0 ? new Living[0] : new Living[]{all[k % 9], all[(k + 4) % 9]});
            Palette pal = palette(tr, k);
            Terrain t = terrain(wd, s);
            String id = place + " " + size + " " + tr + " i=" + i + (s.of().ruin() ? " ruin" : "");
            long t0 = cpu.getCurrentThreadCpuTime();
            MonasteryPlan p = MonasteryPlan.of(s, pal, t);
            double ms = (cpu.getCurrentThreadCpuTime() - t0) / 1e6;
            n++;
            if (n > 6) {
                sum += ms;
                if (ms > most) { most = ms; slow = id; }
            }
            got[size][p == null ? 6 : p.size]++;
            if (p == null) continue;
            forms.merge(p.form + "", 1, Integer::sum);
            check(p, s, wd, pal, id + " " + p.form + " " + p.size);
        }
        System.out.println(n + " monasteries");
        for (int size = 0; size < 6; size++) System.out.println("  wanted size " + size + ": sizes 0 to 5 and none " + java.util.Arrays.toString(got[size]));
        System.out.println("  " + forms);
        for (var e : FOUND.entrySet()) {
            System.out.println("FAULT " + e.getKey() + ": " + e.getValue().size());
            for (String q : e.getValue().subList(0, Math.min(8, e.getValue().size()))) System.out.println("      " + q);
        }
        System.out.printf(Locale.ROOT, "processor time per plan %.0f ms, most %.0f (%s)%n", sum / Math.max(1, n - 6), most, slow);
        System.out.println("chunks broken off: " + (begun - ended) + " of " + begun);
        if (FOUND.isEmpty()) System.out.println("ok");
        return FOUND.isEmpty();
    }

    /** Chunks begun, and those whose drawing came to its end. */
    private static int begun, ended;

    private static void draw(MonasteryPlan p, Land wd, String id) {
        begun++;
        try {
            p.draw(wd, wd.cx, wd.cz);
            ended++;
        } catch (RuntimeException e) {
            add("a drawing broke off", id + " chunk " + wd.cx + " " + wd.cz + " " + e);
        }
    }

    private static void check(MonasteryPlan p, Site s, Land wd, Palette pal, String id) {
        int r = s.radius(), c0 = -r - 16 >> 4, c1 = r + 16 >> 4;
        for (int cz = c0; cz <= c1; cz++) for (int cx = c0; cx <= c1; cx++) { wd.cx = cx; wd.cz = cz; draw(p, wd, id); }
        Land o = new Land(wd.place, wd.seed, s.size(), wd.slope);
        MonasteryPlan q = MonasteryPlan.of(s, pal, terrain(o, s));
        for (int cx = c1; cx >= c0; cx--) for (int cz = c0; cz <= c1; cz++) { o.cx = cx; o.cz = cz; draw(q, o, id); }
        if (!o.m.equals(wd.m)) add("differs by the order of the chunks", id);
        for (long k : wd.m.keySet()) if (Math.hypot(BlockPos.getX(k), BlockPos.getZ(k)) > r + 1) { add("outside its radius", id + " " + BlockPos.getX(k) + " " + BlockPos.getZ(k)); break; }
        for (int i = 0; i < p.sites.size(); i++) for (int j = i + 1; j < p.sites.size(); j++) {
            BuildingSite u = p.sites.get(i), v = p.sites.get(j);
            if (u.type() == BuildingType.CLOISTER && (v.type() == BuildingType.WELL || u.variant() == 7 && v.type() == BuildingType.CHURCH)) continue;
            if (u.minX() < v.minX() + v.sizeX() && v.minX() < u.minX() + u.sizeX() && u.minZ() < v.minZ() + v.sizeZ() && v.minZ() < u.minZ() + u.sizeZ()) add("one in the other", id + " " + u.type() + " " + v.type());
        }
        // no high walls round a monastery: one block over the ground is the most, but for the trunks of trees and the gate
        for (int[] c : p.edgeColumns()) {
            if (p.gate() != null && Math.max(Math.abs(c[0] - p.gate().x()), Math.abs(c[1] - p.gate().z())) < 7) continue;
            BlockState b = wd.get(c[0], c[2] + 1, c[1]);
            if (b.isAir() || b.getBlock() instanceof net.minecraft.world.level.block.RotatedPillarBlock || b.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock || b.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()) continue;
            add("a high edge", id + " " + c[0] + " " + c[1] + " y " + (c[2] + 1) + " " + b);
            break;
        }
        // on foot from before the gate
        MonasteryPlan.Gate g = p.gate();
        Map<Long, Boolean> seen = new HashMap<>();
        ArrayDeque<long[]> on = new ArrayDeque<>();
        for (int y = g.y() + 3; y > g.y() - 5 && on.isEmpty(); y--) if (stands(wd, g.x(), y, g.z())) { on.add(new long[]{g.x(), y, g.z()}); seen.put(BlockPos.asLong(g.x(), y, g.z()), true); }
        if (on.isEmpty()) { add("nobody can stand before the gate", id + " " + g); return; }
        while (!on.isEmpty()) {
            long[] c = on.poll();
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int x = (int) c[0] + d.getStepX(), z = (int) c[2] + d.getStepZ(), y0 = (int) c[1];
                if (Math.hypot(x, z) > r) continue;
                for (int y = y0 + 1; y >= y0 - 2; y--) {
                    if (y > y0 && !through(wd, (int) c[0], y0 + 2, (int) c[2]) || y < y0 && !through(wd, x, y0 + 1, z)) continue;
                    if (!stands(wd, x, y, z)) continue;
                    if (seen.put(BlockPos.asLong(x, y, z), true) == null) on.add(new long[]{x, y, z});
                    break;
                }
            }
        }
        for (BuildingSite b : p.sites) {
            if (b.type() == BuildingType.WELL || b.type() == BuildingType.ABBEY_GATE || b.type() == BuildingType.DOVECOTE || b.type() == BuildingType.BEE_HOUSE) continue;
            boolean any = false;
            StringBuilder at = new StringBuilder();
            for (int[] d : BuildingCatalogue.doors(b)) {
                int x = b.worldX(d[0], d[1]), z = b.worldZ(d[0], d[1]);
                at.append(' ').append(x).append(' ').append(z);
                for (int e = 0; e < 9 && !any; e++) for (int y = b.groundY() - 1; y <= b.groundY() + 1; y++) any |= seen.containsKey(BlockPos.asLong(x + e % 3 - 1, y, z + e / 3 - 1));
            }
            if (!any) add("not reached on foot", id + " " + b.type() + "*" + b.variant() + " " + b.facing() + " doors" + at + " y " + b.groundY());
        }
    }

    private static boolean through(Land w, int x, int y, int z) {
        BlockState b = w.get(x, y, z);
        return b.isAir() || b.getBlock() instanceof DoorBlock || b.getBlock() instanceof CarpetBlock || b.getBlock() instanceof FenceGateBlock || b.getFluidState().isEmpty() && b.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
    }

    /** Whether somebody can stand with the feet in the cell: on the block below, or on a half step in it. */
    private static boolean stands(Land w, int x, int y, int z) {
        if (!through(w, x, y + 1, z)) return false;
        double own = top(w, x, y, z), below = top(w, x, y - 1, z);
        return own > 0 && own <= 0.6 && through(w, x, y + 2, z) || through(w, x, y, z) && below > 0.8 && below <= 1.01;
    }

    private static double top(Land w, int x, int y, int z) {
        var s = w.get(x, y, z).getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        return s.isEmpty() ? 0 : s.max(Direction.Axis.Y);
    }
}
