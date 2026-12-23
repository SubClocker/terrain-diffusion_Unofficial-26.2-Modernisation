package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * The explorer's tiles on disk. A detail tile takes from seconds (GPU) to minutes (CPU) to make and never changes, so
 * each is kept: a large export reads its tiles again for every strip of the picture, one that was cancelled or cut short
 * by leaving the world goes on from where it stopped, and the map opens at once the next time.
 *
 * <p>Tiles are under {@code terrain-diffusion-cache/explorer/<world>} in the game folder, a folder per world and build:
 * its name is a digest of the world ({@link ExplorerTiles#worldKey}), the settings that shape the ground and the mod's own
 * file, so another build or another setting never reads old ground; the folders it replaces are deleted. Nothing here is
 * needed: the folder can be deleted any time, and with little room left on the disk tiles are no longer written.
 */
final class ExplorerTileStore {
    private ExplorerTileStore() {}

    private static final Logger LOG = LoggerFactory.getLogger(ExplorerTileStore.class);
    /** Room always left on the disk. */
    static final long KEEP_FREE = 2L << 30;
    /**
     * Tile kinds kept: detail ground, detail biomes, climate; the rivers' coarse terrain and finished blocks ({@link ExplorerRivers});
     * the rivers of a finished cell ({@link ExplorerCourses}).
     */
    private static final String KINDS = "bmcwrf";

    private static volatile String build;
    private static volatile String openKey;
    private static volatile Path openDir;
    private static final AtomicLong WRITTEN = new AtomicLong();
    private static volatile boolean full;

    /** Whether tiles are being kept (a folder can be written and has room). */
    static boolean working() {
        return dir(ExplorerTiles.worldKey()) != null && !full;
    }

    /** Bytes free where the tiles are kept, or -1 when unknown. */
    static long free() {
        Path d = dir(ExplorerTiles.worldKey());
        try {
            return d == null ? -1 : Files.getFileStore(d).getUsableSpace();
        } catch (IOException e) {
            return -1;
        }
    }

    /** A tile of a world by its kind and position, or null when it is not kept. */
    static byte[] get(String world, String tile) {
        Path f = file(world, tile);
        if (f == null || !Files.isRegularFile(f)) return null;
        try (InflaterInputStream in = new InflaterInputStream(new ByteArrayInputStream(Files.readAllBytes(f)))) {
            return in.readAllBytes();
        } catch (IOException e) {   // cut short (the disk was full, the game was killed): made again
            try { Files.deleteIfExists(f); } catch (IOException ignored) { }
            return null;
        }
    }

    static boolean has(String world, String tile) {
        Path f = file(world, tile);
        return f != null && Files.isRegularFile(f);
    }

    static void put(String world, String tile, byte[] data) {
        Path f = file(world, tile);
        if (f == null || full) return;
        try {
            if (WRITTEN.getAndIncrement() % 16 == 0 && Files.getFileStore(openDir).getUsableSpace() < KEEP_FREE) {
                full = true;
                LOG.warn("Less than {} GB free: the explorer no longer keeps its tiles ({})", KEEP_FREE >> 30, openDir);
                return;
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(data.length / 2);
            Deflater fast = new Deflater(Deflater.BEST_SPEED);
            try (DeflaterOutputStream z = new DeflaterOutputStream(bytes, fast, 1 << 15)) {
                z.write(data);
            } finally {
                fast.end();
            }
            Files.createDirectories(f.getParent());
            Path tmp = Files.createTempFile(f.getParent().getParent().getParent(), "t", ".tmp");   // (in the top folder, where unfinished ones are found)
            try {
                Files.write(tmp, bytes.toByteArray());
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException e) {
            LOG.debug("explorer tile not kept: {}", e.toString());
        }
    }

    /** How many tiles of a kind and level are kept within [ti0, ti1] x [tj0, tj1] (read from the folder, for large areas). */
    static long count(String world, char kind, int level, long ti0, long ti1, long tj0, long tj1) {
        Path d = dir(world);
        if (d == null) return 0;
        Path top = d.resolve(kind + "" + level);
        if (!Files.isDirectory(top)) return 0;
        long n = 0;
        try (DirectoryStream<Path> blocks = Files.newDirectoryStream(top)) {
            for (Path b : blocks) {
                int[] at = pair(b.getFileName().toString());
                if (at == null || (at[0] + 1L) * BLOCK <= ti0 || (long) at[0] * BLOCK > ti1 || (at[1] + 1L) * BLOCK <= tj0 || (long) at[1] * BLOCK > tj1) continue;
                try (DirectoryStream<Path> tiles = Files.newDirectoryStream(b)) {
                    for (Path t : tiles) {
                        int[] p = pair(t.getFileName().toString());
                        if (p != null && p[0] >= ti0 && p[0] <= ti1 && p[1] >= tj0 && p[1] <= tj1) n++;
                    }
                }
            }
        } catch (IOException | java.nio.file.DirectoryIteratorException e) {
            return n;
        }
        return n;
    }

    /** The positions of all tiles of a kind without levels that are kept. */
    static java.util.List<int[]> list(String world, char kind) {
        java.util.List<int[]> out = new java.util.ArrayList<>();
        Path d = dir(world), top = d == null ? null : d.resolve(kind + "0");
        if (top == null || !Files.isDirectory(top)) return out;
        try (Stream<Path> all = Files.walk(top, 2)) {
            all.filter(Files::isRegularFile).forEach(f -> {
                int[] p = pair(f.getFileName().toString());
                if (p != null) out.add(p);
            });
        } catch (IOException | java.io.UncheckedIOException e) {
            LOG.debug("explorer tiles not listed: {}", e.toString());
        }
        return out;
    }

    /** The positions of the tiles of a kind without levels that are kept in one block of {@value #BLOCK} x {@value #BLOCK} of them. */
    static java.util.List<int[]> list(String world, char kind, int a, int b) {
        java.util.List<int[]> out = new java.util.ArrayList<>();
        Path d = dir(world), at = d == null ? null : d.resolve(kind + "0").resolve(a + "_" + b);
        if (at == null || !Files.isDirectory(at)) return out;
        try (DirectoryStream<Path> tiles = Files.newDirectoryStream(at)) {
            for (Path t : tiles) {
                int[] p = pair(t.getFileName().toString());
                if (p != null && Math.floorDiv(p[0], BLOCK) == a && Math.floorDiv(p[1], BLOCK) == b) out.add(p);
            }
        } catch (IOException | java.nio.file.DirectoryIteratorException e) {
            LOG.debug("explorer tiles not listed: {}", e.toString());
        }
        return out;
    }

    /** Forgets the open world's folder (the files stay). */
    static void close() {
        openKey = null;
        openDir = null;
        full = false;
    }

    // ---- files

    /** Tiles per side of a sub-folder (no folder holds more than its square). */
    static final int BLOCK = 32;

    /** {@code kind:level:ti:tj}, or {@code c:ti:tj} for climate tiles and the rivers' blocks, as {@link ExplorerTiles} names them after the world. */
    private static Path file(String world, String tile) {
        if (tile.isEmpty() || KINDS.indexOf(tile.charAt(0)) < 0) return null;
        Path d = dir(world);
        if (d == null) return null;
        String[] p = tile.split(":");
        int ti = Integer.parseInt(p[p.length - 2]), tj = Integer.parseInt(p[p.length - 1]);
        return d.resolve(p[0] + (p.length == 4 ? p[1] : "0")).resolve(Math.floorDiv(ti, BLOCK) + "_" + Math.floorDiv(tj, BLOCK)).resolve(ti + "_" + tj);
    }

    private static int[] pair(String name) {
        int u = name.indexOf('_');
        if (u <= 0) return null;
        try {
            return new int[]{Integer.parseInt(name.substring(0, u)), Integer.parseInt(name.substring(u + 1))};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Path dir(String world) {
        if (world.equals(openKey)) return openDir;
        synchronized (ExplorerTileStore.class) {
            if (world.equals(openKey)) return openDir;
            Path d = null;
            String b = build();
            if (b != null) {
                try {
                    Path root = root();
                    d = root.resolve(digest(world + "\n" + b + "\n" + settings()));
                    Files.createDirectories(d);
                    Path note = d.resolve("world.txt");
                    String land = world.substring(0, world.lastIndexOf('-'));   // (without its settings)
                    if (!Files.exists(note) || !Files.readString(note).equals(land)) Files.writeString(note, land);
                    try (DirectoryStream<Path> left = Files.newDirectoryStream(d, "t*.tmp")) {   // of a game that was stopped while it wrote
                        for (Path p : left) if (p.getFileName().toString().matches("t\\d+\\.tmp")) Files.deleteIfExists(p);
                    }
                    dropReplaced(root, d, land);
                } catch (IOException | RuntimeException e) {
                    LOG.warn("The explorer cannot keep its tiles on disk: {}", e.toString());
                    d = null;
                }
            }
            full = false;
            openDir = d;
            openKey = world;
            return d;
        }
    }

    private static Path root() {
        String p = System.getProperty("terrain-diffusion.explorer.cache");
        return p != null ? Path.of(p) : FabricLoader.getInstance().getGameDir().resolve("terrain-diffusion-cache").resolve("explorer");
    }

    /** The settings that shape the ground (all of the world generation's, and the seasons' scale the tiles hold). */
    static String settings() {
        StringBuilder s = new StringBuilder();
        TerrainDiffusionConfig.all().forEach((k, v) -> {
            if (k.startsWith("worldgen.") || k.equals("tile_size") || k.equals("weather.seasons.scale")) s.append(k).append('=').append(v).append('\n');
        });
        return s.toString();
    }

    /** What tells one build of the mod from another: its file's size and time (null: unknown, so nothing is kept). */
    private static String build() {
        String b = build;
        if (b != null) return b.isEmpty() ? null : b;
        StringBuilder s = new StringBuilder();
        try {
            String given = System.getProperty("terrain-diffusion.explorer.build");
            if (given != null) s.append(given);
            else for (Path p : FabricLoader.getInstance().getModContainer(TerrainDiffusionMc.MOD_ID).orElseThrow().getOrigin().getPaths()) {
                if (Files.isRegularFile(p)) s.append(Files.size(p)).append('@').append(Files.getLastModifiedTime(p).toMillis()).append(' ');
                else try (Stream<Path> all = Files.walk(p)) {   // classes of a development run: the newest of them
                    s.append(all.mapToLong(q -> q.toFile().lastModified()).max().orElse(0)).append(' ');
                }
            }
        } catch (Exception e) {
            LOG.info("The explorer keeps its tiles in memory only: {}", e.toString());
            s.setLength(0);
        }
        build = s.toString();
        return s.isEmpty() ? null : build;
    }

    /** Deletes this world's folders of other builds and settings: their ground is no longer the world's. */
    private static void dropReplaced(Path root, Path keep, String world) throws IOException {
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(root)) {
            for (Path p : ds) {
                Path note = p.resolve("world.txt");
                if (p.equals(keep) || !Files.isRegularFile(note) || !Files.readString(note).equals(world)) continue;
                try (Stream<Path> all = Files.walk(p)) {
                    all.sorted(Comparator.reverseOrder()).forEach(q -> { try { Files.deleteIfExists(q); } catch (IOException ignored) { } });
                }
            }
        }
    }

    private static String digest(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)), 0, 10);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
