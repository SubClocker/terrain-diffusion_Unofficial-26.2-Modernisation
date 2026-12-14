package com.github.xandergos.terraindiffusionmc.mixin.client;

import com.github.xandergos.terraindiffusionmc.client.tint.TintField;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundChunksBiomesPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A chunk's biomes can change without the chunk being sent again ({@code /fillbiome}, other mods): the
 * smooth biome colours then sample the chunk again ({@link TintField#onBiomesChanged}). The handler
 * hands itself to the main thread first, so the tail runs there, after the biomes were replaced.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerBiomesMixin {
    @Inject(method = "handleChunksBiomes", at = @At("TAIL"))
    private void terrainDiffusion$resampleTint(ClientboundChunksBiomesPacket packet, CallbackInfo ci) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        for (ClientboundChunksBiomesPacket.ChunkBiomeData d : packet.chunkBiomeData()) {
            TintField.onBiomesChanged(level, d.pos().x(), d.pos().z());
        }
    }
}
