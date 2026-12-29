package com.github.xandergos.terraindiffusionmc.trees.block;

import com.github.xandergos.terraindiffusionmc.trees.core.CrownKind;
import com.github.xandergos.terraindiffusionmc.trees.core.Wood;
import net.fabricmc.fabric.api.registry.FlammableBlockRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;

/** Registers the blocks of living trees. */
public final class LivingBlocks {
    public static final String MOD_ID = "terrain-diffusion-mc";

    /** Crowns of palms, tree ferns and rosette trees. */
    public static CrownBlock crown;
    /** The seedling of every tree and shrub. */
    public static SeedlingBlock seedling;

    private LivingBlocks() {
    }

    public static void register() {
        make();
        FlammableBlockRegistry fire = FlammableBlockRegistry.getDefaultInstance();
        for (LivingWood w : LivingWood.all()) {
            if (w.palm != null) fire.add(w.palm, 5, 5);
            if (w.branch != null) fire.add(w.branch, 5, 5);
            if (w.trunk != null) fire.add(w.trunk, 3, 3);
        }
        fire.add(crown, 30, 60);
    }

    /** The blocks alone: checks without a game have no fire. */
    public static void make() {
        for (LivingWood w : LivingWood.all()) {
            if (!w.thick) {
                w.palm = add(w.id + "_stem", w, p -> w.wet ? new PalmTrunkBlock.Wet(w, p.noOcclusion()) : new PalmTrunkBlock(w, p.noOcclusion()));
                continue;
            }
            if (!w.trunkOnly) w.branch = add(w.id + "_branch", w, p -> w.wet ? new BranchBlock.Wet(w, p.noOcclusion()) : new BranchBlock(w, p.noOcclusion()));
            w.trunk = add(w.id + "_trunk", w, p -> w.wet ? new TrunkBlock.Wet(w, p.dynamicShape()) : new TrunkBlock(w, p.dynamicShape()));
        }
        crown = add("crown", LivingWood.get("palm"), p -> new CrownBlock(LivingWood.get("palm"),
                p.noOcclusion().sound(net.minecraft.world.level.block.SoundType.GRASS).mapColor(net.minecraft.world.level.material.MapColor.PLANT)));
        Identifier id = Identifier.fromNamespaceAndPath(MOD_ID, "seedling");
        seedling = Registry.register(BuiltInRegistries.BLOCK, id, new SeedlingBlock(BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id)).mapColor(net.minecraft.world.level.material.MapColor.PLANT).noCollision()
                .instabreak().sound(net.minecraft.world.level.block.SoundType.GRASS).pushReaction(PushReaction.DESTROY)));
    }

    private static <T extends Block> T add(String name, LivingWood w, java.util.function.Function<BlockBehaviour.Properties, T> f) {
        Identifier id = Identifier.fromNamespaceAndPath(MOD_ID, name);
        return Registry.register(BuiltInRegistries.BLOCK, id, f.apply(BlockBehaviour.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id)).mapColor(w.color()).sound(w.sound).strength(2f)
                .ignitedByLava().pushReaction(PushReaction.BLOCK)));
    }

    public static BlockState crown(CrownKind kind, int size, boolean water) {
        return crown.of(kind, size, water);
    }

    /** The block state of a packed cell ({@link Wood}) in the wood given. */
    public static BlockState state(LivingWood wood, int packed, boolean water) {
        if (Wood.isPalm(packed)) return PalmTrunkBlock.of(wood.palm != null ? wood.palm : LivingWood.get("palm").palm, packed, water);
        return switch (Wood.kind(packed)) {
            case Wood.BRANCH -> (wood.branch != null ? wood : LivingWood.bare()).branch.of(Wood.dir(packed), Wood.radius(packed), water);
            case Wood.CORE -> wood.trunk.withWater(wood.trunk.defaultBlockState().setValue(TrunkBlock.CELL, TrunkBlock.coreCell(Wood.radius(packed))), water);
            default -> wood.trunk.withWater(wood.trunk.defaultBlockState().setValue(TrunkBlock.CELL,
                    TrunkBlock.shellCell(Wood.toCoreX(packed), Wood.toCoreZ(packed))), water);
        };
    }
}
