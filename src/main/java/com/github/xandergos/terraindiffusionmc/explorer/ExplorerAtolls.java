package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.PlanetMap;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The planet's atolls on the map, at the very places where the ground has their rings: marker, name and card. */
final class ExplorerAtolls {
    private ExplorerAtolls() {}

    /** @param ringKm radius of the ring were it round, @param sunkM how far the volcano has sunk since the reef began */
    record Atoll(String fid, ExplorerFeatures.Place at, double ringKm, double sunkM) {
        String name(Map<String, String> names) {
            return names.getOrDefault(fid, generated());
        }

        String generated() {
            return ExplorerFeatures.baseName(fid) + " Atoll";
        }
    }

    static List<Atoll> all(ExplorerFeatures.Features f) {
        PlanetMap map = LocalTerrainProvider.planetMap();
        List<Atoll> out = new ArrayList<>();
        if (map != null) for (double[] a : map.atollPlaces()) {
            double[] g = ExplorerRaster.geoOfNative(a[0], a[1]);
            long x = Math.round(g[1] / 360 * WorldPlanet.periodBlocks()), z = Math.round(WorldPlanet.blockZOf(g[0]));
            out.add(new Atoll("atoll:" + x + ":" + z, new ExplorerFeatures.Place(f.cellAt(g[0], g[1]), g[0], g[1], x, z, 3), a[2] / 1000, a[3]));
        }
        return out;
    }

    /** For the page's list of features. */
    static List<Object> json(ExplorerFeatures.Features f, Map<String, String> names) {
        List<Object> out = new ArrayList<>();
        for (Atoll a : all(f)) {
            Map<String, Object> o = ExplorerFeatures.named(a.fid, a.generated(), names);
            o.put("at", ExplorerFeatures.place(a.at));
            o.put("ring_km", Math.round(a.ringKm * 10) / 10.0);
            o.put("sunk_m", Math.round(a.sunkM));
            out.add(o);
        }
        return out;
    }

    /** For the points of an export: kind, name, id, place, what else is known. */
    static List<Object[]> points(ExplorerFeatures.Features f, Map<String, String> names) {
        List<Object[]> out = new ArrayList<>();
        for (Atoll a : all(f)) {
            Map<String, Object> more = new LinkedHashMap<>();
            more.put("ring_km", Math.round(a.ringKm * 10) / 10.0);
            more.put("sunk_m", Math.round(a.sunkM));
            out.add(new Object[]{"atoll", a.name(names), a.fid, a.at, more});
        }
        return out;
    }
}
