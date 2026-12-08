package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.body.ClothingTable;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.weather.core.WindHazard;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * {@code /td-weather hazard}: the wind hazards (#74) where the player stands: the felt wind and its Beaufort number,
 * what it does to movement, what blows (rain, snow, blowing snow, sand, dust), the eye protection and the predicted
 * sting facing into the wind, side-on and with the back to it. {@code /td-weather hazard test <m/s> [fromDeg]
 * [seconds]} (operators) forces a felt wind on the caller for testing in calm weather; {@code hazard test clear}
 * ends it.
 */
public final class WindHazardCommands {
    private WindHazardCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> node() {
        return literal("hazard").executes(c -> show(c.getSource(), c.getSource().getPlayerOrException()))
                .then(literal("test").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(WindHazardCommands::clear)
                        .then(literal("clear").executes(WindHazardCommands::clear))
                        .then(argument("speed", DoubleArgumentType.doubleArg(0, 60))
                                .executes(c -> test(c, 270, 120))
                                .then(argument("fromDeg", DoubleArgumentType.doubleArg(0, 360))
                                        .executes(c -> test(c, DoubleArgumentType.getDouble(c, "fromDeg"), 120))
                                        .then(argument("seconds", IntegerArgumentType.integer(1, 3600))
                                                .executes(c -> test(c, DoubleArgumentType.getDouble(c, "fromDeg"),
                                                        IntegerArgumentType.getInteger(c, "seconds")))))));
    }

    private static int clear(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        boolean had = WindHazards.clearTest(p);
        c.getSource().sendSuccess(() -> Component.literal(had ? "Test wind cleared" : "No test wind was set"), false);
        return 1;
    }

    private static int test(CommandContext<CommandSourceStack> c, double from, int seconds) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        double speed = DoubleArgumentType.getDouble(c, "speed");
        WindHazards.setTest(p, speed, from, seconds * 20L);
        c.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Test wind: %.1f m/s (%.0f km/h, Beaufort %d) from %.0f° for %d s (felt as is: no shelter applied). "
                        + "/td-weather hazard test clear ends it", speed, speed * 3.6, WindHazard.beaufort(speed), from,
                seconds)), true);
        return 1;
    }

    /** The felt wind at the player {u, v, gust peak factor, open speed}: a test wind if one is set. */
    static float[] felt(ServerLevel level, ServerPlayer p) {
        WeatherService.AirDetail d = WeatherService.airDetail(level, p.getX(), p.getEyeY(), p.getZ());
        float open = (float) Math.hypot(d.air().windU(), d.air().windV());
        float peak = Float.isFinite(d.gustPeakFactor()) ? d.gustPeakFactor() : 1.3f;
        WindHazards.Test t = WindHazards.test(p);
        if (t != null) return new float[]{t.u(), t.v(), 1.6f, (float) Math.hypot(t.u(), t.v())};
        float f = WeatherService.feltWindFactor(level, p.getX(), p.getEyeY(), p.getZ());
        return new float[]{d.air().windU() * f, d.air().windV() * f, peak, open};
    }

    private static int show(CommandSourceStack src, ServerPlayer p) {
        ServerLevel level = src.getServer().overworld();
        if (!WeatherService.isActive() || level == null || p.level() != level) {
            src.sendFailure(Component.literal("Wind hazards need the regional weather (Terrain Diffusion overworld)."));
            return 0;
        }
        for (String line : lines(level, p)) src.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    static List<String> lines(ServerLevel level, ServerPlayer p) {
        List<String> out = new ArrayList<>();
        float[] w = felt(level, p);
        double mean = Math.hypot(w[0], w[1]), gust = mean * w[2];
        WindHazards.Test test = WindHazards.test(p);
        double shelter = w[3] > 0.5f ? mean / w[3] : 1.0;
        String place = test != null ? "test wind" : shelter < 0.05 ? "indoors or fully sheltered"
                : shelter < 0.6 ? "sheltered" : "exposed";
        int bm = WindHazard.beaufort(mean), bg = WindHazard.beaufort(gust);
        out.add(String.format(Locale.ROOT, "Wind at you: %.1f m/s (%.0f km/h) from %s, gusts to %.1f m/s (%.0f km/h) · "
                        + "Beaufort %d %s (gusts %d) · %s, %.0f%% of the open %.1f m/s%s",
                mean, mean * 3.6, WeatherCommands.compassFrom(w[0], w[1]), gust, gust * 3.6, bm,
                WindHazard.beaufortName(bm), bg, place, shelter * 100, w[3],
                gust > WindHazard.U_CAP ? String.format(Locale.ROOT, " · hazards capped at %.0f m/s", WindHazard.U_CAP) : ""));

        float move = WindHazards.movementScale(level);
        float mobs = WindHazards.mobScale(level);
        boolean rule = level.getGameRules().get(WindHazards.RULE);
        String sw = String.format(Locale.ROOT, "config %s ×%.2f, gamerule %s",
                TerrainDiffusionConfig.windMovement() ? "on" : "off", TerrainDiffusionConfig.windMovementStrength(),
                rule ? "on" : "off");
        if (move <= 0f) {
            out.add("Movement: off (" + sw + ")");
        } else {
            double into = 1 - WindHazard.multiplier(gust, -1, move), with = WindHazard.multiplier(gust, 1, move) - 1;
            out.add(String.format(Locale.ROOT, "Movement (gusts): into the wind −%.0f%%, with it +%.0f%%, standing creep "
                            + "%.2f blocks/s, jump drift %.2f blocks, in the air up to %.1f blocks/s; elytra %s; boat %.1f blocks/s (%s)",
                    into * 100, with * 100, WindHazard.groundCreep(gust, move), WindHazard.jumpDrift(gust, move),
                    WindHazard.airDriftEq(gust, move),
                    TerrainDiffusionConfig.windElytra() ? String.format(Locale.ROOT, "%.1f blocks/s",
                            Math.min(5.0, move * WindHazard.elytraPush(gust) * 0.99 / 0.01 * 20)) : "off",
                    move * WindHazard.boatDrift(gust), sw));
        }
        if (mobs > 0f) {
            int n = 0;
            if (gust >= WindHazards.ZONE_GUST) {
                for (Mob m : level.getEntitiesOfClass(Mob.class, new AABB(p.blockPosition()).inflate(32))) {
                    if (WindHazards.entityFactor(m) > 0 && WindHazards.exposure(level, m.getX(), m.getEyeY(), m.getZ()) > 0) n++;
                }
            }
            out.add(String.format(Locale.ROOT, "Mobs drift: %s; %d out under the sky within 32 blocks%s",
                    WindHazards.zones().isEmpty() ? "no storm near any player" : WindHazards.zones().size() + " storm zone(s)",
                    n, TerrainDiffusionConfig.windItems() ? "; items blow from Beaufort 9" : ""));
        } else {
            out.add("Mobs drift: off");
        }

        // eyes
        WeatherService.AirDetail d = WeatherService.airDetail(level, p.getX(), p.getEyeY(), p.getZ());
        WeatherService.Air a = d.air();
        float[] fetch = WindHazards.fetch(level, p.getX(), p.getZ(), w[0], w[1], 48, d.snowDepthM());
        double[] s = WindHazards.particulates(gust, a.precipRate(), a.precipType(), a.precipRate() > 0.05f,
                d.blowingSnow(), Math.min(1.0, shelter), fetch, a.tempC(), d.soilWetness());
        double pAll = WindHazard.combine(s);
        out.add(String.format(Locale.ROOT, "Blowing: rain %.0f%%, snow %.0f%%, blowing snow %.0f%%, sand %.0f%%, dust %.0f%% "
                        + "→ %.0f%% · ground upwind: sand %.0f%%, dust %.0f%%, snow %.0f%%, dry %.0f%%",
                s[0] * 100, s[1] * 100, s[2] * 100, s[3] * 100, s[4] * 100, pAll * 100, fetch[0] * 100, fetch[1] * 100,
                fetch[2] * 100, WindHazard.dryness(d.soilWetness()) * 100));
        ItemStack head = p.getItemBySlot(EquipmentSlot.HEAD);
        float guard = ClothingTable.eyeGuard(head);
        double grit = s[3] + s[4] > Math.max(s[0], Math.max(s[1], s[2])) ? 1.2 : 1.0;
        String item = head.isEmpty() ? "bare head" : BuiltInRegistries.ITEM.getKey(head.getItem()).toString();
        out.add(String.format(Locale.ROOT, "Eyes: %s, guard %.2f · sting facing into the wind %.0f%%, side-on %.0f%%, back to it %.0f%%",
                item, guard, WindHazard.sting(pAll, WindHazard.facing(1, 0), guard, grit, 1) * 100,
                WindHazard.sting(pAll, WindHazard.facing(0, 0), guard, grit, 1) * 100,
                WindHazard.sting(pAll, WindHazard.facing(-1, 0), guard, grit, 1) * 100));
        return out;
    }

    /** One line for {@code /td-body}. */
    public static String bodyLine(ServerPlayer p) {
        ServerLevel level = p.level().getServer().overworld();
        if (!WeatherService.isActive() || level == null || p.level() != level) return null;
        float[] w = felt(level, p);
        double mean = Math.hypot(w[0], w[1]), gust = mean * w[2];
        float guard = ClothingTable.eyeGuard(p.getItemBySlot(EquipmentSlot.HEAD));
        WeatherService.AirDetail d = WeatherService.airDetail(level, p.getX(), p.getEyeY(), p.getZ());
        WeatherService.Air a = d.air();
        float[] fetch = WindHazards.fetch(level, p.getX(), p.getZ(), w[0], w[1], 24, d.snowDepthM());
        double shelter = w[3] > 0.5f ? Math.min(1.0, mean / w[3]) : 1.0;
        double[] s = WindHazards.particulates(gust, a.precipRate(), a.precipType(), a.precipRate() > 0.05f,
                d.blowingSnow(), shelter, fetch, a.tempC(), d.soilWetness());
        double sting = WindHazard.sting(WindHazard.combine(s), 1.0, guard, 1.0, 1.0);
        String eyes = guard >= 0.99f ? "eyes protected" : guard > 0f ? String.format(Locale.ROOT, "eyes guarded %.0f%%", guard * 100)
                : "eyes unprotected";
        return String.format(Locale.ROOT, "Wind: Beaufort %d (gusts %d) from %s, %s, sting %.0f%% facing in (/td-weather hazard)",
                WindHazard.beaufort(mean), WindHazard.beaufort(gust), WeatherCommands.compassFrom(w[0], w[1]), eyes, sting * 100);
    }
}
