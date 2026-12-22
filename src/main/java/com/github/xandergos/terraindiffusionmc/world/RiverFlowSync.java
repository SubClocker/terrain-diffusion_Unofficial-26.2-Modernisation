package com.github.xandergos.terraindiffusionmc.world;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.hydro.RiverHydraulics;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rivers' currents for clients of a server that runs elsewhere ({@link RiverFlowPayload}): a player's movement is worked
 * out by its own client, so its client has to know the water. The server sends each player that can receive them the
 * chunks with rivers within {@link #RADIUS} chunks, nearest first and a few at a time, once each while it stays near.
 * Clients without the mod are sent nothing and are moved by nothing but vanilla's own water. The game that runs the world
 * itself (single player, a host of a LAN world) reads the terrain's tiles instead.
 */
public final class RiverFlowSync {
    static final int RADIUS = 9, PER_TICK = 6, EVERY = 5, REPORT = 100;

    private RiverFlowSync() {
    }

    // --- server ---------------------------------------------------------------------------------

    private static final Map<UUID, Set<Long>> SENT = new HashMap<>();
    /** The chunks around a player by distance. */
    private static final int[][] RING = ring();

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(RiverFlowPayload.TYPE, RiverFlowPayload.CODEC);
        ServerTickEvents.END_SERVER_TICK.register(RiverFlowSync::tick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> SENT.remove(handler.getPlayer().getUUID()));
    }

    private static int[][] ring() {
        List<int[]> l = new ArrayList<>();
        for (int x = -RADIUS; x <= RADIUS; x++) {
            for (int z = -RADIUS; z <= RADIUS; z++) if (x * x + z * z <= RADIUS * RADIUS + 1) l.add(new int[]{x, z});
        }
        l.sort(java.util.Comparator.comparingInt(a -> a[0] * a[0] + a[1] * a[1]));
        return l.toArray(new int[0][]);
    }

    /** Every how many ticks the ground around the players is looked over for missing tiles, and how far they may have come since. */
    private static final int MISSING_EVERY = 40, SETTLED = 48;
    /** Where the players were at the last look. */
    private static final Map<UUID, long[]> LAST = new HashMap<>();

    /**
     * The terrain's tiles are kept only while the game runs, and made only where new ground is: around a player in ground
     * of an earlier session the rivers would have no current and no white water, and the wind would not know the hills.
     * They are made again there, the nearest first and one at a time, but not for one who flies past.
     */
    private static void missing(ServerLevel level) {
        for (ServerPlayer p : level.players()) {
            int x = p.getBlockX(), z = p.getBlockZ();
            long[] was = LAST.put(p.getUUID(), new long[]{x, z});
            if (was != null && Math.abs(was[0] - x) + Math.abs(was[1] - z) <= SETTLED) LocalTerrainProvider.requestAround(x, z, RADIUS << 4);
        }
        if (LAST.size() > level.players().size() + 64) LAST.clear();
    }

    private static void tick(MinecraftServer server) {
        if (!RiverWater.isActive() || server.getTickCount() % EVERY != 0) return;
        ServerLevel level = server.overworld();
        if (server.getTickCount() % MISSING_EVERY == 0) missing(level);
        for (ServerPlayer p : level.players()) {
            if (server.isSingleplayerOwner(p.nameAndId()) || !ServerPlayNetworking.canSend(p, RiverFlowPayload.TYPE)) continue;
            Set<Long> sent = SENT.computeIfAbsent(p.getUUID(), k -> new HashSet<>());
            int cx = p.chunkPosition().x(), cz = p.chunkPosition().z();
            if (sent.size() > 1024) sent.removeIf(k -> Math.abs((int) (k >> 32) - cx) > RADIUS + 4 || Math.abs(k.intValue() - cz) > RADIUS + 4);
            List<RiverFlowPayload.Chunk> out = new ArrayList<>();
            for (int[] o : RING) {
                if (out.size() >= PER_TICK) break;
                int x = cx + o[0], z = cz + o[1];
                long key = (long) x << 32 | z & 0xffffffffL;
                if (sent.contains(key)) continue;
                RiverFlowPayload.Chunk c = chunk(x, z);
                if (c == null) continue;   // its tile is not at hand: later
                sent.add(key);
                if (c.level().length > 0) out.add(c);
            }
            if (!out.isEmpty() || server.getTickCount() % REPORT == 0) {
                ServerPlayNetworking.send(p, new RiverFlowPayload(TerrainDiffusionConfig.riverCurrent(),
                        RiverWater.flood(level, p.getX(), p.getZ()), TerrainDiffusionConfig.surfPush(), List.copyOf(out)));
            }
        }
    }

    private static final RiverFlowPayload.Chunk NONE = new RiverFlowPayload.Chunk(0, 0, new short[0], null, null, null);

    /** A chunk's flow; {@link #NONE} without a river in it, null while its tile is not generated. */
    private static RiverFlowPayload.Chunk chunk(int cx, int cz) {
        if (LocalTerrainProvider.peekTile(cx << 4, cz << 4) == null) return null;
        RiverWater.Flow f = new RiverWater.Flow();
        RiverFlowPayload.Chunk c = null;
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                if (!RiverWater.flow((cx << 4) + x, (cz << 4) + z, f)) continue;
                if (c == null) {
                    c = new RiverFlowPayload.Chunk(cx, cz, new short[256], new byte[256], new byte[256], new byte[256]);
                    java.util.Arrays.fill(c.level(), Short.MIN_VALUE);
                }
                int k = z * 16 + x;
                c.level()[k] = (short) f.level;
                c.depth()[k] = (byte) Math.max(1, Math.min(255, f.level - f.ground));
                c.angle()[k] = (byte) Math.floorMod(Math.round(Math.atan2(f.dz, f.dx) / (2 * Math.PI) * 256), 256);
                c.speed()[k] = RiverHydraulics.code(f.speed);
            }
        }
        return c == null ? NONE : c;
    }

    // --- client ---------------------------------------------------------------------------------

    private static final Map<Long, RiverFlowPayload.Chunk> REMOTE = new ConcurrentHashMap<>();
    private static volatile boolean remote;
    private static volatile float strength, surf;
    /** The rain's effect where this player is, as the server says every {@link #REPORT} ticks: from, to, and when it came. */
    private static volatile float floodFrom = 1f, floodTo = 1f;
    private static volatile long floodAt;
    /** Counts what came in, so users of the flow know when it changed. */
    private static volatile int revision;

    /** On a client: what the server sent. */
    public static void receive(RiverFlowPayload p) {
        strength = p.strength();
        floodFrom = remote ? remoteFlood() : p.flood();
        floodTo = p.flood();
        floodAt = System.nanoTime();
        surf = p.surf();
        for (RiverFlowPayload.Chunk c : p.chunks()) REMOTE.put((long) c.x() << 32 | c.z() & 0xffffffffL, c);
        if (!p.chunks().isEmpty()) revision++;
        if (REMOTE.size() > 4096 && !p.chunks().isEmpty()) {
            RiverFlowPayload.Chunk n = p.chunks().get(0);
            REMOTE.values().removeIf(c -> Math.abs(c.x() - n.x()) > 32 || Math.abs(c.z() - n.z()) > 32);
        }
        remote = true;
    }

    /** On a client: the server is left. */
    public static void reset() {
        remote = false;
        REMOTE.clear();
        floodFrom = floodTo = 1f;
        strength = surf = 0f;
        revision++;
    }

    static boolean hasRemote() {
        return remote;
    }

    public static float remoteStrength() {
        return strength;
    }

    /** The last two reports, one running into the other, so the current does not jump. */
    static float remoteFlood() {
        float t = Math.min(1f, (System.nanoTime() - floodAt) / (REPORT * 5e7f));
        return floodFrom + (floodTo - floodFrom) * t;
    }

    /** How far the surf moves the player: this game's setting while it runs the world, else what the server said (0: nothing). */
    public static float surfPush() {
        return RiverWater.isActive() ? TerrainDiffusionConfig.surfPush() : remote ? surf : 0f;
    }

    /** Discharge over the mean around the player, on either side. */
    public static float floodAt(Level level, double x, double z) {
        return RiverWater.isActive() ? RiverWater.flood(level, x, z) : remoteFlood();
    }

    public static int revision() {
        return revision;
    }

    static boolean remoteFlow(int x, int z, RiverWater.Flow out) {
        if (!remote) return false;
        RiverFlowPayload.Chunk c = REMOTE.get((long) (x >> 4) << 32 | (z >> 4) & 0xffffffffL);
        if (c == null) return false;
        int k = (z & 15) * 16 + (x & 15);
        if (c.level()[k] == Short.MIN_VALUE || c.speed()[k] == 0) return false;
        double a = (c.angle()[k] & 0xff) / 256.0 * 2 * Math.PI;
        out.dx = (float) Math.cos(a);
        out.dz = (float) Math.sin(a);
        out.speed = RiverHydraulics.speed(c.speed()[k]);
        out.level = c.level()[k];
        out.ground = out.level - (c.depth()[k] & 0xff);
        out.flood = 1f;
        return true;
    }
}
