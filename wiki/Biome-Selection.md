# Biome Selection

How Terrain Diffusion decides which of its **162 biomes** a place gets. The full list, with what grows in each biome, is in the [[Biome Catalogue]].

Terrain Diffusion worlds use **none of Minecraft's vanilla overworld biomes**. Vanilla picks biomes from abstract noise. This mod picks them from the climate and landform that the terrain model generates. The rules work like a real climate classification (Köppen-style aridity, tree lines, wetlands where the water table reaches the surface), then add regional geology and floristic realms. They have been run on the real Earth's climate and ground and checked against maps of its vegetation (see [section 8](#8-checked-against-the-real-earth)).

All rules live in `pipeline/BiomeClassifier.java`, with `pipeline/LandformMetrics.java` (landforms), `pipeline/GroundWater.java` (water table) and `pipeline/Shore.java` (coast). The biomes themselves are generated from `tools/worldgen/biomes.py` and `tools/worldgen/variants.py`.

---

## 1. The inputs

### Climate (from the terrain model)

For every point, the model provides four climate values. Its temperature already includes cooling with altitude:

| Model value | Meaning |
|---|---|
| Mean annual temperature | °C, already lower on mountains |
| Temperature seasonality | standard deviation of the monthly means |
| Annual precipitation | mm per year |
| Precipitation seasonality | coefficient of variation of monthly rain, % |

The classifier works out a few more values from these. This page uses the following short names:

| Symbol | Meaning | How it is worked out |
|---|---|---|
| **T** | mean annual temperature (°C) | model value, plus noise of ±0.8 °C with features about 9 km across, so zone borders wander instead of following contour lines |
| **P** | annual precipitation (mm) | model value, plus or minus up to 12 % noise (features about 7 km across) |
| **σ** | temperature seasonality (°C) | model value, corrected in warm climates (see below) |
| **Tw** | warmest-month temperature | T + 1.414·σ |
| **Tc** | coldest-month temperature | T − 1.414·σ |
| **A** | aridity ratio | P ÷ (20·T + 140), the Köppen dry-climate threshold (T below 0 counts as 0) |
| **CV** | rain seasonality (%) | model value, roughened by a little noise |

**Seasonality correction (endless worlds only).** In every hot climate the model's temperature seasonality sits near 6 °C, wet or dry. Real values run from about 0.5 °C in the wet tropics to 5-7 °C in hot deserts. The classifier removes this warm-climate bias: 0.25 °C for every degree of T above 2 °C, at most 4.5 °C. Only 30 % of that is removed where A < 0.5, and 70 % where A < 1. Without this correction, tropical, oceanic and Mediterranean climates would not be recognised. Planet worlds take their seasonality from latitude and distance to the sea, which has no such bias, so nothing is removed there. The planet map's values are close to Earth's: the median over land is 0.9 °C at 0-10° latitude, 5.3 at 20-30° and 7.6 at 30-40°, on Earth 0.7, 5.6 and 7.8 (ERA5). Taking the bias off there as well made cool oceanic coasts so even that they passed for forest-tundra.

**What the aridity ratio means in rain.** The same rainfall is wetter in a cold climate than in a hot one:

| T (°C) | Desert (A < 0.5) | Semi-arid (A 0.5-1.0) | Semi-humid (A 1.0-1.6) | Humid (A ≥ 1.6) |
|---|---|---|---|---|
| 0 or below | < 70 mm | 70-140 mm | 140-224 mm | ≥ 224 mm |
| 5 | < 120 mm | 120-240 mm | 240-384 mm | ≥ 384 mm |
| 10 | < 170 mm | 170-340 mm | 340-544 mm | ≥ 544 mm |
| 15 | < 220 mm | 220-440 mm | 440-704 mm | ≥ 704 mm |
| 20 | < 270 mm | 270-540 mm | 540-864 mm | ≥ 864 mm |
| 25 | < 320 mm | 320-640 mm | 640-1024 mm | ≥ 1024 mm |

**Named climate tests** used throughout:

| Test | Condition |
|---|---|
| **Tropical** | T ≥ 19 °C and Tc ≥ 14 °C |
| **Mediterranean** (dry summers) | T 11-21 °C, Tc > 1 °C, σ 2-7.5 °C, P between 250 and 1100 mm; CV ≥ 55 % in endless worlds; on planets CV ≥ 45 % between 28° and 47° latitude and more than 45 % of the rain in the five winter months (evenly spread it would be 41 %), by the [rain season](Weather-and-Climate#seasons) the weather uses. At 901 weather stations the rule without the winter rain picks 43, half of them with a dry-summer climate (Köppen Cs); with it 22, of which 86 %. It finds a third of the real Cs stations; most of the others are wetter or cooler than the limits |
| **Montane** | elevation above 1400 m, or above 800 m with local relief over 160 m |
| **Coastal air** | sea spray and fog reach the place: within about 250 m of a quiet shore and 950 m of an open one, along a line that wanders with the noise |
| **Continental** | σ > 7 °C (hot summers, cold winters) |
| **Eucalypt country** | Australasian realm, T ≥ 11 °C, Tc > 1 °C, not tropical |

### Landform

`LandformMetrics` measures the terrain on the model's native 30 m grid:

| Measure | What it tells |
|---|---|
| **Slope** | rise over run (0.1 = 10 % ≈ 6°, 1.0 = 45°) |
| **Small topographic position** | height above or below the mean within about 180 m: ridge (+) or hollow (−) |
| **Large topographic position** | the same within about 960 m: hilltop (+) or valley floor (−) |
| **Relief** | standard deviation of elevation within about 960 m |
| **Sea fraction** | share of sea within about 960 m |

The classifier also gets:

- the **rivers**: how close a point lies to a river or lake, and the water level there
- the **closed basins**: how far a point lies inside a basin with no outlet, and the height of its floor
- the **topographic wetness index** ln(a / tan β) of [[Hillslope Soils and Wetness]]: how much water the slopes above send through the point
- the share of **glacial till**: ground the ice sheets of the last ice age covered
- the **shore**: the distance to the sea, and how open the nearest shore is to the waves (0 to 1). Rays run up to 960 m over the water in 16 directions, weighted by the mod's wave climate, as for the beach profiles. Only water that is joined to the sea counts, or water more than 960 m long: a small dip below sea level inland has no beach, mud, salt marsh or dunes round it.

### Geology and realms

Two kinds of low-frequency cellular noise, sized in real metres so they do not change with the world scale:

- **Geological provinces**, cells about 22 km across. Their borders are warped at 18 km and 1.5 km scale so they wander like real rock contacts. The provinces are: sandstone, limestone, granite, soft sediment, and ordinary platform (the most common). Provinces also decide the rock strata and ores underground.
- **Volcanism** (see [[Volcanism]]): the volcanic province, the recent-volcanism intensity and the geothermal fields come from the world's volcanoes, rifts and hotspots, not from noise. The volcanic province overrides the cells above.
- **Floristic realms**, cells about 600 km across: Holarctic, Cape and Australasian. The realm decides which flora a climate gets. The same Mediterranean climate becomes chaparral in the Holarctic, fynbos in the Cape and mallee in the Australasian realm.

Two more noises shape the details. A **patch noise** (features about 2.5 km across) and a **detail noise** (about 700 m) break up borders and split pairs of biomes, for example subalpine meadow and subalpine forest.

---

## 2. The decision order

Each point goes through these steps in order. The first one that applies decides the biome.

| Step | Rule | Biomes it can give |
|---|---|---|
| 1. Sea | elevation below sea level | the seas, coral reef, pack ice, ice shelf |
| 2. Perennial ice | Tw below −0.5 °C | Ice Sheet, Alpine Glacier, Nunataks |
| 3a. Deltas | ground a river itself has built (bars, islands, the plain between the arms) | marshes, fens, swamp forests, mudflats; clay pans and salt in the desert |
| 3b. Coast | cliffs, tidal flats, beaches and dunes at the shore | beaches, dunes, sea cliffs, salt marsh, mangrove forest |
| 4. Azonal landforms | volcanic, arid, rock and wetland landforms | the 10 azonal biomes and the wetlands |
| 5. Tree line | Tw below 10 °C | tundras, alpine biomes, polar desert, puna |
| 6. Timberline belt | Tw 10-12.5 °C; in the lowlands also T < 3 °C | forest-tundra, subalpine belt, cold steppe |
| 7. Open taiga | cool continental summers | Lichen Woodland |
| 8. Zonal climate | aridity band, then temperature | everything else |
| 9. Regional variant | variant noise + site bias (see [section 3](#3-regional-variants)) | replaces the biome with its variant |
| 10. Clean-up | specks of 4 or fewer pixels | absorbed into the surrounding biome |

### Step 1: sea

| Biome | Sea temperature (T) |
|---|---|
| Ice Shelf | below −8 °C, less than 1200 m deep and within reach of an ice sheet that meets the sea (older worlds: below −12 °C and less than 700 m deep) |
| Pack Ice | below −4 °C (only in older worlds; seas are open water in new ones) |
| Polar Sea | freezes over in winter (see below) |
| Cold Sea | below 11 °C, open all winter |
| Temperate Sea | 11 to 20 °C |
| Coral Reef | 22 °C or more, less than 70 m deep, where the patch noise allows |
| Tropical Sea | 20 °C or more (where no reef forms) |

**Which sea freezes.** The edge of the winter ice follows the cold season as well as the yearly mean: the Sea of Okhotsk and the Gulf of Bothnia freeze at a yearly mean of 3-5 °C, while the Southern Ocean stays open at 1 °C. A sea counts as frozen in winter where the mean of the yearly mean and the coldest month of the air over it is below −2.25 °C. On the real Earth (ERA5, 1990-2019) that gives 35.7 million km², against the 36.5 million that carry ice (15 % cover or more) at some time of the year, and 93 % of the two areas together is common to both. The rule before, a yearly mean below 3 °C, gave 51.7 million and 67 %. In endless worlds the terrain model gives the seas a land climate's seasons, so there the yearly mean alone decides, below −1 °C (33.5 million km² and 89 % on the real Earth).

**Polynyas** are open water inside the winter ice, where the wind carries the new ice away as fast as it forms. They lie only where the winter wind leaves a coast or the front of an ice shelf, up to 30 km out, and less often with distance. The winter wind is the belt's (westerlies, polar easterlies beyond about 64°; in endless worlds from the west) together with the cold air that drains off frozen land and ice sheets. The ice also needs somewhere to go: with land less than 60 km downwind (twice the widest polynya; an assumption, not a measured limit) it lies fast to the shore, as in narrow inlets. They cover 0.9-1.0 % of the winter ice on the two planets checked. On Earth it is about 1 % of the largest extent around Antarctica ([Nihashi et al. 2017](https://eprints.lib.hokudai.ac.jp/repo/huscap/all/67787/Nihashi_etal.pdf)) and 227,000 km² in the Arctic ([Preusser et al. 2016](https://tc.copernicus.org/articles/10/3021/2016/)). Before, 26 % of every polar sea was a polynya, whatever its depth and however far from land.

### Step 2: perennial ice

Where even the warmest month stays below −0.5 °C:
- **Nunataks**: steep rock sticking out of the ice (slope over 0.6, or a ridge more than 60 m above its surroundings with slope over 0.3)
- **Alpine Glacier**: montane ground with T above −14 °C
- **Ice Sheet**: everywhere else

### Step 3: coast

The coast biomes are as wide as the coast that makes them. Behind them the forest, grassland or desert of the climate comes down to the shore. The distance *d* to the sea and the exposure *E* of the shore (0 in a closed bay, about 0.5 on a straight coast, 1 on a headland facing the main waves) decide. The widths are those of the mod's beach profiles.

| Biome | Rule |
|---|---|
| Sea Cliffs | slope over 0.65 on an open shore (E ≥ 0.6), over 1.1 on a sheltered one (E ≤ 0.15), below 160 m, within 60 m plus the cliff's height of the sea |
| Mangrove Forest | **tidal flat** (see below), P > 700 mm, Tc over 16-20 °C: in patches among the salt marsh from 16 °C, everywhere from 20 °C |
| Salt Marsh | every other tidal flat with T ≥ 1 °C and A > 0.5; Tidal Mudflats on its lowest ground, wet at every tide |
| Shingle Beach | within the beach width, up to one block above the sea (at least 4 m), slope < 0.12, and T below about 6.5 °C, or a granite province, or a rugged coast (noise) |
| Sandy Beach | the rest of the beach |
| Coastal Dune Field | the belt behind an open sandy beach, below 12 m, relief under 25 m |

- **Tidal flat**: flat ground (slope < 0.02, or the first pixel at the water) that the **spring high water** reaches. It comes ashore only where the shore is sheltered (E < 0.22): waves on an open shore pile the beach up to a berm that keeps it out. Behind such a beach a marsh is possible only where the tide gets there by another way, through an inlet or round the end of a spit. That water stands 1.4 times the amplitude of the mean tide above the sea. The amplitude is the regional field of [[Barrier Islands]], 0.2-1.4 m, so spring tides rise 0.3-2 m. The water comes over land from the sea, only across ground lower than itself, loses 0.25 m per km to friction, and is followed for 2.5 km. Low ground behind a higher rim stays dry land or fresh wetland. Hollows of less than 0.06 km² below sea level are ponds and send out no tide.
- **Mud of large rivers**: within 5 km of the mouth of a large river (fading out at 11.5 km) the waves count less, from nothing at 200 m³/s to 85 % less at 3000 m³/s, because banks of fluid mud damp them. So deltas and estuaries get marsh, mangroves and mudflats instead of sand (Wright and Coleman 1973, *AAPG Bulletin* 57; Anthony et al. 2010, *Earth-Science Reviews* 103). The two discharges and the distances are set by judgement.
- **Beach width**: (40 + 90·E) m, narrower in pockets, at least 18 m. An open coast gets 80-130 m, a bay 20-40 m. Shores with E < 0.1 have no beach at all.
- **Dune belt**: 40 to 120 m wide where E > 0.2-0.5, up to about three times that along some reaches (noise), none on sheltered, granite or cold coasts.
- Frozen coasts (T below −6 °C) get no beach and take the land biome behind them.

### Deltas

*For preview 39.* The bars, islands and plain of a delta are kept wet by the river's floods, not by the rain. So the rule for the depth of the water table (below), under which a river drains the ground beside it, does not count there. What grows follows the height above the arm, the age of the ground and the reach of the sea's salt (`BiomeClassifier.delta`):

| Ground | Climate | Biome |
|---|---|---|
| Youngest bars, low | any | Tidal Mudflats (bare) |
| Salt water | coldest month above about 18 °C | Mangrove Forest; Nipa Palm Swamp where the water is only brackish and more than 1500 mm fall |
| Salt water | cooler | Salt Marsh, in the desert Salt Flats on the higher ground |
| Low, under 0.5 m above the arm | T 2-19 °C | Reed Bed along the arms, Freshwater Marsh behind; Fen in the basins between the arms at T 2-11 °C and P > 1.1 E; Peat Bog only on old ground more than 600 m from an arm under a cool sky with P > 2 E |
| Low and middle | T < 2 °C | Wet Meadow and Tussock Sedge Meadow, on old plains with alder and willow |
| Rims, over 0.9 m | T < 15 °C | Alder Carr, on the highest in the north Boreal Forest |
| Rims and old ground | T ≥ 15 °C, P > 1100 mm | Bottomland Hardwood Forest, Deepwater Swamp |
| Tropics | rain all year, or over 1500 mm | Deepwater Swamp, with Freshwater Marsh in the lowest |
| Tropics | long dry season | Freshwater Marsh, Flooded Savanna, trees along the arms |
| Dry country (A < 0.65) | | reeds and a gallery of trees along the arms; behind them steppe or grassland, and in the desert bare clay |
| North of the trees | | Wet Sedge Tundra, Shrub Tundra on the rims |

The height counts from the level the plain's own water stands at: that of the arms beside them and, between them, a smooth surface falling from the head of the delta to the sea. High ground further than about 400 m from every arm is no levee but the crest of an old beach: a ridge of sand. Rain drains from it to the hollows on either side (between two of them 230 m apart 1500 mm of surplus raise the water in the sand by 0.2 m), so no mire or swamp grows there. It carries what its climate often grows on dry sand elsewhere: kerangas in the rainy tropics, longleaf pine, oak savanna, heath or pine further from the equator, shrub tundra beyond the trees; dune grass on the youngest. The wet hollows between the crests follow the table (in the Danube delta oak and ash stand on the old beach ridges, marsh between them). That crests are dry and hollows wet, and the trees of the Danube delta, are general knowledge here; no source was opened for it.

An arm that silted up keeps its own ground for long: marsh in its bed, ragged and in pieces away from the lake that is left of it, and trees closing in from the sides, Deepwater Swamp where T ≥ 15 °C and P > 1100 mm, Alder Carr (willow and alder) in cooler forest country. In dry country and north of the trees the table holds there too.

Sand that the waves built at the outer edge stays with the coast's rule. Outside deltas nothing changes.

The rule was set against 35 real deltas (ESA WorldCover 2021 in boxes drawn by hand, climate from ERA5, water, fields and towns left out). The game's column is the rule on **one made-up plain** 15 km long, with arms every 1.7 km, under each delta's climate; the real shapes differ in age, salt and height, so only the order of size can agree. Share of the land in %, woods and scrub / marsh / grass / bare / mangrove:

| Delta | Climate | Real | Rule |
|---|---|---|---|
| Lena | −13 °C, 280 mm | 0 / 74 / 26 / 1 / 0 | 10 / 86 / 0 / 4 / 0 |
| Kolyma | −10 °C, 280 mm | 7 / 88 / 4 / 0 / 0 | 34 / 62 / 0 / 4 / 0 |
| Mackenzie | −8 °C, 320 mm | 29 / 23 / 47 / 0 / 0 | 34 / 62 / 0 / 4 / 0 |
| Peace-Athabasca | 0 °C, 440 mm | 72 / 21 / 6 / 0 / 0 | 41 / 54 / 0 / 6 / 0 |
| Northern Dvina | 2 °C, 700 mm | 55 / 42 / 3 / 0 / 0 | 35 / 60 / 0 / 4 / 0 |
| Danube | 13 °C, 480 mm | 7 / 85 / 8 / 0 / 0 | 14 / 82 / 0 / 4 / 0 |
| Volga | 11 °C, 250 mm | 2 / 79 / 18 / 0 / 0 | 14 / 76 / 2 / 8 / 0 |
| Ili | 9 °C, 170 mm | 10 / 27 / 41 / 22 / 0 | 9 / 42 / 33 / 17 / 0 |
| Atchafalaya | 21 °C, 1400 mm | 44 / 54 / 2 / 0 / 0 | 36 / 59 / 0 / 5 / 0 |
| Colorado | 25 °C, 70 mm | 5 / 15 / 0 / 80 / 0 | 8 / 9 / 17 / 66 / 0 |
| Senegal | 27 °C, 150 mm | 2 / 20 / 70 / 8 / 0 | 12 / 10 / 33 / 42 / 2 |
| Orinoco | 26 °C, 1700 mm | 69 / 23 / 5 / 0 / 3 | 73 / 21 / 0 / 4 / 3 |
| Niger | 26 °C, 3300 mm | 65 / 0 / 7 / 0 / 27 | 71 / 22 / 0 / 4 / 4 |
| Okavango | 23 °C, 640 mm | 23 / 65 / 12 / 0 / 0 | 11 / 77 / 6 / 4 / 2 |

Real mangrove deltas have salt far inland where the tide is strong; the made-up plain's ends after 4 km. The Mississippi's outermost arms are 92 % marsh although the climate would let swamp forest grow: the ground there is too young, which only the age in the real shapes can tell.

### Step 4: azonal landforms and wetlands

Azonal biomes depend on the ground more than on the climate. Each has its own conditions. Each of the ten can be switched off (see [section 4](#4-azonal-biomes-and-their-world-creation-switches)). The rules are checked in this order:

| Biome | Conditions |
|---|---|
| Geothermal Fields | inside a geothermal field (about 12 km², a few to 30 km from a young centre), favouring valley floors, slope < 0.35; the travertine apron below it where the water drains carbonate or CO₂-rich ground; any climate |
| Lava Tubes | volcanic province of a rift or hotspot, recent volcanism 0.15-0.75, slope < 0.12, A < 3.5 or Tw < 13 °C |
| Basalt / Ash Plains | volcanic province, recent volcanism > 0.3, slope < 0.3, A < 3.0 or Tw < 13 °C; or flood basalt / rift lava with A < 0.6, slope < 0.2 |
| Salt Flats | floor of a closed basin in dry country: about halfway or more inside the basin (noise moves the edge), A < 0.6, slope < 0.02, within 40 m of the basin floor, Tw > 5 °C |
| Riparian Forest | close to a river, A < 1.3, T > 2 °C, slope < 0.15, Tw ≥ 10 °C |
| Salt Flats (second rule) | A < 0.45, very flat (slope < 0.012), a hollow more than 6 m below its surroundings that gathers water (wetness index ≥ 11), Tw > 8 °C |
| Alluvial Fan | A < 0.6, slope 0.02-0.12, relief > 110 m, mid-slope position, Tw > 12 °C |
| Slot Canyons | sandstone province, A < 0.85, T > 4 °C, above 600 m, slope < 0.3, patch noise |
| Badlands | sandstone or soft-sediment province, A < 0.7, T > 6 °C, slope 0.12-0.9, below 2200 m, relief 25-260 m, patch noise |
| Inselbergs | a dome more than 70 m above its surroundings, slope > 0.22, T > 11 °C, A < 1.8, relief < 260 m, granite or sandstone province (or detail noise) |
| Karst (Stone Forests) | limestone province, A > 1.1, T > 9 °C, Tw > 16 °C, below 2400 m, relief < 220 m, on rises or slopes |
| Wetlands | the water table stands at the surface (see below) |
| Riparian Forest (second rule) | deep valley bottoms in dry country: A 0.3-1.1, T > 4 °C, more than 25 m below the surroundings (and more than 4 m below the nearby ground), slope < 0.08, relief > 35 m, with a river within 1 km, or where A ≥ 0.6 and the wetness index is ≥ 10.5. A desert valley without a river carries no such forest |

**Wetlands** stand where the ground water cannot drain away, not where a score of flatness and noise says so. `GroundWater` works out the depth of the water table under every point:

1. **How much water has to drain**: the surplus *R* of rain over evapotranspiration, the same that feeds the rivers (Budyko's curve in Fu's form).
2. **How easily it drains**: the water table between two drains rises to *R L² / 8T* above them, with *L* their distance (1.95 km, the landform window) and *T* the transmissivity of the ground. The ratio of that rise to the height of the land between them is λ = R L² / (8 T d) (Haitjema and Mitchell-Bruker 2005). Where λ reaches 1 the whole plain is waterlogged. Below 1 the water table lies *(height above the lowest ground) × (1 − λ)* deep, so only the hollows are wet, and hilly ground (d large) is dry even under heavy rain.
3. **What the ground is made of**: T = 2·10⁻³ m²/s for ordinary ground, 2.5 × that on limestone, 1.8 on sandstone, 1.5 on lava, 0.8 on granite, 0.7 on soft sediment. Frost shrinks it with the coldest month from −5 °C down to 0.3 × (after Fan et al. 2013), glacial till by up to 40 %.
4. **Rivers and lakes drain their banks.** The water table beside a river is the river's own level plus the little the surplus mounds up over the distance (Dupuit). A plain with a river cut 10 m deep into it is dry for hundreds of metres on both sides; ground at the river's level is wet.
5. **Valley floors gather water**: gentle ground below its surroundings is wet too where R · a / tan β exceeds T (TOPMODEL, Beven and Kirkby 1979).
6. **Wet ground evaporates at the potential rate** *E*. Where rain falls short of that, a wetland lives off the surplus of the drier land round it, so at most the lowest R / (R + E − P) of the land can be wet: over half where P is 0.8 E, a tenth where P is half of E.

Ground is **wet** where the water table is within 0.15 m of the surface (slope under 0.03), and **seasonally wet** where that holds only for the surplus of the wettest third of the year (CV > 45 %), or on a floodplain: within 300 m of a river and less than 1.5 m above its level.

Peat builds up only where it stays wet and cool. On Earth, soils rich in carbon cover 0-2 % of the land where rain is under 1.5 times the potential evapotranspiration, 10-25 % at 2-3 times and nearly half at 3-5 times. So the **peat climate** is T < 10 °C, CV < 60 % and P > 1.5 E. Each kind of mire has its own part of it (the mire zones of Ruuhijärvi 1960 and Moore and Bellamy 1974):

| Climate and ground | Wetland |
|---|---|
| Peat climate, T < −1 °C | **Palsa Mire** where Tw < 14.5 °C (or P > 4 E), else **Black Spruce Muskeg** |
| Peat climate, fed by ground water: limestone, within 120 m of a river or lake, the foot of slopes | **Fen** |
| Peat climate, T −1 to 2.5 °C, continental (σ > 7) | **String Bog** (aapa mire), or Black Spruce Muskeg where P < 1.9 E |
| Peat climate, milder or more oceanic | **Peat Bog** (raised bog) |
| Hills under constant rain: Tw < 14.5 °C, T > −1 °C, P > 2.1 E, CV < 45 %, σ < 6, slope < 0.12, relief < 60 m, not on limestone | **Peat Bog** as a blanket bog (limits of PeatStash, Gallego-Sala et al. 2010) |
| T 2-10 °C, P 1.1-1.5 E, CV < 60 %, fed by ground water | Fen |
| Tropical, CV > 60 % | Flooded Savanna above 22 °C, Flooded Grassland below |
| Tropical, wet all year | Deepwater Swamp |
| Seasonally wet, T ≥ 15 °C, A > 1 | Flooded Grassland |
| Seasonally wet, cooler, A > 1, Tw ≥ 12.5 °C | Wet Meadow |
| T < 2 °C, too dry for peat | Fen on limestone, else Wet Meadow |
| T ≥ 15 °C, P > 1100 mm | Deepwater Swamp |
| T ≥ 15 °C, A < 1.8 or P < E | Flooded Grassland |
| T < 15 °C, ground filled only just to the surface (λ < 1.5) | Wet Meadow |
| Otherwise | Freshwater Marsh |

### Step 5: the tree line (Tw below 10 °C)

Too cold for trees. Ground counts as **alpine** if it is montane, or if the climate is oceanic (σ < 4).

| Ground | Rule | Biome |
|---|---|---|
| Alpine | slope over 0.7 | Alpine Scree |
| Alpine | above 3000 m in the tropics (T > 0 and T + 0.0062 × elevation > 22) | Puna Desert if A < 0.9, else Alpine Tundra |
| Alpine | A < 0.75 | Puna Desert if A < 0.35 and above 3000 m, else Alpine Steppe |
| Alpine | Tw < 3 °C | Alpine Scree on slopes over 0.35, else Alpine Tundra |
| Alpine | otherwise | Alpine Tundra |
| Lowland | water table at the surface | Palsa Mire where Tw > 8 °C, T < −1 °C and the climate builds peat, else Wet Sedge Tundra |
| Lowland | P < 250 mm and Tw < 6 °C | Polar Desert |
| Lowland | Tw < 5 °C | High Arctic Tundra |
| Lowland | A < 0.5 | Polar Desert if T < −8 °C, else Cold Steppe |
| Lowland | otherwise | Low Arctic (Shrub) Tundra |

### Step 6: the timberline belt (Tw 10-12.5 °C)

| Ground | Rule | Biome |
|---|---|---|
| Montane | slope over 0.75 | Alpine Scree |
| Montane | A < 0.8 | Alpine Steppe |
| Montane | otherwise | Subalpine Meadow or Subalpine Forest, split by patch noise |
| Lowland | A < 0.6 | Cold Steppe |
| Lowland | T < 3 °C | Forest-Tundra, or Mountain Birch Woodland where the year is oceanic |
| Lowland | T ≥ 3 °C | none: goes on to the zonal climate |

Cool summers alone do not make a tundra. Where the winters are mild too (Chiloé, the Faroes, coastal Alaska), the lowlands carry oceanic forest and heath. On Earth the border between tundra and forest lies at Tw ≈ 12 °C in continental lowlands (section 8).

### Step 7: open taiga

**Lichen Woodland** fills the gap between the forest-tundra and the closed taiga. It needs Tw below about 14.2 °C (±0.6 by noise), lowland ground, a continental climate (σ > 7) and A between 0.8 and 3.0.

### Step 8: zonal climate biomes

The aridity ratio picks the band, then temperature and the other tests pick the biome. Within each band the rules are checked from top to bottom.

**Desert (A < 0.5)**

| Rule | Biome |
|---|---|
| above 3000 m and T < 14 °C | High-Altitude (Puna) Desert |
| T < −2 °C and Tw < 8 °C | Polar Desert |
| T > 8 °C and coastal fog (coastal air, or σ < 4 with T 12-24 °C below 500 m) | Coastal Desert |
| Tc < 2 °C or T < 15 °C | Cold Desert |
| otherwise | Subtropical (Hot) Desert |

**Semi-arid (A 0.5-1.0)**

| Rule | Biome |
|---|---|
| Mediterranean, Cape realm | Fynbos |
| Mediterranean, Australasian realm | Mallee |
| Mediterranean, Holarctic: coastal air or σ < 4 | Coastal Sage Scrub |
| Mediterranean, Holarctic: T > 17 °C or A < 0.7 | Desert Chaparral |
| Mediterranean, Holarctic: above 1300 m | Montane Chaparral |
| Mediterranean, Holarctic: otherwise | Interior (Chamise) Chaparral |
| tropical | Thorn Savanna (Veld) |
| above 2600 m, or montane with T < 5 °C | Alpine Steppe |
| T ≥ 16 °C | Mallee (Australasian realm, below 20 °C), otherwise Subtropical (Warm) Steppe |
| 1300-2700 m, T 5-14 °C, A > 0.7, relief > 50 m | Pinyon-Juniper Woodland |
| T 4-12 °C, Tc < −3 °C, CV < 45 % | Shrub-Steppe |
| T ≥ 7 °C and σ > 6 | Temperate Shortgrass Prairie |
| otherwise | Cold Steppe |

**Semi-humid (A 1.0-1.6)**

The *prairie edge* is A = 1.7 ± 0.08 (patch noise) where T is 4 °C or below, falling to 1.4 at 8 °C and above. On its wet side trees come back, first as groves over the next 0.35 of A.

| Rule | Biome |
|---|---|
| Mediterranean, Cape realm | Fynbos |
| Mediterranean, Australasian realm | Mallee (A < 1.25) or Mediterranean Woodland |
| Mediterranean, Holarctic: above 1300 m | Montane Chaparral |
| Mediterranean, Holarctic: coastal air or σ < 4, T < 17 °C | Maritime Chaparral |
| Mediterranean, Holarctic: otherwise | Interior (Chamise) Chaparral or Mediterranean Woodland (patch noise) |
| tropical, above 1500 m | Montane Savanna |
| tropical | Typical (Open) Savanna (A < 1.25) or Wooded Savanna |
| eucalypt country, A ≥ 1.3 | Eucalypt Forest |
| T ≥ 15 °C, Tc > 6 °C | Open Savanna (A < 1.3) or Wooded Savanna |
| T ≥ 15 °C, A ≥ prairie edge | Oak Savanna |
| T ≥ 15 °C | Mixed-Grass Prairie (A < 1.3) or Tallgrass Prairie |
| montane | mountain forest (see below) |
| T ≥ 3 °C, continental, A ≥ prairie edge | Aspen Parkland (T < 5.5 °C) or Oak Savanna |
| T ≥ 3 °C, continental, T < 4.5 °C and A ≥ 1.35 | Aspen Parkland |
| T ≥ 3 °C, continental | Mixed-Grass Prairie (A < 1.3) or Tallgrass Prairie |
| T ≥ 3 °C | Temperate Deciduous Forest (T ≥ 7 °C) or Hemiboreal Mixed Forest |
| T < 3 °C, continental, A < 1.35 (±0.08) | Aspen Parkland |
| otherwise | Boreal Forest (True Taiga) |

*Mountain forest*: Subalpine Forest where Tw < 15 °C, Boreal Forest where T < 1 °C, otherwise Montane Conifer Forest.

**Humid (A ≥ 1.6)**

| Rule | Biome |
|---|---|
| tropical, montane, A > 2, T < 23 °C | Montane (Cloud) Rainforest |
| tropical, A < 2.1 (±0.05) with CV > 45 % | Forest-Savanna Mosaic, Monsoon Forest in its valleys |
| tropical, A < 2.7 with CV > 45 % | Tropical Dry (Monsoon) Forest |
| tropical, CV > 70 % | Semi-Evergreen Forest |
| tropical, A 2.05-2.75, CV ≥ 35 % | Semi-Evergreen Forest |
| tropical, A < 2.3 | Subtropical Evergreen Forest (T < 23 °C) or Monsoon Forest |
| tropical | Tropical Moist Forest (True Jungle) |
| T ≥ 14 °C, montane, A > 2.5 | Montane (Cloud) Rainforest |
| T 14-17 °C, A > 3.0, σ < 5 | Warm-Temperate (Valdivian/Kiwi) Rainforest |
| T ≥ 14 °C, Mediterranean | Mediterranean Woodland (Maquis) |
| T ≥ 14 °C, eucalypt country, A < 2.8 | Eucalypt Forest |
| T ≥ 14 °C, Tc < 2 °C, montane | Montane Conifer Forest |
| T ≥ 14 °C, Tc < 2 °C, σ > 6, A below the prairie edge + 0.35 | Oak Savanna |
| T ≥ 14 °C, Tc < 2 °C | Temperate Deciduous Forest |
| T ≥ 14 °C, not montane, A < 1.8 (±0.05) | Wooded Savanna (Tc > 6 °C) or Oak Savanna |
| T ≥ 14 °C | Subtropical Evergreen (Humid) Forest |
| T 4-14 °C, A > 3.5, σ < 5.5 | Valdivian Rainforest (outside the Holarctic, T ≥ 8 °C); Seasonal (Redwood) Rainforest (T ≥ 9 °C, σ < 4.5, CV > 50 %); otherwise Perhumid (Classic) Rainforest |
| T 10-14 °C, Mediterranean | Redwood Rainforest (coastal air, σ < 4.5) or Mediterranean Woodland |
| T 4-14 °C, σ < 5.5, Tw < 16.5 °C, A > 1.8, 150-1100 m, not in a hollow, patch noise | Heathland / Moorland |
| T 4-14 °C, eucalypt country, Tw ≥ 15 °C | Eucalypt Forest |
| T 4-14 °C, montane | mountain forest |
| T 4-14 °C, continental, A below the prairie edge + 0.35 | Aspen Parkland (T < 5.5 °C) or Oak Savanna |
| T 4-14 °C | Temperate Deciduous Forest (T ≥ 7 °C) or Hemiboreal Mixed Forest |
| T < 4 °C, A > 3.0, σ < 7 | Boreal (Cold) Rainforest |
| T < 4 °C, montane | Subalpine Forest |
| T < 4 °C, continental, A < 1.7 (±0.08) | Aspen Parkland |
| T 2.5-4 °C, Tw ≥ 17 °C | Hemiboreal Mixed Forest |
| otherwise | Boreal Forest (True Taiga) |

### Step 10: clean-up

The game samples biomes once per 4×4 blocks. Without a clean-up, a single odd pixel would become a stray biome cell. So any pixel that shares its biome with at most 4 of the 25 pixels around it is absorbed into the most common neighbouring biome, as long as that biome holds at least 10 of the 25. Narrow strips such as beaches and riparian corridors, two or more pixels wide, keep enough neighbours to survive.

---

## 3. Regional variants

Each of the 81 biomes above has **one regional variant**: a real landscape found inside its parent's climate (ids 82-162). A variant keeps its parent's climate, music, mobs and structures unless its record changes them. It has its own ground, plants, trees and colours.

A variant replaces its parent where

> variant noise + site bias > 0.176

- **Variant noise**: a smooth noise with features about 3 km across. Each parent gets its own shifted copy, so the variants of neighbouring biomes do not line up. A finer noise (700 m down to 90 m) roughens the edges of the patches, so they do not run straight.
- **Site bias**: how strongly the place favours the variant. It comes from the landform (slope, ridge or hollow, relief, elevation), the geological province or the climate the variant prefers.
- With no bias a variant covers about **a third** of its parent. Where the bias is strong it takes most of the parent; where it is weak it is rare. Over the 24 calibration patches, most variants cover 20-50 % of their parent's area.
- **Disturbance variants** get the share of the parent that is disturbed at any one time: the years the damage shows, over the years between two events that kill the wood. The return times are from the literature; how long the damage shows, and how much of a stripped birch wood dies, are estimates.

  | Variant | Return of the disturbance | Share of the parent |
  |---|---|---|
  | Burned Taiga | a fire every 100 years, nine in ten of which kill the wood, as in [[Forest Dynamics]] (de Groot et al. 2013, *Forest Ecol. Manag.* 294: every 180 years in western Canada, every 53 in central Siberia, where many fires only burn the ground); the charred snags stand for about 15 years | 13 % (before 24 % in endless worlds) |
  | Larch Burn | the same | 12 % (before 28 %) |
  | Inland Mountain Birch Woodland | the birch woods that moths strip. Outbreaks come about every 10 years, but most woods recover; the worst on record (2002-2009) stripped a third of the birch forest of northern Fennoscandia (Jepsen et al. 2009, quoted in [this study](https://pmc.ncbi.nlm.nih.gov/articles/PMC3824357)), and part of that died. Dead stems stand there only with the world setting *Dead wood: Dead stands too*, otherwise a sick tree now and then | 6 % (before 23 %) |

  These are shares over the whole Earth. The damage comes in patches a few km wide, as it does in nature, so a single place can still be all burned.
- A few variants **cannot occur** in part of their parent's range:
  - Desert Palm Oasis only where T > 17 °C and A < 0.8 (hot deserts)
  - Cactus Bajada only where T > 14 °C
  - Tropical Seagrass Meadow only in water shallower than 45 m
  - Kelp Forest only in water shallower than 60 m
  - Bottomland Hardwood Forest only outside the tropics
  - Prairie Potholes only on glacial till; Alder Carr only where T ≥ 3 °C
  - Wet Sedge Tundra only where the water table is within 0.4 m of the surface; Bofedal only on valley floors that gather water or beside a river
- Five variants are **never placed by noise**: Palsa Mire, Black Spruce Muskeg and String Bog are mires and follow the mire zones of step 4, the Coastal Dune Field follows the shore of step 3, and Bristlecone Pine Woodland has a climate that its parent, Montane Chaparral (T of 11 °C and more), never has. Their own climate and ground decide.
  - **Bristlecone Pine Woodland** is the last open woodland under the tree line of dry mountains: T −1.5 to 5.5 °C, Tw below 17 °C, Tc above −12 °C, 200-500 mm with a CV below 70 %, on slopes and hills; over most of them on limestone and dolomite, in places on other rock. On real ground at 30 m it takes 2-11 % of 7.7 km windows round the known groves (White Mountains, Snake Range, Mount Moriah, Spring Mountains) and lies at yearly means of 1-4 °C over the whole Earth. As a variant of the chaparral it lay at 12-17 °C.
  - **Bofedal** needs T below 10 °C and more than 3000 m, and either a river or ground water at the surface; valley floors that only gather the slopes' water need 200 mm a year. On real ground it now lies on the valley floors of Surire (21 % of the window), Sajama and Parinacota (5 %), where it was missing.
  - **Mossy Lava Field** needs the cool, wet, mild climate of the ocean's edge: T below 8.5 °C, Tw below 15 °C, Tc above −12 °C and 600 mm, most of all above 1000 mm (Iceland). Lava stays bare there however wet it is, because the summers are too cool for forest to take it. On the planets it moved from a median of 11 °C and 370 mm to 2-3 °C and 1050 mm.

The "Favoured where" column of the [[Biome Catalogue]] gives the site each variant prefers. Variants count as their parent in the azonal switches below.

---

## 4. Azonal biomes and their world-creation switches

The **Azonal & geological** group has ten biomes that come from landforms rather than climate. Each can be switched off when you create a world:

1. On the **World** tab, select the Terrain Diffusion world type and click **Customize** to open **Terrain Settings**.
2. Under **Azonal & geological biomes**, set any of these buttons to **Off**: **Geothermal Fields, Basalt / Ash Plains, Lava Tubes, Riparian Forest, Alluvial Fan, Badlands, Slot Canyons, Karst (Stone Forests), Salt Flats (Playa), Inselbergs (Monadnocks)**.

All ten are on by default. The choice is saved in the world and cannot be changed later.

A switched-off biome is never returned by the classifier. The point falls through to the next rule (the tree line, then the zonal climate biome), so the land underneath still gets a sensible biome for its climate. Because a variant only replaces its parent, switching a biome off also removes its variant: for example, no Badlands means no Painted Hills. The terrain explorer (`/td-explore`) respects the switches.

The **Rivers & lakes** switch on the same screen also matters here: with rivers off there are no riverside forest strips.

---

## 5. Steep ground

Surface rules use the **true slope** of the terrain heightmap (`terrain-diffusion-mc:slope`, rise over run measured across 4 blocks, with a little jitter). Vanilla's `steep` check only sees north- and east-facing drops. Each biome group has two thresholds:

- above the first, soil gives way to **scree**: loose fragments of the local rock with outcrops of the rock itself
- above the second, the ground is **bare bedrock** from the rock strata below

| Biomes | Scree from | Bare rock from |
|---|---|---|
| Rocky: Badlands, Slot Canyons, Inselbergs, Karst, Sea Cliffs, Nunataks, Shingle Beach | 0.42 (23°) | 0.65 (33°) |
| Cold: tundras, polar & ice, Alpine Scree, Alpine Glacier, Alpine Steppe, Subalpine Meadow | 0.50 (27°) | 0.80 (39°) |
| Volcanic: Geothermal Fields, Basalt / Ash Plains, Lava Tubes | 0.55 (29°) | 0.85 (40°) |
| Dry: deserts, Salt Flats, Alluvial Fan, Sandy Beach, Thorn Savanna | 0.58 (30°) | 0.85 (40°) |
| Everything else (grassland, shrubland, wetland) | 0.70 (35°) | 0.95 (44°) |
| Forests: temperate rainforests, the forest group, Hemiboreal, Montane Conifer, Subalpine Forest, Mediterranean Woodland, Riparian, Wooded Savanna, Cloud Forest, Eucalypt, Lichen Woodland (roots hold the soil) | 0.80 (39°) | 1.10 (48°) |

Details:
- A regional variant uses its parent's thresholds.
- Cliffs normally show the **local geology** (the strata of the geological province). Biomes defined by their own rock keep it: badlands banding, glacier ice, and the White Chalk Cliffs, Slickrock Domes, Limestone Pavement and Balancing Rock Hills variants.
- Forest and humid cliffs get **moss** patches.
- Trees do not grow on steep bare rock.

---

## 6. Altitude, snow and rain

- The model's temperature already includes cooling with altitude. That is how alpine, subalpine and glacier biomes are chosen from elevation.
- So **vanilla's own altitude cooling is switched off** for these biomes (`mixin/BiomeMixin.java`). Otherwise temperate valleys and mid slopes would be buried in snow. Snow, ice and rain follow each biome's own temperature.
- The mod's regional weather shifts the temperature of its biomes, so the snow line rises in warm spells and falls in cold ones.

---

## 7. Finding biomes

- The terrain explorer (`/td-explore`) has a **Biomes** view with hillshading, a legend sorted by area, and the biome name under the mouse.
- Biome ids all use the namespace `terrain-diffusion-mc`, for example `terrain-diffusion-mc:kauri_forest`. Every id is listed in the [[Biome Catalogue]].

## 8. Checked against the real Earth

The classifier was run on the real Earth's climate and ground and compared with maps of what grows there.

**Sources**: climate means of 1990-2019 from ERA5 (0.25°); elevations from ETOPO and the Copernicus DEM GLO-30; the biomes of the WWF Terrestrial Ecoregions 2017 (Dinerstein et al. 2017, *BioScience* 67); land cover from ESA WorldCover 2021 (10 m); soil carbon from SoilGrids 2 (1 km).

**Result.** On 60 % of the land the classifier gives a biome of the very WWF class that grows there, on 73 % one of that class or of a
class the same vegetation is also mapped as (a montane forest in a savanna region, say). Before the audit it was 57 % and 71 %.
WWF maps ecoregions, not single stands, so 100 % is out of reach.

| WWF biome | Earth, % of land | Classifier on Earth | Of the real area, placed right | Mostly confused with | Planet worlds (two seeds) |
|---|---|---|---|---|---|
| Tropical moist forest | 14.7 | 17.1 | 78 % | tropical dry forest (11 %) | 12.6, 15.3 |
| Tropical dry forest | 2.9 | 4.7 | 17 % | savanna (65 %) | 5.4, 5.5 |
| Temperate broadleaf forest | 9.4 | 9.9 | 64 % | tropical moist forest (13 %) | 6.7, 7.8 |
| Temperate conifer forest | 2.9 | 4.9 | 42 % | boreal forest (23 %) | 4.3, 4.5 |
| Boreal forest | 11.5 | 12.9 | 85 % | tundra (9 %) | 15.1, 13.8 |
| Savanna | 16.0 | 14.5 | 51 % | desert (20 %) | 17.8, 17.4 |
| Temperate grassland | 7.9 | 4.7 | 27 % | temperate broadleaf forest (27 %) | 9.1, 9.3 |
| Flooded grassland | 0.9 | 0.0 | 0 % | savanna (47 %) | 2.1, 2.3 |
| Montane grassland | 3.7 | 0.7 | 6 % | tundra (42 %) | 1.5, 1.1 |
| Tundra | 7.8 | 8.3 | 70 % | ice (18 %) | 12.2, 11.8 |
| Mediterranean | 2.4 | 1.9 | 35 % | desert (23 %) | 3.1, 2.9 |
| Desert | 19.1 | 18.9 | 76 % | savanna (9 %) | 8.4, 6.8 |
| Mangroves | 0.3 | 0.0 | 0 % | tropical moist forest (68 %) | 0.0, 0.0 |

What the numbers hide:

- Deserts cover less than half of Earth's share on planet worlds because their subtropics are wetter than Earth's (A rarely falls below 0.35). That is the climate's doing, not the classifier's.
- WWF counts the southern edge of the Sahara (about 100 mm of rain) as savanna, and the high Tibetan steppe as montane grassland. The mod has Hot Desert and Alpine Tundra there.
- Flooded grassland and mangroves are too narrow for a 25 km grid; the next table covers them.

**Wetlands and mires** were checked on 420 random places of the real Earth, each 7.7 km wide at 30 m, and on whole planets (relief drawn, see below). Share of the land in %, wetlands / mires, by mean temperature:

| | All land | T < −5 °C | −5 to 3 | 3 to 12 | 12 to 20 | > 20 °C |
|---|---|---|---|---|---|---|
| Earth, 420 places at 30 m, before | 4.8 / 2.3 | 7.8 / 7.0 | 7.5 / 7.5 | 4.9 / 2.8 | 2.2 / 0.0 | 4.0 / 0.0 |
| Earth, 420 places at 30 m, now | 7.6 / 2.2 | 9.6 / 6.0 | 11.6 / 9.1 | 8.3 / 1.7 | 4.3 / 0.0 | 6.6 / 0.0 |
| Earth, carbon-rich soils (SoilGrids, top layer over 85 g/kg) | – / 3.7 | – / 10.7 | – / 9.2 | – / 2.3 | – / 0.3 | – / 2.3 |
| Planet 1669759442707265981, before | 6.4 / 3.9 | 9.3 / 8.6 | 12.4 / 12.3 | 6.7 / 5.4 | 1.4 / 0.2 | 5.3 / 0.0 |
| Planet 1669759442707265981, now | 6.8 / 3.6 | 9.5 / 9.2 | 16.2 / 12.9 | 5.6 / 2.4 | 0.9 / 0.0 | 5.6 / 0.0 |
| Planet 3997601788640906987, before | 7.1 / 4.5 | 12.5 / 11.8 | 14.1 / 14.1 | 7.0 / 5.6 | 1.7 / 0.2 | 5.5 / 0.0 |
| Planet 3997601788640906987, now | 7.7 / 4.0 | 13.1 / 12.5 | 18.5 / 13.3 | 6.3 / 2.8 | 1.0 / 0.0 | 6.2 / 0.0 |
| Endless world 4940325895194806924, before | 1.6 / 0.6 | 2.1 / 1.2 | 2.9 / 2.6 | 1.2 / 0.6 | 1.2 / 0.0 | 1.4 / 0.0 |
| Endless world 4940325895194806924, now | 1.0 / 0.4 | 2.0 / 0.9 | 1.8 / 1.4 | 0.6 / 0.4 | 0.7 / 0.0 | 1.0 / 0.0 |

Published totals are 6-8 % for wetlands and about 3 % for peatlands (Lehner and Döll 2004, *J. Hydrol.* 296; Xu et al. 2018, *Catena* 160).

**What preview 39 changed.** With the [streams of the sea](Weather-and-Climate#warm-and-cold-streams-of-the-sea) the shores at 28-50° became warmer and drier, and the biomes followed. Share of the land in % on two planets (Earth-like, scale 8), counted on the coarse map with one biome per 2048 blocks; narrow biomes such as river marshes hardly show there, so these mires must not be compared with the table above, which was counted at 30 m:

| | 1669759442707265981: 38 → 39 | 3997601788640906987: 38 → 39 |
|---|---|---|
| **All mires together** | **1.76 → 1.47** | **2.20 → 1.88** |
| Mires, land 40-50° | 1.50 → 0.78 | 2.07 → 1.43 |
| Mires, land 50-58° | 9.94 → 8.39 | 11.19 → 9.76 |
| Mires, land 58-66° | 8.89 → 7.74 | 12.66 → 11.29 |
| Boreal Forest | 7.73 → 7.49 | 6.70 → 6.59 |
| Hemiboreal Forest | 3.97 → 3.15 | 4.66 → 3.14 |
| Temperate Deciduous Forest | 3.28 → 2.89 | 3.29 → 3.27 |
| Steppes (all) | 4.83 → 5.98 | 4.58 → 5.27 |
| Mediterranean shrublands and mallee | 1.31 → 2.09 | 1.75 → 2.33 |
| Mediterranean Woodland | 1.35 → 0.86 | 0.90 → 0.73 |
| Tundras (all) | 9.10 → 8.82 | 8.23 → 7.56 |
| Deserts (all) | 3.60 → 3.69 | 3.91 → 4.12 |
| Ice sheet and polar desert | 11.73 → 11.73 | 11.82 → 11.81 |

The biome changes on 15 % of the land of each planet, nowhere equatorward of 28°, and on 5 % of the sea.

**Shores** were checked on 20 real coasts at 30 m against WorldCover, with an assumed amplitude of 0.7 m for the mean tide. Beaches come out 30-90 m wide (median per coast) and 60-130 m at their widest tenth. On an open sandy coast of the Gulf of Aden they line 98 % of the shore, where the real cover is 98 % bare sand; on a lagoon coast of the Gulf of Mexico there is no beach, and mangroves cover 71 % of the ground within 120 m of the sea, where the real cover is 80 % wetland; in the fjords of southern Chile there is neither beach nor cliff, and forest reaches the water as it does there. Steep forested sounds (British Columbia) still differ from Earth's: the rules call a third of them cliffs. On real ground without its rivers the mud coasts (the Guianas, the Yukon delta) come out sandy; in the game the rule for the mud of large rivers covers them.

**Black sand**: the beach biome and the ground of the shore ask the same share of volcanic rock, so a volcanic coast has one sand. Counted on 22 finished tiles of an endless world (1 km square each, on made-up ground): on the 12 tiles of volcanic coast 9,434 columns of pale sand lay within 8 blocks of black sand before and none do now; on the 10 tiles without volcanic rock not one column changed.

**Salt marsh and mangroves** were checked on 205 random pieces of the world's coast between 56° S and 62° N, each 7.7 km wide at 30 m, with the same tide of 0.7 m everywhere. Areas are scaled up to all coasts, in 1000 km² (90 % range of the sample in brackets):

| | Mangroves | Salt marsh | with mudflats | Mangroves on real ones | Marsh and mudflats on real wetland | Places with mangroves / marsh where Earth has none |
|---|---|---|---|---|---|---|
| Earth, WorldCover | 175 (108-248) | 36 (15-64) | | | | |
| Earth, literature | 138-147 | 53-55 | | | | |
| Patches of noise (before) | 116 (85-150) | 14 (8-21) | 26 | 39 % | 27 % | 17 / 7 |
| Shelter, tide and flat ground (now) | 129 (77-188) | 9 (3-16) | 18 | 86 % | 57 % | 4 / 2 |

The amount of mangrove at each place now follows Earth well: over the pieces of coast the correlation of the area given and the real one rose from 0.69 to 0.90, and from 0.65 to 0.86 without the largest place. For salt marsh the gain is that false marshes on open shores are gone. How much marsh a place gets is still poorly met: the correlation of 0.82 (before 0.05) rests on one great lagoon at the Gulf of Mexico, and is 0.14 without it (before 0.15). There is also only half as much marsh as there should be. On most of what is missing the tide does not get through in the 30 m elevation data, whose creeks are blurred and whose heights include the plants. Sources: Giri et al. 2011, *Global Ecol. Biogeogr.* 20 and Bunting et al. 2022, *Remote Sensing* 14 (mangroves); Mcowen et al. 2017, *Biodivers. Data J.* 5 and Worthington et al. 2024, *Global Ecol. Biogeogr.* 33 (marsh); Osland et al. 2017, *Ecol. Monogr.* 87 (mangroves and winter cold).

**Borders read off the real Earth**: the forest gives way to tundra at Tw ≈ 12.2 °C in continental lowlands; savanna holds the majority up to A ≈ 2.3; continental grassland up to A ≈ 2.35 where T is 3-7 °C and ≈ 1.75 where it is 7-14 °C (ERA5 has about a tenth more rain than the gauges there, so the rules use slightly lower values).

**Coarse maps.** The explorer's far zoom levels know only the mean height and slope of cells many kilometres wide. For each point they draw a relief and a height over the surroundings from the statistics of 30 m ground on Earth (`BiomeClassifier.coarsePlace`), always the same for the same point, so wetlands and mountain belts appear in their right share there too. The place of a single wetland is only right on the detailed levels.
