package com.github.xandergos.terraindiffusionmc.village;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import org.slf4j.LoggerFactory;

/**
 * The settlements decided so far, kept with the world in one small file for each region of the list. A processor and a
 * graphics card may give slightly different values in the terrain models, so a town at a threshold could come or go when
 * the player changes devices; what was decided once is therefore read from here and not decided again.
 *
 * <p>A file holds a head (magic number, version, the settings the list depends on), its data and a checksum. One that is
 * missing, damaged or made with other settings is left out, and the region is decided anew. Files are written by a
 * thread of their own, first beside the old one and then in its place; what a game stopped in between has left beside
 * them is deleted when the world is opened again.
 */
final class SettlementStore {
    /** A region's data as bytes, for {@link SettlementIndex}. */
    interface Reader<T> {
        T read(DataInputStream in) throws IOException;
    }

    interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    private static final int MAGIC = 0x54445356;
    /**
     * Counted up when none of the lists may be used any more, of settlements, lights, monasteries and castles alike: then
     * every world decides them anew, and a village that is half explored may come out otherwise. Where only one kind changes
     * it gets a number of its own at the start of its data, as the monasteries have ({@code Monasteries.FORM}).
     */
    private static final int VERSION = 6;
    /** Seconds after which changes are written. */
    private static final int DELAY = 3;

    private static final Map<Path, Writer> WAITING = new ConcurrentHashMap<>();
    private static ScheduledExecutorService saver;
    private static boolean planned;

    private SettlementStore() {
    }

    /** The files written beside those they are to replace. */
    private static final Pattern FRESH = Pattern.compile("[clmrw]\\.-?\\d+\\.-?\\d+\\.dat\\.new");

    /** Keeps the list in {@code folder} from now on; null: nowhere. Writes what is waiting for the folder before first. */
    static synchronized void open(Path folder) {
        flush();
        Home.next(folder, Long.MIN_VALUE);
        tidy(folder, FRESH);
    }

    /**
     * Takes out of {@code folder} what a game that was stopped while it wrote has left there: the files whose whole name is
     * {@code fresh}, and nothing else. They were never read; what they were to replace is still there or is made again.
     */
    static void tidy(Path folder, Pattern fresh) {
        if (folder == null || !Files.isDirectory(folder)) return;
        try (DirectoryStream<Path> all = Files.newDirectoryStream(folder, "*.new")) {
            for (Path f : all) if (fresh.matcher(f.getFileName().toString()).matches() && Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)) Files.deleteIfExists(f);
        } catch (IOException | DirectoryIteratorException e) {
            LoggerFactory.getLogger(SettlementStore.class).warn("Unfinished files in {} could not be deleted: {}", folder, e.toString());
        }
    }

    private static Path file(Home h, char kind, int rx, int rz) {
        return h.dir() == null ? null : h.dir().resolve(kind + "." + rx + "." + rz + ".dat");
    }

    /** Roads that stand do so whatever the rules for new ones are by now. */
    private static int version(char kind) {
        return kind == 'w' ? RoadBook.VERSION : VERSION;
    }

    /** Whether there is a file for a region, read or not. */
    static boolean kept(char kind, int rx, int rz, Home h) {
        Path f = file(h, kind, rx, rz);
        return f != null && Files.exists(f);
    }

    private static long stamp(char kind, Home h) {
        return kind == 'w' ? 0 : h.stamp();
    }

    /** What is kept of a region of world {@code h}, or null; {@code kind}: 'r' the settlements, 'l' the lights on its coast, 'm' its monasteries, 'c' its castles, 'w' the roads that stand. */
    static <T> T load(char kind, int rx, int rz, Home h, Reader<T> reader) {
        Path f = file(h, kind, rx, rz);
        if (f == null) return null;
        try {
            byte[] b = Files.readAllBytes(f);
            if (b.length < 24) throw new IOException("too short");
            CRC32 crc = new CRC32();
            crc.update(b, 0, b.length - 8);
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(b));
            if (in.readInt() != MAGIC) throw new IOException("not a list of settlements");
            if (in.readInt() != version(kind) || in.readLong() != stamp(kind, h)) return null;   // other rules or settings
            DataInputStream end = new DataInputStream(new ByteArrayInputStream(b, b.length - 8, 8));
            if (end.readLong() != crc.getValue()) throw new IOException("wrong checksum");
            return reader.read(in);
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger(SettlementStore.class).warn((kind == 'w' ? "The roads kept in {} are damaged and left as they are; nobody travels there once the world is opened again: {}" : "The list of settlements in {} is damaged and is made anew: {}"), f, e.toString());
            return null;
        }
    }

    /**
     * The data of one file of a folder of lists, whether that world is open or not, as it stands on the disk or waits to be
     * written; null where there is none, or a list that is decided anew because its rules or settings are others. Works out
     * nothing and waits for nobody but the thread that writes the files. Roads of another form can not be told, so they
     * count as a damaged file.
     */
    static DataInputStream look(Path folder, char kind, int rx, int rz) throws IOException {
        Path f = folder.resolve(kind + "." + rx + "." + rz + ".dat");
        byte[] b = null;
        synchronized (SettlementStore.class) {   // (between the two places while it is written)
            Writer w = WAITING.get(f);
            if (w != null) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream(4096);
                w.write(new DataOutputStream(bytes));
                b = bytes.toByteArray();
            }
        }
        int end = 0;
        if (b == null) {
            try {
                b = Files.readAllBytes(f);
            } catch (NoSuchFileException e) {
                return null;
            }
            end = 8;
            if (b.length < 24) throw new IOException(f + " is too short");
            CRC32 crc = new CRC32();
            crc.update(b, 0, b.length - end);
            if (new DataInputStream(new ByteArrayInputStream(b, b.length - end, end)).readLong() != crc.getValue()) throw new IOException(f + " has a wrong checksum");
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(b, 0, b.length - end));
        if (in.readInt() != MAGIC) throw new IOException(f + " is no list of settlements");
        int version = in.readInt();
        long stamp = in.readLong();
        if (version != version(kind)) {
            if (kind == 'w') throw new IOException(f + " has roads of another form");
            return null;
        }
        Home h = Home.now();   // (the settings of a world that is not open are not known: then its lists count)
        return kind != 'w' && folder.equals(h.dir()) && h.stamp() != Long.MIN_VALUE && stamp != h.stamp() ? null : in;
    }

    /**
     * Has a region written soon; {@code writer} is asked on the saving thread. {@code h} is the world it was worked out for,
     * taken before the work began. When that one has been closed in the meantime, the region is written at once.
     */
    static synchronized void save(char kind, int rx, int rz, Home h, Writer writer) {
        Path f = file(h, kind, rx, rz);
        if (f == null) return;
        Writer all = out -> {
            out.writeInt(MAGIC);
            out.writeInt(version(kind));
            out.writeLong(stamp(kind, h));
            writer.write(out);
        };
        if (h != Home.now()) {
            // (the same world opened again works its list out itself, and may know more by now)
            if (!h.dir().equals(Home.now().dir())) write(f, all);
            return;
        }
        WAITING.put(f, all);
        if (planned) return;
        if (saver == null) saver = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "settlement-list");
            t.setDaemon(true);
            return t;
        });
        planned = true;
        saver.schedule(SettlementStore::flush, DELAY, TimeUnit.SECONDS);
    }

    /** Writes everything that is waiting. */
    static synchronized void flush() {
        planned = false;
        for (Path f : WAITING.keySet()) {
            Writer w = WAITING.remove(f);
            if (w != null) write(f, w);
        }
    }

    private static void write(Path f, Writer w) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(4096);
            DataOutputStream out = new DataOutputStream(bytes);
            w.write(out);
            CRC32 crc = new CRC32();
            crc.update(bytes.toByteArray());
            out.writeLong(crc.getValue());
            Path d = f.getParent();
            if (d.equals(Home.now().dir())) Files.createDirectories(d);
            else if (!Files.isDirectory(d)) return;   // (a closed world may have been deleted)
            Path t = f.resolveSibling(f.getFileName() + ".new");
            Files.write(t, bytes.toByteArray());
            Files.move(t, f, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger(SettlementStore.class).warn("The list of settlements could not be kept in {}", f, e);
        }
    }
}
