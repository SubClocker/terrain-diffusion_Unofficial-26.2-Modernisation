package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import com.github.xandergos.terraindiffusionmc.village.building.Stonework;
import com.github.xandergos.terraindiffusionmc.village.building.Tradition;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/**
 * High walls of stone round a strong place, drawn into a {@link Layout}: a line of few long stretches round given points, courses
 * that step with the ground, with crenels or a coping, and small round towers at the bends. For castles; other places only take the
 * line and the weathered stone, their edges stay low.
 */
final class CurtainWall {
    private CurtainWall() { }

    // ================================================================================================= the line

    /** Slopes the wall runs in: along the axes, one in four, and slantwise. */
    private static final double[] RUNS = {0, Math.atan(0.25), Math.PI / 4, Math.PI / 2 - Math.atan(0.25)};

    /** A few long stretches round all the points, no more than {@code most} and none shorter than {@code least} where that can be. */
    static List<double[]> outline(List<double[]> of, int most, double least) {
        double[] ways = new double[16], reach = new double[16];
        List<double[]> hull = hull(of);
        java.util.TreeSet<Integer> used = new java.util.TreeSet<>(List.of(0, 4, 8, 12));
        for (int i = 0; i < 16; i++) ways[i] = i / 4 * Math.PI / 2 + RUNS[i % 4];
        for (int i = 0; i < hull.size(); i++) {   // the directions its sides look to, as far as they are long
            double[] a = hull.get(i), b = hull.get((i + 1) % hull.size());
            if (Math.hypot(b[0] - a[0], b[1] - a[1]) < 6) continue;
            double way = Math.atan2(-(b[0] - a[0]), b[1] - a[1]);   // outwards
            int k = 0;
            for (int j = 1; j < 16; j++) if (Math.cos(ways[j] - way) > Math.cos(ways[k] - way)) k = j;
            used.add(k);
        }
        List<Integer> sides = new ArrayList<>(used);
        for (int i : sides) {
            reach[i] = -1e18;
            for (double[] p : hull) reach[i] = Math.max(reach[i], p[0] * Math.cos(ways[i]) + p[1] * Math.sin(ways[i]));
        }
        while (sides.size() > 4) {
            int n = sides.size(), drop = -1;
            double little = Double.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                int a = sides.get((i + n - 1) % n), c = sides.get((i + 1) % n), b = sides.get(i);
                double[] p = meet(ways, reach, a, b), q = meet(ways, reach, b, c);
                double long_ = Math.hypot(p[0] - q[0], p[1] - q[1]), turn = Math.floorMod(c - a, 16) * Math.PI / 8;
                if (n <= most && long_ >= least || turn > 2.4) continue;
                double[] o = meet(ways, reach, a, c);
                double more = Math.abs((q[0] - p[0]) * (o[1] - p[1]) - (q[1] - p[1]) * (o[0] - p[0])) / 2;
                if (more < little) { little = more; drop = i; }
            }
            if (drop < 0) break;
            sides.remove(drop);
        }
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < sides.size(); i++) out.add(meet(ways, reach, sides.get(i), sides.get((i + 1) % sides.size())));
        return out;
    }

    /** Where two sides meet, each given by its direction and its distance along it. */
    private static double[] meet(double[] ways, double[] reach, int a, int b) {
        double ca = Math.cos(ways[a]), sa = Math.sin(ways[a]), cb = Math.cos(ways[b]), sb = Math.sin(ways[b]), det = ca * sb - sa * cb;
        return new double[]{(reach[a] * sb - reach[b] * sa) / det, (ca * reach[b] - cb * reach[a]) / det};
    }

    /** The convex hull, turning from x towards z. */
    private static List<double[]> hull(List<double[]> of) {
        List<double[]> p = new ArrayList<>(of), out = new ArrayList<>();
        p.sort((a, b) -> a[0] != b[0] ? Double.compare(a[0], b[0]) : Double.compare(a[1], b[1]));
        for (int pass = 0; pass < 2; pass++) {
            int from = out.size();
            for (double[] c : p) {
                while (out.size() >= from + 2 && turn(out.get(out.size() - 2), out.get(out.size() - 1), c) <= 0) out.removeLast();
                out.add(c);
            }
            out.removeLast();
            java.util.Collections.reverse(p);
        }
        return out;
    }

    private static double turn(double[] a, double[] b, double[] c) { return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]); }

    static boolean within(List<double[]> ring, double x, double z) {
        for (int i = 0; i < ring.size(); i++) {
            double[] a = ring.get(i), b = ring.get((i + 1) % ring.size());
            if ((b[0] - a[0]) * (z - a[1]) - (b[1] - a[1]) * (x - a[0]) < 0) return false;
        }
        return true;
    }

    // ================================================================================================= the wall

    /**
     * Puts up a wall on cells of the layout (indices of its terrain), once the ground on both sides has its level.
     *
     * @param high    courses over the highest ground beside it
     * @param crenels crenels in place of a coping
     * @param ruin    fallen in stretches
     */
    static void raise(Layout l, Palette pal, long seed, List<Integer> cells, int high, boolean crenels, boolean ruin) {
        Terrain t = l.t;
        int n = cells.size(), w = t.w;
        int[] foot = new int[n], tops = new int[w * t.h];
        boolean[] line = new boolean[tops.length];
        for (int k = 0; k < n; k++) {
            int i = cells.get(k), lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            line[i] = true;
            for (int b = -1; b <= 1; b++) for (int a = -1; a <= 1; a++) { int y = t.g[i + b * w + a]; lo = Math.min(lo, y); hi = Math.max(hi, y); }
            foot[k] = lo;
            tops[i] = hi + high;
        }
        Palette p = Things.works(pal);
        boolean tiled = !pal.arid() && pal.tradition() != Tradition.NORTH_COAST;
        BlockState tile = Things.b(pal.tradition() == Tradition.BOREAL ? "spruce_slab" : pal.tradition() == Tradition.INLAND || pal.tradition() == Tradition.COAST ? "brick_slab" : "cobbled_deepslate_slab");
        Direction shade = pal.south() ? Direction.SOUTH : Direction.NORTH;
        for (int k = 0; k < n; k++) {
            int i = cells.get(k), x = t.x0 + i % w, z = t.z0 + i / w, top = tops[i];
            for (int b = -3; b <= 3; b++) for (int a = -3; a <= 3; a++) if (line[i + b * w + a] && (a == 0 || b == 0)) top = Math.max(top, tops[i + b * w + a]);   // level stretches with steps between them
            if (ruin) top = foot[k] + (int) Math.round((top - foot[k]) * Math.max(0, Math.min(1, 1.7 * Layout.noise(x, z, 9, seed + 7) - 0.2)));
            Direction out = line[i - 1] || line[i + 1] ? shade : Direction.EAST;
            for (int y = foot[k] - 2; y < top; y++) l.o.set(x, y, z, stone(pal, seed, Stonework.Form.FULL, x, y, z, y - foot[k], out, ruin));
            if (ruin) continue;
            if (crenels) { if ((x + z) % 3 != 0) l.o.set(x, top, z, stone(pal, seed, Stonework.Form.FULL, x, top, z, 9, out, false)); }
            else l.o.set(x, top, z, (x + z) % 7 == 0 ? p.dressed() : tiled ? tile : p.rubbleSlab());
        }
    }

    /**
     * A round tower five wide at a bend: a small room with a door to the side {@code d} and slits, under a pointed roof.
     *
     * @param high courses of the wall it stands in; it is two higher
     * @param in   cells inside the wall: no slits look there
     */
    static void tower(Layout l, Palette pal, long seed, int x, int z, int high, Direction d, boolean[] in) {
        Terrain t = l.t;
        int y = l.y(x + 3 * d.getStepX(), z + 3 * d.getStepZ()), foot = y;
        for (int b = -3; b <= 3; b++) for (int a = -3; a <= 3; a++) foot = Math.min(foot, t.g[t.i(x + a, z + b)]);
        int top = y + high + 2;
        Palette p = Things.works(pal);
        for (int b = -2; b <= 2; b++) for (int a = -2; a <= 2; a++) {
            if (a * a + b * b > 5) continue;
            boolean ring = Math.max(Math.abs(a), Math.abs(b)) == 2;
            Direction out = Math.abs(a) == 2 ? a > 0 ? Direction.EAST : Direction.WEST : b > 0 ? Direction.SOUTH : Direction.NORTH;
            for (int k = foot - 2; k < top; k++) l.o.set(x + a, k, z + b, ring || k < y - 1 ? stone(pal, seed, Stonework.Form.FULL, x + a, k, z + b, k - foot, out, false) : k == y - 1 ? p.dressed() : Things.s(Blocks.AIR));
            BlockState slope = pal.roofStairs().setValue(StairBlock.FACING, out.getOpposite());
            l.o.set(x + a, top, z + b, ring ? slope : pal.roofPlanks());
            if (!ring) l.o.set(x + a, top + 1, z + b, a == 0 && b == 0 ? pal.roofPlanks() : a != 0 && b != 0 ? pal.roofSlab() : pal.roofStairs().setValue(StairBlock.FACING, a > 0 ? Direction.WEST : a < 0 ? Direction.EAST : b > 0 ? Direction.NORTH : Direction.SOUTH));
        }
        l.o.set(x, top + 2, z, pal.roofPlanks());
        l.o.set(x, top + 3, z, pal.fence());
        l.o.set(x, top - 1, z, Things.s(Blocks.LANTERN).setValue(BlockStateProperties.HANGING, true));
        for (Direction q : Direction.Plane.HORIZONTAL) {
            int a = x + 2 * q.getStepX(), b = z + 2 * q.getStepZ();
            if (q == d) {
                BlockState door = pal.door().setValue(BlockStateProperties.HORIZONTAL_FACING, d.getOpposite());
                l.o.set(a, y, b, door);
                l.o.set(a, y + 1, b, door.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
            } else if (!in[t.i(a + q.getStepX(), b + q.getStepZ())]) l.o.set(a, top - 3, b, Things.s(Blocks.IRON_BARS));
        }
        l.o.set(x - d.getStepX() + d.getClockWise().getStepX(), y, z - d.getStepZ() + d.getClockWise().getStepZ(), Things.s(Blocks.BARREL).setValue(BlockStateProperties.FACING, Direction.UP));
    }

    /** The stone of the place as it weathers in a wall: single bright stones among grey ones, moss at the foot and on the shady side. */
    static BlockState stone(Palette pal, long seed, Stonework.Form form, int x, int y, int z, int above, Direction out, boolean ruin) {
        Palette p = Things.works(pal);
        double damp = Math.min(1, 1.5 * Stonework.damp(pal, above, out, false, 99));
        if (p != pal && Layout.noise(x + 2 * y, z - 2 * y, 4, seed + 5) > 0.66) p = pal;
        return Stonework.block(p, pal.arid() ? Stonework.Use.BRICK : Stonework.Use.RUBBLE, form, x, y, z, above, damp, ruin ? 0.8 : 0.5);
    }
}
