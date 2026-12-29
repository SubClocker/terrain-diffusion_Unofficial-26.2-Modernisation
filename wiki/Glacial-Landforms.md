# Glacial Landforms

Wherever the last glaciation's ice lay, the ground shows it: steep glaciated coasts have fjords, and the ice left its
load behind as moraines, drumlins, hummocky ground, kettle holes and boulders of rock carried from far up-ice. All of it
is worked out from where the ice must have been at the last glacial maximum (LGM, about 20,000 years ago), not from
today's temperature, so it appears in the right places at every scale and on both the default and the planet worlds.

Related pages: [[Terrain and Scales]] · [[Hills and Cliffs]] (scoured rock knobs) · [[Rivers and Lakes]] · [[Geology]] · [[Ground Decorations]]

---

## Where the ice was

The ice is reconstructed from today's climate of each place, made colder as it was at the LGM:

- **Snowline (equilibrium-line altitude, ELA).** 6.5 °C colder, precipitation × 0.7; the summer temperature at the ELA
  follows Ohmura, Kasser and Funk (1992): `P = 645 + 296 T + 9 T²` (P in mm, T the summer temperature), with summer
  = annual mean + 1.35 standard deviations.
- **Valley glaciers** fill the valleys of mountains whose highest ground (within 1.2 km) rises above the ELA, and
  reach down to the toe given by a toe-to-headwall altitude ratio of 0.45: `toe = (ELA − 0.45 headwall) / 0.55`.
- **Ice sheets** cover the lowlands where today's sea-level temperature is below about 6 °C (the middle of a 4–8 °C
  ramp). For the deposits, the edge of the sheet also follows the ground: an ice surface with Nye's (1951) plastic
  profile (see [Ice flow](#ice-flow)) is hung on that 6 °C line, `4.7 √d` metres above the ground averaged over
  1.4 km at d metres inside it and as far below it at d metres outside (up to 3 km), in the way Benn and Hulton (2010)
  reconstruct former ice surfaces. Ground below that surface was under ice, so the margin pushes out in lobes along
  valleys and lowlands and bends back around hills.
- **Today's glaciers** are left as they are: nothing below is carved or deposited inside them.

For the deposits, each 30 m point is classed as ice sheet, valley glacier tongue (the ground the full trough cut would
lower, also where that cut is not made; or, for glaciers too thin to cut a trough, the valley floors between the ELA and
the toe), accumulation area (other glaciated ground above the LGM ELA), today's ice, or ice-free. The former ice extent
is their union; distances to its edge are exact Euclidean distances.

## Troughs and fjords

Near the sea, valleys that held glaciers are re-cut from V to U: all of the cut within 2.4 km of the sea, less and less
of it up to 3.3 km, none further inland. (Older worlds have it everywhere: see [below](#valleys-far-from-the-sea).) The
trough axes are the valley bottoms of a 600 m parabolic closing that the 1.5 km closing shows to be deep (ice thickness
H = valley depth, more than 100 m) and that run on for more than 2.4 km. The cross-section is
`E = F − D + (H + D) p(d / W)`, flat over the inner 40 % and a power 2.5 beyond, with half-width `W = 1.7 H` and
over-deepening `D = 0.45 H` (up to `1.0 H` near a glaciated coast, 0.4 of that at the mouth: the fjord sill).
Tributaries are deepened less and hang above the main trough. The ground is only ever lowered; the small relief of the
model is kept on the walls.

### Valleys far from the sea

In worlds made before, the ice cut its troughs inland as well. That made cliffs no mountains have: seen from above,
bays with a flat floor and one even rim, and walls of up to 2,400 m. New worlds leave the valleys as the terrain model
makes them, for it already gives valleys that held ice a broad floor: at a tenth of their depth they are 0.30 of their
full width across (half of 1,371 cross-sections). A parabola has 0.32, a V 0.10, and valleys without ice in the same
mountains 0.15 (4,003 sections).

Two stretches of a planet world (1,357 and 413 km²), measured on the 30 m ground before the rivers are laid, against
five real ranges (Teton, Wind River, Glacier National Park, San Juan and Picket Range, 907 km² each, on 30 m means of
the national 10 m elevation model):

| | With troughs inland | New worlds | Real ranges |
|---|---|---|---|
| Tallest wall (connected ground over 70°) | 1,645 and 2,427 m | 376 and 879 m | 728 m at most |
| Of nine measures of walls and cross-sections, outside what the real ranges have | 6 and 6 | 1 and 2 | |
| Flat valley floors (under 5°, within 300 m of the valley's axis) | 2.4 and 2.0 % | 1.6 and 1.7 % | 2.8 to 6.0 % |
| Moraines (2 m high and more) | 22.0 and 7.7 km² | 22.2 and 7.8 km² | |

Higher up the difference is larger. In one place on another planet (33 km² at about 6,900 m) 0.5 to 0.7 % of the ground
was steeper than 80° with the troughs. New worlds have 0.04 to 0.06 % there, the same as the terrain model alone.

What new worlds still miss is the terrain model's own ground: rims at too even a distance from the valley's axis in both
stretches, and the tallest wall in the second one.

What is lost with the cut:

- **Flat floors.** Mountain valleys inland had fewer of them than real ones before, and have fewer still now.
- **Rock basins.** 24 to 36 closed hollows (2 m deep and more, half a hectare and more) in 1,000 km² that the cut had
  made, and with them the lakes and marshes that would have filled some of them.
- **Hanging side valleys** inland, as far as the cut made them.

Moraines, drumlins, hummocky ground, kettle holes and erratics lie where they did: they follow from where the ice was,
not from the cut.

A world keeps the form it was made with. **Re-create** in the list of worlds makes a new world: it takes over your
choices, not the older form of the valleys.

## Moraines

Moraines are ridges of debris built where the ice ended. They are drawn only where the ice margin lay in the glacier's
**ablation zone** (below the ELA): the end (terminal) and lateral moraines of every valley tongue, and the end moraine
of the ice sheet. The snowline edge of an accumulation area, and the edges of today's glaciers, get none.

- **Profile.** `h = Hm (1 − t²)²`, `t = (s − 0.6 w) / w`, with `s` the distance outside the ice margin, so the crest
  stands just outside the former ice and the inner slope reaches under it.
- **Valley glaciers.** Height `Hm = 0.05 H` (H the glacier's thickness), between **5 and 50 m**; half-width
  `w = max(60 m, 2.5 Hm)`, side slopes of roughly 20–30°. A glacier too thin for a trough takes its valley's depth as
  H. Valley moraines fade out on ground steeper than about 14–24°, where they would not stay.
- **Ice sheet.** Broad end-moraine belts, 20 m high and about 640 m wide.
- Moraines vary in height along their length and have **gaps** (about one in seven stretches), as real ones are
  breached and worn.
- **Recessional moraines** mark stillstands during the retreat. For valley glaciers there are three, after the Alpine
  Lateglacial sequence (Gschnitz, Clavadel/Daun, Egesen stadials; Ivy-Ochs et al. 2008): the snowline rose by 30 %,
  55 % and 80 % of the LGM lowering, and each stage's toe follows from the same toe-to-headwall ratio. Where a trough's
  axis falls below a stage's toe the snout stood; its moraine is an arc of radius 0.6 × the trough half-width round
  that point, on the down-valley side and across the trough floor, 0.6, 0.45 and 0.35 as high as the LGM moraine. The
  ice sheet has two recessional end moraines where its margin stood 1 and 2 °C colder (14 m high).
- **Moraine-dammed lakes.** Moraines are part of the 30 m terrain that rivers and lakes are laid on. Where a river
  meets one, it cuts a notch through it if it can; behind a higher moraine it fills a lake up to its outlet and flows
  on from there (see [[Rivers and Lakes]]: sills, ponds and lakes). Rivers always get out.

## Drumlins

Drumlins are streamlined hills moulded under fast-flowing ice. They are drawn on **low-relief ice-sheet beds**: at
least 2 km inside the ice-sheet margin, valley depth under 45 m and slope under 4 %, in fields that cover about a third
of such ground.

- **Sizes** after Clark et al. (2009), who measured 58,983 British drumlins: length log-normal with median 560 m
  (mean about 630 m), kept within 250–1200 m; elongation (length / width) log-normal with median 2.7 (mean about 2.9),
  within 1.6–6; width = length / elongation, at least 90 m (three 30 m model pixels, the finest the terrain holds).
- **Height** 0.034 × width (mean about 7 m, after Spagnolo et al. 2012), within 2–25 m.
- **Spacing**: one candidate on each 480 m cell (jittered), 85 % of them built inside a field, about 3.7 per km².
- **Shape**: Chorley's (1959) egg form: blunt stoss end facing up-ice, tapering tail down-ice (half-width narrowing
  from 1.3 to 0.7 of its mean), summit a fifth of the way up-ice of the centre; height `H q^1.5`.
- **Alignment** with the ice flow (below).

## Ice flow

Under the ice sheet the surface is Nye's (1951) perfectly plastic profile, `H = √(2 τ₀ d / (ρ g))` with τ₀ = 100 kPa,
d the distance in from the margin, laid on the bed at the coarse model's 7.7 km resolution (an ice sheet feels its bed
only over several ice thicknesses). The ice flows down that surface: towards the margin, steered by the large-scale
relief. Valley glaciers flow down their trough axes; ice caps down their slopes.

## Hummocky moraine and kettle holes

Only inside the former ice extent (before, this fine relief followed today's temperature):

- **Hummocky moraine** (dead-ice topography): low mounds some 95 m apart, 0.6 m high, with hollows between them less than
  half as deep, on the valley tongues below the ELA and in a belt 0.3–2.5 km (fading out by 4 km) inside the ice-sheet
  margin; weaker (30 %) over the rest of the ice-sheet bed, and on the moraines themselves. In rare **fields of dead ice**,
  on some 3 to 6 % of that ground, the mounds are 2.2 m high and the hollows as deep.
- **Kettle holes**, where blocks of buried ice melted out: round bowls 25–90 m across and up to 7 m deep, in the same
  belt and on the tongues. In most regions there are one or two to the km², in the fields of dead ice some 17 to 40.

How often they stand was counted on real ground: see "Hollows and mounds of flat ground" in [[Hills and Cliffs]]. Worlds made
up to preview 38 keep the older ones, up to 5 m high every 50 m.

These are part of the block-scale relief (worlds with detailed relief).

## Erratics

Boulders of rock foreign to where they lie, carried down-ice. Following Clark's (1987) dispersal-train model, the
share of a source's debris falls off exponentially down-ice, `C(x) = C₀ exp(−ln 2 · x / x½)`, with half-distances of a
few km. Each boulder of the till is given a travel distance from that exponential (x½ = 4 km for granite and gneiss,
3.2 km for volcanic rock, 1.6 km for sandstone and limestone, which break up sooner) and its rock is the geological
province that far up the ice flow. If that is the local province it is ordinary local till; if not, it is an **erratic**
and is placed. So erratics gather in trains a few km long down-ice of every change of bedrock, as in nature. Soft
sediment gives no boulders.

- Sizes follow a power law, `N(≥ D) = 400 (D / 1 m)^−2.5` per km² of former ice.
- Boulders smaller than about one block are the decoration boulder of the rock; larger ones (up to 12 m) are solid,
  slightly flattened blobs of granite, diorite, smooth basalt, andesite, calcite, stone, sandstone or deepslate, set a
  third into the ground.
- Never in water, river channels, settlements or structures; not on cliffs.

## Settings

| Key | Default | Effect |
|---|---|---|
| `worldgen.glacial_deposits` | `true` | Moraines, drumlins, hummocky moraine, kettles and erratics. `false` keeps the troughs and fjords only. |

## Limitations

- **Fjords keep the fault that was taken away inland**: their walls are too even and too tall (up to 960 m at one
  measured coast). They have not been compared with real fjords yet.
- The ice-sheet margin starts from an isotherm of the coarse (7.7 km) climate grid, so over flat ground its end
  moraines are long, gently kinked lines; the topographic lobes only bend it where the relief is 100 m or more. The
  trough cut (GlacialSculpt) still uses the plain temperature ramp.
- Eskers (ridges of the ice's meltwater tunnels) are not drawn.
- Moraines, drumlins and lakes are on the 30 m model grid: the smallest drumlins (under ~90 m wide) and moraines under
  ~5 m are not represented, and moraine ridges are smooth rather than bouldery.
- Kettle holes are dry hollows; only the hydrology's lakes hold water.

## References

- Benn, D. I. and Hulton, N. R. J. (2010). An Excel spreadsheet program for reconstructing the surface profile of
  former mountain glaciers and ice caps. *Computers & Geosciences* 36, 605–610.
- Chorley, R. J. (1959). The shape of drumlins. *Journal of Glaciology* 3, 339–344.
- Clark, C. D., Hughes, A. L. C., Greenwood, S. L., Spagnolo, M. and Ng, F. S. L. (2009). Size and shape
  characteristics of drumlins, derived from a large sample, and associated scaling laws. *Quaternary Science Reviews*
  28, 677–692.
- Clark, P. U. (1987). Subglacial sediment dispersal and till composition. *Journal of Geology* 95, 527–541.
- Ivy-Ochs, S., Kerschner, H., Reuther, A., et al. (2008). Chronology of the last glacial cycle in the European Alps.
  *Journal of Quaternary Science* 23, 559–573.
- Nye, J. F. (1951). The flow of glaciers and ice-sheets as a problem in plasticity. *Proceedings of the Royal
  Society A* 207, 554–572.
- Ohmura, A., Kasser, P. and Funk, M. (1992). Climate at the equilibrium line of glaciers. *Journal of Glaciology* 38,
  397–411.
- Spagnolo, M., Clark, C. D. and Hughes, A. L. C. (2012). Drumlin relief. *Geomorphology* 153–154, 179–191.
