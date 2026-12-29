package com.github.xandergos.terraindiffusionmc.world;

import java.lang.reflect.Modifier;
import java.net.URL;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * For the checks: which versions of its features the world of a check has. A holder starts at what its class says, and not every one starts at today's, so
 * a check that lays land prints this line first: whoever reads its result sees which land it was.
 */
public final class WorldFeatures {
    private WorldFeatures() {
    }

    /** The features with a version of their own, by the name it is saved under: the classes World... beside {@link FeatureVersions}, so that none is forgotten. */
    public static Map<String, Class<?>> all() throws Exception {
        Map<String, Class<?>> all = new TreeMap<>();
        // (every folder and jar of the class path that holds some of them: a check may have changed classes laid before the others)
        String name = FeatureVersions.class.getPackageName(), dir = name.replace('.', '/');
        for (URL u : Collections.list(WorldFeatures.class.getClassLoader().getResources(dir))) {
            boolean jar = u.getProtocol().equals("jar");
            try (FileSystem in = jar ? FileSystems.newFileSystem(u.toURI(), Map.of()) : null; Stream<Path> files = Files.list(jar ? in.getPath("/" + dir) : Path.of(u.toURI()))) {
                for (Path f : files.toList()) add(all, f.getFileName().toString());
            }
        }
        if (!all.containsKey(WorldFalls.KEY)) throw new IllegalStateException("the features are not to be found: " + all.keySet());
        return all;
    }

    private static void add(Map<String, Class<?>> all, String file) throws Exception {
        if (!file.matches("World\\w+\\.class")) return;
        String n = file.substring(0, file.length() - 6);
        Class<?> c = Class.forName(FeatureVersions.class.getPackageName() + "." + n, false, WorldFeatures.class.getClassLoader());
        String key = Stream.of(c.getFields()).anyMatch(k -> k.getName().equals("KEY")) ? (String) c.getField("KEY").get(null) : n.substring(5).toLowerCase(Locale.ROOT);
        if (Stream.of(c.getMethods()).anyMatch(m -> m.getName().equals("version") && m.getParameterCount() == 0 && Modifier.isStatic(m.getModifiers()))) all.put(key, c);
        else if (Stream.of(c.getFields()).anyMatch(k -> k.getName().endsWith("KEY")) && c != WorldSlopes.class && c != WorldDunes.class && c != WorldPatches.class)
            throw new IllegalStateException(n + " keeps a version, and this check does not know how to read it");
    }

    /** The versions that hold now. */
    public static Map<String, Integer> versions() throws Exception {
        Map<String, Integer> v = new TreeMap<>();
        for (var e : all().entrySet()) v.put(e.getKey(), (Integer) e.getValue().getMethod("version").invoke(null));
        v.put("hill_relief", WorldSlopes.hills() ? 1 : 0);
        v.put("talus", WorldSlopes.talus() ? 1 : 0);
        v.put(WorldDunes.KEY, WorldDunes.grown() ? 1 : 0);
        v.put(WorldPatches.KEY, WorldPatches.on() ? 1 : 0);
        return v;
    }

    /** The features that do not stand at the version a new world gets, as far as their holders name one. */
    public static List<String> behind() throws Exception {
        List<String> b = new ArrayList<>();
        for (var e : all().entrySet()) {
            if (Stream.of(e.getValue().getFields()).noneMatch(k -> k.getName().equals("CURRENT"))) continue;
            Object is = e.getValue().getMethod("version").invoke(null), today = e.getValue().getField("CURRENT").get(null);
            if (!is.equals(today)) b.add(e.getKey() + " " + is + " (" + today + ")");
        }
        return b;
    }

    /** The same in one line, as name=version. */
    public static String line(Map<String, Integer> versions) {
        return versions.toString().replaceAll("[{} ]", "");
    }

    /** Prints how many there are, each with its version, and which are not today's: a list that is too short is to be seen at a glance. */
    public static void print(String world) throws Exception {
        Map<String, Integer> v = versions();
        System.out.println(v.size() + " features found, with their versions, " + world + ": " + line(v));
        System.out.println("  of these not at today's: " + (behind().isEmpty() ? "none" : String.join(", ", behind())));
    }
}
