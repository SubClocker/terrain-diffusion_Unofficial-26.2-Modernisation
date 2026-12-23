package com.github.xandergos.terraindiffusionmc.client.compat.journeymap;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.client.map.KnownSettlements;
import com.github.xandergos.terraindiffusionmc.village.CoastLights;
import com.github.xandergos.terraindiffusionmc.village.SettlementBook;
import com.github.xandergos.terraindiffusionmc.village.Sights;
import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.display.MarkerOverlay;
import journeymap.api.v2.client.event.MappingEvent;
import journeymap.api.v2.client.model.MapImage;
import journeymap.api.v2.client.model.TextProperties;
import journeymap.api.v2.common.Context;
import journeymap.api.v2.common.event.ClientEventRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * JourneyMap: the settlements, lights, monasteries and castles the player has discovered, with the signs the explorer has for them, on the full-screen map
 * and the minimap. Their names stand on the full-screen map, those of small places only near by; the mouse over a sign
 * tells its size and what it lives from. The client's thread only.
 */
final class SettlementMarkers implements KnownSettlements.Listener {
    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion");
    private static final String MOD_ID = TerrainDiffusionMc.MOD_ID, K = "terrain-diffusion-mc.village.", Q = "terrain-diffusion-mc.sight.";
    /** Side of the pictures of the signs (pixels). */
    private static final int PICTURE = 48;

    /**
     * How a settlement is shown: from how many buildings, its picture and that picture's size on the map, and from which
     * zoom its sign and its name are there (JourneyMap's zoom is pixels per 512 blocks).
     */
    private enum Sign {
        TOWN(30, 18, 2, 2), LARGE(20, 16, 2, 8), VILLAGE(8, 13, 4, 16), HAMLET(0, 9, 8, 32);

        final int from, size, zoom, nameZoom;

        Sign(int from, int size, int zoom, int nameZoom) {
            this.from = from;
            this.size = size;
            this.zoom = zoom;
            this.nameZoom = nameZoom;
        }

        static Sign of(int buildings) {
            for (Sign s : values()) if (buildings >= s.from) return s;
            return HAMLET;
        }

        String key() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    private final IClientAPI api;
    private final Map<Long, MarkerOverlay> shown = new HashMap<>();
    private boolean failed;

    SettlementMarkers(IClientAPI api) {
        this.api = api;
        // JourneyMap throws every mark away when it stops mapping a world
        ClientEventRegistry.MAPPING_EVENT.subscribe(MOD_ID, e -> {
            if (e.getStage() == MappingEvent.Stage.MAPPING_STARTED) Minecraft.getInstance().execute(this::redraw);
        });
        KnownSettlements.setListener(this);
    }

    @Override
    public void redraw() {
        reset();
        if (!ClientSettings.mapSettlements()) return;
        for (SettlementBook.Place p : KnownSettlements.all()) show(p.id(), () -> marker(p));
        for (Sights.Seen s : KnownSettlements.sights()) show(s.id(), () -> marker(s));
    }

    @Override
    public void reset() {
        for (MarkerOverlay m : shown.values()) remove(m);
        shown.clear();
    }

    @Override
    public void changed(SettlementBook.Place p) {
        MarkerOverlay old = shown.remove(p.id());
        if (old != null) remove(old);
        if (p.stands() && ClientSettings.mapSettlements()) show(p.id(), () -> marker(p));
    }

    @Override
    public void changed(Sights.Seen s) {
        MarkerOverlay old = shown.remove(s.id());
        if (old != null) remove(old);
        if (ClientSettings.mapSettlements()) show(s.id(), () -> marker(s));
    }

    private void remove(MarkerOverlay m) {
        try {
            api.remove(m);
        } catch (Throwable e) {
            warn(e);
        }
    }

    /** (The ids of the {@link Sights} are none of a settlement.) */
    private void show(long id, java.util.function.Supplier<MarkerOverlay> marker) {
        try {
            MarkerOverlay m = marker.get();
            api.show(m);
            shown.put(id, m);
        } catch (Throwable e) {
            warn(e);
        }
    }

    private void warn(Throwable e) {
        if (!failed) LOG.warn("JourneyMap would not show the settlements", e);
        failed = true;
    }

    private static MarkerOverlay marker(SettlementBook.Place p) {
        Sign s = Sign.of(p.buildings());
        MapImage icon = new MapImage(Identifier.fromNamespaceAndPath(MOD_ID, "textures/gui/journeymap/settlement_" + s.key() + ".png"), PICTURE, PICTURE)
                .setDisplayWidth(s.size).setDisplayHeight(s.size).centerAnchors().setBlur(true).setOpacity(p.built() ? 1f : 0.55f);
        MarkerOverlay m = new MarkerOverlay(MOD_ID, new BlockPos(p.x(), 64, p.z()), icon);
        m.setDimension(Level.OVERWORLD);
        m.setOverlayGroupName("settlements");
        m.setDisplayOrder(100 + p.buildings());
        m.setMinZoom(s.zoom);
        m.setLabel(p.name());
        String size = Component.translatable(K + (p.built() ? s.key() : "heard"), p.buildings()).getString(), lives = Component.translatable(K + "lives." + p.lives().name().toLowerCase(java.util.Locale.ROOT)).getString();
        m.setTitle(p.name() + "\n" + size + "\n" + lives);
        m.setTextProperties(new TextProperties().setActiveUIs(Context.UI.Fullscreen).setMinZoom(s.nameZoom)
                .setOffsetY(-(s.size / 2 + 7)).setColor(0xFFF6E4).setBackgroundOpacity(0.35f));   // (a negative offset is downwards)
        return m;
    }

    private static MarkerOverlay marker(Sights.Seen s) {
        boolean light = s.lamp() != null;
        boolean castle = s.kind() == Sights.Kind.CASTLE || s.kind() == Sights.Kind.PILLAGER_CASTLE;
        int size = light ? 20 : castle ? 15 + 3 * Math.clamp(s.size(), 0, 3) : s.size() < 1 ? 13 : s.size() < 4 ? 16 : 19, zoom = light ? 2 : 4;
        if (s.kind() == Sights.Kind.PILLAGER_CASTLE) size = size * 13 / 10;   // (its flag needs room above the tower)
        String sign = light ? "light" : castle ? s.ruin() ? "castle_ruin" : s.kind() == Sights.Kind.PILLAGER_CASTLE ? "castle_pillagers" : "castle" : s.ruin() ? "monastery_ruin" : "monastery";
        MapImage icon = new MapImage(Identifier.fromNamespaceAndPath(MOD_ID, "textures/gui/journeymap/" + sign + ".png"), PICTURE, PICTURE)
                .setDisplayWidth(size).setDisplayHeight(size).centerAnchors().setBlur(true);
        MarkerOverlay m = new MarkerOverlay(MOD_ID, new BlockPos(s.x(), 64, s.z()), icon);
        m.setDimension(Level.OVERWORLD);
        m.setOverlayGroupName("settlements");
        m.setDisplayOrder(90);
        m.setMinZoom(zoom);
        String name = KnownSettlements.name(s).getString();
        m.setLabel(s.name().isEmpty() ? name : KnownSettlements.sign(s).getString());
        m.setTitle(light ? name + "\n" + shows(s.lamp()).getString() + "\n" + Component.translatable(Q + "range", s.lamp().miles()).getString() : name);
        m.setTextProperties(new TextProperties().setActiveUIs(Context.UI.Fullscreen).setMinZoom(32)
                .setOffsetY(-(size / 2 + 7)).setColor(light ? 0xFFE6F7 : castle ? 0xFFF0DF : 0xE6F0FF).setBackgroundOpacity(0.35f));
        return m;
    }

    private static Component shows(CoastLights.Lamp l) {
        if (l.colour() == CoastLights.Colour.FIRE) return Component.translatable(Q + "fire");
        Component c = Component.translatable(Q + l.colour().name().toLowerCase(java.util.Locale.ROOT));
        return l.flashes() == 0 ? Component.translatable(Q + "steady", c) : l.flashes() == 1 ? Component.translatable(Q + "flash", c, l.seconds()) : Component.translatable(Q + "flashes", c, l.flashes(), l.seconds());
    }
}
