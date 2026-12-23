package com.github.xandergos.terraindiffusionmc.cubic;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.pack.PackActivationType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;

/**
 * What the game's data holds of the world of 1 block = 1 metre: its dimension type and its world preset, in a data pack inside the
 * mod. Without the start option the pack does not exist for the game: a dimension that tall is refused there, and with it every world.
 */
public final class TallWorlds {
    private TallWorlds() {
    }

    public static void data() {
        ResourceLoader.registerBuiltinPack(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "tall"),
                FabricLoader.getInstance().getModContainer(TerrainDiffusionMc.MOD_ID).orElseThrow(), PackActivationType.ALWAYS_ENABLED);
    }
}
