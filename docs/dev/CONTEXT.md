# Developer context / hand-off (2026-12-09)

This file is the starting point for anyone (human or AI model) continuing the work on this fork.
Read it first, then the plan for the area you work on (all in `docs/dev/`).

## 1. The project in one paragraph

A Fabric mod for **Minecraft 26.2** (Mojang mappings, no refmap) that generates terrain with a
diffusion model (ONNX: `coarse`, `base`, `decoder`; CPU or DirectML/CUDA) and adds, on top of the
original 26.2 port: a 162+22-biome climate classifier, a hydrological river network, geology/strata,
a regional weather simulation with Photon shader integration (clouds, rain, wind-driven waves),
body temperature, indoor temperature, farming, wind hazards, ambient sounds, JourneyMap layers.
The README lists every feature; `BIOMES.md`, `SHADERS.md`, `PATCH_NOTES.md` and `wiki/` go deeper.

## 2. Working rules the owner uses

- **Branch:** all current work is on `claude/wonderful-planck-1znimc` (GitHub repo
  `SubClocker/terrain-diffusion_Unofficial-26.2-Modernisation`). An older copy was renamed to
  `Terrain-Diffusion-Geology-&-Meteorology` on GitHub; it is behind and has nothing new.
- **Test builds:** the owner plays on Windows with Iris + Photon (patched by the mod) and Distant
  Horizons, C2ME. Build the Windows variant and zip the jar:
  ```
  java -Xmx2g -jar gradle/wrapper/gradle-wrapper.jar build -q -PuseCpu=false -x test "-Dorg.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=512m"
  ```
  Output `build/libs/terrain-diffusion-mc-2.3.0-windows+26.2.jar` -> zip into `dist/`.
  If huggingface.co rate-limits (429), add `-x generateModelAssetManifest`.
  Never run `gradle --stop` (other builds may share the daemon).
- **Shader changes:** any change under `src/client/resources/td_shaders/` must bump
  `ShaderPackInstaller.VERSION` (now **"12"**) so players' pack copies refresh. Patches into Photon
  are anchored edits with `Edit.absent(ANY_FILE, ...)` guards; files under `shaders/include/td/` are
  the mod's own and are skipped by the any-file guard.
- **World compatibility:** anything that changes generated terrain must be gated by a per-world
  version saved at creation (`world/WorldTerrain`, `WorldDecor`, `WorldStrata`, `ContinentSize`,
  ...), so old worlds keep generating seamlessly. Never change behaviour of an existing version.
- **Owner's preferences:** weather/sky must be grounded in real physics (no noise-driven fakes as
  end states); realism over convenience; plain-language explanations; send a jar only at a stable,
  verified milestone and say what is and is not in it.
- **Test world:** seed `4940325895194806924`, world scale 8 (3.75 m per block), default continents.
  Second world (river bars): seed `-693307805539375705`, Earth continents, scale 8.
  Reported spots in the main world: x=105760 z=282504 (lake-shore canal, rivers crossing rivers);
  x=435338 z=263306 and x=434480 z=264522 (100-200 block deep slot canyons, Rock Glacier/Alpine
  Scree); x=69260 z=348620 (desert surface of 1-block sand pillars and pits).
- Commit messages end with a `Co-Authored-By:` line naming who wrote the change.

## 3. Code map (package `com.github.xandergos.terraindiffusionmc`)

| Package | What lives there |
|---|---|
| `pipeline/` | Diffusion pipeline (`LocalTerrainProvider`, `WorldPipeline`), `BiomeClassifier` (biome rules, variants, realms, provinces), `RiverCarver` (cuts river channels into the heightmap per tile), `ContinentField`, `SyntheticMapFactory` (the climate/elevation "hint" fed to the model), `FastNoiseLite` |
| `hydro/` | `HydroNetwork` (coarse 7.68 km cells: discharge, width/depth laws), `RiverRouter` (river courses per cell, lakes, confluences, deltas; ~3,500 lines) |
| `world/` | Per-world settings and versions (`WorldScaleManager`, `WorldTerrain`, `ContinentSize`, `WorldRivers`, ...), `RiverWater`, `HeightConverter` |
| `worldgen/` | `TDBiome` enum (all biome ids), features (riverbed, ground decor, trees, surface pools), `Geology`, `TDSurfaceRules` |
| `weather/` | Regional weather simulation, column physics (WP2 S0/S1), wind, seasons |
| `body/`, `indoor/`, `farming/` | Body temperature, room temperature, crop climate |
| `mixin/` | Vanilla hooks (incl. `SurfaceSystemBandMixin`: floorMod fix for terracotta bands below y -192) |
| `src/client/...` | HUD, settings screens, `shader/ShaderPackInstaller` + `WeatherShaderBridge`, Iris uniforms mixin, JourneyMap layers |
| `src/client/resources/td_shaders/` | GLSL patched into Photon (clouds, waves, heave, water normals, upscaling) |
| `tools/worldgen/` | Python generator for biome datapack JSON, tags, lang (`generate.py`, `transitions.py`); also generates the per-scale `noise_settings` |

Coordinates: the pipeline uses `i` = Z (rows), `j` = X (columns). At scale 8 one native model pixel
is 30 m = 8 blocks; one hydro cell is 256 native px = 7.68 km = 2048 blocks.

## 4. Recently finished (all on the branch)

- Wind-driven JONSWAP ocean waves in patched Photon, sized to the player by default (setting
  "Waves Sized to the Player"); heave is softly capped at +0.11 / -0.4 blocks.
- 11 transitional biomes (ids 163-184 incl. variants) and irregular variant placement
  (`BiomeClassifier.variantNoise`).
- Floristic realm borders (Cape / Australasian / Holarctic) domain-warped (were straight lines).
- River braid bars and pools laid out in a frame counted in local half widths
  (`RiverCarver` `Near.an` / `Near.nl`); fixed stripes across the flow where rivers widen quickly.
- Hand no longer leaves a trail in Photon clouds; chunk-gen crash in `SurfaceSystem.getBand` fixed.

## 5. Open work, in the owner's priority order

### 5.1 Rivers v5 ("phase 2 of rivers") - partly written
- Plan: `docs/dev/RIVERS_V5_PLAN.md`; progress log with measured numbers: `docs/dev/RIVERS_V5_PROGRESS.md`.
- Goals: (1) no deep canyons: small courses re-routed on the fine ground, cut depth scaled with
  discharge, pools/ponds where a stream cannot pass a sill; (2) much denser stream network (fine
  stream layer from flow accumulation); (3) delta lobes, inland deltas, estuaries; (4) leftover bugs.
- **Status:** step 1 (canyons) is merged into the branch but **switched off**: all code is behind
  `WorldTerrain.riversV5()`. New worlds get it only with `worldgen.experimental_rivers_v5=true` in
  `config/terrain-diffusion-mc.properties` (read at startup); such worlds are saved as terrain
  version 5 and keep it. It compiles and ran once without errors in a lowland area; it is otherwise
  untested in game. The progress log lists known problems (pieces broken by ponds, straight segments
  through filled flats, tributaries running parallel to split rivers, 10 dangling ends at cell edges).
- Owner's extra to-dos: streams should start **1 block wide** at their heads and widen downstream
  (today the carver floors the half width at 1 block, so >= 2 wide, and the smallest coarse rivers
  are 3-4 blocks wide); straight-edged bar wedges remain where several channel segments meet in a
  widening/junction (second world, around x=-4060 z=460).
- Validation approach used so far: run the real pipeline headless for a window (needs the models in
  a game dir, ~2 min to load on CPU, ~5 min per 512-block window at -Xmx3g), dump heights/water/flow
  and the carver's internal fields, render top-down PNGs, compare v4 vs v5. v4 output must stay
  byte-identical.

### 5.2 Snow ice fog (regression)
After the WP2 S1 column physics, snow-covered ground gets near-permanent ice fog (~20 h/day). A
"fog sinks" fix was started but was lost; it has to be redone in `weather/` (column physics fog
diagnosis over snow: deposition onto snow, radiative fog dissipation, a sink for low-level moisture).

### 5.3 Climate zones: cold biomes only on mountains ("no Siberia, no Canada")
- Diagnosis with numbers: `docs/dev/CLIMATE_ZONES_DIAGNOSIS.md`. Summary: the total amount of
  cold land is right, but 93 % of it lies above 500 m (Earth: 41 %). Main causes: the diffusion
  model turns cold hints into high ground; the hint (`SyntheticMapFactory`, FBm at 0.05 per
  7.68 km cell, quantile-mapped, clamped to [-10, 40] C with lapse correction) has no
  continent-scale temperature structure; quantile tables come from 60S-60N only.
- Open decision D9 ("latitude worlds": a world-creation option with a large-scale cold-to-warm
  gradient) is shared with WP2; see the rotation decision file.

### 5.4 Physical atmosphere WP2 (S2 onward)
- Plan: `docs/dev/WP2_ATMOSPHERE_PLAN.md`; rotation decision: `docs/dev/WP2_ROTATION_DECISION.md`.
- Done: S0 (one model clock, time-lapse tau = 72x game time; climate sun from phi_eff) and S1
  (column physics: boundary layer, surface energy balance, fog, cloud base).
- Owner's decisions: time-lapse clock; Coriolis varies with a band latitude
  f(y) = f_m - df cos(2 pi (y - y0) / P), P = 16,384 km, 25-70 deg equivalent, always positive,
  modes FPLANE/BAND saved per world; climate sun (day length from climate latitude); CPU budget
  up to ~5 %; ocean gyres in S7b (only BAND worlds with basins >= ~600 km); coastal upwelling (S7a)
  in all worlds.
- Next: S2 synoptic core (see plan section 4), gated on D9.

### 5.5 Smaller items
- Calm-water patches on the sea (glassy slicks in light wind, photo reference from the owner):
  not started; would go into the wave shaders (`td_photon_waves.glsl`) via a low-wind patch field.
- Wave heave cap lift away from shore with a strength setting (offered, owner has not decided).
- Gallery forests via river nearness (small; `WaterContext` already exposes water nearness).
- Remaining queue: vegetation by species climate envelopes, ore generation (WIP patch below),
  ground decorations polish, wiki pages (A-Z table lacks the new biome ids), calibration review,
  Earth continent preset, world scales 9-10 (patch below).

## 6. Unmerged work saved as patches (`docs/dev/patches/`)

These lived only in local worktrees of the original dev environment; they are exported so they are
not lost. None is reviewed or known to apply cleanly to the current branch.

| Patch | What it is | Base |
|---|---|---|
| `ores-wip.patch` | Realistic ore generation, uncommitted WIP (new `worldgen/ore/`, `WorldGeology`, settings) | 9707223 (in the branch's history) |
| `scales-9-10-code.patch` | World scales 9 and 10 + scale drop-down with hover details. The two huge `noise_settings/terrain_diffusion_scale_{9,10}.json` files are left out: regenerate them with `tools/worldgen/generate.py` | merge-base with the branch |
| `wet-dry.patch` | Ground dries after rain (shader wetness threshold) | merge-base |
| `dunes-far-from-origin.patch` | Smooth dune fields far from the origin, fading out towards water (relates to the desert pillar report) | merge-base |
| `sky-light-shafts-cloud-base.patch` | Photon light shafts stop at the weather's cloud base | merge-base |
| `sun-disc-lens-wip.patch` | Sun disc / lens experiment, uncommitted | 8d86b5b |
| `exp-step0.patch`, `weather-B0-contract.patch` | Early weather/experience contract skeletons; probably superseded by the merged WP1/WP3/WP2 code | merge-base |

Apply with `git apply --3way <patch>` (or `git am` for the format-patch files) on a new branch.
