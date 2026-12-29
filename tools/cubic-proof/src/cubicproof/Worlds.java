package cubicproof;

import com.github.xandergos.terraindiffusionmc.cubic.WidePos;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Util;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * The rest of the first proof: the same random building in an ordinary world (the game's own packing) and at five places of the tall
 * one must have the same blocks and the same light, on both sides, before and after saving; both kinds of world in turn in one
 * session, with their Nether; places outside the range; a shadow from 8,000 blocks up; edits over the whole height.
 */
final class Worlds {
    static final int R = 12;
    private static final long USUAL = 1L << 38 | 3L << 12 | 2L;
    int wrong;
    private long[] ground;
    private final Map<String, long[]> nether = new LinkedHashMap<>();

    static void say(String s) {
        System.out.println("[proof] " + s);
    }

    void must(boolean ok, String what) {
        Proof.judged++;
        if (!ok) wrong++;
        say((ok ? "ok    " : "WRONG ") + what);
    }

    /** x, y, z of the middle of each building in the tall world: the three heights near 0, and two corners of the planet. */
    static final int[][] PLACES = {{0, 0, 0}, {1024, 8_000, 0}, {2048, -10_000, 0}, {19_902_464 + 1024, 8_000, 9_952_256}, {-19_902_464 + 2048, -10_000, -9_952_256}};

    /** The longest tick of the server and the longest time the window stood still, since the last {@link #clock()}. */
    static volatile long tickStart, longestTick, lastFrame, longestStill;
    private static final Map<String, Integer> STILL = new java.util.concurrent.ConcurrentHashMap<>();

    private static long cleaned;

    /** Milliseconds spent with cleaning up memory so far. */
    private static long cleaning() {
        return java.lang.management.ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionTime).sum();
    }

    static void clock() {
        longestTick = longestStill = 0;
        cleaned = cleaning();
        STILL.clear();
        lastFrame = System.nanoTime();
    }

    static String clocks() {
        StringBuilder b = new StringBuilder();
        STILL.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(6).forEach(e -> b.append(String.format("; %.1f s in %s", e.getValue() / 10.0, e.getKey())));
        return String.format("longest tick of the server %.2f s, the window stood still for at most %.2f s (%s, memory clean-ups %.1f s together)%s", longestTick / 1e9, longestStill / 1e9, Arrived.load(), (cleaning() - cleaned) / 1e3, b.isEmpty() ? "" : "; stops over 0.5 s" + b);
    }

    private static final boolean SHADOW = Boolean.getBoolean("td.shadow");

    static void clocks(ClientGameTestContext ctx) {
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.START_SERVER_TICK.register(s -> tickStart = System.nanoTime());
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(s -> longestTick = Math.max(longestTick, System.nanoTime() - tickStart));
        // what the window does whenever it stands still for more than half a second
        Thread window = ctx.computeOnClient(mc -> Thread.currentThread());
        Thread look = new Thread(() -> {
            for (long woke = System.nanoTime(); ; ) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    return;
                }
                long late = System.nanoTime() - woke - 100_000_000;
                woke += late + 100_000_000;
                if (late > 300_000_000) STILL.merge("the whole program (memory clean-up, or no processor for it)", (int) (late / 100_000_000), Integer::sum);
                if (System.nanoTime() - lastFrame < 500_000_000L) continue;
                StringBuilder b = new StringBuilder();
                int n = 0;
                String before = "";
                for (StackTraceElement e : window.getStackTrace()) {
                    String c = e.getClassName().substring(e.getClassName().lastIndexOf('.') + 1);
                    if (!e.getClassName().startsWith("net.minecraft") && !e.getClassName().startsWith("com.github") && !e.getClassName().startsWith("com.mojang") || c.equals(before)) continue;
                    before = c;
                    b.append(n == 0 ? "" : " < ").append(c).append('.').append(e.getMethodName());
                    if (++n == 5) break;
                }
                STILL.merge(b.toString(), 1, Integer::sum);
            }
        }, "what holds the window");
        look.setDaemon(true);
        look.start();
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            long t = System.nanoTime();
            longestStill = Math.max(longestStill, t - lastFrame);
            lastFrame = t;
        });
    }

    void run(ClientGameTestContext ctx) {
        clocks(ctx);
        packing(ctx, null, false, "title before");
        TestWorldSave plain, tall;
        long[] first;
        try (TestSingleplayerContext sp = Proof.create(ctx, "plain")) {
            plain = sp.getWorldSave();
            packing(ctx, sp, false, "ordinary world");
            quiet(sp);
            go(ctx, sp, PLACES[0]);
            build(sp, PLACES[0]);
            ground = digest(ctx, sp, PLACES[0]);
            say("the ordinary world's building: " + text(ground));
            if (SHADOW) shadow(ctx, sp, 1_500);
            first = digest(ctx, sp, PLACES[0]);
            nether("ordinary", ctx, sp, false);
        }
        packing(ctx, null, false, "title after an ordinary world");
        List<long[]> before = new ArrayList<>();
        Map<BlockPos, BlockState> edits = new LinkedHashMap<>();
        try (TestSingleplayerContext sp = Proof.create(ctx, "metre")) {
            tall = sp.getWorldSave();
            packing(ctx, sp, true, "tall world");
            quiet(sp);
            for (int[] p : PLACES) {
                go(ctx, sp, p);
                build(sp, p);
                long[] d = digest(ctx, sp, p);
                before.add(d);
                must(java.util.Arrays.equals(d, ground), "building at " + p[0] + " " + p[1] + " " + p[2] + " as in the ordinary world: " + text(d));
            }
            go(ctx, sp, PLACES[0]);
            if (SHADOW) shadow(ctx, sp, 8_000);
            edits(ctx, sp, edits);
            before.set(0, digest(ctx, sp, PLACES[0])); // now in the shade of the 10,000 blocks above it
            nether("tall", ctx, sp, true);
        }
        packing(ctx, null, false, "title after a tall world");
        try (TestSingleplayerContext sp = plain.open()) {
            packing(ctx, sp, false, "ordinary world opened after a tall one");
            go(ctx, sp, PLACES[0]);
            must(java.util.Arrays.equals(first, digest(ctx, sp, PLACES[0])), "the ordinary world is as it was");
        }
        try (TestSingleplayerContext sp = tall.open()) {
            packing(ctx, sp, true, "tall world opened after an ordinary one");
            for (int i = 0; i < PLACES.length; i++) {
                go(ctx, sp, PLACES[i]);
                must(java.util.Arrays.equals(before.get(i), digest(ctx, sp, PLACES[i])), "loaded again: building " + i);
            }
            go(ctx, sp, PLACES[0]);
            compare(ctx, sp, edits, "after loading");
        }
        packing(ctx, null, false, "title at the end");
        Proof.compared(Proof.judged, 1, "things judged in this game");
        say(wrong == 0 ? "RESULT worlds: pass" : "RESULT worlds: " + wrong + " wrong");
    }

    static void quiet(TestSingleplayerContext sp) {
        for (String c : new String[]{"gamerule advance_time false", "gamerule spawn_mobs false", "gamerule random_tick_speed 0", "weather clear 1000000", "time set 6000"}) sp.getServer().runCommand(c);
    }

    /** How each thread of the game packs (1, 2, 3) now. */
    void packing(ClientGameTestContext ctx, TestSingleplayerContext sp, boolean wide, String when) {
        long want = wide ? WidePos.pack(1, 2, 3) : USUAL;
        Map<String, Long> got = new LinkedHashMap<>();
        got.put("window", ctx.computeOnClient(mc -> BlockPos.asLong(1, 2, 3)));
        try {
            for (int i = 0; i < 4; i++) got.put("worker " + i, CompletableFuture.supplyAsync(() -> BlockPos.asLong(1, 2, 3), Util.backgroundExecutor()).get(20, TimeUnit.SECONDS));
            got.put("disk", CompletableFuture.supplyAsync(() -> BlockPos.asLong(1, 2, 3), Util.ioPool()).get(20, TimeUnit.SECONDS));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        if (sp != null) got.put("server", sp.getServer().computeOnServer(s -> BlockPos.asLong(1, 2, 3)));
        must(got.values().stream().allMatch(v -> v == want), when + ": packed " + (wide ? "wide" : "as usual") + " on " + got.keySet());
    }

    private static final boolean LOUD = System.getProperty("td.run", "").equals("reload");

    /** The rock under the plain, on both sides: none of it may be air. */
    private void rock(ClientGameTestContext ctx, TestSingleplayerContext sp, String when) {
        int s = sp.getServer().computeOnServer(q -> Arrived.hollow(q.overworld(), 0, 0, 2)), w = ctx.computeOnClient(mc -> Arrived.hollow(mc.level, 0, 0, 2));
        must(s == 0 && w == 0, "rock under the plain " + when + ", one place in each of " + 25 * (-40 - WidePos.MIN_Y >> 4) + " sections: air on the server " + s + ", in the window " + w);
    }

    /** Sections that all columns share stand in the tall world only, and no light belongs to two sections or to both sides. */
    private void strangers(ClientGameTestContext ctx, TestSingleplayerContext sp, boolean tall) {
        int s = sp.getServer().computeOnServer(q -> Arrived.shared(q.overworld(), 0, 0, 2)), w = ctx.computeOnClient(mc -> Arrived.shared(mc.level, 0, 0, 2));
        must(tall ? s > 0 && w > 0 : s == 0 && w == 0, "shared sections in the " + (tall ? "tall" : "ordinary") + " world: " + s + " on the server, " + w + " in the window");
        int[] n = sp.getServer().computeOnServer(q -> new int[]{Arrived.shared(q.getLevel(net.minecraft.world.level.Level.NETHER), 0, 0, 1), Arrived.shared(q.getLevel(net.minecraft.world.level.Level.END), 0, 0, 1)});
        must(n[0] == 0 && n[1] == 0, "shared sections in the Nether " + n[0] + ", in the End " + n[1]);
        int[] twice = new int[1];
        java.util.Set<Object> a = sp.getServer().computeOnServer(q -> Arrived.light(q.overworld(), 0, 0, 2, twice)), b = ctx.computeOnClient(mc -> Arrived.light(mc.level, 0, 0, 2, twice));
        int both = 0;
        for (Object o : a) if (b.contains(o)) both++;
        must(twice[0] == 0 && both == 0, "light of " + a.size() + " sections on the server and " + b.size() + " in the window: " + twice[0] + " stand for two sections, " + both + " on both sides");
    }

    static void go(ClientGameTestContext ctx, TestSingleplayerContext sp, int[] p) {
        sp.getServer().runCommand("gamemode spectator @a");
        sp.getServer().runCommand("tp @a " + p[0] + ".5 " + (p[1] + 20) + " " + p[2] + ".5 0 60");
        ctx.waitTicks(10);
        if (!Arrived.all(ctx, p[0] >> 4, p[2] >> 4, 2, LOUD)) throw new IllegalStateException("columns did not come");
        light(ctx, sp);
    }

    /** Until the light engine has nothing left to do, and the client has heard of it. */
    /** Columns whose light has arrived in the window, but which it has not yet looked at: it takes a few of them in every picture. */
    private static int waiting(net.minecraft.client.multiplayer.ClientLevel l) {
        try {
            var f = net.minecraft.client.multiplayer.ClientLevel.class.getDeclaredField("lightUpdateQueue");
            f.setAccessible(true);
            return ((java.util.Collection<?>) f.get(l)).size();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static void light(ClientGameTestContext ctx, TestSingleplayerContext sp) {
        long t0 = System.nanoTime();
        int calm = 0;
        while (calm < 5 && System.nanoTime() - t0 < 900_000_000_000L) {
            ctx.waitTicks(2);
            calm = sp.getServer().computeOnServer(s -> s.overworld().getChunkSource().getLightEngine().hasLightWork()) || ctx.computeOnClient(mc -> mc.level.getLightEngine().hasLightWork() || waiting(mc.level) > 0) ? 0 : calm + 1;
        }
        if (calm < 5) Proof.say("WRONG the light is not finished after 15 minutes");
        ctx.waitTicks(5);
    }

    private static final Block[] KINDS = {Blocks.STONE, Blocks.STONE, Blocks.GLASS, Blocks.GLOWSTONE, Blocks.OAK_LEAVES, Blocks.ICE, Blocks.SMOOTH_STONE_SLAB, Blocks.REDSTONE_LAMP, Blocks.SHROOMLIGHT};

    /** 1,500 random blocks, a closed dark room with a lamp behind a wall, and a well. */
    static void build(TestSingleplayerContext sp, int[] c) {
        build(sp, Level.OVERWORLD, c);
    }

    static void build(TestSingleplayerContext sp, ResourceKey<Level> where, int[] c) {
        sp.getServer().runOnServer(s -> {
            ServerLevel l = s.getLevel(where);
            building(c, (p, b) -> l.setBlock(p, b, 2 | 16));
        });
    }

    static void building(int[] c, java.util.function.BiConsumer<BlockPos, BlockState> l) {
        SplittableRandom r = new SplittableRandom(99);
        for (int i = 0; i < 1500; i++)
            l.accept(new BlockPos(c[0] + r.nextInt(-10, 11), c[1] + r.nextInt(0, 12), c[2] + r.nextInt(-10, 11)), KINDS[r.nextInt(KINDS.length)].defaultBlockState());
        for (int x = -4; x <= 4; x++) for (int y = 0; y <= 5; y++) for (int z = -4; z <= 4; z++) {
            boolean wall = Math.abs(x) == 4 || Math.abs(z) == 4 || y == 0 || y == 5 || x == 0 && z < 3;
            l.accept(new BlockPos(c[0] + x, c[1] + y, c[2] + z), (wall ? Blocks.STONE : x == -2 && y == 2 && z == -2 ? Blocks.GLOWSTONE : Blocks.AIR).defaultBlockState());
        }
        // broken again: the light must go back
        for (int i = 0; i < 300; i++) l.accept(new BlockPos(c[0] + r.nextInt(-10, 11), c[1] + r.nextInt(6, 12), c[2] + r.nextInt(-10, 11)), Blocks.AIR.defaultBlockState());
    }

    /** Blocks, sky light and block light of the box around a building, on the server and on the client. */
    static long[] digest(ClientGameTestContext ctx, TestSingleplayerContext sp, int[] c) {
        light(ctx, sp);
        long[] a = sp.getServer().computeOnServer(s -> digest(s.overworld(), c)), b = ctx.computeOnClient(mc -> digest(mc.level, c));
        return new long[]{a[0], a[1], a[2], b[0], b[1], b[2]};
    }

    static long[] digest(Level l, int[] c) {
        long[] h = new long[3];
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int y = -4; y <= 18; y++) for (int z = -R; z <= R; z++) for (int x = -R; x <= R; x++) {
            p.set(c[0] + x, c[1] + y, c[2] + z);
            BlockState b = l.getBlockState(p);
            // the ground's own kind differs from place to place
            h[0] = h[0] * 1_000_003 + (y < 0 ? b.isAir() ? 1 : 2 : Block.getId(b));
            h[1] = h[1] * 1_000_003 + l.getBrightness(LightLayer.SKY, p);
            h[2] = h[2] * 1_000_003 + l.getBrightness(LightLayer.BLOCK, p);
        }
        return h;
    }

    static String text(long[] d) {
        StringBuilder b = new StringBuilder();
        for (long v : d) b.append(String.format("%08x ", (int) (v ^ v >>> 32)));
        return b.toString();
    }

    /** A plate of 48 x 48 blocks high up: its shadow on the ground, and the light again once it is gone. */
    void shadow(ClientGameTestContext ctx, TestSingleplayerContext sp, int y) {
        int[] c = {64, 0, 0};
        go(ctx, sp, c);
        String open = sky(ctx, sp, c);
        clock();
        light(ctx, sp);
        String idle = clocks();
        clock();
        long t0 = System.nanoTime();
        plate(sp, c, y, Blocks.STONE.defaultBlockState());
        say(String.format("the plate of 2,304 blocks at %d was set in %.2f s", y, (System.nanoTime() - t0) / 1e9));
        light(ctx, sp);
        long t1 = System.nanoTime();
        say("while it went dark: " + clocks() + "; with nothing to do: " + idle);
        clock();
        String shade = sky(ctx, sp, c);
        plate(sp, c, y, Blocks.AIR.defaultBlockState());
        light(ctx, sp);
        String again = sky(ctx, sp, c);
        say("while it grew light again: " + clocks());
        // full shade under the middle: 24 blocks from the edge, light falls by one a block from 15 past the edge
        must(open.equals("15 15 15 / 15 15 15") && shade.equals("0 4 15 / 0 4 15") && again.equals(open),
                String.format("shadow of a plate at %d on the ground at 0 (middle, 10 inside the edge, outside; server / client): %s, before %s, after %s; %.1f s and %.1f s", y, shade, open, again, (t1 - t0) / 1e9, (System.nanoTime() - t1) / 1e9));
    }

    private static void plate(TestSingleplayerContext sp, int[] c, int y, BlockState b) {
        sp.getServer().runOnServer(s -> {
            for (int x = -24; x < 24; x++) for (int z = -24; z < 24; z++) s.overworld().setBlock(new BlockPos(c[0] + x, y, c[2] + z), b, 2 | 16);
        });
    }

    private static String sky(ClientGameTestContext ctx, TestSingleplayerContext sp, int[] c) {
        int[][] at = {{0, 20, 0}, {-14, 20, 0}, {-40, 20, 0}}; // above every hill
        String a = "", b = "";
        for (int[] o : at) {
            BlockPos p = new BlockPos(c[0] + o[0], o[1], c[2]);
            a += sp.getServer().computeOnServer(s -> s.overworld().getBrightness(LightLayer.SKY, p)) + " ";
            b += ctx.computeOnClient(mc -> mc.level.getBrightness(LightLayer.SKY, p)) + " ";
        }
        return a + "/ " + b.trim();
    }

    /** 10,000 blocks at random heights over the whole world, read back on both sides. */
    static Map<BlockPos, BlockState> scattered() {
        Map<BlockPos, BlockState> edits = new LinkedHashMap<>();
        SplittableRandom r = new SplittableRandom(5);
        for (int i = 0; i < 10_000; i++) {
            int y = i < 20 ? WidePos.MIN_Y + i % 10 : i < 40 ? WidePos.MAX_Y - i % 10 : r.nextInt(WidePos.MIN_Y, WidePos.MAX_Y + 1);
            if (y > -40 && y < 60) y += 200;
            edits.put(new BlockPos(r.nextInt(-32, 48), y, r.nextInt(-32, 48)), KINDS[r.nextInt(KINDS.length)].defaultBlockState());
        }
        return edits;
    }

    void edits(ClientGameTestContext ctx, TestSingleplayerContext sp, Map<BlockPos, BlockState> edits) {
        edits.putAll(scattered());
        clock();
        long t0 = System.nanoTime();
        sp.getServer().runOnServer(s -> edits.forEach((p, b) -> s.overworld().setBlock(p, b, 2 | 16)));
        long t1 = System.nanoTime();
        light(ctx, sp);
        say(String.format("10,000 blocks: set in %.1f s, light finished after %.1f s more; ", (t1 - t0) / 1e9, (System.nanoTime() - t1) / 1e9) + clocks());
        compare(ctx, sp, edits, "as they were set");
    }

    private void compare(ClientGameTestContext ctx, TestSingleplayerContext sp, Map<BlockPos, BlockState> edits, String when) {
        int bad = sp.getServer().computeOnServer(s -> (int) edits.entrySet().stream().filter(e -> s.overworld().getBlockState(e.getKey()) != e.getValue()).count());
        java.util.TreeMap<String, Integer> columns = new java.util.TreeMap<>();
        int badC = ctx.computeOnClient(mc -> {
            int n = 0;
            for (var e : edits.entrySet()) if (mc.level.getBlockState(e.getKey()) != e.getValue()) {
                n++;
                columns.merge((e.getKey().getX() >> 4) + " " + (e.getKey().getZ() >> 4), 1, Integer::sum);
            }
            return n;
        });
        must(bad == 0 && badC == 0, edits.size() + " blocks from " + WidePos.MIN_Y + " to " + WidePos.MAX_Y + " " + when + ": " + bad + " wrong on the server, " + badC + " in the window" + (badC > 0 ? ", in columns " + columns : ""));
    }

    /** Only saving and loading: a building under 10,000 blocks over the whole height, away from there, closed, opened. */
    void reload(ClientGameTestContext ctx) {
        clocks(ctx);
        Map<BlockPos, BlockState> edits = new LinkedHashMap<>();
        TestWorldSave tall;
        long[] house;
        try (TestSingleplayerContext sp = Proof.create(ctx, "metre")) {
            tall = sp.getWorldSave();
            quiet(sp);
            go(ctx, sp, PLACES[0]);
            build(sp, PLACES[0]);
            must(Arrived.honest(ctx), "a column a thousand columns away counts as not arrived");
            rock(ctx, sp, "as it was made");
            edits(ctx, sp, edits);
            rock(ctx, sp, "after 10,000 blocks");
            house = digest(ctx, sp, PLACES[0]);
            say("the building in the shade of the 10,000 blocks: " + text(house));
            go(ctx, sp, PLACES[1]);
            go(ctx, sp, PLACES[0]);
            must(java.util.Arrays.equals(house, digest(ctx, sp, PLACES[0])), "away and back: the same building");
            compare(ctx, sp, edits, "away and back");
            rock(ctx, sp, "away and back");
            long since = System.nanoTime();
            sp.getServer().runOnServer(s -> s.overworld().getChunkSource().chunkMap.getPlayers(new net.minecraft.world.level.ChunkPos(0, 0), false).forEach(p -> {
                for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) p.connection.chunkSender.markChunkPendingToSend(s.overworld().getChunk(x, z));
            }));
            must(Arrived.again(ctx, since, 0, 0, 2), "25 columns came a second time");
            rock(ctx, sp, "sent a second time");
            compare(ctx, sp, edits, "sent a second time");
            strangers(ctx, sp, true);
        }
        try (TestSingleplayerContext sp = tall.open()) {
            go(ctx, sp, PLACES[0]);
            long[] d = digest(ctx, sp, PLACES[0]);
            must(java.util.Arrays.equals(house, d), "opened again: the same building: " + text(d));
            compare(ctx, sp, edits, "after loading");
            rock(ctx, sp, "after loading");
        }
        Proof.compared(Proof.judged, 1, "things judged in this game");
        say(wrong == 0 ? "RESULT reload: pass" : "RESULT reload: " + wrong + " wrong");
        wrong = 0;
        try (TestSingleplayerContext sp = Proof.create(ctx, "metre")) {
            quiet(sp);
            go(ctx, sp, PLACES[0]);
            rock(ctx, sp, "in a second tall world");
            shadow(ctx, sp, 8_000);
            outside(ctx, sp);
            rock(ctx, sp, "at the end");
        }
        try (TestSingleplayerContext sp = Proof.create(ctx, "plain")) { // the same plate in an ordinary world, to compare the times
            quiet(sp);
            go(ctx, sp, PLACES[0]);
            shadow(ctx, sp, 1_500);
            strangers(ctx, sp, false);
        }
        must(com.github.xandergos.terraindiffusionmc.cubic.SharedSection.BROKEN.get() == 0, "no shared section was ever found changed");
        say(wrong == 0 ? "RESULT outside: pass" : "RESULT outside: " + wrong + " wrong");
    }

    /** Things below, above and beside the world. */
    void outside(ClientGameTestContext ctx, TestSingleplayerContext sp) {
        TestServerContext server = sp.getServer();
        quiet(sp); // else leaves decay and ice melts meanwhile
        go(ctx, sp, PLACES[0]);
        build(sp, PLACES[0]);
        long[] house = digest(ctx, sp, PLACES[0]);
        String made = server.computeOnServer(s -> {
            ServerLevel l = s.overworld();
            StringBuilder b = new StringBuilder();
            for (int y : new int[]{WidePos.MIN_Y - 20, WidePos.MIN_Y - 60, -13_000, WidePos.MAX_Y + 3, WidePos.MAX_Y + 60, 14_000, 60_000, 5_000_000}) {
                var e = EntityTypes.PIG.create(l, EntitySpawnReason.COMMAND);
                e.snapTo(8.5, y, 8.5);
                b.append(y).append(l.addFreshEntity(e) ? " made, " : " refused, ");
                BlockPos p = new BlockPos(8, y, 8);
                l.setBlock(p, Blocks.GLOWSTONE.defaultBlockState(), 3);
                l.getChunkSource().getLightEngine().checkBlock(p);
                l.updateNeighborsAt(p, Blocks.STONE);
                l.scheduleTick(p, Blocks.STONE, 1);
            }
            return b.toString();
        });
        ctx.waitTicks(60);
        say("things outside the height: " + made);
        for (int y : new int[]{13_000, 200_000, -11_140}) {
            server.runCommand("gamemode spectator @a");
            server.runCommand("tp @a 0.5 " + y + " 0.5");
            ctx.waitTicks(30);
            say("player at y " + ctx.computeOnClient(mc -> (int) mc.player.getY()));
        }
        // past the side: the game lets a command go to +-30 million, here it refuses earlier; whoever gets there all the same must do no harm
        server.runCommand("tp @a 0.5 200 0.5");
        ctx.waitTicks(20);
        server.runCommand("tp @a 25000000 100 0");
        server.runCommand("tp @a 0 100 15000000");
        ctx.waitTicks(20);
        must(server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst().blockPosition()).equals(new BlockPos(0, 200, 0)), "commands past the side are refused");
        for (int[] q : new int[][]{{25_000_000, 0}, {0, 15_000_000}, {WidePos.NX / 2, 0}}) {
            server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().teleportTo(s.overworld(), q[0], 100, q[1], java.util.Set.of(), 0, 0, true));
            ctx.waitTicks(100);
            say("player at " + ctx.computeOnClient(mc -> mc.player.blockPosition().toShortString()) + ", chunk there " + ctx.computeOnClient(mc -> Arrived.here(mc, q[0] >> 4, q[1] >> 4)));
        }
        must(true, "no crash outside the range");
        go(ctx, sp, PLACES[0]);
        long[] after = digest(ctx, sp, PLACES[0]);
        must(java.util.Arrays.equals(house, after), "the building is untouched by what fell out of the world: " + text(house) + "/ " + text(after));
    }

    /** The Nether of the same seed: blocks and light of 25 chunks, the same under both packings. */
    void nether(String which, ClientGameTestContext ctx, TestSingleplayerContext sp, boolean compare) {
        ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, Identifier.withDefaultNamespace("the_nether"));
        sp.getServer().runCommand("gamemode spectator @a");
        sp.getServer().runCommand("execute in minecraft:the_nether run tp @a 0.5 60 0.5");
        ctx.waitTicks(40);
        for (int i = 0, calm = 0; i < 900 && calm < 5; i++) {
            ctx.waitTicks(2);
            calm = sp.getServer().computeOnServer(s -> {
                ServerLevel l = s.getLevel(key);
                for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) if (l.getChunkSource().getChunkNow(x, z) == null) return true;
                return l.getChunkSource().getLightEngine().hasLightWork();
            }) ? 0 : calm + 1;
        }
        long[] d = sp.getServer().computeOnServer(s -> {
            ServerLevel l = s.getLevel(key);
            long[] h = new long[3];
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            for (int x = -32; x < 48; x++) for (int z = -32; z < 48; z++) for (int y = 0; y < 128; y++) {
                BlockState b = l.getBlockState(p.set(x, y, z));
                h[0] = h[0] * 1_000_003 + Block.getId(b);
                h[1] += b.getLightEmission();
                h[2] = h[2] * 1_000_003 + l.getBrightness(LightLayer.BLOCK, p);
            }
            return h;
        });
        say("the Nether's own land in the " + which + " world: " + text(d) + "(differs from game to game with the order in which chunks are made: not compared)");
        // above its roof there is only air: the building there must come out the same
        int[] roof = {0, 200, 0};
        build(sp, key, roof);
        for (int i = 0, calm = 0; i < 600 && calm < 5; i++) {
            ctx.waitTicks(2);
            calm = sp.getServer().computeOnServer(s -> s.getLevel(key).getChunkSource().getLightEngine().hasLightWork()) || ctx.computeOnClient(mc -> mc.level.getLightEngine().hasLightWork() || waiting(mc.level) > 0) ? 0 : calm + 1;
        }
        ctx.waitTicks(5);
        long[] b = sp.getServer().computeOnServer(s -> digest(s.getLevel(key), roof)), w = ctx.computeOnClient(mc -> digest(mc.level, roof));
        long[] both = {b[0], b[1], b[2], w[0], w[1], w[2]};
        nether.put(which, both);
        say("a building in the Nether of the " + which + " world: " + text(both));
        if (compare) must(java.util.Arrays.equals(both, nether.get("ordinary")), "the building in the Nether has the same blocks and light under both packings, on both sides");
        sp.getServer().runCommand("execute in minecraft:overworld run tp @a 0.5 20 0.5");
        ctx.waitTicks(40);
    }
}
