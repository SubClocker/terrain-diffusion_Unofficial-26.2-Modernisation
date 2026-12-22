package com.github.xandergos.terraindiffusionmc.client.foliage;

import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** The blocks that short grass, moss threads or fungus shoots stand on, and how they are covered. */
enum GroundKind {
    GRASS(Blocks.GRASS_BLOCK, "grass_block_top", DetailImages.Blades.GRASS, 1.00f),
    PODZOL(Blocks.PODZOL, "podzol_top", DetailImages.Blades.SPARSE, 0.40f),
    MYCELIUM(Blocks.MYCELIUM, "mycelium_top", DetailImages.Blades.FUZZ, 0.55f),
    CRIMSON(Blocks.CRIMSON_NYLIUM, "crimson_nylium", DetailImages.Blades.FUZZ, 0.70f),
    WARPED(Blocks.WARPED_NYLIUM, "warped_nylium", DetailImages.Blades.FUZZ, 0.70f),
    MOSS(Blocks.MOSS_BLOCK, "moss_block", DetailImages.Blades.FUZZ, 0.80f),
    PALE_MOSS(Blocks.PALE_MOSS_BLOCK, "pale_moss_block", DetailImages.Blades.FUZZ, 0.80f);

    final Block block;
    /** The texture on its top, as the game's own model has it. */
    final Identifier texture;
    final DetailImages.Blades blades;
    /** Cards, as a share of those on a grass block. */
    final float density;

    GroundKind(Block block, String texture, DetailImages.Blades blades, float density) {
        this.block = block;
        this.texture = Identifier.withDefaultNamespace("block/" + texture);
        this.blades = blades;
        this.density = density;
    }

    static GroundKind of(Block block) {
        for (GroundKind k : values()) if (k.block == block) return k;
        return null;
    }
}
