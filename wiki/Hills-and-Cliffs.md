# Hills and Cliffs

How the ground is shaped between one block and about a kilometre: rounded hilltops, spurs and hollows, valley sides,
cliffs with ledges, buttresses and chutes, badlands, and bare rock knobs where ice went over. The terrain model draws
the land on a 30 m grid; everything finer comes from the models on this page, run on that ground and on the same rock
layers you dig through.

Related pages: [[Terrain and Scales]] · [[Geology]] · [[Scree and Talus]] · [[Glacial Landforms]] · [[Hillslope Soils and Wetness]]

Setting: `worldgen.hill_relief` in `config/terrain-diffusion-mc.properties` (default `true`). It applies to worlds of
relief version 8 or newer at **scale 3 and up** (at scales 1 and 2 a block is 30 or 15 m, too coarse for any of it).
`false` brings back the older slope detail (noise on steep ground and drawn gullies) for chunks generated from then on.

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
- **`U`** holds the land where the terrain model put it: after each step the mean height of every 60 m of ground is
  returned to what it was. Mountains, plains and river valleys keep their place; only the form below that size changes.

It is solved on cells of about 7.5 m (2 blocks at scale 8) for 18,000 years in 6 implicit steps.

| Rock | `Lc` | `Sc` | Looks like |
|---|---|---|---|
| Soft sediment, 200-500 mm of rain | 3.2 m, D = 0.0012 m²/yr | 2.0 | **badlands**: a rill every few tens of metres, knife ridges |
| Soft sediment, wet or very dry | 11 m | 1.2 | low rounded hills |
| Ordinary (folded) rock | 12-13.5 m | 1.4 | soil-covered hills and spurs |
| Volcanic | 13 m | 1.8 | |
| Sandstone | 14 m | 1.7 | |
| Limestone | 15 m, up to 22 m where wet (rain sinks into karst) | 1.8 | broader, smoother |
| Granite and gneiss | 16 m | 2.4 | broad ribs and couloirs |

`Lc` grows by up to 35 % on frozen ground (solifluction smooths it), 25 % in true desert, and 50 % where ice of the last
glaciation lay (it wore the spurs down). In hard rock it falls in **fracture zones**, some 70 and 110 m apart in two
sets, where water cuts up to five times as easily: these open as chutes and couloirs between buttresses. Bare rock does
not creep, so chutes stay narrow; down a sheer wall water falls as a film or a spray and cuts little, so walls stay whole.

The lengths were set from lidar: real ground averaged to 30 m, grown back with this model, and compared with the real
3.75 m ground (see [Measured](#measured-against-real-ground)).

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
at their limit angle, soft ones lie back as slopes and benches. Because it reads the same rock as the blocks, every
cliff is a hard bed you can see, and the bench below it a soft one. No two beds of a kind are alike: most are middling,
some make the great cliffs, and a thin one is more easily lost than a thick one. Thin beds of the other kind (hard ones of
4 to 10 m in the shale, soft ones of 2 to 5 m in the cliffs) make ledges and recesses, a few of them strong; a ledge runs
on for some hundred metres and is then lost, sheer walls keep few, and on gentle ground soil covers them all.

- **Dip.** Beds dip with the geology, so plateaus become mesas with caprock, tilted ones cuestas with a scarp on one side.
- **Granite and gneiss** have no beds: walls of 44 to 97 m, and between them, here and there, ramps and ledges along
  sheeting joints and shear zones.
- **Steep mountainsides** keep their ledges on the ribs; the chutes between are full of what fell.
- **Soil hides beds.** In dry country they begin to show on slopes of 13° and stand out fully from 27°; under forest from
  27° and 45°; where frost keeps the ground bare from 20° and 37°.
- **Bounds.** A bench cannot sink into the valley floor or rise over the summit near by, and the cliffs and benches die out
  where the slope they are cut in ends.

**Joints.** Faces break into blocks about 46 and 17 m wide along two sets of near-vertical joints, along and across the
foliation. Neighbouring blocks stand a few metres forward or back, which makes buttresses, corners and flutes; joints are
close in some stretches of a wall and rare in others.

**Weathering of the face**, block by block: soft beds are cut back and hard ones overhang a little, as before; blocks one
block thick are no longer left standing (see [Fins](#no-more-fins)).

**Talus.** The rockfall model of [[Scree and Talus]] gets the cliffs and benches too, so each cliff has its own scree below
it, and it lies on the bench that caught it.

## Rock knobs where the ice was

On hard rock that lay under ice (but not under its moraines), gently sloping ground is scoured in patches into knobs some
50 to 200 m long and up to about 15 m high: smooth on the side the ice came from, plucked steep on the other (*roches
moutonnées*). The ice direction is that of [[Glacial Landforms]].

## No more fins

Faces used to show thin fins of rock and one-block pillars. They came from the block-by-block weathering of steep faces:
two neighbouring rows of a face were moved by different amounts, and where one came forward and those beside it went back,
a plate one block thick was left. Rock that is a single block thick in either horizontal direction is now removed unless
the ground itself is that thin, and rock is only added where most of the blocks beside it are rock.

FINS_TABLE

## Measured against real ground

REAL_TABLE

## Cost

COST

## Limits

LIMITS

## References

- Barnes, R., Lehman, C. and Mulla, D. (2014). Priority-flood: an optimal depression-filling and watershed-labeling
  algorithm for digital elevation models. *Computers & Geosciences* 62: 117-127.
- Braun, J. and Willett, S. D. (2013). A very efficient O(n), implicit and parallel method to solve the stream power
  equation governing fluvial incision and landscape evolution. *Geomorphology* 180-181: 170-179.
- Culmann, K. (1875). *Die graphische Statik*. Meyer und Zeller, Zürich.
- Freeman, T. G. (1991). Calculating catchment area with divergent flow based on a regular grid. *Computers &
  Geosciences* 17: 413-422.
- Hobley, D. E. J. et al. (2017). Creative computing with Landlab. *Earth Surface Dynamics* 5: 21-46. (The creep and
  stream-power schemes follow its `TaylorNonLinearDiffuser` and `FastscapeEroder`, MIT licence, and were checked against
  them.)
- Perron, J. T., Kirchner, J. W. and Dietrich, W. E. (2009). Formation of evenly spaced ridges and valleys. *Nature* 460:
  502-505.
- Roering, J. J., Kirchner, J. W. and Dietrich, W. E. (1999). Evidence for nonlinear, diffusive sediment transport on
  hillslopes and implications for landscape morphology. *Water Resources Research* 35: 853-870.
- Schmidt, K. M. and Montgomery, D. R. (1995). Limits to relief. *Science* 270: 617-620.
- Selby, M. J. (1980). A rock mass strength classification for geomorphic purposes: with tests from Antarctica and New
  Zealand. *Zeitschrift für Geomorphologie* 24: 31-51.
- Zhou, G., Sun, Z. and Fu, S. (2016). An efficient variant of the Priority-Flood algorithm for filling depressions in
  raster digital elevation models. *Computers & Geosciences* 90: 87-96.
- Lidar: U.S. Geological Survey 3D Elevation Program, 1 m digital elevation models (public domain).
