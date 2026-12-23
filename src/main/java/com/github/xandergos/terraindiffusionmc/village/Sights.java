package com.github.xandergos.terraindiffusionmc.village;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * What people look for on a map besides the settlements: the lights on the headlands ({@link CoastLights}) and the
 * monasteries ({@link Monasteries}). Both have one sort of id here, by which players know them ({@link SettlementBook}) and
 * maps ask for them. The light of a port is one of the port's buildings and none of these.
 */
public final class Sights {
    /** Blocks from which a light is discovered: it is there to be seen from afar. */
    private static final int LIT = 384;
    /** Blocks from the middle of a monastery from which it is discovered at least, and from beyond its fields. */
    private static final int HOUSE = 128, FIELDS = 32;

    public enum Kind { LIGHTHOUSE, ROCK_LIGHT, BEACON, MONASTERY }

    /**
     * One that a player has discovered, as the map in the game is told of it.
     *
     * @param size 0..5 of a monastery ({@link Monasteries.Site#size})
     * @param ruin whether it was given up long ago
     * @param lamp how a light shows; null: it is none
     * @param near the settlement it belongs to, or empty when the player does not know that one
     */
    public record Seen(long id, Kind kind, int x, int z, int size, boolean ruin, CoastLights.Lamp lamp, String near) {
    }

    private Sights() {
    }

    public static long id(CoastLights.Light l) {
        return l.id();
    }

    public static long id(Monasteries.Monastery m) {
        return m.id() ^ 1L << 61;   // (the cells of the list reach nowhere near these bits: see SettlementIndex.key, CoastLights.Light)
    }

    /** The light with this id, in its own frame, as far as it is listed already; null: it is none, or not known. Works out nothing. */
    public static CoastLights.Light light(long id) {
        return (id >>> 63) != (id >>> 62 & 1) ? CoastLights.listed(id) : null;
    }

    /** The monastery with this id, likewise. */
    public static Monasteries.Monastery monastery(long id) {
        return (id >>> 63) == (id >>> 62 & 1) && (id >>> 63) != (id >>> 61 & 1) ? Monasteries.listed(id ^ 1L << 61) : null;
    }

    /** The ids of all listed in the block rectangle [x0, x1) x [z0, z1). May wait for the terrain models, like {@link SettlementIndex#in}. */
    public static List<Long> in(int x0, int z0, int x1, int z1) {
        List<Long> l = new ArrayList<>();
        for (CoastLights.Light q : CoastLights.in(x0, z0, x1, z1)) if (q.kind() != CoastLights.Kind.HARBOUR) l.add(id(q));
        for (Monasteries.Monastery q : Monasteries.in(x0, z0, x1, z1)) l.add(id(q));
        return l;
    }

    /** The ids of those that somebody at block (x, z) discovers. Works out nothing and never waits. */
    static List<Long> beside(int x, int z) {
        List<Long> l = CoastLights.beside(x, z, LIT), m = Monasteries.beside(x, z, HOUSE, FIELDS);
        if (m.isEmpty()) return l;
        List<Long> all = new ArrayList<>(l);
        for (long id : m) all.add(id ^ 1L << 61);
        return all;
    }

    /** What the map of a player who knows the settlements {@code places} is told of one, or null when it is not known to stand. */
    static Seen seen(long id, Set<Long> places) {
        CoastLights.Light l = light(id);
        CoastLights.Site s = l == null ? null : CoastLights.peek(l);
        if (s != null) return new Seen(id, s.kind() == CoastLights.Kind.ROCK ? Kind.ROCK_LIGHT : s.kind() == CoastLights.Kind.BEACON ? Kind.BEACON : Kind.LIGHTHOUSE, s.x(), s.z(), 0, false, s.lamp(), name(l.port(), places));
        Monasteries.Monastery m = monastery(id);
        Monasteries.Site t = m == null ? null : Monasteries.peek(m);
        return t == null ? null : new Seen(id, Kind.MONASTERY, t.x(), t.z(), t.size(), m.ruin(), null, name(m.near(), places));
    }

    private static String name(SettlementIndex.Placed p, Set<Long> places) {
        SettlementBook.Place b = p == null || !places.contains(p.s().id()) ? null : SettlementBook.of(p.s().id());
        return b == null || !b.stands() ? "" : b.name();
    }

    /** The id of the settlement one belongs to, or 0. */
    static long nearest(long id) {
        CoastLights.Light l = light(id);
        Monasteries.Monastery m = l == null ? monastery(id) : null;
        SettlementIndex.Placed p = l != null ? l.port() : m != null ? m.near() : null;
        return p == null ? 0 : p.s().id();
    }
}
