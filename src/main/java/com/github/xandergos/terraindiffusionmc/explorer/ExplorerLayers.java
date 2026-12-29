package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.PlanetMap;
import com.github.xandergos.terraindiffusionmc.weather.GlobalWeatherField;
import com.github.xandergos.terraindiffusionmc.world.WorldRock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The explorer's one list of layers: what each is called, its group, how it is drawn in each view, what it needs from
 * the server, its legend, and where it cannot be shown and why. The page builds its layer panel, its legends and the
 * export dialog from it ({@code /api/layers}), and the server renders its layers ({@link ExplorerPaint}) from the same
 * ids, so the block map, the globe, the flat and Robinson maps, the polar maps and the exports all share names,
 * colours, legends and on/off state.
 */
final class ExplorerLayers {
    private ExplorerLayers() {}

    /** Views of a layer: the block map, and the world views of a planet. */
    static final String[] VIEWS = {"map", "globe", "equi", "robin", "polar"};

    /**
     * A layer. {@code map}: how the block map draws it: "client" (the page from its tiles), "server" (server-rendered
     * tiles), "vector" (lines and symbols the page draws). {@code world}: the same for the world views ("server" for a
     * planet texture, "overlay" for what the page draws over it, null: not available). {@code export}: "raster",
     * "detail" (only with detail tiles: biomes, rivers), "vector" (as GeoJSON) or null.
     */
    record Layer(String id, String name, String group, String desc, String map, String world, String export, int needs,
                 boolean on, double op, boolean weather) {}

    static final int T = ExplorerRaster.TERRAIN, CL = ExplorerRaster.CLIMATE, B = ExplorerRaster.BIOME,
            W = ExplorerRaster.WEATHER, SUN = ExplorerRaster.SUN, TE = ExplorerRaster.TECT, R = ExplorerRaster.ROCK,
            FE = ExplorerRaster.FEAT, LA = ExplorerRaster.LAT;

    /** Layers with names, markers or lines the page draws over the picture (from /api/features). */
    static final java.util.Set<String> FEATURE_OVERLAY = java.util.Set.of("landmasses", "summits", "ocean_basins", "watersheds", "streams", "hazards");

    static final List<Layer> LAYERS = List.of(
            // ---- Terrain
            new Layer("satellite", "Satellite (true colour)", "Terrain",
                    "Ground and water as a satellite sees them (Blue Marble / Sentinel-2 tones), lit by the real sun, with today's clouds and their shadows.",
                    "server", "server", "raster", T | CL | B | W | SUN | R, false, 1.0, true),
            new Layer("relief", "Relief", "Terrain", "Height tint with hill shading (light from the north-west).",
                    "client", "server", "raster", T, true, 1.0, false),
            new Layer("elevation", "Elevation", "Terrain", "Height and depth tint without shading.",
                    "client", "server", "raster", T, false, 1.0, false),
            new Layer("physical", "Physical map", "Terrain", "Ground cover by biome (or climate when zoomed out), sea by depth, coastline.",
                    "client", "server", "raster", T | B, false, 1.0, false),
            new Layer("rivers", "Rivers & lakes", "Terrain", "The rivers and lakes carved into the detail tiles.",
                    "client", null, "detail", T, true, 1.0, false),
            new Layer("contours", "Contours", "Terrain", "Height lines traced from the tiles in view.",
                    "vector", null, null, 0, false, 0.8, false),
            new Layer("slope", "Slope", "Terrain", "Slope of the ground in degrees at the map's detail (gentler when zoomed out: the cells are wider). The readout adds the terrain ruggedness index (Riley et al. 1999) of the planet grid.",
                    "server", "server", "raster", T, false, 0.8, false),
            // ---- Geography (planet worlds: found on the whole planet's map)
            new Layer("landmasses", "Landmasses & peaks", "Geography", "Continents (at least 1 % of the planet) and islands, each with its highest point, and atolls; click one for its statistics, click a name to rename it.",
                    "server", "server", "raster", T | FE, false, 0.75, false),
            new Layer("summits", "Summits by prominence", "Geography", "Peaks with at least 400 m of topographic prominence on the planet grid, with prominence and isolation; the highest of each continent marked.",
                    "vector", "overlay", "vector", FE, false, 1.0, false),
            new Layer("ocean_basins", "Ocean basins", "Geography", "Deep-sea basins separated by ridges and continents, each with its deepest point.",
                    "server", "server", "raster", T | FE, false, 0.7, false),
            new Layer("watersheds", "Watersheds", "Geography", "Drainage basins by outlet, divides darker; endorheic basins (no outlet to the sea) hatched orange.",
                    "server", "server", "raster", T | FE, false, 0.75, false),
            new Layer("streams", "Rivers by size", "Geography", "The game's own rivers, wider lines for wider rivers, with their names and widths. Areas you look at are worked out one by one; until then a dashed line shows the planet map's estimate.",
                    "vector", "overlay", "vector", 0, false, 1.0, false),
            // ---- Climate
            new Layer("temperature", "Temperature (year)", "Climate", "Mean annual temperature at the ground.",
                    "client", "server", "raster", T, false, 0.75, false),
            new Layer("rainfall", "Annual rainfall", "Climate", "Yearly precipitation.",
                    "client", "server", "raster", T, false, 0.75, false),
            new Layer("seasons", "Seasons", "Climate", "Warmest or coldest month, or the annual range.",
                    "client", "server", "raster", T, false, 0.75, false),
            new Layer("koppen", "Köppen climate zones", "Climate", "Köppen-Geiger classes estimated from temperature, its spread, rainfall and its seasonality.",
                    "server", "server", "raster", T, false, 0.8, false),
            new Layer("biomes", "Biomes", "Climate", "The biome of each map pixel, as the world generator places them.",
                    "client", null, "detail", T | B, false, 0.85, false),
            new Layer("filter", "Climate filter", "Climate", "Greys out every place outside the climate filter's ranges.",
                    "client", "server", "raster", T, false, 0.7, false),
            new Layer("continentality", "Continentality", "Climate", "Conrad's (1946) index from the annual temperature range and the latitude; the readout adds the distance from the sea.",
                    "server", "server", "raster", T | LA, false, 0.75, false),
            new Layer("daylight", "Day length", "Climate", "Hours of daylight on the weather's date by latitude (SunModel): polar day and night inside the polar circles.",
                    "server", "server", "raster", LA, false, 0.7, true),
            new Layer("treeline", "Treeline & snowline", "Climate", "Above the treeline (warmest month below 10 degC) tan, above the climatic snowline (Ohmura et al. 1992) white, the last 400 m of forest green.",
                    "server", "server", "raster", T, false, 0.85, false),
            new Layer("growing", "Growing season", "Climate", "Days a year with a daily mean above 5 degC (the thermal growing season).",
                    "server", "server", "raster", T, false, 0.75, false),
            new Layer("crops", "Crop suitability", "Climate", "How well the farming model's crops grow in the open climate: its cardinal temperatures over the year, water (P/PET) and soil base. The readout names the best crop.",
                    "server", "server", "raster", T | LA, false, 0.75, false),
            new Layer("wind", "Prevailing wind", "Climate", "Yearly-mean surface wind of the climate tiles (arrows downwind).",
                    "vector", null, null, 0, false, 0.9, false),
            // ---- Weather now
            new Layer("clouds", "Clouds now", "Weather now", "Low, mid and high cloud cover now: as seen from space, by level, or by cloud type.",
                    "server", "server", "raster", W | SUN, false, 0.9, true),
            new Layer("temp_now", "Temperature now (2 m)", "Weather now", "Air temperature at 2 m now.",
                    "server", "server", "raster", W, false, 0.7, true),
            new Layer("wind_now", "Wind now (10 m)", "Weather now", "Wind at 10 m now: speed in colour, arrows downwind.",
                    "server", "server", "raster", W, false, 0.6, true),
            new Layer("precip_now", "Precipitation now", "Weather now", "Rain, snow, sleet and thunderstorms now (mm/h).",
                    "server", "server", "raster", W, false, 0.85, true),
            new Layer("pressure", "Pressure (sea level)", "Weather now", "Sea-level pressure.",
                    "server", "server", "raster", W, false, 0.6, true),
            new Layer("daynight", "Day & night", "Weather now", "Daylight, the civil, nautical and astronomical twilights and night now, from the mod's sun: on a planet at each place's latitude and local solar time (world clock + longitude / 15 h).",
                    "server", "server", "raster", SUN, false, 1.0, true),
            new Layer("timezones", "Time zones", "Weather now", "Nautical time zones of 15° (UTC−12 to UTC+12, offset = round(longitude / 15) h), the date line at ±180°, each zone's clock now, and the day, twilights and night of the moment.",
                    "server", "server", "raster", SUN | LA, false, 0.9, true),
            // ---- Geology
            new Layer("rock", "Surface rock", "Geology", "Rock province at the surface (the strata the world generator lays).",
                    "server", "server", "raster", T | R, false, 0.65, false),
            new Layer("ice", "Ice & sea ice", "Geology", "Ice sheets, ice shelves and sea ice.",
                    "server", "server", "raster", T | B, false, 0.9, false),
            new Layer("plates", "Tectonic plates", "Geology", "Plates (continental bright, oceanic pale) and their boundaries.",
                    "server", "server", "raster", TE, false, 0.6, false),
            new Layer("seafloor_age", "Ocean-floor age", "Geology", "Age of the oceanic crust, young at the ridges.",
                    "server", "server", "raster", TE, false, 0.85, false),
            new Layer("hazards", "Volcanoes & seismic hazard", "Geology", "The game's volcanoes, a full sign with a name where the land really has a mountain and a hollow one elsewhere, and a seismic hazard index from the distance to plate boundaries and their rates (a heuristic).",
                    "server", "server", "raster", TE | FE, false, 0.75, false),
            // ---- Human
            new Layer("villages", "Villages and roads", "Human", "The world's settlements, larger signs for larger places, the roads between them, lighthouses and beacons on the coasts, monasteries and castles. Also where nobody has been: that land is surveyed while you look at it (hatched until then), and a place there is possible, not certain.",
                    "vector", null, "vector", 0, false, 1.0, false),
            new Layer("frontiers", "Frontiers", "Human", "MapFrontiers areas (tinted on world views).",
                    "vector", "overlay", "vector", 0, true, 0.8, false),
            new Layer("waypoints", "Waypoints", "Human", "Your waypoints.", "vector", "overlay", "vector", 0, true, 1.0, false),
            new Layer("players", "Players", "Human", "Players in the world now.", "vector", "overlay", "vector", 0, true, 1.0, false),
            new Layer("search", "Search highlight", "Human", "Areas found by the biome search.",
                    "client", null, null, 0, true, 0.9, false),
            new Layer("graticule", "Latitude lines", "Human", "Equator, tropics, polar circles and the 30-degree grid (planet worlds).",
                    "vector", "overlay", "vector", 0, true, 1.0, false),
            new Layer("ruler", "Ruler path", "Human", "The distance ruler's path (R): lengths, bearings and, closed, area; exported as a line with its measurements.",
                    "vector", "overlay", "vector", 0, true, 1.0, false),
            new Layer("labels", "Names", "Human", "Frontier and place names on the world views.",
                    null, "overlay", null, 0, true, 1.0, false));

    static final Map<String, Layer> BY_ID;

    static {
        Map<String, Layer> m = new LinkedHashMap<>();
        for (Layer l : LAYERS) m.put(l.id, l);
        BY_ID = m;
    }

    static Layer get(String id) {
        return named(BY_ID.get(id));
    }

    /**
     * The layer "rock" in worlds whose rock has a history ({@link WorldRock}): it draws the provinces there too, but it is the biomes that go by
     * them. So it has another name, and nobody takes it for the rock.
     */
    private static final String REAL_ROCK = "The real rock lies in layers under it.";
    private static final Layer ROUGH_ROCK = new Layer("rock", "Rock provinces (rough)", "Geology", "The regions the biomes go by. " + REAL_ROCK,
            "server", "server", "raster", T | R, false, 0.65, false);

    /** The layer as it is called in the world that is open. */
    private static Layer named(Layer l) {
        return l != null && l.id.equals(ROUGH_ROCK.id) && WorldRock.history() ? ROUGH_ROCK : l;
    }

    /** Whether this world has plates to show. */
    static boolean tectonics() {
        if (!ExplorerPlanet.active()) return false;
        PlanetMap pm = LocalTerrainProvider.planetMap();
        return pm != null && pm.tectonics() != null;
    }

    /** Why layer {@code l} cannot be shown in view {@code view} on this world, or null when it can. */
    static String unavailable(Layer l, String view) {
        boolean planet = ExplorerPlanet.active();
        boolean worldView = !"map".equals(view);
        if (worldView && !planet) return "This world is endless: the globe and world maps are for planet worlds.";
        if (l.needs() != 0 && (l.needs() & TE) != 0 && !tectonics())
            return planet ? "This planet's relief is placed, not grown from plates (worldgen.planet_tectonics is off)."
                    : "Plates exist only on planet worlds with worldgen.planet_tectonics on.";
        if ((l.needs() & FE) != 0 && !planet)
            return "Found on a planet's whole-world map: an endless world has no closed landmass, basin or river mouth to find.";
        if ("pressure".equals(l.id) && GlobalWeatherField.installed() == null)
            return "Pressure is not modelled by today's weather (the regional simulation and the large-scale model carry no pressure field); a planet-wide GCM will provide it.";
        if (("rivers".equals(l.id) || "streams".equals(l.id)) && !com.github.xandergos.terraindiffusionmc.world.WorldRivers.enabled())
            return "This world was made without rivers.";
        if ("villages".equals(l.id) && !com.github.xandergos.terraindiffusionmc.village.SettlementIndex.enabled())
            return "Villages are switched off (worldgen.villages in the config).";
        if ("frontiers".equals(l.id) && "missing".equals(MapFrontiersBridge.status()))
            return "MapFrontiers is not installed.";
        if ("graticule".equals(l.id) && !planet) return "Latitude lines are for planet worlds.";
        if ("timezones".equals(l.id) && !planet)
            return "An endless world has no longitude, so no time zones: one clock is shared everywhere (the hover readout shows it).";
        String how = worldView ? l.world() : l.map();
        if (how == null) return switch (l.id) {
            case "rivers" -> "Rivers are carved in the detail tiles only: the planet grid has no river network. Open the block map (M) to see them.";
            case "biomes" -> "Biomes are solved in the detail tiles only. The Physical and Satellite layers show the climate's ground cover here.";
            case "contours" -> "Contours are traced from the block map's tiles. Open the block map (M).";
            case "wind" -> "Yearly-mean winds come with the climate tiles of the block map. Use 'Wind now' here.";
            case "search" -> "The biome search works on the block map's detail tiles.";
            case "villages" -> "Villages and roads are too small for this view. Open the block map (M) to see them.";
            case "labels" -> "Names on the block map come with their frontiers.";
            default -> "Not available in this view.";
        };
        return null;
    }

    /** Why a layer cannot be exported (null: it can). */
    static String exportUnavailable(Layer l) {
        String u = unavailable(l, "map");
        if (u != null) return u;
        if (l.export() == null) return switch (l.id) {
            case "contours" -> "Contours are drawn by the page; export the relief or elevation instead.";
            case "wind" -> "The yearly-mean wind arrows are drawn by the page; export 'Wind now' (with arrows) instead.";
            case "search" -> "Search results are a page selection, not a map layer.";
            default -> "Not exportable.";
        };
        return null;
    }

    // =========================================================================
    // Legends
    // =========================================================================

    /** The legend of a layer as data: {type: ramp|classes|note, title, ...}; null for none. */
    static Map<String, Object> legend(String id, ExplorerPaint.Options o) {
        Map<String, Object> m = new LinkedHashMap<>();
        switch (id) {
            case "satellite" -> {
                classes(m, "Satellite (true colour)", new String[][]{{"Tropical forest", "#2b4a22"}, {"Temperate forest", "#3d5a2c"},
                        {"Boreal forest", "#2f4430"}, {"Grass, steppe", "#8c8a55"}, {"Savanna", "#9c8a58"},
                        {"Desert sand", "#d2b886"}, {"Bare rock", "#8a857c"}, {"Tundra", "#7d7a62"}, {"Snow, ice", "#e9eef3"},
                        {"Shelf sea", "#2f8087"}, {"Deep ocean", "#0a2446"}, {"Cloud", "#f6f8fa"}});
                m.put("note", "Lit by the " + (o.satRealSun ? "sun as it is now (SunModel)" : "fixed north-west light")
                        + (o.satClouds ? "; clouds and their shadows from the weather now." : "; cloud-free."));
            }
            case "relief" -> ramp(m, "Relief (height)", join(ExplorerPaint.SEA, ExplorerPaint.HYPSO), -8000, 5500,
                    new double[]{-8000, -4000, 0, 2000, 5500}, " m");
            case "elevation" -> ramp(m, "Elevation", join(ExplorerPaint.SEA, ExplorerPaint.HYPSO), -8000, 5500,
                    new double[]{-8000, -4000, 0, 2000, 5500}, " m");
            case "physical" -> {
                if ("elev".equals(o.physLand))
                    ramp(m, "Physical map: land height", ExplorerPaint.PHYS_HYPSO, 0, 6000, new double[]{0, 2000, 4000, 6000}, " m");
                else classes(m, "Physical map: ground cover", new String[][]{{"Rainforest", "#4c8650"}, {"Forest", "#79a060"},
                        {"Boreal / conifer", "#6a9062"}, {"Wetland", "#78977a"}, {"Savanna, woodland", "#bdbf78"},
                        {"Grassland", "#b4c483"}, {"Steppe, scrub", "#cec898"}, {"Desert", "#e8dabb"}, {"Tundra", "#b8bea5"},
                        {"Bare rock", "#bdbab3"}, {"Ice", "#f2f5f7"}, {"Lake, river", "#70ace0"}});
                m.put("ramp2", rampData("Sea depth", ExplorerPaint.BATHY, -8000, 0, new double[]{-8000, -4000, 0}, " m"));
            }
            case "rivers" -> classes(m, "Rivers & lakes", new String[][]{{"River", "#2166d9"}, {"Lake", "#3d87e6"}});
            case "temperature" -> ramp(m, "Mean annual temperature", ExplorerPaint.TEMP, -40, 42, new double[]{-40, -20, 0, 20, 40}, "°C");
            case "rainfall" -> ramp(m, "Annual rainfall", ExplorerPaint.RAIN, 0, 6000, new double[]{0, 1500, 3000, 4500, 6000}, " mm");
            case "seasons" -> {
                if ("range".equals(o.seasonMode))
                    ramp(m, "Annual range (warmest − coldest month)", ExplorerPaint.RANGE, 0, 50, new double[]{0, 10, 20, 30, 40, 50}, " K");
                else ramp(m, "winter".equals(o.seasonMode) ? "Coldest month (mean)" : "Warmest month (mean)", ExplorerPaint.TEMP,
                        -40, 42, new double[]{-40, -20, 0, 20, 40}, "°C");
            }
            case "koppen" -> {
                String[][] k = new String[ExplorerPaint.KOPPEN.length][];
                for (int i = 0; i < k.length; i++)
                    k[i] = new String[]{ExplorerPaint.KOPPEN[i][0] + " " + ExplorerPaint.KOPPEN[i][1], ExplorerPaint.KOPPEN[i][2]};
                classes(m, "Köppen climate zones", k);
                m.put("note", "Estimated from yearly temperature, its spread over the year, rainfall and its seasonality (Köppen 1936; Kottek et al. 2006 thresholds).");
            }
            case "biomes" -> note(m, "Biomes", "The legend lists the biomes in view.");
            case "filter" -> note(m, "Climate filter", "Grey: outside the filter's ranges.");
            case "wind" -> note(m, "Prevailing wind", "Arrows point downwind; length grows with speed, gold over 7 m/s.");
            case "contours" -> note(m, "Contours", "Thin every interval, bold every fifth.");
            case "clouds" -> {
                switch (o.cloudStyle) {
                    case "levels" -> classes(m, "Clouds now by level", new String[][]{{"Low (below 2 km)", hex(ExplorerPaint.LOW_RGB)},
                            {"Mid (2-6 km)", hex(ExplorerPaint.MID_RGB)}, {"High (above 6 km)", hex(ExplorerPaint.HIGH_RGB)}});
                    case "type" -> {
                        String[][] g = new String[ExplorerPaint.GENUS.length - 1][];
                        for (int i = 1; i < ExplorerPaint.GENUS.length; i++)
                            g[i - 1] = new String[]{ExplorerPaint.GENUS[i][0], ExplorerPaint.GENUS[i][1]};
                        classes(m, "Clouds now by type (WMO genus)", g);
                    }
                    default -> note(m, "Clouds now", "White to grey by optical depth (two-stream reflectance); thin cloud lets the ground through.");
                }
            }
            case "temp_now" -> ramp(m, "Temperature now (2 m)", ExplorerPaint.TEMP, -40, 42, new double[]{-40, -20, 0, 20, 40}, "°C");
            case "wind_now" -> ramp(m, "Wind now (10 m)", ExplorerPaint.WIND, 0, 30, new double[]{0, 5, 10, 15, 20, 25, 30}, " m/s");
            case "precip_now" -> {
                ramp(m, "Rain now", ExplorerPaint.RAIN_NOW, 0.05, 40, new double[]{0.1, 1, 4, 16, 40}, " mm/h");
                m.put("ramp2", rampData("Snow now (water equivalent)", ExplorerPaint.SNOW_NOW, 0.05, 12, new double[]{0.1, 1, 5, 12}, " mm/h"));
                m.put("items", new Object[]{new String[]{"Sleet, freezing rain", "#e05aa6"}, new String[]{"Thunderstorm", "#ff2ad4"}});
            }
            case "pressure" -> ramp(m, "Sea-level pressure", ExplorerPaint.PRESSURE, 960, 1050, new double[]{960, 990, 1013, 1030, 1050}, " hPa");
            case "daynight" -> classes(m, "Day & night (sun altitude)", new String[][]{{"Day", "#00000000"}, {"Terminator (0°)", "#ff9a3c"},
                    {"Civil twilight (0 to −6°)", "#5f6680"}, {"Nautical twilight (−6 to −12°)", "#383f5e"},
                    {"Astronomical twilight (−12 to −18°)", "#1d2340"}, {"Night (below −18°)", "#0b0f22"}});
            case "timezones" -> {
                classes(m, "Time zones", new String[][]{{"Even offset (UTC, ±2, ±4 ...)", "#f2e6c8"}, {"Odd offset (±1, ±3 ...)", "#9fb8d8"},
                        {"Zone border (±7.5° + 15° k)", "#30343c"}, {"Date line (±180°)", "#d8202a"},
                        {"Civil twilight", "#5f6680"}, {"Nautical twilight", "#383f5e"}, {"Astronomical twilight", "#1d2340"}, {"Night", "#0b0f22"}});
                m.put("note", "Local solar time = world clock + longitude / 15 h (east ahead); a zone keeps the time of its central meridian, "
                        + "offset round(longitude / 15) h. The date changes at local 06:00, when Minecraft's day starts; west of the date line is a day ahead of east of it.");
            }
            case "rock" -> {
                String[][] p = new String[ExplorerPaint.PROVINCE.length][];
                for (int i = 0; i < p.length; i++) p[i] = new String[]{ExplorerPaint.PROVINCE[i][1], ExplorerPaint.PROVINCE[i][2]};
                classes(m, WorldRock.history() ? ROUGH_ROCK.name : "Surface rock (province)", p);
                if (WorldRock.history()) m.put("note", REAL_ROCK);
            }
            case "ice" -> classes(m, "Ice", new String[][]{{"Ice sheet", hex(ExplorerPaint.ICE_SHEET_RGB)},
                    {"Ice shelf", hex(ExplorerPaint.ICE_SHELF_RGB)}, {"Sea ice (pack)", hex(ExplorerPaint.SEA_ICE_RGB)}});
            case "plates" -> classes(m, "Tectonic plates", new String[][]{{"Convergent boundary", hex(ExplorerPaint.CONVERGENT_RGB)},
                    {"Divergent (spreading ridge)", hex(ExplorerPaint.DIVERGENT_RGB)}, {"Transform", hex(ExplorerPaint.TRANSFORM_RGB)},
                    {"Continental plate (bright)", "#d9a066"}, {"Oceanic plate (pale)", "#8fa3b3"}});
            case "seafloor_age" -> {
                ramp(m, "Ocean-floor age", ExplorerPaint.AGE, 0, 180, new double[]{0, 30, 60, 90, 120, 150, 180}, " Myr");
                m.put("note", "Colours after Müller et al. (2008).");
            }
            case "frontiers" -> note(m, "Frontiers", "MapFrontiers areas.");
            case "villages" -> {
                classes(m, "Villages and roads", new String[][]{{"Town: 30 buildings or more", "#d9482b"}, {"Large village: 20 to 29", "#ef8a3c"},
                        {"Village: 8 to 19", "#f6c667"}, {"Hamlet: up to 7", "#f4ecd8"}});
                m.put("note", "Thick yellow lines: highways, thinner ones main roads. White: country roads. Dotted: footpaths. Lines show the rough course; the road itself bends round the ground."
                        + " Paler: possible, the land there is not made yet; it decides the exact spot, or that nothing stands there. Full colour: the spot is certain. With a dot: built since the game was started. Hatched: land not surveyed yet, what stands there is not known.");
            }
            case "slope" -> {
                ramp(m, "Slope", ExplorerPaint.SLOPE, 0, 45, new double[]{0, 6, 12, 25, 45}, "°");
                m.put("note", "At the map's detail: zoomed out the cells are kilometres wide and slopes read gentler.");
            }
            case "daylight" -> ramp(m, "Day length", ExplorerPaint.DAYLIGHT, 0, 24, new double[]{0, 6, 12, 18, 24}, " h");
            case "continentality" -> {
                ramp(m, "Continentality (Conrad index)", ExplorerPaint.CONRAD, 0, 100, new double[]{0, 25, 50, 75, 100}, "");
                m.put("note", "K = 1.7 A / sin(latitude + 10°) − 14, A the annual range (Conrad 1946): below 25 maritime, above 50 continental.");
            }
            case "treeline" -> classes(m, "Treeline & snowline", new String[][]{{"Above the snowline (ELA)", "#e6f0fa"},
                    {"Above the treeline", "#c8b088"}, {"Last 400 m of forest", "#6a9a58"}});
            case "growing" -> ramp(m, "Growing season (days above 5 °C)", ExplorerPaint.GROW, 0, 365, new double[]{0, 90, 180, 270, 365}, " d");
            case "crops" -> {
                ramp(m, "Crop suitability (open field)", ExplorerPaint.CROPS, 0, 1, new double[]{0, 0.25, 0.5, 0.75, 1}, "");
                m.put("note", "FarmModel's crops (wheat, potato, carrot, beetroot, melon, pumpkin, cocoa, sweet berries): the best one counts.");
            }
            case "landmasses" -> note(m, "Landmasses & peaks", "Continents in colour, islands pale, islets grey; ▲ the highest point of each, a small ring an atoll. Click one for its card.");
            case "summits" -> note(m, "Summits", "▲ by prominence (the drop to the key col); ★ the highest of each continent. Heights are the planet grid's (about 23 km cells), lower than the sharpest peaks in game.");
            case "ocean_basins" -> note(m, "Ocean basins", "Basins separated by ridges and continents; ▼ the deepest point.");
            case "watersheds" -> classes(m, "Watersheds", new String[][]{{"Drains to the sea (one colour per outlet)", "#8fc0a0"},
                    {"Endorheic (no outlet)", "#e0a050"}, {"Small coastal basins", "#d6d4cc"}});
            case "streams" -> note(m, "Rivers by size", ExplorerPlanet.active()
                    ? "The thicker the line, the wider the river. Full lines: the game's own rivers. Dashed: only estimated from the planet's coarse map, not worked out yet; the real river can run elsewhere or be smaller."
                    : "The thicker the line, the wider the river: the game's own rivers, worked out for the areas you look at.");
            case "hazards" -> {
                ramp(m, "Seismic hazard index", ExplorerPaint.HAZARD, 0, 1, new double[]{0, 0.5, 1}, "");
                m.put("items", new Object[]{new String[]{"▲ Arc volcano", "#c0392b"}, new String[]{"▲ Rift volcano", "#e67e22"},
                        new String[]{"▲ Hotspot volcano", "#a23fa8"}});
                m.put("note", "△ Volcanic ground: no mountain there, or its land has not been looked at yet. The hazard index is a heuristic from the distance to plate boundaries and their rates, not a hazard model.");
            }
            default -> { return null; }
        }
        return m;
    }

    private static String hex(int rgb) {
        return String.format("#%06x", rgb & 0xffffff);
    }

    private static ExplorerPaint.Ramp join(ExplorerPaint.Ramp a, ExplorerPaint.Ramp b) {
        int n = a.v().length + b.v().length - 1;
        double[] v = new double[n];
        int[] c = new int[n];
        System.arraycopy(a.v(), 0, v, 0, a.v().length);
        System.arraycopy(a.rgb(), 0, c, 0, a.rgb().length);
        System.arraycopy(b.v(), 1, v, a.v().length, b.v().length - 1);
        System.arraycopy(b.rgb(), 1, c, a.rgb().length, b.rgb().length - 1);
        return new ExplorerPaint.Ramp(v, c);
    }

    private static Map<String, Object> rampData(String title, ExplorerPaint.Ramp r, double lo, double hi, double[] ticks, String unit) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "ramp");
        m.put("title", title);
        m.put("stops", r.stops());
        m.put("lo", lo);
        m.put("hi", hi);
        m.put("ticks", ticks);
        m.put("unit", unit);
        return m;
    }

    private static void ramp(Map<String, Object> m, String title, ExplorerPaint.Ramp r, double lo, double hi, double[] ticks, String unit) {
        m.putAll(rampData(title, r, lo, hi, ticks, unit));
    }

    private static void classes(Map<String, Object> m, String title, String[][] items) {
        m.put("type", "classes");
        m.put("title", title);
        m.put("items", items);
    }

    private static void note(Map<String, Object> m, String title, String text) {
        m.put("type", "note");
        m.put("title", title);
        m.put("note", text);
    }

    /** The registry for the page: every layer with its groups, views, availability and legend. */
    static Map<String, Object> json(ExplorerPaint.Options o) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Layer listed : LAYERS) {
            Layer l = named(listed);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", l.id);
            m.put("name", l.name);
            m.put("group", l.group);
            m.put("desc", l.desc);
            m.put("map", l.map);
            m.put("world", l.world);
            m.put("export", l.export);
            m.put("on", l.on);
            m.put("op", l.op);
            m.put("weather", l.weather);
            Map<String, Object> why = new LinkedHashMap<>();
            for (String v : VIEWS) why.put(v, unavailable(l, v));
            m.put("unavailable", why);
            m.put("export_unavailable", exportUnavailable(l));
            m.put("legend", legend(l.id, o));
            m.put("features", FEATURE_OVERLAY.contains(l.id));
            out.add(m);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("groups", List.of("Terrain", "Geography", "Climate", "Weather now", "Geology", "Human"));
        r.put("layers", out);
        r.put("tectonics", tectonics());
        r.put("pressure", GlobalWeatherField.installed() != null);
        return r;
    }

    // =========================================================================
    // Legends as SVG (exports)
    // =========================================================================

    static String svg(String id, ExplorerPaint.Options o) {
        Map<String, Object> lg = legend(id, o);
        Layer l = get(id);
        if (lg == null || l == null) return null;
        StringBuilder s = new StringBuilder();
        int w = 360, y = 26;
        List<String> body = new ArrayList<>();
        body.add(text(12, 20, 14, true, String.valueOf(lg.get("title"))));
        y = svgPart(lg, body, y);
        if (lg.get("ramp2") instanceof Map<?, ?> r2) {
            @SuppressWarnings("unchecked") Map<String, Object> rr = (Map<String, Object>) r2;
            body.add(text(12, y + 14, 12, true, String.valueOf(rr.get("title"))));
            y = svgPart(rr, body, y + 20);
        }
        if (lg.get("note") != null && !"note".equals(lg.get("type"))) {
            body.add(text(12, y + 14, 11, false, String.valueOf(lg.get("note"))));
            y += 22;
        }
        s.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(w).append("\" height=\"").append(y + 10)
                .append("\" font-family=\"Helvetica, Arial, sans-serif\">\n<rect width=\"100%\" height=\"100%\" fill=\"#ffffff\"/>\n");
        for (String b : body) s.append(b).append('\n');
        s.append("</svg>\n");
        return s.toString();
    }

    private static int svgPart(Map<String, Object> lg, List<String> body, int y) {
        String type = String.valueOf(lg.get("type"));
        if ("ramp".equals(type)) {
            Object[] stops = (Object[]) lg.get("stops");
            double lo = (Double) lg.get("lo"), hi = (Double) lg.get("hi");
            String gid = "g" + Math.abs(lg.get("title").hashCode());
            StringBuilder g = new StringBuilder("<defs><linearGradient id=\"" + gid + "\" x1=\"0\" x2=\"1\" y1=\"0\" y2=\"0\">");
            for (Object st : stops) {
                Object[] a = (Object[]) st;
                double v = ((Number) a[0]).doubleValue();
                int[] c = (int[]) a[1];
                double off = Math.max(0, Math.min(1, (v - lo) / (hi - lo)));
                g.append(String.format("<stop offset=\"%.4f\" stop-color=\"rgb(%d,%d,%d)\"/>", off, c[0], c[1], c[2]));
            }
            g.append("</linearGradient></defs>");
            body.add(g.toString());
            body.add("<rect x=\"12\" y=\"" + (y + 4) + "\" width=\"336\" height=\"14\" fill=\"url(#" + gid + ")\" stroke=\"#555\" stroke-width=\"0.5\"/>");
            double[] ticks = (double[]) lg.get("ticks");
            for (double t : ticks) {
                double x = 12 + 336 * (t - lo) / (hi - lo);
                body.add(String.format("<line x1=\"%.1f\" x2=\"%.1f\" y1=\"%d\" y2=\"%d\" stroke=\"#333\"/>", x, x, y + 18, y + 22));
                String lab = (t == Math.rint(t) ? String.valueOf((long) t) : String.valueOf(t)) + lg.get("unit");
                body.add(String.format("<text x=\"%.1f\" y=\"%d\" font-size=\"10\" text-anchor=\"middle\" fill=\"#222\">%s</text>", x, y + 33, esc(lab)));
            }
            return y + 40;
        }
        if ("classes".equals(type)) {
            String[][] items = (String[][]) lg.get("items");
            for (int k = 0; k < items.length; k++) {
                int col = k % 2, row = k / 2;
                int x = 12 + col * 174, yy = y + 6 + row * 18;
                String c = items[k][1];
                String fill = c.length() == 9 ? "#" + c.substring(1, 7) : c;
                String op = c.length() == 9 && c.endsWith("00") ? " fill-opacity=\"0\"" : "";
                body.add("<rect x=\"" + x + "\" y=\"" + yy + "\" width=\"14\" height=\"12\" fill=\"" + fill + "\"" + op + " stroke=\"#555\" stroke-width=\"0.5\"/>");
                body.add(text(x + 20, yy + 10, 11, false, items[k][0]));
            }
            return y + 10 + ((items.length + 1) / 2) * 18;
        }
        body.add(text(12, y + 14, 11, false, String.valueOf(lg.get("note"))));
        return y + 22;
    }

    private static String text(int x, int y, int size, boolean bold, String t) {
        return "<text x=\"" + x + "\" y=\"" + y + "\" font-size=\"" + size + "\"" + (bold ? " font-weight=\"bold\"" : "")
                + " fill=\"#111\">" + esc(t) + "</text>";
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
