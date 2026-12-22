package com.github.xandergos.terraindiffusionmc.client.shader.waves;

import com.github.xandergos.terraindiffusionmc.weather.ClientWeather;
import com.github.xandergos.terraindiffusionmc.weather.core.FieldCodec;
import com.github.xandergos.terraindiffusionmc.weather.core.FieldIds;

/**
 * The client's sea state, stepped once for each AIR page of the weather, whoever asks first: the shader packs' texture or
 * the surf. Render thread.
 */
public final class SeaStates {
    private static final SeaStateMemory MEMORY = new SeaStateMemory();
    private static FieldCodec.Page last, lastFar;
    private static float[] texels;
    private static FarSwell.Region region;

    private SeaStates() {
    }

    public static SeaStateMemory memory() {
        return MEMORY;
    }

    public static void clear() {
        MEMORY.clear();
        last = lastFar = null;
        texels = null;
        region = null;
    }

    /** The sea state's texels ({@link SeaStateMemory}) for a page; null without its winds. */
    public static float[] step(FieldCodec.Page page) {
        if (page == null) return null;
        if (page == last) return texels;
        float[] u = page.get(FieldIds.U10), v = page.get(FieldIds.V10);
        last = page;
        if (u == null || v == null) return texels = null;
        MEMORY.setFar(far(page));
        return texels = MEMORY.step(page.gameTime, page.originX, page.originZ, page.cellBlocks, page.nx, page.nz, u, v,
                page.get(FieldIds.WAVE_HS), page.get(FieldIds.WAVE_TP), page.get(FieldIds.WATER_KIND), page.get(FieldIds.ZG),
                page.get(FieldIds.WATER_DEPTH));
    }

    private static FarSwell.Swell far(FieldCodec.Page page) {
        FieldCodec.Page f = ClientWeather.pages().far();
        if (f == null) return FarSwell.Swell.NONE;
        double x = page.originX + 0.5 * page.nx * page.cellBlocks, z = page.originZ + 0.5 * page.nz * page.cellBlocks;
        if (f != lastFar) {
            float[] u = f.get(FieldIds.U10), v = f.get(FieldIds.V10);
            region = u == null || v == null ? null
                    : FarSwell.region(x, z, f.originX, f.originZ, f.cellBlocks, f.nx, f.nz, u, v, f.get(FieldIds.ZG), f.mpb);
            lastFar = f;
        }
        if (region == null) return FarSwell.Swell.NONE;
        return FarSwell.at(page.gameTime * SeaStateMemory.TAU_PER_TICK, region, MEMORY.at(x, z, page.cellBlocks));
    }
}
