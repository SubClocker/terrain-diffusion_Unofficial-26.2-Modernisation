# Waves and Surf

The sea's waves come from the weather: the wind over the water makes them, distant storms send their swell, and at the
shore they slow, stand up, break and run up the sand. The water blocks stay where they are. The open sea's waves are drawn
by the patched Photon (see [[Shaders and Photon]]); the surf is drawn by the mod itself and also shows without a shader
pack.

On this page:

- [The open sea](#the-open-sea)
- [Swell from distant storms](#swell-from-distant-storms)
- [How waves come in](#how-waves-come-in)
- [Breakers](#breakers)
- [On the beach and on rocks](#on-the-beach-and-on-rocks)
- [What the surf does to you](#what-the-surf-does-to-you)
- [How it is drawn](#how-it-is-drawn)
- [Settings](#settings)
- [Known limits](#known-limits)
- [Sources](#sources)

## The open sea

The server's weather gives the wind sea at every place from the wind, the open water it has blown over (the fetch) and the
depth. The client keeps a memory of it: a sea grows with the hours the wind blows, turns after the wind slowly, and
becomes swell when the wind drops or turns away. Waves run where the wind drives them.

**Waves on a current.** On a river or in a river's mouth the wind's ripples ride on the water. Running with it they are
longer and lower; against it shorter and steeper, by the conservation of wave action (`c = c0 (1 + sqrt(1 + 4 U / c0)) / 2`,
Longuet-Higgins and Stewart 1961), and those slower than four times the current cannot come up it at all.

**Behind land.** The weather's cells are 64 blocks wide, wider than many an inlet. Around you (256 × 256 blocks) the mod
therefore looks from every 4 blocks of water over 11 directions what land stands in the waves' way: a cove or an inlet gets
only the share of the sea's waves that finds in, and the ripples the wind raises there itself over a short fetch. Such short
waves hardly break: the cover of whitecaps goes with `(u*² / (ν ωp))^1.09` (Zhao and Toba 2001).

## Swell from distant storms

Two things bring long waves on days without wind:

- the **storms of the region**, within about 300 km: from 16 directions the sea is followed upwind over open water and the
  energy the simulated winds put into it adds up;
- **storms beyond it**, 1500 to 6000 km away. One is born about every two days. Its waves arrive sorted by their period:
  the longest first, low, some days after the storm; then higher and shorter ones until it has passed (Barber and Ursell
  1948; Snodgrass and others 1966). All players of a world see the same.

Swell only comes over open water. A sea with land all round has none, and behind an island or a headland there is little:
the waves' directions spread about 15°, so the lee fills in again further off.

## How waves come in

Near a shore the mod follows the waves over the sea floor around you (256 × 256 blocks, worked out anew when you have moved
some way or the sea has changed):

- **Depth.** The ground as generated, but no deeper than the profile a sandy shore takes on, `h = A d^(2/3)` at the
  distance d from the shore line (Bruun 1954; Dean 1977). Where the ground really falls off, as under a cliff, that limit
  lifts. A varies along the shore, as bars and rips make it, so a wave breaks here before it breaks beside.
- **Refraction.** Waves slow in shallow water. The travel time of the crests solves the eikonal equation
  `|grad T| = 1 / c(h)` (fast sweeping method, Zhao 2005): crests turn towards the shore and bend round headlands. Before
  they get to the part of the sea that is worked out they have run over a bottom that falls off from the shore already: they
  come in over its border turned by Snell's law, `sin a / c = sin a0 / c0`. Waves that run along a coast therefore still
  turn in, and break from one end of the beach to the other.
- **One shore for each place.** Where two shores face each other the waves of each run out to the middle between them, the
  ridge of the distance to the shore (Blum 1967), so that no two sheets lie in the same water. Water narrower than about 40
  blocks, and water that hardly any wave gets to (under about 0.15 m), has no surf: it keeps the sea's own look, and that
  of the wind on the water there. Rocks of fewer than 40 blocks do not hold the waves up.
- **Height.** Where their paths come together the waves are higher (headlands), where they part lower (bays); they grow as
  they slow, `H = H0 Ks Kr`. Land in the way takes the part of the waves that comes from there.
- **Short crests.** Waves of a spread of directions add up to crests that end: high in one place, running out in another,
  bent, each wave otherwise than the one before. How long they are follows from the period and the spread; the higher parts
  break first and further out, and the break runs from there to both sides.
- **Sets.** Heights follow each other in groups: a Markov chain with the correlation measured in swell and wind sea (Kimura
  1980; Goda 2010). Between the sets it is quieter.

## Breakers

A wave breaks where it is about 0.8 of the depth. How it breaks follows from the **Iribarren number**, the slope of the
bottom over the square root of the wave's steepness (Battjes 1974):

| | Iribarren number | Where | What you see |
|---|---|---|---|
| Spilling | under 0.3 to 0.4 | flat beaches, short wind waves | white water starts at the crest and slides down the face |
| Plunging | up to 2 | steeper beaches, long swell | the face stands up, the crest throws a lip that comes down ahead of the wave and closes a tube |
| Surging | over 2 | very steep shores, rocks | the wave does not break but runs up |

The plunging wave's shape is a simulation: the full, nonlinear flow of a wave that shoals and overturns
(`tools/surf/breaking_wave.py`, a boundary-element method after Longuet-Higgins and Cokelet 1976, Vinje and Brevig 1981
and Grilli and others 1997), stored at 19 moments from the first steepening to the lip's touch-down. Each wave breaks at
another place on every path, so the break runs along the crest.

After the lip has come down the wave goes on as a **bore**, a heap of tumbling foam that sinks within one and a half to two
seconds to about 0.4 of the depth (Dally and others 1985) and thins out towards its ragged lower edge. Its froth travels
with it; the foam it leaves lies on the water behind it: a white sheet at first, then torn lace round growing holes,
then threads. Most of it is gone after one or two seconds, the rest after some ten; high waves stir bubbles deeper, and
their foam lasts up to twice as long. The water under it stays full of bubbles, pale and green.

Old foam goes with the water it lies on. A wave carries the water forward by its volume over the depth (the solitary wave of
Munk 1949), and once it has broken, up to a few blocks further. Until the next wave all of it runs back, faster and
faster: the foam slides seaward and is drawn out, then goes up the new wave's face in thin streaks. The last half metre
before the sand is full of sand and hides the ground.

## On the beach and on rocks

- **Foam on the sand.** Dense behind the front, it breaks up into soft patches as it gets older. They slide up and back
  with the water, which draws them out into streaks. The thin sheet of water that carries them mirrors the sky.
- **Swash.** The front of each wave runs up the sand and back like something thrown up a slope (Shen and Meyer 1963), to
  the run-up height of Stockdon and others (2006), in tongues, with a roll of foam at its edge. The sand it
  leaves is wet: dark and shining, until the film has drained or the next wave comes.
- **Rocks and walls.** Where the shore stands up from the water the wave stands up against it. The water climbs the rock,
  here half the wave's height and there twice as high, but no higher than the rock itself, and drains back down it in white streaks; what is
  torn off flies up as spray, up to 2.6 times the wave's height. Foam lies along the whole foot, and each wave stirs it up
  again. The rock stays wet and dark, the upper part for about a quarter of a minute. A part of the wave runs back out and meets the next.
- **Sound.** The breaking you hear follows the waves you see: each roar comes as a wave comes down.

## What the surf does to you

A wave takes you towards the shore under its crest and roller; the water it brought runs back out below and between the
waves (the undertow), and waves that come in at an angle push along the shore (Longuet-Higgins 1970). It is the same drag as in rivers (see
[[Rivers and Lakes]]): gentle in small surf; in high surf you lose your footing in the breakers.

`water.surf_push` in the config sets its strength (1 as described, 0 off, up to 2). In multiplayer the server's value counts.

## How it is drawn

The surf is a sheet of triangles the mod lays over the water from about 100 blocks out to the top of the swash, made anew
for every frame on its own thread. Two other ways were weighed: raising the water's surface as a height field cannot
overhang, so it has no lip and no tube; marching rays through a wave inside the water's shader can, but only within the
pixels the flat water covers, and a breaker stands above them against the sky and the beach.

- **Without a shader pack** it is drawn with the mod's own small shader in the game's own style: the game's water texture,
  darker on the waves' faces and greener where they are thin, and foam in pixels of a sixteenth of a block, lit by the
  world's light and fog. The foam's patterns are made once as a texture.
- **With the patched Photon** the sheet goes through Photon's water, with its reflections, refraction and light, and the
  mod's foam and the light that shines through thin crests on top. The water's colour follows its depth evenly, although
  the ground under it goes down in steps of a block. **Other packs do not get it**: their shores stay as they
  are.
- **Inland** nothing is worked out and nothing drawn.

The sheet runs out into the still water over 16 blocks at its seaward end, at the edge of the surf's range and where chunks
are not loaded, in height, colour and foam: with the patched Photon what is left of it there is the sea beside it, with the
same waves, whitecaps and colour. In a sea of less than about 0.3 m it carries the less the lower the waves are, and
under 0.08 m there is none. The wet sand's edge is worked out for each pixel from the distance to it.

**What it costs.** Counted in the test scenes (a beach seen from its top and from above, a rock coast; 854 × 480, without a
shader pack), so not dependent on the computer:

| Breaking Waves | Vertices | Triangles | Sent to the graphics card per rebuild |
|---|---|---|---|
| Low | 2500 to 5000 | 3500 to 5200 | 180 to 320 kB |
| Medium | 4800 to 9300 | 7000 to 10100 | 340 to 590 kB |
| High | 8600 to 16900 | 11200 to 18600 | 610 to 1080 kB |

- The sheet lies over 50 % of the screen for a player on the beach who looks at the sea, and each of its pixels is worked out
  once (1.0 to 1.15 times). A pixel reads the water's texture once and the foam's patterns up to six times; a river's
  surface reads them up to twelve times.
- It is rebuilt at most 75 times a second, on its own thread (1 to 6 ms), and not at all while nothing moves. Paths out of
  view are left out, and paths further off have fewer points.
- *Off* works nothing out, sends nothing and draws nothing.

## Settings

In **Mod Menu → Terrain Diffusion → Clouds & Shader Packs**, section **Waves** (see [[HUD Settings and Maps]]):

| Setting | Config key | Default | What it does |
|---|---|---|---|
| Ocean Waves | `ocean_waves` | Medium | The open sea's waves in the patched Photon: Off (Photon's own waves), Low, Medium, High. |
| Whitecaps and Foam | `wave_foam` | on | Whitecaps in strong wind and the surf's foam. |
| Breaking Waves | `surf` | Medium | The surf within 48 (Low), 72 (Medium) or 104 blocks (High) round you, the finer the higher; Off: none. |
| Wakes in Rivers | `river_wakes` | on | Waves, foam and eddies behind rocks, piers and walls in rivers, in the patched Photon (see [[Rivers and Lakes]]). |
| Waves Sized to the Player | `waves_player_scale` | on | A metre of wave is a block, whatever the world's scale. Off: waves have the terrain's scale, about four times smaller at scale 8. |

## Known limits

- The surf follows the shore line in blocks, smoothed. At the ends of a stretch of shore, for example where a river comes
  in, waves fade out. In a bay the waves of its two sides fade out towards the middle.
- Behind a rock that stands alone in the sea the waves close again by their spread of directions, not by true
  diffraction.
- The sheet does not cast shadows, and Distant Horizons' water, further off than the surf reaches, stays flat.

## Sources

- Barber, N.F. and Ursell, F. (1948), *The generation and propagation of ocean waves and swell*, Philosophical Transactions
  of the Royal Society A 240, 527-560.
- Battjes, J.A. (1974), *Surf similarity*, Proceedings of the 14th Coastal Engineering Conference, 466-480.
- Blum, H. (1967), *A transformation for extracting new descriptors of shape*, in: Models for the Perception of Speech and
  Visual Form, MIT Press, 362-380.
- Bruun, P. (1954), *Coast erosion and the development of beach profiles*, Beach Erosion Board Technical Memorandum 44;
  Dean, R.G. (1977), *Equilibrium beach profiles: U.S. Atlantic and Gulf coasts*, University of Delaware Ocean Engineering
  Report 12.
- Dally, W.R., Dean, R.G. and Dalrymple, R.A. (1985), *Wave height variation across beaches of arbitrary profile*, Journal of
  Geophysical Research 90(C6), 11917-11927.
- Goda, Y. (2010), *Random Seas and Design of Maritime Structures*, 3rd edition, World Scientific; Kimura, A. (1980),
  *Statistical properties of random wave groups*, Proceedings of the 17th Coastal Engineering Conference, 2955-2973.
- Grilli, S.T., Svendsen, I.A. and Subramanya, R. (1997), *Breaking criterion and characteristics for solitary waves on
  slopes*, Journal of Waterway, Port, Coastal, and Ocean Engineering 123(3), 102-112; Longuet-Higgins, M.S. and Cokelet,
  E.D. (1976), *The deformation of steep surface waves on water I*, Proceedings of the Royal Society A 350, 1-26; Vinje, T.
  and Brevig, P. (1981), *Numerical simulation of breaking waves*, Advances in Water Resources 4(2), 77-82.
- Longuet-Higgins, M.S. (1970), *Longshore currents generated by obliquely incident sea waves*, Journal of Geophysical
  Research 75(33), 6778-6789.
- Longuet-Higgins, M.S. and Stewart, R.W. (1961), *The changes in amplitude of short gravity waves on steady non-uniform
  currents*, Journal of Fluid Mechanics 10(4), 529-549; Peregrine, D.H. (1976), *Interaction of water waves and currents*,
  Advances in Applied Mechanics 16, 9-117.
- Munk, W.H. (1949), *The solitary wave theory and its application to surf problems*, Annals of the New York Academy of
  Sciences 51, 376-424.
- Shen, M.C. and Meyer, R.E. (1963), *Climb of a bore on a beach. Part 3: run-up*, Journal of Fluid Mechanics 16(1),
  113-125.
- Snodgrass, F.E. and others (1966), *Propagation of ocean swell across the Pacific*, Philosophical Transactions of the
  Royal Society A 259, 431-497.
- Stockdon, H.F., Holman, R.A., Howd, P.A. and Sallenger, A.H. (2006), *Empirical parameterization of setup, swash, and
  runup*, Coastal Engineering 53(7), 573-588.
- Whitlock, C.H., Bartlett, D.S. and Gurganus, E.A. (1982), *Sea foam reflectance and influence on optimum wavelength for
  remote sensing of ocean aerosols*, Geophysical Research Letters 9(6), 719-722 (how bright the foam is in Photon).
- Zhao, D. and Toba, Y. (2001), *Dependence of whitecap coverage on wind and wind-wave properties*, Journal of Oceanography
  57, 603-616.
- Zhao, H. (2005), *A fast sweeping method for eikonal equations*, Mathematics of Computation 74, 603-627.
