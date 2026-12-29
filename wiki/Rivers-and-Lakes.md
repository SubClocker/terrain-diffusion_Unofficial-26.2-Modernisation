# Rivers and Lakes

Rivers in a Terrain Diffusion world are not painted on with noise. They follow a **drainage network** worked out from
the model's terrain and climate: rain falls, runs downhill, gathers into streams and tributaries, and reaches the sea
in a delta or an estuary. Hollows with no way out fill into lakes, and in dry country they end in salt pans.

This page describes rivers as **new worlds** make them (terrain version 4). Older worlds keep the rivers they were
created with; see [Terrain versions](#rivers-in-older-worlds).

Contents:
- [At a glance](#at-a-glance)
- [Switching rivers off](#switching-rivers-off)
- [The drainage network](#the-drainage-network)
- [Where a river runs](#where-a-river-runs)
- [How big rivers get](#how-big-rivers-get)
- [The shape of the channel](#the-shape-of-the-channel)
- [Confluences](#confluences)
- [River mouths: deltas and estuaries](#river-mouths-deltas-and-estuaries)
- [Lakes and salt pans](#lakes-and-salt-pans)
- [Riverbeds and bed materials](#riverbeds-and-bed-materials)
- [Rocks, driftwood and plants](#rocks-driftwood-and-plants)
- [The river current](#the-river-current)
- [Wakes behind rocks, piers and walls](#wakes-behind-rocks-piers-and-walls)
- [Trees and riverside forest](#trees-and-riverside-forest)
- [Seeing rivers on the map](#seeing-rivers-on-the-map)
- [Rivers in older worlds](#rivers-in-older-worlds)
- [Known limitations](#known-limitations)

Related pages: [[Terrain and Scales]] · [[Geology]] · [[Ground Decorations]] · [[Biome Selection]]

---

## At a glance

- Streams start well up their valleys and run down side valleys into tributaries, which feed main rivers that
  **widen at every confluence**. The largest are hundreds of metres to kilometres across.
- A river carries the water of its **whole basin, up to 4000 km upstream**.
- Rivers **meander** on flat valley floors, **braid** where they are steep for their size, and have **pools, riffles,
  point bars and gravel bars**.
- Where a ridge bars a river's only way on, it **cuts a gorge through it** (a water gap).
- Rivers reach the sea in a **delta** or an **estuary**; nearly every river reaches the sea, directly or through
  another river.
- Closed hollows fill **to their rim** as lakes; closed basins in truly arid country end in **salt pans**.
- Beds are **dressed by current and depth**: cobbles in fast water, gravel, then sand, mud and clay in the slow
  shallows, with damp banks, boulders, driftwood and water plants that follow the climate.
- Flowing water has a **current** that carries swimmers, boats, items and mobs downstream. Lakes are still.

## Switching rivers off

**Rivers & lakes** is an on/off switch in **Terrain Settings** on the world creation screen (see
[[Terrain and Scales]]). It is on by default and cannot be changed after the world is created.

Off means: no river or lake is carved, no river water is placed, there is no current, and the biome classifier puts no
riverside forest strips along them. Only the sea remains. Closed dry basins still get their salt flats, which follow the
climate, not the rivers.

## The drainage network

The network is solved on a coarse grid of **drainage cells 7.68 km across** (256 model pixels; 256 x scale blocks).

1. **Valley floors.** Each cell's valley floor is taken as the low end (5th percentile) of the model's elevation in
   it. Cells whose mean elevation is below sea level are the sea.
2. **Filling hollows.** A priority flood from the sea fills every closed hollow to the level where it spills, and
   gives every land cell one cell it drains into, so all water finds a way down. Water moves only to the four
   neighbours sharing an edge (never diagonally across a corner, which might be a ridge).
3. **Choosing the way.** On open slopes water takes the steepest way down. Across a filled hollow it takes the
   cheapest way to the outlet along the lowest valley floors, as real rivers thread a basin along its valleys. A little
   fixed roughness, scaled by local relief, is added to the surface so streams converge into trunk valleys instead of
   running down parallel lines.
4. **Runoff.** Each cell adds water from its own climate: precipitation minus evaporation from plants and soil
   (the Budyko curve in Fu's form), with potential evaporation from temperature
   (`max(60, 350 + 45 x T)` mm per year, T in °C).
5. **Losses.** Rivers crossing truly dry country lose a little water to their bed in each cell (at most 7% per cell,
   so a river can still cross a desert and reach the sea, like the Nile or the Colorado). Lakes lose water to open
   evaporation; a basin whose evaporation beats its inflow never spills and becomes **endorheic** (closed). Only basins
   in truly arid country (potential evaporation more than three times precipitation) close up this way.
6. **Discharge.** Water is added up downstream. In new worlds a cell's discharge counts its whole basin up to 4000 km
   upstream, however many regions the basin spans.
7. **Which streams are drawn.** A stream is drawn as a river from a discharge of **2.5 m³/s** (a catchment of about
   a hundred km² in a wet climate). Once a river, it stays a river all the way to the sea or to its closed basin, even
   where a lake's evaporation or a dry stretch takes its discharge below the threshold again.

Every value depends only on the seed and the cell, never on which chunk asked first, so rivers are identical whichever
way you explore.

## Where a river runs

The drainage network says which cell drains into which. Inside each cell the river's actual course is found on a finer
grid (one sample every 240 m), then laid onto the finished 30 m terrain.

- **Along the valley floor.** Each step of a course costs more the higher it lies above the cell's lowest ground
  (double at 15 m above), so rivers keep to valley bottoms.
- **The water never runs uphill.** Inside a cell the water surface only goes down. A river cuts at most 20 m into a
  sill across its valley. Behind a higher sill the water rises into a **lake** until it spills over, and the river goes
  on from the outlet.
- **Round, not through.** A river only takes ways along which its water never has to rise, so it goes round a ridge
  rather than through it. If the ridge blocks the way the network chose, the river leaves its valley where the rim is
  lowest, into the valley of a lower river beside it or the sea.
- **Water gaps.** Where no way round exists, a river **cuts a gorge through the ridge** rather than ending in a lake
  and rising again beyond. The cut can be up to 400 m deep, with pools of at most 20 m on the way, and the drop is
  spread through the gap as rapids. Rivers that do start again beyond a ridge rise small, from springs.
- **Level across the edges.** The map is worked out in cells of 7.7 km. A river that leaves one of them through a gorge stands on
  both sides of the edge at the level it came with. In worlds made before rivers fell from pool to pool ([[Riverbeds]]) the
  next cell started it at the height of the ground there, and its water went up a step at the edge: at three of 363 crossings on
  recorded ground, by 2, 9 and 40 m (`edgeLevelsCheck`). A fourth, of 72 m in high mountains, is still there: that river cuts through a ridge
  inside the cell, not at its edge.
- **On the finished ground.** Each course is then moved sideways onto the lowest ground of the 30 m terrain within
  reach (moving costs 1.5 m of height per 100 m, so it keeps its line unless the floor is clearly lower), smoothed so
  it swings rather than steps, and cut a little into the valley floor (1.5 to 6 m, more for bigger rivers).
- **A graded profile.** Along its final course the river's water follows a graded profile, neither the lowest nor the
  highest line through the bumps of the ground: see [The long profile](#the-long-profile).
- **Meanders.** Where the valley floor is flat, the river meanders across it. With `worldgen.river_meanders` on (the
  default) see [Meander belts and oxbow lakes](#meander-belts-and-oxbow-lakes); with it off, the river swings about one
  channel width each way (80 to 350 m), at a wavelength of about fourteen channel widths (600 m to 4 km). Steeper
  ground straightens it.
- **Cell crossings.** Where a river passes from one drainage cell into the next, it crosses the shared edge at the
  lowest stretch of that edge and runs straight across it for a short way, so both cells carve it the same. Within
  about 300 m of such a crossing the bed has less detail. The river keeps its full width through the crossing (both
  cells size it the same way), and the bends either side open out into it rather than turning on the edge.

## Meander belts and oxbow lakes

Alluvial rivers (wide enough, gentle enough to keep a single channel, on a valley floor, above the sea) get their
course from a **meander-migration model**, a Java implementation of the method of
[meanderpy](https://github.com/zsylvester/meanderpy) (Z. Sylvester; Howard and Knutson 1984; Sylvester et al. 2019):

- The river's planned course is the starting centre line, nudged slightly sideways. At each step every point of the
  centre line moves sideways at a rate set by the curvature there and, more strongly, by the curvature upstream (an
  exponentially weighted average over a friction length of a few channel widths). Bends grow, skew downstream and
  migrate down the valley; the line is resampled to an even spacing after each step.
- Where a loop's neck closes (two stretches come within about 1.25 channel widths), the loop is **cut off** and left
  as an **oxbow lake** of still water at the river's level. Older oxbows are narrower and shallower, filling in towards
  a marsh.
- The run stops once most of the reach has matured to a sinuosity between about 1.35 and 1.75, then runs on a while,
  so the belt holds bends of all ages.
- **Size:** the model works in channel widths, so the meander wavelength stays near 10 to 14 widths and bends have a
  radius of about 2 to 3 widths: bigger rivers swing in wider, longer bends. The channel's width follows its discharge
  only, so it stays steady along the reach (no widening and narrowing from bend to bend).
- **Kept to the valley floor:** no point of the centre line may leave the band of low ground the river was planned on
  or move more than five channel widths from the planned course, so meanders never climb valley walls. The water level
  follows each point's place along the planned course, so it only falls downstream. Bedrock canyons, mountain torrents,
  braided reaches and deltas keep their own forms.
- **No bend tighter than real ones.** Once a river's width is final, any bend that turns on a radius under 2.3 channel
  widths is opened out (see [Bends](#bends)).
- **Fixed ends:** a reach's ends stay where the drainage network put them, so it joins the next cell and its
  tributaries exactly, and the result is the same whichever chunks are generated first. Every reach is simulated from
  the world seed and its own ends.
- **On the ground:** the inner banks of bends carry point bars (shoals of sand and gravel), and on gentle rivers the
  floodplain inside a bend shows **scroll bars**, low ridges and swales parallel to the bank left as the river migrated.

`worldgen.river_meanders=false` in `config/terrain-diffusion-mc.properties` keeps the earlier, simpler planform for
chunks generated from then on (changing it in an existing world leaves seams along rivers).

## Bends

Rivers do not turn on a radius much smaller than two to three times their width: the median of real bends is 2.7 widths
(Leopold and Wolman 1960), and bends migrate fastest near 2 to 3 widths and stop tightening below that (Hickin and
Nanson 1975). The course of a river is laid down before its final width is known, so a narrow valley floor or a detour
round a spur could leave a wide river turning on less than its own half width: the inner bank then folds into a cusp and
the channel swells into a round pool.

- **Opening out.** Every river at least 12 m wide is checked over half a width either side of each point. Where the
  radius is under 2.3 widths, the centre line is relaxed by **curve shortening** (each point moves towards the middle of
  its neighbours in proportion to the excess curvature) until no such bend is left. Where it leaves the straight crossing
  of a cell's edge it turns on an arc of that radius (the shortest way with bounded curvature, Dubins 1957).
- **Cut-offs.** Where two limbs of a loop come within 1.6 channel widths of each other, the loop is cut off at its neck.
- **Even width.** The channel keeps the width its discharge and banks give it right through the bend.
- **Corridors stay.** The straight crossing of a cell edge never moves, so both cells still carve it alike. Rivers and
  streams that ended on a bend that moved are carried along to it.

## The long profile

The water of a river never rises downstream, but the ground it runs over does, at every bump. A profile that is always
cut through the bumps follows the lowest ground met so far: one hollow lowers the river for kilometres below it, and it
runs through flat country in a trench 10 to 20 blocks deep. A real river wears down the sills and fills the hollows.

The game works this out by **quantile carving** (Schwanghart and Scherler 2017, `quantcarve` in TopoToolbox): of all
profiles that never rise downstream, the one with the least tilted absolute deviation from the ground. About a third of
the ground along a large river then lies below its bank and is filled, the rest is cut. The profile is found by isotonic
quantile regression (pooling adjacent violators) and smoothed over a few channel widths.

- **How much is filled.** Up to one bankfull depth, at most 10 m, as rivers build their beds before they change course
  (Mohrig and others 2000). A deeper hollow still lowers the river, or holds a lake.
- **No beads on the river.** A hollow no wider than about twice the river does not become a pool of its own: rivers from
  20 m wide on have filled it (up to 20 m deep), smaller ones cut through its sill where that takes no more than they cut
  by themselves (4 m and a quarter of their width, at most 10 m). Hollows of up to four native pixels on a stream are cut
  through too.
- **By size.** Streams narrower than 10 m still follow the lowest ground; rivers from 24 m on take the full profile.
- **An exit a little higher than the entry.** The levels where a river enters and leaves a cell are found one by one on the
  model's uneven ground, and the exit can come out some metres above the entry. Up to 25 m the river keeps to its valley
  and runs level towards the exit. (Before, it was laid straight over the plain beside the valley and cut a trench 10 to
  20 blocks deep into it.)
- **The evenest way down.** The smoothed profile is not yet the river's level: it is the middle of a band the river may take, down to
  its usual cut into the valley floor once more below it (1.5 to 6 m, more for bigger rivers) and up to half of that above it
  where the banks are high enough. Through this band the river is laid as a taut string (Davies and Kovac 2001): the shortest
  line, so nowhere steeper than the ground makes it. A big river wears its bed even; what falls remain are where the land falls.
- **Steep water.** Where the evenest way still falls by a block and more within the river's own width, the river does not run down it in
  sills of one block but falls from pool to pool ([[Riverbeds]], "Steep water"). Only in worlds made from this version on.
- **What holds.** The levels at the cell edges, in lakes, at the sea and at the mouth of a tributary that comes in lower. The
  level at a cell edge is found with the same string along 960 m of ground on either side of it, so both cells find the same.
  Within some ten widths above such a level the river may cut twice as deep. Until December 2026 the edge took the level of the ground
  there, and rivers of any size came up from it at 2 %: large rivers had a flight of steps at most cell edges and by the sea.
- **Before and after.** Ten rivers of over 100 m³/s in four test worlds, the steepest stretch of each measured over one width:
  2.2 % before and 0.5 % now (median), 3.6 % and 1.4 % (90th percentile), on a mean slope of 0.26 %. The four of them that reach
  the sea within the cell keep under 0.9 % (up to 5 % before). Real rivers of that size have 0.01 to 0.5 % near the sea. The slope
  at which rivers begin to braid, `S = 0.0125 Q^-0.44` (Leopold and Wolman 1957, in m³/s, `Q` the bankfull flow, here three times
  the mean), is 0.05 to 0.1 % for them.
- **Tributaries of a river that filled its plain.** Their last stretch is backed up to the river's level, as in valleys
  blocked by a river's own deposits.

## How big rivers get

Channel width and depth follow hydraulic geometry laws of real rivers, scaled up so they show in blocks.

- **Width (bankfull):** `W = 8 x Q^0.5` metres up to 100 m³/s, and `W = 8 x Q^0.5 x (Q/100)^0.15` above, so wide
  lowland rivers keep spreading as tributaries join. The banks change it: 0.6 times as wide between firm clay and roots,
  up to 2.2 times in loose sand, gravel or bare ground, and shallower to match. A figure to hold it against: over 5,269
  reaches in the United States the width at each gauge's median flow is `7.09 x Q^0.42` (R² 0.61, all kinds of bed
  together; Chang and others 2023, [arXiv:2312.11476](https://arxiv.org/abs/2312.11476), table 9). That is the ordinary flow, not the bankfull one this law gives, so it does not test the law; a
  comparison with measured bankfull widths of rivers in sand and gravel is still to be made.
- **Depth at the centre line:** `D = Q^0.45` metres at scales 1 to 8. That is two to four times what real rivers of that flow have, on purpose:
  at scale 8 a block is 3.75 m, and a river of 40 m³/s with its true depth would be half a block deep. Outer bends are scoured to
  about one and a half times to twice that again (Beck 1988, see the bed below), as real ones are. Below sea level the world's heights are squeezed,
  so a number such as −250 m in the height data under a large river near its mouth stands for 14 blocks of water, which are about 50 m of its bed.
  In a 1:1 world (1 block = 1 metre) rivers have their true depth instead, `0.4 x Q^0.4` metres on average over the width and a sixth more in the
  middle, and nothing below sea level is squeezed. That law for the true depth is general knowledge: no source was opened for it.
- **Valley:** the ground beside the channel is reshaped out to where the valley's sides meet it, at most 420 m (see
  [Flood plain and valley sides](#flood-plain-and-valley-sides)).

| Discharge (m³/s) | Width (m) | Depth (m) | Width at scale 2 (blocks) | Width at scale 8 (blocks) | Depth at scale 8 (blocks) |
|---|---|---|---|---|---|
| 2.5 (smallest drawn) | 13 | 1.5 | 1 | 3 | 0.4 |
| 10 | 25 | 2.8 | 2 | 7 | 0.8 |
| 40 | 51 | 5.3 | 3 | 14 | 1.4 |
| 100 | 80 | 7.9 | 5 | 21 | 2.1 |
| 200 | 126 | 10.9 | 8 | 33 | 2.9 |
| 500 | 228 | 16.4 | 15 | 61 | 4.4 |
| 1000 | 357 | 22.4 | 24 | 95 | 6.0 |
| 5000 | 1017 | 46.2 | 68 | 271 | 12.3 |

Whatever the numbers round to, **every channel is at least two blocks wide and holds at least one block of water**, so
no column of ground is left standing across a river where its level steps down a block. Depths under the sea are squeezed when
heights become blocks, so that the oceans fit into the world (the first block is 7 m, the next 9 m); the bed of a river is not:
at sea level too it is as many blocks deep as its depth in metres makes at the world's scale. A strip one block wide
beside each bank is one block deep there, so that who swims can wade out, and the bar where the channel runs out over the sea bed stays a block under
the water. (Worlds made before keep the single block at sea level that their rivers have, except in a new delta: no step in a bed where new land
meets old.)

## The shape of the channel

- **Bends.** The deepest line of the channel swings towards the **outer bank** of a bend (by up to 0.4 of the half
  width in the tightest bends), where the bank is cut steep. The inner side flattens into a long **point bar**, which
  in tight bends of channels wider than five blocks rises out of the water near the inner bank.
- **Pools and riffles.** Along the river the depth varies from about 0.65 to 1.6 times its mean, deeper in bends,
  shallower between, repeating about every six channel widths.
- **Braided reaches.** Where a river is steep for its size (more than about 1.5 times the critical slope
  `0.0125 x Q^-0.44`, Leopold and Wolman's braiding threshold), carries at least 15 m³/s, and is not too steep
  (braiding fades out between slopes of 2% and 4%), it spreads into a braided reach: up to 2.5 times as wide and half
  as deep, with **gravel bars** elongated down the river. Bars are whole shapes, at least about 4 blocks wide and 15
  long, only in channels more than eight blocks wide, and always leave a winding **main thread** open. Floods build
  them, so they reach a fifth of the drawn depth over the water at most: their edges and low parts lie level with it and
  only the middle of a high one stands a block above. Braiding comes and goes in stretches. Single stones stand in the
  water only where it runs fast ([[Riverbeds]]).
- **Bed texture.** The bed has a slight roughness of its own, but never rises out of the water: where the channel
  holds water it is at least half a block deep.
- **Banks.** The bank at the water's edge rises from half a block to a block above the water and varies along the river.
- **Natural levees.** Where the land beside the river lies lower than its water, the river builds a natural levee that
  slopes gently away, never a wall. The ground next to every channel reaches at least the water's surface, so water
  never spills out sideways (the open sea is never walled off from a river, though).
- **No river below the sea.** A river crossing low ground below sea level (a marsh, a lagoon, a dip) runs on across
  it at sea level to the open sea, instead of stopping at the first patch of low ground. A river's banks never raise
  the sea floor into land.

## Flood plain and valley sides

Where a river lies below the ground beside it, it lies in a valley, not in a trench:

- **Flood plain.** Beyond the bank the river keeps a strip of almost level ground. Its width follows Rosgen's (1994)
  entrenchment ratio (the width flooded at twice bankfull depth over the channel's width): 3 on the gentlest rivers, 2.2
  at a slope of 2 %, 1.4 at 4 % and 1.15 above 8 %. It is wide inside a bend and narrow outside it, where the river runs
  against the side of its valley.
- **Valley sides** then climb at the angle their material holds: about 15 degrees in soft sediment, 27 in sandstone and
  volcanic rock, 29 to 31 in granite and limestone. Only where the land beyond climbs faster than that does the side
  steepen, up to 2.4 times. The foot is concave and the shoulder rounded.
- **Its own small valley only.** The ground beside a river is cut at most as deep as the river itself has cut into the
  ground under its course, plus 4 m and a quarter of its width (at most 20 m more). A stream under a mountain side
  therefore grades its own bank and leaves the mountain standing; it never opens a gorge into it.
- **No walls beside the water.** Where that limit leaves ground standing over the water, it does not stand as one wall:
  it climbs from the water's edge at 1.2 times the slope of its valley's side there (steeper outside a bend, and in rock
  than in sediment), and steeper again from some 30 m out, so only the bank is laid back and not the mountain. The
  reshaped strip does not end in a wall either: it climbs to the ground beyond at that slope, and in ledges of about two
  blocks where it is too narrow for that. (The figures 1.2 and 30 m are a choice of this mod.)
- **Below a waterfall** the gorge is as wide at its foot as the fall and 2.5 to 6.5 blocks more on each side, by its
  discharge, and opens downstream in a V. In layered rock (sandstone, limestone, volcanic), where a hard bed is worn away
  from under, a larger fall stands before a wider headwall. (The widths are a choice of this mod.)
- **Terraces.** On some stretches the sides climb in old flood plains, treads with a short riser between.
- **Bluffs** therefore stand only where a river really cuts into a slope, mostly outside its bends.
- **Low ground** by a river that filled a hollow is raised to the flood plain, which falls away in a natural levee of 8 %.
  Beside the sea it comes down to the shore with the ground: ground 1 m over the sea is raised to 4 m at most, ground at
  3 m to 8 m, but for the bank that holds the water. (The figures are a choice of this mod.)
- **Rivers near each other** (a confluence, an oxbow, a stream on a river's flood plain) each carve and fill as they
  would alone; the lower cut wins.

## Small streams

The streams of the denser network (relief version 7) are traced down the 30 m terrain pixel by pixel, so as traced
they run in straight lines between pixel centres, turning only by 45 degrees. Before they are carved:

- **Down the valley floor.** The course is resampled every few metres and each point moves across the stream, by up to
  three quarters of a pixel, to the lowest ground of the smooth (bicubic) terrain there, the thalweg, paying a little
  for each metre it moves. The moves are smoothed along the stream so the line does not jitter.
- **Wandering like a real stream.** About that line the stream wanders by the **disturbed periodic model** of Ferguson
  (1976): its direction is a damped second-order autoregressive series of the distance down the stream,
  `θ_k = b1 θ_{k−1} + b2 θ_{k−2} + ε_k`, `b1 = 2h cos(2π Δs / λ)`, `b2 = −h²`, `h = exp(−Δs / λ)`, driven by noise
  hashed from the world seed and position. With no damping this is the sine-generated curve of Langbein and Leopold
  (1966), the same form the rivers' Kinoshita meanders use; the damping and the noise make the bends irregular, as on
  real small streams. The wavelength `λ` is about twelve channel widths, at least 80 m (twelve widths of the narrowest
  channel that can be drawn, two blocks at scale 8), and grows and shrinks by half along the stream, so no two bends
  are alike. How much it wanders varies along it too, and follows the slope: sinuosity `K = 1 + 0.45 / (1 + S / 0.015)`, from about 1.45 on gentle ground to nearly straight on steep ground
  (Rosgen 1994: steep A and B channels are straight, gentle C and E channels sinuous), and the angle's spread is
  `σθ = √(2 ln K)` (Langbein and Leopold 1966). The stream only moves onto ground that holds its water and is no more
  than 2 m above it, and keeps clear of the cell's edges, so the crossings both cells carve stay where they are.
- **Bend by bend, in new worlds.** Worlds made from preview 39 on take the course found this way as a guide only, and lay
  the stream about it one bend after another. Each half bend is a piece of the sine-generated curve with a length and a
  greatest angle of its own, from the sinuosity the slope allows. The bends come in groups: lively stretches change with
  calm ones every few waves, and now and then the stream runs straight between two bends for three to five widths. The
  shortest wave is 20 blocks, so that the bends of a brook one block wide look round. A stream moves only where the
  ground stays as high as under its guide (1.5 m either way at scale 8), and at most half the way to its neighbour or
  to another stretch of itself. Where two still come too near, both swing less until they do not. Older worlds keep the
  courses they have (`feature_versions` key `brooks`).
- **Through shallow ponds, in worlds made after preview 39.** A brook that comes to a small pond ends at its shore, and the
  one that flows out begins on the other side. The pond between them stands in blocks only where it is about a block deep;
  many are shallower, and there the brook used to end at dry ground and begin again some hundred blocks further on. Now a channel
  leads through: from where the water comes in to where it goes out, over the deepest ground, in the bends of a stream on
  level land. Where several brooks come in, the smaller ones join the largest. Where the pond is deep enough to stand by
  itself there is no channel. Older worlds keep their dry stretches, so that no edge runs through a pond half explored
  (`feature_versions` key `brooks`, 2 in new worlds).
- **How the bends were checked** (scale 8, 3.75 m a block). *Real ground* here is 30 m ground from the terrain model,
  recorded in three test worlds, in cells of 7.7 km. *Made-up ground* is plain noise, without the model; it was used
  where more places were wanted than are recorded.
  - Older worlds, real ground: with the bends off, 504 of 504 checksums are the same as before the bends were added.
    They cover the courses, widths and levels, and the ground, water, bed and current as carved, on 18 cells, 14 of
    them with rivers or streams.
  - New worlds, real ground: on 32 cells, 27 of them with streams, the streams are 975 km long instead of 838 km.
    Measured over stretches of 300 m, a stream is 1.34 times as long as the straight line instead of 1.16 times.
  - Beside rivers: a stream that swings might leave the bed of the river it runs along, and stand above it. On the 32
    real cells (14 where a stream touches a river) and on 28 made-up ones (19) no column of stream water stands two or
    more blocks above river water directly beside it, with the bends or without. One block above it: 12 columns without
    and 11 with the bends on real ground, 4 and 6 on made-up ground.
  - What this leaves open: around most of the real cells some neighbours were not recorded and were taken as sea, in
    both runs alike. Streams that would come in from there are missing from these figures.
- **No square corners.** The courses of channels under 12 m wide are rounded at every turn sharper than 24 degrees with
  a quadratic curve cut from its sides (corner cutting, Chaikin 1974).
- **Meeting the river.** A tributary ends on its river's course, and the last stretch eases over to it.
- **Down the valley side.** A stream is laid on the ground as it was before the river's flood plain and valley sides were
  cut. Where it would run along beside the river and be left standing on a wall over the flood plain, it runs down the
  valley side and across the flood plain to the river instead.
- **Where a stream ends.** A stream runs through a hollow in a pond, or cuts through the sill beyond, up to 15 m deep. A
  deeper hollow with no room for a pond keeps the water that runs into it: the streams end there, in a pond 4 m deep at its
  lowest point, or in a small pool where not even that fits, and the water seeps away. The hollows are looked over
  again after each round, as draining a deep hollow leaves the smaller ones on its floor and sides on their own (before,
  a stream through one of those cut a trench of up to 75 m under the sill). A stream never just stops in the grass.
- **Hanging over a cut-down river.** A tributary's levels are routed on the ground it runs on, but the river it joins
  can afterwards be cut well below that ground (graded down to the sea, for example). A real tributary meets a trunk
  that cut down faster than it could with a knickpoint at the confluence: a hanging valley whose stream comes down the
  wall in falls and cascades (Wobus, Crosby and Whipple 2006; Crosby and others 2007). So a stream's water comes down
  to the river's level where they meet, and above that is held no higher than the river's level plus the distance up
  the stream (a slope of 1: a cascade of one-block steps). Where the gorge wall is steeper, the channel is cut as a
  notch through the rim. Before, the stream's last stretch kept its level over the gorge and the carver built banks up
  to hold it: a thin wall of stone with water between, standing out of the gorge's wall.
- **Never on built-up banks.** Water in a channel stands no more than 2 m above the lowest ground beside it, judged on
  the ground as carved as well as before carving. Where another channel's banks cut that ground down (a stream
  passing over the rim of a river's gorge), the water comes down with the ground instead of standing on banks built
  back up around it. Where the other channel's carving lies lower under the stream itself (its banks, or the wall of
  its gorge), the stream's water stays on it a block deep and runs on down to that channel, instead of stopping at the
  rim above a dry wall.

## Confluences

Where a tributary joins a river:

- the **point of land between them is worn down** to a low bar, flat by the water and rising into the banks, running
  back a few widths of the smaller of the two from the tip;
- the bed just below the junction is **scoured deeper** (up to 60% deeper) by the two currents;
- the tributary enters in a single channel: it does not braid over its last 250 m.

## River mouths: deltas and estuaries

Where a river reaches the open sea:

- **Deltas.** From about **40 m³/s** on, a river that ends in the open sea builds land at its mouth. How much, and of what
  shape, is not drawn by lot: it follows from three things at that mouth, the river's sand, the waves and the tide. See
  [How a delta grows](#how-a-delta-grows).
- **The older deltas** come back with `worldgen.river_deltas=false`: from 120 m³/s a small model after pyDeltaRCM (Liang,
  Voller and Paola 2015; Moodie et al. 2021), and from 40 m³/s on with `worldgen.river_deltas_rcm=false` one or two arms with a
  quarter of the water each. In both, chance decides whether a river has a delta (7 out of 10).
- **Worlds made before the new deltas** get them mouth by mouth. The first time the land at a river mouth is asked for, by the
  game or by the explorer, the mod looks whether a chunk within reach of its delta is already saved, or a settlement, port,
  monastery, castle, light or road. If so, that mouth keeps the form it had, for good: no edge runs through a delta that has
  been half explored, and no arm through a town. Otherwise it gets the new delta. The answers stand in the world's folder, in
  `terrain-diffusion/river_mouths.txt`; do not edit or delete that file. A new world has the new deltas everywhere and does
  not have the file.
- **Kept with the world.** To find the river that ends in a cell takes some seconds, to grow its delta some more. Both are
  worked out once and kept in `terrain-diffusion/deltas/` in the world's folder: a file of about 30 to 110 KB for each large
  mouth, and one small file for all the cells that might have had one and have none. A check number stands for what they were
  made from: the build of the mod, the world's settings and the drainage network about the mouth. If that no longer fits, or a
  file is damaged or gone, the delta is grown anew. A game that ends while a file is written leaves the older one. The folder
  may be deleted.
- **Estuaries.** Every other river mouth widens into an estuary: the channel funnels out to three times its width
  over its last kilometre or more (at least eight channel widths). A river is laid cell by cell, 7.7 km to a side, and the cell above
  the mouth's knows nothing of the mouth. In worlds made after preview 39b it therefore comes over the cell's edge as wide as it
  was, and widens only behind it, no faster than an estuary does at its steepest (from one to three times its width over a kilometre,
  or over eight channel widths where that is more). A river that has little way left behind the edge ends in a narrower mouth. In older worlds
  the two sides of such an edge do not fit: one river in 73 cells of real ground was 968 m wide on one side and 394 m on the other,
  with a wall about 80 blocks long and up to 18 blocks high (`feature_versions` key `brooks`, 3 in new worlds). The aim for the
  mended place was no step over two blocks along the edge that the ground beside the river does not have too (met), and no lone column
  standing two blocks off both its neighbours in the strip where there were eleven (missed: there is one; of all strips of that size
  and slope in the 64 tiles round it 3.4 % have at least one).
- **Tidal reaches wind.** Where a river has to run on over flat land at sea level to reach the open sea, it does so along
  a sine-generated curve (Langbein and Leopold 1966) about twelve widths long, each bend with a length and swing of its
  own, not in a straight line.
- **Pools behind the beach.** A stream that comes to a small hollow below sea level just before the coast, or to an inlet
  so narrow that the smoothed shoreline closes it, does not end there. It keeps a narrow channel open at sea level, no
  wider than the stream itself, down the lowest way through the strip of land before the sea. The strip may be up to
  600 m wide (less where it is higher) and 4 m high, or as high as the stream cuts down on a steep coast. Behind
  a higher or wider strip the stream ends in its pool. Water below sea level that reaches the sea, or is at least 960 m long
  (a lagoon), is a river's end like the sea itself, by the same test that beaches and mudflats use.
- **Outlets of lagoons.** Where low sand shuts a lagoon off from the sea on all sides, a river of 40 m³/s or more that ends in
  it keeps one outlet open. The water that comes in has to leave. The outlet runs where the strip is lowest over the whole
  width of the channel, so it keeps off the foot of a hill beside it where there is room. It is as wide as a river with the
  water of all the large rivers that end in the lagoon there. In the middle it is at least 6 m deep,
  two blocks at scale 8, and it goes down gently from the beds of the lagoon and the sea on both sides. It is a river like any
  other: it has a current down to the sea, pushes boats and swimmers, sounds, and is on the explorer's map. In the lagoon
  itself the water stands like the sea's. The strip may be 4 m high and count for up to 1,500 m, each metre of way counted
  once more for every metre of height; behind a higher or wider one the lagoon stays closed. (These limits are this mod's
  own.) In an older world an outlet comes only at mouths that may get a delta (see above).
- **Inland deltas.** A river of at least 15 m³/s that ends in a lake or on a salt pan sometimes (about one in three)
  spreads into braided threads fanning out over its last kilometre or so.
- Where a river still standing over the sea passes a small inlet that its channel cuts into, a bank as high as its water
  keeps it in. It flows out at its mouth only.
- At the mouth the water comes down smoothly to sea level over the last few channel widths, so the river meets the
  shore without a bank holding it up. The ground beside it may be cut less deep by the shore (8 m) than inland (about 23 m);
  in worlds made after preview 39b the one passes into the other over 100 m or half the river's width. Before, that change was a
  step, and a line one block wide ran straight across the valley's sides there.
- **Steep coasts.** A river held up behind a rise of the coast cuts down through it, at 0.8 % at most from the sea up,
  but never deeper than a river of its size cuts: about 2.5 m for 0.05 m³/s, 6 m for 1 m³/s, 13 m for 10 m³/s and 35 m
  for 100 m³/s. (This table is a choice of this mod: 1.5 to 6 m that its water lies below the ground anyway, and four times the depth of its
  channel.) What is left of the height it falls over its cliff, block by block or in a leap. Small streams on
  retreating rocky coasts do so too: they cannot keep pace with the cliff. In a model checked against real coasts such
  steps form mostly in catchments of less than about 0.5 to 6 km² (Limber and Barnard 2018).
- **Mouth bar.** Over its last three widths the channel shoals to 40 % of its depth, the depth at which the bar a
  river drops at its mouth stops growing (Edmonds and Slingerland 2007). Beyond the shore it fades into the sea bed over
  up to four widths and spreads to 1.8 times its width on the way, instead of ending in a trench.

### How a delta grows

*For preview 39.*

**The three forces.** River, waves and tide are the corners of Galloway's triangle, as Seybold, Andrade and Herrmann (2007)
describe it: a delta ruled by its river has many arms with a lobe at each, one ruled by waves a smooth shore of beaches bulging out
round one or two mouths, one ruled by the tide a funnel full of long islands. None is chosen. All three act at once, each as strong
as it is at that mouth, so most deltas are mixed, as on Earth.

- **The river's sand.** Its load follows from the basin above the mouth: `Qs = 0.02 · Q^0.31 · A^0.5 · R · max(T, 2)` kg/s, with
  the water Q (km³ a year), the area A (km²), the height R of the highest ground in it (km) and the mean temperature T (°C). This
  is the form of the equation as in the program HydroTrend; the constants are from general knowledge. 15 % of the load is taken as
  sand that stays at the mouth.
- **The waves.** Their energy by direction comes from the wind and the open water before that coast, and what they carry along the
  shore from the same formula, `K H^(12/5) cos^(6/5)φ sin φ`, both as in the mod's coastline evolution
  ([[Terrain and Scales|Terrain-and-Scales]]).
- **The tide.** What counts is the water it moves through the river's lowest reach against the river's own. It gets further up a
  flat river than a steep one, so the river's own slope decides together with the range of the tide.

**Growth.** The river's sand of 6,000 years, about the time the sea has stood at its level, is set down over water of 10 m mean
depth, on a grid of 128 x 128 cells of 45 to 190 m. Step by step

1. every mouth sets down its share ahead of it, a part of it as splays in the shallow bays beside the arm;
2. the waves carry new sand along the shore, not in the shadow of the land; the old coast does not wear;
3. the mouth moves on with its shore and bends away from the land behind it;
4. an arm that has run about eleven widths and whose sand is more than the waves there can carry off forks round the bar before its
   mouth. Every fork halves the sand, so the forks end by themselves where the waves have the better of it. With a strong tide the
   arms fork at a narrow angle and run on side by side;
5. the river breaks out to a nearer bay where the way to its mouth has become more than twice as long, and arms that get less than
   12 m³/s, or run side by side without room for land between them, silt up.

**Banks.** At the end every arm that still runs gets its banks, from the head of the delta down to a width and a half before its
mouths: land of about 0.7 of the arm's width on either side, at least 1.3 cells of the grid, wider here and narrower there. A river keeps its banks
as long as it runs, because every flood sets mud down beside it. In the steps above an arm could leave a tongue of sand narrower than its own bed,
and the waves could wear its sides off once its mouth had moved on; at the largest mouth looked at with the real terrain models an arm
crossed two kilometres of open sea that way and ran into the land again. The banks are mud, without a beach, and as old as the
arm is there. A bay they shut off stays as a lagoon, a gap of fewer than 12 cells silts up, and where they would shut the mouth of
another arm its way out to sea stays open; an arm whose whole way out lies on land that others have built silts up. The widths are the
mod's own setting.

**No cliffs on it.** In planet worlds low land beside the sea rises to a cliff where the planet marks its coast as cliffed. The bars of a
delta are such low land, but laid down by the river: the delta hands on how much of the ground is the river's, and there the
rise is taken back, coming in over the delta's landward edge. The dunes that stand behind a beach are taken back in the same way
wherever the delta's shore is mud; where the waves have piled up sand, the delta has its own low beach ridges. Where the river comes down through a long
lagoon, the part of it beside the delta is filled up as well; the filling ends in an uneven shore. Long islands in a wide arm stand up to one block above the rest.

Above its arms the river runs as wide and as deep as its water makes it. It does not funnel out over its last kilometre as it does at
an estuary, for the sea it once widened towards is land now.

**The last way to the first fork, in worlds made after preview 39.** Rivers cross the edge between two cells of the router straight, so
that both sides meet, and the short piece from there to the first fork had kept a corner at either end. Its course is now a
running mean of itself over about its own width. The brooks that ended on the old shore and run on over the new land wind like other
brooks (see *Bend by bend* above). And the low bank that rivers build beside them no longer ends in a step where a river at the
sea's level runs along such an edge. Worlds made with preview 39 keep what they have (`feature_versions` key `deltas`: 1 there, 2 in
worlds of preview 39b, 3 in new worlds). In still older worlds a mouth that has its delta from preview 39 keeps it as it is, and one that is first asked for later
gets the new form; `river_mouths.txt` holds the number of the form for each mouth.

**Brooks beside that stretch.** Before its delta grew, the river there was up to three times as wide, and the brooks ended on that wider
river's bank. In worlds made after preview 39b they run on, in bends, to the water of the river as it is. In older worlds, and at mouths decided
before, they stop short of it: at the largest mouth looked at three brooks did, by 17, 78 and 88 blocks. A brook in a cell beside the mouth's,
whose way on over the new land would leave its cell, runs to the large river near by for the same reason; there was one, 89 blocks off.

All mouths together carry what the river brings. Where waves could carry off more than six times the river's sand it builds nothing.
Of two mouths close together the larger river has the delta.

**Ground.** The new land is low. Natural levees one to two metres high run along the arms; the basins between them lie about at the
water's level, lowest in the middle. Long shallow hollows follow the old shorelines, where bays were shut off, with a lake here and
there. Where waves rule, every old shoreline is still there as a beach ridge, about 230 m from the next, with a wet hollow behind it. Arms that silted up lie on the older ground as long, bent
lakes. The rest of their course is marsh, beside the lake as wide as the arm was, further away narrower and in pieces, with willow,
alder or swamp trees closing in from the sides; near the younger arms their mud has covered it. The valley floor behind the old coast belongs to the plain up to where the ground rises. Before the
shore lies a shallow platform, then the delta's front. With a strong tide the arms widen towards the sea
as funnels: at its mouth an arm is as many times wider as the tide's water is more than the river's own, and that falls to a third
over every fifth of the delta's length further up. Long islands lie along the stream in them.

**Water.** Every arm runs by its share of the river's water over its own width and depth, some 0.2 to 0.4 m/s, slower where a strong
tide has widened it, and slows to the coast as every river does (see [The river current](#the-river-current)). Bald
cypress, nipa and mangroves, which can stand in water, grow in an arm only within two blocks of its bank.

**Plants** follow the height above the arm, the age, the salt and the climate: see [[Biome Selection|Biome-Selection]], *Deltas*.

**Check.** On 60 large rivers of the Earth, with rough figures for their water, sand, waves and tide from general knowledge, the rule
names the main force right for 44, and the main or the second one for 49. In the two test worlds with the real terrain models (205
mouths from 40 m³/s, coarse relief) 25 % of the mouths are ruled by their river, 73 % by waves and 1 % by the tide; from 500 m³/s 68, 29
and 3 %. The numbers of the growth (angles, eleven widths, 15 % sand, 10 m of depth, the 0.3 to 1.2 m of basins and levees) are this
mod's own, set by eye against maps of real deltas.

**Sources.** Seybold, H., Andrade, J.S. and Herrmann, H.J. (2007), *Modeling river delta formation*,
[arXiv 0711.3283](https://arxiv.org/abs/0711.3283); tides and the loops of arms: [arXiv 2108.04151](https://arxiv.org/abs/2108.04151);
the program HydroTrend, [hydrosedload.c](https://github.com/kettner/hydrotrend/blob/master/hydrosedload.c) (MIT licence, the form of
the equation only); the three kinds and their mixtures: [EarthSurface, deltaic
systems](https://github.com/TristanSalles/EarthSurface/blob/master/docs/deltaicsystems.rst).

## Lakes and salt pans

- **Basin lakes.** A lake fills its basin **up to the level where it spills**. Water stands at that level wherever the
  ground lies below it within the basin, over the natural ground: the lake is not dug out and has no banks built round
  it. Water must stand at least 3 m above the ground to count as a lake rather than a channel.
- A lake stays within its drainage cell and below the rivers that feed it; where it would not, its outlet is cut deeper
  (at most as deep as a gorge).
- Rivers **run into and out of lakes**: a river meeting standing water runs into it where it first comes within 45 m
  of it, and out where it last does, instead of running along the shore or through the water. A river passing more
  than 6 m higher beside the water runs on past it.
- **Lakes are still water**: no current.
- **Lake shores keep their trees**: the no-trees-in-channels rule applies only to rivers.
- **Lakes at a river's end.** Where a river must end on land (a ridge the water cannot pass, a basin without a hollow
  that would hold a lake), the lake dug there is a drowned stretch of the river's own valley: it lies along the river's
  last stretch, its shore follows the contour a few metres above the valley floor, and it stands no higher than the
  water running in.
- **Closed basins.** A basin that never spills is endorheic. In dry country (potential evaporation more than twice
  precipitation) a river ending in such a basin **dies away on a salt pan** instead of ending in a lake. The floors of
  closed basins in dry country become **Salt Flats** (see [[Biome Selection]]).

## Riverbeds and bed materials

In new worlds a dedicated feature dresses the beds and banks of every river and lake in every biome. Each column's
water depth and current come with the terrain, so the materials follow the river's own shape: noise only breaks each
material into patches.

Since relief version 7 the bed of a river channel is shaped and sorted by physical models instead: pools and point
bars in bends after pyRiverBed, riffles and pools, step-pools in steep streams, and a grain size by the Shields
criterion that fines downstream to sand and, by the sea, mud. See [[Riverbeds]]. What follows still holds for lakes
and older worlds.

**Sorting by current and depth:**

| Where | Rule | Material |
|---|---|---|
| Fast, deep water | current strength at least 75%, or at least 3 blocks deep with current at least 45% | scoured: cobbles and bare rock |
| Middle depths | at least 2 blocks deep, or current at least 50% | gravel and coarse, worn ground |
| Slow, shallow water and inner bends | everything else | fine sediment: sand, mud, clay |
| Bars standing out of the water | | gravel by fast water (or in cold country), fine sediment by slow water |
| Banks up to 2 blocks above the water, within 3 blocks of it | | damp ground, more often nearer the water |

**Materials by the country the river runs through** (decided from the biome: its temperature, whether it is dry, and
the kind of country its name says it is):

| Country | Fast water | Middle depths | Slow shallows | Damp banks |
|---|---|---|---|---|
| **Arid** (deserts, dunes, salt flats, badlands, dry scrub, steppes, ...) | cobblestone, andesite, tuff, gravel | gravel, coarse dirt | sand, red sand in patches | coarse dirt, sand |
| **Cold** (tundra, glaciers, ice, polar, alpine) | cobblestone, andesite, tuff, gravel | gravel, cobblestone | gravel, sand | coarse dirt, gravel, mossy cobblestone |
| **Temperate** | cobblestone, andesite, tuff, gravel (mossy cobblestone in wetter patches) | gravel, coarse dirt | sand, mud, clay | mud, coarse dirt, moss, mossy cobblestone |
| **Wet** (swamps, marshes, bogs, rainforests, riparian, mangroves, monsoon, very warm country) | mossy cobblestone, cobblestone, tuff, andesite | gravel, coarse dirt, rooted dirt in the shallows | mud, clay, packed mud | mud, moss, rooted dirt, mossy cobblestone |

Under a bed of sand, gravel, clay or mud lies more of the same; under packed mud or rooted dirt, mud; under other
materials, gravel. Only natural ground is changed (soil, sediment and rock), never ice, wood or anything built.

Lakes are dressed the same way with no current: their shallowest edge gets fine sediment, deeper water the middle
materials.

## Rocks, driftwood and plants

- **Large stones** lie where the bed's grain is coarse enough for stones of a block and more: each its own size, wider than
  tall, a third sunk in the bed, rounded off with stairs and slabs, in clusters with a tail of **gravel** in their lee (sand in
  arid and wet country). They come up to the water's surface only in shallow water. Below cliffs and where glaciers left till
  there are more of them than the river could bring. How many and how large is worked out in [[Riverbeds]].
- **Rapids** of wide rivers step down over bent, ragged lips with bare rock standing between them ([[Riverbeds]]).
- **Driftwood**: logs 3 to 5 blocks long, half buried at one end, on bars and on the banks near the water (stripped
  spruce in cold country and sometimes in temperate country, else stripped oak).
- **Water plants** grow only in slow water (the fast centre stays bare): seagrass and tall seagrass, most in wet
  country and fewest in arid and cold country; **sea pickles** in warm, wet country; **lily pads** on slow, shallow
  water in warm country.
- **Soft edges**: waterlogged slabs on one-block-deep water next to the bank soften the step from the shallows to the
  land.
- **Bank plants**: moss carpet on moss banks, **sugar cane** right at the water's edge (not in cold country, and only
  here and there in arid country), and **ferns** in temperate and wet country.
- Whether a rock or a log lies at a spot depends only on the terrain and the position, so one that straddles two
  chunks is placed the same from both.
- River beds and bars also get **pebbles and rocks** from the ground decorations; see [[Ground Decorations]].

## The river current

River water carries what floats, swims or wades in it at the speed the water runs at: players, boats, dropped items and
mobs, in main rivers, tributaries and small streams alike.

**How fast the water runs.** Each reach's mean speed comes from its discharge, its width and the slope of its water:

- **Manning's equation** with continuity gives the depth and speed of uniform flow. The bed's roughness is Strickler's
  for its grain, plus the bed's forms (Arcement and Schneider 1989). From slopes of about 0.2 % up it is at least
  Jarrett's (1984) for mountain streams, which foam more than they run.
- **Across the channel** the water is fastest over the deepest part (mid-stream, the outer bank of a bend) and slow by
  the banks; riffles run quicker than the mean, pools slower. With height above the bed it follows a one-sixth power
  law.
- **Near the sea** a large river slows: the sea's level reaches inland and the section grows (the backwater).
- **At sea level** a river runs on to the coast. Its water does not fall there any more, so its speed follows from the water it
  carries and its width and depth alone. Over the last eight widths before the coast the sea takes over and the current falls to a
  quarter. Only the open sea, lakes and cut-off loops stand still.
- **After rain** the discharge rises, up to 12 times in a brook and 3 times in a large river, and the speed with its
  power 0.34 (Leopold and Maddock 1953). The rain of the last ten minutes where you are counts.
- **Lakes are still.**

| Water at its mean flow | Discharge, slope | Mid-stream | In flood | Drift, mean / flood | Swimming upstream |
|---|---|---|---|---|---|
| Brook | 2.5 m³/s, 3 % | 1.0 m/s | 2.1 m/s | 1.9 / 4.3 blocks/s | just / no |
| Mountain stream | 6 m³/s, 6 % | 1.3 m/s | 2.8 m/s | 2.5 / 5.5 blocks/s | sprinting / no |
| Tributary | 20 m³/s, 0.4 % | 1.3 m/s | 2.8 m/s | 2.7 / 5.6 blocks/s | sprinting / no |
| River | 150 m³/s, 0.08 % | 1.4 m/s | 2.6 m/s | 2.7 / 5.1 blocks/s | sprinting / no |
| Large lowland river | 1500 m³/s, 0.012 % | 1.5 m/s | 2.5 m/s | 3.1 / 4.9 blocks/s | sprinting / no |
| Gorge with rapids | 120 m³/s, 2 % | 2.6 m/s | 5.3 m/s | 5.3 / 10.5 blocks/s | no / no |

That is mid-stream in rivers of a textbook's form. In a world, over all of the water from bank to bank (368,000 river columns
in fourteen places of one world, 3.75 m a block, at the mean flow), half of the columns run slower than the first number and
one in twenty faster than the second:

| Width | Nearly level (under 0.03 %) | 0.2 to 1 % | 1 to 4 % | Steeper than 4 % | Fastest column |
|---|---|---|---|---|---|
| Brooks, under 12 m | 0.18 / 0.44 m/s | 0.30 / 0.56 m/s | 0.30 / 0.56 m/s | 0.48 / 0.76 m/s | 2.9 m/s |
| Tributaries, 30 to 80 m | 0.62 / 1.64 m/s | 1.14 / 1.76 m/s | 1.44 / 2.18 m/s | 1.98 / 2.74 m/s | 3.4 m/s |
| Rivers, 80 to 250 m | 1.08 / 2.02 m/s | 1.22 / 2.22 m/s | 1.48 / 2.30 m/s | 1.70 / 2.36 m/s | 3.1 m/s |

**What it does to you.**

- **Afloat** you drift at the water's own speed and swim in it as fast as in still water: across a river you land
  further down; by the banks, where it is slow, you can work your way up.
- **A real metre per second is two blocks per second**, at every world scale. Minecraft's swimmers go 2 blocks a second,
  4 when sprinting, twice what people do; so a river stands in the same relation to you as a real one to a swimmer.
- **Wading** you hold your footing up to a depth times speed of about 0.5 to 0.9 m²/s, as people did in the flume tests of
  Abt et al. (1989; Jonkman and Penning-Rowsell 2008): knee-deep water carries you off at some 2 m/s, water to the chest at
  under 1 m/s. Below that you keep your feet and your line: walking straight across, you are not carried down; walking
  against the water you go slower, with it faster.
- **Boats** drift with the water and can be rowed against all but rapids. **Items** are taken along by the drag on their
  size, **mobs** by theirs; a large animal stands where a small one is swept away.
- `water.current_strength` in the config sets the strength (1 as described, 0 off, up to 2).
- **Behind a rock, a pier or a wall** the current carries you less, by the same slack the water shows there: right behind a
  rock you can rest, some widths further down it takes you again. It is worked out from the blocks up to 12 blocks up the
  river from you.
- It works in and above the river's bed, not in caves below it, and only in the overworld of a Terrain Diffusion world.
  **In multiplayer** the server decides, and sends the flow around
  them to players with the mod, whose own movement it is; players without the mod are moved only as boats, items and
  mobs are.

**Ice.** Fast water never freezes, neither when the world is made nor later in any frost:

- **From 0.6 m/s** at its mean flow a river stays open. Above about that speed the current keeps mixing the skim ice
  under and carries the crystals off, so no sheet can close (Matoušek 1984; Ashton 1986). Most rivers and brooks of the
  table above run faster than that in mid-stream.
- **The slow edges of a fast river stay open too**: all of a river within 12 blocks of fast water does, otherwise ice
  would close in from the banks block by block. A lake stays open for 2 blocks around a fast inlet.
- **Slow water freezes as before**: lakes, ponds, long pools, creeping side arms and river mouths.
- **Old ice melts.** Ice that lies on fast water, from a world made with an earlier version, turns back into water within
  some minutes near players, whatever the temperature.
- Real rivers in the far north do close in winter, because hardly any water runs in them then. The mod's rivers keep their
  mean flow through the winter, so they stay open.

After a restart the game no longer knows how fast the water runs in land that was made in an earlier session. It works
this out again in the background, around each player and wherever frost would freeze water, nearest first and one piece of
256 by 256 blocks at a time. Until then that water neither freezes, nor pushes, nor shows its current.

**What it looks like.** The water moves at the speed and in the direction it pushes you:

- **Ripples and boils** ride on the current. The pattern is carried along for a few seconds, then a fresh one takes over
  while another shows, so it never shears apart (Max and Becker 1995; Vlachos 2010).
- **Standing waves** stay in place over riffles and in rapids while the water runs through them, as long as a wave the
  current just holds: 0.6 m at 1 m/s, 2.6 m at 2 m/s.
- **White water** is what falls: it takes air along, which comes up again while the water runs on. It is dense just below
  each step and thins out downstream, over several blocks behind the steps of a fast river and within one behind those of a
  slow brook. The fast water between the steps stays smooth and dark, with some long threads of foam from about 2.5 m/s on, bunched
  where fast water runs along slow. After rain, with the speed, there is more of it.
- **Wakes.** Whatever comes through the surface of running water has a wake: see [Wakes behind rocks, piers and
  walls](#wakes-behind-rocks-piers-and-walls).
- **Falling water.** Where the surface drops by one or more blocks, a sheet of water curves over the edge and falls, white
  as the river above it at first and whiter as it falls.
  With Photon, from two blocks on, the upright sides of the falling water are a curtain too: clear at the lip, with a few white threads, closed
  but for gaps further down, all froth where it goes into the pool. What the river carries over the lip in one moment stays
  together on its way down, so the pattern falls as a body falls (after h blocks at the root of v0² + 2 g h, 7.7 blocks a
  second below a three-block step) and is drawn out as it gets faster, for two blocks or for ten. It runs on round the
  corners of the blocks. Water poured from a bucket stays as the pack draws it.
  The blocks' corners are not seen: the sheet is drawn smooth, through the blocks of the curtain, rounded where the lip has a
  corner, and its threads run on round it. Where it turns away from the sun its light fades. From below, its upper edge is one level line; the river's small waves do not move
  it. In the gaps the ground behind the fall shows, dark under a film of water. At the lip itself, where the river's own deep
  water stands behind, the sheet is whole and has the river's colour. From the river above the lip the curtain is not seen:
  the water darkens over the last block, breaks white along the edge and runs over it out of sight.
- **Steps of rapids.** Nothing falls free over a drop of one block. There the river slides, as over a ledge of its bed: with the
  patched Photon its own surface bends down before the edge, smooth and dark, threads of white open on it, and it dives into
  the white water below. The slide is as long as the river runs in 0.45 seconds, the time of a free fall of one metre, but
  0.7 blocks at least and one at most. The corners of the blocks are not seen, and neither is the block of water the game lets
  run out over the edge. Before, a step looked like a white box with a flat top. The water's height for a swimmer or a boat is
  the game's own, as before.
  The rounded sheets the mod lays over such steps itself are left out with it, whether *Wakes in Rivers* is on or off;
  without a shader pack they are drawn as before.
- With the **patched Photon** this is the water's own surface, within 128 blocks (see [[Shaders and Photon]]). **Without a
  shader pack** the mod draws running streaks and foam in the game's pixels over the water, within 56 blocks. It belongs to
  *Breaking Waves* in the settings (see [[Waves and Surf]]). With other packs the water looks as they draw it.

## Wakes behind rocks, piers and walls

With the **patched Photon**, rocks, bridge piers, logs, posts, fences and walls that stand in running water shape it,
whether the world made them or you built them. Only what is in the **top block of the water** counts: a bridge's deck above
the water does nothing, its piers do. Waterlogged blocks count too. Blocks that touch are one thing, with its real width (a
fence post is a quarter of a block); a row that reaches the bank is part of the bank.

What you see depends on how fast the water runs (**U**, in m/s):

| Water | Behind a rock one block wide |
|---|---|
| about 0.5 m/s | A smooth patch and a faint line at each side |
| about 1 m/s | A smooth wedge, two lines where it rubs against the current, and eddies left and right in turn that roll up foam |
| about 2.5 m/s | The water stands up to 0.3 blocks high against the rock (no higher than its top) and dips behind it; standing waves 4 blocks apart; white water where they break |
| about 4 m/s | The same, up to 0.8 blocks high; a long white tail |

How it is worked out:

- **Before it** the water piles up by U²/2g, what it takes to stop it, and it dips behind.
- **Standing waves** come from the equations of water waves for the thing's own width, length and depth of water, not from a
  drawing. They are 2πU²/g long and lie within Kelvin's 19.5 degrees; behind a narrow thing in fast water the highest lie in
  a narrower V (Rabaud and Moisy 2013). No wave is steeper than water can be before it breaks.
- **The slack behind it** is as long as the depth and the bed's friction let it be, and eddies break off it in turn. Behind
  a wide thing in shallow water they do not: the bed holds the slack still (Chen and Jirka 1995).
- **White water** starts at about 1.5 m/s, at the thing and right behind it. How far it trails down the river depends on
  whether the river is a rapid there: on its Froude number U/√(gh), with h its depth. A deep river (below 0.45) stays dark
  between its rocks; a shallow one of the same speed (near 1) is white far down from each. The foam lies in patches and
  strings, denser on the crests, and the eddies turn it.
- **Rocks up to about half a block under the surface** lift the water over them; where it shoots over them it breaks behind.
- **Several things** add up: waves cross, and a rock in another one's slack gets slower water and a smaller wake. Among many
  rocks the water missing in the slacks runs faster between them, so that on average they still get the river's speed. All
  their waves together stand no higher than U²/2g. No two are alike: each has its own size, lean and beat.
- **The mod's own rapids** count too: the bare rock that parts the water there and the boulders piled in it.
- **A wall across the whole river** piles the water up and leaves it slow and without foam below.

Wakes are shown up to 28 blocks from you, or up to 38 or 56 if you choose so, for the nearest 400 things. They fade in, nearest first, and when the river
rises or you build in it they run into their new shape. Eddies too small to be seen from where you stand are left out.

*Wakes in Rivers* in **Mod Menu → Terrain Diffusion → Clouds & Shader Packs**, section **Waves** (config key `river_wakes`)
says how far they are drawn: Near 28 blocks (the default), Medium 38, Far 56, fading out over the last fifth; Off draws none.
In a river full of rocks a shorter reach is cheaper. The current is weaker behind things either way: that belongs to the
world, not to the picture.
Without a shader pack there are none yet. Boats, players and animals make none, and lakes and the sea have none: there the
water does not run.

**What it costs.** They are worked out on a thread of their own, some tenths of a second to a few seconds of work for a river
full of rocks each time you come to a new stretch. On the graphics card they should take some tenths of a millisecond a frame at
full HD where wakes fill the view, and nothing where nothing stands near; that is an estimate from a software renderer, not
measured on a card. In the game itself, tested without a graphics card in a river with 400 rocks, a frame took this much more
processor time than without wakes (the range of the median in brackets): Near about 4 % (3.5 to 5.4), Medium 5.3 % (3.9 to
6.0), Far 6.1 % (5.6 to 7.4). The aim was no more than 5 %: Far is over it, for Medium that is not decided, and for Near it is
not proven either. How it is on a real card is not known.

## Trees and riverside forest

- **No trees in river channels** or on their bars (this includes the hand-built palms and cypresses). Lake shallows
  keep their trees.
- **Riverside strips.** Each river waters a strip beside it, 60 to 300 m wide depending on its size; the biome
  classifier uses it to place **Riparian Forest** along rivers in dry-land valley bottoms. See [[Biome Selection]] and
  [[Biome Catalogue]].

## Seeing rivers on the map

The terrain explorer (`/td-explore`) draws rivers and lakes on its detail view exactly as the game carves them, with a
**Rivers** checkbox to hide them. In a world with rivers switched off they are not drawn.

## Rivers in older worlds

Each world keeps the river generation of the terrain version it was created with:

| Terrain version | Rivers |
|---|---|
| 1 and 2 | The first rivers: plain parabolic channels with banks at a fixed slope; width `4.5 x Q^0.5`, depth `0.4 x Q^0.4`; rivers drawn from 6 m³/s; water from beyond about 860 km not counted |
| 3 | Natural rivers: smooth bends and meanders, cut a little into the valley floor, width `6 x Q^0.5` and depth `Q^0.45`, shaped beds (pools, point bars, braided reaches), natural banks and levees, deltas and estuaries, fewer closed basins so nearly all rivers reach the sea, gorges through low ridges (up to 40 m) |
| 4 (new worlds) | Everything on this page: streams from 2.5 m³/s, wider channels, basins up to 4000 km, water gaps, rivers running on to the open sea over low ground, worn-down confluences and scour pools, whole-shape braid bars, dressed beds with rocks, driftwood and plants, no trees in channels |

Deltas are the one thing of these that an older world can still get, and only where nothing is made or built yet: see
[River mouths](#river-mouths-deltas-and-estuaries). That holds for worlds of terrain version 4 and later; those of
versions 1 to 3 keep the mouths they have (`feature_versions` key `deltas`).

## Known limitations

- **Rivers in terrain version 4 are still being refined.** Fixes in progress (river courses through lakes,
  confluences, small streams cutting less) change river output; the intent is to release them as a new terrain
  version so existing worlds keep the rivers they were created with.
- Rivers of new worlds (relief version 7) were changed in place in December 2026: their bends, long profile, banks and
  mouths. A world created with an earlier build of that version can show seams along its rivers between old and new
  chunks.
- A river fix ("no single blocks standing out of the water") changed terrain version 4 rivers in place after version 4
  had shipped, so a version 4 world created with a build from the early hours (UTC) of 6 December 2026 can show seams
  along rivers.
- Rapids, with a shader pack: the water on a low step can still show smooth grey-white bulges, arch-shaped rings where the step
  turns a round corner, and a sill of bare ground under the step along the bank. All of it is in how the water is drawn, none
  of it in the blocks.
- The current is only applied where the terrain tile is already loaded, and only by a server running the mod.
- The bed dressing, rocks, driftwood and plants are not versioned like the river courses: an update that changes them
  applies to new chunks of every terrain version 4 world.
- To look into after preview 39: the raw ground, before any river or delta, depends by a hair on the window it is worked
  out in. On made-up test ground 57 of 313,600 pixels differed, by less than 0.0001 m, and on nearly flat land 8,622, by
  less than 0.004 m. Where such a height lies right at the edge between two blocks, two neighbouring tiles could disagree
  by a block. At scale 8, on ground with normal slopes, none of 589,824 blocks did; scale 4, flat land and the ground of
  the real models have not been counted yet.
- Lagoons: the outlet is looked for only within the drainage cell (7.7 km) of the river's mouth, and the lagoon's shores only up to
  3.8 km beyond it; a lagoon that runs on further counts as open. Two large rivers that reach the same lagoon in different
  cells may cut an outlet each. Lagoons with two outlets exist, so this stays. In older worlds the outlet is one block deep.
  Rivers under 40 m³/s cut none. A river that ends in a lagoon builds no delta in it.
- In worlds made with preview 39 or 39b, and at mouths already decided in older worlds, a river mouth without a delta can be cut off straight
  at the border of its drainage cell, wider on the sea's side of it (see "Estuaries" above). Among 174 cells of recorded real ground
  from three worlds, 28 rivers and brooks at least 7.5 m wide at their mouths come over such a border on their last stretch; one had a wall there, three small
  ones differed in width without a step in the ground. In worlds older than preview 39 large mouths that no one has been near yet get the
  mended form, smaller ones keep theirs.
- To mend after preview 39, in new worlds only: cliffs on old low land beside large mouths. In planet worlds the step that raises cliffed
  coasts (`PlanetCliffs`) also raises the flood plain of a river there, though a flood plain is flat. It keeps clear of the channel by
  the height of the rise, 250 m at most, whatever the river's size. Measured on real ground: of the dry low land within 250 m of river water
  19 % at one large mouth and 27 % at another ends more than 10 m above the 30 m ground. On a delta's own ground this is mended (see "No cliffs on it" above). For the rest
  the mark could come from the river's course, which already carries the width of its flood plain (`RiverRouter.Reach.plain`): no rise
  within the half width of the channel plus that width, and none on ground less than a bankfull depth above the river's water (`Reach.level`,
  `Reach.depth`) that joins it, the rise coming in over the valley side beyond.
- To mend after preview 39: here and there a single column of a brook lies one block lower than the water before and after it. The
  rule that keeps water from standing more than 2 m over a low bank judges each column alone and lowers just that one.
- To do after preview 39: a delta at the head of a bay. A river whose mouth lies in an inlet, with less than 12 % water within
  its delta's reach, gets no delta today, however much sand it brings (the 12 % is this mod's own figure). A real river
  fills such an inlet from its head. It would fill the water nearest to its mouth first and go outwards along the inlet, up
  to the height of a delta plain, until the volume of its sand (the same sand and years as for an open delta) is used up. It
  would stop there, or where the inlet opens to the sea and the waves come in, and an ordinary delta would go on from that
  point with the sand that is left. One or two arms would run through the new ground, with marsh on both sides.

## Credits

Small streams: Ferguson, R.I. (1976), *Disturbed periodic model for river meanders*, Earth Surface Processes 1(4),
337-347; Langbein, W.B. and Leopold, L.B. (1966), *River meanders: theory of minimum variance*, USGS Professional Paper
422-H; Rosgen, D.L. (1994), *A classification of natural rivers*, Catena 22(3), 169-199; Douglas, D.H. and Peucker,
T.K. (1973), *Algorithms for the reduction of the number of points required to represent a digitized line or its
caricature*, Cartographica 10(2), 112-122 (the courses are thinned with it before carving); Wobus, C.W., Crosby, B.T.
and Whipple, K.X. (2006), *Hanging valleys in fluvial systems: controls on occurrence and implications for landscape
evolution*, Journal of Geophysical Research 111, F02017; Crosby, B.T., Whipple, K.X., Gasparini, N.M. and Wobus, C.W.
(2007), *Formation of fluvial hanging valleys: theoretical and field investigations*, Journal of Geophysical Research
112, F03S10.

Long profile: Schwanghart, W. and Scherler, D. (2017), *Bumps in river profiles: uncertainty assessment and smoothing
using quantile regression techniques*, Earth Surface Dynamics 5, 821-839; Davies, P.L. and Kovac, A. (2001), *Local extremes,
runs, strings and multiresolution*, Annals of Statistics 29(1), 1-65; Leopold, L.B. and Wolman, M.G. (1957), *River channel
patterns: braided, meandering and straight*, USGS Professional Paper 282-B; Mohrig, D., Heller, P.L., Paola, C. and Lyons,
W.J. (2000), *Interpreting avulsion process from ancient alluvial sequences*, GSA Bulletin 112(12), 1787-1803. Bends:
Leopold, L.B. and Wolman, M.G. (1960), *River meanders*, GSA Bulletin 71(6), 769-793; Hickin, E.J. and Nanson, G.C.
(1975), *The character of channel migration on the Beatton River, northeast British Columbia, Canada*, GSA Bulletin
86(4), 487-494; Dubins, L.E. (1957), *On curves of minimal length with a constraint on average curvature, and with
prescribed initial and terminal positions and tangents*, American Journal of Mathematics 79(3), 497-516. Flood plains
and valley sides: Rosgen (1994), above. Mouth bars: Edmonds, D.A. and Slingerland, R.L. (2007), *Mechanics of river mouth
bar formation: implications for the morphodynamics of delta distributary networks*, Journal of Geophysical Research 112,
F02034. Deltas: Liang, M., Voller, V.R. and Paola, C. (2015), *A reduced-complexity model for river delta formation -
Part 1: Modeling deltas with channel dynamics*, Earth Surface Dynamics 3, 67-86; Moodie, A.J., Hariharan, J., Barefoot, E. and Passalacqua, P. (2021),
*pyDeltaRCM: a flexible numerical delta model*, Journal of Open Source Software 6(64), 3398. Streams at sea cliffs: Limber, P.W. and Barnard, P.L. (2018), *Coastal knickpoints and the competition between
fluvial and wave-driven erosion on rocky coastlines*, Geomorphology 306, 1-12. Rounded corners: Chaikin, G.M. (1974), *An algorithm for high-speed curve generation*, Computer Graphics and Image
Processing 3(4), 346-349.

The river current: Manning's equation with Strickler's roughness; Arcement, G.J. and Schneider, V.R. (1989), *Guide for
selecting Manning's roughness coefficients for natural channels and flood plains*, USGS Water-Supply Paper 2339; Jarrett,
R.D. (1984), *Hydraulics of high-gradient streams*, Journal of Hydraulic Engineering 110(11), 1519-1539; Leopold, L.B.
and Maddock, T. (1953), *The hydraulic geometry of stream channels and some physiographic implications*, USGS Professional
Paper 252; Abt, S.R., Wittler, R.J., Taylor, A. and Love, D.J. (1989), *Human stability in a high flood hazard zone*,
Water Resources Bulletin 25(4), 881-890; Jonkman, S.N. and Penning-Rowsell, E. (2008), *Human instability in flood
flows*, Journal of the American Water Resources Association 44(5), 1208-1218. Its look: Max, N. and Becker, B. (1995), *Flow
visualization using moving textures*, Proceedings of the ICASE/LaRC Symposium on Visualizing Time-Varying Data, 77-87;
Vlachos, A. (2010), *Water flow in Portal 2*, SIGGRAPH 2010 course Advances in Real-Time Rendering.

Wakes: Lamb, H. (1932), *Hydrodynamics*, 6th ed., Cambridge University Press (waves on a stream); Rabaud, M. and Moisy,
F. (2013), *Ship wakes: Kelvin or Mach angle?*, Physical Review Letters 110, 214503; Chen, D. and Jirka, G.H. (1995),
*Experimental study of plane turbulent wakes in a shallow water layer*, Fluid Dynamics Research 16, 11-41.

The meander model follows [meanderpy](https://github.com/zsylvester/meanderpy) by Zoltán Sylvester (Apache License
2.0) and the papers it implements: Howard, A.D. and Knutson, T.R. (1984), *Sufficient conditions for river meandering:
a simulation approach*, Water Resources Research 20(11), 1659-1667; Sylvester, Z., Durkin, P. and Covault, J.A.
(2019), *High curvatures drive river meandering*, Geology 47(3), 263-266.
