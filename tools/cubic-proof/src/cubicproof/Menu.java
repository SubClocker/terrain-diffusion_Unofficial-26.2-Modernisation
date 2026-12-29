package cubicproof;

import com.github.xandergos.terraindiffusionmc.client.WorldScaleSettingsScreen;
import com.github.xandergos.terraindiffusionmc.cubic.TallSwitch;
import com.github.xandergos.terraindiffusionmc.village.SettlementIndex;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.impl.client.gametest.context.TestSingleplayerContextImpl;
import net.fabricmc.fabric.impl.client.gametest.util.ClientGameTestImpl;
import net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.Holder;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * -Dtd.run=menu -Dtd.spawn=x,z, without -Dtd.cubic: a player's way into a world of 1:1. The creation screen, the mod's own settings of the world, the switch, the
 * world itself with everything as it is preset (buildings on, villages on in the settings), closed and opened again.
 */
final class Menu {
    private static final String ID = "terrain-diffusion-mc.world_settings.", SWITCH = ID + "true_size", CONTINENTS = ID + "continents";
    private static final String CHECKS = "the setting is on by itself; the switch is off and grey at first; only for a planet; off again without one; the choice reaches the world's settings; the screen opened again; "
            + "scale and height; no villages, no buildings; ground and rock, spawn; monsters and animals come; memory and files; after loading, all columns";

    static void run(ClientGameTestContext ctx) {
        LinkCheck.keptWindows();
        Worlds.clocks(ctx);
        Waits.ticks(50);
        Proof.say("checks to come: " + CHECKS);
        Real.must(System.getProperty("td.cubic") == null && TallSwitch.ON, "the setting is on by itself: no start option, and the game is ready for tall worlds: " + TallSwitch.ON);
        ctx.runOnClient(mc -> {
            mc.options.renderDistance().set(5);
            mc.options.guiScale().set(3); // 427 x 240: the narrowest the screen has to fit in
            CreateWorldScreen.openFresh(mc, () -> {
            });
        });
        ctx.waitForScreen(CreateWorldScreen.class);
        ctx.runOnClient(mc -> {
            WorldCreationUiState s = ((CreateWorldScreen) mc.gui.screen()).getUiState();
            s.setSeed(System.getProperty("td.seed"));
            s.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
            s.setWorldType(java.util.stream.Stream.concat(s.getNormalPresetList().stream(), s.getAltPresetList().stream())
                    .filter(e -> e.preset() != null && e.preset().unwrapKey().map(k -> k.identifier().toString().equals("terrain-diffusion-mc:terrain_diffusion")).orElse(false)).findFirst().orElseThrow());
        });
        settings(ctx);
        shot(ctx, "menu_first");
        Real.must(!on(ctx) && !active(ctx), "the switch is off and grey at first (" + ctx.computeOnClient(mc -> button(mc, CONTINENTS).getMessage().getString()) + ")");
        // once round all choices of the continents: it can be pressed for a planet only
        List<String> can = new ArrayList<>(), cannot = new ArrayList<>();
        String first = message(ctx, CONTINENTS);
        do {
            (active(ctx) ? can : cannot).add(message(ctx, CONTINENTS));
            ctx.clickScreenButton(CONTINENTS);
            ctx.waitTicks(2);
        } while (!message(ctx, CONTINENTS).equals(first) && can.size() + cannot.size() < 20);
        Real.must(can.size() == 2 && can.stream().allMatch(s -> s.contains("planet")) && cannot.size() >= 3, "only for a planet: it can be pressed with " + can + " and not with " + cannot);
        to(ctx, "Earth (planet)");
        ctx.clickScreenButton(SWITCH);
        ctx.waitTicks(4);
        boolean chosen = on(ctx);
        shot(ctx, "menu_chosen_narrow");
        if (Boolean.getBoolean("td.menu.pictures")) { // the same at the usual width, and what the player sees after "Create New World" at scale 8 and at 1:1
            pictures(ctx);
            return;
        }
        ctx.clickScreenButton(CONTINENTS);
        ctx.waitTicks(2);
        while (message(ctx, CONTINENTS).contains("planet")) {
            ctx.clickScreenButton(CONTINENTS);
            ctx.waitTicks(2);
        }
        Real.must(chosen && !on(ctx) && !active(ctx), "off again without one: with Earth it could be switched on: " + chosen + ", with " + message(ctx, CONTINENTS) + " it is on: " + on(ctx));
        to(ctx, "Earth (planet)");
        Real.must(!on(ctx) && active(ctx), "and it does not come back on by itself with Earth");
        ctx.clickScreenButton(SWITCH);
        ctx.waitTicks(2);
        ctx.clickScreenButton("gui.done");
        ctx.waitForScreen(CreateWorldScreen.class);
        String[] got = ctx.computeOnClient(mc -> {
            var stem = ((CreateWorldScreen) mc.gui.screen()).getUiState().getSettings().selectedDimensions().get(net.minecraft.world.level.dimension.LevelStem.OVERWORLD).orElseThrow();
            return new String[]{key(stem.type()), stem.generator() instanceof NoiseBasedChunkGenerator g ? key(g.generatorSettings()) : "?"};
        });
        Real.must(got[0].equals("terrain-diffusion-mc:metre") && got[1].equals(got[0]), "the choice reaches the world's settings: dimension type " + got[0] + ", ground " + got[1]);
        settings(ctx);
        Real.must(on(ctx) && active(ctx) && message(ctx, CONTINENTS).contains("Earth (planet)"), "the screen opened again shows the choice");
        ctx.clickScreenButton("gui.done");
        ctx.waitForScreen(CreateWorldScreen.class);

        Path save;
        Map<Long, SavedColumns.Column> last;
        long t = System.nanoTime();
        ctx.clickScreenButton("selectWorld.create");
        ctx.waitTicks(5);
        Proof.say("after \"Create New World\" the player sees " + ctx.computeOnClient(mc -> mc.gui.screen() == null ? "the world" : mc.gui.screen().getClass().getSimpleName() + " \"" + mc.gui.screen().getTitle().getString() + "\""));
        ctx.runOnClient(mc -> mc.options.guiScale().set(1));
        Real.small(ctx, true);
        ClientGameTestImpl.waitForWorldLoad(ctx);
        var server = ctx.computeOnClient(Minecraft::getSingleplayerServer);
        save = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize();
        try (TestSingleplayerContext sp = new TestSingleplayerContextImpl(ctx, new TestWorldSaveImpl(ctx, save), server)) {
            Proof.say(String.format("the world is there after %.0f s", (System.nanoTime() - t) / 1e9));
            Real.game = sp;
            int[] h = sp.getServer().computeOnServer(s -> new int[]{s.overworld().getMinY(), s.overworld().getMaxY(), WorldScaleManager.getCurrentScale(), s.overworld().getSeaLevel()});
            Real.must(h[0] == WorldScaleManager.METRE_MIN_Y && h[1] == 11_983 && h[2] == WorldScaleManager.METRE && h[3] <= 1, String.format("scale and height: scale %d, y from %d to %d, the sea at %d", h[2], h[0], h[1], h[3]));
            String sets = sp.getServer().computeOnServer(s -> {
                StringBuilder b = new StringBuilder();
                for (Holder<net.minecraft.world.level.levelgen.structure.StructureSet> x : s.overworld().getChunkSource().getGeneratorState().possibleStructureSets()) b.append(' ').append(key(x));
                return b.toString();
            });
            boolean asked = com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig.readBoolean("worldgen.villages", true), build = sp.getServer().computeOnServer(s -> s.getWorldGenSettings().options().generateStructures());
            Real.must(asked && build && !SettlementIndex.enabled() && sets.isEmpty(), "no villages, no buildings, though both are switched on (" + asked + ", " + build + "): villages " + SettlementIndex.enabled() + ", kinds of buildings:" + (sets.isEmpty() ? " none" : sets));
            String[] p = System.getProperty("td.spawn").split(",");
            int x = Integer.parseInt(p[0]), z = Integer.parseInt(p[1]);
            Real.stand(ctx, sp, x, z);
            shot(ctx, "menu_world");
            Real.count(sp, x, z, "spawn");
            Life.come(ctx, sp, "spawn");
            Worlds.quiet(sp);
            last = Real.standing(sp);
        }
        Real.written(save, last);
        var file = SavedColumns.read(save, Real.BOTTOM, Real.SECTIONS);
        t = System.nanoTime();
        try (TestSingleplayerContext sp = new TestWorldSaveImpl(ctx, save).open()) {
            Proof.say(String.format("the saved world is open after %.0f s, scale %d", (System.nanoTime() - t) / 1e9, WorldScaleManager.getCurrentScale()));
            Real.game = sp;
            Worlds.quiet(sp);
            var p = sp.getServer().computeOnServer(s -> s.getPlayerList().getPlayers().get(0).blockPosition());
            Real.stand(ctx, sp, p.getX(), p.getZ());
            Real.loaded(sp, save, file, file.keySet(), "after loading, all columns");
            Real.named(sp, save, file);
        }
        Real.result();
    }

    /** The shortest way of a player to a world of 1:1: from the creation screen to where only "Create New World" is left to press. */
    static void choose(ClientGameTestContext ctx, String seed) {
        ctx.runOnClient(mc -> CreateWorldScreen.openFresh(mc, () -> {
        }));
        ctx.waitForScreen(CreateWorldScreen.class);
        ctx.runOnClient(mc -> {
            WorldCreationUiState s = ((CreateWorldScreen) mc.gui.screen()).getUiState();
            s.setSeed(seed);
            s.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
            s.setWorldType(java.util.stream.Stream.concat(s.getNormalPresetList().stream(), s.getAltPresetList().stream())
                    .filter(e -> e.preset() != null && e.preset().unwrapKey().map(k -> k.identifier().toString().equals("terrain-diffusion-mc:terrain_diffusion")).orElse(false)).findFirst().orElseThrow());
        });
        settings(ctx);
        to(ctx, "Earth (planet)");
        ctx.clickScreenButton(SWITCH);
        ctx.waitTicks(2);
        Real.must(on(ctx), "Earth is chosen and the switch 1:1 is on");
        ctx.clickScreenButton("gui.done");
        ctx.waitForScreen(CreateWorldScreen.class);
    }

    /** Only the screens, no world: 1:1 at the usual width; then which question comes before a world of scale 8, and which before one of 1:1. */
    private static void pictures(ClientGameTestContext ctx) {
        Real.must(ctx.computeOnClient(mc -> mc.gui.screen().children().stream().anyMatch(c -> c instanceof net.minecraft.client.gui.components.EditBox b && b.getValue().equals("1:1"))), "the box of the scale says 1:1");
        ctx.runOnClient(mc -> {
            mc.options.guiScale().set(2); // 640 x 360, what a window of 1920 x 1080 has at the usual size of 3
            mc.resizeGui();
        });
        ctx.waitTicks(3);
        shot(ctx, "menu_chosen_usual");
        ctx.clickScreenButton(SWITCH);
        ctx.waitTicks(2);
        Real.must(ctx.computeOnClient(mc -> mc.gui.screen().children().stream().anyMatch(c -> c instanceof net.minecraft.client.gui.components.EditBox b && b.getValue().equals("2") && b.active)), "switched off, the box has its number again");
        ctx.runOnClient(mc -> mc.gui.screen().children().stream().filter(c -> c instanceof net.minecraft.client.gui.components.EditBox).forEach(c -> ((net.minecraft.client.gui.components.EditBox) c).setValue("8")));
        ctx.clickScreenButton("gui.done");
        ctx.waitForScreen(CreateWorldScreen.class);
        for (String scale : new String[]{"8", "1:1"}) {
            if (!scale.equals("8")) {
                settings(ctx);
                ctx.clickScreenButton(SWITCH);
                ctx.waitTicks(2);
                ctx.clickScreenButton("gui.done");
                ctx.waitForScreen(CreateWorldScreen.class);
            }
            ctx.clickScreenButton("selectWorld.create");
            ctx.waitTicks(5);
            Proof.say("scale " + scale + ": after \"Create New World\" the player sees " + ctx.computeOnClient(mc -> mc.gui.screen() == null ? "the world" : mc.gui.screen().getClass().getSimpleName() + " \"" + mc.gui.screen().getTitle().getString() + "\""));
            shot(ctx, "menu_after_create_" + scale.replace(':', '_'));
            if (!ctx.computeOnClient(mc -> mc.gui.screen() instanceof net.minecraft.client.gui.screens.ConfirmScreen)) break; // (a world is being made: enough seen)
            ctx.clickScreenButton("gui.no");
            ctx.waitForScreen(CreateWorldScreen.class);
        }
        Real.result();
    }

    private static String key(Holder<?> h) {
        return h.unwrapKey().map(k -> k.identifier().toString()).orElse("without a name");
    }

    private static void settings(ClientGameTestContext ctx) {
        // the World tab's own button leads there; here only the method behind it, which is private in the game
        ctx.runOnClient(mc -> mc.gui.setScreen(new WorldScaleSettingsScreen(mc.gui.screen())));
        ctx.waitForScreen(WorldScaleSettingsScreen.class);
        ctx.waitTicks(2);
    }

    private static void to(ClientGameTestContext ctx, String continents) {
        for (int i = 0; i < 12 && !message(ctx, CONTINENTS).contains(continents); i++) {
            ctx.clickScreenButton(CONTINENTS);
            ctx.waitTicks(2);
        }
    }

    private static CycleButton<?> button(Minecraft mc, String key) {
        String name = net.minecraft.network.chat.Component.translatable(key).getString();
        for (var c : mc.gui.screen().children()) if (c instanceof CycleButton<?> b && b.getMessage().getString().startsWith(name)) return b;
        throw new IllegalStateException("no button " + name);
    }

    private static String message(ClientGameTestContext ctx, String key) {
        return ctx.computeOnClient(mc -> button(mc, key).getMessage().getString());
    }

    private static boolean on(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> (Boolean) button(mc, SWITCH).getValue());
    }

    private static boolean active(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> button(mc, SWITCH).active);
    }

    private static void shot(ClientGameTestContext ctx, String name) {
        ctx.waitTicks(3);
        Proof.say("picture " + ctx.takeScreenshot(name));
    }

    private Menu() {
    }
}
