# HUD, Settings and Maps

This page covers everything you see and set on your own screen: the **weather display**, the **calendar**, the **settings screen** (Mod Menu) with every option, the **key binds**, the **configuration files** with every key and its default, the **JourneyMap weather layers**, the **terrain explorer** (`/td-explore`) and the `/td-weather` report.

How the numbers on the display are worked out is on [[Weather and Climate]]; the cloud and shader options are explained in more depth on [[Shaders and Photon]].

**Contents**
- [Weather display](#weather-display)
- [Calendar](#calendar)
- [The settings screen](#the-settings-screen)
- [Key binds](#key-binds)
- [Client settings file](#client-settings-file-terrain-diffusion-mc-clientproperties)
- [Main configuration file](#main-configuration-file-terrain-diffusion-mcproperties)
- [JourneyMap weather layers](#journeymap-weather-layers)
- [Terrain explorer (/td-explore)](#terrain-explorer-td-explore)
- [Commands](#commands)

---

## Weather display

A small panel showing the weather **where you stand**:

```
 |   21.4°C   ◆ 64%
 |   ➚ SW 14 km/h
 O   gusts 22 km/h
```

| Part | What it shows |
|---|---|
| **Thermometer** | A small thermometer filled from -30 °C (empty) to 45 °C (full), coloured by temperature: violet in deep cold, blue to 0 °C, then green, yellow, orange and red in great heat |
| **Temperature** | The air temperature at your eye height, one decimal, in °C or °F |
| **Humidity** | A blue droplet and the relative humidity in percent |
| **Wind arrow** | Points the way the wind blows. *Follows view* (default): up means the wind is at your back. *North up*: like a map. A small ring instead when the air is calm. |
| **Wind** | The compass point the open-air wind comes **from** (N, NE, E, SE, S, SW, W, NW) and its mean speed over the last 2 seconds. Shows **Calm** under 0.3 m/s. Under a roof or between walls it ends in "outside". |
| **Gusts** | "gusts ..." in grey: the expected peak gust, mean × (1 + 2.5 × gustiness). Under a roof or between walls this line says how much of the wind reaches you instead: "sheltered here, 3 km/h" (shown even with the gust line switched off). In a closed room ([[Indoor Temperature]]) it reads "indoors, still air", or "draught 4 km/h" when doors, windows or gaps are open. |

The speed and gust readings change twice a second, not every frame, so they stay readable.

**Farming line.** While the crosshair is on farmland or a crop within reach, a green line is added below: the soil class and the crop's verdict with its growth rate against vanilla, e.g. `Soil: rich · Wheat: good ×1.4`. See [[Farming and Soil]].

**When it shows.** Only while the server reports regional weather, which means the overworld of a Terrain Diffusion world, with the mod on the server and `weather.regional=true`. If no report has come for 5 seconds (100 ticks) it hides itself. It is also hidden with **F1** and when switched off in the settings or with its key.

**Where it sits.** Left of the hotbar by default, leaving room for the off-hand slot or the attack indicator. Beside the hotbar, it moves to the other side when the window is too narrow, or to the top-left corner if neither side fits. In a corner it stays 2 pixels from the edges.

**Wind units:**

| Unit | Example | Notes |
|---|---|---|
| km/h (default) | `14 km/h` | rounded |
| m/s | `3.5 m/s` | one decimal under 10 m/s |
| mph | `9 mph` | |
| knots | `7 kn` | |
| Beaufort | `Bft 4` | Beaufort number from 0 to 12 |

Beaufort numbers start at these speeds (m/s): 1 at 0.5, 2 at 1.5, 3 at 3.3, 4 at 5.5, 5 at 7.9, 6 at 10.7, 7 at 13.8, 8 at 17.1, 9 at 20.7, 10 at 24.4, 11 at 28.4, 12 at 32.6.

## Calendar

A small date in a top corner, for example **14 Mar, Year 1**.

- Day 0 of the world is the **1st of its start month, Year 1**. The start month is chosen on the world-creation screen (**Terrain Settings**, **Start month**, January by default). Worlds made before the option, and new worlds on a dedicated server, start in January. Every game day counts, sleeping through the night included.
- A year has **365 days**, months have their usual lengths, and there are no leap years.
- The date changes at 06:00 on the game clock (every 24,000 ticks of the overworld clock).
- **Planet worlds** (with the climate sun, the default): the date is the **local** date where you stand, and a second line shows the local time: the time of your time zone, the zone and the sun's (solar) time, for example **15:00 UTC+9 · sun 15:18**. The date changes at 06:00 local time and across the date line at ±180°. See [Time zones](Weather-and-Climate#time-zones-planet-worlds).
- It is shown in **every world**, whatever the world type, unless switched off. It is hidden with F1.
- It sits top left (default) or top right. When the weather display is in the same top corner, the calendar goes just below it.
- It uses the weather display's **Size** and **Backdrop** settings too.

### Changing the date: `/td-date`

- `/td-date` shows today's date (anyone can use it).
- `/td-date month <month>` makes today the 1st of that month; `/td-date set <day> <month>` makes today that date. Operators only (permission level 2).
- Months are written `january`..`december`, `jan`..`dec` or `1`..`12`; full names tab-complete. A day past the end of the month (31 April) is refused.
- The date stays in the **current year**, so an earlier month moves the calendar **back** (in December, `/td-date month january` goes back 334 days to 1 January of the same year). The command says how many days the date moved. Going back can put the world's first day before 1 January of Year 1; that only shows if the vanilla clock is later set back past it with `/time set`, as **Year 0** (or earlier).
- Only the calendar moves. The time of day and the vanilla world clock stay as they are, so local difficulty and other vanilla day counts are not affected. The new date is saved with the world and sent to every player; the seasons follow it.

The seasons (temperature, rain, snow) follow this calendar, so the start month and `/td-date` change them too (see [[Weather and Climate]]).

## The settings screen

Open **Terrain Diffusion Settings**:

- from **Mod Menu**: the mod is listed as **terrain-diffusion-mc**; click **Configure**;
- or with the key bind **Open Terrain Diffusion settings** (unbound by default, see [Key binds](#key-binds)).

The first page has a button for each kind of setting. Every change takes effect at once and is saved straight away to `config/terrain-diffusion-mc-client.properties`. These settings belong to your game only; they do not change the world or the server.

### Weather Display

| Setting | Values | Default | Notes |
|---|---|---|---|
| Weather display | on / off | on | The whole display |
| Position | Left of hotbar, Right of hotbar, Top left, Top right, Bottom left, Bottom right | Left of hotbar | See *Where it sits* above |
| Size | 50 % to 200 % in steps of 25 % | 100 % | Relative to the GUI scale |
| Backdrop | 0 % to 100 % in steps of 5 % | 35 % | Darkness of the panel behind the text; 0 % shows the text alone |
| Wind arrow | Follows view, North up | Follows view | |
| Temperature | °C, °F | °C | Also used by the JourneyMap layers |
| Wind speed | km/h, m/s, mph, knots, Beaufort | km/h | Also used by the JourneyMap readout |
| Thermometer | on / off | on | |
| Humidity | on / off | on | |
| Gusts | on / off | on | The gust line under the wind |
| Feels like | on / off | on | " · feels −14°C" after the temperature, when what your body feels differs from it by a degree or more ([[Body Temperature]]) |
| Body meter | Off, Bar, Bar + number | Bar | The body temperature thermometer above the hearts ([[Body Temperature]]) |
| Body screen effects | Full, Reduced, Off | Full | Frost, heat vignette, dark edges, view sway and hand tremor when too cold or hot. Reduced: fainter, steady, no camera motion. Distortion Effects also applies |
| Body state label | on / off | on | Icon and word next to the meter (Shivering, Hypothermia, Heat exhaustion…) |

### Calendar

| Setting | Values | Default |
|---|---|---|
| Calendar | on / off | on |
| Position | Top left, Top right | Top left |

### Wind Sounds

| Setting | Values | Default | Notes |
|---|---|---|---|
| Wind sounds | on / off | on | The wind where you stand, with leaves, grass and blowing sand or snow; silent in calm and light air |
| Wind | 0 % to 200 % in steps of 5 % | 100 % | Loudness of the wind itself (breeze to gale) and of the gust swells |
| Gust swells | on / off | on | A rising rush of air at the onset of each gust |
| Leaves & grass | 0 % to 200 % in steps of 5 % | 100 % | Rustling leaves and whistling grass |
| Blowing sand | 0 % to 200 % in steps of 5 % | 100 % | Hiss of blowing sand or dry snow in strong wind |

All of these sit on top of the vanilla **Weather** slider in Music & Sounds: nothing plays when Weather or Master is at 0. How the sounds work is on [Weather and Climate: Wind sounds](Weather-and-Climate#wind-sounds).

**Sounds around you** (same page): positional sounds placed where they come from ([Weather and Climate: Sounds around you](Weather-and-Climate#sounds-around-you-positional)).

| Setting | Values | Default | Notes |
|---|---|---|---|
| Sounds around you | on / off | on | Leaves, grass, sand, rivers, lakes, surf and the wind from its direction, placed in the world |
| Trees, Grass & crops, Drifting sand | 0 % to 200 % | 100 % | On top of the vanilla **Weather** slider |
| Rivers & lakes, Surf | 0 % to 200 % | 100 % | On top of the vanilla **Ambient/Environment** slider |
| Wind direction | 0 % to 200 % | 100 % | The share of the wind heard from where it blows (and the gale whistle) |
| Most at once | 4 to 16 | 10 | Sound channels these may use |
| Gale whistle | on / off | on | Wind whistling round walls near you in a gale |
| With AmbientSounds | Auto, Full, Reduced, Minimal | Auto | Auto is Reduced when the AmbientSounds mod is installed, else Full |

With them on, **Leaves & grass** and **Blowing sand** above set the soft all-around bed between the placed sounds.

### Clouds & Shader Packs

| Setting | Values | Default |
|---|---|---|
| Weather in Shader Packs | on / off | on |
| Cloud Quality | Low, Medium, High, Ultra | High |
| Cloud Distance | Horizon, or 10 to 300 km in steps of 10 | Horizon |
| Detailed Cloud Shadows | on / off | on |
| Replace Pack Clouds | on / off | on |
| Shader Sun & Shadows | Auto, Real sun, Pack's sun | Auto |
| Auto-Install Packs | on / off | on |
| Patch compatible shaderpacks | button | |

These only matter with Iris; each is explained on [Shaders and Photon: Settings](Shaders-and-Photon#settings).

### Grass and Leaves

| Setting | Values | Default |
|---|---|---|
| Short Grass | on / off | on |
| Density | 25 % to 250 % in steps of 25 % | 100 % |
| Height | 40 % to 200 % in steps of 10 % | 100 % |
| Shaggy Leaves | on / off | on |
| Leaf Density | 25 % to 200 % in steps of 25 % | 100 % |
| Distance | 2 to 32 chunks | 8 chunks |

Short grass drawn on grass blocks and leaves that stick out of the trees, in every world; see [[Grass and Leaves]].

### Map (JourneyMap)

| Setting | Values | Default | Notes |
|---|---|---|---|
| Map Colours | None, Temperature, Precipitation | None | The same as the Temperature and Rain and snow buttons on the map |
| Wind Arrows | on / off | off | The same as the Wind button on the map |
| Colour Opacity | 10 % to 100 % in steps of 5 % | 55 % | How strongly the colours cover the map |
| Discovered Villages | on / off | on | The same as the Villages button on the map |
| Discovery Message | on / off | on | Names a village or town above the hotbar when you come to it for the first time; needs no JourneyMap |

## Key binds

In **Options → Controls → Key Binds → Terrain Diffusion**. Both are **unbound** by default.

| Key bind | What it does |
|---|---|
| Show/hide weather display | Switches the weather display on or off (the same as the *Weather display* setting) |
| Open Terrain Diffusion settings | Opens the settings screen, with or without Mod Menu |

## Client settings file (`terrain-diffusion-mc-client.properties`)

`config/terrain-diffusion-mc-client.properties` holds the settings above. It is written the first time you change a setting. You can edit it with the game closed; a value it cannot read falls back to the default, and numbers outside their range are clamped.

| Key | Values | Default |
|---|---|---|
| `weather_display` | `true`, `false` | `true` |
| `hud_position` | `left_of_hotbar`, `right_of_hotbar`, `top_left`, `top_right`, `bottom_left`, `bottom_right` | `left_of_hotbar` |
| `hud_scale` | 50 to 200 (percent) | `100` |
| `hud_background` | 0 to 100 (percent) | `35` |
| `wind_arrow` | `view`, `north` | `view` |
| `temperature_unit` | `celsius`, `fahrenheit` | `celsius` |
| `wind_unit` | `kmh`, `ms`, `mph`, `knots`, `beaufort` | `kmh` |
| `hud_thermometer` | `true`, `false` | `true` |
| `hud_humidity` | `true`, `false` | `true` |
| `hud_gusts` | `true`, `false` | `true` |
| `hud_feels_like` | `true`, `false` | `true` |
| `body_meter` | `off`, `bar`, `bar_number` | `bar` |
| `body_effects` | `full`, `reduced`, `off` | `full` |
| `body_label` | `true`, `false` | `true` |
| `calendar` | `true`, `false` | `true` |
| `calendar_position` | `top_left`, `top_right` | `top_left` |
| `wind_sounds` | `true`, `false` | `true` |
| `wind_volume` | 0 to 200 (percent) | `100` |
| `gust_swells` | `true`, `false` | `true` |
| `foliage_volume` | 0 to 200 (percent) | `100` |
| `sand_volume` | 0 to 200 (percent) | `100` |
| `ambient_sounds` | `true`, `false` | `true` |
| `ambient_trees`, `ambient_grass`, `ambient_sand`, `ambient_water`, `ambient_surf`, `ambient_area_wind` | 0 to 200 (percent) | `100` |
| `ambient_max_sources` | 4 to 16 | `10` |
| `ambient_whistle` | `true`, `false` | `true` |
| `ambient_overlap` | `auto`, `full`, `reduced`, `minimal` | `auto` |
| `shader_weather` | `true`, `false` | `true` |
| `cloud_quality` | `low`, `medium`, `high`, `ultra` | `high` |
| `cloud_distance_km` | `0` (to the horizon) or 10 to 300 | `0` |
| `cloud_shadows` | `true`, `false` | `true` |
| `cloud_replace_pack` | `true`, `false` | `true` |
| `shader_sun` | `auto`, `real`, `pack` | `auto` |
| `auto_patch_photon` | `true`, `false` | `true` |
| `short_grass` | `true`, `false` | `true` |
| `short_grass_density` | 25 to 250 (percent) | `100` |
| `short_grass_height` | 40 to 200 (percent) | `100` |
| `shaggy_leaves` | `true`, `false` | `true` |
| `shaggy_leaves_density` | 25 to 200 (percent) | `100` |
| `foliage_detail_distance` | 2 to 32 (chunks) | `8` |
| `map_fill` | `none`, `temperature`, `precipitation` | `none` |
| `map_wind` | `true`, `false` | `false` |
| `map_opacity` | 10 to 100 (percent) | `55` |
| `pack_scale` | metres per block, 0.5 to 60 | `5` |
| `pack_sea_level` | block y | `63` |

`pack_scale` and `pack_sea_level` are not settings: the mod records there the world scale and sea level the Photon copies were last patched for, and updates them itself when you join a world of another scale.

## Main configuration file (`terrain-diffusion-mc.properties`)

`config/terrain-diffusion-mc.properties` is created on the first launch. It holds the settings of the mod itself (terrain generation and the weather), which on a server are the server's.

| Key | Default in the file | What it does |
|---|---|---|
| `inference.device` | `gpu` | `cpu`, `gpu` or `auto` (try the GPU first, then fall back to the CPU). `gpu` uses DirectML on the Windows build and CUDA on the CUDA build; the CPU build always uses `auto`. |
| `inference.offload_models` | `false` | `true` offloads inactive models from video memory so only one is on the GPU at a time (keeps peak VRAM to 1.5-2 GB). On the Windows build re-creating a session after offloading can fail ("no GPU provider available"), so keep it `false` if you have the memory. (A key missing from your file takes the value of the file bundled with the mod, shown here.) |
| `validate_model` | `true` | Checks the SHA-256 of model files already in `.minecraft/terrain-diffusion-models`. `false` allows your own models without hash checks. |
| `explorer.port` | `19801` | Port of the terrain explorer web page (`/td-explore`) |
| `tile_size` | `256` | Side of a terrain generation region in blocks; must be a power of 2 (128, 256, 512, 1024...). Larger: more chunks per second; smaller: more responsive. An invalid value falls back to 256. |
| `spawn_search.initial_size` | `16` | Spawn search: starts with a square this many coarse pixels wide around (0, 0)... |
| `spawn_search.max_size` | `128` | ...and grows by 8 each try up to this size, looking for land |
| `weather.regional` | `true` | Regional weather in Terrain Diffusion worlds. `false`: vanilla's single world-wide weather (no weather display, no shader weather, no map layers). |
| `weather.stage.3` | `on` | Layered winds of the weather simulation (thermal wind, Ekman boundary layer); `off`: the middle and high cloud move 1.3 and 1.7 times as fast as the low cloud, as before. See [[Weather and Climate]]. |
| `weather.stage.4` | `off` | **Experimental.** `on`: cloud and precipitation physics of the weather simulation and the cloud type from the air's state, instead of the earlier relaxation rules (5 and 6 need it). Its rain does not yet match the climate maps region by region, see [[Weather and Climate]]. |
| `weather.stage.5` | `off` | **Experimental** (needs 4). Orographic rain and rain shadows from the Smith-Barstad model. |
| `weather.stage.6` | `off` | **Experimental** (needs 4). Convection from CAPE and CIN (showers, thunderstorms, anvils, cold pools). |
| `worldgen.ground_decorations` | `true` | Ground decorations (pebbles, rocks, boulders, sticks, pinecones, shells, driftwood, bones) in new chunks of worlds created with this version or later; `false` stops placing them in chunks generated from now on. See [[Ground Decorations]]. |

Keys read by the code but **not** in the file, for weather work still in development. On this branch they have **no effect**, except `weather.sim.radiusKm` and `weather.micro`:

| Key | Default |
|---|---|
| `weather.physics` | `legacy` |
| `weather.micro` | `off` (`diagnostic`: experimental micro-climate in the new open-air weather; see [[Weather and Climate]]) |
| `weather.fine` | `off` |
| `weather.sim.radiusKm` | `300` (the one with an effect: how far the coarse weather pages sent to the client reach, 50..600 km) |
| `weather.calibration` | `offline` |
| `weather.debug.perf` | `false` |

World options (scale, rivers, azonal biome switches) are not in either file: they are chosen when you create the world and saved in it. See [[Terrain and Scales]] and [[Biome Selection]].

## JourneyMap weather layers

With [JourneyMap](https://modrinth.com/mod/journeymap) installed (tested with 6.0.11), the **full-screen map** gets these buttons on the left, in a column just right of JourneyMap's zoom buttons:

| Button | What it does |
|---|---|
| **Temperature** | Colours the map by the air temperature |
| **Rain and snow** | Colours where it rains or snows now, and how hard |
| **Wind** | Draws arrows the way the wind blows, longer and redder in stronger wind |
| **Villages** | Shows the villages and towns you have discovered (on at first) |

Temperature and Rain and snow are one at a time (clicking the lit one switches it off); Wind can be added to either. The buttons and the Map page of the settings change the same settings.

**Villages** appear on the full-screen map and the minimap as soon as you discover them (see [[Settlements]]), also on a server: it tells your game only of the places you know. The signs are those of the explorer: the larger the place, the larger the sign, towns square. Names stand on the full-screen map, those of small places once you zoom in; point at a sign for the number of buildings and what the place lives from.

**Temperature colours** (in your temperature unit on the legend):

| °C | -30 | -15 | -5 | 0 | 5 | 12 | 20 | 27 | 34 | 42 |
|---|---|---|---|---|---|---|---|---|---|---|
| Colour | violet | deep blue | blue | pale blue | mint | green | yellow | orange | red-orange | dark red |

**Rain and snow colours** work like a weather radar. Light blue, green, dark green, yellow, orange, red as the rain grows heavier (from rain level 0.04 to 0.8); snow (where it is below about 0.5 °C) in pale blues to violet instead. Thunderstorms (thunder level above 0.3) are tinted magenta. Dry places stay clear.

**Wind arrows** stand on a lattice fixed to the world (about 14 across the view), so they do not crawl as you drag the map. Their colour is white up to 6 m/s, then yellow (11), orange (17) and red (25 m/s and more), and they grow longer up to 22 m/s. Calm air (under 0.7 m/s) shows a small ring.

**The panel** in the bottom right shows the legend of the colour layer and the weather **under the mouse**:
1. the temperature;
2. the wind ("Wind 14 km/h from SW") or "Calm";
3. the sky: Thunderstorm; Light rain or snow, Rain or Snow, Heavy rain or snow; or, when dry, Clear, Partly cloudy, Cloudy or Overcast.

**Detail and reach.** The layers come from the same weather grids the shader packs get: fine detail within about **40 km** of you, coarser out to about **300 km**, fading out at the edge. They move with the weather; new weather redraws them at most every 8 seconds, and moving or zooming the map redraws them at once. They are drawn in the overworld only, and only while a layer is switched on. Like everything else on this page, they need the mod on the server and regional weather running.

## Terrain explorer (`/td-explore`)

`/td-explore` prints a clickable link (by default `http://localhost:19801`, see `explorer.port`) to an interactive map of the world in your browser. Use it to scout continents, mountains, islands, climates and biomes before travelling, and to keep waypoints. The link carries a private key (`#k=…`) that tells the explorer which player opened it; keep the link to yourself.

The page is one big map that fills the window. Down the left edge runs a narrow **rail**:

- Four **tabs** open the panel beside it: **Layers** (**1**), **Places** (**2**: coordinates, search, waypoints, frontiers), **Weather** (**3**) and **World** (**4**: the world, export and seed). Clicking the open tab again, or **P**, folds the panel away; on narrow windows (under 900 px) it starts folded and opens over the map.
- The **tools** below the tabs: **Pan and inspect** (**H**), **Ruler** (**R**), **Area** (**A**), **Select a box** (**B**), **Rename** (**N**), **Export** (**E**) and **Help** (**?**). The tool in use is lit; **Esc** goes back to panning.

Along the top run the **Go** box (x z, or a feature's name on a planet) and, on planet worlds, the view buttons. In the corners: the **readout** (top right), the zoom buttons and **◎** (right), the legends (bottom right) and the **margin** (bottom left): a **scale bar** that follows the zoom (on a planet's block map it is true north–south everywhere; east–west distances shrink with the cosine of the latitude, as the ruler shows), a **north arrow** (it turns with the globe and hides on the polar maps, where north is everywhere at the edge) and an **overview inset** of the whole world with the view marked (**O** shows or hides it; click it to move the map there). On a planet, places whose tiles are still loading show the planet's coarse relief instead of black. A thin line along the top runs while tiles load, and a note appears when detail tiles take long, with the count still to come. If the game stops answering, a banner says so and the page reconnects by itself.

Everything you set (open tab, tools, layers, display modes, the preset, the readout size, the export choices) is kept in the browser and comes back next time. Press **?** for every key and the common tasks.

**Moving around.** Drag to pan, turn the mouse wheel to zoom smoothly (towards the mouse), double-click to zoom in, or use the arrow keys, **+** / **−** and the buttons on the right. **◎** / **F** (*Find me*) centres the map on you. Far out, the map is drawn from the coarse climate grid (one pixel = 256 native pixels); closer in, it loads detailed tiles at three resolutions (1, 2 and 4 native pixels per map pixel) as you need them. What you look at is made first: when you move on or close the page, tiles that have left the view and are not begun yet are dropped. The view is remembered per world.

**Layers.** Every view (the block map, the globe, the flat and Robinson maps, the polar maps) and the export read **one layer list**, the server's registry (`/api/layers`). The panel groups it into **Terrain, Geography, Climate, Weather now, Geology and Human** (click a group to fold it; the count shows how many are on), with a search box (**/** jumps to it, **Esc** clears it). Above the groups, **Pinned** holds the layers you starred (☆ on a row) and **Recent** the last few you switched; each row has a switch, the name, and on hover **only** (show this layer alone with the base map; click again to go back). The legend of a layer that is on folds out under its row with its opacity slider, its options and, for the feature layers, its display mode. A layer a view cannot show is greyed out with a dotted name, and its tooltip says why (for example *Rivers are carved in the detail tiles only: the planet grid has no river network*, *Plates exist only on planet worlds with worldgen.planet_tectonics on*). The choice is remembered. Layers that the page cannot draw from its own tiles (satellite, Köppen, rock, ice, plates, the weather now, the derived climate layers, the planet features) are rendered by the server as tiles on the block map and as planet textures on the world views, with the same colours everywhere, and every layer with a scale or classes has a legend in the bottom right.

The table lists the original block-map layers; the new ones are described below it.

| Layer | What it shows |
|---|---|
| **Relief** | Hillshaded terrain coloured by height, sea by depth (on by default) |
| **Elevation** | Height colours without shading |
| **Physical map (water contour)** | A printed-atlas look: the sea and lakes in depth blues (see below), a thin coastline, and land in the natural ground colour of its biomes over a soft relief. Off by default; it covers *Relief* when on |
| **Temperature (year)** | Mean annual temperature |
| **Annual rainfall** | Yearly precipitation in mm |
| **Seasons** | Warmest month, coldest month or the annual range (pick with the buttons under the layer). These are the same seasonal ranges the weather and the calendar use, including `seasons.strength` |
| **Biomes** | The biome of every block, from the same classifier the world uses, with the world's azonal switches. Only when zoomed in (detail tiles) |
| **Rivers & lakes** | Rivers and lakes as the game carves them (hidden when the world has rivers switched off) |
| **Climate filter** | Dims land outside the ranges set in the *Climate filter* section |
| **Contours** | Height lines; the interval adapts to the zoom (e.g. 10 m close in, 500 m far out), every fifth line bold; the legend gives the interval |
| **Prevailing wind** | Arrows for the average surface wind over many simulated weeks of the world's weather model, bent around high ground and stronger on exposed ridges and over sea; longer and redder arrows are stronger |
| **Frontiers** | MapFrontiers frontiers like countries on a political wall map: their colour tints the ground while the relief (or the physical map) shows through, with a thin border and the name (only with MapFrontiers installed). The opacity slider sets how strong the tint is |
| **Search highlight** | The areas found by the biome search |
| **Waypoints** | Your explorer waypoints |

Each layer that has a scale shows a legend in the bottom right. Temperatures, rainfall and seasons come from the same climate data the world generator and the weather use.

**More layers** (server-rendered unless noted):

| Group | Layer | What it shows |
|---|---|---|
| Terrain | **Satellite (true colour)** | Ground as a satellite sees it: per-biome surface colours in Blue Marble / Sentinel-2 tones (forests dark, savanna olive, steppe khaki, desert tan). Zoomed out, where no biome tiles are loaded, the game's own biome classifier is run on the coarse climate (each coarse cell mixes the biomes of nine places around it), so the coarse view shows the same forests, grasslands and deserts the world grows and blends into the detail tiles as you zoom in. At whole-planet zoom it runs on the planet grid's climate (cells of about 20 km), so a forested strip of coast narrower than that can still look like the mountains behind it until you zoom in. Water by depth, hill shading from the **real sun** at the weather's time (or a fixed north-west light), a thin Rayleigh haze, **today's clouds** with their optical thickness (white to grey, thin cloud lets the ground through) and their **shadows** cast along the sun's ray. Options under the layer: *Clouds* on/off (cloud-free view), *Night side* (darkens the night with a warm terminator), *Real sun* / *NW light*. On the globe the limb glows and the haze thickens towards the edge |
| Terrain | **Slope** | Slope in degrees at the map's detail (gentler when zoomed out: the cells are kilometres wide); the readout adds the terrain ruggedness index (Riley et al. 1999) of the planet grid |
| Geography | **Landmasses & peaks**, **Summits by prominence**, **Ocean basins**, **Watersheds** | Named features of a planet, see *Planet features and names* below (planet worlds only) |
| Geography | **Rivers by size** | The game's own rivers with their names, wider lines for wider rivers, in every world with rivers. See *Rivers by size* below |
| Climate | **Köppen climate zones** | Köppen–Geiger classes from the yearly temperature, its spread, rainfall and its seasonality (Kottek et al. 2006 thresholds) |
| Climate | **Continentality** | Conrad's (1946) index K = 1.7 A / sin(φ + 10°) − 14 from the annual range A; the readout adds the distance from the sea on a planet |
| Climate | **Day length** | Hours of daylight on the weather's date by latitude (the mod's `SunModel`): polar day and polar night inside the polar circles. On endless worlds the latitude is the sun's effective latitude of that place |
| Climate | **Treeline & snowline** | Above the treeline (warmest month below 10 °C; Köppen's ET line) tan, above the climatic snowline white, the last 400 m of forest green. The snowline is the glaciers' equilibrium line from the summer temperature and precipitation (Ohmura, Kasser & Funk 1992: P = 645 + 296 T + 9 T²), with the standard 6.5 K/km lapse rate |
| Climate | **Growing season** | Days a year with a daily mean above 5 °C from the seasonal cycle (the readout adds an approximate frost-free season) |
| Climate | **Crop suitability** | The farming model's crops (`FarmModel.Crop` cardinal temperatures) over the year, times water (P/PET, PET by Thornthwaite 1948) and the model's soil base from the climate; the readout names the best crop |
| Weather now | **Clouds now, Temperature now (2 m), Wind now (10 m), Precipitation now, Pressure, Day & night, Time zones** | See *Weather now* below |
| Geology | **Surface rock** | The rock province at the surface (the strata the world generator lays) |
| Geology | **Ice & sea ice** | Ice sheets, ice shelves and sea ice |
| Geology | **Tectonic plates**, **Ocean-floor age** | Plates (continental bright, oceanic pale) with convergent, divergent and transform boundaries, and the age of the oceanic crust (Müller et al. 2008 colours). Only on planet worlds with `worldgen.planet_tectonics=true` |
| Geology | **Volcanoes & seismic hazard** | Arc volcanoes 120–260 km inside the overriding plate of subduction zones, rift volcanoes on spreading ridges above the sea, and a seismic hazard index from the distance to the nearest plate boundary and its rate (a heuristic for orientation, not a hazard model). Planet worlds with plates only |
| Human | **Villages and roads** | Every settlement of the world and the roads between them, on the block map. See *Villages and roads* below |
| Human | **Ruler path** | The ruler's path (see *Ruler*) |
| Human | **Latitude lines**, **Names**, **Players**, **Waypoints**, **Frontiers** | As before, now ordinary layers in every view |

**Weather now.** The *Weather now* section shows the game date and time the weather layers show, where they come from, a **Refresh** button (**Shift+R**) and **Auto-update** (every 30 s). Without an open world the clock runs from a fixed start and the **−6 h … +1 d** buttons step it.

- **Clouds now**: low, mid and high cloud cover as seen from space (white by optical thickness), by level (low orange, mid green, high blue) or by cloud type (the WMO genus: cumulus, stratocumulus, cumulonimbus, cirrus…), chosen under the layer.
- **Temperature now (2 m)**, **Wind now (10 m)** (speed in colour plus arrows pointing downwind, coloured by speed), **Precipitation now** (rain and snow in mm/h, sleet and freezing rain pink, thunderstorms magenta).
- **Day & night**: the day side clear, the terminator orange, then civil (0 to −6°), nautical (−6 to −12°) and astronomical (−12 to −18°) twilight and night, from the mod's sun (`SunModel`). On a planet the sun stands at each place's latitude and **local solar time = world clock + longitude / 15 hours** (east ahead; longitude 0 keeps the clock's time), so the terminator is a real one that sweeps west as the day goes on. On an endless world the sun uses the climate's effective latitude and the one world clock.
- **Time zones** (planet worlds): 24 nautical zones of 15°, centred on multiples of 15°, in alternating tints, offset = round(longitude / 15) hours (UTC−12 … UTC+12; +12 and −12 share the zone at the date line). The date line at ±180° is red; each zone is labelled with its offset and its clock now (and its date where it differs from UTC's). The day, twilights and night of the moment are drawn over the zones. The date changes at local 06:00, when Minecraft's day starts. An endless world has no longitude, so the layer is disabled there: one clock is shared everywhere.
- **Pressure** is greyed out: neither the regional simulation nor the large-scale model has a pressure field. It turns on by itself when a planet-wide model provides one (see *Plugging in a global model*).
- **Zoomed out**: each map pixel of a weather layer is the average of several samples spread over its area (up to 3 × 3 when a pixel is wider than 20 km), so fields that change quickly, like showers, read as soft areas instead of speckle.
- **Sources**: where the regional weather simulation holds tiles (near players) the layers read it; everywhere else the large-scale weather model with the explorer's climate. The hover readout names the source.

**Hover readout.** The readout in the top right is compact: the place (x z and y, latitude and longitude), the height, the biome, the mean temperature and the rainfall, plus a line for each active layer; its foot says how many rows are folded away. **I** shows them all (and folds them again). The full readout always shows the day at the cursor for today's date: on a planet the local time and zone (with the local solar time), the date there, sunrise and sunset on the zone's clock, the day length (h:mm) or *polar day* / *polar night (day n of m)*, civil dawn and dusk (or *all night* in a white night), and the sun's altitude and phase now. On an endless world the same, at the climate's effective latitude and on the one world clock. It adds everything the active layers know at the place: climate zone, rock, ice, plate and crust age, the weather now (temperature, wind, clouds by level and type, precipitation, sun altitude and twilight phase), day length, slope, continentality, treeline and snowline heights, growing season, crop suitability, landmass, watershed, ocean basin, stream order and hazard.

**Presets and display modes.** The row of **presets** at the top of the *Layers* tab sets the whole map in one click:

| Preset | What it shows |
|---|---|
| **Clean physical** | Shaded relief, rivers and the planet's names, with no fills: a clean physical map that still names continents, oceans, basins, rivers and summits |
| **Satellite** | True colour from space with the same restrained names |
| **Atlas** | The physical map (water contour) with names and pale landmass tints |
| **Analysis** | Every geography layer in full, for reading drainage and basins |

The lit preset goes dark as soon as you change a layer by hand. Each **feature layer** (*Landmasses*, *Ocean basins*, *Watersheds*, *Rivers by size*, *Summits*, *Volcanoes & hazard*) has a **display mode** under its row: **Full** (fills or every symbol), **Outline** (borders only: landmass coasts, watershed divides as faint dashes, basin rims; summits as bare markers) or **Labels** (names only). *Volcanoes & hazard* has Full and Labels, *Summits* Outline and Labels. By default landmasses, basins, summits and hazards show their names, watersheds their divides and rivers in full, so ticking all five Geography layers no longer paints the map over.

All names go through **one placement** for every layer: continents first, then oceans and the large basins, the major rivers, the highest summits and the rest; a name is only drawn where it does not overlap another, and only so many per part of the screen. Ocean and basin names are blue, italic and spaced out; river names follow the river's curve; summits show a small triangle with the name and height. All names have a light halo. Zoom in and more appear. The **Names** slider at the top of the tab sets how many. Narrower rivers get thinner lines, and the small ones are hidden when zoomed out.

**Planet features and names.** On a planet world the server finds the planet's features once (a few seconds the first time a feature layer is shown) on its large-scale map (1728 × 864 cells, about 23 km on an Earth-sized planet):

- **Landmasses**: connected land, coloured; a **continent** when it covers at least 1 % of the planet (Australia 1.5 %, Greenland 0.4 % of the Earth), else an island; islets are grey and unnamed. A ▲ marks each highest point with its height.
- **Summits** by **topographic prominence** (the drop to the key col, found by a union-find sweep from the highest cell down) of at least 400 m, with their **isolation** (the distance to the nearest higher ground); ★ marks the highest summit of every continent (the planet's "seven summits"). The **Names** slider at the top of the *Layers* tab sets how many names and markers are drawn.
- **Ocean basins**: deep-sea basins separated by ridges and continents (each keeps its identity while it lies more than 1000 m below the saddle where it meets a deeper one), with ▼ at the deepest point.
- **Watersheds and rivers**: every land cell drains to the world ocean along a priority-flood (Barnes, Lehman & Mulla 2014). A closed depression whose catchment is arid (P/PET below 0.5) keeps its water: an **endorheic basin**, hatched orange. Runoff follows Budyko's (1974) curve, discharge is summed downstream, cells above 60 m³/s are rivers, ordered by **Strahler** (1957); watersheds are coloured by outlet with their divides darker, and the larger rivers' main stems are named. These rivers are an estimate from 23 km cells. The rivers in the game come from a finer drainage network (7.7 km cells), so a real one can run elsewhere or have another size: see *Rivers by size*.
- **Mountain ranges** (with the *Summits* layer): mountain land by the UNEP-WCMC classes of Kapos et al. (2000) — above 2500 m; 1500–2500 m with slopes of 2°; 1000–1500 m with slopes of 5° or a local relief above 300 m; 300–1000 m with a local relief above 300 m — read on the planet grid (local relief over a cell and its neighbours, about 70 km across, instead of their 7 km radius; slopes between 23 km cells come out gentler than on a fine map). Connected mountain land is one range, parted where a major river (Strahler order 5 or more on the grid) runs through, as valleys part real ranges; it needs at least 15 000 km² and a summit of 400 m prominence. Its axis is the principal component of its cells weighted by their height above its foot, and its spine (where the name runs) the crest's mean offset along that axis. Elongated ones are a *Range*, broad ones *Mountains*, high and gentle ones, and blocks of 2 million km² or more that are not long and narrow, *Highlands*.
- **Lakes** (with the *Rivers by size* layer): the closed depressions of the drainage (15 m or more below their spill level) filled by their **water balance**: the runoff of their catchment plus what lakes upstream spill, against open-water evaporation (PET less the rain on the lake). A lake that can feed its whole surface fills and spills downstream; one that cannot rises only until its evaporating area takes all the inflow, a **closed** (terminal, likely saline) lake, as in the lake-area balance of closed-basin lake studies (e.g. Mason et al. 1994). Depressions holding sea floor are inland seas and stay with the basins. These are the planet grid's lakes (at least two 23 km cells), not the carved lakes of the detail tiles, so small lakes you see in game are not among them and a grid lake can sit a little off its carved lake.
- **Seas, gulfs and bays** (with the *Ocean basins* layer): water partly ringed by land. A sea cell is enclosed when rays in 16 directions meet land within a distance in at least 10 of them (a straight coast gives exactly half), at three scales: 1800 km for **seas** (250 000 km² or more), 700 km for **gulfs** (30 000 km²) and 250 km for **bays** (2000 km²). A candidate must pass the **semicircle test** of the law of the sea for a bay (UNCLOS art. 10: at least the area of the half circle on its mouth), and one that is mostly the same water as a larger one already found is dropped. Whole ocean basins stay as they are.
- **Click** a landmass, a name or a marker for its card: for a landmass its area, coastline (measured on the grid's 23 km cells, so shorter than a finer ruler would find), highest and lowest point, mean height, a hypsometric curve, the share of each Köppen zone, its longest river and its number of summits; for the others their own figures. *Go there* moves the map.
- **Renaming.** Every name is generated from the world and the place, and can be renamed: press **N** (or the rename tool on the rail) and click the name on the map (or *Rename* in the card), type, **Enter** saves, **Esc** cancels; *Reset to generated name* takes it back. Names are 1 to 48 characters. They are stored per world in `<world>/terrain-diffusion/explorer_names.json`, keyed by the feature's own place (a landmass by its highest point, a summit by its cell, a basin by its deepest point, a watershed by its outlet, a river by its mouth, a range by its highest cell, a lake by its lowest, a sea, gulf or bay by its point farthest from land), and every player sees them, in every view, in the labels, in the **Go** box (type a name instead of x z) and in exports. Renaming follows the frontier-editing rule: the page must be opened from a player's own `/td-explore` link, with the world open.
- On endless worlds these layers are greyed out (all but *Rivers by size*): there is no closed landmass, basin or river mouth to find on a map without end.

**Rivers by size.** The layer draws the rivers from the same drainage network the game carves its rivers from.

- The wider the river, the thicker the line. **Show**, under the layer, sets the smallest river drawn; *what fits the zoom* hides small streams until you zoom in.
- The areas you look at are worked out one after another in the background and then kept. On a planet a **dashed** line shows the planet grid's estimate until the real rivers of that area are known.
- Hover over a river for its width and discharge, click its name for a card. The card also gives the **Strahler order**, which counts how often branches of equal rank have joined. It says how branched a river is, not how wide.
- The lines follow the network's 7.7 km cells, so they give the course roughly. The *Rivers & lakes* layer shows the exact banks once you zoom in.

**Villages and roads.** The layer (under *Human*) shows the settlements of the world, also where nobody has been.

- The larger the sign, the larger the place: hamlets have up to 7 buildings, villages 8 to 19, large villages 20 to 29, and towns (square signs) 30 or more. **Show**, under the layer, sets the smallest place drawn; *what fits the zoom* leaves the small ones out in very wide views.
- Thick yellow lines are highways, thinner yellow ones main roads, white ones country roads, dotted lines footpaths. They give the rough course; the road itself bends round the ground.
- **Click a place** for its card: buildings, position, climate, farmland, what it lives from, why it was founded there (where two rivers meet, in a sheltered bay, at the foot of the mountains and so on), and where its roads lead. From the card you can go there, make a waypoint or teleport.
- **Hatched land is not surveyed yet.** What stands there is not known, so do not take it for empty. It is surveyed while you look at it, nearest to the middle of the view first, and the box at the bottom of the map says how many areas are missing. Land you leave before its turn is let go; land once surveyed is kept with the world. An export draws only what is surveyed, and says when something is missing. The roads follow after the places.
- The list is worked out from the climate, the rough lie of the land and the rivers, so where the land is not made yet it says where places are *possible*. From afar these signs are **paler**; nearer, a possible place is a **wide pale ring** with "about here": it stands somewhere inside, and at scale 8 that can be 1,400 blocks from the middle, by the sea or at a river's mouth even more. The land decides the exact spot, or that nothing stands there because the ground is too steep or in the sea. In hilly country by the coast that is a large part of the list, so not every pale sign is a village. **Full colour** means that the land is made and the spot is certain. The number of buildings is final once the place is built. **With a dot** means that the game has built the place.
- **Find the exact spot**, on the card of a possible place, makes the land there and then shows where the place stands, or that there is none. Where nobody has been this can take a few minutes. The card shows how long it has been at it and **Stop looking** ends it. The game also finds the spots near players by itself; an open map then replaces the ring with the sign, and the roads follow.
- **Close to a place the game has planned you see the place itself**: streets, squares, quays and bridges, yards and gardens, the fields round it, and every house in the colour of its use (home, craft or shop, farm building, church, hall or inn, watch or light). Churches, halls, market halls, inns, watches and lights also carry a symbol. The legend names colours and symbols, and the dark mark on a house is its front. **Click a house** for what it is; the card of the place also lists all that stands there. Wells, market stalls and sheds are drawn but not counted as buildings. A place is planned when somebody first comes near, and the map is read from what was planned then: looking at it never makes one.
- **Only what you have discovered.** The explorer shows every settlement. An operator can change that for the world with `/td-village maps discovered` (and back with `/td-village maps all`): the map, the search, the cards and exports then show players only the places they have been to and the roads between those, and nothing is surveyed for it. Open the explorer from the link `/td-explore` gives you, so that it knows who you are.
- See [[Settlements]] for how settlements come about and what counts as discovered.

**Ruler (R) and area (A).** The ruler tool on the rail (or **R**) measures in every view; the area tool (**A**) is the same ruler that closes the path by itself, so it shows the area from the third point on. *Measure from here* in the click card or the right-click menu starts a path at that place.

- Click to add points; a rubber-band line follows the mouse with the length and direction of the next segment. Drag a point to move it; **Backspace** or **Ctrl+Z** undoes; **Esc** clears (and **Esc** again or **R** puts the ruler away).
- Each segment and the total in **km, miles and blocks**, with the **bearing** (degrees from north and the compass point). On a planet the distances are **great circles** on its sphere (haversine; the equator is the planet's period and latitude is linear in z), drawn as arcs, correct across the line where east meets west and on the globe. On an endless world they are block distances times the metres per block.
- **Close** the path (click the first point, double-click or **Enter**) for its **area** (spherical on a planet) and **perimeter**.
- An **elevation profile** along the path with the highest and lowest point and the total ascent and descent, read from the detail tiles where loaded, else the climate cells (fetched along the path), else the planet grid.
- *Snap to my player* starts or ends a point on your position when you click near it; *Copy* puts every point, segment, total, area and the profile figures on the clipboard. The path is kept per world, and exports include it (dashed amber, with `ruler.txt`) while the *Ruler path* layer is on.

**Export (E).** **E**, the export tool on the rail or *Export map…* in the *World* tab opens the export dialog. It opens with the layers you see ticked and your last choices, so a plain export is **E** then **Export**; the zip downloads by itself when it is ready.

- **Projection**: flat (equirectangular), Robinson, globe (orthographic, with a Rayleigh limb), **Lambert azimuthal equal-area**, north or south polar (azimuthal equidistant to 12° past the equator), all on planet worlds, and the block map's plane on any world.
- **Lambert azimuthal equal-area** is centred on the box's middle (on the pole for a box around a pole) and fitted to it, or, without a box, shows the hemisphere about the view's centre. Areas are true everywhere and shapes are true near the centre, with nothing special at a pole, so it is the projection for high latitudes: a box whose middle is 60° or more from the equator opens with it picked instead of the flat or Robinson map (and the dialog says why if you switch back).
- **Area**: the whole planet, the current view, or a **box**: *Select box* (or **B**) and drag on any view (the block map, the flat and Robinson maps, the globe and the polar maps). A box may cross the line where east meets west, and one dragged around a pole takes the pole in.
- **Orthographic of a box.** With the globe projection and *Selected area, seen from above its centre*, the box is drawn as a globe turned so that the box's middle faces you and zoomed so the box fills the picture (with a little margin). A box around a pole is seen from straight above the pole; a box larger than a hemisphere shows the whole disc. Without a box the globe is centred on the view, as before.
- **Width** 1024 to 8192 pixels (at most about 34 million pixels in all).
- **Quality**, with the time each one would take here, worked out from how long this machine took for recent tiles:
  - **Automatic** (default): the finest the dialog can make in about a minute and a half: detail tiles where they are all made already, detail where made and climate tiles elsewhere, climate tiles, or the planet grid.
  - **Fast**: the planet grid (about 23 km cells).
  - **Standard**: the climate tiles (7.7 km cells; at most 400).
  - **Best ready**: the detail tiles that are already made (from looking there on the map), climate tiles where none are.
  - **Full detail**: makes every missing detail tile (at most 400 tiles). Slow: a detail tile can take minutes on a computer without a fast graphics card.
- **True footprints near the poles.** Each pixel stands for its own patch of ground. Where that patch covers more of the world than the data's spacing, which a globe, polar or azimuthal picture does east–west towards the poles (1/cos(latitude) times more of the flat world than north–south, a whole ring of it at the pole), the pixel is the average of up to 16 samples spread over the patch instead of one sample at its centre, so the picture does not alias into speckle and moiré near a pole. Hill shading on these projections of the planet uses the sphere's true metres (east–west a block is cos(latitude) of its equatorial ground), with the slope taken over the same ground north–south and east–west, as the globe's planet grid always did; the block map keeps the flat world's metres.
- **What it cannot change.** The fine relief is generated on the flat world, so it is round in blocks. On the sphere a block east–west is only cos(latitude) as wide, so on any shape-true picture (globe, azimuthal, polar) hills and valleys near the poles are narrower east–west than north–south: about 2× at 60°, 4× at 75°, 11× at 85°, and they line up north–south, towards the pole, when seen from above. That is the world itself, not the picture; the flat map and the block map show the relief round, as you walk it, at the cost of stretching the coastlines.
- **Looks like the map.** The picture is drawn the way the map draws itself: the same colours, hill shading, contours and coastline, read smoothly between the data's cells (a bicubic surface, kept within the neighbouring values so it adds no false islands) with a crisp one-pixel coastline, never the coarse cells blown up as blocks.
- **On the map picture**: the layers as you see them (the composite), **Names and symbols**, wind arrows and latitude lines. Feature layers shown as *Outline* or *Labels* keep that look in the composite.
- **Geographic names** (planet worlds), each category ticked on its own and remembered, whichever layers are on in the map: **Peaks** (▲ with the name and the height under it; the highest of each continent with a gold dot; fewer and only the most prominent on a whole-planet picture), **Volcanoes** (a cone with a crater notch, red), mountain **Ranges** (letter-spaced capitals along the range's spine; a broad high block is named *Highlands*), **Oceans and seas** (blue italic, letter-spaced; oceans in capitals), **Gulfs and bays**, **Lakes** (a lake symbol with the name in blue italic; only the larger lakes, a few dozen at most for a 2048 px picture. A picture drawn from detail tiles, or from climate tiles over a box up to about 500 km across, names the lakes the game carves, from its drainage network at 7.7 km cells; reading them the first time can add a minute or two to the export. Other pictures name the planet grid's lakes, which match the game's larger lakes but not its small ones), **Rivers** (blue italic along the river, read left to right; on pictures without detail-tile rivers their lines are drawn too: the game's own where they are already worked out, else the planet grid's estimate) and **Landmasses** (continents in spaced bold capitals, islands in plain type). Symbols are vectors drawn at the picture's own size, so they stay sharp at 8192 px. Names are placed by importance — continents, oceans, seas, ranges, gulfs, large lakes, islands, rivers, bays, then peaks by prominence — and a name that would overlap one already placed is left out; a point name tries the right of its symbol, then the left, above and below. Over **satellite** imagery the names are light with dark halos (white land names, light-blue water names); over the other layers they are dark with white halos. With *The layers as you see them* off, each layer also comes as `labelled/<id>.png` with the names and symbols, and `layers/<id>.png` stays clean for GIS use; so a satellite-only export gets a named satellite picture. `legends/labels.svg` shows the symbols and type styles. **Names and symbols** off leaves every name out. On an endless world only the rivers have geographic names, and they come when the *Rivers by size* layer is on (frontier, waypoint and ruler names still come).
- **Save the view as PNG** (in the dialog and the *World* tab) saves the map exactly as on screen, at screen resolution, at once, with the scale bar in the corner.
- **Frontiers (borders, tint, names)**: MapFrontiers frontiers over every picture, whatever layer it shows (satellite, physical map, temperature, …): the composite and, as `labelled/<id>.png`, each layer (`layers/<id>.png` stays clean). As on the map: a colour tint on land that lets the relief and texture show through (the frontier's hue over the picture's light, plus a light multiply so pale ground keeps the colour), sea and lakes left clear, borders in a darker shade of the colour over a thin light halo, and names in spaced capitals sized to the frontier (a name that would overlap another is left out). The tint follows the Frontiers layer's opacity; paths are lines only. On by default when the Frontiers layer is on, and it works with the layer off; frontiers hidden from web maps come only when *include those hidden from web maps* is ticked.
- **Cut-out of a frontier**: *Area* → *Cut out a frontier* (or **Export cut-out…** in the selected frontier's section) exports the layers ticked, and the composite, inside one frontier only (names that would not fit whole inside it are left out; without water, so are the names of seas and gulfs): the frame is the frontier's outline (globe and Lambert) or its box plus a small margin (across the date line too), and every PNG is transparent outside the frontier, its edge anti-aliased. **Include water** off makes the sea and lakes inside it transparent as well (rivers stay). A thin **border line** just inside the edge is on by default, the **tint** off; names, lines and the grid are cut to the frontier too. Chunk frontiers fill their chunks, polygons keep their holes; a path frontier has no area and cannot be cut out. The world files fit the cropped frame, and `vectors.geojson` holds the frontier and the features inside it. Works on endless worlds (block map).
- **Output**: one zip with a PNG per layer, the composite, an SVG legend per layer plus `legends.json`, `vectors.geojson` (frontiers, waypoints, players, wind arrows, ruler, named features: summits, volcanoes, lakes, seas, gulfs and bays as points, rivers and range spines as lines; a river carries its width, depth, discharge, length and Strahler order, and its `source` says whether it is the game's own or the planet grid's estimate), `features.json` (every named feature with its figures and names), a world file (`.pgw`; plus a `.prj` for flat maps of a planet), `metadata.json` (projection, area, sizes, sources, the weather's time) and a `README.txt`.
- It is rendered by the server in strips on background threads at low priority, with a progress bar, the time left and **Cancel export**. Tiles not yet made are made as the map would make them when you look there; the dialog and `metadata.json` say what the picture was read from.

**Keys** (also under **?**):

| Keys | What they do |
|---|---|
| Drag, arrow keys; wheel, pinch, **+ −** | Pan; zoom (a two-finger pinch on a touch screen or a trackpad zooms towards the fingers) |
| **F**, **G**, **M**, **O** | Find me; globe; back to the map; overview inset |
| **H**, **R**, **A**, **B**, **N**, **E** | Pan, ruler, area, select a box, rename, export |
| **1 2 3 4**, **P**, **/**, **I** | Layers, Places, Weather, World tab; fold the panel; find a layer; more or fewer readout rows |
| **C** | Copy the `/tp` command of the place under the pointer |
| **Shift+R** | Read the weather again |
| **Backspace**, **Esc** | Undo a ruler point; close what is open, clear, back to panning |
| **?** | Help |

**Clicking the map** opens a small card at that place with its coordinates and *Copy /tp*, *Copy x z*, *Waypoint*, *Teleport*, *Measure from here* and *Centre*; right-click has the same in a menu. Clicking a frontier or a named feature opens their own card as before.

**Physical map.** The *Physical map (water contour)* layer draws the world the way a printed physical atlas does:

- **Sea**: bathymetric blues from the real water depth: pale turquoise over the continental shelf and in shallow seas, deeper blue down the slope, navy in the abyss, with a soft shading of the sea floor so ridges, trenches and seamounts show. A thin dark line marks the coast.
- **Lakes and rivers** in clear blue. Ice shelves and sea ice are white.
- **Land**, coloured by one of (*Physical map* section, or the buttons under the layer):
  - **Biome ground shade** (default): every biome has a soft ground-cover colour: dense greens for rainforest and forests, darker green for wetlands, olive and yellow-green for savanna and grassland, khaki for steppe and scrub, pale sand for deserts, grey-green for tundra, grey for bare rock and high scree, white for ice and glaciers. The colours blend smoothly across biome borders and are lit by a soft hillshade, so mountain ranges read as on a wall map. Zoomed far out, where no biome tiles are loaded, the ground colour is that of the biomes the game's classifier gives the coarse climate (temperature, its seasonality, rainfall and its seasonality, height), mixed over each coarse cell, and turns into the detail tiles' biome colours as you zoom in.
  - **Elevation tint**: green lowlands, yellow and tan hills, brown mountains, white peaks.
- **Biome filter**: type a biome or a group (`Group: forest`…) and press **Keep**; the kept biomes stay in full colour while all other land fades to neutral grey. Several can be kept; each chip has a **×**. **Use search result** keeps the biomes of the current biome search. The filter applies to detail tiles (zoom in); the legend says so when you are too far out.

The legend shows the depth scale and the ground-cover key (or the height scale). The look works at every zoom; the tiles are drawn in the browser from the same cached data tiles as the other layers.

**Information under the mouse.** A panel in the top right shows the block x/z, the height in metres and as block y, the slope, the biome, the mean, warmest-month and coldest-month temperature, rainfall, the prevailing wind and the distance from you. Far out (no detail tile loaded) the values come from the coarse grid and are marked approximate.

**Biome search.** Type a biome (the list suggests every biome that is switched on in this world) or a group such as `Group: forest`, `Group: grassland`, `Group: desert`, `Group: tundra`, `Group: wetland`, `Group: alpine` or `Group: coast`, choose to search from your player or the map centre and how far (about 45 to 135 km), and press **Find**. The matching areas light up on the map and the nearest are listed with their distance; **Show** centres the map on one, **Teleport** takes you there. **Search further** widens the search. Searching computes detail tiles, so wide searches take a while the first time.

**Find rivers.** In the *Places* tab, choose a size (from *Any size* to *Giant*, over 1 km wide), whether to search from your player or the map centre, and how far, then press **Find rivers**. It works in every world with rivers.

- On a planet, *Expected, not checked yet* shows at once what the planet grid expects, marked **?** on the map. These are estimates: each goes when the search has been there, and the real rivers take its place. An endless world has no such grid, so there the first result takes longer than the next ones.
- The first search in an area nobody has looked at has to work out its land first. The progress line says how many areas are done and how long the rest will take at least at the speed of your computer so far. Large rivers take longer, because they are followed to where their water comes from. What is worked out is kept, so the next search there is quick, even while other terrain is still being made.
- Results appear while the search runs, nearest areas first. **Stop** ends it early, **Go on** continues, **Search … km** widens it.
- **Largest** or **Nearest** puts that first in the list. Each river shows its name, width in metres and blocks, depth, discharge, distance and direction, and how long it is.
- **Click a river** to highlight its known course and centre the map on its widest point. From there you can copy the `/tp` or teleport to its bank.
- **Largest rivers of the planet** (planet worlds) takes the planet grid's largest rivers and looks each one up in the game's own network. Rivers not looked up yet are marked as estimates.

**Find villages.** In the *Places* tab, choose a size, whether to search from your player or the map centre, and how far, then press **Find villages**. The list shows the nearest or the largest first, with distance, direction and position; click one to see it on the map. Land that is not surveyed yet is surveyed on the way, area by area from the nearest on, and the places show up as they are found; **Stop** ends it and keeps what was found. In a wide search over new land this can take a long time. *Possible* marks places whose land is not made yet (see *Villages and roads* above). *Name* searches for part of a name, and so does the *Go to* box at the top (only in land already surveyed). Two places can share a name, so look at the position too.

**Waypoints.** Right-click the map (or use **Add at map centre** / **Add at my player**) to add a waypoint with a name, a note and a colour. Waypoints are stored per world in `<world>/terrain-diffusion/explorer_waypoints.json`. Click one in the list to centre it; edit, delete or teleport with its buttons. **Export JourneyMap** downloads a zip with one JourneyMap waypoint file per waypoint (unzip its `waypoints` folder into `journeymap/data/<sp or mp>/<world>/` while the game is closed; JourneyMap 6 imports them at the next start). **Export Xaero** downloads a Xaero's Minimap waypoint file (copy it over `mw$default_1.txt` in the world's `XaeroWaypoints/<world>/dim%0/` folder, or merge the lines).

**Teleport.** The right-click menu, the search results and the waypoint list can teleport you. It works like `/tp`: you need operator rights (permission level 2), or cheats enabled in single player. The explorer only teleports the player whose `/td-explore` link is open, on the server thread, to the ground (or water surface) at the chosen x/z. Without the right, the buttons are greyed out and the right-click menu still offers **Copy /tp command**.

**Frontiers (MapFrontiers).** With [MapFrontiers](https://modrinth.com/mod/mapfrontiers) installed, the overworld's frontiers are drawn like countries on a political wall map, on the main map, the world maps and the globe alike:

- **Tint, not paint.** A frontier's colour tints the land while the relief keeps its light and shade, so mountains, valleys and rivers stay visible through it. The sea is left sea-coloured. The layer's opacity slider (also *Frontiers tint* in the *Globe & world maps* section) sets how strong the tint is.
- **Border** in a darker shade of the frontier's colour over a thin light halo. Frontiers drawn as a path show as a line.
- **Name** in spaced capitals with a light halo, at the middle of the frontier, sized to it. A name that would not fit at the current zoom, or would run into another name, is left out until you zoom in.
- **Which frontiers.** All global frontiers, plus **your own personal frontiers** when the page was opened from your `/td-explore` link (the link's key says who you are; other players' personal frontiers are never sent). Frontiers hidden from web maps in MapFrontiers (the *Webmap* visibility flag) stay hidden unless you tick *include those hidden from web maps* in the legend; names follow the *WebmapName* flag.
- On a planet world a frontier that crosses the line where east meets west is drawn across it in one piece.
- The list is read again every 4 seconds, so new and changed frontiers appear on their own. Without MapFrontiers the layer is greyed out, the *Frontier* section stays hidden and nothing else changes.

**Measuring a frontier.** Click inside a frontier (on the main map, a world map or the globe) to select it: its border turns bright, the rest of the map darkens a little, and the *Frontier* section of the panel shows its figures. Where frontiers overlap, each further click selects the next one. Click outside every frontier, press **Esc** or use *Deselect* to drop the selection; dragging the map never selects. On a world map or the globe a click outside any frontier still opens that place in the main map when nothing is selected.

| Figure | What it is |
|---|---|
| **Area** | Total, land and water, in km² (hectares and m² for small frontiers), with the share of each; the number of blocks² on the map as a second figure. Small frontiers also split the water into sea, lakes and rivers. |
| **Length** | The greatest ground distance between two points of the frontier, with its compass direction (solid yellow line on the map) |
| **Width** | The greatest extent across that length (dashed yellow line) |
| **North–south, east–west, perimeter** | The plain extents and the length of the border (holes included) |
| **Temperature** | The average over the frontier (yearly mean), the coldest and the hottest place by their yearly mean, and the seasonal extremes (the lowest coldest-month and the highest warmest-month temperature found inside), in °C |
| **Precipitation** | Average, driest place and wettest place, in mm per year |
| **Elevation** | Average of the land, lowest point (the sea floor where the frontier reaches the sea) and highest point, in metres |
| **Position** | Centre and bounding box in blocks (and latitude / longitude on a planet world), with *Centre map* |

The blue values are links: click one to move the map to that place (a red ring marks it); the highest point also carries a ▲ on the map.

- **True ground values.** An area is blocks times the square of the world's metres per block (30 m divided by the world scale), and distances likewise. On a **planet world** the flat map stretches the ground east–west towards the poles, so every cell is weighed by cos(latitude), lengths are great-circle distances and the east–west extent is taken along the frontier's own latitude: the same outline covers half the ground at 60° that it covers on the equator. Averages are weighed by the same true area.
- **From the terrain, not the picture.** The server rasterises the frontier (polygons, and chunk frontiers with their holes and separate parts) on the data the map layers are drawn from: sea is ground below sea level, lakes and rivers are the world's own water. A first answer comes at once from the coarse terrain model (cells of 256 map pixels, about 7.7 km; land and sea only). A frontier small enough to fit in at most 16 new detail tiles (96 with those already loaded) is then measured again on the terrain itself, at 30, 60 or 120 m per cell, and the figures update in place. On a planet world a frontier too large even for the coarse model is read from the planet's large-scale map (about 23 km per cell); on an endless world such a frontier gets its outline figures only. The note under the figures always says which of these was used, at what cell size, and whether the split is an estimate. Rivers narrower than a cell count for their share of it.
- **All frontiers.** The list at the bottom of the section shows every visible frontier; *Measure all* fills in the quick (coarse) figures and sorts by area, a click on a row selects and centres that frontier, and *Copy CSV* puts the measured ones on the clipboard as spreadsheet text with every figure.
- Temperature and rainfall are the climate the terrain is generated from (the same as the *Temperature* and *Rainfall* layers), not the weather of a given day.

**Editing frontiers.** The *Frontier* section also creates and changes frontiers. Every change is made in MapFrontiers itself, as the player whose `/td-explore` link opened the page: MapFrontiers applies its own rules (your personal frontiers are yours; global frontiers as its settings allow), saves the change and shows it on its own map, for you and everyone else, at once. The figures of the frontier are measured again after a change.

| Tool | How |
|---|---|
| **New frontier** | Click *New frontier*, then click on the main map to place the corners one after another. **Double-click** (or **Enter**, *Finish*, or a click on the first corner) closes the outline and asks for the name (two lines, 48 characters each, as in MapFrontiers), the colour and whether it is a personal or a global frontier. **Esc** or *Cancel* drops the drawing; **Ctrl+Z** or **Backspace** takes the last corner back. |
| **Edit shape** | Select a frontier, click *Edit shape*: every corner gets a handle. **Drag** a handle to move the corner (the outline follows while you drag), click the small **+** in the middle of an edge to add a corner there (keep the button down to drag it on), **right-click** a corner, or point at it and press **Delete**, to remove it (a frontier keeps at least 3). **Ctrl+Z** undoes step by step. *Save* (or Enter) writes the new outline, *Cancel* (or Esc) leaves the frontier as it was. |
| **Rename / colour** | Name and colour (colour picker) of the selected frontier |
| **Delete** | Deletes the selected frontier, after asking |

- **Moving the map while editing** works as always: drag the map, scroll to zoom, use the arrow keys. A drag that starts on a handle moves the corner and never the map; a double-click does not zoom while you edit.
- **Planet worlds.** A frontier across the line where east meets west is edited in one piece, from either side of the line. Corners you did not touch are stored exactly as they were; corners you moved or added are stored inside the planet's own range of x.
- **Polygon frontiers** can be reshaped. Frontiers made of **chunks** and **path** frontiers can be renamed, recoloured and deleted here; their shape is edited on the MapFrontiers map. New frontiers are always polygons, with at most 5000 corners.
- **Who may edit.** You must have opened the explorer from your own `/td-explore` link and be online in the world: the change is made as you. If MapFrontiers refuses (a global frontier you may not change, somebody else's frontier), the page says so and nothing changes; an unsaved shape stays on screen so you can cancel or try again. A page opened without the link, or from the server console, shows the tools greyed out with the reason. Should a MapFrontiers version hide the per-player operations the explorer uses, it falls back to MapFrontiers' public interface, which only knows global frontiers; the explorer then allows it for operators only.

**Globe and world maps (planet worlds).** In a planet world (the *Supercontinent* and *Earth* presets) a row of buttons appears at the top of the map, and a *Globe & world maps* section in the panel:

| View | What it is |
|---|---|
| **Map** | The main map described above. On a planet it also marks the poles, the equator and the line where east meets west, shows the latitude and longitude under the mouse, and repeats frontiers, waypoints and players across that line |
| **Globe** | The planet as a sphere. Drag to turn it, wheel to zoom. Towards the poles each screen pixel averages the stretch of the map's rows it covers (a ring's mean at the pole), so the poles do not break up into moiré (the relief's own north–south grain stays: see *What it cannot change* under Export) |
| **Flat** | The whole world as one flat map (plate carrée). Drag left or right and it runs round through the east-west line |
| **Robinson** | The classic rounded world map, with less stretching near the poles |
| **N pole / S pole** | The world seen from above a pole, out to a little past the equator. Drag to turn it; drag to move it once zoomed in |

- **Layers**: the same layer list as the block map (see *Layers*): what the world views draw is chosen under *Layers*, composited in the same order at the same opacities. Layers the planet grid cannot show (rivers, biomes, contours, the yearly-mean wind arrows, the biome search) are greyed out there with the reason.
- **Latitude lines** (a layer): a grid every 30°, the **equator**, the **tropics** (23.4°, dashed orange) and the **polar circles** (66.6°, dashed blue), named on the map.
- **Markers**: players and waypoints (layers), and a small red square where the main map is looking. **◎** turns the globe to you.
- **Under the mouse**: latitude and longitude, block x/z, height or depth, temperature, rainfall, the climate zone and the frontier there.
- **Click a place** to open it in the main map (**M** or the *Map* button goes back without moving; **G** opens the globe).

These views are drawn from the planet's own large-scale map: the layout of land and sea, the broad heights and the climate that the terrain is generated to follow. Mountain ranges and the exact coast only exist once the terrain there is generated, so they show on the main map, not here; heights on the globe are the broad ones. The first time a world's globe is opened the planet is read once (some seconds). Endless worlds (all other presets, and worlds made before planets) have no globe: the buttons and the section are hidden.

**Climate filter, coordinates, seed.** The climate filter dims places outside the chosen elevation, temperature, seasonality and rainfall ranges; **Fit sliders to the view** sets the ranges to what the view shows. The *Coordinates* section shows metres per block and the block coordinates of the last click (with a `/tp` command to copy), and **Go** jumps to typed coordinates. The seed is shown and cannot be changed while a world is open. Live players are drawn with heading arrows and refreshed every 2 seconds.

**Safety.** The explorer listens on `localhost` only. It refuses requests whose `Host` is not localhost, and changes (waypoints, teleport) need a header a foreign web page cannot send without the browser asking first. Measuring a frontier goes the same way (its outline is posted to the server with that header) and only reads the world. Editing a frontier needs, on top of that header, the key of your `/td-explore` link (as a teleport does), so another program on the machine that does not know the key cannot change a frontier; the input is checked (corner count, coordinates inside the world, name length, colour) before MapFrontiers sees it. The explorer never changes how chunks generate.

The explorer runs inside the game (or server) and only while it is running.

**Plugging in a global model.** The weather layers read the interface `weather.GlobalWeatherField`: `sample(xM, zM, point)` fills a `Point` (2 m temperature, 10 m wind, low/mid/high cloud cover, convective form, precipitation and its type, thunder, humidity, sea-level pressure, fog) and names its source (`SIM`, `MODEL`, `GCM`). The explorer's own provider (`ExplorerWeather.Today`) asks the regional simulation first, then an installed global field, then the large-scale model. A planet-wide circulation model plugs in with `GlobalWeatherField.install(field)` (and `install(null)` to remove it): from then on the explorer draws its fields wherever the regional simulation has no tile, the hover readout names it *planet GCM*, and **Pressure** becomes available (the registry checks `GlobalWeatherField.installed()`). Nothing in the explorer depends on a particular model.

**Explorer endpoints** (all on localhost; GET unless noted): `/api/layers` (the registry: groups, layers, availability per view, legends), `/api/weather_status` (with every zone's clock on planets), `/api/layer_tile?layers=a,b&kind=c|n&L&ti&tj` (server-rendered map tiles, several layers in one answer), `/api/world_layers?layers=&w=` (planet textures), `/api/point?i&j` or `?lat&lon` (the hover readout), `/api/sun?i&j` or `?lat&lon` (the day at a place: local time and zone, sunrise, sunset, day length or polar day / night, civil twilight), `/api/wind_now`, `/api/features`, `/api/settlements/area?t=row:column,...&min&roads&page`, `/api/settlements/search?x&z&km&min&q&sort&page` (`open`: land not surveyed yet, which a request with `page` has surveyed), `/api/settlements/card?x&z`, `/api/settlements/plan?x&z` (the streets, houses and fields of a planned place; read, never made), `/api/settlements/spot?x&z` (POST; makes the land there: ask again until it is done, `stop=1` ends it) (settlements and roads), `/api/rivers/search` (POST `x, z, km, w`; also `/state`, `/stop` (POST), `/course`), `/api/rivers/spot?ci&cj` (the exact place at a river cell), `/api/rivers/map`, `/api/rivers/named`, `/api/rivers/planet` (GET and POST), `/api/drop?page&n=1,2` (POST: requests sent with the header `X-TD-Want: page.number` that the page no longer waits for), `/api/names` (GET; POST `{id, name}` renames, an empty name resets), `/api/export/start` (POST), `/api/export/status?job`, `/api/export/cancel?job` (POST), `/api/export/download?job`.

**References.** Barnes, Lehman & Mulla (2014) *Priority-flood*, Computers & Geosciences 62; Budyko (1974) *Climate and Life*; Conrad (1946) *Usual formulas of continentality*, Trans. AGU 27; Grace, Berninger & Nagy (2002) *Impacts of climate change on the tree line*, Ann. Bot. 90; Köppen (1936); Kottek et al. (2006) *World map of the Köppen-Geiger climate classification updated*, Meteorol. Z. 15; Müller et al. (2008) *Age, spreading rates and spreading asymmetry of the world's ocean crust*, G-cubed 9; Ohmura, Kasser & Funk (1992) *Climate at the equilibrium line of glaciers*, J. Glaciol. 38; Riley, DeGloria & Elliot (1999) *A terrain ruggedness index*, Intermountain J. Sci. 5; Strahler (1957) *Quantitative analysis of watershed geomorphology*, Trans. AGU 38; Thornthwaite (1948) *An approach toward a rational classification of climate*, Geogr. Rev. 38; Willmott, Rowe & Mintz (1985) on Thornthwaite above 26.5 °C; NASA Blue Marble and ESA Sentinel-2 for the satellite tones.

## Commands

| Command | What it does |
|---|---|
| `/td-explore` | Prints the link to the terrain explorer |
| `/td-weather` | Reports the weather where it is run: temperature and how far from the usual, humidity, rain, thunder and cloud levels, the local wind (speed, the direction it comes from, gustiness, "(under cover)" or "(enclosed)") and the regional wind. Only in a Terrain Diffusion overworld with `weather.regional=true`. Details on [Weather and Climate](Weather-and-Climate#the-weather-and-td-weather-commands). |
| `/td-body` | Your body temperature in full: core and skin, trend, what it feels like and why (air or room, sun or shade, heat sources, wind at you), clothing, wetness, the heat balance, the effects of your stage and what would help. `/td-body <player>`, `reset` and `set <core>` are for operators. See [[Body Temperature]]. |
| `/td-farming` | The world's farming mode and the soil and crop verdict of the block you look at; `/td-farming off\|gentle\|realistic` changes the mode (operators). See [[Farming and Soil]]. |
| `/td-ambient` | Client: the positional ambient sounds. `status` what plays (kind, distance, volume, occlusion) and the scanner's cost per tick; `cells` the best clusters near you and the distant shore; `probe` wind, gusts, waves and shelter here. See [Weather and Climate](Weather-and-Climate#sounds-around-you-positional). |
| `/weather clear\|rain\|thunder` | Vanilla; overrides the regional weather everywhere for its duration |
