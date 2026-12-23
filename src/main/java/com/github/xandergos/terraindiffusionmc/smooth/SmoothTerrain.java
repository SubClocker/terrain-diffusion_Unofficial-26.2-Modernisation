package com.github.xandergos.terraindiffusionmc.smooth;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import net.fabricmc.fabric.api.event.lifecycle.v1.CommonLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Smooth terrain: natural ground as one rounded surface in place of cubes. Which part of it is on, and for whom. */
public final class SmoothTerrain {
    private static final Logger LOG = LoggerFactory.getLogger(SmoothTerrain.class);

    /** Off; only drawn; drawn, and walked on. */
    public enum Mode {
        OFF, DRAWN, SOLID;

        /** By name as in the settings file; {@code other} for anything else. */
        public static Mode of(String name, Mode other) {
            for (Mode m : values()) {
                if (m.name().equalsIgnoreCase(name)) {
                    return m;
                }
            }
            return other;
        }

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Told of every changed block that may change the surface around it, on the thread that changed it. */
    @FunctionalInterface
    public interface Listener {
        void changed(Level level, int x, int y, int z);
    }

    /** On a dedicated server this comes from its settings file; the client sets its own at the start. */
    private static volatile Mode mode = Mode.of(TerrainDiffusionConfig.readString("terrain.smooth", "off"), Mode.OFF);
    private static volatile Listener listener;
    private static volatile @Nullable MinecraftServer server;
    /** On a server: the players whose game walks on the surface too. */
    private static final Set<UUID> WALKERS = ConcurrentHashMap.newKeySet();
    /** On a client: whether the server moves things on the surface. */
    private static volatile boolean serverSolid;

    private SmoothTerrain() {
    }

    public static void init() {
        CommonLifecycleEvents.TAGS_LOADED.register((registries, client) -> SmoothRules.changed());
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> LevelCells.changedChunk(level, chunk.getPos().x(), chunk.getPos().z()));
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> LevelCells.changedChunk(level, chunk.getPos().x(), chunk.getPos().z()));
        PayloadTypeRegistry.clientboundPlay().register(SmoothPayload.TYPE, SmoothPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SmoothPayload.TYPE, SmoothPayload.CODEC);
        ServerLifecycleEvents.SERVER_STARTING.register(s -> server = s);
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
            server = null;
            WALKERS.clear();
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, s) -> say(handler.player));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, s) -> WALKERS.remove(handler.player.getUUID()));
        ServerPlayNetworking.registerGlobalReceiver(SmoothPayload.TYPE, (p, context) -> {
            if (p.solid()) {
                WALKERS.add(context.player().getUUID());
            } else {
                WALKERS.remove(context.player().getUUID());
            }
        });
        if (FabricLoader.getInstance().isModLoaded("lithium")) {
            LOG.info("Smooth terrain: this mod switches off two options of Lithium, mixin.entity.collisions.movement and "
                    + "mixin.entity.collisions.intersection, because they know ground only as cubes. The rest of Lithium is not touched.");
        }
    }

    private static void say(ServerPlayer player) {
        if (ServerPlayNetworking.canSend(player, SmoothPayload.TYPE)) {
            ServerPlayNetworking.send(player, new SmoothPayload(mode == Mode.SOLID));
        }
    }

    /** What is on. In a single player's game this is one setting for the world and the picture. */
    public static Mode mode() {
        return mode;
    }

    public static void mode(Mode now) {
        mode = now;
        MinecraftServer s = server;
        if (s != null) {
            s.execute(() -> s.getPlayerList().getPlayers().forEach(SmoothTerrain::say));
        }
    }

    /** On a client: what the server said, false when there is none. */
    public static void serverSolid(boolean solid) {
        serverSolid = solid;
    }

    /** Whether this one walks on the surface. A player keeps to the cubes, and with him what he steers, if his game does not know the surface. */
    static boolean takesPart(Entity who) {
        if (who.level().isClientSide()) {
            return serverSolid;
        }
        Entity by = who instanceof ServerPlayer ? who : who.getControllingPassenger();
        return !(by instanceof ServerPlayer) || WALKERS.contains(by.getUUID());
    }

    public static void listen(Listener to) {
        listener = to;
    }

    static void tell(Level level, int x, int y, int z) {
        Listener to = listener;
        if (to != null) {
            to.changed(level, x, y, z);
        }
    }
}
