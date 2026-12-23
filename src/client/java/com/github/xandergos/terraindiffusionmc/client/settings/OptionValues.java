package com.github.xandergos.terraindiffusionmc.client.settings;

import com.github.xandergos.terraindiffusionmc.client.ClientOptions;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption.Mark;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption.Page;
import com.github.xandergos.terraindiffusionmc.config.ConfigOption.When;
import com.github.xandergos.terraindiffusionmc.config.OptionsNet;
import com.github.xandergos.terraindiffusionmc.config.ServerOptions;
import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.world.WorldOptions;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The values of all options as a settings screen shows them, wherever they are kept: the player's own at hand, the
 * world's rules in this computer's file (no world open), in the world open here, or on the server played on, which is
 * asked for them and for changes. Changes of the latter are gathered for a moment, so that clicking through a list of
 * choices asks for the last one only.
 */
public final class OptionValues {
    /** Whose file the world's rules are in. */
    public enum Where { FILE, OWN_WORLD, SERVER, SERVER_WITHOUT_MOD }

    private static final int GATHER_TICKS = 8;
    private static final SystemToast.SystemToastId REMINDER = new SystemToast.SystemToastId(8000);
    /** The values of the open screen, which an answer of the server is for. */
    private static OptionValues open;

    public final Where where;
    private final Runnable changed;
    private final Map<String, String> wanted = new LinkedHashMap<>();
    /** What the options changed here were before. */
    private final Map<ConfigOption, String> before = new LinkedHashMap<>();
    private OptionsNet.Values now;
    private int idle;

    /** {@code changed} is called when other values hold than before (the client's thread). */
    public OptionValues(Runnable changed) {
        this.changed = changed;
        Minecraft mc = Minecraft.getInstance();
        where = mc.level == null || mc.player == null ? Where.FILE : mc.getSingleplayerServer() != null ? Where.OWN_WORLD
                : ClientPlayNetworking.canSend(OptionsNet.Ask.TYPE) ? Where.SERVER : Where.SERVER_WITHOUT_MOD;
        open = this;
        ask();
    }

    /** Registers the answers of servers. */
    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(OptionsNet.Values.TYPE, (payload, context) -> {
            if (open != null && open.where == Where.SERVER) open.take(payload);
        });
    }

    private void ask() {
        switch (where) {
            case FILE, SERVER_WITHOUT_MOD -> now = ownFile(false);
            case SERVER -> ClientPlayNetworking.send(new OptionsNet.Ask());
            case OWN_WORLD -> inWorld(Map.of());
        }
    }

    private static OptionsNet.Values ownFile(boolean failed) {
        return new OptionsNet.Values(true, false, failed, OptionsNet.savedNow(), OptionsNet.activeNow(), Map.of());
    }

    /** Changes (or only asks) in the world open here: on its thread, which also runs while the game is paused. */
    private void inWorld(Map<String, String> changes) {
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null || mc.player == null) return;
        java.util.UUID id = mc.player.getUUID();
        server.execute(() -> {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p == null) return;
            OptionsNet.Values v = changes.isEmpty() ? OptionsNet.values(server, p, false) : OptionsNet.change(server, p, changes);
            mc.execute(() -> take(v));
        });
    }

    private void take(OptionsNet.Values v) {
        now = v;
        changed.run();
    }

    /** Once a tick while the screen is open. */
    public void tick() {
        if (!wanted.isEmpty() && ++idle > GATHER_TICKS) send();
    }

    /** The screen is closed. */
    public void close() {
        remind();
        send();
        if (open == this) open = null;
    }

    /** Tells once more, on top of the screen, how many of the options changed here do not count at once, and when they will. */
    private void remind() {
        Map<String, Integer> later = new java.util.TreeMap<>(java.util.Comparator.reverseOrder());   // (world, server, restart, new_world, new_chunks)
        before.forEach((o, was) -> {
            if (o.when != When.AT_ONCE && !o.same(was, get(o))) later.merge(OptionTexts.counts(o.when, where == Where.SERVER), 1, Integer::sum);
        });
        if (later.isEmpty()) return;
        net.minecraft.network.chat.MutableComponent line = Component.empty();
        later.forEach((when, n) -> {
            if (!line.getSiblings().isEmpty()) line.append(", ");
            line.append(Component.translatable(OptionTexts.K + "counts." + when)).append(": " + n);
        });
        SystemToast.addOrUpdate(Minecraft.getInstance().gui.toastManager(), REMINDER, Component.translatable(OptionTexts.K + "counts"), line);
    }

    private void send() {
        if (wanted.isEmpty()) return;
        Map<String, String> changes = Map.copyOf(wanted);
        wanted.clear();
        switch (where) {
            case FILE, SERVER_WITHOUT_MOD -> {
                boolean failed = false;
                try {
                    TerrainDiffusionConfig.change(changes);
                } catch (IOException e) {
                    LoggerFactory.getLogger("terrain-diffusion-mc").warn("Could not write the options: {}", e.toString());
                    failed = true;
                }
                take(ownFile(failed));
            }
            case SERVER -> {
                if (!ClientPlayNetworking.canSend(OptionsNet.Change.TYPE)) return;   // (disconnected meanwhile)
                // until the answer is there the screen goes on to show what was asked for
                Map<String, String> saved = new LinkedHashMap<>(now.saved()), world = new LinkedHashMap<>(now.world());
                changes.forEach((k, v) -> (world.containsKey(k) ? world : saved).put(k, v));
                now = new OptionsNet.Values(now.mayFile(), now.mayWorld(), false, saved, now.active(), world);
                ClientPlayNetworking.send(new OptionsNet.Change(changes));
            }
            case OWN_WORLD -> {
                Map<String, String> saved = new LinkedHashMap<>(now.saved()), world = new LinkedHashMap<>(now.world());
                changes.forEach((k, v) -> (world.containsKey(k) ? world : saved).put(k, v));
                now = new OptionsNet.Values(now.mayFile(), now.mayWorld(), false, saved, now.active(), world);
                inWorld(changes);
            }
        }
    }

    // ---- options ----

    /** The options of a page in their order. */
    public List<ConfigOption> of(Page page) {
        List<ConfigOption> own = new ArrayList<>(), rules = new ArrayList<>();
        for (ClientOptions.Entry e : ClientOptions.all()) if (e.option().page == page) own.add(e.option());
        for (ConfigOption o : ServerOptions.all()) if (o.page == page) rules.add(o);
        if (now != null && !now.world().isEmpty()) for (WorldOptions.Entry e : WorldOptions.all()) if (e.option().page == page) rules.add(e.option());
        if (page.compareTo(Page.WEATHER) < 0) {
            own.addAll(rules);
            return own;
        }
        rules.addAll(own);
        return rules;
    }

    private static boolean own(ConfigOption o) {
        return ClientOptions.get(o.key) != null;
    }

    public static boolean ofWorld(ConfigOption o) {
        return WorldOptions.get(o.key) != null;
    }

    public String get(ConfigOption o) {
        if (own(o)) return ClientOptions.get(o.key).get().get();
        String w = wanted.get(o.key);
        if (w != null) return w;
        return o.clean(now == null ? null : (ofWorld(o) ? now.world() : now.saved()).get(o.key));
    }

    public void set(ConfigOption o, String value) {
        String v = o.check(value);
        if (v == null || locked(o) != null || o.same(get(o), v)) return;
        if (own(o)) {
            ClientOptions.get(o.key).set().accept(v);
            changed.run();
        } else {
            before.putIfAbsent(o, get(o));
            wanted.put(o.key, v);
            idle = 0;
        }
    }

    public boolean isDefault(ConfigOption o) {
        return o.is(Mark.NO_DEFAULT) || !o.changeable() || !known(o) || o.isDefault(get(o));
    }

    /** False while the server has not answered yet. */
    public boolean known(ConfigOption o) {
        return own(o) || now != null;
    }

    public int changedOn(Page page) {
        int n = 0;
        for (ConfigOption o : of(page)) if (!isDefault(o) && !(ofWorld(o) && WorldOptions.get(o.key).fixed())) n++;
        return n;
    }

    /** Whether something on the page can be put back to its default. */
    public boolean resettable(Page page) {
        for (ConfigOption o : of(page)) if (!isDefault(o) && locked(o) == null) return true;
        return false;
    }

    public void reset(Page page) {
        for (ConfigOption o : of(page)) if (!isDefault(o)) set(o, o.def);
    }

    /** Why the player cannot change it, or null. */
    public Component locked(ConfigOption o) {
        if (o.is(Mark.UNUSED)) return Component.translatable(OptionTexts.K + "mark.unused");
        if (o.is(Mark.AUTOMATIC)) return Component.translatable(OptionTexts.K + "mark.automatic");
        if (own(o)) return null;
        if (now == null) return Component.translatable(OptionTexts.K + "note.waiting");
        if (ofWorld(o) && WorldOptions.get(o.key).fixed()) return Component.translatable(OptionTexts.K + "mark.fixed");
        return (ofWorld(o) ? now.mayWorld() : now.mayFile()) ? null : Component.translatable(OptionTexts.K + "note.not_operator.option");
    }

    /** What still counts instead of the value shown, because that one waits for the next start; null when nothing waits. */
    public String waitsBehind(ConfigOption o) {
        if (own(o) || ofWorld(o) || now == null || !o.changeable()) return null;
        if (o.when != When.RESTART && (o.when != When.WORLD || where == Where.FILE || where == Where.SERVER_WITHOUT_MOD)) return null;
        String active = o.clean(now.active().get(o.key));
        return o.same(active, get(o)) ? null : active;
    }

    /** What is to be said over a page, in the order of importance. */
    public List<Component> notes(Page page) {
        List<Component> out = new ArrayList<>();
        if (now != null && now.failed()) out.add(OptionTexts.red("note.failed"));
        if (page == Page.ADVANCED) out.add(OptionTexts.red("note.advanced"));
        boolean own = false, rules = false;
        for (ConfigOption o : of(page)) {
            own |= own(o) && o.changeable();
            rules |= !own(o);
        }
        if (page == Page.WORLD) {
            if (where == Where.FILE) out.add(OptionTexts.grey("note.no_world"));
            else if (now == null) out.add(OptionTexts.grey("note.waiting"));
            else if (now.world().isEmpty()) out.add(OptionTexts.grey("note.not_ours"));
            else if (!now.mayWorld()) out.add(OptionTexts.grey("note.not_operator"));
        } else if (rules) {
            if (now == null) out.add(OptionTexts.grey("note.waiting"));
            else if (where == Where.SERVER_WITHOUT_MOD) out.add(OptionTexts.grey("note.no_mod"));
            else if (where == Where.SERVER) out.add(OptionTexts.grey(now.mayFile() ? "note.server" : own ? "note.not_operator.some" : "note.not_operator"));
        }
        return out;
    }
}
