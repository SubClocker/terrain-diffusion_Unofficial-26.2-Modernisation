# Riverbeds

The bed of every river channel in a new world (relief version 7) is shaped and sorted by its own flow, after
published models of river beds rather than noise. Nothing here moves a channel or its water: the courses, widths,
water levels and confluences are the ones described in [[Rivers and Lakes]]. Only the ground under the water, and
what lies on it, changes.

Related pages: [[Rivers and Lakes]] · [[Ground Decorations]] · [[Terrain and Scales]]

---

## Bends: pools against the outer bank, point bars on the inner

The cross-section of a bend follows **pyRiverBed** (Li and Garcia 2021), which implements Beck's (1988) bed for the
linear bend theory of Ikeda, Parker and Sawai (1981) and Johannesson and Parker (1989):

- The transverse bed slope is proportional to the curvature: `S_T = A · H · C_lag · ξ`, with Beck's scour factor
  `A = 3.8 [1 + (β / 6.96) exp(−6.96 / β)]`, `β = b / H` (half width over mean depth) and `ξ = 1`.
- The curvature is **lagged downstream**: `C_lag` is an upstream-only, linearly decaying average of the curvature over
  the last four channel widths (pyRiverBed's `phase_lag`, lag strength 4). The deepest scour therefore lies
  downstream of the bend apex, as in real rivers.
- Towards the outer bank the depth grows linearly, `h_c + S_T·n`. Towards the inner bank it falls off exponentially,
  `h_c · exp(−S_T·n / H)`, which is the concave face of a point bar.
- The centre-line depth `h_c = (4bH|S_T| − S_T²b²) / (2b|S_T| + 2H − 2H·exp(−|S_T|b/H))` keeps the cross-section's
  area the same as a flat bed of depth `H`. A deeper pool therefore comes with a higher bar.

On a straight channel (`S_T = 0`) this is `0 / 0`, and its limit is `h_c = H`. The game works the formula out divided
through by `|S_T|`, in double precision with `expm1`, so a straight reach gets exactly that. Before this fix it was
worked out as written in single precision: on every straight stretch (a crossing's corridor at a cell edge, a straight
run of a small stream) the depth came out infinite, and the column at the very edge of a one-block stream got
`infinity · 0`, no depth at all. That column was laid as a dry gravel bar where the water should have been, which drew
the thin grey lines without water along straight streams.

**Between vertices and between limbs.** A formula for the bed takes the distance from the centre line and the curvature
at the nearest point of it. In a tight bend that nearest point jumps from one limb of the bend to the other, and the two
bed profiles met along a line, in V-shaped bars and pools with straight edges. Since then every stretch of the centre
line near a column gives its own depth there, and the bed is their mean with Gaussian weights (0.42 half widths wide,
across the channel and along it). This is how river surveys are interpolated in channel coordinates (Merwade and others
2006), and it changes gradually everywhere. Channels under four blocks wide keep the nearest point.

The game changes the original in two small ways. `|S_T|·b` is held below `3H`, where the linear closure would
otherwise empty the centre line. The bed also tapers up to the bank over the last tenth of the width, because the
channels here have sloping banks rather than vertical walls.

## Riffles and pools

In gravel-bed reaches with a slope under about 1% (the pool-riffle channels of Montgomery and Buffington 1997):

- **At bends:** the bed is pooled to about 1.3 times the mean depth at the lagged bends and shoals to about 0.7 times
  it at the riffles on the crossings between them.
- **On straight stretches:** free pools repeat every 5 to 7 channel widths (Leopold, Wolman and Miller 1964; Keller
  and Melhorn 1978). The exact spacing varies from river to river.
- **In sand-bed rivers:** only the bend pools remain, because riffles are a gravel feature.

## Steep streams: plane beds, step-pools and cascades

The channel type follows the slope (Montgomery and Buffington 1997):

| Slope | Channel type | What you see |
|---|---|---|
| under 1% | pool-riffle | pools at bends, gravel riffles between |
| 1 to 3% | plane-bed | an even cobble and gravel bed |
| 3 to 8% | step-pool | rows of boulders across the stream, each with a plunge pool below it |
| over 8% | cascade | a bed strewn thickly with boulders |

Step-pools are a feature of small streams. A river wider than about 30 m runs down the same slopes in rapids instead,
which the game treats as a cascade. The steps lie `L = 0.31 · S^−1.19` metres apart (Chin 1999), held between one and four channel widths. At this
world's block size they are at least 2.5 blocks apart. A step stands about as high as the boulders that build it,
about the D84, taken as twice the D50. Its height is held to between 0.5 and 2 times `S·L`; Abrahams, Li and
Atkinson (1995) found steps near `1–2 S·L`. In the world a step is a row of cobble and stone boulders reaching the
water's surface. Where the stream is only a block or two wide, it is a waterlogged slab that the water pours over,
so the row never dams the stream.

## Bed material: the Shields criterion and downstream fining

The median grain size of the bed (D50) is the size that the bankfull flow can only just move. This is the mobile
armour of gravel-bed rivers (Parker et al. 2007):

`τ* = ρ g H S / ((ρs − ρ) g D50) = 0.045`, so `D50 = H S / (1.65 · 0.045)`

Here `H` is the bankfull depth and `S` the water-surface slope, averaged over ten channel widths. As a river grows
and its slope falls downstream, its bed fines. On slopes over about 0.8% the threshold rises as `0.15 S^0.25` (Lamb, Dietrich and
Venditti 2008), so that steep streams are not given boulders their flow could never have left. The D50 is held to
1.5 m at most: on steeper slopes still, a channel is cut in bedrock and strewn with boulders of about that size.

- **Sand beds:** where the gravel rule gives less than 4 mm, the river cannot keep a gravel bed. The bed is sand
  carried in live-bed transport at a bankfull Shields number of about 1 (sand-bed rivers in Parker et al. 2007). This
  makes the gravel–sand transition the abrupt step that real rivers show (Sambrook Smith and Ferguson 1995).
- **Near the sea:** within the backwater zone of the mouth, `L_b = H / S` (from 300 m to 30 km), the flow slows
  towards the sea and drops its sand. The bed fines to silt and mud there (Nittrouer et al. 2012; Lamb et al. 2012).
- **Oxbow lakes:** their still water settles mud.

Within a reach, **riffles are about twice as coarse as the reach's D50 and pools half as coarse**, and point bars are
about a quarter as coarse (sand or fine gravel). Grain size becomes blocks as follows:

| D50 | Class | Blocks |
|---|---|---|
| 256 mm and up | boulders | cobblestone, mossy cobblestone, stone, andesite, and boulder clusters |
| 64–256 mm | cobbles | cobblestone (mossy in wet country) and gravel |
| 8–64 mm | gravel | gravel with some cobbles |
| 2–8 mm | fine gravel | gravel and sand |
| 1/16–2 mm | sand | sand (red sand in deserts) |
| finer | silt and clay | mud and clay |

The climate still tints each material: moss grows on wet stones, deserts have red sand, and warm wet country is
muddy. The width and depth that a river takes from its banks (loose sand and gravel against cohesive, vegetated
banks) are unchanged. Lakes keep the beds described in [[Rivers and Lakes]].

**Borders between materials.** In channels at least four blocks wide the grain also follows the depth: the flow's shear on
the bed goes with the water over it (`τ = ρ g h S`), so the bed is finer up the point bars and by the banks and coarser in
the thread, half as coarse in pools and twice as coarse on riffles as the reach's mean. All of this changes gradually.
Along the river the grain is a mean over three widths either way (of its logarithm), as bed load is carried on and mixed, so
gravel gives way to sand over a stretch of river, not at a line across it.
Patches a few to a few dozen blocks across, within a factor of about two in size, break the borders between one material
and the next, so none runs as a straight or stepped line.

## Limits

- **At scale 8 (3.75 m per block):** small streams are less than a metre deep, so their bed relief is below a block.
  There, the steps, riffles and pools show mainly through their materials and boulders. The bend pools and riffles of
  large rivers span whole blocks.
- **Backwater fining:** it applies along the last reach before the sea within its cell, not further upstream.
- **Cell edges:** within about 300 m of a cell's edge, a river is carved alike from both sides. Its bend and riffle
  relief therefore fades out there, as its bend shape already did.

## References

- Abrahams, A. D., Li, G., & Atkinson, J. F. (1995). Step-pool streams: adjustment to maximum flow resistance.
  *Water Resources Research*, 31(10), 2593–2602.
- Beck, S. M. (1988). *Computer-simulated deformation of meandering river patterns*. PhD thesis, University of
  Minnesota.
- Chin, A. (1999). The morphologic structure of step-pools in mountain streams. *Geomorphology*, 27, 191–204.
- Ikeda, S., Parker, G., & Sawai, K. (1981). Bend theory of river meanders. Part 1. *Journal of Fluid Mechanics*,
  112, 363–377.
- Johannesson, H., & Parker, G. (1989). Linear theory of river meanders. In *River Meandering*, AGU Water Resources
  Monograph 12, 181–213.
- Lamb, M. P., Dietrich, W. E., & Venditti, J. G. (2008). Is the critical Shields stress for incipient sediment
  motion dependent on channel-bed slope? *JGR Earth Surface*, 113, F02008.
- Keller, E. A., & Melhorn, W. N. (1978). Rhythmic spacing and origin of pools and riffles. *GSA Bulletin*, 89,
  723–730.
- Lamb, M. P., Nittrouer, J. A., Mohrig, D., & Shaw, J. (2012). Backwater and river plume controls on scour upstream
  of river mouths. *JGR Earth Surface*, 117, F01002.
- Leopold, L. B., Wolman, M. G., & Miller, J. P. (1964). *Fluvial Processes in Geomorphology*. Freeman.
- Li, Z., & Garcia, M. H. (2021). pyRiverBed: a Python framework to generate synthetic riverbed topography for
  constant-width meandering rivers. *Computers & Geosciences*, 152, 104755.
- Merwade, V. M., Maidment, D. R., & Goff, J. A. (2006). Anisotropic considerations while interpolating river channel
  bathymetry. *Journal of Hydrology*, 331(3–4), 731–741.
- Montgomery, D. R., & Buffington, J. M. (1997). Channel-reach morphology in mountain drainage basins. *GSA
  Bulletin*, 109(5), 596–611.
- Nittrouer, J. A., Shaw, J., Lamb, M. P., & Mohrig, D. (2012). Spatial and temporal trends for water-flow velocity
  and bed-material sediment transport in the lower Mississippi River. *GSA Bulletin*, 124, 400–414.
- Parker, G., Wilcock, P. R., Paola, C., Dietrich, W. E., & Pitlick, J. (2007). Physical basis for quasi-universal
  relations describing bankfull hydraulic geometry of single-thread gravel bed rivers. *JGR*, 112, F04005.
- Sambrook Smith, G. H., & Ferguson, R. I. (1995). The gravel–sand transition along river channels. *Journal of
  Sedimentary Research*, A65, 423–430.
