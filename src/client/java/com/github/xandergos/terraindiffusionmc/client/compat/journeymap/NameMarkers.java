package com.github.xandergos.terraindiffusionmc.client.compat.journeymap;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.client.map.KnownNames;
import com.github.xandergos.terraindiffusionmc.explorer.MapNamesPayload;
import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.display.MarkerOverlay;
import journeymap.api.v2.client.event.MappingEvent;
import journeymap.api.v2.client.model.MapImage;
import journeymap.api.v2.client.model.TextProperties;
import journeymap.api.v2.common.Context;
import journeymap.api.v2.common.event.ClientEventRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * JourneyMap: the names of rivers, peaks, ranges, lakes, islands and seas the player knows, on the full-screen map:
 * water blue, continents, seas and ranges in spaced capitals, a triangle on a peak (on the minimap too). The larger a
 * thing, the farther out its name is seen. The client's thread only.
 */
final class NameMarkers implements KnownNames.Listener {
    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion");
    private static final String MOD_ID = TerrainDiffusionMc.MOD_ID;
    private static final int PICTURE = 48;

    private final IClientAPI api;
    private final Map<String, MarkerOverlay> shown = new HashMap<>();
    private boolean failed;

    NameMarkers(IClientAPI api) {
        this.api = api;
        ClientEventRegistry.MAPPING_EVENT.subscribe(MOD_ID, e -> {
            if (e.getStage() == MappingEvent.Stage.MAPPING_STARTED) Minecraft.getInstance().execute(this::redraw);
        });
        KnownNames.setListener(this);
    }

    @Override
    public void redraw() {
        for (MarkerOverlay m : shown.values()) remove(m);
        shown.clear();
        for (MapNamesPayload.Entry e : KnownNames.all()) changed(e);
    }

    @Override
    public void changed(MapNamesPayload.Entry e) {
        MarkerOverlay old = shown.remove(e.key());
        if (old != null) remove(old);
        if (!ClientSettings.mapNames()) return;
        try {
            MarkerOverlay m = marker(e);
            api.show(m);
            shown.put(e.key(), m);
        } catch (Throwable t) {
            warn(t);
        }
    }

    private void remove(MarkerOverlay m) {
        try {
            api.remove(m);
        } catch (Throwable t) {
            warn(t);
        }
    }

    private void warn(Throwable t) {
        if (!failed) LOG.warn("JourneyMap would not show the names", t);
        failed = true;
    }

    private static MarkerOverlay marker(MapNamesPayload.Entry e) {
        boolean peak = e.kind() == MapNamesPayload.Kind.PEAK || e.kind() == MapNamesPayload.Kind.VOLCANO, more = e.kind() == MapNamesPayload.Kind.RIVER && !e.key().endsWith("#0");
        int size = peak ? 13 : 1, colour, zoom, up;   // (JourneyMap's zoom is pixels per 512 blocks)
        float scale;
        switch (e.kind()) {
            case CONTINENT -> { colour = 0xFFF6E4; zoom = 1; scale = 2f; up = 34; }
            case ISLAND -> { colour = 0xFFF6E4; zoom = 2; scale = 1.5f; up = 26; }
            case SEA -> { colour = 0x9CCBFF; zoom = 1; scale = 1.8f; up = 0; }
            case GULF -> { colour = 0x9CCBFF; zoom = 2; scale = 1.4f; up = -20; }
            case LAKE -> { colour = 0x9CCBFF; zoom = 8; scale = 1.2f; up = 0; }
            case RANGE -> { colour = 0xF0DCB8; zoom = 2; scale = 1.4f; up = 14; }
            case RIVER -> { colour = 0x9CCBFF; zoom = more ? 64 : 16; scale = 1f; up = 0; }
            case VOLCANO -> { colour = 0xFFC7A8; zoom = 4; scale = 1.1f; up = -14; }
            default -> { colour = 0xFFE9C9; zoom = 4; scale = 1.1f; up = -14; }
        }
        MapImage icon = new MapImage(Identifier.fromNamespaceAndPath(MOD_ID, "textures/gui/journeymap/" + (peak ? "peak" : "name_only") + ".png"), PICTURE, PICTURE)
                .setDisplayWidth(size).setDisplayHeight(size).centerAnchors().setBlur(true);
        MarkerOverlay m = new MarkerOverlay(MOD_ID, new BlockPos(e.x(), 64, e.z()), icon);
        m.setDimension(Level.OVERWORLD);
        m.setOverlayGroupName("names");
        m.setDisplayOrder(peak ? 60 : 50);
        m.setMinZoom(zoom);
        boolean spaced = e.kind() == MapNamesPayload.Kind.CONTINENT || e.kind() == MapNamesPayload.Kind.SEA || e.kind() == MapNamesPayload.Kind.RANGE;
        m.setLabel(spaced ? String.join(" ", e.name().toUpperCase(Locale.ROOT).split("")) : e.name());
        if (peak) m.setTitle(e.name() + "\n" + String.format(Locale.ROOT, "%,d m", e.height()));
        m.setTextProperties(new TextProperties().setActiveUIs(Context.UI.Fullscreen).setMinZoom(zoom).setScale(scale)
                .setOffsetY(up).setColor(colour).setBackgroundOpacity(0f).setFontShadow(true));
        return m;
    }
}
