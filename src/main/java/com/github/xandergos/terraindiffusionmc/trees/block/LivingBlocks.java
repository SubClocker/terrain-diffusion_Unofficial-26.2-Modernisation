package com.github.xandergos.terraindiffusionmc.trees.block;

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

    /** The seedling of every tree and shrub. */
    public static SeedlingBlock seedling;

    private LivingBlocks() {
    }

    public static void register() {
        for (LivingWood w : LivingWood.all()) {
            w.branch = add(w.id + "_branch", w, p -> new BranchBlock(w, p.noOcclusion()));
            w.trunk = add(w.id + "_trunk", w, p -> new TrunkBlock(w, p.dynamicShape()));
            FlammableBlockRegistry.getDefaultInstance().add(w.branch, 5, 5);
            FlammableBlockRegistry.getDefaultInstance().add(w.trunk, 3, 3);
        }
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

    /** The block state of a packed cell ({@link Wood}) in the wood given. */
    public static BlockState state(LivingWood wood, int packed, boolean water) {
        return switch (Wood.kind(packed)) {
            case Wood.BRANCH -> wood.branch.defaultBlockState().setValue(BranchBlock.FROM, Wood.dir(packed))
                    .setValue(BranchBlock.RADIUS, Wood.radius(packed)).setValue(LivingWoodBlock.WATERLOGGED, water);
            case Wood.CORE -> wood.trunk.defaultBlockState().setValue(TrunkBlock.CELL, TrunkBlock.coreCell(Wood.radius(packed)))
                    .setValue(LivingWoodBlock.WATERLOGGED, water);
            default -> wood.trunk.defaultBlockState().setValue(TrunkBlock.CELL,
                    TrunkBlock.shellCell(Wood.toCoreX(packed), Wood.toCoreZ(packed))).setValue(LivingWoodBlock.WATERLOGGED, water);
        };
    }
}
