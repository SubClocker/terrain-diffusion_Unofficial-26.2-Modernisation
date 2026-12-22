package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.village.Livelihood;
import com.github.xandergos.terraindiffusionmc.village.RoadNetwork;
import com.github.xandergos.terraindiffusionmc.village.SettlementIndex;
import com.github.xandergos.terraindiffusionmc.village.SettlementPlan;
import com.github.xandergos.terraindiffusionmc.village.SettlementPlanner;
import com.github.xandergos.terraindiffusionmc.village.SiteClimate;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * The world's settlements and the roads between them for the explorer: the game's own list ({@link SettlementIndex},
 * {@link RoadNetwork}), which knows every place of a world from its climate alone. Nothing here runs the terrain model
 * or plans a village, but for {@link #spot}, which a player asks for one place at a time.
 *
 * <p><b>Possible, certain, built.</b> The list says where settlements are meant to be. The ground has the last word: it
 * decides the exact spot and the size, or that nothing stands there. {@link #json} therefore gives every place a
 * {@code state}: {@code possible} (from the list, its ground is not made yet), {@code certain} (the game knows where it
 * stands: {@link SettlementIndex#peek}) or {@code built} (planned in this session). A place known to stay empty is left out.
 *
 * <p><b>Squares.</b> The world is read in squares of {@value #CELLS} coarse climate cells (245 km), each worked out once
 * and kept, so a wide view does not push the game's own look-ups out of the list's caches again and again. Every request
 * has a time limit and answers with what is ready; the page asks again for the rest.
 *
 * <p>{@link #json} is the one description of a settlement; anything that draws settlements reads this form.
 */
final class ExplorerSettlements {
    private ExplorerSettlements() {}

    /** Coarse cells per side of a square. */
    static final int CELLS = 32;
    /** Buildings from which a place is called a village, a large village (joined by trunk roads) and a town. */
    static final int VILLAGE = 8, LARGE = RoadNetwork.BIG, TOWN = 30;
    private static final int MAX_AREAS = 4000;

    /** A square: its settlements, and the roads that start at them (each road belongs to its lower-id end). */
    private static final class Area {
        volatile List<SettlementIndex.Settlement> places;
        volatile List<RoadNetwork.Link> roads;
        /** When the places were read. */
        volatile long read;
    }

    /** Fishing places join the list as the ground near them is made: how long (ns) a square on the map stands as it was read. */
    private static final long STALE = 15_000_000_000L;

    private static final Map<Long, Area> AREAS = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Area> e) {
            return size() > MAX_AREAS;
        }
    };
    private static String world = "";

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

    /** What the kept squares belong to. */
    static String key() {
        return ExplorerTiles.worldKey() + "-" + SettlementIndex.rarity() + "-" + SettlementIndex.enabled() + "-" + RoadNetwork.enabled();
    }

    private static Area known(String w, long k) {
        synchronized (AREAS) {
            if (!w.equals(world)) {
                AREAS.clear();
                world = w;
            }
            return AREAS.get(k);
        }
    }

    /** The square (a, b) (row, column; b within the planet), worked out when it is new. */
    private static Area area(String w, int a, int b, boolean roads) {
        long k = (long) a << 32 ^ b & 0xffffffffL;
        Area r = known(w, k);
        if (r == null) {
            r = new Area();
            read(r, a, b);
            synchronized (AREAS) {
                if (w.equals(world) && w.equals(key())) AREAS.put(k, r);
            }
        }
        if (roads && r.roads == null) {
            List<RoadNetwork.Link> l = new ArrayList<>();
            if (RoadNetwork.enabled()) for (SettlementIndex.Settlement s : r.places)
                for (RoadNetwork.Nb nb : RoadNetwork.neighbours(s)) {
                    if (nb.s().id() < s.id()) continue;
                    RoadNetwork.Link x = RoadNetwork.link(s, nb);
                    if (x != null) l.add(x);
                }
            r.roads = l;
        }
        return r;
    }

    private static void read(Area r, int a, int b) {
        int n = size();
        List<SettlementIndex.Settlement> l = new ArrayList<>();
        for (SettlementIndex.Placed p : SettlementIndex.known(b * n, a * n, (b + 1) * n, (a + 1) * n)) l.add(p.s());
        r.places = l;
        r.read = System.nanoTime();
    }

    // =========================================================================
    // One settlement, one road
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

    /** The rank of a road: path, road, trunk; "main" for any rank the network has above those. */
    static String rank(RoadNetwork.Link l) {
        return l.cls == RoadNetwork.PATH ? "path" : l.cls == RoadNetwork.ROAD ? "road" : l.cls == RoadNetwork.TRUNK ? "trunk" : "main";
    }

    /** A road of the main lines, which stays in wide views. */
    static boolean major(RoadNetwork.Link l) {
        return l.cls != RoadNetwork.PATH && l.cls != RoadNetwork.ROAD;
    }

    /**
     * What is known of a listed settlement by now: where it stands and with how many buildings ({@code s}: the listed one
     * while it is only possible, null when nothing stands there), and its plan once the game has made it.
     */
    private record Now(SettlementIndex.Settlement s, boolean certain, SettlementPlan plan) {
        static Now of(SettlementIndex.Settlement listed) {
            SettlementPlan p = SettlementPlanner.peek(listed.id());
            if (p != null) return new Now(p.rejected ? null : listed, true, p);
            SettlementIndex.Standing st = SettlementIndex.peek(new SettlementIndex.Placed(listed, 0));
            return !st.decided() ? new Now(listed, false, null) : new Now(st.place() == null ? null : st.place().s(), true, null);
        }

        boolean empty() {
            return s == null;
        }

        int buildings() {
            return s == null ? 0 : plan != null ? plan.placedBuildings : s.buildings();
        }

        int x() {
            return plan != null ? plan.centreX : s.x();
        }

        int z() {
            return plan != null ? plan.centreZ : s.z();
        }
    }

    /** Buildings of a place as far as is known; 0 when nothing stands there. */
    static int buildings(SettlementIndex.Settlement s) {
        return Now.of(s).buildings();
    }

    /**
     * A settlement: {@code id}, {@code name} (left out while there are none), {@code x} and {@code z} of its centre,
     * {@code buildings}, {@code kind} (hamlet, village, large village, town), {@code lives} (farming, herding, fishing),
     * {@code core} and {@code radius} (blocks: the built-up part and with its fields), {@code state} (possible, certain,
     * built; empty: nothing stands there), {@code at} its listed centre, by which {@link #card} finds it.
     */
    static Map<String, Object> json(SettlementIndex.Settlement listed) {
        return json(listed, Now.of(listed));
    }

    private static Map<String, Object> json(SettlementIndex.Settlement listed, Now now) {
        SettlementPlan p = now.empty() ? null : now.plan;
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
        m.put("core", p != null ? p.coreRadius : s.coreRadius());
        m.put("radius", p != null ? p.radius : s.radius());
        m.put("state", now.empty() ? "empty" : p != null ? "built" : now.certain ? "certain" : "possible");
        m.put("at", new int[]{listed.x(), listed.z()});
        return m;
    }

    /** A road: {@code rank}, {@code width} and {@code length} in blocks, its ends' ids, its {@code line} x, z, x, z... */
    static Map<String, Object> json(RoadNetwork.Link l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("rank", rank(l));
        m.put("width", l.width);
        m.put("length", Math.round(l.length()));
        m.put("from", id(l.a));
        m.put("to", id(l.b));
        int[] line = new int[l.xs.length * 2];
        for (int i = 0; i < l.xs.length; i++) {
            line[2 * i] = (int) Math.round(l.xs[i]);
            line[2 * i + 1] = (int) Math.round(l.zs[i]);
        }
        m.put("line", line);
        return m;
    }

    /** The settlement whose listed centre is block (x, z), with all that is known of it: its climate, its roads. Null: none. */
    static Map<String, Object> card(int x, int z) {
        SettlementIndex.Settlement s = listed(x, z);
        if (s == null) return null;
        Now now = Now.of(s);
        Map<String, Object> m = json(s, now);
        if (now.plan != null && !now.empty()) {
            m.put("quay", now.plan.hasQuay);
            m.put("river", now.plan.riverSite);
            m.put("coast", now.plan.coastSite);
        }
        float[] c = SiteClimate.at(s.x() + 0.5, s.z() + 0.5, 256 * WorldScaleManager.getCurrentScale());
        if (c != null) {
            Map<String, Object> cl = new LinkedHashMap<>();
            cl.put("mean_c", Math.round(c[1] * 10) / 10.0);
            cl.put("warmest_c", Math.round((c[1] + c[2]) * 10) / 10.0);
            cl.put("coldest_c", Math.round((c[1] - c[2]) * 10) / 10.0);
            cl.put("rain_mm", Math.round(c[3]));
            if (s.livelihood() == Livelihood.FARMING) cl.put("farmland", switch (SiteClimate.suitabilityClass(s.suitability())) {
                case 4 -> "excellent";
                case 3 -> "good";
                case 2 -> "fair";
                default -> "poor";
            });
            m.put("climate", cl);
        }
        List<Map<String, Object>> roads = new ArrayList<>();
        for (RoadNetwork.PlacedLink pl : RoadNetwork.linksOf(s)) {
            SettlementIndex.Settlement o = pl.l().other(s);
            Now on = Now.of(o);
            if (on.empty()) continue;
            Map<String, Object> r = json(o, on);
            r.put("x", ((Number) r.get("x")).intValue() + pl.shiftX() + (o.id() == pl.l().b.id() ? pl.l().bShift : 0));   // in this settlement's frame
            r.put("rank", rank(pl.l()));
            r.put("length", Math.round(pl.l().length()));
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

    private static final AtomicBoolean LOOKING = new AtomicBoolean();

    /**
     * {@link #card} once it is certain where the place stands: its land is made if it is not yet, which can take minutes.
     * One place at a time, since this goes before the game's own terrain.
     */
    static Map<String, Object> spot(int x, int z) {
        SettlementIndex.Settlement s = listed(x, z);
        if (s == null) return null;
        if (!LOOKING.compareAndSet(false, true)) throw new IllegalStateException("The land of another place is being made. Try again when it is done.");
        try {
            SettlementIndex.onGround(new SettlementIndex.Placed(s, 0));
        } finally {
            LOOKING.set(false);
        }
        return card(x, z);
    }

    // =========================================================================
    // Areas for the map
    // =========================================================================

    /** Whether a road is drawn where only places of {@code min} buildings or more are: both its ends are, or it is a main line. */
    private static boolean shown(RoadNetwork.Link l, int min) {
        return major(l) || Math.min(l.a.buildings(), l.b.buildings()) >= min;
    }

    /**
     * The squares {@code want} ({row, column} pairs), as far as {@code millis} allow (at least one): for each {@code "row:column"}
     * its places of {@code min} buildings or more and, with {@code roads}, the roads that start there.
     */
    static Map<String, Object> areas(List<int[]> want, int min, boolean roads, long millis) {
        String w = key();
        long end = System.nanoTime() + millis * 1_000_000L;
        Map<String, Object> out = new LinkedHashMap<>(), sq = new LinkedHashMap<>();
        int[] rows = rows();
        for (int[] q : want) {
            if (!sq.isEmpty() && System.nanoTime() > end) break;
            Map<String, Object> m = new LinkedHashMap<>();
            List<Map<String, Object>> pl = new ArrayList<>(), rl = new ArrayList<>();
            if (q[0] >= rows[0] && q[0] <= rows[1]) {
                Area a = area(w, q[0], wrap(q[1]), roads);
                if (System.nanoTime() - a.read > STALE) read(a, q[0], wrap(q[1]));
                for (SettlementIndex.Settlement s : a.places) {
                    Now now = Now.of(s);
                    if (!now.empty() && now.buildings() >= min) pl.add(json(s, now));
                }
                if (roads) for (RoadNetwork.Link l : a.roads) if (shown(l, min)) rl.add(json(l));
            }
            m.put("places", pl);
            m.put("roads", rl);
            sq.put(q[0] + ":" + wrap(q[1]), m);
        }
        out.put("key", w);
        out.put("size", size());
        out.put("around", around());
        out.put("named", NAMES != null);
        out.put("squares", sq);
        return out;
    }

    // =========================================================================
    // Search
    // =========================================================================

    /** A place found: the settlement, what is known of it, how far its frame is from the searcher's, and how far away it is. */
    private record Hit(SettlementIndex.Settlement s, Now now, int shift, double away) {
        int buildings() {
            return now.buildings();
        }
    }

    /**
     * Settlements within {@code radius} blocks of (x, z) with {@code min} buildings or more whose name contains {@code text}
     * (null: any). The nearest squares are read first, as far as {@code millis} allow: {@code done} of {@code total} squares
     * have been read, and the same question again goes on from there. {@code found} counts all; {@code places} has the
     * {@code most} nearest, or the largest with {@code largest}.
     */
    static Map<String, Object> search(double x, double z, double radius, int min, String text, boolean largest, int most, long millis) {
        String w = key(), t = text == null || text.isBlank() ? null : text.trim().toLowerCase(Locale.ROOT);
        int n = size(), around = around();
        int[] rows = rows();
        int b0 = (int) Math.floor((x - radius) / n), b1 = (int) Math.floor((x + radius) / n);
        if (around > 0 && b1 - b0 >= around) {
            b0 = (int) Math.floor(x / n) - around / 2;
            b1 = b0 + around - 1;
        }
        List<double[]> sq = new ArrayList<>();
        for (int a = Math.max(rows[0], (int) Math.floor((z - radius) / n)); a <= Math.min(rows[1], (int) Math.floor((z + radius) / n)); a++)
            for (int b = b0; b <= b1; b++) {
                double dx = Math.max(0, Math.max((double) b * n - x, x - (b + 1.0) * n)), dz = Math.max(0, Math.max((double) a * n - z, z - (a + 1.0) * n));
                double d = Math.hypot(dx, dz);
                if (d <= radius) sq.add(new double[]{d, a, b});
            }
        sq.sort(Comparator.comparingDouble(q -> q[0]));
        long end = System.nanoTime() + millis * 1_000_000L;
        List<Hit> hits = new ArrayList<>();
        int done = 0;
        for (double[] q : sq) {
            if (done > 0 && System.nanoTime() > end) break;
            int a = (int) q[1], b = (int) q[2], bw = wrap(b), shift = (b - bw) * n;
            for (SettlementIndex.Settlement s : area(w, a, bw, false).places) {
                Now now = Now.of(s);
                if (now.empty() || now.buildings() < min) continue;
                double d = Math.hypot(now.x() + (double) shift - x, now.z() - z);
                if (d > radius) continue;
                if (t != null) {
                    String nm = name(s);
                    if (nm == null || !nm.toLowerCase(Locale.ROOT).contains(t)) continue;
                }
                hits.add(new Hit(s, now, shift, d));
            }
            done++;
        }
        Comparator<Hit> near = Comparator.comparingDouble(Hit::away);
        hits.sort(largest ? Comparator.comparingInt((Hit h) -> -h.buildings()).thenComparing(near) : near);
        List<Map<String, Object>> l = new ArrayList<>();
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
        out.put("total", sq.size());
        out.put("found", hits.size());
        out.put("places", l);
        return out;
    }

    // =========================================================================
    // Exports
    // =========================================================================

    /** The settlements and roads of a picture, in the canonical frame: places of {@code min} buildings or more. */
    record Picture(List<SettlementIndex.Settlement> places, List<RoadNetwork.Link> roads, int min) {
    }

    /** Squares an export reads at most. */
    private static final int MAX_EXPORT = 3000;

    /**
     * The places of {@code min} buildings or more and, with {@code roads}, their roads in the native box {i0, j0, i1, j1}
     * (null: the whole planet). Null when the box is too large, settlements are off or {@code cancelled}.
     */
    static Picture picture(double[] box, int min, boolean roads, BooleanSupplier cancelled) {
        if (!SettlementIndex.enabled()) return null;
        String w = key();
        int n = size(), around = around(), scale = WorldScaleManager.getCurrentScale();
        int[] rows = rows();
        int a0 = rows[0], a1 = rows[1], b0 = -around / 2, b1 = b0 + around - 1;
        double pad = roads ? RoadNetwork.maxTrunk() : 0;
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
        for (int a = a0; a <= a1; a++) for (int b = b0; b <= b1; b++) {
            if (cancelled.getAsBoolean()) return null;
            Area q = area(w, a, wrap(b), roads);
            for (SettlementIndex.Settlement s : q.places) if (buildings(s) >= Math.max(1, min)) pl.add(s);
            if (roads) for (RoadNetwork.Link l : q.roads) if (shown(l, min)) rl.add(l);
        }
        return new Picture(pl, rl, min);
    }
}
