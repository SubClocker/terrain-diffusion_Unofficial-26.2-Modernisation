# Weather and Climate

In a Terrain Diffusion overworld the weather is **regional**: rain, snow and thunderstorms are local, they move across the land with the wind, and every place has its own temperature, humidity and wind. This replaces vanilla's single world-wide weather cycle.

This page explains what the weather does and how the numbers you see are worked out. Everything here comes from the mod's code (`weather/` package). For the on-screen display see [[HUD Settings and Maps]]; for clouds drawn by shader packs see [[Shaders and Photon]]; for other mods see [[Compatibility]]; for crops see [[Farming and Soil]].

**Contents**
- [When regional weather runs](#when-regional-weather-runs)
- [The layers of the weather](#the-layers-of-the-weather)
- [Climate: the starting point](#climate-the-starting-point)
- [Moving weather systems](#moving-weather-systems)
- [The weather simulation (300 km around you)](#the-weather-simulation-300-km-around-you)
- [Rain, snow and thunder](#rain-snow-and-thunder)
- [Clouds](#clouds)
- [Seasons](#seasons)
- [Temperature where you stand](#temperature-where-you-stand)
- [Humidity](#humidity)
- [Wind where you stand](#wind-where-you-stand)
- [Gusts](#gusts)
- [Wet ground and puddles](#wet-ground-and-puddles)
- [Wind sounds](#wind-sounds)
- [Sounds around you (positional)](#sounds-around-you-positional)
- [Calendar and time of day](#calendar-and-time-of-day)
- [The `/weather` and `/td-weather` commands](#the-weather-and-td-weather-commands)
- [What the weather changes in the game](#what-the-weather-changes-in-the-game)
- [What is not there (yet)](#what-is-not-there-yet)
- [Quick reference](#quick-reference)

---

## When regional weather runs

Regional weather runs when **all** of these are true:

| Condition | Details |
|---|---|
| The world is a Terrain Diffusion world | It starts when the overworld of a Terrain Diffusion world loads. |
| You are in the overworld | The Nether and the End keep vanilla behaviour. |
| `weather.regional=true` | In `config/terrain-diffusion-mc.properties` (the default). Set it to `false` for vanilla's world-wide weather. |
| The server runs the mod | In single player that is always the case. On a server without the mod you get vanilla weather. |

The server works the weather out and sends each player the weather where they stand **once a second** (every 20 ticks). If the client hears nothing for 100 ticks (5 seconds) it falls back to vanilla weather and the weather display hides itself.

Nothing about the weather is saved. After a restart the weather starts again from the large-scale pattern, which is the same for the same world seed and game time.

## The layers of the weather

The weather is built in layers, from the largest scale to the block you stand on:

| Layer | Scale | What it gives |
|---|---|---|
| **Climate** | cells of 256 model pixels (about 7.7 km of real terrain) | Mean annual temperature, annual precipitation and mean ground height of the area, taken from the diffusion model's output |
| **Moving systems** (`WeatherModel`) | 9 km to 900 km | Where it rains, warm and cold spells, the steering wind, cloud layers; the same everywhere for every player |
| **Simulation** (`WeatherSim`) | 3 km cells, 300 km around each player | Air carried by the wind: air masses, cloud and rain drifting, the ground acting on the air |
| **Local** (`WeatherService.local`, `LocalWind`) | blocks, out to 192 blocks around you | Temperature at your height, humidity, wind shaped by hills, trees and buildings, gustiness |
| **Client** (`ClientWeather`) | your game | Smooth easing, gusts and lulls, cloud drift, water on the ground |

## Climate: the starting point

The diffusion model produces four climate variables for every place along with the elevation. The weather uses all of them, read from the drainage network's coarse cells:

- **mean annual temperature** (°C) at the mean ground of the cell;
- **mean annual precipitation** (mm);
- **temperature seasonality** (WorldClim BIO4: the standard deviation of the 12 monthly mean temperatures × 100), for the [seasons](#seasons);
- **precipitation seasonality** (WorldClim BIO15: the coefficient of variation of the 12 monthly totals, %), for the rain seasons;
- **mean ground elevation** (m) of the cell (the sea surface counts as 0 for the climate; the simulation also knows the sea floor, so it can tell sea from land).

Values are blended smoothly between cell centres. Where the climate is not known yet (terrain not generated), the weather uses 10 °C and 700 mm.

The same climate also decides the biome (see [[Biome Selection]]), so the weather and the biomes agree: a rainforest gets rain often, a desert rarely.

## Moving weather systems

`WeatherModel` gives the large-scale weather as a function of place and game time. It is the same for every caller, so every player and every place agree without anything being stored.

### The steering wind

The whole pattern drifts with a **steering wind**:

| Property | Value |
|---|---|
| Changes every | 1800 game seconds (36,000 ticks, one and a half game days), blending smoothly from one value to the next |
| Direction | Within about 70° of eastward (weather mostly comes from the west) |
| Blocking spells | In 15 % of periods the wind comes from a quite different direction |
| Speed of the weather over the ground | 40 to 120 world metres per game second (about 2.4 to 7.2 km per real minute) |

### The noise fields

The weather is made of moving, evolving noise fields of different sizes:

| Field | Size | Time scale | Used for |
|---|---|---|---|
| Synoptic systems | 500 km | 3600 s | Large moist and dry areas (lows and highs) |
| Rain bands | 90 km | 1500 s | Bands inside the systems |
| Storm cells | 9 km | 300 s | Where thunderstorms form |
| Warm and cold spells | 900 km | 6000 s | Temperature departures |
| Patches | 45 km | 2400 s | Altocumulus and fair-weather cumulus patches |
| Jet streaks | 160 km | 5000 s | Streaks of high cirrus |

### How often it rains

The rain is placed so that **the share of the time it rains follows the place's climate**:

- base share: `0.02 + 0.16 × precipitation / 800 mm`, kept between 2 % and 45 %;
- **up a slope** facing the steering wind it rains more (up to twice as often), **down a slope** less (down to half);
- **rain shadow**: when the highest ground 15 km or 35 km upwind stands more than 300 m above the place, the share is cut by up to 70 %;
- the final share is kept between 0.5 % and 70 %.

The model works out the moisture field's distribution once per world seed, so these shares come out true to the climate.

## The weather simulation (300 km around you)

On top of the moving systems, `WeatherSim` simulates the air itself on a grid that moves with the wind.

| Property | Value |
|---|---|
| Cell size | 3 km |
| Tiles | 32 × 32 cells (96 km), fixed to the world, so nearby players share their weather |
| Simulated area | 300 km around every player |
| Edge ring | another 100 km held at the large-scale weather: the air that flows in |
| Step | every 100 ticks (5 seconds), on a background thread; the transport is split into up to 8 sub-steps when the fastest air would move more than 6 cells (18 km) in one step (fast steering on a planet's westerlies, jets aloft), so fast weather is not slowed down |
| New ground | run forward 60 steps of 80 seconds (80 minutes of simulated time) before it is shown, so it appears fully developed |
| Unused tiles | dropped after 48 steps (4 minutes) nobody needs them |

What the simulation does each step:

- **Transport.** Every field is carried from upwind, each layer by its own wind (see *Winds by layer* below): the boundary layer's air and cloud with the wind in it, the middle layer's water with the ~500 hPa wind, the high layer's ice with the ~250 hPa wind, storm cells with the mean of the cloud layer. The air is carried at the model's speed (72 × the game's time, like everything else in the weather), so a 10 m/s wind moves weather 0.36 km per 5-second step. Cloud raised in one place drifts on and lingers while the air stays moist: plumes downwind of hills, anvil cirrus carried away from storms, rain bands that move as one. The boundary layer's temperature is carried reduced to sea level, so air cools as it flows up a slope and warms as it comes down. (With `weather.stage.3=off` the middle and high layers move 1.3 and 1.7 times as fast as the low cloud, in the same direction, as before.)
- **Air masses.** Air takes on the temperature and moisture of the surface under it, quickly when the surface is warmer (it stirs the air) and slowly when colder, and drifts back to the large-scale air mass over about four hours of play. Over the sea the surface is the water; over land the land, the day's heating included. Rain takes water out of the air.
- **The boundary layer.** It is deep (up to 3000 m) over land heated by the sun and over sea warmer than the air. Cold air flowing off land over warmer sea gets a deeper and deeper layer with distance: a clear strip off the coast, then **cloud streets**, then **open cells** further out. Warm moist air over colder water turns to stratus and fog.
- **Cloud** forms where the boundary layer reaches its condensation level (about 125 m higher for every degree between the air temperature and the dew point). It forms quickly and dries quickly in sinking air.
- **The ground.** Air rising up a slope makes cloud and rain; air sinking in the lee of a range dries out (rain shadow, gaps in the cloud); a strong wind over a ridge in stable air sets up **lee waves**.
- **Storms** come from the large-scale weather, from warm moist air over hot ground (air warmer than about 14 °C and moisture above about 8 g/kg) and from cold air over a much warmer sea.

Where the simulation has no tiles yet, the moving-systems model is used directly.

The bullets above describe the simulation with its physics switched off (`weather.stage.4=off`, the default for now). With `weather.stage.4=on` (experimental, see *Status* at the end of the next section) each cell is a column of air worked out as below.

## Cloud and rain physics (the simulation's columns)

Each 3 km cell holds a column of air: a **boundary layer** (temperature, water, depth) under three free layers: the **middle layer** (about 2.5-6.5 km, its vapour + cloud water and its cloud ice), the **high layer** (6.5 km to the tropopause, vapour and ice) and the **storm cells** in it. The free air's temperature is the air mass's: a profile no steeper than 6.5 K/km and no warmer aloft than a saturated parcel from the ground would be (convective quasi-equilibrium; a pseudo-adiabat table from Bolton's θe). Cloud, rain, snow, thunder and the cloud type all come out of this column; noise only places showers inside a cell. Each part can be switched off for comparison (`weather.stage.3` to `.6`, see [[HUD Settings and Maps]]).

Until the planet-wide circulation feeds it, the large-scale weather that moves over the area (fronts, highs, the steering wind, the climate-calibrated rain of the moving systems above) is the column's forcing (all closures, to be replaced by the circulation's own ascent):
- its rain becomes a **condensation forcing**: ascent with the first-baroclinic profile sin(πσ) through the column's moisture lapse, the rain divided by an efficiency of 1.5;
- inside its rain areas the air aloft is rising and saturates within half an hour of model time (the frontal cloud sheet); outside them it sinks and dries towards the large-scale humidity in 1.5 hours (6 hours at the fringes). The rain areas move with the slow steering wind while the air crosses them with the layer winds, so without the sinking their cloud would rain on far downwind;
- the free air is as dry as the climate: its humidity target is (0.10 + 0.70 × the day's humidity) × (0.55 to 1, from 300 to 1200 mm of annual precipitation).

The boundary layer exchanges heat and water with the ground and the sea (bulk formulas), entrains the drier free air at its top (5 mm/s, Stevens 2002), and grows at least until its dry adiabat meets the free air (encroachment). Everything after the condensation (how much cloud, whether and where it rains, rain or snow) is the column's own.

### Winds by layer (stage 3)

| Layer | Wind |
|---|---|
| Surface layer / boundary layer | the 10 m wind of the moving systems, raised with the neutral log law ln(z/z₀) to the middle of the boundary layer (z₀ 0.1 m on land, 0.2 mm at sea) |
| ~850 hPa (top of the boundary layer) | the boundary-layer wind turned and sped up as in an Ekman slab: **V_g = V_b + (C_D·|V_b| / (f·h)) k×V_b** (C_D 6·10⁻³ land, 2·10⁻³ sea, at most 1.2): the ground backs the wind by 10-40° |
| ~500 and ~250 hPa | **thermal wind** from the temperature field: **V = V_g + (g·Δz / (f·T̄)) k×∇T**, Δz 3.2 and 7.5 km, T̄ 255 K, the gradient of the sea-level air-mass temperature over blocks of 24 km; at most 45 and 90 m/s more than V_g |

f is the Coriolis parameter (2Ω sin φ on a planet, 10⁻⁴ s⁻¹ elsewhere, never below 3·10⁻⁵). The wind turns with height towards the cold air on the left (northern hemisphere): the high cloud ahead of a warm front crosses the low cloud at an angle, and **warm advection** (−V·∇T > 0) lifts the free layers by w = −κ·g·V·∇T/(N²·T̄) (thermodynamic method, κ = 0.25, N² = 1.2·10⁻⁴ s⁻²), the slow ascent that thickens cirrostratus into altostratus ahead of the rain.

### Clouds and precipitation (stage 4)

| Process | Model |
|---|---|
| Partial cloud | uniform sub-grid total water of half-width (1 − RH_c)·q_s (Smith 1990, the RH_c idea of Sundqvist et al. 1989), RH_c 0.8: cloud begins at 80 % relative humidity and covers the cell at 120 % of the grid mean's saturation. A boundary layer stirred by the sun or a warmer sea and without a capping inversion tops out in cumulus covering at most 35 %, not a sheet; the cloud in the boundary layer is at most 800 m deep |
| Drizzle from low cloud | Khairoutdinov & Kogan (2000): 1350·q_c^2.47·N_d^−1.79 in cloud, N_d 300 cm⁻³ over land and 80 over sea |
| Rain from middle cloud | Kessler (1969) autoconversion 10⁻³ s⁻¹·(q_c − q_c0), q_c0 0.3 g/kg sea, 0.7 land; accretion 2.2·q_c·q_r^0.875 (Klemp & Wilhelmson 1978) |
| Ice | Bergeron-Findeisen glaciation of supercooled cloud, fastest near −13 °C (30 min of model time), slow near 0 and below −30 °C; homogeneous freezing below −38 °C; deposition and sublimation towards ice saturation; ice to snow after Lin, Farley & Orville (1983); riming and aggregation by falling snow; cloud ice falls at 0.5 m/s (fall streaks from the high into the middle layer) |
| Cirrus | ice nucleates in the high layer as the vapour nears 130 % ice saturation (or water saturation if lower; the same sub-grid spread, so patches start a little below); clouds thinner than optical depth ~0.03 are not drawn |
| Seeder-feeder | rain and snow from above collect the boundary layer's cloud (heavier rain on hills under frontal cloud) |
| Evaporation of falling rain | Klemp & Wilhelmson (1978) ventilation formula in the clear part of each layer and below the cloud base; snow sublimates at 0.6 of it. The heat it takes cools the boundary layer (rain-cooled air, cold pools); rain that evaporates before reaching the ground is **virga** |
| Rain, sleet, freezing rain or snow | Bourgouin (2000) energy areas of the wet-bulb profile: the melting area aloft and the refreezing area below it, passed to the precipitation type at the ground |

### Mountains (stage 5)

Orographic rain follows the linear theory of **Smith & Barstad (2004)**: over a 768 km window around each player (recomputed every minute of play), the condensation source of air flowing over the terrain is, in Fourier space,

Ŝ(k, l) = C_w · iσ ĥ / (1 − i·m·H_w),  σ = U·k + V·l,  m² = (N_m² − σ²)/σ² · (k² + l²)

with C_w the uplift sensitivity and H_w the water-vapour scale height from the air's temperature, N_m = 0.005 s⁻¹ (m real for mountain waves that propagate upward, imaginary for decaying ones). It is added to the column's water: the paper assumes saturated air, so the uplift's part fades in from 60 % to 95 % relative humidity (air lifted a few hundred metres first only cools towards saturation), and the descent's drying scales with the humidity; so the windward slopes get cloud and rain and the lee dries out (**rain shadows**); the microphysics then decides how much falls and where (the paper's conversion and fall-out delays are left to it). Two closures: terrain wider than about 80 km (σ) is left out (a whole plateau lifting air is the large-scale weather's), and a range much higher than U/N lifts the air only by about U/N, the rest of the flow goes round it (Sheppard 1956; N = 0.01 s⁻¹).

### Showers and thunderstorms (stage 6)

The boundary-layer parcel is lifted through the column: **CAPE and CIN**. Convection starts where the boundary layer's turbulence can overcome the CIN (Mapes 2000: rate ∝ exp(−CIN/E), E larger over hot ground and over sea warmer than the air) or where slopes or warm advection lift the air through its level of free convection within an hour, and only as far as the air aloft is moist: dry air mixed into the plumes kills them (Bretherton, Peters & Back 2004; Holloway & Neelin 2009), so the rate rises from nothing at 50 % to full at 80 % relative humidity of the middle layer. It then removes the CAPE in an hour of model time (CAPE closure, Fritsch & Chappell 1980, Kain & Fritsch 1990): 70 % of the condensed water rains out (a quarter of that evaporates in downdrafts, cooling the air: cold pools), 30 % is carried into an anvil (high layer) or a middle cloud. Cells whose top passes the −10 °C level are thunderstorms. A cell's convective rain falls in showers covering 10-35 % of the cell (more for organised storms), placed by drifting noise; the cell's total rain stays the physics'.

### Cloud type

The type is read off the state, layer by layer: **cumulus** where thermals reach their condensation level inside the boundary layer by day, **towering cumulus** and **cumulonimbus** from the convection, **stratocumulus** under an inversion at the top of the boundary layer, **stratus** with a base under 200-500 m in stable air, **nimbostratus** under thick middle cloud in steady rain; **altocumulus** and **altostratus** by the middle layer's cover and water, **cirrus** and **cirrostratus** (a sheet thick enough to see) by the high layer's ice. **Lenticular** clouds where stable air (N² of the middle layer) flows fast enough over a ridge with moist air aloft, **lee-wave bands** where Scorer's criterion traps waves under a less stable layer, **cloud streets** for −h/L between 3 and 25 in a fresh wind and **open cells** over warmer sea beyond 25 (Weckwerth et al. 1999, Atkinson & Zhang 1996). The shader fields the client receives are unchanged (low cover and form, middle, high, lenticular, streets, open cells, waves), so no shader pack needs changing.

### Status (why stages 4-6 are off by default)

Headless runs on the test world (5 model days of summer around one player, the climate from the terrain model) give the same rain frequency over the whole area as before (27 % of the time against 28 %, rain level above 0.15) and 18 % more rain, but not yet the same **distribution**: seas under dry climates rain about twice as often as the moving systems say, land in wet mountain climates less than half as often (25 % against 65 %). On a synthetic coast with a 2.5 km ridge it rains 14 % of the time against 23 %. Cloud types come out as roughly 14 % cumulus, 43 % stratocumulus, 11 % stratus, 7 % nimbostratus, 5 % towering cumulus, 3 % cumulonimbus, 10 % altostratus, 8 % altocumulus, 3 % lenticular, 28 % cirrostratus and 5 % cirrus. The sim costs about 2.5 times as much (about 140 ms instead of 40 ms per 5-second step on a busy 4-core machine, plus 30 ms of large-scale forcing either way). Until the planet-wide circulation replaces the moving systems as the forcing and the rain is calibrated per climate cell (as the climate maps require), the physics stays a switch to try; `weather.stage.3` (layered winds) is on.

## Rain, snow and thunder

Every place has a **rain level** from 0 to 1 that changes smoothly in space and time.

| Threshold | Meaning |
|---|---|
| rain level above **0.15** | Rain or snow falls (snow settles, you see rain, the ground gets wet). Below it nothing falls: the faint edges and tails of rain areas bring no rain. |
| thunder level above **0.3** | A thunderstorm stands over the place: lightning can strike there. |

On the client the rain you see rises from 0 at the 0.15 threshold to full strength at rain level 1. The thunder you see is the thunder level times that visible rain.

**Thunderstorms** form in heavy rain (rain level above 0.4) inside a storm cell, where it is warm (from about 10 °C, fully at 22 °C) and wet (more with more annual precipitation), and more readily up slopes. Rain bands and storms also blow harder: they add 3 m/s (rain) and 4 m/s (thunder) to the wind in its own direction.

**Rain or snow** is decided by vanilla's rule for the biome: snow when the biome's temperature is below 0.15. For the mod's biomes the biome temperature is the **real air temperature** with the season: `0.15 + 0.045 × (T − 1 °C)`, so snow falls at about **1 °C and below**. On the server `T` is worked out at each block (the climate carried to the block's height by the lapse rate, plus today's weather); on your client it is the temperature the weather display shows, for whether you see rain or snow. Permanent ice and sea ice (biomes whose own temperature is 0 or below, and the five sea-ice biomes with vanilla's frozen-sea patches) take the colder of the air and their own temperature shifted by today's weather, so they are never warmer than the land beside them. **Lakes and rivers freeze only on cold days**: the day's mean at or below −2 °C, or the air at or below −5 °C (and the air below the snow line, as vanilla asks); a frosty night in a mild winter brings snow but leaves the water open. Vanilla's cooling with altitude is switched off for the mod's biomes, because the model's climate already includes altitude.

**Thaw.** Vanilla melts snow and ice only by block light, so snow from a cold winter would stay all year. Where the air at the ground is at least 3 °C, each column vanilla picks for snowfall (the same columns at the same rate) loses one snow layer; its ice turns back to water when, in addition, the day's mean is above 0 °C. Only plain snow layers, and plain ice lying on water or with water beside it (what freezing makes: ice placed on dry ground stays), in the mod's biomes that are neither permanent ice nor sea ice; snow blocks, packed ice and blue ice are left alone.

**Rivers** run faster after rain upstream: the current is increased by up to 60 % by the rain of the last ten minutes at that place.

## Wind-driven rain, snow and leaves

Rain and snow slant with the wind, in vanilla rendering and in shader packs (they draw vanilla's weather geometry; the patched Photon then switches its own fixed 30° tilt off, see [[Shaders and Photon]]).

| | Value |
|---|---|
| Wind used | The open-air wind of the area with its gusts, veering with the gusts, eased over about 0.6 s |
| Fall speed | Rain 6.5 m/s; snow 1.0 m/s (dry, -3 °C and colder) to 1.6 m/s (wet, 1 °C and warmer) |
| Slant (horizontal per vertical) | wind / fall speed, softly capped: rain at most 1.2 (50°), snow at most 2.5 (68°); ±12 % from column to column |
| Examples | 3 m/s: rain 24°, snow 58-64°; 8 m/s: rain 43°, snow 68°; 15 m/s: rain 49° |
| Shelter | Each column is drawn only above the heightmap of every block column its slanted line passes through (vanilla's rule along the slant): never inside buildings or under eaves; a dry lee about wall height × slant long behind walls |
| Splashes | Only where the slanted rain reaches; pushed a little downwind |
| Falling leaves | Carried towards about 0.7 × the wind (35 % of that inside the canopy), fall at about 1.2 m/s, lift and flutter in gusts; vanilla below 0.5 m/s |
| More leaves in gusts | Above 3 m/s: extra leaves = 5 × smoothstep(3, 15 m/s)^1.5 × vanilla's chance; × 4 for oak, birch and dark oak around 17 October (Sep-Nov) where the air is below 20 °C; × 0.4 where the leaves cannot see the sky; at most 60 extra a tick; halved with Particles: Decreased, none with Minimal |

Settings (Clouds & Shader Packs → Weather Visuals): **Rain Slants with Wind** (`wind_slant`, on), **Leaves Drift with Wind** (`leaf_drift`, on), **Leaves in Gusts** (`leaf_release`, 0-300 %, 100). Another shader pack that tilts rain itself adds its tilt on top. For testing, `-Dtd.slant.test=u,v` forces a wind (m/s, east and south) and `-Dtd.slant.debug=true` logs the slant each second.

## Clouds

The weather describes the sky in several layers. Without a shader pack you see vanilla clouds; with a shader pack that reads the weather (see [[Shaders and Photon]]) every type is drawn.

| Layer | Types | Where it comes from |
|---|---|---|
| Low, heaped | Fair-weather cumulus, towering cumulus, cumulonimbus | Sun heating the ground on warm afternoons (none in the cold, in very dry air or over the cooler sea); storms |
| Low, layered | Stratocumulus, stratus, nimbostratus, fog | Steady frontal rain (nimbostratus), damp still air at night and in the morning, cool air, warm air over cold water |
| Middle | Altostratus, altocumulus | The cloud shield ahead of and over the rain; patches where the air aloft is moist; storm outflow |
| High | Cirrus, cirrostratus | Further ahead of the rain still; streaks along the jet; anvils of storms |
| Wave clouds | Lenticular | In the lee of high ranges (ridge above about 900 m) in a strong wind with moist air, not in rain |
| Organisation | Cloud streets, open cells, lee-wave bands | From the simulation, see above |

The systems' cloud cover goes from clear to overcast over a wide fringe (tens of kilometres, several minutes of play), so partly cloudy skies are common.

**Clouds drift with the wind of their own layer** at your position (never the sheltered wind where you stand), instead of always westward: the low layer with the wind near the cloud base, the middle and high layers with the faster winds aloft (cirrus typically 2-4 times as fast as the low clouds, in its own direction). A layer moves at its true speed at every world scale: 10 m/s carries it 12 km of the world per game day. A change of wind is eased in over 5 seconds, so the clouds never jump. Vanilla clouds follow the low layer's rule at their own height and glide at frame rate. The mod's shader packs move all their cloud noise with the low layer for now; the middle and high layers' drift is handed to packs as `uCloudDriftMidXZ` / `uCloudDriftHighXZ` (see [[Shaders and Photon]]).

## Seasons

The weather follows the 365-day calendar (`Seasons`). **The world has one hemisphere**: everywhere January is midwinter and July midsummer, as the calendar says. Nothing uses a latitude; how strong the seasons are comes from each place's climate.

| Part | How |
|---|---|
| Temperature cycle | The day's mean temperature runs `A × −cos(2π (day − coldest day) / 365)` around the annual mean. The half-range starts from `1.43 × BIO4 / 100` (for a sine-shaped year). The terrain model's BIO4 depends almost only on the mean temperature (14 °C SD in the cold, 7.6 at 10-15 °C, about 5 above 26 °C), right in cold and temperate climates but too high in the wet tropics and too low in hot deserts, so it is corrected: warm and humid places (sea-level mean 20-25 °C and up, P/PET 0.7-1.4 and up) keep down to 15 % of it (rainforests about 1 K); hot dry places (P/PET under 0.25-0.5) get up to 1.4 times it, but no warmest month above a 38 °C mean; wet temperate places (P/PET 0.8-1.5, mean 4-8 °C and up) keep 65 %. The result: about 13 K in a continental interior, 9-10 K around the Mediterranean, 10 K in a hot desert, 8 K on a wet temperate coast, 1 K in a rainforest. The coldest day is 27 days after the winter solstice inland, up to 37 days in maritime and tropical climates. |
| Sea surface | The sea's half-range comes from its own mean temperature, `0.45 × (27 − T)` between 0.7 and 5.5 K (the model's seasonality is a land climate's), coldest on 3 March and warmest in early September; air off the sea damps coasts. |
| Warm and cold spells | Away from the tropics they swing up to 1.4 times as far in midwinter and 0.6 times in midsummer; the upside of a hot summer's spells is damped (by up to half above a 28-36 °C day mean). |
| Rain season | The share of the time it rains is multiplied by a seasonal factor whose yearly mean is 1. Its strength comes from BIO15, its timing from the climate: winter rain (peak mid-December) where the rain is strongly seasonal (BIO15 45-65 % and up) and it is warm-temperate, sub-humid and not too continental (Mediterranean, hot ones included); spring rain (mid-March) in warm deserts; summer rain (20 July) where it is warm, humid enough and the rain strongly seasonal (monsoon, savanna); summer showers (5 July) where the year is continental; late autumn (10 November) elsewhere (oceanic, rainforest). Mixed climates blend smoothly. A wet season may rain up to 85 % of the time and a dry season down to 0.2 %; a precomputed gain keeps the year's mean share of rainy time at the climate's (totals within about 10 %). |
| Dry and wet seasons | Humidity and thunderstorms follow the season's rain; a dry season gives the day-night swing of a drier climate. |
| Sun | An effective latitude (from the sea-level temperature and `A`, 0 to 70°) makes the day-night swing up to 30 % larger in summer and smaller in winter (up to 70 % smaller from 50-70°, where winter days are short), and places the sun for the atmosphere data. Vanilla's day length (20 minutes, sunrise 06:00, sunset 18:00) is unchanged. |
| Underground | Caves keep nearly the annual mean: 10 % of the season reaches them. |

Examples from the model with the terrain model's own seasonality (mean daily maximum, January / July): Mediterranean lowland about 13 / 37 °C (16 / 32 on the coast with the sea air), with summer rain under 6 % of the year's; humid continental about −4 / 23 °C; subarctic about −25 / 19 °C; temperate with 600 mm about 4 / 28 °C; hot desert about 23 / 45 °C with its rain in spring; rainforest 27 / 30 °C all year. A monsoon climate gets 60-75 % of its rain from June to September.

`weather.seasons.scale` in `config/terrain-diffusion-mc.properties` scales the temperature cycle (1 = the climate's own, 0 = none, up to 2). `/time set` moves the season with the calendar; the simulation takes the new season at once after a jump of more than two days.

## Temperature where you stand

The temperature on the weather display and in `/td-weather` is worked out by `WeatherService.local` at your **eye position**:

1. **Climate at your height.** The climate's mean annual temperature is given at the mean ground of its cell. It is carried to your eye height with a **lapse rate** that depends on how wet the climate is:

   `lapse = -6.5 + 0.0015 × precipitation` °C per km, kept between -9.8 and -4.0.

   So a dry climate cools by 6.5 °C per kilometre of height, a wet one (about 1670 mm or more) by 4.0 °C. Your height is measured above sea level in world metres (blocks × metres per block, which depends on the world scale); below sea level counts as sea level.

2. **Today's weather.** The weather adds a **temperature anomaly**, made of:

   | Part | Size |
   |---|---|
   | Season | the day's mean against the annual mean, see [Seasons](#seasons) |
   | Warm and cold spells | up to about 6 °C either way, over hundreds of kilometres and hours of play |
   | Rain-cooled air | -2.5 °C at full rain |
   | Day-night swing | `(3.5 + 5 × aridity) × sun × day phase × (1 - 0.7 × cloud)`, sun 0.7 to 1.3 by season |

   Aridity goes from 0 (1200 mm a year or more) to 1 (200 mm or less), so the swing is about 2 °C either way in wet climates and up to 7 °C in deserts, damped by up to 70 % under full cloud. Once the simulation runs, the anomaly is the difference between the simulated air temperature and the climate, so it also includes air masses carried by the wind (cold air off the land, warm air off the sea).

3. **Underground.** If you are enclosed (a roof over you and no sky light at your eye) and the surface is more than 4 blocks above your eye, the air keeps the mean temperature of the surface above you: the day-night swing is left out, the season counts only 10 % and the rest of the anomaly (warm and cold spells, rain cooling) 30 %.

The **day phase** is +1 at 14:00 (the warmest hour) and -1 at 02:00 (the coldest).

The **Minecraft temperature** of the mod's biomes follows the air temperature, 0.045 per °C, with 0.15 (the snow line) at 1 °C; see [Rain, snow and thunder](#rain-snow-and-thunder).

## Humidity

Relative humidity follows the temperature through the day: the day's moisture (its dew point at the day's mean temperature) is held, so humidity is **high at dawn and lowest in the afternoon**.

- The day's humidity comes from the climate (about 30 % to 80 %, more in wet climates), is higher near rain and cloud, and lower in the fair weather far from the rain bands.
- In rain (rain level above 0.15) out in the open it is at least 88 % plus 10 % of the rain level.
- Underground it is at least 80 %.
- It is kept between 5 % and 100 %.

## Wind where you stand

The regional wind is the steering flow (2.5 to 7.5 m/s near the ground, stronger when the systems move faster) plus the turn of the air around lows and highs, plus the push of rain bands and storms. `LocalWind` then shapes it for the place you stand, by scanning the land in **16 directions** at distances of 2, 3, 5, 8, 12, 16, 24, 32, 48, 64, 96, 128 and 192 blocks. On the server it uses the loaded chunks (terrain, water, trees and buildings all count); beyond them, the terrain model's height tiles.

| Effect | What happens |
|---|---|
| **Shelter** | Hills, walls and trees on the side the wind comes from slow it, the more the higher they rise above your eye for their distance. Behind a low rise (10°) about 0.7 of the open wind, a wall close by (25°) about 0.3, a forest interior (35° and more) about a tenth. |
| **Exposure** | Out of any lee, on crests and cliff tops with nothing higher upwind, the wind blows up to 1.6 times the open wind. |
| **Channelling** | Where the land is open only along a line (a valley, a street, a forest aisle), the wind turns to blow along it, towards the end nearest its own direction. |
| **Height above the surroundings** | Standing more than 2 blocks above the mean of the tops around you (within 16 blocks), the wind grows, up to 1.6 times. |
| **Altitude** | The wind grows with height above sea level: 1 + altitude / 2500 m, up to 2.2 times. Summits and high plateaus are windy. |
| **Roofs** | Under a roof only what blows through the openings is left: the wind is multiplied by (sky light / 15)². A closed room or cave with no sky light has no wind. |
| **Cap** | The local wind never exceeds 45 m/s. |

`/td-weather` reports "(under cover)" when something is overhead and "(enclosed)" when no sky light reaches you.

Strong felt wind slows you, pushes you and animals, and stings unprotected eyes: see [Wind Hazards](Wind-Hazards.md).

## Gusts

The server also works out how **gusty** the wind is where you stand (the spread of gusts and lulls relative to the mean, from 0.06 to 0.6):

| Source | Adds |
|---|---|
| Base | 0.10 |
| Rough surroundings (trees, buildings, broken ground within 16 blocks) | up to 0.20 |
| Being in the lee of something | up to 0.15 |
| Afternoon heating under a clear sky | up to 0.12 |
| Thunderstorm | up to 0.25 |
| Rain | up to 0.08 |
| Still, clear night (from about 21:10 to 06:50 on the game clock, cloud under 50 %) | the total is multiplied by 0.8 |

Your game turns this into actual gusts and lulls from noise on three time scales (about 20, 6 and 2 seconds), different in every game. Gusts are sharper than lulls: peaks of about 1.3 times the mean in the open and 1.7 times among trees and buildings. The wind also veers a little either way, light winds most. The weather display shows the open-air mean wind (over the last 2 seconds) and the expected peak gust, mean × (1 + 2.5 × gustiness).

**Indoors.** A roof or walls shelter only you: the wind you feel (and the "sheltered here" line of the weather display) drops (in a closed room to the draught of its doors and gaps only, see [[Indoor Temperature]]), but the plants, rain and shader wind of the whole view, and the wind sounds you hear from outside, keep following the **open-air wind** of the area (taken above the ground when you are in a cave).

## Wet ground and puddles

Your client keeps track of the water on the ground around you. It is used by the patched Photon pack to draw wet surfaces and puddles (see [[Shaders and Photon]]).

| Store | Holds | Fills | Empties |
|---|---|---|---|
| Wet film on surfaces | 1.5 mm | Rain wets surfaces within a few game minutes, even a drizzle | Evaporation, plus soaking into the soil (0.15 mm per game hour above 0 °C) |
| Puddles in hollows | 8 mm | The rain that surfaces cannot hold runs into the hollows (2.5 times the rain) | Evaporation, plus soaking away (1 mm per game hour above 0 °C) |

Rain intensity is taken as `8 × rain²` mm per game hour. Snow does not wet the ground.

**Evaporation** follows the sun (its height, thinned by cloud), the wind and how dry the air is: about 0.7 mm per hour at a sunny, breezy noon, 0.15 under a grey sky, a few hundredths on a still, humid night. In practice, once nothing falls:

| Conditions | Wet ground dries in about | Puddles dry in about |
|---|---|---|
| Sun and wind | 1.5 minutes of play | 4 minutes |
| Grey sky | 3 minutes | 6 minutes |
| Still, humid night | 8 minutes | 7 minutes |

Nothing dries in a frost, and puddles are not shown while frozen (they fade out between about +1 °C and -1 °C).

## Wind sounds

The mod plays the wind where you stand, from eight sounds that are synthesized (no recordings; made by `scripts/generate_wind_sounds.py`). They play in the **Weather** sound category, only in the overworld while regional weather runs.

| Sound | Starts at about | Notes |
|---|---|---|
| Breeze | 2 m/s | The wind itself, layer centred on 3.5 m/s |
| Moderate wind | | Centred on 7 m/s |
| Strong wind | | Centred on 13 m/s |
| Gale | | Centred on 22 m/s (subtitle "Gale howls") |
| Gust swell | | Played once at the onset of each gust (subtitle "Wind gusts") |
| Rustling leaves | 1.5 m/s | Where leaves are around |
| Whistling grass | 3 m/s | Where grass, ferns, dry grass or bushes are around |
| Blowing sand or snow | 6 m/s | Where sand is around, or snow when the air is below -2 °C; not when wet (subtitle "Sand blows") |

How it works:

- **Silent below 2 m/s** (calm and light air). Loudness grows with the logarithm of the speed and is full at 28 m/s. The four wind layers crossfade smoothly by speed.
- **Gust swells** play when the wind rises more than 18 % above its mean, at most once every 2.5 seconds and three at a time.
- **Shelter**: 17 rays from your eye (8 level, 8 rising at 45°, 1 straight up) look up to 12 blocks for walls and roofs; leaves let 85 % through per block. In a building or a slot canyon the bright layers give way to a low roar, everything is quieter and lower pitched. Deep in rock (from about 4 to 24 blocks of rock overhead, far from any opening) nothing is heard. Under water the wind is silent.
- **Exposure** (0.8 to 1.45): louder on high ground (up to 30 % more between 300 m and 2500 m above sea level) and on open land: mountain peaks +15 %, mountains and ice +10 %, beaches, oceans, deserts, badlands and snowy plains +8 %, plateaus and hills +5 %; quieter in jungles and swamps (-12 %) and forests (-8 %). The land type comes from the biome's `c:` tags.
- **What grows around** is sampled from 16 random columns within 14 blocks every tick and averaged over about two seconds.

Volume follows the **Weather** slider in Music & Sounds plus the mod's own sliders (see [[HUD Settings and Maps]]). Nothing plays when the Weather or Master volume is at 0.

## Sounds around you (positional)

Besides the wind where you stand, the mod places sounds in the world where they come from: in the tree crowns, on grass, sand and shores and at river banks. They are synthesized too (19 files, about 1.5 MB, made by `scripts/generate_ambient_sounds.py`), driven by the weather at their place, and play only in the overworld while regional weather runs. Leaves, grass, sand and the wind play in the **Weather** category; rivers, lakes and surf in **Ambient/Environment**.

| Sound | When | Notes |
|---|---|---|
| Leaves | from 1 to 3 m/s | In the actual canopy around (clusters of leaf blocks); broadleaf or needles (`#terrain-diffusion-mc:needle_leaves`, spruce by default) and a light or strong loop by the mean wind; louder in gusts; duller when wet |
| Grass & crops | from 2.5 m/s | Grass, ferns, bushes, dry grass, crops, sugar cane, bamboo, flowers; quieter in heavy rain |
| Drifting sand | from 6 m/s | Exposed sand, dust (the wind-hazard sand and dust tags), and dry snow below -2 °C; grows with the cube of the wind; none on wet ground |
| Streams and rivers | always | Babble, rush or rapids by width, current and broken water (drops, flowing water); louder after rain (subtitles "River rushes", "Rapids roar") |
| Lakes | always | Soft lapping on lake shores, a little more with the lake's waves |
| Surf | always | The wash between breakers and breakers one wave period apart, bigger in sets of three; small slaps, breaks or crashes by the wave height. Waves come from the weather's sea state (wind sea over the fetch); breaking power grows as height squared times period (subtitles "Waves break", "Surf crashes") |
| Distant surf | big surf | Heard from the nearest shore up to 96-160 blocks away, further for bigger surf, when no near shore is heard |
| Wind direction | from 2 m/s | Part of the wind (25-90 %) is heard from where it blows, more in the open and on ridges, at the same total loudness (equal-power split); indoors it comes through the largest opening (a door, a window) |
| Gale whistle | from 15 m/s | Round a wall or corner 2-6 blocks upwind of you (setting) |

How it works:

- **Scanning**: chunks within 4 of you are summarised in four 8x8-block cells each (leaf mass, grass, loose sand, sea and lake shore, river banks, width, current and rapids, ground height). One chunk is read per tick (four after joining or a teleport) within 0.25 ms, and re-read after 30 s. River current comes from the terrain's own flow data in single player, and from the blocks (surface drop, flowing water) on a server.
- **Selection**: every half second nearby cells of a kind are grouped into clusters; each gets a volume from the weather at its place, and the most audible play, at most 10 at once by default (4-16) with caps per kind (leaves 3, grass 2, sand 1, rivers 2, lakes 1, surf 2, distant surf 1, wind 1, whistle 1). A playing sound keeps its place unless a newcomer is 1.25 times as audible and it has played 2 s; sounds fade in and out over about a second, so they crossfade as you move.
- **Occlusion**: a ray from your ear to each sound every half second counts the blocks between (solid 1, other obstacles 0.5, leaves 0.12, water 0.3), which lowers the volume and slightly the pitch. Indoors, sounds out under the sky take the lesser of that and your shelter, not both. Under water everything is faint.
- **No doubling**: while these play, the wind handler's all-around leaves, grass and sand drop to 35 % as a soft bed, and its wind layers give the directional wind its share. With the **AmbientSounds** mod installed, the setting *With AmbientSounds* (auto: reduced) lowers the overlapping forest, water and surf sounds.

Settings are on the Sounds page (see [[HUD Settings and Maps]]). `/td-ambient status` lists what plays (kind, distance, volume, occlusion) and the scanner's cost, `/td-ambient cells` the best clusters near you, `/td-ambient probe` the wind, waves and shelter where you stand.

## Calendar and time of day

The mod counts a **365-day calendar** from the overworld clock:

- Day 0 is **1 January of Year 1**; every game day counts, sleeping included.
- The date changes at 06:00 on the game clock (every 24,000 ticks).
- Months have their usual lengths (31, 28, 31, 30, ...); there are no leap years.
- It is shown as "14 Mar, Year 1" by the calendar display ([[HUD Settings and Maps]]).

Time of day used by the weather: tick 0 of a day is 06:00, 6000 is noon, 18,000 is midnight; one game hour is 1000 ticks.

## The `/weather` and `/td-weather` commands

**`/weather clear|rain|thunder`** (vanilla) still works and overrides the regional weather **everywhere** for its duration:

| Command | Effect while it lasts |
|---|---|
| `/weather clear` | No rain or thunder anywhere; cloud cover at most 30 % |
| `/weather rain` | Rain level at least 0.8 and full cloud everywhere |
| `/weather thunder` | Full rain and a thunder level of at least 0.8 everywhere |

When it runs out, the regional weather returns.

**`/td-weather`** reports the weather where it is run, in one line of this form:

```
<date>: <T> °C (<±anomaly> against the annual mean, of which season <±season>), humidity <h>%, rain <r>%, thunder <t>%, cloud <c>%;
wind here <v> m/s from the <direction>, gustiness <g>[ (under cover)|(enclosed)]; regional wind <v> m/s from the <direction>
```

It gives the date, the temperature and its departure from the annual mean (and how much of that is the season), humidity, rain, thunder and cloud levels, the local wind (speed, the direction it comes from, gustiness, "(under cover)" or "(enclosed)"), and the regional wind. It only works in a Terrain Diffusion overworld with `weather.regional=true`.

## What the weather changes in the game

| Game system | Under regional weather |
|---|---|
| Sky darkening, rain and snow you see | Follow the weather where you stand |
| Thunder darkening | Follows the thunder level where you stand |
| Snow layers | Settle only where it snows at that place (air at about 1 °C or below); melt a layer at a time above about 3 °C |
| Water freezing | On days with a mean of −2 °C or below (or air at −5 °C); the ice melts again above about 3 °C once the day's mean is above 0 °C |
| Lightning strikes | Only in chunks under a thunderstorm |
| The game's "is it raining here" check | Asked of the weather at that block |
| Vanilla clouds | Drift with the low cloud layer's wind |
| River current | Faster after rain upstream |
| Crop growth | Follows the season's temperature, frost, heat and water at each crop (see [[Farming and Soil]]) |
| Rooms | A closed room has its own temperature from its blocks' insulation, leaks, heat sources, sun through glass and the ground; the display shows it beside the outdoor one (see [[Indoor Temperature]]) |
| Vanilla's world-wide weather cycle | Switched off; the world-wide rain and thunder levels are 0 unless a `/weather` command is in force |

## What is not there (yet)

These are **not** on this branch:

- **Seasons are a first version.** The terrain model's seasonality hardly tells oceanic from continental climates of the same mean temperature, so a dry-ish temperate place gets central-European winters and the coldest interiors stop near −25 °C in January; monsoons peak in July rather than before the rains; monsoon and desert rain totals can run up to about 10 % above the climate's; leaf colours do not change.
- **No felt temperature, wind chill or temperature effects on players.** The display shows the air temperature.
- **No wind hazards.** The wind does not push, slow or blind players or mobs (only river water carries things).
- **Rain does not put out fires locally.** Fire still asks vanilla's world-wide rain flag, which under regional weather is only set by `/weather rain` or `/weather thunder`.
- The simulation radius is fixed at about 300 km.
- A few `weather.*` keys are read from `config/terrain-diffusion-mc.properties` for weather work still in development (`weather.physics`, `weather.fine`, `weather.calibration`, `weather.debug.perf`). On this branch they change nothing (no physical weather is installed yet, so `weather.physics=physical` still runs today's weather). `weather.sim.radiusKm` (default 300) only sets how far the coarse weather pages sent to the client reach. `weather.micro=diagnostic` switches on an **experimental micro-climate** (cold-air pools in hollows and valleys, thermal belts on slopes, valley and lake breezes) in the new open-air weather the server sends; it is **off** by default and not tuned for play yet. See [[HUD Settings and Maps]] for every config key.

Known quirk: wind on exposed summits and in canyons can read unrealistically high (well over 150 km/h on an alpine scree slope, for example).

## Quick reference

| Quantity | Value |
|---|---|
| Weather update sent to each player | every 20 ticks (1 s) |
| Client falls back to vanilla after | 100 ticks (5 s) without an update |
| Simulation step | every 100 ticks (5 s) |
| Simulation cell / radius / edge ring | 3 km / 300 km / 100 km |
| Rain falls above rain level | 0.15 |
| Thunderstorm above thunder level | 0.3 |
| Lapse rate | -6.5 + 0.0015 × precipitation °C/km, between -9.8 and -4.0 |
| Warmest / coldest hour | 14:00 / 02:00 |
| Day-night swing | 3.5 °C (wet) to 8.5 °C (dry) either way, up to +30 % in summer and −70 % in a high-latitude winter, up to 70 % less under cloud |
| Warm and cold spells | up to about 6 °C either way |
| Rain cooling | -2.5 °C at full rain |
| Minecraft temperature (mod biomes) | 0.15 + 0.045 × (T − 1 °C): snow and ice at 1 °C and below |
| Freezing / thaw | water freezes on days with a mean ≤ −2 °C; snow layers melt above 3 °C, ice above 3 °C with a day's mean above 0 °C |
| Seasons | one hemisphere, coldest day ~18-28 Jan, warmest ~mid/late July; amplitude from BIO4 (bias-corrected); sea coldest 3 Mar |
| Steering wind changes every | 1800 game seconds (1.5 game days) |
| Local wind scan | 16 directions, 2 to 192 blocks |
| Local wind cap | 45 m/s |
| Gustiness range | 0.06 to 0.6 |
| Displayed gust | strongest of the last 10 s |
| Wind sounds silent below | 2 m/s |
| Calendar | 365 days, starting 1 Jan, Year 1 |
