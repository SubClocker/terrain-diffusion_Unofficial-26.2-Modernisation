package com.github.xandergos.terraindiffusionmc.village;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import java.util.Locale;

import static net.minecraft.commands.Commands.literal;

/**
 * {@code /td-village}: the nearest settlement (searched in the settlement list only, never generating terrain; at
 * most 64 candidate cells away) and, where it has been planned already, its layout.
 */
public final class VillageCommands {
    private VillageCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(literal("td-village").executes(VillageCommands::locate)
                .then(literal("locate").executes(VillageCommands::locate)));
    }

    private static int locate(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        if (!SettlementIndex.enabled()) {
            src.sendFailure(Component.literal("Settlements are off (worldgen.villages in the config)."));
            return 0;
        }
        int x = (int) Math.floor(src.getPosition().x), z = (int) Math.floor(src.getPosition().z);
        SettlementIndex.Placed p = SettlementIndex.nearest(x, z, 64 * SettlementIndex.cellBlocks());
        if (p == null) {
            src.sendFailure(Component.literal("No settlement within " + 64 * SettlementIndex.cellBlocks() + " blocks."));
            return 0;
        }
        SettlementIndex.Settlement s = p.s();
        SettlementPlan plan = SettlementPlanner.peek(s.id());
        String msg = String.format(Locale.ROOT, "Settlement at %d, %d (%d blocks away): about %d buildings, suitability %.2f, footprint radius %d",
                p.x(), s.z(), Math.round(Math.hypot(p.x() - x, s.z() - z)), s.buildings(), s.suitability(), s.radius());
        if (plan != null) {
            msg += plan.rejected ? "; site rejected (" + plan.reason + ")"
                    : String.format(Locale.ROOT, "; planned: %d of %d buildings, %d streets, quay %s, %d road exits",
                    plan.placedBuildings, plan.targetBuildings, plan.streets.size(), plan.hasQuay ? "yes" : "no", plan.exits.size());
        } else {
            msg += "; not generated yet";
        }
        String out = msg;
        src.sendSuccess(() -> Component.literal(out), false);
        return 1;
    }
}
