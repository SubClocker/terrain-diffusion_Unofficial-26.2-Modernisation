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
 * answer follows. Where the maps show only what was discovered ({@link SettlementBook#showAll}), players who are not
 * operators hear of the settlements they have discovered and of no other.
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

    /**
     * A settlement for an answer: at (x, z) in the frame of who asked, {@code shift} blocks from the list's.
     *
     * @param only the ids of the settlements that may be named, or null: all
     */
    private record Found(SettlementIndex.Settlement s, int x, int z, int shift, java.util.Set<Long> only, int[] from) {
        long away() {
            return Math.round(Math.hypot(x - from[0], z - from[1]));
        }
    }

    /** The settlement nearest to {@code at} of those a player knows, or null. Waits for its region of the list. */
    private static Found known(SettlementBook b, java.util.UUID who, int[] at) {
        SettlementBook.Place p = b.nearestKnown(who, at[0], at[1]);
        SettlementIndex.Settlement s = p == null ? null : SettlementIndex.listed(p.id(), true);
        if (s == null) return null;
        int turns = SettlementBook.turns(p.x(), at[0]);
        return new Found(s, p.x() + turns, p.z(), turns, b.knownTo(who), at);
    }

    /** Finds the settlement nearest to the source away from the main thread and answers with what {@code text} makes of it. */
    private static int search(CommandSourceStack src, java.util.function.Function<Found, String> text) {
        if (!SettlementIndex.enabled()) {
            src.sendFailure(Component.literal("Settlements are off (worldgen.villages in the config)."));
            return 0;
        }
        if (!SEARCHING.compareAndSet(false, true)) {
            src.sendFailure(Component.literal("Still searching for a settlement."));
            return 0;
        }
        int[] at = {(int) Math.floor(src.getPosition().x), (int) Math.floor(src.getPosition().z)};
        SettlementBook book = SettlementBook.get();
        net.minecraft.server.level.ServerPlayer player = src.getPlayer();
        java.util.UUID who = book == null || book.showAll() || player == null || Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(src) ? null : player.getUUID();
        Thread t = new Thread(() -> {
            String out = null, none = "The search for settlements failed, see the log.";
            try {
                SettlementIndex.missed();
                int far = 64 * SettlementIndex.cellBlocks();
                SettlementIndex.Placed p = who != null ? null : SettlementIndex.nearest(at[0], at[1], far, REGIONS);
                Found f = who != null ? known(book, who, at) : p == null ? null : new Found(p.s(), p.x(), p.s().z(), p.shiftX(), null, at);
                if (f != null) out = text.apply(f);
                else if (who != null) none = "You have not discovered a settlement yet.";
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
        return search(ctx.getSource(), f -> {
            SettlementIndex.Settlement s = f.s;
            SettlementPlan plan = SettlementPlanner.peek(s.id());
            SettlementBook.Place built = SettlementBook.of(s.id());
            String msg = String.format(Locale.ROOT, "%s at %d, %d (%d blocks away): about %d buildings, %s%s, suitability %.2f, footprint radius %d",
                    SettlementNames.of(s), f.x, f.z, f.away(), s.buildings(), s.livelihood().name().toLowerCase(Locale.ROOT),
                    s.kind() == SiteKind.LAND ? "" : " at a " + s.kind().name().toLowerCase(Locale.ROOT).replace('_', ' '), s.suitability(), s.radius());
            if (plan == null && built != null && built.built()) return msg + (built.stands() ? "; generated, " + built.buildings() + " buildings" : "; site rejected");
            if (plan == null) return msg + "; not generated yet" + (SettlementIndex.peek(new SettlementIndex.Placed(s, 0)).decided() ? "" : ", its exact spot is not known yet");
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
        return search(src, f -> {
            List<RoadNetwork.PlacedLink> links = RoadNetwork.linksOf(f.s).stream().filter(l -> f.only == null || f.only.contains(l.l().other(f.s).id())).toList();
            StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "%s at %d, %d: %d roads%s", SettlementNames.of(f.s), f.x, f.z, links.size(), f.only == null ? "" : " to settlements you have discovered"));
            String[] cls = {"highway", "main road", "country road", "footpath"};
            for (RoadNetwork.PlacedLink l : links) {
                SettlementIndex.Settlement o = l.l().other(f.s);
                int ox = o.x() + (o.id() == l.l().b.id() ? l.l().bShift : 0) + l.shiftX() + f.shift;
                String name = SettlementNames.of(o), way = cls[l.l().cls];
                if (RoadNetwork.lone(o)) {
                    // a monastery at its gate, as far as that is known
                    SettlementIndex.Standing at = MonasteryRoads.is(o) ? MonasteryRoads.peek(new SettlementIndex.Placed(o, ox - o.x())) : null;
                    if (at != null && at.place() != null) {
                        ox = at.place().x();
                        o = at.place().s();
                    }
                    boolean open = at != null && at.place() == null;   // (it is not told as long as nobody knows whether it stands)
                    sb.append(String.format(Locale.ROOT, "%n  %s to %s %d, %d (%.0f blocks)", way, CastleRoads.is(o) ? "the castle at" : open ? "a monastery, if there is room for one near" : "the monastery " + name + " at", ox, o.z(), l.l().length()));
                    continue;
                }
                SettlementBook.Place built = SettlementBook.of(o.id());   // (the list's number is a guess from before the ground is known)
                String size = built == null || !built.built() ? "about " + o.buildings() + " buildings" : built.stands() ? built.buildings() + " buildings" : "site rejected";
                sb.append(String.format(Locale.ROOT, "%n  %s to %s at %d, %d (%s, %.0f blocks)", way, name, ox, o.z(), size, l.l().length()));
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
        String out = String.format(Locale.ROOT, "Travellers: %d on the roads; spawned %d (%d on foot, %d riding, %d traders), arrived %d (stayed %d, no bed and went on %d), set out %d, left unseen %d, pushed on %d, dismounted %d, gave up %d, removed far from players %d, removed on load %d",
                Travellers.active(), s.spawned, s.walkers, s.riders, s.traders, s.arrived, s.joined, s.wentOn, s.setOut, s.ledAway, s.pushes, s.dismounts, s.gaveUp, s.despawnedFar, s.removedOnLoad);
        ctx.getSource().sendSuccess(() -> Component.literal(out), false);
        return 1;
    }
}
