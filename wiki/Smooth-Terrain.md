# Smooth Terrain

Natural ground as one rounded surface in place of steps: hills roll, cliffs run through as planes, caves have round
mouths. Built blocks stay cubes and join the ground without a gap. If you like, everything also **walks, rolls and
lands on that surface**: up a slope without jumping, and standing still on it.

No block is changed. The surface is worked out from the blocks around it, so it works in every world, whoever made
it, and switching it off leaves nothing behind.

Contents:
- [Settings](#settings)
- [What is rounded](#what-is-rounded)
- [Walking on it](#walking-on-it)
- [Changing what is rounded](#changing-what-is-rounded)
- [Servers](#servers)
- [Other mods](#other-mods)
- [What it costs](#what-it-costs)
- [How it works](#how-it-works)
- [For other parts of the mod](#for-other-parts-of-the-mod)

## Settings

**Terrain Diffusion Settings → Grass and Leaves → Smooth terrain**. The world around you is built again, no restart is
needed.

| Setting | Values | Default | In the settings file |
|---|---|---|---|
| Smooth Terrain | Off, Only drawn, Drawn and walked on | Off | `smooth_terrain` |
| Round Crowns | on / off | on | `smooth_leaves` |
| Ragged Borders | on / off | on | `smooth_borders` |

*Only drawn* leaves collision as in the game: you walk on the blocks, at most half a block above or below what you see.

## What is rounded

| Blocks | How |
|---|---|
| Soil, sand, gravel, clay, snow, mud, moss, trodden paths, white and black concrete powder (the mod's white and black sand) | Flow: a step of one block becomes a slope about six blocks long |
| Natural stone, ores, sandstone, terracotta of the badlands, ice | Keep their edges: ledges and boulders get a bevel. Walls run through as planes, whatever the steps behind them |
| Leaves | Crowns with round edges, of about the size they had (drawn only; walked on as blocks). The picture of the leaves stays upright |
| Sandstone, terracotta, packed ice, snow blocks, packed mud | Both: ground where they belong to something at least three blocks thick, cubes in walls, floors and pillars |
| Cobblestone, mossy cobblestone | Both: ground in scree, stream beds and moraines, where other ground is mixed in, and as a stone that lies alone; cubes in walls, pillars and floors above the ground |
| Everything else that is built: planks, bricks, polished stone, slabs (laid double too), doors, chests, farmland | Cubes, as before |

- Turf holds on slopes up to about 60 degrees. Steeper faces show the soil, with a ragged edge between the two, and
  where only a skin of soil lies on a wall of rock, the rock. In a hole you dig the walls are soil too.
- *Ragged Borders*: where two kinds of ground meet, one reaches over the other in small teeth along the pixels of the texture: grass over
  sand, sand over soil, all of them over rock. The pictures are those of your resource pack.
- A shore slopes into the water in its last block, and the water ends on that slope. A strip of land one block wide keeps
  a low edge instead, or it would go under.
- **Rocks stay angular.** Single boulders and columns of rock lose a quarter of a block at their edges and no more, so a
  rock one or two blocks wide still looks like a block. Where the ground meets it, it runs up to the rock without a gap.
- **Leaves** move a third of a block at most, a single block of them an eighth, so bushes and small crowns do not shrink away.
- What stands on the ground is told in [Things on a slope](#things-on-a-slope).
- Outline, breaking cracks and aiming follow the surface. Digging and placing work on blocks as always.
- Tunnels and caves stay passable: a gap one block wide is never narrowed, a passage two blocks high keeps its height, and in a
  narrow winding cave the walls lean in by three sixteenths of a block at most. Who appears in a leaning wall is pushed out of it.
  Under leaves and fences that hang two blocks over the ground it does not rise either.

### Things on a slope

| What | On a slope |
|---|---|
| Plants, saplings, torches, short grass, the mod's pebbles, sticks and driftwood | Stand on the surface and follow it along their width |
| Snow layers, carpets, moss carpets, leaf litter, petals | Lie on it. Deep snow follows the slope too, also where it is more than a block deep; between two depths it runs over evenly, on level ground too. Even snow on level ground stays as the game draws it |
| Vines, lichen, fire, torches on a wall, hanging roots | Follow the ground they cling to, and are aimed at there |
| Everything with a body: fences, gates, walls, doors, beds, chests, lanterns, bells, farmland with its crops, slabs, stairs | Keep the ground under them level. They stand as on cubes, on a small level place in the slope |
| Rails, redstone, levers, pressure plates, signs, banners, portals | The same |
| Cactus, bamboo, pumpkins, melons, trunks of the game's own trees, giant mushrooms | The same. A dense bamboo forest therefore keeps its steps |
| Item frames and paintings on a natural wall | Hang where the block's side was: up to half a block before the wall or in it. Hang them on built walls |

**Raw stone, dirt, gravel, sand and white or black concrete powder that you place are rounded too**, since a placed block cannot be told from a natural
one. Build with cobblestone, bricks, planks or polished stone, or [take blocks out of the
list](#changing-what-is-rounded). To keep thin walls of raw stone as cubes, add it to `smooth_thick`.

**Roads.** A single layer of cobblestone, stone or sandstone laid into the ground cannot be told from natural stones, so
on a slope it is rounded with the ground. To keep paving on the block grid, lay it as double slabs: they look the same
as the full block and always stay cubes. Bricks, stone bricks and everything polished do too. Trodden paths, gravel and
coarse dirt follow the slope.

## Walking on it

With *Drawn and walked on*, players, animals, monsters, items, boats, minecarts and arrows meet the surface itself.

- Slopes up to about 60 degrees are walked up without jumping, and so are single steps of one block and slopes of rock
  up to about 50 degrees, which keep their steps. Steeper ground and steps of two blocks are walls. Animals and monsters jump where such a wall holds them up on their way.
- Nothing slides: standing on a slope means standing still.
- Going downhill you stay on the ground and do not hop from step to step.
- Falling sand and pistons still use blocks, because they must come to rest on the grid. Path finding does too; its
  floor is at most half a block off.

## Known limits of this first version

- **Small natural patches of building-like ground stay cubes.** Sandstone, terracotta, packed mud and
  cobblestone are rounded only where they belong to thick ground, because a small patch looks the same as something you
  built. On a coast we counted, that was about one surface block in 1100, most often small outcrops of sandstone and
  red sandstone. There you still jump. A looser rule would round the feet of your sandstone walls.
- **Ground that touches a fence, a wall or another built block keeps its cube corners there**, so a step beside a fence
  has to be jumped as before.
- **Endermen in low caves and wide animals in narrow holes can stay in the rock.** Mobs appear where they fit in between the
  blocks. Who then reaches into a leaning wall is pushed to the nearest free place. In dense caves 3 to 4% of the places where
  an enderman can appear have none within a block, because the way is too low for him, and 1% of those for an animal as wide as a pig, in
  holes one block wide. They take no harm.
- **Hanging bats** can hang partly in the rock: they hold on to the underside of the block above them, not to the smooth roof.
- **Shader packs and far terrain mods**: see [Other mods](#other-mods) for what was tried and what was not.

## Changing what is rounded

Block tags, so any data pack can change them (`data/terrain-diffusion-mc/tags/block/`):

| Tag | Meaning |
|---|---|
| `smooth_ground` | Rounded. Holds `smooth_rock` too |
| `smooth_rock` | Rounded, but keeps its edges |
| `smooth_thick` | Of these, what is rounded only as part of a mass three blocks thick each way, or lying on natural ground |
| `smooth_mixed` | Of these, what has to have other ground in that mass |
| `smooth_soft` | Drawn with the ground, but nothing stands on it (powder snow) |
| `smooth_beside` | Blocks next to the ground that do not hold it to the grid |
| `smooth_level` | Blocks that hold the ground under them level, though they are no full cubes (rails, doors, beds) |
| `smooth_leaves` | Crowns |

A corner of the ground that touches any other block with a shape stays on the grid; that is why walls and fences stand
flush.

## Servers

Collision is decided by both sides together. The server tells the game when a player joins, and the player walks on the
surface only if the server has it switched on and the player has chosen *Drawn and walked on*. In every other case the
player walks on blocks and can still have the surface drawn, also on servers without this mod.

On a dedicated server the switch is `terrain.smooth` in `config/terrain-diffusion-mc.properties` (`solid` or `off`,
default `off`). In single player the game's own setting is used.

## Other mods

- **Sodium**: works, seen with version 0.9.2: hills, a beach and a river bank without holes.
- **Iris** and shader packs: Iris was running beside it, but no shader pack has been tried yet.
- **Lithium**: two of its options replace the parts of the game this needs (`mixin.entity.collisions.movement` and
  `mixin.entity.collisions.intersection`). They are switched off, and the log says so once.
- **Distant Horizons** and **Voxy**: not tried yet. They draw the far terrain as blocks, so by the way the surface is
  made the two should lie at most half a block apart where they meet.

## What it costs

Measured without a graphics card, in the game over 137 sections of a wooded coast (fastest of ten rounds, game's own
renderer, other programs running beside it):

| | Building a section | Graphics memory for the 137 sections |
|---|---|---|
| Cubes | 1.43 ms | 9.9 MB |
| Smooth | 1.73 ms (1.21 times) | 10.2 MB (+3%) |
| Smooth with *Ragged Borders* | 1.89 ms (1.32 times) | 12.3 MB (+24%) |
| Cubes with [short grass and shaggy leaves](Grass-and-Leaves.md) | 1.61 ms | 12.9 MB |
| Smooth with *Ragged Borders*, short grass and shaggy leaves | 2.13 ms (1.32 times the cubes with grass) | 15.0 MB (+16%) |

- **Narrow caves:** keeping them passable makes a section 1 to 2% slower around caves, 3% where they are densest (measured
  with another game and a computation running beside it, fastest of 16 rounds).
- **Drawing:** the smooth surface has as many faces as the cubes had; the borders add about a fifth where the ground is made of many
  kinds of blocks. The effect on frames per second has not been measured on a real graphics card.
- **Walking:** 200 animals on the move cost about 1 ms more in each tick of 50 ms on slopes, on level ground about
  0.1 ms (measured in single player, other programs running beside it).
- Switched off, the game builds the ground as before.

## How it works

- **The surface:** the blocks count as full or empty, and that field is blurred over three blocks to each side. Every
  corner of the block grid that lies on the ground moves straight to where the blurred field is one half, by at most
  half a block along each axis. Each face of a block is then drawn between its four moved corners. So one face stays
  one face: textures, tint and resource packs work as before, there are no more faces than with cubes (except on tops
  that other ground reaches over), and no face can cross another.
- **Rock** is blurred less and moves a quarter of a block at most, except on walls.
- **Light:** the shade of a slope comes from the smooth surface and runs evenly across the faces. Hollows are darker, tunnels
  only where floor, walls and ceiling meet.
- **Collision** is worked out against the surface itself, not against small boxes. Ground whose corners have not moved
  keeps the game's own collision.
- **Server and client** use whole numbers and nothing but the blocks within three blocks' reach, so both get the same
  surface.

## For other parts of the mod

`SmoothGround.height(level, x, y, z)` gives the height of the ground nearest to `y` (within two blocks; not a number
if there is none), `SmoothGround.normal(level, x, y, z, out)` which way it faces. Both only read, work on the server
and the client, and give the tops of the blocks when smooth terrain is off.
