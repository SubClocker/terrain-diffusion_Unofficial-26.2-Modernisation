package com.github.xandergos.terraindiffusionmc.cubic;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.pack.PackActivationType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

/**
 * What the game's data holds of the world of 1 block = 1 metre: its dimension type and its world preset, in a data pack inside the
 * mod. Switched off, the pack does not exist for the game: a dimension that tall is refused there, and with it every world.
 */
public final class TallWorlds {
    /** {@link TallSwitch#ON}. */
    public static final boolean ON = TallSwitch.ON;

    /** Animals and monsters that come while the world runs come at most so many blocks under the top of a column. */
    public static final int SPAWN_DEPTH = 128;

    /** The features that stay out of a tall world. */
    public static final TagKey<PlacedFeature> OUT = TagKey.create(Registries.PLACED_FEATURE, Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "not_in_tall_worlds"));

    private TallWorlds() {
    }

    /** Whether a world, a column or a generator is taller than the game's tallest. */
    public static boolean tall(LevelHeightAccessor h) {
        return ON && h.getSectionsCount() > SharedSection.GAME_MOST;
    }

    public static void data() {
        ResourceLoader.registerBuiltinPack(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "tall"),
                FabricLoader.getInstance().getModContainer(TerrainDiffusionMc.MOD_ID).orElseThrow(), PackActivationType.ALWAYS_ENABLED);
        if (Boolean.getBoolean("td.ahead")) TilesAhead.register();   // (on trial: 4 of 48 flights saw their own land later with it than without)
        Registry.register(BuiltInRegistries.MATERIAL_RULE, Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "same_as"), SameSurface.Source.CODEC);
    }
}
