package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The building materials of one settlement, chosen from its biome and climate: the wood that grows round it, the
 * stone it stands on, and what its streets are paved with. Designs take every block from here so one design looks
 * local anywhere (timber and cobble in temperate country, spruce and stone in the cold, acacia and mud brick in the
 * dry tropics, sandstone in the desert fringe...).
 *
 * <p>Blocks are looked up by name, so a palette is {@code (wood, stone)} plus a few flags; all fields are final and
 * shared by every building of the settlement.
 *
 * @param wood   vanilla wood species name: oak, spruce, birch, dark_oak, acacia, jungle, mangrove, cherry
 * @param stone  masonry: cobblestone, stone_bricks, sandstone, mud_bricks, tuff_bricks, deepslate
 * @param arid   dry climate (flat roofs allowed, mud plaster, packed-mud streets)
 * @param cold   cold climate (steep roofs, snow load, stone chimneys)
 * @param wooded the country round is wooded (timber quays and fences rather than stone)
 * @param rock   the rock province it stands on ({@code BiomeClassifier.province}): rubble and dressed stone come from it
 * @param tradition how people build here
 * @param wet    how damp the climate keeps walls, 0..1 (moss, see {@link Stonework})
 * @param south  south of the equator: the shaded side of a wall is its south side
 */
public record Palette(String wood, String stone, boolean arid, boolean cold, boolean wooded, Province rock, Tradition tradition, float wet, boolean south) {

    /** A palette with the usual dampness of its tradition, north of the equator. */
    public Palette(String wood, String stone, boolean arid, boolean cold, boolean wooded, Province rock, Tradition tradition) {
        this(wood, stone, arid, cold, wooded, rock, tradition, switch (tradition) {
            case WET_HILLS -> 0.9f; case TROPICS -> 0.95f; case COAST, HIGHLAND -> 0.6f; case BOREAL -> 0.5f; case NORTH_COAST -> 0.7f; case INLAND -> 0.4f;
            case STEPPE -> 0.12f; case SAVANNA -> 0.08f; case DESERT -> 0f;
        }, false);
    }

    /** A palette without a rock map or a climate behind it. */
    public Palette(String wood, String stone, boolean arid, boolean cold, boolean wooded) {
        this(wood, stone, arid, cold, wooded, Province.ORDINARY, Tradition.ofPalette(wood, stone, arid, cold));
    }

    // ---- the local stone, shared by houses, walls, paving and bridges -----------------------------------------------
    /** Stem of the rubble stone's block names ({@code <stem>_stairs}, {@code _slab}, {@code _wall}). */
    public String rubbleStem() {
        return switch (rock) {
            case LIMESTONE -> "diorite";
            case SANDSTONE -> stone.equals("red_sandstone") ? "red_sandstone" : "sandstone";
            case VOLCANIC -> stone.equals("deepslate") ? "cobbled_deepslate" : "tuff";
            case GRANITE -> "andesite";
            case SOFT_SEDIMENT -> arid ? "mud_brick" : "brick";   // no stone within carting distance
            default -> !arid ? "cobblestone" : stone.equals("mud_bricks") ? "mud_brick" : stone.equals("sandstone") ? "sandstone" : "cobblestone";
        };
    }

    /** Stem of the dressed (squared) stone's block names. */
    public String dressedStem() {
        return switch (rock) {
            case LIMESTONE -> "polished_diorite";
            case SANDSTONE -> stone.equals("red_sandstone") ? "smooth_red_sandstone" : "smooth_sandstone";
            case VOLCANIC -> stone.equals("deepslate") ? "deepslate_brick" : "tuff_brick";
            case GRANITE -> "polished_andesite";
            case SOFT_SEDIMENT -> arid ? "mud_brick" : "brick";
            default -> !arid ? "stone_brick" : stone.equals("mud_bricks") ? "mud_brick" : stone.equals("sandstone") ? "smooth_sandstone" : "stone_brick";
        };
    }

    /** Rough stone as it comes from the field or the quarry: walls, ground floors, foundations, bridge spandrels. */
    public BlockState rubble() { return b(fullOf(rubbleStem())); }
    public BlockState rubbleStairs() { return b(rubbleStem() + "_stairs"); }
    public BlockState rubbleSlab() { return b(rubbleStem() + "_slab"); }
    public BlockState rubbleWall() { return b(rubbleStem() + "_wall"); }
    /** Squared stone: quoins, arches, steps, copings, parapets. */
    public BlockState dressed() { return b(fullOf(dressedStem())); }
    public BlockState dressedStairs() { return b(dressedStem() + "_stairs"); }
    public BlockState dressedSlab() { return b(dressedStem() + "_slab"); }
    /** Wall blocks to go with the dressed stone (the rubble's where the dressed stone has none). */
    public BlockState dressedWall() {
        BlockState w = b(dressedStem() + "_wall");
        return w.isAir() ? rubbleWall() : w;
    }
    /** Edging stone of streets and roads. */
    public BlockState kerb() { return rock == Province.LIMESTONE || rock == Province.SANDSTONE || arid ? dressed() : b("polished_andesite"); }

    private static String fullOf(String stem) {
        return stem.endsWith("brick") ? stem + "s" : stem;
    }

    // ---- wood -------------------------------------------------------------------------------------------------------
    public BlockState planks() { return b(wood + "_planks"); }
    public BlockState log() { return b(woodLog()); }
    public BlockState strippedLog() { return b("stripped_" + woodLog()); }
    public BlockState woodStairs() { return b(wood + "_stairs"); }
    public BlockState woodSlab() { return b(wood + "_slab"); }
    public BlockState fence() { return b(wood + "_fence"); }
    public BlockState fenceGate() { return b(wood + "_fence_gate"); }
    public BlockState door() { return b(wood + "_door"); }
    public BlockState trapdoor() { return b(wood + "_trapdoor"); }
    public BlockState leaves() { return b(wood.equals("mangrove") ? "mangrove_leaves" : wood + "_leaves"); }

    /** Roof covering: slabs and stairs of a darker wood (shingles) or, in the arid south, of the masonry. */
    public BlockState roofStairs() { return arid && stone.equals("mud_bricks") ? b("mud_brick_stairs") : b(roofWood() + "_stairs"); }
    public BlockState roofSlab() { return arid && stone.equals("mud_bricks") ? b("mud_brick_slab") : b(roofWood() + "_slab"); }
    public BlockState roofPlanks() { return arid && stone.equals("mud_bricks") ? b("mud_bricks") : b(roofWood() + "_planks"); }

    // ---- masonry ----------------------------------------------------------------------------------------------------
    public BlockState masonry() { return b(stone); }
    public BlockState masonryStairs() { return b(stoneStem() + "_stairs"); }
    public BlockState masonrySlab() { return b(stoneStem() + "_slab"); }
    public BlockState masonryWall() { return b(stoneStem() + "_wall"); }
    /** Foundations and terrace walls: rough stone in any palette. */
    public BlockState foundation() { return stone.equals("sandstone") ? b("sandstone") : stone.equals("mud_bricks") ? b("packed_mud") : Blocks.COBBLESTONE.defaultBlockState(); }
    public BlockState foundationAlt() { return stone.equals("sandstone") ? b("smooth_sandstone") : stone.equals("mud_bricks") ? b("mud_bricks") : Blocks.MOSSY_COBBLESTONE.defaultBlockState(); }

    // ---- glass, light -----------------------------------------------------------------------------------------------
    public BlockState window() { return Blocks.GLASS_PANE.defaultBlockState(); }

    private String woodLog() {
        return switch (wood) {
            case "crimson", "warped" -> wood + "_stem";
            default -> wood + "_log";
        };
    }

    private String roofWood() {
        return switch (wood) {
            case "birch" -> "spruce";
            case "oak" -> cold ? "spruce" : "dark_oak";
            case "acacia" -> "acacia";
            case "jungle" -> "jungle";
            default -> wood;
        };
    }

    private String stoneStem() {
        return switch (stone) {
            case "stone_bricks" -> "stone_brick";
            case "mud_bricks" -> "mud_brick";
            case "tuff_bricks" -> "tuff_brick";
            case "deepslate" -> "cobbled_deepslate";
            default -> stone;
        };
    }

    /** A block by vanilla name; air if the name is unknown (never throws). */
    public static BlockState b(String name) {
        Block block = BuiltInRegistries.BLOCK.getValue(Identifier.fromNamespaceAndPath("minecraft", name));
        return block == null ? Blocks.AIR.defaultBlockState() : block.defaultBlockState();
    }

    /**
     * The palette of a settlement from its central biome and climate.
     *
     * @param tAnn annual mean temperature (degC)
     * @param hi   moisture index P/PET
     * @param pick a random number in [0, 1) for the choices between equals
     */
    public static Palette of(TDBiome biome, float tAnn, float hi, float pick) {
        return of(biome, tAnn, tAnn + 9f, hi, pick, Province.ORDINARY, false);
    }

    /**
     * The palette of a settlement from its central biome, climate and rock.
     *
     * @param tAnn      annual mean temperature (degC)
     * @param warmMonth mean of the warmest month (degC)
     * @param hi        moisture index P/PET
     * @param pick      a random number in [0, 1) for the choices between equals
     * @param rock      {@code BiomeClassifier.province} at the settlement
     * @param coast     the settlement stands on the sea
     */
    public static Palette of(TDBiome biome, float tAnn, float warmMonth, float hi, float pick, Province rock, boolean coast) {
        return of(biome, tAnn, warmMonth, hi, pick, rock, coast, false);
    }

    /** The same, {@code south} of the equator or not. */
    public static Palette of(TDBiome biome, float tAnn, float warmMonth, float hi, float pick, Province rock, boolean coast, boolean south) {
        TDBiome.Group g = biome == null ? TDBiome.Group.PLAINS : biome.base().group;
        String path = biome == null ? "" : biome.base().path;
        boolean arid = hi < 0.45f, cold = tAnn < 5f;
        boolean wooded = g == TDBiome.Group.FOREST || g == TDBiome.Group.TEMPERATE_RAINFOREST;
        String wood;
        if (path.contains("birch") || path.contains("aspen")) wood = "birch";
        else if (path.contains("cherry")) wood = "cherry";
        else if (g == TDBiome.Group.SAVANNA || (arid && tAnn > 18f)) wood = "acacia";
        else if (tAnn > 22f && hi > 1.0f) wood = "jungle";
        else if (g == TDBiome.Group.WETLAND && tAnn > 18f) wood = "mangrove";
        else if (cold || g == TDBiome.Group.TUNDRA || path.contains("boreal") || path.contains("taiga")
                || path.contains("conifer") || path.contains("pine") || path.contains("spruce")) wood = "spruce";
        else if (path.contains("beech") || path.contains("old_growth")) wood = pick < 0.5f ? "dark_oak" : "oak";
        else wood = pick < 0.75f ? "oak" : "spruce";
        String stone;
        if (arid && tAnn > 15f) stone = pick < 0.6f ? "mud_bricks" : "sandstone";
        else if (arid) stone = "cobblestone";
        else if (path.contains("basalt") || path.contains("lava") || path.contains("volcan")) stone = "deepslate";
        else stone = pick < 0.55f ? "cobblestone" : "stone_bricks";
        if (rock == Province.VOLCANIC && !(arid && tAnn > 15f)) stone = pick < 0.4f ? "deepslate" : "tuff_bricks";
        if (rock == Province.SANDSTONE && path.matches(".*(badlands|canyon|painted|slickrock).*")) stone = "red_sandstone";
        // moss needs moisture through the year, some warmth, and thrives in sea air
        float wet = Math.max(0f, Math.min(1f, (hi - 0.4f) / 0.95f)) * Math.max(0.3f, Math.min(1f, (warmMonth - 1f) / 10f));
        if (coast) wet = Math.min(1f, wet * 1.15f + 0.05f * Math.min(1f, hi));
        return new Palette(wood, stone, arid, cold, wooded, rock, Tradition.of(biome, tAnn, warmMonth, hi, coast), wet, south);
    }
}
