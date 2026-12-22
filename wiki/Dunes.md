# Dunes

Desert dune fields are part of the terrain heightmap. Their type follows the local wind regime and the sand
supply: barchans, transverse ridges, linear dunes, star dunes, low pyramidal dunes and sand sheets. Bare, gentle
desert ground between the sand seas is desert pavement.

There are two ways to make the dunes. The config switch `worldgen.werner_dunes` picks one:

- `true`: **Werner's cellular sand-slab model** for the barchans, transverse ridges and linear dunes.
  They organise themselves in a simulation of blown sand, and the wind regime and supply fields described below
  choose which simulated field appears where. Star dunes and low domes are drawn, as in the other mode.
- `false` (the default): **drawn dune shapes** only. Each type is drawn from a formula (a crescent, a ridge profile, a star with
  arms) and placed by the same fields.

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
are the "attractors" of Werner's title. The lattice is periodic and sand is conserved. The
supply is the number of slabs per cell placed at the start.

The game makes three small departures from the original, all of them taken from the later literature:

- The avalanche looks at all **eight neighbours**, as in Momiji et al. (2000) and Bishop et al. (2002). With only
  four, slip faces line up with the lattice.
- The wind can blow in **any direction**, not only along a lattice axis. A slab hops along the digital line of
  that direction. A wind regime cycles through its winds once per model iteration, the way Werner
  alternated winds for his linear and star dunes.
- The **windward sides** of barchans and transverse ridges are eased to 10° after the run. The rules leave them at
  16–22°, because they do not know that the wind speeds up over a dune and wears its windward side down to 5–12°
  (Momiji et al. 2000). Slip faces and horns stay the model's own.

**Star dunes are not taken from this model.** Under winds from three or five directions, with fast or slow wind cycles
and thin or thick slabs, the rules pile the sand into plain pyramids without arms. The model of Zhang et al. (2012)
that does grow arms computes the air flow over each dune, which is far heavier. The drawn star dunes have the long
sinuous arms of real ones, so they are used in both modes.

### Templates

The model needs tens of millions of slab moves, which is too slow to run while chunks are generated. Each dune type
is therefore grown once, from a fixed seed, on a periodic **512 × 512** lattice. The result is shipped with the
mod (`assets/terrain-diffusion-mc/dunes/werner.bin.gz`, 152 kB). If the file is missing, it is grown when first
needed, which takes about a minute on four cores.

| Template   | Winds                                   | Start                        | Iterations |
|------------|-----------------------------------------|------------------------------|-----------:|
| barchan    | one                                     | 1.5 slabs per cell           | 250        |
| transverse | one                                     | 4 slabs per cell             | 250        |
| linear     | two, 135° apart (±67.5°)                | 4 slabs per cell             | 600        |

One iteration is 512² picks. The stored surface averages eight snapshots taken over the last four iterations,
then applies a 3 × 3 binomial filter. Individual slabs in transit therefore do not show as single-block bumps. A
soft floor `h²/4` below 2 slabs turns the faint streaks of moving sand behind barchan horns into a thin sheet.
Without it, those streaks would turn into one-block ribs once the surface is rounded to blocks.

The world samples the templates with bilinear interpolation, in a wind frame that has a fixed direction for each
seed. The frame is bent by a smooth domain warp (±1 km over 15 km). The warp never uses a varying rotation or scale:
a varying rotation once broke a dune field into one-block pillars and pits. Each template gets its own offset for
each seed.

**Edges of a field.** The drawn shapes are faded by the ground slope and the distance to the shore column by
column. A Werner dune is up to 85 m tall, so a fade that changes within a few blocks would cut it into a wall.
In Werner mode, the hillside and shore fades are therefore averaged over a square of 57 × 57 blocks (±28 blocks,
about ±105 m) of the smooth ground. That ground extends 48 blocks beyond every tile, and the average is a pure
function of it, so tiles still join without seams. A dune field now thins out over about 200 m. The fade beside
river channels stays column by column, so dunes can still end steeply at a river bank.

**Scale.** A template is scaled by the same factor across and up, so the model's slopes survive intact: slip faces
at the angle of repose and shadow zones at 15°. The size of a cell is chosen so that the emergent spacing matches
real dune fields. The heights then follow from the model.

| Type                 | Cell  | Spacing (measured) | Crest height median / p90 | Real dunes for comparison                    |
|----------------------|-------|--------------------|---------------------------|----------------------------------------------|
| barchans             | 3.75 m| ~320 m along wind  | 17 m / 23 m               | 3–30 m high (Peru, Namib coast)              |
| transverse           | 4.4 m | 250 m              | 22 m / 28 m               | 100–500 m spacing, 5–30 m high               |
| transverse, S > 0.75 | 8.8 m | 500 m              | 44 m / 56 m               | large crescentic ridges                      |
| linear               | 10 m  | 730 m              | 60 m / 68 m               | 0.2–2 km spacing, 10–100 m high              |

Slip faces measured on the templates: 90 % of lee slopes are below 30°, and the steepest is 33.7°. In the world, the
domain warp compresses the field by up to ~20 % in places, so 99 % of slopes stay below 26–32°. A few columns reach
about 40°.

**Cost.** None of the simulation runs while chunks are generated. Loading the templates takes a few milliseconds,
once. Sampling them costs 70–100 ns per column, against 95–290 ns for the drawn shapes, so a 256 × 256 tile spends
about 5 ms on its dunes.

### Known shortcomings

- **Linear dunes come in segments.** They are long segments with tapered ends and Y-junctions, but shorter than the
  tens of kilometres of the Namib's or the Simpson Desert's linear dunes.
- **The templates repeat.** They are periodic: every 1.9 km for barchans, 2.25 km for transverse ridges and 5 km for
  linear dunes. The domain warp bends but does not hide this on maps.
- **Transitions overlay patterns.** Where regimes change, two templates overlay in a weighted maximum instead of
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
