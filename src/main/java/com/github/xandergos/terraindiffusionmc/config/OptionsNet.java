package com.github.xandergos.terraindiffusionmc.config;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.world.WorldOptions;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.Commands;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The options of a server and of its world in its players' settings screens: a screen that opens asks for them, one that
 * is used asks for changes, and the answer is always what holds now. Who may change what is decided here: the options
 * file is for administrators (permission level 3), the world's own options for game masters (level 2, as the commands
 * that change them), both for the owner of a single-player world.
 */
public final class OptionsNet {
    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion-mc");
    private static final int MOST = 500, LONGEST = 1000;

    private OptionsNet() {
    }

    /** A settings screen asks what holds. */
    public record Ask() implements CustomPacketPayload {
        public static final Type<Ask> TYPE = new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "ask_options"));
        public static final StreamCodec<FriendlyByteBuf, Ask> CODEC = StreamCodec.unit(new Ask());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** A settings screen asks for new values. */
    public record Change(Map<String, String> values) implements CustomPacketPayload {
        public static final Type<Change> TYPE = new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "change_options"));
        public static final StreamCodec<FriendlyByteBuf, Change> CODEC = CustomPacketPayload.codec(
                (p, buf) -> writeMap(buf, p.values), buf -> new Change(readMap(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * What holds: whether the player may change the file and the world's options, the file's values and those that count
     * now, and the world's (empty when the world is not one of the mod's). {@code failed}: the file could not be written.
     */
    public record Values(boolean mayFile, boolean mayWorld, boolean failed, Map<String, String> saved, Map<String, String> active,
                         Map<String, String> world) implements CustomPacketPayload {
        public static final Type<Values> TYPE = new Type<>(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "options"));
        public static final StreamCodec<FriendlyByteBuf, Values> CODEC = CustomPacketPayload.codec((p, buf) -> {
            buf.writeBoolean(p.mayFile);
            buf.writeBoolean(p.mayWorld);
            buf.writeBoolean(p.failed);
            writeMap(buf, p.saved);
            writeMap(buf, p.active);
            writeMap(buf, p.world);
        }, buf -> new Values(buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), readMap(buf), readMap(buf), readMap(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Ask.TYPE, Ask.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Change.TYPE, Change.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Values.TYPE, Values.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Ask.TYPE, (payload, context) ->
                ServerPlayNetworking.send(context.player(), values(context.server(), context.player(), false)));
        ServerPlayNetworking.registerGlobalReceiver(Change.TYPE, (payload, context) ->
                ServerPlayNetworking.send(context.player(), change(context.server(), context.player(), payload.values())));
    }

    /** What holds, for this player (server thread). */
    public static Values values(MinecraftServer server, ServerPlayer player, boolean failed) {
        Map<String, String> world = new LinkedHashMap<>();
        if (WorldOptions.here(server)) for (WorldOptions.Entry e : WorldOptions.all()) world.put(e.option().key, e.get().apply(server));
        return new Values(may(server, player, true), may(server, player, false), failed, savedNow(), activeNow(), world);
    }

    /** The file's values. */
    public static Map<String, String> savedNow() {
        Map<String, String> m = new LinkedHashMap<>();
        for (ConfigOption o : ServerOptions.all()) m.put(o.key, TerrainDiffusionConfig.saved(o.key));
        return m;
    }

    /** The values that count. */
    public static Map<String, String> activeNow() {
        Map<String, String> m = new LinkedHashMap<>();
        for (ConfigOption o : ServerOptions.all()) m.put(o.key, TerrainDiffusionConfig.active(o.key));
        return m;
    }

    /** Does what the player asks for, as far as they may, and tells what holds then (server thread). */
    public static Values change(MinecraftServer server, ServerPlayer player, Map<String, String> wanted) {
        Map<String, String> file = new LinkedHashMap<>();
        boolean mayFile = may(server, player, true), mayWorld = may(server, player, false) && WorldOptions.here(server), failed = false;
        wanted.forEach((key, value) -> {
            WorldOptions.Entry e = WorldOptions.get(key);
            if (e == null) {
                if (mayFile) file.put(key, value);
                return;
            }
            String v = e.option().check(value);
            if (mayWorld && !e.fixed() && v != null && !v.equals(e.get().apply(server))) e.set().accept(server, v);
        });
        if (mayFile || mayWorld) LOG.info("{} changes options of Terrain Diffusion: {}", player.getPlainTextName(), wanted);
        try {
            TerrainDiffusionConfig.change(file);
        } catch (IOException e) {
            LOG.warn("Could not write the options of Terrain Diffusion: {}", e.toString());
            failed = true;
        }
        return values(server, player, failed);
    }

    private static boolean may(MinecraftServer server, ServerPlayer player, boolean file) {
        return server.isSingleplayerOwner(player.nameAndId())
                || Commands.hasPermission(file ? Commands.LEVEL_ADMINS : Commands.LEVEL_GAMEMASTERS).test(player.createCommandSourceStack());
    }

    private static void writeMap(FriendlyByteBuf buf, Map<String, String> m) {
        buf.writeVarInt(m.size());
        m.forEach((k, v) -> {
            buf.writeUtf(k, LONGEST);
            buf.writeUtf(v.length() > LONGEST ? v.substring(0, LONGEST) : v, LONGEST);
        });
    }

    private static Map<String, String> readMap(FriendlyByteBuf buf) {
        int n = buf.readVarInt();
        if (n < 0 || n > MOST) throw new io.netty.handler.codec.DecoderException("Too many options: " + n);
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) m.put(buf.readUtf(LONGEST), buf.readUtf(LONGEST));
        return m;
    }
}
