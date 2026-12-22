# Terrain Diffusion for Minecraft 26.2 (Fabric), unofficial modernisation fork

> **This is an unofficial fork.** It is not the official Terrain Diffusion mod and is not supported by its author.
> The official mod, its releases and its issue tracker are at
> [xandergos/terrain-diffusion-mc](https://github.com/xandergos/terrain-diffusion-mc)
> ([Modrinth](https://modrinth.com/mod/terrain-diffusion)); the builds there are for Minecraft 1.21.x and do not run on 26.2.
> Please do not report problems with this fork to the upstream project.

**The research behind Terrain Diffusion has been accepted to SIGGRAPH 2026, the world's premier graphics conference: it
was peer reviewed and recognised as a significant contribution to the field.**

Terrain Diffusion generates whole Minecraft worlds (continents, mountain ranges, coasts, climate) with
a diffusion model, [Terrain Diffusion](https://github.com/xandergos/terrain-diffusion), running on your GPU or CPU.

This fork builds on [GGY6061's Minecraft 26.2 port](https://github.com/GGY6061/terrain-diffusion_Unofficial-26.2-Modernisation)
of the mod (Fabric, Mojang names, Java 25) and **adds a large set of new features** on top: 162 climate-driven biomes,
geology and ores, a river and lake network, regional weather with wind, a weather display, calendar and wind sounds,
weather drawn by shader packs, JourneyMap weather layers, world scales 7 and 8, and many generation fixes.

All the code added on top of the 26.2 port was written by an AI coding assistant (Claude Code). See
[AI-assisted development](#ai-assisted-development). The fork was inspired by the **Still Life** mod and, to some
extent, by **FT's Geology** mod (see [Credits](#credits-and-licence)).

## Showcase

<table>
<tr>
<td><img src="docs/screenshots/savanna-woodland.webp" alt="Savanna woodland with flat-topped trees under drifting cumulus"></td>
<td><img src="docs/screenshots/rainforest-river.webp" alt="A river winding through tall tropical rainforest"></td>
</tr>
<tr>
<td><img src="docs/screenshots/flowering-scrub.webp" alt="Flowering shrubland with baobabs on the horizon"></td>
<td><img src="docs/screenshots/baobab-savanna.webp" alt="Baobabs rising above dense thorn scrub"></td>
</tr>
<tr>
<td><img src="docs/screenshots/forest-valley.webp" alt="A forested valley with streams and a pale limestone plateau"></td>
<td><img src="docs/screenshots/mountain-valley.webp" alt="A mountain valley with layered red and white rock"></td>
</tr>
<tr>
<td><img src="docs/screenshots/baobab-river.webp" alt="A broad river through baobab woodland, with a homestead on the bank under towering cumulus"></td>
<td><img src="docs/screenshots/river-rain-shaft.webp" alt="A rain shaft falling from a storm over a wide forested river and its islands"></td>
</tr>
</table>

*In-game screenshots of this fork, with Iris and the patched Photon shader pack.*

**Real-time, local weather in Photon.** The mod patches Photon so that its sky draws the mod's own regional weather
simulation instead of Photon's generic clouds: individual, non-repeating cloud formations (fair-weather cumulus,
stratus and stratocumulus decks, cirrus, storm towers and anvils) placed where the simulation has them, moving with
its wind as weather systems and rain bands pass over, with shadows on the ground and rain only where it falls. See
[Weather in shader packs](#weather-in-shader-packs-iris-photon-distant-horizons-fork-client-experimental-look).

**Weather on the JourneyMap map.** With JourneyMap installed, the full-screen map shows the simulated weather around
you as layers (temperature, rain and snow, cloud cover, wind arrows), so you can see fronts and rain bands coming before they
arrive. See [JourneyMap weather layers](#journeymap-weather-layers-fork-client).

### Built in, no extra mods needed

Many things that usually take a separate mod each come with this fork:

| Usually a separate mod | Built in here |
|---|---|
| Steep surfaces / rocky slopes | Scree and bare rock on steep slopes, with thresholds per biome group and the biome's own rock; moss on forest cliffs; no trees on bare rock |
| Biome overhaul | 162 climate-driven biomes (60 biomes, 21 transitions, 81 real-world regional variants) with 16 new tree species, matching structures and mobs |
| Structure control | Only structures that could stand in the real world by default (no pyramids, mansions, ocean monuments, ancient cities, trial chambers, ruined portals or monster rooms); a world option brings them all back |
| Realistic rivers and lakes | A drainage network from springs to deltas and estuaries, meanders, braids, gravel bars, dressed beds, lakes filled to their rim |
| Flowing water currents | River current that carries swimmers, boats, items and mobs downstream |
| Geology and realistic ores | Rock strata by geological province, folded and tilted, with crystalline mountain cores, granite domes, veins and kimberlite pipes; ores in their real host rocks |
| Cave and lava fixes | Caves and lava stay underground (except karst, lava tubes and geothermal fields); springs no longer pour out of cliffs |
| Dynamic / regional weather | Local rain, snow and storms that move with the wind across a 300 km simulation; rain shadows; a moving snow line |
| Local wind | Wind sheltered by hills, walls and trees, channelled by valleys, stronger on summits, with gusts |
| Wind-driven rain, snow and leaves | Rain and snow slant with the wind and gusts (snow far more), with dry lee under walls and eaves; falling leaves drift with the wind and gusts tear more off, most in autumn; vanilla and patched Photon |
| Weather and temperature HUD | Thermometer, humidity, wind direction, speed and gusts, in your choice of units |
| Calendar | A 365-day calendar HUD |
| Seasonal crops / soil fertility | Soil quality from biome, geology, slope and floodplains; crops that follow the season's temperature, frost, heat and water; greenhouses; apples by climate |
| Ambient wind sounds | Synthesized wind, gusts, rustling leaves, grass, sand and snow, muffled under cover |
| Positional ambient sounds | Leaves, grass, sand, rivers, lakes and surf placed where they are, driven by the wind and waves; wind from its direction |
| Shader weather | Photon's sky drawing the local weather and its clouds (patched automatically) |
| Wind-driven ocean waves | In the patched Photon, sea and lake waves that grow with the wind, its fetch and duration, run with it, remain as swell when it turns or drops, shoal and break in shallow water, with whitecaps; they never repeat |
| Map weather overlay | Temperature, rain/snow, cloud cover and wind layers on the JourneyMap map |
| Denser, natural forests | Tree density recalibrated per biome (closed forests have 80-93 % canopy) |
| Short grass and shaggy leaves | Blades on every grass, moss, podzol and mycelium block and tufts on every leaf block, drawn from your resource pack's own textures; nothing is placed, so there is nothing to touch or break |
| Smooth terrain | Natural ground as one rounded surface that you, animals and items walk and rest on, with plants standing on it; built blocks stay cubes, no block is changed |

**Contents:** [Requirements](#requirements) ·
[Showcase](#showcase) · [Which build?](#which-build-should-i-use) · [Installation](#installation) · [Features](#features) ·
[Settings and commands](#settings-and-commands) · [Known limitations](#known-limitations-and-experimental-features) ·
[Common issues](#common-issues) · [Building](#building-from-source) · [AI-assisted development](#ai-assisted-development) ·
[Credits and licence](#credits-and-licence)

Other documents:
- [BIOMES.md](BIOMES.md): every biome and variant, how a biome is chosen, steep ground, geology and ores, tree density,
  structures and mobs
- [SHADERS.md](SHADERS.md): the weather in shader packs (Iris, Photon, Distant Horizons), and the interface for pack authors
- [CUDA_INSTALL.md](CUDA_INSTALL.md): CUDA and cuDNN set-up for the `-cuda` build (Windows and Linux)
- [PATCH_NOTES.md](PATCH_NOTES.md): the 1.21.11 to 26.2 port, change by change
- [CONTRIBUTORS.md](CONTRIBUTORS.md)

---

## Requirements

| | Version |
|---|---|
| **Minecraft** | **26.2** (Java Edition) only |
| **Fabric Loader** | 0.19.3 or newer |
| **Fabric API** | 0.152.2+26.2 or newer for 26.2 ([Modrinth](https://modrinth.com/mod/fabric-api)), **required** |
| **Java** | **25** or newer (Minecraft 26.x requires it) |
| RAM | about 2.8 GB for the models, on top of Minecraft's memory allocation and outside it: the allocation need not be raised for them (measured with the models on the CPU; not measured on a GPU). Only with `inference.offload_models=true`, about 1.1 GB inside the allocation |
| VRAM | about 1.5 to 2.5 GB on GPU builds (see `inference.offload_models` below) |
| Disk / network | the models (about 2.3 GB) are downloaded on the first launch, so start the game online at least once |

A GPU is strongly recommended (Windows with any modern GPU, or an NVIDIA GPU with the CUDA build). The CPU build
works but generates terrain very slowly, except on Apple Silicon Macs, where it uses CoreML.

### Optional mods

None of these are needed; each one adds something when it is installed. The mod is compiled against the APIs of Iris,
Distant Horizons and JourneyMap only, and bundles none of these mods.

| Mod | Tested version (26.2) | What it adds |
|---|---|---|
| [Mod Menu](https://modrinth.com/mod/modmenu) | any for 26.2 | A **Configure** button that opens the Terrain Diffusion settings (the settings are also reachable with a key bind) |
| [Iris](https://modrinth.com/mod/iris) + [Sodium](https://modrinth.com/mod/sodium) | Iris 1.11.4, **Sodium 0.9.2** (the 0.9.4 beta refuses to load with this Iris) | The regional weather drawn by shader packs: clouds, storms, rain shafts, cloud shadows, swaying plants |
| [Photon](https://modrinth.com/shader/photon-shader) shader pack | v1.4 | The mod writes a patched copy of it that draws the weather (see [SHADERS.md](SHADERS.md)) |
| [Distant Horizons](https://modrinth.com/mod/distanthorizons) | 3.4 | Clouds and weather reach as far as Distant Horizons draws, with cloud shadows on its terrain |
| [Voxy](https://modrinth.com/mod/voxy) | 0.2.19-beta | The same for Voxy (its config read by reflection; the standalone pack has Voxy programs) |
| [JourneyMap](https://modrinth.com/mod/journeymap) | 6.0.11 | Temperature, rain/snow and wind layers on the full-screen map |
| Ambient sound mods (e.g. AmbientSounds, Atmosfera) | any | No code link: every biome carries the shared `c:` convention tags, so these mods pick fitting sounds |

C2ME: a crash at chunk edges first seen under C2ME was fixed; compatibility with it is otherwise untested.

## Which build should I use?

| Build | Supports | Set-up required |
|---|---|---|
| **Windows** (DirectML, recommended) | Windows with any modern GPU | None |
| **CUDA** | NVIDIA GPUs on Windows or Linux | [CUDA 12 + cuDNN 9](CUDA_INSTALL.md) |
| **CPU** | Everything else; uses CoreML on Apple Silicon Macs | None |

**The CPU build is slow unless you are on macOS.** Use the CUDA build if you are on Linux with an NVIDIA GPU, or have
an NVIDIA GPU on Windows and prefer CUDA (it may be faster). Jars are named
`terrain-diffusion-mc-<version>-<build>+26.2.jar`.

## Installation

1. Install Fabric Loader for Minecraft 26.2 and put Fabric API in your `mods/` folder. Make sure the game runs on Java 25.
2. Get the mod jar for your build from this repository's
   [Releases](https://github.com/SubClocker/terrain-diffusion_Unofficial-26.2-Modernisation/releases) page (releases
   carry the Windows/DirectML build), or build it yourself (see [Building from source](#building-from-source)). Put it in
   `mods/`. **If you use the CUDA build**, first follow [CUDA_INSTALL.md](CUDA_INSTALL.md).
3. Optionally add the [optional mods](#optional-mods).
4. **Upgrading from a 1.21.x version of the mod:** delete `config/terrain-diffusion-mc.properties` before the first launch.
   Old config files have `inference.offload_models=true`, which can make the DirectML build fail.
5. Launch Minecraft online at least once, so the models (about 2.3 GB) can be downloaded.
6. Create a world and choose the **Terrain Diffusion** world type. Click **Customize** to open **Terrain Settings**
   (world scale, rivers, farming, continent size, start month, azonal biomes; see [World creation options](#world-creation-options)).
7. The mod looks for a land spawn near the world origin. If the area around (0, 0) is all ocean this can take a moment.
   Use `/td-explore` to scout the world.

### Existing worlds

- Worlds created with the 1.21.x mod cannot be opened on 26.2 (Minecraft changed its saved-data format).
- **Worlds created with the 26.2 port without these features** (the `master` branch, which has vanilla biomes and no
  rivers), **or with builds of this fork from before 6 December 2026, will not match**: chunks generated from now on
  get the new biomes, surface, geology and rivers, next to old chunks that have none of them. Scale 6 worlds also get a
  taller build height. Start a new world.
- Worlds made before the **Farming** option existed get **Gentle** farming (crops grow at about 0.5-1.5 times vanilla's
  speed; in cold regions outdoor crops slow down in frosty weather and pause in hard frost, where they used to grow all
  winter). To keep vanilla growth in an existing world, run `/td-farming off`; `/td-farming realistic` for the full
  model.
- Updating the mod can also change biomes, rock, ores, trees and other decorations in worlds created with this fork;
  see [Terrain versions and existing worlds](#terrain-versions-and-existing-worlds).

---

## Features

Everything here applies to the Terrain Diffusion world type in the overworld, unless it says otherwise. Features marked
*(fork)* were added by this fork; the rest come from the original mod.

### Terrain from a diffusion model
The model produces elevation and four climate variables (temperature, temperature seasonality, precipitation,
precipitation seasonality) for an effectively endless world, at a real-world scale you choose. The world is
generated in tiles on the GPU (or CPU) as you explore.

*(fork)* Changes to how the terrain is turned into blocks:
- **Smooth coastlines**: bicubic upsampling and a slightly smoothed shoreline instead of staircase coasts; cliffs keep
  their height.
- **Hills and cliffs** (scale 3 and up): between the model's 30 m pixels, soil creep and running water shape convex
  hilltops, spurs and valleys at the spacing real ones have, and on steep ground the hard beds of the rock stand as
  cliffs over benches of soft rock; checked against lidar of thirteen real landscapes. See
  [Hills and Cliffs](wiki/Hills-and-Cliffs.md).
- **Identical terrain in every session** of the same world (before, terrain could differ after a restart, because the
  tile cache and early stronghold lookups did not always see the world's scale and seed).
- **Terrain versions**: each world records the terrain version it was created with. The terrain shape (coastlines) and
  the rivers follow that version, so they stay the same when you update the mod. Biomes, rock, ores, trees and other
  decorations are not versioned (see [Terrain versions](#terrain-versions-and-existing-worlds)).

### World scales 1 to 8
One block represents 30 / scale metres. Scale 2 is the default and a good balance; scale 1 gives smaller, compressed
worlds. Lower scales run the model more often (more GPU load); higher scales make the world taller (more CPU load).
Most modern GPUs are held back by the CPU around scale 2 or 3.

| Scale | Metres per block | Sea level | World height (Y) |
|---|---|---|---|
| 1 | 30 | 63 | -64 to 399 |
| 2 (default) | 15 | 63 | -64 to 735 |
| 3 | 10 | 63 | -64 to 1071 |
| 4 | 7.5 | 63 | -64 to 1407 |
| 5 | 6 | 63 | -64 to 1743 |
| 6 | 5 | 63 | -64 to 2031 |
| 7 *(fork, experimental)* | 4.29 | **-320** | -448 to 2031 |
| 8 *(fork, experimental)* | 3.75 | **-656** | -784 to 2031 |

*(fork)* **Scales 7 and 8** lower the sea level so about 10 km of relief still fits under Minecraft's build limit. To
make that work, ores, caves, deepslate and deep structures keep their depth below the sea, water fills only up to the
sea (lava only at the very bottom), ocean monuments move down with the sea, and the dark lower sky follows the sea
level. Scale 6 now uses the full build height with a soft cap near the top.

### Biomes *(fork)*
Terrain Diffusion worlds use **none of Minecraft's vanilla overworld biomes**. Every column gets one of **162 biomes**:
- **60 biomes** in 11 groups: Mediterranean & shrublands, temperate rainforests, steppes, deserts, forests, plains,
  tundras, savannas, wetlands, polar & ice, and azonal & geological;
- **21 transitional biomes**: seas, coral reefs, beaches, sea cliffs, scree, glaciers, timberline belts and zone-blending
  forests and grasslands, so neighbouring zones blend instead of meeting at a hard edge;
- **81 regional variants**, one per biome, each a real landscape (Joshua tree woodland, kauri forest, burned taiga,
  baobab savanna, giant sequoia grove, ...), with 16 new tree species.

The biome is chosen from the model's climate, the landform (slope, ridge or valley, relief, nearness to the sea),
geological provinces and floristic realms, and was calibrated against real model output. Wetlands only form on flat low
ground, riparian forest follows rivers, salt flats sit on the floors of closed basins. Vanilla's cooling with altitude is
switched off for these biomes because the model's climate already includes it.

Biomes bring the right **structures and mobs**: desert pyramids, jungle temples, igloos, swamp
huts, mansions, ocean ruins, ancient cities under mountains; wolf variants, warm and cold farm animals, frog variants.

Full list and rules: [BIOMES.md](BIOMES.md).

### Ground, rock, trees and caves *(fork)*
- **Steep ground**: scree and bare rock on steep slopes, with thresholds per biome group; moss on forest cliffs.
- **Geology**: rock strata by geological province, folding gently over a basement cut by granite plutons, with quartz
  veins and kimberlite pipes, and thicknesses in real metres (they follow the world scale). New worlds (strata
  version 1) tilt and fold the beds, give about half of the high ranges crystalline cores (gneiss, granite domes)
  and volcanic provinces massive lobed flows, and show full banding only on steep faces. **Ores in realistic host
  rocks**: coal seams in basins, copper in red beds, banded iron, gold-quartz veins, diamonds in kimberlite, emeralds
  high in mountains. Deep deepslate still has the usual deep ores.
- **Forests that look like forests**: tree density recalibrated per biome (closed forests have 80-93 % canopy). This also
  fixes a 26.x change that left forests with about one tree per chunk. No trees on steep bare rock or in river channels.
- **Plants by species** *(new worlds, plants version 1)*: every tree, shrub and ground plant is chosen from the climate
  of its own column (temperature corrected for height, slope aspect and cold hollows; rainfall, seasons, wetness near
  rivers and lakes, salt, exposure), species by species, about 130 of them, instead of from each biome's fixed list. So
  forests change gradually across the climate in stands of one species or another, thin out at their edges and open
  into clearings; trees come in mixed ages (old big trees, young ones in gaps, stunted ones at the tree line, standing
  dead trees, fallen logs), with shrubs, ferns, saplings, flowers in drifts, moss and litter underneath by how much
  light the crowns let through, and pondweed and lily pads in still fresh water. Worlds made before keep the plants of
  their biomes; the **Plants** creation option can choose the classic lists for a new world too.
- **Living trees** *(new worlds, plants version 2)*: the trees and shrubs of that catalogue, and some fifty kinds more, have
  round trunks and branches of their real thickness, joined without steps, with roots, buttresses, palm crowns and rosettes,
  in the bark and leaves of your resource pack. They share the light with their neighbours, grow slowly from seed to old age,
  round walls and never into what you built, and come down as a whole when felled, with ordinary logs by the volume of their
  wood. Every species has its own seed. See [Living Trees](wiki/Living-Trees.md).
- **Ground plants of every biome** *(plants by climate and living trees)*: each biome has its own list of grasses, dwarf
  shrubs, ferns, flowers, mosses, lichens and litter with the share of the ground they cover in nature, and each plant its own
  range of climate, wetness and salt; flowers are common in meadows and all but absent on bogs and under spruces. See
  [Ground Plants](wiki/Ground-Plants.md).
- **Custom features**: bog pools, marshes, thermokarst ponds and hot springs that do not leak; dune fields; slot canyons
  and lava tubes; ice shelves.
- **Caves stay underground**: caves do not open within 8 blocks of the ground, sea or river floor (except in karst and
  lava-tube biomes); lava lakes stay deep except in geothermal fields; springs no longer pour out of cliffs and hillsides.
- Fixed floating moss and lichen carpets and snow layers.

### Rivers and lakes *(fork)*
Rivers follow a drainage network worked out from the terrain and the climate: springs and small streams run down side
valleys into tributaries, which feed main rivers that widen at every confluence (the largest are hundreds of metres
across) and reach the sea in a delta or an estuary. Rivers gather water from up to 4000 km upstream. Closed hollows fill
to their rim as lakes; dry closed basins end in salt pans. Where a ridge bars a river's way it cuts a gorge through it.
Rivers meander, braid, form pools, riffles and gravel bars. On flat valley floors, wide gentle rivers get a **meander
belt grown by a meander-migration model** (after [meanderpy](https://github.com/zsylvester/meanderpy): bends grow,
skew downstream and are cut off at their necks), so bends widen with the river, and **oxbow lakes** (filling in with
age), point bars and scroll-bar ridges inside the bends are left on the floodplain (`worldgen.river_meanders`, on by
default). Beds are dressed by current and depth (cobbles in fast
water, gravel, then sand, mud and clay in the slow shallows), with damp banks, boulders, driftwood and water plants that
follow the climate.

**Flowing water has a current**: it carries swimmers, boats, items and mobs downstream, faster after rain upstream.
Lakes are still.

Rivers and lakes can be switched off per world (see [World creation options](#world-creation-options)).

### Regional weather *(fork)*
Instead of vanilla's single world-wide weather, weather in a Terrain Diffusion overworld is local:
- Rain, snow and thunderstorms **move across the land** with the wind. How often it rains follows each place's climate;
  more rain falls on windward slopes and less in rain shadows; thunderstorms form where it is warm and wet.
- A **weather simulation about 300 km around the players** carries cloud, rain, moisture and air temperature with the
  wind, which gives cloud streets, open cells and lee waves.
- **Seasons** follow the 365-day calendar. The world has one hemisphere: everywhere January is midwinter and July
  midsummer. How large the yearly temperature cycle is comes from each place's climate (the model's temperature
  seasonality, corrected where the model is biased: flatter in the wet tropics, wider in hot deserts): hot, dry Mediterranean summers (inland lowland highs in the upper 30s, low 40s on hot days) and mild,
  wet winters; cold continental winters well below zero; nearly flat temperatures in the tropics; deserts with 40+ °C
  summers. Rain follows the climate's rain season (dry summers and wet winters around the Mediterranean, a summer
  monsoon in the seasonal tropics, spring storms in warm deserts, summer showers inland, autumn and winter rain on
  oceanic coasts), with the year's total kept within about 10 %. Summer days swing more between day and night. The sea warms and cools later and less than the land.
- Warm and cold spells, cooling by rain and the day-night swing change the temperature on top of the season.
- In the mod's biomes **snow falls at about 1 °C and below** (the same temperature the weather display shows), so
  winter brings snow where it is cold; **lakes and rivers freeze only on cold days** (a day's mean of −2 °C or below, or
  a hard frost of −5 °C), and thaw again above about 3 °C once the day's mean is above 0 °C (only ice lying on or beside
  water, so ice you place on dry ground stays).
- **Snow on the ground is as deep as a real snowpack**: it deepens through storms, settles, and melts from the valleys
  up in spring, later on shaded slopes and under trees. New land comes with the snow of its place and date. Crops and
  buildings are not buried. Switch: **Deep snow** in the settings; details in
  [Weather and Climate](wiki/Weather-and-Climate.md#snow-on-the-ground).
- Rain, snow cover and lightning are decided per place. The sky, rain and snow, and vanilla clouds follow the weather
  around you. **Clouds drift with the real wind at their height** (10 m/s carries them 12 km of the world per game
  day at every world scale); the weather also works out the middle and high layers' own winds for shader packs.
- **Local wind** where you stand: hills, walls and trees upwind shelter you; valleys and streets channel the wind;
  ridges and summits are windier; under a roof only what blows through the openings reaches you. Gusts come from rough
  ground, lee eddies, afternoon heating, rain and storms. Going indoors only shelters *you*: plants, rain and the
  shader wind outside keep following the open-air wind.
- `/weather clear|rain|thunder` still works and overrides the local weather everywhere for its duration.
- The server must run the mod; it sends each player their local weather. Whether players without the mod can join a
  server that runs it has not been tested.

### Farming: soil quality and crop climate *(fork)*
Crops grow faster or slower depending on **the soil and the weather where they are planted**; see the
[Farming and Soil](wiki/Farming-and-Soil.md) wiki page for every number.
- **Soil quality** (very poor, poor, average, fertile, rich) comes from the biome (prairie black earths and river
  alluvium are rich, temperate forest soils average, rainforest laterite, boreal podzol, sand, salt and permafrost poor),
  the geology (volcanic ash and loess better, granite and sandstone worse), the slope (thin soil on steep ground) and fresh
  water beside the field (natural rivers and lakes: floodplains, deltas and oases are rich; irrigation ditches do not
  count). Nothing is stored: it is worked out from the world. Bone meal on bare farmland works it richer, up to three
  times per block (shown on the HUD as "worked 1/3").
- **Crop climate**: each crop has its own temperature range (wheat and potatoes cool, carrots and beetroot mid, melons,
  pumpkins and cocoa warm, sweet berries cool-temperate), using the server's seasonal temperature at the crop, so the
  seasons decide what grows when. **Frost slows or pauses growth**; hot afternoons stress cool crops; dry farmland and dry air
  slow thirsty crops (wet farmland, from water nearby or rain, counts as watered). Cocoa needs the humid tropics.
- **Fruit**: melons, pumpkins, sweet berries and cocoa follow the same rules; oak and dark oak leaves drop apples more
  often where winters are cool and summers warm, rarely in the tropics.
- **Rooms and greenhouses**: a crop in a closed room grows at the room's own temperature (see Indoor temperature below):
  a heated barn or a sunny glasshouse is warm, an unheated shed in winter cold; watered and humid either way. Spaces
  too big to be a room count as sheds, never as ideal greenhouses; a closed glasshouse needs open roof hatches on a
  summer noon. A roof alone softens frost.
- The **Farming** world option sets how strong this is: **Off** (vanilla), **Gentle** (the default: growth between about
  half and one and a half times vanilla's; light frost slows crops to a quarter, only a hard frost below −8 °C pauses
  them, nothing is ever harmed or impossible) or **Realistic** (0.1 to 2
  times: out-of-climate crops barely grow outdoors, frost pauses crops and hard frost sets growing (not ripe) crops back a
  stage, heat stresses cool crops; still
  fine in greenhouses). `/td-farming` shows it and changes it later.
- Looking at farmland or a crop adds one line to the weather display, e.g. "Soil: rich · Wheat: good ×1.4".
- With **Serene Seasons** or **Fabric Seasons** installed, those mods keep control of crop climate and only the soil part
  applies (logged at start). With regional weather off, only the soil part applies.

### Indoor temperature *(fork)*
A closed room has **its own temperature**; see the [Indoor Temperature](wiki/Indoor-Temperature.md) wiki page for the
block table and every number.
- **Every building block insulates differently**: wool, hay, snow and logs well, planks fairly, earth moderately, brick,
  stone, concrete and glass poorly, metal hardly at all. Walls two blocks thick count both layers, and heavy blocks
  (stone, earth) store heat so the room warms and cools slowly.
- **Leaks**: open doors and trapdoors, fences, bars, panes, the sides of slabs and stairs, and walls let air through; a
  hole to the outside makes it outdoors. An open door between two rooms joins them; an open roof hatch vents a hot
  greenhouse.
- **Heat**: lit furnaces, smokers and blast furnaces, campfires, fire, lava, magma, torches, lanterns, candles, players
  and animals; **sun through glass** (greenhouses); **the ground** under floors and around cellars, which stays near the
  annual mean and lags the seasons.
- A wood hut with a furnace is about 18 °C in a −15 °C winter; a one-block stone hut with the same furnace about 5 °C; an
  igloo with a torch a few degrees above 0; a cellar near the place's annual mean all year.
- A wall or floor shared with another room exchanges heat with that room instead of the outdoors: a heated ground
  floor warms the storey above, and an attached unheated garage is a buffer.
- A room keeps its heat when a wall is broken and mended, when rooms merge, and after it was left for a while.
- **Keeping cool**: ice and snow standing in a warm room take up heat as they melt (and melt away over days: ice into
  water), a pool or water cauldron cools by evaporation in a dry climate (little in a humid one), and an open door
  flushes the room toward the outdoor air both ways: open it at night and shut it by day in a hot climate.
  `/td-indoor` shows the cooling and the melting; other mods' cold blocks can be added to the table.
- The weather display shows "Indoors 18°C · outside −12°C", and the wind felt inside is only the draught of the room's
  doors, windows and gaps ("indoors, still air" in a closed room); crops in a room grow at its temperature;
  `/td-indoor` explains the room you stand in. The block table can be changed with
  `config/terrain-diffusion-mc-insulation.json`.
- Worked out by the server on demand (each player once a second, crops when they grow), cached per room.

### Body temperature *(fork)*
Players have a **body temperature**; see the [Body Temperature](wiki/Body-Temperature.md) wiki page for every number.
- **Feels like**: the air (or the room indoors), the wind at you (shelter, draughts, your own speed), sun or shade, the
  night sky, humidity, wet clothes, water and fires, lava and furnaces nearby, by published formulas (wind chill, apparent
  temperature). The weather display adds "· feels −14°C".
- **Clothing from armour**: leather is warm; iron, gold, chain, copper and netherite are thin and conduct the cold; wet
  clothes insulate less. Other mods' armour is found by item, tag, material or name, and the table can be changed with
  `config/terrain-diffusion-mc-body.json`.
- **A core temperature that follows over minutes**: heat from activity (idle, walking, sprinting, swimming, climbing)
  and shivering, lost through the clothing by wind, radiation and sweat. Naked in a −20 °C blizzard you are hypothermic
  (< 35 °C) in about 4 real minutes; in full leather, walking, you stay near 36.6 °C. Sprinting in 40 °C sun brings heat
  stress (> 38.5 °C) in about 2 minutes. `body.time_scale` sets the pace.
- **A meter above the hearts**: a small thermometer from cold blue to hot red with an arrow for where it is going;
  `/td-body` tells everything.
- **Effects of the extremes**, in named stages with a label by the meter: in the cold, clumsy hands (slower mining and
  attacks), then slower walking, hunger from shivering, slower healing and frost at the screen's edge; in the heat,
  hunger from sweating, slower healing, weakness and a heat haze. Damage ("froze to death", "died of heat stroke") only
  below 30 °C or above 41 °C core, minutes after the first warnings: never on Peaceful, never below 3 hearts on Easy.
  Fire, shelter, dry clothes, a bed (not when severe), hot stew and cold drinks help. Penalties are attribute
  modifiers (no potion icons), removed at once in creative, on death or when switched off; `body.effects=on|visual|off`
  and `body.effects_strength` scale them, and the client setting **Body screen effects** (full/reduced/off) tones the
  screen effects down.
- Saved per player (kept across relogs, reset by death); off with the gamerule `terrain-diffusion-mc:body_temperature`
  or `body.enabled=false`; creative and spectator are immune. Terrain Diffusion worlds only.

### Wind hazards *(fork)*
Strong wind is felt; see the [Wind Hazards](wiki/Wind-Hazards.md) wiki page for every number. Everything follows the
**felt** wind at you (after terrain shelter, walls, roofs and indoor draughts), so shelter and rooms are safe.
- **Movement**: walking or sprinting into a gale is about 21 % slower (65 % at Beaufort 12), with it behind a little
  faster; from Beaufort 8 a standing player creeps downwind and jumps drift (much more in the air than on the ground),
  boats you steer drift, elytra flights drift sideways a little. Sneaking braces you and never lets the wind push you off
  a ledge. Mobs out under the sky near players drift in storms (chickens and rabbits more, golems hardly). Your own
  movement is predicted by your client from the server's values, so nothing rubber-bands.
- **Eyes**: with blowing rain, snow, sand or dust in strong wind and nothing on your head, the screen hazes, waters at
  the edge, squints and fills with streaks or grit; worse facing into the wind, much less with your back to it. Blowing
  snow off a snow cover and sandstorms over dry sand count without any precipitation. Helmets help (iron about half),
  a carved pumpkin or a mob head a lot, goggles or visors (by name, or the item tag `#terrain-diffusion-mc:wind_goggles`)
  completely. GUI layers, so they work with and without shaders.
- **Settings**: `wind_hazards.movement`, `wind_hazards.movement_strength`, `wind_hazards.mobs`, `wind_hazards.items`
  (off by default) and `wind_hazards.elytra` in the config; the gamerule `terrain-diffusion-mc:wind_hazards`; the client
  settings **Wind in the eyes** (full/reduced/off) and its strength on the Weather Display page. `/td-weather hazard`
  reports it all; `/td-weather hazard test <m/s> [fromDeg] [seconds]` forces a wind for testing.

### Weather display, calendar and wind sounds *(fork, client)*
- **Weather display** (left of the hotbar by default): thermometer and temperature, humidity, a wind arrow with
  the open-air wind's direction and mean speed, and the expected peak gust; under a roof or between walls it reads
  "outside" and adds how much of the wind reaches you ("sheltered here"; in a room the indoor temperature measures,
  "indoors, still air" or the draught of its open doors and gaps). Units: °C/°F; km/h, m/s, mph, knots or Beaufort.
  Shown only in worlds with regional weather; hidden with F1.
- **Calendar** (top left by default): "14 Mar, Year 1", a 365-day year where every game day counts, sleeping included.
  It is shown in every world, whatever the world type, unless you switch it off in the settings.
- **Wind sounds**: eight synthesized sounds (no recordings): wind from breeze to gale crossfaded by speed, gust swells,
  rustling leaves, whistling grass, and hissing sand or blowing snow. They are muffled under cover (quieter in buildings
  and slot canyons, silent deep in caves) and louder on exposed peaks, coasts and deserts. Volume follows the
  **Weather** slider in Music & Sounds plus the mod's own sliders. Subtitles included.
- **Sounds around you** (positional, #72): sounds placed in the world where they come from, from 19 more synthesized
  files. Leaves rustle in the actual tree crowns around (broadleaf or needles, light or strong by the wind, quiet in
  calm), grass and crops swish, sand and dust drift off exposed ground in strong dry wind, streams babble and rivers
  rush at their banks (louder where wider, faster, over rapids and after rain), lakes lap softly, and surf breaks on
  the shore in the rhythm of the waves (one wave period apart, bigger in sets, from the weather's wave height and
  period) with distant surf heard further when it is big. Part of the wind comes from where it blows (more on open
  ridges; indoors through the largest opening), at the same total loudness, and a gale whistles round walls nearby.
  At most 10 play at once by default (4-16), they crossfade as you move and are muffled behind solid blocks and
  indoors. Chunks are summarised in the background within a small time budget per tick. With the AmbientSounds mod
  installed, the overlapping sounds are reduced (setting). `/td-ambient status|cells|probe` (client) shows what plays.

### Weather in shader packs (Iris, Photon, Distant Horizons) *(fork, client, experimental look)*
With Iris installed, the mod writes into your `shaderpacks` folder its own pack,
`Terrain Diffusion Weather (standalone).zip`, and, for every Photon pack it finds there, a patched copy
`<pack> + TD Weather.zip` (your original is not changed). Pick one in **Options → Video Settings → Shader Packs**.
The copies are rewritten when the original pack, the mod's shaders or the world scale change, so switching between
worlds of different scales rewrites them.

They draw the regional weather: every cloud type from fair-weather cumulus to cumulonimbus with anvils, stratus,
altocumulus, cirrus and lenticular clouds over mountains; storm cells, shelf clouds, rain shafts and virga; cloud
shadows on the ground (Distant Horizons terrain included); darker skies under storms; light shafts that stop at the
cloud base; plants and leaves swaying with the real wind and gusts; lightning lighting the scene; clouds out to the edge
of the drawn world.

The light also follows the air temperature where you stand (**Temperature Colour**, 60 % by default): below about 0 °C
slightly bluer and paler with cooler shadows and clearer, longer-sighted air (strongest near -25 °C); above about 30 °C
warmer, with bleached highlights and a little haze (strongest near 42 °C); mild air (about 8-24 °C) looks exactly as the
pack draws it. It changes over about 25 seconds and fades out indoors, in caves and underwater. On hot, dry, clear days
around noon, the patched Photon also adds a faint **heat shimmer** low over the ground some way off (its own switch).

**Wind-driven ocean waves** *(fork)*: on the sea and lakes the patched Photon draws waves from the regional weather
instead of its own fixed pattern. Their height and period grow with the wind, the open water it blows over and how long
it has blown (the Shore Protection Manual's growth curves), with a JONSWAP spectrum spread around the wind; a sea
follows a slowly veering wind, but when the wind turns quickly or drops, the old sea runs on as swell and fades, while a
new sea grows from the new direction. Rivers, ponds and coves get the short-fetch waves of their own size. Every wave
moves at its real speed; ripples and cat's-paws follow the gusts; calm water stays glassy. Every size of
wave from 870 m down to 2 cm is there, each as high as measured spectra have it, from thousands of waves of random phase
laid down so that no pattern ever comes back, near or far. The sun's light gathers into **caustics** on the bed under those
same waves (Photon's own switch, *Water Caustics*), wide and soft in deep water, small and sharp in the shallows.
Over shallow water (the depth of the real sea floor) they steepen and break (surf foam), whitecaps cover as much of the
sea as measured at sea (less where the waves are still young or short of fetch): the highest crests of a group spill, and
the foam they leave tears into lace and threads behind them. In gales foam lies in streaks along the wind. Switches under **Clouds & Shader Packs → Waves** (Off / Low / Medium / High,
foam on or off).

**Wind-driven rain, snow and leaves** *(fork)*: rain and snow fall at an angle with the wind and its gusts, in vanilla
rendering and in every shader pack that draws vanilla's weather (the patched Photon then drops its own fixed tilt). The
slant is the wind over the fall speed (rain 6.5 m/s, snow 1-1.6 m/s), softly capped at about 50° for rain and 68° for
snow: 8 m/s tilts rain about 43° and snow about 68°. Each column is clipped along its slanted line, so rain never shows
inside buildings or under eaves and walls cast a dry lee about wall height × slant long; splashes follow. Falling leaves
are carried by the wind (about 0.7 × its speed, less inside the canopy) and flutter in gusts; above 3 m/s gusts tear
extra leaves off (up to 5 × vanilla, 20 × for oak, birch and dark oak in mid-October below 20 °C). Calm air is vanilla.
Switches under **Clouds & Shader Packs → Weather Visuals**; details in the [Weather and Climate](wiki/Weather-and-Climate.md#wind-driven-rain-snow-and-leaves) wiki page.

**Short grass and shaggy leaves** *(fork)*: every grass block carries dense short blades, and leaf blocks have tufts of
their own leaves sticking out, painted from the textures of the resource pack in use. They are only drawn: no blocks, no
outline, no collision, nothing on a server. They thin out with distance (8 chunks by default). Density, height and
distance, or off: **Terrain Diffusion Settings → Grass and Leaves**; details and costs in the
[Grass and Leaves](wiki/Grass-and-Leaves.md) wiki page.

**Smooth terrain** *(fork)*: natural ground is drawn as one rounded surface in place of steps, and players, animals,
items, boats and arrows move on that surface: up a slope without jumping. Plants, torches and snow lie on it; built
blocks stay cubes and join it without a gap. No block is changed, so it works in every world and leaves nothing behind.
Off (at first), only drawn, or drawn and walked on: **Terrain Diffusion Settings → Grass and Leaves**; servers have a
switch of their own. Which blocks are rounded is up to block tags; see the [Smooth Terrain](wiki/Smooth-Terrain.md) wiki page.

The patched Photon copies contain Photon's code under
[Photon's licence](https://github.com/sixthsurge/photon/blob/main/LICENSE). Please keep them for your own use and do not
upload them; Photon's licence restricts where modified copies may be shared. The mod itself ships none of Photon's code.

Details, settings, a command-line installer and the interface for pack authors: [SHADERS.md](SHADERS.md).

### JourneyMap weather layers *(fork, client)*
With JourneyMap installed, the full-screen map gets four buttons on the left, under the zoom buttons: **Temperature**
and **Rain and snow** colour the map with the regional weather (one at a time), **Cloud cover** lays the clouds over the
map as a satellite would see them (thick low cloud white, thin cirrus faint and streaky, thunderstorm anvils brightest
with bubbling overshooting tops; cumulus, cloud streets, open and closed cells and layered decks as the weather forms
them; shadows away from the sun; stacks over a colour fill), and **Wind** draws arrows, longer and
redder in stronger wind. A panel in the bottom right shows the legend and the weather under the mouse. The layers show
fine detail within about 40 km of you, coarser out to about 300 km, and follow the weather as it moves.

### Settlements in place of vanilla villages *(fork)*
Villages are the mod's own: see the [Settlements](wiki/Settlements.md) wiki page for every rule and number.
- **Placed by livability**, not on a grid: climate (warmth, growing season), water, soil quality, altitude and relief
  decide where settlements are and how large they grow (3 to 50 buildings). The spacing grows with the world scale.
- **Laid out on the terrain**: a main street (paved more often the larger the place), a square in larger villages,
  arteries and lanes; bridges, and quays that follow the river bank or the coast. About 80 % of a settlement's area is
  farmland (fields, pasture, orchards, outlying farmsteads), sprawling further round larger villages.
- **Buildings drawn procedurally** in a regional style: timber frames with log posts standing proud of plank or daub
  infill, stone ground floors, stair and slab roofs (gabled, hipped, gambrel, flat in the dry south) with a 1-block
  overhang, shutters, flower boxes, chimneys, furnished rooms and clutter outside. Materials follow the climate and the
  trees that grow there (oak and dark oak, spruce in the cold, acacia and mud brick in hot dry country, jungle and
  bamboo in the wet tropics). Types: cottages and longhouses, two-storey houses, farmhouses, chapel or parish church
  (west tower with belfry and spire, buttressed nave, chancel, walled churchyard), village hall, tavern, smithy,
  communal bakehouse, smokehouse, tannery, woodcutter's yard, kilns, granary, root cellar, barn, stable (horses),
  coop (chickens), watermill or windmill, market stalls, well. Villagers live in the beds and work at the job blocks.
- **Roads between settlements** that follow the terrain (valley floors, contours, zig-zags on hills, bridges where
  rivers are narrow): footpaths to hamlets, dirt and gravel roads, wider trunk roads between large villages, paved near
  large ones; milestones, wayside crosses, signposts, the odd inn at a crossroads and outlying houses near larger
  villages. **Travellers** walk or ride the roads near players and stay in the village they reach.
- `/td-village` finds the nearest settlement (`/td-village roads` lists its roads); `worldgen.villages`,
  `worldgen.village_rarity`, `worldgen.village_roads` and `worldgen.travellers` in the configuration.

### Terrain explorer (`/td-explore`)
`/td-explore` prints a link (e.g. `http://localhost:19801/#k=…`) to an interactive map in your browser. Use it to scout
continents, mountains, islands, climates and biomes before travelling there.

*(fork)* The explorer is one big map that fills the window: drag to pan, smooth wheel zoom from the whole continent down
to single blocks (detail tiles at several resolutions load as you zoom), arrow keys, and a collapsible side panel that
also works in small windows. In the panel:
- **layers** with on/off switches and opacity: relief, elevation, a **physical map** (atlas look: depth-blue sea with a
  thin coastline, land in each biome's natural ground colour or an elevation tint over a soft relief, with a biome
  filter that greys out all other land), temperature, biomes, rivers and lakes, annual rainfall, seasons (warmest
  month, coldest month, annual range), prevailing-wind arrows, contour lines whose interval follows the zoom,
  MapFrontiers frontiers (tinting the ground like countries on a political wall map, the relief showing through), and
  climate-filter dimming; each with a legend. The climate layers use the same data as the world generator and the
  weather;
- a **mouse-over panel** with block x/z, height (m and block y), slope, biome, mean/summer/winter temperature, rainfall,
  wind and distance from you;
- a **biome search** (any biome switched on in the world, or a group such as forest, grassland, desert, tundra,
  wetland, alpine or coast) that highlights the matches and lists the nearest with *Show* and *Teleport*;
- a **river search** (*Find rivers*) that lists the world's rivers by size or distance with their true width, and a
  river layer with wider lines for wider rivers;
- **waypoints** (right-click or buttons) with name, note and colour, stored per world in the save folder, with
  centre, edit, delete, teleport and export to JourneyMap or Xaero's Minimap;
- the **climate filter**, the coordinate helper, live player markers and **Find me**.
- on **planet worlds** (Supercontinent and Earth presets): a **globe** you can turn and zoom, and flat **world maps**
  (plate carrée, Robinson, north and south polar), in the physical-map look or as climate zones, temperature, rainfall
  or elevation, with latitude lines, the equator, tropics and polar circles, players and waypoints; click a place to
  open it in the main map. Hidden on endless worlds;
- **MapFrontiers** frontiers on all of these like countries: tinted land with the relief showing through, a border,
  and the name in capitals (global frontiers, plus your own personal ones). **Click a frontier** to select it and
  read its true ground area (total, land and water, in km²), length, width and perimeter, and its average, lowest and
  highest temperature, rainfall and elevation, measured on the world's own terrain; *Measure all* lists every
  frontier by area, with a CSV copy;
- **Edit frontiers** from the map: *New frontier* (click the corners, double-click to finish, then name and colour),
  *Edit shape* (drag a corner, click a + on an edge to add one, right-click to remove one, Ctrl+Z to undo, also across
  the east-west seam of a planet), *Rename / colour* and *Delete*. The change is made in MapFrontiers as you, under
  its own permissions, and shows on the MapFrontiers map at once.

Teleporting works like `/tp`: only for operators (or with cheats on in single player), only for the player who opened
the link, and run on the server thread. The explorer only listens on localhost; apart from frontier edits made through MapFrontiers it only reads the world. Details on
the wiki page [HUD, Settings and Maps](wiki/HUD-Settings-and-Maps.md#terrain-explorer-td-explore).

---

## Settings and commands

### World creation options
On the World tab, with the Terrain Diffusion world type selected, click **Customize** to open **Terrain Settings**.
These are saved in the world and cannot be changed later. A dedicated server creates new worlds with the defaults; to
use other settings there, create the world in singleplayer and copy it to the server.

| Option | What it does | Default |
|---|---|---|
| **World Scale** (1-8) | Metres per block = 30 / scale; the screen shows the resulting metres per block, sea level and height range | 2 |
| **Rivers & lakes** *(fork)* | Off: no rivers, river water or current, no lakes and no riverside forest strips; only the sea | On |
| **Farming** *(fork)* | How much soil and climate change crop growth: Off (vanilla), Gentle (about 0.5-1.5 times vanilla, frost slows, hard frost pauses) or Realistic (0.1-2 times, hard frost sets crops back, heat stress). Can be changed later with `/td-farming`. See [Farming](#farming-soil-quality-and-crop-climate-fork) | Gentle |
| **Continents** *(fork)* | How large the land masses are: Archipelago (smaller islands and land masses), Default (the original Terrain Diffusion terrain), Continental (larger land, broader climate zones), Supercontinent (very large land, very broad climate zones) or Earth (about 29% land in separate continents 5,000-10,000 km across, with open ocean between them and only the odd pair joined by an isthmus) | Default |
| **Start month** *(fork)* | The month of the world's first day, so a world can start in summer. Seasons (temperature, rain, snow) follow the calendar. Unlike the other options it can be changed later with `/td-date month` | January |
| **Plants** *(fork)* | Living trees: species chosen by the local climate, with round trunks and branches that grow and can be felled ([Living Trees](wiki/Living-Trees.md)). By climate: the same as block trees (see [Ground, rock, trees and caves](#ground-rock-trees-and-caves-fork)). Classic: each biome's own plant lists, as in worlds made before | Living trees |
| **Dead wood** *(fork)* | A little: old forest has a dead tree here and there and now and then a fallen stem. Dead stands too: also whole stands killed by moths or thrown by storms. None | A little |
| **Structures** *(fork)* | Realistic: of the game's own structures only those that could stand in the real world (see the wiki's Compatibility page). All: everything the game knows | Realistic |
| **Azonal & geological biomes** *(fork)*, one switch each (listed below) | Off: land that would get that biome gets the surrounding climate biome instead (also in the explorer) | All on |

The azonal and geological biomes with a switch: Geothermal Fields, Basalt/Ash Plains, Lava Tubes, Riparian Forest,
Alluvial Fan, Badlands, Slot Canyons, Karst, Salt Flats, Inselbergs.

### Terrain versions and existing worlds
Each world records the terrain version it was created with. The terrain shape (how the model's output is upsampled into
coastlines and slopes) and the rivers follow that version, so they stay the same when you update the mod and chunks
generated later join the ones already there:

| Terrain version | What it brought | Used by |
|---|---|---|
| 1 | Bilinear terrain, first rivers | Worlds made before terrain versions existed (see below) |
| 2 | Smooth coastlines | Worlds created with that version |
| 3 | Natural rivers | Worlds created with that version |
| 4 | River hierarchy (side streams, wide main rivers, water gaps, 4000 km basins) | **New worlds** |

Only new worlds get the newest terrain. **What is not versioned:** biomes, surface, rock and ores, trees and other
decorations, caves and springs. An update that changes them applies to every world and can leave a visible edge between
old and new chunks in an existing world; several fixes have already done this (see
[Known limitations](#known-limitations-and-experimental-features)).

Worlds from before terrain versions existed (the plain 26.2 port, or builds of this fork from before 6 December 2026)
are treated as version 1 with rivers on; they get the new biomes and rivers in every new chunk and will not match their
old chunks (see [Existing worlds](#existing-worlds)).

### Mod settings screen *(fork, client)*
Open **Terrain Diffusion Settings** from Mod Menu (the mod is listed there as **terrain-diffusion-mc**; click
**Configure**), or with the key bind **Open Terrain Diffusion settings** (Options → Controls → Key Binds → Terrain
Diffusion; unbound by default). Changes apply at once and are saved to `config/terrain-diffusion-mc-client.properties`.

| Page | Settings |
|---|---|
| Weather Display | on/off; position (left or right of the hotbar, or a screen corner); size 50-200 %; backdrop opacity; wind arrow relative to view or north; temperature and wind units; thermometer, humidity and gust parts |
| Calendar | on/off; top left or top right |
| Wind Sounds | on/off; wind volume; gust swells; leaves & grass volume; blowing sand volume; thunder volume; **Sounds around you**: on/off, trees, grass & crops, drifting sand, rivers & lakes, surf, wind direction (0-200 %), most at once (4-16), gale whistle, with AmbientSounds (auto/full/reduced/minimal) |
| Clouds & Shader Packs | weather in shader packs; cloud quality (low to ultra); cloud distance (horizon or 10-300 km); detailed cloud shadows; replace the pack's clouds; temperature colour (0-100 %); heat shimmer; rain slants with wind; leaves drift with wind; leaves in gusts (0-300 %); ocean waves (off to high); whitecaps and foam; auto-install packs; **Patch compatible shaderpacks** |
| Map (JourneyMap) | map colours (none, temperature, precipitation); wind arrows; colour opacity; fine detail; cloud cover; cloud shadows |

Key binds (unbound by default): **Show/hide weather display**, **Open Terrain Diffusion settings**.

### Commands

| Command | What it does |
|---|---|
| `/td-explore` | Prints a link to the terrain explorer in your browser |
| `/td-weather` *(fork)* | Reports the weather where it is run: date, temperature (and how far from the annual mean, with the season's part), humidity, chance of rain and thunder, cloud cover, local wind speed, direction and gustiness, and the regional wind. Works only in a Terrain Diffusion overworld with `weather.regional=true` |
| `/td-date` *(fork)* | Shows today's date. `/td-date month <january..december>` makes today the 1st of that month, `/td-date set <day> <month>` makes today that date (same year; operators only). Only the calendar moves: the time of day and the vanilla clock (and so local difficulty) stay as they are. Saved with the world |
| `/td-farming` *(fork)* | Shows the world's farming mode and, for the farmland or crop you look at, its soil, the crop's verdict, its growth rate against vanilla and why (temperature, water, greenhouse). `/td-farming off\|gentle\|realistic` changes the mode (operators only); saved with the world |
| `/td-indoor` *(fork)* | The room where you stand: its temperature, where it is heading, the outdoor air, its losses, heat sources, sun and how fast it changes; or why it counts as outdoors (where its air reaches the open sky, and through which block). `/td-indoor block` shows how the block you look at counts (class, passable or not, insulation, leak, sun) |
| `/td-weather hazard` *(fork)* | The wind hazards where you stand: the felt wind and its Beaufort number, how much slower walking into it is, the drift standing, jumping, gliding and boating, what blows (rain, snow, blowing snow, sand, dust), your eye protection and the sting facing into the wind, side-on and with your back to it. `/td-weather hazard test <m/s> [fromDeg] [seconds]` forces a felt wind on you for testing (operators); `test clear` ends it |
| `/td-ambient` *(fork, client)* | The positional ambient sounds: `status` (what plays, where, how loud, occlusion; the scanner's cost per tick), `cells` (the best clusters of leaves, grass, sand, rivers, lakes and shore near you; the distant shore), `probe` (wind, gusts, wave height and period, ridge, shelter here) |
| `/td-village` *(fork)* | The nearest settlement: where, how many buildings, its suitability, footprint and whether it is generated yet; `roads` lists its roads, `travellers` counts the travellers on the roads |
| `/weather ...` | Vanilla command; overrides the regional weather everywhere for its duration |

### Configuration file
`config/terrain-diffusion-mc.properties` is created on the first launch with this content:

```properties
# Terrain Diffusion MC configuration

# Inference device: "cpu", "gpu", or "auto" (try GPU first then fall back to CPU).
# Ignored for the CPU build.
inference.device=gpu

# Offload inactive models from VRAM so only one model occupies the GPU at a time.
# Keeps peak VRAM to 1.5-2 GB. Set to false if you have ~2.5+ GB of free VRAM for
# slightly faster generation (avoids reloading sessions between pipeline stages).
#
# NOTE: With DirectML (Windows build), session re-creation after eviction can fail
# ("no GPU provider available"). If you have >=4 GB VRAM, set this to false to keep
# all model sessions alive and avoid the re-creation failure.
inference.offload_models=false

# Validate SHA-256 for pre-existing files in .minecraft/terrain-diffusion-models.
# Set to false to allow custom user-provided models/config without hash checks.
validate_model=true

# Port for the local terrain explorer web UI (started with /td-explore command).
explorer.port=19801

# Terrain generation region side length in blocks. Must be a power of 2.
# Examples: 128, 256, 512, 1024.
# Use larger values to generate in larger batches (more chunks per second)
# Use smaller values to generate in smaller batches (most responsive)
tile_size=256

# Spawn search: coarse-pixel region sizes for land detection near (0,0).
# Starts at initial_size x initial_size, expands by 8 each iteration up to max_size x max_size.
spawn_search.initial_size=16
spawn_search.max_size=128

# Regional weather in Terrain Diffusion worlds: rain, snow and storms move across the land with
# the wind, rain more on windward slopes and less in the lee of mountains, and follow each
# place's climate; warm and cold spells move the snow line. Set to false for vanilla's single
# world-wide weather. (/weather still overrides it everywhere for the command's duration.)
weather.regional=true

# Snowpack in Terrain Diffusion worlds with regional weather: snow deepens through a storm, settles, and melts from the
# valleys up as the year warms. Set to false for a thin layer where it snows, as vanilla.
weather.snowpack=true
weather.snowpack.max_layers=8
```

`inference.device=gpu` uses DirectML on the `-windows` build and CUDA on the `-cuda` build; the CPU build uses `auto`.
`inference.offload_models` is `false` by default in this fork; set it to `true` only if you are short of VRAM.
`weather.regional` was added by this fork, as were `indoor.enabled` (rooms have their own temperature; `false`
turns it off), `indoor.max_room_blocks` (largest room in air blocks, default 2048) and `indoor.entities` (players and
animals warm rooms), and the `body.*` and `wind_hazards.*` keys (see the Body Temperature and Wind Hazards wiki pages).

If a GPU session fails during play, the mod falls back to the CPU for that model instead of crashing.

---

## Known limitations and experimental features

- **Existing worlds are only partly protected from updates.** Terrain shape and rivers are versioned; biomes, rock,
  ores, trees and decorations are not. Several decoration fixes already apply to all worlds and can leave a seam
  between old and new chunks:
  - dunes lift plants instead of leaving pits, and dune fields were smoothed (they used to leave one-block sand pillars
    and pits far from the origin);
  - no trees on steep bare rock;
  - a river fix ("no single blocks standing out of the water") changed terrain version 4 rivers in place after version
    4 had shipped, so a version 4 world created with a build from the early hours (UTC) of 6 December 2026 can show
    seams along rivers.

  Worlds from the plain 26.2 port or from builds of this fork before 6 December 2026 do not match at all; see
  [Existing worlds](#existing-worlds).
- **Scales 7 and 8 are experimental.** The lowered sea level touches many vanilla systems; expect odd cases
  (structures, mob spawning heights, other mods that assume sea level 63).
- **Shader clouds are work in progress.** The weather-to-shader link and the pack installer are stable, but the look of
  the clouds is still being tuned and changes between builds; a build from the tip of the development branch can have
  unfinished clouds. Only Photon v1.4 has been tested for patching; each patch step is applied only if the code it
  expects is found, and `shaders/td_weather_patch.txt` in the patched pack lists what was applied.
- **Rivers (terrain version 4) are still being refined.** Fixes in progress (river courses through lakes, confluences,
  small streams cutting less) change river output; the intent is to release them as a new terrain version so that
  existing worlds keep the rivers they were created with.
- **Wind on exposed summits and in canyons can read unrealistically high** (for example well over 150 km/h on an alpine
  scree slope).
- **Seasons are a first version.** The model's temperature seasonality hardly tells oceanic from continental climates of
  the same mean temperature, so a dry-ish temperate place gets central-European winters (around 0 °C, some snow) and
  the coldest interiors stop near −25 °C in January; monsoons peak in July rather than before the rains; monsoon and
  desert rain totals can run up to about 10 % above the climate's. Leaf colours do not change with the seasons.
- The weather simulation radius is fixed at about 300 km. Some `weather.*` configuration keys exist in the code for
  features still in development and have no effect yet; they are not in the bundled config file.
- Regional weather, the weather display and the shader weather need the mod on the server; on a server without it you
  get vanilla weather and the packs draw their own.
- Worlds from the 1.21.x mod cannot be opened on 26.2.
- The CPU build is very slow except on Apple Silicon.
- This fork has had much less real-world testing than the official mod: it has been play-tested by one maintainer, mostly
  with the Windows (DirectML) build, at world scale 8, with Iris and the patched Photon pack. The default scales 2-6
  and the standalone shader pack have been exercised less.

## Common issues

**A dynamic link library (DLL) initialization routine failed**

This can happen with some Java builds. Use an up-to-date **Java 25** runtime (Minecraft 26.2 requires Java 25 anyway).

**LoadLibrary failed with error 126** *(CUDA build only)*

Usually an incomplete CUDA or cuDNN installation. See [CUDA_INSTALL.md](CUDA_INSTALL.md).

**java.lang.IllegalStateException: Failed to load terrain-diffusion models**

Usually out of memory (the log says so). The models need about 2.8 GB of free RAM outside Minecraft's memory allocation, so
close other programs or lower the allocation if it takes most of the RAM. With `inference.offload_models=true` they also
need about 1.1 GB inside the allocation.

**"No GPU provider available" or crashes after a while on the Windows build**

Check that `inference.offload_models=false` in `config/terrain-diffusion-mc.properties` (delete an old config file from
1.21.x so it is recreated).

**The patched Photon pack does not show the weather clouds**

Check that *Weather in Shader Packs* is on, that you picked the `+ TD Weather` copy (or the standalone pack) rather than
the original, and that you are in a Terrain Diffusion world whose server runs the mod. See [SHADERS.md](SHADERS.md).

**Reporting problems with this fork**

Report problems with this fork to this fork, not upstream. The issue tracker of
[this repository](https://github.com/SubClocker/terrain-diffusion_Unofficial-26.2-Modernisation) is not switched on
yet; it will be linked here once it is.

---

## Building from source

Requirements: JDK 25. The Gradle wrapper (Gradle 9.5.1) and Fabric Loom (1.17-SNAPSHOT) are fetched automatically. An
internet connection is needed during the build: to fetch the pinned model manifest metadata from Hugging Face, and the
Iris, Distant Horizons and JourneyMap compile dependencies from the Modrinth Maven repository.

```sh
./gradlew build -PuseDml=true    # Windows (DirectML), the default
./gradlew build -PuseCuda=true   # CUDA
./gradlew build -PuseCpu=true    # CPU (also handles macOS/CoreML)
./gradlew buildAll               # all three
```

The `-windows` build needs `libs/onnxruntime-dml.jar`, which is included in the repository. To build it yourself, see
[Building onnxruntime with DirectML](#building-onnxruntime-with-directml).

The biome data pack (biomes, features, surface rules, tags, translations) and the Java `TDBiome` enum are generated.
Edit the Python sources in `tools/worldgen/` (`biomes.py`, `variants.py`, `surface.py`, ...), not the JSON files, then
run (Python 3, standard library only):

```sh
python3 tools/worldgen/generate.py
```

The generator rewrites everything it produced, checks that every referenced feature exists, that each feature is in
exactly one generation step, and writes one global feature order. The wind sounds are generated by
`scripts/generate_wind_sounds.py`, the thunder by `scripts/generate_thunder_sounds.py` and the positional ambient
sounds by `scripts/generate_ambient_sounds.py`; they need Python 3.9+, numpy and an `ffmpeg` binary with libvorbis.

### Building onnxruntime with DirectML

**Requirements**

- [Windows 10 SDK (10.0.17134.0)](https://developer.microsoft.com/en-us/windows/downloads/sdk-archive/index-legacy), for Windows 10 version 1803 or newer
- Visual Studio 2017 toolchain: install *Desktop development with C++* from the VS Installer
- Visual Studio 2022 toolchain: same as above
- Python 3.10+: [https://python.org/](https://python.org/)
- CMake 3.28 or higher

Keep both VS toolchains up to date. Full details in the [ONNX Runtime build docs](https://onnxruntime.ai/docs/build/inferencing.html) and the [DirectML EP requirements](https://onnxruntime.ai/docs/execution-providers/DirectML-ExecutionProvider.html#build).

**Steps**

Run all commands from the **Developer Command Prompt for VS 2022**.

```bat
git clone --recursive https://github.com/Microsoft/onnxruntime.git
cd onnxruntime
.\build.bat --config RelWithDebInfo --build_shared_lib --parallel --compile_no_warning_as_error --skip_submodule_sync --use_dml --build_java --build
```

The built jar appears in `java/build/`. Rename it to `onnxruntime-dml.jar` and place it in `libs/` in this repository.

### Note for mod developers

The model outputs elevation and four climate variables; everything after that (biomes, surface, rivers, weather) is
ordinary code. The original author's invitation still stands: the terrain diversity far outpaces the biome diversity,
and the biome classifier is the most direct way to improve the result. In upstream it is a
[250-line file](https://github.com/xandergos/terrain-diffusion-mc/blob/master/src/main/java/com/github/xandergos/terraindiffusionmc/pipeline/BiomeClassifier.java);
in this fork it is `pipeline/BiomeClassifier.java` (about 770 lines, with `LandformMetrics` and the generated `TDBiome`
enum) plus the Python generator in `tools/worldgen/`, documented in [BIOMES.md](BIOMES.md). Shader pack authors can read
the weather through `include/td/td_weather.glsl` (see [SHADERS.md](SHADERS.md#for-shader-pack-authors)).

---

## AI-assisted development

**This fork was written by AI coding assistants.** You should know that before you install it.

- **The Minecraft 26.2 port** (the `master` branch, by GGY6061) was made with "GLM 5.2 assistance, iterative debugging
  against the live 26.2 jar", in the words of [PATCH_NOTES.md](PATCH_NOTES.md).
- **Everything added on top of the 26.2 port** (everything marked *(fork)* above): all the code, the Python data-pack
  generator, the shaders and these documents were written by **Claude Code** (Claude Opus 5.5, Anthropic's AI coding
  assistant), at the maintainer's direction. Every such commit is authored "Claude" in the Git history.

The maintainer directs the work and tests it: chooses what to build, sets the requirements, plays the builds in a test
world, reports what looks wrong (with the coordinates where it happens), and decides what is kept. Larger features (the
biome catalogue, the river network, the weather physics) were planned with the maintainer before coding.

How the work was checked, as far as it goes:
- changes were compiled with the 26.2 toolchain during development (there is no automatic gate that enforces this);
- the data-pack generator (`tools/worldgen/generate.py`) validates its own output: every referenced feature exists,
  each feature is in exactly one generation step, and there is one global feature order. Anyone can rerun this;
- during development the assistant also ran these checks, with tools that are not part of this repository: the
  generated data pack was loaded headlessly through Minecraft 26.2's own registry loader (all registries load, the
  feature order is acyclic, the world preset decodes), and the patched shader packs were run through Iris's
  preprocessor and parser and compiled with glslang;
- the biome classifier and tree densities were calibrated against real model output and simulations;
- builds are then play-tested in game.

What this does **not** give you: there is no automated test suite, no continuous integration, no independent code
review, and testing has been done by one person on a small set of hardware. Worldgen changes were meant to be gated by
terrain version so that existing worlds keep their terrain, but only terrain shape and rivers are; several decoration
fixes (dunes, trees on steep rock) apply to all worlds (see
[Known limitations](#known-limitations-and-experimental-features)). AI-written code can contain mistakes that look
plausible; please report anything odd.

---

## Credits and licence

- **Terrain Diffusion** (the research, the model and the original Minecraft mod): **Alexander Goslin
  ([xandergos](https://github.com/xandergos))**. Research: [terrain-diffusion](https://github.com/xandergos/terrain-diffusion);
  mod: [terrain-diffusion-mc](https://github.com/xandergos/terrain-diffusion-mc).
- **Upstream contributors**: performance work (BillGoldenWater), CoreML support on macOS (AirRunner), deepslate
  generation (ThatDamnWittyWhizHard), CUDA on Linux documentation (ayushsucksaf), and the others listed in
  [CONTRIBUTORS.md](CONTRIBUTORS.md) (Joao, batata1-jg) and the upstream history.
- **Minecraft 26.2 port**: [GGY6061](https://github.com/GGY6061/terrain-diffusion_Unofficial-26.2-Modernisation), with
  GLM 5.2 assistance (see [PATCH_NOTES.md](PATCH_NOTES.md)). Migration references: NeoForged primer by
  ChampionAsh5357, Fabric blog posts and porting docs.
- **Modernisation features**: written by Claude Code (Anthropic), directed and play-tested by this fork's maintainer.
- **Inspiration**: this fork's realism features were inspired by the **Still Life** mod and, to some extent, by
  **FT's Geology** mod. No code or assets were taken from either.
- **Meander model**: the river meander-migration model (`hydro/MeanderModel.java`) is a Java implementation of the
  method of [meanderpy](https://github.com/zsylvester/meanderpy) by Zoltán Sylvester (Apache License 2.0), after
  Howard, A.D. and Knutson, T.R. (1984), *Sufficient conditions for river meandering: a simulation approach*, Water
  Resources Research 20(11), and Sylvester, Z., Durkin, P. and Covault, J.A. (2019), *High curvatures drive river
  meandering*, Geology 47(3). It is adapted (fixed reach ends, a valley-floor belt, a recursive upstream convolution)
  and carries meanderpy's notice in its header.
- **Coastline evolution** (wave-shaped sandy coasts: smooth bays, spits, cuspate forelands) re-implements the method of
  the **Coastline Evolution Model** (CEM) of A. Ashton, A. B. Murray and O. Arnoult ("Formation of coastline features
  by large-scale instabilities induced by high-angle waves", Nature 414, 2001) and A. Ashton and A. B. Murray
  ("High-angle wave instability and emergent shoreline shapes", JGR 111, 2006), distributed through CSDMS. No CEM
  code is included. Switch: `worldgen.coastline_evolution` (off by default).
- **Barrier islands** (barrier chains, lagoons, back-barrier marsh and tidal inlets on gentle sandy coasts) use a
  Java port of **BRIE**, the Barrier-Inlet-Environment model of J. H. Nienhuis and J. Lorenzo-Trueba ("Simulating
  barrier island response to sea level rise with the barrier island and inlet environment (BRIE) model v1.0",
  Geoscientific Model Development 12, 2019), translated from the Python version of the model
  ([UNC-CECL/brie](https://github.com/UNC-CECL/brie), MIT licence, copyright 2023 Katherine Anarde), with the barrier
  model of Lorenzo-Trueba and Ashton (2014). Switch: `worldgen.barrier_islands` (off by default). See
  [Barrier Islands](wiki/Barrier-Islands.md).
- **Snowpack**: the depth of the snow comes from a Java translation of **SNOW-17**, the snow accumulation and ablation
  model of the US National Weather Service by Eric A. Anderson (1973, 2006), from the Fortran of
  [NOAA-OWP/snow17](https://github.com/NOAA-OWP/snow17) (Apache License 2.0), with the snow depth of Victor Koren. Snow
  caught by trees after Hedstrom and Pomeroy (1998) and Roesch et al. (2001). Switch: `weather.snowpack` (on by
  default).
- **Photon** is by Benjamin Stott ([sixthsurge](https://github.com/sixthsurge/photon)) and is under
  [its own licence](https://github.com/sixthsurge/photon/blob/main/LICENSE); this fork ships none of its code and only
  patches a copy on your computer.

This project is released under the **MIT License**, copyright (c) 2025 Alexander Goslin; see [LICENSE.txt](LICENSE.txt).
The upstream licence and copyright notice are kept unchanged. Some source files from upstream carry their own licence
headers:
- `pipeline/EDMScheduler.java`: Apache License 2.0, from the TSAIL Team and the Hugging Face Team;
- `pipeline/FastNoiseLite.java`: MIT License, Jordan Peck and contributors;
- `explorer/Colormaps.java`: colour tables from matplotlib, under the matplotlib licence.
- `hydro/MeanderModel.java`: after meanderpy, Copyright (c) Zoltán Sylvester, Apache License 2.0
  (http://www.apache.org/licenses/LICENSE-2.0); changes from meanderpy are described in the file.
- `weather/snow/Snow17.java`: a Java translation of SNOW-17 from [NOAA-OWP/snow17](https://github.com/NOAA-OWP/snow17),
  Apache License 2.0 (http://www.apache.org/licenses/LICENSE-2.0), by Eric Anderson, Victor Koren, Qingyun Duan and Andy
  Wood; changes from the Fortran are described in the file.
- `hydro/DeltaRCM.java`: deltas after [pyDeltaRCM](https://github.com/DeltaRCM/pyDeltaRCM) (MIT License; Moodie et al.
  2021, JOSS; Liang et al. 2015, Earth Surface Dynamics), an independent reduced-complexity rewrite.
- `lem/LandscapeEvolution.java` (optional landscape-evolution pass, `worldgen.landscape_evolution`): a Java
  translation of parts of **Tadpole 2.0** (MIT License, copyright (c) 2017-2026 MITGeomorph; Perron, Kirchner &
  Dietrich 2008, 2009; Perron 2011) and **Landlab** (MIT License, copyright (c) 2013 The Landlab Team; Hobley et al.
  2017, Barnhart et al. 2020: FastscapeEroder, ThresholdEroder, TaylorNonLinearDiffuser, PriorityFloodFlowRouter).
  Methods: Braun & Willett 2013 (implicit stream power), Barnes, Lehman & Mulla 2014 (Priority-Flood), Shobe, Tucker
  & Barnhart 2017 (smooth threshold), Roering, Kirchner & Dietrich 1999 and Ganti et al. 2012 (nonlinear creep),
  Freeman 1991 (multiple flow directions), Campforts et al. 2022 (threshold slopes). Both notices are kept in the
  source header.

The Terrain Diffusion models are downloaded from their original source at first launch and are not part of this
repository.
