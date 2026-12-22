# Forest Dynamics: Canopy Gaps, Stand Age and Burns

With plants by species (see [[Trees and Vegetation]]) a forest is not a uniform carpet of mature trees. Each
column has a **stand age**: the years since the canopy above it was last opened. The age decides how big
the trees there are, how densely they stand, and which species form the canopy. Two causes open the canopy,
and both come from one model of the forest's history:

- **canopy gaps**: one tree or a few trees die and fall. These are always on, everywhere in closed forest;
- **burns and windthrow** from the vegetation disturbance field (`worldgen/disturbance/DisturbanceField`). Burns
  appear only when `worldgen.forest_fires=true`. Fire scars are off by default, and with them off no charred
  wood appears anywhere.

In worlds with [[Living Trees]] the same ages and gaps shape the stands, and the option *Dead wood* limits what is left of dead
trees: by default old forest has a dead tree here and there and no stand is dead.

Everything below is a pure function of the world seed and the column position, so forests continue seamlessly
across chunks and tiles. Code: `worldgen/flora/StandMosaic` and `FloraFeature` (`Run.stand`, `finish`,
`successionWeight`).

## The gap-phase shifting mosaic

Watt (1947) and Bormann & Likens (1979) described an old forest as a *shifting mosaic*: gaps open, fill with
young trees, and grow back into mature forest, so the forest is a patchwork of stands of different ages. The model:

| | Value | Source |
|---|---|---|
| Area opened per year | 1 % (canopy turnover 100 years) | Runkle 1982, 1985: 0.5-2 %/yr in old-growth temperate forest |
| Gap-size distribution | power law `n(A) ~ A^-1.8`, 12 to 3072 blocks² | Kellner & Asner 2009 (lidar, exponents 1.6-2.0); Asner et al. 2013 |
| Smallest gap | 12 blocks², one canopy crown | the canopy grid is 4 blocks |
| Largest gap | 3072 blocks² (about 55 x 55) | larger openings are the field's windthrow patches and fires |
| History kept | 400 years | older stands count as old growth |

Gaps arrive as a Poisson process in space and time. There are four size classes, each a factor of 4 in area.
Each class has its own hash lattice whose cell is twice the reach of its largest gap. A lattice cell draws a
Poisson number of gaps, and each gap gets:
- a centre;
- an area drawn from the power law by inverse CDF, within its class;
- an age uniform over the 400 years;
- an elliptical shape with an axis ratio of 1 to 1.6, at any orientation;
- a ragged edge (value noise, ±25 % of the radius).

A column's stand age is the age of the youngest gap that covers it. With independent gaps, stand age follows an
exponential distribution with a mean equal to the turnover time (Van Wagner 1978; Johnson & Van Wagner 1985).

Measured over 2048 x 2048 blocks (seed 4940325895194806924):

- **Gap objects:** fitted exponent 1.82 by maximum likelihood (Clauset, Shalizi & Newman 2009). 0.99 % of the
  area is opened each year.
- **Stand age:** mean 97 years, median 69 years (an exponential with a mean of 100 gives 69). 10 % of the
  ground is in gaps younger than 10 years, close to Runkle's 9.7 % of land in gaps.
- **Young gaps as rasterized patches:** the exponent of the younger-than-10-years patches is 1.76. Overlapping
  gaps merge, which lowers it a little.

**Wind-exposed slopes.** Where a column sits more than about 20 m above its surroundings, on ground that rises
into the prevailing storm wind (`WindField`), gaps are compressed along the wind and drawn out across it. Their
area stays the same, and the axis ratio reaches up to 2.5:1. This gives the bands of dieback that lie across the
wind in wave-regenerated fir forests (Sprugel 1976; Sato & Iwasa 1993).

## What stand age does to the trees

This follows the logic of the individual-based forest models SORTIE-ND (Pacala et al. 1993, 1996) and FORMIND
(Köhler & Huth 1998), reduced to the three growth forms each species has in the catalogue (young, mature, old
growth).

- **Density.** For the first 3 years of a gap there are no canopy trees: herbs, shrubs and seedlings take the
  light. Young trees close the gap by about 12 years. They stand up to 15 % denser than mature forest while young.
  Self-thinning then removes stems through crown competition: the existing Matérn-II thinning by crown radius
  lets more of the small crowns stand.
- **Size class.** The development age is the stand age times the site's growth (0.55 to 1, from how well the
  species fits the column), times a ±25 % spread between the trees of a cohort. Below 30 the tree is young (small
  form). From 150 it is more and more often an old-growth form, at most 35 to 100 % of trees depending on the site.
  Emergent giants need stands of 20 to 100 years and more.
- **Composition.** The canopy trees of a stand grew up in the light of its gap. That light is
  `A / (A + 80 blocks²)` at the centre of a gap of area `A`, so the gap's diameter is about one canopy height
  (Canham et al. 1990). As the stand ages, the first generation is replaced by trees that grew up in its shade,
  over about 120 years, down to 5 % of full light under a closed canopy.
  Each species' weight in the canopy lottery is multiplied by its juvenile growth at that light, cubed. The
  growth curve is SORTIE's Michaelis-Menten form `G = a·L / (a/s + L)`:
  - light-demanding species have a high asymptote `a`;
  - shade-tolerant species have a steep initial slope `s` (from the catalogue's shade tolerance `tau`; species
    with tau 0.1 and 0.9 are equal at about 30 % light);
  - cubing it stands in for growth-dependent juvenile mortality (Kobe et al. 1995).

  Big gaps therefore fill with pioneers (birch, aspen, Scots pine, larch). Small gaps and old stands fill with
  shade-tolerant spruce, fir, beech, maple and hemlock. Old-only species such as the veteran oaks need stands of
  150 years or more.
- **Saplings** on the forest floor are chosen the same way, using the light at their own spot.
- **Dead wood.** Snags come from stress (cold limit, poor site) plus senescence in stands older than 150 years.
  Fallen logs are up to three times as frequent in gaps younger than 10 to 30 years: these are the trees that
  made the gap.

## Burns and windthrow

When the disturbance field marks a column as a stand-replacing burn (crown or moderate severity) or a
windthrow patch, and that event is younger than the column's last gap, the stand age is the time since the
event:

- **The stand before it** is decided as that stand was, then handed to the disturbance veto. This lasts 40 years
  after a burn and 30 after a windthrow. The veto removes the tree, and the disturbance feature leaves a snag or
  a fallen log of the same species and size in its place:
  - after a burn, the snag is charred while the burn is under 6 years old and weathered after that. Snags fall
    with a half-life of about 5 to 6 years;
  - after a windthrow, the tree lies downwind with its root plate.

  Survivors of moderate burns stay alive. With *Dead wood: a little* about one in eight of the killed trees is left, standing
  or lying, and debris flows and landslides carry no stems down; with *Dead stands too* they do. Stems lie on any natural
  ground, grass included.
- **The young cohort** is even-aged. It is aged by the time since the event and exempt from the veto. It is
  chosen from the zone's own species at full light. Species that regenerate after fire weigh three times as much:
  serotinous or fire-adapted pines, root-suckering aspen, and light-seeded birch and larch (catalogue flags
  `pioneer`, `fire`, `clone`). In the boreal zone that means aspen, birch, Scots pine and larch.
- The regime's own cohort trees and seedlings in `DisturbanceFeature` are left out while plants by species is on,
  so there is a single source of young trees.

Previously the flora drew its fire from a separate 160-block noise. That noise put charred snags outside the real
burns, and also in worlds with forest fires switched off.

## Measured in a generated world

A 704 x 704-block forest (about 0.5 km², mostly temperate and hemiboreal broadleaf and mixed forest) near
x = 105504, z = 282144, seed 4940325895194806924 at scale 8, decided by the flora code without the model in the
loop (`FloraFeature.decideOnly`), before and after this change:

| | before (GAP/FIRE noise) | after (mosaic) |
|---|---|---|
| Canopy cover (any crown) | 68 % | 73 % |
| Canopy-gap exponent (no mature or old crown, ≥ 12 blocks², MLE) | 1.61 (616 gaps) | 1.68 (829 gaps) |
| Live trees / young form / old growth | 14 937 / 4006 / 1388 | 16 499 / 5312 / 1289 |
| Same, forest fires on: canopy cover | 52 % | 67 % |

Young trees are counted per 1000 columns: none in gaps younger than 3 years, then a dense young cohort and
self-thinning towards mature and old stands. The mean shade tolerance of the canopy rises from 0.52 in young
stands to 0.67 in old ones, while the pioneer share falls from 0.33 to 0.14.

The realized canopy-gap exponent is lower than the 1.8 of the gaps themselves, because neighbouring gaps and
the gaps between crowns merge. It is inside the 1.6 to 2.0 range of lidar surveys (Kellner & Asner 2009). With
fires on, the cover before the change was low because burn remnants and the regime's lattice cohort replaced
the flora trees. After the change, a 38-year-old burn carries a closed even-aged pioneer cohort.

## Cost

The gap list is built once per chunk (about 95 gaps reach a chunk's window), and the stand is computed only for
the columns that are asked about. The mosaic costs about 0.1 ms per chunk. Deciding a chunk's plants went from about 1.1 to 1.4 ms to about
1.5 to 2.1 ms (a busy machine, including the flora fields, without block placement). The disturbance samples of the 3 x 3
neighbouring chunks are cached and shared with the veto.

## References

- Asner, G. P. et al. (2013). Forest canopy gap distributions in the southern Peruvian Amazon. *PLoS ONE* 8: e60875.
- Bormann, F. H. & Likens, G. E. (1979). *Pattern and Process in a Forested Ecosystem*. Springer.
- Canham, C. D. et al. (1990). Light regimes beneath closed canopies and tree-fall gaps in temperate and tropical forests. *Can. J. For. Res.* 20: 620-631.
- Clauset, A., Shalizi, C. R. & Newman, M. E. J. (2009). Power-law distributions in empirical data. *SIAM Review* 51: 661-703.
- Johnson, E. A. & Van Wagner, C. E. (1985). The theory and use of two fire history models. *Can. J. For. Res.* 15: 214-220.
- Kellner, J. R. & Asner, G. P. (2009). Convergent structural responses of tropical forests to diverse disturbance regimes. *Ecology Letters* 12: 887-897.
- Kobe, R. K., Pacala, S. W., Silander, J. A. & Canham, C. D. (1995). Juvenile tree survivorship as a component of shade tolerance. *Ecol. Appl.* 5: 517-532.
- Köhler, P. & Huth, A. (1998). The effects of tree species grouping in tropical rainforest modelling: simulations with the individual-based model FORMIND. *Ecol. Model.* 109: 301-321.
- Pacala, S. W., Canham, C. D. & Silander, J. A. (1993). Forest models defined by field measurements: I. The design of a northeastern forest simulator. *Can. J. For. Res.* 23: 1980-1988.
- Pacala, S. W. et al. (1996). Forest models defined by field measurements: estimation, error analysis and dynamics. *Ecol. Monogr.* 66: 1-43.
- Runkle, J. R. (1982). Patterns of disturbance in some old-growth mesic forests of eastern North America. *Ecology* 63: 1533-1546.
- Runkle, J. R. (1985). Disturbance regimes in temperate forests. In Pickett & White (eds.), *The Ecology of Natural Disturbance and Patch Dynamics*, 17-33.
- Sato, K. & Iwasa, Y. (1993). Modeling of wave regeneration in subalpine *Abies* forests: population dynamics with spatial structure. *Ecology* 74: 1538-1550.
- Sprugel, D. G. (1976). Dynamic structure of wave-regenerated *Abies balsamea* forests in the north-eastern United States. *J. Ecol.* 64: 889-911.
- Van Wagner, C. E. (1978). Age-class distribution and the forest fire cycle. *Can. J. For. Res.* 8: 220-227.
- Watt, A. S. (1947). Pattern and process in the plant community. *J. Ecol.* 35: 1-22.
