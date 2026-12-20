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
- **Continent against continent:** a wide orogen whose width grows with the speed and size of the plates (Cortial et
  al.'s fold radius), with a high plateau on the upper plate. Himalaya and Tibet, Alps.
- **Continental rift:** twin shoulders with a floor between them, on a broad dome. East Africa.
- **Mid-ocean ridges:** the sea floor's age is its distance from the ridge over the half spreading rate, and its depth
  follows the cooling of the plate: `d = 2500 + 350 sqrt(age)` m up to 70 Myr, then flattening towards 6.4 km
  (Parsons and Sclater 1977). Trenches, outer rises and continental rises are added.
- **Hotspots:** 10-15 fixed plumes. Under the ocean each leaves a swell and a chain of seamounts along its plate's
  motion, ageing and sinking away from the plume (Hawaii-Emperor); under a continent, a dome.
- **Old orogens:** the large continents are themselves assembled from older blocks: their sutures carry ranges that
  stopped growing 260-520 Myr ago and have been wearing down since (Urals, Appalachians, Caledonides). Passive
  margins carry the rift shoulder their ocean left when it opened (Great Escarpment, Western Ghats).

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

## Limits

- The continents come first and the plates are fitted to them, not the other way round: the simulation does not move
  continents through time.
- The grid is 30 km: single valleys and ridges come from the diffusion model, not from this simulation.
- The polar continent keeps its own ice-sheet surface.
- Supercontinent worlds come out higher than Earth (more of their land above 2,000 m), even with the relief lowered
  by the hypsometry check; plateaus are flat-topped near their height limit.
- Building a planet takes a few seconds longer.
