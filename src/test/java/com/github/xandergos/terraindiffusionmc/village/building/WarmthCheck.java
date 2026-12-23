package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.indoor.InsulationTable;
import com.github.xandergos.terraindiffusionmc.indoor.core.RoomPhysics;
import com.github.xandergos.terraindiffusionmc.indoor.core.RoomScanner;
import com.github.xandergos.terraindiffusionmc.indoor.core.RoomShell;
import com.github.xandergos.terraindiffusionmc.indoor.core.ThermalGrid;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Measures the living rooms of houses in the mod's own room model (run its main; optional arguments: seeds per case, types):
 * the room round the hearth must be one closed room with its doors shut, and with the fire lit it should be 15 to 20 degrees at
 * the usual January temperature of the tradition's climate. Rooms next door and above count as the unheated rooms they are.
 */
public final class WarmthCheck {
    /** January and annual mean temperature of the climates each tradition is built in. */
    private static float[] climate(Tradition t) {
        return switch (t) {
            case BOREAL -> new float[]{-12, 1};
            case HIGHLAND -> new float[]{-7, 4};
            case NORTH_COAST -> new float[]{-3, 3.5f};
            case STEPPE -> new float[]{-5, 9};
            case INLAND -> new float[]{-1, 11};
            case WET_HILLS -> new float[]{4, 13};
            case COAST -> new float[]{5, 14};
            default -> new float[]{16, 23};
        };
    }

    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        com.github.xandergos.terraindiffusionmc.village.SiteClimate.setSource((i, j) -> null);   // no world: garden trees keep their kind
        System.exit(run(a) ? 0 : 1);
    }

    public static boolean run(String[] a) {
        if (!built) { built = true; tags(); InsulationTable.build(); }
        int seeds = a.length > 0 ? Integer.parseInt(a[0]) : 6;
        List<String> types = List.of((a.length > 1 ? a[1] : "HOUSE,ROW_HOUSE,HOUSE_TALL,FARMHOUSE,COTTAGE,HUT,CROFT,SHOP_HOUSE,TAVERN,INN").split(","));
        RoomScanner scan = new RoomScanner();
        if (a.length > 2) for (String b : "dirt grass_block spruce_planks spruce_slab spruce_log cobblestone glass_pane spruce_door campfire hay_block moss_block stone_bricks".split(" ")) {
            BlockState s = Kit.B(b);
            int id = Block.getId(s);
            System.out.println("  " + b + ": " + InsulationTable.describe(s) + " r " + InsulationTable.props().r[id] + " flags " + InsulationTable.props().flags[id] + " leak " + InsulationTable.props().leak[id]);
        }
        Map<String, Integer> open = new TreeMap<>();
        boolean good = true;
        for (Tradition tr : Tradition.values()) {
            if (a.length > 2 && !tr.name().equals(a[2])) continue;
            float[] cl = climate(tr);
            java.util.ArrayList<Double> warm = new java.util.ArrayList<>(), cold = new java.util.ArrayList<>();
            int rooms = 0, none = 0;
            String first = "";
            for (String name : types) {
                BuildingType t = BuildingType.valueOf(name);
                for (int v = 0; v < t.variants(); v++) for (int i = 0; i < seeds; i++) {
                    BuildingCheck.World w = new BuildingCheck.World();
                    BuildingSite s = BuildingCheck.site(w, t, v, tr, i).with(1, 2);
                    w.site = s;
                    BuildingCatalogue.place(s, w);
                    int[] h = null;
                    for (int[] p : BuildingCatalogue.places(s)) if (p[3] == BuildingCatalogue.PLACE_HEARTH && h == null) h = p;
                    if (h == null) { none++; continue; }
                    BlockPos fire = new BlockPos(s.worldX(h[0], h[2]), s.groundY() + h[1], s.worldZ(h[0], h[2]));
                    RoomShell lit = null, out = null;
                    String why = "no free cell";
                    for (int pass = 0; pass < 2; pass++) {
                        for (int[] p : BuildingCatalogue.places(s)) {
                            if (p[3] != BuildingCatalogue.PLACE_HEARTH) continue;
                            BlockPos q = new BlockPos(s.worldX(p[0], p[2]), s.groundY() + p[1], s.worldZ(p[0], p[2]));
                            BlockState f = w.get(q.getX(), q.getY(), q.getZ());
                            if (f.hasProperty(BlockStateProperties.LIT)) w.m.put(q.asLong(), f.setValue(BlockStateProperties.LIT, pass == 0));
                        }
                        for (Direction d : Frame.SIDES) {
                            BlockPos c = fire.relative(d);
                            if (!InsulationTable.props().passable(Block.getId(w.get(c.getX(), c.getY(), c.getZ())))) continue;
                            RoomScanner.Result r = scan.scan(new Grid(w), InsulationTable.props(), c.getX(), c.getY(), c.getZ(), 2048);
                            if (r.indoors()) { if (pass == 0) lit = r.shell(); else out = r.shell(); break; }
                            why = String.valueOf(r.outdoors());
                            if (first.isEmpty() && r.path() != null && r.path().length > 0) { long e = r.path()[r.path().length - 1]; first = name + ":" + v + " i=" + i + " facing " + s.facing() + " way out at " + local(s, RoomShell.unpackX(e), RoomShell.unpackY(e), RoomShell.unpackZ(e)); }
                        }
                    }
                    rooms++;
                    if (lit == null || out == null) { open.merge(tr + " " + name + " " + why, 1, Integer::sum); if (first.isEmpty()) first = name + ":" + v + " i=" + i + " " + why; continue; }
                    warm.add(balance(w, lit, cl));
                    if (a.length > 2) System.out.printf(java.util.Locale.ROOT, "  %s:%d i=%d %.1f; cells %d, UA %.0f of it leaks %.0f, infiltration %.0f, vents %.0f/%.0f, ground %.0f, partitions %.0f (%d), heat %.0f W, glass %d; %s%n", name, v, i, balance(w, lit, cl), lit.size(), lit.uaTotal(), lit.leak, lit.infil,
                            lit.vents, lit.ventsSide, lit.g(), lit.gPart(), lit.partU.length, lit.qSrc, lit.glassFaces, java.util.Arrays.toString(lit.partU));
                    cold.add(balance(w, out, cl));
                }
            }
            warm.sort(null);
            cold.sort(null);
            int n = warm.size();
            if (n == 0) { System.out.println(tr + ": " + rooms + " rooms, none closed; " + first); good = false; continue; }
            System.out.printf(java.util.Locale.ROOT, "%-11s %3d rooms, %d closed (%d houses without hearth), January %.0f: lit %.1f / %.1f / %.1f (lowest tenth, middle, highest tenth), out %.1f%s%n", tr, rooms, n, none, cl[0],
                    warm.get(n / 10), warm.get(n / 2), warm.get(n - 1 - n / 10), cold.get(n / 2), first.isEmpty() ? "" : "; first open: " + first);
            good &= n == rooms;
        }
        System.out.println("open rooms: " + open);
        return good;
    }

    private static boolean tagged, built;

    /** Binds the game's block tags, which it does itself only when it loads a world; the insulation table asks for them. */
    public static void tags() {
        if (tagged) return;
        tagged = true;
        String root = "data/minecraft/tags/block/";
        Map<String, java.util.Set<String>> of = new java.util.HashMap<>();
        try {
            java.util.jar.JarFile jar = ((java.net.JarURLConnection) Block.class.getResource("/" + root + "piglin_repellents.json").openConnection()).getJarFile();
            for (var e : java.util.Collections.list(jar.entries())) {
                if (!e.getName().startsWith(root) || !e.getName().endsWith(".json")) continue;
                java.util.Set<String> s = new java.util.LinkedHashSet<>();
                try (var in = new java.io.InputStreamReader(jar.getInputStream(e), java.nio.charset.StandardCharsets.UTF_8)) {
                    for (var v : com.google.gson.JsonParser.parseReader(in).getAsJsonObject().getAsJsonArray("values")) s.add(v.isJsonObject() ? v.getAsJsonObject().get("id").getAsString() : v.getAsString());
                }
                of.put("#minecraft:" + e.getName().substring(root.length(), e.getName().length() - 5), s);
            }
            Map<Block, java.util.Set<net.minecraft.tags.TagKey<Block>>> by = new java.util.HashMap<>();
            for (String t : of.keySet()) {
                var key = net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BLOCK, net.minecraft.resources.Identifier.parse(t.substring(1)));
                java.util.ArrayDeque<String> open = new java.util.ArrayDeque<>(of.get(t));
                java.util.Set<String> seen = new java.util.HashSet<>();
                while (!open.isEmpty()) {
                    String n = open.pop();
                    if (!seen.add(n)) continue;
                    if (n.startsWith("#")) open.addAll(of.getOrDefault(n, java.util.Set.of()));
                    else by.computeIfAbsent(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.parse(n)), q -> new java.util.HashSet<>()).add(key);
                }
            }
            var bind = net.minecraft.core.Holder.Reference.class.getDeclaredMethod("bindTags", java.util.Collection.class);
            bind.setAccessible(true);
            for (Block b : net.minecraft.core.registries.BuiltInRegistries.BLOCK) bind.invoke(b.builtInRegistryHolder(), by.getOrDefault(b, java.util.Set.of()));
            if (!net.minecraft.world.level.block.Blocks.OAK_DOOR.defaultBlockState().is(net.minecraft.tags.BlockTags.DOORS)) throw new IllegalStateException("the block tags are not bound: a door is no door");
        } catch (java.io.IOException | ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String local(BuildingSite s, int x, int y, int z) {
        for (int lx = -1; lx <= s.width(); lx++) for (int lz = -1; lz <= s.plotDepth(); lz++) if (s.worldX(lx, lz) == x && s.worldZ(lx, lz) == z) return "(" + lx + "," + (y - s.groundY()) + "," + lz + ")";
        return "beyond the plot";
    }

    /** The room's steady temperature on a January night, with the unheated rooms round it and the open air under eaves as the game finds them. */
    private static double balance(BuildingCheck.World w, RoomShell s, float[] cl) {
        float[] ground = new float[RoomShell.BIN_DEPTH.length];
        for (int k = 0; k < ground.length; k++) ground[k] = RoomPhysics.groundTemperature(cl[1], d -> (cl[0] - cl[1]) * Math.cos((d - 20) / 365 * 2 * Math.PI), 20, RoomShell.BIN_DEPTH[k]);
        RoomScanner scan = new RoomScanner();
        RoomShell[] next = beyond(w, scan, s);
        RoomShell[][] far = new RoomShell[next.length][];
        for (int i = 0; i < next.length; i++) if (next[i] != null) far[i] = beyond(w, scan, next[i]);
        float t = cl[0];
        float[] mine = new float[next.length];
        for (int step = 0; step < 12; step++) {
            for (int i = 0; i < next.length; i++) {
                mine[i] = Float.NaN;
                if (next[i] == null) continue;
                float[] p = new float[far[i].length];
                for (int q = 0; q < p.length; q++) p[q] = far[i][q] == null ? Float.NaN : far[i][q].id == s.id ? t : 0.5f * (t + cl[0]);
                mine[i] = RoomPhysics.balance(next[i], cl[0], ground, RoomPhysics.Sun.NIGHT, 0, p).steadyC();
            }
            t = RoomPhysics.balance(s, cl[0], ground, RoomPhysics.Sun.NIGHT, 0, mine).steadyC();
        }
        return t;
    }

    /** The rooms beyond the partitions of a room; null: the air outside. */
    private static RoomShell[] beyond(BuildingCheck.World w, RoomScanner scan, RoomShell s) {
        RoomShell[] r = new RoomShell[s.partCells.length];
        for (int i = 0; i < r.length; i++) {
            long c = s.partCells[i];
            RoomScanner.Result q = scan.scan(new Grid(w), InsulationTable.props(), RoomShell.unpackX(c), RoomShell.unpackY(c), RoomShell.unpackZ(c), 2048);
            r[i] = q.indoors() ? q.shell() : null;
        }
        return r;
    }

    private record Grid(BuildingCheck.World w) implements ThermalGrid {
        public int state(int x, int y, int z) { return Block.getId(w.get(x, y, z)); }

        public int skyTop(int x, int z) {
            for (int y = 64 + 48; y > 40; y--) {
                BlockState b = w.get(x, y, z);
                if (b.blocksMotion() && !(b.getBlock() instanceof LeavesBlock)) return y + 1;
            }
            return 40;
        }
    }
}
