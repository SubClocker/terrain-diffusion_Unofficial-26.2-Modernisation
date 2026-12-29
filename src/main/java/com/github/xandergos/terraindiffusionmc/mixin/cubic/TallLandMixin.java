package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.LandFirst;
import com.github.xandergos.terraindiffusionmc.cubic.TallLand;
import com.github.xandergos.terraindiffusionmc.cubic.TallWorlds;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.TerrainDiffusionBiomeSource;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.Holder;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.apache.commons.lang3.mutable.MutableObject;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** The mod's own land in a world taller than the game knows: see {@link TallLand}. Every other land goes the game's way. */
@Mixin(NoiseBasedChunkGenerator.class)
public abstract class TallLandMixin {
    @Shadow
    @Final
    private Holder<NoiseGeneratorSettings> settings;
    @Shadow
    @Final
    private Supplier<Aquifer.FluidPicker> globalFluidPicker;

    @Unique
    private boolean td$tall(LevelHeightAccessor h) {
        return TallWorlds.tall(h) && SeaLevelShift.isOurs((ChunkGenerator) (Object) this);
    }

    @WrapMethod(method = "createBiomes")
    private CompletableFuture<ChunkAccess> td$landForBiomes(RandomState random, Blender blender, StructureManager structures, ChunkAccess c, Operation<CompletableFuture<ChunkAccess>> game) {
        return td$tall(c) ? LandFirst.biomes(c.getPos(), () -> game.call(random, blender, structures, c)) : game.call(random, blender, structures, c);
    }

    @WrapMethod(method = "fillFromNoise")
    private CompletableFuture<ChunkAccess> td$landForBlocks(Blender blender, RandomState random, StructureManager structures, ChunkAccess c, Operation<CompletableFuture<ChunkAccess>> game) {
        return td$tall(c) ? LandFirst.blocks(c.getPos(), () -> game.call(blender, random, structures, c)) : game.call(blender, random, structures, c);
    }

    @Inject(method = "doCreateBiomes", at = @At("HEAD"), cancellable = true)
    private void td$biomes(Blender blender, RandomState random, StructureManager structures, ChunkAccess c, CallbackInfo ci) {
        if (!td$tall(c) || !(((ChunkGenerator) (Object) this).getBiomeSource() instanceof TerrainDiffusionBiomeSource source)) return;
        TallLand.biomes(c, source, random.sampler());
        ci.cancel();
    }

    @Inject(method = "doFill", at = @At("HEAD"), cancellable = true)
    private void td$fill(Blender blender, StructureManager structures, RandomState random, ChunkAccess c, int minCell, int cells, CallbackInfoReturnable<ChunkAccess> cir) {
        if (!td$tall(c)) return;
        TallLand.fill(c, settings.value(), globalFluidPicker.get());
        cir.setReturnValue(c);
    }

    @Inject(method = "iterateNoiseColumn", at = @At("HEAD"), cancellable = true)
    private void td$column(LevelHeightAccessor h, RandomState random, int x, int z, MutableObject<NoiseColumn> all, Predicate<BlockState> test, CallbackInfoReturnable<OptionalInt> cir) {
        if (td$tall(h)) cir.setReturnValue(TallLand.column(h, settings.value(), globalFluidPicker.get(), x, z, all == null ? null : all::setValue, test));
    }

    @Inject(method = "buildSurface(Lnet/minecraft/server/level/WorldGenRegion;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/chunk/ChunkAccess;)V", at = @At("TAIL"))
    private void td$deep(WorldGenRegion region, StructureManager structures, RandomState random, ChunkAccess c, CallbackInfo ci) {
        if (td$tall(c)) TallLand.deep(c, settings.value().seaLevel());
    }

    /** The game's caves are made for 384 blocks; the metre world gets its own with the rock. */
    @Inject(method = "applyCarvers", at = @At("HEAD"), cancellable = true)
    private void td$noCarvers(WorldGenRegion region, long seed, RandomState random, BiomeManager biomes, StructureManager structures, ChunkAccess c, CallbackInfo ci) {
        if (td$tall(c)) ci.cancel();
    }
}
