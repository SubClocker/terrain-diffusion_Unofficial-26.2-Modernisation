package com.github.xandergos.terraindiffusionmc.client;

import com.github.xandergos.terraindiffusionmc.farming.FarmInfoPayload;
import com.github.xandergos.terraindiffusionmc.farming.FarmModel;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * The farming line of the weather HUD: the soil and the crop's verdict, from the server's {@link FarmInfoPayload}, while
 * the crosshair is on that farmland or crop, e.g. {@code Soil: rich · Wheat: good ×1.4}.
 */
public final class FarmHud {
    private FarmHud() {
    }

    private static volatile FarmInfoPayload last;
    private static volatile long receivedAt;

    public static void init() {
        ClientPlayNetworking.registerGlobalReceiver(FarmInfoPayload.TYPE, (payload, context) -> {
            last = payload;
            receivedAt = System.currentTimeMillis();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> last = null);
    }

    /** The line to show, or null. Client thread. */
    public static String line() {
        FarmInfoPayload p = last;
        if (p == null || p.pos() == FarmInfoPayload.CLEAR || System.currentTimeMillis() - receivedAt > 8000) return null;
        Minecraft mc = Minecraft.getInstance();
        HitResult hr = mc.hitResult;
        if (!(hr instanceof BlockHitResult bhr) || hr.getType() != HitResult.Type.BLOCK) return null;
        if (bhr.getBlockPos().asLong() != p.pos()) return null;
        StringBuilder sb = new StringBuilder();
        FarmModel.SoilClass soil = FarmModel.SoilClass.byOrdinal(p.soilClass());
        if (soil != null) {
            sb.append(I18n.get("terrain-diffusion-mc.hud.soil",
                    I18n.get("terrain-diffusion-mc.soil." + soil.key)));
            if (p.worked() > 0) sb.append(' ').append(I18n.get("terrain-diffusion-mc.hud.soil_worked", p.worked()));
        }
        FarmModel.Crop crop = FarmModel.Crop.byOrdinal(p.crop());
        FarmModel.Verdict verdict = FarmModel.Verdict.byOrdinal(p.verdict());
        if (crop != null && verdict != null) {
            if (!sb.isEmpty()) sb.append(" · ");
            sb.append(I18n.get("terrain-diffusion-mc.crop." + crop.key)).append(": ")
                    .append(I18n.get("terrain-diffusion-mc.crop.verdict." + verdict.key));
            if (p.mTenths() > 0) sb.append(" ×").append(p.mTenths() / 10).append('.').append(p.mTenths() % 10);
            if ((p.flags() & FarmInfoPayload.GREENHOUSE) != 0) {
                sb.append(" (").append(I18n.get("terrain-diffusion-mc.crop.greenhouse")).append(')');
            } else if ((p.flags() & FarmInfoPayload.SHED) != 0) {
                sb.append(" (").append(I18n.get("terrain-diffusion-mc.crop.roof")).append(')');
            }
        }
        return sb.isEmpty() ? null : sb.toString();
    }
}
