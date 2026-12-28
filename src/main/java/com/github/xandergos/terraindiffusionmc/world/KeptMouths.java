package com.github.xandergos.terraindiffusionmc.world;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Worlds made before the deltas ({@link WorldDeltas#BY_MOUTH}): which river mouths keep the form they had. Decided once for
 * each mouth, before the first of its land is made, and kept with the world for good:
 * <ul>
 *   <li>where nothing within reach of its delta is made yet and nothing saved stands there, the mouth gets the new delta;</li>
 *   <li>where a chunk is made, or a settlement, a port, a monastery, a castle, a light or a road is saved, it stays as it
 *       was: no edge through a delta that has been half explored, no arm through a town.</li>
 * </ul>
 *
 * <p>Whether a chunk is made is read from the heads of the region files (4 KB each), without loading one. The answer is
 * written to the disk before it is given, so that no chunk can be saved that was made by an answer nobody remembers. What
 * cannot be read or written counts as made.
 */
public final class KeptMouths {
    private static final Logger LOGGER = LoggerFactory.getLogger("terrain-diffusion-mc");

    /** What is saved of settlements and their like. */
    @FunctionalInterface
    public interface Things {
        /** Whether something kept in this folder of lists lies within blocks x0..x1, z0..z1 (ends included). Reads files only. */
        boolean in(Path settlements, int x0, int z0, int x1, int z1) throws IOException;
    }

    /** Until the settlements have said how their lists are read: any list at all may hold something there. */
    private static volatile Things things = (folder, x0, z0, x1, z1) -> {
        if (!Files.isDirectory(folder)) return false;
        try (DirectoryStream<Path> all = Files.newDirectoryStream(folder, "*.dat")) {
            return all.iterator().hasNext();
        }
    };

    /** The world that is open: where its answers, its chunks and its settlements are kept. {@code forms}: 0 for a mouth that keeps its form, else the number of the delta it got; null: they cannot be read. */
    private record World(Path file, Path regions, Path settlements, long seed, Map<Long, Integer> forms) {
    }

    private static final String HEAD = "# River mouths of this world, by row and column of their cell: \"new\" got the deltas that came later, \"old\" keeps its form; the number says which form of delta was asked about. Do not edit: land made on both sides of a change does not fit together.\n";
    /** Blocks from the middle to the edge of a world. */
    private static final int EDGE = 30_000_000;
    private static volatile World open;

    private KeptMouths() {
    }

    public static void things(Things t) {
        things = t;
    }

    /**
     * A world made before the deltas is opened. To be called before any of its land is asked for.
     *
     * @param folder  the mod's own in the world's
     * @param regions where the overworld's region files lie
     */
    public static synchronized void open(Path folder, Path regions, long seed) {
        Path file = folder.resolve("river_mouths.txt");
        Map<Long, Integer> forms = new HashMap<>();
        try {
            if (Files.exists(file)) {
                String all = Files.readString(file);
                // (a line without its end was cut off when the game stopped: its answer was never given)
                for (int at = 0, end; (end = all.indexOf('\n', at)) >= 0; at = end + 1) {
                    String[] w = all.substring(at, end).trim().split(" ");
                    if (w[0].isEmpty() || w[0].startsWith("#")) continue;
                    try {
                        int form = Integer.parseInt(w[3]);
                        if (form < 1 || !w[2].equals("old") && !w[2].equals("new")) throw new NumberFormatException();
                        // (the last one counts: what stands before it was cut off, and got its end with the line after it)
                        forms.put(key(Integer.parseInt(w[0]), Integer.parseInt(w[1])), w[2].equals("old") ? 0 : form);
                    } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
                        LOGGER.warn("Terrain Diffusion: a line of {} is damaged and left out", file);
                    }
                }
            }
        } catch (IOException e) {
            LOGGER.warn("Terrain Diffusion: {} cannot be read; the river mouths of this world stay as they were", file, e);
            forms = null;
        }
        open = new World(file, regions, folder.resolve("settlements"), seed, forms);
    }

    public static synchronized void close() {
        open = null;
    }

    private static long key(int ci, int cj) {
        return ((long) ci << 32) ^ (cj & 0xffffffffL);
    }

    /**
     * Which form the mouth in a cell has. Reads and writes files at the first question for a mouth. Rivers are
     * laid on the terrain's own thread only, so that it is never the server's that asks.
     *
     * @return 0 where it keeps its older form, else the number of the form its delta has ({@link WorldDeltas#version})
     * @param seed  of the land that is asked about (the explorer may show another world's)
     * @param cj    its column, on a planet within the first turn
     * @param reach the blocks {x0, z0, x1, z1} within which its delta could change anything; null: it gets none
     */
    public static int form(long seed, int ci, int cj, Supplier<int[]> reach) {
        World w = open;
        if (w == null || w.seed != seed || w.forms == null) return 0;
        long key = key(ci, cj);
        synchronized (w) {
            Integer form = w.forms.get(key);
            if (form != null) return form;
        }
        int[] r = reach.get();   // (not under the lock: it lays rivers)
        synchronized (w) {
            Integer form = w.forms.get(key);
            if (form != null) return form;
            String why = "no delta";
            if (r != null) {
                why = null;
                try {
                    // on a planet wherever its land comes round again within the world's edge
                    int p = WorldPlanet.active() ? WorldPlanet.periodBlocks() : 0, turns = p > 0 ? EDGE / p + 1 : 0;
                    for (int k = -turns; k <= turns && why == null; k++) {
                        long x0 = r[0] + (long) k * p, x1 = r[2] + (long) k * p;
                        if (x1 < -EDGE || x0 > EDGE) continue;
                        if (made(w.regions, (int) x0, r[1], (int) x1, r[3])) why = "part of it is made";
                        else if (things.in(w.settlements, (int) x0, r[1], (int) x1, r[3])) why = "something stands there";
                    }
                } catch (IOException | RuntimeException e) {
                    LOGGER.warn("Terrain Diffusion: what stands at the river mouth {}, {} cannot be read; it stays as it was", ci, cj, e);
                    why = "not known";
                }
            }
            boolean old = why != null;
            try {
                write(w.file, ci + " " + cj + (old ? " old " : " new ") + WorldDeltas.FORM + (old ? " # " + why : "") + "\n");
            } catch (IOException e) {
                LOGGER.warn("Terrain Diffusion: {} cannot be written; the river mouth {}, {} stays as it was", w.file, ci, cj, e);
                old = true;
            }
            w.forms.put(key, old ? 0 : WorldDeltas.FORM);
            return old ? 0 : WorldDeltas.FORM;
        }
    }

    /** Adds a line, and comes back when it is on the disk. */
    private static void write(Path file, String line) throws IOException {
        Files.createDirectories(file.getParent());
        String before = "";
        long n = Files.exists(file) ? Files.size(file) : 0;
        if (n == 0) before = HEAD;
        else try (FileChannel c = FileChannel.open(file, StandardOpenOption.READ)) {
            ByteBuffer last = ByteBuffer.allocate(1);
            if (c.read(last, n - 1) == 1 && last.get(0) != '\n') before = "\n";   // (a line cut off)
        }
        try (FileChannel c = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            ByteBuffer b = ByteBuffer.wrap((before + line).getBytes(StandardCharsets.UTF_8));
            while (b.hasRemaining()) c.write(b);
            c.force(true);
        }
    }

    /** Whether a chunk that touches blocks x0..x1, z0..z1 is saved in these region files, finished or not. */
    static boolean made(Path regions, int x0, int z0, int x1, int z1) throws IOException {
        if (!Files.isDirectory(regions)) return false;
        int a0 = x0 >> 4, a1 = x1 >> 4, b0 = z0 >> 4, b1 = z1 >> 4;
        for (int rz = b0 >> 5; rz <= b1 >> 5; rz++)
            for (int rx = a0 >> 5; rx <= a1 >> 5; rx++) {
                Path f = regions.resolve("r." + rx + "." + rz + ".mca");
                if (!Files.isRegularFile(f)) continue;
                byte[] head;
                try (InputStream in = Files.newInputStream(f)) {
                    head = in.readNBytes(4096);   // for each chunk four bytes: where it lies in the file, 0 where there is none
                }
                for (int b = Math.max(b0, rz << 5); b <= Math.min(b1, (rz << 5) + 31); b++)
                    for (int a = Math.max(a0, rx << 5); a <= Math.min(a1, (rx << 5) + 31); a++) {
                        int at = 4 * ((a & 31) + 32 * (b & 31));
                        if (at + 3 < head.length && (head[at] | head[at + 1] | head[at + 2] | head[at + 3]) != 0) return true;
                    }
            }
        return false;
    }
}
