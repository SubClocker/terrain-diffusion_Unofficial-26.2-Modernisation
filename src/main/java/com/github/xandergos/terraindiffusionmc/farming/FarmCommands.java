package com.github.xandergos.terraindiffusionmc.farming;

import com.github.xandergos.terraindiffusionmc.world.WorldFarming;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleSettingsState;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.Locale;

import static net.minecraft.commands.Commands.literal;

/**
 * {@code /td-farming}: the world's farming mode and what it says about the farmland or crop the player looks at.
 * {@code /td-farming off|gentle|realistic} (level 2) changes the mode; saved with the world. This is how a world made
 * before the option existed (Gentle) switches to Realistic.
 */
public final class FarmCommands {
    private FarmCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var root = literal("td-farming").executes(FarmCommands::show);
        for (WorldFarming mode : WorldFarming.values()) {
            root.then(literal(mode.id).requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                    .executes(ctx -> set(ctx, mode)));
        }
        dispatcher.register(root);
    }

    private static int set(CommandContext<CommandSourceStack> ctx, WorldFarming mode) {
        CommandSourceStack src = ctx.getSource();
        WorldScaleSettingsState state = src.getServer().overworld().getDataStorage()
                .computeIfAbsent(WorldScaleSettingsState.TYPE);
        state.setFarming(mode);
        WorldFarming.set(mode);
        src.sendSuccess(() -> Component.literal("Farming is now " + mode.id + " in this world"), true);
        return 1;
    }

    private static int show(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        StringBuilder sb = new StringBuilder("Farming: ").append(WorldFarming.current().id);
        if (FarmCompat.climateOff()) {
            sb.append(" (crop climate left to '").append(FarmCompat.owner()).append("'; soil only)");
        }
        Entity e = src.getEntity();
        ServerLevel level = src.getLevel();
        if (e instanceof Player p && WorldFarming.current() != WorldFarming.OFF) {
            HitResult hr = p.pick(p.blockInteractionRange(), 1f, false);
            if (hr instanceof BlockHitResult bhr && hr.getType() == HitResult.Type.BLOCK) {
                BlockPos hit = bhr.getBlockPos();
                FarmClimate.Eval ev = FarmInfoService.info(level, hit);
                if (ev != null) {
                    // look again without the shelter cache: a greenhouse just built counts at once
                    BlockPos cropPos = ev.crop() != null && level.getBlockState(hit).is(net.minecraft.world.level.block.Blocks.FARMLAND)
                            ? hit.above() : hit;
                    if (ev.crop() != null) {
                        FarmClimate.Eval fresh = FarmClimate.evaluate(level, cropPos, level.getBlockState(cropPos), true);
                        if (fresh != null) ev = fresh;
                    }
                    sb.append("\n").append(describe(ev));
                } else if (!FarmClimate.applies(level)) {
                    sb.append("\n(soil and climate apply only in a Terrain Diffusion overworld)");
                }
            }
        }
        String msg = sb.toString();
        src.sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    private static String describe(FarmClimate.Eval e) {
        StringBuilder sb = new StringBuilder(Float.isNaN(e.soil()) ? "No soil (grows on a log)"
                : String.format(Locale.ROOT, "Soil %s (%.2f)", FarmModel.soilClass(e.soil()).key.replace('_', ' '),
                e.soil()));
        if (e.worked() > 0) sb.append(", worked ").append(e.worked()).append('/').append(FarmCare.MAX_LEVEL);
        int f = e.flags();
        if ((f & FarmModel.FLAG_FLOODPLAIN) != 0) sb.append(", floodplain");
        if ((f & FarmModel.FLAG_DELTA) != 0) sb.append(", delta");
        if ((f & FarmModel.FLAG_OASIS) != 0) sb.append(", oasis");
        if ((f & FarmModel.FLAG_PERMAFROST) != 0) sb.append(", permafrost");
        if ((f & FarmModel.FLAG_SALINE) != 0) sb.append(", saline");
        if (e.crop() == null || e.result() == null) return sb.toString();
        FarmModel.Result r = e.result();
        sb.append(String.format(Locale.ROOT, "; %s: %s, growth x%.2f of vanilla", e.crop().key.replace('_', ' '),
                r.verdict().key.replace('_', ' '), r.m()));
        if (e.climate()) {
            sb.append(String.format(Locale.ROOT, " (day mean %.1f °C, air %.1f °C, temperature %.0f%%, water %.0f%%%s%s)",
                    e.tMean(), e.tAir(), r.thermal() * 100, r.water() * 100,
                    e.shelter() == FarmModel.Shelter.GREENHOUSE ? ", greenhouse"
                            : e.shelter() == FarmModel.Shelter.SHED ? ", under a roof"
                            : e.shelter() == FarmModel.Shelter.INDOOR ? (e.glazed() ? ", in a glasshouse (its own air)"
                            : ", in a room (its own air)") : "",
                    r.damage() ? ", hard frost: may set it back" : ""));
        } else {
            sb.append(" (soil only)");
        }
        return sb.toString();
    }
}
