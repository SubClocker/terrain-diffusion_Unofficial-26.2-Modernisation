package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.LongStream;

/**
 * What has become of the settlements in this world, and which player knows which: kept with the world
 * ({@code data/terrain-diffusion-mc/settlement_book.dat}).
 *
 * <p><b>Places.</b> {@link SettlementIndex} lists where settlements are meant to be; a settlement is built when the first
 * ground of it is made ({@link SettlementPlanner}), and what came of it is written down here then ({@link #note}): where it
 * really stands and how large it is, or that nothing stands there. So maps need no plan, which is long forgotten after a
 * restart, and never have one made.
 *
 * <p><b>Discovery.</b> Players discover a place by coming to its fields or, at a hamlet, to within {@value #NEAR} blocks of
 * its houses. Each of them is looked at once in {@value #EVERY} ticks, against the places written down near by. That
 * makes no terrain and never waits; everything one can walk into has been written down. Lights on the
 * coast and monasteries are discovered the same way ({@link Sights}).
 *
 * <p><b>Maps.</b> A map in a player's hands shows what that player has discovered: the client is told of it when the player
 * joins, and of every discovery and change after that ({@link SettlementsPayload}), and of nothing else. {@link #showAll} says whether the explorer, a tool
 * outside the game, shows every place or only those too.
 */
public final class SettlementBook extends SavedData {
    /** Ticks between two looks at a player. */
    private static final int EVERY = 60;
    /** Blocks from the houses at which a place counts as discovered where it has no fields that far out. */
    private static final int NEAR = 32;
    /** Side (blocks) of the squares the places are sorted into; no place reaches further from its middle. */
    private static final int SQUARE = 1024;

    public static final int QUAY = 1, RIVER = 2, COAST = 4;

    /**
     * A settlement of the list ({@code id}: {@link SettlementIndex.Settlement#id}) and what is known of it.
     *
     * @param buildings 0: nothing stands there
     * @param marks     {@link #QUAY}, {@link #RIVER} and {@link #COAST}: what it lies by
     * @param version   grows with the settlement; a map that keeps an older one asks anew. 0: only heard of, not built yet:
     *                  position and size are what the list expects
     */
    public record Place(long id, String name, int x, int z, int buildings, int core, int radius, Livelihood lives, SiteKind site, int marks, int version) {
        public boolean stands() {
            return buildings > 0;
        }

        public boolean built() {
            return version > 0;
        }

        private static Place of(SettlementPlan p) {
            SettlementIndex.Settlement s = p.settlement;
            return p.rejected ? new Place(s.id(), "", s.x(), s.z(), 0, 0, 0, s.livelihood(), s.kind(), 0, 1)
                    : new Place(s.id(), p.name, p.centreX, p.centreZ, Math.max(1, p.placedBuildings), p.coreRadius, p.radius, s.livelihood(), s.kind(),
                    (p.hasQuay ? QUAY : 0) | (p.riverSite ? RIVER : 0) | (p.coastSite ? COAST : 0), p.entries + 1);
        }

        private int reach() {
            return Math.min(SQUARE, Math.max(core + NEAR, radius));
        }
    }

    /** Counted up when {@link SettlementsPayload#write}, {@link Livelihood} or {@link SiteKind} change: an older list is left out. */
    private static final byte FORMAT = 1;

    /**
     * The places in one piece of bytes: the game turns saved data into its own form on the server's thread, and a map for
     * each of thousands of places takes a good part of a tick there.
     */
    private static final Codec<List<Place>> PLACES = Codec.BYTE_BUFFER.xmap(SettlementBook::unpack, SettlementBook::pack);

    private static ByteBuffer pack(List<Place> l) {
        FriendlyByteBuf b = new FriendlyByteBuf(Unpooled.buffer(16 + 64 * l.size()));
        b.writeByte(FORMAT);
        b.writeVarInt(l.size());
        for (Place p : l) SettlementsPayload.write(b, p);
        return ByteBuffer.wrap(b.array(), 0, b.writerIndex()).slice();
    }

    private static List<Place> unpack(ByteBuffer bytes) {
        try {
            FriendlyByteBuf b = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
            List<Place> l = new ArrayList<>();
            if (b.readByte() == FORMAT) for (int n = b.readVarInt(); n > 0; n--) l.add(SettlementsPayload.read(b));
            return l;
        } catch (RuntimeException e) {
            LoggerFactory.getLogger(SettlementBook.class).warn("What has become of the settlements could not be read and is written anew", e);
            return List.of();
        }
    }

    private static final Codec<Map<UUID, long[]>> IDS = Codec.unboundedMap(UUIDUtil.STRING_CODEC, Codec.LONG_STREAM.xmap(LongStream::toArray, LongStream::of));

    static final Codec<SettlementBook> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.BOOL.optionalFieldOf("maps_show_all", true).forGetter(b -> b.showAll),
            PLACES.optionalFieldOf("places", List.of()).forGetter(b -> List.copyOf(b.places.values())),
            IDS.optionalFieldOf("discovered", Map.of()).forGetter(b -> packed(b.known)),
            IDS.optionalFieldOf("sights", Map.of()).forGetter(b -> packed(b.sights))
    ).apply(i, SettlementBook::new));

    public static final SavedDataType<SettlementBook> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "settlement_book"), SettlementBook::new, CODEC, null);

    /** Of the world being played; null: none. */
    private static volatile SettlementBook open;

    /** Written by the threads that make chunks, taken into the book by the server's own. */
    private final Map<Long, Place> fresh = new ConcurrentHashMap<>();
    // (read by the explorer's threads too)
    private final Map<Long, Place> places = new ConcurrentHashMap<>();
    private final Map<UUID, Set<Long>> known = new ConcurrentHashMap<>(), sights = new ConcurrentHashMap<>();
    private volatile boolean showAll = true;
    /** Whether the places have the names of today. */
    private boolean named;
    /** The places that stand, by the square of their middle. The server's thread only. */
    private final Map<Long, List<Place>> squares = new HashMap<>();

    SettlementBook() {
    }

    private SettlementBook(boolean showAll, List<Place> places, Map<UUID, long[]> known, Map<UUID, long[]> sights) {
        this.showAll = showAll;
        for (Place p : places) put(p);
        fill(this.known, known);
        fill(this.sights, sights);
    }

    private static void fill(Map<UUID, Set<Long>> to, Map<UUID, long[]> from) {
        from.forEach((who, ids) -> {
            Set<Long> l = ConcurrentHashMap.newKeySet();
            for (long id : ids) l.add(id);
            to.put(who, l);
        });
    }

    private static Map<UUID, long[]> packed(Map<UUID, Set<Long>> of) {
        Map<UUID, long[]> m = new HashMap<>();
        of.forEach((who, ids) -> m.put(who, ids.stream().mapToLong(Long::longValue).toArray()));
        return m;
    }

    // ------------------------------------------------------------------ the world

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(SettlementsPayload.TYPE, SettlementsPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SightsPayload.TYPE, SightsPayload.CODEC);
        ServerTickEvents.END_SERVER_TICK.register(SettlementBook::tick);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            SettlementBook b = open;
            if (b == null) return;
            b.rename();
            UUID who = handler.player.getUUID();
            for (SettlementsPayload p : SettlementsPayload.whole(b.placesKnownTo(who))) tell(handler.player, p);
            for (SightsPayload p : SightsPayload.whole(b.seen(who, b.sightsKnownTo(who)))) tell(handler.player, p);
        });
    }

    private static void tell(ServerPlayer p, CustomPacketPayload what) {
        if (ServerPlayNetworking.canSend(p, what.type())) ServerPlayNetworking.send(p, what);
    }

    /** The overworld is loaded; nothing of it is made yet. */
    public static void open(ServerLevel overworld) {
        open = overworld.getDataStorage().computeIfAbsent(TYPE);
    }

    public static void close() {
        open = null;
    }

    /** The book of the world being played, or null. */
    public static SettlementBook get() {
        return open;
    }

    /** A settlement of this book's world is planned: what came of it. From any thread. */
    void note(SettlementPlan p) {
        write(Place.of(p));
    }

    /**
     * Writes down what came of a settlement, unless nothing came of it where a place was built before: its houses are
     * there, though a later plan of it fails (the climate or the rules may have changed since), and it stays what it was.
     */
    void write(Place p) {
        Place old = p.stands() ? null : place(p.id());
        if (old == null || !old.stands() || !old.built()) fresh.put(p.id(), p);
    }

    /** What is written of a settlement (see {@link Place#stands}), or null: nobody has come near it yet. From any thread. */
    public static Place of(long id) {
        SettlementBook b = open;
        if (b == null) return null;
        return b.place(id);
    }

    private Place place(long id) {
        Place p = fresh.get(id);
        return p != null ? p : places.get(id);
    }

    private static void tick(MinecraftServer s) {
        SettlementBook b = open;
        if (b == null) return;
        b.rename();
        int t = s.getTickCount(), k = 0;
        List<Place> changed = t % 20 == 0 ? b.take() : List.of();
        if (!changed.isEmpty()) for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            Set<Long> knows = b.knownTo(p.getUUID());
            List<Place> l = changed.stream().filter(q -> knows.contains(q.id())).limit(SettlementsPayload.MOST).toList();
            if (!l.isEmpty()) tell(p, new SettlementsPayload(false, false, l));
        }
        for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            if ((t + 7 * k++) % EVERY != 0 || p.level() != s.overworld()) continue;
            List<Place> found = b.visit(p.getUUID(), p.getX(), p.getZ());
            List<Sights.Seen> seen = b.seen(p.getUUID(), b.sight(p.getUUID(), p.getX(), p.getZ()));
            // (before the settlements: of two messages above the hotbar the last one stays, and that is the town's)
            if (!seen.isEmpty()) tell(p, new SightsPayload(false, true, seen));
            if (!found.isEmpty()) {
                tell(p, new SettlementsPayload(false, true, found));
                // (those that belong to it get its name on the map now)
                Set<Long> now = found.stream().map(Place::id).collect(java.util.stream.Collectors.toSet());
                List<Sights.Seen> its = b.seen(p.getUUID(), b.sightsKnownTo(p.getUUID()).stream().filter(id -> now.contains(Sights.nearest(id))).toList());
                if (!its.isEmpty()) tell(p, new SightsPayload(false, false, its));
            }
        }
    }

    // ------------------------------------------------------------------ places

    /** Takes in what the threads that make chunks have written: what is new or has changed. The server's thread. */
    List<Place> take() {
        if (fresh.isEmpty()) return List.of();
        List<Place> changed = new ArrayList<>();
        for (Map.Entry<Long, Place> e : fresh.entrySet()) {
            Place p = e.getValue();
            if (!p.equals(places.get(p.id()))) {
                put(p);
                setDirty();
                changed.add(p);
            }
            fresh.remove(e.getKey(), p);
        }
        return changed;
    }

    /** Gives the places of a world from before the names hung on the place alone the names that maps and new signposts give them. The server's thread. */
    void rename() {
        if (named || SiteClimate.at(0, 0, SettlementIndex.coarseBlocks()) == null) return;   // (names ask for the climate)
        named = true;
        for (Place p : List.copyOf(places.values())) {
            String n = p.stands() ? SettlementNames.of(p.id()) : p.name();
            if (n.equals(p.name())) continue;
            put(new Place(p.id(), n, p.x(), p.z(), p.buildings(), p.core(), p.radius(), p.lives(), p.site(), p.marks(), p.version()));
            setDirty();
        }
    }

    private void put(Place p) {
        Place old = places.put(p.id(), p);
        if (old != null && old.stands()) {
            List<Place> l = squares.get(square(old.x(), old.z()));
            if (l != null) l.remove(old);
        }
        if (p.stands()) squares.computeIfAbsent(square(p.x(), p.z()), k -> new ArrayList<>(2)).add(p);
    }

    private static long square(int x, int z) {
        return key(Math.floorDiv(WorldPlanet.wrapBlockX(x), SQUARE), Math.floorDiv(z, SQUARE));
    }

    private static long key(int a, int b) {
        return (long) a << 32 ^ b & 0xffffffffL;
    }

    // ------------------------------------------------------------------ discovery

    /** A player is at (x, z): the places discovered there now, known to the player from now on; mostly none. The server's thread. */
    List<Place> visit(UUID who, double x, double z) {
        List<Place> found = List.of();
        int px = WorldPlanet.wrapBlockX((int) Math.floor(x)), pz = (int) Math.floor(z), period = WorldPlanet.active() ? WorldPlanet.periodBlocks() : 0;
        int a = Math.floorDiv(px, SQUARE), b = Math.floorDiv(pz, SQUARE), round = period / SQUARE;   // (squares fit round the planet)
        for (int i = b - 1; i <= b + 1; i++) for (int j = a - 1; j <= a + 1; j++) {
            List<Place> l = squares.get(key(round > 0 ? WorldPlanet.wrap(j, round) : j, i));
            if (l != null) for (Place p : l) {
                double dx = Math.abs((double) p.x() - px), r = p.reach();
                if (period > 0) dx = Math.min(dx, period - dx);
                if (Math.hypot(dx, p.z() - pz) > r || !learn(known, who, p.id())) continue;
                if (found.isEmpty()) found = new ArrayList<>(2);
                found.add(p);
            }
        }
        return found;
    }

    /** The same for lights and monasteries: the ids of those discovered there now. The server's thread. */
    List<Long> sight(UUID who, double x, double z) {
        List<Long> found = List.of();
        for (long id : Sights.beside(WorldPlanet.wrapBlockX((int) Math.floor(x)), (int) Math.floor(z))) {
            if (!learn(sights, who, id)) continue;
            if (found.isEmpty()) found = new ArrayList<>(2);
            found.add(id);
        }
        return found;
    }

    /** What the map of a player is told of these lights and monasteries. */
    private List<Sights.Seen> seen(UUID who, java.util.Collection<Long> ids) {
        Set<Long> places = knownTo(who);
        return ids.stream().map(id -> Sights.seen(id, places)).filter(java.util.Objects::nonNull).toList();
    }

    private boolean learn(Map<UUID, Set<Long>> what, UUID who, long id) {
        if (!what.computeIfAbsent(who, k -> ConcurrentHashMap.newKeySet()).add(id)) return false;
        setDirty();
        return true;
    }

    /**
     * A player hears of a place without having been there: for signposts and the like, which nothing uses yet. A place
     * nobody has built ({@code version} 0) is written down as told until it is. False: it was known.
     */
    public boolean reveal(UUID who, Place p) {
        if (places.get(p.id()) == null) put(p);
        return learn(known, who, p.id());
    }

    /** The ids of the places a player knows; some may turn out empty ({@link Place#stands}). From any thread, not to be changed. */
    public Set<Long> knownTo(UUID who) {
        Set<Long> l = known.get(who);
        return l == null ? Set.of() : java.util.Collections.unmodifiableSet(l);
    }

    /** The ids ({@link Sights}) of the lights and monasteries a player knows. From any thread, not to be changed. */
    public Set<Long> sightsKnownTo(UUID who) {
        Set<Long> l = sights.get(who);
        return l == null ? Set.of() : java.util.Collections.unmodifiableSet(l);
    }

    /** The places a player knows and that stand, as far as is known. */
    List<Place> placesKnownTo(UUID who) {
        List<Place> l = new ArrayList<>();
        for (long id : knownTo(who)) {
            Place p = places.get(id);
            if (p != null && p.stands()) l.add(p);
        }
        return l;
    }

    /** The nearest of the places a player knows and that stand, or null. From any thread. */
    Place nearestKnown(UUID who, double x, double z) {
        Place best = null;
        double near = Double.MAX_VALUE;
        for (Place p : placesKnownTo(who)) {
            double d = Math.hypot(p.x() + turns(p.x(), x) - x, p.z() - z);
            if (d >= near) continue;
            near = d;
            best = p;
        }
        return best;
    }

    /** What to add to block column {@code x} to have it on the same side of a planet's seam as {@code here}. */
    static int turns(int x, double here) {
        int period = WorldPlanet.active() ? WorldPlanet.periodBlocks() : 0;
        return period == 0 ? 0 : (int) Math.round((here - x) / period) * period;
    }

    // ------------------------------------------------------------------ maps

    /** Whether the explorer shows every settlement, or players only those they have discovered. */
    public boolean showAll() {
        return showAll;
    }

    public void setShowAll(boolean all) {
        if (all == showAll) return;
        showAll = all;
        setDirty();
    }
}
