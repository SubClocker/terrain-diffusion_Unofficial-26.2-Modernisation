# Terrain and Scales

How a Terrain Diffusion world gets its shape: the diffusion model, how its output becomes blocks, the eight world
scales, the options on the world creation screen, steep rocky slopes, smooth coastlines and why caves stay underground.

Contents:
- [Where the terrain comes from](#where-the-terrain-comes-from)
- [From metres to blocks](#from-metres-to-blocks)
- [World scales](#world-scales)
- [Scales 7 and 8: the lowered sea](#scales-7-and-8-the-lowered-sea)
- [1:1 worlds (test)](#11-worlds-test)
- [World creation options](#world-creation-options)
- [Terrain versions and decor versions](#terrain-versions-and-decor-versions)
- [Smooth coastlines](#smooth-coastlines)
- [Wave-shaped coasts](#wave-shaped-coasts)
- [Steep surfaces and rocky slopes](#steep-surfaces-and-rocky-slopes)
- [Caves kept off the surface](#caves-kept-off-the-surface)
- [Spawn point](#spawn-point)
- [Performance notes](#performance-notes)

Related pages: [[Hills and Cliffs]] · [[Rivers and Lakes]] · [[Geology]] · [[Caves]] · [[Biome Selection]] · [[Biome Catalogue]]

---

## Where the terrain comes from

The shape of the land is not made from Minecraft's noise. It comes from **Terrain Diffusion**, a diffusion model that
runs on your GPU (or CPU) while you play.

- The model produces, for an effectively endless world, the **elevation** and **four climate variables**: mean
  temperature, temperature seasonality, annual precipitation and precipitation seasonality.
- Its native grid is **30 m per pixel**. Everything else (blocks, biomes, rivers) is ordinary code built on top of
  that grid.
- It runs in three stages: a coarse stage (20 solver steps), a latent stage (2 steps) and a decoder (1 step). The
  coarse stage is guided by large-scale climate maps made from noise whose values are matched to real-world climate
  and elevation statistics, so every seed gives different continents with realistic climates.
- On new planets with [[Plate Tectonics]] the coarse stage does not draw the elevation: land and sea floor (7.7 km cells) come
  from the plates and their erosion and are given to it at every solver step; it draws the climate to match, and the later
  stages draw the ground inside the cells.
- The world is generated in square **tiles** (256 x 256 blocks by default, see `tile_size` below) as you explore. A
  tile is a pure function of its position, the world scale and the seed, so the same world gives the same terrain in
  every session.
  Between a processor and a graphics card, or two different cards, the same seed can differ by single blocks: they round
  differently.
- The models (about 2.3 GB) are downloaded on the first launch.

The overworld's vanilla terrain noise is switched off entirely: the only thing deciding where ground stands is the
model's elevation. There are no vanilla noise caves and no aquifers (see [Caves](#caves-kept-off-the-surface)).

## From metres to blocks

### Land

Above sea level the conversion is linear: **one block = 30 / scale metres**. A 1000 m hill is 33 blocks above the sea
at scale 1 and 266 blocks above it at scale 8.

### Sea floor

The deepest ocean is 11 km deep, and the bottom of the world lies only 128 blocks under the sea, so the depth has to be
flattened. Near the coast, where you see it, it isn't: **down to 75 m the sea is as deep as it really is** at scales 3 to 8.
From there on the floor falls more and more gently than it should, without a step.
In a 1:1 world (1 block = 1 metre) the sea has its true depth everywhere, and nothing of this applies.

| Real depth | Scales 1 and 2 | Scale 3 | Scale 4 | Scale 6 | Scale 8 |
|---|---|---|---|---|---|
| 10 m | 1 | 1 | 1 | 2 | 3 |
| 20 m | 2 | 2 | 3 | 4 | 5 |
| 30 m | 3 | 3 | 4 | 6 | 8 |
| 50 m | 5 | 5 | 7 | 10 | 13 |
| 75 m | 6 | 8 | 10 | 15 | 20 |
| 100 m | 7 | 10 | 13 | 20 | 26 |
| 200 m | 11 | 14 | 18 | 25 | 32 |
| 1000 m | 29 | 30 | 33 | 37 | 41 |
| 4000 m | 60 | 61 | 61 | 62 | 63 |
| 11 000 m | 102 | 102 | 102 | 102 | 102 |

(Blocks of depth, rounded; the water is a block more, as its top block lies at sea level.) At scales 1 and 2 blocks are so large that
the flattened sea is already deeper than the true one near the coast, and they keep it; at scales 3 and 4 that is so for the first 37 m
and 9 m. The price at scale 8: between 200 m and 2,000 m the floor falls only half to two thirds as steeply as in older worlds, so the
slope down to the deep sea looks flatter.

A chunk of shallow sea holds up to three times as much water as before at scale 8, and takes about 1 % longer to build (its blocks and
light, measured on made-up ground). That is without plants on the sea floor; what kelp and seagrass add on a deeper floor isn't measured.

Worlds made before keep their floor, which is flattened everywhere, as at scales 1 and 2. So do new worlds with
`worldgen.true_sea_depth=false`.

### Upsampling and slope detail

At scale 1 one block is one model pixel. At higher scales each model pixel covers `scale x scale` blocks, and the
elevation between pixels is interpolated:

- worlds created with terrain version 2 or newer use smooth **bicubic** (Catmull-Rom) interpolation;
- worlds from terrain version 1 keep **bilinear** interpolation, which shows steps one model pixel long along
  coastlines and lake shores.

From scale 3 up, new worlds then shape the hills and cliffs between the pixels with models of soil creep, running water
and rock strength on that ground: convex hilltops, spurs and valleys, cliffs on the hard beds and benches on the soft
ones. See [[Hills and Cliffs]].

At scale 2, in older worlds and with `worldgen.hill_relief=false`, steep ground gets a little noise instead: two layers
with wavelengths of roughly 24 and 6 blocks and amplitudes of 100 / scale and 70 / scale metres, weighted by how steep
the ground is (flat ground gets none). Land is never pushed below the sea by it in version 2+ worlds.

Ground that lay under ice in the last glacial maximum also gets glacial landforms: fjords, moraines,
drumlins, hummocky moraine, kettles and erratic boulders. See [[Glacial Landforms]].

### The top of the world

Minecraft allows a world at most 4064 blocks tall with its top at Y 2031. Where the model's highest terrain (10 km)
would not fit, heights are compressed smoothly into the top 96 blocks below the build limit instead of being cut off
flat, so the highest peaks approach the limit but never pass it. Of the eight scales only **scale 6** needs this; all
the others stay exactly linear.

## World scales

One block represents **30 / scale metres**. Scale 2 is the default.

| Scale | Metres per block | Sea level | World height (Y) | Notes |
|---|---|---|---|---|
| 1 | 30 | 63 | -64 to 399 | compressed, small worlds |
| 2 (default) | 15 | 63 | -64 to 735 | good balance |
| 3 | 10 | 63 | -64 to 1071 | |
| 4 | 7.5 | 63 | -64 to 1407 | |
| 5 | 6 | 63 | -64 to 1743 | |
| 6 | 5 | 63 | -64 to 2031 | full build height, soft cap at the top |
| 7 | 4.29 | **-320** | -448 to 2031 | experimental, lowered sea |
| 8 | 3.75 | **-656** | -784 to 2031 | experimental, lowered sea |

### How high real mountains end up

The Y level of land at a given real elevation (above sea level), worked out from the conversion above:

| Scale | 1000 m | 2000 m | 4000 m | 6000 m | 8000 m | 10 000 m |
|---|---|---|---|---|---|---|
| 1 | 96 | 129 | 196 | 263 | 329 | 396 |
| 2 | 129 | 196 | 329 | 463 | 596 | 729 |
| 3 | 163 | 263 | 463 | 663 | 863 | 1063 |
| 4 | 196 | 329 | 596 | 863 | 1129 | 1396 |
| 5 | 229 | 396 | 729 | 1063 | 1396 | 1729 |
| 6 | 263 | 463 | 863 | 1263 | 1663 | 2016 (capped) |
| 7 | -87 | 146 | 613 | 1080 | 1546 | 2013 |
| 8 | -390 | -123 | 410 | 944 | 1477 | 2010 |

At scales 7 and 8 most lowland lies at negative Y. That is normal: the sea is lower, and everything is measured from it.

### Sizes in blocks

Horizontal distances scale the same way. Some useful sizes:

| | Real size | Scale 1 | Scale 2 | Scale 4 | Scale 8 |
|---|---|---|---|---|---|
| One model pixel | 30 m | 1 block | 2 blocks | 4 blocks | 8 blocks |
| Geological province (about) | 22 km | 733 | 1467 | 2933 | 5867 |
| Drainage cell of the river network | 7.68 km | 256 | 512 | 1024 | 2048 |
| 1 km | 1 km | 33 | 67 | 133 | 267 |

### Choosing a scale

- **Lower scales** run the model more often per block explored (more GPU load); scale 1 gives smaller, compressed worlds.
- **Higher scales** make the world taller and features wider in blocks (more CPU load for chunk generation).
- Most modern GPUs are held back by the CPU around scale 2 or 3.
- Rock layers, river widths and other things measured in real metres keep their real size at every scale, so they
  are more blocks thick or wide at higher scales (see [[Geology]] and [[Rivers and Lakes]]).

## Scales 7 and 8: the lowered sea

Above Y 63 there are only 1968 blocks to the build limit. At scales 7 and 8, 10 km of relief needs more than that, so
these worlds **lower the sea level** (to -320 and -656) instead of compressing the mountains. The bottom of the world
stays 128 blocks below the sea, as in vanilla.

To keep the rest of the game working with a sea that is not at Y 63:

- **Underground features keep their depth below the sea.** Every height that vanilla places at an absolute Y (ore
  bands, caves and canyons, deepslate, geodes, dungeons, ancient cities, trial chambers) is moved down by
  `sea level - 63`. At scales 1 to 6 the shift is zero and nothing changes.
- **Water fills only up to the sea**, and lava only the lowest 10 blocks of the world. (Vanilla would otherwise fill
  every open space below Y -54 with lava, which would turn the deep ocean into lava.)
- **Ocean monuments** are moved down with the sea, and stay there when the structure is reloaded.
- **The dark lower sky** (which vanilla shows when the camera is below Y 63) follows the lowered sea, so standing on a
  lowland does not show a black sky below the horizon.

Scales 7 and 8 are **experimental**. The lowered sea touches many vanilla systems; expect odd cases with structures,
mob spawning heights and other mods that assume a sea level of 63.

## 1:1 worlds (test)

**Experimental.** One block is one metre, in width and in height. The sea lies at Y 0 and the world reaches from Y -11,104 to
Y 11,983, so the deepest trench and the highest summit fit in without being squeezed. The planet is 39,813 km around.

- **How to make one:** on the world creation screen open *Terrain Settings*, choose the continents *Earth* or *Supercontinent* (the
  two planets) and switch on *1:1 (1 block = 1 metre)*. The world scale does not count then. The other kinds of worlds cannot be 1:1.
- **What the terrain model gives and what the mod adds:** the model has one point every 30 m, so 900 columns share one of its
  points. Smaller shapes between them (gullies, ledges, the roughness of rock, river beds, beaches) are the mod's own.
- **Distant land:** Distant Horizons and Voxy cannot store such heights. The mod draws the land beyond the chunks itself, with Iris and Photon +
  TD Weather, up to 490 km out (option *Distant Land in 1:1 Worlds*). Distant Horizons may stay installed: it rests in a 1:1 world
  (also in its Nether and End) and draws again in every other one, with the settings you gave it. Voxy has to be taken out while you play a 1:1 world,
  or nothing is drawn beyond the chunks. Where the land has not been made yet you see haze, which goes as the land comes in;
  on the floor of a valley that can be all you see beyond the chunks until the finer land near you is made. Far ridges may
  stand up to 1.5° too high at first; they settle into their right shape as their own land is made.

What is missing or different in this first version:

- The rock is solid: no caves, lava tubes or karst caves, also where those biomes are switched on.
- Rock layers and ores reach only 64 to 79 blocks down, counted from the lowest ground in and right around a chunk. Below that lies plain stone, and from 64 blocks
  under the sea plain deepslate, both without ores. Deeper layers and ores are planned.
- No villages, no roads and none of the game's own buildings.
- No atolls. The sea bed close to the shore is made deeper than the model has it, but not enough for real surf.
- Land appears behind fast flying: the terrain model has to make it first.
- Monsters and animals come only within the uppermost 128 blocks of the ground, not deep down in mines.
- In the polar summer it does not get dark, so no monsters come there then.
- The ice at the sea's edge lies level with the water beside it. On a few cliffs (4 of 40,317 blocks in a test) a block hangs loose.
- Coming in for the first time takes much longer than in other worlds, because the planet, the land around and its rivers are worked out first; the
  loading screen says what is being made. On a test machine with four busy processor cores and no graphics card it took 18 to 23 minutes (a graphics
  card was not tested). Opening the world again is quick.
- Coming in for the first time also needs much memory: with Photon + TD Weather the whole game held about 5.9 GB on that machine, 1.7 GB of it as
  Minecraft's memory allocation, most of the rest for the terrain models. The test was ended there while it was still rising, so have more than 6 GB free.
- A new world begins where its start month is mild, 11 to 19 °C on average on the planet's climate map if the planet has such land, else 5 to 25, and in
  frost only where it has nothing better: in January mostly south of the equator, in July north of it. Deserts, steppes, rainforests and mountains are left out.
- The starting place itself is looked for within 3.8 km of there: dry, level, with few trees and without small pools, so that you can walk away from it. In land that is steep, wooded or wet all
  over, the best of what there is has to do.
- Such a world can be neither made nor opened together with C2ME, ScalableLux, Starlight or Moonrise, which change the same parts of the game; the mod
  says so and leaves the world untouched (a server without a window says it in its log and stops).
- The climate 500 km around, which only the weather needs, comes after the land in front of you: in the first minutes the
  weather far away takes an ordinary land and climate for it, and distant weather may then change once. Air that the wind carries up a mountain gets
  colder with the height, and warmer again on the way down (in ordinary worlds it keeps its temperature). Without that the air on a summit of 5,786 m
  was 18.3 degrees over its climate in the mean of a year; now it is 0.9, in the valley below (3,133 m) 1.7 instead of 15.2, and at a beach far away
  2.7 instead of 1.9. That is a small sample: 12 days of a year, 24 steps of the weather at each place. The shader pack loads once more on entering and on leaving a 1:1 world.
- Biome switches of things that are missing here (lava tubes, karst caves) do nothing.
- Other scales cannot be turned into 1:1 worlds, nor 1:1 worlds into another scale.

## World creation options

Choose the **Terrain Diffusion** world type on the World tab, then click **Customize** to open **Terrain Settings**.
These settings are saved in the world and **cannot be changed later**.

| Option | What it does | Default |
|---|---|---|
| **World Scale** | A number from 1 to 8. A line under it shows the result, for example `15.00 m per block, sea level Y 63, world Y -64 to 735`; scale 8 is marked *(experimental)*. Any other value shows an error and is not accepted. | 2 |
| **Rivers & lakes** | Off: no rivers, no river water or current, no lakes and no riverside forest strips; only the sea. Closed dry basins keep their salt flats, which follow the climate, not the rivers. | On |
| **Azonal & geological biomes** | Ten on/off switches. Off: land that would get that biome gets the surrounding climate biome instead (the terrain explorer respects the switches too). | All on |

The ten switchable biomes are: Geothermal Fields, Basalt / Ash Plains, Lava Tubes, Riparian Forest, Alluvial Fan,
Badlands, Slot Canyons, Karst (Stone Forests), Salt Flats, Inselbergs.

What the screen does behind the scenes:

- **Scales 1 to 6** only change the overworld's dimension type (its height).
- **Scales 7 and 8** also change the generator's settings, because their sea level is different.
- The settings are stored in the world save, in `data/terrain-diffusion-mc/terrain_diffusion_world_settings.dat` of
  the overworld.
- A world made without the screen (for example by a dedicated server) takes its scale from the overworld's dimension
  type (`terrain-diffusion-mc:terrain_diffusion_scale_N`), or the default scale 2, with rivers and all biomes on.

## Terrain versions and decor versions

Each world records the **terrain version** it was created with. Coastlines and rivers follow that version, so when you
update the mod, new chunks still join the old ones:

| Terrain version | What it brought |
|---|---|
| 1 | Bilinear terrain, first rivers |
| 2 | Smooth (bicubic) coastlines |
| 3 | Natural rivers: smooth bends, cut a little into the valley floor, deeper and wider downstream, shaped beds (pools, point bars, braided reaches), natural banks, deltas, nearly all reaching the sea |
| 4 | River hierarchy: side streams, wide main rivers, water gaps, basins up to 4000 km, river beds dressed by current and climate, no trees in channels. **New worlds get this.** |

Worlds from before terrain versions existed are treated as version 1 with rivers on.

**Re-create** in the list of worlds makes a new world, not a copy: it takes over what you chose (scale, continents,
biomes, hills and so on), but its rivers, coasts and [glacial valleys](Glacial-Landforms#valleys-far-from-the-sea) come
in their newest form.

A separate **decor version** does the same for ground decorations and hand-built tree shapes:

| Decor version | What it brought |
|---|---|
| 0 | Worlds made before: no ground decorations, the old palm and bald cypress shapes |
| 1 | Pebbles, rocks, boulders, sticks, pinecones, shells, driftwood and bones; palms with fronds, columnar and bald cypresses. **New worlds get this.** |

Ground decorations can also be switched off with `worldgen.ground_decorations=false` in
`config/terrain-diffusion-mc.properties`. See [[Ground Decorations]] and [[Trees and Vegetation]].

A **cave version** (`water_caves`) says whether a world has the game's own caves (0, worlds made before) or [[Caves]] shaped by water
(1, new worlds).

**Not versioned:** biomes, the surface, rock and ores, most trees and plants, and springs. A mod update that
changes them applies to every world, and can leave a visible edge between old and new chunks in an existing world.

## Smooth coastlines

The model draws a shore as a sharp land/sea edge sampled every 30 m. Interpolating such an edge, however smoothly,
still leaves one step per model pixel: seen from above, a staircase of steps `scale` blocks long.

In worlds created with terrain version 2 or newer the mod fixes this:

1. It works out which side of the shore each block should be on from the model's elevation, capped at 8 m above and
   below the sea (so a tall cliff or a deep trench does not pull the line) and blurred by about one model pixel. The
   zero line of that blurred field is a smooth curve through the middle of the staircase.
2. Blocks on the wrong side of that curve, all within about one model pixel of the shore, are brought to just above
   or just below the sea.
3. Every other height is left alone, so **coastal cliffs keep their full height**.

At scale 1 (one block per model pixel) there is no staircase to smooth.

Beaches lie only on water that is joined to the sea. A dip in the land that reaches below sea level but is shut off from
the sea (up to about 1 km long) gets no beach of its own: its ground and its biome stay as they are.

### The shore of a metre world

In a metre world (1 block = 1 metre) the ground just behind the water is not one level step any more, and the terrain
model has little to say there: on low coasts its land lies a few decimetres over the sea for the first 30 m.

Where the beach pass keeps out, in front of cliffs and on coasts with a mean temperature below about -6 °C, the mod therefore
builds a **strand**: from the water it rises 1 in 8 in sheltered places and 1 in 12 on open ones, up to a low ridge as high as waves run up (1 to
2.3 m), and falls 1 in 40 to the land behind. Higher ground is left as it is, and so are the mouths of rivers and brooks. In front of
cliffs the strip between the water and the cliff's foot rises 1 in 50. On frozen coasts the strand is gravel, with patches of angular
stones that the frost has split off; there is no sand on it. All these slopes and heights are **chosen, no source** was opened for them.

Under water the terrain model is just as flat: on the coasts looked at (14, of four worlds) the sea is in the middle only 0.4 m deep 75 m
from the shore and 1 m deep after 135 m, so waves would break far out and never reach the beach. A metre world therefore deepens the first metres:
where the model says *d* metres, the bed lies at 2.6 × *d*^0.45 metres, as long as that is deeper. That is 1.7 m deep 75 m
from the shore and 2.6 m after 135 m, close to the usual rule for sandy coasts, a depth of 0.1 × distance^(2/3) (**general knowledge, no source opened**;
the curve itself is **chosen** to fit the middle of those coasts). From about 6 m of depth on nothing is changed, so rocky coasts stay as steep
as they are, very flat ones become less flat but keep their character (on the planets' own coasts the sea is 1.5 m deep after 135 m, flatter than the rule), and no land becomes sea or sea land. Lagoons, the sheltered water of deltas and
the mouths of rivers keep the depth that their own rules give them. Scales 1 to 8 are not touched.

**Known limit:** waves of 1.5 m and more still break 84 m from the shore or farther out, where the drawn surf ends.

## Wave-shaped coasts

With `worldgen.coastline_evolution=true`, waves rework the sandy shores: bays between headlands round off, sand travels
along the shore and collects into capes and spits, and small islands close to the coast can be tied to it. The switch
is off by default and changes new chunks only.

The pass follows the **Coastline Evolution Model** of Ashton, Murray and Arnoult (2001; Ashton and Murray 2006). It
moves sand along the shore by the angle at which the waves arrive:

- **Waves that come nearly straight in** smooth the coast into curved bays. **Waves at a steep angle to it** do the
  opposite: small bulges grow into capes and spits.
- **Every bit of sand is kept.** What one stretch of shore loses, the next one gains.
- **Shelter counts.** Land in the way stops the waves, and waves need open water to grow (up to 50 km of it), so lagoons,
  narrow bays and lakes hardly change.
- **Where the waves come from** depends on the world. In normal worlds most come from the west. On planet worlds it
  goes by latitude: trade-wind swell near the equator, westerlies in the middle latitudes, polar easterlies beyond.
- **Sand moves, rock wears.** Ground a few metres above the sea is loose sand. What stands higher (from 3 to 6 m) is
  rock under its soil, and wears back only as fast as waves wear that kind of rock, over 6000 years: granite about 6 m,
  limestone and lava 18 m, shale and sandstone 60 m, and so do the ash and scoria round a young volcano. Soft sediment
  wears almost freely. What the rock loses becomes sand. The rates are those of Sunamura (1983) as compiled by Carter (1988),
  read in a later copy of that table, not in the original. Volcanic rock is not in the table. The rates for it, the 3
  to 6 m, the 6000 years and which rate goes to which kind of ground in this mod are our own choice.
- **High and steep ground never moves:** 12 m and more, or more than 30 m of relief around it. Coasts where the sea-level
  temperature is below freezing stay as they are too.
- **Small islands keep their shape.** The model is made for coasts that are nearly straight over the width of their
  shoreface. An island shorter than about 1.4 km is not (the limit in metres is our own choice).

A small shallow pool that the new beach shuts off from the sea (up to 240 m long and 1.5 m deep) silts up.

Where the shoreline moves, the sea floor follows the shape real beaches have (Dean 1977: depth = 0.1 x distance^2/3,
in metres), or the floor beside it where that is shallower. New land stays below 1.6 m. In two test coasts half of it lay within about 70 m of the new shore and nearly
all of it within 250 m. The shoreline can move by up to 1.8 km, but most of it moves by less than 150 m.

Rivers are routed on the finished coast. The beach itself (its slope, dunes and sand) is still made by the beach pass.

**On planets it reaches only a small part of the coast.** Measured on the planet map of two Earth-sized worlds, the pass can
shape 13 % and 21 % of the shore cells. The rest is frozen (47 % and 37 %) or marked as cliffs by the planet's own relief
(40 % and 42 %).

## Steep surfaces and rocky slopes

Steep ground loses its soil. Each biome has two slope limits:

- above the first, soil gives way to **scree** (loose talus with outcrops of rock);
- above the second, the ground is **bare rock**.

In new worlds (`worldgen.talus=true`, the default) the first limit no longer lays scree by itself: scree and talus lie
where rockfall from the cliffs lands, sorted by size, and steep ground with no cliff above keeps its soil with rock
outcrops. See [[Scree and Talus]]. The second limit (bare rock) is unchanged.

The slope is the true gradient of the terrain (rise over run, measured over 4 blocks, the same in every direction and
seamless across chunk borders), not vanilla's `steep` check, which only sees north- and east-facing drops. Because a
block is the same size in metres across and up, the angle is the real slope angle at every scale.

| Biomes | Scree from | Bare rock from |
|---|---|---|
| Rock country: Badlands, Slot Canyons, Inselbergs, Karst (Stone Forests), Sea Cliffs, Nunataks, Shingle Beach | 0.42 (23°) | 0.65 (33°) |
| Cold: High Arctic, Low Arctic and Alpine Tundra, Forest-Tundra, Ice Sheet, Alpine Steppe, Subalpine Meadow, Alpine Scree, Alpine Glacier | 0.50 (27°) | 0.80 (39°) |
| Volcanic: Geothermal Fields, Basalt / Ash Plains, Lava Tubes | 0.55 (29°) | 0.85 (40°) |
| Dry: all deserts, Thorn Savanna, Alluvial Fan, Salt Flats, Sandy Beach | 0.58 (30°) | 0.85 (40°) |
| Forests (roots hold the soil): all temperate rainforests and forests, Wooded Savanna, Riparian Forest, Subalpine, Hemiboreal and Montane Conifer Forest, Mediterranean Woodland, Lichen Woodland, Eucalypt Forest | 0.80 (39°) | 1.10 (48°) |
| Everything else (shrublands, steppes, prairies, meadows, other savannas, wetlands, other transitional biomes) | 0.70 (35°) | 0.95 (44°) |

Each regional variant uses the limits of the biome it is a variant of. Seas, Coral Reef, Ice Shelf and Pack Ice have no
slope rule.

Details:

- **Ragged edges.** Both limits are moved by up to 0.12 with a shared noise about 16 blocks across, so soil, scree and
  rock meet along natural, ragged lines instead of contour lines.
- **What the rock is.** Bare cliffs show the bedrock geology underneath (the rock layers of [[Geology]]), so a
  mountainside exposes the same strata you find when you dig. A few biomes keep their own rock instead: Badlands
  (terracotta bands), Painted Hills, glacier and ice-sheet ice, Slickrock Domes, Limestone Pavement, Balancing Rock
  Hills and White Chalk Cliffs.
- **What the scree is.** The loose fragments follow the biome's rock palette: gravel and cobblestone in most places,
  sand under sandstone, red sand under red rock and laterite, gravel and tuff under basalt, gravel and calcite on
  limestone and in high mountains, gravel on ice, and coarse dirt, moss and gravel in forests. See
  [Rock on the surface](Geology#rock-on-the-surface) for the full table.
- **Thin soil.** Under the scree band there is rock straight away, not a soil layer.
- **Moss.** Cliffs in forests and in humid biomes with a mossy rock palette get patches of moss blocks.
- **No trees on rock.** No tree grows on ground steeper than 0.9 (about 42°), or where at least 4 of the 24 columns
  within two blocks are bare rock. (Scree, gravel, sand and boulders do not count as rock for this.) This also applies
  to the hand-built palms and cypresses.

## Caves kept off the surface

Terrain Diffusion's tall, steep relief exposes anything that comes near the surface. Vanilla caves, springs and lava
were made for gentler terrain, so the mod keeps them underground.

> This section is about worlds with the game's own caves: those made before, and new ones with *Caves Shaped by Water* off. Other new
> worlds have [[Caves]] made by water, with mouths on hillsides, and no springs in their walls. What is said below of lava lakes
> holds there too.

- **Caves are carved caves only.** The terrain has no vanilla noise caves ("cheese" and "spaghetti" caves) and no
  aquifers; the caves and ravines you find are vanilla's carved caves and canyons, which every biome uses.
- **An 8-block roof.** No cave or canyon removes a block within 8 blocks of the ground surface, or of the floor of a
  sea, lake or river. So caves do not open in hillsides, river beds or the sea floor.
- **Exceptions:** in **Karst (Stone Forests)**, **Limestone Pavement** and **Lava Tubes**, caves may break through to
  the surface (sinkholes and skylights), as they do in real karst and young lava fields. Karst and Lava Tubes biomes
  (and their variants) also get dripstone.
- **Springs only underground.** A water or lava spring is placed only where its opening is at least 8 blocks below the
  surface of its column, so single source blocks no longer pour down cliffs and mountainsides.
- **Lava stays deep.** Lava springs and underground lava lakes are kept below Y 0 (63 blocks under the sea; moved with
  the sea at scales 7 and 8), and a lava lake also needs at least 12 blocks of ground above it. Only **Geothermal
  Fields** have lava lakes at the surface.
- Slot canyons and lava tubes in their own biomes are custom features, not caves; see [[Biome Catalogue]].

## Spawn point

The mod looks for land near (0, 0) on the coarse elevation map: it starts with a 16 x 16 coarse-pixel square around
the origin and grows it by 8 per step up to 128 x 128 (`spawn_search.initial_size` and `spawn_search.max_size` in
the config), and takes the land pixel nearest the centre whose eight neighbours are all land. If none is found it falls
back to block (0, 0). If the area around the origin is all ocean, finding spawn can take a moment. Use `/td-explore` to
scout the world.

## Performance notes

- `tile_size` in `config/terrain-diffusion-mc.properties` (default 256, must be a power of 2) sets how big a square of
  terrain is generated at once. Larger tiles generate more chunks per second; smaller tiles are more responsive.
- Chunks that need a tile which has not been generated yet wait for it. One tile can take 10 to 30 seconds or more,
  so the first visit to a new area can stall.
- See the README for GPU, VRAM and memory settings.
