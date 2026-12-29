package cubicproof;

import com.github.xandergos.terraindiffusionmc.worldgen.RiverbedFeature;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.reflect.Method;

/**
 * The damp ground of a metre world's banks, on a straight shore 20 km long: is as much of it damp as in the strip of a world of scale 8, and does it
 * lie in patches of 2 to 6 m? The old way, rolled for each block, has to fail the second question, or the check sees nothing.
 */
final class BankCheck {
    static void main(String[] a) throws Exception {
        BedCheck.open();
        Class<?> climate = Class.forName(RiverbedFeature.class.getName() + "$Climate");
        Method damp = RiverbedFeature.class.getDeclaredMethod("damp", int.class, int.class, float.class, int.class), hash = RiverbedFeature.class.getDeclaredMethod("hash", long.class, int.class, int.class, int.class),
                kind = RiverbedFeature.class.getDeclaredMethod("dampGround", climate, float.class, float.class),
                now = RiverbedFeature.class.getDeclaredMethod("dampKind", climate, int.class, int.class);
        var patch = RiverbedFeature.class.getDeclaredField("PATCH");
        damp.setAccessible(true);
        hash.setAccessible(true);
        kind.setAccessible(true);
        now.setAccessible(true);
        patch.setAccessible(true);
        var noise = (com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite) patch.get(null);
        int long_ = 20_000, wide = 11;
        boolean good = true;
        for (Object cl : climate.getEnumConstants()) {
            for (int way = 0; way < 2; way++) {
                Object[][] on = new Object[wide][long_];
                double should = 0;
                long is = 0;
                for (int d = 1; d <= wide; d++) {
                    should += Math.max(0, 1 - d * 0.8 / wide) * long_;
                    for (int x = 0; x < long_; x++) {
                        boolean yes = way == 0 ? (boolean) damp.invoke(null, x, d, (float) d, 1) : (float) hash.invoke(null, 1L, x, d, 6) < (d <= 4 ? 0.9f : d <= 8 ? 0.6f : 0.3f);
                        if (yes) is++;
                        on[d - 1][x] = yes ? ((BlockState) (way == 0 ? now.invoke(null, cl, x, d) : kind.invoke(null, cl, noise.at(x, d), 0f))).getBlock() : null;
                    }
                }
                long runs = 0, all = 0, alone = 0;
                for (int d = 0; d < wide; d++) {
                    for (int x = 1; x < long_ - 1; x++) {
                        all++;
                        if (on[d][x] != on[d][x - 1]) runs++;
                        if (on[d][x] != on[d][x - 1] && on[d][x] != on[d][x + 1] && (d == 0 || on[d][x] != on[d - 1][x]) && (d == wide - 1 || on[d][x] != on[d + 1][x])) alone++;
                    }
                }
                double run = all / (double) runs, share = is / should, single = 100.0 * alone / all;
                boolean ok = Math.abs(share - 1) < 0.1 && run >= 2 && run <= 6 && single < 2;
                System.out.printf("[bank] %s, %s: damp %.1f %% of the strip (%.2f of what it should be), the same ground for %.1f m on average, %.1f %% of the blocks unlike all four beside them: %s%n", cl,
                        way == 0 ? "in patches" : "rolled for each block", 100.0 * is / (long_ * wide), share, run, single, ok ? "good" : "not good");
                good &= ok == (way == 0);
            }
        }
        System.out.println("[bank] RESULT " + (good ? "pass" : "FAIL"));
    }
}
