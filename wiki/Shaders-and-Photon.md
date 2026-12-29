# Shaders and Photon

With **Iris** installed, the mod hands its regional weather (see [[Weather and Climate]]) to shader packs. A pack that reads it draws the weather's own clouds, storm cells, rain shafts and cloud shadows, out to the edge of the drawn world (Distant Horizons and Voxy included), and sways plants with the real wind.

The mod brings two ways to see it:

- its own **standalone pack**, `Terrain Diffusion Weather (standalone).zip`;
- a **patched copy of Photon**, `<your Photon pack> + TD Weather.zip`, made on your computer from the Photon pack you already have.

The look of the clouds is still being tuned and can change between builds (see [Known limits](#known-limits)).

**Contents**
- [What you need](#what-you-need)
- [Installing the packs](#installing-the-packs)
- [Settings](#settings)
- [What you see](#what-you-see)
- [How the weather reaches the pack](#how-the-weather-reaches-the-pack)
- [The standalone pack](#the-standalone-pack)
- [What the Photon patch changes](#what-the-photon-patch-changes)
- [Wet ground and puddles (Photon)](#wet-ground-and-puddles-photon)
- [World Curvature](#world-curvature)
- [Distant Horizons](#distant-horizons)
- [Voxy](#voxy)
- [Without a shader pack](#without-a-shader-pack)
- [Troubleshooting](#troubleshooting)
- [For shader pack authors](#for-shader-pack-authors)
- [Known limits](#known-limits)

---

## What you need

| Item | Version tested | Notes |
|---|---|---|
| Iris | 1.11.4 for 26.2 | Required for any shader weather. The mod's Iris hooks are only applied when Iris is installed. |
| Sodium | **0.9.2** | Iris 1.11.4 needs it; the Sodium 0.9.4 beta refuses to load alongside it. |
| Photon shader pack | v1.4 | Optional. Only Photon v1.4 has been tested for patching. |
| Distant Horizons | 3.4 for 26.2 | Optional. The weather then reaches as far as Distant Horizons draws. |
| Voxy | 0.2.19-beta for 26.2 | Optional (needs Sodium 0.9.2). The weather then reaches as far as Voxy draws. |
| A Terrain Diffusion world | | In the overworld, with `weather.regional=true` (the default). |
| The mod on the server | | In single player that is always the case. On a server without the mod the packs draw their own weather. |

The mod is only compiled against the APIs of Iris and Distant Horizons (it reads Voxy's config by reflection); it bundles none of them. See [[Compatibility]].

## Installing the packs

There is nothing to do by hand. When the game starts with Iris installed (and **Auto-Install Packs** on), the mod writes into your `shaderpacks` folder:

| File | What it is |
|---|---|
| `Terrain Diffusion Weather (standalone).zip` | The mod's own pack: the regional weather over vanilla-like lighting, with shadows, cloud shadows and swaying plants. A fallback for people who do not use Photon. |
| `<name> + TD Weather.zip` | For **every** Photon pack in the folder (a `.zip` or a folder whose name contains "photon"): a patched copy that draws the regional weather. Your original pack is not changed. |

Then pick one in **Options → Video Settings → Shader Packs**.

**When the copies are rewritten.** Each copy carries a marker file, `shaders/td_weather_patch.txt`, with a fingerprint of the mod's shader files and patch, and the world settings it was made for. A copy is rewritten when:

- the original Photon pack changes (it is newer than the copy);
- the mod's shaders or its patch change (another build of the mod);
- you join a world of another **scale** or sea level: Photon's cloud scale is set to the world's metres per block, so the copies are patched again in the background (when Auto-Install Packs is on).

Otherwise the start-up check is quick and writes nothing.

**Patch compatible shaderpacks** (in the settings) runs the installer at once on a background thread, for the scale of the last world played, and shows a small notice listing what it wrote (or that everything was up to date).

**Do not share the patched Photon copies.** They contain Photon's code under [Photon's licence](https://github.com/sixthsurge/photon/blob/main/LICENSE), which allows changing it for personal use but not sharing changed copies. The mod ships none of Photon's code: it carries only its own files and edits the copy on your computer. The marker file in each copy says the same.

### Installing from the command line

The installer runs without the game:

```
java -cp terrain-diffusion-mc-<version>.jar com.github.xandergos.terraindiffusionmc.client.shader.ShaderPackInstaller <shaderpacks folder> [metres per block] [sea level]
```

Metres per block is 30 divided by the world scale (5 at scale 6, 15 at scale 2); it defaults to 5. The sea level defaults to 63; it is 63 up to scale 6, -320 at scale 7 and -656 at scale 8 (see [[Terrain and Scales]]).

## Settings

In **Mod Menu → Terrain Diffusion → Clouds & Shader Packs** (or with the settings key; see [[HUD Settings and Maps]]). All are saved in `config/terrain-diffusion-mc-client.properties`.

| Setting | Config key | Default | What it does |
|---|---|---|---|
| Weather in Shader Packs | `shader_weather` | on | Sends the regional weather to the shader pack at all. Off: packs draw their own weather. |
| Cloud Quality | `cloud_quality` | High | How finely clouds are drawn (see the table below). Lower it if the frame rate drops under heavy cloud. |
| Cloud Distance | `cloud_distance_km` | Horizon (0) | How far clouds are drawn: **Horizon**, or 10 to 300 km in steps of 10. Horizon means until the haze hides them, about 150 km, never closer than the drawn world. Beyond 150 km the air past 60 km is thinned, so cloud near the distance set can still be seen: at 300 km it shows as cloud at 100 km would. The Earth curves away: from the ground only high cloud and the tops of storms stand above the horizon at 300 km (it is 7 km down there), more from a mountain. Costs up to about 40 % more steps. |
| Detailed Cloud Shadows | `cloud_shadows` | on | Cloud shadows worked out for every pixel of vanilla, Distant Horizons and Voxy terrain, every cloud layer included. Off: softer shadows from the weather grid alone (cheaper). |
| Replace Pack Clouds | `cloud_replace_pack` | on | In Photon + TD Weather: the weather's clouds replace Photon's own while the regional weather is on. Off: Photon draws its own clouds (taking their cover from the weather) and the weather adds only storms, anvils and rain shafts. |
| Temperature Colour | `temperature_colour` | 60 % | How strongly the light follows the air temperature where you stand (see [Colour and temperature](#colour-and-temperature)). 0 %: off. Photon + TD Weather and the standalone pack. |
| Heat Shimmer | `heat_shimmer` | on | In Photon + TD Weather: the air shimmers over hot ground far off on clear, dry days around noon. |
| Rain Slants with Wind | `wind_slant` | on | Rain and snow slant with the wind (vanilla and every pack); the patched Photon drops its own fixed tilt. See [[Weather and Climate]]. |
| Leaves Drift with Wind | `leaf_drift` | on | Falling leaves drift and flutter with the wind. |
| Leaves in Gusts | `leaf_release` | 100 % | Extra leaves torn off in gusts, more in autumn (0 %: vanilla rate). |
| Shader Sun & Shadows | `shader_sun` | Auto | With the climate sun (`weather.sun=climate`): where a shader pack's sun, moon, light and shadows come from. **Real sun**: the true direction on your latitude's sky. **Pack's sun**: the pack's own sun path (its `sunPathRotation`), built the way Iris builds it in any world, so a pack that draws its own sun (Complementary) shows its sun, light and shadows together. **Auto**: Real sun for the standalone pack and Photon + TD Weather, Pack's sun for any other pack. Day and night, sunrise and sunset follow the real local sun in every mode; without a shader pack the sky always shows the real sun. Takes effect at once. See [Shader packs and the climate sun](#shader-packs-and-the-climate-sun). |
| Auto-Install Packs | `auto_patch_photon` | on | Writes the standalone pack and the patched Photon copies at start-up, and re-patches after a change of world scale. |
| Patch compatible shaderpacks | (button) | | Writes them now. |

**Cloud Quality levels:**

| Level | Steps through the cloud | Steps towards the sun | Fine detail |
|---|---|---|---|
| Low | 32 | 3 | 50 % |
| Medium | 48 | 4 | 75 % |
| High (default) | 72 | 6 | 100 % |
| Ultra | 112 | 8 | 100 % |

## What you see

With a pack that reads the weather:

- **Every cloud type** from the weather at every point: fair-weather cumulus, towering congestus and cumulonimbus with anvils and overshooting tops, stratocumulus, stratus and nimbostratus, altocumulus and altostratus, cirrus and cirrostratus, and lenticular (wave) clouds over mountains in strong wind; and the species and features that follow the air aloft: altocumulus castellanus, virga and fall streaks, Kelvin-Helmholtz billows, cirrus uncinus and fibratus, cirrostratus halos, pileus over towers, mammatus under anvils; and in the polar twilight noctilucent and nacreous clouds. A clear sky stays clear: every layer needs the air that makes it (see [Weather and Climate: When the sky is clear](Weather-and-Climate#when-the-sky-is-clear)). How each type forms is on [Weather and Climate: Clouds](Weather-and-Climate#cloud-species-and-features-shader-packs).
- **Shapes from models of real convection**: the heaped clouds, the cells of layer clouds and the cirrus are grown in small fluid models and shipped with the mod (7 MB), see [Weather and Climate: Clouds](Weather-and-Climate#cloud-species-and-features-shader-packs). The rays find a cloud's surface by its distance, the same way in every frame, so edges carry no dither grain.
- **Organised cloud**: cloud streets, open cells and lee-wave bands from the weather simulation.
- **Storm cells** with anvils spread downwind from the storm tops, **shelf clouds** along the gust front, **rain shafts** and virga.
- **Light**: clouds are raymarched with light scattering (a bright rim when you look towards the sun, dark thick bases under deep cloud) and shade each other. The light scattered many times inside a cloud is fitted to radiative-transfer results for thick clouds (see [Weather and Climate: Clouds](Weather-and-Climate#cloud-species-and-features-shader-packs)), so a sunlit cumulus is about as bright as a white surface in the same sun, with grey shaded sides and bases. Since the clouds-v4 build sunlit cloud is about three times brighter than before, against Photon's own exposure; Photon's own cumulus are brighter still.
- **Sunrise and sunset**: the clouds' shade goes on until the sun is down (for a light under 1.7° up it is reckoned at 1.7°), so a deck stays dark over a glowing horizon and Photon's light shafts fade with it. Level layers take in only the light that crosses their top, ever less under a grazing sun, while heaps still catch it on their sides. In Photon each layer gets the sunlight at its own height: deep red on low cumulus while the cirrus is still pale.
- **Cloud shadows** moving over the ground, Distant Horizons and Voxy terrain included; **darker skies** under thick cloud and storms.
- **Dull light under a deck**: the light on the ground (the sun through the clouds' shade, plus the sky's light, which Photon takes from the sky we draw) falls in the order that is measured under full cover: cirrus sheets, altostratus, stratocumulus, stratus, rain cloud (Kasten and Czeplak 1980: 0.61, 0.27, 0.25, 0.18 and 0.16 of a clear sky). A pack's exposure is fixed where the eye's is not, so the fall is drawn about as its square root: 0.93, 0.51, 0.58, 0.38 and 0.28 at noon. Under altostratus and thicker decks nearly all of it comes from the whole sky, so shadows go soft; the sun's place still shows through altostratus.
- **Lightning** lights the cloud above each strike; the flash flickers over about half a second.
- **Plants and leaves sway** with the real wind speed plus gusts, and their shadows sway with them.
- Clouds reach **out to the edge of the drawn world** and fade there instead of stopping at the last chunk.
- **The light follows the temperature** where you stand (below).

### Colour and temperature

The colour is graded from the air temperature over you (the same temperature as the weather display, seasons and day and night included), eased over about 25 seconds so it never flickers. It is applied in linear light before the pack's own grading and tone mapping.

| Air | What changes (at 100 %; the default 60 % is a little over half as strong) |
|---|---|
| Below about 0 °C, strongest near -25 °C | White balance towards bluer light (up to about 7800 K, shadows cooler still), up to 15 % less saturation, and clearer air: Photon's clear-air haze down to 55 %, so you see further (falling rain and snow keep their fog). At night the cold shift is halved and shadows are not cooled further, since the night is already blue |
| About 8 to 24 °C | Nothing: the pack as it is |
| Above about 30 °C, strongest near 42 °C | White balance towards warmer light (down to about 5500 K), bright highlights bleached and lifted a little, Photon's clear-air haze up to 135 % |
| Hot (31 °C up), dry, clear, no rain, outdoors, around noon | **Heat shimmer** (Photon only): surfaces from about 12-40 blocks out to the edge of the render distance are read a fraction of a pixel to a pixel or two off (filtered, so it wobbles smoothly), mostly low over far ground near the horizon and hardly at all looking down; strongest at midday; never pulls something nearer over what lies behind it |

The grade fades out over about 3 seconds indoors and in caves (from the sky light at your eyes; under a forest canopy, with nothing but leaves overhead, a little sky light counts as outdoors), so a cave is never tinted blue. Underwater it, and the shimmer, switch off at once. If a Photon version lacks what the grade needs, or already declares what it adds, the patch is skipped and Photon looks as usual. Outside the Overworld, or without the regional weather, nothing changes.

Where the cloud base and tops are:

| Height | How it is worked out |
|---|---|
| Cloud base | The lifting condensation level: about 125 m above the ground for every degree between the air temperature and the dew point where you stand, kept between 300 m and 3500 m above the ground under you. It is smoothed slowly as you travel, and starts over at once after a teleport. |
| Highest storm tops (tropopause) | 11 km at 10 °C, 150 m higher per degree warmer, kept between 8 and 16 km. |

## How the weather reaches the pack

1. Every 20 ticks the client checks whether Iris is drawing with a shader pack and **Weather in Shader Packs** is on. If so it asks the server for a weather grid reaching as far as you see (the farthest of Distant Horizons' and Voxy's distances, for whichever draws, and the view distance, plus a margin).
2. The server samples the weather around you on a background thread and sends two grids of 128 × 128 cells:

| Grid | Reach | Sent |
|---|---|---|
| **Near** | As far as you see, and at least **40 km** each way (storms stand on the horizon from that far); cells are a multiple of 16 blocks | Every 100 ticks (5 s) |
| **Far** | The whole simulated area, about **300 km** each way | Every 400 ticks (20 s) |

   A player who moved far (a teleport) or just asked gets new grids at the next tick. Until they arrive the old clouds fade out into a plain sky, without light shafts or cloud shadows (for at most ten seconds, then a patched pack draws its own clouds).
3. Between grids the client carries each grid along with the wind, and blends each new grid in over **2 seconds** (40 ticks).
4. The grids become textures and uniforms that Iris gives to every program of the pack that declares them. Packs that do not declare them are not affected.

Players who never ask (no shader pack, no map layers) are sent no grid.

## The standalone pack

`Terrain Diffusion Weather (standalone).zip` is the mod's own pack (MIT licence, part of the mod). It draws:

- the regional weather's clouds, storm cells with anvils and shelf clouds, and rain shafts, out to the edge of the drawn world (Distant Horizons and Voxy included), fading there;
- cloud shadows on the ground and plants swaying with the wind (in the terrain and the shadow pass alike);
- everything else as in vanilla (vanilla-like lighting with sun and moon shadows; the pack's own clouds are off).

It has programs for vanilla terrain (`gbuffers_terrain`, `shadow`), Distant Horizons terrain and water (`dh_terrain`, `dh_water`), Voxy's terrain and water (`voxy.json`, `voxy_opaque.glsl`, `voxy_translucent.glsl`), and two composite passes: the clouds are raymarched at **half resolution** (`composite`) and laid over the scene with a depth-aware 3 × 3 blur (`composite1`), which costs about a quarter of a full-resolution march and hides the dither.

It has no puddles or wet ground; those are drawn by the Photon patch only.

## What the Photon patch changes

Each change is applied only if the exact spot it expects is found in Photon (once, and only once). Without the first change (the shared include) nothing else can work, and the pack is reported as "this Photon version is not supported". The file `shaders/td_weather_patch.txt` in the copy lists which changes were applied and which were not.

| # | Change | Photon file(s) |
|---|---|---|
| 1 | The weather's uniforms and functions are included everywhere | `include/global.glsl` |
| 2 | Photon's low cloud layer takes its coverage from the weather, blending into Photon's own at the edge of the weather grids (about 300 km out) | `include/sky/clouds/coverage_map.glsl` |
| 3 | The weather's clouds: all of them in place of Photon's (with **Replace Pack Clouds** on), or only the storm cells, anvils, shelf clouds and rain shafts over Photon's own; and noctilucent and nacreous clouds in the open twilight sky | `include/sky/clouds.glsl` |
| 4 | Cloud shadows: the weather's clouds and storms darken Photon's cloud shadow map, so their shadows move over vanilla and Distant Horizons terrain | `include/lighting/cloud_shadows.glsl` |
| 5 | Light shafts stop at the weather's cloud base, and their amount follows the cloud cover over you, while the weather draws the clouds (none for the moment after a teleport until the new place's weather is there) | `include/sky/crepuscular_rays.glsl`, `include/weather/clouds.glsl` |
| 6 | Wet ground and puddles that dry after the rain (see below) | `include/surface/rain_puddles.glsl`, `program/d4_deferred_shading.fsh` |
| 7 | Sky light is dimmer under thick cloud and storms | `program/d0_sky_map.vsh` |
| 8 | Photon's temperature, humidity and wind follow the weather where you stand | `include/weather/core.glsl` |
| 9 | Plants and leaves sway with the wind speed plus gusts, in the terrain and shadow passes alike; the palm crowns, rosettes and low shrubs of [[Living Trees]] sway and let light through as leaves do | `include/vertex/displacement.glsl`, `block.properties` |
| 10 | Clouds are drawn out to the edge of the drawn world | `include/sky/clouds/cumulus.glsl` |
| 11 | The colour follows the temperature, and hot ground shimmers (see [Colour and temperature](#colour-and-temperature)) | `program/c19_color_grading.fsh` |
| 12 | Clearer air in deep cold, hazier air in heat (Photon's clear-air aerosol haze; the fog of rain and snow is left alone) | `include/weather/fog.glsl` |
| 13 | Photon's own fixed rain tilt is skipped while the mod slants rain and snow by the wind (`uPrecipSlant.w`) | `program/gbuffers_weather.vsh` |
| 14 | Photon's **cloud scale** and **sea level** default to the world's (metres per block, kept between 1 and 60; the world's sea level). Both remain options in Photon's menu. Photon also takes an eye below Minecraft's sea level (63) with little skylight for one in a cave, and darkens sky and fog; that begins below the world's own sea level now (scales 7 and 8 and 1:1 worlds have theirs lower, so it went dark under trees and roofs). | `settings.glsl`, `shaders.properties` |
| 15 | Breaking waves and running rivers: the mod's surf goes through Photon's water with its own foam and the light through thin crests, and the ripples on rivers run with the water, white over riffles, rapids and falls (see [[Waves and Surf]] and [[Rivers and Lakes]]) | `program/gbuffers_all_translucent.vsh`, `.fsh` |
| 16 | The clouds are drawn one pixel in sixteen a frame, as Photon draws its own, and the frames before are carried along by how far each cloud is (or the nearest cloud beside the pixel; the open sky only turns with your head), so no cloud trails behind as you move. Where a cloud's thin rim lies before a farther cloud, one pixel holds both, and it is carried along by the nearer one (each counts by its nearness cubed; with the plain mean the rim's white was drawn out into the gap behind it); rain in front of terrain follows the terrain, a cloud in front of it the cloud. After a teleport, or when the weather is another at once, nothing of the old picture is kept: the new sky fills the whole picture coarsely in its first frame, sharpens over the next sixteen, and each pixel is from then on the mean of its last samples, up to eight, each with the same share | `program/d1_clouds.fsh`, `program/d2_clouds_upscaling.fsh` |
| 17 | Far ground sinks on the round Earth (see [World Curvature](#world-curvature)) | the vertex programs that draw the world (`gbuffers_all_solid`, `gbuffers_all_translucent`, `gbuffers_basic`, `gbuffers_damagedblock`, `gbuffers_armor_glint`, `gbuffers_weather`, `dh_terrain`, `dh_water`), and where Photon looks up what lies at a pixel (`d4_deferred_shading.fsh`, `c1_blend_layers.fsh`, `gbuffers_all_translucent.fsh`, `dh_water.fsh`, `include/utility/space_conversion.glsl`, the fog) |

Change 8 in numbers: while the regional weather runs, Photon's temperature is `(°C + 5) / 40` (0 at -5 °C, 1 at 35 °C), its humidity the relative humidity where you stand, and its wind the mean wind speed divided by 14 m/s (full at 14 m/s and above).

The weather does not wash out the blue sky beyond Photon's own design. Photon's clear-air fog grows with its humidity by its own formula: the Mie density is the base plus `8 · AIR_FOG_MIE_DENSITY_NOON · (humidity / 0.8)²`. With the weather, a dry day has a deeper blue sky and a humid one a milkier sky, as in Photon's own weather. Change 12 scales only the clear-air haze with the temperature. The weather's own haze (`td_haze`) fades distant clouds only; it never touches the sky.

When the regional weather is not running (another world, the Nether, a server without the mod), every patched part falls back to Photon's own behaviour.

## Wet ground and puddles (Photon)

In the patched Photon, puddles no longer follow Iris' wetness (which follows the rain level and dries on a fixed timer). They follow the water the mod keeps on the ground around you:

- Rain wets surfaces within a few game minutes, then fills the hollows.
- After the rain, sun, wind and dry air dry them: wet surfaces first (the high spots first, with a damp rim left around the puddles), then the puddles, which **shrink into the deepest hollows**.
- Soaked soil and sand darken; wet stone shines.
- Only where the rain reaches: open to the sky and away from torches (Photon's own test); not on leaves.
- Snow does not wet the ground; frozen puddles are not shown (they fade out between about +1 °C and -1 °C).

How fast the ground dries in different weather is on [Weather and Climate: Wet ground and puddles](Weather-and-Climate#wet-ground-and-puddles).

## World Curvature

> **Not in this version yet.** The setting is not on the settings page and far ground is drawn flat, whatever the settings file says. This section describes what is prepared.

On the Earth the ground at a distance *d* lies *d*² / (2 *R*) below your horizontal (*R* = 6371 km), which is why the foot of a far mountain is hidden behind the sea. The setting draws far ground lower by that much, on the same sphere as the weather's clouds. Only the picture changes: the world, its collisions, its generation and the maps stay flat.

| Distance (blocks) | Real, scale 8 (3.75 m per block) | Real, scale 2 (15 m per block) | Stronger, when this is your view distance |
|---|---|---|---|
| 512 | 0.08 blocks | 0.3 | 10 |
| 2048 | 1.2 | 4.9 | 41 |
| 4096 | 4.9 | 20 | 82 |
| 8192 | 20 | 79 | 164 |

- **Off** (default) draws the world flat.
- **Real** is what the formula gives, so within the game's own view distance you will not notice it. It shows with Distant Horizons or Voxy: from 4 blocks above the sea at scale 8 the horizon is about 3700 blocks away, and the lowest 5 blocks of an island 8000 blocks away are hidden.
- **Stronger is not real.** The ground at the edge of the drawn world lies 2 % of its distance lower, so the horizon falls inside the drawn world for an eye less than that above the sea.

What sinks:

| Setup | Real | Stronger |
|---|---|---|
| Photon + TD Weather | everything in the world: chunks, entities, water, particles, block outlines, Distant Horizons, Voxy | the same |
| The standalone pack | chunks, Distant Horizons and Voxy; entities and particles are drawn by Iris' own programs and stay up to a tenth of a block higher than the ground at 512 blocks | as Real |
| No shader pack | the ground drawn by Distant Horizons and Voxy; the game's own chunks stay flat, so the ground steps down where they meet: 0.08 blocks at 512 blocks at scale 8, 0.3 at scale 2 | as Real |
| Other shader packs | only Voxy; a pack brings its own programs for Distant Horizons | as Real |

The game's own chunks without a pack are left out on purpose: Sodium's terrain shader and each of the game's shaders for entities, particles, lines and items would have to change alike, or things would float above the ground.

Voxy has no setting for this and a pack cannot reach its vertex shader, so the mod adds the step to Voxy's shaders as Voxy loads them, in the running game only. It first checks that all four shaders look as it expects (Voxy 0.2.19-beta); if not, it leaves Voxy alone, says so once in the log, and keeps the ground near you flat as well while Voxy draws. The same holds for Distant Horizons' own terrain shader (3.4). If you use Distant Horizons' own *earth curve ratio*, that one is kept.

Shadows, light, waves, puddles and the fog's height are worked out where things really are, not where they are drawn.

## Distant Horizons

With Distant Horizons installed and drawing:

- the weather grid is requested out to Distant Horizons' render distance (in chunks × 16 blocks), if that is further than the vanilla view distance;
- clouds, storms and rain shafts reach to the edge of Distant Horizons' terrain and fade there;
- cloud shadows fall on Distant Horizons terrain (in the standalone pack and in patched Photon);
- the standalone pack has its own Distant Horizons terrain and water programs.

Distant Horizons' own shadow pass is switched off in the standalone pack.

## Voxy

[Voxy](https://modrinth.com/mod/voxy) (tested: 0.2.19-beta, the latest for 26.2; it needs Sodium) is the other level-of-detail renderer. With it installed and drawing:

- the weather grid is requested out to Voxy's render distance (`sectionRenderDistance` × 512 blocks; 8192 at Voxy's default) when that is the farthest;
- clouds, storms and rain shafts reach to the edge of Voxy's terrain and fade there, and Voxy's terrain hides what lies behind it;
- cloud shadows fall on Voxy's terrain in the standalone pack and in patched Photon; in the standalone pack it also darkens under storms and fades into haze at the edge of the world, as Distant Horizons' terrain does (in Photon, Photon's own light and fog do this);
- the colour that follows the temperature covers it as it covers everything on screen.

### How a pack works with Voxy

A shader pack draws Voxy's LODs only if it has a `voxy.json` (in `shaders/` or the dimension's folder); without one Voxy falls back to its own pipeline, outside the pack's lighting. Voxy reads it through Iris' preprocessor (so `#include` and `#ifdef` work in it) and appends the pack's `voxy_opaque.glsl` (and `voxy_translucent.glsl`) to its own fragment shader, which calls `void voxy_emitFragment(VoxyFragmentParameters p)` for every LOD fragment with the block colour (`p.sampledColour`, `p.tinting`), the face (`p.face`: 0 down, 1 up, 2 north, 3 south, 4 west, 5 east), the lightmap coordinate (`p.lightMap`) and Iris' block id (`p.customId`). Its fields:

| Field | Standalone pack | Meaning |
|---|---|---|
| `version` | 1 | Voxy's patch format (must be 1) |
| `opaqueDrawBuffers`, `translucentDrawBuffers` | `[0, 4]` | The colortex buffers the patch's outputs 0, 1, … write to |
| `blending` | `-1` off, `0` alpha | Blending of the translucent pass, per buffer |
| `excludeLodsFromVanillaDepth` | true | Keep the LODs out of `depthtex0` (they are in Voxy's own depth buffers) |
| `uniforms` | `td_vx_light_dir` | The Iris uniforms the patch may use, as a uniform block: only these |
| `samplers` | `lightmap` | The textures the patch may use, bound by Voxy |

Every other program of the pack gets `vxDepthTexOpaque`, `vxDepthTexTrans` (the opaque LODs, and with the translucent ones over them), `vxProj`, `vxProjInv` (Voxy's projection; the view matrix is the game's), `vxRenderDistance` (chunks) and the define `VOXY`.

The weather's uniforms reach Voxy's own programs only when listed in `uniforms`, and then only the `float` and `vec3` ones (Voxy 0.2.19 leaves `vec2` and `vec4` uniforms out of its uniform block); its textures work when listed in `samplers` (`"uWeatherGridTex": "sampler2D"`, `"uCloudShapeTex": "sampler3D"`).

### The standalone pack with Voxy

Voxy's fragment knows its colour, face and light but not where it lies in the world, so `voxy_opaque.glsl` writes the colour under the lightmap and the sun's and the sky's share of the light (`colortex4`, as the terrain does), and `composite1` gives Voxy's pixels the light `dh_terrain` gives Distant Horizons': the sun's share dimmed by the clouds' shadow (the detailed one from `composite`, else the weather grid's), darker under storms, then the haze towards the edge of the world. `lib/depth.glsl` reads Voxy's depth and projection so the clouds, rain and their shadows meet Voxy's terrain. The sun's direction comes as a custom uniform defined in `shaders.properties` (`td_vx_light_dir`). Voxy's terrain gets no sun shadows from the shadow map (Voxy draws no shadow pass), as with Distant Horizons.

### Photon with Voxy

Photon v1.4 supports Voxy itself (`voxy.json`, `program/voxy_opaque.glsl`, `program/voxy_translucent.glsl`, `include/misc/lod_mod_support.glsl`): its opaque LODs are lit later, in the same deferred pass as everything else, and its translucent LODs (water) are lit where they are drawn. The patch needs no Voxy edits of its own: its cloud-shadow edit changes Photon's cloud shadow map, which both read, and its edits to the clouds' depth and upscaling go through Photon's `lod_depth_tex_shading`, which is Voxy's depth when Voxy is on. Since the weather's include comes in through Photon's `global.glsl`, it is also compiled into Voxy's programs; there its uniforms read 0 (they are not listed in Photon's `voxy.json`), so on Voxy's water the cloud shadows fade by altitude as in Photon rather than from the weather's cloud base. This only differs on water far above sea level.

### Tall worlds and Voxy

Voxy stores its LODs in 32-block sections with an 8-bit section y: y −4096 to 4095. It draws every 512-block layer between the dimension's lowest and highest y, so every preset fits (the tallest, scale 8, spans y −784 to 2032). Nothing to configure.

## Without a shader pack

Without Iris (or with Weather in Shader Packs off) you get vanilla's sky, but the regional weather still drives it: the sky darkens, rain and snow fall and thunder darkens with the weather where you stand, and **vanilla clouds drift with the regional wind** at your position (10 m/s moves them about one block per second) instead of always westward. See [[Weather and Climate]].

## Troubleshooting

**I see the pack's own clouds, or vanilla's.** Check that:
1. **Weather in Shader Packs** is on;
2. you picked the `+ TD Weather` copy (or the standalone pack), not the original Photon;
3. you are in the overworld of a Terrain Diffusion world, and the server runs the mod.

**Voxy's terrain is unlit, or missing, under a shader pack.** A pack draws Voxy's terrain only if it has a `voxy.json`: use the standalone pack (this version or later) or Photon v1.4 or later. Voxy also shows only terrain the client has loaded or imported.

**A patch step was not applied.** Open `shaders/td_weather_patch.txt` inside the copy: lines starting "not applied (anchor not found)" name the changes that did not find their spot, usually because the Photon version differs from v1.4.

**Frame rate drops under heavy cloud.** Lower **Cloud Quality**, set a **Cloud Distance**, or turn off **Detailed Cloud Shadows**.

**The copy was not updated after changing scale.** Use **Patch compatible shaderpacks**, or check that **Auto-Install Packs** is on.

## For shader pack authors

Any pack can use the weather: copy `include/td/td_weather.glsl` from the standalone pack into your pack and include it in a program. It declares only its own uniforms and `td_` functions. Without the mod the uniforms are 0 and `td_active()` is false, so your pack keeps its own weather. Declare a sampler in any program that reads it; the mod binds the textures to every program that declares them, each time the program is used, so a new grid needs no reload.

### Textures

| Sampler | Format | Contents |
|---|---|---|
| `uWeatherGridTex` | RGBA32F, linear, 2 × 128 wide, 128 high | Left half the near grid, right half the far grid, one texel per cell. R: cloud density and storm intensity 0..1. G: height of the cloud tops, 0 at the cloud base, 1 at the tropopause (anvils). B: rain or snow reaching the ground (rain shafts) 0..1. A: air temperature at the ground, (°C + 40) / 80; below 0.5 it freezes. |
| `uCloudLayersTex` | RGBA32F, 6 × 128 wide | Three blocks for the near grid, then three for the far one. Block 0: low cloud form (0 heaped to 1 layered), middle-layer cover, high-layer cover, wave clouds. Block 1: anvils, cloud streets, open cells, lee waves. Block 2: wind near the ground, `0.5 + m/s / 80` (x east, z south). |
| `uCloudShapeTex`, `uCloudDetailTex` | RGBA8 3D, tiling, mipmapped | The clouds' finest detail (noise made once per game on a background thread). |
| `uCloudHeapTex` | RGBA8 3D, 384 × 384 × 80, clamped, mipmapped | Sixteen heaped clouds from a large-eddy model, 4 × 4 tiles, height upwards. R: distance inside the surface (0.5 at it, ±0.2 of the cloud's radius over the range). G: share of the sky a point sees through the cloud. B: how far the cloud has mixed with dry air. A: cloud overhead (of 1.5 radii). Read on a background thread after the game starts (about a second). |
| `uCloudCellsTex` | RGBA8, 800 × 400, mipmapped | Two tiling pictures of 384 × 384, each with a rim of 8 texels. Left, cells of layer clouds, evened out to 0..1: R perlucidus, G floccus (smaller cells), B stratocumulus, A undulatus. Right, cirrus: R fibratus, G uncinus, B spissatus, A fine threads. |

| `uRiverTex` | RGBA32F, 256 × 256, one texel per block around the player | Running water. RG: the current at the surface, blocks per second (x east, z south). B: white water 0..1; negative: how far the mod's surf covers the sea here. A: 1 where water runs; negative: minus the share of the sea's wave energy that land in the way keeps from this place. |
| `uRiverWakeTex` | RGBA16F, 1024 × 1536, several pictures in one | `uRiverTex` and the wakes of what stands in rivers. Read it **instead of** `uRiverTex`, not beside it: Photon's water program already uses 15 textures, and a graphics card need not offer more than 16. The river is the 256 × 256 texels from (0, 1024) on: for `uv` 0..1 in `uRiverBox` sample at `(vec2(0, 1024) + clamp(uv * 256.0, 0.5, 255.5)) / vec2(1024, 1536)`. The rest is laid out as told at the top of `td_photon_wake.glsl`. |

### Uniforms

All positions are world block coordinates counted from `uWorldOrigin`, all heights block y.

| Uniform | Meaning |
|---|---|
| `vec3 uWorldOrigin` | The place all positions are counted from: 0 within a million blocks of the middle of the world, further out the nearest whole multiple of 2,097,152 blocks in x and z (a shader's 32-bit float tells only every half block apart at 5 million). Take it off the camera's whole block number: `cameraPositionInt - ivec3(uWorldOrigin)`, as `td_world_pos` does |
| `vec2 uWeatherGridOriginXZ` | North-west corner of the near grid, moving with the weather |
| `float uWeatherGridWorldSize` | Blocks the near grid spans; **0 when there is no regional weather** |
| `vec2 uWeatherFarOriginXZ` | North-west corner of the far grid |
| `float uWeatherFarWorldSize` | Blocks the far grid spans (about 600 km); 0 while there is none |
| `float uWorldScaleMetersPerBlock` | Metres per block, horizontally and vertically (5 at scale 6, 15 at scale 2) |
| `float uCloudBaseAltitudeY` | Cloud base (lifting condensation level) |
| `float uCloudTopAltitudeY` | Tropopause, the highest storm tops (8 to 16 km) |
| `float uSeaLevelY` | Sea level |
| `float uDhRenderDistanceBlocks` | How far the world is drawn: the farthest of Distant Horizons', Voxy's and the view distance (the name is older than Voxy support and stays for packs that use it) |
| `vec2 uWindVector` | Mean open-air wind of the area around the player, m/s (x east, y towards world z south): not sheltered by the player's roof, so plants keep swaying while you are indoors |
| `float uWindGust` | How far the gust now exceeds the mean wind, m/s |
| `vec3 uLightningFlashPos` | Where the last flash lit the cloud |
| `float uLightningFlashIntensity` | Its brightness now, 0..1 |
| `float uWeatherActive` | 1 when the world runs the regional weather |
| `vec4 uWeatherHere` | Over the player: cloud (x), cloud tops (y), temperature °C (z), relative humidity 0..1 (w) |
| `vec2 uGroundWater` | Ground around the player: x how wet surfaces are 0..1, y how full the puddles are 0..1 (0 while frozen) |
| `vec2 uCloudDriftXZ` | How far the low clouds have drifted (blocks), to move cloud noise with them |
| `vec2 uCloudDriftVel` | How fast the low clouds drift now (blocks per second) |
| `vec2 uCloudDriftStep` | How far the low clouds have drifted since the last frame (blocks) |
| `float uCloudSkyBreak` | 1 in the one frame in which the clouds are others at once (the first weather of a place the player was taken to, weather changed by command), else 0. A pack that builds its clouds up from earlier frames should start anew in that frame |
| `vec2 uCloudDriftMidXZ`, `vec2 uCloudDriftHighXZ` | The same as `uCloudDriftXZ` for the middle (Ac/As) and high (Ci/Cs) layers, each moved by its own wind |
| `vec2 uWindOffsetXZ` | How far the air near the ground has moved (blocks), wrapping every 4608 |
| `float uWindPhase` | Plant flutter phase in cycles, quicker in more wind, wrapping every 1000 |
| `vec2 uWorldCurve` | How the drawn ground sinks with its distance from the eye (World Curvature): x is 1 / (2 R) per block (0: flat), y the squared distance in blocks where the drop ends. It is 0 for a pack whose `shaders/td_weather_patch.txt` lacks the line `applied: far ground sinks on the round Earth`: with that line a pack says that it draws all of the world this way |
| `vec2 uCloudUpperWind` | Wind of the high cloud layer (m/s): cirrus streaks and anvils follow it |
| `vec2 uCloudMidWind` | Wind of the middle cloud layer (m/s): altocumulus rows, altostratus and their virga follow it; 0 before the server's first column |
| `vec4 uCloudAir` | The free troposphere over the player: x d(theta)/dz (K/km), y free-air relative humidity 0..1, z bulk Richardson number 850-500 hPa, w the same 500-250 hPa; held through a late server and eased over about 10 s; all 0 before the first column (the shader then takes neutral air) |
| `vec4 uCloudQuality` | x raymarch steps, y light steps, z fine detail 0..1 (from the Cloud Quality setting), w the simulated clouds (`uCloudHeapTex`, `uCloudCellsTex`) are ready 0/1 |
| `vec4 uCloudOptions` | x cloud shadows on the ground 0/1, y cloud distance in blocks (0: to the horizon), z noise ready 0/1, w the weather's clouds replace a patched pack's own 0/1 (2: they do, but the grid of the place the player was just taken to has not come yet: plain sky for a moment) |
| `vec4 uTempGrade` | x air temperature over the player in °C (eased over about 25 s), y grade strength 0..1 (the setting, faded out indoors and underwater; 0 without the weather), z heat shimmer 0..1, w seconds (stops while paused, wraps every 20 π s) |
| `vec4 uSkyContext` | x the camera's latitude (degrees, + north), y the day of the year (0-365), z the sun's altitude (degrees), w 1 once a world is loaded (0 before: the middle atmosphere is then not drawn) |
| `vec4 uRiverBox` | x, y the north-west corner of `uRiverTex` in the world, relative to the camera's block; z its size in blocks (0: nothing there); w the waves' clock in cycles of 3.2 s (wraps at 256) |
| `vec3 uWaterTint` | The biome's water colour (0..1, sRGB) at the nearest sea, or at the player where there is none: for programs that draw no water themselves |
| `vec4 uWakeBox` | x, y the camera's block modulo 128, its place in the wakes' part of `uRiverWakeTex`; z how far from the camera that part is right, in blocks (0: nothing there); w 0 |
| `vec4 uPrecipSlant` | x, y rain slant towards +x and +z (horizontal blocks per block of fall, downwind), z snow slant, w 1 while the mod already slants vanilla's weather geometry (a pack should then not tilt rain itself) |

### Functions

| Function | Use |
|---|---|
| `td_active()`, `td_sample(xz)`, `td_grid_weight(xz)` | The weather at a place, and how far to trust it (edge fade) |
| `td_density(p, deep_only, detail)` | Cloud and precipitation density at a world position |
| `td_march(origin, dir, max_distance, light_dir, light_color, sky_color, deep_only, dither, steps)` | Raymarch clouds, storms and rain shafts to the terrain (pass the distance from `depthtex0` or `dhDepthTex0`) or to the edge of the drawn world |
| `td_sun_transmittance(p, light_dir, deep_only)` | Cloud shadow at a world position |
| `td_sun_transmittance_fast(p, light_dir)` | A softer, much cheaper cloud shadow from the grid alone, for vertex shaders |
| `td_ambient_dim(xz)`, `td_ambient_dim_here()` | How much the sky's light is dimmed under the clouds |
| `td_sink(p)`, `td_raise(p)`, `td_sink_view(v, view)`, `td_drop(xz)` | World Curvature, for positions relative to the eye: where to draw a thing (last step before the projection matrix), and back to where it lies, for lookups by a position read from the depth buffer |
| `td_wind_displacement(p, exposure, tall_top)` | Sway of a plant or leaf vertex; call it with the same inputs in `gbuffers_terrain` and `shadow` |
| `td_middle_atmosphere(dir, sun, sun_irr)` | Light of noctilucent and nacreous clouds along an open-sky ray in the twilight (0 otherwise); add it times the clouds' transmittance |
| `td_temperature_grade(rgb, lum_weights, daylight)`, `td_haze_scale()`, `td_heat_shimmer_offset(uv, distance, far, view_res)` | The colour that follows the temperature (linear colour, before tone mapping), a factor for haze density, and the heat shimmer's read offset |

The standalone pack shows each of these in use. More detail for pack authors is in `SHADERS.md` in the repository.

## Shader packs and the climate sun

With the climate sun the sun's path depends on your latitude and the season (see [[Weather and Climate]]). Shader packs learn where the sun is in two ways, and they do not always agree:

- from Iris's direction uniforms (`sunPosition`, `moonPosition`, `shadowLightPosition`) and the shadow camera (`shadowModelView`); the standalone pack and Photon + TD Weather light from these;
- from the time of day (`sunAngle`) and a fixed path of their own (`sunPathRotation`): Complementary draws its sun, sky glow, light direction and day/night colours this way, but takes its shadows from the shadow camera.

So with **Real sun** Complementary's drawn sun and its shadows come from different places (Complementary Unbound's default path, measured over whole days: 7° apart on average at 50°N at the equinox, 23° at midsummer, 35° at midwinter, 23° at 75°N at the equinox and 44° in polar day). With **Pack's sun** the mod gives every pack the pack's own path, built as Iris builds it for an ordinary world (`Ry(−90)·Rz(sunPathRotation)·Rx(angle)`, the shadow camera `Rx(90)·Rz(−360·(shadowAngle − ¼))·Rx(sunPathRotation)`) from the phase of the local day; Complementary's drawn sun is then within 0.9° of `sunPosition`, `shadowLightPosition` and the shadow camera (its own remapping of `sunAngle`). Sunrise, sunset and the length of the day still follow the real local sun, but the sun crosses the sky on the pack's path, not your latitude's.

**Auto** tells the mod's packs by the marker file the installer writes into them (`shaders/td_weather_patch.txt`, so a renamed copy still counts; if the pack cannot be read, by its name); every other pack gets Pack's sun. The choice is read every frame: changing the setting or switching packs takes effect at once.

The vanilla sky's sun and moon discs follow the same choice: Iris tilts them by the pack's `sunPathRotation`, which the mod undoes with Real sun (before, a pack that shows the vanilla disc and sets a `sunPathRotation`, such as the standalone pack's −25, could get that disc up to that many degrees away from its light) and keeps with Pack's sun. Without a shader pack nothing changes.

## Known limits

- **Shader clouds are work in progress.** The weather-to-shader link and the pack installer are stable, but the look of the clouds is still being tuned and changes between builds; a build from the tip of the development branch can have unfinished clouds.
- The cloud look is tuned in an offline harness (a software OpenGL renderer with a physical clear sky of its own and a fixed "sunny 16" exposure), not in the game: the brightness against Photon's sky and its auto exposure in game can differ.
- Only **Photon v1.4** has been tested for patching.
- The standalone pack has been exercised less than the patched Photon.
- On a server without the mod there is no regional weather; the packs draw their own.
