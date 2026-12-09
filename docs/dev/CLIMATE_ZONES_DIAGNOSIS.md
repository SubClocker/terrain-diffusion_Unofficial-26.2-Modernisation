# Why cold biomes only appear on mountains (no Siberia, no Canada): diagnosis

Test world: seed 4940325895194806924, continent size DEFAULT. Code at main HEAD 31659f4. No pipeline file has changed since the class copy that was used.
Nothing in the repo was edited. Worktree `.claude/worktrees/climate-zones` (branch `climate-zones`) was created at HEAD for the implementation step.

## Data and tools (all in /tmp/claude-0/s/671075337486/scratchpad/climzones)
- `src/.../pipeline/ClimDump.java` (compiled to `out/`, classpath from wp2/rotation) has two modes:
  - `hint` mode: per-cell hint values (elev, t0 = quantile-mapped temperature before lapse, T after lapse+clamp, Tc after the 1.25 stretch, tStd, P, Pcv), plus the real `BiomeClassifier.baseBiome` run on the hint climate. Output `hint_default.bin`: 2048² cells at stride 2 (15.4 km), a 31,457 km square.
  - `coarse` mode: the same hint fields plus the coarse ONNX model output per 7.68 km cell, with biomes classified from the model climate. Output `coarse_default.bin`: 1152² cells, an 8,847 km square around the origin. The run took 1118 s under the heavy lock at -Xmx3g.
- Analysis scripts: `py/ana_hint.py`, `py/ana_hint2.py`, `py/ana_coarse.py` (output `ana_coarse.txt`), and `py/earth.py`.
- Earth reference data:
  - Köppen-Geiger 1/36° map (bundled in PyPI `kgcpy`), plus ETOPO 20' elevation (matplotlib/basemap example data).
  - Area-weighted, Antarctica excluded.
  - "Cold" = Köppen Dfc/Dfd/Dsc/Dsd/Dwc/Dwd (subarctic/boreal) + ET (tundra), i.e. the biomes the user means. No MAT raster was reachable through the proxy, so the Earth MAT figures below are estimates (marked ~).
- Caveat: model biomes are classified per coarse cell with no landform input (tpi = relief = 0). This inflates PEAT_BOG/FEN at altitude, but it does not affect the cold vs warm split.

## Headline numbers

| | Earth (Köppen, excl. Antarctica) | Hint (synthetic map) | Coarse model output (what the game uses) |
|---|---|---|---|
| Cold-biome share of land, all elevations | 20.2 % (+1.1 % ice) | 20.7 % | 18.4 % |
| Cold share of land at 0-200 m | **21.3 %** | 12.3 % | **2.5 %** |
| Cold share of land at 200-500 m | 18.6 % | 15.6 % | 3.4 % |
| Cold share of land at 1500-2000 m | 14.6 % | 37.5 % | 42.3 % |
| Cold share of land at > 3000 m | 68 % | 72 % | 86 % |
| Of all cold land: below 500 m | **59 %** | 40 % | **7 %** |
| Of all cold land: above 1500 m | **15 %** | 26 % | **70 %** |
| Land with MAT < 0 °C | ~20 % | 13.6 % | 17.3 % |
| Of MAT<0 land: below 500 m | ~55-60 % | 32 % | **5.9 %** (median elevation 2081 m) |
| Largest contiguous cold region | **13.5 M km²** (Eurasian taiga/tundra), then 7.4 (N. America), 2.4 | 0.05 M km² | 0.03 M km² |
| Area-weighted median cold patch | > 1 M km² (92 % of cold area is in patches > 1 M km²) | 7,550 km² (~90 km across) | 7,137 km²; boreal+arctic only: 944 km² |
| Max distance from sea on land | ~2,500 km (central Asia) | 98 km | 117 km (p99 63 km) |

The total amount of cold is about right. Its placement is wrong: on Earth, 3/5 of cold land lies below 500 m. In the game, 93 % of cold land lies above 500 m and 70 % above 1500 m. The user's observation is exactly correct.

Model biome mix below 500 m: THORN_SAVANNA 12.7 %, HOT_DESERT 11.2 %, open/wooded savanna 13 %, rainforest/monsoon/subtropical 16 %; boreal 2.3 %, arctic 0.1 %.
Above 1500 m: SUBALPINE_FOREST 27 %, ALPINE_TUNDRA 23 %.

## Causes, in order of weight

### 1. The diffusion model turns cold hints into mountains (the main "always up in the mountains" cause)
At the same hint elevation, the coarse model's elevation rises steadily as the hint temperature falls. Hint land at 0-500 m (mean hint elevation 209-230 m in every row):

| hint t0 (°C) | model elev p50 | share > 1000 m | model MAT<0 |
|---|---|---|---|
| 25..40 | 55 m | 0.00 | 0.00 |
| 20..25 | 107 m | 0.02 | 0.00 |
| 15..20 | 252 m | 0.07 | 0.00 |
| 10..15 | 467 m | 0.18 | 0.00 |
| 5..10 | 699 m | 0.33 | 0.03 |
| 0..5 | 912 m | 0.45 | 0.36 |
| -10..0 | **1068 m** | **0.54** | 0.88 |

- Cold hints (Tc<0) at hint elevation 0-500 m (median 235 m) come out at a model median of **1004 m**. At hint elevation 500-1000 m they come out at 1792 m.
- Mean model land elevation is 1801 m where the hint is cold, 985 m where it is 0-15 °C, and 396 m where it is >15 °C. The hint elevations for the same classes are 1066 / 738 / 464 m.
- The model treats the temperature channel as an elevation predictor. In its training climate (60S-60N, see cause 3), a cold place at low latitude is almost always a high place.
- The model then cools the raised ground with its own lapse rate. Fit: model T = 3.95 + 0.705·t0 − 4.78 K/km·elev_model.
- The model's temperature still tracks the hint well (r = 0.970; slope 0.78 on Tc, residual SD 2.6 K). It warms cold hints at altitude by +1.9 to +2.9 K and cools warm lowlands by 0.6-0.8 K.
- Only 1.3 % of model land is below 0 °C once reduced to sea level (+6.5 K/km), against 6.2 % in the hint t0. Most of the hinted cold has been converted into altitude.
- The elevation SNR is 0.5 (the same as the climate channels), so the elevation hint does not hold the land down against this coupling.

### 2. The hint has no continent-scale temperature structure (the main "no Siberia/Canada" cause)
- Temperature is 2-octave FBm at 0.05 cycles/cell, so the base wavelength is 154 km. Autocorrelation: e-folding 61 km, first zero 123 km. Less than 1 % of the variance lies above 1000 km (wp2 survey).
- Even in the hint, the largest contiguous MAT<0 region is 0.03 M km². Lowland MAT<0 patches have an area-weighted median of 1,650 km² (about 40 km across).
- On Earth the cold belt is one planetary band: 95 % of land at 60-70°N is cold, with a median elevation of 240-294 m.
- A 150 km mosaic cannot make a 5,000 km taiga. The cold patches it does make are then raised into mountains by cause 1.
- Climate size options (CONTINENTAL 0.7, SUPERCONTINENT 0.5, EARTH 0.35 climate frequency) stretch the same mosaic 1.4-2.9×. That still gives ≤ 450 km scales, not a latitude gradient.

### 3. The quantile tables come from 60S-60N only and are not area-weighted (cold tail underrepresented)
- Upstream `synthetic_map.py::_compute_map_stats` crops `h//6` rows at each pole (keeping 60S-60N) before building the WorldClim tables. The shipped `pipeline_data.json` matches this.
- The table is also built from raw equal-angle pixel counts and holds land-only, sea-level-reduced temperature: `temp - lapse*elev`.
- Resulting t0 table: p1 −3.7, p5 −0.2, p10 2.9, p50 21.9, p90 28.8 °C. Only **5.3 % of cells have t0 < 0**, 0.34 % < −5, and the minimum is −7.5 °C.
- On Earth, sea-level-reduced MAT < 0 covers ~15-20 % of non-Antarctic land, and lowland Siberia/Canada/Alaska run −5 to −20 °C.
- Measured effect of the crop on Earth (Köppen):
  - Cold share of land: 20.2 % → 9.8 %.
  - Cold share at 0-200 m: 21.3 % → **4.2 %**.
  - Cold land below 500 m: 59 % → 34 %.
  - 24 % of the cropped cold area lies above 3000 m.
- So the hint at sea level (MAT<0 on 6.0 % of 0-200 m land) reproduces a Siberia-less Earth. Of the 60S-60N cold that remains, Tibet, the Andes and the Rockies dominate.
- This crop is probably also why the model learned "cold = high" (cause 1). Its training tiles likely share the same latitude window; this was not verified.

### 4. Lapse-rate correction: consistent, but it is the only systematic route to cold
- It does not double-count: the table is sea-level-reduced, and `SyntheticMapFactory` re-applies the same precipitation-dependent lapse (−4 to −9.8 K/km) on the synthetic elevation. This matches upstream.
- t0 is uncorrelated with elevation (r = −0.04), and t0 is cold on only 5 % of the map. So **55 % of hint MAT<0 land is cold only because of its elevation** (t0 ≥ 0 there).
- Hint MAT<0 share by elevation band:

  | band (m) | 0-200 | 200-500 | 500-1000 | 1000-1500 | 1500-2000 | 2000-3000 | > 3000 |
  |---|---|---|---|---|---|---|---|
  | MAT<0 share | 6 % | 9 % | 14 % | 22 % | 29 % | 39 % | 54 % |

### 5. The [−10, 40] clamp: a minor factor here
- It acts on only 2.0 % of hint land, all of it lapse-cooled: 0.2 % at 500-1000 m, 6 % at 1500-2000 m, 32 % above 3000 m.
- At sea level the table minimum (−7.5) never reaches it. It does not cause the missing cold lowlands.
- It would cap a corrected cold tail: real lowland Siberia/Arctic Canada is −10 to −20 °C. After the 1.25 stretch the clamp floor becomes −17.5 °C in the conditioning.
- Side effect noted in the wp2 survey: high peaks look anomalously warm in t0.
- The 1.25 stretch below 20 °C (upstream's "empirical tweak") makes cold hints colder and slightly helps. Unlike upstream, the mod applies it after the tStd correction, not before.

### 6. Seasonality / continentality (temp_std): the magnitudes are plausible, but there is no continentality
- Model tStd p50 by MAT:

  | MAT (°C) | < −5 | −5..0 | 0..5 | 10..20 | 20..40 |
  |---|---|---|---|---|---|
  | tStd p50 (°C) | 13.4 | 11.6 | 10.2 | 7.1 | 5.7 |

  Earth comparison (bio4/100): Moscow ~10, Winnipeg ~14.5, Yakutsk ~19.
- The extreme continental tail (tStd > 16, Köppen Dfd/Dwd, the Yakutian/Siberian interior) is reached only by p90 of the MAT < −5 class. That class sits mostly on mountains.
- The hint's tStd is an independent noise field plus a linear baseline in temperature (−34.8·T + 1189).
- Correlation of the tStd residual with distance from the sea is **−0.09**. The raw correlation of 0.31 comes only through the elevation → cold → baseline link.
- No land cell in DEFAULT is more than 117 km from the sea (94 % are within 50 km). A Siberia/Canada interior 1,000-2,500 km from the ocean does not exist, so continentality has nothing to act on even in principle.
- The model copies the hint tStd (r = 0.964). This needs to be driven by distance from the windward coast and by large land masses: the EARTH preset or larger continents.

### 7. The biome classifier is not the bottleneck
- Boreal and tundra need only cold and seasonality: t < 3-4 °C, tMax < 10-12.5 °C, plus the tStd and moisture branches. No branch requires lowland conditions.
- Alpine branches need `montane()` (elev > 1400 m, or > 800 m with relief > 160) or tStd < 4 °C.
- On the hint climate, the classifier puts 12 % of 0-200 m land in cold biomes. On the model climate it puts 2.5 %. The loss happens upstream of the classifier.
- Small issues:
  - `treeless()` sends tStd < 4 °C cold lowlands to ALPINE_* instead of maritime tundra (rare).
  - ASPEN_PARKLAND and HEMIBOREAL appear on 0.4 % and 2.2 % of 0-200 m land.
- Once cold lowlands exist, the classifier will name them correctly: BOREAL_FOREST, LICHEN_WOODLAND, FOREST_TUNDRA, SHRUB/HIGH_ARCTIC_TUNDRA.

## Implications for the fix (input to the implementation step)
1. Add a planetary-scale cold-warm structure to the hint temperature, so that the low-frequency field rather than the 150 km noise decides where it is cold. Candidates:
   - a smooth latitude band, as in wp2 `proposal_smooth-latitude.md` (L = 16,384 km, 25-70° equivalent);
   - or very-low-frequency noise.

   This also gives WP2's synoptic core its baroclinic gradient.
2. Rebuild the t0 quantile table to include high latitudes, area-weighted (cos φ). Earth needs t0 down to about −20 °C over ~15-20 % of land. Equivalently, remap the existing table's cold tail. Lower or remove the −10 floor for cold lowlands.
3. Decouple cold from altitude in the model. Options:
   - raise the elevation conditioning SNR where the hint is cold and low;
   - feed the model a warmer (or partly warm-shifted) temperature hint in cold lowlands and impose the true cold afterwards in the climate the game uses (classifier, weather), with sea-level reduction against the model's actual elevation;
   - or blend the hint T back into the model T at low elevation.

   Measure each option with the ClimDump coarse mode: target cold-land share below 500 m > 50 %, and model elevation under cold hints ≈ hint elevation.
4. Make tStd grow with distance from the (windward) coast and with land-mass size. This only matters with continents larger than DEFAULT's 100 km land maze, so it ties into the EARTH preset or larger-continent work.
5. The classifier needs no structural change. Optionally route low-tStd cold lowlands to maritime tundra instead of alpine.
