# Wind Hazards

Strong wind slows you down, pushes you and what is around you, and stings unprotected eyes when it carries rain, snow,
sand or dust. Everything follows the **felt** wind at you: the open-air wind after terrain shelter, channelling, height,
walls, roofs and indoor draughts (see [Weather and Climate](Weather-and-Climate.md#wind-where-you-stand)), with its
gusts. A wall, a forest or a room is shelter. Every hazard caps the wind at **38 m/s** (137 km/h), so a freak ridge-top
gust is a firm storm, not a launch.

## Movement

| Beaufort | Wind (m/s) | Into the wind | With it | Standing creep | Drift per jump | Boat drift |
|---|---|---|---|---|---|---|
| 6 | 12.3 | −4 % | +1 % | none | 0.05 blocks | none |
| 7 | 15.5 | −12 % | +2 % | none | 0.12 blocks | 0.5 blocks/s |
| 8 (gale) | 19.0 | −21 % | +4 % | 0.06 blocks/s | 0.19 blocks | 0.8 blocks/s |
| 10 | 26.5 | −44 % | +8 % | 0.40 blocks/s | 0.36 blocks | 1.6 blocks/s |
| 12 | 34.0 | −65 % | +12 % | 0.86 blocks/s | 0.59 blocks | 1.8 blocks/s |

- Speed changes only with the part of the wind along your movement; a crosswind instead pushes you sideways.
- In the air (jumping, falling) the wind pulls you toward its own speed: up to about 2 blocks/s of drift in a storm.
- Sneaking braces you (a third of the push) and vanilla's ledge check still stops you being blown off an edge.
- On ice the drift is at most twice that on normal ground.
- Elytra: a sideways drift of at most about 5 blocks/s in a storm (cruise is about 30 blocks/s).
- None in water or lava, on ladders, while riding, in creative flight, in creative or spectator.

**Mobs** out under the sky (open sky full, under leaves half, under a roof or in a cave nothing) drift in storms
near players: every second the server lists the players whose open-air gusts reach 17 m/s, and mobs within 64 blocks
of them re-read their wind every 2 s. Small animals drift more (factor 0.75 for chickens and rabbits, 0.25 for horses,
golems and ravagers); leashed mobs a third; bees, parrots and bats are blown about like a jumping player; bosses never.
Unridden boats drift on open water. Dropped items blow about from Beaufort 9 when `wind_hazards.items=on`.

**No rubber-banding.** The wind is applied only by the side that simulates an entity: your client moves you and the
boat or horse you steer (with the wind and gusts it already shows on the weather display, scaled by the strength the
server sends), the server moves mobs and items. No velocity packets are sent; your movement reaches the server as
ordinary movement, a few hundredths of a block per tick, far inside its checks. A client without the mod, or this mod
on a server without it, gets no wind movement.

## Eyes

Sources, each 0..1, combined as 1 − Π(1 − P):

| Source | When |
|---|---|
| Driving rain | rain (sleet, hail) of up to 6 mm/h, from 7 to 16 m/s |
| Falling snow | snowfall up to 2 mm/h (water), from 5 to 12 m/s |
| Blowing snow | **no precipitation needed**: the weather's blowing snow, or a dry snow cover (below −1 °C) upwind and the wind above its lifting threshold (about 8 m/s at −10 °C) |
| Sand | **no precipitation needed**: dry sand upwind (block tag `#terrain-diffusion-mc:wind_sand`), from 6.5 to 12 m/s; deserts and badlands count at least half sand |
| Dust | dry bare soil, farmland, paths, terracotta and gravel upwind (`#terrain-diffusion-mc:wind_dust`), from 9 to 16 m/s |

The ground upwind is sampled 4 columns a tick in a ±50° sector 4–48 blocks upwind, eased over about 3 s; wet ground
(rain, soil wetness) stops sand and dust.

**Facing**: into the wind counts 1, side-on 0.4, back to it 0.2; looking down (45°–80°) shields the eyes (×0.6).

**Head protection** (`eyes` in the clothing table, head slot): bare 0, chainmail 0.2, leather 0.3, iron, gold, copper,
diamond and netherite helmets 0.5, turtle shell 0.6, mob heads 0.8, carved pumpkin 0.85; other mods' items named
goggles or visor 1, mask or respirator 0.8, an unknown hood or hat 0.35, any other head piece 0.4; the item tag
`#terrain-diffusion-mc:wind_goggles` 1. Change it in `config/terrain-diffusion-mc-body.json` with `"eyes": 0..1`.

Sting = sources × facing × (1 − protection) × 1.2 for grit, eased up in 0.4 s and down in 1.5 s. Examples at a gale
(19 m/s), facing into the wind, bare head / iron helmet: driving rain 4 mm/h 67 % / 33 %, blowing snow on a full snow
cover 100 % / 50 %, a dry desert 100 % / 60 %, wet sand 12 % / 6 %. Back to the wind: a fifth of that.

**On screen** (GUI layers, so the same with and without shader packs): a haze tinted by what blows (sand, red sand,
dust, snow, rain), a watery vignette with streaked edges, squinting lids from the top and bottom, rain streaks, snow
flakes or fast grit flying across the view or out from its centre when you face the wind, a short blink and a small
flinch of the view at a sharp gust. Only in first person.

## Settings, gamerule and commands

Server (`config/terrain-diffusion-mc.properties`):

| Key | Default | |
|---|---|---|
| `wind_hazards.movement` | on | players and the vehicles they steer |
| `wind_hazards.movement_strength` | 1.0 | 0..2, scales all wind movement |
| `wind_hazards.mobs` | on | mobs and unridden boats |
| `wind_hazards.items` | off | dropped items |
| `wind_hazards.elytra` | on | elytra drift |

The gamerule `terrain-diffusion-mc:wind_hazards` (default true) switches movement and mob drift off per world.

Client (Terrain Diffusion settings, Weather Display page): **Wind in the eyes** full / reduced (half as strong,
steady, nothing moves) / off, and **Wind in the eyes strength** 0–150 %. Vanilla's Distortion Effects also scales the
moving parts; F1 hides everything.

- `/td-weather hazard`: the felt wind and its Beaufort number, the movement numbers, mob drift, each source of blowing
  material and the ground upwind, your eye protection and the sting facing into the wind, side-on and back to it.
- `/td-weather hazard test <m/s> [fromDeg] [seconds]` (operators): forces a felt wind on you (default from the west for
  120 s), for movement, eyes and mob drift in calm weather; `/td-weather hazard test clear` ends it.
- `/td-body` adds one line: the Beaufort number, whether your eyes are protected and the sting facing in.
