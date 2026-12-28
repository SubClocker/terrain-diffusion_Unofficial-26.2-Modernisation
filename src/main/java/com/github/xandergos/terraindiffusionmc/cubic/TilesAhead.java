package com.github.xandergos.terraindiffusionmc.cubic;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongPredicate;

/**
 * In a world of 1 block = 1 metre a tile of terrain is only 256 m wide, 7 seconds of gliding, and now and then one takes many seconds:
 * the first behind the edge of a river's region or of a window of the models. The columns ahead of a player would wait for it. So the
 * tiles are asked for before he comes, in the order in which he will need them: up to {@link #TILES} tiles further than the game itself
 * asks, and only once he has kept his course for {@link #STEADY} seconds, or most would be made for nothing. Only one is under way at a
 * time; what the game waits for always goes first, and when he turns, the one under way is let go.
 */
public final class TilesAhead {
    /** How many tiles ahead; how many seconds of a steady course before; how far that may turn (as a cosine: 30 degrees). */
    public static final int TILES = 2;
    static final double STEADY = 5, TURN = 0.866;
    /** How many tiles at most for one player, with those that are there already: the cache holds 64. */
    static final int MOST = 44;
    /** Columns of chunks around the view distance for which the game asks already while it makes those inside. */
    private static final int AROUND = 9;
    private static final int EVERY = 5;

    /** Where a player was, how he goes (blocks a second along x and z), his course (a direction of length 1) and since when he has kept it. */
    public record Way(double x, double z, double vx, double vz, double cx, double cz, long since, long at) {
        public static Way at(double x, double z, long now) {
            return new Way(x, z, 0, 0, 0, 0, now, now);
        }

        /** By the clock, not by ticks: tiles take their time by the clock too. */
        public Way to(double nx, double nz, long now) {
            double t = (now - at) / 1e9, dx = nx - x, dz = nz - z;
            if (t < 0.05) return this;
            if (WorldPlanet.active()) dx = WorldPlanet.wrap(dx, WorldPlanet.periodBlocks());
            // put somewhere else: no direction yet
            if (dx * dx + dz * dz > 40_000 * Math.max(1, t * t)) return at(nx, nz, now);
            double wx = 0.5 * (vx + dx / t), wz = 0.5 * (vz + dz / t), v = Math.sqrt(wx * wx + wz * wz);
            if (v >= 1 && wx * cx + wz * cz >= TURN * v) return new Way(nx, nz, wx, wz, cx, cz, since, now);
            return new Way(nx, nz, wx, wz, v < 1 ? 0 : wx / v, v < 1 ? 0 : wz / v, now, now);
        }

        double speed() {
            return Math.sqrt(vx * vx + vz * vz);
        }

        /** How many blocks ahead tiles are worth asking for: none before the course is steady, and never more than he gets to in a minute. */
        double far(int blocks) {
            return speed() < 1 || at - since < STEADY * 1e9 ? 0 : Math.min(blocks, 60 * speed());
        }
    }

    private static final Map<UUID, Way> WAYS = new HashMap<>();
    private static int turn;

    private TilesAhead() {
    }

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(TilesAhead::tick);
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            WAYS.clear();
            LocalTerrainProvider.Coming.drop();
        });
    }

    private static void tick(MinecraftServer s) {
        if (s.getTickCount() % EVERY != 0) return;
        List<ServerPlayer> players = new ArrayList<>();
        for (ServerPlayer p : s.getPlayerList().getPlayers()) if (p.level().dimension() == Level.OVERWORLD && TallWorlds.tall(p.level())) players.add(p);
        if (players.isEmpty()) {
            if (!WAYS.isEmpty()) {
                WAYS.clear();
                LocalTerrainProvider.Coming.drop();
            }
            return;
        }
        long now = System.nanoTime();
        for (ServerPlayer p : players) WAYS.compute(p.getUUID(), (k, w) -> w == null ? Way.at(p.getX(), p.getZ(), now) : w.to(p.getX(), p.getZ(), now));
        int reach = (s.getPlayerList().getViewDistance() + AROUND) * 16, size = TerrainDiffusionConfig.tileSize();
        // the one under way goes on as long as it lies on somebody's way: a step aside must not begin a long one anew each time
        int[] making = LocalTerrainProvider.Coming.at();
        if (making != null) for (ServerPlayer p : players) if (still(WAYS.get(p.getUUID()), making[0], making[1], reach + size / 2, size, TILES * size)) return;
        // one player after the other, so that a fast one does not take all the time of the thread that makes the tiles
        for (int n = 0; n < players.size(); n++) {
            Way w = WAYS.get(players.get((turn + n) % players.size()).getUUID());
            long tile = next(w, reach, size, TILES * size, MOST / players.size(), t -> LocalTerrainProvider.peekTile(x(t) * size, z(t) * size) != null);
            if (tile == NONE) continue;
            LocalTerrainProvider.Coming.ask(x(tile) * size, z(tile) * size);
            if (players.size() > 1 && s.getTickCount() % 100 == 0) turn++;
            return;
        }
        LocalTerrainProvider.Coming.drop();
    }

    public static final long NONE = Long.MIN_VALUE;

    static long tile(int x, int z) {
        return (long) x << 32 | z & 0xffffffffL;
    }

    static int x(long tile) {
        return (int) (tile >> 32);
    }

    static int z(long tile) {
        return (int) tile;
    }

    /**
     * The first tile that is missing on the way of a player who goes on as he goes now, by the time at which it comes within {@code reach}
     * of him; {@link #NONE} when nothing is missing, or he has no steady course: the game has asked for all he sees.
     */
    public static long next(Way w, int reach, int size, int blocks, int most, LongPredicate there) {
        double speed = w.speed(), way = w.far(blocks), x = w.x, z = w.z;
        if (way <= 0) return NONE;
        double vx = w.vx / speed, vz = w.vz / speed;
        List<double[]> found = new ArrayList<>();
        double ex = x + vx * way, ez = z + vz * way;
        for (int tx = (int) Math.floor((Math.min(x, ex) - reach) / size); tx * (double) size <= Math.max(x, ex) + reach; tx++)
            for (int tz = (int) Math.floor((Math.min(z, ez) - reach) / size); tz * (double) size <= Math.max(z, ez) + reach; tz++) {
                double at = when(x, z, vx, vz, way, reach, tx * (double) size, tz * (double) size, size);
                if (at >= 0) found.add(new double[]{at, tx, tz});
            }
        found.sort(java.util.Comparator.comparingDouble(f -> f[0]));
        for (int i = 0; i < Math.min(most, found.size()); i++) {
            long t = tile((int) found.get(i)[1], (int) found.get(i)[2]);
            if (!there.test(t)) return t;
        }
        return NONE;
    }

    /** Whether the tile that begins at (qx, qz) lies on a player's way. */
    public static boolean still(Way w, int qx, int qz, int reach, int size, int blocks) {
        double speed = w.speed(), dx = qx - w.x;
        if (speed < 1) return false;
        if (WorldPlanet.active()) dx = WorldPlanet.wrap(dx, WorldPlanet.periodBlocks());
        return when(0, w.z, w.vx / speed, w.vz / speed, w.far(blocks), reach, dx, qz, size) >= 0;
    }

    /** After how many blocks of the way the square from (qx, qz) comes within reach; -1 if it does not. */
    private static double when(double x, double z, double vx, double vz, double way, int reach, double qx, double qz, int size) {
        for (double d = 0; ; d = Math.min(way, d + 16)) {
            double px = x + vx * d, pz = z + vz * d;
            double dx = Math.max(0, Math.max(qx - px, px - qx - size)), dz = Math.max(0, Math.max(qz - pz, pz - qz - size));
            if (dx * dx + dz * dz <= (double) reach * reach) return d;
            if (d >= way) return -1;
        }
    }
}
