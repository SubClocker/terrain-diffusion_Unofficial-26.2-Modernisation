package com.github.xandergos.terraindiffusionmc.body;

import com.github.xandergos.terraindiffusionmc.body.core.BodyEffects;
import com.github.xandergos.terraindiffusionmc.body.core.BodyPhysics;
import com.github.xandergos.terraindiffusionmc.body.core.BodyState;
import com.github.xandergos.terraindiffusionmc.body.core.Clothing;
import com.github.xandergos.terraindiffusionmc.body.core.FeltIndex;
import com.github.xandergos.terraindiffusionmc.body.core.Radiant;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * {@code /td-body [player]}: the body temperature in full (core, skin, trend, what it feels like and why, clothing,
 * wetness, the heat balance). {@code /td-body reset [player]} and {@code /td-body set <core> [player]} (operators)
 * are for testing.
 */
public final class BodyCommands {
    private BodyCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("td-body").executes(c -> show(c, c.getSource().getPlayerOrException()))
                .then(literal("reset").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(c -> reset(c, c.getSource().getPlayerOrException()))
                        .then(argument("player", EntityArgument.player())
                                .executes(c -> reset(c, EntityArgument.getPlayer(c, "player")))))
                .then(literal("set").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .then(argument("core", DoubleArgumentType.doubleArg(25, 45))
                                .executes(c -> set(c, c.getSource().getPlayerOrException()))
                                .then(argument("player", EntityArgument.player())
                                        .executes(c -> set(c, EntityArgument.getPlayer(c, "player"))))))
                .then(argument("player", EntityArgument.player()).requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                        .executes(c -> show(c, EntityArgument.getPlayer(c, "player")))));
    }

    private static int reset(CommandContext<CommandSourceStack> c, ServerPlayer p) {
        BodyService.set(p, BodyState.NORMAL, 0);
        BodyEffectsApplier.clear(p, BodyService.runtime(p));
        c.getSource().sendSuccess(() -> Component.literal("Body of " + p.getName().getString() + " reset to 37.0 °C, dry"), true);
        return 1;
    }

    private static int set(CommandContext<CommandSourceStack> c, ServerPlayer p) {
        double core = DoubleArgumentType.getDouble(c, "core");
        BodyService.Runtime rt = BodyService.runtime(p);
        double wet = rt.state != null ? rt.state.wet : 0;
        BodyService.set(p, core, wet);
        c.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "Body of %s set to %.1f °C",
                p.getName().getString(), core)), true);
        return 1;
    }

    private static int show(CommandContext<CommandSourceStack> c, ServerPlayer p) throws CommandSyntaxException {
        CommandSourceStack src = c.getSource();
        if (!BodyService.applies(src.getServer())) {
            String why = !TerrainDiffusionConfig.bodyEnabled() ? "off in the config (body.enabled)"
                    : !com.github.xandergos.terraindiffusionmc.weather.WeatherService.isActive()
                    ? "not a Terrain Diffusion world (no regional weather)"
                    : "off by the gamerule terrain-diffusion-mc:body_temperature";
            src.sendSuccess(() -> Component.literal("Body temperature is " + why), false);
            return 0;
        }
        BodyService.Runtime rt = BodyService.runtime(p);
        if (rt.last == null || rt.state == null) {
            src.sendSuccess(() -> Component.literal("No reading yet; ask again in a second"), false);
            return 0;
        }
        List<String> lines = lines(rt);
        lines.addAll(1, effectLines(p, rt));
        String wind = com.github.xandergos.terraindiffusionmc.weather.WindHazardCommands.bodyLine(p);
        if (wind != null) lines.add(wind);
        for (String line : lines) src.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    static List<String> lines(BodyService.Runtime rt) {
        BodyEnvironment.Snapshot s = rt.last;
        BodyState st = rt.state;
        BodyPhysics.Diag d = rt.diag;
        List<String> out = new ArrayList<>();
        double trend = Double.isNaN(rt.trend) ? 0 : rt.trend;
        String arrow = Math.abs(trend) < 0.03 ? "steady" : (trend > 0 ? "↑ " : "↓ ") + String.format(Locale.ROOT, "%.2f K/min", Math.abs(trend));
        String eta = "";
        double[] marks = {32, 35, 38.5, 40};
        if (Math.abs(trend) >= 0.03) {
            double best = Double.NaN, at = 0;
            for (double m : marks) {
                double mins = (m - st.core) / trend;
                if (mins > 0 && (Double.isNaN(best) || mins < best)) {
                    best = mins;
                    at = m;
                }
            }
            if (!Double.isNaN(best) && best < 600) eta = String.format(Locale.ROOT, " · %s °C in ~%.0f min", fmt(at), best);
        }
        out.add(String.format(Locale.ROOT, "Body: %.1f °C (%s) %s · skin %.1f °C%s", st.core, (rt.band != null ? rt.band : BodyState.rawBand(st.core)).label, arrow, d.tsk, eta));

        BodyInputsView in = new BodyInputsView(s);
        String air = s.indoor ? String.format(Locale.ROOT, "room %.1f °C, outside %.1f °C", s.in.ta, s.outdoorTa)
                : String.format(Locale.ROOT, "air %.1f °C %s", s.in.ta, s.place);
        String wind = Double.isNaN(s.outdoorTa) ? String.format(Locale.ROOT, "%.1f m/s at you (moving %.1f)", s.in.v, s.moving)
                : String.format(Locale.ROOT, "%.1f m/s at you: %.1f open × %.2f shelter, moving %.1f", s.in.v, s.openWind,
                s.windFactor, s.moving);
        out.add(String.format(Locale.ROOT, "Feels like %.0f °C (%s, Tmrt %.0f °C, operative %.1f °C, wind %s, RH %.0f %%)",
                s.felt, air, s.in.tmrt, FeltIndex.operative(s.in), wind, s.in.rh * 100));
        StringBuilder sun = new StringBuilder("Sun: ").append(s.sunNote);
        if (s.sunFactor > 0 && s.sunFactor < 0.99) sun.append(String.format(Locale.ROOT, " (%.0f %% through)", s.sunFactor * 100));
        sun.append(String.format(Locale.ROOT, " · sky %.1f", s.svf));
        if (s.heat.top().isEmpty()) sun.append(" · no heat sources");
        else {
            sun.append(" · heat absorbed:");
            for (HeatSources.Source h : s.heat.top()) {
                sun.append(String.format(Locale.ROOT, " %s %.1f m %.0f W/m²", h.name(), h.distance(), h.absorbed()));
            }
            sun.append(String.format(Locale.ROOT, " (total %.0f, counted %.0f)", s.heat.absorbed(),
                    Radiant.sourcesCapped(s.heat.absorbed())));
        }
        out.add(sun.toString());
        StringBuilder clo = new StringBuilder(String.format(Locale.ROOT, "Clothing %.2f clo (base %.2f", s.in.clo,
                TerrainDiffusionConfig.bodyBaseClo()));
        if (s.outfit.baseFactor() < 0.995) clo.append(String.format(Locale.ROOT, " wet×%.2f", s.outfit.baseFactor()));
        clo.append(")");
        for (Clothing.Slot sl : Clothing.Slot.values()) {
            Clothing.Piece pc = null;
            for (Clothing.Piece x : s.pieces) if (x.slot() == sl) pc = x;
            clo.append("; ").append(sl.name().toLowerCase(Locale.ROOT)).append(' ');
            if (pc == null) clo.append('—');
            else {
                clo.append(pc.name()).append(String.format(Locale.ROOT, " %.2f", pc.clo()));
                double f = pc.factor(st.wet, s.in.ta);
                if (f < 0.995) clo.append(String.format(Locale.ROOT, "×%.2f", f));
                if (pc.conduct() > 0 && Clothing.coldShare(s.in.ta) > 0) clo.append(" cold");
            }
        }
        clo.append(String.format(Locale.ROOT, " · windproof %.2f · i_m %.2f", s.in.windproof, s.in.im));
        out.add(clo.toString());
        String rain = s.exposed ? String.format(Locale.ROOT, "%s %.1f mm/h, shed %.2f", in.ptype(), s.precip, s.outfit.shed())
                : s.precip > 0.15 && !s.indoor ? "under cover" : "dry air";
        out.add(String.format(Locale.ROOT, "Wetness %.0f %% (%s) · in water %s", st.wet * 100, rain,
                s.inWater ? String.format(Locale.ROOT, "%.0f %% at %.1f °C", s.in.fImm * 100, s.in.tw) : "no"));
        double ad = BodyPhysics.AD;
        double produce = (d.m + d.shiv) * ad, dry = d.dry * ad, evap = d.esk * ad, breath = d.res * ad;
        String meal = rt.intakes.active() ? String.format(Locale.ROOT, " · food %+.0f W",
                rt.intakes.rate() / TerrainDiffusionConfig.bodyTimeScale()) : "";
        out.add(String.format(Locale.ROOT, "Heat: produce %.0f W (%s %.1f MET + shivering %.0f W, food %d) · lose %.0f W "
                        + "(dry %.0f, sweat/wet %.0f, breath %.0f) · net %+.0f W%s",
                produce, s.activity, s.in.met, d.shiv * ad, s.food, dry + evap + breath, dry, evap, breath, d.netW(), meal));
        out.add(String.format(Locale.ROOT, "Rules: on · time scale ×%.0f · immune %s · update %.2f ms",
                TerrainDiffusionConfig.bodyTimeScale(), rt.immune ? "yes" : "no", rt.nanos / 1e6));
        return out;
    }

    /** The "Effects:" and "Recovery:" lines (#70). */
    static List<String> effectLines(ServerPlayer p, BodyService.Runtime rt) {
        List<String> out = new ArrayList<>();
        BodyEffects.Stage stage = rt.stage != null ? rt.stage : BodyEffects.Stage.NORMAL;
        TerrainDiffusionConfig.BodyEffectsMode mode = TerrainDiffusionConfig.bodyEffects();
        if (rt.immune) {
            out.add("Effects: none (creative/spectator)");
            return out;
        }
        if (mode != TerrainDiffusionConfig.BodyEffectsMode.ON) {
            out.add(String.format(Locale.ROOT, "Effects: off (body.effects=%s) · stage %s", mode.name().toLowerCase(Locale.ROOT),
                    stage.label));
            return out;
        }
        int diff = BodyEffectsApplier.difficulty(p);
        boolean hc = BodyEffectsApplier.hardcore(p);
        double f = BodyEffects.factor(diff, hc, TerrainDiffusionConfig.bodyEffectsStrength());
        BodyEffects.Penalty pen = BodyEffects.penalty(stage, f);
        StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "Effects (%s%s, ×%.2f): %s",
                p.level().getDifficulty().getSerializedName(), hc ? ", hardcore" : "", f, stage.label));
        if (stage == BodyEffects.Stage.NORMAL && rt.shiver > 0.25) b.append(" (shivering)");
        if (pen.move() != 0) b.append(String.format(Locale.ROOT, " · move %.0f %%", pen.move() * 100));
        if (pen.attack() != 0) b.append(String.format(Locale.ROOT, " · attack speed %.0f %%", pen.attack() * 100));
        if (pen.mining() != 0) b.append(String.format(Locale.ROOT, " · mining %.0f %%", pen.mining() * 100));
        if (pen.regen() < 1) b.append(String.format(Locale.ROOT, " · healing ×%.2f", pen.regen()));
        double exh = BodyEffects.exhaustion(rt.diag, rt.state.core) * f;
        if (exh > 0.0005) {
            b.append(String.format(Locale.ROOT, " · hunger +%.3f/s", exh));
            if (rt.diag.shiv > 0) b.append(String.format(Locale.ROOT, " (shivering %.1f MET)", rt.diag.shiv / BodyPhysics.MET));
            else b.append(" (sweating)");
        }
        double interval = TerrainDiffusionConfig.bodyDamage() ? BodyEffects.damageInterval(diff, hc) : 0;
        if (interval > 0) {
            float floor = BodyEffects.damageFloor(diff, hc);
            b.append(String.format(Locale.ROOT, " · damage below 30 / above 41 °C (1 HP / %.0f s%s)%s", interval,
                    floor > 0 ? String.format(Locale.ROOT, ", not below %.0f HP", floor) : "",
                    stage.critical() ? " NOW" : ""));
        } else {
            b.append(" · no damage");
        }
        boolean noSleep = TerrainDiffusionConfig.bodySleepBlock() && stage.noSleep();
        b.append(noSleep ? " · sleep refused" : " · sleep ok");
        out.add(b.toString());

        // what helps
        BodyEnvironment.Snapshot s = rt.last;
        List<String> tips = new ArrayList<>();
        if (stage.cold() || (stage == BodyEffects.Stage.NORMAL && rt.shiver > 0.25)) {
            if (s != null && s.inWater) tips.add("get out of the water");
            tips.add("fire or shelter");
            if (rt.state.wet > 0.3) tips.add(String.format(Locale.ROOT, "dry clothes (wet %.0f %%)", rt.state.wet * 100));
            tips.add("warmer armour (leather)");
            tips.add("hot stew +150 kJ");
            tips.add(stage.noSleep() ? "no bed until warmer" : "a bed adds 2 clo");
        } else if (stage.hot()) {
            tips.add("shade");
            tips.add("rest (stop sprinting)");
            tips.add("cold drink or melon");
            if (s != null && !s.pieces.isEmpty()) tips.add("take off armour");
            if (s != null && !s.heat.top().isEmpty()) tips.add("move away from " + s.heat.top().get(0).name());
            tips.add("a swim");
        }
        if (!tips.isEmpty()) out.add("Recovery: " + String.join("; ", tips));
        return out;
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.format(Locale.ROOT, "%.0f", v) : String.format(Locale.ROOT, "%.1f", v);
    }

    /** Names for the snapshot's precipitation type. */
    private record BodyInputsView(BodyEnvironment.Snapshot s) {
        String ptype() {
            return switch (s.ptype) {
                case 1 -> "rain";
                case 2 -> "snow";
                case 3 -> "sleet";
                case 4 -> "hail";
                default -> "precipitation";
            };
        }
    }
}
