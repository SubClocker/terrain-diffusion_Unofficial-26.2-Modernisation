package com.github.xandergos.terraindiffusionmc.client.foliage;

import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** The blocks that short grass, moss threads or fungus shoots stand on, and how they are covered. */
enum GroundKind {
    GRASS(Blocks.GRASS_BLOCK, "grass_block_top", DetailImages.Blades.GRASS, 1.00f, true),
    PODZOL(Blocks.PODZOL, "podzol_top", DetailImages.Blades.SPARSE, 0.40f, true),
    MYCELIUM(Blocks.MYCELIUM, "mycelium_top", DetailImages.Blades.FUZZ, 0.55f, true),
    CRIMSON(Blocks.CRIMSON_NYLIUM, "crimson_nylium", DetailImages.Blades.FUZZ, 0.70f, false),
    WARPED(Blocks.WARPED_NYLIUM, "warped_nylium", DetailImages.Blades.FUZZ, 0.70f, false),
    MOSS(Blocks.MOSS_BLOCK, "moss_block", DetailImages.Blades.FUZZ, 0.80f, false),
    PALE_MOSS(Blocks.PALE_MOSS_BLOCK, "pale_moss_block", DetailImages.Blades.FUZZ, 0.80f, false);

    final Block block;
    /** The texture on its top, as the game's own model has it. */
    final Identifier texture;
    final DetailImages.Blades blades;
    /** Cards, as a share of those on a grass block. */
    final float density;
    /** Whether something of it stands out of thin snow (moss and nylium are buried). */
    final boolean stalks;

    GroundKind(Block block, String texture, DetailImages.Blades blades, float density, boolean stalks) {
        this.block = block;
        this.texture = Identifier.withDefaultNamespace("block/" + texture);
        this.blades = blades;
        this.density = density;
        this.stalks = stalks;
    }

    static GroundKind of(Block block) {
        for (GroundKind k : values()) if (k.block == block) return k;
        return null;
    }
}
