package cubicproof.cubes;

import cubicproof.Proof;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.Blocks;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;

/** The second proof: one player flies through cubes that come and go; see "12b" of the design for what would make it fail. */
public final class CubesRun {
    private static volatile double vx, vy, vz;
    private static long tickStart, longestTick, longestTickCpu, cpuStart;
    private static int playerTicks, playerMissing, clientTicks, clientMissing;
    private static final java.lang.management.ThreadMXBean CPU = java.lang.management.ManagementFactory.getThreadMXBean();

    private int slowest, bad;
    private long memoryBefore;
    private int cubesBefore;
    private final Set<BlockPos> glass = new LinkedHashSet<>();

    static void say(String s) {
        System.out.println("[cubes] " + s);
    }

    private static void register() {
        PayloadTypeRegistry.clientboundPlay().register(CubePayload.TYPE, CubePayload.CODEC);
        CubesClient.register();
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, isNew) -> {
            if (level.getHeight() <= 4064) return;
            if (Cubes.of(level) == null) Cubes.server = new Cubes(level);
            Cubes.server.columnLoaded(chunk);
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            if (Cubes.of(level) != null) Cubes.server.columnUnloaded(chunk);
        });
        ServerChunkEvents.FULL_CHUNK_STATUS_CHANGE.register((level, chunk, old, now) -> {
            if (Cubes.of(level) != null) Cubes.server.columnState();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> Cubes.server = null);
        ServerTickEvents.START_SERVER_TICK.register(s -> {
            tickStart = System.nanoTime();
            cpuStart = CPU.getCurrentThreadCpuTime();
        });
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            longestTick = Math.max(longestTick, System.nanoTime() - tickStart);
            longestTickCpu = Math.max(longestTickCpu, CPU.getCurrentThreadCpuTime() - cpuStart);
        });
        ServerTickEvents.START_LEVEL_TICK.register(l -> {
            if (Cubes.of(l) != null) Cubes.server.tick();
        });
        ServerTickEvents.END_LEVEL_TICK.register(l -> {
            Cubes c = Cubes.of(l);
            if (c == null || l.players().isEmpty()) return;
            playerTicks++;
            if (!c.isLoaded(l.players().getFirst().blockPosition())) playerMissing++;
            if (c.ticks % 20 == 0 && c.faults.size() < 20) c.check("tick " + c.ticks);
        });
        ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            if (mc.player == null || mc.level == null || mc.level.getHeight() <= 4064) return;
            mc.player.setDeltaMovement(vx, vy, vz);
            clientTicks++;
            var c = mc.level.getChunkSource().getChunk(mc.player.chunkPosition().x(), mc.player.chunkPosition().z(), net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false);
            if (c == null || c.getSections()[mc.level.getSectionIndex(mc.player.getBlockY())] instanceof SleepingSection) clientMissing++;
        });
    }

    public void run(ClientGameTestContext ctx) {
        register();
        try (TestSingleplayerContext sp = Proof.create(ctx, "metre")) {
            TestServerContext server = sp.getServer();
            for (String c : new String[]{"gamerule advance_time false", "gamerule spawn_mobs false", "weather clear 1000000", "time set 6000", "gamemode spectator @a", "tp @a 0.5 8 0.5 0 0"}) server.runCommand(c);
            rest(ctx, server, "start");
            busy(ctx, server, "start");
            rest(ctx, server, "start, after the busy minute");
            memoryBefore = memory(ctx);
            cubesBefore = server.computeOnServer(s -> Cubes.server.loaded);
            resetCounts();
            fly(ctx, server, "up 5,000 at 78 m/s", 0, 3.92, 0, 1275);
            rest(ctx, server, "top");
            ctx.waitTicks(40);
            say("picture " + ctx.takeScreenshot("cubes_top"));
            busy(ctx, server, "top");
            fly(ctx, server, "down 10,000 at 160 m/s, slanting", 1.2, -8, 0.7, 1250);
            rest(ctx, server, "bottom");
            busy(ctx, server, "bottom");
            fly(ctx, server, "back up 5,000 at 78 m/s, slanting back", -1.18, 3.92, -0.69, 1275);
            // twenty jumps, each before the last has settled
            SplittableRandom r = new SplittableRandom(3);
            for (int i = 0; i < 20; i++) {
                server.runCommand("tp @a " + r.nextInt(-300, 300) + " " + r.nextInt(-5000, 5000) + " " + r.nextInt(-300, 300));
                ctx.waitTicks(1 + r.nextInt(12));
            }
            rest(ctx, server, "after twenty jumps");
            server.runCommand("tp @a 0.5 8 0.5 0 0");
            rest(ctx, server, "home");
            int lost = server.computeOnServer(s -> {
                int n = 0;
                for (BlockPos p : glass) if (Math.abs(p.getY()) < 200 && !s.overworld().getBlockState(p).is(Blocks.GLASS)) n++;
                return n;
            });
            long near = glass.stream().filter(p -> Math.abs(p.getY()) < 200).count();
            must(lost == 0, near + " changed blocks near home after the flight, " + lost + " lost");
            ctx.waitTicks(200);
            long m = memory(ctx);
            int cubes = server.computeOnServer(s -> Cubes.server.loaded);
            must(cubes == cubesBefore, "g: cubes at home " + cubesBefore + " before, " + cubes + " after");
            must(m < memoryBefore * 1.05, "g: memory " + memoryBefore + " MB before, " + m + " MB after");
            server.runOnServer(s -> {
                Cubes c = Cubes.server;
                c.check("end");
                must(slowest <= 40, "b: longest wait at rest " + slowest + " ticks; longest from asking to standing there " + c.longest + " ticks");
                must(playerMissing == 0, "c: player in a missing cube " + playerMissing + " of " + playerTicks + " ticks on the server, " + clientMissing + " of " + clientTicks + " on the client");
                must(c.faults.isEmpty(), "d: " + c.faults.size() + " faults " + c.faults.stream().limit(8).toList());
                must(c.refused == 0, "f: " + c.refused + " writes into sleeping cubes " + c.writers);
                must(CubesClient.refused == 0 && CubesClient.orphans == 0, "e: on the client " + CubesClient.refused + " writes into sleeping cubes, " + CubesClient.orphans + " cubes without a column, " + CubesClient.unknown + " unknown ones to forget");
                say("a: the thread never waits for a cube, by the way it is built; longest tick " + longestTick / 1_000_000 + " ms on the clock, " + longestTickCpu / 1_000_000 + " ms of work");
                say("most cubes loaded " + c.most + ", asked for at rest " + c.asked() + "; sent " + c.wentSent + " cubes, " + c.bytes / 1024 + " kB; let go before they came " + c.late + ", without column " + c.homeless
                        + "; ticks parked " + c.parkedCount + ", still parked in " + c.parked.size() + " cubes; entity ticks held " + c.frozen + "; changed cubes kept " + c.kept.size());
                say("the game's own readers of sleeping cubes:");
                c.readers.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(40).forEach(e -> say("  " + e.getValue() + " " + e.getKey()));
            });
        }
        say(bad == 0 ? "RESULT pass" : "RESULT " + bad + " failed");
    }

    private void must(boolean ok, String what) {
        if (!ok) bad++;
        say((ok ? "ok    " : "FAIL  ") + what);
    }

    private static void resetCounts() {
        longestTick = longestTickCpu = 0;
        playerTicks = playerMissing = clientTicks = clientMissing = 0;
    }

    private static void fly(ClientGameTestContext ctx, TestServerContext server, String what, double x, double y, double z, int ticks) {
        vx = x;
        vy = y;
        vz = z;
        long t0 = System.nanoTime();
        int missing = playerMissing;
        ctx.waitTicks(ticks);
        vx = vy = vz = 0;
        String at = server.computeOnServer(s -> s.overworld().players().getFirst().blockPosition().toShortString());
        say(String.format("flown %s: now at %s, %.0f s for %d ticks, %d ticks in a missing cube", what, at, (System.nanoTime() - t0) / 1e9, ticks, playerMissing - missing));
    }

    /** Stands still until everything asked for is there, then compares both sides. */
    private void rest(ClientGameTestContext ctx, TestServerContext server, String name) {
        vx = vy = vz = 0;
        ctx.waitTicks(1);
        // the columns are the game's business: wait for them first
        int columns = 0;
        while (columns < 2400 && !server.computeOnServer(s -> {
            ServerLevel l = s.overworld();
            var c = l.players().getFirst().chunkPosition();
            for (int dx = -Cubes.R; dx <= Cubes.R; dx++) for (int dz = -Cubes.R; dz <= Cubes.R; dz++)
                if (dx * dx + dz * dz <= Cubes.R * Cubes.R && l.getChunkSource().getChunkNow(c.x() + dx, c.z() + dz) == null) return false;
            return true;
        })) {
            ctx.waitTicks(2);
            columns += 2;
        }
        int n = 0;
        while (n < 400 && !server.computeOnServer(s -> Cubes.server.loaded == Cubes.server.asked() && Cubes.server.asked() > 0)) {
            ctx.waitTicks(1);
            n++;
        }
        slowest = Math.max(slowest, n);
        ctx.waitTicks(20);
        int wait = 0;
        Map<Long, Integer> a, b;
        while (true) {
            a = server.computeOnServer(s -> Cubes.server.picture());
            b = ctx.computeOnClient(mc -> CubesClient.picture());
            if (a.equals(b) || wait >= 200) break;
            ctx.waitTicks(10);
            wait += 10;
        }
        int diff = 0;
        for (var e : a.entrySet()) if (!e.getValue().equals(b.get(e.getKey()))) diff++;
        for (Long k : b.keySet()) if (!a.containsKey(k)) diff++;
        String at = server.computeOnServer(s -> s.overworld().players().getFirst().blockPosition().toShortString() + ", loaded " + Cubes.server.loaded + " of " + Cubes.server.asked() + " in " + Cubes.server.columns.size() + " columns");
        must(diff == 0, "e: " + name + " at " + at + ": columns after " + columns + " ticks, cubes after " + n + " more; client has " + b.size() + ", server sent " + a.size() + ", " + diff + " differ (agreed after " + wait + " ticks more)");
        server.runOnServer(s -> Cubes.server.check(name));
    }

    /** What the game does by itself near the edge of the loaded sphere: water, sand, falling things, changed blocks. */
    private void busy(ClientGameTestContext ctx, TestServerContext server, String name) {
        int before = server.computeOnServer(s -> Cubes.server.refused);
        String at = server.computeOnServer(s -> {
            ServerLevel l = s.overworld();
            Cubes c = Cubes.server;
            BlockPos p = l.players().getFirst().blockPosition();
            SplittableRandom r = new SplittableRandom(p.asLong());
            int changed = 0, water = 0, sand = 0, things = 0;
            for (int i = 0; i < 4000 && changed < 500; i++) {
                BlockPos q = p.offset(r.nextInt(-110, 111), r.nextInt(-110, 111), r.nextInt(-110, 111));
                if ((q.getY() & 15) == 7 || !c.isLoaded(q)) continue;
                l.setBlockAndUpdate(q, Blocks.GLASS.defaultBlockState());
                glass.add(q);
                changed++;
            }
            for (int i = 0; i < 40; i++) {
                BlockPos q = p.offset(r.nextInt(-80, 81), r.nextInt(-90, 91), r.nextInt(-80, 81));
                if ((q.getY() & 15) == 7 || !c.isLoaded(q) || glass.contains(q)) continue;
                if (i % 2 == 0) {
                    l.setBlockAndUpdate(q, Blocks.WATER.defaultBlockState());
                    water++;
                } else {
                    l.setBlockAndUpdate(q, Blocks.SAND.defaultBlockState());
                    sand++;
                }
            }
            for (int i = 0; i < 20; i++) {
                var e = EntityTypes.PIG.create(l, EntitySpawnReason.COMMAND);
                if (e == null) continue;
                e.snapTo(p.getX() + r.nextInt(-60, 61), p.getY() + r.nextInt(-20, 60), p.getZ() + r.nextInt(-60, 61));
                if (l.addFreshEntity(e)) things++;
            }
            return changed + " blocks, " + water + " waters, " + sand + " sands, " + things + " animals";
        });
        ctx.waitTicks(200);
        say("busy at " + name + ": " + at + "; writes refused " + (server.computeOnServer(s -> Cubes.server.refused) - before));
    }

    private static long memory(ClientGameTestContext ctx) {
        for (int i = 0; i < 3; i++) {
            System.gc();
            ctx.waitTicks(5);
        }
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory() >> 20;
    }
}
