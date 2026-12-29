package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.cubic.TrueSize;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** What a player reads in place of a 1:1 world that cannot be played in this game: what it is, why it stays shut, and the way out. */
public final class TrueSizeRefusal {
    private static final String TEXT = "terrain-diffusion-mc.true_size.", OPTION = "worldgen.tall_worlds";

    private TrueSizeRefusal() {
    }

    /** Only where {@link TrueSize#obstacle()} names something. For a world that is there already. */
    public static Screen screen(Minecraft minecraft, Runnable back) {
        return screen(minecraft, back, "untouched");
    }

    /** The same for one that was about to be made. */
    public static Screen notMade(Minecraft minecraft, Runnable back) {
        return screen(minecraft, back, "not_made");
    }

    private static Screen screen(Minecraft minecraft, Runnable back, String comfort) {
        Component title = Component.translatable(TEXT + "title");
        Component message = Component.empty().append(TrueSize.obstacle()).append("\n\n").append(Component.translatable(TEXT + comfort));
        if (!TrueSize.onlySwitchedOff()) return new AlertScreen(back, title, message);
        return new ConfirmScreen(yes -> {
            if (yes) TerrainDiffusionConfig.set(OPTION, "true");
            if (yes && TerrainDiffusionConfig.saved(OPTION).equals("true")) minecraft.stop();
            else back.run();
        }, title, message, Component.translatable(TEXT + "switch_on"), CommonComponents.GUI_BACK);
    }
}
