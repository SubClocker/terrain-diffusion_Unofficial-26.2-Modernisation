package com.github.xandergos.terraindiffusionmc.village;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * What people look for on a map besides the settlements: the lights on the headlands ({@link CoastLights}), the
 * monasteries ({@link Monasteries}) and the castles ({@link Castles}). All have one sort of id here, by which players know them ({@link SettlementBook}) and
 * maps ask for them. The light of a port is one of the port's buildings and none of these.
 */
public final class Sights {
    /** Blocks from which a light is discovered: it is there to be seen from afar. */
    private static final int LIT = 384;
    /** Blocks from the middle of a monastery from which it is discovered at least, and from beyond its fields. */
    private static final int HOUSE = 128, FIELDS = 32;
    /** Blocks from which a castle is discovered: it stands high, to be seen. */
    private static final int CASTLE = 256;

    public enum Kind { LIGHTHOUSE, ROCK_LIGHT, BEACON, MONASTERY, CASTLE, PILLAGER_CASTLE }

    /**
     * One that a player has discovered, as the map in the game is told of it.
     *
     * @param size 0..5 of a monastery ({@link Monasteries.Site#size}), 0..3 of a castle ({@link Castles.Castle#size})
     * @param ruin whether it was given up long ago
     * @param lamp how a light shows; null: it is none
     * @param name what the signposts call it ({@link #name(long)}), or empty
     * @param near the settlement it belongs to, or empty when the player does not know that one or it has the same name
     */
    public record Seen(long id, Kind kind, int x, int z, int size, boolean ruin, CoastLights.Lamp lamp, String name, String near) {
    }

    private Sights() {
    }

    /** Whether this world gets castles; without them maps do not speak of any, unless some were built before. */
    public static boolean castles() {
        return Castles.enabled();
    }

    public static long id(CoastLights.Light l) {
        return l.id();
    }

    public static long id(Monasteries.Monastery m) {
        return m.id() ^ 1L << 61;   // (the cells of the list reach nowhere near these bits: see SettlementIndex.key, CoastLights.Light)
    }

    public static long id(Castles.Castle c) {
        return c.id() ^ 1L << 60;
    }

    /** The id of the monastery or the castle at the end of a road ({@link RoadNetwork#lone}). */
    public static long id(SettlementIndex.Settlement end) {
        long id = end.id() << 8 >> 8;   // (its own 56 bits, and the sign of its cell again)
        return id ^ 1L << (CastleRoads.is(end) ? 60 : 61);
    }

    /** The light with this id, in its own frame, as far as it is listed already; null: it is none, or not known. Works out nothing. */
    public static CoastLights.Light light(long id) {
        return (id >>> 63) != (id >>> 62 & 1) ? CoastLights.listed(id) : null;
    }

    /** The monastery with this id, likewise. */
    public static Monasteries.Monastery monastery(long id) {
        return (id >>> 63) == (id >>> 62 & 1) && (id >>> 63) != (id >>> 61 & 1) ? Monasteries.listed(id ^ 1L << 61) : null;
    }

    /** The castle with this id, likewise. */
    public static Castles.Castle castle(long id) {
        return (id >>> 63) == (id >>> 62 & 1) && (id >>> 63) == (id >>> 61 & 1) && (id >>> 63) != (id >>> 60 & 1) ? Castles.listed(id ^ 1L << 60) : null;
    }

    /** The town that holds a castle; null for pillagers and ruins, which are nobody's. */
    public static SettlementIndex.Placed town(Castles.Castle c) {
        return c.holder() == Castles.Holder.TOWN ? c.town() : null;
    }

    /**
     * The name of a monastery or castle as signposts and boards have it ({@link SettlementNames}), or null: lights and the castles
     * of nobody and of pillagers have none, a monastery and a castle only once it is known that they stand, and nothing before the world is ready. Never waits.
     */
    public static String name(long id) {
        if (SiteClimate.at(0, 0, SettlementIndex.coarseBlocks()) == null) return null;   // (names ask for the climate)
        Monasteries.Monastery m = monastery(id);
        if (m != null) return Monasteries.peek(m) == null ? null : SettlementNames.of(MonasteryRoads.end(m));   // (there are signposts to a ruin, too)
        Castles.Castle c = castle(id);
        Castles.Site s = c == null || town(c) == null ? null : Castles.peek(c);
        return s == null ? null : SettlementNames.of(CastleRoads.end(c.town().s(), s));
    }

    /** The ids of all listed in the block rectangle [x0, x1) x [z0, z1). May wait for the terrain models, like {@link SettlementIndex#in}. */
    public static List<Long> in(int x0, int z0, int x1, int z1) {
        List<Long> l = new ArrayList<>();
        for (CoastLights.Light q : CoastLights.in(x0, z0, x1, z1)) if (q.kind() != CoastLights.Kind.HARBOUR) l.add(id(q));
        for (Monasteries.Monastery q : Monasteries.in(x0, z0, x1, z1)) l.add(id(q));
        for (Castles.Castle q : Castles.in(x0, z0, x1, z1)) l.add(id(q));
        return l;
    }

    /** The ids of those that somebody at block (x, z) discovers. Works out nothing and never waits. */
    static List<Long> beside(int x, int z) {
        List<Long> l = CoastLights.beside(x, z, LIT), m = Monasteries.beside(x, z, HOUSE, FIELDS), c = Castles.beside(x, z, CASTLE);
        if (m.isEmpty() && c.isEmpty()) return l;
        List<Long> all = new ArrayList<>(l);
        for (long id : m) all.add(id ^ 1L << 61);
        for (long id : c) all.add(id ^ 1L << 60);
        return all;
    }

    /** What the map of a player who knows the settlements {@code places} is told of one, or null when it is not known to stand. */
    static Seen seen(long id, Set<Long> places) {
        CoastLights.Light l = light(id);
        CoastLights.Site s = l == null ? null : CoastLights.peek(l);
        if (s != null) return new Seen(id, s.kind() == CoastLights.Kind.ROCK ? Kind.ROCK_LIGHT : s.kind() == CoastLights.Kind.BEACON ? Kind.BEACON : Kind.LIGHTHOUSE, s.x(), s.z(), 0, false, s.lamp(), "", name(l.port(), places));
        Castles.Castle c = castle(id);
        Castles.Site b = c == null ? null : Castles.peek(c);
        if (b != null) return new Seen(id, c.holder() == Castles.Holder.PILLAGERS ? Kind.PILLAGER_CASTLE : Kind.CASTLE, b.x(), b.z(), b.size(), c.holder() == Castles.Holder.NOBODY, null, called(id), name(town(c), places));
        Monasteries.Monastery m = monastery(id);
        Monasteries.Site t = m == null ? null : Monasteries.peek(m);
        return t == null || t.rest() ? null : new Seen(id, Kind.MONASTERY, t.x(), t.z(), t.gate().size(), m.ruin(), null, called(id), name(m.near(), places));
    }

    private static String called(long id) {
        String n = name(id);
        return n == null ? "" : n;
    }

    private static String name(SettlementIndex.Placed p, Set<Long> places) {
        SettlementBook.Place b = p == null || !places.contains(p.s().id()) ? null : SettlementBook.of(p.s().id());
        return b == null || !b.stands() ? "" : b.name();
    }

    /** The id of the settlement one belongs to, or 0. */
    static long nearest(long id) {
        CoastLights.Light l = light(id);
        Monasteries.Monastery m = l == null ? monastery(id) : null;
        Castles.Castle c = l == null && m == null ? castle(id) : null;
        SettlementIndex.Placed p = l != null ? l.port() : m != null ? m.near() : c != null ? town(c) : null;
        return p == null ? 0 : p.s().id();
    }
}
