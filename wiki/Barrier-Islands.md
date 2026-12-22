# Barrier Islands

With `worldgen.barrier_islands=true`, gentle sandy coasts get chains of **barrier islands**: long, low sand islands a
few hundred metres wide that stand a little off the mainland. Behind them lie shallow **lagoons** with marsh along
their edges, and **tidal inlets** cut through them. Where they form, how wide and high they are, how deep the lagoon
is and how often an inlet cuts the chain all come from a published model of barrier coasts. None of it is noise
tuned by eye. The switch is off by default (see [Cost and default](#cost-and-default)).

Related pages: [[Terrain and Scales]] · [[Rivers and Lakes]] · [[Weather and Climate]]

---

## The model: BRIE

The game runs **BRIE**, the Barrier-Inlet-Environment model of Nienhuis and Lorenzo-Trueba (2019). Its Java port,
`pipeline/Brie.java`, follows the Python version of the model (UNC-CECL/brie, MIT licence) line by line. BRIE is
one-dimensional along the shore. It splits a coast into 100 m sections and tracks four things in each:

- the shoreface toe `x_t`;
- the ocean shoreline `x_s`;
- the back-barrier shoreline `x_b`;
- the barrier height `h_b`.

It couples three processes:

- **The barrier and its shoreface** (Lorenzo-Trueba and Ashton 2014). Storms wash sand over the barrier to its back
  while the barrier is narrower than `w_b,crit = 200 m` or lower than `h_b,crit = 2 m`, at up to `Q_ow,max = 20 m³/m/yr`.
  The shoreface relaxes towards its equilibrium slope `s_sf,eq` (Ortiz and Ashton 2016). Its toe lies at the
  Hallermeier depth `d_sf = 8.9 H`.
- **Alongshore transport** (Ashton and Murray 2006). This is an implicit diffusion of the shoreline, with the
  diffusivity averaged over an asymmetric, high-angle-prone wave climate.
- **Tidal inlets.** Every 10 years a storm breaches the barrier at its narrowest section that lies at least
  `Jmin / 2 = 5 km` from other inlets. An inlet stays open only while its cross-section is stable: the Escoffier
  criterion, closed through the paper's explicit relation between tidal prism, basin area and inlet area. Open
  inlets migrate with the alongshore drift. They leave flood-tidal deltas behind (Nienhuis and Ashton 2016), which
  weld to the back of the barrier and widen it updrift of the inlet.

The port matches the Python model to `5·10⁻⁸ m` in shoreline position, with the same inlets opening and closing,
over 6000 time steps for two parameter sets. It differs in one guard: an inlet whose cross-section comes out at zero
is closed. The original stops with an index error in that case.

## From BRIE to the world

BRIE has no map, so the game runs it ahead of time and looks up the results. The full model was run to equilibrium
(1000 years, 100 km of coast) for each combination of:

- offshore wave height `H`: 0.5, 0.75, 1 and 1.25 m;
- tide amplitude `a0`: 0.25 to 1.25 m;
- background slope `β`: 0.001 to 0.008.

Each run gives five numbers, averaged over its last 500 years:

- open inlets per 100 km;
- mean inlet cross-section;
- mean barrier width and height;
- the widening over the first kilometre updrift of an inlet.

A few runs, for example at the default wave height:

| `a0` (m) | `β` | Inlets per 100 km | Barrier width (m) | Barrier height (m) |
|---|---|---|---|---|
| 0.5 | 0.001 | about 17 (one every 5.9 km) | about 200 | about 1.7 |
| 0.25 | 0.001 | none: the lagoon is too small to hold an inlet open | | |
| 1.0 | 0.001 | about 8 | | |
| 0.5 | 0.004 | about 1 | | |

With no inlets, flood-delta infilling closes every breach.

The world reads this table everywhere a coast might carry a barrier:

- **Background slope.** The ground the model makes at its coarsest detailed level (one value per 240 m, smoothed
  over about 500 m) stands in for BRIE's background slope `β`.
- **Wave height.** This comes from the latitude band of the wave climate (the same one the coastline evolution uses).
  It is reduced on enclosed seas, where less than about half the sea within 25 km is open water.
- **Tide.** The tide amplitude is a smooth regional field, micro- to meso-tidal on most coasts.

### Where barriers form

A barrier needs all of the following. Each condition fades in smoothly rather than switching at a hard edge:

- **A gentle shelf.** From the shore to the shelf's edge, 130 m deep, the sea floor may fall by no more than about
  5.9 m per kilometre: a shelf of 22 km or more. Glaeser (1978) measured shelves at 2619 places. Of the barrier islands
  on trailing margins, 75 % stand on coasts whose shelf falls 0.57 m/km on average, 19 % on such of 2.4 m/km and 6 % on
  such of 5.9 m/km (known to us from the paper's abstract only). Taking the last figure as the limit is our own choice.
  The way to the edge is measured over the sea, on the coarse map.
- **Room for a lagoon.** BRIE's geometry has to leave a lagoon at least ~300 m wide behind the barrier. Where the
  floor near the shore is too steep, the barrier welds to the mainland and stays a plain beach.
- **No volcanic coast.** Within 2 km of volcanic rock there is no barrier. Such coasts are steep and young and have no
  store of sand. The distance is our own choice.
- **Waves strong enough to build it.** `H` must be about 0.4 m or more. On a mostly enclosed sea it often is not.
- **Tides that leave the coast wave-dominated.** The tide amplitude must stay below about 1.2 m.
- **A shoreface that is not oversteepened.** `β` must stay below about 0.8 times the equilibrium shoreface slope.
- **A low, soft mainland.** Barrier islands belong to coastal plains (Inman and Nordstrom 1971, known to us from
  summaries only, describe the coasts that carry them as wide, low-lying plains). The land within about 2 km of the shore behind the
  lagoon may stand up to 15 m above the sea on average; from 40 m on there is no barrier. The same holds for the first
  480 m of any shore within 1.4 km of it. The cliffed coasts of planet worlds have none either. These heights and
  distances are our own choice.
- **Open water in winter.** Coasts with a sea-level temperature below about 4 °C carry sea ice, and get no barrier.
- **No delta nearby.** A river that builds a delta (40 m³/s or more, the DeltaRCM threshold of the river router)
  must not reach the sea within about 10 km.
- **A barrier that has not drowned.** BRIE's barrier is still there at equilibrium; it has not rolled over and drowned.
- **Land behind the lagoon.** Walking up the background slope from the barrier must reach land within about
  4 km. This keeps barriers off the crests of offshore shoals.

### The cross-shore profile

The pass applies BRIE's equilibrium cross-section to the ground the model made, at 30 m resolution, from the sea
landward:

1. **Shoreface.** The shoreface toe sits on the background, so the barrier's ocean shoreline lies where the
   background is `D = d_sf (1 − β / s_sf)` deep. This is how BRIE itself starts. Seaward of that shoreline the
   shoreface is built up to BRIE's straight equilibrium profile.
2. **Barrier.** The barrier has BRIE's equilibrium width and height for the local wave height, tide and slope, with
   ±15% variation along the shore. It rises over its first 40 m (the beach itself is left to the beach and dune
   pass) and lowers by half over its back 60 m.
3. **Overwash apron.** A 120 m apron slopes down to the marsh where there is any, so the marsh grows onto the back of
   the island, and to the lagoon floor elsewhere.
4. **Lagoon.** The lagoon floor lies at BRIE's back-barrier depth, 3 m. The lagoon is never deepened, only filled up
   to that depth. BRIE's marsh fraction (one half) becomes marsh in two places:
   - a platform behind the barrier, up to 1.2 km wide;
   - a fringe along the mainland, on flats where the lagoon is already shallower than about 1.5 m.

   Both need **shelter from the waves**: land or the barrier in most directions within about 3 km. Open bays, islands
   and rocky shores get no fringe of their own. The marsh stands 0.3 m above the sea.
5. **Tidal creeks.** Creeks 1.6 m deep drain the marsh. They form **branching trees** that empty into the lagoon, as the
   drainage of a real marsh runs to its nearest channel (Rinaldo et al. 1999). They are 45 m wide at their heads and 80 m
   at their mouths, and wind a little.

At the end of a chain the barrier narrows to a point.

### Inlets

The pass places inlets by BRIE's own rule, but on the two-dimensional barrier line. A point on the barrier opens an
inlet when its barrier volume (width × (height + inlet depth)) is the least within 3 km. That distance is calibrated
so that the mean spacing matches BRIE's saturated spacing: 6.1 km in the world, against BRIE's 5.5 to 5.9 km.

Where BRIE keeps fewer inlets open (small tides, narrow lagoons), each inlet survives with the probability of the
table's count over the saturated count of 17 per 100 km. A kept inlet gets four features:

- **Throat.** BRIE's equilibrium cross-section `a_i` and width `w_i = √a_i / √0.005`, flaring towards the sea and
  the lagoon.
- **Flood-tidal delta.** A sand shoal 0.4 m under the water in the lagoon, with a deeper channel. It has BRIE's
  delta volume, capped at the largest volume BRIE allows: `10⁴ (u_e a_i / 2ω)^0.37`, which the model's source
  takes from the flood-tidal deltas of Florida (Johnson 2006).
- **Updrift widening.** The barrier is widened updrift of the inlet (the "drumstick"), by BRIE's updrift widening
  decaying over about 650 m.

### Biomes

The biome of a barrier follows the place in its cross-section, from the sea to the lagoon:

- **Beach**, then **Coastal Dune Field**. The shape of the beach and its foredune comes from the game's own beach pass,
  which treats the barrier like any other sandy shore.
- **Wet Meadow** on the flat behind the dunes, on temperate coasts with enough rain; elsewhere the dunes reach further.
- **Salt Marsh** on the apron and the marsh platform, creeks included. On frost-free, rainy coasts it is **Mangrove
  Forest**, and on dry or cold ones bare **Tidal Mudflats**.

The mainland shore behind the lagoon keeps the biomes of any other coast. It is sheltered: little wave energy, so only
low beaches.

## Measured in the test world

These were measured at seed 4940325895194806924, scale 8 (3.75 m per block), on a gentle sandy coast, before the rule
about the low mainland was added. That coast has hills behind it (82 m on average within 2 km) and no longer gets a
barrier:

| Measure | In the world | BRIE equilibrium |
|---|---|---|
| Barrier crest height | about 1.9 m (flush with the sea to one block up) | 1.7 m |
| Barrier width (land) | 240 to 330 m, wider updrift of inlets | 200 m, up to about 480 m updrift of inlets |
| Lagoon | about 1 to 1.4 km wide, 3.2 to 3.3 m deep | back-barrier depth 3 m |
| Inlet spacing | mean 6.1 km, 3 to 9 km | 5.5 to 5.9 km at saturation |

## Cost and default

The pass works per region of 32 latent cells (7.7 km). It reads the coarse ground of the region and a 12 km margin.
That ground is cached, so the terrain model never runs twice for the same place. A region may only make some of it a
little earlier than the neighbouring tiles would. Every value is a pure function of position and seed, so
tiles join without seams, including across the wrap of planet worlds.

- **Each tile:** 0.6 to 0.7 ms of processor time for a 256-block tile on the first visit and about 0.1 ms after that, on
  two captured coasts, without the delta test and the biomes. In full tiles the switch makes no difference that stands
  out from the scatter between runs.
- **Each region, the first time:** on a coast that could carry a barrier, the delta test adds the river network's
  lookups: about 0.5 s per region in the test world, most of it hydrology that the river pass would otherwise compute a
  little later. Regions that cannot carry a barrier skip that test.

The switch is **off by default**. Gentle sandy shelves are rare on most seeds, so most coasts look the same with it on.

## Departures from BRIE

- BRIE is one-dimensional and runs through time. The world uses BRIE's equilibrium state, read from a table, and
  bends it along a two-dimensional coast. Shoreline migration under sea-level rise is not modelled: the world's sea
  level is fixed.
- Inlet positions follow BRIE's rule (narrowest barrier, at least `Jmin / 2` apart, kept in proportion to BRIE's
  count), but they are not tracked through time. Spacing is more varied than in BRIE.
- The marsh layout (a platform behind the barrier and a fringe along the mainland), its need for shelter and the creeks
  are the game's own. BRIE only gives the share of the lagoon that is marsh.

## References

- Nienhuis, J. H. and Lorenzo-Trueba, J. (2019). Simulating barrier island response to sea level rise with the
  barrier island and inlet environment (BRIE) model v1.0. *Geoscientific Model Development* 12, 4013–4030.
- Lorenzo-Trueba, J. and Ashton, A. D. (2014). Rollover, drowning, and discontinuous retreat: distinct modes of
  barrier response to sea-level rise arising from a simple morphodynamic model. *JGR Earth Surface* 119, 779–801.
- Ashton, A. D. and Murray, A. B. (2006). High-angle wave instability and emergent shoreline shapes. *JGR* 111.
- Ortiz, A. C. and Ashton, A. D. (2016). Exploring shoreface dynamics and a mechanistic explanation for a
  morphodynamic depth of closure. *JGR Earth Surface* 121, 442–464.
- Hallermeier, R. J. (1983). Sand transport limits in coastal structure designs. *Proc. Coastal Structures '83*.
- Glaeser, J. D. (1978). Global distribution of barrier islands in terms of tectonic setting. *The Journal of Geology*
  86 (3).
- Nienhuis, J. H. and Ashton, A. D. (2016). Mechanics and rates of tidal inlet migration: modeling and application
  to natural examples. *JGR Earth Surface* 121, 2118–2139.
- Rinaldo, A., Fagherazzi, S., Lanzoni, S., Marani, M. and Dietrich, W. E. (1999). Tidal networks 2. Watershed
  delineation and comparative network morphology. *Water Resources Research* 35, 3905–3917.
- Inman, D. L. and Nordstrom, C. E. (1971). On the tectonic and morphologic classification of coasts. *Journal of
  Geology* 79, 1–21.
- Escoffier, F. F. (1940). The stability of tidal inlets. *Shore and Beach* 8, 114–115.
- Church, J. A. and Ferguson, R. I. (2004). A universal equation for grain settling velocity. *J. Sediment. Res.* 74.
- BRIE source: [github.com/UNC-CECL/brie](https://github.com/UNC-CECL/brie) (Python, MIT licence, © 2023
  Katherine Anarde), after the MATLAB original by Jaap Nienhuis.
