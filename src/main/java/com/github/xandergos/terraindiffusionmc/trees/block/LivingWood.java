package com.github.xandergos.terraindiffusionmc.trees.block;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The woods living trees are made of: every vanilla log, with and without its bark, dead wood grey from the weather,
 * charred wood, the ringed stems of palms and the flesh of cacti. Bark and end grain are the textures the current
 * resource pack gives the log; the item dropped is the ordinary log.
 */
public final class LivingWood {
    private static final List<LivingWood> ALL = new ArrayList<>();
    private static final Map<String, LivingWood> BY_ID = new HashMap<>();
    static final String[] VANILLA = {"oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak"};

    static {
        for (String w : VANILLA) {
            boolean cherry = w.equals("cherry");
            LivingWood bark = new LivingWood(w, w + "_log", w + "_log", w + "_log_top", 0xFFFFFF, true,
                    cherry ? SoundType.CHERRY_WOOD : SoundType.WOOD);
            LivingWood bare = new LivingWood("stripped_" + w, "stripped_" + w + "_log", "stripped_" + w + "_log",
                    "stripped_" + w + "_log_top", 0xFFFFFF, true, bark.sound);
            bare.trunkOnly = !w.equals("birch") && !w.equals("mangrove");
            bark.wet = w.equals("spruce") || w.equals("mangrove");
            bark.stripped = bare;
        }
        new LivingWood("weathered", "stripped_spruce_log", "stripped_pale_oak_log", "stripped_pale_oak_log_top", 0xB4AEA6, true, SoundType.WOOD);
        new LivingWood("palm", "jungle_log", "terrain-diffusion-mc:block/palm_bark", "jungle_log_top", 0xC9BBA6, false, SoundType.WOOD);
        new LivingWood("palm_boots", "jungle_log", "terrain-diffusion-mc:block/palm_boots", "jungle_log_top", 0xA68A6B, false, SoundType.WOOD);
        BY_ID.get("palm").wet = BY_ID.get("palm_boots").wet = true;
        new LivingWood("cactus", "cactus", "cactus_side", "cactus_top", 0xFFFFFF, true, SoundType.WOOL);
        new LivingWood("fern", "jungle_log", "terrain-diffusion-mc:block/palm_boots", "jungle_log_top", 0x6E5540, false, SoundType.WOOD);
        new LivingWood("charred", "", "dark_oak_log", "dark_oak_log_top", 0x6A6460, true, SoundType.WOOD);
    }

    public final String id;
    /** Position in {@link #all()}. */
    public final int index;
    /** The vanilla log that drops, or "" (charred wood drops charcoal). */
    public final String log;
    public final String bark, end;
    /** Constant colour multiplied onto the textures. */
    public final int tint;
    public final boolean thick;
    /** Drawn with the ribs of a cactus. */
    public final boolean ribbed;
    public final SoundType sound;
    /**
     * Whether trees of this wood stand in water (bald cypress, mangrove, palms of the swamps): only these pay block
     * states for it.
     */
    boolean wet;
    /** A stripped wood no tree grows in comes as trunk only; thin stems stripped of their bark are {@link #bare}. */
    boolean trunkOnly;
    private LivingWood stripped;
    BranchBlock branch;
    TrunkBlock trunk;
    /** Stem of palms, which have neither branches nor trunks of other trees ({@link #thick} false). */
    PalmTrunkBlock palm;

    private LivingWood(String id, String log, String bark, String end, int tint, boolean thick, SoundType sound) {
        this.id = id;
        this.index = ALL.size();
        this.log = log;
        this.bark = bark;
        this.end = end;
        this.tint = tint;
        this.thick = thick;
        this.sound = sound;
        this.ribbed = id.equals("cactus");
        ALL.add(this);
        BY_ID.put(id, this);
    }

    public static List<LivingWood> all() {
        return ALL;
    }

    /** The wood of this name ("oak", "stripped_birch"...); oak for an unknown one. */
    public static LivingWood get(String id) {
        LivingWood w = BY_ID.get(id);
        return w != null ? w : ALL.get(0);
    }

    /** The pale wood of thin stems and branches whose bark somebody took off. */
    public static LivingWood bare() {
        return BY_ID.get("stripped_birch");
    }

    /** This wood without its bark; itself when it has none. */
    public LivingWood stripped() {
        return stripped != null ? stripped : this;
    }

    /** This wood with its bark on; itself when it never had any. */
    public LivingWood unstripped() {
        for (LivingWood w : ALL) if (w.stripped == this) return w;
        return this;
    }

    public boolean hasBark() {
        return stripped != null;
    }

    /** Null for a wood that comes as trunk only. */
    public BranchBlock branch() {
        return branch;
    }

    public TrunkBlock trunk() {
        return trunk;
    }

    public PalmTrunkBlock palm() {
        return palm;
    }

    /** The blocks this wood comes in. */
    public List<LivingWoodBlock> blocks() {
        return palm != null ? List.of(palm) : branch == null ? List.of(trunk) : List.of(branch, trunk);
    }

    /** The log block whose look and drops this wood has. */
    public Block logBlock() {
        return BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(log.isEmpty() ? "dark_oak_log" : log));
    }

    MapColor color() {
        return logBlock().defaultMapColor();
    }
}
