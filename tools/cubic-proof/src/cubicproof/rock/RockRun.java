package cubicproof.rock;

import cubicproof.Proof;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;

/** The second proof: rock that comes and goes; see "12b" of the design for what would make it fail. */
public final class RockRun {
    private static final int FLOOR = -10_000;
    private static volatile double vx, vy, vz;
    private static volatile boolean flying, digging, falling;
    private static int digY;
    private static long tickStart, longestTick;
    private static String longestIn = "";
    private static volatile String phase = "start";
    private static int fallTicks, fallBlocked, fallNoColumn, windowTicks, windowBlocked, windowNoColumn;
    private static double fastest;

    private int slowest, bad;

    static void say(String s) {
        System.out.println("[rock] " + s);
    }

    private static void register() {
        PayloadTypeRegistry.clientboundPlay().register(RockPayload.TYPE, RockPayload.CODEC);
        RockClient.register();
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, isNew) -> {
            if (level.getMinY() > -10_000) return;
            if (Rock.of(level) == null) Rock.server = new Rock(level);
            Rock.server.columnLoaded(chunk);
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            if (Rock.of(level) != null) Rock.server.columnUnloaded(chunk);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> Rock.server = null);
        ServerTickEvents.START_SERVER_TICK.register(s -> tickStart = System.nanoTime());
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            long t = System.nanoTime() - tickStart;
            if (t > longestTick) {
                longestTick = t;
                longestIn = phase;
            }
        });
        ServerTickEvents.START_LEVEL_TICK.register(l -> {
            Rock r = Rock.of(l);
            if (r == null) return;
            r.tick();
            if (l.players().isEmpty()) return;
            ServerPlayer p = l.players().getFirst();
            if (digging) for (; digY >= FLOOR && digY > p.getBlockY() - 12; digY--)
                for (int k = 0; k < 9; k++) l.setBlock(new BlockPos(k % 3, digY, k / 3), Blocks.AIR.defaultBlockState(), 2);
            if (falling && !p.onGround()) {
                fallTicks++;
                if (!l.noCollision(p)) fallBlocked++;
                if (l.getChunkSource().getChunkNow(p.chunkPosition().x(), p.chunkPosition().z()) == null) fallNoColumn++;
            }
            if (l.getGameTime() % 20 == 0 && r.faults.isEmpty()) r.check(phase);
        });
        ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            if (mc.player == null || mc.level == null) return;
            if (flying) mc.player.setDeltaMovement(vx, vy, vz);
            if (falling && !mc.player.onGround()) {
                windowTicks++;
                fastest = Math.min(fastest, mc.player.getDeltaMovement().y);
                if (!mc.level.noCollision(mc.player)) windowBlocked++;
                if (!cubicproof.Arrived.here(mc, mc.player.chunkPosition().x(), mc.player.chunkPosition().z())) windowNoColumn++;
            }
        });
    }

    public void run(ClientGameTestContext ctx) {
        register();
        TestWorldSave save;
        Map<Long, Integer> before;
        try (TestSingleplayerContext sp = Proof.create(ctx, "metre")) {
            save = sp.getWorldSave();
            TestServerContext server = sp.getServer();
            for (String c : new String[]{"gamerule advance_time false", "gamerule spawn_mobs false", "gamerule random_tick_speed 0", "gamerule fall_damage false", "weather clear 1000000", "time set 6000", "gamemode spectator @a",
                    "effect give @a minecraft:night_vision infinite 0 true", "tp @a 3000.5 8 3000.5 0 0"}) server.runCommand(c);
            rest(ctx, server, "far away, before");
            long memory = memory(ctx);
            int n0 = server.computeOnServer(s -> Rock.server.count()[0] - Rock.ALWAYS * Rock.server.columns.size());

            server.runCommand("tp @a 1.5 14 1.5 0 90");
            rest(ctx, server, "above the shaft");
            digY = -1;
            digging = true;
            fly(ctx, server, "digging 300 m at 20 m/s", 0, -1, 0, 314);
            doors(server, "a: while digging at 20 m/s", true);
            fly(ctx, server, "digging on to 5,000 m at 80 m/s", 0, -4, 0, 1175);
            rest(ctx, server, "half way down");
            picture(ctx, server, "rock_shaft_half_way", 180, 60);
            fly(ctx, server, "digging the rest at 80 m/s", 0, -4, 0, 1250);
            server.runCommand("tp @a 1.5 " + (FLOOR + 1) + " 1.5 0 0");
            ctx.waitFor(mc -> digY < FLOOR, 1200);
            digging = false;
            rest(ctx, server, "on the shaft's floor");
            picture(ctx, server, "rock_shaft_floor", 0, 10);
            doors(server, "digging at 80 m/s and standing still", false);

            phase = "changes far from the player";
            server.runOnServer(s -> {
                ServerLevel l = s.overworld();
                long t = System.nanoTime();
                BlockPos p = new BlockPos(40, -3_000, 40);
                l.setBlock(p, Blocks.TNT.defaultBlockState(), 3);
                l.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
                l.explode(null, 40.5, -2_999.5, 40.5, 8, Level.ExplosionInteraction.TNT);
                int holes = 0;
                for (BlockPos q : BlockPos.betweenClosed(p.offset(-12, -12, -12), p.offset(12, 12, 12))) if (l.getBlockState(q).isAir()) holes++;
                must(holes > 20, String.format("an explosion in closed rock 7,000 m above the player: %d blocks gone, %d ms", holes, (System.nanoTime() - t) / 1_000_000));
                t = System.nanoTime();
                for (BlockPos q : BlockPos.betweenClosed(-60, -7_020, -60, -41, -7_001, -41)) l.setBlock(q, Blocks.AIR.defaultBlockState(), 2);
                l.setBlock(new BlockPos(-50, -7_002, -50), Blocks.WATER.defaultBlockState(), 3);
                l.setBlock(new BlockPos(-45, -7_020, -45), Blocks.TORCH.defaultBlockState(), 3);
                say(String.format("a room of 8,000 blocks cleared there: %d ms", (System.nanoTime() - t) / 1_000_000));
                SplittableRandom r = new SplittableRandom(5);
                for (int i = 0; i < 200; i++) l.setBlock(new BlockPos(3 + r.nextInt(3), r.nextInt(FLOOR, -100), r.nextInt(3)), Blocks.GOLD_BLOCK.defaultBlockState(), 2);
            });
            ctx.waitTicks(100);
            doors(server, "changes far from the player", false);
            server.runCommand("tp @a -50.5 -7018 -58.5 0 10");
            rest(ctx, server, "in the cleared room");
            picture(ctx, server, "rock_room", 0, 5);
            int torch = server.computeOnServer(s -> s.overworld().getMaxLocalRawBrightness(new BlockPos(-45, -7_020, -43))), torchW = ctx.computeOnClient(mc -> mc.level.getMaxLocalRawBrightness(new BlockPos(-45, -7_020, -43)));
            must(torch == 12 && torchW == 12, "light two blocks from the torch in the room: server " + torch + ", window " + torchW + " (12 belongs there)");

            fly(ctx, server, "through solid rock at 40 m/s, slanting", 1.6, 1, 0.7, 300);
            rest(ctx, server, "in solid rock");
            fly(ctx, server, "back at 80 m/s", -3.2, -2, -1.4, 150);
            rest(ctx, server, "back again");
            phase = "twenty jumps";
            SplittableRandom r = new SplittableRandom(3);
            for (int i = 0; i < 20; i++) {
                server.runCommand("tp @a " + r.nextInt(-300, 300) + " " + r.nextInt(-10_000, 50) + " " + r.nextInt(-300, 300));
                ctx.waitTicks(1 + r.nextInt(12));
            }
            rest(ctx, server, "after twenty jumps");

            server.runCommand("tp @a 3000.5 8 3000.5 0 0");
            rest(ctx, server, "far away, after");
            for (int i = 0; i < 60 && server.computeOnServer(s -> Rock.server.count()[1]) > 0; i++) ctx.waitTicks(20); // until the columns of the shaft have gone
            int[] n1 = server.computeOnServer(s -> new int[]{Rock.server.count()[0] - Rock.ALWAYS * Rock.server.columns.size(), Rock.server.count()[1]});
            must(n1[0] == n0 && n1[1] == 0, "g: sections made there because the player is near " + n0 + " before, " + n1[0] + " after; kept ones still there " + n1[1]);
            long m = memory(ctx);
            must(m < memory * 1.05, "g: memory " + memory + " MB before, " + m + " MB after");

            fall(ctx, server);
            before = server.computeOnServer(s -> kept());
            finish(server, "first world");
        }
        Rock old = Rock.server;
        must(old == null, "the first world is gone");
        RockClient.forget();
        phase = "loading";
        try (TestSingleplayerContext sp = save.open()) {
            TestServerContext server = sp.getServer();
            rest(ctx, server, "in the loaded world");
            Map<Long, Integer> after = server.computeOnServer(s -> kept());
            int lost = 0;
            for (var e : before.entrySet()) if (!e.getValue().equals(after.get(e.getKey()))) lost++;
            must(lost == 0 && after.size() == before.size(), "d: kept sections around the shaft " + before.size() + " before saving, " + after.size() + " after loading, " + lost + " differ");
            doors(server, "loading", false);
            fall(ctx, server);
            finish(server, "loaded world");
        }
        say(bad == 0 ? "RESULT pass" : "RESULT " + bad + " failed");
    }

    /** From the top of the shaft to its floor, as the game lets one fall. */
    private void fall(ClientGameTestContext ctx, TestServerContext server) {
        server.runCommand("gamemode spectator @a");
        server.runCommand("tp @a 1.5 6 1.5 0 80");
        rest(ctx, server, "above the shaft, before the fall");
        int[] a = server.computeOnServer(s -> new int[]{(int) Stone.COUNT.get(), total(Rock.server)});
        phase = "falling";
        fallTicks = fallBlocked = fallNoColumn = windowTicks = windowBlocked = windowNoColumn = 0;
        fastest = 0;
        falling = true;
        server.runOnServer(s -> Rock.server.closest = Rock.NEAR * 16);
        server.runCommand("gamemode survival @a");
        long t0 = System.nanoTime();
        int n = 0;
        while (n < 8_000 && !(ctx.computeOnClient(mc -> mc.player.onGround()) && n > 40)) {
            ctx.waitTicks(10);
            n += 10;
        }
        falling = false;
        ctx.waitTicks(20);
        double[] p = server.computeOnServer(s -> {
            ServerPlayer q = s.overworld().players().getFirst();
            return new double[]{q.getX(), q.getY(), q.getZ()};
        }), w = ctx.computeOnClient(mc -> new double[]{mc.player.getX(), mc.player.getY(), mc.player.getZ()});
        must(Math.abs(p[1] - FLOOR) < 0.01 && Math.abs(w[1] - FLOOR) < 0.01 && p[0] > 0 && p[0] < 3 && p[2] > 0 && p[2] < 3, String.format("f: after a fall of %d ticks and %.0f s, at most %.1f m/s, the server has the player at %.2f %.2f %.2f, the window at %.2f %.2f %.2f",
                n, (System.nanoTime() - t0) / 1e9, -fastest * 20, p[0], p[1], p[2], w[0], w[1], w[2]));
        must(fallBlocked == 0 && fallNoColumn == 0 && windowBlocked == 0 && windowNoColumn == 0, "f: in a block " + fallBlocked + " of " + fallTicks + " ticks on the server, " + windowBlocked + " of " + windowTicks + " in the window; without a column " + fallNoColumn + " and " + windowNoColumn);
        int[] b = server.computeOnServer(s -> new int[]{(int) Stone.COUNT.get(), total(Rock.server)});
        must(b[1] == a[1], "f: made on the server's thread during the fall " + (b[1] - a[1]) + ", in the background " + (b[0] - a[0] - b[1] + a[1]) + "; rock not yet made came no nearer than " + server.computeOnServer(s -> Rock.server.closest) + " m");
        rest(ctx, server, "after the fall");
    }

    private static int total(Rock r) {
        return r.doors.entrySet().stream().filter(e -> !e.getKey().startsWith("always")).mapToInt(e -> e.getValue()[0]).sum();
    }

    /** The content of all kept sections of the columns next to the shaft. */
    private static Map<Long, Integer> kept() {
        Rock r = Rock.server;
        Map<Long, Integer> m = new HashMap<>();
        for (Rock.Column c : r.columns.values()) {
            if (Math.abs(c.chunk.getPos().x()) > 1 || Math.abs(c.chunk.getPos().z()) > 1) continue;
            Map<Long, Integer> one = new HashMap<>();
            Rock.picture(one, c.chunk.getSections(), c.chunk, r.top);
            one.keySet().removeIf(k -> !c.kept.get(r.level.getSectionIndexFromSectionY(SectionPos.y(k))));
            m.putAll(one);
        }
        return m;
    }

    private void doors(TestServerContext server, String when, boolean none) {
        String s = server.computeOnServer(x -> {
            StringBuilder b = new StringBuilder();
            Rock.server.doors.forEach((k, v) -> b.append(String.format("; %s %,d in %,d ms", k, v[0], v[1] / 1000)));
            return b.toString();
        });
        int n = server.computeOnServer(x -> total(Rock.server));
        if (none) must(n == 0, when + " made on the server's thread: " + n + s);
        else say(when + ", made on the server's thread so far" + s);
    }

    private void must(boolean ok, String what) {
        if (!ok) bad++;
        say((ok ? "ok    " : "FAIL  ") + what);
    }

    private static void fly(ClientGameTestContext ctx, TestServerContext server, String what, double x, double y, double z, int ticks) {
        phase = what;
        vx = x;
        vy = y;
        vz = z;
        server.runOnServer(s -> Rock.server.closest = Rock.NEAR * 16);
        flying = true;
        long t0 = System.nanoTime();
        ctx.waitTicks(ticks);
        flying = false;
        ctx.runOnClient(mc -> mc.player.setDeltaMovement(0, 0, 0));
        String at = server.computeOnServer(s -> s.overworld().players().getFirst().blockPosition().toShortString());
        say(String.format("%s: now at %s, %.0f s for %d ticks; rock not yet made came no nearer than %d m", what, at, (System.nanoTime() - t0) / 1e9, ticks, server.computeOnServer(s -> Rock.server.closest)));
    }

    private static void picture(ClientGameTestContext ctx, TestServerContext server, String name, int yaw, int pitch) {
        ctx.runOnClient(mc -> {
            mc.player.setYRot(yaw);
            mc.player.setXRot(pitch);
            mc.gui.hud.getChat().clearMessages(false);
        });
        Proof.settle(ctx, 200);
        String plain = ctx.takeScreenshot(name).toString();
        ctx.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F3);
        ctx.waitTicks(4);
        say("pictures " + plain + " and " + ctx.takeScreenshot(name + "_f3"));
        ctx.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F3);
    }

    /** Stands still until everything near is there, then compares both sides. */
    private void rest(ClientGameTestContext ctx, TestServerContext server, String name) {
        phase = name;
        ctx.waitTicks(1);
        int columns = 0; // the columns are the game's business: wait for them first
        while (columns < 2400 && !server.computeOnServer(s -> {
            ServerLevel l = s.overworld();
            var c = l.players().getFirst().chunkPosition();
            for (int dx = -5; dx <= 5; dx++) for (int dz = -5; dz <= 5; dz++) if (l.getChunkSource().getChunkNow(c.x() + dx, c.z() + dz) == null) return false;
            return true;
        })) {
            ctx.waitTicks(2);
            columns += 2;
        }
        int n = 0;
        while (n < 400 && !server.computeOnServer(s -> Rock.server.missing().isEmpty())) {
            ctx.waitTicks(1);
            n++;
        }
        slowest = Math.max(slowest, n);
        ctx.waitTicks(20);
        int wait = 0, both;
        Map<Long, Integer> a, b;
        while (true) {
            a = server.computeOnServer(s -> Rock.server.picture());
            b = ctx.computeOnClient(mc -> RockClient.picture());
            // the edge of the view comes and goes with the game's own sending: compare the columns both have
            Set<Long> here = server.computeOnServer(s -> Rock.server.sentColumns()), there = ctx.computeOnClient(mc -> RockClient.columns());
            here.retainAll(there);
            both = here.size();
            a.keySet().removeIf(k -> !here.contains(ChunkPos.pack(SectionPos.x(k), SectionPos.z(k))));
            b.keySet().removeIf(k -> !here.contains(ChunkPos.pack(SectionPos.x(k), SectionPos.z(k))));
            if (a.equals(b) && both >= 81 || wait >= 200) break;
            ctx.waitTicks(10);
            wait += 10;
        }
        int diff = 0;
        for (var e : a.entrySet()) if (!e.getValue().equals(b.get(e.getKey()))) diff++;
        for (Long k : b.keySet()) if (!a.containsKey(k)) diff++;
        String at = server.computeOnServer(s -> s.overworld().players().getFirst().blockPosition().toShortString() + ", " + Rock.server.columns.size() + " columns, sections made " + Rock.server.count()[0]
                + ", of them kept " + Rock.server.count()[1] + ", changed " + Rock.server.count()[2]);
        must(diff == 0 && wait == 0 && both >= 81, "e: " + name + " at " + at + ": columns after " + columns + " ticks, rock after " + n + " more; compared " + a.size() + " sections of the server with " + b.size() + " of the window in " + both + " columns, " + diff + " differ (agreed after " + wait + " ticks more)");
        int[] w = server.computeOnServer(s -> {
            Rock.server.check(name);
            return Rock.server.wrongRock(200, name.hashCode());
        });
        must(w[1] == 0, "d: of " + w[0] + " unchanged sections " + w[1] + " hold something else than belongs there");
    }

    private void finish(TestServerContext server, String which) {
        server.runOnServer(s -> {
            Rock r = Rock.server;
            r.check("end");
            say("---- " + which);
            must(slowest <= 40, "b: longest wait at rest for near rock " + slowest + " ticks");
            must(longestTick < 10_000_000_000L, "a: longest tick " + longestTick / 1_000_000 + " ms, in: " + longestIn);
            must(r.faults.isEmpty(), "c, i: " + r.faults.size() + " faults " + r.faults.stream().limit(8).toList());
            say(String.format("one section takes %.2f ms to make (%,d made on all threads)", Stone.NANOS.get() / 1e6 / Stone.COUNT.get(), Stone.COUNT.get()));
            say("in this world: sent " + r.sent + " sections, " + r.bytes / 1024 + " kB; dropped " + r.dropped + ", came too late " + r.late + "; for a column the window did not have " + RockClient.orphans);
            say("the game's own readers of stand-ins:");
            r.readers.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(30).forEach(e -> say("  " + e.getValue() + " " + e.getKey()));
        });
    }

    private static long memory(ClientGameTestContext ctx) {
        for (int i = 0; i < 3; i++) {
            System.gc();
            ctx.waitTicks(5);
        }
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory() >> 20;
    }
}
