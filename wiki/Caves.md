# Caves

How Terrain Diffusion makes caves that water has shaped: where they are, how they hang together, and what is simplified.

> **Not in any world yet.** This page describes the engine as it stands. Until it is switched on, worlds have the game's own
> carved caves (see [[Terrain and Scales]]).

Contents:
- [Where there are caves](#where-there-are-caves)
- [How a network is made](#how-a-network-is-made)
- [Ways in](#ways-in)
- [How many, and how many there are in nature](#how-many-and-how-many-there-are-in-nature)
- [Notes and limitations](#notes-and-limitations)

Related pages: [[Geology]] · [[Rivers and Lakes]] · [[Terrain and Scales]]

---

## Where there are caves

Water dissolves limestone, dolomite, chalk, marble, gypsum and salt. Only there does it make long passages, and only where it
can get out again: at a river, a lake, the sea, or on a hillside that cuts the bed. Beds of such rock lie between others in most
[provinces](Geology.md#geological-provinces), so caves are not limited to limestone country.

A region (about 1,000 blocks across) whose water has no way out has no caves of this kind.

## How a network is made

1. **Springs.** The water of a region comes out at the lowest river, lake or shore that soluble rock reaches. A region without
   one drains into a neighbour that is nearer to a spring. Where neither is to be had, it comes out on a hillside, at the
   lowest place where one cuts a soluble bed.
2. **Passages.** Water that sinks takes the easiest way to the spring: along the base of a bed, along joints and faults, and
   through passages that are there already. It is worked out by fast marching, the inlets in several generations, so that
   branches join into larger passages downstream.
3. **Levels.** Rivers cut down, and the caves follow. Up to five older levels lie dry above the water, each with its old springs
   on the hillsides, joined by shafts and steep canyons in which water only ever fell.
4. **Rock that does not dissolve** holds the water up. Only narrow cracks cross it, more easily along a fault.

The caves of a cell of the river network (7.68 km) follow from the seed and the place alone, so they are the same whichever
chunk is made first.

## Ways in

Old springs are mouths on hillsides, wide enough to walk in. Here and there a hillside has cut into an old passage. Where rock
that dissolves reaches the surface, open shafts lead down.

## How many, and how many there are in nature

There is more passage here than in nature, on purpose: a cave that nobody finds is no use to a player.

| | passage under a square kilometre |
|---|---|
| Ox Bel Ha, Mexico, one of the longest under-water systems of the world: over 270 km under over 52 km² ([arXiv 2506.09832](https://arxiv.org/abs/2506.09832)) | about 5 km |
| Here, thick limestone (made-up land), "many" | 42 to 52 km |
| Here, thick limestone (made-up land), "as in nature" | 6 to 7 km |
| Here, twelve pieces of real ground with today's rock of five provinces, "many" / "as in nature", on average | 6 km / 1 km |

(For our own figures a square kilometre is a million blocks.)

One number decides how much of a network is made. It is 1 for "many", the normal case, and 0.1 for "as in nature". There is no
setting for it yet.

A cave's own measures count one block as one metre at every scale, as houses and trees do: at 3.75 m a block most real passages
would be thinner than a block. Rock layers, hills and rivers keep their real metres.

## Notes and limitations

- **No passage crosses the edge of a cell of the river network**, every 7.68 km. Inside a cell, passages go from region to region.
- **No river sinks into a cave.** Shafts and sinks are dry.
- **Flat limestone land has no caves.** A network begins where the ground stands at least 16 blocks over the river within 80
  blocks of it. In nature the caves of such plains lie under the rivers, full of water.
- The water in a network stands at one level. It does not flow.
- How fast water passes each kind of rock, how many passages there are and how wide they are was chosen by eye, not measured.
- The method is that of stochastic karst simulation (Borghi, Renard and Jenni 2012), known here from its published abstract and
  summaries only.
