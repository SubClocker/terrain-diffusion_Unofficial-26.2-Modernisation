# Weather and Climate

In a Terrain Diffusion overworld the weather is **regional**: rain, snow and thunderstorms are local, they move across the land with the wind, and every place has its own temperature, humidity and wind. This replaces vanilla's single world-wide weather cycle.

This page explains what the weather does and how the numbers you see are worked out. Everything here comes from the mod's code (`weather/` package). For the on-screen display see [[HUD Settings and Maps]]; for clouds drawn by shader packs see [[Shaders and Photon]]; for other mods see [[Compatibility]]; for crops see [[Farming and Soil]].

**Contents**
- [When regional weather runs](#when-regional-weather-runs)
- [The layers of the weather](#the-layers-of-the-weather)
- [Climate: the starting point](#climate-the-starting-point)
- [Moving weather systems](#moving-weather-systems)
- [Planet worlds: the whole-planet weather model](#planet-worlds-the-whole-planet-weather-model)
- [The weather simulation (300 km around you)](#the-weather-simulation-300-km-around-you)
- [Rain, snow and thunder](#rain-snow-and-thunder)
- [Snow on the ground](#snow-on-the-ground)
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

Apart from the snow on the ground, nothing about the weather is saved. After a restart the weather starts again from the large-scale pattern, which is the same for the same world seed and game time.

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

### How often and how hard it rains

The moving systems carry the climate's water: over time, **as much rain falls at a place as its climate map says, never more** (the long-run precipitation is what the air brings in plus what evaporates there, and the climate map is that, observed). Each day that water falls on rain areas of the moving field whose size and intensities follow observed rain statistics:

- **How hard: the wet-hour intensity.** The mean rate of an hour with rain (at least 0.1 mm) is **I = 1.2 mm/h × e^(0.06 (T − 15 °C))**, with T the day's mean temperature (climate plus season, kept between −15 and 30 °C). The rain rates grow with the water a saturated column holds, by Clausius-Clapeyron's 6-7 %/K (Trenberth et al. 2003): about 0.5 mm/h on a 0 °C winter day, 1.2 mm/h at 15 °C, 2 mm/h at 24 °C.
- **How often: the share of wet hours** is the day's mean rate (annual precipitation × the season's share / 8766 h; on a planet the GCM's bias-corrected rate now) divided by I, at most 90 %; where the year's water needs more than that, it rains harder instead. At the same amount it rains more often and more lightly in winter, less often and harder in summer, as stations record (KNMI: in winter it rains more often and longer but lightly, in summer shorter and harder).
- **Inside the rain areas** the rates follow a stretched exponential (Weibull, exponent 2/3, the form Wilson & Toumi 2005 derive for heavy rain), from nothing at the edges to the cores: a few heavy hours carry much of the water. The field's moisture ranks each place inside the rain area, so the pattern stays smooth and moves with the systems; the area is just large enough that the hours of at least 0.1 mm/h are the share above. Rain level and rate are tied as everywhere in the mod: rain = √(P / 8 mm/h), level 1 = 8 mm/h and more.

**The rule against observations** (the share of hours with measurable rain, ≥ 0.02-0.1 mm/h):

| Source | Share of wet hours | Notes |
|---|---|---|
| Trenberth & Zhang (2018), CMORPH hourly, 0.25° | 11.0 % near-global (60° S-60° N), 8.2 % land, 12.1 % ocean | under 4 % in deserts, over 30 % in the ITCZ, ~10 % elsewhere; 35 % more at 1° (larger boxes catch more rain) |
| Beck et al. (2020), PPDIST, gauge-trained 0.1°, 3-hourly ≥ 0.1 mm | 12.2 % global, 7.4 % land, 14.3 % ocean | 3-hourly counts run about a quarter above hourly ones (Trenberth & Zhang): ~6 % of land hours |
| Dai (2001), 15,000 stations' present-weather reports | showery rain under 10 % of the time over most land, over 20 % in the northern summer; drizzle 5-15 % over mid- and high-latitude seas | land showers peak in summer, the sea's in winter |
| This rule | land mean (~770 mm/yr, rain mostly near 20 °C): ~5.5 %; a 250 mm desert at 22 °C: 1.7 %; De Bilt (855 mm, 10.5 °C): 11 % for the year, 15 % in winter, 7 % in summer | |

The old rule (`0.02 + 0.16 × P / 800 mm`) gave rain 22 % of the time at 1000 mm a year, 2-3 times the observations, and the moving systems then rained at 8·r² with r near 1 in their cores (5-8 mm/h). With the storms and the lingering rain of the simulation on top, the default rained 2-8 times too often and 7-9 times too much over a region (see *Default rain: the water budget* below).

**Today's wind over the ground.** The climate map has no wet and no dry side of mountains: over ranges at least 1000 m high the year's rain on the windward side is 1.00 to 1.04 times that of the lee (median, recorded parts of two planets; 0.98 in one endless world). The regional simulation moves the day's rain by today's wind: more where the air blows up a slope, less in the lee of high ground upwind, by a factor divided by its own mean over the steering wind's directions, so the year's total is kept. The moving systems' cloud shields still widen up slopes and thin in the lee as before.

## Planet worlds: the whole-planet weather model

On a **planet world** (a world that wraps round east-west and has poles; see [[Terrain and Scales]]) the weather systems are not steered by noise. A **general circulation model (GCM)** of the whole planet runs beside the game. Its winds carry the regional weather, and its rain bands, fronts and cyclones decide where it rains. Endless worlds are unchanged. Config key: `weather.planet_gcm` (default `true`).

What it gives that the noise steering could not:

- **Trade winds** blowing from the north-east and south-east towards an **ITCZ** that moves with the seasons and bends over warm continents (monsoons).
- **Subtropical highs** with dry, calm weather and deserts on the eastern sides of the oceans.
- **Westerlies with storm tracks**: lows that form, deepen and move east with their fronts, and highs between them. Weather comes in spells.
- **Polar easterlies** and polar highs.
- Each latitude moves the weather at its own speed and in its own direction: east in the westerlies, west in the trades.

### The model

The model follows SPEEDY (Molteni 2003; Kucharski et al. 2006, 2013), a widely used simplified GCM, as closely as practical.

| Part | What it is |
|---|---|
| Equations | Hydrostatic primitive equations in σ = p/p_s coordinates: vorticity, divergence, temperature, specific humidity and ln p_s (Hoskins & Simmons 1975) |
| Resolution | Spectral, triangular truncation T30 (about 400 km), 96 × 48 Gaussian grid, SPEEDY's 8 σ levels (0.025 to 0.95) |
| Vertical | Simmons & Burridge (1981) energy-conserving σ discretisation, centred vertical advection |
| Time step | 40 model minutes; semi-implicit for gravity waves (centred, α = 0.5), leapfrog with the Robert-Asselin-Williams filter (Williams 2009; ν = 0.05, α = 0.53) |
| Diffusion | ∇⁸, 2.4 h at the truncation limit, with SPEEDY's corrections over orography for temperature and humidity; extra ∇² diffusion and a 30-day drag on the zonal-mean flow in the top layer |
| Physics (SPEEDY v41) | mass-flux deep convection; large-scale condensation; diagnosed clouds; 2-band shortwave and 4-band longwave radiation; bulk surface fluxes with a skin-temperature energy balance; vertical diffusion and shallow convection |
| Sun | daily-mean insolation from the mod's own sun (declination 23.44° sin(2π(doy − 80)/365), 365-day calendar) |
| Planet | the planet's own radius (its circumference / 2π), Earth's rotation rate and gravity |

Its dynamical core is written after SpeedyWeather.jl v0.18 (MIT licence), the physics line by line after the MIT-licensed SPEEDY v41 physics routines (Kucharski & Molteni). As in SPEEDY the physics is computed from the older of the two leapfrog time levels, and negative humidity is set to zero before the physics sees it. Differences from SPEEDY: the boundary conditions (below), the sun (the mod's declination formula, daily-mean insolation), and the planet's radius.

**Equations (σ coordinates).**

- Vorticity and divergence: ∂ζ/∂t = k·∇×F, ∂D/∂t = ∇·F − ∇²(E + Φ + R T_ref ln p_s), with F = ((ζ + f) v − R T′ ∂ln p_s/∂x − σ̇ ∂u/∂σ + F_u, −(ζ + f) u − R T′ ∂ln p_s/∂y − σ̇ ∂v/∂σ + F_v), E = (u² + v²)/2.
- Temperature: ∂T/∂t = −∇·(V T′) + T′ D − σ̇ ∂T/∂σ + κ T ω/p + Q.
- Humidity: ∂q/∂t = −∇·(V q) + q D − σ̇ ∂q/∂σ + S.
- Surface pressure: ∂ln p_s/∂t = −V̄·∇ln p_s − D̄ (bars: vertical means).
- Hydrostatic: Φ_k = Φ_s + Σ R T ln(σ ratios) from the ground up.

### The ground under the model

SPEEDY reads observed climatologies. A planet has none, so they come from the planet's own climate map, averaged over each model cell (36 samples per cell):

| Field | From |
|---|---|
| Land fraction, orography | the map's elevation |
| Land temperature through the year | the map's temperature, brought to the model's orography with the map's own lapse rate, plus the mod's seasonal cycle (Seasons), half a year apart in the south |
| Sea surface temperature | the water's temperature on the day, or the ice's where ice covers it ([SeaSurface](#warm-and-cold-streams-of-the-sea)) |
| Sea ice | the share of ice on the day, from the same place (albedo 0.6) |
| Snow cover | a prior: full below −3 °C, none above +2 °C; ice sheets (annual mean below −12 °C) all year |
| Bare-land albedo | a prior: 0.13 (wet) to 0.33 (desert) from the humidity index P/PET |
| Soil water availability | a prior from the same index |

The land temperature has SPEEDY's land model on top: a 1 m soil layer whose departure from the climatology follows the day's net heat flux into the ground and decays over 40 days, so a sunny spell or a snowy week warms or cools the land.

### Coupling to the regional weather

| | |
|---|---|
| Clock | one model day per game day (72 model seconds per game second, as all the weather); the model runs a few model hours ahead of the clock on its own low-priority thread |
| Published | every 2 model hours (100 game seconds); the regional weather blends the two states around the moment linearly in time and bicubically in space |
| Steering | the GCM's 850 hPa wind, × 72, and stretched east-west by 1/cos(latitude) because the world's x covers the whole circumference at every latitude (capped at ×4 near the poles) |
| Rain | the GCM's precipitation, corrected to each place's own climate (below), sets the share of the area raining: 1 − exp(−P / 12 mm/day), up slopes more, in rain shadows less, as before; the noise fields now only shape the rain inside the GCM's rain areas |
| Wind | the GCM's near-surface wind, plus the small-scale turn round showers and squall gusts |
| Textures | the sub-grid noise drifts with each latitude's mean 850 hPa wind |
| Free-air driver | the synoptic driver's 850/500/250 hPa winds, system translation, large-scale ascent and pressure anomaly come from the GCM |
| Middle and high cloud layers | the GCM's 500 and 250 hPa winds (with `weather.stage.3`, on by default), plus the thermal wind of the temperature structure finer than its grid (see *Winds by layer*) |
| Air aloft (with `weather.stage.4`) | the free troposphere's humidity targets are the GCM's own relative humidity at 500 and 300 hPa, the boundary layer's large-scale humidity its lowest level's; the large-scale condensation is the GCM's bias-corrected precipitation (its ascent and moisture convergence) spread over the rain areas, see *Clouds and precipitation* |

**Bias correction.** The GCM's rain at each moment is multiplied by the ratio of the place's own mean (the climate map) to the GCM's own long-term mean there, kept between 1/4 and 4. So the GCM decides *when* and *where in the region* it rains, and the climate map how much falls over a year. The GCM's long-term mean comes from its spin-up.

**Spin-up.** At a world's first start the model runs 400 model days from rest in the background (about 3 to 4 minutes on one low-priority core; the last 365 days give its rain climatology). Meanwhile the old noise steering is used. The boundary, the model's state and its rain climatology are saved in `<world>/terrain-diffusion/gcm/`, and a world that has them starts at once. The rain climatology is always that of the 400 days before the world's first day, so a world has the same one whenever it is made. If a file is lost or cut short (a power cut), only that one is made again: the boundary from the planet map, the climatology by a second run in the background while the weather goes on (the rain is not corrected until it is ready; the log names its start and its end), the state by a new run up to the present date. Forward clock jumps of up to 10 days (sleeping, `/time add`) are integrated; longer jumps keep the model's weather and move its date.

**Cost.** One 40-minute step takes about 13 ms on one core, about 0.5 s of CPU per model day. In play that is 36 steps per 20-minute game day: about 0.04 % of one core, plus a small cost to interpolate the published state. Memory: a few MB.

`/td-weather gcm` shows the model's state, its zonal means (850 and 250 hPa wind, rain, sea-level pressure by latitude) and its values where you stand.

### How close it is to Earth

Run headless on the EARTH preset planet, second model year, against Earth's climate (Peixoto & Oort 1992; ERA-Interim):

| | GCM | Earth |
|---|---|---|
| 250 hPa jets, annual | 35° N 24 m/s, 35° S 27 m/s | 30–45°, 25–35 m/s |
| Winter jets | NH (DJF) 34 m/s at 32° N, SH (JJA) 36 m/s at 32° S | 40+ m/s |
| Surface trade winds, 5–20° | −2.7 (N), −3.1 (S) m/s | −5 to −8 m/s |
| Surface westerlies | 3.3 m/s at 43° N, 8.5 m/s at 50° S | about 4 and 8 m/s |
| Polar easterlies | −1 to −3 m/s | −1 to −4 m/s |
| Winter Hadley cell (max mass streamfunction) | 15 × 10¹⁰ kg/s (DJF), 21 × 10¹⁰ kg/s (JJA) | 18–22 × 10¹⁰ kg/s |
| Tropical rain belt (centroid) | 4° S in February to 6° N in August | about 5° S to 10° N |
| Subtropical highs / SH subpolar trough (zonal-mean sea-level pressure) | 1005–1008 hPa / 985 hPa | about 1015–1020 / 985 hPa |
| Global precipitation = evaporation | 2.80 = 2.80 mm/day | about 2.7 mm/day |
| Net radiation at the top / at the surface | +1.8 / +1.1 W/m² | about 0 |
| Mean surface pressure, energy | constant to 0.3 hPa; seasonal cycle, no drift over two years | |

Against the planet's own climate map the GCM is 20 % wetter overall (2.80 against 2.32 mm/day). The typical local difference in annual rain is a factor of 1.6; on 18 % of the area it is more than a factor of 4, where the rain correction stops at its limit. Its near-surface temperature is 0.5 K colder than the map on average, RMS 3.3 K (land 2 K warmer, sea 1.5 K colder). The temperature you feel still comes from the map, not from the GCM. No nudging towards the map is needed to keep the model on track (the code has it, switched off).

### Known limits

- **Weak trade winds** (about half of Earth's) and subtropical highs that are too low; the steering in the tropics is weaker than it should be.
- **Rain at single grid points** in the tropics: SPEEDY's convection rains in 400 km blocks. The bias correction and the noise textures hide most of it, but the tropical rain areas are blocky.
- **Sea-level pressure over high ground** is extrapolated and noisy; `/td-weather gcm` shows it as it is.
- **Fast weather in the westerlies.** The GCM's 850 hPa wind at 45° is often 15–30 m/s, which at 72× and stretched by 1/cos 45° is 1500–3000 world metres per game second. The regional simulation limits its own movement to 1440 world metres per game second (2.4 cells per 5-second step), so the fastest spells move slower than the GCM says.
- **Priors**: snow cover, bare-land albedo and soil water come from simple rules on the climate map, not from a land-surface model.
- Warm and cold spells are still noise. The GCM's ω500 is not used directly: its precipitation (which is its condensation from ascent and moisture convergence) is the forcing, shaped inside its grid by noise.
- Steering on planets depends on the model's state, not only on place and time: two servers with the same seed agree only if their models ran the same days.
- No tropical cyclones: the model is far too coarse to make them, and there is no cyclone layer yet.
- Only tested headless; the in-game coupling has not been tried in a running game.

**References.** Molteni, F. (2003), Atmospheric simulations using a GCM with simplified physical parametrizations, Climate Dynamics 20. Kucharski, F., Molteni, F. & Bracco, A. (2006), Decadal interactions between the western tropical Pacific and the North Atlantic Oscillation, Climate Dynamics 26. Kucharski, F. et al. (2013), On the need of intermediate complexity general circulation models: a "SPEEDY" example, BAMS 94. Hoskins, B. J. & Simmons, A. J. (1975), A multi-layer spectral model and the semi-implicit method, QJRMS 101. Simmons, A. J. & Burridge, D. M. (1981), An energy and angular-momentum conserving vertical finite-difference scheme and hybrid vertical coordinates, MWR 109. Williams, P. D. (2009), A proposed modification to the Robert-Asselin time filter, MWR 137. Hartmann, D. L. (1994), Global Physical Climatology (daily insolation). Klöwer, M. et al., SpeedyWeather.jl (v0.18, MIT). Peixoto, J. P. & Oort, A. H. (1992), Physics of Climate (reference circulation).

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
- **Rain** is the moving systems' (see *How often and how hard it rains*), following them within about half an hour of model time (the time cloud water takes to become rain and fall out, τ_c + τ_f ≈ 2000 s: Smith & Barstad 2004). It follows them as a rate (mm/h), so the water is kept: following the rain level instead lost up to a quarter of the water where the systems move fast. Today's wind moves it about over the ground: more where the air blows up a slope, less in the lee, by a factor divided by its mean over the year's winds, because the climate map already holds the mean pattern. Deep boundary-layer cloud alone only drizzles (under 0.1 mm/h, Khairoutdinov & Kogan 2000) and shows no rain.
- **The ground.** Air rising up a slope makes cloud; air sinking in the lee of a range dries out (gaps in the cloud); a strong wind over a ridge in stable air sets up **lee waves**.
- **Storms** come from the large-scale weather's thunder cells, from warm moist air over hot ground (air warmer than about 14 °C and moisture above about 8 g/kg) and from cold air over a much warmer sea, only where the air around is moist enough (from nothing at 50 % to full at 80 % relative humidity: dry air mixed into the plumes kills them, Bretherton, Peters & Back 2004; Holloway & Neelin 2009). They build over about two hours of model time and die over about six once nothing feeds them (organised storm systems live 6-12 hours, single cells under one: Houze 2004). A storm rains in **showers** covering 10-35 % of its area at a time, each living about 36 model minutes (a convective cell's life, Byers & Braham 1949), at 4 times the day's wet-hour intensity (convective cores rain several times harder than the stratiform rain around them). The showers rain the boundary layer's own water: their mean rate takes it out of the air, so a storm can rain no more than the ground evaporates into the air and the air brings, and what the storms have rained over the last two model days is taken from the large-scale rain, so that both together rain the climate's water.

Where the simulation has no tiles yet, the moving-systems model is used directly.

### Default rain: the water budget

Until December 2026 the default weather (`weather.stage.3` on, stages 4-6 off) rained **2-8 times too often and 7-9 times too much** over whole regions (up to 37 and 24 times in dry classes). Headless runs of 7 model days after half a day of spin-up, around one player, on the test world (a mountain region and a lowland region, each with sea, from the terrain model's climate; summer = day 200, winter = day 20) and on planet EARTH (46° N, 111° W, under its GCM, summer). Rain counts at 0.1 mm/h and more, as the observations; the targets are the rule of *How often and how hard it rains* for the share of wet hours, and the climate map's rate for the season (annual precipitation × the season's share / 8766 h) for the amount, per class of the place (dry, middle, wet × sea, land below and above 800 m).

**Where the excess came from.** Over a whole region the amount over the climate's is the product of these factors (before; mountains summer / winter, lowland summer / winter, planet):

| Factor | as | aw | ls | lw | ps |
|---|---|---|---|---|---|
| Old share rule over the observed share | 2.58 | 1.18 | 3.12 | 1.48 | 1.83 |
| The moving systems' wet share over the old rule | 0.89 | 0.89 | 0.79 | 0.70 | 1.12 |
| Storms and deep boundary-layer cloud (wet share of the simulation's rain source over the systems') | 2.10 | 1.49 | 2.81 | 1.81 | 1.01 |
| Rain lingering 4-5 model hours after its source (wet share of the rain over its source) | 1.24 | 1.43 | 1.18 | 1.38 | 2.14 |
| Rain in a wet hour over the observed mean I(T) | 1.30 | 3.43 | 1.03 | 2.67 | 2.14 |
| **Amount over the climate's** | **7.8** | **7.7** | **8.4** | **6.9** | **9.4** |

- **The rain areas were water from nowhere.** The moving systems placed rain on the share of the old rule and made it rain at 8·r² mm/h with the level rising steeply into the areas, so most wet hours of the systems themselves were cores of r ≈ 1: 5.7-6.5 mm/h where observed wet hours average 0.7-1.7 mm/h. The systems alone rained 7.6-14 times the climate's water. Nothing tied the rain to the water the air carries.
- **Storms added their own rain on top**: the envelope of every storm (from the systems' storm cells, warm moist air over hot ground, cold air over warm sea) rained 0.9 × its strength (up to 6 mm/h) over its whole area for as long as it lived, about a model day; storms covered 16-99 % of the wet points. Deep boundary-layer cloud alone added 0.4 levels (1.3 mm/h).
- **The rain lingered**: it followed its source with a 4-5 model-hour lag, so the rain areas were smeared out behind the systems and rained longer than the systems did.
- **On a planet the GCM's rain is the budget** (its rate, bias-corrected, replaces the climate map's day rate). In the week measured it rained 1.54 times the climate map's rate for the season over the region (1.2-2.2 times by class), so the planet run stays wet after the fix: the simulation now rains the GCM's water (1.03 times it), not 7-14 times it. Whether that is a wet week or a summer bias of the GCM there, 7 days cannot tell; the GCM's July over annual rate in the cells near 46° N 111° W (0.13-1.05) shows no bias of 3 as the earlier 3-day runs suggested, which was a wet spell.

**What changed** (each physical, no overall factor):

1. The systems' rain follows the observed share and intensities (*How often and how hard it rains*), and carries the day's rate, so the large-scale rain is the climate's water.
2. Today's wind moves rain within the climate's pattern, its factor divided by its mean over the year's winds.
3. Rain follows its source within about half an hour of model time (τ_c + τ_f ≈ 2000 s, Smith & Barstad 2004), not 4-5 hours, and as a rate, so the water is kept.
4. Deep boundary-layer cloud alone only drizzles (Khairoutdinov & Kogan 2000) and no longer rains.
5. Storms form only in moist air (Bretherton et al. 2004; Holloway & Neelin 2009), build in 2 and die in 6 model hours (Houze 2004), and rain in showers through their cells' mature stage (Byers & Braham 1949). Inside the large-scale rain they only gather it into their cores (the cell's mean kept); outside it they rain the boundary layer's water, and what they rained over two model days is taken from the large-scale rain.

**After** (same runs, same weather; the moving systems are the same, so a run's week can be wetter or drier than the climate: the third column is that week's systems):

| Run | Wet share / target | Amount / climate | The week's systems: amount / climate | Classes within ±15 %: share, amount |
|---|---|---|---|---|
| Mountains, summer | 5.97 → 0.99 | 7.8 → 0.85 | 0.89 | 0/9, 0/9 → 3/9, 3/9 |
| Mountains, winter | 2.24 → 0.76 | 7.7 → 0.84 | 0.91 | 0/9, 0/9 → 2/9, 0/9 |
| Lowland, summer | 8.23 → 0.88 | 8.4 → 0.82 | 0.70 | 0/9, 0/9 → 4/9, 4/9 |
| Lowland, winter | 2.57 → 0.54 | 6.9 → 0.56 | 0.60 | 0/9, 0/9 → 0/9, 0/9 |
| Planet, summer (GCM) | 4.41 → 1.94 | 9.4 → 1.58 | 1.54 (the GCM's rain) | 0/6, 0/6 → 0/6, 1/6 |

Over the 42 classes of the five runs, 9 wet shares and 8 amounts are within ±15 % of the target (before: none), 22 and 21 within a factor 1.5. Against the week's own systems (what the simulation does with the rain it is given) 19 and 28 of 42 are within ±15 %: the simulation now rains 0.92-1.17 times the systems' water over a region and 0.95-1.37 times their wet hours. Over a year the moving systems alone (400 random times of the season ±15 days, every cell of the region) give: a share of wet hours of 1.00, 0.93, 1.04 and 0.88 times the target and 1.00, 0.99, 1.06 and 1.03 times the climate's water (mountains summer, winter, lowland summer, winter). What is still off: in the dry classes in summer the storms' showers rain 1.5-2.3 times the share of hours (the target there is 1-2 % of hours, and a few storms over dry hills make up most of it); in winter the wet classes rain 0.4-0.7 of the share, partly because a rain area may cover at most 90 % of the field (over a year the systems give 0.88-0.93 of the winter target), mostly because the week was dry (the lowland's systems brought 0.60 of the climate's water). On the planet the rain lingering after fast-moving systems (the half hour it takes to fall out, while the air moves on 20 km) makes 1.37 times the GCM's wet hours.

- **Intensities.** Wet hours now spread over 0.1-8 mm/h like the observed stretched exponential (*How often and how hard it rains*): in summer 8-11 %, in winter and on the planet 1.5-2.5 %, of the wet hours rain 4 mm/h and more (level 0.7 and more; level 1, 8 mm/h, caps the scale). Before it was 16-25 %, whatever the season.
- **Thunder**: in summer 1.4 % of the time over a region and 3 % over land, against 3.5-5.3 % and 5.5-6.4 % before (up to 12 % on wet mountains); in winter hardly any, as before.
- **Cloud**: total cover rises by 0.02-0.04 (to 0.37-0.69), because the air keeps the water that the rain no longer takes out. Low cloud over land (the harness's labels) in summer: cumulus 0.48 / 0.41 of the time (mountains / lowland; before 0.55 / 0.51), stratocumulus 0.33 / 0.34 (0.24 / 0.23), cumulonimbus 0.03 (0.06). In winter what the harness calls nimbostratus (layer cloud with rain above level 0.3, 0.7 mm/h) falls from 0.17 / 0.10 to 0.02 / 0.003 and stratus rises to 0.26 / 0.43: the same layer cloud, now raining lighter, as winter rain does.
- **Humidity** at the ground (the display's): 0.03-0.05 higher (0.58-0.64 in summer, 0.84-0.86 in winter, 0.70 on the planet), because less rain takes less water out of the air.
- **Wind**: 0.4-0.8 m/s lower on average, because rain bands and storms push the wind (3 m/s at full rain, 4 m/s in thunder) and there is less of both.
- **Cost**: side by side on the same busy 4-core machine (one model day, mountains), 145 ms per 5-second step against 128 ms before (forcing 59 against 53 ms, transport + physics 83 against 73 ms): 2.9 % of one core against 2.6 %, within the 5 % budget.

Not tested yet: in game (only headless), runs longer than 7 model days, and other places than these three.

**References (default rain).** Trenberth, K. E. & Zhang, Y. (2018), How often does it really rain?, BAMS 99. Beck, H. E. et al. (2020), PPDIST, an observation-based dataset of global precipitation probability distributions, J. Climate 33. Dai, A. (2001), Global precipitation and thunderstorm frequencies. Part I: seasonal and interannual variations, J. Climate 14. Trenberth, K. E., Dai, A., Rasmussen, R. M. & Parsons, D. B. (2003), The changing character of precipitation, BAMS 84. Wilson, P. S. & Toumi, R. (2005), A fundamental probability distribution for heavy rainfall, GRL 32. Smith, R. B. & Barstad, I. (2004), A linear theory of orographic precipitation, JAS 61. Khairoutdinov, M. & Kogan, Y. (2000), A new cloud physics parameterization in a large-eddy simulation model of marine stratocumulus, MWR 128. Bretherton, C. S., Peters, M. E. & Back, L. E. (2004), Relationships between water vapor path and precipitation over the tropical oceans, J. Climate 17. Holloway, C. E. & Neelin, J. D. (2009), Moisture vertical structure, column water vapor, and tropical deep convection, JAS 66. Houze, R. A. (2004), Mesoscale convective systems, Rev. Geophys. 42. Byers, H. R. & Braham, R. R. (1949), The Thunderstorm, U.S. Weather Bureau.


The bullets above describe the simulation with its physics switched off (`weather.stage.4=off`, the default for now). With `weather.stage.4=on` (experimental, see *Status* at the end of the next section) each cell is a column of air worked out as below.

## Cloud and rain physics (the simulation's columns)

Each 3 km cell holds a column of air: a **boundary layer** (temperature, water, depth) under three free layers: the **middle layer** (about 2.5-6.5 km, its vapour + cloud water and its cloud ice), the **high layer** (6.5 km to the tropopause, vapour and ice) and the **storm cells** in it. The free air's temperature is the air mass's: a profile no steeper than 6.5 K/km and no warmer aloft than a saturated parcel from the ground would be (convective quasi-equilibrium; a pseudo-adiabat table from Bolton's θe). Cloud, rain, snow, thunder and the cloud type all come out of this column; noise only places showers inside a cell. Each part can be switched off for comparison (`weather.stage.3` to `.6`, see [[HUD Settings and Maps]]).

The large-scale weather that moves over the area is the column's forcing: on the endless world the moving systems (fronts, highs, the steering wind; closures), on a planet the GCM (its precipitation, its humidity aloft, its upper winds):
- **Condensation forcing.** The large-scale precipitation rate is the climate's for the day (annual precipitation × the season's share / 8766 h), or on a planet the GCM's bias-corrected rate. It is spread over the moving rain areas (weight r² of the rain level, plus 0.2 × the weight of a cloud shield twice their area) so that its mean over the area is exactly that rate, multiplied by the class calibration ε (below), and divided by a **precipitation efficiency of 0.4** (of the water large-scale ascent condenses, 30-50 % reaches the ground: Sui, Li & Yang 2007; Market et al. 2003). It enters as ascent with the first-baroclinic profile sin(πσ) through the column's moisture lapse.
- **The rain areas' shield.** Inside the rain areas the air aloft is air that rose from the moist boundary layer upstream (the warm conveyor belt: Harrold 1973, Browning 1990), not dry air that a layer carried in: closure, the middle layer is moistened towards 85 % relative humidity (just past the cloud's onset at RH_c = 80 %: no rain by itself) and the high layer towards 75 % of ice saturation, in 3 hours of model time, in proportion to the shield's ascent. This water is booked as the large-scale moisture convergence it is. Without it the forcing had to saturate dry air first and rain came only from the cores, 3-10 times too rarely.
- **Outside them** the air aloft sinks and dries towards the large-scale humidity in 1.5 hours (6 hours at the fringes). The rain areas move with the steering wind while the air crosses them with the layer winds, so without the sinking their cloud would rain on far downwind. With the physics on, the moving systems move at a model-time synoptic speed (9 times the legacy speed, 5-15 m/s of model time), as the air does; otherwise the air crossed a rain area long before it could saturate in it.
- **The free air** is as dry as the climate: its humidity target is (0.10 + 0.70 × the day's humidity) × (0.55 to 1, from 300 to 1200 mm of annual precipitation); on a planet it is the GCM's relative humidity at 500 and 300 hPa. The middle layer's temperature and saturation are those of 4.5 km wherever the ground allows (air it carries over high ground is not lifted by the column's geometry; the orographic lift is stage 5's).

The boundary layer exchanges heat and water with the ground and the sea (bulk formulas), entrains the drier free air at its top (5 mm/s, Stevens 2002), and grows at least until its dry adiabat meets the free air (encroachment). Over land the evaporation is the bulk formula from a saturated surface at the hour's ground temperature times the soil's **moisture availability** β (Manabe 1969's bucket), taken from the long run with **Budyko's curve** E/P = [φ·tanh(1/φ)·(1 − e^−φ)]^½ of the aridity index φ = PET/P (Budyko 1974), β = E/PET, and no more than the energy allows (the potential rate of the day's temperature, about 60 mm a year per °C, half as much again by day). PET is a closure on the annual mean temperature (400 + 40·T mm, at least 250), roughly Thornthwaite's annual totals. Before, the land gave the air the climate's humidity whatever the rain: 0.2-0.45 mm/h of evaporation where the climate has 0.05-0.15. Everything after the condensation (how much cloud, whether and where it rains, rain or snow) is the column's own.

### Winds by layer (stage 3)

| Layer | Wind |
|---|---|
| Surface layer / boundary layer | the 10 m wind of the moving systems, raised with the neutral log law ln(z/z₀) to the middle of the boundary layer (z₀ 0.1 m on land, 0.2 mm at sea) |
| ~850 hPa (top of the boundary layer) | the boundary-layer wind turned and sped up as in an Ekman slab: **V_g = V_b + (C_D·|V_b| / (f·h)) k×V_b** (C_D 6·10⁻³ land, 2·10⁻³ sea, at most 1.2): the ground backs the wind by 10-40° |
| ~500 and ~250 hPa | **thermal wind** from the temperature field: **V = V_g + (g·Δz / (f·T̄)) k×∇T**, Δz 3.2 and 7.5 km, T̄ 255 K, the gradient of the sea-level air-mass temperature over blocks of 24 km; at most 45 and 90 m/s more than V_g. The ground's temperature contrasts reach up only as far as their scale allows: a contrast of width L is felt to about f·L/N (the Rossby penetration depth, Hoskins, McIntyre & Robertson 1985), so the departures of the gradient from its mean over the simulated area (scale ~150 km) are weakened by exp(−Δz·N/(f·L)) (N 0.011 s⁻¹), and only the area's mean gradient acts in full (before, coasts and mountain climates made 40-50 m/s jets at 500 hPa). On a planet the GCM's own 500 and 250 hPa winds replace V_g and the mean gradient (the GCM holds the large-scale thermal wind), and only the weakened departures are added |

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

with C_w the uplift sensitivity and H_w the water-vapour scale height from the air's temperature, N_m = 0.005 s⁻¹ (m real for mountain waves that propagate upward, imaginary for decaying ones), times the paper's two delays 1/(1 + iστ_c)·1/(1 + iστ_f) for the conversion of cloud to precipitation and its fall-out, τ_c = τ_f = 1000 s as the paper recommends: they carry the hydrometeors 10-20 km downwind, so rain reaches over the crest at high wind speeds. The terrain is first smoothed at the grid scale (Gaussian σ = 3 km: the climate's ground is bilinear between 7.7 km cells, its slope kinks are not mountains, and hydrostatic linear theory does not hold below about 2πU/N anyway); before this the source was ±30 mm/h noise on 3 km kinks.

Closures: terrain wider than about 80 km (σ) is left out (a whole plateau lifting air is the large-scale weather's), and a range much higher than U/N lifts the air only by about U/N, the rest of the flow goes round it (Sheppard 1956; N = 0.01 s⁻¹). The paper's theory is that of **saturated** flow: the source acts as the lower free troposphere nears saturation (the middle layer's relative humidity from 70 % to 95 %: the rain areas), on the boundary layer's part from 60 % to 95 % of its own; the descent's drying scales with the humidity. Without that, the source's long-wave part (the real part of 1/(1 − i·m·H_w), proportional to −|k|·ĥ: ascent over basins and the sea between ranges, descent over high ground) acted all the time: 0.3-0.4 mm/h of extra rain over the whole sea and as much drying over the land, while the climate map was taken to hold the long-run orographic pattern (it does not, see *Today's wind over the ground*). So the source now shapes the rain of the weather that brings it.

**Checks** (headless, a 2-D ridge 1000 m high, e-folding half-width 20 km, 950 hPa, 10 °C): with a 10 m/s wind the maximum (3.3 mm/h) lies 12 km upwind of the crest and the mean over the windward slope is 15 times the lee slope's (2.2 against 0.15 mm/h, truncated at zero as in the paper); at 20 m/s the delays carry much of it over the crest (3.1 against 1.9 mm/h), the paper's spill-over. Over an isolated hill the propagating mountain waves give a weak positive band 60-110 km downwind (0.5 mm/h) beyond the lee's drying; it is the theory's, not removed. Observed windward/lee ratios of annual totals across ranges of this size are 3-10 (e.g. the Olympics and the Sierra Nevada), with the synoptic rain that the linear theory alone leaves out on both sides.

### Showers and thunderstorms (stage 6)

The boundary-layer parcel is lifted through the column: **CAPE and CIN**. Convection starts where the boundary layer's turbulence can overcome the CIN (Mapes 2000: rate ∝ exp(−CIN/E), E larger over hot ground and over sea warmer than the air) or where slopes or warm advection lift the air through its level of free convection within an hour, and only as far as the air aloft is moist: dry air mixed into the plumes kills them (Bretherton, Peters & Back 2004; Holloway & Neelin 2009), so the rate rises from nothing at 50 % to full at 80 % relative humidity of the middle layer. It then removes the CAPE in an hour of model time (CAPE closure, Fritsch & Chappell 1980, Kain & Fritsch 1990): 70 % of the condensed water rains out (a quarter of that evaporates in downdrafts, cooling the air: cold pools), 30 % is carried into an anvil (high layer) or a middle cloud. Cells whose top passes the −10 °C level are thunderstorms. A cell's convective rain falls in showers covering 10-35 % of the cell (more for organised storms), placed by drifting noise; the cell's total rain stays the physics'.

### Cloud type

The type is read off the state, layer by layer: **cumulus** where thermals reach their condensation level inside the boundary layer by day, **towering cumulus** and **cumulonimbus** from the convection, **stratocumulus** under an inversion at the top of the boundary layer, **stratus** with a base under 200-500 m in stable air, **nimbostratus** under thick middle cloud in steady rain; **altocumulus** and **altostratus** by the middle layer's cover and water, **cirrus** and **cirrostratus** (a sheet thick enough to see) by the high layer's ice. **Lenticular** clouds where stable air (N² of the middle layer) flows fast enough over a ridge with moist air aloft, **lee-wave bands** where Scorer's criterion traps waves under a less stable layer, **cloud streets** for −h/L between 3 and 25 in a fresh wind and **open cells** over warmer sea beyond 25 (Weckwerth et al. 1999, Atkinson & Zhang 1996). The shader fields the client receives are unchanged (low cover and form, middle, high, lenticular, streets, open cells, waves), so no shader pack needs changing.

### Calibration (WP2 plan §5.2)

The column's long-run rain is held to the climate maps by bounded factors per climate class (`RainCalibration`: annual precipitation nodes 250, 500, 1000 and 2000 mm; sea, land below 800 m, land above 1600 m, interpolated between), fitted offline from headless runs and frozen in the code:

| Factor | Acts on | Bounds |
|---|---|---|
| ε | the large-scale condensation forcing (amount) | 0.5-2 |
| β | the sea's evaporation supply (the bulk formula's coefficient; on land the supply is Budyko's, above) | 0.5-2 |
| φ | the width of the rain areas at the same amount (frequency) | 0.5-2 |

A factor at its bound is a physics fault to report, not to hide. The fit (one damped step from four 3-day runs: the test world's mountain and lowland regions, summer and winter) puts **ε at its lower bound 0.5 in every class**, β at 0.6 over the sea and φ at its upper bound 2 for wet lowland.

### Status (why stages 4-6 are still off by default)

*(These runs predate the fix of the default rain, December 2026, see* Default rain: the water budget *above: "before" here is the old default, and the target share is the old rule, 2-3 times the observed one. With the default now at the climate's water, the comparison for stages 4-6 is still to be redone; their own physics is unchanged.)*

Headless runs of 3 model days after spin-up, around one player, on the test world (a mountain region with sea and a lowland region with sea, from the terrain model's climate) and on planet EARTH (46° N, 111° W, under its GCM). Targets: the share of the time it rains is the mod's own climate closure for the place and season (the *How often it rains* rule, terrain factors left out); the amount is the annual precipitation × the season's share / 8766 hours. Rain counts above 0.18 mm/h. "Before" is the default (stage 3 with the moving systems' rain, whose amount is the display convention 8·r² mm/h), "after" the calibrated stages 3-6; both see the same weather.

| Run | Rain share / target, before → after | Amount / target, before → after |
|---|---|---|
| Mountains, summer | 2.05 → 0.76 | 8.2 → 3.8 |
| Mountains, winter | 1.68 → 0.96 | 8.5 → 4.4 |
| Lowland, summer | 2.06 → 0.52 | 8.1 → 2.9 |
| Lowland, winter | 1.21 → 0.98 | 5.8 → 5.7 |
| Planet, summer (GCM) | 3.11 → 2.39 | 16.5 → 4.7 |

(The planet's GCM rained about 3 times its climate mean in those 3 days, so both of its rows are high.) Over the 9 classes (dry, middle, wet × sea, land below and above 800 m) of the five runs, 14 % of the rain shares and 7 % of the amounts are within 15 % of the target (before: 7 % and 0 %), 36 % and 17 % within a factor 1.5. The per-class spread is still a factor 2-5 either way. What is wrong:

- **Too much rain: 3-6 times the climate's amount over a whole region, 1-28 times by class**, even with ε at its bound. The excess is the rain areas' moisture convergence (the shield closure above) and convection: in winter (CAPE 75-580 J/kg over land, which winter air should not have; up to 25 times the amount on the lowland region's dry winter hills) and over mountains.
- **Land rains too rarely in summer** (mostly 0.2-0.5 of the target share), and then heavily; the sea of the mountain region too much. (The target share may itself be high: the closure gives 22 % of the time at 1000 mm a year, while satellite estimates put Earth's global hourly rain frequency near 11 %, Trenberth & Zhang 2018; not checked further.)
- **Cloud types:** stratocumulus dominates land in summer (46-62 %, cumulus 7-10 %); cumulonimbus is commoner in winter than in summer; cirrostratus is 8-49 % on the test world and 64-73 % under the GCM's very moist 300 hPa air. Cumulus over a sea warmer than the air in winter (55-68 %) and stratocumulus as the commonest low cloud over the summer sea of the mountain region (33 %) look right.

Cost (same busy 4-core machine, same load, one model day, mountains): about 266 ms per 5-second step with stages 4-6 (forcing 46 ms, transport + columns 215 ms) against 175 ms without (71 + 100). On a less busy machine earlier runs gave 175-230 ms with stages 4-6 against about 70 ms without: 3.5-4.6 % of one core against 1.4 %, at the edge of the 5 % budget. (A finding on the way: the column's step method had grown past the JVM's 8000-byte limit for compiling a method, which made it 6 times slower; it is now split.)

So the physics stays a switch to try. What changed for everyone: with `weather.stage.3` (on) the middle and high cloud layers on a planet move with the GCM's 500 and 250 hPa winds, and the thermal wind no longer makes jets out of the ground's small-scale temperature contrasts.

**References (this section and the stages above).** Smith, R. B. & Barstad, I. (2004), A linear theory of orographic precipitation, JAS 61. Sheppard, P. A. (1956), Airflow over mountains, QJRMS 82. Hoskins, B. J., McIntyre, M. E. & Robertson, A. W. (1985), On the use and significance of isentropic potential vorticity maps, QJRMS 111. Budyko, M. I. (1974), Climate and Life. Manabe, S. (1969), Climate and the ocean circulation I, MWR 97. Thornthwaite, C. W. (1948), An approach toward a rational classification of climate, Geogr. Rev. 38. Sui, C.-H., Li, X. & Yang, M.-J. (2007), On the definition of precipitation efficiency, JAS 64. Market, P. et al. (2003), Proximity soundings of thundersnow in the central United States, JGR 108. Harrold, T. W. (1973), Mechanisms influencing the distribution of precipitation within baroclinic disturbances, QJRMS 99. Browning, K. A. (1990), Organization of clouds and precipitation in extratropical cyclones (Newton & Holopainen, eds.). Warren, S. G. et al. (1986, 1988), Global distribution of total cloud cover and cloud type amounts over land / the ocean, NCAR TN-273 / TN-317; Hahn, C. J. & Warren, S. G. (2007), A gridded climatology of clouds over land (1971-96) and ocean (1954-97), NDP-026E. Trenberth, K. E. & Zhang, Y. (2018), How often does it really rain?, BAMS 99.

## Rain, snow and thunder

Every place has a **rain level** from 0 to 1 that changes smoothly in space and time.

| Threshold | Meaning |
|---|---|
| rain level above **0.15** | Rain or snow falls (snow settles, you see rain, the ground gets wet). Below it nothing falls: the faint edges and tails of rain areas bring no rain. |
| thunder level above **0.3** | A thunderstorm stands over the place: lightning can strike there. |

On the client the rain you see rises from 0 at the 0.15 threshold to full strength at rain level 1. The thunder you see is the thunder level times that visible rain.

**Rain level and rain rate** are tied by rain = √(P / 8 mm/h): level 0.15 is 0.18 mm/h, 0.25 is 0.5 mm/h, 0.35 is 1 mm/h, 0.5 is 2 mm/h, 0.7 is 4 mm/h and 1 is 8 mm/h or more. Most rain is light: a typical summer wet hour is 1-2 mm/h (level 0.35-0.5), a winter one 0.3-0.8 mm/h (level 0.2-0.3); level 0.7 and more is a shower core or the heart of a rain band. (Before the default rain was fixed in Dec 2026, the rain areas' cores sat near level 1 for hours, so rain looked heavier and lasted longer than it does now.)

**Thunderstorms** in the moving systems form in heavy rain (rain level above 0.4) inside a storm cell, where it is warm (from about 10 °C, fully at 22 °C) and wet (more with more annual precipitation), and more readily up slopes. Where the simulation runs, thunder stands where its storms are: the storm's strength, weakened where a weak storm stands in little rain (× three times the larger of the rain level and 0.9 × the storm's strength). Since storms form only in moist air and die within hours (*Storms* above), thunder is much rarer than before: in the summer runs it thunders 1.4 % of the time (3 % over land; before 3.5-5.3 %, and up to 12 % on wet mountains), in winter hardly ever. Rain bands and storms also blow harder: they add 3 m/s (rain) and 4 m/s (thunder) to the wind in its own direction.

**Rain or snow** is decided by vanilla's rule for the biome: snow when the biome's temperature is below 0.15. For the mod's biomes the biome temperature is the **real air temperature** with the season: `0.15 + 0.045 × (T − 1 °C)`, so snow falls at about **1 °C and below**. On the server `T` is worked out at each block (the climate carried to the block's height by the lapse rate, plus today's weather); on your client it is the temperature the weather display shows, for whether you see rain or snow. Permanent ice and sea ice (biomes whose own temperature is 0 or below, and the five sea-ice biomes with vanilla's frozen-sea patches) take the colder of the air and their own temperature shifted by today's weather, so they are never warmer than the land beside them. **Lakes and rivers freeze only on cold days**: the day's mean at or below −2 °C, or the air at or below −5 °C (and the air below the snow line, as vanilla asks); a frosty night in a mild winter brings snow but leaves the water open. Vanilla's cooling with altitude is switched off for the mod's biomes, because the model's climate already includes altitude.

**Thaw.** Snow on the ground follows the snowpack ([[#Snow on the ground]]). Ice, and snow layers where no snowpack runs or lies, thaw like this: where the air at the ground is at least 3 °C, each column vanilla picks for snowfall (the same columns at the same rate) loses one snow layer; its ice turns back to water when, in addition, the day's mean is above 0 °C. Only plain snow layers, and plain ice lying on water or with water beside it (what freezing makes: ice placed on dry ground stays), in the mod's biomes that are neither permanent ice nor sea ice; snow blocks, packed ice and blue ice are left alone.

**Running water.** Rivers and streams faster than 0.6 m/s never freeze, and ice on them melts in any frost: see [[Rivers and Lakes]].

**Rivers** run faster after rain upstream: the current is increased by up to 60 % by the rain of the last ten minutes at that place.

## Snow on the ground

Snow deepens through a storm, settles over the following days, and melts from the valleys up as the year warms, so the snowline climbs in spring. A mountain in March has its winter's snow whether anyone has been there or not.

**The model.** SNOW-17, the snow model of the US National Weather Service (Anderson 1973, 2006), translated from the Fortran of [NOAA-OWP/snow17](https://github.com/NOAA-OWP/snow17). It needs only temperature and precipitation. It keeps the water in the snow, the cold that has to be warmed before the snow melts, the melt water the snow holds back, how much of the ground is still covered, and the depth. The translation was checked against the results published with the original for its own example (16,801 days, 99.9 % of the values identical); the original itself was not run.

| | How |
|---|---|
| Where it runs | At points 3.8 km apart, every 100 m of height, for six kinds of ground: shaded slopes, level ground and sunny slopes, each in the open and under trees. Between them the snow is interpolated. |
| When | Every model hour (50 seconds) near players. After sleeping, `/time add` or a long absence it runs through the hours missed. |
| Weather | The mod's own: temperature at that height, precipitation, wind (rain on snow melts more in wind). It snows at 1 °C and below. |
| Land nobody has seen | The weather of the past winter is run through first, from the end of last summer to today (a year more where snow outlives the summer), so new land and land you live in carry the same snow. |
| Sun and shade | Slopes towards the sun melt faster and slopes away from it more slowly, by the sunshine they get. |
| Trees | Branches catch part of the snow (it shows as a white layer on the leaves, falls off in a day or two of mild weather or wind, and partly evaporates). Under trees there is less snow, and it melts later. |
| `/td-date` | Moving the date by hand gives the snow of the new date. |

**In blocks.** One snow layer is an eighth of a block and stands for 12.5 cm; 8 layers (a full block, 1 m) are the most on even ground. Snow evens the ground out: a block that stands out carries less than the flat around it, a hollow and the foot of a step carry more (up to a second block on top of a full one), and what one column loses its neighbours get. The wind of the winter storms scours the tops of boulders and humps, leaves a shallow moat before them and drifts the snow up behind them. Ledges in steep rock keep a thin cover, and snow slopes down towards buildings. Where the bare ground can be walked up, the snow on it can be too, also beside trees, walls and streets, where it lies thin. Hollows hold more snow and keep it longer, crests less, so the last snow of spring lies in patches. Blocks change a few columns at a time, nearest first.

- Snow never replaces anything but air and small wild plants, low shrubs (heather, bilberry, dwarf birch), stones and litter. Those vanish under snow as deep as they are high and come back when it melts.
- Crops and farmland get no snow. On and against anything built the snow is one layer deep and rises from there; the block before a door counts as built whatever the walls are made of, so the way out of a house is never steep. Against a tree trunk it is two layers.
- It does not lie where a lamp gives light level 10 or more, on ice, or on rock too steep for snow (from about 39°, over at least six blocks). The drop past a wall or the eaves does not count: a terrace is white up to its wall, a roof of turf up to its edge.
- What you build in winter starts without snow and gets only what falls from then on, up to the depth of the land around it. The count starts anew each autumn, so last winter's house is as white as an old one.
- A path you shovel stays lower than the snow beside it and only fills with new snow. Snow you pile up goes when the snow around it is gone.
- Snow layers you lay on the leaves or branches of a tree go with the thaw too: they cannot be told from the tree's own. Powder snow and whole blocks of snow stay.
- Snow you build a roof over stays there until you clear it.
- A dent no deeper than a third of the snow is blown full at the next snowfall, so ground you cleared of its first thin snow does not show later.
- Build a house in deep snow and the snow at its walls goes down to one layer, bit by bit as the weather goes on.
- Grass lives on under deep snow.
- Creatures looking for a way count the snow they would stand on. A bank with three or more layers beside a path is too high to jump onto from it, so they go round; without this, villagers and animals would jump at it for ever. This holds for all creatures, and only in this mod's worlds.

**On roofs and paths.** Stairs, lower slabs, paths and tilled ground cannot carry the game's snow layers, so the snow on them is drawn only: there is no block, and you walk through it.

| Surface | Snow drawn on it |
|---|---|
| Lower slabs (flat roofs) | 0.8 of the depth on open ground |
| Stairs (roofs of 45°) | 0.4 of it: snow slides off steep roofs. Between 30° and 60° the share falls to nothing. This is the rule used by engineers for roof snow, from general knowledge |
| Paths, tilled ground | As much as one snow layer beside them |

It needs open sky, stays off near lamps and other light, and follows the winter as it deepens and melts. The server tells each player how deep the snow lies around them, so a server without the mod's weather shows bare roofs. Where a resource pack gives a stair or slab another shape, nothing is drawn. Switch: **Snow on Roofs and Paths** in the settings under Grass and Leaves.

The game rule `max_snow_accumulation_height` set to 0 stops new snow from lying; snow that lies still melts. `weather.snowpack.max_layers` sets a lower limit than 8, which then holds in hollows too. **Deep snow** in the mod's settings, or `weather.snowpack=false`, switches the snowpack off for the next time the world is opened: snow is then one layer deep where it snows, and melts as described above.

`/td-weather` gives the depth of the snow, the water in it and how fast it melts.

**Against measured snow.** Mean winters at 123 weather stations with snow (GHCN-Daily, 1981-2020), and the snowpack in the mod's own weather at places with the stations' climates (with the land up the wind known, as on a planet; without it, as in endless worlds, the figures differ by 2 days and 4 cm at most):

| Climate | Stations | Days with snow, measured / mod | Deepest snow | Last day with snow |
|---|---|---|---|---|
| Tundra | 17 | 245 / 237 | 56 / 60 cm | 21 / 21 Jun |
| Subarctic | 28 | 179 / 177 | 81 / 77 cm | 6 / 6 May |
| Continental | 26 | 125 / 128 | 75 / 78 cm | 19 / 14 Apr |
| Maritime, mild winters | 12 | 71 / 72 | 69 / 79 cm | 29 / 24 Mar |
| Winters near 0 °C | 9 | 30 / 39 | 23 / 46 cm | 9 / 10 Mar |
| Mild lowland | 17 | 2 / 5 | 4 / 9 cm | |
| Cold steppe | 1 | 14 / 2 | 11 / 5 cm | |
| High mountains | 13 | 187 / 144 | 165 / 148 cm | 22 May / 26 Apr |

The differences come mostly from the mod's weather, not from the snowpack. High mountains get the right rain and snowfall in winter but too little snow in spring and autumn: at 20 of them 43 % of April's precipitation falls as snow and in the mod 21 %. The excess at winters near 0 °C is that of two stations on the coast of Alaska with 1,470 and 3,870 mm of precipitation a year. Run with the stations' own daily weather, the same snowpack gives high mountains 158 days and 182 cm, and winters near 0 °C 31 days and 23 cm. Single stations differ from the model by 25 days and 30 cm on average. Three of its numbers (the two melt factors of open ground and the catch of snowfall) were set on these same stations, with their own daily weather.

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

### When the sky is clear

Each layer forms only where the air can make it, so a sky with none of those conditions is fully clear:

| Layer | Needs | How |
|---|---|---|
| Fair-weather cumulus | Thermals that reach their condensation level | The convective layer's top (350 m plus 1.5-3 km by the afternoon's heating, deeper over dry ground) against the lifting condensation level (125 m per degree between the day-mean temperature and its dew point); the cumulus fade in over the last 500 m. Under it the thermals stay dry: the hot desert afternoon with a 3-4 km condensation level is clear. |
| Stratocumulus, stratus, fog | A stirred layer that reaches saturation | By day the mixed layer, at night over land only the shallow stable layer the cooling ground makes (at most 400 m): the day's residual layer above it makes no cloud unless it is saturated. |
| Altocumulus, altostratus | Middle-level humidity over 80 % | Sundqvist et al. (1989) cover, `C = 1 - sqrt((1 - RH) / (1 - 0.8))`. The humidity aloft is the GCM's on a planet; elsewhere the climate's (18 % plus up to 45 % with the annual precipitation, less in dry air), rising to 97 % near the rain areas. |
| Cirrus, cirrostratus | Ice supersaturation | Cirrus starts where the high layer's ice relative humidity (about 1.5 times its water value at cirrus temperatures) passes 105 % and covers fully at 135 % (ice nucleation: Kärcher & Lohmann 2002; supersaturated layers: Gierens et al. 1999). |

Once the source stops, heaped cloud is gone within one to two hours of model time, as thermals collapse in the evening (Stull 1988). Layered low cloud lingers 6-18 hours while the air stays moist. Middle and high cloud thin out over about half a day behind a system, where they used to take one to one and a half days.

Four non-physical causes kept the sky from ever clearing, and are fixed:

- the land's vapour source used the afternoon's saturation vapour, not the day mean's, about 40 % too much water;
- afternoon cumulus lingered half a game day, through the night;
- the night's residual layer made stratocumulus;
- cumulus formed wherever the sun heated moist ground, whether or not thermals reached the condensation level.

The client's stand-in covers before the server's first column are now 0, where they were 0.2, 0.1 and 0.1.

**How often it is clear.** The table gives the share of hours with total cover under 1/8 in a headless run of the default weather: one column per climate, 92 days of June-August and 90 days of December-February, at 5 game seconds a step. The observed ranges are from surface synoptic reports (Hahn & Warren's edited cloud reports, NDP-026; the Warren, Hahn et al. cloud atlases over land and ocean).

| Climate | Jun-Aug before | Jun-Aug after | Dec-Feb before | Dec-Feb after | Observed (annual, approx.) |
|---|---|---|---|---|---|
| Hot desert (25 °C, 80 mm) | 20 % | 73 % | 12 % | 60 % | 60-80 % |
| Steppe (9 °C, 330 mm) | 3 % | 44 % | 9 % | 55 % | not given |
| Continental interior (9 °C, 620 mm) | 0 % | 15 % | 6 % | 47 % | 20-35 % |
| Maritime, west coast (10 °C, 950 mm) | 0 % | 20 % | 0 % | 9 % | not given |
| Tropical, wet (26 °C, 2400 mm) | 0 % | 1 % | 0 % | 0 % | not given |
| Open ocean (17 °C, 1100 mm) | 1 % | 11 % | 0 % | 2 % | under about 10 % |

The deserts are now in their observed range, the ocean is at its edge (11 % in summer, 2 % in winter), and the continental interior is in range over the year (15 % in summer, 47 % in winter). Two biases remain: the continental winter is too clear, because winter inversion stratus is under-made, and the steppe and maritime summers are on the clear side. The simulation takes 13-15 ms a step for the area before and after.

### Cloud species and features (shader packs)

Within each layer the shader picks the cloud's species and features from the air's state, not at random, so each appears only in the weather that makes it. The free troposphere over the player (static stability, free-air humidity and the shear between the 850, 500 and 250 hPa winds of the server's column) reaches the pack as `uCloudAir`, the middle layer's wind as `uCloudMidWind`. Before the server has sent a column the shader assumes neutral, half-saturated air without shear instability, and none of the condition-bound features below appear except those tied to the cloud texture itself.

| Type or feature | When it appears | Reference |
|---|---|---|
| Altocumulus (rafts some tens of kilometres across of soft elements about 500 m apart, two to three times as large in one place as in another, close or grown together in the middle of a raft and thinning away towards its edge, with narrow gaps: perlucidus; in rolls across the shear where the wind changes by 9-18 m/s through the layer: undulatus; under about 40 % cover smaller cottony tufts, 210 m apart and gathered in fields: floccus; under about 5 % cover none; seen from straight below or above, the clouds cover as much of the sky as the weather's middle cover says, the gaps between the elements counted as sky) | Middle cover in patches (not thick, no steady rain) | WMO International Cloud Atlas (2017); the elements' pattern from the model of an overturning moist layer, see *Shapes* |
| Altocumulus castellanus (turrets of two sizes, up to about 1.2 km tall, in lines on a common base) | Mid-level conditional instability: d(theta)/dz below about 3.5-4 K/km with free-air humidity above about 0.55-0.8; or towering cumulus in the cell reaching the middle levels. Never under a full altostratus sheet. With the default weather d(theta)/dz is an estimate, not a column: the region's seasonal value, 1.5 K/km more stable under clear sinking air and up to 2.5 K/km less where warm moist air holds a middle layer or storms stand, so castellanus comes with warm-season systems and storms | WMO Atlas; Ludlam (1948) |
| Virga and fall streaks under altocumulus (up to 1.5 km long, trailing behind with the shear) | The layer glaciated (its temperature below about -8 to -20 °C, Wegener-Bergeron-Findeisen) and the air under it dry (free-air humidity below about 0.75-0.9, no rain at the ground); groups of elements shed, some ten kilometres wide, each streak falling from the element it belongs to, thinning as its ice sublimates (half of it gone after some 360 m); the lag is the shear times the fall height squared over twice the fall speed | Heymsfield (1975); WMO Atlas |
| Altostratus (translucidus: the sun shows as through ground glass; wide openings until the cover is about 95 %, none in steady rain) | Middle cover above about 0.6-0.9, or steady rain from a deep cloud under it; optical depth about 2-10, more over steady rain (then opaque: nimbostratus above) | WMO Atlas |
| Kelvin-Helmholtz billows on a continuous middle layer or in cirrus | Bulk Richardson number between 850 and 500 hPa (middle) or 500 and 250 hPa (high) below about 1-2, and only where the layer is continuous | Miles (1961), Howard (1961); WMO Atlas (fluctus) |
| Cirrus fibratus (patches combed into long fibres along the upper wind, gently splayed: each fibre is a trail of falling ice) | High cover with weak shear between the high and middle layers | WMO Atlas; Heymsfield (1975) |
| Cirrus uncinus (tufts with hooked trails of falling ice some kilometres long) | Shear between the high and middle layer winds above about 6-18 m/s: the falling ice trails behind | Heymsfield (1975); WMO Atlas |
| Cirrostratus with 22° and 46° halos | Thick high cover (a veil); the halos from hexagonal ice, with their red inner edge | Baum et al. (2005); Yang et al. (2013) |
| Cirrus spissatus, cirrocumulus | Dense high cover in patches; small cells in patches (like altocumulus, cells narrower than two or three pixels of your window are drawn as the even veil they are to the eye) | WMO Atlas |
| Pileus (a smooth cap over a rising tower) | Towering cumulus (tops 0.32-0.66 of the way to the tropopause) pushing into a layer within a few hundred metres' lift of saturation: middle cover above about 0.3-0.6, or free-air humidity above about 0.88-0.97; on about one tall tower in five (a cap lasts minutes before the tower punches through) | WMO Atlas |
| Mammatus (rounded pouches about 1.5 km apart and 300-650 m deep, packed so that each meets the next in a cusp, under a smooth part of the anvil's underside) | The anvil's thick underside some way out from the storm's core, where ice-laden air sinks and cools as the ice sublimates | Schultz et al. (2006); WMO Atlas |
| Noctilucent cloud (thin blue-white bands at about 83 km, in the twilight) | Latitudes about 50-70°, within about 30-55 days of their season's peak (mid-July in the north, early January in the south), the sun 6-16° below the horizon, lit above the Earth's shadow; some nights none | Gadsden & Schröder (1989) |
| Nacreous cloud (polar stratospheric, about 22 km, pastel iridescence) | Latitudes above about 60°, in the coldest weeks of the polar stratosphere (around late July in the south; around late January in the north, about half as often), at twilight while the sun lights them from below the horizon; some nights none | WMO Atlas |

**Light.** Water droplets scatter through an approximate Mie phase function for 15 µm droplets (a Henyey-Greenstein plus Draine mix, Jendersie & d'Eon 2023; Draine 2003): a strong forward peak (the bright silver lining of a cloud against the sun) and a weak backward lobe. The light scattered more than once is not a stack of tuned octaves but is fitted to radiative-transfer results: at an optical depth τ in from the sunlit surface, a direct part `e^-τ · phase`, a reflected part `(4 / 4π) · e^-2τ` and a diffused part `(0.75 / π) · (1 / (1 + 0.1125 τ) - e^-τ)`, the last being the two-stream diffuse transmission for droplets with asymmetry g = 0.85 (Bohren 1987), a little stronger forwards than back. Against the asymptotic reflection and transmission functions of thick clouds (Kokhanovsky 2004) this gives a sunlit face's brightness to within about 10 % at the median (the version before gave 0.2-0.8 of it: sunlit cumulus were 3-4 times too dark, which a bright exposure turned into flat white). Inside a heap the diffused light also leaks out of the sides: it falls off as `exp(-2.405 d / R)` with the depth d into a heap of radius R, the fundamental diffusion mode of a column with open sides (3D effects as in Várnai & Davies 1999), so a big cumulus has a grey, shaded underside and a dark core, and a small one is light all through. A cumulus' shaded flank sees only part of the sky, since the cloud itself hides the rest: its skylight falls to about half low on the cloud and on the side facing away from the open sky, and the skylight through the cloud above falls as the same two-stream transmission. So the shaded sides are blue-grey and the bases grey, as in photographs. Ice (cirrus, cirrostratus, glaciated altocumulus and its virga) scatters through a rough-crystal phase with the halos. A thin sheet (altostratus) reflects as a two-stream slab, `0.1875 τ / (1 + 0.1875 τ)`, and the light it passes on is fed by the sunlight crossing its top, about `1.1 μ0` of what a heap's sunlit face gets (μ0 the sine of the sun's height), so under a low sun it is a grey glow and the sun shows as through ground glass, not a white blaze. Under a full low deck the sunlight and skylight that reach the base pass through it diffusely, about `1 / (1 + 0.75 (1 - g) τ)` (Bohren 1987), so stratus and nimbostratus are neutral grey, not blue-black; a stratus deck is mottled darker and lighter over a few kilometres, as its thickness varies. Under an overcast the far haze the clouds fade into is grey, not the clear sky's blue. The underside of an anvil and its mammatus are lit by the ground below them as a cloud base is.

**Shapes.** The clouds are not drawn by formula: they are grown beforehand in small models of the air and stored in the mod (`td_clouds`, 7 MB; `tools/clouds/make.py` makes them again). *Heaps*: sixteen single clouds, from humilis to cumulonimbus, from a moist large-eddy model (warm wet patches of ground send up thermals; condensation, the heat it gives off, the weight of the water, and mixing with the dry air around), so the cauliflower, the flat base, the bites taken out by dry air, the shreds of an old cloud and a storm's anvil are those of the flow. Each cloud in the sky is one of them, turned, mirrored, scaled and stretched by its place, its finest bulges carried on in noise. *Layers*: the same model for a thin moist layer cooled at its top gives the cells of stratocumulus and altocumulus and the rolls of undulatus. *Cirrus*: ice falling from generating cells through slower air and turbulence (the lag grows with the square of the fall, larger crystals fall faster) gives the fibres, hooks and matted patches. *Wave clouds* are a few smooth saucers stacked over one place, standing still while the wind blows through them. The proportions of the heaps follow the depth the thermals reach: in a layer about 0.7 km deep and more the middling clouds are about half as tall as wide and more (Plank 1969's photographs), up to as tall as wide from about 2 km (mediocris); deeper still the big ones tower (congestus). Cumulus stand in clumps of all ages with gaps between, and lean with the shear; a storm has its anvil drawn out along the wind aloft and lower towers stepping up to it on its upshear side. A shaded side of a big heap is a grey to blue-grey, its base a darker grey under its middle.

**Not drawn.** Contrails, and orographic cap and banner clouds: the weather has no peak-by-peak data for them, and the legacy weather's cap cloud is always 0.

The systems' cloud cover goes from clear to overcast over a wide fringe (tens of kilometres, several minutes of play), so partly cloudy skies are common.

**Clouds drift with the wind of their own layer** at your position (never the sheltered wind where you stand), instead of always westward: the low layer with the wind near the cloud base, the middle and high layers with the faster winds aloft (cirrus typically 2-4 times as fast as the low clouds, in its own direction). A layer moves at its true speed at every world scale: 10 m/s carries it 12 km of the world per game day. A change of wind is eased in over 5 seconds, so the clouds never jump. Vanilla clouds follow the low layer's rule at their own height and glide at frame rate. The mod's shader packs move all their cloud noise with the low layer for now; the middle and high layers' drift is handed to packs as `uCloudDriftMidXZ` / `uCloudDriftHighXZ` (see [[Shaders and Photon]]).

## Seasons

The weather follows the 365-day calendar (`Seasons`). **The world has one hemisphere**: everywhere January is midwinter and July midsummer, as the calendar says. Nothing uses a latitude; how strong the seasons are comes from each place's climate.

| Part | How |
|---|---|
| Temperature cycle | The day's mean temperature runs `A × −cos(2π (day − coldest day) / 365)` around the annual mean. The half-range starts from `1.43 × BIO4 / 100` (for a sine-shaped year). The terrain model's BIO4 depends almost only on the mean temperature (14 °C SD in the cold, 7.6 at 10-15 °C, about 5 above 26 °C), right in cold and temperate climates but too high in the wet tropics and too low in hot deserts, so it is corrected: warm and humid places (sea-level mean 20-25 °C and up, P/PET 0.7-1.4 and up) keep down to 15 % of it (rainforests about 1 K); hot dry places (P/PET under 0.25-0.5) get up to 1.4 times it, but no warmest month above a 38 °C mean; wet temperate places (P/PET 0.8-1.5, mean 4-8 °C and up) keep 65 %. The result: about 13 K in a continental interior, 9-10 K around the Mediterranean, 10 K in a hot desert, 8 K on a wet temperate coast, 1 K in a rainforest. **On a planet** nothing is corrected: the planet map's own BIO4 is put back after the terrain model, so the half-range is simply `1.43 × BIO4 / 100` (at most 30 K; see *The seasons of a planet* below). The coldest day is 27 days after the winter solstice inland, up to 37 days in maritime and tropical climates. |
| Sea surface | On planets the water swings by 85 % of the half-range of the air over it ([SeaSurface](#warm-and-cold-streams-of-the-sea)). In endless worlds the half-range comes from the sea's own mean temperature, `0.45 × (27 − T)` between 0.7 and 5.5 K (the model's seasonality is a land climate's). Coldest on 3 March and warmest in early September; air off the sea damps coasts. |
| Warm and cold spells | How far a day strays from its month (standard deviation) is `1.05 × (1 + A)^0.489 × e^(−0.0117 T)` K, with T the season's mean temperature and 13 % less in midsummer: about 1 K in the wet tropics, 3 K in a mild climate, 6-7 K in a Siberian winter. The upside of a hot summer's spells is damped (by up to half above a 28-36 °C day mean). |
| Mild air brings the snow | Where it is cold it snows and rains when mild, moist air comes in; where it is warm, rain falls on the cooler days. So the spells go with the moist air below 15 °C, the more the colder it is (a correlation of up to 0.6). |
| Rain season | The share of the time it rains is multiplied by a seasonal factor whose yearly mean is 1. Its strength comes from BIO15, its timing from the climate (`RainSeason`): winter rain where the rain is seasonal and it is warm-temperate and not too continental (Mediterranean); summer rain where it is warm (monsoon, savanna) and, the larger the yearly swing of the temperature, inland; around the turn of the year in mild oceanic climates. A place is a mixture of five kinds of year, each with its wettest day; the weights come from the sea-level temperature, the half-range, P/PET and BIO15 and are fitted to weather stations. **On a planet** the weather also knows how much land the winds from the west and from the east have come over (`LandWind`: along the parallel, land within about 1500 km counts most). That tells the west side of a continent, where storms bring the rain in winter, from the east side with its summer monsoon. In endless worlds what lies so far up the wind is not known before someone goes there, so they use a rule without it. Neither rule uses the latitude. A wet season may rain up to 85 % of the time and a dry season down to 0.2 %; a precomputed gain keeps the year's mean share of rainy time at the climate's. |
| Dry and wet seasons | Humidity and thunderstorms follow the season's rain; a dry season gives the day-night swing of a drier climate. |
| Sun | An effective latitude (from the sea-level temperature and `A`, 0 to 90°) makes the day-night swing up to 30 % larger in summer and smaller in winter (up to 70 % smaller from 50-70°, where winter days are short), and places the climate sun: day length, polar day and night, twilight (see [[#Sun, day length and twilight]]). |
| Underground | Caves keep nearly the annual mean: 10 % of the season reaches them. |

Examples from the model with the terrain model's own seasonality (mean daily maximum, January / July): Mediterranean lowland about 13 / 37 °C (16 / 32 on the coast with the sea air), with 7 to 10 % of the year's rain from June to August; humid continental about −4 / 23 °C; subarctic about −25 / 19 °C; temperate with 600 mm about 4 / 28 °C; hot desert about 23 / 45 °C with most of its rain in winter; rainforest 27 / 30 °C all year. A savanna gets about two thirds of its rain from June to September, a monsoon climate about 80 %.

**Checked against weather stations.** The rules of the last three weather rows are fitted to stations of NOAA's GHCN-Daily all over the Earth. The stations' own temperature and rain (yearly means, BIO4 and BIO15) go in, the months come out.

*When it rains*: 901 stations, in ten groups made of whole blocks of 10 degrees. Each group is told by a rule fitted to the other nine, so every number below is from places the rule had not seen. This is a cross-validation, not a sealed test: the form of the rule was chosen with the same ten groups.

| | Before | Planets | Endless worlds |
|---|---|---|---|
| Rain in the wrong month, share of the year's | 20.8 % | 14.1 % | 15.4 % |
| Share of the rain from November to March, mean error | 11.6 points | 6.9 | 8.9 |
| Rain in the wrong month with whole parts of the world left out (8 of them) | 20.8 % | 15.2 % | 16.7 % |

Share of the rain from November to March (May to September in the south), by climate and latitude:

| Climate | Latitude | Stations | Measured | Before | Planets | Endless worlds |
|---|---|---|---|---|---|---|
| Humid tropics | 0-15° | 112 | 27 % | 31 | 24 | 23 |
| Humid tropics | 15-30° | 66 | 23 % | 34 | 23 | 22 |
| Desert | 15-30° | 48 | 38 % | 63 | 38 | 44 |
| Steppe | 15-30° | 34 | 17 % | 33 | 18 | 17 |
| Temperate | 15-30° | 64 | 20 % | 24 | 19 | 20 |
| Desert | 30-45° | 47 | 43 % | 49 | 41 | 42 |
| Steppe | 30-45° | 53 | 47 % | 45 | 46 | 47 |
| Temperate | 30-45° | 109 | 44 % | 42 | 44 | 44 |
| Winters below −3 °C | 30-45° | 45 | 28 % | 29 | 30 | 32 |
| Temperate | 45-60° | 27 | 45 % | 45 | 46 | 47 |
| Winters below −3 °C | 45-60° | 96 | 27 % | 22 | 27 | 25 |
| Winters below −3 °C | 60-90° | 67 | 27 % | 22 | 26 | 26 |
| Polar, high peaks | 60-90° | 73 | 33 % | 27 | 31 | 32 |

**Two weak spots of endless worlds.** The two sides of a continent can have the same yearly numbers and rain at opposite times of the year, and without the land up the wind the rule takes the mean of both. The means of the table are right, but a single temperate place at 30-45° is off by 14 points (before: 12) and a single Mediterranean one by 15 (before: 13). On planets it is 5 and 8.

**Biomes do not follow the rain season yet.** The Mediterranean biomes are chosen by temperature, yearly rain, BIO15 and, on a planet, latitude 28-47°, so they stand on both sides of a continent. On a planet 38 % of their ground gets more than half of its rain in winter (62 % of the rain on the average where the sea lies to the west, 36-39 % where land does).

*How the days differ*: fitted to 564 of the stations and tested once on the other 337.

| On the 337 stations | Before | Now | Measured |
|---|---|---|---|
| Year's rain, places below −10 °C with less than 300 mm | 1.25 times too much | 0.99 | 1 |
| Year's rain, places of −10 to 0 °C with 700 mm and more (4 stations) | 0.77-0.84 | 0.94-1.02 | 1 |
| How far a winter day strays from its month at −25 to −15 °C | 3.1 K | 6.1 K | 6.9 K |
| The same at 1 to 5 °C | 2.3 K | 3.6 K | 3.9 K |
| How much milder than its month a day with precipitation is, at −25 to −15 °C | −0.1 K | 3.9 K | 4.3 K |
| The same in March to May at −3 to 12 °C | 0.1 K | −0.2 K | −0.9 K |
| The same in June to August at 5 to 15 °C | −0.4 K | −0.7 K | −0.9 K |
| The same in December to February at −3 to 12 °C | 0.1 K | 0.5 K | 0.0 K |

Wet days are the milder ones in the cold and in winter, when clouds keep the ground warm, and the cooler ones in spring and summer, when clouds take the sun away, and high in the mountains (`Seasons.mildRain`). A known cost: in mild winters (−3 to 12 °C) wet days are now half a degree too mild against their month, where they were right to 0.1 °C before. The snowfall of the stations left out is still a little closer with it (39 mm off on the average, 40 before).

In the tropics it rains on fewer days than measured, but harder.

`weather.seasons.scale` in `config/terrain-diffusion-mc.properties` scales the temperature cycle (1 = the climate's own, 0 = none, up to 2). `/time set` moves the season with the calendar; the simulation takes the new season at once after a jump of more than two days.

### The seasons of a planet

Until preview 35 the weather took the terrain model's error off on planets too, where it is no longer in the climate. Now `Seasons.ownSd` decides that in one place for the weather, the snow, the biomes and the plants, so all of them have the same warmest and coldest month (only the biomes and plants roughen it by up to 1 °C of noise, so that their borders do not run straight). Half-range of the day's mean over land, median and the middle 80 %, in K:

| Latitude or climate | Earth (ERA5 1990-2019) | Planets to preview 35 | With `ownSd` | And the planet's own year |
|---|---|---|---|---|
| 0-10° | 1.1 (0.5-2.2) | 0.5 (0.2-2.0) | 1.3 (0.8-2.5) | 1.3 (0.8-2.5) |
| 10-20° | 3.2 (1.4-7.3) | 3.7 (0.9-7.9) | 3.9 (1.9-6.0) | 3.9 (1.9-6.0) |
| 20-30° | 8.1 (4.2-11.0) | 8.5 (2.6-12.7) | 7.6 (3.8-10.6) | 7.6 (3.8-10.6) |
| 30-40° | 11.2 (6.7-13.8) | 10.6 (3.7-16.6) | 10.8 (4.3-16.8) | 11.0 (5.0-14.7) |
| 40-50° | 14.7 (8.4-19.5) | 17.3 (4.6-22.0) | 17.3 (5.6-22.0) | 15.0 (9.1-17.5) |
| 50-60° | 17.4 (9.9-21.9) | 22.2 (7.7-26.4) | 22.2 (7.8-26.4) | 18.1 (11.5-20.4) |
| 60-70° | 18.9 (8.8-25.0) | 27.6 (21.2-30.0) | 27.6 (21.2-30.0) | 19.7 (14.0-22.3) |
| Wet tropics (T > 22 °C, P > 1500 mm) | 1.0 | 0.4 | 1.2 | 1.2 |
| Wet tropical mountains (above 2000 m) | 1.5 | 0.3 | 1.7 | 1.7 |
| Hot deserts (T > 22 °C, P < 250 mm) | 9.2 | 10.9 | 7.8 | 7.8 |
| Wet temperate (T 8-14 °C, P > 900 mm) | 9.8 | 3.4 | 4.9 | 6.9 |

The last column is the planet map's own year, described next. Wet temperate coasts stay milder than Earth's.

### The year of a planet, fitted on Earth

The planet map (`PlanetMap`) gives every place a yearly mean at sea level and a yearly swing. Until December 2026 both came from the formula the terrain model is told. Run on **Earth's real coastlines** and held against ERA5 (1990-2019), that formula made two mistakes poleward of about 55°:

- **The cold of the land was taken off twice**, once in the table by latitude and once more through the continentality. Low ground at 55-70° came out 3 to 5.5 °C too cold over the year.
- **A shore got the swing of the land upwind of it**, and a sea that freezes counted as land all year. Shores at 62-70° had a half-range (from the yearly mean to the warmest month) of 24 °C where Earth has 16, the sea 18 instead of 8.

In summer the two partly hid each other; a coast at 66° still had a warmest month of about 18 °C, where Earth has 10 to 12.

`PlanetMap.seasons` now makes the planet's own year:

| | From | Eased in |
|---|---|---|
| **Mean** | a table by latitude, and the land over about 2000 km to the west and to the east: mild with open sea west and land east (Norway, southern Alaska), cold the other way round (Labrador, the Sea of Okhotsk) | 28-36° (preview 38: 40-50°) |
| **Streams of the sea** | [warm along the east side of an ocean](#warm-and-cold-streams-of-the-sea), cold along the west side of the continents nearer the equator (since preview 39) | warm from 38° on, cold at 28-46° |
| **Swing** | a continentality that is half the land upwind (reach 1500 km, west winds up to 68-78°) and half the land close by in every direction (a bell of 250 km); a sea that freezes counts 0.35: 0.7 while it is frozen, nothing while it melts | 30-42° |

One number for the swing is enough: at all 16 places below the warm and the cold half of the real year are equal within about 1 °C. Ice lowers the yearly mean; it does not make the year lopsided. The side of a polar continent keeps its own cold poleward of 66-74°.

**The sea round a polar continent** has its own row by latitude: 1.3 °C colder than the other side's at 40°, 2 °C at 50-60°, nothing from 70° (the warm streams, which make up the rest of the difference, end at the current that runs round the continent). The row fades out where most of the ground within 250 km is land. The row was fitted on Earth south of 38° S, on the only polar continent there is, so it has **no independent check**.

Warmest / coldest month at sea level (°C), Earth's coastlines, a cell of about 30 km at each place:

| Place | ERA5 | Before | Preview 38 | Now |
|---|---|---|---|---|
| Okhotsk | 15 / −22 | 20 / −31 | 15 / −20 | 16 / −20 |
| Magadan | 15 / −21 | 19 / −24 | 13 / −17 | 14 / −18 |
| Anadyr | 8 / −20 | 17 / −27 | 13 / −24 | 14 / −25 |
| Churchill | 11 / −24 | 20 / −23 | 14 / −18 | 15 / −18 |
| Nain | 12 / −17 | 20 / −17 | 12 / −14 | 13 / −15 |
| Iqaluit | 10 / −25 | 10 / −23 | 11 / −20 | 11 / −22 |
| Bergen | 15 / 2 | 11 / −4 | 13 / 2 | 13 / 1 |
| Bodø | 12 / −3 | 26 / −31 | 9 / −12 | 11 / 0 |
| Sitka | 13 / 2 | 12 / 1 | 14 / 2 | 14 / 0 |
| Nome | 11 / −16 | 23 / −25 | 13 / −15 | 13 / −17 |
| Yakutsk | 21 / −36 | 21 / −36 | 19 / −24 | 19 / −24 |
| Reykjavík | 11 / −1 | 13 / −17 | 8 / −9 | 9 / −4 |
| Tromsø | 13 / −7 | 19 / −32 | 7 / −18 | 8 / −3 |
| Petropavlovsk | 16 / −9 | 15 / −8 | 10 / −6 | 11 / −6 |
| Halifax | 19 / −4 | 22 / −6 | 17 / 0 | 18 / −1 |
| Vladivostok | 21 / −8 | 31 / −7 | 24 / 0 | 22 / −3 |
| San Francisco | 16 / 11 | 15 / 9 | 16 / 8 | 21 / 12 |
| Lisbon | 19 / 13 | 14 / 8 | 15 / 8 | 19 / 12 |
| Rome | 25 / 7 | 17 / 5 | 18 / 5 | 21 / 7 |
| Cape Town | 18 / 14 | 18 / 12 | 18 / 12 | 20 / 13 |

Typical error over the first 16 places: warmest month 6.8 → 3.0 → 2.6 °C, coldest 11.1 → 6.0 → 4.3 °C. They were part of the fit.

**Against weather stations** (monthly means of 342 stations of NOAA's GHCN-Daily at 30-74°, at sea level; the rule on Earth's coastlines, typical error in °C). The stations were not part of the fit. ERA5, which the rule was fitted to, is shown as the best a map of 30 km cells can do:

| Warmest / coldest month / year | Before | Preview 38 | Now | Now, fitted on the other side of the Earth | ERA5 (months) |
|---|---|---|---|---|---|
| 94 stations on coasts at 50-74° | 6.2 / 12.4 / 5.2 | 1.8 / 5.7 / 3.2 | 1.9 / 4.4 / 2.4 | 2.7 / 4.9 / 3.2 | 1.4 / 2.0 |
| 187 stations on coasts at 30-74° | 5.7 / 9.0 / 4.3 | 3.3 / 4.9 / 3.1 | 2.3 / 4.0 / 2.1 | 2.9 / 4.5 / 2.8 | 1.3 / 1.8 |
| 155 stations inland | 5.1 / 8.5 / 4.7 | 3.8 / 5.0 / 3.3 | 2.7 / 4.8 / 2.3 | 3.4 / 5.2 / 2.5 | 1.6 / 2.9 |

The column before the last is the honest one for a planet: the numbers for America come from a rule fitted on Europe, Africa and Asia, and the other way round.

### Warm and cold streams of the sea

*Since preview 39.* Westerly winds drive warm water poleward along the **east side of an ocean**: Iceland, Norway and southern Alaska owe it their mild winters. How far it gets depends on the shape of the land (`SeaStreams`):

- **There has to be sea beyond.** A stream flows into an opening as far as there is a wide sea on the pole side that cools the water and takes it. Its length is that sea's area divided by the opening's width. On Earth the rule gives 4100 km south of Iceland, 840 km into the Barents Sea, 300 km through the Bering Sea and 85 km in the Gulf of Alaska, which ends at a coast.
- **A ring of open sea stops it.** Where a lane of sea runs all round the globe poleward of 40°, the water goes round the pole instead of towards it, as in the Southern Ocean since Drake Passage opened. The rule finds the lane at 58° S on Earth.
- **The water keeps the warmth of where it comes from**, row by row, mixes with the sea over some 300 km and warms the land downwind, fading over 1100 km. It warms the winter by 40 % more than the summer.
- **No jumps.** Both conditions are taken at five widths of the opening (120-280 km; lanes twice that) and averaged. Closing Drake Passage cell by cell on Earth warms the southern sea by 3.5 °C in five steps of about 0.7 °C; with a single width it was one jump of 3.4 °C. Ocean models that close it find about 2.5 °C (eddies resolved) to 5.5 °C (not resolved) round Antarctica ([Viebahn et al.](https://arxiv.org/pdf/1510.04141.pdf)). The onset of the circumpolar current turns the gyres that carried the heat poleward into flow round the pole, as in that study.

The stream is worked out once for the whole planet map, with no seam and no start point: turned by 400 columns or mirrored north to south it differs by less than 0.00001 °C. Simple oceans of climate models leave such currents out: the one of the [Generic PCM](https://arxiv.org/html/2604.14342v1), made for other planets, carries heat by the wind's drift and by eddies, but has no gyres and no circumpolar current.

**The cold stream** runs along the west side of the continents at 28-46° (California, Chile, Morocco, the Cape), where the trade winds draw the water away from the shore and deep water comes up. It takes up to 5 °C off the sea next to a wide continent with a wide ocean west of it, fading within 800 km out to sea and 250 km inland. Its strength comes from seven west coasts at 28-54°, sea and shore each: typical error of the yearly mean 2.5 °C in preview 38, 2.0 without the cold stream, 1.4 with it, 1.6 for a coast left out of the fit. Nearer the equator the living climate is the one the terrain model is told, which has cool west coasts of its own from the place in the gyres.

| Yearly mean against ERA5 (°C), shore / sea | Preview 38 | Now |
|---|---|---|
| California 32-42° | −3.7 / −1.0 | +0.1 / +2.3 |
| Oregon to British Columbia 42-54° | +0.5 / +1.2 | +0.9 / +1.3 |
| Portugal and Galicia 36-44° | −4.4 / −4.2 | −1.0 / −0.7 |
| Morocco 28-36° | −3.1 / −3.2 | −1.9 / −1.7 |
| Chile 28-42° S | −0.2 / −0.1 | +1.9 / +1.7 |
| Namibia and the Cape 28-35° S | −0.7 / 0.0 | −0.1 / +0.9 |
| Western Australia 28-36° S | −1.9 / −3.1 | −0.7 / −1.8 |
| Mediterranean 32-44° | −4.2 / −3.7 | −1.3 / −1.9 |

On planet 1669759442707265981 the west shores at 36-40° go from a yearly mean of 13.7 to 16.0 °C, those at 40-44° from 11.6 to 13.7; Earth's have 15.9 and 13.6 (ERA5, sea level).

Western Australia is the one west coast with a warm current (the Leeuwin Current); no rule about the shape of one coast knows that.

**One place for the sea's surface.** `SeaSurface` gives the water's temperature, the share of ice and the temperature of the surface for any day, from the climate of the air over the sea, which already holds the streams. The weather simulation, the planet's circulation, the weather display, the sea-ice biomes and the water that freezes in winter all ask it. The water swings by 85 % of the air's half-range and is coldest in early March. Ice begins where the air's cold season passes a limit and closes over the next 5 °C. Against ERA5, with the air as measured:

| | ERA5 | Before | Now |
|---|---|---|---|
| Ice in the north, most / least (million km²) | 13.9 / 4.5 | 17.1 / 9.2 | 14.8 / 3.5 |
| Ice in the south, most / least | 15.6 / 2.4 | 32.1 / 6.2 | 17.7 / 4.9 |
| Same place and month (overlap) | | 62 % | 77 % |
| Half-range of open water at 45-60° (°C) | 2.2 | 5.5 | 2.3 |

These places still work out a sea temperature of their own, on purpose: the sea floor's reefs, atolls and guyots (`PlanetSeaFloor`) and the climate the terrain model is told, because they shape the ground; the first sketch of the map (`ClimateCell`), which is made before the climate exists. Endless worlds know no half-range over the sea and keep the old rule from the warmth alone. Reef biomes need a yearly mean of 22 °C in the living climate, streams included. The Polar Sea biome keeps its ice floes in summer. Real water is about 1.2 °C warmer than the air over it; the game gives it the air's yearly mean.

**What the terrain keeps.** The terrain model is told the old climate, and whatever carves the ground (glaciers, erosion, rivers, coasts, dunes, the ground's fine detail) reads it too, so the relief does not move (`PlanetMap.reliefCorrection`). Such a step gets ground and climate from `WorldPipeline.getRelief`. `ReliefClimateCheck` runs with every build (`gradlew reliefClimateCheck`) and fails when a method around the ground asks for the new climate without being on its list; started with places, it also makes the ground there with two other climates and compares it bit by bit. Everything that lives on the ground reads the new one: biomes, plants, sea ice, weather, farming, villages, the explorer. Rain is unchanged, as the terrain model needs it.

**What changes on the ground.** The game's rules for frost, snow, ice and farming on the climate of two planets (Earth-like, scale 8; ground, rain and rain season unchanged), and on Earth's climate as the yardstick:

| Before preview 38 → preview 38 → now | Planet 1669... | Planet 3997... | Earth |
|---|---|---|---|
| Land 30-40°: warmest month (°C) | 23 → 23 → 26 | 24 → 24 → 26 | 26 |
| Land 30-40°: coldest month | 1 → 1 → 4 | 1 → 1 → 4 | 5 |
| Land 40-50°: warmest month | 21 → 20 → 22 | 20 → 20 → 22 | 22 |
| Land 40-50°: coldest month | −12 → −10 → −7 | −12 → −9 → −6 | −7 |
| Land 50-58°: warmest month | 16 → 17 → 18 | 18 → 17 → 18 | 18 |
| Land 50-58°: coldest month | −24 → −18 → −18 | −24 → −18 → −18 | −16 |
| Land 58-66°: warmest month | 16 → 15 → 15 | 15 → 13 → 13 | 15 |
| Land 58-66°: coldest month | −36 → −24 → −23 | −37 → −25 → −25 | −23 |
| Coasts 50-74°: warmest month | 8 → 5 → 6 | 8 → 6 → 6 | 9 |
| Coasts 50-74°: coldest month | −40 → −25 → −26 | −41 → −27 → −27 | −22 |
| Days with frost, all land | 122 → 122 → 116 | 117 → 116 → 110 | 106 |
| Days with frost, land 30-40° | 89 → 90 → 66 | 83 → 82 → 59 | 64 |
| Days with frost, land 50-58° | 217 → 210 → 207 | 213 → 206 → 204 | 179 |
| Days on which still water freezes, land 58-66° | 221 → 201 → 198 | 229 → 211 → 207 | 189 |
| Snow line 30-40° (m) | 4360 → 4250 → 4740 | 4520 → 4380 → 4790 | 5190 |
| Snow line 40-50° (m) | 3810 → 3680 → 4050 | 3800 → 3680 → 4070 | 4180 |
| Snow line 60-70° (m) | 2350 → 1930 → 1920 | 2310 → 1830 → 1860 | 2170 |
| Land under lasting snow (%) | 11.9 → 12.7 → 12.5 | 10.1 → 10.8 → 10.5 | 10.2 |
| Sea with ice in winter (% of all sea) | 13.0 → 11.1 → 10.5 | 13.0 → 11.1 → 10.8 | 10.2 |
| Sea with ice in winter, 58-66° (%) | 81 → 68 → 61 | 87 → 68 → 68 | 57 |
| Fit for farming, land 30-40° (0-100) | 57 → 57 → 53 | 54 → 55 → 50 | 41 |
| Fit for farming, land 50-58° | 28 → 41 → 43 | 27 → 45 → 48 | 54 |
| Fit for farming, land 58-66° | 10 → 21 → 24 | 7 → 16 → 17 | 26 |

Preview 38 made the winters poleward of 50° much milder and the summers of the coasts there cooler. The rule from 30° on does the same for the land at 30-50°, which was about 2-4 °C too cold: frost, snow line and both months there now come close to Earth's. Between 28° N and 28° S nothing changes on land. The coasts at 50-74° stay cooler than Earth's, in summer because about a third of them belong to the polar continent (18 % on Earth). On Earth's own coastlines preview 38's rule gave the northern coasts a warmest month of 14.7, 13.3 and 7.8 °C at 50-58, 58-66 and 66-74°, where ERA5 has 15.4, 12.8 and 8.7 (sea level). (Rain spread evenly over the year, 4 mm of melt per degree and day, no warm or cold spells.)

**On the map.** The biomes of planet 1669759442707265981 before preview 38 and with it, round an island at 63-81° S and once round the globe. South of 60° the scattered trees and the tundra of the big continents move north by a few hundred kilometres, the conifer forest gives way to mixed forest at its warm edge, and the seas there stay open longer. The island loses its fringe of trees: its shores used to have the summers of an inland place (warmest month 13 °C at 63-66°, now 8) and winters of −26 °C (now −9).

![Biomes before and after the new seasons: a subarctic island and one zone round the globe](../docs/maps/seasons-before-after.png)

**Known gaps.**

- **The east coast of Asia and Hudson Bay are too warm in winter.** The coldest month comes out 9 °C too warm on Hudson Bay, 7 °C round Japan and the Ussuri valley and 7 °C on the coast of China (preview 38: 9, 8 and 9); the yearly means are 5, 2.5 and 3.5 °C too warm, the summers within 3 °C. In the Far East the winter monsoon brings Siberia's air over the sea, and Hudson Bay is closed by ice from shore to shore. Three rules were tried (frozen closed seas counted as land, a longer reach of the land's cold, mountains as barriers); each helped one of the places and harmed others, so none is in.
- **The Norwegian Sea** and Iceland are still 4 °C too cold in winter and 1-2 °C in summer (preview 38: 11 and 3); Vardø, at the far end of the stream, 12 °C in winter.
- **Greenland's east coast** stays 7 °C too cold in winter, and its ice sheet's cold is not in the numbers for the summer at Tasiilaq (10 °C instead of 5).
- **California and Chile** have a sea 2 °C too warm now; before preview 39 it was right there, but California's shore and the coasts of southern Europe and Morocco were 3-4 °C too cold.
- **Eastern Siberia** is 4-5 °C short in its swing. Cold air pools in its basins under the winter high.
- **Land on a polar continent's side at 40-60°** (Patagonia) stays about 3 °C off in its yearly mean, as before; only its swing is better.
- **The shores of a polar continent** at 66-74° have summers that are too warm at sea level: 3.5 °C with Earth's coastline, where −4.2 was measured (before: 9.8).
- **Sea at 62-70°** still swings by 11 °C where Earth has 9 (half-range; preview 38: 12).
- A simple wind-driven ocean (Stommel's) was tried for the currents and matched Earth's sea temperatures worse than the rule it was to replace.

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

What you hear of the wind depends on what stands in it. The mod plays the wind at your ear, the wind over the open land, and every crown, meadow and dune around you (next section). Nothing is recorded: about 120 short files are computed by `scripts/generate_nature_sounds.py`. They play in the overworld while regional weather runs, in the **Weather** sound category.

| Sound | From about | What it follows |
|---|---|---|
| Wind in your ears | 2 m/s | The gust where you stand and how open the place is; twice the wind is 17 dB more, and its pitch rises with the wind |
| Wind over the land | 2 m/s | The same gust; heard from where the wind blows, indoors through the largest opening |
| Whistling at walls | 8 m/s | A wall or corner 2 to 6 blocks upwind of you, with some shelter around (subtitle "Wind whistles") |
| Humming bars and ropes | 4 m/s | Chains, iron bars, lightning rods, fences and tripwires within 7 blocks |

- **Silent in calm air.** Nothing plays below about 1 m/s.
- **Gusts**: loudness and pitch are set every tick from the gust at the very place of each sound. It is the gust that sways the grass and slants the rain, reaching each place as much earlier or later as the wind needs for the way, so it is heard coming through a wood from the windward side. The setting *Follow gusts* turns that off; then only the mean wind counts.
- **Shelter**: 17 rays from your eye (8 level, 8 rising at 45°, 1 straight up) look up to 12 blocks for walls and roofs; leaves let 85 % through per block. In a building the wind gives way, and deep in rock (from about 4 to 24 blocks of rock overhead, far from any opening) nothing is heard. Under water the wind is silent.
- **Exposure** (0.8 to 1.45): the wind over the land is louder on high ground (up to 30 % more between 300 m and 2500 m above sea level) and on open land: mountain peaks +15 %, mountains and ice +10 %, beaches, oceans, deserts, badlands and snowy plains +8 %, plateaus and hills +5 %; quieter in jungles and swamps (-12 %) and forests (-8 %). The land type comes from the biome's `c:` tags.

Volume follows the **Weather** slider in Music & Sounds plus the mod's own sliders (see [[HUD Settings and Maps]]). Nothing plays when the Weather or Master volume is at 0.

## Sounds around you (positional)

Besides the wind where you stand, the mod places sounds in the world where they come from. Leaves, grass, sand and the wind play in the **Weather** category; running water and surf in **Ambient/Environment**.

| Sound | When | Notes |
|---|---|---|
| Broad leaves | from 1 m/s | Single leaves that touch; above about 6 m/s the whole crown; now and then a leaf that flutters |
| Birch, aspen, larch | from 0.5 m/s | They tremble earlier than all others (trees with birch leaves) |
| Needles | from 1 m/s | A steady sough without single touches; its note rises with the wind (`#terrain-diffusion-mc:needle_leaves`) |
| Palms, bamboo | from 1.3 m/s | Fronds that clack; canes that knock and creak (subtitles "Bamboo knocks", "Wood creaks") |
| Bare crowns | from 1.5 m/s | Only the twigs: living wood with no leaf over it |
| Dry leaves on the ground | from 3 m/s | They run over dry ground: leaf litter at any time, under broad-leaved trees in autumn |
| Drops after rain | after rain | Shaken from the crowns for a minute or two |
| Grass, reeds, crops | from 1.6 m/s | Short grass is hardly heard; tall grass softly, dry grass and crops more, reeds rattle. In dry and savanna biomes all grass is dry |
| Sand and snow | from 6.5 and 6 m/s | Streamers that pass, and grains against you on sand; wet sand needs more wind; snow only below -2 °C, softer (subtitle "Sand blows") |
| Running water | always | By speed and depth of the river at that very place: brook, riffle, rapid. A slow deep river is silent (subtitles "River rushes", "Rapids roar") |
| Boulders | from 0.7 m/s | White water at each stone, trunk or pier that stands in the river |
| Falls | always | At their foot, by height and flow: a patter for a thin one, a roar, and from about 5 blocks of height a deep part that gets lower with the height (subtitle "Waterfall roars") |
| Ripples at the bank | wind or current | The laps, drips and gurgles of [[Waves and Surf]] also at rivers up to 1.3 m/s, by the wind's waves or the current's ripples. Where a river flows they are 5 dB louder than at a lake or the sea, so that they are not lost under the trees: a choice of the mod, not from a source |
| Surf | always | The wash between breakers and breakers one wave period apart, bigger in sets of three; small slaps, breaks or crashes by the wave height. Waves come from the weather's sea state (wind sea over the fetch); breaking power grows as height squared times period (subtitles "Waves break", "Surf crashes") |
| Distant surf | big surf | Heard from the nearest shore up to 96-160 blocks away, further for bigger surf, when no near shore is heard |

How it works:

- **No loops.** Leaves, grass, sand, wind and water are pieces of 4.5 s that are laid end over end: drawn at random, never one of the last two, each at a slightly different pitch. The pieces hold no swell of their own. Single things (a flutter, a knock, a drop, a streamer) come on top by chance, more often in more wind.
- **What the sounds are made of.** Needles, twigs, bars and ropes shed eddies at 0.2 × wind speed / thickness, which gives their note ([measured again by Prinja, Jordan and Margnat](https://arxiv.org/abs/2404.11434)). Water sounds through its bubbles: one of radius r rings at 3.26 / r Hz, Minnaert's law ([checked on falling drops by Yang and others](https://arxiv.org/abs/2512.09336)); small ones are many and large ones few, in the proportions found under breaking waves ([Mostert, Popinet and Deike](https://arxiv.org/abs/2103.05851)). Blowing sand grows with the square of the wind less the square of the wind at which it starts, and runs in streamers ([review by Kok and others](https://arxiv.org/abs/1201.4353)). Leaves, grass, reeds and bamboo are many small knocks, whose number, length and pitch are a choice of the mod.
- **Loudness.** Each sound has a level at your ear in dB(A), from the wind or the water and the distance. Between a stirred twig and a storm lie some 70 dB, more than a game can hold, so 10 dB are played as 5. The measure is the mod's own breaking waves. All these levels are a choice of the mod, not measurements.
- **Scanning**: chunks within 4 of you are summarised in four 8x8-block cells each (crowns by kind, grass by kind, litter, sand and snow, sea shore, river, boulders, falls). One chunk is read per tick (four after joining or a teleport) within 0.25 ms, and re-read after 30 s.
- **Selection**: every half second nearby cells of a kind are joined into places, heard from their near side; the loudest play, by default up to five places at once beside the wind (*Most at once*: 4-16 sounds, 10 by default; for moments up to 14, while one piece fades into the next, seldom 15 or 16). The water's edge and the surf go first: at a brook three places are left for the rest, by a lake two, beside breaking waves one. The laps at a river's bank and all single sounds wait while as many play as you allow; the breaking waves and the laps of the sea and of lakes do not, so in front of the surf about 20 sounds play, for moments up to 27, most of them the waves' own. A place that is heard keeps its turn unless another is 4 dB louder.
- **Occlusion**: a ray from your ear to each sound every half second counts the blocks between (solid 1, other obstacles 0.5, leaves 0.12, water 0.3), which lowers the volume and slightly the pitch. Indoors, sounds out under the sky take the lesser of that and your shelter, not both. Under water everything is faint.
- With the **AmbientSounds** mod installed, the setting *With AmbientSounds* (auto: reduced) lowers the overlapping forest, water and surf sounds.
- With *Sounds around you* off, wind, leaves, grass and sand still play, all around you and from no direction; water does not.

Settings are on the Sounds page (see [[HUD Settings and Maps]]). `/td-ambient status` lists what plays (kind, files, distance, wind, level, occlusion) and the cost per tick, `/td-ambient cells` the places near you, `/td-ambient probe` the wind, waves and shelter where you stand.

## Calendar and time of day

The mod counts a **365-day calendar** from the overworld clock:

- Day 0 is **1 January of Year 1**; every game day counts, sleeping included.
- The date changes at 06:00 on the game clock (every 24,000 ticks); on a planet world with the climate sun, at 06:00 **local** time (see [Time zones](#time-zones-planet-worlds)), so the date also changes across the date line at ±180°.
- Months have their usual lengths (31, 28, 31, 30, ...); there are no leap years.
- It is shown as "14 Mar, Year 1" by the calendar display ([[HUD Settings and Maps]]).

Time of day used by the weather: tick 0 of a day is 06:00, 6000 is noon, 18,000 is midnight; one game hour is 1000 ticks. On planet worlds with the climate sun it is the local solar time of the place.

## Sun, day length and twilight

With `weather.sun=climate` (the default in Terrain Diffusion worlds) every place has its own sun (`SunModel`, `LocalSun`). The clock is local **solar time**: noon at 12:00 (on endless worlds everywhere, which have no longitudes; on planet worlds see [Time zones](#time-zones-planet-worlds)), and the sun's height follows real astronomy for the place's latitude and the date.

| Part | How |
|---|---|
| Latitude | Planet worlds: the true signed latitude; the southern hemisphere has the opposite seasons and its noon sun in the north. Endless worlds: an *effective* latitude from the climate, `φ = ½ (62 − 1.9 T₀) + ½ · 66 (1 − e^(−A/9))` (T₀ the sea-level mean temperature, A the seasonal half-range), smoothed over about 700 km, 0 to 90°. Only ice-cap climates pass 70° (an Eureka-like climate about 80°, an Antarctic plateau near 90°). |
| Declination | Spencer (1971), the series NOAA's *General Solar Position Calculations* use: `δ = 0.006918 − 0.399912 cos γ + 0.070257 sin γ − 0.006758 cos 2γ + 0.000907 sin 2γ − 0.002697 cos 3γ + 0.00148 sin 3γ` (radians), `γ = 2π/365 · (day − 1 + (hour − 12)/24)`. It carries the orbit's eccentricity: the northern summer half-year is about a week longer than the southern one. |
| Sunrise, sunset | The sun's centre at −0.833° (upper limb on the horizon with standard refraction): `cos H = (sin(−0.833°) − sin φ sin δ) / (cos φ cos δ)`, day length `2H/15` hours. Polar day where `cos H ≤ −1`, polar night where `cos H ≥ 1`. |
| Polar day and night | About 190 days of midnight sun and 175 of polar night at the North Pole, 138/122 at 80°, 72/52 at 70°, about a month of midnight sun and none of polar night at the Arctic circle (66.56°); the south pole 183/182. These match NOAA's solar calculator for 2026 to a day. |
| Twilight | Civil (sun to −6°), nautical (−12°) and astronomical (−18°) twilight. Vanilla's day already has a dusk band (sky light 15 → 4, the sky light turning blue) between sun heights +23.5° and −14.5°; the real sun's height is matched onto it, with 0 to −18° laid onto vanilla's 0 to −14.5°, so the sky light is about 9.5 at sunset, 7.5 at the end of civil twilight, 6 at the end of nautical twilight and vanilla's night (4) from astronomical night on. A polar winter's noon is a long blue dusk: about 8.4 at 70°N, 6.9 at 75°N, 5.4 at 80°N at the winter solstice. |
| Game mechanics | Sky colours, sky light, stars, monsters burning, bees, villagers' schedule and so on follow the local sun's timeline. Beds: you can sleep where it is dark; you wake when the bed's sun is as high as at vanilla's wake (12.4°), else when it turns bright, else at sunrise, else at civil dawn, else (deep polar night) at the clock's 06:00, so a sleep never skips more than about a day. In polar night the bed stays dark and each sleep skips a day; in polar day it is never dark, so you cannot sleep (as in vanilla's daytime). Phantoms come only under a dark local sky. |

`weather.sun.max_latitude` (default 90) caps the latitude the sun may take; 70 brings back the earlier cap (at most about 55 days of polar night and 70 of midnight sun). `/td-weather sun` shows the place's latitude (on planets also its longitude, local solar time, offset, zone and the clock at longitude 0), the sun's height and twilight, sunrise and sunset, the length of the civil-twilight day and where you are in a polar day or night ("polar night: day 12 of 47"); `/td-weather sun phi <deg>` fixes the latitude everywhere for tests (−90 to 90; negative only on planets).

Before 2026-12 effective latitudes were capped at 70° (planets were not), the declination was a plain sine, polar twilight turned to full night at −14.5° and the climate sun scaled the night-time cooling of the micro-climate by the night's length (which stopped it in polar day). Not shown in game yet: the sun's maths was checked by `SunDaylightCheck` (a self-checking test) against NOAA's algorithm.

### Time zones (planet worlds)

A planet world has longitudes (block x across the planet's east-west period, −180° to 180°, east positive; the terrain explorer shows it under the mouse), so with the climate sun each place has its own **local solar time** (`SolarTime`, `LocalSun.longitudeOffsetHours`):

- The game clock is the solar time at longitude 0. A place is `longitude / 15` hours ahead (east) or behind (west): at 90°E it is 6 hours later, at 90°W 6 hours earlier; when it is noon at 0° it is midnight at ±180°.
- Everything that goes by the time of day uses the local time: the sun and moon, sky colours, sky light and stars, monsters burning, bees, villagers' schedule, phantoms, beds and waking, the shader-pack uniforms (including `worldTime` and `worldDay`), the weather's daily warming and cooling, and the date (which changes at 06:00 local time). Teleporting far east or west makes the sun jump at once, as it would.
- **Zones.** For display the planet has 24 nautical zones, `round(longitude / 15)`, UTC−12 to UTC+12, 15° wide and centred on multiples of 15° (`LocalSun.zoneOffsetHours`). They are only labels; the game uses the exact solar time.
- **Date line** at ±180°: crossing it eastward goes back a day, westward forward a day (just west of it, at 179.9°E, it is a day later than just east of it, at 179.9°W).
- The calendar display shows the local date and, under it, the zone time, the zone and the solar time ("15:00 UTC+9 · sun 15:18"); JourneyMap's minimap game time shows the local solar time ([[HUD Settings and Maps]]).
- Endless worlds have no longitudes and nothing changes there; neither does a planet with `weather.sun=vanilla`.

**Sleeping in multiplayer.** There is one clock, so a skip moves everyone's day. Players who are awake under a bright local sky (who could not lie down where they stand) are left out of the sleep count (`playersSleepingPercentage`) instead of blocking the night for everyone (`SleepStatusLocalMixin`); once their own sky darkens they count again (the count is refreshed when someone lies down, gets up, joins or leaves). The night is skipped to the latest local wake time among the sleepers; everybody elsewhere sees their own day jump forward by the same amount, as everyone's does in vanilla.

Not yet seen in game: checked by `SunTimeZoneCheck` (a self-checking test: offsets, zones, the date line, local dates, the sun across the planet, sleeping and waking, the weather's daily cycle).

### Shader packs (Iris)

A shader pack learns where the sun is from several Iris uniforms; with the climate sun they all describe the same local sky (`IrisCelestialSunMixin`, `IrisShadowSunMixin`, `IrisHardcodedTimeMixin`, computed once per frame at the camera by `CelestialFrame`):

| Uniform | With the climate sun |
|---|---|
| `sunPosition`, `moonPosition`, `shadowLightPosition`, the shadow camera (`shadowModelView`) | **Real sun**: the real directions on the sky tilted by the latitude; the sun moves along its small circle at 15°/h · cos δ. **Pack's sun**: the pack's own path, built as Iris builds it in any world from the pack's `sunPathRotation` and `sunAngle` (below). Chosen by the client setting **Shader Sun & Shadows** (next paragraphs). |
| `sunAngle` | The **phase of the local day** (`SunModel.phaseAngleDeg`): 0 at the real sunrise, 0.25 at local noon, 0.5 at the real sunset, 0.75 at local midnight, **linear in time** by day (0.5 / day length per hour) and by night. Below 0.5 exactly while `sunPosition` is above the horizon. Polar day: it sweeps from just above the eastern horizon (at the midnight sun's height) to just above the western one and steps back at local midnight; polar night the same below the horizon, stepping at local noon. |
| `shadowAngle` | `sunAngle` by day, `sunAngle − 0.5` by night (the moon), as in OptiFine. |
| Iris's day test (picks `shadowLightPosition`, `shadowFade`) | The same day half as `sunAngle`: the real sun's centre above the horizon. |
| `timeAngle`, `timeBrightness`, `day`, `night`, `dawnDusk` (Iris's built-in compatibility uniforms) | Computed from the phase's day tick (0 at sunrise, 6000 at noon, 12000 at sunset). |

Before 2026-12 `sunAngle` was the real direction projected on the east-west plane. That kept day and night right but, wherever the sun's path is tilted, it crawled near the horizon and raced through noon (its rate changed by 2–6× at 50°, 15–170× at 75°, and it swung back and forth in polar day). Packs that rebuild a sun from `sunAngle` and their own `sunPathRotation` constant — **Complementary** does: its sun glow, sky, light direction, `noonFactor`/`nightFactor` and day/night colours all come from `sunAngle` (through its `timeAngle`), not from `sunPosition` — showed a second sun that slowed, sped up and slowed again on its own path while the drawn sun and the shadows followed the real one. Now that sun rises and sets with the real one and moves at an even pace. It still runs on the pack's own path (Complementary Unbound: a great circle tilted 40° to the south, through 50° at noon), which no uniform can bend into the latitude's sky without editing the pack: by day its direction differs from the real sun by about 7° on average at the equinox at 50°N, 20–35° in summer and winter, and 45–50° in polar day (a fixed path cannot circle the sky), about as much as before. Packs that light from `sunPosition` / `shadowLightPosition` (the mod's own pack, Photon, which reads `sunAngle` only as a day/night switch) follow the real sun exactly. Checked by `SunShaderCompatCheck` (a self-checking test); not yet seen in game.

**Shader Sun & Shadows** (client setting `shader_sun`: Auto, Real sun, Pack's sun; Clouds & Shader Packs page) settles that disagreement one way or the other. With **Real sun** everything above holds. With **Pack's sun** the direction uniforms, the shadow camera and the vanilla sky's discs are built exactly as Iris builds them for an ordinary world (`CelestialFrame.packSunDir`: `Ry(−90)·Rz(sunPathRotation)·Rx(angle)·(0, 100, 0)`; `CelestialFrame.packShadowRotation`: `Rx(90)·Rz(−360·(shadowAngle − ¼))·Rx(sunPathRotation)`, the same as Iris's `CelestialUniforms` and `ShadowMatrices`), fed with the phase of the local day at the frame's instant. A pack that draws its sun from `sunAngle` then sees its light and shadows come from that sun: Complementary's sun (its `sunAngle` → `timeAngle` remapping and vanilla-style easing, re-derived) is within 0.9° of `sunPosition`, `shadowLightPosition` and the shadow camera at every `sunPathRotation` it offers (−40, −25, 0, 30), over whole days at 50°N and 75°N; with Real sun its drawn sun is 7° (50°N equinox) to 35° (50°N midwinter) and 44° (75°N polar day) on average away from the shadows' light with its default −40. The timing (`sunAngle`, `shadowAngle`, the day test, `timeAngle` and the other day-tick uniforms) is the real local sun's phase in every mode; only the path across the sky is the pack's. **Auto** uses Real sun for the mod's standalone pack and Photon + TD Weather, recognised by the installer's marker file `shaders/td_weather_patch.txt` inside the pack Iris reports in use (`Iris.getCurrentPackName`, checked once per pack; by the name if the pack cannot be read), and Pack's sun for every other pack. The choice is read every frame, so changing it or switching packs needs no restart. Without a shader pack the vanilla sky always shows the real sun. With a pack, Iris tilts the vanilla sky's sun, moon and stars by the pack's `sunPathRotation`; with Real sun the mod now undoes that tilt so the disc stays at `sunPosition`. Checked by `ShaderSunSettingCheck` (a self-checking test); not yet seen in game.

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
| Snow layers | As deep as the snow lies at that place and height (see [[#Snow on the ground]]) |
| Water freezing | On days with a mean of −2 °C or below (or air at −5 °C); the ice melts again above about 3 °C once the day's mean is above 0 °C |
| Lightning strikes | Only in chunks under a thunderstorm |
| The game's "is it raining here" check | Asked of the weather at that block |
| Vanilla clouds | (Not drawn at all with a shader pack that brings its own.) Drift with the low cloud layer's wind. Left out where they would lie inside a mountain (in every world, with Sodium too), so that no cave has clouds in it; up to about 24 blocks behind a slope some may remain, but none within 48 blocks of a player whom no light of the sky reaches |
| River current | Faster after rain upstream |
| Crop growth | Follows the season's temperature, frost, heat and water at each crop (see [[Farming and Soil]]) |
| Rooms | A closed room has its own temperature from its blocks' insulation, leaks, heat sources, sun through glass and the ground; the display shows it beside the outdoor one (see [[Indoor Temperature]]) |
| Vanilla's world-wide weather cycle | Switched off; the world-wide rain and thunder levels are 0 unless a `/weather` command is in force |

## What is not there (yet)

These are **not** on this branch:

- **Seasons are a first version.** The terrain model's seasonality hardly tells oceanic from continental climates of the same mean temperature, so a dry-ish temperate place gets central-European winters and the coldest interiors stop near −25 °C in January; monsoons peak in July rather than before the rains; monsoon and desert rain totals can run up to about 10 % above the climate's; leaf colours do not change.
- **Melting snow does not raise the rivers yet**, and there are no avalanches.
- **No felt temperature, wind chill or temperature effects on players.** The display shows the air temperature.
- **No wind hazards.** The wind does not push, slow or blind players or mobs (only river water carries things).
- **Rain does not put out fires locally.** Fire still asks vanilla's world-wide rain flag, which under regional weather is only set by `/weather rain` or `/weather thunder`.
- The simulation radius is fixed at about 300 km.
- A few `weather.*` keys are read from `config/terrain-diffusion-mc.properties` for weather work still in development (`weather.physics`, `weather.fine`, `weather.calibration`, `weather.debug.perf`). `weather.fine` and `weather.calibration` change nothing yet. No physical weather is installed yet, so leave `weather.physics` at `legacy`: `physical` stops handing out today's weather and has nothing to put in its place. `weather.sim.radiusKm` (default 300) only sets how far the coarse weather pages sent to the client reach. `weather.micro=diagnostic` switches on an **experimental micro-climate** (cold-air pools in hollows and valleys, thermal belts on slopes, valley and lake breezes) in the new open-air weather the server sends; it is **off** by default and not tuned for play yet. See [[All Settings]] for every config key.

Known quirk: wind on exposed summits and in canyons can read unrealistically high (well over 150 km/h on an alpine scree slope, for example).

## Quick reference

| Quantity | Value |
|---|---|
| Weather update sent to each player | every 20 ticks (1 s) |
| Client falls back to vanilla after | 100 ticks (5 s) without an update |
| Simulation step | every 100 ticks (5 s) |
| Simulation cell / radius / edge ring | 3 km / 300 km / 100 km |
| Rain falls above rain level | 0.15 |
| Rain level and rate | rain = √(P / 8 mm/h): 0.15 = 0.18 mm/h, 0.35 = 1 mm/h, 0.5 = 2 mm/h, 1 = 8 mm/h |
| Wet-hour intensity (default rain) | 1.2 mm/h × e^(0.06 (T − 15 °C)), T the day's mean between −15 and 30 °C |
| Share of wet hours (default rain) | day's rate / wet-hour intensity, at most 90 % |
| Rain follows its source within | ~2000 model s (28 game s) |
| Storms build / die over | 2 / 6 model hours; showers 36 model minutes, at 4 × the wet-hour intensity |
| Thunderstorm above thunder level | 0.3 |
| Lapse rate | -6.5 + 0.0015 × precipitation °C/km, between -9.8 and -4.0 |
| Warmest / coldest hour | 14:00 / 02:00 |
| Day-night swing | 3.5 °C (wet) to 8.5 °C (dry) either way, up to +30 % in summer and −70 % in a high-latitude winter, up to 70 % less under cloud |
| Warm and cold spells | up to about 6 °C either way |
| Rain cooling | -2.5 °C at full rain |
| Minecraft temperature (mod biomes) | 0.15 + 0.045 × (T − 1 °C): snow and ice at 1 °C and below |
| Freezing / thaw | water freezes on days with a mean ≤ −2 °C; ice melts above 3 °C with a day's mean above 0 °C |
| Snow layer | 12.5 cm of snow; at most 8 on even ground |
| Seasons | one hemisphere, coldest day ~18-28 Jan, warmest ~mid/late July; amplitude from BIO4 (endless worlds: bias-corrected; planets: as the planet map has it); sea coldest 3 Mar |
| Steering wind changes every | 1800 game seconds (1.5 game days) |
| Local wind scan | 16 directions, 2 to 192 blocks |
| Local wind cap | 45 m/s |
| Gustiness range | 0.06 to 0.6 |
| Displayed gust | strongest of the last 10 s |
| Wind sounds silent below | 2 m/s |
| Calendar | 365 days, starting 1 Jan, Year 1 |
| Time zones (planet worlds, climate sun) | local solar time = clock + longitude / 15 h; zones round(longitude / 15), UTC−12 to UTC+12; date line ±180° |
