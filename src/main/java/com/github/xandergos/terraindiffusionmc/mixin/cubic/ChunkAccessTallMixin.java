package com.github.xandergos.terraindiffusionmc.mixin.cubic;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every column of a tall world, half-made, loaded or received, starts with shared sections. */
@Mixin(ChunkAccess.class)
public abstract class ChunkAccessTallMixin {
    @Shadow
    @Final
    protected LevelChunkSection[] sections;

    @Inject(method = "replaceMissingSections", at = @At("HEAD"), cancellable = true)
    private static void td$share(PalettedContainerFactory factory, LevelChunkSection[] sections, CallbackInfo ci) {
        if (sections.length <= SharedSection.GAME_MOST) return;
        SharedSection.fill(factory, sections);
        ci.cancel();
    }

    @WrapOperation(method = "fillBiomesFromNoise", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;fillBiomesFromNoise(Lnet/minecraft/world/level/biome/BiomeResolver;Lnet/minecraft/world/level/biome/Climate$Sampler;III)V"))
    private void td$biomes(LevelChunkSection s, BiomeResolver resolver, Climate.Sampler sampler, int x, int y, int z, Operation<Void> op) {
        if (!(s instanceof SharedSection h)) {
            op.call(s, resolver, sampler, x, y, z);
            return;
        }
        LevelChunkSection own = h.own();
        op.call(own, resolver, sampler, x, y, z);
        int i = ((ChunkAccess) (Object) this).getSectionIndexFromSectionY(y >> 2);
        SharedSection.put(sections, i, h.shared(own, i > 0 ? sections[i - 1] : null));
    }
}
