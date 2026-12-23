package com.github.xandergos.terraindiffusionmc.config;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * One option of the mod: its name in its file, what it may be, its default, the page of the settings screen it is on
 * and when a change counts. The options files, the settings screen, the server's check of what a player asks for, the
 * wiki page and {@code ConfigOptionsCheck} all go by it. The options are listed in {@link ServerOptions}, in
 * {@link WorldOptions} and, for the player's own game, in {@code client.ClientOptions}; one line there makes a new one.
 * Its texts are in the language file: {@code terrain-diffusion-mc.settings.<key>}, the same with {@code .tooltip}, and
 * for a value that needs words of its own {@code .<value>}.
 *
 * <p>Values are handled as the text that stands in the file.
 */
public final class ConfigOption {
    /** What the value is: true or false, on or off, one of a list, a whole number, a number, any text. */
    public enum Kind { FLAG, SWITCH, CHOICE, WHOLE, DECIMAL, TEXT }

    /** The pages of the settings screen in their order. */
    public enum Page {
        DISPLAY, CALENDAR, SOUNDS, CLOUDS, COLOURS, FOLIAGE, MAP, WEATHER, SUN, LAND, TREES, VILLAGES, SURVIVAL, SPEED,
        WORLD, ADVANCED;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** When a change counts. */
    public enum When {
        /** The next time it is asked for. */
        AT_ONCE,
        /** Like {@link #AT_ONCE}, but it only shows in chunks made after the change. */
        NEW_CHUNKS,
        /** When the world is opened the next time: it shapes what is worked out in large pieces and kept meanwhile. */
        WORLD,
        /** In worlds created after the change. */
        NEW_WORLD,
        /** When the game (or the server) is started the next time. */
        RESTART
    }

    public enum Mark {
        /** A world played before the change shows an edge between its old and its new chunks. */
        SEAMS,
        /** Not finished. */
        EXPERIMENTAL,
        /** Can stop the mod from working or slow it down badly. */
        DANGEROUS,
        /** Stands in the file, but nothing reads it in this version. */
        UNUSED,
        /** The mod itself writes it down. */
        AUTOMATIC,
        /** Moves on by itself: there is nothing to reset it to. */
        NO_DEFAULT
    }

    public final String key;
    public final Kind kind;
    public final String def;
    public final Page page;
    public final When when;
    /** Bounds of a number, and the steps of its slider; no steps: it is typed. */
    public final double lo, hi, step;
    /** What stands after a number: "%", " km". */
    public final String unit;
    public final List<String> choices;

    private final Map<String, String> aliases = new HashMap<>();
    private final Set<Mark> marks = EnumSet.noneOf(Mark.class);
    private String section = "", names = "", otherwise;
    private Runnable after;

    private ConfigOption(String key, Kind kind, String def, double lo, double hi, double step, String unit,
                         List<String> choices, Page page, When when) {
        this.key = key;
        this.kind = kind;
        this.def = def;
        this.lo = lo;
        this.hi = hi;
        this.step = step;
        this.unit = unit;
        this.choices = choices;
        this.page = page;
        this.when = when;
        this.otherwise = kind == Kind.WHOLE || kind == Kind.DECIMAL ? null : def;
    }

    /** true or false. */
    public static ConfigOption flag(String key, boolean def, Page page, When when) {
        return new ConfigOption(key, Kind.FLAG, Boolean.toString(def), 0, 0, 0, "", List.of("true", "false"), page, when);
    }

    /** on or off. */
    public static ConfigOption onOff(String key, boolean def, Page page, When when) {
        return new ConfigOption(key, Kind.SWITCH, def ? "on" : "off", 0, 0, 0, "", List.of("on", "off"), page, when);
    }

    /** One of a list, the default first or anywhere. */
    public static ConfigOption choice(String key, String def, Page page, When when, String... choices) {
        return new ConfigOption(key, Kind.CHOICE, def, 0, 0, 0, "", List.of(choices), page, when);
    }

    /** A whole number; {@code step} 0: typed instead of set with a slider. */
    public static ConfigOption whole(String key, int def, int lo, int hi, int step, String unit, Page page, When when) {
        return new ConfigOption(key, Kind.WHOLE, Integer.toString(def), lo, hi, step, unit, List.of(), page, when);
    }

    /** A number, the default as it is written in the file; {@code step} 0: typed instead of set with a slider. */
    public static ConfigOption number(String key, String def, double lo, double hi, double step, String unit, Page page, When when) {
        return new ConfigOption(key, Kind.DECIMAL, def, lo, hi, step, unit, List.of(), page, when);
    }

    public static ConfigOption text(String key, String def, Page page, When when) {
        return new ConfigOption(key, Kind.TEXT, def, 0, 0, 0, "", List.of(), page, when);
    }

    // ---- what else there is to say about it ----

    /** Under which heading of its page it stands ({@code settings.section.<section>}). */
    public ConfigOption in(String section) {
        this.section = section;
        return this;
    }

    public ConfigOption mark(Mark... m) {
        marks.addAll(List.of(m));
        return this;
    }

    /** Other spellings of a choice. */
    public ConfigOption alias(String choice, String... spellings) {
        for (String s : spellings) aliases.put(s, choice);
        return this;
    }

    /** What the reader takes a word for that is none of the choices (else the default), or a number under the bounds (else the bound). */
    public ConfigOption otherwise(String choice) {
        otherwise = choice;
        return this;
    }

    /** Language keys its values have already elsewhere ({@code <names>.<value>}). */
    public ConfigOption names(String prefix) {
        names = prefix;
        return this;
    }

    /** Run on the server's thread after a change that counts at once. */
    public ConfigOption then(Runnable r) {
        after = r;
        return this;
    }

    public String section() {
        return section;
    }

    public String names() {
        return names;
    }

    public boolean is(Mark m) {
        return marks.contains(m);
    }

    /** Whether a player can change it at all. */
    public boolean changeable() {
        return !is(Mark.UNUSED) && !is(Mark.AUTOMATIC);
    }

    /** What {@link #then} gave, or null. */
    public Runnable after() {
        return after;
    }

    /** What may stand in the file, in words: "on or off", "0 to 200 %". */
    public String allowed() {
        if (kind == Kind.TEXT) return "text";
        if (isNumber()) return write(lo) + " to " + write(hi) + (unit.isBlank() ? "" : " " + unit.trim());
        return choices.size() == 1 ? choices.getFirst() : String.join(", ", choices.subList(0, choices.size() - 1)) + " or " + choices.getLast();
    }

    // ---- values ----

    public boolean isNumber() {
        return kind == Kind.WHOLE || kind == Kind.DECIMAL;
    }

    /** What the mod makes of a value as it stands in the file, in its usual spelling; null as the default. */
    public String clean(String raw) {
        String v = raw == null ? "" : raw.trim();
        switch (kind) {
            case FLAG:
                v = v.toLowerCase(Locale.ROOT);
                return raw == null ? def : choices.contains(v) ? v : aliases.getOrDefault(v, otherwise);
            case SWITCH:
                return switch (v.toLowerCase(Locale.ROOT)) {
                    case "on", "true", "yes", "1" -> "on";
                    case "off", "false", "no", "0" -> "off";
                    default -> def;
                };
            case CHOICE:
                v = v.toLowerCase(Locale.ROOT);
                return raw == null ? def : choices.contains(v) ? v : aliases.getOrDefault(v, otherwise);
            case WHOLE, DECIMAL:
                double d = parse(v);
                if (Double.isNaN(d) || kind == Kind.WHOLE && d != Math.rint(d)) return def;
                return d < lo && otherwise != null ? otherwise : write(Math.max(lo, Math.min(hi, d)));
            default:
                return raw == null ? def : v;
        }
    }

    /** A value somebody asks for as it goes into the file, or null if it is none this option may have. */
    public String check(String wanted) {
        if (wanted == null || wanted.length() > 200 || wanted.indexOf('\n') >= 0 || wanted.indexOf('\r') >= 0) return null;
        String v = wanted.trim();
        if (isNumber()) {
            double d = parse(v.replace(',', '.'));
            if (Double.isNaN(d) || d < lo || d > hi || kind == Kind.WHOLE && d != Math.rint(d)) return null;
            return same(v, def) ? def : write(d);
        }
        if (kind == Kind.TEXT) return v;
        v = v.toLowerCase(Locale.ROOT);
        return choices.contains(v) ? v : null;
    }

    /** Whether two values mean the same to the mod. */
    public boolean same(String a, String b) {
        String x = clean(a), y = clean(b);
        return x.equals(y) || isNumber() && parse(x) == parse(y);
    }

    public boolean isDefault(String raw) {
        return same(raw, def);
    }

    /** A number in its shortest spelling. */
    public String write(double v) {
        return kind == Kind.WHOLE ? Long.toString(Math.round(v))
                : BigDecimal.valueOf(Math.round(v * 10000) / 10000.0).stripTrailingZeros().toPlainString();
    }

    public static double parse(String v) {
        try {
            double d = Double.parseDouble(v.trim());
            return Double.isInfinite(d) ? Double.NaN : d;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
