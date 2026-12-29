package cubicproof.rock;

import cubicproof.LightCheck;
import net.minecraft.world.level.chunk.LevelChunkSection;
import java.lang.management.ManagementFactory;
import java.util.Arrays;

/** What one section of rock costs in processor time and by the clock, without a game: java -cp ... cubicproof.rock.StoneCost <folder with the model config>. Nothing is fetched. */
public class StoneCost {
    public static void main(String[] a) throws Exception {
        var dir = net.fabricmc.loader.impl.FabricLoaderImpl.class.getDeclaredField("gameDir");
        dir.setAccessible(true);
        dir.set(net.fabricmc.loader.impl.FabricLoaderImpl.INSTANCE, java.nio.file.Path.of(a[0]));
        var ready = Class.forName("com.github.xandergos.terraindiffusionmc.pipeline.ModelAssetManager").getDeclaredField("READY"); // nothing is fetched
        ready.setAccessible(true);
        ((java.util.concurrent.atomic.AtomicBoolean) ready.get(null)).set(true);
        var f = LightCheck.FACTORY;
        LevelChunkSection standIn = new LevelChunkSection(f);
        var b = ManagementFactory.getThreadMXBean();
        for (int round = 0; round < 6; round++) {
            boolean fall = round % 2 == 0;
            int n = 2500;
            double[] cpu = new double[n], wall = new double[n];
            for (int i = 0; i < n; i++) {
                int cx, cy, cz;
                if (fall) { cx = i % 5 - 2; cz = i / 5 % 6 - 3; cy = -5 - i / 30 - round * 100; }
                else { cx = 1000 * round + i / 49; cz = i / 7 % 7; cy = -20 - i % 7; }
                long t = System.nanoTime(), c = b.getCurrentThreadCpuTime();
                Stone.make(f, standIn, cx, cy, cz);
                cpu[i] = (b.getCurrentThreadCpuTime() - c) / 1e6;
                wall[i] = (System.nanoTime() - t) / 1e6;
            }
            double sc = Arrays.stream(cpu).sum(), sw = Arrays.stream(wall).sum();
            Arrays.sort(cpu); Arrays.sort(wall);
            System.out.printf("%s: processor %.3f ms a section (middle %.3f, 95 of 100 under %.3f), clock %.3f (middle %.3f, 95 of 100 under %.3f, most %.1f)%n", fall ? "same columns, going down" : "new columns, 7 sections each",
                sc / n, cpu[n / 2], cpu[n * 95 / 100], sw / n, wall[n / 2], wall[n * 95 / 100], wall[n - 1]);
        }
        System.exit(0);
    }
}
