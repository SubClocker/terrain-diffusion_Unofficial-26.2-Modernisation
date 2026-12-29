# Hillslope Soils, Wetness and Heat Load

How deep the soil is, how wet the ground is and how much sun a slope gets, column by column. These three site
values feed the soil profiles ([[Farming-and-Soil]]), the plants by species ([[Trees-and-Vegetation]]) and the
moss on rocks ([[Ground-Decorations]]). They are worked out from the terrain tiles only, never from placed blocks,
so they are the same whatever order chunks generate in, and they change no terrain. The biomes use the 30 m wetness
index and the glacial till too, for the water table that decides where wetlands stand ([[Biome Selection]], step 4).

## Soil and regolith depth

The depth of the soil mantle follows the soil production and hillslope transport models that geomorphology uses
for soil-mantled hills.

**Soil production** (Heimsath, Dietrich, Nishiizumi and Finkel 1997, *Nature* 388): bedrock turns into soil
fastest where it is bare and more slowly under a thick cover,

    P = P0 exp(-h / h*),   P0 = 77 m/Myr,   h* = 0.5 m

**Transport** by creep, linear on gentle ground (Culling) and nonlinear on steep ground, after Roering, Kirchner
and Dietrich 1999 (*Water Resources Research* 35), in its one-dimensional form,

    c = K ∇²z (1 + (S/Sc)²) / (1 - (S/Sc)²)²,   K = 0.0032 m²/yr,   Sc = 1.25

with S the slope (held below 0.9 Sc) and ∇²z the Laplacian of the ground at the hillslope scale. The Laplacian is
read from two rings round the column, 45 m and 120 m, weighted 0.8 and 0.2 (the 30 m ground already smooths
curvature, so the finer ring counts most): the mean height on a ring of radius r less the height at its centre is
r²/4 ∇²z.

**Mass balance** (Dietrich, Reiss, Hsu and Montgomery 1995, *Hydrological Processes* 9):

    dh/dt = (ρr/ρs) P0 exp(-h/h*) + c,   ρr/ρs = 2

solved in closed form from bare rock (u = exp(h/h*) obeys a linear equation) over the time T since the mantle was
last stripped:

- On **convex** ground (c < 0) the thickness tends to the steady state h = h* ln((ρr/ρs) P0 / -c): thinner the
  sharper the nose, and **bare rock** where transport outpaces production.
- In **hollows and on footslopes** (c > 0) colluvium keeps filling at the rate c: the deepest soils.
- T is 20 kyr (hollows refill over 10³-10⁴ years between landslides); 12 kyr on ground the last glaciation's ice
  covered; 1 kyr in glacier forefields (see below).
- **Shallow landslides** (Montgomery and Dietrich 1994, SHALSTAB) keep steep ground stripped: soil on ground
  steeper than tan φ slides whatever the water, on ground gentler than tan φ (1 - ρw/ρs) never. Over that range
  (a rise of 0.42 to 0.84 for φ = 40° and ρw/ρs = 0.5) T shrinks smoothly to 3 % of its value.

**Climate and rock.** P0 is scaled by the zone's weathering (the zonal regolith of the soil order, relative to the
3 m of a brown forest soil: laterites produce soil about seven times faster than a cambisol) and by the parent rock
(granite 1.3, soft sediment 1.2, sandstone 0.8, limestone 0.4, others 1). The thickness the model gives is then
scaled so that level, unconvex ground has the zone's nominal regolith (3 m for a cambisol, 20 m for a laterite,
as before), at most 3.5 times that in filled hollows, and never over 40 m. Whole blocks come from the thickness
by ordered dithering on 3-block cells: a mantle of 0.4 blocks covers about 40 % of a nose in small patches and
leaves the rest bare rock, 1.5 blocks in a hollow is one or two blocks deep, so the mean over an area is the
model's (alluvium, gley and peat keep at least one block). On the test world's cambisol hills (scale 8, 3.75 m
blocks) the model gives about 1.4 m on noses (Laplacian below -0.01 per m), 2.9 m on plain slopes, 5.5 m in
hollows (above +0.01 per m) and 8.7 m in the sharpest hollows and footslopes. Steep ground (a rise over 0.5)
still keeps at most one block of soil.

**Glaciers.** The ice of the last glacial maximum that the glacial landforms (U-shaped troughs and fjords) reconstruct is
kept per tile. Ground it covered has till as its parent material and a younger soil. Ground within its glacier
forefield (ice then, within about 1.5-3.5 km of today's ice) is **freshly deglaciated**: no podzol yet (a stony
leptosol) and a thin mantle. Ground the ice left 10-15 kyr ago has had time for a podzol.

## Wetness

The **topographic wetness index** of Beven and Kirkby (1979, TOPMODEL),

    TWI = ln(a / tan β)

is worked out on the 30 m ground: the specific catchment area `a` (upslope area per unit contour width) and the
local slope `tan β` come from the multiple flow direction algorithm of Quinn, Beven, Chevallier and Planchon
(1991, *Hydrological Processes* 5), the one TOPMODEL uses. Each pixel passes its accumulated area to every lower
neighbour in proportion to tan β_i L_i, with contour lengths L of 0.5 pixel across a side and 0.354 across a
corner; a = A / ΣL and tan β = Σ tan β_i L_i / ΣL over the lower neighbours. Depressions are filled first
(Priority-Flood+ε, Barnes, Lehman and Mulla 2014); tan β is at least 0.001 and `a` at most 3 km.

The index is computed per 64-pixel block from the block and a 96-pixel (2.9 km) margin, aligned to absolute
pixels, so every tile reading a place sees the same value (on the test world's hills a block's index differs from
a twice-wider window's by at most 0.02 with an 80-pixel margin; multiple flow directions spread catchments far
upslope, so a 48-pixel margin was not enough). Closed hollows wider than the margin fill
differently in the windows of two blocks: on 25 test sites two blocks disagreed about wet or dry on 1 % of the pixels
along their edges, in straight runs of up to 810 m. So the index reaches 12 pixels beyond each block, and across that band
one block gives way to the other along a wavy line; the longest straight run left is 150 m. It is kept in the tile's vegetation grid and read bilinearly per
column.

Until preview 39f the last digits of a block's index depended on which blocks were read together with it. In rare cases a plant
could therefore depend on the order in which the land was made; it no longer does. Compared with preview 39f no biome, no soil
and no plant changed on 19 tiles of coast, mountains, rivers and dunes, but somewhere in a whole world a few single plants may
stand differently.

Ground **saturates** where the index passes a threshold that falls as the climate gets wetter (in TOPMODEL the
saturation deficit of a place is the catchment's mean deficit less m (TWI - mean TWI)): 12 in a dry climate and
9.5 in a very wet one, over ±1.5 (the moisture index is precipitation over Köppen's dryness limit 20 (T + 7)). The plants'
wetness is that saturation combined with the water table beside rivers, lakes and the sea (height above the
water), and kept low on bare rock. Gley soils and peat form where the index is high (8 to 12.5) or the ground
stands little above water, in humid climates only.

## Heat load

The **heat load index** of McCune and Keon (2002, *Journal of Vegetation Science* 13: 603-606), their equation 1
for potential annual direct incident radiation with the aspect folded about the north-east / south-west axis (as
for heat load), so that south-west faces are the warmest and north-east faces the coolest:

    ln HL = -1.467 + 1.582 cos L cos S - 1.5 cos F sin S sin L - 0.262 sin L sin S + 0.607 sin F sin S
    F = |180° - |aspect - 225°||        (|aspect - 315°| south of the equator)

L is the latitude: the effective latitude of the climate sun ([[Weather-and-Climate]]), the true one on a planet.
North is -Z. The slope and aspect are taken across about 30 m of ground. At 45°, a 30° pole-facing slope has
ln(HL / HL level) of about -0.4 and an equator-facing one about +0.3; near the equator the difference vanishes.

The plants feel it as a temperature change of 2 °C per unit of ln(HL / HL level) (about -0.8 °C on that
pole-facing slope) and a water balance scaled by exp(-0.3 ln(HL / HL level)): sun-facing slopes are warmer and
drier, shaded slopes cooler and wetter.

## Moss

Rocks and boulders on dry ground turn mossy at the biome's rate ([[Ground-Decorations]]) times a damp-shade factor:
(0.25 + 1.75 smoothstep(5, 10, TWI)) × exp(-3 ln(HL / HL level)), at most 3 times the rate and 95%. Rocks in seeps,
hollows and on shaded slopes are mossy; those on dry, sun-facing noses mostly bare.

## Cost

The indices cost a few milliseconds per 64-pixel block of 30 m ground (about 2 km), once per block, on the terrain
thread; the per-column work is a bilinear read and a closed-form expression.
