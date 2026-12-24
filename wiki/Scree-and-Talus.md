# Scree and Talus

Loose rock lies where it fell. In a new world, scree, talus blocks and boulders are put where rockfall from the cliffs
above actually lands, sorted by size down the slope the way real talus is, instead of on every slope in a band of
steepness. Steep ground with no cliff above keeps its soil, with rock outcrops in it.

Related pages: [[Hills and Cliffs]] · [[Geology]] · [[Terrain and Scales]] · [[Ground Decorations]]

Setting: `worldgen.talus` in `config/terrain-diffusion-mc.properties` (default `true`). `false` brings back the older
rule (gravel on every slope of roughly 35-43 degrees, see [[Terrain and Scales]]). A world keeps the setting it was
created with; a change in the config counts for new worlds only. Scale 1 (30 m blocks) always uses the older rule.

This page describes the scree of **new worlds**. Worlds made up to preview 38 keep the thinner scree they have (a wedge of up to 8 m, spread more evenly
along the foot of a cliff), also in land they generate later, so that new land meets the old (`feature_versions`, key `shapes`).

---

## The model

Everything is computed once per heightmap tile, on the smooth ground (the terrain model's 30 m elevation, upsampled
bicubically to cells of 7.5 m at scales 4 and up; 30 / k m with k the largest divisor of the scale up to 4) over a
window reaching 900 m past the tile. In worlds with [[Hills and Cliffs]] the valleys and hills of that model, what the
rivers have cut, and the cliffs and benches of the rock beds are laid on it first, so a ledge sheds stones and a bench
catches them. All of this is a pure function of position, so two neighbouring tiles see the same cliffs and agree along
their border.

### 1. Sources: steep bare rock

A cell is a **rockfall source** when its slope is at least 45 degrees (rise over run 1.0) and it is above the sea. This
is the slope-angle criterion for source areas of Loye, Jaboyedoff and Pedrazzini (2009), who pick out the cliffs as
the steepest population of a DEM's slope angles. Biomes lay bare rock from 33-48 degrees on the finished ground
(see [[Terrain and Scales]]), so every source is bare rock in game.

### 2. Runout: energy lines along the fall lines

A block that leaves a cliff falls down the steepest descent. From each cell it passes on to its lower neighbours
whose drop is at least 65 % of the steepest drop (the fan of a talus cone), always from the highest cell down, so every
cell is final before it passes its lines on.

The reach is set by **energy lines** (Heim's *Fahrböschung*): a block is still moving wherever its energy line is above
the ground, and the line falls by `μ · distance` as it travels. Two kinds of line bound it:

- **The cone** of CONEFALL (Jaboyedoff and Labiouse 2011): a line from every source cell at 32 degrees, the low end of
  the Fahrböschung and shadow angles measured for the furthest blocks of real rockfalls (Evans and Hungr 1993:
  shadow angles from the talus apex of 27.5 degrees and more; Fahrböschung from the source of about 32 degrees and
  more). No boulder goes past it.
- **Fall sorting** after Kirkby and Statham (1975) and Statham (1976). A stone falling a height `h` onto the scree keeps
  a fraction `k` of its fall energy at the first impact, then rolls and slides against a friction `μ` that is lower
  the bigger the stone is compared with the scree (big blocks ride over the small stones, small ones drop into the
  gaps). It travels `s = k h / (μ cos β − sin β)` on a slope `β`: in proportion to the fall height, and further the
  bigger it is. Written as an energy line this is a line starting `k h` above the impact that falls at `μ`. There is
  one per size class:

| Class | `k` (energy kept at impact) | `μ` (friction) | as an angle |
|---|---|---|---|
| Fine scree | 0.08 | 0.95 | 43.5° |
| Cobble scree | 0.12 | 0.85 | 40.4° |
| Blocks | 0.22 | 0.77 | 37.6° |
| Boulders | 0.45 | 0.62 | 31.8° |

On a cliff face the falling block keeps its height (free fall), and a block rolling off a ledge onto a lower cliff
falls again. Rolling blocks are capped at an energy head of 45 m (about 30 m/s, the top of measured rockfall speeds).

Each column takes the **finest class still moving there**: fine scree at the apex under the cliff, cobble scree below
it, coarse blocks at the foot, and beyond them single boulders out on the ground. On slopes of 32 to 37.6 degrees no
boulder comes to rest but smaller blocks do, so there the ground below a cliff is covered with blocks as far as the
boulders roll; steeper slopes are swept bare. Gaps of up to 45 m between two streams of scree close. With these values, below a 100 m
cliff over a 25° slope the fine scree reaches about 20 m, the cobble scree 35 m, the blocks 80 m and the boulders
about 290 m from the foot; on a 35° slope (a talus at its angle of repose) the blocks run most of its length and the
fine scree covers the upper 40 m.

### 3. Thickness: what the cliff has lost, laid at the angle of repose

How much scree lies under a cliff follows from how much rock the cliff has lost. A wall that wears back by `R` metres
over its height `h` drops `R · h` cubic metres of rock on every metre of its foot. That debris lies as a wedge whose
surface falls at 34.5 degrees. On ground that itself falls by `s` (rise over run, measured over the 60 m below the
wall) the wedge stands `T = √(2 R h (tan 34.5° − s))` high where it touches the wall, at most 0.3 of the wall's height
and 40 m. On ground nearly as steep as the scree itself a layer lying at one angle would never end; there it thins by at
least 8 cm per metre, so no more lies there than came down.

- **Height of the wall.** The height is added up along the fall lines, so a chute that gathers a wide piece of the wall
  has a high cone at its mouth and a spur between two chutes hardly any scree.
- **Climate.** `R` is 3 m where it is moist and falls to 0.9 m in deserts: frost and water break rock, and deserts have
  little of either.
- **Rock.** Clay, shale and tuff crumble to fines that rain washes away, so they add up to 80 % less; badlands have
  hardly any scree.
- **Shape.** From the foot of the wall the debris spreads to all sides as round cones and leans on the wall until the
  rock stands out of it. It is a surface, not a layer: it fills the hollows and buries the small ledges it lies on, and
  the ground above and beyond it stays as it was. Low lobes and heaps of blocks (some half a metre high, in patches)
  lie on it.

`R` is the scree that has to be added to the ground of the terrain model, which already knows the big talus slopes at its
30 m. It was set on the Teton Range and Canyonlands: with 3 m scree covers 46 % of the ground at the foot of the walls at
both, on the lidar ground 47 % (with 1.7 m, the first value, 46 and 43 %). Measured rates give the order of size: 0.45 m in a thousand years for the Redwall limestone of the Grand Canyon (Cole and Mayer 1982), some 5 m
since the last ice age.

The wedge thins out to nothing over the last 60 m towards rivers, which carry the debris off. Beside a lake it rises from
the shore no steeper than 34.5 degrees and goes on down under the water at the same angle. So no bank gets a step. It is never raised in or next to carved water, and near the sea rises at most 2 m per metre of height, so sea
cliffs keep their foot at the shore. The raise is the last height step before the beaches, so the slope rules, snow and
everything else see the talus surface.

The loose debris under the top block is 1.5 m plus the raise thick (at least one block). Debris of 0.3 m or more hides
the ground.

## What you see

| Zone | Top block | Below |
|---|---|---|
| Fine scree | the cliff rock's grit: gravel; sand under sandstone; red sand under red beds and terracotta; coarse dirt under mudrock; gravel and tuff under basalt; tuff under tuff; calcite under chalk, limestone and marble | the same for one block, then the coarse mass |
| Cobble scree | half grit, the rest cobbles and blocks of the cliff rock | a clast-supported mass of cobbles and blocks (never a deep column of gravel or sand that could fall into a cave) |
| Coarse blocks | mostly blocks of the cliff rock (granite, andesite, diorite, basalt, sandstone ...) and cobbles | the same |
| Boulder runout | the biome's soil, with a few blocks of the cliff rock in it | the biome's soil |
| Steep ground with no cliff above | the biome's soil, with patches of rock outcrop (12-50 %, more in crystalline and volcanic country) | thin soil over rock |
| Cliffs | bare rock (the strata) as before | |

The cliff rock is read from the strata at the height of the middle of the cliff the debris fell from, so a talus
under a granite wall is granite and andesite blocks, under red sandstone red sand and red sandstone. Forest biomes get
moss on some of the cobbles, and soil (coarse dirt) on about 15 % of the fine scree: in patches some tens of metres wide.
Scree of calcite is white from top to foot, with patches of gravel (flints, stained
rubble) on a tenth of it. These shares and sizes are estimates chosen by eye. (Worlds made before 39 keep soil mixed
block by block into the gravel and grey fine scree under white rock: `feature_versions` key `ground_patches`.) Biomes whose cliffs keep their own rock (glaciers,
badlands bands, chalk, slickrock) keep their own scree in the talus zones.

**Loose stones.** [[Ground Decorations]] lay pebbles, rocks and boulders of the cliff rock by zone (per 256 columns):

| Zone | Pebbles | Rocks | Boulders |
|---|---|---|---|
| Fine scree | 6 | 1.5 | 0.2 |
| Cobble scree | 5 | 4 | 1 |
| Coarse blocks | 3 | 8 | 5 |
| Boulder runout | 1 | 3 | 4 |

A biome's own boulders away from any cliff (glacial erratics, weathered corestones) are kept at a quarter of their
old number.

## Measured

A 1280 x 1536 block area of steep alpine ground (seed 4940325895194806924, scale 8, around x 434112-435392,
z 263232-264768, 42 tiles):

- Sources (slope of 45 degrees or more): 46 % of the area, a very steep sample. Fine scree 15 %, cobble 5 %, coarse
  blocks 5 %, boulder runout 7 %, untouched 21 %.
- The old slope band covered 405 thousand columns with scree; talus now covers 287 thousand. 218 thousand columns
  of the old band have no cliff above and keep soil and rock outcrops.
- Ground raised by the wedge: 0 blocks on 70 % of columns, 1 block on 5 %, 2 on 22 %, 3 on 3 %.
- Generating the same area with two different windows gives the same talus in every column (seamless).
- Cost: 28 ms per tile, under 1 % of the time to make a tile.

## Limits

- Sources are found on cells of 7.5 m. Steps of the finest relief, one or two blocks high, shed no talus, and in worlds without
  [[Hills and Cliffs]] neither do a river's banks.
- Scree on slopes that already lie at some 33 degrees is hardly raised: the terrain model's ground there is the talus slope
  itself. It has the loose rock on top all the same.
- A boulder line that runs on for more than 900 m down an unbroken slope steeper than 32 degrees could reach a tile
  that cannot see its source, and stop at the tile border there. This is very rare.
- The sorting is by zone; real talus also grades within a zone.

## References

- Cole, K. L. and Mayer, L. (1982). Use of packrat middens to determine rates of cliff retreat in the eastern Grand
  Canyon, Arizona. *Geology* 10: 597-599.
- Evans, S. G. and Hungr, O. (1993). The assessment of rockfall hazard at the base of talus slopes. *Canadian
  Geotechnical Journal* 30: 620-636.
- Heim, A. (1932). *Bergsturz und Menschenleben*. Fretz und Wasmuth, Zürich.
- Jaboyedoff, M. and Labiouse, V. (2011). Technical Note: Preliminary estimation of rockfall runout zones. *Natural
  Hazards and Earth System Sciences* 11: 819-828.
- Kirkby, M. J. and Statham, I. (1975). Surface stone movement and scree formation. *Journal of Geology* 83: 349-362.
- Loye, A., Jaboyedoff, M. and Pedrazzini, A. (2009). Identification of potential rockfall source areas at a regional
  scale using a DEM-based geomorphometric analysis. *Natural Hazards and Earth System Sciences* 9: 1643-1653.
- Statham, I. (1976). A scree slope rockfall model. *Earth Surface Processes* 1.
