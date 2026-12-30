# All settings

<!-- Written by ConfigOptionsCheck from the options' descriptions (argument: wiki). Change those, not this page. -->

Every option of the mod, in the order of the settings screen's pages. Open it with **Mod Menu** (the mod's **Configure** button) or with the key
**Open Terrain Diffusion settings**; see [[HUD Settings and Maps]].

- The options of your own game are kept in `config/terrain-diffusion-mc-client.properties`.
- The rules of the worlds are kept in `config/terrain-diffusion-mc.properties`. On a server they are the server's: its operators (permission level 3)
  change them in the same screen, everybody else sees them in grey.
- The options of the page **This World** are saved with the world. Most were decided when it was created.
- The files may be edited by hand too. The screen changes single values in them and leaves comments and everything else alone.

Options marked **edge** change the land: in a world already played, an edge shows where old and new land meet.

## Weather Display

The temperature, wind and humidity where you stand and your body temperature: where they are shown, how big, in which units.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Weather display | On, Off | On | at once | Temperature, wind and humidity where you stand, shown left of the hotbar in Terrain Diffusion worlds. | `weather_display` |
| Position | Left of hotbar, Right of hotbar, Top left, Top right, Bottom left, Bottom right | Left of hotbar | at once | Where the weather display sits. Beside the hotbar it moves to the other side, or to the top left, when the window is too narrow. | `hud_position` |
| Size | 50% to 200% | 100% | at once | Size of the weather display, relative to the GUI scale. | `hud_scale` |
| Backdrop | 0% to 100% | 35% | at once | Darkness of the panel behind the weather display. 0% shows the text alone. | `hud_background` |
| Wind arrow | Follows view (`view`), North up (`north`) | Follows view | at once | Follows view: the arrow points the way the wind blows as you look (up: wind at your back). North up: like a map. | `wind_arrow` |
| Temperature | °C (`celsius`), °F (`fahrenheit`) | °C | at once | The unit of the weather display and of the map. | `temperature_unit` |
| Wind speed | km/h (`kmh`), m/s (`ms`), mph, knots, Beaufort | km/h | at once | The unit of the weather display and of the map. | `wind_unit` |
| Thermometer | On, Off | On | at once | The small thermometer beside the temperature. | `hud_thermometer` |
| Humidity | On, Off | On | at once | The humidity of the air in the weather display. | `hud_humidity` |
| Gusts | On, Off | On | at once | The strongest gust of the last moments, under the wind. | `hud_gusts` |
| Feels like | On, Off | On | at once | After the temperature: what it feels like where you stand (wind chill, sun or shade, humidity, wet clothes, water, fires nearby), when it differs by a degree or more. | `hud_feels_like` |
| Body meter | Off, Bar, Bar + number (`bar_number`) | Bar | at once | Your body temperature above the hearts: a thermometer from cold blue to hot red (ticks at 32, 35, 37, 38.5 and 40 °C) with an arrow for where it is going. Bar + number also writes it. /td-body tells everything. | `body_meter` |
| Body state label | On, Off | On | at once | A small icon and a word next to the body meter (Shivering, Hypothermia, Heat exhaustion...). | `body_label` |
| Body screen effects | Full, Reduced, Off | Full | at once | Frost, heat vignette, dark edges, camera sway and hand tremor when you are too cold or too hot. Reduced: fainter, steady, no camera motion. Off: none (the game effects stay). Vanilla's Distortion Effects slider also scales the camera motion. | `body_effects` |
| Wind in the eyes | Full, Reduced, Off | Full | at once | Blowing rain, snow, sand and dust in strong wind make your eyes water and squint when your head is unprotected (worse facing into the wind; a helmet helps, goggles stop it). Reduced: fainter and steady, nothing moves. Off: none. Vanilla's Distortion Effects slider also scales the moving parts. | `wind_vision` |
| Wind in the eyes strength | 0% to 150% | 100% | at once | Scales the wind-in-the-eyes screen effects (0: none, 100%: as designed, up to 150%). | `wind_vision_strength` |

## Calendar

The day, month and year of the world, in a corner of the screen.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Calendar | On, Off | On | at once | Day, month and year of the world (the world's first day is the 1st of its start month, Year 1, chosen when the world is created and changed with /td-date; a year has 365 game days). Below the weather display when both are in the same corner. Hidden with F1. | `calendar` |
| Position | Top left, Top right | Top left | at once | The corner of the screen the calendar stands in. | `calendar_position` |

## Sounds

The wind, leaves, sand, water, surf and thunder around you, and how loud each is.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Wind sounds | On, Off | On | at once | The wind where you stand, with leaves, grass and blowing sand or snow around, muffled under cover. Silent in calm and light air. Volume follows Weather in Music & Sounds and the sliders below. | `wind_sounds` |
| Nature sounds: loudness | 0% to 200% | 100% | at once | Loudness of wind and running water together, on top of the volumes of each kind. Surf and thunder have their own. | `nature_volume` |
| Wind | 0% to 200% | 100% | at once | Loudness of the wind itself: over the open land, in your ears, and whistling at walls and bars. On top of Weather in Music & Sounds. | `wind_volume` |
| Follow gusts | On, Off | On | at once | Wind, leaves, grass and sand get louder and softer with every gust where it passes. Off: they follow the mean wind only. | `gust_swells` |
| Leaves & grass | 0% to 200% | 100% | at once | Loudness of all leaves and grass in the wind. With Sounds around you on, Trees and Grass below set each of them on top of this. | `foliage_volume` |
| Blowing sand | 0% to 200% | 100% | at once | Loudness of blowing sand and dry snow in strong wind. | `sand_volume` |
| Thunder | 0% to 200% | 100% | at once | Loudness of thunder. Its sound travels at 343 m/s: about 3 seconds per kilometre after the flash. Heard up to about 20 km, ever lower and softer with distance. | `thunder_volume` |
| Sounds around you | On, Off | On | at once | Sounds placed where they come from: each tree, meadow and dune in the gust that passes it, brooks, rivers and falls, surf on the shore, and the wind from its direction. Muffled behind walls and indoors. Leaves, grass, sand and wind follow Weather in Music & Sounds; water and surf follow Ambient/Environment. Off: only the wind, leaves, grass and sand right around you, from no direction. | `ambient_sounds` |
| Trees | 0% to 200% | 100% | at once | Broad leaves, birches and aspens, needles, palms, bamboo and bare branches, each with a sound of its own that follows the gusts. Silent in calm. | `ambient_trees` |
| Grass & crops | 0% to 200% | 100% | at once | Short and tall grass, dry grass, reeds and crops in the wind. Short grass is hardly heard. | `ambient_grass` |
| Drifting sand | 0% to 200% | 100% | at once | Hiss of sand, dust or dry snow drifting off exposed ground in strong wind; none when the ground is wet. | `ambient_sand` |
| Rivers & lakes | 0% to 200% | 100% | at once | Running water by its speed and depth: brooks, riffles, rapids, white water at boulders, and falls by their height. A slow river is silent. Ripples at the banks belong to Surf. | `ambient_water` |
| Surf | 0% to 200% | 100% | at once | Waves breaking on the shore, in the rhythm of the waves and bigger in sets, with the wash between them; heard from further away when the surf is big. Drawn waves are heard where their lip comes down, and from inside their tubes. Close to the water's edge, on lakes too: the thin sheet running up and trickling back, over sand, pebbles or rock. | `ambient_surf` |
| Wind direction | 0% to 200% | 100% | at once | Loudness of the wind over the land, heard from where it blows; indoors it comes through the largest opening. At 0% it has no direction. | `ambient_area_wind` |
| Whistling wind | On, Off | On | at once | Strong wind whistles at walls near you and hums in chains, bars, fences and ropes. | `ambient_whistle` |
| Most at once | 4 to 16 | 10 | at once | How many of these sounds may play at once (4 to 16), for moments a few more while one piece fades into the next. Waves that break close by go first and may go beyond it. Fewer leaves more sound channels for other mods. | `ambient_max_sources` |
| With AmbientSounds | Auto, Full, Reduced, Minimal | Auto | at once | If the AmbientSounds mod is installed it plays its own forests, rivers and sea. Auto: Reduced when it is installed, else Full. Reduced lowers the overlapping sounds here; Minimal lowers them further and keeps only wind-blown sand and the gale whistle at full. | `ambient_overlap` |
| With Sound Physics | On, Off | On | at once | If the mod Sound Physics Remastered is installed, it muffles this mod's sounds behind walls and adds echoes in rooms and caves. Without that mod nothing changes. | `sound_physics` |

## Clouds & Shaders

The clouds, waves, rain, lightning and light of the weather, and the shader packs that draw them.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Weather in Shader Packs | On, Off | On | at once | Sends the regional weather to the shader pack: clouds, storm cells, shelf clouds and rain shafts out to the edge of the drawn world (Distant Horizons included), and plants that sway with the wind. Needs Iris, and a pack that draws it: the Terrain Diffusion Weather pack, or Photon + TD Weather. | `shader_weather` |
| Cloud Quality | Low, Medium, High, Ultra | High | at once | How carefully clouds are drawn: steps through the cloud, steps towards the sun for its light and shadows, and the finest billows. Low for slower graphics cards, Ultra for the sharpest clouds. | `cloud_quality` |
| Cloud Distance | Horizon to 300 km | Horizon | at once | How far clouds are drawn, up to 300 km. Horizon: until the haze hides them (about 150 km), never closer than the drawn world (Distant Horizons included). Beyond 150 km the air is made clearer, so the far clouds show: near the ground only the tops of storms and high cloud, as the Earth curves away; more from a mountain. Further costs more. | `cloud_distance_km` |
| Detailed Cloud Shadows | On, Off | On | at once | Cloud shadows worked out for every pixel of vanilla and Distant Horizons terrain, every cloud layer included. Off: softer shadows from the weather grid alone (cheaper). In Photon, the shadows of the weather's clouds. | `cloud_shadows` |
| Replace Pack Clouds | On, Off | On | at once | In Photon + TD Weather: the weather's clouds (every type, from fair-weather cumulus to thunderstorms, stratus and cirrus) are drawn in place of Photon's own while the regional weather is on. Off: Photon draws its own clouds and only the storms are added. | `cloud_replace_pack` |
| Temperature Colour | 0% to 100% | 60% | at once | With Photon + TD Weather or the standalone pack: the light follows the temperature of the air. Below about 0 °C bluer and paler with clearer air, strongest near -25 °C; above about 30 °C warmer with bleached highlights and some haze, strongest near 42 °C. Fades out indoors, in caves and under water. Heat Shimmer has its own switch. | `temperature_colour` |
| Heat Shimmer | On, Off | On | at once | In Photon + TD Weather: on hot, dry, clear days around noon the air shimmers low over the ground some way off, out to the edge of the render distance. Never in rain, under cloud, at night, indoors or underwater. | `heat_shimmer` |
| Ocean Waves | Off, Low, Medium, High | Medium | at once | In Photon + TD Weather: waves on the sea and lakes grow with the wind, its fetch and how long it has blown, run before it, and remain as swell when it drops or turns. Ripples and cat's-paws follow the gusts; calm water is glassy. They never repeat. More waves per pixel from Low to High; Off: Photon's own waves. | `ocean_waves` |
| Whitecaps and Foam | On, Off | On | at once | Whitecaps in strong winds (as much of the sea as measured at sea), foam streaks along the wind in gales, and surf where waves break over shallow water. | `wave_foam` |
| Breaking Waves | Off, Low, Medium, High | Medium | at once | Waves bend round headlands, stand up and break on beaches and rocks near you, with foam, spray and the wash up the sand. Drawn without shaders and in Photon + TD Weather. Low: up to 48 blocks away, Medium 72, High 104. Costs nothing away from a shore. How strongly they push swimmers is on the page Survival. | `surf` |
| Waves Sized to the Player | On, Off | On | at once | On: waves are drawn at 1 m per block, so they look right next to you, plants and boats. Off: true size for the terrain scale (at scale 8 a block is 3.75 m, so waves look about four times smaller). | `waves_player_scale` |
| Wakes in Rivers | Off, Near, Medium, Far | Near | at once | In Photon + TD Weather: where a river's current runs against a rock, a pier or a wall that comes through the water, waves stand round it, foam trails off it and eddies drift down the slack water behind it. Near: up to 28 blocks away, Medium 38, Far 56. Off: the river runs smoothly past everything. The current is weaker behind such things either way. | `river_wakes` |
| Distant Land in 1:1 Worlds | On, Off | On | at once | **Experimental.** Only in worlds of 1 block = 1 metre: beyond the loaded chunks the land is drawn from the terrain model, up to 490 km out. It needs Iris with Photon + TD Weather. Land that the model has not made yet fills in while you play, the nearest first. When you enter or leave such a world, the shader pack is loaded once more. Distant Horizons cannot hold these heights and rests in such worlds; its settings stay as they are. With Voxy installed there is no distant land there. | `far_land` |
| Distant Land Look | Like Smooth Terrain, Blocks, Smooth | Like Smooth Terrain | at once | **Experimental.** How the Distant Land in 1:1 Worlds is shaped. Like Smooth Terrain: blocks while Smooth Terrain is off, smooth while it is on. Blocks: flat tops and upright sides on the world's own grid. Beside the loaded chunks they are as large as real blocks; further out, where one would be smaller than the eye can see, they grow to 2, 4, 8 and more blocks, so that one stays a few points of the screen wide. Smooth: one rounded surface. Changing it needs no restart and does not load the shader pack again. | `far_look` |
| Rain Slants with Wind | On, Off | On | at once | Rain and snow fall at an angle with the wind, gusts included; snow slants far more than rain. Spots in the lee of walls and under roofs and eaves stay dry, and splashes follow. Works in vanilla and in a patched Photon (which then drops its own fixed tilt). Another shader pack that tilts rain itself adds its tilt on top. | `wind_slant` |
| Leaves Drift with Wind | On, Off | On | at once | Falling leaves are carried by the wind and flutter and lift in gusts; inside the canopy they feel less wind. In calm air they fall as in vanilla. | `leaf_drift` |
| Leaves in Gusts | 0% to 300% | 100% | at once | How many extra leaves strong wind tears off, more in autumn for oak, birch and dark oak in temperate climates. 0%: vanilla rate only. Never more than vanilla in calm air; follows the Particles video setting. | `leaf_release` |
| Lightning Flashes | Off to 100% | 100% | at once | How bright lightning flashes are: in the clouds, on the land and in the sky (vanilla's sky flash too). 0 % turns every flash off. Vanilla's Hide Lightning Flashes option (Accessibility) also turns them all off. Thunder is not affected. | `lightning_flash` |
| Gentle Flashes | On, Off | Off | at once | For photosensitivity: each flash is one slow pulse (no flicker) at half brightness at most, and all flashes together peak at most three times a second. | `gentle_flashes` |
| Shader Sun & Shadows | Auto, Real sun (`real`), Pack's sun (`pack`) | Auto | at once | Where the sun, the light and the shadows of a shader pack come from, with the climate sun. Real sun: the true direction in your latitude's sky. Pack's sun: the pack's own path, so that its sun and its shadows agree. Auto: Real sun for the Terrain Diffusion packs, Pack's sun for any other (such as Complementary, which draws its sun on a fixed path). Day and night follow the real sun in any case. | `shader_sun` |
| Auto-Install Packs | On, Off | On | at once | At start-up, puts the Terrain Diffusion Weather pack into the shaderpacks folder, and next to every Photon pack there a copy that draws the regional weather ("<name> + TD Weather"). The original packs are not changed. The copies are for this computer only: do not share them. | `auto_patch_photon` |

## Biome Colours

How smoothly the colours of grass, leaves and water change from one biome to the next.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Colour Blending | Off (vanilla) (`off`), Short (8 blocks) (`short`), Natural (16 blocks) (`natural`), Wide (24 blocks) (`wide`), Very wide (32 blocks) (`very_wide`) | Wide (24 blocks) | at once | How far the colours of grass, leaves and water of neighbouring biomes blend into each other, in place of the game's Biome Blend (at most 15 blocks), which can then be Off. Natural: over about 40 blocks. Wide: about 60. Very wide: about 80; colours then shift further inside the loaded area as new chunks arrive. Also with Sodium, Iris and shader packs. | `colour_blend` |
| Water Colours | Short (up to 12 blocks) (`short`), Same as land (`same`), Off (vanilla) (`off`) | Short (up to 12 blocks) | at once | How far water colours blend: Short keeps lake and sea colours from running far up rivers; Same as land blends them as far as the grass; Off keeps the game's own. | `water_blend` |
| Blend in Linear Light | On, Off | On | at once | Mixes the colours as light mixes (the middle of a green-to-ochre change stays bright and clean). Off: mixes the colour numbers, as the game does, which darkens the middle a little. | `blend_linear` |

## Grass & Leaves

Short grass on every grass block and leaves that stick out of the trees. Only drawn: nothing is placed.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Short Grass | On, Off | On | at once | Draws short blades on the top of grass blocks, made from the resource pack's own grass texture and tinted by the biome. Lower and sparser growth on podzol, mycelium, nylium and moss, and frosted blades through thin snow. Not blocks: they cannot be touched or broken. | `short_grass` |
| Density | 25% to 250% | 100% | at once | How many blades stand on a block. Costs graphics memory and frame time in proportion. | `short_grass_density` |
| Height | 40% to 200% | 100% | at once | Height of the blades. At 100% they are up to about half a block high. | `short_grass_height` |
| Shaggy Leaves | On, Off | On | at once | Draws tufts of leaves that stick out of the leaf blocks, made from the resource pack's own leaf textures, so that crowns look full instead of square. Needs leaves with holes in them (Video Settings, See-Through Leaves). | `shaggy_leaves` |
| Leaf Density | 25% to 200% | 100% | at once | How many tufts stick out of a leaf block. | `shaggy_leaves_density` |
| Snow on Roofs and Paths | On, Off | On | at once | Draws snow on stairs, slabs, paths and tilled ground, which the game lays none on, as deep as the winter has it: most on flat roofs, half of that on steep ones, none beside chimneys and lamps. Only drawn: nothing changes in the world. | `roof_snow` |
| Distance | 2 chunks to 32 chunks | 8 chunks | at once | How far short grass and shaggy leaves are drawn. They thin out from a third of this distance on, so that no edge shows. | `foliage_detail_distance` |
| Smooth Terrain | Off, Only drawn (`drawn`), Drawn and walked on (`solid`) | Off | at once | **Experimental.** Rounds natural ground into one surface, with the resource pack's own textures: soil, sand and snow flow, rock keeps its edges. Built blocks stay as they are. "Drawn and walked on" also lets everything walk, roll and fly on that surface; on a server this needs the mod there too, with the same setting. New: not tried yet with Photon and Distant Horizons. | `smooth_terrain` |
| Round Crowns | On, Off | On | at once | With smooth terrain on, draws the crowns of trees round too. Leaves are still walked on as blocks. | `smooth_leaves` |
| Ragged Borders | On, Off | On | at once | With smooth terrain on, lets grass reach over sand and sand over rock in small teeth, in place of a straight line between two blocks. Costs building time where the ground is made of many kinds of blocks. | `smooth_borders` |
| Smooth Terrain on a Server | Off, Walked on (`solid`) | Off | after a restart | **Experimental.** For dedicated servers. Walked on: animals, items, vehicles and arrows move on the rounded ground, and so do players whose game has Smooth Terrain on "Drawn and walked on". In single-player your own setting above counts. | `terrain.smooth` |

## Map & Explorer

The weather and the discovered villages on JourneyMap's map, and the terrain explorer in the browser.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Map Colours | None, Temperature, Precipitation | None | at once | Colours the JourneyMap map by temperature or by precipitation (the buttons on the left of the map do the same). | `map_fill` |
| Colour Opacity | 10% to 100% | 55% | at once | How strongly the colours cover the map. | `map_opacity` |
| Wind Arrows | On, Off | Off | at once | Arrows on the map the way the wind blows, longer where it is stronger. | `map_wind` |
| Fine Detail Near Player | On, Off | On | at once | When the map is zoomed in, show temperature, wind and rain from the fine cells around you (with micro-climates: valleys, slopes, coasts) instead of the coarse regional grid. | `map_fine_detail` |
| Cloud Cover | On, Off | Off | at once | Shows the clouds on the JourneyMap map as a satellite would see them: thick cloud white, thin cirrus faint, storm anvils brightest. Lies over the colours and under the wind arrows. | `map_clouds` |
| Cloud Shadows | On, Off | On | at once | The clouds on the map cast shadows on the land, away from the sun. | `map_cloud_shadows` |
| Discovered Places | On, Off | On | at once | Shows the villages, towns, lighthouses, monasteries and castles you have discovered on JourneyMap's maps. The same as the Villages button on the map. | `map_settlements` |
| Names on the Map | On, Off | On | at once | Shows the names of the rivers, peaks, mountain ranges, lakes, islands and seas you have been to on JourneyMap's full-screen map: the same names as in the terrain explorer. The same as the Names button on the map. | `map_names` |
| Discovery Message | On, Off | On | at once | Names a village or town above the hotbar when you come to it for the first time. | `discovery_message` |
| Port of the Terrain Explorer | 1 to 65535 | 19801 | after opening the world again | The number in the address of the web page that /td-explore opens. Change it when another program uses the same one. | `explorer.port` |

## Weather & Seasons

Regional weather, the strength of the seasons, and lightning.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Regional Weather | On, Off | On | after opening the world again | Rain, snow and storms move across the land with the wind and follow each place's climate. Off: the game's own weather, the same everywhere, and nothing for the weather display, the clouds and the map to show. | `weather.regional` |
| Strength of the Seasons | 0x to 2x | 1x | after opening the world again | How much warmer summer is than winter. 1x: as each place's climate has it. 0x: the same all year. Rain seasons and the length of the day stay as they are. | `weather.seasons.scale` |
| Reach of the Far Weather | 50 km to 600 km | 300 km | at once | How far round each player the coarse weather is sent, for distant clouds and the map. More costs the server time. | `weather.sim.radiusKm` |
| Deep Snow | On, Off | On | after opening the world again | Snow deepens through storms, settles, and melts from the valleys up in spring. Off: a thin layer where it snows. | `weather.snowpack` |
| Most Snow Layers | 1 to 8 | 8 | at once | How high Deep Snow lies on even ground: 8 layers are a full block, and hollows then hold up to twice as much. | `weather.snowpack.max_layers` |
| Lightning Strikes | Where storms flash (`scheduled`), The game's own (`vanilla`) | Where storms flash | at once | Where storms flash: bolts strike under the thunderstorms you see and hear, as often as in real ones. The game's own: bolts strike at random, as without the mod. | `weather.lightning` |
| Flashes in a Storm | 0x to 10x | 1x | at once | How often thunderstorms flash. 1x: about one flash a minute on every 50 km² of a full storm. 0x: never. | `weather.lightning.rate` |

## Sun & Climate

The sun's height and the length of the day, and the winds of a whole planet.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Sun | By climate (`climate`), The game's own (`vanilla`) | By climate | at once | By climate: the height of the sun and the length of the day follow the latitude and the season. The game's own: the same day everywhere. A world with a choice of its own (page This World) keeps that. | `weather.sun` |
| Highest Latitude of the Sun | 0° to 90° | 90° | at once | How far towards the pole the sun follows. 90°: as on Earth, with half a year of polar night at the pole. 70°: at most about 55 days of it. | `weather.sun.max_latitude` |
| Weather of the Whole Planet | On, Off | On | after opening the world again | In planet worlds, a model of the whole atmosphere makes the trade winds, monsoons and storm tracks that steer the weather. It needs 3 to 4 minutes in the background when a world is new. Off: a simpler rule steers it. | `weather.planet_gcm` |

## Land & Rivers

The shapes of rivers, coasts, hills, deserts and cold ground.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Winding Rivers | On, Off | On | after opening the world again | Wide, gentle rivers wind over their valley floors, with cut-off loops as lakes. Off: a simpler course. **Edge.** | `worldgen.river_meanders` |
| River Deltas | On, Off | On | after opening the world again | Rivers of some size build land of their own into the sea, with arms, marshes and beaches, by their sand, the waves and the tide. Off: the older deltas. **Edge.** | `worldgen.river_deltas` |
| Older River Deltas | On, Off | On | after opening the world again | Counts only with River Deltas off. On: large rivers build deltas of many arms, bars and lobes. Off: a simpler delta of two or three arms. **Edge.** | `worldgen.river_deltas_rcm` |
| Valleys Cut by Rivers | On, Off | Off | after opening the world again | Rivers cut their valleys deeper and their sides slip back, before the rivers are drawn. Ridges and peaks stay. **Edge.** | `worldgen.landscape_evolution` |
| Depth of the Cutting | 0x to 4x | 1x | after opening the world again | How deep these rivers cut. Only with Valleys Cut by Rivers. **Edge.** | `worldgen.landscape_evolution.strength` |
| Softness of the Sides | 0x to 1x | 1x | after opening the world again | How much creeping soil rounds the sides of these valleys. Only with Valleys Cut by Rivers. **Edge.** | `worldgen.landscape_evolution.hillslopes` |
| Fine Shapes of Hills | On, Off | On | in new worlds | Spurs and hollows on slopes, and cliffs over ledges (world scale 3 and up). Off: drawn gullies and noise. | `worldgen.hill_relief` |
| Scree under Cliffs | On, Off | On | in new worlds | Broken rock lies where it falls from the cliffs: fine near the wall, blocks at the foot. Off: scree on every slope of about 35 to 43 degrees. | `worldgen.talus` |
| Rock with a History | On, Off | On | in new worlds | The rock below ground is laid down in beds, folded, broken by faults and shot through with melt, one after the other as in nature; on planets where the moving plates did it. Ledges on hillsides do not follow these beds. Off: a stack of beds for each region. | `worldgen.rock_history` |
| Caves Shaped by Water | On, Off | On | in new worlds | Caves run along the beds and joints of limestone down to springs; other hard rock has clefts. Off: the game's own caves, in any rock. | `worldgen.water_caves` |
| Stones, Sticks and Shells | On, Off | On | at once, in new land | Small things on the ground: pebbles, rocks, boulders, sticks, pinecones, shells, driftwood and bones. | `worldgen.ground_decorations` |
| Dunes Grown by the Wind | On, Off | On | in new worlds | Crescent dunes and ridges that a model of blown sand has grown. Long dunes and star dunes stay drawn. Off: all dunes are drawn. | `worldgen.wind_grown_dunes` |
| Hoodoos | On, Off | Off | at once, in new land | Thin spires of rock in dry, worn country. **Edge.** | `worldgen.hoodoos` |
| True Depth near the Coast | On, Off | On | in new worlds | Down to 75 m the sea is as deep as it really is, where a block is 10 m or less. Off: all of the sea is flattened, and shallow water is far too shallow. | `worldgen.true_sea_depth` |
| Atolls | On, Off | On | in new worlds | Rings of coral with palm islets and a lagoon in warm seas, where a volcano has sunk slowly enough for the reef to keep up. Only on planets with plates. Off: banks under water. | `worldgen.reefs` |
| Coasts Shaped by Waves | On, Off | Off | after opening the world again | Waves shape sandy coasts into smooth bays, spits and points. **Edge.** | `worldgen.coastline_evolution` |
| Barrier Islands | On, Off | Off | after opening the world again | Long sand islands with lagoons and marshes behind them, on gentle sandy coasts with waves. **Edge.** | `worldgen.barrier_islands` |
| What Glaciers Left | On, Off | On | after opening the world again | Where ice lay in the last ice age: moraines, drumlins, kettle holes and boulders from far away. Off: only the valleys and fjords it carved. **Edge.** | `worldgen.glacial_deposits` |
| Patterned Ground | On, Off | On | at once, in new land | Stone circles, stripes and polygons that frost makes on cold ground. | `worldgen.patterned_ground` |
| Peat Bogs | On, Off | On | at once, in new land | Domed bogs with pools and hummocks, and bogs with strings of pools across the slope. Off: pools from noise. **Edge.** | `worldgen.peat_bogs` |
| Mountains Carved by Ice | On, Off | On | after opening the world again | Broad troughs between sharp ridges in cold mountains of planet worlds. **Edge.** | `worldgen.glacial_landforms` |
| Mountains from Moving Plates | On, Off | On | in new worlds | Mountain ranges, plateaus and the sea floor of planet worlds come from plates that move and wear down. It adds about 6 to 15 seconds when such a world is made; afterwards its map is kept with the world. Off: they are placed by the shape of the coasts. | `worldgen.planet_tectonics` |
| 1:1 Worlds | On, Off | On | after a restart | **Experimental.** Makes the game ready for worlds in which a block is a metre and the land reaches from 11,104 m under the sea to 11,983 m over it. They are chosen where a world is created. Off: such worlds cannot be created or opened, and the game's own classes stay as they are. | `worldgen.tall_worlds` |

## Trees & Plants

How trees grow, seed and fall, and burnt forests.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Speed of Growth | 0x to 100x | 1x | at once | 1x: an oak sapling is a young tree in about a game month and fully grown after some seasons. 0x: nothing grows. Up to 100x. For worlds with living trees. | `trees.growth_speed` |
| Trees Seed Themselves | On, Off | On | at once | Grown trees drop seeds that may sprout nearby where there is room and light. | `trees.seeding` |
| Whole Trees Fall | On, Off | On | at once | A cut through a trunk or branch brings down everything it carries. Off: a cut takes one piece. | `trees.felling` |
| Show Trees Falling | On, Off | On | at once | Felled trees are seen falling. Off: they turn into items at once. | `trees.falling_animation` |
| Time to Cut | 0.05x to 10x | 1x | at once | How long cutting takes; thick trunks take longer than thin ones. 1x: as made. From 0.05x to 10x. | `trees.cut_time` |
| Burnt Forests | On, Off | Off | at once, in new land | Stands of dead, charred trunks where forest fires were, in forests that burn easily. | `worldgen.forest_fires` |

## Villages & Roads

Villages, how far apart they are, the roads between them and who walks there.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Villages | On, Off | On | at once, in new land | From hamlets of 3 houses to towns of 100 buildings, where the climate, the soil and the water are good, in place of the game's own villages. **Edge.** | `worldgen.villages` |
| Distance Between Villages | 0.05x to 20x | 1x | after opening the world again | How far apart they are. 1x: in good farmland about 400 blocks at world scale 1, 1,300 at scale 4 and 2,350 at scale 8. 2x: twice as far, so a quarter as many. All villages not yet built move. **Edge.** | `worldgen.village_rarity` |
| Roads Between Villages | On, Off | On | at once, in new land | Paths and roads with bridges, milestones and signposts join the villages to their neighbours. **Edge.** | `worldgen.village_roads` |
| Castles | On, Off | Off | at once, in new land | A few larger towns run a castle on a height or by the water near by. The larger and richer the town, the larger the castle. **Edge.** | `worldgen.castles` |
| Castles Held by Pillagers | On, Off | On | at once, in new land | Far from every town, pillagers have settled in a few half ruined castles. **Edge.** | `worldgen.pillager_castles` |
| Travellers | On, Off | On | at once | Villagers on foot and on horses and a few traders walk the roads near you: at most 3 near each player, 24 in all. | `worldgen.travellers` |

## Survival

Body temperature, warm and cold rooms, and what wind and water do to you.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Body Temperature | On, Off | On | at once | You get cold and hot: air, wind, sun, rain, water, fires and your clothes decide. | `body.enabled` |
| What Cold and Heat Do | All (`on`), Only on the screen (`visual`), Nothing (`off`) | All | at once | All: slower moving, hitting and digging, hunger, slower healing and, at worst, damage. Only on the screen: frost, dark edges and words. Nothing: only the meter. | `body.effects` |
| Strength of the Effects | 0x to 2x | 1x | at once | How much slower, hungrier and weaker cold and heat make you. 1x: as made. | `body.effects_strength` |
| Damage from Cold and Heat | On, Off | On | at once | Damage when your body falls below 30 °C or rises above 41 °C. Never in Peaceful. | `body.damage` |
| No Sleep When Too Cold or Hot | On, Off | On | at once | You cannot sleep with severe hypothermia or heat stroke, and wake when it gets critical. | `body.sleep_block` |
| Speed of Cooling and Warming | 1x to 72x | 6x | at once | How fast your body follows the weather. 6x: without clothes in a blizzard of -20 °C, about 4 minutes until it is dangerous. | `body.time_scale` |
| Clothes under the Armour | 0 clo to 1.5 clo | 0.5 clo | at once | How warm the clothes are that you always wear. 0.5 clo: shirt and trousers. 1 clo: a suit. | `body.base_clo` |
| Reach of Fires | 2 blocks to 16 blocks | 8 blocks | at once | How far away fires, lava and furnaces still warm you. | `body.radius` |
| Air in the Nether | -100 °C to 200 °C | 38 °C | at once | How warm the air of the Nether is for your body. | `body.nether_air_c` |
| Air in the End | -100 °C to 200 °C | 5 °C | at once | How warm the air of the End is for your body. | `body.end_air_c` |
| Air in Other Dimensions | -100 °C to 200 °C | 20 °C | at once | How warm the air is for your body in dimensions of other mods. | `body.other_air_c` |
| Rooms Have Their Own Temperature | On, Off | On | at once | A closed room is warmed by fires, people, animals and the sun through glass, and loses warmth through its walls and gaps. Off: indoors is as cold as outdoors. | `indoor.enabled` |
| Players and Animals Warm a Room | On, Off | On | at once | Each of them gives off a little warmth. | `indoor.entities` |
| Ice and Snow Melt in Warm Rooms | On, Off | On | at once | Ice and snow melt, and cauldrons and wet sponges dry out, as they cool a room. Off: they cool it for ever. | `indoor.melting` |
| Blue Ice Melts Too | On, Off | On | at once | Very slowly: about 80 times as long as ice. Off: never. | `indoor.blue_ice_melts` |
| Time Until Things Melt | 0.01x to 100x | 1x | at once | How long ice, snow and wet blocks last in a warm room. 1x: as made. From 0.01x to 100x. | `indoor.melt_scale` |
| Largest Room | 256 blocks to 8192 blocks | 2048 blocks | at once | How many blocks of air a room may have; a bigger space counts as outdoors. 256 to 8,192. | `indoor.max_room_blocks` |
| Wind Pushes You | On, Off | On | at once | Strong wind slows you when you walk into it, and storms push you and your boat. | `wind_hazards.movement` |
| Strength of the Push | 0x to 2x | 1x | at once | How strongly wind pushes everything. 1x: as made. | `wind_hazards.movement_strength` |
| Wind Pushes Animals and Boats | On, Off | On | at once | Mobs and empty boats near players drift in storms, small animals more than large ones. | `wind_hazards.mobs` |
| Wind Blows Items About | On, Off | Off | at once | Items on the ground blow away in strong gales. | `wind_hazards.items` |
| Wind on Elytra Flights | On, Off | On | at once | Wind from the side carries you off course while you glide. | `wind_hazards.elytra` |
| Strength of River Currents | 0x to 2x | 1x | at once | How strongly rivers carry swimmers, boats, items and mobs. 1x: as fast as the water runs. 0x: not at all. | `water.current_strength` |
| Strength of the Surf | 0x to 2x | 1x | at once | How strongly breaking waves push you ashore and pull you back out. 0x: not at all. Only where your game draws the breakers. | `water.surf_push` |

## Speed & Models

What the terrain models run on, and the search for the place where you start.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Terrain Models Run On | Graphics card (`gpu`), Automatic (`auto`), Processor (`cpu`) | Graphics card | after a restart | Graphics card: fastest. Automatic: the graphics card if it works, else the processor. The CPU edition of the mod always chooses by itself. | `inference.device` |
| Save Graphics Memory | On, Off | Off | after a restart | Keeps only one terrain model on the graphics card at a time: at most 1.5 to 2 GB of its memory, but slower. On Windows a model may then fail to come back ("no GPU provider available"); leave it off with 4 GB or more. | `inference.offload_models` |
| Start of the Search | 2 to 4096 | 16 | in new worlds | The search for land to start on begins with a square of this many cells round the middle of the world. A cell is 7.7 km wide. | `spawn_search.initial_size` |
| End of the Search | 2 to 4096 | 128 | in new worlds | The search widens up to a square of this many cells, then gives up and starts you in the middle. Wider can take much longer. | `spawn_search.max_size` |

## This World

What belongs to the open world alone and is saved with it.

| Setting | Values | Default | Takes effect | What it does |
|---|---|---|---|---|
| Month | January, February, March, April, May, June, July, August, September, October, November, December |  | at once | The month it is now. Choosing another one makes today its first day, in the same year; the seasons follow. The time of day stays. |
| Farming | Off, Gentle, Realistic | Gentle | at once | How much soil and climate change the growth of crops. Off: as in the game itself. Gentle: up to about half faster or slower. Realistic: soil, season, warmth and water decide, and hard frost sets crops back. |
| Sun of This World | As in the settings, By climate, The game's own | As in the settings | at once | A choice for this world alone. As in the settings: what the page Sun & Climate says. |
| Body Temperature | On, Off | On | at once | You get cold and hot in this world. The game rule body_temperature. The page Survival can switch it off for all worlds. |
| Wind Hazards | On, Off | On | at once | Strong wind slows and pushes you in this world. The game rule wind_hazards. The page Survival can switch it off for all worlds. |
| Dead Wood | None, A little, Dead stands too | A little | at once, in new land | How many dead trees and fallen stems the forests have. Dead stands too: also whole stands killed by moths and storms. |
| Structures | Realistic, All | Realistic | after opening the world again | Which of the game's own structures are built. Realistic: only those that could stand in the real world, such as mines, wrecks and outposts. All: also pyramids, mansions and ruined portals. |
| Villages in the Explorer | All, Only discovered | All | at once | Which villages and roads the terrain explorer shows. Only discovered: each player sees those they have been to. The command: /td-village maps. |
| World Scale | 1 to 30 | 2 | when the world is created | How large the land is drawn. 1: a block is 30 m wide. 2: 15 m. 8: 3.75 m. 30: 1 m, the true size. |
| Continents | Archipelago, Default, Continental, Supercontinent, Earth | Default | when the world is created | How large the continents are. |
| Planet | Yes, No | No | when the world is created | A whole round planet: walk far enough east and you come back from the west. No: land without end. |
| Rivers and Lakes | On, Off | On | when the world is created | Whether the world has rivers and lakes. |
| Fine Shapes of Hills | On, Off | On | when the world is created | Whether the hills of this world have spurs, hollows and rock ledges (Land & Rivers). |
| Scree under Cliffs | On, Off | On | when the world is created | Whether broken rock lies where it falls from the cliffs of this world (Land & Rivers). |
| Caves Shaped by Water | On, Off | On | when the world is created | Whether the caves of this world are those that water has dissolved in limestone (Land & Rivers). |
| Shapes of Cliffs and Flat Ground | Measured, As before | Measured | when the world is created | How the scree, rims and rock faces of cliffs and the hollows of moraine and karst are made. Measured: as counted on real cliffs and plains (preview 39 and later). As before: a world made earlier keeps the shapes it has, also in land it makes later. |
| Rock | With a history, By region | With a history | when the world is created | How the rock below ground is made. With a history: beds, folds, faults and melt one after the other. By region: a stack of beds for each region, as in worlds made earlier, which keep it (Land & Rivers). |
| Dunes Grown by the Wind | On, Off | On | when the world is created | Whether a model of blown sand has grown the crescent dunes and ridges of this world (Land & Rivers). |
| Biome Borders | Natural, Classic | Natural | when the world is created | How the biomes meet. Natural: they reach into each other. Classic: sharp borders. |
| Hot Springs | As on Earth, More, None | As on Earth | when the world is created | How many hot springs this world has. As on Earth: few and far between. More: three times as many. |
| Plants | Living trees, By climate, Classic | Living trees | when the world is created | How plants and trees are chosen. Living trees: they also grow, and fall when cut. |
| Biomes Switched Off |  | None | when the world is created | Special biomes left out of this world. |

## Advanced

Options for testing and unfinished parts. Leave them alone unless you know what they do.

| Setting | Values | Default | Takes effect | What it does | Key in the file |
|---|---|---|---|---|---|
| Metres per Block for Shader Packs | 0.5 m to 60 m | 5 m |  | The size of a block in the world the shader packs were last made for. The mod sets it when you enter a world. | `pack_scale` |
| Sea Level for Shader Packs | -2032 to 2031 | 63 |  | The height of the sea in the world the shader packs were last made for. The mod sets it when you enter a world. | `pack_sea_level` |
| Check the Terrain Models | On, Off | On | after a restart | **Careful.** Compares the model files with the ones the mod was made for. Off: your own models are taken without a check. A damaged or foreign file can then crash the game or make broken land, and it runs unchecked: only use files you trust. | `validate_model` |
| Size of a Land Piece | 16 blocks (`16`), 32 blocks (`32`), 64 blocks (`64`), 128 blocks (`128`), 256 blocks (`256`), 512 blocks (`512`), 1024 blocks (`1024`), 2048 blocks (`2048`), 4096 blocks (`4096`), 8192 blocks (`8192`), 16384 blocks (`16384`) | 256 blocks | after a restart | **Careful.** The land is worked out in squares of this many blocks. Larger: more land per second, but longer waits and more memory. Smaller: the opposite. Very large ones can use up all memory. | `tile_size` |
| Fine Shapes from the Models | Off, On, On, gullies from rules (`gullies`) | Off | after opening the world again | **Experimental.** The terrain models draw the smallest shapes of the land too, in place of rules (world scale 4 and up). Making land takes many times as long. **Edge.** | `worldgen.experimental_model_detail` |
| Old River Test (Version 5) - leave off | On, Off | Off | after a restart | **Experimental.** Small streams go round hills instead of cutting through them. Only worlds created while this is on get them, and they keep them. Restart the game before creating one. | `worldgen.experimental_rivers_v5` |
| Clouds and Rain by Physics | On, Off | Off | after opening the world again | **Experimental.** Works out clouds, rain and snow from the state of the air. For now it rains 2 to 6 times too much in most climates. | `weather.stage.4` |
| Rain on Mountains by Physics | On, Off | Off | after opening the world again | **Experimental.** More rain on the windward side and less in the lee, worked out from the flow over the mountains. Needs Clouds and Rain by Physics. | `weather.stage.5` |
| Storms by Physics | On, Off | Off | after opening the world again | **Experimental.** Showers and thunderstorms from warm, moist air that rises. Needs Clouds and Rain by Physics. | `weather.stage.6` |
| Weather of Small Places | Off, On (`diagnostic`) | Off | at once | **Experimental.** Cold air in hollows, warm belts on slopes, breezes in valleys and by lakes, for testing. | `weather.micro` |
| Weather Engine | The usual one (`legacy`), New (`physical`) | The usual one | after opening the world again | **Experimental.** New: an engine that is not finished. Nothing takes the place of the usual one yet: rain and clouds may be missing with it. | `weather.physics` |
| Air Near the Ground | On, Off | On | at once | Works out the lowest layer of the air: cold clear nights, fog and the height of the clouds. Off: an older, simpler rule. | `weather.stage.1` |
| Winds in Layers | On, Off | On | after opening the world again | Middle and high clouds drift with their own winds. Off: they drift 1.3 and 1.7 times as fast as the low clouds. | `weather.stage.3` |
| Log the Time the Weather Takes | On, Off | Off | at once | Writes into the log how long the parts of the weather take. | `weather.debug.perf` |
| Weather Fitted to the Climate | Offline, Off | Offline |  | Meant for a later weather engine. *Nothing reads it in this version.* | `weather.calibration` |
| Fine Weather Grid | Off | Off |  | Meant for a later weather engine. *Nothing reads it in this version.* | `weather.fine` |

