# Periglacial Ground and Peatlands

Cold ground and peat bogs draw their surface detail from published models of how these landscapes organise
themselves, rather than from noise:

- **Sorted patterned ground**: stone circles, labyrinths, stone islands and, on slopes, stone stripes. These follow
  Kessler and Werner's (2003) model of stone sorting.
- **Ice-wedge polygons**: the trough networks of flat permafrost lowlands. These follow Plug and Werner's (2001,
  2002) model of thermal-contraction cracking.
- **Raised bogs**: the peat dome follows Ingram's (1982) groundwater mound.
- **Surface patterns of bogs**: the hummock-hollow maze, pools, and strings and flarks across the slope of
  string bogs. These follow the nutrient-accumulation model of Rietkerk et al. (2004) and Eppinga et al. (2009),
  with Swanson and Grigal's (1988) damming of through-flow on slopes.

The models are expensive, so they are run offline on small periodic domains. Their results are stored as
**templates**, which worldgen samples, the same approach the Werner dunes use (see [[Dunes]]). The templates are in
`assets/terrain-diffusion-mc/patterns/cold_ground.bin.gz`. They are regrown with
`java ... worldgen.periglacial.PatternTemplates <out.bin.gz>`, which takes about 25 s on 4 cores. If the file is
missing, the mod grows them at first use.

Two config switches control the features. Both are on by default:

| Key                         | Default | What it does                                                    |
|-----------------------------|---------|-----------------------------------------------------------------|
| `worldgen.patterned_ground` | `true`  | Sorted ground and ice-wedge polygons                            |
| `worldgen.peat_bogs`        | `true`  | Raised-bog domes, the bog surface pattern and string-bog strings |

When a switch is on, the old simplex-noise pools of the biomes it covers are turned off:

- `worldgen.peat_bogs` turns them off in `peat_bog`, `string_bog` and `black_spruce_muskeg`.
- `worldgen.patterned_ground` turns off the polygon ponds of `wet_sedge_tundra`.

The old jittered-square ice wedges of the permafrost soil profile now follow the same polygon network as the
surface troughs.

Related pages: [[Biome Catalogue]] · [[Farming and Soil]] · [[Ground Decorations]] · [[Terrain and Scales]]

---

## Where it happens

Code: `worldgen/periglacial/PatternedGround.java`, `worldgen/wetland/PeatBog.java`, and the feature
`worldgen/periglacial/ColdGroundFeature.java`.

The feature runs per chunk at the local-modifications step. It reads only the chunk's own blocks. Neighbouring
ground comes from the tile heightmap, the biome and the climate grid, which are pure functions of seed and
position, so the patterns are seamless across chunk and tile borders.

**Sorted ground** forms in open, stony, cold biomes. The table gives each biome's affinity (0 to 1):

| Affinity | Biomes |
|----------|--------|
| 1        | polygon ground, alpine fellfield, polar desert |
| 0.9      | high-arctic tundra |
| 0.7      | nunataks |
| 0.5      | afroalpine moorland (needle-ice sorting) |
| 0.45     | alpine tundra |
| 0.4      | kobresia meadow, alpine steppe, puna desert, shrub tundra |
| 0.3      | dry valleys |
| 0.2      | tussock and wet sedge tundra |

Above 0.45 the fine ground between the stones is bare; up to there the turf stays closed and only the stones show.
Alpine tundra is on the turf side: plants cover 15-50 % of a fellfield, and
[above 50 % it is another plant community](https://research.fs.usda.gov/sites/default/files/feis/bps/11430_9_19_21_28.pdf).
On four real alpine sites grass and moss cover 62 % of the ground in the alpine tundra and 1 % in the fellfield (without the plants that grow on it).

Sorting also needs freeze-thaw and moisture:

- The climate factor peaks for mean annual temperatures around −2 to −8 °C. It fades out towards +3 °C and in very
  dry, very cold polar deserts.
- Sorting fades out on slopes steeper than about 20–35 % (about 11–19°), where solifluction lobes and scree take
  over.

**Ice-wedge polygons** form on flat permafrost lowlands, with these affinities:

| Affinity | Biomes |
|----------|--------|
| 1        | polygon ground, wet sedge tundra, dry valleys (sand wedges) |
| 0.9      | high-arctic tundra |
| 0.8      | tussock tundra, polar desert |
| 0.5      | shrub tundra |
| 0.3      | palsa mire, forest-tundra |
| 0.2      | alpine tundra, alpine fellfield |

Active ice wedges need cold permafrost. The climate factor is `1 − smoothstep(T, −6, −3)`: it reaches zero at a
mean annual air temperature of −3 °C and is full below −6 °C (Péwé 1966; Romanovsky et al. 2002, threshold about
−4 °C). Polygons also need gradients below 3–6 %.

Where both forms could occur, the stronger one wins.

**Raised bogs** form on the flat (gradient below 2 %) parts of `peat_bog` and `black_spruce_muskeg`.
**String bogs** form in `string_bog` on gradients below 5 %. Open water never counts as bog.

Where the mires themselves lie is decided with the biomes: the water table must stand at the surface and the climate
must build peat, and each kind of mire has its own part of that climate (palsas on permafrost, string bogs in the
continental boreal zone, raised bogs in milder and more oceanic climates, fens where ground water feeds them). See
[[Biome Selection]], step 4.

**Climate.** Mean annual temperature and precipitation come from the flora climate grid, lapse-corrected to the
column's real elevation. Wetness is a local topographic position index: the height relative to a ring about 60 m
out, finer than the 30 m water table the biomes are placed by.

---

## Sorted patterned ground (Kessler and Werner 2003)

`worldgen/periglacial/SortedGroundModel.java`.

Stones are particles in the plane; the length unit is one stone diameter. They sit on a continuum of fine soil. At
each step one random stone moves, driven by the paper's two feedbacks:

1. **Lateral sorting.** Freezing fronts tilt at stone-soil borders and push stones towards the stone-rich side. The
   stone moves up the local stone-concentration gradient, by a distance proportional to that gradient (radius 3).
2. **Stone-domain squeezing.** Heaving soil domains squeeze the stone domains between them. The stone moves along
   the long axis of the local stone domain, away from the domain's centre. That axis is the major axis of the
   stones' second-moment tensor within radius 5. The distance is proportional to the local soil fraction and to
   the domain's anisotropy.

Stones cannot pack beyond one per unit area. Where a domain is full (concentration above 1 within radius 2), the
stone avalanches outward instead.

On a hillslope every stone also creeps downslope by frost creep, faster where the ground is soil-rich. The
squeezing axis leans towards the fall line. This differential motion draws the domains out into stripes, which is
how Kessler and Werner obtained stripes above a few degrees of slope.

The pattern selected follows the paper's phase diagram, in stone concentration φ and confinement (squeezing):

| Template           | φ    | Squeezing | Slope | Emergent wavelength (stone diameters) |
|--------------------|------|-----------|-------|---------------------------------------|
| `SORTED_ISLANDS`   | 0.30 | 0.6       | 0°    | 5.4                                   |
| `SORTED_LABYRINTH` | 0.55 | 1.5       | 0°    | 21.6                                  |
| `SORTED_CIRCLES`   | 0.70 | 3.0       | 0°    | 22.9                                  |
| `SORTED_STRIPES`   | 0.55 | 1.5       | 7°    | 17.5 (across the stripes)             |

The domains are 128 × 128 stone diameters and periodic, run for 500 sweeps. The wavelength is the peak of the
radially averaged power spectrum. The stored field is the stone concentration, smoothed over about one stone
diameter.

**Closeness to the paper.** The supplementary rule set of Kessler and Werner (2003) was not available when this was
written. The two feedbacks, the packing limit and the slope creep are rebuilt from the paper's main text. The
neighbourhood radii and rate constants were tuned until the paper's four regimes (circles, labyrinths, islands,
stripes) appeared in the right order of φ and slope. The patterns are qualitatively right; the regime boundaries
in φ are not calibrated against the paper's phase diagram.

**Real scale.** The worldgen draws each template at a real wavelength: sorted circles about 3 m centre to centre,
labyrinths 2.5 m, islands 2 m and stripes 2 m. Typical sorted circles are 1–3 m across (Washburn 1956), for example
2–3 m at Kvadehuken, Svalbard (Kessler et al. 2001). Stripes are 0.5–2 m apart.

Patterns smaller than **3 blocks** cannot be drawn with blocks, so they are drawn at 3 blocks. At the default
3.75 m per block, a 3 m circle would be 0.8 blocks. It is drawn about 4 times too large, as a mosaic of stone
borders and fine centres one or two blocks wide. At 1 m per block, circles are drawn at their real size.

**Choosing a template in the world.** Every 16 blocks there is an anchor. It reads the slope and fall line from the
tile heights 12 blocks either side. The stone supply comes from the geological province, a 350 m value noise and
the slope.

- On gradients above 5 % (about 3°), the stripes template is used, rotated so that the stripes run down the fall
  line. The direction is quantised to 8 directions and taken from the nearest anchor.
- On flatter ground, the supply chooses: below 0.4 stone islands, below 0.55 labyrinths, otherwise circles.
- Templates switch rather than blend, because averaging two self-organised patterns gives neither.
- The sorted templates repeat every 20–70 blocks. To hide this, the ground is split into patches around jittered
  points 40 blocks apart, and each patch samples the template at its own offset (and, on flat ground, one of the
  eight symmetries of the square). Patch borders are seams, like those between pattern types; the busy mosaic
  hides them.

**Blocks.**

- Stone borders: gravel, cobblestone, stone, andesite.
- Fine centres: coarse dirt or dirt. Bare fine centres are only drawn inside connected stone borders, where the
  stone supply is high. Around stone islands the vegetated matrix is kept.

---

## Ice-wedge polygons (Plug and Werner 2001, 2002)

`worldgen/periglacial/IceWedgeModel.java`.

Each winter, frozen ground is put under a uniform horizontal tension σ. The winter's severity varies by 6 % from
year to year.

- **Cracking.** Cracks open one at a time, each where the tension most exceeds the local strength S. A crack runs
  both ways, perpendicular to the largest principal tension.
- **Stress relief.** An open crack relieves the tension near it, as an exponential decay over the relief length
  (4 cells, about the crack depth). It relieves the component across the crack fully and the component along the
  crack by κ = 0.6.
- **Junctions.** A crack that approaches an open crack turns to meet it at right angles and stops there, which gives
  the T junctions of young networks.
- **Spacing.** New cracks start at least 2.5 cells from open ones, which sets the polygon size.
- **Tips.** A tip stops when the tension at it falls below 0.55 S.
- **Wedges.** Between winters, the cracks fill with ice and become wedges. A wedge's strength falls by 0.4 per unit
  of maturity; maturity decays by 0.9 per winter and gains 0.3 when the wedge cracks. Next winter's cracks start on
  the old wedges, and their tips are drawn into old wedges alongside them.

Over 16 winters the network is re-cracked along mostly the same lines. Deviations at junctions turn some T
junctions into Y junctions, the evolution Plug and Werner (2002) describe.

The template stores the distance to the nearest **developed wedge**: a cell whose cracking frequency is above 0.7 of
the most active wedge. Young cracks that opened in only a few winters have no trough. A distance field, unlike the
one-cell crack lines, can be drawn at any sampling density without aliasing.

**Closeness to the papers.** The stress field is not solved from elasticity. The relief is the papers' closed-form
exponential decay, applied from the nearest crack only. The lattice is square, with continuous tip positions.

**Real scale.** The mean polygon diameter is 20 m, the area-equivalent diameter of the enclosed polygons. Typical
tundra ice-wedge polygons are 10–30 m across (Lachenbruch 1962; Mackay 2000). The template (256 × 256 cells, larger than the others so that its period is long) has an emergent mean
diameter of 10.0 cells.

The mean polygon is drawn at least **6 blocks** across, so a one-block trough leaves a readable centre. At 3.75 m
per block, 20 m is 5.3 blocks, so polygons are drawn at 22.5 m, within the observed 10–30 m. The template repeats
every 256 / 10 × 6 ≈ 150 blocks (about 580 m). The scale is the same everywhere. A scale that varied with position would multiply the world
coordinates and scramble the network. The template's own spread of polygon sizes, about 0.5 to 2 times the mean,
gives the variety.

**Blocks.**

- **Troughs** are about one block wide, the columns within 0.45 block of a wedge:
  - gravel on barren ground;
  - otherwise mud, or muddy mangrove roots (the peat over the wedge).
  - At 1.2 m per block or finer, troughs are sunk one block.
- **Rims**: podzol, drawn only at scales finer than 2 m per block (they are sub-block at coarser scales).
- **Low-centred ponds**: on the wettest, best-developed polygons (wetness above 0.6), the centre more than 1.85
  blocks from the wedge is water. A pond is only placed where the water is held inside the chunk.

The permafrost soil profile (`SoilColumn`) puts its wedge ice under the same network, through
`PatternedGround.onIceWedge`.

---

## Raised bogs: Ingram's groundwater mound (1982)

`worldgen/wetland/PeatBog.java`.

A raised bog is the water table of its own peat:

- Rain recharges the catotelm at a rate U.
- The water seeps out to the bounding drains (laggs and streams) through peat of hydraulic conductivity K.
- The peat surface follows the resulting mound.

Under the Dupuit–Forchheimer assumptions, the mound between drains 2L apart is the hemi-ellipse

```
h(x)² = (U/K)(L² − x²),   h = H √(1 − (x/L)²),   H = L √(U/K)
```

Here the bog is mapped on a 30 m lattice:

- The bog is the flat, undrained part of a raised-bog biome. Rivers, lakes, slopes and other biomes are its drains.
- d is the distance from a node to the nearest drain.
- L is the half-width: the largest d within reach.
- The height above the margin is `h = √((U/K)(2 L d − d²))`. This is Ingram's ellipse in the coordinate x = L − d.
  It is exact for a strip bog; for a round bog the exact solution is lower by up to 1/√2.

The parameters are:

| Symbol | Value | Source |
|--------|-------|--------|
| U | 2 % of the climatic water surplus P − 20 (T + 7) mm/yr (the Köppen dryness threshold) | Most of the surplus leaves through the acrotelm; Ingram's recharge is that of the catotelm |
| K | 47 m/yr (1.5 × 10⁻⁶ m/s) | A typical catotelm conductivity |
| L | at most 600 m | Larger mires are complexes of domes divided by streams |

A 1 km wide bog with a 400 mm surplus then rises about 6 m. Real raised bogs rise 3–8 m over 0.5–2 km.

The dome is built as mud on top of the terrain. Heights between lattice nodes are bilinear. Regions of 32 × 32 nodes
are cached, with a halo of 2 L_max, so the half-width is the same from both sides of a region border.

**Measured** on a synthetic round basin (650 m radius, flat inside 520 m, crossed by a river, T = 4 °C,
P = 800 mm): L = 406 m and crest height H = 6.3 m. Ingram's formula gives 406 × √(U/K) = 6.4 m with U = 0.0116 m/yr.
The profile follows the ellipse; for example, 2.3 m at 27 m from the margin, as predicted.

---

## Bog surface patterns: nutrients, transpiration and damming

`worldgen/wetland/MirePatternModel.java`.

The core model is the nutrient-accumulation model of Rietkerk et al. (2004) and Eppinga et al. (2009):

- Vascular plants on hummocks (biomass B) transpire more than the bryophytes of the hollows.
- This lowers the hydraulic head h under them, so groundwater, and the nutrients N it carries, flows towards them.
- The nutrients feed the vascular plants: a positive feedback at short range.
- The drawdown is screened by leakage to the regional water table: the inhibitor at longer range.

```
k ∇²h − c h = e (B − mean B)                        head under transpiring plants (screened Poisson, FFT)
q = −k ∇h                                            groundwater flux
∂N/∂t = N_in − r_N N − u B N/(N+h_N) − ∇·(q N) + D_N ∇²N
∂B/∂t = g u B N/(N+h_N) (1 − B/K_B) W − m B + D_B ∇²B
```

On flat ground this gives the reticulate maze of hummock ridges around hollows that Eppinga et al. found on flat
bogs.

On a slope S, the mire's through-flow is added in the way of Swanson and Grigal (1988). String peat conducts water
less well than flark peat, so the downslope flow ponds behind every string:

```
∇·(k_s(B) ∇φ) − c_d φ = S ∂k_s/∂y,    k_s = 1 − (1 − k_r) B / B_max
W = exp(−max(φ, 0) / w₀)
```

Waterlogging W stops vascular growth where the water is dammed. Strings that lie across the flow dam the most and
win, so the maze straightens into strings perpendicular to the slope. Their spacing is the one the nutrient feedback
selects. This is the Swanson–Grigal mechanism for string orientation.

The parameters are dimensionless:

| E | K | c | D_N | D_B | N_in | r_N | u | h_N | g | K_B | m | k_r | c_d | w₀ | B_max | dt |
|---|---|---|-----|-----|------|-----|---|-----|---|-----|---|-----|-----|----|-------|----|
| 6 | 1 | 0.02 | 0.5 | 0.02 | 0.25 | 0.03 | 1 | 0.5 | 1 | 3 | 0.15 | 0.2 | 0.05 | 0.3 | 2.5 | 0.03 |

**Closeness to the papers.** The equations are the papers' structure. The papers' dimensional parameter values
were not available, so these values were chosen by a linear stability analysis of the flat model, to put the
pattern-forming instability at a wavelength of about 12 cells. Nutrient advection uses a MUSCL scheme: plain
upwinding smeared the pattern along the flow. The damming equation is solved by successive over-relaxation (SOR).

| Template       | Slope S | Steps | Emergent wavelength (cells) | Drawn at                        |
|----------------|---------|-------|-----------------------------|---------------------------------|
| `MIRE_MAZE`    | 0       | 3000  | 15.4                        | 15 m (hummock-hollow spacing)   |
| `MIRE_STRINGS` | 1.5     | 3000  | 15.8                        | 25 m (string to string)         |

String spacings in aapa mires are of the order of 10–30 m. Both mire templates are stored rank-normalised, so a
threshold on the template is a cover fraction.

**Surface of a raised bog.**

- On the crown, the strings follow the contours of the dome: the template's across-slope axis is the distance d to
  the margin. This gives the concentric pool systems of raised-bog crowns.
- The rand, the outer 15 % of a dome wider than 90 m, is drier. It carries podzol and the most trees.
- On the crown, cover thresholds give, from the wettest to the driest part of the pattern:
  - pools (water over mud, only on the inner 65 %);
  - hollows (mud);
  - lawns (moss block);
  - hummocks (podzol).

**Surface of a string bog.** The strings lie across the ground's fall line, with water-filled flarks between them.
Pools are only placed more than 20 m inside the mire. On level parts the strings become the maze.

**Trees.** Sparse stunted spruce (persistent leaves) grow on the drier crowns:

| Place                  | Chance per column |
|------------------------|-------------------|
| Rand                   | 3 %               |
| String-bog hummocks    | 1 %               |
| Raised-bog hummocks    | 0.4 %             |

---

## Cost

Measured on the synthetic scenes at 3.75 m per block, through the real code. Times are per chunk, for planning the
codes, without block writes.

| Part                                                  | Cost per chunk                 |
|-------------------------------------------------------|--------------------------------|
| Patterned ground, warm caches                         | about 40 µs                    |
| Bogs, warm region cache                               | about 26 µs                    |
| Bogs, including the region builds (cold scene average) | about 0.24 ms                 |
| Template load (once per game, about 75 kB gzip)       | about 0.1 s, once              |

Chunks with no cold or bog biome exit after a biome check.

---

## Limitations

- Sorted circles, labyrinths and stripes are exaggerated by about 4 times at 3.75 m per block (the 3-block minimum).
- The stripe direction is quantised to 8 directions, from the nearest 16-block anchor.
- Raised-bog margins are interpolated from a 30 m lattice and can look slightly stepped.
- The bog halo reads tile heights up to 2 L_max (about 320 blocks at 3.75 m per block) from the chunk.
- Wetness is a local topographic position index, not the water table of the biomes.
- Ice-wedge troughs are sunk only at 1.2 m per block or finer; at coarser scales they are a material change.
- The ice-wedge network repeats every ~150 blocks at 3.75 m per block; it cannot be patched like the sorted
  ground, because a seam would break its lines.
- The `polygon_ground` biome's surface rule (in the noise settings, outside this feature's scope) still places
  noise-driven cobblestone, gravel and snow patches; the patterned ground is drawn over them where it applies.

---

## References

- Eppinga, M. B., de Ruiter, P. C., Wassen, M. J., and Rietkerk, M. (2009). Nutrients and hydrology indicate the
  driving mechanisms of peatland surface patterning. *American Naturalist* 173, 803–818.
- Ingram, H. A. P. (1982). Size and shape in raised mire ecosystems: a geophysical model. *Nature* 297, 300–303.
- Kessler, M. A., Murray, A. B., Werner, B. T., and Hallet, B. (2001). A model for sorted circles as
  self-organized patterns. *Journal of Geophysical Research* 106(B7), 13287–13306.
- Kessler, M. A., and Werner, B. T. (2003). Self-organization of sorted patterned ground. *Science* 299, 380–383.
- Lachenbruch, A. H. (1962). Mechanics of thermal contraction cracks and ice-wedge polygons in permafrost. *GSA
  Special Paper* 70.
- Mackay, J. R. (2000). Thermally induced movements in ice-wedge polygons, western Arctic coast. *Géographie
  physique et Quaternaire* 54, 41–68.
- Péwé, T. L. (1966). Ice-wedges in Alaska: classification, distribution, and climatic significance. *Proc. 1st
  International Permafrost Conference*, 76–81.
- Plug, L. J., and Werner, B. T. (2001). Fracture networks in frozen ground. *Journal of Geophysical Research*
  106(B5), 8599–8613.
- Plug, L. J., and Werner, B. T. (2002). Nonlinear dynamics of ice-wedge networks and resulting sensitivity to
  severe cooling events. *Nature* 417, 929–933.
- Rietkerk, M., Dekker, S. C., Wassen, M. J., Verkroost, A. W. M., and Bierkens, M. F. P. (2004). A putative
  mechanism for bog patterning. *American Naturalist* 163, 699–708.
- Romanovsky, V. E., Burgess, M., Smith, S., Yoshikawa, K., and Brown, J. (2002). Permafrost temperature records:
  indicators of climate change. *Eos* 83, 589–594.
- Swanson, D. K., and Grigal, D. F. (1988). A simulation model of mire patterning. *Oikos* 53, 309–314.
- Washburn, A. L. (1956). Classification of patterned ground and review of suggested origins. *GSA Bulletin* 67,
  823–866.
