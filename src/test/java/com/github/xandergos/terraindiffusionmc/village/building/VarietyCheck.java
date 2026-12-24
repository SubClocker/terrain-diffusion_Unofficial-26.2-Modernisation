package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/**
 * Measures how different the houses look (run its main; optional arguments: houses per type and tradition, towns per tradition). A front is what is seen
 * from the street: for every column and row the first block, its kind (wall, pane, stair...), its material group and how far back
 * it stands; single weathered blocks and what stands inside do not count. Prints how many different fronts come out per type, and
 * for towns of fifty in each tradition the houses that are most alike.
 */
public final class VarietyCheck {
    private static final int W = 26, H = 24;
    /** Two fronts of a town must differ in more than this share of what is seen. */
    private static final double LIMIT = 0.08;
    private static final BuildingType[] TOWN = {BuildingType.HOUSE, BuildingType.HOUSE, BuildingType.HOUSE, BuildingType.HOUSE, BuildingType.HOUSE_TALL, BuildingType.ROW_HOUSE, BuildingType.ROW_HOUSE,
            BuildingType.SHOP_HOUSE, BuildingType.COTTAGE, BuildingType.FARMHOUSE, BuildingType.TAVERN};

    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        System.exit(run(a) ? 0 : 1);
    }

    public static boolean run(String[] a) {
        WarmthCheck.tags();
        com.github.xandergos.terraindiffusionmc.village.SiteClimate.setSource((i, j) -> null);   // no world: garden trees keep their kind
        int n = a.length > 0 ? Integer.parseInt(a[0]) : 150;
        System.out.println("different fronts of " + n + " houses (bodies only, with materials), by tradition");
        for (BuildingType t : new BuildingType[]{BuildingType.HOUSE, BuildingType.HOUSE_TALL, BuildingType.ROW_HOUSE, BuildingType.SHOP_HOUSE, BuildingType.COTTAGE, BuildingType.FARMHOUSE, BuildingType.TAVERN}) {
            StringBuilder o = new StringBuilder(String.format("  %-10s", t));
            for (Tradition tr : Tradition.values()) {
                Set<Integer> bodies = new HashSet<>(), all = new HashSet<>();
                for (int i = 0; i < n; i++) {
                    int[] f = front(t, 0, tr, 1000L + i, 3);
                    all.add(Arrays.hashCode(f));
                    for (int j = 0; j < f.length; j++) f[j] &= 0xFF;
                    bodies.add(Arrays.hashCode(f));
                }
                o.append(String.format(" %s %d %d", tr.name().substring(0, 3), bodies.size(), all.size()));
            }
            System.out.println(o);
        }
        boolean ok = true;
        int towns = a.length > 1 ? Integer.parseInt(a[1]) : 4;
        for (Tradition tr : Tradition.values()) for (int town = 0; town < towns; town++) {
            Random r = new Random(tr.ordinal() + 100L * town);
            List<int[]> fronts = new ArrayList<>();
            List<String> names = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                BuildingType t = TOWN[r.nextInt(TOWN.length)];
                int v = r.nextInt(t.variants());
                fronts.add(front(t, v, tr, 5000L + 100 * town + i, 3));
                names.add(t + ":" + v + ":" + tr + ":" + (5000 + 100 * town + i));
            }
            double near = 1, sum = 0;
            String who = "";
            for (int i = 0; i < 50; i++) {
                double own = 1;
                for (int j = 0; j < 50; j++) {
                    if (i == j) continue;
                    double d = difference(fronts.get(i), fronts.get(j));
                    own = Math.min(own, d);
                    if (i < j && d <= LIMIT) System.out.println(String.format(Locale.ROOT, "  alike: %s and %s, %.0f%%", names.get(i), names.get(j), 100 * d));
                    if (d < near) { near = d; who = names.get(i) + " and " + names.get(j); }
                }
                sum += own;
            }
            ok &= near > LIMIT;
            System.out.println(String.format(Locale.ROOT, "town of 50, %s: the nearest neighbour differs in %.0f%% of the front on average, the most alike in %.0f%% (%s)", tr, 2 * sum, 100 * near, who));
        }
        System.out.println(ok ? "ok" : "FAULT two houses of a town look the same");
        return ok;
    }

    /** Share of the cells of two fronts that differ, of those where either has something. */
    private static double difference(int[] a, int[] b) {
        int n = 0, d = 0;
        for (int i = 0; i < a.length; i++) if (a[i] != 0 || b[i] != 0) { n++; if (a[i] != b[i]) d++; }
        return (double) d / n;
    }

    /** One entry per column and row, the house centred: kind and depth in the low byte, material above. */
    private static int[] front(BuildingType t, int v, Tradition tr, long seed, int step) {
        BuildingSite s = BuildingCheck.site(new BuildingCheck.World(), t, v, 0, 0, Direction.NORTH, seed, BuildingCheck.palette(tr, 0), 0, false, false);
        BuildingCanvas c = new BuildingCanvas(s, BuildingCatalogue.NOTHING);
        c.traced = true;
        BuildingCatalogue.design(t).build(s, c);
        int[] f = new int[W * H];
        for (int y = 0; y < H; y++) for (int x = 0; x < c.kit.w; x++) for (int z = 0; z < c.kit.d; z++) {
            BlockState b = c.kit.at(x, y, z);
            if (b.isAir() || c.kit.loose.get(c.kit.index(x, y, z))) continue;
            f[y * W + x + (W - c.kit.w) / 2] = kind(b) << 4 | Math.min(15, z / step) | group(b) << 8;
            break;
        }
        return f;
    }

    private static int kind(BlockState s) {
        Block b = s.getBlock();
        return b instanceof IronBarsBlock ? 1 : b instanceof DoorBlock ? 2 : b instanceof StairBlock ? 3 : b instanceof SlabBlock ? 4 : b instanceof TrapDoorBlock ? 5
                : b instanceof CrossCollisionBlock ? 6 : b instanceof LanternBlock ? 7 : Kit.full(s) ? 8 : 9;
    }

    private static int group(BlockState s) {
        String n = Look.name(s);
        for (String w : new String[]{"dark_oak", "pale_oak", "spruce", "oak", "birch", "mangrove", "warped", "acacia", "jungle", "bamboo"}) if (n.contains(w)) return 1 + w.hashCode() % 97;
        if (n.contains("quartz") || n.contains("calcite") || n.contains("diorite")) return 200;
        if (n.contains("brick") && !n.contains("stone") && !n.contains("mud") || n.equals("granite")) return 201;
        if (n.contains("cobble") || n.contains("stone_brick") || n.contains("andesite") || n.contains("tuff")) return 202;
        return n.hashCode() & 0xFFFF | 1 << 16;
    }
}
