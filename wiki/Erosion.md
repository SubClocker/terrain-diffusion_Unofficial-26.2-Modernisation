# Erosion

The optional Landlab-style erosion cycle on the model's 30 m ground. It reworks the finished
landscape the way a landscape evolution model does: water finds its way down, rivers incise their
beds, hillslopes creep, and the sediment moves downstream and drops where the flow can no longer
carry it. It is **off by default** and experimental.

Related pages: [[Rivers and Lakes]] · [[Geology]] · [[Terrain and Scales]]

Contents:
- [Switching it on](#switching-it-on)
- [The cycle](#the-cycle)
- [What it keeps safe](#what-it-keeps-safe)
- [Parameters](#parameters)
- [Known limitations](#known-limitations)

---

## Switching it on

Set `worldgen.erosion=true` in `config/terrain-diffusion-mc.properties` **before creating the
world**, and restart the game. `worldgen.erosion_iterations` (1..64, default 12) sets how many
cycles rework the ground.

The choice is stored in the world like the other terrain features: only worlds **created** while
it is on get the cycle, and those worlds keep it even if you switch it off later. Existing worlds
are never re-eroded.

When it is on, the first visit to each 7.68 km block of ground costs a few seconds of routing on
the inference thread; later visits are cached. Expect slower terrain generation while it is on.

## The cycle

Each iteration, on the block's ground plus a routing margin:

1. **Flow routing** (after Landlab's `FlowRouter` and `DepressionFinderAndRouter`): a priority
   flood (Barnes et al. 2014) from the sea and the window edge fills every closed depression to
   its spill level, an epsilon gradient lets water cross a lake's flat toward its outlet, and D8
   gives every cell one receiver, the steepest way down the filled surface. Drainage area
   accumulates from uniform local runoff.
2. **Stream power incision** (after `FastscapeEroder` and Braun & Willett 2013): detachment-
   limited incision `E = K A^m S^n` with `m = 0.5`, `n = 1`, solved **implicitly** in the
   receiver's new height, so it is unconditionally stable. Lake beds are not incised, and
   headwaters below the critical drainage area (8 cells) are left to hillslope processes, so small
   streams keep their shape.

   The threshold law is Tadpole's default: the **smoothed threshold of Shobe et al. 2017**,
   `F(x; Ec) = x − Ec (1 − exp(−x/Ec))`, so erosion fades out gradually below the threshold instead
   of switching off at a hard cutoff. Channels (for alluviation and the sea-level guard) are where
   `K Ω > Ec`; `worldgen`-level tuning of `Ec` is in `erosion/ErosionParams.java`
   (`criticalErosionRate`). The older hard area cutoff remains available with
   `thresholdSmooth = false`.

   **Sediment (SPACE):** on top of incision, the bed carries a sediment thickness `H`, and the
   model follows Shobe et al. 2017 / Yuan et al. 2019 (Tadpole's SPACE): bedrock erosion is reduced
   by cover (`exp(-H/H*)`), the cover is entrained where channels flow
   (`Es = F(Ks Ω; Ecs)(1 - exp(-H/H*))`), and sediment settles by `D = Vs Qs / Q`, so big rivers
   carry their load on and quiet water drops it. A fraction of eroded bedrock becomes wash load and
   leaves the model; lakes trap sediment at their inlets as deltas without aggrading their beds.
   Solid sediment mass is conserved exactly. Processes are operator-split rather than Tadpole's
   fully coupled solve.

   **Climate grounding:** `A` is not just drainage area but the **runoff-weighted effective
   area**. Effective runoff (precipitation minus actual evapotranspiration from the Budyko curve,
   Fu's form, with PET from temperature — the same water balance as the river router) is read from
   the world's climate maps, and the router accumulates **discharge** downstream. Wet climates
   therefore erode more and arid ones less; land with no runoff has no fluvial incision at all.
   The reference runoff is the land mean, so uniform runoff changes nothing.
3. **Hillslope diffusion** (after `LinearDiffuser`): `dh/dt = D ∇²h`, the explicit 5-point stencil
   substepped to stay stable. Soil creep smooths convex ground into hollows.
4. **Sediment deposition**: the flow carries the eroded load downstream and drops the part its
   capacity (`Kt A^m S dx²`) can no longer hold. Where a stream enters standing water — a lake or
   the sea — its capacity collapses and the load drops at the inlet as a **delta or alluvial
   fan**; lake beds themselves are not aggraded. Channel reaches flatter than the valley-floor
   slope aggrade by **alluviation**, which keeps valley floors flat.

Mass is conserved exactly: every cubic metre eroded is deposited on the bed or exported out of the
window.

## What it keeps safe

- **Lakes and small streams are kept**: lake beds are never incised or aggraded, and headwaters
  below the critical area see only diffusion.
- **No dry channels below sea level**: a channel that cuts under sea level fills as a lake or an
  estuary on the next routing and counts as water; any other ground that would end up below sea
  level is raised back to it. The sea itself is fixed base level and never moves.
- **The maximum unit is capped**: no cell loses or gains more than 2 m in one iteration, however
  large the erodibility or time step.
- **Fresh rock erodes faster**: steep, freshly exposed faces erode at 1.69× the rate of weathered
  mantle (a lithology field can modulate this per cell in the code; the default uses slope).
- **Alluvial fans and flat valley floors** come from transport-limited deposition and alluviation.

## Parameters

Defaults in `erosion/ErosionParams.java`, tuned for 30 m pixels and a few iterations (model time
is in iterations, not years):

| Parameter | Default | Meaning |
| --- | --- | --- |
| `erodibility` K | 0.05 | stream power erodibility |
| `m`, `n` | 0.5, 1.0 | area and slope exponents |
| `diffusivity` D | 20 | hillslope diffusivity |
| `iterations` | 12 (config) | cycles per world |
| `criticalAreaCells` | 8 | headwaters below this are not incised |
| `maxIncisionPerIteration` | 2 m | largest cut in one step |
| `maxDepositionPerIteration` | 2 m | largest fill in one step |
| `freshRockFactor` | 1.69 | fresh rock erodibility multiplier |
| `freshRockMinSlope` | 0.35 | slope counting as fresh rock |
| `lakeMinDepth` | 0.5 m | filled depth counting as a lake |
| `capacityK` | 5 | sediment transport capacity |
| `valleyFloorSlope` | 0.02 | slopes below this are valley floor |
| `flattenFactor` | 0.1 | alluviation rate |
| `seaLevel` | 0 m | fixed base level |

## Known limitations

- **Drainage area is truncated at the routing margin** (128 native pixels, about 3.8 km, around
  each 7.68 km block): water and sediment from beyond the window are not counted, as in
  `HydroNetwork`. Only the central block is used, so the truncation stays out at the margin, but
  very large basins are only partly counted.
- **Runoff comes from the coarse climate maps**, so it is smooth and regional rather than
  block-exact; the water balance is the same Budyko form the river router uses.
- **The window edge is an open boundary** and the sea is fixed; diffusion exchanges with the sea
  are not tracked in the mass balance (on land it is exact).
- **It is slow when on**: routing dominates the first visit to a block. It is meant for comparing
  landscapes, not for daily driving yet.
