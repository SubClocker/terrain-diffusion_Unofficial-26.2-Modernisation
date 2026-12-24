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
import net.minecraft.world.level.chunk.LevelChunk;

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
    /** Of the tick that is running: what the rock costs the server's thread, and what this test's own looking costs; and the most that rock ever took of one tick. */
    private static long rockNanos, lookNanos, mostRock;
    private static String mostRockIn = "";

    private static void rock(Runnable r) {
        long t = System.nanoTime();
        r.run();
        rockNanos += System.nanoTime() - t;
    }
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
            rock(() -> Rock.server.columnLoaded(chunk, isNew));
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            if (Rock.of(level) != null) rock(() -> Rock.server.columnUnloaded(chunk));
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> Rock.server = null);
        ServerTickEvents.START_SERVER_TICK.register(s -> {
            tickStart = System.nanoTime();
            rockNanos = lookNanos = 0;
        });
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            long t = System.nanoTime() - tickStart;
            if (t > longestTick) {
                longestTick = t;
                longestIn = phase + ", of it " + rockNanos / 1_000_000 + " ms for the rock and " + lookNanos / 1_000_000 + " ms for the test's own looking";
            }
            if (rockNanos > mostRock) {
                mostRock = rockNanos;
                mostRockIn = phase;
            }
        });
        ServerTickEvents.START_LEVEL_TICK.register(l -> {
            Rock r = Rock.of(l);
            if (r == null) return;
            rock(r::tick);
            if (l.players().isEmpty()) return;
            ServerPlayer p = l.players().getFirst();
            if (digging) for (; digY >= FLOOR && digY > p.getBlockY() - 12; digY--)
                for (int k = 0; k < 9; k++) l.setBlock(new BlockPos(k % 3, digY, k / 3), Blocks.AIR.defaultBlockState(), 2);
            if (falling && !p.onGround()) {
                fallTicks++;
                if (!l.noCollision(p)) fallBlocked++;
                if (l.getChunkSource().getChunkNow(p.chunkPosition().x(), p.chunkPosition().z()) == null) fallNoColumn++;
            }
            if (l.getGameTime() % 20 == 0 && r.faults.isEmpty()) {
                long t = System.nanoTime();
                r.check(phase);
                lookNanos += System.nanoTime() - t;
            }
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

    private static final String[] START = {"gamerule advance_time false", "gamerule spawn_mobs false", "gamerule random_tick_speed 0", "gamerule fall_damage false", "weather clear 1000000", "time set 6000", "gamemode spectator @a",
            "effect give @a minecraft:night_vision infinite 0 true", "tp @a 3000.5 8 3000.5 0 0"};

    public void run(ClientGameTestContext ctx) {
        register();
        if (Boolean.getBoolean("td.g")) { // only the question what stays in memory
            small(ctx);
            return;
        }
        if (Pauses.ON) {
            Pauses.register();
            try (TestSingleplayerContext sp = Proof.create(ctx, "metre")) {
                for (String c : START) sp.getServer().runCommand(c);
                Pauses.run(ctx, sp.getServer(), this);
            }
            say(bad == 0 ? "RESULT pass" : "RESULT " + bad + " failed");
            return;
        }
        TestWorldSave save;
        Map<Long, Integer> before;
        try (TestSingleplayerContext sp = Proof.create(ctx, "metre")) {
            save = sp.getWorldSave();
            TestServerContext server = sp.getServer();
            for (String c : START) server.runCommand(c);
            rest(ctx, server, "far away, before");
            int[] held = settle(ctx, server, null);
            owners(ctx, server); // what looking at private fields sets up in Java must be there before anything is measured
            table(ctx);
            entries(ctx, 0); // and each new way of counting is tried once at the start, so that a slip in it shows at once and not after half an hour
            fly(ctx, server, "standing still, a first try", 0, 0, 0, 40);
            long[] three = new long[3]; // the same state three times: how far the measurement itself can be trusted
            for (int i = 0; i < 3; i++) {
                ctx.waitTicks(40);
                three[i] = memory(server);
            }
            java.util.Arrays.sort(three);
            long memory = three[1];
            must(three[2] - three[0] <= 10, (three[2] - three[0] <= 10 ? "" : "g: NOT DECIDED, ") + "the same state measured three times: " + java.util.Arrays.toString(three) + " MB, 10 MB apart at most; " + place(server));
            int interest = server.computeOnServer(RockRun::interest);
            Map<String, long[]> then = big(classes());
            String owners = owners(ctx, server);
            int n0 = server.computeOnServer(s -> Rock.server.count()[0] - Rock.ALWAYS * Rock.server.columns.size());

            if (!rounds(ctx, server, held)) { // the rest would only cost the others their turn
                say("RESULT " + bad + " failed, ended after the first check");
                return;
            }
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
            server.runCommand("tp @a 1500.5 8 -1500.5 0 0");
            rest(ctx, server, "above land");
            fly(ctx, server, "standing still", 0, 0, 0, 200);
            fly(ctx, server, "walking pace, 4.3 m/s", 0.216, 0, 0, 200);
            fly(ctx, server, "flying, 10.9 m/s", 0.546, 0, 0, 200);
            fly(ctx, server, "flying fast, 21.8 m/s", 1.09, 0, 0, 200);
            jumps(ctx, server, 3, 0);

            // a place where nobody has been, like the first one: around a place he comes back to, the game holds more finished columns, up to 11 away
            server.runCommand("tp @a -2999.5 8 3000.5 0 0");
            rest(ctx, server, "far away, after");
            int[] now = settle(ctx, server, held);
            must(now[0] == held[0] && now[1] <= held[1], "g: columns held " + held[0] + " before, " + now[0] + " after; with the half-made ones around them " + held[1] + " and " + now[1]);
            int[] kind = server.computeOnServer(RockRun::kind);
            must(kind[1] == 0 && kind[3] == 0, "g: the place after, " + place(server));
            int[] n1 = server.computeOnServer(s -> new int[]{Rock.server.count()[0] - Rock.ALWAYS * Rock.server.columns.size(), Rock.server.count()[1]});
            must(n1[0] == n0 && n1[1] == 0, "g: sections made there because the player is near " + n0 + " before, " + n1[0] + " after; kept ones still there " + n1[1]);
            long m = memory(server);
            must(m < memory * 1.05, "g: memory " + memory + " MB before, " + m + " MB after; entries for points of interest " + interest + " before, " + server.computeOnServer(RockRun::interest) + " after, columns seen " + server.computeOnServer(s -> Rock.server.loaded) + "; grown most: " + grown(then, big(classes())) + "; long arrays before: " + owners + "; after: " + owners(ctx, server));
            twice(ctx, server);
            searches(server);
            server.runCommand("tp @a 3000.5 8 3000.5 0 0");
            rest(ctx, server, "where the lectern will stand");
            for (String b : new String[]{"3003 60 3003 minecraft:lectern", "3035 60 3003 minecraft:bell", "3003 92 3010 minecraft:red_bed[part=head]"}) {
                String[] w = b.split(" ");
                server.runCommand("setblock " + w[0] + " " + (Integer.parseInt(w[1]) - 1) + " " + w[2] + " minecraft:stone");
                server.runCommand("setblock " + b);
            }
            ctx.waitTicks(5);
            places(server, "in the first world");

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
            places(server, "after loading");
            Map<Long, Integer> after = server.computeOnServer(s -> kept());
            int lost = 0;
            for (var e : before.entrySet()) if (!e.getValue().equals(after.get(e.getKey()))) lost++;
            must(lost == 0 && after.size() == before.size(), "d: kept sections around the shaft " + before.size() + " before saving, " + after.size() + " after loading, " + lost + " differ");
            doors(server, "loading", false);
            fall(ctx, server);
            finish(server, "loaded world");
            columns(ctx, server);
        }
        RockClient.forget();
        ordinary(ctx);
        say(bad == 0 ? "RESULT pass" : "RESULT " + bad + " failed");
    }

    /** What the rock costs the game's own columns: the same flight through new land inside the rock, with rock made beside it and without, in turn. */
    private void columns(ClientGameTestContext ctx, TestServerContext server) {
        server.runCommand("gamemode spectator @a");
        double[][] all = new double[2][3];
        for (int k = 0; k < 6; k++) {
            boolean off = k % 2 == 1;
            server.runCommand("tp @a " + (20_000 + 6_000 * k) + ".5 -300 6000.5 -90 0");
            rest(ctx, server, "before a flight");
            ctx.waitTicks(40);
            int looked = server.computeOnServer(s -> Rock.server.looked);
            ctx.waitTicks(20);
            int still = server.computeOnServer(s -> Rock.server.looked) - looked;
            must(still == 0, "standing still, looked for missing rock in " + still + " of 20 ticks");
            Rock.off = off;
            int n = server.computeOnServer(s -> Rock.server.loaded), made = (int) Stone.COUNT.get();
            long t = System.nanoTime();
            fly(ctx, server, "35 m/s through rock and new land, " + (off ? "no rock made" : "rock made"), 1.75, 0, 0, 200);
            double secs = (System.nanoTime() - t) / 1e9;
            int got = server.computeOnServer(s -> Rock.server.loaded) - n;
            if (!off) must(server.computeOnServer(s -> Rock.server.closest) >= 12, "at 35 m/s rock is never missing within 12 m");
            all[off ? 1 : 0][k / 2] = got / secs;
            say(String.format("%d columns in %.1f s, %.2f a second, %.2f a tick; rock made besides: %d; %s", got, secs, got / secs, got / 200.0, (int) Stone.COUNT.get() - made, cubicproof.Arrived.load()));
            Rock.off = false;
        }
        for (double[] v : all) java.util.Arrays.sort(v);
        say(String.format("columns a second, three flights each: with rock %.2f %.2f %.2f, without %.2f %.2f %.2f", all[0][0], all[0][1], all[0][2], all[1][0], all[1][1], all[1][2]));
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
        server.runOnServer(s -> {
            Rock.server.closest = Rock.NEAR * 16;
            Rock.server.closestColumn = 999;
        });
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
        must(Math.abs(p[1] - FLOOR) < 0.01 && Math.abs(w[1] - FLOOR) < 0.01 && p[0] > 0 && p[0] < 3 && p[2] > 0 && p[2] < 3, String.format("f: after a fall of %d ticks and %.0f s, %.1f ticks a second, at most %.1f m/s, the server has the player at %.2f %.2f %.2f, the window at %.2f %.2f %.2f",
                n, (System.nanoTime() - t0) / 1e9, n / ((System.nanoTime() - t0) / 1e9), -fastest * 20, p[0], p[1], p[2], w[0], w[1], w[2]));
        must(fallBlocked == 0 && fallNoColumn == 0 && windowBlocked == 0 && windowNoColumn == 0, "f: in a block " + fallBlocked + " of " + fallTicks + " ticks on the server, " + windowBlocked + " of " + windowTicks + " in the window; without a column " + fallNoColumn + " and " + windowNoColumn);
        int[] b = server.computeOnServer(s -> new int[]{(int) Stone.COUNT.get(), total(Rock.server)});
        must(b[1] == a[1], "f: made on the server's thread during the fall " + (b[1] - a[1]) + ", in the background " + (b[0] - a[0] - b[1] + a[1]) + "; " + near(server));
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
        server.runOnServer(s -> {
            Rock.server.closest = Rock.NEAR * 16;
            Rock.server.closestColumn = 999;
        });
        flying = true;
        GraphCount.reset();
        long t0 = System.nanoTime();
        ctx.waitTicks(ticks);
        double seconds = (System.nanoTime() - t0) / 1e9;
        flying = false;
        long copies = GraphCount.copies;
        String graph = String.format("%d full updates of what is visible, %.1f in a second at %d pictures a second; copying the empty sections took %.2f ms each, %.2f at most",
                copies, copies / seconds, ctx.computeOnClient(mc -> mc.getFps()), copies == 0 ? 0 : GraphCount.nanos / 1e6 / copies, GraphCount.longest / 1e6);
        ctx.runOnClient(mc -> mc.player.setDeltaMovement(0, 0, 0));
        String at = server.computeOnServer(s -> s.overworld().players().getFirst().blockPosition().toShortString());
        say(String.format("%s: now at %s, %.0f s for %d ticks, %.1f a second; %s", what, at, seconds, ticks, ticks / seconds, near(server) + "; " + graph));
    }

    private static String near(TestServerContext server) {
        return server.computeOnServer(s -> "rock not yet made came no nearer than " + Rock.server.closest + " m" + (Rock.server.closest < Rock.NEAR * 16 ? " (in a column that had been there for " + Rock.server.closestAge + " ticks)" : "")
                + ", a column that the game had not yet loaded no nearer than " + (Rock.server.closestColumn == 999 ? "80" : Rock.server.closestColumn) + " m");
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
    void failed() {
        bad++;
    }

    void rest(ClientGameTestContext ctx, TestServerContext server, String name) {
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
        int wait = 0, both, late = 0, first = 0;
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
            if (both < 81 && late < 1200) { // the window waits for the game's own sending: no word on the rock
                ctx.waitTicks(1);
                late++;
                continue;
            }
            if (a.equals(b) || wait >= 200) break;
            if (wait == 0) {
                for (var e : a.entrySet()) if (!e.getValue().equals(b.get(e.getKey()))) first++;
                for (Long k : b.keySet()) if (!a.containsKey(k)) first++;
            }
            ctx.waitTicks(1);
            wait++;
        }
        int diff = 0;
        for (var e : a.entrySet()) if (!e.getValue().equals(b.get(e.getKey()))) diff++;
        for (Long k : b.keySet()) if (!a.containsKey(k)) diff++;
        String at = server.computeOnServer(s -> s.overworld().players().getFirst().blockPosition().toShortString() + ", " + Rock.server.columns.size() + " columns, sections made " + Rock.server.count()[0]
                + ", of them kept " + Rock.server.count()[1] + ", changed " + Rock.server.count()[2]);
        must(diff == 0 && wait <= 2 && both >= 81, "e: " + name + " at " + at + ": columns after " + columns + " ticks, rock after " + n + " more; compared " + a.size() + " sections of the server with " + b.size() + " of the window in " + both + " columns, " + diff + " differ" + (late > 0 ? "; the window had 81 columns after " + late + " ticks more" : "") + (wait > 0 ? "; at first " + first + " differed, for " + wait + " ticks" : ""));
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
            say("the most that rock took of one tick: " + mostRock / 1_000_000 + " ms, in: " + mostRockIn);
            must(r.faults.isEmpty(), "c, i: " + r.faults.size() + " faults " + r.faults.stream().limit(8).toList());
            say(String.format("one section takes %.2f ms to make (%,d made on all threads)", Stone.NANOS.get() / 1e6 / Stone.COUNT.get(), Stone.COUNT.get()));
            say("opening a world had set size, sea level or rock version to something else, and they were set right again: " + Stone.RESET.get() + " times so far");
            say("in this world: sent " + r.sent + " sections, " + r.bytes / 1024 + " kB; dropped " + r.dropped + ", came too late " + r.late + "; for a column the window did not have " + RockClient.orphans);
            say("the game's own readers of stand-ins:");
            r.readers.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(30).forEach(e -> say("  " + e.getValue() + " " + e.getKey()));
        });
    }

    /** The same stretch of new land twice. What the first flight leaves is what the game keeps for each column it has seen; the second may leave nothing. */
    private void twice(ClientGameTestContext ctx, TestServerContext server) {
        server.runCommand("gamemode spectator @a");
        int[] seen = new int[4], held = new int[4], entries = new int[4];
        long[] mb = new long[4];
        Map<String, long[]> first = null;
        int[] still = null;
        for (int k = 0; k < 4; k++) { // 0 and 1: nothing between them, so that the measurement's own error is known. Measured far from the stretch, always at the same place
            if (k > 1) {
                server.runCommand("tp @a 6000.5 8 -3000.5 -90 0");
                ctx.waitTicks(20);
                fly(ctx, server, "the same stretch, flight " + (k - 1), 1.75, 0, 0, 300);
            }
            server.runCommand("tp @a -2999.5 8 -3000.5 0 0");
            rest(ctx, server, "far from the stretch");
            int[] now = settle(ctx, server, still);
            if (still == null) still = now;
            seen[k] = server.computeOnServer(s -> Rock.server.loaded);
            held[k] = now[0];
            entries[k] = server.computeOnServer(RockRun::interest);
            mb[k] = memory(server);
            if (k == 2) first = big(classes());
        }
        long error = Math.abs(mb[1] - mb[0]);
        say("the same stretch: memory " + mb[0] + " and again " + mb[1] + " MB, after the first flight " + mb[2] + ", after the second " + mb[3] + "; columns loaded besides " + (seen[2] - seen[1]) + " and " + (seen[3] - seen[2]) + "; held "
                + java.util.Arrays.toString(held) + "; entries for points of interest " + java.util.Arrays.toString(entries));
        must(held[3] == held[2] && entries[3] == entries[2] && mb[3] - mb[2] <= 5 + error, "g: the second flight over the same stretch left " + (entries[3] - entries[2]) + " entries and " + (mb[3] - mb[2]) + " MB (at most 5 and the measurement's own " + error
                + "); grown most: " + grown(first, big(classes())));
    }

    /** What kind of land is held: columns made new, columns read from the disk, sections of rock made, sections of rock kept because of a change. */
    private static int[] kind(net.minecraft.server.MinecraftServer s) {
        int fresh = (int) Rock.server.columns.values().stream().filter(c -> c.isNew).count();
        return new int[]{fresh, Rock.server.columns.size() - fresh, Rock.server.count()[0], Rock.server.count()[1]};
    }

    private static String place(TestServerContext server) {
        int[] k = server.computeOnServer(RockRun::kind);
        return "land held: " + k[0] + " columns where nobody had been, " + k[1] + " from the disk, " + k[2] + " sections of rock made, " + k[3] + " kept because of a change";
    }

    /** The same questions with the short way and with the game's own: the same answers in the same order. 300 places on a coarse grid, so that many are equally near. */
    private void searches(TestServerContext server) {
        long[] sum = new long[7];
        for (int go = 0; go < 20; go++) { // in goes, so that the server never stands still for long
            int g = go;
            long[] n = server.computeOnServer(s -> ask(s, g));
            for (int i = 0; i < n.length; i++) sum[i] += n[i];
        }
        say(String.format("%d questions, 8 searches each: %.0f us for one question the short way, %.0f us as the game does it", sum[0], sum[5] / 1e3 / sum[0], sum[6] / 1e3 / sum[0]));
        must(sum[1] == 0 && sum[2] > sum[0] / 2 && sum[4] >= 20, "searches of points of interest answered differently, or in another order, than the game's own way: " + sum[1] + " of " + sum[0] + " (" + sum[2] + " with an answer, in " + sum[3]
                + " several equally near; a turned order would give another nearest in " + sum[4] + ")");
    }

    /** Twenty questions: asked, answered differently, with an answer, with several equally near, where a turned order gives another nearest, and the time of both ways. */
    private static long[] ask(net.minecraft.server.MinecraftServer s, int go) {
        var p = s.overworld().getPoiManager();
        var any = net.minecraft.world.entity.ai.village.poi.PoiManager.Occupancy.ANY;
        var types = s.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.POINT_OF_INTEREST_TYPE).listElements().toList();
        SplittableRandom r = new SplittableRandom(11);
        Set<BlockPos> places = new java.util.LinkedHashSet<>();
        while (places.size() < 300) places.add(new BlockPos(9_008 + 16 * r.nextInt(-4, 4), 16 * (r.nextInt(8) == 0 ? r.nextInt(-600, 600) : r.nextInt(-4, 4)), 9_008 + 16 * r.nextInt(-4, 4)));
        if (go == 0) for (BlockPos at : places) p.add(at, types.get(r.nextInt(Math.min(6, types.size()))));
        r = new SplittableRandom(100 + go);
        long[] n = new long[7];
        var all = com.github.xandergos.terraindiffusionmc.cubic.HeldSections.ASK_ALL;
        for (int i = 0; i < 20; i++) {
            BlockPos at = new BlockPos(9_008 + 8 * r.nextInt(-8, 8), i % 10 == 0 ? r.nextInt(-10_000, 10_000) : 8 * r.nextInt(-8, 8), 9_008 + 8 * r.nextInt(-8, 8));
            int far = r.nextInt(8) == 0 ? 128 : r.nextInt(4, 65), k = r.nextInt(9);
            long seed = r.nextLong();
            java.util.function.Predicate<net.minecraft.core.Holder<net.minecraft.world.entity.ai.village.poi.PoiType>> which = h -> k >= 6 || h.equals(types.get(k));
            String[] a = new String[2];
            for (int turn = 0; turn < 2; turn++) {
                int way = turn ^ (i & 1); // 0 the short way, 1 the game's own; each goes first in half of the questions
                all.set(way == 1);
                long t = System.nanoTime();
                a[way] = p.getInRange(which, at, far, any).map(q -> q.getPos().toShortString()).toList() + "|" + p.getInSquare(which, at, far, any).map(q -> q.getPos().toShortString()).toList() + "|"
                        + p.findClosest(which, at, far, any) + p.findClosestWithType(which, at, far, any) + p.find(which, b -> true, at, far, any) + p.getCountInRange(which, at, far, any) + "|"
                        + p.findAllClosestFirstWithType(which, b -> true, at, far, any).map(q -> q.getSecond().toShortString()).toList() + "|"
                        + p.getRandom(which, b -> true, any, at, far, net.minecraft.util.RandomSource.create(seed));
                n[5 + way] += System.nanoTime() - t;
            }
            all.set(false);
            n[0]++;
            if (!a[0].equals(a[1])) n[1]++;
            var got = p.getInRange(which, at, far, any).map(q -> q.getPos()).toList();
            if (got.isEmpty()) continue;
            n[2]++;
            double least = got.stream().mapToDouble(b -> b.distSqr(at)).min().getAsDouble();
            if (got.stream().filter(b -> b.distSqr(at) == least).count() > 1) n[3]++;
            if (!got.reversed().stream().min(java.util.Comparator.comparingDouble(b -> b.distSqr(at))).equals(p.findClosest(which, at, far, any))) n[4]++;
        }
        if (go == 19) for (BlockPos at : places) p.remove(at);
        return n;
    }

    /** A lectern, a bell and a bed are found where they stand, by their kind and by their distance, and nothing 16 blocks above and 5,000 below. */
    private void places(TestServerContext server, String when) {
        String got = server.computeOnServer(s -> {
            var p = s.overworld().getPoiManager();
            var any = net.minecraft.world.entity.ai.village.poi.PoiManager.Occupancy.ANY;
            BlockPos lectern = new BlockPos(3_003, 60, 3_003), bell = new BlockPos(3_035, 60, 3_003), bed = new BlockPos(3_003, 92, 3_010);
            var text = new StringBuilder();
            for (BlockPos at : new BlockPos[]{lectern, bell, bed, lectern.above(16), lectern.below(5_000)}) text.append(p.getType(at).flatMap(h -> h.unwrapKey()).map(k -> k.identifier().getPath()).orElse("nothing")).append(' ');
            for (int far : new int[]{10, 32, 33}) text.append(p.getCountInRange(h -> true, lectern, far, any)).append(' ');
            text.append(p.findClosest(h -> h.is(net.minecraft.world.entity.ai.village.poi.PoiTypes.MEETING), lectern, 48, any).filter(bell::equals).isPresent()).append(' ');
            text.append(p.findClosest(h -> h.is(net.minecraft.world.entity.ai.village.poi.PoiTypes.HOME), lectern, 48, any).filter(bed::equals).isPresent()).append(' ');
            text.append(p.findClosest(h -> true, bed.below(3), 48, any).filter(bed::equals).isPresent()).append(' ');
            text.append(p.findClosest(h -> true, bell.above(2), 48, any).filter(bell::equals).isPresent()).append(' ');
            text.append(p.findClosest(h -> true, lectern.below(5_000), 48, any).isPresent());
            long t = System.nanoTime();
            for (int i = 0; i < 50; i++) p.getCountInRange(h -> true, lectern, 48, any);
            say(String.format("one search 48 blocks around, as a villager does it: %.0f us", (System.nanoTime() - t) / 50e3));
            return text.toString();
        });
        String want = "librarian meeting home nothing nothing 1 2 3 true true true true false";
        must(got.equals(want), "places of interest " + when + ": the kinds of lectern, bell, bed, 16 above, 5,000 below; how many within 10, 32, 33 blocks; nearest bell, bed, anything twice, anything 5,000 below: " + got);
    }

    /** Entries that the game keeps for points of interest in this world. */
    private static int interest(net.minecraft.server.MinecraftServer s) {
        try {
            var f = net.minecraft.world.level.chunk.storage.SectionStorage.class.getDeclaredField("storage");
            f.setAccessible(true);
            return ((Map<?, ?>) f.get(s.overworld().getPoiManager())).size();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What fills the memory: class to number and bytes. */
    private static Map<String, long[]> classes() {
        Map<String, long[]> m = new HashMap<>();
        try {
            String s = (String) java.lang.management.ManagementFactory.getPlatformMBeanServer().invoke(new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram", new Object[]{new String[0]}, new String[]{String[].class.getName()});
            for (String l : s.split("\n")) {
                String[] w = l.trim().split("\\s+");
                if (w.length >= 4 && w[0].endsWith(":") && Character.isDigit(w[1].charAt(0))) m.put(w[3], new long[]{Long.parseLong(w[1]), Long.parseLong(w[2])});
            }
        } catch (javax.management.JMException e) {
            say("no list of classes: " + e);
        }
        return m;
    }

    /** Only what is worth a word: the whole list, 23,000 classes, took 4 MB of what it was to measure. */
    private static Map<String, long[]> big(Map<String, long[]> all) {
        all.values().removeIf(v -> v[1] < 100_000);
        return all;
    }

    /** Where the rounds jump about: not near the shaft, which later parts must find untouched. */
    private static final int ROUNDS = 9_000;

    private void jumps(ClientGameTestContext ctx, TestServerContext server, int seed, int centre) {
        phase = "twenty jumps";
        SplittableRandom r = new SplittableRandom(seed);
        for (int i = 0; i < 20; i++) {
            server.runCommand("tp @a " + (centre + r.nextInt(-300, 300)) + " " + r.nextInt(-10_000, 50) + " " + (centre + r.nextInt(-300, 300)));
            ctx.waitTicks(1 + r.nextInt(12));
        }
        rest(ctx, server, "after twenty jumps");
    }

    /**
     * What stays in memory, asked in rounds: whatever is left behind grows with every round; what the first round only sets up does not. The last round has no jumps, only another new place.
     * Then the same journeys in an ordinary world, for what the window does by itself.
     */
    private void small(ClientGameTestContext ctx) {
        try (TestSingleplayerContext sp = Proof.create(ctx, "metre")) {
            TestServerContext server = sp.getServer();
            for (String c : START) server.runCommand(c);
            rest(ctx, server, "far away, before");
            int[] held = settle(ctx, server, null);
            owners(ctx, server); // what looking at private fields sets up in Java must be there before anything is measured
            table(ctx);
            double[] three = new double[3];
            for (int i = 0; i < 3; i++) {
                ctx.waitTicks(40);
                three[i] = living() / 1e6;
            }
            java.util.Arrays.sort(three);
            must(three[2] - three[0] <= 10, String.format("the same state measured three times: [%.1f, %.1f, %.1f] MB, 10 MB apart at most; ", three[0], three[1], three[2]) + place(server));
            server.runCommand("tp @a 1.5 14 1.5 0 90");
            rest(ctx, server, "above the shaft");
            digY = -1;
            digging = true;
            fly(ctx, server, "digging 300 m at 20 m/s", 0, -1, 0, 314);
            digging = false;
            rounds(ctx, server, held);
            searches(server);
        }
        RockClient.forget();
        ordinary(ctx);
        say(bad == 0 ? "RESULT pass" : "RESULT " + bad + " failed");
    }

    /**
     * Five rounds of twenty jumps, each measured at a new place: whatever is left behind grows with every round. Limits set by the main session before the run: from round 1 to 3 and from 3 to 5 at most 2 MB and at most 10 chunk objects.
     * The window's table of empty sections is counted apart: it doubles when it is full, and may do so in one of the two spans, not in both.
     */
    private boolean rounds(ClientGameTestContext ctx, TestServerContext server, int[] held) {
        int failed = bad;
        double[] mb = new double[6], table = new double[6];
        int[] chunks = new int[6];
        Map<String, long[]> then = big(classes());
        for (int k = 1; k <= 5; k++) {
            jumps(ctx, server, 2 + k, ROUNDS);
            server.runCommand("tp @a " + (-3_000 * k - 6_000) + ".5 8 " + (k % 2 == 0 ? -3_000 : 3_000) + ".5 0 0");
            rest(ctx, server, "a new place");
            int[] now = settle(ctx, server, held);
            mb[k] = living() / 1e6;
            table[k] = table(ctx) / 1e6;
            outside[k] = ctx.computeOnClient(RockRun::window)[1];
            entries(ctx, k);
            Map<String, long[]> all = classes();
            int[] w = ctx.computeOnClient(RockRun::window);
            for (String c : new String[]{"LevelChunk", "ProtoChunk", "ImposterProtoChunk"}) chunks[k] += (int) all.getOrDefault("net.minecraft.world.level.chunk." + c, new long[2])[0];
            chunks[k] -= w[1];
            Map<String, long[]> c = big(all);
            say(String.format("round %d: %.1f MB, of it %.1f in the window's table of empty sections; %d chunk objects without the %d the window holds out of its range; columns held %d, with the half-made ones %d, seen %d, %s; grown most: %s; long arrays: %s",
                    k, mb[k], table[k], chunks[k], w[1], now[0], now[1], server.computeOnServer(s -> Rock.server.loaded), place(server), grown(then, c), owners(ctx, server)));
            then = c;
        }
        double a = mb[3] - mb[1], b = mb[5] - mb[3], ta = table[3] - table[1], tb = table[5] - table[3];
        must(a - ta <= 2 && b - tb <= 2 && !(ta > 0 && tb > 0), String.format("g: from round 1 to 3 %.1f MB more, %.1f of it the table; from 3 to 5 %.1f, %.1f of it the table; 2 MB at most without it, and it grows in one of them at most", a, ta, b, tb));
        if (bad > 0) say("largest arrays: " + server.computeOnServer(s -> BigArrays.find(200_000, s, net.minecraft.client.Minecraft.getInstance(), Rock.server)));
        must(chunks[3] - chunks[1] <= 10 && chunks[5] - chunks[3] <= 10, "g: chunk objects in round 1, 3 and 5: " + chunks[1] + ", " + chunks[3] + ", " + chunks[5] + ", 10 more at most");
        return bad == failed;
    }

    /** Chunks out of the window's range after each round. */
    private final int[] outside = new int[6];

    /** The window's list of empty sections must be exactly the empty sections of the chunks it holds: whatever else is in it was left behind by chunks that are gone. And its table must be as large as the most entries it ever had need, not larger. */
    private void entries(ClientGameTestContext ctx, int round) {
        long[] n = entries(ctx);
        for (int i = 0; i < 3 && n[2] + n[3] > 0; i++) { // changes reach the list with the next picture; what was left behind stays
            ctx.waitTicks(20);
            n = entries(ctx);
        }
        long now = GraphCount.places(n[0]), most = GraphCount.places(GraphCount.most);
        must(n[2] == 0 && n[3] == 0 && n[4] == 1, "g: the window's list of empty sections, round " + round + ": " + n[0] + " entries, " + n[1] + " empty sections in the chunks it holds; left behind " + n[2] + ", missing " + n[3] + " (a planted one is found: " + (n[4] == 1) + ")");
        must(n[5] >= now && n[5] <= most, "g: its table has " + n[5] + " places; its entries now need " + now + ", the most it ever had to hold at once, " + GraphCount.most + ", need " + most);
    }

    private static long[] entries(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> {
            var graph = field(net.minecraft.client.renderer.LevelRenderer.class, "sectionOcclusionGraph", mc.levelRenderer);
            var set = (it.unimi.dsi.fastutil.longs.LongOpenHashSet) field(net.minecraft.client.renderer.SectionOcclusionGraph.class, "emptySections", graph);
            var must = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
            var chunks = (java.util.concurrent.atomic.AtomicReferenceArray<?>) field(null, "chunks", field(net.minecraft.client.multiplayer.ClientChunkCache.class, "storage", mc.level.getChunkSource()));
            for (int i = 0; i < chunks.length(); i++) {
                if (!(chunks.get(i) instanceof LevelChunk c)) continue;
                for (int j = 0; j < c.getSections().length; j++) if (c.getSections()[j].hasOnlyAir()) must.add(net.minecraft.core.SectionPos.asLong(c.getPos().x(), c.getSectionYFromSectionIndex(j), c.getPos().z()));
            }
            var planted = set.clone(); // a wrong entry, to see that the comparison finds one
            planted.add(net.minecraft.core.SectionPos.asLong(1, 1, 1));
            long[] w = differ(set, must), p = differ(planted, must);
            return new long[]{set.size(), must.size(), w[0], w[1], p[0] - w[0], ((long[]) field(it.unimi.dsi.fastutil.longs.LongOpenHashSet.class, "key", set)).length - 1};
        });
    }

    private static long[] differ(it.unimi.dsi.fastutil.longs.LongOpenHashSet a, it.unimi.dsi.fastutil.longs.LongOpenHashSet b) {
        long[] n = new long[2];
        a.forEach((long v) -> { if (!b.contains(v)) n[0]++; });
        b.forEach((long v) -> { if (!a.contains(v)) n[1]++; });
        return n;
    }

    /** Bytes of the window's table of empty sections: 749 entries for each chunk it holds on land at 0, taken out when the chunk goes. */
    private static long table(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> {
            Object graph = field(net.minecraft.client.renderer.LevelRenderer.class, "sectionOcclusionGraph", mc.levelRenderer);
            Object set = field(net.minecraft.client.renderer.SectionOcclusionGraph.class, "emptySections", graph);
            return ((long[]) field(it.unimi.dsi.fastutil.longs.LongOpenHashSet.class, "key", set)).length * 8L;
        });
    }

    /** The journeys of the rounds in an ordinary world: how many chunks the window holds out of its range there. */
    private void ordinary(ClientGameTestContext ctx) {
        phase = "ordinary world";
        double ours = 0, plain = 0;
        try (TestSingleplayerContext sp = Proof.create(ctx, "plain")) {
            TestServerContext server = sp.getServer();
            for (String c : START) server.runCommand(c.startsWith("tp") ? "tp @a 3000.5 100 3000.5 0 0" : c);
            for (int k = 0; k <= 5; k++) {
                if (k > 0) {
                    SplittableRandom r = new SplittableRandom(2 + k);
                    for (int i = 0; i < 20; i++) {
                        server.runCommand("tp @a " + (ROUNDS + r.nextInt(-300, 300)) + " " + (100 + r.nextInt(-10_000, 50) / 100) + " " + (ROUNDS + r.nextInt(-300, 300)));
                        ctx.waitTicks(1 + r.nextInt(12));
                    }
                    here(ctx);
                    server.runCommand("tp @a " + (-3_000 * k - 6_000) + ".5 100 " + (k % 2 == 0 ? -3_000 : 3_000) + ".5 0 0");
                }
                here(ctx);
                int[] w = ctx.computeOnClient(RockRun::window);
                if (k > 0) {
                    ours += outside[k] / 5.0;
                    plain += w[1] / 5.0;
                }
                say("an ordinary world, round " + k + ": the window holds " + w[0] + " chunks within its range and " + w[1] + " out of it; in the metre world " + outside[k] + "; view distance " + ctx.computeOnClient(mc -> mc.options.renderDistance().get()));
            }
        }
        must(plain >= 0.75 * ours, String.format("g: chunks out of the window's range on the same journeys, mean of five rounds: %.1f in an ordinary world, %.1f in the metre world; the game's own habit only from three quarters on", plain, ours));
    }

    private static void here(ClientGameTestContext ctx) {
        ctx.waitTicks(5);
        for (int i = 0; i < 1_200 && ctx.computeOnClient(RockRun::window)[0] < 150; i++) ctx.waitTicks(1);
        ctx.waitTicks(40);
    }

    /** Chunks the window holds within its range and out of it. After a jump the game tells it to drop the old ones, and it does not listen, because they are out of range already; they go when others need their place in the table. */
    private static int[] window(net.minecraft.client.Minecraft mc) {
        int[] n = new int[2];
        Object table = field(net.minecraft.client.multiplayer.ClientChunkCache.class, "storage", mc.level.getChunkSource());
        var chunks = (java.util.concurrent.atomic.AtomicReferenceArray<?>) field(null, "chunks", table);
        for (int i = 0; i < chunks.length(); i++) if (chunks.get(i) != null) n[within(table, (LevelChunk) chunks.get(i)) ? 0 : 1]++;
        return n;
    }

    private static boolean within(Object table, LevelChunk c) {
        int r = (int) field(null, "chunkRadius", table);
        return Math.abs(c.getPos().x() - (int) field(null, "viewCenterX", table)) <= r && Math.abs(c.getPos().z() - (int) field(null, "viewCenterZ", table)) <= r;
    }

    /** Whose the long arrays of the blocks, biomes and height maps are: chunks, their own sections, MB; on the server by the state the chunk has reached, and in the window. */
    private static String owners(ClientGameTestContext ctx, TestServerContext server) {
        Map<String, double[]> m = new java.util.TreeMap<>();
        Set<Object> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        server.runOnServer(s -> {
            for (ServerLevel l : s.getAllLevels()) {
                for (String name : new String[]{"updatingChunkMap", "pendingUnloads"}) for (Object h : ((Map<?, ?>) field(net.minecraft.server.level.ChunkMap.class, name, l.getChunkSource().chunkMap)).values()) {
                    var c = ((net.minecraft.server.level.GenerationChunkHolder) h).getLatestChunk();
                    String state = l == s.overworld() ? "" : l.dimension().identifier().getPath() + " ";
                    count(m, state + (c == null ? "no chunk" : c.getPersistedStatus().getName()) + (name.startsWith("p") ? " leaving" : ""), c, seen);
                    if (c instanceof net.minecraft.world.level.chunk.ImposterProtoChunk i) count(m, state + "full, wrapped", i.getWrapped(), seen);
                }
            }
        });
        ctx.runOnClient(mc -> {
            Object table = field(net.minecraft.client.multiplayer.ClientChunkCache.class, "storage", mc.level.getChunkSource());
            var chunks = (java.util.concurrent.atomic.AtomicReferenceArray<?>) field(null, "chunks", table);
            for (int i = 0; i < chunks.length(); i++) if (chunks.get(i) != null) count(m, within(table, (LevelChunk) chunks.get(i)) ? "window" : "window out of range", (LevelChunk) chunks.get(i), seen);
        });
        Map<String, long[]> all = classes();
        StringBuilder b = new StringBuilder();
        double sum = 0;
        for (var e : m.entrySet()) {
            b.append(String.format("%s %.0f chunks, %.0f sections, %.1f MB; ", e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2] / 1e6));
            sum += e.getValue()[2];
        }
        b.append(String.format("of %.1f MB of long arrays in all, %.1f elsewhere; ", all.get("[J")[1] / 1e6, (all.get("[J")[1] - sum) / 1e6));
        for (String c : new String[]{"net.minecraft.world.level.chunk.LevelChunk", "net.minecraft.world.level.chunk.ProtoChunk", "net.minecraft.world.level.chunk.ImposterProtoChunk", "net.minecraft.server.level.ChunkHolder", "[Lnet.minecraft.world.level.chunk.LevelChunkSection;",
                "net.minecraft.world.level.chunk.LevelChunkSection", "net.minecraft.world.level.chunk.DataLayer", "net.minecraft.nbt.CompoundTag", "net.minecraft.util.SimpleBitStorage"}) {
            long[] v = all.get(c);
            b.append(c.replaceAll(".*\\.", "")).append(c.startsWith("[") ? "[] " : " ").append(v == null ? 0 : v[0]).append(", ");
        }
        return b.toString();
    }

    private static void count(Map<String, double[]> m, String owner, net.minecraft.world.level.chunk.ChunkAccess c, Set<Object> seen) {
        double[] v = m.computeIfAbsent(owner, k -> new double[3]);
        v[0]++;
        if (c == null || !seen.add(c)) return;
        for (net.minecraft.world.level.chunk.LevelChunkSection s : c.getSections()) {
            if (s == null || !seen.add(s)) continue;
            v[1]++;
            for (Object p : new Object[]{s.getStates(), s.getBiomes()}) {
                if (!(p instanceof net.minecraft.world.level.chunk.PalettedContainer<?> q)) continue;
                Object bits = field(null, "storage", field(net.minecraft.world.level.chunk.PalettedContainer.class, "data", q));
                if (seen.add(bits)) v[2] += ((net.minecraft.util.BitStorage) bits).getRaw().length * 8 + 16;
            }
        }
        for (var h : c.getHeightmaps()) v[2] += h.getValue().getRawData().length * 8 + 16;
    }

    private static Object field(Class<?> c, String name, Object of) {
        try {
            var f = (c == null ? of.getClass() : c).getDeclaredField(name);
            f.setAccessible(true);
            return f.get(of);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String grown(Map<String, long[]> a, Map<String, long[]> b) {
        long[] none = new long[2];
        return b.entrySet().stream().sorted(java.util.Comparator.comparingLong(e -> a.getOrDefault(e.getKey(), none)[1] - e.getValue()[1])).limit(20).map(e -> {
            long[] o = a.getOrDefault(e.getKey(), none);
            return String.format("%s +%d (%.1f MB)", e.getKey().replaceAll(".*\\.", ""), e.getValue()[0] - o[0], (e.getValue()[1] - o[1]) / 1e6);
        }).collect(java.util.stream.Collectors.joining(", "));
    }

    /**
     * Lets the game drop what nobody needs any more, until no more is held than before, and writes everything down. A server behind its time never drops a column, so it is given the time.
     * Returns the finished columns held and all that are held.
     */
    private static int[] settle(ClientGameTestContext ctx, TestServerContext server, int[] before) {
        int[] now = null;
        int same = 0;
        for (int i = 0; i < 1_200 && same < 40; i++) {
            server.runOnServer(s -> s.overworld().getChunkSource().tick(() -> true, false));
            ctx.waitTicks(1);
            int[] n = server.computeOnServer(s -> new int[]{Rock.server.columns.size(), s.overworld().getChunkSource().getLoadedChunksCount()});
            same = java.util.Arrays.equals(n, now) && (before == null || n[0] <= before[0] && n[1] <= before[1]) ? same + 1 : 0;
            now = n;
        }
        server.runOnServer(s -> {
            s.overworld().save(null, true, false);
            s.overworld().getChunkSource().chunkMap.synchronize(true).join();
        });
        return now;
    }

    /**
     * MB of all living objects, from the list of classes. The collector's own number does not serve: it leaves up to 5 % of dead objects lying and packs fully only every fourth time (MarkSweepDeadRatio),
     * which was 20 MB here; in the list they are fillers.
     */
    private static long memory(TestServerContext server) {
        return living() >> 20;
    }

    private static long living() {
        long n = 0;
        for (var e : classes().entrySet()) if (!e.getKey().contains("vm.Filler")) n += e.getValue()[1];
        return n;
    }
}
