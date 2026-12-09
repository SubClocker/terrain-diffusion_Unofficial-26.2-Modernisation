# WP2 final plan: a physically simulated atmosphere, delivered in visible stages

User directive (verbatim): "I want everything to be grounded in real meteorological physics and simulation if possible. I want skies to be realistic not only graphically but also in itself".

This plan merges plan_0 (fidelity-first) and plan_1 (incremental-first). It resolves every item of the adversarial critique, or accepts it with a stated reason (traceability table in §16). The physics end-state follows plan_0, corrected. The delivery tools come from plan_1: provenance mask, `hybrid` mode, per-stage rollback switch, `/td-weather sounding`, agreement probe.

Paths are relative to `src/main/java/com/github/xandergos/terraindiffusionmc/` (M/), or to the client source set (C:).

Read-only checks made for this synthesis (nothing in the repo was changed):
- `HeightConverter`: scale 8 = 3.75 m per block, build range -784..2031 blocks.
- `LocalTerrainProvider.peekClimate`: per coarse cell it gives elevation, annual mean T, annual P, BIO4 and BIO15, and only where the drainage network has already been solved. `getPipelineCoarse` gives a 7-channel coarse slice and runs on the shared inference thread.
- `SunModel`: clamps φ_eff to 66° and uses `Math.*`.
- `WeatherClock`: provides `seconds()` (monotonic, follows game time, jumps added) and `clock()` (overworld clock). `MicroEngine` and `LegacyEngine` step on `getGameTime`.

The user's test world (seed, scale 8, the alpine, desert-coast and lake spots) comes from the memory note project_test_world.md.

Revision 2026-12-08 (rotation): D2 rewritten (band latitude), D9 added, §3, §4.1-4.5, §5.1-5.2, §6.3, §6.5, §6.9, §7, §8, §10, §11, §12 (J1 note, S1 note, S2, S3, S7/S7b), §13, §14, §15, §16, §17 updated. Study and prototypes: scratchpad/wp2/rotation/ (DECISION.md, proposals, proto/results.md).

---

## 0. Honesty statement: what "physical" means in this plan

Every field the sky and the gameplay read is labelled with one of three words:
- **Simulated**: it comes from a prognostic equation integrated in time (conservation of mass, water, energy, potential vorticity).
- **Closure**: it comes from a published parameterisation fitted to Earth data (entrainment rates, RH_c, Kessler thresholds, Sundqvist, Kunkel visibility, the EIS relation, BRN regimes, Price-Rind, gust factors). These are standard practice in real weather models. They are still fits, and the plan names them as such.
- **Diagnosed**: a label derived from the simulated state at one instant (cloud genus and species, mammatus, banner cloud, pileus, wall and shelf cloud, Cu size spectrum, street and open-cell organisation, lee-wave wavelength).

`/td-weather clouds` and `/td-weather sounding` print this label next to each value.

---

## 1. Decisions the user must make

Each decision changes code, not only constants. A recommended default is given for each, so work can proceed.

### D1. The time rule (the most consequential choice)
A game day is 1200 s and is one calendar date, and the visible sun goes once round per game day. One physical clock for everything therefore forces **model time τ = 72 × game time** (24 h / 20 min). Under this rule:
- 1 game second = 72 model seconds;
- a front passes in 1-3 game minutes;
- a low lives 3-5 game days;
- a thunderstorm cell lives 25-50 game seconds;
- a year has 50-90 weather situations, as on Earth.

What drifts at real speed is only the *texture* of clouds you look at (§9). The 3 km cloud field itself evolves as a time-lapse.

| Option | Consequence |
|---|---|
| **A. τ = 72·t, everything on one clock (recommended)** | Physically consistent: water budget closes, convection follows the afternoon, soil and snow heat capacities are real. The sky is a time-lapse of a real sky. Storms build in under a minute. |
| B. Lengthen the game day (e.g. 60 min → τ = 24·t) | Same physics, slower weather. Changes gameplay: crop growth, mob cycles, bed timing. Needs a day-length mechanism we do not have yet. |
| C. Synoptics slower than the sun (k_syn < 72, split clocks) | **Rejected.** Mixed clocks break the water budget and the convection/diurnal coupling, and make soil heat capacity wrong (critique R1). They also cut the weather situations per year to k_syn/72, so wet-spell and wet-day statistics cannot match a 365-day climate. It is listed so the user knows why the slower option is not offered on the same terms. |

### D2. Rotation: a band latitude, no hemispheres (revised 2026-12-08)
- **User decision, 2026-12-08:** the earlier pure f-plane (f0 = 1.0e-4 everywhere) is withdrawn. Coriolis must vary with a latitude-like coordinate, for the atmosphere, the boundary layer and the ocean alike, so that gyres, western boundary currents and eddy-driven jets *can* arise. Hemispheres stay rejected (f > 0 everywhere).
- **Final design (`weather/rotation/Coriolis`, from the merged rotation study, rotation/DECISION.md):**
  - Mode **BAND**: f(y) = f_m − Δf·cos(2π(y − y0)/P), y = −z in km (north = −z), P = the L2 period (16,384 km; "high" L2 keeps the same domain, so P never changes). 25-70° equivalent: f 6.16e-5 … 1.370e-4 s⁻¹, f_m = 9.93e-5, β_max = 1.45e-11 m⁻¹s⁻¹ (Earth at 45°: 1.62e-11). Analytic, exactly periodic, straight contours; no climate or terrain input, no smoothing.
  - Phase: world spawn sits mid-band where β is largest (≈ 43° equivalent). The f-maximum ("pole") line lies 4,096 km to −z, the f-minimum ("pseudo-equator", f still > 0) line 4,096 km to +z.
  - Mode **FPLANE**: returns exactly 1.0e-4. It is the mode of every world created before S2 ships (no rotation record = FPLANE), so S0/S1 output is bit-identical.
  - The mode and its parameters {mode, P_km, z_eq_block, version} are **world state**, written to SavedData at world creation, never recomputed or retrofitted, and synced to clients.
  - Default for new worlds: BAND when the world is a latitude world (D9 = G2); FPLANE otherwise, with BAND as a creation-time option. Reason: without a planetary temperature gradient BAND changes BL depth and Ekman physics but makes no storm tracks or gyres (D9).
- **The two old objections, resolved:**
  - (1) "Reversed-β regions give spurious easterly jets." Measured false: f(y) is even about each extremum line, so the reversed half is an exact 180° rotation of the normal half (vorticity is invariant under rotation). Its jets blow toward −x but are westerlies relative to the local pole (prototype symmetry 0.97-1.0). The real artefact is the two **β = 0 lines**: antiparallel flows meet there and, with eddy sources uniform in y, energy piles up (±20 m/s jets, ~20× EKE in the stirred prototype). Bounded by tests and a pre-registered closure (§4.1, §14).
  - (2) "φ_eff contours close around cold mountains (fake topographic β)." Removed by construction: **φ_eff never feeds f.** Climate-derived f is rejected for good: in DEFAULT it carries δf/f 0.25-0.6 % (β 50-200× below Earth) with closed contours, halves eddy energy and gives friction-limited oceans (593 Sv, no western intensification); an equator network from warmth is topologically frustrated (≈ 37 % of segments sign-inconsistent).
- **Rejected options:** a true equator (f through 0, "E2"; QG singular, needs the S8 primitive-equation core and clockwise lows on half the world); the hybrid f = √(f_E² + f_min²) (QG invalid near 12°, untested at its proper period, same β = 0 warm line).
- **Consequences, stated plainly:** still **no trade-wind belt with a Hadley cell, no ITCZ at maximum β, no monsoon reversal, no Kelvin/Yanai waves and no hurricanes** (no f → 0). Only a true equator would place an ITCZ where β is largest; that is the one strong physical argument for hemispheres and stays a user choice for the future (requires S8). The band "planet" is cylinder-like: high latitudes cover as much area as low ones. In the reversed half, weather arrives from the side where the vanilla sun rises (D3 keeps the clock-time of sunrise identical, so only perception differs).

### D9. Planetary temperature gradient (new 2026-12-08; gates S2b)
- Measured in all rotation studies: storm tracks, eddy-driven jets, wind-stress curl for gyres and Gulf-Stream warmth come from a large-scale temperature gradient lined up with ∇f, not from f itself. The DEFAULT maps have none: θ_eq at σ 1000-1500 km has a std of about 0.05 K; L2 KE stays ≤ 0.3 m²/s² under any f. DEFAULT basins (widest sea run ~700 km) cannot hold gyres under any f.
- **G0 (default until the user chooses):** no gradient. L2 gives weak topographic, land-sea and moist forcing; L3 and convection carry the weather. BAND is optional.
- **G1:** a gradient in L2 only. **Rejected:** it breaks the §5 rule that long-term means match the maps and fights the L3 surface fluxes (30 K cold outbreaks into areas the maps call uniformly temperate).
- **G2 (recommended if the user wants Earth-like storm tracks or gyres):** "latitude worlds", a worldgen option outside WP2: a latitude term in the temperature hint (and a poleward BIO4 rise) of `SyntheticMapFactory`, in phase with BAND. New worlds only; changes terrain and biomes; existing seeds, including the test world, are unaffected but cannot be converted. Before promising anything, measure how much of a hint gradient the diffusion model's outputs actually follow (headless coarse-pipeline run). Prototype target: a 40 K pole-to-pseudo-equator contrast gave two 34 m/s eddy-driven jets and storm tracks, and Sverdrup gyres (0.86-0.95 of Sverdrup) in EARTH-size basins.
- First fact to check: the user's world preset and continent size (unverified; memory gives only seed and scale).

### D3. Which sun the radiation sees
- **Recommended (a):** radiation uses the **visible vanilla day**: sunrise and sunset at the same clock times everywhere, every date. φ_eff, smoothed over 500 km or more, sets only the noon sun elevation and the seasonal insolation amplitude.
  - Consequences: no polar day or polar night, and no long summer days. The seasonal temperature range still matches BIO4, because L2 is relaxed toward the atlas and corrected by harmonics (§5).
  - The plan_1 claim "polar-ish climates get long summer days" is withdrawn.
- (b) Drive the client sky from `SunModel` per location, so day length varies. Needs a client CC. Changes vanilla light-level mechanics (mob spawning, beds, crops) by location. Not recommended.

### D4. CPU budget
- Recommended ceiling: **≤ 0.7 % of one core per isolated player cluster** for L3, plus about 0.15 % shared for L2. Total ≤ 3 % at 4 clusters.
- Beyond the budget a global cell budget degrades resolution or cadence (§11). It never stalls the server.
- User choice: the ceiling value, and whether to allow "high" (5-layer L2 at 64 km, 3 km nest out to 150 km) on strong servers.

### D5. What is reproducible per seed
- **L2 (lows, highs, fronts, jet) is reproducible:** same seed plus the same clock history gives bit-identical L2, across restarts and machines.
- **L3 (3 km clouds, rain, cells) is consistent between all players on one server, but not reproducible across sessions.** It depends on when tiles were activated, i.e. where players walked.
- Surface stores (snow, soil, lake ice, SST anomaly) are saved, so they are shared across sessions.
- Option (not recommended): make L3 a short-memory function of L2. That gives reproducibility at the cost of air-mass memory (cold pools, rain-cooled air, persistent fog).
- User choice: accept, or ask for the short-memory variant.

### D6. Seasonal authority
- Recommended: `Seasons.java` stays the single source for amplitude, coldest day and sea lag. The atlas calls it, so farming normals, cellars and ground temperatures stay unchanged. The design's AtlasBuilder formulas become test oracles only.

### D7. Whose orographic rain pattern wins at 3 km
- The climate maps already contain orographic precipitation at coarse-cell resolution. Smith-Barstad produces its own 3 km pattern.
- **Recommended:** the physics (Smith-Barstad plus microphysics) decides where and when it rains. The maps decide how much rain falls per coarse cell in the long run, through a bounded, persistent multiplicative correction of condensation efficiency, ε ∈ [0.5, 2], fitted offline per coarse cell.
- Alternative: impose the map pattern at 3 km (less physical, closer to the maps).

### D8. Frozen daylight cycle
- With `doDaylightCycle false` the overworld clock stops. Under D1-A the weather then freezes too, consistently with the frozen sun.
- Option: keep the weather running on `seconds()` with the sun frozen, labelled non-physical (no diurnal cycle).
- Recommended: freeze the weather.

---

## 2. The clock table (one model clock)

Model time is τ = 72 × (overworld-clock seconds advanced). It is derived from `WeatherClock.clock()`, not from `getGameTime`, so `/time set` and sleeping move the weather and the season together. `MicroEngine`, `LegacyEngine` and `WindHazards` timing that feeds state move to this clock in S0.

| Component | Clock | Step |
|---|---|---|
| L2 synoptic core (dynamics, radiation relaxation, moisture) | τ | 1200 s τ (16.7 game s) |
| L3 advection of all layers and departures | τ | 720-1080 s τ (10-15 game s) |
| L3 boundary layer, surface energy balance, soil and snow heat | τ | same step (sub-stepped where stiff) |
| Microphysics, condensation, sedimentation | τ | same step (implicit or sub-stepped) |
| Convection (Betts-Miller tendency and cells) | τ | same step; cell lifecycle in τ |
| Surface stores (SWE, soil water, lake ice, SST anomaly) | τ | same step |
| Sun and radiation (D3) | τ (= the visible day) | same step |
| Season and day of year | τ (= calendar) | - |
| Rain accumulation on the ground, rivers, farms | τ: mm per model hour × model hours | no separate k |
| Renderer cloud texture drift | **real game time**, at the real layer wind (m/s) | per frame |
| Interpolating cell growth and the 3 km fields between published steps | real game time | per frame |
| Lightning flash rate, thunder sound, flicker | **real game time**, at the physical flashes per minute | per tick |
| Player-felt wind, gusts, wind hazards | instantaneous value of the state (real m/s) | per tick |

Consequences, written down once:
- FA's k table (stratiform 72, cells 6-12, squall lines 12) is **deleted**. Precipitation accumulates in model time, so a 5 mm/h rain lasting 2 model hours deposits 10 mm in 100 game seconds. The annual total in one game year equals the simulated annual total, and the water budget can close.
- Lightning is deliberately not time-lapsed. Otherwise a storm with 10 flashes/min would strobe 12 times a game second. A storm living 40 game seconds therefore shows only a few flashes. This is a presentation choice and is stated as one.
- Air at 10 m/s crosses a 3 km cell in 4 game seconds. The published 3 km fields are therefore interpolated in time on the client (S0 adds a two-generation page buffer).

---

## 3. Architecture

```
L1  ClimateAtlas     Per coarse cell: the four REAL channels (annual mean T, BIO4, annual P, BIO15)
                     + elevation, land/sea, roughness, albedo. DERIVED PRIORS (labelled) with formulas, §5.1.
                     Day-of-year temperature comes from Seasons.java (D6).
L2  SynopticCore     One world-wide moist QG model, f(y) from Coriolis (D2: BAND or FPLANE), doubly periodic 16,384 km square at the origin.
                     Default 3 layers at 128 km; "high" = 5 layers at 64 km. Integrated in τ on its own thread,
                     kept >= 2 steps ahead of L3 (forecast buffer). Immutable snapshots.
L3  RegionalSim      Union of world-anchored tiles around all players, NESTED: 3 km inner square (±75 km),
                     9 km outer ring to ±300 km. BL slab + 4 free-troposphere layers (FT4 ice-only). SoA float
                     buffers, table-driven thermodynamics. Prognostic heat, total water, liquid, ice, cloud fraction.
                     Interior free and conservative; L2 enters only through the 2-tile lateral zone,
                     the large-scale w and the pressure gradient.
Cells               Lagrangian ConvCells that REALISE the column convective tendency (no separate rain).
L4-L6 (exist)       MicroTerrain / MicroClimate / AirModel point diagnosis below 3 km, API unchanged.
```

Threads (daemon, MIN+1 priority, skip-if-busy): `td-weather-synoptic` (L2), `td-weather-sim` (L3), `td-weather-atlas` (L1 and calibration, throttled to ≤ 25 % duty while the terrain inference thread is busy). The legacy thread is a watchdog fallback only, once S4 ships.

Publication stays as in FA: one immutable view per producer in a volatile holder. `RegionalView.sample` is allocation-free. Outside coverage it returns climatology (source 4).

---

## 4. L2 synoptic core (corrected)

### 4.1 Equations
- Moist multi-layer QG (Phillips 1956; Vallis ch. 5-6), with the Lapeyre & Held 2004 moisture tracer in the lower layers.
- **Layer count and resolution are matched to the deformation radii.**
  - Default: 3 layers at 128 km. This resolves the first baroclinic radius (about 800-1000 km) and the second roughly.
  - "high": 5 layers at 64 km. The higher modes (about 200-300 km) are resolved only there. Budget about 4× the default (§11).
  - 2 layers at 128 km is the S2a validation configuration.
- **PV with β (D2):** q_n = ∇²ψ_n + f(y)²·(Γψ)_n + f(y) [+ bottom term in the lowest layer], Γ the stretching matrix of the uniform reference N² divided by f². f(y) enters twice, both exactly:
  - planetary vorticity: the tendency carries v·β(y), computed in physical space inside the pseudo-spectral Jacobian (no Arakawa scheme needed); β(y) is one precomputed row array (StrictMath, once per world).
  - stretching F_m(y) = f(y)²·λ_m: L_d ∝ 1/f varies 580-1300 km across the band. Constant-f0 stretching (Marshall & Molteni) is **not** used: it biases the thermal wind by f0/f (0.73-1.6×) and the Phillips criticality.
- Inversion: horizontal FFT (own radix-2, StrictMath twiddles), vertical eigenmodes computed once (they do not depend on y, because N² is uniform; only the eigenvalues scale with f²).
  - FPLANE: unchanged, one division per wavenumber.
  - BAND: FFT in x; per k_x and baroclinic mode, the y operator ∂yy − k_x² − f(y)²λ_m is solved **in y-wavenumber space**, where f² = f_m² + Δf²/2 − 2f_mΔf·cos + (Δf²/2)·cos2 makes it an exact pentadiagonal band. Banded LU factorised once per world; cost 2-3× the f-plane inversion. Barotropic mode: plain FFT.
  - Energy and enstrophy are conserved for any time-independent f(y) (tested, §13).
- **Bottom topography:** PV term f(y)·h_b/H on terrain smoothed to 128 km, with **h_b = max(elevation, 0)** (the signed sea floor would act as a topographic β 30-85× planetary), clipped so that h_b/H ≤ 0.2. It lets continental plateaus force stationary waves.
- **β = 0 lines (D2 objection 1):** spawn sits mid-band, 4,096 km (≈ 1.09 M blocks) from either line. Pre-registered **closure**, enabled only if the EKE bound test fails (§13): extra scale-selective drag in the strips |β| < β_max/4, logged in `/td-weather perf`.
- **Time-step guard:** a deterministic velocity clip at the CFL limit for the fixed 1200 s step, logged when active. Never an adaptive step.
- **Moist static stability:** N²_eff = N²_dry·(1 − latent factor), floored at 0.3·N²_dry. Hyperdiffusion on m. The reduction acts in the moist (Lapeyre-Held) forcing and diabatic terms, not in the inversion operator, which keeps one uniform reference N² and stays separable under BAND.
  - Test: the ascent area fraction stays above grid scale. Moist QG otherwise collapses ascent onto single grid points.
- Dissipation: linear bottom drag (2-5 days τ), ∇⁸ hyperviscosity, top sponge.
- QG uses one horizontally uniform reference stratification. **Local static stability and tropopause come from the L3 column** (WMO 2 K/km rule), not from QG layers.

### 4.2 Forcing toward the world's climate (Held & Suarez 1994 style)
- Newtonian relaxation of layer temperature toward θ_eq(x, z, doy), τ_rad 15-40 days of τ.
- **θ_eq construction:**
  - Reduce the atlas temperature to sea level using the atlas free-air lapse rate.
  - Then smooth over σ = 1000-1500 km.
  - Then apply the vertical stability profile.
  - Reducing first stops mountain ranges from creating fake baroclinic zones.
  - Taper to a constant within 1500 km of the domain edge, for periodicity. Under G2 (D9) the band component is periodic by construction and is exempt from the taper.
- **Relaxation target uses the local f:** ψ_eq,1 − ψ_eq,2 = R·ln(p_ratio)·θ_eq/f(y) (thermal wind with the local Coriolis parameter).
- **Wrap:** f is evaluated from ((z − z_eq) mod P) with the same phase as the L2 wrap; L3 beyond ±8,000 km uses the same modulo.
- Moisture source: relax m toward q_s(SST prior) over sea and toward a soil-limited value over land. From S7 on, L3 soil, snow and SST anomalies feed back once per game day.
- **Atlas coverage problem (found in the repo):** `peekClimate` answers only where the drainage network is solved. θ_eq over the whole domain therefore needs `getPipelineCoarse` over 16,384 km, on the inference thread the terrain also uses. S0 measures this cost and its determinism.
  - Result goes to a disk cache per (seed, continent size).
  - Fallback if too costly: build θ_eq lazily by 1024 km blocks, highest priority around players. Blocks not yet built use the domain-mean profile, so no baroclinicity there until built.

### 4.3 Fronts (semi-geostrophic sharpening, then diagnosis)
- QG fronts are weak, symmetric and collapse only at grid scale. So L2 fields are remapped with the **semi-geostrophic (geostrophic-momentum) coordinate transform** (Hoskins & Bretherton 1972), X = x + k×V_g/f(y) with the local f, before front diagnosis. This is cheap: one coordinate shift per point. It gives physical frontal sharpening and the correct tilt (sharper at the surface, on the warm side aloft).
- Diagnosis: thermal front parameter on the remapped 850-equivalent θw, masked by Petterssen frontogenesis (Hewson 1998). Polylines by marching squares. Typed cold, warm, stationary or occluded.
- L3 cross-front circulation: a Sawyer-Eliassen solution whose amplitude uses a **scale-aware frontogenesis estimate** (the 128 km frontogenesis scaled by the remap's contraction factor). FA's front-width table is a validation target only.

### 4.4 Snapshots, determinism, state
- Driver contract (CC): purity becomes "pure given a published snapshot pair and τ". `sample()` interpolates in time and bicubically in space, allocation-free.
- **Forecast buffer:** L2 runs at least 2 steps ahead of the L3 model time. L3 always samples the snapshots bracketing its exact τ. If L2 is late, L3 blocks for up to one step and then persists the last snapshot deterministically (the same choice on every run, logged). Scheduling order therefore cannot change results.
- StrictMath for every transcendental feeding state; Java arithmetic is already strict since 17. `SunModel` moves to StrictMath because it feeds state.
- State about 0.3 MB (default). SavedData every game day. Daily snapshots for 30 days, about 9 MB.
- **L2 → L3 handoff:** L3 receives the geostrophic velocity V_g = k×∇ψ, never a Φ to be divided by f (in QG Φ = f0ψ; dividing by the local f would err by f0/f, defining Φ = fψ adds a spurious βψ term). The BL pressure-gradient force is −f(y)·k×V_g. The pressure map in `/td-weather synoptic` shows f_m·ψ, labelled.
- Rotation record (D2) lives in its own SavedData entry `weather_rotation1`, loaded before L2 starts.

### 4.5 Spin-up and clock jumps
- **Shipped pre-spun state** for a generic climate, one per rotation mode (FPLANE, BAND at the fixed phase; G2 worlds get a G2 state). The analog library is per world, so it is automatically of the world's mode. On world creation, adapt for 60 model days (about 4300 steps, 1-2 min of one thread at ≤ 25 % duty).
- Optional full 1-year spin-up in the background, with status in `/td-weather perf`. Until adapted, L3 runs on the stub driver and cross-fades over 300 game seconds.
- **Forward jumps:** up to 10 days are integrated (≤ 720 steps, a few seconds, at background duty). Longer jumps (e.g. `/time add 100 days`) re-initialise deterministically from an **analog library**: L2 states saved by day of year during spin-up and normal play, picked by hash(seed, target date), then adapted for 5 model days.
- **Backward jumps:** up to 30 days restore the nearest daily snapshot and re-integrate. Beyond 30 days, analog re-initialisation as for long forward jumps. Surface stores are reset to their climatological value for the date, blended with the saved state by a 30-day weight.

### 4.6 `/weather clear|rain|thunder`
- Becomes a physical nudge: a ramped moisture and PV anomaly injected near the player, which the core then evolves. It is not an output overwrite.

---

## 5. Climatology closure (long-term means match the maps)

### 5.1 Targets: what the maps really contain
- **Hard targets (real channels):** annual mean temperature, BIO4 (SD of monthly means), annual precipitation, BIO15 (precipitation CV).
- **Derived priors (labelled, soft, documented formula each):**
  - monthly temperature: Seasons.java harmonic from BIO4, coldest day and sea lag;
  - monthly precipitation: a single annual harmonic with amplitude from BIO15. Phase prior: the warm season over continental interiors and the cold season over maritime west-facing coasts (a stated assumption, see §15);
  - wet-day frequency: an empirical relation to annual P and BIO15 (closure, cited in code);
  - SST: annual-mean coastal air temperature plus a damped, lagged seasonal cycle (mixed layer 30-50 m); plus the S7 upwelling and S7b gyre anomalies, applied only as a residual against the map (S7b);
  - diurnal temperature range: none; it comes out of the SEB and is checked only for plausibility by class.
- **Averaging rule:** BIO1-type means are (Tmax + Tmin)/2. The test computes model T2 the same way, which differs from the 24 h mean by about 0.3-1 K.

### 5.2 Bias removal
- **Primary: offline harmonic target correction.**
  - Run L2 plus the column proxy (§13) for 3-5 model years.
  - Per coarse cell, fit the bias of T against the atlas as mean + first 2-3 annual harmonics in day of year.
  - Subtract that from θ_eq(doy). Iterate 2-3 times.
  - This removes seasonal bias without lag. The earlier EMA could not: a 90-day EMA lags 57° and passes 0.54 of the amplitude, leaving about 84 % of the seasonal bias.
- **Order:** ocean coupling (S7 upwelling, S7b gyres) runs **before** the harmonic correction is fitted, so the correction never fights it twice. Over land the correction will absorb ocean-induced temperature anomalies; that is accepted (the maps win). Ocean effects are therefore expressed over sea (fog, Sc, cloud streets, sea-effect snow) and over land only where the map residual agrees.
- **Secondary: online update** of the same harmonic coefficients with τ ≥ 1 year. It leaves droughts and cold winters in place.
- **No anomaly coupling.** The model publishes its own full corrected fields, in thermal-wind balance with its winds. Plan_1's θ_clim + θ′ is dropped.
- **Precipitation:** after the harmonic correction, bounded adjustments in this order:
  1. evaporation supply coefficient;
  2. RH_c offset;
  3. ε per coarse cell (D7), bounded to [0.5, 2].
  - Any factor hitting a bound is reported as a physics bug to fix, not hidden.
  - Residual bias maps are published in the validation report.

---

## 6. L3 regional simulation

### 6.1 Domain, nesting and consistency
- World-anchored tiles. The simulated set is the union over all players of:
  - an inner 3 km square of ±75 km;
  - an outer 9 km ring to ±300 km.
  - Regions overlap by construction: **one simulation and one writer per cell**. Plan_1's "older region owns the tile" is dropped.
- About 2,500 inner cells and about 4,200 outer cells, so about 6,700 per isolated player instead of about 40,000.
- The outer ring exists so that weather can *arrive*: at τ = 72·t, air crosses 300 km in about 7 game minutes. The inner square covers everything visible, since render distance is about 1.9 km and Distant Horizons reaches tens of km.
- Two-way nesting at the inner boundary uses flux-form averaging, so water is conserved across it.
- New tiles start from the L2 target plus a sliced spin-up of BL and surface (≤ 20 ms slices). `covers()` is false until ready, and pages never wait (`awaitStep` removed).

### 6.2 Levels and variables (per column; SoA float buffers, no objects)
| Level | Prognostic |
|---|---|
| Surface (force-restore, Deardorff 1978) | T_s, T_deep, soil water, SWE in 4 elevation bands, lake T and ice |
| BL slab (CLASS type; Lilly 1968, Tennekes 1973) | h, θ_m, q_m, Δθ, Δq; at night: stable surface layer + residual layer (h_res, θ_res, q_res) |
| FT1 BL top-700, FT2 700-500, FT3 500-300 | S = θ + (L/cp)q_v, QT, q_l, q_i, cloud fraction a |
| FT4 300-tropopause | same, ice only (cirrus, anvils) |

- **Relaxation only in the lateral zone.** S and QT relax toward L2 only within the 2-tile boundary zone (and the outer edge of the 9 km ring). The interior is free and conservative.
- Large-scale forcing enters the interior physically through:
  - w_L2 (vertical advection and adiabatic cooling);
  - the L2 pressure gradient on the BL wind;
  - lateral inflow.
- Any remaining nudging (an optional weak interior θ nudge, τ ≥ 2 model days, off by default) is **booked as a source term** in the water and energy budget test. The earlier 600 s τ_mix, about 6 km of travel, is removed.

### 6.3 Winds
- FT layer winds come from L2 geostrophic winds plus the thermal-wind correction from L3 temperature departures.
- BL wind: slab momentum with surface drag, the L2 and L3 hydrostatic pressure gradient (cold pools, foehn; the L2 part is −f(y)·k×V_g, §4.4), and Ekman turning with the **local f(y) from `Coriolis`** (never φ_eff). Turning angle from roughness and stability; its sign never changes because f > 0 everywhere.
  - Inertial oscillation and the nocturnal low-level jet turn at the local f: the inertial period runs 12.7-28.3 h across the band. Near f = 2π/24 h (≈ 30° equivalent, inside the band) the jet is resonant (realistic, Shapiro & Fedorovich 2010) but stiff: the slab integrator is implicit in the Coriolis term and gets a resonance stability test.
  - Sea breeze: linear forms are singular at ω = f (≈ 30°, Rotunno 1983); use the damped form.
  - Ekman pumping into L2: w_E = curl(τ/f)/ρ = curl τ/(ρf) + β·τ_x/(ρf²); the same stress is handed to the ocean (S7).
  - Legacy and stub westerlies (`core/Stubs`, `WeatherModel`, `ClientPages`, `LegacyRegionalView`, `MicroClimate`) steer along the **local east**, weight β(y)/β_max (zero on the β = 0 lines, −x in the reversed half); unchanged (+x) in FPLANE.
- Monin-Obukhov for the 10 m wind.
- **Wind sanity (hard test):** the 10 m wind follows the BL profile. Ridge speed-up is bounded by the Jackson-Hunt form and the micro layer. Gust factor 1.4-2.0 depending on roughness and stability. The alpine spot's reported 168 km/h with 285 km/h gusts must not recur without a matching free-air jet.
- Each cloud layer drifts with its own wind. This removes the legacy same-direction ×1.3 and ×1.7 rule.

### 6.4 Vertical motion
w per layer = w_L2 (QG omega + Ekman) + w_front (Sawyer-Eliassen) + w_oro(z) + w_BLconv + convective mass flux.

**Orography (Smith & Barstad 2004, with its validity limits):**
- Window 600 km on the 3 km grid. FFT of terrain once per tile-set change.
- Rerun when the layer wind changes by more than 10 % or 10°.
- **Regime switch on the nondimensional mountain height Nh/U:**
  - Nh/U < 1: linear SB with the airflow term and the τ_c, τ_f delays.
  - Nh/U ≥ 1 (common: 3 km ridges at U = 10 m/s, N = 0.01 give about 3): compute the dividing-streamline height z_d = h(1 − U/(Nh)) (Sheppard). Flow below z_d goes around: blocking, upstream deceleration, gap flow. The linear FFT is applied only to the terrain above z_d.
  - The flow-splitting part is labelled a **closure**.
- SB's orographic condensation feeds the microphysics as a source; there is no separate rain field.
- **Lee waves and their wavelengths are subgrid.** The 3 km grid's Nyquist wavelength is 6 km, and trapped lee waves of 5-25 km span 1-8 cells.
  - Trapped modes are computed with the **non-hydrostatic** vertical wavenumber m² = l²(z) − k², using the Scorer profile l²(z) = N²/U² − U″/U. The hydrostatic branch has no trapped modes.
  - Output per cell (subgrid parameters for the shader): wave amplitude, wavelength, crest orientation, phase, rotor flag.
- **KH billows** (λ ≈ 7.5 × shear-layer depth, a few hundred metres to a few km) are subgrid too. Output: Ri, shear-layer depth, orientation and the saturation margin of the layer top.

### 6.5 Boundary layer, inversions, fog
- As plan_0 §5, now in τ: day-time entrainment, night stable layer, residual layer, valley stable-layer strength handed to the micro layer.
- **Local f in the BL (built S1 code):** `ColumnPhysics.F0` (now lines 44 and 517-521) sets the Zilitinkevich neutral (C_n u*/f) and stable (C_s √(u*L/f)) layer depths and their relaxation on the inertial time 1/f. In S2a it becomes a field `Forcing.f` (default 1.0e-4, so FPLANE stays bit-identical and the S1 tests are the regression gate); the column step stays position-free. Under BAND, BL, fog and cold-pool depths vary ±19 % over the ~1,300 km play area and ×2.2 across the band: the S1 fog and cold-pool tests are rerun at f_min and f_max.
- Fog types (radiation, advection, upslope, steam) come from saturation in the slab or the stable layer, not from rule tables.
- Fog depth from the saturated layer; visibility from Kunkel 1984 (**closure**).
- Sc decks: cloud-top LW cooling drives entrainment. Decoupling uses Bretherton & Wyant 1997 (**closure**). The EIS-cover relation is a validation target.

### 6.6 Clouds and microphysics
- Tiedtke-light prognostic condensate and cloud fraction per layer. Sundqvist RH_c as a cross-check (**closure**).
- Mixed phase between −38 and 0 °C with a WBF conversion rate.
- Ice supersaturation up to the Koop threshold in FT4.
- Single-moment warm rain (Kessler/KK2000 autoconversion with N_d by land and sea, accretion). Cold rain by deposition, riming and aggregation.
- Sedimentation between layers (virga, fall streaks), below-cloud evaporation and sublimation, melting-layer cooling.
- Precipitation type from the Bourgouin 2000 energy areas plus the Jennings 2018 humidity correction.
- Optical depth τ = 3·WP/(2ρ r_e) per layer. Two-stream SW, Prata LW, maximum-random overlap.
- **Rain split with L2 (no double counting):**
  - Inside L3 coverage, L2 condensation is used only for L2's latent heating. **Surface rain comes from L3 alone.**
  - Outside coverage, L2 rain is the climatological stand-in.
  - Test: L3 area-mean rain equals L2 rain over the same area plus an orographic redistribution that sums to zero over the area, within ±15 %.

### 6.7 Convection
- **Instability:** mixed-layer and most-unstable parcels. θe from Bolton, LCL from Romps 2017, moist adiabat from a table. CAPE, CIN, LFC, EL, DCAPE, 0-1 and 0-6 km shear, SRH, freezing and −10/−20/−40 °C levels.
- **Column tendency:** simplified Betts-Miller (Frierson 2007) in τ, deep and shallow branches.
- **Trigger (replaces "½w² ≥ CIN", which is off by 3-6 orders of magnitude):**
  - Lifting-displacement trigger: the parcel displacement ∫w dt over the lifting window (synoptic, frontal, orographic and BL-convergence w) must reach z_LFC − z_parcel.
  - Or a thermal-perturbation trigger in the Kain-Fritsch form, ΔT ∝ (w − w_c)^(1/3).
  - Plus a CIN versus BL-TKE closure (Mapes 2000): the triggering probability falls as exp(−CIN/TKE).
  - All labelled **closure**.
- **Cells realise the tendency.** Per column window, the number and area of ConvCells are closed so that their integrated rain equals the column's Betts-Miller rain. There is no separate cell rain.
  - Positions inside the 3 km cell are seeded by hash(seed, tile, cell, window), shared by all players.
  - Triggering depends on the L3 CIN, which depends on history; this is accepted (D5).
- **Updraft:** entraining plume gives w_max and the cloud top. Overshoot above the EL is **z_os ≈ w_EL/N** (the earlier ∝ w²/(2N²) had units of m²).
- **Lifecycle in τ** (towering → mature → dissipating) from plume and downdraft budgets.
  - Organisation by BRN and the RKW criterion (**closure**). Bunkers motion for supercells.
  - Outflow as a density current from DCAPE and evaporation, kept as a BL cold-pool departure. Gust-front retriggering.
  - Anvils detrained at the EL and advected by the FT4 wind.
  - Hail from updraft versus terminal speed.
- **Diurnal check under the one clock:** Cu at mid-morning, Cb by mid-afternoon, decay at night, over sea a night maximum. This works because cells live 30-60 model minutes inside a 24 model-hour day.
- **Lightning:** flash rate per cell from the ice flux (McCaul 2009), checked against Price-Rind and Romps 2014. Played in real game time (§2). `LightningField` draws from the cells' rates.

### 6.8 Cloud type (diagnosed, not simulated)
- Genus and species per layer from the state: the tables of plan_0 §6.4 and plan_1 S6.1, unchanged in content.
- Every entry is stated to be a **diagnosis** from 3 km fields: Cu/Sc/St/Ac/As/Ns/Ci/Cc/Cs/Cb, lenticular, cap, banner, pileus, mammatus, shelf/wall, KH fluctus, streets, open/closed cells, Cu size spectrum.
- Organisation statistics (streets −h/L 5-25 with shear; open cells −h/L > 25 when precipitating) are **closures**.

### 6.9 Surface coupling
- Snow bands with SEB melt, soil bucket with Penman-Monteith ET, lake mixed layer and Stefan ice, slab-ocean SST anomaly (30-50 m). All in τ, so heat capacities and damping depths are the real ones.
- Slab-ocean source terms: coastal Ekman upwelling (every rotation mode, S7) and the gyre SST anomaly (BAND only, S7b).
- Coarse aggregation to L2 once per game day. Saved per tile.

---

## 7. No-double-counting rules (summary)
1. Large-scale rain: L3 alone inside coverage; L2 rain only outside (§6.6).
2. Convection: the cells realise the Betts-Miller rain (§6.7).
3. Orography: physics decides the pattern, the maps decide the coarse-cell totals through bounded ε (D7).
4. Relaxation: lateral zone only, or booked as a budget term (§6.2).
5. Temperature: one corrected full field, no anomaly composite (§5.2).
6. Ocean: upwelling and gyre SST anomalies only as a capped residual against the map's coastal climate, zero mean along each band-phase line per basin; ocean coupling before the bias fit (§5.2, S7b).

---

## 8. Determinism and multiplayer
- **L2:** bit-identical per seed and clock history (forecast buffer, StrictMath, own FFT, fixed loop order, no parallel reductions).
- **L3:** one union simulation, one writer per cell. Consistent between all players at any instant. Depends on tile activation history, so it is not reproducible across sessions (D5).
- **Cells:** seeding is shared and deterministic; triggering is history-dependent (accepted). The cell list is saved (`weather_cells1`).
- **Rotation record:** {mode, P_km, z_eq_block, version} written once at world creation (not tied to spawn, `/setworldspawn` or the L2 size), synced to clients in a versioned payload; a client/server version mismatch fails visibly. Ocean solutions are cached by (seed, size, mode, solver version).
- **Acceptance:** two players 100 km apart report identical `/td-weather detail` at a shared point; a restart reproduces L2 exactly; save-load round trip is identical.

---

## 9. Scale and rendering at 3.75 m per block
- Render distance (about 512 blocks, about 1.9 km) lies inside one or two 3 km cells, so **almost everything visible is subgrid**. The shader therefore gets:
  - **bicubic spatial and linear temporal interpolation** of every page field it reads (two published generations kept on the client);
  - **per-layer subgrid statistics:** cover, mean cell size, organisation (streets, open/closed cells, waves), lee-wave amplitude, wavelength, orientation and phase, and the KH parameters. These drive procedural noise with physically matched statistics (Cu size power law about −2, Neggers 2003);
  - **genus blending** across cell edges (the type weights are interpolated, not the codes), so there are no 3 km seams in cloud type;
  - **real-time texture drift** at each layer's real wind, while the field envelope evolves on τ (D1).
- Heights: CLOUD_BASE, FREEZING_LEVEL and the new per-layer base and top fields are **int16 metres a.s.l.** The current uint8 × 50 m saturates at 12.75 km.
- Cloud tops above about 7.6 km lie above the build limit (2031 blocks × 3.75 m). S4 includes a check that Photon renders cloud volumes in sky space above the build height (it ray-marches its own volume; to be confirmed with a test scene). If it does not, the shader caps the volume and renders the rest as a sky layer.
- The shader drops its own `tops()` and anvil heuristics when source ≤ 2. Tropopause comes from the weather2 column.

---

## 10. Contract changes for the integrator (other workflows are editing the repo)
1. Driver purity "given snapshot pair + τ"; a stateful `SynopticDriver` (step, save, load).
2. RegionalSample additions:
   - provenance bitmask;
   - pPrimeHpa and theta850AnomK (pending);
   - per-layer w, LWP/IWP, base/top/τ/ice fraction/genus weights;
   - visibility, precipitable water, DCAPE, shear, SRH, frontType;
   - subgrid wave and KH parameters.
3. Page field ids above 42 (frozen ids unchanged); int16 widening of CLOUD_BASE and FREEZING_LEVEL.
4. `weather.physics=hybrid` as a third value; per-stage switches `weather.stage.<n>`.
5. Clock source: `MicroEngine`, `LegacyEngine` and the engines' `clockJump` use model time derived from `WeatherClock.clock()`.
6. Pending FA CCs (pool hand-back; physical view fills sstC, amplitudeK, coldestDoy).
7. Rotation (S2a): new `weather/rotation/Coriolis` + `RotationState` (SavedData) + versioned rotation payload; `ColumnPhysics.Forcing.f`; local-east steering in Stubs, WeatherModel, ClientPages, LegacyRegionalView, MicroClimate. G2 (D9) would be a worldgen CC to `SyntheticMapFactory`, outside WP2.

---

## 11. Performance budget (with gates, not promises)

| Component | Cadence (game time) | Target cost | Share of one core |
|---|---|---|---|
| L2 3-layer 128² (omega, SG remap, fronts) | 16.7 s | ≤ 25 ms | ≈ 0.15 % (shared) |
| L2 "high" 5-layer 64 km (256²) | 16.7 s | ≤ 100 ms | ≈ 0.6 % (shared) |
| L3 nested, about 6,700 cells × 6 levels | 10-15 s | ≤ 60 ms (≈ 9 µs per cell, all processes) | ≤ 0.6 % per cluster |
| Smith-Barstad + trapped-wave FFT 256² (inner window) | on wind change, ≥ 30 s | ≤ 20 ms | ≤ 0.07 % |
| Cloud diagnosis, publish | per step | ≤ 3 ms | in L3 |
| L2 BAND extras (v·β term, banded y inversion) | 16.7 s | +3-6 ms | ≈ +0.03 % (shared) |
| BL local f, coastal upwelling | per step | ≤ 0.5 % of L3 | negligible |
| Ocean gyre solve (S7b, BAND, qualifying basins) | once per world + once per model year, atlas thread | ≤ 20 s Java, 30 km grid | ≈ 0 (off-thread, ≤ 25 % duty) |
| **One isolated player** | | | **≈ 0.75 %** |
| **Four clusters** | | | **≈ 2.6 %** |

Rules:
- Tables for e_s(T), q_s(p,T), the moist adiabat, exp and pow on the hot path. StrictMath only when building tables (it costs 50-100 ns per call).
- SoA float buffers, double-buffered, publish by swap. No per-step allocation (legacy allocates 3.7 MB per step).
- **Micro-benchmark gate at S3:** ns per cell for each process (advection, BL, SEB) must be within budget before S4 adds microphysics. The gate is re-run at S4, S5 and S6. A failed gate blocks the stage.
- **Global cell budget:** with more than 4 clusters (up to 8), first lengthen the outer-ring step, then coarsen the outer ring to 12 km, then shrink the inner square to ±50 km. Never stall. `/td-weather perf` shows the active level.
- Atlas build: measured in S0 (§4.2). Spin-up capped at 25 % duty and normally replaced by the pre-spun state.
- Rotation is not a budget risk: totals stay ≈ 0.75 % per isolated player and ≈ 2.6 % at four clusters. P stays 16,384 km; a 256²/32,768 km domain (4-5× L2 cost and 4× the atlas build) is not planned.
- The ocean cost is a Java measurement gate before S7b (scipy timings of 1.3-7 s do not transfer).

---

## 12. Stages (each shippable and visible; rollback switch per stage)

Every stage ends with:
- unit and idealised tests green;
- `/td-weather perf` within budget;
- the agreement probe passing;
- the rollback switch verified;
- before/after renders and soundings at the user's spots (alpine, desert coast, lake shore, from memory).

A zipped Windows jar (`-PuseCpu=false`) is built only at the **J** milestones, with a note on what is simulated, closure, diagnosed or still legacy.

### S0. Harness, plumbing and one clock (no new physics) - J1 with S1
**Harness:**
- Headless `weatherRun` builds the atlas for a seed and scale and runs L2 (later L3 and the column proxy).
- It writes climatology maps against the four real channels, time series, skew-T PNGs and a week GIF.

**Plumbing:**
- `RegionalBoot.init` installs the ClimateAtlas (calling Seasons, D6) and re-installs it on SERVER_STARTED.
- Reroute every legacy bypass behind `air()` and RegionalView in hybrid/physical mode: temperatureAt, dayMeanTemperatureAt, mayFreezeAt, iceThawsAt, thunderAt, recentRain, the legacy `weather` payload, `local()`, the shader bridge cloud base and tropopause.

**Clock:**
- Model time from the overworld clock; engines moved off `getGameTime`.
- Sun per D3 (vanilla day length, smoothed φ_eff for noon elevation). SunModel on StrictMath.

**Other:**
- Pages stop `awaitStep`; two-generation client page buffer for time interpolation; WeatherPerf stages registered; provenance mask.
- Measure: atlas build cost for the whole L2 domain on the inference thread, and its determinism.

**What changes in the sky:**
- Clouds no longer freeze or smear after teleports.
- Cloud base and tropopause come from the page, not one global value.
- Sun height follows the climate's φ_eff without changing day length.
- HUD, body, farm, river and sky agree.

**Tests:** agreement probe (20 points: HUD T = body T = farm T within 0.1 K; client rain = server rain); atlas equals Seasons within 0.05 K; clock-jump unit tests (sleep, /time set forward and back).

**Rotation impact on J1 (2026-12-08): none.** S0/S1 ship unchanged. `ColumnPhysics.F0 = 1.0e-4` is exactly the FPLANE value, and every world created before S2 is FPLANE by rule (no rotation record), so nothing written by J1 must later change. The sun (S0) never depends on the rotation mode.

### S1. The column in model time - J1
- Diagnostic vertical profile (hypsometric heights, moist-adiabatic reference where convectively adjusted, WMO tropopause).
- Slab BL with residual layer and stable night layer. Force-restore SEB. Clear-sky and climatological-cloud radiation on the D3 sun.
- **Written in τ from the start**, so S4 does not rewrite it.
- Fog from saturation. Cloud base = mixed-layer LCL per cell. `/td-weather sounding`.

**What changes in the sky:** cloud bases differ by place and time of day (high in dry afternoons, low in humid mornings); valley fog at dawn after clear calm nights; overcast nights stay mild.

**Tests:** Romps LCL and Bolton θe against tables; CLASS/Wangara BL case in uncompressed τ (h(t) within 10 %); SEB closure to 1 W/m²; diurnal range by climate class plausible; fog frequency valleys > plains > ridges, none in deserts.

**S1 note (rotation):** S1 has no Ekman turning (the column carries wind speed only); f appears only in the BL depth and its 1/f relaxation. The F0 → `Forcing.f` change is made in S2a, bit-identical in FPLANE, with these tests as the regression gate; under BAND they are rerun at f_min and f_max (§6.5).

### S2. L2 synoptic core, validated headless first - J2 with S3
- S2a: dry 2-layer QG. Eady/Phillips growth rate within 2 % (FPLANE); baroclinic life cycle with occlusion; 10-year equilibrium without drift; determinism hash.
  - **Rotation plumbing (D2):** `Coriolis` (FPLANE/BAND), `RotationState` SavedData and payload, f(y)/β(y) row arrays, v·β term, F(y) stretching with the banded y inversion, constant-β test mode; `ColumnPhysics.Forcing.f` (bit-identical in FPLANE).
  - Rotation tests R1-R8 (§13).
- **Gate before S2b:** the user's D9 choice (G0 or G2) and the world-preset check. Under G0, S2b proceeds with a weakly forced L2 and the user is told so.
- S2b: 3 layers at 128 km; moisture with the N²_eff floor in the forcing terms only (the inversion operator stays separable); F(y) stretching; ψ_eq and SG remap with local f; h_b = max(elevation, 0); V_g handoff (§4.4); CFL guard; bottom topography; θ_eq with sea-level reduction; Q-vector omega; SG remap and front diagnosis; harmonic target correction; forecast buffer; per-mode pre-spun states; analog library; `/weather` nudges.
- **Gate before any in-game coupling:** a headless 10-year run passes the climatology targets for the four real channels (§13).
- **Hybrid bridge (S2.6, fixed):** under `hybrid`, the legacy WeatherSim reads L2 fields **directly at its own cells**: the 850 hPa wind as steering, the 500 and 250 hPa winds for mid and high layers, the large-scale ascent and rain for its rain shield.
  - There is no U_bt translation. Plan_1's "dynamics ×72, translate at real speed" is deleted: it counts advection twice, and lows would grow and decay in place.
  - WeatherModel's noise steering is deleted.

**What changes in the sky:** weather comes in spells. A low arrives, there is rain, then clearing behind a cold front, then a high with calm, clear nights. Clouds drift at real speeds (no more 40-120 m/s steering). `/td-weather synoptic` shows the pressure map with fronts.

### S3. L3 skeleton: nested tiles, layered winds, BL in 3D - J2
- Union-of-tiles nested domain; SoA buffers; semi-Lagrangian advection per layer with its own wind; lateral-zone relaxation only.
- BL and SEB from S1 in each column. Ekman/MO winds with the local f(y) (§6.3), inertial-resonance stability test, local-east steering of legacy westerlies. Thermal-wind shear with the local f. Wind sanity test.
- Clouds still from a simple saturation diagnostic, labelled as such.
- **Micro-benchmark gate.**
- Physical view becomes source 2 behind `weather.stage.3`. Legacy kept under `hybrid`.

**What changes in the sky:** high cloud visibly crosses low cloud at an angle ahead of warm fronts; inversions and BL depth vary across the landscape; realistic 10 m winds at the alpine spot.

### S4. Clouds and precipitation physics - J3
- Prognostic condensate and cloud fraction; mixed phase; ice supersaturation; microphysics with sedimentation, evaporation and melting; Bourgouin precipitation type; optical depth and two-stream radiation; Sawyer-Eliassen frontal ascent.
- L2/L3 rain split; water-budget bookkeeping.
- Payload: per-layer base, top, τ, ice fraction and genus weights. Shader interpolation and genus blending. Photon above-build-limit check.
- Legacy retired under `physical`; watchdog fallback to source 3.

**What changes in the sky:** the warm-front sequence Ci → Cs (halo) → As → Ns; brightness and shadow follow the condensate; drizzle from Sc; freezing rain on the cold side of warm fronts; virga under high-based cloud; no noise-blob rain.

**Tests:** water budget closes to 1e-4 relative per region-hour, including lateral flux and any booked nudging; Kessler/WBF box tests; Bourgouin classifier on test soundings; L3 versus L2 rain consistency within ±15 %.

### S5. Orography - (part of J4)
- SB with the Nh/U regime switch and dividing streamline; condensation source into the microphysics.
- Non-hydrostatic trapped-mode lee waves; subgrid wave and KH parameters to the shader.
- Diagnosed cap, banner, rotor and lenticular clouds; foehn.
- Bounded persistent ε correction fitted (D7).

**What changes in the sky:** lenticular stacks and wave-cloud bands over the alpine area in stable windy flow; cap and banner clouds on peaks; foehn gaps downwind; wet windward and dry lee slopes.

**Tests:** Gaussian ridge against analytic SB04 (5 %); trapped-wave wavelength against the two-layer Scorer analytic case; windward/lee ratio at the alpine spot against the atlas gradient.

### S6. Convection and storms - J4
- CAPE, CIN, DCAPE, shear and SRH; Betts-Miller in τ; displacement or KF trigger with the CIN-TKE closure.
- Cells realising the BM rain; plume top with z_os = w_EL/N; lifecycle, organisation, Bunkers motion, cold pools, gust-front retriggering, anvils, hail.
- Lightning from the ice flux in real time; diagnosed shelf and wall cloud, pileus, mammatus.

**What changes in the sky:** fair-weather Cu by late morning, towers by early afternoon, Cb with anvils sheared downwind by the upper wind, decay at night; squall lines with shelf clouds; lightning where tops are highest.

**Tests:** CAPE/CIN against MetPy reference soundings (5 %); land convective rain peaking in the afternoon and sea at night; land/sea flash ratio about 10:1; integrated cell rain equals BM rain per window; cell list identical for overlapping players.

### S7. Surface stores and calibration closure - J5 (default flips to physical here)
- Snow bands, soil and ET, lakes and ice, SST anomaly; coarse feedback to L2.
- Online harmonic update (τ ≥ 1 y); precipitation calibration order (§5.2); organisation statistics (streets, open cells).
- Full validation report (§13). `weather.physics` default flips to `physical` **only after the climatology gate passes**.
- **Coastal Ekman upwelling (S7a, every rotation mode; needs only f > 0).**
  - Offshore Ekman transport M = (τ_y, −τ_x)/(ρ f) from the **BL/L3 monthly** stress (seasonal; the DEFAULT L2 stress, ~3e-4 N/m², gives none), carried as a volume flux per unit coast length.
  - Source-water temperature from the S7b thermocline depth h where available, else the map's annual-minimum coastal T; the anomaly spreads offshore over max(R_d, U·τ_damp), R_d ∝ 1/f (10-40 km); balanced by air-sea damping (λ ≈ 30 W/m²/K).
  - None under sea ice (map T < −1.8 °C). Capped by the map residual (below).
- **Ocean gyres (S7b, added 2026-12-08, final model).** Wind-driven upper-ocean circulation, not a full ocean model. **BAND worlds only, qualifying basins only.**
  - **β from BAND f(y) only. φ_eff never feeds f** (φ_eff β gave β ≈ 0 over open sea: friction-limited 593 Sv, no western intensification). A flat-bottom f-plane gyre model is never run (friction-limited by construction).
  - **Basin gate:** median east-west sea run ≥ 600 km and area ≥ (1500 km)². No DEFAULT basin passes; DEFAULT worlds get upwelling and the slab SST only.
  - **Model:** 1.5-layer reduced-gravity Stommel/Munk with Parsons outcrop: β∂_xΨ + r∇²Ψ − A_H∇⁴Ψ = curl τ̄/ρ0, h² = h_E² + 2fΨ/g'. The moving upper layer is shielded from bottom topography (baroclinic compensation; Anderson & Killworth 1977), which matters because barotropic topographic β is 30-85× planetary in DEFAULT and dominant over 73-76 % of the EARTH open ocean.
  - Grid and solver: the periodic 16,384 km L2 domain at 30 km (≈ 284k unknowns, no artificial walls); r = 1e-7 s⁻¹, A_H = 2e4 m²/s (Munk width ≈ 110 km ≈ 3.6 cells; boundary currents somewhat wide, accepted); split into the coupled (Ψ, ζ) second-order pair, geometric multigrid, **fixed iteration count**, single-threaded fixed loop order. Islands by Godfrey's island rule.
  - **β = 0 strips** (|β| < 0.3 β_max): no geostrophic interior there, only local Ekman/upwelling dynamics (stops the 1/r frictional gyre: 7-20 Sv depending on r in the prototype). The cold dome along the f-minimum line (Ekman divergence) is kept; it is physical.
  - **SST anomaly:** steady advection-diffusion by the **upper-layer** velocity (Ψ/h, not a 4000 m mean), damped to the air.
  - **Separation front:** a linear model separates at the zero-curl line with no inertial jet. A parametric eastward extension of the boundary-current transport along the inter-gyre line, decaying over ~1500 km, is a labelled **closure** (off if it fails the residual cap).
  - **No double counting (measure first):** the map climate may already encode Earth's ocean currents, possibly with a fixed east/west coast asymmetry along world x. Before S7b, bin the map's coast-minus-surroundings annual T, P and BIO15 by coast-facing direction (±x, ±z) in DEFAULT and EARTH. Then regress the model anomaly against the map residual **per band half and per coast orientation**, apply only the residual, cap it where its sign disagrees with the map, and force zero mean along each band-phase line per basin (the map's mean gradient already holds the ocean heat transport). Report it.
  - Effects (where gate and cap allow): warm western-boundary and cold eastern-boundary coasts on the **local-west** coast (−x where β > 0, +x in the reversed half); sea fog and Sc over upwelling water; baroclinic zone along the SST front fed to L2 surface fluxes; sea-effect snow placed by SST.
  - Spin-up: real baroclinic adjustment takes 5-20 years; the steady solve stands in for it (approximation, §15). Re-solved once per model year off-thread, published at a deterministic model time.
  - **Tests:** O1 rectangle interior/Sverdrup 0.9-1.1 at r = 1e-7 and Munk width resolved; O2 western-intensification ratio > 3 in qualifying basins; O3 180° rotation symmetry of a symmetric basin ≥ 0.99; O4 β = 0 strip transport within ±20 % for a 3× change in r; O5 outcrop sign correct in both halves; O6 upwelling sign (coast on the right of the wind, f > 0 → offshore transport and cold anomaly) and none under ice; O7 residual cap and zero band-line mean hold; O8 Java solve ≤ 20 s on −Xmx3g under the heavy lock, hash stable across runs.

**What changes in the sky:** sea fog and low cloud decks over cold upwelling coasts, stormier seas along warm currents; cold-air outbreaks with cloud streets turning into open cells over sea; lake-effect snow bands; sea fog over cold water; snow that lasts in high shaded bands.

### S8 (optional, gated on budget). Ageostrophic dynamics
- A moist two-layer rotating shallow-water (mc2RSW) or semi-implicit primitive-equation core for L2.
- A reduced-gravity BL layer in L3 for barrier jets, gap flows and cold-pool gravity currents.
- Accepted only within the D4 budget.

---

## 13. Validation design (sampled, feasible)
A 10-year full-L3 run over every coarse cell would take about 2.4 h per region-year × about 750 regions, so it is infeasible. Instead:
- **Global statistics:** L2 plus a **column-only L3 proxy** on the coarse grid (same BL, SEB, condensation and BM code, 1D) for 10 model years. Targets on the four real channels:
  - T annual mean |bias| < 0.5 K in 90 % of cells and < 1 K everywhere (computed as (Tmax+Tmin)/2);
  - BIO4 within 10 %;
  - annual P within ±10 % per region and ±20 % per cell;
  - BIO15 within ±20 % relative.
  - Derived priors (monthly P, wet days, SST) are soft checks and reported only.
- **3 km statistics:** 24 sampled full-L3 regions × 3 model years, chosen across climate classes. They include the user's spots: alpine, desert coast, lake shore and the river spot, from memory. Checks:
  - diurnal temperature range by class;
  - fog days valley/plain/ridge;
  - windward/lee rain ratio;
  - cloud-type frequencies by regime;
  - thunder days;
  - snow-cover duration against months below 0 °C.
- **Synoptic statistics (L2):** 50-90 situations per year; lows 1000-2000 km; translation 8-15 m/s; wet spells 2-3 days and dry spells 3-5 days (soft); blocking 5-20 days.
- **Rotation tests (merged from V1-V12, T1-T11, O1-O17 of the rotation study; CI-sized, 365-day runs nightly, 10-year runs never in CI):**
  - R1 FPLANE regression: f ≡ 1.0e-4; S1 and S2a outputs bit-identical to the constant-F0 code.
  - R2 Rossby phase speed in the constant-β test mode within 2 % of −βk/(K² + F).
  - R3 banded y inversion against a dense reference ≤ 1e-10 relative.
  - R4 inviscid, unforced BAND run: energy and enstrophy drift < 1e-4 per 100 days.
  - R5 null test (objection 1): BAND with uniform θ_eq and no stirring stays at rest to round-off; with y-uniform stirring the reversed half equals the 180°-rotated normal half (≥ 0.97).
  - R6 β = 0 line bound: y-uniform stirring and y-uniform latent heating runs; EKE in |β| < β_max/4 ≤ 2× mid-band EKE, else the §4.1 closure is switched on and the test repeated.
  - R7 attribution (G2 only): Δf sweep and a run with the gradient maximum offset from the β maximum; the jet must follow β, not only ∂T/∂y. Residual-mean circulation reported.
  - R8 determinism hash across restart and save-load in BAND; rotation record round-trips; client version mismatch rejected.
  - S3: inertial-resonance stability of the BL slab at f = 2π/24 h; S1 fog/cold-pool tests at f_min and f_max.
  - S7: O1-O8 (S7b).
- **Case studies, scripted and rendered with a fixed seed, place, date and camera:** warm front; cold front with an NCFR; cold-air outbreak; summer convective day; alpine lee waves and foehn with the wind-sanity check; valley radiation fog lifting into St then Cu; marine Sc deck breaking up over warm land.

---

## 14. Risks
| Risk | Mitigation |
|---|---|
| Time-lapse sky looks too fast (D1) | Real-time texture drift, temporal interpolation, lightning in real time; D1 option B if the user prefers |
| Atlas over the whole domain too expensive on the inference thread | Measured in S0; disk cache; lazy 1024 km block build with priority around players |
| L2 climate drift or wrong eddy size | Harmonic target correction, drag tuning, N²_eff floor, S2 gate before coupling |
| CPU over budget with many players | Nesting, tables, benchmark gates, global cell budget |
| Calibration hides bad physics | Bounded factors; bounds hit = bug; residual maps published |
| Determinism broken by scheduling | Forecast buffer; deterministic persistence if L2 is late; determinism tests in CI |
| Contract collisions with other workflows | All CCs routed to the integrator; nothing merged before approval |
| Variable f adds a "latitude" but no weather in DEFAULT worlds (no gradient, no wide basins) | D9 gate before S2b; BAND default only with G2; told to the user plainly |
| G2 hint gradient not followed by the diffusion model's outputs | Headless measurement before G2 is offered; G2 is a worldgen CC, outside WP2 |
| β = 0 lines become eddy/jet hotspots (moist heating is y-uniform) | Spawn mid-band; R6 bound; pre-registered strip drag closure; ocean strips without geostrophic interior |
| Rotation parameters drift (L2 size change, spawn move, client mismatch) | World-state record at creation, never recomputed; versioned payload; P fixed at 16,384 km |
| Ocean solver slow or non-deterministic in Java | 30 km grid, multigrid on the (Ψ, ζ) split, fixed iterations, cache; Java timing gate O8 before S7b |
| Ocean anomaly double counts or contradicts the map's coastal climate | Coast-orientation measurement first; residual per band half and orientation; sign cap; zero band-line mean |
| Inertial resonance of the nocturnal jet near 30° destabilises the BL slab | Implicit Coriolis term; resonance test in S3 |

---

## 15. Remaining unavoidable approximations (stated honestly)
1. **Time-lapse (D1).** The large-scale and 3 km sky evolves 72× faster than real; only cloud texture drift, lightning and felt wind are real-time.
2. **Quasi-geostrophic large scale** (QG valid down to the band's 25° equivalent, Ro ≈ 0.16 for 10 m/s at 1000 km; the moist N²_eff reduction acts in the forcing terms, not the inversion). Fronts are sharpened by the semi-geostrophic remap, not simulated by primitive equations (until optional S8). There are no large-scale gravity waves, and jet streaks are geostrophic.
3. **Band planet without tropics (D2).** f varies along one imposed band coordinate (25-70° equivalent) that the world's climate does not show unless G2 is chosen. No Hadley cell, ITCZ at maximum β, monsoon reversal, equatorial waves or hurricanes (QG has no Hadley cell; f never reaches 0). Two β = 0 lines per period are artefacts with no Earth analogue (calm belts or, with y-uniform eddy sources, shear jets); bounded, not removed. High latitudes cover as much area as low ones (cylinder, not sphere). In FPLANE worlds: one f everywhere, as before.
3a. **Rotation and sun disagree under G0 + BAND.** f follows the band, the sun and the biome labels follow φ_eff; `/td-weather` shows the "rotation latitude" separately. Under G2 they agree by construction.
3b. **Ocean.** Steady 1.5-layer wind-driven gyres in qualifying basins only; no thermohaline circulation, no eddies, no inertial Gulf-Stream extension (a labelled closure stands in), no equatorial dynamics, no topographic steering of the upper layer; steady solve stands in for 5-20 years of Rossby-wave spin-up. Boundary currents are wider than Earth's (~110 km Munk layer at 30 km grid). Coastal upwelling width is parameterised (R_d not resolved). Over land the bias correction absorbs ocean-induced temperature anomalies.
4. **Fixed day length (D3).** No polar day or night, and seasonal insolation amplitude scaled only by noon elevation.
5. **Four real climate channels.** Monthly precipitation phase, wet-day frequency and SST are derived priors with stated assumptions. The phase of the wet season is a guess from continentality.
6. **Four free-troposphere layers at 3 km (9 km outside ±75 km).** Lee waves, KH billows, streets, cells, Cu sizes and everything within render distance are subgrid. They are rendered from physically derived statistics, not resolved.
7. **Closures:** entrainment, BL entrainment ratio 0.2, RH_c, autoconversion thresholds, droplet numbers, WBF rate, Betts-Miller τ, trigger constants, BRN/RKW regimes, flow-splitting below the dividing streamline, gust factors, Kunkel visibility, EIS, Price-Rind/McCaul lightning, Penman-Monteith coefficients. All fitted to Earth.
8. **Diagnosed cloud species and special clouds** (§6.8): labels on the state, not simulated objects.
9. **Single-moment microphysics.** No droplet-size evolution or aerosol transport (droplet number by land and sea only); no hail size distribution.
10. **Bounded calibration.** Precipitation efficiency per coarse cell (ε ∈ [0.5, 2]) and harmonic temperature target correction keep long-term means on the maps. These are corrections of a forced model, not first principles.
11. **Reproducibility (D5).** L3 depends on where players went; only L2 and saved stores are reproducible.
12. **Periodic domain.** Weather repeats every 16,384 km. Players further than about 8,000 km from the origin (about 2.1 M blocks at scale 8) see wrapped large-scale weather.
13. **Clock jumps.** Jumps over 10 days forward or 30 days back use analog states, not integration.
14. **Lightning frequency** is real-time per minute while storms are time-lapsed, so a storm shows fewer flashes in total than a real one.
15. **Contrails, aerosols, smoke and dust** are not modelled.

---

## 16. Critique traceability
| Item | Resolution |
|---|---|
| R1 mixed clocks | One model clock τ, clock table §2; k table removed; option C in D1 rejected with the reason; slab and SEB in τ from S1 |
| R2 U_bt time-lapse | Deleted; hybrid bridge samples L2 directly (S2) |
| R3 Coriolis | Revised 2026-12-08 (D2): analytic band f(y) > 0 shared by L2, BL and ocean; FPLANE kept as the bit-identical mode of pre-S2 worlds; climate-β and the φ_eff front mask dropped for good; missing tropical phenomena listed (D2, §15) |
| Rotation objection (1): reversed-β jets | Shown to be a 180° rotated copy (D2); real artefact = β = 0 lines; R5 null test, R6 bound, strip closure, ocean strip rule (§4.1, S7b) |
| Rotation objection (2): closed φ_eff contours | φ_eff never feeds f (D2); measured rejection of climate-derived f and equator networks |
| Review atm-1 / eng-1: forcing, not rotation, is the lever | D9 (G0/G1/G2), gate before S2b; G1 rejected; G2 measured before offered |
| Review atm-2: constant-f0 stretching inconsistent | F(y) = f²λ_m stretching, exact banded y inversion, ψ_eq and SG remap with local f (§4.1-4.3); eng-7's constant-f0 pick overruled (cost 2-3× inversion, in budget) |
| Review atm-3 / eng-5: warm β = 0 line, moist heating | R6 with y-uniform latent heating; strip drag closure; E2 noted as the only ITCZ-at-max-β option (D2) |
| Review atm-4: L2→L3 handoff | V_g handed over; BL PGF −f(y)k×V_g (§4.4, §6.3) |
| Review atm-5/6/7: overstated criticality, tautological tests, weak stirred runs | S2b 3-layer F(y) moist rerun is the gate; R7 attribution test; Hadley-cell absence stated (§15); stirred-run magnitudes not relied on, only R6 |
| Review atm-8 / eng-10: sun vs band | S0 unchanged; separate "rotation latitude" label; agree under G2 (§15 3a) |
| Review atm-9 / eng-2: periodicity and persistence | Modulo-P f with L2 phase; rotation record in SavedData; versioned payload; taper exemption under G2 (§4.2, §8) |
| Review atm-10: BL physics | Local-f depth, implicit Coriolis, LLJ resonance test, damped sea breeze, curl(τ/f) pumping (§6.3, §6.5) |
| Review atm-11: cylinder planet | Stated (D2, §15) |
| Review ocean-1: double counting with map coasts | Coast-orientation measurement first; residual per band half/orientation; sign cap; zero band-line mean (S7b, §7 rule 6) |
| Review ocean-2: DEFAULT has no gyre basins | Basin gate; preset check before S2b; upwelling + slab SST only in DEFAULT |
| Review ocean-3: prototype was barotropic flat-bottom | Final model 1.5-layer reduced gravity with outcrop, island rule, periodic domain, upper-layer advection (S7b) |
| Review ocean-4: β = 0 ocean artefact | No geostrophic interior in |β| < 0.3 β_max; O4 r-insensitivity test |
| Review ocean-5: upwelling magnitude | Volume flux, R_d-based width, source-water T, monthly stress, sea ice cutoff (S7a) |
| Review ocean-6: separation front | Parametric separated jet as a labelled closure |
| Review ocean-7: bias-correction interaction | Ocean before bias fit; over-sea expression (§5.2) |
| Review eng-3/4/6/8/9/11 | Java solver gate and multigrid (S7b, §11); per-mode pre-spun states (§4.5); F0 → Forcing.f, stale line numbers fixed (§6.5); CFL guard (§4.1); PLAN S7b φ_eff-β struck; tests merged (§13) |
| R4 sun | D3 (a) default; φ_eff smoothed ≥ 500 km; overworld clock everywhere; SunModel to StrictMath |
| R5 targets | §5.1: hard on 4 channels, priors labelled with formulas; (Tmax+Tmin)/2 rule |
| R6 EMA | Harmonic offline correction plus τ ≥ 1 y online; anomaly coupling dropped |
| R7 θ_eq | Sea-level reduction before smoothing; bottom-topography PV term |
| R8 double counting | §7 rules 1-3, tests in S4 and S6, D7 |
| R9 relaxation | Lateral zone only; optional interior nudge booked in the budget |
| B trigger, overshoot, waves, SB, fronts, moist QG, layers, stratification, closures, diagnostics | §6.7, §6.4, §4.1, §4.3, §0, §6.8 |
| C scale and rendering | §9; nesting §6.1 |
| D performance | §11 (tables, SoA, benchmark gate, global budget, spin-up cap, atlas measurement, clock-jump policy §4.5) |
| E determinism | Forecast buffer §4.4; union simulation; history dependence documented (D5, §8) |
| F staging | §12 merged order; provenance and rollback kept; default flip after the gate; sampled validation §13; alpine wind test S3; CCs §10 |

Accepted with reasons (not fully fixed):
- Cell triggering depends on history: inherent to a prognostic CIN.
- The periodic domain wraps beyond about 8,000 km: needed for a spectral global core, and inside the playable range for normal use.
- The wet-season phase prior is a guess: the maps do not carry it.
- The band latitude is imposed, not derived from the climate: the climate carries no usable latitude signal (measured), and only an imposed band meets f > 0, no closed contours, periodicity and Earth-like β together.
- β = 0 lines: bounded by tests and a closure, not removed; removing them needs a true equator (rejected with hemispheres).

---

## 17. References
As in plan_0 §16 and plan_1 §16, plus:
- Hoskins & Bretherton 1972 (JAS 29:11, semi-geostrophic fronts)
- Mapes 2000 (JAS 57:1515, CIN/TKE trigger)
- Kain & Fritsch 1990 / Kain 2004 (JAS 47:2784; JAMC 43:170)
- Sheppard 1956 (dividing streamline)
- Jackson & Hunt 1975 (QJRMS 101:929)
- Neggers et al. 2003 (QJRMS 129:3035)
- Rotation/ocean (2026-12-08): Stommel 1948; Munk 1950; Parsons 1969; Godfrey 1989 (island rule); Anderson & Killworth 1977; Marshall & Molteni 1993; Rhines 1975; Vallis 2017; Shapiro & Fedorovich 2010; Rotunno 1983; Held & Hou 1980

Cited from knowledge; not opened in this session.
