package com.github.xandergos.terraindiffusionmc.client.settings;

import com.github.xandergos.terraindiffusionmc.config.ConfigOption;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption.Mark;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption.When;
import net.minecraft.ChatFormatting;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The words for options, from the language file and from what their descriptions say. */
public final class OptionTexts {
    public static final String K = "terrain-diffusion-mc.settings.";

    private OptionTexts() {
    }

    public static Component name(ConfigOption o) {
        return Component.translatable(K + o.key);
    }

    public static Component page(ConfigOption.Page p) {
        return Component.translatable(K + "page." + (p == null ? "overview" : p.id()));
    }

    static Component grey(String key) {
        return Component.translatable(K + key).withStyle(ChatFormatting.GRAY);
    }

    static Component red(String key) {
        return Component.translatable(K + key).withStyle(ChatFormatting.RED);
    }

    /** A value in words: "On", "Left of hotbar", "150%", "Horizon". */
    public static Component value(ConfigOption o, String v) {
        String key = (o.names().isEmpty() ? K + o.key : o.names()) + "." + v;
        if (Language.getInstance().has(key)) return Component.translatable(key);
        return switch (o.kind) {
            case FLAG, SWITCH -> v.equals("true") || v.equals("on") ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF;
            case WHOLE, DECIMAL -> Component.literal(o.write(ConfigOption.parse(v)) + o.unit);
            case TEXT -> v.isEmpty() ? Component.translatable(K + "none") : Component.literal(v);
            case CHOICE -> {
                String s = v.replace('_', ' ');
                yield Component.literal(s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1));
            }
        };
    }

    /** All there is to say about an option: what it does, its default, when a change counts, what to mind. */
    public static List<Component> tooltip(ConfigOption o, OptionValues values) {
        List<Component> out = new ArrayList<>();
        out.add(Component.translatable(K + o.key + ".tooltip"));
        if (o.is(Mark.EXPERIMENTAL)) out.add(Component.translatable(K + "mark.experimental").withStyle(ChatFormatting.GOLD));
        if (o.is(Mark.DANGEROUS)) out.add(red("mark.dangerous"));
        Component locked = values.locked(o);
        if (locked != null) out.add(locked.copy().withStyle(ChatFormatting.RED));
        if (!o.changeable()) return withKey(o, out);
        boolean fixed = o.when == When.NEW_WORLD && OptionValues.ofWorld(o);
        if (!fixed) {
            if (!o.is(Mark.NO_DEFAULT)) {
                net.minecraft.network.chat.MutableComponent def = Component.translatable(K + "default", value(o, o.def));
                if (o.isNumber()) def.append(" (").append(Component.translatable(K + "range", value(o, o.write(o.lo)), value(o, o.write(o.hi)))).append(")");
                out.add(def.withStyle(ChatFormatting.GRAY));
            }
            out.add(when(o, values.where == OptionValues.Where.SERVER).copy().withStyle(ChatFormatting.AQUA));
            if (o.is(Mark.SEAMS)) out.add(Component.translatable(K + "mark.seams").withStyle(ChatFormatting.YELLOW));
        }
        return withKey(o, out);
    }

    private static List<Component> withKey(ConfigOption o, List<Component> out) {
        if (!OptionValues.ofWorld(o)) out.add(Component.literal(o.key).withStyle(ChatFormatting.DARK_GRAY));   // as it stands in the file
        return out;
    }

    /** When a change counts. */
    public static Component when(ConfigOption o, boolean onServer) {
        String s = K + "when." + o.when.name().toLowerCase(Locale.ROOT);
        if (o.when == When.WORLD && o.is(Mark.SEAMS)) s += ".seams";
        return Component.translatable(onServer && (o.when == When.WORLD || o.when == When.RESTART) ? s + ".server" : s);
    }

    /** "When the world is opened again": said at an option whose change does not count at once and everywhere; else null. */
    static Component countsLater(ConfigOption o, boolean onServer) {
        if (o.when == When.AT_ONCE || !o.changeable() || o.when == When.NEW_WORLD && OptionValues.ofWorld(o)) return null;
        return Component.translatable(K + "counts." + counts(o.when, onServer)).withStyle(ChatFormatting.DARK_AQUA);
    }

    static String counts(When when, boolean onServer) {
        return onServer && (when == When.WORLD || when == When.RESTART) ? "server" : when.name().toLowerCase(Locale.ROOT);
    }

    /** "Waits for a restart of the game. Now: Off". */
    static Component waits(ConfigOption o, String behind, boolean onServer) {
        return Component.translatable(K + "waits." + (onServer ? "server" : o.when == When.RESTART ? "restart" : "world"), value(o, behind)).withStyle(ChatFormatting.YELLOW);
    }

    /** Whether an option has all of these words (lower case) in its name, its description, its key or its page; its name counts double. */
    static int found(ConfigOption o, String[] words) {
        String name = name(o).getString().toLowerCase(Locale.ROOT);
        String all = name + ' ' + Component.translatable(K + o.key + ".tooltip").getString().toLowerCase(Locale.ROOT) + ' ' + o.key.toLowerCase(Locale.ROOT)
                + ' ' + page(o.page).getString().toLowerCase(Locale.ROOT);
        int rank = 2;
        for (String w : words) {
            if (!all.contains(w)) return 0;
            if (!name.contains(w)) rank = 1;
        }
        return rank;
    }

    /** All options with these words, those that have them in their name first. */
    static List<ConfigOption> search(String text, OptionValues values) {
        String[] words = text.trim().toLowerCase(Locale.ROOT).split("\\s+");
        List<ConfigOption> first = new ArrayList<>(), then = new ArrayList<>();
        for (ConfigOption.Page p : ConfigOption.Page.values())
            for (ConfigOption o : values.of(p)) {
                int f = found(o, words);
                if (f > 0) (f == 2 ? first : then).add(o);
            }
        first.addAll(then);
        return first;
    }
}
