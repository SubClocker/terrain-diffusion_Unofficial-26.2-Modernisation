package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.LightInGoes;
import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.Arrays;
import java.util.SplittableRandom;

/** -Dtd.check=queue: thousands of blocks at once under an open sky of kilometres: the same light whether the list of changes is worked through in one go or in many, and no memory of hundreds of megabytes. */
final class QueueCheck {
    private static int goes;
    private static long longest;

    /** Light in slices of the scene over its whole height after random blocks, a plate over them, and both taken away again. */
    private static int[] story(int high, int blocks, int side, int most, double windowMs) {
        LightInGoes.most = most;
        LightInGoes.always = windowMs > 0;
        LightInGoes.window = (long) (windowMs * 1e6);
        goes = 0;
        longest = 0;
        LightCheck.Scene s = new LightCheck.Scene(true, 0, 0, 0);
        SplittableRandom r = new SplittableRandom(7);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        s.first();
        int[] out = new int[4];
        long[] all = new long[blocks];
        for (int round = 0; round < 4; round++) {
            if (round == 0 || round == 3) for (int i = 0; i < blocks; i++) {
                if (round == 0) all[i] = BlockPos.asLong(r.nextInt(-32, 48), 20 + (int) ((long) (high - 40) * i / blocks), r.nextInt(-32, 48));
                s.set(p.set(all[i]), (round == 3 ? Blocks.AIR : new Block[]{Blocks.STONE, Blocks.GLOWSTONE, Blocks.OAK_LEAVES, Blocks.WATER}[i & 3]).defaultBlockState());
            }
            else for (int dx = 0; dx < side; dx++) for (int dz = 0; dz < side; dz++) s.set(p.set(-32 + dx, high, -32 + dz), (round == 1 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            do {
                long t = System.nanoTime();
                s.light.runLightUpdates();
                longest = Math.max(longest, System.nanoTime() - t);
                goes++;
            } while (s.light.hasLightWork());
            for (int y = -20; y < high + 20; y += Math.max(1, high / 40)) out[round] = 31 * out[round] + Arrays.hashCode(s.picture(8, 8, y, y + 1));
        }
        return out;
    }

    static void main(String[] a) {
        if (Boolean.getBoolean("plate")) plate();
        else if (Boolean.getBoolean("edge")) edge();
        else if (Boolean.getBoolean("small")) small();
        else big();
    }

    /** -Dplate=true: what a plate of 48 x 48 blocks far above costs, put there and taken away: processor time, and sections that hold light. */
    private static void plate() {
        var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
        System.out.println("[light] begins at " + java.time.LocalTime.now());
        for (int[] w : new int[][]{{0, 1_500}, {1, 1_500}, {1, 8_000}}) {
            if (Integer.getInteger("only", w[0] * 10_000 + w[1]) != w[0] * 10_000 + w[1]) continue;
            LightCheck.Scene s = new LightCheck.Scene(w[0] == 1, 0, 0, 0);
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            s.first();
            StringBuilder b = new StringBuilder();
            for (int round = 0; round < Integer.getInteger("rounds", 4); round++) {
                for (int dx = 0; dx < 48; dx++) for (int dz = 0; dz < 48; dz++) s.set(p.set(-16 + dx, w[1], -16 + dz), (round % 2 == 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                long t = cpu.getCurrentThreadCpuTime();
                s.light.runLightUpdates();
                t = cpu.getCurrentThreadCpuTime() - t;
                int n = 0;
                for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = -48; y < 520; y++) if (s.light.getLayerListener(net.minecraft.world.level.LightLayer.SKY).getDataLayerData(net.minecraft.core.SectionPos.of(x, y, z)) != null) n++;
                b.append(String.format("%s %.0f ms, %d sections with sky light; ", round % 2 == 0 ? "put" : "taken away", t / 1e6, n));
            }
            System.out.println("[light] plate at " + w[1] + " m, " + (w[0] == 1 ? "tall" : "the game's own") + ": " + b);
        }
    }

    /** Chunks past the end of the numbers and across it: no light there, but no stop either, and light as usual just inside. */
    private static void edge() {
        int ex = WidePos.NX / 2, ez = WidePos.NZ / 2, bad = 0;
        int[][] at = {{25_000_000, 0}, {-25_000_000, 0}, {0, 15_000_000}, {0, -15_000_000}, {ex, 0}, {-ex, 0}, {0, ez}, {0, -ez}, {ex, ez}, {-ex, -ez}, {ex - 48, ez - 48}, {48 - ex, 48 - ez}};
        int from = Integer.getInteger("from", 0), to = Math.min(at.length, from + 4);
        for (int n = from; n < to; n++) {
            int[] q = at[n];
            String what;
            try {
                LightCheck.Scene s = new LightCheck.Scene(true, q[0], 0, q[1]);
                BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
                s.first();
                for (int i = 0; i < 40; i++) s.set(p.set(q[0] - 20 + i, 20 + i % 5, q[1] + i % 7), (i % 3 == 0 ? Blocks.GLOWSTONE : Blocks.STONE).defaultBlockState());
                s.light.runLightUpdates();
                for (int i = 0; i < 40; i++) s.set(p.set(q[0] - 20 + i, 20 + i % 5, q[1] + i % 7), Blocks.AIR.defaultBlockState());
                s.light.runLightUpdates();
                byte[] b = s.picture(q[0], q[1], -20, 40);
                what = "no crash";
                if (Math.abs(q[0]) == ex - 48) {
                    LightCheck.Scene o = new LightCheck.Scene(true, q[0] & 15, 0, q[1] & 15);
                    o.first();
                    boolean same = Arrays.equals(b, o.picture(q[0] & 15, q[1] & 15, -20, 40));
                    what += same ? ", light as at 0 0" : ", LIGHT OTHER THAN AT 0 0";
                    if (!same) bad++;
                }
            }
            catch (RuntimeException e) {
                bad++;
                what = e + " at " + e.getStackTrace()[0];
            }
            System.out.printf("[light] at %d %d: %s%n", q[0], q[1], what);
        }
        System.out.printf("[light] ends of the world: %d of %d places wrong%n", bad, to - from);
    }

    private static void small() {
        long t = System.nanoTime();
        int[] one = story(200, 150, 40, Integer.MAX_VALUE, 0);
        long t1 = System.nanoTime();
        int wrong = 0;
        System.out.printf("[light] in one go: %d calls, the longest %.1f ms%n", goes, longest / 1e6);
        if (!Boolean.getBoolean("short")) for (int most : new int[]{500, 30_000}) if (!Arrays.equals(one, story(200, 150, 40, most, 0))) wrong++;
        String window = "";
        for (double ms : new double[]{0.001, 2}) {
            int[] w = story(200, 150, 40, Integer.MAX_VALUE, ms);
            if (!Arrays.equals(one, w)) wrong++;
            System.out.printf("[light] %s ms: %s%n", ms, Arrays.toString(w));
            window += String.format("; as the window with %s ms: %d goes, the longest %.1f ms", ms, goes, longest / 1e6);
        }
        System.out.printf("[light] in one go %s; in goes of 500 and 30,000: %d different%s (%.1f s, %.1f s)%n", Arrays.toString(one), wrong, window, (t1 - t) / 1e9, (System.nanoTime() - t1) / 1e9);
    }

    private static void big() {
        int high = Integer.getInteger("high", 3_000), most = Integer.getInteger("most", 4 << 20);
        long t = System.nanoTime();
        double ms = Double.parseDouble(System.getProperty("ms", "0"));
        int[] big = story(high, Integer.getInteger("blocks", high / 12), 80, most, ms);
        System.out.printf("[light] %d blocks up to %d m and a plate of 6,400 over them, put there and taken away: %s, %.1f s, with at most %,d waiting, %s ms a go: %d goes, the longest %.0f ms%n", Integer.getInteger("blocks", high / 12), high, Arrays.toString(big), (System.nanoTime() - t) / 1e9, most, ms, goes, longest / 1e6);
    }
}
