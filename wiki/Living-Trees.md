# Living Trees

New worlds grow **living trees**: round trunks and branches of their real thickness, from a twig one sixteenth of a
block thick to trunks several blocks wide, that carry their leaves, share the light with their neighbours, grow from
a seed to old age and come down as a whole when they are felled. The option is **Plants: Living trees** on the
*Terrain Settings* screen when a world is created. *By climate* gives the same species as block trees, *Classic* the
fixed lists of older versions. A world keeps its choice; worlds made before stay as they are.

Which species grow where is described on [[Trees and Vegetation]], the ages and gaps of a forest on
[[Forest Dynamics]]. The bark and the leaves come from the textures of the resource pack in use, so packs restyle
the living trees with the rest of the world.

Contents: [Shapes](#shapes), [Forests](#forests), [Trees that people keep](#trees-that-people-keep), [Growth](#growth), [Felling](#felling),
[Lianas, moss and pods](#lianas-moss-and-pods), [Dead wood](#dead-wood), [Leaf colours](#leaf-colours),
[Settings](#settings), [Seeds](#seeds), [What it costs](#what-it-costs), [Sources](#sources)

## Shapes

Every tree is grown, not copied from a template: 166 forms (`tree_forms_v1.txt`) say how a kind of tree grows, and no
two trees of a kind are alike.

| Way of growing | Trees |
|---|---|
| A stem that breaks up into limbs that grow towards the light (space colonisation) | oak, beech, elm, ash, chestnut, plane, eucalypts, rainforest trees, baobabs, pines, ... |
| One leading stem with tiers of side branches | spruces, firs, hemlock, redwoods, larch, cypress |
| Several stems from the ground | willow, mallee, krummholz, juniper, hazel and other bushes |
| Forks, each with a rosette | dragon tree, Joshua tree, giant groundsel, quiver tree, screw pine |
| Unbranched or forked stems with a crown of big leaves | 14 kinds of palms, tree ferns |
| Ribbed columns | saguaro and other cacti |

- **Thickness** follows the pipe model: a branch is as thick as all it feeds together ask for, and the trunk widens
  with the height of the tree. Where a thick trunk forks, its limbs share its cross-section (da Vinci's rule), so it
  stays broad right up to the fork. In closed forest, where trees race for the light, a trunk is up to a third thinner than
  that of a free-standing tree of the same height.
- **Boughs** that leave a thick trunk start with about two fifths of its width and thin out on their way, so that none breaks
  off into twigs. Each ends in leaves or right beside them, except in winter and on dead trees. The dark heart of a crown
  bears no leaves: from below one sees the boughs run up into it.
- **Roots** flare at the foot and follow the ground. Tall rainforest trees stand on plates (buttresses), mangroves and
  screw pines on stilts, bald cypresses on a swollen foot with knees round it.
- **Light and room**: crowns grow into the room their neighbours leave. Trees in closed forest have a clear bole and
  a narrow crown, trees in the open a low wide one, trees at the edge of a wood lean and branch outwards.
- **Outline**: crowns have no long straight edges. Seen from any side the outline runs level or upright for two blocks at
  the most in small crowns, and the rim is thinner than the middle. A birch that stands alone carries its crown far down
  with thin veils of hanging twigs, one in a dense wood only at the top.
- **Mountain birches** at the cold limit have one to four crooked stems of different height, each with a loose dome of its
  own, and thin twigs with a leaf at the end.
- **Cold, drought and wind** give stunted, many-stemmed and wind-flagged trees.
- **Low shrubs** (heather, gorse, lavender, sagebrush, ...) are single plants of twigs with leaves and flowers, no two
  alike. Tall shrubs and small trees (hazel, hawthorn, elder, box, mastic, banksia, ...) have stems and limbs of their own.

## Forests

The trees of a stand are chosen and placed from the climate, the soil and the age of the stand, then grown together so
that their crowns do not run into each other. Old stands have few big trees and young ones under their gaps, young
stands many thin ones. The result is the same however a world is explored.

**Woods named after a tree are made of it.** In a mixed forest the climate, the soil and the light decide among a dozen
species. In these biomes one or two make nearly all of the canopy and others come in here and there, more of them (spruce
and fir under aspen and birch) where the trees grew up in shade:

| Biome | Canopy | With it |
|---|---|---|
| Quaking Aspen Grove, Aspen Parkland | aspen | spruce, fir, pine, birch; cottonwood and willow where it is wet |
| Silver Birch Forest | birch | pine, aspen, spruce |
| Mountain birch woods | birch | aspen, pine, spruce, rowan |
| Mountain Forest-Steppe | larch | birch, aspen, pine |
| Larch Burn (Birch Regrowth) | birch, larch | aspen, pine |
| Larch-Stone Pine Forest | larch, stone pine | spruce |
| Black Spruce Muskeg | black spruce | larch |
| Lichen Woodland | black spruce, pine | larch |
| Steppe Pine Bor | pine | birch, aspen |
| Dwarf Mountain Pine Thicket | low pines | juniper |
| Mountain Hemlock Parkland | hemlock, subalpine fir | spruce, limber pine |
| Old-Growth Beech Forest | beech | fir, maple, ash, holly, yew |
| Oak Savanna, Oak Barrens, Blue Oak Woodland | oak | aspen and elm; live oak and pine |
| Mossy Maple Flats | maple | hemlock, sitka spruce, alder |
| Dehesa | holm oak, cork oak | wild olive |
| Closed-Cone Pine Forest | pine, cypress | live oak |
| Dry Dipterocarp Woodland | teak and sal | semi-evergreen trees |

Bogs carry pine, birch, black spruce and larch, which live on rain alone; alder and willow stand on fens and marshes, which
have ground water. Prairies have oaks, cottonwoods and willows and no pines.

A wood is the same whichever way you come to it. Where the stilts, roots or boughs of two trees want the same place, the thicker
wood takes it, not the tree that was made first, and the lowest blocks of every trunk stay its own. Lianas and beards of moss
hang from one crown only in every column, give way to the wood and leaves of other trees and end two to three blocks above the
ground. Grass, flowers, canes, bamboo and small shrubs make room for the wood and leaves of a tree as well; a cane of bamboo ends
under the lowest leaves over it. Loose stones and sticks take their place by the map, not by what a neighbour's roots have
covered. This holds for land that is being made; a tree that a player plants, and every tree that grows, still goes round the
wood that stands there already. In closed woods one thing still depends on the way you come: the game's own patches of sand, clay
and gravel under water, where one of them reaches over the border of a chunk. In open land some small things do as well: cushions,
tussocks and mounds beside a pool, sinter at hot springs and the shores of karst lakes, a few blocks here and there in 13 biomes.
And in 62 biomes, most of them stony, dry or high, the scattered cobbles, flints, lumps of ironstone, pebbles and patches of old
snow: they are strewn over the border of a chunk, and whichever is there first, the stone or the plant, the other goes round it.
In the mallee that was 38 blocks on 121 chunks, 17 of them wood and leaves.

![The same mangroves made in two orders of the chunks, before and now](../docs/maps/mangroves-two-orders.jpg)

*48 by 48 blocks of mangroves, made from one side and in another order. On the right the trees are left out and everything that
differs is red: 444 blocks here with the old rules, 0 now. On the whole piece of land of the test (121 chunks) it was
1,595 and is 0.*

**Height follows the place.** Trees reach their full height where the summer brings about 1,200 degree days over 5 °C, about
two thirds of it in the far north and less than half at the tree line. Trees of dry ground stay low on bogs (two fifths of
their height); trees of swamps do not mind. At the cold limit trees of every age stand side by side, with room between them,
because there it is the ground and not the light that they are short of.

## Trees that people keep

In worlds with living trees the trees of [[Settlements]], of roads, gardens and fields are living ones too. Their species
follow from what they are there for and from the climate of the place, by the same limits as in the wild; people water
them when they are young, so a dry summer counts for less.

| Where | Trees |
|---|---|
| Square | one old tree with a bench round it, a plane, lime or oak, as large as its room allows; an old tree in a tight place has the thick trunk of its age under a small crown |
| Streets and squares | limes and planes cut back to heads (pollards), Lombardy poplars, cypresses, stone pines, date palms and coconuts |
| By the church | an old lime, oak or plane where there is most room, or three cypresses |
| River banks | willows, most of them pollards |
| The road into a well-off place | rows of poplars, cypresses, limes, planes, birches or palms, one kind to a place |
| Gardens and yards | apple, pear, cherry, almond, orange, fig, mulberry |
| House walls | pears, figs, apples, cherries and oranges trained flat against a sunny wall without door or window |
| Orchards | one kind to a field, in rows, round crowns on short stems; also olives and, in the wet hills, hazel |
| Hedges and small woods | uncut trees, kept lower than in the wild |

- **Room**: boughs keep two blocks off walls, one off lamps, and leave four blocks free above a way,
  five over a country road and over a street with trees in its paving. No trunk stands closer to a house than two blocks, on
  the grass along streets three, and none before a door. Roots do not lift the paving. A tree on a house wall ends below
  the windows of the floor above and beside them.
- **Wagons pass**: over main streets, streets that a road goes on from, and country roads down to the ordinary ones five
  blocks stay free, one block further out than the paving on both sides and two in tight bends. In such a street three
  blocks stay free beside every trunk; two wagons meet between the trees, which stand on one side only.
- **Narrow streets have slim trees**: where house fronts stand closer than nine blocks grows a poplar, cypress, pear, small
  mulberry or birch, one kind for the whole village. Limes, planes and walnuts have squares, greens and wide streets. A pit
  is only cut into the paving where its tree can stand.
- **The planner knows, not the world**: what stands round a tree comes from the plan of the village, so a tree is the same
  in whatever order the chunks are made, and one that reaches over a border comes out whole.
- **Wild trees keep out**: no wild tree stands within a dozen blocks of a house or garden, within five of a street, three of
  a country road, in the fields or within three blocks of their edges and lanes, and none grows into the crown of a tree that
  people keep. A wood beside a way hangs over it no lower than four blocks, neither when the land is made nor when the trees
  grow on; fallen stems do not lie across. Burns, landslides and windthrow end where people live.
- **The land remembers its ways**: a chunk with streets, roads, houses or fields is saved with a note of how high the boughs
  over its ways have to stay and where no tree may come up, 40 bytes on average in a town. So trees go on keeping off them after
  the world was closed, and nothing has to be planned again. A chunk without a note (no ways, or land made by an older version)
  is looked at when the first tree near it grows: over paving, paths, decks and roofs, also those of players, and over two
  blocks of ground beside them new boughs leave five blocks free, and no seedling comes up by itself on them or right beside.
  A sapling that you plant beside a road grows all the same: its trunk rises where you set it, and the boughs begin higher up.
  Boughs that hang there already are not cut, and a path laid later counts from the next time the chunk is loaded.
- **Nothing wild on what people laid**: no wild plant, moss, litter, stick or pebble lies on paving, walls, lanes and
  bridges, in yards or gardens. The village notes for every column of a chunk how high it has built, and whatever is placed
  there later asks that note.
- **Care**: these trees grow and age like all others, but they drop no seedlings into streets and gardens, and new
  boughs stay out of walls and off the way that players build next to them. One that dies of age stays standing dead until
  somebody fells it: nothing comes down on a house.
- Apple, pear, almond, orange, mulberry, walnut, fig and Lombardy poplar grow only where people plant them, from
  [seeds](#seeds) and cuttings.

## Growth

A **sapling** or a **tree seed** grows into a living tree of its species, block by block. One game day counts for about
a year of the tree's life at the usual speed. Height follows the growth curve foresters use: quick in youth, then
slower and slower. An oak is a young tree after about a game month and full grown after some seasons; birches,
aspens and eucalypts are quicker, yews and bristlecone pines very slow.

- The speed depends on how well the **climate and the soil** suit the species, on the **season** (trees rest under
  5 °C), and on the **light** at the top of the tree. Under higher crowns a tree that bears shade (beech, fir, spruce)
  puts on up to a fifth of its height growth in the open, one that needs light hardly a twentieth.
  What you plant in the shade gets on two to three times as quickly as that.
  (These shares, 5 to 20 %, are chosen by us from general knowledge of forests; no measured source stands behind them.)
- So a low tree under a big one waits, and shoots up when light comes. It is as old as it is high. (Up to preview 39 such
  trees had the years of tall ones and made up for them all at once, most of all when a world was opened again.)
- A tree **grows round what is in its way**. It never takes the place of a block somebody has set, nor of leaves
  that were set by hand. Where nothing can grow (a low roof) it waits.
- A **pruned** tree closes its crown again. The stump of most broadleaf trees sprouts, that of a conifer or a palm does not.
- **Bone meal** gives a seedling or a young tree two or three years at once.
- Old trees **drop seeds that sprout** nearby, where there is open sky and room. A wood closes its gaps this way but
  spreads no further than it stood when the land was made, and nothing sprouts within five blocks of a building,
  a field or a path.
- Wild trees may die of old age. They stand bare for some seasons and then come down. **Trees set by hand do not die.**

Trees in chunks that are not loaded make up for the time (60 days at most) when somebody comes back, one here and one there
in the course of a day.

## Felling

Cutting takes longer the thicker the wood is; an axe is quicker, and what is cut through brings down everything it
carries. Cut the trunk at the foot and the tree turns over away from you; cut a branch and that branch drops.

- **Drops**: ordinary logs by the volume of the wood that came down, one for each full block of wood, and what is left
  over as sticks (eight to a log). A big oak gives 35 to 45 logs, a birch a handful, a kapok several hundred.
  The leaves give what a hundred decaying leaves would: saplings, apples, sticks and seeds.
- A falling tree **breaks nothing**: it is a picture of the tree, not blocks, and what it was made of lies where it falls.
- An **axe used on bark** strips it, on a trunk all round. The wood can be waterlogged. Fire burns it.
- Creative mode fells without drops.
- Logs in villages, ruins and your own buildings are ordinary logs and stay.

## Lianas, moss and pods

Rainforest and cloud-forest trees carry **lianas** (vines) and some **cocoa** on their stems, bald cypresses, live oaks,
southern beeches and mossy maples beards of **pale hanging moss**, a few oaks and lindens a **bees' nest**. They hang on
living wood and leaves and go when those go.

## Dead wood

The option **Dead wood**, beside the plants on the same screen, says how much of it a new world has:

| Choice | Standing dead trees | Fallen stems | Dead stands |
|---|---|---|---|
| **A little** (default) | about one to 70 living trees (40 to 120, by the kind of forest) | now and then, in old forest | none |
| Dead stands too | more, after moths, storms and beetles | many where a storm went through | yes |
| None | none | none | none |

Burnt stands need `worldgen.forest_fires=true` in the settings file as well. A dead tree is a grey trunk without bark,
with the stubs of its limbs, sometimes broken off above; a fallen one lies straight in one to three pieces, with its
root plate when it was thrown.

## Leaf colours

Leaves take the foliage colour of the biome, change with the seasons and fall in autumn as in other worlds. Birch leaves
have one fixed green in Minecraft; here they take the paler colour of the place instead. Resource packs whose birch
leaves are painted in colour (not grey) are recognised when the pack is loaded, and their birches keep the colour of the
picture; only autumn still tints them. In such a pack birches look as the pack painted them.

## Settings

In `terrain-diffusion-mc.properties`:

| Setting | Default | Meaning |
|---|---|---|
| `trees.growth_speed` | 1.0 | speed of growth; 0 stops all growth |
| `trees.felling` | true | a cut brings down everything it carries; false: one piece at a time |
| `trees.falling_animation` | true | show trees falling; false: they turn into items at once |
| `trees.cut_time` | 1.0 | factor on the time a cut takes |
| `trees.seeding` | true | grown trees drop seeds that may sprout |

## Seeds

Every species has its own seed: cones, acorns, nuts, berries, pods and fruit, 137 in all, in the creative tab *Tree Seeds*.
Leaves of the species drop them, two and a half times as often in autumn (September to November); palms, cacti and low
shrubs give them when they are cut. The tooltip tells what the species needs. A seed can be set on soil, sand, gravel
and mud, by hand or by a dispenser. Swamp trees also come up in shallow water. Where the climate does not suit it, a
message says why, and the tree stays small or dies. Seeds can be composted. The items are drawn from the textures of
the pack in use. In worlds without living trees a seed grows into the block tree of its species or its nearest kin.

| Seed | Comes from trees of | Needs | Height (blocks) |
|---|---|---|---|
| Norway Spruce Cone | Forest-tundra, krummholz, subalpine forest and others | very cold to cool, fairly moist or wetter | 14 to 20 |
| Black Spruce Cone | Forest-tundra, boreal forest | very cold to cold, fairly moist or wetter; wet ground, banks | 8 to 13 |
| Sitka Spruce Cone | Boreal rainforest, temperate rainforest | cold to cool, wet | 22 to 30 |
| Subalpine Fir Cone | Krummholz, subalpine forest | very cold to cold, moist or wetter | 11 to 17 |
| Silver Fir Cone | Montane conifer forest, giant sequoia grove | cold to cool, moist or wetter | 11 to 17 |
| Western Hemlock Cone | Boreal rainforest, montane conifer forest, temperate rainforest and others | cold to cool, moist or wetter | 20 to 29 |
| Douglas Fir Cone | Montane conifer forest, temperate rainforest, redwood forest and others | cool to mild, fairly moist or wetter | 20 to 29 |
| Western Red Cedar Cone | Temperate rainforest | cold to cool, wet | 20 to 29 |
| Coast Redwood Cone | Redwood forest | cool to mild, moist or wetter; no frost | 42 to 56 |
| Giant Sequoia Cone | Giant sequoia grove | cool to mild, moist or wetter | 40 to 54 |
| Scots Pine Cone | Boreal forest, hemiboreal mixed forest, parkland | very cold to cool, fairly moist or wetter | 13 to 19 |
| Ponderosa Pine Cone | Montane conifer forest, giant sequoia grove | cool to mild, dry to moist | 22 to 31 |
| Longleaf Pine Cone | Longleaf pine savanna | warm, moist or wetter; no frost | 18 to 26 |
| Limber Pine Cone | Bristlecone woodland | very cold to cold, fairly moist or wetter | 6 to 10 |
| Bristlecone Pine Cone | Bristlecone woodland | very cold to cold, dry to moist | 4 to 8 |
| Swiss Stone Pine Cone | Krummholz, subalpine forest | very cold to cold, moist or wetter | 10 to 15 |
| Umbrella Pine Cone | Mediterranean woodland | mild to warm, dry to moist; no frost | 11 to 16 |
| Pinyon Pine Nuts | Pinyon-juniper woodland | cool to mild, dry to fairly moist | 4 to 7 |
| Utah Juniper Berries | Pinyon-juniper woodland | cool to mild, dry to fairly moist | 4 to 7 |
| Juniper Berries | Krummholz, mountain birch woods, subalpine forest and others | very cold to cool, fairly moist or wetter | 1 to 3 |
| Larch Cone | Forest-tundra, krummholz, subalpine forest and others | very cold to cold, fairly moist or wetter | 14 to 21 |
| Monterey Cypress Cone | Mediterranean woodland, chaparral | mild, fairly moist or wetter; near the sea; no frost | 8 to 13 |
| Italian Cypress Cone | Mediterranean woodland | mild to warm, dry to moist | 12 to 18 |
| Bald Cypress Cone | Bottomland and riverside forest, swamp forest | mild to warm, moist or wetter; wet ground or shallow water | 20 to 28 |
| Kauri Cone | Kauri forest | mild to warm, wet; no frost | 25 to 35 |
| Totara Berry | Valdivian rainforest, kauri forest | cool to mild, wet | 22 to 31 |
| English Oak Acorn | Hemiboreal mixed forest, temperate deciduous forest, parkland and others | cool to mild, fairly moist or wetter | 11 to 15 |
| Beechnut | Temperate deciduous forest | cool, moist or wetter | 13 to 18 |
| Maple Key | Temperate deciduous forest, temperate rainforest, redwood forest and others | cold to cool, moist or wetter | 12 to 17 |
| Linden Nutlets | Hemiboreal mixed forest, temperate deciduous forest | cool to mild, moist or wetter | 14 to 19 |
| Hornbeam Key | Temperate deciduous forest | cool to mild, fairly moist or wetter | 8 to 12 |
| Sessile Oak Acorn | Temperate deciduous forest | cool to mild, moist or wetter | 12 to 16 |
| Silver Birch Catkin | Forest-tundra, mountain birch woods, boreal forest and others | very cold to cool, fairly moist or wetter | 12 to 18 |
| Aspen Fluff | Boreal forest, hemiboreal mixed forest, parkland | very cold to cool, fairly moist or wetter | 12 to 17 |
| Alder Cone | Boreal rainforest, temperate rainforest, alder carr | cold to mild, moist or wetter; wet ground, banks | 9 to 13 |
| Willow Fluff | Alder carr, bottomland and riverside forest | cold to warm, moist or wetter; wet ground, banks | 8 to 12 |
| Cottonwood Fluff | Bottomland and riverside forest | cool to warm, moist or wetter; wet ground, banks | 17 to 24 |
| Tanoak Acorn | Redwood forest | cool to mild, moist or wetter; no frost | 10 to 15 |
| Wild Cherry | Temperate deciduous forest | cool to mild, moist or wetter | 7 to 10 |
| Southern Live Oak Acorn | Subtropical evergreen forest | warm, fairly moist or wetter; no frost | 11 to 15 |
| Holm Oak Acorn | Mediterranean woodland | cool to warm, dry or wetter | 6 to 9 |
| Cork Oak Acorn | Mediterranean woodland | mild to warm, fairly moist or wetter | 9 to 16 |
| Olive | Mediterranean woodland | mild to warm, dry to moist; no frost | 4 to 7 |
| Bay Laurel Berry | Valdivian rainforest, subtropical evergreen forest | mild to warm, moist or wetter; no frost | 9 to 13 |
| Mountain Ash Gumnut | Eucalypt forest, gum woodland | mild to warm, fairly moist or wetter; no frost | 16 to 23 |
| Mallee Gumnut | Mallee | mild to warm, dry to fairly moist; no frost | 5 to 8 |
| Southern Beech Nut | Valdivian rainforest, kauri forest | cold to cool, wet | 14 to 20 |
| Meranti Winged Nut | Tropical rainforest | hot, wet; no frost | 20 to 28 |
| Kapok Pod | Tropical rainforest | warm to hot, moist or wetter; no frost | 36 to 50 |
| Teak Nut | Monsoon forest, bamboo forest | hot, moist to wet; no frost | 16 to 23 |
| Indian Laurel Key | Tropical rainforest, monsoon forest, bamboo forest | warm to hot, moist or wetter; no frost | 20 to 28 |
| Miombo Pod | Monsoon forest, savanna | warm to hot, fairly moist to moist; no frost | 9 to 14 |
| Mopane Pod | Mopane woodland | warm to hot, dry to fairly moist; no frost | 7 to 12 |
| Umbrella Thorn Pod | Thorn woodland, savanna, baobab savanna | warm to hot, dry to moist; no frost | 6 to 10 |
| Baobab Fruit | Baobab savanna | hot, dry to fairly moist; no frost | 9 to 13 |
| Strangler Fig | Tropical rainforest, monsoon forest, bamboo forest and others | warm to hot, moist or wetter; no frost | 20 to 28 |
| Cloud Laurel Drupe | Cloud forest, elfin forest | mild to warm, wet; no frost | 9 to 13 |
| Tree Fern Fiddlehead | Valdivian rainforest, kauri forest, cloud forest | mild to warm, wet; no frost | 4 to 9 |
| Queñua Nutlets | Puna | cold to cool, fairly moist or wetter | 4 to 6 |
| Giant Groundsel Seeds | Puna | cold to cool, moist or wetter; wet ground, banks | 4 to 7 |
| Coconut | Tropical rainforest, mangroves, nipa swamp | hot, moist or wetter; near the sea; no frost | 9 to 15 |
| Date | Oasis | warm to hot, fairly moist or wetter; wet ground, banks; no frost | 8 to 14 |
| Fan Palm Fruit | Palm groves, oasis | warm to hot, moist or wetter; wet ground, banks; no frost | 13 to 21 |
| Nipa Fruit | Nipa swamp | hot, wet; salty shores and mud; wet ground or shallow water; no frost; stays low |  |
| Red Mangrove Propagule | Mangroves | warm to hot, moist or wetter; salty shores and mud; wet ground or shallow water; no frost | 7 to 11 |
| Joshua Tree Pod | Joshua tree woodland | mild to warm, very dry to dry | 5 to 9 |
| Caribbean Pine Cone | Subtropical evergreen forest | mild to warm, fairly moist or wetter; no frost | 13 to 19 |
| Andean Oak Acorn | Subtropical evergreen forest, cloud forest | mild to warm, moist or wetter; no frost | 11 to 15 |
| Sagebrush Seeds | Pinyon-juniper woodland, cold steppe, shrub-steppe and others | cold to cool, very dry to fairly moist; stays low |  |
| Saltbush Seeds | Mallee, warm steppe | cool to hot, very dry to fairly moist; salty shores and mud; stays low |  |
| Creosote Bush Seeds | Joshua tree woodland, hot desert, cactus desert | mild to hot, very dry to dry | 1 to 2 |
| Saxaul Seeds | Cold desert | cold to mild, very dry to dry | 3 to 5 |
| Chamise Seeds | Chaparral | mild to warm, dry to moist; no frost | 1 to 2 |
| Manzanita Berries | Chaparral | cool to warm, dry to moist | 2 to 4 |
| Ceanothus Capsules | Chaparral | mild to warm, fairly moist to moist | 2 to 3 |
| Scrub Oak Acorn | Mediterranean woodland, chaparral, fynbos | cool to warm, dry to moist | 2 to 4 |
| Protea Seed Head | Fynbos | mild to warm, fairly moist to moist; no frost | 1 to 2 |
| Mesquite Pod | Warm steppe, thorn woodland | warm to hot, very dry to fairly moist; no frost | 3 to 4 |
| Hazelnut | Hemiboreal mixed forest, temperate deciduous forest | cool to mild, moist or wetter | 4 to 6 |
| Rhododendron Capsule | Temperate deciduous forest, temperate rainforest, redwood forest | cold to mild, wet | 2 to 4 |
| Inkberry | Subtropical evergreen forest, elfin forest | mild to warm, moist or wetter | 3 to 4 |
| Wild Coffee Berry | Tropical rainforest, monsoon forest | warm to hot, moist or wetter; no frost | 2 to 4 |
| Saw Palmetto Berries | Longleaf pine savanna | warm to hot, moist or wetter; no frost; stays low |  |
| Arctic Willow Fluff | Bare tundra, tundra, shrub tundra and others | very cold to cold, fairly moist or wetter; wet ground, banks; stays low |  |
| Dwarf Birch Catkin | Tundra, shrub tundra, forest-tundra | very cold, fairly moist or wetter; stays low |  |
| Saguaro Fruit | Cactus desert | warm to hot, very dry to dry; no frost | 6 to 11 |
| Cholla Joint | Cactus desert | mild to hot, very dry to fairly moist | 1 to 2 |
| Barrel Cactus Fruit | Hot desert, cactus desert | warm to hot, very dry to dry | 2 to 5 |
| Dwarf Fan Palm Fruit | Mediterranean woodland, chaparral | mild to warm, dry to moist; no frost | 2 to 5 |
| Cabbage Palm Fruit | Swamp forest | warm to hot, fairly moist or wetter; wet ground or shallow water; no frost | 7 to 14 |
| Royal Palm Fruit | Subtropical evergreen forest, tropical rainforest, monsoon forest | hot, moist or wetter; no frost | 14 to 20 |
| Oil Palm Fruit | Tropical rainforest, monsoon forest, bamboo forest | hot, moist or wetter; no frost | 7 to 14 |
| Raffia Palm Fruit | Swamp forest, tropical rainforest, nipa swamp | hot, wet; wet ground or shallow water; no frost | 4 to 8 |
| Doum Nut | Warm steppe, thorn woodland, palm groves and others | hot, fairly moist or wetter; wet ground, banks; no frost | 8 to 13 |
| Açaí Berries | Tropical rainforest | hot, wet; wet ground or shallow water; no frost | 8 to 13 |
| Elm Key | Hemiboreal mixed forest, temperate deciduous forest, parkland and others | cool to mild, fairly moist or wetter | 20 to 28 |
| Ash Key | Hemiboreal mixed forest, temperate deciduous forest, bottomland and riverside forest | cool to mild, moist or wetter | 20 to 29 |
| Sweet Chestnut | Temperate deciduous forest, montane conifer forest, Mediterranean woodland and others | cool to mild, moist or wetter | 18 to 26 |
| Plane Seed Ball | Bottomland and riverside forest, Mediterranean woodland | mild to warm, fairly moist or wetter; wet ground, banks | 22 to 32 |
| Sweetgum Ball | Bottomland and riverside forest, subtropical evergreen forest | mild to warm, moist or wetter | 20 to 30 |
| Tulip Tree Key | Temperate deciduous forest, bottomland and riverside forest, subtropical evergreen forest | cool to warm, moist or wetter | 30 to 42 |
| Magnolia Seed Cone | Subtropical evergreen forest | mild to warm, moist or wetter; no frost | 15 to 22 |
| Monkey Puzzle Nut | Valdivian rainforest | cool, wet | 22 to 34 |
| Rowan Berries | Mountain birch woods, subalpine forest, boreal forest and others | cold to cool, moist or wetter | 7 to 12 |
| Holly Berries | Temperate deciduous forest | cool to mild, moist or wetter | 6 to 12 |
| Yew Berry | Temperate deciduous forest, montane conifer forest | cool to mild, moist or wetter | 8 to 14 |
| Carob Pod | Mediterranean woodland | mild to warm, dry to moist; no frost | 6 to 10 |
| Argan Nut | Mediterranean woodland, chaparral, warm steppe | warm, very dry to dry; no frost | 5 to 9 |
| Quiver Tree Seeds | Fynbos, warm steppe, hot desert | warm, very dry; no frost | 4 to 7 |
| Trumpet Tree Fruit | Tropical rainforest | hot, wet; no frost | 9 to 16 |
| Elderberries | Hemiboreal mixed forest, temperate deciduous forest, parkland and others | cool to mild, moist or wetter | 3 to 5 |
| Hawthorn Berries | Temperate deciduous forest | cool to mild, fairly moist or wetter | 4 to 6 |
| Box Capsule | Temperate deciduous forest, montane conifer forest, Mediterranean woodland | cool to mild, fairly moist or wetter | 2 to 4 |
| Frankincense Fruit | Thorn woodland, hot desert, savanna | warm to hot, very dry to dry; no frost | 4 to 7 |
| Tamarisk Fluff | Cold steppe, shrub-steppe, warm steppe and others | mild to hot, very dry to fairly moist; wet ground, banks | 3 to 6 |
| Banksia Cone | Fynbos | mild to warm, fairly moist or wetter; no frost | 3 to 6 |
| Grass Tree Seeds | Fynbos, mallee, eucalypt forest and others | mild to warm, dry or wetter; no frost | 2 to 4 |
| Dragon Tree Berries | Mediterranean woodland, chaparral, hot desert | warm, dry to fairly moist; no frost | 7 to 11 |
| Screw Pine Fruit | Tropical rainforest, mangroves, nipa swamp | hot, wet; near the sea; no frost | 5 to 8 |
| Tree Heath Seeds | Mediterranean woodland | mild to warm, fairly moist or wetter; no frost | 2 to 5 |
| Rockrose Capsule | Mediterranean woodland, chaparral | mild to warm, dry to moist; no frost; stays low |  |
| Mastic Berries | Mediterranean woodland, chaparral | mild to warm, dry to moist; no frost | 2 to 3 |
| Lavender Seeds | Mediterranean woodland, chaparral | cool to warm, dry to moist; stays low |  |
| Rosemary Seeds | Chaparral | mild to warm, dry to moist; no frost; stays low |  |
| Gorse Pod | Heath | cool to mild, moist or wetter | 1 to 2 |
| Broom Pod | Heath | cool to mild, fairly moist or wetter | 1 to 2 |
| Ocotillo Seeds | Cactus desert | warm to hot, very dry to dry; no frost | 4 to 5 |
| Prickly Pear | Cactus desert | mild to hot, very dry to fairly moist | 1 to 2 |
| Agave Seeds | Mediterranean woodland, chaparral, pinyon-juniper woodland and others | mild to hot, very dry to fairly moist; no frost; stays low |  |
| Orchard Apple | Orchards and gardens | cool to mild, fairly moist or wetter | 4 to 6 |
| Pear | Orchards, gardens, house walls | cool to mild, fairly moist or wetter | 6 to 9 |
| Almond | Orchards of warm countries | mild to warm, dry to moist | 4 to 6 |
| Orange | Orchards of warm countries | mild to hot, fairly moist or wetter; no frost | 4 to 5 |
| Mulberries | Orchards, yards | cool to warm, fairly moist or wetter | 6 to 9 |
| Walnut | Hedges and streets | cool to mild, fairly moist or wetter | 10 to 15 |
| Lombardy Poplar Cutting | Avenues | cool to warm, fairly moist or wetter | 15 to 23 |
| Common Fig | Gardens, house walls | mild to warm, dry to moist | 3 to 5 |

## What it costs

Living trees ask for a little more than block trees. Measured on the same ground with both kinds:

| | Block trees (*By climate*) | Living trees |
|---|---|---|
| Making the plants of a new chunk, processor time | 3.0 to 3.7 ms | 3.7 to 5.1 ms |
| Faces to draw in a dense wood | 1 | 1.25 (1.35 with the loose leaves of [[Grass and Leaves]]) |
| Memory for the blocks of a chunk above the ground | 6.5 KB | 8.3 KB |

- A town of 24 houses with its orchards and an avenue costs 0.9 ms a chunk instead of 0.4: about 0.1 ms for a fruit tree,
  0.4 for a poplar in a row, one for the old tree on the square.
- That a wood is the same whichever way you come to it costs a little when the land is made. New rules against old, processor
  time for all that the biome puts on a chunk (pools, stones, plants, trees), on one piece of land for each, in a test program:

  | | 20 rounds | 20 rounds, final code | 40 rounds, final code |
  |---|---|---|---|
  | Cypress swamp | +2.1 % | +1.9 % | |
  | Mangroves | +1.4 % | +1.3 % | |
  | Riverside forest | +1.0 % | +0.6 % | |
  | Hemiboreal forest | 0.0 % | +0.1 % | |
  | Tropical rainforest | +0.3 % | +1.2 % | +1.25 % |

  The aim was one percent; swamp, mangroves and rainforest miss it. Part of it are trees that were refused before: 7 % more in
  the mangroves, one percent in swamp and rainforest.
- Trees that stand still cost nothing: a chunk is looked at every half minute, and only a tree that is due does any work.
- A step of growth of a big tree is much work. It is done in small pieces over several ticks, one to three milliseconds
  in each, the trees nearest to a player first. Felling happens at once, in the tick in which the trunk is cut through.
- The wood of living trees adds 3,930 block states to the game's 32,500.

## Sources

- Shinozaki and others 1964 (pipe model of plant form); Eloy 2011 (why tree rings follow da Vinci's rule)
- Runions, Lane and Prusinkiewicz 2007 (trees by space colonisation); Palubicki and others 2009 (self-organising trees);
  Prusinkiewicz and Lindenmayer 1990
- Halle, Oldeman and Tomlinson 1978 (architecture of tropical trees); Corner 1966 and Tomlinson 1990 (palms)
- Jucker and others 2017 (height, crown and trunk of trees around the world)
- Richards 1959, Chapman 1961 (growth curves)
- Reineke 1933 (how many trees a stand can hold)
- Mueggler 1988, Bartos 2001 (aspen woods); Bird 1961 (aspen parkland)
- Maser and others 1979 (decay of standing and fallen dead trees)
- Thompson and others 1999-2006, San-Miguel-Ayanz and others 2016, EUFORGEN (climates of the species)
