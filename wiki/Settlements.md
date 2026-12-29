# Settlements

Terrain Diffusion worlds do not generate vanilla villages. The mod places its own settlements instead: hamlets of 3
buildings up to towns of 100, sited by how livable the land is and by what a founder looks for (a river, a harbour),
laid out on the real terrain, and built from procedurally drawn buildings in a regional style. Where settlements are
meant to be is decided from the coarse terrain, climate and rivers the world already has. Where exactly one stands, and how large it can be, is decided from the finished
ground once the land around it is made.

## Where settlements are

- **Livability** decides both where a settlement is and how large it grows: warmth and growing season, fresh water
  nearby (rivers, lakes, springs; the coast counts less), soil quality (the same soil model as
  [Farming and Soil](Farming-and-Soil.md)), altitude and relief. Deserts, ice, high mountains and swamps get few or
  none; fertile river valleys get the most and the largest.
- **No grid.** Candidates are scattered and thinned by livability; the mean distance between settlements in the best
  farmland is `400 x scale^0.85 x worldgen.village_rarity` blocks (about 400 blocks at scale 1, 1,300 at scale 4 and
  2,350 at scale 8). Poorer land is sparser.
- **The fields decide how many live there.** A village feeds the houses whose fields lie within a walk of 300 blocks, at
  4,200 blocks of tilled land a household (pasture and meadows come on top). On poor ground 13 % of that land is tilled, on good ground up to 48 %. So hamlets of 3
  and more are the rule in poor country. In good farmland the smallest places have about 6 buildings, about half have 15
  to 45, and at scale 8 the next place with 15 or more is some 3,000 blocks away from a random spot (median, measured in
  an endless world). The walk, the tilled land a household needs and the shares are assumptions of the mod, chosen for that
  distance.
- **Height** counts through the temperature: 6.5 K colder for every km higher, judged on the lowest quarter of the ground
  a settlement can reach. So the last fields lie a few hundred metres up in cold country and above 3,000 m in the
  tropics. Above 3,800 m farming thins out whatever the warmth, and it ends at 4,700 m; those two heights are an
  assumption of the mod.
- **The best ground near by.** Every settlement looks for its site within half a candidate cell (64 x scale blocks each
  way: 512 blocks at scale 8, 256 at scale 4) of its listed position, on the finished ground with the rivers cut in. It does
  not leave the square of 7.68 km it was listed in, except for a landing place just across the edge. It
  weighs room for its houses, the walk to water, gentle ground, in cold country low ground and the side facing the sun, a
  shore to land boats on, and the distance.
- **The ground decides the size.** Ground up to 8 degrees steep takes any size, up to 12 degrees 50 buildings, up to
  15 degrees 25, up to 20 degrees a hamlet of 10; steeper ground nothing. A settlement needs about 800 blocks of such
  ground a building at 5 buildings and 600 at 20 (streets, yards and gardens included), all of it within a walk from
  the middle. Where there is less, fewer houses stand: a terrace on a mountainside gives five, a valley floor sixty.
  Where there is none in reach (open sea, a mountain face), there is no settlement and the road passes on. Its roads
  still meet there, at an inn, a farm, a chapel or a house, or, where none of these has room, at a trough and a bench. A
  board bears the name of the place.
- **Not among dunes.** Nothing is founded where more than 2 m of sand has blown up, or in the middle of a sand sea: from 15 to 30
  percent of dunes in the land round a place (about 120 blocks each way at scale 8) its worth falls to nothing. The edge of
  the sand and a plain with single dunes are kept. These numbers are the mod's own assumptions. A village given up in the
  sand leaves its crossroads, with a resting place. One that is on record in an older world stays where it is.
- Buildings never stand in water, on cliffs or cut more than 3 blocks into a slope (6 for root cellars, which are dug
  into it).
- **Neighbours** keep apart: each settlement may only move on its own side of the half-way line to the next one.

## Towns and ports

Villages and hamlets fill the good land. Towns are founded for a place. In every square of 7.68 km the mod asks what
would draw people there, and gives each reason a worth:

| Reason | Worth |
|---|---|
| River mouth | 0.45 to 0.95, more by a larger river |
| Confluence | 0.35 to 0.85, more where both rivers are large |
| Harbour on the open coast | 0.25 to 0.70, most in a sheltered bay |
| Bank of a river | 0.12 to 0.50 |
| Foot of the mountains, with a plain on the other side | up to 0.35 |
| Outlet of a lake, head of navigation | by the size of the river |

- Several reasons in one square add up. Steep land lowers the worth, and so does land that feeds nobody.
- **Size.** The better the place, the likelier a town and the larger it is, from 8 to 100 buildings. A large town needs
  the country round it: one of 100 buildings has no larger one within about 60 km, one of 25 within about 30 km. That
  leaves a few large towns, more small ones and many villages.
- **By the water.** On the finished ground a town moves to the feature it was founded for: its middle stands about 35
  blocks from the edge of the river, above the height the river rises to in a flood, and not on a cliff above it. It
  looks at the rivers of its own square only, and prefers not to stand at the edge of that square.
- **Harbours on warm coasts** live from trade, fishing and the farmland behind them together. Unlike the fishing places
  of the cold coasts they have roads and fields. Where grain fails, a coast still has its fishing places.
- **The number of ports is a choice of the mod**, not a figure from the real world: about 7 for every 100 km of coast
  (counted in steps of 3.84 km), 1.5 of them with at least 15 buildings, in a sample of 3.5 million km2 of an endless
  world.

All the worths, sizes and distances here are design values of the mod as well. They follow the reasons towns are usually
founded for, but no figure is taken from a source.

**The list is kept.** The first time a part of the world is needed, the list of its settlements is worked out and saved
in the world's folder, `terrain-diffusion/settlements`, one small file (about 2.5 KB) for every 32,768 x 32,768 blocks at
scale 8. A town therefore stays where it is when you change the graphics card or its driver. The list depends only on
the seed and the world settings, not on what was explored before. A damaged or missing file is worked out again.

**Worked out ahead.** Where the settlements within 3,000 blocks of a player stand is worked out in the background, the
nearest first, whenever no terrain is waiting to be made. When you are faster than that, the ground a settlement is
placed on is the ground of its own square, which the terrain around it needs anyway.
The same goes for its **plan**: as soon as new ground is made within 512 blocks of the outermost fields, the whole
settlement is laid out in the background, so that the ground there does not have to wait for it. The plan reads the
finished terrain of the whole place, and making that takes longer than the planning, so it waits behind everything else
that is asked of the terrain, also behind the distant view. When you get there first, it stands among the rest until it is
through, and the ground waits as long as the plan still needs. The plan is the same either way. Before you get there, no
map and no command tells of it. Only the log has a line for each plan made this way ("Planned ahead of time: ..."), with the
seconds it took and whether anybody waited for it.

**The map of a settlement.** When a settlement is planned, a small map of it (its streets, houses and fields; 1 to 5 KB) is
kept in `terrain-diffusion/settlement_maps` for the explorer. If the settlement is planned anew with more houses, the map
is replaced. A missing map costs nothing but the picture: the explorer then shows the sign of the place.

## Cold coasts and grassland

Where grain does not ripen people live from stock or from the sea. Each settlement has a **livelihood**, and its land
follows it: hay meadows and pasture instead of wheat, a harbour instead of roads.

- **Farming** as above: it needs a warmest month of 10 to 16 degC and more.
- **Herding** (sheep, cattle, reindeer): where hay grows, from about 200 degree-days above 5 degC a year, and with
  enough rain for grass. A few farms stand just above that limit, in warm valleys and on inner shores; from there their
  number grows evenly up to 500 degree-days. Slopes that no plough can use still count. Hamlets at least twice as far
  apart as villages in the best farmland.
- **Fishing** (fish, seals, birds): on cold coasts whose warmest month reaches at least 3 degC at the shore, more of
  them the longer the sea is free of ice.

| Open water (months) | One fishing place every |
|---|---|
| 8 | 12-13 km of coast |
| 5.5 | 25 km |
| 4.6 | 45 km |
| 3.9 | 90 km |
| under 3 | none |

- A fishing place stands a short way behind a **sheltered shore** with gently rising land: bays and sounds before open
  coast. Most have 3 to 13 buildings, one in a hundred more than 25. No roads lead there; they are reached by sea.
- None stand on ice caps, by glacier fronts (the mod's glaciers lie at least 540 m above the lowest summer a fishing
  place accepts) or in polar desert.

The limits and distances here are assumptions of the mod, set so that the coldest coasts carry a few hamlets far apart
and milder ones a chain of them. They are not taken from a checked source. The months of open water count air above
-1.8 degC, the freezing point of sea water; the mod does not read sea ice for this.

## Lights on the coast

Where ships pass, there are lights. They follow from the ports, so a coast without ports has none.

| Light | Where |
|---|---|
| Harbour light | on the head of a mole at the port's quay, or on the shore beside it, open to the sea. The smallest have 8 buildings; about one in ten of those has a light, from 32 buildings on every port |
| Lighthouse on a headland | on a cape or a strait that ships pass on their way between two ports, both within 46 km. Level ground for the keeper's house lies a few blocks behind it, and where the shore allows it a landing in its lee |
| Rock light | on a small islet before such a headland, rarely, and only where the ports are wealthy |
| Beacon fire | instead of a lighthouse where the ports are small and poor |

- **How far apart.** Lighthouses on headlands stand at least 45 km (12,000 blocks at scale 8) apart on a busy coast and
  about 100 km on a quiet one. With the harbour lights that makes one light for about every 45 km of coast in a sample
  of 5,600 km of settled coast of an endless world.
- **Which headland.** Two ports send ships past a point when it makes their way hardly longer. The more and the larger
  such ports are and the wider the sea lies open, the better the point; shoals before it count a little more.
- **The spot** is chosen on the finished ground: seen from far over a wide angle, back from the edge of a cliff, out of
  the surf on a flat shore. Fog and low cloud hide a light that stands too high, so spots above 40 m count less, and a
  tower on a cliff is lower than one on flat sand. Of two good spots the one that sees more open sea wins.
- **The lamp.** The higher it stands above the sea, the farther it is seen, up to what its owners can pay for:
  lighthouses 12 to 22 nautical miles, rock lights 10 to 18, harbour lights 4 to 9, beacon fires 5. Each lighthouse has
  its own rhythm of white flashes. The light of a port is red when it stands to the left of a ship that comes in, green
  when it stands to the right.
- **How they stand in the world.** Every tower is round or many-sided, in the style of the country of its port. A
  lighthouse has the keeper's house and a yard, a footpath down to its landing and one towards the land, which ends at
  the nearest road if there is one within about 100 blocks and otherwise grows over by and by. Fields, trees and plants
  keep off. Where a village, a farm or a road has taken the ground the tower moves by up to 10 blocks; if the house or
  the landing does not fit, it stands without, and where nothing fits there is no light, on the map neither.
- **A harbour light** is part of the plan of its port, rather at one end of the quay than in the middle, in water up to
  13 blocks deep. Its place is chosen when the port is founded and stays when the port grows. A port without such water
  has none.
- The lamp gives full block light day and night. It does not flash in the world yet.

All of these numbers are design values of the mod.

## Monasteries

In the empty land between the settlements stand hermitages, monasteries and abbeys. Land without any settlement has none.

- **How many.** About one to fifteen settlements, at least 11 km apart. In full country they lie closer together, in empty
  country far apart.
- **How far from a town.** Always at least 300 blocks beyond the outermost field of every settlement. Most lie a few
  hours on foot from the next one, a few a day and more.
- **How large.** Six sizes, from one cell with a chapel (one or two buildings) to a great abbey (36). The larger ones are rare
  and need gentler ground; a rich country has more of them. If the ground carries less, the house is smaller.
- **Ruins.** About one in ten was given up long ago, more in poor country.

| Place | How the ground lies |
|---|---|
| Valley head | the closed upper end of a valley, by its stream |
| Spur | a hilltop or ridge end with a wide view |
| Ledge | a level strip between a rock wall and a drop, small houses only |
| Gorge | between two rock walls, in dry country |
| Cape, island | at the end of a land tongue; on a small island only where no road could lead anyway |
| Slope | an even slope, best towards the sun |
| Clearing, open land | level ground in a wood or in open country |

Every spot in reach is rated as each of these. Room for the buildings and the gardens between them counts, and drinking water (a stream, a lake or a
spring; in dry places only rain in cisterns), a few metres above the stream, and no slope above that stones or snow
come down from. Each monastery prefers other places and other work than its neighbours.

**What they live from** follows from the climate and the ground round the buildings: vines (warm summers, sunny slopes),
olives (mild winters, dry summers), dates (hot and dry, with water), grain, orchards, pasture, wood, bees, and fish from
the shore or from ponds by a stream. Each has up to three.

No high wall surrounds them: a hedge, a low dry wall, a fence, or nothing at all, with a simple gate towards the side the
road comes from.

**In the world** a place counts only once the house and its church or chapel have been fitted onto the finished ground
there, block by block. If they do not fit, the next best spot is tried, up to twelve. Roads go round the houses. A road of its own leads to it from the nearest settlement that has roads: a
trodden path to a hermitage, a small house or a ruin, a country road to an abbey. Travellers walk
it too: they rest at the gate and go back. Where the sea lies between, or only fishing places without roads are near, the
monastery stands beside a low shore instead, with a landing for boats and a path from there up to the gate. Fields, trees
and plants keep off, wild trees by 12 blocks from the buildings. Where the finished ground leaves little room the house is
smaller, down to a single cell with a chapel under one roof. Where neither a road nor a boat gets there, there is none.

**At the end of its road** there is always something. The road is there from the start, and where the monastery stands is
worked out only when you come near its end, or within 1,500 blocks. If no spot takes it, there is a hermit's house on the
nearest ground that has room for one, and where not even that fits a place to rest: a spring (in dry countries a well), a
trough and a bench under a tree. The maps show no monastery then. In a world from an earlier version, places that were
already worked out stay as they are.

As long as nobody has come near and none of this is worked out, the explorer shows a pale sign, "a monastery
may stand here", without a name.

All of these numbers are design values of the mod.

## Castles

A castle stands only where a height commands the land round it. Most towns have none.

- **Of a town.** A town of 15 houses and more may run one, the likelier the larger and richer it is and the hillier the
  land. It lies outside the houses, at most 2.6 km from them (700 blocks at the most), and at least 15 km from the next.
- **Of pillagers, and ruins.** A few lie in empty land, more than 6.5 km beyond the outermost field of every settlement
  and 26 km from any other castle, most of them above a road.
- **How large.** Four sizes: a watch tower with a yard, a small, a middle and a large castle. The town decides what it can
  pay for, the ground how much it carries. A castle that a town runs keeps the room to grow.

| Place | How the ground lies |
|---|---|
| Spur | the end of a hill, steep on most sides, joined to it by a neck |
| Hilltop | falls away on all sides |
| Ridge | a long back, to be come to from two ends |
| Crag | steep rock |
| Water | low ground with a river, a lake or the sea on most sides, where a large town has no height near |

Every spot in reach is rated by how far it stands above the mean ground 150 blocks round it, on how many sides the ground
falls away or water lies, whether higher ground looks down on it, and what one sees from it: the roads, their crossings
over rivers, the passes, the meeting of two rivers, the harbour and the town. What lies in sight within 3 km counts, near
things more than far ones. The walls then need ground that is gentle enough and does not fall by more than they can
follow, and no road runs through them. Where nothing is good enough there is no castle.

Water comes from a stream beside the wall, else from a well, in dry country and on bare rock from a cistern. The gate is
on the side where the ground is most level. A road leads there from the town, no steeper than 1 in 6 so that wagons get
up, with bends where the hill is steeper; to a watch tower it is a path.

### What stands there

| Size | What it has |
|---|---|
| Watch tower | a tower of three to five floors, a yard behind a low stone wall or a palisade, a well, a store |
| Small | the same tower, now in a ward with a curtain wall, a gate, a wall tower or more, a hall, a stable, a kitchen |
| Middle | a gate with a room over it or between two round towers, more wall towers, a chapel, quarters for the men, a smithy, an armoury, a guardroom; here and there a new and wider wall in place of the first |
| Large | a second ward before the first with a gate of its own, a lodging for the lord, often a small court beyond the ditch |

- **It grows.** The whole castle is laid out once for the largest size the ground can carry. A smaller one is the first part
  of that plan, and the next size only adds walls, towers and houses or puts a new wall in place of an old one. The first
  tower stays from the first day to the last, and later work often shows in another stone.
- **The walls follow the ground.** Every ward is an outline of straight sides that takes in the level ground of its place,
  so no two are the same. The walls are three blocks thick with a sloping foot. The wall walk goes up and down in steps with
  the hill, and the battlements with it. Where one can come on level ground a ditch lies before the wall, filled with
  water in river country.
- **Where a crest gets too narrow** for a yard of 8 blocks between the walls, a wall across it ends the castle. No yard has
  a corner sharper than 50 degrees, so none runs out into a point. (In worlds made with preview 39 and later. Older worlds
  keep the walls they have, a few of them pointed: `feature_versions` key `castles`.)
- **The way up** climbs 1 in 6 or less, in bends if need be, so that wagons get up. Where the hill allows no such way the castle
  stays a watch tower with a stepped path, and where not even that finds a way there is none.
- **By country.** Rubble with bands of brick, round, square and eight-sided towers, some with a crown on corbels, in the hills
  and on the coast; square tower houses in the highlands; roofed towers and roofed wall walks in the north; mud brick with
  leaning walls in dry country. The stone is that of the ground below, with moss where it stays damp, and patches where
  it was mended. A town's wealth decides on roofs, crowns, dressed stone and glass.
- **Inside** every floor, tower top and wall walk is reached on foot, and all of it is lit, so that nothing spawns there.
  There are fires with chimneys, stores, beds, a well, a latrine on the wall, wood and hay in the yard, a kitchen garden.
- **Before the walls** the trees are cut, with scree and nettles at the foot of the wall, a trodden path round it, and a barn or a
  stable beside the way.

**Who is there.** Villagers live and work in the castle of a town, iron golems guard it, and its banners hang at the gate.
Pillagers hold castles that are half fallen down: a breach one can walk through, with its stones below it and a palisade with a
wicket across the gap, a tower open on one side, burnt rafters, bushes and moss on the broken walls. They live there: dark banners,
tents and a lean-to in the yard, more tents before the gate, fires whose smoke is seen from afar, and ladders where the
breach has cut the wall off from its stairs. Often only a footpath with steps leads up. A ruin belongs to nobody, and grass, bushes
and vines grow on its walls. No castle has more than these:

| Size | Villagers | Iron golems | Animals | Pillagers, their captain among them |
|---|---|---|---|---|
| Watch tower | 2 | 1 | 2 | 4 |
| Small | 6 | 1 | 5 | 7 |
| Middle | 12 | 2 | 9 | 11 |
| Large | 18 | 3 | 13 | 16 |

Shapes, sizes and numbers are a choice of the mod.

## Layout

No settlement follows a grid unless it was founded as one, and none is a circle. A place grows house by house from its
heart (the square, the bridge or the landing) along the streets it already has, and every new house can draw a new lane.

| Form | Where |
|---|---|
| Hamlet | under 8 buildings: a few houses along a road, some reached over open ground instead of a street |
| Street village | two rows along one road |
| Green village | round a grazed green |
| Square village or town | lanes round a market square |
| Hill village | on ground steeper than about 9 degrees: streets along the contour lines, steps between them |
| Bridge town | at a river crossing, 20 to 40 % of the houses on the far bank; from 24 buildings, where two rivers meet, on three banks if the ground allows |
| Port | along a harbour street |
| Planned town | a few on level ground, from 18 buildings: straight streets and a square laid out at once |

- **How it grows.** Each house looks for company, a street, water, gentle ground and the church, joins the streets by the
  easiest path over the ground, and takes a parcel from the street backwards. Now and then a lane is carried on to the next
  street so that blocks close. What is near is measured on foot: a block along a main street counts for half, climbing for
  eight times its height, water is crossed by the bridge only. So places draw out along their roads and stay off steep sides.
- **It makes room.** In a grown place gardens are built over from the back lanes, wide fronts are divided, barns and
  kilns move out of the middle, and poor old houses give way to better ones. Church, hall, bridge, square, wells and roads
  stay. Every step has a number, and a place of 50 buildings is the exact beginning of the same place with 100.
- **Fronts** close up towards the middle. Close-built villages stand on warm and temperate coasts, inland and in the desert;
  elsewhere houses stand open with gardens between them. From about 60 buildings on every town has a closed heart, small at
  60 and full size at 100, in the manner of the region (gable to gable in the north, shop houses in the tropics, stone
  rows in the highland, courtyard walls that join into one front in steppe and savanna). On hillsides and in the desert it
  begins at 30.
- **Behind the fronts** of a closed heart the ground is divided among the houses there: small yards with stone close to the
  house, kitchen beds, a tree. Walls with roofed gates close the gaps along the street. Ground a later house will need
  stays with the plot until that house is built.
- **Streets** are 3 to 7 blocks wide by the road that comes in, lanes 2 to 4, back lanes 2 to 3. They bend with the ground. Poor
  ones are trodden earth and gravel, those of wealthy places are paved in patterns with a gutter, flagstones along the
  walls and, in rich towns, raised footways. Stone wears smooth where people walk and gathers moss where they do not. Steep
  lanes climb by steps half a block high.
- **On a slope** a street may stand behind a retaining wall of its own, with houses on its upper side; the ground cut away
  behind is about what is filled in before it. It is built together with the first house that stands there.
- **Entrances.** A name board at hamlets, a pair of gateposts from 7 buildings, a gate over the road from 13 where the ground
  is level, and a gatehouse on the busiest road of some rich towns that were founded for 50 and more.
- **Bridges** where a street crosses water, [footbridges](#roads-and-travellers) over small streams, and **quays** along
  the river bank or the coast, which serve as streets (see [Quays](#quays)). They are of the stone of the place; where that
  is soft and light, like sandstone, edges, arch rings and the foot in the water are of a harder grey one.
- Every building faces a street, a square, a quay or its yard, and its door can be reached from there without a jump.

### The models behind it

The way a place grows follows published models of old towns and villages. What was changed, and why:

| From | Taken | Changed |
|---|---|---|
| Emilien, Bernhardt, Peytavie, Cani and Galin 2012, *Procedural generation of villages on arbitrary terrains* | a house is seeded where company, access, slope, water and a commanding place please it, joins the streets by the cheapest path, then takes its parcel | houses have fixed sizes on the block grid, so the seed is accepted together with its house; seeds are drawn along the streets more often than on open ground |
| Courtat, Gloaguen and Douady 2011, *Mathematics and morphogenesis of the city* | the best of several draws is taken, and how many are compared stands for how orderly a place is; a second number for how often lanes close to blocks | one pair of numbers for each place, drawn when it is founded |
| Barthelemy and Flammini 2008, *Modeling urban street patterns* | two houses near each other share one lane that forks between them | only in places of more than 30 houses, and the path follows the ground instead of a straight line |
| Conzen 1960, *Alnwick, Northumberland* | long narrow plots, filled from the back lanes and later divided | from memory, the book was not at hand |
| Hillier and Hanson 1984, *The social logic of space* | in hamlets, houses that join their open ground instead of standing on a street | after the idea, from memory |
| von Thünen 1826; Chisholm 1962; Vita-Finzi and Higgs 1970 | each field gets the use that pays best after the way to it, and the way is measured in walking time | from memory; the figures are choices of the mod |

Widths, distances, the numbers of houses and how often something comes are choices of the mod where no source is named.

### Walls, hedges and fences

- Between two parcels stands one boundary, joined to the house corners, with a gate towards the street. Which kind it is
  follows the region and the wealth: courtyard walls inland and in the desert, dry walls in the hills, hedges and palings
  in wet country and the tropics, palings in the north and on the steppe. Clay lowlands have no field stone, so there it is
  brick for those who can pay and hedges for the rest.
- Height by use: about one block before a front garden, one and a half round orchards, vegetables and animals, two to
  three round a courtyard. They step down with the slope, and stone ones carry moss, ivy and cracks where it is damp.

### Fields

- The land belongs to no circle either. From the houses a front of walking cost spreads over the country, and every field
  gets the use that pays best there, by its slope, wetness and climate less the way to it, until the people have enough. So
  farmland draws out along valleys and roads, stops at rivers, steep sides and woods, and has outliers.
- The country is cut into fields along contour lines, streams and roads, never quite straight: crofts beside the houses,
  fields of a few acres farther out, large ones beyond. Hedges with trees in mild and wet country, dry walls in the hills,
  bundles of long strips in old lowland villages, rail fences in forest clearings, ditches in dry country, hardly
  anything on the steppe. Ploughed hillsides of some regions are terraced.
- Lanes lead to fields that nothing else reaches, and lone **farmsteads** stand beside them: a house at the back of a yard,
  a barn, a kitchen garden, a tree and a trough. A stream crossing a field cuts it.
- **Pastures** with animals in them are shut all round, by a fence, a wall or a hedge that is high enough on a slope too. One
  gate leads in from the lane, where the lane first touches the pasture. Before the first animal is let in, the mod walks
  round each pasture as an animal would and closes every way out it still finds. A pasture that can't be closed stays empty.

### Squares

| Kind | Where |
|---|---|
| Fork | A triangle where two roads part |
| Lens | The street widens for the market and closes again |
| Funnel | Narrow at one end, wide at the other |
| Long market | A market street with a middle row of stalls, trees and fountains; in close-built towns the stalls may have become houses |
| Old square | Irregular, with corners closed by houses |
| Linked | Two squares that open into each other |
| Hall square | Straight-sided, in planned towns and rich ones |
| Green | Grass round a tree, a well or a pond |
| Terrace | On a slope, in two levels with a wall and stairs between them |
| Church square | From 28 houses, on a main street some way from the market |
| Quay square | Open to the water, in ports from 22 houses and river towns from 26 |
| Court | A small place for the neighbours in the lanes, now and then where a poor house was pulled down |
| Passage court | Behind the houses, reached only through a passage in one of them |
| Beast market | At the edge, on the busiest road |

- **Size.** The main square is measured by the houses that live from it: about 85 m² at 6 houses, 270
  at 16, 520 at 30, 760 at 45, 1,250 at 70 and 1,800 at 100, a quarter more or less, and never more than 70 + 14 for
  every house up to 60 and 26 for every one after that. Greens may be 40 % larger. On a hillside it is about 60 % of that. The short side is 30 blocks at most.
- **Outline.** Sides bend, corners are cut where a lane comes in, and houses line all sides but the open
  ones. Carts three blocks wide can cross from every main street to every other.
- **More with time.** A place begins with its main square; towns also with a church square and a quay square. The others
  come in as it grows, one at a time; a town of 100 houses may have nine. In rich towns halls and shops open to the main
  square with an arcade.
- **Development** goes in six steps, by wealth, number of houses, paving of the place and rank of the square: trodden earth
  or grass; gravel; field stones round a well; cobbles with a gutter and an edge of flagstones; laid patterns (bands,
  lattice, diagonal, fans, frames, checker, herringbone, rays, rings, carpet) in two kinds of stone; and the same with
  fountains, columns and statues. How well a square is kept is a second value: where it is low there is moss, gravel in
  the gaps and grass where nobody walks.
- **In the middle** stands what the climate and the wealth allow: open, roofed or great wells, sweep wells on the plains,
  covered cisterns in dry country, troughs, basins, fountain houses, a bell, a sundial, columns, obelisks, statues, a
  shelter, a flower bed, an old tree with a seat round it, or the pond of a green.
- **Use.** Stalls, potters' ware, timber, hay, cloth, tables of a tavern, a stage, washing lines, carts, pens for beasts, a
  game board. A quay square has a customs booth.

### Greenery

- No flower pots or tubs stand about on streets, squares or quays. A pair of small trees in tubs stands only beside the
  door of an inn, a hall or a rich house.
- Where three blocks of a street stay free, a bed is let into the ground along the wall, one to three blocks long, with
  bushes of the climate. Narrow and poor streets have none.
- How many trees a street has goes by the wealth of the place, by what its people care for and by the street: an avenue
  with trees on both sides in the middle of a rich town, thinning out towards its edge, a row on one side, a single tree
  here and there, or none in the paving; then more of them grow on the grass and before the houses. They stand 7 to 12
  blocks apart, further where a door, a lamp or a crossing is.
- Street trees stand in the outer third of the paving: two blocks stay free between the trunk and the houses, or the
  tree stands at the very edge where no house is, and beside its bed three blocks stay free for a cart. A street too narrow
  for that has none. Where wagons pass, every trunk keeps 2.4 blocks from the middle of the way and four blocks from the
  next one across it; elsewhere three stay free between two. None stands before a door or the middle of a shop. The first
  bough of a street tree hangs five blocks above the paving.
- Where a street runs on for more than about fifteen blocks with nothing green in sight, something flat grows at the foot of a
  wall or a fence or in the rim of an open yard: a strip of grass with a flower in it, a low bush where three blocks stay
  free beside it, a climber on wall without windows. None grows before a door, and one can walk over all but the bushes.
- Every tree in the paving has a bed one can see, three blocks wide: trodden earth in plain places, then turf (with moss in
  the wet hills, with needles in the cold) with stones across its corners, turf in a kerb of another stone, and in the richest
  streets a grate over the roots. The grate lies only where there is paving on all sides; at the green edge of a way the grass
  runs in round the trunk. A tree stands only where at least three sides of its trunk are open earth.
- Where a main street has no trees of its own for about 15 blocks, one grows beside it: on the grass, in an open front yard,
  on a leftover corner, best of all on the outer side of a bend. Other streets of the town have one about every 28 blocks.
  Narrow closed rows of houses leave no place for that.
- Trees on squares stand in the ground: one, a pair, a row, a group or one to each corner, by the shape of the square.
- Signposts, boards, lamps, benches and wells keep two free blocks from every trunk, market stalls three.

### Quays

A quay is a trodden bank held by posts, gravel behind boulders, timber or dressed stone, by the wealth of the place. It is
divided into stretches with a use of their own: landing place with goods, a crane and scales; boats; nets and drying racks;
washing steps; benches; a row of trees; tavern tables; a place for anglers. Between them the edge has bollards, a kerb,
a wall, chains or a railing. Nets, tubs, barrels, boards, firewood and, by the sea, weed for the fields lie in the gaps, more
of them on a poor quay than on a rich one. A poor sea quay always has a stretch where fish dries, and boats are drawn up
where the bank beside it is flat. Stairs end on a landing level with the water, ladders go down into it, and rich quays have a customs booth.
Trees stand right behind the parapet, but none where a boat lands or before the stairs.
Where a slanting bank leaves no room for what a stretch is for, single bushes or goods break the long empty row.

### Along the streets

- Door steps, cellar flaps, benches, stacks of firewood, handcarts, wares before a shop, climbing plants, wall fountains,
  corner stones, small shrines, gratings in the gutter, lanterns on a chain from wall to wall, arches between two houses and shades of laths in
  dry country. Things stand in the row before the wall, never in the walking line, and at least two blocks of every
  street stay free.
- How much there is goes by the rank of the street, the wealth of the place and its size, in six steps as with the squares.
- Lanes narrower than about five blocks have their lanterns on the house walls or on the fences and low walls of the yards; no post
  stands on their paving. Where loaded wagons pass, lamp posts stand
  beside the paving as long as the ground there is free. A post that fills a dark gap keeps six blocks from the next lamp.
  Lamps reach twelve blocks round every house; quays, squares and the main streets of the core have them everywhere. Back
  lanes of poor places stay dark.
- A terrace street on a slope is furnished as a street, not as a quay: benches that look out over the slope, firewood and
  barrels at the foot of the houses, climbers and low bushes at the wall. The row at the parapet and the way stay free, and
  no trees, bollards or cranes stand there.
  Where a street, a lane or a path comes up over the edge the parapet leaves its whole width open.
- Leftover corners beside a street may have a well for the quarter, a tree with a bench, an arbour or a group of bushes.

All sizes, shares and steps in these four sections are choices of the mod.

## What a settlement contains

Houses fill most plots. Special buildings come at a number of buildings and again as the place grows:

| Building | From | Again every | Where |
|---|---|---|---|
| Chapel, or a church from 14 | 1 to 6 | a second one from 52 | the larger the place was founded, the earlier |
| Barn, stable, granary, hay barn, coop, cart shed, root cellar or dovecote, one after the other | 2 | 8 (16 in ports) | |
| Village hall | 2 in places founded for 20 and more, else 16 | | |
| Town hall | 2 in places founded for 40 and more, else 44 | | on the square |
| Tavern | 3 to 6 | 18 | |
| Smithy | 7 | 40 | |
| Shop house | 9 | 4 in a closed heart, else 8 | on main street and square |
| Windmill | 9 | 45 | six places in ten that grow corn |
| Bakehouse | 10 | 32 | |
| Smokehouse | 11 | 30 | cold country |
| Kiln or woodcutter's yard | 14 | 36 | |
| Watermill, wash house, tannery | 1 to 18 | 40 to 60 | at rivers |
| Boat shed, net shed, fish racks, warehouse | 2 to 18 | 14 to 30 | in ports |
| Hotel | 42 | 60 | |
| Tenements, houses with a passage under them | 30 to 36 | 15 to 26 | closed hearts of towns founded for 50 and more |

**A little apart from the houses** stand

- the **burial ground**, one at every place of 14 buildings and more: at the edge, on a lane, dry, above the reach of floods and
  at least 24 blocks from any well;
- a **chapel on a hill** at about a third of the places that have a hill 4 to 10 blocks high within 60 blocks of the outer
  houses, with a path up to it;
- what is left of an **older church** out in the fields, at about one in six places from 20 buildings on, rarely in the desert and
  the savanna, and never where a hill chapel, a monastery or a castle ruin stands near;
- a small **chapel on the quay** of some harbour towns.

**Trades.** A place takes up to six, at 5, 11, 19, 28, 36 and 46 buildings, and only what its ground feeds: a mine where the
rock below really holds ore (with a smelter beside it), a quarry on a slope of hard rock, a brickworks or a pottery in
soft ground by a river, a sawmill where a stream runs out of a wood, charcoal burners in the woods, peat cutting in cold
bogs, salt pans on a dry warm shore, racks of fish on a cold one. What smells or burns stands at the edge. The wind is
not considered.

**Guards.** Places that hold a bridge, a port or a hill are guarded more often than others. A watchtower stands from 13 buildings on, an army camp
now and then from 15, a guardroom at the gate, the bridge or the quay from 26 (elsewhere 48), barracks and an armoury from 26
or 48.

### Trees

Squares, streets, gardens, hedges, orchards and roads have trees. In worlds with [[Living Trees]] they are living trees of
the kinds people plant in that climate, with room round them ([Trees that people keep](Living-Trees#trees-that-people-keep));
in other worlds they are made of blocks.

## How the buildings are drawn

Each building is a procedural design drawn from its plot's seed, so no two are alike, but the same plot always draws
the same building (designs are drawn chunk by chunk and agree across chunk borders).

- **Regional style** from the climate and the trees that grow there:
  - *Temperate*: oak, dark oak or birch frames; plank, white daub (calcite) or stripped-log infill; cobblestone or
    stone-brick ground floors; oak, spruce, dark-oak or slate (deepslate) roofs.
  - *Cold*: spruce frames and boards, dark roofs, steeper pitch, heavier chimneys.
  - *Hot and dry*: mud brick, packed mud, sandstone or terracotta walls with acacia beams; flat roofs with parapets and
    projecting vigas (45 %), otherwise shallow tile roofs.
  - *Steppe*: low houses, packed mud and granite, shallow roofs.
  - *Wet tropics*: jungle, mangrove and bamboo, steep roofs with wide eaves.
- **Frames**: log corner and bay posts standing proud of the wall plane, beams at each floor, corbels under jetties.
- **Roofs**: gabled, hipped or (barns) gambrel with a 1-block overhang. Steep roofs are rows of stairs rising one block
  per row (hip corners take the stair corner shapes) with a slab ridge cap; shallow roofs (dry and steppe country) are
  slabs rising half a block per row; gambrels have stairs up to the knee and slabs above. No full blocks in the roof
  slopes. A few percent of the slabs in an alternate shade for weathering; gable ends filled with infill and king posts.
- **Stairs** inside two-storey houses rise half a block per step, the last step level with the upper floor, with
  headroom kept and the way onto the bottom step kept free of furniture.
- **Ground floors** of two-storey houses in stone; plinths on sloping plots; mossy and cracked stone here and there.
- **Details**: shutters (open trapdoors), window boxes on the sills, door lanterns on brackets, benches, firewood
  stacks, barrels, composters, laundry lines, lantern posts, chimneys with smoking campfires.
- **Interiors**: beds, tables and chairs, stoves, rugs, chests, bookshelves, hanging lanterns. Every enclosed floor is
  lit (no hostile spawns indoors).

### Types

Every type has several plans and sizes. The plan depends on the region, the size of the plot and the seed, never on wealth
or repair: those change materials, wear and ornament only. The mixture of plans per region is a choice of the mod, after
common kinds of rural building.

| Type | Design |
|---|---|
| Cottage, hut, croft | One room under a gable, hip or turf roof; with a porch, a lean-to, an open passage between two rooms, on legs over a store, dug into the slope, with a rounded end; round huts, domes, vaults, stepped mud houses and a room on the roof in dry country. A croft puts the byre in line with the house |
| House, farmhouse | Low ones as a long range, in L, T, U or court form, two ranges side by side or in line, groups of round huts; others with an upper floor, jetty, gallery or bay. In dry country walls of clay with painted bands, limewash, wind towers, domes and shades on the roof. The farmhouse adds a byre and a composter (farmer) |
| Row house, shop house | Closed fronts with gable or eaves to the street, jetties, arcades, up to four floors; a shop shows its trade in the window and by its sign. In dry country the house may lie behind a wall, with a gate under a small roof, under a gable or between two high pillars |
| Tall house | Two to four storeys, stone or arcaded ground floor, stair, often a jetty; beside a yard with a gate or behind a forecourt; low and spreading in savanna and steppe |
| Tower house | High and narrow, square or round, one or two towers, with a low house at its foot, battlements, a hoarding or a pitched roof; living rooms one above the other |
| Tavern | Two storeys with a taproom below and rooms above, a long hall with its gable to the street, a hall behind a covered walk, beside a yard with a gate, behind a forecourt with tables, or with its door at a street corner |
| Inn | Ranges round a closed or open yard with a gateway, rooms along an upper gallery with an outside stair, stables, a well |
| Village hall | Hall with a tower, a nave, a loft over an open ground floor, a yard, or one round room; bell, long table, lectern (librarian) and cartographer's table |
| Market hall | Open hall on posts or piers, with aisles, crossing ridges, a lantern on the roof, a round one, or a spine of stalls under a long roof |
| Toll house | In the forms of the cottages, with a barred window where carters pay |
| Warehouse | Two or three floors with loading doors under a hoist, or gables side by side; carts drive in below |
| Chapel | Nave and narrower chancel, tall windows, bell-cote with a bell on the west gable, pews, altar (cleric's brewing stand) |
| Parish church | West tower with string courses, belfry with louvres and bell, spire or battlements; buttressed nave with tall windows, lower chancel, pews, aisle carpet, lectern. Stone, or timber in cold wooded country, adobe-coloured in the dry south. Larger villages: walled churchyard with lych-gate, path, graves and a yew |
| Smithy, bakehouse, tannery, pottery, woodcutter | Workshop and dwelling side by side, in line, under one roof with a lean-to, round a court, behind a porch or one above the other; each with its fire, vats, wheel or log store and its work block |
| Smokehouse, wash house, kiln, boat shed | Small working buildings in several forms: tower, shed or dug into the bank; open or closed wash houses over a basin; charcoal clamps, bottle kilns, lime kilns and pits; boat sheds open to the water |
| Granary, root cellar, dovecote, coop, shed | Granaries on staddle stones, posts or walls, round or square; cellars under an earth mound, in the slope or as a vaulted house; dovecotes as towers, on a post or on a roof; hen houses with a run |
| Barn, hay barn, stable, cart shed | Cart doors in the gable or in the long side, aisled, on two levels against a slope, steep-roofed, round a yard, round, with a lean-to; hay under movable roofs, on racks or in ricks; stalls in one row, on both sides of an aisle or open to a yard |
| Watermill | On the bank, a cut leads the river under the wheel: behind the house, beside it, under a flume on posts or arches, two wheels in a row, a drop tower at the end of an aqueduct, or a lying wheel below a small house on legs. The house takes the forms of cottages and houses |
| Sawmill | Open shed with a saw frame and a log on its carriage, the wheel behind it or at its side, some under a flume; logs come in on one end, boards leave on the other |
| Windmill | Round tower, tower with a stage, eight-sided smock mill, post mill with its steps, small white tower with four arms of cloth and thin spars between them, tower beside the miller's house, and in dry country upright sails between walls on a flat roof. Sails of four lengths, upright or stopped slantwise, spread, half furled or bare |
| Quarry | An uneven pit with benches, steps cut dead straight for squared blocks, a trench beside its heap of waste, a small pit beside an old one full of water, or a shallow bowl of loose stone; a ramp down one side, a crane or a sledge, the mason's place |
| Mine, smelter, brickworks, charcoal burners, peat cutting, salt pans, fish racks, net shed | Each in a few layouts: adits and shafts with a winding frame, halls with one or two furnaces, drying sheds round a kiln, round stacks, long clamps or a stone oven in the wood, cut banks, narrow cuts or a flooded pit of peat, pans with a boiling house, racks and nets by the water |
| Watchtower | Square with a gallery under a roof or with battlements, round, of timber on four legs with a room at its foot, or low and wide; the watch has a bed and, where winters are cold, a fire |
| Gatehouse | A room over the passage, two towers, a high one of several floors, of timber, or an arch with a bell; the arch low or tall, the passage flat or vaulted; before the wall buttresses, a cornice, a small roof or a bay over the arch; roofs along the street or with a gable to it, or battlements, some on brackets |
| Barracks, army camp | Quarters round or beside a drill yard with a gate, or a single range, with a ceiling and a second fireplace in large ones where winters are cold; camps of round, ridged or flat tents inside a palisade, a bank or a dry wall |
| Armoury, guardroom | Small ranges that stand alone or lean on a wall; racks, chests and a grindstone (weaponsmith), or a table by the fire |
| Market stall | Cloth over a counter, a ridge of cloth, boards on posts, a parasol, a tent, a booth with shelves, a hooded wagon, open tables, a hand cart or a mat on the ground; one kind of goods at each |
| Well | Open shaft with a kerb, a wheel or a sweep over it, a roof on posts, or a closed well house |

### Villagers and animals

Villagers come with the buildings, never more than there are beds they can walk to: 87 people for 97 beds and 107 for 115 in
two villages that were counted. Job blocks match the building (see the table), so villagers can claim them as
workplaces. Animals (cows, sheep, horses, donkeys, chickens) come in barns, byres, stables, coops and shut pastures, 41 at the
most in the places counted, and do not despawn.

A stray cat's coat is chosen by the country and the buildings where the cat stands. The game alone asks for them at 0, 0,
before the cat is in its place, and far from there the server had to wait for that land.

## Roads and travellers

**Which settlements are linked.** Two settlements are joined when no third one is closer to both of them than they are to
each other. Large villages (20 buildings and more) are also joined to each other by main roads by the same rule. About a third of the
links between two small hamlets are left out, so some remote hamlets stay unlinked. Links whose line would cross open
sea are dropped. The network is worked out from the settlement list alone (no terrain), so any chunk knows which roads
pass through it.

**Classes.** How a road is built follows from its traffic: between any two places as many people travel as the product of
their sizes over the square of the way between them.

| Class | Width | Steepest | Built as |
|---|---|---|---|
| Footpath | 2 | steps | trodden earth, grass on steep ground cut into steps of half a block |
| Country road | 3 | 1 in 2.4 | earth with wheel ruts and a grass strip, gravel where it was mended |
| Main road | 5 to 6 | 1 in 6 | gravel, cobbles near a place; ditches except in dry country |
| Highway | 7 to 8 | 1 in 6 | cobbles, courses of stone near a town, patched with gravel far out; cuttings and banks instead of steps |

A road is wider and better paved near a town and changes over some 30 to 50 blocks.

**Routing.** The rough line of a road meanders gently between the two settlements. Inside each terrain tile the real road
is the cheapest path over the finished ground between the points where that line crosses the tile's edges: slope,
bends and water cost, so roads keep to valley floors, follow contours, and cross rivers where they are narrow. The path is
smoothed to a curve and graded, so that what is cut away is about what is filled in. Main roads and highways are kept
gentle enough for wagons where the ground allows it: 1 in 6, bends of 8 blocks and more, 4 blocks of headroom. Banks slope one in one;
where one would be higher than two blocks a dry retaining wall holds it, and a drop a walker could fall down gets a
parapet. In very steep country a road may still end or climb by a full step.

**Bridges** are chosen by span, height, class of road and country: a single stone arch up to about 26 blocks (its rise near
half the span where the banks allow it), a row of an odd number of arches over wide rivers with pointed piers, timber
trestles in the north, the tropics and poor country, now and then a roofed one, planks over brooks, rope bridges over gorges
for footpaths, and fords where the water is knee deep. Abutments
stand in the bank and rivers run on between the piers. Where a raised road stands in the water between two bridges its sides are
stone. A road that comes to water too wide for a bridge ends on the shore, most often at a landing stage with a boat. Some large ones have a toll house. Masonry proportions follow old
stone bridges round the Black Sea.

**Footbridges.** People on foot cross small streams (1 to 10 blocks wide) on footbridges. There are eleven kinds: one log or
two, planks on beams with or without a rail, a railed bridge, a humped one a boat passes under, a low walk on stakes for
wet ground, stone slabs on piers, a small stone arch, stepping stones, a roofed one, and a rope bridge between high banks.
Which one is built depends on the building tradition of the region, on how rich the place is, on the width of the stream and
on the height of its banks; the bridges of one village resemble each other. Bare logs lie at poor places and on field lanes,
not in a village that can pay a carpenter or a mason. Every one is walked without a jump (steps are half a block high) and only
its posts or piers stand in the water, so the stream runs on.

- **In villages** a footbridge joins two streets that have houses near them, with a trodden or gravel path to both its ends,
  where it saves at least 40 blocks of the way round on foot; less is enough by a watermill, a wash-house, a church, a chapel
  or a tavern, and where a lane ends at the water. They stand at least 22 blocks apart along a stream (10 where one is the only
  way to a house), and there are at most 2 and one more for every 4 houses. Yards give up a strip for a path only where there
  is no other way; gardens never do.
- **Field lanes** have one where they cross a small stream, for people on foot; carts drive through the water beside it. A lane
  that crosses the same brook again within 48 blocks fords it there.
- **Footpaths between hamlets** cross small streams on a footbridge instead of a bridge for carts. A poor hamlet has a ford with
  stepping stones in its street. Wide roads keep their own bridges.

The kinds, distances and numbers are choices of the mod, not measured from real villages.

**Along the roads**, at distances that belong to each road:

- an inn about every 1,250 blocks, with a stable, a trough and a level paved court between its door and the road; more often than not something every 210 blocks: a farm with a
  barn, a trodden yard and fields, a house, a cottage, a wayside chapel, a smithy or a croft; crofts, huts and cottages along footpaths;
- in stretches of 84 blocks dry walls, whole or broken, hedges, fences or rows of trees by the region, more of them on the
  first way out of a place. None along a bridge and its ramps, and a gap wherever somebody who has slipped off the road
  would be shut in or have more than 24 blocks to go back to it or out into the open;
- milestones every 250 blocks from the first of the two places, shrines, benches under a tree, troughs, springs, a broken
  cart, boulders, cattle on the verge;
- a signpost with names and distances where roads part. One metre is one block there. On the last stretch before a place the
  distance is measured along the road, rounded to 50 m below one kilometre and to 100 m above. Farther out a place is only
  known to within some hundred blocks, so the sign says "about 3 km", rounded by how far the place may stand from where it is
  listed (500 m or 1 km at the usual scale). A town may stand kilometres from where it is listed; on a short road to one the
  far half says "under 5 km". Milestones do the same.

**Names.** A place has one name from the start and keeps it, also when it grows: on its own board, on the signposts of
its neighbours, on the maps and in the commands. A monastery has a board beside the way near its gate.

**Travellers.** Near players (40-96 blocks away, on a road already generated) a few travellers set out: villagers on
foot, some riding a saddled horse, and the odd wandering trader, at most 3 within 160 blocks of a player and 24 in all.
They follow the routed road towards one of its two settlements. A villager who arrives stays as a resident while the
place has more beds than villagers (a rider gets off; the horse stays if the village has few horses); otherwise he rests
at the inn or on the square and goes on along another road. Some of those who set out are villagers who came as
travellers before, never one with a name or one you have traded with. Traders go about their trade. One that makes no
progress is pushed ahead along the road; a stuck rider gets off and walks. Travellers more than 160 blocks from every
player are removed, those who only pass through as soon as nobody sees them, and travellers saved with a world when they
load (their trip is not saved), so they never pile up.

## Configuration and commands

| Key | Default | Meaning |
|---|---|---|
| `worldgen.villages` | `true` | Generate settlements at all |
| `worldgen.village_rarity` | `1.0` | Distance factor between settlements (2 = a quarter as many, 0.5 = four times as many); 0.05-20 |
| `worldgen.village_roads` | `true` | Roads between settlements |
| `worldgen.castles` | `false` | Castles of towns, of pillagers and in ruins |
| `worldgen.pillager_castles` | `true` | Those held by pillagers; `false` leaves them out |
| `worldgen.travellers` | `true` | Travellers on the roads near players |

`/td-village` reports the nearest settlement: where it is, how many buildings, what it lives from and why it was founded,
how suitable the site is, its footprint and whether it has been generated yet. It only searches the settlement list and
never generates terrain. In new country the answer can take a moment; the game goes on meanwhile, and the search stops
after a few unknown parts of the world.
`/td-village roads` lists the roads of the nearest settlement (class, other end, length); `/td-village travellers`
counts the travellers on the roads and what became of them.

**Discovering settlements.** You discover a settlement when you come to its fields, or to within 32 blocks of its houses
where it has no fields that far out; its name appears above the hotbar. A lighthouse or a beacon is there to be seen
from afar and counts from 384 blocks. A monastery counts when you come to its fields, or to within 128 blocks of it, and
so do its ruins. Every player has a list of their own, and it is kept with the world. With JourneyMap installed, its maps show what you have discovered. `/td-village maps` tells how many you have discovered. The [[Terrain Explorer|HUD-Settings-and-Maps]]
shows all settlements unless an operator sets `/td-village maps discovered`: then it shows each player only the
discovered ones, and `/td-village` names no others to players who are not operators. `/td-village maps all` turns that off again.

Chunks generated before settlements were enabled keep what they have; a settlement crossing them is drawn only in new
chunks.
