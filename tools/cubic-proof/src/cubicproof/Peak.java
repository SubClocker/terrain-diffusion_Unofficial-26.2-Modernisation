package cubicproof;

import com.github.xandergos.terraindiffusionmc.client.shader.WeatherShaderBridge;
import com.github.xandergos.terraindiffusionmc.cubic.MetreClouds;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CloudStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * -Dtd.run=peak -Dtd.spawn=x,z (the summit) -Dtd.valley=x,z -Dtd.point=metres of the model's 30 m point there -Dtd.target=metres that the planet wants for
 * that cell of 7.7 km: a real high mountain in a metre world. On its summit, once down its slope with stops, in its valley, and opened again.
 */
final class Peak {
    private static final int VIEW = Integer.getInteger("td.view", 12), R = 4, STOPS = Integer.getInteger("td.stops", 8);
    /** Metres a second between the stops. */
    private static final double SPEED = 20;
    /** The highest block may be so many metres off the model's 30 m point: what the mod's own relief between the points may do. */
    private static final int OFF = 40;
    private static final String CHECKS = "scale; summit and the model's point; ground and rock at every stop; drawn at every stop; clouds at three places; temperature with height; snow line; drawn, the pictures; walking, flying, digging, building in the valley and on the summit; monsters and animals; none of the game's buildings; memory and files; after loading, all columns; shaft, pillar and torch after loading";
    /** Only the summit: no way down, no valley, no hard end. */
    private static final boolean SHORT = Boolean.getBoolean("td.short");
    /** Without the way down: summit, valley, animals where there is grass (-Dtd.meadow=x,z), the summit again, hands, opened again, the hard end. */
    private static final boolean HANDS = Boolean.getBoolean("td.hands");
    private static volatile int came;
    private static volatile double nearest;

    /** One stop: the height, the year's mean, the warmest month, what covers the ground (shares), the snow line and the tree line for this climate. */
    private record Stop(String name, int height, double year, double warmest, double white, double rock, double green, double wood, double flat, double flatWhite, double snowline, double treeline) {
    }

    static void run(ClientGameTestContext ctx) {
        LinkCheck.keptWindows();
        Worlds.clocks(ctx);
        Waits.ticks(50);
        ClientChunkEvents.CHUNK_LOAD.register((l, c) -> came++);
        Proof.say("checks to come: " + (SHORT ? "scale; summit and the model's point; ground, rock and what is drawn there; clouds; drawn, the pictures; digging and building on the summit; monsters; none of the game's buildings; memory and files; after loading, all columns; shaft, pillar and torch after loading" : CHECKS));
        int[] top = place("td.spawn"), valley = place("td.valley");
        ctx.runOnClient(mc -> mc.options.renderDistance().set(5));
        java.nio.file.Path save;
        Map<Long, SavedColumns.Column> last;
        Hands.Done low, up;
        long t = System.nanoTime();
        Real.small(ctx, true);
        try (TestSingleplayerContext sp = Proof.create(ctx, "terrain-diffusion-mc:metre_land", System.getProperty("td.seed"), () -> ContinentSize.setPending(ContinentSize.EARTH), s -> s.setGenerateStructures(true))) {
            Proof.say(String.format("the world is there after %.0f s; scale %d", (System.nanoTime() - t) / 1e9, WorldScaleManager.getCurrentScale()));
            Real.game = sp;
            Real.must(WorldScaleManager.getCurrentScale() == WorldScaleManager.METRE, "scale: the world knows that it is one of 1 block = 1 metre");
            save = sp.getWorldSave().getSaveDirectory();
            Worlds.quiet(sp);
            for (String c : new String[]{"time set noon", "weather clear", "gamemode spectator @a"}) sp.getServer().runCommand(c);
            int[] high = highest(sp, top[0], top[1], 64);
            double point = Double.parseDouble(System.getProperty("td.point", "NaN")), target = Double.parseDouble(System.getProperty("td.target", "NaN"));
            Proof.say(String.format(Locale.ROOT, "SUMMIT: highest ground within 64 m of the model's highest point is %d m at %d %d; the model's own 30 m point there %.0f m; the planet's target for the cell of 7.7 km %.0f m", high[2], high[0], high[1], point, target));
            Real.must(Math.abs(high[2] - point) <= OFF, String.format(Locale.ROOT, "summit and the model's point: %+.0f m apart, at most %d are allowed", high[2] - point, OFF));
            List<Stop> stops = new ArrayList<>();
            at(ctx, sp, high[0], high[1], "summit", stops);
            float sheet = clouds(ctx, sp, "summit");
            Real.clouds = CloudStatus.FANCY; // as a player has them
            double[] ridge = ridge(sp, high), down = new double[]{valley[0] - high[0], valley[1] - high[1]};
            double n = Math.hypot(down[0], down[1]);
            if (SHORT) {
                double ux = down[0] / n, uz = down[1] / n, bx = high[0] + 130 * ux, bz = high[1] + 130 * uz;
                int below = ground(sp, bx, bz);
                Proof.say(String.format(Locale.ROOT, "HEIGHTS: summit %d m, 130 m along the way down %d m, 180 m from the summit all round: %s m", high[2], below, round(sp, high, 180)));
                Real.views(ctx, sp, Real.lit(ctx, new double[][]{
                        {high[0], high[2] + 1, high[1], Real.turn(ux, uz), 14}, {high[0], high[2] + 1, high[1], Real.turn(-ux, -uz), 14},
                        {high[0] - 90 * ridge[0], high[2] + 28, high[1] - 90 * ridge[1], Real.turn(ridge[0], ridge[1]), 18},
                        {high[0] - 90 * ridge[0], sheet + 40, high[1] - 90 * ridge[1], Real.turn(ridge[0], ridge[1]), Math.toDegrees(Math.atan2(sheet + 40 - high[2], 90))},
                        {bx, below + 1, bz, Real.turn(-ux, -uz), -0.8 * Math.toDegrees(Math.atan2(high[2] - below, 130))}}), new String[]{"summit_towards_the_valley", "summit_the_other_way", "over_the_summit", "from_40_over_the_clouds", "from_below_up"}, VIEW);
            } else if (!HANDS) Real.views(ctx, sp, Real.lit(ctx, new double[][]{{high[0], high[2] + 1, high[1], Real.turn(down[0], down[1]), 14},
                    {high[0] - 70 * ridge[0], Math.max(high[2], ground(sp, high[0] - 70 * ridge[0], high[1] - 70 * ridge[1])) + 14, high[1] - 70 * ridge[1], Real.turn(ridge[0], ridge[1]), 12},
                    {high[0] - 90 * ridge[0], sheet + 40, high[1] - 90 * ridge[1], Real.turn(ridge[0], ridge[1]), Math.toDegrees(Math.atan2(sheet + 40 - high[2], 90))}}), new String[]{"summit", "along_the_ridge", "from_40_over_the_clouds"}, VIEW);
            // once down the slope: from stop to stop at a steady pace, 40 m over the ground
            Proof.distance(ctx, 5);
            sp.getServer().runOnServer(s -> s.getPlayerList().setViewDistance(5));
            double flown = 0, seconds = 0;
            int columns = 0;
            for (int k = 1; k <= (SHORT || HANDS ? 0 : STOPS); k++) {
                double x0 = high[0] + down[0] * (k - 1) / STOPS, z0 = high[1] + down[1] * (k - 1) / STOPS;
                int c = came;
                long s = System.nanoTime();
                double near = fly(ctx, sp, x0, z0, down[0] / n, down[1] / n, n / STOPS);
                double took = (System.nanoTime() - s) / 1e9;
                flown += n / STOPS;
                seconds += took;
                columns += came - c;
                Proof.say(String.format(Locale.ROOT, "slope %d of %d: %.0f m in %.0f s, %d columns came; nearest missing column %s", k, STOPS, n / STOPS, took, came - c, near >= 80 ? "none within 80 m" : String.format("%.0f m", near)));
                at(ctx, sp, (int) Math.round(high[0] + down[0] * k / STOPS), (int) Math.round(high[1] + down[1] * k / STOPS), k == STOPS ? "valley" : "slope " + k, stops);
                if (k == STOPS / 2) clouds(ctx, sp, "half way down");
            }
            if (HANDS) at(ctx, sp, valley[0], valley[1], "valley", stops);
            if (!SHORT) {
            if (!HANDS) Proof.say(String.format(Locale.ROOT, "SLOPE: %.0f m along, %d m down, %d columns in %.0f s, %.3f s a column in this run (no measure of speed: %s)", flown, stops.get(0).height - stops.get(stops.size() - 1).height, columns, seconds, seconds / Math.max(1, columns), Arrived.load()));
            clouds(ctx, sp, "valley");
            // from the valley up: at eye height, to the middle between the foot and what can be seen of the slope
            double[] eye = bare(sp, valley);
            Proof.say(String.format(Locale.ROOT, "VALLEY PICTURE: from the ground at %.0f m, %.0f plants within 6 m; the land rises %.0f m within %.0f m that way", eye[1], eye[5], eye[6], eye[7]));
            Real.views(ctx, sp, Real.lit(ctx, new double[][]{{eye[0], eye[1], eye[2], eye[3], eye[4]}}), new String[]{"from_the_valley_up"}, VIEW);
            judge(stops);
            // with keys and hands, and what comes by itself; the valley first, the player is there
            }
            low = SHORT ? null : Hands.work(ctx, sp, valley[0], valley[1], "valley");
            if (!SHORT) {
                if (Boolean.getBoolean("td.nolife")) Proof.say("NOT COMPARED: monsters and animals, by order");
                else if (System.getProperty("td.meadow") != null) {
                    int[] m = place("td.meadow");
                    Real.stand(ctx, sp, m[0], m[1]);
                    Life.come(ctx, sp, "on the grass " + ground(sp, m[0], m[1]) + " m high");
                } else Life.come(ctx, sp, "valley");
                Real.stand(ctx, sp, high[0], high[1]);
                // back at the first place: all columns of the view have to come again
                long back = System.nanoTime();
                int want = (int) (Math.PI * VIEW * VIEW * 0.95);
                Proof.distance(ctx, VIEW);
                sp.getServer().runOnServer(s -> s.getPlayerList().setViewDistance(VIEW));
                int have = Real.await(ctx, sp, want);
                Real.must(have >= want, String.format(Locale.ROOT, "back at the first place: %d columns stand round the player, %d are asked for, after %.0f s", have, want, (System.nanoTime() - back) / 1e9));
                Proof.distance(ctx, 5);
                sp.getServer().runOnServer(s -> s.getPlayerList().setViewDistance(5));
            }
            up = Hands.work(ctx, sp, high[0], high[1], "summit");
            if (SHORT) Life.come(ctx, sp, "summit", false);
            String sets = sp.getServer().computeOnServer(s -> {
                StringBuilder b = new StringBuilder();
                for (var q : s.overworld().getChunkSource().getGeneratorState().possibleStructureSets()) b.append(' ').append(q.unwrapKey().map(k -> k.identifier().toString()).orElse("?"));
                return b.toString();
            });
            Real.must(sets.isEmpty(), "none of the game's own buildings:" + (sets.isEmpty() ? " no kind of them is on this world's list" : sets));
            Worlds.quiet(sp);
            Proof.say(Waits.ticks());
            Real.must(Waits.byLand == 0, "no tick of the server had to wait for the land: " + Waits.byLand + " did");
            System.gc();
            Proof.say(String.format("MEMORY: %d MB of the heap used after cleaning, %d allowed, view distance %d", Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory() >> 20, Runtime.getRuntime().maxMemory() >> 20, VIEW));
            last = Real.standing(sp);
        }
        Real.written(save, last);
        var file = SavedColumns.read(save, Real.BOTTOM, Real.SECTIONS);
        try (TestSingleplayerContext sp = new net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl(ctx, save).open()) {
            Real.game = sp;
            Worlds.quiet(sp);
            var p = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).blockPosition());
            // (the player was left on the summit; what was built in the valley can be seen in the window only from there)
            Real.stand(ctx, sp, SHORT ? p.getX() : valley[0], SHORT ? p.getZ() : valley[1]);
            if (!SHORT) {
                Real.loaded(sp, save, file, file.keySet(), "after loading, all columns, in the valley");
                Hands.again(ctx, sp, low);
                Real.stand(ctx, sp, top[0], top[1]);
            }
            Real.loaded(sp, save, file, file.keySet(), "after loading, all columns, on the summit");
            Hands.again(ctx, sp, up);
            Real.named(sp, save, file);
            Real.result();
            if (System.getProperty("td.kill") != null) Kill.now(ctx, sp, save, java.nio.file.Path.of(System.getProperty("td.kill")));
        }
    }

    static int[] place(String key) {
        String[] p = System.getProperty(key).split(",");
        return new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1])};
    }

    /** A bare, level and dry spot within 64 m with something to look up at: x, y, z, turn, tilt, plants round it, how much the land rises that way and within what distance. */
    private static double[] bare(TestSingleplayerContext sp, int[] v) {
        return sp.getServer().computeOnServer(s -> {
            var l = s.overworld();
            double[] best = null;
            double most = -1e9;
            for (int x = v[0] - 64; x <= v[0] + 64; x += 4) for (int z = v[1] - 64; z <= v[1] + 64; z += 4) {
                BlockPos g = l.getHeightmapPos(Heightmap.Types.OCEAN_FLOOR, new BlockPos(x, 0, z));
                if (!l.getBlockState(g).getFluidState().isEmpty()) continue;
                int plants = 0;
                for (int i = -6; i <= 6; i++) for (int j = -6; j <= 6; j++) for (int k = 1; k <= 4; k++) if (!l.getBlockState(g.offset(i, k - 1 + (Math.abs(i) + Math.abs(j) > 3 ? 1 : 0), j)).isAir()) plants++;
                for (int a = 0; a < 360; a += 10) {
                    double dx = Math.cos(Math.toRadians(a)), dz = Math.sin(Math.toRadians(a)), up = 0, at = 40;
                    boolean open = true;
                    for (int d = 4; d <= 150; d += 4) {
                        double r = Real.top((int) Math.floor(x + dx * d), (int) Math.floor(z + dz * d)) - g.getY();
                        if (d <= 24 && r > 2) open = false;
                        if (d >= 40 && r / d > up / at) {
                            up = r;
                            at = d;
                        }
                    }
                    double tilt = Math.toDegrees(Math.atan2(up, at)), worth = tilt - plants * 0.5 - (open ? 0 : 30);
                    if (worth > most) {
                        most = worth;
                        best = new double[]{x + 0.5, g.getY(), z + 0.5, Real.turn(dx, dz), -0.6 * tilt, plants, up, at};
                    }
                }
            }
            return best;
        });
    }

    static int ground(TestSingleplayerContext sp, double x, double z) {
        return sp.getServer().computeOnServer(s -> Real.top((int) Math.floor(x), (int) Math.floor(z)));
    }

    /** Lowest and highest ground on a circle. */
    private static String round(TestSingleplayerContext sp, int[] high, int r) {
        int lo = 99_999, hi = -99_999;
        for (int a = 0; a < 360; a += 5) {
            int y = ground(sp, high[0] + r * Math.cos(Math.toRadians(a)), high[1] + r * Math.sin(Math.toRadians(a)));
            lo = Math.min(lo, y);
            hi = Math.max(hi, y);
        }
        return lo + " to " + hi;
    }

    /** x, z and height of the highest ground (the tile's) within so many metres. */
    static int[] highest(TestSingleplayerContext sp, int x, int z, int r) {
        return sp.getServer().computeOnServer(s -> {
            int[] best = {x, z, -99_999};
            for (int i = -r; i <= r; i++) for (int j = -r; j <= r; j++) {
                int y = Real.top(x + i, z + j);
                if (y > best[2]) best = new int[]{x + i, z + j, y};
            }
            return best;
        });
    }

    /** The way along which the ground stays highest over 150 m to both sides of the summit together. */
    static double[] ridge(TestSingleplayerContext sp, int[] high) {
        double[] best = {1, 0};
        double most = -1e9;
        for (int a = 0; a < 180; a += 5) {
            double dx = Math.cos(Math.toRadians(a)), dz = Math.sin(Math.toRadians(a)), sum = 0;
            for (int k = -150; k <= 150; k += 15) sum += ground(sp, high[0] + dx * k, high[1] + dz * k);
            if (sum > most) {
                most = sum;
                best = new double[]{dx, dz};
            }
        }
        // towards the higher side
        if (ground(sp, high[0] + 120 * best[0], high[1] + 120 * best[1]) < ground(sp, high[0] - 120 * best[0], high[1] - 120 * best[1])) best = new double[]{-best[0], -best[1]};
        return best;
    }

    /** Stands over a place until everything is there, and looks at it: the ground against the tile, what is drawn, the climate and the cover. */
    private static void at(ClientGameTestContext ctx, TestSingleplayerContext sp, int x, int z, String name, List<Stop> stops) {
        Real.stand(ctx, sp, x, z);
        Real.count(sp, x, z, name);
        String lacks = Sights.all(ctx, sp, name);
        Real.must(lacks.isEmpty(), "drawn at the stop, " + name + (lacks.isEmpty() ? "" : ": " + lacks));
        Stop stop = null;
        for (int i = 0; i < 60 && stop == null; i++) { // (the climate of a new place is solved beside the game)
            stop = sp.getServer().computeOnServer(s -> cover(s.overworld(), x, z, name));
            if (stop == null) ctx.waitTicks(20);
        }
        Real.must(stop != null, "the climate of " + name + " is known");
        if (stop != null) {
            stops.add(stop);
            Proof.say(String.format(Locale.ROOT, "STOP %s: ground %d m, year's mean %.1f degrees, warmest month %.1f; ground white %.0f %%, bare rock %.0f %%, green %.0f %%, trees %.1f %%; %.0f %% of it is less steep than 40 degrees, and of that %.0f %% white; the snow line of this climate lies at %.0f m, the tree line at %.0f m; %s",
                    name, stop.height, stop.year, stop.warmest, 100 * stop.white, 100 * stop.rock, 100 * stop.green, 100 * stop.wood, 100 * stop.flat, 100 * stop.flatWhite, stop.snowline, stop.treeline,
                    sp.getServer().computeOnServer(s -> {
                        BlockPos p = new BlockPos(x, Real.top(x, z), z);
                        return String.format(Locale.ROOT, "air now %.1f, today's mean %.1f; biome %s", WeatherService.temperatureAt(p), WeatherService.dayMeanTemperatureAt(p), s.overworld().getBiome(p).unwrapKey().map(k -> k.identifier().toString()).orElse("?"));
                    })));
            // (before 29 December the wind brought lowland air up here unchanged: 12.7 degrees on a summit whose warmest month has -1.9)
            double mean = sp.getServer().computeOnServer(s -> (double) WeatherService.dayMeanTemperatureAt(new BlockPos(x, Real.top(x, z), z))), half = stop.warmest - stop.year;
            Real.must(mean < stop.warmest + 8 && mean > stop.year - half - 8, String.format(Locale.ROOT, "air, %s: today's mean %.1f degrees; between the coldest month's %.1f and the warmest month's %.1f, 8 degrees of weather allowed on either side", name, mean, stop.year - half, stop.warmest));
        }
    }

    private static Stop cover(ServerLevel l, int x, int z, String name) {
        BlockPos here = new BlockPos(x, Real.top(x, z), z);
        float[] c = WeatherService.normalsAt(here);
        if (c == null) return null;
        int all = 0, white = 0, rock = 0, green = 0, wood = 0, flat = 0, flatWhite = 0;
        for (int i = -64; i < 64; i++) for (int j = -64; j < 64; j++) {
            BlockPos p = l.getHeightmapPos(Heightmap.Types.WORLD_SURFACE, new BlockPos(x + i, 0, z + j)).below();
            BlockState b = l.getBlockState(p);
            all++;
            if (b.is(BlockTags.LEAVES) || b.is(BlockTags.LOGS)) wood++;
            boolean snow = b.is(BlockTags.SNOW) || b.is(BlockTags.ICE) || b.is(Blocks.POWDER_SNOW);
            // (the tile's ground over 16 m: on what is steeper than 40 degrees no snow stays)
            if (Math.hypot(Real.top(x + i + 8, z + j) - Real.top(x + i - 8, z + j), Real.top(x + i, z + j + 8) - Real.top(x + i, z + j - 8)) / 16 < 0.84) {
                flat++;
                if (snow) flatWhite++;
            }
            // (the mod's pebbles, stones and boulders let light through as plants do: until 29 December they were counted as green)
            boolean stone = b.getBlock().builtInRegistryHolder().key().identifier().getPath().matches(".*_(pebbles|rock|boulder)");
            if (snow) white++;
            else if (b.is(BlockTags.DIRT) || b.is(Blocks.GRASS_BLOCK) || !stone && !b.canOcclude() && b.getFluidState().isEmpty()) green++;
            else if (b.getFluidState().isEmpty()) rock++;
        }
        double precip = Math.max(50, c[1]), melt = (-296 + Math.sqrt(Math.max(0, 296 * 296 - 36 * (645 - precip)))) / 18; // Ohmura and others 1992, as on the mod's map
        return new Stop(name, here.getY(), c[0], c[0] + c[2], white / (double) all, rock / (double) all, green / (double) all, wood / (double) all, flat / (double) all, flatWhite / (double) Math.max(1, flat),
                here.getY() + (c[0] + 0.9 * c[2] - melt) / 0.0065, here.getY() + (c[0] + c[2] - 10) / 0.0065);
    }

    /** The limits that were set before the run. */
    private static void judge(List<Stop> stops) {
        Stop a = stops.get(0), b = stops.get(stops.size() - 1);
        double rate = (a.year - b.year) / (a.height - b.height) * 1000;
        Real.must(a.height > b.height + 500 && rate > -9.8 && rate < -4, String.format(Locale.ROOT, "temperature with height: %.1f degrees at %d m, %.1f at %d m, %.1f a kilometre (allowed: -9.8 to -4)", a.year, a.height, b.year, b.height, rate));
        StringBuilder wrong = new StringBuilder();
        int judged = 0;
        for (Stop s : stops) {
            if (s.height > s.snowline + 300) { // far over the snow line: snow, ice or rock too steep for it
                judged++;
                if (s.green > 0.02) wrong.append(String.format("; %s, %.0f m over the snow line, is %.0f %% green", s.name, s.height - s.snowline, 100 * s.green));
                if (s.flat > 0.02 && s.flatWhite < 0.5) wrong.append(String.format("; %s, %.0f m over the snow line, is only %.0f %% white where it is less steep than 40 degrees", s.name, s.height - s.snowline, 100 * s.flatWhite));
            }
            if (s.height > s.treeline + 300) {
                judged++;
                if (s.wood > 0) wrong.append(String.format("; trees at %s, %.0f m over the tree line", s.name, s.height - s.treeline));
            }
        }
        Real.must(judged > 0 && wrong.isEmpty(), "snow line: " + judged + " stops judged" + wrong);
    }

    /** The game's flat sheet of clouds against the highest block of every column there: it must hang over all of them, or it cuts through the mountain. */
    private static float clouds(ClientGameTestContext ctx, TestSingleplayerContext sp, String name) {
        ctx.runOnClient(mc -> mc.options.cloudStatus().set(CloudStatus.FANCY));
        for (long end = System.nanoTime() + 20_000_000_000L; System.nanoTime() < end; ) ctx.waitTicks(5);
        float[] h = ctx.computeOnClient(mc -> {
            int hi = -99_999, x = mc.player.chunkPosition().x(), z = mc.player.chunkPosition().z(), r = mc.options.getEffectiveRenderDistance() + 1;
            for (int i = -r; i <= r; i++) for (int j = -r; j <= r; j++) {
                var c = mc.level.getChunkSource().getChunkNow(x + i, z + j);
                if (c != null) for (int k = 0; k < 256; k++) hi = Math.max(hi, c.getHeight(Heightmap.Types.WORLD_SURFACE, k & 15, k >> 4));
            }
            return new float[]{MetreClouds.height(192.33f), WeatherShaderBridge.baseAltitudeY(), hi};
        });
        ctx.runOnClient(mc -> mc.options.cloudStatus().set(CloudStatus.OFF));
        Real.must(h[0] > h[2] && h[0] < Math.max(h[1], h[2] + 40) + 5, String.format("clouds, %s: they hang at %.0f, the highest block there is at %.0f, the weather's base at %.0f", name, h[0], h[2], h[1]));
        return h[0];
    }

    /** So many metres along a line, 40 m over the ground, by the clock. @return how near the nearest missing column came */
    private static double fly(ClientGameTestContext ctx, TestSingleplayerContext sp, double x, double z, double dx, double dz, double far) {
        nearest = 1e9;
        long t = System.nanoTime();
        for (double s = 0; s < far; ) {
            s = Math.min(far, (System.nanoTime() - t) / 1e9 * SPEED);
            double px = x + dx * s, pz = z + dz * s;
            int y = Math.max(ground(sp, px, pz), ground(sp, px + 30 * dx, pz + 30 * dz)) + 40;
            ctx.runOnClient(mc -> {
                mc.player.setPos(px, y, pz);
                mc.player.setYRot((float) Real.turn(dx, dz));
                mc.player.setXRot(25);
                int bx = mc.player.getBlockX(), bz = mc.player.getBlockZ();
                for (int i = (bx >> 4) - 5; i <= (bx >> 4) + 5; i++) for (int j = (bz >> 4) - 5; j <= (bz >> 4) + 5; j++)
                    if (!Arrived.here(mc, i, j)) nearest = Math.min(nearest, Math.max(Math.max(0, Math.max((i << 4) - bx, bx - (i << 4) - 15)), Math.max(0, Math.max((j << 4) - bz, bz - (j << 4) - 15))));
            });
            ctx.waitTicks(1);
        }
        return nearest;
    }

    private Peak() {
    }
}
