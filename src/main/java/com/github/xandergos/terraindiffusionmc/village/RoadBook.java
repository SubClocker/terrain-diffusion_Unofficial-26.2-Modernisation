package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;
import com.github.xandergos.terraindiffusionmc.village.building.Palette;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.BlockPos;
import org.slf4j.LoggerFactory;

/**
 * The roads and streets that stand in the world already, as those who travel along them need them: the middle lines of the
 * roads by terrain tile, the streets by settlement. {@link RoadTile} and {@link SettlementPlan} are made with new land and
 * forgotten soon; in land that was finished long ago they would have to be made again from its ground, and may come out
 * otherwise after an update of the mod. What is written down here when they are first made belongs to the blocks that stand
 * there. So it comes before them, and nothing here ever asks for ground.
 *
 * <p>Kept by {@link SettlementStore}, one small file for {@value #SIDE} by {@value #SIDE} tiles. After its head it holds
 * records of a kind, a place, a length and as many bytes; the roads, streets and squares in one have their length too. So a
 * later form may add records and, at the end of each, more to say, and whoever does not know that passes over it and leaves
 * it there. What is missing means that nobody travels at that place, nothing else. What is damaged, or of a form that this
 * one can not read, means the same and is never written over.
 */
public final class RoadBook {
    /** Counted up when those who know only the form before could not even pass over what is new; what is added needs none. */
    static final int VERSION = 2;
    private static final int SIDE = 16;
    /** Whose road it is: the planner's. The other numbers are kept free for roads that come from somebody else. */
    private static final byte PLANNED = 0;
    /** The planner's too, to the gate of a monastery or a castle: where it ends is written with it, since the list does not say that. */
    private static final byte TO_GATE = 1;
    /** So far from its true line a road may come back: blocks to the side, and in height. */
    private static final double FLAT = 0.08, UP = 0.05;
    /** So many tiles and settlements are kept ready. */
    private static final int TILES_AT_ONCE = 512, PLACES_AT_ONCE = 64;

    /** The roads of a terrain tile, and the places before the doors of the inns on them. */
    record Tile(List<RoadTile.Pass> passes, List<BlockPos> inns) {
        static Tile of(RoadTile r) {
            List<BlockPos> l = new ArrayList<>();
            for (BuildingSite s : r.sites) if (s.type() == BuildingType.INN) l.add(door(s));
            return new Tile(r.passes, l);
        }
    }

    /** The kinds of records. */
    private static final int TILE = 0, PLACE = 1, WALK = 2;

    /** A record as it lies in the file. */
    private record Entry(byte kind, long id, byte[] bytes) {
    }

    /** What the file of one region holds, as bytes: few of them are ever looked at. */
    private static final class Region {
        /** By kind. */
        final List<Map<Long, byte[]>> all = List.of(new ConcurrentHashMap<>(), new ConcurrentHashMap<>(), new ConcurrentHashMap<>());
        /** Those of kinds this form does not know. */
        final List<Entry> others = new ArrayList<>();
        /** There is a file that can not be read: it is left alone. */
        boolean closed;

        Map<Long, byte[]> of(int kind) {
            return all.get(kind);
        }
    }

    private static final ConcurrentHashMap<Long, CompletableFuture<Region>> REGIONS = WorldCaches.kept(new ConcurrentHashMap<>());
    // (what has been looked up; empty where nothing is written down)
    private static final ConcurrentHashMap<Long, Optional<Tile>> TILES = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final ConcurrentHashMap<Long, Optional<SettlementPlan>> PLACES = WorldCaches.kept(new ConcurrentHashMap<>());
    /** By the end of a road that is no settlement: the way on to the gate there. */
    private static final ConcurrentHashMap<Long, Optional<double[][]>> WALKS = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final ConcurrentHashMap<Long, Object> ASKED = WorldCaches.kept(new ConcurrentHashMap<>());
    /** The settlements first written down since the world was opened: their plans are what stands there. */
    private static final ConcurrentHashMap<Long, Boolean> NEW = WorldCaches.kept(new ConcurrentHashMap<>());
    /** Those that the log has been told of. */
    private static final ConcurrentHashMap<Long, Boolean> DAMAGED = WorldCaches.kept(new ConcurrentHashMap<>());
    private static ExecutorService worker;

    private RoadBook() {
    }

    private static synchronized void later(Runnable r) {
        if (worker == null) worker = Executors.newSingleThreadExecutor(q -> {
            Thread t = new Thread(q, "road-book");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        worker.execute(() -> {
            try {
                r.run();
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(RoadBook.class).warn("The roads that stand could not be looked up", e);
            }
        });
    }

    /** Another world, or other settings. */
    static void clear() {
        for (Map<?, ?> m : List.of(REGIONS, TILES, PLACES, WALKS, ASKED, NEW, DAMAGED)) m.clear();
    }

    /** Waits until everything made so far is written down: the world is closed next. */
    static void finish() {
        ExecutorService w;
        synchronized (RoadBook.class) {
            w = worker;
            worker = null;
        }
        if (w == null) return;
        w.shutdown();
        try {
            if (!w.awaitTermination(5, TimeUnit.SECONDS)) LoggerFactory.getLogger(RoadBook.class).warn("Not all roads were written down before the world was closed");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------ roads

    private static long key(int tx, int tz) {
        int T = Terrain.size();
        return SettlementIndex.key(Math.floorDiv(tx, T), Math.floorDiv(tz, T));
    }

    /** The roads of the terrain tile at a block as they stand there; null where that is not known, or not yet. Never waits, never makes anything. */
    static Tile peek(int x, int z) {
        Home h = Home.now();
        if (h.dir() == null) return made(x, z);
        long k = key(x, z);
        Optional<Tile> l = TILES.get(k);
        if (l != null) return l.orElseGet(() -> made(x, z));
        if (first(h, k)) later(() -> read(h, x, z));
        return null;
    }

    /** Whether nobody has asked for it yet. */
    private static boolean first(Home h, long k) {
        Object mine = new Object();
        return !ASKED.containsKey(k) && h.put(ASKED, k, mine) == mine && h == Home.now();
    }

    private static Tile made(int x, int z) {
        RoadTile r = RoadTile.peek(x, z);
        return r == null ? null : Tile.of(r);
    }

    /** The same, but looked up at once: not for the main or the render thread. */
    static Tile known(int x, int z) {
        Home h = Home.now();
        return (h.dir() == null ? Optional.<Tile>empty() : read(h, x, z)).orElseGet(() -> made(x, z));
    }

    /** The same, and made where nothing is written down. */
    static Tile make(int x, int z) {
        Tile l = known(x, z);
        int T = Terrain.size();
        return l != null ? l : Tile.of(RoadTile.tile(Math.floorDiv(x, T) * T, Math.floorDiv(z, T) * T));
    }

    private static Optional<Tile> read(Home h, int x, int z) {
        long k = key(x, z);
        Optional<Tile> l = TILES.get(k);
        if (l != null) return l;
        byte[] b = region(h, x, z).of(TILE).get(k);
        l = Optional.empty();
        int before = RoadNetwork.misses();
        if (b != null) try {
            l = Optional.of(tile(b, x, z));
            if (RoadNetwork.misses() != before) {   // the list of settlements could not be read: later perhaps
                ASKED.remove(k);
                return Optional.empty();
            }
        } catch (IOException | RuntimeException e) {
            damaged(k, "roads of the land", x, z, e);
            l = Optional.of(new Tile(List.of(), List.of()));
        }
        if (TILES.size() > TILES_AT_ONCE) {
            TILES.clear();
            ASKED.clear();
        }
        return h.put(TILES, k, l);
    }

    private static void damaged(long k, String what, int x, int z, Exception e) {
        if (DAMAGED.put(k, Boolean.TRUE) == null) LoggerFactory.getLogger(RoadBook.class).warn("What is kept of the {} at {}, {} is damaged; nobody travels there: {}", what, x, z, e.toString());
    }

    /**
     * Writes down the roads of a tile that has just been made for world {@code h}, or that there are none, unless something is
     * written there already: that is what stands, whatever is made of the same ground now.
     */
    static void note(Home h, int tx, int tz, RoadTile r) {
        if (h.dir() == null) return;
        later(() -> {
            long k = key(tx, tz);
            Region g = region(h, tx, tz);
            if (g.of(TILE).containsKey(k)) return;
            put(g.of(TILE), k, bytes(Tile.of(r)));
            TILES.remove(k);
            h.put(TILES, k, Optional.of(Tile.of(r)));
            keep(h, tx, tz, g);
        });
    }

    // ------------------------------------------------------------------ settlements

    /** A settlement as it stands: its middle, size, streets, squares and what one may walk and drive over; null where that is not known, or not yet. */
    public static SettlementPlan place(SettlementIndex.Settlement s) {
        Home h = Home.now();
        if (s.world() != h.world() || RoadNetwork.lone(s)) return null;
        SettlementPlan p = SettlementPlanner.peek(s.id());
        if (h.dir() == null || p != null && NEW.containsKey(s.id())) return p;
        Optional<SettlementPlan> q = PLACES.get(s.id());
        if (q == null) {
            if (first(h, ~s.id())) later(() -> place(h, s));
            return null;
        }
        return q.isEmpty() || q.get().rejected && p != null ? p : q.get();
    }

    private static void place(Home h, SettlementIndex.Settlement s) {
        if (PLACES.containsKey(s.id())) return;
        byte[] b = region(h, s.x(), s.z()).of(PLACE).get(s.id());
        SettlementPlan p = null;
        if (b != null) try {
            p = plan(b, s);
        } catch (IOException | RuntimeException e) {
            damaged(s.id(), "settlement", s.x(), s.z(), e);
        }
        if (PLACES.size() > PLACES_AT_ONCE) {
            PLACES.clear();
            ASKED.clear();
        }
        h.put(PLACES, s.id(), Optional.ofNullable(p));
    }

    /**
     * Writes down a settlement that has just been planned for world {@code h}, unless one stands there already: a plan that
     * comes out otherwise than the last one, after an update of the mod, has built nothing.
     */
    static void note(Home h, SettlementPlan p) {
        if (h.dir() == null) return;
        later(() -> {
            SettlementIndex.Settlement s = p.settlement;
            Region g = region(h, s.x(), s.z());
            byte[] had = g.of(PLACE).get(s.id());
            if (had != null && (p.rejected || had.length != NOTHING_STANDS)) return;
            put(g.of(PLACE), s.id(), bytes(p));
            h.put(NEW, s.id(), Boolean.TRUE);
            PLACES.remove(s.id());
            ASKED.remove(~s.id());
            keep(h, s.x(), s.z(), g);
        });
    }

    // ------------------------------------------------------------------ monasteries and castles

    /**
     * The way from the gate of the monastery or the castle at this end of a road out to it, as it was laid: {x, z} in its own
     * frame; null where none leads there, or that is not known, or not yet. Never waits.
     */
    static double[][] walk(SettlementIndex.Settlement end) {
        Home h = Home.now();
        if (h.dir() == null || end.world() != h.world()) return null;
        Optional<double[][]> w = WALKS.get(end.id());
        if (w == null && first(h, ~end.id())) later(() -> walk(h, end));
        return w == null ? null : w.orElse(null);
    }

    private static void walk(Home h, SettlementIndex.Settlement end) {
        byte[] b = region(h, end.x(), end.z()).of(WALK).get(end.id());
        double[][] w = null;
        if (b != null && b.length > 0) try {
            double[][] p = line(new DataInputStream(new ByteArrayInputStream(b)), false);
            w = new double[][]{p[0], p[1]};
        } catch (IOException | RuntimeException e) {
            damaged(end.id(), "way to the gate", end.x(), end.z(), e);
        }
        if (WALKS.size() > PLACES_AT_ONCE) {
            WALKS.clear();
            ASKED.clear();
        }
        h.put(WALKS, end.id(), Optional.ofNullable(w));
    }

    /** Writes down the way to the gate of a monastery or a castle that has just been planned, or that it has none, unless that is written there already. */
    static void note(Home h, SettlementIndex.Settlement end, double[][] walk) {
        if (h.dir() == null) return;
        later(() -> {
            Region g = region(h, end.x(), end.z());
            if (g.of(WALK).containsKey(end.id())) return;
            double[] level = new double[walk == null ? 0 : walk[0].length];
            put(g.of(WALK), end.id(), bytes(out -> {
                if (level.length > 1) line(out, walk[0], walk[1], level, level);
            }));
            WALKS.remove(end.id());
            ASKED.remove(~end.id());
            keep(h, end.x(), end.z(), g);
        });
    }

    // ------------------------------------------------------------------ files

    private static void put(Map<Long, byte[]> m, long id, byte[] b) {
        if (b.length < 1 << 20) m.put(id, b);   // (many times what the largest town takes)
    }

    private static byte[] bytes(SettlementStore.Writer w) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try {
            w.write(new DataOutputStream(b));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return b.toByteArray();
    }

    /** A part with its length before it: who reads it may leave off anywhere. */
    private static void part(DataOutputStream out, SettlementStore.Writer w) throws IOException {
        byte[] b = bytes(w);
        number(out, b.length);
        out.write(b);
    }

    private static DataInputStream part(DataInputStream in) throws IOException {
        return new DataInputStream(new ByteArrayInputStream(bytes(in, number(in))));
    }

    private static byte[] bytes(DataInputStream in, long n) throws IOException {
        if (n < 0 || n > in.available()) throw new IOException("too short");
        return in.readNBytes((int) n);
    }

    /** Blocks along the side of what one file holds. */
    static int regionBlocks() {
        return Terrain.size() * SIDE;
    }

    private static int part(int x) {
        return Math.floorDiv(x, Terrain.size() * SIDE);
    }

    private static Region region(Home h, int x, int z) {
        int rx = part(x), rz = part(z);
        CompletableFuture<Region> mine = new CompletableFuture<>(), f = h.put(REGIONS, SettlementIndex.key(rx, rz), mine);
        if (f == mine) {
            Region g = null;
            try {
                g = SettlementStore.load('w', rx, rz, h, in -> {
                    Region q = new Region();
                    for (int n = in.readInt(); n > 0; n--) {
                        byte kind = in.readByte();
                        long id = in.readLong();
                        byte[] b = bytes(in, in.readInt());
                        if (kind >= 0 && kind < q.all.size()) q.of(kind).put(id, b);
                        else q.others.add(new Entry(kind, id, b));
                    }
                    return q;
                });
            } finally {
                if (g == null) {
                    g = new Region();
                    g.closed = SettlementStore.kept('w', rx, rz, h);
                }
                mine.complete(g);
            }
        }
        return f.join();
    }

    private static void keep(Home h, int x, int z, Region g) {
        if (g.closed) return;
        SettlementStore.save('w', part(x), part(z), h, out -> {
            List<Entry> l = new ArrayList<>(g.others);
            for (byte k = 0; k < g.all.size(); k++) for (Map.Entry<Long, byte[]> e : g.of(k).entrySet()) l.add(new Entry(k, e.getKey(), e.getValue()));
            l.sort(java.util.Comparator.comparingInt(Entry::kind).thenComparingLong(Entry::id));   // (the same roads make the same file, whichever were asked for first)
            out.writeInt(l.size());
            for (Entry r : l) {
                out.writeByte(r.kind);
                out.writeLong(r.id);
                out.writeInt(r.bytes.length);
                out.write(r.bytes);
            }
        });
    }

    /** Whether a road, an inn beside one, a settlement or a way to a gate that is written down in a file lies in a box. Asks for no list. */
    static boolean kept(DataInputStream in, SavedThings.Box b) throws IOException {
        for (int n = in.readInt(); n > 0; n--) {
            byte kind = in.readByte();
            long id = in.readLong();
            DataInputStream e = new DataInputStream(new ByteArrayInputStream(bytes(in, in.readInt())));
            if (switch (kind) {
                case TILE -> {
                    int T = Terrain.size();
                    double x = (id >> 32) * (double) T, z = (int) id * (double) T;
                    yield b.near(x, z, x + T, z + T, VERGE) && tile(e, b);
                }
                case PLACE -> {
                    if (e.readInt() == 0) yield false;
                    e.readUTF();
                    long x = number(e), z = number(e);
                    number(e);
                    number(e);
                    yield b.near(x, z, number(e));
                }
                case WALK -> e.available() > 0 && along(line(e, false), b);
                default -> throw new IOException("an entry of a kind that is not known");
            }) return true;
        }
        return false;
    }

    /** Blocks beside the middle of a road that still belong to it, and round the door of an inn. */
    private static final int VERGE = 12, INN = 24;

    private static boolean tile(DataInputStream in, SavedThings.Box b) throws IOException {
        for (long n = number(in); n > 0; n--) {
            DataInputStream o = part(in);
            byte whose = o.readByte();
            if (whose != PLANNED && whose != TO_GATE) return true;   // (somebody's road, of a form that is not known)
            o.skipNBytes(9);   // which road, and its class
            number(o);
            o.skipNBytes(8);
            if (o.readBoolean() && along(line(o, false), b)) return true;
        }
        for (BlockPos p : doors(in)) if (b.near(p.getX(), p.getZ(), INN)) return true;
        return false;
    }

    private static boolean along(double[][] line, SavedThings.Box b) {
        for (int i = 0; i < line[0].length; i++) if (b.near(line[0][i], line[1][i], VERGE)) return true;
        return false;
    }

    // ------------------------------------------------------------------ lines as bytes

    /** Whole numbers near zero take one byte, others up to ten. */
    private static void number(DataOutputStream out, long a) throws IOException {
        for (a = a << 1 ^ a >> 63; (a & ~127L) != 0; a >>>= 7) out.writeByte((int) (a & 127 | 128));
        out.writeByte((int) a);
    }

    private static long number(DataInputStream in) throws IOException {
        long a = 0;
        for (int s = 0; s < 70; s += 7) {
            int b = in.readUnsignedByte();
            a |= (long) (b & 127) << s;
            if (b < 128) return a >>> 1 ^ -(a & 1);
        }
        throw new IOException("no number");
    }

    /** Points of a line: those from which the others come back near enough; {@code mark} is kept as it is and changes only at points. */
    static void line(DataOutputStream out, double[] x, double[] z, double[] y, double[] mark) throws IOException {
        int n = x.length;
        double[] s = lengths(x, z);
        BitSet keep = new BitSet();
        List<Integer> fixed = new ArrayList<>(List.of(0));
        for (int i = 1; i < n - 1; i++) if ((mark[i] < 0) != (mark[i - 1] < 0) || (mark[i] < 0) != (mark[i + 1] < 0)) fixed.add(i);
        fixed.add(n - 1);
        ArrayDeque<int[]> todo = new ArrayDeque<>();
        for (int i = 0; i < fixed.size(); i++) {
            keep.set(fixed.get(i));
            if (i > 0) todo.add(new int[]{fixed.get(i - 1), fixed.get(i)});
        }
        while (!todo.isEmpty()) {
            int[] a = todo.pop();
            double worst = 1;
            int at = -1;
            for (int i = a[0] + 1; i < a[1]; i++) {
                double u = (s[i] - s[a[0]]) / Math.max(1e-6, s[a[1]] - s[a[0]]);
                double d = Math.max(Math.hypot(between(x, a, u) - x[i], between(z, a, u) - z[i]) / FLAT, Math.max(Math.abs(between(y, a, u) - y[i]) / UP, Math.abs(Math.abs(between(mark, a, u)) - Math.abs(mark[i])) / 0.3));
                if (d > worst) {
                    worst = d;
                    at = i;
                }
            }
            if (at < 0) continue;
            keep.set(at);
            todo.add(new int[]{a[0], at});
            todo.add(new int[]{at, a[1]});
        }
        number(out, keep.cardinality());
        long[] last = new long[5];
        for (int i = keep.nextSetBit(0); i >= 0; i = keep.nextSetBit(i + 1)) {
            long[] now = {Math.round(s[i] * 32), Math.round(x[i] * 32), Math.round(z[i] * 32), Math.round(y[i] * 32), Math.round(Math.abs(mark[i]) * 16) * 2 + (mark[i] < 0 ? 1 : 0)};
            for (int k = 0; k < 5; k++) number(out, now[k] - last[k]);
            last = now;
        }
    }

    private static double between(double[] v, int[] a, double u) {
        return v[a[0]] + u * (v[a[1]] - v[a[0]]);
    }

    private static double[] lengths(double[] x, double[] z) {
        double[] s = new double[x.length];
        for (int i = 1; i < s.length; i++) s[i] = s[i - 1] + Math.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
        return s;
    }

    /**
     * {x, z, y, mark} about a block apart: for a road evenly round the bends between the points kept, for a street with its
     * {@code corners} straight from each of them to the next.
     */
    static double[][] line(DataInputStream in, boolean corners) throws IOException {
        int n = (int) number(in);
        if (n < 1 || n > 1 << 14) throw new IOException("no line");
        double[][] p = new double[5][n];
        long[] v = new long[5];
        for (int i = 0; i < n; i++) for (int k = 0; k < 5; k++) p[k][i] = (v[k] += number(in));
        for (int k = 0; k < 4; k++) for (int i = 0; i < n; i++) p[k][i] /= 32;
        int m = Math.max(2, (int) Math.round(p[0][n - 1]) + 1);
        if (n < 2 || m > 1 << 16) throw new IOException("no line");
        if (corners) return straight(p, n);
        double[][] o = new double[4][m];
        for (int j = 0, a = 0; j < m; j++) {
            double s = p[0][n - 1] * j / (m - 1);
            while (a < n - 2 && p[0][a + 1] <= s) a++;
            double w = Math.max(1e-6, p[0][a + 1] - p[0][a]), u = Math.max(0, Math.min(1, (s - p[0][a]) / w));
            for (int k = 0; k < 2; k++) o[k][j] = curve(p[0], p[k + 1], a, w, u);
            o[2][j] = p[3][a] + u * (p[3][a + 1] - p[3][a]);
            boolean on = ((long) p[4][a] & 1) != 0 && ((long) p[4][a + 1] & 1) != 0;
            double wide = ((long) p[4][a] >> 1) * (1 - u) / 16 + ((long) p[4][a + 1] >> 1) * u / 16;
            o[3][j] = on ? -wide : wide;
        }
        return o;
    }

    private static double[][] straight(double[][] p, int n) throws IOException {
        int m = 1;
        for (int i = 1; i < n; i++) m += pieces(p, i);
        if (m > 1 << 16) throw new IOException("no line");
        double[][] o = new double[4][m];
        for (int i = 1, j = 0; i < n; i++) for (int k = i == 1 ? 0 : 1, q = pieces(p, i); k <= q; k++, j++) {
            for (int c = 0; c < 3; c++) o[c][j] = p[c + 1][i - 1] + (p[c + 1][i] - p[c + 1][i - 1]) * k / q;
        }
        return o;
    }

    private static int pieces(double[][] p, int i) {
        return Math.max(1, (int) Math.min(1 << 17, Math.ceil(p[0][i] - p[0][i - 1] - 0.05)));
    }

    /** A curve through the points of which piece a is asked for: it goes through both its ends in the direction of their neighbours. */
    private static double curve(double[] s, double[] v, int a, double w, double u) {
        double m0 = slope(s, v, a), m1 = slope(s, v, a + 1), u2 = u * u, u3 = u2 * u;
        return (2 * u3 - 3 * u2 + 1) * v[a] + (u3 - 2 * u2 + u) * w * m0 + (3 * u2 - 2 * u3) * v[a + 1] + (u3 - u2) * w * m1;
    }

    private static double slope(double[] s, double[] v, int i) {
        int n = s.length;
        if (i == 0) return (v[1] - v[0]) / Math.max(1e-6, s[1] - s[0]);
        if (i == n - 1) return (v[n - 1] - v[n - 2]) / Math.max(1e-6, s[n - 1] - s[n - 2]);
        // (the nearer neighbour counts for more)
        double a = Math.max(1e-6, s[i] - s[i - 1]), b = Math.max(1e-6, s[i + 1] - s[i]);
        return ((v[i] - v[i - 1]) / a * b + (v[i + 1] - v[i]) / b * a) / (a + b);
    }

    static byte[] bytes(Tile r) {
        return bytes(out -> {
            number(out, r.passes.size());
            for (RoadTile.Pass p : r.passes) part(out, q -> road(q, p));
            doors(out, r.inns);
        });
    }

    private static void road(DataOutputStream out, RoadTile.Pass p) throws IOException {
        boolean gate = RoadNetwork.lone(p.link().b);
        out.writeByte(gate ? TO_GATE : PLANNED);
        out.writeLong(p.link().key);
        out.writeByte(p.link().cls);
        number(out, p.pl.shiftX());
        out.writeFloat((float) p.arc0);
        out.writeFloat((float) p.arc1);
        Route q = p.line;
        out.writeBoolean(q != null);
        if (q != null) {
            double[] mark = new double[q.n];
            for (int i = 0; i < q.n; i++) mark[i] = q.spanAt(i) != null ? -q.halfAt(i) : q.halfAt(i);
            line(out, q.x, q.z, q.y, mark);
        }
        if (gate) gate(out, p.link());
    }

    static Tile tile(byte[] b, int x, int z) throws IOException {
        int T = Terrain.size(), tx = Math.floorDiv(x, T) * T, tz = Math.floorDiv(z, T) * T;
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(b));
        List<RoadNetwork.PlacedLink> links = RoadNetwork.roughly(tx, tz, tx + T, tz + T, 60);
        List<RoadTile.Pass> l = new ArrayList<>();
        for (long n = number(in); n > 0; n--) {
            RoadTile.Pass p = road(part(in), links);
            if (p != null) l.add(p);
        }
        return new Tile(l, doors(in));
    }

    /** One road; null where the list knows nothing of it any more, so that it leads nobody anywhere, or it is of a kind this form does not know. */
    private static RoadTile.Pass road(DataInputStream in, List<RoadNetwork.PlacedLink> links) throws IOException {
        byte whose = in.readByte();
        if (whose != PLANNED && whose != TO_GATE) return null;
        long key = in.readLong();
        int cls = in.readByte(), shift = (int) number(in);
        double a = in.readFloat(), c = in.readFloat();
        double[][] p = in.readBoolean() ? line(in, false) : null;
        RoadNetwork.PlacedLink q = null;
        for (RoadNetwork.PlacedLink o : links) if (o.l().key == key && o.shiftX() == shift) {
            q = o;
            break;
        }
        if (whose == TO_GATE) {
            RoadNetwork.Link l = gate(in, key, cls, q);
            q = l == null ? null : new RoadNetwork.PlacedLink(l, shift);
        }
        if (q == null) return null;
        RoadTile.Pass t = new RoadTile.Pass(q, null, null, a, c);
        if (p != null) t.line = Route.standing(p[0], p[1], p[2], p[3]);
        return t;
    }

    /** What the list does not say of a road to a monastery or a castle: where it ends, and of the short ones to castles all of it. */
    private static void gate(DataOutputStream out, RoadNetwork.Link l) throws IOException {
        out.writeLong(l.a.id());
        out.writeLong(l.b.id());
        for (int v : new int[]{l.b.x(), l.b.z(), l.width}) number(out, v);
        out.writeFloat(l.tAnn);
        out.writeFloat(l.hi);
        int n = l.xs.length, from = CastleRoads.is(l.b) ? 0 : n - 1;
        number(out, n - from);
        for (int i = from; i < n; i++) {
            number(out, Math.round(l.xs[i] * 32));
            number(out, Math.round(l.zs[i] * 32));
        }
    }

    /** That road as it ran when it was written down; null where the list has its settlement or its monastery no more. {@code listed}: as the list has it, or null. */
    private static RoadNetwork.Link gate(DataInputStream in, long key, int cls, RoadNetwork.PlacedLink listed) throws IOException {
        long from = in.readLong(), to = in.readLong();
        int bx = (int) number(in), bz = (int) number(in), width = (int) number(in);
        float temp = in.readFloat(), wet = in.readFloat();
        int n = (int) number(in);
        if (n < 1 || n > 1 << 10) throw new IOException("no road");
        double[] xs = new double[n], zs = new double[n];
        for (int i = 0; i < n; i++) {
            xs[i] = number(in) / 32.0;
            zs[i] = number(in) / 32.0;
        }
        if (n == 1) return listed == null ? null : RoadNetwork.endingAt(listed.l(), xs[0], zs[0]);
        SettlementIndex.Settlement a = SettlementIndex.listed(from, true);
        return a == null ? null : new RoadNetwork.Link(key, a, CastleRoads.end(to, bx, bz, a.world()), 0, cls, width, 0, xs, zs, temp, wet);
    }

    // ------------------------------------------------------------------ settlements as bytes

    /** Two blocks before the front door. */
    static BlockPos door(BuildingSite s) {
        return new BlockPos(s.worldX(s.width() / 2, -2), s.groundY(), s.worldZ(s.width() / 2, -2));
    }

    private static void doors(DataOutputStream out, List<BlockPos> l) throws IOException {
        number(out, l.size());
        for (BlockPos p : l) {
            number(out, p.getX());
            number(out, p.getY());
            number(out, p.getZ());
        }
    }

    private static List<BlockPos> doors(DataInputStream in) throws IOException {
        List<BlockPos> l = new ArrayList<>();
        for (long n = number(in); n > 0; n--) l.add(new BlockPos((int) number(in), (int) number(in), (int) number(in)));
        return l;
    }

    /** Where people rest in a settlement: before its inns and taverns. */
    public static List<BlockPos> rests(SettlementPlan p) {
        if (p.rests != null) return p.rests;
        List<BlockPos> l = new ArrayList<>();
        for (BuildingSite b : p.buildings) if (b.type() == BuildingType.INN || b.type() == BuildingType.TAVERN) l.add(door(b));
        return l;
    }

    /** So many bytes has an entry that says that nothing stands there. */
    private static final int NOTHING_STANDS = 4;

    static byte[] bytes(SettlementPlan p) {
        return bytes(out -> {
            out.writeInt(p.rejected ? 0 : p.entries + 1);
            if (!p.rejected) place(out, p);
        });
    }

    private static void place(DataOutputStream out, SettlementPlan p) throws IOException {
        out.writeUTF(p.name);
        for (int v : new int[]{p.centreX, p.centreZ, p.centreY, p.coreRadius, p.radius, p.placedBuildings}) number(out, v);
        number(out, p.streets.size());
        for (SettlementPlan.Street s : p.streets) part(out, o -> {
            o.writeByte(PLANNED);
            number(o, s.rank());
            o.writeLong(s.link());
            number(o, s.age());
            double[] none = new double[s.xs().length];
            o.writeBoolean(none.length > 1);
            if (none.length > 1) line(o, s.xs(), s.zs(), s.ys(), none);
        });
        doors(out, rests(p));
        number(out, p.squares.size());
        for (SettlementPlan.Square s : p.squares) part(out, o -> {
            o.writeUTF(s.kind());
            for (int v : new int[]{s.x(), s.y(), s.z(), s.area(), s.xs().length}) number(o, v);
            for (int i = 0; i < s.xs().length; i++) {
                number(o, Math.round(s.xs()[i] * 32));
                number(o, Math.round(s.zs()[i] * 32));
            }
        });
        Palette q = p.palette;
        out.writeUTF(q.wood());
        out.writeUTF(q.stone());
        out.writeByte((q.arid() ? 1 : 0) | (q.cold() ? 2 : 0) | (q.wooded() ? 4 : 0));
    }

    /** What travellers and caravans ask of a plan; the houses are only known as ground one cannot walk over. */
    static SettlementPlan plan(byte[] b, SettlementIndex.Settlement s) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(b));
        int version = in.readInt();
        if (version == 0) return new SettlementPlan(s, true, "nothing stands there");
        SettlementPlan p = new SettlementPlan(s, false, null);
        p.entries = version - 1;
        p.name = in.readUTF();
        p.centreX = (int) number(in);
        p.centreZ = (int) number(in);
        p.centreY = (int) number(in);
        p.coreRadius = (int) number(in);
        p.radius = (int) number(in);
        p.placedBuildings = (int) number(in);
        for (long n = number(in); n > 0; n--) {
            DataInputStream o = part(in);
            if (o.readByte() != PLANNED) continue;
            int rank = (int) number(o);
            long link = o.readLong();
            int age = (int) number(o);
            if (!o.readBoolean()) continue;
            double[][] q = line(o, true);
            p.streets.add(new SettlementPlan.Street(rank, q[0], q[1], q[2], link, age));
        }
        p.rests = doors(in);
        for (long n = number(in); n > 0; n--) {
            DataInputStream o = part(in);
            String kind = o.readUTF();
            int x = (int) number(o), y = (int) number(o), z = (int) number(o), area = (int) number(o), k = (int) number(o);
            if (k < 0 || k > 1 << 10) throw new IOException("no square");
            double[] xs = new double[k], zs = new double[k];
            for (int i = 0; i < k; i++) {
                xs[i] = number(o) / 32.0;
                zs[i] = number(o) / 32.0;
            }
            p.squares.add(new SettlementPlan.Square(kind, xs, zs, x, y, z, area, 0, 1, 0, List.of()));
        }
        String wood = in.readUTF(), stone = in.readUTF();
        int is = in.readByte();
        p.palette = new Palette(wood, stone, (is & 1) != 0, (is & 2) != 0, (is & 4) != 0);
        TownMap m = TownMap.of(s.id());
        if (m != null) ground(p, m);
        return p;
    }

    /** What each column is used for, from the map of the settlement. */
    private static void ground(SettlementPlan p, TownMap m) {
        TownMap.Raster g = m.ground();
        p.gx0 = g.x();
        p.gz0 = g.z();
        p.gw = g.w();
        p.gh = g.h();
        p.kind = new byte[g.w() * g.h()];
        byte[] c = g.cells();
        TownMap.Ground[] all = TownMap.Ground.values();
        for (int i = 0; i < c.length; i++) p.kind[i] = switch (all[c[i]]) {
            case NONE, DITCH -> Layout.NONE;   // (ditches are on the maps of castles, never of a settlement)
            case STREET -> Layout.STREET;
            case SQUARE -> Layout.SQUARE;
            case YARD -> Layout.YARD;
            case GARDEN -> Layout.GARDEN;
            case QUAY -> Layout.QUAY;
            case BRIDGE -> Layout.BRIDGE;
            case JETTY -> Layout.JETTY;
            case WALL -> Layout.WALL;
        };
        for (TownMap.Building b : m.buildings())
            for (int z = b.z(); z < b.z() + b.sizeZ(); z++) for (int x = b.x(); x < b.x() + b.sizeX(); x++) if (p.inGrid(x, z) && p.kindAt(x, z) == Layout.YARD) p.kind[(z - p.gz0) * p.gw + x - p.gx0] = Layout.PLOT;
    }
}
