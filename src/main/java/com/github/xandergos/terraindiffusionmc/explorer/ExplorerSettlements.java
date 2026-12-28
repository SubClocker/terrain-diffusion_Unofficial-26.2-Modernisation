package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.village.Castles;
import com.github.xandergos.terraindiffusionmc.village.CoastLights;
import com.github.xandergos.terraindiffusionmc.village.Livelihood;
import com.github.xandergos.terraindiffusionmc.village.Monasteries;
import com.github.xandergos.terraindiffusionmc.village.RoadNetwork;
import com.github.xandergos.terraindiffusionmc.village.SettlementBook;
import com.github.xandergos.terraindiffusionmc.village.SettlementIndex;
import com.github.xandergos.terraindiffusionmc.village.SiteClimate;
import com.github.xandergos.terraindiffusionmc.village.Sights;
import com.github.xandergos.terraindiffusionmc.village.SiteKind;
import com.github.xandergos.terraindiffusionmc.village.TownMap;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * The world's settlements, the roads between them, the lights on its coasts and its monasteries for the explorer: the
 * game's own list ({@link SettlementIndex}, {@link RoadNetwork}, {@link Sights}). It is made region by region from the coarse terrain and the rivers, so land that nobody has
 * surveyed yet is not empty but unknown; every answer says which land that is.
 *
 * <p><b>Possible, certain, built.</b> The list says where settlements are meant to be. The ground has the last word: it
 * decides the exact spot and the size, or that nothing stands there. {@link #json} therefore gives every place a
 * {@code state}: {@code possible} (from the list, its ground is not made yet), {@code certain} (the game knows where it
 * stands: {@link SettlementIndex#peek}) or {@code built} (written down in the world's {@link SettlementBook}). A place known
 * to stay empty is left out.
 *
 * <p><b>Whose map.</b> A world can be set to show players only the settlements they have discovered. Every question
 * therefore comes with the {@link Eyes} of the page that asks. Then nothing is surveyed for it, what it may not see is not
 * counted either, and a question about such a place is answered as if there were none.
 *
 * <p><b>Squares and their survey.</b> The world is read in squares of {@value #CELLS} coarse cells (245 km). A request never
 * waits: it answers with what is known, and leaves a {@link Wish} for the rest, which takes the place of the page's last
 * one. One thread surveys the wished squares, nearest first and one run of the coarse terrain model at a time, each
 * queued behind the game's own tiles ({@link LocalTerrainProvider#getHydroCoarse}). So a square that leaves the view is
 * let go before its next run, and a page that is closed is forgotten after {@value #WISH_S} seconds.
 *
 * <p>{@link #json} is the one description of a settlement; anything that draws settlements reads this form.
 */
final class ExplorerSettlements {
    private static final Logger LOG = LoggerFactory.getLogger(ExplorerSettlements.class);

    private ExplorerSettlements() {}

    /** Coarse cells per side of a square. */
    static final int CELLS = 32;
    /** Buildings from which a place is called a village, a large village (joined by trunk roads) and a town. */
    static final int VILLAGE = 8, LARGE = RoadNetwork.BIG, TOWN = 30;
    private static final int MAX_AREAS = 4000;

    /** What a page may see: {@code all} settlements and {@link Sights}, or those {@code known} to its player ({@code why} there are none, when it is not known who that is). */
    record Eyes(boolean all, Set<Long> known, Set<Long> sights, String why) {
        static final Eyes ALL = new Eyes(true, Set.of(), Set.of(), null);

        boolean see(SettlementIndex.Settlement s) {
            return all || known.contains(s.id());
        }

        boolean see(RoadNetwork.Link l) {
            return see(l.a) && (RoadNetwork.lone(l.b) ? all || sights.contains(Sights.id(l.b)) : see(l.b));
        }
    }

    /** A square: its settlements, the roads that start at them (each road belongs to its lower-id end), and the ids of its {@link Sights}. */
    private static final class Area {
        /** The world it is of ({@link #key}): nothing read in another one goes in here. */
        final String of;
        /** Null: not surveyed yet. */
        volatile List<SettlementIndex.Settlement> places;
        volatile List<RoadNetwork.Link> roads;
        volatile List<Long> sights;
        /** The survey failed: not tried again before this ({@link System#nanoTime}). */
        volatile long notBefore = System.nanoTime();

        Area(String of) {
            this.of = of;
        }

        boolean may() {
            return System.nanoTime() - notBefore >= 0;
        }
    }

    private static final Map<Long, Area> AREAS = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Area> e) {
            return size() > MAX_AREAS;
        }
    };
    private static String world = "";
    /** Settlements whose roads are worked out for a player who knows them, alone in an {@link Area} each. */
    private static final Map<Long, Area> LONE = new java.util.concurrent.ConcurrentHashMap<>();

    // =========================================================================
    // The squares
    // =========================================================================

    /** Width (blocks) of a square. */
    static int size() {
        return CELLS * 256 * WorldScaleManager.getCurrentScale();
    }

    /** Squares round the planet (0: an endless world). */
    private static int around() {
        return WorldPlanet.active() ? (int) (WorldPlanet.periodBlocks() / size()) : 0;
    }

    /** Rows of squares from pole to pole: {first, last}. */
    private static int[] rows() {
        if (!WorldPlanet.active()) return new int[]{-30_000_000 / size() - 1, 30_000_000 / size()};
        int p = (int) Math.ceil(WorldPlanet.poleBlocks() / (double) size());
        return new int[]{-p, p - 1};
    }

    static int wrap(int b) {
        int n = around();
        return n > 0 ? Math.floorMod(b + n / 2, n) - n / 2 : b;
    }

    /** Which world is being played, replaceable for tools. */
    static volatile java.util.function.Supplier<String> worldKey = ExplorerTiles::worldKey;

    /** What the kept squares belong to; a world that is closed and opened again is another one ({@link SettlementIndex#opened}). */
    static String key() {
        return worldKey.get() + "-" + SettlementIndex.opened() + "-" + SettlementIndex.rarity() + "-" + SettlementIndex.enabled() + "-" + RoadNetwork.enabled();
    }

    /** The square (a, b) (row, column; b within the planet) of world {@code w}. */
    private static Area area(String w, int a, int b) {
        synchronized (AREAS) {
            if (!w.equals(world)) {
                AREAS.clear();
                LONE.clear();
                world = w;
            }
            return AREAS.computeIfAbsent((long) a << 32 ^ b & 0xffffffffL, k -> new Area(w));
        }
    }

    /** The settlements of a square as far as they are known; {@link Area#places} is set when that is all of them. Never waits. */
    private static List<SettlementIndex.Settlement> look(Area r, int a, int b) {
        List<SettlementIndex.Settlement> l = r.places;
        if (l != null) return l;
        SettlementIndex.missed();
        int n = size();
        l = new ArrayList<>();
        for (SettlementIndex.Placed p : SettlementIndex.known(b * n, a * n, (b + 1) * n, (a + 1) * n)) l.add(p.s());
        if (!SettlementIndex.missed() && r.of.equals(key())) r.places = l;
        return l;
    }

    /** The settlements of the list that a player knows. Never waits: they have been built, so the list has them. */
    private static List<SettlementIndex.Settlement> theirs(Eyes e) {
        List<SettlementIndex.Settlement> l = new ArrayList<>();
        for (long id : e.known) {
            SettlementIndex.Settlement s = SettlementIndex.listed(id);
            if (s != null && !Now.of(s).empty()) l.add(s);
        }
        return l;
    }

    /** The square, {row, column}, a settlement is listed in. */
    private static int[] square(SettlementIndex.Settlement s) {
        return new int[]{Math.floorDiv(s.z(), size()), wrap(Math.floorDiv(s.x(), size()))};
    }

    /** The roads of one settlement, for a player who knows it. */
    private static Area lone(String w, SettlementIndex.Settlement s) {
        area(w, 0, 0);   // (another world: forgets the old one)
        return LONE.computeIfAbsent(s.id(), k -> {
            Area a = new Area(w);
            a.places = List.of(s);
            return a;
        });
    }

    // =========================================================================
    // The survey
    // =========================================================================

    /**
     * Squares {row, column} a page needs, the most wanted first, with their roads and sights or not, until a time ({@link System#nanoTime});
     * and single settlements whose roads it needs ({@link #lone}).
     */
    private record Wish(String world, List<int[]> squares, boolean roads, boolean sights, List<Area> lone, long until) {
    }

    /** How long (s) a wish stands when it is not renewed; the pages ask every second or so. */
    private static final int WISH_S = 5;
    /** How long (s) the surveying thread waits for the next wish before it ends. */
    static volatile int idleS = 20;
    /** After a failed survey (the terrain models could not run), the next try at the earliest (s). */
    private static final int AGAIN_S = 60;
    /**
     * The runs of the coarse model: one run gives {@value #RUN} x {@value #RUN} cells, the next one starts {@value #STEP} cells
     * on. The drainage network reads up to {@value #RIM} cells round the square for its places.
     */
    private static final int STEP = 48, RUN = 64, RIM = 56;

    /** Runs the coarse terrain model for cell (ci, cj): for tools, which have none. */
    interface Coarse {
        void run(int ci, int cj) throws Exception;
    }

    static volatile Coarse coarse = (ci, cj) -> LocalTerrainProvider.getHydroCoarse(ci, cj, ci + 1, cj + 1);

    private static final Map<String, Wish> WISHES = new LinkedHashMap<>();
    private static Thread surveyor;
    private static int turn;

    /** What {@code who} (the map or the search of one page) needs now; it takes the place of what it needed before. */
    private static void want(String who, String w, List<int[]> squares, boolean roads, boolean sights, List<Area> lone) {
        if (who == null) return;
        synchronized (WISHES) {
            WISHES.remove(who);
            if (squares.isEmpty() && lone.isEmpty()) return;
            WISHES.put(who, new Wish(w, List.copyOf(squares), roads, sights, List.copyOf(lone), System.nanoTime() + WISH_S * 1_000_000_000L));
            if (surveyor == null) begin();
            WISHES.notifyAll();
        }
    }

    /** Starts the surveying thread. With {@link #WISHES} held. */
    private static void begin() {
        surveyor = new Thread(ExplorerSettlements::survey, "terrain-explorer-settlements");
        surveyor.setDaemon(true);
        surveyor.setPriority(Thread.MIN_PRIORITY);
        surveyor.start();
    }

    /** The explorer is closed. */
    static void close() {
        synchronized (WISHES) {
            WISHES.clear();
        }
        synchronized (Spot.class) {
            if (spot != null) spot.wish.drop();
            spot = null;
        }
    }

    private enum Of { PLACES, ROADS, SIGHTS }

    /** One square, and what of it is to be worked out. */
    private record Task(Area area, int a, int b, Of what) {
    }

    /** The next work, the wishes taking turns; null when there is none for a while: the thread then ends. */
    private static Task next(String w) throws InterruptedException {
        long idle = System.nanoTime() + idleS * 1_000_000_000L;
        synchronized (WISHES) {
            while (true) {
                String is = key();
                if (!w.equals(is)) {   // another world: this thread knows only the old one
                    WISHES.values().removeIf(q -> !q.world.equals(is));
                    surveyor = null;
                    if (!WISHES.isEmpty()) begin();
                    return null;
                }
                long now = System.nanoTime();
                WISHES.values().removeIf(q -> now - q.until > 0 || !q.world.equals(w));
                List<Wish> l = new ArrayList<>(WISHES.values());
                for (int k = 0; k < l.size(); k++) {
                    Task t = task(l.get((k + turn) % l.size()), w);
                    if (t == null) continue;
                    turn = (k + turn) % l.size() + 1;
                    return t;
                }
                if (now - idle > 0) {
                    surveyor = null;
                    return null;
                }
                WISHES.wait(500);
            }
        }
    }

    private static Task task(Wish q, String w) {
        for (int[] s : q.squares) {
            Area r = area(w, s[0], wrap(s[1]));
            if (r.places == null && r.may()) return new Task(r, s[0], wrap(s[1]), Of.PLACES);
        }
        if (RoadNetwork.enabled()) for (Area r : q.lone) if (r.roads == null && r.may()) return new Task(r, 0, 0, Of.ROADS);
        if (!q.roads && !q.sights) return null;
        int[] rows = rows();
        for (Of what : new Of[]{Of.ROADS, Of.SIGHTS}) for (int[] s : q.squares) {
            Area r = area(w, s[0], wrap(s[1]));
            if (r.places == null || (what == Of.SIGHTS ? r.sights != null || !q.sights : r.roads != null || !q.roads || !RoadNetwork.enabled()) || !r.may()) continue;
            // a road's rank and whether a headland has a light or a valley a monastery follow from the places round it: the squares beside this one come first
            boolean all = true;
            for (int a = Math.max(rows[0], s[0] - 1); a <= Math.min(rows[1], s[0] + 1); a++) for (int b = s[1] - 1; b <= s[1] + 1; b++) {
                Area o = area(w, a, wrap(b));
                if (o.places != null) continue;
                if (o.may()) return new Task(o, a, wrap(b), Of.PLACES);
                all = false;
            }
            if (all) return new Task(r, s[0], wrap(s[1]), what);
        }
        return null;
    }

    private static void survey() {
        String w = key();
        // runs of the coarse model made for this list, which the terrain keeps for a while
        java.util.Set<Long> made = java.util.Collections.newSetFromMap(new LinkedHashMap<>(64, 0.75f, false) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, Boolean> e) {
                return size() > 400;
            }
        });
        while (true) {
            Task t = null;
            try {
                t = next(w);
                if (t == null) return;
                if (t.what == Of.ROADS) {
                    List<RoadNetwork.Link> l = roads(t.area.places);
                    if (w.equals(key())) t.area.roads = l;
                } else if (t.what == Of.SIGHTS) {
                    List<Long> l = sights(t.a, t.b);
                    if (w.equals(key())) t.area.sights = l;
                } else {
                    if (look(t.area, t.a, t.b) != null && t.area.places != null) continue;   // the game has surveyed it, or the world's folder has it
                    int[] run = run(t.a, t.b, made);
                    if (run != null) {
                        coarse.run(run[0] * STEP + 24, run[1] * STEP + 24);   // a cell of this run alone
                        made.add((long) run[0] << 32 ^ run[1] & 0xffffffffL);
                        continue;
                    }
                    region(t.a, t.b);
                }
            } catch (InterruptedException e) {
                synchronized (WISHES) {
                    surveyor = null;
                }
                return;
            } catch (Throwable e) {
                LOG.warn("The explorer could not survey the settlements of an area", e);
                if (t == null) {   // no world to work for
                    synchronized (WISHES) {
                        surveyor = null;
                    }
                    return;
                }
                t.area.notBefore = System.nanoTime() + AGAIN_S * 1_000_000_000L;
                java.util.concurrent.locks.LockSupport.parkNanos(5_000_000_000L);   // the next square would fare no better at once
            }
        }
    }

    /**
     * Has the list make its first missing region of square (a, b): it is made in regions of half a square's side. One at a
     * time, so that the next wish counts soon; a region once begun is finished, since the game may be waiting for it too.
     */
    private static void region(int a, int b) {
        int n = size(), h = n / 2;
        for (int k = 0; k < 4; k++) {
            int x = b * n + (k & 1) * h, z = a * n + (k >> 1) * h;
            SettlementIndex.missed();
            SettlementIndex.known(x, z, x + h, z + h);
            if (!SettlementIndex.missed()) continue;
            SettlementIndex.in(x, z, x + h, z + h);
            if (SettlementIndex.missed()) throw new IllegalStateException("The terrain models gave no land.");
            return;
        }
    }

    /** The run of the coarse model nearest to the middle of square (a, b) that it needs and that is not in {@code made}, or null. */
    private static int[] run(int a, int b, java.util.Set<Long> made) {
        int i0 = Math.floorDiv(a * CELLS - RIM - RUN, STEP) + 1, i1 = Math.floorDiv((a + 1) * CELLS + RIM - 1, STEP);
        int j0 = Math.floorDiv(b * CELLS - RIM - RUN, STEP) + 1, j1 = Math.floorDiv((b + 1) * CELLS + RIM - 1, STEP);
        int[] best = null;
        double bd = 1e9;
        for (int i = i0; i <= i1; i++) for (int j = j0; j <= j1; j++) {
            if (made.contains((long) i << 32 ^ j & 0xffffffffL)) continue;
            double d = Math.hypot(i * STEP + RUN / 2.0 - (a + 0.5) * CELLS, j * STEP + RUN / 2.0 - (b + 0.5) * CELLS);
            if (d < bd) {
                bd = d;
                best = new int[]{i, j};
            }
        }
        return best;
    }

    private static List<RoadNetwork.Link> roads(List<SettlementIndex.Settlement> places) {
        List<RoadNetwork.Link> l = new ArrayList<>();
        RoadNetwork.missed();
        for (SettlementIndex.Settlement s : places)
            for (RoadNetwork.Nb nb : RoadNetwork.neighbours(s)) {
                if (nb.s().id() < s.id()) continue;
                RoadNetwork.Link x = RoadNetwork.link(s, nb).link();
                if (x != null) l.add(x);
            }
        for (SettlementIndex.Settlement s : places) l.addAll(RoadNetwork.toMonasteries(s));
        if (RoadNetwork.missed()) throw new IllegalStateException("The terrain models gave no land for the roads.");
        return l;
    }

    /** The roads of a square or a place, and those to castles as far as they are decided by now; null: not worked out. */
    private static List<RoadNetwork.Link> roads(Area a) {
        List<RoadNetwork.Link> rd = a.roads;
        if (rd == null || a.places == null) return rd;
        List<RoadNetwork.Link> all = null;
        for (SettlementIndex.Settlement s : a.places) {
            RoadNetwork.Link c = RoadNetwork.toCastle(s);
            if (c == null) continue;
            if (all == null) all = new ArrayList<>(rd);
            all.add(c);
        }
        return all == null ? rd : all;
    }

    private static List<Long> sights(int a, int b) {
        int n = size();
        SettlementIndex.missed();
        List<Long> l = Sights.in(b * n, a * n, (b + 1) * n, (a + 1) * n);
        if (SettlementIndex.missed()) throw new IllegalStateException("The terrain models gave no land for the lights, monasteries and castles.");
        return l;
    }

    // =========================================================================
    // One settlement, one road, one light or monastery
    // =========================================================================

    private static final MethodHandle NAMES = names();

    private static MethodHandle names() {
        try {
            return MethodHandles.publicLookup().findStatic(Class.forName("com.github.xandergos.terraindiffusionmc.village.SettlementNames"),
                    "of", MethodType.methodType(String.class, SettlementIndex.Settlement.class));
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    /** The name of a settlement, as its signposts have it (two places can share one); null while the world gives none. */
    static String name(SettlementIndex.Settlement s) {
        if (NAMES == null) return null;
        try {
            return (String) NAMES.invokeExact(s);
        } catch (Throwable t) {
            return null;
        }
    }

    static String kind(int buildings) {
        return buildings >= TOWN ? "town" : buildings >= LARGE ? "large village" : buildings >= VILLAGE ? "village" : "hamlet";
    }

    static String id(SettlementIndex.Settlement s) {
        return Long.toHexString(s.id());
    }

    /** The rank of a road: highway (between towns), main, road (country road), path (footpath). */
    static String rank(RoadNetwork.Link l) {
        return switch (l.cls) {
            case RoadNetwork.PATH -> "path";
            case RoadNetwork.ROAD -> "road";
            case RoadNetwork.TRUNK -> "main";
            default -> "highway";
        };
    }

    /** The way by road from the middle of one place to the middle of the other (blocks): the road between them and its ends in both; to a monastery or a castle it ends at the gate. */
    static long length(RoadNetwork.Link l) {
        return Math.round(l.length() + Math.hypot(l.pax - l.a.x(), l.paz - l.a.z()) + (RoadNetwork.lone(l.b) ? 0 : Math.hypot(l.pbx - l.bx(), l.pbz - l.b.z())));
    }

    /** A road of the main lines, which stays in wide views. */
    static boolean major(RoadNetwork.Link l) {
        return l.cls != RoadNetwork.PATH && l.cls != RoadNetwork.ROAD;
    }

    /**
     * What is known of a listed settlement by now: where it stands and with how many buildings ({@code s}: the listed one
     * while it is only possible, null when nothing stands there), and what is written of it once the game has built it.
     */
    private record Now(SettlementIndex.Settlement s, boolean certain, SettlementBook.Place book, SettlementIndex.About about) {
        static Now of(SettlementIndex.Settlement listed) {
            SettlementBook.Place p = SettlementBook.of(listed.id());
            // (with other settings the list has another place under this id)
            int far = SettlementIndex.maxReach() * 4;
            if (p != null && p.built() && Math.abs(p.x() - listed.x()) <= far && Math.abs(p.z() - listed.z()) <= far) return new Now(p.stands() ? listed : null, true, p, null);
            SettlementIndex.Standing st = SettlementIndex.peek(new SettlementIndex.Placed(listed, 0));
            return !st.decided() ? new Now(listed, false, null, SettlementIndex.about(listed)) : new Now(st.place() == null ? null : st.place().s(), true, null, null);
        }

        boolean empty() {
            return s == null;
        }

        int buildings() {
            return s == null ? 0 : book != null ? book.buildings() : s.buildings();
        }

        int x() {
            return book != null ? book.x() : about != null ? about.x() : s.x();
        }

        int z() {
            return book != null ? book.z() : about != null ? about.z() : s.z();
        }
    }

    /** Buildings of a place as far as is known; 0 when nothing stands there. */
    static int buildings(SettlementIndex.Settlement s) {
        return Now.of(s).buildings();
    }

    /**
     * A settlement: {@code id}, {@code name} (left out while there are none), {@code x} and {@code z} of its centre,
     * {@code buildings}, {@code kind} (hamlet, village, large village, town), {@code lives} (farming, herding, fishing,
     * harbour), {@code site} (why it was founded there: river bank, confluence, ...; left out where it is only the land),
     * {@code core} and {@code radius} (blocks: the built-up part and with its fields), {@code state} (possible, certain,
     * built; empty: nothing stands there), {@code at} its listed centre, by which {@link #card} finds it, for a possible
     * one {@code about}, the blocks round (x, z) within which it stands, and for a built one the {@code version} of its
     * {@link #plan}.
     */
    static Map<String, Object> json(SettlementIndex.Settlement listed) {
        return json(listed, Now.of(listed));
    }

    private static Map<String, Object> json(SettlementIndex.Settlement listed, Now now) {
        SettlementBook.Place p = now.empty() ? null : now.book;
        SettlementIndex.Settlement s = now.empty() ? listed : now.s;
        int n = now.empty() ? listed.buildings() : now.buildings();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id(listed));
        String name = name(listed);
        if (name != null) m.put("name", name);
        m.put("x", now.empty() ? listed.x() : now.x());
        m.put("z", now.empty() ? listed.z() : now.z());
        m.put("buildings", n);
        m.put("kind", kind(n));
        m.put("lives", listed.livelihood().name().toLowerCase(Locale.ROOT));
        if (listed.kind() != SiteKind.LAND) m.put("site", listed.kind().name().toLowerCase(Locale.ROOT).replace('_', ' '));
        m.put("core", p != null ? p.core() : s.coreRadius());
        m.put("radius", p != null ? p.radius() : s.radius());
        m.put("state", now.empty() ? "empty" : p != null ? "built" : now.certain ? "certain" : "possible");
        m.put("at", new int[]{listed.x(), listed.z()});
        if (now.about != null) m.put("about", now.about.radius());
        if (p != null) m.put("version", p.version());
        return m;
    }

    /**
     * A road: {@code rank}, {@code width} and {@code length} in blocks, its ends' ids ({@code to} may be one of the {@link Sights}, then with {@code what}), its {@code line} x, z, x, z..., led to
     * where its villages stand as far as that is known.
     */
    static Map<String, Object> json(RoadNetwork.Link listed) {
        RoadNetwork.Link l = RoadNetwork.asKnown(listed);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("rank", rank(l));
        m.put("width", l.width);
        m.put("length", length(l));
        m.put("from", id(l.a));
        m.put("to", end(l));
        if (RoadNetwork.lone(l.b)) m.put("what", (Sights.castle(Sights.id(l.b)) != null ? What.CASTLE : What.MONASTERY).name().toLowerCase(Locale.ROOT));
        int[] line = new int[l.xs.length * 2];
        for (int i = 0; i < l.xs.length; i++) {
            line[2 * i] = (int) Math.round(l.xs[i]);
            line[2 * i + 1] = (int) Math.round(l.zs[i]);
        }
        m.put("line", line);
        return m;
    }

    /** The id of the end b of a road: a settlement, or a monastery or a castle. */
    static String end(RoadNetwork.Link l) {
        return RoadNetwork.lone(l.b) ? Long.toHexString(Sights.id(l.b)) : id(l.b);
    }

    /** What one of the {@link Sights} is called in a search: a light, a monastery or a castle. */
    enum What { LIGHT, MONASTERY, CASTLE }

    private static final String[] CASTLES = {"watch tower", "small castle", "castle", "large castle"};

    /**
     * One of the {@link Sights}, or null when the ground has no room for it: {@code id}, {@code what} (light, monastery, castle),
     * {@code kind} (lighthouse, rock light, beacon; hermitage, monastery, abbey; watch tower, small castle, castle, large castle), {@code x}, {@code z}, {@code state} (certain,
     * or possible with {@code about}, the blocks round (x, z) within which it stands), and {@code near}: the settlement it
     * belongs to, unless {@code eyes} do not know it. A certain light says how it shows ({@link #show}); a monastery says
     * whether it is a {@code ruin}, and once it is certain its {@code radius} with its fields, how the
     * ground lies ({@code place}) and what it {@code lives} from. A castle says whether it is a {@code ruin} or held by
     * {@code pillagers}, and once it is certain its {@code radius}, its {@code place} and what it {@code watches}. Both have a
     * {@code version} once there is a map of them ({@link #plan(long, Eyes)}), and a {@code name} if signposts
     * give them one.
     */
    private static Map<String, Object> json(long id, Eyes eyes) {
        CoastLights.Light l = Sights.light(id);
        Monasteries.Monastery h = l == null ? Sights.monastery(id) : null;
        Castles.Castle c = l == null && h == null ? Sights.castle(id) : null;
        if (l == null && h == null && c == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", Long.toHexString(id));
        m.put("what", (l != null ? What.LIGHT : c != null ? What.CASTLE : What.MONASTERY).name().toLowerCase(Locale.ROOT));
        int about;
        if (l != null) {
            CoastLights.Site s = CoastLights.peek(l);
            if (s == null && CoastLights.decided(l)) return null;
            m.put("kind", switch (s == null ? l.kind() : s.kind()) {
                case ROCK -> "rock light";
                case BEACON -> "beacon";
                default -> "lighthouse";
            });
            m.put("x", s == null ? l.x() : s.x());
            m.put("z", s == null ? l.z() : s.z());
            about = s == null ? CoastLights.reach() : 0;
            if (s != null) show(m, s);
        } else if (c != null) {
            Castles.Site s = Castles.peek(c);
            if (s == null && Castles.decided(c)) return null;
            m.put("kind", CASTLES[s == null ? c.size() : s.size()]);
            m.put("x", s == null ? c.x() : s.x());
            m.put("z", s == null ? c.z() : s.z());
            if (c.holder() == Castles.Holder.NOBODY) m.put("ruin", true);
            if (c.holder() == Castles.Holder.PILLAGERS) m.put("pillagers", true);
            about = s == null ? Castles.reach(c) : 0;
            if (s != null) {
                m.put("radius", s.radius());
                m.put("place", s.place().name().toLowerCase(Locale.ROOT));
                m.put("watches", s.watch().name().toLowerCase(Locale.ROOT));
            }
        } else {
            Monasteries.Site s = Monasteries.peek(h);
            if (s == null ? Monasteries.decided(h) : s.rest()) return null;   // (the road there ends at a place to rest)
            int size = size(h);
            m.put("kind", size == 0 ? "hermitage" : size < 4 ? "monastery" : "abbey");
            m.put("x", s == null ? h.x() : s.x());
            m.put("z", s == null ? h.z() : s.z());
            if (h.ruin()) m.put("ruin", true);
            about = s == null ? Monasteries.reach() : 0;
            if (s != null) {
                m.put("radius", s.radius());
                m.put("place", s.place().name().toLowerCase(Locale.ROOT).replace('_', ' '));
                m.put("lives", s.living().stream().map(p -> p.living().name().toLowerCase(Locale.ROOT)).toList());
            }
        }
        m.put("state", about > 0 ? "possible" : "certain");
        if (about > 0) m.put("about", (int) Math.ceil(about * Math.sqrt(2)));
        int map = about > 0 || l != null ? 0 : TownMap.version(id);
        if (map > 0) m.put("version", map);
        String name = NAMES == null ? null : Sights.name(id);
        if (name != null) m.put("name", name);
        SettlementIndex.Placed at = l != null ? l.port() : c != null ? Sights.town(c) : h.near();
        SettlementIndex.Settlement p = at == null ? null : at.s();
        if (p != null && eyes.see(p) && !Now.of(p).empty()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", id(p));
            if (name(p) != null) o.put("name", name(p));
            o.put("kind", kind(buildings(p)));
            o.put("at", new int[]{p.x(), p.z()});
            m.put("near", o);
        }
        return m;
    }

    /** How a light shows: {@code height} (blocks above the ground there), {@code colour}, {@code miles} (nautical, on a clear night), {@code flashes} (0: steady) in {@code seconds}. */
    private static Map<String, Object> show(Map<String, Object> m, CoastLights.Site s) {
        m.put("height", s.height());
        m.put("colour", s.lamp().colour().name().toLowerCase(Locale.ROOT));
        m.put("miles", s.lamp().miles());
        m.put("flashes", s.lamp().flashes());
        m.put("seconds", s.lamp().seconds());
        return m;
    }

    /**
     * The map of the settlement whose listed centre is block (x, z) ({@link TownMap}): {@code id}, {@code version} (left out:
     * there is no map of it, or none yet), {@code ground} and {@code land} as rectangles ({@code x}, {@code z}, {@code w},
     * {@code h}, blocks to a {@code cell}, the names of its values and its {@code runs} in base64), the {@code types} of its
     * buildings ({@code name}, {@code use}, {@code mark}: its symbol, {@code counts}: false for wells and the like) and {@code buildings}: number of the type, x, z, size in x and z, side of the front
     * (0 south, 1 west, 2 north, 3 east). Null: no such settlement, or none that {@code eyes} know. It is read, never made.
     */
    static Map<String, Object> plan(int x, int z, Eyes eyes) {
        SettlementIndex.Settlement s = listed(x, z);
        if (s == null || !eyes.see(s)) return null;
        Now now = Now.of(s);
        return plan(id(s), now.book == null || now.empty() ? null : TownMap.of(s.id()), now.x(), now.z(), true);
    }

    /** The same of a monastery or castle ({@link Sights}). Null: there is none with this id, or {@code eyes} do not know it. */
    static Map<String, Object> plan(long sight, Eyes eyes) {
        Map<String, Object> s = eyes.all || eyes.sights.contains(sight) ? json(sight, eyes) : null;
        return s == null ? null : plan(Long.toHexString(sight), "certain".equals(s.get("state")) ? TownMap.of(sight) : null, ((Number) s.get("x")).intValue(), ((Number) s.get("z")).intValue(), false);
    }

    /** {@code town}: its houses are counted as the settlement itself does; else all but wells, sheds and stalls are. */
    static Map<String, Object> plan(String id, TownMap t, int x, int z, boolean town) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        // (made with other settings, a map of the same number can show another place)
        if (t == null || Math.abs(t.x() - x) > 16 || Math.abs(t.z() - z) > 16) return m;
        m.put("version", t.version());
        m.put("ground", raster(t.ground(), 1, java.util.Arrays.stream(TownMap.Ground.values()).map(Enum::name).toList()));
        m.put("land", raster(t.land(), TownMap.CELL, TownMap.landUses()));
        Map<String, Integer> types = new LinkedHashMap<>();
        List<Map<String, Object>> names = new ArrayList<>();
        List<int[]> l = new ArrayList<>();
        for (TownMap.Building b : t.buildings()) {
            Integer n = types.get(b.type());
            if (n == null) {
                types.put(b.type(), n = types.size());
                Map<String, Object> y = new LinkedHashMap<>();
                y.put("name", b.label());
                y.put("use", b.use() == null ? "small" : b.use().name().toLowerCase(Locale.ROOT));
                if (b.mark() != null) y.put("mark", b.mark());
                if (town ? !b.counts() : b.use() == TownMap.Use.SMALL) y.put("counts", false);
                names.add(y);
            }
            l.add(new int[]{n, b.x(), b.z(), b.sizeX(), b.sizeZ(), b.front()});
        }
        m.put("types", names);
        m.put("buildings", l);
        return m;
    }

    private static Map<String, Object> raster(TownMap.Raster r, int cell, List<String> values) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("x", r.x());
        m.put("z", r.z());
        m.put("w", r.w());
        m.put("h", r.h());
        m.put("cell", cell);
        m.put("values", values.stream().map(v -> v.toLowerCase(Locale.ROOT)).toList());
        m.put("runs", java.util.Base64.getEncoder().encodeToString(r.runs()));
        return m;
    }

    /** The settlement whose listed centre is block (x, z), with all that is known of it: its climate, its roads ({@code roads_open}: not worked out yet). Null: none. */
    static Map<String, Object> card(int x, int z, Eyes eyes) {
        SettlementIndex.Settlement s = listed(x, z);
        if (s == null || !eyes.see(s)) return null;
        Now now = Now.of(s);
        Map<String, Object> m = json(s, now);
        if (now.book != null && !now.empty()) {
            m.put("quay", (now.book.marks() & SettlementBook.QUAY) != 0);
            m.put("river", (now.book.marks() & SettlementBook.RIVER) != 0);
            m.put("coast", (now.book.marks() & SettlementBook.COAST) != 0);
        }
        if (!now.empty()) for (CoastLights.Light l : CoastLights.known(s.x(), s.z(), s.x() + 1, s.z() + 1)) {
            CoastLights.Site at = l.kind() == CoastLights.Kind.HARBOUR ? CoastLights.peek(l) : null;
            if (at != null) m.put("light", show(new LinkedHashMap<>(), at));
        }
        float[] c = SiteClimate.at(s.x() + 0.5, s.z() + 0.5, 256 * WorldScaleManager.getCurrentScale());
        if (c != null) {
            Map<String, Object> cl = new LinkedHashMap<>();
            cl.put("mean_c", Math.round(c[1] * 10) / 10.0);
            cl.put("warmest_c", Math.round((c[1] + c[2]) * 10) / 10.0);
            cl.put("coldest_c", Math.round((c[1] - c[2]) * 10) / 10.0);
            cl.put("rain_mm", Math.round(c[3]));
            if (s.livelihood() == Livelihood.FARMING || s.livelihood() == Livelihood.HARBOUR) cl.put("farmland", switch (SiteClimate.suitabilityClass(s.suitability())) {
                case 4 -> "excellent";
                case 3 -> "good";
                case 2 -> "fair";
                default -> "poor";
            });
            m.put("climate", cl);
        }
        List<Map<String, Object>> roads = new ArrayList<>();
        int[] sq = square(s);
        boolean open = RoadNetwork.enabled() && (eyes.all ? area(key(), sq[0], sq[1]) : lone(key(), s)).roads == null;
        if (open) m.put("roads_open", true);
        else for (RoadNetwork.PlacedLink pl : RoadNetwork.linksOf(s)) {
            SettlementIndex.Settlement o = pl.l().other(s);
            if (RoadNetwork.lone(o)) continue;   // (no place of the list)
            Now on = Now.of(o);
            if (on.empty() || !eyes.see(o)) continue;
            Map<String, Object> r = json(o, on);
            r.put("x", ((Number) r.get("x")).intValue() + pl.shiftX() + (o.id() == pl.l().b.id() ? pl.l().bShift : 0));   // in this settlement's frame
            r.put("rank", rank(pl.l()));
            r.put("length", length(pl.l()));
            roads.add(r);
        }
        roads.sort(Comparator.comparingLong(r -> ((Number) r.get("length")).longValue()));
        m.put("roads", roads);
        return m;
    }

    /** The settlement whose listed centre is block (x, z), or null. */
    private static SettlementIndex.Settlement listed(int x, int z) {
        List<SettlementIndex.Placed> l = SettlementIndex.known(x, z, x + 1, z + 1);
        return l.isEmpty() ? null : l.get(0).s();
    }

    /** The search for where a place stands exactly: the finished land there is made for it if need be. */
    private static final class Spot {
        final String world;
        final SettlementIndex.Settlement place;
        final LocalTerrainProvider.Wish wish = new LocalTerrainProvider.Wish();
        final long begun = System.nanoTime();
        /** When a page last asked for it. */
        volatile long asked = begun;
        /** It is over; {@code left}: because nobody asked for it any more. */
        volatile boolean done, left;

        Spot(String world, SettlementIndex.Settlement place) {
            this.world = world;
            this.place = place;
        }
    }

    /** A search nobody asks for any more is let go after this long (s). */
    private static final int SPOT_S = 10;
    /** The search going on, or the last one. */
    private static Spot spot;

    /**
     * {@link #card} once it is certain where the place stands. While it is looked for: {@code working} and the {@code seconds} so
     * far; ask again every second or so, and with {@code stop} to end it. One place at a time, since this goes before the game's own terrain. Null: no such place.
     *
     * @throws IllegalStateException when another place is being looked for or the land could not be made
     */
    static Map<String, Object> spot(int x, int z, boolean stop, Eyes eyes) {
        SettlementIndex.Settlement s = listed(x, z);
        if (s == null || !eyes.see(s)) return null;
        String w = key();
        Spot q;
        synchronized (Spot.class) {
            q = spot;
            boolean mine = q != null && !q.left && q.world.equals(w) && q.place.id() == s.id();
            if (stop) {
                if (mine && !q.done) {
                    q.wish.drop();
                    spot = null;
                }
                return card(x, z, eyes);
            }
            if (Now.of(s).certain) return card(x, z, eyes);
            if (mine && q.done) {
                spot = null;
                throw new IllegalStateException("The land there could not be made just now. Try again later.");
            }
            if (!mine) {
                if (q != null && !q.done && !q.left && q.world.equals(w)) throw new IllegalStateException("The land of another place is being made. Try again when it is done.");
                Spot n = q = spot = new Spot(w, s);
                Thread t = new Thread(() -> look(n), "terrain-explorer-spot"), end = new Thread(() -> guard(n), "terrain-explorer-spot-end");
                for (Thread o : new Thread[]{t, end}) {
                    o.setDaemon(true);
                    o.start();
                }
            }
            q.asked = System.nanoTime();
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("working", true);
        m.put("seconds", (System.nanoTime() - q.begun) / 1_000_000_000L);
        return m;
    }

    private static void guard(Spot q) {
        try {
            while (!q.done && System.nanoTime() - q.asked < SPOT_S * 1_000_000_000L && q.world.equals(key())) Thread.sleep(500);
        } catch (Throwable ignored) {
            // the world is closing
        } finally {
            if (!q.done) {
                q.left = true;
                q.wish.drop();
            }
        }
    }

    private static void look(Spot q) {
        SettlementIndex.Settlement s = q.place;
        try {
            // the list round the place first: the game may be waiting for a region being made, which is therefore never let go
            int far = SettlementIndex.maxReach() * 4;
            SettlementIndex.in(s.x() - far, s.z() - far, s.x() + far, s.z() + far);
            LocalTerrainProvider.forWish(q.wish, () -> SettlementIndex.onGround(new SettlementIndex.Placed(s, 0)));
        } catch (LocalTerrainProvider.Unwanted e) {
            // stopped
        } catch (Throwable e) {
            LOG.warn("The exact spot of a settlement could not be found", e);
        } finally {
            q.done = true;
        }
    }

    // =========================================================================
    // Areas for the map
    // =========================================================================

    /** Whether a road is drawn where only places of {@code min} buildings or more are: both its ends are, or it is a main line. */
    private static boolean shown(RoadNetwork.Link l, int min) {
        return !RoadNetwork.gone(l) && (major(l) || (RoadNetwork.lone(l.b) ? l.a.buildings() : Math.min(l.a.buildings(), l.b.buildings())) >= min);
    }

    /**
     * The squares {@code want} ({row, column} pairs), as far as {@code millis} allow (at least one): for each {@code "row:column"}
     * its places of {@code min} buildings or more and, with {@code roads}, the roads that start there and its {@code sights}
     * (lights, monasteries and castles). {@code open} marks a square that is not surveyed yet (what is known of it is there), {@code roads_open} one
     * whose roads, {@code sights_open} one whose sights are not worked out;
     * {@code who} (null: nobody) has them surveyed. With {@code discovered}, these are only the places {@code eyes} know and
     * the roads between them; {@code why} says so when there cannot be any.
     */
    static Map<String, Object> areas(List<int[]> want, int min, boolean roads, long millis, String who, Eyes eyes) {
        if (!eyes.all) return discovered(want, min, roads, who, eyes);
        String w = key();
        long end = System.nanoTime() + millis * 1_000_000L;
        Map<String, Object> out = new LinkedHashMap<>(), sq = new LinkedHashMap<>();
        int[] rows = rows();
        List<int[]> todo = new ArrayList<>();
        for (int[] q : want) {
            if (!sq.isEmpty() && System.nanoTime() > end) break;
            Map<String, Object> m = new LinkedHashMap<>();
            List<Map<String, Object>> pl = new ArrayList<>(), rl = new ArrayList<>(), ll = new ArrayList<>();
            if (q[0] >= rows[0] && q[0] <= rows[1]) {
                Area a = area(w, q[0], wrap(q[1]));
                for (SettlementIndex.Settlement s : look(a, q[0], wrap(q[1]))) {
                    Now now = Now.of(s);
                    if (!now.empty() && now.buildings() >= min) pl.add(json(s, now));
                }
                List<RoadNetwork.Link> rd = roads(a);
                List<Long> lt = a.sights;
                boolean open = a.places == null, way = roads && rd == null && RoadNetwork.enabled(), dark = roads && lt == null && SettlementIndex.enabled();
                if (roads && rd != null) for (RoadNetwork.Link l : rd) if (shown(l, min)) rl.add(json(l));
                if (roads && lt != null) for (long id : lt) {
                    Map<String, Object> o = json(id, eyes);
                    if (o != null) ll.add(o);
                }
                if (open) m.put("open", true);
                if (way) m.put("roads_open", true);
                if (dark) m.put("sights_open", true);
                if (open || way || dark) todo.add(q);
            }
            m.put("places", pl);
            m.put("roads", rl);
            if (roads) m.put("sights", ll);
            sq.put(q[0] + ":" + wrap(q[1]), m);
        }
        want(who, w, todo, roads, roads, List.of());
        out.put("key", w);
        out.put("size", size());
        out.put("around", around());
        out.put("named", NAMES != null);
        if (!Sights.castles()) out.put("castles", false);
        out.put("squares", sq);
        return out;
    }

    /** {@link #areas} for a page that sees only what its player has discovered. */
    private static Map<String, Object> discovered(List<int[]> want, int min, boolean roads, String who, Eyes eyes) {
        String w = key();
        Map<String, List<SettlementIndex.Settlement>> by = new java.util.HashMap<>();
        for (SettlementIndex.Settlement s : theirs(eyes)) {
            int[] q = square(s);
            by.computeIfAbsent(q[0] + ":" + q[1], k -> new ArrayList<>()).add(s);
        }
        Map<String, List<Map<String, Object>>> lit = new java.util.HashMap<>();
        if (roads) for (long id : eyes.sights) {
            Map<String, Object> o = json(id, eyes);
            if (o != null) lit.computeIfAbsent(Math.floorDiv((int) o.get("z"), size()) + ":" + wrap(Math.floorDiv((int) o.get("x"), size())), k -> new ArrayList<>()).add(o);
        }
        Map<String, Object> out = new LinkedHashMap<>(), sq = new LinkedHashMap<>();
        List<Area> todo = new ArrayList<>();
        for (int[] q : want) {
            String k = q[0] + ":" + wrap(q[1]);
            Map<String, Object> m = new LinkedHashMap<>();
            List<Map<String, Object>> pl = new ArrayList<>(), rl = new ArrayList<>();
            boolean way = false;
            for (SettlementIndex.Settlement s : by.getOrDefault(k, List.of())) {
                Now now = Now.of(s);
                if (now.buildings() >= min) pl.add(json(s, now));
                if (!roads || !RoadNetwork.enabled()) continue;
                Area a = lone(w, s);
                List<RoadNetwork.Link> rd = roads(a);
                if (rd != null) {
                    for (RoadNetwork.Link l : rd) if (eyes.see(l) && shown(l, min)) rl.add(json(l));
                } else {
                    way = true;
                    todo.add(a);
                }
            }
            if (way) m.put("roads_open", true);
            m.put("places", pl);
            m.put("roads", rl);
            if (roads) m.put("sights", lit.getOrDefault(k, List.of()));
            sq.put(k, m);
        }
        want(who, w, List.of(), false, false, todo);
        out.put("key", w + "-discovered");
        out.put("size", size());
        out.put("around", around());
        out.put("named", NAMES != null);
        out.put("discovered", true);
        if (eyes.why != null) out.put("why", eyes.why);
        out.put("squares", sq);
        return out;
    }

    // =========================================================================
    // Search
    // =========================================================================

    /** What was found, as the page is told of it, {@code away} blocks from the searcher; {@code buildings} for the order by size. */
    private record Found(Map<String, Object> json, double away, int size) {
    }

    /** A place found: the settlement, what is known of it, how far its frame is from the searcher's, and how far away it is. */
    private record Hit(SettlementIndex.Settlement s, Now now, int shift, double away) {
        int buildings() {
            return now.buildings();
        }
    }

    /**
     * Settlements within {@code radius} blocks of (x, z) with {@code min} buildings or more whose name contains {@code text}
     * (null: any). The nearest squares are read first, as far as {@code millis} allow: {@code done} of {@code total} squares
     * have been read. {@code open} of the others are not surveyed yet; {@code who} (null: nobody) has them surveyed, and
     * the same question again goes on from there. {@code found} counts all; {@code places} has the {@code most} nearest, or
     * the largest with {@code largest}. With {@code discovered} only the places {@code eyes} know were looked at, all at once.
     * {@code what} (null: settlements) looks for lights, monasteries or castles instead; {@code text} may say what one is, too: "drisi abbey".
     */
    static Map<String, Object> search(double x, double z, double radius, int min, String text, What what, boolean largest, int most, long millis,
                                      String who, Eyes eyes) {
        String w = key(), t = text == null || text.isBlank() ? null : text.trim().toLowerCase(Locale.ROOT);
        int n = size(), around = around();
        int[] rows = rows();
        int b0 = (int) Math.floor((x - radius) / n), b1 = (int) Math.floor((x + radius) / n);
        if (around > 0 && b1 - b0 >= around) {
            b0 = (int) Math.floor(x / n) - around / 2;
            b1 = b0 + around - 1;
        }
        List<double[]> sq = new ArrayList<>();
        if (eyes.all) for (int a = Math.max(rows[0], (int) Math.floor((z - radius) / n)); a <= Math.min(rows[1], (int) Math.floor((z + radius) / n)); a++)
            for (int b = b0; b <= b1; b++) {
                double dx = Math.max(0, Math.max((double) b * n - x, x - (b + 1.0) * n)), dz = Math.max(0, Math.max((double) a * n - z, z - (a + 1.0) * n));
                double d = Math.hypot(dx, dz);
                if (d <= radius) sq.add(new double[]{d, a, b});
            }
        sq.sort(Comparator.comparingDouble(q -> q[0]));
        long end = System.nanoTime() + millis * 1_000_000L;
        List<Hit> hits = new ArrayList<>();
        List<Found> found = new ArrayList<>();
        int done = 0;
        List<int[]> todo = new ArrayList<>();
        for (double[] q : sq) {
            if (done > 0 && System.nanoTime() > end) break;
            int a = (int) q[1], b = (int) q[2], bw = wrap(b), shift = (b - bw) * n;
            Area r = area(w, a, bw);
            List<SettlementIndex.Settlement> in = look(r, a, bw);
            List<Long> sights = r.sights;
            if (r.places == null || what != null && sights == null) todo.add(new int[]{a, bw});
            else done++;
            if (what != null) {
                if (sights != null) for (long id : sights) find(found, id, what, shift, x, z, radius, t, eyes);
            } else for (SettlementIndex.Settlement s : in) hit(hits, s, shift, x, z, radius, min, t);
        }
        if (!eyes.all) {
            int round = around * n;
            if (what != null) for (long id : eyes.sights) find(found, id, what, round > 0 ? round : 0, x, z, radius, t, eyes);
            else for (SettlementIndex.Settlement s : theirs(eyes)) hit(hits, s, round > 0 ? (int) Math.rint((x - s.x()) / round) * round : 0, x, z, radius, min, t);
        }
        want(who, w, todo, false, what != null, List.of());
        Comparator<Hit> near = Comparator.comparingDouble(Hit::away);
        hits.sort(largest ? Comparator.comparingInt((Hit h) -> -h.buildings()).thenComparing(near) : near);
        List<Map<String, Object>> l = new ArrayList<>();
        Comparator<Found> close = Comparator.comparingDouble(Found::away);
        found.sort(largest ? Comparator.comparingInt((Found h) -> -h.size).thenComparing(close) : close);
        for (Found f : found.subList(0, Math.min(most, found.size()))) l.add(f.json);
        for (Hit h : hits.subList(0, Math.min(most, hits.size()))) {
            Map<String, Object> m = json(h.s, h.now);
            m.put("x", ((Number) m.get("x")).intValue() + h.shift);
            m.put("away", Math.round(h.away));
            l.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("key", w);
        out.put("x", Math.round(x));
        out.put("z", Math.round(z));
        out.put("radius", Math.round(radius));
        out.put("min", min);
        out.put("named", NAMES != null);
        out.put("done", done);
        out.put("open", todo.size());
        out.put("total", sq.size());
        out.put("found", hits.size() + found.size());
        out.put("places", l);
        if (!eyes.all) out.put("discovered", true);
        if (eyes.why != null) out.put("why", eyes.why);
        return out;
    }

    /** 0 (a hermitage) to 5 (a great abbey): as the ground allows, or until that is made as listed. */
    private static int size(Monasteries.Monastery h) {
        Monasteries.Site s = Monasteries.peek(h);
        return s == null ? h.size() : s.gate().size();
    }

    /** Adds a light, a monastery or a castle to what a search has found if it is what is looked for; a {@code shift} of a whole planet: the copy nearest to the searcher. */
    private static void find(List<Found> found, long id, What what, int shift, double x, double z, double radius, String text, Eyes eyes) {
        if ((what == What.LIGHT ? Sights.light(id) : what == What.CASTLE ? Sights.castle(id) : Sights.monastery(id)) == null) return;
        Map<String, Object> m = json(id, eyes);
        if (m == null || text != null && !(m.get("name") + " " + m.get("kind")).toLowerCase(Locale.ROOT).contains(text)) return;
        int sx = (int) m.get("x") + (eyes.all ? shift : shift > 0 ? (int) Math.rint((x - (int) m.get("x")) / shift) * shift : 0);
        double d = Math.hypot(sx - x, (int) m.get("z") - z);
        if (d > radius) return;
        int n = 0;   // (how large it is; the least number of houses asked for says nothing here)
        if (what == What.CASTLE) n = java.util.Arrays.asList(CASTLES).indexOf(m.get("kind"));
        else if (what == What.MONASTERY) n = size(Sights.monastery(id));
        m.put("x", sx);
        m.put("away", Math.round(d));
        found.add(new Found(m, d, n));
    }

    /** Adds settlement s, in the frame {@code shift} away, to what a search has found if it is what is looked for. */
    private static void hit(List<Hit> hits, SettlementIndex.Settlement s, int shift, double x, double z, double radius, int min, String text) {
        Now now = Now.of(s);
        if (now.empty() || now.buildings() < min) return;
        double d = Math.hypot(now.x() + (double) shift - x, now.z() - z);
        if (d > radius) return;
        if (text != null) {
            String nm = name(s);
            if (nm == null || !nm.toLowerCase(Locale.ROOT).contains(text)) return;
        }
        hits.add(new Hit(s, now, shift, d));
    }

    // =========================================================================
    // Exports
    // =========================================================================

    /**
     * The settlements and roads of a picture, in the canonical frame: places of {@code min} buildings or more. Of its
     * {@code squares}, {@code open} are not surveyed yet: what stands there is not known. For {@link Eyes} that do not see
     * all, these are the known places themselves, and those whose roads are not worked out. {@code sights}: lights and
     * monasteries as the page is told of them, and {@code dark} the squares where they are not worked out.
     */
    record Picture(List<SettlementIndex.Settlement> places, List<RoadNetwork.Link> roads, List<Map<String, Object>> sights, int min, int squares, int open, int dark) {
    }

    /** Squares an export reads at most. */
    private static final int MAX_EXPORT = 3000;

    /**
     * The places of {@code min} buildings or more and, with {@code roads}, their roads and with {@code sights} the
     * {@link Sights} in the native box {i0, j0, i1, j1}
     * (null: the whole planet), as far as they are known: an export has nothing surveyed. Null when the box is too large, settlements are off or {@code cancelled}.
     */
    static Picture picture(double[] box, int min, boolean roads, boolean sights, Eyes eyes, BooleanSupplier cancelled) {
        if (!SettlementIndex.enabled()) return null;
        String w = key();
        List<Map<String, Object>> sl = new ArrayList<>();
        if (!eyes.all) {   // (what lies outside the picture is left out where it is drawn)
            List<SettlementIndex.Settlement> pl = new ArrayList<>();
            List<RoadNetwork.Link> rl = new ArrayList<>();
            int open = 0;
            for (SettlementIndex.Settlement s : theirs(eyes)) {
                if (buildings(s) >= min) pl.add(s);
                List<RoadNetwork.Link> rd = roads && RoadNetwork.enabled() ? roads(lone(w, s)) : List.of();
                if (rd == null) open++;
                else for (RoadNetwork.Link l : rd) if (eyes.see(l) && shown(l, min)) rl.add(RoadNetwork.asKnown(l));
            }
            if (sights) for (long id : eyes.sights) add(sl, json(id, eyes));
            return new Picture(pl, rl, sl, min, pl.size(), open, 0);
        }
        int n = size(), around = around(), scale = WorldScaleManager.getCurrentScale();
        int[] rows = rows();
        int a0 = rows[0], a1 = rows[1], b0 = -around / 2, b1 = b0 + around - 1;
        double pad = roads ? RoadNetwork.maxLen() : 0;
        if (box != null) {
            a0 = Math.max(a0, (int) Math.floor((box[0] * scale - pad) / n));
            a1 = Math.min(a1, (int) Math.floor((box[2] * scale + pad) / n));
            b0 = (int) Math.floor((box[1] * scale - pad) / n);
            b1 = (int) Math.floor((box[3] * scale + pad) / n);
            if (around > 0 && b1 - b0 >= around) b1 = b0 + around - 1;
        } else if (around == 0) return null;
        if ((long) (a1 - a0 + 1) * (b1 - b0 + 1) > MAX_EXPORT) return null;
        List<SettlementIndex.Settlement> pl = new ArrayList<>();
        List<RoadNetwork.Link> rl = new ArrayList<>();
        int all = 0, open = 0, dark = 0;
        double p0 = box == null ? 0 : box[0] * scale, p1 = box == null ? 0 : box[2] * scale, q0 = box == null ? 0 : box[1] * scale, q1 = box == null ? 0 : box[3] * scale;
        for (int a = a0; a <= a1; a++) for (int b = b0; b <= b1; b++) {
            if (cancelled.getAsBoolean()) return null;
            Area q = area(w, a, wrap(b));
            for (SettlementIndex.Settlement s : look(q, a, wrap(b))) if (buildings(s) >= Math.max(1, min)) pl.add(s);
            List<RoadNetwork.Link> rd = roads(q);
            if (roads && rd != null) for (RoadNetwork.Link l : rd) if (shown(l, min)) rl.add(RoadNetwork.asKnown(l));
            // (the squares beside the picture are read for their roads only)
            if (box != null && ((a + 1.0) * n <= p0 || (double) a * n >= p1 || (b + 1.0) * n <= q0 || (double) b * n >= q1)) continue;
            all++;
            List<Long> st = q.sights;
            if (sights && st != null) for (long id : st) add(sl, json(id, eyes));
            if (sights && st == null) dark++;
            if (q.places == null || roads && rd == null && RoadNetwork.enabled()) open++;
        }
        return new Picture(pl, rl, sl, min, all, open, dark);
    }

    private static void add(List<Map<String, Object>> l, Map<String, Object> m) {
        if (m != null) l.add(m);
    }
}
