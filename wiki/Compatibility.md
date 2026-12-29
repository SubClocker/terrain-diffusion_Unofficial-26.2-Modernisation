# Compatibility

What Terrain Diffusion (unofficial 26.2 modernisation) needs, which other mods it works with, and which mods you can leave out because the feature is already built in.

**Contents**
- [Required](#required)
- [Optional mods it integrates with](#optional-mods-it-integrates-with)
- [Built in: no extra mods needed](#built-in-no-extra-mods-needed)
- [Mod-by-mod notes](#mod-by-mod-notes)
- [Servers and multiplayer](#servers-and-multiplayer)
- [Worlds and versions](#worlds-and-versions)

---

## Required

| | Version |
|---|---|
| **Minecraft** | **26.2** (Java Edition) only |
| **Fabric Loader** | 0.19.3 or newer |
| **Fabric API** | 0.152.2+26.2 or newer for 26.2, **required** |
| **Java** | **25** or newer (Minecraft 26.x requires it) |
| RAM | about 2.8 GB for the models, on top of Minecraft's memory allocation and outside it (measured with the models on the CPU). Only with `inference.offload_models=true`, about 1.1 GB inside the allocation |
| Minecraft's memory allocation | 4 GB is comfortable, 2 GB is tight. Besides Minecraft itself the mod keeps its land in there: about 850 MB after ten minutes of flight and two places on the Explorer's map (one test run without the game: an Earth-sized planet at scale 8, a view of 16 chunks, stand-ins for the terrain models) |
| VRAM | about 1.5 to 2.5 GB on GPU builds (see `inference.offload_models` on [[All Settings]]) |
| Disk / network | the models (about 2.3 GB) are downloaded on the first launch, so start the game online at least once |

The builds of the official mod (for Minecraft 1.21.x) do not run on 26.2, and this fork does not run on 1.21.x.

## Optional mods it integrates with

None of these are needed; each adds something when it is installed. The mod is compiled against the APIs of Iris, Distant Horizons and JourneyMap only (Voxy and Sound Physics Remastered, which have no API, are reached by reflection), and **bundles none of these mods**. Every integration is loaded only when its mod is present, so leaving a mod out changes nothing else.

| Mod | Tested version (26.2) | What it adds | More |
|---|---|---|---|
| [Mod Menu](https://modrinth.com/mod/modmenu) | any for 26.2 | A **Configure** button that opens the Terrain Diffusion settings. Without it the settings are still reachable with a key bind. | [[HUD Settings and Maps]] |
| [Iris](https://modrinth.com/mod/iris) + [Sodium](https://modrinth.com/mod/sodium) | Iris 1.11.4, **Sodium 0.9.2** | The regional weather drawn by shader packs: clouds, storms, rain shafts, cloud shadows, swaying plants; the mod's own standalone shader pack | [[Shaders and Photon]] |
| [Photon](https://modrinth.com/shader/photon-shader) shader pack | v1.4 | The mod writes a patched copy that draws the weather, its clouds, and wet ground and puddles that dry after the rain | [[Shaders and Photon]] |
| [Distant Horizons](https://modrinth.com/mod/distanthorizons) | 3.4 | Clouds and weather reach as far as Distant Horizons draws, with cloud shadows on its terrain | [Shaders and Photon: Distant Horizons](Shaders-and-Photon#distant-horizons) |
| [Voxy](https://modrinth.com/mod/voxy) (needs Sodium) | 0.2.19-beta | The same as Distant Horizons: the weather reaches as far as Voxy draws, with cloud shadows, storm darkening and haze on its terrain | [Shaders and Photon: Voxy](Shaders-and-Photon#voxy) |
| [JourneyMap](https://modrinth.com/mod/journeymap) | 6.0.11 | Temperature, rain/snow and wind layers on the full-screen map | [[HUD Settings and Maps]] |
| [Sound Physics Remastered](https://modrinth.com/mod/sound-physics-remastered) | 1.5.5 | Walls muffle the mod's sounds, rooms and caves echo, and what is hidden is heard from the way round the corner | [below](#sound-physics-remastered) |
| Ambient sound mods (e.g. AmbientSounds, Atmosfera) | any | No code link: every biome carries the shared `c:` convention tags, so these mods pick fitting sounds | [below](#ambient-sound-mods-ambientsounds-atmosfera) |

**Iris and Distant Horizons together, any shader pack.** Iris 1.11.4 lets faces be seen from behind while Distant Horizons draws
its water, with a call the game keeps no record of, and with a pack in use Distant Horizons 3.4 cannot switch it back. A block
of water has two tops in one plane, one of them to be seen from below. With both of them drawn, clear water
looks thicker and fine stripes flicker in it. While a shader pack is in
use, the mod puts the switch back each time Distant Horizons has drawn its water.
Found by reading the code of both mods, after stripes in our own test pictures of December 2026; not reported to either yet.

## Built in: no extra mods needed

Many things that usually take a separate mod each come with this fork:

| Usually a separate mod | Built in here | Page |
|---|---|---|
| Steep surfaces / rocky slopes | Scree and bare rock on steep slopes, with thresholds per biome group and the biome's own rock; moss on forest cliffs; no trees on bare rock | [[Terrain and Scales]] |
| Biome overhaul | 162 climate-driven biomes (60 biomes, 21 transitions, 81 real-world regional variants) with 16 new tree species, matching structures and mobs | [[Biome Catalogue]] |
| Realistic rivers and lakes | A drainage network from springs to deltas and estuaries, meanders, braids, gravel bars, dressed beds, lakes filled to their rim | [[Rivers and Lakes]] |
| Flowing water currents | River current that carries swimmers, boats, items and mobs downstream | [[Rivers and Lakes]] |
| Breaking waves, surf | Waves that refract, stand up and break on beaches and rocks, with a push on swimmers | [[Waves and Surf]] |
| Geology and realistic ores | Rock strata by geological province, plutons, veins and kimberlite pipes; ores in their real host rocks | [[Geology]] |
| Cave and lava fixes | Caves and lava stay underground (except karst, lava tubes and geothermal fields); springs no longer pour out of cliffs | [[Terrain and Scales]] |
| Dynamic / regional weather | Local rain, snow and storms that move with the wind across a 300 km simulation; rain shadows; a moving snow line | [[Weather and Climate]] |
| Local wind | Wind sheltered by hills, walls and trees, channelled by valleys, stronger on summits, with gusts | [[Weather and Climate]] |
| Weather and temperature HUD | Thermometer, humidity, wind direction, speed and gusts, in your choice of units | [[HUD Settings and Maps]] |
| Calendar | A 365-day calendar HUD | [[HUD Settings and Maps]] |
| Ambient wind sounds | Synthesized wind, gusts, rustling leaves, grass, sand and snow, muffled under cover | [[Weather and Climate]] |
| Shader weather | Photon's sky drawing the local weather and its clouds (patched automatically) | [[Shaders and Photon]] |
| Map weather overlay | Temperature, rain/snow and wind layers on the JourneyMap map | [[HUD Settings and Maps]] |
| Denser, natural forests | Tree density recalibrated per biome (closed forests have 80-93 % canopy) | [[Trees and Vegetation]] |
| Ground clutter / decoration | Pebbles, rocks, boulders, sticks, pinecones, shells, driftwood and bones on the ground and on river beds (new chunks only) | [[Ground Decorations]] |
| Short grass on blocks, fuller leaves | Blades on every grass block and tufts sticking out of leaves, from the resource pack's own textures, swaying with the wind in the shader packs | [[Grass and Leaves]] |
| Smooth terrain | Natural ground drawn and walked on as one rounded surface; built blocks stay cubes; no block is changed | [[Smooth Terrain]] |

If you already use a mod for one of these, expect the two to overlap or disagree (two weather HUDs, two weather systems, two sets of wind sounds). The mod's own versions can each be switched off: the weather display, calendar and wind sounds in the settings screen, regional weather with `weather.regional=false` in `config/terrain-diffusion-mc.properties`, short grass, shaggy leaves and smooth terrain in the settings screen (**Grass and Leaves**), ground decorations with `worldgen.ground_decorations=false`, and rivers and the azonal biomes when creating the world.

## Mod-by-mod notes

### Lithium

- Smooth terrain needs two parts of the game that Lithium replaces, so its options `mixin.entity.collisions.movement` and `mixin.entity.collisions.intersection` are switched off; the log says so once. Everything else of Lithium stays on.

### Iris and Sodium

- Use **Sodium 0.9.2** with Iris 1.11.4: the Sodium 0.9.4 beta refuses to load alongside that Iris.
- The short grass and shaggy leaves (see [[Grass and Leaves]]) go through Fabric's renderer interface, which Sodium implements. Two small hooks in Sodium's section builder hand it their corner shading and, for Iris, the block number of short grass; if a later Sodium changes that code the grass stays, with slightly different shading and without wind in shader packs.
- The mod's Iris hooks (extra uniforms and textures for shader programs) are applied only when Iris is installed. A shader pack that does not declare the weather's uniforms gets none of the weather.
- With the climate sun every pack's sun uniforms (`sunPosition`, `sunAngle`, `shadowAngle`, the shadow camera, `worldTime` and so on) describe the local sun; packs that draw their own sun path from `sunAngle` (Complementary) keep that path but rise, set and move at an even pace with the real sun (see [Shader packs](Weather-and-Climate#shader-packs-iris)).
- With Iris installed, the mod writes `Terrain Diffusion Weather (standalone).zip` (and patched Photon copies) into `shaderpacks` at start-up. Switch off **Auto-Install Packs** in the settings if you do not want that.

### Photon

- Only **Photon v1.4** has been tested. The patcher looks for each spot it changes and applies a change only if it finds it exactly; `shaders/td_weather_patch.txt` in the copy lists what was applied. If even the first step does not fit, the pack is reported as unsupported and no copy is made.
- Any pack in `shaderpacks` whose name contains "photon" (a `.zip` or a folder) is a candidate; your original is never changed.
- **Do not share the patched copies**: Photon's licence does not allow passing changed copies on. The mod ships none of Photon's code.
- Other shader packs keep their own weather. Pack authors can add the weather themselves (see [Shaders and Photon: For shader pack authors](Shaders-and-Photon#for-shader-pack-authors)).

### Distant Horizons

- The mod reads Distant Horizons' render distance (and whether it draws at all) to request weather that far, so clouds, storms and rain shafts reach the edge of Distant Horizons' terrain, with cloud shadows on it.
- Its far terrain carries the snow of the day it was made or last loaded: far slopes catch up with the season when you come near.
- This needs a shader pack that draws the weather (the standalone pack or patched Photon). Without Iris, Distant Horizons works as usual.

### Voxy

- Voxy 0.2.19-beta (the latest for 26.2) is supported the way Distant Horizons is. Voxy has no public API, so the mod reads its config (`me.cortex.voxy.client.config.VoxyConfig`: `sectionRenderDistance`, `isRenderingEnabled()`) by reflection; if a later Voxy renames these, the weather simply reaches the vanilla (or Distant Horizons) distance instead, and nothing breaks.
- Voxy's render distance is `sectionRenderDistance` × 512 blocks (its default of 16 is 8192 blocks). The weather grid is requested out to the farthest of Voxy, Distant Horizons and the view distance.
- With a shader pack, Voxy's terrain is drawn by the pack only if the pack carries a `voxy.json` (without one Voxy falls back to its own pipeline, which the pack's light, clouds and fog do not reach): the standalone pack has one (from this version) and so does Photon v1.4 (and its patched copy). See [Shaders and Photon: Voxy](Shaders-and-Photon#voxy).
- **Tall worlds:** Voxy keeps its LODs in 32-block sections with an 8-bit section y, so it stores y −4096 to 4095, and it draws every 512-block layer between the dimension's lowest and highest y. The tallest preset (scale 8: y −784 to 2032) fits with room to spare; nothing to configure.
- Voxy only shows terrain the client has loaded (or imported): flying out to see far land once fills it in, and later visits draw it from Voxy's own store. Distant Horizons, by contrast, generates distant chunks itself, through the full world generator.
- Both installed: they would draw over each other; use one. The standalone pack takes the nearer of the two at each pixel; Photon then takes Voxy's.

### JourneyMap

- Loaded through JourneyMap's own plugin entry point, so nothing of it runs without JourneyMap.
- Adds three buttons and a legend/readout panel to the **full-screen** map only (not the minimap), in the overworld.
- On a planet world with the climate sun, JourneyMap's **Game Time** info slot (minimap) shows the local solar time where you stand, and its Daytime/Sunset/Night/Sunrise label follows the local sun; its day counter follows the local date. Elsewhere it is unchanged.
- Needs the mod on the server, like all the weather.

### Mod Menu

- Only the **Configure** button. The mod is listed in Mod Menu as **terrain-diffusion-mc**.

### Ambient sound mods (AmbientSounds, Atmosfera)

There is no code link. Sound mods that know nothing about these biomes work out what a biome is from its tags, so every biome also carries the convention `c:` tags that Fabric and NeoForge mods share:

- climate: `c:is_hot`, `c:is_temperate`, `c:is_cold`, `c:is_wet`, `c:is_dry`, `c:is_snowy` (each also with an `/overworld` form where one exists);
- vegetation: `c:is_dense_vegetation`, `c:is_sparse_vegetation`;
- tree types: `c:is_coniferous_tree`, `c:is_deciduous_tree`, `c:is_jungle_tree`, `c:is_savanna_tree`;
- land cover: `c:is_forest`, `c:is_taiga`, `c:is_jungle`, `c:is_savanna`, `c:is_desert`, `c:is_badlands`, `c:is_plains`, `c:is_snowy_plains`, `c:is_swamp`;
- coasts and seas: `c:is_beach`, `c:is_stony_shores`, `c:is_ocean`, `c:is_shallow_ocean`, `c:is_aquatic`, `c:is_aquatic_icy`;
- relief: `c:is_mountain` (with `/peak` and `/slope`), `c:is_hill`, `c:is_plateau`;
- character: `c:is_icy`, `c:is_old_growth`, `c:is_birch_forest`, `c:is_floral`, `c:is_sandy`, `c:is_wasteland`, `c:is_dead`, `c:is_lush`.

**AmbientSounds** picks a sound set by matching words against the biome id (for example "desert", "swamp", "bog", "marsh", "beach", "glacier", "steppe") and against tag ids; its tag entries (`#is_jungle`, `#is_taiga`, `#is_savanna`, `#is_badlands`, `#is_beach`, `#is_ocean`, `#is_mountain`, `#is_hill`) also match the `c:` tags. Through those, most biomes reach a fitting set:

| Biomes | AmbientSounds set |
|---|---|
| Conifer forests | taiga |
| Tropical forests | jungle |
| Savannas, prairies, chaparral | savanna |
| Badlands, canyons, steppes, stony desert | mesa |
| Swamps, marshes, bogs | swamp |
| Coasts, the sea, mountains | beach, ocean, highland |
| Ice | cold winds |

Biomes with no match fall back to AmbientSounds' generic forest and grass sounds, which it plays wherever trees or grass are near. AmbientSounds only plays jungle sounds where the biome's temperature is 0.5 or higher, so the cool temperate rainforests sit just below that and get taiga sounds instead.

The mod's own **wind sounds** play in the vanilla **Weather** category and can be switched off or turned down in the settings, if your sound mod has its own wind. Its positional **Sounds around you** (leaves, grass, sand, rivers, lakes, surf) overlap AmbientSounds' forests, rivers and sea: when AmbientSounds is installed the setting *With AmbientSounds* (Auto) lowers them (Reduced); Minimal turns them down further (and the distant surf and wind direction off) but keeps wind-blown sand and the whistle at full; Full plays everything.

### Sound Physics Remastered

- With it installed, every sound of this mod that has a place goes through it: leaves, grass, reeds, sand and snow, rivers, falls and lapping banks, surf, the whistle at walls and bars, and thunder. The wind from its direction and the distant surf get a place too: 24 blocks out in their direction, over the ground, so that a house or the rock of a cave is between.
- What stays with this mod is the wind in your own ears: it has no place, and Sound Physics leaves out such sounds. It is muffled under cover as it is without it. With **Sounds around you** switched off no sound but thunder has a place.
- Sound Physics works a sound out once, as it starts. The mod's own sounds are worked out again once or twice a second while they play, one per tick at most, because you walk and doors open; the muffling then changes over about a third of a second, not at once. If you have switched on its own *update moving sounds*, it does this itself.
- Where Sound Physics works on a sound, this mod's own muffling of it is off, so nothing is muffled twice.
- Sound Physics counts a block of leaves as a quarter of a stone wall, and a trunk as a whole one. For the mod's own sounds the leaves and living trunks on the way to you are left out: a stream behind a wood is not heard as if behind a wall.
- A river, a wood, the surf or the wind is no single point. Where walls hide its middle, it is heard from the part of it that is hidden least: indoors the stream comes in by the open door, hardly softer than outside; shut the door and its high sounds are gone.
- Thunder from further off than its `max_sound_processing_distance` is still worked out, since it is placed 24 blocks from you towards the storm.
- It is reached by reflection, version 1.5.5 for 26.2 was tested, and its settings file is not touched. If a later version changes the parts used, the sounds play as without it and the log says so. The switch is **With Sound Physics** on the sounds page of the settings.
- For resource packs: the mod's placed sounds are now named `nature.*` in `sounds.json` (before: `ambient.*`, names that Sound Physics leaves out by default). The sound files keep their names.

### C2ME

A crash at chunk edges first seen under C2ME was fixed: features no longer read the biomes of neighbouring chunks, which chunk systems such as C2ME may not have ready. Compatibility with C2ME is otherwise **untested**.

### The game's own structures

The world option **Structures** decides which of the game's own structures the overworld gets.

| | Realistic (default) | All |
|---|---|---|
| Mineshafts, shipwrecks, buried treasure, trail ruins, pillager outposts | yes | yes |
| Strongholds (the only way to the End) | yes | yes |
| Igloos | the snow house only | half of them with the hidden laboratory below |
| Ocean ruins | in shallow water only (30 m, at least 10 blocks), where real towns have sunk | everywhere |
| Desert pyramids, jungle temples, witch huts, woodland mansions, ocean monuments, ancient cities, trial chambers, ruined portals | no | yes |
| Monster rooms (small rooms with a spawner in caves) | no | yes |

- A few items come only from what "Realistic" leaves out: sponges, echo shards and swift sneak, heavy cores (the mace), and most armour trims.
- Structures of other mods and data packs are never touched, and neither are the Nether and the End.
- Villages are always the mod's own.
- A cartographer's map and a dolphin lead to a structure on land that is already made or whose terrain is known, which is what lies within about a kilometre of where you have just been. With nothing there the cartographer has no such map to sell. The treasure map in a wreck's chest goes farther if it has to, and the game stands still while it searches.
- A world made before this option follows "Realistic" in the chunks it has not made yet.

### Mods that assume sea level 63

At world **scales 7 and 8** (experimental) the sea level is lowered (-320 and -656). Many vanilla systems and other mods assume sea level 63, so expect odd cases with structures, mob spawning heights and such mods. Scales 1 to 6 keep sea level 63. See [[Terrain and Scales]].

### Serene Seasons, Fabric Seasons and other crop-season mods

With **Serene Seasons** (`sereneseasons`) or **Fabric Seasons** (`seasons`) installed, Terrain Diffusion leaves crop growth by season and climate to them and applies only its soil quality (and no apple changes); this is logged at server start. See [[Farming and Soil]].

### Other weather mods

Under regional weather the vanilla world-wide weather cycle is switched off in Terrain Diffusion overworlds: the world-wide rain and thunder levels stay 0 unless a `/weather` command is in force, and the game's "is it raining here" checks ask the weather at each place. A mod that reads or drives the vanilla world-wide weather will see that. Set `weather.regional=false` for vanilla's weather. See [[Weather and Climate]].

## Servers and multiplayer

- **The server must run the mod.** It works out the weather and sends each player their local weather and, on request, the weather grids for shader packs and maps.
- On a server **without** the mod you get vanilla weather; the weather display stays hidden and shader packs draw their own weather. The calendar still shows.
- Whether players **without** the mod can join a server that runs it has not been tested.
- Client settings (display, sounds, clouds, map) are per player and stored on each player's computer; the main configuration file is the server's.

## Worlds and versions

- Worlds from the 1.21.x mod cannot be opened on 26.2.
- Worlds record the terrain version they were created with, so terrain shape and rivers stay the same after updates; biomes, rock, ores, trees and decorations are not versioned and can change at the edge between old and new chunks. See [[Terrain and Scales]].
- The regional weather and all client features apply to every Terrain Diffusion world, old or new; the weather is not saved and starts again from the large-scale pattern after a restart.
