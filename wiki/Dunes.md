# Dunes

Desert dune fields are part of the terrain heightmap. Their type follows the local wind regime and the sand
supply: barchans, transverse ridges, linear dunes, star dunes, low pyramidal dunes and sand sheets. Bare, gentle
desert ground between the sand seas is desert pavement.

There are two ways to make the dunes. The config switch `worldgen.wind_grown_dunes` picks one for new worlds:

- `true` (the default): **Werner's cellular sand-slab model** for the barchans and transverse ridges. They organise
  themselves in a simulation of blown sand, and the wind regime and supply fields described below choose which simulated
  field appears where. Linear dunes, star dunes and low domes are drawn, as in the other mode.
- `false`: **drawn dune shapes** only. Each type is drawn from a formula (a crescent, a ridge profile, a star with arms)
  and placed by the same fields.

A world keeps the way it was created with (`feature_versions.wind_grown_dunes` in its saved settings), because the two put
their dunes in different places: with a change, a dune would be cut off at the edge between old and new chunks. Worlds made
before version 39 have drawn dunes, unless the switch of that time (`worldgen.werner_dunes`) was on.

Related pages: [[Terrain and Scales]] · [[Biome Catalogue]] · [[Weather and Climate]]

---

## Wind regime and sand supply

Both modes read the same two fields (`pipeline/DesertDunes.java`):

- **U**, the directional variability of the sand-moving winds. This is the resultant over the total drift potential,
  RDP/DP (Fryberger 1979), where 1 means a single wind direction. It is a smooth field about 60 km across. Near
  coasts it rises towards 0.9, because onshore trades blow from one direction, as on the Namib and Peruvian coasts.
- **S**, the sand supply from 0 to 1. It grows with aridity (the Köppen dry threshold), in basins, on low-relief
  ground and inside an "erg" field about 25 km across. Only part of the arid land is therefore sand sea.

Following Wasson and Hyde (1983):

| Wind regime               | Low supply                  | High supply                            |
|---------------------------|-----------------------------|----------------------------------------|
| unidirectional (U ≳ 0.7)   | barchans                    | transverse (crescentic) ridges         |
| bimodal (U 0.4–0.7)        | linear dunes                | linear dunes                           |
| multidirectional (U ≲ 0.4) | low pyramidal dunes / domes | star dunes                             |

Neighbouring types meet in a weighted maximum, so a field can grade from barchans into transverse ridges, for
example. Dunes fade out on hillsides (ground slope above about 4–10 %), at the shore and near river channels.

Relief, basin position and the nearness of the sea are measured on the land alone, in a window that fades out towards
its edge (about 1 km). A plain square window counts a ridge or a deep sea floor fully as soon as it enters.

## Werner (1995): self-organised dunes

Werner's model (*Eolian dunes: computer simulations and attractor interpretation*, Geology 23, 1107–1110) is a
cellular automaton. The sand is a stack of slabs on each cell of a lattice. One slab is a third of a cell high. The
model repeats these rules:

1. **Pick** a cell at random. If it holds sand and is not in a shadow zone, take its top slab.
2. **Transport** the slab `L = 5` cells downwind. It is deposited with probability `p_s = 0.6` on a cell that holds
   sand, `p_ns = 0.4` on bare ground, and always in a shadow zone. If it is not deposited, it hops another `L`
   cells.
3. **Shadow zone**: a cell is in shadow when it lies below a line dipping **15°** downwind from the top of any
   upwind cell. Sand in the lee of a crest is neither eroded nor passed over.
4. **Avalanche**: after every erosion and deposition, sand slides down the steepest descent wherever two
   neighbouring stacks differ by more than 2 slabs. That is the **angle of repose**: 2 slabs over one cell is 33.7°.

No dune shape is written anywhere. Barchans, transverse ridges and linear dunes emerge from these rules alone; they
are the "attractors" of Werner's title. The lattice is periodic and sand is conserved. The supply is the number of
slabs per cell placed at the start.

The game makes three small departures from the original, all of them taken from the later literature:

- The avalanche looks at all **eight neighbours**, as in Momiji et al. (2000) and Bishop et al. (2002). With only
  four, slip faces line up with the lattice.
- The wind can blow in **any direction**, not only along a lattice axis. A slab hops along the digital line of
  that direction.
- The **windward sides** of barchans and transverse ridges are eased to 10° after the run. The rules leave them at
  16–22°, because they do not know that the wind speeds up over a dune and wears its windward side down to 5–12°
  (Momiji et al. 2000). Slip faces and horns stay the model's own.

**Only the dunes of a single wind are taken from this model.** The others look less like real ones than the drawn shapes
do, so they are drawn in both modes:

- **Linear dunes.** Under two winds 135° apart the rules make blunt bars one or two kilometres long. Real linear dunes
  run on for tens of kilometres and join in Y-junctions.
- **Star dunes.** Under winds from three or five directions, with fast or slow wind cycles and thin or thick slabs, the
  rules pile the sand into plain pyramids without arms. The model of Zhang et al. (2012) that does grow arms computes
  the air flow over each dune, which is far heavier.

### Templates

The model needs hundreds of millions of slab moves, which is too slow to run while chunks are generated. Each dune type
is therefore grown once, from a fixed seed, on a periodic **1024 × 1024** lattice. The result is shipped with the
mod (`assets/terrain-diffusion-mc/dunes/werner.bin.gz`, 406 kB). If the file is missing, it is grown when first
needed, which takes several minutes.

| Template   | Winds                                   | Start                        | Iterations |
|------------|-----------------------------------------|------------------------------|-----------:|
| barchan    | one                                     | 1.5 slabs per cell           | 250        |
| transverse | one                                     | 4 slabs per cell             | 250        |

One iteration is 1024² picks. The stored surface averages eight snapshots taken over the last four iterations,
then applies a 3 × 3 binomial filter. Individual slabs in transit therefore do not show as single-block bumps. A
soft floor `h²/4` below 2 slabs turns the faint streaks of moving sand behind barchan horns into a thin sheet.
Without it, those streaks would turn into one-block ribs once the surface is rounded to blocks.

The world samples the templates with bilinear interpolation, in a wind frame that has a fixed direction for each
seed. The frame is bent by a smooth domain warp (±0.3 km over 15 km, a third as strong as for the drawn dunes). The warp
never uses a varying rotation or scale: a varying rotation once broke a dune field into one-block pillars and pits. Each
template gets its own offset for each seed.

**Little sand.** Where the supply runs out, the field sinks as a whole: small dunes vanish, tall ones get lower and
narrower. Heights are not simply multiplied by the supply, because that would press every dune flat, and a slip face stands
at the angle of repose however small its dune is. From no sand to much, the plain shows a few lone crescents (supply
0.11–0.22), a field of barchans, barchans among the first cross ridges (0.23–0.5), closed cross ridges, and large ones
(from 0.58 on). Where two kinds meet, one rises before the other has sunk.

**Slip faces.** The warp crowds the dunes together in some places and spreads them in others. Heights are divided by how
much closer together it sets the slip faces, so these stand at about the same slope everywhere. Only single columns get
steeper than loose sand can stand (numbers below).

**Between the dunes.** Lone crescents stand on the bare plain. Among cross ridges (supply from 0.3) sheets of sand cover
patches of the floor, whatever it is made of. They grow with the supply, but some bare plain is left even in a full sand
sea. How much of the floor they take (about 18 % at a supply of 0.3, 47 % at 0.6, 75 % at 1) is this mod's own estimate.

**Borders of the desert floor.** Where the plain itself is desert, the sand sheets and the desert pavement end where the
desert biome ends for the other ground rules: these read the biome up to 3 blocks away along a smooth field, so sand and
lava meet along a curved edge and not along the 4-block cells in which the game stores biomes.
Where a sand sheet thins out into desert pavement, its edge breaks up into tongues and patches over some 200 m, drawn out
downwind: streaks 700 m long and 220 m wide with finer ones on them, an estimate chosen by eye. The sheets are plain sand.
Desert pavement is an even cover of gravel. A fifth of it is bare earth (coarse dirt), in ragged patches some tens of
metres wide; share and size are estimates. In worlds made before 39 the two stay mixed block by block
(`feature_versions` key `ground_patches`, 0 there and 1 in new worlds), so that a plain goes on as it was begun.

**Edges of a field.** The drawn shapes are faded by the ground slope and the distance to the shore column by
column. A Werner dune is up to 60 m tall, so a fade that changes within a few blocks would cut it into a wall.
In Werner mode, the hillside and shore fades are therefore averaged over a square reaching 150 m to every side (40 blocks at
scale 8, 20 at scale 4) of the smooth ground. Where half of that square is too steep or too near the sea, the field has
ended, so it stops at the foot of a hill, as the drawn dunes do; from there it takes 150 m to reach its full height. The
ground is known beyond every tile's edge, and the average is a pure function of it, so tiles still join without seams.

**At the water.** A river or a lake cuts into the foot of a dune, and the sand above slides after. Beside river channels
and lakes the surface of the sand therefore rises at the angle of repose (0.62 up for 1 along), the slope of the bank
included, after two blocks of bare bank.
Lakes are looked for up to 170 m beyond the tile, as far as the highest dunes reach, so tiles agree here too.

**Scale.** A template is scaled by the same factor across and up, so the model's slopes survive intact: slip faces
at the angle of repose and shadow zones at 15°. The size of a cell is chosen so that the emergent spacing matches
real dune fields. The heights then follow from the model.

| Type                 | Cell  | Spacing (measured) | Crest height median / p90 | Real dunes for comparison                    |
|----------------------|-------|--------------------|---------------------------|----------------------------------------------|
| barchans             | 3.75 m| ~320 m along wind  | 17 m / 23 m               | 3–30 m high (Peru, Namib coast)              |
| transverse           | 4.4 m | 250 m              | 22 m / 28 m               | 100–500 m spacing, 5–30 m high               |
| transverse, S > 0.7  | 8.8 m | 500 m              | 44 m / 56 m               | large crescentic ridges                      |

Slip faces measured on the templates: the steepest hundredth of the sand slopes by 30.3° or more, and nothing by more than
33.7°. In the world, on level ground, that hundredth begins at 30.0–31.2° at every supply and at scales 2, 4 and 8. Of
10,000 columns of sand less than one is steeper than 34.5° (36.5° at most); where a field with much sand ends at the foot of
a hill, two or three (39° at most). In blocks a dune never rises by more than one block to the next.

**Cost.** None of the simulation runs while chunks are generated. The two templates take 2 MB of memory. All dune work on a
256 × 256 tile wholly in the desert takes 9–10 ms of processor time, against 8–9 ms for the drawn dunes. A lake within 170 m
adds 4–6 ms, since the way to its shore has to be found for every column.

### Known shortcomings

- **The templates repeat.** They are periodic: every 3.8 km for barchans, 4.5 km for transverse ridges and 9 km for the
  largest ones. The domain warp bends but does not hide this on maps.
- **Transitions overlay patterns.** Where regimes change, two templates overlay and the higher surface shows, instead of
  one evolving into the other.

## References

- Werner, B. T. (1995). Eolian dunes: computer simulations and attractor interpretation. *Geology* 23, 1107–1110.
- Momiji, H., Carretero-González, R., Bishop, S. R. and Warren, A. (2000). Simulation of the effect of wind speedup
  in the formation of transverse dune fields. *Earth Surface Processes and Landforms* 25, 905–918.
- Bishop, S. R., Momiji, H., Carretero-González, R. and Warren, A. (2002). Modelling desert dune fields based on
  discrete dynamics. *Discrete Dynamics in Nature and Society* 7, 7–17.
- Baas, A. C. W. (2002). Chaos, fractals and self-organization in coastal geomorphology: simulating dune landscapes
  in vegetated environments. *Geomorphology* 48, 309–328.
- Zhang, D., Narteau, C., Rozier, O. and Courrech du Pont, S. (2012). Morphology and dynamics of star dunes from
  numerical modelling. *Nature Geoscience* 5, 463–467.
- Fryberger, S. G. (1979). Dune forms and wind regime. In McKee, E. D. (ed.), *A Study of Global Sand Seas*, USGS
  Professional Paper 1052, 137–169.
- Wasson, R. J. and Hyde, R. (1983). Factors determining desert dune type. *Nature* 304, 337–339.
- Rubin, D. M. and Hunter, R. E. (1987). Bedform alignment in directionally varying flows. *Science* 237, 276–278.
