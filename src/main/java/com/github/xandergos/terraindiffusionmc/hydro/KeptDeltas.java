package com.github.xandergos.terraindiffusionmc.hydro;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32C;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * What was found at the river mouths of a world, kept in its folder as {@code terrain-diffusion/deltas/<row>_<column>.bin}, a file for
 * each cell in which a large river ends: that river, and the delta grown from it. The cells that might have had one and have none stand
 * together in {@code none.bin}, for there are as many of them again. All this takes seconds to work out, comes out the same every time,
 * and was worked out again whenever the world was opened. Nobody needs the files: without one, or with one that does not fit or is
 * damaged, the mouth is worked out anew.
 *
 * <p>They are written on the terrain's own thread, never on the server's. A file is whole on the disk before it takes its name, so a game
 * that ends in the middle leaves the older file or none.
 *
 * <p>Whether a file fits says its key: a check number over the code of the classes that made it ({@link #CODE}) and over what the caller
 * gives: the build of the mod, for the ground under the delta takes nearly all of its code, the world's settings, and the drainage network
 * about the mouth, which changes with the seed and the terrain model.
 *
 * <p>A world's folder may come from a stranger. So the numbers are read one by one, not as Java objects, and only as many and as large
 * ones as a delta can have.
 */
public final class KeptDeltas {
    private static final Logger LOG = LoggerFactory.getLogger(KeptDeltas.class);
    /** The first bytes of a file, with its form in the last one. */
    private static final int MAGIC = 0x54444401;
    /** Most cells to a side, vertices of a course, arms, and bytes of a file. */
    private static final int MOST_CELLS = 256, MOST_POINTS = 1 << 16, MOST_ARMS = 512, MOST_BYTES = 8 << 20;
    /** Furthest (native pixels) a position may lie from where it is counted from. */
    private static final float MOST_FAR = 1 << 26;

    /** The classes that find a mouth, lay its river and grow its delta (the check compares them with those there are). */
    static final List<String> CODE = List.of(
            "hydro.DeltaGrowth", "hydro.DeltaGrowth$Arm", "hydro.DeltaGrowth$Shore", "hydro.DeltaGrowth$Site", "hydro.HydroNetwork",
            "hydro.HydroNetwork$1", "hydro.HydroNetwork$2", "hydro.HydroNetwork$Block", "hydro.HydroNetwork$Cell", "hydro.HydroNetwork$CoarseSource",
            "hydro.HydroNetwork$Flow", "hydro.HydroNetwork$Region", "hydro.KeptDeltas", "hydro.KeptDeltas$Mouth", "hydro.KeptDeltas$None",
            "hydro.KeptDeltas$Nones", "hydro.KeptDeltas$Place",
            "hydro.RiverDelta", "hydro.RiverRouter", "hydro.RiverRouter$1", "hydro.RiverRouter$2", "hydro.RiverRouter$3", "hydro.RiverRouter$4",
            "hydro.RiverRouter$5", "hydro.RiverRouter$6", "hydro.RiverRouter$7", "hydro.RiverRouter$Branch", "hydro.RiverRouter$CellRivers",
            "hydro.RiverRouter$Crossing", "hydro.RiverRouter$Deltas", "hydro.RiverRouter$DrainBase", "hydro.RiverRouter$ExitInfo",
            "hydro.RiverRouter$Fine", "hydro.RiverRouter$FineGround", "hydro.RiverRouter$Grid", "hydro.RiverRouter$Lake",
            "hydro.RiverRouter$Lowfreq", "hydro.RiverRouter$Oxbow", "hydro.RiverRouter$Reach", "hydro.RiverRouter$Step",
            "hydro.RiverRouter$StreamTable", "hydro.RiverRouter$Tree", "hydro.RiverRouter$Tree$Emit", "hydro.RiverRouter$Tree$Poly",
            "hydro.RiverRouter$Water", "hydro.RiverRouter$WaterCut", "pipeline.RiverDeltas", "pipeline.RiverDeltas$1", "pipeline.RiverDeltas$2",
            "pipeline.RiverDeltas$3", "pipeline.RiverDeltas$4", "pipeline.RiverDeltas$Beside", "pipeline.RiverDeltas$Mouth",
            "pipeline.RiverDeltas$Plan", "pipeline.RiverDeltas$Source");

    private KeptDeltas() {
    }

    /** The world that is open: its folder for the deltas, and its seed (the explorer may show another world's land; that is not kept). */
    private record Place(Path dir, long seed, Nones nones) {
    }

    /** That no large river ends in a cell: whether it was looked for as one that keeps the form it had, and the key. */
    private record None(boolean old, byte[] key) {
    }

    /** The cells without a mouth, in one file: a line of bytes for each, the later one counts. Read at the first question. */
    private static final class Nones {
        static final String FILE = "none.bin", FRESH = "none.bin.tmp";
        /** Bytes of a line (row, column, older form, key, check number), and most lines in the file. */
        static final int LINE = 4 + 4 + 1 + 32 + 4, MOST = 1 << 15;
        private Map<Long, None> of;
        /** Lines in the file, and whether each of them can be read (else it is written anew). */
        private int lines;
        private boolean clean = true;

        private void load(Path dir) {
            if (of != null) return;
            of = new LinkedHashMap<>();
            try {
                Path f = dir.resolve(FILE);
                if (!Files.isRegularFile(f)) return;
                long size = Files.size(f);
                byte[] all = size > (long) LINE * MOST * 2 ? new byte[1] : Files.readAllBytes(f);
                clean = all.length % LINE == 0;
                lines = all.length / LINE;
                for (int k = 0; k < lines; k++) {
                    ByteBuffer b = ByteBuffer.wrap(all, k * LINE, LINE);
                    int ci = b.getInt(), cj = b.getInt();
                    boolean old = b.get() != 0;
                    byte[] key = new byte[32];
                    b.get(key);
                    if (b.getInt() == sum(all, k * LINE)) of.put(place(ci, cj), new None(old, key));
                    else clean = false;
                }
            } catch (IOException | RuntimeException e) {
                LOG.warn("Terrain Diffusion: {} cannot be read and is begun anew ({})", dir.resolve(FILE), e.toString());
                clean = false;
            }
        }

        synchronized None get(Path dir, int ci, int cj) {
            load(dir);
            return of.get(place(ci, cj));
        }

        synchronized void put(Path dir, int ci, int cj, None none) throws IOException {
            load(dir);
            if (of.size() >= MOST) {
                of.clear();   // (more than a world has: begun anew)
                clean = false;
            }
            of.put(place(ci, cj), none);
            if (clean && lines > 0 && lines < 2 * of.size() + 64) {
                Files.write(dir.resolve(FILE), line(ci, cj, none), StandardOpenOption.APPEND);
                lines++;
                return;
            }
            clean = false;
            ByteArrayOutputStream all = new ByteArrayOutputStream(LINE * of.size());
            for (Map.Entry<Long, None> e : of.entrySet()) all.write(line((int) (e.getKey() >> 32), (int) (long) e.getKey(), e.getValue()));
            KeptDeltas.put(dir.resolve(FILE), dir.resolve(FRESH), all.toByteArray());
            lines = of.size();
            clean = true;
        }

        private static byte[] line(int ci, int cj, None none) {
            byte[] b = new byte[LINE];
            ByteBuffer.wrap(b).putInt(ci).putInt(cj).put((byte) (none.old ? 1 : 0)).put(none.key, 0, 32).putInt(0);
            ByteBuffer.wrap(b).putInt(LINE - 4, sum(b, 0));
            return b;
        }

        private static int sum(byte[] b, int at) {
            CRC32C c = new CRC32C();
            c.update(b, at, LINE - 4);
            return (int) c.getValue();
        }

        private static long place(int ci, int cj) {
            return ((long) ci << 32) ^ (cj & 0xffffffffL);
        }
    }

    private static volatile Place place;

    /** What is known of one cell's mouth. */
    public static final class Mouth {
        /** The river that ends in the cell, or null when none does; its water (m^3/s), its sand (m^3/s) and its delta's reach (m). */
        public RiverRouter.Reach river;
        public float q, sand, radius;
        /** Whether it was looked for as one that keeps the form it had. */
        public boolean old;
        /** Whether a delta was asked for; what was grown, or null when it has none. Where it lies: the grid's corner, counted as the river's places, the river's vertex at its head, its reach (m). */
        public boolean asked;
        public DeltaGrowth growth;
        public int li, lj, head;
        public float reach;
    }

    /** A world is opened, before its land is made: {@code kept} is the mod's folder in the world's. */
    public static void open(Path kept, long seed) {
        place = new Place(kept.resolve("deltas"), seed, new Nones());
    }

    public static void close() {
        place = null;
    }

    /** Whether the land of this seed is kept with the open world. */
    public static boolean on(long seed) {
        Place p = place;
        return p != null && p.seed == seed;
    }

    private static volatile byte[] code;

    /** A check number over the code of {@link #CODE}, or null when it cannot be read. */
    private static byte[] code() {
        byte[] c = code;
        if (c == null) {
            try {
                MessageDigest d = MessageDigest.getInstance("SHA-256");
                for (String name : CODE) d.update(classCode(name));
                code = c = d.digest();
            } catch (IOException | NoSuchAlgorithmException e) {
                LOG.warn("Terrain Diffusion: river mouths are not kept with the world ({})", e.toString());
                code = c = new byte[0];
            }
        }
        return c.length == 0 ? null : c;
    }

    static byte[] classCode(String name) throws IOException {
        try (InputStream in = KeptDeltas.class.getResourceAsStream("/com/github/xandergos/terraindiffusionmc/" + name.replace('.', '/') + ".class")) {
            if (in == null) throw new FileNotFoundException("code of " + name);
            return in.readAllBytes();
        }
    }

    /** The check number of what a mouth is made from (null: not known, so it is not kept). */
    public static byte[] key(String from, float... numbers) {
        byte[] code = code();
        return code == null ? null : key(code, from, numbers);
    }

    static byte[] key(byte[] code, String from, float... numbers) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            d.update(code);
            d.update(from.getBytes(StandardCharsets.UTF_8));
            // (not to the last bit: the same network has to give the same number)
            for (float v : numbers) d.update((" " + Math.round(v * 16.0)).getBytes(StandardCharsets.UTF_8));
            return d.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Path file(Place p, int ci, int cj) {
        return p.dir.resolve(ci + "_" + cj + ".bin");
    }

    /** What is kept of the mouth of cell (ci, cj) under this key, or null. */
    public static Mouth read(long seed, int ci, int cj, byte[] key) {
        Place p = place;
        if (p == null || p.seed != seed || key == null) return null;
        None none = p.nones.get(p.dir, ci, cj);
        if (none != null && Arrays.equals(none.key, key)) {
            Mouth m = new Mouth();
            m.old = none.old;
            return m;
        }
        try {
            Path f = file(p, ci, cj);
            if (Files.size(f) > MOST_BYTES) throw new IOException("too large");
            return read(Files.readAllBytes(f), key);
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException | RuntimeException e) {
            LOG.warn("Terrain Diffusion: what is kept of the river mouth {}, {} cannot be read and is worked out anew ({})", ci, cj, e.toString());
            return null;
        }
    }

    /** Keeps a mouth. (On the terrain's own thread, some milliseconds.) */
    public static void write(long seed, int ci, int cj, byte[] key, Mouth m) {
        Place p = place;
        if (p == null || p.seed != seed || key == null) return;
        Path f = file(p, ci, cj);
        try {
            // (the world's own folder must be there: one that was deleted meanwhile is not made again)
            Path world = p.dir.getParent().getParent();
            if (!Files.isDirectory(world)) throw new NoSuchFileException(world.toString());
            Files.createDirectories(p.dir);
            if (m.river == null) {
                p.nones.put(p.dir, ci, cj, new None(m.old, key));
                Files.deleteIfExists(f);   // (made by an older build)
            } else {
                put(f, f.resolveSibling(f.getFileName() + ".tmp"), bytes(m, key));
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("Terrain Diffusion: the river mouth {}, {} cannot be kept with the world ({})", ci, cj, e.toString());
        }
    }

    /** Puts a file in its place when it is whole on the disk: a game that ends in the middle leaves what was there. */
    private static void put(Path f, Path fresh, byte[] all) throws IOException {
        try {
            try (FileOutputStream o = new FileOutputStream(fresh.toFile())) {
                o.write(all);
                o.getFD().sync();
            }
            Files.move(fresh, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException e) {
            try {
                Files.deleteIfExists(fresh);
            } catch (IOException | RuntimeException ignored) {   // (the next one takes its name)
            }
            throw e;
        }
    }

    // ------------------------------------------------------------------ the file

    static byte[] bytes(Mouth m, byte[] key) throws IOException {
        ByteArrayOutputStream packed = new ByteArrayOutputStream(1 << 16);
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try (DataOutputStream o = new DataOutputStream(new DeflaterOutputStream(packed, deflater, 1 << 14))) {
            o.writeBoolean(m.old);
            o.writeBoolean(m.river != null);
            if (m.river != null) {
                o.writeFloat(m.q);
                o.writeFloat(m.sand);
                o.writeFloat(m.radius);
                write(o, m.river);
                o.writeBoolean(m.asked);
                o.writeBoolean(m.growth != null);
                if (m.growth != null) {
                    o.writeInt(m.li);
                    o.writeInt(m.lj);
                    o.writeInt(m.head);
                    o.writeFloat(m.reach);
                    m.growth.write(o);
                }
            }
        } finally {
            deflater.end();
        }
        byte[] body = packed.toByteArray();
        CRC32C sum = new CRC32C();
        sum.update(body);
        ByteArrayOutputStream all = new ByteArrayOutputStream(body.length + 64);
        DataOutputStream o = new DataOutputStream(all);
        o.writeInt(MAGIC);
        o.write(key);
        o.writeLong(sum.getValue());
        o.write(body);
        return all.toByteArray();
    }

    /** The mouth in these bytes, or null when it was made from something else. */
    static Mouth read(byte[] b, byte[] key) throws IOException {
        DataInputStream head = new DataInputStream(new ByteArrayInputStream(b));
        if (head.readInt() != MAGIC || !Arrays.equals(head.readNBytes(key.length), key)) return null;
        long wanted = head.readLong();
        byte[] body = head.readAllBytes();
        CRC32C sum = new CRC32C();
        sum.update(body);
        if (sum.getValue() != wanted) throw new IOException("wrong checksum");
        Inflater inflater = new Inflater();
        try (DataInputStream o = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(body), inflater, 1 << 14))) {
            Mouth m = new Mouth();
            m.old = o.readBoolean();
            if (!o.readBoolean()) return m;
            m.q = number(o);
            m.sand = number(o);
            m.radius = number(o);
            m.river = reach(o);
            m.asked = o.readBoolean();
            if (o.readBoolean()) {
                m.li = o.readInt();
                m.lj = o.readInt();
                m.head = o.readInt();
                m.reach = number(o);
                if (Math.abs((float) m.li) > MOST_FAR || Math.abs((float) m.lj) > MOST_FAR) throw new IOException("corner " + m.li + ", " + m.lj);
                if (m.head < 0 || m.head >= m.river.n) throw new IOException("head " + m.head);
                m.growth = DeltaGrowth.read(o);
            }
            return m;
        } finally {
            inflater.end();
        }
    }

    private static void write(DataOutputStream o, RiverRouter.Reach r) throws IOException {
        for (float[] a : new float[][]{r.i, r.j, r.level, r.halfWidth, r.depth, r.bank, r.reachLimit, r.along, r.curvature, r.braid, r.detail,
                r.discharge, r.floor, r.plain, r.fill, r.side, r.cut}) numbers(o, a);
        o.writeBoolean(r.mouth);
        o.writeBoolean(r.junction);
        o.writeInt(r.kind);
        o.writeFloat(r.oxbowAge);
        o.writeBoolean(r.meandered);
    }

    private static RiverRouter.Reach reach(DataInputStream o) throws IOException {
        float[][] a = new float[17][];
        for (int k = 0; k < a.length; k++) {
            a[k] = numbers(o, MOST_POINTS);
            if (a[k] == null ? k < 11 : a[k].length != a[0].length || a[k].length == 0) throw new IOException("course");
        }
        for (int k = 0; k < 2; k++) for (float v : a[k]) if (Math.abs(v) > MOST_FAR) throw new IOException("place " + v);
        RiverRouter.Reach r = new RiverRouter.Reach(a[0], a[1], a[2], a[3], a[4], a[5], a[6], o.readBoolean(), a[7], a[8], a[9], a[10]);
        r.discharge = a[11];
        r.floor = a[12];
        r.plain = a[13];
        r.fill = a[14];
        r.side = a[15];
        r.cut = a[16];
        r.junction = o.readBoolean();
        r.kind = o.readInt();
        r.oxbowAge = number(o);
        r.meandered = o.readBoolean();
        return r;
    }

    /** An array of numbers (null: none). */
    static void numbers(DataOutputStream o, float[] a) throws IOException {
        o.writeInt(a == null ? -1 : a.length);
        if (a != null) for (float v : a) o.writeFloat(v);
    }

    static float[] numbers(DataInputStream o, int most) throws IOException {
        int n = o.readInt();
        if (n == -1) return null;
        if (n < 0 || n > most) throw new IOException(n + " numbers");
        float[] a = new float[n];
        for (int k = 0; k < n; k++) a[k] = number(o);
        return a;
    }

    static float number(DataInputStream o) throws IOException {
        float v = o.readFloat();
        if (!Float.isFinite(v)) throw new IOException("number " + v);
        return v;
    }

    /** The grid's side and the number of arms, as far as a delta can have them. */
    static int cells(DataInputStream o) throws IOException {
        int n = o.readInt();
        if (n < 8 || n > MOST_CELLS) throw new IOException(n + " cells");
        return n;
    }

    static int arms(DataInputStream o) throws IOException {
        int n = o.readInt();
        if (n < 0 || n > MOST_ARMS) throw new IOException(n + " arms");
        return n;
    }

    /** Places on a grid of n cells to a side, at most as far outside it as it is wide. */
    static float[] course(DataInputStream o, int n) throws IOException {
        float[] a = numbers(o, MOST_POINTS);
        if (a == null) throw new IOException("no course");
        for (float v : a) if (v < -n || v > 2 * n) throw new IOException("place " + v);
        return a;
    }

    /** A field over n cells. */
    static float[] field(DataInputStream o, int n) throws IOException {
        float[] a = numbers(o, n);
        if (a == null || a.length != n) throw new IOException("field");
        return a;
    }
}
