package com.github.xandergos.terraindiffusionmc.weather.planet;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipeline;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.stream.Stream;

/**
 * The climate files of a planet world ({@link GcmService}), on the real planet of a seed: what they are at the first start
 * and after closing and opening, and that a lost one comes back as it was. {@code GcmFilesCheck <folder> <seed> <part>...}:
 * <ul>
 * <li>{@code life}: first start, closed, opened, closed; the others need its files
 * <li>{@code state}, {@code climate}, {@code boundary}, {@code all}: that file cut short, or all three
 * <li>{@code old}: all three lost in a world of 50 days
 * <li>{@code close}: closed while the climatology is made again, then opened
 * <li>{@code again}: opens the world of {@code climate} as it was left (after a run that was killed while it wrote)
 * </ul>
 * Each spin-up is 400 model days, minutes on a busy machine.
 */
public final class GcmFilesCheck {
    private static final String[] FILES = {"boundary.bin", "climatology.bin", "state.bin"};
    private static final int B = 0, C = 1, S = 2;
    private static Path root;
    private static long seed;
    private static int bad;

    public static void main(String[] a) throws Exception {
        root = Path.of(a[0]);
        seed = Long.parseLong(a[1]);
        Object loader = net.fabricmc.loader.api.FabricLoader.getInstance();
        Method m = loader.getClass().getDeclaredMethod("setGameDir", Path.class);
        m.setAccessible(true);
        m.invoke(loader, Path.of(System.getProperty("game", root.resolve("game").toString())));   // (with the models' configuration in it)
        WorldPlanet.set(WorldPlanet.defaultFor(ContinentSize.EARTH, 8), ContinentSize.EARTH, 8);
        planet();
        for (String part : a.length > 2 ? Arrays.copyOfRange(a, 2, a.length) : new String[]{"life", "state", "climate", "boundary", "all", "old", "close"}) {
            long t = System.nanoTime();
            System.out.println("-- " + part);
            switch (part) {
                case "life" -> life();
                case "state" -> state();
                case "climate" -> climate();
                case "boundary" -> boundary();
                case "all" -> all();
                case "old" -> old();
                case "close" -> close();
                case "again" -> again();
                default -> throw new IllegalArgumentException(part);
            }
            System.out.printf("   %.0f s%n", (System.nanoTime() - t) / 1e9);
        }
        System.out.println(bad == 0 ? "ALL PASS" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    /** Gives the service the planet of the seed, without the terrain models: only the climate map is asked. */
    private static void planet() throws Exception {
        Field u = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        u.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) u.get(null);
        Object provider = unsafe.allocateInstance(LocalTerrainProvider.class), pipeline = unsafe.allocateInstance(WorldPipeline.class);
        Method of = Class.forName(WorldPipeline.class.getName() + "$Conditioning").getDeclaredMethod("of", long.class, ContinentSize.class, boolean.class);
        of.setAccessible(true);
        set(pipeline, "conditioning", of.invoke(null, seed, ContinentSize.EARTH, true));
        set(provider, "pipeline", pipeline);
        Field f = LocalTerrainProvider.class.getDeclaredField("INSTANCE");
        f.setAccessible(true);
        f.set(null, provider);
    }

    private static void set(Object o, String field, Object v) throws ReflectiveOperationException {
        Field f = o.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(o, v);
    }

    /** The files after the first start, after closing and after opening and closing once more, for the other parts. */
    private static void life() throws Exception {
        Path w = world("life", null);
        open(w, 0);
        keep(w, "first");
        goOn(6000);
        GcmService.stop();
        keep(w, "closed");
        open(w, 6000);
        goOn(12000);
        GcmService.stop();
        keep(w, "opened");
        check("boundary and climatology stay as they were made", same("first", "opened", B) && same("first", "opened", C));
        check("the weather went on", !same("first", "closed", S) && !same("closed", "opened", S));
    }

    private static void state() throws Exception {
        Path w = world("state", "closed");
        cut(w, S, 0.5);
        open(w, 6000);
        check("cut state: the climatology and the boundary are left alone", same(w, "first", C) && same(w, "first", B));
        check("cut state: rain is corrected at once", rain());
        // (it then goes on from there; a world that was closed and opened in between has taken a step more at each opening)
        check("cut state: spun up again to the very state of the first start", same(w, "first", S));
        goOn(12000);
        GcmService.stop();
        check("cut state: the weather went on and was kept", !same(w, "first", S));
        clean(w);
    }

    private static void climate() throws Exception {
        Path w = world("climate", "closed");
        cut(w, C, 0.5);
        open(w, 6000);
        check("cut climatology: the weather goes on at once, the rain uncorrected", !rain());
        long one = heap();
        goOn(12000);
        await("climatology", GcmFilesCheck::rain);
        System.out.printf("   memory: %d MB while two models run, %d MB with one%n", one, heap());
        check("cut climatology: made again as it was", same(w, "first", C));
        GcmService.stop();
        check("cut climatology: the running weather did not notice", same(w, "opened", S) && same(w, "first", B));
        clean(w);
    }

    private static void boundary() throws Exception {
        Path w = world("boundary", "closed");
        cut(w, B, 0.5);
        open(w, 6000);
        check("cut boundary: built again as it was", same(w, "first", B) && rain());
        goOn(12000);
        GcmService.stop();
        check("cut boundary: climatology and weather did not notice", same(w, "opened", S) && same(w, "first", C));
        clean(w);
    }

    private static void all() throws Exception {
        Path w = world("all", "closed");
        for (int i = 0; i < 3; i++) cut(w, i, 0);
        open(w, 6000);
        check("all three empty: boundary and climatology as they were", same(w, "first", B) && same(w, "first", C) && rain());
        check("all three empty: spun up again to the very state of the first start", same(w, "first", S));
        goOn(12000);
        GcmService.stop();
        clean(w);
    }

    private static void old() throws Exception {
        Path w = world("old", null);
        open(w, 50 * 24000L);
        check("a world of 50 days without files: the weather is there first", !rain());
        await("climatology", GcmFilesCheck::rain);
        check("a world of 50 days without files: the climatology is that of its first day", same(w, "first", C));
        check("a world of 50 days: the weather is not that of the first day", !same(w, "first", S));
        GcmService.stop();
        clean(w);
    }

    private static void close() throws Exception {
        Path w = world("close", "closed");
        Files.delete(w.resolve(FILES[C]));
        Files.write(w.resolve(FILES[C] + ".tmp"), new byte[1000]);
        open(w, 6000);
        Thread.sleep(3000);
        long t = System.nanoTime();
        GcmService.stop();
        System.out.printf("   closing took %d ms%n", (System.nanoTime() - t) / 1_000_000);
        check("closed at work: no climatology and nothing beside it", !Files.exists(w.resolve(FILES[C])));
        clean(w);
        check("closed at work: its thread is gone", Thread.getAllStackTraces().keySet().stream().noneMatch(x -> x.getName().startsWith("td-weather-gcm")));
        open(w, 6000);
        await("climatology", GcmFilesCheck::rain);
        check("closed at work: made at the next start", same(w, "first", C));
        GcmService.stop();
        clean(w);
    }

    private static void again() throws Exception {
        Path w = root.resolve("climate").resolve("terrain-diffusion").resolve("gcm");
        try (Stream<Path> l = Files.list(w)) {
            for (Path p : l.sorted().toList()) System.out.println("   found " + p.getFileName() + " " + Files.size(p));
        }
        boolean closed = same(w, "closed", S), opened = same(w, "opened", S);
        check("after a kill: the weather is that of a whole save", closed || opened);
        open(w, closed ? 6000 : 12000);
        await("climatology", GcmFilesCheck::rain);
        check("after a kill: the climatology is whole and as it was", same(w, "first", C) && same(w, "first", B));
        goOn(closed ? 12000 : 18000);
        GcmService.stop();
        if (closed) check("after a kill: the weather as in a world never hurt", same(w, "opened", S));
        clean(w);
    }

    // ---- the service, as a world runs it ----

    private static void open(Path w, long clock) throws Exception {
        GcmService.start(w.getParent().getParent(), seed);
        GcmService.tick(clock);
        await("model", () -> GcmService.view() != null);
        goOn(clock);
    }

    /** Sets the clock and waits until the model is ahead of it by what it wants to be. */
    private static void goOn(long clock) throws Exception {
        GcmService.tick(clock);
        double day = com.github.xandergos.terraindiffusionmc.weather.Season.dayIndex(clock) + com.github.xandergos.terraindiffusionmc.weather.Season.dayFraction(clock);
        await("clock", () -> snapshot().days() >= day + GcmService.LEAD_DAYS);
    }

    private static GcmSnapshot snapshot() {
        return (GcmSnapshot) of("next");
    }

    private static boolean rain() {
        return of("climPrecip") != null;
    }

    private static Object of(String field) {
        try {
            Field i = GcmService.class.getDeclaredField("INSTANCE"), f = GcmService.class.getDeclaredField(field);
            i.setAccessible(true);
            f.setAccessible(true);
            return f.get(i.get(null));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void await(String what, java.util.function.BooleanSupplier s) throws Exception {
        long end = System.nanoTime() + 1_500_000_000_000L;
        while (!s.getAsBoolean()) {
            if (String.valueOf(of("status")).startsWith("failed")) throw new IllegalStateException(GcmService.describe());
            if (System.nanoTime() > end) throw new IllegalStateException(what + " did not come: " + GcmService.describe());
            Thread.sleep(50);
        }
    }

    private static long heap() {
        for (int i = 0; i < 3; i++) System.gc();
        return (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20;
    }

    // ---- the files ----

    private static Path world(String name, String from) throws IOException {
        Path w = root.resolve(name).resolve("terrain-diffusion").resolve("gcm");
        Files.createDirectories(w);
        try (Stream<Path> l = Files.list(w)) {
            for (Path p : l.toList()) Files.delete(p);
        }
        if (from != null) for (String f : FILES) Files.copy(root.resolve(from).resolve(f), w.resolve(f));
        return w;
    }

    private static void keep(Path w, String as) throws Exception {
        Path k = Files.createDirectories(root.resolve(as));
        for (String f : FILES) {
            byte[] b = Files.readAllBytes(w.resolve(f));
            Files.write(k.resolve(f), b);
            System.out.println("   " + as + " " + f + " " + b.length + " " + HexFormat.of().formatHex(java.security.MessageDigest.getInstance("MD5").digest(b)));
        }
    }

    private static void cut(Path w, int file, double part) throws IOException {
        byte[] b = Files.readAllBytes(w.resolve(FILES[file]));
        Files.write(w.resolve(FILES[file]), Arrays.copyOf(b, (int) (b.length * part)));
    }

    private static boolean same(String a, String b, int file) throws IOException {
        return Files.mismatch(root.resolve(a).resolve(FILES[file]), root.resolve(b).resolve(FILES[file])) < 0;
    }

    private static boolean same(Path w, String as, int file) throws IOException {
        return Files.exists(w.resolve(FILES[file])) && Files.mismatch(w.resolve(FILES[file]), root.resolve(as).resolve(FILES[file])) < 0;
    }

    private static void clean(Path w) throws IOException {
        try (Stream<Path> l = Files.list(w)) {
            check("nothing unfinished is left", l.noneMatch(p -> p.toString().endsWith(".tmp")));
        }
    }

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    private GcmFilesCheck() {
    }
}
