package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.PlanetWrap;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.Random;

/**
 * -Dtd.check=around: the edge of the planet of 1 block = 1 metre. Whoever leaves it is folded back by the rule that the planets of
 * the other scales have ({@link PlanetWrap}); this shows that no place that rule gives, and no chunk around it, is without a number,
 * and how far past the edge anything can get before the rule takes hold.
 */
final class AroundCheck {
    private static final int VIEW = 32 + 8;

    static void main(String[] a) throws ReflectiveOperationException {
        WidePos.on = true;
        WorldPlanet.set(WorldPlanet.V1, ContinentSize.EARTH, 30);
        int half = WorldPlanet.periodBlocks() / 2, zp = WorldPlanet.poleBlocks();
        System.out.printf("[save] planet %d x %d blocks, active %s; numbers reach %d and %d blocks past its edges%n", 2 * half, 2 * zp, WorldPlanet.active(), WidePos.NX / 2 - half, WidePos.NZ / 2 - zp);

        Random r = new Random(5);
        int bad = 0, n = 3_000_000;
        double most = 8 * 30_000_000.0;
        for (int i = 0; i < n; i++) {
            double x = i % 3 == 0 ? (r.nextBoolean() ? 1 : -1) * (half + r.nextGaussian() * 40) : (r.nextDouble() * 2 - 1) * most, z = i % 5 == 0 ? (r.nextBoolean() ? 1 : -1) * (zp + r.nextGaussian() * 40) : (r.nextDouble() * 2 - 1) * most;
            double[] c = WorldPlanet.canonical(x, z);
            if (!numbered(c[0], c[1])) bad++;
        }
        System.out.printf("[save] fold: %d places up to 240 million blocks away, %d of them folded to a place that has no number itself or within %d chunks%n", n, bad, VIEW);

        var u = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        u.setAccessible(true);
        ServerLevel level = (ServerLevel) ((sun.misc.Unsafe) u.get(null)).allocateInstance(ServerLevel.class);
        var dim = Level.class.getDeclaredField("dimension");
        dim.setAccessible(true);
        dim.set(level, Level.OVERWORLD);
        bad = 0;
        int moved = 0;
        for (int i = 0; i < n; i++) { // from anywhere in the Nether, times 8
            BlockPos t = new BlockPos((int) ((r.nextDouble() * 2 - 1) * most), 70, (int) ((r.nextDouble() * 2 - 1) * most));
            if (i % 2 == 0) t = new BlockPos((r.nextBoolean() ? 1 : -1) * (half + r.nextInt(400) - 200), 70, r.nextInt(2 * zp) - zp);
            BlockPos c = PlanetWrap.canonicalPortalTarget(level, t);
            if (!c.equals(t)) moved++;
            if (!numbered(c.getX(), c.getZ()) || PlanetWrap.inMargin(level, c)) bad++;
        }
        System.out.printf("[save] portal: %d targets, %d folded, %d end without a number or past the edge%n", n, moved, bad);

        // a player's root entity: folded after the tick that takes it out, except within 40 ticks and 16 blocks of the last fold
        for (double speed : new double[]{0.13, 0.22, 0.4, 1.7, 3.9, 10, 60, 1_000, 30_000}) {
            double far = 0;
            for (int side = 0; side < 4; side++) for (int k = 0; k < 400; k++) {
                double x = side < 2 ? (side == 0 ? 1 : -1) * (half - r.nextDouble() * 3 * speed) : r.nextDouble() * half, z = side < 2 ? r.nextDouble() * zp : (side == 2 ? 1 : -1) * (zp - r.nextDouble() * 3 * speed), dir = 1;
                long last = -1_000;
                for (long t = 0; t < 200; t++) {
                    if (r.nextInt(12) == 0) dir = -dir; // to and fro over the line
                    double step = speed * dir * (side % 2 == 0 ? 1 : -1);
                    if (side < 2) x += step;
                    else z += step;
                    double over = Math.max(Math.abs(x) - half, Math.abs(z) - zp);
                    far = Math.max(far, over);
                    if (over <= 0 || t - last < 40 && over < 16) continue;
                    double[] c = WorldPlanet.canonical(x, z);
                    x = c[0];
                    z = c[1];
                    if (c[2] != 0) dir = -dir;
                    last = t;
                }
            }
            System.out.printf("[save] at %.2f blocks a tick (%.0f km/h) a player gets at most %.1f blocks past the edge; the first chunk without a number in his view begins %d blocks past it%n", speed, speed * 72, far, WidePos.MARGIN - VIEW * 16);
        }
    }

    private static boolean numbered(double x, double z) {
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) if (WidePos.pack((int) Math.floor(x) + i * VIEW * 16, 0, (int) Math.floor(z) + j * VIEW * 16) == WidePos.NOWHERE) return false;
        return true;
    }
}
