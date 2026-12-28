package com.github.xandergos.terraindiffusionmc.world;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongCollection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiSection;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.storage.ChunkIOErrorReporter;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Self-checking test (run its main; arguments: files with one point "x y z kind" a line, if there are any): the search for beds, places of work and bells that
 * asks only the heights within its radius, beside the game's own that asks all of them. The same places in the same order, the same columns read from the disk and
 * the same left in memory. In a town, at the lower and upper edge of the world and beyond, with a radius larger than the world, in columns not read yet and in
 * broken ones. Three planted faults have to be found: a section too few above, one too few below, and the right places in another order.
 *
 * <p>Without the game's loader nothing is woven into {@link PoiManager}; {@link Ours} then does by hand what the mixin does, around the game's own code. Run
 * inside the loader it takes the woven game as it is.
 */
public class PoiSearchCheck {
    /** Past the game, which leads what is printed into its log: that is turned off here. */
    private static final java.io.PrintStream OUT = new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true);

    static {
        java.io.PrintStream out = System.out;
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        System.setOut(out);
    }

    private static int bad;

    private static void check(String what, boolean ok) {
        OUT.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    /** The height of a world, which for a moment can be only a part of it. */
    private static final class Heights implements LevelHeightAccessor {
        final int lowest, sections;
        int from, count;

        Heights(int lowest, int sections) {
            this.lowest = from = lowest;
            this.sections = count = sections;
        }

        @Override
        public int getMinY() {
            return from * 16;
        }

        @Override
        public int getHeight() {
            return count * 16;
        }
    }

    private static final ChunkIOErrorReporter QUIET = new ChunkIOErrorReporter() {
        @Override
        public void reportChunkLoadFailure(Throwable t, RegionStorageInfo info, ChunkPos pos) {
            broken++;
        }

        @Override
        public void reportChunkSaveFailure(Throwable t, RegionStorageInfo info, ChunkPos pos) {
            t.printStackTrace();
            check("columns are written", false);
        }
    };
    private static int broken;
    private static final RegionStorageInfo INFO = new RegionStorageInfo("check", Level.OVERWORLD, "poi");

    /** Whether the mod's mixin is woven into the game's class. */
    private static boolean woven() {
        for (var m : PoiManager.class.getDeclaredMethods()) if (m.getName().contains("onlyThese")) return true;
        return false;
    }

    /** The game's class as it stands here, woven or not, which counts the sections it asks. */
    private static class Counted extends PoiManager {
        final Heights heights;
        long asked;

        Counted(Path dir, Heights heights) {
            super(INFO, dir, DataFixers.getDataFixer(), false, RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY), QUIET, heights);
            this.heights = heights;
        }

        @Override
        protected Optional<PoiSection> getOrLoad(long section) {
            asked++;
            return super.getOrLoad(section);
        }
    }

    /** The game's search as it is without this mod. */
    private static final class Game extends Counted {
        Game(Path dir, Heights heights) {
            super(dir, heights);
        }

        // (word for word what the game's method does: the square, and of it what is near enough)
        @Override
        public Stream<PoiRecord> getInRange(Predicate<Holder<PoiType>> type, BlockPos middle, int radius, Occupancy which) {
            int most = radius * radius;
            return getInSquare(type, middle, radius, which).filter(r -> r.getPos().distSqr(middle) <= most);
        }
    }

    private enum Fault { NONE, ABOVE, BELOW, ORDER }

    /** The search of this mod, with a planted fault if one is wanted. */
    private static final class Ours extends Counted {
        final Fault fault;

        Ours(Path dir, Heights heights, Fault fault) {
            super(dir, heights);
            this.fault = fault;
        }

        @Override
        public Stream<PoiRecord> getInRange(Predicate<Holder<PoiType>> type, BlockPos middle, int radius, Occupancy which) {
            if (WOVEN && fault == Fault.NONE) return super.getInRange(type, middle, radius, which);
            int most = radius * radius;
            return getInSquare(PointsWithin.of(type, middle, radius), middle, radius, which).filter(r -> r.getPos().distSqr(middle) <= most);
        }

        @Override
        public Stream<PoiRecord> getInChunk(Predicate<Holder<PoiType>> type, ChunkPos column, Occupancy which) {
            if (WOVEN && fault == Fault.NONE || !(type instanceof PointsWithin p)) return super.getInChunk(type, column, which);
            int lowest = heights.getMinSectionY(), highest = heights.getMaxSectionY(), from = p.from(lowest, highest), to = p.to(lowest, highest);
            if (fault == Fault.BELOW) from++;
            if (fault == Fault.ABOVE) to--;
            if (to < from) return Stream.empty();
            // the game builds its range of sections from the world's height at once and goes through it later
            heights.from = from;
            heights.count = to - from + 1;
            try {
                Stream<PoiRecord> all = super.getInChunk(p.type(), column, which);
                if (fault != Fault.ORDER) return all;
                heights.from = lowest;
                heights.count = highest - lowest + 1;
                List<PoiRecord> l = new ArrayList<>(all.toList());
                Collections.reverse(l);
                return l.stream();
            } finally {
                heights.from = lowest;
                heights.count = highest - lowest + 1;
            }
        }
    }

    private static final boolean WOVEN = woven();

    private record Point(int x, int y, int z, String kind) { }

    private static Holder<PoiType> kind(String name) {
        return BuiltInRegistries.POINT_OF_INTEREST_TYPE.get(Identifier.withDefaultNamespace(name)).orElseThrow();
    }

    private static final Predicate<Holder<PoiType>> ANY = h -> true;

    private static Predicate<Holder<PoiType>> only(String... names) {
        List<Holder<PoiType>> l = Stream.of(names).map(PoiSearchCheck::kind).toList();
        return l::contains;
    }

    /** A folder with these points as the game saves them. */
    private static Path saved(Path dir, List<Point> points, Heights h) throws IOException {
        Files.createDirectories(dir);
        try (Game g = new Game(dir, h)) {
            for (Point p : points) g.add(new BlockPos(p.x, p.y, p.z), kind(p.kind));
            g.flushAll();
            ((SimpleRegionStorage) field(g, "simpleRegionStorage")).synchronize(true).join();   // (closing does not wait for what is still to be written)
        }
        return dir;
    }

    private static String text(PoiRecord r) {
        return r.getPos().toShortString() + " " + r.getPoiType().unwrapKey().orElseThrow().identifier().getPath() + " " + r.getFreeTickets();
    }

    private static Object field(Object of, String name) {
        try {
            var f = SectionStorage.class.getDeclaredField(name);
            f.setAccessible(true);
            return f.get(of);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Which sections are in memory, empty or not, and which columns are to be written. */
    private static String kept(PoiManager m) {
        var all = (Long2ObjectMap<Optional<PoiSection>>) field(m, "storage");
        long sum = 0;
        for (var e : all.long2ObjectEntrySet()) {
            long k = (e.getLongKey() * 4 + (e.getValue().isEmpty() ? 0 : e.getValue().get().isValid() ? 1 : 2)) * 0x9E3779B97F4A7C15L;
            sum += k ^ k >>> 29;
        }
        return Long.toHexString(sum) + " of " + all.size() + ", to write " + new ArrayList<>((LongCollection) field(m, "dirtyChunks"));
    }

    private record Search(BlockPos middle, int radius) { }

    private static int places, searches;

    /** Everything the game asks this search for, and how it answers, as text. */
    private static List<String> answers(PoiManager m, Search q, int turn) {
        List<String> a = new ArrayList<>();
        BlockPos c = q.middle;
        int r = q.radius;
        Predicate<Holder<PoiType>> beds = only("home"), work = only("farmer", "butcher", "librarian", "mason");
        for (var which : PoiManager.Occupancy.values()) {
            List<String> l = m.getInRange(ANY, c, r, which).map(PoiSearchCheck::text).toList();
            if (which == PoiManager.Occupancy.ANY) places += l.size();
            a.addAll(l);
            a.add("; " + m.getCountInRange(work, c, r, which));
        }
        var free = PoiManager.Occupancy.HAS_SPACE;
        // the first five by distance, as somebody who looks for a bed or work asks; those equally far stand in the order they were found
        a.add(m.findAllClosestFirstWithType(beds, p -> p.getX() % 3 != 0, c, r, free).limit(5).map(p -> p.getSecond().toShortString()).toList().toString());
        a.add(m.findAllWithType(work, p -> true, c, r, free).map(p -> p.getSecond().toShortString()).toList().toString());
        a.add(m.findAll(beds, p -> p.getZ() % 2 == 0, c, r, free).toList().toString());
        a.add(m.find(work, p -> true, c, r, free) + " " + m.findClosest(only("meeting"), c, r, free) + " " + m.findClosest(ANY, p -> p.getY() % 2 == 0, c, r, free) + " " + m.findClosestWithType(work, c, r, free));
        a.add(String.valueOf(m.getRandom(ANY, p -> true, free, c, r, RandomSource.create(turn))));
        a.add(String.valueOf(m.take(beds, (h, p) -> p.getX() % 2 == 0, c, r)));
        // a search in a square has no limit up and down and must not get one
        a.add(m.getInSquare(only("nether_portal"), c, r, free).map(PoiSearchCheck::text).toList().toString());
        searches++;
        return a;
    }

    private static Path copy(Path from, Path to) throws IOException {
        Files.createDirectories(to);
        try (Stream<Path> s = Files.list(from)) {
            for (Path p : s.toList()) Files.copy(p, to.resolve(p.getFileName()));
        }
        return to;
    }

    private static int copies;

    /** Both searches over the same folder; how many of the questions got another answer. {@code fresh}: the store is opened anew for each, so that nothing has been read. */
    private static int differ(Path dir, Heights h, List<Search> all, Fault fault, boolean fresh, boolean tell) throws IOException {
        int n = 0;
        Game old = null;
        Ours now = null;
        for (int i = 0; i < all.size(); i++) {
            if (old == null) {
                old = new Game(copy(dir, dir.resolveSibling("copy" + copies++)), new Heights(h.lowest, h.sections));
                now = new Ours(copy(dir, dir.resolveSibling("copy" + copies++)), new Heights(h.lowest, h.sections), fault);
            }
            List<String> a = answers(old, all.get(i), i), b = answers(now, all.get(i), i);
            String x = kept(old), y = kept(now);
            if (!a.equals(b) || !x.equals(y)) {
                if (tell && n < 3) OUT.println("   " + all.get(i) + ": the game " + first(a, b) + ", this mod " + first(b, a) + "; in memory " + x + " / " + y);
                n++;
            }
            if (fresh) {
                old.close();
                now.close();
                old = null;
            }
        }
        if (old != null) {
            old.close();
            now.close();
        }
        return n;
    }

    private static String first(List<String> a, List<String> b) {
        for (int i = 0; i < a.size(); i++) if (i >= b.size() || !a.get(i).equals(b.get(i))) return "[" + i + "] " + a.get(i);
        return "nothing more";
    }

    /** A town of its own: houses on a slope and in the cellars below, with some points high above and deep under it. */
    private static List<Point> town(Random r, int n, int ground, Heights h) {
        String[] kinds = {"home", "home", "home", "home", "farmer", "butcher", "librarian", "mason", "meeting", "beehive", "nether_portal", "lightning_rod"};
        TreeSet<String> had = new TreeSet<>();
        List<Point> l = new ArrayList<>();
        int bottom = h.lowest * 16, top = bottom + h.sections * 16 - 1;
        while (l.size() < n) {
            int x = 5_000_000 + r.nextInt(300) - 150, z = -7_000_000 + r.nextInt(300) - 150;
            int y = switch (r.nextInt(10)) {
                case 0 -> bottom + r.nextInt(3);
                case 1 -> top - r.nextInt(3);
                case 2 -> bottom + r.nextInt(top - bottom + 1);
                default -> ground + (x - 5_000_000) / 6 + r.nextInt(12);
            };
            y = Math.clamp(y, bottom, top);
            if (had.add(x + " " + y + " " + z)) l.add(new Point(x, y, z, kinds[r.nextInt(kinds.length)]));
        }
        return l;
    }

    private static List<Search> around(List<Point> points, Heights h, int n, int[] radii, Random r) {
        List<Search> l = new ArrayList<>();
        int bottom = h.lowest * 16, top = bottom + h.sections * 16 - 1;
        int[] edges = {bottom - 1000, bottom - 49, bottom - 48, bottom - 1, bottom, bottom + 1, bottom + 15, bottom + 16, bottom + 47, bottom + 48, top - 48, top - 47, top - 16, top - 15, top - 1, top, top + 1, top + 48, top + 49, top + 1000};
        for (int i = 0; i < n; i++) {
            Point p = points.get(r.nextInt(points.size()));
            int y = i < edges.length ? edges[i] : p.y + r.nextInt(41) - 20;
            // exactly as far away as the radius, too: the last place that still counts
            int radius = radii[i % radii.length];
            if (i % 7 == 3) l.add(new Search(new BlockPos(p.x, p.y + (i % 2 == 0 ? radius : -radius), p.z), radius));
            else l.add(new Search(new BlockPos(p.x + r.nextInt(31) - 15, y, p.z + r.nextInt(31) - 15), radius));
        }
        return l;
    }

    /** Breaks things in a saved folder: one column's bytes, a section whose list is none, one that says it is not valid any more. */
    private static void damage(Path dir, List<Point> points) throws Exception {
        List<ChunkPos> c = points.stream().map(p -> ChunkPos.containing(new BlockPos(p.x, p.y, p.z))).distinct().sorted(Comparator.comparingLong(ChunkPos::pack)).toList();
        try (SimpleRegionStorage s = new SimpleRegionStorage(INFO, dir, DataFixers.getDataFixer(), false, DataFixTypes.POI_CHUNK)) {
            for (int i = 0; i < c.size(); i++) {
                CompoundTag t = s.read(c.get(i)).join().orElseThrow();
                CompoundTag all = t.getCompoundOrEmpty("Sections");
                if (all.isEmpty()) throw new IllegalStateException("no sections in " + t);
                if (i % 5 == 0) for (String k : all.keySet()) all.getCompoundOrEmpty(k).putBoolean("Valid", false);
                if (i % 5 == 1) all.getCompoundOrEmpty(all.keySet().iterator().next()).putString("Records", "none");
                if (i % 5 == 2) t.remove("DataVersion");
                s.write(c.get(i), t).join();
            }
            s.synchronize(true).join();
        }
        // the bytes of every fourth column of the file
        try (Stream<Path> f = Files.list(dir)) {
            for (Path p : f.filter(o -> o.toString().endsWith(".mca")).toList()) {
                try (RandomAccessFile a = new RandomAccessFile(p.toFile(), "rw")) {
                    for (int i = 0, k = 0; i < 1024; i++) {
                        a.seek(4L * i);
                        int at = a.readInt() >>> 8;
                        if (at == 0 || k++ % 4 != 3) continue;
                        a.seek(4096L * at + 5);
                        for (int j = 0; j < 40; j++) a.write(j * 37);
                    }
                }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("points");
        try {
            run(tmp, args);
        } finally {
            try (Stream<Path> s = Files.walk(tmp)) {
                for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        OUT.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }

    /** The same inside a running game, where the mod's change is woven into the game's class; how many checks failed. */
    public static int within(Path tmp, String[] files) throws Exception {
        if (!WOVEN) throw new IllegalStateException("nothing is woven in here");
        return run(tmp, files);
    }

    /** With the game's log turned off: this check reads broken files on purpose, each with a page of complaints there. */
    private static int run(Path tmp, String[] files) throws Exception {
        bad = 0;
        var before = org.apache.logging.log4j.LogManager.getLogger("net.minecraft").getLevel();
        org.apache.logging.log4j.core.config.Configurator.setLevel("net.minecraft", org.apache.logging.log4j.Level.OFF);
        try {
            return all(tmp, files);
        } finally {
            org.apache.logging.log4j.core.config.Configurator.setLevel("net.minecraft", before);
        }
    }

    private static int all(Path tmp, String[] files) throws Exception {
        OUT.println(WOVEN ? "in the game's loader: the mod's change is woven into the game's class" : "without the game's loader: what the mixin does is done by hand around the game's class");
        int[] usual = {48, 48, 48, 0, 1, 15, 16, 17, 32, 64, 128};
        // heights in sections: a world of scale 8, one of the game's own, one of a metre to a block
        Heights eight = new Heights(-49, 176), own = new Heights(-4, 24), metre = new Heights(-700, 1250);
        Heights[] worlds = {eight, own, metre};
        String[] names = {"world of scale 8, 176 sections", "ordinary world, 24 sections", "metre world, 1250 sections"};
        for (int i = 0; i < worlds.length; i++) {
            Heights h = worlds[i];
            Random r = new Random(11 + i);
            List<Point> t = town(r, 400, i == 1 ? 70 : -640, h);
            Path dir = saved(tmp.resolve("town" + i), t, h);
            places = searches = 0;
            int d = differ(dir, h, around(t, h, i == 2 ? 30 : 120, usual, r), Fault.NONE, false, true);
            check(names[i] + ": the same places in the same order, " + d + " of " + searches / 2 + " questions differ", d == 0);
            check(names[i] + ": there was something to find, " + places + " places", places > 300);
            int n = differ(dir, h, around(t, h, 25, new int[]{48, 16, 1}, r), Fault.NONE, true, true);
            check(names[i] + ": columns read from the disk by the search itself, " + n + " of 25 questions differ", n == 0);
        }
        // a radius larger than the world is high
        Heights low = new Heights(-2, 5);
        List<Point> t = town(new Random(3), 200, 10, low);
        Path dir = saved(tmp.resolve("low"), t, low);
        int n = differ(dir, low, around(t, low, 40, new int[]{100, 300}, new Random(4)), Fault.NONE, false, true);
        check("a radius larger than the world is high: " + n + " differ", n == 0);

        Path hurt = copy(tmp.resolve("town0"), tmp.resolve("hurt"));
        List<Point> town = town(new Random(11), 400, -640, eight);
        damage(hurt, town);
        broken = 0;
        n = differ(hurt, eight, around(town, eight, 60, usual, new Random(6)), Fault.NONE, false, true) + differ(hurt, eight, around(town, eight, 15, new int[]{48}, new Random(7)), Fault.NONE, true, true);
        check("broken columns and sections: " + n + " differ, " + broken + " times a column could not be read", n == 0 && broken > 0);

        for (Fault f : new Fault[]{Fault.ABOVE, Fault.BELOW, Fault.ORDER}) {
            n = differ(tmp.resolve("town0"), eight, around(town, eight, 60, usual, new Random(5)), f, false, false);
            check("planted fault " + f + " is found, " + n + " of 60 questions", n > 0);
        }
        for (String file : files) {
            List<Point> p = new ArrayList<>();
            for (String l : Files.readAllLines(Path.of(file))) {
                String[] q = l.split(" ");
                if (!q[0].equals("who")) p.add(new Point(Integer.parseInt(q[0]), Integer.parseInt(q[1]), Integer.parseInt(q[2]), q[3]));
            }
            Heights h = new Heights(Math.min(-49, p.stream().mapToInt(o -> o.y >> 4).min().orElse(0)), 176);
            Path d = saved(tmp.resolve("file" + copies), p, h);
            List<Search> s = new ArrayList<>();
            // from beside the beds and places of work, as those do who live there, and from so far below and above them that only the last sections hold any
            for (int i = 0; i < p.size(); i += 3) s.add(new Search(new BlockPos(p.get(i).x, p.get(i).y + (i % 2 == 0 ? 0 : i % 4 == 1 ? -40 - i % 9 : 40 + i % 9), p.get(i).z), 48));
            places = 0;
            n = differ(d, h, s, Fault.NONE, false, true);
            int found = places, f = differ(d, h, s, Fault.ABOVE, false, false), o = differ(d, h, s, Fault.ORDER, false, false);
            check(Path.of(file).getFileName() + ", " + p.size() + " points: " + n + " of " + s.size() + " questions differ, " + found + " places found; planted: a section too few above " + f + ", another order " + o, n == 0 && f > 0 && o > 0);
        }
        time(tmp.resolve("town0"), eight, town, "176 sections");
        time(tmp.resolve("town1"), own, town(new Random(12), 400, 70, own), "24 sections");
        return bad;
    }

    /**
     * What one look for a bed costs in processor time, once everything is in memory: told, not judged. But the mod's way has to ask fewer sections, or it was
     * the game's own that stood on both sides of all the questions above.
     */
    private static void time(Path dir, Heights h, List<Point> town, String name) throws IOException {
        Function<Fault, Counted> open = f -> {
            try {
                Path p = copy(dir, dir.resolveSibling("copy" + copies++));
                return f == null ? new Game(p, new Heights(h.lowest, h.sections)) : new Ours(p, new Heights(h.lowest, h.sections), f);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        };
        var clock = java.lang.management.ManagementFactory.getThreadMXBean();
        double[] ms = new double[2];
        long[] asked = new long[2];
        try (Counted old = open.apply(null); Counted now = open.apply(Fault.NONE)) {
            Counted[] both = {old, now};
            int rounds = 400;
            for (int turn = 0; turn < 4; turn++) for (int k = 0; k < 2; k++) {
                long a = both[k].asked, from = clock.getCurrentThreadCpuTime();
                for (int i = 0; i < rounds; i++) {
                    Point p = town.get(i * 7 % town.size());
                    both[k].findAllClosestFirstWithType(only("home"), o -> true, new BlockPos(p.x, p.y, p.z), 48, PoiManager.Occupancy.HAS_SPACE).limit(5).toList();
                }
                ms[k] = (clock.getCurrentThreadCpuTime() - from) / 1e6 / rounds;
                asked[k] = (both[k].asked - a) / rounds;
            }
        }
        OUT.printf(java.util.Locale.ROOT, "%s: one look for a bed asks %d sections before and %d now, %.3f ms and %.3f ms of processor time%n", name, asked[0], asked[1], ms[0], ms[1]);
        // 48 blocks up and down reach at most seven sections of each column
        check(name + ": the mod's way really is the one that was asked", asked[0] == 81L * h.sections && asked[1] <= 81 * 7);
    }
}
