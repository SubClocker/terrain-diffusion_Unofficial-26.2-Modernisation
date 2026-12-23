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
 * tunnel at 20 blocks a second. Written down: the longest stop of the window and the longest tick, and what the window did in stops.
 */
final class Feel {
    private static final Map<String, Map<String, double[]>> ALL = new LinkedHashMap<>();
    private static final int TIMES = 3;

    static void run(ClientGameTestContext ctx) {
        Worlds.clocks(ctx);
        for (int round = 0; round < 2; round++) for (String kind : new String[]{"plain", "metre"}) {
            try (TestSingleplayerContext sp = Proof.create(ctx, kind)) {
                Worlds.quiet(sp);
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
        Proof.say("RESULT feel: done");
    }

    private interface Act {
        void at(ServerLevel level, int tick);
    }

    private static void one(ClientGameTestContext ctx, TestSingleplayerContext sp, String kind, int n, String what, int ticks, Act act) {
        Worlds.clock();
        for (int t = 0; t < ticks; t++) {
            int now = t;
            sp.getServer().runOnServer(s -> act.at(s.overworld(), now));
            ctx.waitTicks(1);
        }
        Worlds.light(ctx, sp);
        double[] v = ALL.computeIfAbsent(what, q -> new TreeMap<>()).computeIfAbsent(kind, q -> new double[4 * TIMES]);
        v[2 * n] = Worlds.longestStill / 1e9;
        v[2 * n + 1] = Worlds.longestTick / 1e9;
        Proof.say(kind + " " + n + " " + what + ": " + Worlds.clocks());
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
