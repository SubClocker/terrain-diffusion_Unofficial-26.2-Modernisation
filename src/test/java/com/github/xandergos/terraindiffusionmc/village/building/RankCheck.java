package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Self-checking test that a building can be done up or run down in place (run its main; optional arguments: seeds per case, types or
 * "all", a tradition). The same plot and seed is drawn at every wealth and state of repair and compared cell by cell: the shape of
 * every wall, floor, ceiling, door, stair, bed and built-in piece must be the same, only its material may differ. Free to differ are
 * loose furniture and what hangs outside on the walls or stands in the garden. A ruin may also lack doors and windows, and from the
 * tops of its walls upwards whatever has fallen.
 * Prints per type how many blocks a step up or down changes, for the villagers who will do the work.
 */
public final class RankCheck {
    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        com.github.xandergos.terraindiffusionmc.village.SiteClimate.setSource((i, j) -> null);   // no world: garden trees keep their kind
        System.exit(run(a) ? 0 : 1);
    }

    /** Drawings begun, and those that came to their end. */
    private static int begun, ended;

    private record Drawn(Kit k, BitSet out, List<int[]> doors) {
        static Drawn of(BuildingSite s) {
            begun++;
            BuildingCanvas c = new BuildingCanvas(s, BuildingCatalogue.NOTHING);
            c.traced = true;
            BuildingCatalogue.design(s.type()).build(s, c);
            Drawn all = new Drawn(c.kit, Upkeep.outside(c.kit), c.doors);
            ended++;
            return all;
        }
    }

    public static boolean run(String[] a) {
        WarmthCheck.tags();
        int seeds = a.length > 0 ? Integer.parseInt(a[0]) : 3, n = 0, faults = 0;
        String type = a.length > 1 && !a[1].equals("all") ? a[1] : "", trad = a.length > 2 ? a[2] : "";
        Map<String, String> first = new LinkedHashMap<>();
        Map<String, Integer> count = new TreeMap<>();
        Map<BuildingType, double[]> change = new TreeMap<>();
        for (BuildingType t : BuildingType.values()) {
            if (!type.isEmpty() && !List.of(type.split(",")).contains(t.name())) continue;
            for (int v = 0; v < t.variants(); v++) for (Tradition tr : Tradition.values()) for (int i = 0; i < seeds; i++) {
                if (!trad.isEmpty() && !tr.name().equals(trad)) continue;
                BuildingSite s = BuildingCheck.site(new BuildingCheck.World(), t, v, tr, i);
                Drawn base;
                try { base = Drawn.of(s.with(1, 2)); } catch (RuntimeException e) { faults++; first.putIfAbsent(t + " broken", s + " " + e); continue; }
                double[] c = change.computeIfAbsent(t, q -> new double[5]);
                c[4]++;
                for (int w = 0; w < 3; w++) for (int r = 0; r < 4; r++) {
                    if (w == 1 && r == 2) continue;
                    n++;
                    Drawn b;
                    try { b = Drawn.of(s.with(w, r)); } catch (RuntimeException e) { faults++; first.putIfAbsent(t + " broken", s + " " + e); continue; }
                    List<String> bad = new ArrayList<>();
                    int changed = compare(base, b, r == 0, bad);
                    if (r == 2) c[w == 0 ? 0 : 1] += changed;
                    if (w == 1 && r < 2) c[2 + r] += changed;
                    if (!same(base.doors, b.doors)) bad.add("doors differ");
                    if (r > 0 && base.k.beds != b.k.beds) bad.add("beds " + base.k.beds + " and " + b.k.beds);
                    if (bad.isEmpty()) continue;
                    faults++;
                    count.merge(t.name(), 1, Integer::sum);
                    first.putIfAbsent(t + ":" + v + ":" + tr, t + ":" + v + ":" + tr + " i=" + i + " wealth " + w + " repair " + r + ": " + bad.size() + " cells, " + bad.get(0) + (bad.size() > 1 ? "; " + bad.get(bad.size() / 2) + "; " + bad.get(bad.size() - 1) : ""));
                }
            }
        }
        System.out.println(n + " pairs of drawings compared, " + (faults == 0 ? "ok: walls, floors, doors, stairs and beds stay" : faults + " FAULTS " + count) + "; broken off: " + (begun - ended) + " of " + begun);
        int shown = 0;
        for (String q : first.values()) if (shown++ < 24) System.out.println("  " + q);
        System.out.println("blocks changed from common and kept to: poor, rich, ruined, neglected");
        StringBuilder o = new StringBuilder();
        change.forEach((t, c) -> o.append(String.format("  %s %.0f %.0f %.0f %.0f;", t, c[0] / c[4], c[1] / c[4], c[2] / c[4], c[3] / c[4])));
        System.out.println(o);
        return faults == 0;
    }

    /** Counts the cells with another block; adds those whose shape differs where it must not. */
    private static int compare(Drawn a, Drawn b, boolean ruin, List<String> bad) {
        int n = 0, top = Math.max(a.k.top(), b.k.top()) + 1;
        for (int y = -4; y < top; y++) for (int z = 0; z < a.k.d + a.k.garden; z++) for (int x = 0; x < a.k.w; x++) {
            BlockState p = a.k.at(x, y, z), q = b.k.at(x, y, z);
            if (p == q) continue;
            n++;
            if (p.is(q.getBlock()) || sameShape(p, q) || rail(p) && rail(q) || p.getLightEmission() > 13 && q.getLightEmission() > 13) continue;
            if (y < 0 && !(a.k.drawn(x, y, z) && b.k.drawn(x, y, z))) continue;   // the world's own ground
            int i = a.k.index(x, y, z);
            if (a.k.loose.get(i) || b.k.loose.get(i)) continue;
            if (y >= 0 && fitting(p, a, i) && fitting(q, b, i)) continue;   // shutters, a pot, a creeper, a fence in the garden
            if (ruin && (y >= b.k.fallen || q.isAir() && !Kit.full(p) && !step(p))) continue;
            if (p.isAir() && a.out.get(i) && Look.name(q).endsWith("_log")) continue;   // ends of the round logs of a poor house
            bad.add("(" + x + "," + y + "," + z + ") " + Look.name(p) + " and " + Look.name(q));
        }
        return n;
    }

    /** What one may walk on; a bracket (an upturned stair) may fall. */
    private static boolean step(BlockState s) {
        return s.getBlock() instanceof net.minecraft.world.level.block.StairBlock ? s.getValue(net.minecraft.world.level.block.StairBlock.HALF) == net.minecraft.world.level.block.state.properties.Half.BOTTOM : s.getBlock() instanceof net.minecraft.world.level.block.SlabBlock;
    }

    /** A rail of wood may become one of iron. */
    private static boolean rail(BlockState s) { return s.getBlock() instanceof net.minecraft.world.level.block.FenceBlock || s.getBlock() instanceof net.minecraft.world.level.block.IronBarsBlock; }

    /** Air outside, or something small that hangs or stands there. */
    private static boolean fitting(BlockState s, Drawn d, int i) {
        return s.isAir() ? d.out.get(i) : s.getBlock() instanceof TrapDoorBlock || !Kit.full(s) && d.out.get(i);
    }

    private static boolean same(List<int[]> a, List<int[]> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!java.util.Arrays.equals(a.get(i), b.get(i))) return false;
        return true;
    }

    private static final Map<BlockState, Map<BlockState, Boolean>> SAME = new HashMap<>();

    private static boolean sameShape(BlockState a, BlockState b) {
        return SAME.computeIfAbsent(a, q -> new HashMap<>()).computeIfAbsent(b, q -> {
            VoxelShape s = a.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO), t = b.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            return a.isAir() == b.isAir() && !Shapes.joinIsNotEmpty(s, t, BooleanOp.NOT_SAME);
        });
    }
}
