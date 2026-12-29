# Hills and Cliffs

How the ground is shaped between one block and about a kilometre: rounded hilltops, spurs and hollows, valley sides,
cliffs with ledges, buttresses and chutes, badlands, landslide ground, and bare rock knobs where ice went over. The terrain model draws
the land on a 30 m grid; everything finer comes from the models on this page, run on that ground and on layers of rock. In
worlds with rock by region those are the layers you dig through; in worlds whose rock has a history
[they are not](#where-the-rock-has-a-history).

Related pages: [[Terrain and Scales]] · [[Geology]] · [[Scree and Talus]] · [[Glacial Landforms]] · [[Hillslope Soils and Wetness]]

Setting: `worldgen.hill_relief` in `config/terrain-diffusion-mc.properties` (default `true`). It applies to worlds of
relief version 8 or newer at **scale 3 and up** (at scales 1 and 2 a block is 30 or 15 m, too coarse for any of it).
`false` brings back the older slope detail (noise on steep ground and drawn gullies). A world keeps the setting it was
created with (`feature_versions.hill_relief` in its saved settings), so its chunks always join; a change in the config
counts for new worlds only.

**Only in new worlds** (made after preview 38): the scree at the foot of cliffs as [[Scree and Talus]] describes it, the even
and great faces and sharper rims of rock walls, the stronger ledges of sandstone, and the rarer, wider hollows of moraine and karst.
In a world made before, villages, roads and brooks stand on the ground as it was, and a cliff would change in
the middle where the generated land ends. So such a world keeps the older shapes everywhere, also in land it generates
later (`feature_versions`, key `shapes`). The page *This World* of the
mod's settings tells which of them an open world has ("Shapes of Cliffs and Flat Ground"). To see a place you know with the new shapes, make a new world with the same seed.
The [calmer rock walls](#calmer-rock-walls) are newer still: only worlds made with preview 40 or later can have them.

---

## Hills: soil creep against running water

Real hills are the balance of two processes. Soil creeps downhill and rounds the ground; running water gathers in
hollows and cuts them. The mod runs both on the ground of the terrain model:

```
dz/dt = div( D grad z / (1 - (|grad z| / Sc)^2) )  -  K A^m |grad z|  +  U
```

- **Creep** is the nonlinear soil transport of Roering, Kirchner and Dietrich (1999): flux grows in step with slope on
  gentle ground and without bound near a critical gradient `Sc`. So hilltops are convex, and slopes straighten downhill
  towards `Sc` instead of steepening for ever.
- **Water** cuts by the stream-power law with drainage area `A` (m = 0.5).
- **Spacing.** The two set one length, `Lc = (D / K)^(1 / (2m + 1))`. A hollow narrower than a few `Lc` is filled by
  creep faster than water can cut it, so given time ridges and valleys come out evenly spaced at roughly ten `Lc`
  (Perron, Kirchner and Dietrich 2009). `Lc` is the main input here. In the time the mod gives them, the hollows the 30 m
  ground already hints at grow first, and `Lc` decides how deep, how sharp and how close together they get.
- **`U`** holds the land where the terrain model put it: after each step the mean height of every 120 m of ground is
  returned to what it was, the lost height being given back to its slopes, not to the flat beside them. Mountains, plains
  and river valleys keep their place; only the form below that size changes.
- **Rivers first.** The model runs on the ground as the rivers have cut it, and drains to the water at its foot. So the
  walls of a gorge get spurs, ledges and scree like any hillside; the water, its banks and its flood plain stay as the
  river made them.

It is solved on cells of about 7.5 m (2 blocks at scale 8) for 18,000 years in 6 implicit steps.

**Even hillsides run longer.** The 30 m ground of the terrain model is smoother below some 200 m than real land: on slopes,
its relief at that size was 4 to 10 m in the places measured, where lidar shows 6 to 14 m. A hillside as even as a ramp (less than 3 m of it) therefore
evolves up to 3.5 times as long, one that already has hollows (over 7 m) no longer than before. The sides of valleys that a
river cut as even banks get the longer time too. Two exceptions: walls steeper than 37° keep their shape, and a **dip slope**,
which runs with the bedding of its rock (to within some 10°), stays even while the scarp across the beds is cut.

**Slides hold the slopes back.** Soil and weathered rock do not stand steeper than an angle of rest of about 41°, from place
to place some 30° to 49°; bare rock stands steeper. Half of what rises above it is taken off. So water that cuts deeper
makes no steeper hillsides (threshold slopes: Schmidt and Montgomery 1995; Burbank and others 1996).

| Rock | `Lc` | `Sc` | Looks like |
|---|---|---|---|
| Soft sediment, 200-500 mm of rain | 3.2 m, D = 0.0012 m²/yr | 1.8 | **badlands**: hollows every few tens of metres, knife ridges, and [rills](#badlands) between |
| Soft sediment, wet or very dry | 11 m | 1.2 | low rounded hills |
| Ordinary (folded) rock | 12-13.5 m; 9 m in heavy rain | 1.4; 1.2 | soil-covered hills and spurs |
| Volcanic | 13 m | 1.8 | |
| Sandstone | 14 m | 1.7 | |
| Limestone | 15 m, up to 22 m where wet (rain sinks into karst) | 1.8 | broader, smoother |
| Granite and gneiss | 16 m | 2.4 | broad ribs and couloirs |

`Lc` grows by up to 35 % on frozen ground (solifluction smooths it), 25 % in true desert, and 50 % where ice of the last
glaciation lay (it wore the spurs down). In hard rock it falls in **fracture zones**, some 70 and 110 m apart in two
sets, where water cuts up to five times as easily: these open as chutes between buttresses. Bare rock does not creep, so
chutes stay narrow; down a sheer wall water falls as a film or a spray and cuts little. Only the **couloirs** go through a
whole wall from top to bottom: master fracture zones some 300 and 420 m apart, 8 to 16 m wide, which snow, falling rock
and debris flows keep open.

The lengths were set from lidar: real ground averaged to 30 m, grown back with this model, and compared with the real
3.75 m ground (see [Measured](#measured-against-real-ground)).

### Badlands

Bare clay hardly creeps: its crust sheds the rain, and water cuts rills some 10 to 25 m apart (Howard 1997), closer than
cells of 7.5 m tell apart. There a second run of the same model, on cells of 3.75 m, cuts rills into the ground the first one made
(`Lc` = 0.55 m, D = 0.0012 m²/yr, `Sc` = 1.6, 9,000 years), the mean of every 30 m staying what it is. Worlds below scale 6
have blocks too large for them. Badlands lie on [[Geology|soft sediment]] with 200 to 500 mm of rain.

## Slide ground

Clay, shale and tuff fail in slides long before a slope is as steep as rock can stand. On weak beds, on slopes of some 7 to
25°, parts of a hillside are laid out in **slide blocks** 35 to 250 m long: each has turned as it went down, so there is a
hollow below its scarp and a bulge at its toe, and as much ground is added in one as is gone from the other. Lidar shows
such ground as the hummocky, 30 to 150 m wide lumps by which slides are told from water-cut hills (Booth, Roering and Perron
2009); the names of the parts are those of Cruden and Varnes (1996). It lies in patches some hundred metres across, on the
rock that is weak at that height; it is rare in dry country and absent from old, hardened rock. Till that glaciers left on
bedded rock is hummocky in the same way.

## Cliffs and benches: the strength of the beds

The steepest slope a rock mass can hold falls with its height (Culmann 1875; Schmidt and Montgomery 1995 use it for the
relief of whole mountains):

```
Hc = (4 c / γ) · sin β cos φ / (1 − cos(β − φ))
```

`c` and `φ` are the cohesion and friction angle of the whole jointed mass, not of a hand sample. The mod gives each
formation of the [[Geology]] a class, in the order Selby's (1980) rock-mass strength ranks them:

| Class | Formations | c | φ | Stands at |
|---|---|---|---|---|
| Massive | white and red sandstone, massive limestone, basalt flows, quartzite, granite and gneiss | 900 kPa | 40° | 80° (as steep as faces get here) |
| Strong | cap and grey limestone, dolomite, marble, andesite | 450 kPa | 37° | 60-80° |
| Fair | chalk, brown sandstone, arkose, red beds, breccia | 140 kPa | 32° | 45-65° |
| Weak | shales, siltstone, coal measures, tuff | 45 kPa | 27° | 33-45° |
| Clayey | mudstone, marl, weathered flow tops | 25 kPa | 24° | 28-40° |

A steep hillside cut through a pile of beds keeps its **mean** slope but spends it unevenly: hard beds stand as cliffs
at their limit angle, soft ones lie back as slopes and benches. With rock by region it reads the same rock as the blocks, so every
cliff is a hard bed you can see, and the bench below it a soft one. No two beds of a kind are alike: most are middling,
some make the great cliffs, and a thin one is more easily lost than a thick one. Thin beds of the other kind (hard ones of
4 to 10 m every 9 to 27 m of shale, soft ones of 2 to 5 m in the cliffs) make ledges and recesses, some of them strong; a
ledge runs on for some hundred metres and is then lost, most of all under forest, and on gentle ground soil covers them all.
Beds also swell and thin by up to 7 m along a hillside, and here and there soil and scree lie over them, thick beds and
all, for one or a few hundred metres.

### Where the rock has a history

New worlds have rock with a history ([[Geology]]; preview 40 and later, *Rock with a History*). There **the ledges do not follow the layers
you see**. Hillsides are still cut after the stack of layers their region would have had, so a cliff can stand in a soft bed, and in
folded country a ledge can run across steep beds. One thing they do take from the rock that lies there: where it has no beds
(granite, gneiss, lava) no ledges of beds are cut, and the wall stands by its joints. Cutting hillsides in the beds that really
lie there was tried and counted at twelve places. Their walls stood in hard beds hardly more often than before, so it was left out.

### What else shapes them

- **Dip.** Beds dip with the geology, so plateaus become mesas with caprock, tilted ones cuestas with a scarp on one side.
- **Granite and gneiss** have no beds: walls of 44 to 97 m, and between them, here and there, ledges along sheeting joints
  and shear zones. Elsewhere joints that dip steeply along the wall cut it into leaning **panels** 24 to 71 m high with
  narrow ramps between. So a face is seldom one sheet: real alpine walls are crossed by a ledge, a ramp or a chute every
  50 to 200 m.
- **Rims follow the joints.** A joint block that stands forward carries the edge of its cliff with it, so rims run in
  corners from joint to joint, not along a smooth contour.
- **Caprock breaks off sharply.** Where beds lie flat and the country is dry, the top bed of a cliff ends in an edge, not in a
  curve: there is little soil to round it, and frost and salt take whole joint blocks. The gentle
  ground above such a rim is carried on outwards to its edge, over the curve, by at most 9 m of height. It needs a wall
  below and ground flatter than 31° above. Only strong caps have them: sandstone, limestone and lava. Clay, shale, mudstone and
  red beds, the rock of badlands, wear round and have none, and neither have wet hills or mountainsides that are steep above the
  cliff too.
- **Steep mountainsides** keep their ledges on the ribs; the chutes between are full of what fell.
- **Soil hides beds.** In dry country they begin to show on slopes of 13° and stand out fully from 27°; under forest from
  27° and 45°; where frost keeps the ground bare from 20° and 37°. The old, folded rock of ordinary hills keeps its soil
  even where it is dry.
- **Bounds.** A bench cannot sink into the valley floor or rise over the summit near by, and the cliffs and benches die out
  where the slope they are cut in ends.

**Joints.** Faces break into large blocks, some 18 to 75 m wide, along two sets of near-vertical master joints that follow
the foliation and bend with it. Inside each block smaller joints break it up its own way: their direction (up to 35° off),
their spacing (9 to 30 m) and how far the pieces stand apart differ from block to block, and a third of the blocks are
whole. The face of a block is a facet that leans between its joints, so walls show buttresses, corners and flutes but no
ruled lines; joints are close in some stretches of a wall and rare in others.

**Even faces.** A wall that stands aslant to the grid of the world cannot be even in blocks: it breaks into pillars one block
wide, and lidar walls turned into blocks do the same. So on slopes of more than some 40° the wall is parted into pieces as
wide as its joints stand apart. Each piece runs along the grid and takes over its whole width the heights of the ground at
its middle; between two pieces is a sharp corner, which makes up for the slant. The pieces differ in width and stand up to
4 m before or behind the line of the wall, and some break into ledges a few metres deep. Where the wall stands, its height and
its mean slope stay the same. The rock at the middle of a piece says for all of it how far it turns into an even face:
sandstone and other hard beds fully, granite and gneiss by two thirds, clay and shale and gentle ground not at all. And from
top to bottom a piece only falls: where the pieces above and below do not fit together there is a ledge, never a row of blocks
standing over the one behind it. The width is from lidar ground of 1 m (windows of 900 m, walls of 50 to 62°): how far one can go along a face before it has turned by 20°.

| Place | Rock | Middle | Middle half |
|---|---|---|---|
| Longs Peak | granite | 22 m | 13-39 m |
| Teton Range | gneiss and granite | 19 m | 12-31 m |
| Black Canyon of the Gunnison | gneiss | 23 m | 14-45 m |
| Mount Whitney | granite | 24 m | 13-42 m |
| Grand Canyon | bedded | 21 m | 13-33 m |
| Canyonlands | sandstone, bedded | 23 m | 14-60 m |
| Zion | massive sandstone | 52 m | 26-113 m |

The mod uses a mean of 19 m, and never less than three blocks. In sandstone beds 200 m thick and more, as at Zion, it is 30 m.
That is less than measured, on purpose. By the table a face at Zion is 2.4 times as wide as one in granite, which would be 46 m.
But real faces run aslant to the blocks as often as not and come out in shorter pieces, while those of the mod run along them:
with 46 m more than a fifth of the tall steps stand in faces wider than 12 blocks, with 30 m some 13 %, and on the real ground
in the same blocks 9 % (counted in the heights of the ground, before the rows of the cliffs move). For the same reason the turn
into even faces grows weaker where a wall runs aslant to the blocks: from 11° on, and by 80 % at 31° and more. Otherwise the
corners between the faces stand far too high. In the thick sandstone, whose own faces are that high, it is 65 % at most, from 17° on.

**Great faces.** In granite and gneiss, and more weakly in thick hard beds, the even slope between two ledges is taken up by
one tall sheer face, 30 to 75 % of the height of a strip some 75 m wide and 200 m long, with slabs above and below it. The
faces follow whichever of four joint directions runs nearest to the wall.

**Walls in blocks.** Five walls in finished blocks, laid by the mod's own steps outside the game: after the rows of the cliffs have
moved (see below) and loose blocks are gone. Each is a square of 512 blocks at scale 8, looked at from above as the
survey plane does, on slopes of 50 to 62°. The ground under all of them is lidar ground averaged to the 30 m of the terrain model, so
everything finer is the mod's own. Each cell reads lidar ground cut into the same blocks · worlds made before · new worlds:

| Place | High steps, % | Steps of 5 to 7, % | Lone columns, % | Faces 3 to 12 wide, % | Wider faces, % | Level steps, % |
|---|---|---|---|---|---|---|
| Grand Canyon | 7.0 · 9.1 · 7.4 | 12 · 20 · 17 | 12 · 19 · 14 | 69 · 57 · 64 | 4 · 4 · 7 | 13 · 19 · 17 |
| Teton Range | 4.7 · 2.4 · 1.4 | 14 · 11 · 9 | 13 · 20 · 18 | 63 · 57 · 60 | 7 · 4 · 6 | 14 · 12 · 11 |
| Longs Peak | 1.5 · 4.9 · 2.2 | 8 · 11 · 9 | 13 · 22 · 17 | 67 · 58 · 62 | 3 · 2 · 4 | 9 · 13 · 11 |
| Zion | 6.2 · 7.9 · 4.6 | 13 · 19 · 12 | 12 · 30 · 24 | 63 · 46 · 56 | 9 · 2 · 2 | 16 · 17 · 15 |
| Canyonlands | 13.3 · 8.0 · 2.8 | 25 · 22 · 12 | 7 · 22 · 21 | 71 · 53 · 54 | 9 · 3 · 4 | 26 · 15 · 9 |

*High steps* are steps of eight blocks and more, as a share of all height, and the next column is the same for five to seven blocks.
*Lone columns* are tall steps (three blocks and more) one block wide, and the two after it are tall steps that stand in faces of that width.
*Level steps* are places where the wall does not rise from one block to the next, as a share of all.

Lone columns are fewer at the first four places, still more than on the real ground, and at Zion twice as many. At the Teton Range the steps
came out lower than they were and than they should be. One-block shafts did not get rarer at the Grand Canyon (7 to 8 to the km² before and
now, none on the real ground); single blocks are at most 1.4 to the km² everywhere.

**Canyonlands is far off, and further than before** (by 12.8 percentage points in the mean, against 9.8 in worlds made before and 2 to 5 at the other four now). Its real
walls stand in tall sheer steps with level benches between them; the mod's walls there rise in many small steps. Moving the rows only half as far (below) is what cost it its high steps. It was
counted in finished blocks only after that had been set, and had no part in the choice.

High steps are missing where the ground is steepest. In granite and gneiss (Teton Range, Longs Peak, Mount Whitney, the Black Canyon of the Gunnison, Yosemite
and Liberty Bell in Washington together) the share of all height in steps of eight blocks and more is about right on ground that rises by less than 70° over 30 m. From 70 to 75° it is
6 % against 14 % on the real ground, and above 75° it is 7 % against 39 %.

**The rock of preview 40** (page [[Geology]]) leaves this as it is. Four walls (the Black Canyon, Mount Stuart, Pingora Peak and the Teton Range) were
laid into it at two places each. As far as two places per wall can show, granite walls are neither better nor worse than in preview 39, and nearly vertical
parts are still too rare: above 75° 9 % of the height stands in steps of eight blocks and more, against 41 % on the real ground (nearly all of that ground is in the Black Canyon). Ribs, where a block of a very
steep wall stands out from both neighbours along it, are 10 % of such blocks; they are 4 % on real walls and were 8 to 11 % in preview 39. The rock was chosen
by where the wall was laid, so this tests the shape of walls and not whether granite lies in the right places.

Upright cliffs between ledges were tried for these parts and left out. They brought the high steps (36 % above 75°) and took ribs away (7 %), but walls of 50 to 62°
came out further from the real ones than in preview 39 at three of the four. They reached into ground beside the steepest parts, where real walls have neither
cliffs nor ledges, and they began at the same slope on every wall, which real walls do not. A second attempt comes after preview 40.

Before a place is counted, look at how much of it lies between 50 and 62°: Mesa Verde has too little for a number, though its cliffs are well known.

**Rows of the cliffs.** After the shape of the ground is made, each row of blocks in a cliff is moved in or out by the hardness of its rock, up to 13 m, and
notches at the foot and alcoves are cut. That gives the overhangs. In new worlds the ground has ledges and faces of its own, and rows moved the full way
broke them up again. So there they move half as far; notches and alcoves are as they were.

The table shows how far each state is from the real walls: the mean difference over the six columns above, in percentage points (less is better).

| In finished blocks | Grand Canyon | Teton Range | Longs Peak | Zion | Mean of these four | Canyonlands |
|---|---|---|---|---|---|---|
| Worlds made before | 5.9 | 4.2 | 4.8 | 8.7 | 5.9 | 9.8 |
| New ground, rows moved the full way | 6.0 | 3.3 | 4.2 | 8.1 | 5.4 | 10.1 |
| **New ground, rows moved half as far (new worlds)** | 3.0 | 3.3 | 2.3 | 5.0 | 3.4 | 12.8 |
| New ground, rows moved a quarter as far | 2.3 | 2.9 | 2.0 | 4.5 | 2.9 | 13.6 |
| New ground, rows not moved, notches and alcoves cut | 3.2 | 2.8 | 2.2 | 3.6 | 2.9 | 13.3 |
| New ground, neither rows, notches nor alcoves | 2.7 | 2.8 | 2.2 | 4.2 | 2.9 | not measured |

The half was picked by a rule set before the weaker rows were measured (rows moved the full way and not at all had been seen at the Grand
Canyon by then): the largest share that comes within a tenth of not moving the rows at all, at
the Grand Canyon and the Teton Range. Longs Peak and Zion had no part in it and only had to confirm it. A quarter came nearer at all four, so
it was tried on four granite walls that had no part in either choice (Mount Whitney, the Black Canyon of the Gunnison, Yosemite, Liberty Bell). The full way is off by 3.5 there in the mean,
half by 2.6, a quarter by 2.5 and no move by 2.9: the half stays. Of all nine places it is nearer than the full way at six, the same at the Teton Range and Liberty Bell and worse at Canyonlands, whose thick
sandstone wants the full way. Which rock wants which is not settled: the Grand Canyon and Zion have beds too and are nearer with the half.

It has a price: fewer overhangs. The share of columns on walls with air under rock falls from 5.5 to 4.1 % at the Grand Canyon,
from 9.0 to 5.4 % at Zion and from 0.6 and 1.0 to 0.1 and 0.2 % in the granite of the Teton Range and Longs Peak. How many there should be is not known yet: a survey from above does not see them.

**By the water** none of these three shapes is laid on: sharp rims, even faces and great faces begin 20 m above a river or
lake and show fully from 56 m above it. A river has its say in this as far as 250 m from its banks, where its valley floor ends. The banks below are the river's own (see [[Rivers and Lakes]]).

**Weathering of the face**, block by block: soft beds are cut back and hard ones overhang a little, in new worlds half as far as before (see
*Rows of the cliffs* above); blocks one block thick are no longer left standing (see [Fins](#no-more-fins)).

**Talus.** The rockfall model of [[Scree and Talus]] gets the cliffs and benches too, so each cliff has its own scree below
it, and it lies on the bench that caught it. The scree is as thick as the wall is high, the climate frosty and moist, and the
rock hard: it leans on the foot of the wall as a slope of some 34°, higher where a chute ends.

### Beds do not follow the walls

In canyon country the strong beds make the cliffs and the weak ones the slopes between them. The ground of this mod comes from a model
that knows nothing of beds, so a cliff can stand in shale. Moving the beds up or down until strong ones lie where the walls are was
tried and left out. On real ground at Canyonlands and Colorado National Monument the share of the walls in strong beds rose from 58 %
to about 85 to 90 %, but about one place in ten came out worse than before. The pile of beds has 320 m of weak rock in one piece. Between two
places that take different strong beds that rock has to pass the height of the walls, in a strip some 6 km wide if beds may dip by 3°.

### Calmer rock walls

Seen in blocks, most real walls of granite are restless: of the blocks of a wall, one column in three has a height of its own.
One real wall in four is calmer, with one column in five at most. New worlds (preview 40 and later) make the steep walls of rock
without beds like that quarter, since the restless ones look untidy as blocks. **This is a choice for the eye and no gain in truth.** To have the walls as
most real ones are, set `worldgen.rock_walls=measured` (page *Land & Rivers*: "Rock Walls") before you create the world.

Two sets of upright joints at right angles cut the rock into pieces some 9 m wide. In six pieces of ten each row stands at one
height, that of the ground at its middle, so the piece is a slab with straight edges; the other four stay as they were. A wall
that runs aslant to both sets becomes a row of corners.

Two things are not as in nature. The joints turn from place to place, but by no more than 10° from the lines of the blocks: faces
that run across the corners of the blocks come out as pillars one block wide, whatever is done. And the share of calm pieces is six
in ten everywhere, while real walls are calm in some places and restless in others.

- **Slope.** Below 40° no block changes. From 40 to 50° the share of calm pieces grows from none to all that ever are. Above
  50° it stays the same; above 65° nothing was measured, and the rule simply goes on.
- **Rock.** Only rock without beds: granite, gneiss and the like. Beds of sandstone, limestone and shale keep their ledges.
- **By the water, and for scree,** everything stays as it is.

## Rock knobs where the ice was

On hard rock that lay under ice (but not under its moraines), gently sloping ground is scoured in patches into knobs some
50 to 200 m long and up to about 15 m high: smooth on the side the ice came from, plucked steep on the other (*roches
moutonnées*). The ice direction is that of [[Glacial Landforms]].

## Hollows and mounds of flat ground

Flat ground is smoother than it feels. Hollows without an outlet, 1 m deep and more, were counted on lidar ground averaged to
3.75 m (windows of 14.7 km²) and, by the same program, on the ground the mod lays on the same places' 30 m ground:

| Ground | Real, per km², 25-90 m across / wider | Mod before | Mod now |
|---|---|---|---|
| Moraine: Becker, Minnesota | 0.9 / 0.7 | 185 / 22 | 4.9 / 7.2 |
| Moraine: Coteau, North and South Dakota; Leaf Hills, Minnesota | 0.2-1.1 / 0.5-2.2 | 196 / 25 (North Dakota) | not run |
| Karst: Mitchell, Indiana | 9.8 / 9.6 | 59 / 17 | 14 / 11 |
| Karst: Park City, Kentucky | 9.3 / 7.1 | not run | not run |
| Granite knobs (tors): Vedauwoo, Wyoming | 9.4 / 3.1 | 16 / 3.1 | 13 / 3.2 |

The numbers "now" are for a typical region. Regions differ: the noise that sets the density is some 9 km long, and from one
region to the next sinkholes stand on 2.5 to 68 % of the places where one could (every 95 m), kettle holes on 0.2 to 14 %
(that is four fifths of the ground; the rest has fewer or more).
In karst the middle hollow is 83 m wide and 2.0 m deep, on the real ground 89 m and 1.9 m. The ground's roughness fits as
well: on moraine, relief narrower than 30 m varies by 0.2 m (standard deviation; real 0.15 to 0.23 m, before 1.4 m).

Moraine still has more hollows than the lidar shows. That is meant: a survey from the air sees neither the hollows that have
filled with water nor those that filled with peat and soil. Worlds made before keep their older ground.

## No more fins

Faces used to show thin fins of rock and one-block pillars. They came from the block-by-block weathering of steep faces:
two neighbouring rows of a face were moved by different amounts, and where one came forward and those beside it went back,
a plate one block thick was left. Rock that is a single block thick in either horizontal direction is now removed unless
the ground itself is that thin, and rock is only added where most of the blocks beside it are rock.

A single block that sticks out of a face, with nothing over or under it and one neighbour at its side, is taken away as well: no
real stone hangs like that.

In new worlds the ground itself is looked through too, when its shapes are made and before sand and scree are laid on it: a block that stands more than a block's
height over what is beside it is taken down to it, and a shaft one block wide is filled. Real ground in blocks of the same size
hardly has them (0.3 to the km² at Grand Canyon and in the Teton Range, two blocks and higher). Whatever is two blocks wide stays, and so
do the banks of rivers and lakes and the rocks in the sea.

Counted in blocks of steep ground, per 1000 exposed side faces, before · now:

| | One-block pillars | Overhanging one-block slabs | One-block slots |
|---|---|---|---|
| Canyonlands | 5.8 · 0.3 | 3.4 · 1.2 | 38 · 10 |
| Grand Canyon | 2.8 · 0.4 | 4.4 · 2.2 | 25 · 12 |
| Yosemite Valley | 1.3 · 0.8 | 0.4 · 0.3 | 10 · 6 |
| Teton Range | 5.5 · 0.6 | 0.3 · 0.3 | 32 · 12 |
| Endless world, volcanic range (two places) | 1.5 · 0.1 and 3.2 · 0.3 | 1.2 · 0.2 and 0.1 · 0.0 | 20 · 6 and 40 · 20 |
| Planet, mountains | 0.2 · 0.0 | 0.1 · 0.0 | 11 · 2 |

Free-standing plates larger than six blocks are rare in both (at most 0.05 per 1000 faces) and no block floats.

## Measured against real ground

All numbers of this section are from the heights of the ground, before the rows of the cliffs move; *Walls in blocks* [above](#cliffs-and-benches-the-strength-of-the-beds) counts the finished blocks.

Lidar ground of thirteen American landscapes (USGS 3DEP, 3.75 m) was averaged to the 30 m grid of the terrain model and given
to the mod, which had to put the finer shape back at scale 8. Each cell reads real · before · now, "before" being the mod
with its drawn gullies and noise, without this model:

| | Median slope (°) | Over 45° (%) | Over 60° (%) | Hillslope length (m) | Crest curvature (1/km) | Roughness at 15 m (m) | at 60 m (m) |
|---|---|---|---|---|---|---|---|
| Great Smoky Mountains | 34 · 31 · 34 | 0.7 · 2.2 · 2.7 | 0.0 · 0.0 · 0.0 | 33 · 36 · 39 | 38 · 25 · 34 | 0.53 · 0.56 · 0.53 | 3.3 · 2.8 · 3.7 |
| Oregon Coast Range (held out) | 26 · 23 · 27 | 1.2 · 1.9 · 0.9 | 0.0 · 0.1 · 0.0 | 49 · 55 · 46 | 12 · 12 · 15 | 0.54 · 0.55 · 0.49 | 3.0 · 2.5 · 3.1 |
| West Virginia hills (held out) | 28 · 27 · 28 | 2.3 · 0.9 · 0.2 | 0.3 · 0.0 · 0.1 | 54 · 48 · 60 | 19 · 17 · 18 | 0.57 · 0.47 · 0.38 | 3.0 · 2.5 · 2.6 |
| Gabilan Range | 16 · 15 · 15 | 0.0 · 0.1 · 0.2 | 0.0 · 0.0 · 0.0 | 85 · 88 · 88 | 8 · 10 · 10 | 0.23 · 0.36 · 0.23 | 1.8 · 1.8 · 1.6 |
| Valley and Ridge | 10 · 11 · 11 | 0.2 · 0.1 · 0.1 | 0.0 · 0.0 · 0.0 | 110 · 136 · 87 | 6 · 9 · 8 | 0.30 · 0.37 · 0.30 | 1.4 · 1.4 · 1.5 |
| Driftless Area | 10 · 11 · 11 | 0.1 · 0.1 · 0.0 | 0.0 · 0.0 · 0.0 | 151 · 125 · 123 | 6 · 8 · 7 | 0.26 · 0.38 · 0.32 | 1.4 · 1.6 · 1.4 |
| White River Badlands | 8 · 8 · 7 | 8.0 · 1.0 · 2.1 | 0.2 · 0.0 · 0.0 | 46 · 75 · 56 | 11 · 10 · 9 | 1.24 · 0.50 · 0.58 | 4.4 · 2.8 · 3.8 |
| Mesa Verde | 10 · 13 · 11 | 3.6 · 4.0 · 3.3 | 0.7 · 0.2 · 0.4 | 63 · 69 · 67 | 5 · 9 · 7 | 0.64 · 0.61 · 0.49 | 2.8 · 2.3 · 2.6 |
| San Juan Mountains | 26 · 26 · 24 | 4.5 · 4.5 · 4.4 | 0.6 · 0.4 · 0.5 | 60 · 56 · 66 | 13 · 12 · 11 | 0.89 · 0.64 · 0.47 | 3.0 · 2.4 · 2.3 |
| Canyonlands | 21 · 24 · 21 | 13.3 · 15.2 · 14.4 | 6.2 · 3.9 · 4.6 | 41 · 49 · 51 | 10 · 10 · 10 | 2.21 · 0.92 · 1.04 | 6.7 · 4.3 · 4.6 |
| Grand Canyon | 28 · 28 · 25 | 19.8 · 21.3 · 20.2 | 8.8 · 6.8 · 8.3 | 36 · 41 · 44 | 9 · 11 · 12 | 2.08 · 1.01 · 1.56 | 6.9 · 4.7 · 6.1 |
| Yosemite Valley | 26 · 25 · 25 | 20.3 · 21.8 · 22.7 | 8.8 · 8.7 · 10.2 | 38 · 46 · 37 | 5 · 8 · 7 | 1.94 · 0.92 · 1.69 | 6.9 · 4.7 · 5.5 |
| Teton Range | 35 · 35 · 33 | 26.9 · 29.0 · 26.2 | 11.6 · 10.3 · 10.1 | 35 · 35 · 35 | 14 · 16 · 16 | 2.18 · 1.01 · 1.83 | 7.4 · 5.0 · 6.8 |

"Held out" places were not used to set any number of the model. Closer to the real ground than before: roughness at 60 m
in 10 of the 13, roughness at 15 m in 9, crest curvature in 8, median slope, hillslope length and ground over 45° in 7.
Averaged over all 13, each of the seven measures is nearer to the real ground. Worse than before: the San Juan Mountains,
Mesa Verde and the West Virginia hills are smoother at 15 m than they were and than they should be.

The table was measured before even hillsides ran longer. That rule was set with another test. The terrain model's ground is
smoother than averaged lidar below some 200 m, so the relief of the fifteen places below that size was cut to 35 % before the mod
got them, and it had to grow the rest back. Distance to the lidar over sixteen measures of slope, roughness, valley spacing and
cliff height (0 = the same), without and with the longer run:

| | Without | With |
|---|---|---|
| Six places used to set it (Smoky, Oregon, West Virginia, Gabilan, Valley and Ridge, San Juan) | 0.324 | 0.276 |
| Nine others | 0.237 | 0.219 |

On ground as smooth as the terrain model's the hills thus come closer to the real ones (0.237 to 0.219 for the nine places that
had no part in the settings); on rougher ground they overshoot: with the lidar only averaged to 30 m and nothing taken away, the
distance over the fifteen places grows from 0.136 to 0.154, most of all in the Oregon Coast Range (0.102 to 0.215). In the first
test fourteen of the fifteen come closer and Yosemite Valley moves away (0.079 to 0.089). The dip-slope rule could not be tested
this way, since the rock layers of the mod do not follow those of the real places.

### Why landscape evolution is off

`worldgen.landscape_evolution` lets rivers cut the 30 m ground before the hills are made. It was tested in December 2026 on
six real places (Great Smoky Mountains, Oregon Coast Range, Gabilan Range, Valley and Ridge, San Juan Mountains, West
Virginia). Their relief below about 200 m was first lowered to 35 %, so that the models had to put it back. Distance to the
lidar ground over 16 measures, mean of the six (0 = the same). The longer run of this table is an earlier setting of the
one the mod now uses, which comes to 0.276:

| Neither | Landscape evolution | The hill model, run longer | Both |
|---|---|---|---|
| 0.324 | 0.319 | 0.279 | 0.278 |

At its default strength it hardly changes such ground. At strength 4 it puts back up to about half of the missing spread
of slope, but in the wrong places: the correlation with the real relief falls from 0.97 to between 0.95 and 0.86. In very
high and steep mountains of the mod it does cut many new valleys (up to 40 m deep), for which there is no real ground to
compare. The places are only 3.84 km wide, so large rivers had no part in the test.

## Cost

In the Canyonlands and the Great Smoky Mountains a tile of 256 by 256 blocks took 0.57 and 0.71 s with the model, and 1.1
to 1.5 s with the drawn gullies it replaces (medians, terrain model not counted, same busy four-core machine, one run after
the other). The blocks of a chunk cost 13 ms on the planet place both before and now, and removing loose blocks 0.2 to 2 ms
a chunk.

Running the hills on the ground the rivers have cut adds 14 % to a tile's processor time (244 to 277 ms, 4096 by 1024 blocks of the
Smoky Mountains walked from end to end, terrain model not counted). A tile holds 256 chunks, so that is 0.13 ms a chunk.

The rims, rock faces, scree and flat ground of new worlds (preview 39) were measured against preview 38's own code: both in one
program, taking turns, twelve pairs a place, on lidar ground at scale 8. Processor time of a tile without the terrain model, in
ms, middle of the twelve; first a view of 4 by 4 tiles, then two more columns of it, as when a player walks on:

| | Preview 38 | Preview 39 | Change | First view | Walking on |
|---|---|---|---|---|---|
| Teton Range (rock walls) | 335 | 369 | +10 % | +15 % | -1 % |
| Becker, Minnesota (moraine) | 260 | 257 | -1 % | -7 % | +15 % |
| Park City, Kentucky (karst plain) | 234 | 206 | -12 % | -3 % | -35 % |

At the Tetons 34 ms more a tile are 0.13 ms a chunk. That the new shapes, which take more steps, cost so little is due to other
parts of a tile that now take shorter ways to the same numbers. What neighbouring tiles
share is kept, up to 77 MB (some 35 MB after a view of 8 by 8 tiles in the Tetons), and let go when the world is closed. The
time of the terrain models, which is far longer, is in none of these numbers.

## Limits

- The finest shape is about 7.5 m for hills (3.75 m in badlands) and one block for rock faces. Smaller rills, single
  boulders and overhangs deeper than a few blocks are not part of this model.
- Real rock faces are rougher than these at 15 m (half as rough in the Canyonlands), the badlands less steep than real
  ones (2 % over 45° for 8 %), and the very steepest ground (over 70°) is still scarcer than in the
  Canyonlands or the Grand Canyon.
- Valley networks follow the hollows that the 30 m ground already hints at; where that ground is a perfectly even slope,
  the small valleys on it are the model's own and stay shallow.
- Walls one block wide with lower ground on both sides still stand along some steep shores. In ten coast windows 214 were
  counted, all but seven of them where high mountains meet the sea (lidar of Mount Whitney, Yosemite and the Tetons, set at sea
  level). Part of them comes from the joint blocks, the rest has a cause not found yet.
- A real wall of some 500 m that stands directly in water was not tested. On made-up ground of that kind the water keeps its
  place, but the wall above it moves by up to 127 m, since old ledges are broken up into slopes.
- In worlds whose rock has a history the ledges do not follow the layers ([above](#where-the-rock-has-a-history)). It shows most where
  beds stand steep: short level ledges then cut across slanting bands of colour. Beds of 35 degrees and more lie at the surface
  on 2.0 % of the land (three endless worlds, 20,000 places each), on about 1 % where the ledges of the region show, and on 0.3 %
  in sandstone country, whose ledges are the strongest. Beds of 15 to 35 degrees were not counted.
- Slides are drawn as the ground they leave, not run as events: nothing is dammed or buried by them.

## References

- Barnes, R., Lehman, C. and Mulla, D. (2014). Priority-flood: an optimal depression-filling and watershed-labeling
  algorithm for digital elevation models. *Computers & Geosciences* 62: 117-127.
- Booth, A. M., Roering, J. J. and Perron, J. T. (2009). Automated landslide mapping using spectral analysis and
  high-resolution topographic data: Puget Sound lowlands, Washington, and Portland Hills, Oregon. *Geomorphology* 109:
  132-147.
- Braun, J. and Willett, S. D. (2013). A very efficient O(n), implicit and parallel method to solve the stream power
  equation governing fluvial incision and landscape evolution. *Geomorphology* 180-181: 170-179.
- Cruden, D. M. and Varnes, D. J. (1996). Landslide types and processes. In *Landslides: Investigation and Mitigation*,
  Transportation Research Board Special Report 247: 36-75.
- Burbank, D. W. et al. (1996). Bedrock incision, rock uplift and threshold hillslopes in the northwestern Himalayas. *Nature*
  379: 505-510.
- Culmann, K. (1875). *Die graphische Statik*. Meyer und Zeller, Zürich.
- Freeman, T. G. (1991). Calculating catchment area with divergent flow based on a regular grid. *Computers &
  Geosciences* 17: 413-422.
- Hobley, D. E. J. et al. (2017). Creative computing with Landlab. *Earth Surface Dynamics* 5: 21-46. (The creep and
  stream-power schemes follow its `TaylorNonLinearDiffuser` and `FastscapeEroder`, MIT licence, and were checked against
  them.)
- Howard, A. D. (1997). Badland morphology and evolution: interpretation using a simulation model. *Earth Surface
  Processes and Landforms* 22: 211-227.
- Perron, J. T., Kirchner, J. W. and Dietrich, W. E. (2009). Formation of evenly spaced ridges and valleys. *Nature* 460:
  502-505.
- Roering, J. J., Kirchner, J. W. and Dietrich, W. E. (1999). Evidence for nonlinear, diffusive sediment transport on
  hillslopes and implications for landscape morphology. *Water Resources Research* 35: 853-870.
- Schmidt, K. M. and Montgomery, D. R. (1995). Limits to relief. *Science* 270: 617-620.
- Selby, M. J. (1980). A rock mass strength classification for geomorphic purposes: with tests from Antarctica and New
  Zealand. *Zeitschrift für Geomorphologie* 24: 31-51.
- Zhao, H. (2005). A fast sweeping method for eikonal equations. *Mathematics of Computation* 74: 603-627. (Slopes at the
  angle of rest.)
- Zhou, G., Sun, Z. and Fu, S. (2016). An efficient variant of the Priority-Flood algorithm for filling depressions in
  raster digital elevation models. *Computers & Geosciences* 90: 87-96.
- Lidar: U.S. Geological Survey 3D Elevation Program, 1 m digital elevation models (public domain).
