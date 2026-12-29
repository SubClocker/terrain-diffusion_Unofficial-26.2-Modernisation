package cubicproof;

import com.github.xandergos.terraindiffusionmc.infinitetensor.MemoryTileStore;
import com.github.xandergos.terraindiffusionmc.client.cubic.SectionWindow;
import com.github.xandergos.terraindiffusionmc.client.cubic.SodiumWindow;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * -Dtd.run=photon -Dtd.spawn=x,z: the world of 1 block = 1 metre at a coast, drawn by Sodium, then by Iris with Photon, with the mod's own distant view. What is asked: Sodium knows
 * the sections round the camera and no others, wherever the camera goes; nothing that a look through the picture meets is undrawn; the pack is the one that draws; and pictures.
 */
final class Photon {
    private static final int VIEW = Integer.getInteger("td.view", 12);
    private static final String CHECKS = "sodium, iris, the pack; scale; known sections at four heights; a flight along the coast and back: the sections behind are let go; planted: a section taken away; nothing met undrawn in five views; the distant land; the pack draws";
    /** Seconds that one picture may take, and pictures of the game before it (the pack adds up the light and the clouds over many). */
    private static final int LONGEST = Integer.getInteger("td.longest", 420), LEAST = 12, WANTED = 60;
    private static final String SODIUM = "net.caffeinemc.mods.sodium.client.render.";

    private static Object get(Object of, Class<?> c, String field) {
        try {
            Field f = c.getDeclaredField(field);
            f.setAccessible(true);
            return f.get(of);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object call(Object of, Class<?> c, String method, Object... with) {
        try {
            for (Method m : c.getMethods()) if (m.getName().equals(method) && m.getParameterCount() == with.length) return m.invoke(of, with);
            throw new IllegalStateException("no " + method + " in " + c);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Class<?> of(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object renderer() {
        return call(null, of(SODIUM + "SodiumWorldRenderer"), "instance");
    }

    private static Object manager() {
        return get(renderer(), of(SODIUM + "SodiumWorldRenderer"), "renderSectionManager");
    }

    private static Object sections() {
        return get(manager(), of(SODIUM + "chunk.RenderSectionManager"), "renderSections");
    }

    private static boolean known(Object sections, int x, int y, int z) {
        return (boolean) call(sections, of(SODIUM + "chunk.storage.SectionStorage"), "hasSectionConsistent", SectionPos.asLong(x, y, z));
    }

    /** What Sodium knows against what it should: the sections of its columns within the view up and down, and nothing outside the window. */
    private record Known(int columns, int size, int low, int high, int missing, int beyond) {
        boolean ok() {
            return columns > 100 && missing == 0 && beyond == 0 && size == columns * (high - low + 1);
        }

        @Override
        public String toString() {
            return String.format("%d columns, %d sections known (%d a column, from %d to %d; all from the floor to the top would be %d); %d within the view not known, %d known outside the window",
                    columns, size, high - low + 1, low, high, columns * Real.SECTIONS, missing, beyond);
        }
    }

    private static Known known(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> {
            SectionWindow w = SodiumWindow.now();
            if (w == null) return new Known(0, (int) call(sections(), of(SODIUM + "chunk.storage.SectionStorage"), "size"), 0, 0, -1, -1);
            Object all = sections();
            int missing = 0, beyond = 0, columns = 0, cy = SodiumWindow.camera(), v = mc.options.getEffectiveRenderDistance();
            BlockPos eye = mc.gameRenderer.mainCamera().blockPosition();
            int cx = eye.getX() >> 4, cz = eye.getZ() >> 4;
            for (int i = -v - 3; i <= v + 3; i++) for (int j = -v - 3; j <= v + 3; j++) {
                int x = cx + i, z = cz + j, any = 0;
                for (int y = w.low(); y <= w.high(); y++) if (known(all, x, y, z)) any++;
                if (any == 0) continue; // (a column that Sodium has not been given: the renderer waits for its neighbours)
                columns++;
                for (int y = Math.max(mc.level.getMinSectionY(), cy - v - 1); y <= Math.min(mc.level.getMaxSectionY(), cy + v + 1); y++) if (!known(all, x, y, z)) missing++;
                for (int d = 1; d <= 40; d++) {
                    if (known(all, x, w.low() - d, z)) beyond++;
                    if (known(all, x, w.high() + d, z)) beyond++;
                }
            }
            if (columns != w.columns()) Proof.say("columns found " + columns + ", columns the window has " + w.columns());
            return new Known(columns, (int) call(all, of(SODIUM + "chunk.storage.SectionStorage"), "size"), w.low(), w.high(), missing, beyond);
        });
    }

    /** The columns of which Sodium knows any section, however far away: from its own regions. */
    private static Set<Long> columns(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> {
            Set<Long> c = new HashSet<>();
            for (Object r : (java.util.Collection<?>) call(get(manager(), of(SODIUM + "chunk.RenderSectionManager"), "regions"), of(SODIUM + "chunk.region.RenderRegionManager"), "getLoadedRegions"))
                for (Object q : (Object[]) get(r, of(SODIUM + "chunk.region.RenderRegion"), "sections")) if (q != null) c.add(net.minecraft.world.level.ChunkPos.pack((int) call(q, q.getClass(), "getChunkX"), (int) call(q, q.getClass(), "getChunkZ")));
            return c;
        });
    }

    /** Rays through the picture: how many met a block or water, and which sections they met that are not made. */
    private record Met(int rays, int met, Set<Long> sections, Set<Long> undrawn) {
    }

    private static Met rays(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> {
            var cam = mc.gameRenderer.mainCamera();
            Vec3 eye = cam.position();
            double yaw = Math.toRadians(cam.yRot()), pitch = Math.toRadians(cam.xRot());
            Vec3 ahead = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
            Vec3 side = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw)), up = side.cross(ahead);
            double t = Math.tan(Math.toRadians(mc.options.fov().get()) / 2) * 0.95, a = t * mc.getWindow().getWidth() / mc.getWindow().getHeight();
            int far = (mc.options.getEffectiveRenderDistance() - 2) * 16, rays = 0, met = 0;
            Set<Long> sections = new HashSet<>(), undrawn = new HashSet<>();
            Object r = renderer();
            Class<?> c = of(SODIUM + "SodiumWorldRenderer");
            for (int i = -48; i <= 48; i++) for (int j = -27; j <= 27; j++) {
                rays++;
                Vec3 to = eye.add(ahead.add(side.scale(a * i / 48)).add(up.scale(t * j / 27)).normalize().scale(far));
                BlockHitResult hit = mc.level.clip(new ClipContext(eye, to, ClipContext.Block.VISUAL, ClipContext.Fluid.ANY, CollisionContext.empty()));
                if (hit.getType() != HitResult.Type.BLOCK) continue;
                met++;
                BlockPos p = hit.getBlockPos();
                long s = SectionPos.asLong(p);
                if (sections.add(s) && !(boolean) call(r, c, "isSectionReady", p.getX() >> 4, p.getY() >> 4, p.getZ() >> 4)) undrawn.add(s);
            }
            return new Met(rays, met, sections, undrawn);
        });
    }

    /** Waits until Sodium has nothing more to make for this picture, at most so many seconds; returns how long it took, or -1. */
    private static double made(ClientGameTestContext ctx, int most) {
        long t = System.nanoTime();
        int still = 0;
        while (still < 5) {
            still = ctx.computeOnClient(mc -> (boolean) call(renderer(), of(SODIUM + "SodiumWorldRenderer"), "isTerrainRenderComplete")) ? still + 1 : 0;
            if (System.nanoTime() - t > most * 1_000_000_000L) return -1;
            Proof.meanwhile(ctx);
            ctx.waitTicks(1);
        }
        return (System.nanoTime() - t) / 1e9;
    }

    /** Nothing that a ray through the picture meets may be undrawn, once the renderer says that it is through. */
    private static void drawn(ClientGameTestContext ctx, String where) {
        double took = made(ctx, 300);
        Met m = rays(ctx);
        long t = System.nanoTime();
        while (!m.undrawn.isEmpty() && System.nanoTime() - t < 60_000_000_000L) { // (columns may still be on their way in)
            ctx.waitTicks(5);
            m = rays(ctx);
        }
        String no = m.undrawn.stream().limit(5).map(s -> SectionPos.of(s).toShortString()).toList().toString();
        Real.must(took >= 0 && m.met > 200 && m.undrawn.isEmpty(), String.format("drawn, %s: %d of %d rays through the picture met ground or water in %d sections; not made: %d %s; the renderer was through after %.1f s", where, m.met, m.rays, m.sections.size(), m.undrawn.size(), m.undrawn.isEmpty() ? "" : no, took));
    }

    private static String heap() {
        Runtime r = Runtime.getRuntime();
        long used = (r.totalMemory() - r.freeMemory()) >> 20;
        return used + " MB of Java's memory in use";
    }

    private static void fly(ClientGameTestContext ctx, TestSingleplayerContext sp, double[] p) {
        sp.getServer().runCommand(String.format(Locale.ROOT, "tp @a %.1f %.1f %.1f %.0f %.0f", p[0] + 0.5, p[1], p[2] + 0.5, p[3], p[4]));
        ctx.waitTicks(10);
    }

    static void run(ClientGameTestContext ctx) {
        LinkCheck.keptWindows();
        Worlds.clocks(ctx);
        Waits.ticks(50);
        Proof.say("checks to come: " + CHECKS);
        for (String m : new String[]{"sodium", "iris"}) Proof.say(m + " " + FabricLoader.getInstance().getModContainer(m).map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("IS MISSING"));
        Real.must(FabricLoader.getInstance().isModLoaded("sodium") && FabricLoader.getInstance().isModLoaded("iris") , "sodium and iris are there");
        boolean dh = FabricLoader.getInstance().isModLoaded("distanthorizons");
        Proof.say(dh ? "Distant Horizons is in the mods folder as well" : "Distant Horizons is not there");
        if (dh) Dh.noWindows();
        String[] outside = dh ? Dh.outside() : null;
        net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save;
        String[] at = System.getProperty("td.spawn").split(",");
        int x = Integer.parseInt(at[0]), z = Integer.parseInt(at[1]);
        ctx.runOnClient(mc -> mc.options.renderDistance().set(5));
        pack(ctx, false); // (columns come much faster while the pack does not draw)
        Real.small(ctx, true);
        try (TestSingleplayerContext sp = Proof.create(ctx, "terrain-diffusion-mc:metre_land", System.getProperty("td.seed"), () -> ContinentSize.setPending(ContinentSize.EARTH), s -> s.setGenerateStructures(false))) {
            Real.small(ctx, true);
            Real.game = sp;
            Real.must(WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE, "scale: the world knows that it is one of 1 block = 1 metre");
            save = sp.getWorldSave();
            if (dh) Dh.rests("the world is open");
            Worlds.quiet(sp);
            for (String c : new String[]{"time set noon", "weather clear", "gamemode spectator @a"}) sp.getServer().runCommand(c);
            Proof.say(LoadingLine.said());
            if (System.getProperty("td.mountain") != null) {
                mountain(ctx, sp, Peak.place("td.mountain"), Peak.place("td.valley"));
                ends(ctx);
                Real.result();
                return;
            }
            int[] shore = Real.shore(sp, x, z);
            Real.stand(ctx, sp, shore[0], shore[1]);
            double[][] sea = Real.sea(sp, shore[0], shore[1]);
            double[] beach = sea[0], along = sea[2], land = sea[1];
            double[] up = {along[0], 200, along[2], along[3], 9}, inland = {along[0], 200, along[2], land[3], 9};
            Proof.distance(ctx, VIEW);
            sp.getServer().runOnServer(s -> s.getPlayerList().setViewDistance(VIEW));
            Real.await(ctx, sp, (int) (Math.PI * VIEW * VIEW * 0.95));

            // Sodium alone: what it knows, at the shore, high above, deep below and back again
            fly(ctx, sp, along);
            made(ctx, 300);
            Known here = known(ctx);
            Real.must(here.ok(), "known at the shore: " + here + "; " + heap());
            for (double y : new double[]{3_000, -1_500}) {
                double[] there = along.clone();
                there[1] = y;
                fly(ctx, sp, there);
                Known k = known(ctx);
                Real.must(k.ok() && k.low * 16 <= y - 16 * VIEW && k.high * 16 + 15 >= y + 16 * VIEW, "known at " + (int) y + " m: " + k);
            }
            fly(ctx, sp, along);
            Known back = known(ctx);
            Real.must(back.ok(), "known, back at the shore: " + back + "; " + heap());
            drawn(ctx, "by Sodium, back at the shore");
            planted(ctx);

            // along the coast until every column is another one: what lies behind must be let go
            double tx = -Math.sin(Math.toRadians(along[3])), tz = Math.cos(Math.toRadians(along[3]));
            Set<Long> before = columns(ctx);
            double[] p = along.clone();
            p[1] = 90;
            int way = (2 * VIEW + 6) * 16;
            for (int m = 0; m <= way; m += 8) {
                p[0] = along[0] + tx * m;
                p[2] = along[2] + tz * m;
                sp.getServer().runCommand(String.format(Locale.ROOT, "tp @a %.1f %.1f %.1f %.0f %.0f", p[0], p[1], p[2], p[3], p[4]));
                ctx.waitTicks(4);
                Proof.meanwhile(ctx);
            }
            Real.await(ctx, sp, (int) (Math.PI * VIEW * VIEW * 0.95));
            made(ctx, 300);
            Known there = known(ctx);
            Set<Long> after = columns(ctx);
            int left = (int) after.stream().filter(before::contains).count();
            Real.must(there.ok() && left == 0 && there.size <= back.size * 1.1, String.format("known after %d m along the coast: %s; %d of the %d columns of the start are still there; before the flight %d sections; %s", way, there, left, before.size(), back.size, heap()));
            drawn(ctx, "by Sodium, after the flight");
            fly(ctx, sp, along);
            Real.await(ctx, sp, (int) (Math.PI * VIEW * VIEW * 0.95));
            made(ctx, 300);
            Known again = known(ctx);
            Real.must(again.ok() && again.size <= back.size * 1.1, "known, back at the start of the flight: " + again + "; " + heap());

            // the distant land is made while nobody looks
            distant(ctx);
            if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("distanthorizons")) Proof.say("Distant Horizons rests, our distant view works: " + Dh.heap(ctx));

            // the pack
            Real.small(ctx, false);
            fly(ctx, sp, along);
            made(ctx, 300);
            picture(ctx, "sodium_along_the_coast", along, 3);
            Real.small(ctx, true);
            packDraws(ctx);
            if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("distanthorizons")) Proof.say("the same with the pack: " + Dh.heap(ctx));
            double[] high = highest(ctx, beach);
            String[] names = {"along_the_coast", "up_200_inland", "beach", "up_200_along", "highest_land_in_sight"};
            double[][] spots = {along, inland, beach, up, high};
            for (int i = 0; i < spots.length; i++) {
                if (spots[i] == null) continue;
                fly(ctx, sp, spots[i]);
                drawn(ctx, "with the pack, " + names[i]);
                Known k = known(ctx);
                Real.must(k.ok(), "known with the pack, " + names[i] + ": " + k);
                Real.small(ctx, false);
                picture(ctx, "photon_" + names[i], spots[i], LEAST);
                Real.small(ctx, true);
            }
            ends(ctx);
        }
        ctx.waitTicks(20);
        if (dh) Dh.back(outside[0], outside[1]);
        again(ctx, save, dh);
        if (dh) Dh.back(outside[0], outside[1]);
        Real.result();
    }

    /**
     * -Dtd.run=first -Dtd.haze=true: a new world just begun, its distant tiles still to be made by the models. Where ground is missing by direction, pictures from over the start towards the nearest and the farthest
     * gap, two in a row while the eye turns, one from the ground, and the first again when more tiles have come or the time is up; when each tile came. Until -Dtd.until=seconds after the program's start.
     */
    static void first(ClientGameTestContext ctx, TestSingleplayerContext sp, BlockPos spawn, long begun) {
        first = begun;
        long until = java.lang.management.ManagementFactory.getRuntimeMXBean().getStartTime() + Integer.getInteger("td.until", 2_000) * 1000L;
        Real.small(ctx, true);
        for (String c : new String[]{"weather clear", "gamemode spectator @a"}) sp.getServer().runCommand(c);
        int ground = Peak.ground(sp, spawn.getX(), spawn.getZ());
        double[] up = {spawn.getX(), ground + Integer.getInteger("td.up", 1_500), spawn.getZ(), 0, 10}, low = {spawn.getX(), ground + 1, spawn.getZ(), 0, 0};
        fly(ctx, sp, up);
        packDraws(ctx);
        tiles(ctx);
        float[] gaps = gaps(ctx);
        int near = 0, far = 0, any = 0;
        for (int k = 0; k < gaps.length; k++) {
            if (gaps[k] > gaps[near]) near = k;
            if (gaps[k] < gaps[far]) far = k;
            if (gaps[k] > 0) any++;
        }
        Real.must(any > 0, "ground is missing in " + any + " of " + gaps.length + " directions while the tiles are made; if in none, nothing is shown here");
        // (direction k is atan2(z, x); the game's turn 0 looks along z, 90 against x)
        double[] turns = {Math.floorMod((int) Math.round(near * 360.0 / gaps.length - 90), 360), Math.floorMod((int) Math.round(far * 360.0 / gaps.length - 90), 360)};
        up[3] = turns[0];
        look(ctx, sp, up, "first_up_nearest_gap");
        Real.small(ctx, false);
        for (int q = 0; q < 14; q++) {
            float turn = (float) (turns[0] - 28 + 2 * q);
            ctx.runOnClient(mc -> mc.player.setYRot(turn));
            ctx.waitTicks(1);
            if (q >= 12) Proof.say("picture " + ctx.takeScreenshot("photon_" + Real.clock() + "_turning_" + (q - 11)) + " while the eye turns by 2 degrees a picture, turn " + turn);
        }
        Real.small(ctx, true);
        up[3] = turns[1];
        look(ctx, sp, up, "first_up_farthest_gap");
        low[3] = turns[0];
        look(ctx, sp, low, "first_on_the_ground");
        int made = seen.size();
        while (System.currentTimeMillis() < until - 100_000 && seen.size() < made + 6) {
            tiles(ctx);
            ctx.waitTicks(10);
        }
        Proof.say(String.format(Locale.ROOT, "TILES: %d came since the first pictures", seen.size() - made));
        gaps(ctx);
        up[3] = turns[0];
        look(ctx, sp, up, "later_up_the_same_way");
        ends(ctx);
    }

    /** When the button was pressed that made the world. */
    private static long first;

    private static void look(ClientGameTestContext ctx, TestSingleplayerContext sp, double[] p, String name) {
        fly(ctx, sp, p);
        sp.getServer().runCommand("time set " + Real.light(ctx, p[0], p[2], p[3]));
        ctx.waitTicks(40);
        tiles(ctx);
        Proof.say(String.format(Locale.ROOT, "%.0f s after the press of the button, before %s: %s", (System.nanoTime() - first) / 1e9, name, land(ctx)));
        Real.small(ctx, false);
        picture(ctx, name, p, LEAST);
        Real.small(ctx, true);
    }

    /** Where the distant land's ground is missing now, by direction: as FarIris tells the pack. */
    private static float[] gaps(ClientGameTestContext ctx) {
        float[] g = ctx.computeOnClient(mc -> ((float[]) get(get(null, of("com.github.xandergos.terraindiffusionmc.client.far.FarIris"), "gap"), of("com.github.xandergos.terraindiffusionmc.client.far.FarGap"), "wanted")).clone());
        StringBuilder b = new StringBuilder("GAPS from east over south, km:");
        for (float v : g) b.append(v == 0 ? " -" : String.format(Locale.ROOT, " %.1f", 1 / v / 1000));
        Proof.say(b.toString());
        return g;
    }

    private static final Set<Long> seen = new HashSet<>();

    /** Writes down the tiles that have come since the last look. */
    @SuppressWarnings("unchecked")
    private static void tiles(ClientGameTestContext ctx) {
        Set<Long> now = ctx.computeOnClient(mc -> {
            Object l = get(null, view(), "land");
            return l == null ? new HashSet<Long>() : new HashSet<>(((Map<Long, ?>) get(l, l.getClass(), "tiles")).keySet());
        });
        int[] levels = new int[16];
        for (long id : now) if (seen.add(id)) levels[(int) (id >>> 56) & 15]++;
        for (int k = 0; k < 16; k++) if (levels[k] > 0) Proof.say(String.format(Locale.ROOT, "TILE: %d of %s by %.0f s after the press of the button, %d in all", levels[k], k == 8 ? "coarse cells" : (30 << k) + " m", (System.nanoTime() - first) / 1e9, seen.size()));
    }

    private static void packDraws(ClientGameTestContext ctx) {
        long t = System.nanoTime();
        pack(ctx, true);
        ctx.waitTicks(3);
        String name = ctx.computeOnClient(mc -> String.valueOf(call(null, of("net.irisshaders.iris.Iris"), "getCurrentPackName")));
        boolean draws = ctx.computeOnClient(mc -> (boolean) call(call(null, of("net.irisshaders.iris.api.v0.IrisApi"), "getInstance"), of("net.irisshaders.iris.api.v0.IrisApi"), "isShaderPackInUse"));
        String line = ctx.computeOnClient(mc -> String.valueOf(call(call(null, of("net.irisshaders.iris.Iris"), "getPipelineManager"), of("net.irisshaders.iris.pipeline.PipelineManager"), "getPipelineNullable")));
        Real.must(draws && name.contains("TD Weather") && line.contains("IrisRenderingPipeline"), String.format("the pack draws: %s, %s, after %.0f s", name, line.replaceAll(".*\\.", ""), (System.nanoTime() - t) / 1e9));
    }

    /**
     * -Dtd.mountain=x,z (the summit) -Dtd.valley=x,z: the same world at a real high mountain. From the valley to the summit and back, from half way, along the ridge to the far
     * ranges; with every picture the height of the eye and what the picture's middle looks at. The near blocks reach {@link #VIEW} columns; all behind them is the distant view.
     */
    private static void mountain(ClientGameTestContext ctx, TestSingleplayerContext sp, int[] top, int[] valley) {
        double dx = top[0] - valley[0], dz = top[1] - valley[1], n = Math.hypot(dx, dz), ux = dx / n, uz = dz / n;
        int foot = Peak.ground(sp, valley[0], valley[1]);
        int[] high = Peak.highest(sp, top[0], top[1], 64);
        Proof.say(String.format(Locale.ROOT, "MOUNTAIN: summit %d m at %d %d, valley %d m at %d %d, %.1f km apart", high[2], high[0], high[1], foot, valley[0], valley[1], n / 1000));
        Proof.distance(ctx, VIEW);
        sp.getServer().runOnServer(s -> s.getPlayerList().setViewDistance(VIEW));
        double hx = valley[0] + dx * 0.55, hz = valley[1] + dz * 0.55;
        int half = Peak.ground(sp, hx, hz);
        double[] ridge = Peak.ridge(sp, high);
        double up = -Math.toDegrees(Math.atan2(high[2] - foot, n)), upHalf = -Math.toDegrees(Math.atan2(high[2] - half - 30, n * 0.45));
        // the eye in the valley: on the highest ground within 48 m, so that no bank beside it hides the mountain
        int[] stand = Peak.highest(sp, valley[0], valley[1], 48);
        String[] names = {"valley_to_the_summit", "over_the_valley", "half_way_up", "summit_to_the_valley", "along_the_ridge", "summit_from_the_air"};
        double[][] spots = {{stand[0], stand[2] + 1, stand[1], Real.turn(high[0] - stand[0], high[1] - stand[1]), up * 0.7},
                {valley[0] - ux * 600, foot + 350, valley[1] - uz * 600, Real.turn(ux, uz), -Math.toDegrees(Math.atan2(high[2] - foot - 350, n + 600)) * 0.5},
                {hx, half + 30, hz, Real.turn(ux, uz), upHalf * 0.8},
                {high[0], high[2] + 1, high[1], Real.turn(-dx, -dz), 18},
                {high[0], high[2] + 25, high[1], Real.turn(ridge[0], ridge[1]), 8},
                {high[0] - ux * 700 - uz * 500, high[2] + 260, high[1] - uz * 700 + ux * 500, Real.turn(ux * 700 + uz * 500, uz * 700 - ux * 500), 17}};
        // (the valley's floor as it is, and the direction in which most of the distance can be seen from there)
        if (Boolean.getBoolean("td.floor")) {
            names[0] = "valley_floor";
            spots[0] = new double[]{valley[0], foot + 1, valley[1], spots[0][3], 0};
        }
        // (-Dtd.eye=x,y,z,turn,tilt,field of view, or a file with one such line for each: places more, "eye", "eye_2" ..., the last)
        int fov = ctx.computeOnClient(mc -> mc.options.fov().get());
        String eye = System.getProperty("td.eye", "");
        try {
            if (eye.endsWith(".txt")) eye = java.nio.file.Files.readString(java.nio.file.Path.of(eye)).trim();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        java.util.Map<String, Integer> fields = new java.util.HashMap<>();
        for (String line : eye.split("\\R")) {
            String[] own = line.split(",");
            if (own.length != 6) continue;
            int n0 = names.length;
            names = java.util.Arrays.copyOf(names, n0 + 1);
            spots = java.util.Arrays.copyOf(spots, n0 + 1);
            names[n0] = "eye" + (fields.isEmpty() ? "" : "_" + (fields.size() + 1));
            spots[n0] = java.util.Arrays.stream(own).limit(5).mapToDouble(Double::parseDouble).toArray();
            fields.put(names[n0], Integer.parseInt(own[5].trim()));
        }
        List<String> want = List.of(System.getProperty("td.pictures", String.join(",", names)).split(","));
        boolean first = true;
        for (int i = 0; i < spots.length; i++) {
            if (!want.contains(names[i]) && !fields.containsKey(names[i])) continue;
            int field = fields.getOrDefault(names[i], fov);
            ctx.runOnClient(mc -> mc.options.fov().set(field));
            fly(ctx, sp, spots[i]);
            sp.getServer().runCommand("time set " + Real.light(ctx, spots[i][0], spots[i][2], spots[i][3]));
            Real.await(ctx, sp, (int) (Math.PI * VIEW * VIEW * 0.95));
            distant(ctx);
            if (names[i].equals("valley_floor")) {
                spots[i][3] = open(ctx, spots[i]);
                spots[i][4] = -8;
                fly(ctx, sp, spots[i]);
                sp.getServer().runCommand("time set " + Real.light(ctx, spots[i][0], spots[i][2], spots[i][3]));
                ctx.waitTicks(40);
            }
            if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("distanthorizons")) Proof.say("Distant Horizons rests, our distant view works: " + Dh.heap(ctx));
            drawn(ctx, names[i]);
            Known k = known(ctx);
            Real.must(k.ok(), "known, " + names[i] + ": " + k);
            Real.small(ctx, false);
            if (first) picture(ctx, "sodium_" + names[i], spots[i], 3);
            Real.small(ctx, true);
            if (first) packDraws(ctx);
            first = false;
            Real.small(ctx, false);
            picture(ctx, "photon_" + names[i], spots[i], LEAST);
            Real.small(ctx, true);
            walls(ctx, names[i], END);
            if (names[i].equals(System.getProperty("td.fresh"))) fresh(ctx, spots[i]);
            Proof.say(String.format(Locale.ROOT, "HEIGHTS %s: the eye at %.0f m, the summit at %d m, the valley at %d m; %.1f km from the eye to the summit, near blocks as far as %d m", names[i], spots[i][1] + 1.6, high[2], foot,
                    Math.hypot(high[0] - spots[i][0], high[1] - spots[i][2]) / 1000, VIEW * 16));
        }
    }

    /** Steps from corner to corner of the distant land steeper than 63 degrees and the highest of them; water that stands over what is beside it: how often, and the most (blocks); patches of the inner four rings that are drawn. */
    private record Walls(int steep, double step, int over, double water, int drawn) {
        @Override
        public String toString() {
            return String.format(Locale.ROOT, "%d patches of the inner four rings drawn, %d steps steeper than 63 degrees, the highest %.0f m; water more than 3 m over the land or water beside it at %d corners, at most %.1f m", drawn, steep, step, over, water);
        }
    }

    /** What the tiles say in the end, by eye. */
    private static final boolean END = true;
    private static Walls end;

    /** Looks at the rings as they are drawn now. At the end of the making it is what the ground is like; on the way there nothing may be higher. */
    private static Walls walls(ClientGameTestContext ctx, String name, boolean finished) {
        Object[] rings = ctx.computeOnClient(mc -> {
            Object l = get(null, view(), "land");
            return l == null ? new Object[0] : ((Object[]) get(l, l.getClass(), "rings")).clone();
        });
        int steep = 0, over = 0, drawn = 0, n = 513;
        double step = 0, water = 0;
        for (int r = 0; r < Math.min(4, rings.length); r++) {
            Class<?> c = rings[r].getClass();
            float[] h = (float[]) get(rings[r], c, "height"), w = (float[]) get(rings[r], c, "water");
            boolean[] whole = (boolean[]) get(rings[r], c, "whole");
            double cell = (double) get(rings[r], c, "cell");
            for (int p = 0; p < 256; p++) {
                if (!whole[p]) continue;
                drawn++;
                for (int i = p / 16 * 32; i < p / 16 * 32 + 32; i++) {
                    for (int j = p % 16 * 32; j < p % 16 * 32 + 32; j++) {
                        int k = i * n + j;
                        for (int q : new int[]{k + 1, k + n}) {
                            double d = Math.abs(h[q] - h[k]);
                            if (d > 2 * cell) steep++;
                            step = Math.max(step, d);
                            // (the sheet's height where it is seen, against the higher of land and water at the next corner)
                            double a = w[k] > h[k] ? w[k] - Math.max(h[q], w[q]) : 0, b = w[q] > h[q] ? w[q] - Math.max(h[k], w[k]) : 0, m = Math.max(a, b);
                            if (m > 3) over++;
                            water = Math.max(water, m);
                        }
                    }
                }
            }
        }
        Walls now = new Walls(steep, step, over, water, drawn);
        if (finished) {
            end = now;
            Real.must(drawn > 100, "GROUND, " + name + ", all made that can be: " + now);
        }
        return now;
    }

    /** The turn at which most of the distant land can be seen from an eye: by rays over the rings, up to 25 degrees over the horizon. */
    private static double open(ClientGameTestContext ctx, double[] p) {
        Object[] rings = ctx.computeOnClient(mc -> {
            Object l = get(null, view(), "land");
            return ((Object[]) get(l, l.getClass(), "rings")).clone();
        });
        double best = -1, turn = 0, far = 0;
        for (int d = 0; d < 360; d += 10) {
            double sum = 0, most = 0;
            for (double e = 0; e < 25; e += 0.5) {
                double x = -Math.sin(Math.toRadians(d)), z = Math.cos(Math.toRadians(d)), up = Math.tan(Math.toRadians(e));
                for (double q = 30; q < 40_000; q *= 1.02) {
                    float h = Float.NaN;
                    for (Object r : rings) {
                        double cell = (double) get(r, r.getClass(), "cell");
                        int i = (int) Math.floor((p[2] + z * q) / cell) - (int) get(r, r.getClass(), "i0"), j = (int) Math.floor((p[0] + x * q) / cell) - (int) get(r, r.getClass(), "j0");
                        if (i < 0 || j < 0 || i > 512 || j > 512) continue;
                        h = ((float[]) get(r, r.getClass(), "height"))[i * 513 + j];
                        break;
                    }
                    if (Float.isNaN(h) || p[1] + 1.6 + up * q > h) continue;
                    sum += Math.min(q, 12_000);
                    most = Math.max(most, q);
                    break;
                }
            }
            if (sum > best) {
                best = sum;
                turn = d;
                far = most;
            }
        }
        Proof.say(String.format(Locale.ROOT, "OPEN: most is seen at turn %.0f, land as far as %.1f km", turn, far / 1000));
        return turn;
    }

    /** The distant land from nothing, as somebody sees it who comes to a place: held at four stages for a picture, looked at all the way. */
    private static void fresh(ClientGameTestContext ctx, double[] spot) {
        Walls whole = end;
        FarGate.FINEST.set(0);
        FarGate.finest = 0;
        FarGate.smooth = FarGate.rest = false;
        ctx.runOnClient(mc -> {
            Object l = get(null, view(), "land");
            call0(l, "stop");
            set(view(), "land", null);
        });
        Walls worst = new Walls(0, 0, 0, 0, 0);
        int looked = 0;
        String[] stages = {"only_rough_cells", "smooth_ground", "4_fine_tiles", "all_that_can_be"};
        for (int s = 0; s < stages.length; s++) {
            if (s == 1) FarGate.smooth = true;
            if (s == 2) FarGate.finest = 4;
            if (s == 3) FarGate.open();
            long t = System.nanoTime(), still = t;
            int before = -1;
            Real.small(ctx, true);
            while (System.nanoTime() - still < (s == 0 ? 25 : s == 3 ? 30 : 20) * 1_000_000_000L && System.nanoTime() - t < 600_000_000_000L) {
                ctx.waitTicks(4);
                Walls w = walls(ctx, "", false);
                looked++;
                worst = new Walls(Math.max(worst.steep, w.steep), Math.max(worst.step, w.step), Math.max(worst.over, w.over), Math.max(worst.water, w.water), Math.max(worst.drawn, w.drawn));
                int made = ctx.computeOnClient(mc -> {
                    Object l = get(null, view(), "land");
                    return l == null ? -1 : (int) get(l, l.getClass(), "made") + ((Map<?, ?>) get(l, l.getClass(), "none")).size();
                });
                if (made != before) still = System.nanoTime();
                before = made;
            }
            Proof.say("ON THE WAY, " + stages[s] + ": " + land(ctx) + "; " + walls(ctx, "", false));
            Real.small(ctx, false);
            picture(ctx, "fresh_" + s + "_" + stages[s], spot, LEAST);
        }
        FarGate.open();
        Real.small(ctx, true);
        Real.must(looked > 50 && worst.drawn > 100 && worst.step <= whole.step * 1.02 + 1 && worst.water <= whole.water + 1, "no wall on the way there, looked at " + looked + " times: the worst of each " + worst + "; at the end " + whole);
    }

    private static void call0(Object of, String method) {
        try {
            Method m = of.getClass().getDeclaredMethod(method);
            m.setAccessible(true);
            m.invoke(of);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void set(Class<?> c, String field, Object to) {
        try {
            Field f = c.getDeclaredField(field);
            f.setAccessible(true);
            f.set(null, to);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** As a player comes in: the pack is in use on the title screen already, without the distant view, and has to have it in the world. */
    private static void again(ClientGameTestContext ctx, net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave save, boolean dh) {
        ctx.waitTicks(5);
        Proof.say("on the title screen: packs were told of a distant view: " + ctx.computeOnClient(mc -> get(null, view(), "told")));
        long t = System.nanoTime();
        try (TestSingleplayerContext sp = save.open()) {
            if (dh) Dh.rests("opened again, the pack in use");
            ctx.waitTicks(100);
            boolean told = ctx.computeOnClient(mc -> (boolean) get(null, view(), "told"));
            Real.must(told, String.format("opened again, the pack in use: it was told of the distant view (%.0f s after the click)", (System.nanoTime() - t) / 1e9));
            distant(ctx);
            if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("distanthorizons")) Proof.say("Distant Horizons rests, our distant view works: " + Dh.heap(ctx));
            Real.small(ctx, false);
            picture(ctx, "opened_again", new double[]{0, 0, 0, 0, 0}, LEAST);
            Real.small(ctx, true);
            ends(ctx);
        }
        ctx.waitTicks(20);
    }

    private static void ends(ClientGameTestContext ctx) {
        Proof.say("distant land at the end: " + land(ctx) + "; " + heap());
        boolean broken = ctx.computeOnClient(mc -> (boolean) get(null, view(), "broken") || (boolean) get(null, view(), "failed"));
        Real.must(!broken, "the distant view has not switched itself off");
        boolean draws = ctx.computeOnClient(mc -> (boolean) call(call(null, of("net.irisshaders.iris.api.v0.IrisApi"), "getInstance"), of("net.irisshaders.iris.api.v0.IrisApi"), "isShaderPackInUse"));
        Real.must(draws, "the pack still draws at the end");
    }

    private static Class<?> view() {
        return of("com.github.xandergos.terraindiffusionmc.client.far.FarView");
    }

    private static void pack(ClientGameTestContext ctx, boolean on) {
        ctx.runOnClient(mc -> {
            Object api = call(null, of("net.irisshaders.iris.api.v0.IrisApi"), "getInstance");
            Object config = call(api, of("net.irisshaders.iris.api.v0.IrisApi"), "getConfig");
            Class<?> c = of("net.irisshaders.iris.api.v0.IrisApiConfig");
            if ((boolean) call(config, c, "areShadersEnabled") != on) call(config, c, "setShadersEnabledAndApply", on);
        });
    }

    /** A section that the rays meet is taken from Sodium behind the window's back: both looks have to tell, and be content once it is given back. */
    private static void planted(ClientGameTestContext ctx) {
        Met m = rays(ctx);
        long s = m.sections.stream().filter(q -> !m.undrawn.contains(q)).findFirst().orElseThrow();
        int x = SectionPos.x(s), y = SectionPos.y(s), z = SectionPos.z(s);
        Class<?> c = of(SODIUM + "chunk.RenderSectionManager");
        ctx.runOnClient(mc -> call(manager(), c, "onSectionRemoved", x, y, z));
        ctx.waitTicks(3);
        Known k = known(ctx);
        boolean rays = rays(ctx).undrawn.equals(Set.of(s)), told = k.missing == 1 && !k.ok();
        ctx.runOnClient(mc -> call(manager(), c, "onSectionAdded", x, y, z));
        ctx.waitTicks(3);
        made(ctx, 60);
        boolean again = known(ctx).ok() && rays(ctx).undrawn.isEmpty();
        Real.must(rays && told && again, "planted: a section taken away " + SectionPos.of(s).toShortString() + ": the rays " + (rays ? "tell" : "DO NOT TELL") + ", the count " + (told ? "tells" : "DOES NOT TELL") + ", given back it is " + (again ? "" : "NOT ") + "drawn again");
    }

    static String land(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> {
            Object l = get(null, view(), "land");
            if (l == null) return "none";
            Class<?> c = l.getClass();
            Map<?, ?> tiles = (Map<?, ?>) get(l, c, "tiles");
            int[] levels = new int[9];
            for (Object id : new ArrayList<>(tiles.keySet())) levels[(int) ((Long) id >>> 56) & 15]++;
            int lacked = -1;   // (a store that does not write down what it lacks)
            try {
                lacked = ((Set<?>) MemoryTileStore.class.getField("LACKED").get(null)).size();
            } catch (ReflectiveOperationException e) {
                // (as said)
            }
            return String.format("%s tiles made, %s to go, %d could not be made for want of %d windows of the models; by level: 30 m %d, 60 m %d, 120 m %d, 240 m %d, coarse cells %d; gave way %s times",
                    get(l, c, "made"), get(l, c, "missing"), ((Map<?, ?>) get(l, c, "none")).size(), lacked, levels[0], levels[1], levels[2], levels[3], levels[8], get(l, c, "gaveWay"));
        });
    }

    /** Waits until the distant land has all the tiles it can have, as long as new ones come: at most 20 minutes, at most 5 without a new one. */
    private static void distant(ClientGameTestContext ctx) {
        long t = System.nanoTime(), last = t, said = t;
        int made = -1, missing = -1;
        while (true) {
            int[] now = ctx.computeOnClient(mc -> {
                Object l = get(null, view(), "land");
                return l == null ? new int[]{-1, -1} : new int[]{(int) get(l, l.getClass(), "made") + ((Map<?, ?>) get(l, l.getClass(), "none")).size(), (int) get(l, l.getClass(), "missing")};
            });
            long n = System.nanoTime();
            if (now[0] > made) last = n;
            made = now[0];
            missing = now[1];
            boolean end = made > 0 && missing == 0 || n - last > 300_000_000_000L || n - t > 1_200_000_000_000L;
            if (end || n - said > 60_000_000_000L) {
                Proof.say(String.format("distant land after %.0f s: %s", (n - t) / 1e9, made < 0 ? "none" : land(ctx)));
                said = n;
            }
            if (end) break;
            ctx.waitTicks(5);
        }
        int real = made < 0 ? 0 : ctx.computeOnClient(mc -> {
            Object l = get(null, view(), "land");
            int k = 0;
            for (Object id : new ArrayList<>(((Map<?, ?>) get(l, l.getClass(), "tiles")).keySet())) if (((Long) id >>> 56 & 15) == 0) k++;
            return k;
        });
        Real.must(missing == 0 && real >= 9, "the distant land is there: " + real + " tiles of real ground at 30 m, " + missing + " still to go");
    }

    /** The height of the distant land at a block (m), from the finest tile there is; NaN where there is none. */
    private static double height(Map<?, ?> tiles, double pixel, double x, double z) {
        for (int level : new int[]{0, 1, 2, 3, 8}) {
            var any = tiles.isEmpty() ? null : (com.github.xandergos.terraindiffusionmc.far.FarTile) tiles.get(id(level, x, z, pixel));
            if (any == null) continue;
            double c = pixel * (1 << level), w = c * any.side();
            int i = (int) Math.floorMod((long) Math.floor(z / c), (long) any.side()), j = (int) Math.floorMod((long) Math.floor(x / c), (long) any.side());
            return any.metres()[i * any.side() + j];
        }
        return Double.NaN;
    }

    private static long id(int level, double x, double z, double pixel) {
        double w = pixel * (1 << level) * com.github.xandergos.terraindiffusionmc.explorer.FarGround.side(level);
        return (long) level << 56 ^ ((int) Math.floor(z / w) & 0xfffffffL) << 28 ^ (int) Math.floor(x / w) & 0xfffffffL;
    }

    /**
     * On dry ground near the water, the eye at a man's height, towards the highest land that can be seen from there: of the points that no nearer land hides (the Earth's roundness taken off), the highest over
     * the sea. Of the places within 240 m the one that sees the highest; blocks and trees in the way are looked for with a ray.
     */
    private static double[] highest(ClientGameTestContext ctx, double[] beach) {
        double[] best = ctx.computeOnClient(mc -> {
            Object l = get(null, view(), "land");
            if (l == null) return null;
            Map<?, ?> tiles = (Map<?, ?>) get(l, l.getClass(), "tiles");
            double pixel = (double) get(l, l.getClass(), "pixel");
            double[] b = null;
            int[] rows = new int[3];
            for (int i = -240; i <= 240; i += 40) for (int j = -240; j <= 240; j += 40) {
                double ex = beach[0] + i, ez = beach[2] + j;
                com.github.xandergos.terraindiffusionmc.world.TerrainDiffusionDensityFunction.column((int) ex, (int) ez, rows);
                if (rows[0] < 0 || !mc.level.getChunkSource().hasChunk((int) ex >> 4, (int) ez >> 4)) continue;
                double ground = mc.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, (int) ex, (int) ez), eye = ground + 1.62;
                for (int d = 0; d < 720; d++) {
                    double a = Math.toRadians(d / 2.0), dx = -Math.sin(a), dz = Math.cos(a), top = Math.tan(Math.toRadians(-1));
                    for (double r = 400; r < 60_000; r += Math.max(30, r / 200)) {
                        double h = height(tiles, pixel, ex + dx * r, ez + dz * r);
                        if (Double.isNaN(h)) continue;
                        double slope = (h - r * r / 2 / 6_371_000 - eye) / r;
                        if (slope <= top) continue;
                        top = slope;
                        if (b != null && h <= b[5]) continue;
                        Vec3 from = new Vec3(ex + 0.5, eye, ez + 0.5), to = from.add(dx * 160, slope * 160 + 2, dz * 160);
                        if (mc.level.clip(new ClipContext(from, to, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, CollisionContext.empty())).getType() == HitResult.Type.BLOCK) continue;
                        b = new double[]{ex, ground, ez, d / 2.0, -Math.toDegrees(Math.atan(slope)), h, r, Math.toDegrees(Math.atan(slope))};
                    }
                }
            }
            return b;
        });
        if (best == null) {
            Real.must(false, "highest land in sight: none found");
            return null;
        }
        Proof.say(String.format(Locale.ROOT, "highest land in sight from the ground within 240 m of the beach: %.0f m high, %.1f km away, %.2f degrees over the horizon's plane, seen from %.0f %.0f %.0f, turn %.1f", best[5], best[6] / 1000, best[7], best[0], best[1], best[2], best[3]));
        return best;
    }

    private static void picture(ClientGameTestContext ctx, String name, double[] p, int least) {
        long t = System.nanoTime();
        int n = 0;
        ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(false));
        while (n < least || n < WANTED && System.nanoTime() - t < LONGEST * 1_000_000_000L) {
            ctx.waitTicks(1);
            n++;
        }
        double s = (System.nanoTime() - t) / 1e9;
        Proof.say("picture " + ctx.takeScreenshot("photon_" + Real.clock() + "_view" + VIEW + "_" + name) + String.format(Locale.ROOT, " from %.0f %.0f %.0f, turn %.0f, tilt %.0f, after %d pictures of %.1f s; %s", p[0], p[1], p[2], p[3], p[4], n, s / n, land(ctx)));
    }

    private Photon() {
    }
}
