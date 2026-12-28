package com.github.xandergos.terraindiffusionmc.mixin;

import com.github.xandergos.terraindiffusionmc.cubic.TrueSize;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.level.storage.LevelSummary;
import net.minecraft.world.level.storage.LevelVersion;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The mark of a 1:1 world in the list of worlds: such a world is one of ours where it can be played. Where it can't, it stays what the game
 * takes it for, a world it must not open; only its Play button works, because that leads to the sentence that says why.
 */
@Mixin(LevelSummary.class)
public abstract class LevelSummaryTrueSizeMixin {
    @Shadow
    @Final
    private LevelVersion levelVersion;

    @Shadow
    public abstract boolean isLocked();

    @Shadow
    public abstract boolean requiresManualConversion();

    @Unique
    private boolean terrainDiffusionMc$trueSize() {
        return levelVersion != null && TrueSize.marked(levelVersion.minecraftVersion());
    }

    @Inject(method = "isCompatible", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusionMc$oneOfOurs(CallbackInfoReturnable<Boolean> cir) {
        if (terrainDiffusionMc$trueSize()) cir.setReturnValue(TrueSize.obstacle() == null);
    }

    @Inject(method = "primaryActionActive", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusionMc$askWhy(CallbackInfoReturnable<Boolean> cir) {
        if (terrainDiffusionMc$refused()) cir.setReturnValue(true);
    }

    @Inject(method = "createInfo", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusionMc$say(CallbackInfoReturnable<Component> cir) {
        if (terrainDiffusionMc$refused()) cir.setReturnValue(Component.translatable("terrain-diffusion-mc.true_size.in_list").withStyle(ChatFormatting.RED));
    }

    @Inject(method = "getWorldVersionName", at = @At("HEAD"), cancellable = true)
    private void terrainDiffusionMc$name(CallbackInfoReturnable<MutableComponent> cir) {
        if (terrainDiffusionMc$trueSize()) cir.setReturnValue(TrueSize.shown(levelVersion.minecraftVersionName()));
    }

    @Unique
    private boolean terrainDiffusionMc$refused() {
        return terrainDiffusionMc$trueSize() && TrueSize.obstacle() != null && !isLocked() && !requiresManualConversion();
    }
}
