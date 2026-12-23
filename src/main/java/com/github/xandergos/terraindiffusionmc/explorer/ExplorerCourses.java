package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.hydro.FinishedRivers;
import com.github.xandergos.terraindiffusionmc.hydro.FinishedRivers.Course;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * The rivers of the land that has been made, as they lie on its finished ground ({@link FinishedRivers}), kept for the maps.
 * The drainage network ({@link ExplorerRivers}) knows a river's place to a cell of some 8 km and nothing of what the ground
 * does to it; where a cell is finished, the maps draw what is kept here instead.
 *
 * <p>The terrain tells of every cell as it finishes it ({@link #take}), and never again: ground that stands is not made a
 * second time. So a record is kept with the world itself, in a folder of its own beside the players' names and waypoints, not
 * with the explorer's tiles, which are thrown away and made again. A thread of its own writes it, also while no map is open.
 * A record goes to the world the terrain was opened for ({@link #open}); what is finished after the world is closed goes
 * nowhere, and with no world open there is only what the terrain still knows of.
 */
public final class ExplorerCourses {
    private ExplorerCourses() {}

    private static final Logger LOG = LoggerFactory.getLogger(ExplorerCourses.class);
    /** Cells per side of the blocks they are kept (a file each) and sent in: those of {@link ExplorerRivers}. */
    static final int B = 32;
    /** Places in a record per cell side. */
    static final int SIDE = com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.CELL * FinishedRivers.PARTS;
    /** Bytes of records held in memory; a cell with rivers takes one or two thousand. */
    private static final int MOST_BYTES = 6 << 20;
    /** Cells told of before the world is known (the search for its spawn), at most. */
    private static final int MOST_EARLY = 2048;

    // =========================================================================
    // What the terrain tells
    // =========================================================================

    /** The world whose terrain is being made: {@link WorldCaches#number} and {@link ExplorerTiles#worldKey} when it was opened, and its folder. */
    private record World(int number, String key, Path dir) {
    }

    private record Early(int number, FinishedRivers rivers) {
    }

    private static final List<Early> EARLY = new ArrayList<>();
    private static volatile World world;
    /** The folder of the world that opens or is open. */
    private static Path folder;
    private static boolean opening;

    private static final ThreadPoolExecutor KEEPING = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
        Thread t = new Thread(r, "terrain-explorer-courses");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    static {
        KEEPING.allowCoreThreadTimeOut(true);
    }

    /** Asks the terrain to tell of every cell it finishes. Once, when the game starts. */
    public static void register() {
        FinishedRivers.listen(ExplorerCourses::take);
    }

    /** A world is about to be opened: what is finished from here on may be its own. {@code dir}: the folder in it for them. */
    public static void opening(Path dir) {
        synchronized (EARLY) {
            EARLY.clear();
            world = null;
            folder = dir;
            opening = true;
        }
    }

    /** The world's settings are read and its terrain is ready for it (server thread). */
    public static void open() {
        World w = new World(WorldCaches.number(), ExplorerTiles.worldKey(), folder);
        try {
            if (folder != null) Files.createDirectories(folder);
        } catch (IOException e) {
            LOG.warn("The rivers on the finished ground cannot be kept with this world: {}", e.toString());
        }
        synchronized (EARLY) {
            world = w;
            opening = false;
            for (Early e : EARLY) if (e.number == w.number) keep(w, e.rivers);
            EARLY.clear();
        }
        synchronized (LOCK) {   // a map may have asked before the folder was known
            kept(w.key, w.dir);
        }
    }

    /** The world is closed (server thread): what it finished so far is written before its files are let go of. */
    public static void close() {
        synchronized (EARLY) {
            world = null;
            folder = null;
            opening = false;
            EARLY.clear();
        }
        try {
            settle();
        } catch (Exception e) {
            LOG.warn("The rivers of the cells finished last may not be kept: {}", e.toString());
        }
        forget();
    }

    /** On the terrain's thread. */
    static void take(FinishedRivers f) {
        int number = WorldCaches.number();
        synchronized (EARLY) {
            if (world != null) {
                // the terrain was made anew for this world (an option of the file has changed): its maps have a new key
                if (world.number != number) world = new World(number, ExplorerTiles.worldKey(), world.dir);
                keep(world, f);
            } else if (opening && EARLY.size() < MOST_EARLY) EARLY.add(new Early(number, f));
        }
    }

    private static void keep(World w, FinishedRivers f) {
        KEEPING.execute(() -> {
            try {
                keep(w.key, w.dir, f.ci(), f.cj(), bytes(f));
                // one after the other while the ground is made; many at once, as when a map is moved, together
                if (KEEPING.getQueue().isEmpty() || System.nanoTime() - written > 2_000_000_000L) write();
            } catch (RuntimeException e) {
                LOG.warn("The rivers of a finished cell are not kept for the maps: {}", e.toString());
            }
        });
    }

    /** Makes a record known to the pages that show its place; {@link #write} writes it. The same record again changes nothing. */
    static void keep(String key, Path dir, int ci, int cj, byte[] data) {
        synchronized (LOCK) {
            Kept k = kept(key, dir);
            Part p = k.part(Math.floorDiv(ci, B), Math.floorDiv(cj, B));
            if (k.put(p, ci, cj, data)) p.toWrite = true;
            k.letGo(p);
        }
    }

    private static volatile long written;

    /** Writes the blocks that have changed. */
    static void write() {
        written = System.nanoTime();
        synchronized (LOCK) {
            if (kept != null) kept.write();
        }
    }

    /** Waits until everything told so far is written. */
    static void settle() throws Exception {
        KEEPING.submit(ExplorerCourses::write).get(10, TimeUnit.SECONDS);
    }

    // =========================================================================
    // What is known
    // =========================================================================

    /** The rivers of one finished cell. */
    static final class Cell {
        final int ci, cj;
        private final Part part;
        /** Its record ({@link ExplorerCourses#bytes}), under {@link #LOCK}; null: read again from the disk when it is wanted. */
        private byte[] data;
        /** When it became known here, counted in cells ({@link #rev}). */
        private final int rev;

        private Cell(Part part, int ci, int cj, byte[] data, int rev) {
            this.part = part;
            this.ci = ci;
            this.cj = cj;
            this.data = data;
            this.rev = rev;
        }

        private byte[] data() {
            synchronized (LOCK) {
                if (data == null) {
                    part.read();
                    part.in.letGo(part);
                }
                Cell now = part.cells.get(slot(ci, cj));   // (finished anew in the meantime)
                return data != null || now == null ? data : now.data;
            }
        }

        List<Course> courses() {
            byte[] d = data();
            return d == null ? List.of() : ExplorerCourses.courses(ci, cj, d);
        }
    }

    /** A cell's place in its block. */
    private static int slot(int ci, int cj) {
        return Math.floorMod(ci, B) * B + Math.floorMod(cj, B);
    }

    /** {@value #B} x {@value #B} cells, those that are finished; under {@link #LOCK}. */
    private static final class Part {
        final Kept in;
        final int a, b;
        final Map<Integer, Cell> cells = new HashMap<>();
        int rev, bytes;
        boolean toWrite;

        Part(Kept in, int a, int b) {
            this.in = in;
            this.a = a;
            this.b = b;
        }

        Path file() {
            return in.dir.resolve(a + "_" + b + ".bin");
        }

        /** Its records from the disk: new ones are added, those let go of are held again. */
        void read() {
            if (in.dir == null || !Files.isRegularFile(file())) return;
            try (DataInputStream d = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(Files.readAllBytes(file()))))) {
                if (d.readInt() != FILE) return;
                byte[][] all = new byte[B * B][];
                for (int n = d.readInt(); n > 0; n--) {
                    int at = d.readUnsignedShort();
                    all[at] = d.readNBytes(d.readInt());
                }
                if (d.read() != -1) return;   // to the end, where the file's checksum is
                for (int at = 0; at < all.length; at++) {
                    if (!whole(all[at])) continue;
                    Cell had = cells.get(at);
                    if (had == null) in.put(this, a * B + at / B, b * B + at % B, all[at]);
                    else if (had.data == null) {
                        had.data = all[at];
                        bytes += all[at].length;
                        in.bytes += all[at].length;
                    }
                }
            } catch (IOException | RuntimeException e) {   // damaged: its cells have rough lines again
                LOG.warn("{} cannot be read, the maps lack the rivers on the ground there: {}", file(), e.toString());
            }
        }

        void write() {
            if (!toWrite || in.dir == null || !Files.isDirectory(in.dir)) return;
            if (cells.values().stream().anyMatch(c -> c.data == null)) {
                read();
                cells.values().removeIf(c -> c.data == null);   // (the file has come to harm)
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            Deflater fast = new Deflater(Deflater.BEST_SPEED);
            try (DataOutputStream d = new DataOutputStream(new DeflaterOutputStream(bytes, fast, 1 << 13))) {
                d.writeInt(FILE);
                d.writeInt(cells.size());
                for (Cell c : cells.values()) {
                    d.writeShort(slot(c.ci, c.cj));
                    d.writeInt(c.data.length);
                    d.write(c.data);
                }
                d.close();
                ExplorerFiles.write(file(), bytes.toByteArray());
                toWrite = false;
            } catch (IOException e) {
                if (!in.said) LOG.warn("The rivers on the finished ground cannot be written: {}", e.toString());
                in.said = true;
            } finally {
                fast.end();
            }
        }
    }

    /** What a file begins with. */
    private static final int FILE = 0x54445201;

    /** Which cells of one world are finished, and the records of those asked for last; under {@link #LOCK}. */
    private static final class Kept {
        final String key;
        /** Where they are kept; null: nowhere, no world is open. */
        final Path dir;
        final Map<Long, Part> parts = new LinkedHashMap<>(16, 0.75f, true);   // the one not asked for the longest first
        int bytes;
        boolean said;

        Kept(String key, Path dir) {
            this.key = key;
            this.dir = dir;
        }

        /** Adds a record to what is held; whether that is something new. */
        boolean put(Part p, int ci, int cj, byte[] data) {
            int at = slot(ci, cj);
            Cell had = p.cells.get(at);
            if (had != null && had.data == null) p.read();
            if (had != null && Arrays.equals(had.data, data)) return false;
            p.rev = ++rev;
            p.cells.put(at, new Cell(p, ci, cj, data, p.rev));
            int more = data.length - (had == null || had.data == null ? 0 : had.data.length);
            p.bytes += more;
            bytes += more;
            return true;
        }

        /** When there are too many: lets go of the records of other blocks that can be read again, those not asked for the longest first, down to half of what may be held. */
        void letGo(Part but) {
            if (bytes <= MOST_BYTES || dir == null) return;
            for (Part o : parts.values()) {
                if (bytes <= MOST_BYTES / 2) return;
                if (o == but || o.bytes == 0) continue;
                o.write();
                if (o.toWrite) continue;
                for (Cell c : o.cells.values()) c.data = null;
                bytes -= o.bytes;
                o.bytes = 0;
            }
        }

        void write() {
            for (Part p : parts.values()) p.write();
        }

        /** The finished cells of block (a, b), read from the disk the first time. */
        Part part(int a, int b) {
            long k = ExplorerRivers.key(a, b);
            Part p = parts.get(k);
            if (p != null) return p;
            parts.put(k, p = new Part(this, a, b));
            p.read();
            // those the terrain still knows of, should there be no room to keep them
            int number = WorldCaches.number();
            if (key.equals(ExplorerTiles.worldKey())) {
                List<FinishedRivers> known = new ArrayList<>();
                for (int i = 0; i < B * B; i++) {
                    if (p.cells.containsKey(i)) continue;
                    FinishedRivers f = LocalTerrainProvider.finishedRivers(a * B + i / B, b * B + i % B);
                    if (f != null) known.add(f);
                }
                if (WorldCaches.open(number)) for (FinishedRivers f : known) p.toWrite |= put(p, f.ci(), f.cj(), bytes(f));
            }
            letGo(p);
            return p;
        }
    }

    private static final Object LOCK = new Object();
    private static Kept kept;
    /** Cells made known so far. */
    private static volatile int rev;
    /** Tells a page that what it has came from another run of the game or another world: {@link #rev} means nothing to it then. */
    private static int stamp = stamp();

    private static int stamp() {
        int s = (int) (System.nanoTime() * 0x9E3779B97F4A7C15L >>> 33);
        return s == 0 ? 1 : s;
    }

    /** Grows with every cell that becomes known here. */
    static int rev() {
        return rev;
    }

    /** Lets go of what is held in memory; the files stay. */
    static void forget() {
        synchronized (LOCK) {
            if (kept != null) kept.write();
            kept = null;
        }
    }

    /** {@code dir}: where they are kept, null if that is not known here. */
    private static Kept kept(String key, Path dir) {
        if (kept == null || !kept.key.equals(key) || dir != null && !dir.equals(kept.dir)) {
            if (kept != null) kept.write();
            World w = world;
            kept = new Kept(key, dir != null ? dir : w != null && w.key.equals(key) ? w.dir : null);
            stamp = stamp();
        }
        return kept;
    }

    /** The rivers of cell (ci, cj) of a world (cj as {@link ExplorerRivers.Atlas#wrap} gives it) where it is finished, else null. */
    static Cell cell(String key, int ci, int cj) {
        return cell(key, null, ci, cj);
    }

    static Cell cell(String key, Path dir, int ci, int cj) {
        synchronized (LOCK) {
            return kept(key, dir).part(Math.floorDiv(ci, B), Math.floorDiv(cj, B)).cells.get(slot(ci, cj));
        }
    }

    /** Blocks a page may ask for at a time; the answer ends after the one that makes it this long (bytes). */
    static final int MOST_ASKED = 64, LONG = 4 << 20;

    /**
     * For a page: the finished cells of blocks {a, b, rev}, those that became known after rev, packed little-endian: int32
     * stamp, int32 blocks; per block int32 a, b, rev, n and n times uint16 cell, int32 length, record ({@link #bytes}).
     * A page with another stamp gets them all and forgets what it had. Fewer blocks than asked for: the page asks for the
     * others again.
     */
    static byte[] answer(String key, List<int[]> of, int had) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int now = 0, blocks = 0;
        for (int[] q : of) {
            List<Cell> l = new ArrayList<>();
            int upTo;
            synchronized (LOCK) {   // block by block: reading one from the disk takes a moment
                Kept k = kept(key, null);
                if (blocks > 0 && now != stamp) break;
                now = stamp;
                Part p = k.part(q[0], q[1]);
                upTo = p.rev;
                for (Cell c : p.cells.values()) if (now != had || c.rev > q[2]) l.add(c);
            }
            int n = 0;
            ByteArrayOutputStream cells = new ByteArrayOutputStream();
            for (Cell c : l) {
                byte[] d = c.data();
                if (d == null) continue;
                cells.writeBytes(ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN).putShort((short) slot(c.ci, c.cj)).putInt(d.length).array());
                cells.writeBytes(d);
                n++;
            }
            out.writeBytes(ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(q[0]).putInt(q[1]).putInt(upTo).putInt(n).array());
            out.writeBytes(cells.toByteArray());
            blocks++;
            if (out.size() >= LONG) break;
        }
        return ByteBuffer.allocate(8 + out.size()).order(ByteOrder.LITTLE_ENDIAN).putInt(now).putInt(blocks).put(out.toByteArray()).array();
    }

    // =========================================================================
    // A record as bytes: on the disk and to the page
    // =========================================================================

    /**
     * A record, little-endian: byte form, byte 0, uint16 courses, uint16 missing; per course byte start, byte end,
     * int16 startWith, int16 endWith, uint16 n and n times int16 row, int16 column, float32 m3/s, float32 width (m); per
     * missing river byte rows and byte columns from this cell to the one it leaves, byte side, byte instead, float32 m3/s.
     */
    static byte[] bytes(FinishedRivers f) {
        int size = 6 + 8 * f.missing().size();
        for (Course c : f.courses()) size += 8 + 12 * c.row().length;
        ByteBuffer o = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        o.put((byte) f.form()).put((byte) 0).putShort((short) f.courses().size()).putShort((short) f.missing().size());
        for (Course c : f.courses()) {
            int n = c.row().length;
            o.put((byte) c.start()).put((byte) c.end()).putShort((short) c.startWith()).putShort((short) c.endWith()).putShort((short) n);
            for (int i = 0; i < n; i++) o.putShort(place(c.row()[i])).putShort(place(c.col()[i])).putFloat(c.discharge()[i]).putFloat(c.width()[i]);
        }
        for (FinishedRivers.Missing m : f.missing()) {
            int dj = m.cj() - f.cj();
            if (Math.abs(dj) > 1) dj = dj > 0 ? -1 : 1;   // (over the planet's seam)
            o.put((byte) (m.ci() - f.ci())).put((byte) dj).put((byte) m.side()).put((byte) m.instead()).putFloat(m.discharge());
        }
        return o.array();
    }

    private static short place(int v) {
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, v));
    }

    /** Whether these bytes are a whole record of the kind made now. */
    private static boolean whole(byte[] d) {
        if (d == null || d.length < 6 || d[0] != FinishedRivers.FORM || d[1] != 0) return false;
        ByteBuffer in = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
        int n = in.getShort(2) & 0xffff, missing = in.getShort(4) & 0xffff;
        long at = 6;
        for (int i = 0; i < n; i++) {
            if (at + 8 > d.length) return false;
            at += 8 + 12L * (in.getShort((int) at + 6) & 0xffff);
        }
        return at + 8L * missing == d.length;
    }

    private static final int[] SIDE_DI = {-1, 1, 0, 0}, SIDE_DJ = {0, 0, -1, 1};

    private static List<Course> courses(int ci, int cj, byte[] data) {
        ByteBuffer in = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        try {
            in.position(2);
            int courses = in.getShort() & 0xffff;
            in.getShort();
            List<Course> out = new ArrayList<>(courses);
            for (int k = 0; k < courses; k++) {
                int start = in.get(), end = in.get(), startWith = in.getShort(), endWith = in.getShort(), n = in.getShort() & 0xffff;
                int[] row = new int[n], col = new int[n];
                float[] q = new float[n], w = new float[n];
                for (int i = 0; i < n; i++) {
                    row[i] = in.getShort();
                    col[i] = in.getShort();
                    q[i] = in.getFloat();
                    w[i] = in.getFloat();
                }
                out.add(new Course(start < 4 ? ci + SIDE_DI[start] : ci, start < 4 ? cj + SIDE_DJ[start] : cj, start, startWith, end, endWith, row, col, q, w));
            }
            return out;
        } catch (BufferUnderflowException e) {
            return List.of();
        }
    }

    // =========================================================================
    // A river through a finished cell
    // =========================================================================

    /** The side of a cell its water leaves by in a direction of the network ({@link ExplorerRivers#FLOW}); -1 none. */
    static int side(int dir) {
        return dir == 1 ? FinishedRivers.NORTH : dir == 6 ? FinishedRivers.SOUTH : dir == 3 ? FinishedRivers.WEST : dir == 4 ? FinishedRivers.EAST : -1;
    }

    /** The same side as the cell beyond it counts it. */
    static int across(int side) {
        return side < 0 ? -1 : side ^ 1;
    }

    /** Where the largest river that comes in ({@code out}: goes out) over a side does so: its course and point, null where none does. */
    static int[] crossing(List<Course> l, int side, boolean out) {
        int[] at = null;
        float most = -1f;
        for (int k = 0; k < l.size(); k++) {
            Course c = l.get(k);
            int n = c.row().length, i = out ? n - 1 : 0;
            if (n == 0 || (out ? c.end() : c.start()) != side || c.discharge()[i] <= most) continue;
            most = c.discharge()[i];
            at = new int[]{k, i};
        }
        return at;
    }

    /**
     * The way of a river of the network through a finished cell, from the side it comes in by (-1: it rises here) to its end
     * there, on along the rivers it joins and out of the lakes it runs into: {row, column, width} with rows and columns from
     * the cell's corner in cells. Null: the river is not there. Without {@code on} it ends where it joins another or a lake.
     */
    static List<double[]> way(List<Course> l, int in, int out, boolean on) {
        int[] at = in < 0 ? null : crossing(l, in, false);
        if (at == null && out >= 0) {   // it rises on the way: from the start of what leaves
            at = crossing(l, out, true);
            if (at != null) at[1] = 0;
        }
        if (at == null) return null;
        List<double[]> pts = new ArrayList<>();
        boolean[] been = new boolean[l.size()];
        int k = at[0], from = at[1];
        while (k >= 0 && k < l.size() && !been[k]) {
            been[k] = true;
            Course c = l.get(k);
            int last = c.row().length - 1;
            for (int i = from; i <= last; i++) pts.add(new double[]{c.row()[i] / (double) SIDE, c.col()[i] / (double) SIDE, c.width()[i]});
            int next = -1;
            from = 0;
            if (!on) break;
            if (c.end() == FinishedRivers.COURSE && c.endWith() >= 0 && c.endWith() < l.size()) {
                Course o = l.get(next = c.endWith());
                double best = Double.MAX_VALUE;
                for (int i = 0; i < o.row().length; i++) {
                    double d = Math.hypot(o.row()[i] - c.row()[last], o.col()[i] - c.col()[last]);
                    if (d < best) {
                        best = d;
                        from = i;
                    }
                }
            } else if (c.end() == FinishedRivers.LAKE && out >= 0) {
                float most = 0.5f * c.discharge()[last];   // (a brook that leaves the same lake is not it)
                for (int o = 0; o < l.size(); o++) {
                    Course u = l.get(o);
                    if (been[o] || u.row().length == 0 || u.start() != FinishedRivers.LAKE || u.discharge()[0] <= most) continue;
                    most = u.discharge()[0];
                    next = o;
                }
            }
            k = next;
        }
        return pts;
    }
}
