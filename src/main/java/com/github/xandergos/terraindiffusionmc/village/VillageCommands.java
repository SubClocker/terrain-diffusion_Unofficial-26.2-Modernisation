package com.github.xandergos.terraindiffusionmc.village;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import java.util.Locale;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * {@code /td-village}: the nearest settlement (searched in the settlement list only, never generating terrain; at
 * most 64 candidate cells away) and, where it has been planned already, its layout.
 */
public final class VillageCommands {
    private static final String[] FORMS = {"hamlet", "street village", "village round a green", "village round a square", "hill village", "port", "village at a river crossing", "founded town"};

    private VillageCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(literal("td-village").executes(VillageCommands::locate)
                .then(literal("locate").executes(VillageCommands::locate))
                .then(literal("roads").executes(VillageCommands::roads))
                .then(literal("travellers").executes(VillageCommands::travellers)
                        .then(literal("anchor").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(literal("off").executes(c -> { Travellers.setAnchor(null); return 1; }))
                                .then(argument("x", IntegerArgumentType.integer()).then(argument("z", IntegerArgumentType.integer())
                                        .executes(c -> { Travellers.setAnchor(new int[]{IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z")}); return 1; }))))));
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
        String msg = String.format(Locale.ROOT, "%s at %d, %d (%d blocks away): about %d buildings, suitability %.2f, footprint radius %d",
                SettlementNames.of(s), p.x(), s.z(), Math.round(Math.hypot(p.x() - x, s.z() - z)), s.buildings(), s.suitability(), s.radius());
        if (plan != null) {
            msg += plan.rejected ? "; site rejected (" + plan.reason + ")"
                    : String.format(Locale.ROOT, "; planned: %s, a %s of %d buildings (%d wanted), %d streets%s",
                    plan.name, FORMS[plan.form.ordinal()], plan.placedBuildings, plan.targetBuildings, plan.streets.size(), plan.hasQuay ? ", quay" : "");
        } else {
            msg += "; not generated yet";
        }
        String out = msg;
        src.sendSuccess(() -> Component.literal(out), false);
        return 1;
    }

    /** {@code /td-village roads}: the roads of the nearest settlement (from the settlement list; never generates). */
    private static int roads(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        if (!RoadNetwork.enabled()) {
            src.sendFailure(Component.literal("Roads are off (worldgen.village_roads in the config)."));
            return 0;
        }
        int x = (int) Math.floor(src.getPosition().x), z = (int) Math.floor(src.getPosition().z);
        SettlementIndex.Placed p = SettlementIndex.nearest(x, z, 64 * SettlementIndex.cellBlocks());
        if (p == null) {
            src.sendFailure(Component.literal("No settlement nearby."));
            return 0;
        }
        StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "%s at %d, %d: %d roads", SettlementNames.of(p.s()), p.x(), p.s().z(),
                RoadNetwork.linksOf(p.s()).size()));
        String[] cls = {"trunk road", "road", "footpath"};
        for (RoadNetwork.PlacedLink l : RoadNetwork.linksOf(p.s())) {
            SettlementIndex.Settlement o = l.l().other(p.s());
            int ox = o.x() + (o.id() == l.l().b.id() ? l.l().bShift : 0) + l.shiftX() + p.shiftX();
            sb.append(String.format(Locale.ROOT, "%n  %s to %s at %d, %d (%d buildings, %.0f blocks)", cls[l.l().cls], SettlementNames.of(o), ox, o.z(), o.buildings(), l.l().length()));
        }
        String out = sb.toString();
        src.sendSuccess(() -> Component.literal(out), false);
        return 1;
    }

    /** {@code /td-village travellers}: how many travellers are on the roads and what became of them. */
    private static int travellers(CommandContext<CommandSourceStack> ctx) {
        Travellers.Stats s = Travellers.STATS;
        String out = String.format(Locale.ROOT, "Travellers: %d on the roads; spawned %d (%d on foot, %d riding, %d traders), arrived %d (joined %d), pushed on %d, dismounted %d, gave up %d, removed far from players %d, removed on load %d",
                Travellers.active(), s.spawned, s.walkers, s.riders, s.traders, s.arrived, s.joined, s.pushes, s.dismounts, s.gaveUp, s.despawnedFar, s.removedOnLoad);
        ctx.getSource().sendSuccess(() -> Component.literal(out), false);
        return 1;
    }
}
