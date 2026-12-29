# Volcanism

Where a world's volcanoes are, and what they do to the ground around them: volcanic bedrock, geothermal fields,
travertine terraces, lava fields and basalt plains, black sand, andosols. One field (`pipeline/Volcanism.java`)
decides all of it, and everything else reads it: the [[Biome Selection]] rules, the rock province of the
[[Geology]] (strata, ores, cliffs, scree), the black-sand beaches, the soils and the farm soil of
[[Farming and Soil]], and the explorer's rock and biome layers.

Contents:
- [At a glance](#at-a-glance)
- [Young volcanic centres](#young-volcanic-centres)
- [Old volcanic ground](#old-volcanic-ground)
- [Geothermal fields and travertine](#geothermal-fields-and-travertine)
- [The volcanic biomes](#the-volcanic-biomes)
- [Endless worlds](#endless-worlds)
- [Numbers](#numbers)
- [Limitations](#limitations)
- [References](#references)

Related pages: [[Plate Tectonics]] · [[Geology]] · [[Biome Selection]] · [[Biome Catalogue]] · [[Farming and Soil]]

---

## At a glance

- **Planet worlds**: volcanism sits where the planet's volcanoes are. With `worldgen.planet_tectonics` on: on the
  volcanic arcs above subducting slabs, along continental rifts, over continental plumes (volcanic fields, flood
  basalts) and on the young ocean islands of the hotspot chains. With it off: on the arc volcanoes of the
  active-margin cordilleras, the hotspot giants of the interiors and the rift chains.
- **Endless worlds** have no plates and no placed volcanoes. Their volcanism is still noise, but shaped like the
  real thing: long, segmented arc belts with volcanoes strung along them, narrow rift lines, isolated hotspots with
  a field of vents, rare flood-basalt provinces and old, extinct arc belts.
- **Geothermal fields** are small patches (median 12 km²) within a few km to about 30 km of a young volcanic centre,
  held on valley floors and gentle ground. Travertine terraces form below them where the spring water crossed
  limestone or is rich in CO₂. Both now occur in cold climates too (Iceland, Kamchatka).
- About **5-7 %** of the land is volcanic ground (Earth: about 6 % volcanic rock); geothermal fields cover about **0.01 %** of it.

## Young volcanic centres

A young centre is a place with volcanism in roughly the last 1-2 million years. Each has a kind and a reach (how
far its fresh lava, ash and hot ground extend; intensity falls as exp(−(d/reach)²)).

| Kind | Planet with plates | Planet without plates | Reach | Geothermal fields per centre |
|---|---|---|---|---|
| **Arc** (subduction stratovolcanoes) | the arc volcanoes on the volcanic front, above the slab where it is about 100 km deep, 100-250 km from the trench; none over a flat slab; island-arc volcanoes at sea | the arc volcanoes on the seaward flank of the active-margin cordilleras | 18-26 km | about 1 |
| **Rift** (axial volcanoes of continental rifts) | along the plates' continental rifts, 30-60 km apart, in volcanic segments (about two in three) | along the rift chains, the same | 20 km | about 1.4 |
| **Hotspot** | the strato-shield in the middle of each continental plume's volcanic field, 3-8 vents scattered over the field, and ocean islands under 2 Myr old | the hotspot giants of the interiors | giants: their radius (26-48 km); vents 10 km; islands their size | giants about 1.8, vents 0.35, islands 1 |

The arc and giant volcanoes are the ones the planet's relief draws ([[Plate Tectonics]]); the rift centres and the
field vents are smaller than the terrain model can draw (cones under 30 km across do not come through), so they
have no cone of their own on the map.

Why this layout (observations):
- About three quarters of the world's Holocene volcanoes stand on subduction zones; the rest on rifts, mid-ocean
  ridges and hotspots (Smithsonian Global Volcanism Program, *Volcanoes of the World*; Siebert, Simkin and Kimberly
  2010).
- Arc volcanoes stand where the slab is 72-173 km deep, about 100 km on average (England, Engdahl and Thatcher
  2004; Syracuse and Abers 2006), so the arc-trench gap is 100-250 km. Over flat slabs there is no mantle wedge and
  no arc (Gutscher et al. 2000).
- Along an arc, volcanoes are 50-70 km apart on average with a wide spread, in clusters, with gaps (de Bremaeker,
  Huchon and Le Pichon 1984).
- Continental rift volcanism is concentrated in magmatic segments 40-60 km long (Ebinger and Casey 2001); the
  Kenya rift's centres (Suswa, Longonot, Olkaria, Eburru, Menengai) are 20-50 km apart.

## Old volcanic ground

Volcanic bedrock that is not young: it makes the rock province volcanic (basalt and andesite strata, black sand,
andosols) but has no geothermal fields.

- **The arc belts**: the volcanic cover of an arc is 80-150 km wide (58 km round each arc volcano; with plates, the
  whole arc belt of the slab).
- **Flood basalts**: with plates, the traps the plates' plume heads erupted 15-60 Myr ago (radius 260-560 km; Deccan
  0.5 M km² today, Columbia River 0.21 M km², Paraná-Etendeka 1.2 M km²). Without plates, three rift chains in five
  have one near an end (the Ethiopian traps at the Afar end of the East African Rift) and one to three more lie
  inland (Siberia, Deccan).
- **Continental volcanic fields** over plumes (with plates; Eifel, Massif Central).
- **Old ocean islands** (over 2 Myr), and any land far (150-230 km and more) out at sea: such specks are volcanic
  islands.

The rock's contacts wander at 6 km and 1.5 km scale like the other provinces' borders. Where there is no volcanic
rock, the province is whatever the 22 km province cells give (sandstone, limestone, granite, soft sediment or
ordinary ground); the cells that used to be volcanic by chance are now ordinary ground.

## Geothermal fields and travertine

High-temperature geothermal systems are the convective, magmatic kind: they sit on volcanic arcs, rifts and
hotspots (Moeck 2014's play types) and draw their heat from shallow magma. The Taupō Volcanic Zone in New Zealand
discharges about 4,200 MW through **23 fields, about 12 km² each (5-35 km²), about 15 km apart** (Bibby et al.
1995); Kamchatka's Valley of Geysers lies about 10 km from Kikhpinych volcano; Yellowstone's basins lie inside its
caldera; Kenya's Olkaria and Menengai are on the rift axis.

So each young centre gets a draw of fields (Poisson, the mean in the table above). A field is a lobed patch of
lognormal area (median 12 km², 3-60 km²), placed 0.1-0.9 of the centre's field reach away (arc 20 km, rift 15 km,
giants 0.9 of their radius, vents 8 km). Inside it the ground is **Geothermal Fields** where it is not steep
(slope under 0.35, thinned above 0.15) and more readily in valleys and hollows (the topographic position index).

**Travertine** is calcium carbonate laid down where CO₂-rich spring water degasses. It needs water that dissolved
carbonate rock or carries much CO₂: Pamukkale's terraces stand on marble, Mammoth Hot Springs' on limestone; the
rifts' and plume fields' springs are CO₂-rich (Kenya rift, Eifel, Massif Central). So **Travertine Terraces** form
in an apron about 1.2 km wide below a field (on ground lower than its surroundings, slope under 0.2) where the
rock under the volcanics is limestone, or the field is a rift or hotspot one (in about half its springs); and on a
field's outer part where it lies on limestone. Arc fields mostly lay down silica sinter, not travertine.

Geothermal ground steams and stays free of snow, so the biome is allowed in any climate above the perennial ice:
the old limit (warmest month above 6 °C) kept it out of Iceland's highlands and Kamchatka.

## Hot springs

New worlds have single hot springs beside the geothermal fields: a small pool, and where a brook is near, a runnel that leads
the water to it. How many is chosen when the world is created: *As on Earth* (the default), *More* (three times as many) or
*None*. Worlds made before have none.

**Where.** Each square of 7.68 km has one at most, by a chance per 1,000 km² of land:

- quiet land: 0.014, and three times that on limestone;
- along active plate edges and rifts: 0.30 more at the edge, falling off over 600 km;
- in old mountain belts: up to 0.12 more;
- every geothermal field has one of its own.

**How warm.** The water sinks to a depth of up to 6 km, warms with the rock (20 °C per km in quiet land, 30 along faults, 45 in
rifts), loses heat on its way up and takes no more than the rock gives. The depths are fitted to 143 springs of the western
United States in Waring's tables; on 172 others the spread is 6.2 °C off.

**The exact spot.** The lowest ground that fits: for deep water along a fault, near a volcano within 2 km of its field, in quiet
land anywhere in the square. It is never in or beside water, never in a delta or on a glacier or ice sheet, at least 3 m
above the sea and never on more than 15 % slope. Where nothing fits, the spring is left out. (Tried on recorded output of the
terrain models for two planets, 32 squares with 1,116 springs: none had to be left out. High mountains and glacier country are
not among them.) The pool takes its colour from the water: pale calcite where it carries
lime, brown where it carries iron, grey and yellow near volcanoes. It does not freeze.

**Against Earth.** Limits were set from Waring's countries before counting:

| | one planet | another planet | endless worlds | Earth |
|---|---|---|---|---|
| springs per 1,000 km² of land | 0.066 | 0.056 | **0.123** | 0.02 to 0.09 |
| share of 30 °C and more, without the fields | 72 % | 79 % | 76 % | 50 to 80 % |
| share of 50 °C and more, without the fields | 26 % | 29 % | 33 % | 15 to 45 % |

What misses:

- Endless worlds have about a third more than Earth's upper value, because plate lines lie closer together there.
- In quiet land 74 to 77 % of the springs have 30 °C and more; in Waring's tables it is 48 %.
- On planets only 25 to 30 % of the springs lie within 200 km of an active edge or 50 km of a young volcano. The first aim was 60 to
  95 %; the second one, springs per area nearer and farther than 1,000 km, holds (81 and 83 % for 76 to 93 %). How far
  each of Waring's countries lies from a plate edge was estimated by hand for it, not read from a map of plates.

## The volcanic biomes

In the order the rules are tried ([[Biome Selection]], azonal step):

| Biome | Where |
|---|---|
| Geothermal Fields | inside a geothermal field, slope < 0.35 (fewer above 0.15), favoured in hollows |
| Travertine Terraces (variant) | the apron below a field (limestone basement, or a CO₂-rich rift or hotspot field), slope < 0.2, ground lower than around; a field's outer part on limestone |
| Lava Tubes | volcanic rock, a rift or hotspot centre within reach (intensity 0.15-0.75: the flanks, not the summit), slope < 0.12, aridity index < 3.5 |
| Basalt / Ash Plains | volcanic rock round any young centre (intensity > 0.3), slope < 0.3, aridity index < 3.0; and flood basalt or rift lava in dry climates (aridity index < 0.6, slope < 0.2) |

Flood basalts in wetter climates are not bare: they weather to farmland, steppe and forest (the Deccan, the
Columbia Plateau), so only the rock, the soil and the Basalt Scabland variant of the shrub-steppe show them. None of
these biomes needs a warm summer any more.

Things that follow the same field automatically: **black sand** on volcanic coasts and near young centres, **andosols**
in humid volcanic country, the **fertile volcanic soil** bonus for farms, the volcanic **strata** (thick lobed
flows), and the explorer's **Surface rock** layer (**Rock provinces (rough)** where the rock has a history) and its
**Volcanoes** layer. The explorer calls a volcano *Mount …* only where the finished land has a mountain: the planet's map
asks the terrain model for a cone, but the model makes its own ground of that, sometimes a ridge or the side of a valley.
In new worlds whose rock has a history the strata follow that history: young volcanoes lay lava and ash there too, but old
volcanic ground and floods of basalt mostly lie on other rock (see [[Geology]]).

## Endless worlds

There are no plates and no placed volcanoes in an endless world, so its volcanism is **noise-based**, but built
like the real kinds rather than as round blobs:

- **Arc belts**: the zero lines of a low noise (1,100 km wavelength) are long, sinuous belts. A second noise
  (1,800 km) gates them into volcanic zones with gaps (above 0.42: young; 0.24-0.42: old, extinct belts). Young
  belts carry arc volcanoes on a 34 km jittered lattice within 12 km of the axis (spacing about 50-80 km); the
  volcanic cover is about 60-80 km wide.
- **Rifts**: a second line noise (1,600 km), gated more strictly; rift centres within 10 km of the axis.
- **Hotspots**: one chance in three per 700 km cell: a giant (26-46 km radius) with two to five vents round it.
- **Flood basalts**: one chance in five per 2,200 km cell, 250-480 km radius, lobed.

Geothermal fields, travertine and the biomes then follow the same rules as on planets.

**Where they lie follows the seed** in new worlds whose rock has a history (`worldgen.rock_history`, see [[Geology]]): the seed moves
the whole layout, everything in it together. A world begins on a young volcano about as rarely as any other place lies on one
(1.7 %). Endless worlds made before that, and those with the option off, all lie in the same corner of the layout: there the middle
of every world is the flank of the same arc volcano. The borders of the other rock provinces do not depend on the seed.

## Numbers

The planets were measured on the EARTH preset, seed 3997601788640906987. Before: the old rule (22 km province cells,
volcanic below −0.90; geothermal where a 3 km noise exceeded 0.55 and the warmest month was above 6 °C). The endless
column is the mean of 200 new worlds of other seeds, 10,000 places in the middle 6,000 × 6,000 km of each, land and
sea alike, since the volcanism does not depend on the land. From world to world the volcanic ground differs between
4.3 and 9.6 %, mostly by the floods of basalt: one world in ten has none of them there, another one in ten over 2 %.

| | EARTH, plates off | EARTH, plates on | Endless |
|---|---|---|---|
| Volcanic ground, % of land (Earth ≈ 6 %) | 4.96 → 2.12 | 4.96 → 5.17 | 6.6 |
| … of which arc / rift / hotspot / flood / old | 1.49 / 0.21 / 0.01 / 0.42 / – | 4.83 / – / – / 0.28 / – | 2.7 / 0.9 / 0.5 / 1.1 / 1.4 |
| Recent volcanism (intensity > 0.3), % of land | 0.56 | 0.72 | 1.8 |
| Young centres (arc / rift / hotspot) | 690 (469 / 218 / 3) | 1073 (1017 / 13 / 43) | noise lattice |
| Geothermal fields on land | 801 | 1035 | – |
| Geothermal ground, % of land, before → after (inside the fields, before the slope and valley tests) | 0.31 → 0.010 | 0.31 → 0.011 | 0.02 |
| Distance from geothermal ground to the nearest young centre, median / 90th percentile, before → after | 761 / 2000 → 10 / 15 km | 866 / 2000 → 11 / 16 km | 11 / 17 km |
| Share within 30 km of a young centre, before → after | 0.8 % → 100 % | 1.4 % → 100 % | – |
| Geothermal ground on stable interiors (cratons), before → after | 40 % → 2 of 801 fields | 33 % → 9 of 1035 fields | – |

"Stable interior" here: land, low relief, over 500 km from the coast, over 300 km from a rift (and, with the plates,
over 700 km from a plate boundary). The fields left there belong to hotspots and mantle plumes, which is where real
intraplate geothermal fields are (Yellowstone, the Hoggar, Tibesti).

Cost per call (one core): the full sample 0.39–0.46 µs on a planet, about 1.1 µs in an endless world on a cold
cache; the rock test alone 0.13–0.42 µs, against 0.5–0.6 µs for the two noises it replaces. The planet field is built
once per world in 1–2 s.

## Limitations

- The rift centres and the volcanic-field vents are not drawn as cones (too small for the terrain model); the arc
  and hotspot volcanoes are.
- Calderas are not modelled, so geothermal fields cannot favour caldera floors as such; they favour hollows and
  valley floors instead.
- Geothermal fields sit on any rock type under the volcanics; only travertine reads the basement.
- Endless worlds: noise, not tectonics; the volcanic belts do not follow mountain ranges or coasts.
- Polar continents (planets) have no volcanism.
- Without plates the planet has less volcanic rock than Earth (about 2 % of the land against 6 %): only the arc
  volcanoes, rifts and a few flood basalts make it, and there are no old arc belts.
- With the plates most arc centres lie on the arc line but are not drawn as cones (the landforms draw fewer arc
  volcanoes with the plates on), so a geothermal field can be tens of kilometres from the nearest visible cone.

## References

- Bibby, H.M., Caldwell, T.G., Davey, F.J. and Webb, T.H. (1995). Geophysical evidence on the structure of the
  Taupo Volcanic Zone and its hydrothermal circulation. *J. Volcanol. Geotherm. Res.* 68, 29-58.
- de Bremaeker, Huchon and Le Pichon (1984), on the spacing of arc volcanoes, as cited by the planet's landforms
  ([[Plate Tectonics]]); see also Vogt, P.R. (1974). Volcano spacing, fractures, and thickness of the lithosphere.
  *Earth Planet. Sci. Lett.* 21, 235-252.
- Ebinger, C.J. and Casey, M. (2001). Continental breakup in magmatic provinces: an Ethiopian example. *Geology*
  29, 527-530.
- England, P., Engdahl, R. and Thatcher, W. (2004). Systematic variation in the depths of slabs beneath arc
  volcanoes. *Geophys. J. Int.* 156, 377-408.
- Gutscher, M.-A., Spakman, W., Bijwaard, H. and Engdahl, E.R. (2000). Geodynamics of flat subduction: seismicity
  and tomographic constraints from the Andean margin. *Tectonics* 19, 814-833.
- Hartmann, J. and Moosdorf, N. (2012). The new global lithological map database GLiM. *Geochem. Geophys. Geosyst.*
  13, Q12004.
- Moeck, I.S. (2014). Catalog of geothermal play types based on geologic controls. *Renew. Sustain. Energy Rev.*
  37, 867-882.
- Siebert, L., Simkin, T. and Kimberly, P. (2010). *Volcanoes of the World*, 3rd ed. Smithsonian / Univ. of
  California Press; Global Volcanism Program database.
- Syracuse, E.M. and Abers, G.A. (2006). Global compilation of variations in slab depth beneath arc volcanoes and
  implications. *Geochem. Geophys. Geosyst.* 7, Q05017.
- Waring, G.A. (1965), revised by Blankenship, R.R. and Bentall, R. Thermal springs of the United States and other countries of
  the world: a summary. *U.S. Geological Survey Professional Paper* 492.
