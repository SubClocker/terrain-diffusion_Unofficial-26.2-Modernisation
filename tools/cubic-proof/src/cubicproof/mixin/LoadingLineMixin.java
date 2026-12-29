package cubicproof.mixin;

import cubicproof.LoadingLine;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Test-only: notes the mod's line on the loading screen each time it is drawn. */
@Mixin(GuiGraphicsExtractor.class)
public class LoadingLineMixin {
    @Inject(method = "centeredText(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V", at = @At("HEAD"))
    private void cubicproof$line(Font font, Component text, int x, int y, int colour, CallbackInfo ci) {
        if (text.getContents() instanceof TranslatableContents t && t.getKey().startsWith("terrain-diffusion-mc.loading.")) LoadingLine.drawn(t.getKey(), text.getString());
    }
}
