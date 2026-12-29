# Plate Tectonics

Planet worlds can take their mountain ranges, plateaus, old worn ranges and their sea floor from simulated plate
motions and the erosion of what those motions raise, instead of from rules that read the shape of the coasts. The
continents themselves (where land and sea are) do not change: the plates are built around them.

Option: `worldgen.planet_tectonics` in `config/terrain-diffusion-mc.properties` (**on by default**; `false` gives the
placed relief: ranges by the coasts' rules, uplands, basins and hills from noise). It is read when a planet world is
created and stored with the world, so a world keeps the relief it was made with. Worlds made before the option existed
keep the placed relief. Worlds made with the first version of the plates keep those, with their ranges, to the last block:
the margins, trenches and collisions described below as "now", and the whole of the erosion below, are for new worlds. (The
first version wore its ranges down on the plates' own 30 km grid, and the terrain model drew what lay inside a cell.) A
config file written by an older version keeps the value it has.

Related pages: [[Terrain and Scales]] · [[Geology]] · [[Rivers and Lakes]]

---

## What is simulated

Everything runs once, when the world's planet map is built, on a grid of about 30 km cells (1296 x 651 cells over
the sphere, wrapping east-west); the erosion of the land runs on 7.7 km cells, the size of the hint map itself. The finished map is
kept with the world, see [Kept with the world](#kept-with-the-world).

### Plates and their motions

After Cortial, Peytavie, Galin and Guérin (2019), *Procedural Tectonic Planets*, Computer Graphics Forum 38(2):

- **Plates.** Each continent of at least 2 million km² (land and its shelf) is the core of a continental plate; large
  ones (from 26 million km²) are split along irregular lines into two to five plates, about one per 35 million km². Oceanic plates grow from seeds far from the continents. All plates
  grow together over the sphere with noisy speeds, so their boundaries are irregular, not straight Voronoi edges.
  Of the continental margins the two fifths that face the widest ocean are where an oceanic plate meets the
  continent (active margins): the water in front of them is closed to the continent's own plate, so the trench lies at
  the foot of the margin. The others stay inside the continent's own plate (passive margins, like the Atlantic
  coasts). A margin is of one kind over long stretches: the width of the ocean it faces, and then its kind, are
  averaged along it over some 1,200 km. In the open water the borders are smoothed (tongues of a plate narrower than
  some 200 km go).
- **Motions.** Each plate turns about its own Euler pole. The poles are solved together (least squares) so that each
  kind of boundary moves in a plausible way: ocean under continent converges at 50-90 mm/yr, ridges spread at
  20-140 mm/yr, continents collide at 25-45 mm/yr or rift apart slowly. No motion meets every boundary's wish; a
  suture meant to close counts four times its length (a choice of the mod), because the long trenches round the
  continents would outvote it. The Earth does not grow, so what the ridges are asked to open is scaled down to what
  the trenches and belts are asked to close. The poles are then solved again five times, and each time a boundary in
  the water that runs against its wish (a ridge that would close, a trench that would open) weighs six times as much
  and is asked to stand still: sliding past each other is allowed, a trench without a cause in mid-ocean is not. The
  velocity of every boundary point then follows from the poles, and the boundary is classified as convergent,
  divergent or transform from its own velocity.
- **How that compares with Earth.** Means of 21 seeds (first version) and 8 seeds (now). *Earth's side is
  measured on lines drawn by hand for this purpose, not on a published set of plate boundaries: good to about a fifth,
  not better.*

  | | Earth (hand-drawn) | first version | now |
  |---|---|---|---|
  | land within 500 km of a trench | 9.3 % | 2.2 % | 10.2 % |
  | land within 500 km of a running collision | 11.8 % | 3.9 % | 8.6 % |
  | trenches at a continent's margin, land within 300 km, km | 41,500 | 7,000 | 40,900 |
  | trenches off the continents' margins, km | few | 38,900 | 25,400 |
  | all trenches, km | 43,800 | 57,900 | 83,000 |

  What does not match: there are nearly twice as many trenches as on Earth, a third of them in the open ocean. They
  come from plates that turn as stiff caps: one that closes on a continent at one end often closes on an oceanic plate
  at the other. Such trenches make island arcs only near land and on long fronts (see below) and leave the continents
  alone.

### What each boundary does

- **Ocean under continent (subduction):** a trench offshore, a volcanic cordillera 120-260 km inland and, when the
  upper plate pushes against the trench, a wide belt of shortening behind it (Uyeda and Kanamori 1979: compressive
  "Chilean" against extensional "Mariana" type margins). Andes, Cascades. The arc thickens at up to 250 m/Myr, or 44 km3
  of magma per km of arc and Myr: between the flare-ups (70-90, some 30 Myr long) and the lulls (under 20) of real arcs
  (Paterson and Ducea 2015). The belt behind it thickens at up to 450 m/Myr (the central Andes shortened by some 300 km
  in 50 Myr: Giambiagi et al. 2022). Only the coast that faces the trench gets an arc (the first land met going inland from
  it; none if a sea of more than 700-1,000 km lies between), the other coasts of the same land are passive margins.
- **Ocean under ocean:** a trench and an island-arc ridge on the younger plate, or on the plate that carries a continent
  if a sea of more than 700-1,000 km lies between (the Marianas). Both die out over some 400 km towards the
  ends of the subduction zone, and a zone shorter than about 500 km has hardly an arc.
- **Continent against continent:** a belt whose size follows how much the plates have shortened since they met (see
  *Collision belts* below): a narrow Alpine wedge, or a wedge with a high plateau behind it (Himalaya and Tibet).
- **Continental rift:** twin shoulders with a floor between them, on a broad dome. East Africa.
- **Mid-ocean ridges:** segmented spreading axes offset by transform faults; the sea floor's age is its distance
  from the ridge over the half rate, offset by each segment along the plates' flow lines, and its depth follows the cooling of the plate (see *The sea
  floor* below).
- **Hotspots:** 10-15 fixed plumes. Under the ocean each leaves a swell and a chain of discrete volcanoes along its
  plate's track (Hawaii-Emperor; see *The sea floor*); under a continent, a swell with a volcanic field (see
  *Continental volcanism* below).
- **Old orogens:** the large continents are themselves assembled from older blocks: their sutures carry ranges that
  stopped growing 60-490 Myr ago and have been wearing down since (from Verkhoyansk to the Urals, Appalachians and
  Caledonides), or in the Precambrian and are worn flat. Passive
  margins carry the rift shoulder their ocean left when it opened (Great Escarpment, Western Ghats).

### Collision belts: Alps or Tibet

Each collision has a start time: the ocean between the two continents closed first at one end of the belt and last at
the other (scissor closure), so the time since collision grows along the belt. A belt also grows in length as the ocean
closes, so long ones are old: 4-15 Myr under about 500 km of length, 15-50 Myr over 1,500 km, and 0.6 of that at the end
that closed last. (The ages of Earth's collisions behind this, India about 50 Myr, the Alps 35, Taiwan and Timor 4-5, are
general knowledge.) The shortening since then (convergence rate x time) brings in
crust; half of it thickens the belt, the rest is subducted or pushed out sideways. The India-Asia budgets leave 50 to 100 %
at the surface: about half is missing (Ingalls et al. 2016), or 40-50 % of India's crust and 3 % of Asia's (Replumaz et
al. 2010), or 30 % of an average crust and none of a thin one (Yakovlev and Clark 2014). What rivers carry off is not
part of this share: the erosion run takes it (below), about a third of what the collisions give (on two planets 65 and
69 % of it still stand).

- While the belt holds little crust it is a **doubly vergent critical wedge** (Willett, Beaumont and Fullsack 1993): a
  gentler pro-wedge over the lower plate (60 % of its width) and a steeper retro-wedge on the upper plate, growing
  self-similarly, its width as the square root of the crust it holds. A collision with 100-350 km of shortening gives a
  belt 150-260 km across with no plateau, its crust up to 50-60 km thick (Alps, Pyrenees, Caucasus).
- When its core reaches the thickest crust the lithosphere can hold (20-30 km of extra crust, more for faster
  convergence: the gravitational limit of a thin viscous sheet, England and Houseman 1986), the wedge stops growing
  and further crust builds a **plateau** behind the retro-wedge on the upper plate (Vanderhaeghe et al. 2003). Its
  width is capped at about half the length of the colliding front (an indenter deforms its foreland over a distance
  comparable to its own width: Houseman and England 1986); crust beyond that escapes sideways. The plateau is not
  a table: it grew outwards in steps, each a thrust range on an old terrane suture with a basin behind it (Tapponnier
  et al. 2001), so its top carries ranges about 280 km apart, 1.5-2 km above the basins between them.

So a short or slow collision (a microplate, a narrow ocean closing) builds an Alpine belt, and only a long, fast one
builds a Tibet; the same belt can be Alpine at its young end and carry a plateau at its old end. The belt bows round
the colliding front, as the Alps round Adria. The thickening is run forward in time with the belt's growth.

### Flat slabs: the Laramide

Where buoyant sea floor reaches a trench under a continent (the aseismic ridge a hotspot track forms, or one of the
world's 0-2 oceanic plateaus), and the continent's plate advances on the trench, the slab flattens under the continent
(Gutscher, Spakman, Bijwaard and Engdahl 2000; van Hunen, van den Berg and Vlaar 2002). Along that stretch:

- the **arc goes out** (no mantle wedge above a flat slab);
- the flat slab drags the base of the upper plate 650-1,300 km inland, and the crust shortens over that whole width
  (Bird 1998, for the Laramide), rising by about a kilometre;
- on it stand **basement uplifts**: asymmetric arches with a steep reverse-faulted front, 150-200 km apart (the
  spacing of lithospheric buckling: Tikoff and Maxson 2001), striking along the margin in en echelon segments, with
  flat basins between them (Wind River, Bighorn, Powder River; the Sierras Pampeanas today);
- some flat slabs are past: they flattened 75-40 Myr ago and have since rolled back. The arc is back, the uplifts are
  worn, and between the arc and the uplifts basin and range is favoured (the Great Basin).

### Intraplate ranges: inverted rifts and sutures

Compression from a collision or a compressive (Andean) margin is carried into its plate, fading with distance over a
length set by the length of the pushing boundary (in a thin viscous sheet, about a third of the wavelength of the
boundary's velocity, shorter as the stress exponent grows, as 1/sqrt(n): England, Houseman and Sonder 1985; here n =
3). Continents keep weak zones: the old sutures, and **failed rift arms** that run 450-1,100 km inland from passive
margins (the third arm of a triple junction that stopped: Burke and Dewey 1973). Where the transmitted compression is
strong and strikes across a weak zone, the zone **inverts** (Ziegler, Cloetingh and van Wees 1995): a range about 100
km wide and 2-4 km high rises over it in the last 25 Myr while the strong crust round it stays low. High Atlas, Tian
Shan, Pyrenees.

### Continental volcanism

A plume under a continent lifts a swell whose cross-section follows the plume's buoyancy flux and the speed of the
plate over it, `B = rho_m W E v` (Sleep 1990), its width growing as the square root of the flux: a few hundred metres
to about a kilometre over 250-700 km. Besides the hotspots, one or two small plumes rise under old orogens, whose
lithosphere is thin and faulted (the Cenozoic volcanism of Variscan Europe: Massif Central, Eifel). Over each plume:

- a **volcanic field** 90-320 km across, with scoria cones and maars at the block scale (see *Below the 30 km grid*)
  and a large strato-shield volcano in its middle (Cantal, Mont Dore);
- volcanic bedrock;
- a plume with a large head (high flux) erupted a **flood basalt** 15-60 Myr ago, since carried away by the plate: a
  lava plateau 500-1,100 km across, 0.7-1.6 km thick, flat-topped and stepped at its edges (Deccan, Columbia River).

Volcanic arcs carry stratovolcanoes on the cordillera, above the slab where it is 100-120 km deep, and none over a
flat slab (see *Arc volcanoes* below).

### The sea floor

The sea floor is evaluated at every position from a few smooth fields on the 30 km grid and exact geometry (segments,
boundary curves, volcano positions), so none of it shows the grid: no staircase along trenches, ridges or the age steps
between plates, at any zoom.

**Plate boundaries as curves.** Each boundary's grid edges are smoothed along the boundary (a Gaussian of 32 km over
the edges of the same pair of plates), and the signed distance from a boundary is a moving-least-squares fit of the
smoothed edges' tangent lines, weighted by how far along the boundary each is (38 km). Near a boundary, which plate
(and so which age) a position belongs to is the sign of that distance; trenches and island arcs are placed by it.

**Ridges and flow lines.** Two plates that spread apart turn about their relative Euler pole E. Their sea floor moves
along small circles about E (the flow lines, which transform faults and fracture zones follow), and a segment of ridge
that spreads orthogonally lies on a great circle through E. So in E's frame (colatitude theta, longitude phi) a ridge is
a staircase: segments at constant phi, joined by transform faults at constant theta. The transforms cut the ridge
into stretches of theta after Macdonald, Scheirer and Carbotte (1991): first-order segments, bounded by transform
faults, 400 +- 200 km long on slow and 600 +- 300 km on fast ridges; inside them second-order segments 50 +- 30 km
(slow) to 140 +- 90 km (fast) long, offset 2-30 km without a transform.

The age of the sea floor is its distance from the plates' divergent boundary over the half spreading rate (shortest
paths through its plate, the rate smoothed over about 1,000 km of ridge), so the ridge crest stays on the boundary.
Each first-order segment is then displaced along the flow lines by its own offset delta (normal, sd 45 km, at most
120 km, so neighbours differ by about 50 km, the typical transform offset), which moves the isochrons on its flanks:
crust of one plate is younger by `c = delta / h` (h the half rate), of the other older. The shift fades in near the
axis, `age' = a - c S(a / 2|c|)` with S the smoothstep (monotonic in a, so no crust gets younger away from the
ridge). Across a fracture zone the age therefore steps by the offset difference over the half rate, as observed (the
Mendocino and Murray fracture zones of the Pacific), and the step runs along the small circle about the pole across
the plate.

**Depth.** GDH1 (Stein and Stein 1992), which fits both depths and heat flow better than the earlier plate model of
Parsons and Sclater (1977) used before:

    d = 2600 + 365 sqrt(t)            t < 20 Myr
    d = 5651 - 2473 exp(-0.0278 t)    t >= 20 Myr        (m, t the age in Myr)

**Ridge axes** by spreading rate (Macdonald 1982; Small 1994, who found the change from rift valley to axial high at
about 60-80 mm/yr full rate): above about 90 mm/yr an axial high 330 m high and about 15 km wide; below about 60 mm/yr
a rift valley 1.3 km deep, its inner floor 10 km wide, with rift mountains 20 km either side, deepening by up to 60 %
towards the transforms (the nodal deeps of slow ridges). Transform valleys on the active part of each transform
(0.7-2 km deep, deepest at slow ridges), and fracture zone troughs beyond it (250-700 m, shallowing with age).

**Abyssal hills** (drawn at the native 30 m scale, below what the 7.7 km hint holds): a band-limited fractal field in
each segment's frame, across strike along the flow line and along strike along the axis, with the von Karman
statistics of Goff and Jordan (1988) (Hurst number 0.8, fractal dimension 2.2) and the dependence on half spreading
rate h (mm/yr) Goff (1991) found:

    rms height        H  = 40 + 330 exp(-h/20) m      (about 220 m at 10 mm/yr, 60 m at 60 mm/yr)
    width across      wn = 1.5 + 3.5 exp(-h/20) km
    width along       ws = (2.5 to 5) wn               (more elongated at fast ridges)

buried by pelagic sediment as the crust ages (`0.3 + 0.7 exp(-age/60)`). They fade in below 1,500 m of water.

**Trenches** at the smoothed boundary, the subducting plate bent as a broken elastic plate (Caldwell, Haxby, Karig
and Turcotte 1976; Turcotte and Schubert 2002): `w(x) = -w0 exp(-x/a) cos(x/a)` seaward of the axis, which puts the
outer rise at `x = 3 pi a / 4`, with the flexural parameter `a = (4D / ((rho_m - rho_w) g))^(1/4)` of the plate's
elastic thickness at the trench (below), so old plates have wide, low outer rises 150-250 km out and young ones narrow
ones. The trench depth w0 grows with the convergence rate and the slab's age (to 3.6 km), and the inner wall rises over
about 50 km.

**Elastic thickness.** The depth of the 450 degC isotherm of a cooling plate (Watts 2001),
`Te = 2 erfinv(450/1365) sqrt(kappa t) = 3.4 sqrt(t)` km (t in Myr, capped at 40 km), rigidity
`D = E Te^3 / (12 (1 - nu^2))` with E = 100 GPa, nu = 0.25.

**Hotspot chains.** Each oceanic plume has a buoyancy flux B drawn from Sleep (1990)'s list of oceanic hotspots
(lognormal, median 1.5 Mg/s, Hawaii 8.7), and its plate's track over it has two stages: plates change their motion
from time to time (the Hawaiian-Emperor bend, about 47 Myr ago), so with odds 0.6 a plate's earlier motion (before a
time 25-60 Myr ago) turned 20-60 degrees about the plate's centre and was 0.6-1.2 times as fast. The chain is a string
of discrete volcanoes:

- **Spacing** a fraction of the flexural parameter of the plate at loading: volcanoes rise where the flexural stress of
  the last load lets magma through (ten Brink 1991, who found volcano spacing along chains grows with the plate's
  elastic thickness; Hieronymus and Bercovici 1999). Spacing along the track 0.6 l with
  `l = (D / ((rho_m - rho_fill) g))^(1/4)`, irregular (gamma distributed, coefficient of variation 0.4).
- **Two lines** on strong plumes (B >= 2.5 Mg/s): new volcanoes alternate between two lines either side of the track
  (Hawaii's Loa and Kea trends; Hieronymus and Bercovici 1999), switching sides four times in five.
- **Volumes** from the plume's volume flux, 1500 B km3/Myr, varying two- to threefold over 10-30 Myr (Van Ark and Lin
  2004 found such changes along the Hawaiian-Emperor chain), times the time since the last volcano, with a lognormal
  scatter (sigma 0.6). Shapes `z = h (1 - (r/R)^1.5)^1.8`, height 0.16-0.2 of the base radius (Smith 1988). So a slow
  plate over a strong plume grows a large shield island at the active end, and weak plumes make seamount chains.
- **Flexure.** Each volcano loads the plate with its weight, `P = (rho_v - rho_w) g V`, and the plate bends as a thin
  elastic plate under a point load (Hertz 1884; Watts 2001): `w(r) = (P l^2 / 8D) kei(r/l) / kei(0)`, a moat round the
  volcano and a low arch beyond 3.9 l, with the elastic thickness of the plate when it was loaded.
- **Subsidence and reefs.** A volcano forms on the swell over the plume, then sinks with its plate (GDH1 from its age
  at loading), with the decay of the swell (18 Myr) and with the load of the younger volcanoes beside it. Above the sea
  it is worn down (e-folding 6 Myr) until the waves plane it off at sea level. A planed volcano in warm water keeps a
  coral reef at sea level, growing faster than it sinks: an **atoll**. When its plate carries it into water colder than
  the Darwin point (Darwin 1842; Grigg 1982, Kure atoll at 28.5 N; here an annual mean sea temperature of 20.5 degC
  in the world's own climate, read along the volcano's track), the reef drowns and the flat-topped volcano sinks: a
  **guyot**. Volcanoes planed in cold water become guyots directly; those that never reached the surface stay pointed
  seamounts.
- **The swell** (Sleep 1990): cross-section `B / ((rho_m - rho_w) v)`, 150-450 km wide (wider for stronger plumes),
  starting 250 km ahead of the plume and decaying over 18 Myr behind it.

The tracks are also the aseismic ridges that make flat slabs where they reach a trench (above).

**Island arcs** on oceanic upper plates: a ridge above the slab with volcanoes on it, placed as arc volcanoes are on
land (next section), volumes lognormal round 350 km3, so many stand above the sea as islands.

### Atolls

New worlds with plates have real atolls: a ring of coral with sandy islets on it, a lagoon in the middle and deep water all round.
You can turn them off when you create the world (Atolls, on by default). Worlds made before keep their banks under water, and their
ground does not change.

**Where they stand.** Reefs follow a rule, not a simulation: chosen after two growth models had failed their tests, with six chosen numbers.
It gave the right kind of reef for 7 of 8 real islands; the islands' age alone would do as well. The rule weighs how fast
a volcano sinks against how fast a reef can grow in water that warm, and the sea stands high for only a tenth of the time. A volcano that sinks
slowly in warm water keeps its reef and gets a ring; one that sinks too fast drowns and stays a bank under water. Five planets we counted had 208 atolls together, and one of the five had none. The rule also says when a reef begins late, but that part has not
been tested. Reefs round islands that still stand above the water (fringing and barrier reefs) are not made yet.
The [Explorer](HUD-Settings-and-Maps.md) marks them with a small ring under *Landmasses & peaks*; click one for its name and size.

**What they look like.** The width of the rim and the depth of the lagoon come from a growth model along one section of the
reef; the size of the ring, the warmth, the sinking, the waves and the tide come from the planet. One number of the growth model is fitted to
the rim of Rangiroa. The outline of the ring and the lengths of its islets are drawn by the seed, with the spread measured on 8 real atolls.
How many deep passes stay open follows the tide.

**The slope to the deep sea** follows Bikini, measured on 24 profiles and published in 1954. Down to 366 m it falls by 37.5 degrees on average, steeper in the lee than to
windward and steepest off the points of the ring. Where the ring bends inwards on the windward side, a terrace some 15 m deep lies in front of the reef, up to 365 m wide at
Bikini and at most 8 % of the ring's radius here. In the lee parts of the edge have slid off and left cliffs. Sand runs down in gullies 170 to 600 m wide and 3 to 30 m deep, as
measured on another atoll, Xuande. Two parts are ours. How much the steepness changes from place to place was worked out from the mean and the steepest of the 24 profiles, since the paper does not say; 23 profiles redrawn later from
one of its figures spread by 8.8 degrees, ours by 7.6.
How many gullies and slides there are and the ledges are chosen by hand.
Deeper than 366 m the slope is the drowned volcano itself. The terrain model is told that a volcano stands there but does not draw one: under the one atoll looked at it left flat sea floor
5,400 m deep. So the reef's rule builds the volcano as well. Its side gets flatter with depth, by 25, 20, 15 and 14 degrees, the averages of six atolls in the same paper. It stays at 14 degrees down to the sea floor,
which it reaches 12 to 29 km from the reef, and bends into it without an edge. The real slopes flatten further, to 10 and 5 degrees. In some directions the side is steeper and in others flatter, by a fifth, as on the redrawn profiles of Bikini.
Land, coasts and sea bed less than 366 m deep round an atoll keep their height.
In a world the volcano looks far lower than it is, since the deep sea is squeezed at scales 1 to 8 ([Terrain and Scales](Terrain-and-Scales.md)): sea floor 5,420 m down lies about 70 blocks under the surface.
Under most atolls you will find a gentle rise. Only a 1:1 world (1 block = 1 metre) shows its full height.
The numbers are from Bikini, one atoll, and were tried on Rongelap (table below): on average ours are too steep for Rongelap, by a little more than they differ among themselves.

**Coral on the flat** lies in zones, as on the traverses walked over the reefs of Bikini. Behind the strip where the waves break comes a dense belt, 6 to 64 m wide and 40 to 75 % coral.
Behind each groove of the front it goes on inwards as a line. Then follow small round colonies of mostly blue coral, 10 %, and the wide main flat, almost bare, with a last thin strip
of coral before an islet's beach. In the lee large heads stand all over the flat. The colonies gather in groups some 50 m across, with bare floor between them. The groups, the 15 % in the lee, the length of the lines
and how much of the flat each zone takes are chosen by hand.
At large blocks the belt is at least one and a half blocks wide, so that it does not break up, and the lines are left out below scale 4.

**What grows on the islets** follows the mod's own rule for plants, by climate: mostly coconut palms, with figs and a few others between them. The beach is bare, and
40 m from the shore they stand as thick as they can. The ground is salt at the shore and fresh in the middle, as under real islets, where rain
floats on the sea water (measured at Laura on Majuro: fresh up to 30 m from the lagoon). That keeps mangroves to the edge.
In the water of the reef nothing stands but a few mangroves in the quiet strip between an islet and the lagoon.

**Set by hand:** the height of the islets, their distance from the edge, the strip where the waves break, the grooves on the front, the heads
in the lagoon, the size of a deep pass and where it lies. All but the last lie within what was measured on real reefs, mostly on Bikini and its neighbours; the grooves are about
twice as far apart as real ones, because a real groove is narrower than a block at most scales. Which coral stands where outside the flat (robust kinds and dead rock where the waves break, branching kinds behind it) is general knowledge. That an islet stands at least one whole block above the water at every scale
is a choice for the game: at scale 8 its true 3 m would vanish.

**Mind the heads when you sail a lagoon.** They end at any depth, as on Enewetak, and a few come up to within a block of the surface: at scale 8 two in the middle
lagoon and 138 in the largest, at scale 4 six and 332, at scale 2 fourteen and 705 (counted in the 64 atolls of the test planet, which hold 12,124 heads). None comes closer
than 1 m to the surface.

**Compared with real atolls:**

| | Ours | Real | |
|---|---|---|---|
| Width of the rim, six atolls | 550-900 m | 300-1,100 m | fits |
| Rim of Bikini, all sides together | 575 m | about 800 m | fits, but the real one is narrow to the south and wide to the north, ours the same all round |
| Deepest place in the lagoon: Bikini | 47 m | 59 m | 21 % too shallow |
| Takapoto | 35 m | 43 m | 19 % too shallow |
| Enewetak | 50 m | 64 m | 21 % too shallow |
| Rongelap | 51 m | 63 m | 19 % too shallow |
| Raroia | 46 m | 68 m | **misses**, 32 % too shallow |
| Takaroa | 32 m | 48 m | **misses**, 33 % too shallow |
| Rangiroa | 56 m | 38 or 63 m | two sources disagree |
| Outer slope down to 366 m, on average | 37.3 degrees; 36.1-38.3 on 20 others | Bikini 37.5; Rongelap 35.7 | set by Bikini; **misses** Rongelap by 0.4 |
| The same, windward side | 33.5-37.8 degrees | Bikini 34.8; Rongelap 33.4 | set by Bikini; misses Rongelap by 0.1 |
| The same, lee side | 37.1-40.9 degrees | Bikini 40.2; Rongelap 37.1 | set by Bikini; Rongelap at the edge |
| Steepest 91 m of each profile, on average | 45.4-47.3 degrees | Bikini 49.2; Rongelap 46.3 | too even for Bikini; fits Rongelap |
| Slope at 0-457, 457-914, 914-1,372, 1,372-1,829 and 1,829-2,286 m | 31, 24, 19, 14 and 14 degrees | 32, 25, 20, 15 and 14 on six atolls | set by them |
| The same, 2,286-2,743 and 2,743-3,200 m | 14 and 14 degrees | 10 and 5 | **misses**: ours has no wide foot |
| Depth 500, 1,000 and 2,000 m out from where the steep slope begins, half of the cuts deeper | 394, 616 and 1,033 m | 414, 677 and 1,183 m on 23 profiles of Bikini | 5, 9 and 13 % too shallow; not an independent test, how much the side differs by direction was taken from these profiles |
| Deep passes of Tetiaroa, Puka Puka, Tikehau and Hao | 0, 0, 1, 2 | 0, 0, 1, 1 | fits |
| Ten measures of the outline and the islets, against 8 atolls that were not used for drawing | 9 of 10 inside their range | | |

The lagoons were compared with measured ones: Raroia, Takaroa, Enewetak and Rongelap only after the model was finished, with a quarter up or down
allowed. Two of those four were outside, and all four too shallow, so **the depth of a lagoon is not to be trusted**; that small lagoons are shallower than
large ones comes out right. The first limits, from the summaries of a web search, were missed by 1.5 to 3.4 m in three of four lagoons. The six rims still have only such summaries behind them. No number was moved after any of this. The ten measures were also taken for 24 other seeds: 15 had at most one outside the range, and 4 had three or four.

**Known limits.** Waves break on the reef's edge only where dry land lies within about 90 blocks; where the ring is bare of islets they run over it
without breaking. The reef flat to windward and in the lee comes out alike. The rings are long and crooked because real ones are, but the volcano
that the rule for sinking reckons with is a round cone. About three times as many volcanoes drown as get a ring, because each is pressed down by its
own weight and its neighbours'. The Hawaiian chain does the same: of its volcanoes between 5 and 30 million years old about 65 % carry land or a reef at the top, of ours
in warm water 48 %, and many of the others went under within a million years there as here. What ours get wrong is the end of the highest islands: their last rock is gone after 4 million
years in the middle, in Hawaii after about 15.

Sources: Emery, Tracey and Ladd 1954 (Bikini, Enewetak, Rongelap, Rongerik), Moore 1987 and Clague and Sherrod 2014 (the Hawaiian chain), all U.S. Geological Survey;
Bruyère and others 2023 (Raroia, Takapoto, Takaroa), Earth System Science Data. The fresh water of Laura: U.S. Geological Survey, Scientific Investigations Report 2005-5098.

### Arc volcanoes

Volcanoes of a volcanic arc are not evenly spaced: neighbours are 50-70 km apart on average with a wide spread, in
clusters and pairs with gaps between (de Bremaeker, Huchon and Le Pichon 1984; the Andes and the Cascades), in
volcanic zones separated by gaps (the Andes' four zones, between flat slabs). They are placed as clusters of one to
four volcanoes (mean two), 12-40 km apart along the arc, with the clusters' centres a hard-core process along the arc
whose exclusion distance grows with the cluster's size; volumes lognormal round 120 km3 (Rainier 140, Shasta 350
km3), cones 0.18 as high as their base radius.

- **With the plates:** on the cordillera above the slab where it is 100-120 km deep (England, Engdahl and Thatcher
  2004), the volcanic front at the arc distance of the subduction zone, none over a flat slab, and only where the
  cordillera stands (a range envelope of at least 1,200 m within 60 km).
- **Without the plates (default worlds):** on the seaward flank of the cordillera of an active margin, 35-175 km
  from the coast, and only where a real range stands behind (at least 1,500 m within 60 km). Before, cones stood
  150-250 km apart, evenly, on any active coast, with or without a range behind them.

The hint keeps cones of about 50 km across and more; most single stratovolcanoes are smaller, and the terrain model
draws its own relief there.

### Below the 30 km grid

The model draws the ground at 30 m; three things the plates make are finer than what it follows, and are drawn on its
ground before the rivers cut into it (so the rivers keep their courses and cut gorges and water gaps through them):

- **Valley and ridge.** On the lower plate of about half the old sutures, along part of their length, 70-290 km from
  the suture, the cover was folded into long folds parallel to it, 6-14 km apart, plunging and stepping en echelon
  (fault-bend folds over a basal detachment: Rich 1934, Suppe 1983). Erosion has cut them to a common level; the
  hard beds (quartzite, sandstone) stand about 300 m above the soft ones (shale, limestone) as long even-crested
  ridges that zigzag where the folds plunge. The rock layers (see [[Geology]]) are the same beds, so the ridges are
  made of sandstone and the valleys of shale and limestone.
- **Young folds** in front of young collision belts (Jura, Zagros): the anticlines are whaleback ridges up to about
  400 m high.
- **Volcanic fields:** scoria cones 0.5-1.1 km across, 0.18 of that high with a crater 0.4 of it (Porter 1972; Wood
  1980), and maars, craters up to 1.7 km across and 35-135 m deep with a low tuff ring.

### Uplift and erosion

After Cordonnier, Braun, Cani, Benes, Galin, Peytavie and Guérin (2016), *Large Scale Terrain Generation from
Tectonic Uplift and Fluvial Erosion*, Computer Graphics Forum 35(2), with flexure, sediment and rain added
(`lem/ContinentalErosion`). It runs on two grids: what is smooth (thickening, the load and its flexure, climate) on the
plates' 30 km grid, the ground itself on a finer one, 15 km cells through the distant past and **7.7 km cells, the
hint's own size, for the last 40 Myr**. So the hint carries real valleys, spurs, water divides and foothills instead of
smooth ridges.

Each step (40 Myr long in the distant past, 10 Myr long since 60 Myr ago):

- **Thickening.** What each boundary adds to the crust in that time (see above), old orogenies first.
  A belt does not thicken evenly (`PlanetStructure`):
  - *thrust sheets*: a critical wedge grows by adding slices at its front (Davis, Suppe and Dahlen 1983), so the uplift
    goes in bands parallel to the belt, about 38 km apart, wandering, ending along strike, strong in some belts (Zagros)
    and faint in others (Alps);
  - *massifs and saddles* along the belt, a quarter up or down over 100-200 km;
  - *rocks*: how easily rock wears down differs by a factor of about 1.5 either way from place to place (Stock and
    Montgomery 1999 found far more between rock types). In old orogens the folded beds stand on edge, hard and soft
    in bands about 30 km apart: once uplift ends the hard ones stay high (Appalachians, Urals).
- **Isostasy and flexure.** Thickened crust floats on the mantle; the surface rises by only about a fifth of the
  thickening, and the plate bends under the load (thin elastic plate; Hetényi 1946), so a range sinks a **foreland
  basin** beside it with a forebulge beyond, and an eroding range rebounds. Cold plates are stiff, hot ones are not:
  loads on arcs, flat-slab plateaus and hot back-arcs bend a plate 15 km thick (length `(D / (rho_m g))^(1/4)` = 28 km),
  all others one of 45 km (64 km); between them the load is shared out gradually.
- **Plateau height.** Thickening fades between 3.5 and 5.5 km and stops there: higher crust spreads under its own weight.
  What stands high is evened out from below: the lowest part of thick, hot crust **flows** from under high ground to
  under low, as in a channel (flux `rho g h^3 / (12 eta)` times the slope of the surface; `h` is what lies deeper than
  45 km where the crust was warmed in the last 250 Myr, than 85 km under blocks older than 800 Myr, 25 km at most;
  viscosity 1e20 Pa s). The surface answers smoothed over about 100 km, so single ranges and valleys stay. All of this
  is general knowledge, from no source read, and the numbers are chosen: the depths and ages by judgement, the viscosity
  by the scatter of real high ground. **It misses the limits set for it beforehand**; see
  [Limits](#limits).
- **Drainage.** A priority flood from the sea (Barnes, Lehman and Mulla 2014) finds how far every hollow would have to
  fill for its water to leave, at the **grade of an alluvial river**: 3.3e-5 for a river of 5e12 m3/yr, going with
  discharge to the -1/3 (the lower Amazon falls 2e-5, the Volga 6e-5, sand and gravel rivers of 1e9 m3/yr about 4e-4),
  steeper where the river is loaded with sediment (about the square root of its concentration, after Engelund and Hansen
  1967), so megafans slope down from young ranges and old lands have flat plains. Each cell then drains to its steepest
  neighbour, a little randomised (Fairfield and Leymarie 1991) so that rivers do not run in parallel lines.
- **Rain made by the ground** (`lem/OrographicRain`, last 20 Myr): the linear model of Smith and Barstad (2004). Air
  pushed up a slope condenses its water, which takes time to turn to drops and to fall, so windward flanks are wet and
  lee sides dry, by a factor of 0.45 to 2.5. Wetter flanks wear down faster, so the divide moves and the range becomes
  asymmetric. The planet's rain, and with it its biomes, takes the same factor.
- **Weathering** takes 10 m per Myr from any ground in wet country whatever its relief, less in dry country (the
  zero-relief rate of Montgomery and Brandon 2002).
- **Sediment.** What was worn away in the last step runs down the rivers and is laid down in the hollows on the way, as
  much as they hold. A hollow that gets too little stays a hollow (a lake in wet country, a Tarim in dry), at most 220 m
  below its outlet (Caspian and Chad about 50 m, Lake Eyre 120 m, Great Salt Lake 270 m). The sediment's
  weight sinks the basin further.
- **River incision:** the stream-power law `E = K Q^m S` (K = 2.0e-6, Q in m3/yr, m = 0.5), solved implicitly from the
  sea upstream (Braun and Willett 2013), with a smooth erosion threshold (Shobe et al. 2017) so that low, gentle relief
  wears down very slowly, and rock that is no longer being deformed eight times harder than rock in an active belt
  (Molnar, Anderson and Anderson 2007). It is weakest from a strain rate of about 14e-9 per year (0.5 km of thickening
  per Myr); deforming regions strain at 3-100e-9, the inside of plates at under 1e-9 (Kreemer, Blewitt and Klein 2014).
- **Sea level.** Through the ice ages the sea stood on average some 60 m lower (between today's level and 120-130 m
  below it), so in the last step rivers cut down to that level; the valleys drowned since fill up with sediment from the
  shore at the river's own grade. Large rivers come to the sea on a plain, not through a canyon.
- Thickening never lifts the surface past 5.5 km within a step: the crust that would stand higher spreads away and takes
  its load with it.

At the end a cell's mean height is that of the surface through its own and its neighbours' rivers, plus 0.4 of the **local relief** its erosion rate keeps up: Montgomery and
Brandon (2002), `E = E0 + K R / (1 - (R / 1500 m)^2)`. Beyond about 0.5 mm/yr landslides hold the slopes at their
threshold and the relief stops growing.

**The terrain model takes this ground as given.** Before, the coarse model saw the hint through noise (signal to noise
0.8) and followed it only over more than about 60 km: given the *real* relief of the Himalaya and the Rockies it drew
bumps of its own on the plateaus (correlation 0.8-0.9 at 160-400 km, 0.4-0.5 at 60 km, 0.1 below 25 km), and a stronger
signal changed nothing below 60 km. Now, on planets with plates, the elevation (land and sea) is not drawn but given at
every step of the model's denoising (imputation with a diffusion model: Song et al. 2021; Lugmayr et al. 2022,
*RePaint*), and the model draws the rest to match it: valley floors, climate, the sea floor, and in its next stages the
ground inside the 7.7 km cells. The polar regions and worlds without plates are drawn as before.

### The continents' platform: isostasy, heat and the mantle

The ranges stand on a continental platform whose height is computed too, not drawn from noise (before, the plates'
ranges stood on the continents' own lowland field, and uplands, basins and hills came from noise). All of it is a
sum of published physical models on the 30 km grid (`ContinentalIsostasy`):

- **Freeboard.** Unstretched continental crust in thermal equilibrium stands 420 m above the sea, the mean of
  17 shields and platforms measured in the elevation data (median 329 m), and keeps that height through the long past
  (constant freeboard: Wise 1974, Galer 1991): until 60 Myr ago, what quiet crust loses to erosion on average is given
  back to all the ground. Old cratons stand there too: their thick, cold
  lithosphere is chemically depleted and about as buoyant as it is cold (the isopycnic hypothesis, Jordan 1978), so
  they are low, flat, stable shields.
- **Stretched lithosphere** (McKenzie 1978). Stretching by a factor beta thins the crust and lifts hot asthenosphere;
  then the lithosphere cools back:

      S_i = a [ (rho_m - rho_c)(t_c/a)(1 - alpha T_m t_c / 2a) - alpha T_m rho_m / 2 ] (1 - 1/beta) / [ rho_m (1 - alpha T_m) - rho_f ]
      S_t = E_0 (beta/pi) sin(pi/beta) (1 - exp(-t/tau)),   E_0 = 4 a rho_m alpha T_m / (pi^2 (rho_m - rho_f)),   tau = a^2 / (pi^2 kappa)

  with McKenzie's own constants (a = 125 km, t_c = 35 km, rho_m = 3330, rho_c = 2800 kg/m3, alpha = 3.28e-5 /K,
  T_m = 1333 degC, kappa = 8e-7 m2/s, so tau = 62.8 Myr), loaded by air (land; a basin below its outlet fills with
  sediment). Used for: the stretched rim of every margin that is not active or a collision (the stretching fades
  inland over 140 km and is as strong at the shore as it must be for the shore to stand at the top of its coastal
  plain, 25 m, after the margin's age: the hinge zone and coastal plain); the floors of active continental rifts
  (syn-rift subsidence, beta up to 1.35); and the failed rift arms (aulacogens, beta 1.25-1.5, stretched when their
  ocean opened), now sediment-filled lowland corridors (Benue Trough, Mississippi Embayment).
- **Hot back-arcs** (Hyndman, Currie and Mazzotti 2005; Hyndman and Currie 2011). The lithosphere behind a subduction
  zone is thin and hot (Moho 800-900 degC against 400-500 under a craton) and thermal expansion holds it about 1.1 km
  higher than a craton on crust no thicker (the North American Cordillera stands about 1.5 km, the craton 0.4 km).
  Hot: the upper plate behind the arcs of active subduction zones, evenly across a back-arc 350-900 km wide (Currie and
  Hyndman 2006 find even heat across widths of 250 to more than 900 km), but not the fore-arc, which the slab keeps cold
  and low (Chile's and Oregon's coastal valleys); collision belts, and where a past flat slab rolled back (the Great Basin); old orogens keep `exp(-age/tau_L)` of it, tau_L = 200 km squared over pi^2 kappa = 160 Myr.
- **Dynamic topography** (Hager and Richards 1989; Lithgow-Bertelloni and Silver 1998). The mantle's flow holds the
  surface down above sinking slabs and up above the broad upwellings between them. The density anomalies are the slabs
  of the present subduction zones (convergence x length, under the upper plate 500 km behind the trench); the surface
  takes their field smoothed at the long wavelengths that dominate the mantle's response (a Gaussian of 1,500 km on the
  sphere), with an rms of 300 m (a few hundred metres at these wavelengths: Molnar, England and Jones 2015). A continent ringed by trenches sits low and floods
  (Western Interior Seaway: Mitrovica, Beaumont and Jarvis 1989; Gurnis 1990), one far from every trench stands high
  (the African superswell). Its mean over the land is taken out: the sea level, and with it the freeboard above, already
  knows it.
- **Swells and basins.** Smaller cells of the mantle lift and lower the surface by a few hundred metres over about
  1,000-2,000 km (Hoggard, White and Al-Attar 2016: about 500 m either way from residual depths and heights). Continents
  that move slowly carry them as basins and swells side by side (Holmes 1965; Burke and Gunnell 2008: Congo, Chad and
  Kalahari with the high ground between them). Here a smooth field of 1,800 km and 260 m rms: rivers gather in the
  basins and the swells wear into dissected uplands.
- **The shore is where the ground meets the sea.** What lifts a coast moves it seaward rather than raising it, and the
  coasts here stay where they are, so the lift of heat, dynamic topography and swells comes up from nothing at the shore
  (over about 60 km), and active margins thin towards the trench as passive ones do towards the ocean (over 50 km).
- **Plume swells** (Sleep 1990): `B = rho_m W E v`, the height from the plume's buoyancy flux and the plate's speed
  over it, a few hundred metres to 1.2 km over 250-950 km. The swell is the dome over the plume (no separate placed
  domes with the plates).

The old parts (freeboard, margins, aulacogens, the heat old orogens keep) are the surface the erosion run starts from
and wears down towards the sea, with isostatic rebound, faster where more rain runs off: old shields end at 300-500 m,
sediment-covered lowlands near the sea. The young parts (back-arc heat, dynamic topography, swells, rift floors) rise
during the present plate motions, and rivers cut into what rises. The terrain model draws the relief inside each 7.7 km
cell, its ruggedness steered by the eroded relief (below): there are no hills of noise any more (`PlanetCliffs` keeps
its coastal cliffs; its noise hills on 300-600 m uplands and its hint-following scarps are off with the plates, whose
erosion run cuts its own escarpments).

**Islands, peninsulas and provinces.** With the plates, small islands no longer get random mountains (three in five
before): an island is as high as its plates made it (an arc, a fragment, a hotspot volcano). Peninsulas keep their
shapes, but their template mountain spines are left out: their mountains are the plates'. Basin and range is placed
only where the crust stretches (behind a margin whose past flat slab rolled back), and cuts tilted blocks into the
hot back-arc's own surface instead of setting the floor at 0.9-1.4 km; mesas are placed only on flat-lying cover that
a young broad uplift has raised (the Colorado Plateau) and are cut down in steps from that surface instead of being set
at 1.3-2 km; separate domes and piedmont ramps are not placed (the swells are the domes, sediment laid down by the rivers makes the
piedmonts); the blocks of basin and range stand 26-35 km apart, as in Nevada. Arc volcanoes, the large volcanoes
of continental plumes, Laramide uplifts and flood basalts stay as they were.

### How rugged the ground is

The hint the model follows also says how rugged a place is (through its climate inputs). With the plates on, that
comes from the eroded relief: shields and forelands are smooth, old worn ranges moderately rugged, active belts and
the flanks of high ranges rugged.

## What it gives (measured)

Two worlds (Earth 3997601788640906987, Supercontinent 20261220), with the plates on:

| | Earth | Supercontinent |
|---|---|---|
| Collision belt width, 10th / 50th / 90th percentile | 120 / 615 / 959 km | 121 / 205 / 570 km |
| Share of collision length with a plateau | 0.75 | 0.40 |
| Land above 1,000 / 2,000 / 3,000 m | 26 / 9.2 / 3.3 % | 19 / 6.0 / 2.2 % |
| Before these mechanisms | 27 / 10.3 / 4.7 % | 27 / 17.7 / 14.8 % |
| Flat-slab uplift field | 676 cells, uplifts 150-200 km apart | 2,171 cells (under polar ice) |
| Plumes / flood basalts | 4 / 1 (412 km, 1.5 km thick) | 6 / 1 (279 km, 0.7 km thick) |
| Building the planet | 20-22 s | 27 s (busy machine) |

The continents' platform (Earth 3997601788640906987 and Supercontinent 20261220; the share of the land outside
the polar regions, area weighted, above each height in what the terrain model makes of the hint):

| | above 500 m | 1,000 m | 2,000 m | 3,000 m | 4,000 m |
|---|---|---|---|---|---|
| Earth, plates on, platform from physics | 62.0 % | 26.1 % | 9.2 % | 3.3 % | 1.1 % |
| Earth, plates on, before (noise uplands and hills) | 56.5 % | 27.0 % | 8.6 % | 1.8 % | 0.6 % |
| Earth, placed relief (plates off) | 54.3 % | 27.1 % | 10.2 % | 4.7 % | 1.8 % |
| Supercontinent, plates on, platform from physics | 38.8 % | 18.8 % | 6.0 % | 2.2 % | 1.0 % |
| Supercontinent, plates on, before | 56.5 % | 27.0 % | 9.0 % | 2.2 % | 1.3 % |
| Supercontinent, placed relief | 55.6 % | 26.9 % | 8.5 % | 3.8 % | 1.2 % |
| Real Earth, all land with the ice sheets (Kossinna 1933) | | 28.5 % | 13.1 % | 5.5 % | 1.7 % |

Without the ice sheets of Antarctica and Greenland, Earth's land stands lower (about 27 % above 1,000 m and 10-11 %
above 2,000 m, the target the placed relief is fitted to); its median is 420 m with them (Eakins and Sharman 2012).
The heights with the plates are not fitted to these shares: only the erodibility was set once, on the Earth world.
The land between 500 and 1,000 m is a third more than with the placed relief (hot back-arcs and the high side of the
dynamic topography: Africa-like plateaus), the land above 3,000 m a third less.

Height against the age of the last heating or deformation (Earth world, outside the polar regions; eroded surface on
the 30 km grid, 10th / 50th / 90th percentile):

| | Share of the land | Height |
|---|---|---|
| Active belts, back-arcs, swells, rifts | 33 % | 150 / 965 / 2,860 m |
| 1-250 Myr | 8 % | 120 / 450 / 830 m |
| 250-600 Myr (most still warm: back-arc heat decays over 160 Myr) | 9 % | 170 / 830 / 2,010 m |
| 600-2,400 Myr | 10 % | 6 / 435 / 605 m |
| Cratons (2,500 Myr) | 41 % | 1 / 400 / 605 m |

Along a section through a collision belt (grid row 150, latitude 48 degrees) the belt stands up to 5.7 km, its
flexural foreland basins on both sides fall to 0-260 m, and the cratons beyond stand at 200-400 m.
The terrain model's coarse stage is not left to follow this ground: on a planet with plates it is given the worn-down land
and the sea around it cell by cell (7.7 km), except in the polar regions, and gives back the same heights. What it adds
comes from the finer stages.

Earth's collision belts are mostly old and fast, so most of their length carries a plateau, about as on Earth, where
Tibet and the Iranian and Anatolian plateaus take more than half the Alpine-Himalayan belt. The valley and ridge
comes out with ridges 2.7-3 km apart, since each fold limb crosses several hard beds. The young folds in front of
young belts come out about 10 km apart.

The sea floor of Earth 3997601788640906987 (plates on):

| | Measured | Observed |
|---|---|---|
| Depth against age, 0-180 Myr | 76-160 m shallower than GDH1 in every 15 Myr bin (swells, plateaus, volcanoes) | GDH1 by construction |
| Strongest chain (B 5.4 Mg/s, plate 70 mm/yr): spacing along the track | 44 km mean, CV 0.47 (neighbours 50 km, CV 0.40) | Hawaiian-Emperor about 40-60 km, irregular |
| Its volcanoes | 122: 8 islands at the active end, 46 atolls, 63 guyots, 5 seamounts; volumes up to 41,000 km3 | Mauna Loa about 75,000 km3 |
| Volcanoes on all chains | 420 seamounts, 26 islands, 201 atolls, 111 guyots | |
| Abyssal hills, rms height by half rate 0-10 / 20-30 / 40-50 mm/yr | 203 / 109 / 60 m (crust 21-29 Myr old, buried by about a quarter) | Goff (1991): 297 / 135 / 75 m bare |
| Arc volcanoes, nearest neighbour | 58 km, CV 1.0 (plates on); 48 km, CV 0.84 (off) | 50-70 km, clustered (de Bremaeker et al. 1984); before: 210 km, CV 0.2 |
| Building the planet | 17.0 s (17.2 s before) | |
| Abyssal hills at the native scale | 0.15-0.18 s per 1024 x 1024 tile of ocean | |

The islands and atolls in this table are those of the plates' own map. In worlds made up to preview 39 the terrain model is told
that they are sea, 30 m deep or more, so don't expect to find them there as land.

## Kept with the world

When the planet map of a new world is finished, it is written to `terrain-diffusion/planet/map.bin` in the world's folder,
in the background and on the lowest priority. The file is about 21 MB. The next time the world is opened, the map is read
from it, which takes about 1.5 seconds of processor time instead of about 40, and about 160 MB of memory instead of 650. It
is the same map, number for number.

You can delete the file at any time: the map is then made and written again. The same happens by itself when the file is
damaged, when the seed or a setting that shapes the planet has changed, and after an update of the mod that changes how
planets are made. If the file cannot be written, for example because the disk is full, the log says so and the game goes on.

The map explorer's previews of other seeds are not kept.

## Limits

- The continents come first and the plates are fitted to them, not the other way round: the simulation does not move
  continents through time.
- **No Tibet.** The highest plateaus are about as wide as the Altiplano, not as Tibet: their innermost place lies 240 to
  300 km from the edge (Altiplano 210, Tibet 590, all measured the same way in the heights). On four planets none of the
  15 collisions gives more than 25,000 km² of crust per km of front, where a plateau like Tibet needs 34,000 to 40,000
  by the mod's own balance. (That India has pushed faster and longer than any of them is general knowledge, from no
  source opened.) Two rules that would have made the speed of a collision follow from the plates' trenches were counted
  on the four planets and dropped: slabs drive the plates (60-70 % of the force in some models, 90 % by others' account:
  Putirka, arXiv 2404.15428), but a continent's plate here has next to no trench of its own (2-5 % of its rim), so its
  collisions would have come to a stop; and where the ocean floor beside a collision was handed to the plate that closes,
  the pair turned towards that trench and off the collision.
- **High plateaus are rougher than Earth's, and too high in cold latitudes.** Limits were set before the flow in the hot
  crust was judged; it misses those marked with a star. Heights are means over 7.7 km cells; the scatter is that of the
  cells about their mean over 100 km. This first table is the surface as the erosion leaves it, before volcanoes and other
  landforms are set on it; what the worlds get is in the second one.

  | | Limit | Earth | World 5225971578199142948 | World 1669759442707265981 without the flow | with it |
  |---|---|---|---|---|---|
  | Scatter at 5,000-5,500 m | 190-290 m | 238 m | 377 m* | 658 m* | 387 m* |
  | Ground above 6,000 m | at most 20,000 km² | 5,000 | 25,000* | 89,000* | 23,000* |
  | Highest cell | at most 7,500 m | 6,880 m | 7,079 m | 12,032 m* | 7,619 m* |
  | Highest mean over 100 km | at most 5,700 m | 5,522 m | 5,613 m | 5,822 m* | 5,898 m* |
  | Largest nearly flat piece above 5,400 m | at most 2,000 km² | 152 | 526 | 644 | 2,895* |
  | Way down from 4,000 to 1,000 m, steepest quarter of the edges | at most 5 % wider with the flow | | 99 km (99 without) | 81 km | 88 km* |

  | What the worlds get (within 56 degrees of the equator) | Limit | Earth | World 5225971578199142948 | World 1669759442707265981 |
  |---|---|---|---|---|
  | Scatter at 5,000-5,500 m | 190-290 m | 238 m | 374 m* | 377 m* |
  | Ground above 6,000 m | at most 20,000 km² | 5,000 | 23,000* | 22,000* |

  So the high plateaus stay more than half as rough again as Earth's, and there is four to five times as much ground above 6,000 m.
  Cold ranges get no extra glacial ridges and troughs here: the erosion has cut the valleys of this size already, and with both
  the scatter was 424 and 464 m.

  Two causes were found. Rivers cut into the plateaus: ground they lower by less than 25 m/Myr scatters like Earth's
  (250 and 299 m against 258, 100-200 km from low ground), ground they lower faster by about 400 m. And beyond 40 degrees
  of latitude Earth has no ground whose mean over 100 km passes 4,000 m, the two worlds 578,000 and 898,000 km²; all four
  records of the second lie there. Ice may keep it down on Earth, though chance has a part in where its continents
  collide today. Ice was not built in: the snow line it needs was tried in two forms, and both failed a test on real
  mountains.
- The erosion's grid is 7.7 km: valleys and ridges closer together than about 20 km come from the diffusion model.
- The polar continent keeps its own ice-sheet surface.
- The mechanisms are placed by plate geometry, not grown through time: a belt's age, a flat slab, a plume are drawn
  once from the present plates, not from a history of moving continents.
- Inverted rifts stand 2-4 km high, but where they sit in an already high upland they merge into it rather than
  standing out as a single range.
- A flat slab or a plume can fall under a polar continent, where the ice-sheet surface hides it.
- The large volcano in a volcanic field and the stepped edges of a flood basalt are softened by the terrain model.
- Building a planet takes about 20 s on a quiet 4-core machine (up to 27 s on a busy one), against about 11 s with
  the placed relief: the plates 4-5 s, the sea floor 1.5-2 s, the platform 0.5 s, the erosion run 3-3.5 s. It is
  done once for a world; later the finished map is read.
- The platform's erodibility was set once, on one Earth world; the Supercontinent comes out lower (19 % of its land
  above 1,000 m against Earth's 27 %): its interior is mostly old craton, and the dynamic topography only knows the
  slabs, not the heat a supercontinent traps under itself (Gurnis 1988), which would lift it.
- The dynamic topography is a smoothed field of the slabs, not a solution of mantle flow with depth-dependent
  response kernels.
- Ridge segments are offset along the flow lines, but the ridge crest itself follows the plates' boundary, which the
  plate growth left irregular rather than as a staircase of straight segments and transforms.
- Hotspot chains on young plates near a ridge come out closely spaced (11-25 km: the thin plate's flexural parameter
  is small), more like aseismic ridges than island chains.
- Guyot summit depths do not deepen steadily with age across chains (each chain's swell and plate age differ).

## Where the numbers come from

Most models above were ported or checked against the papers' own equations. These numbers were read in abstracts,
summaries or search results only, because the papers themselves could not be opened; check them before building on them:

- the share of crust missing from the India-Asia collision (Ingalls et al. 2016; Replumaz et al. 2010; Yakovlev and
  Clark 2014);
- the growth of continental arcs in flare-ups and lulls (Paterson and Ducea 2015) and the shortening of the central Andes
  (Giambiagi et al. 2022);
- how fast quiet ground wears down (5-12 m/Myr on old low relief; outcrops 5.4 m/Myr in the median: Portenga and Bierman
  2011) and what the world's rivers carry (54 m/Myr and 15 Gt/yr: Wittmann et al. 2020; up to 23 Gt/yr: Willenbring et
  al. 2013 and their reply);
- the width of hot back-arcs (Currie and Hyndman 2006).

The thickness of the plate that bends (15 km where it is hot, 45 km elsewhere) is a choice within what a web search
gave for the Andes: about 10-20 km under the high plateau and the arc, over 70 km in the shield before them. None of the
papers was opened.

From general knowledge, not looked up again: the strain rates of deforming regions (Kreemer, Blewitt and Klein 2014), the
cold fore-arc, and the mean ice-age sea level of about half the lowstand.

Measured in the elevation data: heights by class, by distance from the sea and by kind of coast (the trenches drawn by
hand from the usual maps), river mouths, slopes, and the height of 17 shields and platforms (boxes drawn by hand).
