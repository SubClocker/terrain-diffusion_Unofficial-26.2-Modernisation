package cubicproof;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * -Dtd.run=feel: what a player notices. The same things in an ordinary world and in the tall one, in turn, several times each in one game:
 * a plate far above (at 8,000 m; at 1,500 m in the ordinary world, near its top), an explosion, a builder's edit of 4,000 blocks, digging a
 * tunnel at 20 blocks a second. Then flights over new land at five speeds: how near a column was still missing, with the ticks a second it was
 * measured at (a slow machine gives each tick more time), and how often the game worked out anew what is visible. Written down: the longest stop of the window and the longest tick, and what the window did in stops.
 */
final class Feel {
    private static final Map<String, Map<String, double[]>> ALL = new LinkedHashMap<>();
    private static final int TIMES = 3;

    static void run(ClientGameTestContext ctx) {
        Worlds.clocks(ctx);
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            if (!flying || mc.player == null || mc.level == null) return;
            mc.player.setDeltaMovement(speed, 0, 0);
            int x = mc.player.getBlockX(), z = mc.player.getBlockZ(), cx = x >> 4, cz = z >> 4;
            for (int i = cx - 4; i <= cx + 4; i++) for (int j = cz - 4; j <= cz + 4; j++)
                if (!Arrived.here(mc, i, j)) nearest = Math.min(nearest, Math.max(Math.max(0, Math.max((i << 4) - x, x - (i << 4) - 15)), Math.max(0, Math.max((j << 4) - z, z - (j << 4) - 15))));
        });
        for (int round = 0; round < 2; round++) for (String kind : new String[]{"plain", "metre"}) {
            try (TestSingleplayerContext sp = Proof.create(ctx, kind)) {
                Worlds.quiet(sp);
                if (round == 0) flights(ctx, sp, kind);
                Worlds.go(ctx, sp, new int[]{0, 0, 0});
                ctx.waitTicks(100);
                boolean tall = kind.equals("metre");
                for (int k = 0; k < TIMES; k++) {
                    int n = round * TIMES + k, x = -40 + 26 * k, y = tall ? 8_000 : 1_500;
                    one(ctx, sp, kind, n, "nothing", 60, (l, t) -> {
                    });
                    one(ctx, sp, kind, n, "plate far above, set", 60, (l, t) -> {
                        if (t == 0) box(l, -24, y, -24, 24, y + 1, 24, Blocks.STONE.defaultBlockState());
                    });
                    one(ctx, sp, kind, n, "plate far above, taken away", 60, (l, t) -> {
                        if (t == 0) box(l, -24, y, -24, 24, y + 1, 24, Blocks.AIR.defaultBlockState());
                    });
                    one(ctx, sp, kind, n, "4,000 blocks built", 60, (l, t) -> {
                        if (t == 0) box(l, x, 30, 20, x + 20, 40, 40, Blocks.STONE.defaultBlockState());
                    });
                    one(ctx, sp, kind, n, "4,000 blocks taken away", 60, (l, t) -> {
                        if (t == 0) box(l, x, 30, 20, x + 20, 40, 40, Blocks.AIR.defaultBlockState());
                    });
                    one(ctx, sp, kind, n, "explosion", 60, (l, t) -> {
                        if (t == 0) l.explode(null, x, l.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, -30) - 1, -30, 8, Level.ExplosionInteraction.BLOCK);
                    });
                    one(ctx, sp, kind, n, "tunnel, 20 blocks a second", 60, (l, t) -> box(l, -30 + t, -30, 4 * n - 14, -29 + t, -27, 4 * n - 11, Blocks.AIR.defaultBlockState()));
                }
            }
        }
        Proof.say("longest stop of the window and longest tick in seconds, middle and highest of " + 2 * TIMES + " times (" + Arrived.load() + ")");
        for (String what : ALL.keySet()) {
            double[] a = ALL.get(what).get("plain"), b = ALL.get(what).get("metre");
            Proof.say(String.format("%-30s window: ordinary %.2f %.2f, tall %.2f %.2f, more by %+.2f %+.2f; tick: ordinary %.2f %.2f, tall %.2f %.2f", what, mid(a, 0), top(a, 0), mid(b, 0), top(b, 0), mid(b, 0) - mid(a, 0), top(b, 0) - top(a, 0),
                    mid(a, 1), top(a, 1), mid(b, 1), top(b, 1)));
        }
        for (int i = 0; i < SPEEDS.length; i++) Proof.say(String.format("%4.1f m/s: full updates of what is visible, ordinary %d, tall %d; nearest missing column, ordinary %s, tall %s", SPEEDS[i] * 20, UPDATES.get("plain")[i], UPDATES.get("metre")[i],
                NEAREST.get("plain")[i], NEAREST.get("metre")[i]));
        Proof.say("RESULT feel: done");
    }

    private static final double[] SPEEDS = {0, 0.216, 0.546, 1.09, 1.75};
    private static final Map<String, long[]> UPDATES = new TreeMap<>();
    private static final Map<String, String[]> NEAREST = new TreeMap<>();
    private static volatile boolean flying;
    private static volatile double speed;
    /** In blocks; 64 and more is not looked at. */
    private static volatile int nearest;

    /** Two hundred ticks each at the same places in both worlds, over land where nobody has been. */
    private static void flights(ClientGameTestContext ctx, TestSingleplayerContext sp, String kind) {
        long[] updates = new long[SPEEDS.length];
        String[] near = new String[SPEEDS.length];
        for (int i = 0; i < SPEEDS.length; i++) {
            Worlds.go(ctx, sp, new int[]{5_000, 20, 3_000 * (i + 1)});
            sp.getServer().runCommand("tp @a 5000.5 40 " + 3_000 * (i + 1) + ".5 -90 0");
            ctx.waitTicks(60);
            speed = SPEEDS[i];
            nearest = 64;
            cubicproof.rock.GraphCount.reset();
            Worlds.clock();
            long t = System.nanoTime();
            flying = true;
            ctx.waitTicks(200);
            flying = false;
            double seconds = (System.nanoTime() - t) / 1e9;
            long n = updates[i] = cubicproof.rock.GraphCount.copies;
            near[i] = (nearest >= 64 ? "none within 64 m" : nearest + " m") + String.format(" at %.1f ticks a second", 200 / seconds);
            ctx.runOnClient(mc -> mc.player.setDeltaMovement(0, 0, 0));
            Proof.say(String.format("%s, flying %.1f m/s for 200 ticks: missing column %s; %d full updates, one in %.1f m, %.2f a second, at 20 ticks a second %.2f; copying the empty sections %.2f ms each, %.2f at most; %d pictures a second; %s", kind, speed * 20, near[i], n,
                    n == 0 ? 0 : speed * 200 / n, n / seconds, n / 10.0, n == 0 ? 0 : cubicproof.rock.GraphCount.nanos / 1e6 / n, cubicproof.rock.GraphCount.longest / 1e6, ctx.computeOnClient(mc -> mc.getFps()), Worlds.clocks()));
        }
        UPDATES.put(kind, updates);
        NEAREST.put(kind, near);
        Worlds.go(ctx, sp, new int[]{0, 0, 0});
    }

    private interface Act {
        void at(ServerLevel level, int tick);
    }

    private static void one(ClientGameTestContext ctx, TestSingleplayerContext sp, String kind, int n, String what, int ticks, Act act) {
        Worlds.clock();
        long t0 = System.nanoTime();
        for (int t = 0; t < ticks; t++) {
            int now = t;
            sp.getServer().runOnServer(s -> act.at(s.overworld(), now));
            ctx.waitTicks(1);
        }
        double rate = ticks / ((System.nanoTime() - t0) / 1e9);
        Worlds.light(ctx, sp);
        double[] v = ALL.computeIfAbsent(what, q -> new TreeMap<>()).computeIfAbsent(kind, q -> new double[4 * TIMES]);
        v[2 * n] = Worlds.longestStill / 1e9;
        v[2 * n + 1] = Worlds.longestTick / 1e9;
        Proof.say(kind + " " + n + " " + what + String.format(", at %.1f ticks a second: ", rate) + Worlds.clocks());
    }

    private static void box(ServerLevel l, int x0, int y0, int z0, int x1, int y1, int z1, BlockState b) {
        for (int x = x0; x < x1; x++) for (int y = y0; y < y1; y++) for (int z = z0; z < z1; z++) l.setBlock(new BlockPos(x, y, z), b, 2 | 16);
    }

    private static double mid(double[] v, int k) {
        double[] s = java.util.stream.IntStream.range(0, v.length / 2).mapToDouble(i -> v[2 * i + k]).sorted().toArray();
        return (s[s.length / 2] + s[(s.length - 1) / 2]) / 2;
    }

    private static double top(double[] v, int k) {
        return java.util.stream.IntStream.range(0, v.length / 2).mapToDouble(i -> v[2 * i + k]).max().orElse(0);
    }
}
