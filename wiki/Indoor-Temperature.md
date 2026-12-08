# Indoor Temperature

In a Terrain Diffusion overworld with regional weather, **a closed room has its own temperature**. Its blocks set it: how well they insulate, how much heat they store and how leaky they are. So do the heat sources inside, the sun through its glass and the ground under it. A wool or log hut with a furnace stays warm in a −15 °C winter. A one-block stone hut with the same furnace stays a few degrees above freezing. An igloo with a torch stays a little above 0 °C. A glass greenhouse is warm on a sunny winter day and cold at night, and needs open roof hatches on a summer noon. A cellar stays near the place's annual mean all year. Thick walls and earth warm and cool slowly.

Everything here comes from the mod's code: the `indoor` package, with the block table in `terrain-diffusion-mc-insulation.json`. For the outdoor weather see [[Weather and Climate]]; for crops see [[Farming and Soil]]; for what a room feels like to you see [[Body Temperature]].

**Contents**
- [At a glance](#at-a-glance)
- [What counts as a room](#what-counts-as-a-room)
- [How the temperature is worked out](#how-the-temperature-is-worked-out)
- [The block table](#the-block-table)
- [Doors, gaps and openings](#doors-gaps-and-openings)
- [Heat sources](#heat-sources)
- [Sun through glass](#sun-through-glass)
- [Ground, cellars and earth houses](#ground-cellars-and-earth-houses)
- [How fast a room warms and cools](#how-fast-a-room-warms-and-cools)
- [Keeping cool](#keeping-cool)
- [Examples](#examples)
- [Where you see it](#where-you-see-it)
- [Changing the table](#changing-the-table)
- [Settings](#settings)
- [Performance and servers](#performance-and-servers)
- [Limitations](#limitations)

---

## At a glance

- A **room** is a closed pocket of air of at most 2048 blocks, no more than 33 blocks long or wide and 17 tall. It must have no path to the open sky.
- Each wall, floor and roof block has an **insulation value** (resistance per block) and a **heat capacity**. A wall two blocks thick counts both layers.
- **Doors, trapdoors, fence gates, fences, bars, panes, slabs, stairs and walls** let air through, more so when open. An open door between two rooms joins them into one.
- **Furnaces, smokers, blast furnaces, campfires, fire, lava, magma, torches, lanterns, candles**, players and animals all heat the room.
- **Glass** lets the sun in; **open roof hatches** let the heat out.
- **Keeping cool:** ice and snow standing in a warm room take up heat as they melt (and melt away), a pool or a water cauldron cools by evaporation in a dry climate, and an open door flushes a room toward the outdoor air both ways: open it at night, shut it by day.
- A **floor or wall against natural ground** below the outdoor surface exchanges heat with the ground. Ground temperature follows the annual mean and lags the seasons.
- A **wall or floor shared with another room** exchanges heat with that room, not with the outdoors: a heated room warms its neighbours and the storey above, and an unheated garage or porch is a buffer.
- The room **moves toward its balance temperature** slowly. A wood hut takes about 2 game hours (2 real minutes) and stone 6 to 12. A cellar takes about 9.
- The HUD shows **"Indoors 18°C · outside −12°C"**, and inside a room the wind is only the draught of its doors and gaps. Crops in a room grow at the room's temperature.

## What counts as a room

Starting from your feet (or your eyes when your feet are in a block, or the room on either side when you stand in a doorway), the mod fills outward through every block air can pass. It gives up and calls the place **outdoors** if that air:

- reaches a block open to the sky (above the highest block of its column, leaves not counted, so a leaf roof is not a roof),
- grows past 2048 blocks (`indoor.max_room_blocks`), or spreads over more than 33 blocks in x or z or 17 in height (the room's own size, so the answer is the same wherever you stand in it),
- or reaches a chunk that is not loaded.

Air passes through anything with no collision: air, plants, crops, torches, signs, rails, redstone, fire, water and lava. It also passes through small objects that seal nothing: chests, beds, lanterns, candles, flower pots, campfires, lecterns, anvils and the like. **Carpets** are passed through too, but they add insulation to the floor under them. Snow up to 6 layers is passable; 7 or 8 layers count as a block of snow. Scaffolding is an open frame and lets air through. **Closed doors, trapdoors and fence gates, fences, bars, panes, slabs, stairs and walls close a room**, but they leak (see below).

**Other mods' blocks** that no rule or table entry covers are judged by their collision shape. One that closes a face of its block (its shape covers at least 90 % of the block's side or top seen straight on) is a barrier: a framed window, a pane, a wall panel, a shutter, a roof piece. With *glass*, *window* or *pane* in its id it counts as a pane and lets the sun in (*tinted*: no sun); with *bars*, *grate*, *mesh*, *lattice*, *railing* or *fence* as bars (very leaky); otherwise as a thin panel (about a closed door of its material) or a partial block (by how much of the block it fills). Shapes that leave the block open (chests, pots, lamps) let air through, and so do beds, ladders, scaffolding and furniture by name (*table*, *chair*, *desk*, *bench*, *sofa*, *lamp*, *lantern*, *candle*, *jar*, *sign*...). A thin layer on the floor (a rug, a mat) is passed through like a carpet. Other mods' doors, trapdoors, hatches, shutters and gates that open and close count as doors, trapdoors and gates by name, and their slabs and stairs by name (`_slab`, `_stairs`) when they are neither the game's classes nor tagged. A block in the table, or with `"passable"` set there, keeps what the table says. Use `/td-indoor block` to see how a block counts.

**Open doors, trapdoors and fence gates** are tried both ways. The fill first goes through them: an open door between a kitchen and a bedroom joins the two into one room. When that reaches the sky or grows too big, the fill is done again with them as leaky walls: an open front door keeps the house a room, just a very leaky one. A hole in a wall or a missing roof block makes the room outdoors.

A block with room air on both sides (a furnace or pillar in the middle of the room, or a partition up to four blocks thick between two parts of the same room) is **inside the room**. It stores heat and gives off its heat, but nothing is lost through it. A block that has room air on both sides along one line but stands against a wall, the floor or the ceiling along another (a stair or slab in the middle of a row against a wall, a furnace standing on the floor) is the room's **furniture** there: it hides nothing. The face looks through it (up to three such blocks) to the wall, floor or ceiling behind, and it adds its own resistance in series. A run of furniture with nothing but furniture within reach (a free-standing row of slabs, stairs or furnaces, a stack four high) is inside the room like a pillar: it adds no face of its own. A block's heat capacity counts once, whichever face reaches it first, so a room measures the same from wherever it is scanned.

## How the temperature is worked out

The room is one well-mixed body of air. For each face between room air and a solid block:

- **Against the outdoor air:** the face loses heat through its block, and through the block behind it when that one is solid too (two layers at most), plus the inside and outside air films. The face's resistance is `0.17 + r(first block) + r(second block)`, plus `r` of any furniture standing in front of it.
- **Against another room (a partition):** when the air behind the face is enclosed air that is not this room's and not under the open sky (the room next door, the storey above or below, a cave), and at most four blocks lie between the two airs, the face exchanges heat with that air instead, through `0.26 + r` of every one of those blocks (an inside air film on both sides), plus the leaks of its doors, hatches and gaps (a quarter of the tightest one's when there are two or more layers). Every block that is not passable counts as a layer, whichever room it stands in, and a carpet on the floor above counts too. So a wall or floor conducts exactly the same seen from either room, whatever stands against it on either side: a stair, a slab or a furnace against a shared wall adds a little insulation for both rooms. Natural ground between the two airs is a layer too (two underground rooms with a plank wall and a block of dirt between them exchange heat through both, the same from either side). The other room's furniture standing against the wall does not add to this room's heat capacity. See [Neighbouring rooms](#neighbouring-rooms).
- **Against natural ground** below the outdoor surface, when no enclosed air lies within four blocks (the second block is soil, sand, stone, snow or ice, or the third behind a second built block, as under a furnace standing in a corner or a two-thick built wall dug into a hill): the face exchanges heat with the ground at that depth, through `0.13 + r` of the blocks down to the ground block `+ 0.5` (the last term is the soil beyond).
- **Air leakage:** doors, gaps and openings add their leakage. Outdoor air also seeps through the shell as a whole: about 0.05 air changes an hour for a sealed cellar, 0.45 for a hut.
- **Vents:** an open door, trapdoor or gate with open air beyond exchanges air by the stack effect, more the bigger the difference to the outdoor air: `150 · √ΔT` W/K for a roof hatch, half that for an opening in a wall. An opening in a wall works both ways: it lets a warm room's heat out, and lets warmer outdoor air into a cooler room. A roof hatch only lets warm air out: a room colder than outdoors (a cellar in summer) keeps its cold air, which pools.
- **Coolers:** see [Keeping cool](#keeping-cool).

The **balance temperature** is where the heat lost equals the heat gained:

```
T_balance = (UA · T_outside + Σ G · T_ground + Σ U_part · T_neighbour + heat sources + bodies + sun) / (UA + G + Σ U_part)
```

Here UA is the conductance to the outdoor air, leaks and vents included, G the conductance to the ground and U_part the conductance of each partition to the air beyond it. The sun lifts the room at most 20 K over its balance without it. The result is limited to −60..60 °C, so a campfire in an igloo is hot but not 157 °C. `T_outside` is the outdoor air temperature at the room, with the seasons, the day-night swing and altitude included. The room's temperature then **relaxes toward the balance** with a time constant equal to the room's heat capacity divided by UA + G + Σ U_part.

### Neighbouring rooms

The partition faces of a room are grouped by the air behind them: a shared wall is one group, a floor between two storeys is another. Each time the room is measured, the server finds what is behind each group:

- **another room** (already known, or measured now): its current temperature. That room is brought up to date too, one level deep. For its own partitions it only looks up what is already known; it never measures further rooms, so a row of houses is not followed from end to end. Each room uses the other's last temperature, and the pair settles together over a few updates.
- **the outdoor air** (the air under eaves or a porch roof, or in a doorway niche, turns out to reach the sky): the faces are outside faces like any other, exactly as if the eaves were not there: the outside air film, the leaks and draught of an open door, and its stack venting.
- **a space too big to be a room:** a cave when it lies 2 or more blocks below the outdoor surface, at the ground's temperature at that depth; otherwise (a big hall, a forest floor under leaves, a cliff overhang) the outdoor air.
- **something not known** (unloaded chunks, or more than 2 unknown neighbours in one measurement): a **buffer halfway between the outdoor air and this room's balance with all its partitions facing outdoors**. That is a fixed, cautious guess; it does not follow the room's own temperature. A group that was found before keeps its last answer, and a group behind unloaded chunks is not searched again for 10 seconds.

The share of the infiltration that comes in through the partitions (the room's outdoor air change split over its faces to the air) is drawn from the air beyond them: from the neighbour room when that is a room, from outdoors when it is outdoors. A single room keeps exactly its numbers.

**Where a room starts:**
- A room keeps its temperature when it is changed, and for a game day after it is gone. If a wall is broken and mended, the room takes up its old heat, cooled toward the outdoor air for as long as it was open. When two rooms merge, the new room starts at their mean, weighted by heat capacity. A room left for more than 5 minutes is forgotten but its heat is kept the same way, relaxed toward its balance for the time it was away.
- A room just built (a block in or around it changed in the last minute) starts at its **unheated** balance, with no furnace or bodies counted. It then warms up, so a new hut with a furnace warms over a couple of game hours instead of at once.
- Any other room found for the first time, for example after a server restart, starts at its balance with its blocks' heat counted (players and animals not).

## The block table

`r` is the insulation of one block, and walls two blocks thick count both layers. `mass` is the heat stored per face. Values are game-scaled: they keep the real-world order of materials but are tuned so a one-block hut makes sense.

| Class | r | mass | Notes | Blocks |
|---|---|---|---|---|
| wool | 3.0 | 1.5 | best insulator, almost no mass | all wool |
| hay | 2.5 | 3 | | hay bale, dried kelp block |
| snow | 5.0 | 5 | igloos work; natural ground | snow block, powder snow, snow 7-8 layers |
| moss | 2.0 | 4 | | moss block, pale moss block |
| wood_log | 1.5 | 5 | | logs, wood, stripped logs, stems, hyphae, bamboo blocks |
| wood | 1.0 | 4 | | planks, bookshelves, crafting table, barrel; any other block mined with an axe |
| earth | 0.5 | 22 | earth houses; natural ground | dirt, grass, podzol, rooted and coarse dirt, mycelium, farmland, path, mud (0.4/26), clay (0.45/25), packed mud (0.6/22, built), mud bricks (0.55/22, built), soul soil; other blocks mined with a shovel |
| brick | 0.5 | 26 | | bricks, nether bricks, terracotta (0.45), glazed terracotta |
| sand | 0.45 | 20 | natural ground | sand, red sand, gravel (0.4), soul sand |
| stone | 0.45 | 30 | lots of mass, little insulation | stone, cobblestone, stone bricks, the sandstone family, tuff, calcite, blackstone, basalt, end stone, prismarine, quartz, obsidian (0.35/34); other blocks mined with a pickaxe |
| deepslate | 0.4 | 34 | | deepslate and all its variants (polished, bricks, tiles and chiseled are built, not ground) |
| concrete | 0.35 | 30 | | the 16 concretes; concrete powder (0.45/20) |
| ice | 0.22 | 12 | conducts about as stone does; lets half the sun through | ice; packed and blue ice (no sun) |
| glass | 0.05 | 2 | lets 75 % of the sun through (stained 55 %, tinted none) | glass blocks |
| pane | 0.05 | 1 | as glass, slightly leaky | glass panes |
| metal | 0.02 | 25 | conducts heat out | iron, gold, copper (every oxidation and waxed state), netherite and raw ore blocks, anvils, cauldron |
| leaves | 0.15 | 0.5 | leaky (6 W/K), no sun counted | all leaves |
| default_full | 0.4 | 20 | anything else that fills its block | |

Cut, smooth and chiseled sandstone are built blocks, not natural ground. Blocks the table does not name (other mods' blocks) are judged by their tags and the tool that mines them. Glass types, and blocks with *glass* or *window* in their id, count as glass, axe as wood, shovel as earth, pickaxe as stone; anything else full is `default_full`. Non-full blocks are judged by their shape (see [What counts as a room](#what-counts-as-a-room)): small objects let air through, blocks that close a face are barriers. Stained glass and panes let 55 % of the sun in, clear glass 75 %, tinted glass none.

## Doors, gaps and openings

The leakage is per face of the opening, in W/K. It counts fully when the other side is open air and a quarter when the opening is backed by a solid block.

| Block | Insulation | Leakage |
|---|---|---|
| Door or trapdoor, closed | 0.4 (iron, copper: 0.02) | 1.5 |
| Door, trapdoor or fence gate, open | none | 40, plus the vent (see above); between two rooms it joins them |
| Fence gate, closed | 0.05 | 20 |
| Fence, iron bars | 0.05 | 25 |
| Wall (cobblestone wall...) | half its material's | 6 |
| Slab (top or bottom) | half its material's | 20 through its sides only (a half-block gap); none up or down, so a slab roof or floor seals |
| Double slab | its material's | none |
| Stairs | 0.7 × its material's | 6 through its sides only; a stair roof seals |
| Glass pane | 0.05 | 1 |
| Leaves | 0.15 | 6 |

So an open front door costs a wood hut with a furnace more than 20 °C at −15 °C, and with a 33 km/h wind outside lets in a draught of about 4 km/h.

## Heat sources

| Source | Heat |
|---|---|
| Furnace, smoker (lit) | 3000 W |
| Blast furnace (lit) | 4000 W |
| Campfire (lit), fire | 1500 W |
| Soul campfire (lit), soul fire | 1000 W |
| Lava source / flowing | 6000 / 3000 W |
| Magma block | 300 W |
| Torch, copper torch | 30 W |
| Soul torch | 20 W |
| Lantern, copper lanterns, jack o'lantern / soul lantern | 25 / 15 W |
| Candles (lit) | 10 W per candle |
| Redstone lamp (lit) | 20 W |
| A player | 120 W |
| An animal | 15-600 W by size (chicken 15, cow about 170, horse about 400); the undead give none |

A source counts when it is inside the room, in its floor, walls or roof, or standing in the room. A furnace set into a wall heats the room. A furnace is lit only while it burns fuel, and it burns fuel only while it smelts: to heat with it, keep it smelting. Campfires burn for ever and are the steady heater. Light is no longer cheap heat: a few torches add a degree or two to a small room. Glowstone, sea lanterns, shroomlights and froglights are cold light. Players and animals count for the room a player is in (feet in the room, or standing on a slab, path, farmland or stairs under its air), at most every 5 seconds.

## Sun through glass

Glass and ice faces with open sky beyond them (by the heightmap) let the sun in. Roof glass gets the direct beam times the sun's height plus the diffuse light. Wall glass gets the beam on its side of the house plus half the diffuse. Cloud cuts both: the sun comes from the weather at the room. 70 % of what passes is kept as heat, the total is capped by the room's floor area, and the sun lifts the room at most 20 K over its balance without it. On a sunny −5 °C winter noon, a 7×7 glass greenhouse reaches about 15 °C. Under overcast it reaches about 4 °C, and at night it is within a degree of the outdoors. On a 20 °C summer noon it reaches about 40 °C closed, too hot for crops; two open trapdoors in the roof bring it to about 29 °C.

## Ground, cellars and earth houses

A face whose second block is natural ground below the outdoor surface around the room couples to the ground at that depth. Natural ground is soil, sand, gravel, stone, deepslate, snow or ice. The outdoor surface is the lower quartile of 8 points around the room, so a neighbouring roof or wall does not bury the room. Floors on the ground count this way, and so do dug-out walls and earth roofs two or more blocks thick. The ground's temperature at depth *d* blocks is

```
T_ground = annual mean + season's swing × e^(−d/2) delayed by d/2 × 58 days
```

so a few blocks down it stays near the place's annual mean, and its season lags the surface by one to three months. A cellar dug 3 blocks under the surface, with a trapdoor hatch, is about 20 °C on a 35 °C summer day where the annual mean is 18 °C. It is about 1 °C in a −15 °C winter where the annual mean is 3 °C.

## How fast a room warms and cools

The time constant is the room's heat capacity divided by its conductance. The heat capacity counts the air, each shell block, half of the block behind it, and half of anything standing inside. One game tick is 3.6 seconds of the room's time, so a game day is 24 hours.

| Room | Time constant |
|---|---|
| Glass greenhouse | under 1 game hour |
| Wood hut 5×5×3 | about 2 game hours (2 real minutes) |
| Log cabin, wool hut | about 3 game hours |
| Stone hut | about 6 game hours |
| Igloo | about 6 game hours |
| Cellar under 3 blocks of earth | about 9 game hours |
| Stone house, 2-block walls | about 12 game hours |

Heavy rooms also swing less between day and night. Crops use the room's day mean: the mean of what the room actually did over the last game day (kept in hourly steps, and carried over when the room is rebuilt or merged). A room younger than a day fills the rest with an estimate from now: the outdoor day mean's share of the room's balance, damped by its heat capacity. That estimate does not know the room's lag (a heavy stone house is still warm at midnight and cool at noon), and can be off by a couple of degrees at the wrong hour, so the history takes over as it builds up.

## Keeping cool

Everything that cools a room is a **sink** that only works while the room is warmer than it: the room can never be cooled below it.

**Ice and snow.** A block of ice, packed ice, blue ice, snow or powder snow, or snow layers, standing *in* the room takes up `7.7 W` per kelvin the room is above 0 °C for each face open to the room's air (the inside air film: a free-standing block 5 faces, one against a wall 4, in a corner 3). Ice and snow in the walls, floor or roof (an igloo, an ice wall) only insulate: they do not melt and do not cool. The heat a block takes up melts it: a block of ice takes 306 MJ (917 kg × 334 kJ/kg) and then becomes water; packed ice 9 times as much and blue ice 81 times (their crafting cost); a snow block 134 MJ and powder snow 50 MJ (then gone), a snow layer 16.7 MJ (one layer less). The heat each block took up is kept with the world, so leaving and coming back, or opening a door, loses nothing; while nobody is near the room, its time stands still (up to one game day is made up for when someone comes back). The game's own melting of ice by light still happens and is not counted twice: a block the game melted first is simply gone.

| Room at 30 °C outside (ground 28 °C) | Balance |
|---|---|
| Stone house, 2-block walls, closed | 29.7 °C |
| Same, one block of ice standing in it | 22.0 °C |
| Same, four blocks of ice | 12.3 °C |
| Wood hut, four blocks of ice | 11.5 °C |

At 30 ± 8 °C outside, the stone house with four blocks of ice averages 12.3 °C, and each block lasts about 7.5 game days (2.5 real hours); packed ice would last about 70 days, blue ice about 600 (or for ever with `indoor.blue_ice_melts=false`).

**Water.** A water source with the room's air above it (a pool sunk in the floor), a water cauldron (its top, 0.56 m²) or a wet sponge cools the room by evaporation, toward the **wet bulb** of its air. How much depends on how dry the outdoor air is and how fast the room's air is exchanged (its leaks, gaps and open doors carry the moisture away): a closed room's air soon nears saturation. In a hot dry climate a pool is worth a few kelvin; in a humid one almost nothing. The moisture also makes the room feel muggier (see [[Body Temperature]]). A 3×3 pool in the stone house:

| Outside | Door | Wet bulb | Cooling | Evaporates | Room humidity |
|---|---|---|---|---|---|
| 40 °C, 15 % | closed | 19 °C | 3.6 K | 15 kg/day | 55 % |
| 40 °C, 15 % | open | 20 °C | 2.5 K (the door lets hot air in) | 41 kg/day | 21 % |
| 32 °C, 80 % | closed | 29 °C | 0.6 K | 3 kg/day | 92 % |
| 25 °C, 50 % | closed | 17 °C | 1.3 K | 5 kg/day | 81 % |

Water sources never dry out. A water cauldron loses a level per 333 kg (months at these rates), a wet sponge becomes a sponge after 100 kg.

**Night flushing.** Since an opening in a wall works both ways, the right habit pays: in a hot climate, open the door at night and shut it by day, and let the thermal mass carry the night's cool through the day. The stone house with 2-block walls at 30 ± 8 °C outside (peak at 15:00), mean over a day:

| Door | Mean | Lowest | Highest |
|---|---|---|---|
| Closed | 29.7 °C | 27.7 | 31.7 |
| Open 20:00-07:00 | 27.8 °C | 24.9 | 30.8 |
| Always open | 30.0 °C | 25.3 | 34.7 |
| Open by day only | 31.9 °C | 28.6 | 35.1 |

Roof hatches only let warm air out, so a cellar keeps its cold. Other mods' cold blocks can be added (see [Changing the table](#changing-the-table)).

## Examples

These are from the model's test probe, at −15 °C outside in midwinter with an annual mean of 3 °C. Each room is 5×5×3 inside with a closed door, unless noted.

| Room | Balance | Time constant |
|---|---|---|
| Wood hut, one player | −12.2 °C | 2.3 h |
| Wood hut + lit furnace | 18.5 °C | 2.3 h |
| Same, door open | −9.0 °C | 0.4 h |
| Same, closed, with a stair roof | 16.2 °C | 2.1 h |
| Log cabin + furnace | 28 °C | 3.4 h |
| Stone hut + furnace | 5.3 °C | 6.1 h |
| Stone house with 2-block walls + furnace | 15.6 °C | 12.3 h |
| Wool hut + furnace | 52 °C | 3.2 h |
| Igloo 3×3×2 of snow blocks, one player | −1.2 °C | 6.4 h |
| Igloo, two players | 10.8 °C | 6.4 h |
| Igloo + torch, one player | 1.8 °C | 6.4 h |
| Glass greenhouse 7×7×3, sunny noon at −5 °C | 15.1 °C | 0.7 h |
| Same, overcast | 3.9 °C | 0.7 h |
| Same, night at −12 °C | −11.5 °C | 0.7 h |
| Same, summer noon at 20 °C, closed | 39.7 °C | 0.7 h |
| Same, two roof trapdoors open | 28.9 °C | 0.3 h |
| Cellar, 3 blocks of earth above, 35 °C summer (annual mean 18) | 19.7 °C | 9.4 h |
| Same, hatch open | 25.2 °C | 6.0 h |
| Cellar, −15 °C winter | 1.1 °C | 9.4 h |
| Two wood rooms sharing a plank wall: the one with a furnace | 19.7 °C (18.5 as a lone hut) | 2.3 h |
| Same: the unheated neighbour | −8.7 °C (−13.5 alone) | 2.3 h |
| Wood house, ground floor with a furnace, plank floor and a closed hatch to an unheated upstairs | 20.3 °C | 2.3 h |
| Same: the upstairs | −6.9 °C (−15 with no floor below it) | 1.4 h |
| Wood hut with a furnace and an attached stone garage | 19.3 °C | 2.3 h |
| Same: the unheated garage | −11.4 °C | 5.7 h |
| Wood hut with a furnace and 1-block eaves all round (door closed / open) | 18.5 / −9.0 °C (the same without eaves) | 2.3 / 0.4 h |

## Where you see it

- **Weather display:** in a room the first line reads *Indoors 18°C · outside −12°C*, and the thermometer shows the room. The wind line keeps the wind outside, and the line below it says what reaches you: *indoors, still air* in a closed room, or *draught 4 km/h* through an open door, windows or gaps (a share of the outdoor wind that grows with the room's leaks against its size). Elsewhere it is unchanged. It needs a server with this version: an older server's display shows only the outdoor temperature, and an older client ignores the value. Foliage, rain and the shaders keep the open-air wind.
- **`/td-indoor`:** the room where you stand. It shows its temperature, where it is heading and the day mean, the outdoor air, its size, the losses (W/K, and how much of them go to neighbouring rooms), heat from blocks, bodies and the sun, the time constant and the draught. Outdoors, it says why: where the air reaches the open sky and the block it got through just before (a gap, or a block that lets air through, such as another mod's window the rules do not know), or how far the space reached when it is too big (a room holds at most `indoor.max_room_blocks` air blocks within a 33×17×33 box), or unloaded chunks.
- **`/td-indoor`** also shows, when something cools the room, the cooling in watts: ice and snow (how many blocks are melting and when the next one goes), evaporation (the wet bulb and the room's humidity) and fixed coolers; and with doors, windows or hatches open, the heat they flush out or the warmer outdoor air they let in.
- **`/td-indoor block`:** how the block you look at counts: its class, whether air goes through it, and its resistance, heat capacity, leak and the sun it lets in, and for a cooling block how it cools and what it melts or dries into. Useful to check other mods' blocks; a block that counts wrong can be listed in the table (see [Changing the table](#changing-the-table)).
- **Crops:** a crop in a room grows at the room's temperature (its day mean for growth, its air for frost and heat). That is not an ideal greenhouse temperature: an unheated barn in winter is cold, a heated or sunny glasshouse is warm, and a closed glasshouse on a summer noon is too hot without open roof hatches. Crops there are watered and the air humid. A glazed room shows as a greenhouse in the crop line, any other room as under a roof. A crop whose air reaches the open sky, or that stands in a space too big to be a room, is never in a greenhouse: a roof over it makes a shed.
- **Snow and ice:** vanilla only freezes water and lays snow on the top block of a column, which is always on or above a roof, so nothing changes there.

Later work (felt temperature, survival effects) uses the same API, `IndoorClimate.readingAt` and `readingForPlayer`.

## Changing the table

Copy `terrain-diffusion-mc-insulation.json` from the mod jar to `config/terrain-diffusion-mc-insulation.json` and edit it. Only the entries you change need to be there. The format is:

```json
{
  "classes": { "wood": {"r": 1.2, "mass": 4}, "my_class": {"r": 2.0, "mass": 10, "ground": false} },
  "blocks": {
    "minecraft:oak_planks": "wood_log",
    "#minecraft:wool": "wool",
    "mymod:*_insulation": {"class": "my_class", "r": 4.0},
    "mymod:rug": {"passable": true, "overlay_r": 0.5}
  },
  "heat": { "mymod:stove": {"watts": 3000, "when": "lit"}, "mymod:heater": {"watts": 1500}, "mymod:fridge": {"watts": -400} },
  "cooling": {
    "mymod:cryo_block": {"at_c": -18, "never": true},
    "mymod:ice_brick": {"melts_kj": 306000, "into": "minecraft:water"},
    "mymod:fountain": {"wet": 1.0, "top": true}
  }
}
```

- **Keys:** a block id, an id with `*` wildcards, or a block `#tag`. The order is: exact ids (the config's, then the jar's), then wildcards (the config's in their order, then the jar's), then tags (the same way). So a config wildcard does not override an exact id of the jar: list the id. Class fields are taken field by field, the config's first. Doors, trapdoors, gates, fences, bars, walls, slabs and stairs follow the rules above unless their exact id is listed.
- **Block fields:** `class`, `r`, `mass` (kJ/K per face), `leak` (W/K per face), `solar` (0..1), `ground` (true for natural ground), `passable` (air goes through), `overlay_r` (insulation added to the floor under a passable block).
- **Heat fields:** `watts`, `when` (`lit`, `source`, `open`, `closed` or `always`), `watts_flowing` (for fluids) and `per_candle`. A negative `watts` is a fixed cooler (it takes that much heat out of the room, whatever its temperature).
- **Cooling fields:** `melts_kj` (energy to melt one block, snow layer or cauldron level), `at_c` (the sink temperature, default 0 °C), `never` (it cools but is never used up), `into` (what it becomes: a block id, `layers` for one snow layer less, `level` for one cauldron level less), `wet` (evaporating area per face open to the room, m²), `top` (only its top face counts), `evaporates_kg` (water before it becomes `into`), `when`. Another mod's block in the `#minecraft:ice` or `#minecraft:snow` tag with no entry counts as ice or a snow block.
- `/reload` re-reads the file. A bad entry is logged and skipped; a file that is not JSON at all is logged and ignored.

## Settings

In `config/terrain-diffusion-mc.properties`:

| Key | Default | Meaning |
|---|---|---|
| `indoor.enabled` | `true` | Rooms have their own temperature. `false` turns it all off: the HUD, crops and `/td-indoor`. |
| `indoor.max_room_blocks` | `2048` | Largest room measured, in air blocks (256..8192). |
| `indoor.entities` | `true` | Players and animals warm the room they are in. |
| `indoor.melting` | `true` | Ice, snow and wet blocks cooling a warm room are used up (melt, dry out). `false`: they cool for ever. |
| `indoor.blue_ice_melts` | `true` | Blue ice melts too (very slowly). `false`: never, a late-game cooler. |
| `indoor.melt_scale` | `1.0` | Multiplies the energy every cooling block takes up before it melts or dries out (0.01..100). |

## Performance and servers

The server works it all out, on its main thread, on demand only:

- each player once a second, for the display, each at its own tick of the second;
- crops when they grow.

Nothing runs during world generation, on the client, or when nobody is about. Most players outdoors are recognised in one step (the sky check). When a search ends outdoors (open sky or too big), every block it went through keeps that answer for 10 seconds, so walking through a cave or a big hall does not search again each second. A room with walls or floors shared with other spaces finds what is behind them at most two searches per measurement; the rooms found are kept like any other room, and players outdoors never trigger this.

A room is measured once, which takes under a millisecond for 2048 blocks, and then kept. It is measured again only when a block in or around it changes what it does thermally: a wall is broken, a door opened or a furnace lit. Crops growing or water flowing do not count, nor do changes in the Nether or the End. A crop's question reuses a room changed less than 2 seconds ago (a furnace fed by a hopper flickers on and off). Every room is re-measured every 10 minutes regardless. Rooms unused for 5 minutes are forgotten; at most 1024 rooms and 262 144 air blocks of rooms are kept.

## Limitations

- Rooms next to each other exchange heat one level deep: a room's neighbour is kept up to date, but not the neighbour's neighbours unless someone is near them. A partition to a space too big to be a room counts as the ground's temperature underground and as the outdoor air above ground, so a big heated hall next door is not seen.
- Walls more than four blocks thick between two rooms are not partitions: each room loses through its first two layers to the outdoor air. This includes a floor with a stack of four furniture blocks on it: the room above counts the stack as inside and loses nothing through the floor under it, while the room below sees five layers there and loses through two of them to the outdoor air.
- An open door, trapdoor or gate used as decoration against a shared wall can make the two rooms disagree: a room whose fill went through open openings counts it as air, a room whose fill had to be redone with them closed counts it as a layer of the wall.
- Snow lying on a roof does not add insulation, and snow or ice walls do not melt in a warm room (they insulate; only ice and snow standing in the room cool it and melt).
- Melting and drying only go on while the room is measured (a player in or next to it, crops in it), with up to one game day made up for afterwards. At most 256 cooling blocks of a room are used up; any beyond that still cool.
- There is no wind-driven cross ventilation: a door on the windward side does not flush more than one on the lee.
- Caves and halls larger than the room limit count as outdoors.
- A roof of leaves is not a roof.
- Water and lava let air through: an underwater glass base connects to the sea and counts as outdoors, its glass loses heat to the air temperature rather than the water's, and lava in a cave pocket heats it to the 60 °C limit.
- The draught comes from the outdoor wind; which wall the door is in does not matter.
- Rooms only change while someone is near. With no player around, no time passes for them.
- Air movement inside a room is not modelled: the whole room has one temperature.

