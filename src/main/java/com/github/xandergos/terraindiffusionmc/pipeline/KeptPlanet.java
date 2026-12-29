package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldRock;
import com.github.xandergos.terraindiffusionmc.world.WorldTectonics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.InvalidClassException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.CRC32C;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * The finished map of a planet world ({@link PlanetMap}), kept in the world's folder as {@code terrain-diffusion/planet/map.bin}.
 * The plates, their erosion and the climate take many seconds to work out, and come out the same every time; so they are
 * worked out once for a world and read whenever it is opened again. Nobody needs the file: without it, or with one that does
 * not fit or is damaged, the map is made anew, and only the log tells.
 *
 * <p>The file is Java's own form of the map's objects, so every field of these classes is in it, also one that is added later.
 * What must not be in it, or cannot be, is let go of when the map is finished. {@code KeptPlanetCheck}, part of the build, fails
 * when a field could not be written.
 *
 * <p>In worlds whose rock has a history ({@link WorldRock}) a second file, {@code plates.bin}, holds what the plates did to each
 * country ({@link PlateHistory}). It is worked out from the plates while they are there, right after the map is made; the map itself knows
 * nothing of it, so older planets keep the file they have.
 *
 * <p>Whether a file fits says its key: seed, size and settings of the world, the numbers of the data tables, and the code of
 * every class that has a part in making the map ({@link #CODE}, compared by the same check with the calls the constructor
 * makes). Whoever changes the map need not think of old files. Other compilers make other code: that costs one new map.
 *
 * <p>A world's folder may come from a stranger, and Java objects read from a stranger's file can be made to run code. So the
 * reader is given {@link #allowed} before it sees the first object: only the classes of the map, by their full names, lists,
 * numbers and arrays of these are read, and only up to a certain size. The checksum is no substitute for that: it finds damage,
 * but whoever writes a file on purpose writes a checksum that fits.
 */
public final class KeptPlanet {
    private KeptPlanet() {
    }

    private static final String KEEP_PLATES = "td.planet.keepPlates";
    private static final boolean PLATES_STAY;

    /**
     * {@link PlanetOrogeny} lets go of the plates at its end unless a switch for test programs says otherwise when that class is loaded. It is
     * loaded here with the switch on: {@link #made} looks at the plates and lets go of them. (The class itself must stay as it is, or every
     * planet made before would have to make its map again.)
     */
    static {
        String had = System.getProperty(KEEP_PLATES);
        System.setProperty(KEEP_PLATES, "true");
        PLATES_STAY = PlanetOrogeny.KEEP_PLATES;
        if (had == null) System.clearProperty(KEEP_PLATES);
        else System.setProperty(KEEP_PLATES, had);
    }

    private static final Logger LOG = LoggerFactory.getLogger(KeptPlanet.class);
    private static final String FILE = "map.bin", PLATES_FILE = "plates.bin";
    /** The first bytes of the file, with the form of the file in the last one. */
    private static final int MAGIC = 0x54445001;
    private static final String MOD = "com.github.xandergos.terraindiffusionmc.";

    /** The classes whose objects make up the map. */
    static final Set<String> KEPT = names("pipeline.PlanetMap", "pipeline.PlanetMap$Lobe", "pipeline.PlanetMap$Tectonics",
            "pipeline.PlanetMap$PolarConfig", "pipeline.PlanetOrogeny", "pipeline.PlanetPeninsulas", "pipeline.PlanetPeninsulas$Chain",
            "pipeline.PlanetPeninsulas$Info", "pipeline.PlanetSeaFloor", "pipeline.PlanetLandforms", "pipeline.PlanetLandforms$Prov",
            "pipeline.PolarContinent", "pipeline.PolarContinent$Wedge", "pipeline.PolarContinent$Range", "pipeline.OceanRidges",
            "pipeline.OceanRidges$Ridge", "pipeline.TectonicRelief$Grids", "pipeline.FastNoiseLite",
            "pipeline.FastNoiseLite$NoiseType", "pipeline.FastNoiseLite$RotationType3D", "pipeline.FastNoiseLite$TransformType3D",
            "pipeline.FastNoiseLite$FractalType", "pipeline.FastNoiseLite$CellularDistanceFunction",
            "pipeline.FastNoiseLite$CellularReturnType", "pipeline.FastNoiseLite$DomainWarpType");
    /** The other classes that have a part in making it. */
    private static final Set<String> MAKERS = names("lem.ContinentalErosion", "lem.ContinentalErosion$Flexure",
            "lem.ContinentalErosion$Grid", "lem.ContinentalErosion$Params", "lem.ContinentalErosion$Result",
            "lem.ContinentalErosion$Thickening", "lem.LargeRelief", "lem.LargeRelief$Fine",
            "lem.LargeRelief$Flexure", "lem.LargeRelief$Grid", "lem.LargeRelief$Level", "lem.LargeRelief$Params",
            "lem.LargeRelief$Result", "lem.LargeRelief$Structure", "lem.LargeRelief$Thickening", "lem.LandscapeEvolution", "lem.LandscapeEvolution$Heap",
            "lem.OrographicRain", "lem.OrographicRain$Fft",
            "pipeline.ContinentalIsostasy", "pipeline.PlanetLandforms$CellTest",
            "pipeline.PlanetLandforms$CellWeight", "pipeline.PlanetLandforms$Params", "pipeline.PlanetOrogeny$Chain",
            "pipeline.PlanetSeaFloor$CellGrad", "pipeline.PlanetSeaFloor$CellVec", "pipeline.PlanetStructure", "pipeline.PlanetTectonics",
            "pipeline.PlanetTectonics$1", "pipeline.PlanetTectonics$2", "pipeline.PlanetTectonics$CellTest", "pipeline.PlanetTectonics$EdgeTest",
            "pipeline.PlanetTectonics$Heap", "pipeline.PlanetTectonics$Pass", "pipeline.PlanetTectonics$Plate",
            "pipeline.PlanetTectonics$WorldPlanetGrid", "pipeline.PolarContinent$Noise2", "pipeline.SeaStreams", "pipeline.SeaStreams$Sets",
            "pipeline.SyntheticMapFactory",
            "world.ContinentSize", "world.WorldPlanet");
    /** All classes that have a part in making the map, in a fixed order. */
    static final List<String> CODE = Stream.concat(KEPT.stream(), MAKERS.stream()).sorted().toList();

    /** What the plates did ({@link PlateHistory}), kept beside the map in a file of its own, and the class that helps to make it. Not part of the map's key. */
    static final Set<String> PLATES = names("pipeline.PlateHistory", "pipeline.PlateHistory$Cell");

    /** What else may be in the file: lists and what they hold them in, numbers, and what enums and numbers are made of. No maps: their keys' hashes can be made to take for ever. */
    static final Set<String> JAVA = Set.of("java.util.ArrayList", "java.lang.Object", "java.lang.Double", "java.lang.Integer",
            "java.lang.Number", "java.lang.Enum");
    /**
     * How long an array, how deep and how many references (empty places of an array of arrays count too). The longest arrays of
     * a map are the 1,048,576 places of {@link PolarContinent#N}, and two lists by the cell of the grid make up nearly all of its
     * 1.7 million references; both are the same for every planet.
     */
    static final int MOST_IN_ARRAY = 1 << 21, MOST_DEEP = 20, MOST_REFERENCES = 10 * PlanetMap.GW * PlanetMap.GH;
    /** The one longer array: the eroded surface of the plates, a short number for every coarse cell of the hint. */
    static final int MOST_IN_SURFACE = PlanetMap.NC * 2 * (PlanetMap.ZP + PlanetMap.G);
    private static final long MOST_BYTES = 400L << 20;

    /** The world that is open: its folder for the map, and its seed (the explorer may show other ones; their maps are not kept). */
    record Place(Path dir, long seed) {
    }

    /** Null while no world is open. */
    static volatile Place place;
    /** Who writes at this moment, or wrote last. */
    private static Writer writer;

    private static Set<String> names(String... n) {
        return Stream.of(n).map(s -> MOD + s).collect(Collectors.toUnmodifiableSet());
    }

    /** A world is opened, before its land is made: {@code kept} is the mod's folder in the world's. */
    public static synchronized void open(Path kept, long seed) {
        close();
        place = new Place(kept.resolve("planet"), seed);
    }

    /** The world is closed. A map that is still being written is given up, so that nothing holds on to the folder. */
    public static synchronized void close() {
        place = null;
        if (writer != null) writer.giveUp();
        writer = null;
    }

    /** The map of a planet; and what its plates did, where somebody asks for it and there are plates, else null. */
    record Planet(PlanetMap map, PlateHistory plates) {
    }

    /**
     * The map of a planet: the one kept with the open world if it fits, else a new one, which is then kept.
     *
     * @param plates  {@link WorldTectonics#version()}
     * @param history whether to tell what the plates did, too
     */
    static Planet of(long seed, ContinentSize size, int plates, boolean history) {
        Place p = place;
        boolean moved = plates >= WorldTectonics.PLATES, told = history && moved;
        byte[] key = null, own = null;
        // (with a test switch set, the map is another one, and nobody should find it in a world)
        if (p != null && p.seed == seed && System.getProperties().stringPropertyNames().stream().noneMatch(n -> n.startsWith("td.planet."))) {
            try {
                key = key(seed, size, plates);
                if (told) own = key(key);
            } catch (IOException e) {
                LOG.warn("Planet map: not kept with the world ({})", e.toString());
                key = null;
            }
        }
        if (key == null) return made(() -> made(seed, size, plates, told));
        PlateHistory h = told ? read(p.dir.resolve(PLATES_FILE), own, PlateHistory.class) : null;
        if (told && h == null) {
            // (the plates are gone by the time a map is kept: it is made once more, and comes out the same)
            Planet made = made(() -> made(seed, size, plates, true));
            keep(p, new Kept(FILE, key, made.map), new Kept(PLATES_FILE, own, made.plates));
            return made;
        }
        return new Planet(of(p, key, PlanetMap.class, () -> made(seed, size, plates, false).map), h);
    }

    private static Planet made(long seed, ContinentSize size, int plates, boolean told) {
        PlanetMap map = new PlanetMap(seed, size, plates);
        PlanetOrogeny o = map.orogeny;
        PlateHistory h = null;
        if (told && o != null && o.tectonics != null) {
            // (a rock without plates would be another one than next time)
            if (!PLATES_STAY || o.tect == null) throw new IllegalStateException("the plates of planet " + seed + " are gone before the rock has read them");
            h = new PlateHistory(o.tect, seed);
        }
        if (o != null && !Boolean.getBoolean(KEEP_PLATES)) o.tect = null;
        return new Planet(map, h);
    }

    /** What is kept at a place under this key, else what {@code maker} makes, which is then kept. (Not only maps, so that the check can do without one.) */
    static <T> T of(Place p, byte[] key, Class<T> kind, Supplier<T> maker) {
        T map = read(p.dir.resolve(FILE), key, kind);
        if (map != null) return map;
        map = made(maker);
        keep(p, new Kept(FILE, key, map));
        return map;
    }

    private static <T> T made(Supplier<T> maker) {
        long t0 = System.nanoTime();
        StartProgress.Stage before = StartProgress.stage();
        if (before != StartProgress.Stage.NONE) StartProgress.enter(StartProgress.Stage.PLANET_MAP);
        T map;
        try {
            map = maker.get();
        } finally {
            // (not if the world was closed meanwhile)
            if (StartProgress.stage() == StartProgress.Stage.PLANET_MAP) StartProgress.enter(before == StartProgress.Stage.SPAWN ? before : StartProgress.Stage.LAND);
        }
        LOG.info("Planet map: made in {} ms", (System.nanoTime() - t0) / 1_000_000);
        return map;
    }

    /** One file to be written. */
    private record Kept(String file, byte[] key, Object what) {
    }

    /** Has something new written, unless its world was closed while it was made. */
    private static synchronized void keep(Place p, Kept... made) {
        if (place != p) return;
        if (writer != null) writer.giveUp();   // (made anew for the same world, with other settings)
        writer = new Writer(p.dir, made);
        writer.start();
    }

    // ------------------------------------------------------------------------------------------------------------
    // The key
    // ------------------------------------------------------------------------------------------------------------

    private static byte[] key(long seed, ContinentSize size, int plates) throws IOException {
        MessageDigest sum;
        try {
            sum = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        DataOutputStream o = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), sum));
        o.writeLong(seed);
        o.writeUTF(size.name());
        o.writeInt(plates);
        o.writeBoolean(TerrainDiffusionConfig.glacialLandforms());   // (PlanetLandforms; the only option of the file in the map)
        for (float[] t : SyntheticMapFactory.dataTables()) numbers(o, t);
        numbers(o, SyntheticMapFactory.tempStdConstants());
        for (String c : CODE) {
            byte[] b = code(c);
            o.writeInt(b.length);
            o.write(b);
        }
        return sum.digest();
    }

    /** The key of what the plates did: that of their map, and the code that reads it off them. */
    private static byte[] key(byte[] map) throws IOException {
        MessageDigest sum;
        try {
            sum = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        sum.update(map);
        for (String c : PLATES.stream().sorted().toList()) sum.update(code(c));
        return sum.digest();
    }

    private static byte[] code(String c) throws IOException {
        try (InputStream in = KeptPlanet.class.getResourceAsStream("/" + c.replace('.', '/') + ".class")) {
            if (in == null) throw new FileNotFoundException("code of " + c);
            return in.readAllBytes();
        }
    }

    private static void numbers(DataOutputStream o, float[] a) throws IOException {
        o.writeInt(a.length);
        for (float v : a) o.writeFloat(v);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Reading
    // ------------------------------------------------------------------------------------------------------------

    /** The map in a file, or null when there is none, when it was made for another key, or when anything is wrong with it. */
    static <T> T read(Path file, byte[] key, Class<T> kind) {
        long t0 = System.nanoTime();
        try (InputStream f = Files.newInputStream(file)) {
            long size = Files.size(file);
            DataInputStream head = new DataInputStream(f);
            if (head.readInt() != MAGIC || !Arrays.equals(head.readNBytes(key.length), key)) {
                LOG.info("Planet map: the kept one is of other settings or another version of the mod; a new one is made");
                return null;
            }
            CheckedInputStream checked = new CheckedInputStream(new Rest(f, size - 4 - key.length - 8), new CRC32C());
            Inflater inflater = new Inflater();
            Object map;
            String[] refused = {""};
            try {
                ObjectInputStream o = new ObjectInputStream(new BufferedInputStream(new PlanesIn(new InflaterInputStream(checked, inflater, 1 << 16)), 1 << 16));
                o.setObjectInputFilter(i -> {   // (before the first object)
                    ObjectInputFilter.Status s = allowed(i);
                    if (s == ObjectInputFilter.Status.REJECTED) refused[0] = "refused: " + i.serialClass() + ", array of " + i.arrayLength()
                            + ", depth " + i.depth() + ", " + i.references() + " references, " + i.streamBytes() + " bytes";
                    return s;
                });
                map = o.readObject();
            } catch (InvalidClassException e) {
                throw refused[0].isEmpty() ? e : new IOException(refused[0]);
            } finally {
                inflater.end();
            }
            if (!kind.isInstance(map)) throw new IOException("not a map: " + (map == null ? "nothing" : map.getClass()));
            checked.skip(Long.MAX_VALUE);
            if (head.readLong() != checked.getChecksum().getValue()) throw new IOException("wrong checksum");
            LOG.info("Planet map: read in {} ms ({} MB)", (System.nanoTime() - t0) / 1_000_000, size >> 20);
            return kind.cast(map);
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException | ClassNotFoundException | RuntimeException | LinkageError e) {
            LOG.warn("Planet map: the kept one cannot be read, a new one is made ({})", e.toString());
            return null;
        }
    }

    /** What may be read: see the comment of the class. Everything not named here is refused. */
    static ObjectInputFilter.Status allowed(ObjectInputFilter.FilterInfo i) {
        // (the eroded surface of the plates has a height for every coarse cell: one array of short numbers, of just that length)
        boolean surface = i.serialClass() == short[].class && i.arrayLength() <= MOST_IN_SURFACE;
        if (i.arrayLength() > MOST_IN_ARRAY && !surface || i.depth() > MOST_DEEP || i.references() > MOST_REFERENCES || i.streamBytes() > MOST_BYTES)
            return ObjectInputFilter.Status.REJECTED;
        Class<?> c = i.serialClass();
        if (c == null) return ObjectInputFilter.Status.UNDECIDED;   // (only the numbers above were asked about)
        while (c.isArray()) c = c.getComponentType();
        return c.isPrimitive() || KEPT.contains(c.getName()) || PLATES.contains(c.getName()) || JAVA.contains(c.getName()) ? ObjectInputFilter.Status.ALLOWED
                : ObjectInputFilter.Status.REJECTED;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Writing
    // ------------------------------------------------------------------------------------------------------------

    /** Writes a map, and what goes with it, into its world's folder. They no longer change, so everybody can go on using them. */
    private static final class Writer extends Thread {
        private final Path dir;
        private Kept[] files;
        private volatile boolean givenUp;

        Writer(Path dir, Kept[] files) {
            super("td-planet-map");
            this.dir = dir;
            this.files = files;
            setDaemon(true);
            setPriority(MIN_PRIORITY);
        }

        @Override
        public void run() {
            for (Kept k : files) if (!write(dir, k.file, k.key, k.what, () -> givenUp)) break;
            files = null;
        }

        void giveUp() {
            givenUp = true;
            try {
                join(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Writes a map: whole and under its name, or not at all, as when {@code stop} says so. Never throws. @return whether it was written */
    static boolean write(Path dir, byte[] key, Object map, BooleanSupplier stop) {
        return write(dir, FILE, key, map, stop);
    }

    private static boolean write(Path dir, String file, byte[] key, Object map, BooleanSupplier stop) {
        long t0 = System.nanoTime();
        Path fresh = dir.resolve(file + ".tmp");
        try {
            // (the world's own folder must be there: one that was deleted meanwhile is not made again)
            if (!Files.isDirectory(dir.getParent().getParent())) throw new NoSuchFileException(dir.getParent().getParent().toString());
            Files.createDirectories(dir);
            Deflater deflater = new Deflater(Deflater.BEST_SPEED);
            try (FileOutputStream f = new FileOutputStream(fresh.toFile())) {
                DataOutputStream head = new DataOutputStream(f);
                head.writeInt(MAGIC);
                head.write(key);
                CheckedOutputStream checked = new CheckedOutputStream(new Stopping(new BufferedOutputStream(f, 1 << 16), stop), new CRC32C());
                DeflaterOutputStream packed = new DeflaterOutputStream(checked, deflater, 1 << 16);
                PlanesOut planes = new PlanesOut(packed);
                ObjectOutputStream o = new ObjectOutputStream(planes);
                o.writeObject(map);
                o.flush();
                planes.last();
                packed.finish();
                checked.flush();
                head.writeLong(checked.getChecksum().getValue());
                f.getFD().sync();   // (whole on the disk before it takes the name: a power cut)
            } finally {
                deflater.end();
            }
            if (stop.getAsBoolean()) throw new InterruptedIOException("the world was closed");
            long size = Files.size(fresh);
            Files.move(fresh, dir.resolve(file), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            LOG.info("Planet map: {} kept with the world in {} ms ({} MB)", file, (System.nanoTime() - t0) / 1_000_000, size >> 20);
            return true;
        } catch (IOException | RuntimeException e) {
            LOG.warn("Planet map: not kept with the world ({})", e.toString());
            try {
                Files.deleteIfExists(fresh);
            } catch (IOException ignored) {   // (the next one takes its name)
            }
            return false;
        }
    }

    /** Ends the writing when it is no longer wanted. */
    private static final class Stopping extends FilterOutputStream {
        private final BooleanSupplier stop;

        Stopping(OutputStream out, BooleanSupplier stop) {
            super(out);
            this.stop = stop;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            if (stop.getAsBoolean()) throw new InterruptedIOException("the world was closed");
            out.write(b, off, len);
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Streams
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Nearly all of the file is large grids of floats. Their first bytes (sign, exponent) hardly change from cell to cell and
     * their last ones look like chance, so they pack better and faster when bytes of the same rank stand together: every block
     * is written as its 1st, 5th, 9th byte and so on, then its 2nd, 6th, ...
     */
    private static final int BLOCK = 1 << 16;

    private static final class PlanesOut extends OutputStream {
        private final OutputStream out;
        private final byte[] block = new byte[BLOCK], turned = new byte[BLOCK];
        private int n;

        PlanesOut(OutputStream out) {
            this.out = out;
        }

        @Override
        public void write(int b) throws IOException {
            if (n == BLOCK) last();
            block[n++] = (byte) b;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            while (len > 0) {
                if (n == BLOCK) last();
                int k = Math.min(len, BLOCK - n);
                System.arraycopy(b, off, block, n, k);
                n += k;
                off += k;
                len -= k;
            }
        }

        /** Hands on what is left: only at the end, all blocks before the last are full. */
        void last() throws IOException {
            int at = 0;
            for (int p = 0; p < 4; p++) for (int i = p; i < n; i += 4) turned[at++] = block[i];
            out.write(turned, 0, n);
            n = 0;
        }
    }

    private static final class PlanesIn extends InputStream {
        private final InputStream in;
        private final byte[] block = new byte[BLOCK], turned = new byte[BLOCK];
        private int n, at;

        PlanesIn(InputStream in) {
            this.in = in;
        }

        private boolean more() throws IOException {
            if (at < n) return true;
            n = in.readNBytes(turned, 0, BLOCK);
            at = 0;
            int from = 0;
            for (int p = 0; p < 4; p++) for (int i = p; i < n; i += 4) block[i] = turned[from++];
            return n > 0;
        }

        @Override
        public int read() throws IOException {
            return more() ? block[at++] & 0xFF : -1;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            if (!more()) return -1;
            int k = Math.min(len, n - at);
            System.arraycopy(block, at, b, off, k);
            at += k;
            return k;
        }
    }

    /** The next so many bytes of a stream. */
    private static final class Rest extends FilterInputStream {
        private long left;

        Rest(InputStream in, long left) throws EOFException {
            super(in);
            if (left < 0) throw new EOFException("cut short");
            this.left = left;
        }

        @Override
        public int read() throws IOException {
            if (left <= 0) return -1;
            int b = in.read();
            if (b >= 0) left--;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) return len == 0 ? 0 : -1;
            int k = in.read(b, off, (int) Math.min(len, left));
            if (k > 0) left -= k;
            return k;
        }
    }
}
