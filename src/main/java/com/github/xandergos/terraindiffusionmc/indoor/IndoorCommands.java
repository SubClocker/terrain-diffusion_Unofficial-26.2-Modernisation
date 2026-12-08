package com.github.xandergos.terraindiffusionmc.indoor;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.Locale;

import static net.minecraft.commands.Commands.literal;

/** {@code /td-indoor}: the room where the player stands, with what heats and cools it. */
public final class IndoorCommands {
    private IndoorCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("td-indoor").executes(IndoorCommands::show));
    }

    private static int show(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        if (!(src.getEntity() instanceof ServerPlayer p)) {
            src.sendFailure(Component.literal("Only a player can ask"));
            return 0;
        }
        if (!IndoorClimate.applies(p.level())) {
            src.sendSuccess(() -> Component.literal("Indoor temperature does not run here (off in the config, not the "
                    + "overworld, or no regional weather)"), false);
            return 0;
        }
        IndoorClimate.Reading r = IndoorClimate.readingForPlayerNow(p);
        if (r == null) {
            var why = IndoorClimate.lastOutdoors();
            String reason = why == null ? "" : switch (why) {
                case SKY -> " (the air here reaches the open sky)";
                case TOO_BIG -> " (the space is too big to be a room)";
                case UNLOADED -> " (it reaches unloaded chunks)";
                case NOT_PASSABLE -> " (standing in a block)";
            };
            src.sendSuccess(() -> Component.literal("Outdoors" + reason), false);
            return 1;
        }
        String msg = String.format(Locale.ROOT,
                "Indoors %.1f °C (heading for %.1f, day mean %.1f), outside %.1f °C; %d air blocks%s; "
                        + "losses %.0f W/K%s, heat %.0f W from blocks, %.0f W from bodies, %.0f W of sun; "
                        + "follows changes in %.1f game hours; draught %.0f %% of the outdoor wind",
                r.tempC(), r.steadyC(), r.dayMeanC(), r.outdoorC(), r.cells(), r.glass() ? ", glazed" : "",
                r.conductance(), r.toRooms() >= 0.5f
                        ? String.format(Locale.ROOT, " (%.0f of them to neighbouring rooms)", r.toRooms()) : "",
                r.sourcesW(), r.entitiesW(), r.solarW(), r.tauHours(), r.draught() * 100f);
        src.sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }
}
