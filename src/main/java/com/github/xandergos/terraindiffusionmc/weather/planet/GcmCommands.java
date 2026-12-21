package com.github.xandergos.terraindiffusionmc.weather.planet;

import com.github.xandergos.terraindiffusionmc.weather.WeatherService;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;

import static net.minecraft.commands.Commands.literal;

/** {@code /td-weather gcm}: the planet GCM's state, its zonal means and its values where the source stands. */
public final class GcmCommands {
    private GcmCommands() {}

    public static void init() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> dispatcher.register(
                literal("td-weather").then(literal("gcm").executes(GcmCommands::report))));
    }

    private static void say(CommandSourceStack src, String msg) {
        src.sendSuccess(() -> Component.literal(msg), false);
    }

    private static int report(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        say(src, GcmService.describe());
        double[][] z = GcmService.zonalMeans();
        if (z == null) return 1;
        StringBuilder b = new StringBuilder("lat  u850  u250  P mm/d  MSLP");
        for (int j = 1; j < z.length; j += 4) {
            b.append(String.format(Locale.ROOT, "%n%+4.0f %5.1f %5.1f %6.1f %6.0f", z[j][0], z[j][1], z[j][2], z[j][3], z[j][4]));
        }
        say(src, b.toString());
        GcmView v = GcmService.view();
        if (v != null) {
            Vec3 p = src.getPosition();
            double mpb = WeatherService.metresPerBlock();
            double x = p.x * mpb, zz = p.z * mpb;
            double[] w8 = v.wind(x, zz, 850), w5 = v.wind(x, zz, 500), w2 = v.wind(x, zz, 250), s = v.surface(x, zz);
            double[] st = v.steering(x, zz);
            say(src, String.format(Locale.ROOT,
                    "here: 850 hPa %.1f/%.1f m/s (E/N), 500 %.1f/%.1f, 250 %.1f/%.1f; MSLP %.0f hPa, cloud %.0f%%, T2 %.1f C, "
                            + "GCM rain %.1f mm/d, omega500 %.2f Pa/s; steering %.0f/%.0f world m per game s",
                    w8[0], w8[1], w5[0], w5[1], w2[0], w2[1], s[0], 100 * s[1], s[2], v.precipRaw(x, zz), v.omega500(x, zz),
                    st[0], st[1]));
        }
        return 1;
    }
}
