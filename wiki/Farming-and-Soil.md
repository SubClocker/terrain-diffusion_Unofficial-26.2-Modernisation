# Farming and Soil

In a Terrain Diffusion overworld crops grow faster or slower depending on **the soil where they are planted** and **the weather around them**: the season's temperature, frost, heat and water. This page explains the rules and the numbers behind them. Everything comes from the mod's code (`farming/` package: `FarmModel` holds every formula and table below). For the weather itself see [[Weather and Climate]]; for the rocks behind the soil see [[Geology]]; for the biomes see [[Biome Catalogue]].

**Contents**
- [At a glance](#at-a-glance)
- [The Farming option](#the-farming-option)
- [Soil quality](#soil-quality)
- [Crop climate](#crop-climate)
- [Frost, heat and water](#frost-heat-and-water)
- [Greenhouses and sheds](#greenhouses-and-sheds)
- [How fast crops grow](#how-fast-crops-grow)
- [Fruit and apples](#fruit-and-apples)
- [Seeing it in game](#seeing-it-in-game)
- [Other mods](#other-mods)
- [Performance and servers](#performance-and-servers)
- [Notes and limitations](#notes-and-limitations)

---

## At a glance

- **Soil**: five classes, *very poor*, *poor*, *average*, *fertile* and *rich*, worked out from the biome, the geology, the slope and fresh water beside the field. Rich: prairie black earths, floodplains, deltas, oases, volcanic ash. Poor: rainforest laterite, boreal podzol, heath, sand, salt, permafrost, steep rocky ground.
- **Climate**: each crop has its own temperature range. The temperature is the server's own seasonal temperature at the crop, so in a Mediterranean climate wheat grows through the mild winter and melons in summer, while in a continental climate nothing grows outdoors in January.
- **Frost slows growth** (Gentle: to a quarter, pausing only below −8 °C; Realistic: paused); in Realistic a hard frost can also set a growing crop back a stage. **Heat** slows cool crops. **Water** comes from wet farmland (water nearby or rain), and dry air slows thirsty crops.
- **Greenhouses** (roof, walls, light) keep every crop at its ideal temperature (within 18-24 °C) all year.
- **Three modes**: Off, Gentle (default) and Realistic, set per world.
- Looking at farmland or a crop shows one line on the weather display: `Soil: rich · Wheat: good ×1.4`.

## The Farming option

Chosen on the world-creation screen (**Customize** → **Terrain Settings** → **Farming**), saved with the world, and changed later with `/td-farming off|gentle|realistic` (operators only).

| Mode | Growth against vanilla | Frost | Heat | Out-of-climate crops |
|---|---|---|---|---|
| **Off** | exactly vanilla | - | - | - |
| **Gentle** (default) | 0.5 to 1.5 times | slows growth to 0.25 while the air is between 0 and −8 °C; pauses it below −8 °C; never harms a crop | slows cool crops a little | grow at about half speed, never stop for good outside hard frost |
| **Realistic** | 0.1 to 2 times | pauses growth at 0 °C and below; a hard frost (below the crop's limit) may set a growing crop back one stage | slows cool crops strongly | barely grow outdoors; fine in a greenhouse |

**Existing worlds** (made before the option existed) and worlds with no saved settings use **Gentle**. Dedicated servers create new worlds with Gentle, as with the other options. In an existing world this changes how crops grow (in cold regions outdoor crops slow down in frosty weather); run `/td-farming off` to keep vanilla growth.

## Soil quality

Soil is a score from 0 to 1, shown as a class:

| Score | under 0.2 | 0.2-0.4 | 0.4-0.6 | 0.6-0.8 | 0.8 and up |
|---|---|---|---|---|---|
| Class | very poor | poor | average | fertile | rich |

Nothing is stored: the score is worked out from the world when a crop needs it, at the centre of its 8×8-block patch (so the whole patch gets the same score), and kept for 10 minutes. It is the sum of:

**1. The biome's soil.** Each of the mod's biomes has a base value from the real soils it stands for. Some examples:

| Base | Biomes (examples) | Why |
|---|---|---|
| 0.95 | Tallgrass Prairie | mollisols, the classic black earth |
| 0.90 | Prairie Potholes, Riparian Forest | black earth; fresh alluvium |
| 0.85 | Mixed-Grass Prairie, Bottomland Hardwood Forest | |
| 0.80 | Flooded Grassland (Pampas), Cold Steppe | chernozem |
| 0.75 | Aspen Parkland, Desert Palm Oasis | |
| 0.70 | Shortgrass Prairie, Wet Meadow, Freshwater Marsh, Reed Bed, Oak Savanna | |
| 0.60 | Shrub-Steppe (loess), Basalt / Ash Plains (andosols), Alluvial Fan, Kipuka Forest | |
| 0.55 | Temperate Deciduous Forest, Old-Growth Beech Forest, Renosterveld | alfisols: average |
| 0.40-0.50 | Mediterranean Woodland, Redwood Rainforest, Monsoon Forest, savannas, Subtropical Evergreen Forest | |
| 0.25-0.35 | chaparral, montane conifer forest, Mallee, Kauri Forest, Mangrove Forest, Saline Steppe | old, acid or salty soils |
| 0.20 | Tropical Moist Forest, Boreal Forest, Heathland, Peat Bog, Fynbos, Salt Marsh | laterite, podzol, acid peat, quartz sand |
| 0.10-0.15 | Hot and Cold Desert, Tussock Tundra, Lichen Woodland, Badlands, Limestone Pavement | aridisols, permafrost, bare rock |
| 0-0.05 | Kerangas (white-sand podzol), Hamada, beaches and dunes, scree, glaciers, ice, Polar Desert, Salt Flats | |

Biomes not listed take their group's value (steppe and plains 0.70, wetlands 0.55, forests and Mediterranean 0.45, savanna and transitional 0.40, temperate rainforest 0.40, azonal 0.35, desert 0.15, tundra 0.10, polar 0). Biomes of vanilla or other mods are scored from the annual climate: about 0.15 in deserts, 0.75 in temperate climates with enough rain, around 0.5 in the wet tropics, 0.15 in the cold.

**2. Geology** ([[Geology]] provinces):

| Province | Soil |
|---|---|
| Volcanic | +0.15 (andosols) |
| Soft sediment | +0.10 (loess and marls) |
| Limestone | +0.05 (calcareous, good pH) |
| Ordinary | 0 |
| Sandstone, Granite | −0.10 (sandy, acid) |

Volcanically active ground (geothermal areas) adds another +0.05. On very poor biomes (base 0.1 or less) only half of this applies.

**3. A river or lake beside the field.** If a natural river or lake (water source blocks, not in a sea, beach or sea-cliff biome) lies within 12 blocks and at most 3 blocks below the field, the field is on a **floodplain**: +0.25. In a wetland near sea level (and in reed beds and marshes) it is a **delta**: +0.30. In a desert, or a very dry, very poor place, it is an **oasis**: +0.40. "Natural" means the terrain's own hydrology put the water there (its river and lake map, where that is in memory); otherwise water at least two blocks deep at two of the sampled points counts. **Irrigation ditches and a farm's water holes do not count**, so irrigating a desert field does not make it an oasis. Irrigation (vanilla's 4-block rule) is a different thing: it keeps farmland wet, see [water](#frost-heat-and-water).

**4. Slope.** The natural ground around the field (soil, sand, gravel and stone, three blocks either side) is measured: flat to a rise of 1 in 4 costs nothing, a rise of 0.6 costs −0.15, steeper than 0.8 (about 39°) −0.30. Terracing a hillside removes the penalty. Walls, roofs and glass do not count as slope.

**5. Caps.** Where the annual mean temperature at the field is −2 °C or lower (**permafrost**) the score is at most 0.15. **Saline** biomes (Salt Flats, Saline Steppe, Takyr, Salt Marsh, Tidal Mudflats, Gypsum Dunes, Mangrove and Nipa Palm Swamp) stay at most 0.25, whatever water is near.

**6. Bone meal.** Using bone meal on **bare farmland** (nothing planted) works it into the soil: +0.08 per use, up to three times (+0.24, enough to lift poor soil to average) per block. The weather display shows the level, e.g. `Soil: poor (worked 2/3)`. This is remembered per block, for good (saved with the chunk). On a planted crop bone meal does what it always does. Spectators, adventure mode and spawn protection stop it as they stop vanilla's bone meal.

**What soil does.** The soil multiplies growth: average soil (0.5) gives exactly 1. Gentle: 0.85 (score 0) to 1.15 (score 1). Realistic: 0.70 to 1.30, so poor soil slows crops but does not cripple them.

**Crops without soil.** Cocoa grows on jungle logs, so soil does not matter to it (the display shows no soil for a cocoa pod). Sweet berries are a wild shrub of acid podzols and heaths: soil counts half as much for them.

## Crop climate

Each crop grows between a **base** and a **maximum** temperature, fully from **optimum low** to **optimum high**, judged on the **day's mean** air temperature at the crop (which includes the season, warm and cold spells and the height above sea level, but not the day-night swing). Between base and optimum, and between optimum and maximum, the response is a straight line.

| Crop | Base | Optimum | Max | Hard frost from (Realistic) | Heat stress from | Water need | Notes |
|---|---|---|---|---|---|---|---|
| Wheat | 0 | 15-23 | 34 | −12 °C (hardy, winter wheat) | 32 | low | grows in Mediterranean winters |
| Potatoes | 5 | 14-21 | 29 | −2 °C | 30 | high | tubers fail in heat |
| Carrots | 4 | 16-24 | 31 | −6 °C | 31 | mid | |
| Beetroot | 4 | 16-25 | 32 | −4 °C | 32 | mid | |
| Melon | 12 | 24-32 | 40 | 0 °C (tender) | 40 | mid | summer crop |
| Pumpkin | 10 | 20-28 | 36 | −1 °C | 35 | mid | |
| Cocoa | 16 | 22-30 | 36 | 0 °C | 38 | very high | also needs humid air; tropical only |
| Sweet berries | 3 | 12-22 | 30 | never (dormant in frost) | 31 | mid | boreal and temperate shrub |
| Torchflower | 6 | 18-26 | 34 | −3 °C | 34 | mid | |
| Pitcher plant | 8 | 18-28 | 36 | (pause only) | 36 | mid | |
| Other mods' crops | 5 | 15-25 | 33 | −3 °C | 33 | mid | |

Nether wart and saplings are not affected.

## Frost, heat and water

These use the **air temperature now** (with the day-night swing), so frost comes on clear nights.

- **Frost** (air at 0 °C or below, outside a greenhouse): Gentle slows growth to 0.25 down to −8 °C and pauses it below; Realistic pauses it. Sweet berries just sit dormant.
- **Hard frost** (Realistic only, air at or below the crop's limit in the table, in the open; under a roof only below −6 °C): on each random tick there is a 15 % chance a **growing** crop loses one growth stage. Ripe crops (fully grown wheat, a fully grown stem, a bush with ripe berries, a ripe pod) wait for the harvest untouched, and a crop never goes below the first stage and is never destroyed. At the default random tick speed a crop is ticked about once a minute, so a freezing night costs a tender crop about one stage. Beetroot and torchflowers skip a third of their random ticks, so they take two thirds of the damage. The display says *hard frost, losing growth* while this can happen.
- **Heat** (air at or above the crop's heat limit, outside a greenhouse): the climate part is multiplied by 0.7 (Gentle) or 0.3 (Realistic).
- **Water.** On farmland:
  - **Wet farmland** (vanilla's moisture above 0: water within 4 blocks, or rain falling on it) counts as watered. Only very dry, hot air (high vapour pressure deficit) stresses thirsty crops a little.
  - **Dry farmland** is already much slower in vanilla; on top of that thirsty crops lose only a little more (20-50 % of their water need).
  - Off farmland (sweet berries on grass, cocoa on jungle logs) the climate's yearly rainfall against evaporation, the rain of the last minutes and the humidity decide. Cocoa also needs humid air (relative humidity about 60-70 % and up).
  - The water factor never falls below 0.7 (Gentle) or 0.15 (Realistic).

## Greenhouses and sheds

- **Room** (indoor temperature on, the default): a crop in a closed room grows at **the room's own temperature** ([[Indoor Temperature]]). That depends on its walls, heating, sun through glass and the ground. Growth uses the room's day mean; frost and heat use its air now. A heated barn or a sunny glasshouse is warm, an unheated one in winter is cold, and frost below 0 °C counts as in a shed. Crops in a room are watered and the air is humid. A glazed room shows as a greenhouse in the crop line, any other room as under a roof. A crop whose air reaches the open sky, or that stands in a space too big to be a room (over 2048 air blocks, or more than 33 blocks long or 17 tall), is never in a greenhouse: a roof over it makes a shed, so a big hall is never better than a measured room. A closed glasshouse on a sunny summer noon gets too hot for crops; open trapdoors in its roof vent it. The greenhouse rule below applies only when indoor temperature is off.
- **Greenhouse**: a roof within 16 blocks above the crop (glass counts; leaves do not), walls or other solid blocks within 24 blocks on at least three of the four sides (at crop height or one above; glass, panes, doors, fences and walls count), and light level 9 or more (which crops need to grow anyway). Inside, the temperature is held at **each crop's ideal range within 18-24 °C** (18-23 °C for wheat, 22-24 °C for cocoa, 24 °C for melons), with no frost, no hard frost and no heat stress, humid air, and cocoa and sweet berries watered. Every crop grows at its best there. Farmland still needs water: rain does not fall indoors, so irrigate. Lit caves and underground farms count as greenhouses too.
- **Shed** (a roof but open sides, or a greenhouse not closed within 24 blocks): a roof never adds heat. In the cold the night is up to 3 °C milder (not above 5 °C) and the day's mean up to 1 °C warmer (not above the crop's optimum); on hot afternoons the shade takes 1.5 °C off (not below 25 °C). There is no hard frost above −6 °C. The display adds *(roof only)* so you can tell a shed from a greenhouse.
- A new greenhouse is recognised within five minutes (`/td-farming` checks at once).

## How fast crops grow

Vanilla grows a crop on a random tick with a certain chance. The mod multiplies that chance by **m**:

- `c` = climate quality, 0 to 1: temperature response × water × heat factor
- **Gentle**: `m = soil × (0.6 + 0.6 c)`, kept between 0.5 and 1.5
- **Realistic**: `m = soil × (0.1 + 1.3 c)`, kept between 0.1 and 2
- frost: Gentle `m = 0.25` down to −8 °C, `m = 0` (paused) below; Realistic `m = 0` (paused)

Some results, average soil on wet farmland (sweet berries and cocoa on their own ground), at the warmest hour (day and night flags: **P** frost pause at night, **D** hard frost possible at night):

| Realistic | Wheat | Potatoes | Carrots | Beetroot | Melon | Pumpkin | Cocoa | Berries |
|---|---|---|---|---|---|---|---|---|
| Mediterranean, July (24.5 °C) | 1.18 | 0.30 | 1.24 | 1.34 | 1.34 | 1.32 | 0.30 | 0.80 |
| Mediterranean, January (9.5 °C) | 0.92 | 0.75 | 0.70 | 0.70 | 0.10 | 0.10 | 0.10 | 0.92 |
| Continental, January (−5 °C) | P | P D | P D | P D | P D | P D | P D | P |
| Continental, July (21 °C) | 1.40 | 1.40 | 1.40 | 1.40 | 1.07 | 1.40 | 0.66 | 1.25 |
| Tropical (26.5 °C) | 0.99 | 0.22 | 0.35 | 1.12 | 1.40 | 1.40 | 1.40 | 0.27 |
| Boreal, July (15 °C) | 1.40 | 1.40 | 1.29 | 1.29 | 0.42 | 0.75 | 0.10 | 1.28 |
| Temperate, May (13 °C) | 1.23 | 1.26 | 1.07 | 1.07 | 0.21 | 0.49 | 0.10 | 1.29 |
| Boreal, January, **greenhouse** | 1.40 | 1.40 | 1.40 | 1.40 | 1.40 | 1.40 | 1.40 | 1.40 |
| Mediterranean, July, **roof only** | 1.19 | 0.79 | 1.25 | 1.35 | 1.35 | 1.34 | 0.30 | 0.81 |

In Gentle the same places give 0.6 to 1.2 (continental January: 0.25 by day, paused on nights below −8 °C). Rich soil raises Realistic values by up to 30 %, very poor soil lowers them by up to 30 %. In its home biome cocoa is not held back by the rainforest's poor soil (it grows on logs), and sweet berries lose only a little in boreal podzol (1.16 instead of 1.28).

### What grows where

Outdoors, average soil, Realistic (Gentle is milder: nothing below 0.5 outside frost):

| Climate | Grows well | Slow | Barely (use a greenhouse) |
|---|---|---|---|
| Tropical lowlands | melons, pumpkins, cocoa, beetroot, torchflowers, pitcher plants; wheat at vanilla speed | carrots | potatoes, sweet berries (too hot) |
| Mediterranean summer | wheat, carrots, beetroot, melons, pumpkins | sweet berries | potatoes (too hot), cocoa (too dry) |
| Mediterranean winter | wheat, sweet berries, potatoes, carrots, beetroot | | melons, pumpkins, cocoa (too cold) |
| Temperate and continental summer | all but cocoa | melons in cool summers | cocoa |
| Continental and boreal winter | nothing outdoors (frost) | | everything: greenhouse |
| Boreal summer | wheat, potatoes, carrots, beetroot, sweet berries | pumpkins | melons, cocoa (too cold) |
| Spring and autumn (13 °C) | wheat, potatoes, sweet berries, carrots, beetroot | pumpkins | melons, cocoa |

## Fruit and apples

- **Melons and pumpkins**: the stem places its fruit with the same roll as its growth, so fruit comes at the same rate as the climate allows.
- **Sweet berries and cocoa** follow their rows in the tables above.
- **Apples** (from oak and dark oak leaves): apple trees need a winter chill (coldest month below about 4-13 °C), a warm summer (warmest month 16-28 °C), a growing season long enough to ripen the fruit (annual mean above about −3 to 5 °C) and winters that do not kill them (coldest month above about −22 to −30 °C). Where all of that holds, leaves drop apples up to 1.5 times as often (Gentle) or twice as often (Realistic); in the tropics only half as often (Gentle) or a tenth (Realistic); in the boreal belt about 0.6 (Gentle) or 0.4 (Realistic). Greenhouses and soil do not change apples.

## Seeing it in game

- **Weather display**: while the crosshair is on farmland or a crop within reach, one green line is added, e.g. `Soil: rich · Wheat: good ×1.4`, `Soil: poor · Potatoes: too hot ×0.3`, `Soil: average · Melon: frost, paused`, `Soil: fertile · Carrots: good ×1.4 (greenhouse)`. The number is the growth rate against vanilla. Verdicts: *good*, *fair*, *slow*, *too cold*, *too hot*, *too dry*, *frost risk*, *frost, slowed*, *frost, paused*, *hard frost, losing growth*. *(greenhouse)* or *(roof only)* tells you which shelter counts; on bare farmland worked with bone meal the soil shows its level, e.g. `Soil: poor (worked 2/3)`. Cocoa shows no soil (it grows on a log). The line shows only while the weather display does (see [[HUD Settings and Maps]]).
- **`/td-farming`**: the mode, and for the block you look at the soil score and class, floodplain, delta, oasis, permafrost or saline, the crop's verdict, its growth rate, the day's mean and the air temperature, the temperature and water parts in percent, and whether it is in a greenhouse or under a roof.

## Other mods

- **Serene Seasons** (`sereneseasons`) or **Fabric Seasons** (`seasons`): these mods set crop growth by season themselves. With either installed, the mod leaves crop climate to them and applies only the soil part (and no apple changes). This is logged once at server start.
- **Other mods' crops**: crops built on vanilla's crop or stem blocks get the generic row of the crop table. Crops with their own growth code are not affected.
- See [[Compatibility]].

## Performance and servers

- A random tick costs a few cache lookups: the climate per 16-block section (5 seconds), the soil per 8×8 patch (10 minutes) and the greenhouse check per block (5 minutes). Nothing loads or generates chunks; only loaded chunks are read.
- Everything runs on the server thread. Where the climate is not known yet (a freshly loaded region), crops grow as in vanilla until it is.
- **Crop climate needs regional weather.** Without it (`weather.regional=false`) only the soil part applies: no seasons, frost or greenhouses for crops.
- The server sends the HUD line only to players who have the mod, and only when it changes.
- Only the overworld of a Terrain Diffusion world is affected.

## Notes and limitations

- In Gentle a place where the air stays below −8 °C (ice caps, the highest peaks in winter) pauses crops outdoors; use a greenhouse there.
- The pitcher plant only pauses in frost (it is two blocks tall); it is never set back.
- Bees, pollination and crop diseases are not modelled.
- The soil of a patch is kept for 10 minutes, so new terraces beside a field count after that.
- The farming growth hooks are optional: if another mod replaces a crop's random tick, that crop simply grows as that mod says (nothing crashes).
