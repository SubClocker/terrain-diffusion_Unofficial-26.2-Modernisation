# Caves

How Terrain Diffusion makes caves that water has shaped: where they are, how they hang together, and what is simplified.

> **New worlds only.** They get these caves in place of the game's own ones, unless *Caves Shaped by Water*
> (`worldgen.water_caves`, on the page Land & Rivers) is off when the world is created. A world keeps what it was created with, and
> worlds made before keep the game's caves (see [[Terrain and Scales]]).

Contents:
- [Where there are caves](#where-there-are-caves)
- [How a network is made](#how-a-network-is-made)
- [What is inside](#what-is-inside)
- [Clefts in hard rock](#clefts-in-hard-rock)
- [Ways in](#ways-in)
- [How many, and how many there are in nature](#how-many-and-how-many-there-are-in-nature)
- [Notes and limitations](#notes-and-limitations)

Related pages: [[Geology]] · [[Rivers and Lakes]] · [[Terrain and Scales]] · [[All Settings]]

---

## Where there are caves

Water dissolves limestone, dolomite, chalk, marble, gypsum and salt. Only there does it make long passages, and only where it
can get out again. Beds of such rock lie between others in most [provinces](Geology.md#geological-provinces), so caves are not
limited to limestone country. There are three kinds:

| Kind | Where | What it is like |
|---|---|---|
| Caves of a river | hills of soluble rock beside a river, a lake or the sea | dry old levels above, passages full of water at the level of the river |
| Caves on a bed | hills where soluble rock lies on rock that does not dissolve | dry, a flat floor under an arch, open where a hillside cuts the foot of the bed |
| Flooded caves | flat land of soluble rock | all under water, closed off from rivers and lakes by at least 12 blocks of rock; here and there a well leads down |

A region (about 1,000 blocks across) whose water has no way out has none of these.

In granite, gneiss, sandstone, quartzite and lava, which do not dissolve, there are only [clefts](#clefts-in-hard-rock).

## How a network is made

1. **Springs.** The water of a region comes out at the lowest river, lake or shore that soluble rock reaches. A region without
   one drains into a neighbour that is nearer to a spring, over as many regions as it takes inside a cell of the river network
   (7.68 km). In flat land the passages lie 18 blocks and more under the river, and the regions behind it join in down there.
   Where none of this is to be had, the water comes out on a hillside, at the lowest place where one cuts a soluble bed.
2. **Passages.** Water that sinks takes the easiest way to the spring: along the base of a bed, along joints and faults, and
   through passages that are there already. It is worked out by fast marching, the inlets in several generations, so that
   branches join into larger passages downstream.
3. **Levels.** Rivers cut down, and the caves follow. Up to five older levels lie dry above the water, each with its old springs
   on the hillsides, joined by shafts and steep canyons in which water only ever fell.
4. **Rock that does not dissolve** holds the water up. Only narrow cracks cross it, more easily along a fault.
5. **On top of such a bed** water runs down with it. It sinks where the shale over the limestone ends, falls down shafts to the
   foot of the limestone, and comes out where a hillside cuts that foot, often far above the river. Where the bed below is thin
   (10 blocks), or a fault or a wide joint breaks it, the water goes through to the next one. Such a stream may cross into one
   neighbouring region.
6. **Bends.** Between two places water seldom goes straight. It follows a joint of one set, then one of the other, so a passage
   zigzags, more in one part of the hill than in another. Single joints lie a little off the direction of their set.
7. **Side passages** that end blind. Here and there the water first tried other joints and left them when the main way took it. They
   are small, they narrow to nothing, and no water comes from them. Many lie together where the rock is broken; elsewhere
   there are none for a long way. Most are short, a few about 100 blocks long. On top of a bed they lead up the bed.

The caves of a cell of the river network (7.68 km) follow from the seed and the place alone, so they are the same whichever
chunk is made first.

## What is inside

- **Shapes.** Passages that were full of water are round or lens-shaped; where the stream went on cutting before it left, a slot
  runs along the floor. Falling water leaves steep, tall canyons and shafts. Streams on a bed have a flat floor under an arch.
- **Rooms** lie where passages meet under a weak roof, with the blocks that fell from it on the floor. Small ones are broken pieces of
  the very rock above, so blocks of another bed can lie on the floor. A region has at most one
  great hall, 28 to 44 blocks wide, where most water came through and the rock over it is thick enough.
- **Pointed dripstone** hangs and stands along the joints water drips from. Some stretches are full of it, others bare.
- **Heaps** lie at the foot of dry shafts, two to four blocks high, against one wall, so that one still gets by: earth and stones under a shaft
  that is open to the sky, stones alone under one inside the hill.
- **Gravel and clay** lie in patches on the floor, gravel more along the middle.
- **Water** stands in everything below the level of the network, and in dips along a bed up to the place where it would run over,
  each dip at a level of its own. It never lies beside or over air it could run into: where two waters of different levels, or
  water and a dry passage, happen to meet, rock closes the dry side.
- Twelve blocks of ground stay over every cave, and three beside it on steep slopes. No floor between two passages is
  thinner than two blocks, and between a cave and the soil over it there are at least four blocks of rock.

## Clefts in hard rock

The faces of cliffs break along large steep joints, 46 and 61 m apart on average ([[Geology]]). Where such a joint runs into a
steep hillside of hard rock, it may stand open: the blocks on both sides have moved apart. The cleft follows that joint and bends
with it, so it goes on in the line along which the wall outside is broken. It is two to three blocks wide and, by how steeply the hillside
rises, three to twelve high at the mouth, one or two wide and three high at its end, 14 to 62 blocks under its roof. Where it crosses a joint of the other
set, that one is open for a few blocks too. One in four ends in a small weathered room. There is no dripstone in them, only what fell from
the walls: gravel and stones.

In nature most such joints are shut, or open for a hand's breadth. They are commoner and wider here for the same reason as the
passages in limestone.

## Ways in

Old springs, and springs at the foot of a bed, are mouths on hillsides, wide enough to walk in. Here and there a hillside has cut into an old passage. Where rock
that dissolves reaches the surface, open shafts lead down.

No roof of earth holds. Round every mouth and shaft the soil has slid off as far as there is no roof of rock at least two blocks
thick; towards the rim what is left of it thins out, and under the edge of a mouth's roof lies a small heap of coarse earth, gravel
and stones that one can step over. Where the first roof of rock would come only after 12 blocks of loose ground, or the soil round a
shaft is more than 8 blocks deep, the way out stays shut. Where two mouths would open into each other, only the larger is made.

Where a house, a castle, a road, a field, a bridge or a quay stands over the last, shallow stretch of a mouth or a shaft, that
whole stretch is left out. So is a shaft within 8 blocks of water.

## How many, and how many there are in nature

There is more passage here than in nature, on purpose: a cave that nobody finds is no use to a player.

| | passage under a square kilometre |
|---|---|
| Ox Bel Ha, Mexico, one of the longest under-water systems of the world: over 270 km under over 52 km² ([arXiv 2506.09832](https://arxiv.org/abs/2506.09832)) | about 5 km |
| Here, thick limestone (made-up land), "many" | 57 to 71 km |
| Here, thick limestone (made-up land), "as in nature" | about 7 km |
| Here, twelve pieces of real ground with today's rock of five provinces, "many" / "as in nature", on average; side passages and bends, which came later, add about a fifth | 10 km / 2 km |

(For our own figures a square kilometre is a million blocks.)

One number decides how much of a network is made. It is 1 for "many", the normal case, and 0.1 for "as in nature". There is no
setting for it yet.

A cave's own measures count one block as one metre at every scale, as houses and trees do: at 3.75 m a block most real passages
would be thinner than a block. Rock layers, hills and rivers keep their real metres.

## Against surveyed caves

Nine networks of three cells of real model ground were measured the way two studies measure surveyed caves. The limits are the
smallest and the largest value among the real caves. One block counts as one metre. "Before" is without side passages and bends.

| | real caves | before | now | now within |
|---|---|---|---|---|
| winding: length of a passage by the straight distance | 1.12 to 1.54 | 1.10 to 1.18 | 1.11 to 1.23 | 8 of 9 |
| ways at a crossing, dead ends counted as one | 1.75 to 2.57 | 1.53 to 1.91 | 1.76 to 1.97 | 9 of 9 |
| loops (Howard's alpha) | 0 to 15.6 % | 0 to 4.9 % | 0 to 2.2 % | 9 of 9 |
| how much lengths between crossings differ (standard deviation by mean) | 90 to 256 % | 60 to 96 % | 102 to 119 % | 9 of 9 |
| length between crossings | 8 to 332 m | 59 to 97 blocks | 41 to 51 blocks | 9 of 9 |
| spread of directions (1 = all alike) | 0.75 to 1.00 | 0.94 to 0.99 | 0.91 to 0.97 | 9 of 9 |
| crossings beside crossings (correlation) | -0.56 to -0.15 | -0.52 to -0.05 | -0.49 to -0.28 | 9 of 9 |
| width by height, mean | 0.25 to 2.77 | 1.30 | 1.41 | 1 of 1 |
| radius, median | 0.4 to 4.8 m | 2.6 blocks | 2.6 blocks | 1 of 1 |

Side passages and bends were partly fitted to these studies, so the table alone proves little. The fair test is this: the 31 caves were split
into two halves by alphabet, the numbers chosen on the first, and the second looked at once. There a network's largest cave stands
against single surveyed caves:

| largest cave of each of nine regions | second half of the real caves (15) | here | within |
|---|---|---|---|
| how much lengths between crossings differ | 90 to 177 %, median 127 % | 90 to 142 %, median 104 % | 8 of 9 |
| **winding** | 1.15 to 1.43, median 1.36 | 1.10 to 1.20, median 1.14 | **4 of 9** |

(Both halves had been seen before the split, so nobody was blind to them.) **Passages still run too straight**: the way
is 14 % longer than the straight line, in real caves 36 %. They are also wider than most: half of the real caves have a median radius below 1.2 m. A network here covers a whole
region and falls into many separate caves (29 and 32 in the two largest). No study that was open to read gives the share of dry and flooded passages.

Winding to correlation: Collon and others 2017, *Geomorphology* 283 (31 to 34 caves, corrected author copy of 2021). Width and
radius: Frantz and others 2021, *Geomorphology* 377 (49 caves), here from the dug blocks of one region.

## Notes and limitations

- **No passage crosses the edge of a cell of the river network**, every 7.68 km. Inside a cell, passages go from region to region.
- **No river sinks into a cave.** Shafts and sinks are dry.
- **No springs in the walls.** The game puts single blocks of flowing water and lava into the walls of caves; these caves have none.
  Lava is found in the game's underground lava lakes, at the same depths as before ([[Terrain and Scales]]).
- **The biome *Lava Tubes* has no caves of its own** in such a world, only its tubes at the surface.
- **Flooded caves have no way through to the river.** In nature many end in a spring in the river bed.
- **Low coasts have only flooded caves.** Where the land lies a few blocks above the sea, no passage finds a dry level, and none opens
  to the air.
- **Some dips along a bed are full to the roof**, and the way goes on under water. The search for passages avoids them, but not always.
- **Spaces under fallen blocks, lava tubes and sea caves** are planned, not made. Clefts follow joints alone: the rock of today's worlds
  has no faults yet.
- **No cleft comes nearer than 28 blocks to the edge of a region**, and none is made where the hillside is gentle.
- The water in a network stands at one level. It does not flow.
- How fast water passes each kind of rock, how many passages there are and how wide they are was chosen by eye, not measured.
- The method is that of stochastic karst simulation (Borghi, Renard and Jenni 2012), known here from its published abstract and
  summaries only.
