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
| 3 to 8% | step-pool | rows of stones across the stream, each with a plunge pool below it |
| over 8% | cascade | a bed of boulders |

Step-pools are a feature of small streams. A river wider than about 30 m runs down the same slopes in rapids instead,
which the game treats as a cascade. The steps lie `L = 0.31 · S^−1.19` metres apart (Chin 1999), held between one and four channel widths. At this
world's block size they are at least 2.5 blocks apart. A step stands about as high as the boulders that build it,
about the D84, taken as twice the D50. Its height is held to between 0.5 and 2 times `S·L`; Abrahams, Li and
Atkinson (1995) found steps near `1–2 S·L`. In the world a step whose stones are about a block in size is a row of cobble
and stone reaching the water's surface. Where they are smaller, as in most streams at 3.75 m a block, or where the stream is
only a block or two wide, it is a row of waterlogged slabs that the water pours over, so the row never dams the stream.

## Rapids and falls of wide rivers

The routed level of a river is known along the middle of its course. Taken straight across, every block the water
falls was a weir from bank to bank, and an even slope a flight of evenly spaced ones: a river 130 blocks wide with a slope of
3% had 33 blocks between one straight step and the next. In rivers over about 6 blocks wide (fully from 14 blocks on) a column
now takes the level the middle has a little further down or up the river, and that shift varies along the river and across it:

- **Uneven distances.** The fall is gathered in rapids with quieter stretches between them. Half of the Colorado's drop through the
  Grand Canyon lies in about a tenth of its length (Leopold 1969; Magirl, Webb and Griffiths 2005).
- **Bent lips.** A lip bends upstream in the middle, by up to 0.45 widths, because most of the water runs over it there and
  wears it back fastest (Gilbert 1907 on the Horseshoe Fall at Niagara; Lapotre and Lamb 2015).
- **Arms and chutes.** The lips are ragged, and ribs of bare local rock stand in them, at the level of the water above or a
  block over it, over about a quarter of their length. They part the river into arms and chutes. The ribs are several blocks wide,
  gathered in one part of the lip and missing in another, so the water has wide open ways through. Under two blocks of water
  they widen downwards, about a block out for every two down.
- **Coarser and finer.** Where a reach falls faster than its mean its bed is up to twice as coarse, where it lies quiet up to
  half as coarse, and the current's strength follows the fall of the water at each place.

Water never rises downstream: along any line down the river the shifted positions never go back. A column stands at most 0.8
blocks over the level routed there and at most 3 blocks under it. The shift fades out over one width towards the reach's ends, the
cell's edges and the mouths of other rivers, so all levels meet as they did. The amounts (0.32 widths for the whole step,
0.45 for the bend, 0.24 for its raggedness, a quarter of rock) are our own choice, not measured values.

The shape depends on the size of a block, because the steps are a block high and only rivers over six blocks wide have them. The
tiles and the hillsides beside the river use the blocks of the world, the overview maps blocks of 30 m, and each keeps its own
shape. In preview 37 all of them shared the one that was asked for first: in rivers under 45 m wide (180 m after a look at the
map) the rapids could be missing from tiles made later. The build checks this (`rapidsCheck`).

### Steep water: from pool to pool

Where a river falls by a block and more within its own width, an even fall gathered in rapids is not enough: every block of it still
made a sill, and a gorge that falls 131 m over 600 m was a flight of 34 of them from bank to bank. Real rivers do not come down
like that. In 1965 the Colorado was sounded through the Grand Canyon: *50 percent of the total decrease in elevation takes place in only 9
percent of the total river distance*, and its pools, most of the river, fall by less than 2 m in a kilometre (Leopold 1969). In new
worlds such a stretch now falls in drops of whole height with level pools between them:

- **Where:** at least one block, and at least 3.75 m, within the river's width, over a stretch of at least two blocks, on rivers from 15 m and
  four blocks of width on. The rest of the river, and falls that were there before ([[Rivers and Lakes]]), stay as they are.
- **Drops:** two to sixteen blocks high, about 1.5 widths apart but unevenly (by up to 30 %), at the steepest spot nearby and not in a
  sharp bend. A drop that would be only one block high goes in with the next. Where so few drops would be higher than sixteen blocks, there are more.
- **Lips:** a lip is worn back fastest where most of the water goes over (Gilbert 1907; Lapotre and Lamb 2015), and it breaks along the rock's
  joints. So it does not run straight from bank to bank like a weir: its middle stands back upstream by up to 17 % of the river's width, and the
  pieces between its joints by up to 8 % more, on rivers from about ten blocks of width on. Where the joints are is fixed by the world's seed. At
  the edge of a cell a lip is straight. Some large blocks lie at its foot, no farther from it than it is high.
- **Pools:** each stands at one level, the one the river had at its lower end. So the water is only ever lowered, by one drop at most (above the
  place of a bowed lip also by what the river fell over the bow), and never stands over ground that did not hold it before. At the edge of a
  cell the pool above stands at the edge's level, and the drop follows just behind it.
- **Where the bank is low:** a level pool needs a bank as high as itself. A bank that is lower by up to three blocks is built up to the water.
  Where the land lies lower still, as at the end of a gorge that opens to the sea, the water stands on the edge of the bank and pours down its side,
  as any river did there before. See the known faults below.
- **Banks:** by the water they follow each pool. Away from it the valley's side rises, by at most a block a column more than its own slope, to the
  even slope between one drop and the next, and there it knows nothing of the drops. Only at a drop itself rock stands beside it, no farther than it is high.
  What counts as "at the drop" is two blocks from the lip's line. Our first measure let rock count as the drop's as far as the drop is high, and with
  it a wall of four blocks that we put two blocks beside a lip of eleven was not found; with this one it is.

**Known faults, counted in finished blocks** on recorded ground, rivers before this rule against these. We set each limit before we counted.

| | before | now | limit |
|---|---|---|---|
| Gorge by the sea, 600 m³/s, 131 m over 600 m: water pouring over its bank for more than two blocks | 4 places, 49, 22, 17 and 12 blocks long, up to 10 high | 1 place, 26 blocks long, up to 9 high | 0 |
| the same: bed deeper than before by more than the highest drop (14), outside the pool at a drop's foot | | 4 columns, at most 20 | 0 |
| the same: new walls of over three blocks | | 3 near the drops, 15 along the edge of the beach | 0 |
| the same gorge at world scales 4 and 2: water pouring over | 5 and 3 places, up to 25 and 7 blocks long | 0 and 2 places, 7 and 6 blocks | 0 |
| River of 121 m³/s: water pouring over | 0 | 1 place, 3 blocks, at the corner of a drop | 0 |
| the same: bed deeper by more than its highest drop (5) | | 12 columns, 6 or 7 deeper, 5 to 8 blocks from the lip | 0 |
| River of 28 m³/s that comes into its cell where the one above left it 9 m lower: bed deeper by more than its highest drop (2) | | 1,965 columns, up to 5 | 0 |
| Stream on a mountainside as steep as itself (241 blocks over 600): water pouring over | 2 places, 13 blocks each | 2 places, 4 and 3 blocks, at corners of drops | 0 |
| the same: steps of over three blocks beside it | 940 | 1,031; seen from the river the mountainside looks as before | none new |

At the gorge the pool could also end before the low land, with its lip farther upstream. Then nothing pours over, but 893 columns of the bed lie more than
one drop deeper in the rock, so we left the lip where it is. In the third river the water stands two blocks lower and two deep instead of one, because it no
longer steps up at the edge of its cell; farther down, at the sea's level, the large river's
bed was as deep before and only moved by up to four blocks (0.3 blocks deeper on average). We also tried to limit how deep the bed lies under the land beside it (99 % of the columns by no more than three blocks deeper than before). No form with pools can keep that, because a pool
stands at the level of its lower end: at the four places it became 11, 2, 2 and 0 blocks deeper.

How far these counts can be trusted: a pool dug 20 blocks too deep on purpose is found in all 44 pools of the four places, one dug 10 blocks too deep in 35 of
them. At the gorge and on the mountainside the drops are up to 14 and 13 blocks high, so there a bed ten blocks too deep can still pass. All counts are of the
state before the later hill stage of preview 40, which changes the ground beside rivers as well; they have not been repeated on it.

The 1.5 widths, the unevenness, the heights and the two shares of the width by which a lip stands back, and how high a bank is built up, are our own choice. From a search summary, the pages not opened: steps and pools are described for
channels of 3 to 8 % (Montgomery and Buffington 1997) up to 20 or 30 m wide (Church 1992); for wide rivers as steep as this we found no
measured spacing. Worlds of one block to the metre are left out: there two blocks are any riffle. Older worlds keep the rivers they have. The build checks the
drops, pools and banks on made-up rivers (`steepWaterCheck`), and their lips (`steepLipsCheck`).

## Bed material: the Shields criterion and downstream fining

The median grain size of the bed (D50) is the size that the bankfull flow can only just move. This is the mobile
armour of gravel-bed rivers (Parker et al. 2007):

`τ* = ρ g H S / ((ρs − ρ) g D50) = 0.045`, so `D50 = H S / (1.65 · 0.045)`

Here `S` is the water-surface slope, averaged over ten channel widths, and `H` the depth a flood fills the channel to: the
normal depth (Manning's equation, see [[Rivers and Lakes]]) of 3 times the mean discharge in a large river and up to 12 times in a
brook. It is not the depth the channel is drawn with, which is several times larger so that a river holds a block of water. Until
December 2026 the drawn depth was used, and wide rivers got beds of boulders on slopes that carry gravel and cobbles:

| River | Slope | Depth drawn / in flood | D50 before | D50 now |
|---|---|---|---|---|
| 600 m³/s, 336 m wide | 2% | 17.8 / 2.8 m | 1.5 m (the most allowed) | 0.61 m |
| 600 m³/s, 336 m wide | 0.7% | 17.8 / 3.6 m | 1.5 m (the most allowed) | 0.34 m |
| 600 m³/s, 336 m wide | 0.2% | 17.8 / 4.8 m | 0.48 m | 0.13 m |
| 600 m³/s, 336 m wide | 0.05% | 17.8 / 6.5 m | 0.12 m | 0.044 m |
| 100 m³/s, 80 m wide | 1% | 7.9 / 2.4 m | 1.0 m | 0.31 m |
| 10 m³/s, 25 m wide | 3% | 2.8 / 1.4 m | 0.82 m | 0.39 m |
| 1 m³/s, 8 m wide | 5% | 1.0 / 0.8 m | 0.43 m | 0.33 m |

As a river grows and its slope falls downstream, its bed fines. On slopes over about 0.8% the threshold rises as `0.15 S^0.25` (Lamb, Dietrich and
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
| 256 mm and up | boulders | cobblestone, mossy cobblestone, stone, andesite; stones of a block and more stand out (below) |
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

## Large stones

Stones of about a block and more lie on the bed one by one; smaller ones show in its material only. They used to be one and the
same cross of columns, one to three blocks high, whatever the world's scale and the river's grain.

- **How many.** River gravel is close to log-normal in size, with a D84 of about twice its D50 (a standard deviation of ln D of
  0.70). A pebble count (Wolman 1954) picks stones by the area they cover, so the share of the bed under stones of a block and more is the
  upper tail of that distribution:

  | D50 | 3.75 m a block (scale 8) | 7.5 m (scale 4) | 15 m (scale 2) |
  |---|---|---|---|
  | 0.5 m | 0.2% | 0.005% | none |
  | 1.0 m | 2.9% | 0.2% | 0.005% |
  | 1.5 m | 9.4% | 1.0% | 0.05% |

  The number of stones follows by dividing by the area of each, and each one's size is drawn from the same tail. The smallest laid is
  0.8 blocks across.
- **Shape.** The axes are as 1 : 0.8 : 0.55 (Zingg 1935 for the classes of shapes; Domokos and others 2020 for the shape rock breaks
  into). A stone lies on its broad side with the long axis across the current (Johansson 1976), a third of its height sunk in the bed. It is
  rounded off with stairs and slabs and made of one rock: the one under the river there, or one from further up. It stands
  0.46 times its middle axis high, so it reaches the surface only if it is more than twice as wide as the water is deep.
  No column stands more than a block over the ones beside it.
- **Clusters.** The largest stone stops others against its upstream side, and a tail of gravel two and a half widths long
  tapers off in its lee (Brayshaw 1984). Clusters tend to the spacing at which they brake the flow most
  (Hassan and Reid 1990), reported as about 20 times their height: one to every 8 by 8 blocks here, for stones a block or two in size. A third of the stones lie alone.
- **Lag.** Where glacial till or a cliff feeds the river, it is left with boulders its flow cannot move. In the rivers of
  Fennoscandia the size and number of boulders follow the till beside them, not the slope or the flow, and stones over the D84 stay
  where they are in any flood (Mason and Polvi 2023). Blocks fallen from a hillside lie until they are worn down (Shobe, Tucker and Anderson
  2016). In a bed of cobbles or coarser, inside the former ice (15% of the bed) or under rockfall ([[Terrain and Scales]]: 10 to 35% by
  zone), boulders with a D50 of 1.2 m are added, all larger than twice the bed's own D50. The shares and the 1.2 m are our own choice.
  At 3.75 m a block that is about one stone of a block and more on 200 columns.

- **Boulders in fast water.** A river that runs over about 2 m/s at the surface of its main thread (1.4 m/s averaged over its section at mean
  flow) carries off all but its largest stones, and those gather where rapids form: below a drop, below the mouth of a tributary whose floods
  bring them, where the river narrows, and against the outer bank of a bend (Leopold 1969; Magirl, Webb and Griffiths 2005). There
  they lie in patches of a dozen or two blocks on 40% of the bed, with a D50 of 1.2 m, and open water between the patches. A calm river has none.
  The world draws channels several times deeper than the real river runs, so that they hold a block of water. A real boulder of 3 m
  would stand out of a real rapid but be lost in the drawn one, so these stones lie on low heaps that come up nine tenths of the
  drawn depth. A stone breaks the surface if it would in water a tenth as deep. The speed, the 40% and the size of the patches are our own choice.

The banks get single stones by the same rule, as many as the bed beside them has room for.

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
- Brayshaw, A. C. (1984). Characteristics and origin of cluster bedforms in coarse-grained alluvial channels. In *Sedimentology of
  Gravels and Conglomerates*, CSPG Memoir 10, 77–85.
- Beck, S. M. (1988). *Computer-simulated deformation of meandering river patterns*. PhD thesis, University of
  Minnesota.
- Chin, A. (1999). The morphologic structure of step-pools in mountain streams. *Geomorphology*, 27, 191–204.
- Domokos, G., Jerolmack, D. J., Kun, F., & Török, J. (2020). Plato's cube and the natural geometry of fragmentation. *PNAS*, 117(31),
  18178–18185.
- Gilbert, G. K. (1907). *Rate of recession of Niagara Falls*. USGS Bulletin 306.
- Hassan, M. A., & Reid, I. (1990). The influence of microform bed roughness elements on flow and sediment transport in gravel bed
  rivers. *Earth Surface Processes and Landforms*, 15(8), 739–750.
- Ikeda, S., Parker, G., & Sawai, K. (1981). Bend theory of river meanders. Part 1. *Journal of Fluid Mechanics*,
  112, 363–377.
- Johansson, C. E. (1976). Structural studies of frictional sediments. *Geografiska Annaler*, 58A, 201–301.
- Johannesson, H., & Parker, G. (1989). Linear theory of river meanders. In *River Meandering*, AGU Water Resources
  Monograph 12, 181–213.
- Lamb, M. P., Dietrich, W. E., & Venditti, J. G. (2008). Is the critical Shields stress for incipient sediment
  motion dependent on channel-bed slope? *JGR Earth Surface*, 113, F02008.
- Keller, E. A., & Melhorn, W. N. (1978). Rhythmic spacing and origin of pools and riffles. *GSA Bulletin*, 89,
  723–730.
- Lamb, M. P., Nittrouer, J. A., Mohrig, D., & Shaw, J. (2012). Backwater and river plume controls on scour upstream
  of river mouths. *JGR Earth Surface*, 117, F01002.
- Lapotre, M. G. A., & Lamb, M. P. (2015). Hydraulics of floods upstream of horseshoe canyons and waterfalls. *JGR Earth Surface*, 120,
  1227–1250.
- Leopold, L. B. (1969). *The rapids and the pools: Grand Canyon*. USGS Professional Paper 669-D. https://pubs.usgs.gov/publication/pp669D
- Leopold, L. B., Wolman, M. G., & Miller, J. P. (1964). *Fluvial Processes in Geomorphology*. Freeman.
- Li, Z., & Garcia, M. H. (2021). pyRiverBed: a Python framework to generate synthetic riverbed topography for
  constant-width meandering rivers. *Computers & Geosciences*, 152, 104755.
- Magirl, C. S., Webb, R. H., & Griffiths, P. G. (2005). Changes in the water surface profile of the Colorado River in Grand Canyon,
  Arizona, between 1923 and 2000. *Water Resources Research*, 41, W05021.
- Mason, R. J., & Polvi, L. E. (2023). Unravelling fluvial versus glacial legacy controls on boulder-bed river geomorphology for
  semi-alluvial rivers in Fennoscandia. *Earth Surface Processes and Landforms*, 48, 2900–2919.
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
- Shobe, C. M., Tucker, G. E., & Anderson, R. S. (2016). Hillslope-derived blocks retard river incision. *Geophysical Research
  Letters*, 43, 5070–5078.
- Wolman, M. G. (1954). A method of sampling coarse river-bed material. *Transactions AGU*, 35(6), 951–956.
- Zingg, T. (1935). Beitrag zur Schotteranalyse. *Schweizerische Mineralogische und Petrographische Mitteilungen*, 15, 39–140.
