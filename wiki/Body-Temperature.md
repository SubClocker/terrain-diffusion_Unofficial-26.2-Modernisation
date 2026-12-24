# Body Temperature

In a Terrain Diffusion world, **players have a body temperature**. The weather is not only a number on the HUD: what it *feels like* where you stand depends on the wind at you, the sun or shade, the sky, wet clothes, water and fires nearby, and your **core temperature** follows that over minutes. A meter above the hearts shows it, and `/td-body` explains it.

Being too cold or too hot has **effects** in named stages (see [Effects](#effects)). Everything here comes from the mod's code: the `body` package, with the clothing and radiant-heat table in `terrain-diffusion-mc-body.json`. For the air itself see [[Weather and Climate]]; for rooms see [[Indoor Temperature]].

**Contents**
- [At a glance](#at-a-glance)
- [Feels like](#feels-like)
- [Clothing](#clothing)
- [The body](#the-body)
- [Wetness](#wetness)
- [The meter and /td-body](#the-meter-and-td-body)
- [Effects](#effects)
- [Examples](#examples)
- [Settings, gamerule and config](#settings-gamerule-and-config)
- [Changing the clothing table](#changing-the-clothing-table)
- [Limitations](#limitations)

---

## At a glance

- The server samples each player **once a second**: the air temperature and humidity of the weather (the room's temperature indoors), the wind at you, the sun, sky and ground, heat sources within 8 blocks, rain and snow, water, armour, activity and food.
- From that it works out a **felt temperature** ("feels like", a display index) and steps a **core temperature** (the body model). The server is authoritative; the client only displays.
- The body runs on **real time × `body.time_scale`** (default 6: one real minute is six physiological minutes). It never follows the game clock, so sleeping or `/time set` does not jump it. On the game clock (one game minute is 0.83 real seconds) the body would react almost at once.
- Core 37 °C is normal. Below 35 °C is hypothermia, below 32 °C severe; above 38.5 °C is heat stress, above 40 °C heat stroke.
- Creative, spectator and invulnerable players are immune: their core goes back to 37 °C and the meter hides.

## Feels like

The felt temperature uses published formulas on the same inputs as the body:

1. **Operative temperature**: the air temperature and the **mean radiant temperature** combined by how much heat goes by convection and by radiation. The radiant part is the standing-person method (VDI 3787 / Kántor & Unger): the sun's beam (a short ray toward the sun: leaves let 30 % through, glass 85 %, water 50 %), diffuse sky light, light reflected by the ground (snow 0.8, sand 0.4), the long-wave sky (colder on clear nights), the ground (sun-warmed by day, cooled at night, at most 0 °C on snow) and **heat sources**.
2. **Wind chill** (Environment Canada / NWS 2001) below 10 °C and the **apparent temperature** (Steadman / Australian BoM, with humidity) above 20 °C, blended in between. The wind is the wind at you: the open-air wind times the shelter of roofs, walls and terrain (or a room's draught), less your own motion. The wind is not steady: what counts is the mean strength of wind and gusts less your motion, so running with the wind at its own speed still leaves the gusts of the place. (The gusts across the wind are taken as 0.8 of those along it, up and down as 0.5; both shares are general knowledge, no source was opened for them.)
3. **Wet clothes** feel colder (evaporation, less with more clothing), and **water** feels like 36 − 1.7 × (36 − water temperature): 15 °C water feels about 0 °C, 25 °C water about 17 °C.

**Heat sources** radiate by their flame or surface temperature, emissivity and area and by distance, only with a line of sight (opaque blocks stop it, glass lets 40 % through): lava (1150 °C), fire and campfires (800 °C), soul fire (600 °C), lit furnaces, smokers and blast furnaces (their door), magma, torches, lanterns and candles (a little, close up). A campfire 2 m away on a −10 °C night gives about 1250 W/m² on the side facing it: you feel about 11 °C instead of −15 °C. Other mods' blocks that heat rooms in the [[Indoor Temperature]] table radiate too.

Outside the overworld: the Nether's air counts as 38 °C (dry), the End's as 5 °C; lava still radiates.

## Clothing

Base clothes are **0.5 clo**. Each armour piece adds its own values:

| Material | clo (head / chest / legs / feet) | Windproof | Conducts cold | Notes |
|---|---|---|---|---|
| Leather | 0.10 / 0.45 / 0.30 / 0.10 | 0.6 | no | warm: full leather is 1.45 clo, a light winter outfit; dyed leather absorbs sun by its colour |
| Chainmail | 0.02 / 0.10 / 0.06 / 0.02 | 0.05 | 0.5 | breezy |
| Copper | 0.03 / 0.10 / 0.07 / 0.03 | 0.4 | 0.6 | |
| Iron | 0.04 / 0.12 / 0.08 / 0.04 | 0.5 | 0.6 | |
| Gold | 0.03 / 0.10 / 0.07 / 0.03 | 0.5 | 0.7 | reflects sun |
| Diamond | 0.05 / 0.15 / 0.10 / 0.05 | 0.6 | 0.3 | |
| Netherite | 0.06 / 0.18 / 0.12 / 0.06 | 0.7 | 0.4 | dark: absorbs sun |
| Turtle shell | 0.04 (head) | 0.5 | 0.1 | |
| Elytra | 0.05 (chest) | 0.3 | no | |
| Unknown armour | 0.04 / 0.12 / 0.08 / 0.04 | 0.4 | 0.3 | |

- **Metal in the cold**: a piece's insulation falls by its conduction share times how cold it is (none at 10 °C, all of it at −20 °C).
- **Wet clothes** lose insulation: base clothes up to half, leather up to 35 %, metal less.
- **Wind and walking** pump air through clothing (ISO 9920): the windproof share of the outfit keeps its insulation.
- Each piece also has moisture permeability (how well sweat gets out), rain shedding and sun absorption.
- A carved pumpkin or a mob head on your head adds 0.08 clo.

## The body

One core temperature with the skin solved each step, after the ISO 7730 / Gagge two-node model:

- **Heat made** by activity: sleeping 0.9 MET, idle 1.2, sneaking 1.8, riding 1.5, rowing 3.5, gliding 1.6, walking 3, climbing 5, swimming 6 (treading water 2), sprinting 7; +1.5 while swinging or mining (smoothed over 5 s). Hungry (food ≤ 6) makes 10 % less heat and shivers half as much; starving 20 % less and a quarter. Some saturation adds 10 %.
- **Shivering** up to 2.5 MET when the core and skin are cold; it fades below 32 °C.
- **Skin blood flow** opens when warm and closes when cold; **sweating** starts above 37 °C and evaporates as far as the air and clothing let it (humid air, impermeable armour: less).
- **Heat lost** by convection and radiation through the clothing, by evaporation from the skin and by breathing. In water the body loses heat about 20 times faster, and limbs insulate less.
- The core changes by the net heat over the body's heat capacity (75 kg).

One constant differs from Gagge's: the lowest tissue conductance is 9 W/m²K instead of 5.28, because with the original value a naked body in a blizzard never cooled.

## Wetness

Wetness (0 to 100 %) is kept per player:
- **Rain** soaks an exposed player (under open sky at their column) in about 10 physiological minutes at 8 mm/h, less with armour that sheds rain (leather and metal shed up to 70 % together); snow wets at 30 % of rain's rate, sleet 80 %, hail 50 %.
- **Water** sets it to how deep you are; powder snow wets you slowly.
- Sweat that cannot evaporate adds to it; it **dries** by evaporation, faster in wind, dry air and near fires. Fully wet at 20 °C and 50 % humidity in still air dries in about an hour (physiological), 11 real minutes.

## The meter and /td-body

- **The meter** lies above the hearts (and the armour row): a bulb in the colour of the state, a tube filled from 31 to 42 °C in colours from cold blue through white at 37 °C to hot red, tick marks at 32, 35, 37, 38.5 and 40 °C, and a chevron for the trend (two when it changes by 0.5 °C a minute or more). Below 32 or above 40 °C the bulb pulses. "Bar + number" also writes the core temperature.
- **The weather display** adds "· feels −14°C" after the temperature when the felt temperature differs by a degree or more. The number follows with about half a minute's delay, so it does not jump with every turn. The delay is for changes, not for beginnings: on joining, after a teleport or a respawn, in another dimension, after a night slept away or a clock set by command, and when the weather's simulation takes over some seconds after a world is opened, it shows the new value at once and follows it closely for five seconds. The body itself always works with the true value, which `/td-body` prints.
- **`/td-body`** prints the core and skin, the trend and when the next threshold is reached at this rate; what it feels like and why (air or room, mean radiant and operative temperature, the wind at you as open wind × shelter and your motion, humidity); the sun, sky and the strongest heat sources; each clothing piece with its wet and cold factors; wetness and rain; the heat made and lost in watts. `/td-body <player>` (operators), `/td-body reset [player]` (37 °C, dry) and `/td-body set <core> [player]` are for testing.

## Effects

What the core temperature does, in **stages**. A stage is left only 0.15 °C past its edge, so labels do not flicker. The stage shows as an icon and a word to the right of the meter ("Shivering", "Mild hypothermia", "Hypothermia", "Severe hypothermia", "Freezing!", "Heat stress", "Heat exhaustion", "Heat stroke", "Overheating!"), and on entering a worse stage the action bar gives a one-line hint. The server applies everything; the penalties are attribute modifiers with fixed ids (`terrain-diffusion-mc:body_move`, `body_attack`, `body_mining`), not potion effects, so they show no icon, are never saved, and come off at once.

| Stage | Core | Move | Attack speed | Mining | Healing | Other |
|---|---|---|---|---|---|---|
| Critical hypothermia | < 30 °C | −35 % | −45 % | −60 % | none | damage, woken from sleep, heavy frost, dark tunnel, slow sway |
| Severe hypothermia | < 32 °C | −25 % | −35 % | −50 % | ×0.5 | no sleep, strong frost, dark pulse, "You feel strangely warm…" now and then |
| Moderate hypothermia | < 33 °C | −12 % | −20 % | −30 % | ×0.75 | frost, view tremor while shivering |
| Mild hypothermia | < 35 °C | −5 % | −10 % | −15 % | ×1 | light frost, hands shake |
| Normal | 35–38.5 °C | | | | | hands shake while shivering ("Shivering") |
| Heat stress | > 38.5 °C | | | −5 % | ×0.75 | faint warm vignette |
| Heat exhaustion | > 39.5 °C | −8 % | −10 % | −10 % | ×0.5 | warm vignette, gentle wobble |
| Heat stroke | > 40 °C | −15 % | −20 % | −20 % | ×0.25 | no sleep, strong vignette, wobble |
| Critical heat | > 41 °C | −20 % | −25 % | −25 % | none | damage, woken from sleep |

- **Difficulty and strength**: the penalties are ×0.5 on Peaceful, ×0.75 on Easy, full on Normal and Hard (hardcore counts as Hard), times `body.effects_strength`. Slower movement also narrows the field of view a little, as Slowness does (vanilla *FOV Effects* scales that).
- **Hunger**: shivering costs exhaustion in proportion to how hard you shiver (full shivering 0.08 a second, one food point per 50 s); above 38.5 °C sweating costs up to 0.10 a second. Sprinting is already charged by vanilla and is not charged twice.
- **Healing**: natural regeneration (with food 18 or more) runs at the stage's rate; starvation is untouched.
- **Damage**: only at the two critical stages, 1 HP per interval, the first one full interval after the stage starts: Peaceful none, Easy every 10 s and never below 6 HP, Normal every 5 s, Hard and hardcore every 3 s. It ignores armour, shields and Protection. "froze to death" / "died of heat stroke". Fire Resistance blocks heat-stroke damage (it counts as fire).
- **Sleep**: refused at severe or critical either side ("You are too cold to sleep"); a sleeper reaching a critical stage is woken. In bed you have **2 clo of bedding**, so sleeping is a way to rewarm when not too far gone.
- **Food and drink** (the `food` section of the table): stews and soups +150 kJ (rabbit stew +180), about +0.57 °C to the core over a minute; melon slice −60 kJ; milk and water/potions −40 kJ; berries and apples −10 kJ. Real soup holds about 40 kJ; these are about 3× for play. `/td-body` shows "food +N W" while it is being taken in.
- **Time**: naked in a −20 °C blizzard: mild hypothermia after about 4.7 real minutes, severe after 12, critical (damage possible) after 16. Sprinting non-stop in 40 °C sun: heat stress after 2 minutes, critical after about 7. Idle on a Nether lava shore: heat stress only.
- **Screen effects** are HUD layers and a small change of the view and hand poses, so they work with and without shaders (Iris, Distant Horizons). The client setting **Body screen effects**: *Full*; *Reduced* (fainter, steady, no camera motion, hands at half); *Off*. Vanilla *Distortion Effects* also scales the camera motion. **Body state label** turns the icon and word off.
- **Cleanup**: the modifiers are removed when you are creative, spectator or invulnerable, when the gamerule or `body.enabled` turns the body off, with `body.effects` other than `on`, on death, on joining and with `/td-body reset`.
- **`/td-body`** adds an **Effects** line (stage, each penalty, hunger rate, the damage rule, sleep) and a **Recovery** line (what would help now).

## Examples

At the default time scale 6, from the body model's own test (minutes are real minutes):

| Situation | After | Core | Notes |
|---|---|---|---|
| 22 °C, still air, idle | 60 min | 37.0 °C | neutral |
| −20 °C blizzard (15 m/s), base clothes, idle | 30 min | 22.6 °C | < 35 °C after 4.4 min, < 32 °C after 12 min |
| Same, full leather, walking | 60 min | 36.6 °C | stays warm |
| −5 °C calm, full leather, walking | 60 min | 37.0 °C | |
| Night, 5 °C rain 4 mm/h, 5 m/s, base clothes | 60 min | 34.7 °C | soaked; < 35 °C after 44 min |
| 10 °C water, floating | 30 min | 27.8 °C | < 35 °C after 6 min |
| 10 °C water, swimming | 30 min | 35.6 °C | swimming makes more heat than it loses extra |
| 40 °C sun, sprinting | 30 min | 45.7 °C | > 38.5 °C after 1.8 min, > 40 °C after 4.7 min |
| 35 °C, 90 % humidity, walking | 60 min | 42.5 °C | > 38.5 °C after 6 min |
| 35 °C desert noon in the sun, walking | 60 min | 38.8 °C | |
| −10 °C night, campfire 2 m away | 60 min | 36.6 °C | feels about 11 °C |
| From 34 °C in a 22 °C room | 15 min | 36.5 °C | rewarming |

## Settings, gamerule and config

- Client settings (Weather Display page): **Feels like** (on/off), **Body meter** (Off / Bar / Bar + number), **Body screen effects** (Full / Reduced / Off) and **Body state label** (on/off).
- Gamerule **`terrain-diffusion-mc:body_temperature`** (on by default): `/gamerule terrain-diffusion-mc:body_temperature false` switches it off for the world; the saved temperatures are kept.
- `terrain-diffusion-mc.properties`: `body.enabled` (true), `body.time_scale` (6, 1..72), `body.base_clo` (0.5), `body.radius` (8 blocks, 2..16), `body.nether_air_c` (38), `body.end_air_c` (5), `body.other_air_c` (20); effects: `body.effects` (`on`, `visual` = screen effects and labels only, `off`), `body.effects_strength` (1.0, 0..2), `body.damage` (true), `body.sleep_block` (true).
- The core and wetness are saved on the player: kept across relogs and dimension changes, reset to 37 °C and dry by death.

## Changing the clothing table

Put a copy of `terrain-diffusion-mc-body.json` (from the mod jar) in `config/` and change it: its entries override the jar's by key, and their fields merge over the jar's entry, so `{"materials": {"leather": {"wind": 0.8}}}` changes only leather's windproofness. Sections:

- `materials`: keyed by the armour's equipment asset (`leather`, `iron`, or another mod's `somemod:wool`): `clo` (four numbers for head, chest, legs, feet, or one), `wind`, `perm`, `absorb`, `shed`, `conduct`, `solar`, and `eyes` (head pieces: how well they keep blowing rain, snow, sand and dust out of the eyes, 0..1; see [Wind Hazards](Wind-Hazards.md)).
- `items`: an item id, a glob (`somemod:fur_*`) or an item tag (`#c:armors`), with the same fields, `material` to start from and `slot`.
- `radiant`: a block id, glob or block tag: `temp_c`, `emissivity`, `area` (m², `area_flowing` for flowing fluid), `face` (`up` for a pool or a floor block), `when` (`lit`, `always`, `source`).
- `food`: an item id, glob or item tag (`#c:foods/soup`): `kj` (heat brought into the body, negative cools; 0 removes an entry) and `seconds` (real seconds it takes, default 30).

Armour that no entry names is found by its equipment asset in `materials`, then by words in its id (leather, fur, wool, hide, cloth; iron, steel; chain; gold; diamond; netherite; copper, bronze), then counted as generic armour. The table is read at server start and on `/reload`.

## Limitations

- Frostbite (lasting harm to cold skin) is not modelled yet.
- Sun through windows is not counted indoors (the room's temperature already includes it).
- The felt temperature can read high next to a fire indoors: it is the radiant heat on the side facing the fire.
- Swimming in cold water cools more slowly than floating (exercise heat); sprinting in hot sun reaches heat stress fast. Both can be slowed with `body.time_scale`.
