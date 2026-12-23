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
import java.util.Set;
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
 * <p>Kept by {@link SettlementStore}, one small file for {@value #SIDE} by {@value #SIDE} tiles. What is missing or damaged
 * there means that nobody travels at that place, nothing else.
 */
public final class RoadBook {
    /** Counted up when what is written down changes its form; older files are left out then. */
    static final int VERSION = 1;
    private static final int SIDE = 16;
    /** Whose road it is: the planner's. The other numbers are kept free for roads that come from somebody else. */
    private static final byte PLANNED = 0;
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

    /** What the file of one region holds, as bytes: few of them are ever looked at. */
    private static final class Region {
        final Map<Long, byte[]> tiles = new ConcurrentHashMap<>(), places = new ConcurrentHashMap<>();
    }

    private static final ConcurrentHashMap<Long, CompletableFuture<Region>> REGIONS = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final ConcurrentHashMap<Long, Tile> TILES = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final ConcurrentHashMap<Long, SettlementPlan> PLACES = WorldCaches.kept(new ConcurrentHashMap<>());
    private static final ConcurrentHashMap<Long, Object> ASKED = WorldCaches.kept(new ConcurrentHashMap<>());
    /** The settlements first written down since the world was opened: their plans are what stands there. */
    private static final ConcurrentHashMap<Long, Boolean> NEW = WorldCaches.kept(new ConcurrentHashMap<>());
    /** Nothing is written down. */
    private static final Tile NOTHING = new Tile(List.of(), List.of());
    private static final SettlementPlan NOWHERE = new SettlementPlan(null, true, "nothing is written down");
    private static final Set<Long> DAMAGED = ConcurrentHashMap.newKeySet();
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
        for (Map<?, ?> m : List.of(REGIONS, TILES, PLACES, ASKED, NEW)) m.clear();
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
        Tile l = TILES.get(k);
        if (l != null) return l == NOTHING ? made(x, z) : l;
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
        Tile l = h.dir() == null ? NOTHING : read(h, x, z);
        return l == NOTHING ? made(x, z) : l;
    }

    /** The same, and made where nothing is written down. */
    static Tile make(int x, int z) {
        Tile l = known(x, z);
        int T = Terrain.size();
        return l != null ? l : Tile.of(RoadTile.tile(Math.floorDiv(x, T) * T, Math.floorDiv(z, T) * T));
    }

    private static Tile read(Home h, int x, int z) {
        long k = key(x, z);
        Tile l = TILES.get(k);
        if (l != null) return l;
        byte[] b = region(h, x, z).tiles.get(k);
        l = NOTHING;
        int before = RoadNetwork.misses();
        if (b != null) try {
            l = tile(b, x, z);
            if (RoadNetwork.misses() != before) {   // the list of settlements could not be read: later perhaps
                ASKED.remove(k);
                return NOTHING;
            }
        } catch (IOException | RuntimeException e) {
            damaged(k, "roads of the land", x, z, e);
            l = new Tile(List.of(), List.of());
        }
        if (TILES.size() > TILES_AT_ONCE) {
            TILES.clear();
            ASKED.clear();
        }
        return h.put(TILES, k, l);
    }

    private static void damaged(long k, String what, int x, int z, Exception e) {
        if (DAMAGED.add(k)) LoggerFactory.getLogger(RoadBook.class).warn("What is kept of the {} at {}, {} is damaged; nobody travels there: {}", what, x, z, e.toString());
    }

    /**
     * Writes down the roads of a tile that has just been made for world {@code h}, or that there are none, unless something is
     * written there already.
     */
    static void note(Home h, int tx, int tz, RoadTile r) {
        if (h.dir() == null) return;
        later(() -> {
            long k = key(tx, tz);
            Region g = region(h, tx, tz);
            byte[] had = g.tiles.get(k);
            int before = RoadNetwork.misses();
            try {
                // (roads whose settlements are not in the list any more give way to those made now)
                if (had != null && (had[0] == 0 || !tile(had, tx, tz).passes.isEmpty() || RoadNetwork.misses() != before)) return;
                put(g.tiles, k, bytes(Tile.of(r)));
            } catch (IOException e) {
                damaged(k, "roads of the land", tx, tz, e);
                return;
            }
            TILES.remove(k);
            h.put(TILES, k, Tile.of(r));
            keep(h, tx, tz, g);
        });
    }

    // ------------------------------------------------------------------ settlements

    /** A settlement as it stands: its middle, size, streets, squares and what one may walk and drive over; null where that is not known, or not yet. */
    public static SettlementPlan place(SettlementIndex.Settlement s) {
        Home h = Home.now();
        if (s.world() != h.world()) return null;
        SettlementPlan p = SettlementPlanner.peek(s.id());
        if (h.dir() == null || p != null && NEW.containsKey(s.id())) return p;
        SettlementPlan q = PLACES.get(s.id());
        if (q == null) {
            if (first(h, ~s.id())) later(() -> place(h, s));
            return null;
        }
        // (one that has grown since is another one)
        return q == NOWHERE || p != null && !p.rejected && p.entries > q.entries ? p : q;
    }

    private static void place(Home h, SettlementIndex.Settlement s) {
        if (PLACES.containsKey(s.id())) return;
        byte[] b = region(h, s.x(), s.z()).places.get(s.id());
        SettlementPlan p = NOWHERE;
        if (b != null) try {
            p = plan(b, s);
        } catch (IOException | RuntimeException e) {
            damaged(s.id(), "settlement", s.x(), s.z(), e);
        }
        if (PLACES.size() > PLACES_AT_ONCE) {
            PLACES.clear();
            ASKED.clear();
        }
        h.put(PLACES, s.id(), p);
    }

    /** Writes down a settlement that has just been planned for world {@code h}, unless it stands there already as large as that. */
    static void note(Home h, SettlementPlan p) {
        if (h.dir() == null) return;
        later(() -> {
            SettlementIndex.Settlement s = p.settlement;
            Region g = region(h, s.x(), s.z());
            byte[] had = g.places.get(s.id());
            try {
                if (had != null && new DataInputStream(new ByteArrayInputStream(had)).readInt() >= (p.rejected ? 0 : p.entries + 1)) return;
                put(g.places, s.id(), bytes(p));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            h.put(NEW, s.id(), Boolean.TRUE);
            PLACES.remove(s.id());
            ASKED.remove(~s.id());
            keep(h, s.x(), s.z(), g);
        });
    }

    // ------------------------------------------------------------------ files

    private static void put(Map<Long, byte[]> m, long id, byte[] b) {
        if (b.length < 1 << 16) m.put(id, b);   // (ten times what the largest town takes)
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
                    for (int k = 0; k < 2; k++) for (int n = in.readInt(); n > 0; n--) {
                        long id = in.readLong();
                        byte[] b = new byte[in.readUnsignedShort()];
                        in.readFully(b);
                        (k == 0 ? q.tiles : q.places).put(id, b);
                    }
                    return q;
                });
            } finally {
                mine.complete(g == null ? new Region() : g);
            }
        }
        return f.join();
    }

    private static void keep(Home h, int x, int z, Region g) {
        SettlementStore.save('w', part(x), part(z), h, out -> {
            for (Map<Long, byte[]> m : List.of(Map.copyOf(g.tiles), Map.copyOf(g.places))) {
                out.writeInt(m.size());
                for (Map.Entry<Long, byte[]> e : m.entrySet()) {
                    out.writeLong(e.getKey());
                    out.writeShort(e.getValue().length);
                    out.write(e.getValue());
                }
            }
        });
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

    static byte[] bytes(Tile r) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(b);
        number(out, r.passes.size());
        for (RoadTile.Pass p : r.passes) {
            out.writeByte(PLANNED);
            out.writeLong(p.link().key);
            out.writeByte(p.link().cls);
            number(out, p.pl.shiftX());
            out.writeFloat((float) p.arc0);
            out.writeFloat((float) p.arc1);
            Route q = p.line;
            out.writeBoolean(q != null);
            if (q == null) continue;
            double[] mark = new double[q.n];
            for (int i = 0; i < q.n; i++) mark[i] = q.spanAt(i) != null ? -q.halfAt(i) : q.halfAt(i);
            line(out, q.x, q.z, q.y, mark);
        }
        doors(out, r.inns);
        return b.toByteArray();
    }

    static Tile tile(byte[] b, int x, int z) throws IOException {
        int T = Terrain.size(), tx = Math.floorDiv(x, T) * T, tz = Math.floorDiv(z, T) * T;
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(b));
        List<RoadNetwork.PlacedLink> links = RoadNetwork.roughly(tx, tz, tx + T, tz + T, 60);
        List<RoadTile.Pass> l = new ArrayList<>();
        for (long n = number(in); n > 0; n--) {
            byte whose = in.readByte();
            long key = in.readLong();
            in.readByte();
            long shift = number(in);
            double a = in.readFloat(), c = in.readFloat();
            double[][] p = in.readBoolean() ? line(in, false) : null;
            // a road the list knows nothing of any more leads nobody anywhere
            if (whose == PLANNED) for (RoadNetwork.PlacedLink q : links) if (q.l().key == key && q.shiftX() == shift) {
                RoadTile.Pass t = new RoadTile.Pass(q, null, null, a, c);
                if (p != null) t.line = Route.standing(p[0], p[1], p[2], p[3]);
                l.add(t);
                break;
            }
        }
        return new Tile(l, doors(in));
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

    static byte[] bytes(SettlementPlan p) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(b);
        out.writeInt(p.rejected ? 0 : p.entries + 1);
        if (p.rejected) return b.toByteArray();
        out.writeUTF(p.name);
        for (int v : new int[]{p.centreX, p.centreZ, p.centreY, p.coreRadius, p.radius, p.placedBuildings}) number(out, v);
        number(out, p.streets.size());
        for (SettlementPlan.Street s : p.streets) {
            out.writeByte(PLANNED);
            number(out, s.rank());
            out.writeLong(s.link());
            number(out, s.age());
            double[] none = new double[s.xs().length];
            out.writeBoolean(none.length > 1);
            if (none.length > 1) line(out, s.xs(), s.zs(), s.ys(), none);
        }
        doors(out, rests(p));
        Palette q = p.palette;
        out.writeUTF(q.wood());
        out.writeUTF(q.stone());
        out.writeByte((q.arid() ? 1 : 0) | (q.cold() ? 2 : 0) | (q.wooded() ? 4 : 0));
        return b.toByteArray();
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
            in.readByte();
            int rank = (int) number(in);
            long link = in.readLong();
            int age = (int) number(in);
            if (!in.readBoolean()) continue;
            double[][] q = line(in, true);
            p.streets.add(new SettlementPlan.Street(rank, q[0], q[1], q[2], link, age));
        }
        p.rests = doors(in);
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
            case NONE -> Layout.NONE;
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
        squares(p);
    }

    /** The squares: pieces of ground of that kind that hang together, each as the rectangle round it, at the height of the street next to it. */
    private static void squares(SettlementPlan p) {
        BitSet had = new BitSet();
        for (int i = 0; i < p.kind.length; i++) {
            if (p.kind[i] != Layout.SQUARE || had.get(i)) continue;
            int ax = p.gw, az = p.gh, bx = 0, bz = 0, area = 0;
            ArrayDeque<Integer> todo = new ArrayDeque<>(List.of(i));
            had.set(i);
            while (!todo.isEmpty()) {
                int c = todo.pop(), x = c % p.gw, z = c / p.gw;
                area++;
                ax = Math.min(ax, x);
                az = Math.min(az, z);
                bx = Math.max(bx, x);
                bz = Math.max(bz, z);
                for (int k = 0; k < 4; k++) {
                    int u = x + (k == 0 ? 1 : k == 1 ? -1 : 0), v = z + (k == 2 ? 1 : k == 3 ? -1 : 0), d = v * p.gw + u;
                    if (u < 0 || v < 0 || u >= p.gw || v >= p.gh || p.kind[d] != Layout.SQUARE || had.get(d)) continue;
                    had.set(d);
                    todo.push(d);
                }
            }
            double x0 = p.gx0 + ax, z0 = p.gz0 + az, x1 = p.gx0 + bx + 1, z1 = p.gz0 + bz + 1, mx = (x0 + x1) / 2, mz = (z0 + z1) / 2, near = Double.MAX_VALUE, y = p.centreY;
            for (SettlementPlan.Street s : p.streets) for (int j = 0; j < s.xs().length; j++) {
                double d = Math.hypot(s.xs()[j] - mx, s.zs()[j] - mz);
                if (d >= near) continue;
                near = d;
                y = s.ys()[j];
            }
            p.squares.add(new SettlementPlan.Square("", new double[]{x0, x1, x1, x0}, new double[]{z0, z0, z1, z1}, (int) Math.floor(mx), (int) Math.round(y), (int) Math.floor(mz), area, 0, 1, 0, List.of()));
        }
    }
}
