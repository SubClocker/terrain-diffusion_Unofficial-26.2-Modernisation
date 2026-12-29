package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Works out the settlements round every player before the ground there is made, so that no chunk has to wait for them:
 *
 * <ol>
 *   <li>the list for the region a player is in and the eight round it, and for the settlements within {@link #SITES} blocks
 *   (monasteries: {@value #ROADS}) where exactly they stand; the nearest first, one at a time on a thread of its own, which
 *   also looks what is missing: that may read regions from the world's folder. Its questions to the terrain models wait
 *   behind the game's own tiles, until somebody comes to need the region being made;</li>
 *   <li>on a second thread the plans of those that new ground comes near to. New ground, not players: in country that has
 *   been made before nobody needs a plan. A plan reads the finished tiles of the whole place, which nobody will need if the
 *   player turns away, so they stand in the last place of all, until a chunk comes to need the plan.</li>
 * </ol>
 *
 * Everything here is a function of the world alone, so it is the same as if it were made when it is needed.
 */
public final class SettlementAhead {
    private static final int EVERY = 40, SITES = 3000, ROADS = 1500;
    /** Ticks without a new attempt after one that failed. */
    private static final int PAUSE = 1200;
    /** Blocks between new ground and the outermost field of a place at which its plan is begun: more than half a minute on horseback. */
    private static final int LEAD = 512;
    /** Side of the squares in which new ground is noted, and the most of them. */
    private static final int SQUARE = 128, SQUARES = 1024;

    static final Work PLACES = new Work("settlements-ahead", LocalTerrainProvider.Behind::open),
            PLANS = new Work("settlement-plans-ahead", LocalTerrainProvider.Behind::last);

    /** Squares with new chunks nobody has looked at yet. */
    private static final ConcurrentHashMap<Long, Boolean> FRESH = WorldCaches.kept(new ConcurrentHashMap<>());
    // Only the thread of the plans uses these.
    /** The world, with its settings, that they belong to. */
    private static Home home;
    /** Places whose plans are wanted. */
    private static final Map<Long, Want> WANTED = new HashMap<>();
    /** Places that need no more work: planned, or found to have no room. */
    private static final Set<Long> DONE = new HashSet<>();

    /** The plan of a place of the list is wanted, as new ground at (x, z) is near. */
    private record Want(SettlementIndex.Placed place, int x, int z) {
    }

    private SettlementAhead() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(SettlementAhead::tick);
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> LocalTerrainProvider.Behind.drop());
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
            PLACES.stopped();
            PLANS.stopped();
        });
    }

    /** A chunk is being made whose middle is at (x, z). */
    static void made(int x, int z) {
        if (FRESH.size() < SQUARES) FRESH.put((long) Math.floorDiv(x, SQUARE) << 32 ^ Math.floorDiv(z, SQUARE) & 0xffffffffL, true);
    }

    private static void tick(MinecraftServer s) {
        if (s.getTickCount() % EVERY != 0 || PLACES.busy.get() && PLANS.busy.get() || !SettlementIndex.enabled()) return;
        ServerLevel ow = s.overworld();
        if (ow == null || !SeaLevelShift.isOurs(ow.getChunkSource().getGenerator())) return;
        int[] at = s.getPlayerList().getPlayers().stream().filter(p -> p.level() == ow)
                .flatMapToInt(p -> java.util.stream.IntStream.of(p.getBlockX(), p.getBlockZ())).toArray();
        if (at.length == 0) return;
        int sight = 16 * s.getPlayerList().getViewDistance();
        PLACES.go(s.getTickCount(), () -> next(at));
        PLANS.go(s.getTickCount(), () -> wanted(at, sight));
    }

    /** Things made ahead of time, one after the other, on a thread of their own. */
    static final class Work {
        private final String name;
        private final Function<Thread, LocalTerrainProvider.Behind> place;
        private final AtomicBoolean busy = new AtomicBoolean();
        private volatile boolean failed;
        private int pausedUntil;

        private Work(String name, Function<Thread, LocalTerrainProvider.Behind> place) {
            this.name = name;
            this.place = place;
        }

        private void stopped() {
            failed = false;
            pausedUntil = 0;
        }

        /** Looks for something to do, unless something is being done or it is too early after a failure. */
        private void go(int tick, java.util.function.Supplier<Runnable> next) {
            if (busy.get()) return;
            if (failed) {
                failed = false;
                pausedUntil = tick + PAUSE;
            }
            if (tick >= pausedUntil) start(next);
        }

        /** @return the thread that looks for something to do and does it, or null when another one is at it */
        Thread start(java.util.function.Supplier<Runnable> next) {
            if (!busy.compareAndSet(false, true)) return null;
            LocalTerrainProvider.Behind[] b = new LocalTerrainProvider.Behind[1];
            Thread t = new Thread(() -> {
                try {
                    Runnable r = next.get();
                    SettlementIndex.missed();   // (what the search did not know is nobody else's question)
                    if (r == null) return;
                    r.run();
                    failed = SettlementIndex.missed();
                } finally {
                    b[0].close();
                    busy.set(false);
                }
            }, name);
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            b[0] = place.apply(t);
            t.start();
            return t;
        }
    }

    // ------------------------------------------------------------------ lists and places

    /** What is to be worked out next for players at these blocks (x, z of each); null: nothing. */
    private static Runnable next(int[] players) {
        long best = Long.MAX_VALUE;
        int[] at = null;
        SettlementIndex.Placed site = null;
        for (int k = 0; k < players.length; k += 2) {
            int[] q = SettlementIndex.missingNear(players[k], players[k + 1]);
            if (q != null && q[2] < best) {
                best = q[2];
                at = q;
                site = null;
            }
            SettlementIndex.Undecided u = SettlementIndex.undecidedNear(players[k], players[k + 1], SITES);
            if (u != null && u.blocks() < best) {
                best = u.blocks();
                site = u.place();
            }
        }
        if (site != null) {
            SettlementIndex.Placed of = site;
            return () -> SettlementIndex.onGround(of);
        }
        if (at != null) {
            int x = at[0], z = at[1];
            return () -> SettlementIndex.in(x, z, x + 1, z + 1);
        }
        // the lights of the coast, the monasteries and the castles follow from the settlements, so they come after them
        for (int k = 0; k < players.length; k += 2) {
            Runnable more = CoastLights.undecidedNear(players[k], players[k + 1], SITES);
            if (more == null) more = Monasteries.undecidedNear(players[k], players[k + 1], ROADS);
            if (more == null) more = Castles.undecidedNear(players[k], players[k + 1], SITES);
            if (more == null) more = MonasteryRoads.undecidedNear(players[k], players[k + 1], ROADS);
            if (more != null) return more;
        }
        return null;
    }

    // ------------------------------------------------------------------ plans

    /** The plan to be made next for players at these blocks who see so many blocks far; null: none. */
    static Runnable wanted(int[] players, int sight) {
        if (home != Home.now()) {   // another world, or a setting of this one was changed while it is open
            home = Home.now();
            WANTED.clear();
            DONE.clear();
        }
        for (long k : List.copyOf(FRESH.keySet())) {
            FRESH.remove(k);
            int x = (int) (k >> 32) * SQUARE + SQUARE / 2, z = (int) k * SQUARE + SQUARE / 2;
            if (away(players, x, z) > sight + LEAD) continue;
            for (SettlementIndex.Placed p : near(x, z)) WANTED.putIfAbsent(p.s().id(), new Want(p, x, z));
            if (SettlementIndex.missed()) FRESH.put(k, true);   // (the list is still being made there)
        }
        Want next = null;
        double best = Double.MAX_VALUE;
        for (Iterator<Want> i = WANTED.values().iterator(); i.hasNext(); ) {
            Want w = i.next();
            SettlementIndex.Settlement q = w.place.s();
            double d = away(players, w.place.x(), q.z()) - Land.bound(q);
            if (d > sight + 2 * LEAD + SettlementIndex.reach(q)) i.remove();   // they have gone elsewhere
            else if (d < best) {
                best = d;
                next = w;
            }
        }
        if (next == null || !SettlementPlanner.room()) return null;
        WANTED.remove(next.place.s().id());
        Want w = next;
        return () -> plan(w.place, w.x, w.z);
    }

    /** Blocks from (x, z) to the nearest of the players. */
    private static double away(int[] players, int x, int z) {
        double d = Double.MAX_VALUE;
        for (int k = 0; k < players.length; k += 2) d = Math.min(d, Math.hypot(x - players[k], z - players[k + 1]));
        return d;
    }

    /** The places whose plans are worth making because of new ground at (x, z), as far as it is known where they stand. */
    private static List<SettlementIndex.Placed> near(int x, int z) {
        int far = LEAD + (int) Math.ceil(Land.bound(100)) + SettlementIndex.maxReach();
        List<SettlementIndex.Placed> all = SettlementIndex.known(x - far, z - far, x + far, z + far);
        all.removeIf(p -> {
            if (DONE.contains(p.s().id())) return true;
            SettlementIndex.Standing at = SettlementIndex.peek(p);
            return at.decided() ? at.place() == null || !worth(at.place(), x, z, 0) : !worth(p, x, z, SettlementIndex.reach(p.s()));
        });
        return all;
    }

    private static boolean worth(SettlementIndex.Placed p, int x, int z, int slack) {
        return Math.hypot(p.x() - x, p.s().z() - z) < Land.bound(p.s()) + LEAD + slack;
    }

    /** Decides where a listed place stands and plans it if it is near (x, z). */
    static void plan(SettlementIndex.Placed listed, int x, int z) {
        long begun = System.nanoTime();
        SettlementIndex.Placed p = SettlementIndex.onGround(listed);
        boolean known = !SettlementIndex.missed(), near = known && p != null && worth(p, x, z, 0);
        if (near && SettlementPlanner.ahead(p.s(), begun).less) known = false;
        if (!known) SettlementIndex.miss();   // (the next new ground asks again)
        else if (p == null || near) DONE.add(listed.s().id());
    }
}
