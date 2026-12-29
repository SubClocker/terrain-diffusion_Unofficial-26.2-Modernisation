package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.explorer.MapNamesPayload.Entry;
import com.github.xandergos.terraindiffusionmc.explorer.MapNamesPayload.Kind;
import com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The explorer's names of rivers, peaks, ranges, lakes, islands and seas for the players' maps. A player gets to know a
 * name by being there: a river with its water within about 100 blocks, an area by standing in it, a mountain by seeing
 * its upper part in the loaded land; the mountain's sign stands on the highest ground the player has seen of it. The
 * names are the explorer's own, renamed ones included. Kept per player in {@code terrain-diffusion/map_names}. Only for
 * players whose game can show them.
 * <p>
 * The server's thread only looks at loaded chunks; everything else is done by one background thread.
 */
public final class MapNames {
    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion");
    private static final int EVERY = 60, REST = 600, MOST = 3000, RIVER_STEP = 500, RIVER_SIGNS = 200;
    /** Reach of a summit's name about its place on the planet's grid (m): three quarters of a 23 km cell. */
    private static final double SUMMIT_REACH = 17_000;
    private static final Gson GSON = new Gson();
    private static volatile MapNames open;

    /** What is kept of a name: id and own name of the feature, where its sign stands, and that place's height (blocks). */
    private record Known(String id, Kind kind, int x, int z, int y, int height, String own) {}

    /** What the server's thread saw about a player; river: x, z, width in blocks; high: x, y, z. */
    private record Seen(UUID who, int x, int z, boolean sea, boolean land, boolean water, int[] river, int[] high, int seaLevel) {}

    private final MinecraftServer server;
    private final Path dir;
    private final Map<UUID, Map<String, Known>> known = new HashMap<>();   // the background thread's
    private final Map<Long, ExplorerRivers.Near> rivers = new HashMap<>();   // the background thread's
    private final Set<Long> asked = new HashSet<>();                       // the background thread's
    private final Set<UUID> told = ConcurrentHashMap.newKeySet(), busy = ConcurrentHashMap.newKeySet();
    private Map<String, String> renamed = Map.of();
    private boolean failed;
    private volatile boolean closed;
    private final ExecutorService work = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "terrain-map-names");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private MapNames(MinecraftServer server) {
        this.server = server;
        dir = server.getWorldPath(LevelResource.ROOT).normalize().resolve("terrain-diffusion").resolve("map_names");
    }

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(MapNamesPayload.TYPE, MapNamesPayload.CODEC);
        ServerLifecycleEvents.SERVER_STARTED.register(s -> open = new MapNames(s));
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            MapNames m = open;
            open = null;
            if (m != null) {
                m.closed = true;
                m.work.shutdown();
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            MapNames m = open;
            if (m != null && m.server == s) m.tick();
        });
    }

    // ------------------------------------------------------------------ the server's thread

    private void tick() {
        int now = server.getTickCount(), k = 0;
        if (now % EVERY == 0) told.removeIf(u -> server.getPlayerList().getPlayer(u) == null);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if ((now + 7 * k++) % EVERY != 0 || p.tickCount < 100 || !ServerPlayNetworking.canSend(p, MapNamesPayload.TYPE)) continue;
            UUID who = p.getUUID();
            if (told.add(who)) run(() -> tellAll(who));
            // (the first names wait until the land about a newcomer is through)
            if (p.tickCount < REST || p.level().dimension() != Level.OVERWORLD || !busy.add(who)) continue;
            Seen s = look(p, p.level());
            run(() -> {
                try {
                    find(s);
                } finally {
                    busy.remove(who);
                }
            });
        }
    }

    private void run(Runnable r) {
        if (closed) return;
        work.execute(() -> {
            if (closed) return;
            try {
                r.run();
            } catch (Throwable e) {
                if (!failed && !closed) LOG.warn("No names for the players' maps", e);
                failed = true;
            }
        });
    }

    private static Seen look(ServerPlayer p, ServerLevel level) {
        int px = p.getBlockX(), pz = p.getBlockZ();
        boolean onWater = water(level, px, pz), sea = onWater && ocean(level, px, pz), any = onWater;
        int[] high = null, river = null;
        List<int[]> wet = new ArrayList<>();
        int r = Math.min(10, level.getServer().getPlayerList().getViewDistance());
        for (int a = -r; a <= r; a++) for (int b = -r; b <= r; b++) {
            LevelChunk c = level.getChunkSource().getChunkNow((px >> 4) + a, (pz >> 4) + b);
            if (c == null) continue;
            int x = c.getPos().getMinBlockX() + 8, z = c.getPos().getMinBlockZ() + 8, y = c.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (high == null || y > high[1]) high = new int[]{x, y, z};
            if (Math.abs(a) > 6 || Math.abs(b) > 6) continue;
            for (int k = 0; k < 4; k++) {
                int u = x - 4 + 8 * (k & 1), v = z - 4 + 8 * (k >> 1);
                if (water(level, u, v)) wet.add(new int[]{u, v});
            }
        }
        wet.sort((u, v) -> Long.compare(far(u, px, pz), far(v, px, pz)));
        for (int k = 0; k < Math.min(3, wet.size()); k++) {
            int[] w = wet.get(k);
            any = true;
            if (ocean(level, w[0], w[1])) continue;
            int n = Math.min(Math.min(across(level, w, 1, 0), across(level, w, 0, 1)), Math.min(across(level, w, 1, 1), across(level, w, 1, -1)) * 7 / 5);
            if (river == null || n > river[2]) river = new int[]{w[0], w[1], n};
        }
        return new Seen(p.getUUID(), px, pz, sea, !onWater, any, river, high, level.getSeaLevel());
    }

    private static long far(int[] w, int x, int z) {
        long a = w[0] - x, b = w[1] - z;
        return a * a + b * b;
    }

    /** Water columns in a row through a place, at most 60 to each side. */
    private static int across(ServerLevel level, int[] w, int dx, int dz) {
        int n = 1;
        for (int s = -1; s <= 1; s += 2) for (int k = 1; k <= 60 && water(level, w[0] + s * k * dx, w[1] + s * k * dz); k++) n++;
        return n;
    }

    private static boolean water(ServerLevel level, int x, int z) {
        LevelChunk c = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        return c != null && c.getFluidState(new BlockPos(x, c.getHeight(Heightmap.Types.WORLD_SURFACE, x, z), z)).is(FluidTags.WATER);
    }

    private static boolean ocean(ServerLevel level, int x, int z) {
        LevelChunk c = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        return c != null && level.getBiome(new BlockPos(x, c.getHeight(Heightmap.Types.WORLD_SURFACE, x, z), z)).is(BiomeTags.IS_OCEAN);
    }

    // ------------------------------------------------------------------ the background thread

    private void find(Seen s) {
        Map<String, Known> mine = of(s.who);
        List<String> fresh = new ArrayList<>();
        ExplorerFeatures.Features f = null;
        try {
            f = ExplorerFeatures.get();
        } catch (java.io.IOException e) {
            // no planet's map yet: next time
        }
        Map<String, String> names = ExplorerNames.all(server);
        if (f != null) areas(s, f, names, mine, fresh);
        if (s.river != null) river(s, mine, fresh);
        if (!names.equals(renamed)) {
            renamed = names;
            for (UUID u : told) tellAll(u);
        } else if (!fresh.isEmpty()) {
            List<Entry> l = new ArrayList<>();
            for (String k : fresh) l.add(entry(k, mine.get(k)));
            tell(s.who, List.of(new MapNamesPayload(false, l)));
        }
        if (!fresh.isEmpty()) save(s.who, mine);
    }

    private static double metresPerBlock() {
        return 30.0 / WorldScaleManager.getCurrentScale();
    }

    private static void areas(Seen s, ExplorerFeatures.Features f, Map<String, String> names, Map<String, Known> mine, List<String> fresh) {
        double lat = Math.clamp(-s.z * 90.0 / WorldPlanet.poleBlocks(), -90.0, 90.0), lon = WorldPlanet.wrap(s.x * 360.0 / WorldPlanet.periodBlocks(), 360), m = metresPerBlock();
        int c = f.cellAt(lat, lon);
        if (s.land && f.land[c] >= 0) {
            ExplorerFeatures.Landmass l = f.landmasses.get(f.land[c]);
            if (l.areaKm2 >= 2000 || names.containsKey(l.fid)) area(s, l.fid, l.continent ? Kind.CONTINENT : Kind.ISLAND, l.inner != null ? l.inner : l.centroid, ExplorerFeatures.generated(l), mine, fresh);
        }
        if (s.sea && f.basin[c] >= 0) {
            ExplorerFeatures.Basin b = f.basins.get(f.basin[c]);
            if (b.areaKm2 >= 50_000 || names.containsKey(b.fid)) area(s, b.fid, Kind.SEA, b.inner != null ? b.inner : b.deepest, ExplorerFeatures.generated(b), mine, fresh);
        }
        if (s.sea) for (ExplorerFeatures.Gulf g : f.gulfs)
            if (away(s.x, s.z, g.at) * m / 1000 < Math.sqrt(g.areaKm2 / Math.PI)) area(s, g.fid, Kind.GULF, g.at, ExplorerFeatures.generated(g), mine, fresh);
        if (s.water && !s.sea && f.lake[c] >= 0) {
            ExplorerFeatures.Lake l = f.lakes.get(f.lake[c]);
            area(s, l.fid, Kind.LAKE, l.at, ExplorerFeatures.generated(l), mine, fresh);
        }
        if (s.land) for (ExplorerFeatures.Range r : f.ranges)
            if (!mine.containsKey(r.fid) && spine(s, r) * m / 1000 < Math.max(12, r.widthKm / 2)) area(s, r.fid, Kind.RANGE, r.at, ExplorerFeatures.generated(r), mine, fresh);
        if (s.high == null) return;
        // the mountain the highest ground in sight belongs to
        String id = null, own = null;
        Kind kind = Kind.PEAK;
        double best = SUMMIT_REACH / m, top = 0;
        for (ExplorerFeatures.Summit u : f.summits) {
            double d = away(s.high[0], s.high[2], u.at);
            if (d >= best) continue;
            best = d;
            id = u.fid;
            own = ExplorerFeatures.generated(u);
            top = u.at.elev();
        }
        for (ExplorerFeatures.Volcano v : f.volcanoes) {
            if (!ExplorerVolcanoes.mount(v)) continue;
            ExplorerFeatures.Place at = v.top != null ? v.top : v.at;
            double d = away(s.high[0], s.high[2], at);
            if (d >= best) continue;
            best = d;
            id = v.fid;
            own = ExplorerFeatures.generated(v);
            top = at.elev();
            kind = Kind.VOLCANO;
        }
        if (id == null || top <= 0 || (s.high[1] - s.seaLevel) * m < 0.8 * top) return;
        Known old = mine.get(id);
        if (old != null && s.high[1] < old.y + 6) return;
        put(id, new Known(id, kind, s.high[0], s.high[2], s.high[1], (int) Math.round(top), own), mine, fresh);
    }

    /** An area's name stands at its own label point when that is near, else where the player first came into it. */
    private static void area(Seen s, String id, Kind kind, ExplorerFeatures.Place at, String own, Map<String, Known> mine, List<String> fresh) {
        if (mine.containsKey(id)) return;
        boolean near = at != null && away(s.x, s.z, at) < 3000;
        put(id, new Known(id, kind, near ? s.x + (int) dx(s.x, at.x()) : s.x, near ? (int) at.z() : s.z, 0, 0, own), mine, fresh);
    }

    private static void put(String key, Known k, Map<String, Known> mine, List<String> fresh) {
        if (mine.size() >= MOST && !mine.containsKey(key)) return;
        mine.put(key, k);
        fresh.add(key);
    }

    /** The way east from x to a place of the planet's own round (blocks), the short way round. */
    private static double dx(double x, double to) {
        double p = WorldPlanet.periodBlocks(), d = to - x;
        return d - p * Math.rint(d / p);
    }

    private static double away(double x, double z, ExplorerFeatures.Place p) {
        return Math.hypot(dx(x, p.x()), p.z() - z);
    }

    /** Distance to a range's axis (blocks). */
    private static double spine(Seen s, ExplorerFeatures.Range r) {
        double best = away(s.x, s.z, r.at), a = 0, b = 0;
        if (r.spine == null) return best;
        for (int i = 0; i + 1 < r.spine.length; i += 2) {
            ExplorerFeatures.Place p = ExplorerFeatures.placeAt(r.spine[i], r.spine[i + 1], 0);
            double u = dx(s.x, p.x()), v = p.z() - s.z;
            double du = i == 0 ? 0 : u - a, dv = i == 0 ? 0 : v - b, q = du * du + dv * dv, t = q == 0 ? 0 : Math.clamp(-(a * du + b * dv) / q, 0.0, 1.0);
            best = Math.min(best, i == 0 ? Math.hypot(u, v) : Math.hypot(a + t * du, b + t * dv));
            a = u;
            b = v;
        }
        return best;
    }

    private void river(Seen s, Map<String, Known> mine, List<String> fresh) {
        double cs = HydroNetwork.CELL * (double) WorldScaleManager.getCurrentScale();
        int ci = (int) Math.floor(s.river[1] / cs), cj = (int) Math.floor(s.river[0] / cs);
        long k = ExplorerRivers.key(ci, cj);
        ExplorerRivers.Near n = rivers.get(k);
        if (n == null) {
            if (asked.size() < 4 && asked.add(k)) ExplorerRivers.near(ci, cj, got -> run(() -> {
                asked.remove(k);
                if (rivers.size() > 5000) rivers.clear();
                if (got != null) rivers.put(k, got);
            }));
            return;
        }
        // (a brook or a pond in the river's cell is not the river)
        double w = HydroNetwork.width(n.q()) / metresPerBlock();
        if (n.id().isEmpty() || s.river[2] < Math.min(40, 0.4 * w) || s.river[2] < 2 || s.river[2] > Math.max(12, 3.5 * w)) return;
        int signs = 0;
        for (Map.Entry<String, Known> e : mine.entrySet()) {
            Known o = e.getValue();
            if (o.kind != Kind.RIVER || !o.id.equals(n.id())) continue;
            if (Math.hypot(o.x - s.river[0], o.z - s.river[1]) < RIVER_STEP) return;
            signs++;
        }
        if (signs < RIVER_SIGNS) put(n.id() + "#" + signs, new Known(n.id(), Kind.RIVER, s.river[0], s.river[1], 0, 0, n.own()), mine, fresh);
    }

    private Entry entry(String key, Known k) {
        return new Entry(key, k.kind, k.x, k.z, k.height, renamed.getOrDefault(k.id, k.own));
    }

    private void tellAll(UUID who) {
        renamed = ExplorerNames.all(server);
        List<Entry> l = new ArrayList<>();
        of(who).forEach((key, k) -> l.add(entry(key, k)));
        tell(who, MapNamesPayload.whole(l));
    }

    private void tell(UUID who, List<MapNamesPayload> what) {
        if (closed) return;
        server.execute(() -> {
            ServerPlayer p = server.getPlayerList().getPlayer(who);
            if (p != null && ServerPlayNetworking.canSend(p, MapNamesPayload.TYPE)) for (MapNamesPayload m : what) ServerPlayNetworking.send(p, m);
        });
    }

    private Map<String, Known> of(UUID who) {
        return known.computeIfAbsent(who, u -> {
            Path f = dir.resolve(u + ".json");
            Map<String, Known> l = new LinkedHashMap<>();
            if (Files.isRegularFile(f)) try {
                Map<String, Known> old = GSON.fromJson(Files.readString(f), new TypeToken<LinkedHashMap<String, Known>>() {}.getType());
                if (old != null) old.forEach((k, v) -> {
                    if (k != null && v != null && v.id != null && v.kind != null && v.own != null) l.put(k, v);
                });
            } catch (Exception e) {
                LOG.warn("The names on a player's map could not be read; they begin anew", e);
            }
            return l;
        });
    }

    private void save(UUID who, Map<String, Known> mine) {
        try {
            Files.createDirectories(dir);
            Path f = dir.resolve(who + ".json"), t = dir.resolve(who + ".json.new");
            Files.writeString(t, GSON.toJson(mine));
            Files.move(t, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (java.io.IOException e) {
            if (!failed) LOG.warn("The names on a player's map could not be kept", e);
            failed = true;
        }
    }
}
