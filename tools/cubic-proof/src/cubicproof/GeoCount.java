package cubicproof;

import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.world.WorldStrata;
import com.github.xandergos.terraindiffusionmc.worldgen.Geology;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashSet;
import java.util.SplittableRandom;

/** -Dtd.check=geology: how many kinds of block the mod's rock layers and ores give a section, at 1 m and at 3.75 m a block, how long one takes, and that the order of asking does not matter. */
final class GeoCount {
    static void main(String[] a) throws ReflectiveOperationException {
        var scale = java.util.Arrays.stream(WorldScaleManager.class.getDeclaredFields()).filter(f -> f.getType() == int.class && java.lang.reflect.Modifier.isStatic(f.getModifiers()) && !java.lang.reflect.Modifier.isFinal(f.getModifiers())).findFirst().orElseThrow();
        scale.setAccessible(true);
        WorldStrata.set(WorldStrata.FOLDED);
        var make = Geology.Column.class.getDeclaredConstructor(int.class, int.class, float.class, float.class, float.class);
        make.setAccessible(true);
        var sea = Geology.Column.class.getDeclaredField("sea");
        var res = Geology.Column.class.getDeclaredField("res");
        sea.setAccessible(true);
        res.setAccessible(true);
        for (int s : new int[]{30, 8}) {
            scale.setInt(null, s);
            for (String zone : new String[]{"beds and basement, 64 to 1,000 m under a ground of 2,000 m", "the deep crust, more than 63 blocks below the sea"}) {
                SplittableRandom r = new SplittableRandom(4);
                int[] n = new int[6];
                int sections = Integer.getInteger("n", 120), other = 0;
                long time = 0, sum = 0;
                float m = 0;
                for (int q = 0; q < sections; q++) {
                    int x0 = r.nextInt(-9_000_000, 9_000_000) & ~15, z0 = r.nextInt(-4_000_000, 4_000_000) & ~15;
                    long t = System.nanoTime();
                    Geology.Column[] c = new Geology.Column[256];
                    for (int k = 0; k < 256; k++) c[k] = make.newInstance(x0 + (k & 15), z0 + (k >> 4), 2_000f, 1_500f, 0.2f);
                    m = res.getFloat(c[0]);
                    int level = sea.getInt(c[0]), y0 = zone.startsWith("beds") ? level + (int) ((2_000 - r.nextInt(64, 1_000)) / m) : level - r.nextInt(100, 700);
                    BlockState[] b = new BlockState[4096];
                    for (int i = 0; i < 4096; i++) b[i] = c[i & 255].blockAt(y0 + (i >> 8));
                    time += System.nanoTime() - t;
                    HashSet<BlockState> kinds = new HashSet<>(java.util.Arrays.asList(b));
                    int k = kinds.size();
                    sum += k;
                    n[k == 1 ? 0 : k == 2 ? 1 : k <= 4 ? 2 : k <= 8 ? 3 : k <= 16 ? 4 : 5]++;
                    // from the top down and with new columns: the same blocks?
                    if (q % 10 == 0) for (int i = 4095; i >= 0; i -= 7) if (make.newInstance(x0 + (i & 15), z0 + (i >> 4 & 15), 2_000f, 1_500f, 0.2f).blockAt(y0 + (i >> 8)) != b[i]) other++;
                }
                System.out.printf("[geo] %.2f m a block, %s: %d sections, %.1f kinds of block each; one kind %d, two %d, 3 or 4 %d, 5 to 8 %d, 9 to 16 %d, more %d; %.2f ms a section; %d blocks different in another order%n",
                        m, zone, sections, sum / (double) sections, n[0], n[1], n[2], n[3], n[4], n[5], time / 1e6 / sections, other);
            }
        }
    }
}
