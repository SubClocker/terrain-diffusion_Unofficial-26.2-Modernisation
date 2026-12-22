package com.github.xandergos.terraindiffusionmc.village;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import java.util.List;
import java.util.Locale;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * {@code /td-village}: the nearest settlement (searched in the settlement list only, never generating terrain; at
 * most 64 candidate cells away) and, where it has been planned already, its layout. The search may have to make a few
 * regions of the list, which needs the coarse step of the terrain models, so it runs on a thread of its own and the
 * answer follows.
 */
public final class VillageCommands {
    private static final String[] FORMS = {"hamlet", "street village", "village round a green", "village round a square", "hill village", "port", "village at a river crossing", "founded town"};

    private VillageCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(literal("td-village").executes(VillageCommands::locate)
                .then(literal("locate").executes(VillageCommands::locate))
                .then(literal("roads").executes(VillageCommands::roads))
                .then(literal("maps").executes(VillageCommands::maps)
                        .then(literal("all").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).executes(c -> maps(c, true)))
                        .then(literal("discovered").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).executes(c -> maps(c, false))))
                .then(literal("travellers").executes(VillageCommands::travellers)
                        .then(literal("anchor").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                                .then(literal("off").executes(c -> { Travellers.setAnchor(null); return 1; }))
                                .then(argument("x", IntegerArgumentType.integer()).then(argument("z", IntegerArgumentType.integer())
                                        .executes(c -> { Travellers.setAnchor(new int[]{IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z")}); return 1; }))))));
    }

    /** New regions of the list one search may make. */
    private static final int REGIONS = 6;
    private static final java.util.concurrent.atomic.AtomicBoolean SEARCHING = new java.util.concurrent.atomic.AtomicBoolean();

    /** Finds the settlement nearest to the source away from the main thread and answers with what {@code text} makes of it. */
    private static int search(CommandSourceStack src, java.util.function.BiFunction<SettlementIndex.Placed, int[], String> text) {
        if (!SettlementIndex.enabled()) {
            src.sendFailure(Component.literal("Settlements are off (worldgen.villages in the config)."));
            return 0;
        }
        if (!SEARCHING.compareAndSet(false, true)) {
            src.sendFailure(Component.literal("Still searching for a settlement."));
            return 0;
        }
        int[] at = {(int) Math.floor(src.getPosition().x), (int) Math.floor(src.getPosition().z)};
        Thread t = new Thread(() -> {
            String out = null, none = "The search for settlements failed, see the log.";
            try {
                SettlementIndex.missed();
                int far = 64 * SettlementIndex.cellBlocks();
                SettlementIndex.Placed p = SettlementIndex.nearest(at[0], at[1], far, REGIONS);
                if (p != null) out = text.apply(p, at);
                else none = SettlementIndex.missed() ? "No settlement near here. The country farther away is not known yet."
                        : "No settlement within " + far + " blocks.";
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger(VillageCommands.class).warn("Search for settlements", e);
            } finally {
                SEARCHING.set(false);
            }
            String found = out, not = none;
            src.getServer().execute(() -> {
                if (found != null) src.sendSuccess(() -> Component.literal(found), false);
                else src.sendFailure(Component.literal(not));
            });
        }, "td-village");
        t.setDaemon(true);
        t.start();
        return 1;
    }

    private static int locate(CommandContext<CommandSourceStack> ctx) {
        return search(ctx.getSource(), (p, at) -> {
            SettlementIndex.Settlement s = p.s();
            SettlementPlan plan = SettlementPlanner.peek(s.id());
            String msg = String.format(Locale.ROOT, "%s at %d, %d (%d blocks away): about %d buildings, %s%s, suitability %.2f, footprint radius %d",
                    SettlementNames.of(s), p.x(), s.z(), Math.round(Math.hypot(p.x() - at[0], s.z() - at[1])), s.buildings(), s.livelihood().name().toLowerCase(Locale.ROOT),
                    s.kind() == SiteKind.LAND ? "" : " at a " + s.kind().name().toLowerCase(Locale.ROOT).replace('_', ' '), s.suitability(), s.radius());
            if (plan == null) return msg + "; not generated yet";
            return msg + (plan.rejected ? "; site rejected (" + plan.reason + ")"
                    : String.format(Locale.ROOT, "; planned: a %s of %d buildings (%d wanted), %d streets%s",
                    FORMS[plan.form.ordinal()], plan.placedBuildings, plan.targetBuildings, plan.streets.size(), plan.hasQuay ? ", quay" : ""));
        });
    }

    /** {@code /td-village roads}: the roads of the nearest settlement (from the settlement list; never generates). */
    private static int roads(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        if (!RoadNetwork.enabled()) {
            src.sendFailure(Component.literal("Roads are off (worldgen.village_roads in the config)."));
            return 0;
        }
        return search(src, (p, at) -> {
            List<RoadNetwork.PlacedLink> links = RoadNetwork.linksOf(p.s());
            StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "%s at %d, %d: %d roads", SettlementNames.of(p.s()), p.x(), p.s().z(), links.size()));
            String[] cls = {"highway", "main road", "country road", "footpath"};
            for (RoadNetwork.PlacedLink l : links) {
                SettlementIndex.Settlement o = l.l().other(p.s());
                int ox = o.x() + (o.id() == l.l().b.id() ? l.l().bShift : 0) + l.shiftX() + p.shiftX();
                sb.append(String.format(Locale.ROOT, "%n  %s to %s at %d, %d (%d buildings, %.0f blocks)", cls[l.l().cls], SettlementNames.of(o), ox, o.z(), o.buildings(), l.l().length()));
            }
            return sb.toString();
        });
    }

    /** {@code /td-village maps all|discovered}: which settlements the explorer shows. */
    private static int maps(CommandContext<CommandSourceStack> ctx, boolean all) {
        SettlementBook b = SettlementBook.get();
        if (b != null) b.setShowAll(all);
        return maps(ctx);
    }

    /** {@code /td-village maps}: what is set, and how many settlements the player has discovered. */
    private static int maps(CommandContext<CommandSourceStack> ctx) {
        SettlementBook b = SettlementBook.get();
        if (b == null) {
            ctx.getSource().sendFailure(Component.literal("No world is open."));
            return 0;
        }
        net.minecraft.server.level.ServerPlayer p = ctx.getSource().getPlayer();
        long n = p == null ? 0 : b.knownTo(p.getUUID()).stream().map(SettlementBook::of).filter(q -> q != null && q.stands()).count();
        String out = (b.showAll() ? "The explorer shows every settlement of this world." : "The explorer shows players only the settlements they have discovered.")
                + (p == null ? "" : n == 1 ? " You have discovered 1 settlement." : " You have discovered " + n + " settlements.");
        ctx.getSource().sendSuccess(() -> Component.literal(out), false);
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
