package cubicproof.cost;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import cubicproof.Land;
import cubicproof.Proof;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/** The same work in the same ordinary world with the game's packing and with the wide one, in turn: U U W W U U W W U. */
public final class CostRun {
    private static final String[] WHAT = {"a plate's shadow, put and taken 16 times", "150 lamps put and taken 16 times", "light of new land, 289 chunks and more", "300 ways found over hills", "a tick with 100 zombies"};

    static void say(String s) {
        System.out.println("[cost] " + s);
    }

    public void run(ClientGameTestContext ctx) {
        ServerTickEvents.START_SERVER_TICK.register(s -> Meter.begin());
        ServerTickEvents.END_SERVER_TICK.register(s -> Meter.endTick());
        boolean hooks = Boolean.getBoolean("td.cubic");
        String order = hooks ? "UUWWUUWWUUW" : "UUUUUU";
        List<double[]> usual = new ArrayList<>(), wide = new ArrayList<>();
        TestWorldSave save = null;
        for (int i = 0; i < order.length(); i++) {
            boolean w = order.charAt(i) == 'W';
            Meter.wide = w;
            try (TestSingleplayerContext sp = save == null ? Proof.create(ctx, "plain") : save.open()) {
                save = sp.getWorldSave();
                double[] r = once(ctx, sp, i);
                boolean on = sp.getServer().computeOnServer(s -> WidePos.on);
                if (on != w) throw new IllegalStateException("packing is not as wanted");
                if (i > 0) (w ? wide : usual).add(r); // the first only warms up
                StringBuilder b = new StringBuilder((hooks ? w ? "wide " : "usual" : "no hooks") + " round " + i + ":");
                for (double v : r) b.append(String.format("  %.2f", v));
                say(b.toString());
            }
        }
        for (int k = 0; k < WHAT.length; k++) {
            double u = median(usual, k), v = hooks ? median(wide, k) : Double.NaN;
            say(String.format("%s: usual %.2f ms (%.2f to %.2f), wide %.2f ms, %+.1f %%", WHAT[k], u, low(usual, k), high(usual, k), v, 100 * (v / u - 1)));
        }
        say("RESULT done");
    }

    private static double median(List<double[]> l, int k) {
        double[] a = l.stream().mapToDouble(r -> r[k]).sorted().toArray();
        return a.length % 2 == 1 ? a[a.length / 2] : (a[a.length / 2 - 1] + a[a.length / 2]) / 2;
    }

    private static double low(List<double[]> l, int k) {
        return l.stream().mapToDouble(r -> r[k]).min().orElse(0);
    }

    private static double high(List<double[]> l, int k) {
        return l.stream().mapToDouble(r -> r[k]).max().orElse(0);
    }

    private static double[] once(ClientGameTestContext ctx, TestSingleplayerContext sp, int round) {
        double[] r = new double[WHAT.length];
        for (String c : new String[]{"gamerule advance_time false", "gamerule spawn_mobs false", "gamerule random_tick_speed 0", "weather clear 1000000", "time set 18000", "gamemode spectator @a", "kill @e[type=!player]"})
            sp.getServer().runCommand(c);
        sp.getServer().runCommand("tp @a 0.5 40 0.5");
        ctx.waitTicks(40);
        light(ctx, sp);
        long l0 = Meter.LIGHT.get();
        for (int i = 0; i < 16; i++) {
            plate(sp, Blocks.STONE.defaultBlockState());
            light(ctx, sp);
            plate(sp, Blocks.AIR.defaultBlockState());
            light(ctx, sp);
        }
        r[0] = (Meter.LIGHT.get() - l0) / 1e6;
        l0 = Meter.LIGHT.get();
        for (int i = 0; i < 16; i++) {
            lamps(sp, Blocks.GLOWSTONE.defaultBlockState());
            light(ctx, sp);
            lamps(sp, Blocks.AIR.defaultBlockState());
            light(ctx, sp);
        }
        r[1] = (Meter.LIGHT.get() - l0) / 1e6;
        r[3] = ways(sp);
        // zombies after one villager each, in the dark
        sp.getServer().runOnServer(s -> {
            ServerLevel l = s.overworld();
            SplittableRandom q = new SplittableRandom(4);
            for (int i = 0; i < 110; i++) {
                var e = (i < 100 ? EntityTypes.ZOMBIE : EntityTypes.IRON_GOLEM).create(l, EntitySpawnReason.COMMAND);
                int x = q.nextInt(-50, 51), z = q.nextInt(-50, 51);
                e.snapTo(x + 0.5, Land.floor(x, z, Land.SEA), z + 0.5);
                e.setInvulnerable(true);
                l.addFreshEntity(e);
            }
        });
        ctx.waitTicks(60);
        long t0 = Meter.TICK.get(), n0 = Meter.TICKS.get();
        ctx.waitTicks(400);
        r[4] = (Meter.TICK.get() - t0) / 1e6 / (Meter.TICKS.get() - n0);
        sp.getServer().runCommand("kill @e[type=!player]");
        // land nobody has seen
        l0 = Meter.LIGHT.get();
        sp.getServer().runCommand("tp @a " + (3_000 + 1_024 * round) + " 60 " + 4_096);
        ctx.waitTicks(60);
        ctx.waitFor(mc -> mc.level.getChunkSource().hasChunk(mc.player.chunkPosition().x() + 4, mc.player.chunkPosition().z() + 4) && mc.level.getChunkSource().hasChunk(mc.player.chunkPosition().x() - 4, mc.player.chunkPosition().z() - 4), 4000);
        light(ctx, sp);
        ctx.waitTicks(100);
        light(ctx, sp);
        r[2] = (Meter.LIGHT.get() - l0) / 1e6;
        return r;
    }

    private static void light(ClientGameTestContext ctx, TestSingleplayerContext sp) {
        for (int i = 0, calm = 0; i < 1200 && calm < 3; i++) {
            ctx.waitTicks(1);
            calm = sp.getServer().computeOnServer(s -> s.overworld().getChunkSource().getLightEngine().hasLightWork()) ? 0 : calm + 1;
        }
    }

    private static void plate(TestSingleplayerContext sp, BlockState b) {
        sp.getServer().runOnServer(s -> {
            for (int x = -24; x < 24; x++) for (int z = -24; z < 24; z++) s.overworld().setBlock(new BlockPos(x, 60, z), b, 2 | 16);
        });
    }

    private static void lamps(TestSingleplayerContext sp, BlockState b) {
        sp.getServer().runOnServer(s -> {
            SplittableRandom q = new SplittableRandom(8);
            for (int i = 0; i < 150; i++) {
                int x = q.nextInt(-40, 41), z = q.nextInt(-40, 41);
                s.overworld().setBlock(new BlockPos(x, Land.floor(x, z, Land.SEA) + 1 + q.nextInt(8), z), b, 2 | 16);
            }
        });
    }

    /** The same 300 ways each time; the server's thread alone. */
    private static double ways(TestSingleplayerContext sp) {
        return sp.getServer().computeOnServer(s -> {
            ServerLevel l = s.overworld();
            var e = EntityTypes.ZOMBIE.create(l, EntitySpawnReason.COMMAND);
            SplittableRandom q = new SplittableRandom(6);
            long t0 = 0;
            int found = 0;
            for (int i = 0; i < 360; i++) {
                if (i == 60) t0 = Meter.CPU.getCurrentThreadCpuTime();
                int x = q.nextInt(-40, 41), z = q.nextInt(-40, 41), a = q.nextInt(-20, 21), b = q.nextInt(-20, 21);
                e.snapTo(x + 0.5, Land.floor(x, z, Land.SEA), z + 0.5);
                e.setOnGround(true);
                var p = e.getNavigation().createPath(new BlockPos(x + a, Land.floor(x + a, z + b, Land.SEA), z + b), 0);
                if (p != null && p.canReach()) found++;
            }
            double ms = (Meter.CPU.getCurrentThreadCpuTime() - t0) / 1e6;
            if (found < 100) say("only " + found + " of 360 ways found");
            return ms;
        });
    }
}
