# Plate Tectonics

Planet worlds can take their mountain ranges, plateaus, old worn ranges and their sea floor from simulated plate
motions and the erosion of what those motions raise, instead of from rules that read the shape of the coasts. The
continents themselves (where land and sea are) do not change: the plates are built around them.

Option: `worldgen.planet_tectonics` in `config/terrain-diffusion-mc.properties` (off by default for now). It is read when a
planet world is created and stored with the world, so a world keeps the relief it was made with. Worlds made before
the option existed keep the placed relief.

Related pages: [[Terrain and Scales]] · [[Geology]] · [[Rivers and Lakes]]

---

## What is simulated

Everything runs once, when the world's planet map is built, on a grid of about 30 km cells (1296 x 651 cells over
the sphere, wrapping east-west). It takes a few seconds and is not saved: it is rebuilt from the seed each time.

### Plates and their motions

After Cortial, Peytavie, Galin and Guérin (2019), *Procedural Tectonic Planets*, Computer Graphics Forum 38(2):

- **Plates.** Each continent of at least 2 million km² (land and its shelf) is the core of a continental plate; very
  large ones are split along an irregular line. Oceanic plates grow from seeds far from the continents. All plates
  grow together over the sphere with noisy speeds, so their boundaries are irregular, not straight Voronoi edges.
  Continental margins facing a wide ocean are where an oceanic plate meets the continent (active margins); the
  others stay inside the continent's own plate (passive margins, like the Atlantic coasts).
- **Motions.** Each plate turns about its own Euler pole. The poles are solved together (least squares) so that each
  kind of boundary moves in a plausible way: ocean under continent converges at 50-90 mm/yr, ridges spread at
  20-140 mm/yr, continents collide at 25-45 mm/yr or rift apart slowly. The velocity of every boundary point then
  follows from the poles, and the boundary is classified as convergent, divergent or transform from its own
  velocity.

### What each boundary does

- **Ocean under continent (subduction):** a trench offshore, a volcanic cordillera 120-260 km inland and, when the
  upper plate pushes against the trench, a wide belt of shortening behind it (Uyeda and Kanamori 1979: compressive
  "Chilean" against extensional "Mariana" type margins). Andes, Cascades.
- **Ocean under ocean:** a trench and an island-arc ridge on the younger plate.
- **Continent against continent:** a belt whose size follows how much the plates have shortened since they met (see
  *Collision belts* below): a narrow Alpine wedge, or a wedge with a high plateau behind it (Himalaya and Tibet).
- **Continental rift:** twin shoulders with a floor between them, on a broad dome. East Africa.
- **Mid-ocean ridges:** the sea floor's age is its distance from the ridge over the half spreading rate, and its depth
  follows the cooling of the plate: `d = 2500 + 350 sqrt(age)` m up to 70 Myr, then flattening towards 6.4 km
  (Parsons and Sclater 1977). Trenches, outer rises and continental rises are added.
- **Hotspots:** 10-15 fixed plumes. Under the ocean each leaves a swell and a chain of seamounts along its plate's
  motion, ageing and sinking away from the plume (Hawaii-Emperor); under a continent, a swell with a volcanic field
  (see *Continental volcanism* below).
- **Old orogens:** the large continents are themselves assembled from older blocks: their sutures carry ranges that
  stopped growing 260-520 Myr ago and have been wearing down since (Urals, Appalachians, Caledonides). Passive
  margins carry the rift shoulder their ocean left when it opened (Great Escarpment, Western Ghats).

### Collision belts: Alps or Tibet

Each collision has a start time: the ocean between the two continents closed first at one end of the belt and last at
the other (scissor closure), so the time since collision grows along the belt, from a few Myr to as much as 60 Myr at
the old end of the oldest belts. Most belts are young. The shortening since then (convergence rate x time) brings in
crust; about 30 % of it stays thickened in the belt, the rest is eroded, subducted or pushed out sideways (the India-Asia
crustal budget: Le Pichon, Fournier and Jolivet 1992).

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

Volcanic arcs carry a chain of large stratovolcanoes on the cordillera, above the slab where it is about 100 km deep,
and none over a flat slab.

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
Tectonic Uplift and Fluvial Erosion*, Computer Graphics Forum 35(2), with flexure added:

- The thickening each boundary causes is run forward through time (the old ones first, then the last 60 Myr in
  10 Myr steps).
- **Isostasy and flexure:** thickened crust floats on the mantle; the surface rises by only about a fifth of the
  thickening, and the plate bends under the load (thin elastic plate, flexural parameter 90 km; Hetényi 1946), so a
  range sinks a **foreland basin** beside it with a forebulge beyond, and an eroding range rebounds.
- **Plateau height limit:** crust cannot be pushed higher than about 5.5 km; there it spreads under its own weight
  (Molnar and Lyon-Caen 1988; England and Houseman 1989).
- **River incision:** the stream-power law `E = K Q^m S`, solved implicitly from the sea upstream (Braun and Willett
  2013), with a smooth erosion threshold (Shobe et al. 2017) so that low, gentle relief wears down very slowly, and
  rock that is no longer being deformed harder than rock in an active belt (Molnar, Anderson and Anderson 2007).
  Discharge is the rain that runs off, more of it on high ground.
- **Hillslope diffusion** smooths what rivers leave.

The result is a 30 km elevation field with drainage basins, valleys cut into ranges and old ranges worn to rolling
hills. The diffusion model then draws the terrain at 30 m from it, as before.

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
| Land above 1,000 / 2,000 / 3,000 m | 27 / 8.5 / 1.8 % | 27 / 8.9 / 2.2 % |
| Before these mechanisms | 27 / 10.3 / 4.7 % | 27 / 17.7 / 14.8 % |
| Flat-slab uplift field | 676 cells, uplifts 150-200 km apart | 2,171 cells (under polar ice) |
| Plumes / flood basalts | 4 / 1 (412 km, 1.5 km thick) | 6 / 1 (279 km, 0.7 km thick) |
| Building the planet | 17-20 s | 17-24 s |

Earth's collision belts are mostly old and fast, so most of their length carries a plateau, about as on Earth, where
Tibet and the Iranian and Anatolian plateaus take more than half the Alpine-Himalayan belt. The valley and ridge
comes out with ridges 2.7-3 km apart, since each fold limb crosses several hard beds. The young folds in front of
young belts come out about 10 km apart. Run through the terrain model at scale 8, the model follows these hints
closely (correlation 0.90-0.96 over windows of 740 km).

## Limits

- The continents come first and the plates are fitted to them, not the other way round: the simulation does not move
  continents through time.
- The grid is 30 km: single valleys and ridges come from the diffusion model, not from this simulation.
- The polar continent keeps its own ice-sheet surface.
- The mechanisms are placed by plate geometry, not grown through time: a belt's age, a flat slab, a plume are drawn
  once from the present plates, not from a history of moving continents.
- Inverted rifts stand 2-4 km high, but where they sit in an already high upland they merge into it rather than
  standing out as a single range.
- A flat slab or a plume can fall under a polar continent, where the ice-sheet surface hides it.
- The large volcano in a volcanic field and the stepped edges of a flood basalt are softened by the terrain model.
- Building a planet takes 17-24 s, against about 10 s with the placed relief.
