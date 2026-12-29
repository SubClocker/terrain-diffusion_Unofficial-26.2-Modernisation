package com.github.xandergos.terraindiffusionmc.weather.sun;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.weather.Season;
import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.github.xandergos.terraindiffusionmc.weather.core.SolarTime;
import com.github.xandergos.terraindiffusionmc.weather.core.SunModel;
import com.github.xandergos.terraindiffusionmc.weather.core.SunState;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * Server side of the climate sun (WP2 S0, D3): the mode switch (config {@code weather.sun = climate | vanilla}, per-world
 * override {@code /td-weather sun mode}), the reference position for position-free reads, the per-player
 * {@link SunPayload}, and {@code /td-weather sun} (report, mode, φ override for tests).
 */
public final class SunWorld {
    private SunWorld() {}

    private static volatile MinecraftServer server;

    /** The world's saved choice: "default" (config, climate in Terrain Diffusion worlds), "climate" or "vanilla". */
    public static final class Settings extends SavedData {
        private static final Codec<Settings> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.optionalFieldOf("mode", "default").forGetter(s -> s.mode)
        ).apply(i, Settings::new));
        public static final SavedDataType<Settings> TYPE = new SavedDataType<>(
                Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "td_sun"), Settings::new, CODEC, null);
        String mode;

        private Settings() {
            this("default");
        }

        private Settings(String mode) {
            this.mode = mode;
        }
    }

    /** Registers the payload, the lifecycle hooks, the tick and the commands (from RegionalBoot.init). */
    public static void init() {
        PayloadTypeRegistry.clientboundPlay().register(SunPayload.TYPE, SunPayload.CODEC);
        ServerLifecycleEvents.SERVER_STARTED.register(SunWorld::start);
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
            server = null;
            LocalSun.setServerClimate(false);
            SunField.reset();
            SunField.setOverride(Double.NaN);
        });
        ServerTickEvents.END_SERVER_TICK.register(SunWorld::tick);
        // the player's sun at once when they arrive, so the sky never shows vanilla's day for the first second
        ServerPlayConnectionEvents.JOIN.register((handler, sender, s) -> send(handler.getPlayer(), true));
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, from, to) -> send(player, true));
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> send(newPlayer, true));
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> dispatcher.register(
                literal("td-weather").then(literal("sun").executes(SunWorld::report)
                        .then(literal("mode").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(literal("climate").executes(c -> setMode(c, "climate")))
                                .then(literal("vanilla").executes(c -> setMode(c, "vanilla")))
                                .then(literal("default").executes(c -> setMode(c, "default"))))
                        .then(literal("phi").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(literal("auto").executes(c -> setPhi(c, Double.NaN)))
                                .then(argument("deg", DoubleArgumentType.doubleArg(-90, 90))
                                        .executes(c -> setPhi(c, DoubleArgumentType.getDouble(c, "deg"))))))));
    }

    public static double metresPerBlock() {
        return WeatherService.metresPerBlock();
    }

    private static void start(MinecraftServer s) {
        server = s;
        SunField.reset();
        com.github.xandergos.terraindiffusionmc.world.RecreatedWorld.started(s);
        optionsChanged();
    }

    /** The options of the sun were changed, or a world starts (server thread): every player gets the sun they give. Without a world nothing is to do. */
    public static void optionsChanged() {
        if (server == null) return;
        SunField.setMaxLatitude(TerrainDiffusionConfig.readDouble("weather.sun.max_latitude", SunModel.PHI_MAX));
        applyMode();
    }

    /** The mode in force: the world's choice, else config, else climate in Terrain Diffusion worlds only. */
    public static boolean climateWanted(MinecraftServer s) {
        ServerLevel ow = s.overworld();
        if (ow == null) return false;
        String mode = ow.getDataStorage().computeIfAbsent(Settings.TYPE).mode;
        if ("climate".equals(mode)) return true;
        if ("vanilla".equals(mode)) return false;
        if ("vanilla".equals(TerrainDiffusionConfig.readString("weather.sun", "climate"))) return false;
        return SeaLevelShift.isOurs(ow.getChunkSource().getGenerator());
    }

    private static void applyMode() {
        MinecraftServer s = server;
        if (s == null) return;
        boolean on = climateWanted(s);
        LocalSun.setServerClimate(on);
        ServerLevel ow = s.overworld();
        if (ow != null) {
            BlockPos sp = ow.getRespawnData().pos();
            LocalSun.setReference(ow, sp.getX() + 0.5, sp.getZ() + 0.5);
        }
        for (ServerPlayer p : s.getPlayerList().getPlayers()) send(p);
    }

    private static void tick(MinecraftServer s) {
        if (s.getTickCount() % 20 != 0) return;
        ServerLevel ow = s.overworld();
        if (ow != null && s.getTickCount() % 200 == 0) {
            BlockPos sp = ow.getRespawnData().pos();
            LocalSun.setReference(ow, sp.getX() + 0.5, sp.getZ() + 0.5);
        }
        for (ServerPlayer p : s.getPlayerList().getPlayers()) send(p);
    }

    /**
     * Works out the sun where a player is about to arrive, on a thread of its own, while the ground there is made ready: the
     * climate of 750 km around takes some tenths of a second, and the whole world stood still for it as the player came in.
     */
    public static void ahead(ServerLevel level, java.util.concurrent.CompletableFuture<net.minecraft.world.phys.Vec3> place) {
        if (!LocalSun.serverClimate() || level.dimension() != net.minecraft.world.level.Level.OVERWORLD) return;
        double mpb = metresPerBlock();
        place.thenAcceptAsync(v -> SunField.phiAndGradient(v.x * mpb, v.z * mpb), r -> {
            Thread t = new Thread(r, "sun-ahead");
            t.setDaemon(true);
            t.start();
        });
    }

    /** The player's sun, eased on the client from its previous value. */
    public static void send(ServerPlayer p) {
        send(p, false);
    }

    /**
     * The player's sun. The mode is sent in every dimension (the client applies it in the overworld only), so on return
     * from the Nether or the End the sky is not vanilla's until the next payload. Outside the overworld φ is meaningless
     * and sent with {@code snap}, as on arrival ({@code snap} true: the client takes φ at once).
     */
    public static void send(ServerPlayer p, boolean snap) {
        if (!ServerPlayNetworking.canSend(p, SunPayload.TYPE)) return;
        boolean on = LocalSun.serverClimate();
        boolean overworld = p.level().dimension() == net.minecraft.world.level.Level.OVERWORLD;
        double mpb = metresPerBlock();
        double bx = p.getX(), bz = p.getZ();
        double[] g = on && overworld ? SunField.phiAndGradient(bx * mpb, bz * mpb) : new double[]{45, 0, 0};
        ServerPlayNetworking.send(p, new SunPayload(on, (float) g[0], (float) (g[1] * mpb), (float) (g[2] * mpb), bx, bz,
                snap || !overworld));
    }

    /** The world's own choice: climate, vanilla, or default (the option {@code weather.sun}). */
    public static String mode(MinecraftServer s) {
        return s.overworld().getDataStorage().computeIfAbsent(Settings.TYPE).mode;
    }

    public static void setMode(MinecraftServer s, String mode) {
        Settings st = s.overworld().getDataStorage().computeIfAbsent(Settings.TYPE);
        st.mode = mode;
        st.setDirty();
        server = s;
        applyMode();
    }

    private static int setMode(CommandContext<CommandSourceStack> c, String mode) {
        setMode(c.getSource().getServer(), mode);
        c.getSource().sendSuccess(() -> Component.literal("Sun mode: " + mode + " -> "
                + (LocalSun.serverClimate() ? "climate sun (local day length)" : "vanilla day")), true);
        return 1;
    }

    private static int setPhi(CommandContext<CommandSourceStack> c, double deg) {
        SunField.setOverride(deg);
        MinecraftServer s = c.getSource().getServer();
        for (ServerPlayer p : s.getPlayerList().getPlayers()) send(p);
        c.getSource().sendSuccess(() -> Component.literal(Double.isNaN(deg) ? "phi_eff: from the climate"
                : "phi_eff fixed at " + SunModel.clampPhi(deg) + " deg (test override)"), true);
        return 1;
    }

    private static int report(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        ServerLevel level = src.getLevel();
        double bx = src.getPosition().x, bz = src.getPosition().z, mpb = metresPerBlock();
        long world = level.getOverworldClockTime();
        double off = LocalSun.longitudeOffsetHours(level, bx);
        long clock = SolarTime.localClock(world, off);   // local solar
        double phi = SunField.phi(bx * mpb, bz * mpb);
        double doy = Season.doyContinuous(clock);
        SunState sun = SunModel.at(clock, phi, 0);
        double half = SunModel.halfDayHours(phi, SunModel.declinationDeg(doy));
        long local = SunModel.localTimelineTicks(clock, phi);
        BlockPos pos = BlockPos.containing(src.getPosition());
        double dec = SunModel.declinationDeg(doy);
        double civil = SunModel.halfHoursAbove(SunModel.CIVIL_DEG, phi, dec);
        String txt = String.format(java.util.Locale.ROOT,
                "Sun: %s | phi %.2f deg | %s %02d:%02d solar | alt %.1f az %.0f (%s) | day %.2f h (rise %s, set %s; "
                        + "civil twilight to %.1f h) | %s | timeline tick %d (clock %d) | darken %d | %s",
                LocalSun.serverClimate() ? "climate" : "vanilla", phi, Season.format(Season.dayIndex(clock)),
                (int) sun.hourOfDay(), (int) ((sun.hourOfDay() % 1) * 60), sun.altitudeDeg(), sun.azimuthDeg(),
                SunModel.twilight(sun.altitudeDeg()).name().toLowerCase(java.util.Locale.ROOT),
                2 * half, hhmm(12 - half, half), hhmm(12 + half, half), 2 * civil, polarSpell(phi, doy),
                Math.floorMod(local, 24000L), Math.floorMod(clock, 24000L), LocalSun.skyDarken(level, pos), SunField.stats());
        src.sendSuccess(() -> Component.literal(txt), false);
        if (com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active()) {
            int zone = LocalSun.zoneOffsetHours(level, bx);
            String tz = String.format(java.util.Locale.ROOT,
                    "Longitude %.2f deg | local solar time %s (%s) | zone %s: %s | clock (longitude 0) %s, %s",
                    com.github.xandergos.terraindiffusionmc.world.WorldPlanet.longitudeDeg(bx),
                    SolarTime.formatTime(clock), SolarTime.formatOffset(off), SolarTime.formatZone(zone),
                    SolarTime.formatTime(SolarTime.localClock(world, zone)), SolarTime.formatTime(world),
                    Season.format(Season.dayIndex(world)));
            src.sendSuccess(() -> Component.literal(tz), false);
        }
        return 1;
    }

    /** "polar night: day 12 of 47" (whole days by the noon sun), or "no polar day or night" (searched a year either way). */
    static String polarSpell(double phi, double doy) {
        double today = SunModel.halfDayHours(phi, SunModel.declinationDeg(doy));
        if (today > 0 && today < 12) return "no polar day or night today";
        boolean day = today >= 12;
        int back = 0, ahead = 0;
        while (back < 366 && same(phi, doy - back - 1, day)) back++;
        while (ahead < 366 && same(phi, doy + ahead + 1, day)) ahead++;
        if (back >= 366) return day ? "polar day all year" : "polar night all year";
        return String.format(java.util.Locale.ROOT, "%s: day %d of %d", day ? "polar day" : "polar night", back + 1,
                back + ahead + 1);
    }

    private static boolean same(double phi, double doy, boolean day) {
        double d = ((doy % Season.DAYS_PER_YEAR) + Season.DAYS_PER_YEAR) % Season.DAYS_PER_YEAR;
        double h = SunModel.halfDayHours(phi, SunModel.declinationDeg(d));
        return day ? h >= 12 : h <= 0;
    }

    private static String hhmm(double h, double half) {
        if (half >= 12) return "none (midnight sun)";
        if (half <= 0) return "none (polar night)";
        int m = (int) Math.round(h * 60);
        return String.format(java.util.Locale.ROOT, "%02d:%02d", (m / 60) % 24, m % 60);
    }
}
