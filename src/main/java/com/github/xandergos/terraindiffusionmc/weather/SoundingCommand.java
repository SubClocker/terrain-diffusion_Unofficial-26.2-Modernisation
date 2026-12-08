package com.github.xandergos.terraindiffusionmc.weather;

import com.github.xandergos.terraindiffusionmc.weather.column.ColumnProfile;
import com.github.xandergos.terraindiffusionmc.weather.column.ColumnView;
import com.github.xandergos.terraindiffusionmc.weather.core.FreeAir;
import com.github.xandergos.terraindiffusionmc.weather.core.RegionalSample;
import com.github.xandergos.terraindiffusionmc.weather.core.Thermo;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /td-weather sounding} (WP2 S1): a text skew-T of the column of the 3 km cell under the command's position, with
 * each value labelled sim (simulated), clo (closure), dia (diagnosed) or leg (still the legacy weather, until S2-S4).
 * {@code /td-weather column}: the column engine's state and timings.
 */
final class SoundingCommand {
    private SoundingCommand() {}

    static int column(CommandContext<CommandSourceStack> c) {
        say(c.getSource(), ColumnEngine.status());
        return 1;
    }

    static int sounding(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src = c.getSource();
        double mpb = WeatherService.metresPerBlock();
        double xM = src.getPosition().x * mpb, zM = src.getPosition().z * mpb;
        List<String> lines = lines(xM, zM);
        if (lines == null) {
            src.sendFailure(Component.literal("No column here yet (" + ColumnEngine.status()
                    + "). It covers ±75 km around players once the climate there is known; weather.stage.1 must be on."));
            return 0;
        }
        for (String l : lines) say(src, l);
        return 1;
    }

    /** The sounding at world metres as text lines; null where the column does not cover. */
    static List<String> lines(double xM, double zM) {
        ColumnView v = ColumnEngine.view();
        float[] cell = new float[ColumnView.FIELDS];
        if (v == null || !v.nearest(xM, zM, cell)) return null;
        ColumnProfile p = ColumnProfile.of(cell);
        RegionalSample r = new RegionalSample();
        WeatherRuntime.regional().sample(xM, zM, r);
        List<String> out = new ArrayList<>();
        long clock = v.clock();
        double g = cell[ColumnView.GROUND];
        boolean day = cell[ColumnView.DAY] > 0.5f;
        out.add(String.format(Locale.ROOT, "Sounding, 3 km cell at %.0f/%.0f km: ground %.0f m, phi_eff %.1f, %s %02d:%02d, model time %.1f h",
                xM / 1000, zM / 1000, g, cell[ColumnView.PHI], Season.format(Season.dayIndex(clock)),
                (int) Season.hourOfDay(clock), (int) (Season.hourOfDay(clock) % 1 * 60), v.tau() / 3600));
        if (day) out.add(String.format(Locale.ROOT, "BL [sim]: mixed layer %.0f m, theta %.1f K, q %.1f g/kg; capping jump %.1f K",
                cell[ColumnView.BL], cell[ColumnView.THM], cell[ColumnView.QM] * 1000, cell[ColumnView.INV_DTHETA]));
        else out.add(String.format(Locale.ROOT, "BL [sim]: night layer %.0f m, surface inversion %.1f K; residual layer %s",
                cell[ColumnView.HS], cell[ColumnView.SURF_INV],
                cell[ColumnView.H_RES] > 1 ? String.format(Locale.ROOT, "to %.0f m (theta %.1f K)", cell[ColumnView.H_RES], cell[ColumnView.THRES]) : "none"));
        double td2 = Thermo.dewPointFromE(Thermo.eFromQ(cell[ColumnView.Q2], Thermo.pressure(Math.max(0, g))));
        out.add(String.format(Locale.ROOT, "Surface [sim]: T2 %.1f C, Td2 %.1f C, skin %.1f C, soil %.1f C; H %.0f, LE %.0f, G %.0f, Rn %.0f, SWdn %.0f, LWdn %.0f W/m2",
                cell[ColumnView.T2], td2, cell[ColumnView.TS], cell[ColumnView.TD], cell[ColumnView.SENS], cell[ColumnView.LAT],
                cell[ColumnView.GFLUX], cell[ColumnView.RNET], cell[ColumnView.SW], cell[ColumnView.LW]));
        out.add(String.format(Locale.ROOT, "LCL [dia, Romps 2017]: %.0f m agl, %.0f hPa, %.1f C -> cloud base %.0f m asl",
                p.lclAgl, p.lclHpa, p.lclT - Thermo.T0, g + cell[ColumnView.LCL]));
        out.add(String.format(Locale.ROOT, "Parcel [dia]: LFC %s, EL %s, CAPE %.0f J/kg, CIN %.0f J/kg; freezing level %s; PW %.0f mm",
                km(p.lfcAgl), km(p.elAgl), p.cape, p.cin, km(p.freezingAgl), p.pwMm));
        out.add(String.format(Locale.ROOT, "Tropopause [dia]: %s agl (WMO 2 K/km: %s), T_strat %.0f K [clo]; free air theta offset %+.1f K [clo]",
                km(p.tropoAgl), km(p.tropoWmoAgl), p.tStratK, cell[ColumnView.OFF]));
        out.add(cell[ColumnView.FOG] > 0.02f
                ? String.format(Locale.ROOT, "Fog [sim/dia]: %.0f%%, top %.0f m agl (Kunkel visibility)", cell[ColumnView.FOG] * 100, cell[ColumnView.FOG_TOP])
                : "Fog [sim/dia]: none");
        out.add(String.format(Locale.ROOT, "Air mass [leg]: Tmean %.1f C, RH %.0f%%, free RH %.0f%%; clouds low %.0f/mid %.0f/high %.0f%%, rain %.1f mm/h, wind %.1f m/s",
                cell[ColumnView.TREF], cell[ColumnView.RH_AIR] * 100, cell[ColumnView.RH_FT] * 100, cell[ColumnView.LOW] * 100,
                cell[ColumnView.MID] * 100, cell[ColumnView.HIGH] * 100, cell[ColumnView.RAIN], cell[ColumnView.WIND]));
        out.add("  p hPa   z m asl   T C   Td C  RH%   theta  theta-e  wind [leg]");
        level(out, p, 0, "sfc", r);
        for (int hpa : new int[]{925, 850, 700, 500, 400, 300, 250, 200}) {
            int i = p.levelAt(hpa);
            if (i >= 0) level(out, p, i, Integer.toString(hpa), r);
        }
        return out;
    }

    private static void level(List<String> out, ColumnProfile p, int i, String name, RegionalSample r) {
        float[] uv = new float[2];
        double zAsl = p.groundM + p.z[i];
        FreeAir.wind(r.u850, r.v850, r.u500, r.v500, r.u250, r.v250, r.zJetM > 0 ? r.zJetM : FreeAir.zJet(45), zAsl, uv);
        if (i == 0) { uv[0] = r.u10; uv[1] = r.v10; }
        double rh = Thermo.eFromQ(p.q[i], p.p[i]) / Thermo.esatW(p.t[i] - Thermo.T0) * 100;
        double sp = Math.hypot(uv[0], uv[1]);
        out.add(String.format(Locale.ROOT, "%6s %8.0f %6.1f %6.1f %4.0f %7.1f %7.1f  %s %.0f m/s",
                name, zAsl, p.t[i] - Thermo.T0, p.td[i] - Thermo.T0, Math.min(100, rh), p.theta[i], p.thetaE[i],
                WeatherCommands.compassFrom(uv[0], uv[1]), sp));
    }

    private static String km(double m) {
        return Double.isNaN(m) ? "-" : String.format(Locale.ROOT, "%.1f km", m / 1000);
    }

    private static void say(CommandSourceStack src, String msg) {
        src.sendSuccess(() -> Component.literal(msg), false);
    }
}
