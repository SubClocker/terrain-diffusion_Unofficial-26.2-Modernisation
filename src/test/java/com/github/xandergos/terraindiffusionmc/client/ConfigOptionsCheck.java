package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.client.settings.OptionTexts;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption.Kind;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption.Mark;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption.Page;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption.When;
import com.github.xandergos.terraindiffusionmc.config.OptionsFile;
import com.github.xandergos.terraindiffusionmc.config.ServerOptions;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.world.WorldOptions;
import com.google.gson.JsonParser;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Self-checking test (part of Gradle's {@code check}; it runs from the project's folder): every option of the
 * mod is described, has its place on a page of the settings screen and its texts, and the options files keep what a
 * player has written into them. With the argument {@code wiki} it writes the wiki's page of all settings from the same
 * descriptions instead; the check fails when that page is out of date.
 */
public final class ConfigOptionsCheck {
    private static final String FILE = "terrain-diffusion-mc.properties", K = OptionTexts.K;
    private static final Path TEMPLATE = Path.of("src/main/resources/" + FILE), WIKI = Path.of("wiki/All-Settings.md"),
            LANG = Path.of("src/main/resources/assets/terrain-diffusion-mc/lang/en_us.json");
    private static final Map<String, String> TEXTS = new LinkedHashMap<>();
    private static int bad, good;

    private static void ok(boolean right, String what) {
        if (right) {
            good++;
            return;
        }
        bad++;
        System.out.println("FAIL " + what);
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("td-options");
        System.setProperty("terrain-diffusion.config", dir.toString());   // where the options' files are kept
        Path quiet = Files.writeString(Files.createTempFile("td-log", ".xml"), "<Configuration status=\"ERROR\"><Loggers><Root level=\"off\"/></Loggers></Configuration>");
        System.setProperty("log4j2.configurationFile", quiet.toString());   // (the game's own would write a log here)
        JsonParser.parseString(Files.readString(LANG)).getAsJsonObject().entrySet().forEach(e -> TEXTS.put(e.getKey(), e.getValue().getAsString()));
        TEXTS.put("options.on", "On");
        TEXTS.put("options.off", "Off");
        Language.inject(new Language() {
            @Override
            public String getOrDefault(String key, String dflt) {
                return TEXTS.getOrDefault(key, dflt);
            }

            @Override
            public boolean has(String key) {
                return TEXTS.containsKey(key);
            }

            @Override
            public boolean isDefaultRightToLeft() {
                return false;
            }

            @Override
            public FormattedCharSequence getVisualOrder(FormattedText text) {
                return FormattedCharSequence.EMPTY;
            }
        });
        if (args.length > 0 && args[0].equals("wiki")) {
            Files.writeString(WIKI, wiki());
            System.out.println("written: " + WIKI);
            return;
        }
        descriptions();
        readers();
        creationScreen();
        saved();
        texts();
        values();
        serverFile(dir.resolve(FILE));
        clientFile(dir.resolve("terrain-diffusion-mc-client.properties"));
        lines();
        ok(Files.exists(WIKI) && Files.readString(WIKI).replace("\r\n", "\n").equals(wiki()), WIKI + " is out of date: write it anew with gradlew configOptionsCheck --args=wiki");
        int n = ServerOptions.all().size(), c = ClientOptions.all().size(), w = WorldOptions.all().size();
        System.out.println(n + " options of the server's file, " + c + " of the player's, " + w + " of a world; " + good + " checks right, " + bad + " wrong" + (bad == 0 ? ": PASS" : ""));
        try (Stream<Path> made = Files.walk(dir)) {
            for (Path p : made.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
        }
        Files.deleteIfExists(quiet);
        System.exit(bad == 0 ? 0 : 1);
    }

    static List<ConfigOption> all() {
        List<ConfigOption> all = new ArrayList<>();
        ClientOptions.all().forEach(e -> all.add(e.option()));
        all.addAll(ServerOptions.all());
        WorldOptions.all().forEach(e -> all.add(e.option()));
        return all;
    }

    // ---- nothing is forgotten ----

    /** The template and the descriptions have the same options with the same defaults, the player's settings start at theirs. */
    private static void descriptions() throws IOException {
        Properties template = OptionsFile.read(TEMPLATE);
        for (String key : template.stringPropertyNames()) ok(ServerOptions.get(key) != null, key + " is in the file's template but not in ServerOptions: it has no place on a page");
        for (ConfigOption o : ServerOptions.all()) {
            String t = template.getProperty(o.key);
            ok(t != null, o.key + " is in ServerOptions but not in the file's template");
            if (t != null) ok(t.trim().equals(o.def), o.key + " has the default " + t + " in the template and " + o.def + " in ServerOptions");
        }
        for (ClientOptions.Entry e : ClientOptions.all())
            ok(e.get().get().equals(e.option().def), e.option().key + " starts at " + e.get().get() + " in ClientSettings and has the default " + e.option().def + " in ClientOptions");
        Set<String> keys = new HashSet<>();
        for (ConfigOption o : all()) ok(keys.add(o.key), o.key + " is there twice");
    }

    /** Every key the code reads is described. */
    private static void readers() throws IOException {
        Pattern read = Pattern.compile("\\bread(?:String|Boolean|Double|Int|Switch)\\(\\s*\"([^\"]+)\"");
        int found = 0;
        for (Path p : java("src/main/java", "src/client/java")) {
            Matcher m = read.matcher(Files.readString(p));
            while (m.find()) {
                found++;
                ok(ServerOptions.get(m.group(1)) != null, p.getFileName() + " reads " + m.group(1) + ", which is not in ServerOptions");
            }
        }
        ok(found > 60, "only " + found + " readers found: is the pattern still right?");
    }

    /** Every choice of the world creation screen is on the page of the open world. */
    private static void creationScreen() throws IOException {
        Map<String, String> known = new LinkedHashMap<>();
        for (String s : new String[]{"WorldScaleSelectionState scale", "AzonalBiomeToggles switched_off", "WorldRivers rivers", "ContinentSize continents", "WorldPlanet planet",
                "WorldCalendar month", "WorldFarming farming", "WorldBiomes biome_borders", "WorldFlora flora", "WorldDeadwood dead_wood", "WorldStructures structures", "WorldSprings hot_springs"}) {
            known.put(s.substring(0, s.indexOf(' ')), "world." + s.substring(s.indexOf(' ') + 1));
        }
        String screen = Files.readString(Path.of("src/client/java/com/github/xandergos/terraindiffusionmc/client/WorldScaleSettingsScreen.java"));
        Matcher m = Pattern.compile("(\\w+)\\.setPending\\w*\\(").matcher(screen);
        int found = 0;
        while (m.find()) {
            found++;
            String key = known.get(m.group(1));
            ok(key != null && WorldOptions.get(key) != null, "the world creation screen sets " + m.group(1) + ", which is not in WorldOptions (or not in this check's list)");
        }
        ok(found >= known.size(), "only " + found + " choices found on the world creation screen");
    }

    /** Every plain choice a world keeps with it (a yes or no, or a word) is on that page too, also when only a command changes it. */
    private static void saved() throws IOException {
        Map<String, String> known = Map.of("rivers", "world.rivers", "continent_size", "world.continents", "farming", "world.farming", "mode", "world.sun",
                "maps_show_all", "world.explorer_villages", "explicit_scale", "");   // (the last is no choice)
        Pattern field = Pattern.compile("Codec\\.(?:BOOL|STRING)\\.(?:optionalFieldOf|fieldOf)\\(\"(\\w+)\"");
        int found = 0;
        for (Path p : java("src/main/java")) {
            String s = Files.readString(p);
            if (!s.contains("extends SavedData")) continue;
            Matcher m = field.matcher(s);
            while (m.find()) {
                found++;
                String key = known.get(m.group(1));
                ok(key != null && (key.isEmpty() || WorldOptions.get(key) != null), p.getFileName() + " keeps " + m.group(1) + " with the world, which is not in WorldOptions (or not in this check's list)");
            }
        }
        ok(found >= known.size(), "only " + found + " choices kept with worlds found");
    }

    private static List<Path> java(String... roots) throws IOException {
        List<Path> all = new ArrayList<>();
        for (String r : roots) try (Stream<Path> s = Files.walk(Path.of(r))) {
            s.filter(p -> p.toString().endsWith(".java")).forEach(all::add);
        }
        return all;
    }

    /** Every option, page and heading has its texts, and no text is left over. */
    private static void texts() throws IOException {
        Set<String> used = new HashSet<>();
        for (Page p : Page.values()) for (String s : new String[]{"", ".tooltip", ".tab"}) need(used, "page." + p.id() + s);
        for (ConfigOption o : all()) {
            need(used, o.key);
            need(used, o.key + ".tooltip");
            if (!o.section().isEmpty()) need(used, "section." + o.section());
            String tip = TEXTS.getOrDefault(K + o.key + ".tooltip", "");
            ok(tip.length() <= 520, o.key + ": its tooltip is too long to fit on a small screen (" + tip.length() + " letters)");
            List<String> values = o.isNumber() ? List.of(o.write(o.lo), o.write(o.hi), o.def) : o.choices;
            for (String v : values) {
                used.add(K + o.key + "." + v);
                String s = OptionTexts.value(o, v).getString();
                ok(!s.isBlank() && !s.contains("terrain-diffusion"), o.key + ": no words for " + v);
                ok(s.length() <= 28, o.key + ": the words for " + v + " are too long for its button: " + s);
            }
        }
        StringBuilder sources = new StringBuilder();
        for (Path p : java("src/client/java")) sources.append(Files.readString(p));
        for (String k : TEXTS.keySet()) {
            if (!k.startsWith(K) || used.contains(k)) continue;
            String s = k.substring(K.length());
            // (its texts stay while it is not offered)
            if (!ClientSettings.WORLD_CURVE_OFFERED && s.matches("world_curve(\\..*)?|section\\.horizon")) continue;
            ok(sources.indexOf('"' + s + '"') >= 0 || s.matches("page\\.overview(\\..*)?|counts|(when|waits|counts)\\..*"), "the text " + k + " belongs to no option and is not used");
        }
        for (When w : When.values()) need(used, "when." + w.name().toLowerCase(java.util.Locale.ROOT));
    }

    private static void need(Set<String> used, String key) {
        used.add(K + key);
        ok(!TEXTS.getOrDefault(K + key, "").isBlank(), "no text " + K + key);
    }

    // ---- values ----

    /** Another value than this one that the option may have, or null. */
    private static String other(ConfigOption o, String than) {
        if (o.kind == Kind.TEXT) return than.equals("abc") ? "abd" : "abc";
        if (!o.isNumber()) return o.choices.stream().filter(v -> !v.equals(than)).findFirst().orElse(null);
        double at = ConfigOption.parse(than), step = o.step > 0 ? o.step : 1;
        return o.write(at + step <= o.hi ? at + step : at - step >= o.lo ? at - step : (o.lo + at) / 2);
    }

    private static void values() {
        for (ConfigOption o : all()) {
            ok(Objects.equals(o.check(o.def), o.def), o.key + " may not have its own default");
            ok(o.same(o.clean(o.def), o.def) && o.isDefault(null), o.key + ": its default is not read as such");
            if (o.isNumber()) {
                ok(o.check(o.write(o.lo)) != null && o.check(o.write(o.hi)) != null, o.key + " may not have its own bounds");
                ok(o.check(o.write(o.hi + 1)) == null && o.check(o.write(o.lo - 1)) == null, o.key + " may go past its bounds");
                ok(o.same(o.clean(o.write(o.hi + 1)), o.write(o.hi)), o.key + ": a value past its bounds is not read as the bound");
                if (o.step > 0) {
                    double n = (o.hi - o.lo) / o.step, d = (ConfigOption.parse(o.def) - o.lo) / o.step;
                    ok(Math.abs(n - Math.rint(n)) < 1e-6 && Math.abs(d - Math.rint(d)) < 1e-6, o.key + ": its bounds and its default are not on the steps of its slider");
                }
            }
            if (o.kind != Kind.TEXT) for (String s : new String[]{"", "nonsense", "1\n2", "NaN", "1e999"})
                ok(o.check(s) == null, o.key + " may be \"" + s + "\"");
        }
    }

    // ---- the files ----

    /** A player's file with everything changed, comments and keys of its own: read, changed through the options, read again. */
    private static void serverFile(Path file) throws IOException {
        // an old file: without the newest option, odd spacing, one key of another version and one written twice
        Map<String, String> own = new LinkedHashMap<>();
        StringBuilder old = new StringBuilder("# my own notes \u00e4\r\n! and more\r\n\r\nof.another.version = keep me \\\r\n    over two lines\r\n");
        String missing = "water.surf_push";
        for (ConfigOption o : ServerOptions.all()) {
            if (o.key.equals(missing)) continue;
            String v = other(o, o.def);
            own.put(o.key, v == null ? o.def : v);
            old.append("# why I set this\r\n  ").append(o.key).append(own.size() % 2 == 0 ? " = " : ":").append(own.get(o.key)).append("\r\n");
        }
        old.append("trees.seeding=true\r\ntrees.seeding=false\r\n");
        own.put("trees.seeding", "false");
        Files.writeString(file, old, StandardCharsets.ISO_8859_1);

        for (String key : own.keySet()) {
            ok(TerrainDiffusionConfig.saved(key).equals(own.get(key)), key + ": the player's " + own.get(key) + " was read as " + TerrainDiffusionConfig.saved(key));
            ok(TerrainDiffusionConfig.active(key).equals(own.get(key)), key + ": the player's value does not count at the start");
        }
        String text = Files.readString(file, StandardCharsets.ISO_8859_1);
        ok(text.startsWith(old.toString()), "completing a file changed what was in it");
        ok(text.contains(missing + "=" + ServerOptions.get(missing).def), "the option new in this version was not added");
        ok(text.indexOf("# Surf: how far") > 0, "the new option was added without its comment");
        ok(!text.replace("\r\n", "").contains("\n"), "the file's line ends were mixed");

        // looking at the options, and saving each as it is, leaves the file as it is, letter for letter; so does saving "On" as "true"
        byte[] exact = Files.readAllBytes(file);
        com.github.xandergos.terraindiffusionmc.config.OptionsNet.savedNow();
        com.github.xandergos.terraindiffusionmc.config.OptionsNet.activeNow();
        Map<String, String> same = new LinkedHashMap<>(own);
        same.replaceAll((k, v) -> ServerOptions.get(k).clean(v));
        TerrainDiffusionConfig.change(same);
        ok(java.util.Arrays.equals(exact, Files.readAllBytes(file)), "saving the server's options without a change changed the file");

        // each option changed back to its default, one by one: nothing else moves, and it counts when it says so
        for (ConfigOption o : ServerOptions.all()) {
            if (o.key.equals(missing)) continue;
            Properties before = OptionsFile.read(file);
            List<String> comments = comments(file);
            TerrainDiffusionConfig.set(o.key, o.def);
            Properties after = OptionsFile.read(file);
            boolean may = o.changeable();
            ok(after.getProperty(o.key).trim().equals(may ? o.def : own.get(o.key)), o.key + ": not written as asked");
            before.remove(o.key);
            after.remove(o.key);
            ok(before.equals(after), o.key + ": writing it changed another option");
            ok(comments.equals(comments(file)), o.key + ": writing it changed a comment");
            boolean now = may && (o.when == When.AT_ONCE || o.when == When.NEW_CHUNKS);
            ok(o.same(TerrainDiffusionConfig.active(o.key), now ? o.def : own.get(o.key)), o.key + " counts " + (now ? "not at once" : "too early"));
        }
        ok(OptionsFile.read(file).getProperty("of.another.version").equals("keep me over two lines"), "a key of another version was lost");
        int land = TerrainDiffusionConfig.landVersion();
        TerrainDiffusionConfig.worldOpens();
        for (ConfigOption o : ServerOptions.all()) {
            if (o.key.equals(missing) || !o.changeable()) continue;
            ok(o.same(TerrainDiffusionConfig.active(o.key), o.when == When.RESTART ? own.get(o.key) : o.def), o.key + ": wrong value after a world was opened");
        }
        ok(TerrainDiffusionConfig.landVersion() == land + 1, "the land is not worked out anew although its options changed");
        TerrainDiffusionConfig.worldOpens();
        ok(TerrainDiffusionConfig.landVersion() == land + 1, "the land is worked out anew although nothing changed");
        ok(TerrainDiffusionConfig.landscapeEvolution() == Boolean.parseBoolean(ServerOptions.get("worldgen.landscape_evolution").def), "landscapeEvolution() kept the old value");

        // what is no value is refused, and an unchanged value leaves the file alone
        text = Files.readString(file, StandardCharsets.ISO_8859_1);
        TerrainDiffusionConfig.change(Map.of("tile_size", "100", "explorer.port", "-1", "no.such.option", "1", "weather.fine", "off", "trees.cut_time", "1.0"));
        ok(Files.readString(file, StandardCharsets.ISO_8859_1).equals(text), "a wrong value was written");
        try (Stream<Path> left = Files.list(file.getParent())) {
            ok(left.count() == 1, "a temporary file was left behind");
        }
    }

    private static List<String> comments(Path file) throws IOException {
        return Files.readAllLines(file, StandardCharsets.ISO_8859_1).stream().filter(l -> l.isBlank() || l.stripLeading().matches("[#!].*")).toList();
    }

    /** The player's file as earlier versions wrote it: every value comes in and stands there again after a change. */
    private static void clientFile(Path file) throws IOException {
        Properties old = new Properties();
        for (ClientOptions.Entry e : ClientOptions.all()) old.setProperty(e.option().key, other(e.option(), e.option().def));
        old.setProperty("of_another_version", "x=y: \u00e4#");
        if (!ClientSettings.WORLD_CURVE_OFFERED) old.setProperty("world_curve", "stronger");   // (from a version that offered it)
        old.setProperty("short_grass", "FALSE");   // (as somebody may have typed it)
        try (var out = Files.newOutputStream(file)) {
            old.store(out, "Terrain Diffusion: settings of this game");
        }
        ClientSettings.read(OptionsFile.read(file));
        ok(ClientSettings.WORLD_CURVE_OFFERED || ClientSettings.worldCurve() == ClientSettings.WorldCurve.OFF, "World Curvature is not offered, and the file switched it on");
        Map<String, String> now = ClientSettings.snapshot();
        for (ClientOptions.Entry e : ClientOptions.all())
            ok(e.option().same(now.get(e.option().key), old.getProperty(e.option().key)), e.option().key + ": the player's " + old.getProperty(e.option().key) + " was read as " + now.get(e.option().key));
        List<String> lines = Files.readAllLines(file, StandardCharsets.ISO_8859_1);
        OptionsFile.write(file, Map.of("wind_unit", "knots"), k -> List.of());
        old.setProperty("wind_unit", "knots");
        ok(OptionsFile.read(file).equals(old), "changing the player's file changed another setting");
        List<String> after = Files.readAllLines(file, StandardCharsets.ISO_8859_1);
        int moved = 0;
        for (int i = 0; i < lines.size(); i++) if (!after.get(i).equals(lines.get(i))) moved++;
        ok(moved <= 1 && after.size() == lines.size(), "changing one setting changed " + moved + " lines");
        // the game's own way: starting it, and a setting set to what it is, leave the file as it is, letter for letter
        byte[] exact = Files.readAllBytes(file);
        ClientSettings.load();
        ok(java.util.Arrays.equals(exact, Files.readAllBytes(file)), "starting the game changed the player's file");
        for (ClientOptions.Entry e : ClientOptions.all()) e.set().accept(e.get().get());
        ok(java.util.Arrays.equals(exact, Files.readAllBytes(file)), "saving the player's settings without a change changed the file");
        ClientSettings.read(new Properties());
        for (ClientOptions.Entry e : ClientOptions.all()) ok(e.option().isDefault(e.get().get()), e.option().key + ": not its default without a file");
    }

    /** Odd files. */
    private static void lines() throws IOException {
        Path f = Files.createTempFile("td-lines", ".properties");
        Files.writeString(f, "a=1");   // no line end
        OptionsFile.write(f, Map.of("b", " two words \\ "), k -> List.of("# new"));
        Properties p = OptionsFile.read(f);
        ok(p.getProperty("a").equals("1") && p.getProperty("b").equals(" two words \\ "), "a file without a last line end: " + p);
        Files.writeString(f, "a=1 \\\n  2\nb=3\n");
        OptionsFile.write(f, Map.of("a", "4"), k -> List.of());
        ok(Files.readString(f).equals("a=4\nb=3\n"), "a value over two lines: " + Files.readString(f));
        Files.writeString(f, "a=1\\\\\nb=3\n");
        OptionsFile.write(f, Map.of("b", "4"), k -> List.of());
        ok(Files.readString(f).equals("a=1\\\\\nb=4\n"), "a value that ends in a backslash: " + Files.readString(f));
        Files.delete(f);
        OptionsFile.write(f, Map.of("a", "1"), k -> List.of());
        ok(OptionsFile.read(f).getProperty("a").equals("1"), "a file that was not there");
        Files.delete(f);
    }

    // ---- the wiki ----

    private static String wiki() {
        StringBuilder s = new StringBuilder("""
                # All settings

                <!-- Written by ConfigOptionsCheck from the options' descriptions (argument: wiki). Change those, not this page. -->

                Every option of the mod, in the order of the settings screen's pages. Open it with **Mod Menu** (the mod's **Configure** button) or with the key
                **Open Terrain Diffusion settings**; see [[HUD Settings and Maps]].

                - The options of your own game are kept in `config/terrain-diffusion-mc-client.properties`.
                - The rules of the worlds are kept in `config/terrain-diffusion-mc.properties`. On a server they are the server's: its operators (permission level 3)
                  change them in the same screen, everybody else sees them in grey.
                - The options of the page **This World** are saved with the world. Most were decided when it was created.
                - The files may be edited by hand too. The screen changes single values in them and leaves comments and everything else alone.

                Options marked **edge** change the land: in a world already played, an edge shows where old and new land meet.

                """);
        for (Page p : Page.values()) {
            s.append("## ").append(OptionTexts.page(p).getString()).append("\n\n").append(TEXTS.getOrDefault(K + "page." + p.id() + ".tooltip", "")).append("\n\n");
            s.append(p == Page.WORLD ? "| Setting | Values | Default | Takes effect | What it does |\n|---|---|---|---|---|\n"
                    : "| Setting | Values | Default | Takes effect | What it does | Key in the file |\n|---|---|---|---|---|---|\n");
            for (ConfigOption o : all()) if (o.page == p) row(s, o);
            s.append('\n');
        }
        return s.toString();
    }

    private static void row(StringBuilder s, ConfigOption o) {
        boolean world = WorldOptions.get(o.key) != null, fixed = world && WorldOptions.get(o.key).fixed();
        String values = o.kind == Kind.TEXT ? "" : o.isNumber() ? OptionTexts.value(o, o.write(o.lo)).getString() + " to " + OptionTexts.value(o, o.write(o.hi)).getString()
                : String.join(", ", o.choices.stream().map(v -> {
            String words = OptionTexts.value(o, v).getString();
            return world || words.equalsIgnoreCase(v.replace('_', ' ')) || o.kind == Kind.FLAG || o.kind == Kind.SWITCH ? words : words + " (`" + v + "`)";
        }).toList());
        String when = !o.changeable() ? "" : fixed ? "when the world is created" : switch (o.when) {
            case AT_ONCE -> "at once";
            case NEW_CHUNKS -> "at once, in new land";
            case WORLD -> "after opening the world again";
            case NEW_WORLD -> "in new worlds";
            case RESTART -> "after a restart";
        };
        String notes = (o.is(Mark.EXPERIMENTAL) ? "**Experimental.** " : "") + (o.is(Mark.DANGEROUS) ? "**Careful.** " : "") + TEXTS.getOrDefault(K + o.key + ".tooltip", "").replace("\n", " ")
                + (o.is(Mark.UNUSED) ? " *Nothing reads it in this version.*" : "") + (o.is(Mark.SEAMS) ? " **Edge.**" : "");
        s.append("| ").append(OptionTexts.name(o).getString()).append(" | ").append(values).append(" | ").append(o.is(Mark.NO_DEFAULT) ? "" : OptionTexts.value(o, o.def).getString())
                .append(" | ").append(when).append(" | ").append(notes);
        if (!world) s.append(" | `").append(o.key).append('`');
        s.append(" |\n");
    }
}
