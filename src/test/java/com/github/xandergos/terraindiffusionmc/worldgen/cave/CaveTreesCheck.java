package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.trees.LivingTreePlacer;
import com.github.xandergos.terraindiffusionmc.trees.NearChunksCheck;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWood;
import com.github.xandergos.terraindiffusionmc.trees.core.Neighbours;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.github.xandergos.terraindiffusionmc.village.GrowthCheck;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldCaves;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Kind;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * No tree shuts a way into a cave (run its main with an empty folder; part of the build): a canyon runs down from its swallow hole into
 * a wooded slope, as deep and as wide as real ones. Trees of every form stand round it, some where a spruce once shut such a way.
 * Without the rule ({@link CaveWays}) this test must see them in it.
 */
public final class CaveTreesCheck {
    private static final int SEA = HeightConverter.seaLevel();
    /** The way down, from a swallow hole near the corner of four chunks. */
    private static final List<Piece> WAY = List.of(piece(-3.5, 100, -1.5, 4, 97.6, 6), piece(4, 97.6, 6, 11, 94, 12), piece(11, 94, 12, 20, 88, 17));
    /** Where trees stood by the real one, from its swallow hole. */
    private static final int[][] STOOD = {{5, 2}, {-2, 0}, {0, 5}};
    private static final Map<Long, BlockState> SET = new HashMap<>();
    private static boolean failed;

    private static Piece piece(double ax, double ay, double az, double bx, double by, double bz) {
        return new Piece(Kind.CANYON, 1, ax, ay, az, bx, by, bz, 1.5, 2.2, 0, Double.NaN, Double.NaN);
    }

    /** The first block over the ground, over the sea. */
    private static int top(int x, int z) {
        return (int) Math.floor(100 + 0.2 * (x + 3.5) - 0.1 * (z + 1.5));
    }

    /** Whether the canyon is cut there: it is open to the sky as far down as this wood reaches. */
    private static boolean cut(int x, int y, int z) {
        for (Piece p : WAY)
            for (int k = y; k > y - 24 && CaveShape.aside(p, x + 0.5, z + 0.5) < p.half(); k--) if (CaveShape.open(p, x + 0.5, k + 0.5, z + 0.5)) return true;
        return false;
    }

    /** First free block of a column of the world. */
    private static int ground(int x, int z) {
        int y = top(x, z);
        while (cut(x, y - 1, z)) y--;
        return y + SEA;
    }

    private static final Map<Long, Integer> GROUND = new HashMap<>();

    private static int groundY(int x, int z) {
        return GROUND.computeIfAbsent((long) x << 32 | z & 0xffffffffL, k -> ground(x, z));
    }

    public static void main(String[] args) throws Exception {
        all(args[0], 1, 4);
        System.out.println(failed ? "FAILED" : "passed: no tree shuts a way into a cave");
        if (failed) System.exit(1);
    }

    /** What fits into the build ({@link CavesCheck}): every fourth form of tree, a wood in two orders. */
    static int small(String folder) throws Exception {
        all(folder, 4, 2);
        return failed ? 1 : 0;
    }

    private static void all(String folder, int every, int orders) throws Exception {
        GrowthCheck.prepare(folder);
        GrowthCheck.country(2);
        NearChunksCheck.register();
        WorldCaves.set(WorldCaves.WATER);
        CaveWays ways = new CaveWays(List.of(new CaveWays.In(WAY, -Math.sqrt(0.5), -Math.sqrt(0.5))), CaveTreesCheck::top), none = new CaveWays(List.of(), CaveTreesCheck::top);
        WorldGenLevel level = level();
        List<int[]> way = new ArrayList<>();   // {x, z, lowest block for leaves}
        for (int z = -20; z < 40; z++) for (int x = -20; x < 40; x++) if (ways.lowest(x, z) != Integer.MIN_VALUE) way.add(new int[]{x, z, ways.lowest(x, z) + SEA});
        say(way.size() > 40 && way.size() < 120, "a way of " + way.size() + " columns, " + ways.columns() + " where no trunk may stand");
        for (int rule = 1; rule >= 0; rule--) {
            CaveWays.planted = new CaveBook.Ways(rule == 1 ? ways : none, 0, 0);
            int on = 0, beside = 0;
            for (int z = -24; z < 44; z++) for (int x = -24; x < 44; x++) {
                if (CaveWays.bars(x, z, true) != (ways.lowest(x, z) != Integer.MIN_VALUE)) on++;
                if (!CaveWays.bars(x, z, true) && ways.noTrunk(x, z)) beside++;
            }
            say(rule == 1 ? on == 0 && beside > way.size() : on > 0, (rule == 1 ? "" : "planted fault: ") + "bushes stand beside the way in " + beside + " columns, " + on + " columns wrong");
            // one tree of every form at a time: where some stood, and wherever one may stand close by
            int stood = 0, low = 0, trees = 0, shut = 0;
            int number = 0;
            for (TreeForm form : TreeForm.all().values()) {
                if (number++ % every != 0) continue;
                for (int[] at : STOOD) {
                    SET.clear();
                    int x = -4 + at[0], z = -2 + at[1];
                    if (CaveWays.trunk(x, z)) continue;
                    stood++;
                    if (grow(level, form, x, z, 7)) low += low(way);
                    if (!through(way)) shut++;
                }
                for (int i = 0; i < 12; i++) {
                    SET.clear();
                    int x = (int) Math.round(1 + 11 * Math.cos(i * Math.PI / 6)), z = (int) Math.round(3 + 9 * Math.sin(i * Math.PI / 6));
                    if (CaveWays.trunk(x, z) || !grow(level, form, x, z, 11L * i)) continue;
                    trees++;
                    low += low(way);
                    if (!through(way)) shut++;
                }
            }
            String what = stood + " trees where some stood beside the real one, " + trees + " round it, one at a time: " + low + " blocks lower than " + CaveWays.HEAD + " over the way, " + shut + " times nobody gets through";
            say(rule == 1 ? stood == 0 && trees > 5 * TreeForm.all().size() / every && low == 0 && shut == 0 : stood > 0 && low > 100 && shut > 0, (rule == 1 ? "" : "planted fault, trees as they come: ") + what);
            int stems = 0, across = 0;
            for (int i = 0; i < 180; i++) {
                SET.clear();
                int x = (int) Math.round(3 + 9 * Math.cos(i * 0.7)), z = (int) Math.round(5 + 9 * Math.sin(i * 0.7));
                if (LivingTreePlacer.fallen(level, new BlockPos(x, groundY(x, z), z), LivingWood.get("oak"), i * 0.11f, 9 + i % 7, 7f, 0.2f, i % 2 == 0, true, i, CaveTreesCheck::groundY)) stems++;
                if (low(way) > 0) across++;
            }
            say(rule == 1 ? stems > 40 && across == 0 : across > 0, (rule == 1 ? "" : "planted fault: ") + stems + " of 180 dead stems lie beside the way, " + across + " across it");
            // a wood, chunk by chunk, in four orders: as grown, and as the leaves of trees made of blocks
            for (boolean blocks : new boolean[]{false, true}) {
                Map<Long, BlockState> first = null;
                int differ = 0, lows = 0, wood = 0, left = 0;
                for (int order = 0; order < orders; order++) {
                    SET.clear();
                    left = 0;
                    List<int[]> chunks = new ArrayList<>();
                    for (int cz = -2; cz <= 2; cz++) for (int cx = -2; cx <= 2; cx++) chunks.add(new int[]{cx * 16, cz * 16});
                    Collections.shuffle(chunks, new Random(order));
                    for (int[] c : chunks) left += wood(level, c[0], c[1], blocks);
                    lows += low(way);
                    wood = SET.size();
                    // (where two trees meet away from the way they are left as they are: only what is over the way and beside it is looked at)
                    Map<Long, BlockState> now = new HashMap<>();
                    for (int[] w : way) for (int y = groundY(w[0], w[1]); y < w[2]; y++) {
                        BlockState s = SET.get(BlockPos.asLong(w[0], y, w[1]));
                        if (s != null && !s.isAir()) now.put(BlockPos.asLong(w[0], y, w[1]), s);
                    }
                    if (first == null) first = now;
                    else if (!first.equals(now)) differ++;
                }
                say(rule == 1 ? lows == 0 && differ == 0 : lows > 0, (rule == 1 ? "" : "planted fault: ") + "a wood of " + wood + " blocks" + (blocks ? " (trees made of blocks)" : "") + ", " + left
                        + " trees left out, its 25 chunks in " + orders + " orders: " + lows + " blocks too low over the way, " + differ + " orders with another way");
            }
        }
        CaveWays.planted = null;
    }

    /** What is made with the chunk that begins there. @return trees that do not stand because of the way */
    private static int wood(WorldGenLevel level, int cx, int cz, boolean blocks) {
        Random luck = new Random(cx * 7919L + cz * 104729L);
        List<TreeForm> forms = new ArrayList<>(TreeForm.all().values());
        int left = 0;
        for (int i = 0; i < 6; i++) {
            int x = cx + luck.nextInt(16), z = cz + luck.nextInt(16);
            TreeForm form = forms.get(luck.nextInt(forms.size()));
            if (CaveWays.trunk(x, z)) left++;
            else if (!blocks) {
                LivingTreePlacer.Plan plan = plan(form, x, z, i);
                plan.round(cx, cz);
                LivingTreePlacer.place(level, plan, alone(plan));
            } else
                for (int y = 1; y < 8; y++) for (int dz = -5; dz <= 5; dz++) for (int dx = -5; dx <= 5; dx++)
                    if (dx * dx + dz * dz < 26 && groundY(x + dx, z + dz) <= groundY(x, z) + y) SET.putIfAbsent(BlockPos.asLong(x + dx, groundY(x, z) + y, z + dz), Blocks.SPRUCE_LEAVES.defaultBlockState());
        }
        if (blocks) CaveWays.clear(level, cx - 8, cz - 8, cx + 23, cz + 23);
        return left;
    }

    private static LivingTreePlacer.Plan plan(TreeForm form, int x, int z, long seed) {
        LivingTreePlacer.Plan plan = new LivingTreePlacer.Plan();
        plan.form = form;
        plan.seed = seed;
        plan.foot = new BlockPos(x, groundY(x, z), z);
        plan.height = Math.max(3, form.hHi / 2);
        plan.ground = CaveTreesCheck::groundY;
        return plan;
    }

    private static Neighbours alone(LivingTreePlacer.Plan plan) {
        Neighbours none = new Neighbours();
        none.begin(plan.height, Math.max(1f, plan.form.crown(plan.height, plan.form.radiusOpen)));
        return none;
    }

    private static boolean grow(WorldGenLevel level, TreeForm form, int x, int z, long seed) {
        LivingTreePlacer.Plan plan = plan(form, x, z, seed);
        return LivingTreePlacer.place(level, plan, alone(plan));
    }

    private static boolean filled(int x, int y, int z) {
        BlockState s = SET.get(BlockPos.asLong(x, y, z));
        return s != null && !s.isAir();
    }

    /** Blocks of trees that hang or stand too low over the way. */
    private static int low(List<int[]> way) {
        int n = 0;
        for (int[] w : way) for (int y = groundY(w[0], w[1]); y < w[2]; y++) if (filled(w[0], y, w[1])) n++;
        return n;
    }

    /** Whether somebody two blocks high comes along it, a block up or down at a time. */
    private static boolean through(List<int[]> way) {
        Map<Long, Integer> feet = new HashMap<>();
        int[] in = null, out = null;
        for (int[] w : way) {
            int y = groundY(w[0], w[1]);
            if (in == null || w[0] + w[1] > in[0] + in[1]) in = w;
            if (out == null || w[0] + w[1] < out[0] + out[1]) out = w;
            if (!filled(w[0], y, w[1]) && !filled(w[0], y + 1, w[1])) feet.put(BlockPos.asLong(w[0], 0, w[1]), y);
        }
        Set<Long> been = new HashSet<>();
        ArrayDeque<int[]> todo = new ArrayDeque<>();
        for (int[] w : way) if (w[0] + w[1] >= in[0] + in[1] - 2 && feet.containsKey(BlockPos.asLong(w[0], 0, w[1])) && been.add(BlockPos.asLong(w[0], 0, w[1]))) todo.add(w);
        while (!todo.isEmpty()) {
            int[] w = todo.poll();
            if (w[0] + w[1] <= out[0] + out[1] + 2) return true;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                long k = BlockPos.asLong(w[0] + d[0], 0, w[1] + d[1]);
                if (feet.containsKey(k) && Math.abs(feet.get(k) - feet.get(BlockPos.asLong(w[0], 0, w[1]))) <= 1 && been.add(k)) todo.add(new int[]{w[0] + d[0], w[1] + d[1]});
            }
        }
        return false;
    }

    private static WorldGenLevel level() {
        return (WorldGenLevel) Proxy.newProxyInstance(CaveTreesCheck.class.getClassLoader(), new Class<?>[]{WorldGenLevel.class}, (o, m, a) -> switch (m.getName()) {
            case "getBlockState" -> {
                BlockPos p = (BlockPos) a[0];
                BlockState b = SET.get(p.asLong());
                yield b != null ? b : (p.getY() >= groundY(p.getX(), p.getZ()) ? Blocks.AIR : Blocks.GRASS_BLOCK).defaultBlockState();
            }
            case "setBlock" -> {
                SET.put(((BlockPos) a[0]).asLong(), (BlockState) a[1]);
                yield true;
            }
            case "getMinY" -> -2032;
            case "getHeight" -> 4064;
            default -> {
                if (m.isDefault()) yield InvocationHandler.invokeDefault(o, m, a);
                throw new UnsupportedOperationException(m.toString());
            }
        });
    }

    private static void say(boolean ok, String what) {
        System.out.println((ok ? "  ok    " : "  WRONG ") + what);
        failed |= !ok;
    }
}
