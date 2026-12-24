# Grass and Leaves

Short grass on every grass block, and trees whose leaves stick out of the leaf blocks. Both are **drawn only**:
extra faces in the blocks' own models, made on your computer while the world is built for display. No block is
placed, so there is nothing to touch, break or collect, no outline and no collision; nothing changes in the world,
in the save or on a server. It works on every grass block and leaf block of every world, whoever placed it.

Contents:
- [What you see](#what-you-see)
- [Settings](#settings)
- [Resource packs](#resource-packs)
- [Wind and shader packs](#wind-and-shader-packs)
- [Distance](#distance)
- [What it costs](#what-it-costs)
- [How it works](#how-it-works)

## What you see

| Block | What grows on it |
|---|---|
| Grass block | Dense blades up to about half a block high, in patches of taller and shorter grass, tinted by the biome like the block |
| Grass block, podzol or mycelium under 1 layer of snow | Frosted stalks standing out of the snow. Deeper snow covers them |
| Podzol | Few, uneven shoots |
| Mycelium, crimson and warped nylium | Low threads |
| Moss block, pale moss block | A low, dense cushion |
| Leaves (every block in the `leaves` tag) | Ragged tufts of the block's own leaves on every leaf block that shows, leaning out of its open sides |

Flowering azaleas and leaves with flowers (window boxes, garden hedges) lose their flowers in the cold months and get
them back in spring, a few at a time, when the season's mean temperature passes about 10 °C. Where no month is cold
they flower all year. Only the picture changes, the blocks stay.

Grass grows where the block above is air, a plant, a torch or another block without collision. Water, slabs and
carpets keep it away. Where the ground drops, blades hang over the edge and hide its straight line. The place,
heading, height and lean of every blade card come from the block's position, so they are the same each time.

Blades take the smooth light and the corner shading of the block's top face, so they are as bright as the ground
they stand on.

## Settings

**Terrain Diffusion Settings → Grass and Leaves**. Changes show at once; the world around you is built again, no
restart is needed.

| Setting | Values | Default | Notes |
|---|---|---|---|
| Short Grass | on / off | on | |
| Density | 25 % to 250 % in steps of 25 % | 100 % | 100 % is 6 cards of blades on a block |
| Height | 40 % to 200 % in steps of 10 % | 100 % | 100 % is up to about half a block |
| Shaggy Leaves | on / off | on | Needs *See-Through Leaves* in the video settings |
| Leaf Density | 25 % to 200 % in steps of 25 % | 100 % | 100 % is 4 tufts on a leaf block that shows |
| Distance | 2 to 32 chunks | 8 chunks | See [Distance](#distance) |

In the settings file these are `short_grass`, `short_grass_density`, `short_grass_height`, `shaggy_leaves`,
`shaggy_leaves_density` and `foliage_detail_distance` (see [[All Settings]]).

## Resource packs

The blades and tufts are painted from the resource pack in use, each time the game loads its resources: every blade
is cut out of the pack's own grass block top, every tuft out of its own leaf texture. Any resolution works. Finer
packs get slimmer, tapering blades; textures finer than 128 pixels are halved first, to save memory. Of an animated
texture the first picture is used. A pack that draws the top of the grass block with a texture of its own under
another name gets blades in that texture's mean colour.

Leaf textures are found by name: any texture in a `textures/block` folder with `leaves`, `frond`, `needles` or
`foliage` in its name, of the game, of a pack or of another mod. Leaves with other textures get smaller cards with
the plain leaf texture.

## Wind and shader packs

With Iris, blades carry the block number of short grass, so shader packs treat them as that plant: in patched Photon
and in the mod's standalone pack their tips sway with the real wind while their roots stay on the ground, and they
are lit as plants. Leaf tufts carry the number of their leaf block and sway with it. Without a shader pack nothing
sways, as in the game itself.

## Distance

Grass and tufts are drawn at full density to a third of the distance set, then thin out in eight steps, down to an
eighth at its end, where a blade is a pixel or two high. As you move, the chunk sections whose step has changed are
built again, at most 24 a tick, on the threads that build sections anyway. Distant Horizons and Voxy need nothing:
their terrain starts far beyond and has the colours of the plain blocks.

## What it costs

Measured in the game (26.2, its own renderer, one thread, default settings) on a plains island: 282 chunk sections with
blocks in them, 69 of which have grass or leaves that show.

| | Off | On |
|---|---|---|
| Corner points in a section that has grass or leaves to show | 2,440 | 4,490 |
| Corner points in all sections | 525,700 | 667,400 |
| Time to build a section, mean of all | 0.85 ms | 0.88 ms |

That is about 0.15 ms more for each section that has some, on the threads that build sections, and about 57 KB of
graphics memory for each (28 bytes a corner point; Sodium packs them into about 20). A block of open grass has 6 to 7
more faces, a leaf block that shows has 4. Sections farther away have fewer (see [Distance](#distance)).

The time to draw a frame depends on the graphics card and has only been measured without one, where the processor draws
every pixel: 118 ms without and 210 ms with grass and leaves in the game's own renderer, 105 and 167 ms with Sodium.
To save time, lower *Distance* first, then *Density*.

## How it works

- **Textures:** a source of the block atlas (`assets/minecraft/atlases/blocks.json`, type
  `terrain-diffusion-mc:foliage_detail`) paints three pictures of blades for each kind of ground, two of tall
  stalks for ground under snow, and two of tufts for each leaf texture.
- **Shape:** each card faces one way only. Their headings go around the compass, so from every side about half of
  them show, and not the same ones: as full as crossed plants drawn from both sides, at half the faces.
- **Models:** the models of the ground blocks and of all leaves are wrapped through Fabric's model loading interface
  and hand their faces to Fabric's renderer interface, which the game's own renderer and Sodium both have.
- **Ground surface:** the height and slope of the ground under a blade come from one place
  (`client/foliage/GroundSurface`), today the flat top of the block.
